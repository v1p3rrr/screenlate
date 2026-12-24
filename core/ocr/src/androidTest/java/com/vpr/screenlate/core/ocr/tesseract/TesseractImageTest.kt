package com.vpr.screenlate.core.ocr.tesseract

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TesseractImageTest {
    @Test
    fun lightImageKeepsItsOriginalBitmap() {
        val image = Bitmap.createBitmap(13, 17, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(Color.rgb(128, 128, 128))
            assertSame(image, TesseractOcrEngine().prepared(image))
        } finally {
            image.recycle()
        }
    }

    @Test
    fun darkImageInvertsEveryPixelWithTheOriginalAlpha() {
        val width = 13
        val height = 17
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(Color.rgb(21, 33, 54))
            image.setPixel(4, 5, Color.argb(140, 123, 45, 67))
            image.setPixel(width - 1, height - 1, Color.WHITE)
            val expected = IntArray(width * height)
            image.getPixels(expected, 0, width, 0, 0, width, height)
            for (i in expected.indices) expected[i] = expected[i] xor 0x00FFFFFF
            val oldOutput = Bitmap.createBitmap(expected, width, height, Bitmap.Config.ARGB_8888)
            val inverted = TesseractOcrEngine().prepared(image)
            try {
                oldOutput.getPixels(expected, 0, width, 0, 0, width, height)
                val actual = IntArray(expected.size)
                inverted.getPixels(actual, 0, width, 0, 0, width, height)
                assertArrayEquals(expected, actual)
            } finally {
                inverted.recycle()
                oldOutput.recycle()
            }
        } finally {
            image.recycle()
        }
    }
}
