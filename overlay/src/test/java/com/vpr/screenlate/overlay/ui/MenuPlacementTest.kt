package com.vpr.screenlate.overlay.ui

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.geometry.Box
import org.junit.Test

class MenuPlacementTest {

    private val screen = Box(0f, 0f, 1000f, 2000f)

    private fun bubble(centerX: Float, centerY: Float) = Box.fromCenter(centerX, centerY, 100f, 100f)

    @Test
    fun `opens above and to the right of a bubble on the left`() {
        assertThat(MenuPlacement.position(400f, 300f, bubble(100f, 500f), screen, 10f)).isEqualTo(50f to 140f)
    }

    @Test
    fun `opens below a bubble near the top`() {
        assertThat(MenuPlacement.position(400f, 300f, bubble(100f, 200f), screen, 10f)).isEqualTo(50f to 260f)
    }

    @Test
    fun `ends at the right side of a bubble on the right`() {
        val (x, _) = MenuPlacement.position(400f, 300f, bubble(900f, 500f), screen, 10f)
        assertThat(x).isEqualTo(550f)
    }

    @Test
    fun `opens above a bubble near the bottom`() {
        assertThat(MenuPlacement.position(400f, 300f, bubble(900f, 1800f), screen, 10f)).isEqualTo(550f to 1440f)
    }

    @Test
    fun `opens below a bubble partly above the bounds`() {
        // The bubble spans y -30..70: no room above, so the menu goes below it.
        val (_, y) = MenuPlacement.position(400f, 300f, bubble(500f, 20f), screen, 10f)
        assertThat(y).isEqualTo(80f)
    }

    @Test
    fun `takes the side with more room and stays on the screen when neither fits`() {
        val short = Box(0f, 0f, 1000f, 600f)
        assertThat(MenuPlacement.position(400f, 400f, bubble(100f, 200f), short, 10f)).isEqualTo(50f to 200f)
        assertThat(MenuPlacement.position(400f, 400f, bubble(100f, 400f), short, 10f)).isEqualTo(50f to 0f)
        // Equal room on both sides: above.
        assertThat(MenuPlacement.position(400f, 400f, bubble(100f, 300f), short, 10f)).isEqualTo(50f to 0f)
    }

    @Test
    fun `keeps a menu wider than the room from the left side of the screen`() {
        val (x, _) = MenuPlacement.position(1200f, 300f, bubble(900f, 500f), screen, 10f)
        assertThat(x).isEqualTo(0f)
    }

    @Test
    fun `stays inside the bounds when the bubble is partly off them`() {
        val (x, _) = MenuPlacement.position(400f, 300f, bubble(1000f, 500f), screen, 10f)
        assertThat(x).isEqualTo(600f)
    }

    @Test
    fun `avoids a docked bubble horizontally on both edges while keeping vertical side`() {
        val rightDocked = bubble(1000f, 1000f) // spans x 950..1050, y 950..1050
        val (rx, ry) = MenuPlacement.position(400f, 300f, rightDocked, screen, 10f, avoidAnchorHorizontally = true)
        assertThat(rx + 400f).isEqualTo(940f)
        assertThat(ry).isEqualTo(640f)
        assertThat(MenuPlacement.availableHorizontalSpace(rightDocked, screen, 10f)).isEqualTo(940f)

        val leftDocked = bubble(0f, 1000f) // spans x -50..50, y 950..1050
        val (lx, ly) = MenuPlacement.position(400f, 300f, leftDocked, screen, 10f, avoidAnchorHorizontally = true)
        assertThat(lx).isEqualTo(60f)
        assertThat(ly).isEqualTo(640f)
        assertThat(MenuPlacement.availableHorizontalSpace(leftDocked, screen, 10f)).isEqualTo(940f)
    }

