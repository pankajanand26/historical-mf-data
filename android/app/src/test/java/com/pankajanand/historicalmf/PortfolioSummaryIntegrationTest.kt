package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.buildPortfolioSummary
import com.pankajanand.historicalmf.domain.CashFlow
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PortfolioSummaryIntegrationTest {

    private val today = LocalDate.parse("2025-06-30")

    private fun tx(
        id: Long,
        txType: TxType,
        date: String,
        amount: Double,
        nav: Double,
        units: Double,
        schemeCode: Int = 100
    ) = PortfolioTransaction(
        id = id,
        schemeCode = schemeCode,
        schemeName = "Test Fund",
        txType = txType,
        date = LocalDate.parse(date),
        amount = amount,
        nav = nav,
        units = units
    )

    private val scheme = Scheme(
        schemeCode = 100,
        schemeName = "Test Flexi Cap Fund - Direct Plan - Growth",
        amc = "Test Mutual Fund",
        category = "Open Ended Schemes ( Equity Scheme - Flexi Cap Fund )",
        plan = "Direct",
        optionType = "Growth",
        latestNav = 120.0,
        latestDate = "2025-06-30",
        prevNav = 118.0
    )

    @Test
    fun summaryCombinesBuySellDividendAndBonusInOneHolding() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0),
            tx(2, TxType.BONUS, "2025-02-01", 0.0, 0.0, 20.0),
            tx(3, TxType.DIVIDEND, "2025-03-01", 500.0, 0.0, 0.0),
            tx(4, TxType.SELL, "2025-04-01", 6_000.0, 120.0, 50.0)
        )

        val summary = buildPortfolioSummary(transactions, { if (it == 100) scheme else null }, today)

        val holding = summary.holdings.single()
        val avgCost = 10_000.0 / 120.0
        assertEquals(70.0, holding.unitsHeld, 1e-9)
        assertEquals(avgCost, holding.avgBuyNav, 1e-9)
        assertEquals((120.0 - avgCost) * 50.0, holding.realizedPnl, 1e-6)
        assertEquals(70.0 * 120.0, holding.currentValue, 1e-6)
        assertEquals(70.0 * avgCost, holding.investedValue, 1e-6)
        assertEquals(70.0 * (120.0 - avgCost), holding.unrealizedPnl, 1e-6)
        assertEquals(70.0 * 2.0, holding.dayChangeValue, 1e-6)
        assertEquals(500.0, holding.dividendIncome, 1e-9)
        assertEquals(20.0, holding.bonusUnits, 1e-9)
        assertEquals("Growth", holding.optionType)

        assertEquals(holding.realizedPnl, summary.realizedPnl, 1e-6)
        assertEquals(500.0, summary.dividendIncome, 1e-9)
        assertEquals(20.0, summary.bonusUnits, 1e-9)
        assertEquals(holding.currentValue, summary.currentValue, 1e-6)
        assertEquals("Flexi Cap Fund", summary.categoryAllocation.single().label)
        assertEquals("Test", summary.amcAllocation.single().label)
        // XIRR must reflect the recorded dividend cash flow plus blended-cost sell and
        // terminal value on the scheme latest date (2025-06-30).
        val expectedXirr = FinanceMath.calculateXirr(
            listOf(
                CashFlow(LocalDate.parse("2025-01-01"), -10_000.0),
                CashFlow(LocalDate.parse("2025-03-01"), 500.0),
                CashFlow(LocalDate.parse("2025-04-01"), 6_000.0),
                CashFlow(LocalDate.parse("2025-06-30"), 70.0 * 120.0)
            )
        )
        assertNotNull(expectedXirr)
        assertNotNull(holding.xirrPercent)
        assertNotNull(summary.xirrPercent)
        assertEquals(expectedXirr!!, holding.xirrPercent!!, 1e-6)
        assertEquals(expectedXirr, summary.xirrPercent!!, 1e-6)
    }

    @Test
    fun missingSchemeMetadataFallsBackToLatestTradeNavNotTrailingDividendZero() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0, schemeCode = 999),
            tx(2, TxType.DIVIDEND, "2025-02-01", 500.0, 0.0, 0.0, schemeCode = 999),
            tx(3, TxType.BONUS, "2025-03-01", 0.0, 0.0, 20.0, schemeCode = 999)
        )

        val summary = buildPortfolioSummary(transactions, { null }, today)

        val holding = summary.holdings.single()
        assertEquals("Scheme #999", holding.schemeName)
        assertEquals("Other AMC", holding.amc)
        assertEquals("Other", holding.category)
        assertEquals(100.0, holding.latestNav, 1e-9)
        assertEquals(120.0, holding.unitsHeld, 1e-9)
        assertEquals(12_000.0, holding.currentValue, 1e-6)
        assertEquals(10_000.0, holding.investedValue, 1e-6)
        assertEquals(2_000.0, holding.unrealizedPnl, 1e-6)
        assertEquals(500.0, summary.dividendIncome, 1e-9)
        assertEquals(20.0, summary.bonusUnits, 1e-9)
        assertEquals("", holding.optionType)
        assertEquals(false, holding.isKnownNonGrowth)
    }

    @Test
    fun orphanDividendOnlyIsIgnoredInSummaryTotalsAndXirr() {
        val transactions = listOf(
            tx(1, TxType.DIVIDEND, "2025-03-01", 500.0, 0.0, 0.0)
        )

        val summary = buildPortfolioSummary(transactions, { null }, today)

        assertTrue(summary.holdings.isEmpty())
        assertEquals(0.0, summary.dividendIncome, 1e-9)
        assertEquals(0.0, summary.realizedPnl, 1e-9)
        assertEquals(0.0, summary.currentValue, 1e-9)
        assertNull(summary.xirrPercent)
    }

    @Test
    fun multipleHoldingsComputeAllocationPercentagesAndInvalidDateFallback() {
        val debtScheme = Scheme(
            schemeCode = 200,
            schemeName = "Test Liquid Fund - Direct Plan - Growth",
            amc = "Test Mutual Fund",
            category = "Open Ended Schemes ( Debt Scheme - Liquid Fund )",
            plan = "Direct",
            optionType = "Growth",
            latestNav = 60.0,
            latestDate = "not-a-date",
            prevNav = 59.0
        )
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0, schemeCode = 100),
            tx(2, TxType.BUY, "2025-02-01", 5_000.0, 50.0, 100.0, schemeCode = 200)
        )
        // Code 100 latest 120 -> 12,000 (2/3); code 200 latest 60 -> 6,000 (1/3).
        val schemes = mapOf(100 to scheme, 200 to debtScheme)
        val summary = buildPortfolioSummary(transactions, { schemes[it] }, today)

        assertEquals(2, summary.holdings.size)
        assertEquals(18_000.0, summary.currentValue, 1e-6)
        assertEquals(15_000.0, summary.totalInvested, 1e-6)
        assertEquals(3_000.0, summary.unrealizedPnl, 1e-6)

        val categories = summary.categoryAllocation.associateBy { it.label }
        assertEquals(12_000.0, categories.getValue("Flexi Cap Fund").value, 1e-6)
        assertEquals(200.0 / 3.0, categories.getValue("Flexi Cap Fund").percent, 1e-6)
        assertEquals(6_000.0, categories.getValue("Liquid Fund").value, 1e-6)
        assertEquals(100.0 / 3.0, categories.getValue("Liquid Fund").percent, 1e-6)
        assertEquals(100.0, summary.categoryAllocation.sumOf { it.percent }, 1e-6)
        assertEquals(100.0, summary.amcAllocation.single().percent, 1e-6)

        // Invalid latestDate falls back to `today` for the terminal XIRR flow.
        val debtHolding = summary.holdings.single { it.schemeCode == 200 }
        val expectedDebtXirr = FinanceMath.calculateXirr(
            listOf(
                CashFlow(LocalDate.parse("2025-02-01"), -5_000.0),
                CashFlow(today, 6_000.0)
            )
        )
        assertNotNull(expectedDebtXirr)
        assertNotNull(debtHolding.xirrPercent)
        assertEquals(expectedDebtXirr!!, debtHolding.xirrPercent!!, 1e-6)
    }

    @Test
    fun emptyTransactionsReturnDefaultSummary() {
        val summary = buildPortfolioSummary(emptyList(), { scheme }, today)
        assertEquals(0.0, summary.currentValue, 1e-9)
        assertTrue(summary.holdings.isEmpty())
        assertNull(summary.xirrPercent)
    }
}
