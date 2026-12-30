package com.vpr.screenlate.overlay.ui

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.vpr.screenlate.core.common.geometry.Box
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The menu of the held bubble, in its own overlay window. The system popup menu cannot place itself here: overlay
 * windows are laid out without screen limits, so it believes there is room on every side and runs off the screen.
 * While open, the window takes focus and every touch on the screen, like a menu inside an app: Back or a tap anywhere
 * outside closes it, and that tap does nothing else. Closes on an item and when the screen turns off too. A row of round
 * flags above the items picks the active language among the quick ones.
 */
class BubbleMenu(private val context: Context, private val windowManager: WindowManager) {

    class TrailingAction(
        @DrawableRes val icon: Int,
        val contentDescription: String,
        val onClick: () -> Unit,
    )

    class Item(
        val title: String,
        val trailing: TrailingAction? = null,
        val onClick: () -> Unit,
    ) {
        constructor(title: String, onClick: () -> Unit) : this(title, null, onClick)
    }

    /**
     * A language to switch to: its [flag], or its [code] where flags are not shown (e-ink); TalkBack reads [name]. The
     * [selected] one, the active language, is ringed. With [coded], the flag carries the [code] on a badge over its lower
     * edge: another language shows the same flag ([FlagCodes]), on screen or not.
     */
    class Chip(
        val name: String,
        val code: String,
        @DrawableRes val flag: Int?,
        val selected: Boolean,
        val coded: Boolean = false,
        val onClick: () -> Unit,
    )

    class ProfileOption(
        val id: String,
        val name: String,
        val subtitle: String? = null,
        val selected: Boolean,
        val warning: Boolean = false,
    )

    class Content(val items: List<Item>, val profileSelector: ProfileSelector?)

    class ProfileSelector(
        val label: String,
        val expandContentDescription: String,
        val collapseContentDescription: String,
        val options: List<ProfileOption>,
        val onSelect: (profileId: String, onSaved: (Content?) -> Unit) -> Unit,
    )

    /** Made again for each menu: a theme keeps the day or night look it was made with. */
    private var themed: Context = context

    /** Black on white with a frame, without shadows or ripples, like the popup on e-ink screens. */
    private var eInk = false
    private val density = context.resources.displayMetrics.density
    private var window: View? = null
    private var currentAnchor: Box? = null
    private var currentArea: Box? = null
    private var currentShadow = 0
    private var currentCard: View? = null
    private var currentParams: WindowManager.LayoutParams? = null
    private var currentMaxWidth = 0
    private var placedAbove: Boolean? = null
    private var currentTopY: Float? = null
    private var currentAvoidHorizontal = false
    private var selectingProfile = false
    private var profileItems: LinearLayout? = null
    private var profilesExpanded = false

    internal val isProfileMenuOpen: Boolean get() = window != null && profileItems != null

