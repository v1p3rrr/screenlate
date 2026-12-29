package com.vpr.screenlate.overlay.popup

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.Build
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.vpr.screenlate.core.common.diagnostics.BackgroundDiagnostics
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.overlay.ui.OverlayWindows
import com.vpr.screenlate.overlay.web.LookupPage
import kotlin.math.roundToInt

/**
 * The popup window: a pre-warmed [LookupPage] placed next to the word under the aim.
 *
 * The window stays attached while the overlay is shown and is hidden instead of removed, so it keeps its place in the
 * window stack: [attach] it before the bubble and the bubble always stays on top. When [hideOnOutsideTap] is enabled,
 * a transparent full-screen backdrop sits immediately below the popup while it is visible to catch and consume taps
 * outside the popup without interfering with the bubble above.
 *
 * The page keeps the last frame of the view it showed until a new one is drawn, so a new view must not appear before
 * that: a popup opened again stays transparent and untouchable until then, and an open one moves to the new word then.
 */
class PopupController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val callbacks: LookupPage.Callbacks,
    isOffline: () -> Boolean = { false },
) {
    private val density = context.resources.displayMetrics.density
    private val powerManager = context.getSystemService(PowerManager::class.java)
    private val edgeMargin = EDGE_MARGIN_DP * density
    private val params = OverlayWindows.popupParams()
    private val catcherParams = OverlayWindows.outsideCatcherParams()
    private var attached = false
    private var visible = false
    private var lastWord: Box? = null
    private val outsideTap = OutsideTapState()
    private var catcherActive = false
    private var catcherAttached = false
    private var screenOffRegistered = false
    private var deferredConcealed = false

    /** When true, the sentence audio editor is being interacted with; outside touches pass through to the app below. */
    var isAudioEditorActive: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            updateOutsideCatcher()
        }

    /** When true, the native modal sentence editor covers the screen; keep the popup behind it and pause outside-tap. */
    var isSentenceEditorActive: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            updateOutsideCatcher()
        }

    private var normalBounds: Box? = null
    private var lastScreen: Box? = null
    private var lastMaxWidth: Float = 0f
    private var isExpanded: Boolean = false
    private var isCollapsed: Boolean = false
    private var preferredEditorWidth: Float? = null
    private var preferredEditorHeight: Float? = null
    private var hasDraggedEditor: Boolean = false
    private var editorBoundsBeforeCollapse: Box? = null
    private var editorLayoutGeneration: Long = 0L
    private var unregisterEditorBack: (() -> Unit)? = null
    private var editorBackGeneration = 0

    /**
     * Overlays stay above the lock screen, where an active full-screen backdrop would swallow the first touch of the
     * unlock gesture. Closing on screen-off avoids blocking unlock or always-on display interactions.
     */
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (visible && hideOnOutsideTap && !isAudioEditorActive && !isSentenceEditorActive && !deferredConcealed) dismissFromOutside()
        }
    }

    /**
     * Tapping outside the visible popup closes it and consumes the touch. Change while detached so the owner can
     * rebuild window order below the bubble; disabled mode never adds a catcher window.
     */
    var hideOnOutsideTap: Boolean = false
        set(value) {
            if (field == value) return
            check(!attached) { "Change outside-tap mode before attaching popup windows" }
            field = value
            updateOutsideCatcher()
        }

    /**
     * Transparent touch catcher below the popup window. Closes on non-cancelled tap so system edge gestures (Back,
     * Home) that cancel the touch do not falsely dismiss the popup.
     */
    private val outsideCatcher by lazy(::createOutsideCatcher)

    @SuppressLint("ClickableViewAccessibility")
    private fun createOutsideCatcher(): View = View(context).apply {
        visibility = View.GONE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> outsideTap.onDown()
                MotionEvent.ACTION_UP -> if (outsideTap.onUp(isCatcherActive())) dismissFromOutside()
                MotionEvent.ACTION_CANCEL -> outsideTap.onCancel()
            }
            true
        }
    }

    /** Counts [show] and [hide] calls, so a view drawn late does not change a newer one. */
    private var generation = 0

    /** The popup was opened again and waits, transparent, for its new view to be drawn. */
    private var concealed = false

    /** The open popup waits for its new view to be drawn before moving to [bounds]. */
    private var placing = false

    val page = LookupPage(context, object : LookupPage.Callbacks by callbacks {
        override fun onClose() {
            // Also called when the renderer died: the window must go before the page is reused.
            hide()
            callbacks.onClose()
        }
    }, isOffline = isOffline)

    init {
        page.setOnSelecting { setFocusable(it || isAudioEditorActive) }
    }

    var bounds: Box? = null
        private set

    val isShowing: Boolean get() = visible

    /** Adds the popup and, only when enabled, its backdrop; false when the service's window token is invalid. */
    fun attach(): Boolean {
        if (attached) return true
        hideParams(params)
        hideParams(catcherParams)
        if (hideOnOutsideTap) outsideCatcher.visibility = View.GONE
        page.container.visibility = View.GONE
        catcherActive = false
        val windows = buildList {
            if (hideOnOutsideTap) add(OverlayWindows.Entry(
                { OverlayWindows.add(windowManager, outsideCatcher, catcherParams) },
                { windowManager.removeView(outsideCatcher) },
            ))
            add(OverlayWindows.Entry(
                { OverlayWindows.add(windowManager, page.container, params) },
                { windowManager.removeView(page.container) },
            ))
        }
        attached = OverlayWindows.addAll(*windows.toTypedArray())
        catcherAttached = attached && hideOnOutsideTap
        BackgroundDiagnostics.update("popup_windows_attached") {
            it.copy(catcherAttached = catcherAttached, catcherActive = false,
                catcherWidth = if (catcherAttached) catcherParams.width else 0,
                catcherHeight = if (catcherAttached) catcherParams.height else 0,
                catcherFlags = if (catcherAttached) catcherParams.flags else 0)
        }
        return attached
    }

    fun detach() {
        runCatching { clearEditorBack() }
        if (!attached) return
        try {
            unregisterScreenOff()
            runCatching { windowManager.removeView(page.container) }
            if (catcherAttached) runCatching { windowManager.removeView(outsideCatcher) }
        } finally {
            attached = false
            catcherAttached = false
            visible = false
            isSentenceEditorActive = false
            deferredConcealed = false
            if (isAudioEditorActive) {
                normalBounds = null
                resetAudioEditorPresentation()
            }
            BackgroundDiagnostics.update("popup_windows_detached") {
                it.copy(catcherAttached = false, catcherActive = false, popupVisible = false,
                    catcherWidth = 0, catcherHeight = 0, catcherFlags = 0)
            }
            bounds = null
            lastWord = null
            generation++
            concealed = false
            placing = false
            outsideTap.reset()
            catcherActive = false
            applyAlpha()
        }
    }

    /** True if showing [word] now would be treated as a refined redraw of the currently visible word. */
    fun willRefine(word: Box): Boolean = visible && lastWord?.let { isSameWord(it, word) } == true

    /** Shows [state] in a popup placed next to [word], replacing whatever it showed before. Returns false if unavailable. */
    fun show(state: String, word: Box, bubble: Box?, screen: Box, maxWidth: Float): Boolean {
        if (isAudioEditorActive) return false
        if (!page.prepare()) return false
        lastScreen = screen
        lastMaxWidth = maxWidth
        resetAudioEditorPresentation()
        if (!attach()) return false
        val placed = place(word, bubble, screen, maxWidth)
        bounds = placed
        val continued = visible
        val refined = visible && lastWord?.let { isSameWord(it, word) } == true
        lastWord = word
        visible = true
        BackgroundDiagnostics.update("popup_opened") { it.copy(popupVisible = true) }
        val shown = ++generation
        if (continued) {
            placing = true
        } else {
            concealed = true
            applyAlpha()
            setBounds(placed)
            windowManager.updateViewLayout(page.container, params)
            page.container.visibility = View.VISIBLE
            updateScreenOffReceiver()
        }
        page.render(state, continued, refined)
        page.whenDrawn { if (shown == generation) onDrawn() }
        return true
    }

    private fun onDrawn() {
        val placed = bounds ?: return
        concealed = false
        placing = false
        applyAlpha()
        val oldFlags = params.flags
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        if (setBounds(placed) || params.flags != oldFlags) {
            windowManager.updateViewLayout(page.container, params)
        }
        updateOutsideCatcher()
    }

    /**
     * Places the shown popup next to [word] again, as [show] would, keeping what it shows: the word moved on the screen.
     * Only the window moves; nothing is laid out again unless its size changes.
     */
    fun move(word: Box, bubble: Box?, screen: Box, maxWidth: Float) {
        if (isAudioEditorActive) { relayout(screen, maxWidth); return }
        if (!visible) return
        lastScreen = screen
        lastMaxWidth = maxWidth
        val placed = place(word, bubble, screen, maxWidth)
        bounds = placed
        if (placing) return
        if (setBounds(placed)) windowManager.updateViewLayout(page.container, params)
    }

    private fun place(word: Box, bubble: Box?, screen: Box, maxWidth: Float): Box {
        val area = Box(screen.left + edgeMargin, screen.top + edgeMargin, screen.right - edgeMargin, screen.bottom - edgeMargin)
        val size = PopupPlacement.size(screen, maxWidth)
        return PopupPlacement.place(word, bubble, size, area, margin = edgeMargin * 2)
    }

    private fun setBounds(placed: Box): Boolean {
        val x = placed.left.roundToInt()
        val y = placed.top.roundToInt()
        val width = placed.width.roundToInt()
        val height = placed.height.roundToInt()
        if (params.x == x && params.y == y && params.width == width && params.height == height) return false
        params.x = x
        params.y = y
        params.width = width
        params.height = height
        return true
    }

    /** Two detections are the same word on the screen when their bounding boxes heavily overlap (IoU >= 0.4). */
    private fun isSameWord(a: Box, b: Box): Boolean {
        val intersection = a.intersection(b) ?: return false
        val intersectionArea = intersection.width * intersection.height
        val unionArea = (a.width * a.height) + (b.width * b.height) - intersectionArea
        return unionArea > 0f && (intersectionArea / unionArea) >= 0.4f
    }

    /** Re-renders the current view in place, if the popup is showing. */
    fun update(state: String) {
        if (visible && !isAudioEditorActive) page.update(state)
    }

    /** Resize the same host without replacing its page, edit state or audio operation. */
    fun relayout(screen: Box, maxWidth: Float) {
        lastScreen = screen
        lastMaxWidth = maxWidth
        if (!visible) return
        if (isAudioEditorActive) {
            normalBounds = lastWord?.let { place(it, null, screen, maxWidth) }
            preferredEditorWidth = null
            preferredEditorHeight = null
            editorBoundsBeforeCollapse = editorBoundsBeforeCollapse?.let { old ->
                Box(
                    old.left.coerceIn(screen.left + edgeMargin, maxOf(screen.left + edgeMargin, screen.right - edgeMargin - old.width)),
                    old.top.coerceIn(screen.top + edgeMargin, maxOf(screen.top + edgeMargin, screen.bottom - edgeMargin - old.height)),
                    old.left.coerceIn(screen.left + edgeMargin, maxOf(screen.left + edgeMargin, screen.right - edgeMargin - old.width)) + old.width,
                    old.top.coerceIn(screen.top + edgeMargin, maxOf(screen.top + edgeMargin, screen.bottom - edgeMargin - old.height)) + old.height,
                )
            }
            if (isCollapsed) setAudioEditorCollapsed(true) else setAudioEditorExpanded(isExpanded)
        } else {
            lastWord?.let { move(it, null, screen, maxWidth) }
        }
    }

    /** Shows [state] on top of the current view; the popup's back button returns to it. */
    fun push(state: String) {
        if (visible) page.push(state)
    }

    /** See-through for a screenshot that must not show the popup; it keeps its place and state. */
    var alpha: Float = 1f
        set(value) {
            field = value
            applyAlpha()
        }

    private fun applyAlpha() {
        page.container.alpha = if (concealed) 0f else alpha
    }

    /** A dictionary auto-hide must leave an audio editor in charge of the window. */
    fun hideLookup(): Boolean {
        if (isAudioEditorActive) return false
        hide()
        return true
    }

    fun hide() {
        if (!visible) return
        visible = false
        isSentenceEditorActive = false
        resetAudioEditorPresentation()
        BackgroundDiagnostics.update("popup_hidden") { it.copy(popupVisible = false) }
        bounds = null
        lastWord = null
        generation++
        concealed = false
        placing = false
        outsideTap.reset()
        applyAlpha()
        page.container.visibility = View.GONE
        if (attached) {
            hideParams(params)
            windowManager.updateViewLayout(page.container, params)
        }
        updateOutsideCatcher()
    }

    fun release() {
        detach()
        page.destroy()
    }

    /** The popup takes focus only while text in it is selected, as selection handles need a focused window. */
    private fun setFocusable(focusable: Boolean) {
        val flags = if (focusable) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (flags == params.flags) return
        params.flags = flags
        if (attached) windowManager.updateViewLayout(page.container, params)
    }

    private fun dismissFromOutside() {
        hide()
        callbacks.onClose()
    }

    /** Temporarily hides the popup window visually during deferred screenshot capture without ending its visible state. */
    fun setConcealedForDeferred(concealed: Boolean) {
        if (deferredConcealed == concealed) return
        deferredConcealed = concealed
        if (!attached) return
        if (concealed) {
            page.container.visibility = View.INVISIBLE
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            windowManager.updateViewLayout(page.container, params)
        } else if (visible) {
            page.container.visibility = View.VISIBLE
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            windowManager.updateViewLayout(page.container, params)
        }
        updateOutsideCatcher()
    }

    fun enterAudioEditor(): Boolean {
        if (powerManager?.isInteractive == false || (attached && !visible)) return false
        setConcealedForDeferred(false)
        isAudioEditorActive = true
        setFocusable(true)
        val token = ++editorBackGeneration
        page.container.post {
            if (Build.VERSION.SDK_INT >= 33 && isAudioEditorActive && editorBackGeneration == token) {
                page.container.findOnBackInvokedDispatcher()?.let { dispatcher ->
                    val callback = OnBackInvokedCallback { page.onEditorBack?.invoke() }
                    dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
                    unregisterEditorBack = { dispatcher.unregisterOnBackInvokedCallback(callback) }
                }
            }
        }
        if (!visible) return true
        if (normalBounds == null) normalBounds = bounds
        preferredEditorWidth = null
        preferredEditorHeight = null
        hasDraggedEditor = false
        editorBoundsBeforeCollapse = null
        applyAudioEditorBounds(fromHost = true)
        return true
    }

    fun dragBy(dx: Float, dy: Float) {
        val current = bounds ?: return
        val screen = lastScreen ?: return
        val minLeft = screen.left + edgeMargin
        val maxLeft = maxOf(minLeft, screen.right - edgeMargin - current.width)
        val minTop = screen.top + edgeMargin
        val maxTop = maxOf(minTop, screen.bottom - edgeMargin - current.height)
        val newLeft = (current.left + dx).coerceIn(minLeft, maxLeft)
        val newTop = (current.top + dy).coerceIn(minTop, maxTop)
        if (newLeft == current.left && newTop == current.top) return
        val newBounds = Box(newLeft, newTop, newLeft + current.width, newTop + current.height)
        if (!isCollapsed) hasDraggedEditor = true
        bounds = newBounds
        setBounds(newBounds)
        if (visible && attached) {
            windowManager.updateViewLayout(page.container, params)
        }
    }

    fun fitAudioEditor(generation: Long, widthPx: Float, heightPx: Float) {
        if (!isAudioEditorActive || !visible || isCollapsed || generation != editorLayoutGeneration) return
        preferredEditorWidth = widthPx
        preferredEditorHeight = heightPx
        applyAudioEditorBounds(fromHost = false, onlyIfChangedByPx = 2)
    }

    fun setAudioEditorExpanded(expanded: Boolean) {
        if (!visible || isCollapsed) return
        if (isExpanded != expanded) {
            preferredEditorWidth = null
            preferredEditorHeight = null
        }
        isExpanded = expanded
        if (normalBounds == null) normalBounds = bounds
        applyAudioEditorBounds(fromHost = true)
    }

    private fun applyAudioEditorBounds(fromHost: Boolean, onlyIfChangedByPx: Int = 0) {
        val screen = lastScreen ?: return
        val maxW = if (lastMaxWidth > 0f) lastMaxWidth else screen.width - edgeMargin * 2
        val maxSize = PopupPlacement.audioEditorSize(screen, maxW, expanded = isExpanded)
        val target = PopupPlacement.fitAudioEditor(
            maxSize = maxSize,
            screen = screen,
            edgeMargin = edgeMargin,
            currentBounds = bounds,
            keepPosition = hasDraggedEditor,
            preferredWidth = preferredEditorWidth,
            preferredHeight = preferredEditorHeight,
        )
        if (fromHost) {
            val generation = ++editorLayoutGeneration
            page.setAudioEditorHostBounds(
                generation = generation,
                maxWidthDp = maxSize.width / density,
                maxHeightDp = maxSize.height / density,
                targetWidthDp = target.width / density,
                targetHeightDp = target.height / density,
                expanded = isExpanded,
            )
        }
        if (onlyIfChangedByPx > 0 &&
            kotlin.math.abs(target.width.roundToInt() - params.width) < onlyIfChangedByPx &&
            kotlin.math.abs(target.height.roundToInt() - params.height) < onlyIfChangedByPx
        ) {
            return
        }
        bounds = target
        setBounds(target)
        if (attached) {
            windowManager.updateViewLayout(page.container, params)
        }
    }

    fun setAudioEditorCollapsed(collapsed: Boolean) {
        if (!visible) return
        isCollapsed = collapsed
        val screen = lastScreen ?: return
        if (collapsed) {
            editorLayoutGeneration++
            if (normalBounds == null) normalBounds = bounds
            if (editorBoundsBeforeCollapse == null) editorBoundsBeforeCollapse = bounds
            val pillWidth = minOf(216f * density, (screen.width - edgeMargin * 2).coerceAtLeast(1f))
            val pillHeight = minOf(48f * density, (screen.height - edgeMargin * 2).coerceAtLeast(1f))
            val minLeft = screen.left + edgeMargin
            val maxLeft = maxOf(minLeft, screen.right - edgeMargin - pillWidth)
            val minTop = screen.top + edgeMargin
            val maxTop = maxOf(minTop, screen.bottom - edgeMargin - pillHeight)
            val x = (screen.right - pillWidth - edgeMargin * 2).coerceIn(minLeft, maxLeft)
            val y = (screen.bottom - pillHeight - edgeMargin * 2).coerceIn(minTop, maxTop)
            val pillBox = Box(x, y, x + pillWidth, y + pillHeight)
            bounds = pillBox
            setBounds(pillBox)
            if (attached) windowManager.updateViewLayout(page.container, params)
        } else {
            editorBoundsBeforeCollapse?.let {
                bounds = it
                editorBoundsBeforeCollapse = null
            }
            setAudioEditorExpanded(isExpanded)
        }
    }

    fun resetAudioEditorPresentation() {
        clearEditorBack()
        setFocusable(false)
        editorLayoutGeneration++
        isAudioEditorActive = false
        isExpanded = false
        isCollapsed = false
        preferredEditorWidth = null
        preferredEditorHeight = null
        hasDraggedEditor = false
        editorBoundsBeforeCollapse = null
        normalBounds?.let {
            bounds = it
            setBounds(it)
            normalBounds = null
            if (visible && attached) windowManager.updateViewLayout(page.container, params)
        }
    }

    private fun isCatcherActive(): Boolean =
        !isAudioEditorActive && !isSentenceEditorActive && !deferredConcealed &&
            OutsideTapState.shouldCatch(attached && catcherAttached, visible, concealed, hideOnOutsideTap)

    /** Activates the full-screen outside-tap backdrop only while the popup is visible and the option is enabled. */
    private fun updateOutsideCatcher() {
        updateScreenOffReceiver()
        val active = isCatcherActive()
        if (active && powerManager?.isInteractive == false) {
            dismissFromOutside()
            return
        }
        if (active == catcherActive) return
        catcherActive = active
        if (active) {
            catcherParams.flags = catcherParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            catcherParams.width = WindowManager.LayoutParams.MATCH_PARENT
            catcherParams.height = WindowManager.LayoutParams.MATCH_PARENT
            outsideCatcher.visibility = View.VISIBLE
            windowManager.updateViewLayout(outsideCatcher, catcherParams)
        } else {
            outsideTap.reset()
            outsideCatcher.visibility = View.GONE
            hideParams(catcherParams)
            if (attached) windowManager.updateViewLayout(outsideCatcher, catcherParams)
        }
        BackgroundDiagnostics.update("outside_catcher_changed") {
            it.copy(catcherActive = active, catcherWidth = catcherParams.width,
                catcherHeight = catcherParams.height, catcherFlags = catcherParams.flags)
        }
    }

    private fun updateScreenOffReceiver() {
        if (attached && visible && hideOnOutsideTap && !isAudioEditorActive && !isSentenceEditorActive && !deferredConcealed) registerScreenOff() else unregisterScreenOff()
    }

    private fun registerScreenOff() {
        if (screenOffRegistered) return
        ContextCompat.registerReceiver(
            context,
            screenOff,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        screenOffRegistered = true
    }

    private fun unregisterScreenOff() {
        if (!screenOffRegistered) return
        screenOffRegistered = false
        runCatching { context.unregisterReceiver(screenOff) }
    }

    /** A hidden window must not take touches meant for the app below. */
    private fun hideParams(target: WindowManager.LayoutParams) {
        target.flags = target.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        target.width = 1
        target.height = 1
    }

    private fun clearEditorBack() {
        editorBackGeneration++
        unregisterEditorBack?.invoke()
        unregisterEditorBack = null
    }

    private companion object {
        const val EDGE_MARGIN_DP = 8f
    }
}

/**
 * Pure gesture and activation state for the popup's outside-tap backdrop.
 *
 * A non-cancelled `DOWN`..`UP` sequence dismisses the popup while active; a cancelled touch (system edge gesture) or a
 * reset from hiding the popup clears the pending press so it cannot dismiss later.
 */
internal class OutsideTapState {
    private var pressed = false

    fun onDown() {
        pressed = true
    }

    fun onUp(active: Boolean): Boolean {
        val tapped = pressed
        pressed = false
        return tapped && active
    }

    fun onCancel() {
        pressed = false
    }

    fun reset() {
        pressed = false
    }

    companion object {
        fun shouldCatch(attached: Boolean, visible: Boolean, concealed: Boolean, hideOnOutsideTap: Boolean): Boolean =
            attached && visible && !concealed && hideOnOutsideTap
    }
}
