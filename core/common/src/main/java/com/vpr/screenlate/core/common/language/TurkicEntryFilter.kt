package com.vpr.screenlate.core.common.language

/**
 * Shared filter for Tatar and Bashkir: beside a word's own entry, verb-ending results stay, whereas nominal-ending
 * results stay only when each stripped nominal suffix belongs to its rule's un-folded endings, matches the stem's
 * vowel harmony, and respects stem-adjacent consonant assimilation and voicing.
 */
internal object TurkicEntryFilter {
    data class NominalFilterConfig(
        val nominalRuleSuffixes: Map<String, Set<String>>,
        val backVowels: Set<Char>,
        val frontVowels: Set<Char>,
        val voiceless: Set<Char>,
        val nasals: Set<Char>,
    )

    private val STEM_VOICING = mapOf('п' to 'б', 'к' to 'г', 'ҡ' to 'ғ')
    private val VOICING_DT_RULES = setOf(
        "plural", "genitive", "accusative", "locative", "ablative", "attributive locative", "equative",
    )

    fun keepsResultBesideEntry(
        matched: String,
        headword: String,
        ruleIds: List<String>,
        config: NominalFilterConfig,
    ): Boolean {
        val effectiveRules = ruleIds.filter { it != "dictionary form" }
        if (effectiveRules.isEmpty() || effectiveRules.any { it !in config.nominalRuleSuffixes }) return true

        val lowerMatched = matched.lowercase()
        val lowerHead = headword.lowercase()
        if (lowerMatched.length <= lowerHead.length) return false
        val suffix = lowerMatched.substring(lowerHead.length)
        if (!lowerMatched.startsWith(lowerHead)) {
            if (!lowerMatched.startsWith(lowerHead.dropLast(1))) return false
            val voiced = STEM_VOICING[lowerHead.last()] ?: return false
            if (lowerMatched[lowerHead.length - 1] != voiced) return false
            if (suffix.first() !in config.backVowels && suffix.first() !in config.frontVowels) return false
        }

        // Yomitan/Hoshidicts traces list outer-to-inner rules, so reversed is stem-outward; check both orders
        // so callers and tests with either trace direction behave consistently.
        val stemOutward = findStemOutwardSplit(suffix, effectiveRules.asReversed(), config.nominalRuleSuffixes)
            ?: findStemOutwardSplit(suffix, effectiveRules, config.nominalRuleSuffixes)
            ?: return false

        val lastStemVowel = lowerHead.lastOrNull { it in config.backVowels || it in config.frontVowels } ?: return false
        val allowBack = lastStemVowel in config.backVowels
        val allowFront = lastStemVowel in config.frontVowels
        val suffixVowels = suffix.filter { it in config.backVowels || it in config.frontVowels }
        if (suffixVowels.isNotEmpty()) {
            val fitsBack = allowBack && suffixVowels.all { it in config.backVowels }
            val fitsFront = allowFront && suffixVowels.all { it in config.frontVowels }
            if (!fitsBack && !fitsFront) return false
        }

        val (firstRule, firstSuffix) = stemOutward.first()
        val stemLast = lowerHead.last()
        val firstChar = firstSuffix.first()
        if (firstRule == "dative" || firstRule == "terminative" || firstRule == "until") {
            if (firstChar in setOf('к', 'ҡ') && stemLast !in config.voiceless) return false
            if (firstChar in setOf('г', 'ғ') && stemLast in config.voiceless) return false
        }
        if (firstRule in VOICING_DT_RULES) {
            if (firstChar == 'т' && stemLast !in config.voiceless) return false
            if (firstChar == 'д' && stemLast in config.voiceless) return false
        }
        if (firstRule == "plural" && firstChar == 'н' && stemLast !in config.nasals) return false

        return true
    }

    private fun findStemOutwardSplit(
        suffix: String,
        rules: List<String>,
        nominalRuleSuffixes: Map<String, Set<String>>,
    ): List<Pair<String, String>>? {
        fun matchAt(pos: Int, ruleIndex: Int): List<Pair<String, String>>? {
            if (ruleIndex == rules.size) return if (pos == suffix.length) emptyList() else null
            val rule = rules[ruleIndex]
            val candidates = nominalRuleSuffixes[rule] ?: return null
            for (cand in candidates) {
                if (suffix.startsWith(cand, pos)) {
                    val rest = matchAt(pos + cand.length, ruleIndex + 1)
                    if (rest != null) return listOf(rule to cand) + rest
                }
            }
            return null
        }
        return matchAt(0, 0)
    }
}
