package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.CashFlow
import com.pankajanand.historicalmf.domain.PortfolioMath
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PortfolioMathTest {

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

    @Test
    fun sellBeforeAnyBuyProducesNoCashFlowOrRealizedPnl() {
        val sellOnly = listOf(
            tx(1, TxType.SELL, "2025-01-01", amount = 5000.0, nav = 100.0, units = 50.0)
        )

        val performance = PortfolioMath.computeSchemePerformance(sellOnly)

        assertEquals(0.0, performance.unitsHeld, 1e-9)
        assertEquals(0.0, performance.avgCostNav, 1e-9)
        assertEquals(0.0, performance.realizedPnl, 1e-9)
        assertEquals(emptyList<CashFlow>(), performance.cashFlows)
    }

    @Test
    fun sellBeforeBuyIsIgnoredWhileLaterBuyStillRecords() {
        val transactions = listOf(
            tx(1, TxType.SELL, "2025-01-01", amount = 5000.0, nav = 100.0, units = 50.0),
            tx(2, TxType.BUY, "2025-01-02", amount = 1000.0, nav = 50.0, units = 20.0)
        )

        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(20.0, performance.unitsHeld, 1e-9)
        assertEquals(50.0, performance.avgCostNav, 1e-9)
        assertEquals(0.0, performance.realizedPnl, 1e-9)
        assertEquals(
            listOf(CashFlow(LocalDate.parse("2025-01-02"), -1000.0)),
            performance.cashFlows
        )
    }

    @Test
    fun oversellUsesClampedUnitsForBothRealizedPnlAndCashFlow() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 10_000.0, nav = 100.0, units = 100.0),
            tx(2, TxType.SELL, "2025-02-01", amount = 18_000.0, nav = 120.0, units = 150.0)
        )

        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(0.0, performance.unitsHeld, 1e-9)
        assertEquals(0.0, performance.avgCostNav, 1e-9)
        assertEquals(2_000.0, performance.realizedPnl, 1e-9)
        assertEquals(
            listOf(
                CashFlow(LocalDate.parse("2025-01-01"), -10_000.0),
                // Only the 100 held units are sold: 100 * 120 = 12,000, not the 18,000 amount entered.
                CashFlow(LocalDate.parse("2025-02-01"), 12_000.0)
            ),
            performance.cashFlows
        )
    }

    @Test
    fun validPartialSellReducesUnitsAndRecordsProceeds() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 10_000.0, nav = 100.0, units = 100.0),
            tx(2, TxType.SELL, "2025-06-01", amount = 6_000.0, nav = 150.0, units = 40.0)
        )

        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(60.0, performance.unitsHeld, 1e-9)
        assertEquals(100.0, performance.avgCostNav, 1e-9)
        assertEquals(2_000.0, performance.realizedPnl, 1e-9)
        assertEquals(
            listOf(
                CashFlow(LocalDate.parse("2025-01-01"), -10_000.0),
                CashFlow(LocalDate.parse("2025-06-01"), 6_000.0)
            ),
            performance.cashFlows
        )
    }

    @Test
    fun sameDaySellBeforeBuyIdIsIgnoredBecauseIdOrdersExecution() {
        val transactions = listOf(
            tx(2, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = 10.0),
            tx(1, TxType.SELL, "2025-01-01", amount = 5_000.0, nav = 100.0, units = 50.0)
        )

        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(10.0, performance.unitsHeld, 1e-9)
        assertEquals(100.0, performance.avgCostNav, 1e-9)
        assertEquals(0.0, performance.realizedPnl, 1e-9)
        assertEquals(
            listOf(CashFlow(LocalDate.parse("2025-01-01"), -1_000.0)),
            performance.cashFlows
        )
    }

    @Test
    fun validateSellRejectsSellBeforeAnyBuyAndOversell() {
        val existing = listOf(
            tx(1, TxType.BUY, "2025-01-10", amount = 1_000.0, nav = 50.0, units = 20.0)
        )

        assertEquals(
            PortfolioMath.SellValidation.NoUnitsHeld,
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-09"), 5.0)
        )
        assertEquals(
            PortfolioMath.SellValidation.InsufficientUnits(20.0),
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-10"), 25.0)
        )
        assertEquals(
            PortfolioMath.SellValidation.Valid,
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-10"), 20.0)
        )
    }

    @Test
    fun validateSellUsesUnitsHeldAtTransactionDate() {
        val existing = listOf(
            tx(1, TxType.BUY, "2025-01-10", amount = 1_000.0, nav = 50.0, units = 20.0),
            tx(2, TxType.SELL, "2025-02-01", amount = 800.0, nav = 80.0, units = 10.0)
        )

        // Before the February sell, all 20 units are still held, but selling more than 10
        // backdated units would leave too few units for the February sell.
        assertEquals(
            PortfolioMath.SellValidation.Valid,
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-15"), 10.0)
        )
        assertEquals(
            PortfolioMath.SellValidation.InvalidatesLaterSell(
                sellDate = LocalDate.parse("2025-02-01"),
                sellUnits = 10.0,
                unitsHeld = 9.0
            ),
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-15"), 11.0)
        )
        assertEquals(
            PortfolioMath.SellValidation.InvalidatesLaterSell(
                sellDate = LocalDate.parse("2025-02-01"),
                sellUnits = 10.0,
                unitsHeld = 0.0
            ),
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-15"), 20.0)
        )
        assertEquals(
            PortfolioMath.SellValidation.InsufficientUnits(20.0),
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-15"), 21.0)
        )
        // After the February sell, only 10 units remain.
        assertEquals(
            PortfolioMath.SellValidation.Valid,
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-02-15"), 10.0)
        )
        assertEquals(
            PortfolioMath.SellValidation.InsufficientUnits(10.0),
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-02-15"), 11.0)
        )
    }

    @Test
    fun validateSellRejectsBackdatedSellThatInvalidatesLaterSell() {
        val existing = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 15_000.0, nav = 100.0, units = 150.0),
            tx(2, TxType.SELL, "2025-02-01", amount = 12_000.0, nav = 120.0, units = 100.0)
        )

        // Selling 50 backdated units still leaves the 100 units needed by the February sell.
        assertEquals(
            PortfolioMath.SellValidation.Valid,
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-15"), 50.0)
        )
        assertEquals(
            PortfolioMath.SellValidation.InvalidatesLaterSell(
                sellDate = LocalDate.parse("2025-02-01"),
                sellUnits = 100.0,
                unitsHeld = 90.0
            ),
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-15"), 60.0)
        )
    }

    @Test
    fun findOversoldSellsDetectsLegacyInvalidSellsOnly() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0),
            tx(2, TxType.SELL, "2025-02-01", 15_000.0, 120.0, 125.0),
            tx(3, TxType.BUY, "2025-03-01", 2_000.0, 100.0, 20.0),
            tx(4, TxType.SELL, "2025-04-01", 1_000.0, 100.0, 10.0)
        )

        assertEquals(
            listOf(2L),
            PortfolioMath.findOversoldSells(transactions, 100).map { it.id }
        )
        assertEquals(
            emptyList<PortfolioTransaction>(),
            PortfolioMath.findOversoldSells(transactions, 200)
        )
    }

    @Test
    fun validateSellIgnoresHoldingsInOtherSchemes() {
        val existing = listOf(
            tx(1, TxType.BUY, "2025-01-10", amount = 1_000.0, nav = 50.0, units = 20.0, schemeCode = 100)
        )

        assertEquals(
            PortfolioMath.SellValidation.NoUnitsHeld,
            PortfolioMath.validateSell(existing, 200, LocalDate.parse("2025-01-10"), 5.0)
        )
    }

    @Test
    fun emptyTransactionsProduceZeroPerformance() {
        val performance = PortfolioMath.computeSchemePerformance(emptyList())

        assertEquals(0.0, performance.unitsHeld, 1e-9)
        assertEquals(0.0, performance.avgCostNav, 1e-9)
        assertEquals(0.0, performance.realizedPnl, 1e-9)
        assertEquals(emptyList<CashFlow>(), performance.cashFlows)
    }

    @Test
    fun sellOutThenRebuyResetsAverageCost() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 10_000.0, nav = 100.0, units = 100.0),
            tx(2, TxType.SELL, "2025-02-01", amount = 12_000.0, nav = 120.0, units = 100.0),
            tx(3, TxType.BUY, "2025-03-01", amount = 10_000.0, nav = 200.0, units = 50.0)
        )

        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(50.0, performance.unitsHeld, 1e-9)
        assertEquals(200.0, performance.avgCostNav, 1e-9)
        assertEquals(2_000.0, performance.realizedPnl, 1e-9)
        assertEquals(
            listOf(
                CashFlow(LocalDate.parse("2025-01-01"), -10_000.0),
                CashFlow(LocalDate.parse("2025-02-01"), 12_000.0),
                CashFlow(LocalDate.parse("2025-03-01"), -10_000.0)
            ),
            performance.cashFlows
        )
    }

    @Test
    fun tinySellWhileUnitsHeldIsApplied() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 10_000.0, nav = 100.0, units = 100.0),
            tx(2, TxType.SELL, "2025-02-01", amount = 0.00006, nav = 120.0, units = 5e-7)
        )

        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(100.0 - 5e-7, performance.unitsHeld, 1e-9)
        assertEquals(1e-5, performance.realizedPnl, 1e-9)
        assertEquals(2, performance.cashFlows.size)
        assertEquals(6e-5, performance.cashFlows.last().amount, 1e-9)
    }

    @Test
    fun sellWithDustUnitsHeldIsIgnored() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 0.00005, nav = 100.0, units = 5e-7),
            tx(2, TxType.SELL, "2025-02-01", amount = 0.00006, nav = 120.0, units = 5e-7)
        )

        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(0.0, performance.realizedPnl, 1e-9)
        assertEquals(1, performance.cashFlows.size)
        assertEquals(-0.00005, performance.cashFlows.single().amount, 1e-9)
    }

    @Test
    fun validateSellAllowsSameDateSellAfterExistingBuy() {
        val existing = listOf(
            tx(1, TxType.BUY, "2025-01-10", amount = 1_000.0, nav = 50.0, units = 20.0)
        )

        assertEquals(
            PortfolioMath.SellValidation.Valid,
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-10"), 20.0)
        )
        assertEquals(
            PortfolioMath.SellValidation.InsufficientUnits(20.0),
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-10"), 21.0)
        )
    }

    @Test
    fun validateSellAcceptsEpsilonTolerance() {
        val existing = listOf(
            tx(1, TxType.BUY, "2025-01-10", amount = 1_000.0, nav = 50.0, units = 20.0)
        )

        assertEquals(
            PortfolioMath.SellValidation.Valid,
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-10"), 20.0 + 5e-7)
        )
        assertEquals(
            PortfolioMath.SellValidation.InsufficientUnits(20.0),
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-10"), 20.0 + 2e-6)
        )
    }

    @Test
    fun validateSellDoesNotBlamePreexistingLegacyOversell() {
        val existing = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = 10.0),
            tx(2, TxType.SELL, "2025-02-01", amount = 6_000.0, nav = 120.0, units = 50.0),
            tx(3, TxType.BUY, "2025-03-01", amount = 10_000.0, nav = 100.0, units = 100.0),
            tx(4, TxType.SELL, "2025-04-01", amount = 5_000.0, nav = 100.0, units = 50.0)
        )

        assertEquals(
            PortfolioMath.SellValidation.Valid,
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-15"), 5.0)
        )
    }

    @Test
    fun validateSellAfterLegacyOversellSeesZeroUnits() {
        val existing = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 10_000.0, nav = 100.0, units = 100.0),
            tx(2, TxType.SELL, "2025-02-01", amount = 18_000.0, nav = 120.0, units = 150.0)
        )

        assertEquals(
            PortfolioMath.SellValidation.NoUnitsHeld,
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-03-01"), 1.0)
        )
    }

    @Test
    fun findOversoldSellsRespectsSameDateIdOrdering() {
        val transactions = listOf(
            tx(2, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = 10.0),
            tx(1, TxType.SELL, "2025-01-01", amount = 5_000.0, nav = 100.0, units = 50.0),
            tx(3, TxType.SELL, "2025-01-01", amount = 1_000.0, nav = 100.0, units = 10.0)
        )

        assertEquals(
            listOf(1L),
            PortfolioMath.findOversoldSells(transactions, 100).map { it.id }
        )
    }

    @Test
    fun validateSellRejectsNonFiniteOrNonPositiveUnits() {
        val existing = listOf(
            tx(1, TxType.BUY, "2025-01-10", amount = 1_000.0, nav = 50.0, units = 20.0)
        )

        for (units in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.0, -5.0)) {
            assertEquals(
                PortfolioMath.SellValidation.InvalidUnits,
                PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-10"), units)
            )
        }
    }

    @Test
    fun dividendAddsIncomeAndCashFlowWithoutChangingUnitsOrCost() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 10_000.0, nav = 100.0, units = 100.0),
            tx(2, TxType.DIVIDEND, "2025-06-01", amount = 500.0, nav = 0.0, units = 0.0)
        )

        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(100.0, performance.unitsHeld, 1e-9)
        assertEquals(100.0, performance.avgCostNav, 1e-9)
        assertEquals(0.0, performance.realizedPnl, 1e-9)
        assertEquals(500.0, performance.dividendIncome, 1e-9)
        assertEquals(
            listOf(
                CashFlow(LocalDate.parse("2025-01-01"), -10_000.0),
                CashFlow(LocalDate.parse("2025-06-01"), 500.0)
            ),
            performance.cashFlows
        )
    }

    @Test
    fun bonusUnitsLowerAverageCostWithoutCreatingCashFlow() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 10_000.0, nav = 100.0, units = 100.0),
            tx(2, TxType.BONUS, "2025-02-01", amount = 0.0, nav = 0.0, units = 50.0)
        )

        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(150.0, performance.unitsHeld, 1e-9)
        assertEquals(10_000.0 / 150.0, performance.avgCostNav, 1e-9)
        assertEquals(0.0, performance.realizedPnl, 1e-9)
        assertEquals(0.0, performance.dividendIncome, 1e-9)
        assertEquals(
            listOf(CashFlow(LocalDate.parse("2025-01-01"), -10_000.0)),
            performance.cashFlows
        )
    }

    @Test
    fun sellingBonusUnitsUsesBlendedAverageCost() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 10_000.0, nav = 100.0, units = 100.0),
            tx(2, TxType.BONUS, "2025-02-01", amount = 0.0, nav = 0.0, units = 50.0),
            tx(3, TxType.SELL, "2025-03-01", amount = 6_000.0, nav = 100.0, units = 60.0)
        )

        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(90.0, performance.unitsHeld, 1e-9)
        assertEquals(10_000.0 / 150.0, performance.avgCostNav, 1e-9)
        assertEquals(2_000.0, performance.realizedPnl, 1e-9)
        assertEquals(
            listOf(
                CashFlow(LocalDate.parse("2025-01-01"), -10_000.0),
                CashFlow(LocalDate.parse("2025-03-01"), 6_000.0)
            ),
            performance.cashFlows
        )
    }

    @Test
    fun bonusUnitsAreAvailableToLaterSellValidationAndDividendsAreNotUnits() {
        val existing = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = 10.0),
            tx(2, TxType.BONUS, "2025-01-05", amount = 0.0, nav = 0.0, units = 10.0),
            tx(3, TxType.DIVIDEND, "2025-01-06", amount = 50.0, nav = 0.0, units = 0.0)
        )

        assertEquals(
            PortfolioMath.SellValidation.Valid,
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-02-01"), 20.0)
        )
        assertEquals(
            PortfolioMath.SellValidation.InsufficientUnits(20.0),
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-02-01"), 21.0)
        )
    }

    @Test
    fun validateSellReplayAccountsForLaterBonusAndDividendTransactions() {
        val existing = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = 10.0),
            tx(2, TxType.BONUS, "2025-01-20", amount = 0.0, nav = 0.0, units = 10.0),
            tx(3, TxType.DIVIDEND, "2025-01-25", amount = 100.0, nav = 0.0, units = 0.0),
            tx(4, TxType.SELL, "2025-02-01", amount = 1_800.0, nav = 120.0, units = 15.0)
        )

        assertEquals(
            PortfolioMath.SellValidation.Valid,
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-10"), 5.0)
        )
    }

    @Test
    fun findOversoldSellsIncludesBonusUnitsAndIgnoresDividends() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = 10.0),
            tx(2, TxType.BONUS, "2025-01-02", amount = 0.0, nav = 0.0, units = 10.0),
            tx(3, TxType.DIVIDEND, "2025-01-03", amount = 50.0, nav = 0.0, units = 0.0),
            tx(4, TxType.SELL, "2025-02-01", amount = 1_800.0, nav = 120.0, units = 20.0),
            tx(5, TxType.SELL, "2025-03-01", amount = 100.0, nav = 100.0, units = 1.0)
        )

        assertEquals(
            listOf(5L),
            PortfolioMath.findOversoldSells(transactions, 100).map { it.id }
        )
        assertEquals(
            emptyList<PortfolioTransaction>(),
            PortfolioMath.findOversoldSells(transactions, 200)
        )
    }

    @Test
    fun unitsHeldOnDateReplaysBuysBonusesSellsAndIgnoresDividends() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = 10.0),
            tx(2, TxType.DIVIDEND, "2025-01-05", amount = 50.0, nav = 0.0, units = 0.0),
            tx(3, TxType.BONUS, "2025-01-10", amount = 0.0, nav = 0.0, units = 5.0),
            tx(4, TxType.SELL, "2025-02-01", amount = 1_500.0, nav = 100.0, units = 15.0)
        )

        assertEquals(10.0, PortfolioMath.unitsHeldOnDate(transactions, 100, LocalDate.parse("2025-01-05")), 1e-9)
        assertEquals(15.0, PortfolioMath.unitsHeldOnDate(transactions, 100, LocalDate.parse("2025-01-15")), 1e-9)
        assertEquals(0.0, PortfolioMath.unitsHeldOnDate(transactions, 100, LocalDate.parse("2025-02-01")), 1e-9)
        assertEquals(0.0, PortfolioMath.unitsHeldOnDate(transactions, 200, LocalDate.parse("2025-01-15")), 1e-9)
    }

    @Test
    fun hasHeldUnitsOnOrBeforeRequiresPriorBuyOnlyInSameScheme() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = 10.0, schemeCode = 100),
            tx(2, TxType.SELL, "2025-02-01", amount = 1_500.0, nav = 150.0, units = 10.0, schemeCode = 100)
        )

        assertEquals(false, PortfolioMath.hasHeldUnitsOnOrBefore(transactions, 100, LocalDate.parse("2024-12-31")))
        assertEquals(true, PortfolioMath.hasHeldUnitsOnOrBefore(transactions, 100, LocalDate.parse("2025-01-01")))
        // Still true after full redemption because a payout can follow the record date.
        assertEquals(true, PortfolioMath.hasHeldUnitsOnOrBefore(transactions, 100, LocalDate.parse("2025-03-01")))
        assertEquals(false, PortfolioMath.hasHeldUnitsOnOrBefore(transactions, 200, LocalDate.parse("2025-03-01")))
    }

    @Test
    fun dividendBeforeAnyBuyIsIgnoredInReplay() {
        val transactions = listOf(
            tx(1, TxType.DIVIDEND, "2025-01-01", amount = 500.0, nav = 0.0, units = 0.0),
            tx(2, TxType.BUY, "2025-02-01", amount = 10_000.0, nav = 100.0, units = 100.0),
            tx(3, TxType.DIVIDEND, "2025-03-01", amount = 200.0, nav = 0.0, units = 0.0)
        )

        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(100.0, performance.unitsHeld, 1e-9)
        assertEquals(200.0, performance.dividendIncome, 1e-9)
        assertEquals(
            listOf(
                CashFlow(LocalDate.parse("2025-02-01"), -10_000.0),
                CashFlow(LocalDate.parse("2025-03-01"), 200.0)
            ),
            performance.cashFlows
        )
    }

    @Test
    fun dividendAfterFullRedemptionStillCountsWhenBuyWasRecordedEarlier() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 10_000.0, nav = 100.0, units = 100.0),
            tx(2, TxType.SELL, "2025-02-01", amount = 12_000.0, nav = 120.0, units = 100.0),
            tx(3, TxType.DIVIDEND, "2025-03-01", amount = 300.0, nav = 0.0, units = 0.0)
        )

        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(0.0, performance.unitsHeld, 1e-9)
        assertEquals(300.0, performance.dividendIncome, 1e-9)
        assertEquals(CashFlow(LocalDate.parse("2025-03-01"), 300.0), performance.cashFlows.last())
    }

    @Test
    fun buyCostAndCashFlowUseUnitsTimesNavNotMismatchedAmount() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 30.0, units = 33.3333)
        )

        val performance = PortfolioMath.computeSchemePerformance(transactions)
        val canonical = 33.3333 * 30.0

        assertEquals(30.0, performance.avgCostNav, 1e-9)
        assertEquals(33.3333, performance.unitsHeld, 1e-9)
        assertEquals(canonical, performance.netInvested, 1e-9)
        assertEquals(
            listOf(CashFlow(LocalDate.parse("2025-01-01"), -canonical)),
            performance.cashFlows
        )
    }

    @Test
    fun canonicalTradeAmountAppliesOnlyToBuyAndSell() {
        val buy = tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 30.0, units = 33.3333)
        val sell = tx(2, TxType.SELL, "2025-02-01", amount = 6_100.0, nav = 120.0, units = 50.0)
        val dividend = tx(3, TxType.DIVIDEND, "2025-03-01", amount = 500.0, nav = 0.0, units = 0.0)
        val bonus = tx(4, TxType.BONUS, "2025-04-01", amount = 0.0, nav = 0.0, units = 25.0)

        assertEquals(33.3333 * 30.0, PortfolioMath.canonicalTradeAmount(buy), 1e-9)
        assertEquals(6_000.0, PortfolioMath.canonicalTradeAmount(sell), 1e-9)
        assertEquals(500.0, PortfolioMath.canonicalTradeAmount(dividend), 1e-9)
        assertEquals(0.0, PortfolioMath.canonicalTradeAmount(bonus), 1e-9)
        // Degenerate trade falls back to stored amount rather than becoming zero/NaN.
        val degenerate = tx(5, TxType.BUY, "2025-05-01", amount = 500.0, nav = 0.0, units = 10.0)
        assertEquals(500.0, PortfolioMath.canonicalTradeAmount(degenerate), 1e-9)
    }

    @Test
    fun latestTradeNavIgnoresTrailingDividendAndBonusRows() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 10_000.0, nav = 100.0, units = 100.0),
            tx(2, TxType.SELL, "2025-03-01", amount = 6_000.0, nav = 120.0, units = 50.0),
            tx(3, TxType.DIVIDEND, "2025-04-01", amount = 500.0, nav = 0.0, units = 0.0),
            tx(4, TxType.BONUS, "2025-05-01", amount = 0.0, nav = 0.0, units = 10.0)
        )

        assertEquals(120.0, PortfolioMath.latestTradeNav(transactions) ?: 0.0, 1e-9)
        assertEquals(null, PortfolioMath.latestTradeNav(emptyList()))
        assertEquals(
            null,
            PortfolioMath.latestTradeNav(
                listOf(tx(1, TxType.DIVIDEND, "2025-04-01", amount = 500.0, nav = 0.0, units = 0.0))
            )
        )
    }

    @Test
    fun replayEligibleBuyAmountRequiresPositiveUnitsAndFinitePositiveCanonicalAmount() {
        assertEquals(
            1_000.0,
            PortfolioMath.replayEligibleBuyAmount(tx(1, TxType.BUY, "2025-01-01", 1_000.0, 100.0, 10.0))!!,
            1e-9
        )
        // Positive units + zero NAV + positive stored fallback amount IS eligible.
        assertEquals(
            2_500.0,
            PortfolioMath.replayEligibleBuyAmount(tx(2, TxType.BUY, "2025-01-01", 2_500.0, 0.0, 25.0))!!,
            1e-9
        )
        // Degenerate units, or a canonical amount that is unusable with no usable
        // fallback, are not replay-eligible.
        for (row in listOf(
            tx(3, TxType.BUY, "2025-01-01", 1_000.0, 100.0, 0.0),
            tx(4, TxType.BUY, "2025-01-01", 1_000.0, 100.0, -10.0),
            tx(5, TxType.BUY, "2025-01-01", 1_000.0, 100.0, Double.NaN),
            tx(6, TxType.BUY, "2025-01-01", 1_000.0, 100.0, Double.POSITIVE_INFINITY),
            tx(7, TxType.BUY, "2025-01-01", Double.NaN, 0.0, 50.0),
            tx(8, TxType.BUY, "2025-01-01", -5.0, 0.0, 50.0)
        )) {
            assertNull(PortfolioMath.replayEligibleBuyAmount(row))
        }
        // Only BUYs are eligible; other types always return null.
        assertNull(PortfolioMath.replayEligibleBuyAmount(tx(9, TxType.SELL, "2025-01-01", 1_000.0, 100.0, 10.0)))
        assertNull(PortfolioMath.replayEligibleBuyAmount(tx(10, TxType.DIVIDEND, "2025-01-01", 500.0, 0.0, 0.0)))
        assertNull(PortfolioMath.replayEligibleBuyAmount(tx(11, TxType.BONUS, "2025-01-01", 0.0, 0.0, 5.0)))
    }

    @Test
    fun degenerateBuyIsFullyQuarantinedFromReplay() {
        for (units in listOf(0.0, -5.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            val transactions = listOf(
                tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = units),
                tx(2, TxType.DIVIDEND, "2025-02-01", amount = 500.0, nav = 0.0, units = 0.0)
            )
            val performance = PortfolioMath.computeSchemePerformance(transactions)

            assertEquals(0.0, performance.unitsHeld, 1e-9)
            assertEquals(0.0, performance.avgCostNav, 1e-9)
            assertEquals(0.0, performance.netInvested, 1e-9)
            assertEquals(0.0, performance.grossBuyAmount, 1e-9)
            // seenBuy stayed false, so the payout has no holding behind it.
            assertEquals(0.0, performance.dividendIncome, 1e-9)
            assertEquals(emptyList<CashFlow>(), performance.cashFlows)
        }
    }

    @Test
    fun positiveUnitsWithInvalidNavReplaysStoredFallbackAmount() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 2_500.0, nav = 0.0, units = 25.0)
        )
        val performance = PortfolioMath.computeSchemePerformance(transactions)

        // units * nav is zero, so the legacy stored amount is the canonical amount and
        // the BUY replays into units, cost, net invested, cash flow and gross.
        assertEquals(25.0, performance.unitsHeld, 1e-9)
        assertEquals(100.0, performance.avgCostNav, 1e-9)
        assertEquals(2_500.0, performance.netInvested, 1e-9)
        assertEquals(2_500.0, performance.grossBuyAmount, 1e-9)
        assertEquals(listOf(CashFlow(LocalDate.parse("2025-01-01"), -2_500.0)), performance.cashFlows)
    }

    @Test
    fun overflowingUnitsTimesNavUsesFiniteStoredFallbackWithoutCorruptingAccumulators() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 2_500.0, nav = 1e308, units = 1e308)
        )
        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(2_500.0, performance.grossBuyAmount, 1e-9)
        assertEquals(2_500.0, performance.netInvested, 1e-9)
        assertEquals(listOf(CashFlow(LocalDate.parse("2025-01-01"), -2_500.0)), performance.cashFlows)
        assertTrue(performance.avgCostNav.isFinite())
        assertEquals(1e308, performance.unitsHeld, 0.0)
    }

    @Test
    fun driftedValidBuyReplayIsUnchangedAndGrossExcludesDegenerateBuys() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 900.0, nav = 30.0, units = 33.0),   // canonical 990
            tx(2, TxType.BUY, "2025-01-02", amount = 500.0, nav = 100.0, units = -10.0),  // degenerate
            tx(3, TxType.BUY, "2025-01-03", amount = 1_000.0, nav = 50.0, units = 20.0)   // canonical 1000
        )
        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(53.0, performance.unitsHeld, 1e-9)
        assertEquals(990.0 + 1_000.0, performance.grossBuyAmount, 1e-9)
        assertEquals(1_990.0, performance.netInvested, 1e-9)
        assertEquals(1_990.0 / 53.0, performance.avgCostNav, 1e-9)
    }

    @Test
    fun degenerateBuyFollowedBySellBehavesLikeNoUnitsHeld() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = -10.0),
            tx(2, TxType.SELL, "2025-02-01", amount = 5_000.0, nav = 100.0, units = 50.0)
        )

        assertEquals(
            PortfolioMath.SellValidation.NoUnitsHeld,
            PortfolioMath.validateSell(transactions, 100, LocalDate.parse("2025-01-15"), 5.0)
        )
        assertEquals(listOf(2L), PortfolioMath.findOversoldSells(transactions, 100).map { it.id })
        val performance = PortfolioMath.computeSchemePerformance(transactions)
        assertEquals(0.0, performance.unitsHeld, 1e-9)
        assertEquals(0.0, performance.grossBuyAmount, 1e-9)
        assertEquals(emptyList<CashFlow>(), performance.cashFlows)
    }

    @Test
    fun latestTradeNavIgnoresIneligibleBuyButKeepsValidTradeRows() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = 0.0),
            tx(2, TxType.SELL, "2025-02-01", amount = 5_000.0, nav = 120.0, units = 50.0)
        )
        assertEquals(120.0, PortfolioMath.latestTradeNav(transactions) ?: 0.0, 1e-9)

        val withValidBuy = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = 0.0),
            tx(2, TxType.BUY, "2025-01-02", amount = 1_000.0, nav = 110.0, units = 10.0)
        )
        assertEquals(110.0, PortfolioMath.latestTradeNav(withValidBuy) ?: 0.0, 1e-9)
    }

    @Test
    fun hasHeldUnitsOnOrBeforeIgnoresIneligibleBuyAndAcceptsAnyPositiveUnits() {
        val degenerate = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = Double.NaN)
        )
        assertEquals(false, PortfolioMath.hasHeldUnitsOnOrBefore(degenerate, 100, LocalDate.parse("2025-06-01")))

        // Replay eligibility replaces the old > UNIT_EPSILON size floor: any positive
        // BUY with a usable amount counts as a prior holding.
        val tiny = listOf(tx(1, TxType.BUY, "2025-01-01", amount = 5e-5, nav = 100.0, units = 5e-7))
        assertEquals(true, PortfolioMath.hasHeldUnitsOnOrBefore(tiny, 100, LocalDate.parse("2025-06-01")))
    }

    @Test
    fun validateSellReplaySkipsIneligibleLaterBuys() {
        val existing = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = 10.0),
            // Ineligible later BUY (zero NAV and no usable stored amount): adds no units.
            tx(2, TxType.BUY, "2025-03-01", amount = Double.NaN, nav = 0.0, units = 50.0),
            tx(3, TxType.SELL, "2025-04-01", amount = 1_000.0, nav = 100.0, units = 10.0)
        )

        // The degenerate BUY would have "supplied" 50 units to the replay; skipping it
        // means any partial candidate sell leaves too few units for the April sell.
        assertEquals(
            PortfolioMath.SellValidation.InvalidatesLaterSell(
                sellDate = LocalDate.parse("2025-04-01"),
                sellUnits = 10.0,
                unitsHeld = 5.0
            ),
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-15"), 5.0)
        )
        assertEquals(
            PortfolioMath.SellValidation.InvalidatesLaterSell(
                sellDate = LocalDate.parse("2025-04-01"),
                sellUnits = 10.0,
                unitsHeld = 0.0
            ),
            PortfolioMath.validateSell(existing, 100, LocalDate.parse("2025-01-15"), 10.0)
        )
    }

    @Test
    fun findOversoldSellsSkipsIneligibleBuys() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 1_000.0, nav = 100.0, units = 10.0),
            tx(2, TxType.BUY, "2025-02-01", amount = Double.NaN, nav = 0.0, units = 50.0),
            tx(3, TxType.SELL, "2025-03-01", amount = 5_000.0, nav = 100.0, units = 50.0)
        )

        // Without the eligibility rule the ineligible BUY would have covered the sell.
        assertEquals(listOf(3L), PortfolioMath.findOversoldSells(transactions, 100).map { it.id })
    }

    @Test
    fun exactEpsilonResidualAfterSellIsWrittenOffForLaterValidation() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 2e-4, nav = 100.0, units = 2e-6),
            tx(2, TxType.SELL, "2025-02-01", amount = 1e-4, nav = 100.0, units = 1e-6),
            tx(3, TxType.SELL, "2025-03-01", amount = 1e-4, nav = 100.0, units = 1e-6)
        )

        // The first sell leaves exactly UNIT_EPSILON units, which is written off: the
        // second sell has nothing left and is flagged as oversold.
        assertEquals(listOf(3L), PortfolioMath.findOversoldSells(transactions, 100).map { it.id })
    }

    @Test
    fun dustResidualAfterSellIsWrittenOffAtPreSellAverageCost() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 150.0, nav = 1e8, units = 1.5e-6),
            tx(2, TxType.SELL, "2025-02-01", amount = 140.0, nav = 1e8, units = 1.4e-6)
        )
        val performance = PortfolioMath.computeSchemePerformance(transactions)

        assertEquals(0.0, performance.unitsHeld, 1e-9)
        assertEquals(0.0, performance.avgCostNav, 1e-9)
        // The 1e-7-unit residual is dust: sold proceeds minus its pre-sell cost.
        assertEquals(-10.0, performance.realizedPnl, 1e-9)
        assertEquals(10.0, performance.netInvested, 1e-9)
        assertEquals(150.0, performance.grossBuyAmount, 1e-9)
        assertEquals(
            listOf(
                CashFlow(LocalDate.parse("2025-01-01"), -150.0),
                CashFlow(LocalDate.parse("2025-02-01"), 140.0)
            ),
            performance.cashFlows
        )
    }

    @Test
    fun oversellDustVariantClampsToHeldUnits() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 150.0, nav = 1e8, units = 1.5e-6),
            tx(2, TxType.SELL, "2025-02-01", amount = 200.0, nav = 1e8, units = 2e-6)
        )
        val performance = PortfolioMath.computeSchemePerformance(transactions)

        // Only the 1.5e-6 held units are sold: proceeds 150, no residual to write off.
        assertEquals(0.0, performance.realizedPnl, 1e-9)
        assertEquals(0.0, performance.netInvested, 1e-9)
        assertEquals(150.0, performance.grossBuyAmount, 1e-9)
        assertEquals(0.0, performance.unitsHeld, 1e-9)
        assertEquals(
            listOf(
                CashFlow(LocalDate.parse("2025-01-01"), -150.0),
                CashFlow(LocalDate.parse("2025-02-01"), 150.0)
            ),
            performance.cashFlows
        )
    }

    @Test
    fun rebuyAfterDustWriteOffResetsAverageCostWithoutRepeatingWriteOff() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 150.0, nav = 1e8, units = 1.5e-6),
            tx(2, TxType.SELL, "2025-02-01", amount = 140.0, nav = 1e8, units = 1.4e-6),
            tx(3, TxType.BUY, "2025-03-01", amount = 100.0, nav = 200.0, units = 0.5)
        )
        val performance = PortfolioMath.computeSchemePerformance(transactions)

        // The dust write-off reset the basis, so the rebuy starts a fresh average cost.
        assertEquals(0.5, performance.unitsHeld, 1e-9)
        assertEquals(200.0, performance.avgCostNav, 1e-9)
        assertEquals(-10.0, performance.realizedPnl, 1e-9)
        assertEquals(250.0, performance.grossBuyAmount, 1e-9)
        assertEquals(110.0, performance.netInvested, 1e-9)
        assertEquals(
            listOf(
                CashFlow(LocalDate.parse("2025-01-01"), -150.0),
                CashFlow(LocalDate.parse("2025-02-01"), 140.0),
                CashFlow(LocalDate.parse("2025-03-01"), -100.0)
            ),
            performance.cashFlows
        )
    }

    @Test
    fun residualDustAfterSellUsesBlendedPreSellAverageCost() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 10_000.0, nav = 100.0, units = 100.0),
            tx(2, TxType.BONUS, "2025-02-01", amount = 0.0, nav = 0.0, units = 100.0),
            tx(3, TxType.SELL, "2025-03-01", amount = 19_999.9995, nav = 100.0, units = 199.9999995)
        )
        val performance = PortfolioMath.computeSchemePerformance(transactions)

        // Blended pre-sell cost is 10_000 / 200 = 50: the sold units earn (100 - 50)
        // each (9999.999975) and the ~5e-7-unit residual dust is written off at that
        // blended cost (~0.000025), netting ~9999.99995 realized P&L.
        assertEquals(0.0, performance.unitsHeld, 1e-9)
        assertEquals(0.0, performance.avgCostNav, 1e-9)
        assertEquals(9_999.99995, performance.realizedPnl, 1e-6)
        assertEquals(-9_999.99995, performance.netInvested, 1e-6)
        assertEquals(10_000.0, performance.grossBuyAmount, 1e-9)
        assertEquals(
            listOf(
                CashFlow(LocalDate.parse("2025-01-01"), -10_000.0),
                CashFlow(LocalDate.parse("2025-03-01"), 199.9999995 * 100.0)
            ),
            performance.cashFlows
        )
    }

    @Test
    fun exactUnitEpsilonResidualIsWrittenOff() {
        val transactions = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 200.0, nav = 1e8, units = 2e-6),
            tx(2, TxType.SELL, "2025-02-01", amount = 100.0, nav = 1e8, units = 1e-6)
        )
        val performance = PortfolioMath.computeSchemePerformance(transactions)

        // 2 * UNIT_EPSILON - UNIT_EPSILON equals UNIT_EPSILON exactly in doubles, so the
        // residual sits precisely on the inclusive (<=) boundary of the dust write-off.
        assertEquals(0.0, performance.unitsHeld, 1e-9)
        assertEquals(0.0, performance.avgCostNav, 1e-9)
        assertEquals(-100.0, performance.realizedPnl, 1e-9)
        assertEquals(100.0, performance.netInvested, 1e-9)
        assertEquals(2e-6 * 1e8, performance.grossBuyAmount, 1e-9)
        assertEquals(
            listOf(
                CashFlow(LocalDate.parse("2025-01-01"), -(2e-6 * 1e8)),
                CashFlow(LocalDate.parse("2025-02-01"), 1e-6 * 1e8)
            ),
            performance.cashFlows
        )
    }
}
