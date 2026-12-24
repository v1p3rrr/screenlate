package com.vpr.screenlate.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue

@Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
class AudioPreviewPlayerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `superseded preparation never starts its sink or emits completion`() {
        val preparing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val current = AtomicBoolean(true)
        val callbacks = AtomicInteger()
        val starts = AtomicInteger()
        val sink = object : FakeAudioSink() {
            override fun play() { starts.incrementAndGet(); super.play() }
            override fun close() { super.close(); closed.countDown() }
        }
        val player = AudioPreviewPlayer(
            snapshotProvider = { error("Obsolete requests must not read the source") },
            sinkFactory = { preparing.countDown(); release.await(3, TimeUnit.SECONDS); sink },
        )
        try {
            player.play(AudioEdit(AudioRange(0, 100)), canStart = current::get,
                onComplete = { callbacks.incrementAndGet() }, onError = { callbacks.incrementAndGet() })
            assertTrue(preparing.await(3, TimeUnit.SECONDS))
            current.set(false)
            release.countDown()
            assertTrue(closed.await(3, TimeUnit.SECONDS))
            player.stop()
            assertEquals(0, starts.get())
            assertEquals(0, sink.output.size())
            assertEquals(0, callbacks.get())
        } finally { release.countDown(); player.close() }
    }

    private open class FakeAudioSink : AudioSink {
        val output = ByteArrayOutputStream()
        override val playedFrames: Long get() = output.size() / 2L
        override fun awaitProgress(timeoutMillis: Long) { CountDownLatch(1).await(timeoutMillis, TimeUnit.MILLISECONDS) }
        override fun finishInput() = true
        var playing = false
        var paused = false
        var stopped = false
        var closed = false

        override fun write(buffer: ByteArray, offset: Int, size: Int): Int {
            output.write(buffer, offset, size)
            return size
        }

        override fun play() { playing = true; paused = false }
        override fun pause() { paused = true; playing = false }
        override fun stop() { stopped = true; playing = false }
        override fun flush() {}
        override fun close() { closed = true }
    }

    @Test
    fun `play in Result mode skips exclusions`() {
        val history = PcmHistory(tempFolder.newFolder(), chunkFrames = 1000, maxBytes = 1_000_000, maxFiles = 100)
        // Write 1000 frames (2000 bytes)
        val data = ByteArray(2000) { (it % 128).toByte() }
        history.append(data)
        history.retain(listOf(AudioRange(0, 1000)))

        val sink = FakeAudioSink()
        val player = AudioPreviewPlayer(
            snapshotProvider = { range -> history.snapshot(range) },
            sampleRate = 48000,
            sinkFactory = { sink },
        )

        val edit = AudioEdit(
            selection = AudioRange(100, 500), // 400 frames
            exclusions = listOf(AudioRange(200, 300)), // 100 frames excluded
        )
        // kept: [100, 200] (100 frames = 200 bytes) and [300, 500] (200 frames = 400 bytes). Total = 300 frames (600 bytes)

        val latch = CountDownLatch(1)
        player.play(edit, mode = PreviewMode.RESULT, onComplete = { latch.countDown() })

        assertTrue(latch.await(3, TimeUnit.SECONDS))
        assertEquals(600, sink.output.size())
        assertEquals(500L, player.currentFrame)
        assertFalse(player.isPlaying)
        assertTrue("Natural completion must release the output", sink.closed)

        history.close()
    }

    @Test
    fun `play in Original mode plays full continuous selection`() {
        val history = PcmHistory(tempFolder.newFolder(), chunkFrames = 1000, maxBytes = 1_000_000, maxFiles = 100)
        val data = ByteArray(2000) { (it % 128).toByte() }
        history.append(data)

        val sink = FakeAudioSink()
        val player = AudioPreviewPlayer(
            snapshotProvider = { range -> history.snapshot(range) },
            sampleRate = 48000,
            sinkFactory = { sink },
        )

        val edit = AudioEdit(
            selection = AudioRange(100, 500), // 400 frames = 800 bytes
            exclusions = listOf(AudioRange(200, 300)),
        )

        val latch = CountDownLatch(1)
        player.play(edit, mode = PreviewMode.ORIGINAL, onComplete = { latch.countDown() })

        assertTrue(latch.await(3, TimeUnit.SECONDS))
        assertEquals(800, sink.output.size())
        assertEquals(500L, player.currentFrame)

        history.close()
    }

    @Test
    fun `seek into exclusion in Result mode advances to next kept frame`() {
        val history = PcmHistory(tempFolder.newFolder(), chunkFrames = 1000, maxBytes = 1_000_000, maxFiles = 100)
        val player = AudioPreviewPlayer(
            snapshotProvider = { range -> history.snapshot(range) },
            sampleRate = 48000,
            sinkFactory = { FakeAudioSink() },
        )

        val edit = AudioEdit(
            selection = AudioRange(100, 500),
            exclusions = listOf(AudioRange(200, 300)),
        )

        player.seek(250, edit = edit, mode = PreviewMode.RESULT)
        assertEquals(300L, player.currentFrame)

        player.seek(250, edit = edit, mode = PreviewMode.ORIGINAL)
        assertEquals(250L, player.currentFrame)

        history.close()
    }

    @Test
    fun `pause stops playback`() {
        val history = PcmHistory(tempFolder.newFolder(), chunkFrames = 1000, maxBytes = 1_000_000, maxFiles = 100)
        history.append(ByteArray(2000))

        val sink = FakeAudioSink()
        val player = AudioPreviewPlayer(
            snapshotProvider = { range -> history.snapshot(range) },
            sampleRate = 48000,
            sinkFactory = { sink },
        )

        val edit = AudioEdit(selection = AudioRange(0, 1000))
        player.play(edit)
        player.pause()

        assertFalse(player.isPlaying)
        assertTrue(sink.stopped)

        history.close()
    }

    @Test
    fun `seek while playing restarts playback from target frame`() {
        val history = PcmHistory(tempFolder.newFolder(), chunkFrames = 1000, maxBytes = 1_000_000, maxFiles = 100)
        val data = ByteArray(4000) { ((it / 2) % 251).toByte() }
        history.retain(listOf(AudioRange(0, 2000)))
        history.append(data)

        val writing = CountDownLatch(1)
        val allowWrite = CountDownLatch(1)
        val first = AtomicBoolean(true)
        val oldSink = object : FakeAudioSink() {
            override fun write(buffer: ByteArray, offset: Int, size: Int): Int {
                writing.countDown()
                check(allowWrite.await(3, TimeUnit.SECONDS))
                return -1
            }
            override fun pause() { super.pause(); allowWrite.countDown() }
        }
        val sink = FakeAudioSink()
        val player = AudioPreviewPlayer(
            snapshotProvider = { range -> history.snapshot(range) },
            sampleRate = 48000,
            sinkFactory = { if (first.compareAndSet(true, false)) oldSink else sink },
        )

        val edit = AudioEdit(selection = AudioRange(0, 2000))
        val completeLatch = CountDownLatch(1)
        try {
            player.play(edit, onComplete = { completeLatch.countDown() })
            assertTrue(writing.await(3, TimeUnit.SECONDS))
            player.seek(1500, edit = edit)
            assertTrue(completeLatch.await(3, TimeUnit.SECONDS))
            assertEquals(2000L, player.currentFrame)
            assertTrue(sink.output.toByteArray().contentEquals(data.copyOfRange(3000, 4000)))
            assertTrue(oldSink.closed)
        } finally {
            allowWrite.countDown()
            player.close()
            history.close()
        }
    }

    @Test
    fun `cancelled snapshot cannot revive output and replacement waits for retirement`() {
        val history = PcmHistory(tempFolder.newFolder(), 1000, 1_000_000, 100)
        val data = ByteArray(2000) { it.toByte() }
        history.append(data)
        history.retain(listOf(AudioRange(0, 1000)))
        val reading = CountDownLatch(1)
        val allowRead = CountDownLatch(1)
        val oldReleased = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val firstRead = AtomicBoolean(true)
        val outputs = AtomicInteger()
        val failure = AtomicReference<PreviewFailure?>()
        val oldSink = object : FakeAudioSink() {
            override fun close() { super.close(); oldReleased.countDown() }
        }
        val newSink = FakeAudioSink()
        val player = AudioPreviewPlayer(
            snapshotProvider = { range ->
                if (firstRead.compareAndSet(true, false)) {
                    reading.countDown()
                    check(allowRead.await(3, TimeUnit.SECONDS))
                }
                history.snapshot(range)
            },
            sinkFactory = { if (outputs.incrementAndGet() == 1) oldSink else newSink },
            stopTimeoutMillis = 50,
        )
        try {
            player.play(AudioEdit(AudioRange(0, 100)))
            assertTrue(reading.await(3, TimeUnit.SECONDS))
            repeat(3) {
                player.play(AudioEdit(AudioRange(200, 300)), onError = { failure.set(it) })
                assertEquals(PreviewFailure.OUTPUT_BUSY, failure.get())
            }
            assertEquals(1, outputs.get())
            allowRead.countDown()
            assertTrue(oldReleased.await(3, TimeUnit.SECONDS))
            failure.set(null)
            player.play(AudioEdit(AudioRange(200, 300)), onComplete = { completed.countDown() },
                onError = { failure.set(it); completed.countDown() })
            assertTrue(completed.await(3, TimeUnit.SECONDS))
            assertEquals(null, failure.get())
            assertEquals(0, oldSink.output.size())
            assertTrue(newSink.output.toByteArray().contentEquals(data.copyOfRange(400, 600)))
            assertEquals(300L, player.currentFrame)
        } finally {
            allowRead.countDown()
            player.close()
            history.close()
        }
    }

    @Test
    fun `completion waits for audible frames and cursor does not lead queued output`() {
        val history = PcmHistory(tempFolder.newFolder(), 1000, 1_000_000, 100)
        history.append(ByteArray(200))
        val written = CountDownLatch(1)
        val complete = CountDownLatch(1)
        val head = java.util.concurrent.atomic.AtomicLong()
        val progress = java.lang.Object()
        val sink = object : FakeAudioSink() {
            override val playedFrames: Long get() = head.get()
            override fun write(buffer: ByteArray, offset: Int, size: Int): Int {
                return super.write(buffer, offset, size).also { written.countDown() }
            }
            override fun awaitProgress(timeoutMillis: Long) { synchronized(progress) { progress.wait(timeoutMillis) } }
        }
        val player = AudioPreviewPlayer({ history.snapshot(it) }, sinkFactory = { sink })
        try {
            player.play(AudioEdit(AudioRange(0, 100)), onComplete = { complete.countDown() })
            assertTrue(written.await(3, TimeUnit.SECONDS))
            assertTrue(player.isPlaying)
            assertFalse(sink.closed)
            assertEquals(0L, player.currentFrame)
            head.set(100)
            synchronized(progress) { progress.notifyAll() }
            assertTrue(complete.await(3, TimeUnit.SECONDS))
            assertEquals(100L, player.currentFrame)
            assertTrue(sink.closed)
        } finally {
            player.close()
            history.close()
        }
    }

    @Test
    fun `short write failure does not advance over unwritten audio`() {
        val history = PcmHistory(tempFolder.newFolder(), 1000, 1_000_000, 100)
        history.append(ByteArray(200))
        val failed = CountDownLatch(1)
        val error = AtomicReference<PreviewFailure?>()
        val complete = AtomicBoolean(false)
        val sink = object : FakeAudioSink() {
            override fun write(buffer: ByteArray, offset: Int, size: Int): Int =
                if (output.size() == 0) super.write(buffer, offset, 2) else -1
        }
        val player = AudioPreviewPlayer({ history.snapshot(it) }, sinkFactory = { sink })
        try {
            player.play(AudioEdit(AudioRange(0, 100)), onComplete = { complete.set(true) },
                onError = { error.set(it); failed.countDown() })
            assertTrue(failed.await(3, TimeUnit.SECONDS))
            assertEquals(PreviewFailure.OUTPUT_FAILED, error.get())
            assertEquals(1L, player.currentFrame)
            assertFalse(complete.get())
            assertTrue(sink.closed)
        } finally { player.close(); history.close() }
    }

    @Test
    fun `queued callbacks from a stopped generation are ignored on delivery`() {
        val history = PcmHistory(tempFolder.newFolder(), 1000, 1_000_000, 100)
        history.append(ByteArray(200))
        val queued = CountDownLatch(2)
        val callbacks = LinkedBlockingQueue<Runnable>()
        val progress = AtomicInteger()
        val completed = AtomicBoolean(false)
        val player = AudioPreviewPlayer({ history.snapshot(it) }, sinkFactory = { FakeAudioSink() },
            callbackExecutor = Executor { callbacks.add(it); queued.countDown() })
        try {
            player.play(AudioEdit(AudioRange(0, 100)), onProgress = { progress.incrementAndGet() },
                onComplete = { completed.set(true) })
            assertTrue(queued.await(3, TimeUnit.SECONDS))
            player.stop()
            while (true) (callbacks.poll() ?: break).run()
            assertEquals(0, progress.get())
            assertFalse(completed.get())
        } finally { player.close(); history.close() }
    }

    @Test
    fun `busy callback dispatcher retains a bounded latest progress update`() {
        val history = PcmHistory(tempFolder.newFolder(), 1000, 1_000_000, 100)
        history.append(ByteArray(2000))
        val clock = java.util.concurrent.atomic.AtomicLong()
        val closed = CountDownLatch(1)
        val callbacks = LinkedBlockingQueue<Runnable>()
        val complete = AtomicBoolean(false)
        val lastFrame = java.util.concurrent.atomic.AtomicLong()
        val sink = object : FakeAudioSink() {
            override fun write(buffer: ByteArray, offset: Int, size: Int): Int {
                clock.addAndGet(50_000_000L)
                return super.write(buffer, offset, 2)
            }
            override fun close() { super.close(); closed.countDown() }
        }
        val player = AudioPreviewPlayer({ history.snapshot(it) }, sinkFactory = { sink },
            callbackExecutor = Executor { callbacks.add(it) }, nowNanos = { clock.get() })
        try {
            player.play(AudioEdit(AudioRange(0, 1000)), onProgress = { lastFrame.set(it) }, onComplete = { complete.set(true) })
            assertTrue(closed.await(3, TimeUnit.SECONDS))
            assertTrue("Progress must not fill an unavailable UI queue: ${callbacks.size}", callbacks.size <= 2)
            while (!complete.get()) checkNotNull(callbacks.poll(3, TimeUnit.SECONDS)).run()
            assertEquals(1000L, lastFrame.get())
        } finally { player.close(); history.close() }
    }

    @Test
    fun `output that accepts no frames fails without skipping the source`() {
        val history = PcmHistory(tempFolder.newFolder(), 1000, 1_000_000, 100)
        history.append(ByteArray(200))
        val clock = java.util.concurrent.atomic.AtomicLong()
        val done = CountDownLatch(1)
        val error = AtomicReference<PreviewFailure?>()
        val sink = object : FakeAudioSink() {
            override fun write(buffer: ByteArray, offset: Int, size: Int) = 0
            override fun awaitProgress(timeoutMillis: Long) { clock.addAndGet(timeoutMillis * 1_000_000L) }
        }
        val player = AudioPreviewPlayer({ history.snapshot(it) }, sinkFactory = { sink },
            nowNanos = { clock.get() }, stallTimeoutMillis = 50)
        try {
            player.play(AudioEdit(AudioRange(0, 100)), onError = { error.set(it); done.countDown() })
            assertTrue(done.await(3, TimeUnit.SECONDS))
            assertEquals(PreviewFailure.OUTPUT_STALLED, error.get())
            assertEquals(0L, player.currentFrame)
            assertTrue(sink.closed)
            assertFalse(player.isPlaying)
        } finally { player.close(); history.close() }
    }

    @Test
    fun `unavailable source reports failure and releases its output`() {
        val done = CountDownLatch(1)
        val error = AtomicReference<PreviewFailure?>()
        val sink = FakeAudioSink()
        val player = AudioPreviewPlayer({ null }, sinkFactory = { sink })
        try {
            player.play(AudioEdit(AudioRange(0, 100)), onError = { error.set(it); done.countDown() })
            assertTrue(done.await(3, TimeUnit.SECONDS))
            assertEquals(PreviewFailure.SOURCE_UNAVAILABLE, error.get())
            assertTrue(sink.closed)
            assertFalse(player.isPlaying)
        } finally { player.close() }
    }

    @Test
    fun `result preview normalizes amplitude using kept ranges while original keeps unity gain`() {
        val history = PcmHistory(tempFolder.newFolder(), chunkFrames = 48_000, maxBytes = 1_000_000, maxFiles = 100)
        val totalFrames = 4800 // 100 ms @ 48 kHz
        val data = ByteArray(totalFrames * 2)
        // Frames 0..2400: quiet 440 Hz tone (sample amplitude ~1000 = ~0.03), frames 2400..4800: loud excluded cut (amplitude 25000).
        for (i in 0 until totalFrames) {
            val amp = if (i < 2400) 1000 else 25000
            val s = (kotlin.math.sin(2.0 * kotlin.math.PI * 440.0 * i / 48_000.0) * amp).toInt().toShort()
            data[i * 2] = (s.toInt() and 0xFF).toByte()
            data[i * 2 + 1] = ((s.toInt() ushr 8) and 0xFF).toByte()
        }
        history.retain(listOf(AudioRange(0, totalFrames.toLong())))
        history.append(data)

        val edit = AudioEdit(AudioRange(0, totalFrames.toLong()), exclusions = listOf(AudioRange(2400, totalFrames.toLong())))

        val resultSink = FakeAudioSink()
        val originalSink = FakeAudioSink()
        val player = AudioPreviewPlayer(
            snapshotProvider = { history.snapshot(it) },
            sampleRate = 48_000,
            sinkFactory = { if (resultSink.output.size() == 0) resultSink else originalSink },
        )
        try {
            val doneResult = CountDownLatch(1)
            player.play(edit, mode = PreviewMode.RESULT, normalize = true, onComplete = { doneResult.countDown() })
            assertTrue(doneResult.await(3, TimeUnit.SECONDS))

            val doneOriginal = CountDownLatch(1)
            player.play(edit, mode = PreviewMode.ORIGINAL, normalize = true, onComplete = { doneOriginal.countDown() })
            assertTrue(doneOriginal.await(3, TimeUnit.SECONDS))

            val resultBytes = resultSink.output.toByteArray()
            val originalBytes = originalSink.output.toByteArray()
            val resultMax = (0 until resultBytes.size / 2).maxOf { idx ->
                kotlin.math.abs(((resultBytes[idx * 2].toInt() and 0xFF) or (resultBytes[idx * 2 + 1].toInt() shl 8)).toShort().toInt())
            }
            val origFirstWindowMax = (0 until 2400).maxOf { idx ->
                kotlin.math.abs(((originalBytes[idx * 2].toInt() and 0xFF) or (originalBytes[idx * 2 + 1].toInt() shl 8)).toShort().toInt())
            }
            // Quiet kept region (~1000 peak) is boosted > 4x (~7000+) while original first window keeps <= 1000.
            assertTrue("Expected boosted result peak > 4000, got $resultMax", resultMax > 4000)
            assertTrue("Expected original peak <= 1000, got $origFirstWindowMax", origFirstWindowMax <= 1000)
        } finally {
            player.close()
            history.close()
        }
    }

    @Test
    fun `result speed scales output length and tracks progress while original keeps 1x`() {
        val history = PcmHistory(tempFolder.newFolder(), chunkFrames = 48_000, maxBytes = 1_000_000, maxFiles = 100)
        val totalFrames = 48_000 // 1 s @ 48 kHz
        val data = ByteArray(totalFrames * 2)
        for (i in 0 until totalFrames) {
            val s = (kotlin.math.sin(2.0 * kotlin.math.PI * 220.0 * i / 48_000.0) * 10_000).toInt().toShort()
            data[i * 2] = (s.toInt() and 0xFF).toByte()
            data[i * 2 + 1] = ((s.toInt() ushr 8) and 0xFF).toByte()
        }
        history.retain(listOf(AudioRange(0, totalFrames.toLong())))
        history.append(data)

        val edit = AudioEdit(AudioRange(0, totalFrames.toLong()), exclusions = listOf(AudioRange(16_000, 24_000)))
        // Kept frames = 40,000. At 2.0x -> ~20,000 frames; Original at 1.0x -> 48,000 frames.
        val fastSink = FakeAudioSink()
        val origSink = FakeAudioSink()
        var currentSink = fastSink
        val player = AudioPreviewPlayer(
            snapshotProvider = { history.snapshot(it) },
            sampleRate = 48_000,
            sinkFactory = { currentSink },
        )
        try {
            val progressFrames = mutableListOf<Long>()
            val doneFast = CountDownLatch(1)
            player.play(
                edit,
                mode = PreviewMode.RESULT,
                speed = 2.0f,
                onProgress = { progressFrames += it },
                onComplete = { doneFast.countDown() },
            )
            assertTrue(doneFast.await(3, TimeUnit.SECONDS))
            val fastFrames = fastSink.output.size() / 2
            assertTrue("Expected ~20k frames at 2.0x, got $fastFrames", fastFrames in 19_000..21_000)
            assertTrue(progressFrames.isNotEmpty())
            assertEquals(totalFrames.toLong(), progressFrames.last())

            currentSink = origSink
            val doneOrig = CountDownLatch(1)
            player.play(edit, mode = PreviewMode.ORIGINAL, speed = 2.0f, onComplete = { doneOrig.countDown() })
            assertTrue(doneOrig.await(3, TimeUnit.SECONDS))
            assertEquals(totalFrames, origSink.output.size() / 2)
        } finally {
            player.close()
            history.close()
        }
    }

    @Test
    fun `seek without explicit speed retains speed from preceding seek`() {
        val history = PcmHistory(tempFolder.newFolder(), chunkFrames = 48_000, maxBytes = 1_000_000, maxFiles = 100)
        val totalFrames = 48_000
        val data = ByteArray(totalFrames * 2)
        for (i in 0 until totalFrames) {
            val s = (kotlin.math.sin(2.0 * kotlin.math.PI * 220.0 * i / 48_000.0) * 10_000).toInt().toShort()
            data[i * 2] = (s.toInt() and 0xFF).toByte()
            data[i * 2 + 1] = ((s.toInt() ushr 8) and 0xFF).toByte()
        }
        history.retain(listOf(AudioRange(0, totalFrames.toLong())))
        history.append(data)

        val edit = AudioEdit(AudioRange(0, totalFrames.toLong()))
        val sink0Started = CountDownLatch(1)
        val sink0Release = CountDownLatch(1)
        val sink1Started = CountDownLatch(1)
        val sink1Release = CountDownLatch(1)
        val finalSink = FakeAudioSink()
        val sinkIndex = AtomicInteger()
        val player = AudioPreviewPlayer(
            snapshotProvider = { history.snapshot(it) },
            sampleRate = 48_000,
            sinkFactory = {
                when (sinkIndex.getAndIncrement()) {
                    0 -> object : FakeAudioSink() {
                        override fun write(buffer: ByteArray, offset: Int, size: Int): Int {
                            sink0Started.countDown()
                            sink0Release.await(3, TimeUnit.SECONDS)
                            return super.write(buffer, offset, size)
                        }
                        override fun stop() { super.stop(); sink0Release.countDown() }
                        override fun close() { super.close(); sink0Release.countDown() }
                    }
                    1 -> object : FakeAudioSink() {
                        override fun write(buffer: ByteArray, offset: Int, size: Int): Int {
                            sink1Started.countDown()
                            sink1Release.await(3, TimeUnit.SECONDS)
                            return super.write(buffer, offset, size)
                        }
                        override fun stop() { super.stop(); sink1Release.countDown() }
                        override fun close() { super.close(); sink1Release.countDown() }
                    }
                    else -> finalSink
                }
            },
        )
        try {
            val done = CountDownLatch(1)
            player.play(edit, mode = PreviewMode.RESULT, speed = 1.0f, onComplete = { done.countDown() })
            assertTrue(sink0Started.await(3, TimeUnit.SECONDS))
            // First seek switches to 2.0x; second seek omits speed and must retain 2.0x rather than 1.0x.
            player.seek(0L, edit = edit, mode = PreviewMode.RESULT, speed = 2.0f)
            assertTrue(sink1Started.await(3, TimeUnit.SECONDS))
            player.seek(24_000L)
            assertTrue(done.await(3, TimeUnit.SECONDS))
            val outFrames = finalSink.output.size() / 2
            assertTrue("Expected ~12k frames from frame 24k at 2.0x, got $outFrames", outFrames in 10_000..14_000)
        } finally {
            sink0Release.countDown()
            sink1Release.countDown()
            player.close()
            history.close()
        }
    }

    @Test
    fun `play with endFrame bounds Result and Original snippets and reports progress at endFrame`() {
        val history = PcmHistory(tempFolder.newFolder(), chunkFrames = 1000, maxBytes = 1_000_000, maxFiles = 100)
        val data = ByteArray(2000) { ((it / 2) % 127 + 1).toByte() }
        history.append(data)
        history.retain(listOf(AudioRange(0, 1000)))

        val edit = AudioEdit(
            selection = AudioRange(100, 900),
            exclusions = listOf(AudioRange(300, 500)),
        )
        // Result snippet [200, 650) -> kept [200, 300) (100f) + [500, 650) (150f) = 250 frames (500 bytes)
        val resultSink = FakeAudioSink()
        val resultProgress = AtomicReference<Long>()
        val resultDone = CountDownLatch(1)
        val player = AudioPreviewPlayer(
            snapshotProvider = { history.snapshot(it) },
            sampleRate = 48_000,
            sinkFactory = { resultSink },
        )
        try {
            player.play(
                edit,
                mode = PreviewMode.RESULT,
                startFrame = 200L,
                endFrame = 650L,
                onProgress = { resultProgress.set(it) },
                onComplete = { resultDone.countDown() },
            )
            assertTrue(resultDone.await(3, TimeUnit.SECONDS))
            assertEquals(500, resultSink.output.size())
            assertEquals(650L, resultProgress.get())
            assertEquals(650L, player.currentFrame)

            // Empty kept snippet inside exclusion completes immediately without starting sink
            val emptySinkStarts = AtomicInteger()
            val emptyDone = CountDownLatch(1)
            val emptyProgress = AtomicReference<Long>()
            val emptyPlayer = AudioPreviewPlayer(
                snapshotProvider = { history.snapshot(it) },
                sampleRate = 48_000,
                sinkFactory = { emptySinkStarts.incrementAndGet(); FakeAudioSink() },
            )
            try {
                emptyPlayer.play(
                    edit,
                    mode = PreviewMode.RESULT,
                    startFrame = 320L,
                    endFrame = 480L,
                    onProgress = { emptyProgress.set(it) },
                    onComplete = { emptyDone.countDown() },
                )
                assertTrue(emptyDone.await(3, TimeUnit.SECONDS))
                assertEquals(0, emptySinkStarts.get())
                assertEquals(500L, emptyProgress.get())
            } finally {
                emptyPlayer.close()
            }

            // Original snippet [200, 450) plays continuous 250 frames (500 bytes)
            val origSink = FakeAudioSink()
            val origDone = CountDownLatch(1)
            val origPlayer = AudioPreviewPlayer(
                snapshotProvider = { history.snapshot(it) },
                sampleRate = 48_000,
                sinkFactory = { origSink },
            )
            try {
                origPlayer.play(
                    edit,
                    mode = PreviewMode.ORIGINAL,
                    startFrame = 200L,
                    endFrame = 450L,
                    onComplete = { origDone.countDown() },
                )
                assertTrue(origDone.await(3, TimeUnit.SECONDS))
                assertEquals(500, origSink.output.size())
                assertEquals(450L, origPlayer.currentFrame)
            } finally {
                origPlayer.close()
            }
        } finally {
            player.close()
            history.close()
        }
    }

    @Test
    fun `result preview matches spliced export byte for byte with and without normalization`() {
        val history = PcmHistory(tempFolder.newFolder(), chunkFrames = 48_000, maxBytes = 2_000_000, maxFiles = 100)
        val rate = 48_000
        val totalFrames = rate * 2
        val data = ByteArray(totalFrames * 2)
        for (i in 0 until rate / 2) {
            val s = (kotlin.math.sin(2.0 * kotlin.math.PI * 200.0 * i / rate) * 3000.0).toInt()
            encodePcm16Sample(data, i * 2, s)
        }
        for (i in rate until totalFrames) {
            val s = (-kotlin.math.sin(2.0 * kotlin.math.PI * 200.0 * i / rate) * 3000.0).toInt()
            encodePcm16Sample(data, i * 2, s)
        }
        history.retain(listOf(AudioRange(0, totalFrames.toLong())))
        history.append(data)

        val edit = AudioEdit(AudioRange(0, totalFrames.toLong()), listOf(AudioRange(rate / 2L, rate.toLong())))
        val expectedPlan = history.snapshot(edit.selection).use { lease ->
            AudioSplicePlan.resolve(edit, rate, readSlice = { slice -> lease.readBytes(slice) })
        }
        val expectedRaw = history.snapshot(edit.selection).use { lease ->
            lease.openStream().use { raw -> AudioEditInputStream(raw, edit, expectedPlan).readBytes() }
        }
        val expectedGain = AudioNormalizer.analyze(
            java.io.ByteArrayInputStream(expectedRaw),
            expectedPlan.outputFrames,
            rate,
        )
        val expectedNormalized = expectedRaw.copyOf().also {
            AudioNormalizer.applyPcm16(it, 0, it.size, expectedGain)
        }

        val rawSink = FakeAudioSink()
        val normSink = FakeAudioSink()
        var currentSink = rawSink
        val player = AudioPreviewPlayer(
            snapshotProvider = { history.snapshot(it) },
            sampleRate = rate,
            sinkFactory = { currentSink },
        )
        try {
            val doneRaw = CountDownLatch(1)
            player.play(edit, mode = PreviewMode.RESULT, normalize = false, onComplete = { doneRaw.countDown() })
            assertTrue(doneRaw.await(3, TimeUnit.SECONDS))
            assertTrue(rawSink.output.toByteArray().contentEquals(expectedRaw))

            currentSink = normSink
            val doneNorm = CountDownLatch(1)
            player.play(edit, mode = PreviewMode.RESULT, normalize = true, onComplete = { doneNorm.countDown() })
            assertTrue(doneNorm.await(3, TimeUnit.SECONDS))
            assertTrue(normSink.output.toByteArray().contentEquals(expectedNormalized))
        } finally {
            player.close()
            history.close()
        }
    }

    @Test
    fun `playback head tracker ignores small backward jitter while handling 32-bit wrap`() {
        val tracker = PlaybackHeadTracker()
        assertEquals(0L, tracker.advance(0))
        assertEquals(1000L, tracker.advance(1000))
        // Small backward HAL jitter must not jump forward by 2^32.
        assertEquals(1000L, tracker.advance(980))
        assertEquals(1000L, tracker.advance(999))
        assertEquals(1050L, tracker.advance(1050))

        // True unsigned 32-bit rollover advances epoch by 2^32.
        val nearWrap = 0xFFFF_FF00.toInt()
        assertEquals(0xFFFF_FF00L, tracker.advance(nearWrap))
        assertEquals(0x1_0000_0040L, tracker.advance(0x40))
    }

    @Test
    fun `result preview with startFrame after start keeps same splice plan with normalize off and on`() {
        val history = PcmHistory(tempFolder.newFolder(), chunkFrames = 48_000, maxBytes = 2_000_000, maxFiles = 100)
        val rate = 48_000
        val totalFrames = rate * 2
        val data = ByteArray(totalFrames * 2)
        val cutStart = rate / 2
        val cutEnd = rate
        for (i in 0 until cutStart) {
            val s = (kotlin.math.sin(2.0 * kotlin.math.PI * 200.0 * i / rate) * 10_000.0).toInt()
            encodePcm16Sample(data, i * 2, s)
        }
        for (i in cutEnd until totalFrames) {
            val s = (-kotlin.math.sin(2.0 * kotlin.math.PI * 200.0 * i / rate) * 10_000.0).toInt()
            encodePcm16Sample(data, i * 2, s)
        }
        history.retain(listOf(AudioRange(0, totalFrames.toLong())))
        history.append(data)

        val edit = AudioEdit(AudioRange(0, totalFrames.toLong()), listOf(AudioRange(cutStart.toLong(), cutEnd.toLong())))
        val fullPlan = history.snapshot(edit.selection).use { lease ->
            AudioSplicePlan.resolve(edit, rate, readSlice = { slice -> lease.readBytes(slice) })
        }
        // Start close enough to the cut that the left side is trimmed relative to the full edit.
        val startFrame = (cutStart - 1000).toLong()
        val window = AudioRange(startFrame, totalFrames.toLong())
        val expectedWindowPlan = history.snapshot(window).use { lease ->
            fullPlan.slice(window, rate, readSlice = { slice -> lease.readBytes(slice) })
        }
        val expectedRaw = history.snapshot(window).use { lease ->
            lease.openStream().use { raw -> AudioEditInputStream(raw, AudioEdit(window, edit.exclusions), expectedWindowPlan).readBytes() }
        }

        val rawSink = FakeAudioSink()
        val player = AudioPreviewPlayer(
            snapshotProvider = { history.snapshot(it) },
            sampleRate = rate,
            sinkFactory = { rawSink },
        )
        try {
            val done = CountDownLatch(1)
            player.play(edit, mode = PreviewMode.RESULT, startFrame = startFrame, normalize = false, onComplete = { done.countDown() })
            assertTrue(done.await(3, TimeUnit.SECONDS))
            assertTrue(rawSink.output.toByteArray().contentEquals(expectedRaw))
        } finally {
            player.close()
            history.close()
        }
    }

    @Test
    fun `stale progress update does not fire after completion`() {
        val history = PcmHistory(tempFolder.newFolder(), 1000, 1_000_000, 100)
        history.append(ByteArray(200))
        val clock = java.util.concurrent.atomic.AtomicLong()
        val callbacks = LinkedBlockingQueue<Runnable>()
        val events = mutableListOf<String>()
        val closed = CountDownLatch(1)
        val sink = object : FakeAudioSink() {
            override fun write(buffer: ByteArray, offset: Int, size: Int): Int {
                clock.addAndGet(50_000_000L)
                return super.write(buffer, offset, 2)
            }
            override fun close() { super.close(); closed.countDown() }
        }
        val player = AudioPreviewPlayer(
            snapshotProvider = { history.snapshot(it) },
            sinkFactory = { sink },
            callbackExecutor = Executor { callbacks.add(it) },
            nowNanos = { clock.get() },
        )
        try {
            player.play(
                AudioEdit(AudioRange(0, 100)),
                onProgress = { events += "progress:$it" },
                onComplete = { events += "complete" },
            )
            assertTrue(closed.await(3, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while ("complete" !in events && System.nanoTime() < deadline) {
                callbacks.poll(100, TimeUnit.MILLISECONDS)?.run()
            }
            while (true) (callbacks.poll() ?: break).run()
            assertEquals("complete", events.last())
            assertEquals("progress:100", events[events.lastIndex - 1])
        } finally {
            player.close()
            history.close()
        }
    }
}
