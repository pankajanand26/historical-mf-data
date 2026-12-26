package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.cleanDirectRegularHistories
import com.pankajanand.historicalmf.domain.CashFlow
import com.pankajanand.historicalmf.domain.DrawdownPoint
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.RollingReturnPoint
import com.pankajanand.historicalmf.domain.RollingWindow
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SimulationPoint
import com.pankajanand.historicalmf.domain.SipDataIssue
import com.pankajanand.historicalmf.domain.SipSimulationOutcome
import com.pankajanand.historicalmf.domain.TimeRange
import com.pankajanand.historicalmf.domain.cleanDrawdownPoints
import com.pankajanand.historicalmf.domain.cleanRollingReturnPoints
import com.pankajanand.historicalmf.domain.cleanSimulationPoints
import com.pankajanand.historicalmf.domain.dedupeLastWinsSortedBy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FinanceMathTest {

    @Test
    fun absoluteReturnAndCagr() {
        val absRet = FinanceMath.calculateAbsoluteReturn(100.0, 125.0)
        assertNotNull(absRet)
        assertEquals(25.0, absRet!!, 1e-6)

        val cagr = FinanceMath.calculateCagr(100.0, 121.0, 731L) // ~2 years
        assertNotNull(cagr)
        assertEquals(10.0, cagr!!, 0.1)

        assertNull(FinanceMath.calculateAbsoluteReturn(0.0, 10.0))
        assertNull(FinanceMath.calculateCagr(100.0, 120.0, 0L))
    }

    @Test
    fun periodReturnsRejectStaleBaselineAcrossMultiMonthNavGap() {
        val history = listOf(
            NavPoint(LocalDate.of(2022, 1, 1), 100.0),
            NavPoint(LocalDate.of(2022, 7, 1), 120.0),
            NavPoint(LocalDate.of(2024, 1, 1), 140.0)
        )
        // 1Y target is 2023-01-01; the nearest prior NAV is ~6 months stale.
        assertNull(FinanceMath.calculatePeriodReturn(history, 12))
        val summary = FinanceMath.calculateReturnsSummary(history)
        assertNull(summary.oneYear)
        assertNull(FinanceMath.calculateRangeReturn(history, TimeRange.ONE_YEAR))
    }

    @Test
    fun periodReturnFallsBackToAfterTargetBaselineWhenBeforeTargetIsStale() {
        val history = listOf(
            NavPoint(LocalDate.of(2023, 12, 1), 100.0),
            NavPoint(LocalDate.of(2024, 2, 1), 110.0),
            NavPoint(LocalDate.of(2025, 1, 20), 130.0)
        )
        // 1Y target is 2024-01-20: 2023-12-01 is 50 days stale, but 2024-02-01 is 12 days after.
        val detail = FinanceMath.calculatePeriodReturnDetails(history, 12)
        assertNotNull(detail)
        assertEquals(LocalDate.of(2024, 2, 1), detail!!.startDate)
        assertEquals(354L, detail.days)
        assertEquals(18.1818, detail.absoluteReturnPercent, 1e-3)
        // The after-target fallback keeps the period resolvable but incomplete:
        // the requested window (2024-01-20..2025-01-20) is not fully covered.
        assertEquals(LocalDate.of(2024, 1, 20), detail.requestedStartDate)
        assertEquals(LocalDate.of(2025, 1, 20), detail.requestedEndDate)
        assertFalse(detail.isCompletePeriod)
    }

    @Test
    fun monthlySeedDataUsesSharedBaselineForChartAndHistoricalOneYearReturn() {
        val start = LocalDate.of(2024, 1, 1)
        // Monthly seed-style NAVs on the 1st plus a mid-month latest NAV.
        val monthly = (0..24).map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m) }
        val latest = NavPoint(LocalDate.of(2026, 1, 15), 130.0)
        val history = monthly + latest

        // The 1Y target is 2025-01-15, so the shared baseline is 2025-01-01.
        // filterByRange() still starts at 2025-02-01, which used to drive the chart return.
        val rangePoints = FinanceMath.filterByRange(history, TimeRange.ONE_YEAR)
        assertEquals(LocalDate.of(2025, 2, 1), rangePoints.first().date)

        val summary = FinanceMath.calculateReturnsSummary(history)
        val chart = FinanceMath.calculateRangeReturn(history, TimeRange.ONE_YEAR)
        assertNotNull(chart)
        assertEquals(LocalDate.of(2025, 1, 1), chart!!.startDate)
        assertEquals(latest.date, chart.endDate)
        assertEquals(379L, chart.days)
        assertEquals(summary.oneYear!!, chart.absoluteReturnPercent, 1e-9)
        // The 379-day window's requested start is 2025-01-15 and the 2025-01-01
        // baseline sits on/before it, so the period is complete.
        assertEquals(LocalDate.of(2025, 1, 15), chart.requestedStartDate)
        assertEquals(latest.date, chart.requestedEndDate)
        assertTrue(chart.isCompletePeriod)

        val oldChartAbs = FinanceMath.calculateAbsoluteReturn(rangePoints.first().nav, rangePoints.last().nav)!!
        assertTrue(kotlin.math.abs(oldChartAbs - chart.absoluteReturnPercent) > 1.0)
    }

    @Test
    fun periodReturnAllowsSlightlyShortHistoryWithinTolerance() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 5), 100.0),
            NavPoint(LocalDate.of(2025, 1, 1), 110.0)
        )
        // 1Y target is 2024-01-01; earliest NAV is only 4 days later.
        val detail = FinanceMath.calculatePeriodReturnDetails(history, 12)
        assertNotNull(detail)
        assertEquals(LocalDate.of(2024, 1, 5), detail!!.startDate)
        assertEquals(LocalDate.of(2025, 1, 1), detail.endDate)
        assertEquals(362L, detail.days)
        assertEquals(10.0, detail.absoluteReturnPercent, 1e-9)
        assertNull(detail.cagrPercent)
        // The baseline starts after the requested start, so the window is incomplete.
        assertEquals(LocalDate.of(2024, 1, 1), detail.requestedStartDate)
        assertEquals(LocalDate.of(2025, 1, 1), detail.requestedEndDate)
        assertFalse(detail.isCompletePeriod)
    }

    @Test
    fun monthlySeedThreeYearChartCagrMatchesHistoricalTile() {
        val start = LocalDate.of(2021, 1, 1)
        val monthly = (0..48).map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m) }
        val history = monthly + NavPoint(LocalDate.of(2025, 2, 15), 200.0)

        val summary = FinanceMath.calculateReturnsSummary(history)
        val chart = FinanceMath.calculateRangeReturn(history, TimeRange.THREE_YEARS)
        assertNotNull(chart)
        assertEquals(summary.threeYearsCagr!!, chart!!.returnPercent, 1e-9)
        assertEquals(summary.threeYearsCagr!!, chart.cagrPercent!!, 1e-9)
        assertTrue(chart.isAnnualized)
        assertEquals(LocalDate.of(2022, 2, 1), chart.startDate)
        assertEquals(LocalDate.of(2025, 2, 15), chart.endDate)
    }

    @Test
    fun xirrMatchesKnownAnnualCompoundReturn() {
        val flows = listOf(
            CashFlow(LocalDate.of(2023, 1, 1), -10000.0),
            CashFlow(LocalDate.of(2025, 1, 1), 12100.0)
        )
        val xirr = FinanceMath.calculateXirr(flows)
        assertNotNull(xirr)
        assertEquals(10.0, xirr!!, 0.1)
    }

    @Test
    fun xirrHandlesNegativeReturnAndEdgeCases() {
        val lossFlows = listOf(
            CashFlow(LocalDate.of(2024, 1, 1), -10000.0),
            CashFlow(LocalDate.of(2025, 1, 1), 8000.0)
        )
        val xirr = FinanceMath.calculateXirr(lossFlows)
        assertNotNull(xirr)
        assertEquals(-20.0, xirr!!, 0.15)

        // All same sign -> null
        assertNull(FinanceMath.calculateXirr(listOf(CashFlow(LocalDate.of(2024, 1, 1), -100.0), CashFlow(LocalDate.of(2025, 1, 1), -100.0))))
        // Single cash flow -> null
        assertNull(FinanceMath.calculateXirr(listOf(CashFlow(LocalDate.of(2024, 1, 1), -100.0))))
    }

    @Test
    fun sipBacktestComputesUnitsAndPositiveGain() {
        val start = LocalDate.of(2023, 1, 1)
        val history = (0..24).map { m ->
            NavPoint(start.plusMonths(m.toLong()), 100.0 + m * 2.0)
        }
        val result = FinanceMath.simulateSip(
            schemeCode = 122639,
            schemeName = "Test Flexi Cap",
            rawHistory = history,
            monthlyAmount = 10000.0,
            startDate = start,
            endDate = start.plusMonths(24),
            annualStepUpPercent = 0.0
        )
        assertNotNull(result)
        assertEquals(25, result!!.installmentsCount)
        assertEquals(250_000.0, result.totalInvested, 1e-6)
        assertTrue(result.currentValue > result.totalInvested)
        assertTrue((result.annualizedReturnPercent ?: 0.0) > 0.0)
    }

    @Test
    fun sipDoesNotLookAheadBeyondHolidayTolerance() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 15), 100.0),
            NavPoint(LocalDate.of(2024, 2, 2), 101.0),
            NavPoint(LocalDate.of(2024, 3, 1), 102.0),
            NavPoint(LocalDate.of(2024, 3, 15), 103.0)
        )
        val result = FinanceMath.simulateSip(
            schemeCode = 1,
            schemeName = "Lookahead Test",
            rawHistory = history,
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 1, 15),
            endDate = LocalDate.of(2024, 3, 31)
        )
        assertNotNull(result)
        assertEquals(3, result!!.installmentsCount)
        // Feb 15 -> Mar 1 is 15 days ahead (beyond tolerance) so use previous NAV Feb 2
        assertEquals(
            listOf(LocalDate.of(2024, 1, 15), LocalDate.of(2024, 2, 2), LocalDate.of(2024, 3, 15)),
            result.series.map { it.date }
        )
    }

    @Test
    fun sipUsesPreviousNavInsteadOfFirstNavInScheduledMonth() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 25), 100.0),
            NavPoint(LocalDate.of(2024, 2, 3), 101.0),
            NavPoint(LocalDate.of(2024, 2, 20), 102.0),
            NavPoint(LocalDate.of(2024, 3, 28), 103.0),
            NavPoint(LocalDate.of(2024, 4, 25), 104.0)
        )
        val result = FinanceMath.simulateSip(
            schemeCode = 1,
            schemeName = "Backdate Test",
            rawHistory = history,
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 1, 25),
            endDate = LocalDate.of(2024, 4, 25)
        )
        assertNotNull(result)
        // Feb 25 -> Feb 20 (nearest previous), not Feb 3 (first NAV in February)
        // Mar 25 -> Mar 28 (next business day within tolerance)
        assertEquals(
            listOf(
                LocalDate.of(2024, 1, 25),
                LocalDate.of(2024, 2, 20),
                LocalDate.of(2024, 3, 28),
                LocalDate.of(2024, 4, 25)
            ),
            result!!.series.map { it.date }
        )
    }

    @Test
    fun sipUsesNextNavWithinHolidayTolerance() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 6, 28), 100.0), // Fri
            NavPoint(LocalDate.of(2024, 7, 29), 101.0), // Mon after Jul 28 schedule
            NavPoint(LocalDate.of(2024, 8, 28), 102.0),
            NavPoint(LocalDate.of(2024, 9, 30), 103.0)  // Mon after Sep 28 schedule
        )
        val result = FinanceMath.simulateSip(
            schemeCode = 1,
            schemeName = "Holiday Tolerance Test",
            rawHistory = history,
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 6, 28),
            endDate = LocalDate.of(2024, 9, 30)
        )
        assertNotNull(result)
        assertEquals(4, result!!.installmentsCount)
        assertEquals(
            listOf(
                LocalDate.of(2024, 6, 28),
                LocalDate.of(2024, 7, 29),
                LocalDate.of(2024, 8, 28),
                LocalDate.of(2024, 9, 30)
            ),
            result.series.map { it.date }
        )
    }

    @Test
    fun sipReturnsNullWhenSparseHistoryReusesTheSameNavDate() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 4, 1), 104.0)
        )
        val result = FinanceMath.simulateSip(
            schemeCode = 1,
            schemeName = "Sparse History Test",
            rawHistory = history,
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 1, 1),
            endDate = LocalDate.of(2024, 4, 30)
        )
        assertNull(result)

        val outcome = FinanceMath.simulateSipOutcome(
            schemeCode = 1,
            schemeName = "Sparse History Test",
            rawHistory = history,
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 1, 1),
            endDate = LocalDate.of(2024, 4, 30)
        )
        assertEquals(
            SipSimulationOutcome.InsufficientData(SipDataIssue.SPARSE_HISTORY),
            outcome
        )
    }

    @Test
    fun sipForwardToleranceBoundaryAcceptsFiveDaysButNotSix() {
        val exactFiveHistory = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 2, 6), 101.0), // exactly 5 days after Feb 1 schedule
            NavPoint(LocalDate.of(2024, 3, 1), 102.0)
        )
        val exactFive = FinanceMath.simulateSip(
            schemeCode = 1,
            schemeName = "Tolerance 5d",
            rawHistory = exactFiveHistory,
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 1, 1),
            endDate = LocalDate.of(2024, 3, 1)
        )
        assertNotNull(exactFive)
        assertEquals(3, exactFive!!.installmentsCount)
        assertEquals(
            listOf(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 6), LocalDate.of(2024, 3, 1)),
            exactFive.series.map { it.date }
        )

        val sixDayHistory = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 1, 15), 100.5),
            NavPoint(LocalDate.of(2024, 2, 7), 101.0), // 6 days after Feb 1 schedule -> reject forward NAV
            NavPoint(LocalDate.of(2024, 3, 1), 102.0)
        )
        val sixDay = FinanceMath.simulateSip(
            schemeCode = 1,
            schemeName = "Tolerance 6d",
            rawHistory = sixDayHistory,
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 1, 1),
            endDate = LocalDate.of(2024, 3, 1)
        )
        assertNotNull(sixDay)
        assertEquals(
            listOf(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 15), LocalDate.of(2024, 3, 1)),
            sixDay!!.series.map { it.date }
        )
    }

    @Test
    fun sipWithMonthlySeedStyleNavsAndMidMonthStartAnchorsToEffectiveStart() {
        val history = (0..5).map { m ->
            NavPoint(LocalDate.of(2024, 1, 1).plusMonths(m.toLong()), 100.0 + m)
        }
        val result = FinanceMath.simulateSip(
            schemeCode = 1,
            schemeName = "Seed Style Test",
            rawHistory = history,
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 1, 21),
            endDate = LocalDate.of(2024, 6, 30)
        )
        assertNotNull(result)
        assertEquals(5, result!!.installmentsCount)
        assertEquals(
            listOf(
                LocalDate.of(2024, 2, 1),
                LocalDate.of(2024, 3, 1),
                LocalDate.of(2024, 4, 1),
                LocalDate.of(2024, 5, 1),
                LocalDate.of(2024, 6, 1)
            ),
            result.series.map { it.date }
        )
        assertEquals(LocalDate.of(2024, 2, 1), result.effectiveStartDate)
    }

    @Test
    fun sipEndOfMonthAnchorDoesNotDrift() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 101.0),
            NavPoint(LocalDate.of(2024, 3, 31), 102.0)
        )
        val result = FinanceMath.simulateSip(
            schemeCode = 1,
            schemeName = "Month End Test",
            rawHistory = history,
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 1, 31),
            endDate = LocalDate.of(2024, 3, 31)
        )
        assertNotNull(result)
        assertEquals(3, result!!.installmentsCount)
        assertEquals(
            listOf(
                LocalDate.of(2024, 1, 31),
                LocalDate.of(2024, 2, 29),
                LocalDate.of(2024, 3, 31)
            ),
            result.series.map { it.date }
        )
    }

    @Test
    fun sipOutcomeReportsNoUsableHistoryWhenStartIsAfterLastNav() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 2, 1), 101.0)
        )
        val outcome = FinanceMath.simulateSipOutcome(
            schemeCode = 1,
            schemeName = "Start After History",
            rawHistory = history,
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 3, 1),
            endDate = LocalDate.of(2024, 6, 1)
        )
        assertEquals(
            SipSimulationOutcome.InsufficientData(SipDataIssue.NO_USABLE_HISTORY),
            outcome
        )
    }

    @Test
    fun sipOutcomeReportsInvalidInputForBadAmountOrDateRange() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 2, 1), 101.0)
        )
        fun outcome(amount: Double, start: LocalDate, end: LocalDate) =
            FinanceMath.simulateSipOutcome(
                schemeCode = 1,
                schemeName = "Invalid Input Test",
                rawHistory = history,
                monthlyAmount = amount,
                startDate = start,
                endDate = end
            )

        val invalid = SipSimulationOutcome.InsufficientData(SipDataIssue.INVALID_INPUT)
        assertEquals(invalid, outcome(0.0, LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 1)))
        assertEquals(invalid, outcome(-1_000.0, LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 1)))
        assertEquals(invalid, outcome(10_000.0, LocalDate.of(2024, 2, 1), LocalDate.of(2024, 1, 1)))
        assertEquals(invalid, outcome(10_000.0, LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 1)))
    }

    @Test
    fun sipOutcomeReportsNoUsableHistoryForEmptyOrOutOfRangeHistory() {
        val emptyOutcome = FinanceMath.simulateSipOutcome(
            schemeCode = 1,
            schemeName = "Empty History",
            rawHistory = emptyList(),
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 1, 1),
            endDate = LocalDate.of(2024, 12, 31)
        )
        assertEquals(
            SipSimulationOutcome.InsufficientData(SipDataIssue.NO_USABLE_HISTORY),
            emptyOutcome
        )

        val afterEndOutcome = FinanceMath.simulateSipOutcome(
            schemeCode = 1,
            schemeName = "History After End",
            rawHistory = listOf(
                NavPoint(LocalDate.of(2024, 1, 1), 100.0),
                NavPoint(LocalDate.of(2024, 2, 1), 101.0)
            ),
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2023, 1, 1),
            endDate = LocalDate.of(2023, 12, 31)
        )
        assertEquals(
            SipSimulationOutcome.InsufficientData(SipDataIssue.NO_USABLE_HISTORY),
            afterEndOutcome
        )
    }

    @Test
    fun sipOutcomeReportsInsufficientHistoryWithSingleUsablePoint() {
        val outcome = FinanceMath.simulateSipOutcome(
            schemeCode = 1,
            schemeName = "Single Usable Point",
            rawHistory = listOf(
                NavPoint(LocalDate.of(2023, 12, 1), 99.0),
                NavPoint(LocalDate.of(2024, 1, 1), 100.0),
                NavPoint(LocalDate.of(2024, 2, 1), 101.0)
            ),
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 1, 1),
            endDate = LocalDate.of(2024, 1, 15)
        )
        assertEquals(
            SipSimulationOutcome.InsufficientData(SipDataIssue.INSUFFICIENT_HISTORY),
            outcome
        )
    }

    @Test
    fun sipAppendsTerminalValuationAndOutcomeMatchesResult() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 15), 100.0),
            NavPoint(LocalDate.of(2024, 2, 15), 110.0),
            NavPoint(LocalDate.of(2024, 3, 10), 120.0)
        )
        val result = FinanceMath.simulateSip(
            schemeCode = 1,
            schemeName = "Terminal Point Test",
            rawHistory = history,
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 1, 15),
            endDate = LocalDate.of(2024, 3, 31)
        )
        assertNotNull(result)
        assertEquals(2, result!!.installmentsCount)
        assertEquals(20_000.0, result.totalInvested, 1e-6)
        assertEquals(3, result.series.size)
        assertEquals(
            listOf(
                LocalDate.of(2024, 1, 15),
                LocalDate.of(2024, 2, 15),
                LocalDate.of(2024, 3, 10)
            ),
            result.series.map { it.date }
        )
        val terminal = result.series.last()
        assertEquals(20_000.0, terminal.invested, 1e-6)
        assertEquals(result.currentValue, terminal.value, 1e-6)

        val outcome = FinanceMath.simulateSipOutcome(
            schemeCode = 1,
            schemeName = "Terminal Point Test",
            rawHistory = history,
            monthlyAmount = 10_000.0,
            startDate = LocalDate.of(2024, 1, 15),
            endDate = LocalDate.of(2024, 3, 31)
        )
        assertEquals(SipSimulationOutcome.Completed(result), outcome)
    }

    @Test
    fun sipStartsScheduleAtEffectiveStartForStepUpAndHistoryGaps() {
        val effectiveStart = LocalDate.of(2023, 7, 15)
        val history = (0..15).map { m ->
            NavPoint(effectiveStart.plusMonths(m.toLong()), 100.0)
        }
        val result = FinanceMath.simulateSip(
            schemeCode = 1,
            schemeName = "Effective Start Test",
            rawHistory = history,
            monthlyAmount = 1_000.0,
            startDate = LocalDate.of(2022, 1, 1),
            endDate = LocalDate.of(2024, 10, 31),
            annualStepUpPercent = 10.0
        )
        assertNotNull(result)
        // 16 installments from Jul 2023 to Oct 2024: 12 at 1000, 4 at 1100
        assertEquals(16, result!!.installmentsCount)
        assertEquals(16_400.0, result.totalInvested, 1e-6)
        assertEquals(effectiveStart, result.effectiveStartDate)
    }

    @Test
    fun lumpsumBacktestAndProjection() {
        val history = listOf(
            NavPoint(LocalDate.of(2021, 1, 1), 50.0),
            NavPoint(LocalDate.of(2022, 1, 1), 60.0),
            NavPoint(LocalDate.of(2023, 1, 1), 75.0),
            NavPoint(LocalDate.of(2024, 1, 1), 100.0)
        )
        val res = FinanceMath.simulateLumpsum(
            schemeCode = 1,
            schemeName = "Test Fund",
            rawHistory = history,
            amount = 50_000.0,
            startDate = LocalDate.of(2021, 1, 1),
            endDate = LocalDate.of(2024, 1, 1)
        )
        assertNotNull(res)
        assertEquals(1000.0, res!!.totalUnits, 1e-6)
        assertEquals(100_000.0, res.currentValue, 1e-6)
        assertEquals(100.0, res.absoluteReturnPercent, 1e-6)
        assertEquals(25.99, res.annualizedReturnPercent!!, 0.1)

        val proj = FinanceMath.projectLumpsum(100_000.0, 10.0, 2)
        assertEquals(121_000.0, proj.estimatedValue, 1e-2)
    }

    @Test
    fun riskMetricsAndNormalizationAndRangeFilter() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 3, 1), 120.0),
            NavPoint(LocalDate.of(2024, 6, 1), 90.0),
            NavPoint(LocalDate.of(2024, 9, 1), 110.0),
            NavPoint(LocalDate.of(2024, 12, 1), 130.0)
        )
        val risk = FinanceMath.calculateRiskMetrics(history)
        assertEquals(130.0, risk.periodHigh!!, 1e-6)
        assertEquals(90.0, risk.periodLow!!, 1e-6)
        assertEquals(-25.0, risk.maxDrawdown!!, 1e-6) // drop from 120 to 90 = -25%
        assertNotNull(risk.annualizedVolatility)

        val normalized = FinanceMath.normalizeSeriesTo100(history)
        assertEquals(100.0, normalized.first().second, 1e-6)
        assertEquals(130.0, normalized.last().second, 1e-6)

        val sixM = FinanceMath.filterByRange(history, TimeRange.SIX_MONTHS)
        assertTrue(sixM.size >= 3)
    }

    @Test
    fun riskMetricsResolveDuplicateDatesLastWins() {
        val clean = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 2, 1), 120.0),
            NavPoint(LocalDate.of(2024, 3, 1), 90.0),
            NavPoint(LocalDate.of(2024, 4, 1), 130.0)
        )
        val withLeadingDuplicate = listOf(
            NavPoint(LocalDate.of(2024, 2, 1), 999.0), // earlier duplicate must lose
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 2, 1), 120.0),
            NavPoint(LocalDate.of(2024, 3, 1), 90.0),
            NavPoint(LocalDate.of(2024, 4, 1), 130.0)
        )
        val deduped = FinanceMath.calculateRiskMetrics(withLeadingDuplicate)
        assertEquals(FinanceMath.calculateRiskMetrics(clean), deduped)
        assertEquals(-25.0, deduped.maxDrawdown!!, 1e-6)

        val withTrailingDuplicate = clean + NavPoint(LocalDate.of(2024, 3, 1), 60.0)
        val lastWins = FinanceMath.calculateRiskMetrics(withTrailingDuplicate)
        // Later Mar 1 NAV wins: peak 120 -> trough 60 is -50%.
        assertEquals(-50.0, lastWins.maxDrawdown!!, 1e-6)
        assertEquals(LocalDate.of(2024, 3, 1), lastWins.maxDrawdownTroughDate)

        // Invalid trailing duplicates (0 / negative / NaN / +Inf) never shadow the valid point.
        for (invalid in listOf(0.0, -5.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            val withInvalid = clean + NavPoint(LocalDate.of(2024, 3, 1), invalid)
            assertEquals(FinanceMath.calculateRiskMetrics(clean), FinanceMath.calculateRiskMetrics(withInvalid))
        }
    }

    @Test
    fun riskRatiosAreNullForPeriodsShorterThanOneYear() {
        val shortStart = LocalDate.of(2025, 1, 1)
        // Three months (~90 days) with a drawdown and a ~3% absolute return.
        val threeMonth = listOf(
            NavPoint(shortStart, 100.0),
            NavPoint(shortStart.plusDays(15), 102.0),
            NavPoint(shortStart.plusDays(30), 97.0),
            NavPoint(shortStart.plusDays(45), 101.0),
            NavPoint(shortStart.plusDays(60), 104.0),
            NavPoint(shortStart.plusDays(75), 100.0),
            NavPoint(shortStart.plusDays(90), 103.0)
        )
        val shortRisk = FinanceMath.calculateRiskMetrics(threeMonth)
        assertNotNull(shortRisk.annualizedVolatility)
        assertNull(shortRisk.sharpeRatio)
        assertNull(shortRisk.sortinoRatio)
        assertNull(shortRisk.calmarRatio)

        // 180-364 days used to be annualized via CAGR and fed into the ratios.
        val eightMonth = listOf(
            NavPoint(LocalDate.of(2025, 1, 1), 100.0),
            NavPoint(LocalDate.of(2025, 3, 1), 108.0),
            NavPoint(LocalDate.of(2025, 5, 1), 101.0),
            NavPoint(LocalDate.of(2025, 7, 1), 110.0),
            NavPoint(LocalDate.of(2025, 9, 1), 106.0)
        )
        val eightMonthRisk = FinanceMath.calculateRiskMetrics(eightMonth)
        assertNull(eightMonthRisk.sharpeRatio)
        assertNull(eightMonthRisk.sortinoRatio)
        assertNull(eightMonthRisk.calmarRatio)

        // Just below the one-year tolerance (360 days) stays null.
        val justUnderYearStart = LocalDate.of(2025, 1, 1)
        val justUnderYear = listOf(
            NavPoint(justUnderYearStart, 100.0),
            NavPoint(justUnderYearStart.plusDays(60), 108.0),
            NavPoint(justUnderYearStart.plusDays(120), 97.0),
            NavPoint(justUnderYearStart.plusDays(180), 110.0),
            NavPoint(justUnderYearStart.plusDays(240), 102.0),
            NavPoint(justUnderYearStart.plusDays(300), 106.0),
            NavPoint(justUnderYearStart.plusDays(359), 104.0)
        )
        val justUnderYearRisk = FinanceMath.calculateRiskMetrics(justUnderYear)
        assertNull(justUnderYearRisk.sharpeRatio)
        assertNull(justUnderYearRisk.sortinoRatio)
        assertNull(justUnderYearRisk.calmarRatio)
    }

    @Test
    fun riskRatiosAllowCalendarYearRangeShortenedByWeekend() {
        // 1Y cutoff for Monday 2026-03-02 is Sunday 2025-03-02, so filterByRange starts Monday 2025-03-03.
        val history = listOf(
            NavPoint(LocalDate.of(2025, 3, 3), 100.0),
            NavPoint(LocalDate.of(2025, 6, 2), 110.0),
            NavPoint(LocalDate.of(2025, 9, 1), 95.0),
            NavPoint(LocalDate.of(2025, 12, 1), 108.0),
            NavPoint(LocalDate.of(2026, 3, 2), 105.0)
        )
        val rangePoints = FinanceMath.filterByRange(history, TimeRange.ONE_YEAR)
        assertTrue(java.time.temporal.ChronoUnit.DAYS.between(rangePoints.first().date, rangePoints.last().date) < 365L)

        val risk = FinanceMath.calculateRiskMetrics(rangePoints)
        assertNotNull(risk.sharpeRatio)
        assertNotNull(risk.sortinoRatio)
        assertNotNull(risk.calmarRatio)
    }

    @Test
    fun riskRatiosRequireAtLeastFiveObservationsForLongHistory() {
        val fourPointLong = listOf(
            NavPoint(LocalDate.of(2023, 1, 1), 100.0),
            NavPoint(LocalDate.of(2023, 7, 1), 90.0),
            NavPoint(LocalDate.of(2024, 1, 1), 110.0),
            NavPoint(LocalDate.of(2025, 1, 1), 100.0)
        )
        val risk = FinanceMath.calculateRiskMetrics(fourPointLong)
        assertNull(risk.sharpeRatio)
        assertNull(risk.sortinoRatio)
        assertNull(risk.calmarRatio)
    }

    @Test
    fun riskRatiosAreNullForTwoPointHistory() {
        val shortTwoPoint = listOf(
            NavPoint(LocalDate.of(2025, 1, 1), 100.0),
            NavPoint(LocalDate.of(2025, 4, 1), 90.0)
        )
        val shortRisk = FinanceMath.calculateRiskMetrics(shortTwoPoint)
        assertNull(shortRisk.sharpeRatio)
        assertNull(shortRisk.sortinoRatio)
        assertNull(shortRisk.calmarRatio)

        // Even a long two-point history has too few observations for risk ratios.
        val longTwoPoint = listOf(
            NavPoint(LocalDate.of(2023, 1, 1), 120.0),
            NavPoint(LocalDate.of(2025, 1, 1), 100.0)
        )
        val longRisk = FinanceMath.calculateRiskMetrics(longTwoPoint)
        assertNull(longRisk.sharpeRatio)
        assertNull(longRisk.sortinoRatio)
        assertNull(longRisk.calmarRatio)
    }

    @Test
    fun indianCurrencyFormatting() {
        assertEquals("₹500", FinanceMath.formatInr(500.0))
        assertEquals("₹12,345", FinanceMath.formatInr(12345.0))
        assertEquals("₹1,23,456", FinanceMath.formatInr(123456.0))
        assertEquals("₹12,34,567.89", FinanceMath.formatInr(1234567.89, 2))
        assertEquals("-₹1,00,000", FinanceMath.formatInr(-100000.0))
    }

    @Test
    fun rollingReturnsAcrossRanges() {
        // 6 years of smooth 1% monthly compounding (~12.68% annual)
        val start = LocalDate.of(2020, 1, 1)
        val history = (0..72).map { m ->
            NavPoint(start.plusMonths(m.toLong()), 100.0 * Math.pow(1.01, m.toDouble()))
        }

        val r1y = FinanceMath.calculateRollingReturns(history, com.pankajanand.historicalmf.domain.RollingWindow.ONE_YEAR)
        assertNotNull(r1y)
        assertEquals(61, r1y!!.points.size)
        assertEquals(12.68, r1y.average, 0.25)
        assertEquals(12.68, r1y.median, 0.25)
        assertEquals(100.0, r1y.nonNegativePercent, 1e-6)
        assertEquals(100.0, r1y.buckets.sumOf { it.percent }, 1e-3)

        val r3y = FinanceMath.calculateRollingReturns(history, com.pankajanand.historicalmf.domain.RollingWindow.THREE_YEARS)
        assertNotNull(r3y)
        assertEquals(37, r3y!!.points.size)
        assertEquals(12.68, r3y.average, 0.25)

        val r5y = FinanceMath.calculateRollingReturns(history, com.pankajanand.historicalmf.domain.RollingWindow.FIVE_YEARS)
        assertNotNull(r5y)
        assertEquals(13, r5y!!.points.size)
        assertEquals(12.68, r5y.average, 0.25)
    }

    @Test
    fun rollingReturnsDeduplicateNavDates() {
        val start = LocalDate.of(2023, 1, 1)
        val clean = (0..14).map { m ->
            NavPoint(start.plusMonths(m.toLong()), 100.0 + m)
        }
        val withDuplicate = clean.toMutableList().apply {
            // Prepended duplicate loses: last-in-input NAV per date wins via
            // dedupeLastWinsSortedBy, the unified policy shared with drawdown/month-end alignment.
            add(0, NavPoint(LocalDate.of(2024, 2, 1), 999.0))
        }

        val baseline = FinanceMath.calculateRollingReturns(clean, RollingWindow.ONE_YEAR)
        val deduped = FinanceMath.calculateRollingReturns(withDuplicate, RollingWindow.ONE_YEAR)

        assertNotNull(baseline)
        assertNotNull(deduped)
        assertEquals(3, baseline!!.points.size)
        assertEquals(baseline.points, deduped!!.points)
        assertEquals(baseline.average, deduped.average, 1e-9)
        assertEquals(baseline.buckets, deduped.buckets)

        // A trailing duplicate wins over the earlier point at the same date.
        val trailingClean = clean.map { if (it.date == LocalDate.of(2024, 2, 1)) it.copy(nav = 200.0) else it }
        val withTrailing = clean + NavPoint(LocalDate.of(2024, 2, 1), 200.0)
        assertEquals(
            FinanceMath.calculateRollingReturns(trailingClean, RollingWindow.ONE_YEAR),
            FinanceMath.calculateRollingReturns(withTrailing, RollingWindow.ONE_YEAR)
        )

        // Invalid trailing duplicates never shadow the valid point.
        for (invalid in listOf(0.0, -5.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            val withInvalid = clean + NavPoint(LocalDate.of(2024, 2, 1), invalid)
            assertEquals(baseline, FinanceMath.calculateRollingReturns(withInvalid, RollingWindow.ONE_YEAR))
        }
    }

    @Test
    fun oneMonthRollingReturnsUseWindowSpecificBuckets() {
        val monthlyReturns = listOf(-0.01, 0.005, 0.0, 0.015, 0.03, 0.05, 0.075)
        var nav = 100.0
        var date = LocalDate.of(2024, 1, 1)
        val history = mutableListOf(NavPoint(date, nav))
        monthlyReturns.forEach { r ->
            date = date.plusMonths(1)
            nav *= (1.0 + r)
            history.add(NavPoint(date, nav))
        }

        val summary = FinanceMath.calculateRollingReturns(history, RollingWindow.ONE_MONTH)

        assertNotNull(summary)
        assertEquals(
            listOf("< 0%", "0–1%", "1–2%", "2–4%", "4–7%", "≥ 7%"),
            summary!!.buckets.map { it.label }
        )
        assertEquals(listOf(1, 2, 1, 1, 1, 1), summary.buckets.map { it.count })
        assertEquals(100.0, summary.buckets.sumOf { it.percent }, 1e-6)
    }

    @Test
    fun shortWindowBucketEdgesScaleWithWindow() {
        // 73 monthly points (6 years) so the annualized 3Y/5Y windows also resolve.
        val history = (0..72).map { m ->
            NavPoint(LocalDate.of(2024, 1, 1).plusMonths(m.toLong()), 100.0 + m)
        }

        assertEquals(
            listOf("< 0%", "0–1%", "1–2%", "2–4%", "4–7%", "≥ 7%"),
            FinanceMath.calculateRollingReturns(history, RollingWindow.ONE_MONTH)!!.buckets.map { it.label }
        )
        assertEquals(
            listOf("< 0%", "0–3%", "3–6%", "6–10%", "10–15%", "≥ 15%"),
            FinanceMath.calculateRollingReturns(history, RollingWindow.THREE_MONTHS)!!.buckets.map { it.label }
        )
        assertEquals(
            listOf("< 0%", "0–5%", "5–10%", "10–15%", "15–25%", "≥ 25%"),
            FinanceMath.calculateRollingReturns(history, RollingWindow.SIX_MONTHS)!!.buckets.map { it.label }
        )
        assertEquals(
            listOf("< 0%", "0–5%", "5–10%", "10–20%", "20–35%", "≥ 35%"),
            FinanceMath.calculateRollingReturns(history, RollingWindow.ONE_YEAR)!!.buckets.map { it.label }
        )
        // Annualized windows use annual-return-scale edges, tuned separately per horizon.
        assertEquals(
            listOf("< 0%", "0–8%", "8–13%", "13–17%", "17–22%", "≥ 22%"),
            FinanceMath.calculateRollingReturns(history, RollingWindow.THREE_YEARS)!!.buckets.map { it.label }
        )
        assertEquals(
            listOf("< 0%", "0–9%", "9–13%", "13–16%", "16–20%", "≥ 20%"),
            FinanceMath.calculateRollingReturns(history, RollingWindow.FIVE_YEARS)!!.buckets.map { it.label }
        )
    }

    @Test
    fun zeroReturnWindowsCountAsNonNegative() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 2, 1), 100.0), // 0%
            NavPoint(LocalDate.of(2024, 3, 1), 102.0), // +2%
            NavPoint(LocalDate.of(2024, 4, 1), 101.0)  // negative
        )

        val summary = FinanceMath.calculateRollingReturns(history, RollingWindow.ONE_MONTH)

        assertNotNull(summary)
        assertEquals(3, summary!!.points.size)
        assertEquals(2, summary.nonNegativeCount)
        assertEquals(1, summary.negativeCount)
        assertEquals(200.0 / 3.0, summary.nonNegativePercent, 1e-6)
        assertEquals(1, summary.buckets.first { it.label == "0–1%" }.count)
    }

    @Test
    fun rollingBucketEdgesAreLowerInclusiveAtExactEdges() {
        // NAV resets make each 1M step an exact edge return computed from 10000:
        // +1%, -0.99%, +2%, -1.96%, +4%, -3.85%, +7%, -6.54%. Exact-edge returns
        // must land in the bucket starting at that edge, not the one below it,
        // with the negative steps collected in the separate < 0% bucket.
        val navs = listOf(
            10000.0, 10100.0, 10000.0, 10200.0, 10000.0, 10400.0,
            10000.0, 10700.0, 10000.0
        )
        val history = navs.mapIndexed { i, nav ->
            NavPoint(LocalDate.of(2024, 1, 1).plusMonths(i.toLong()), nav)
        }

        val summary = FinanceMath.calculateRollingReturns(history, RollingWindow.ONE_MONTH)

        assertNotNull(summary)
        assertEquals(listOf(4, 0, 1, 1, 1, 1), summary!!.buckets.map { it.count })
    }

    @Test
    fun oneYearBucketEdgesAreLowerInclusiveAtTwentyAndThirtyFivePercent() {
        // 27 monthly points with NAV plateaus at 12000 (m = 12, 13) and 13500
        // (m = 25, 26) yield 15 1Y windows: +20% lands in the lower-inclusive
        // interior bucket 20–35% (2 windows), 0% in 0–5% (10), -16.67% in < 0%
        // (1), +12.5% in 10–20% (1), and exactly +35% in the top bucket ≥ 35% (1).
        val history = (0..26).map { m ->
            NavPoint(
                LocalDate.of(2023, 1, 1).plusMonths(m.toLong()),
                when (m) {
                    12, 13 -> 12000.0
                    25, 26 -> 13500.0
                    else -> 10000.0
                }
            )
        }

        val summary = FinanceMath.calculateRollingReturns(history, RollingWindow.ONE_YEAR)

        assertNotNull(summary)
        assertEquals(15, summary!!.points.size)
        assertEquals(listOf(1, 10, 0, 1, 2, 1), summary.buckets.map { it.count })
        assertEquals(14, summary.nonNegativeCount)
        assertEquals(1, summary.negativeCount)
        assertEquals(1400.0 / 15.0, summary.nonNegativePercent, 1e-6)
        assertEquals(100.0, summary.buckets.sumOf { it.percent }, 1e-6)
    }

    @Test
    fun rollingWindowBucketEdgesAreIntegralIncreasingAndLabelsFitUiColumn() {
        // 73 monthly points (6 years) so every window, including annualized 3Y/5Y, resolves.
        val history = (0..72).map { m ->
            NavPoint(LocalDate.of(2024, 1, 1).plusMonths(m.toLong()), 100.0 + m)
        }

        for (window in RollingWindow.entries) {
            val edges = window.bucketEdgesPercent
            assertEquals(5, edges.size)
            assertEquals(0.0, edges.first(), 0.0)
            edges.forEach { edge ->
                assertTrue(edge.isFinite())
                assertEquals(edge.toLong().toDouble(), edge, 0.0)
            }
            assertTrue(edges.zipWithNext().all { (a, b) -> a < b })

            val summary = FinanceMath.calculateRollingReturns(history, window)
            assertNotNull(summary)
            assertEquals(6, summary!!.buckets.size)
            assertEquals("< 0%", summary.buckets.first().label)
            assertTrue(summary.buckets.last().label.startsWith("≥ "))
            summary.buckets.forEach { bucket ->
                assertTrue("label '${bucket.label}' too long for the 46.dp column", bucket.label.length <= 6)
            }
            assertEquals(summary.points.size, summary.buckets.sumOf { it.count })
            assertEquals(100.0, summary.buckets.sumOf { it.percent }, 1e-6)
        }
    }

    @Test
    fun deeperAnalyticsCalculations() {
        val history = listOf(
            NavPoint(LocalDate.of(2022, 12, 30), 100.0),
            NavPoint(LocalDate.of(2023, 3, 31), 120.0),
            NavPoint(LocalDate.of(2023, 6, 30), 90.0),  // -25% drawdown from 120
            NavPoint(LocalDate.of(2023, 9, 30), 108.0),
            NavPoint(LocalDate.of(2023, 12, 29), 125.0), // recovered past 120
            NavPoint(LocalDate.of(2024, 6, 30), 140.0),
            NavPoint(LocalDate.of(2024, 12, 31), 150.0)
        )

        val risk = FinanceMath.calculateRiskMetrics(history, riskFreeRatePercent = 6.5)
        assertEquals(-25.0, risk.maxDrawdown!!, 1e-6)
        assertEquals(LocalDate.of(2023, 3, 31), risk.maxDrawdownPeakDate)
        assertEquals(LocalDate.of(2023, 6, 30), risk.maxDrawdownTroughDate)
        assertEquals(LocalDate.of(2023, 12, 29), risk.maxDrawdownRecoveryDate)
        assertTrue(risk.isDrawdownRecovered)
        assertNotNull(risk.sharpeRatio)
        assertNotNull(risk.sortinoRatio)
        assertNotNull(risk.calmarRatio)
        assertNotNull(risk.downsideDeviation)

        val dd = FinanceMath.calculateDrawdownSeries(history)
        assertEquals(history.size, dd.size)
        assertEquals(0.0, dd.first().drawdownPercent, 1e-6)
        assertEquals(-25.0, dd[2].drawdownPercent, 1e-6)
        assertEquals(0.0, dd[4].drawdownPercent, 1e-6)

        val cal = FinanceMath.calculateCalendarAndMonthlyReturns(history)
        assertTrue(cal.any { it.year == 2023 && Math.abs((it.yearReturnPercent ?: 0.0) - 25.0) < 0.01 })
        assertTrue(cal.any { it.year == 2024 && Math.abs((it.yearReturnPercent ?: 0.0) - 20.0) < 0.01 })

        val (rank, total, topPct) = FinanceMath.computeRankAndTopPercent(18.0, listOf(10.0, 15.0, 18.0, 22.0))
        assertEquals(2, rank)
        assertEquals(4, total)
        assertEquals(50, topPct)

        val peer1 = history.map { NavPoint(it.date, it.nav * 2.0) }
        val overlay = FinanceMath.calculateCategoryAverageOverlay(history, listOf(peer1))
        assertEquals(history.size, overlay.size)
        assertEquals(history.first().nav, overlay.first().nav, 1e-4)
        assertEquals(history.last().nav, overlay.last().nav, 1e-4)
    }

    @Test
    fun ulcerIndexMatchesFormula() {
        // Drawdowns: 0%, 0%, -25%, -10%, 0% -> mean sq = (0 + 0 + 625 + 100 + 0) / 5 = 145 -> sqrt(145) = 12.04159
        val pts = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 2, 1), 120.0),
            NavPoint(LocalDate.of(2024, 3, 1), 90.0),
            NavPoint(LocalDate.of(2024, 4, 1), 108.0),
            NavPoint(LocalDate.of(2024, 5, 1), 125.0)
        )
        val ui = FinanceMath.calculateUlcerIndex(pts)
        assertNotNull(ui)
        assertEquals(kotlin.math.sqrt(145.0), ui!!, 1e-5)

        val risk = FinanceMath.calculateRiskMetrics(pts)
        assertNotNull(risk.ulcerIndex)
        assertEquals(ui, risk.ulcerIndex!!, 1e-5)
    }

    @Test
    fun findAthPeakBeforeDedupesDuplicateDatesLastWins() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 2, 1), 300.0), // earlier duplicate must lose
            NavPoint(LocalDate.of(2024, 2, 1), 150.0),
            NavPoint(LocalDate.of(2024, 3, 1), 140.0),
            NavPoint(LocalDate.of(2024, 3, 15), 160.0),
            NavPoint(LocalDate.of(2024, 3, 15), 0.0), // invalid duplicate ignored, 160 stays
            NavPoint(LocalDate.of(2024, 3, 20), Double.NaN), // NaN is ignored too
            NavPoint(LocalDate.of(2024, 3, 21), Double.POSITIVE_INFINITY), // Inf is ignored too
            NavPoint(LocalDate.of(2024, 4, 1), 500.0) // on/after cutoff is excluded
        )
        assertEquals(
            NavPoint(LocalDate.of(2024, 3, 15), 160.0),
            FinanceMath.findAthPeakBefore(history, LocalDate.of(2024, 4, 1))
        )
        assertNull(FinanceMath.findAthPeakBefore(history, LocalDate.of(2024, 1, 1)))
    }

    @Test
    fun athBaselineRiskMetricsStayConsistentForSubWindow() {
        val sub = listOf(
            NavPoint(LocalDate.of(2023, 6, 1), 90.0),
            NavPoint(LocalDate.of(2023, 9, 1), 120.0)
        )
        val peakDate = LocalDate.of(2023, 3, 1)

        // Range-only metrics see no drawdown inside the sub-window
        val rangeOnly = FinanceMath.calculateRiskMetrics(sub)
        assertEquals(0.0, rangeOnly.maxDrawdown!!, 1e-6)
        assertEquals(0.0, rangeOnly.ulcerIndex!!, 1e-6)
        assertNull(rangeOnly.maxDrawdownPeakDate)
        assertNull(rangeOnly.maxDrawdownTroughDate)

        // ATH-baseline metrics: drawdown, dates, durations and Ulcer Index all refer to the same series
        val athOngoing = FinanceMath.calculateRiskMetrics(
            sub,
            baselinePeak = 150.0,
            baselinePeakDate = peakDate
        )
        assertEquals(-40.0, athOngoing.maxDrawdown!!, 1e-6)
        assertEquals(peakDate, athOngoing.maxDrawdownPeakDate)
        assertEquals(LocalDate.of(2023, 6, 1), athOngoing.maxDrawdownTroughDate)
        assertNull(athOngoing.maxDrawdownRecoveryDate)
        assertTrue(!athOngoing.isDrawdownRecovered)
        assertEquals(92L, athOngoing.peakToTroughDays)
        assertEquals(92L, athOngoing.troughToRecoveryDays)
        assertEquals(184L, athOngoing.recoveryDays)
        assertEquals(kotlin.math.sqrt(1000.0), athOngoing.ulcerIndex!!, 1e-6)
        assertNull(athOngoing.calmarRatio)
        assertEquals(
            FinanceMath.calculateUlcerIndex(sub, baselinePeak = 150.0)!!,
            athOngoing.ulcerIndex!!,
            1e-6
        )
        assertEquals(
            FinanceMath.calculateDrawdownSeries(sub, baselinePeak = 150.0).minOf { it.drawdownPercent },
            athOngoing.maxDrawdown!!,
            1e-6
        )

        // Once NAV recovers past the ATH baseline, recovery dates/durations stay consistent
        val recoveredSub = sub + NavPoint(LocalDate.of(2023, 12, 1), 160.0)
        val athRecovered = FinanceMath.calculateRiskMetrics(
            recoveredSub,
            baselinePeak = 150.0,
            baselinePeakDate = peakDate
        )
        assertEquals(-40.0, athRecovered.maxDrawdown!!, 1e-6)
        assertEquals(peakDate, athRecovered.maxDrawdownPeakDate)
        assertEquals(LocalDate.of(2023, 6, 1), athRecovered.maxDrawdownTroughDate)
        assertEquals(LocalDate.of(2023, 12, 1), athRecovered.maxDrawdownRecoveryDate)
        assertTrue(athRecovered.isDrawdownRecovered)
        assertEquals(92L, athRecovered.peakToTroughDays)
        assertEquals(183L, athRecovered.troughToRecoveryDays)
        assertEquals(275L, athRecovered.recoveryDays)
        assertEquals(kotlin.math.sqrt(2000.0 / 3.0), athRecovered.ulcerIndex!!, 1e-6)
        assertNull(athRecovered.calmarRatio)
        assertEquals(
            FinanceMath.calculateDrawdownSeries(recoveredSub, baselinePeak = 150.0).minOf { it.drawdownPercent },
            athRecovered.maxDrawdown!!,
            1e-6
        )

        // An in-window peak can produce a deeper drawdown than the baseline; recovery must use that new peak
        val mixed = listOf(
            NavPoint(LocalDate.of(2023, 6, 1), 140.0), // -6.67% from baseline 150
            NavPoint(LocalDate.of(2023, 8, 1), 180.0), // new peak inside window
            NavPoint(LocalDate.of(2023, 9, 1), 108.0), // -40% from new peak 180
            NavPoint(LocalDate.of(2023, 10, 1), 160.0), // above baseline 150, still below new peak 180
            NavPoint(LocalDate.of(2023, 12, 1), 190.0) // recovered against new peak
        )
        val athMixed = FinanceMath.calculateRiskMetrics(
            mixed,
            baselinePeak = 150.0,
            baselinePeakDate = peakDate
        )
        assertEquals(-40.0, athMixed.maxDrawdown!!, 1e-6)
        assertEquals(LocalDate.of(2023, 8, 1), athMixed.maxDrawdownPeakDate)
        assertEquals(LocalDate.of(2023, 9, 1), athMixed.maxDrawdownTroughDate)
        assertEquals(LocalDate.of(2023, 12, 1), athMixed.maxDrawdownRecoveryDate)
        assertTrue(athMixed.isDrawdownRecovered)
        assertEquals(31L, athMixed.peakToTroughDays)
        assertEquals(91L, athMixed.troughToRecoveryDays)
        assertEquals(122L, athMixed.recoveryDays)
        assertNull(athMixed.calmarRatio)
        assertEquals(
            FinanceMath.calculateDrawdownSeries(mixed, baselinePeak = 150.0).minOf { it.drawdownPercent },
            athMixed.maxDrawdown!!,
            1e-6
        )
        assertEquals(
            FinanceMath.calculateUlcerIndex(mixed, baselinePeak = 150.0)!!,
            athMixed.ulcerIndex!!,
            1e-6
        )

        // A baseline at or below the first window NAV is a no-op
        val ignoredBaseline = FinanceMath.calculateRiskMetrics(
            sub,
            baselinePeak = 50.0,
            baselinePeakDate = peakDate
        )
        assertEquals(rangeOnly.maxDrawdown!!, ignoredBaseline.maxDrawdown!!, 1e-6)
        assertEquals(rangeOnly.ulcerIndex!!, ignoredBaseline.ulcerIndex!!, 1e-6)
        assertNull(ignoredBaseline.maxDrawdownTroughDate)

        // Baseline peak without an explicit date still falls back safely to the window start
        val athNoDate = FinanceMath.calculateRiskMetrics(sub, baselinePeak = 150.0)
        assertEquals(-40.0, athNoDate.maxDrawdown!!, 1e-6)
        assertEquals(LocalDate.of(2023, 6, 1), athNoDate.maxDrawdownPeakDate)
        assertEquals(LocalDate.of(2023, 6, 1), athNoDate.maxDrawdownTroughDate)
    }

    @Test
    fun freefincalCaptureAndConsistencyIdenticalAndOutperforming() {
        // Build 18 months with alternating up and down benchmark months
        val benchRets = listOf(0.04, -0.02, 0.03, -0.04, 0.05, -0.01, 0.02, -0.03, 0.06, -0.02, 0.04, -0.05, 0.03, -0.02, 0.05, -0.01, 0.03, -0.02)
        // Outperforming fund: gains 1.2x in up months, loses 0.5x in down months
        val fundRets = benchRets.map { if (it >= 0.0) it * 1.2 else it * 0.5 }
        // Hedge fund: gains even in down months (negative DCR)
        val negDcrRets = benchRets.map { if (it >= 0.0) it * 0.8 else 0.01 }

        fun toSeries(rets: List<Double>): List<NavPoint> {
            val out = mutableListOf(NavPoint(LocalDate.of(2023, 1, 31), 100.0))
            var nav = 100.0
            rets.forEachIndexed { idx, r ->
                nav *= (1.0 + r)
                out.add(NavPoint(LocalDate.of(2023, 1, 31).plusMonths((idx + 1).toLong()), nav))
            }
            return out
        }

        val bench = toSeries(benchRets)
        val fund = toSeries(fundRets)
        val negFund = toSeries(negDcrRets)

        // 1. Identical fund vs benchmark -> UCR = 100%, DCR = 100%, Capture Ratio = 1.0
        val selfCap = FinanceMath.calculateFreefincalCapture(1, "Bench", bench, 1, "Bench", bench, "MAX", null)
        assertNotNull(selfCap)
        assertEquals(9, selfCap!!.upMonths)
        assertEquals(9, selfCap.downMonths)
        assertEquals(100.0, selfCap.upsideCaptureRatioPct!!, 1e-4)
        assertEquals(100.0, selfCap.downsideCaptureRatioPct!!, 1e-4)
        assertEquals(1.0, selfCap.captureRatio!!, 1e-4)
        assertEquals(selfCap.benchUlcerIndex!!, selfCap.fundUlcerIndex!!, 1e-4)

        // 2. Outperforming fund -> UCR > 100%, DCR < 100%, CR > 1.0
        val cap = FinanceMath.calculateFreefincalCapture(2, "Alpha", fund, 1, "Bench", bench, "MAX", null)
        assertNotNull(cap)
        assertTrue(cap!!.upsideCaptureRatioPct!! > 115.0)
        assertTrue(cap.downsideCaptureRatioPct!! < 55.0)
        assertTrue(cap.captureRatio!! > 2.0)

        // 3. Negative DCR case (fund gained during benchmark down months)
        val negCap = FinanceMath.calculateFreefincalCapture(3, "Hedge", negFund, 1, "Bench", bench, "MAX", null)
        assertNotNull(negCap)
        assertTrue(negCap!!.downsideCaptureRatioPct!! < 0.0)
        assertTrue(negCap.fundDownsideCagrPct!! > 0.0)
        assertTrue(negCap.benchDownsideCagrPct!! < 0.0)

        // 4. Rolling consistency over 1Y window
        val cons = FinanceMath.calculateFreefincalRollingConsistency(
            fund,
            bench,
            com.pankajanand.historicalmf.domain.RollingWindow.ONE_YEAR
        )
        assertNotNull(cons)
        assertTrue(cons!!.totalWindows >= 5)
        assertEquals(100.0, cons.returnOutperformanceConsistencyPct, 1e-4)
    }

    @Test
    fun drawdownAuditAndAthBaselineAndUlcerScoreAndCategoryNormalization() {
        // Duplicate dates should be deduplicated cleanly
        val raw = listOf(
            NavPoint(LocalDate.of(2023, 1, 1), 100.0),
            NavPoint(LocalDate.of(2023, 3, 1), 150.0),
            NavPoint(LocalDate.of(2023, 3, 1), 150.0), // dup
            NavPoint(LocalDate.of(2023, 6, 1), 90.0),  // -40% from 150
            NavPoint(LocalDate.of(2023, 9, 1), 120.0),
            NavPoint(LocalDate.of(2023, 12, 1), 160.0) // recovered past 150
        )
        val risk = FinanceMath.calculateRiskMetrics(raw)
        assertEquals(-40.0, risk.maxDrawdown!!, 1e-6)
        assertEquals(92L, risk.peakToTroughDays)
        assertEquals(183L, risk.troughToRecoveryDays)
        assertEquals(275L, risk.recoveryDays)
        assertTrue(risk.isDrawdownRecovered)

        // Sub-window drawdown WITH ATH baselinePeak=150 shows -40% instead of 0%
        val sub = listOf(
            NavPoint(LocalDate.of(2023, 6, 1), 90.0),
            NavPoint(LocalDate.of(2023, 9, 1), 120.0)
        )
        val ddPeriodOnly = FinanceMath.calculateDrawdownSeries(sub)
        assertEquals(0.0, ddPeriodOnly.first().drawdownPercent, 1e-6)
        val ddFromAth = FinanceMath.calculateDrawdownSeries(sub, baselinePeak = 150.0)
        assertEquals(-40.0, ddFromAth.first().drawdownPercent, 1e-6)
        assertEquals(-20.0, ddFromAth.last().drawdownPercent, 1e-6)

        // Freefincal rolling 90d Ulcer Score: smoother fund beats volatile benchmark 100% of periods
        val start = LocalDate.of(2023, 1, 1)
        val smoothFund = (0..18).map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m * 1.5) }
        val wildBench = (0..18).map { m -> NavPoint(start.plusMonths(m.toLong()), if (m % 2 == 0) 100.0 else 80.0) }
        val us = FinanceMath.calculateFreefincalUlcerScore(smoothFund, wildBench)
        assertNotNull(us)
        assertEquals(100.0, us!!.ulcerScorePct, 1e-4)
        assertTrue(us.fundAvgUlcer90d < us.benchAvgUlcer90d)

        // Category normalization merges singular/plural AMFI variants
        assertEquals("Large Cap Fund", FinanceMath.normalizeCategoryName("Open Ended Schemes ( Equity Scheme - Large Cap Fund )"))
        assertEquals("Large Cap Fund", FinanceMath.normalizeCategoryName("Open Ended Schemes ( Equity Schemes - Large Cap Fund )"))
        assertEquals("ELSS", FinanceMath.normalizeCategoryName("Open Ended Schemes ( Equity Schemes - ELSS- Tax Saver Fund )"))
        assertEquals("ELSS", FinanceMath.normalizeCategoryName("Open Ended Schemes ( Equity Scheme - ELSS )"))
        assertEquals("Large & Mid Cap Fund", FinanceMath.normalizeCategoryName("Open Ended Schemes ( Equity Schemes - Large & Mid Cap Fund )"))
        assertEquals(147622, FinanceMath.defaultBenchmarkCodeForCategory("Mid Cap Fund", "Direct Plan"))
        assertEquals(120716, FinanceMath.defaultBenchmarkCodeForCategory("Flexi Cap Fund", "Direct Plan"))
        assertEquals(100822, FinanceMath.defaultBenchmarkCodeForCategory("Flexi Cap Fund", "Regular Plan"))

        // Official SEBI 2026 taxonomy coverage
        assertEquals(com.pankajanand.historicalmf.domain.SebiGroup.DEBT, com.pankajanand.historicalmf.domain.SebiCategories.classify("Open Ended Schemes ( Income/Debt Oriented Schemes - Sectoral Fund )").group)
        assertEquals("Sectoral Debt Fund", com.pankajanand.historicalmf.domain.SebiCategories.classify("Open Ended Schemes ( Income/Debt Oriented Schemes - Sectoral Fund )").name)
        assertEquals("Low Duration Fund", com.pankajanand.historicalmf.domain.SebiCategories.classify("Open Ended Schemes ( Income/Debt Oriented Schemes - Ultra Short to Short Term Fund )").name)
        assertEquals("Dynamic Bond Fund", com.pankajanand.historicalmf.domain.SebiCategories.classify("Open Ended Schemes ( Income/Debt Oriented Schemes - Dynamic Term Fund )").name)
        assertEquals("Dynamic Asset Allocation / Balanced Advantage", com.pankajanand.historicalmf.domain.SebiCategories.classify("Open Ended Schemes ( Hybrid Schemes - Balanced Advantage Fund/ Dynamic Asset Allocation )").name)
        assertEquals("Dynamic Asset Allocation / Balanced Advantage", com.pankajanand.historicalmf.domain.SebiCategories.classify("Open Ended Schemes ( Hybrid Scheme - Dynamic Asset Allocation or Balanced Advantage )").name)
        assertEquals("Sectoral / Thematic", com.pankajanand.historicalmf.domain.SebiCategories.classify("Open Ended Schemes ( Equity Schemes - Thematic Fund )").name)
        assertEquals("Sectoral / Thematic", com.pankajanand.historicalmf.domain.SebiCategories.classify("Open Ended Schemes ( Equity Schemes - Sectoral Fund )").name)
        assertEquals("Index Funds", com.pankajanand.historicalmf.domain.SebiCategories.classify("Open Ended Schemes ( Other Scheme - Index Funds )").name)
        assertEquals("Index Funds", com.pankajanand.historicalmf.domain.SebiCategories.classify("Open Ended Schemes ( Index Funds - Equity Funds )").name)
        assertEquals(com.pankajanand.historicalmf.domain.SebiGroup.LIFE_CYCLE, com.pankajanand.historicalmf.domain.SebiCategories.classify("Open Ended Schemes ( Life Cycle Funds - Life Cycle Fund with Maturity of 15 Years )").group)
        assertEquals("Children's Fund", com.pankajanand.historicalmf.domain.SebiCategories.classify("Open Ended Schemes ( Children\u00E2\u20AC\u2122s Fund - Childrens' Fund )").name)
    }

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
    fun directRegularComparisonAlignsStaleLatestNavToCommonEndDate() {
        val start = LocalDate.of(2019, 1, 1)
        val direct = monthlyNavHistory(start, 72, 12.0) // ends 2025-01-01 (stale sibling)
        val regular = monthlyNavHistory(start, 84, 8.0) // ends 2026-01-01

        val comparison = FinanceMath.calculateDirectRegularComparison(
            directScheme = comparisonScheme(2, "Direct"),
            directHistory = direct,
            regularScheme = comparisonScheme(1, "Regular"),
            regularHistory = regular,
            isViewingDirect = true
        )

        val commonEnd = LocalDate.of(2025, 1, 1)
        val alignedDirect = direct.filter { !it.date.isAfter(commonEnd) }
        val alignedRegular = regular.filter { !it.date.isAfter(commonEnd) }
        val directReturns = FinanceMath.calculateReturnsSummary(alignedDirect)
        val regularReturns = FinanceMath.calculateReturnsSummary(alignedRegular)

        assertEquals(
            directReturns.oneYear!! - regularReturns.oneYear!!,
            comparison.oneYearGapPct!!,
            1e-9
        )
        assertEquals(
            directReturns.threeYearsCagr!! - regularReturns.threeYearsCagr!!,
            comparison.threeYearCagrGapPct!!,
            1e-9
        )
        assertEquals(
            directReturns.fiveYearsCagr!! - regularReturns.fiveYearsCagr!!,
            comparison.fiveYearCagrGapPct!!,
            1e-9
        )
        // The paired period metadata behind the gap values is reported too.
        assertNotNull(comparison.oneYearPeriod)
        assertNotNull(comparison.threeYearPeriod)
        val oneYearPeriod = comparison.oneYearPeriod!!
        assertEquals(LocalDate.of(2024, 1, 1), oneYearPeriod.requestedStartDate)
        assertEquals(commonEnd, oneYearPeriod.requestedEndDate)
        assertTrue(oneYearPeriod.isCompletePeriod)
        assertNotNull(comparison.fiveYearPeriod)

        val start5Y = commonEnd.minusYears(5)
        val directLumpsum = FinanceMath.simulateLumpsum(
            2, "Direct", alignedDirect, 100_000.0, start5Y, commonEnd
        )!!
        val regularLumpsum = FinanceMath.simulateLumpsum(
            1, "Regular", alignedRegular, 100_000.0, start5Y, commonEnd
        )!!
        val directSip = FinanceMath.simulateSip(
            2, "Direct", alignedDirect, 10_000.0, start5Y, commonEnd
        )!!
        val regularSip = FinanceMath.simulateSip(
            1, "Regular", alignedRegular, 10_000.0, start5Y, commonEnd
        )!!

        assertEquals(
            directLumpsum.currentValue - regularLumpsum.currentValue,
            comparison.fiveYearLumpsumExtraInr!!,
            1e-6
        )
        assertEquals(
            directSip.currentValue - regularSip.currentValue,
            comparison.fiveYearSipExtraInr!!,
            1e-6
        )
        assertEquals(directLumpsum.currentValue, comparison.fiveYearLumpsumDirectValue!!, 1e-6)
        assertEquals(regularLumpsum.currentValue, comparison.fiveYearLumpsumRegularValue!!, 1e-6)
        assertEquals(directSip.currentValue, comparison.fiveYearSipDirectValue!!, 1e-6)
        assertEquals(regularSip.currentValue, comparison.fiveYearSipRegularValue!!, 1e-6)
    }

    @Test
    fun directRegularComparisonHidesFiveYearImpactWhenOnePlanHasShortHistory() {
        val direct = monthlyNavHistory(LocalDate.of(2019, 1, 1), 84, 12.0)
        val regular = monthlyNavHistory(LocalDate.of(2022, 1, 1), 48, 8.0)

        val comparison = FinanceMath.calculateDirectRegularComparison(
            directScheme = comparisonScheme(2, "Direct"),
            directHistory = direct,
            regularScheme = comparisonScheme(1, "Regular"),
            regularHistory = regular,
            isViewingDirect = true
        )

        assertNull(comparison.fiveYearCagrGapPct)
        assertNull(comparison.fiveYearLumpsumExtraInr)
        assertNull(comparison.fiveYearSipExtraInr)
        assertNull(comparison.fiveYearLumpsumDirectValue)
        assertNull(comparison.fiveYearLumpsumRegularValue)
        assertNull(comparison.fiveYearSipDirectValue)
        assertNull(comparison.fiveYearSipRegularValue)
        assertNull(comparison.fiveYearPeriod)

        val commonStart = LocalDate.of(2022, 1, 1)
        val alignedDirect = direct.filter { !it.date.isBefore(commonStart) }
        val directReturns = FinanceMath.calculateReturnsSummary(alignedDirect)
        val regularReturns = FinanceMath.calculateReturnsSummary(regular)
        assertEquals(
            directReturns.oneYear!! - regularReturns.oneYear!!,
            comparison.oneYearGapPct!!,
            1e-9
        )
        assertEquals(
            directReturns.threeYearsCagr!! - regularReturns.threeYearsCagr!!,
            comparison.threeYearCagrGapPct!!,
            1e-9
        )
    }

    @Test
    fun directRegularComparisonRequiresFullFiveYearWindowNotJustTolerance() {
        val direct = monthlyNavHistory(LocalDate.of(2019, 1, 1), 84, 12.0) // ends 2026-01-01
        val regular = monthlyNavHistory(LocalDate.of(2021, 2, 1), 59, 8.0) // 4Y11M, within 45d of 5Y target

        val comparison = FinanceMath.calculateDirectRegularComparison(
            directScheme = comparisonScheme(2, "Direct"),
            directHistory = direct,
            regularScheme = comparisonScheme(1, "Regular"),
            regularHistory = regular,
            isViewingDirect = true
        )

        assertNull(comparison.fiveYearCagrGapPct)
        assertNull(comparison.fiveYearLumpsumExtraInr)
        assertNull(comparison.fiveYearSipExtraInr)
        assertNull(comparison.fiveYearLumpsumDirectValue)
        assertNull(comparison.fiveYearLumpsumRegularValue)
        assertNull(comparison.fiveYearSipDirectValue)
        assertNull(comparison.fiveYearSipRegularValue)
        // The aligned history starts 2021-02-01, so the 5Y period falls back to an
        // after-target baseline and stays incomplete: no 5Y metadata is reported.
        assertNull(comparison.fiveYearPeriod)
    }

    @Test
    fun directRegularComparisonHidesFiveYearWhenSparseGapStraddlesStart() {
        // Common end 2025-01-01 => start5Y is 2020-01-01. Both plans share the
        // same dates, but NAVs are missing 2020-01-01..2020-08-01, so a 5Y
        // backtest would really start 2020-09-01 (~4y4m) and must not be
        // labeled "5Y actual".
        val gapStart = LocalDate.of(2020, 1, 1)
        val gapEnd = LocalDate.of(2020, 9, 1)
        fun withGap(start: LocalDate, months: Int, annualReturnPercent: Double) =
            monthlyNavHistory(start, months, annualReturnPercent)
                .filter { it.date.isBefore(gapStart) || !it.date.isBefore(gapEnd) }
        val direct = withGap(LocalDate.of(2019, 1, 1), 72, 12.0)
        val regular = withGap(LocalDate.of(2019, 1, 1), 72, 8.0)

        val comparison = FinanceMath.calculateDirectRegularComparison(
            directScheme = comparisonScheme(2, "Direct"),
            directHistory = direct,
            regularScheme = comparisonScheme(1, "Regular"),
            regularHistory = regular,
            isViewingDirect = true
        )

        assertNull(comparison.fiveYearCagrGapPct)
        assertNull(comparison.fiveYearLumpsumExtraInr)
        assertNull(comparison.fiveYearSipExtraInr)
        assertNull(comparison.fiveYearLumpsumDirectValue)
        assertNull(comparison.fiveYearLumpsumRegularValue)
        assertNull(comparison.fiveYearSipDirectValue)
        assertNull(comparison.fiveYearSipRegularValue)
        assertNull(comparison.fiveYearPeriod)
        // The 3Y window is unaffected by the gap and stays aligned/comparable.
        assertNotNull(comparison.threeYearCagrGapPct)
    }

    @Test
    fun directRegularComparisonAllowsExactFiveYearBoundaryStart() {
        // First common NAV lands exactly on start5Y (2021-01-01 for a
        // 2026-01-01 common end): the full window exists, so 5Y metrics show.
        val direct = monthlyNavHistory(LocalDate.of(2021, 1, 1), 60, 12.0)
        val regular = monthlyNavHistory(LocalDate.of(2021, 1, 1), 60, 8.0)

        val comparison = FinanceMath.calculateDirectRegularComparison(
            directScheme = comparisonScheme(2, "Direct"),
            directHistory = direct,
            regularScheme = comparisonScheme(1, "Regular"),
            regularHistory = regular,
            isViewingDirect = true
        )

        assertNotNull(comparison.fiveYearCagrGapPct)
        assertNotNull(comparison.fiveYearLumpsumExtraInr)
        assertNotNull(comparison.fiveYearSipExtraInr)
        val completePeriod = comparison.fiveYearPeriod!!
        assertEquals(LocalDate.of(2021, 1, 1), completePeriod.startDate)
        assertEquals(LocalDate.of(2021, 1, 1), completePeriod.requestedStartDate)
        assertTrue(completePeriod.isCompletePeriod)
    }

    @Test
    fun directRegularComparisonTwoPointHistoryShowsPeriodAndLumpsumButNotSip() {
        // Identical two-point histories exactly at start5Y and commonEnd: the 5Y
        // period and lumpsum backtest resolve, but a SIP cannot schedule monthly
        // installments on two NAVs, so only the SIP fields stay null.
        val start5Y = LocalDate.of(2021, 1, 1)
        val commonEnd = LocalDate.of(2026, 1, 1)
        fun twoPoint(growth: Double) = listOf(
            NavPoint(start5Y, 100.0),
            NavPoint(commonEnd, 100.0 * growth)
        )
        val direct = twoPoint(2.0)
        val regular = twoPoint(1.8)

        val comparison = FinanceMath.calculateDirectRegularComparison(
            directScheme = comparisonScheme(2, "Direct"),
            directHistory = direct,
            regularScheme = comparisonScheme(1, "Regular"),
            regularHistory = regular,
            isViewingDirect = true
        )

        assertNotNull(comparison.fiveYearCagrGapPct)
        val period = comparison.fiveYearPeriod!!
        assertEquals(start5Y, period.startDate)
        assertEquals(commonEnd, period.endDate)
        assertEquals(start5Y, period.requestedStartDate)
        assertEquals(commonEnd, period.requestedEndDate)
        assertTrue(period.isCompletePeriod)
        assertNotNull(comparison.fiveYearLumpsumExtraInr)
        assertNotNull(comparison.fiveYearLumpsumDirectValue)
        assertNotNull(comparison.fiveYearLumpsumRegularValue)
        assertNull(comparison.fiveYearSipExtraInr)
        assertNull(comparison.fiveYearSipDirectValue)
        assertNull(comparison.fiveYearSipRegularValue)
    }

    @Test
    fun directRegularComparisonHidesIncompleteBacktestWhenPreStartBaselineIsStale() {
        // Common NAVs: 2019-01-01..2019-02-01, then both plans skip to 2020-02-01
        // (monthly to 2025-01-01). start5Y (2020-01-01) is covered only by a fresh
        // NAV 31 days after it while the pre-start NAV is ~11 months stale: the 5Y
        // period baselines fall back after-target and are incomplete, so every 5Y
        // field stays hidden even though a sparse gap no longer suppresses the
        // simulations outright.
        fun withStaleBefore(annualReturnPercent: Double) =
            monthlyNavHistory(LocalDate.of(2019, 1, 1), 72, annualReturnPercent)
                .filter {
                    it.date.isBefore(LocalDate.of(2019, 3, 1)) || !it.date.isBefore(LocalDate.of(2020, 2, 1))
                }
        val direct = withStaleBefore(12.0)
        val regular = withStaleBefore(8.0)

        val comparison = FinanceMath.calculateDirectRegularComparison(
            directScheme = comparisonScheme(2, "Direct"),
            directHistory = direct,
            regularScheme = comparisonScheme(1, "Regular"),
            regularHistory = regular,
            isViewingDirect = true
        )

        assertNull(comparison.fiveYearCagrGapPct)
        assertNull(comparison.fiveYearPeriod)
        assertNull(comparison.fiveYearLumpsumExtraInr)
        assertNull(comparison.fiveYearSipExtraInr)
        assertNull(comparison.fiveYearLumpsumDirectValue)
        assertNull(comparison.fiveYearLumpsumRegularValue)
        assertNull(comparison.fiveYearSipDirectValue)
        assertNull(comparison.fiveYearSipRegularValue)
        // Shorter windows are unaffected by the straddling gap.
        assertNotNull(comparison.oneYearGapPct)
        assertNotNull(comparison.threeYearCagrGapPct)
    }

    @Test
    fun directRegularComparisonAlignsSimulationStartsWithOffsetNavDates() {
        // Direct has a NAV exactly on start5Y (2020-01-01); Regular's nearest
        // NAV is offset to 2020-01-15. Both simulations therefore start at the
        // first common NAV on/after start5Y (2020-02-01). They still run, but
        // each reports an incomplete window versus the requested 2020-01-01
        // start, so the 5Y backtest values stay hidden while the (complete)
        // 5Y period return metadata is still reported.
        val start = LocalDate.of(2019, 1, 1)
        val direct = monthlyNavHistory(start, 72, 12.0)
        val offsetDate = LocalDate.of(2020, 1, 15)
        val regular = monthlyNavHistory(start, 72, 8.0).map { pt ->
            if (pt.date == LocalDate.of(2020, 1, 1)) NavPoint(offsetDate, pt.nav) else pt
        }

        val comparison = FinanceMath.calculateDirectRegularComparison(
            directScheme = comparisonScheme(2, "Direct"),
            directHistory = direct,
            regularScheme = comparisonScheme(1, "Regular"),
            regularHistory = regular,
            isViewingDirect = true
        )

        val commonDates = direct.map { it.date }.intersect(regular.map { it.date }.toSet())
        val alignedDirect = direct.filter { it.date in commonDates }
        val alignedRegular = regular.filter { it.date in commonDates }
        val commonEnd = LocalDate.of(2025, 1, 1)
        val start5Y = commonEnd.minusYears(5)
        val directLumpsum = FinanceMath.simulateLumpsum(
            2, "Direct", alignedDirect, 100_000.0, start5Y, commonEnd
        )!!
        val regularLumpsum = FinanceMath.simulateLumpsum(
            1, "Regular", alignedRegular, 100_000.0, start5Y, commonEnd
        )!!
        val directSip = FinanceMath.simulateSip(
            2, "Direct", alignedDirect, 10_000.0, start5Y, commonEnd
        )!!
        val regularSip = FinanceMath.simulateSip(
            1, "Regular", alignedRegular, 10_000.0, start5Y, commonEnd
        )!!

        assertEquals(LocalDate.of(2020, 2, 1), directLumpsum.effectiveStartDate)
        assertEquals(directLumpsum.effectiveStartDate, regularLumpsum.effectiveStartDate)
        assertEquals(LocalDate.of(2020, 2, 1), directSip.effectiveStartDate)
        assertEquals(directSip.effectiveStartDate, regularSip.effectiveStartDate)
        // Both simulations ran, but each covers less than the requested window.
        assertEquals(LocalDate.of(2020, 1, 1), directLumpsum.requestedStartDate)
        assertEquals(commonEnd, directLumpsum.requestedEndDate)
        assertFalse(directLumpsum.isCompletePeriod)
        assertFalse(regularLumpsum.isCompletePeriod)
        assertFalse(directSip.isCompletePeriod)
        assertFalse(regularSip.isCompletePeriod)

        // The 5Y period return uses the 2019-12-01 baseline (on/before the
        // requested start), so the paired CAGR gap and period metadata show...
        val fiveYearPeriod = comparison.fiveYearPeriod!!
        assertEquals(LocalDate.of(2019, 12, 1), fiveYearPeriod.startDate)
        assertEquals(LocalDate.of(2020, 1, 1), fiveYearPeriod.requestedStartDate)
        assertEquals(commonEnd, fiveYearPeriod.requestedEndDate)
        assertTrue(fiveYearPeriod.isCompletePeriod)
        val d5 = FinanceMath.calculatePeriodReturnDetails(alignedDirect, 60)!!
        val r5 = FinanceMath.calculatePeriodReturnDetails(alignedRegular, 60)!!
        assertEquals(d5.cagrPercent!! - r5.cagrPercent!!, comparison.fiveYearCagrGapPct!!, 1e-9)

        // ...but the incomplete simulations keep every 5Y backtest value null.
        assertNull(comparison.fiveYearLumpsumExtraInr)
        assertNull(comparison.fiveYearSipExtraInr)
        assertNull(comparison.fiveYearLumpsumDirectValue)
        assertNull(comparison.fiveYearLumpsumRegularValue)
        assertNull(comparison.fiveYearSipDirectValue)
        assertNull(comparison.fiveYearSipRegularValue)
    }

    @Test
    fun directRegularComparisonReturnsNullGapsWhenPlansShareNoNavDates() {
        // Disjoint NAV dates: nothing can be aligned, so every gap/simulation
        // field is null while the schemes themselves are still returned.
        val direct = monthlyNavHistory(LocalDate.of(2019, 1, 1), 72, 12.0)
        val regular = monthlyNavHistory(LocalDate.of(2019, 1, 15), 72, 8.0)

        val comparison = FinanceMath.calculateDirectRegularComparison(
            directScheme = comparisonScheme(2, "Direct"),
            directHistory = direct,
            regularScheme = comparisonScheme(1, "Regular"),
            regularHistory = regular,
            isViewingDirect = false
        )

        assertEquals(2, comparison.directScheme.schemeCode)
        assertEquals(1, comparison.regularScheme.schemeCode)
        assertNull(comparison.oneYearGapPct)
        assertNull(comparison.threeYearCagrGapPct)
        assertNull(comparison.fiveYearCagrGapPct)
        assertNull(comparison.fiveYearLumpsumExtraInr)
        assertNull(comparison.fiveYearSipExtraInr)
        assertNull(comparison.fiveYearLumpsumDirectValue)
        assertNull(comparison.fiveYearLumpsumRegularValue)
        assertNull(comparison.fiveYearSipDirectValue)
        assertNull(comparison.fiveYearSipRegularValue)
        assertNull(comparison.oneYearPeriod)
        assertNull(comparison.threeYearPeriod)
        assertNull(comparison.fiveYearPeriod)
    }

    @Test
    fun freefincalCaptureSkipsTwoMonthGapAsOneMonthlyReturn() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0), // +10% in 1 month
            NavPoint(LocalDate.of(2024, 4, 30), 132.0), // +20% over 2 months (March missing)
            NavPoint(LocalDate.of(2024, 5, 31), 145.2)  // +10% in 1 month
        )

        val cap = FinanceMath.calculateFreefincalCapture(
            1, "Gap Fund", history,
            2, "Gap Bench", history,
            "MAX", null
        )

        assertNotNull(cap)
        assertEquals(2, cap!!.totalMonths)
        assertEquals(2, cap.upMonths)
        assertEquals(0, cap.downMonths)
        // Only the two genuine one-month +10% returns compound: 1.1^12 - 1 = 213.8428%.
        assertEquals(213.8428376721, cap.fundUpsideCagrPct!!, 1e-4)
        // MAX request: the skipped March leaves 2 of the 4 calendar month
        // transitions unpaired, so the window is incomplete.
        assertNull(cap.requestedMonths)
        assertEquals(121L, cap.days)
        assertFalse(cap.isCompletePeriod)
    }

    @Test
    fun freefincalCaptureReturnsNullWhenRequestedPeriodExceedsHistory() {
        val start = LocalDate.of(2024, 1, 31)
        val history = (0 until 6).map { m ->
            NavPoint(start.plusMonths(m.toLong()), 100.0 + m * 2.0)
        }

        val cap = FinanceMath.calculateFreefincalCapture(
            1, "Short Fund", history,
            2, "Short Bench", history,
            "1Y", 12
        )

        assertNull(cap)
    }

    @Test
    fun freefincalCaptureDoesNotFallBackToFullHistoryForShortRecentOverlap() {
        val history = listOf(
            NavPoint(LocalDate.of(2023, 1, 31), 100.0),
            NavPoint(LocalDate.of(2023, 2, 28), 102.0),
            NavPoint(LocalDate.of(2025, 1, 31), 104.0),
            NavPoint(LocalDate.of(2025, 2, 28), 106.0)
        )

        val cap = FinanceMath.calculateFreefincalCapture(
            1, "Sparse Fund", history,
            2, "Sparse Bench", history,
            "1Y", 12
        )

        assertNull(cap)
    }

    @Test
    fun freefincalUlcerScoreDoesNotFallBackToFullHistoryForShortRecentOverlap() {
        val dates = listOf(
            LocalDate.of(2023, 1, 31),
            LocalDate.of(2023, 2, 28),
            LocalDate.of(2023, 3, 31),
            LocalDate.of(2023, 4, 30),
            LocalDate.of(2025, 1, 31),
            LocalDate.of(2025, 2, 28)
        )
        val fund = dates.mapIndexed { i, date -> NavPoint(date, 100.0 + i) }
        val bench = dates.mapIndexed { i, date ->
            NavPoint(date, if (i % 2 == 0) 100.0 + i else 90.0 + i)
        }

        val score = FinanceMath.calculateFreefincalUlcerScore(
            fund,
            bench,
            periodMonths = 12
        )

        assertNull(score)
    }

    @Test
    fun freefincalCaptureUlcerIndexIncludesBaselineMonth() {
        val dates = listOf(
            LocalDate.of(2024, 1, 31),
            LocalDate.of(2024, 2, 29),
            LocalDate.of(2024, 3, 31),
            LocalDate.of(2024, 4, 30),
            LocalDate.of(2024, 5, 31),
            LocalDate.of(2024, 6, 30)
        )
        val fundNavs = listOf(100.0, 120.0, 90.0, 108.0, 125.0, 130.0)
        val benchNavs = listOf(100.0, 110.0, 99.0, 104.0, 108.0, 110.0)
        val fund = dates.zip(fundNavs) { date, nav -> NavPoint(date, nav) }
        val bench = dates.zip(benchNavs) { date, nav -> NavPoint(date, nav) }

        val cap = FinanceMath.calculateFreefincalCapture(
            1, "Baseline Fund", fund,
            2, "Baseline Bench", bench,
            "MAX", null
        )

        assertNotNull(cap)
        assertEquals(dates.first(), cap!!.startDate)
        // Drawdowns from baseline: 0, 0, -25%, -10%, 0, 0 -> sqrt(725 / 6) = 10.9932.
        assertEquals(kotlin.math.sqrt(725.0 / 6.0), cap.fundUlcerIndex!!, 1e-4)
    }

    @Test
    fun freefincalCaptureRatioIsNullWhenDownsideCaptureIsNegative() {
        val start = LocalDate.of(2024, 1, 31)
        val benchRets = listOf(0.10, -0.10, 0.10, -0.10)
        val fundRets = listOf(0.12, 0.05, 0.12, 0.05)

        fun series(rets: List<Double>): List<NavPoint> {
            val out = mutableListOf(NavPoint(start, 100.0))
            var nav = 100.0
            rets.forEachIndexed { i, r ->
                nav *= (1.0 + r)
                out.add(NavPoint(start.plusMonths((i + 1).toLong()), nav))
            }
            return out
        }

        val cap = FinanceMath.calculateFreefincalCapture(
            1, "Hedge Fund", series(fundRets),
            2, "Falling Bench", series(benchRets),
            "MAX", null
        )

        assertNotNull(cap)
        assertTrue(cap!!.downsideCaptureRatioPct!! < 0.0)
        assertTrue(cap.fundDownsideCagrPct!! > 0.0)
        assertNull(cap.captureRatio)
    }

    @Test
    fun freefincalCaptureUsesExactRequestedPeriodWhenCovered() {
        // 14 month-end points (Jan 2024..Feb 2025); a 1Y request must use the
        // last 13 points = 12 returns, starting at the Feb 2024 cutoff month,
        // not the full 14-point history. Identical alternating series -> 6 up /
        // 6 down returns, UCR/DCR 100%, CR 1.
        val start = LocalDate.of(2024, 1, 31)
        val history = (0 until 14).map { m ->
            NavPoint(start.plusMonths(m.toLong()), if (m % 2 == 1) 102.0 else 100.0)
        }

        val cap = FinanceMath.calculateFreefincalCapture(
            1, "Covered Fund", history,
            2, "Covered Bench", history,
            "1Y", 12
        )

        assertNotNull(cap)
        assertEquals(12, cap!!.totalMonths)
        assertEquals(6, cap.upMonths)
        assertEquals(6, cap.downMonths)
        assertEquals(LocalDate.of(2024, 2, 29), cap.startDate)
        assertEquals(LocalDate.of(2025, 2, 28), cap.endDate)
        assertEquals(100.0, cap.upsideCaptureRatioPct!!, 1e-4)
        assertEquals(1.0, cap.captureRatio!!, 1e-4)
    }

    @Test
    fun freefincalCaptureReturnsNullWhenHistoryIsOneMonthShortOfPeriod() {
        // 12 month-end points = 11 returns; 1Y needs 12 returns (13 points).
        val start = LocalDate.of(2024, 1, 31)
        val history = (0 until 12).map { m ->
            NavPoint(start.plusMonths(m.toLong()), 100.0 + m * 2.0)
        }

        val cap = FinanceMath.calculateFreefincalCapture(
            1, "Near Miss Fund", history,
            2, "Near Miss Bench", history,
            "1Y", 12
        )

        assertNull(cap)
    }

    @Test
    fun freefincalUlcerScoreUsesExactRequestedPeriodWhenCovered() {
        val start = LocalDate.of(2023, 1, 1)
        val smoothFund = (0..18).map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m * 1.5) }
        val wildBench = (0..18).map { m -> NavPoint(start.plusMonths(m.toLong()), if (m % 2 == 0) 100.0 else 80.0) }

        val us = FinanceMath.calculateFreefincalUlcerScore(
            smoothFund,
            wildBench,
            periodMonths = 12
        )

        assertNotNull(us)
        assertEquals(100.0, us!!.ulcerScorePct, 1e-4)
        assertTrue(us.fundAvgUlcer90d < us.benchAvgUlcer90d)
    }

    @Test
    fun freefincalUlcerScoreReturnsNullWhenEveryPeriodIsAZeroDrawdownTie() {
        val start = LocalDate.of(2024, 1, 31)
        val smoothFund = (0..18).map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m * 2.0) }
        val smoothBench = (0..18).map { m -> NavPoint(start.plusMonths(m.toLong()), 200.0 + m * 3.0) }

        val score = FinanceMath.calculateFreefincalUlcerScore(smoothFund, smoothBench)

        assertNull(score)
    }

    @Test
    fun freefincalUlcerScoreAveragesAndCountUseOnlyComparableStressPeriods() {
        val start = LocalDate.of(2024, 1, 31)
        val fund = (0..5).map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m * 2.0) }
        val benchNavs = listOf(100.0, 100.0, 100.0, 100.0, 90.0, 80.0)
        val bench = benchNavs.mapIndexed { m, nav -> NavPoint(start.plusMonths(m.toLong()), nav) }

        val score = FinanceMath.calculateFreefincalUlcerScore(fund, bench)

        assertNotNull(score)
        // Months with zero drawdown in both series are excluded from count and averages.
        assertEquals(2, score!!.totalPeriods)
        assertEquals(5, score.alignedPeriods)
        assertEquals(100.0, score.ulcerScorePct, 1e-4)
        assertEquals(0.0, score.fundAvgUlcer90d, 1e-6)
        val expectedBenchAvg = (kotlin.math.sqrt(100.0 / 3.0) + kotlin.math.sqrt(500.0 / 3.0)) / 2.0
        assertEquals(expectedBenchAvg, score.benchAvgUlcer90d, 1e-4)
    }

    @Test
    fun freefincalUlcerScoreOnlyPairsCommonMonthEndDates() {
        val fundDates = listOf(
            LocalDate.of(2024, 1, 31),
            LocalDate.of(2024, 2, 29),
            LocalDate.of(2024, 3, 31),
            LocalDate.of(2024, 4, 30),
            LocalDate.of(2024, 5, 31),
            LocalDate.of(2024, 6, 30)
        )
        // Benchmark's April month-end is one day earlier (interior month), so April must not pair.
        val benchDates = listOf(
            LocalDate.of(2024, 1, 31),
            LocalDate.of(2024, 2, 29),
            LocalDate.of(2024, 3, 31),
            LocalDate.of(2024, 4, 29),
            LocalDate.of(2024, 5, 31),
            LocalDate.of(2024, 6, 30)
        )
        val fundNavs = listOf(100.0, 102.0, 104.0, 106.0, 108.0, 110.0)
        val benchNavs = listOf(100.0, 90.0, 100.0, 105.0, 110.0, 120.0)
        val fund = fundDates.zip(fundNavs) { date, nav -> NavPoint(date, nav) }
        val bench = benchDates.zip(benchNavs) { date, nav -> NavPoint(date, nav) }

        val score = FinanceMath.calculateFreefincalUlcerScore(fund, bench)

        assertNotNull(score)
        // Aligned dates: Feb 29 and Mar 31 have benchmark stress; Apr is unpaired;
        // May/Jun are zero ties.
        assertEquals(2, score!!.totalPeriods)
        assertEquals(4, score.alignedPeriods)
        assertEquals(100.0, score.ulcerScorePct, 1e-4)
        val expectedBenchAvg = (kotlin.math.sqrt(50.0) + kotlin.math.sqrt(100.0 / 3.0)) / 2.0
        assertEquals(expectedBenchAvg, score.benchAvgUlcer90d, 1e-4)
    }

    @Test
    fun freefincalUlcerScoreToleratesMonthEndOffsetInCutoffMonth() {
        val fundDates = listOf(
            LocalDate.of(2024, 1, 31),
            LocalDate.of(2024, 2, 29),
            LocalDate.of(2024, 3, 31),
            LocalDate.of(2024, 4, 30),
            LocalDate.of(2024, 5, 31),
            LocalDate.of(2024, 6, 30)
        )
        // Benchmark's March (cutoff month for the 3-month request) ends a day earlier.
        val benchDates = listOf(
            LocalDate.of(2024, 1, 31),
            LocalDate.of(2024, 2, 29),
            LocalDate.of(2024, 3, 30),
            LocalDate.of(2024, 4, 30),
            LocalDate.of(2024, 5, 31),
            LocalDate.of(2024, 6, 30)
        )
        val fundNavs = listOf(100.0, 102.0, 104.0, 106.0, 108.0, 110.0)
        val benchNavs = listOf(100.0, 100.0, 100.0, 90.0, 85.0, 80.0)
        val fund = fundDates.zip(fundNavs) { date, nav -> NavPoint(date, nav) }
        val bench = benchDates.zip(benchNavs) { date, nav -> NavPoint(date, nav) }

        val score = FinanceMath.calculateFreefincalUlcerScore(
            fund,
            bench,
            periodMonths = 3
        )

        assertNotNull(score)
        assertEquals(3, score!!.totalPeriods)
        assertEquals(100.0, score.ulcerScorePct, 1e-4)
        assertEquals(0.0, score.fundAvgUlcer90d, 1e-6)
        val expectedBenchAvg = (5.0 + kotlin.math.sqrt(325.0 / 3.0) + kotlin.math.sqrt(12500.0 / 243.0)) / 3.0
        assertEquals(expectedBenchAvg, score.benchAvgUlcer90d, 1e-4)
    }

    @Test
    fun freefincalUlcerScoreDedupsDuplicateDatesLikeMonthEndNav() {
        val dates = listOf(
            LocalDate.of(2024, 1, 31),
            LocalDate.of(2024, 2, 29),
            LocalDate.of(2024, 3, 31),
            LocalDate.of(2024, 4, 30),
            LocalDate.of(2024, 5, 31),
            LocalDate.of(2024, 5, 31)
        )
        // Duplicate month-end date: the last entry (crash to 50) must win consistently,
        // matching lastNavByYearMonth's last-wins policy.
        val fundNavs = listOf(100.0, 102.0, 104.0, 106.0, 200.0, 50.0)
        val benchNavs = listOf(100.0, 101.0, 102.0, 103.0, 104.0, 105.0)
        val fund = dates.zip(fundNavs) { date, nav -> NavPoint(date, nav) }
        val bench = dates.zip(benchNavs) { date, nav -> NavPoint(date, nav) }

        val score = FinanceMath.calculateFreefincalUlcerScore(fund, bench)

        assertNotNull(score)
        assertEquals(1, score!!.totalPeriods)
        assertEquals(0.0, score.ulcerScorePct, 1e-4)
        assertTrue(score.fundAvgUlcer90d > 0.0)
        assertEquals(0.0, score.benchAvgUlcer90d, 1e-6)
    }

    @Test
    fun freefincalUlcerScoreUsesMonthEndsForDailySeries() {
        val dates = generateSequence(LocalDate.of(2024, 1, 1)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(LocalDate.of(2024, 3, 31)) }
            .toList()
        val fund = dates.mapIndexed { i, d -> NavPoint(d, 100.0 + i * 0.1) }
        val dropDate = LocalDate.of(2024, 1, 16)
        val bench = dates.map { d -> NavPoint(d, if (d.isBefore(dropDate)) 100.0 else 80.0) }

        val score = FinanceMath.calculateFreefincalUlcerScore(fund, bench)

        assertNotNull(score)
        // Jan 31, Feb 29, Mar 31 are the three aligned month-end dates.
        assertEquals(3, score!!.totalPeriods)
        assertEquals(100.0, score.ulcerScorePct, 1e-4)
        assertEquals(0.0, score.fundAvgUlcer90d, 1e-6)
        val expectedBenchAvg = (
            kotlin.math.sqrt(6400.0 / 31.0) +
                kotlin.math.sqrt(300.0) +
                kotlin.math.sqrt(30400.0 / 91.0)
            ) / 3.0
        assertEquals(expectedBenchAvg, score.benchAvgUlcer90d, 1e-4)
    }

    @Test
    fun freefincalUlcerScoreReturnsNullWhenLastMonthEndDatesDiffer() {
        val fundDates = listOf(
            LocalDate.of(2024, 1, 31),
            LocalDate.of(2024, 2, 29),
            LocalDate.of(2024, 3, 31),
            LocalDate.of(2024, 4, 30),
            LocalDate.of(2024, 5, 31),
            LocalDate.of(2024, 6, 30)
        )
        // Benchmark's last month-end (June) is a day earlier: pairing would end a month stale.
        val benchDates = fundDates.dropLast(1) + LocalDate.of(2024, 6, 29)
        val fund = fundDates.mapIndexed { i, d -> NavPoint(d, 100.0 + i * 2.0) }
        val bench = benchDates.mapIndexed { i, d -> NavPoint(d, listOf(100.0, 100.0, 100.0, 90.0, 85.0, 80.0)[i]) }

        val score = FinanceMath.calculateFreefincalUlcerScore(fund, bench)

        assertNull(score)
    }

    @Test
    fun freefincalUlcerScoreReturnsNullWhenFirstReturnMonthEndDatesDiffer() {
        val fundDates = listOf(
            LocalDate.of(2024, 1, 31),
            LocalDate.of(2024, 2, 29),
            LocalDate.of(2024, 3, 31),
            LocalDate.of(2024, 4, 30),
            LocalDate.of(2024, 5, 31),
            LocalDate.of(2024, 6, 30)
        )
        // 3M request: window is Mar..Jun, first return month is Apr; benchmark Apr ends a day early.
        val benchDates = listOf(
            LocalDate.of(2024, 1, 31),
            LocalDate.of(2024, 2, 29),
            LocalDate.of(2024, 3, 31),
            LocalDate.of(2024, 4, 29),
            LocalDate.of(2024, 5, 31),
            LocalDate.of(2024, 6, 30)
        )
        val fund = fundDates.mapIndexed { i, d -> NavPoint(d, 100.0 + i * 2.0) }
        val bench = benchDates.mapIndexed { i, d -> NavPoint(d, listOf(100.0, 100.0, 100.0, 90.0, 85.0, 80.0)[i]) }

        val score = FinanceMath.calculateFreefincalUlcerScore(
            fund,
            bench,
            periodMonths = 3
        )

        assertNull(score)
    }

    @Test
    fun freefincalUlcerScoreReturnsNullWhenInteriorOffsetsDropBelowThreeSamples() {
        val fundDates = listOf(
            LocalDate.of(2024, 1, 31),
            LocalDate.of(2024, 2, 29),
            LocalDate.of(2024, 3, 31),
            LocalDate.of(2024, 4, 30),
            LocalDate.of(2024, 5, 31),
            LocalDate.of(2024, 6, 30)
        )
        val benchDates = listOf(
            LocalDate.of(2024, 1, 31),
            LocalDate.of(2024, 2, 28),
            LocalDate.of(2024, 3, 30),
            LocalDate.of(2024, 4, 29),
            LocalDate.of(2024, 5, 31),
            LocalDate.of(2024, 6, 30)
        )
        val fund = fundDates.mapIndexed { i, d -> NavPoint(d, 100.0 + i * 2.0) }
        val bench = benchDates.mapIndexed { i, d -> NavPoint(d, listOf(100.0, 100.0, 100.0, 90.0, 85.0, 80.0)[i]) }

        val score = FinanceMath.calculateFreefincalUlcerScore(fund, bench)

        assertNull(score)
    }

    @Test
    fun freefincalUlcerScoreHonoursLookbackDaysAndUnsortedInput() {
        val start = LocalDate.of(2024, 1, 31)
        val fundNavs = (0..5).map { 100.0 + it * 2.0 }
        val benchNavs = listOf(100.0, 80.0, 100.0, 80.0, 100.0, 80.0)
        val fund = (0..5).map { m -> NavPoint(start.plusMonths(m.toLong()), fundNavs[m]) }
        val bench = (0..5).map { m -> NavPoint(start.plusMonths(m.toLong()), benchNavs[m]) }

        val score90 = FinanceMath.calculateFreefincalUlcerScore(fund.reversed(), bench.reversed())
        val score45 = FinanceMath.calculateFreefincalUlcerScore(fund, bench, lookbackDays = 45L)

        assertNotNull(score90)
        assertEquals(5, score90!!.totalPeriods)
        assertEquals(100.0, score90.ulcerScorePct, 1e-4)
        assertNotNull(score45)
        assertEquals(3, score45!!.totalPeriods)
        assertEquals(100.0, score45.ulcerScorePct, 1e-4)
    }

    @Test
    fun drawdownSeriesKeepsLastNavForDuplicateDates() {
        val points = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 150.0),
            NavPoint(LocalDate.of(2024, 2, 29), 90.0),
            NavPoint(LocalDate.of(2024, 3, 31), 90.0)
        )

        val dd = FinanceMath.calculateDrawdownSeries(points)

        assertEquals(3, dd.size)
        // Last duplicate wins: peak stays 100, so Feb is -10% (not -40% from a first-wins 150).
        assertEquals(-10.0, dd[1].drawdownPercent, 1e-6)
        assertEquals(-10.0, dd[2].drawdownPercent, 1e-6)
    }

    @Test
    fun categoryAverageOverlayAlignsToMonthEndsWithoutLookAheadBase() {
        // Target starts 2024-01-31; the peer's January NAV is a day earlier (last trading day).
        // A ±45-day base search skips that point and looks ahead to the February NAV.
        val target = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 3, 31), 121.0),
            NavPoint(LocalDate.of(2024, 4, 30), 133.1)
        )
        val peer = listOf(
            NavPoint(LocalDate.of(2024, 1, 30), 200.0),
            NavPoint(LocalDate.of(2024, 2, 28), 220.0),
            NavPoint(LocalDate.of(2024, 3, 28), 242.0),
            NavPoint(LocalDate.of(2024, 4, 29), 266.2)
        )

        val overlay = FinanceMath.calculateCategoryAverageOverlay(target, listOf(peer))

        assertEquals(4, overlay.size)
        assertEquals(target.map { it.date }, overlay.map { it.date })
        target.forEachIndexed { idx, point ->
            assertEquals(point.nav, overlay[idx].nav, 1e-6)
        }
    }

    @Test
    fun categoryAverageOverlayDropsPeersThatMissAnyWindowMonth() {
        val target = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 3, 31), 121.0),
            NavPoint(LocalDate.of(2024, 4, 30), 133.1),
            NavPoint(LocalDate.of(2024, 5, 31), 146.41)
        )
        val fullPeer = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 200.0),
            NavPoint(LocalDate.of(2024, 2, 29), 240.0),
            NavPoint(LocalDate.of(2024, 3, 31), 300.0),
            NavPoint(LocalDate.of(2024, 4, 30), 360.0),
            NavPoint(LocalDate.of(2024, 5, 31), 420.0)
        )
        val lateStartPeer = listOf(
            NavPoint(LocalDate.of(2024, 2, 29), 500.0),
            NavPoint(LocalDate.of(2024, 3, 31), 550.0),
            NavPoint(LocalDate.of(2024, 4, 30), 600.0),
            NavPoint(LocalDate.of(2024, 5, 31), 650.0)
        )
        val staleEndPeer = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 10.0),
            NavPoint(LocalDate.of(2024, 2, 29), 20.0),
            NavPoint(LocalDate.of(2024, 3, 31), 30.0),
            NavPoint(LocalDate.of(2024, 4, 30), 40.0)
        )
        val missingMiddleMonthPeer = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 80.0),
            NavPoint(LocalDate.of(2024, 2, 29), 90.0),
            NavPoint(LocalDate.of(2024, 4, 30), 110.0),
            NavPoint(LocalDate.of(2024, 5, 31), 120.0)
        )

        val overlay = FinanceMath.calculateCategoryAverageOverlay(
            target,
            listOf(fullPeer, lateStartPeer, staleEndPeer, missingMiddleMonthPeer)
        )

        val expectedNavs = listOf(100.0, 120.0, 150.0, 180.0, 210.0)
        assertEquals(target.size, overlay.size)
        target.zip(expectedNavs).forEachIndexed { idx, (point, expected) ->
            assertEquals(point.date, overlay[idx].date)
            assertEquals(expected, overlay[idx].nav, 1e-6)
        }
    }

    @Test
    fun categoryAverageOverlayReturnsEmptyWhenNoPeerCoversWholeWindow() {
        val target = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 3, 31), 121.0)
        )
        val latePeer = listOf(
            NavPoint(LocalDate.of(2024, 2, 29), 200.0),
            NavPoint(LocalDate.of(2024, 3, 31), 220.0)
        )

        val overlay = FinanceMath.calculateCategoryAverageOverlay(target, listOf(latePeer))
        assertTrue(overlay.isEmpty())
    }

    @Test
    fun categoryAverageOverlayUsesLastNavPerMonthAndWindowBaseOnDailyData() {
        val target = listOf(
            NavPoint(LocalDate.of(2024, 1, 5), 95.0),
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 10), 105.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 3, 15), 115.0),
            NavPoint(LocalDate.of(2024, 3, 29), 121.0),
            NavPoint(LocalDate.of(2024, 4, 15), 128.0),
            NavPoint(LocalDate.of(2024, 4, 30), 133.1)
        )
        val peer = listOf(
            NavPoint(LocalDate.of(2023, 12, 15), 150.0),
            NavPoint(LocalDate.of(2024, 1, 3), 190.0),
            NavPoint(LocalDate.of(2024, 1, 30), 200.0),
            NavPoint(LocalDate.of(2024, 2, 5), 215.0),
            NavPoint(LocalDate.of(2024, 2, 28), 220.0),
            NavPoint(LocalDate.of(2024, 3, 10), 235.0),
            NavPoint(LocalDate.of(2024, 3, 30), 242.0),
            NavPoint(LocalDate.of(2024, 4, 10), 255.0),
            NavPoint(LocalDate.of(2024, 4, 29), 266.2),
            NavPoint(LocalDate.of(2024, 5, 15), 280.0)
        )

        val overlay = FinanceMath.calculateCategoryAverageOverlay(target, listOf(peer))

        assertEquals(
            listOf(
                LocalDate.of(2024, 1, 31),
                LocalDate.of(2024, 2, 29),
                LocalDate.of(2024, 3, 29),
                LocalDate.of(2024, 4, 30)
            ),
            overlay.map { it.date }
        )
        val expectedNavs = listOf(100.0, 110.0, 121.0, 133.1)
        expectedNavs.forEachIndexed { idx, expected ->
            assertEquals(expected, overlay[idx].nav, 1e-6)
        }
    }

    @Test
    fun categoryAverageOverlayRequiresAtLeastThreeWindowMonths() {
        val twoMonthTarget = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0)
        )
        val peer = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 200.0),
            NavPoint(LocalDate.of(2024, 2, 29), 220.0)
        )
        assertTrue(FinanceMath.calculateCategoryAverageOverlay(twoMonthTarget, listOf(peer)).isEmpty())

        val oneMonthTarget = listOf(
            NavPoint(LocalDate.of(2024, 1, 5), 100.0),
            NavPoint(LocalDate.of(2024, 1, 31), 105.0)
        )
        assertTrue(FinanceMath.calculateCategoryAverageOverlay(oneMonthTarget, listOf(peer)).isEmpty())
    }

    @Test
    fun interpolateNavAtDateLinearlyBetweenBracketingPoints() {
        val series = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 3, 31), 121.0)
        )

        assertEquals(100.0, FinanceMath.interpolateNavAtDate(series, LocalDate.of(2024, 1, 31))!!, 1e-6)
        assertEquals(110.0, FinanceMath.interpolateNavAtDate(series, LocalDate.of(2024, 2, 29))!!, 1e-6)
        // 14 of the 29 days from 31 Jan to 29 Feb.
        assertEquals(104.827586, FinanceMath.interpolateNavAtDate(series, LocalDate.of(2024, 2, 14))!!, 1e-6)
        assertNull(FinanceMath.interpolateNavAtDate(series, LocalDate.of(2024, 1, 30)))
        assertNull(FinanceMath.interpolateNavAtDate(series, LocalDate.of(2024, 4, 1)))
    }

    @Test
    fun categoryAverageOverlayOnFilteredDailyRangeUsesMonthEndsAndSuppressesOneMonth() {
        val target = (0..13).flatMap { m ->
            val month = LocalDate.of(2024, 1, 1).plusMonths(m.toLong())
            listOf(
                NavPoint(month.withDayOfMonth(5), 100.0 + m),
                NavPoint(month.withDayOfMonth(28), 100.0 + m + 0.5)
            )
        }
        val peer = (0..13).flatMap { m ->
            val month = LocalDate.of(2024, 1, 1).plusMonths(m.toLong())
            listOf(
                NavPoint(month.withDayOfMonth(5), 200.0 + m * 2.0),
                NavPoint(month.withDayOfMonth(28), 200.0 + m * 2.0 + 2.0)
            )
        }

        val oneYear = FinanceMath.filterByRange(target, TimeRange.ONE_YEAR)
        val oneYearOverlay = FinanceMath.calculateCategoryAverageOverlay(oneYear, listOf(peer))
        assertEquals(13, oneYearOverlay.size)
        val expectedOneYearDates = (1..13).map { m ->
            LocalDate.of(2024, 1, 1).plusMonths(m.toLong()).withDayOfMonth(28)
        }
        assertEquals(expectedOneYearDates, oneYearOverlay.map { it.date })
        assertEquals(101.5, oneYearOverlay.first().nav, 1e-6)
        assertEquals(oneYear.last().date, oneYearOverlay.last().date)

        val threeMonths = FinanceMath.filterByRange(target, TimeRange.THREE_MONTHS)
        val threeMonthOverlay = FinanceMath.calculateCategoryAverageOverlay(threeMonths, listOf(peer))
        assertEquals(4, threeMonthOverlay.size)
        assertEquals(LocalDate.of(2024, 11, 28), threeMonthOverlay.first().date)
        assertEquals(LocalDate.of(2025, 2, 28), threeMonthOverlay.last().date)

        val oneMonth = FinanceMath.filterByRange(target, TimeRange.ONE_MONTH)
        assertTrue(FinanceMath.calculateCategoryAverageOverlay(oneMonth, listOf(peer)).isEmpty())
    }

    @Test
    fun categoryAverageOverlayUsesPeerLastNavWhenMonthEndsEarlyInMonth() {
        val target = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 3, 31), 121.0)
        )
        val suspendedPeer = listOf(
            NavPoint(LocalDate.of(2024, 1, 5), 200.0),
            NavPoint(LocalDate.of(2024, 2, 6), 220.0),
            NavPoint(LocalDate.of(2024, 3, 7), 242.0)
        )

        val overlay = FinanceMath.calculateCategoryAverageOverlay(target, listOf(suspendedPeer))

        assertEquals(3, overlay.size)
        assertEquals(100.0, overlay[0].nav, 1e-6)
        assertEquals(110.0, overlay[1].nav, 1e-6)
        assertEquals(121.0, overlay[2].nav, 1e-6)
    }

    @Test
    fun categoryAverageOverlayDetailsReportsUsablePeerCount() {
        val target = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 3, 31), 121.0)
        )
        val peerA = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 200.0),
            NavPoint(LocalDate.of(2024, 2, 29), 220.0),
            NavPoint(LocalDate.of(2024, 3, 31), 242.0)
        )
        val peerB = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 50.0),
            NavPoint(LocalDate.of(2024, 2, 29), 55.0),
            NavPoint(LocalDate.of(2024, 3, 31), 60.5)
        )
        val incompletePeer = listOf(
            NavPoint(LocalDate.of(2024, 2, 29), 80.0),
            NavPoint(LocalDate.of(2024, 3, 31), 88.0)
        )

        val details = FinanceMath.calculateCategoryAverageOverlayDetails(
            target,
            listOf(peerA, peerB, incompletePeer)
        )

        assertNotNull(details)
        assertEquals(2, details!!.peerCount)
        assertEquals(
            FinanceMath.calculateCategoryAverageOverlay(target, listOf(peerA, peerB, incompletePeer)),
            details.points
        )
        assertNull(
            FinanceMath.calculateCategoryAverageOverlayDetails(
                target,
                listOf(incompletePeer)
            )
        )
    }

    @Test
    fun trimChartPointsToOverlayStartKeepsMatchingWindow() {
        val points = listOf(
            NavPoint(LocalDate.of(2024, 1, 5), 95.0),
            NavPoint(LocalDate.of(2024, 1, 20), 98.0),
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 3, 31), 121.0)
        )
        val overlay = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 3, 31), 121.0)
        )

        val trimmed = FinanceMath.trimChartPointsToOverlayStart(points, overlay)
        assertEquals(
            listOf(LocalDate.of(2024, 1, 31), LocalDate.of(2024, 2, 29), LocalDate.of(2024, 3, 31)),
            trimmed.map { it.date }
        )
        assertEquals(points, FinanceMath.trimChartPointsToOverlayStart(points, null))
        assertEquals(points, FinanceMath.trimChartPointsToOverlayStart(points, emptyList()))

        val tooLateOverlay = listOf(
            NavPoint(LocalDate.of(2024, 3, 31), 121.0),
            NavPoint(LocalDate.of(2024, 4, 30), 130.0)
        )
        assertEquals(points, FinanceMath.trimChartPointsToOverlayStart(points, tooLateOverlay))
    }

    @Test
    fun trimChartPointsToOverlayStartDedupesAndSortsLastWins() {
        val unsortedDuplicates = listOf(
            NavPoint(LocalDate.of(2024, 3, 31), 121.0),
            NavPoint(LocalDate.of(2024, 1, 5), 95.0),
            NavPoint(LocalDate.of(2024, 1, 31), 999.0), // earlier duplicate must lose
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0)
        )
        val clean = listOf(
            NavPoint(LocalDate.of(2024, 1, 5), 95.0),
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 3, 31), 121.0)
        )
        assertEquals(clean, FinanceMath.trimChartPointsToOverlayStart(unsortedDuplicates, null))
        assertEquals(clean, FinanceMath.trimChartPointsToOverlayStart(unsortedDuplicates, emptyList()))

        val overlay = listOf(
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 3, 31), 121.0)
        )
        assertEquals(
            listOf(NavPoint(LocalDate.of(2024, 2, 29), 110.0), NavPoint(LocalDate.of(2024, 3, 31), 121.0)),
            FinanceMath.trimChartPointsToOverlayStart(unsortedDuplicates, overlay)
        )

        // Trimming would leave fewer than two points, so the cleaned series is returned.
        val tooLateOverlay = listOf(
            NavPoint(LocalDate.of(2024, 4, 30), 130.0),
            NavPoint(LocalDate.of(2024, 5, 31), 140.0)
        )
        assertEquals(clean, FinanceMath.trimChartPointsToOverlayStart(unsortedDuplicates, tooLateOverlay))
    }

    @Test
    fun interpolateNavAtDateHandlesUnsortedDuplicateAndShortSeries() {
        val unsorted = listOf(
            NavPoint(LocalDate.of(2024, 3, 31), 121.0),
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0)
        )
        assertEquals(104.827586, FinanceMath.interpolateNavAtDate(unsorted, LocalDate.of(2024, 2, 14))!!, 1e-6)

        val duplicates = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 1, 1), 200.0),
            NavPoint(LocalDate.of(2024, 1, 11), 300.0)
        )
        assertEquals(200.0, FinanceMath.interpolateNavAtDate(duplicates, LocalDate.of(2024, 1, 1))!!, 1e-6)
        assertEquals(250.0, FinanceMath.interpolateNavAtDate(duplicates, LocalDate.of(2024, 1, 6))!!, 1e-6)

        assertNull(FinanceMath.interpolateNavAtDate(emptyList(), LocalDate.of(2024, 1, 1)))
        val single = listOf(NavPoint(LocalDate.of(2024, 1, 1), 100.0))
        assertEquals(100.0, FinanceMath.interpolateNavAtDate(single, LocalDate.of(2024, 1, 1))!!, 1e-6)
        assertNull(FinanceMath.interpolateNavAtDate(single, LocalDate.of(2024, 1, 2)))

        val unsortedDuplicates = listOf(
            NavPoint(LocalDate.of(2024, 1, 11), 250.0),
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 1, 6), 150.0),
            NavPoint(LocalDate.of(2024, 1, 1), 200.0),
            NavPoint(LocalDate.of(2024, 1, 11), 300.0),
            NavPoint(LocalDate.of(2024, 1, 6), 250.0)
        )
        assertEquals(200.0, FinanceMath.interpolateNavAtDate(unsortedDuplicates, LocalDate.of(2024, 1, 1))!!, 1e-6)
        assertEquals(250.0, FinanceMath.interpolateNavAtDate(unsortedDuplicates, LocalDate.of(2024, 1, 6))!!, 1e-6)
        assertEquals(230.0, FinanceMath.interpolateNavAtDate(unsortedDuplicates, LocalDate.of(2024, 1, 4))!!, 1e-6)
        assertEquals(300.0, FinanceMath.interpolateNavAtDate(unsortedDuplicates, LocalDate.of(2024, 1, 11))!!, 1e-6)
    }

    @Test
    fun seriesHelpersResolveDuplicateDatesLastWins() {
        val clean = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 7, 1), 110.0),
            NavPoint(LocalDate.of(2025, 1, 1), 120.0)
        )
        val withLeadingDuplicate = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 999.0), // earlier duplicate must lose
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 7, 1), 110.0),
            NavPoint(LocalDate.of(2025, 1, 1), 120.0)
        )

        assertEquals(
            FinanceMath.calculateReturnsSummary(clean),
            FinanceMath.calculateReturnsSummary(withLeadingDuplicate)
        )
        assertEquals(clean, FinanceMath.filterByRange(withLeadingDuplicate, TimeRange.MAX))
        assertEquals(
            FinanceMath.normalizeSeriesTo100(clean),
            FinanceMath.normalizeSeriesTo100(withLeadingDuplicate)
        )

        // Trailing duplicate wins too: the later 2025-01-01 point replaces the earlier one.
        val withTrailingDuplicate = clean + NavPoint(LocalDate.of(2025, 1, 1), 150.0)
        val trailingClean = clean.dropLast(1) + NavPoint(LocalDate.of(2025, 1, 1), 150.0)
        assertEquals(trailingClean, FinanceMath.cleanPositiveNavByDate(withTrailingDuplicate))
        assertEquals(
            FinanceMath.calculateReturnsSummary(trailingClean),
            FinanceMath.calculateReturnsSummary(withTrailingDuplicate)
        )
        assertEquals(trailingClean, FinanceMath.filterByRange(withTrailingDuplicate, TimeRange.MAX))
        assertEquals(
            FinanceMath.normalizeSeriesTo100(trailingClean),
            FinanceMath.normalizeSeriesTo100(withTrailingDuplicate)
        )

        // Invalid (non-positive/non-finite) later duplicates are ignored before last-wins dedupe,
        // so they must not shadow a valid point for any series helper.
        for (invalid in listOf(0.0, -5.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            val withInvalidTrailing = clean + NavPoint(LocalDate.of(2025, 1, 1), invalid)
            assertEquals(clean, FinanceMath.filterByRange(withInvalidTrailing, TimeRange.MAX))
            assertEquals(
                FinanceMath.calculateReturnsSummary(clean),
                FinanceMath.calculateReturnsSummary(withInvalidTrailing)
            )
            assertEquals(
                FinanceMath.normalizeSeriesTo100(clean),
                FinanceMath.normalizeSeriesTo100(withInvalidTrailing)
            )
            assertEquals(
                120.0,
                FinanceMath.interpolateNavAtDate(withInvalidTrailing, LocalDate.of(2025, 1, 1))!!,
                1e-6
            )
        }
        assertEquals(
            FinanceMath.calculateRangeReturn(clean, TimeRange.ONE_YEAR),
            FinanceMath.calculateRangeReturn(withLeadingDuplicate, TimeRange.ONE_YEAR)
        )

        val start = LocalDate.of(2024, 1, 1)
        val monthly = (0..12).map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m) }
        val monthlyWithLeadingDuplicate = listOf(NavPoint(start, 999.0)) + monthly
        assertEquals(
            FinanceMath.simulateSip(1, "Clean", monthly, 1000.0, start, LocalDate.of(2025, 1, 1)),
            FinanceMath.simulateSip(1, "Clean", monthlyWithLeadingDuplicate, 1000.0, start, LocalDate.of(2025, 1, 1))
        )
        assertEquals(
            FinanceMath.simulateLumpsum(1, "Clean", monthly, 1000.0, start, LocalDate.of(2025, 1, 1)),
            FinanceMath.simulateLumpsum(1, "Clean", monthlyWithLeadingDuplicate, 1000.0, start, LocalDate.of(2025, 1, 1))
        )
    }

    @Test
    fun dedupeLastWinsSortedByKeepsLastForDuplicateKeysAndSorts() {
        val items = listOf("b" to 2, "a" to 1, "b" to 3)
        assertEquals(
            listOf("a" to 1, "b" to 3),
            dedupeLastWinsSortedBy(items) { it.first }
        )
    }

    @Test
    fun normalizeRollingReturnSummaryDedupesLastWinsAndFinite() {
        val start = LocalDate.of(2023, 1, 1)
        val history = (0..24).map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m * 2.0) }
        val summary = FinanceMath.calculateRollingReturns(history, RollingWindow.ONE_YEAR)!!
        val first = summary.points.first()
        val dirty = summary.copy(
            points = listOf(
                first.copy(returnPercent = 999.0), // earlier duplicate must lose
                *summary.points.toTypedArray(),
                RollingReturnPoint(first.startDate, first.endDate, Double.NaN),
                RollingReturnPoint(first.startDate, first.endDate, Double.POSITIVE_INFINITY)
            )
        )
        assertEquals(summary, FinanceMath.normalizeRollingReturnSummary(dirty))
        assertEquals(summary, FinanceMath.normalizeRollingReturnSummary(summary))
    }

    @Test
    fun chartSanitizersDedupeLastWinsAndDropNonFinite() {
        val d1 = DrawdownPoint(LocalDate.of(2024, 1, 1), -10.0, 100.0, 90.0)
        val d2 = DrawdownPoint(LocalDate.of(2024, 2, 1), -5.0, 120.0, 114.0)
        val dirtyDrawdown = listOf(
            d2,
            d1.copy(drawdownPercent = -99.0), // earlier duplicate must lose
            d1,
            DrawdownPoint(LocalDate.of(2024, 3, 1), Double.NaN, 120.0, 100.0)
        )
        assertEquals(listOf(d1, d2), cleanDrawdownPoints(dirtyDrawdown))

        val s1 = SimulationPoint(LocalDate.of(2024, 1, 1), 100.0, 110.0)
        val s2 = SimulationPoint(LocalDate.of(2024, 2, 1), 200.0, 220.0)
        val dirtySimulation = listOf(
            s2,
            s1.copy(value = 999.0), // earlier duplicate must lose
            s1,
            SimulationPoint(LocalDate.of(2024, 3, 1), 300.0, Double.POSITIVE_INFINITY)
        )
        assertEquals(listOf(s1, s2), cleanSimulationPoints(dirtySimulation))

        val r1 = RollingReturnPoint(LocalDate.of(2023, 1, 1), LocalDate.of(2024, 1, 1), 10.0)
        val r2 = RollingReturnPoint(LocalDate.of(2023, 2, 1), LocalDate.of(2024, 2, 1), 12.0)
        val dirtyRolling = listOf(
            r2,
            r1.copy(returnPercent = 99.0), // earlier duplicate must lose
            r1,
            RollingReturnPoint(LocalDate.of(2023, 3, 1), LocalDate.of(2024, 3, 1), Double.NaN)
        )
        assertEquals(listOf(r1, r2), cleanRollingReturnPoints(dirtyRolling))
    }

    @Test
    fun directRegularHistoryGateUsesCleanedHistories() {
        val valid = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 2, 1), 110.0)
        )
        val invalid = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 0.0),
            NavPoint(LocalDate.of(2024, 2, 1), Double.NaN),
            NavPoint(LocalDate.of(2024, 3, 1), Double.POSITIVE_INFINITY)
        )
        assertNull(cleanDirectRegularHistories(invalid, invalid))
        val prepared = cleanDirectRegularHistories(invalid + valid, invalid)
        assertNotNull(prepared)
        assertEquals(valid, prepared!!.first)
        assertEquals(emptyList<NavPoint>(), prepared.second)
    }

    @Test
    fun formatCategoryOverlayLabelAlwaysShowsPeerCount() {
        assertEquals("Cat Avg", FinanceMath.formatCategoryOverlayLabel(null))
        assertEquals("Cat Avg", FinanceMath.formatCategoryOverlayLabel(0))
        assertEquals("Cat Avg (1 peer)", FinanceMath.formatCategoryOverlayLabel(1))
        assertEquals("Cat Avg (2 peers)", FinanceMath.formatCategoryOverlayLabel(2))
        assertEquals("Cat Avg (12 peers)", FinanceMath.formatCategoryOverlayLabel(12))
    }

    @Test
    fun calendarReturnsFlagFirstYearStartingMidJanuaryAsPartial() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 15), 100.0),
            NavPoint(LocalDate.of(2024, 1, 31), 102.0),
            NavPoint(LocalDate.of(2024, 12, 31), 120.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        assertTrue(row.isPartialYear)
    }

    @Test
    fun calendarReturnsFlagYearEndingMidDecemberAsPartial() {
        val history = listOf(
            NavPoint(LocalDate.of(2023, 12, 31), 100.0),
            NavPoint(LocalDate.of(2024, 1, 31), 105.0),
            NavPoint(LocalDate.of(2024, 12, 15), 120.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        assertTrue(row.isPartialYear)
    }

    @Test
    fun calendarYearReturnRejectsStaleBaselineAcrossMissingYear() {
        val history = listOf(
            NavPoint(LocalDate.of(2020, 12, 31), 100.0),
            NavPoint(LocalDate.of(2022, 1, 3), 110.0),
            NavPoint(LocalDate.of(2022, 12, 31), 121.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2022 }
        // Falls back to the Jan 3 NAV (not the stale 2020 baseline); Jan 3 is within
        // boundary grace of Jan 1, so the year itself is not partial.
        assertEquals(10.0, row.yearReturnPercent!!, 1e-6)
        assertTrue(!row.isPartialYear)
    }

    @Test
    fun calendarMonthlyReturnIsNullAcrossMissingMonth() {
        val history = listOf(
            NavPoint(LocalDate.of(2023, 12, 31), 100.0),
            NavPoint(LocalDate.of(2024, 1, 31), 105.0),
            NavPoint(LocalDate.of(2024, 3, 31), 110.0),
            NavPoint(LocalDate.of(2024, 4, 30), 121.0),
            NavPoint(LocalDate.of(2024, 12, 31), 133.1)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        val cells = row.months.associateBy { it.month }
        assertEquals(5.0, cells.getValue(1).returnPercent!!, 1e-6)
        assertNull(cells.getValue(2).returnPercent)
        assertNull(cells.getValue(3).returnPercent)
        assertTrue(cells.getValue(3).isGapSpanning)
        assertEquals(10.0, cells.getValue(4).returnPercent!!, 1e-6)
    }

    @Test
    fun calendarFirstAvailablePartialMonthIsFlagged() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 15), 100.0),
            NavPoint(LocalDate.of(2024, 1, 31), 105.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        val cells = row.months.associateBy { it.month }
        val jan = cells.getValue(1)
        assertEquals(5.0, jan.returnPercent!!, 1e-6)
        assertTrue(jan.isPartialMonth)
        val feb = cells.getValue(2)
        assertEquals(4.761904, feb.returnPercent!!, 1e-5)
        assertTrue(!feb.isPartialMonth)
    }

    @Test
    fun calendarFullBoundaryMonthAndYearAreNotPartial() {
        val history = listOf(
            NavPoint(LocalDate.of(2023, 12, 31), 100.0),
            NavPoint(LocalDate.of(2024, 1, 1), 101.0),
            NavPoint(LocalDate.of(2024, 1, 31), 105.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 12, 31), 120.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        assertTrue(!row.isPartialYear)
        assertEquals(20.0, row.yearReturnPercent!!, 1e-6)
        val jan = row.months.first { it.month == 1 }
        assertTrue(!jan.isPartialMonth)
        assertEquals(5.0, jan.returnPercent!!, 1e-6)
    }

    @Test
    fun calendarFirstAvailableFullMonthIsNotPartial() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 1, 31), 105.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        val jan = row.months.first { it.month == 1 }
        assertTrue(!jan.isPartialMonth)
        assertEquals(5.0, jan.returnPercent!!, 1e-6)
    }

    @Test
    fun calendarMonthlyGapAcrossYearBoundaryIsFlagged() {
        val history = listOf(
            NavPoint(LocalDate.of(2023, 12, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 3, 31), 121.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        val cells = row.months.associateBy { it.month }
        val feb = cells.getValue(2)
        assertNull(feb.returnPercent)
        assertTrue(feb.isGapSpanning)
        val mar = cells.getValue(3)
        assertEquals(10.0, mar.returnPercent!!, 1e-6)
        assertTrue(!mar.isGapSpanning)
    }

    @Test
    fun calendarFirstYearWithExactBoundaryDatesIsFull() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 1, 31), 105.0),
            NavPoint(LocalDate.of(2024, 12, 31), 120.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        assertTrue(!row.isPartialYear)
        assertEquals(20.0, row.yearReturnPercent!!, 1e-6)
        val jan = row.months.first { it.month == 1 }
        assertTrue(!jan.isPartialMonth)
        assertEquals(5.0, jan.returnPercent!!, 1e-6)
    }

    @Test
    fun calendarStaleBaselineFallsBackToJan1NavForFullYear() {
        val history = listOf(
            NavPoint(LocalDate.of(2020, 12, 31), 100.0),
            NavPoint(LocalDate.of(2022, 1, 1), 110.0),
            NavPoint(LocalDate.of(2022, 12, 31), 121.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2022 }
        assertTrue(!row.isPartialYear)
        assertEquals(10.0, row.yearReturnPercent!!, 1e-6)
    }

    @Test
    fun calendarFirstAvailableMonthEndingBeforeMonthEndIsPartial() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 1), 100.0),
            NavPoint(LocalDate.of(2024, 1, 15), 105.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        assertTrue(row.isPartialYear)
        val jan = row.months.first { it.month == 1 }
        assertEquals(5.0, jan.returnPercent!!, 1e-6)
        assertTrue(jan.isPartialMonth)
        assertTrue(!jan.isGapSpanning)
    }

    @Test
    fun calendarFirstAvailableMonthWithSinglePointHasNoReturn() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 15), 100.0),
            NavPoint(LocalDate.of(2024, 2, 15), 110.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        val cells = row.months.associateBy { it.month }
        val jan = cells.getValue(1)
        assertNull(jan.returnPercent)
        assertTrue(jan.isPartialMonth)
        assertTrue(!jan.isGapSpanning)
        val feb = cells.getValue(2)
        assertEquals(10.0, feb.returnPercent!!, 1e-6)
        assertTrue(!feb.isGapSpanning)
    }

    @Test
    fun calendarReturnsUseLastDuplicateDateNav() {
        val history = listOf(
            NavPoint(LocalDate.of(2023, 12, 31), 100.0),
            NavPoint(LocalDate.of(2024, 1, 31), 99.0),
            NavPoint(LocalDate.of(2024, 1, 31), 110.0),
            NavPoint(LocalDate.of(2024, 12, 31), 132.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        assertEquals(32.0, row.yearReturnPercent!!, 1e-6)
        val jan = row.months.first { it.month == 1 }
        assertEquals(10.0, jan.returnPercent!!, 1e-6)
    }

    @Test
    fun calendarMonthlySeedYearEndingDec1IsFullWhenJanuaryFollows() {
        // Bundled seed cadence: one NAV on the 1st of each month. The December
        // representative is Dec 1, followed by the next Jan 1 point.
        val history = mutableListOf(NavPoint(LocalDate.of(2023, 12, 1), 100.0))
        var nav = 100.0
        for (m in 1..12) {
            nav += 1.0
            history += NavPoint(LocalDate.of(2024, m, 1), nav)
        }
        history += NavPoint(LocalDate.of(2025, 1, 1), nav + 1.0)
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        assertTrue(!row.isPartialYear)
        // Dec 1 2023 (100) -> Dec 1 2024 (112)
        assertEquals(12.0, row.yearReturnPercent!!, 1e-6)
    }

    @Test
    fun calendarTradingDayYearEndingDec29IsFull() {
        val withJanuary = listOf(
            NavPoint(LocalDate.of(2022, 12, 30), 100.0),
            NavPoint(LocalDate.of(2023, 1, 31), 105.0),
            NavPoint(LocalDate.of(2023, 12, 29), 120.0),
            NavPoint(LocalDate.of(2024, 1, 2), 121.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(withJanuary).single { it.year == 2023 }
        assertTrue(!row.isPartialYear)
        assertEquals(20.0, row.yearReturnPercent!!, 1e-6)

        // Series ending on the last trading day, before any January point arrives.
        val endingAtDec29 = withJanuary.dropLast(1)
        val finalRow = FinanceMath.calculateCalendarAndMonthlyReturns(endingAtDec29).single { it.year == 2023 }
        assertTrue(!finalRow.isPartialYear)
    }

    @Test
    fun calendarFirstYearStartingJan2IsFull() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 2), 100.0),
            NavPoint(LocalDate.of(2024, 1, 31), 105.0),
            NavPoint(LocalDate.of(2024, 12, 31), 120.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        assertTrue(!row.isPartialYear)
        assertEquals(20.0, row.yearReturnPercent!!, 1e-6)
        val jan = row.months.first { it.month == 1 }
        assertTrue(!jan.isPartialMonth)
    }

    @Test
    fun calendarYearRejectsNovemberBaselineAsYearStart() {
        // A Nov 17 baseline is 45 days before Jan 1 but is not a December
        // month-end representative, so it must not cover the year start.
        val history = listOf(
            NavPoint(LocalDate.of(2023, 11, 17), 100.0),
            NavPoint(LocalDate.of(2024, 1, 31), 105.0),
            NavPoint(LocalDate.of(2024, 12, 31), 120.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        assertTrue(row.isPartialYear)
        assertEquals(14.285714, row.yearReturnPercent!!, 1e-5)
    }

    @Test
    fun calendarMonthlyReturnIsNullWhenRepresentativeSpanExceedsAMonth() {
        // January has only a Jan 1 point; pairing it with Feb 29 spans ~2 months.
        val history = listOf(
            NavPoint(LocalDate.of(2023, 12, 31), 100.0),
            NavPoint(LocalDate.of(2024, 1, 1), 101.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 3, 31), 121.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        val feb = row.months.first { it.month == 2 }
        assertNull(feb.returnPercent)
        assertTrue(feb.isGapSpanning)
        val mar = row.months.first { it.month == 3 }
        assertEquals(10.0, mar.returnPercent!!, 1e-6)
        assertTrue(!mar.isGapSpanning)
    }

    @Test
    fun calendarMonthlyReturnIsNullWhenRepresentativeSpanIsTooShort() {
        // February has only a Feb 1 point, one day after Jan 31.
        val history = listOf(
            NavPoint(LocalDate.of(2023, 12, 31), 100.0),
            NavPoint(LocalDate.of(2024, 1, 31), 105.0),
            NavPoint(LocalDate.of(2024, 2, 1), 106.0),
            NavPoint(LocalDate.of(2024, 3, 31), 121.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        val feb = row.months.first { it.month == 2 }
        assertNull(feb.returnPercent)
        assertTrue(feb.isGapSpanning)
    }

    @Test
    fun calendarFirstAvailableLeapFebruaryEndingFeb28IsNotPartial() {
        val history = listOf(
            NavPoint(LocalDate.of(2024, 2, 1), 100.0),
            NavPoint(LocalDate.of(2024, 2, 28), 105.0),
            NavPoint(LocalDate.of(2024, 3, 31), 115.5)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2024 }
        val feb = row.months.first { it.month == 2 }
        assertEquals(5.0, feb.returnPercent!!, 1e-6)
        assertTrue(!feb.isPartialMonth)
    }

    @Test
    fun calendarYearWithOnlyDecemberDataIsPartial() {
        // Previous December baseline and a Dec 29 end date satisfy both boundaries,
        // but the year has no observation before December, so coverage is partial.
        val history = listOf(
            NavPoint(LocalDate.of(2022, 12, 31), 100.0),
            NavPoint(LocalDate.of(2023, 12, 29), 120.0),
            NavPoint(LocalDate.of(2024, 1, 2), 121.0)
        )
        val row = FinanceMath.calculateCalendarAndMonthlyReturns(history).single { it.year == 2023 }
        assertTrue(row.isPartialYear)
        assertEquals(20.0, row.yearReturnPercent!!, 1e-6)
    }

    @Test
    fun freefincalRollingConsistencyAlignsDailyAndMonthlyDataOnCommonDates() {
        val monthlyDates = generateSequence(LocalDate.of(2022, 1, 15)) { it.plusMonths(1) }
            .takeWhile { !it.isAfter(LocalDate.of(2024, 6, 15)) }
            .toList()
        // A full up/down cycle ensures both positive and negative rolling 1Y windows exist.
        val benchNavs = monthlyDates.indices.map { i ->
            when {
                i < 12 -> 100.0 + i * 4.0
                i < 24 -> 144.0 - (i - 11) * 5.0
                else -> 84.0 + (i - 23) * 6.0
            }
        }
        val bench = monthlyDates.zip(benchNavs) { d, n -> NavPoint(d, n) }
        val benchByDate = bench.associateBy { it.date }
        val fund = generateSequence(LocalDate.of(2022, 1, 15)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(LocalDate.of(2024, 6, 15)) }
            .map { date ->
                // Matches the benchmark on shared month dates, but has unrelated values between them.
                NavPoint(date, benchByDate[date]?.nav ?: 250.0)
            }
            .toList()

        val consistency = FinanceMath.calculateFreefincalRollingConsistency(
            fund,
            bench,
            RollingWindow.ONE_YEAR
        )

        assertNotNull(consistency)
        val expectedWindows = FinanceMath.calculateRollingReturns(bench, RollingWindow.ONE_YEAR)!!.points.size
        assertEquals(expectedWindows, consistency!!.totalWindows)
        assertTrue(consistency.upsideWindows > 0)
        assertTrue(consistency.downsideWindows > 0)
        assertEquals(100.0, consistency.returnOutperformanceConsistencyPct, 1e-6)
        assertEquals(100.0, consistency.upsidePerformanceConsistencyPct!!, 1e-6)
        assertEquals(100.0, consistency.downsideProtectionConsistencyPct!!, 1e-6)
    }

    @Test
    fun freefincalRollingConsistencyCountsAllAlignedWindowsAndTreatsTiesConsistently() {
        val start = LocalDate.of(2022, 1, 1)
        val end = LocalDate.of(2023, 12, 31)
        val days = generateSequence(start) { it.plusDays(1) }
            .takeWhile { !it.isAfter(end) }
            .toList()
        val history = days.mapIndexed { i, date ->
            val nav = if (i <= 364) {
                100.0 + i * 40.0 / 364.0
            } else {
                140.0 - (i - 365) * 60.0 / 364.0
            }
            NavPoint(date, nav)
        }

        val consistency = FinanceMath.calculateFreefincalRollingConsistency(
            history,
            history,
            RollingWindow.ONE_YEAR
        )

        assertNotNull(consistency)
        val rolling = FinanceMath.calculateRollingReturns(history, RollingWindow.ONE_YEAR)!!
        assertEquals(rolling.points.size, consistency!!.totalWindows)
        assertTrue(consistency.totalWindows > 300)
        assertTrue(consistency.upsideWindows > 0)
        assertTrue(consistency.downsideWindows > 0)
        // Identical fund/benchmark ties must count the same way in every metric.
        assertEquals(100.0, consistency.returnOutperformanceConsistencyPct, 1e-6)
        assertEquals(100.0, consistency.upsidePerformanceConsistencyPct!!, 1e-6)
        assertEquals(100.0, consistency.downsideProtectionConsistencyPct!!, 1e-6)
    }
}
