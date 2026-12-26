package com.pankajanand.historicalmf.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Basis of a plan's NAV history for return calculations.
 *
 * Growth-plan NAVs retain income, so NAV changes approximate total return (ignoring
 * exit loads and taxes). IDCW and Bonus NAVs fall when distributions or bonus units
 * are paid, and AMFI NAV history contains no payout/bonus data; their NAV changes are
 * therefore NAV *price* returns only and must not be treated as total returns.
 */
enum class ReturnBasis(val label: String) {
    TOTAL_RETURN("Total return"),
    NAV_PRICE_RETURN("NAV price return");

    val supportsTotalReturnAnalytics: Boolean
        get() = this == TOTAL_RETURN

    companion object {
        /**
         * Only the canonical Growth option is eligible for total-return analytics. All
         * ingestion paths canonicalise `optionType` via
         * [com.pankajanand.historicalmf.data.AmfiCsvParser.classifyOption] to
         * `{Growth, IDCW, Bonus, Other}`, and every SQL/fuzzy Growth predicate uses the
         * same trimmed, case-insensitive equality (`LOWER(TRIM(option_type)) = 'growth'`).
         * Raw strings such as "Growth Option" are classified at ingest time and never
         * reach this check stored in the database.
         */
        fun forOptionType(optionType: String): ReturnBasis =
            if (optionType.trim().equals("Growth", ignoreCase = true)) TOTAL_RETURN else NAV_PRICE_RETURN
    }
}

data class Scheme(
    val schemeCode: Int,
    val schemeName: String,
    val amc: String = "",
    val category: String = "",
    val plan: String = "",
    val optionType: String = "",
    val isinPayout: String = "",
    val isinReinvestment: String = "",
    val latestNav: Double? = null,
    val latestDate: String? = null,
    val prevNav: Double? = null,
    val isWatchlisted: Boolean = false,
    val isCompared: Boolean = false
) {
    val dayChangePercent: Double?
        get() {
            val curr = latestNav ?: return null
            val prev = prevNav ?: return null
            if (prev <= 0.0) return null
            return ((curr - prev) / prev) * 100.0
        }

    val dayChangeAbsolute: Double?
        get() {
            val curr = latestNav ?: return null
            val prev = prevNav ?: return null
            return curr - prev
        }

    // Derived metadata is cached EAGERLY in body properties (not lazy, not getters) so
    // repeated UI/list access does not reclassify; day-change stays live above because
    // it must reflect the newest latest/prev NAVs. Body properties are excluded from the
    // data-class equals/hashCode/toString/copy/componentN surface: only primary
    // constructor fields participate, and every copy recomputes from its new args.
    val sebiInfo: SebiCategoryInfo = SebiCategories.classify(category)
    val shortAmc: String = amc.replace("Mutual Fund", "").trim().ifBlank { "Other AMC" }
    val returnBasis: ReturnBasis = ReturnBasis.forOptionType(optionType)

    val sebiGroup: SebiGroup
        get() = sebiInfo.group

    val shortCategory: String
        get() = sebiInfo.name

    /**
     * True only for Growth options, where NAV changes approximate total return and
     * return/risk analytics are meaningful. IDCW/Bonus/Other plans return NAV price
     * changes that exclude distributions or bonus units.
     */
    val supportsTotalReturnAnalytics: Boolean
        get() = returnBasis.supportsTotalReturnAnalytics
}

data class NavPoint(
    val date: LocalDate,
    val nav: Double
)

enum class TimeRange(val label: String, val months: Long?) {
    ONE_MONTH("1M", 1),
    THREE_MONTHS("3M", 3),
    SIX_MONTHS("6M", 6),
    ONE_YEAR("1Y", 12),
    THREE_YEARS("3Y", 36),
    FIVE_YEARS("5Y", 60),
    TEN_YEARS("10Y", 120),
    MAX("MAX", null)
}

