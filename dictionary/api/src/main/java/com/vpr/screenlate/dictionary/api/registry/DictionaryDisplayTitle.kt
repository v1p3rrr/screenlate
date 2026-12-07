package com.vpr.screenlate.dictionary.api.registry

import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.languageName
import java.util.Locale

/**
 * Formats [DictionaryEntity.title] for app management screens while leaving stored database keys,
 * lookup popup badges, and backup identifiers unchanged.
 *
 * Recognised abbreviations and ISO language codes are expanded in English with the raw badge
 * name kept in parentheses so screens stay readable without losing the link to popup pills.
 */
fun DictionaryEntity.displayTitle(): String = formatDictionaryDisplayTitle(title)

/** Expands known cryptic dictionary titles and language codes in [rawTitle], keeping [rawTitle] in parentheses. */
fun formatDictionaryDisplayTitle(rawTitle: String): String {
    val trimmed = rawTitle.trim()
    if (trimmed.isEmpty()) return rawTitle
    val base = REVISION_SUFFIX.matchEntire(trimmed)?.groupValues?.get(1)?.trim() ?: trimmed
    val expanded = expandBaseTitle(base) ?: return rawTitle
    return "$expanded ($trimmed)"
}

private fun expandBaseTitle(base: String): String? {
    STATIC_EXPANSIONS[base]?.let { return it }

    WIKTIONARY_GLOSS_REGEX.matchEntire(base)?.let { match ->
        val src = englishLanguage(match.groupValues[1]) ?: return null
        val tgt = englishLanguage(match.groupValues[2]) ?: return null
        return "Wiktionary short translations: $src–$tgt"
    }

    WIKTIONARY_IPA_REGEX.matchEntire(base)?.let { match ->
        val src = englishLanguage(match.groupValues[1]) ?: return null
        return "Wiktionary: $src IPA"
    }

    WIKTIONARY_FORMS_REGEX.matchEntire(base)?.let { match ->
        val src = englishLanguage(match.groupValues[1]) ?: return null
        return "Wiktionary word forms: $src"
    }

    WIKTIONARY_PAIR_REGEX.matchEntire(base)?.let { match ->
        val src = englishLanguage(match.groupValues[1]) ?: return null
        val tgt = englishLanguage(match.groupValues[2]) ?: return null
        return "Wiktionary: $src–$tgt"
    }

    for ((prefix, label) in BILINGUAL_PREFIX_EXPANSIONS) {
        if (!base.startsWith(prefix)) continue
        val match = PAIR_SUFFIX_REGEX.matchEntire(base.removePrefix(prefix)) ?: continue
        val src = englishLanguage(match.groupValues[1]) ?: continue
        val tgt = englishLanguage(match.groupValues[2]) ?: continue
        if (prefix == FREEDICT_PREFIX && match.groupValues[1].equals("eo", ignoreCase = true) && match.groupValues[2].equals("en", ignoreCase = true)) {
            return "ESPDIC: $src–$tgt"
        }
        return "$label: $src–$tgt"
    }

    KRDICT_REGEX.matchEntire(base)?.let { match ->
        val tgt = englishLanguage(match.groupValues[1]) ?: return null
        return "Korean Learners' Dictionary: Korean–$tgt"
    }

    WORDFREQ_REGEX.matchEntire(base)?.let { match ->
        val lang = englishLanguage(match.groupValues[1].ifEmpty { match.groupValues[2] }) ?: return null
        return "Word frequency: $lang"
    }

    BIN_FORMS_REGEX.matchEntire(base)?.let { match ->
        val lang = englishLanguage(match.groupValues[1]) ?: return null
        return "Database of Modern Icelandic Inflections, word forms: $lang"
    }

    BIN_REGEX.matchEntire(base)?.let { match ->
        val lang = englishLanguage(match.groupValues[1]) ?: return null
        return "Database of Modern Icelandic Inflections: $lang"
    }

    for ((regex, label) in SINGLE_LANG_PAREN_PREFIXES) {
        val match = regex.matchEntire(base) ?: continue
        val lang = englishLanguage(match.groupValues[1]) ?: continue
        return "$label: $lang"
    }

    return null
}

