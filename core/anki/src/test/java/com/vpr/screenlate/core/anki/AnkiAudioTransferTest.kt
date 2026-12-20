package com.vpr.screenlate.core.anki

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AnkiAudioTransferTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun timedOutProviderRetainsItsFileAndDoesNotBlockRetry() = runBlocking {
        val source = folder.newFile("clip.opus").apply { writeText("audio fixture") }
        val transfer = AnkiAudioTransfer(folder.root, timeoutMillis = 500)
        val blockedFile = AtomicReference<File>()
        val release = CountDownLatch(1)
        val read = CountDownLatch(1)
        val contents = AtomicReference<String>()
        try {
            assertThat(transfer.copy(source) { staged ->
                blockedFile.set(staged)
                release.await()
                contents.set(staged.readText())
                read.countDown()
                "late"
            }).isNull()
            val old = checkNotNull(blockedFile.get())
            assertThat(old.exists()).isTrue()
            assertThat(transfer.copy(source) { staged -> staged.readText() }).isEqualTo("audio fixture")
            source.delete()
            release.countDown()
            assertThat(read.await(5, TimeUnit.SECONDS)).isTrue()
            assertThat(contents.get()).isEqualTo("audio fixture")
        } finally {
            release.countDown()
        }
    }
}
