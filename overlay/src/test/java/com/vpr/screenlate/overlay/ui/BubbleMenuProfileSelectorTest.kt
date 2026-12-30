package com.vpr.screenlate.overlay.ui

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.geometry.Box
import org.junit.Test

class BubbleMenuProfileSelectorTest {

    @Test
    fun `ProfileSelector keeps options and forwards the selected profile id`() {
        val clicked = mutableListOf<String>()
        val options = listOf(
            BubbleMenu.ProfileOption("p1", "Anki Mining", "Mining · Lapis", selected = true),
            BubbleMenu.ProfileOption("p2", "Naminori", "Naminori · Anime", selected = false, warning = true),
        )
        val selector = BubbleMenu.ProfileSelector("Flashcards profile", "Expand profiles", "Collapse profiles", options) { id, _ ->
            clicked += id
        }
        assertThat(selector.label).isEqualTo("Flashcards profile")
        assertThat(selector.expandContentDescription).isEqualTo("Expand profiles")
        assertThat(selector.collapseContentDescription).isEqualTo("Collapse profiles")
        assertThat(selector.options).hasSize(2)
        assertThat(selector.options[0].selected).isTrue()
        assertThat(selector.options[1].warning).isTrue()
        selector.onSelect(selector.options[1].id) {}
        assertThat(clicked).containsExactly("p2")
    }

    @Test
    fun `expanded menu height re-clamps safely inside usable bounds`() {
        val bounds = Box(16f, 48f, 1064f, 2200f)
        val anchor = Box(800f, 1800f, 960f, 1960f)
        val (collapsedX, collapsedY) = MenuPlacement.position(480f, 360f, anchor, bounds, 8f)
        val (expandedX, expandedY) = MenuPlacement.position(480f, 900f, anchor, bounds, 8f)
        assertThat(collapsedX).isEqualTo(expandedX)
        assertThat(expandedY).isAtLeast(bounds.top)
        assertThat(expandedY + 900f).isAtMost(bounds.bottom)
        assertThat(expandedY).isLessThan(collapsedY)
    }

    @Test
    fun `positionFixedSide keeps expanded menu on the same vertical side and bounds availableHeight`() {
        val bounds = Box(16f, 48f, 1064f, 2200f)
        val anchor = Box(800f, 900f, 960f, 1060f)
        val gap = 8f
        val availAbove = MenuPlacement.availableHeight(anchor, bounds, gap, above = true)
        assertThat(availAbove).isEqualTo(844f)
        val (_, yAbove) = MenuPlacement.positionFixedSide(480f, availAbove, anchor, bounds, gap, above = true)
        assertThat(yAbove).isEqualTo(bounds.top)
        assertThat(yAbove).isLessThan(anchor.top)

        val availBelow = MenuPlacement.availableHeight(anchor, bounds, gap, above = false)
        assertThat(availBelow).isEqualTo(1132f)
        val (_, yBelow) = MenuPlacement.positionFixedSide(480f, 500f, anchor, bounds, gap, above = false)
        assertThat(yBelow).isEqualTo(anchor.bottom + gap)
        assertThat(yBelow).isGreaterThan(anchor.top)
    }

    @Test
    fun `chooseSide picks larger side even when neither fits and position clamps y`() {
        val bounds = Box(0f, 100f, 1000f, 900f)
        val anchorNearTop = Box(800f, 200f, 900f, 300f)
        // Height 750 fits neither above (100px) nor below (592px); bottom has more space.
        assertThat(MenuPlacement.chooseSide(750f, anchorNearTop, bounds, 8f)).isFalse()
        val (_, clampedY) = MenuPlacement.position(400f, 750f, anchorNearTop, bounds, 8f)
        assertThat(clampedY).isLessThan(anchorNearTop.top)
        // chooseSide still correctly reports below (false), not above.
        assertThat(MenuPlacement.availableHeight(anchorNearTop, bounds, 8f, above = false)).isEqualTo(592f)
    }
}
