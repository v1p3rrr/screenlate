package com.vpr.screenlate.overlay.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.overlay.R
import com.vpr.screenlate.overlay.anki.NoteImageSources
import com.vpr.screenlate.overlay.web.PageState
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compact draggable overlay bar shown while the user navigates to another app/window to capture a deferred
 * screenshot (or pick from gallery / paste from clipboard) for an Anki note in progress.
 */
class FloatingCaptureBar(
    private val context: Context,
    private val windowManager: WindowManager,
) {
    sealed interface Action {
        data object Capture : Action
        data object Clipboard : Action
        data object Gallery : Action
        data object WithoutPicture : Action
        data object BackToOriginal : Action
        data object Cancel : Action
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val closeMenu = BubbleMenu(context, windowManager)
    private var active: Session? = null
    private var lastX: Int? = null
    private var lastY: Int? = null

    val isVisible: Boolean get() = active != null

    /**
     * Shows the floating bar (or reveals the already attached bar after a failed capture) and suspends until the
     * user picks an [Action]. Calling [dismiss] or cancelling the coroutine removes the bar.
     */
    suspend fun awaitAction(
        word: String,
        hasOriginal: Boolean,
        dark: Boolean,
        eInk: Boolean,
    ): Action = suspendCancellableCoroutine { continuation ->
        val existing = active
        if (existing != null) {
            existing.setContinuation(continuation)
            existing.root.visibility = View.VISIBLE
            reclamp()
            continuation.invokeOnCancellation {
                if (Looper.myLooper() === Looper.getMainLooper()) existing.removeOnly()
                else mainHandler.post { existing.removeOnly() }
            }
            return@suspendCancellableCoroutine
        }
        val density = context.resources.displayMetrics.density
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        val bgColor = when {
            eInk -> Color.WHITE
            dark -> Color.rgb(0x23, 0x20, 0x2A)
            else -> Color.rgb(0xF8, 0xF6, 0xFC)
        }
        val fgColor = when {
            eInk -> Color.BLACK
            dark -> Color.rgb(0xEC, 0xE8, 0xF2)
            else -> Color.rgb(0x1C, 0x1A, 0x22)
        }
        val borderColor = when {
            eInk -> Color.BLACK
            dark -> Color.argb(128, 0xB3, 0xA1, 0xFF)
            else -> Color.argb(140, 0x60, 0x55, 0x97)
        }
        val accentBg = if (eInk) Color.BLACK else ACCENT
        val accentFg = Color.WHITE

        lateinit var session: Session
        val params = OverlayWindows.floatingBarParams()
        val root = object : LinearLayout(context) {
            private var startRawX = 0f
            private var startRawY = 0f
            private var startWinX = 0
            private var startWinY = 0
            private var dragging = false
            private var dragBounds: Box? = null

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startRawX = ev.rawX
                        startRawY = ev.rawY
                        startWinX = params.x
                        startWinY = params.y
                        dragging = false
                        dragBounds = usableBox()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!dragging && (abs(ev.rawX - startRawX) > touchSlop || abs(ev.rawY - startRawY) > touchSlop)) {
                            dragging = true
                            closeMenu.dismiss()
                            return true
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        dragging = false
                        dragBounds = null
                    }
                }
                return super.onInterceptTouchEvent(ev)
            }

            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startRawX = event.rawX
                        startRawY = event.rawY
                        startWinX = params.x
                        startWinY = params.y
                        dragging = false
                        dragBounds = usableBox()
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - startRawX).roundToInt()
                        val dy = (event.rawY - startRawY).roundToInt()
                        if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            dragging = true
                            closeMenu.dismiss()
                        }
                        if (dragging) {
                            moveTo(this, params, startWinX + dx, startWinY + dy, bounds = dragBounds ?: usableBox())
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        dragging = false
                        dragBounds = null
                        return true
                    }
                }
                return super.onTouchEvent(event)
            }
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val padH = (10 * density).roundToInt()
            val padV = (6 * density).roundToInt()
            setPadding(padH, padV, padH, padV)
            elevation = 0f
            background = GradientDrawable().apply {
                cornerRadius = 24 * density
                setColor(bgColor)
                setStroke((if (eInk) 2 * density else 1.5f * density).roundToInt().coerceAtLeast(1), borderColor)
            }
        }

        val mutedFg = when {
            eInk -> Color.BLACK
            dark -> Color.rgb(0xA5, 0x9E, 0xB0)
            else -> Color.rgb(0x6B, 0x64, 0x75)
        }
        val dragHandle = ImageView(context).apply {
            setImageResource(R.drawable.ic_drag_handle)
            imageTintList = ColorStateList.valueOf(mutedFg)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            val size = (16 * density).roundToInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (4 * density).roundToInt()
            }
        }
        root.addView(dragHandle)

        val wordView = TextView(context).apply {
            text = word
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(mutedFg)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = (84 * density).roundToInt()
            contentDescription = context.getString(R.string.overlay_copy)
            val padV = (6 * density).roundToInt()
            setPadding(0, padV, 0, padV)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                weight = 1f
                marginEnd = (8 * density).roundToInt()
            }
            if (word.isNotEmpty()) {
                setOnClickListener {
                    PageState.copy(context, word)
                    alpha = 0.4f
                    animate().alpha(1f).setDuration(180L).start()
                }
            }
        }
        root.addView(wordView)

        val captureButton = capturePill(
            label = context.getString(R.string.deferred_capture_button),
            bg = accentBg,
            fg = accentFg,
            density = density,
        ) { session.resumeAction(Action.Capture, keepAttached = true) }
        root.addView(captureButton)

        if (NoteImageSources.isClipboardImageSupported) {
            val clipButton = iconButton(
                iconRes = R.drawable.ic_clipboard,
                contentDesc = context.getString(R.string.crop_clipboard),
                fg = fgColor,
                density = density,
            ) { session.resumeAction(Action.Clipboard, keepAttached = true) }
            root.addView(clipButton)
        }

        val galleryButton = iconButton(
            iconRes = R.drawable.ic_gallery,
            contentDesc = context.getString(R.string.crop_gallery),
            fg = fgColor,
            density = density,
        ) { session.resumeAction(Action.Gallery, keepAttached = false) }
        root.addView(galleryButton)

        val closeButton = iconButton(
            iconRes = R.drawable.ic_close_small,
            contentDesc = context.getString(R.string.overlay_close),
            fg = mutedFg,
            density = density,
        ) {
            if (!session.isAwaitingAction) return@iconButton
            val loc = IntArray(2)
            root.getLocationOnScreen(loc)
            val anchor = Box(
                loc[0].toFloat(),
                loc[1].toFloat(),
                (loc[0] + root.width).toFloat(),
                (loc[1] + root.height).toFloat(),
            )
            val items = buildList {
                add(BubbleMenu.Item(context.getString(R.string.overlay_add_without_picture)) {
                    session.resumeAction(Action.WithoutPicture, keepAttached = false)
                })
                if (hasOriginal) {
                    add(BubbleMenu.Item(context.getString(R.string.deferred_back_to_original)) {
                        session.resumeAction(Action.BackToOriginal, keepAttached = false)
                    })
                }
                add(BubbleMenu.Item(context.getString(R.string.audio_editor_discard)) {
                    session.resumeAction(Action.Cancel, keepAttached = false)
                })
            }
            closeMenu.show(items, anchor, usableBox(), dark = dark, eInk = eInk)
        }
        root.addView(closeButton)

        val bounds = usableBox()
        val maxBarWidth = (bounds.width - 16 * density).roundToInt().coerceAtLeast(1)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(bounds.height.roundToInt().coerceAtLeast(1), View.MeasureSpec.AT_MOST),
        )
        val naturalWidth = root.measuredWidth
        if (naturalWidth > maxBarWidth) {
            params.width = maxBarWidth
            root.measure(
                View.MeasureSpec.makeMeasureSpec(maxBarWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(bounds.height.roundToInt().coerceAtLeast(1), View.MeasureSpec.AT_MOST),
            )
        } else {
            params.width = WindowManager.LayoutParams.WRAP_CONTENT
        }
        val barWidth = root.measuredWidth.coerceAtMost(maxBarWidth)
        val defaultX = ((bounds.left + bounds.right - barWidth) / 2f).roundToInt()
        val defaultY = (bounds.top + 16 * density).roundToInt()
        val (clampedX, clampedY) = clamp(lastX ?: defaultX, lastY ?: defaultY, barWidth, root.measuredHeight, bounds)
        params.x = clampedX
        params.y = clampedY
        lastX = clampedX
        lastY = clampedY

        session = Session(root, params, continuation)
        if (!OverlayWindows.add(windowManager, root, params)) {
            continuation.resume(Action.Cancel)
            return@suspendCancellableCoroutine
        }
        active = session
        continuation.invokeOnCancellation {
            if (Looper.myLooper() === Looper.getMainLooper()) session.removeOnly()
            else mainHandler.post { session.removeOnly() }
        }
    }

    /** Hides the bar briefly so [ScreenCapturer] does not include it in the captured screenshot. */
    suspend fun concealForCapture() {
        val view = active?.root ?: return
        closeMenu.dismiss()
        view.visibility = View.INVISIBLE
        val drawn = CompletableDeferred<Unit>()
        view.postOnAnimation { drawn.complete(Unit) }
        withTimeoutOrNull(80L) { drawn.await() }
    }

    /** Re-clamps the bar inside the usable screen bounds after orientation or window size changes. */
    fun reclamp() {
        val current = active ?: return
        val density = context.resources.displayMetrics.density
        val bounds = usableBox()
        val maxBarWidth = (bounds.width - 16 * density).roundToInt().coerceAtLeast(1)
        current.root.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(bounds.height.roundToInt().coerceAtLeast(1), View.MeasureSpec.AT_MOST),
        )
        val w = if (current.root.measuredWidth > maxBarWidth) {
            current.params.width = maxBarWidth
            maxBarWidth
        } else {
            current.params.width = WindowManager.LayoutParams.WRAP_CONTENT
            current.root.measuredWidth
        }
        val h = current.root.height.takeIf { it > 0 } ?: current.root.measuredHeight
        moveTo(current.root, current.params, current.params.x, current.params.y, w, h, bounds = bounds, forceLayout = true)
    }

    /** Dismisses the floating bar and any open close menu, cancelling an awaiting caller. */
    fun dismiss() {
        closeMenu.dismiss()
        active?.resumeAction(Action.Cancel, keepAttached = false)
    }

    private fun moveTo(
        view: View,
        params: WindowManager.LayoutParams,
        x: Int,
        y: Int,
        width: Int = view.width.takeIf { it > 0 } ?: view.measuredWidth,
        height: Int = view.height.takeIf { it > 0 } ?: view.measuredHeight,
        bounds: Box = usableBox(),
        forceLayout: Boolean = false,
    ) {
        val (cx, cy) = clamp(x, y, width, height, bounds)
        if (!forceLayout && cx == params.x && cy == params.y) return
        params.x = cx
        params.y = cy
        lastX = cx
        lastY = cy
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun usableBox(): Box {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.maximumWindowMetrics
            val screen = metrics.bounds
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            return Box(
                (screen.left + insets.left).toFloat(),
                (screen.top + insets.top).toFloat(),
                (screen.right - insets.right).toFloat(),
                (screen.bottom - insets.bottom).toFloat(),
            )
        }
        val screen = WindowMetricsCompat.screenBounds(windowManager)
        val insets = WindowMetricsCompat.systemBarInsets(context, windowManager)
        return Box(
            (screen.left + insets.left).toFloat(),
            (screen.top + insets.top).toFloat(),
            (screen.right - insets.right).toFloat(),
            (screen.bottom - insets.bottom).toFloat(),
        )
    }

    private fun clamp(x: Int, y: Int, w: Int, h: Int, bounds: Box): Pair<Int, Int> {
        val margin = (8 * context.resources.displayMetrics.density).roundToInt()
        val minX = bounds.left.roundToInt() + margin
        val maxX = (bounds.right.roundToInt() - w - margin).coerceAtLeast(minX)
        val minY = bounds.top.roundToInt() + margin
        val maxY = (bounds.bottom.roundToInt() - h - margin).coerceAtLeast(minY)
        return x.coerceIn(minX, maxX) to y.coerceIn(minY, maxY)
    }

    private fun capturePill(
        label: String,
        bg: Int,
        fg: Int,
        density: Float,
        onClick: () -> Unit,
    ): View {
        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_screenshot)
            imageTintList = ColorStateList.valueOf(fg)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            val size = (16 * density).roundToInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (6 * density).roundToInt()
            }
        }
        val text = TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(fg)
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            contentDescription = label
            val padH = (12 * density).roundToInt()
            val padV = (7 * density).roundToInt()
            setPadding(padH, padV, padH, padV)
            minimumHeight = (36 * density).roundToInt()
            background = GradientDrawable().apply {
                cornerRadius = 18 * density
                setColor(bg)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = (4 * density).roundToInt() }
            addView(icon)
            addView(text)
            setOnClickListener { onClick() }
        }
    }

    private fun iconButton(
        @DrawableRes iconRes: Int,
        contentDesc: String,
        fg: Int,
        density: Float,
        onClick: () -> Unit,
    ): ImageView = ImageView(context).apply {
        setImageResource(iconRes)
        imageTintList = ColorStateList.valueOf(fg)
        contentDescription = contentDesc
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        val size = (36 * density).roundToInt()
        val pad = (9 * density).roundToInt()
        setPadding(pad, pad, pad, pad)
        layoutParams = LinearLayout.LayoutParams(size, size)
        setOnClickListener { onClick() }
    }

    private inner class Session(
        val root: View,
        val params: WindowManager.LayoutParams,
        private var continuation: CancellableContinuation<Action>?,
    ) {
        val isOpen: Boolean get() = active === this
        val isAwaitingAction: Boolean get() = continuation?.isActive == true

        fun setContinuation(next: CancellableContinuation<Action>) {
            continuation = next
        }

        fun resumeAction(action: Action, keepAttached: Boolean) {
            if (!isOpen || (action != Action.Cancel && !isAwaitingAction)) return
            val cont = continuation
            continuation = null
            if (!keepAttached) removeOnly()
            if (cont != null && cont.isActive) cont.resume(action)
        }

        fun removeOnly() {
            if (!isOpen) return
            active = null
            closeMenu.dismiss()
            runCatching { windowManager.removeView(root) }
        }
    }

    private companion object {
        val ACCENT = Color.rgb(0x7C, 0x5C, 0xFF)
    }
}
