package com.vpr.screenlate.overlay.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.CharacterStyle
import android.text.style.ForegroundColorSpan
import android.text.style.ParagraphStyle
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.core.graphics.ColorUtils
import com.vpr.screenlate.core.anki.note.SentenceSegments
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.overlay.R
import com.vpr.screenlate.overlay.sentence.SentenceEditorState
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Coordinates one-shot sentence editing sessions between [OverlayController] and [SentenceEditorActivity].
 *
 * Mirrors [com.vpr.screenlate.overlay.anki.ImagePickerCoordinator] so the editor runs in a translucent Activity
 * (native 3-button navigation bar, native IME above the nav bar, native Copy/Paste ActionMode, and Predictive Back)
 * while the overlay conceals and restores the popup cleanly.
 */
internal object SentenceEditorCoordinator {
    internal class Session(
        val id: String,
        val state: SentenceEditorState,
        val primaryColor: Int,
        val dark: Boolean,
        val eInk: Boolean,
        val onCommit: (SentenceEditorState.CommitResult) -> Unit,
        val onDismiss: (backgrounded: Boolean) -> Unit,
    ) {
        var closeHost: (() -> Unit)? = null
        var attached: Boolean = false
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var active: Session? = null
    private var attachTimeout: Runnable? = null

    val isShowing: Boolean get() = active != null

    fun launch(
        context: Context,
        state: SentenceEditorState,
        primaryColor: Int,
        dark: Boolean,
        eInk: Boolean,
        onCommit: (SentenceEditorState.CommitResult) -> Unit,
        onDismiss: (backgrounded: Boolean) -> Unit,
    ): Boolean {
        dismiss(notifyDismiss = false)
        val id = UUID.randomUUID().toString()
        val session = Session(id, state, primaryColor, dark, eInk, onCommit, onDismiss)
        active = session
        val timeout = Runnable {
            val current = active
            if (current != null && current.id == id && !current.attached) {
                Log.w(TAG, "Sentence editor activity did not attach within ${ATTACH_TIMEOUT_MS}ms")
                dismiss(notifyDismiss = true)
            }
        }
        attachTimeout = timeout
        mainHandler.postDelayed(timeout, ATTACH_TIMEOUT_MS)
        return try {
            context.startActivity(SentenceEditorActivity.intent(context, id))
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to launch SentenceEditorActivity", e.redacted())
            cancelAttachTimeout()
            if (active === session) active = null
            false
        }
    }

    internal fun attach(id: String, closeHost: () -> Unit): Session? {
        val current = active ?: return null
        if (current.id != id) return null
        current.attached = true
        current.closeHost = closeHost
        cancelAttachTimeout()
        return current
    }

    internal fun completeCommit(id: String, result: SentenceEditorState.CommitResult) {
        val current = active ?: return
        if (current.id != id) return
        active = null
        cancelAttachTimeout()
        val host = current.closeHost
        current.closeHost = null
        runCatching { host?.invoke() }
        current.onCommit(result)
        current.onDismiss(false)
    }

    internal fun completeCancel(id: String, backgrounded: Boolean = false) {
        val current = active ?: return
        if (current.id != id) return
        active = null
        cancelAttachTimeout()
        val host = current.closeHost
        current.closeHost = null
        runCatching { host?.invoke() }
        current.onDismiss(backgrounded)
    }

    fun dismiss(notifyDismiss: Boolean = true): Boolean {
        val current = active ?: return false
        active = null
        cancelAttachTimeout()
        val host = current.closeHost
        current.closeHost = null
        runCatching { host?.invoke() }
        if (notifyDismiss) current.onDismiss(false)
        return true
    }

    private fun cancelAttachTimeout() {
        attachTimeout?.let(mainHandler::removeCallbacks)
        attachTimeout = null
    }

    private const val TAG = "SentenceEditorCoord"
    private const val ATTACH_TIMEOUT_MS = 2_000L
}

/**
 * Translucent single-use Activity hosting the Material 3 popup sentence editor.
 *
 * Hosting in a real Activity keeps the window at application layer (below Android's 3-button navigation bar) so the
 * nav bar stays visible and clickable in both phases, the soft keyboard opens cleanly above the nav bar, and system
 * Copy/Paste ActionMode and Predictive Back work natively across all Android versions and OEM skins.
 */
class SentenceEditorActivity : Activity() {
    private var sessionId: String? = null
    private var editorView: SentenceEditorView? = null
    private var backCallback: OnBackInvokedCallback? = null
    private var finishedBySession = false

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_SESSION_ID)
        val session = id?.let {
            SentenceEditorCoordinator.attach(it) {
                runOnUiThread { finishQuietly() }
            }
        }
        if (session == null) {
            finishQuietly()
            return
        }
        sessionId = id
        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                if (session.state.phase == SentenceEditorState.Phase.MANUAL) {
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                } else {
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                },
        )

        val night = Configuration(resources.configuration).apply {
            fontScale = Settings.System.getFloat(contentResolver, Settings.System.FONT_SCALE, fontScale)
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (session.dark && !session.eInk) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }
        val themeRes = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> android.R.style.Theme_DeviceDefault_DayNight
            session.dark && !session.eInk -> android.R.style.Theme_DeviceDefault
            else -> android.R.style.Theme_DeviceDefault_Light
        }
        val themed = ContextThemeWrapper(this, themeRes).apply { applyOverrideConfiguration(night) }
        val view = SentenceEditorView(
            themed = themed,
            state = session.state,
            primaryColor = session.primaryColor,
            dark = session.dark,
            eInk = session.eInk,
            onCommit = { result ->
                finishedBySession = true
                SentenceEditorCoordinator.completeCommit(id, result)
            },
            onCancel = {
                finishedBySession = true
                SentenceEditorCoordinator.completeCancel(id)
            },
        )
        editorView = view
        setContentView(view)
        configureSystemBars(dark = session.dark && !session.eInk)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val cb = OnBackInvokedCallback { view.handleBackPress() }
            backCallback = cb
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
        }
        view.onShown()
    }

    @Suppress("DEPRECATION")
    private fun configureSystemBars(dark: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            window.insetsController?.let { controller ->
                val lightFlag = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                controller.setSystemBarsAppearance(if (dark) 0 else lightFlag, lightFlag)
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            (findViewById<View>(android.R.id.content).parent as? View)?.fitsSystemWindows = false
            var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            if (!dark) {
                flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                }
            }
            window.decorView.systemUiVisibility = flags
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val view = editorView
        if (view != null) {
            view.handleBackPress()
        } else {
            super.onBackPressed()
        }
    }

    override fun onStop() {
        super.onStop()
        // Dismiss cleanly if the user left via Home or Recents so a translucent host never lingers in the background.
        if (!isFinishing && !isChangingConfigurations && !finishedBySession) {
            finishedBySession = true
            sessionId?.let { SentenceEditorCoordinator.completeCancel(it, backgrounded = true) }
            finishQuietly()
        }
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backCallback?.let { runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) } }
            backCallback = null
        }
        editorView?.hideKeyboard()
        if (!finishedBySession && !isChangingConfigurations) {
            sessionId?.let(SentenceEditorCoordinator::completeCancel)
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun finishQuietly() {
        editorView?.hideKeyboard()
        if (!isFinishing) {
            finish()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            } else {
                overridePendingTransition(0, 0)
            }
        }
    }

    companion object {
        private const val EXTRA_SESSION_ID = "session_id"

        fun intent(context: Context, sessionId: String): Intent =
            Intent(context, SentenceEditorActivity::class.java)
                .putExtra(EXTRA_SESSION_ID, sessionId)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION,
                )
    }
}

