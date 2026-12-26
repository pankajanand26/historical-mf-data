package com.pankajanand.historicalmf.domain

import java.time.LocalDate

/**
 * Pure portfolio ledger calculations shared by persisted summaries and sell validation.
 *
 * Transactions are processed chronologically by (date, id) so that buys on the same date
 * that were recorded before a sell are available to it. SELL transactions never sell more
 * units than are held: excess units are ignored for both realized P&L and cash flows, and a
 * sell with no units held contributes nothing at all. DIVIDEND transactions add cash income
 * (and a positive XIRR cash flow); BONUS transactions add units at zero cost, reducing the
 * average cost of held units without creating a cash flow.
 */
object PortfolioMath {

    const val UNIT_EPSILON = 1e-6

    data class SchemePerformance(
        val unitsHeld: Double,
        val avgCostNav: Double,
        val realizedPnl: Double,
        val cashFlows: List<CashFlow>,
        val dividendIncome: Double = 0.0,
        val bonusUnits: Double = 0.0,
        /** Net capital contributed to this scheme: BUY costs minus valid SELL proceeds. */
        val netInvested: Double = 0.0,
        /** Total canonical BUY cost ever contributed (before SELL proceeds), for gross-invested disclosures. */
        val grossBuyAmount: Double = 0.0
    )

    sealed interface SellValidation {
        data object Valid : SellValidation
        data object NoUnitsHeld : SellValidation
        data class InsufficientUnits(val unitsHeld: Double) : SellValidation

        /** The sell is valid on [date], but would leave a later SELL with too few units. */
        data class InvalidatesLaterSell(
            val sellDate: LocalDate,
            val sellUnits: Double,
            val unitsHeld: Double
        ) : SellValidation

        /** The requested sell quantity is not a positive finite number. */
        data object InvalidUnits : SellValidation
    }

    fun computeSchemePerformance(transactions: List<PortfolioTransaction>): SchemePerformance {
        val ordered = transactions.sortedWith(compareBy({ it.date }, { it.id }))
        var unitsHeld = 0.0
        var avgCostNav = 0.0
        var realizedPnl = 0.0
        var dividendIncome = 0.0
        var bonusUnits = 0.0
        var netInvested = 0.0
        var grossBuyAmount = 0.0
        var seenBuy = false
        val cashFlows = mutableListOf<CashFlow>()

        for (tx in ordered) {
            when (tx.txType) {
                TxType.BUY -> {
                    // Degenerate BUY rows (zero/negative/non-finite units or no usable
                    // canonical amount) are quarantined from every accumulator.
                    val tradeAmount = replayEligibleBuyAmount(tx) ?: continue
                    seenBuy = true
                    val totalCostBefore = unitsHeld * avgCostNav
                    val newUnits = unitsHeld + tx.units
                    avgCostNav = if (newUnits > 0.0) (totalCostBefore + tradeAmount) / newUnits else 0.0
                    unitsHeld = newUnits
                    netInvested += tradeAmount
                    grossBuyAmount += tradeAmount
                    cashFlows.add(CashFlow(tx.date, -tradeAmount))
                }
                TxType.DIVIDEND -> {
                    // A payout recorded before any BUY (or orphaned by deleting its BUY)
                    // has no holding behind it and must not invent income/XIRR cash flow.
                    // After a recorded BUY it still counts even if fully redeemed meanwhile.
                    val income = if (tx.amount.isFinite() && tx.amount > 0.0) tx.amount else 0.0
                    if (income > 0.0 && seenBuy) {
                        dividendIncome += income
                        cashFlows.add(CashFlow(tx.date, income))
                    }
                }
                TxType.BONUS -> {
                    val bonus = if (tx.units.isFinite() && tx.units > 0.0) tx.units else 0.0
                    // Bonus units are allotted against existing holdings; ignore stray rows with no holding.
                    if (bonus > 0.0 && unitsHeld > UNIT_EPSILON) {
                        val totalCostBefore = unitsHeld * avgCostNav
                        unitsHeld += bonus
                        avgCostNav = if (unitsHeld > 0.0) totalCostBefore / unitsHeld else 0.0
                        bonusUnits += bonus
                    }
                }
                TxType.SELL -> {
                    if (unitsHeld <= UNIT_EPSILON) {
                        // Sell before any buy (or otherwise with no units available): ignore it.
                        continue
                    }
                    val sellUnits = minOf(tx.units, unitsHeld).coerceAtLeast(0.0)
                    if (sellUnits <= 0.0) continue
                    realizedPnl += (tx.nav - avgCostNav) * sellUnits
                    // Dust write-off: a residual sub-epsilon balance is written off at the
                    // pre-sell average cost instead of lingering as a phantom holding.
                    val remainingUnits = (unitsHeld - sellUnits).coerceAtLeast(0.0)
                    val remainingCost = remainingUnits * avgCostNav
                    if (remainingUnits <= UNIT_EPSILON) {
                        realizedPnl -= remainingCost
                        unitsHeld = 0.0
                        avgCostNav = 0.0
                    } else {
                        unitsHeld = remainingUnits
                    }
                    // Use the same canonical quantity as realized P&L for the cash flow.
                    val proceeds = sellUnits * tx.nav
                    netInvested -= proceeds
                    cashFlows.add(CashFlow(tx.date, proceeds))
                }
            }
        }

        return SchemePerformance(
            unitsHeld = unitsHeld,
            avgCostNav = avgCostNav,
            realizedPnl = realizedPnl,
            cashFlows = cashFlows,
            dividendIncome = dividendIncome,
            bonusUnits = bonusUnits,
            netInvested = netInvested,
            grossBuyAmount = grossBuyAmount
        )
    }