enum class SortOption(val label: String) {
    NAME_ASC("Name (A–Z)"),
    NAV_DESC("Highest NAV"),
    DAY_CHANGE_DESC("Top Gainers (1D · Growth)"),
    DAY_CHANGE_ASC("Top Losers (1D · Growth)"),
    CODE_ASC("Scheme Code")
}

data class SchemeFilter(
    val query: String = "",
    val plan: String = "All",
    val optionType: String = "All",
    val sebiGroup: SebiGroup? = null,
    val category: String = "All", // Official SEBI category name
    val amc: String = "All",
    val sort: SortOption = SortOption.NAME_ASC,
    /** When set, only schemes with at least this many stored NAV points are returned. */
    val minNavPoints: Int? = null,
    /** Orders blank-query results by stored NAV history size (descending). */
    val sortByNavPointsDesc: Boolean = false
) {
    val activeFilterCount: Int
        get() = listOf(plan != "All", optionType != "All", sebiGroup != null, category != "All", amc != "All").count { it }
}

data class ReturnsSummary(
    val oneMonth: Double? = null,
    val threeMonths: Double? = null,
    val sixMonths: Double? = null,
    val oneYear: Double? = null,
    val threeYearsCagr: Double? = null,
    val fiveYearsCagr: Double? = null,
    val maxReturn: Double? = null,
    val maxIsAnnualized: Boolean = false,
    /**
     * Per-period metadata for the six finite tiles (1M/3M/6M/1Y/3Y/5Y; no 10Y, no MAX).
     * Each entry is the same [PeriodReturn] instance its scalar tile was derived from,
     * so callers can label or inspect the real measurement window behind a tile.
     */
    val periodReturns: Map<TimeRange, PeriodReturn> = emptyMap(),
    /**
     * MAX window metadata: actual first/last clean NAV dates, elapsed days, and
     * completeness. Defaults describe an unpopulated summary (fewer than two
     * clean NAVs); a populated summary is always complete for MAX by definition.
     */
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val days: Long? = null,
    val isCompletePeriod: Boolean = false
)

/**
 * A period return with the actual NAV dates/days used, so callers share one baseline
 * definition and can label or inspect the real measurement window.
 */
data class PeriodReturn(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val days: Long,
    val startNav: Double,
    val endNav: Double,
    val absoluteReturnPercent: Double,
    val cagrPercent: Double?,
    val returnPercent: Double,
    val isAnnualized: Boolean,
    /**
     * Calendar window the caller requested. Defaults describe a window measured
     * exactly as requested; production selectors pass the real requested dates so
     * a shrunken window (late-starting or early-ending history) stays visible.
     */
    val requestedStartDate: LocalDate = startDate,
    val requestedEndDate: LocalDate = endDate,
    /**
     * True only when the actual measurement window covers the requested window:
     * the baseline is not after the requested start and the end is not before
     * the requested end.
     */
    val isCompletePeriod: Boolean = !startDate.isAfter(requestedStartDate) && !endDate.isBefore(requestedEndDate)
)

data class RiskMetrics(
    val periodHigh: Double? = null,
    val periodLow: Double? = null,
    val annualizedVolatility: Double? = null,
    val downsideDeviation: Double? = null,
    val sharpeRatio: Double? = null,
    val sortinoRatio: Double? = null,
    val calmarRatio: Double? = null,
    val ulcerIndex: Double? = null,
    val maxDrawdown: Double? = null,
    val maxDrawdownPeakDate: LocalDate? = null,
    val maxDrawdownTroughDate: LocalDate? = null,
    val maxDrawdownRecoveryDate: LocalDate? = null,
    val peakToTroughDays: Long? = null,
    val troughToRecoveryDays: Long? = null,
    val recoveryDays: Long? = null,
    val isDrawdownRecovered: Boolean = true
)

