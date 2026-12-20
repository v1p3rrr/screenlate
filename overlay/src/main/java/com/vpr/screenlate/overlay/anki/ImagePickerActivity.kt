package com.vpr.screenlate.overlay.anki

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ext.SdkExtensions
import android.provider.MediaStore
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Transparent single-use Activity that opens the system Photo Picker / image chooser from the overlay service,
 * copies the chosen image into an app-private temp file while URI permissions are live, and returns it to the caller.
 */
class ImagePickerActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val checkPickerLaunch = Runnable {
        if (!isFinishing && hasWindowFocus() && activeRequest != 0) {
            Log.w(TAG, "Image picker did not take window focus (request $activeRequest)")
            val failedRequest = activeRequest
            activeRequest = 0
            finishActivity(failedRequest)
            recoverLaunch(failedRequest)
        }
    }
    private val close: () -> Unit = {
        runOnUiThread {
            if (activeRequest != 0) finishActivity(activeRequest)
            finish()
        }
    }
    private val requestId: String? get() = intent.getStringExtra(EXTRA_REQUEST_ID)
    private var activeRequest = 0
    private var hostLostFocus = false
    private var copying = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = requestId
        if (id == null || !ImagePickerCoordinator.attach(id, close)) {
            finish()
            return
        }
        activeRequest = savedInstanceState?.getInt(STATE_ACTIVE_REQUEST) ?: 0
        hostLostFocus = savedInstanceState?.getBoolean(STATE_HOST_LOST_FOCUS) ?: false
        copying = savedInstanceState?.getBoolean(STATE_COPYING) ?: false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ACTIVE_REQUEST, activeRequest)
        outState.putBoolean(STATE_HOST_LOST_FOCUS, hostLostFocus)
        outState.putBoolean(STATE_COPYING, copying)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        handler.removeCallbacks(checkPickerLaunch)
        if (!hasFocus) {
            hostLostFocus = true
            return
        }
        if (isFinishing || copying) return
        val id = requestId ?: return
        if (!ImagePickerCoordinator.hostReady(id)) {
            close()
            return
        }
        if (activeRequest == 0) launchPicker() else watchPickerLaunch()
    }

    private fun launchPicker() {
        val photoPickerAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2)
        if (photoPickerAvailable &&
            launch(Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), PHOTO_REQUEST)
        ) return
        launchFallback()
    }

    private fun launchFallback() {
        // Android can route GET_CONTENT for images back to the photo picker.
        val fallback = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
        if (!launch(fallback, FALLBACK_REQUEST)) failLaunch()
    }

    private fun launch(intent: Intent, requestCode: Int): Boolean {
        activeRequest = requestCode
        hostLostFocus = false
        return try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, requestCode)
            watchPickerLaunch()
            true
        } catch (_: ActivityNotFoundException) {
            Log.w(TAG, "No image picker handler (request $requestCode)")
            activeRequest = 0
            false
        } catch (e: Exception) {
            Log.w(TAG, "Image picker failed to launch (request $requestCode)", e.redacted())
            activeRequest = 0
            false
        }
    }

    private fun watchPickerLaunch() {
        if (hasWindowFocus()) handler.postDelayed(checkPickerLaunch, PICKER_FOCUS_TIMEOUT_MS)
    }

    private fun recoverLaunch(failedRequest: Int) {
        if (failedRequest == PHOTO_REQUEST) launchFallback() else failLaunch()
    }

    private fun failLaunch() {
        requestId?.let(ImagePickerCoordinator::failLaunch)
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (activeRequest == 0 || requestCode != activeRequest) return
        handler.removeCallbacks(checkPickerLaunch)
        activeRequest = 0
        // A rejected launch can return RESULT_CANCELED while this window still owns focus.
        if (resultCode == RESULT_CANCELED && hasWindowFocus() && !hostLostFocus) {
            Log.w(TAG, "Image picker returned cancellation without taking focus (request $requestCode)")
            recoverLaunch(requestCode)
            return
        }
        val id = requestId ?: run { finish(); return }
        val uri = data?.data.takeIf { resultCode == RESULT_OK }
        if (uri == null) {
            if (resultCode == RESULT_OK) ImagePickerCoordinator.failRead(id)
            else ImagePickerCoordinator.complete(id, null)
            finish()
            return
        }
        // Copy while this Activity still holds the temporary URI grant.
        copying = true
        val appContext = applicationContext
        val copy = FutureTask {
            val file = runCatching { NoteImageSources.copyUriToTempFile(appContext, uri, "gallery") }
                .onFailure { Log.w(TAG, "Failed to read picked image", it.redacted()) }
                .getOrNull()
            if (file == null) ImagePickerCoordinator.failRead(id) else ImagePickerCoordinator.complete(id, file)
        }
        NoteImageSources.imageReader.execute(copy)
        handler.postDelayed({
            if (ImagePickerCoordinator.failRead(id)) {
                Log.w(TAG, "Picked image provider timed out")
            }
            copy.cancel(true)
        }, COPY_TIMEOUT_MS)
    }

    override fun onDestroy() {
        handler.removeCallbacks(checkPickerLaunch)
        requestId?.let { id ->
            ImagePickerCoordinator.detach(id, close)
            if (isFinishing && !copying) ImagePickerCoordinator.failLaunch(id)
        }
        super.onDestroy()
    }

    internal companion object {
        private const val TAG = "ImagePickerActivity"
        private const val PHOTO_REQUEST = 2001
        private const val FALLBACK_REQUEST = 2002
        private const val PICKER_FOCUS_TIMEOUT_MS = 3000L
        private const val COPY_TIMEOUT_MS = 5000L
        private const val EXTRA_REQUEST_ID = "image_picker_request_id"
        private const val STATE_ACTIVE_REQUEST = "active_request"
        private const val STATE_HOST_LOST_FOCUS = "host_lost_focus"
        private const val STATE_COPYING = "copying"

        fun intent(context: Context, requestId: String): Intent =
            Intent(context, ImagePickerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                .putExtra(EXTRA_REQUEST_ID, requestId)
    }
}

