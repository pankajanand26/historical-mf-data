package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.ReturnsSummary
import com.pankajanand.historicalmf.domain.TimeRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class PeriodMetadataTest {

    private fun monthlyHistory(start: LocalDate, months: Int): List<NavPoint> =
        (0..months).map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m) }

    @Test
    fun summaryCarriesMaxMetadataAndExactlySixFinitePeriodEntries() {
        val start = LocalDate.of(2019, 6, 1)
        val history = monthlyHistory(start, 72) + NavPoint(LocalDate.of(2025, 6, 15), 175.0)

        val summary = FinanceMath.calculateReturnsSummary(history)

        // Exactly six finite periods; no 10Y and no MAX entry.
        assertEquals(
            setOf(
                TimeRange.ONE_MONTH, TimeRange.THREE_MONTHS, TimeRange.SIX_MONTHS,
                TimeRange.ONE_YEAR, TimeRange.THREE_YEARS, TimeRange.FIVE_YEARS
            ),
            summary.periodReturns.keys
        )

        // Map entries agree with the standalone period selectors, and each scalar
        // comes from the same PeriodReturn instance as its map entry.
        for ((range, detail) in summary.periodReturns) {
            assertEquals(detail, FinanceMath.calculatePeriodReturnDetails(history, range.months!!))
            assertEquals(detail, FinanceMath.calculateRangeReturn(history, range))
            val (pct, days) = FinanceMath.calculatePeriodReturn(history, range.months!!)!!
            assertEquals(detail.returnPercent, pct, 1e-9)
            assertEquals(detail.days, days)
        }
        assertEquals(summary.oneMonth!!, summary.periodReturns.getValue(TimeRange.ONE_MONTH).returnPercent, 1e-9)
        assertEquals(summary.threeMonths!!, summary.periodReturns.getValue(TimeRange.THREE_MONTHS).returnPercent, 1e-9)
        assertEquals(summary.sixMonths!!, summary.periodReturns.getValue(TimeRange.SIX_MONTHS).returnPercent, 1e-9)
        assertEquals(summary.oneYear!!, summary.periodReturns.getValue(TimeRange.ONE_YEAR).returnPercent, 1e-9)
        assertEquals(summary.threeYearsCagr!!, summary.periodReturns.getValue(TimeRange.THREE_YEARS).returnPercent, 1e-9)
        assertEquals(summary.fiveYearsCagr!!, summary.periodReturns.getValue(TimeRange.FIVE_YEARS).returnPercent, 1e-9)

        // Top-level metadata describes MAX: actual first/last clean NAV, elapsed
        // days, complete; it agrees with the MAX range selection.
        val first = LocalDate.of(2019, 6, 1)
        val last = LocalDate.of(2025, 6, 15)
        assertEquals(first, summary.startDate)
        assertEquals(last, summary.endDate)
        assertEquals(2206L, summary.days!!)
        assertTrue(summary.isCompletePeriod)

        val max = FinanceMath.calculateRangeReturn(history, TimeRange.MAX)!!
        assertEquals(first, max.requestedStartDate)
        assertEquals(last, max.requestedEndDate)
        assertEquals(first, max.startDate)
        assertEquals(last, max.endDate)
        assertTrue(max.isCompletePeriod)
        assertEquals(summary.maxReturn!!, max.returnPercent, 1e-9)
        assertEquals(summary.maxIsAnnualized, max.isAnnualized)
        assertTrue(summary.maxIsAnnualized)
    }

    @Test
    fun fewerThanTwoCleanPointsYieldsDefaultSummary() {
        assertEquals(ReturnsSummary(), FinanceMath.calculateReturnsSummary(emptyList()))
        assertEquals(
            ReturnsSummary(),
            FinanceMath.calculateReturnsSummary(listOf(NavPoint(LocalDate.of(2024, 1, 1), 100.0)))
        )
        val empty = FinanceMath.calculateReturnsSummary(emptyList())
        assertTrue(empty.periodReturns.isEmpty())
        assertNull(empty.startDate)
        assertNull(empty.endDate)
        assertNull(empty.days)
        assertFalse(empty.isCompletePeriod)
    }

    @Test
    fun onOrBeforeBaselineUpTo45DaysEarlyIsComplete() {
        // Baseline exactly on the requested start.
        val exact = FinanceMath.calculatePeriodReturnDetails(
            listOf(
                NavPoint(LocalDate.of(2024, 1, 1), 100.0),
                NavPoint(LocalDate.of(2025, 1, 1), 110.0)
            ),
            12
        )!!
        assertEquals(LocalDate.of(2024, 1, 1), exact.startDate)
        assertEquals(LocalDate.of(2024, 1, 1), exact.requestedStartDate)
        assertEquals(LocalDate.of(2025, 1, 1), exact.requestedEndDate)
        assertTrue(exact.isCompletePeriod)

        // Baseline 45 days before the requested start: within tolerance, complete.
        assertEquals(45L, ChronoUnit.DAYS.between(LocalDate.of(2023, 11, 17), LocalDate.of(2024, 1, 1)))
        val early = FinanceMath.calculatePeriodReturnDetails(
            listOf(
                NavPoint(LocalDate.of(2023, 11, 17), 100.0),
                NavPoint(LocalDate.of(2024, 6, 1), 105.0),
                NavPoint(LocalDate.of(2025, 1, 1), 110.0)
            ),
            12
        )!!
        assertEquals(LocalDate.of(2023, 11, 17), early.startDate)
        assertEquals(LocalDate.of(2024, 1, 1), early.requestedStartDate)
        assertEquals(LocalDate.of(2025, 1, 1), early.requestedEndDate)
        assertTrue(early.isCompletePeriod)
    }

    @Test
    fun afterTargetFallbackBaselineIsIncompleteButNonNull() {
        // 46 days stale before the target, so the fallback baseline sits 19 days
        // after the requested start: the period resolves but is incomplete.
        val detail = FinanceMath.calculatePeriodReturnDetails(
            listOf(
                NavPoint(LocalDate.of(2023, 11, 16), 100.0),
                NavPoint(LocalDate.of(2024, 1, 20), 105.0),
                NavPoint(LocalDate.of(2025, 1, 1), 110.0)
            ),
            12
        )!!
        assertEquals(LocalDate.of(2024, 1, 20), detail.startDate)
        assertEquals(LocalDate.of(2024, 1, 1), detail.requestedStartDate)
        assertEquals(LocalDate.of(2025, 1, 1), detail.requestedEndDate)
        assertFalse(detail.isCompletePeriod)
    }

    @Test
    fun severelyStaleBaselineYieldsNullPeriodAndMissingSummaryEntry() {
        val history = listOf(
            NavPoint(LocalDate.of(2022, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 6, 1), 105.0),
            NavPoint(LocalDate.of(2025, 1, 1), 110.0)
        )
        assertNull(FinanceMath.calculatePeriodReturnDetails(history, 12))

        val summary = FinanceMath.calculateReturnsSummary(history)
        assertNull(summary.oneYear)
        assertFalse(summary.periodReturns.containsKey(TimeRange.ONE_YEAR))
        // MAX metadata still describes the actual first/last clean NAV.
        assertEquals(LocalDate.of(2022, 1, 1), summary.startDate)
        assertEquals(LocalDate.of(2025, 1, 1), summary.endDate)
        assertTrue(summary.isCompletePeriod)
    }

    @Test
    fun slightlyShortAndSeedStyleOneYearWindowsReportRequestedDates() {
        // 362-day window: baseline starts 4 days after the requested start, so
        // the period is incomplete (mirrors the FinanceMathTest fixture).
        val short = FinanceMath.calculatePeriodReturnDetails(
            listOf(
                NavPoint(LocalDate.of(2024, 1, 5), 100.0),
                NavPoint(LocalDate.of(2025, 1, 1), 110.0)
            ),
            12
        )!!
        assertEquals(LocalDate.of(2024, 1, 1), short.requestedStartDate)
        assertEquals(LocalDate.of(2025, 1, 1), short.requestedEndDate)
        assertEquals(362L, short.days)
        assertFalse(short.isCompletePeriod)

        // 379-day monthly-seed window: baseline sits 14 days before the
        // requested start, so the period is complete.
        val seedStart = LocalDate.of(2024, 1, 1)
        val seed = (0..24).map { m -> NavPoint(seedStart.plusMonths(m.toLong()), 100.0 + m) } +
            NavPoint(LocalDate.of(2026, 1, 15), 130.0)
        val seedDetail = FinanceMath.calculateRangeReturn(seed, TimeRange.ONE_YEAR)!!
        assertEquals(LocalDate.of(2025, 1, 15), seedDetail.requestedStartDate)
        assertEquals(LocalDate.of(2026, 1, 15), seedDetail.requestedEndDate)
        assertEquals(379L, seedDetail.days)
        assertTrue(seedDetail.isCompletePeriod)
    }

    @Test
    fun summaryEndingOnTruncatesFuturePointsAndRequiresExactEndDate() {
        val history = monthlyHistory(LocalDate.of(2024, 1, 1), 13) // 2024-01-01 .. 2025-02-01
        val end = LocalDate.of(2025, 1, 1)

        val onEnd = FinanceMath.calculateReturnsSummaryEndingOn(history, end)!!
        assertEquals(end, onEnd.endDate)
        assertEquals(LocalDate.of(2024, 1, 1), onEnd.startDate)
        assertEquals(366L, onEnd.days!!)
        assertTrue(onEnd.isCompletePeriod)
        // The truncated window's 1Y period is measured from its own first NAV.
        assertEquals(LocalDate.of(2024, 1, 1), onEnd.periodReturns.getValue(TimeRange.ONE_YEAR).startDate)
        assertTrue(onEnd.periodReturns.getValue(TimeRange.ONE_YEAR).isCompletePeriod)

        // No NAV exactly on the requested end (stale) -> null.
        assertNull(FinanceMath.calculateReturnsSummaryEndingOn(history, LocalDate.of(2025, 1, 15)))
        // A future end date never matches the last point -> null.
        assertNull(FinanceMath.calculateReturnsSummaryEndingOn(history, LocalDate.of(2025, 6, 1)))
    }

    @Test
    fun peerStatsKeepExactEndAlignmentAndStaleExclusion() {
        val target = monthlyHistory(LocalDate.of(2019, 1, 1), 72) // ends 2025-01-01
        val freshPeer = target.map { NavPoint(it.date, it.nav * 2.0) }
        val stalePeer = target.dropLast(1) // ends 2024-12-01: no NAV on the common end date
        val commonEnd = LocalDate.of(2025, 1, 1)

        val stats = FinanceMath.computeCategoryPeerStats(target, listOf(freshPeer, stalePeer))!!

        // Stale peer excluded; target + fresh peer form the aligned universe.
        assertEquals(2, stats.totalPeers)
        assertEquals(2, stats.total1Y)
        assertEquals(2, stats.total3Y)
        assertEquals(2, stats.total5Y)
        // A 2x-NAV peer has identical percentage returns: the 1Y tie shares rank 2.
        assertEquals(2, stats.rank1Y)
        assertEquals(100, stats.topPercent1Y!!)
        // Category averages exclude the target.
        assertEquals(
            FinanceMath.calculateReturnsSummaryEndingOn(freshPeer, commonEnd)!!.oneYear!!,
            stats.categoryAvg1Y!!,
            1e-9
        )

        // The aligned summaries keep their MAX metadata.
        val targetSummary = FinanceMath.calculateReturnsSummaryEndingOn(target, commonEnd)!!
        assertEquals(LocalDate.of(2019, 1, 1), targetSummary.startDate)
        assertEquals(commonEnd, targetSummary.endDate)
        assertTrue(targetSummary.isCompletePeriod)
    }

    @Test
    fun filterByRangeContractIsIndependentOfReturnBaseline() {
        val history = monthlyHistory(LocalDate.of(2024, 1, 1), 12) +
            NavPoint(LocalDate.of(2025, 1, 15), 113.0)

        // Chart/risk slicing keeps points on/after the cutoff...
        val rangePoints = FinanceMath.filterByRange(history, TimeRange.ONE_YEAR)
        assertEquals(LocalDate.of(2024, 2, 1), rangePoints.first().date)
        assertEquals(LocalDate.of(2025, 1, 15), rangePoints.last().date)
        // ...while the return baseline for the same range is the earlier 2024-01-01
        // NAV, 14 days before the requested start 2024-01-15, and complete.
        val detail = FinanceMath.calculateRangeReturn(history, TimeRange.ONE_YEAR)!!
        assertEquals(LocalDate.of(2024, 1, 1), detail.startDate)
        assertEquals(LocalDate.of(2024, 1, 15), detail.requestedStartDate)
        assertTrue(detail.isCompletePeriod)

        // Fewer than two points survive the cutoff -> takeLast(2) fallback.
        val sparse = listOf(
            NavPoint(LocalDate.of(2023, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 11, 1), 110.0),
            NavPoint(LocalDate.of(2025, 1, 1), 111.0)
        )
        assertEquals(
            listOf(LocalDate.of(2024, 11, 1), LocalDate.of(2025, 1, 1)),
            FinanceMath.filterByRange(sparse, TimeRange.ONE_MONTH).map { it.date }
        )

        // MAX returns the full cleaned series; empty input stays empty.
        assertEquals(FinanceMath.cleanPositiveNavByDate(history), FinanceMath.filterByRange(history, TimeRange.MAX))
        assertTrue(FinanceMath.filterByRange(emptyList(), TimeRange.MAX).isEmpty())
    }
}
