package com.vpr.screenlate.overlay.capture

import android.annotation.SuppressLint
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import com.vpr.screenlate.core.common.log.Log
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * A screenshot and where it sits on the screen.
 *
 * @property left x of the bitmap's top-left corner in screen coordinates.
 */
class CapturedScreen(val bitmap: Bitmap, val left: Int, val top: Int)

sealed class CaptureException(message: String) : Exception(message) {
    class SecureWindow : CaptureException("The app blocks screenshots")
    class Failed(code: Int) : CaptureException("Screenshot failed with code $code")
    class ConsentDenied : CaptureException("Screenshot consent was not granted")
}

interface ScreenCapturer {
    /** [withoutOverlays] runs the display capture, which shows every window, with the app's overlays hidden. */
    suspend fun capture(
        pointX: Int,
        pointY: Int,
        withoutOverlays: suspend (displayCapture: suspend () -> CapturedScreen) -> CapturedScreen,
    ): CapturedScreen

    companion object {
        fun create(service: AccessibilityService, executor: Executor): ScreenCapturer =
            create(service, executor, Build.VERSION.SDK_INT)

        @SuppressLint("NewApi")
        internal fun create(service: AccessibilityService, executor: Executor, sdk: Int): ScreenCapturer =
            if (sdk >= Build.VERSION_CODES.R) {
                ModernAccessibilityCapturer(service, executor)
            } else {
                LegacyMediaProjectionCapturer(service)
            }
    }
}

/**
 * Takes screenshots through the accessibility service on API 30+. The system calls back on [executor], where the
 * screenshot is copied into a bitmap; a thread other than the main one keeps the copy from holding up the overlay.
 *
 * On API 34+ only the app window under the given point is captured, so our own overlays never appear in the image.
 * Older versions, and the fallback when no window is found or its capture fails, capture the whole display; the
 * caller hides the overlays around that capture (see [capture]).
 */
@RequiresApi(Build.VERSION_CODES.R)
class ModernAccessibilityCapturer(
    private val service: AccessibilityService,
    private val executor: Executor,
) : ScreenCapturer {

    override suspend fun capture(
        pointX: Int,
        pointY: Int,
        withoutOverlays: suspend (displayCapture: suspend () -> CapturedScreen) -> CapturedScreen,
    ): CapturedScreen {
        val started = SystemClock.elapsedRealtime()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val snapshots = collectWindowSnapshots(service)
            val multiReason = detectMultiWindowCaptureReason(snapshots, service.packageName.orEmpty())
            Log.i(
                TAG,
                "Capture scan aim=($pointX,$pointY) multi=$multiReason windows=[${snapshots.joinToString("; ") { it.formatForLog() }}]",
            )
            if (multiReason != null) {
                return withoutOverlays { captureDisplay() }.also { log("display:$multiReason", it, started) }
            }
            val window = findAppWindow(pointX, pointY)
            if (window != null) {
                val bounds = Rect().also(window::getBoundsInScreen)
                try {
                    return captureWindow(window.id, bounds).also { log("window", it, started) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: CaptureException.SecureWindow) {
                    Log.i(TAG, "The window forbids screenshots")
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Window capture failed, falling back to display capture", e)
                }
            }
        }
        return withoutOverlays { captureDisplay() }.also { log("display", it, started) }
    }

    private fun log(kind: String, shot: CapturedScreen, started: Long) {
        Log.d(TAG, "Captured the $kind, ${shot.bitmap.width}x${shot.bitmap.height}, in ${SystemClock.elapsedRealtime() - started} ms")
    }

    private fun findAppWindow(x: Int, y: Int): AccessibilityWindowInfo? {
        val appWindows = runCatching { service.windows }.getOrNull().orEmpty()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val bounds = Rect()
        return appWindows
            .filter { window -> window.getBoundsInScreen(bounds); bounds.contains(x, y) }
            .maxByOrNull { it.layer }
            ?: appWindows.firstOrNull { it.isActive }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun captureWindow(windowId: Int, bounds: Rect): CapturedScreen =
        withIntervalRetry { callback -> service.takeScreenshotOfWindow(windowId, executor, callback) }
            .let { CapturedScreen(it, bounds.left, bounds.top) }

    private suspend fun captureDisplay(): CapturedScreen =
        withIntervalRetry { callback -> service.takeScreenshot(Display.DEFAULT_DISPLAY, executor, callback) }
            .let { CapturedScreen(it, 0, 0) }

    /** The system rejects screenshots taken less than ~333 ms apart; retry once after waiting. */
    private suspend fun withIntervalRetry(request: (TakeScreenshotCallback) -> Unit): Bitmap {
        repeat(2) { attempt ->
            when (val result = takeOnce(request)) {
                is Result.Success -> return result.bitmap
                is Result.Error -> when {
                    result.code == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && attempt == 0 ->
                        delay(INTERVAL_MS)
                    result.code == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ->
                        throw CaptureException.SecureWindow()
                    else -> throw CaptureException.Failed(result.code)
                }
            }
        }
        throw CaptureException.Failed(AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT)
    }

    private suspend fun takeOnce(request: (TakeScreenshotCallback) -> Unit): Result =
        suspendCancellableCoroutine { continuation ->
            request(
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val buffer = screenshot.hardwareBuffer
                        val bitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                            ?.copy(Bitmap.Config.ARGB_8888, false)
                        buffer.close()
                        val result = if (bitmap != null) Result.Success(bitmap) else Result.Error(-1)
                        // A screenshot that nobody waits for any more is freed at once.
                        continuation.resume(result) { _, value, _ -> (value as? Result.Success)?.bitmap?.recycle() }
                    }

                    override fun onFailure(errorCode: Int) {
                        continuation.resume(Result.Error(errorCode))
                    }
                },
            )
        }

    private sealed interface Result {
        class Success(val bitmap: Bitmap) : Result
        class Error(val code: Int) : Result
    }

    private companion object {
        const val TAG = "ScreenCapturer"
        const val INTERVAL_MS = 350L
    }
}

