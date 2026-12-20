package com.vpr.screenlate.overlay.anki

import android.media.ExifInterface
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.junit.Test

class NoteImageSourcesTest {

    @Test
    fun anUnresponsiveProviderCannotBlockTheNextImageRead() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val stalled = FutureTask {
            started.countDown()
            while (release.count > 0) {
                try {
                    release.await()
                } catch (_: InterruptedException) {
                    // This provider does not return on interruption.
                }
            }
        }
        try {
            NoteImageSources.imageReader.execute(stalled)
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue()
            stalled.cancel(true)
            val retry = FutureTask { "image" }
            NoteImageSources.imageReader.execute(retry)
            assertThat(retry.get(5, TimeUnit.SECONDS)).isEqualTo("image")
        } finally {
            release.countDown()
        }
    }

    @Test
    fun exifTransformMapsAllEightOrientationsForFlipThenRotate() {
        // decodeUpright applies horizontal flip (-x, y) BEFORE clockwise rotation in Y-down coordinates:
        //   ROTATE_90:  (x, y) -> (-y, x)
        //   ROTATE_180: (x, y) -> (-x, -y)
        //   ROTATE_270: (x, y) -> (y, -x)
        //   FLIP_H:     (x, y) -> (-x, y)
        //   FLIP_V:     (x, y) -> (-x, y) -> rot180 -> (x, -y)
        //   TRANSPOSE:  (x, y) -> (-x, y) -> rot270 -> (y, x)
        //   TRANSVERSE: (x, y) -> (-x, y) -> rot90  -> (-y, -x)
        assertThat(FileNoteImage.exifTransform(ExifInterface.ORIENTATION_NORMAL)).isEqualTo(0 to false)
        assertThat(FileNoteImage.exifTransform(ExifInterface.ORIENTATION_ROTATE_90)).isEqualTo(90 to false)
        assertThat(FileNoteImage.exifTransform(ExifInterface.ORIENTATION_ROTATE_180)).isEqualTo(180 to false)
        assertThat(FileNoteImage.exifTransform(ExifInterface.ORIENTATION_ROTATE_270)).isEqualTo(270 to false)
        assertThat(FileNoteImage.exifTransform(ExifInterface.ORIENTATION_FLIP_HORIZONTAL)).isEqualTo(0 to true)
        assertThat(FileNoteImage.exifTransform(ExifInterface.ORIENTATION_FLIP_VERTICAL)).isEqualTo(180 to true)
        assertThat(FileNoteImage.exifTransform(ExifInterface.ORIENTATION_TRANSPOSE)).isEqualTo(270 to true)
        assertThat(FileNoteImage.exifTransform(ExifInterface.ORIENTATION_TRANSVERSE)).isEqualTo(90 to true)
    }
}
