package com.pankajanand.historicalmf.ui.screens

import com.pankajanand.historicalmf.domain.FreefincalCaptureResult
import com.pankajanand.historicalmf.domain.PeriodReturn
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure presentation policy for trailing-period and capture metadata disclosure.
 *
 * Every string shown for a partial or off-target measurement window is derived here so
 * screens stay dumb renderers and the wording is unit-testable on the JVM. Two families:
 *
 * - Trailing periods (1M..5Y, MAX): a [PeriodMeta] plus a [PeriodDisplayState]. MAX is
 *   always complete (it measures the fund's own full history); an explicitly incomplete
 *   window is PARTIAL and wins over everything; a complete window whose baseline sits
 *   more than [PERIOD_DRIFT_DISCLOSURE_DAYS] before the calendar target is
 *   BASELINE_DRIFT. There is no late-but-complete branch: a window the domain marked
 *   complete is never retro-flagged as partial.
 *
 * - Capture windows: a [CaptureMeta] never infers or corrects completeness from MAX;
 *   the UI only discloses the produced-vs-expected monthly return counts.
 */
internal const val PARTIAL_PERIOD_BADGE = "Partial period"

/** Alias for call sites that refer to the partial badge by its policy name. */
internal const val PERIOD_PARTIAL_BADGE = PARTIAL_PERIOD_BADGE

internal const val PERIOD_BASIS_NOTE =
    "Baseline = starting NAV's offset from the calendar target; ±7 days or less is normal market/holiday drift."
internal const val XIRR_CAGR_BASIS_NOTE = "XIRR and CAGR use actual days ÷ 365 (Excel convention)."
internal const val CAGR_BASIS_NOTE = "CAGR uses actual days ÷ 365 (Excel convention)."
internal const val XIRR_BASIS_NOTE = "XIRR uses actual days ÷ 365 (Excel convention)."

/** Baseline drift up to this many days is normal market/holiday cadence and stays undisclosed. */
internal const val PERIOD_DRIFT_DISCLOSURE_DAYS = 7L

private val PERIOD_DATE_FORMAT = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)
private val SPOKEN_DATE_FORMAT = DateTimeFormatter.ofPattern("dd MMMM yyyy", Locale.ENGLISH)
private val MONTH_YEAR_FORMAT = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)

/** How a trailing period's measured window relates to the requested calendar window. */
enum class PeriodDisplayState {
    /** The measured window covers the requested window (baseline within normal drift). */
    COMPLETE,
    /** The measured window covers the requested window, but its baseline NAV is early. */
    BASELINE_DRIFT,
    /** The measured window starts later (or ends earlier) than the requested window. */
    PARTIAL,
    /** No meaningful period metadata exists. */
    MISSING
}

/**
 * Normalized trailing-period metadata. [isCompletePeriod] is the domain's completeness
 * flag (never guessed for MAX); [days] falls back to the actual date span.
 */
data class PeriodMeta(
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val days: Long? = null,
    val isCompletePeriod: Boolean? = null,
    val requestedLabel: String? = null,
    val requestedMonths: Long? = null
)

/**
 * Normalizes raw period metadata:
 * - derives [PeriodMeta.requestedMonths] from the label when not supplied;
 * - treats MAX (label "MAX" case-insensitively, or a null/non-positive window) as always
 *   complete — trailing MAX metadata is never partial or drifting, even if a caller
 *   passes a false completeness flag;
 * - falls back [PeriodMeta.days] back to the actual date span;
 * - keeps an explicit `isCompletePeriod == false` as PARTIAL precedence, and otherwise
 *   derives completeness from `startDate <= endDate - months` (no late branch anywhere).
 *
 * Returns null only when every input is null.
 */