internal data class WindowSnapshot(
    val displayId: Int,
    val id: Int,
    val type: Int,
    val layer: Int,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val isActive: Boolean,
    val isFocused: Boolean,
    val isInPip: Boolean,
    val packageName: String?,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    fun formatForLog(): String = buildString {
        append('d').append(displayId)
        append(":id=").append(id)
        append(" type=").append(windowTypeName(type))
        append(" layer=").append(layer)
        append(" [").append(left).append(',').append(top).append('-').append(right).append(',').append(bottom).append(']')
        if (isActive) append(" active")
        if (isFocused) append(" focused")
        if (isInPip) append(" pip")
        packageName?.let { append(" pkg=").append(it) }
    }
}

private const val FLOATING_MIN_SIDE_PX = 200
private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
private const val TYPE_MAGNIFICATION_OVERLAY_COMPAT = 6

internal fun windowTypeName(type: Int): String = when (type) {
    AccessibilityWindowInfo.TYPE_APPLICATION -> "APP"
    AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "IME"
    AccessibilityWindowInfo.TYPE_SYSTEM -> "SYS"
    AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> "A11Y"
    AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER -> "DIV"
    TYPE_MAGNIFICATION_OVERLAY_COMPAT -> "MAG"
    else -> type.toString()
}

/**
 * Experimental heuristic for API 34+ to use whole-display capture when multiple app windows, PiP, secondary-display
 * windows, or non-SystemUI floating popups are present on screen.
 */
internal fun detectMultiWindowCaptureReason(windows: List<WindowSnapshot>, ownPackage: String): String? {
    val visibleApps = windows.filter {
        it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
            it.width > 0 &&
            it.height > 0 &&
            it.packageName != ownPackage
    }
    val defaultApps = visibleApps.filter { it.displayId == Display.DEFAULT_DISPLAY }
    if (visibleApps.any { it.isInPip }) return "pip"
    if (defaultApps.size > 1) return "multi_app(${defaultApps.size})"
    val otherDisplays = visibleApps.mapNotNull { it.displayId.takeIf { id -> id != Display.DEFAULT_DISPLAY } }.distinct()
    if (otherDisplays.isNotEmpty()) return "other_display(${otherDisplays.joinToString(",")})"
    val floating = windows.firstOrNull {
        it.displayId == Display.DEFAULT_DISPLAY &&
            it.type != AccessibilityWindowInfo.TYPE_APPLICATION &&
            it.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
            it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY &&
            it.type != AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER &&
            it.type != TYPE_MAGNIFICATION_OVERLAY_COMPAT &&
            !it.packageName.isNullOrBlank() &&
            it.packageName != ownPackage &&
            it.packageName != SYSTEM_UI_PACKAGE &&
            it.width >= FLOATING_MIN_SIDE_PX &&
            it.height >= FLOATING_MIN_SIDE_PX
    }
    return floating?.let { "floating_${windowTypeName(it.type)}" }
}

@RequiresApi(Build.VERSION_CODES.R)
private fun collectWindowSnapshots(service: AccessibilityService): List<WindowSnapshot> {
    val snapshots = mutableListOf<WindowSnapshot>()
    val byDisplay = runCatching { service.windowsOnAllDisplays }.getOrNull()
    if (byDisplay != null && byDisplay.size() > 0) {
        for (i in 0 until byDisplay.size()) {
            val displayId = byDisplay.keyAt(i)
            val list = byDisplay.valueAt(i).orEmpty()
            for (window in list) {
                snapshots += snapshotWindow(window, displayId)
            }
        }
        return snapshots
    }
    val defaultWindows = runCatching { service.windows }.getOrNull().orEmpty()
    for (window in defaultWindows) {
        snapshots += snapshotWindow(window, window.displayId)
    }
    return snapshots
}

@RequiresApi(Build.VERSION_CODES.R)
private fun snapshotWindow(window: AccessibilityWindowInfo, fallbackDisplayId: Int): WindowSnapshot {
    val bounds = Rect().also(window::getBoundsInScreen)
    val inPip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) window.isInPictureInPictureMode else false
    val pkg = runCatching { window.root?.packageName?.toString() }.getOrNull()
    val displayId = runCatching { window.displayId }.getOrDefault(fallbackDisplayId)
    return WindowSnapshot(
        displayId = displayId,
        id = window.id,
        type = window.type,
        layer = window.layer,
        left = bounds.left,
        top = bounds.top,
        right = bounds.right,
        bottom = bounds.bottom,
        isActive = window.isActive,
        isFocused = window.isFocused,
        isInPip = inPip,
        packageName = pkg,
    )
}
