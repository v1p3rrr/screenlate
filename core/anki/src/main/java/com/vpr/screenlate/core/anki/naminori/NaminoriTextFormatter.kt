package com.vpr.screenlate.core.anki.naminori

/**
 * Plain-text conversion, length bounds, fallback rules, and display/URL validators for Naminori requests and responses.
 */
object NaminoriTextFormatter {
    const val MAX_JP = 60
    const val MAX_KANA = 60
    const val MAX_WRITTEN = 60
    const val MAX_RU = 1500
    const val MAX_SELECTION = 1500
    const val MAX_SNIPPET = 1000
    const val MAX_SOURCE_TITLE = 200
    const val MAX_SOURCE_URL = 2000

    private val STYLE_BLOCK = Regex("""<style\b[^>]*>[\s\S]*?</style>""", RegexOption.IGNORE_CASE)
    private val SCRIPT_BLOCK = Regex("""<script\b[^>]*>[\s\S]*?</script>""", RegexOption.IGNORE_CASE)
    private val BLOCK_BREAK = Regex("""(?:<br\s*/?>|</(?:p|div|li|tr|h[1-6])>)[ \t]*\r?\n?""", RegexOption.IGNORE_CASE)
    private val ANY_TAG = Regex("""<[^<>]*>""")
    private val ENTITY = Regex("""&(#x[0-9a-fA-F]+|#\d+|amp|lt|gt|quot|apos|nbsp);""")
    private val MULTI_NEWLINE = Regex("""\n{3,}""")
    private val MEDIA_PATH = Regex("""^/api/media/[A-Za-z0-9._-]{1,80}$""")
    private val UUID_PATTERN = Regex("""^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$""")

    /** Strips `<style>`/`<script>` blocks and HTML tags, converts block breaks to `\n`, and decodes HTML entities. */
    fun toPlainText(html: String): String {
        if (html.isEmpty()) return ""
        val withoutStyles = STYLE_BLOCK.replace(SCRIPT_BLOCK.replace(html, ""), "")
        val withBreaks = BLOCK_BREAK.replace(withoutStyles, "\n")
        val withoutTags = ANY_TAG.replace(withBreaks, "")
        val decoded = decodeEntities(withoutTags)
        val normalized = decoded
            .replace("\u0000", "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lines()
            .joinToString("\n") { it.trimEnd() }
        return MULTI_NEWLINE.replace(normalized, "\n\n").trim()
    }

    /** Truncates [text] to at most [maxChars] UTF-16 code units without splitting a surrogate pair. */
    fun truncate(text: String, maxChars: Int): String {
        if (maxChars <= 0) return ""
        if (text.length <= maxChars) return text
        var end = maxChars
        if (end > 0 && Character.isHighSurrogate(text[end - 1])) {
            end--
        }
        return text.substring(0, end)
    }

    fun formatAndTruncate(html: String, maxChars: Int): String =
        truncate(toPlainText(html), maxChars)

    /** Pure-kana words have an empty `{reading}` in Screenlate while Naminori requires a non-empty `kana`. */
    fun resolveKana(jp: String, kana: String): String =
        kana.ifBlank { jp }

    /** Naminori requires a non-empty fallback `ru`; substitute word or `-` when template/glossary yields blank. */
    fun resolveFallbackMeaning(ru: String, jp: String): String =
        ru.ifBlank { jp.ifBlank { "-" } }

    /**
     * Sends `written` (`frontOverride`) only when the lookup matched directly without deinflection rules,
     * differs from `jp`, and is non-blank.
     */
    fun resolveWritten(jp: String, matchedText: String?, hasDeinflectionTrace: Boolean): String? {
        if (hasDeinflectionTrace) return null
        val plain = matchedText?.let { truncate(toPlainText(it), MAX_WRITTEN) } ?: return null
        return plain.takeIf { it.isNotBlank() && it != jp }
    }

    /** Sanitizes server-returned display labels against control chars and BiDi override codepoints. */
    fun sanitizeDisplayText(raw: String, maxLength: Int = 200): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        var lastWasSpace = false
        for (ch in raw) {
            if (ch.isWhitespace()) {
                if (!lastWasSpace && sb.isNotEmpty()) {
                    sb.append(' ')
                    lastWasSpace = true
                }
                continue
            }
            if (isDisallowedDisplayChar(ch)) continue
            sb.append(ch)
            lastWasSpace = false
        }
        return truncate(sb.toString().trim(), maxLength)
    }

    private fun isDisallowedDisplayChar(ch: Char): Boolean {
        if (ch.isISOControl()) return true
        val code = ch.code
        return code in 0x202A..0x202E ||
            code in 0x2066..0x2069 ||
            code == 0x200E ||
            code == 0x200F ||
            code == 0x061C
    }

    /** Validates a `/api/media/...` path returned by `POST /api/media/store`. */
    fun isValidMediaPath(path: String): Boolean =
        MEDIA_PATH.matches(path) && !path.contains("..")

    /** Validates a Naminori deck or card UUID before inserting it into a URL. */
    fun isValidUuid(id: String): Boolean =
        UUID_PATTERN.matches(id)

    private fun decodeEntities(text: String): String = ENTITY.replace(text) { match ->
        when (val entity = match.groupValues[1]) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            "nbsp" -> " "
            else -> {
                val codePoint = when {
                    entity.startsWith("#x") -> entity.substring(2).toIntOrNull(16)
                    entity.startsWith("#") -> entity.substring(1).toIntOrNull(10)
                    else -> null
                }
                if (codePoint == null || codePoint <= 0 || codePoint > Character.MAX_CODE_POINT ||
                    (codePoint < 0x20 && codePoint != 0x09 && codePoint != 0x0A) ||
                    codePoint in 0xD800..0xDFFF
                ) {
                    match.value
                } else {
                    String(Character.toChars(codePoint))
                }
            }
        }
    }
}
