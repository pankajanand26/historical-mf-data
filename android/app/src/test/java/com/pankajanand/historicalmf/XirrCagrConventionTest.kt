package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.CashFlow
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Return annualization conventions:
 * - CAGR and XIRR discount ACTUAL elapsed days over 365 (Excel / standard XIRR convention).
 * - Volatility annualizes observation frequency with a 365.25 average-year sampling rate.
 * - Freefincal capture/consistency keep their monthly 12/N compounding.
 */
class XirrCagrConventionTest {

    @Test
    fun cagrUsesActualDaysOver365() {
        // 731 actual days (two years spanning the 2024 leap day): 1.21^(365/731) - 1.
        assertEquals(9.985658773828732, FinanceMath.calculateCagr(100.0, 121.0, 731L)!!, 1e-9)
        // Exactly 365 actual days is exactly one year at exactly 10%.
        assertEquals(10.0, FinanceMath.calculateCagr(100.0, 110.0, 365L)!!, 1e-9)
    }

    @Test
    fun cagrLeapIntervalMatchesActual365AndDiffersFromLegacyAverageYear() {
        // 2020-02-28 -> 2021-02-28 spans 366 actual days (the 2020 leap day).
        val days = 366L
        val actual = FinanceMath.calculateCagr(100.0, 110.0, days)!!
        val expected = ((110.0 / 100.0).pow(365.0 / days) - 1.0) * 100.0
        assertEquals(expected, actual, 1e-9)
        val legacyAverageYear = ((110.0 / 100.0).pow(365.25 / days) - 1.0) * 100.0
        assertTrue(abs(actual - legacyAverageYear) > 1e-5)
    }

    @Test
    fun xirrUsesActualDaysOver365() {
        // 2024-01-01 -> 2025-01-01 spans the 2024 leap year: 366 days, 1.21^(365/366) - 1.
        val leapYearFlows = listOf(
            CashFlow(LocalDate.of(2024, 1, 1), -100.0),
            CashFlow(LocalDate.of(2025, 1, 1), 121.0)
        )
        assertEquals(20.936997108812783, FinanceMath.calculateXirr(leapYearFlows)!!, 1e-5)

        // A non-leap 365-day year compounds at exactly 10%.
        val yearFlows = listOf(
            CashFlow(LocalDate.of(2023, 1, 1), -100.0),
            CashFlow(LocalDate.of(2024, 1, 1), 110.0)
        )
        assertEquals(10.0, FinanceMath.calculateXirr(yearFlows)!!, 1e-5)

        // Leap-span interval matches the independently computed actual/365 value.
        val leapSpanFlows = listOf(
            CashFlow(LocalDate.of(2020, 1, 1), -100.0),
            CashFlow(LocalDate.of(2021, 1, 1), 110.0)
        )
        val expected = ((110.0 / 100.0).pow(365.0 / 366.0) - 1.0) * 100.0
        assertEquals(expected, FinanceMath.calculateXirr(leapSpanFlows)!!, 1e-4)

        // Same-sign and single-flow inputs stay null.
        assertNull(
            FinanceMath.calculateXirr(
                listOf(
                    CashFlow(LocalDate.of(2024, 1, 1), -100.0),
                    CashFlow(LocalDate.of(2025, 1, 1), -50.0)
                )
            )
        )
        assertNull(FinanceMath.calculateXirr(listOf(CashFlow(LocalDate.of(2024, 1, 1), -100.0))))
    }

    @Test
    fun volatilityKeeps36525ObservationFrequencyAnnualization() {
        // Even 7-day NAV gaps with alternating +10% / -9.09% moves: annualized volatility
        // must still sample at sqrt(365.25 / 7) per year, not sqrt(365 / 7).
        val dates = listOf(
            LocalDate.of(2025, 1, 1),
            LocalDate.of(2025, 1, 8),
            LocalDate.of(2025, 1, 15),
            LocalDate.of(2025, 1, 22),
            LocalDate.of(2025, 1, 29)
        )
        val navs = listOf(100.0, 110.0, 100.0, 110.0, 100.0)
        val history = dates.zip(navs) { date, nav -> NavPoint(date, nav) }

        val risk = FinanceMath.calculateRiskMetrics(history)

        val step = ln(110.0 / 100.0)
        val sampleVariance = 4.0 * step * step / 3.0 // four alternating ±ln(1.1) returns
        val expectedVol = sqrt(sampleVariance * (365.25 / 7.0)) * 100.0
        assertEquals(expectedVol, risk.annualizedVolatility!!, 1e-6)

        val wrong365Vol = sqrt(sampleVariance * (365.0 / 7.0)) * 100.0
        assertTrue(abs(expectedVol - wrong365Vol) > 1e-3)
    }

    @Test
    fun freefincalCaptureKeepsMonthlyTwelveOverNCompounding() {
        // Two genuine one-month +10% returns compound at 1.1^12 - 1 regardless of the
        // day-count convention used for XIRR/CAGR discounting.
        val history = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2024, 2, 29), 110.0),
            NavPoint(LocalDate.of(2024, 4, 30), 132.0),
            NavPoint(LocalDate.of(2024, 5, 31), 145.2)
        )

        val cap = FinanceMath.calculateFreefincalCapture(1, "F", history, 2, "B", history, "MAX", null)!!

        assertEquals(213.8428376721, cap.fundUpsideCagrPct!!, 1e-4)
    }
}
