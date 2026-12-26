package com.pankajanand.historicalmf.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Single owner of period/baseline window selection.
 *
 * Every trailing window (chart hero, historical return tiles, peer ranking,
 * direct/regular gaps, 5Y backtest gates, rolling-return guards) resolves
 * through one selection policy:
 *
 * - NAV cleaning uses [FinanceMath.cleanPositiveNavByDate] (positive, sorted,
 *   last-in-input wins), the shared duplicate-date policy.
 * - The return baseline for a finite period prefers the last NAV on/before the
 *   requested start and falls back to the first NAV on/after it, each within
 *   [MAX_PERIOD_BASELINE_STALENESS_DAYS] of the requested start. A baseline
 *   found after the requested start yields an incomplete period; a severely
 *   stale window (both sides beyond tolerance) yields null.
 * - The chart/risk point slice ([Selection.rangePoints]) is a separate concept
 *   from the return baseline: it keeps points on/after the range cutoff and
 *   falls back to the last two points when fewer than two survive.
 * - Rolling-window eligibility centralizes the min-days and baseline-staleness
 *   guards used by [FinanceMath.calculateRollingReturns].
 */
internal object PeriodSelection {

    // Period-return baselines must sit close to the calendar target: this tolerates monthly
    // seed cadence plus weekends/holidays, while rejecting multi-month NAV gaps as stale.
    const val MAX_PERIOD_BASELINE_STALENESS_DAYS = 45L
    // Rolling windows need roughly a month of NAV coverage per window month, with a floor
    // for the shortest windows; a baseline may sit at most 65 days before the requested
    // start, rejecting multi-month stale gaps without discarding weekend/holiday drift.
    const val ROLLING_MIN_DAYS_PER_MONTH = 25L
    const val MIN_ROLLING_PERIOD_DAYS = 15L
    const val MAX_ROLLING_BASELINE_STALENESS_DAYS = 65L

    /**
     * One selection result: the requested calendar window (null when there is no
     * usable data), the resolved [PeriodReturn] (null when no baseline sits within
     * tolerance of the requested start), and the chart/risk point slice. The return
     * baseline and [rangePoints] are deliberately separate concepts: a range may
     * plot from the cutoff while its return is measured from a slightly earlier NAV.
     */
    data class Selection(
        val requestedStartDate: LocalDate?,
        val requestedEndDate: LocalDate?,
        val periodReturn: PeriodReturn?,
        val rangePoints: List<NavPoint>
    )

    /**
     * Selects a [TimeRange] window on [rawPoints]: the resolved period return plus
     * the chart/risk point slice for the range. MAX measures the actual first-to-last
     * clean NAV (annualizing only past one year) with the requested dates equal to
     * the actual ones, so it is always complete. Finite ranges end at the latest
     * clean NAV with the requested start [months] earlier.
     */
    fun selectRange(rawPoints: List<NavPoint>, range: TimeRange): Selection {
        val sorted = FinanceMath.cleanPositiveNavByDate(rawPoints)
        if (sorted.isEmpty()) return Selection(null, null, null, emptyList())

        val months = range.months
        if (months == null) {
            val start = sorted.first()
            val end = sorted.last()
            return Selection(
                requestedStartDate = start.date,
                requestedEndDate = end.date,
                periodReturn = buildPeriodReturn(
                    start = start,
                    end = end,
                    annualize = ChronoUnit.DAYS.between(start.date, end.date) >= 365L,
                    requestedStartDate = start.date,
                    requestedEndDate = end.date,
                    isCompletePeriod = true
                ),
                rangePoints = sorted
            )
        }

        val end = sorted.last()
        val requestedStart = requestedStartDate(end.date, months)
        // Chart/risk slicing is independent of the return baseline: keep points
        // on/after the cutoff, falling back to the last two points when sparse.
        val cutoff = requestedStart
        val filtered = sorted.filter { !it.date.isBefore(cutoff) }
        val rangePoints = if (filtered.size >= 2) filtered else sorted.takeLast(minOf(2, sorted.size))
        return Selection(
            requestedStartDate = requestedStart,
            requestedEndDate = end.date,
            periodReturn = selectFinitePeriodOnCleanedPoints(sorted, months),
            rangePoints = rangePoints
        )
    }

    /**
     * Resolves a trailing [months]-long period ending at the latest clean NAV of
     * [rawPoints], with the shared ±[MAX_PERIOD_BASELINE_STALENESS_DAYS] baseline
     * tolerance. Null when fewer than two clean NAVs exist or no baseline is close
     * enough to the requested start.
     */
    fun selectFinitePeriod(rawPoints: List<NavPoint>, months: Long): PeriodReturn? =
        selectFinitePeriodOnCleanedPoints(FinanceMath.cleanPositiveNavByDate(rawPoints), months)

