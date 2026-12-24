package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.buildNavHistoryJoinSql
import com.pankajanand.historicalmf.data.buildSchemeOrderSql
import com.pankajanand.historicalmf.domain.SchemeFilter
import com.pankajanand.historicalmf.domain.SortOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SchemeFilterSqlTest {

    @Test
    fun navHistoryJoinIsOmittedWhenNotNeeded() {
        assertEquals("", buildNavHistoryJoinSql(SchemeFilter()))
        assertEquals("", buildNavHistoryJoinSql(SchemeFilter(minNavPoints = 0)))
        assertEquals("", buildNavHistoryJoinSql(SchemeFilter(minNavPoints = -1)))
    }

    @Test
    fun minNavPointsUsesSingleGroupedAggregateJoin() {
        val join = buildNavHistoryJoinSql(SchemeFilter(minNavPoints = 12))

        assertTrue(join.startsWith("INNER JOIN (SELECT scheme_code, COUNT(*) AS cnt FROM nav_data GROUP BY scheme_code HAVING COUNT(*) >= 12) nc"))
        assertTrue(join.contains("ON nc.scheme_code = s.scheme_code"))
        assertFalse(join.contains("nav_data n"))
    }

    @Test
    fun historySizeOrderingUsesAggregateJoinColumn() {
        val filter = SchemeFilter(minNavPoints = 12, sortByNavPointsDesc = true)

        assertTrue(buildNavHistoryJoinSql(filter).startsWith("INNER JOIN ("))
        assertEquals(
            "COALESCE(nc.cnt, 0) DESC, s.scheme_name ASC, s.scheme_code ASC",
            buildSchemeOrderSql(filter)
        )
    }

    @Test
    fun historySizeOrderingWithoutMinPointsUsesLeftJoin() {
        val filter = SchemeFilter(sortByNavPointsDesc = true)

        assertTrue(buildNavHistoryJoinSql(filter).startsWith("LEFT JOIN ("))
        assertEquals(
            "COALESCE(nc.cnt, 0) DESC, s.scheme_name ASC, s.scheme_code ASC",
            buildSchemeOrderSql(filter)
        )
    }

    @Test
    fun searchOrderPreservesExistingSortOptions() {
        assertEquals("s.scheme_name ASC, s.scheme_code ASC", buildSchemeOrderSql(SchemeFilter()))
        assertEquals(
            "COALESCE(s.latest_nav, 0) DESC, s.scheme_code ASC",
            buildSchemeOrderSql(SchemeFilter(sort = SortOption.NAV_DESC))
        )
        assertEquals(
            "s.scheme_code ASC",
            buildSchemeOrderSql(SchemeFilter(sort = SortOption.CODE_ASC))
        )
        assertTrue(
            buildSchemeOrderSql(SchemeFilter(sort = SortOption.DAY_CHANGE_DESC))
                .contains("prev_nav IS NOT NULL")
        )
        assertTrue(
            buildSchemeOrderSql(SchemeFilter(sort = SortOption.DAY_CHANGE_DESC))
                .contains("s.scheme_code ASC")
        )
    }
}
