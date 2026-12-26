package com.pankajanand.historicalmf.data

import com.pankajanand.historicalmf.domain.AllocationSlice
import com.pankajanand.historicalmf.domain.CashFlow
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.HoldingSummary
import com.pankajanand.historicalmf.domain.PortfolioMath
import com.pankajanand.historicalmf.domain.PortfolioSummary
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.TxType
import java.time.LocalDate

/**
 * Full portfolio summary calculation over persisted transactions and scheme metadata.
 * Extracted from MfRepository so it can be integration-tested without Android SQLite.
 */
internal fun buildPortfolioSummary(
    transactions: List<PortfolioTransaction>,
    schemeForCode: (Int) -> Scheme?,
    today: LocalDate = LocalDate.now()
): PortfolioSummary {
    val txs = transactions.sortedWith(compareBy({ it.date }, { it.id }))
    if (txs.isEmpty()) return PortfolioSummary()

    val grouped = txs.groupBy { it.schemeCode }
    val holdings = mutableListOf<HoldingSummary>()
    val portfolioCashFlows = mutableListOf<CashFlow>()
    var totalRealized = 0.0
    var totalDividendIncome = 0.0
    var totalBonusUnits = 0.0
    var totalNetInvested = 0.0
    // Gross canonical BUY contributions aggregate for every scheme, regardless of whether
    // a holding remains after sells (readied for total-return disclosures in a later pass).
    var totalGrossBuyAmount = 0.0

    for ((code, schemeTxs) in grouped) {
        val scheme = schemeForCode(code)
        val performance = PortfolioMath.computeSchemePerformance(schemeTxs)
        val unitsHeld = performance.unitsHeld
        val avgCostNav = performance.avgCostNav
        val realizedForScheme = performance.realizedPnl
        portfolioCashFlows.addAll(performance.cashFlows)

        totalRealized += realizedForScheme
        totalDividendIncome += performance.dividendIncome
        totalBonusUnits += performance.bonusUnits
        totalNetInvested += performance.netInvested
        totalGrossBuyAmount += performance.grossBuyAmount

        // Residual SELL dust is already written off to zero by the replay, so any positive
        // balance here is a genuine (possibly sub-epsilon) BUY holding and keeps its cost
        // basis and valuation.
        if (unitsHeld > 0.0) {
            val latestNav = scheme?.latestNav ?: PortfolioMath.latestTradeNav(schemeTxs) ?: 0.0
            val prevNav = scheme?.prevNav
            val currentVal = unitsHeld * latestNav
            val investedVal = unitsHeld * avgCostNav
            val unrealized = currentVal - investedVal
            val unrealizedPct = if (investedVal > 0) (unrealized / investedVal) * 100.0 else 0.0
            val dayChange = if (prevNav != null && prevNav > 0) unitsHeld * (latestNav - prevNav) else 0.0

            val parsedValuationDate = scheme?.latestDate?.let {
                try { LocalDate.parse(it) } catch (_: Exception) { today }
            } ?: today
            // A stale local NAV (e.g. a BUY recorded after the last sync) must not date the
            // terminal value before the latest unit-changing transaction it values.
            // DIVIDENDs change no units, so a late payout must not extend the horizon, and
            // degenerate BUY rows are not real unit changes either.
            val lastUnitChangeDate = schemeTxs
                .filter {
                    it.txType == TxType.SELL || it.txType == TxType.BONUS ||
                        (it.txType == TxType.BUY && PortfolioMath.replayEligibleBuyAmount(it) != null)
                }
                .maxOfOrNull { it.date } ?: parsedValuationDate
            val valuationDate = maxOf(parsedValuationDate, lastUnitChangeDate)

            val terminalFlow = CashFlow(valuationDate, currentVal)
            val flowsWithCurrent = performance.cashFlows + terminalFlow
            val xirr = FinanceMath.calculateXirr(flowsWithCurrent)
            // Value every holding on its own latest NAV date so portfolio XIRR uses the
            // same terminal date(s) as holding XIRR instead of inventing a today valuation.
            portfolioCashFlows.add(terminalFlow)

            holdings.add(
                HoldingSummary(
                    schemeCode = code,
                    schemeName = scheme?.schemeName ?: "Scheme #$code",
                    amc = scheme?.shortAmc ?: "Other AMC",
                    category = scheme?.shortCategory ?: "Other",
                    unitsHeld = unitsHeld,
                    avgBuyNav = avgCostNav,
                    latestNav = latestNav,
                    prevNav = prevNav,
                    latestDate = scheme?.latestDate,
                    investedValue = investedVal,
                    currentValue = currentVal,
                    unrealizedPnl = unrealized,
                    unrealizedPnlPercent = unrealizedPct,
                    realizedPnl = realizedForScheme,
                    dayChangeValue = dayChange,
                    xirrPercent = xirr,
                    optionType = scheme?.optionType ?: "",
                    dividendIncome = performance.dividendIncome,
                    bonusUnits = performance.bonusUnits
                )
            )
        }
    }

    val totalInvested = holdings.sumOf { it.investedValue }
    val totalCurrent = holdings.sumOf { it.currentValue }
    val totalUnrealized = totalCurrent - totalInvested
    val totalUnrealizedPct = if (totalInvested > 0) (totalUnrealized / totalInvested) * 100.0 else 0.0
    val totalDayChange = holdings.sumOf { it.dayChangeValue }
    val prevTotalVal = totalCurrent - totalDayChange
    val totalDayChangePct = if (prevTotalVal > 0) (totalDayChange / prevTotalVal) * 100.0 else 0.0

    val portfolioXirr = FinanceMath.calculateXirr(portfolioCashFlows)

    // Total return = NAV-price P&L plus recorded dividends, measured against the gross
    // canonical BUY contributions of every scheme (fully redeemed ones included).
    val totalPnl = totalRealized + totalUnrealized
    val totalReturnAmount = totalPnl + totalDividendIncome
    val totalReturnPercent = if (totalGrossBuyAmount > 0.0 && totalGrossBuyAmount.isFinite()) {
        val pct = (totalReturnAmount / totalGrossBuyAmount) * 100.0
        if (pct.isFinite()) pct else null
    } else {
        null
    }

    return PortfolioSummary(
        totalInvested = totalInvested,
        currentValue = totalCurrent,
        unrealizedPnl = totalUnrealized,
        unrealizedPnlPercent = totalUnrealizedPct,
        realizedPnl = totalRealized,
        totalPnl = totalPnl,
        netInvested = totalNetInvested,
        dayChangeValue = totalDayChange,
        dayChangePercent = totalDayChangePct,
        xirrPercent = portfolioXirr,
        dividendIncome = totalDividendIncome,
        bonusUnits = totalBonusUnits,
        holdings = holdings.sortedByDescending { it.currentValue },
        categoryAllocation = buildAllocation(holdings, totalCurrent) { it.category },
        amcAllocation = buildAllocation(holdings, totalCurrent) { it.amc },
        totalReturnAmount = totalReturnAmount,
        totalReturnPercent = totalReturnPercent
    )
}

private fun buildAllocation(
    holdings: List<HoldingSummary>,
    totalCurrent: Double,
    keySelector: (HoldingSummary) -> String
): List<AllocationSlice> {
    if (totalCurrent <= 0) return emptyList()
    return holdings
        .groupBy(keySelector)
        .map { (k, list) ->
            val v = list.sumOf { it.currentValue }
            AllocationSlice(label = k, value = v, percent = (v / totalCurrent) * 100.0)
        }
        .sortedByDescending { it.value }
}
