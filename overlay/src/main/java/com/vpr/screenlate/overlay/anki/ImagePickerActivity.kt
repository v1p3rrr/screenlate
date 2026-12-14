package com.vpr.screenlate.overlay.anki

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.ext.SdkExtensions
import android.provider.MediaStore
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Transparent single-use Activity that opens the system Photo Picker / image chooser from the overlay service,
 * copies the chosen image into an app-private temp file while URI permissions are live, and returns it to the caller.
 */
class ImagePickerActivity : Activity() {
    private val close: () -> Unit = {
        runOnUiThread {
            @Suppress("DEPRECATION")
            finishActivity(REQUEST_CODE)
            finish()
        }
    }
    private val requestId: String? get() = intent.getStringExtra(EXTRA_REQUEST_ID)
    private var copying = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = requestId
        if (id == null || !ImagePickerCoordinator.attach(id, close)) {
            finish()
            return
        }
        if (savedInstanceState == null) {
            launchPicker()
        }
    }

    private fun launchPicker() {
        val photoPickerAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2)
        if (photoPickerAvailable) {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), REQUEST_CODE)
                return
            } catch (_: ActivityNotFoundException) {
                // Fall back to ACTION_GET_CONTENT below.
            } catch (e: Exception) {
                Log.w(TAG, "Photo picker failed to launch", e.redacted())
            }
        }
        val fallback = Intent(Intent.ACTION_GET_CONTENT)
            .setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(fallback, REQUEST_CODE)
        } catch (e: Exception) {
            Log.w(TAG, "Image picker failed to launch", e.redacted())
            requestId?.let { ImagePickerCoordinator.complete(it, null) }
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CODE) return
        val id = requestId ?: run { finish(); return }
        val uri = data?.data.takeIf { resultCode == RESULT_OK }
        if (uri == null) {
            ImagePickerCoordinator.complete(id, null)
            finish()
            return
        }
        // Copy while this Activity still holds the temporary URI grant.
        copying = true
        val appContext = applicationContext
        copyExecutor.execute {
            val file = runCatching { NoteImageSources.copyUriToTempFile(appContext, uri, "gallery") }
                .onFailure { Log.w(TAG, "Failed to read picked image", it.redacted()) }
                .getOrNull()
            ImagePickerCoordinator.complete(id, file)
            runOnUiThread { finish() }
        }
    }

    override fun onDestroy() {
        requestId?.let { id ->
            ImagePickerCoordinator.detach(id, close)
            if (isFinishing && !copying) ImagePickerCoordinator.complete(id, null)
        }
        super.onDestroy()
    }

    internal companion object {
        private const val TAG = "ImagePickerActivity"
        private const val REQUEST_CODE = 2001
        private const val EXTRA_REQUEST_ID = "image_picker_request_id"
        private val copyExecutor = Executors.newSingleThreadExecutor()

        fun intent(context: Context, requestId: String): Intent =
            Intent(context, ImagePickerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                .putExtra(EXTRA_REQUEST_ID, requestId)
    }
}

/** Coordinates one-shot image picking between coroutines in the overlay service and [ImagePickerActivity]. */
internal object ImagePickerCoordinator {
    private class Pending(val result: CompletableDeferred<File?>) {
        @Volatile
        var close: (() -> Unit)? = null
    }

    private val pending = ConcurrentHashMap<String, Pending>()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun pickImage(context: Context): NoteImage? {
        val id = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<File?>()
        val entry = Pending(deferred)
        pending[id] = entry
        var file: File? = null
        var opened: FileNoteImage? = null
        var returned = false
        try {
            withContext(Dispatchers.Main.immediate) {
                context.startActivity(ImagePickerActivity.intent(context, id))
            }
            file = deferred.await() ?: return null
            opened = withContext(Dispatchers.IO) { FileNoteImage.open(file) } ?: return null
            returned = true
            return opened
        } finally {
            pending.remove(id, entry)
            entry.close?.invoke()
            if (!returned) {
                if (opened != null) {
                    opened.close()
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

    fun complete(id: String, file: File?) {
        val entry = pending.remove(id)
        if (entry == null || !entry.result.complete(file)) {
            file?.delete()
        }
    }
}
