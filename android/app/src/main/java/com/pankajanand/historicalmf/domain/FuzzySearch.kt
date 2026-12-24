package com.pankajanand.historicalmf.domain

import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * Dependency-free fuzzy matcher tailored for Indian mutual fund names containing
 * hyphens, ampersands (&), parentheses, slashes, dots, and inconsistent spacing.
 */
object FuzzySearch {

    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
    private val WHITESPACE_REGEX = Regex("\\s+")

    // Common shorthand expansions in Indian MF queries
    private val ALIASES = mapOf(
        "absl" to "aditya birla sun life",
        "birla" to "aditya birla",
        "ppfas" to "parag parikh",
        "icici" to "icici prudential",
        "motilal" to "motilal oswal",
        "nippon" to "nippon india",
        "elss" to "elss",
        "baf" to "balanced advantage",
        "gilt" to "gilt",
        "mf" to "mutual fund"
    )

    fun normalize(text: String): String {
        return text
            .lowercase(Locale.ENGLISH)
            .replace("&", " and ")
            .replace(NON_ALNUM_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    fun compact(text: String): String {
        return text
            .lowercase(Locale.ENGLISH)
            .replace("&", "and")
            .replace(NON_ALNUM_REGEX, "")
    }

    private fun tokenize(normalized: String): List<String> {
        if (normalized.isEmpty()) return emptyList()
        return normalized.split(' ').filter { it.isNotEmpty() }
    }

    private fun expandQuery(rawQuery: String): String {
        val tokens = tokenize(normalize(rawQuery))
        return tokens.joinToString(" ") { ALIASES[it] ?: it }
    }

    /**
     * Returns a positive relevance score if [scheme] matches [rawQuery], or 0 if it does not match.
     * Higher score means better match.
     */
    fun scoreScheme(rawQuery: String, scheme: Scheme): Int {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return 1

        val qNorm = normalize(trimmed)
        if (qNorm.isEmpty()) return 1
        val qCompact = compact(trimmed)
        val qExpandedNorm = expandQuery(trimmed)

        val codeStr = scheme.schemeCode.toString()
        val isinP = scheme.isinPayout.lowercase(Locale.ENGLISH)
        val isinR = scheme.isinReinvestment.lowercase(Locale.ENGLISH)

        // Exact scheme code or ISIN match gets top priority
        if (codeStr == trimmed) return 2000
        if (codeStr.contains(trimmed) && trimmed.all { it.isDigit() }) return 1400
        if (isinP.isNotEmpty() && isinP.equals(trimmed, ignoreCase = true)) return 1900
        if (isinR.isNotEmpty() && isinR.equals(trimmed, ignoreCase = true)) return 1900
        if ((isinP.isNotEmpty() && isinP.contains(qCompact)) || (isinR.isNotEmpty() && isinR.contains(qCompact))) {
            return 1250
        }

        val nameNorm = normalize(scheme.schemeName)
        val nameCompact = compact(scheme.schemeName)
        val combinedNorm = normalize("${scheme.schemeName} ${scheme.amc} ${scheme.category} ${scheme.plan} ${scheme.optionType}")
        val combinedCompact = compact("${scheme.schemeName}${scheme.amc}${scheme.category}${scheme.plan}${scheme.optionType}")

        // Direct substring hits (special chars ignored)
        if (nameNorm == qNorm || nameNorm == qExpandedNorm) return 1600
        if (nameNorm.startsWith(qNorm) || nameNorm.startsWith(qExpandedNorm)) return 1100
        if (nameNorm.contains(qNorm) || nameNorm.contains(qExpandedNorm)) return 900
        if (qCompact.length >= 3 && nameCompact.contains(qCompact)) return 820
        if (combinedNorm.contains(qNorm) || combinedNorm.contains(qExpandedNorm)) return 720
        if (qCompact.length >= 4 && combinedCompact.contains(qCompact)) return 660

        // Multi-token fuzzy matching (order-independent + edit distance tolerance)
        val queryTokens = tokenize(qNorm)
        val candidateTokens = tokenize(combinedNorm)
        val nameTokens = tokenize(nameNorm)
        if (queryTokens.isEmpty() || candidateTokens.isEmpty()) return 0

        var totalScore = 0
        for (qt in queryTokens) {
            val tokenToMatch = ALIASES[qt]
            val subTokens = if (tokenToMatch != null && tokenToMatch.contains(' ')) tokenize(tokenToMatch) else listOf(qt)

            var bestSubSum = 0
            var allSubsMatched = true
            for (st in subTokens) {
                val subScore = scoreSingleToken(st, nameTokens, candidateTokens, nameCompact, combinedCompact)
                if (subScore == 0) {
                    allSubsMatched = false
                    break
                }
                bestSubSum += subScore
            }

            if (allSubsMatched && subTokens.isNotEmpty()) {
                totalScore += bestSubSum / subTokens.size
                continue
            }

            // Fallback: try raw token directly if alias expansion didn't match
            val rawScore = scoreSingleToken(qt, nameTokens, candidateTokens, nameCompact, combinedCompact)
            if (rawScore == 0) {
                // Allow a single-token acronym/subsequence match only for whole single-word query
                if (queryTokens.size == 1 && isInitialsOrSubsequenceMatch(qt, nameTokens)) {
                    return 300
                }
                return 0
            }
            totalScore += rawScore
        }

        // Small tie-breaker boost for Direct Growth plans when scores tie
        if (scheme.plan == "Direct") totalScore += 15
        if (scheme.optionType.trim().equals("Growth", ignoreCase = true)) totalScore += 10
        return totalScore
    }

    private fun scoreSingleToken(
        qt: String,
        nameTokens: List<String>,
        candidateTokens: List<String>,
        nameCompact: String,
        combinedCompact: String
    ): Int {
        var best = 0

        // Exact token match in name
        for (nt in nameTokens) {
            when {
                nt == qt -> best = maxOf(best, 220)
                nt.startsWith(qt) -> best = maxOf(best, 180)
                qt.length >= 3 && nt.contains(qt) -> best = maxOf(best, 140)
            }
        }
        if (best >= 180) return best

        // Check compact name (e.g., "midcap" matches "mid cap" / "Mid-Cap")
        if (qt.length >= 3 && nameCompact.contains(qt)) {
            best = maxOf(best, 165)
        }
        if (best >= 165) return best

        // Check other metadata tokens (AMC, category, plan, option)
        for (ct in candidateTokens) {
            when {
                ct == qt -> best = maxOf(best, 130)
                ct.startsWith(qt) -> best = maxOf(best, 110)
                qt.length >= 3 && ct.contains(qt) -> best = maxOf(best, 90)
            }
        }
        if (best >= 90) return best

        if (qt.length >= 4 && combinedCompact.contains(qt)) {
            best = maxOf(best, 85)
        }

        // Typo tolerance via Damerau-Levenshtein edit distance
        val maxDist = when {
            qt.length <= 2 -> 0
            qt.length <= 5 -> 1
            else -> 2
        }
        if (maxDist > 0) {
            for (i in candidateTokens.indices) {
                val ct = candidateTokens[i]
                if (abs(ct.length - qt.length) <= maxDist + 2) {
                    val dist = damerauLevenshtein(qt, ct, maxDist)
                    if (dist <= maxDist) {
                        val typoScore = (105 - dist * 25).coerceAtLeast(45)
                        best = maxOf(best, typoScore)
                    } else if (ct.length > qt.length && abs(ct.length - qt.length) <= 4) {
                        val prefixLen = min(ct.length, qt.length + 1)
                        val pDist = damerauLevenshtein(qt, ct.substring(0, prefixLen), maxDist)
                        if (pDist <= maxDist) {
                            val typoScore = (85 - pDist * 20).coerceAtLeast(40)
                            best = maxOf(best, typoScore)
                        }
                    }
                }
                // Adjacent token pair matching (e.g., "midcp" -> "mid"+"cap" from "Mid-Cap", "flexicpa" -> "flexi"+"cap")
                if (i + 1 < candidateTokens.size && qt.length >= 4) {
                    val pair = ct + candidateTokens[i + 1]
                    if (abs(pair.length - qt.length) <= maxDist) {
                        val pDist = damerauLevenshtein(qt, pair, maxDist)
                        if (pDist <= maxDist) {
                            val typoScore = (98 - pDist * 22).coerceAtLeast(45)
                            best = maxOf(best, typoScore)
                        }
                    }
                }
            }
        }

        return best
    }

    private fun isInitialsOrSubsequenceMatch(qt: String, nameTokens: List<String>): Boolean {
        if (qt.length < 3 || qt.length > 6) return false
        val initials = nameTokens.mapNotNull { it.firstOrNull() }.joinToString("")
        return initials.contains(qt)
    }

    /**
     * Bounded Damerau-Levenshtein distance supporting insertions, deletions,
     * substitutions, and adjacent character transpositions (e.g., "flexi" <-> "flxei").
     */
    fun damerauLevenshtein(a: String, b: String, maxDistance: Int = 3): Int {
        val m = a.length
        val n = b.length
        if (abs(m - n) > maxDistance) return maxDistance + 1
        if (m == 0) return n
        if (n == 0) return m

        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in 0..m) dp[i][0] = i
        for (j in 0..n) dp[0][j] = j

        for (i in 1..m) {
            var rowMin = Int.MAX_VALUE
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var value = min(
                    min(dp[i - 1][j] + 1, dp[i][j - 1] + 1),
                    dp[i - 1][j - 1] + cost
                )
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    value = min(value, dp[i - 2][j - 2] + 1)
                }
                dp[i][j] = value
                if (value < rowMin) rowMin = value
            }
            if (rowMin > maxDistance) return maxDistance + 1
        }
        return dp[m][n]
    }

    fun filterAndRank(
        schemes: List<Scheme>,
        rawQuery: String,
        sort: SortOption = SortOption.NAME_ASC,
        navCounts: Map<Int, Int> = emptyMap(),
        sortByHistoryDesc: Boolean = false
    ): List<Scheme> {
        val q = rawQuery.trim()
        if (q.isEmpty()) return schemes

        val scored = ArrayList<Pair<Scheme, Int>>()
        for (s in schemes) {
            val score = scoreScheme(q, s)
            if (score > 0) scored.add(s to score)
        }

        fun historyDesc(): Comparator<Pair<Scheme, Int>> =
            compareByDescending { (navCounts[it.first.schemeCode] ?: 0) }

        // Optional history-size tiebreak mirrors the SQL picker ordering for typed
        // queries: equal relevance (or equal sort keys) prefer more NAV points.
        val comparator: Comparator<Pair<Scheme, Int>> = when (sort) {
            SortOption.NAME_ASC ->
                if (sortByHistoryDesc) {
                    compareByDescending<Pair<Scheme, Int>> { it.second }
                        .then(historyDesc())
                        .thenBy { it.first.schemeName }
                        .thenBy { it.first.schemeCode }
                } else {
                    compareByDescending<Pair<Scheme, Int>> { it.second }
                        .thenBy { it.first.schemeName }
                        .thenBy { it.first.schemeCode }
                }
            SortOption.NAV_DESC ->
                compareByDescending<Pair<Scheme, Int>> { it.first.latestNav ?: 0.0 }
                    .thenBy { it.first.schemeCode }
            SortOption.DAY_CHANGE_DESC ->
                compareByDescending<Pair<Scheme, Int>> { it.first.dayChangePercent ?: -999.0 }
                    .thenBy { it.first.schemeCode }
            SortOption.DAY_CHANGE_ASC ->
                compareBy<Pair<Scheme, Int>> { it.first.dayChangePercent ?: 999.0 }
                    .thenBy { it.first.schemeCode }
            SortOption.CODE_ASC -> compareBy<Pair<Scheme, Int>> { it.first.schemeCode }
        }
        return scored.sortedWith(comparator).map { it.first }
    }
}
