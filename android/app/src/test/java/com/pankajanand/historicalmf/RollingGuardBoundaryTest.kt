package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.PeriodSelection
import com.pankajanand.historicalmf.domain.ReturnBucket
import com.pankajanand.historicalmf.domain.RollingReturnPoint
import com.pankajanand.historicalmf.domain.RollingReturnSummary
import com.pankajanand.historicalmf.domain.RollingWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class RollingGuardBoundaryTest {

    // ---- Test-local replica of the pre-refactor rolling selector ----

    private fun replicaClean(raw: List<NavPoint>): List<NavPoint> =
        raw.filter { it.nav > 0.0 && it.nav.isFinite() }
            .associateBy { it.date }
            .values
            .sortedBy { it.date }

    private fun replicaRolling(rawPoints: List<NavPoint>, window: RollingWindow): RollingReturnSummary? {
        val points = replicaClean(rawPoints)
        if (points.size < 2) return null

        val result = ArrayList<RollingReturnPoint>()
        var startIdx = 0
        val minRequiredDays = (window.months * 25L).coerceAtLeast(15L)

        for (endIdx in points.indices) {
            val end = points[endIdx]
            val targetStart = end.date.minusMonths(window.months)

            // Advance startIdx to the last point <= targetStart
            while (startIdx + 1 < endIdx && !points[startIdx + 1].date.isAfter(targetStart)) {
                startIdx++
            }
            val start = points[startIdx]
            if (start.date.isAfter(targetStart)) continue

            val days = ChronoUnit.DAYS.between(start.date, end.date)
            if (days < minRequiredDays) continue

            // Guard against huge stale gaps (e.g. missing > 45 days beyond window target)
            val gapFromTarget = ChronoUnit.DAYS.between(start.date, targetStart)
            if (gapFromTarget > 65L) continue

            val pct = if (window.annualized) {
                FinanceMath.calculateCagr(start.nav, end.nav, days)
            } else {
                FinanceMath.calculateAbsoluteReturn(start.nav, end.nav)
            } ?: continue

            if (!pct.isNaN() && !pct.isInfinite()) {
                result.add(RollingReturnPoint(startDate = start.date, endDate = end.date, returnPercent = pct))
            }
        }

        return replicaSummary(window, result)
    }

    private fun replicaSummary(window: RollingWindow, result: List<RollingReturnPoint>): RollingReturnSummary? {
        if (result.size < 2) return null

        val values = result.map { it.returnPercent }
        val sortedValues = values.sorted()
        val avg = values.average()
        val median = if (sortedValues.size % 2 == 1) {
            sortedValues[sortedValues.size / 2]
        } else {
            (sortedValues[sortedValues.size / 2 - 1] + sortedValues[sortedValues.size / 2]) / 2.0
        }
        val minPt = result.minBy { it.returnPercent }
        val maxPt = result.maxBy { it.returnPercent }
        val nonNegativeCount = result.count { it.returnPercent >= 0.0 }
        val negativeCount = result.count { it.returnPercent < 0.0 }
        val total = result.size.toDouble()

        return RollingReturnSummary(
            window = window,
            points = result,
            average = avg,
            median = median,
            min = minPt.returnPercent,
            minPoint = minPt,
            max = maxPt.returnPercent,
            maxPoint = maxPt,
            nonNegativeCount = nonNegativeCount,
            negativeCount = negativeCount,
            nonNegativePercent = (nonNegativeCount / total) * 100.0,
            buckets = replicaBuckets(values, window.bucketEdgesPercent)
        )
    }

    private fun replicaBuckets(values: List<Double>, edges: List<Double>): List<ReturnBucket> {
        val total = values.size.toDouble()
        val result = ArrayList<ReturnBucket>(edges.size + 1)
        val negativeCount = values.count { it < 0.0 }
        result.add(ReturnBucket("< 0%", negativeCount, (negativeCount / total) * 100.0))
        edges.forEachIndexed { index, lower ->
            val upper = edges.getOrNull(index + 1)
            val count = if (upper == null) {
                values.count { it >= lower }
            } else {
                values.count { it >= lower && it < upper }
            }
            val label = if (upper == null) {
                "≥ ${formatEdge(lower)}%"
            } else {
                "${formatEdge(lower)}–${formatEdge(upper)}%"
            }
            result.add(ReturnBucket(label, count, (count / total) * 100.0))
        }
        return result
    }

    private fun formatEdge(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    // ---- Characterization: the public selector matches the replica exactly ----

    @Test
    fun rollingReturnsMatchPreRefactorSelectorAcrossCadencesAndDirtyInput() {
        // ~73-point monthly history.
        val monthly = (0..72).map { m ->
            NavPoint(LocalDate.of(2019, 1, 1).plusMonths(m.toLong()), 100.0 + m)
        }

        // Daily business-day cadence over two years (3Y/5Y stay null at this length).
        val daily = generateSequence(LocalDate.of(2022, 1, 3)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(LocalDate.of(2023, 12, 29)) }
            .filterNot { it.dayOfWeek == DayOfWeek.SATURDAY || it.dayOfWeek == DayOfWeek.SUNDAY }
            .mapIndexed { i, d -> NavPoint(d, 100.0 + i * 0.05) }
            .toList()

        // Duplicate and invalid NAVs must not change the selection.
        val dirty = monthly.toMutableList().apply {
            add(0, NavPoint(LocalDate.of(2020, 6, 1), 999.0)) // leading duplicate loses
            add(NavPoint(LocalDate.of(2021, 3, 1), 0.0))      // invalid NAVs ignored
            add(NavPoint(LocalDate.of(2021, 3, 1), Double.NaN))
        }

        // Sparse multi-month gaps straddle some window targets.
        val sparse = monthly.filter {
            val monthsSinceStart = ChronoUnit.MONTHS.between(LocalDate.of(2019, 1, 1), it.date)
            !(monthsSinceStart in 18L..21L) && !(monthsSinceStart in 40L..43L)
        }

        // Leap-day-spanning daily cadence across Feb 29, 2024.
        val leapDaily = generateSequence(LocalDate.of(2023, 11, 1)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(LocalDate.of(2024, 4, 30)) }
            .mapIndexed { i, d -> NavPoint(d, 100.0 + i * 0.1) }
            .toList()

        for (fixture in listOf(monthly, daily, dirty, sparse, leapDaily)) {
            for (window in RollingWindow.entries) {
                assertEquals(
                    "fixture head ${fixture.first().date}, window ${window.label}",
                    replicaRolling(fixture, window),
                    FinanceMath.calculateRollingReturns(fixture, window)
                )
            }
        }
    }

    // ---- Boundary: 65-day rolling baseline staleness is inclusive ----

    @Test
    fun isEligibleRollingBaselineAcceptsExactly65DaysAndRejects66() {
        val requestedStart = LocalDate.of(2024, 3, 1)
        val end = NavPoint(LocalDate.of(2024, 4, 1), 110.0)
        val at65 = NavPoint(LocalDate.of(2023, 12, 27), 100.0)
        val at66 = NavPoint(LocalDate.of(2023, 12, 26), 100.0)

        assertEquals(65L, ChronoUnit.DAYS.between(at65.date, requestedStart))
        assertEquals(66L, ChronoUnit.DAYS.between(at66.date, requestedStart))
        // Both spans satisfy the 1M minimum (25 days).
        assertTrue(ChronoUnit.DAYS.between(at65.date, end.date) >= 25L)
        assertTrue(ChronoUnit.DAYS.between(at66.date, end.date) >= 25L)

        assertTrue(PeriodSelection.isEligibleRollingBaseline(at65, end, requestedStart, 1L))
        assertFalse(PeriodSelection.isEligibleRollingBaseline(at66, end, requestedStart, 1L))
    }

    @Test
    fun oneMonthRollingAccepts65DayStaleBaselineAtTheBoundaryPoint() {
        // End 2024-04-01 pairs with the 2023-12-27 baseline (gap exactly 65 days),
        // and end 2024-05-01 pairs with 2024-04-01, so the summary is non-null and
        // contains the boundary point.
        val history = listOf(
            NavPoint(LocalDate.of(2023, 12, 27), 100.0),
            NavPoint(LocalDate.of(2024, 4, 1), 110.0),
            NavPoint(LocalDate.of(2024, 5, 1), 111.0)
        )

        val summary = FinanceMath.calculateRollingReturns(history, RollingWindow.ONE_MONTH)!!

        assertEquals(
            listOf(
                RollingReturnPoint(LocalDate.of(2023, 12, 27), LocalDate.of(2024, 4, 1), 10.0),
                RollingReturnPoint(
                    LocalDate.of(2024, 4, 1),
                    LocalDate.of(2024, 5, 1),
                    (1.0 / 110.0) * 100.0
                )
            ),
            summary.points
        )
    }

    @Test
    fun oneMonthRollingRejects66DayStaleBaselineAtTheBoundaryPoint() {
        // Two later accepted windows keep the summary non-null while the
        // 66-day-stale baseline is rejected for the 2024-04-01 end point.
        val history = listOf(
            NavPoint(LocalDate.of(2023, 12, 26), 100.0),
            NavPoint(LocalDate.of(2024, 4, 1), 110.0),
            NavPoint(LocalDate.of(2024, 5, 1), 111.0),
            NavPoint(LocalDate.of(2024, 6, 1), 112.0)
        )

        val summary = FinanceMath.calculateRollingReturns(history, RollingWindow.ONE_MONTH)!!

        assertEquals(
            listOf(LocalDate.of(2024, 4, 1), LocalDate.of(2024, 5, 1)),
            summary.points.map { it.startDate }
        )
        assertFalse(summary.points.any { it.endDate == LocalDate.of(2024, 4, 1) })
    }
}
