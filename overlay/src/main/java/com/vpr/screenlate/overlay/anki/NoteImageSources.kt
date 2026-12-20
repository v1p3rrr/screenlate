package com.vpr.screenlate.overlay.anki

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.overlay.ui.OverlayWindows
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Result of attempting to read an image from the system clipboard. */
sealed interface ClipboardImageResult {
    data class Success(val image: NoteImage) : ClipboardImageResult
    data object NoImage : ClipboardImageResult
    data object AccessDenied : ClipboardImageResult
    data object Unreadable : ClipboardImageResult
}

/**
 * A note image backed by a temporary file in app cache (picked from gallery or pasted from clipboard).
 * Handles EXIF orientation, bounded preview decoding, [NOTE_MAX_PIXELS] cropping, and deletes its temp file on [close].
 */
class FileNoteImage private constructor(
    private val file: File,
    val width: Int,
    val height: Int,
    private val rotationDegrees: Int,
    private val flipHorizontal: Boolean,
) : NoteImage {
    override val bounds: Box = Box(0f, 0f, width.toFloat(), height.toFloat())
    override val fit: Boolean = true

    private val lock = Any()
    private var closed = false
    private var preview: Bitmap? = null

    override suspend fun preview(maxWidth: Int, maxHeight: Int): Bitmap {
        synchronized(lock) {
            if (closed) throw IOException("Note image already closed")
            preview?.let { if (!it.isRecycled) return it }
        }
        require(maxWidth > 0 && maxHeight > 0)
        val decoded = decodeOwned {
            val sample = computeSampleSize(width, height, maxWidth, maxHeight)
            decodeUpright(sample) ?: throw IOException("Failed to decode note image preview")
        }
        synchronized(lock) {
            if (closed) {
                decoded.recycle()
                throw IOException("Note image already closed")
            }
            preview?.let { if (!it.isRecycled) { decoded.recycle(); return it } }
            preview = decoded
            return decoded
        }
    }

    override suspend fun crop(selection: Box): Bitmap {
        require(listOf(selection.left, selection.top, selection.right, selection.bottom).all { it.isFinite() })
        val box = requireNotNull(selection.intersection(bounds)) { "Empty image crop" }
        return decodeOwned {
            // Subsample only when the full source is much larger than NOTE_MAX_PIXELS to bound memory.
            val maxSourceSide = (sqrt(NOTE_MAX_PIXELS.toDouble()) * 2.0).roundToInt()
            val sample = computeSampleSize(width, height, maxSourceSide, maxSourceSide)
            val upright = decodeUpright(sample) ?: throw IOException("Failed to decode note image for crop")
            try {
                val scaleX = upright.width.toFloat() / width.toFloat()
                val scaleY = upright.height.toFloat() / height.toFloat()
                val left = floor(box.left * scaleX).toInt().coerceIn(0, upright.width - 1)
                val top = floor(box.top * scaleY).toInt().coerceIn(0, upright.height - 1)
                val right = ceil(box.right * scaleX).toInt().coerceIn(left + 1, upright.width)
                val bottom = ceil(box.bottom * scaleY).toInt().coerceIn(top + 1, upright.height)
                val cropW = (right - left).coerceAtLeast(1)
                val cropH = (bottom - top).coerceAtLeast(1)
                val cropped = Bitmap.createBitmap(upright, left, top, cropW, cropH)
                val owned = if (cropped === upright) {
                    upright.copy(upright.config ?: Bitmap.Config.ARGB_8888, false)
                } else {
                    cropped
                }
                scaleToMaxPixels(owned, NOTE_MAX_PIXELS)
            } finally {
                upright.recycle()
            }
        }
    }

    private suspend fun decodeOwned(decode: () -> Bitmap): Bitmap {
        var bitmap: Bitmap? = null
        try {
            withContext(Dispatchers.IO) { bitmap = decode() }
            return checkNotNull(bitmap)
        } catch (e: Exception) {
            bitmap?.recycle()
            throw e
        }
    }

    private fun decodeUpright(sampleSize: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize.coerceAtLeast(1) }
        val raw = BitmapFactory.decodeFile(file.path, options) ?: return null
        if (rotationDegrees == 0 && !flipHorizontal) return raw
        val matrix = Matrix()
        if (flipHorizontal) matrix.postScale(-1f, 1f)
        if (rotationDegrees != 0) matrix.postRotate(rotationDegrees.toFloat())
        var oriented: Bitmap? = null
        return try {
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also { oriented = it }
        } finally {
            if (oriented !== raw) raw.recycle()
        }
    }

    override fun close() {
        val toRecycle: Bitmap?
        synchronized(lock) {
            if (closed) return
            closed = true
            toRecycle = preview
            preview = null
        }
        toRecycle?.recycle()
        file.delete()
    }

    companion object {
        private const val TAG = "FileNoteImage"

        /**
         * Validates [file] as a decodable image and returns a [FileNoteImage] owning it.
         * Deletes [file] and returns null if it cannot be decoded.
         */
        fun open(file: File): FileNoteImage? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val rawWidth = bounds.outWidth
            val rawHeight = bounds.outHeight
            if (rawWidth <= 0 || rawHeight <= 0) {
                file.delete()
                return null
            }
            val (rotation, flip) = readExifTransform(file)
            val swapsAxes = rotation == 90 || rotation == 270
            val orientedWidth = if (swapsAxes) rawHeight else rawWidth
            val orientedHeight = if (swapsAxes) rawWidth else rawHeight
            return FileNoteImage(file, orientedWidth, orientedHeight, rotation, flip)
        }

        private fun readExifTransform(file: File): Pair<Int, Boolean> = runCatching {
            val orientation = ExifInterface(file.path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
            exifTransform(orientation)
        }.onFailure { Log.d(TAG, "EXIF read skipped", it.redacted()) }.getOrDefault(0 to false)

        internal fun exifTransform(orientation: Int): Pair<Int, Boolean> = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90 to false
            ExifInterface.ORIENTATION_ROTATE_180 -> 180 to false
            ExifInterface.ORIENTATION_ROTATE_270 -> 270 to false
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> 0 to true
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180 to true
            ExifInterface.ORIENTATION_TRANSPOSE -> 270 to true
            ExifInterface.ORIENTATION_TRANSVERSE -> 90 to true
            else -> 0 to false
        }

        private fun computeSampleSize(width: Int, height: Int, maxWidth: Int, maxHeight: Int): Int {
            var sample = 1
            while (width / (sample * 2) >= maxWidth || height / (sample * 2) >= maxHeight) {
                sample *= 2
            }
            if (width / sample > maxWidth || height / sample > maxHeight) sample *= 2
            return sample.coerceAtLeast(1)
        }

        private fun scaleToMaxPixels(bitmap: Bitmap, maxPixels: Long): Bitmap {
            val pixels = bitmap.width.toLong() * bitmap.height.toLong()
            if (pixels <= maxPixels) return bitmap
            val ratio = sqrt(maxPixels.toDouble() / pixels.toDouble())
            val targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
            val targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
            if (scaled !== bitmap) bitmap.recycle()
            return scaled
        }
    }
}