    /**
     * Overlays stay above the lock screen, where the menu would take the first touch of the unlock. The broadcast
     * also comes when an always-on display takes over, which a view sees as the screen staying on.
     */
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = dismiss()
    }

    /**
     * Shows [items] beside [anchor] (the bubble) where [bounds] (the usable screen) has room for them, with [chips] in a
     * row above them; the row scrolls when it is wider than the menu. [dark] and [eInk] follow the app's theme, like the
     * popup. When [avoidAnchorHorizontally] is true and there is room beside [anchor], the menu clears [anchor]
     * horizontally and expands downward from its initial top edge.
     */
    fun show(
        items: List<Item>,
        anchor: Box,
        bounds: Box,
        dark: Boolean,
        eInk: Boolean = false,
        chips: List<Chip> = emptyList(),
        profileSelector: ProfileSelector? = null,
        avoidAnchorHorizontally: Boolean = false,
    ) {
        dismiss()
        this.eInk = eInk
        val night = Configuration(context.resources.configuration).apply {
            fontScale = Settings.System.getFloat(context.contentResolver, Settings.System.FONT_SCALE, fontScale)
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (dark && !eInk) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }
        themed = ContextThemeWrapper(context, android.R.style.Theme_DeviceDefault_DayNight).apply { applyOverrideConfiguration(night) }
        val margin = MARGIN_DP * density
        val area = Box(bounds.left + margin, bounds.top + margin, bounds.right - margin, bounds.bottom - margin)
        val selector = profileSelector?.takeIf { it.options.isNotEmpty() }
        val itemList = LinearLayout(themed).apply { orientation = LinearLayout.VERTICAL }
        val card = card(items, chips, selector, itemList)
        val gap = GAP_DP * density
        val fullMaxWidth = min(area.width, MAX_WIDTH_DP * density).roundToInt().coerceAtLeast(1)
        val sideWidth = if (avoidAnchorHorizontally) {
            MenuPlacement.availableHorizontalSpace(anchor, area, gap)
        } else {
            Float.POSITIVE_INFINITY
        }
        val effectiveAvoidHorizontal = avoidAnchorHorizontally && sideWidth >= MIN_WIDTH_DP * density
        val maxWidth = if (effectiveAvoidHorizontal) {
            min(fullMaxWidth.toFloat(), sideWidth).toInt().coerceAtLeast(1)
        } else {
            fullMaxWidth
        }
        val (x, y, above) = measureAndPositionCard(card, maxWidth, area, anchor, effectiveAvoidHorizontal)
        // Room around the card for its shadow.
        val shadow = (SHADOW_DP * density).roundToInt()
        val root = root(card, shadow)
        val params = OverlayWindows.menuParams().apply {
            this.x = x.roundToInt() - shadow
            this.y = y.roundToInt() - shadow
            width = card.measuredWidth + 2 * shadow
            height = card.measuredHeight + 2 * shadow
        }
        if (!OverlayWindows.add(windowManager, root, params)) return
        window = root
        profileItems = itemList.takeIf { selector != null }
        currentAnchor = anchor
        currentArea = area
        currentShadow = shadow
        currentCard = card
        currentParams = params
        currentMaxWidth = maxWidth
        placedAbove = above
        currentTopY = y
        currentAvoidHorizontal = effectiveAvoidHorizontal
        ContextCompat.registerReceiver(
            context,
            screenOff,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Back reaches a window as a key press only for apps without predictive back.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            root.findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                OnBackInvokedCallback { dismiss() },
            )
        }
    }

    fun dismiss() {
        val view = window ?: return
        window = null
        currentAnchor = null
        currentArea = null
        currentCard = null
        currentParams = null
        placedAbove = null
        currentTopY = null
        currentAvoidHorizontal = false
        profileItems = null
        profilesExpanded = false
        runCatching { context.unregisterReceiver(screenOff) }
        runCatching { windowManager.removeView(view) }
    }

    private fun measureAndPositionCard(
        card: View,
        maxWidth: Int,
        area: Box,
        anchor: Box,
        avoidAnchorHorizontally: Boolean,
    ): Triple<Float, Float, Boolean> {
        val gap = GAP_DP * density
        card.measure(
            MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(area.height.roundToInt().coerceAtLeast(1), MeasureSpec.AT_MOST),
        )
        val above = MenuPlacement.chooseSide(card.measuredHeight.toFloat(), anchor, area, gap)
        val (x, y) = MenuPlacement.position(
            card.measuredWidth.toFloat(),
            card.measuredHeight.toFloat(),
            anchor,
            area,
            gap,
            avoidAnchorHorizontally = avoidAnchorHorizontally,
        )
        return Triple(x, y, above)
    }

    private fun relayoutForExpansion() {
        val root = window ?: return
        val card = currentCard ?: return
        val anchor = currentAnchor ?: return
        val area = currentArea ?: return
        val params = currentParams ?: return
        val gap = GAP_DP * density
        val above = placedAbove
        val topY = currentTopY
        val (x, y) = if (currentAvoidHorizontal && topY != null) {
            card.measure(
                MeasureSpec.makeMeasureSpec(currentMaxWidth, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(area.height.roundToInt().coerceAtLeast(1), MeasureSpec.AT_MOST),
            )
            MenuPlacement.positionFixedTop(
                card.measuredWidth.toFloat(),
                card.measuredHeight.toFloat(),
                topY,
                anchor,
                area,
                gap,
                avoidAnchorHorizontally = true,
            )
        } else if (above != null) {
            val availHeight = MenuPlacement.availableHeight(anchor, area, gap, above)
            card.measure(
                MeasureSpec.makeMeasureSpec(currentMaxWidth, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(availHeight.roundToInt(), MeasureSpec.AT_MOST),
            )
            MenuPlacement.positionFixedSide(
                card.measuredWidth.toFloat(),
                card.measuredHeight.toFloat(),
                anchor,
                area,
                gap,
                above,
            )
        } else {
            val (px, py, _) = measureAndPositionCard(card, currentMaxWidth, area, anchor, currentAvoidHorizontal)
            px to py
        }
        params.x = x.roundToInt() - currentShadow
        params.y = y.roundToInt() - currentShadow
        params.width = card.measuredWidth + 2 * currentShadow
        params.height = card.measuredHeight + 2 * currentShadow
        runCatching { windowManager.updateViewLayout(root, params) }
    }

    private fun card(
        items: List<Item>,
        chips: List<Chip>,
        profileSelector: ProfileSelector?,
        itemList: LinearLayout,
    ) = LinearLayout(themed).apply {
        orientation = LinearLayout.VERTICAL
        background = popupBackground()
        elevation = if (eInk) 0f else ELEVATION_DP * density
        clipToOutline = true
        minimumWidth = (MIN_WIDTH_DP * density).roundToInt()
        val padding = (LIST_PADDING_DP * density).roundToInt()
        setPadding(0, padding, 0, padding)
        if (chips.isNotEmpty()) {
            addView(chipRow(chips))
            if (profileSelector != null || items.isNotEmpty()) addView(itemDivider())
        }
        bindItems(itemList, items, profileSelector)
        val scroll = ScrollView(themed).apply {
            isVerticalScrollBarEnabled = false
            addView(itemList, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun bindItems(
        itemList: LinearLayout,
        items: List<Item>,
        selector: ProfileSelector?,
    ) {
        itemList.removeAllViews()
        if (selector != null) {
            itemList.addView(profileSelectorView(selector) { option ->
                if (window == null || option.selected || selectingProfile) return@profileSelectorView
                selectingProfile = true
                selector.onSelect(option.id) { content ->
                    selectingProfile = false
                    // Refresh an open profile menu, including one reopened while the save was in flight.
                    val openItems = profileItems
                    if (window != null && openItems != null && content != null) {
                        bindItems(openItems, content.items, content.profileSelector)
                        relayoutForExpansion()
                    }
                }
            })
            if (items.isNotEmpty()) itemList.addView(itemDivider())
        }
        items.forEachIndexed { index, item ->
            if (index > 0) itemList.addView(itemDivider())
            itemList.addView(itemView(item))
        }
    }

    private fun profileSelectorView(
        selector: ProfileSelector,
        onSelect: (ProfileOption) -> Unit,
    ): View {
        val horizontal = (ITEM_PADDING_DP * density).roundToInt()
        val vertical = (ITEM_VERTICAL_PADDING_DP * density).roundToInt()
        val primary = if (eInk) Color.BLACK else color(android.R.attr.textColorPrimary)
        val secondary = if (eInk) Color.BLACK else color(android.R.attr.textColorSecondary)
        val accent = if (eInk) Color.BLACK else color(android.R.attr.colorAccent)

        val chevronView = TextView(themed).apply {
            text = if (profilesExpanded) "\u25B4" else "\u25BE"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(secondary)
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setPaddingRelative((8 * density).roundToInt(), 0, 0, 0)
        }
        val headerLabel = TextView(themed).apply {
            text = selector.label
            attr(android.R.attr.textAppearanceLargePopupMenu).resourceId.takeIf { it != 0 }?.let(::setTextAppearance)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            if (eInk) setTextColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val headerRow = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPaddingRelative(horizontal, vertical, horizontal, vertical)
            contentDescription = if (profilesExpanded) selector.collapseContentDescription else selector.expandContentDescription
            if (!eInk) {
                attr(android.R.attr.selectableItemBackground).resourceId.takeIf { it != 0 }?.let {
                    background = themed.getDrawable(it)
                }
            }
            addView(headerLabel)
            addView(chevronView)
        }
        val optionsContainer = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (profilesExpanded) View.VISIBLE else View.GONE
            setPaddingRelative((8 * density).roundToInt(), 0, 0, (4 * density).roundToInt())
            selector.options.forEach { option ->
                val optionRow = LinearLayout(themed).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = true
                    isFocusable = true
                    isSelected = option.selected
                    val rowPadV = (6 * density).roundToInt()
                    setPaddingRelative(horizontal, rowPadV, horizontal, rowPadV)
                    if (!eInk) {
                        attr(android.R.attr.selectableItemBackground).resourceId.takeIf { it != 0 }?.let {
                            background = themed.getDrawable(it)
                        }
                    }
                    val textColumn = LinearLayout(themed).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        addView(TextView(themed).apply {
                            text = option.name
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                            setTextColor(primary)
                            if (option.selected) typeface = Typeface.DEFAULT_BOLD
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        })
                        val sub = option.subtitle?.takeIf { it.isNotBlank() }
                        if (sub != null) {
                            addView(TextView(themed).apply {
                                text = sub
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                setTextColor(secondary)
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            })
                        }
                    }
                    addView(textColumn)
                    if (option.warning) {
                        val badge = TextView(themed).apply {
                            text = "!"
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(Color.WHITE)
                            gravity = Gravity.CENTER
                            val badgeSize = (18 * density).roundToInt()
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(if (eInk) Color.BLACK else Color.parseColor("#C62828"))
                            }
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            layoutParams = LinearLayout.LayoutParams(badgeSize, badgeSize).apply {
                                marginStart = (6 * density).roundToInt()
                            }
                        }
                        addView(badge)
                    }
                    if (option.selected) {
                        val check = TextView(themed).apply {
                            text = "\u2713"
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                            setTextColor(accent)
                            typeface = Typeface.DEFAULT_BOLD
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply { marginStart = (8 * density).roundToInt() }
                        }
                        addView(check)
                    }
                    setOnClickListener { onSelect(option) }
                }
                addView(optionRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }
        headerRow.setOnClickListener {
            if (selectingProfile) return@setOnClickListener
            profilesExpanded = !profilesExpanded
            optionsContainer.visibility = if (profilesExpanded) View.VISIBLE else View.GONE
            chevronView.text = if (profilesExpanded) "\u25B4" else "\u25BE"
            headerRow.contentDescription = if (profilesExpanded) selector.collapseContentDescription else selector.expandContentDescription
            relayoutForExpansion()
        }
        return LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            addView(headerRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(optionsContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun chipRow(chips: List<Chip>) = HorizontalScrollView(themed).apply {
        isHorizontalScrollBarEnabled = false
        val row = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            val horizontal = (CHIP_ROW_PADDING_DP * density).roundToInt()
            setPaddingRelative(horizontal, 0, horizontal, (CHIP_ROW_PADDING_DP * density).roundToInt())
            chips.forEach { addView(chipView(it)) }
        }
        addView(row)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    /** A round flag or code; a ring around it, with a gap, marks the selected one. */
    private fun chipView(chip: Chip) = FrameLayout(themed).apply {
        val size = (CHIP_SIZE_DP * density).roundToInt()
        val ring = (RING_DP * density).roundToInt()
        val inset = ring + (RING_GAP_DP * density).roundToInt()
        setPadding(inset, inset, inset, inset)
        contentDescription = chip.name
        isSelected = chip.selected
        isClickable = true
        isFocusable = true
        val accent = if (eInk) Color.BLACK else color(android.R.attr.colorAccent)
        val primary = if (eInk) Color.BLACK else color(android.R.attr.textColorPrimary)
        if (chip.selected) {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(ring, accent)
            }
        }
        val inner = if (chip.flag != null) {
            ImageView(themed).apply { setImageResource(chip.flag) }
        } else {
            TextView(themed).apply {
                text = chip.code
                setTextSize(TypedValue.COMPLEX_UNIT_SP, CHIP_TEXT_SP)
                setTextColor(primary)
                gravity = Gravity.CENTER
                isSingleLine = true
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setStroke(density.roundToInt(), if (eInk) primary else ColorUtils.setAlphaComponent(primary, OUTLINE_ALPHA))
                }
            }
        }
        inner.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(inner, FrameLayout.LayoutParams(size - 2 * inset, size - 2 * inset))
        if (chip.flag != null && chip.coded) addView(codeBadge(chip.code, primary, inset))
        layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = (CHIP_GAP_DP * density).roundToInt() }
        setOnClickListener {
            dismiss()
            chip.onClick()
        }
    }

    /**
     * The [code] of a flag that another language shows too, on a rounded badge in the menu's colors over the flag's lower
     * edge; the flag stays visible above it. The chip's [inset] around the flag is taken back, so the badge straddles
     * the circle's edge.
     */
    private fun codeBadge(code: String, textColor: Int, inset: Int) = TextView(themed).apply {
        text = code
        setTextSize(TypedValue.COMPLEX_UNIT_SP, BADGE_TEXT_SP)
        setTextColor(textColor)
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        isSingleLine = true
        gravity = Gravity.CENTER
        val horizontal = (BADGE_PADDING_DP * density).roundToInt()
        val vertical = (BADGE_VERTICAL_PADDING_DP * density).roundToInt()
        setPadding(horizontal, vertical, horizontal, vertical)
        background = GradientDrawable().apply {
            setColor(if (eInk) Color.WHITE else color(android.R.attr.colorBackgroundFloating))
            cornerRadius = BADGE_CORNER_DP * density
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply { bottomMargin = -inset }
    }

    private fun root(card: View, shadow: Int) = Root(themed).apply {
        setPadding(shadow, shadow, shadow, shadow)
        // The card's shadow is drawn in the padding.
        clipToPadding = false
        addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /**
     * Gets every touch outside the card, on the shadow margin and beyond the window, which closes the menu when the
     * finger lifts. A system gesture (Back or Home swiped from the edge) cancels the touch instead and is not taken
     * for a tap; Back then closes the menu itself.
     */
    private inner class Root(context: Context) : FrameLayout(context) {
        private var outside = false

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> dismiss()
                MotionEvent.ACTION_DOWN -> outside = getChildAt(0)?.let { card ->
                    event.x < card.left || event.x >= card.right || event.y < card.top || event.y >= card.bottom
                } ?: true
                MotionEvent.ACTION_UP -> if (outside) dismiss()
                MotionEvent.ACTION_CANCEL -> outside = false
            }
            return true
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) dismiss()
            return true
        }
    }

    private fun itemView(item: Item): View {
        val trailing = item.trailing
        val label = TextView(themed).apply {
            text = item.title
            attr(android.R.attr.textAppearanceLargePopupMenu).resourceId.takeIf { it != 0 }?.let(::setTextAppearance)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            isSingleLine = false
            minHeight = attr(android.R.attr.listPreferredItemHeightSmall).getDimension(resources.displayMetrics).roundToInt()
            gravity = Gravity.CENTER_VERTICAL
            val horizontal = (ITEM_PADDING_DP * density).roundToInt()
            val vertical = (ITEM_VERTICAL_PADDING_DP * density).roundToInt()
            setPaddingRelative(horizontal, vertical, if (trailing != null) (8 * density).roundToInt() else horizontal, vertical)
            if (eInk) {
                setTextColor(Color.BLACK)
            } else {
                attr(android.R.attr.selectableItemBackground).resourceId.takeIf { it != 0 }?.let { background = themed.getDrawable(it) }
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener {
                if (selectingProfile && profileItems != null) return@setOnClickListener
                dismiss()
                item.onClick()
            }
        }
        if (trailing == null) {
            label.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            return label
        }
        val tint = if (eInk) Color.BLACK else color(android.R.attr.textColorSecondary)
        val iconSize = (40 * density).roundToInt()
        val iconMarginEnd = (6 * density).roundToInt()
        val iconButton = ImageView(themed).apply {
            setImageResource(trailing.icon)
            imageTintList = ColorStateList.valueOf(tint)
            contentDescription = trailing.contentDescription
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = (10 * density).roundToInt()
            setPadding(pad, pad, pad, pad)
            if (!eInk) {
                attr(android.R.attr.selectableItemBackgroundBorderless).resourceId.takeIf { it != 0 }?.let {
                    background = themed.getDrawable(it)
                }
            }
            layoutParams = ViewGroup.LayoutParams(iconSize, iconSize)
            setOnClickListener {
                if (selectingProfile && profileItems != null) return@setOnClickListener
                dismiss()
                trailing.onClick()
            }
        }
        return object : ViewGroup(themed) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val widthMode = MeasureSpec.getMode(widthMeasureSpec)
                val widthSize = MeasureSpec.getSize(widthMeasureSpec)
                val iconSpec = MeasureSpec.makeMeasureSpec(iconSize, MeasureSpec.EXACTLY)
                iconButton.measure(iconSpec, iconSpec)
                val iconTotalWidth = iconButton.measuredWidth + iconMarginEnd
                val labelWidthSpec = when (widthMode) {
                    MeasureSpec.EXACTLY -> MeasureSpec.makeMeasureSpec((widthSize - iconTotalWidth).coerceAtLeast(0), MeasureSpec.EXACTLY)
                    MeasureSpec.AT_MOST -> MeasureSpec.makeMeasureSpec((widthSize - iconTotalWidth).coerceAtLeast(0), MeasureSpec.AT_MOST)
                    else -> MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                }
                label.measure(labelWidthSpec, heightMeasureSpec)
                val desiredWidth = label.measuredWidth + iconTotalWidth
                val measuredWidth = when (widthMode) {
                    MeasureSpec.EXACTLY -> widthSize
                    MeasureSpec.AT_MOST -> min(widthSize, desiredWidth)
                    else -> desiredWidth
                }
                val measuredHeight = max(label.measuredHeight, iconButton.measuredHeight)
                setMeasuredDimension(measuredWidth, measuredHeight)
            }

            override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
                val w = right - left
                val h = bottom - top
                val iconTop = (h - iconButton.measuredHeight) / 2
                val labelTop = (h - label.measuredHeight) / 2
                if (layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                    val iconLeft = iconMarginEnd
                    val iconRight = (iconLeft + iconButton.measuredWidth).coerceAtMost(w)
                    iconButton.layout(iconLeft, iconTop, iconRight, iconTop + iconButton.measuredHeight)
                    label.layout(iconRight, labelTop, w, labelTop + label.measuredHeight)
                } else {
                    val iconRight = (w - iconMarginEnd).coerceAtLeast(iconButton.measuredWidth)
                    val iconLeft = (iconRight - iconButton.measuredWidth).coerceAtLeast(0)
                    label.layout(0, labelTop, iconLeft, labelTop + label.measuredHeight)
                    iconButton.layout(iconLeft, iconTop, iconLeft + iconButton.measuredWidth, iconTop + iconButton.measuredHeight)
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(label)
            addView(iconButton)
        }
    }

    private fun itemDivider() = View(themed).apply {
        val primary = if (eInk) Color.BLACK else color(android.R.attr.textColorPrimary)
        setBackgroundColor(if (eInk) primary else ColorUtils.setAlphaComponent(primary, DIVIDER_ALPHA))
        val height = (DIVIDER_DP * density).roundToInt().coerceAtLeast(1)
        val inset = (ITEM_PADDING_DP * density).roundToInt()
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height).apply {
            marginStart = inset
            marginEnd = inset
        }
    }

    /**
     * A crisp card with minimal corner rounding and a subtle border (or black frame on e-ink) so the menu keeps
     * consistent corners across OEM themes that round `popupBackground` heavily.
     */
    private fun popupBackground(): Drawable {
        if (eInk) {
            return GradientDrawable().apply {
                setColor(Color.WHITE)
                setStroke((E_INK_FRAME_DP * density).roundToInt(), Color.BLACK)
                cornerRadius = CORNER_DP * density
            }
        }
        val bg = color(android.R.attr.colorBackgroundFloating)
        val stroke = ColorUtils.setAlphaComponent(color(android.R.attr.textColorPrimary), BORDER_ALPHA)
        return GradientDrawable().apply {
            setColor(bg)
            setStroke((BORDER_DP * density).roundToInt().coerceAtLeast(1), stroke)
            cornerRadius = CORNER_DP * density
        }
    }

    private fun attr(id: Int) = TypedValue().also { themed.theme.resolveAttribute(id, it, true) }

    /** A theme color, also when the theme gives it as a color state list. */
    private fun color(id: Int): Int =
        attr(id).let { value -> if (value.resourceId != 0) themed.getColorStateList(value.resourceId).defaultColor else value.data }

    private companion object {
        const val MARGIN_DP = 8f
        const val GAP_DP = 4f
        const val SHADOW_DP = 8f
        const val ELEVATION_DP = 6f
        const val MIN_WIDTH_DP = 112f
        const val MAX_WIDTH_DP = 320f
        const val LIST_PADDING_DP = 8f
        const val ITEM_PADDING_DP = 16f
        const val ITEM_VERTICAL_PADDING_DP = 8f
        const val CORNER_DP = 6f
        const val BORDER_DP = 1f
        const val BORDER_ALPHA = 0x26
        const val DIVIDER_DP = 1f
        const val DIVIDER_ALPHA = 0x1F
        const val CHIP_ROW_PADDING_DP = 12f
        const val CHIP_SIZE_DP = 48f
        const val RING_DP = 2f
        const val RING_GAP_DP = 2f
        const val CHIP_GAP_DP = 8f
        const val CHIP_TEXT_SP = 14f
        const val BADGE_TEXT_SP = 10f
        const val BADGE_PADDING_DP = 4f
        const val BADGE_VERTICAL_PADDING_DP = 1f
        const val BADGE_CORNER_DP = 6f
        const val OUTLINE_ALPHA = 0x80
        const val E_INK_FRAME_DP = 2f
    }
}