private fun englishLanguage(rawCode: String): String? {
    val code = rawCode.lowercase(Locale.ROOT)
    if (code == "sh") return "Serbo-Croatian"
    if (code == "simple") return "Simple English"
    if (Language.of(code) != null) return languageName(code, Locale.ENGLISH)
    if (code !in ISO_LANGUAGES) return null
    val resolved = languageName(code, Locale.ENGLISH)
    return resolved.takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
}

private const val FREEDICT_PREFIX = "FreeDict "
private val ISO_LANGUAGES = Locale.getISOLanguages().toHashSet()
private val REVISION_SUFFIX = Regex("""^(.*?)\s+\[[^\]]+]$""")
private val PAIR_SUFFIX_REGEX = Regex("""^([a-z]{2,3})-([a-z]{2,3})$""", RegexOption.IGNORE_CASE)

private val WIKTIONARY_GLOSS_REGEX = Regex("""^(?:wty|kty)-([a-z]{2,3})-([a-z]{2,3}|simple)-gloss$""")
private val WIKTIONARY_IPA_REGEX = Regex("""^(?:wty|kty)-([a-z]{2,3})-ipa$""")
private val WIKTIONARY_FORMS_REGEX = Regex("""^(?:wty|kty)-([a-z]{2,3})(?:-[a-z]{2,3})?\s+\(forms\)$""")
private val WIKTIONARY_PAIR_REGEX = Regex("""^(?:wty|kty)-([a-z]{2,3})-([a-z]{2,3}|simple)$""")

private val KRDICT_REGEX = Regex("""^KRDICT ([A-Z]{2,3})$""")
private val WORDFREQ_REGEX = Regex("""^wordfreq (?:([a-z]{2,3})|\(([a-z]{2,3})\))$""")
private val BIN_FORMS_REGEX = Regex("""^BÍN ([a-z]{2,3}) \(forms\)$""")
private val BIN_REGEX = Regex("""^BÍN ([a-z]{2,3})$""")

private val BILINGUAL_PREFIX_EXPANSIONS = listOf(
    "BKRS " to "Big Chinese–Russian Dictionary",
    "MonWN " to "Mongolian WordNet",
    "OpenRussian " to "OpenRussian",
    "PanLex " to "PanLex",
    FREEDICT_PREFIX to "FreeDict",
    "Mueller 7 " to "Mueller 7th Edition",
    "Monier-Williams " to "Monier-Williams Dictionary",
)

private val SINGLE_LANG_PAREN_PREFIXES = listOf(
    Regex("""^Leipzig Corpora Collection \(([a-z]{2,3})\)$""") to "Leipzig Corpora Collection",
    Regex("""^Thai National Corpus \(([a-z]{2,3})\)$""") to "Thai National Corpus",
    Regex("""^rime-cantonese \(([a-z]{2,3})\)$""") to "Rime Cantonese frequency",
)

private val STATIC_EXPANSIONS = mapOf(
    "BCCWJ" to "Balanced Corpus of Contemporary Written Japanese",
    "ウェブ NWJC" to "NINJAL Web Japanese Corpus",
    "NWJC" to "NINJAL Web Japanese Corpus",
    "話し言葉 CSJ" to "Corpus of Spontaneous Japanese",
    "CSJ" to "Corpus of Spontaneous Japanese",
    "Conversation Corpus" to "Corpus of Everyday Japanese Conversation",
    "CEJC" to "Corpus of Everyday Japanese Conversation",
    "JPDBv2" to "JPDB Media Frequency",
    "JPDB v2.2" to "JPDB Media Frequency",
    "JLPT" to "Japanese Language Proficiency Test Levels",
    "JA Wikipedia" to "Japanese Wikipedia",
    "STDICT" to "Standard Korean Language Dictionary",
    "ESPDIC" to "Esperanto–English Dictionary",
    "Zaliznyak (gramdict)" to "Zaliznyak Grammatical Dictionary",
    "OpenRussian Zaliznyak" to "Zaliznyak Grammatical Dictionary",
    "jitai" to "Kanji Variant Forms",
    "Wiktionary漢字" to "Wiktionary Kanji",
    "青空文庫熟語" to "Aozora Bunko Kanji Compounds",
    "Words.hk 粵典" to "Words.hk Cantonese Dictionary",
    "Words.hk 粵典 漢字" to "Words.hk Cantonese Character Dictionary",
)
