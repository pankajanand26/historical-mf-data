package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.buildPortfolioSummary
import com.pankajanand.historicalmf.domain.PortfolioSummary
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Total-return summary economics: total return = total P&L + recorded dividends, measured
 * against gross replay-eligible BUY contributions across ALL schemes (including fully
 * redeemed ones). Both accounting identities must hold in every scenario.
 */
class PortfolioTotalReturnTest {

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

    private fun scheme(code: Int = 100, latestNav: Double = 120.0) = Scheme(
        schemeCode = code,
        schemeName = "Test Flexi Cap Fund - Direct Plan - Growth",
        amc = "Test Mutual Fund",
        category = "Open Ended Schemes ( Equity Scheme - Flexi Cap Fund )",
        plan = "Direct",
        optionType = "Growth",
        latestNav = latestNav,
        latestDate = "2025-06-30",
        prevNav = latestNav
    )

    /** currentValue == netInvested + totalPnl and currentValue + dividends == netInvested + totalReturnAmount. */
    private fun assertIdentities(summary: PortfolioSummary) {
        assertEquals(
            "currentValue == netInvested + totalPnl",
            summary.currentValue,
            summary.netInvested + summary.totalPnl,
            1e-6
        )
        assertEquals(
            "currentValue + dividendIncome == netInvested + totalReturnAmount",
            summary.currentValue + summary.dividendIncome,
            summary.netInvested + summary.totalReturnAmount,
            1e-6
        )
    }

