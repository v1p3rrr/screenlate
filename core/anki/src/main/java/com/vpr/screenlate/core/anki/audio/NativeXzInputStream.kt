package com.vpr.screenlate.core.anki.audio

import android.os.Process
import java.io.IOException
import java.io.InputStream

internal data class XzDecoderConfig(
    val threads: Int,
    val memlimitThreading: Long,
    val memlimitStop: Long,
)

internal fun chooseXzDecoderConfig(availableProcessors: Int, is64Bit: Boolean): XzDecoderConfig {
    val maxThreads = if (is64Bit) 4 else 2
    val threads = (availableProcessors / 2).coerceIn(1, maxThreads)
    // Multi-block XZ archives (e.g., 24 MiB blocks with an 8 MiB LZMA2 dictionary) need ~55-60 MiB per thread.
    val memlimit = if (is64Bit) {
        (threads.toLong() * 64L * 1024L * 1024L).coerceIn(128L * 1024L * 1024L, 256L * 1024L * 1024L)
    } else {
        128L * 1024L * 1024L
    }
    return XzDecoderConfig(
        threads = threads,
        memlimitThreading = memlimit,
        memlimitStop = memlimit,
    )
}

/**
 * Streaming multi-threaded `.xz` decoder backed by native `liblzma` (`lzma_stream_decoder_mt`).
 * Automatically decodes multi-block archives across multiple cores and falls back to single-threaded
 * native decoding when blocks lack size headers or memory limits constrain concurrency.
 */
internal class NativeXzInputStream private constructor(
    private val upstream: InputStream,
    private var handle: Long,
) : InputStream() {
    private val nativeLock = Any()
    @Volatile
    private var closed = false
    private val inBuf = ByteArray(BUFFER_SIZE)
    private var inPos = 0
    private var inLimit = 0
    private var inputEof = false
    private var streamFinished = false
    private val counts = IntArray(2)
    private val singleByte = ByteArray(1)

    override fun read(): Int {
        val count = read(singleByte, 0, 1)
        return if (count < 0) -1 else singleByte[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (off < 0 || len < 0 || off > b.size || len > b.size - off) {
            throw IndexOutOfBoundsException()
        }
        if (len == 0) return 0
        if (closed) throw IOException("XZ stream closed")
        if (streamFinished) return -1

        var zeroProgressCalls = 0
        while (true) {
            while (inPos >= inLimit && !inputEof) {
                if (closed) throw IOException("XZ stream closed")
                val read = upstream.read(inBuf, 0, inBuf.size)
                if (read < 0) {
                    inputEof = true
                    inPos = 0
                    inLimit = 0
                } else if (read > 0) {
                    inPos = 0
                    inLimit = read
                }
            }

            val availIn = inLimit - inPos
            val ret: Int
            val consumed: Int
            val produced: Int
            synchronized(nativeLock) {
                val h = handle
                if (h == 0L) throw IOException("XZ stream closed")
                ret = nativeDecode(
                    handle = h,
                    inBytes = inBuf,
                    inOff = inPos,
                    inLen = availIn,
                    outBytes = b,
                    outOff = off,
                    outLen = len,
                    finish = inputEof,
                    counts = counts,
                )
                consumed = counts[0]
                produced = counts[1]
            }
            inPos += consumed

            when (ret) {
                LZMA_OK -> {
                    if (produced > 0) return produced
                    if (consumed == 0) {
                        if (++zeroProgressCalls >= 2) throw IOException("XZ decoder made no progress")
                    } else {
                        zeroProgressCalls = 0
                    }
                }
                LZMA_STREAM_END -> {
                    streamFinished = true
                    return if (produced > 0) produced else -1
                }
                else -> throw IOException("XZ decode failed (code $ret)")
            }
        }
    }

    override fun close() {
        closed = true
        // Close upstream first to unblock any thread waiting in upstream.read(), then release native state under lock.
        try {
            upstream.close()
        } finally {
            synchronized(nativeLock) {
                val h = handle
                handle = 0L
                if (h != 0L) nativeClose(h)
            }
        }
    }

    companion object {
        private const val BUFFER_SIZE = 256 * 1024
        private const val LZMA_OK = 0
        private const val LZMA_STREAM_END = 1

        val isAvailable: Boolean by lazy {
            try {
                System.loadLibrary("screenlate_xz")
                true
            } catch (_: UnsatisfiedLinkError) {
                false
            }
        }

        fun openOrNull(upstream: InputStream): InputStream? {
            if (!isAvailable) return null
            val config = chooseXzDecoderConfig(
                availableProcessors = Runtime.getRuntime().availableProcessors(),
                is64Bit = runCatching { Process.is64Bit() }.getOrDefault(false),
            )
            val handle = nativeCreate(
                threads = config.threads,
                memlimitThreading = config.memlimitThreading,
                memlimitStop = config.memlimitStop,
            )
            if (handle == 0L) throw IOException("Native XZ decoder unavailable")
            return NativeXzInputStream(upstream, handle)
        }

        @JvmStatic
        private external fun nativeCreate(threads: Int, memlimitThreading: Long, memlimitStop: Long): Long

        @JvmStatic
        private external fun nativeDecode(
            handle: Long,
            inBytes: ByteArray?,
            inOff: Int,
            inLen: Int,
            outBytes: ByteArray,
            outOff: Int,
            outLen: Int,
            finish: Boolean,
            counts: IntArray,
        ): Int

        @JvmStatic
        private external fun nativeClose(handle: Long)
    }
}
