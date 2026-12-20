package com.vpr.screenlate.core.anki

import com.vpr.screenlate.core.common.log.Log
import java.io.File
import java.util.concurrent.Semaphore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Audio preparation can time out before a note is written, while the provider still owns its copy. */
internal class AnkiAudioTransfer(
    directory: File,
    private val timeoutMillis: Long = 15_000L,
) {
    private val workers = Dispatchers.IO.asExecutor()
    private val slots = Semaphore(2)
    private val staging by lazy {
        File(directory, "audio-transfer").apply {
            mkdirs()
            listFiles()?.filter { it.isFile }?.forEach { it.delete() }
        }
    }

    suspend fun copy(file: File, send: (File) -> String?): String? {
        if (!slots.tryAcquire()) return null
        var ownedFile: File? = null
        var handedOff = false
        try {
            val staged = withContext(Dispatchers.IO) {
                val suffix = file.extension.takeIf { it.isNotEmpty() }?.let { ".$it" }
                File.createTempFile("audio-", suffix, staging).also {
                    ownedFile = it
                    file.copyTo(it, overwrite = true)
                }
            }
            val response = CompletableDeferred<Result<String?>>()
            workers.execute {
                try {
                    response.complete(runCatching { send(staged) })
                } finally {
                    staged.delete()
                    slots.release()
                }
            }
            handedOff = true
            val result = withTimeoutOrNull(timeoutMillis) { response.await() }
            if (result == null) Log.w(TAG, "Anki audio transfer timed out before note write")
            return result?.getOrThrow()
        } finally {
            if (!handedOff) {
                withContext(NonCancellable + Dispatchers.IO) { ownedFile?.delete() }
                slots.release()
            }
        }
    }

    private companion object {
        const val TAG = "AnkiAudioTransfer"
    }
}