fun periodMetaOf(
    startDate: LocalDate? = null,
    endDate: LocalDate? = null,
    days: Long? = null,
    isCompletePeriod: Boolean? = null,
    requestedLabel: String? = null,
    requestedMonths: Long? = null
): PeriodMeta? {
    if (startDate == null && endDate == null && days == null &&
        isCompletePeriod == null && requestedLabel == null && requestedMonths == null
    ) {
        return null
    }

    val months = requestedMonths ?: requestedLabel?.let(::monthsForRequestedLabel)
    val isMax = requestedLabel.equals("MAX", ignoreCase = true) || months == null || months <= 0L
    val resolvedDays = days
        ?: if (startDate != null && endDate != null) ChronoUnit.DAYS.between(startDate, endDate) else null

    val complete = when {
        isMax -> true
        isCompletePeriod != null -> isCompletePeriod
        startDate != null && endDate != null -> !startDate.isAfter(endDate.minusMonths(months))
        else -> null
    }

    return PeriodMeta(
        startDate = startDate,
        endDate = endDate,
        days = resolvedDays,
        isCompletePeriod = complete,
        requestedLabel = requestedLabel,
        requestedMonths = months
    )
}

/** Adapts a domain [PeriodReturn] (with its requested window) into normalized metadata. */
fun periodMetaOf(period: PeriodReturn?, requestedLabel: String, requestedMonths: Long?): PeriodMeta? =
    period?.let {
        periodMetaOf(
            startDate = it.startDate,
            endDate = it.endDate,
            days = it.days,
            isCompletePeriod = it.isCompletePeriod,
            requestedLabel = requestedLabel,
            requestedMonths = requestedMonths
        )
    }

private fun monthsForRequestedLabel(label: String?): Long? = when (label?.trim()?.uppercase(Locale.ENGLISH)) {
    "1M" -> 1L
    "3M" -> 3L
    "6M" -> 6L
    "1Y" -> 12L
    "3Y" -> 36L
    "5Y" -> 60L
    "10Y" -> 120L
    else -> null
}

/**
 * Display state precedence: null/degenerate -> MISSING; PARTIAL > BASELINE_DRIFT
 * (> [PERIOD_DRIFT_DISCLOSURE_DAYS] early) > COMPLETE; MAX never drifts.
 */
fun periodDisplayState(meta: PeriodMeta?): PeriodDisplayState {
    if (meta == null) return PeriodDisplayState.MISSING
    if (meta.days != null && meta.days <= 0L) return PeriodDisplayState.MISSING
    if (meta.isCompletePeriod == false) return PeriodDisplayState.PARTIAL
    if (meta.isCompletePeriod == null && meta.startDate == null && meta.endDate == null) {
        return PeriodDisplayState.MISSING
    }
    val months = meta.requestedMonths
    if (months == null || months <= 0L || meta.requestedLabel.equals("MAX", ignoreCase = true)) {
        return PeriodDisplayState.COMPLETE
    }
    val start = meta.startDate ?: return PeriodDisplayState.COMPLETE
    val end = meta.endDate ?: return PeriodDisplayState.COMPLETE
    val early = earlyDriftDays(start, end, months) ?: return PeriodDisplayState.COMPLETE
    return if (early > PERIOD_DRIFT_DISCLOSURE_DAYS) PeriodDisplayState.BASELINE_DRIFT else PeriodDisplayState.COMPLETE
}

/**
 * Signed baseline drift for a trailing window: days between the actual start NAV and the
 * requested start (positive = the baseline NAV is EARLY, before the calendar target).
 * Null when the window cannot be evaluated.
 */
fun earlyDriftDays(startDate: LocalDate?, endDate: LocalDate?, requestedMonths: Long?): Long? {
    if (startDate == null || endDate == null || requestedMonths == null || requestedMonths <= 0L) return null
    return ChronoUnit.DAYS.between(startDate, endDate.minusMonths(requestedMonths))
}

/**
 * Merges defensively across legs/windows that should share one trailing window:
 * PARTIAL > BASELINE_DRIFT > COMPLETE; among partials the smallest actual window wins
 * (latest start on a tie); among drifts the largest early drift wins. Returns null when
 * every entry is null.
 */
