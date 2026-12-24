package com.pankajanand.historicalmf.data

import com.pankajanand.historicalmf.domain.FuzzySearch
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SchemeFilter
import com.pankajanand.historicalmf.domain.SortOption

/**
 * Filter + fuzzy rank an in-memory catalog using the same predicates as the SQL path:
 * trimmed case-insensitive option equality, trimmed Growth-only 1D sorts, raw-category
 * matched list (including blank categories), minNavPoints, and optional history-size
 * tiebreak for typed queries.
 */
internal fun filterFuzzyCatalog(
    catalog: List<Scheme>,
    filter: SchemeFilter,
    navCounts: Map<Int, Int>,
    matchedCategories: Set<String>?
): List<Scheme> {
    val minPoints = filter.minNavPoints
    val prefiltered = catalog.filter { s ->
        (filter.plan == "All" || s.plan == filter.plan) &&
            (filter.optionType == "All" ||
                s.optionType.trim().equals(filter.optionType.trim(), ignoreCase = true)) &&
            // 1D gainers/losers are Growth-only, mirroring the SQL path, so IDCW
            // payout-day NAV drops never rank as losses.
            (filter.sort != SortOption.DAY_CHANGE_DESC && filter.sort != SortOption.DAY_CHANGE_ASC ||
                s.optionType.trim().equals("Growth", ignoreCase = true)) &&
            (minPoints == null || (navCounts[s.schemeCode] ?: 0) >= minPoints) &&
            (matchedCategories == null || s.category in matchedCategories) &&
            (filter.amc == "All" || s.amc == filter.amc)
    }
    return FuzzySearch.filterAndRank(
        schemes = prefiltered,
        rawQuery = filter.query,
        sort = filter.sort,
        navCounts = navCounts,
        sortByHistoryDesc = filter.sortByNavPointsDesc
    )
}

/** Filter constructed by SchemePickerDialog; blank queries order by history size. */
internal fun buildPickerSchemeFilter(
    query: String,
    withHistoryOnly: Boolean,
    growthOnly: Boolean
): SchemeFilter = SchemeFilter(
    query = query,
    optionType = if (growthOnly) "Growth" else "All",
    minNavPoints = if (withHistoryOnly) 12 else null,
    sortByNavPointsDesc = withHistoryOnly && query.isBlank()
)
