package com.vpr.screenlate.overlay.ui

import android.graphics.Color
import android.os.SystemClock
import android.provider.Settings
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.core.ocr.OcrEngineType
import com.vpr.screenlate.core.ocr.OcrLine
import com.vpr.screenlate.core.ocr.OcrPage
import com.vpr.screenlate.core.ocr.OcrParagraph
import com.vpr.screenlate.core.ocr.OcrWord
import com.vpr.screenlate.core.ocr.TextLayout
import com.vpr.screenlate.overlay.R
import com.vpr.screenlate.overlay.source.TextFrame
import java.lang.reflect.Proxy
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assume.assumeTrue
import org.junit.Test

@SdkSuppress(minSdkVersion = 30)
class TextSelectionDeviceTest {
    @Test
    fun sweepsAcrossVerticalColumnsAndMovesTheStartHandleInEInk() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue("Requires the test package's overlay permission", Settings.canDrawOverlays(context))
        val real = context.getSystemService(WindowManager::class.java)
        val screen = real.currentWindowMetrics.bounds
        val density = context.resources.displayMetrics.density
        val unit = minOf(32f * density, screen.width() / 12f, screen.height() / 14f)
        val right = Box(unit * 6, unit * 4, unit * 7, unit * 8)
        val left = right.offset(-unit * 2, 0f)
        fun column(text: String, box: Box) = OcrLine(listOf(OcrWord(text, "", box)), box, vertical = true)
        val layout = TextLayout(OcrPage(screen.width(), screen.height(), listOf(
            OcrParagraph(listOf(column("日本語文", right), column("春夏秋冬", left))),
        ), OcrEngineType.LENS))
        val model = TextSelectionModel.from(layout, TextFrame.Screen, locale = Locale.JAPANESE)
        lateinit var root: View
        val manager = Proxy.newProxyInstance(WindowManager::class.java.classLoader, arrayOf(WindowManager::class.java)) { _, method, args ->
            if (method.name == "addView") {
                root = args!![0] as View
                val params = (args[1] as WindowManager.LayoutParams).apply {
                    // This independent instrumentation package has no accessibility service token.
                    type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                }
                real.addView(root, params)
                null
            } else {
                method.invoke(real, *(args ?: emptyArray()))
            }
        } as WindowManager
        val selection = TextSelectionOverlay(context, manager)
        var copied = ""
        try {
            withContext(Dispatchers.Main) {
                assertThat(selection.show(
                    model, Box(0f, unit, screen.width().toFloat(), screen.height() - unit),
                    Color.MAGENTA, dark = true, eInk = true, haptics = false,
                    onCopy = { copied = it }, onShare = {}, onDismiss = {},
                )).isTrue()
            }
            instrumentation.waitForIdleSync()
            val origin = withContext(Dispatchers.Main) { IntArray(2).also(root::getLocationOnScreen) }
            fun swipe(startX: Float, startY: Float, endX: Float, endY: Float) {
                val down = SystemClock.uptimeMillis()
                for (i in 0..10) {
                    val action = when (i) {
                        0 -> MotionEvent.ACTION_DOWN
                        10 -> MotionEvent.ACTION_UP
                        else -> MotionEvent.ACTION_MOVE
                    }
                    val x = startX + (endX - startX) * i / 10 + origin[0]
                    val y = startY + (endY - startY) * i / 10 + origin[1]
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    try { check(instrumentation.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
                }
                instrumentation.waitForIdleSync()
            }
            swipe(right.centerX, right.top + unit * .5f, left.centerX, left.top + unit * 1.5f)
            withContext(Dispatchers.Main) {
                assertThat(root.labels().map { it.text.toString() }).contains("日本語文春夏")
            }

            val handleY = right.top - 11 * density * 1.15f
            swipe(right.centerX, handleY, right.centerX, handleY + unit)
            withContext(Dispatchers.Main) {
                assertThat(root.labels().map { it.text.toString() }).contains("本語文春夏")
                root.labels().filterIsInstance<Button>().single { it.text == context.getString(R.string.overlay_copy) }.performClick()
                assertThat(copied).isEqualTo("本語文春夏")
                assertThat(selection.isShowing).isFalse()
            }
        } finally {
            withContext(Dispatchers.Main) { selection.dismiss() }
        }
    }

    private fun View.labels(): List<TextView> = when (this) {
        is TextView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).labels() }
        else -> emptyList()
    }
}