fun mergePeriodMeta(metas: List<PeriodMeta?>): PeriodMeta? {
    val valid = metas.filterNotNull()
    if (valid.isEmpty()) return null

    val partials = valid.filter { periodDisplayState(it) == PeriodDisplayState.PARTIAL }
    if (partials.isNotEmpty()) {
        val chosen = partials.sortedWith(
            compareBy<PeriodMeta> { it.days ?: Long.MAX_VALUE }
                .thenByDescending { it.startDate ?: LocalDate.MIN }
        ).first()
        return withCombinedWindow(chosen, valid)
    }

    val drifts = valid.filter { periodDisplayState(it) == PeriodDisplayState.BASELINE_DRIFT }
    if (drifts.isNotEmpty()) {
        val chosen = drifts.maxByOrNull {
            earlyDriftDays(it.startDate, it.endDate, it.requestedMonths) ?: 0L
        } ?: return null
        return withCombinedWindow(chosen, valid)
    }

    return withCombinedWindow(valid.first(), valid)
}

private fun withCombinedWindow(chosen: PeriodMeta, valid: List<PeriodMeta>): PeriodMeta =
    chosen.copy(
        requestedLabel = chosen.requestedLabel ?: valid.firstNotNullOfOrNull { it.requestedLabel },
        requestedMonths = chosen.requestedMonths ?: valid.firstNotNullOfOrNull { it.requestedMonths }
    )

// ---- Formatting helpers ----

/** "12 Mar 2021" */
fun formatPeriodDate(date: LocalDate): String = date.format(PERIOD_DATE_FORMAT)

/** "12 March 2021" */
fun formatSpokenDate(date: LocalDate): String = date.format(SPOKEN_DATE_FORMAT)

/** "Mar 2021 → Mar 2026", or "—" when either date is missing. */
fun formatCompactMonthYearRange(startDate: LocalDate?, endDate: LocalDate?): String =
    if (startDate == null || endDate == null) {
        "—"
    } else {
        "${startDate.format(MONTH_YEAR_FORMAT)} → ${endDate.format(MONTH_YEAR_FORMAT)}"
    }

/** Compact coverage: "3.2Y", "4 mo", "29d". */
fun formatCoverage(days: Long): String = when {
    days >= 365L -> String.format(Locale.ENGLISH, "%.1fY", days / 365.25)
    days >= 30L -> "${(days / 30.4).roundToInt().coerceAtLeast(1)} mo"
    else -> "${days}d"
}

/** Spoken coverage with singular forms: "3.2 years", "4 months", "12 days". */
fun formatCoverageSpoken(days: Long): String = when {
    days >= 365L -> {
        val years = String.format(Locale.ENGLISH, "%.1f", days / 365.25)
        "$years ${if (years == "1.0") "year" else "years"}"
    }
    days >= 30L -> {
        val months = (days / 30.4).roundToInt().coerceAtLeast(1)
        "$months ${if (months == 1) "month" else "months"}"
    }
    else -> "$days ${if (days == 1L) "day" else "days"}"
}

/** Annualization disclosure for the backtest stat actually shown (XIRR for SIP, CAGR otherwise). */
fun annualizationBasisNote(isSip: Boolean): String = if (isSip) XIRR_BASIS_NOTE else CAGR_BASIS_NOTE

// ---- Trailing-period captions (all null for COMPLETE/MISSING windows) ----

/**
 * Compact tile caption: PARTIAL -> "2.9Y of 3Y" (or the badge when no days are known);
 * BASELINE_DRIFT -> "Baseline 12d early". Complete windows stay caption-free.
 */
fun periodTileCaption(meta: PeriodMeta?, requestedLabel: String, requestedMonths: Long?): String? =
    when (periodDisplayState(meta)) {
        PeriodDisplayState.PARTIAL ->
            meta?.days?.let { "${formatCoverage(it)} of $requestedLabel" } ?: PARTIAL_PERIOD_BADGE
        PeriodDisplayState.BASELINE_DRIFT ->
            "Baseline ${baselineDriftDaysOf(meta, requestedMonths)}d early"
        else -> null
    }

