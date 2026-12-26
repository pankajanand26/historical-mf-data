package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.SipDataIssue
import com.pankajanand.historicalmf.domain.SipSimulationOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class SimulationPeriodMetadataTest {

    private fun monthlyHistory(start: LocalDate, months: Int): List<NavPoint> =
        (0..months).map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m) }

    @Test
    fun sipExactWindowIsCompleteWithRequestedDates() {
        val history = monthlyHistory(LocalDate.of(2024, 1, 1), 11) // 2024-01-01..2024-12-01
        val outcome = FinanceMath.simulateSipOutcome(
            1, "F", history, 10_000.0,
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 1)
        )
        val result = (outcome as SipSimulationOutcome.Completed).result
        assertEquals(LocalDate.of(2024, 1, 1), result.requestedStartDate)
        assertEquals(LocalDate.of(2024, 12, 1), result.requestedEndDate)
        assertEquals(LocalDate.of(2024, 1, 1), result.effectiveStartDate)
        assertEquals(LocalDate.of(2024, 12, 1), result.effectiveEndDate)
        assertEquals(335L, result.days)
        assertTrue(result.isCompletePeriod)
        assertEquals(12, result.installmentsCount)
    }

    @Test
    fun sipLateStartCompletesButReportsIncompleteWithOriginalRequestedDates() {
        val history = monthlyHistory(LocalDate.of(2024, 3, 1), 9) // 2024-03-01..2024-12-01
        val outcome = FinanceMath.simulateSipOutcome(
            1, "F", history, 10_000.0,
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 1)
        )
        val result = (outcome as SipSimulationOutcome.Completed).result
        // The original requested window is preserved alongside the effective one.
        assertEquals(LocalDate.of(2024, 1, 1), result.requestedStartDate)
        assertEquals(LocalDate.of(2024, 12, 1), result.requestedEndDate)
        assertEquals(LocalDate.of(2024, 3, 1), result.effectiveStartDate)
        assertEquals(LocalDate.of(2024, 12, 1), result.effectiveEndDate)
        assertEquals(
            ChronoUnit.DAYS.between(LocalDate.of(2024, 3, 1), LocalDate.of(2024, 12, 1)),
            result.days
        )
        assertFalse(result.isCompletePeriod)
        assertEquals(10, result.installmentsCount)
    }

    @Test
    fun sipTruncatedEndIsIncomplete() {
        val history = monthlyHistory(LocalDate.of(2024, 1, 1), 10) // ends 2024-11-01
        val outcome = FinanceMath.simulateSipOutcome(
            1, "F", history, 10_000.0,
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 1)
        )
        val result = (outcome as SipSimulationOutcome.Completed).result
        assertEquals(LocalDate.of(2024, 1, 1), result.requestedStartDate)
        assertEquals(LocalDate.of(2024, 12, 1), result.requestedEndDate)
        assertEquals(LocalDate.of(2024, 1, 1), result.effectiveStartDate)
        assertEquals(LocalDate.of(2024, 11, 1), result.effectiveEndDate)
        assertFalse(result.isCompletePeriod)
    }

    @Test
    fun sipAnnualStepUpStaysAnchoredToEffectiveStartForLateStart() {
        val effectiveStart = LocalDate.of(2023, 7, 15)
        val history = (0..15).map { m -> NavPoint(effectiveStart.plusMonths(m.toLong()), 100.0) }
        val outcome = FinanceMath.simulateSipOutcome(
            1, "F", history, 1_000.0,
            LocalDate.of(2022, 1, 1), LocalDate.of(2024, 10, 31),
            annualStepUpPercent = 10.0
        )
        val result = (outcome as SipSimulationOutcome.Completed).result
        // 16 installments anchored at the effective start: 12 at 1000, 4 at 1100.
        assertEquals(16, result.installmentsCount)
        assertEquals(16_400.0, result.totalInvested, 1e-6)
        assertEquals(effectiveStart, result.effectiveStartDate)
        assertEquals(LocalDate.of(2022, 1, 1), result.requestedStartDate)
        assertFalse(result.isCompletePeriod)
    }

    @Test
    fun lumpsumExactWindowIsComplete() {
        val history = monthlyHistory(LocalDate.of(2021, 1, 1), 36) // 2021-01-01..2024-01-01
        val result = FinanceMath.simulateLumpsum(
            1, "F", history, 50_000.0,
            LocalDate.of(2021, 1, 1), LocalDate.of(2024, 1, 1)
        )!!
        assertEquals(LocalDate.of(2021, 1, 1), result.requestedStartDate)
        assertEquals(LocalDate.of(2024, 1, 1), result.requestedEndDate)
        assertEquals(LocalDate.of(2021, 1, 1), result.effectiveStartDate)
        assertEquals(LocalDate.of(2024, 1, 1), result.effectiveEndDate)
        assertEquals(1095L, result.days)
        assertTrue(result.isCompletePeriod)
    }

    @Test
    fun lumpsumLateStartHasNoStalenessCutoffAndReportsIncomplete() {
        val history = monthlyHistory(LocalDate.of(2021, 6, 1), 31) // 2021-06-01..2024-01-01
        val result = FinanceMath.simulateLumpsum(
            1, "F", history, 50_000.0,
            LocalDate.of(2021, 1, 1), LocalDate.of(2024, 1, 1)
        )!!
        // The first NAV on/after the requested start is ~5 months late, but the
        // simulation still runs (no staleness cutoff) and discloses the gap.
        assertEquals(LocalDate.of(2021, 1, 1), result.requestedStartDate)
        assertEquals(LocalDate.of(2021, 6, 1), result.effectiveStartDate)
        assertEquals(
            ChronoUnit.DAYS.between(LocalDate.of(2021, 6, 1), LocalDate.of(2024, 1, 1)),
            result.days
        )
        assertFalse(result.isCompletePeriod)
    }

    @Test
    fun lumpsumTruncatedEndIsIncomplete() {
        val history = monthlyHistory(LocalDate.of(2021, 1, 1), 29) // ends 2023-06-01
        val result = FinanceMath.simulateLumpsum(
            1, "F", history, 50_000.0,
            LocalDate.of(2021, 1, 1), LocalDate.of(2024, 1, 1)
        )!!
        assertEquals(LocalDate.of(2021, 1, 1), result.requestedStartDate)
        assertEquals(LocalDate.of(2024, 1, 1), result.requestedEndDate)
        assertEquals(LocalDate.of(2023, 6, 1), result.effectiveEndDate)
        assertFalse(result.isCompletePeriod)
    }

    @Test
    fun sipWithSingleUsablePointOnOrAfterStartStaysInsufficientHistory() {
        // Requested start sits strictly BEFORE all stored history; the effective start
        // lands on the only NAV on/after it (2024-01-01) and the end date truncates the
        // series before the next NAV, so only a single usable point remains.
        val outcome = FinanceMath.simulateSipOutcome(
            1, "F",
            listOf(
                NavPoint(LocalDate.of(2024, 1, 1), 100.0),
                NavPoint(LocalDate.of(2024, 2, 1), 101.0)
            ),
            10_000.0,
            LocalDate.of(2023, 1, 1), LocalDate.of(2024, 1, 15)
        )
        assertEquals(SipSimulationOutcome.InsufficientData(SipDataIssue.INSUFFICIENT_HISTORY), outcome)
    }

    @Test
    fun sipWithTrulySinglePointHistoryStaysInsufficientHistory() {
        // Degenerate single-point history: no schedule can ever be priced.
        val outcome = FinanceMath.simulateSipOutcome(
            1, "F",
            listOf(NavPoint(LocalDate.of(2024, 1, 1), 100.0)),
            10_000.0,
            LocalDate.of(2023, 1, 1), LocalDate.of(2024, 6, 30)
        )
        assertEquals(SipSimulationOutcome.InsufficientData(SipDataIssue.INSUFFICIENT_HISTORY), outcome)
    }
}
