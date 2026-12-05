package com.vpr.screenlate.core.common.language

/**
 * Shared filter for Tatar and Bashkir: beside a word's own entry, verb-ending results stay, whereas nominal-ending
 * results stay only when each stripped nominal suffix belongs to its rule's un-folded endings, matches the stem's
 * vowel harmony, and respects stem-adjacent consonant assimilation and voicing.
 */
internal object TurkicEntryFilter {
    private val STEM_VOICING = mapOf('п' to 'б', 'к' to 'г', 'ҡ' to 'ғ')

    fun keepsResultBesideEntry(
        matched: String,
        headword: String,
        ruleIds: List<String>,
        nominalRuleSuffixes: Map<String, Set<String>>,
        backVowels: Set<Char>,
        frontVowels: Set<Char>,
        voiceless: Set<Char>,
        nasals: Set<Char>,
    ): Boolean {
        val effectiveRules = ruleIds.filter { it != "dictionary form" }
        if (effectiveRules.isEmpty() || effectiveRules.any { it !in nominalRuleSuffixes }) return true

        val lowerMatched = matched.lowercase()
        val lowerHead = headword.lowercase()
        if (lowerMatched.length <= lowerHead.length) return false
        val suffix = lowerMatched.substring(lowerHead.length)
        if (!lowerMatched.startsWith(lowerHead)) {
            if (!lowerMatched.startsWith(lowerHead.dropLast(1))) return false
            val voiced = STEM_VOICING[lowerHead.last()] ?: return false
            if (lowerMatched[lowerHead.length - 1] != voiced) return false
            if (suffix.first() !in backVowels && suffix.first() !in frontVowels) return false
        }

        // Yomitan/Hoshidicts traces list outer-to-inner rules, so reversed is stem-outward; check both orders
        // so callers and tests with either trace direction behave consistently.
        val stemOutward = findStemOutwardSplit(suffix, effectiveRules.asReversed(), nominalRuleSuffixes)
            ?: findStemOutwardSplit(suffix, effectiveRules, nominalRuleSuffixes)
            ?: return false

        val lastStemVowel = lowerHead.lastOrNull { it in backVowels || it in frontVowels } ?: return false
        val isBack = lastStemVowel in backVowels
        val suffixVowels = suffix.filter { it in backVowels || it in frontVowels }
        if (suffixVowels.any { (it in backVowels) != isBack }) return false

        val (firstRule, firstSuffix) = stemOutward.first()
        val stemLast = lowerHead.last()
        val firstChar = firstSuffix.first()
        if (firstRule == "dative" || firstRule == "terminative" || firstRule == "until") {
            if (firstChar in setOf('к', 'ҡ') && stemLast !in voiceless) return false
            if (firstChar in setOf('г', 'ғ') && stemLast in voiceless) return false
        }
        if (firstRule == "locative" || firstRule == "ablative" || firstRule == "attributive locative" || firstRule == "equative") {
            if (firstChar == 'т' && stemLast !in voiceless) return false
            if (firstChar == 'д' && stemLast in voiceless) return false
        }
        if (firstRule == "plural" && firstChar == 'н' && stemLast !in nasals) return false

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
