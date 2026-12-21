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
import kotlinx.coroutines.withTimeoutOrNull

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
    class AudioPermissionBlocked : CaptureException("Audio recording permission is permanently denied")
}

interface ScreenCapturer {
    /** [withoutOverlays] runs the display capture, which shows every window, with the app's overlays hidden. */
    suspend fun capture(
        pointX: Int,
        pointY: Int,
        multiWindowCapture: Boolean = false,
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
        multiWindowCapture: Boolean,
        withoutOverlays: suspend (displayCapture: suspend () -> CapturedScreen) -> CapturedScreen,
    ): CapturedScreen {
        val started = SystemClock.elapsedRealtime()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (multiWindowCapture && hasMultipleAppWindows(collectAppWindowSnapshots(service), service.packageName.orEmpty())) {
                return withoutOverlays { captureDisplay() }.also { log("display", it, started) }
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

    /** The system rate-limits screenshots; Android 11 uses a longer interval than later versions. */
    private suspend fun withIntervalRetry(request: (TakeScreenshotCallback) -> Unit): Bitmap {
        repeat(2) { attempt ->
            var received: Result? = null
            val result = try {
                withTimeoutOrNull(CALLBACK_TIMEOUT_MS) {
                    takeOnce(request).also { received = it }
                } ?: throw CaptureException.Failed(-1)
            } catch (e: Exception) {
                (received as? Result.Success)?.bitmap?.recycle()
                throw e
            }
            when (result) {
                is Result.Success -> return result.bitmap
                is Result.Error -> when {
                    result.code == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && attempt == 0 ->
                        delay(if (Build.VERSION.SDK_INT == Build.VERSION_CODES.R) ANDROID_11_INTERVAL_MS else INTERVAL_MS)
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
                        val bitmap = try {
                            screenshot.hardwareBuffer.use { buffer ->
                                val hardware = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                try {
                                    hardware?.copy(Bitmap.Config.ARGB_8888, false)
                                } finally {
                                    hardware?.recycle()
                                }
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Reading screenshot buffer failed", e)
                            null
                        }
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
        const val ANDROID_11_INTERVAL_MS = 1050L
        const val CALLBACK_TIMEOUT_MS = 4000L
    }
}

internal data class AppWindowSnapshot(
    val width: Int,
    val height: Int,
    val isInPip: Boolean,
    val packageName: String?,
)

/**
 * Returns true on API 34+ when multiple application windows (split-screen, freeform mini-windows, OEM workbench) or a
 * picture-in-picture window are visible on the default display; system panels and overlays are ignored.
 */
internal fun hasMultipleAppWindows(windows: List<AppWindowSnapshot>, ownPackage: String): Boolean {
    val visibleApps = windows.filter { it.width > 0 && it.height > 0 && it.packageName != ownPackage }
    return visibleApps.size > 1 || visibleApps.any { it.isInPip }
}

private fun collectAppWindowSnapshots(service: AccessibilityService): List<AppWindowSnapshot> {
    val bounds = Rect()
    return runCatching { service.windows }.getOrNull().orEmpty()
        .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        .map { window ->
            window.getBoundsInScreen(bounds)
            val inPip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) window.isInPictureInPictureMode else false
            val pkg = runCatching { window.root?.packageName?.toString() }.getOrNull()
            AppWindowSnapshot(
                width = bounds.width(),
                height = bounds.height(),
                isInPip = inPip,
                packageName = pkg,
            )
        }
}
