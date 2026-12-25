package com.vpr.screenlate.overlay.web

import android.annotation.SuppressLint
import android.content.Context
import androidx.annotation.RequiresApi
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewAssetLoader
import com.vpr.screenlate.core.common.diagnostics.BackgroundDiagnostics
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.overlay.fonts.FontFiles
import com.vpr.screenlate.overlay.fonts.PageFonts
import java.io.File
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.resume
import com.vpr.screenlate.core.common.redacted

/**
 * The lookup results page (`assets/popup/popup.html`) in a WebView, shared by the overlay popup and the search
 * screen. Hosts add [container] to their layout; the WebView inside is replaced if its renderer dies.
 *
 * The overlay's page gives up its renderer first when memory runs short while the popup is hidden, and loads again
 * on [prepare]. An embedded page is on screen whenever its app screen is, so its renderer keeps the default priority.
 *
 * Pages and dictionary media are served from `https://appassets.androidplatform.net/`: assets under `/assets/`,
 * media from `/media?d=<dictionary>&p=<path>` through [Callbacks.media], installed fonts from `/fonts/<file>`.
 *
 * @param embedded the page is part of an app screen: no card frame and no close button.
 */
class LookupPage internal constructor(
    context: Context,
    private val callbacks: Callbacks,
    embedded: Boolean = false,
    private val isOffline: () -> Boolean = { false },
    private val webViewFactory: (Context) -> WebView = ::WebView,
) {
    constructor(
        context: Context,
        callbacks: Callbacks,
        embedded: Boolean = false,
        isOffline: () -> Boolean = { false },
    ) : this(context, callbacks, embedded, isOffline, ::WebView)
    interface Callbacks {
        /** The close button, or the renderer died and the page was reset. */
        fun onClose()

        /** A link inside a glossary asks to look up [query], preferring terms read as [primaryReading]. */
        fun onLookup(query: String, primaryReading: String?): Unit = Unit

        /** A link or tap inside a glossary asks to look up [query], preferring terms read as [primaryReading]. */
        fun onLookup(query: String, primaryReading: String?, fromTap: Boolean): Unit = onLookup(query, primaryReading)

        fun onOpenUrl(url: String)

        /** A kanji in an entry's headword was tapped. */
        fun onKanji(character: String)

        /**
         * A copy button: an entry's headword, a selection, or a dictionary's definitions, which also come as [html]
         * for apps that paste formatted text.
         */
        fun onCopy(text: String, html: String? = null)

        /** Bytes of a dictionary media file. Called on a WebView background thread; may block. */
        fun media(dictionary: String, path: String): ByteArray?

        /** The translation button asks to translate the shown word's sentence; the answer goes to [showTranslation] with [request]. */
        fun onTranslate(request: Int) {}

        /** The translation button was held: the page waits for [showTranslationMenu] with this request number. */
        fun onTranslationMenu(request: Int) {}

        /** A service was chosen from the translation menu. */
        fun onSelectTranslationService(request: Int, serviceId: String) {}

        /** The regenerate button inside an AI translation result was tapped. */
        fun onRegenerateTranslation(request: Int) {}

        /** The user toggled off an in-flight sentence translation request. */
        fun onCancelTranslation() {}

        /** An AI scenario was chosen from the popup AI menu or regenerated in the AI panel. */
        fun onAiRun(requestId: Int, scenarioId: String, forceRefresh: Boolean) {}

        /** The user cancelled or closed an in-flight AI panel request. */
        fun onAiCancel(requestId: Int) {}

        /** Long-pressing an AI scenario in the popup menu copies its rendered prompt to clipboard. */
        fun onAiCopyPrompt(scenarioId: String) {}

        /** A dictionary header was tapped to collapse or expand its definitions. */
        fun onToggleDictionary(dictionary: String, collapsed: Boolean) {}

        /** The popup header source text was tapped to open the native sentence editor. */
        fun onEditSentence(noteSourceId: String?) {}

        /** A pushed popup view was popped back to the previous view. */
        fun onViewRestored() {}

        /** Reports whether recreating the WebView after renderer loss succeeded. */
        fun onRendererReset(available: Boolean) {}
    }

    /** The note and audio buttons of entries; entries are identified by their [index] in the current view. */
    interface NoteActions {
        /**
         * ➕ on an entry; [noteData] is the JSON from the page's NoteData.build.
         *
         * @param force add even if the note is a duplicate that the settings would prevent.
         * @param withAudio include recorded sentence audio if eligible.
         */
        fun onAddNote(index: Int, noteData: String, withScreenshot: Boolean, force: Boolean, withAudio: Boolean? = null)

        fun onPrepareNote(request: String, index: Int, noteData: String, noteSourceId: String? = null)
        fun onCommitPreparedNote(request: String, withScreenshot: Boolean, force: Boolean, audio: Int)
        fun onDismissPreparedNote(request: String)

        /** Saves default attachment toggles from the ➕ menu (-1 = unchanged, 0 = off, 1 = on). */
        fun onSaveNoteDefaults(screenshot: Int, audio: Int) {}


        /** ➕ was tapped while it waits for the scan's final text. */
        fun onNoteWaiting()

        /** 📖 on an entry: the note added for it, or its duplicate, should open in AnkiDroid. */
        fun onOpenNote(index: Int)

        fun onPlayAudio(index: Int, expression: String, reading: String)

        /** 🔊 was held: the page waits for [showAudioMenu] with this request number. */
        fun onAudioMenu(view: Int, request: Int, expression: String, reading: String)

        /** A clip from the audio menu was chosen. */
        fun onPlayClip(request: Int, clipId: String)

        /** The button under an unavailable ➕ asks for the Anki settings, where the problem is explained. */
        fun onOpenApp()

        /** The back button drew an earlier view again, with its buttons in their initial states. */
        fun onViewRestored()
    }

    /** Actions from the sentence audio editor overlay UI. */
    interface AudioEditorActions {
        fun onAudioEditorCommand(payload: String)
    }

    /** Receives the note and audio buttons; without it they do nothing. */
    var noteActions: NoteActions? = null

    /** Receives sentence audio editor callbacks. */
    var audioEditorActions: AudioEditorActions? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pageReady = false
    private val pendingScripts = mutableListOf<String>()

    /** [whenDrawn] requests waiting for the page; they follow the pending scripts. */
    private val pendingDraws = mutableListOf<() -> Unit>()

    /** Evaluations waiting for the page; a renderer that goes away never answers them. */
    private val evaluations = mutableSetOf<CancellableContinuation<String?>>()

    /** Scripts that configure the page and must be replayed after a renderer restart. */
    private val persistent = linkedMapOf<String, String>()

    init {
        // Debug builds expose the page to DevTools (chrome://inspect, scripts/popup-eval.mjs).
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            runCatching { WebView.setWebContentsDebuggingEnabled(true) }
        }
        if (embedded) setPersistent("configure", "Popup.configure({embedded: true})")
    }

    private val fontDirectory = File(context.filesDir, PageFonts.DIRECTORY)

    private val assetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .build()

    private val selectionHost = SelectionHost(context)
    val container: FrameLayout = selectionHost

    var onEditorBack: (() -> Unit)?
        get() = selectionHost.onEditorBack
        set(value) { selectionHost.onEditorBack = value }

    /**
     * Called with true when a text selection starts in a window without the system's toolbar (an overlay), and with
     * false when it ends; the host makes its window focusable meanwhile, so the selection handles show.
     */
    fun setOnSelecting(listener: (Boolean) -> Unit) {
        selectionHost.onSelecting = listener
    }
    private val reclaimable = !embedded
    private var webView: WebView? = createWebView(context)

    /** False when Android System WebView is updating, disabled, or missing. */
    val webViewAvailable: Boolean get() = webView != null

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(context: Context): WebView? {
        var candidate: WebView? = null
        try {
            val view = webViewFactory(context)
            candidate = view
            view.setBackgroundColor(Color.TRANSPARENT)
            view.settings.javaScriptEnabled = true
            view.settings.allowFileAccess = false
            view.settings.allowContentAccess = false
            view.webViewClient = PageClient()
            if (reclaimable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                view.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
            }
            view.addJavascriptInterface(Bridge(view), "ScreenlateBridge")
            view.loadUrl(PAGE_URL)
            container.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (reclaimable) BackgroundDiagnostics.update("popup_webview_created") { it.copy(webViewPresent = true) }
            return view
        } catch (cancelled: CancellationException) {
            candidate?.let(::disposeWebView)
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "WebView unavailable", e.redacted())
        } catch (e: UnsatisfiedLinkError) {
            Log.w(TAG, "WebView native library unavailable", e.redacted())
        }
        candidate?.let(::disposeWebView)
        return null
    }

    private fun disposeWebView(view: WebView) {
        runCatching { container.removeView(view) }
        runCatching { view.destroy() }
    }

    /**
     * Shows [state] (JSON from [PageState]), replacing the current view and its back stack.
     *
     * @param continued the popup stayed open, so a new scan result of the same word and sentence keeps the translation.
     * @param refined the word under the aim point is the same occurrence on the screen (e.g. draft promotion).
     */
    fun render(state: String, continued: Boolean = false, refined: Boolean = false) =
        run("Popup.render($state, {continued: $continued, refined: $refined})", replacesView = true)

    /** Re-renders the current view in place (theme, OCR status). */
    fun update(state: String) = run("Popup.update($state)")

    /** Shows [state] on top of the current view; the back button returns to it. */
    fun push(state: String) = run("Popup.push($state)")

    /** Language, fonts and custom CSS of the page (JSON from [com.vpr.screenlate.overlay.fonts.PageAppearance]). */
    fun setAppearance(appearance: JsonElement) = setPersistent("appearance", "Popup.setAppearance($appearance)")

    /** Sets the scoped `styles.css` of the loaded dictionaries (a JSON array of {dictionary, css}). */
    fun setStyles(styles: JsonElement) = setPersistent("styles", "Popup.setStyles($styles)")

    /** Tag descriptions of the enabled dictionaries (a JSON array of {dictionary, notes}). */
    fun setTagNotes(notes: JsonElement) = setPersistent("tagNotes", "Popup.setTagNotes($notes)")

    /**
     * Shows or hides the ➕ and 🔊 buttons of entries.
     *
     * @param ankiProblem a short reason shown by a grey ➕ when Anki export is set up but broken.
     */
    fun setActions(anki: Boolean, audio: Boolean, ankiProblem: String? = null) = setPersistent(
        "actions",
        "Popup.setActions({anki: $anki, audio: $audio, ankiProblem: ${ankiProblem?.let { JsonPrimitive(it) } ?: "null"}})",
    )

    /** Shows or hides the sentence translation button. */
    fun setTranslation(enabled: Boolean) = setPersistent("translation", "Popup.setTranslation({enabled: $enabled})")

    /**
     * Items for the popup AI scenario menu; an empty list hides the AI button.
     *
     * @property targetKind empty for API execution in popup; `"app"`, `"share"`, or `"copy"` for handoff targets.
     * @property targetLabel optional short destination label (e.g. external app name).
     * @property iconDataUri optional `data:image/png;base64,...` icon for an external app target.
     */
    data class AiMenuItem(
        val id: String,
        val title: String,
        val targetKind: String = "",
        val targetLabel: String? = null,
        val iconDataUri: String? = null,
    )

    /** Sets the enabled applicable AI menu scenarios; an empty list hides the popup AI button. */
    fun setAiScenarios(items: List<AiMenuItem>) {
        val array = buildJsonArray {
            for (item in items) {
                add(
                    buildJsonObject {
                        put("id", item.id)
                        put("title", item.title)
                        if (item.targetKind.isNotEmpty()) put("targetKind", item.targetKind)
                        item.targetLabel?.takeIf { it.isNotBlank() }?.let { put("targetLabel", it) }
                        item.iconDataUri?.takeIf { it.startsWith("data:image/png;base64,") }
                            ?.let { put("iconDataUri", it) }
                    },
                )
            }
        }
        setPersistent("aiScenarios", "Popup.setAiScenarios($array)")
    }

    /** Delivers a completed AI scenario reply to the bottom AI panel. */
    fun showAiResult(requestId: Int, text: String, truncated: Boolean, fromCache: Boolean) =
        run("Popup.showAiResult($requestId, ${JSONObject.quote(text)}, $truncated, $fromCache)")

    /** Delivers an AI scenario error to the bottom AI panel. */
    fun showAiError(requestId: Int, message: String) =
        run("Popup.showAiError($requestId, ${JSONObject.quote(message)})")

    /** Closes the bottom AI panel without triggering a cancellation callback. */
    fun closeAiPanel() = run("Popup.closeAiPanel(false)")

    /** Restores accessibility/keyboard focus to the editable header source button after closing the sentence editor. */
    fun focusSourceHeader() = run("Popup.focusSourceHeader()")

    /** The answer to [Callbacks.onTranslate]: `{text, service, sentence}` or `{error}`. */
    fun showTranslation(request: Int, result: JsonElement) = run("Popup.showTranslation($request, $result)")

    /** Clears an in-flight translation loading indicator (e.g. after launching an external translator app). */
    fun clearTranslation(request: Int) = run("Popup.clearTranslation($request)")

    /** Items for the translation menu shown when holding the translation button. */
    data class TranslationMenuItem(
        val id: String,
        val label: String,
        val detail: String? = null,
        val iconDataUri: String? = null,
        val external: Boolean = false,
    )

    /** Fills the menu opened by holding the translation button; [items] is a list of services. */
    fun showTranslationMenu(request: Int, items: List<TranslationMenuItem>) {
        val array = buildJsonArray {
            for (item in items) {
                add(
                    buildJsonObject {
                        put("id", item.id)
                        put("label", item.label)
                        if (item.detail != null) put("detail", item.detail)
                        if (item.iconDataUri != null) put("iconDataUri", item.iconDataUri)
                        if (item.external) put("external", true)
                    },
                )
            }
        }
        run("Popup.showTranslationMenu($request, $array)")
    }

    /** Markers used by the note fields and frequency dictionary modes (see `Popup.setNoteConfig`). */
    fun setNoteConfig(config: JsonElement) = setPersistent("noteConfig", "Popup.setNoteConfig($config)")

    /** Fills the menu opened by holding 🔊 (see `Popup.showAudioMenu`); [items] is a JSON array. */
    fun showAudioMenu(request: Int, items: JsonElement, loading: Boolean) =
        run("Popup.showAudioMenu($request, $items, $loading)")

    /** Sets ➕ button states by entry index (see `Popup.setNoteStates`). */
    fun setNoteStates(states: Map<Int, String>, keepPreparing: Boolean = false) {
        if (states.isEmpty()) return
        val json = states.entries.joinToString(",", "{", "}") { (index, state) -> "\"$index\":\"$state\"" }
        run(if (keepPreparing) "Popup.setNoteStates($json, true)" else "Popup.setNoteStates($json)")
    }

    fun setNoteWrite(key: JsonElement?) = setPersistent("noteWrite", "Popup.setNoteWrite(${key ?: "null"})")

    fun cancelNotePreparation(request: String) = run("Popup.cancelNotePreparation(${JSONObject.quote(request)})")

    fun openAudioEditor(dataJson: String) = run("AudioEditor.open($dataJson)")

    fun setAudioEditorHostBounds(
        generation: Long,
        maxWidthDp: Float,
        maxHeightDp: Float,
        targetWidthDp: Float,
        targetHeightDp: Float,
        expanded: Boolean,
    ) = run("AudioEditor.setHostBounds($generation, $maxWidthDp, $maxHeightDp, $targetWidthDp, $targetHeightDp, $expanded)")

    fun audioEditorMessage(dataJson: String) = run("AudioEditor.receive($dataJson)")

    fun cancelAudioEditor(operation: String) = run("AudioEditor.requestCancel(${JSONObject.quote(operation)})")

    fun saveAudioEditor(operation: String) = run("if (AudioEditor.state.operation === ${JSONObject.quote(operation)}) document.getElementById('sl-action-add').click()")

    /**
     * Calls [callback] once what the scripts run so far show is ready to be drawn, or after [DRAW_TIMEOUT_MS] at the
     * latest: the page may still be loading, or its renderer be slow or gone.
     */
    fun whenDrawn(callback: () -> Unit) {
        var called = false
        val once = Runnable {
            if (!called) {
                called = true
                callback()
            }
        }
        mainHandler.postDelayed(once, DRAW_TIMEOUT_MS)
        val request = {
            mainHandler.removeCallbacks(once)
            once.run()
        }
        if (pageReady && webView != null) requestDraw(request) else pendingDraws += request
    }

    private fun requestDraw(onDrawn: () -> Unit) {
        val view = webView ?: return
        // The script's answer comes after the scripts before it ran; the frame with their changes follows.
        view.evaluateJavascript("0") {
            if (webView !== view) return@evaluateJavascript
            view.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) = onDrawn()
            })
        }
    }

    /** Evaluates [script] in the page and returns its JSON-encoded result, or null if the page is not ready. */
    suspend fun evaluate(script: String): String? {
        val view = webView
        if (!pageReady || view == null) return null
        return suspendCancellableCoroutine { continuation ->
            evaluations += continuation
            // The page may never answer (a reclaimed renderer); a cancelled caller is not kept until it does.
            continuation.invokeOnCancellation { mainHandler.post { evaluations -= continuation } }
            view.evaluateJavascript(script) { result ->
                evaluations -= continuation
                if (continuation.isActive) continuation.resume(result)
            }
        }
    }

    /** Loads the page again if the system reclaimed its renderer or WebView was unavailable; returns whether WebView is ready. */
    fun prepare(): Boolean {
        if (webView == null) webView = createWebView(container.context)
        return webView != null
    }

    fun destroy() {
        if (reclaimable) BackgroundDiagnostics.update("popup_webview_destroyed") { it.copy(webViewPresent = false) }
        container.removeAllViews()
        webView?.destroy()
        webView = null
        pageReady = false
        pendingScripts.clear()
        pendingDraws.clear()
        abandonEvaluations()
    }

    private fun abandonEvaluations() {
        val waiting = evaluations.toList()
        evaluations.clear()
        waiting.forEach { if (it.isActive) it.resume(null) }
    }

    /** Configuration waits for the page to be ready, which replays it; it does not bring back a reclaimed page. */
    private fun setPersistent(key: String, script: String) {
        if (persistent[key] == script) return
        persistent[key] = script
        if (pageReady) webView?.evaluateJavascript(script, null)
    }

    /** Until the page is ready, scripts queue up; a new view drops the queued ones, which only concern older views. */
    private fun run(script: String, replacesView: Boolean = false) {
        val view = webView
        if (pageReady && view != null) {
            view.evaluateJavascript(script, null)
        } else {
            if (replacesView) pendingScripts.clear()
            pendingScripts += script
            prepare()
        }
    }

    private fun mediaResponse(dictionary: String, path: String): WebResourceResponse {
        val bytes = runCatching { callbacks.media(dictionary, path) }
            // Media files may be named after the words they show: neither the path nor the message is logged.
            .onFailure { Log.w(TAG, "Media of $dictionary failed", it.redacted()) }
            .getOrNull()
            ?: return WebResourceResponse("text/plain", null, 404, "Not Found", emptyMap(), null)
        return WebResourceResponse(mimeType(path), null, bytes.inputStream())
    }

    private fun fontResponse(name: String): WebResourceResponse {
        val format = FontFiles.formatOf(name)
        // The file may go (a font deleted or replaced) between the page asking for it and this read.
        val input = if (FontFiles.isFileName(name) && format != null) {
            runCatching { File(fontDirectory, name).inputStream() }.getOrNull()
        } else {
            null
        }
        if (format == null || input == null) return WebResourceResponse("text/plain", null, 404, "Not Found", emptyMap(), null)
        return WebResourceResponse(format.mimeType, null, input)
    }

    private fun mimeType(path: String): String = when (val extension = path.substringAfterLast('.', "").lowercase()) {
        "svg" -> "image/svg+xml"
        "avif" -> "image/avif"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    }

    // Lint does not see the override below in an inner class and reports MissingOnRenderProcessGone.
    @SuppressLint("MissingOnRenderProcessGone")
    private inner class PageClient : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url
            if (url.host == HOST && url.path == MEDIA_PATH) {
                return mediaResponse(url.getQueryParameter("d").orEmpty(), url.getQueryParameter("p").orEmpty())
            }
            val path = url.path.orEmpty()
            if (url.host == HOST && path.startsWith(FONTS_PATH)) return fontResponse(path.removePrefix(FONTS_PATH))
            assetLoader.shouldInterceptRequest(url)?.let { return it }
            if (shouldBlockOfflineRequest(url.scheme, isOffline())) {
                return WebResourceResponse("text/plain", null, 403, "Forbidden", emptyMap(), null)
            }
            return null
        }

        // A crashed or killed renderer must not take the app or the accessibility service down with it.
        @RequiresApi(Build.VERSION_CODES.O)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (webView !== view) return true
            val shown = view.isShown
            Log.w(TAG, "Lookup page renderer gone (crashed: ${detail.didCrash()}, shown: $shown)")
            if (reclaimable) {
                BackgroundDiagnostics.update("popup_renderer_gone_crashed_${detail.didCrash()}_shown_$shown") {
                    it.copy(webViewPresent = false)
                }
            }
            disposeWebView(view)
            pageReady = false
            pendingScripts.clear()
            pendingDraws.clear()
            webView = null
            abandonEvaluations()
            // A renderer the system reclaimed from a hidden popup comes back with the next scan.
            if (shown || !reclaimable) {
                val available = prepare()
                callbacks.onClose()
                callbacks.onRendererReset(available)
            }
            return true
        }
    }

    private inner class Bridge(private val view: WebView) {
        @JavascriptInterface
        fun onReady() = post {
            pageReady = true
            (persistent.values + pendingScripts).forEach { webView?.evaluateJavascript(it, null) }
            pendingScripts.clear()
            pendingDraws.toList().also { pendingDraws.clear() }.forEach(::requestDraw)
        }

        @JavascriptInterface
        fun onClose() = post { callbacks.onClose() }

        @JavascriptInterface
        fun onLookup(query: String, primaryReading: String): Unit =
            post { callbacks.onLookup(query, primaryReading.ifEmpty { null }, fromTap = false) }

        @JavascriptInterface
        fun onLookupTap(query: String): Unit =
            post { callbacks.onLookup(query, null, fromTap = true) }

        @JavascriptInterface
        fun onOpenUrl(url: String) = post { callbacks.onOpenUrl(url) }

        @JavascriptInterface
        fun onAddNote(index: Int, noteData: String, withScreenshot: Boolean, force: Boolean) =
            post { noteActions?.onAddNote(index, noteData, withScreenshot, force, null) }

        @JavascriptInterface
        fun onAddNote(index: Int, noteData: String, withScreenshot: Boolean, force: Boolean, withAudio: Boolean) =
            post { noteActions?.onAddNote(index, noteData, withScreenshot, force, withAudio) }

        @JavascriptInterface
        fun onPrepareNote(request: String, index: Int, noteData: String, noteSourceId: String?) = post {
            noteActions?.onPrepareNote(request, index, noteData, noteSourceId)
        }

        @JavascriptInterface
        fun onCommitPreparedNote(request: String, withScreenshot: Boolean, force: Boolean, audio: Int) = post {
            noteActions?.onCommitPreparedNote(request, withScreenshot, force, audio)
        }

        @JavascriptInterface
        fun onDismissPreparedNote(request: String) = post { noteActions?.onDismissPreparedNote(request) }

        @JavascriptInterface
        fun onSaveNoteDefaults(screenshot: Int, audio: Int) = post { noteActions?.onSaveNoteDefaults(screenshot, audio) }

        @JavascriptInterface
        fun onAudioEditorCommand(payload: String) = post {
            audioEditorActions?.onAudioEditorCommand(payload)
        }

        @JavascriptInterface
        fun onNoteWaiting() = post { noteActions?.onNoteWaiting() }

        @JavascriptInterface
        fun onOpenNote(index: Int) = post { noteActions?.onOpenNote(index) }

        @JavascriptInterface
        fun onPlayAudio(index: Int, expression: String, reading: String) =
            post { noteActions?.onPlayAudio(index, expression, reading) }

        @JavascriptInterface
        fun onAudioMenu(view: Int, request: Int, expression: String, reading: String) =
            post { noteActions?.onAudioMenu(view, request, expression, reading) }

        @JavascriptInterface
        fun onPlayClip(request: Int, clipId: String) = post { noteActions?.onPlayClip(request, clipId) }

        @JavascriptInterface
        fun onOpenApp() = post { noteActions?.onOpenApp() }

        @JavascriptInterface
        fun onViewRestored() = post {
            callbacks.onViewRestored()
            noteActions?.onViewRestored()
        }

        @JavascriptInterface
        fun onKanji(character: String) = post { callbacks.onKanji(character) }

        @JavascriptInterface
        fun onTranslate(request: Int) = post { callbacks.onTranslate(request) }

        @JavascriptInterface
        fun onTranslationMenu(request: Int) = post { callbacks.onTranslationMenu(request) }

        @JavascriptInterface
        fun onSelectTranslationService(request: Int, serviceId: String) =
            post { callbacks.onSelectTranslationService(request, serviceId) }

        @JavascriptInterface
        fun onRegenerateTranslation(request: Int) =
            post { callbacks.onRegenerateTranslation(request) }

        @JavascriptInterface
        fun onCancelTranslation() =
            post { callbacks.onCancelTranslation() }

        @JavascriptInterface
        fun onAiRun(requestId: Int, scenarioId: String, forceRefresh: Boolean) =
            post { callbacks.onAiRun(requestId, scenarioId, forceRefresh) }

        @JavascriptInterface
        fun onAiCancel(requestId: Int) =
            post { callbacks.onAiCancel(requestId) }

        @JavascriptInterface
        fun onAiCopyPrompt(scenarioId: String) =
            post { callbacks.onAiCopyPrompt(scenarioId) }

        @JavascriptInterface
        fun onCopy(text: String) = post { callbacks.onCopy(text) }

        @JavascriptInterface
        fun onCopyDefinition(text: String, html: String) = post { callbacks.onCopy(text, html.ifEmpty { null }) }

        @JavascriptInterface
        fun onToggleDictionary(dictionary: String, collapsed: Boolean) =
            post { callbacks.onToggleDictionary(dictionary, collapsed) }

        @JavascriptInterface
        fun onEditSentence(noteSourceId: String?) =
            post { callbacks.onEditSentence(noteSourceId?.ifEmpty { null }) }

        private fun post(action: () -> Unit) {
            mainHandler.post { if (webView === view) action() }
        }
    }

    internal companion object {
        const val TAG = "LookupPage"
        const val HOST = "appassets.androidplatform.net"
        const val PAGE_URL = "https://$HOST/assets/popup/popup.html"
        const val MEDIA_PATH = "/media"
        const val FONTS_PATH = "/${PageFonts.DIRECTORY}/"
        const val DRAW_TIMEOUT_MS = 600L

        internal fun shouldBlockOfflineRequest(scheme: String?, offline: Boolean): Boolean =
            offline && (scheme.equals("https", ignoreCase = true) || scheme.equals("http", ignoreCase = true))
    }
}
