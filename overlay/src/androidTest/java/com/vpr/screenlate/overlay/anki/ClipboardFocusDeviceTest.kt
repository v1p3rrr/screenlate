package com.vpr.screenlate.overlay.anki

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClipboardFocusDeviceTest {
    @Test
    fun focusDispatchReturnsBeforeTheClipboardProbeIsRemoved() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val handler = Handler(Looper.getMainLooper())
        var dispatchingFocus = false
        var removedDuringFocus = false
        var removed = false
        val windows = Proxy.newProxyInstance(
            WindowManager::class.java.classLoader,
            arrayOf(WindowManager::class.java),
        ) { _, method, args ->
            when (method.name) {
                "addView" -> {
                    val probe = args!![0] as View
                    handler.post {
                        dispatchingFocus = true
                        try {
                            probe.dispatchWindowFocusChanged(true)
                        } finally {
                            dispatchingFocus = false
                        }
                    }
                }
                "removeView", "removeViewImmediate" -> {
                    removedDuringFocus = dispatchingFocus
                    removed = true
                }
            }
            null
        } as WindowManager

        val result = NoteImageSources.readClipboardImage(context, windows)
        (result as? ClipboardImageResult.Success)?.image?.close()

        assertTrue("The clipboard window must be removed", removed)
        assertFalse("The focus callback must unwind before window removal", removedDuringFocus)
    }
}
