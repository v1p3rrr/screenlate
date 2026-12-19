package com.vpr.screenlate.overlay.anki

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ImagePickerRequestTest {
    @Test
    fun `missing picker host reports launch failure`() = runTest {
        val request = ImagePickerRequest()
        val error = runCatching { request.awaitResult(5000) }.exceptionOrNull()
        assertThat(error).isInstanceOf(ImagePickerLaunchException::class.java)
        assertThat(testScheduler.currentTime).isEqualTo(5000L)
    }

    @Test
    fun `startup deadline does not limit time to pick a photo`() = runTest {
        val request = ImagePickerRequest()
        val result = async { request.awaitResult(5000) }
        runCurrent()
        request.hostReady.complete(Unit)
        advanceTimeBy(60000)
        assertThat(result.isActive).isTrue()
        request.result.complete(null)
        assertThat(result.await()).isNull()
    }

    @Test
    fun `launch error reaches the caller immediately`() = runTest {
        val request = ImagePickerRequest()
        request.failLaunch()
        val error = runCatching { request.awaitResult(5000) }.exceptionOrNull()
        assertThat(error).isInstanceOf(ImagePickerLaunchException::class.java)
        assertThat(testScheduler.currentTime).isEqualTo(0L)
    }
}
