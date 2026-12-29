package com.vpr.screenlate.overlay.ai

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Base64
import android.widget.Toast
import com.vpr.screenlate.core.ai.AiExternalApp
import com.vpr.screenlate.core.ai.AiExternalDeliveryMode
import com.vpr.screenlate.core.ai.AiTargetRef
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.overlay.R
import com.vpr.screenlate.overlay.web.PageState
import java.io.ByteArrayOutputStream
import java.util.Collections

/** An installed Android app discovered via [PackageManager] for external prompt handoff. */
data class InstalledAppOption(
    val packageName: String,
    val label: String,
    val supportsProcessText: Boolean,
    val supportsSend: Boolean,
)

/** Outcome of handing off a rendered AI prompt to a local or external destination. */
sealed interface HandoffResult {
    data object Launched : HandoffResult
    data object Copied : HandoffResult
    data object AppUnavailable : HandoffResult
}

/**
 * Discovers installed text-capable Android apps, caches small PNG icon data URIs for the popup
 * WebView menu, and dispatches rendered prompts via `ACTION_PROCESS_TEXT`, `ACTION_SEND`,
 * system share sheet, or clipboard copy + launch.
 */
object AiExternalHandoff {
    private const val TAG = "AiExternalHandoff"
    private const val MAX_ICON_CACHE = 48

