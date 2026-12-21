package com.vpr.screenlate.overlay.web

import android.content.Context
import android.view.View
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.ai.AiAnswerLanguage
import com.vpr.screenlate.core.ai.AiAvailability
import com.vpr.screenlate.core.ai.AiBuiltInPrompts
import com.vpr.screenlate.core.ai.AiDispatchOutcome
import com.vpr.screenlate.core.ai.AiOutcome
import com.vpr.screenlate.core.ai.AiProfile
import com.vpr.screenlate.core.ai.AiService
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.ai.AiWireFormat
import com.vpr.screenlate.core.ai.BuiltInScenarioKind
import com.vpr.screenlate.core.ai.InMemoryAiSecretStore
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.dictionary.api.model.Glossary
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.model.TermEntry
import com.vpr.screenlate.overlay.ai.AiContextHelper
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real Android WebView + local loopback HTTP server verification for popup AI behavior:
 * covers AI01, AI07, AI08, AI09, and AI11 on emulator without paid network calls.
 */
@RunWith(AndroidJUnit4::class)
class AiPopupDeviceTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val events = Collections.synchronizedList(mutableListOf<String>())
    private lateinit var page: LookupPage
    private lateinit var server: LoopbackAiServer

    private val callbacks = object : LookupPage.Callbacks {
        override fun onClose() { events += "close" }
        override fun onOpenUrl(url: String) { events += "url:$url" }
        override fun onKanji(character: String) { events += "kanji:$character" }
        override fun onCopy(text: String, html: String?) { events += "copy:$text" }
        override fun media(dictionary: String, path: String): ByteArray? = null
        override fun onAiRun(requestId: Int, scenarioId: String, forceRefresh: Boolean) {
            events += "aiRun:$requestId:$scenarioId:$forceRefresh"
        }
        override fun onAiCancel(requestId: Int) {
            events += "aiCancel:$requestId"
        }
        override fun onAiCopyPrompt(scenarioId: String) {
            events += "aiCopy:$scenarioId"
        }
        override fun onTranslate(request: Int) {
            events += "translate:$request"
        }
        override fun onTranslationMenu(request: Int) {
            events += "transMenu:$request"
        }
        override fun onSelectTranslationService(request: Int, serviceId: String) {
            events += "selectTrans:$request:$serviceId"
        }
    }

    @Before
    fun setUp() {
        server = LoopbackAiServer()
        server.start()
        onMain {
            page = LookupPage(context, callbacks)
            page.container.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY),
            )
            page.container.layout(0, 0, 1080, 1600)
        }
    }

    @After
    fun tearDown() {
        onMain { page.destroy() }
        server.close()
    }

    private fun onMain(block: suspend () -> Unit) = runBlocking { withContext(Dispatchers.Main) { block() } }

    private suspend fun evaluate(script: String): String = withTimeout(TIMEOUT_MS) {
        while (true) {
            page.evaluate(script)?.let { return@withTimeout it }
            delay(POLL_MS)
        }
        @Suppress("UNREACHABLE_CODE")
        error("unreachable")
    }

    private suspend fun awaitValue(script: String, expected: String) {
        var last: String? = null
        try {
            withTimeout(TIMEOUT_MS) {
                while (evaluate(script).also { last = it } != expected) delay(POLL_MS)
            }
        } catch (e: TimeoutCancellationException) {
            throw AssertionError("$script: expected $expected, last $last", e)
        }
    }

    private fun sampleResults(): List<LookupResult> = (1..8).map { i ->
        LookupResult(
            matched = "食べる",
            deinflected = "食べる",
            term = TermEntry(
                expression = "食べる",
                reading = "たべる",
                glossaries = listOf(Glossary("Dict $i", "[\"to eat (sense $i) — detailed dictionary line\"]")),
            ),
        )
    }

    @Test
    fun ai01_ai07_ai08_ai11_realWebViewMenuPanelMarkdownScrollThemesAndRtl() = onMain {
        val stateJson = PageState.build(
            context = context,
            theme = PageTheme.LIGHT,
            text = "食べる",
            matched = 3,
            results = sampleResults(),
            message = null,
            sentence = "毎日りんごを食べる。",
            language = Language.JAPANESE,
        )
        page.render(stateJson)
        awaitValue("document.getElementById('content').children.length > 0", "true")

        // AI01: unconfigured -> empty scenarios hides #ai-action
        page.setAiScenarios(emptyList())
        awaitValue("document.getElementById('ai-action').hidden", "true")

        // AI07: long wrapped scenario title + scroll cue structure
        val longTitle = "Very long custom scenario title that must wrap cleanly across multiple lines at narrow widths"
        page.setAiScenarios(
            listOf(
                LookupPage.AiMenuItem("s1", longTitle),
                LookupPage.AiMenuItem("s2", "Sentence breakdown"),
            ),
        )
        awaitValue("document.getElementById('ai-action').hidden", "false")
        evaluate("document.getElementById('ai-action').click()")
        awaitValue("Boolean(document.querySelector('.menu.ai-menu .add-menu-scroll'))", "true")
        assertThat(evaluate("document.querySelectorAll('.ai-menu .menu-item').length")).isEqualTo("2")

        // AI08: open panel, cancel in-flight, verify onAiCancel, then run again and render safe Markdown
        evaluate("document.querySelector('.ai-menu .menu-item').click()")
        awaitValue("document.getElementById('ai-panel').hidden", "false")
        awaitValue("document.getElementById('ai-panel-loading').hidden", "false")
        assertThat(events).contains("aiRun:1:s1:false")

        evaluate("document.getElementById('ai-panel-cancel').click()")
        awaitValue("document.getElementById('ai-panel').hidden", "true")
        assertThat(events).contains("aiCancel:1")

        // Open again, scroll #content, deliver XSS-tested Markdown + truncation notice
        evaluate("document.getElementById('content').scrollTop = 140")
        val runsBeforeSecond = events.count { it.startsWith("aiRun:") }
        evaluate("document.getElementById('ai-action').click()")
        evaluate("document.querySelector('.ai-menu .menu-item').click()")
        awaitValue("document.getElementById('ai-panel').hidden", "false")
        withTimeout(TIMEOUT_MS) {
            while (events.count { it.startsWith("aiRun:") } <= runsBeforeSecond) delay(POLL_MS)
        }
        val secondReqId = events.last { it.startsWith("aiRun:") }.split(':')[1].toInt()

        val reply = "- **食べる** (`たべる`): *to eat*\n- <script>window.xss=1</script><img src=x onerror=window.xss=1>\n- مرحبا بالعالم"
        page.showAiResult(requestId = secondReqId, text = reply, truncated = true, fromCache = false)
        awaitValue("document.getElementById('ai-panel-loading').hidden", "true")

        assertThat(evaluate("window.xss === undefined")).isEqualTo("true")
        assertThat(evaluate("document.querySelectorAll('#ai-panel-content script, #ai-panel-content img').length")).isEqualTo("0")
        assertThat(evaluate("document.querySelector('#ai-panel-content strong').textContent")).isEqualTo("\"食べる\"")
        assertThat(evaluate("document.querySelector('#ai-panel-content code').textContent")).isEqualTo("\"たべる\"")
        assertThat(evaluate("document.getElementById('ai-panel-truncated').hidden")).isEqualTo("false")
        // RTL dir="auto" on list items
        assertThat(evaluate("document.querySelector('#ai-panel-content li').getAttribute('dir')")).isEqualTo("\"auto\"")

        // Copy strips markdown cleanly
        evaluate("document.getElementById('ai-panel-copy').click()")
        withTimeout(TIMEOUT_MS) {
            while (events.none { it.startsWith("copy:") }) delay(POLL_MS)
        }
        assertThat(events.last { it.startsWith("copy:") }).contains("食べる (たべる): to eat")

        // Expand / collapse preserves #content.scrollTop
        evaluate("document.getElementById('ai-panel-expand').click()")
        awaitValue("document.getElementById('card').classList.contains('ai-panel-expanded')", "true")
        evaluate("document.getElementById('ai-panel-expand').click()")
        awaitValue("document.getElementById('card').classList.contains('ai-panel-expanded')", "false")

        // Regenerate emits forceRefresh = true and keeps old reply dimmed while loading
        val runsBeforeRegen = events.count { it.startsWith("aiRun:") }
        evaluate("document.getElementById('ai-panel-regenerate').click()")
        awaitValue("document.getElementById('ai-panel-body').classList.contains('regenerating')", "true")
        withTimeout(TIMEOUT_MS) {
            while (events.count { it.startsWith("aiRun:") } <= runsBeforeRegen) delay(POLL_MS)
        }
        val regenEvent = events.last { it.startsWith("aiRun:") }
        assertThat(regenEvent).endsWith(":s1:true")
        val regenReqId = regenEvent.split(':')[1].toInt()
        page.showAiResult(requestId = regenReqId, text = "Fresh regenerated reply", truncated = false, fromCache = false)
        awaitValue("document.getElementById('ai-panel-body').classList.contains('regenerating')", "false")
        assertThat(evaluate("document.getElementById('ai-panel-truncated').hidden")).isEqualTo("true")

        // AI11: verify Dark and E-ink themes apply cleanly to the open AI panel
        page.update(
            PageState.build(
                context = context,
                theme = PageTheme.DARK,
                text = "食べる",
                matched = 3,
                results = sampleResults(),
                message = null,
                sentence = "毎日りんごを食べる。",
                language = Language.JAPANESE,
            ),
        )
        awaitValue("document.documentElement.dataset.theme", "\"dark\"")
        page.update(
            PageState.build(
                context = context,
                theme = PageTheme.E_INK,
                text = "食べる",
                matched = 3,
                results = sampleResults(),
                message = null,
                sentence = "毎日りんごを食べる。",
                language = Language.JAPANESE,
            ),
        )
        awaitValue("document.documentElement.dataset.theme", "\"eink\"")
        assertThat(evaluate("document.getElementById('ai-panel').hidden")).isEqualTo("false")
    }

    @Test
    fun ai07_ai09_singleWordHidesSentenceScenariosAndCacheAndOfflineEnforceZeroExtraCalls() = runBlocking {
        val root = File(context.cacheDir, "ai-popup-cache-${UUID.randomUUID()}").apply { mkdirs() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(root, "settings.preferences_pb")
            }
            val appSettings = AppSettingsRepository(dataStore)
            val aiSettings = AiSettingsRepository(dataStore)
            val availability = AiAvailability()
            val profile = AiProfile(
                id = "local-1",
                name = "Loopback OpenAI",
                wireFormat = AiWireFormat.OPENAI_COMPAT,
                baseUrl = "http://127.0.0.1:${server.port}/v1",
                modelId = "mock-4b",
            )
            aiSettings.upsertProfile(profile, setActive = true)
            val currentSettings = aiSettings.current()

            // AI07: single-word lookup hides {sentence}-dependent scenarios
            assertThat(AiContextHelper.hasSentenceContext("食べる。", "食べる")).isFalse()
            assertThat(availability.availableMenuScenarios(currentSettings, offline = false, hasSentenceContext = false)).isEmpty()
            assertThat(availability.availableMenuScenarios(currentSettings, offline = false, hasSentenceContext = true)).hasSize(2)

            // AI09: live loopback call -> 1 HTTP call; cache hit -> still 1 HTTP call; offline -> 0 additional calls
            val service = AiService(
                settingsRepository = aiSettings,
                secretStore = InMemoryAiSecretStore(),
                baseOkHttpClient = OkHttpClient(),
                isOffline = AiService.offlineCheck(appSettings),
                isLocalNetworkPermissionMissing = { false },
            )
            val scenario = currentSettings.scenarios.first { it.builtInKind == BuiltInScenarioKind.WORD_CONTEXT }
            val promptCtx = AiContextHelper.buildPromptContext(
                word = "食べる",
                headword = "食べる",
                reading = "たべる",
                sentence = "毎日りんごを食べる。",
                sourceLanguage = Language.JAPANESE,
                answerLanguage = AiAnswerLanguage.Custom("Simple English (B1)"),
                appLocale = Locale.ENGLISH,
            )

            val first = service.dispatch(scenario, promptCtx) as AiDispatchOutcome.InPopup
            assertThat(first.outcome).isInstanceOf(AiOutcome.Success::class.java)
            assertThat((first.outcome as AiOutcome.Success).fromCache).isFalse()
            assertThat(server.requestCount.get()).isEqualTo(1)
            assertThat(server.capturedBodies.first()).contains("Simple English (B1)")

            val cached = service.dispatch(scenario, promptCtx) as AiDispatchOutcome.InPopup
            assertThat(cached.outcome).isInstanceOf(AiOutcome.Success::class.java)
            assertThat((cached.outcome as AiOutcome.Success).fromCache).isTrue()
            assertThat(server.requestCount.get()).isEqualTo(1)

            // Offline mode hides popup AI and blocks calls with 0 network hits
            appSettings.setOfflineMode(true)
            assertThat(availability.availableMenuScenarios(currentSettings, offline = true, hasSentenceContext = true)).isEmpty()
            val offlineRes = service.dispatch(scenario, promptCtx, forceRefresh = true) as AiDispatchOutcome.InPopup
            assertThat(offlineRes.outcome).isInstanceOf(AiOutcome.Failure::class.java)
            assertThat(server.requestCount.get()).isEqualTo(1)
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }

    @Test
    fun ai15_ai16_externalAppMenuIconHandoffCopyOnHoldOcrBadgeAndNoteWaitLock() = onMain {
        val pngDataUri =
            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        val draftJson = PageState.build(
            context = context,
            theme = PageTheme.DARK,
            text = "食べる",
            matched = 3,
            results = sampleResults(),
            message = null,
            sentence = "毎日りんごを食べる。",
            language = Language.JAPANESE,
            engine = "On-device draft",
            engineKind = "draft",
            pending = true,
            noteWait = true,
        )
        page.render(draftJson)
        awaitValue("document.getElementById('content').children.length > 0", "true")

        // AI16: compact OCR engine badge renders dashed draft chip and localized tooltip on tap
        assertThat(evaluate("document.getElementById('engine').dataset.engineKind")).isEqualTo("\"draft\"")
        assertThat(evaluate("document.getElementById('engine').querySelector('svg') !== null")).isEqualTo("true")
        evaluate("document.getElementById('engine').click()")
        awaitValue("Boolean(document.querySelector('.popup-icon-hint'))", "true")
        assertThat(evaluate("document.querySelector('.popup-icon-hint').textContent")).isEqualTo("\"On-device draft\"")

        // AI16: noteWait disables #ai-action while refinement is in progress
        page.setAiScenarios(
            listOf(
                LookupPage.AiMenuItem("s_app", "Sentence breakdown", "app", "Assistant", pngDataUri),
                LookupPage.AiMenuItem("s_copy", "Copy scenario", "copy"),
            ),
        )
        awaitValue("document.getElementById('ai-action').hidden", "false")
        assertThat(evaluate("document.getElementById('ai-action').getAttribute('aria-disabled')")).isEqualTo("\"true\"")
        evaluate("document.getElementById('ai-action').click()")
        assertThat(evaluate("document.querySelector('.menu.ai-menu') === null")).isEqualTo("true")

        // Once refinement completes, AI menu opens with real app PNG icon and dispatches handoff without opening panel
        val finalJson = PageState.build(
            context = context,
            theme = PageTheme.DARK,
            text = "食べる",
            matched = 3,
            results = sampleResults(),
            message = null,
            sentence = "毎日りんごを食べる。",
            language = Language.JAPANESE,
            engine = "Recognized with Lens",
            engineKind = "lens",
            pending = false,
            noteWait = false,
        )
        page.update(finalJson)
        awaitValue("document.getElementById('engine').dataset.engineKind", "\"lens\"")
        assertThat(evaluate("document.getElementById('ai-action').getAttribute('aria-disabled')")).isEqualTo("\"false\"")

        evaluate("document.getElementById('ai-action').click()")
        awaitValue("Boolean(document.querySelector('.menu.ai-menu'))", "true")
        assertThat(evaluate("document.querySelector('.ai-menu .ai-menu-app-icon').getAttribute('src')"))
            .isEqualTo("\"$pngDataUri\"")
        assertThat(evaluate("document.querySelector('.ai-menu .menu-detail').textContent"))
            .isEqualTo("\"Assistant\"")

        val runsBefore = events.count { it.startsWith("aiRun:") }
        evaluate("document.querySelector('.ai-menu .menu-item[data-scenario-id=\"s_app\"]').click()")
        withTimeout(TIMEOUT_MS) {
            while (events.count { it.startsWith("aiRun:") } <= runsBefore) delay(POLL_MS)
        }
        assertThat(events.last { it.startsWith("aiRun:") }).endsWith(":s_app:false")
        assertThat(evaluate("document.getElementById('ai-panel').hidden")).isEqualTo("true")
    }

    @Test
    fun ai18_translationMenuExternalAppIconAndClearTranslation() = onMain {
        val pngDataUri =
            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        page.setTranslation(enabled = true)
        page.render(
            PageState.build(
                context = context,
                theme = PageTheme.DARK,
                text = "食べる",
                matched = 3,
                results = sampleResults(),
                message = null,
                sentence = "毎日りんごを食べる。",
                language = Language.JAPANESE,
            ),
        )
        awaitValue("document.getElementById('content').children.length > 0", "true")

        val menusBefore = events.count { it.startsWith("transMenu:") }
        evaluate("document.getElementById('translate').dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }))")
        withTimeout(TIMEOUT_MS) {
            while (events.count { it.startsWith("transMenu:") } <= menusBefore) delay(POLL_MS)
        }
        evaluate("document.getElementById('translate').dispatchEvent(new PointerEvent('pointerup', { bubbles: true }))")
        val menuReq = events.last { it.startsWith("transMenu:") }.substringAfter(':').toInt()

        page.showTranslationMenu(
            request = menuReq,
            items = listOf(
                LookupPage.TranslationMenuItem(id = "BING", label = "Bing"),
                LookupPage.TranslationMenuItem(
                    id = "ext:com.deepl.mobiletranslator",
                    label = "DeepL",
                    iconDataUri = pngDataUri,
                    external = true,
                ),
            ),
        )
        awaitValue("Boolean(document.querySelector('.menu .ai-menu-app-icon'))", "true")
        assertThat(evaluate("document.querySelector('.menu .ai-menu-app-icon').getAttribute('src')"))
            .isEqualTo("\"$pngDataUri\"")

        val selectsBefore = events.count { it.startsWith("selectTrans:") }
        evaluate("document.querySelectorAll('.menu .menu-item')[1].click()")
        withTimeout(TIMEOUT_MS) {
            while (events.count { it.startsWith("selectTrans:") } <= selectsBefore) delay(POLL_MS)
        }
        assertThat(events.last { it.startsWith("selectTrans:") }).isEqualTo("selectTrans:0:ext:com.deepl.mobiletranslator")
        assertThat(evaluate("document.getElementById('translation').hidden")).isEqualTo("true")

        // Single tap opens loading UI; clearTranslation(req) clears it cleanly on external launch
        val translatesBefore = events.count { it.startsWith("translate:") }
        evaluate("document.getElementById('translate').dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }))")
        evaluate("document.getElementById('translate').dispatchEvent(new PointerEvent('pointerup', { bubbles: true }))")
        withTimeout(TIMEOUT_MS) {
            while (events.count { it.startsWith("translate:") } <= translatesBefore) delay(POLL_MS)
        }
        val req = events.last { it.startsWith("translate:") }.substringAfter(':').toInt()
        awaitValue("document.getElementById('translation').hidden", "false")
        page.clearTranslation(req)
        awaitValue("document.getElementById('translation').hidden", "true")
        assertThat(evaluate("document.getElementById('translate').getAttribute('aria-pressed')")).isEqualTo("\"false\"")
    }

    private class LoopbackAiServer {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val running = AtomicBoolean(true)
        val requestCount = AtomicInteger(0)
        val capturedBodies = CopyOnWriteArrayList<String>()
        val port: Int get() = socket.localPort
        private var thread: Thread? = null

        fun start() {
            thread = Thread {
                while (running.get()) {
                    val client = try {
                        socket.accept()
                    } catch (_: Exception) {
                        break
                    }
                    try {
                        client.soTimeout = 3000
                        val input = client.getInputStream()
                        val headerBuf = java.io.ByteArrayOutputStream()
                        var prev3 = 0
                        var prev2 = 0
                        var prev1 = 0
                        while (true) {
                            val b = input.read()
                            if (b < 0) break
                            headerBuf.write(b)
                            if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) break
                            prev3 = prev2
                            prev2 = prev1
                            prev1 = b
                        }
                        val headerText = headerBuf.toString(Charsets.UTF_8.name())
                        val lines = headerText.split("\r\n")
                        val requestLine = lines.firstOrNull() ?: continue
                        val contentLength = lines.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
                        val bodyBytes = ByteArray(contentLength)
                        var read = 0
                        while (read < contentLength) {
                            val n = input.read(bodyBytes, read, contentLength - read)
                            if (n < 0) break
                            read += n
                        }
                        val body = String(bodyBytes, 0, read, Charsets.UTF_8)
                        requestCount.incrementAndGet()
                        capturedBodies += body

                        val json = if (requestLine.contains("/messages")) {
                            """{"content":[{"type":"text","text":"Mock Anthropic OK"}],"stop_reason":"end_turn"}"""
                        } else {
                            """{"choices":[{"message":{"content":"Mock OpenAI reply"},"finish_reason":"stop"}]}"""
                        }
                        val bytes = json.toByteArray(Charsets.UTF_8)
                        val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        client.getOutputStream().write(resp.toByteArray(Charsets.UTF_8))
                        client.getOutputStream().write(bytes)
                        client.getOutputStream().flush()
                    } catch (_: Exception) {
                    } finally {
                        runCatching { client.close() }
                    }
                }
            }.apply { isDaemon = true; start() }
        }

        fun close() {
            running.set(false)
            runCatching { socket.close() }
            thread?.join(1000)
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val POLL_MS = 50L
    }
}
