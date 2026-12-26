package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CaptureMetadataTest {

    @Test
    fun finiteCaptureCompleteWindowReportsRequestedMonthsAndFundWindowDays() {
        val start = LocalDate.of(2024, 1, 31)
        val history = (0 until 14).map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m) }

        val cap = FinanceMath.calculateFreefincalCapture(1, "F", history, 2, "B", history, "1Y", 12)!!

        assertEquals(12L, cap.requestedMonths!!)
        assertEquals(12, cap.totalMonths)
        assertEquals(LocalDate.of(2024, 2, 29), cap.startDate)
        assertEquals(LocalDate.of(2025, 2, 28), cap.endDate)
        assertEquals(365L, cap.days)
        assertTrue(cap.isCompletePeriod)
        assertNotNull(cap.fundUpsideCagrPct)
    }

    @Test
    fun finiteCaptureWithInteriorGapStaysNonNullButIncomplete() {
        // 12-month window (Feb 2024..Feb 2025) with August missing in both series:
        // only 10 of 12 monthly returns are produced, so the window is incomplete
        // while the existing capture values are preserved.
        val start = LocalDate.of(2024, 1, 31)
        val monthIndices = (0 until 14).filterNot { it == 7 } // skip Aug 2024 (index 7)
        val history = monthIndices.map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m) }

        val cap = FinanceMath.calculateFreefincalCapture(1, "F", history, 2, "B", history, "1Y", 12)!!

        assertEquals(12L, cap.requestedMonths!!)
        assertEquals(10, cap.totalMonths)
        assertFalse(cap.isCompletePeriod)
        // A skipped interior month does not null out the existing capture values.
        assertNotNull(cap.fundUpsideCagrPct)
        assertEquals(cap.fundUpsideCagrPct!!, cap.benchUpsideCagrPct!!, 1e-9)
    }

    @Test
    fun maxCaptureCompleteForConsecutiveMonthsAndIncompleteForInteriorGaps() {
        // Jan..May 2025 consecutive: 4 month transitions, 4 returns -> complete.
        val start = LocalDate.of(2024, 1, 31)
        val consecutive = (12..16).map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m) }
        val complete = FinanceMath.calculateFreefincalCapture(
            1, "F", consecutive, 2, "B", consecutive, "MAX", null
        )!!
        assertEquals(4, complete.totalMonths)
        assertNull(complete.requestedMonths)
        assertTrue(complete.isCompletePeriod)
        assertEquals(120L, complete.days)

        // Jan, Feb, Apr, May: 4 month transitions but only 2 returns -> incomplete
        // (same NAV pattern as the FinanceMathTest two-month-gap fixture).
        val gap = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0), // +10% in 1 month
            NavPoint(LocalDate.of(2024, 4, 30), 132.0), // +20% over 2 months (March missing)
            NavPoint(LocalDate.of(2024, 5, 31), 145.2)  // +10% in 1 month
        )
        val gapCap = FinanceMath.calculateFreefincalCapture(1, "F", gap, 2, "B", gap, "MAX", null)!!
        assertEquals(2, gapCap.totalMonths)
        assertNull(gapCap.requestedMonths)
        assertFalse(gapCap.isCompletePeriod)
        assertEquals(121L, gapCap.days)
        // Only the two genuine one-month +10% returns compound: 1.1^12 - 1 = 213.8428%.
        assertEquals(213.8428376721, gapCap.fundUpsideCagrPct!!, 1e-4)
    }

    @Test
    fun insufficientRequestedCoverageStillReturnsNull() {
        val start = LocalDate.of(2024, 1, 31)
        val history = (0 until 6).map { m -> NavPoint(start.plusMonths(m.toLong()), 100.0 + m * 2.0) }

        assertNull(FinanceMath.calculateFreefincalCapture(1, "F", history, 2, "B", history, "1Y", 12))
    }

    @Test
    fun captureDaysUseFundWindowNotBenchmarkWindow() {
        // Fund month-end NAVs sit on the 10th of each month, the benchmark's on
        // the last day: the reported days must span the fund's own aligned dates.
        val fund = listOf(
            NavPoint(LocalDate.of(2024, 1, 10), 100.0),
            NavPoint(LocalDate.of(2024, 2, 10), 110.0),
            NavPoint(LocalDate.of(2024, 3, 10), 121.0),
            NavPoint(LocalDate.of(2024, 4, 10), 133.1)
        )
        val bench = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 105.0),
            NavPoint(LocalDate.of(2024, 3, 31), 110.0),
            NavPoint(LocalDate.of(2024, 4, 30), 115.0)
        )

        val cap = FinanceMath.calculateFreefincalCapture(1, "F", fund, 2, "B", bench, "MAX", null)!!

        assertEquals(LocalDate.of(2024, 1, 10), cap.startDate)
        assertEquals(LocalDate.of(2024, 4, 10), cap.endDate)
        // Fund window is 91 days; the benchmark's own span would be 90.
        assertEquals(91L, cap.days)
    }
}