    @Test
    fun partialSellTotalReturnSplitsRealizedAndUnrealizedOverGrossBuys() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", 1_000.0, 10.0, 100.0),
            tx(2, TxType.SELL, "2025-02-01", 480.0, 12.0, 40.0)
        )
        val summary = buildPortfolioSummary(
            transactions,
            { if (it == 100) scheme(latestNav = 15.0) else null },
            today
        )

        assertEquals(60.0, summary.holdings.single().unitsHeld, 1e-9)
        assertEquals(900.0, summary.currentValue, 1e-6)
        assertEquals(80.0, summary.realizedPnl, 1e-6)
        assertEquals(300.0, summary.unrealizedPnl, 1e-6)
        assertEquals(380.0, summary.totalPnl, 1e-6)
        assertEquals(380.0, summary.totalReturnAmount, 1e-6)
        assertEquals(38.0, summary.totalReturnPercent!!, 1e-6)
        assertEquals(520.0, summary.netInvested, 1e-6)
        assertIdentities(summary)
    }

    @Test
    fun fullRedemptionTotalReturnWorksForProfitAndLoss() {
        val profit = buildPortfolioSummary(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 1_000.0, 10.0, 100.0),
                tx(2, TxType.SELL, "2025-02-01", 1_200.0, 12.0, 100.0)
            ),
            { if (it == 100) scheme(latestNav = 12.0) else null },
            today
        )
        assertEquals(0.0, profit.currentValue, 1e-6)
        assertTrue(profit.holdings.isEmpty())
        assertEquals(200.0, profit.realizedPnl, 1e-6)
        assertEquals(200.0, profit.totalPnl, 1e-6)
        assertEquals(200.0, profit.totalReturnAmount, 1e-6)
        assertEquals(20.0, profit.totalReturnPercent!!, 1e-6)
        assertEquals(-200.0, profit.netInvested, 1e-6)
        assertIdentities(profit)

        val loss = buildPortfolioSummary(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 1_000.0, 10.0, 100.0),
                tx(2, TxType.SELL, "2025-02-01", 800.0, 8.0, 100.0)
            ),
            { if (it == 100) scheme(latestNav = 8.0) else null },
            today
        )
        assertEquals(0.0, loss.currentValue, 1e-6)
        assertTrue(loss.holdings.isEmpty())
        assertEquals(-200.0, loss.realizedPnl, 1e-6)
        assertEquals(-200.0, loss.totalPnl, 1e-6)
        assertEquals(-200.0, loss.totalReturnAmount, 1e-6)
        assertEquals(-20.0, loss.totalReturnPercent!!, 1e-6)
        assertEquals(200.0, loss.netInvested, 1e-6)
        assertIdentities(loss)
    }

    @Test
    fun dividendAfterFullRedemptionIsIncludedInTotalReturn() {
        val summary = buildPortfolioSummary(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 1_000.0, 10.0, 100.0),
                tx(2, TxType.SELL, "2025-02-01", 1_200.0, 12.0, 100.0),
                tx(3, TxType.DIVIDEND, "2025-03-01", 50.0, 0.0, 0.0)
            ),
            { if (it == 100) scheme(latestNav = 12.0) else null },
            today
        )

        assertEquals(200.0, summary.totalPnl, 1e-6)
        assertEquals(50.0, summary.dividendIncome, 1e-6)
        assertEquals(250.0, summary.totalReturnAmount, 1e-6)
        assertEquals(25.0, summary.totalReturnPercent!!, 1e-6)
        // currentValue (0) + dividendIncome (50) == netInvested (-200) + totalReturnAmount (250).
        assertIdentities(summary)
    }

    @Test
    fun zeroBuyContributionsLeavePercentNull() {
        // An ignored orphan dividend produces an all-zero summary with no percent.
        val orphanDividend = buildPortfolioSummary(
            listOf(tx(1, TxType.DIVIDEND, "2025-03-01", 50.0, 0.0, 0.0)),
            { null },
            today
        )
        assertNull(orphanDividend.totalReturnPercent)
        assertEquals(0.0, orphanDividend.totalReturnAmount, 1e-9)
        assertEquals(0.0, orphanDividend.dividendIncome, 1e-9)
        assertTrue(orphanDividend.holdings.isEmpty())

        // An empty transaction list returns the all-default summary.
        val empty = buildPortfolioSummary(emptyList(), { scheme() }, today)
        assertEquals(PortfolioSummary(), empty)
        assertNull(empty.totalReturnPercent)
        assertEquals(0.0, empty.totalReturnAmount, 1e-9)
    }

    @Test
    fun bonusUnitsAddUnrealizedTotalReturnWithoutCashCost() {
        val summary = buildPortfolioSummary(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 1_000.0, 10.0, 100.0),
                tx(2, TxType.BONUS, "2025-02-01", 0.0, 0.0, 20.0)
            ),
            { if (it == 100) scheme(latestNav = 12.0) else null },
            today
        )

        assertEquals(120.0, summary.holdings.single().unitsHeld, 1e-9)
        assertEquals(1_440.0, summary.currentValue, 1e-6)
        assertEquals(440.0, summary.totalPnl, 1e-6)
        assertEquals(440.0, summary.totalReturnAmount, 1e-6)
        assertEquals(44.0, summary.totalReturnPercent!!, 1e-6)
        assertEquals(0.0, summary.dividendIncome, 1e-9)
        assertIdentities(summary)
    }

    @Test
    fun driftedLegacyAmountsUseCanonicalCostsForTotalReturn() {
        val summary = buildPortfolioSummary(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 999.0, 100.0, 10.0), // canonical 1000
                tx(2, TxType.SELL, "2025-02-01", 1.0, 120.0, 5.0)  // canonical 600
            ),
            { if (it == 100) scheme(latestNav = 130.0) else null },
            today
        )

        assertEquals(650.0, summary.currentValue, 1e-6)
        assertEquals(100.0, summary.realizedPnl, 1e-6)
        assertEquals(150.0, summary.unrealizedPnl, 1e-6)
        assertEquals(250.0, summary.totalPnl, 1e-6)
        assertEquals(250.0, summary.totalReturnAmount, 1e-6)
        assertEquals(400.0, summary.netInvested, 1e-6)
        assertEquals(25.0, summary.totalReturnPercent!!, 1e-6)
        assertIdentities(summary)
    }

    @Test
    fun grossBuyDenominatorIncludesFullyRedeemedSchemes() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", 1_000.0, 10.0, 100.0, schemeCode = 100),
            tx(2, TxType.SELL, "2025-02-01", 1_000.0, 10.0, 100.0, schemeCode = 100),
            tx(3, TxType.BUY, "2025-03-01", 500.0, 10.0, 50.0, schemeCode = 200)
        )
        val summary = buildPortfolioSummary(
            transactions,
            { code -> if (code == 200) scheme(code = 200, latestNav = 12.0) else null },
            today
        )

        // Redeemed scheme contributes 1000 gross with zero return; held scheme 500.
        assertEquals(600.0, summary.currentValue, 1e-6)
        assertEquals(100.0, summary.totalPnl, 1e-6)
        assertEquals(100.0, summary.totalReturnAmount, 1e-6)
        assertEquals(100.0 / 1500.0 * 100.0, summary.totalReturnPercent!!, 1e-6)
        assertEquals(500.0, summary.netInvested, 1e-6)
        assertIdentities(summary)
    }

    @Test
    fun dustWriteOffCarriesItsCostIntoNegativeTotalReturn() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", 150.0, 1e8, 1.5e-6),
            tx(2, TxType.SELL, "2025-02-01", 140.0, 1e8, 1.4e-6)
        )
        val summary = buildPortfolioSummary(transactions, { null }, today)

        assertTrue(summary.holdings.isEmpty())
        assertEquals(0.0, summary.currentValue, 1e-9)
        assertEquals(-10.0, summary.realizedPnl, 1e-6)
        assertEquals(10.0, summary.netInvested, 1e-6)
        assertEquals(-10.0, summary.totalPnl, 1e-6)
        assertEquals(-10.0, summary.totalReturnAmount, 1e-6)
        assertEquals(-10.0 / 150.0 * 100.0, summary.totalReturnPercent!!, 1e-6)
        assertIdentities(summary)
    }

    @Test
    fun oversellClampedDustIsBreakEvenTotalReturn() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", 150.0, 1e8, 1.5e-6),
            tx(2, TxType.SELL, "2025-02-01", 200.0, 1e8, 2.0e-6)
        )
        val summary = buildPortfolioSummary(transactions, { null }, today)

        assertTrue(summary.holdings.isEmpty())
        assertEquals(0.0, summary.currentValue, 1e-9)
        assertEquals(0.0, summary.realizedPnl, 1e-6)
        assertEquals(0.0, summary.netInvested, 1e-6)
        assertEquals(0.0, summary.totalReturnAmount, 1e-6)
        assertNotNull(summary.totalReturnPercent)
        assertEquals(0.0, summary.totalReturnPercent!!, 1e-9)
        assertIdentities(summary)
    }

    @Test
    fun subEpsilonGenuineBuyKeepsHoldingAndTotalReturnIdentity() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", 5e-5, 100.0, 5e-7)
        )
        val summary = buildPortfolioSummary(
            transactions,
            { if (it == 100) scheme(latestNav = 120.0) else null },
            today
        )

        assertEquals(5e-7, summary.holdings.single().unitsHeld, 0.0)
        assertEquals(5e-5, summary.totalInvested, 1e-9)
        assertEquals(6e-5, summary.currentValue, 1e-9)
        assertEquals(1e-5, summary.unrealizedPnl, 1e-9)
        assertEquals(1e-5, summary.totalPnl, 1e-9)
        assertEquals(5e-5, summary.netInvested, 1e-9)
        assertEquals(1e-5, summary.totalReturnAmount, 1e-9)
        assertEquals(20.0, summary.totalReturnPercent!!, 1e-6)
        assertIdentities(summary)
    }

    @Test
    fun rebuyAfterDustWriteOffKeepsSummaryIdentities() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", 150.0, 1e8, 1.5e-6),
            tx(2, TxType.SELL, "2025-02-01", 140.0, 1e8, 1.4e-6),
            tx(3, TxType.BUY, "2025-03-01", 100.0, 200.0, 0.5)
        )
        val summary = buildPortfolioSummary(
            transactions,
            { if (it == 100) scheme(latestNav = 200.0) else null },
            today
        )

        assertEquals(0.5, summary.holdings.single().unitsHeld, 1e-9)
        assertEquals(100.0, summary.currentValue, 1e-6)
        assertEquals(-10.0, summary.realizedPnl, 1e-6)
        assertEquals(0.0, summary.unrealizedPnl, 1e-6)
        assertEquals(-10.0, summary.totalPnl, 1e-6)
        assertEquals(-10.0, summary.totalReturnAmount, 1e-6)
        assertEquals(110.0, summary.netInvested, 1e-6)
        // Gross denominator includes both BUYs: 150 + 100 = 250.
        assertEquals(-10.0 / 250.0 * 100.0, summary.totalReturnPercent!!, 1e-6)
        assertIdentities(summary)
    }
}
