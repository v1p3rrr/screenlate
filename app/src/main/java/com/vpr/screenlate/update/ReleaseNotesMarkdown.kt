package com.vpr.screenlate.update

/**
 * Lightweight parser for GitHub release notes Markdown. Supports headings, collapsible category sections
 * (`### Category` or standalone `**Category**`), bullet/numbered lists (with nested items), blockquotes, fenced code
 * blocks, dividers, and inline bold, italic, strikethrough, code and HTTP(S) links.
 */
object ReleaseNotesMarkdown {

    sealed interface Block {
        data class Heading(val level: Int, val inlines: List<Inline>) : Block
        data class Section(val title: List<Inline>, val blocks: List<Block>) : Block
        data class ListBlock(val ordered: Boolean, val items: List<ListItem>) : Block
        data class BlockQuote(val blocks: List<Block>) : Block
        data class CodeBlock(val code: String) : Block
        data class Paragraph(val inlines: List<Inline>) : Block
        data object Divider : Block
    }

    data class ListItem(
        val inlines: List<Inline>,
        val children: List<Block.ListBlock> = emptyList(),
    )

    sealed interface Inline {
        data class Text(val text: String) : Inline
        data class Bold(val children: List<Inline>) : Inline
        data class Italic(val children: List<Inline>) : Inline
        data class Strike(val children: List<Inline>) : Inline
        data class Code(val text: String) : Inline
        data class Link(val children: List<Inline>, val url: String) : Inline
    }

    private val HEADING_REGEX = Regex("""^(#{1,6})\s+(.+?)\s*#*\s*$""")
    private val DIVIDER_REGEX = Regex("""^([-*_])(?:\s*\1){2,}\s*$""")
    private val BULLET_REGEX = Regex("""^(\s*)[-*+]\s+(.*)$""")
    private val ORDERED_REGEX = Regex("""^(\s*)(\d+)[.)]\s+(.*)$""")
    private val BARE_URL_REGEX = Regex("""https?://[^\s<>()]+(?:\([^\s<>()]*\)[^\s<>()]*)*""", RegexOption.IGNORE_CASE)
    private val REDUNDANT_TITLES = setOf("changes", "what's new", "whats new")

    fun parse(markdown: String?): List<Block> {
        if (markdown.isNullOrBlank()) return emptyList()
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').lines()
        val rawBlocks = parseBlocks(lines, 0, lines.size)
        val trimmed = dropLeadingIntroHeading(rawBlocks)
        return groupSections(trimmed)
    }

    private fun dropLeadingIntroHeading(blocks: List<Block>): List<Block> {
        val first = blocks.firstOrNull() as? Block.Heading ?: return blocks
        val text = plainText(first.inlines).trim().lowercase().trimEnd(':')
        return if (text in REDUNDANT_TITLES) blocks.drop(1) else blocks
    }

    private fun parseBlocks(lines: List<String>, start: Int, end: Int): List<Block> {
        val out = ArrayList<Block>()
        var index = start
        while (index < end) {
            val line = lines[index]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                index++
                continue
            }

            // Fenced code block
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                val fence = if (trimmed.startsWith("```")) "```" else "~~~"
                index++
                val codeLines = ArrayList<String>()
                while (index < end && !lines[index].trim().startsWith(fence)) {
                    codeLines.add(lines[index])
                    index++
                }
                if (index < end) index++
                out.add(Block.CodeBlock(codeLines.joinToString("\n")))
                continue
            }

            // Horizontal rule
            if (DIVIDER_REGEX.matches(trimmed)) {
                out.add(Block.Divider)
                index++
                continue
            }

            // Heading
            HEADING_REGEX.matchEntire(trimmed)?.let { match ->
                val level = match.groupValues[1].length
                val content = match.groupValues[2].trim()
                out.add(Block.Heading(level, parseInlines(content)))
                index++
                continue
            }

            // Blockquote
            if (trimmed.startsWith(">")) {
                val quoteLines = ArrayList<String>()
                while (index < end) {
                    val current = lines[index].trimStart()
                    if (!current.startsWith(">")) break
                    quoteLines.add(current.removePrefix(">").removePrefix(" "))
                    index++
                }
                val inner = parseBlocks(quoteLines, 0, quoteLines.size)
                if (inner.isNotEmpty()) out.add(Block.BlockQuote(inner))
                continue
            }

            // Bullet or ordered list
            if (BULLET_REGEX.matches(line) || ORDERED_REGEX.matches(line)) {
                val (listBlock, nextIndex) = parseList(lines, index, end)
                out.add(listBlock)
                index = nextIndex
                continue
            }

