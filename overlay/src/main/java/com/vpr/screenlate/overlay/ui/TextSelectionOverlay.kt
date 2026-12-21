package com.vpr.screenlate.overlay.ui

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.overlay.R
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

internal class TextSelectionOverlay(private val context: Context, private val windows: WindowManager) {
    private var window: SelectionWindow? = null
    val isShowing: Boolean get() = window != null

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = dismiss()
    }

    fun show(
        model: TextSelectionModel,
        bounds: Box,
        primaryColor: Int,
        dark: Boolean,
        eInk: Boolean,
        haptics: Boolean,
        onCopy: (String) -> Unit,
        onShare: (String) -> Unit,
        onDismiss: () -> Unit,
    ): Boolean {
        dismiss()
        val view = SelectionWindow(model, bounds, primaryColor, dark, eInk, haptics, onCopy, onShare, onDismiss)
        if (!OverlayWindows.add(windows, view, OverlayWindows.selectionParams())) return false
        window = view
        ContextCompat.registerReceiver(context, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        if (Build.VERSION.SDK_INT >= 33) view.registerBack()
        return true
    }

    fun dismiss() {
        val view = window ?: return
        window = null
        runCatching { context.unregisterReceiver(screenOff) }
        if (Build.VERSION.SDK_INT >= 33) runCatching { view.unregisterBack() }
        runCatching { windows.removeView(view) }
        view.onDismiss()
    }

    private enum class Gesture { IDLE, START, END, TEXT, SWEEP, EMPTY }

    private data class Handle(val anchor: HandleAnchor, val x: Float, val y: Float)

    private inner class SelectionWindow(
        private val model: TextSelectionModel,
        private val bounds: Box,
        primaryColor: Int,
        dark: Boolean,
        private val eInk: Boolean,
        private val haptics: Boolean,
        onCopy: (String) -> Unit,
        onShare: (String) -> Unit,
        val onDismiss: () -> Unit,
    ) : FrameLayout(context) {
        private val density = resources.displayMetrics.density
        private val ink = if (eInk || !dark) 0xff171717.toInt() else Color.WHITE
        private val surface = if (dark && !eInk) 0xff262626.toInt() else Color.WHITE
        private val accent = if (eInk) Color.BLACK else ColorUtils.setAlphaComponent(primaryColor, 255)
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private val handleRadius = 11 * density
        private val hitRadius = 30 * density
        private val margin = (12 * density).roundToInt()
        private val back = if (Build.VERSION.SDK_INT >= 33) OnBackInvokedCallback { dismiss() } else null
        private var selection: SelectionRange? = null
        private var selectedBoxes = emptyList<Box>()
        private var startHandle: Handle? = null
        private var endHandle: Handle? = null
        private var gesture = Gesture.IDLE
        private var pointerId = -1
        private var downX = 0f
        private var downY = 0f
        private var anchor = 0
        private var activeLine: Int? = null
        private var grabX = 0f
        private var grabY = 0f
        private var lastTick = 0L

        private val selectionView = SelectionView()
        private val preview = TextView(context).apply {
            text = context.getString(R.string.overlay_selection_hint)
            textSize = 13f
            setTextColor(ColorUtils.blendARGB(ink, surface, 0.25f))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setPadding(margin, 0, margin, 0)
        }
        private val copy = action(R.string.overlay_copy) {
            dispatchSelectionAction(selection?.let { model.extractText(it) }.orEmpty(), ::dismiss, onCopy)
        }.apply {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            if (ColorUtils.calculateContrast(accent, surface) >= 4.5) setTextColor(accent)
        }
        private val selectAll = action(R.string.overlay_selection_select_all) { select(SelectionRange(0, model.chars.lastIndex)) }
        private val share = action(R.string.overlay_selection_share) {
            dispatchSelectionAction(selection?.let { model.extractText(it) }.orEmpty(), ::dismiss, onShare)
        }
        private val close = ImageButton(context, null, android.R.attr.borderlessButtonStyle).apply {
            setImageResource(R.drawable.ic_close_small)
            setColorFilter(ink)
            contentDescription = context.getString(R.string.overlay_close)
            minimumWidth = (48 * density).roundToInt()
            minimumHeight = minimumWidth
            if (eInk) background = null
            setOnClickListener { dismiss() }
        }
        private val toolbar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (8 * density).roundToInt()
            setPadding(padding, padding, padding, 0)
            background = GradientDrawable().apply {
                cornerRadius = if (eInk) 0f else 16 * density
                setColor(surface)
                if (eInk) setStroke((2 * density).roundToInt(), Color.BLACK)
            }
            if (!eInk) elevation = 6 * density
            addView(preview, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(copy)
                        addView(selectAll)
                        addView(share)
                    })
                }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                addView(close)
            }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        init {
            addView(selectionView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            val width = minOf(bounds.width.roundToInt() - 2 * margin, (440 * density).roundToInt()).coerceAtLeast(1)
            addView(toolbar, LayoutParams(width, LayoutParams.WRAP_CONTENT))
            copy.isEnabled = false
            share.isEnabled = false
            copy.alpha = 0.45f
            share.alpha = 0.45f
        }

        private fun action(label: Int, onClick: () -> Unit) =
            Button(context, null, android.R.attr.borderlessButtonStyle).apply {
                setText(label)
                setTextColor(ink)
                isAllCaps = false
                minimumHeight = (48 * density).roundToInt()
                setOnClickListener { onClick() }
                if (eInk) background = null
            }

        @androidx.annotation.RequiresApi(33)
        fun registerBack() {
            back?.let { findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it) }
        }

        @androidx.annotation.RequiresApi(33)
        fun unregisterBack() {
            back?.let { findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(it) }
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) dismiss()
            return true
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            positionToolbar()
            updateGestureExclusion()
        }

        private fun positionToolbar() {
            val height = toolbar.measuredHeight
            val bottomTop = bounds.bottom - margin - height
            val top = bounds.top + margin
            val x = bounds.centerX - toolbar.measuredWidth / 2f
            val topToolbar = Box(x, top, x + toolbar.measuredWidth, top + height)
            val bottomToolbar = Box(x, bottomTop, x + toolbar.measuredWidth, bottomTop + height)
            val flip = if (selection == null) {
                model.lines.count { it.box.intersects(bottomToolbar) } > model.lines.count { it.box.intersects(topToolbar) }
            } else {
                selectedBoxes.any { it.bottom >= bottomTop && it.top <= bottomTop + height } ||
                    startHandle?.let { it.y + hitRadius >= bottomTop && it.y - hitRadius <= bottomTop + height } == true ||
                    endHandle?.let { it.y + hitRadius >= bottomTop && it.y - hitRadius <= bottomTop + height } == true
            }
            val y = if (flip) top else bottomTop.coerceAtLeast(top)
            toolbar.translationX = x - toolbar.left
            toolbar.translationY = y - toolbar.top
        }

        private fun select(range: SelectionRange?) {
            if (selection == range) return
            selection = range
            selectedBoxes = range?.let(model::selectionBoxes).orEmpty()
            val anchors = range?.let { model.handleAnchors(it, bounds, handleRadius * 2.15f) }
            startHandle = anchors?.first?.let(::handle)
            endHandle = anchors?.second?.let(::handle)
            val text = range?.let(model::previewText).orEmpty()
            preview.text = text.ifEmpty { context.getString(R.string.overlay_selection_hint) }
            copy.isEnabled = text.isNotEmpty()
            share.isEnabled = copy.isEnabled
            copy.alpha = if (copy.isEnabled) 1f else 0.45f
            share.alpha = copy.alpha
            selectionView.invalidate()
            updateGestureExclusion()
            positionToolbar()
        }

        private fun handle(anchor: HandleAnchor): Handle {
            val dx = if (anchor.vertical) 0f else handleRadius * if (anchor.leanLeft) -0.85f else 0.85f
            val dy = handleRadius * if (anchor.above) -1.15f else 1.15f
            val x = anchor.x + dx
            val outward = dx < 0 && x - handleRadius < bounds.left || dx > 0 && x + handleRadius > bounds.right
            return Handle(anchor, if (outward) anchor.x - dx else x, anchor.y + dy)
        }

        private fun updateGestureExclusion() {
            if (Build.VERSION.SDK_INT < 29 || selectionView.width == 0) return
            selectionView.systemGestureExclusionRects = listOfNotNull(startHandle, endHandle).map { handle ->
                Rect(
                    (handle.x - hitRadius).toInt().coerceIn(0, selectionView.width),
                    (handle.y - hitRadius).toInt().coerceIn(0, selectionView.height),
                    (handle.x + hitRadius).toInt().coerceIn(0, selectionView.width),
                    (handle.y + hitRadius).toInt().coerceIn(0, selectionView.height),
                )
            }
        }

        private fun down(x: Float, y: Float) {
            downX = x
            downY = y
            val startDist = startHandle?.let { hypot(it.x - x, it.y - y) } ?: Float.MAX_VALUE
            val endDist = endHandle?.let { hypot(it.x - x, it.y - y) } ?: Float.MAX_VALUE
            val range = selection
            val strictHit = model.charIndexAt(x, y, 0f)
            val distance = minOf(startDist, endDist)
            if (range != null && distance <= hitRadius && (distance <= handleRadius || strictHit == null)) {
                val start = startDist <= endDist
                gesture = if (start) Gesture.START else Gesture.END
                val char = model.chars[if (start) range.start else range.endInclusive]
                grabX = char.box.centerX - x
                grabY = char.box.centerY - y
                activeLine = char.lineIndex
                if (haptics) selectionView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            } else {
                val hit = strictHit ?: model.charIndexAt(x, y, 8 * density)
                gesture = if (hit == null) Gesture.EMPTY else Gesture.TEXT
                if (hit != null) {
                    anchor = hit
                    activeLine = model.chars[hit].lineIndex
                }
            }
        }

        private fun move(x: Float, y: Float) {
            if (gesture == Gesture.TEXT && hypot(x - downX, y - downY) > slop) gesture = Gesture.SWEEP
            when (gesture) {
                Gesture.START, Gesture.END -> {
                    val range = selection ?: return
                    val (target, line) = model.projectPointer(x + grabX, y + grabY, activeLine) ?: return
                    val (next, start) = model.updateHandle(range, gesture == Gesture.START, target)
                    gesture = if (start) Gesture.START else Gesture.END
                    activeLine = line
                    if (next != range) {
                        select(next)
                        val now = SystemClock.uptimeMillis()
                        if (haptics && Build.VERSION.SDK_INT >= 27 && now - lastTick >= 40) {
                            selectionView.performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE)
                            lastTick = now
                        }
                    }
                }
                Gesture.SWEEP -> {
                    val (target, line) = model.projectPointer(x, y, activeLine) ?: return
                    activeLine = line
                    select(SelectionRange.between(anchor, target))
                }
                else -> Unit
            }
        }

        private inner class SelectionView : View(context) {
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
            private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            private val rect = RectF()
            private val drop = Path()

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val radius = 3 * density
                fill.color = ColorUtils.setAlphaComponent(if (ink == Color.WHITE) Color.WHITE else accent, 58)
                stroke.strokeWidth = density
                stroke.color = Color.BLACK
                for (line in model.lines) drawBox(canvas, line.box, radius, if (eInk) stroke else fill)
                // The text is painted by the app underneath this window and must remain visible through the fill.
                fill.color = if (eInk) 0x66d0d0d0 else ColorUtils.setAlphaComponent(accent, 102)
                stroke.strokeWidth = 2 * density
                for (box in selectedBoxes) {
                    drawBox(canvas, box, radius, fill)
                    if (eInk) drawBox(canvas, box, radius, stroke)
                }
                startHandle?.let { drawHandle(canvas, it) }
                endHandle?.let { drawHandle(canvas, it) }
            }

            private fun drawBox(canvas: Canvas, box: Box, radius: Float, paint: Paint) {
                rect.set(box.left, box.top, box.right, box.bottom)
                canvas.drawRoundRect(rect, radius, radius, paint)
            }

            private fun drawHandle(canvas: Canvas, handle: Handle) {
                val (tip, x, y) = handle
                val dx = tip.x - x
                val dy = tip.y - y
                val axis = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
                val tangent = Math.toDegrees(acos((handleRadius / hypot(dx, dy)).coerceAtMost(1f)).toDouble()).toFloat()
                rect.set(x - handleRadius, y - handleRadius, x + handleRadius, y + handleRadius)
                drop.rewind()
                drop.moveTo(tip.x, tip.y)
                drop.arcTo(rect, axis + tangent, 360f - 2f * tangent)
                drop.close()
                fill.color = accent
                stroke.color = if (ColorUtils.calculateLuminance(accent) > 0.4) Color.BLACK else Color.WHITE
                stroke.strokeWidth = 1.5f * density
                canvas.drawPath(drop, fill)
                canvas.drawPath(drop, stroke)
            }

            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    pointerId = event.getPointerId(0)
                    down(event.x, event.y)
                    return true
                }
                val index = event.findPointerIndex(pointerId)
                if (event.actionMasked == MotionEvent.ACTION_CANCEL || index == -1) {
                    gesture = Gesture.IDLE
                    pointerId = -1
                    return true
                }
                val x = event.getX(index)
                val y = event.getY(index)
                when (event.actionMasked) {
                    MotionEvent.ACTION_MOVE -> move(x, y)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                        if (event.actionIndex != index) return true
                        move(x, y)
                        when (gesture) {
                            Gesture.TEXT -> select(model.chars[anchor].wordRange)
                            Gesture.EMPTY -> if (hypot(x - downX, y - downY) <= slop) {
                                if (selection != null) select(null) else dismiss()
                            }
                            else -> Unit
                        }
                        gesture = Gesture.IDLE
                        pointerId = -1
                    }
                }
                return true
            }
        }
    }
}

internal fun dispatchSelectionAction(text: String, dismiss: () -> Unit, action: (String) -> Unit) {
    if (text.isEmpty()) return
    dismiss()
    action(text)
}
