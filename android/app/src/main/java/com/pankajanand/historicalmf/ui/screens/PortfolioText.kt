package com.pankajanand.historicalmf.ui.screens

import com.pankajanand.historicalmf.domain.HoldingSummary
import com.pankajanand.historicalmf.domain.PortfolioSummary

internal const val HOLDING_BASIS_RECORDED_LABEL = "NAV price basis + recorded DIVIDEND/BONUS below"
internal const val HOLDING_BASIS_UNRECORDED_LABEL =
    "NAV price only — record DIVIDEND/BONUS txns to include payouts & bonus units"
internal const val PORTFOLIO_BASIS_NOTE =
    "Includes IDCW/Bonus holdings: unrecorded payouts/bonus units are excluded from NAV-price P&L; recorded DIVIDEND/BONUS are shown separately."

/** Basis label shown on a holding card; null for Growth/unknown-metadata holdings. */
internal fun holdingBasisLabel(holding: HoldingSummary): String? = when {
    !holding.isKnownNonGrowth -> null
    holding.hasRecordedDistributions -> HOLDING_BASIS_RECORDED_LABEL
    else -> HOLDING_BASIS_UNRECORDED_LABEL
}

/** Hero-card basis footnote; null when no holding is known non-Growth. */
internal fun portfolioBasisNote(summary: PortfolioSummary): String? =
    if (summary.holdings.any { it.isKnownNonGrowth }) PORTFOLIO_BASIS_NOTE else null