/**
 * Detail caption under a value row: PARTIAL -> "Since 01 Feb 2022 · 2.9Y of 3Y requested"
 * (degrading gracefully when dates or days are unknown); BASELINE_DRIFT ->
 * "(baseline 12d early)". Complete windows stay caption-free.
 */
fun periodDetailCaption(meta: PeriodMeta?, requestedLabel: String, requestedMonths: Long?): String? =
    when (periodDisplayState(meta)) {
        PeriodDisplayState.PARTIAL -> when {
            meta?.startDate != null && meta.days != null ->
                "Since ${formatPeriodDate(meta.startDate)} · ${formatCoverage(meta.days)} of $requestedLabel requested"
            meta?.days != null -> "${formatCoverage(meta.days)} of $requestedLabel requested"
            else -> PARTIAL_PERIOD_BADGE
        }
        PeriodDisplayState.BASELINE_DRIFT -> "(baseline ${baselineDriftDaysOf(meta, requestedMonths)}d early)"
        else -> null
    }

/** Calculator/result-line caption: "2.9Y of 3Y requested" or "Baseline 12d early". */
fun periodRequestedCaption(meta: PeriodMeta?, requestedLabel: String, requestedMonths: Long?): String? =
    when (periodDisplayState(meta)) {
        PeriodDisplayState.PARTIAL ->
            meta?.days?.let { "${formatCoverage(it)} of $requestedLabel requested" } ?: PARTIAL_PERIOD_BADGE
        PeriodDisplayState.BASELINE_DRIFT -> "Baseline ${baselineDriftDaysOf(meta, requestedMonths)}d early"
        else -> null
    }

/**
 * Merged accessibility text for a value plus its period caption:
 * "1Y: +12.00%. Since 01 Feb 2022 · 2.9Y of 1Y requested." / "1Y: +12.00% (baseline 12d early)".
 * COMPLETE/MISSING keeps the plain "label: value".
 */
fun periodAccessibilityText(
    label: String,
    valueText: String,
    meta: PeriodMeta?,
    requestedLabel: String,
    requestedMonths: Long?
): String {
    val base = "$label: $valueText"
    return when (periodDisplayState(meta)) {
        PeriodDisplayState.PARTIAL -> "$base. ${periodDetailCaption(meta, requestedLabel, requestedMonths)}."
        PeriodDisplayState.BASELINE_DRIFT -> "$base (baseline ${baselineDriftDaysOf(meta, requestedMonths)}d early)"
        else -> base
    }
}

/** Caption shown when a comparison value is null because the plans' windows do not overlap. */
fun insufficientCommonHistoryCaption(): String = "Insufficient common history"

/** Accessibility form of [insufficientCommonHistoryCaption]. */
fun insufficientCommonHistoryAccessibilityText(label: String): String =
    "$label: insufficient common history"

/**
 * Chart/risk range caption when the plotted window starts more than
 * [PERIOD_DRIFT_DISCLOSURE_DAYS] after the requested cutoff: discloses the actual
 * plotted window. Null for MAX or in-tolerance windows.
 */
fun rangeWindowCaption(
    firstDate: LocalDate?,
    lastDate: LocalDate?,
    rangeLabel: String,
    months: Long?
): String? {
    if (months == null || months <= 0L || firstDate == null || lastDate == null) return null
    val targetStart = lastDate.minusMonths(months)
    val lateDays = ChronoUnit.DAYS.between(targetStart, firstDate)
    if (lateDays <= PERIOD_DRIFT_DISCLOSURE_DAYS) return null
    return "Actual window ${formatPeriodDate(firstDate)} → ${formatPeriodDate(lastDate)}" +
        " · ${formatCoverage(ChronoUnit.DAYS.between(firstDate, lastDate))} of $rangeLabel selected"
}

/**
 * Suffix appended to an overlap caption when a fund's (or the common) window starts more
 * than [PERIOD_DRIFT_DISCLOSURE_DAYS] after the requested cutoff: " · 2.8Y of 3Y selected".
 */
