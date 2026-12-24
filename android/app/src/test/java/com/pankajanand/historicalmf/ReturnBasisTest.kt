package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.ReturnBasis
import com.pankajanand.historicalmf.domain.Scheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ReturnBasisTest {

    private fun scheme(
        optionType: String,
        code: Int = 1,
        plan: String = "Direct"
    ) = Scheme(
        schemeCode = code,
        schemeName = "Test Flexi Cap Fund $plan $optionType",
        category = "Open Ended Schemes ( Equity Scheme - Flexi Cap Fund )",
        plan = plan,
        optionType = optionType
    )

    @Test
    fun onlyGrowthOptionIsTreatedAsTotalReturnBasis() {
        assertEquals(ReturnBasis.TOTAL_RETURN, ReturnBasis.forOptionType("Growth"))
        assertEquals(ReturnBasis.TOTAL_RETURN, ReturnBasis.forOptionType(" growth "))
        assertEquals(ReturnBasis.TOTAL_RETURN, ReturnBasis.forOptionType("GROWTH"))
        // Stored option_type values are canonicalised at ingest, so only the exact
        // canonical "Growth" value qualifies; raw variants do not (by design, matching SQL).
        assertEquals(ReturnBasis.NAV_PRICE_RETURN, ReturnBasis.forOptionType("Growth Option"))

        assertEquals(ReturnBasis.NAV_PRICE_RETURN, ReturnBasis.forOptionType("IDCW"))
        assertEquals(ReturnBasis.NAV_PRICE_RETURN, ReturnBasis.forOptionType("IDCW Payout"))
        assertEquals(ReturnBasis.NAV_PRICE_RETURN, ReturnBasis.forOptionType("Dividend"))
        assertEquals(ReturnBasis.NAV_PRICE_RETURN, ReturnBasis.forOptionType("Bonus"))
        assertEquals(ReturnBasis.NAV_PRICE_RETURN, ReturnBasis.forOptionType("Bonus Option"))
        assertEquals(ReturnBasis.NAV_PRICE_RETURN, ReturnBasis.forOptionType("Other"))
        assertEquals(ReturnBasis.NAV_PRICE_RETURN, ReturnBasis.forOptionType(""))
        // IDCW/Bonus precedence never becomes total-return even if the raw string mentions growth.
        assertEquals(ReturnBasis.NAV_PRICE_RETURN, ReturnBasis.forOptionType("IDCW Growth"))
        assertEquals(ReturnBasis.NAV_PRICE_RETURN, ReturnBasis.forOptionType("Bonus Growth"))
    }

    @Test
    fun schemeAnalyticsAreSupportedOnlyForGrowthPlans() {
        val growth = scheme("Growth")
        val idcw = scheme("IDCW")
        val bonus = scheme("Bonus")

        assertTrue(growth.supportsTotalReturnAnalytics)
        assertEquals(ReturnBasis.TOTAL_RETURN, growth.returnBasis)

        assertFalse(idcw.supportsTotalReturnAnalytics)
        assertEquals(ReturnBasis.NAV_PRICE_RETURN, idcw.returnBasis)

        assertFalse(bonus.supportsTotalReturnAnalytics)
        assertEquals(ReturnBasis.NAV_PRICE_RETURN, bonus.returnBasis)
    }

    @Test
    fun directRegularComparisonRefusesNonGrowthPlans() {
        val start = LocalDate.of(2019, 1, 1)
        val history = (0..72).map { month ->
            NavPoint(start.plusMonths(month.toLong()), 100.0 + month)
        }

        for (optionType in listOf("IDCW", "Bonus", "Other")) {
            val directViewed = FinanceMath.calculateDirectRegularComparison(
                directScheme = scheme("Growth", code = 2, plan = "Direct"),
                directHistory = history,
                regularScheme = scheme(optionType, code = 1, plan = "Regular"),
                regularHistory = history,
                isViewingDirect = true
            )
            assertAllComparisonMetricsNull(directViewed)

            val regularViewed = FinanceMath.calculateDirectRegularComparison(
                directScheme = scheme(optionType, code = 2, plan = "Direct"),
                directHistory = history,
                regularScheme = scheme("Growth", code = 1, plan = "Regular"),
                regularHistory = history,
                isViewingDirect = false
            )
            assertAllComparisonMetricsNull(regularViewed)
        }
    }

    @Test
    fun directRegularComparisonRefusesBothNonGrowthPlans() {
        val start = LocalDate.of(2019, 1, 1)
        val history = (0..72).map { month ->
            NavPoint(start.plusMonths(month.toLong()), 100.0 + month)
        }
        val both = FinanceMath.calculateDirectRegularComparison(
            directScheme = scheme("IDCW", code = 2, plan = "Direct"),
            directHistory = history,
            regularScheme = scheme("Bonus", code = 1, plan = "Regular"),
            regularHistory = history,
            isViewingDirect = true
        )
        assertAllComparisonMetricsNull(both)
    }

    @Test
    fun holdingKnownNonGrowthRequiresSchemeMetadata() {
        fun holding(optionType: String, dividend: Double = 0.0, bonus: Double = 0.0) =
            com.pankajanand.historicalmf.domain.HoldingSummary(
                schemeCode = 1,
                schemeName = "Test Fund",
                amc = "AMC",
                category = "Cat",
                unitsHeld = 10.0,
                avgBuyNav = 100.0,
                latestNav = 110.0,
                prevNav = 109.0,
                latestDate = "2025-01-01",
                investedValue = 1_000.0,
                currentValue = 1_100.0,
                unrealizedPnl = 100.0,
                unrealizedPnlPercent = 10.0,
                realizedPnl = 0.0,
                dayChangeValue = 10.0,
                xirrPercent = 10.0,
                optionType = optionType,
                dividendIncome = dividend,
                bonusUnits = bonus
            )

        assertEquals(false, holding("").isKnownNonGrowth)
        assertEquals(false, holding("Growth").isKnownNonGrowth)
        assertEquals(true, holding("IDCW").isKnownNonGrowth)
        assertEquals(true, holding("Bonus").isKnownNonGrowth)
        assertEquals(false, holding("IDCW").hasRecordedDistributions)
        assertEquals(true, holding("IDCW", dividend = 50.0).hasRecordedDistributions)
        assertEquals(true, holding("Bonus", bonus = 5.0).hasRecordedDistributions)
    }

    private fun assertAllComparisonMetricsNull(
        comparison: com.pankajanand.historicalmf.domain.DirectRegularComparison
    ) {
        assertNull(comparison.oneYearGapPct)
        assertNull(comparison.threeYearCagrGapPct)
        assertNull(comparison.fiveYearCagrGapPct)
        assertNull(comparison.fiveYearLumpsumExtraInr)
        assertNull(comparison.fiveYearSipExtraInr)
        assertNull(comparison.fiveYearLumpsumDirectValue)
        assertNull(comparison.fiveYearLumpsumRegularValue)
        assertNull(comparison.fiveYearSipDirectValue)
        assertNull(comparison.fiveYearSipRegularValue)
    }
}