            // Paragraph (collect contiguous lines up to a blank line or another block opener)
            val paragraphLines = ArrayList<String>()
            while (index < end) {
                val current = lines[index]
                val currentTrimmed = current.trim()
                if (currentTrimmed.isEmpty()) break
                if (paragraphLines.isNotEmpty() && isBlockOpener(current, currentTrimmed)) break
                paragraphLines.add(currentTrimmed)
                index++
            }
            if (paragraphLines.isNotEmpty()) {
                out.add(Block.Paragraph(parseInlines(paragraphLines.joinToString(" "))))
            }
        }
        return out
    }

    private fun isBlockOpener(line: String, trimmed: String): Boolean =
        trimmed.startsWith("```") ||
            trimmed.startsWith("~~~") ||
            DIVIDER_REGEX.matches(trimmed) ||
            HEADING_REGEX.matches(trimmed) ||
            trimmed.startsWith(">") ||
            BULLET_REGEX.matches(line) ||
            ORDERED_REGEX.matches(line)

    private fun parseList(lines: List<String>, start: Int, end: Int): Pair<Block.ListBlock, Int> {
        val firstMatch = BULLET_REGEX.matchEntire(lines[start]) ?: ORDERED_REGEX.matchEntire(lines[start])!!
        val baseIndent = firstMatch.groupValues[1].length
        val ordered = ORDERED_REGEX.matches(lines[start])
        val items = ArrayList<ListItem>()
        var index = start

        while (index < end) {
            val line = lines[index]
            if (line.isBlank()) {
                // Allow a single blank line inside a list only if the next non-blank line continues at >= baseIndent.
                var lookahead = index + 1
                while (lookahead < end && lines[lookahead].isBlank()) lookahead++
                if (lookahead >= end) break
                val nextLine = lines[lookahead]
                val nextMatch = BULLET_REGEX.matchEntire(nextLine) ?: ORDERED_REGEX.matchEntire(nextLine)
                if (nextMatch != null && nextMatch.groupValues[1].length >= baseIndent) {
                    index = lookahead
                    continue
                }
                break
            }

            val bullet = BULLET_REGEX.matchEntire(line)
            val numbered = if (bullet == null) ORDERED_REGEX.matchEntire(line) else null
            val match = bullet ?: numbered
            if (match == null) {
                // Continuation line for the previous item if indented, else end of list.
                val indent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
                if (indent > baseIndent && items.isNotEmpty() && !isBlockOpener(line, line.trim())) {
                    val last = items.removeAt(items.lastIndex)
                    val extra = listOf(Inline.Text(" ")) + parseInlines(line.trim())
                    items.add(last.copy(inlines = mergeAdjacentText(last.inlines + extra)))
                    index++
                    continue
                }
                break
            }

            val indent = match.groupValues[1].length
            if (indent < baseIndent) break
            if (indent > baseIndent) {
                if (items.isEmpty()) break
                val (nested, nextIndex) = parseList(lines, index, end)
                val last = items.removeAt(items.lastIndex)
                items.add(last.copy(children = last.children + nested))
                index = nextIndex
                continue
            }

            val itemOrdered = bullet == null
            if (itemOrdered != ordered) break

            val content = if (bullet != null) bullet.groupValues[2] else numbered!!.groupValues[3]
            items.add(ListItem(parseInlines(content.trim())))
            index++
        }

        return Block.ListBlock(ordered, items) to index
    }

    /**
     * Groups `### Heading` (and `## Heading` after intro) or standalone `**Category**` paragraphs followed by lists
     * into collapsible [Block.Section]s, keeping trailing uncategorized paragraphs outside the final section.
     */
    private fun groupSections(blocks: List<Block>): List<Block> {
        val result = ArrayList<Block>()
        var i = 0
        while (i < blocks.size) {
            val current = blocks[i]
            when {
                current is Block.Heading && current.level >= 2 -> {
                    val sectionBlocks = ArrayList<Block>()
                    var j = i + 1
                    while (j < blocks.size) {
                        val next = blocks[j]
                        if (next is Block.Heading && next.level <= current.level) break
                        if (next is Block.Divider) break
                        if (isBoldCategoryParagraph(next) && j + 1 < blocks.size && blocks[j + 1] is Block.ListBlock) break
                        sectionBlocks.add(next)
                        j++
                    }
                    if (sectionBlocks.isNotEmpty()) {
                        result.add(Block.Section(current.inlines, groupSections(sectionBlocks)))
                        i = j
                    } else {
                        result.add(current)
                        i++
                    }
                }
                isBoldCategoryParagraph(current) && i + 1 < blocks.size && blocks[i + 1] is Block.ListBlock -> {
                    val title = extractBoldHeaderInlines(current as Block.Paragraph)
                    val sectionBlocks = ArrayList<Block>()
                    var j = i + 1
                    while (j < blocks.size && blocks[j] is Block.ListBlock) {
                        sectionBlocks.add(blocks[j])
                        j++
                    }
                    result.add(Block.Section(title, sectionBlocks))
                    i = j
                }
                else -> {
                    result.add(current)
                    i++
                }
            }
        }
        return result
    }

    private fun isBoldCategoryParagraph(block: Block): Boolean {
        val paragraph = block as? Block.Paragraph ?: return false
        return paragraph.inlines.size == 1 && paragraph.inlines[0] is Inline.Bold
    }

    private fun extractBoldHeaderInlines(paragraph: Block.Paragraph): List<Inline> {
        val bold = paragraph.inlines.singleOrNull() as? Inline.Bold ?: return paragraph.inlines
        return bold.children
    }

    internal fun parseInlines(text: String): List<Inline> {
        if (text.isEmpty()) return emptyList()
        val raw = parseInlineRange(text, 0, text.length)
        return mergeAdjacentText(raw)
    }

    private fun parseInlineRange(text: String, start: Int, end: Int): List<Inline> {
        val result = ArrayList<Inline>()
        val buffer = StringBuilder()

        fun flushBuffer() {
            if (buffer.isNotEmpty()) {
                result.add(Inline.Text(buffer.toString()))
                buffer.clear()
            }
        }

        var i = start
        while (i < end) {
            val ch = text[i]

            // Backslash escape for ASCII punctuation
            if (ch == '\\' && i + 1 < end && text[i + 1] in ESCAPABLE) {
                buffer.append(text[i + 1])
                i += 2
                continue
            }

            // Inline code `...`
            if (ch == '`') {
                val close = text.indexOf('`', i + 1)
                if (close != -1 && close < end) {
                    flushBuffer()
                    result.add(Inline.Code(text.substring(i + 1, close)))
                    i = close + 1
                    continue
                }
            }

            // Markdown link [label](url)
            if (ch == '[') {
                val parsedLink = tryParseLink(text, i, end)
                if (parsedLink != null) {
                    val (labelStart, labelEnd, url, nextPos) = parsedLink
                    flushBuffer()
                    val children = parseInlineRange(text, labelStart, labelEnd)
                    if (isSafeUrl(url)) {
                        result.add(Inline.Link(children, url))
                    } else {
                        result.addAll(children)
                    }
                    i = nextPos
                    continue
                }
            }

            // Bold+italic ***...*** or ___...___
            if (i + 2 < end && ((ch == '*' && text[i + 1] == '*' && text[i + 2] == '*') ||
                    (ch == '_' && text[i + 1] == '_' && text[i + 2] == '_' && isWordBoundaryBefore(text, i)))
            ) {
                val marker = text.substring(i, i + 3)
                val close = findClosingDelimiter(text, i + 3, end, marker, requireBoundary = ch == '_')
                if (close != -1 && close > i + 3) {
                    flushBuffer()
                    result.add(Inline.Bold(listOf(Inline.Italic(parseInlineRange(text, i + 3, close)))))
                    i = close + 3
                    continue
                }
            }

            // Bold **...** or __...__
            if (i + 1 < end && ((ch == '*' && text[i + 1] == '*') ||
                    (ch == '_' && text[i + 1] == '_' && isWordBoundaryBefore(text, i)))
            ) {
                val marker = text.substring(i, i + 2)
                val close = findClosingDelimiter(text, i + 2, end, marker, requireBoundary = ch == '_')
                if (close != -1 && close > i + 2) {
                    flushBuffer()
                    result.add(Inline.Bold(parseInlineRange(text, i + 2, close)))
                    i = close + 2
                    continue
                }
            }

            // Strikethrough ~~...~~
            if (i + 1 < end && ch == '~' && text[i + 1] == '~') {
                val close = findClosingDelimiter(text, i + 2, end, "~~", requireBoundary = false)
                if (close != -1 && close > i + 2) {
                    flushBuffer()
                    result.add(Inline.Strike(parseInlineRange(text, i + 2, close)))
                    i = close + 2
                    continue
                }
            }

            // Italic *...* or _..._
            if (ch == '*' || (ch == '_' && isWordBoundaryBefore(text, i))) {
                val close = findClosingDelimiter(text, i + 1, end, ch.toString(), requireBoundary = ch == '_')
                if (close != -1 && close > i + 1 && !text[i + 1].isWhitespace() && !text[close - 1].isWhitespace()) {
                    flushBuffer()
                    result.add(Inline.Italic(parseInlineRange(text, i + 1, close)))
                    i = close + 1
                    continue
                }
            }

            // Bare URL https://... or http://...
            if ((ch == 'h' || ch == 'H') &&
                (text.startsWith("https://", i, ignoreCase = true) || text.startsWith("http://", i, ignoreCase = true)) &&
                isWordBoundaryBefore(text, i)
            ) {
                val match = BARE_URL_REGEX.matchAt(text.subSequence(0, end), i)
                if (match != null) {
                    val url = trimTrailingUrlPunctuation(match.value)
                    if (isSafeUrl(url)) {
                        flushBuffer()
                        result.add(Inline.Link(listOf(Inline.Text(url)), url))
                        i += url.length
                        continue
                    }
                }
            }

            buffer.append(ch)
            i++
        }
        flushBuffer()
        return result
    }

    private data class ParsedLink(val labelStart: Int, val labelEnd: Int, val url: String, val nextPos: Int)

    private fun tryParseLink(text: String, openBracket: Int, end: Int): ParsedLink? {
        var i = openBracket + 1
        var depth = 1
        while (i < end && depth > 0) {
            when (text[i]) {
                '\\' -> i += 2
                '`' -> {
                    val closeCode = text.indexOf('`', i + 1)
                    i = if (closeCode != -1 && closeCode < end) closeCode + 1 else i + 1
                }
                '[' -> {
                    depth++
                    i++
                }
                ']' -> {
                    depth--
                    if (depth == 0) break
                    i++
                }
                else -> i++
            }
        }
        if (depth != 0 || i + 1 >= end || text[i + 1] != '(') return null
        val labelEnd = i
        var urlCursor = i + 2
        var parenDepth = 1
        while (urlCursor < end && parenDepth > 0) {
            when (text[urlCursor]) {
                '\\' -> urlCursor += 2
                '(' -> {
                    parenDepth++
                    urlCursor++
                }
                ')' -> {
                    parenDepth--
                    if (parenDepth == 0) break
                    urlCursor++
                }
                else -> urlCursor++
            }
        }
        if (parenDepth != 0) return null
        val url = text.substring(i + 2, urlCursor).trim()
        if (url.isEmpty() || url.any { it.isWhitespace() }) return null
        return ParsedLink(openBracket + 1, labelEnd, url, urlCursor + 1)
    }

    private fun findClosingDelimiter(
        text: String,
        from: Int,
        end: Int,
        marker: String,
        requireBoundary: Boolean,
    ): Int {
        var i = from
        while (i + marker.length <= end) {
            if (text[i] == '\\') {
                i += 2
                continue
            }
            if (text[i] == '`') {
                val closeCode = text.indexOf('`', i + 1)
                if (closeCode != -1 && closeCode < end) {
                    i = closeCode + 1
                    continue
                }
            }
            if (text.startsWith(marker, i) && i + marker.length <= end) {
                // Do not match '**' as closing '*' when looking for single '*'
                if (marker.length == 1 && i + 1 < end && text[i + 1] == marker[0]) {
                    i += 2
                    continue
                }
                // For '**' / '__' hitting '***' / '___', consume inner single delimiter first.
                if (marker.length == 2 && i + 2 < end && text[i + 2] == marker[0]) {
                    i++
                    continue
                }
                if (!requireBoundary || isWordBoundaryAfter(text, i + marker.length, end)) {
                    return i
                }
            }
            i++
        }
        return -1
    }

    private fun isWordBoundaryBefore(text: String, index: Int): Boolean =
        index == 0 || !text[index - 1].isLetterOrDigit()

    private fun isWordBoundaryAfter(text: String, afterIndex: Int, end: Int): Boolean =
        afterIndex >= end || !text[afterIndex].isLetterOrDigit()

    private fun trimTrailingUrlPunctuation(url: String): String {
        var end = url.length
        while (end > 0) {
            val c = url[end - 1]
            if (c in ".,;:!?'\"") {
                end--
            } else if (c == ')' && url.substring(0, end).count { it == '(' } < url.substring(0, end).count { it == ')' }) {
                end--
            } else {
                break
            }
        }
        return url.substring(0, end)
    }

    private fun isSafeUrl(url: String): Boolean =
        url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

    private fun mergeAdjacentText(inlines: List<Inline>): List<Inline> {
        if (inlines.size < 2) return inlines
        val merged = ArrayList<Inline>(inlines.size)
        for (inline in inlines) {
            val prev = merged.lastOrNull()
            if (inline is Inline.Text && prev is Inline.Text) {
                merged[merged.lastIndex] = Inline.Text(prev.text + inline.text)
            } else {
                merged.add(inline)
            }
        }
        return merged
    }

    internal fun plainText(inlines: List<Inline>): String = buildString {
        for (inline in inlines) {
            when (inline) {
                is Inline.Text -> append(inline.text)
                is Inline.Bold -> append(plainText(inline.children))
                is Inline.Italic -> append(plainText(inline.children))
                is Inline.Strike -> append(plainText(inline.children))
                is Inline.Code -> append(inline.text)
                is Inline.Link -> append(plainText(inline.children))
            }
        }
    }

    private const val ESCAPABLE = """\*_`[]()~>#+-."""
}
