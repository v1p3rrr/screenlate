package com.vpr.screenlate.overlay.anki

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

internal class ImagePickerLaunchException : Exception()
internal class ImagePickerReadException : Exception()

internal class ImagePickerRequest {
    val hostReady = CompletableDeferred<Unit>()
    val result = CompletableDeferred<File?>()

    @Volatile
    var close: (() -> Unit)? = null

    suspend fun awaitResult(hostTimeoutMillis: Long): File? {
        withTimeoutOrNull(hostTimeoutMillis) { hostReady.await() } ?: throw ImagePickerLaunchException()
        return result.await()
    }

    fun failLaunch() {
        result.completeExceptionally(ImagePickerLaunchException())
        hostReady.complete(Unit)
    }
}
