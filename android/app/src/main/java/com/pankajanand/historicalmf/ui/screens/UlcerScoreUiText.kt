package com.pankajanand.historicalmf.ui.screens

import com.pankajanand.historicalmf.domain.FreefincalUlcerScoreResult

internal const val ULCER_SCORE_UNAVAILABLE_LABEL = "Unavailable"
internal const val ULCER_SCORE_UNAVAILABLE_NOTE =
    "90d Ulcer Score needs ≥3 sampled common month-end dates (at least two NAVs in each rolling window), paired first-return and last months, and at least one comparable stress period (all-zero-drawdown ties are excluded)."
internal const val ULCER_SCORE_PERIODS_LEGEND =
    "Np/Na = comparable stress periods / aligned sampled months (zero-drawdown ties excluded)."

internal fun formatUlcerScoreWithPeriods(score: FreefincalUlcerScoreResult?): String =
    score?.let {
        if (it.alignedPeriods > 0) {
            String.format(java.util.Locale.ENGLISH, "%.1f%% (%dp/%da)", it.ulcerScorePct, it.totalPeriods, it.alignedPeriods)
        } else {
            String.format(java.util.Locale.ENGLISH, "%.1f%% (%dp)", it.ulcerScorePct, it.totalPeriods)
        }
    } ?: "—"
