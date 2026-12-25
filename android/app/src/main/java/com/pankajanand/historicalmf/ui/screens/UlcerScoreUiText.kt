package com.pankajanand.historicalmf.ui.screens

import com.pankajanand.historicalmf.domain.FreefincalUlcerScoreResult

internal const val ULCER_SCORE_UNAVAILABLE_LABEL = "Unavailable"
internal const val ULCER_SCORE_UNAVAILABLE_NOTE =
    "90d Ulcer Score needs ≥3 common month-end dates and at least one comparable stress period (all-zero-drawdown ties are excluded)."

internal fun formatUlcerScoreWithPeriods(score: FreefincalUlcerScoreResult?): String =
    score?.let { String.format("%.1f%% (%dp)", it.ulcerScorePct, it.totalPeriods) } ?: "—"
