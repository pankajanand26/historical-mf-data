package com.pankajanand.historicalmf.data

import com.pankajanand.historicalmf.domain.SchemeFilter
import com.pankajanand.historicalmf.domain.SortOption

/**
 * Optional aggregate join over `nav_data` providing alias `nc(scheme_code, cnt)` for
 * history filters and history-size ordering. Uses a single grouped scan of `nav_data`
 * instead of repeating a correlated COUNT(*) subquery in both WHERE and ORDER BY.
 * The caller must append this after `scheme_data s` and before other joins/WHERE clauses.
 */
internal fun buildNavHistoryJoinSql(filter: SchemeFilter): String {
    val minPoints = filter.minNavPoints?.takeIf { it > 0 }
    return when {
        minPoints != null ->
            "INNER JOIN (SELECT scheme_code, COUNT(*) AS cnt FROM nav_data GROUP BY scheme_code HAVING COUNT(*) >= $minPoints) nc " +
                "ON nc.scheme_code = s.scheme_code"
        filter.sortByNavPointsDesc ->
            "LEFT JOIN (SELECT scheme_code, COUNT(*) AS cnt FROM nav_data GROUP BY scheme_code) nc " +
                "ON nc.scheme_code = s.scheme_code"
        else -> ""
    }
}

/**
 * ORDER BY clause for scheme searches. When [SchemeFilter.sortByNavPointsDesc] is set the
 * results are ranked by the aggregate `nc.cnt` column from [buildNavHistoryJoinSql].
 */
internal fun buildSchemeOrderSql(filter: SchemeFilter): String {
    if (filter.sortByNavPointsDesc) {
        return "COALESCE(nc.cnt, 0) DESC, s.scheme_name ASC, s.scheme_code ASC"
    }
    return when (filter.sort) {
        SortOption.NAME_ASC -> "s.scheme_name ASC, s.scheme_code ASC"
        SortOption.NAV_DESC -> "COALESCE(s.latest_nav, 0) DESC, s.scheme_code ASC"
        SortOption.DAY_CHANGE_DESC ->
            "CASE WHEN s.prev_nav IS NOT NULL AND s.prev_nav > 0 AND s.latest_nav IS NOT NULL THEN ((s.latest_nav - s.prev_nav) / s.prev_nav) ELSE -999 END DESC, s.scheme_code ASC"
        SortOption.DAY_CHANGE_ASC ->
            "CASE WHEN s.prev_nav IS NOT NULL AND s.prev_nav > 0 AND s.latest_nav IS NOT NULL THEN ((s.latest_nav - s.prev_nav) / s.prev_nav) ELSE 999 END ASC, s.scheme_code ASC"
        SortOption.CODE_ASC -> "s.scheme_code ASC"
    }
}
