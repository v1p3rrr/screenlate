package com.vpr.screenlate.update

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.update.ReleaseNotesMarkdown.Block
import com.vpr.screenlate.update.ReleaseNotesMarkdown.Inline
import com.vpr.screenlate.update.ReleaseNotesMarkdown.ListItem
import org.junit.Test

class ReleaseNotesMarkdownTest {

    @Test
    fun `parses v120 style release notes with collapsible bold categories and trailing paragraphs`() {
        val markdown = """
            ## What's new

            **Dictionary & Lookup**

            - Collapsible dictionary sections in the popup.
            - Tap words inside definitions to look them up, plus improved `form_of` matching.

            **App, Camera & Languages**

            - Live search across all settings categories.

            Bug fixes and stability improvements.

            Download `arm64-v8a` for most phones, `armeabi-v7a` for older 32-bit devices.
        """.trimIndent()

        val blocks = ReleaseNotesMarkdown.parse(markdown)

        assertThat(blocks).hasSize(4)
        val firstSection = blocks[0] as Block.Section
        assertThat(firstSection.title).containsExactly(Inline.Text("Dictionary & Lookup"))
        val firstList = firstSection.blocks.single() as Block.ListBlock
        assertThat(firstList.ordered).isFalse()
        assertThat(firstList.items).hasSize(2)
        assertThat(firstList.items[1].inlines).containsExactly(
            Inline.Text("Tap words inside definitions to look them up, plus improved "),
            Inline.Code("form_of"),
            Inline.Text(" matching."),
        ).inOrder()

        val secondSection = blocks[1] as Block.Section
        assertThat(secondSection.title).containsExactly(Inline.Text("App, Camera & Languages"))

        val trailingBugFixes = blocks[2] as Block.Paragraph
        assertThat(ReleaseNotesMarkdown.plainText(trailingBugFixes.inlines))
            .isEqualTo("Bug fixes and stability improvements.")

        val trailingDownload = blocks[3] as Block.Paragraph
        assertThat(trailingDownload.inlines).containsExactly(
            Inline.Text("Download "),
            Inline.Code("arm64-v8a"),
            Inline.Text(" for most phones, "),
            Inline.Code("armeabi-v7a"),
            Inline.Text(" for older 32-bit devices."),
        ).inOrder()
    }

    @Test
    fun `parses subheadings into collapsible sections and keeps standalone paragraphs`() {
        val markdown = """
            ## Changes

            ### Fixed
            - Crash on startup
            - Missing *italic* and **bold** text

            ### Added
            1. First item
            2. Second item
              - Nested bullet
        """.trimIndent()

        val blocks = ReleaseNotesMarkdown.parse(markdown)
        assertThat(blocks).hasSize(2)

        val fixed = blocks[0] as Block.Section
        assertThat(ReleaseNotesMarkdown.plainText(fixed.title)).isEqualTo("Fixed")
        val fixedList = fixed.blocks.single() as Block.ListBlock
        assertThat(fixedList.items[1].inlines).containsExactly(
            Inline.Text("Missing "),
            Inline.Italic(listOf(Inline.Text("italic"))),
            Inline.Text(" and "),
            Inline.Bold(listOf(Inline.Text("bold"))),
            Inline.Text(" text"),
        ).inOrder()

        val added = blocks[1] as Block.Section
        assertThat(ReleaseNotesMarkdown.plainText(added.title)).isEqualTo("Added")
        val addedList = added.blocks.single() as Block.ListBlock
        assertThat(addedList.ordered).isTrue()
        assertThat(addedList.items[1]).isEqualTo(
            ListItem(
                inlines = listOf(Inline.Text("Second item")),
                children = listOf(Block.ListBlock(ordered = false, items = listOf(ListItem(listOf(Inline.Text("Nested bullet")))))),
            ),
        )
    }

    @Test
    fun `parses inline code, links, bold italic nesting, blockquotes and code blocks`() {
        val markdown = """
            > Note with [GitHub](https://github.com/v1p3rrr/screenlate) and https://example.com/a(b).

            ```
            val x = 1
            ```

            ---

            Text with **bold *italic*** and `snake_case_name` and ~~old~~.
        """.trimIndent()

        val blocks = ReleaseNotesMarkdown.parse(markdown)
        assertThat(blocks).hasSize(4)

        val quote = blocks[0] as Block.BlockQuote
        val quoteParagraph = quote.blocks.single() as Block.Paragraph
        assertThat(quoteParagraph.inlines).containsExactly(
            Inline.Text("Note with "),
            Inline.Link(listOf(Inline.Text("GitHub")), "https://github.com/v1p3rrr/screenlate"),
            Inline.Text(" and "),
            Inline.Link(listOf(Inline.Text("https://example.com/a(b)")), "https://example.com/a(b)"),
            Inline.Text("."),
        ).inOrder()

        assertThat(blocks[1]).isEqualTo(Block.CodeBlock("val x = 1"))
        assertThat(blocks[2]).isEqualTo(Block.Divider)

        val paragraph = blocks[3] as Block.Paragraph
        assertThat(paragraph.inlines).containsExactly(
            Inline.Text("Text with "),
            Inline.Bold(listOf(Inline.Text("bold "), Inline.Italic(listOf(Inline.Text("italic"))))),
            Inline.Text(" and "),
            Inline.Code("snake_case_name"),
            Inline.Text(" and "),
            Inline.Strike(listOf(Inline.Text("old"))),
            Inline.Text("."),
        ).inOrder()
    }

    @Test
    fun `ignores unsafe link schemes and preserves label text`() {
        val blocks = ReleaseNotesMarkdown.parse("[click](javascript:alert(1)) and **only bold**")
        assertThat(blocks).containsExactly(
            Block.Paragraph(
                listOf(
                    Inline.Text("click and "),
                    Inline.Bold(listOf(Inline.Text("only bold"))),
                ),
            ),
        )
    }

    @Test
    fun `returns empty list for null or blank notes`() {
        assertThat(ReleaseNotesMarkdown.parse(null)).isEmpty()
        assertThat(ReleaseNotesMarkdown.parse("   \n  ")).isEmpty()
    }

    @Test
    fun `handles bare urls inside bold, brackets inside link code spans, and list continuations`() {
        val markdown = """
            **https://example.com/release** and [`arr[0]`](https://example.com/docs).

            - First line
              continued here
        """.trimIndent()

        val blocks = ReleaseNotesMarkdown.parse(markdown)
        assertThat(blocks).hasSize(2)

        val p = blocks[0] as Block.Paragraph
        assertThat(p.inlines).containsExactly(
            Inline.Bold(listOf(Inline.Link(listOf(Inline.Text("https://example.com/release")), "https://example.com/release"))),
            Inline.Text(" and "),
            Inline.Link(listOf(Inline.Code("arr[0]")), "https://example.com/docs"),
            Inline.Text("."),
        ).inOrder()

        val list = blocks[1] as Block.ListBlock
        assertThat(list.items.single().inlines).containsExactly(Inline.Text("First line continued here"))
    }
}
