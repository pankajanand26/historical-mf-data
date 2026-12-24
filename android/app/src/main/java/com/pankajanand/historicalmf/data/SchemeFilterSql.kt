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
 * Every ordering ends with `s.scheme_code ASC` so paginated searches are deterministic.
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

/**
 * WHERE clause + bind args shared by SQL count and search. [matchedCategories] is the
 * pre-resolved raw-category list from SebiCategories.matchingRawCategories when a
 * category/SEBI-group filter is active; pass empty when no category filter is active.
 */
internal fun buildSchemeFilterWhere(
    filter: SchemeFilter,
    matchedCategories: List<String>
): Pair<String, Array<String>> {
    val whereClauses = mutableListOf<String>()
    val args = mutableListOf<String>()

    val q = filter.query.trim()
    if (q.isNotEmpty()) {
        val like = "%$q%"
        whereClauses.add(
            "(s.scheme_name LIKE ? OR CAST(s.scheme_code AS TEXT) LIKE ? OR s.isin_payout LIKE ? OR s.isin_reinvestment LIKE ? OR s.amc LIKE ? OR s.category LIKE ?)"
        )
        repeat(6) { args.add(like) }
    }
    if (filter.plan != "All") {
        whereClauses.add("s.plan = ?")
        args.add(filter.plan)
    }
    if (filter.optionType != "All") {
        whereClauses.add("LOWER(TRIM(s.option_type)) = LOWER(TRIM(?))")
        args.add(filter.optionType)
    }
    if (filter.sort == SortOption.DAY_CHANGE_DESC || filter.sort == SortOption.DAY_CHANGE_ASC) {
        // 1D ranks are Growth-only (labelled "· Growth"): an IDCW NAV drop on a
        // payout date (or Bonus drop on a bonus issue) is not an investor loss.
        whereClauses.add("LOWER(TRIM(s.option_type)) = 'growth'")
    }
    if (filter.sebiGroup != null || filter.category != "All") {
        if (matchedCategories.isEmpty()) {
            whereClauses.add("1 = 0")
        } else {
            val placeholders = matchedCategories.joinToString(",") { "?" }
            whereClauses.add("s.category IN ($placeholders)")
            args.addAll(matchedCategories)
        }
    }
    if (filter.amc != "All") {
        whereClauses.add("s.amc = ?")
        args.add(filter.amc)
    }

    val whereSql = if (whereClauses.isEmpty()) "" else "WHERE " + whereClauses.joinToString(" AND ")
    return whereSql to args.toTypedArray()
}

/** SQL executed by MfDatabaseHelper.countSchemes(filter). */
internal fun buildSchemeCountQuery(
    filter: SchemeFilter,
    matchedCategories: List<String>
): Pair<String, Array<String>> {
    val (whereSql, args) = buildSchemeFilterWhere(filter, matchedCategories)
    val navJoinSql = buildNavHistoryJoinSql(filter)
    val sql = buildString {
        append("SELECT COUNT(*) FROM scheme_data s")
        if (navJoinSql.isNotEmpty()) {
            append(' ')
            append(navJoinSql)
        }
        if (whereSql.isNotEmpty()) {
            append(' ')
            append(whereSql)
        }
    }
    return sql to args
}

/** SQL executed by MfDatabaseHelper.searchSchemes(filter, limit, offset). */
internal fun buildSchemeSearchQuery(
    filter: SchemeFilter,
    limit: Int,
    offset: Int,
    matchedCategories: List<String>
): Pair<String, Array<String>> {
    val (whereSql, args) = buildSchemeFilterWhere(filter, matchedCategories)
    val navJoinSql = buildNavHistoryJoinSql(filter)
    val orderSql = buildSchemeOrderSql(filter)
    val sql = buildString {
        appendLine(
            "SELECT s.scheme_code, s.scheme_name, s.amc, s.category, s.plan, s.option_type,"
        )
        appendLine(
            "       s.isin_payout, s.isin_reinvestment, s.latest_nav, s.latest_date, s.prev_nav,"
        )
        appendLine("       CASE WHEN w.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_watch,")
        appendLine("       CASE WHEN c.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_comp")
        appendLine("FROM scheme_data s")
        if (navJoinSql.isNotEmpty()) appendLine(navJoinSql)
        appendLine("LEFT JOIN watchlist w ON w.scheme_code = s.scheme_code")
        appendLine("LEFT JOIN compare_list c ON c.scheme_code = s.scheme_code")
        if (whereSql.isNotEmpty()) appendLine(whereSql)
        appendLine("ORDER BY $orderSql")
        append("LIMIT $limit OFFSET $offset")
    }
    return sql to args
}
