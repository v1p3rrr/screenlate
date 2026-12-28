package com.vpr.screenlate.core.anki.naminori

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream

/** Prepares oversized screenshots (> 7.5 MiB) for Naminori's 8 MiB `/api/media/store` limit. */
fun interface NaminoriImageCompressor {
    /**
     * Returns a prepared image under [NaminoriMediaPrep.MAX_UPLOAD_BYTES], or null if the file cannot fit or be read.
     * When [PreparedUploadImage.deleteAfter] is true, the caller must delete [PreparedUploadImage.file].
     */
    fun prepareForUpload(file: File, tempDir: File): PreparedUploadImage?

    companion object {
        val DEFAULT: NaminoriImageCompressor = NaminoriImageCompressor(::compressImageForNaminori)
    }
}

data class PreparedUploadImage(
    val file: File,
    val mimeType: String,
    val deleteAfter: Boolean,
)

object NaminoriMediaPrep {
    const val MAX_UPLOAD_BYTES = 8L * 1024L * 1024L
    const val RECOMPRESS_THRESHOLD_BYTES = (7.5 * 1024 * 1024).toLong()

    fun guessImageMimeType(file: File): String = when (file.extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        else -> "image/webp"
    }

    fun guessAudioMimeType(file: File): String = when (file.extension.lowercase()) {
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "m4a" -> "audio/mp4"
        else -> "audio/ogg"
    }
}

private fun compressImageForNaminori(file: File, tempDir: File): PreparedUploadImage? {
    if (!file.exists()) return null
    val size = file.length()
    if (size <= NaminoriMediaPrep.RECOMPRESS_THRESHOLD_BYTES) {
        return PreparedUploadImage(file, NaminoriMediaPrep.guessImageMimeType(file), deleteAfter = false)
    }
    val decoded = BitmapFactory.decodeFile(file.absolutePath) ?: return null
    var current = decoded
    try {
        tempDir.mkdirs()
        val scales = floatArrayOf(1f, 0.75f, 0.5f, 0.35f)
        val qualities = intArrayOf(82, 68, 52)
        for (scale in scales) {
            val scaled = if (scale == 1f) {
                decoded
            } else {
                val w = (decoded.width * scale).toInt().coerceAtLeast(1)
                val h = (decoded.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, w, h, true)
            }
            if (current !== decoded && current !== scaled) current.recycle()
            current = scaled
            for (quality in qualities) {
                val out = File.createTempFile("naminori_img_", ".jpg", tempDir)
                val ok = runCatching {
                    FileOutputStream(out).use { stream ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, quality, stream)
                    }
                }.getOrDefault(false)
                if (ok && out.length() in 1..NaminoriMediaPrep.RECOMPRESS_THRESHOLD_BYTES) {
                    return PreparedUploadImage(out, "image/jpeg", deleteAfter = true)
                }
                out.delete()
            }
        }
        return null
    } finally {
        if (current !== decoded) current.recycle()
        decoded.recycle()
    }
}

internal fun defaultNaminoriTempDir(context: Context): File = File(context.cacheDir, "naminori-upload")