/** Where the bubble menu goes, in screen coordinates. */
internal object MenuPlacement {

    /** Whether the menu should open above [anchor] inside [bounds]. */
    fun chooseSide(height: Float, anchor: Box, bounds: Box, gap: Float): Boolean {
        val below = anchor.bottom + gap
        val above = anchor.top - gap - height
        return when {
            above >= bounds.top -> true
            below + height <= bounds.bottom -> false
            else -> anchor.top - bounds.top >= bounds.bottom - anchor.bottom
        }
    }

    /** Horizontal room beside [anchor] inside [bounds] when the menu must not overlap it horizontally. */
    fun availableHorizontalSpace(anchor: Box, bounds: Box, gap: Float): Float =
        if (anchor.centerX > bounds.centerX) {
            (anchor.left - gap - bounds.left).coerceAtLeast(0f)
        } else {
            (bounds.right - (anchor.right + gap)).coerceAtLeast(0f)
        }

    private fun horizontalPosition(
        width: Float,
        anchor: Box,
        bounds: Box,
        gap: Float,
        avoidAnchorHorizontally: Boolean,
    ): Float {
        val onRight = anchor.centerX > bounds.centerX
        val rawX = when {
            avoidAnchorHorizontally && onRight -> anchor.left - gap - width
            avoidAnchorHorizontally -> anchor.right + gap
            onRight -> anchor.right - width
            else -> anchor.left
        }
        return rawX.coerceIn(bounds.left, max(bounds.left, bounds.right - width))
    }

