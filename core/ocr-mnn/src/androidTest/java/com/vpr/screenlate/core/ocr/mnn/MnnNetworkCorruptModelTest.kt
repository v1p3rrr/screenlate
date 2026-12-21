package com.vpr.screenlate.core.ocr.mnn

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import org.junit.Assert.assertThrows
import org.junit.Test

class MnnNetworkCorruptModelTest {
    @Test
    fun corruptModelFileThrowsIoExceptionWithoutCrashing() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val corrupt = File(context.cacheDir, "corrupt-test.mnn")
        try {
            corrupt.writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07))
            assertThrows(IOException::class.java) {
                MnnNetwork(corrupt.path, threads = 1)
            }
        } finally {
            corrupt.delete()
        }
    }
}