    /**
     * (units, nav) is authoritative for BUY/SELL: the trade amount is always units * nav.
     * This keeps cost basis, display, export and valuation on the same basis even for
     * legacy rows whose stored amount drifted from units * nav. Other transaction types
     * return their stored amount unchanged. Owned by [TransactionPolicy].
     */
    fun canonicalTradeAmount(tx: PortfolioTransaction): Double = TransactionPolicy.canonicalTradeAmount(tx)

    /**
     * A BUY is replay-eligible only with positive finite units and a positive finite
     * canonical amount (positive units with a zero/invalid NAV fall back to the stored
     * amount). Degenerate BUY rows are quarantined from every replay surface — units,
     * cost basis, seenBuy, net invested, cash flows, gross BUY amount and all sell
     * validation — instead of corrupting accumulators.
     */
    internal fun replayEligibleBuyAmount(tx: PortfolioTransaction): Double? {
        if (tx.txType != TxType.BUY) return null
        if (!tx.units.isFinite() || tx.units <= 0.0) return null
        return canonicalTradeAmount(tx).takeIf { it.isFinite() && it > 0.0 }
    }

    /** Units held in [schemeCode] on [date] (inclusive), in canonical (date, id) order. */
    fun unitsHeldOnDate(
        transactions: List<PortfolioTransaction>,
        schemeCode: Int,
        date: LocalDate
    ): Double = computeSchemePerformance(
        transactions.filter { it.schemeCode == schemeCode && !it.date.isAfter(date) }
    ).unitsHeld

    /**
     * True when at least one replay-eligible BUY has been recorded for [schemeCode] on or
     * before [date]. A dividend payout can arrive after a full redemption, so it only needs
     * a prior holding history rather than units still held on the payout date.
     */
    fun hasHeldUnitsOnOrBefore(
        transactions: List<PortfolioTransaction>,
        schemeCode: Int,
        date: LocalDate
    ): Boolean = transactions.any {
        it.schemeCode == schemeCode &&
            !it.date.isAfter(date) &&
            it.txType == TxType.BUY &&
            replayEligibleBuyAmount(it) != null
    }

    /**
     * Latest positive NAV from an eligible BUY or a SELL transaction, used only when scheme
     * metadata is unavailable. DIVIDEND/BONUS rows carry a zero NAV and must not zero out a
     * holding, and degenerate BUY rows are not trades at all.
     */
    fun latestTradeNav(transactions: List<PortfolioTransaction>): Double? =
        transactions
            .filter {
                (it.txType == TxType.BUY && replayEligibleBuyAmount(it) != null ||
                    it.txType == TxType.SELL) &&
                    it.nav.isFinite() &&
                    it.nav > 0.0
            }
            .maxWithOrNull(compareBy({ it.date }, { it.id }))
            ?.nav