    /**
     * Top-left corner of a [width] × [height] menu next to [anchor] inside [bounds]: above the anchor when it fits
     * there, so the finger holding the bubble does not cover it, otherwise below; when neither fits, on the side with
     * more room. Horizontally it grows from the anchor toward the middle of the screen, so a bubble near the right edge
     * gets a menu that ends at its right side (or at `anchor.left - gap` when [avoidAnchorHorizontally] is true). The
     * menu never leaves [bounds] when it fits in them.
     */
    fun position(
        width: Float,
        height: Float,
        anchor: Box,
        bounds: Box,
        gap: Float,
        avoidAnchorHorizontally: Boolean = false,
    ): Pair<Float, Float> {
        val x = horizontalPosition(width, anchor, bounds, gap, avoidAnchorHorizontally)
        val y = if (chooseSide(height, anchor, bounds, gap)) anchor.top - gap - height else anchor.bottom + gap
        return x to y.coerceIn(bounds.top, max(bounds.top, bounds.bottom - height))
    }

    /** Keeps a resized menu's top edge at [topY] (expanding downward first), shifting up only if it hits [bounds.bottom]. */
    fun positionFixedTop(
        width: Float,
        height: Float,
        topY: Float,
        anchor: Box,
        bounds: Box,
        gap: Float,
        avoidAnchorHorizontally: Boolean,
    ): Pair<Float, Float> {
        val x = horizontalPosition(width, anchor, bounds, gap, avoidAnchorHorizontally)
        val y = topY.coerceIn(bounds.top, max(bounds.top, bounds.bottom - height))
        return x to y
    }

    /** Available vertical room on the chosen side of [anchor] inside [bounds]. */
    fun availableHeight(anchor: Box, bounds: Box, gap: Float, above: Boolean): Float =
        if (above) (anchor.top - gap - bounds.top).coerceAtLeast(1f)
        else (bounds.bottom - (anchor.bottom + gap)).coerceAtLeast(1f)

    /** Keeps a resized menu on the same vertical side ([above]) of [anchor] so expanding never jumps across it. */
    fun positionFixedSide(
        width: Float,
        height: Float,
        anchor: Box,
        bounds: Box,
        gap: Float,
        above: Boolean,
    ): Pair<Float, Float> {
        val x = if (anchor.centerX > bounds.centerX) anchor.right - width else anchor.left
        val y = if (above) {
            (anchor.top - gap - height).coerceAtLeast(bounds.top)
        } else {
            (anchor.bottom + gap).coerceAtMost(max(bounds.top, bounds.bottom - height))
        }
        return x.coerceIn(bounds.left, max(bounds.left, bounds.right - width)) to y
    }
}