/** Coordinates one-shot image picking between coroutines in the overlay service and [ImagePickerActivity]. */
internal object ImagePickerCoordinator {
    private const val HOST_TIMEOUT_MS = 5000L
    private val pending = ConcurrentHashMap<String, ImagePickerRequest>()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun pickImage(context: Context): NoteImage? {
        val id = UUID.randomUUID().toString()
        val entry = ImagePickerRequest()
        val deferred = entry.result
        pending[id] = entry
        var file: File? = null
        var opened: FileNoteImage? = null
        var returned = false
        try {
            try {
                withContext(Dispatchers.Main.immediate) {
                    context.startActivity(ImagePickerActivity.intent(context, id))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ImagePickerCoordinator", "Image picker host failed to launch", e.redacted())
                throw ImagePickerLaunchException()
            }
            file = try {
                entry.awaitResult(HOST_TIMEOUT_MS)
            } catch (e: ImagePickerLaunchException) {
                if (!entry.hostReady.isCompleted) {
                    Log.w("ImagePickerCoordinator", "Image picker host did not become ready")
                }
                throw e
            }
            val selected = file ?: return null
            withContext(Dispatchers.IO) { opened = FileNoteImage.open(selected) }
            val image = opened ?: throw ImagePickerReadException()
            returned = true
            return image
        } finally {
            pending.remove(id, entry)
            entry.close?.invoke()
            if (!returned) {
                deferred.cancel()
                val image = opened
                if (image != null) {
                    image.close()
                } else {
                    val arrived = file ?: if (deferred.isCompleted && !deferred.isCancelled) {
                        runCatching { deferred.getCompleted() }.getOrNull()
                    } else {
                        null
                    }
                    arrived?.delete()
                }
            }
        }
    }

    fun attach(id: String, close: () -> Unit): Boolean {
        val entry = pending[id] ?: return false
        entry.close = close
        return true
    }

    fun detach(id: String, close: () -> Unit) {
        val entry = pending[id] ?: return
        if (entry.close === close) entry.close = null
    }

    fun hostReady(id: String): Boolean {
        val entry = pending[id] ?: return false
        entry.hostReady.complete(Unit)
        return true
    }

    fun failLaunch(id: String) {
        pending.remove(id)?.failLaunch()
    }

    fun failRead(id: String): Boolean =
        pending.remove(id)?.result?.completeExceptionally(ImagePickerReadException()) == true

    fun complete(id: String, file: File?) {
        val entry = pending.remove(id)
        if (entry == null || !entry.result.complete(file)) {
            file?.delete()
        }
    }
}
