package com.vpr.screenlate.overlay.anki

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.overlay.popup.PopupController
import com.vpr.screenlate.overlay.web.LookupPage
import com.vpr.screenlate.overlay.web.PageState
import com.vpr.screenlate.overlay.web.PageTheme
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith

/** Actual overlay and injected touch input; all displayed audio and labels are synthetic. */
@RunWith(AndroidJUnit4::class)
class AudioEditorTouchTest {
    @Test
    fun verticalScrollHorizontalPanAndDisclosedToolsRemainUsable() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val callbacks = object : LookupPage.Callbacks {
            override fun onClose() = Unit
            override fun onLookup(query: String, primaryReading: String?) = Unit
            override fun onOpenUrl(url: String) = Unit
            override fun onKanji(character: String) = Unit
            override fun onCopy(text: String, html: String?) = Unit
            override fun media(dictionary: String, path: String): ByteArray? = null
        }
        val popup = withContext(Dispatchers.Main) {
            val real = context.getSystemService(WindowManager::class.java)
            // Isolated package has no accessibility service token; preserve the real window and touch path.
            val windows = Proxy.newProxyInstance(WindowManager::class.java.classLoader, arrayOf(WindowManager::class.java)) { _, method, args ->
                if (method.name == "addView") (args[1] as WindowManager.LayoutParams).type =
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    } else {
                        @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
                    }
                method.invoke(real, *(args ?: emptyArray()))
            } as WindowManager
            PopupController(context, windows, callbacks)
        }
        val commands = java.util.concurrent.CopyOnWriteArrayList<String>()
        val speedRestarts = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        var fitCount = 0
        suspend fun js(script: String): String = withContext(Dispatchers.Main) {
            withTimeout(5000) {
                var value = popup.page.evaluate(script)
                while (value == null) { delay(10); value = popup.page.evaluate(script) }
                value
            }
        }
        suspend fun until(script: String) {
            try {
                withTimeout(5000) { while (js(script) != "true") delay(20) }
            } catch (error: TimeoutCancellationException) {
                throw AssertionError("Editor condition did not settle: $script", error)
            }
        }
        suspend fun point(id: String, xFraction: Float = 0.5f): Pair<Float, Float> {
            val values = JSONArray(JSONArray("[" + js("JSON.stringify((()=>{const el=document.getElementById('$id'),r=el.getBoundingClientRect(),body=el.closest('.sl-editor-content'),b=body?body.getBoundingClientRect():r;return [r.x+r.width*$xFraction,(Math.max(r.top,b.top)+Math.min(r.bottom,b.bottom))/2,innerWidth]})())") + "]").getString(0))
            return withContext(Dispatchers.Main) {
                val location = IntArray(2)
                popup.page.container.getLocationOnScreen(location)
                val scale = popup.page.container.width.toFloat() / values.getDouble(2).toFloat()
                location[0] + values.getDouble(0).toFloat() * scale to location[1] + values.getDouble(1).toFloat() * scale
            }
        }
        fun input(action: Int, x: Float, y: Float, down: Long) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { check(instrument.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        suspend fun swipe(start: Pair<Float, Float>, dx: Float, dy: Float) {
            val down = SystemClock.uptimeMillis()
            input(MotionEvent.ACTION_DOWN, start.first, start.second, down)
            for (i in 1..10) { delay(20); input(MotionEvent.ACTION_MOVE, start.first + dx*i/10, start.second + dy*i/10, down) }
            delay(120)
            input(MotionEvent.ACTION_UP, start.first + dx, start.second + dy, down)
            delay(200)
        }
        suspend fun tap(id: String) {
            val p = point(id); val down = SystemClock.uptimeMillis()
            input(MotionEvent.ACTION_DOWN, p.first, p.second, down)
            input(MotionEvent.ACTION_UP, p.first, p.second, down)
            delay(100)
        }
        suspend fun pointByQuery(selector: String): Pair<Float, Float> {
            val escaped = JSONObject.quote(selector)
            val values = JSONArray(JSONArray("[" + js("JSON.stringify((()=>{const el=document.querySelector($escaped);if(el&&el.scrollIntoView)el.scrollIntoView({block:'nearest'});const r=el.getBoundingClientRect();return [r.x+r.width*0.5,r.top+r.height*0.5,innerWidth]})())") + "]").getString(0))
            return withContext(Dispatchers.Main) {
                val location = IntArray(2)
                popup.page.container.getLocationOnScreen(location)
                val scale = popup.page.container.width.toFloat() / values.getDouble(2).toFloat()
                location[0] + values.getDouble(0).toFloat() * scale to location[1] + values.getDouble(1).toFloat() * scale
            }
        }
        fun snapshot(name: String) {
            val bitmap = checkNotNull(instrument.uiAutomation.takeScreenshot())
            try { File(context.cacheDir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            finally { bitmap.recycle() }
        }
        try {
            var lastSilenceRequest = 0
            withContext(Dispatchers.Main) {
                val metrics = context.resources.displayMetrics
                val compactScreenHeight = minOf(metrics.heightPixels.toFloat(), 620 * metrics.density)
                popup.show(PageState.build(context, PageTheme.DARK, "", 0, emptyList(), "-", language = Language.JAPANESE),
                    Box(50f,50f,100f,100f), null, Box(0f,0f,metrics.widthPixels.toFloat(),compactScreenHeight), metrics.widthPixels.toFloat())
                popup.enterAudioEditor()
                popup.page.audioEditorActions = object : LookupPage.AudioEditorActions {
                    override fun onAudioEditorCommand(payload: String) {
                        val obj = JSONObject(payload)
                        val action = obj.getString("action")
                        if (action == "speed") speedRestarts += obj.getBoolean("restartPreview")
                        commands += action
                        if (action == "silence") lastSilenceRequest = obj.optInt("request", 0)
                        if (action == "fit") {
                            fitCount++
                            val d = context.resources.displayMetrics.density
                            popup.fitAudioEditor(obj.optLong("generation", 0L), obj.getDouble("width").toFloat() * d, obj.getDouble("height").toFloat() * d)
                        }
                    }
                }
                popup.page.openAudioEditor("""{"operation":"touch","totalFrames":2880000,"selection":[960000,1200000],"overviewSummary":[0.2,0.7,0.3,0.8],"labels":{"audio_editor_cut":"Вырезать","audio_editor_find_silence":"Найти тишину"}}""")
            }
            until("typeof AudioEditor!=='undefined' && AudioEditor.state.isOpen")
            assertThat(js("document.getElementById('sl-tools').tagName")).isEqualTo("\"DIV\"")
            assertThat(js("getComputedStyle(document.getElementById('sl-suggestions')).display==='none'")).isEqualTo("true")
            withTimeout(5000) { while (!withContext(Dispatchers.Main) { popup.page.container.alpha > 0f }) delay(20) }
            delay(600)
            val initialGeometry = js("JSON.stringify((()=>{const wave=document.querySelector('.sl-wave-wrap').getBoundingClientRect(),body=document.querySelector('.sl-editor-content').getBoundingClientRect();return {wave:{top:wave.top,bottom:wave.bottom,height:wave.height},body:{top:body.top,bottom:body.bottom,height:body.height},viewport:[innerWidth,innerHeight],scroll:document.querySelector('.sl-editor-content').scrollTop}})())")
            com.google.common.truth.Truth.assertWithMessage("Initial editor geometry: %s", initialGeometry)
                .that(js("(()=>{const wave=document.querySelector('.sl-wave-wrap').getBoundingClientRect(),body=document.querySelector('.sl-editor-content').getBoundingClientRect();return wave.top>=body.top && wave.bottom<=body.bottom})()" ))
                .isEqualTo("true")
            val view = js("AudioEditor.state.view")
            val cursor = js("AudioEditor.state.cursor")
            assertThat(js("(()=>{const body=document.querySelector('.sl-editor-content');return body.scrollHeight>body.clientHeight})()")).isEqualTo("true")
            swipe(point("sl-wave"), 8f, -100f)
            until("document.querySelector('.sl-editor-content').scrollTop>0")
            assertThat(js("AudioEditor.state.view")).isEqualTo(view)
            assertThat(js("AudioEditor.state.cursor")).isEqualTo(cursor)
            js("document.querySelector('.sl-wave-wrap').scrollIntoView({block:'end'}); true")
            delay(100)
            val beforeBarScroll = js("document.querySelector('.sl-editor-content').scrollTop").toDouble()
            swipe(point("sl-playhead", 0.95f), 0f, -100f)
            assertThat(js("document.querySelector('.sl-editor-content').scrollTop").toDouble()).isGreaterThan(beforeBarScroll)
            assertThat(js("AudioEditor.state.cursor")).isEqualTo(cursor)
            js("document.querySelector('.sl-editor-content').scrollTop=0; true")
            delay(100)
            swipe(point("sl-wave"), -80f, 2f)
            assertThat(js("AudioEditor.state.view")).isNotEqualTo(view)
            js("document.querySelector('.sl-wave-wrap').scrollIntoView({block:'end'}); AudioEditor.updateCursor(Math.round(AudioEditor.state.view+AudioEditor.state.width/2)); true")
            delay(100)
            val dotCursor = js("AudioEditor.state.cursor")
            val dotView = js("AudioEditor.state.view")
            swipe(point("sl-playhead"), 50f, 0f)
            assertThat(js("AudioEditor.state.cursor")).isNotEqualTo(dotCursor)
            assertThat(js("AudioEditor.state.view")).isEqualTo(dotView)
            tap("sl-action-play")
            assertThat(commands).contains("play")
            // Long-pressing disabled undo shows its tooltip without opening any dialog or modifying edits
            js("document.getElementById('sl-action-undo').scrollIntoView({block:'nearest'}); true")
            delay(100)
            val undoPoint = point("sl-action-undo")
            val holdDown = SystemClock.uptimeMillis()
            input(MotionEvent.ACTION_DOWN, undoPoint.first, undoPoint.second, holdDown)
            delay(520)
            input(MotionEvent.ACTION_UP, undoPoint.first, undoPoint.second, holdDown)
            until("!document.getElementById('sl-tooltip').hidden")
            assertThat(js("document.getElementById('sl-dialog-layer').hidden")).isEqualTo("true")
            js("document.getElementById('sl-action-cut').scrollIntoView({block:'nearest'}); true")
            val widthBeforeCut = js("AudioEditor.state.width").toLong()
            tap("sl-action-cut")
            until("AudioEditor.state.suggestions.length===1 && !document.getElementById('sl-suggestions').hidden")
            assertThat(js("AudioEditor.state.cuts.length").toInt()).isEqualTo(0)
            assertThat(js("AudioEditor.state.width").toLong()).isEqualTo(widthBeforeCut)
            js("document.querySelector('.sl-editor-content').scrollTop=0; true")
            delay(150)
            assertThat(js("!document.getElementById('sl-scrollbar').hidden")).isEqualTo("true")
            assertThat(js("!document.getElementById('sl-scroll-hint').hidden")).isEqualTo("true")
            assertThat(js("document.getElementById('sl-scroll-hint-top').hidden")).isEqualTo("true")
            assertThat(js("""
                (() => {
                    const hint = document.getElementById('sl-scroll-hint');
                    const arrow = getComputedStyle(hint, '::after');
                    return parseFloat(arrow.width) > 0 && parseFloat(arrow.borderBottomWidth) > 0 &&
                        arrow.transform !== 'none' && getComputedStyle(hint).pointerEvents === 'none';
                })()
            """.trimIndent())).isEqualTo("true")
            snapshot("touch-compact-scroll.png")
            js("(() => { const body = document.getElementById('sl-editor-content'); body.scrollTop = (body.scrollHeight - body.clientHeight) / 2; })()")
            until("!document.getElementById('sl-scroll-hint-top').hidden && !document.getElementById('sl-scroll-hint').hidden")
            assertThat(js("""
                (() => {
                    const topHint = document.getElementById('sl-scroll-hint-top');
                    const bottomHint = document.getElementById('sl-scroll-hint');
                    const style = getComputedStyle(topHint);
                    return topHint.offsetHeight < bottomHint.offsetHeight && style.backgroundImage !== 'none' &&
                        style.pointerEvents === 'none' && getComputedStyle(topHint, '::after').content === 'none';
                })()
            """.trimIndent())).isEqualTo("true")
            snapshot("touch-compact-scroll-both-edges.png")
            js("(() => { const body = document.getElementById('sl-editor-content'); body.scrollTop = body.scrollHeight; })()")
            until("document.getElementById('sl-scroll-hint').hidden && !document.getElementById('sl-scroll-hint-top').hidden")
            js("document.getElementById('sl-editor-content').scrollTop = 0; true")
            until("!document.getElementById('sl-scroll-hint').hidden && document.getElementById('sl-scroll-hint-top').hidden")
            js("document.getElementById('sl-action-accept-silence').scrollIntoView({block:'nearest'}); true")
            tap("sl-action-accept-silence")
            until("AudioEditor.state.cuts.length===1")
            assertThat(js("AudioEditor.state.width").toLong()).isEqualTo(widthBeforeCut)
            js("document.getElementById('sl-action-undo').scrollIntoView({block:'nearest'}); true")
            tap("sl-action-undo")
            until("AudioEditor.state.cuts.length===0")

            js("document.getElementById('sl-action-silence').scrollIntoView({block:'nearest'}); true")
            tap("sl-action-silence")
            withTimeout(2000) { while (lastSilenceRequest == 0) delay(20) }
            withContext(Dispatchers.Main) {
                popup.page.audioEditorMessage(
                    """{"operation":"touch","request":$lastSilenceRequest,"proposals":[[1020000,1080000]]}""",
                )
            }
            until(
                """(() => {
                    const actions = document.getElementById('sl-suggestions');
                    const panel = actions.getBoundingClientRect();
                    const viewport = document.getElementById('sl-editor-content').getBoundingClientRect();
                    return !actions.hidden && panel.top >= viewport.top - 1 &&
                        panel.bottom <= viewport.bottom + 1;
                })()""",
            )
            snapshot("touch-silence-result.png")
            tap("sl-action-reject-silence")
            until("document.getElementById('sl-suggestions').hidden")

            val beforeRefresh = js("AudioEditor.state.view").toDouble()
            val editBeforeRefresh = js("JSON.stringify([AudioEditor.state.a, AudioEditor.state.b, AudioEditor.state.cursor])")
            // Push incoming new audio so the top-status Refresh chip becomes visible, then tap it.
            withContext(Dispatchers.Main) {
                popup.page.audioEditorMessage("""{"operation":"touch","status":{"newFrames":192000,"recording":true,"remainingMillis":60000}}""")
            }
            until("!document.getElementById('sl-refresh-row').hidden")
            js("document.querySelector('.sl-editor-content').scrollTop=0; true")
            delay(100)
            // When Refresh pushes Retained onto a second line, hide the trailing dot and align with the status label.
            assertThat(
                js(
                    """(() => {
                        const label = document.getElementById('sl-record-label').getBoundingClientRect();
                        const total = document.getElementById('sl-total-wrap').getBoundingClientRect();
                        const sep = document.querySelector('.sl-status-sep');
                        if (total.top <= label.top + 2) return true;
                        return getComputedStyle(sep).display === 'none' && Math.abs(total.left - label.left) <= 2;
                    })()""",
                ),
            ).isEqualTo("true")
            tap("sl-action-refresh")
            assertThat(commands).contains("refresh")
            withContext(Dispatchers.Main) {
                popup.page.audioEditorMessage(
                    """{"operation":"touch","refresh":{"addedFrames":192000},"timeline":{"sourceRevision":1,"sourceEnd":3072000}}""",
                )
            }
            until("document.getElementById('sl-right-time').textContent === '+1:04'")
            assertThat(js("AudioEditor.state.view").toDouble()).isWithin(1.0).of(beforeRefresh)
            assertThat(js("JSON.stringify([AudioEditor.state.a, AudioEditor.state.b, AudioEditor.state.cursor])")).isEqualTo(editBeforeRefresh)

            js("document.querySelector('.sl-editor-content').scrollTop=0; true")
            delay(200)
            val landscapeDensity = context.resources.displayMetrics.density
            val compactInnerHeight = js("innerHeight").toInt()
            snapshot("touch-compact.png")
            assertThat(js("!!document.getElementById('sl-action-zoom-in').closest('.sl-range-bar') && !document.getElementById('sl-action-zoom-in').closest('#sl-tools') && !!document.getElementById('sl-action-speed').closest('.sl-controls-row')")).isEqualTo("true")
            assertThat(js("document.getElementById('sl-wave').getAttribute('preserveAspectRatio')")).isEqualTo("\"none\"")
            withContext(Dispatchers.Main) { popup.setAudioEditorExpanded(true) }
            until("innerHeight > $compactInnerHeight")
            assertThat(js("getComputedStyle(document.querySelector('.sl-compact-icon')).display !== 'none'")).isEqualTo("true")
            delay(300)
            val expandedInnerHeight = js("innerHeight").toInt()
            val screenHeightDp = context.resources.displayMetrics.heightPixels / landscapeDensity
            assertThat(expandedInnerHeight.toFloat()).isLessThan(screenHeightDp * 0.85f)
            val portraitWidth = js("innerWidth").toInt()
            snapshot("touch-expanded.png")
            // Expand -> compact roundtrip settles without oscillating and keeps Russian edit tools on one row
            withContext(Dispatchers.Main) { popup.setAudioEditorExpanded(false) }
            until("Math.abs(innerHeight - $compactInnerHeight) <= 1")
            assertThat(js("getComputedStyle(document.querySelector('.sl-expand-icon')).display !== 'none'")).isEqualTo("true")
            // Let the post-collapse ResizeObserver/rAF fit settle before checking for oscillation.
            js("window.__rafDone=false; requestAnimationFrame(()=>requestAnimationFrame(()=>{window.__rafDone=true})); true")
            until("window.__rafDone===true")
            delay(150)
            val settledFits = fitCount
            delay(500)
            assertThat(fitCount).isEqualTo(settledFits)
            val screenWidthDp = context.resources.displayMetrics.widthPixels / landscapeDensity
            if (screenWidthDp >= 360f) {
                assertThat(js("Math.abs(document.getElementById('sl-action-cut').getBoundingClientRect().top - document.getElementById('sl-action-undo').getBoundingClientRect().top) < 4")).isEqualTo("true")
                // Fine-tune and Undo must keep a visible gap (margin-left: auto must not collapse to 0px flush).
                assertThat(
                    js("document.getElementById('sl-action-undo').getBoundingClientRect().left - document.getElementById('sl-action-fine-tune').getBoundingClientRect().right").toDouble(),
                ).isAtLeast(3.5)
            }
            // Changing the speed restarts an active Result preview and leaves a paused preview stopped.
            if (js("AudioEditor.state.playing") != "true") {
                tap("sl-action-play")
                until("AudioEditor.state.playing")
            }
            js("document.getElementById('sl-action-speed').scrollIntoView({block:'nearest'}); true")
            delay(100)
            tap("sl-action-speed")
            until("!document.getElementById('sl-speed-menu').hidden")
            js("window.__rafDone=false; requestAnimationFrame(()=>requestAnimationFrame(()=>{window.__rafDone=true})); true")
            until("window.__rafDone===true")
            delay(100)
            assertThat(js("(()=>{const m=document.getElementById('sl-speed-menu').getBoundingClientRect();return m.width>=80 && m.height>=80 && m.top>=0 && m.bottom<=innerHeight && m.left>=0 && m.right<=innerWidth})()")).isEqualTo("true")
            snapshot("touch-speed-menu.png")
            val opt15 = pointByQuery("#sl-speed-menu [data-speed=\"1.5\"]")
            val optDown = SystemClock.uptimeMillis()
            val commandsBefore15 = commands.size
            input(MotionEvent.ACTION_DOWN, opt15.first, opt15.second, optDown)
            input(MotionEvent.ACTION_UP, opt15.first, opt15.second, optDown)
            until("document.getElementById('sl-speed-menu').hidden && document.getElementById('sl-speed-label').textContent === '1.5×'")
            withTimeout(2000) {
                while (commands.drop(commandsBefore15).none { it !in setOf("fit", "waveform") }) delay(20)
            }
            assertThat(js("document.getElementById('sl-length-label').textContent")).isEqualTo("\"0:03.3\"")
            assertThat(commands.drop(commandsBefore15).last { it !in setOf("fit", "waveform") }).isEqualTo("speed")
            assertThat(speedRestarts).containsExactly(true)
            tap("sl-action-play")
            until("!AudioEditor.state.playing")
            assertThat(commands.last { it !in setOf("fit", "waveform") }).isEqualTo("pause")
            tap("sl-action-speed")
            until("!document.getElementById('sl-speed-menu').hidden")
            val opt1 = pointByQuery("#sl-speed-menu [data-speed=\"1\"]")
            val opt1Down = SystemClock.uptimeMillis()
            val commandsBefore1 = commands.size
            input(MotionEvent.ACTION_DOWN, opt1.first, opt1.second, opt1Down)
            input(MotionEvent.ACTION_UP, opt1.first, opt1.second, opt1Down)
            until("document.getElementById('sl-speed-menu').hidden && document.getElementById('sl-speed-label').textContent === '1×'")
            withTimeout(2000) {
                while (commands.drop(commandsBefore1).none { it !in setOf("fit", "waveform") }) delay(20)
            }
            assertThat(js("document.getElementById('sl-length-label').textContent")).isEqualTo("\"0:05.0\"")
            assertThat(commands.drop(commandsBefore1).last { it !in setOf("fit", "waveform") }).isEqualTo("speed")
            assertThat(speedRestarts).containsExactly(true, false).inOrder()
            // Even on a 360dp portrait phone, all 4 base Russian edit tools stay in one row without wrapping Undo; landscape keeps all 5 in one row
            withContext(Dispatchers.Main) {
                popup.relayout(Box(0f, 0f, 360f * landscapeDensity, 740f * landscapeDensity), 420f * landscapeDensity)
            }
            until("innerWidth <= 315")
            delay(200)
            assertThat(js("Math.abs(document.getElementById('sl-action-cut').getBoundingClientRect().top - document.getElementById('sl-action-undo').getBoundingClientRect().top) < 4")).isEqualTo("true")
            // Fine-tune and Undo must keep a visible gap (margin-left: auto must not collapse to 0px flush).
            assertThat(
                js("document.getElementById('sl-action-undo').getBoundingClientRect().left - document.getElementById('sl-action-fine-tune').getBoundingClientRect().right").toDouble(),
            ).isAtLeast(3.5)
            withContext(Dispatchers.Main) {
                popup.relayout(Box(0f, 0f, 800f * landscapeDensity, 360f * landscapeDensity), 420f * landscapeDensity)
            }
            until("innerWidth > $portraitWidth && innerWidth <= 570")
            js("document.querySelector('.sl-editor-content').scrollTop=0; true")
            delay(200)
            val landscapeGeometry = js("JSON.stringify((()=>{const wave=document.querySelector('.sl-wave-wrap').getBoundingClientRect(),range=document.querySelector('.sl-range-summary').getBoundingClientRect(),body=document.querySelector('.sl-editor-content').getBoundingClientRect();return {wave:{top:wave.top,bottom:wave.bottom,height:wave.height},range:{top:range.top,bottom:range.bottom},body:{top:body.top,bottom:body.bottom,height:body.height},viewport:[innerWidth,innerHeight],scroll:document.querySelector('.sl-editor-content').scrollTop}})())")
            com.google.common.truth.Truth.assertWithMessage("Landscape compact geometry: %s", landscapeGeometry)
                .that(js("(()=>{const wave=document.querySelector('.sl-wave-wrap').getBoundingClientRect(),range=document.querySelector('.sl-range-summary').getBoundingClientRect(),body=document.querySelector('.sl-editor-content').getBoundingClientRect();return wave.top>=body.top && wave.bottom<=body.bottom && range.bottom<=body.bottom})()"))
                .isEqualTo("true")
            val widthBeforeZoom = js("AudioEditor.state.width").toDouble()
            tap("sl-action-zoom-in")
            until("AudioEditor.state.width<$widthBeforeZoom")
            assertThat(js("Math.abs(document.getElementById('sl-action-play').getBoundingClientRect().top - document.getElementById('sl-action-speed').getBoundingClientRect().top) < 4")).isEqualTo("true")
            snapshot("touch-landscape-compact.png")
        } finally { withContext(Dispatchers.Main) { popup.release() } }
    }

    @Test
    fun twoFingerPinchCancelsBoundaryDragAndOverTwoSecondCutCollapsesToInteractiveSeam() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val callbacks = object : LookupPage.Callbacks {
            override fun onClose() = Unit
            override fun onLookup(query: String, primaryReading: String?) = Unit
            override fun onOpenUrl(url: String) = Unit
            override fun onKanji(character: String) = Unit
            override fun onCopy(text: String, html: String?) = Unit
            override fun media(dictionary: String, path: String): ByteArray? = null
        }
        val popup = withContext(Dispatchers.Main) {
            val real = context.getSystemService(WindowManager::class.java)
            val windows = Proxy.newProxyInstance(WindowManager::class.java.classLoader, arrayOf(WindowManager::class.java)) { _, method, args ->
                if (method.name == "addView") (args[1] as WindowManager.LayoutParams).type =
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    } else {
                        @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
                    }
                method.invoke(real, *(args ?: emptyArray()))
            } as WindowManager
            PopupController(context, windows, callbacks)
        }
        var lastSilenceRequest = 0
        suspend fun js(script: String): String = withContext(Dispatchers.Main) {
            withTimeout(5000) {
                var value = popup.page.evaluate(script)
                while (value == null) { delay(10); value = popup.page.evaluate(script) }
                value
            }
        }
        suspend fun until(script: String) {
            try {
                withTimeout(5000) { while (js(script) != "true") delay(20) }
            } catch (error: TimeoutCancellationException) {
                throw AssertionError("Editor condition did not settle: $script", error)
            }
        }
        suspend fun point(selector: String): Pair<Float, Float> {
            val escaped = JSONObject.quote(selector)
            val values = JSONArray(JSONArray("[" + js("JSON.stringify((()=>{const el=document.querySelector($escaped),r=el.getBoundingClientRect();return [r.x+r.width*0.5,r.top+r.height*0.5,innerWidth]})())") + "]").getString(0))
            return withContext(Dispatchers.Main) {
                val location = IntArray(2)
                popup.page.container.getLocationOnScreen(location)
                val scale = popup.page.container.width.toFloat() / values.getDouble(2).toFloat()
                location[0] + values.getDouble(0).toFloat() * scale to location[1] + values.getDouble(1).toFloat() * scale
            }
        }
        fun injectMulti(down: Long, action: Int, p0: Pair<Float, Float>, p1: Pair<Float, Float>? = null) {
            val props = if (p1 == null) {
                arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
            } else {
                arrayOf(
                    MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER },
                    MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER },
                )
            }
            val coords = if (p1 == null) {
                arrayOf(MotionEvent.PointerCoords().apply { x = p0.first; y = p0.second; pressure = 1f; size = 1f })
            } else {
                arrayOf(
                    MotionEvent.PointerCoords().apply { x = p0.first; y = p0.second; pressure = 1f; size = 1f },
                    MotionEvent.PointerCoords().apply { x = p1.first; y = p1.second; pressure = 1f; size = 1f },
                )
            }
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, props.size, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { check(instrument.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        suspend fun tap(selector: String) {
            val p = point(selector)
            val down = SystemClock.uptimeMillis()
            injectMulti(down, MotionEvent.ACTION_DOWN, p)
            delay(40)
            injectMulti(down, MotionEvent.ACTION_UP, p)
            delay(100)
        }
        try {
            withContext(Dispatchers.Main) {
                val metrics = context.resources.displayMetrics
                val compactScreenHeight = minOf(metrics.heightPixels.toFloat(), 620 * metrics.density)
                popup.show(PageState.build(context, PageTheme.DARK, "", 0, emptyList(), "-", language = Language.JAPANESE),
                    Box(50f,50f,100f,100f), null, Box(0f,0f,metrics.widthPixels.toFloat(),compactScreenHeight), metrics.widthPixels.toFloat())
                popup.enterAudioEditor()
                popup.page.audioEditorActions = object : LookupPage.AudioEditorActions {
                    override fun onAudioEditorCommand(payload: String) {
                        val obj = JSONObject(payload)
                        val action = obj.getString("action")
                        if (action == "silence") lastSilenceRequest = obj.optInt("request", 0)
                        if (action == "fit") {
                            val d = context.resources.displayMetrics.density
                            popup.fitAudioEditor(obj.optLong("generation", 0L), obj.getDouble("width").toFloat() * d, obj.getDouble("height").toFloat() * d)
                        }
                    }
                }
                popup.page.openAudioEditor("""{"operation":"touch-pinch","sampleRate":48000,"totalFrames":2880000,"selection":[960000,1296000],"overviewSummary":[0.2,0.7,0.3,0.8],"labels":{"audio_editor_cut":"Cut","audio_editor_find_silence":"Find silence","audio_editor_apply":"Apply"}}""")
            }
            until("typeof AudioEditor!=='undefined' && AudioEditor.state.isOpen")
            withTimeout(5000) { while (!withContext(Dispatchers.Main) { popup.page.container.alpha > 0f }) delay(20) }
            delay(500)

            // 1) Grab #sl-start and drag right, then land 2nd finger on waveWrap -> boundary rolls back and pinch zooms in.
            val initialA = js("AudioEditor.state.a").toLong()
            val widthBefore = js("AudioEditor.state.width").toLong()
            val startPos = point("#sl-start")
            val waveRight = point("#sl-wave").let { (wx, wy) -> wx + 90f to wy }
            val down = SystemClock.uptimeMillis()
            injectMulti(down, MotionEvent.ACTION_DOWN, startPos)
            for (i in 1..4) {
                delay(20)
                injectMulti(down, MotionEvent.ACTION_MOVE, startPos.first + i * 8f to startPos.second)
            }
            until("AudioEditor.state.a > $initialA")
            val finger0 = startPos.first + 32f to startPos.second
            injectMulti(down, MotionEvent.ACTION_POINTER_DOWN + (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), finger0, waveRight)
            for (i in 1..6) {
                delay(20)
                injectMulti(
                    down,
                    MotionEvent.ACTION_MOVE,
                    finger0.first - i * 4f to finger0.second,
                    waveRight.first + i * 6f to waveRight.second,
                )
            }
            delay(60)
            injectMulti(down, MotionEvent.ACTION_POINTER_UP + (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                finger0.first - 24f to finger0.second, waveRight.first + 36f to waveRight.second)
            injectMulti(down, MotionEvent.ACTION_UP, finger0.first - 24f to finger0.second)
            until("AudioEditor.state.width < $widthBefore")
            assertThat(js("AudioEditor.state.a").toLong()).isEqualTo(initialA)
            assertThat(js("document.getElementById('sl-action-undo').getAttribute('aria-disabled')")).isEqualTo("\"true\"")

            // 2) > 2 s exclusion collapses into a seam without zooming out; tapping seam opens it cleanly.
            js("document.getElementById('sl-action-zoom-out').click(); document.getElementById('sl-action-zoom-out').click(); true")
            delay(100)
            val widthBeforeSeam = js("AudioEditor.state.width").toDouble()
            js("document.getElementById('sl-action-silence').scrollIntoView({block:'nearest'}); true")
            delay(80)
            tap("#sl-action-silence")
            withTimeout(2000) { while (lastSilenceRequest == 0) delay(20) }
            js("AudioEditor.setSilenceProposals($lastSilenceRequest, [[$initialA, 1188000]]); true")
            until("AudioEditor.state.suggestions.length === 1")
            js("document.getElementById('sl-action-accept-silence').scrollIntoView({block:'nearest'}); true")
            delay(80)
            tap("#sl-action-accept-silence")
            until("AudioEditor.state.cuts.length === 1 && document.querySelectorAll('#sl-cut-seams .sl-cut-seam').length === 1")
            assertThat(js("AudioEditor.state.width").toDouble()).isEqualTo(widthBeforeSeam)

            js("document.querySelector('.sl-editor-content').scrollTop = 0; true")
            delay(100)
            js("window.__rafDone=false; requestAnimationFrame(()=>requestAnimationFrame(()=>{window.__rafDone=true})); true")
            until("window.__rafDone===true")
            delay(100)
            val bitmap = checkNotNull(instrument.uiAutomation.takeScreenshot())
            try { File(context.cacheDir, "touch-collapsed-seam.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            finally { bitmap.recycle() }

            js("document.querySelector('#sl-cut-seams .sl-cut-seam').scrollIntoView({block:'nearest'}); true")
            delay(80)
            tap("#sl-cut-seams .sl-cut-seam")
            until("AudioEditor.state.activeCut === 0 && document.querySelectorAll('#sl-cut-seams .sl-cut-seam').length === 0 && !document.getElementById('sl-suggestions').hidden")
            js("document.getElementById('sl-action-accept-silence').scrollIntoView({block:'nearest'}); true")
            delay(80)
            tap("#sl-action-accept-silence")
            until("AudioEditor.state.activeCut === -1 && document.querySelectorAll('#sl-cut-seams .sl-cut-seam').length === 1")
        } finally { withContext(Dispatchers.Main) { popup.release() } }
    }

    @Test
    fun fineControlsAutofocusAndTargetMenuRemainUsable() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val callbacks = object : LookupPage.Callbacks {
            override fun onClose() = Unit
            override fun onLookup(query: String, primaryReading: String?) = Unit
            override fun onOpenUrl(url: String) = Unit
            override fun onKanji(character: String) = Unit
            override fun onCopy(text: String, html: String?) = Unit
            override fun media(dictionary: String, path: String): ByteArray? = null
        }
        val popup = withContext(Dispatchers.Main) {
            val real = context.getSystemService(WindowManager::class.java)
            val windows = Proxy.newProxyInstance(WindowManager::class.java.classLoader, arrayOf(WindowManager::class.java)) { _, method, args ->
                if (method.name == "addView") (args[1] as WindowManager.LayoutParams).type =
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    } else {
                        @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
                    }
                method.invoke(real, *(args ?: emptyArray()))
            } as WindowManager
            PopupController(context, windows, callbacks)
        }
        val commands = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        suspend fun js(script: String): String = withContext(Dispatchers.Main) {
            withTimeout(5000) {
                var value = popup.page.evaluate(script)
                while (value == null) { delay(10); value = popup.page.evaluate(script) }
                value
            }
        }
        suspend fun until(script: String) {
            try {
                withTimeout(5000) { while (js(script) != "true") delay(20) }
            } catch (error: TimeoutCancellationException) {
                throw AssertionError("Editor condition did not settle: $script", error)
            }
        }
        suspend fun tapSelector(selector: String) {
            val escaped = JSONObject.quote(selector)
            val values = JSONArray(JSONArray("[" + js("JSON.stringify((()=>{const el=document.querySelector($escaped);if(el&&el.scrollIntoView)el.scrollIntoView({block:'nearest'});const r=el.getBoundingClientRect();return [r.x+r.width*0.5,r.top+r.height*0.5,innerWidth]})())") + "]").getString(0))
            val pos = withContext(Dispatchers.Main) {
                val location = IntArray(2)
                popup.page.container.getLocationOnScreen(location)
                val scale = popup.page.container.width.toFloat() / values.getDouble(2).toFloat()
                location[0] + values.getDouble(0).toFloat() * scale to location[1] + values.getDouble(1).toFloat() * scale
            }
            val down = SystemClock.uptimeMillis()
            val downEv = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, pos.first, pos.second, 0)
            val upEv = MotionEvent.obtain(down, down + 40, MotionEvent.ACTION_UP, pos.first, pos.second, 0)
            downEv.source = InputDevice.SOURCE_TOUCHSCREEN
            upEv.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                check(instrument.uiAutomation.injectInputEvent(downEv, true))
                delay(40)
                check(instrument.uiAutomation.injectInputEvent(upEv, true))
            } finally {
                downEv.recycle()
                upEv.recycle()
            }
            delay(120)
        }
        suspend fun snapshot(name: String) {
            js("window.__rafDone=false; requestAnimationFrame(()=>requestAnimationFrame(()=>{window.__rafDone=true})); true")
            until("window.__rafDone===true")
            delay(250)
            val bitmap = checkNotNull(instrument.uiAutomation.takeScreenshot())
            try { File(context.cacheDir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            finally { bitmap.recycle() }
        }
        try {
            withContext(Dispatchers.Main) {
                val metrics = context.resources.displayMetrics
                val compactScreenHeight = minOf(metrics.heightPixels.toFloat(), 620 * metrics.density)
                popup.show(PageState.build(context, PageTheme.DARK, "", 0, emptyList(), "-", language = Language.JAPANESE),
                    Box(50f,50f,100f,100f), null, Box(0f,0f,metrics.widthPixels.toFloat(),compactScreenHeight), metrics.widthPixels.toFloat())
                popup.enterAudioEditor()
                popup.page.audioEditorActions = object : LookupPage.AudioEditorActions {
                    override fun onAudioEditorCommand(payload: String) {
                        val obj = JSONObject(payload)
                        commands += obj
                        if (obj.getString("action") == "fit") {
                            val d = context.resources.displayMetrics.density
                            popup.fitAudioEditor(obj.optLong("generation", 0L), obj.getDouble("width").toFloat() * d, obj.getDouble("height").toFloat() * d)
                        }
                    }
                }
                popup.page.openAudioEditor("""{"operation":"fine-touch","sampleRate":48000,"totalFrames":2880000,"selection":[960000,1200000],"cuts":[[1032000,1104000]],"overviewSummary":[0.2,0.7,0.3,0.8,0.6,0.2],"labels":{"audio_editor_start":"Начало","audio_editor_end":"Конец","audio_editor_to_card":"В карточку","audio_editor_cut":"Вырезать","audio_editor_find_silence":"Найти тишину","audio_editor_listen":"Слушать","audio_editor_result":"Результат","audio_editor_original":"Исходник","audio_editor_nudge_step":"Шаг","audio_editor_auto_preview":"Авто","audio_editor_target_clip":"Фрагмент","audio_editor_target_cut":"Вырез %1${'$'}d","audio_editor_seconds_short":"%1${'$'}s с","audio_editor_fit_selection":"Фокус на фрагменте"}}""")
            }
            until("typeof AudioEditor!=='undefined' && AudioEditor.state.isOpen")
            withTimeout(5000) { while (!withContext(Dispatchers.Main) { popup.page.container.alpha > 0f }) delay(20) }
            delay(500)

            // 1) Expand fine-tune card and verify zero horizontal overflow on 360dp compact portrait
            val density = context.resources.displayMetrics.density
            withContext(Dispatchers.Main) {
                popup.relayout(Box(0f, 0f, 360f * density, 740f * density), 420f * density)
            }
            until("innerWidth <= 315")
            delay(200)
            snapshot("touch-fine-collapsed-360dp.png")

            tapSelector("#sl-action-fine-tune")
            until("!document.getElementById('sl-nudge-panel').hidden")
            delay(150)
            assertThat(js("(()=>{const p=document.getElementById('sl-nudge-panel');return p.scrollWidth <= p.clientWidth + 1})()")).isEqualTo("true")
            snapshot("touch-fine-clip-360dp.png")

            // 2) Autofocus zoom from fully zoomed out frames clip cleanly
            js("AudioEditor.state.width = 2880000; AudioEditor.state.view = 0; AudioEditor.updateCursor(960000); true")
            delay(80)
            tapSelector("#sl-action-fit-selection")
            until("AudioEditor.state.width < 480000")
            assertThat(js("AudioEditor.state.dirty")).isEqualTo("false")

            // 3) Target dropdown opens inside bounds, switches to Cut 1 (red theme), and auto-preview fires on nudge
            tapSelector("#sl-nudge-target")
            until("!document.getElementById('sl-target-menu').hidden")
            assertThat(js("(()=>{const m=document.getElementById('sl-target-menu').getBoundingClientRect();return m.left>=0 && m.right<=innerWidth && m.top>=0 && m.bottom<=innerHeight})()")).isEqualTo("true")
            snapshot("touch-fine-target-menu.png")

            tapSelector("#sl-target-menu [data-target-kind=\"cut\"][data-target-index=\"0\"]")
            until("AudioEditor.state.activeCut === 0 && document.getElementById('sl-nudge-panel').classList.contains('sl-nudge-cut-target')")
            snapshot("touch-fine-cut-360dp.png")

            tapSelector("#sl-action-auto-preview")
            until("AudioEditor.state.autoPreview === true")
            val beforePlayCount = commands.count { it.getString("action") == "play" }
            tapSelector("#sl-nudge-start-earlier")
            withTimeout(2000) {
                while (commands.count { it.getString("action") == "play" } <= beforePlayCount) delay(25)
            }
            val lastPlay = commands.last { it.getString("action") == "play" }
            assertThat(lastPlay.has("previewEnd")).isTrue()

            // 4) Compact 320dp portrait & landscape tiny window have zero horizontal clipping
            withContext(Dispatchers.Main) {
                popup.relayout(Box(0f, 0f, 320f * density, 640f * density), 360f * density)
            }
            until("innerWidth <= 280")
            delay(150)
            assertThat(js("(()=>{const p=document.getElementById('sl-nudge-panel');return p.scrollWidth <= p.clientWidth + 1})()")).isEqualTo("true")
            snapshot("touch-fine-320dp.png")

            withContext(Dispatchers.Main) {
                popup.relayout(Box(0f, 0f, 800f * density, 360f * density), 420f * density)
            }
            until("innerWidth > 320 && innerHeight <= 360")
            delay(150)
            assertThat(js("(()=>{const p=document.getElementById('sl-nudge-panel');return p.scrollWidth <= p.clientWidth + 1})()")).isEqualTo("true")
            snapshot("touch-fine-landscape.png")
        } finally { withContext(Dispatchers.Main) { popup.release() } }
    }
}
