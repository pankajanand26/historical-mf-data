package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.FreefincalUlcerScoreResult
import com.pankajanand.historicalmf.ui.screens.ULCER_SCORE_UNAVAILABLE_LABEL
import com.pankajanand.historicalmf.ui.screens.ULCER_SCORE_UNAVAILABLE_NOTE
import com.pankajanand.historicalmf.ui.screens.ULCER_SCORE_PERIODS_LEGEND
import com.pankajanand.historicalmf.ui.screens.formatUlcerScoreWithPeriods
import org.junit.Assert.assertEquals
import org.junit.Test

class UlcerScoreUiPolicyTest {

    @Test
    fun ulcerScoreFormatIncludesComparablePeriodCount() {
        val score = FreefincalUlcerScoreResult(
            totalPeriods = 2,
            alignedPeriods = 5,
            ulcerScorePct = 100.0,
            fundAvgUlcer90d = 0.0,
            benchAvgUlcer90d = 5.3868
        )

        assertEquals("100.0% (2p/5a)", formatUlcerScoreWithPeriods(score))
    }

    @Test
    fun unavailableUlcerScoreIsExplicitRatherThanHidden() {
        assertEquals("—", formatUlcerScoreWithPeriods(null))
        assertEquals("Unavailable", ULCER_SCORE_UNAVAILABLE_LABEL)
        assertEquals(
            "90d Ulcer Score needs ≥3 sampled common month-end dates (at least two NAVs in each rolling window), paired first-return and last months, and at least one comparable stress period (all-zero-drawdown ties are excluded).",
            ULCER_SCORE_UNAVAILABLE_NOTE
        )
        assertEquals(
            "Np/Na = comparable stress periods / aligned sampled months (zero-drawdown ties excluded).",
            ULCER_SCORE_PERIODS_LEGEND
        )
    }
}