    private val iconCache: MutableMap<String, String> = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
                size > MAX_ICON_CACHE
        },
    )

    /**
     * Queries installed apps declaring `ACTION_PROCESS_TEXT` or `ACTION_SEND` (`text/plain`),
     * excluding Screenlate itself, sorted alphabetically by localized label.
     */
    fun queryTextApps(context: Context): List<InstalledAppOption> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val processTextPkgs = queryIntent(pm, Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain"))
            .mapNotNull { it.activityInfo?.packageName }
            .filterTo(LinkedHashSet()) { it != selfPkg }
        val sendInfos = queryIntent(pm, Intent(Intent.ACTION_SEND).setType("text/plain"))
        val sendPkgs = sendInfos
            .mapNotNull { it.activityInfo?.packageName }
            .filterTo(LinkedHashSet()) { it != selfPkg }

        val allPkgs = LinkedHashSet<String>(processTextPkgs.size + sendPkgs.size).apply {
            addAll(processTextPkgs)
            addAll(sendPkgs)
        }
        return allPkgs.mapNotNull { pkg ->
            val label = resolveAppLabel(pm, pkg) ?: return@mapNotNull null
            InstalledAppOption(
                packageName = pkg,
                label = label,
                supportsProcessText = pkg in processTextPkgs,
                supportsSend = pkg in sendPkgs,
            )
        }.sortedBy { it.label.lowercase() }
    }

    /**
     * Queries all installed launcher apps (excluding Screenlate itself) so users can pick any app
     * with the universal copy-and-open fallback even if it declares no text intent filter.
     */
    fun queryAllLauncherApps(context: Context): List<InstalledAppOption> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val processTextPkgs = queryIntent(pm, Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain"))
            .mapNotNull { it.activityInfo?.packageName }
            .toSet()
        val sendPkgs = queryIntent(pm, Intent(Intent.ACTION_SEND).setType("text/plain"))
            .mapNotNull { it.activityInfo?.packageName }
            .toSet()
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val byPkg = LinkedHashMap<String, InstalledAppOption>()
        for (info in queryIntent(pm, launcherIntent)) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == selfPkg || pkg in byPkg) continue
            val label = info.loadLabel(pm).toString().trim().ifEmpty { null }
                ?: resolveAppLabel(pm, pkg)
                ?: pkg
            byPkg[pkg] = InstalledAppOption(
                packageName = pkg,
                label = label,
                supportsProcessText = pkg in processTextPkgs,
                supportsSend = pkg in sendPkgs,
            )
        }
        return byPkg.values.sortedBy { it.label.lowercase() }
    }

    /** Returns true when [packageName] is currently installed and enabled on the device. */
    fun isAppInstalled(context: Context, packageName: String): Boolean {
        if (packageName.isBlank()) return false
        val installed = runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            info.enabled
        }.getOrDefault(false)
        if (!installed) iconCache.remove(packageName)
        return installed
    }

    /**
     * Renders the installed app's launcher icon into a compact `data:image/png;base64,...` URI
     * suitable for the popup WebView menu. Call off the main thread.
     *
     * Pass [verifyInstalled] = `false` when the caller has just verified installation via
     * [isAppInstalled] or `PackageManager` to avoid a redundant Binder IPC.
     */
    fun loadAppIconDataUri(
        context: Context,
        packageName: String,
        sizePx: Int = 36,
        verifyInstalled: Boolean = true,
    ): String? {
        if (packageName.isBlank()) return null
        if (verifyInstalled && !isAppInstalled(context, packageName)) {
            return null
        }
        iconCache[packageName]?.let { return it }
        val drawable = runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()
            ?: return null
        val encoded = encodeDrawableToPngDataUri(drawable, sizePx) ?: return null
        iconCache[packageName] = encoded
        return encoded
    }

    /** Copies [promptText] to the clipboard with a short user confirmation. */
    fun copyPrompt(context: Context, promptText: String) {
        PageState.copy(context, promptText)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, R.string.overlay_ai_prompt_copied, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Dispatches [promptText] to [target] (copy, system share sheet, or a configured external app).
     * Calls [onDockForExternal] immediately before launching another activity so the overlay docks
     * cleanly without resuming paused video playback.
     */
    fun dispatchHandoff(
        context: Context,
        target: AiTargetRef,
        externalApp: AiExternalApp?,
        promptText: String,
        onDockForExternal: () -> Unit,
    ): HandoffResult = when (target) {
        AiTargetRef.CopyPrompt -> {
            copyPrompt(context, promptText)
            HandoffResult.Copied
        }
        AiTargetRef.ShareSheet -> {
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, promptText)
            val chooser = Intent.createChooser(send, context.getString(R.string.overlay_ai_share_title))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            launchExternal(context, chooser, onDockForExternal)
        }
        is AiTargetRef.ExternalApp -> {
            val app = externalApp?.takeIf { it.isConfigured } ?: return HandoffResult.AppUnavailable
            dispatchToPackage(context, app.packageName, app.delivery, promptText, onDockForExternal)
        }
        AiTargetRef.Default, is AiTargetRef.ApiProfile -> HandoffResult.AppUnavailable
    }

    private fun dispatchToPackage(
        context: Context,
        packageName: String,
        mode: AiExternalDeliveryMode,
        promptText: String,
        onDockForExternal: () -> Unit,
    ): HandoffResult {
        val pm = context.packageManager
        fun processTextIntent(): Intent? {
            val base = Intent(Intent.ACTION_PROCESS_TEXT)
                .setType("text/plain")
                .setPackage(packageName)
            val match = queryIntent(pm, base).firstOrNull()?.activityInfo ?: return null
            return Intent(Intent.ACTION_PROCESS_TEXT)
                .setType("text/plain")
                .setComponent(ComponentName(match.packageName, match.name))
                .putExtra(Intent.EXTRA_PROCESS_TEXT, promptText)
                .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        fun sendIntent(): Intent? {
            val base = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .setPackage(packageName)
            val match = queryIntent(pm, base).firstOrNull()?.activityInfo ?: return null
            return Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .setComponent(ComponentName(match.packageName, match.name))
                .putExtra(Intent.EXTRA_TEXT, promptText)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        fun copyAndOpen(): HandoffResult {
            val launch = pm.getLaunchIntentForPackage(packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ?: return HandoffResult.AppUnavailable
            PageState.copy(context, promptText)
            val result = launchExternal(context, launch, onDockForExternal)
            if (result == HandoffResult.Launched) {
                Toast.makeText(context, R.string.overlay_ai_prompt_copied_opening, Toast.LENGTH_SHORT).show()
            }
            return result
        }

        return when (mode) {
            AiExternalDeliveryMode.AUTO -> {
                processTextIntent()?.let { intent ->
                    if (launchExternal(context, intent, onDockForExternal) == HandoffResult.Launched) {
                        return HandoffResult.Launched
                    }
                }
                sendIntent()?.let { intent ->
                    if (launchExternal(context, intent, onDockForExternal) == HandoffResult.Launched) {
                        return HandoffResult.Launched
                    }
                }
                copyAndOpen()
            }
            AiExternalDeliveryMode.PROCESS_TEXT -> {
                val intent = processTextIntent() ?: return HandoffResult.AppUnavailable
                launchExternal(context, intent, onDockForExternal)
            }
            AiExternalDeliveryMode.SEND -> {
                val intent = sendIntent() ?: return HandoffResult.AppUnavailable
                launchExternal(context, intent, onDockForExternal)
            }
            AiExternalDeliveryMode.COPY_AND_OPEN -> copyAndOpen()
        }
    }

    private fun launchExternal(
        context: Context,
        intent: Intent,
        onDockForExternal: () -> Unit,
    ): HandoffResult = try {
        context.startActivity(intent)
        onDockForExternal()
        HandoffResult.Launched
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "External AI app activity not found", e.redacted())
        HandoffResult.AppUnavailable
    } catch (e: SecurityException) {
        Log.w(TAG, "External AI app launch refused", e.redacted())
        HandoffResult.AppUnavailable
    }

    private fun resolveAppLabel(pm: PackageManager, packageName: String): String? = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(packageName, 0)
        }
        pm.getApplicationLabel(info).toString().trim().ifEmpty { null }
    }.getOrNull()

    private fun queryIntent(pm: PackageManager, intent: Intent): List<ResolveInfo> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
    }.getOrDefault(emptyList())

    private fun encodeDrawableToPngDataUri(drawable: Drawable, sizePx: Int): String? = runCatching {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(canvas)
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 90, out)) return null
            val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            "data:image/png;base64,$b64"
        } finally {
            bitmap.recycle()
        }
    }.getOrNull()
}