    @Test
    fun `availableHorizontalSpace returns zero when no room beside bubble`() {
        val narrow = Box(0f, 0f, 100f, 1000f)
        val crowdedRight = Box(5f, 900f, 105f, 1000f) // centerX 55 > 50 (right side)
        assertThat(MenuPlacement.availableHorizontalSpace(crowdedRight, narrow, 10f)).isEqualTo(0f)
        val crowdedLeft = Box(-5f, 900f, 95f, 1000f) // centerX 45 <= 50 (left side)
        assertThat(MenuPlacement.availableHorizontalSpace(crowdedLeft, narrow, 10f)).isEqualTo(0f)
    }

    @Test
    fun `positionFixedTop expands downward first and shifts up only at the bottom edge`() {
        val rightDocked = bubble(1000f, 1200f) // spans x 950..1050, y 1150..1250
        val (x1, y1) = MenuPlacement.position(400f, 300f, rightDocked, screen, 10f, avoidAnchorHorizontally = true)
        assertThat(y1).isEqualTo(840f)

        // Expands from 300 to 900: fits below y1 (840 + 900 = 1740 <= 2000), so top stays fixed at 840.
        val (x2, y2) = MenuPlacement.positionFixedTop(
            width = 450f,
            height = 900f,
            topY = y1,
            anchor = rightDocked,
            bounds = screen,
            gap = 10f,
            avoidAnchorHorizontally = true,
        )
        assertThat(y2).isEqualTo(y1)
        assertThat(x2 + 450f).isEqualTo(940f)
        assertThat(x1 + 400f).isEqualTo(x2 + 450f)

        // Expands to 1500: overflows bottom (840 + 1500 = 2340 > 2000), so shifts up only by 340 -> y = 500.
        val (_, y3) = MenuPlacement.positionFixedTop(
            width = 450f,
            height = 1500f,
            topY = y1,
            anchor = rightDocked,
            bounds = screen,
            gap = 10f,
            avoidAnchorHorizontally = true,
        )
        assertThat(y3).isEqualTo(500f)
        assertThat(y3 + 1500f).isEqualTo(screen.bottom)

        // Taller than bounds: clamps top to bounds.top.
        val (_, yTall) = MenuPlacement.positionFixedTop(
            width = 450f,
            height = 2500f,
            topY = y1,
            anchor = rightDocked,
            bounds = screen,
            gap = 10f,
            avoidAnchorHorizontally = true,
        )
        assertThat(yTall).isEqualTo(screen.top)

        // Collapses back to original width/height: returns to original (x1, y1).
        val (xCollapsed, yCollapsed) = MenuPlacement.positionFixedTop(
            width = 400f,
            height = 300f,
            topY = y1,
            anchor = rightDocked,
            bounds = screen,
            gap = 10f,
            avoidAnchorHorizontally = true,
        )
        assertThat(xCollapsed).isEqualTo(x1)
        assertThat(yCollapsed).isEqualTo(y1)
    }

    @Test
    fun `positionFixedTop keeps left-docked menu clear horizontally and clamps oversized width`() {
        val leftDocked = bubble(0f, 1200f) // spans x -50..50
        val (x1, y1) = MenuPlacement.position(400f, 300f, leftDocked, screen, 10f, avoidAnchorHorizontally = true)
        assertThat(x1).isEqualTo(60f)
        assertThat(y1).isEqualTo(840f)

        val (x2, y2) = MenuPlacement.positionFixedTop(
            width = 500f,
            height = 900f,
            topY = y1,
            anchor = leftDocked,
            bounds = screen,
            gap = 10f,
            avoidAnchorHorizontally = true,
        )
        assertThat(x2).isEqualTo(60f)
        assertThat(y2).isEqualTo(y1)

        // Width exceeding availableHorizontalSpace (940) clamps safely to bounds.left/right.
        val (xWide, _) = MenuPlacement.position(1100f, 300f, leftDocked, screen, 10f, avoidAnchorHorizontally = true)
        assertThat(xWide).isEqualTo(screen.left)
    }
}