/**
 * Exact freefincal methodology Upside/Downside Capture Ratios based on aligned monthly returns.
 * Up-months: r_bench >= 0. Down-months: r_bench < 0.
 * Upside CAGR = (product(1 + r_i))^(12 / N_up) - 1; Downside CAGR similarly for N_down.
 * Upside Capture % = (Fund Upside CAGR / Bench Upside CAGR) * 100.
 * Downside Capture % = (Fund Downside CAGR / Bench Downside CAGR) * 100.
 * Capture Ratio = Upside Capture / Downside Capture; null when Downside Capture <= 0.
 */
data class FreefincalCaptureResult(
    val fundCode: Int,
    val fundName: String,
    val benchmarkCode: Int,
    val benchmarkName: String,
    val periodLabel: String,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val totalMonths: Int,
    val upMonths: Int,
    val downMonths: Int,
    val fundUpsideCagrPct: Double?,
    val benchUpsideCagrPct: Double?,
    val upsideCaptureRatioPct: Double?,
    val fundDownsideCagrPct: Double?,
    val benchDownsideCagrPct: Double?,
    val downsideCaptureRatioPct: Double?,
    val captureRatio: Double?,
    val fundUlcerIndex: Double?,
    val benchUlcerIndex: Double?,
    /** Requested window length in months; null for MAX. */
    val requestedMonths: Long? = null,
    /** Days spanned by the aligned fund window (fund dates, not benchmark dates). */
    val days: Long = ChronoUnit.DAYS.between(startDate, endDate),
    /**
     * False when interior months were skipped (misaligned month-ends or missing
     * common months), so fewer monthly returns were produced than the requested
     * window covers. Existing values are unaffected and stay non-null.
     */
    val isCompletePeriod: Boolean = true
)

/**
 * Freefincal rolling 90-day Ulcer Score (Oct 2025 screener metric):
 * % of comparable aligned month-end dates where fund Ulcer Index < benchmark Ulcer Index.
 * All-zero-drawdown tie periods are excluded from [totalPeriods] and the averaged Ulcer values;
 * [alignedPeriods] counts all paired sampled month-ends before that exclusion, so interior
 * month-end mismatches dropped from alignment remain distinguishable from zero-drawdown ties.
 */
data class FreefincalUlcerScoreResult(
    val totalPeriods: Int,
    val ulcerScorePct: Double,
    val fundAvgUlcer90d: Double,
    val benchAvgUlcer90d: Double,
    val alignedPeriods: Int = 0
)

/**
 * Freefincal rolling consistency metrics over rolling windows of length [window] on exact
 * common fund/benchmark NAV dates. [totalWindows] counts all aligned rolling windows (not
 * monthly snapshots). Ties (fund return == benchmark return) count as consistent in all three
 * metrics.
 */
data class FreefincalConsistencyResult(
    val window: RollingWindow,
    val totalWindows: Int,
    val returnOutperformanceConsistencyPct: Double,
    val upsideWindows: Int,
    val upsidePerformanceConsistencyPct: Double?,
    val downsideWindows: Int,
    val downsideProtectionConsistencyPct: Double?
)

data class DrawdownPoint(
    val date: LocalDate,
    val drawdownPercent: Double,
    val peakNav: Double,
    val nav: Double
)

data class MonthlyReturnCell(
    val month: Int, // 1..12
    val returnPercent: Double?,
    /** True when the return covers less than the full calendar month (e.g. first available month). */
    val isPartialMonth: Boolean = false,
    /** True when no valid single-month return exists (preceding month missing or its last NAV is not ~1 month before this month's), so no return is reported. */
    val isGapSpanning: Boolean = false
)

data class CalendarYearReturn(
    val year: Int,
    val yearReturnPercent: Double?,
    val isPartialYear: Boolean,
    val months: List<MonthlyReturnCell>
)

