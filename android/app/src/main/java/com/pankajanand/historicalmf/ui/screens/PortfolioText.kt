package com.pankajanand.historicalmf.ui.screens

import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.HoldingSummary
import com.pankajanand.historicalmf.domain.PortfolioSummary

internal const val HOLDING_BASIS_RECORDED_LABEL = "NAV price basis + recorded DIVIDEND/BONUS below"
internal const val HOLDING_BASIS_UNRECORDED_LABEL =
    "NAV price only — record DIVIDEND/BONUS txns to include payouts & bonus units"
internal const val PORTFOLIO_BASIS_NOTE =
    "Includes IDCW/Bonus holdings: unrecorded payouts/bonus units are excluded from NAV-price P&L; recorded DIVIDEND/BONUS are shown separately."

internal const val PORTFOLIO_TOTAL_RETURN_LABEL = "Total Return"
internal const val PORTFOLIO_TOTAL_RETURN_FOOTNOTE =
    "Total Return = (Total P&L + Dividend Income) ÷ total BUY contributions. XIRR uses actual days ÷ 365."
internal const val PORTFOLIO_TOTAL_RETURN_NO_PCT_NOTE = "No buy contributions — return % not meaningful"

/** Basis label shown on a holding card; null for Growth/unknown-metadata holdings. */
internal fun holdingBasisLabel(holding: HoldingSummary): String? = when {
    !holding.isKnownNonGrowth -> null
    holding.hasRecordedDistributions -> HOLDING_BASIS_RECORDED_LABEL
    else -> HOLDING_BASIS_UNRECORDED_LABEL
}

/** Hero-card basis footnote; null when no holding is known non-Growth. */
internal fun portfolioBasisNote(summary: PortfolioSummary): String? =
    if (summary.holdings.any { it.isKnownNonGrowth }) PORTFOLIO_BASIS_NOTE else null

/** Total return amount = total P&L + recorded dividend income. */
internal fun portfolioTotalReturnAmount(summary: PortfolioSummary): Double = summary.totalReturnAmount

/** Total return percent over gross BUY contributions; null when absent or non-finite. */
internal fun portfolioTotalReturnPercent(summary: PortfolioSummary): Double? =
    summary.totalReturnPercent?.takeIf { it.isFinite() }

/** Signed INR amount: "+₹1,23,456" / "-₹500" (the minus comes from formatInr itself). */
internal fun formatSignedInr(amount: Double): String =
    (if (amount >= 0.0) "+" else "") + FinanceMath.formatInr(amount)

/**
 * Hero value for total return: "+₹1,23,456 (+12.34%)". The percent sign is explicit for
 * zero/positive ("+0.00%") and negative ("-5.00%") values. Null when the percent is not
 * meaningful (no BUY contributions).
 */
internal fun portfolioTotalReturnValue(summary: PortfolioSummary): String? {
    val pct = portfolioTotalReturnPercent(summary) ?: return null
    val signedPct = (if (pct >= 0.0) "+" else "") + FinanceMath.formatPercent(pct, showSign = false)
    return "${formatSignedInr(portfolioTotalReturnAmount(summary))} ($signedPct)"
}

/** Caption shown under the total-return stat; only meaningful when the percent is absent. */
internal fun portfolioTotalReturnCaption(summary: PortfolioSummary): String? =
    if (portfolioTotalReturnPercent(summary) == null) PORTFOLIO_TOTAL_RETURN_NO_PCT_NOTE else null

/**
 * True when the portfolio has anything to show beyond an empty hero: holdings, a
 * computable total-return percent, or any non-zero economic field. A break-even fully
 * redeemed portfolio (totalReturnPercent == 0.0) counts as activity; an untouched
 * [PortfolioSummary] does not.
 */
internal fun hasPortfolioActivity(summary: PortfolioSummary): Boolean =
    summary.holdings.isNotEmpty() ||
        summary.totalReturnPercent != null ||
        summary.netInvested != 0.0 ||
        summary.realizedPnl != 0.0 ||
        summary.dividendIncome != 0.0 ||
        summary.bonusUnits != 0.0 ||
        summary.currentValue != 0.0 ||
        summary.totalInvested != 0.0 ||
        summary.unrealizedPnl != 0.0
