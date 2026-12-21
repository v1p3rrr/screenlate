package com.vpr.screenlate.overlay.translate

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.vpr.screenlate.core.ai.AiExternalApp
import com.vpr.screenlate.core.ai.AiExternalDeliveryMode
import com.vpr.screenlate.core.ai.AiTargetRef
import com.vpr.screenlate.overlay.ai.AiExternalHandoff
import com.vpr.screenlate.overlay.ai.HandoffResult

/** An installed external translator app discovered via [PackageManager]. */
data class InstalledTranslatorApp(
    val packageName: String,
    val label: String,
)

/**
 * Curated external Android translator apps that support compact text handoff via
 * `ACTION_PROCESS_TEXT` / `ACTION_SEND`. Only apps actually installed on the device are surfaced,
 * using their live system icon and localized label from [PackageManager].
 */
object ExternalTranslatorApps {
    enum class Known(val packageName: String, val fallbackLabel: String) {
        DEEPL("com.deepl.mobiletranslator", "DeepL"),
        PAPAGO("com.naver.labs.translator", "Papago"),
        YANDEX("ru.yandex.translate", "Yandex Translate"),
    }

    const val MENU_ID_PREFIX = "ext:"

    /** Returns supported translator apps currently installed and accepting `text/plain` handoff. */
    fun queryInstalled(context: Context): List<InstalledTranslatorApp> {
        val pm = context.packageManager
        return Known.entries.mapNotNull { known ->
            if (!AiExternalHandoff.isAppInstalled(context, known.packageName)) return@mapNotNull null
            if (!supportsTextHandoff(pm, known.packageName)) return@mapNotNull null
            val label = resolveLabel(pm, known.packageName) ?: known.fallbackLabel
            InstalledTranslatorApp(packageName = known.packageName, label = label)
        }
    }

    /** Human-readable name for [packageName], falling back to the known label when uninstalled. */
    fun displayName(context: Context, packageName: String): String {
        val pm = context.packageManager
        return resolveLabel(pm, packageName)
            ?: Known.entries.firstOrNull { it.packageName == packageName }?.fallbackLabel
            ?: packageName
    }

    /** Sends raw [sentence] to the external translator [packageName] (`PROCESS_TEXT` -> `SEND` -> copy & open). */
    fun launch(
        context: Context,
        packageName: String,
        sentence: String,
        onDockForExternal: () -> Unit,
    ): HandoffResult {
        val trimmed = sentence.trim()
        if (trimmed.isEmpty() || !AiExternalHandoff.isAppInstalled(context, packageName)) {
            return HandoffResult.AppUnavailable
        }
        val app = AiExternalApp(
            id = packageName,
            packageName = packageName,
            label = displayName(context, packageName),
            delivery = AiExternalDeliveryMode.AUTO,
        )
        return AiExternalHandoff.dispatchHandoff(
            context = context,
            target = AiTargetRef.ExternalApp(packageName),
            externalApp = app,
            promptText = trimmed,
            onDockForExternal = onDockForExternal,
        )
    }

    private fun supportsTextHandoff(pm: PackageManager, packageName: String): Boolean {
        val processText = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain").setPackage(packageName)
        if (queryActivities(pm, processText).isNotEmpty()) return true
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(packageName)
        return queryActivities(pm, send).isNotEmpty()
    }

    private fun queryActivities(pm: PackageManager, intent: Intent) = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
    }.getOrDefault(emptyList())

    private fun resolveLabel(pm: PackageManager, packageName: String): String? = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(packageName, 0)
        }
        pm.getApplicationLabel(info).toString().trim().ifEmpty { null }
    }.getOrNull()
}