    /**
     * Same as [selectFinitePeriod] for an already-cleaned series, so callers that
     * clean once (e.g. [FinanceMath.calculateReturnsSummary]) resolve each period
     * exactly once and reuse the same [PeriodReturn] for scalars and metadata.
     */
    fun selectFinitePeriodOnCleanedPoints(points: List<NavPoint>, months: Long): PeriodReturn? {
        if (points.size < 2) return null
        val end = points.last()
        val requestedStart = requestedStartDate(end.date, months)
        val start = findBaseline(points, requestedStart) ?: return null
        return buildPeriodReturn(
            start = start,
            end = end,
            annualize = months > 12L,
            requestedStartDate = requestedStart,
            requestedEndDate = end.date,
            isCompletePeriod = !start.date.isAfter(requestedStart)
        )
    }

    /**
     * Prefers the conventional on-or-before baseline; falls back to the first NAV
     * on/after the requested start when the prior NAV is stale (sparse history) or
     * history begins just after it. Returns null when both sides are beyond
     * [MAX_PERIOD_BASELINE_STALENESS_DAYS].
     */
    private fun findBaseline(points: List<NavPoint>, requestedStartDate: LocalDate): NavPoint? {
        fun withinTolerance(point: NavPoint?): Boolean =
            point != null &&
                abs(ChronoUnit.DAYS.between(requestedStartDate, point.date)) <= MAX_PERIOD_BASELINE_STALENESS_DAYS

        val before = points.lastOrNull { !it.date.isAfter(requestedStartDate) }
        if (withinTolerance(before)) return before
        val after = points.firstOrNull { !it.date.isBefore(requestedStartDate) }
        if (withinTolerance(after)) return after
        return null
    }

    /**
     * Window-coverage gate for backtests that must span the full requested
     * [months] ending exactly at [endDate] on already-cleaned points: the history
     * must not start after the requested start, and the first NAV on/after the
     * requested start must sit within [MAX_PERIOD_BASELINE_STALENESS_DAYS] of it
     * (a sparse gap straddling the start would silently shrink the window).
     */
    fun hasFullWindowCoverage(cleanPoints: List<NavPoint>, endDate: LocalDate, months: Long): Boolean {
        val requestedStart = requestedStartDate(endDate, months)
        val firstOnOrAfter = cleanPoints.firstOrNull { !it.date.isBefore(requestedStart) } ?: return false
        return !cleanPoints.first().date.isAfter(requestedStart) &&
            ChronoUnit.DAYS.between(requestedStart, firstOnOrAfter.date) <= MAX_PERIOD_BASELINE_STALENESS_DAYS
    }

    // ---- Rolling-window eligibility (shared by FinanceMath.calculateRollingReturns) ----

    /** Requested rolling start for a window of [months] ending at [endDate]. */
    fun requestedStartDate(endDate: LocalDate, months: Long): LocalDate = endDate.minusMonths(months)

    fun isOnOrBeforeRequestedStart(candidateDate: LocalDate, requestedStartDate: LocalDate): Boolean =
        !candidateDate.isAfter(requestedStartDate)

    /**
     * A rolling window's baseline NAV is eligible when it does not start after the
     * requested start, spans at least ~[ROLLING_MIN_DAYS_PER_MONTH] days per window
     * month (floored at [MIN_ROLLING_PERIOD_DAYS]), and sits at most
     * [MAX_ROLLING_BASELINE_STALENESS_DAYS] before the requested start.
     */
    fun isEligibleRollingBaseline(
        start: NavPoint,
        end: NavPoint,
        requestedStartDate: LocalDate,
        months: Long
    ): Boolean {
        if (start.date.isAfter(requestedStartDate)) return false
        val days = ChronoUnit.DAYS.between(start.date, end.date)
        val minDays = (months * ROLLING_MIN_DAYS_PER_MONTH).coerceAtLeast(MIN_ROLLING_PERIOD_DAYS)
        if (days < minDays) return false
        val gap = ChronoUnit.DAYS.between(start.date, requestedStartDate)
        return gap <= MAX_ROLLING_BASELINE_STALENESS_DAYS
    }

    private fun buildPeriodReturn(
        start: NavPoint,
        end: NavPoint,
        annualize: Boolean,
        requestedStartDate: LocalDate,
        requestedEndDate: LocalDate,
        isCompletePeriod: Boolean
    ): PeriodReturn? {
        val days = ChronoUnit.DAYS.between(start.date, end.date)
        if (days <= 0L) return null
        val absolute = FinanceMath.calculateAbsoluteReturn(start.nav, end.nav) ?: return null
        val cagr = if (days >= 365L) FinanceMath.calculateCagr(start.nav, end.nav, days) else null
        val reported = if (annualize) cagr ?: return null else absolute
        return PeriodReturn(
            startDate = start.date,
            endDate = end.date,
            days = days,
            startNav = start.nav,
            endNav = end.nav,
            absoluteReturnPercent = absolute,
            cagrPercent = cagr,
            returnPercent = reported,
            isAnnualized = annualize,
            requestedStartDate = requestedStartDate,
            requestedEndDate = requestedEndDate,
            isCompletePeriod = isCompletePeriod
        )
    }
}
