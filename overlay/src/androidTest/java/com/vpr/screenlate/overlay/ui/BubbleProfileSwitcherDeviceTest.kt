package com.vpr.screenlate.overlay.ui

import android.graphics.Bitmap
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.geometry.Box
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Verifies [BubbleMenu] inline flashcard profile selector expands cleanly inside the scrollable menu,
 * invokes the selected option callback, and renders Light, Dark, and E-ink themes (ANK62).
 */
class BubbleProfileSwitcherDeviceTest {

    @SdkSuppress(minSdkVersion = 30)
    @Test
    fun profileSelectorExpandsSwitchesAndRendersAcrossThemes() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue("Requires the test package's overlay permission", Settings.canDrawOverlays(context))
        val real = context.getSystemService(WindowManager::class.java)
        val windows = mutableListOf<View>()
        val manager = Proxy.newProxyInstance(
            WindowManager::class.java.classLoader,
            arrayOf(WindowManager::class.java),
        ) { _, method, args ->
            when (method.name) {
                "addView", "updateViewLayout" -> {
                    val view = args!![0] as View
                    val layout = WindowManager.LayoutParams().apply {
                        copyFrom(args[1] as WindowManager.LayoutParams)
                        type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    }
                    if (method.name == "addView") {
                        real.addView(view, layout)
                        windows.add(view)
                    } else {
                        real.updateViewLayout(view, layout)
                    }
                    null
                }
                "removeView" -> {
                    val view = args!![0] as View
                    real.removeViewImmediate(view)
                    windows.remove(view)
                    null
                }
                else -> method.invoke(real, *(args ?: emptyArray()))
            }
        } as WindowManager

        val screen = real.currentWindowMetrics.bounds
        val bounds = Box(0f, 80f, screen.width().toFloat(), screen.height().toFloat() - 80f)
        val anchor = Box(screen.width() - 160f, 420f, screen.width() - 24f, 556f)
        val menu = BubbleMenu(context, manager)
        var pickedProfileId: String? = null

        fun buildSelector() = BubbleMenu.ProfileSelector(
            label = "Mining Senren",
            expandContentDescription = "Expand profiles",
            collapseContentDescription = "Collapse profiles",
            options = listOf(
                BubbleMenu.ProfileOption("anki-1", "Mining Senren", "JP Mining · Senren", selected = true) {
                    pickedProfileId = "anki-1"
                },
                BubbleMenu.ProfileOption("anki-2", "Kaishi 1.5k", "Kaishi · Basic", selected = false) {
                    pickedProfileId = "anki-2"
                },
                BubbleMenu.ProfileOption("naminori", "Naminori", "Naminori · Anime", selected = false, warning = true) {
                    pickedProfileId = "naminori"
                },
            ),
        )

        val items = listOf(
            BubbleMenu.Item("Scan screen") {},
            BubbleMenu.Item("Open last note") {},
            BubbleMenu.Item("Open Screenlate") {},
        )

        try {
            // Light theme + expand + click
            withContext(Dispatchers.Main) {
                menu.show(items, anchor, bounds, dark = false, eInk = false, profileSelector = buildSelector())
            }
            delay(250)
            val root = windows.last()
            val collapsedLoc = IntArray(2)
            withContext(Dispatchers.Main) {
                root.getLocationOnScreen(collapsedLoc)
                val header = findText(root, "Mining Senren")
                assertThat(header).isNotNull()
                clickableAncestor(header!!)?.performClick()
            }
            delay(250)
            val expandedLoc = IntArray(2)
            withContext(Dispatchers.Main) { root.getLocationOnScreen(expandedLoc) }
            val collapsedAbove = collapsedLoc[1] < anchor.top
            val expandedAbove = expandedLoc[1] < anchor.top
            assertThat(expandedAbove).isEqualTo(collapsedAbove)
            saveScreenshot(context, "bubble_menu_light.png")

            withContext(Dispatchers.Main) {
                val naminoriRow = findText(root, "Naminori")
                assertThat(naminoriRow).isNotNull()
                clickableAncestor(naminoriRow!!)?.performClick()
            }
            assertThat(pickedProfileId).isEqualTo("naminori")

            // Dark theme expanded
            withContext(Dispatchers.Main) {
                menu.show(items, anchor, bounds, dark = true, eInk = false, profileSelector = buildSelector())
            }
            delay(250)
            val darkRoot = windows.last()
            withContext(Dispatchers.Main) {
                findText(darkRoot, "Mining Senren")?.let { clickableAncestor(it)?.performClick() }
            }
            delay(250)
            saveScreenshot(context, "bubble_menu_dark.png")

            // E-ink theme expanded
            withContext(Dispatchers.Main) {
                menu.show(items, anchor, bounds, dark = false, eInk = true, profileSelector = buildSelector())
            }
            delay(250)
            val eInkRoot = windows.last()
            withContext(Dispatchers.Main) {
                findText(eInkRoot, "Mining Senren")?.let { clickableAncestor(it)?.performClick() }
            }
            delay(250)
            saveScreenshot(context, "bubble_menu_eink.png")
        } finally {
            withContext(Dispatchers.Main) { menu.dismiss() }
        }
    }

    private fun findText(view: View, text: String): TextView? {
        if (view is TextView && view.text?.toString() == text) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findText(view.getChildAt(i), text)?.let { return it }
            }
        }
        return null
    }

    private fun clickableAncestor(view: View): View? {
        var current: View? = view
        while (current != null) {
            if (current.isClickable) return current
            current = current.parent as? View
        }
        return null
    }

    private fun saveScreenshot(context: android.content.Context, name: String) {
        val dir = File(context.filesDir, "shots").apply { mkdirs() }
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        FileOutputStream(File(dir, name)).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bitmap.recycle()
    }
}
