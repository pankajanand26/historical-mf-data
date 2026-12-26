package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.Scheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Independent verification (issue #18 review): when the aligned Direct/Regular window
 * begins after the requested 1Y start (within the 45-day baseline tolerance), the 1Y
 * gap is still emitted but its paired period metadata reports the truthful incomplete
 * window, and every longer window (3Y/5Y backtests and periods) stays null.
 */
class DirectRegularIncompletePeriodTest {

    private fun comparisonScheme(code: Int, plan: String) = Scheme(
        schemeCode = code,
        schemeName = "Test Fund $plan Plan",
        category = "Open Ended Schemes ( Equity Scheme - Flexi Cap Fund )",
        plan = plan,
        optionType = "Growth"
    )

    private fun monthlyNavHistory(
        start: LocalDate,
        months: Int,
        annualReturnPercent: Double
    ): List<NavPoint> {
        val rate = annualReturnPercent / 100.0
        return (0..months).map { month ->
            NavPoint(
                date = start.plusMonths(month.toLong()),
                nav = 100.0 * Math.pow(1.0 + rate, month / 12.0)
            )
        }
    }

    @Test
    fun afterTargetOneYearGapStaysNonNullWithIncompletePeriodMetadata() {
        // Direct spans 2019-01-01..2026-01-01; Regular only shares the last 12 monthly
        // dates (2025-02-01..2026-01-01). The common 1Y window is requested from
        // 2025-01-01, but the first common NAV sits 31 days after it - within the
        // baseline tolerance, so the 1Y gap resolves while being truthfully partial.
        val direct = monthlyNavHistory(LocalDate.of(2019, 1, 1), 84, 12.0)
        val regular = monthlyNavHistory(LocalDate.of(2019, 1, 1), 84, 8.0)
            .filter { !it.date.isBefore(LocalDate.of(2025, 2, 1)) }

        val comparison = FinanceMath.calculateDirectRegularComparison(
            directScheme = comparisonScheme(2, "Direct"),
            directHistory = direct,
            regularScheme = comparisonScheme(1, "Regular"),
            regularHistory = regular,
            isViewingDirect = true
        )

        // The aligned series is the shared date axis (Regular's 12 dates).
        val commonDates = regular.map { it.date }.toSet()
        val alignedDirect = direct.filter { it.date in commonDates }
        val d1 = FinanceMath.calculatePeriodReturnDetails(alignedDirect, 12L)!!
        val r1 = FinanceMath.calculatePeriodReturnDetails(regular, 12L)!!

        // Both 1Y periods fall back to an after-target baseline and are incomplete...
        assertEquals(LocalDate.of(2025, 1, 1), d1.requestedStartDate)
        assertEquals(LocalDate.of(2025, 2, 1), d1.startDate)
        assertFalse(d1.isCompletePeriod)
        assertFalse(r1.isCompletePeriod)

        // ...but the gap is still emitted and matches the paired periods.
        assertNotNull(comparison.oneYearGapPct)
        assertEquals(d1.returnPercent - r1.returnPercent, comparison.oneYearGapPct!!, 1e-9)

        // The paired 1Y metadata is the direct plan's window, truthfully incomplete.
        val oneYearPeriod = comparison.oneYearPeriod!!
        assertEquals(LocalDate.of(2025, 2, 1), oneYearPeriod.startDate)
        assertEquals(LocalDate.of(2025, 1, 1), oneYearPeriod.requestedStartDate)
        assertEquals(LocalDate.of(2026, 1, 1), oneYearPeriod.requestedEndDate)
        assertFalse(oneYearPeriod.isCompletePeriod)

        // Longer windows have no baseline within tolerance of their requested starts,
        // so every 3Y/5Y field (gaps, periods, backtest values) stays null.
        assertNull(comparison.threeYearCagrGapPct)
        assertNull(comparison.threeYearPeriod)
        assertNull(comparison.fiveYearCagrGapPct)
        assertNull(comparison.fiveYearPeriod)
        assertNull(comparison.fiveYearLumpsumExtraInr)
        assertNull(comparison.fiveYearSipExtraInr)
        assertNull(comparison.fiveYearLumpsumDirectValue)
        assertNull(comparison.fiveYearLumpsumRegularValue)
        assertNull(comparison.fiveYearSipDirectValue)
        assertNull(comparison.fiveYearSipRegularValue)

        // Sanity: the regular history alone resolves the same incomplete 1Y window.
        assertTrue(regular.size >= 2)
    }
}
