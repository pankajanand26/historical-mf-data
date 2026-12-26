package com.pankajanand.historicalmf.domain

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Collapses equal keys to the last occurrence in input order (last-in-input wins) and returns
 * the values sorted by key. `associateBy` overwrites an existing key's value with later items
 * (the map keeps the key's first-insertion position, but the stored value is the last one); the
 * final sort makes key order explicit. Shared by NAV series and derived chart points so every
 * duplicate-date resolution follows one policy.
 */
internal fun <T, K : Comparable<K>> dedupeLastWinsSortedBy(
    items: List<T>,
    keySelector: (T) -> K
): List<T> =
    items.associateBy(keySelector)
        .values
        .sortedBy(keySelector)

/** Sanitizes derived rolling-return points for charts: finite returns, sorted unique endDate. */
internal fun cleanRollingReturnPoints(points: List<RollingReturnPoint>): List<RollingReturnPoint> =
    dedupeLastWinsSortedBy(
        points.filter { it.returnPercent.isFinite() }
    ) { it.endDate }

/** Sanitizes derived drawdown points for charts: finite fields, sorted unique date. */
internal fun cleanDrawdownPoints(points: List<DrawdownPoint>): List<DrawdownPoint> =
    dedupeLastWinsSortedBy(
        points.filter {
            it.drawdownPercent.isFinite() && it.peakNav.isFinite() && it.nav.isFinite()
        }
    ) { it.date }

/** Sanitizes derived simulation points for charts: finite values, sorted unique date. */
internal fun cleanSimulationPoints(points: List<SimulationPoint>): List<SimulationPoint> =
    dedupeLastWinsSortedBy(
        points.filter { it.invested.isFinite() && it.value.isFinite() }
    ) { it.date }

/**
 * NAV-based mutual fund calculations.
 *
 * Every return, CAGR, XIRR, volatility, drawdown and capture calculation here operates on
 * a NAV series. Only Growth-option NAVs approximate total return; IDCW/Bonus NAVs drop on
 * distributions/bonus issues that are absent from AMFI history. Callers must gate
 * return analytics with [Scheme.supportsTotalReturnAnalytics] so non-Growth plans are
 * labelled/shown as NAV price history rather than treated as total returns.
 *
 * Annualization conventions (kept deliberately separate):
 * - CAGR and XIRR discount ACTUAL elapsed days over 365 — the Excel / standard XIRR
 *   convention ([RETURN_DAYS_PER_YEAR]); a leap-year span is 366/365 years.
 * - Volatility/downside-deviation annualize the observation frequency with a 365.25
 *   average-year sampling rate (periods per year from the average NAV gap).
 * - freefincal capture/consistency CAGRs keep their monthly (prod)^(12/N) compounding.
 * - Duration display (Fall/Recovery/Total underwater time) uses 365.25 average years.
 * Sharpe/Sortino/Calmar shift slightly with the CAGR convention; nothing is persisted,
 * so no data migration is involved.
 *
 * Every NAV series helper applies one duplicate-date policy: non-positive/non-finite NAVs are
 * ignored first, then the last valid point for a date wins ([cleanPositiveNavByDate], sorted via
 * [dedupeLastWinsSortedBy]). This matches chart interpolation/plotting and, for valid ingested
 * NAVs, the storage boundary where `nav_data` is keyed by `(scheme_code, date)` and ingested
 * with `INSERT OR REPLACE`.
 */
object FinanceMath {

    /** Days per year used to discount CAGR/XIRR cash flows: actual elapsed days ÷ 365 (Excel/standard XIRR convention). */
    const val RETURN_DAYS_PER_YEAR = 365.0

    // ~1 year allowing for weekend/holiday drift at a calendar-year range boundary.
    private const val MIN_RISK_RATIO_DAYS = 360L
    private const val MIN_RISK_RATIO_OBSERVATIONS = 5
    // Maximum forward gap (weekend + public holidays) for a SIP installment falling on a non-NAV day.
    private const val MAX_SIP_FORWARD_NAV_DAYS = 5L
    // Period-return baselines must sit close to the calendar target: this tolerates monthly
    // seed cadence plus weekends/holidays, while rejecting multi-month NAV gaps as stale.
    // The value is owned by PeriodSelection (single ownership of period/baseline selection);
    // this public const stays as the alias existing callers (peer-returns SQL window,
    // calendar-year boundaries) and tests were written against.
    const val MAX_PERIOD_BASELINE_STALENESS_DAYS = PeriodSelection.MAX_PERIOD_BASELINE_STALENESS_DAYS
    // Weekend/holiday drift allowed at an exact calendar boundary (Jan 1 / Dec 31): a first
    // NAV a few days after Jan 1, or a last NAV a few days before Dec 31, still covers the
    // boundary. Mid-month starts/ends exceed this and stay partial.
    private const val MAX_CALENDAR_BOUNDARY_DRIFT_DAYS = 7L
    // Consecutive month representatives (last NAV of each month) must sit roughly one month
    // apart. Below MIN the pair is a within-month fragment; above MAX it spans multiple
    // months. Bounds carry margin around observed cadences (daily month-ends ~26-35 days;
    // bundled seed spans 20-44 days) so a small cadence shift does not null legitimate cells.
    private const val MIN_MONTHLY_REPRESENTATIVE_SPAN_DAYS = 18L
    private const val MAX_MONTHLY_REPRESENTATIVE_SPAN_DAYS = 48L

    fun calculateAbsoluteReturn(startNav: Double, endNav: Double): Double? {
        if (startNav <= 0.0 || endNav < 0.0) return null
        return ((endNav - startNav) / startNav) * 100.0
    }

    /**
     * Compound annual growth rate over the ACTUAL elapsed days, discounted at
     * [RETURN_DAYS_PER_YEAR] = 365 days per year (Excel/standard XIRR convention):
     * a 366-day leap span is 366/365 years, not 366/365.25.
     */
    fun calculateCagr(startNav: Double, endNav: Double, days: Long): Double? {
        if (startNav <= 0.0 || endNav <= 0.0 || days <= 0L) return null
        val years = days / RETURN_DAYS_PER_YEAR
        return ((endNav / startNav).pow(1.0 / years) - 1.0) * 100.0
    }

    /**
     * Returns the highest positive finite NAV strictly before [beforeDate], used as the
     * pre-window ATH drawdown baseline. Non-positive/non-finite NAVs are ignored first, then
     * duplicate dates follow [cleanPositiveNavByDate] (last-in-input wins among valid points).
     */
    fun findAthPeakBefore(rawPoints: List<NavPoint>, beforeDate: LocalDate): NavPoint? =
        cleanPositiveNavByDate(rawPoints)
            .filter { it.date.isBefore(beforeDate) }
            .maxByOrNull { it.nav }

    /**
     * Chart/risk point slice for [range]: points on/after the cutoff (latest clean
     * NAV minus [TimeRange.months]), falling back to the last two points when
     * fewer than two survive. MAX returns the full cleaned series. Delegates to
     * [PeriodSelection.selectRange], whose range slice is independent of the
     * return baseline used by [calculateRangeReturn] for the same range.
     */
    fun filterByRange(points: List<NavPoint>, range: TimeRange): List<NavPoint> =
        selectRange(points, range).rangePoints

    /**
     * One range selection: the chart/risk point slice plus the resolved period return
     * for the same range, so screens resolve a selected range exactly once instead of
     * re-filtering and re-baselining the same series separately.
     */
    data class RangeSelection(
        val rangePoints: List<NavPoint>,
        val periodReturn: PeriodReturn?
    )

    /**
     * Public range selection for screens: returns both [filterByRange]'s point slice
     * and [calculateRangeReturn]'s period return from one shared selection pass.
     */
    fun selectRange(points: List<NavPoint>, range: TimeRange): RangeSelection {
        val selection = PeriodSelection.selectRange(points, range)
        return RangeSelection(rangePoints = selection.rangePoints, periodReturn = selection.periodReturn)
    }

    fun calculatePeriodReturnDetails(points: List<NavPoint>, months: Long): PeriodReturn? =
        PeriodSelection.selectFinitePeriod(points, months)

    fun calculatePeriodReturn(points: List<NavPoint>, months: Long): Pair<Double, Long>? {
        val detail = calculatePeriodReturnDetails(points, months) ?: return null
        return detail.returnPercent to detail.days
    }

    /**
     * Shared period-return helper for the chart hero and historical returns tiles.
     * Uses the same baseline rules as [calculateReturnsSummary] for every finite
     * range, and for MAX measures the actual first-to-last clean NAV window.
     */
    fun calculateRangeReturn(points: List<NavPoint>, range: TimeRange): PeriodReturn? =
        selectRange(points, range).periodReturn

    fun calculateReturnsSummary(rawPoints: List<NavPoint>): ReturnsSummary {
        val points = cleanPositiveNavByDate(rawPoints)
        if (points.size < 2) return ReturnsSummary()

        val first = points.first()
        val last = points.last()
        val totalDays = ChronoUnit.DAYS.between(first.date, last.date)
        val maxIsAnnualized = totalDays >= 365L
        val maxReturn = if (maxIsAnnualized) {
            calculateCagr(first.nav, last.nav, totalDays)
        } else {
            calculateAbsoluteReturn(first.nav, last.nav)
        }

        // Resolve each finite period once; the scalar tile and the per-period
        // metadata entry come from the same PeriodReturn instance.
        val periodReturns = LinkedHashMap<TimeRange, PeriodReturn>()
        fun period(range: TimeRange): PeriodReturn? {
            val detail = PeriodSelection.selectFinitePeriodOnCleanedPoints(points, range.months!!)
            if (detail != null) periodReturns[range] = detail
            return detail
        }

        return ReturnsSummary(
            oneMonth = period(TimeRange.ONE_MONTH)?.returnPercent,
            threeMonths = period(TimeRange.THREE_MONTHS)?.returnPercent,
            sixMonths = period(TimeRange.SIX_MONTHS)?.returnPercent,
            oneYear = period(TimeRange.ONE_YEAR)?.returnPercent,
            threeYearsCagr = period(TimeRange.THREE_YEARS)?.returnPercent,
            fiveYearsCagr = period(TimeRange.FIVE_YEARS)?.returnPercent,
            maxReturn = maxReturn,
            maxIsAnnualized = maxIsAnnualized,
            periodReturns = periodReturns,
            // Top-level metadata describes MAX: actual first/last clean NAV and
            // elapsed days. A populated summary always covers its own MAX window.
            startDate = first.date,
            endDate = last.date,
            days = totalDays,
            isCompletePeriod = true
        )
    }

    /**
     * Returns the trailing 1Y/3Y/5Y summary measured at [endDate], truncating any points after
     * it. Returns null when the series has fewer than two positive NAVs up to [endDate] or no
     * NAV exactly on [endDate], so stale/misaligned peers are excluded instead of being ranked
     * over a different window. The end date is exact; each period's baseline uses the same
     * [MAX_PERIOD_BASELINE_STALENESS_DAYS] tolerance as [calculateReturnsSummary].
     */
    fun calculateReturnsSummaryEndingOn(
        rawPoints: List<NavPoint>,
        endDate: LocalDate
    ): ReturnsSummary? {
        val points = cleanPositiveNavByDate(rawPoints).filter { !it.date.isAfter(endDate) }
        if (points.size < 2 || points.last().date != endDate) return null
        return calculateReturnsSummary(points)
    }

    /**
     * Computes category peer ranking/averages over [peerHistories] aligned to the target's
     * latest positive NAV date. Peers without a NAV on that exact common end date (stale) are
     * excluded, future peer points are truncated, and the target is never included in the peer
     * averages. [CategoryPeerStats.totalPeers] counts the aligned comparison universe including
     * the target; per-period totals count funds that actually have that period's return.
     */
    fun computeCategoryPeerStats(
        targetHistory: List<NavPoint>,
        peerHistories: List<List<NavPoint>>
    ): CategoryPeerStats? {
        val commonEndDate = cleanPositiveNavByDate(targetHistory).lastOrNull()?.date ?: return null
        val targetSummary = calculateReturnsSummaryEndingOn(targetHistory, commonEndDate)
        val targetReturns = targetSummary ?: ReturnsSummary()
        // Only count the target in the aligned universe when it actually has a rankable
        // (>=2 positive NAVs ending on the common date) summary.
        val targetInUniverse = if (targetSummary != null) 1 else 0
        val peerSummaries = peerHistories.mapNotNull { history ->
            val summary = calculateReturnsSummaryEndingOn(history, commonEndDate) ?: return@mapNotNull null
            val hasPeriod = summary.oneYear != null || summary.threeYearsCagr != null || summary.fiveYearsCagr != null
            if (hasPeriod) summary else null
        }

        val peer1Y = peerSummaries.mapNotNull { it.oneYear }
        val peer3Y = peerSummaries.mapNotNull { it.threeYearsCagr }
        val peer5Y = peerSummaries.mapNotNull { it.fiveYearsCagr }
        val target1Y = targetReturns.oneYear
        val target3Y = targetReturns.threeYearsCagr
        val target5Y = targetReturns.fiveYearsCagr

        val universe1Y = if (target1Y != null) peer1Y + target1Y else peer1Y
        val universe3Y = if (target3Y != null) peer3Y + target3Y else peer3Y
        val universe5Y = if (target5Y != null) peer5Y + target5Y else peer5Y
        val (r1, t1, p1) = computeRankAndTopPercent(target1Y, universe1Y)
        val (r3, t3, p3) = computeRankAndTopPercent(target3Y, universe3Y)
        val (r5, t5, p5) = computeRankAndTopPercent(target5Y, universe5Y)

        return CategoryPeerStats(
            totalPeers = peerSummaries.size + targetInUniverse,
            rank1Y = r1,
            total1Y = t1,
            topPercent1Y = p1,
            rank3Y = r3,
            total3Y = t3,
            topPercent3Y = p3,
            rank5Y = r5,
            total5Y = t5,
            topPercent5Y = p5,
            categoryAvg1Y = peer1Y.takeIf { it.isNotEmpty() }?.average(),
            categoryAvg3Y = peer3Y.takeIf { it.isNotEmpty() }?.average(),
            categoryAvg5Y = peer5Y.takeIf { it.isNotEmpty() }?.average()
        )
    }

    /**
     * Computes return and risk metrics for [rawPoints].
     *
     * When [baselinePeak] is positive and strictly greater than the first NAV in [rawPoints],
     * drawdown fields (max drawdown, peak/trough/recovery dates and durations, Ulcer Index) are
     * measured relative to that pre-window peak, matching [calculateDrawdownSeries]. If the
     * baseline equals the first NAV, the in-window date wins (latest peak occurrence), and a
     * baseline at or below the first NAV has no effect. [baselinePeakDate] supplies the peak date;
     * when omitted it falls back to the first window date. Return-based ratios (Sharpe/Sortino)
     * stay window-based, and Calmar is null when a baseline is applied because its numerator and
     * denominator would otherwise use different bases.
     *
     * Sharpe, Sortino and Calmar are null unless the window spans at least ~1 year (360 days) and
     * has at least five distinct positive-NAV observations.
     */
    fun calculateRiskMetrics(
        rawPoints: List<NavPoint>,
        riskFreeRatePercent: Double = 6.5,
        baselinePeak: Double? = null,
        baselinePeakDate: LocalDate? = null
    ): RiskMetrics {
        val points = cleanPositiveNavByDate(rawPoints)
        if (points.isEmpty()) return RiskMetrics()

        val effectiveBaseline = baselinePeak?.takeIf { it > 0.0 }
        val baselineApplied = effectiveBaseline != null && effectiveBaseline > points.first().nav
        var high = Double.MIN_VALUE
        var low = Double.MAX_VALUE
        var peakNav = points.first().nav
        var peakDate = points.first().date
        if (baselineApplied) {
            peakNav = effectiveBaseline!!
            peakDate = baselinePeakDate ?: points.first().date
        }

        var maxDrawdown = 0.0
        var ddPeakDate = peakDate
        var ddTroughDate = points.first().date
        var ddPeakNav = peakNav

        for (p in points) {
            if (p.nav > high) high = p.nav
            if (p.nav < low) low = p.nav
            if (p.nav >= peakNav) {
                peakNav = p.nav
                peakDate = p.date
            }
            if (peakNav > 0.0) {
                val dd = ((p.nav - peakNav) / peakNav) * 100.0
                if (dd < maxDrawdown) {
                    maxDrawdown = dd
                    ddPeakDate = peakDate
                    ddTroughDate = p.date
                    ddPeakNav = peakNav
                }
            }
        }

        // Find recovery date (first date strictly after trough where NAV >= ddPeakNav)
        var recoveryDate: LocalDate? = null
        var peakToTroughDays: Long? = null
        var troughToRecoveryDays: Long? = null
        var recoveryDays: Long? = null
        val isRecovered: Boolean
        if (maxDrawdown < -0.01) {
            peakToTroughDays = ChronoUnit.DAYS.between(ddPeakDate, ddTroughDate)
            val recPoint = points.firstOrNull { it.date.isAfter(ddTroughDate) && it.nav >= ddPeakNav }
            if (recPoint != null) {
                recoveryDate = recPoint.date
                troughToRecoveryDays = ChronoUnit.DAYS.between(ddTroughDate, recPoint.date)
                recoveryDays = ChronoUnit.DAYS.between(ddPeakDate, recPoint.date)
                isRecovered = true
            } else {
                troughToRecoveryDays = ChronoUnit.DAYS.between(ddTroughDate, points.last().date)
                recoveryDays = ChronoUnit.DAYS.between(ddPeakDate, points.last().date)
                isRecovered = false
            }
        } else {
            isRecovered = true
        }

        var volatility: Double? = null
        var downsideDeviation: Double? = null
        var sharpeRatio: Double? = null
        var sortinoRatio: Double? = null
        var calmarRatio: Double? = null

        val totalDays = ChronoUnit.DAYS.between(points.first().date, points.last().date)
        // Risk ratios need ~1 year of history; shorter periods are not annualized.
        val annualizedReturn = if (totalDays >= MIN_RISK_RATIO_DAYS) {
            calculateCagr(points.first().nav, points.last().nav, totalDays)
        } else null

        if (points.size >= 5) {
            val logReturns = ArrayList<Double>(points.size - 1)
            val dayGaps = ArrayList<Long>(points.size - 1)
            for (i in 1 until points.size) {
                val prev = points[i - 1]
                val curr = points[i]
                val gap = ChronoUnit.DAYS.between(prev.date, curr.date)
                if (prev.nav > 0.0 && curr.nav > 0.0 && gap > 0L) {
                    logReturns.add(ln(curr.nav / prev.nav))
                    dayGaps.add(gap)
                }
            }
            if (logReturns.size >= 4) {
                val mean = logReturns.average()
                val variance = logReturns.sumOf { (it - mean).pow(2) } / (logReturns.size - 1)
                val avgGapDays = dayGaps.average()
                // Sampling annualization (NOT return discounting): a 365.25-day average
                // year converts the observation frequency to periods per year.
                val periodsPerYear = (365.25 / avgGapDays).coerceIn(1.0, 252.0)
                val vol = sqrt(variance * periodsPerYear) * 100.0
                volatility = vol

                val rfPerPeriod = ln(1.0 + riskFreeRatePercent / 100.0) / periodsPerYear
                val downsideSq = logReturns.sumOf { r ->
                    val diff = r - rfPerPeriod
                    if (diff < 0.0) diff * diff else 0.0
                } / logReturns.size
                val dDev = sqrt(downsideSq * periodsPerYear) * 100.0
                downsideDeviation = dDev

                if (annualizedReturn != null && vol > 1e-6) {
                    sharpeRatio = (annualizedReturn - riskFreeRatePercent) / vol
                }
                if (annualizedReturn != null && dDev > 1e-6) {
                    sortinoRatio = (annualizedReturn - riskFreeRatePercent) / dDev
                }
            }
        }

        if (!baselineApplied && annualizedReturn != null && points.size >= MIN_RISK_RATIO_OBSERVATIONS && abs(maxDrawdown) > 0.01) {
            calmarRatio = annualizedReturn / abs(maxDrawdown)
        }

        val ulcerIndex = calculateUlcerIndex(points, baselinePeak = effectiveBaseline)

        return RiskMetrics(
            periodHigh = if (high == Double.MIN_VALUE) null else high,
            periodLow = if (low == Double.MAX_VALUE) null else low,
            annualizedVolatility = volatility,
            downsideDeviation = downsideDeviation,
            sharpeRatio = sharpeRatio,
            sortinoRatio = sortinoRatio,
            calmarRatio = calmarRatio,
            ulcerIndex = ulcerIndex,
            maxDrawdown = maxDrawdown,
            maxDrawdownPeakDate = if (maxDrawdown < -0.01) ddPeakDate else null,
            maxDrawdownTroughDate = if (maxDrawdown < -0.01) ddTroughDate else null,
            maxDrawdownRecoveryDate = recoveryDate,
            peakToTroughDays = peakToTroughDays,
            troughToRecoveryDays = troughToRecoveryDays,
            recoveryDays = recoveryDays,
            isDrawdownRecovered = isRecovered
        )
    }

    /**
     * Peter Martin & Byron McCann Ulcer Index (as used in freefincal's Downside Protection Calculator).
     * UI = sqrt(mean(drawdown_pct^2)). Lower values mean less investor stress.
     * [baselinePeak] optionally supplies a pre-window ATH as the initial drawdown reference,
     * matching [calculateDrawdownSeries].
     */
    fun calculateUlcerIndex(
        rawPoints: List<NavPoint>,
        baselinePeak: Double? = null
    ): Double? {
        val dd = calculateDrawdownSeries(rawPoints, baselinePeak)
        if (dd.size < 2) return null
        val meanSq = dd.sumOf { it.drawdownPercent * it.drawdownPercent } / dd.size.toDouble()
        return sqrt(meanSq)
    }

    private data class AlignedMonthlyReturn(
        val fundReturn: Double,
        val benchmarkReturn: Double
    )

    private data class AlignedMonthlyReturns(
        val returns: List<AlignedMonthlyReturn>,
        val fundStartDate: LocalDate,
        val fundEndDate: LocalDate,
        val benchStartDate: LocalDate,
        val benchEndDate: LocalDate,
        /** Monthly returns a fully covered window would produce. */
        val expectedReturns: Long
    )

    /**
     * Positive finite NAVs with duplicate dates collapsed last-in-input-wins (via
     * [dedupeLastWinsSortedBy]), the shared policy used by series analytics, month-end alignment
     * and chart tooltips. Non-positive or non-finite (NaN/±Infinity) NAVs are ignored before
     * dedupe so an invalid later row never shadows a valid point.
     */
    fun cleanPositiveNavByDate(raw: List<NavPoint>): List<NavPoint> =
        dedupeLastWinsSortedBy(raw.filter { it.nav > 0.0 && it.nav.isFinite() }) { it.date }

    private fun lastNavByYearMonth(raw: List<NavPoint>): Map<YearMonth, NavPoint> =
        cleanPositiveNavByDate(raw)
            .groupBy { YearMonth.from(it.date) }
            .mapValues { it.value.last() }

    /**
     * Returns the shared calendar months within the requested window, or null when the
     * window is not actually covered by the common history (so callers never silently
     * fall back to a longer period under a shorter label).
     */
    private fun filterCommonMonthsForPeriod(
        commonMonths: List<YearMonth>,
        periodMonths: Long?
    ): List<YearMonth>? {
        if (commonMonths.size < 3) return null
        if (periodMonths == null) return commonMonths
        val cutoff = commonMonths.last().minusMonths(periodMonths)
        val filtered = commonMonths.filter { !it.isBefore(cutoff) }
        if (filtered.size < 3 || filtered.first() != cutoff) return null
        return filtered
    }

    /**
     * Builds aligned month-end (month -> last available NAV) maps for both series and returns
     * ordered monthly simple return pairs. Only consecutive calendar months are paired; a
     * multi-month gap is skipped because [compoundedCagrPct] annualizes each observation as
     * exactly one month. Returns null when the requested window is not covered.
     */
    private fun computeAlignedMonthlyReturns(
        fundHistory: List<NavPoint>,
        benchHistory: List<NavPoint>,
        periodMonths: Long? = null
    ): AlignedMonthlyReturns? {
        val fByYm = lastNavByYearMonth(fundHistory)
        val bByYm = lastNavByYearMonth(benchHistory)

        val commonMonths = fByYm.keys.intersect(bByYm.keys).sorted()
        val filteredMonths = filterCommonMonthsForPeriod(commonMonths, periodMonths) ?: return null
        // A fully covered window produces exactly the requested number of returns;
        // MAX's ceiling is the calendar month span of the covered window, so any
        // skipped interior month is detectable as an incomplete period.
        val expectedReturns = periodMonths
            ?: ChronoUnit.MONTHS.between(filteredMonths.first(), filteredMonths.last())

        val returns = ArrayList<AlignedMonthlyReturn>(filteredMonths.size - 1)
        var fundStartDate: LocalDate? = null
        var benchStartDate: LocalDate? = null
        var fundEndDate: LocalDate? = null
        var benchEndDate: LocalDate? = null
        for (i in 1 until filteredMonths.size) {
            val prevYm = filteredMonths[i - 1]
            val currYm = filteredMonths[i]
            // Only pair consecutive months; a 2-month return is not a monthly return.
            if (ChronoUnit.MONTHS.between(prevYm, currYm) != 1L) continue
            val fPrev = fByYm.getValue(prevYm)
            val fCurr = fByYm.getValue(currYm)
            val bPrev = bByYm.getValue(prevYm)
            val bCurr = bByYm.getValue(currYm)
            if (fPrev.nav <= 0.0 || bPrev.nav <= 0.0) continue
            val rf = (fCurr.nav - fPrev.nav) / fPrev.nav
            val rb = (bCurr.nav - bPrev.nav) / bPrev.nav
            if (fundStartDate == null) {
                fundStartDate = fPrev.date
                benchStartDate = bPrev.date
            }
            fundEndDate = fCurr.date
            benchEndDate = bCurr.date
            returns.add(AlignedMonthlyReturn(rf, rb))
        }
        return AlignedMonthlyReturns(
            returns = returns,
            fundStartDate = fundStartDate ?: return null,
            fundEndDate = fundEndDate ?: return null,
            benchStartDate = benchStartDate ?: return null,
            benchEndDate = benchEndDate ?: return null,
            expectedReturns = expectedReturns
        )
    }

    /**
     * Freefincal EXACT methodology (https://freefincal.com/mutual-fund-downside-protection-calculator/):
     * - Uses consecutive aligned monthly returns between fund and benchmark.
     * - Up-months: benchmark return >= 0. Down-months: benchmark return < 0.
     * - Upside CAGR = (product(1 + r_i) for up-months)^(12 / N_up) - 1.
     * - Downside CAGR = (product(1 + r_i) for down-months)^(12 / N_down) - 1.
     * - Upside Capture Ratio (%) = (Fund Upside CAGR / Bench Upside CAGR) * 100.
     * - Downside Capture Ratio (%) = (Fund Downside CAGR / Bench Downside CAGR) * 100.
     * - Capture Ratio = Upside Capture Ratio / Downside Capture Ratio, or null when
     *   Downside Capture Ratio <= 0 (freefincal notes negative DCR is not comparable).
     */
    fun calculateFreefincalCapture(
        fundCode: Int,
        fundName: String,
        fundHistory: List<NavPoint>,
        benchmarkCode: Int,
        benchmarkName: String,
        benchmarkHistory: List<NavPoint>,
        periodLabel: String,
        periodMonths: Long? = null
    ): FreefincalCaptureResult? {
        val aligned = computeAlignedMonthlyReturns(fundHistory, benchmarkHistory, periodMonths)
            ?: return null
        val monthly = aligned.returns
        if (monthly.size < 2) return null

        val upMonths = monthly.filter { it.benchmarkReturn >= 0.0 }
        val downMonths = monthly.filter { it.benchmarkReturn < 0.0 }

        fun compoundedCagrPct(rets: List<Double>): Double? {
            if (rets.isEmpty()) return null
            var prod = 1.0
            for (r in rets) {
                val factor = 1.0 + r
                if (factor <= 0.0) return -100.0
                prod *= factor
            }
            val cagr = prod.pow(12.0 / rets.size.toDouble()) - 1.0
            return cagr * 100.0
        }

        val fundUpCagr = compoundedCagrPct(upMonths.map { it.fundReturn })
        val benchUpCagr = compoundedCagrPct(upMonths.map { it.benchmarkReturn })
        val fundDownCagr = compoundedCagrPct(downMonths.map { it.fundReturn })
        val benchDownCagr = compoundedCagrPct(downMonths.map { it.benchmarkReturn })

        val ucr = if (fundUpCagr != null && benchUpCagr != null && abs(benchUpCagr) > 1e-6) {
            (fundUpCagr / benchUpCagr) * 100.0
        } else null
        val dcr = if (fundDownCagr != null && benchDownCagr != null && abs(benchDownCagr) > 1e-6) {
            (fundDownCagr / benchDownCagr) * 100.0
        } else null
        val captureRatio = if (ucr != null && dcr != null && dcr > 1e-6) {
            ucr / dcr
        } else null

        val fSub = fundHistory.filter {
            !it.date.isBefore(aligned.fundStartDate) && !it.date.isAfter(aligned.fundEndDate)
        }
        val bSub = benchmarkHistory.filter {
            !it.date.isBefore(aligned.benchStartDate) && !it.date.isAfter(aligned.benchEndDate)
        }

        return FreefincalCaptureResult(
            fundCode = fundCode,
            fundName = fundName,
            benchmarkCode = benchmarkCode,
            benchmarkName = benchmarkName,
            periodLabel = periodLabel,
            startDate = aligned.fundStartDate,
            endDate = aligned.fundEndDate,
            totalMonths = monthly.size,
            upMonths = upMonths.size,
            downMonths = downMonths.size,
            fundUpsideCagrPct = fundUpCagr,
            benchUpsideCagrPct = benchUpCagr,
            upsideCaptureRatioPct = ucr,
            fundDownsideCagrPct = fundDownCagr,
            benchDownsideCagrPct = benchDownCagr,
            downsideCaptureRatioPct = dcr,
            captureRatio = captureRatio,
            fundUlcerIndex = calculateUlcerIndex(fSub),
            benchUlcerIndex = calculateUlcerIndex(bSub),
            requestedMonths = periodMonths,
            days = ChronoUnit.DAYS.between(aligned.fundStartDate, aligned.fundEndDate),
            isCompletePeriod = monthly.size.toLong() == aligned.expectedReturns
        )
    }

    /**
     * Freefincal rolling consistency metrics across overlapping [window] periods.
     *
     * Both series are first reduced to their exact common positive-NAV dates, then rolling
     * returns are computed on that shared date axis. Every compared window therefore has
     * identical start/end dates and length, and [FreefincalConsistencyResult.totalWindows]
     * counts all aligned rolling windows (not monthly snapshots).
     *
     * Ties use one consistent rule across all metrics: the fund is consistent when its window
     * return is >= the benchmark return. Benchmark up/down classification is >= 0 / < 0.
     * - Return Outperformance Consistency: % of windows where fund >= benchmark
     * - Upside Performance Consistency: % of up-benchmark windows where fund >= benchmark
     * - Downside Protection Consistency: % of down-benchmark windows where fund >= benchmark
     */
    fun calculateFreefincalRollingConsistency(
        fundHistory: List<NavPoint>,
        benchmarkHistory: List<NavPoint>,
        window: RollingWindow
    ): FreefincalConsistencyResult? {
        val aligned = alignHistoriesByDate(fundHistory, benchmarkHistory) ?: return null
        val (fundAligned, benchAligned) = aligned
        val fRoll = calculateRollingReturns(fundAligned, window) ?: return null
        val bRoll = calculateRollingReturns(benchAligned, window) ?: return null

        val fByEnd = fRoll.points.associateBy { it.endDate }
        val bByEnd = bRoll.points.associateBy { it.endDate }
        val commonEnds = fByEnd.keys.intersect(bByEnd.keys).sorted()
        if (commonEnds.size < 2) return null

        var outperf = 0
        var upTotal = 0
        var upBeat = 0
        var downTotal = 0
        var downBeat = 0

        for (endDate in commonEnds) {
            val fRet = fByEnd.getValue(endDate).returnPercent
            val bRet = bByEnd.getValue(endDate).returnPercent
            if (fRet >= bRet) outperf++
            if (bRet >= 0.0) {
                upTotal++
                if (fRet >= bRet) upBeat++
            } else {
                downTotal++
                if (fRet >= bRet) downBeat++
            }
        }

        val total = commonEnds.size.toDouble()
        return FreefincalConsistencyResult(
            window = window,
            totalWindows = commonEnds.size,
            returnOutperformanceConsistencyPct = (outperf / total) * 100.0,
            upsideWindows = upTotal,
            upsidePerformanceConsistencyPct = if (upTotal > 0) (upBeat / upTotal.toDouble()) * 100.0 else null,
            downsideWindows = downTotal,
            downsideProtectionConsistencyPct = if (downTotal > 0) (downBeat / downTotal.toDouble()) * 100.0 else null
        )
    }

    /**
     * Computes running 90-day Ulcer Index (per freefincal Oct 2025 article) aligned to common
     * month-end dates between fund and benchmark, returning the % of comparable stress periods
     * where fund UI < benchmark UI.
     *
     * All-zero-drawdown ties are skipped because there is no stress to compare. Returns null
     * when the requested window is not covered, fewer than three aligned months exist, the
     * first return month or last requested month has no paired month-end date (so the score
     * never silently shrinks or goes stale under the requested period label), or no comparable
     * stress periods remain. Reported averages use the same comparable period count
     * as [FreefincalUlcerScoreResult.totalPeriods].
     */
    fun calculateFreefincalUlcerScore(
        fundHistory: List<NavPoint>,
        benchmarkHistory: List<NavPoint>,
        periodMonths: Long? = null,
        lookbackDays: Long = 90L
    ): FreefincalUlcerScoreResult? {
        fun rollingUlcerByMonthEnd(raw: List<NavPoint>): Map<LocalDate, Double> {
            val pts = cleanPositiveNavByDate(raw)
            if (pts.size < 3) return emptyMap()
            val out = LinkedHashMap<LocalDate, Double>()
            var left = 0
            for (right in pts.indices) {
                val endDate = pts[right].date
                val nextDate = pts.getOrNull(right + 1)?.date
                // Sample only each month's last available date (month-end).
                if (nextDate != null && YearMonth.from(nextDate) == YearMonth.from(endDate)) continue
                val cutoff = endDate.minusDays(lookbackDays)
                while (left < right && pts[left].date.isBefore(cutoff)) left++
                if (right - left < 1) continue
                var peak = pts[left].nav
                var sumSq = 0.0
                var count = 0
                for (i in left..right) {
                    val nav = pts[i].nav
                    if (nav > peak) peak = nav
                    val dd = ((nav - peak) / peak) * 100.0
                    sumSq += dd * dd
                    count++
                }
                if (count >= 2) {
                    out[endDate] = sqrt(sumSq / count.toDouble())
                }
            }
            return out
        }

        val fMonthEnd = lastNavByYearMonth(fundHistory)
        val bMonthEnd = lastNavByYearMonth(benchmarkHistory)
        val rawCommonMonths = fMonthEnd.keys.intersect(bMonthEnd.keys).sorted()
        val requestedRawMonths = filterCommonMonthsForPeriod(rawCommonMonths, periodMonths)
            ?: return null
        val requestedSet = requestedRawMonths.toSet()
        // A common month-end date means both series' last NAV for that month falls on the same
        // day. Period coverage is checked on YearMonths above (matching capture); mismatched
        // interior month-end dates inside the window are simply not paired. The first return
        // month and the last requested month must pair (see guard below), otherwise the score
        // would silently shrink or end a month stale under the requested period label.
        val commonMonthEndDates = rawCommonMonths
            .filter { fMonthEnd.getValue(it).date == bMonthEnd.getValue(it).date }
            .map { fMonthEnd.getValue(it).date }
            .toSet()
        val fMap = rollingUlcerByMonthEnd(fundHistory)
        val bMap = rollingUlcerByMonthEnd(benchmarkHistory)
        val filteredDates = fMap.keys.intersect(bMap.keys)
            .intersect(commonMonthEndDates)
            .filter { YearMonth.from(it) in requestedSet }
            .sorted()
        if (filteredDates.size < 3) return null
        val filteredMonths = filteredDates.map { YearMonth.from(it) }.toSet()
        val firstReturnMonth = requestedRawMonths.getOrNull(1) ?: return null
        if (firstReturnMonth !in filteredMonths || requestedRawMonths.last() !in filteredMonths) return null

        var beatCount = 0
        var comparableCount = 0
        var fSum = 0.0
        var bSum = 0.0
        for (date in filteredDates) {
            val fUi = fMap.getValue(date)
            val bUi = bMap.getValue(date)
            // Skip zero-drawdown ties where neither fund nor benchmark experienced any stress
            if (fUi < 1e-6 && bUi < 1e-6) continue
            comparableCount++
            fSum += fUi
            bSum += bUi
            if (fUi < bUi) beatCount++
        }
        if (comparableCount == 0) return null
        val n = comparableCount.toDouble()
        return FreefincalUlcerScoreResult(
            totalPeriods = comparableCount,
            ulcerScorePct = (beatCount / n) * 100.0,
            fundAvgUlcer90d = fSum / n,
            benchAvgUlcer90d = bSum / n,
            alignedPeriods = filteredDates.size
        )
    }

    /**
     * Delegates to [SebiCategories] so official SEBI categories are the single source of truth.
     */
    fun normalizeCategoryName(rawCategory: String): String =
        SebiCategories.classify(rawCategory).name

    /**
     * Smart default benchmark scheme code (AMFI index-fund proxy, user-overridable in UI).
     */
    fun defaultBenchmarkCodeForCategory(normalizedCategory: String, plan: String): Int =
        SebiCategories.defaultBenchmarkCodeFor(
            SebiCategories.classify(normalizedCategory),
            plan
        )

    fun calculateDrawdownSeries(
        rawPoints: List<NavPoint>,
        baselinePeak: Double? = null
    ): List<DrawdownPoint> {
        // Last NAV per duplicate date wins, matching month-end alignment and chart tooltips,
        // so the plain Ulcer Index cannot disagree with the rolling 90d Ulcer Score on duplicates.
        val points = cleanPositiveNavByDate(rawPoints)
        if (points.isEmpty()) return emptyList()
        var peak = maxOf(baselinePeak ?: 0.0, points.first().nav)
        return points.map { p ->
            if (p.nav > peak) peak = p.nav
            val dd = if (peak > 0.0) ((p.nav - peak) / peak) * 100.0 else 0.0
            DrawdownPoint(date = p.date, drawdownPercent = dd, peakNav = peak, nav = p.nav)
        }
    }

    /**
     * Builds calendar-year return rows with a Jan..Dec monthly return matrix.
     *
     * A year uses the previous year's December NAV as its baseline only when it sits within
     * [MAX_PERIOD_BASELINE_STALENESS_DAYS] of Jan 1 (monthly seed years end Dec 1-3); otherwise
     * it falls back to the year's first NAV. A year is partial unless it covers both boundaries
     * allowing weekend/holiday drift ([MAX_CALENDAR_BOUNDARY_DRIFT_DAYS]): the start is covered
     * by a usable December baseline or a first NAV within drift of Jan 1, and the end by a last
     * NAV within drift of Dec 31 or a December representative followed by a January NAV within
     * staleness tolerance (the monthly-seed cadence). A series stopping mid-December is partial,
     * as is a year whose only observations fall in December (no current-year data before the
     * year end).
     *
     * Monthly returns pair a month's last NAV with the immediately preceding calendar month's
     * last NAV, and only when those representatives sit roughly one month apart
     * ([MIN_MONTHLY_REPRESENTATIVE_SPAN_DAYS]..[MAX_MONTHLY_REPRESENTATIVE_SPAN_DAYS] days).
     * Otherwise the return is null and the cell is flagged gap-spanning rather than attributing
     * a multi-month (or few-day) move to one month. The first available month uses its own first
     * NAV as baseline and is flagged partial unless it spans the full month (within drift).
     */
    fun calculateCalendarAndMonthlyReturns(rawPoints: List<NavPoint>): List<CalendarYearReturn> {
        val points = cleanPositiveNavByDate(rawPoints)
        if (points.size < 2) return emptyList()

        val byYear = points.groupBy { it.date.year }.toSortedMap()
        val pointsByMonth = points.groupBy { YearMonth.from(it.date) }
        val firstSeriesMonth = YearMonth.from(points.first().date)
        val years = byYear.keys.toList()
        val result = ArrayList<CalendarYearReturn>(years.size)

        for (year in years) {
            val yearPoints = byYear[year].orEmpty()
            if (yearPoints.isEmpty()) continue

            val yearStart = LocalDate.of(year, 1, 1)
            val yearEndBoundary = LocalDate.of(year, 12, 31)
            val prevYearEnd = points.lastOrNull { it.date.year < year }
            // Only a December representative can open the year: a November NAV close to Jan 1
            // is not a month-end baseline and would stretch the "year" return past a full year.
            val prevYearEndUsable = prevYearEnd != null &&
                prevYearEnd.date.monthValue == 12 &&
                ChronoUnit.DAYS.between(prevYearEnd.date, yearStart) <= MAX_PERIOD_BASELINE_STALENESS_DAYS
            val yearBase = if (prevYearEndUsable) prevYearEnd!! else yearPoints.first()
            val yearEnd = yearPoints.last()
            val yearRet = if (yearEnd.date.isAfter(yearBase.date)) {
                calculateAbsoluteReturn(yearBase.nav, yearEnd.nav)
            } else null
            val startDriftDays = ChronoUnit.DAYS.between(yearStart, yearBase.date)
            // yearBase precedes Jan 1 only in the usable-baseline case, where startDriftDays
            // is negative and the first clause already covers the start; the 0..drift range
            // therefore only ever applies to a fallback first NAV inside the year.
            val coversYearStart = prevYearEndUsable ||
                (startDriftDays in 0..MAX_CALENDAR_BOUNDARY_DRIFT_DAYS)
            val nextYearFirst = points.firstOrNull { it.date.year > year }
            val endDriftDays = ChronoUnit.DAYS.between(yearEnd.date, yearEndBoundary)
            val coversYearEndByDrift = endDriftDays in 0..MAX_CALENDAR_BOUNDARY_DRIFT_DAYS
            val coversYearEndByNextJanuary = yearEnd.date.monthValue == 12 &&
                nextYearFirst != null &&
                nextYearFirst.date.year == year + 1 &&
                nextYearFirst.date.monthValue == 1 &&
                ChronoUnit.DAYS.between(yearEnd.date, nextYearFirst.date) <= MAX_PERIOD_BASELINE_STALENESS_DAYS
            val hasOnlyDecemberObservations = yearPoints.all { it.date.monthValue == 12 }
            val isPartial = !coversYearStart ||
                !(coversYearEndByDrift || coversYearEndByNextJanuary) ||
                hasOnlyDecemberObservations

            val byMonth = yearPoints.groupBy { it.date.monthValue }
            val monthCells = (1..12).map { m ->
                val mPoints = byMonth[m]
                if (mPoints.isNullOrEmpty()) {
                    MonthlyReturnCell(m, null)
                } else {
                    val month = YearMonth.of(year, m)
                    val mEnd = mPoints.last()
                    val isFirstSeriesMonth = month == firstSeriesMonth
                    val prevMonthLast = pointsByMonth[month.minusMonths(1)]?.last()
                    val representativeSpanDays = prevMonthLast?.let {
                        ChronoUnit.DAYS.between(it.date, mEnd.date)
                    }
                    val spanIsMonthly = representativeSpanDays != null &&
                        representativeSpanDays in MIN_MONTHLY_REPRESENTATIVE_SPAN_DAYS..MAX_MONTHLY_REPRESENTATIVE_SPAN_DAYS
                    val isGapSpanning = !isFirstSeriesMonth && !spanIsMonthly
                    val mPrev = when {
                        isFirstSeriesMonth -> mPoints.first()
                        spanIsMonthly -> prevMonthLast
                        else -> null
                    }
                    val ret = if (mPrev != null && mEnd.date.isAfter(mPrev.date)) {
                        calculateAbsoluteReturn(mPrev.nav, mEnd.nav)
                    } else null
                    val isPartialMonth = isFirstSeriesMonth &&
                        (ChronoUnit.DAYS.between(month.atDay(1), mPoints.first().date) > MAX_CALENDAR_BOUNDARY_DRIFT_DAYS ||
                            ChronoUnit.DAYS.between(mEnd.date, month.atEndOfMonth()) > MAX_CALENDAR_BOUNDARY_DRIFT_DAYS)
                    MonthlyReturnCell(
                        m,
                        ret,
                        isPartialMonth = isPartialMonth,
                        isGapSpanning = isGapSpanning
                    )
                }
            }

            result.add(
                CalendarYearReturn(
                    year = year,
                    yearReturnPercent = yearRet,
                    isPartialYear = isPartial,
                    months = monthCells
                )
            )
        }
        return result.sortedByDescending { it.year }
    }

    /**
     * Averages normalized peer curves on common month-end NAVs (the last available NAV per
     * calendar month), rescaled to the target fund's NAV at the window's first month-end so it
     * overlays directly on [NavHistoryChart].
     *
     * Alignment is by calendar month rather than exact date, bounding within-month timing
     * mismatch to under a month. Peers missing any month of the window are dropped so the
     * averaged peer set stays constant across the curve. Returns empty when the window has fewer
     * than three month-ends or no peer covers the whole window.
     */
    fun calculateCategoryAverageOverlay(
        targetPoints: List<NavPoint>,
        peerHistories: List<List<NavPoint>>
    ): List<NavPoint> =
        calculateCategoryAverageOverlayDetails(targetPoints, peerHistories)?.points ?: emptyList()

    /**
     * Same as [calculateCategoryAverageOverlay], but also reports how many peers survived the
     * whole-window coverage check so callers can surface narrow peer sets.
     */
    fun calculateCategoryAverageOverlayDetails(
        targetPoints: List<NavPoint>,
        peerHistories: List<List<NavPoint>>
    ): CategoryAverageOverlay? {
        val targetByMonth = lastNavByYearMonth(targetPoints)
        if (targetByMonth.size < 3 || peerHistories.isEmpty()) return null
        val windowMonths = targetByMonth.keys.sorted()
        val baseMonth = windowMonths.first()
        val targetBaseNav = targetByMonth.getValue(baseMonth).nav
        if (targetBaseNav <= 0.0) return null

        val usablePeers = peerHistories.mapNotNull { raw ->
            val peerByMonth = lastNavByYearMonth(raw)
            if (!peerByMonth.keys.containsAll(windowMonths)) return@mapNotNull null
            val baseNav = peerByMonth.getValue(baseMonth).nav
            if (baseNav <= 0.0) return@mapNotNull null
            baseNav to peerByMonth
        }
        if (usablePeers.isEmpty()) return null

        val overlay = ArrayList<NavPoint>(windowMonths.size)
        for (month in windowMonths) {
            val ratioSum = usablePeers.sumOf { (baseNav, peerByMonth) ->
                peerByMonth.getValue(month).nav / baseNav
            }
            val avgRatio = ratioSum / usablePeers.size.toDouble()
            overlay.add(NavPoint(targetByMonth.getValue(month).date, targetBaseNav * avgRatio))
        }
        if (overlay.size < 2) return null
        return CategoryAverageOverlay(points = overlay, peerCount = usablePeers.size)
    }

    /**
     * Restricts charted fund points to start where [overlay] starts, so both curves cover the
     * same period when the month-end overlay is visible. Points (and any overlay) are sanitized
     * with [cleanPositiveNavByDate] (positive, sorted, last-in-input wins) so chart lines match
     * [interpolateNavAtDate]. Returns the cleaned points when there is no overlay or trimming
     * would leave fewer than two points.
     */
    fun trimChartPointsToOverlayStart(
        points: List<NavPoint>,
        overlay: List<NavPoint>?
    ): List<NavPoint> {
        val cleaned = cleanPositiveNavByDate(points)
        val cleanedOverlay = overlay?.let { cleanPositiveNavByDate(it) }
        if (cleanedOverlay.isNullOrEmpty()) return cleaned
        val startDate = cleanedOverlay.minOf { it.date }
        val trimmed = cleaned.filter { !it.date.isBefore(startDate) }
        return if (trimmed.size >= 2) trimmed else cleaned
    }

    /**
     * Linearly interpolates a NAV series at [date] between its bracketing points, so chart
     * tooltips match the plotted line. Returns null when [date] is outside the series range.
     * Positive duplicate dates keep the last NAV in input order via [cleanPositiveNavByDate],
     * matching the final plotted value and analytics helpers.
     */
    fun interpolateNavAtDate(points: List<NavPoint>, date: LocalDate): Double? {
        if (points.isEmpty()) return null
        val series = cleanPositiveNavByDate(points)
        if (series.isEmpty()) return null
        if (date.isBefore(series.first().date) || date.isAfter(series.last().date)) return null
        if (date == series.first().date) return series.first().nav
        if (date == series.last().date) return series.last().nav
        for (i in 1 until series.size) {
            val left = series[i - 1]
            val right = series[i]
            if (date.isAfter(right.date)) continue
            val spanDays = ChronoUnit.DAYS.between(left.date, right.date)
            val elapsedDays = ChronoUnit.DAYS.between(left.date, date)
            val fraction = elapsedDays.toDouble() / spanDays.toDouble()
            return left.nav + (right.nav - left.nav) * fraction
        }
        return series.last().nav
    }

    fun formatCategoryOverlayLabel(peerCount: Int?): String = when {
        peerCount == null || peerCount <= 0 -> "Cat Avg"
        peerCount == 1 -> "Cat Avg (1 peer)"
        else -> "Cat Avg ($peerCount peers)"
    }

    /**
     * Returns (1-based rank, total funds, Top X% rounded up) where rank 1 = highest return.
     *
     * [allValues] must contain one value per fund in the comparison universe, including
     * [targetValue] when the target is rankable. Ties (within 1e-9) use modified competition
     * ranking: all tied funds share the worst (last) rank of the tied group, so a crowd of
     * identical returns cannot all appear as "Top 1%". Top X% = ceil(rank / total * 100).
     */
    fun computeRankAndTopPercent(targetValue: Double?, allValues: List<Double>): Triple<Int?, Int, Int?> {
        if (targetValue == null || allValues.isEmpty()) return Triple(null, allValues.size, null)
        val betterCount = allValues.count { it > targetValue + 1e-9 }
        val tiedCount = allValues.count { abs(it - targetValue) <= 1e-9 }
        val rank = if (tiedCount > 0) betterCount + tiedCount else betterCount + 1
        val total = allValues.size
        val topPct = ((rank.toDouble() / total.toDouble()) * 100.0).let {
            kotlin.math.ceil(it).toInt().coerceIn(1, 100)
        }
        return Triple(rank, total, topPct)
    }

    /**
     * Aligns both histories to the exact same NAV dates so returns and simulations
     * measure the same period for Direct and Regular plans. Returns null when the
     * plans do not share at least two NAV dates.
     */
    private fun alignHistoriesByDate(
        directHistory: List<NavPoint>,
        regularHistory: List<NavPoint>
    ): Pair<List<NavPoint>, List<NavPoint>>? {
        val directByDate = cleanPositiveNavByDate(directHistory).associateBy { it.date }
        val regularByDate = cleanPositiveNavByDate(regularHistory).associateBy { it.date }
        val commonDates = directByDate.keys.intersect(regularByDate.keys).sorted()
        if (commonDates.size < 2) return null
        val alignedDirect = commonDates.map { NavPoint(it, directByDate.getValue(it).nav) }
        val alignedRegular = commonDates.map { NavPoint(it, regularByDate.getValue(it).nav) }
        return alignedDirect to alignedRegular
    }

    private fun emptyDirectRegularComparison(
        directScheme: Scheme,
        regularScheme: Scheme,
        isViewingDirect: Boolean
    ) = DirectRegularComparison(
        directScheme = directScheme,
        regularScheme = regularScheme,
        isViewingDirect = isViewingDirect,
        oneYearGapPct = null,
        threeYearCagrGapPct = null,
        fiveYearCagrGapPct = null,
        fiveYearLumpsumExtraInr = null,
        fiveYearSipExtraInr = null,
        fiveYearLumpsumDirectValue = null,
        fiveYearLumpsumRegularValue = null,
        fiveYearSipDirectValue = null,
        fiveYearSipRegularValue = null
    )

    fun calculateDirectRegularComparison(
        directScheme: Scheme,
        directHistory: List<NavPoint>,
        regularScheme: Scheme,
        regularHistory: List<NavPoint>,
        isViewingDirect: Boolean
    ): DirectRegularComparison {
        // Direct vs Regular gaps rely on NAV changes approximating total return. IDCW/Bonus
        // distributions or bonus units are absent from NAV history, so refuse the comparison
        // instead of reporting a distorted cost gap.
        if (!directScheme.supportsTotalReturnAnalytics || !regularScheme.supportsTotalReturnAnalytics) {
            return emptyDirectRegularComparison(directScheme, regularScheme, isViewingDirect)
        }
        val aligned = alignHistoriesByDate(directHistory, regularHistory)
        if (aligned == null) {
            return emptyDirectRegularComparison(directScheme, regularScheme, isViewingDirect)
        }
        val (alignedDirect, alignedRegular) = aligned

        // Paired period details on the shared date axis, so each gap value and its
        // period metadata come from the same window for both plans.
        val d1 = calculatePeriodReturnDetails(alignedDirect, 12L)
        val r1 = calculatePeriodReturnDetails(alignedRegular, 12L)
        val d3 = calculatePeriodReturnDetails(alignedDirect, 36L)
        val r3 = calculatePeriodReturnDetails(alignedRegular, 36L)
        val d5 = calculatePeriodReturnDetails(alignedDirect, 60L)
        val r5 = calculatePeriodReturnDetails(alignedRegular, 60L)

        val commonEnd = alignedDirect.last().date
        val start5Y = commonEnd.minusYears(5)
        // The 5Y backtests always run on the requested window (unclamped); each
        // simulator selects its own effective start and reports completeness, so
        // a late-starting or truncated window is disclosed instead of silently
        // dropped, and the value fields below are gated on that completeness.
        val dLs = simulateLumpsum(directScheme.schemeCode, directScheme.schemeName, alignedDirect, 100_000.0, start5Y, commonEnd)
        val rLs = simulateLumpsum(regularScheme.schemeCode, regularScheme.schemeName, alignedRegular, 100_000.0, start5Y, commonEnd)
        val dSip = simulateSip(directScheme.schemeCode, directScheme.schemeName, alignedDirect, 10_000.0, start5Y, commonEnd)
        val rSip = simulateSip(regularScheme.schemeCode, regularScheme.schemeName, alignedRegular, 10_000.0, start5Y, commonEnd)

        // The aligned lists share identical dates, so one coverage check serves both
        // plans: the window must not start after start5Y, and the first NAV on/after
        // start5Y must sit within the period baseline tolerance.
        val p = PeriodSelection.hasFullWindowCoverage(alignedDirect, commonEnd, 60L) &&
            d5 != null && r5 != null && d5.isCompletePeriod && r5.isCompletePeriod
        val l = dLs != null && rLs != null && dLs.isCompletePeriod && rLs.isCompletePeriod
        val s = dSip != null && rSip != null && dSip.isCompletePeriod && rSip.isCompletePeriod

        return DirectRegularComparison(
            directScheme = directScheme,
            regularScheme = regularScheme,
            isViewingDirect = isViewingDirect,
            oneYearGapPct = if (d1 != null && r1 != null) d1.returnPercent - r1.returnPercent else null,
            oneYearPeriod = d1.takeIf { r1 != null },
            threeYearCagrGapPct = if (d3 != null && r3 != null) d3.returnPercent - r3.returnPercent else null,
            threeYearPeriod = d3.takeIf { r3 != null },
            fiveYearCagrGapPct = if (p && d5 != null && r5 != null && d5.cagrPercent != null && r5.cagrPercent != null) {
                d5.cagrPercent - r5.cagrPercent
            } else null,
            fiveYearPeriod = d5.takeIf { p },
            fiveYearLumpsumExtraInr = if (l && dLs != null && rLs != null) dLs.currentValue - rLs.currentValue else null,
            fiveYearSipExtraInr = if (s && dSip != null && rSip != null) dSip.currentValue - rSip.currentValue else null,
            fiveYearLumpsumDirectValue = if (l) dLs?.currentValue else null,
            fiveYearLumpsumRegularValue = if (l) rLs?.currentValue else null,
            fiveYearSipDirectValue = if (s) dSip?.currentValue else null,
            fiveYearSipRegularValue = if (s) rSip?.currentValue else null
        )
    }

    /**
     * Exact XIRR solver using Newton-Raphson with a bracketed bisection fallback.
     * Returns annualized percentage (e.g., 14.5 for 14.5%). Cash flows discount over
     * ACTUAL elapsed days ÷ [RETURN_DAYS_PER_YEAR] = 365 (Excel/standard XIRR
     * convention); a leap-year span is 366/365 years.
     */
    fun calculateXirr(cashFlows: List<CashFlow>): Double? {
        if (cashFlows.size < 2) return null
        val sorted = cashFlows.filter { abs(it.amount) > 1e-9 }.sortedBy { it.date }
        if (sorted.size < 2) return null

        val hasPositive = sorted.any { it.amount > 0 }
        val hasNegative = sorted.any { it.amount < 0 }
        if (!hasPositive || !hasNegative) return null

        val t0 = sorted.first().date
        // Excel/standard XIRR convention: actual elapsed days ÷ 365.
        val years = sorted.map { ChronoUnit.DAYS.between(t0, it.date) / RETURN_DAYS_PER_YEAR }
        val amounts = sorted.map { it.amount }
        if (years.last() <= 0.0) return null

        fun npv(rate: Double): Double {
            val base = 1.0 + rate
            if (base <= 1e-12) return Double.NaN
            var sum = 0.0
            for (i in amounts.indices) {
                sum += amounts[i] / base.pow(years[i])
            }
            return sum
        }

        fun dNpv(rate: Double): Double {
            val base = 1.0 + rate
            if (base <= 1e-12) return Double.NaN
            var sum = 0.0
            for (i in amounts.indices) {
                if (years[i] == 0.0) continue
                sum -= years[i] * amounts[i] / base.pow(years[i] + 1.0)
            }
            return sum
        }

        // Try Newton-Raphson from a few initial guesses
        for (guess in listOf(0.1, 0.25, -0.1, 0.5)) {
            var r = guess
            for (iter in 0 until 100) {
                val f = npv(r)
                val df = dNpv(r)
                if (f.isNaN() || df.isNaN() || abs(df) < 1e-14) break
                val next = r - f / df
                if (next <= -0.9999 || next > 100.0 || next.isNaN() || next.isInfinite()) break
                if (abs(next - r) < 1e-7) {
                    if (abs(npv(next)) < 1e-2) {
                        return next * 100.0
                    }
                    break
                }
                r = next
            }
        }

        // Bracketed bisection fallback
        var low = -0.95
        var high = 10.0
        var fLow = npv(low)
        var fHigh = npv(high)
        if (fLow.isNaN() || fHigh.isNaN() || fLow * fHigh > 0) return null

        repeat(120) {
            val mid = (low + high) / 2.0
            val fMid = npv(mid)
            if (fMid.isNaN()) return null
            if (abs(fMid) < 1e-5 || abs(high - low) < 1e-7) {
                return mid * 100.0
            }
            if (fLow * fMid <= 0) {
                high = mid
                fHigh = fMid
            } else {
                low = mid
                fLow = fMid
            }
        }
        return ((low + high) / 2.0) * 100.0
    }

    /**
     * Simulates a monthly SIP backtest.
     *
     * Installment schedule and NAV policy:
     * - The schedule starts at the first available NAV on/after [startDate] (`effectiveStart`),
     *   so a late-starting history does not collapse earlier installments onto one NAV.
     * - For each scheduled date, use the first NAV on/after it when that NAV is within
     *   [MAX_SIP_FORWARD_NAV_DAYS] days (covering weekend/holiday settlement). Otherwise use the
     *   most recent NAV before the scheduled date. A future NAV beyond that tolerance is never used.
     * - Every installment must map to a distinct, monotonically increasing NAV date. If the history
     *   is too sparse to resolve an installment uniquely, returns null instead of silently skipping
     *   installments (insufficient-data signal). Use [simulateSipOutcome] for the detailed reason.
     */
    fun simulateSip(
        schemeCode: Int,
        schemeName: String,
        rawHistory: List<NavPoint>,
        monthlyAmount: Double,
        startDate: LocalDate,
        endDate: LocalDate,
        annualStepUpPercent: Double = 0.0
    ): InvestmentSimulationResult? =
        (simulateSipOutcome(schemeCode, schemeName, rawHistory, monthlyAmount, startDate, endDate, annualStepUpPercent)
            as? SipSimulationOutcome.Completed)?.result

    fun simulateSipOutcome(
        schemeCode: Int,
        schemeName: String,
        rawHistory: List<NavPoint>,
        monthlyAmount: Double,
        startDate: LocalDate,
        endDate: LocalDate,
        annualStepUpPercent: Double = 0.0
    ): SipSimulationOutcome {
        if (monthlyAmount <= 0.0 || !endDate.isAfter(startDate)) {
            return SipSimulationOutcome.InsufficientData(SipDataIssue.INVALID_INPUT)
        }
        val history = cleanPositiveNavByDate(rawHistory).filter { !it.date.isAfter(endDate) }
        if (history.isEmpty()) {
            return SipSimulationOutcome.InsufficientData(SipDataIssue.NO_USABLE_HISTORY)
        }

        val lastPoint = history.last()
        val effectiveStart = history.firstOrNull { !it.date.isBefore(startDate) }?.date
            ?: return SipSimulationOutcome.InsufficientData(SipDataIssue.NO_USABLE_HISTORY)
        if (!lastPoint.date.isAfter(effectiveStart)) {
            return SipSimulationOutcome.InsufficientData(SipDataIssue.INSUFFICIENT_HISTORY)
        }

        val cashFlows = mutableListOf<CashFlow>()
        val series = mutableListOf<SimulationPoint>()
        var totalInvested = 0.0
        var totalUnits = 0.0
        var installments = 0
        var currentMonthly = monthlyAmount
        var currentYearOffset = 0
        var scheduleMonthIndex = 0

        var scheduledDate = effectiveStart
        var lastUsedDate: LocalDate? = null

        while (!scheduledDate.isAfter(lastPoint.date)) {
            val yearOffset = scheduleMonthIndex / 12
            if (yearOffset > currentYearOffset) {
                currentYearOffset = yearOffset
                if (annualStepUpPercent > 0.0) {
                    currentMonthly = monthlyAmount * (1.0 + annualStepUpPercent / 100.0).pow(yearOffset)
                }
            }

            val onOrAfter = history.firstOrNull { !it.date.isBefore(scheduledDate) }
            val navPoint = if (onOrAfter != null &&
                ChronoUnit.DAYS.between(scheduledDate, onOrAfter.date) <= MAX_SIP_FORWARD_NAV_DAYS
            ) {
                onOrAfter
            } else {
                history.lastOrNull { it.date.isBefore(scheduledDate) }
                    ?: return SipSimulationOutcome.InsufficientData(SipDataIssue.SPARSE_HISTORY)
            }

            // Too-sparse history must not silently skip an installment or reuse the same NAV date.
            if (lastUsedDate != null && !navPoint.date.isAfter(lastUsedDate)) {
                return SipSimulationOutcome.InsufficientData(SipDataIssue.SPARSE_HISTORY)
            }

            val units = currentMonthly / navPoint.nav
            totalInvested += currentMonthly
            totalUnits += units
            installments++
            cashFlows.add(CashFlow(navPoint.date, -currentMonthly))
            series.add(
                SimulationPoint(
                    date = navPoint.date,
                    invested = totalInvested,
                    value = totalUnits * navPoint.nav
                )
            )
            lastUsedDate = navPoint.date
            scheduleMonthIndex++
            scheduledDate = effectiveStart.plusMonths(scheduleMonthIndex.toLong())
        }

        if (installments == 0 || totalInvested <= 0.0) {
            return SipSimulationOutcome.InsufficientData(SipDataIssue.INSUFFICIENT_HISTORY)
        }

        val currentValue = totalUnits * lastPoint.nav
        if (series.last().date != lastPoint.date) {
            series.add(SimulationPoint(lastPoint.date, totalInvested, currentValue))
        }
        cashFlows.add(CashFlow(lastPoint.date, currentValue))

        val absGain = currentValue - totalInvested
        val absRet = (absGain / totalInvested) * 100.0
        val xirr = calculateXirr(cashFlows)

        return SipSimulationOutcome.Completed(
            InvestmentSimulationResult(
                schemeCode = schemeCode,
                schemeName = schemeName,
                totalInvested = totalInvested,
                currentValue = currentValue,
                absoluteGain = absGain,
                absoluteReturnPercent = absRet,
                annualizedReturnPercent = xirr,
                totalUnits = totalUnits,
                averageNav = totalInvested / totalUnits,
                installmentsCount = installments,
                effectiveStartDate = series.first().date,
                effectiveEndDate = lastPoint.date,
                requestedStartDate = startDate,
                requestedEndDate = endDate,
                days = ChronoUnit.DAYS.between(series.first().date, lastPoint.date),
                isCompletePeriod = !effectiveStart.isAfter(startDate) && !lastPoint.date.isBefore(endDate),
                series = series
            )
        )
    }

    fun simulateLumpsum(
        schemeCode: Int,
        schemeName: String,
        rawHistory: List<NavPoint>,
        amount: Double,
        startDate: LocalDate,
        endDate: LocalDate
    ): InvestmentSimulationResult? {
        if (amount <= 0.0 || rawHistory.isEmpty() || !endDate.isAfter(startDate)) return null
        val history = cleanPositiveNavByDate(rawHistory).filter { !it.date.isAfter(endDate) }
        val startPoint = history.firstOrNull { !it.date.isBefore(startDate) } ?: return null
        val endPoint = history.last()
        if (!endPoint.date.isAfter(startPoint.date)) return null

        val units = amount / startPoint.nav
        val currentValue = units * endPoint.nav
        val absGain = currentValue - amount
        val absRet = (absGain / amount) * 100.0
        val days = ChronoUnit.DAYS.between(startPoint.date, endPoint.date)
        val cagr = if (days >= 365L) calculateCagr(startPoint.nav, endPoint.nav, days) else null

        val series = history
            .filter { !it.date.isBefore(startPoint.date) }
            .map { SimulationPoint(it.date, amount, units * it.nav) }

        return InvestmentSimulationResult(
            schemeCode = schemeCode,
            schemeName = schemeName,
            totalInvested = amount,
            currentValue = currentValue,
            absoluteGain = absGain,
            absoluteReturnPercent = absRet,
            annualizedReturnPercent = cagr,
            totalUnits = units,
            averageNav = startPoint.nav,
            installmentsCount = 1,
            effectiveStartDate = startPoint.date,
            effectiveEndDate = endPoint.date,
            requestedStartDate = startDate,
            requestedEndDate = endDate,
            days = days,
            isCompletePeriod = !startPoint.date.isAfter(startDate) && !endPoint.date.isBefore(endDate),
            series = series
        )
    }

    fun projectSip(
        monthlyAmount: Double,
        annualRatePercent: Double,
        years: Int,
        annualStepUpPercent: Double = 0.0
    ): ProjectionResult {
        val months = years.coerceAtLeast(1) * 12
        val monthlyRate = annualRatePercent / 12.0 / 100.0
        var balance = 0.0
        var invested = 0.0
        val baseDate = LocalDate.now()
        val series = mutableListOf(SimulationPoint(baseDate, 0.0, 0.0))

        for (m in 1..months) {
            val yearIdx = (m - 1) / 12
            val installment = monthlyAmount * (1.0 + annualStepUpPercent / 100.0).pow(yearIdx)
            invested += installment
            balance = (balance + installment) * (1.0 + monthlyRate)
            if (m % 3 == 0 || m == months) {
                series.add(SimulationPoint(baseDate.plusMonths(m.toLong()), invested, balance))
            }
        }

        return ProjectionResult(
            totalInvested = invested,
            estimatedValue = balance,
            estimatedGain = balance - invested,
            series = series
        )
    }

    fun projectLumpsum(
        amount: Double,
        annualRatePercent: Double,
        years: Int
    ): ProjectionResult {
        val safeYears = years.coerceAtLeast(1)
        val r = annualRatePercent / 100.0
        val baseDate = LocalDate.now()
        val series = (0..safeYears).map { y ->
            SimulationPoint(
                date = baseDate.plusYears(y.toLong()),
                invested = amount,
                value = amount * (1.0 + r).pow(y)
            )
        }
        val finalValue = series.last().value
        return ProjectionResult(
            totalInvested = amount,
            estimatedValue = finalValue,
            estimatedGain = finalValue - amount,
            series = series
        )
    }

    fun normalizeSeriesTo100(points: List<NavPoint>): List<Pair<LocalDate, Double>> {
        val sorted = cleanPositiveNavByDate(points)
        val base = sorted.firstOrNull()?.nav ?: return emptyList()
        if (base <= 0.0) return emptyList()
        return sorted.map { it.date to (it.nav / base) * 100.0 }
    }

    /**
     * Computes overlapping rolling returns across all available windows of length [window].
     * Uses absolute returns for windows <= 1Y and annualized CAGR for > 1Y (3Y, 5Y).
     * Duplicate NAV dates are collapsed with last-in-input-wins via [cleanPositiveNavByDate],
     * matching [calculateRiskMetrics] and [interpolateNavAtDate], so repeated rows cannot
     * double-count windows.
     * Return-distribution buckets use window-specific edges from
     * [RollingWindow.bucketEdgesPercent]. Zero-return windows count as non-negative
     * ([RollingReturnSummary.nonNegativeCount]), matching both the lowest non-negative
     * bucket and the UI label, so non-negative + negative partition all points.
     * Runs in O(N) time using a two-pointer scan.
     */
    fun calculateRollingReturns(
        rawPoints: List<NavPoint>,
        window: RollingWindow
    ): RollingReturnSummary? {
        val points = cleanPositiveNavByDate(rawPoints)
        if (points.size < 2) return null

        val result = ArrayList<RollingReturnPoint>()
        var startIdx = 0

        for (endIdx in points.indices) {
            val end = points[endIdx]
            val requestedStart = PeriodSelection.requestedStartDate(end.date, window.months)

            // Advance startIdx to the last point on/before the requested start
            while (startIdx + 1 < endIdx &&
                PeriodSelection.isOnOrBeforeRequestedStart(points[startIdx + 1].date, requestedStart)
            ) {
                startIdx++
            }
            val start = points[startIdx]

            // One guard owns the window rules: baseline on/before the requested
            // start, ~25 days of coverage per window month (floored at 15), and
            // no more than PeriodSelection.MAX_ROLLING_BASELINE_STALENESS_DAYS
            // of staleness beyond the requested start.
            if (!PeriodSelection.isEligibleRollingBaseline(start, end, requestedStart, window.months)) continue

            val days = ChronoUnit.DAYS.between(start.date, end.date)
            val pct = if (window.annualized) {
                calculateCagr(start.nav, end.nav, days)
            } else {
                calculateAbsoluteReturn(start.nav, end.nav)
            } ?: continue

            if (!pct.isNaN() && !pct.isInfinite()) {
                result.add(RollingReturnPoint(startDate = start.date, endDate = end.date, returnPercent = pct))
            }
        }

        return buildRollingReturnSummary(window, result)
    }

    /**
     * Rebuilds rolling-return statistics from [summary]'s points after collapsing duplicate or
     * non-finite points with the shared last-in-input-wins policy, so chart headers and legend
     * tiles always match the plotted rolling points. Returns null when fewer than two clean
     * points remain.
     */
    fun normalizeRollingReturnSummary(summary: RollingReturnSummary): RollingReturnSummary? =
        buildRollingReturnSummary(summary.window, cleanRollingReturnPoints(summary.points))

    private fun buildRollingReturnSummary(
        window: RollingWindow,
        result: List<RollingReturnPoint>
    ): RollingReturnSummary? {
        if (result.size < 2) return null

        val values = result.map { it.returnPercent }
        val sortedValues = values.sorted()
        val avg = values.average()
        val median = if (sortedValues.size % 2 == 1) {
            sortedValues[sortedValues.size / 2]
        } else {
            (sortedValues[sortedValues.size / 2 - 1] + sortedValues[sortedValues.size / 2]) / 2.0
        }

        val minPt = result.minBy { it.returnPercent }
        val maxPt = result.maxBy { it.returnPercent }
        // Zero-return windows belong to the non-negative side (and the 0-based bucket),
        // so nonNegativeCount + negativeCount covers every rolling point. They are not
        // strictly positive, hence the non-negative naming rather than "positive".
        val nonNegativeCount = result.count { it.returnPercent >= 0.0 }
        val negativeCount = result.count { it.returnPercent < 0.0 }
        val total = result.size.toDouble()
        val buckets = rollingReturnBuckets(values, window.bucketEdgesPercent)

        return RollingReturnSummary(
            window = window,
            points = result,
            average = avg,
            median = median,
            min = minPt.returnPercent,
            minPoint = minPt,
            max = maxPt.returnPercent,
            maxPoint = maxPt,
            nonNegativeCount = nonNegativeCount,
            negativeCount = negativeCount,
            nonNegativePercent = (nonNegativeCount / total) * 100.0,
            buckets = buckets
        )
    }

    private fun rollingReturnBuckets(values: List<Double>, edges: List<Double>): List<ReturnBucket> {
        require(edges.isNotEmpty() && edges.first() == 0.0 && edges.zipWithNext().all { (a, b) -> a < b }) {
            "Bucket edges must start at 0.0 and strictly increase: $edges"
        }
        val total = values.size.toDouble()
        val result = ArrayList<ReturnBucket>(edges.size + 1)
        val negativeCount = values.count { it < 0.0 }
        result.add(ReturnBucket("< 0%", negativeCount, (negativeCount / total) * 100.0))
        edges.forEachIndexed { index, lower ->
            val upper = edges.getOrNull(index + 1)
            val count = if (upper == null) {
                values.count { it >= lower }
            } else {
                values.count { it >= lower && it < upper }
            }
            val label = if (upper == null) {
                "≥ ${formatBucketEdge(lower)}%"
            } else {
                "${formatBucketEdge(lower)}–${formatBucketEdge(upper)}%"
            }
            result.add(ReturnBucket(label, count, (count / total) * 100.0))
        }
        return result
    }

    private fun formatBucketEdge(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    fun formatInr(amount: Double, decimals: Int = 0): String {
        val negative = amount < 0
        val absVal = abs(amount)
        val formatted = String.format(java.util.Locale.ENGLISH, "%.${decimals}f", absVal)
        val parts = formatted.split(".")
        val intPart = parts[0]
        val fracPart = if (parts.size > 1 && decimals > 0) ".${parts[1]}" else ""

        val grouped = if (intPart.length <= 3) {
            intPart
        } else {
            val lastThree = intPart.takeLast(3)
            val rest = intPart.dropLast(3)
            val pairs = rest.reversed().chunked(2).joinToString(",").reversed()
            "$pairs,$lastThree"
        }
        return (if (negative) "-₹" else "₹") + grouped + fracPart
    }

    fun formatNav(nav: Double): String {
        return "₹" + String.format(java.util.Locale.ENGLISH, "%.4f", nav)
    }

    fun formatPercent(pct: Double, showSign: Boolean = true): String {
        val sign = if (showSign && pct > 0) "+" else ""
        return sign + String.format(java.util.Locale.ENGLISH, "%.2f%%", pct)
    }
}
