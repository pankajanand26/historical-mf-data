package com.pankajanand.historicalmf.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

object FinanceMath {

    fun calculateAbsoluteReturn(startNav: Double, endNav: Double): Double? {
        if (startNav <= 0.0 || endNav < 0.0) return null
        return ((endNav - startNav) / startNav) * 100.0
    }

    fun calculateCagr(startNav: Double, endNav: Double, days: Long): Double? {
        if (startNav <= 0.0 || endNav <= 0.0 || days <= 0L) return null
        val years = days / 365.25
        return ((endNav / startNav).pow(1.0 / years) - 1.0) * 100.0
    }

    fun filterByRange(points: List<NavPoint>, range: TimeRange): List<NavPoint> {
        if (points.isEmpty()) return emptyList()
        val sorted = points.sortedBy { it.date }
        val months = range.months ?: return sorted
        val cutoff = sorted.last().date.minusMonths(months)
        val filtered = sorted.filter { !it.date.isBefore(cutoff) }
        return if (filtered.size >= 2) filtered else sorted.takeLast(minOf(2, sorted.size))
    }

    fun calculatePeriodReturn(points: List<NavPoint>, months: Long): Pair<Double, Long>? {
        if (points.size < 2) return null
        val end = points.last()
        val targetDate = end.date.minusMonths(months)
        // Find the closest point at or just before targetDate, or earliest point if history is slightly shorter
        val startCandidate = points.lastOrNull { !it.date.isAfter(targetDate) } ?: return null
        val days = ChronoUnit.DAYS.between(startCandidate.date, end.date)
        if (days <= 0L) return null
        val pct = if (months > 12L) {
            calculateCagr(startCandidate.nav, end.nav, days)
        } else {
            calculateAbsoluteReturn(startCandidate.nav, end.nav)
        } ?: return null
        return pct to days
    }

    fun calculateReturnsSummary(rawPoints: List<NavPoint>): ReturnsSummary {
        val points = rawPoints.sortedBy { it.date }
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

        return ReturnsSummary(
            oneMonth = calculatePeriodReturn(points, 1)?.first,
            threeMonths = calculatePeriodReturn(points, 3)?.first,
            sixMonths = calculatePeriodReturn(points, 6)?.first,
            oneYear = calculatePeriodReturn(points, 12)?.first,
            threeYearsCagr = calculatePeriodReturn(points, 36)?.first,
            fiveYearsCagr = calculatePeriodReturn(points, 60)?.first,
            maxReturn = maxReturn,
            maxIsAnnualized = maxIsAnnualized
        )
    }

