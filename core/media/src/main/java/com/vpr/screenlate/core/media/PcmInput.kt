package com.vpr.screenlate.core.media

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/** Fill complete PCM16 frames, carrying odd short reads rather than dropping a half sample. */
internal fun InputStream.readPcm16(buffer: ByteArray, byteCount: Int, checkActive: () -> Unit = {}) {
    require(byteCount in 0..buffer.size && byteCount % 2 == 0)
    var offset = 0
    while (offset < byteCount) {
        checkActive()
        val read = read(buffer, offset, byteCount - offset)
        if (read < 0) throw EOFException("PCM source ended before the expected frame count")
        if (read == 0 || read > byteCount - offset) throw IOException("Invalid PCM read progress")
        offset += read
    }
    checkActive()
}

/** Decode one little-endian signed PCM16 sample at [byteOffset]. */
internal fun decodePcm16Sample(buffer: ByteArray, byteOffset: Int): Short =
    ((buffer[byteOffset].toInt() and 0xFF) or (buffer[byteOffset + 1].toInt() shl 8)).toShort()

/** Encode one clamped signed PCM16 sample at [byteOffset] in little-endian order. */
internal fun encodePcm16Sample(buffer: ByteArray, byteOffset: Int, sample: Int) {
    val clamped = sample.coerceIn(-32768, 32767)
    buffer[byteOffset] = (clamped and 0xFF).toByte()
    buffer[byteOffset + 1] = ((clamped ushr 8) and 0xFF).toByte()
}
