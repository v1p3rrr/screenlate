package com.vpr.screenlate.overlay.anki

import com.vpr.screenlate.core.media.AudioEdit
import com.vpr.screenlate.core.media.PlaybackSpeeds
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Serial editor staging: retain one encoded edit through pre-note retries, then transfer or delete it. */
internal class AudioExportPreparation(
    private val encode: suspend (AudioEdit, Float) -> File?,
    private val prepare: suspend (File) -> Boolean,
    private val cacheKey: suspend () -> Any? = { Unit },
) {
    private var encoded: Encoded? = null

    private data class Encoded(val edit: AudioEdit, val speed: Float, val key: Any?, val file: File)

    suspend fun export(edit: AudioEdit, speed: Float = PlaybackSpeeds.DEFAULT): File? {
        val key = cacheKey()
        if (encoded?.let { it.edit != edit || it.speed != speed || it.key != key } != false) {
            close()
            encode(edit, speed)?.let { encoded = Encoded(edit, speed, key, it) }
        }
        val file = encoded?.file ?: return null
        currentCoroutineContext().ensureActive()
        val ready = prepare(file)
        currentCoroutineContext().ensureActive()
        return file.takeIf { ready }
    }

    /** Call after editor work has retired. [keep] transfers ownership to the pending note. */
    suspend fun close(keep: File? = null) {
        val file = encoded?.file
        encoded = null
        if (file != null && file != keep) withContext(NonCancellable + Dispatchers.IO) { file.delete() }
    }
}