    fun calculateRiskMetrics(
        rawPoints: List<NavPoint>,
        riskFreeRatePercent: Double = 6.5
    ): RiskMetrics {
        val points = rawPoints
            .filter { it.nav > 0.0 }
            .sortedBy { it.date }
            .distinctBy { it.date }
        if (points.isEmpty()) return RiskMetrics()

        var high = Double.MIN_VALUE
        var low = Double.MAX_VALUE
        var peakNav = points.first().nav
        var peakDate = points.first().date

        var maxDrawdown = 0.0
        var ddPeakDate = points.first().date
        var ddTroughDate = points.first().date
        var ddPeakNav = points.first().nav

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
        val annualizedReturn = if (totalDays >= 180L) {
            calculateCagr(points.first().nav, points.last().nav, totalDays)
        } else if (totalDays > 0L) {
            calculateAbsoluteReturn(points.first().nav, points.last().nav)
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

        if (annualizedReturn != null && abs(maxDrawdown) > 0.01) {
            calmarRatio = annualizedReturn / abs(maxDrawdown)
        }

        val ulcerIndex = calculateUlcerIndex(points)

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
     */
    fun calculateUlcerIndex(rawPoints: List<NavPoint>): Double? {
        val dd = calculateDrawdownSeries(rawPoints)
        if (dd.size < 2) return null
        val meanSq = dd.sumOf { it.drawdownPercent * it.drawdownPercent } / dd.size.toDouble()
        return sqrt(meanSq)
    }

    /**
     * Builds aligned month-end (month -> last available NAV) maps for both series and returns
     * ordered monthly simple return pairs: (endDate, fundMonthlyReturn, benchMonthlyReturn).
     */
    private fun computeAlignedMonthlyReturns(
        fundHistory: List<NavPoint>,
        benchHistory: List<NavPoint>,
        periodMonths: Long? = null
    ): List<Triple<LocalDate, Double, Double>> {
        val fByYm = fundHistory.filter { it.nav > 0.0 }.sortedBy { it.date }
            .groupBy { java.time.YearMonth.from(it.date) }
            .mapValues { it.value.last() }
        val bByYm = benchHistory.filter { it.nav > 0.0 }.sortedBy { it.date }
            .groupBy { java.time.YearMonth.from(it.date) }
            .mapValues { it.value.last() }

        val commonMonths = fByYm.keys.intersect(bByYm.keys).sorted()
        if (commonMonths.size < 3) return emptyList()

        val filteredMonths = if (periodMonths != null) {
            val cutoff = commonMonths.last().minusMonths(periodMonths)
            val sub = commonMonths.filter { !it.isBefore(cutoff) }
            if (sub.size >= 3) sub else commonMonths
        } else commonMonths

        val returns = ArrayList<Triple<LocalDate, Double, Double>>(filteredMonths.size - 1)
        for (i in 1 until filteredMonths.size) {
            val prevYm = filteredMonths[i - 1]
            val currYm = filteredMonths[i]
            // Only pair consecutive or near-consecutive months (skip huge data gaps > 2 months)
            val gapMonths = ChronoUnit.MONTHS.between(prevYm, currYm)
            if (gapMonths !in 1..2) continue
            val fPrev = fByYm[prevYm]!!.nav
            val fCurr = fByYm[currYm]!!.nav
            val bPrev = bByYm[prevYm]!!.nav
            val bCurr = bByYm[currYm]!!.nav
            if (fPrev <= 0.0 || bPrev <= 0.0) continue
            val rf = (fCurr - fPrev) / fPrev
            val rb = (bCurr - bPrev) / bPrev
            returns.add(Triple(fByYm[currYm]!!.date, rf, rb))
        }
        return returns
    }

    /**
     * Freefincal EXACT methodology (https://freefincal.com/mutual-fund-downside-protection-calculator/):
     * - Uses monthly returns aligned between fund and benchmark.
     * - Up-months: benchmark return >= 0. Down-months: benchmark return < 0.
     * - Upside CAGR = (product(1 + r_i) for up-months)^(12 / N_up) - 1.
     * - Downside CAGR = (product(1 + r_i) for down-months)^(12 / N_down) - 1.
     * - Upside Capture Ratio (%) = (Fund Upside CAGR / Bench Upside CAGR) * 100.
     * - Downside Capture Ratio (%) = (Fund Downside CAGR / Bench Downside CAGR) * 100.
     * - Capture Ratio = Upside Capture Ratio / Downside Capture Ratio.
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
        val monthly = computeAlignedMonthlyReturns(fundHistory, benchmarkHistory, periodMonths)
        if (monthly.size < 2) return null

        val upMonths = monthly.filter { it.third >= 0.0 }
        val downMonths = monthly.filter { it.third < 0.0 }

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

        val fundUpCagr = compoundedCagrPct(upMonths.map { it.second })
        val benchUpCagr = compoundedCagrPct(upMonths.map { it.third })
        val fundDownCagr = compoundedCagrPct(downMonths.map { it.second })
        val benchDownCagr = compoundedCagrPct(downMonths.map { it.third })

        val ucr = if (fundUpCagr != null && benchUpCagr != null && abs(benchUpCagr) > 1e-6) {
            (fundUpCagr / benchUpCagr) * 100.0
        } else null
        val dcr = if (fundDownCagr != null && benchDownCagr != null && abs(benchDownCagr) > 1e-6) {
            (fundDownCagr / benchDownCagr) * 100.0
        } else null
        val captureRatio = if (ucr != null && dcr != null && abs(dcr) > 1e-6) {
            ucr / dcr
        } else null

        val startDate = monthly.first().first
        val endDate = monthly.last().first
        val fSub = fundHistory.filter { !it.date.isBefore(startDate) && !it.date.isAfter(endDate) }
        val bSub = benchmarkHistory.filter { !it.date.isBefore(startDate) && !it.date.isAfter(endDate) }

        return FreefincalCaptureResult(
            fundCode = fundCode,
            fundName = fundName,
            benchmarkCode = benchmarkCode,
            benchmarkName = benchmarkName,
            periodLabel = periodLabel,
            startDate = startDate,
            endDate = endDate,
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
            benchUlcerIndex = calculateUlcerIndex(bSub)
        )
    }

    /**
     * Freefincal rolling consistency metrics across overlapping [window] periods:
     * - Return Outperformance Consistency: % of windows where fund >= benchmark
     * - Upside Performance Consistency: % of positive-benchmark windows where fund > benchmark
     * - Downside Protection Consistency: % of negative-benchmark windows where fund > benchmark
     */
    fun calculateFreefincalRollingConsistency(
        fundHistory: List<NavPoint>,
        benchmarkHistory: List<NavPoint>,
        window: RollingWindow
    ): FreefincalConsistencyResult? {
        val fRoll = calculateRollingReturns(fundHistory, window) ?: return null
        val bRoll = calculateRollingReturns(benchmarkHistory, window) ?: return null

        val fByYm = fRoll.points.associateBy { java.time.YearMonth.from(it.endDate) }
        val bByYm = bRoll.points.associateBy { java.time.YearMonth.from(it.endDate) }
        val common = fByYm.keys.intersect(bByYm.keys).sorted()
        if (common.size < 2) return null

        var outperf = 0
        var upTotal = 0
        var upBeat = 0
        var downTotal = 0
        var downBeat = 0

        for (ym in common) {
            val fRet = fByYm[ym]!!.returnPercent
            val bRet = bByYm[ym]!!.returnPercent
            if (fRet >= bRet) outperf++
            if (bRet >= 0.0) {
                upTotal++
                if (fRet > bRet) upBeat++
            } else {
                downTotal++
                if (fRet > bRet) downBeat++
            }
        }

        val total = common.size.toDouble()
        return FreefincalConsistencyResult(
            window = window,
            totalWindows = common.size,
            returnOutperformanceConsistencyPct = (outperf / total) * 100.0,
            upsideWindows = upTotal,
            upsidePerformanceConsistencyPct = if (upTotal > 0) (upBeat / upTotal.toDouble()) * 100.0 else null,
            downsideWindows = downTotal,
            downsideProtectionConsistencyPct = if (downTotal > 0) (downBeat / downTotal.toDouble()) * 100.0 else null
        )
    }

    /**
     * Computes running 90-day Ulcer Index (per freefincal Oct 2025 article) aligned by YearMonth
     * between fund and benchmark, returning the % of periods where fund UI < benchmark UI.
     */
    fun calculateFreefincalUlcerScore(
        fundHistory: List<NavPoint>,
        benchmarkHistory: List<NavPoint>,
        periodMonths: Long? = null,
        lookbackDays: Long = 90L
    ): FreefincalUlcerScoreResult? {
        fun rolling90dByMonth(raw: List<NavPoint>): Map<java.time.YearMonth, Double> {
            val pts = raw.filter { it.nav > 0.0 }.sortedBy { it.date }.distinctBy { it.date }
            if (pts.size < 3) return emptyMap()
            val out = LinkedHashMap<java.time.YearMonth, Double>()
            var left = 0
            for (right in pts.indices) {
                val endDate = pts[right].date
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
                    out[java.time.YearMonth.from(endDate)] = sqrt(sumSq / count.toDouble())
                }
            }
            return out
        }

        val fMap = rolling90dByMonth(fundHistory)
        val bMap = rolling90dByMonth(benchmarkHistory)
        val common = fMap.keys.intersect(bMap.keys).sorted()
        if (common.size < 3) return null

        val filtered = if (periodMonths != null) {
            val cutoff = common.last().minusMonths(periodMonths)
            val sub = common.filter { !it.isBefore(cutoff) }
            if (sub.size >= 3) sub else common
        } else common

        var beatCount = 0
        var comparableCount = 0
        var fSum = 0.0
        var bSum = 0.0
        for (ym in filtered) {
            val fUi = fMap[ym]!!
            val bUi = bMap[ym]!!
            fSum += fUi
            bSum += bUi
            // Skip zero-drawdown ties where neither fund nor benchmark experienced any stress
            if (fUi < 1e-6 && bUi < 1e-6) continue
            comparableCount++
            if (fUi < bUi) beatCount++
        }
        val n = filtered.size.toDouble()
        val scorePct = if (comparableCount > 0) (beatCount / comparableCount.toDouble()) * 100.0 else 0.0
        return FreefincalUlcerScoreResult(
            totalPeriods = if (comparableCount > 0) comparableCount else filtered.size,
            ulcerScorePct = scorePct,
            fundAvgUlcer90d = fSum / n,
            benchAvgUlcer90d = bSum / n
        )
    }

    /**
     * Normalizes raw AMFI category strings so singular/plural variants merge cleanly
     * (e.g., "Equity Scheme - Large Cap Fund" & "Equity Schemes - Large Cap Fund" -> "Large Cap Fund").
     */
    fun normalizeCategoryName(rawCategory: String): String {
        val stripped = rawCategory
            .replace("Open Ended Schemes", "", ignoreCase = true)
            .replace("Close Ended Schemes", "Close Ended", ignoreCase = true)
            .replace("Interval Fund Schemes", "Interval", ignoreCase = true)
            .replace("(", "")
            .replace(")", "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (stripped.isBlank()) return "Other"

        val afterDash = stripped
            .replace(Regex("^(Equity|Debt|Hybrid|Other|Income/Debt Oriented|Solution Oriented)\\s+Schemes?\\s*-\\s*", RegexOption.IGNORE_CASE), "")
            .trim()

        val lower = afterDash.lowercase(java.util.Locale.ENGLISH)
        return when {
            lower.contains("elss") -> "ELSS"
            lower.contains("flexi cap") -> "Flexi Cap Fund"
            lower.contains("multi cap") -> "Multi Cap Fund"
            lower.contains("large & mid") || lower.contains("large and mid") -> "Large & Mid Cap Fund"
            lower.contains("large cap") -> "Large Cap Fund"
            lower.contains("mid cap") -> "Mid Cap Fund"
            lower.contains("small cap") -> "Small Cap Fund"
            lower.contains("balanced advantage") || lower.contains("dynamic asset allocation") -> "Balanced Advantage"
            lower.contains("aggressive hybrid") -> "Aggressive Hybrid"
            lower.contains("conservative hybrid") -> "Conservative Hybrid"
            lower.contains("banking and psu") || lower.contains("banking & psu") -> "Banking & PSU Debt"
            lower.contains("corporate bond") -> "Corporate Bond Fund"
            lower.contains("liquid") -> "Liquid Fund"
            lower.contains("index fund") -> "Index Funds"
            afterDash.isNotBlank() -> afterDash
            else -> stripped
        }
    }

    /**
     * Smart default benchmark scheme code (AMFI index-fund proxy, user-overridable in UI).
     * Mid/Small Cap default to Nifty Midcap 150 Index (147622); Debt/Liquid to SBI Liquid (119800);
     * Large/Large & Mid/Flexi/ELSS/Hybrid default to UTI Nifty 50 Index (120716 Direct / 100822 Regular).
     */
    fun defaultBenchmarkCodeForCategory(normalizedCategory: String, plan: String): Int {
        val lower = normalizedCategory.lowercase(java.util.Locale.ENGLISH)
        return when {
            lower.contains("liquid") || lower.contains("corporate bond") || lower.contains("banking") || lower.contains("debt") || lower.contains("gilt") -> 119800
            lower.contains("large & mid") || lower.contains("large and mid") -> if (plan.contains("Regular", ignoreCase = true)) 100822 else 120716
            lower.contains("mid cap") || lower.contains("small cap") -> 147622
            plan.contains("Regular", ignoreCase = true) -> 100822
            else -> 120716
        }
    }

    fun sortFreefincalRankings(
        items: List<FreefincalCategoryRankItem>,
        sortBy: FreefincalSortOption
    ): List<FreefincalCategoryRankItem> {
        return when (sortBy) {
            FreefincalSortOption.RETURN_CONSISTENCY ->
                items.sortedWith(
                    compareByDescending<FreefincalCategoryRankItem> { it.consistency?.returnOutperformanceConsistencyPct ?: -1.0 }
                        .thenByDescending { it.consistency?.downsideProtectionConsistencyPct ?: -1.0 }
                )
            FreefincalSortOption.DOWNSIDE_PROTECTION ->
                items.sortedWith(
                    compareByDescending<FreefincalCategoryRankItem> { it.consistency?.downsideProtectionConsistencyPct ?: -1.0 }
                        .thenByDescending { it.consistency?.returnOutperformanceConsistencyPct ?: -1.0 }
                )
            FreefincalSortOption.ULCER_SCORE ->
                items.sortedWith(
                    compareByDescending<FreefincalCategoryRankItem> { it.ulcerScore?.ulcerScorePct ?: -1.0 }
                        .thenByDescending { it.consistency?.returnOutperformanceConsistencyPct ?: -1.0 }
                )
            FreefincalSortOption.CAPTURE_RATIO ->
                items.sortedWith(
                    compareByDescending<FreefincalCategoryRankItem> {
                        val c = it.capture
                        when {
                            c?.downsideCaptureRatioPct != null && c.downsideCaptureRatioPct < 0.0 -> 1_000.0 + (c.upsideCaptureRatioPct ?: 0.0)
                            else -> c?.captureRatio ?: -999.0
                        }
                    }
                )
            FreefincalSortOption.UPSIDE_CONSISTENCY ->
                items.sortedWith(
                    compareByDescending<FreefincalCategoryRankItem> { it.consistency?.upsidePerformanceConsistencyPct ?: -1.0 }
                        .thenByDescending { it.consistency?.returnOutperformanceConsistencyPct ?: -1.0 }
                )
            FreefincalSortOption.LOWEST_ULCER ->
                items.sortedWith(
                    compareBy<FreefincalCategoryRankItem> { it.ulcerIndex ?: Double.MAX_VALUE }
                        .thenByDescending { it.consistency?.returnOutperformanceConsistencyPct ?: -1.0 }
                )
        }
    }

    fun calculateDrawdownSeries(
        rawPoints: List<NavPoint>,
        baselinePeak: Double? = null
    ): List<DrawdownPoint> {
        val points = rawPoints
            .filter { it.nav > 0.0 }
            .sortedBy { it.date }
            .distinctBy { it.date }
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
     * Uses the previous year's final available NAV as the baseline for each year and each month.
     */
    fun calculateCalendarAndMonthlyReturns(rawPoints: List<NavPoint>): List<CalendarYearReturn> {
        val points = rawPoints.filter { it.nav > 0.0 }.sortedBy { it.date }
        if (points.size < 2) return emptyList()

        val byYear = points.groupBy { it.date.year }.toSortedMap()
        val years = byYear.keys.toList()
        val result = ArrayList<CalendarYearReturn>(years.size)

        for (year in years) {
            val yearPoints = byYear[year].orEmpty()
            if (yearPoints.isEmpty()) continue

            val prevYearEnd = points.lastOrNull { it.date.year < year }
            val yearBase = prevYearEnd ?: yearPoints.first()
            val yearEnd = yearPoints.last()
            val yearRet = if (yearEnd.date.isAfter(yearBase.date)) {
                calculateAbsoluteReturn(yearBase.nav, yearEnd.nav)
            } else null
            val isPartial = (prevYearEnd == null && yearPoints.first().date.monthValue > 1) ||
                yearEnd.date.monthValue < 12

            val byMonth = yearPoints.groupBy { it.date.monthValue }
            val monthCells = (1..12).map { m ->
                val mPoints = byMonth[m]
                if (mPoints.isNullOrEmpty()) {
                    MonthlyReturnCell(m, null)
                } else {
                    val mEnd = mPoints.last()
                    val mPrev = points.lastOrNull {
                        it.date.year < year || (it.date.year == year && it.date.monthValue < m)
                    } ?: mPoints.first()
                    val ret = if (mEnd.date.isAfter(mPrev.date)) {
                        calculateAbsoluteReturn(mPrev.nav, mEnd.nav)
                    } else null
                    MonthlyReturnCell(m, ret)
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
     * Averages normalized peer curves over the target fund's dates, rescaled to the target fund's
     * starting NAV so it overlays directly on [NavHistoryChart].
     */
    fun calculateCategoryAverageOverlay(
        targetPoints: List<NavPoint>,
        peerHistories: List<List<NavPoint>>
    ): List<NavPoint> {
        if (targetPoints.size < 2 || peerHistories.isEmpty()) return emptyList()
        val startDate = targetPoints.first().date
        val endDate = targetPoints.last().date
        val startBaseNav = targetPoints.first().nav
        if (startBaseNav <= 0.0) return emptyList()

        // Precompute each peer's base NAV at or near startDate (within 45 days)
        val usablePeers = peerHistories.mapNotNull { raw ->
            val sorted = raw.filter { it.nav > 0.0 }.sortedBy { it.date }
            val basePt = sorted.firstOrNull { !it.date.isBefore(startDate) && ChronoUnit.DAYS.between(startDate, it.date) <= 45L }
                ?: sorted.lastOrNull { !it.date.isAfter(startDate) && ChronoUnit.DAYS.between(it.date, startDate) <= 45L }
                ?: return@mapNotNull null
            if (sorted.last().date.isBefore(endDate.minusDays(45L))) return@mapNotNull null
            basePt.nav to sorted
        }
        if (usablePeers.isEmpty()) return emptyList()

        val overlay = ArrayList<NavPoint>(targetPoints.size)
        for (tp in targetPoints) {
            var sumRatio = 0.0
            var count = 0
            for ((peerBase, peerPts) in usablePeers) {
                val nearest = peerPts.lastOrNull { !it.date.isAfter(tp.date) } ?: continue
                if (ChronoUnit.DAYS.between(nearest.date, tp.date) <= 65L) {
                    sumRatio += (nearest.nav / peerBase)
                    count++
                }
            }
            if (count > 0) {
                overlay.add(NavPoint(tp.date, startBaseNav * (sumRatio / count)))
            }
        }
        return if (overlay.size >= 2) overlay else emptyList()
    }

    /**
     * Returns (1-based rank, total peers, Top X% rounded up) where rank 1 = highest return.
     */
    fun computeRankAndTopPercent(targetValue: Double?, allValues: List<Double>): Triple<Int?, Int, Int?> {
        if (targetValue == null || allValues.isEmpty()) return Triple(null, allValues.size, null)
        val sortedDesc = allValues.sortedDescending()
        val betterCount = sortedDesc.count { it > targetValue + 1e-9 }
        val rank = betterCount + 1
        val topPct = ((rank.toDouble() / sortedDesc.size.toDouble()) * 100.0).let {
            kotlin.math.ceil(it).toInt().coerceIn(1, 100)
        }
        return Triple(rank, sortedDesc.size, topPct)
    }

    fun calculateDirectRegularComparison(
        directScheme: Scheme,
        directHistory: List<NavPoint>,
        regularScheme: Scheme,
        regularHistory: List<NavPoint>,
        isViewingDirect: Boolean
    ): DirectRegularComparison {
        val dRet = calculateReturnsSummary(directHistory)
        val rRet = calculateReturnsSummary(regularHistory)

        val endD = directHistory.lastOrNull()?.date
        val endR = regularHistory.lastOrNull()?.date
        val commonEnd = if (endD != null && endR != null) minOf(endD, endR) else LocalDate.now()
        val start5Y = commonEnd.minusYears(5)

        val dLs = simulateLumpsum(directScheme.schemeCode, directScheme.schemeName, directHistory, 100_000.0, start5Y, commonEnd)
        val rLs = simulateLumpsum(regularScheme.schemeCode, regularScheme.schemeName, regularHistory, 100_000.0, start5Y, commonEnd)
        val dSip = simulateSip(directScheme.schemeCode, directScheme.schemeName, directHistory, 10_000.0, start5Y, commonEnd)
        val rSip = simulateSip(regularScheme.schemeCode, regularScheme.schemeName, regularHistory, 10_000.0, start5Y, commonEnd)

        return DirectRegularComparison(
            directScheme = directScheme,
            regularScheme = regularScheme,
            isViewingDirect = isViewingDirect,
            oneYearGapPct = if (dRet.oneYear != null && rRet.oneYear != null) dRet.oneYear - rRet.oneYear else null,
            threeYearCagrGapPct = if (dRet.threeYearsCagr != null && rRet.threeYearsCagr != null) dRet.threeYearsCagr - rRet.threeYearsCagr else null,
            fiveYearCagrGapPct = if (dRet.fiveYearsCagr != null && rRet.fiveYearsCagr != null) dRet.fiveYearsCagr - rRet.fiveYearsCagr else null,
            fiveYearLumpsumExtraInr = if (dLs != null && rLs != null) dLs.currentValue - rLs.currentValue else null,
            fiveYearSipExtraInr = if (dSip != null && rSip != null) dSip.currentValue - rSip.currentValue else null,
            fiveYearLumpsumDirectValue = dLs?.currentValue,
            fiveYearLumpsumRegularValue = rLs?.currentValue,
            fiveYearSipDirectValue = dSip?.currentValue,
            fiveYearSipRegularValue = rSip?.currentValue
        )
    }

    /**
     * Exact XIRR solver using Newton-Raphson with a bracketed bisection fallback.
     * Returns annualized percentage (e.g., 14.5 for 14.5%).
     */
    fun calculateXirr(cashFlows: List<CashFlow>): Double? {
        if (cashFlows.size < 2) return null
        val sorted = cashFlows.filter { abs(it.amount) > 1e-9 }.sortedBy { it.date }
        if (sorted.size < 2) return null

        val hasPositive = sorted.any { it.amount > 0 }
        val hasNegative = sorted.any { it.amount < 0 }
        if (!hasPositive || !hasNegative) return null

        val t0 = sorted.first().date
        val years = sorted.map { ChronoUnit.DAYS.between(t0, it.date) / 365.25 }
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

    fun simulateSip(
        schemeCode: Int,
        schemeName: String,
        rawHistory: List<NavPoint>,
        monthlyAmount: Double,
        startDate: LocalDate,
        endDate: LocalDate,
        annualStepUpPercent: Double = 0.0
    ): InvestmentSimulationResult? {
        if (monthlyAmount <= 0.0 || rawHistory.isEmpty() || !endDate.isAfter(startDate)) return null
        val history = rawHistory.sortedBy { it.date }.filter { !it.date.isAfter(endDate) }
        if (history.isEmpty()) return null

        val lastPoint = history.last()
        val effectiveStart = history.firstOrNull { !it.date.isBefore(startDate) }?.date ?: return null
        if (!lastPoint.date.isAfter(effectiveStart)) return null

        val cashFlows = mutableListOf<CashFlow>()
        val series = mutableListOf<SimulationPoint>()
        var totalInvested = 0.0
        var totalUnits = 0.0
        var installments = 0
        var currentMonthly = monthlyAmount
        var currentYearOffset = 0

        var scheduledDate = startDate
        var lastUsedDate: LocalDate? = null

        while (!scheduledDate.isAfter(lastPoint.date)) {
            val yearOffset = ChronoUnit.MONTHS.between(startDate, scheduledDate).toInt() / 12
            if (yearOffset > currentYearOffset) {
                currentYearOffset = yearOffset
                if (annualStepUpPercent > 0.0) {
                    currentMonthly = monthlyAmount * (1.0 + annualStepUpPercent / 100.0).pow(yearOffset)
                }
            }

            val nextScheduled = scheduledDate.plusMonths(1)
            val scheduledYm = java.time.YearMonth.from(scheduledDate)
            val onOrAfter = history.firstOrNull { !it.date.isBefore(scheduledDate) }
            val navPoint = when {
                onOrAfter != null && onOrAfter.date.isBefore(nextScheduled) -> onOrAfter
                else -> history.firstOrNull { java.time.YearMonth.from(it.date) == scheduledYm }
                    ?: history.lastOrNull { !it.date.isAfter(scheduledDate) }
                    ?: onOrAfter
            } ?: break

            // Avoid double-buying on the exact same sparse historical NAV point in the same month
            if (lastUsedDate == null || navPoint.date != lastUsedDate) {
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
            }
            scheduledDate = nextScheduled
        }

        if (installments == 0 || totalInvested <= 0.0) return null

        val currentValue = totalUnits * lastPoint.nav
        if (series.last().date != lastPoint.date) {
            series.add(SimulationPoint(lastPoint.date, totalInvested, currentValue))
        }
        cashFlows.add(CashFlow(lastPoint.date, currentValue))

        val absGain = currentValue - totalInvested
        val absRet = (absGain / totalInvested) * 100.0
        val xirr = calculateXirr(cashFlows)

        return InvestmentSimulationResult(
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
            series = series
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
        val history = rawHistory.sortedBy { it.date }.filter { !it.date.isAfter(endDate) }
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
        val sorted = points.sortedBy { it.date }
        val base = sorted.firstOrNull()?.nav ?: return emptyList()
        if (base <= 0.0) return emptyList()
        return sorted.map { it.date to (it.nav / base) * 100.0 }
    }

    /**
     * Computes overlapping rolling returns across all available windows of length [window].
     * Uses absolute returns for windows <= 1Y and annualized CAGR for > 1Y (3Y, 5Y).
     * Runs in O(N) time using a two-pointer scan.
     */
    fun calculateRollingReturns(
        rawPoints: List<NavPoint>,
        window: RollingWindow
    ): RollingReturnSummary? {
        val points = rawPoints.filter { it.nav > 0.0 }.sortedBy { it.date }
        if (points.size < 2) return null

        val result = ArrayList<RollingReturnPoint>()
        var startIdx = 0
        val minRequiredDays = (window.months * 25L).coerceAtLeast(15L)

        for (endIdx in points.indices) {
            val end = points[endIdx]
            val targetStart = end.date.minusMonths(window.months)

            // Advance startIdx to the last point <= targetStart
            while (startIdx + 1 < endIdx && !points[startIdx + 1].date.isAfter(targetStart)) {
                startIdx++
            }
            val start = points[startIdx]
            if (start.date.isAfter(targetStart)) continue

            val days = ChronoUnit.DAYS.between(start.date, end.date)
            if (days < minRequiredDays) continue

            // Guard against huge stale gaps (e.g. missing > 45 days beyond window target)
            val gapFromTarget = ChronoUnit.DAYS.between(start.date, targetStart)
            if (gapFromTarget > 65L) continue

            val pct = if (window.annualized) {
                calculateCagr(start.nav, end.nav, days)
            } else {
                calculateAbsoluteReturn(start.nav, end.nav)
            } ?: continue

            if (!pct.isNaN() && !pct.isInfinite()) {
                result.add(RollingReturnPoint(startDate = start.date, endDate = end.date, returnPercent = pct))
            }
        }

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
        val positiveCount = result.count { it.returnPercent > 0.0 }
        val negativeCount = result.count { it.returnPercent < 0.0 }
        val total = result.size.toDouble()

        val bNeg = result.count { it.returnPercent < 0.0 }
        val b0to8 = result.count { it.returnPercent >= 0.0 && it.returnPercent < 8.0 }
        val b8to12 = result.count { it.returnPercent >= 8.0 && it.returnPercent < 12.0 }
        val b12to15 = result.count { it.returnPercent >= 12.0 && it.returnPercent < 15.0 }
        val b15to20 = result.count { it.returnPercent >= 15.0 && it.returnPercent < 20.0 }
        val b20plus = result.count { it.returnPercent >= 20.0 }

        val buckets = listOf(
            ReturnBucket("< 0%", bNeg, (bNeg / total) * 100.0),
            ReturnBucket("0–8%", b0to8, (b0to8 / total) * 100.0),
            ReturnBucket("8–12%", b8to12, (b8to12 / total) * 100.0),
            ReturnBucket("12–15%", b12to15, (b12to15 / total) * 100.0),
            ReturnBucket("15–20%", b15to20, (b15to20 / total) * 100.0),
            ReturnBucket("> 20%", b20plus, (b20plus / total) * 100.0)
        )

        return RollingReturnSummary(
            window = window,
            points = result,
            average = avg,
            median = median,
            min = minPt.returnPercent,
            minPoint = minPt,
            max = maxPt.returnPercent,
            maxPoint = maxPt,
            positiveCount = positiveCount,
            negativeCount = negativeCount,
            positivePercent = (positiveCount / total) * 100.0,
            buckets = buckets
        )
    }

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