/**
 * Material 3 modal card UI for two-phase sentence editing (`Boundaries | Text`).
 *
 * Boundaries tab renders clean multi-paragraph context with direct segment tap and pinned Start/End steppers that
 * auto-load additional OCR paragraphs at the edge. Text tab renders a native internally-scrollable [PlainPasteEditText]
 * outside any outer ScrollView so cursor tracking, selection handles, and Copy/Paste work smoothly.
 */
@SuppressLint("ViewConstructor")
internal class SentenceEditorView(
    private val themed: Context,
    private val state: SentenceEditorState,
    primaryColor: Int,
    private val dark: Boolean,
    private val eInk: Boolean,
    private val onCommit: (SentenceEditorState.CommitResult) -> Unit,
    private val onCancel: () -> Unit,
) : FrameLayout(themed) {

    private enum class ConfirmMode { DISCARD_SESSION, BACK_TO_BOUNDARIES, RESET_TO_AUTO }

    private val density = themed.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(themed).scaledTouchSlop
    private val imm = themed.getSystemService(InputMethodManager::class.java)

    private val surface = if (eInk) Color.WHITE else if (dark) 0xFF1F1D24.toInt() else 0xFFF8F6FD.toInt()
    private val wellBg = if (eInk) Color.WHITE else if (dark) 0xFF28252F.toInt() else 0xFFFFFFFF.toInt()
    private val controlBg = if (eInk) Color.WHITE else if (dark) 0xFF2C2934.toInt() else 0xFFF1EDF9.toInt()
    private val ink = if (eInk) Color.BLACK else if (dark) 0xFFECE8F2.toInt() else 0xFF1D1B20.toInt()
    private val muted = if (eInk) 0xFF444444.toInt() else if (dark) 0xFFA59EB0.toInt() else 0xFF6B6475.toInt()
    private val accent = if (eInk) Color.BLACK else ColorUtils.setAlphaComponent(primaryColor, 255)
    private val onAccent = if (ColorUtils.calculateLuminance(accent) > 0.5) Color.BLACK else Color.WHITE
    private val tabActiveBg = if (eInk) Color.BLACK else ColorUtils.setAlphaComponent(accent, if (dark) 0x3D else 0x24)
    private val tabActiveInk = if (eInk) Color.WHITE else ink
    private val borderColor = if (eInk) Color.BLACK else ColorUtils.setAlphaComponent(ink, if (dark) 0x28 else 0x22)
    private val highlightBg = if (eInk) 0xFFE0E0E0.toInt() else ColorUtils.setAlphaComponent(accent, if (dark) 0x45 else 0x26)
    private val errorColor = if (eInk) Color.BLACK else if (dark) 0xFFFF8A80.toInt() else 0xFFC62828.toInt()
    private val warnColor = if (eInk) Color.BLACK else if (dark) 0xFFFFB74D.toInt() else 0xFFB26A00.toInt()

    private val rtlSentence = state.language.support.rightToLeft
    private val rtlUi = themed.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    private val outerMargin = (14 * density).roundToInt()

    private var confirmMode: ConfirmMode? = null
    private var updatingEditText = false
    private var outsideDown = false
    private val cardRect = Rect()
    private var segmentCharRanges: List<SegmentRange> = emptyList()
    private var selectedCharStart = 0
    private var selectedCharEnd = 0

    private data class SegmentRange(val start: Int, val end: Int, val segIndex: Int)

    // Header
    private val titleView = TextView(themed).apply {
        text = themed.getString(R.string.overlay_sentence_editor_title)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        setTextColor(ink)
        typeface = Typeface.DEFAULT_BOLD
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }

    private val counterView = TextView(themed).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(muted)
        setPaddingRelative(0, 0, (6 * density).roundToInt(), 0)
        visibility = View.GONE
    }

    private val resetHeaderButton = Button(themed, null, 0).apply {
        text = "↺"
        contentDescription = themed.getString(R.string.overlay_sentence_reset)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        setTextColor(ink)
        gravity = Gravity.CENTER
        val size = (40 * density).roundToInt()
        layoutParams = LinearLayout.LayoutParams(size, size)
        setPadding(0, 0, 0, 0)
        background = roundedDrawable(Color.TRANSPARENT, Color.TRANSPARENT, cornerDp = 20f, strokeDp = 0f)
        setOnClickListener {
            if (state.needsResetConfirmation) {
                hideKeyboard()
                confirmMode = ConfirmMode.RESET_TO_AUTO
                render()
            } else {
                performResetToAuto()
            }
        }
    }

    private val headerRow = LinearLayout(themed).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, (10 * density).roundToInt())
        addView(titleView)
        addView(counterView)
        addView(resetHeaderButton)
    }

    // Material 3 Segmented Tab Toggle: Boundaries | Text
    private val boundariesTab = segmentedTabButton(themed.getString(R.string.overlay_sentence_tab_boundaries)) {
        if (state.phase == SentenceEditorState.Phase.BOUNDARIES) return@segmentedTabButton
        if (state.needsBackToBoundariesConfirmation) {
            hideKeyboard()
            confirmMode = ConfirmMode.BACK_TO_BOUNDARIES
            render()
        } else {
            switchBackToBoundaries()
        }
    }
    private val textTab = segmentedTabButton(themed.getString(R.string.overlay_sentence_tab_text)) {
        if (state.phase == SentenceEditorState.Phase.MANUAL) return@segmentedTabButton
        state.enterManualMode()
        render()
        focusManualInput()
    }
    private val tabDivider = VerticalDividerView(themed, (1 * density).roundToInt().coerceAtLeast(1)).apply {
        setBackgroundColor(borderColor)
        layoutParams = LinearLayout.LayoutParams((1 * density).roundToInt().coerceAtLeast(1), ViewGroup.LayoutParams.MATCH_PARENT)
    }
    private val tabsRow = LinearLayout(themed).apply {
        orientation = LinearLayout.HORIZONTAL
        background = roundedDrawable(Color.TRANSPARENT, borderColor, cornerDp = if (eInk) 4f else 20f, strokeDp = if (eInk) 1.5f else 1f)
        val pad = (2 * density).roundToInt()
        setPadding(pad, pad, pad, pad)
        addView(boundariesTab, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        addView(tabDivider)
        addView(textTab, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
    }
    private val tabsWrapper = FrameLayout(themed).apply {
        setPadding(0, 0, 0, (12 * density).roundToInt())
        addView(tabsRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    // Phase 1: Bounded scrollable preview + pinned Start / End controls
    private val previewText = TextView(themed).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
        setLineSpacing(0f, 1.32f)
        setTextColor(ink)
        textDirection = if (rtlSentence) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_FIRST_STRONG
        val pad = (14 * density).roundToInt()
        setPadding(pad, pad, pad, pad)
        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setOnTouchListener(SegmentTapTouchListener())
    }

    private val previewScroll = ScrollView(themed).apply {
        isFillViewport = false
        isVerticalScrollBarEnabled = true
        background = roundedDrawable(wellBg, borderColor, cornerDp = if (eInk) 4f else 14f, strokeDp = if (eInk) 1.5f else 1f)
        addView(previewText)
    }

    private val expandStartButton = stepperHalfButton("+", themed.getString(R.string.overlay_sentence_expand_start)) {
        val before = state.session.canExpandStartOrLoad
        if (state.session.expandStartOrLoad()) {
            render()
            scrollPreviewTo(focusEnd = false)
        } else if (state.session.canExpandStartOrLoad != before) {
            render()
        }
    }
    private val shrinkStartButton = stepperHalfButton("−", themed.getString(R.string.overlay_sentence_shrink_start)) {
        if (state.session.shrinkStart()) {
            render()
            scrollPreviewTo(focusEnd = false)
        }
    }
    private val shrinkEndButton = stepperHalfButton("−", themed.getString(R.string.overlay_sentence_shrink_end)) {
        if (state.session.shrinkEnd()) {
            render()
            scrollPreviewTo(focusEnd = true)
        }
    }
    private val expandEndButton = stepperHalfButton("+", themed.getString(R.string.overlay_sentence_expand_end)) {
        val before = state.session.canExpandEndOrLoad
        if (state.session.expandEndOrLoad()) {
            render()
            scrollPreviewTo(focusEnd = true)
        } else if (state.session.canExpandEndOrLoad != before) {
            render()
        }
    }

    private val boundaryControlsRow = LinearLayout(themed).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = if (rtlSentence) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, (12 * density).roundToInt(), 0, (2 * density).roundToInt())
        addView(
            stepperGroup(themed.getString(R.string.audio_editor_start), expandStartButton, shrinkStartButton),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        addView(spacerDp(12))
        addView(
            stepperGroup(themed.getString(R.string.audio_editor_end), shrinkEndButton, expandEndButton),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
    }

    private val boundariesNotice = TextView(themed).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setTextColor(errorColor)
        visibility = View.GONE
        setPadding(0, (6 * density).roundToInt(), 0, 0)
    }

    private val boundariesFooterBlock = LinearLayout(themed).apply {
        orientation = LinearLayout.VERTICAL
        addView(boundaryControlsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(boundariesNotice, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private val boundariesContainer = BoundedSectionLayout(themed, previewScroll, boundariesFooterBlock)

    // Phase 2: Native internally-scrollable EditText + pinned notice
    internal val manualEditText = PlainPasteEditText(themed).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
        setLineSpacing(0f, 1.25f)
        setTextColor(ink)
        setHintTextColor(muted)
        gravity = Gravity.TOP or Gravity.START
        minLines = 1
        isVerticalScrollBarEnabled = true
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        textDirection = if (rtlSentence) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_FIRST_STRONG
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val cfg = themed.resources.configuration
        val allowNoExtract = cfg.orientation != Configuration.ORIENTATION_LANDSCAPE && cfg.screenHeightDp >= 480
        imeOptions = (if (allowNoExtract) EditorInfo.IME_FLAG_NO_EXTRACT_UI else 0) or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0
        val pad = (14 * density).roundToInt()
        setPadding(pad, pad, pad, pad)
        background = roundedDrawable(wellBg, accent, cornerDp = if (eInk) 4f else 14f, strokeDp = if (eInk) 1.5f else 1.5f)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (updatingEditText || s == null) return
                stripRichSpans(s)
                state.updateManualText(s.toString())
                renderValidationAndFooter()
            }
        })
    }

    private val manualNotice = TextView(themed).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setPadding(0, (8 * density).roundToInt(), 0, 0)
        visibility = View.GONE
    }

    private val manualContainer = BoundedSectionLayout(themed, manualEditText, manualNotice)

    // Inline confirmation view
    private val confirmTitle = TextView(themed).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
        setTextColor(ink)
        typeface = Typeface.DEFAULT_BOLD
    }
    private val confirmMessage = TextView(themed).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(muted)
        setPadding(0, (8 * density).roundToInt(), 0, (16 * density).roundToInt())
    }
    private val confirmKeepButton = textActionButton(themed.getString(R.string.audio_editor_keep_editing), ink) {
        confirmMode = null
        render()
        if (state.phase == SentenceEditorState.Phase.MANUAL) focusManualInput()
    }
    private val confirmProceedButton = filledButton(themed.getString(R.string.overlay_sentence_discard_confirm)) {
        val mode = confirmMode
        confirmMode = null
        when (mode) {
            ConfirmMode.DISCARD_SESSION -> onCancel()
            ConfirmMode.BACK_TO_BOUNDARIES -> switchBackToBoundaries()
            ConfirmMode.RESET_TO_AUTO -> performResetToAuto()
            null -> Unit
        }
    }
    private val confirmTextScroll = ScrollView(themed).apply {
        isFillViewport = false
        val inner = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            addView(confirmTitle)
            addView(confirmMessage)
        }
        addView(inner, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    private val confirmButtonsRow = TrailingButtonsRow(
        themed,
        confirmKeepButton,
        confirmProceedButton,
        (8 * density).roundToInt(),
    )
    private val confirmContainer = BoundedSectionLayout(themed, confirmTextScroll, confirmButtonsRow).apply {
        visibility = View.GONE
    }

    private val bodyHost = FrameLayout(themed).apply {
        addView(boundariesContainer, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(manualContainer, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(confirmContainer, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    // Pinned footer
    private val cancelButton = textActionButton(themed.getString(R.string.overlay_sentence_cancel), ink) {
        requestCancel()
    }
    private val doneButton = filledButton(themed.getString(R.string.overlay_sentence_done)) {
        val result = state.commitResult()
        if (result !is SentenceEditorState.CommitResult.Invalid) {
            hideKeyboard()
            onCommit(result)
        }
    }
    private val footerRow = TrailingButtonsRow(
        themed,
        cancelButton,
        doneButton,
        (8 * density).roundToInt(),
    ).apply {
        setPadding(0, (12 * density).roundToInt(), 0, 0)
    }

    private val card = DialogCardLayout(themed, headerRow, tabsWrapper, bodyHost, footerRow).apply {
        val hPad = (20 * density).roundToInt()
        setPadding(hPad, (16 * density).roundToInt(), hPad, (14 * density).roundToInt())
        background = roundedDrawable(surface, borderColor, cornerDp = if (eInk) 4f else 22f, strokeDp = if (eInk) 2f else 1f)
        if (!eInk) elevation = 12 * density
        isClickable = true
        addView(headerRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(tabsWrapper, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(bodyHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(footerRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    init {
        setBackgroundColor(
            when {
                eInk -> Color.TRANSPARENT
                dark -> Color.argb(0x4D, 0, 0, 0)
                else -> Color.argb(0x33, 0, 0, 0)
            },
        )
        setPadding(outerMargin, outerMargin, outerMargin, outerMargin)
        addView(card, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        setOnApplyWindowInsetsListener { _, insets ->
            applyWindowInsets(insets)
            insets
        }
        render()
    }

    fun onShown() {
        requestApplyInsets()
        if (state.phase == SentenceEditorState.Phase.MANUAL) {
            focusManualInput()
        } else {
            scrollPreviewTo(focusEnd = false)
        }
    }

    @Suppress("DEPRECATION")
    private fun applyWindowInsets(insets: WindowInsets) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val combined = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
            )
            setPadding(
                outerMargin + combined.left,
                outerMargin + combined.top,
                outerMargin + combined.right,
                outerMargin + combined.bottom,
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val cutout = insets.displayCutout
            setPadding(
                outerMargin + maxOf(insets.systemWindowInsetLeft, cutout?.safeInsetLeft ?: 0),
                outerMargin + maxOf(insets.systemWindowInsetTop, cutout?.safeInsetTop ?: 0),
                outerMargin + maxOf(insets.systemWindowInsetRight, cutout?.safeInsetRight ?: 0),
                outerMargin + maxOf(insets.systemWindowInsetBottom, cutout?.safeInsetBottom ?: 0),
            )
        } else {
            setPadding(
                outerMargin + insets.systemWindowInsetLeft,
                outerMargin + insets.systemWindowInsetTop,
                outerMargin + insets.systemWindowInsetRight,
                outerMargin + insets.systemWindowInsetBottom,
            )
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                card.getHitRect(cardRect)
                outsideDown = !cardRect.contains(event.x.roundToInt(), event.y.roundToInt())
                return outsideDown
            }
            MotionEvent.ACTION_CANCEL -> {
                outsideDown = false
                return false
            }
            MotionEvent.ACTION_UP -> {
                val tappedOutside = outsideDown
                outsideDown = false
                if (tappedOutside) {
                    card.getHitRect(cardRect)
                    if (!cardRect.contains(event.x.roundToInt(), event.y.roundToInt())) {
                        handleOutsideTap()
                        return true
                    }
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleOutsideTap() {
        if (confirmMode != null) return
        requestCancel()
    }

    fun handleBackPress() {
        if (confirmMode != null) {
            confirmMode = null
            render()
            if (state.phase == SentenceEditorState.Phase.MANUAL) focusManualInput()
            return
        }
        if (state.phase == SentenceEditorState.Phase.MANUAL && isImeVisible()) {
            if (hideKeyboard()) return
        }
        requestCancel()
    }

    private fun isImeVisible(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        }
        return paddingBottom > outerMargin + (100 * density).roundToInt()
    }

    fun hideKeyboard(): Boolean {
        val token = manualEditText.windowToken ?: windowToken ?: return false
        return imm?.hideSoftInputFromWindow(token, 0) == true
    }

    private fun requestCancel() {
        if (!state.isDirty) {
            hideKeyboard()
            onCancel()
            return
        }
        hideKeyboard()
        confirmMode = ConfirmMode.DISCARD_SESSION
        render()
    }

    private var pendingPreDrawScroll: ViewTreeObserver.OnPreDrawListener? = null
    private var pendingLayoutScroll: View.OnLayoutChangeListener? = null

    private fun clearPendingPreDrawScroll() {
        val preDraw = pendingPreDrawScroll
        if (preDraw != null) {
            pendingPreDrawScroll = null
            if (previewText.viewTreeObserver.isAlive) {
                previewText.viewTreeObserver.removeOnPreDrawListener(preDraw)
            }
        }
        val layoutListener = pendingLayoutScroll
        if (layoutListener != null) {
            pendingLayoutScroll = null
            previewScroll.removeOnLayoutChangeListener(layoutListener)
        }
    }

    override fun onDetachedFromWindow() {
        clearPendingPreDrawScroll()
        super.onDetachedFromWindow()
    }

    private fun switchBackToBoundaries() {
        hideKeyboard()
        manualEditText.clearFocus()
        state.backToBoundaries()
        render()
        scrollPreviewTo(focusEnd = false)
    }

    private fun performResetToAuto() {
        hideKeyboard()
        manualEditText.clearFocus()
        state.resetToAuto()
        render()
        scrollPreviewTo(focusEnd = false)
    }

    private fun scrollPreviewTo(focusEnd: Boolean) {
        clearPendingPreDrawScroll()
        fun applyScroll(): Boolean {
            val layout = previewText.layout ?: return false
            val viewH = previewScroll.height
            if (viewH <= 0) return false
            val len = previewText.text?.length ?: 0
            if (len == 0) return true
            val rawOffset = if (focusEnd) (selectedCharEnd - 1).coerceAtLeast(selectedCharStart) else selectedCharStart
            val offset = rawOffset.coerceIn(0, len - 1)
            val line = layout.getLineForOffset(offset)
            val top = previewText.totalPaddingTop + layout.getLineTop(line)
            val bottom = previewText.totalPaddingTop + layout.getLineBottom(line)
            val curY = previewScroll.scrollY
            val pad = (16 * density).roundToInt()
            when {
                top - pad < curY -> previewScroll.scrollTo(0, (top - pad).coerceAtLeast(0))
                bottom + pad > curY + viewH -> previewScroll.scrollTo(0, (bottom + pad - viewH).coerceAtLeast(0))
            }
            return true
        }
        if (!previewText.isLayoutRequested && !previewScroll.isLayoutRequested && applyScroll()) return
        val vto = previewText.viewTreeObserver
        if (!vto.isAlive) return
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (previewText.viewTreeObserver.isAlive) {
                    previewText.viewTreeObserver.removeOnPreDrawListener(this)
                }
                if (pendingPreDrawScroll === this) pendingPreDrawScroll = null
                if (!applyScroll() && boundariesContainer.visibility == View.VISIBLE) {
                    val layoutRetry = object : View.OnLayoutChangeListener {
                        override fun onLayoutChange(
                            v: View,
                            left: Int,
                            top: Int,
                            right: Int,
                            bottom: Int,
                            oldLeft: Int,
                            oldTop: Int,
                            oldRight: Int,
                            oldBottom: Int,
                        ) {
                            if (bottom - top <= 0) return
                            previewScroll.removeOnLayoutChangeListener(this)
                            if (pendingLayoutScroll === this) pendingLayoutScroll = null
                            applyScroll()
                        }
                    }
                    pendingLayoutScroll = layoutRetry
                    previewScroll.addOnLayoutChangeListener(layoutRetry)
                }
                return true
            }
        }
        pendingPreDrawScroll = listener
        vto.addOnPreDrawListener(listener)
    }

    private fun focusManualInput() {
        post {
            if (!isAttachedToWindow || state.phase != SentenceEditorState.Phase.MANUAL || confirmMode != null) return@post
            manualEditText.requestFocus()
            manualEditText.setSelection(manualEditText.text?.length ?: 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                manualEditText.windowInsetsController?.show(WindowInsets.Type.ime())
            } else {
                imm?.showSoftInput(manualEditText, 0)
            }
        }
    }

    private fun render() {
        val confirming = confirmMode != null
        tabsWrapper.visibility = if (confirming) View.GONE else View.VISIBLE
        boundariesContainer.visibility = if (!confirming && state.phase == SentenceEditorState.Phase.BOUNDARIES) View.VISIBLE else View.GONE
        manualContainer.visibility = if (!confirming && state.phase == SentenceEditorState.Phase.MANUAL) View.VISIBLE else View.GONE
        confirmContainer.visibility = if (confirming) View.VISIBLE else View.GONE
        footerRow.visibility = if (confirming) View.GONE else View.VISIBLE
        resetHeaderButton.visibility = if (confirming) View.GONE else View.VISIBLE

        if (confirming) {
            when (confirmMode) {
                ConfirmMode.DISCARD_SESSION -> {
                    confirmTitle.text = themed.getString(R.string.overlay_sentence_discard_title)
                    confirmMessage.text = themed.getString(R.string.overlay_sentence_discard_message)
                    confirmProceedButton.text = themed.getString(R.string.overlay_sentence_discard_confirm)
                }
                ConfirmMode.BACK_TO_BOUNDARIES -> {
                    confirmTitle.text = themed.getString(R.string.overlay_sentence_back_to_boundaries_title)
                    confirmMessage.text = themed.getString(R.string.overlay_sentence_back_to_boundaries_message)
                    confirmProceedButton.text = themed.getString(R.string.overlay_sentence_discard_confirm)
                }
                ConfirmMode.RESET_TO_AUTO -> {
                    confirmTitle.text = themed.getString(R.string.overlay_sentence_back_to_boundaries_title)
                    confirmMessage.text = themed.getString(R.string.overlay_sentence_discard_message)
                    confirmProceedButton.text = themed.getString(R.string.overlay_sentence_reset)
                }
                null -> Unit
            }
            counterView.visibility = View.GONE
            return
        }

        val inBoundaries = state.phase == SentenceEditorState.Phase.BOUNDARIES
        styleTab(boundariesTab, active = inBoundaries, label = themed.getString(R.string.overlay_sentence_tab_boundaries), isStart = true)
        styleTab(textTab, active = !inBoundaries, label = themed.getString(R.string.overlay_sentence_tab_text), isStart = false)
        setButtonEnabled(resetHeaderButton, state.canReset)

        if (inBoundaries) {
            renderPhase1()
        } else {
            renderPhase2()
        }
        renderValidationAndFooter()
    }

    private fun renderPhase1() {
        val session = state.session
        previewText.text = buildContextPreview()
        setButtonEnabled(expandStartButton, session.canExpandStartOrLoad)
        setButtonEnabled(shrinkStartButton, session.canShrinkStart)
        setButtonEnabled(shrinkEndButton, session.canShrinkEnd)
        setButtonEnabled(expandEndButton, session.canExpandEndOrLoad)
    }

    private fun renderPhase2() {
        if (manualEditText.text?.toString() != state.manualText) {
            updatingEditText = true
            manualEditText.setText(state.manualText)
            manualEditText.setSelection(state.manualText.length)
            updatingEditText = false
        }
    }

    private fun renderValidationAndFooter() {
        if (confirmMode != null) return
        val check = state.validation()
        val showCounter = check.charCount >= COUNTER_THRESHOLD || check.isTooLong
        counterView.visibility = if (showCounter) View.VISIBLE else View.GONE
        if (showCounter) {
            counterView.text = "${check.charCount} / ${SentenceSegments.MAX_SENTENCE_CHARS}"
            counterView.setTextColor(if (check.isTooLong) errorColor else muted)
        }
        if (state.phase == SentenceEditorState.Phase.BOUNDARIES) {
            if (check.isTooLong) {
                boundariesNotice.text = themed.getString(R.string.overlay_sentence_too_long, SentenceSegments.MAX_SENTENCE_CHARS)
                boundariesNotice.visibility = View.VISIBLE
            } else {
                boundariesNotice.visibility = View.GONE
            }
        } else {
            when {
                check.isTooLong -> {
                    manualNotice.text = themed.getString(R.string.overlay_sentence_too_long, SentenceSegments.MAX_SENTENCE_CHARS)
                    manualNotice.setTextColor(errorColor)
                    manualNotice.visibility = View.VISIBLE
                }
                check.wordMissing -> {
                    manualNotice.text = themed.getString(R.string.overlay_sentence_word_missing)
                    manualNotice.setTextColor(warnColor)
                    manualNotice.visibility = View.VISIBLE
                }
                else -> {
                    manualNotice.visibility = View.GONE
                }
            }
        }
        setButtonEnabled(doneButton, check.canDone)
    }

    /**
     * Renders multi-paragraph context with clean newline breaks (no inline `↵` clutter), accent highlight on the
     * selected span, bold+underline on the looked-up word, and clickable segment ranges for direct tapping.
     */
    private fun buildContextPreview(): CharSequence {
        val session = state.session
        val segments = session.segments
        val sb = SpannableStringBuilder()
        val ranges = ArrayList<SegmentRange>(segments.size)
        val selStart = session.selectedStartSeg
        val selEnd = session.selectedEndSeg
        val paragraphByIndex = session.allParagraphs.associate { it.paragraphIndex to it.text }
        var wordHighlighted = false

        for (i in segments.indices) {
            val seg = segments[i]
            val selected = i in selStart..selEnd
            if (i > 0) {
                val prev = segments[i - 1]
                if (seg.isParagraphStart) {
                    sb.append("\n")
                } else if (prev.paragraphIndex == seg.paragraphIndex) {
                    val gap = paragraphByIndex[seg.paragraphIndex].orEmpty().substring(prev.endOffset, seg.startOffset)
                    val gapStart = sb.length
                    sb.append(gap)
                    val bothSelected = selected && (i - 1) in selStart..selEnd
                    if (bothSelected) {
                        sb.setSpan(BackgroundColorSpan(highlightBg), gapStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(ForegroundColorSpan(ink), gapStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    } else {
                        sb.setSpan(ForegroundColorSpan(muted), gapStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                } else {
                    sb.append(" ")
                }
            }
            val pText = paragraphByIndex[seg.paragraphIndex].orEmpty()
            val piece = pText.substring(seg.startOffset, seg.endOffset)
            val pieceStart = sb.length
            sb.append(piece)
            val pieceEnd = sb.length
            ranges += SegmentRange(pieceStart, pieceEnd, i)

            if (selected) {
                if (i == selStart) selectedCharStart = pieceStart
                if (i == selEnd) selectedCharEnd = pieceEnd
                sb.setSpan(BackgroundColorSpan(highlightBg), pieceStart, pieceEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(ForegroundColorSpan(ink), pieceStart, pieceEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (!wordHighlighted && seg.paragraphIndex == session.targetParagraphIndex &&
                    session.extracted.wordStart >= seg.startOffset && session.extracted.wordEnd <= seg.endOffset
                ) {
                    val wStart = pieceStart + (session.extracted.wordStart - seg.startOffset)
                    val wEnd = pieceStart + (session.extracted.wordEnd - seg.startOffset)
                    if (wStart < wEnd) {
                        sb.setSpan(StyleSpan(Typeface.BOLD), wStart, wEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(UnderlineSpan(), wStart, wEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        wordHighlighted = true
                    }
                }
            } else {
                sb.setSpan(ForegroundColorSpan(muted), pieceStart, pieceEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        segmentCharRanges = ranges
        return sb
    }

    /** Handles direct segment taps inside [previewText] without interfering with vertical [ScrollView] drags. */
    private inner class SegmentTapTouchListener : OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var dragged = false

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    dragged = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (hypot(event.x - downX, event.y - downY) > touchSlop) dragged = true
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragged = true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        val tv = v as TextView
                        val layout = tv.layout ?: return true
                        val x = event.x - tv.totalPaddingLeft + tv.scrollX
                        val y = event.y - tv.totalPaddingTop + tv.scrollY
                        if (y >= 0f && y <= layout.height) {
                            val line = layout.getLineForVertical(y.toInt())
                            if (x in layout.getLineLeft(line)..layout.getLineRight(line)) {
                                val offset = layout.getOffsetForHorizontal(line, x)
                                val hit = segmentCharRanges.firstOrNull { offset in it.start until it.end }
                                    ?: segmentCharRanges.firstOrNull { offset == it.end && it.end > it.start }
                                if (hit != null && state.session.toggleSegment(hit.segIndex)) {
                                    render()
                                }
                            }
                        }
                    }
                    return true
                }
            }
            return false
        }
    }

    private fun segmentedTabButton(label: String, onClick: () -> Unit): Button =
        Button(themed, null, 0).apply {
            text = label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            minHeight = (38 * density).roundToInt()
            minimumHeight = minHeight
            minWidth = 0
            minimumWidth = 0
            val hPad = (10 * density).roundToInt()
            val vPad = (8 * density).roundToInt()
            setPadding(hPad, vPad, hPad, vPad)
            setOnClickListener { onClick() }
        }

    private fun styleTab(button: Button, active: Boolean, label: String, isStart: Boolean) {
        button.text = if (active) "✓  $label" else label
        button.setTextColor(if (active) tabActiveInk else muted)
        button.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        val r = (if (eInk) 3f else 18f) * density
        val roundLeft = isStart xor rtlUi
        val radii = if (roundLeft) {
            floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
        } else {
            floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
        }
        button.background = GradientDrawable().apply {
            setColor(if (active) tabActiveBg else Color.TRANSPARENT)
            cornerRadii = radii
        }
    }

    private fun stepperGroup(label: String, first: Button, second: Button): LinearLayout =
        LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(
                TextView(themed).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(muted)
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, (4 * density).roundToInt())
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            val pair = LinearLayout(themed).apply {
                orientation = LinearLayout.HORIZONTAL
                background = roundedDrawable(controlBg, borderColor, cornerDp = if (eInk) 4f else 12f, strokeDp = if (eInk) 1.5f else 1f)
                addView(first, LinearLayout.LayoutParams(0, (42 * density).roundToInt(), 1f))
                addView(
                    VerticalDividerView(themed, (1 * density).roundToInt().coerceAtLeast(1)).apply {
                        setBackgroundColor(borderColor)
                        layoutParams = LinearLayout.LayoutParams((1 * density).roundToInt().coerceAtLeast(1), ViewGroup.LayoutParams.MATCH_PARENT)
                    },
                )
                addView(second, LinearLayout.LayoutParams(0, (42 * density).roundToInt(), 1f))
            }
            addView(pair, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

    private fun stepperHalfButton(symbol: String, description: String, onClick: () -> Unit): Button =
        Button(themed, null, 0).apply {
            text = symbol
            contentDescription = description
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(0, 0, 0, 0)
            background = null
            setOnClickListener { onClick() }
        }

    private fun textActionButton(label: String, color: Int, onClick: () -> Unit): Button =
        Button(themed, null, android.R.attr.borderlessButtonStyle).apply {
            text = label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(color)
            minHeight = (44 * density).roundToInt()
            minimumHeight = minHeight
            minWidth = 0
            minimumWidth = 0
            val hPad = (12 * density).roundToInt()
            val vPad = (6 * density).roundToInt()
            setPadding(hPad, vPad, hPad, vPad)
            if (eInk) background = null
            setOnClickListener { onClick() }
        }

    private fun filledButton(label: String, onClick: () -> Unit): Button =
        Button(themed, null, 0).apply {
            text = label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(onAccent)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = (44 * density).roundToInt()
            minimumHeight = minHeight
            val hPad = (20 * density).roundToInt()
            val vPad = (6 * density).roundToInt()
            setPadding(hPad, vPad, hPad, vPad)
            background = roundedDrawable(accent, Color.TRANSPARENT, cornerDp = if (eInk) 4f else 22f, strokeDp = 0f)
            setOnClickListener { onClick() }
        }

    private fun setButtonEnabled(button: Button, enabled: Boolean) {
        button.isEnabled = enabled
        button.alpha = if (enabled) 1f else 0.30f
    }

    private fun roundedDrawable(fill: Int, stroke: Int, cornerDp: Float, strokeDp: Float) =
        GradientDrawable().apply {
            setColor(fill)
            if (strokeDp > 0f && stroke != Color.TRANSPARENT) {
                setStroke((strokeDp * density).roundToInt().coerceAtLeast(1), stroke)
            }
            cornerRadius = cornerDp * density
        }

    private fun spacerDp(dp: Int) = View(themed).apply {
        layoutParams = LinearLayout.LayoutParams((dp * density).roundToInt(), 1)
    }

    /**
     * Vertical pair where [pinnedBottom] always receives its full desired height and [scrollableTop] receives the
     * remaining space up to `AT_MOST`, keeping controls/notices pinned while only the text view scrolls.
     */
    /**
     * Trailing-aligned pair of action buttons that gives [primaryButton] its needed width first
     * and constrains [secondaryButton] to the remaining width so long labels wrap instead of
     * pushing [primaryButton] off-screen.
     */
    private class TrailingButtonsRow(
        context: Context,
        private val secondaryButton: View,
        private val primaryButton: View,
        private val gapPx: Int,
    ) : ViewGroup(context) {
        init {
            addView(secondaryButton)
            addView(primaryButton)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val widthMode = MeasureSpec.getMode(widthMeasureSpec)
            val widthSize = MeasureSpec.getSize(widthMeasureSpec)
            val availW = if (widthMode == MeasureSpec.UNSPECIFIED) {
                Int.MAX_VALUE
            } else {
                (widthSize - paddingLeft - paddingRight).coerceAtLeast(0)
            }
            val heightMode = MeasureSpec.getMode(heightMeasureSpec)
            val heightSize = MeasureSpec.getSize(heightMeasureSpec)
            val childHSpec = if (heightMode == MeasureSpec.UNSPECIFIED) {
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            } else {
                MeasureSpec.makeMeasureSpec((heightSize - paddingTop - paddingBottom).coerceAtLeast(0), MeasureSpec.AT_MOST)
            }
            val primaryWSpec = if (availW == Int.MAX_VALUE) {
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            } else {
                MeasureSpec.makeMeasureSpec(availW, MeasureSpec.AT_MOST)
            }
            primaryButton.measure(primaryWSpec, childHSpec)

            val remW = if (availW == Int.MAX_VALUE) {
                Int.MAX_VALUE
            } else {
                (availW - primaryButton.measuredWidth - gapPx).coerceAtLeast(0)
            }
            val secondaryWSpec = if (remW == Int.MAX_VALUE) {
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            } else {
                MeasureSpec.makeMeasureSpec(remW, MeasureSpec.AT_MOST)
            }
            secondaryButton.measure(secondaryWSpec, childHSpec)

            val contentW = secondaryButton.measuredWidth + gapPx + primaryButton.measuredWidth
            val contentH = maxOf(secondaryButton.measuredHeight, primaryButton.measuredHeight)
            setMeasuredDimension(
                resolveSize(paddingLeft + paddingRight + contentW, widthMeasureSpec),
                resolveSize(paddingTop + paddingBottom + contentH, heightMeasureSpec),
            )
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val top = paddingTop
            val contentH = (b - t - paddingTop - paddingBottom).coerceAtLeast(0)
            val pTop = top + (contentH - primaryButton.measuredHeight) / 2
            val sTop = top + (contentH - secondaryButton.measuredHeight) / 2
            if (layoutDirection == LAYOUT_DIRECTION_RTL) {
                val pLeft = paddingLeft
                val pRight = pLeft + primaryButton.measuredWidth
                primaryButton.layout(pLeft, pTop, pRight, pTop + primaryButton.measuredHeight)
                val sLeft = pRight + gapPx
                secondaryButton.layout(sLeft, sTop, sLeft + secondaryButton.measuredWidth, sTop + secondaryButton.measuredHeight)
            } else {
                val pRight = r - l - paddingRight
                val pLeft = pRight - primaryButton.measuredWidth
                primaryButton.layout(pLeft, pTop, pRight, pTop + primaryButton.measuredHeight)
                val sRight = pLeft - gapPx
                secondaryButton.layout(sRight - secondaryButton.measuredWidth, sTop, sRight, sTop + secondaryButton.measuredHeight)
            }
        }
    }

    private class BoundedSectionLayout(
        context: Context,
        private val scrollableTop: View,
        private val pinnedBottom: View,
    ) : LinearLayout(context) {
        init {
            orientation = VERTICAL
            addView(scrollableTop, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(pinnedBottom, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun measurePinnedBottomHeight(widthMeasureSpec: Int, maxHeightPx: Int): Int {
            if (pinnedBottom.visibility == View.GONE) return 0
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val innerW = (w - paddingLeft - paddingRight).coerceAtLeast(0)
            val innerMaxH = (maxHeightPx - paddingTop - paddingBottom).coerceAtLeast(0)
            pinnedBottom.measure(
                MeasureSpec.makeMeasureSpec(innerW, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(innerMaxH, MeasureSpec.AT_MOST),
            )
            return pinnedBottom.measuredHeight
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val innerW = (w - paddingLeft - paddingRight).coerceAtLeast(0)
            val childW = MeasureSpec.makeMeasureSpec(innerW, MeasureSpec.EXACTLY)
            val maxH = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                Int.MAX_VALUE
            } else {
                MeasureSpec.getSize(heightMeasureSpec)
            }
            val innerMaxH = (maxH - paddingTop - paddingBottom).coerceAtLeast(0)

            val bottomH = if (pinnedBottom.visibility == View.GONE) {
                0
            } else {
                pinnedBottom.measure(childW, MeasureSpec.makeMeasureSpec(innerMaxH, MeasureSpec.AT_MOST))
                pinnedBottom.measuredHeight
            }
            val topBudget = (innerMaxH - bottomH).coerceAtLeast(0)
            scrollableTop.measure(childW, MeasureSpec.makeMeasureSpec(topBudget, MeasureSpec.AT_MOST))
            if (scrollableTop is EditText) {
                val desiredMin = (84 * resources.displayMetrics.density).roundToInt()
                if (topBudget >= desiredMin && scrollableTop.measuredHeight < desiredMin) {
                    scrollableTop.measure(childW, MeasureSpec.makeMeasureSpec(desiredMin, MeasureSpec.EXACTLY))
                }
            }
            val totalH = paddingTop + paddingBottom + scrollableTop.measuredHeight + bottomH
            setMeasuredDimension(w, min(maxH, totalH))
        }
    }

    /**
     * Wraps tightly to content when short, caps width to 440dp, and bounds [bodyView] between pinned header/tabs and
     * footer when tall or when the soft keyboard shrinks available height. In tight vertical viewports (e.g. landscape
     * with soft keyboard open), preserves [footerView] and a usable scrollable [bodyView] area by collapsing
     * non-essential chrome first so the preview/input and Cancel/Done actions never clip.
     */
    private inner class DialogCardLayout(
        context: Context,
        private val headerView: ViewGroup,
        private val tabsView: ViewGroup,
        private val bodyView: View,
        private val footerView: View,
    ) : LinearLayout(context) {
        init {
            orientation = VERTICAL
            clipChildren = true
            clipToPadding = true
        }

        private fun setChromeCollapsed(v: ViewGroup, collapsed: Boolean) {
            val focusMode = if (collapsed) FOCUS_BLOCK_DESCENDANTS else FOCUS_BEFORE_DESCENDANTS
            if (v.descendantFocusability != focusMode) v.descendantFocusability = focusMode
            val a11yMode = if (collapsed) {
                IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            } else {
                IMPORTANT_FOR_ACCESSIBILITY_AUTO
            }
            if (v.importantForAccessibility != a11yMode) v.importantForAccessibility = a11yMode
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxWidthPx = (440 * density).roundToInt()
            val availW = MeasureSpec.getSize(widthMeasureSpec)
            val cardW = min(availW, maxWidthPx).coerceAtLeast(1)
            val innerW = (cardW - paddingLeft - paddingRight).coerceAtLeast(0)
            val childWidthSpec = MeasureSpec.makeMeasureSpec(innerW, MeasureSpec.EXACTLY)

            val heightMode = MeasureSpec.getMode(heightMeasureSpec)
            val maxH = if (heightMode == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else MeasureSpec.getSize(heightMeasureSpec)
            val innerMaxH = (maxH - paddingTop - paddingBottom).coerceAtLeast(0)
            val zeroHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY)

            var remaining = innerMaxH
            fun measureEssential(v: View): Int {
                if (v.visibility == View.GONE) return 0
                v.measure(childWidthSpec, MeasureSpec.makeMeasureSpec(remaining, MeasureSpec.AT_MOST))
                remaining = (remaining - v.measuredHeight).coerceAtLeast(0)
                return v.measuredHeight
            }

            // Always reserve the pinned footer first so Cancel/Done are never clipped.
            val footerH = measureEssential(footerView)

            val activeSection = (bodyView as? ViewGroup)?.let { group ->
                (0 until group.childCount)
                    .map { group.getChildAt(it) }
                    .firstOrNull { it.visibility == View.VISIBLE && it is BoundedSectionLayout } as? BoundedSectionLayout
            }
            val pinnedBottomH = activeSection?.measurePinnedBottomHeight(childWidthSpec, remaining) ?: 0
            val minBodyPx = pinnedBottomH + (68 * density).roundToInt()

            fun measureOptionalChrome(v: ViewGroup, onCollapsed: ((Boolean) -> Unit)? = null): Int {
                if (v.visibility == View.GONE) {
                    setChromeCollapsed(v, false)
                    onCollapsed?.invoke(false)
                    return 0
                }
                v.measure(childWidthSpec, MeasureSpec.makeMeasureSpec(remaining, MeasureSpec.AT_MOST))
                if (bodyView.visibility != View.GONE && remaining - v.measuredHeight < minBodyPx) {
                    setChromeCollapsed(v, true)
                    onCollapsed?.invoke(true)
                    v.measure(childWidthSpec, zeroHeightSpec)
                    return 0
                }
                setChromeCollapsed(v, false)
                onCollapsed?.invoke(false)
                remaining = (remaining - v.measuredHeight).coerceAtLeast(0)
                return v.measuredHeight
            }

            // Keep tabs ahead of the title row when space is tight (e.g. landscape + IME); never keep the title alone
            // if tabs had to collapse.
            var tabsCollapsed = false
            val tabsH = measureOptionalChrome(tabsView) { tabsCollapsed = it }
            val headerH = if (tabsCollapsed) {
                if (headerView.visibility != View.GONE) {
                    setChromeCollapsed(headerView, true)
                    headerView.measure(childWidthSpec, zeroHeightSpec)
                }
                0
            } else {
                measureOptionalChrome(headerView)
            }

            bodyView.measure(childWidthSpec, MeasureSpec.makeMeasureSpec(remaining, MeasureSpec.AT_MOST))
            val bodyH = if (bodyView.visibility == View.GONE) 0 else bodyView.measuredHeight

            val desiredH = paddingTop + paddingBottom + headerH + tabsH + bodyH + footerH
            setMeasuredDimension(cardW, min(maxH, desiredH))
        }
    }

    /**
     * Hairline vertical divider that reports 0 height under `AT_MOST`/`UNSPECIFIED` so it never inflates a
     * `WRAP_CONTENT` horizontal [LinearLayout], then fills the container's uniform height during `EXACTLY` re-measure.
     */
    private class VerticalDividerView(context: Context, private val widthPx: Int) : View(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
                MeasureSpec.getSize(heightMeasureSpec)
            } else {
                suggestedMinimumHeight
            }
            setMeasuredDimension(resolveSize(widthPx, widthMeasureSpec), h)
        }
    }

    /** Multiline [EditText] that forces plain-text paste so formatted HTML never enters the editor. */
    internal class PlainPasteEditText(context: Context) : EditText(context) {
        override fun onTextContextMenuItem(id: Int): Boolean {
            if (id == android.R.id.paste) {
                return super.onTextContextMenuItem(android.R.id.pasteAsPlainText)
            }
            return super.onTextContextMenuItem(id)
        }
    }

    private companion object {
        const val COUNTER_THRESHOLD = 1_600

        /** Removes pasted styling spans while preserving IME composing spans. */
        fun stripRichSpans(editable: Editable) {
            for (span in editable.getSpans(0, editable.length, Any::class.java)) {
                if (span !is CharacterStyle && span !is ParagraphStyle) continue
                val flags = editable.getSpanFlags(span)
                if ((flags and Spanned.SPAN_COMPOSING) != 0) continue
                editable.removeSpan(span)
            }
        }
    }
}
