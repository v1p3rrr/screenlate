package com.vpr.screenlate.overlay.capture

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.media.AudioRecordSource
import com.vpr.screenlate.overlay.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** System dialogs in the isolated library test package; no app data, audio playback or images are saved. */
@RunWith(AndroidJUnit4::class)
class CapturePermissionDeviceTest {
    @Test
    fun screenshotSurvivesAudioDenialAndReusesProjectionAfterGrant() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // Gradle connectedDebugAndroidTest installs with -g (granting RECORD_AUDIO); the CI workflow runs this test
        // separately with `adb install -r -t` so the real denial/grant flow is exercised.
        assumeTrue(
            "RECORD_AUDIO must start denied (install the test APK without -g)",
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_DENIED,
        )
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val originalFlags = automation.serviceInfo.flags
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val projection = screenshotAfterRevokedConsent(context, automation, scope)
            assertThat(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)).isEqualTo(PackageManager.PERMISSION_DENIED)
            captureFrame(context, automation, projection, "after-retry")

            val denied = scope.async { MediaProjectionHolder.getOrCreate(context, isRecording = true) }
            respondToAudioPermission(automation, allow = false)
            assertThat(withTimeout(10_000) { denied.await() }).isNull()
            assertThat(MediaProjectionHolder.hasActiveProjection).isTrue()
            assertThat(withContext(Dispatchers.Main) { MediaProjectionHolder.getOrCreate(context) }).isSameInstanceAs(projection)
            captureAdditionalFrame(context, automation, projection, "after-audio-denial")

            val allowed = scope.async { MediaProjectionHolder.getOrCreate(context, isRecording = true) }
            respondToAudioPermission(automation, allow = true)
            assertThat(withTimeout(10_000) { allowed.await() }).isSameInstanceAs(projection)
            assertThat(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)).isEqualTo(PackageManager.PERMISSION_GRANTED)
            captureWhileAudioActive(context, automation, projection, "while-audio-active")
            withContext(Dispatchers.Main) { MediaProjectionService.updateRecordingState(isRecording = true) }
            if (Build.VERSION.SDK_INT < 33) awaitNotification(context, R.string.overlay_recording_notification_title)
            withContext(Dispatchers.Main) { MediaProjectionService.updateRecordingState(isRecording = false) }
            if (Build.VERSION.SDK_INT < 33) awaitNotification(context, R.string.overlay_capture_notification_title)
            assertThat(MediaProjectionHolder.hasActiveProjection).isTrue()
            captureAdditionalFrame(context, automation, projection, "after-recording-stop")

            withContext(Dispatchers.Main) { MediaProjectionHolder.stop(context) }
            val audioFirst = scope.async { MediaProjectionHolder.getOrCreate(context, isRecording = true) }
            clickSystemButton(automation, setOf("android:id/button1", "com.android.systemui:id/start"))
            val audioProjection = checkNotNull(withTimeout(10_000) { audioFirst.await() })
            assertThat(withContext(Dispatchers.Main) { MediaProjectionHolder.getOrCreate(context) }).isSameInstanceAs(audioProjection)
            captureWhileAudioActive(context, automation, audioProjection, "audio-first")
            withContext(Dispatchers.Main) { MediaProjectionService.updateRecordingState(isRecording = false) }
            captureAdditionalFrame(context, automation, audioProjection, "after-audio-first")
        } finally {
            withContext(Dispatchers.Main) {
                MediaProjectionHolder.stop(context)
            }
            scope.cancel()
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    private suspend fun awaitNotification(context: Context, titleRes: Int) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val title = context.getString(titleRes)
        withTimeout(5000) {
                while (manager.activeNotifications.none { it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() == title }) {
                delay(50)
            }
        }
    }

    @Test
    fun modernCapturerAcquiresRealWindowFramesWithoutMediaProjection() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 30)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val component = android.content.ComponentName(context, LegacyCaptureAccessibilityService::class.java)
        val previousServices = secureSetting(automation, "enabled_accessibility_services")
        val previousEnabled = secureSetting(automation, "accessibility_enabled")
        try {
            shell(automation, "settings put secure accessibility_enabled 1")
            shell(automation, "settings put secure enabled_accessibility_services ${component.flattenToString()}")
            val service = withTimeout(15_000) {
                while (LegacyCaptureAccessibilityService.active == null) delay(50)
                LegacyCaptureAccessibilityService.active!!
            }
            val capturer = ModernAccessibilityCapturer(service, java.util.concurrent.Executor { it.run() })
            assertThat(MediaProjectionHolder.hasActiveProjection).isFalse()
            repeat(2) {
                val captured = withTimeout(10_000) { capturer.capture(0, 0) { it() } }
                assertThat(captured.bitmap.width).isGreaterThan(0)
                assertThat(captured.bitmap.height).isGreaterThan(0)
                captured.bitmap.recycle()
                delay(400)
            }
            assertThat(MediaProjectionHolder.hasActiveProjection).isFalse()
        } finally {
            secureSetting(automation, "enabled_accessibility_services", previousServices)
            secureSetting(automation, "accessibility_enabled", previousEnabled)
        }
    }

    @Test
    fun legacyCapturerAcquiresRealFramesAndReusesConsent() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT in 24..29)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val originalFlags = automation.serviceInfo.flags
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val component = android.content.ComponentName(context, LegacyCaptureAccessibilityService::class.java)
        val previousServices = secureSetting(automation, "enabled_accessibility_services")
        val previousEnabled = secureSetting(automation, "accessibility_enabled")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            shell(automation, "settings put secure accessibility_enabled 1")
            shell(automation, "settings put secure enabled_accessibility_services ${component.flattenToString()}")
            val service = withTimeout(15_000) {
                while (LegacyCaptureAccessibilityService.active == null) delay(50)
                LegacyCaptureAccessibilityService.active!!
            }
            val capturer = LegacyMediaProjectionCapturer(service)
            val first = scope.async { capturer.capture(0, 0) { it() } }
            if (Build.VERSION.SDK_INT >= 29) {
                clickSystemButton(automation, setOf("android:id/button1", "com.android.systemui:id/start"))
            } else {
                clickLegacyConsentByCoordinates(automation, context)
            }
            val expectedWidth = realDisplayMetrics(context).widthPixels
            val expectedHeight = realDisplayMetrics(context).heightPixels
            withTimeout(10_000) { first.await() }.bitmap.let {
                assertThat(it.width).isEqualTo(expectedWidth)
                assertThat(it.height).isEqualTo(expectedHeight)
            }
            val second = withTimeout(5_000) { capturer.capture(0, 0) { it() } }
            assertThat(second.bitmap.width).isEqualTo(expectedWidth)
            assertThat(second.bitmap.height).isEqualTo(expectedHeight)
            assertThat(MediaProjectionHolder.hasActiveProjection).isTrue()
        } finally {
            withContext(Dispatchers.Main) { MediaProjectionHolder.stop(context) }
            secureSetting(automation, "enabled_accessibility_services", previousServices)
            secureSetting(automation, "accessibility_enabled", previousEnabled)
            scope.cancel()
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    private fun secureSetting(automation: UiAutomation, name: String): String =
        shell(automation, "settings get secure $name").trim().takeUnless { it == "null" }.orEmpty()

    private fun secureSetting(automation: UiAutomation, name: String, value: String) {
        shell(automation, if (value.isEmpty()) "settings delete secure $name" else "settings put secure $name $value")
    }

    private fun shell(automation: UiAutomation, command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    /** Older emulator images expose no usable accessibility nodes for system consent. */
    private suspend fun clickLegacyConsentByCoordinates(automation: UiAutomation, context: Context) {
        withTimeout(10_000) {
            while (true) {
                val activity = withContext(Dispatchers.IO) { shell(automation, "dumpsys activity activities") }
                if (activity.lineSequence().any {
                    it.contains("mResumedActivity:") && it.contains("MediaProjectionPermissionActivity")
                }) break
                delay(50)
            }
        }
        delay(300)
        val metrics = realDisplayMetrics(context)
        val x = metrics.widthPixels * (if (Build.VERSION.SDK_INT <= 28) 780 else 802) / 1000
        val y = metrics.heightPixels * (if (Build.VERSION.SDK_INT <= 28) 557 else 639) / 1000
        withContext(Dispatchers.IO) { shell(automation, "input tap $x $y") }
    }

    private fun realDisplayMetrics(context: Context): android.util.DisplayMetrics =
        android.util.DisplayMetrics().also { metrics ->
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(metrics)
        }

    private suspend fun captureWhileAudioActive(
        context: Context,
        automation: UiAutomation,
        projection: MediaProjection,
        stage: String,
    ) {
        val source = withContext(Dispatchers.IO) { checkNotNull(AudioRecordSource.create(projection)) }
        try {
            assertThat(withContext(Dispatchers.IO) { source.start() }).isTrue()
            captureAdditionalFrame(context, automation, projection, stage)
        } finally {
            withContext(Dispatchers.IO) { source.stop(); source.close() }
        }
    }

    /** Android 14+ allows one VirtualDisplay per projection; production stops modern projections after audio capture. */
    private suspend fun captureAdditionalFrame(
        context: Context,
        automation: UiAutomation,
        projection: MediaProjection,
        stage: String,
    ) {
        if (Build.VERSION.SDK_INT < 34) captureFrame(context, automation, projection, stage)
    }

    private suspend fun screenshotAfterRevokedConsent(
        context: Context,
        automation: UiAutomation,
        scope: CoroutineScope,
    ): MediaProjection {
        val first = scope.async { MediaProjectionHolder.getOrCreate(context) }
        clickSystemButton(automation, setOf("android:id/button1", "com.android.systemui:id/start"))
        val projection = checkNotNull(withTimeout(10_000) { first.await() })
        captureFrame(context, automation, projection, "initial")
        val pending = scope.async { MediaProjectionHolder.getOrCreate(context, isRecording = true) }
        awaitAudioPermission(automation)
        withContext(Dispatchers.Main) { projection.stop() }
        try {
            assertThat(withTimeout(5000) { pending.await() }).isNull()
        } catch (error: TimeoutCancellationException) {
            throw AssertionError("Pending audio permission request did not unwind after projection.stop()", error)
        }
        // The platform callback that clears the holder is asynchronous on recent Android versions.
        try {
            withTimeout(5000) { while (MediaProjectionHolder.hasActiveProjection) delay(50) }
        } catch (error: TimeoutCancellationException) {
            throw AssertionError("MediaProjectionHolder did not clear after projection.stop()", error)
        }
        assertThat(MediaProjectionHolder.hasActiveProjection).isFalse()
        assertThat(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)).isEqualTo(PackageManager.PERMISSION_DENIED)

        val retry = scope.async { MediaProjectionHolder.getOrCreate(context) }
        clickSystemButton(automation, setOf("android:id/button1", "com.android.systemui:id/start"))
        return checkNotNull(withTimeout(10_000) { retry.await() }).also {
            assertThat(it).isNotSameInstanceAs(projection)
        }
    }

    /**
     * Mirrors the legacy screenshot backend (API 24-29): acquire one frame, then release the display.
     * On API 34+, screenshots use ModernAccessibilityCapturer (never MediaProjection VirtualDisplay), and headless
     * SwiftShader emulators can stall without pushing a mirrored frame; AudioRecordSource verifies the live projection.
     */
    private suspend fun captureFrame(
        context: Context,
        automation: UiAutomation,
        projection: MediaProjection,
        stage: String,
    ) {
        if (Build.VERSION.SDK_INT >= 34) {
            assertThat(MediaProjectionHolder.hasActiveProjection).isTrue()
            return
        }
        val metrics = realDisplayMetrics(context)
        val width = ((metrics.widthPixels / 4) and 1.inv()).coerceAtLeast(64)
        val height = ((metrics.heightPixels / 4) and 1.inv()).coerceAtLeast(64)
        val densityDpi = metrics.densityDpi.coerceAtLeast(160)
        val captured = CompletableDeferred<Unit>()
        val thread = HandlerThread("capture-frame-$stage").apply { start() }
        val handler = Handler(thread.looper)
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        var display: android.hardware.display.VirtualDisplay? = null
        try {
            reader.setOnImageAvailableListener({
                runCatching { it.acquireLatestImage() }.getOrNull()?.let { image -> image.close(); captured.complete(Unit) }
            }, handler)
            display = withContext(Dispatchers.Main) {
                projection.createVirtualDisplay(
                    "permission-fixture", width, height, densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.surface, null, handler,
                )
            }
            assertThat(display).isNotNull()
            // Headless emulators with animations disabled may stay completely static until a frame is composited.
            try {
                coroutineScope {
                    val nudger = launch(Dispatchers.IO) {
                        delay(400)
                        var x = 10f
                        while (!captured.isCompleted) {
                            val now = SystemClock.uptimeMillis()
                            val hover = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, x, 10f, 0)
                            hover.source = InputDevice.SOURCE_MOUSE
                            try {
                                automation.injectInputEvent(hover, false)
                            } finally {
                                hover.recycle()
                            }
                            x = if (x == 10f) 11f else 10f
                            delay(400)
                        }
                    }
                    try {
                        withTimeout(10_000) { captured.await() }
                    } finally {
                        nudger.cancel()
                    }
                }
            } catch (error: TimeoutCancellationException) {
                throw AssertionError(
                    "captureFrame($stage) timed out waiting for VirtualDisplay frame " +
                        "(${width}x$height@${densityDpi}dpi, active=${MediaProjectionHolder.hasActiveProjection})",
                    error,
                )
            }
        } finally {
            display?.release()
            reader.setOnImageAvailableListener(null, null)
            reader.close()
            thread.quitSafely()
        }
    }

    /**
     * Clicks the system permission button by view ID. On Android 14+, GrantPermissionsActivity marks its views
     * accessibilityDataSensitive (hiding them from UiAutomation), so we fall back to computing the button's exact
     * screen center from `dumpsys activity top` + `dumpsys window windows` and tapping it directly.
     */
    private suspend fun respondToAudioPermission(automation: UiAutomation, allow: Boolean) {
        awaitAudioPermission(automation)
        val buttons = if (allow) {
            listOf("permission_allow_foreground_only_button", "permission_allow_button")
        } else {
            listOf("permission_deny_button", "permission_deny_and_dont_ask_again_button")
        }
        val ids = listOf("com.android.permissioncontroller", "com.google.android.permissioncontroller")
            .flatMap { pkg -> buttons.map { "$pkg:id/$it" } }.toSet()
        val labels = if (allow) {
            listOf("While using the app", "Allow")
        } else {
            listOf("Don't allow", "Don\u2019t allow", "Deny")
        }
        if (Build.VERSION.SDK_INT == 29) {
            clickSystemButton(automation, ids, labels)
            return
        }
        tapPermissionButtonByDumpsys(automation, buttons)
    }

    private suspend fun tapPermissionButtonByDumpsys(automation: UiAutomation, buttonNames: List<String>) {
        // Android 12+ appends `aid=...` after the view ID inside `{...}`.
        val viewLine = Regex("""^(\s+)\S+\{[^ ]+\s+([VIG])\S+\s+\S+\s+(-?\d+),(-?\d+)-(-?\d+),(-?\d+)(?:\s+#[0-9a-fA-F]+\s+([^\s}]+))?[^}]*\}""")
        val frameRegex = Regex("""(?:mFrame|frame)=\[(\d+),(\d+)\]\[(\d+),(\d+)\]""")
        data class Node(val indent: Int, val left: Int, val top: Int)
        data class Match(val relX: Int, val relY: Int, val rootW: Int, val rootH: Int)

        val point = withTimeout(10_000) {
            while (true) {
                val topDump = withContext(Dispatchers.IO) { shell(automation, "dumpsys activity top") }
                var inHierarchy = false
                var rootIndent = -1
                var rootW = 0
                var rootH = 0
                val stack = ArrayList<Node>()
                var found: Match? = null
                for (line in topDump.lineSequence()) {
                    if (line.contains("View Hierarchy:")) {
                        inHierarchy = true
                        rootIndent = -1
                        rootW = 0
                        rootH = 0
                        stack.clear()
                        continue
                    }
                    if (!inHierarchy) continue
                    val m = viewLine.find(line)
                    if (m == null) {
                        if (line.isNotBlank() && !line.contains("DecorView@") && line.takeWhile { it == ' ' }.length <= 4) {
                            inHierarchy = false
                        }
                        continue
                    }
                    val indent = m.groupValues[1].length
                    val vis = m.groupValues[2]
                    val l = m.groupValues[3].toInt()
                    val t = m.groupValues[4].toInt()
                    val r = m.groupValues[5].toInt()
                    val b = m.groupValues[6].toInt()
                    val id = m.groupValues[7]
                    if (rootIndent < 0) {
                        rootIndent = indent
                        rootW = r - l
                        rootH = b - t
                    }
                    while (stack.isNotEmpty() && stack.last().indent >= indent) stack.removeAt(stack.lastIndex)
                    val absL = stack.sumOf { it.left } + l
                    val absT = stack.sumOf { it.top } + t
                    stack.add(Node(indent, l, t))
                    if (vis == "V" && r > l && b > t && buttonNames.any { id.endsWith("/$it") }) {
                        found = Match(absL + (r - l) / 2, absT + (b - t) / 2, rootW, rootH)
                        break
                    }
                }
                if (found != null) {
                    val winDump = withContext(Dispatchers.IO) { shell(automation, "dumpsys window windows") }
                    val frames = ArrayList<IntArray>()
                    var inGrantWindow = false
                    var windowVisible = false
                    var pendingFrame: IntArray? = null
                    fun flushWindow() {
                        if (inGrantWindow && windowVisible && pendingFrame != null) {
                            frames.add(pendingFrame!!)
                        }
                        inGrantWindow = false
                        windowVisible = false
                        pendingFrame = null
                    }
                    for (line in winDump.lineSequence()) {
                        if (line.trimStart().startsWith("Window #")) {
                            flushWindow()
                            inGrantWindow = line.contains("GrantPermissionsActivity")
                            continue
                        }
                        if (!inGrantWindow) continue
                        if (line.contains("mViewVisibility=0x0")) windowVisible = true
                        if (pendingFrame == null) {
                            frameRegex.find(line)?.let { fm ->
                                pendingFrame = intArrayOf(
                                    fm.groupValues[1].toInt(),
                                    fm.groupValues[2].toInt(),
                                    fm.groupValues[3].toInt(),
                                    fm.groupValues[4].toInt(),
                                )
                            }
                        }
                    }
                    flushWindow()
                    val matched = frames.firstOrNull { (it[2] - it[0]) == found.rootW && (it[3] - it[1]) == found.rootH }
                        ?: frames.lastOrNull()
                    if (matched != null) {
                        return@withTimeout (matched[0] + found.relX) to (matched[1] + found.relY)
                    }
                }
                delay(100)
            }
            @Suppress("UNREACHABLE_CODE")
            0 to 0
        }
        withContext(Dispatchers.IO) { shell(automation, "input tap ${point.first} ${point.second}") }
    }

    private suspend fun awaitAudioPermission(automation: UiAutomation) {
        withTimeout(10_000) {
            while (true) {
                val ready = withContext(Dispatchers.IO) {
                    ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("dumpsys activity activities"))
                        .bufferedReader().useLines { lines ->
                            lines.any { it.contains("ResumedActivity") && it.contains("GrantPermissionsActivity") }
                        }
                }
                if (ready) break
                delay(50)
            }
        }
    }

    private suspend fun tryClickSystemButton(
        automation: UiAutomation,
        ids: Set<String>,
        labels: List<String> = emptyList(),
        timeoutMs: Long = 10_000,
    ): Boolean = try {
        withTimeout<Boolean>(timeoutMs) {
            while (true) {
                val windows = automation.windows
                val activeRoot = automation.rootInActiveWindow
                try {
                    val roots = buildList {
                        if (activeRoot != null) add(activeRoot)
                        for (window in windows) {
                            window.root?.let(::add)
                        }
                    }
                    try {
                        for (root in roots) {
                            for (id in ids) {
                                val nodes = root.findAccessibilityNodeInfosByViewId(id)
                                try {
                                    val button = nodes.firstOrNull { it.isEnabled && it.isClickable }
                                    if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return@withTimeout true
                                } finally { nodes.forEach { @Suppress("DEPRECATION") it.recycle() } }
                            }
                            for (label in labels) {
                                val nodes = root.findAccessibilityNodeInfosByText(label)
                                try {
                                    val button = nodes.firstOrNull { it.isEnabled && it.isClickable }
                                    if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return@withTimeout true
                                } finally { nodes.forEach { @Suppress("DEPRECATION") it.recycle() } }
                            }
                        }
                    } finally {
                        roots.forEach { @Suppress("DEPRECATION") it.recycle() }
                    }
                } finally { windows.forEach { @Suppress("DEPRECATION") it.recycle() } }
                delay(50)
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }
    } catch (_: TimeoutCancellationException) {
        false
    }

    private suspend fun clickSystemButton(
        automation: UiAutomation,
        ids: Set<String>,
        labels: List<String> = listOf("Start now", "START NOW"),
    ) {
        if (!tryClickSystemButton(automation, ids, labels, timeoutMs = 10_000)) {
            throw AssertionError("System consent button unavailable: ${ids.joinToString()}")
        }
    }
}
