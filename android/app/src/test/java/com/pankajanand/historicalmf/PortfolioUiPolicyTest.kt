package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.HoldingSummary
import com.pankajanand.historicalmf.domain.PortfolioSummary
import com.pankajanand.historicalmf.ui.screens.HOLDING_BASIS_RECORDED_LABEL
import com.pankajanand.historicalmf.ui.screens.HOLDING_BASIS_UNRECORDED_LABEL
import com.pankajanand.historicalmf.ui.screens.PORTFOLIO_BASIS_NOTE
import com.pankajanand.historicalmf.ui.screens.holdingBasisLabel
import com.pankajanand.historicalmf.ui.screens.portfolioBasisNote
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
}