data class DirectRegularComparison(
    val directScheme: Scheme,
    val regularScheme: Scheme,
    val isViewingDirect: Boolean,
    val oneYearGapPct: Double?,
    val threeYearCagrGapPct: Double?,
    val fiveYearCagrGapPct: Double?,
    val fiveYearLumpsumExtraInr: Double?,
    val fiveYearSipExtraInr: Double?,
    val fiveYearLumpsumDirectValue: Double?,
    val fiveYearLumpsumRegularValue: Double?,
    val fiveYearSipDirectValue: Double?,
    val fiveYearSipRegularValue: Double?,
    /** Paired period metadata for the aligned windows behind the 1Y/3Y/5Y gap values. */
    val oneYearPeriod: PeriodReturn? = null,
    val threeYearPeriod: PeriodReturn? = null,
    val fiveYearPeriod: PeriodReturn? = null
)

/**
 * Aligned peer-ranking statistics. [totalPeers] counts the aligned comparison universe
 * including the target; [total1Y]/[total3Y]/[total5Y] count funds with a return for that period.
 * Category averages are peer-only (the target is excluded). Ties share the worst rank of the
 * tied group.
 */
data class CategoryPeerStats(
    val totalPeers: Int,
    val rank1Y: Int?,
    val total1Y: Int,
    val topPercent1Y: Int?,
    val rank3Y: Int?,
    val total3Y: Int,
    val topPercent3Y: Int?,
    val rank5Y: Int?,
    val total5Y: Int,
    val topPercent5Y: Int?,
    val categoryAvg1Y: Double?,
    val categoryAvg3Y: Double?,
    val categoryAvg5Y: Double?
)

/** UI-facing category peer ranking built from aligned [CategoryPeerStats]. */
data class CategoryPeerRanking(
    val categoryLabel: String,
    val optionType: String,
    val totalPeers: Int,
    val rank1Y: Int?,
    val total1Y: Int,
    val topPercent1Y: Int?,
    val rank3Y: Int?,
    val total3Y: Int,
    val topPercent3Y: Int?,
    val rank5Y: Int?,
    val total5Y: Int,
    val topPercent5Y: Int?,
    val categoryAvg1Y: Double?,
    val categoryAvg3Y: Double?,
    val categoryAvg5Y: Double?
)

data class CategoryAverageOverlay(
    val points: List<NavPoint>,
    val peerCount: Int
)

data class CashFlow(
    val date: LocalDate,
    val amount: Double // negative for investment outflow, positive for redemption / current value inflow
)

data class SimulationPoint(
    val date: LocalDate,
    val invested: Double,
    val value: Double
)

data class InvestmentSimulationResult(
    val schemeCode: Int,
    val schemeName: String,
    val totalInvested: Double,
    val currentValue: Double,
    val absoluteGain: Double,
    val absoluteReturnPercent: Double,
    val annualizedReturnPercent: Double?, // XIRR for SIP, CAGR for Lumpsum
    val totalUnits: Double,
    val averageNav: Double,
    val installmentsCount: Int,
    val effectiveStartDate: LocalDate,
    val effectiveEndDate: LocalDate,
    val series: List<SimulationPoint>,
    /**
     * Window the caller requested; the effective dates may start later (late
     * NAV history) or end earlier (truncated history) than requested.
     */
    val requestedStartDate: LocalDate = effectiveStartDate,
    val requestedEndDate: LocalDate = effectiveEndDate,
    /** Days spanned by the effective window actually used. */
    val days: Long = ChronoUnit.DAYS.between(effectiveStartDate, effectiveEndDate),
    /** True only when the effective window covers the whole requested window. */
    val isCompletePeriod: Boolean = !effectiveStartDate.isAfter(requestedStartDate) && !effectiveEndDate.isBefore(requestedEndDate)
)

enum class SipDataIssue {
    INVALID_INPUT,
    NO_USABLE_HISTORY,
    INSUFFICIENT_HISTORY,
    SPARSE_HISTORY
}

sealed interface SipSimulationOutcome {
    data class Completed(val result: InvestmentSimulationResult) : SipSimulationOutcome
    data class InsufficientData(val reason: SipDataIssue) : SipSimulationOutcome
}

