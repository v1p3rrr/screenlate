package com.vpr.screenlate.overlay.capture

import android.content.Context
import android.content.ContextWrapper
import android.media.projection.MediaProjection
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import sun.misc.Unsafe

@OptIn(ExperimentalCoroutinesApi::class)
class LegacyMediaProjectionCapturerTest {

    private fun unsafe(): Unsafe =
        Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as Unsafe

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        MediaProjectionHolder.setProjectionForTest(null)
    }

    @After
    fun tearDown() {
        MediaProjectionHolder.setProjectionForTest(null)
        Dispatchers.resetMain()
    }

    @Test
    fun `invalidateIfMatches clears cached projection when matching`() = runTest {
        val projection = unsafe().allocateInstance(MediaProjection::class.java) as MediaProjection
        val context = unsafe().allocateInstance(ContextWrapper::class.java) as Context
        MediaProjectionHolder.setProjectionForTest(projection)
        assertThat(MediaProjectionHolder.hasActiveProjection).isTrue()

        MediaProjectionHolder.invalidateIfMatches(context, projection)

        assertThat(MediaProjectionHolder.hasActiveProjection).isFalse()
    }

    @Test
    fun `invalidateIfMatches keeps newer projection when stale instance fails`() = runTest {
        val stale = unsafe().allocateInstance(MediaProjection::class.java) as MediaProjection
        val active = unsafe().allocateInstance(MediaProjection::class.java) as MediaProjection
        val context = unsafe().allocateInstance(ContextWrapper::class.java) as Context
        MediaProjectionHolder.setProjectionForTest(active)

        MediaProjectionHolder.invalidateIfMatches(context, stale)

        assertThat(MediaProjectionHolder.hasActiveProjection).isTrue()
    }
}