internal object NoteImageSources {
    private const val TAG = "NoteImageSources"
    private const val CACHE_DIR = "note-images"
    private const val MAX_IMAGE_BYTES = 50L * 1024L * 1024L
    private const val CLIPBOARD_FOCUS_TIMEOUT_MS = 400L
    private const val CLIPBOARD_READ_TIMEOUT_MS = 5000L
    // A provider can ignore interruption. Keep an independent worker available for the next read.
    val imageReader = Dispatchers.IO.asExecutor()

    /** Image clipboard copy/paste in browsers and keyboards is practically Android 10+ (API 29+). */
    val isClipboardImageSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** Copies a content [uri] into a private temp file in cache, enforcing [MAX_IMAGE_BYTES]. */
    fun copyUriToTempFile(context: Context, uri: Uri, prefix: String): File? {
        val dir = File(context.cacheDir, CACHE_DIR).apply { mkdirs() }
        val file = File(dir, "$prefix-${UUID.randomUUID()}.img")
        return try {
            val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        if (Thread.currentThread().isInterrupted) return@use false
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_IMAGE_BYTES) return@use false
                        output.write(buffer, 0, read)
                    }
                    total > 0L
                }
            } ?: false
            if (copied) file else {
                file.delete()
                null
            }
        } catch (e: SecurityException) {
            file.delete()
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to copy image URI", e.redacted())
            file.delete()
            null
        }
    }

    /**
     * Reads and validates an image item from the system clipboard.
     * On Android 10+, briefly acquires window focus using a 1×1 transparent overlay view so the system
     * allows reading [ClipboardManager.getPrimaryClip].
     */
    suspend fun readClipboardImage(context: Context, windowManager: WindowManager?): ClipboardImageResult {
        val (clip, focusDenied) = try {
            withContext(Dispatchers.Main.immediate) {
                readPrimaryClipWithFocus(context, windowManager)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Clipboard access denied", e.redacted())
            return ClipboardImageResult.AccessDenied
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Reading system clipboard failed", e.redacted())
            return ClipboardImageResult.AccessDenied
        }
        if (clip == null && focusDenied) return ClipboardImageResult.AccessDenied
        if (clip == null) return ClipboardImageResult.NoImage
        return suspendCancellableCoroutine { continuation ->
            val handler = Handler(Looper.getMainLooper())
            val completed = AtomicBoolean()
            lateinit var timeout: Runnable
            val task = FutureTask {
                val result = loadClipboardImage(context, clip)
                handler.removeCallbacks(timeout)
                if (completed.compareAndSet(false, true)) {
                    continuation.resume(result) { _, discarded, _ ->
                        (discarded as? ClipboardImageResult.Success)?.image?.close()
                    }
                } else {
                    (result as? ClipboardImageResult.Success)?.image?.close()
                }
            }
            timeout = Runnable {
                if (completed.compareAndSet(false, true)) {
                    Log.w(TAG, "Clipboard image provider timed out")
                    task.cancel(true)
                    continuation.resume(ClipboardImageResult.Unreadable) { _, _, _ -> }
                }
            }
            handler.postDelayed(timeout, CLIPBOARD_READ_TIMEOUT_MS)
            imageReader.execute(task)
            continuation.invokeOnCancellation {
                completed.set(true)
                handler.removeCallbacks(timeout)
                task.cancel(true)
            }
        }
    }

    private fun loadClipboardImage(context: Context, clip: ClipData): ClipboardImageResult {
        var tempFile: File? = null
        return try {
            val uri = findImageUri(context, clip) ?: return ClipboardImageResult.NoImage
            tempFile = copyUriToTempFile(context, uri, "clip") ?: return ClipboardImageResult.Unreadable
            val image = FileNoteImage.open(tempFile) ?: return ClipboardImageResult.Unreadable
            tempFile = null
            ClipboardImageResult.Success(image)
        } catch (e: SecurityException) {
            Log.w(TAG, "Clipboard image URI permission denied", e.redacted())
            ClipboardImageResult.AccessDenied
        } catch (e: Exception) {
            Log.w(TAG, "Reading clipboard image failed", e.redacted())
            ClipboardImageResult.Unreadable
        } finally {
            tempFile?.delete()
        }
    }

    internal fun findImageUri(context: Context, clip: ClipData?): Uri? {
        if (clip == null || clip.itemCount == 0) return null
        for (i in 0 until clip.itemCount) {
            val uri = clip.getItemAt(i)?.uri ?: continue
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            if (mime != null && mime.startsWith("image/", ignoreCase = true)) return uri
            if (mime == null && clip.description?.hasMimeType("image/*") == true) return uri
        }
        return null
    }

    private suspend fun readPrimaryClipWithFocus(context: Context, windowManager: WindowManager?): Pair<ClipData?, Boolean> {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null to false
        if (windowManager == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return clipboard.primaryClip to false
        }
        // Briefly attach a 1×1 focusable overlay view so Android 10+ grants clipboard read access.
        val focused = CompletableDeferred<Unit>()
        val mainHandler = Handler(Looper.getMainLooper())
        val probe = object : View(context) {
            override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
                super.onWindowFocusChanged(hasWindowFocus)
                // Completing inline can resume Main.immediate and remove the view during focus dispatch.
                if (hasWindowFocus) mainHandler.post { focused.complete(Unit) }
            }
        }
        val params = OverlayWindows.clipboardProbeParams()
        val attached = OverlayWindows.add(windowManager, probe, params)
        return try {
            val gotFocus = attached && withTimeoutOrNull(CLIPBOARD_FOCUS_TIMEOUT_MS) { focused.await() } != null
            clipboard.primaryClip to !gotFocus
        } finally {
            if (attached) runCatching { windowManager.removeView(probe) }
        }
    }
}