data class ProjectionResult(
    val totalInvested: Double,
    val estimatedValue: Double,
    val estimatedGain: Double,
    val series: List<SimulationPoint>
)

enum class TxType(val label: String) {
    BUY("BUY"),
    SELL("SELL"),
    DIVIDEND("DIVIDEND"),
    BONUS("BONUS");

    companion object {
        /**
         * Maps a persisted `tx_type` string back to a type, or null for unknown/legacy
         * values so callers can skip the row instead of silently treating it as a BUY.
         */
        fun fromStored(raw: String?): TxType? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

data class PortfolioTransaction(
    val id: Long = 0,
    val schemeCode: Int,
    val schemeName: String = "",
    val txType: TxType,
    val date: LocalDate,
    val amount: Double,
    val nav: Double,
    val units: Double,
    val notes: String = ""
)

data class HoldingSummary(
    val schemeCode: Int,
    val schemeName: String,
    val amc: String,
    val category: String,
    val unitsHeld: Double,
    val avgBuyNav: Double,
    val latestNav: Double,
    val prevNav: Double?,
    val latestDate: String?,
    val investedValue: Double,
    val currentValue: Double,
    val unrealizedPnl: Double,
    val unrealizedPnlPercent: Double,
    val realizedPnl: Double,
    val dayChangeValue: Double,
    val xirrPercent: Double?,
    /** Canonical option of the held scheme ("" for legacy/test constructions). */
    val optionType: String = "",
    /** Recorded cash distributions for this scheme (DIVIDEND transactions). */
    val dividendIncome: Double = 0.0,
    /** Recorded bonus units allotted for this scheme (BONUS transactions). */
    val bonusUnits: Double = 0.0
) {
    /** False for IDCW/Bonus holdings: XIRR/P&L omit unrecorded distributions and bonus units. */
    val supportsTotalReturnAnalytics: Boolean
        get() = ReturnBasis.forOptionType(optionType).supportsTotalReturnAnalytics

    /** True only when scheme metadata proves a non-Growth (NAV-price) holding. */
    val isKnownNonGrowth: Boolean
        get() = optionType.isNotBlank() && !supportsTotalReturnAnalytics

    /** True when the user recorded at least one DIVIDEND/BONUS transaction for this holding. */
    val hasRecordedDistributions: Boolean
        get() = dividendIncome > 0.0 || bonusUnits > 0.0
}

data class AllocationSlice(
    val label: String,
    val value: Double,
    val percent: Double
)

data class PortfolioSummary(
    /** Cost basis of units currently held (not total capital ever deployed). */
    val totalInvested: Double = 0.0,
    val currentValue: Double = 0.0,
    val unrealizedPnl: Double = 0.0,
    val unrealizedPnlPercent: Double = 0.0,
    val realizedPnl: Double = 0.0,
    /** Realized + unrealized P&L (dividend income is shown separately). */
    val totalPnl: Double = 0.0,
    /** Net capital contributed: all BUY costs minus valid SELL proceeds (excludes dividends). */
    val netInvested: Double = 0.0,
    val dayChangeValue: Double = 0.0,
    val dayChangePercent: Double = 0.0,
    val xirrPercent: Double? = null,
    /** Total recorded cash distributions across all portfolio schemes. */
    val dividendIncome: Double = 0.0,
    /** Total recorded bonus units allotted across all portfolio schemes. */
    val bonusUnits: Double = 0.0,
    val holdings: List<HoldingSummary> = emptyList(),
    val categoryAllocation: List<AllocationSlice> = emptyList(),
    val amcAllocation: List<AllocationSlice> = emptyList(),
    /**
     * Total return amount: [totalPnl] plus recorded [dividendIncome] (cash payouts are
     * part of total return even though they are excluded from NAV-price P&L).
     */
    val totalReturnAmount: Double = 0.0,
    /**
     * Total return percent: [totalReturnAmount] ÷ total replay-eligible BUY contributions
     * across all schemes (gross canonical BUY cost, including fully redeemed ones).
     * Null when there are no BUY contributions or the value is non-finite.
     */
    val totalReturnPercent: Double? = null
)

data class DbStats(
    val schemeCount: Int = 0,
    val navRowCount: Int = 0,
    val amcCount: Int = 0,
    val categoryCount: Int = 0,
    val earliestDate: String? = null,
    val latestDate: String? = null,
    val dbSizeBytes: Long = 0L,
    val lastSyncTime: String? = null,
    val dataSource: String = "Offline seed"
)

data class GitHubReleaseInfo(
    val tagName: String,
    val publishedAt: String,
    val assetName: String,
    val assetSizeBytes: Long,
    val downloadUrl: String
)

data class ParsedNavRecord(
    val schemeCode: Int,
    val schemeName: String,
    val amc: String,
    val category: String,
    val plan: String,
    val optionType: String,
    val isinPayout: String,
    val isinReinvestment: String,
    val nav: Double,
    val date: String // YYYY-MM-DD
)

sealed interface SyncStatus {
    data object Idle : SyncStatus
    data class Running(val message: String, val progress: Float? = null) : SyncStatus
    data class Success(val message: String) : SyncStatus
    data class Error(val message: String) : SyncStatus
}

data class MarketSnapshot(
    val totalSchemes: Int = 0,
    val totalAmcs: Int = 0,
    val totalCategories: Int = 0,
    val gainersCount: Int = 0,
    val losersCount: Int = 0,
    val flatCount: Int = 0,
    val latestDate: String? = null
)

enum class ThemeMode(val key: String, val label: String) {
    SYSTEM("system", "System"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun fromKey(key: String?): ThemeMode =
            entries.firstOrNull { it.key == key } ?: LIGHT
    }
}

/**
 * Rolling windows and the return-distribution bucket edges that suit each horizon.
 * [bucketEdgesPercent] are ascending lower bounds for non-negative buckets; the final
 * bucket is open-ended (`>= last edge`), and a separate `< 0%` bucket comes first.
 * Edges are empirically tuned per horizon against rolling-return distributions from
 * the bundled Growth-plan NAV history, using integral round-number percentages that
 * spread observations across all six buckets. Short absolute-return windows stay
 * tighter than annualized windows, and 6M has its own top edge above 20% so
 * half-year absolute moves between 20% and 25% get their own bucket.
 */
enum class RollingWindow(
    val label: String,
    val months: Long,
    val annualized: Boolean,
    val bucketEdgesPercent: List<Double>
) {
    ONE_MONTH("1M", 1, false, listOf(0.0, 1.0, 2.0, 4.0, 7.0)),
    THREE_MONTHS("3M", 3, false, listOf(0.0, 3.0, 6.0, 10.0, 15.0)),
    SIX_MONTHS("6M", 6, false, listOf(0.0, 5.0, 10.0, 15.0, 25.0)),
    ONE_YEAR("1Y", 12, false, listOf(0.0, 5.0, 10.0, 20.0, 35.0)),
    THREE_YEARS("3Y", 36, true, listOf(0.0, 8.0, 13.0, 17.0, 22.0)),
    FIVE_YEARS("5Y", 60, true, listOf(0.0, 9.0, 13.0, 16.0, 20.0))
}

data class RollingReturnPoint(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val returnPercent: Double
)

data class ReturnBucket(
    val label: String,
    val count: Int,
    val percent: Double
)

data class RollingReturnSummary(
    val window: RollingWindow,
    val points: List<RollingReturnPoint>,
    val average: Double,
    val median: Double,
    val min: Double,
    val minPoint: RollingReturnPoint,
    val max: Double,
    val maxPoint: RollingReturnPoint,
    val nonNegativeCount: Int,
    val negativeCount: Int,
    val nonNegativePercent: Double,
    val buckets: List<ReturnBucket>
)