fun overlapWindowSuffix(
    firstDate: LocalDate?,
    lastDate: LocalDate?,
    rangeLabel: String,
    months: Long?
): String {
    if (months == null || months <= 0L || firstDate == null || lastDate == null) return ""
    val targetStart = lastDate.minusMonths(months)
    val lateDays = ChronoUnit.DAYS.between(targetStart, firstDate)
    if (lateDays <= PERIOD_DRIFT_DISCLOSURE_DAYS) return ""
    return " · ${formatCoverage(ChronoUnit.DAYS.between(firstDate, lastDate))} of $rangeLabel selected"
}

private fun baselineDriftDaysOf(meta: PeriodMeta?, requestedMonths: Long?): Long =
    earlyDriftDays(meta?.startDate, meta?.endDate, requestedMonths ?: meta?.requestedMonths) ?: 0L

// ---- Capture-specific model and helpers (NEVER infer/correct completeness from MAX) ----

/**
 * Capture window metadata: requested months (null = MAX), produced monthly returns,
 * and the domain's completeness flag. MAX completeness is only ever reported, never
 * derived from the month counts.
 */
data class CaptureMeta(
    val requestedMonths: Int?,
    val actualMonths: Int?,
    val isCompletePeriod: Boolean
)

/** Badge + caption + merged accessibility text for one disclosure slot. */
data class PeriodUiText(
    val badge: String? = null,
    val caption: String? = null,
    val accessibilityText: String? = null
)

/** Adapts a domain capture result into UI metadata. */
fun captureMetaOf(result: FreefincalCaptureResult): CaptureMeta = CaptureMeta(
    requestedMonths = result.requestedMonths?.toInt(),
    actualMonths = result.totalMonths,
    isCompletePeriod = result.isCompletePeriod
)

/**
 * Merges capture metadata across funds: requested months survive only when every entry
 * shares the same non-null value; actual months take the minimum; completeness is the
 * AND of all entries. Null when every entry is null.
 */
fun mergeCaptureMeta(metas: List<CaptureMeta?>): CaptureMeta? {
    val valid = metas.filterNotNull()
    if (valid.isEmpty()) return null
    val requested = valid.mapNotNull { it.requestedMonths }
    val requestedMerged = if (requested.size == valid.size && requested.distinct().size == 1) {
        requested.first()
    } else {
        null
    }
    return CaptureMeta(
        requestedMonths = requestedMerged,
        actualMonths = valid.mapNotNull { it.actualMonths }.minOrNull(),
        isCompletePeriod = valid.all { it.isCompletePeriod }
    )
}

private fun missingMonthlyPeriodsPhrase(requested: Int?, actual: Int?): String {
    if (requested == null || actual == null) return "missing monthly periods"
    return when (val missing = (requested - actual).coerceAtLeast(0)) {
        1 -> "1 missing monthly period"
        0 -> "missing monthly periods"
        else -> "$missing missing monthly periods"
    }
}

/**
 * Single-capture disclosure: complete windows (finite or MAX) produce no text. Finite
 * partial: "11 of 12 monthly returns · 1 missing monthly period". MAX partial never
 * mentions "requested" or "of MAX": "2 monthly returns · missing monthly periods".
 */
fun capturePeriodUiText(meta: CaptureMeta?): PeriodUiText {
    if (meta == null || meta.isCompletePeriod) return PeriodUiText()
    val requested = meta.requestedMonths
    val actual = meta.actualMonths
    if (requested != null) {
        return if (actual != null) {
            val phrase = missingMonthlyPeriodsPhrase(requested, actual)
            PeriodUiText(
                badge = PARTIAL_PERIOD_BADGE,
                caption = "$actual of $requested monthly returns · $phrase",
                accessibilityText = "Partial period: $actual of $requested monthly returns, $phrase"
            )
        } else {
            PeriodUiText(
                badge = PARTIAL_PERIOD_BADGE,
                caption = "missing monthly periods",
                accessibilityText = "Partial period: missing monthly periods"
            )
        }
    }
    return if (actual != null) {
        PeriodUiText(
            badge = PARTIAL_PERIOD_BADGE,
            caption = "$actual monthly returns · missing monthly periods",
            accessibilityText = "Partial period: MAX with $actual monthly returns, missing monthly periods"
        )
    } else {
        PeriodUiText(
            badge = PARTIAL_PERIOD_BADGE,
            caption = "missing monthly periods",
            accessibilityText = "Partial period: MAX with missing monthly periods"
        )
    }
}

