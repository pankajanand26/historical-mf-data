package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.HoldingSummary
import com.pankajanand.historicalmf.domain.PortfolioSummary
import com.pankajanand.historicalmf.ui.screens.HOLDING_BASIS_RECORDED_LABEL
import com.pankajanand.historicalmf.ui.screens.HOLDING_BASIS_UNRECORDED_LABEL
import com.pankajanand.historicalmf.ui.screens.PORTFOLIO_BASIS_NOTE
import com.pankajanand.historicalmf.ui.screens.PORTFOLIO_TOTAL_RETURN_FOOTNOTE
import com.pankajanand.historicalmf.ui.screens.PORTFOLIO_TOTAL_RETURN_LABEL
import com.pankajanand.historicalmf.ui.screens.PORTFOLIO_TOTAL_RETURN_NO_PCT_NOTE
import com.pankajanand.historicalmf.ui.screens.formatSignedInr
import com.pankajanand.historicalmf.ui.screens.hasPortfolioActivity
import com.pankajanand.historicalmf.ui.screens.holdingBasisLabel
import com.pankajanand.historicalmf.ui.screens.portfolioBasisNote
import com.pankajanand.historicalmf.ui.screens.portfolioTotalReturnCaption
import com.pankajanand.historicalmf.ui.screens.portfolioTotalReturnValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PortfolioUiPolicyTest {

    private fun holding(
        optionType: String,
        dividendIncome: Double = 0.0,
        bonusUnits: Double = 0.0
    ) = HoldingSummary(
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
        dividendIncome = dividendIncome,
        bonusUnits = bonusUnits
    )

    @Test
    fun holdingBasisLabelShowsOnlyForKnownNonGrowthAndReflectsRecordedPayouts() {
        assertNull(holdingBasisLabel(holding("")))
        assertNull(holdingBasisLabel(holding("Growth")))
        // Pin the exact user-facing literals (not just the constants they return).
        assertEquals(
            "NAV price only — record DIVIDEND/BONUS txns to include payouts & bonus units",
            holdingBasisLabel(holding("IDCW"))
        )
        assertEquals(
            "NAV price basis + recorded DIVIDEND/BONUS below",
            holdingBasisLabel(holding("IDCW", dividendIncome = 50.0))
        )
        assertEquals(
            "NAV price basis + recorded DIVIDEND/BONUS below",
            holdingBasisLabel(holding("Bonus", bonusUnits = 5.0))
        )
        assertEquals(
            "NAV price only — record DIVIDEND/BONUS txns to include payouts & bonus units",
            HOLDING_BASIS_UNRECORDED_LABEL
        )
        assertEquals("NAV price basis + recorded DIVIDEND/BONUS below", HOLDING_BASIS_RECORDED_LABEL)
    }

    @Test
    fun portfolioBasisNoteDependsOnKnownNonGrowthHoldings() {
        assertNull(portfolioBasisNote(PortfolioSummary()))
        assertNull(portfolioBasisNote(PortfolioSummary(holdings = listOf(holding(""), holding("Growth")))))
        assertEquals(
            "Includes IDCW/Bonus holdings: unrecorded payouts/bonus units are excluded from NAV-price P&L; recorded DIVIDEND/BONUS are shown separately.",
            portfolioBasisNote(PortfolioSummary(holdings = listOf(holding("Growth"), holding("IDCW"))))
        )
        assertEquals(
            "Includes IDCW/Bonus holdings: unrecorded payouts/bonus units are excluded from NAV-price P&L; recorded DIVIDEND/BONUS are shown separately.",
            PORTFOLIO_BASIS_NOTE
        )
    }

    @Test
    fun portfolioTotalReturnLiteralsArePinned() {
        assertEquals("Total Return", PORTFOLIO_TOTAL_RETURN_LABEL)
        assertEquals(
            "Total Return = (Total P&L + Dividend Income) ÷ total BUY contributions. XIRR uses actual days ÷ 365.",
            PORTFOLIO_TOTAL_RETURN_FOOTNOTE
        )
        assertEquals("No buy contributions — return % not meaningful", PORTFOLIO_TOTAL_RETURN_NO_PCT_NOTE)
    }

    @Test
    fun formatSignedInrAddsPlusOnlyForNonNegative() {
        assertEquals("+₹1,23,456", formatSignedInr(123_456.0))
        assertEquals("+₹0", formatSignedInr(0.0))
        assertEquals("-₹500", formatSignedInr(-500.0))
    }

    @Test
    fun portfolioTotalReturnValueFormatsAmountAndExplicitlySignedPercent() {
        assertEquals(
            "+₹1,23,456 (+12.34%)",
            portfolioTotalReturnValue(
                PortfolioSummary(totalReturnAmount = 123_456.0, totalReturnPercent = 12.34)
            )
        )
        assertEquals(
            "+₹0 (+0.00%)",
            portfolioTotalReturnValue(
                PortfolioSummary(totalReturnAmount = 0.0, totalReturnPercent = 0.0)
            )
        )
        assertEquals(
            "-₹500 (-5.00%)",
            portfolioTotalReturnValue(
                PortfolioSummary(totalReturnAmount = -500.0, totalReturnPercent = -5.0)
            )
        )
        assertNull(
            portfolioTotalReturnValue(PortfolioSummary(totalReturnAmount = 100.0, totalReturnPercent = null))
        )
        // A non-finite stored percent is treated as absent.
        assertNull(
            portfolioTotalReturnValue(
                PortfolioSummary(totalReturnAmount = 100.0, totalReturnPercent = Double.NaN)
            )
        )
    }

    @Test
    fun portfolioTotalReturnCaptionOnlyWhenPercentMissing() {
        assertEquals(
            PORTFOLIO_TOTAL_RETURN_NO_PCT_NOTE,
            portfolioTotalReturnCaption(PortfolioSummary(totalReturnAmount = 100.0))
        )
        // An empty summary also has no percent, so it carries the same note.
        assertEquals(
            PORTFOLIO_TOTAL_RETURN_NO_PCT_NOTE,
            portfolioTotalReturnCaption(PortfolioSummary())
        )
        assertNull(portfolioTotalReturnCaption(PortfolioSummary(totalReturnPercent = 0.0)))
    }

    @Test
    fun hasPortfolioActivityClassifiesEmptyRedeemedAndActivePortfolios() {
        // Empty portfolio: no activity.
        assertEquals(false, hasPortfolioActivity(PortfolioSummary()))
        // An all-zero summary (e.g. an ignored orphan dividend) is still empty.
        assertEquals(false, hasPortfolioActivity(PortfolioSummary(dividendIncome = 0.0)))
        // Break-even fully redeemed: the percent exists (0.0) => activity.
        assertEquals(true, hasPortfolioActivity(PortfolioSummary(totalReturnPercent = 0.0)))
        // Redeemed loss and gain.
        assertEquals(
            true,
            hasPortfolioActivity(PortfolioSummary(realizedPnl = -200.0, totalReturnPercent = -20.0))
        )
        assertEquals(
            true,
            hasPortfolioActivity(PortfolioSummary(realizedPnl = 200.0, totalReturnPercent = 20.0))
        )
        // Redeemed with only dividend income.
        assertEquals(
            true,
            hasPortfolioActivity(PortfolioSummary(dividendIncome = 50.0, totalReturnPercent = 25.0))
        )
        // Activity without a percent (capital deployed, no computable return) still shows
        // the hero, but the total-return value renders as "—".
        val activeNoPercent = PortfolioSummary(netInvested = 1_000.0)
        assertEquals(true, hasPortfolioActivity(activeNoPercent))
        assertNull(portfolioTotalReturnValue(activeNoPercent))
        // Any holding counts as activity, matching the old holdings-based condition.
        assertEquals(true, hasPortfolioActivity(PortfolioSummary(holdings = listOf(holding("Growth")))))
        assertEquals(false, hasPortfolioActivity(PortfolioSummary(holdings = emptyList())))
    }
}
