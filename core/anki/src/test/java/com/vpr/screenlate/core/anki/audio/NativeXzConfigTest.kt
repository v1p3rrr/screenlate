package com.vpr.screenlate.core.anki.audio

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NativeXzConfigTest {
    @Test
    fun `chooses thread count and memory limits within safe bounds for 64-bit and 32-bit devices`() {
        val phone64 = chooseXzDecoderConfig(availableProcessors = 8, is64Bit = true)
        assertThat(phone64.threads).isEqualTo(4)
        assertThat(phone64.memlimitThreading).isEqualTo(256L * 1024L * 1024L)
        assertThat(phone64.memlimitStop).isEqualTo(256L * 1024L * 1024L)

        val highCore64 = chooseXzDecoderConfig(availableProcessors = 16, is64Bit = true)
        assertThat(highCore64.threads).isEqualTo(4)
        assertThat(highCore64.memlimitThreading).isEqualTo(256L * 1024L * 1024L)

        val quadCore64 = chooseXzDecoderConfig(availableProcessors = 4, is64Bit = true)
        assertThat(quadCore64.threads).isEqualTo(2)
        assertThat(quadCore64.memlimitThreading).isEqualTo(128L * 1024L * 1024L)

        val phone32 = chooseXzDecoderConfig(availableProcessors = 8, is64Bit = false)
        assertThat(phone32.threads).isEqualTo(2)
        assertThat(phone32.memlimitThreading).isEqualTo(128L * 1024L * 1024L)
        assertThat(phone32.memlimitStop).isEqualTo(128L * 1024L * 1024L)

        val singleCore = chooseXzDecoderConfig(availableProcessors = 1, is64Bit = false)
        assertThat(singleCore.threads).isEqualTo(1)
        assertThat(singleCore.memlimitThreading).isEqualTo(128L * 1024L * 1024L)
    }
}