/**
 * Shared capture-window caption across funds. Always produces a caption when captures
 * exist: finite "60 of 60 monthly returns", MAX "MAX · 2 monthly returns", plus the
 * missing-periods phrase on partial windows; minority-partial and variance suffixes;
 * "Capture window: <dates> ·" prefix when all funds share the same window dates, else
 * "Shared window: ". The partial badge and accessibility text appear only on partial
 * merged windows. Empty when there are no captures at all.
 */
fun captureSharedWindowUiText(
    merged: CaptureMeta?,
    partialFundCount: Int,
    fundCount: Int,
    actualMonthsVary: Boolean,
    sharedDateRangeText: String? = null
): PeriodUiText {
    if (merged == null) return PeriodUiText()
    val requested = merged.requestedMonths
    val actual = merged.actualMonths
    val partial = !merged.isCompletePeriod

    val payload = buildString {
        if (requested != null) {
            append("${actual ?: "—"} of $requested monthly returns")
            if (partial) append(" · ${missingMonthlyPeriodsPhrase(requested, actual)}")
        } else {
            append("MAX")
            if (actual != null) append(" · $actual monthly returns")
            if (partial) append(" · missing monthly periods")
        }
    }
    val variance = when {
        partialFundCount in 1 until fundCount -> " · $partialFundCount of $fundCount funds partial"
        actualMonthsVary -> " · coverage varies by fund"
        else -> ""
    }
    val prefix = if (sharedDateRangeText != null) {
        "Capture window: $sharedDateRangeText · "
    } else {
        "Shared window: "
    }

    return PeriodUiText(
        badge = if (partial) PARTIAL_PERIOD_BADGE else null,
        caption = prefix + payload + variance,
        accessibilityText = if (partial) "Partial period: $payload$variance" else null
    )
}

/**
 * Per-fund "Window" matrix cell: "12 of 12 mo" / "4 mo" for complete windows,
 * "Partial · 11 of 12 mo · 1 missing" for partial ones, "—" when no capture exists.
 * When the capture's actual [startDate]/[endDate] are supplied the compact range leads
 * the cell ("Mar 2021 → Mar 2026 · 12 of 12 mo") so distinct date windows with equal
 * counts remain distinguishable. Partial cells keep [capturePeriodUiText]'s
 * accessibility text as their spoken form.
 */
fun captureWindowCellUiText(
    meta: CaptureMeta?,
    startDate: LocalDate? = null,
    endDate: LocalDate? = null
): PeriodUiText {
    if (meta == null) return PeriodUiText(caption = "—")
    val rangePrefix = if (startDate != null && endDate != null) {
        "${formatCompactMonthYearRange(startDate, endDate)} · "
    } else {
        ""
    }
    val requested = meta.requestedMonths
    val actual = meta.actualMonths
    if (meta.isCompletePeriod) {
        return when {
            requested != null && actual != null -> PeriodUiText(caption = rangePrefix + "$actual of $requested mo")
            actual != null -> PeriodUiText(caption = rangePrefix + "$actual mo")
            rangePrefix.isNotEmpty() -> PeriodUiText(caption = rangePrefix.removeSuffix(" · "))
            else -> PeriodUiText(caption = "—")
        }
    }
    val caption = when {
        requested != null && actual != null -> {
            val missing = (requested - actual).coerceAtLeast(0)
            if (missing == 0) {
                rangePrefix + "Partial · $actual of $requested mo · missing periods"
            } else {
                rangePrefix + "Partial · $actual of $requested mo · $missing missing"
            }
        }
        actual != null -> rangePrefix + "Partial · $actual mo · missing periods"
        else -> rangePrefix + "Partial · missing periods"
    }
    return PeriodUiText(caption = caption, accessibilityText = capturePeriodUiText(meta).accessibilityText)
}
