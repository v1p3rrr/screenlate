package com.vpr.screenlate.overlay.ui

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.vpr.screenlate.core.anki.note.SentenceSegments
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.overlay.R
import com.vpr.screenlate.overlay.sentence.SentenceEditorState
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Native focusable modal window for editing the active popup sentence in two phases:
 * Phase 1 steps segment/paragraph boundaries without opening the soft keyboard;
 * Phase 2 switches to a plain-text multiline [EditText] positioned above the keyboard.
 */
internal class SentenceEditorOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
) {
    private var active: EditorWindow? = null

    val isShowing: Boolean get() = active != null

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            dismiss()
        }
    }

    fun show(
        state: SentenceEditorState,
        primaryColor: Int,
        dark: Boolean,
        eInk: Boolean,
        onCommit: (SentenceEditorState.CommitResult) -> Unit,
        onDismiss: () -> Unit,
    ): Boolean {
        dismiss()
        val night = Configuration(context.resources.configuration).apply {
            fontScale = Settings.System.getFloat(context.contentResolver, Settings.System.FONT_SCALE, fontScale)
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (dark && !eInk) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }
        val themeRes = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> android.R.style.Theme_DeviceDefault_DayNight
            dark && !eInk -> android.R.style.Theme_DeviceDefault
            else -> android.R.style.Theme_DeviceDefault_Light
        }
        val themed = ContextThemeWrapper(context, themeRes).apply {
            applyOverrideConfiguration(night)
        }
        val params = OverlayWindows.sentenceEditorParams(keyboardInput = state.phase == SentenceEditorState.Phase.MANUAL)
        val view = EditorWindow(
            themed = themed,
            params = params,
            state = state,
            primaryColor = primaryColor,
            dark = dark,
            eInk = eInk,
            onCommit = { result ->
                if (dismiss(notifyDismiss = true)) {
                    onCommit(result)
                }
            },
            onCancel = { dismiss(notifyDismiss = true) },
            onDismissCallback = onDismiss,
        )
        if (!OverlayWindows.add(windowManager, view, params)) return false
        active = view
        ContextCompat.registerReceiver(
            context,
            screenOff,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) view.registerBack()
        view.onAttachedAndShown()
        return true
    }

    fun onWindowsChanged() {
        active?.updateLegacyInsets()
    }

    fun dismiss(notifyDismiss: Boolean = true): Boolean {
        val view = active ?: return false
        active = null
        runCatching { context.unregisterReceiver(screenOff) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) runCatching { view.unregisterBack() }
        runCatching { view.hideKeyboard() }
        runCatching { windowManager.removeView(view) }
        if (notifyDismiss) view.onDismissCallback()
        return true
    }

    private enum class ConfirmMode { DISCARD_SESSION, BACK_TO_BOUNDARIES }

    @SuppressLint("ViewConstructor")
    private inner class EditorWindow(
        private val themed: Context,
        private val params: WindowManager.LayoutParams,
        private val state: SentenceEditorState,
        primaryColor: Int,
        private val dark: Boolean,
        private val eInk: Boolean,
        private val onCommit: (SentenceEditorState.CommitResult) -> Unit,
        private val onCancel: () -> Unit,
        val onDismissCallback: () -> Unit,
    ) : FrameLayout(themed) {

        private val density = themed.resources.displayMetrics.density
        private val imm = themed.getSystemService(InputMethodManager::class.java)
        private val surface = if (eInk) Color.WHITE else if (dark) 0xFF1F1D24.toInt() else 0xFFF8F6FD.toInt()
        private val wellBg = if (eInk) Color.WHITE else if (dark) 0xFF2B2832.toInt() else 0xFFFFFFFF.toInt()
        private val ink = if (eInk) Color.BLACK else if (dark) 0xFFECE8F2.toInt() else 0xFF1D1B20.toInt()
        private val muted = if (eInk) 0xFF444444.toInt() else if (dark) 0xFFA59EB0.toInt() else 0xFF6B6475.toInt()
        private val accent = if (eInk) Color.BLACK else ColorUtils.setAlphaComponent(primaryColor, 255)
        private val onAccent = if (ColorUtils.calculateLuminance(accent) > 0.5) Color.BLACK else Color.WHITE
        private val borderColor = if (eInk) Color.BLACK else ColorUtils.setAlphaComponent(ink, 0x2E)
        private val highlightBg = if (eInk) 0xFFE0E0E0.toInt() else ColorUtils.setAlphaComponent(accent, if (dark) 0x45 else 0x26)
        private val errorColor = if (eInk) Color.BLACK else if (dark) 0xFFFF8A80.toInt() else 0xFFC62828.toInt()
        private val warnColor = if (eInk) Color.BLACK else if (dark) 0xFFFFB74D.toInt() else 0xFFB26A00.toInt()

        private val backCallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            OnBackInvokedCallback { handleBackPress() }
        } else {
            null
        }

        private var imeVisible = false
        private var receivedWindowInsets = false
        private var confirmMode: ConfirmMode? = null
        private var updatingEditText = false
        private val outerMargin = (12 * density).roundToInt()

        private val titleView = TextView(themed).apply {
            text = themed.getString(R.string.overlay_sentence_editor_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        private val counterView = TextView(themed).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(muted)
            visibility = View.GONE
        }

        // Phase 1 views
        private val loadMoreBeforeButton = subtlePillButton(R.string.overlay_sentence_load_more) {
            if (state.session.loadMoreBefore()) render()
        }
        private val previewText = TextView(themed).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setLineSpacing(0f, 1.25f)
            setTextColor(ink)
            textDirection = if (state.language.support.rightToLeft) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_FIRST_STRONG
            val pad = (12 * density).roundToInt()
            setPadding(pad, pad, pad, pad)
            background = roundedDrawable(wellBg, borderColor, cornerDp = 10f, strokeDp = if (eInk) 1.5f else 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        private val loadMoreAfterButton = subtlePillButton(R.string.overlay_sentence_load_more) {
            if (state.session.loadMoreAfter()) render()
        }

        private val rtlSentence = state.language.support.rightToLeft
        private val expandStartButton = boundaryButton(
            label = if (rtlSentence) "+ →" else "← +",
            description = themed.getString(R.string.overlay_sentence_expand_start),
        ) {
            if (state.session.expandStart()) render()
        }.apply { textDirection = View.TEXT_DIRECTION_LTR }
        private val shrinkStartButton = boundaryButton(
            label = "−",
            description = themed.getString(R.string.overlay_sentence_shrink_start),
        ) {
            if (state.session.shrinkStart()) render()
        }
        private val shrinkEndButton = boundaryButton(
            label = "−",
            description = themed.getString(R.string.overlay_sentence_shrink_end),
        ) {
            if (state.session.shrinkEnd()) render()
        }
        private val expandEndButton = boundaryButton(
            label = if (rtlSentence) "← +" else "+ →",
            description = themed.getString(R.string.overlay_sentence_expand_end),
        ) {
            if (state.session.expandEnd()) render()
        }.apply { textDirection = View.TEXT_DIRECTION_LTR }

        private val editTextLinkButton = textActionButton("✎  ${themed.getString(R.string.overlay_sentence_edit_text)}", accent) {
            state.enterManualMode()
            applyKeyboardMode(enabled = true)
            render()
            focusManualInput()
        }

        private val boundariesNotice = TextView(themed).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(errorColor)
            visibility = View.GONE
            setPadding(0, (6 * density).roundToInt(), 0, 0)
        }

        private val boundariesContainer = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            addView(loadMoreBeforeButton)
            addView(previewText)
            addView(loadMoreAfterButton)
            val controlsRow = LinearLayout(themed).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = if (rtlSentence) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (10 * density).roundToInt(), 0, (4 * density).roundToInt())
                addView(expandStartButton)
                addView(spacerDp(6))
                addView(shrinkStartButton)
                addView(View(themed).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
                addView(shrinkEndButton)
                addView(spacerDp(6))
                addView(expandEndButton)
            }
            addView(controlsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(editTextLinkButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(boundariesNotice)
        }

        // Phase 2 views
        private val manualEditText = PlainPasteEditText(themed).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(ink)
            setHintTextColor(muted)
            gravity = Gravity.TOP or Gravity.START
            minLines = 3
            isVerticalScrollBarEnabled = false
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0
            val pad = (12 * density).roundToInt()
            setPadding(pad, pad, pad, pad)
            background = roundedDrawable(wellBg, borderColor, cornerDp = 10f, strokeDp = if (eInk) 1.5f else 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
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
            setPadding(0, (6 * density).roundToInt(), 0, 0)
            visibility = View.GONE
        }

        private val backToBoundariesButton = textActionButton(
            "← ${themed.getString(R.string.overlay_sentence_back_to_boundaries)}",
            accent,
        ) {
            if (state.needsBackToBoundariesConfirmation) {
                hideKeyboard()
                confirmMode = ConfirmMode.BACK_TO_BOUNDARIES
                render()
            } else {
                switchBackToBoundaries()
            }
        }

        private val resetManualButton = textActionButton(
            "↺ ${themed.getString(R.string.overlay_sentence_reset)}",
            muted,
        ) {
            hideKeyboard()
            state.resetToAuto()
            applyKeyboardMode(enabled = false)
            render()
        }

        private val manualContainer = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            addView(manualEditText)
            addView(manualNotice)
            val secondaryRow = LinearLayout(themed).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (4 * density).roundToInt(), 0, 0)
                backToBoundariesButton.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                addView(
                    backToBoundariesButton,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(spacerDp(6))
                addView(resetManualButton)
            }
            addView(secondaryRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // Inline confirmation view (safe on AccessibilityService without Activity dialog token).
        private val confirmTitle = TextView(themed).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
        }
        private val confirmMessage = TextView(themed).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(muted)
            setPadding(0, (6 * density).roundToInt(), 0, (12 * density).roundToInt())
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
                null -> Unit
            }
        }
        private val confirmContainer = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(confirmTitle)
            addView(confirmMessage)
            val row = LinearLayout(themed).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(View(themed).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
                addView(confirmKeepButton)
                addView(spacerDp(8))
                addView(confirmProceedButton)
            }
            val rowScroll = HorizontalScrollView(themed).apply {
                isFillViewport = true
                isHorizontalScrollBarEnabled = false
                addView(row, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            addView(rowScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // Pinned footer
        private val resetPhase1Button = textActionButton(themed.getString(R.string.overlay_sentence_reset), muted) {
            state.resetToAuto()
            render()
        }
        private val cancelButton = textActionButton(themed.getString(R.string.overlay_sentence_cancel), ink) {
            requestCancel()
        }
        private val doneButton = filledButton(themed.getString(R.string.overlay_sentence_done)) {
            val result = state.commitResult()
            if (result !is SentenceEditorState.CommitResult.Invalid) {
                onCommit(result)
            }
        }
        private val footerRow = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (8 * density).roundToInt(), 0, 0)
            addView(resetPhase1Button)
            addView(View(themed).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            addView(spacerDp(6))
            addView(cancelButton)
            addView(spacerDp(6))
            addView(doneButton)
        }

        private val footerScroll = HorizontalScrollView(themed).apply {
            isFillViewport = true
            isHorizontalScrollBarEnabled = false
            addView(footerRow, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        private val scrollBody = ScrollView(themed).apply {
            isFillViewport = false
            val inner = LinearLayout(themed).apply {
                orientation = LinearLayout.VERTICAL
                addView(boundariesContainer)
                addView(manualContainer)
                addView(confirmContainer)
            }
            addView(inner, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        private val headerRow = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (10 * density).roundToInt())
            addView(titleView)
            addView(counterView)
        }

        private val card = DialogCardLayout(themed, headerRow, scrollBody, footerScroll).apply {
            val pad = (16 * density).roundToInt()
            setPadding(pad, (14 * density).roundToInt(), pad, (12 * density).roundToInt())
            background = roundedDrawable(surface, borderColor, cornerDp = if (eInk) 4f else 16f, strokeDp = if (eInk) 2f else 1f)
            if (!eInk) elevation = 8 * density
            addView(headerRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(scrollBody, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(footerScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        init {
            // Very subtle dim scrim outside the card; consumes touches without dismissing.
            setBackgroundColor(
                when {
                    eInk -> Color.TRANSPARENT
                    dark -> Color.argb(0x38, 0, 0, 0)
                    else -> Color.argb(0x28, 0, 0, 0)
                },
            )
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setPadding(outerMargin, outerMargin, outerMargin, outerMargin)

            addView(card, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

            setOnApplyWindowInsetsListener { _, insets ->
                applyWindowInsets(insets)
                insets
            }
            render()
        }

        fun onAttachedAndShown() {
            requestApplyInsets()
            updateLegacyInsets()
            if (state.phase == SentenceEditorState.Phase.MANUAL) {
                focusManualInput()
            } else {
                card.requestFocus()
            }
        }

        @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
        fun registerBack() {
            backCallback?.let {
                findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it)
            }
        }

        @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
        fun unregisterBack() {
            backCallback?.let { findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(it) }
        }

        fun hideKeyboard() {
            imm?.hideSoftInputFromWindow(manualEditText.windowToken ?: windowToken, 0)
        }

        fun updateLegacyInsets() {
            requestApplyInsets()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                rootWindowInsets?.let { applyWindowInsets(it) }
            } else if (!receivedWindowInsets) {
                val bar = WindowMetricsCompat.systemBarInsets(themed, windowManager)
                setPadding(
                    outerMargin + bar.left,
                    outerMargin + bar.top,
                    outerMargin + bar.right,
                    outerMargin + bar.bottom,
                )
            }
        }

        @Suppress("DEPRECATION")
        private fun applyWindowInsets(insets: WindowInsets) {
            receivedWindowInsets = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val combined = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
                )
                applyInsetsValues(combined, insets.isVisible(WindowInsets.Type.ime()))
            } else {
                val bottom = insets.systemWindowInsetBottom
                imeVisible = bottom > (100 * density).roundToInt()
                setPadding(
                    outerMargin + insets.systemWindowInsetLeft,
                    outerMargin + insets.systemWindowInsetTop,
                    outerMargin + insets.systemWindowInsetRight,
                    outerMargin + bottom,
                )
            }
        }

        @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
        private fun applyInsetsValues(insets: android.graphics.Insets, imeShown: Boolean) {
            imeVisible = imeShown
            setPadding(
                outerMargin + insets.left,
                outerMargin + insets.top,
                outerMargin + insets.right,
                outerMargin + insets.bottom,
            )
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                    handleBackPress()
                }
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        private fun handleBackPress() {
            if (confirmMode != null) {
                confirmMode = null
                render()
                if (state.phase == SentenceEditorState.Phase.MANUAL) focusManualInput()
                return
            }
            if (state.phase == SentenceEditorState.Phase.MANUAL && imeVisible) {
                hideKeyboard()
                return
            }
            requestCancel()
        }

        private fun requestCancel() {
            if (!state.isDirty) {
                onCancel()
                return
            }
            hideKeyboard()
            confirmMode = ConfirmMode.DISCARD_SESSION
            render()
        }

        private fun switchBackToBoundaries() {
            hideKeyboard()
            state.backToBoundaries()
            applyKeyboardMode(enabled = false)
            render()
        }

        @Suppress("DEPRECATION")
        private fun applyKeyboardMode(enabled: Boolean) {
            if (enabled) {
                params.flags = params.flags and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM.inv()
                params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
            } else {
                manualEditText.clearFocus()
                params.flags = params.flags or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
            }
            if (isAttachedToWindow) {
                runCatching { windowManager.updateViewLayout(this, params) }
            }
        }

        private fun focusManualInput() {
            post {
                if (!isAttachedToWindow || state.phase != SentenceEditorState.Phase.MANUAL || confirmMode != null) return@post
                manualEditText.requestFocus()
                manualEditText.setSelection(manualEditText.text?.length ?: 0)
                imm?.showSoftInput(manualEditText, 0)
            }
        }

        private fun render() {
            val confirming = confirmMode != null
            boundariesContainer.visibility = if (!confirming && state.phase == SentenceEditorState.Phase.BOUNDARIES) View.VISIBLE else View.GONE
            manualContainer.visibility = if (!confirming && state.phase == SentenceEditorState.Phase.MANUAL) View.VISIBLE else View.GONE
            confirmContainer.visibility = if (confirming) View.VISIBLE else View.GONE
            footerRow.visibility = if (confirming) View.GONE else View.VISIBLE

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
                    null -> Unit
                }
                counterView.visibility = View.GONE
                return
            }

            if (state.phase == SentenceEditorState.Phase.BOUNDARIES) {
                renderPhase1()
            } else {
                renderPhase2()
            }
            renderValidationAndFooter()
        }

        private fun renderPhase1() {
            val session = state.session
            loadMoreBeforeButton.visibility = if (session.canLoadMoreBefore) View.VISIBLE else View.GONE
            loadMoreAfterButton.visibility = if (session.canLoadMoreAfter) View.VISIBLE else View.GONE
            previewText.text = buildContextPreview()

            setButtonEnabled(expandStartButton, session.canExpandStart)
            setButtonEnabled(shrinkStartButton, session.canShrinkStart)
            setButtonEnabled(shrinkEndButton, session.canShrinkEnd)
            setButtonEnabled(expandEndButton, session.canExpandEnd)
            resetPhase1Button.visibility = View.VISIBLE
            setButtonEnabled(resetPhase1Button, state.canReset)
        }

        private fun renderPhase2() {
            resetPhase1Button.visibility = View.GONE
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

        /** Renders before (muted), selected (highlighted + target bold/underlined), and after (muted) with `↵` block dividers. */
        private fun buildContextPreview(): CharSequence {
            val session = state.session
            val segments = session.segments
            val sb = SpannableStringBuilder()
            val selStart = session.selectedStartSeg
            val selEnd = session.selectedEndSeg
            val paragraphByIndex = session.allParagraphs.associate { it.paragraphIndex to it.text }
            val assembled = session.assemble()

            // Before selected range
            appendSlice(sb, segments, paragraphByIndex, 0, selStart - 1, muted = true)

            // Divider before selected range if selected starts a new paragraph and there is preceding text
            if (sb.isNotEmpty() && segments[selStart].isParagraphStart) {
                appendParagraphDivider(sb)
            } else if (sb.isNotEmpty()) {
                val prevSeg = segments[selStart - 1]
                val curSeg = segments[selStart]
                val gap = if (prevSeg.paragraphIndex == curSeg.paragraphIndex) {
                    paragraphByIndex[curSeg.paragraphIndex].orEmpty().substring(prevSeg.endOffset, curSeg.startOffset)
                } else {
                    " "
                }
                appendMuted(sb, gap)
            }

            // Selected range (with subtle ↵ markers between paragraphs inside the selection)
            val selTextStart = sb.length
            var idx = selStart
            var wordHighlighted = false
            while (idx <= selEnd) {
                val pIdx = segments[idx].paragraphIndex
                var endIdx = idx
                while (endIdx + 1 <= selEnd && segments[endIdx + 1].paragraphIndex == pIdx) endIdx++
                if (idx > selStart) {
                    appendParagraphDivider(sb)
                }
                val pText = paragraphByIndex[pIdx].orEmpty()
                val sliceStart = segments[idx].startOffset
                val sliceEnd = segments[endIdx].endOffset
                val piece = pText.substring(sliceStart, sliceEnd)
                val pieceStart = sb.length
                sb.append(piece)
                val pieceEnd = sb.length
                sb.setSpan(BackgroundColorSpan(highlightBg), pieceStart, pieceEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(ForegroundColorSpan(ink), pieceStart, pieceEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (!wordHighlighted && pIdx == session.targetParagraphIndex &&
                    session.extracted.wordStart >= sliceStart && session.extracted.wordEnd <= sliceEnd
                ) {
                    val wStart = pieceStart + (session.extracted.wordStart - sliceStart)
                    val wEnd = pieceStart + (session.extracted.wordEnd - sliceStart)
                    if (wStart < wEnd) {
                        sb.setSpan(StyleSpan(Typeface.BOLD), wStart, wEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(UnderlineSpan(), wStart, wEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        wordHighlighted = true
                    }
                }
                idx = endIdx + 1
            }
            if (selTextStart == sb.length && assembled.sentence.text.isNotEmpty()) {
                sb.append(assembled.sentence.text)
            }

            // After selected range
            if (selEnd < segments.lastIndex) {
                if (segments[selEnd + 1].isParagraphStart) {
                    appendParagraphDivider(sb)
                } else {
                    val curSeg = segments[selEnd]
                    val nextSeg = segments[selEnd + 1]
                    val gap = if (curSeg.paragraphIndex == nextSeg.paragraphIndex) {
                        paragraphByIndex[curSeg.paragraphIndex].orEmpty().substring(curSeg.endOffset, nextSeg.startOffset)
                    } else {
                        " "
                    }
                    appendMuted(sb, gap)
                }
                appendSlice(sb, segments, paragraphByIndex, selEnd + 1, segments.lastIndex, muted = true)
            }
            return sb
        }

        private fun appendSlice(
            sb: SpannableStringBuilder,
            segments: List<com.vpr.screenlate.core.anki.note.SentenceSegment>,
            paragraphByIndex: Map<Int, String>,
            from: Int,
            to: Int,
            muted: Boolean,
        ) {
            if (from > to) return
            var i = from
            while (i <= to) {
                val pIdx = segments[i].paragraphIndex
                var j = i
                while (j + 1 <= to && segments[j + 1].paragraphIndex == pIdx) j++
                if (i > from) appendParagraphDivider(sb)
                val pText = paragraphByIndex[pIdx].orEmpty()
                val text = pText.substring(segments[i].startOffset, segments[j].endOffset)
                if (muted) appendMuted(sb, text) else sb.append(text)
                i = j + 1
            }
        }

        private fun appendMuted(sb: SpannableStringBuilder, text: String) {
            if (text.isEmpty()) return
            val start = sb.length
            sb.append(text)
            sb.setSpan(ForegroundColorSpan(muted), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        private fun appendParagraphDivider(sb: SpannableStringBuilder) {
            val start = sb.length
            sb.append(" ↵ ")
            sb.setSpan(ForegroundColorSpan(ColorUtils.setAlphaComponent(muted, 0xA8)), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        private fun boundaryButton(label: String, description: String, onClick: () -> Unit): Button =
            Button(themed, null, 0).apply {
                text = label
                contentDescription = description
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(ink)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minWidth = (48 * density).roundToInt()
                minimumWidth = minWidth
                minHeight = (44 * density).roundToInt()
                minimumHeight = minHeight
                val hPad = (12 * density).roundToInt()
                setPadding(hPad, 0, hPad, 0)
                background = roundedDrawable(wellBg, borderColor, cornerDp = if (eInk) 4f else 10f, strokeDp = if (eInk) 1.5f else 1f)
                setOnClickListener { onClick() }
            }

        private fun subtlePillButton(labelRes: Int, onClick: () -> Unit): Button =
            Button(themed, null, 0).apply {
                setText(labelRes)
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(accent)
                gravity = Gravity.CENTER
                minHeight = (36 * density).roundToInt()
                minimumHeight = minHeight
                val hPad = (12 * density).roundToInt()
                setPadding(hPad, (4 * density).roundToInt(), hPad, (4 * density).roundToInt())
                background = roundedDrawable(Color.TRANSPARENT, borderColor, cornerDp = if (eInk) 4f else 16f, strokeDp = 1f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = (4 * density).roundToInt()
                    bottomMargin = (4 * density).roundToInt()
                }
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
                val hPad = (10 * density).roundToInt()
                setPadding(hPad, 0, hPad, 0)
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
                val hPad = (18 * density).roundToInt()
                setPadding(hPad, 0, hPad, 0)
                background = roundedDrawable(accent, Color.TRANSPARENT, cornerDp = if (eInk) 4f else 22f, strokeDp = 0f)
                setOnClickListener { onClick() }
            }

        private fun setButtonEnabled(button: Button, enabled: Boolean) {
            button.isEnabled = enabled
            button.alpha = if (enabled) 1f else 0.35f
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
         * Wraps tightly to content when short (never stretching to fill the screen under AT_MOST), caps width to 460dp
         * within inset-adjusted bounds, and caps [bodyView] between pinned [headerView] and [footerView] when tall or
         * when the soft keyboard shrinks available height.
         */
        private inner class DialogCardLayout(
            context: Context,
            private val headerView: View,
            private val bodyView: View,
            private val footerView: View,
        ) : LinearLayout(context) {
            init {
                orientation = VERTICAL
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxWidthPx = (460 * density).roundToInt()
                val availW = MeasureSpec.getSize(widthMeasureSpec)
                val cardW = min(availW, maxWidthPx).coerceAtLeast(1)
                val innerW = (cardW - paddingLeft - paddingRight).coerceAtLeast(0)
                val childWidthSpec = MeasureSpec.makeMeasureSpec(innerW, MeasureSpec.EXACTLY)

                val heightMode = MeasureSpec.getMode(heightMeasureSpec)
                val maxH = if (heightMode == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else MeasureSpec.getSize(heightMeasureSpec)
                val innerMaxH = (maxH - paddingTop - paddingBottom).coerceAtLeast(0)

                val atMostInnerH = MeasureSpec.makeMeasureSpec(innerMaxH, MeasureSpec.AT_MOST)
                headerView.measure(childWidthSpec, atMostInnerH)
                val headerH = if (headerView.visibility == View.GONE) 0 else headerView.measuredHeight

                val afterHeader = (innerMaxH - headerH).coerceAtLeast(0)
                footerView.measure(childWidthSpec, MeasureSpec.makeMeasureSpec(afterHeader, MeasureSpec.AT_MOST))
                val footerH = if (footerView.visibility == View.GONE) 0 else footerView.measuredHeight

                val bodyMaxH = (innerMaxH - headerH - footerH).coerceAtLeast(0)
                bodyView.measure(childWidthSpec, MeasureSpec.makeMeasureSpec(bodyMaxH, MeasureSpec.AT_MOST))
                val bodyH = if (bodyView.visibility == View.GONE) 0 else bodyView.measuredHeight

                val desiredH = paddingTop + paddingBottom + headerH + bodyH + footerH
                setMeasuredDimension(cardW, min(maxH, desiredH))
            }
        }
    }

    /** Multiline [EditText] that forces plain-text paste so formatted HTML never enters the editor. */
    private class PlainPasteEditText(context: Context) : EditText(context) {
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