    fun validateSell(
        existingTransactions: List<PortfolioTransaction>,
        schemeCode: Int,
        date: LocalDate,
        units: Double
    ): SellValidation {
        if (!units.isFinite() || units <= 0.0) return SellValidation.InvalidUnits
        val schemeTxs = existingTransactions
            .filter { it.schemeCode == schemeCode }
            .sortedWith(compareBy({ it.date }, { it.id }))

        val prefix = schemeTxs.filter { !it.date.isAfter(date) }
        val heldAtDate = computeSchemePerformance(prefix).unitsHeld
        if (heldAtDate <= UNIT_EPSILON) return SellValidation.NoUnitsHeld
        if (units > heldAtDate + UNIT_EPSILON) return SellValidation.InsufficientUnits(heldAtDate)

        // The new sell gets the highest id, so it orders after every existing same-date row and
        // before any later-dated transaction. Replay those later transactions with and without
        // the candidate to reject sells that would silently invalidate a later SELL.
        var heldAfter = (heldAtDate - units).let { if (it <= UNIT_EPSILON) 0.0 else it }
        var heldBefore = heldAtDate
        for (tx in schemeTxs) {
            if (!tx.date.isAfter(date)) continue
            when (tx.txType) {
                TxType.DIVIDEND -> continue
                TxType.BONUS -> {
                    heldAfter = addBonusUnits(heldAfter, tx.units)
                    heldBefore = addBonusUnits(heldBefore, tx.units)
                    continue
                }
                TxType.BUY -> {
                    // Ineligible degenerate BUYs contribute no units to the replay.
                    if (replayEligibleBuyAmount(tx) == null) continue
                    heldAfter += tx.units
                    heldBefore += tx.units
                    continue
                }
                TxType.SELL -> {
                    val validBefore = heldBefore > UNIT_EPSILON && tx.units <= heldBefore + UNIT_EPSILON
                    val validAfter = heldAfter > UNIT_EPSILON && tx.units <= heldAfter + UNIT_EPSILON
                    if (validBefore && !validAfter) {
                        return SellValidation.InvalidatesLaterSell(tx.date, tx.units, heldAfter)
                    }
                    heldAfter = unitsAfterSell(heldAfter, tx.units)
                    heldBefore = unitsAfterSell(heldBefore, tx.units)
                }
            }
        }
        return SellValidation.Valid
    }

    /**
     * Returns SELL transactions for [schemeCode] that exceed the units held at their point in the
     * canonical replay (legacy invalid rows, or sells orphaned by deleting a buy).
     */
    fun findOversoldSells(
        transactions: List<PortfolioTransaction>,
        schemeCode: Int
    ): List<PortfolioTransaction> {
        val ordered = transactions
            .filter { it.schemeCode == schemeCode }
            .sortedWith(compareBy({ it.date }, { it.id }))
        var unitsHeld = 0.0
        val oversold = mutableListOf<PortfolioTransaction>()
        for (tx in ordered) {
            when (tx.txType) {
                TxType.BUY -> if (replayEligibleBuyAmount(tx) != null) unitsHeld += tx.units
                TxType.BONUS -> unitsHeld = addBonusUnits(unitsHeld, tx.units)
                TxType.DIVIDEND -> Unit
                TxType.SELL -> {
                    if (unitsHeld <= UNIT_EPSILON || tx.units > unitsHeld + UNIT_EPSILON) {
                        oversold.add(tx)
                    }
                    unitsHeld = unitsAfterSell(unitsHeld, tx.units)
                }
            }
        }
        return oversold
    }

    private fun addBonusUnits(unitsHeld: Double, bonusUnits: Double): Double {
        if (unitsHeld <= UNIT_EPSILON) return unitsHeld
        if (!bonusUnits.isFinite() || bonusUnits <= 0.0) return unitsHeld
        return unitsHeld + bonusUnits
    }

    private fun unitsAfterSell(unitsHeld: Double, sellUnits: Double): Double {
        if (unitsHeld <= UNIT_EPSILON) return 0.0
        val remaining = (unitsHeld - minOf(sellUnits, unitsHeld)).coerceAtLeast(0.0)
        return if (remaining <= UNIT_EPSILON) 0.0 else remaining
    }
}
