package com.pankajanand.historicalmf.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pankajanand.historicalmf.data.MfRepository
import com.pankajanand.historicalmf.domain.CalendarYearReturn
import com.pankajanand.historicalmf.domain.CategoryPeerRanking
import com.pankajanand.historicalmf.domain.DirectRegularComparison
import com.pankajanand.historicalmf.domain.DrawdownPoint
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.FreefincalCaptureResult
import com.pankajanand.historicalmf.domain.FreefincalConsistencyResult
import com.pankajanand.historicalmf.domain.FreefincalUlcerScoreResult
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.ReturnsSummary
import com.pankajanand.historicalmf.domain.RiskMetrics
import com.pankajanand.historicalmf.domain.RollingReturnPoint
import com.pankajanand.historicalmf.domain.RollingWindow
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.TimeRange
import com.pankajanand.historicalmf.ui.components.ChangePill
import com.pankajanand.historicalmf.ui.components.CleanCard
import com.pankajanand.historicalmf.ui.components.DrawdownChart
import com.pankajanand.historicalmf.ui.components.MonthlyReturnHeatmap
import com.pankajanand.historicalmf.ui.components.NavHistoryChart
import com.pankajanand.historicalmf.ui.components.NavPriceReturnNotice
import com.pankajanand.historicalmf.ui.components.PeriodCaption
import com.pankajanand.historicalmf.ui.components.RangeSelectorRow
import com.pankajanand.historicalmf.ui.components.ReturnDistributionBars
import com.pankajanand.historicalmf.ui.components.RollingReturnsChart
import com.pankajanand.historicalmf.ui.components.SchemePickerDialog
import com.pankajanand.historicalmf.ui.components.TagBadge
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossColor
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchemeDetailScreen(
    schemeCode: Int,
    repository: MfRepository,
    onBack: () -> Unit,
    onOpenScheme: (Int) -> Unit = {},
    onOpenCalculator: (Int, Boolean) -> Unit,
    onAddToPortfolio: (Int) -> Unit,
    onGoToSync: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val dataVersion by repository.dataVersion.collectAsState()
    val riskFreeRate by repository.riskFreeRate.collectAsState()

    var scheme by remember { mutableStateOf<Scheme?>(null) }
    var fullHistory by remember { mutableStateOf<List<NavPoint>>(emptyList()) }
    var peerRanking by remember { mutableStateOf<CategoryPeerRanking?>(null) }
    var peerHistories by remember { mutableStateOf<List<List<NavPoint>>>(emptyList()) }
    var directRegComp by remember { mutableStateOf<DirectRegularComparison?>(null) }

    var selectedRange by remember { mutableStateOf(TimeRange.ONE_YEAR) }
    var drawdownRange by remember { mutableStateOf(TimeRange.MAX) }
    var ddFromAth by remember { mutableStateOf(false) }
    var captureRange by remember { mutableStateOf(TimeRange.MAX) }
    var consistencyWindow by remember { mutableStateOf(RollingWindow.THREE_YEARS) }
    var showCategoryOverlay by remember { mutableStateOf(true) }
    var scrubbedPoint by remember { mutableStateOf<NavPoint?>(null) }
    var scrubbedDd by remember { mutableStateOf<DrawdownPoint?>(null) }

    var benchmarkCode by remember { mutableStateOf<Int?>(null) }
    var benchmarkScheme by remember { mutableStateOf<Scheme?>(null) }
    var benchmarkHistory by remember { mutableStateOf<List<NavPoint>>(emptyList()) }
    var showBenchmarkPicker by remember { mutableStateOf(false) }

    // Non-Growth plans (IDCW/Bonus/Other) provide NAV price history only: AMFI history has
    // no distribution or bonus-unit data, so all return/risk/capture analytics are hidden.
    val analyticsEnabled = scheme?.supportsTotalReturnAnalytics == true

    LaunchedEffect(schemeCode, dataVersion) {
        val loadedScheme = repository.getSchemeByCode(schemeCode)
        scheme = loadedScheme
        // repository.getNavHistory already returns cleaned (positive finite, sorted, deduped) data.
        val loadedHist = repository.getNavHistory(schemeCode)
        fullHistory = loadedHist
        if (loadedScheme != null && loadedScheme.supportsTotalReturnAnalytics) {
            directRegComp = repository.getDirectRegularComparison(loadedScheme, loadedHist)
            val (ranking, peers) = repository.getCategoryPeersAnalytics(loadedScheme, loadedHist)
            peerRanking = ranking
            peerHistories = peers
            if (benchmarkCode == null) {
                val isRegular = loadedScheme.plan.contains("Regular", ignoreCase = true)
                val earliest = loadedHist.firstOrNull()?.date
                val defaultBench = when {
                    loadedScheme.schemeCode == 120716 -> 100822
                    isRegular || (earliest != null && earliest.year < 2013) -> 100822
                    else -> 120716
                }
                benchmarkCode = defaultBench
            }
        } else {
            directRegComp = null
            peerRanking = null
            peerHistories = emptyList()
            benchmarkCode = null
            benchmarkScheme = null
            benchmarkHistory = emptyList()
        }
    }

    LaunchedEffect(benchmarkCode, dataVersion) {
        val code = benchmarkCode ?: return@LaunchedEffect
        // Defence-in-depth: capture analytics require a Growth benchmark (pickers are
        // already growthOnly, but never compute capture against an IDCW/Bonus NAV).
        val loaded = repository.getSchemeByCode(code)?.takeIf { it.supportsTotalReturnAnalytics }
        benchmarkScheme = loaded
        benchmarkHistory = if (loaded != null) repository.getNavHistory(code) else emptyList()
    }

    // One selection per range: the chart/risk point slice and the period return for the
    // selected range come from the same pass, so the hero value and its window metadata
    // can never disagree. The drawdown range and the full-history returns summary stay
    // separate by design.
    val selectedRangeSelection = remember(fullHistory, selectedRange) {
        FinanceMath.selectRange(fullHistory, selectedRange)
    }
    val rangePoints = selectedRangeSelection.rangePoints
    val rangeReturn = selectedRangeSelection.periodReturn
    val rangeMeta = periodMetaOf(rangeReturn, selectedRange.label, selectedRange.months)
    val heroCaption = periodDetailCaption(rangeMeta, selectedRange.label, selectedRange.months)
    val categoryOverlayDetails = remember(rangePoints, peerHistories, analyticsEnabled) {
        if (!analyticsEnabled || peerHistories.isEmpty()) null
        else FinanceMath.calculateCategoryAverageOverlayDetails(rangePoints, peerHistories)
    }
    val categoryOverlay = categoryOverlayDetails?.points
    val visibleCategoryOverlay = if (showCategoryOverlay) categoryOverlay else null
    val chartPoints = remember(rangePoints, visibleCategoryOverlay) {
        FinanceMath.trimChartPointsToOverlayStart(rangePoints, visibleCategoryOverlay)
    }
    val categoryOverlayLabel = FinanceMath.formatCategoryOverlayLabel(categoryOverlayDetails?.peerCount)
    LaunchedEffect(chartPoints) {
        scrubbedPoint = null
    }
    val returnsSummary = remember(fullHistory, analyticsEnabled) {
        if (analyticsEnabled) FinanceMath.calculateReturnsSummary(fullHistory) else ReturnsSummary()
    }
    val riskMetrics = remember(rangePoints, riskFreeRate, analyticsEnabled) {
        if (analyticsEnabled) FinanceMath.calculateRiskMetrics(rangePoints, riskFreeRate) else RiskMetrics()
    }
    val ddPoints = remember(fullHistory, drawdownRange, analyticsEnabled) {
        if (analyticsEnabled) FinanceMath.filterByRange(fullHistory, drawdownRange) else emptyList()
    }
    val ddBaselinePeakPoint = remember(fullHistory, ddPoints, ddFromAth, analyticsEnabled) {
        if (analyticsEnabled && ddFromAth && ddPoints.isNotEmpty()) {
            FinanceMath.findAthPeakBefore(fullHistory, ddPoints.first().date)
        } else null
    }
    val drawdownSeries = remember(ddPoints, ddBaselinePeakPoint, analyticsEnabled) {
        if (analyticsEnabled) {
            FinanceMath.calculateDrawdownSeries(ddPoints, baselinePeak = ddBaselinePeakPoint?.nav)
        } else emptyList()
    }
    val ddRiskMetrics = remember(ddPoints, ddBaselinePeakPoint, riskFreeRate, analyticsEnabled) {
        if (analyticsEnabled) {
            FinanceMath.calculateRiskMetrics(
                ddPoints,
                riskFreeRate,
                baselinePeak = ddBaselinePeakPoint?.nav,
                baselinePeakDate = ddBaselinePeakPoint?.date
            )
        } else RiskMetrics()
    }
    val captureResult = remember(scheme, fullHistory, benchmarkScheme, benchmarkHistory, captureRange, analyticsEnabled) {
        val s = scheme
        val b = benchmarkScheme
        if (analyticsEnabled && s != null && b != null && fullHistory.size >= 3 && benchmarkHistory.size >= 3) {
            FinanceMath.calculateFreefincalCapture(
                fundCode = s.schemeCode,
                fundName = s.schemeName,
                fundHistory = fullHistory,
                benchmarkCode = b.schemeCode,
                benchmarkName = b.schemeName,
                benchmarkHistory = benchmarkHistory,
                periodLabel = captureRange.label,
                periodMonths = captureRange.months
            )
        } else null
    }
    val ulcerScoreResult = remember(fullHistory, benchmarkHistory, captureRange, analyticsEnabled) {
        if (analyticsEnabled && fullHistory.size >= 3 && benchmarkHistory.size >= 3) {
            FinanceMath.calculateFreefincalUlcerScore(fullHistory, benchmarkHistory, periodMonths = captureRange.months)
        } else null
    }
    val consistencyResult = remember(fullHistory, benchmarkHistory, consistencyWindow, analyticsEnabled) {
        if (analyticsEnabled && fullHistory.size >= 3 && benchmarkHistory.size >= 3) {
            FinanceMath.calculateFreefincalRollingConsistency(fullHistory, benchmarkHistory, consistencyWindow)
        } else null
    }
    val calendarYears = remember(fullHistory, analyticsEnabled) {
        if (analyticsEnabled) FinanceMath.calculateCalendarAndMonthlyReturns(fullHistory) else emptyList()
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                    title = {
                        Text(
                            scheme?.shortAmc ?: "Scheme #$schemeCode",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        scheme?.let { s ->
                            IconButton(onClick = {
                                scope.launch {
                                    val (added, err) = repository.toggleCompare(s.schemeCode)
                                    onShowMessage(err ?: if (added) "Added to Compare" else "Removed from Compare")
                                }
                            }) {
                                Icon(
                                    Icons.Default.CompareArrows,
                                    contentDescription = "Compare",
                                    tint = if (s.isCompared) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    val added = repository.toggleWatchlist(s.schemeCode)
                                    onShowMessage(if (added) "Added to Watchlist" else "Removed from Watchlist")
                                }
                            }) {
                                Icon(
                                    if (s.isWatchlisted) Icons.Default.Bookmark else Icons.Outlined.BookmarkBorder,
                                    contentDescription = "Watchlist",
                                    tint = if (s.isWatchlisted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                )
                HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    ) { padding ->
        val s = scheme
        if (s == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Hero Chart Card (with Category Avg overlay toggle)
            CleanCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(s.schemeName, style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TagBadge(
                            s.plan,
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        TagBadge(s.optionType)
                        if (!s.supportsTotalReturnAnalytics) {
                            TagBadge(
                                "NAV price only",
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        TagBadge(s.shortCategory)
                    }
                    Spacer(Modifier.height(14.dp))

                    val displayNav = scrubbedPoint?.nav ?: s.latestNav
                    val displayDate = scrubbedPoint?.date?.format(DateTimeFormatter.ofPattern("dd MMM yyyy"))
                        ?: s.latestDate
                        ?: "—"

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column {
                            Text(
                                if (scrubbedPoint != null) "NAV on $displayDate" else "Latest NAV ($displayDate)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                displayNav?.let { FinanceMath.formatNav(it) } ?: "—",
                                style = MaterialTheme.typography.headlineLarge
                            )
                        }
                        if (scrubbedPoint == null) {
                            ChangePill(
                                s.dayChangePercent,
                                prefix = if (s.supportsTotalReturnAnalytics) null else "NAV"
                            )
                        } else if (chartPoints.isNotEmpty()) {
                            ChangePill(
                                FinanceMath.calculateAbsoluteReturn(chartPoints.first().nav, scrubbedPoint!!.nav),
                                prefix = if (s.supportsTotalReturnAnalytics) null else "NAV"
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (rangeReturn != null) {
                            val period = rangeReturn
                            val heroLabel = if (s.supportsTotalReturnAnalytics) {
                                selectedRange.label
                            } else {
                                "${selectedRange.label} NAV price return"
                            }
                            val heroValue = FinanceMath.formatPercent(period.absoluteReturnPercent) +
                                (period.cagrPercent?.let { cagr ->
                                    ", ${if (s.supportsTotalReturnAnalytics) "CAGR" else "NAV price CAGR"} ${FinanceMath.formatPercent(cagr)}"
                                } ?: "")
                            // Merge the return row and its window caption into one
                            // accessibility announcement when a caption exists.
                            val heroA11y = if (heroCaption != null) {
                                periodAccessibilityText(heroLabel, heroValue, rangeMeta, selectedRange.label, selectedRange.months)
                            } else null
                            Row(
                                modifier = (if (heroA11y != null) {
                                    Modifier.clearAndSetSemantics { contentDescription = heroA11y }
                                } else {
                                    Modifier
                                }).weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    "$heroLabel: ${FinanceMath.formatPercent(period.absoluteReturnPercent)}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (period.absoluteReturnPercent >= 0) gainColor() else lossColor()
                                )
                                period.cagrPercent?.let { cagr ->
                                    Text(
                                        if (s.supportsTotalReturnAnalytics) {
                                            "CAGR: ${FinanceMath.formatPercent(cagr)}"
                                        } else {
                                            "NAV price CAGR: ${FinanceMath.formatPercent(cagr)}"
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (cagr >= 0) gainColor() else lossColor()
                                    )
                                }
                            }
                        } else if (fullHistory.size >= 2) {
                            Text(
                                "Not enough history for ${selectedRange.label} return",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Spacer(Modifier.width(1.dp))
                        }

                        if (categoryOverlay != null) {
                            FilterChip(
                                selected = showCategoryOverlay,
                                onClick = {
                                    showCategoryOverlay = !showCategoryOverlay
                                    scrubbedPoint = null
                                },
                                label = { Text(categoryOverlayLabel, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    // Hidden for complete windows; disclosed for partial or off-target ones.
                    PeriodCaption(heroCaption)

                    Spacer(Modifier.height(10.dp))
                    NavHistoryChart(
                        points = chartPoints,
                        overlaySeries = visibleCategoryOverlay,
                        overlayLabel = categoryOverlayLabel,
                        priceReturnOnly = !s.supportsTotalReturnAnalytics,
                        onScrub = { scrubbedPoint = it }
                    )
                    Spacer(Modifier.height(12.dp))
                    RangeSelectorRow(
                        selected = selectedRange,
                        onSelect = {
                            selectedRange = it
                            scrubbedPoint = null
                        }
                    )

                    if (fullHistory.size <= 5) {
                        Spacer(Modifier.height(12.dp))
                        Surface(
                            onClick = onGoToSync,
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.CloudSync, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Only ${fullHistory.size} recent NAV points stored locally. Sync funds.db.tar.gz from GitHub Releases for full history, peer ranking, drawdown & rolling charts.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                }
            }

            // Non-Growth plans: AMFI NAV history is price-only (no distributions/bonus units).
            if (!s.supportsTotalReturnAnalytics) {
                NavPriceReturnNotice(optionType = s.optionType)
            }

            // Quick Actions
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onOpenCalculator(s.schemeCode, true) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.Calculate, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("SIP", maxLines = 1)
                }
                OutlinedButton(
                    onClick = { onOpenCalculator(s.schemeCode, false) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Lumpsum", maxLines = 1) }
                OutlinedButton(
                    onClick = { onAddToPortfolio(s.schemeCode) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Invest", maxLines = 1)
                }
            }

            // 2. Category Peer Ranking Card
            peerRanking?.let { pr ->
                CleanCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Category Peer Ranking", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${pr.totalPeers} aligned funds",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            "${pr.categoryLabel} (${pr.optionType})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        // Per-period metadata from the fund's own summary; a null rank with
                        // a non-empty universe explains itself instead of a bare "—".
                        val oneYearMeta = periodMetaOf(returnsSummary.periodReturns[TimeRange.ONE_YEAR], "1Y", 12L)
                        val threeYearMeta = periodMetaOf(returnsSummary.periodReturns[TimeRange.THREE_YEARS], "3Y", 36L)
                        val fiveYearMeta = periodMetaOf(returnsSummary.periodReturns[TimeRange.FIVE_YEARS], "5Y", 60L)
                        val oneYearCaption = when {
                            pr.rank1Y == null && pr.total1Y > 0 -> "No 1Y history"
                            else -> periodTileCaption(oneYearMeta, "1Y", 12L)
                        }
                        val threeYearCaption = when {
                            pr.rank3Y == null && pr.total3Y > 0 -> "No 3Y history"
                            else -> periodTileCaption(threeYearMeta, "3Y", 36L)
                        }
                        val fiveYearCaption = when {
                            pr.rank5Y == null && pr.total5Y > 0 -> "No 5Y history"
                            else -> periodTileCaption(fiveYearMeta, "5Y", 60L)
                        }
                        fun rankValueSummary(rank: Int?, total: Int, topPercent: Int?, categoryAvg: Double?): String {
                            val parts = mutableListOf(
                                when {
                                    rank != null -> "#$rank of $total"
                                    total > 0 -> "no rank of $total"
                                    else -> "no ranked funds"
                                }
                            )
                            topPercent?.let { parts.add("Top $it%") }
                            categoryAvg?.let { parts.add("category average ${FinanceMath.formatPercent(it)}") }
                            return parts.joinToString(", ")
                        }
                        val oneYearA11y = if (oneYearCaption != null) {
                            periodAccessibilityText(
                                "1Y Rank",
                                rankValueSummary(pr.rank1Y, pr.total1Y, pr.topPercent1Y, pr.categoryAvg1Y),
                                oneYearMeta, "1Y", 12L
                            )
                        } else null
                        val threeYearA11y = if (threeYearCaption != null) {
                            periodAccessibilityText(
                                "3Y Rank",
                                rankValueSummary(pr.rank3Y, pr.total3Y, pr.topPercent3Y, pr.categoryAvg3Y),
                                threeYearMeta, "3Y", 36L
                            )
                        } else null
                        val fiveYearA11y = if (fiveYearCaption != null) {
                            periodAccessibilityText(
                                "5Y Rank",
                                rankValueSummary(pr.rank5Y, pr.total5Y, pr.topPercent5Y, pr.categoryAvg5Y),
                                fiveYearMeta, "5Y", 60L
                            )
                        } else null
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PeerRankTile(
                                "1Y Rank", pr.rank1Y, pr.total1Y, pr.topPercent1Y, pr.categoryAvg1Y,
                                Modifier.weight(1f), caption = oneYearCaption, contentDescription = oneYearA11y
                            )
                            PeerRankTile(
                                "3Y Rank", pr.rank3Y, pr.total3Y, pr.topPercent3Y, pr.categoryAvg3Y,
                                Modifier.weight(1f), caption = threeYearCaption, contentDescription = threeYearA11y
                            )
                            PeerRankTile(
                                "5Y Rank", pr.rank5Y, pr.total5Y, pr.topPercent5Y, pr.categoryAvg5Y,
                                Modifier.weight(1f), caption = fiveYearCaption, contentDescription = fiveYearA11y
                            )
                        }
                        if (listOf(oneYearCaption, threeYearCaption, fiveYearCaption).any { !it.isNullOrBlank() }) {
                            PeriodCaption("Period notes show this fund's actual measured window.")
                        }
                        Text(
                            "Per-period counts differ when a peer lacks that history; averages exclude this fund; ties share the worst tied rank.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 3. Direct vs Regular Cost Impact Card (hidden when no metric is computable;
            // incomplete period metadata alone still displays so the shared-window gap
            // is explained rather than silently dropped).
            directRegComp?.takeIf { comp ->
                comp.oneYearGapPct != null || comp.threeYearCagrGapPct != null ||
                    comp.fiveYearCagrGapPct != null || comp.fiveYearLumpsumExtraInr != null ||
                    comp.fiveYearSipExtraInr != null ||
                    comp.oneYearPeriod?.isCompletePeriod == false ||
                    comp.threeYearPeriod?.isCompletePeriod == false ||
                    comp.fiveYearPeriod?.isCompletePeriod == false
            }?.let { comp ->
                DirectRegularCard(comp = comp, onOpenSibling = onOpenScheme)
            }

            // 4. Historical Returns & Risk Ratios Card (with configurable Risk-Free Rate)
            // Restricted to Growth plans: IDCW/Bonus NAV price returns exclude distributions.
            if (s.supportsTotalReturnAnalytics) {
            CleanCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Historical Returns", style = MaterialTheme.typography.titleMedium)
                    // Trailing metadata for the six finite tiles: each caption comes from the
                    // same PeriodReturn instance as its scalar tile, and complete windows
                    // stay caption-free.
                    fun tileMeta(range: TimeRange): PeriodMeta? =
                        periodMetaOf(returnsSummary.periodReturns[range], range.label, range.months)
                    fun tileCaption(range: TimeRange, value: Double?): String? =
                        if (value == null) null else periodTileCaption(tileMeta(range), range.label, range.months)
                    fun tileA11y(range: TimeRange, tileLabel: String, value: Double?): String? {
                        val caption = tileCaption(range, value)
                        return if (caption == null || value == null) null
                        else periodAccessibilityText(tileLabel, FinanceMath.formatPercent(value), tileMeta(range), range.label, range.months)
                    }
                    val anyBaselineDrift = listOf(
                        TimeRange.ONE_MONTH, TimeRange.THREE_MONTHS, TimeRange.SIX_MONTHS,
                        TimeRange.ONE_YEAR, TimeRange.THREE_YEARS, TimeRange.FIVE_YEARS
                    ).any { periodDisplayState(tileMeta(it)) == PeriodDisplayState.BASELINE_DRIFT }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile(
                            "1M Abs", returnsSummary.oneMonth, Modifier.weight(1f),
                            caption = tileCaption(TimeRange.ONE_MONTH, returnsSummary.oneMonth),
                            contentDescription = tileA11y(TimeRange.ONE_MONTH, "1M Abs", returnsSummary.oneMonth)
                        )
                        MetricTile(
                            "3M Abs", returnsSummary.threeMonths, Modifier.weight(1f),
                            caption = tileCaption(TimeRange.THREE_MONTHS, returnsSummary.threeMonths),
                            contentDescription = tileA11y(TimeRange.THREE_MONTHS, "3M Abs", returnsSummary.threeMonths)
                        )
                        MetricTile(
                            "6M Abs", returnsSummary.sixMonths, Modifier.weight(1f),
                            caption = tileCaption(TimeRange.SIX_MONTHS, returnsSummary.sixMonths),
                            contentDescription = tileA11y(TimeRange.SIX_MONTHS, "6M Abs", returnsSummary.sixMonths)
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile(
                            "1Y Abs", returnsSummary.oneYear, Modifier.weight(1f),
                            caption = tileCaption(TimeRange.ONE_YEAR, returnsSummary.oneYear),
                            contentDescription = tileA11y(TimeRange.ONE_YEAR, "1Y Abs", returnsSummary.oneYear)
                        )
                        MetricTile(
                            "3Y CAGR", returnsSummary.threeYearsCagr, Modifier.weight(1f),
                            caption = tileCaption(TimeRange.THREE_YEARS, returnsSummary.threeYearsCagr),
                            contentDescription = tileA11y(TimeRange.THREE_YEARS, "3Y CAGR", returnsSummary.threeYearsCagr)
                        )
                        MetricTile(
                            "5Y CAGR", returnsSummary.fiveYearsCagr, Modifier.weight(1f),
                            caption = tileCaption(TimeRange.FIVE_YEARS, returnsSummary.fiveYearsCagr),
                            contentDescription = tileA11y(TimeRange.FIVE_YEARS, "5Y CAGR", returnsSummary.fiveYearsCagr)
                        )
                    }
                    if (anyBaselineDrift) {
                        PeriodCaption(PERIOD_BASIS_NOTE)
                    }
                    HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Risk Ratios (${selectedRange.label})", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Rf ${String.format("%.1f%%", riskFreeRate)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    // The risk window is the chart/risk slice, which may start later than
                    // the requested cutoff on sparse history; disclose that when clamped.
                    PeriodCaption(
                        rangeWindowCaption(
                            rangePoints.firstOrNull()?.date,
                            rangePoints.lastOrNull()?.date,
                            selectedRange.label,
                            selectedRange.months
                        )
                    )
                    // Risk-free rate preset selector
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(5.0, 6.0, 6.5, 7.0, 7.5).forEach { rf ->
                            FilterChip(
                                selected = kotlin.math.abs(riskFreeRate - rf) < 0.05,
                                onClick = { scope.launch { repository.setRiskFreeRate(rf) } },
                                label = { Text("${String.format("%.1f%%", rf)}", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RatioTile("Sharpe", riskMetrics.sharpeRatio, Modifier.weight(1f))
                        RatioTile("Sortino", riskMetrics.sortinoRatio, Modifier.weight(1f))
                        RatioTile("Calmar", riskMetrics.calmarRatio, Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InfoTile("Volatility", riskMetrics.annualizedVolatility?.let { String.format("%.2f%%", it) } ?: "—", Modifier.weight(1f))
                        InfoTile("Downside Dev", riskMetrics.downsideDeviation?.let { String.format("%.2f%%", it) } ?: "—", Modifier.weight(1f))
                        InfoTile(
                            "Recovery",
                            when {
                                riskMetrics.maxDrawdown == null || riskMetrics.maxDrawdown!! >= -0.01 -> "None"
                                riskMetrics.recoveryDays == null -> "—"
                                riskMetrics.isDrawdownRecovered -> formatDuration(riskMetrics.recoveryDays!!)
                                else -> "${formatDuration(riskMetrics.recoveryDays!!)}*"
                            },
                            Modifier.weight(1f)
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InfoTile("Ulcer Index", riskMetrics.ulcerIndex?.let { String.format("%.2f", it) } ?: "—", Modifier.weight(1f))
                        InfoTile("Max Drawdown", riskMetrics.maxDrawdown?.let { String.format("%.2f%%", it) } ?: "—", Modifier.weight(1f))
                        MetricTile(
                            if (returnsSummary.maxIsAnnualized) "MAX CAGR" else "MAX Abs",
                            returnsSummary.maxReturn,
                            Modifier.weight(1f)
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InfoTile("Period High", riskMetrics.periodHigh?.let { FinanceMath.formatNav(it) } ?: "—", Modifier.weight(1f))
                        InfoTile("Period Low", riskMetrics.periodLow?.let { FinanceMath.formatNav(it) } ?: "—", Modifier.weight(1f))
                    }
                    PeriodCaption(CAGR_BASIS_NOTE)
                }
            }
            }

            // 5. Underwater Drawdown Chart Card (independent range, default MAX)
            if (s.supportsTotalReturnAnalytics && fullHistory.size >= 2) {
                CleanCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Drawdown (${drawdownRange.label})", style = MaterialTheme.typography.titleMedium)
                            Text(
                                scrubbedDd?.let { "${it.date}: ${String.format("%.2f%%", it.drawdownPercent)}" }
                                    ?: "Peak-to-trough %",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (scrubbedDd != null) lossColor() else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        // Independent Drawdown range selector
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            listOf(TimeRange.ONE_YEAR, TimeRange.THREE_YEARS, TimeRange.FIVE_YEARS, TimeRange.TEN_YEARS, TimeRange.MAX).forEach { r ->
                                val active = r == drawdownRange
                                Surface(
                                    onClick = {
                                        drawdownRange = r
                                        scrubbedDd = null
                                    },
                                    shape = RoundedCornerShape(7.dp),
                                    color = if (active) MaterialTheme.colorScheme.surface else androidx.compose.ui.graphics.Color.Transparent,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(modifier = Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                        Text(
                                            r.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                        if (drawdownRange != TimeRange.MAX) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(
                                    selected = !ddFromAth,
                                    onClick = { ddFromAth = false },
                                    label = { Text("Peak in ${drawdownRange.label}", style = MaterialTheme.typography.labelSmall) }
                                )
                                FilterChip(
                                    selected = ddFromAth,
                                    onClick = { ddFromAth = true },
                                    label = { Text("From All-Time High", style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                        if (drawdownSeries.size >= 2) {
                            DrawdownChart(points = drawdownSeries, onScrub = { scrubbedDd = it })
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            InfoTile(
                                "Max DD",
                                ddRiskMetrics.maxDrawdown?.let { String.format("%.2f%%", it) } ?: "—",
                                Modifier.weight(1f)
                            )
                            InfoTile(
                                "Ulcer Index",
                                ddRiskMetrics.ulcerIndex?.let { String.format("%.2f", it) } ?: "—",
                                Modifier.weight(1f)
                            )
                            InfoTile(
                                "Total Underwater",
                                when {
                                    ddRiskMetrics.maxDrawdown == null || ddRiskMetrics.maxDrawdown!! >= -0.01 -> "None"
                                    ddRiskMetrics.recoveryDays == null -> "—"
                                    ddRiskMetrics.isDrawdownRecovered -> formatDuration(ddRiskMetrics.recoveryDays!!)
                                    else -> "${formatDuration(ddRiskMetrics.recoveryDays!!)}*"
                                },
                                Modifier.weight(1f)
                            )
                        }
                        if (ddRiskMetrics.maxDrawdownPeakDate != null && ddRiskMetrics.maxDrawdownTroughDate != null) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Peak: ${ddRiskMetrics.maxDrawdownPeakDate}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Trough: ${ddRiskMetrics.maxDrawdownTroughDate}", style = MaterialTheme.typography.labelSmall, color = lossColor())
                                Text(
                                    ddRiskMetrics.maxDrawdownRecoveryDate?.let { "Rec: $it" } ?: "Not recovered",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (ddRiskMetrics.isDrawdownRecovered) gainColor() else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (ddRiskMetrics.peakToTroughDays != null || ddRiskMetrics.troughToRecoveryDays != null) {
                                Text(
                                    "Fall: ${ddRiskMetrics.peakToTroughDays?.let { formatDuration(it) } ?: "—"} · Recovery from trough: ${ddRiskMetrics.troughToRecoveryDays?.let { formatDuration(it) } ?: "—"}${if (!ddRiskMetrics.isDrawdownRecovered) " (ongoing)" else ""}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // 6. Freefincal Upside / Downside Capture & Consistency Card
            if (s.supportsTotalReturnAnalytics) {
                FreefincalCaptureCard(
                    benchmarkScheme = benchmarkScheme,
                    captureRange = captureRange,
                    onSelectRange = { captureRange = it },
                    consistencyWindow = consistencyWindow,
                    onSelectConsistencyWindow = { consistencyWindow = it },
                    captureResult = captureResult,
                    ulcerScoreResult = ulcerScoreResult,
                    consistencyResult = consistencyResult,
                    onPickBenchmark = { showBenchmarkPicker = true }
                )
            }

            // 7. Rolling Returns Card
            if (s.supportsTotalReturnAnalytics) {
                RollingReturnsCard(fullHistory = fullHistory)
            }

            // 8. Calendar Years & Monthly Return Heatmap Card
            if (s.supportsTotalReturnAnalytics && calendarYears.isNotEmpty()) {
                CalendarHeatmapCard(years = calendarYears)
            }

            // Scheme Metadata
            CleanCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Scheme Information", style = MaterialTheme.typography.titleMedium)
                    DetailRow("Scheme Code", s.schemeCode.toString())
                    DetailRow("AMC", s.amc.ifBlank { "—" })
                    DetailRow("Category", s.shortCategory)
                    DetailRow("Plan / Option", "${s.plan} · ${s.optionType}")
                    DetailRow("ISIN (Growth / Payout)", s.isinPayout.ifBlank { "—" })
                    DetailRow("ISIN (Reinvestment)", s.isinReinvestment.ifBlank { "—" })
                    DetailRow("NAV Data Points", "${fullHistory.size}")
                    DetailRow(
                        "Date Coverage",
                        if (fullHistory.isNotEmpty()) "${fullHistory.first().date} → ${fullHistory.last().date}" else "—"
                    )
                }
            }
        }
    }

    if (showBenchmarkPicker) {
        SchemePickerDialog(
            title = "Select Benchmark Fund",
            repository = repository,
            growthOnly = true,
            onDismiss = { showBenchmarkPicker = false },
            onSelect = { chosen ->
                benchmarkCode = chosen.schemeCode
                showBenchmarkPicker = false
            }
        )
    }
}

@Composable
private fun PeerRankTile(
    label: String,
    rank: Int?,
    total: Int,
    topPercent: Int?,
    categoryAvg: Double?,
    modifier: Modifier = Modifier,
    caption: String? = null,
    contentDescription: String? = null
) {
    val description = contentDescription
    Column(
        modifier = modifier
            .then(
                if (description != null) {
                    Modifier.clearAndSetSemantics { this.contentDescription = description }
                } else {
                    Modifier
                }
            )
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        Text(
            when {
                rank != null -> "#$rank / $total"
                total > 0 -> "— / $total"
                else -> "—"
            },
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        if (topPercent != null) {
            Text(
                "Top $topPercent%",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (topPercent <= 25) gainColor() else MaterialTheme.colorScheme.primary
            )
        }
        categoryAvg?.let {
            Text(
                "Avg ${FinanceMath.formatPercent(it)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!caption.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            PeriodCaption(caption, maxLines = 2)
        }
    }
}

@Composable
private fun DirectRegularCard(
    comp: DirectRegularComparison,
    onOpenSibling: (Int) -> Unit
) {
    val sibling = if (comp.isViewingDirect) comp.regularScheme else comp.directScheme
    val siblingLabel = if (comp.isViewingDirect) "Regular" else "Direct"

    // Paired period metadata behind the gap values. The domain already guarantees a
    // non-null period implies a non-null gap, but the defensive branches keep a null
    // gap + incomplete window explainable if that contract ever changes.
    val oneYearMeta = periodMetaOf(comp.oneYearPeriod, "1Y", 12L)
    val threeYearMeta = periodMetaOf(comp.threeYearPeriod, "3Y", 36L)
    val fiveYearMeta = periodMetaOf(comp.fiveYearPeriod, "5Y", 60L)

    fun gapExtras(meta: PeriodMeta?, value: Double?, tileLabel: String, periodLabel: String, months: Long): Pair<String?, String?> {
        val insufficient = value == null && meta?.isCompletePeriod == false
        val caption = if (insufficient) {
            insufficientCommonHistoryCaption()
        } else {
            periodTileCaption(meta, periodLabel, months)
        }
        val description = if (caption == null) {
            null
        } else if (insufficient) {
            insufficientCommonHistoryAccessibilityText(tileLabel)
        } else {
            periodAccessibilityText(tileLabel, value?.let { FinanceMath.formatPercent(it) } ?: "—", meta, periodLabel, months)
        }
        return caption to description
    }

    val (oneYearCaption, oneYearA11y) = gapExtras(oneYearMeta, comp.oneYearGapPct, "1Y Gap", "1Y", 12L)
    val (threeYearCaption, threeYearA11y) = gapExtras(threeYearMeta, comp.threeYearCagrGapPct, "3Y CAGR Gap", "3Y", 36L)
    val (fiveYearCaption, fiveYearA11y) = gapExtras(fiveYearMeta, comp.fiveYearCagrGapPct, "5Y CAGR Gap", "5Y", 60L)

    CleanCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Direct vs Regular Impact", style = MaterialTheme.typography.titleMedium)
                TagBadge(
                    text = if (comp.isViewingDirect) "Viewing Direct" else "Viewing Regular",
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile(
                    "1Y Gap", comp.oneYearGapPct, Modifier.weight(1f),
                    caption = oneYearCaption, contentDescription = oneYearA11y
                )
                MetricTile(
                    "3Y CAGR Gap", comp.threeYearCagrGapPct, Modifier.weight(1f),
                    caption = threeYearCaption, contentDescription = threeYearA11y
                )
                MetricTile(
                    "5Y CAGR Gap", comp.fiveYearCagrGapPct, Modifier.weight(1f),
                    caption = fiveYearCaption, contentDescription = fiveYearA11y
                )
            }
            if (comp.fiveYearLumpsumExtraInr != null || comp.fiveYearSipExtraInr != null) {
                // The 5Y backtest values only show for complete windows, but the heading
                // still discloses a drifted baseline or a partial measurement window.
                val wealthState = periodDisplayState(fiveYearMeta)
                val wealthCaption = when (wealthState) {
                    PeriodDisplayState.BASELINE_DRIFT -> periodDetailCaption(fiveYearMeta, "5Y", 60L)
                    PeriodDisplayState.PARTIAL -> periodDetailCaption(fiveYearMeta, "5Y", 60L)
                    else -> null
                }
                val wealthHeading = if (wealthState == PeriodDisplayState.PARTIAL) {
                    "Extra wealth earned by Direct Plan (partial 5Y window)"
                } else {
                    "Extra wealth earned by Direct Plan (5Y actual)"
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            wealthHeading,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        PeriodCaption(wealthCaption)
                        comp.fiveYearLumpsumExtraInr?.let { extra ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("₹1L Lumpsum", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "+${FinanceMath.formatInr(extra)}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (extra >= 0) gainColor() else lossColor()
                                )
                            }
                        }
                        if (comp.fiveYearSipExtraInr != null) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("₹10k / mo SIP", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "+${FinanceMath.formatInr(comp.fiveYearSipExtraInr)}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (comp.fiveYearSipExtraInr >= 0) gainColor() else lossColor()
                                )
                            }
                        } else {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("₹10k / mo SIP", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "Insufficient NAV history",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = { onOpenSibling(sibling.schemeCode) },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "Open $siblingLabel Plan (#${sibling.schemeCode} · ${sibling.latestNav?.let { FinanceMath.formatNav(it) } ?: "—"})",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CalendarHeatmapCard(years: List<CalendarYearReturn>) {
    val withReturn = years.filter { it.yearReturnPercent != null }
    val best = withReturn.maxByOrNull { it.yearReturnPercent!! }
    val worst = withReturn.minByOrNull { it.yearReturnPercent!! }

    CleanCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Calendar Years & Monthly Heatmap", style = MaterialTheme.typography.titleMedium)
            if (best != null && worst != null && best.year != worst.year) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        "Best Year (${best.year}${if (best.isPartialYear) "*" else ""})",
                        best.yearReturnPercent,
                        Modifier.weight(1f)
                    )
                    MetricTile(
                        "Worst Year (${worst.year}${if (worst.isPartialYear) "*" else ""})",
                        worst.yearReturnPercent,
                        Modifier.weight(1f)
                    )
                }
            }
            MonthlyReturnHeatmap(years = years)
            Text(
                "* Partial calendar year/month based on available NAV dates. " +
                    "In month cells, — means no valid single-month return (preceding month missing, or its NAVs are not about a month apart); " +
                    "· means no NAV that month. Swipe horizontally to view all months.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: Double?,
    modifier: Modifier = Modifier,
    caption: String? = null,
    contentDescription: String? = null
) {
    val description = contentDescription
    Column(
        modifier = modifier
            .then(
                if (description != null) {
                    Modifier.clearAndSetSemantics { this.contentDescription = description }
                } else {
                    Modifier
                }
            )
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(3.dp))
        Text(
            value?.let { FinanceMath.formatPercent(it) } ?: "—",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = when {
                value == null -> MaterialTheme.colorScheme.onSurfaceVariant
                value >= 0 -> gainColor()
                else -> lossColor()
            }
        )
        if (!caption.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            PeriodCaption(caption, maxLines = 2)
        }
    }
}

@Composable
private fun RatioTile(label: String, value: Double?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(3.dp))
        Text(
            value?.let { String.format("%.2f", it) } ?: "—",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = when {
                value == null -> MaterialTheme.colorScheme.onSurfaceVariant
                value >= 1.0 -> gainColor()
                value < 0.0 -> lossColor()
                else -> MaterialTheme.colorScheme.onSurface
            }
        )
    }
}

@Composable
private fun InfoTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Text(value, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun RollingReturnsCard(fullHistory: List<NavPoint>) {
    var selectedWindow by remember { mutableStateOf(RollingWindow.ONE_YEAR) }
    var scrubbed by remember { mutableStateOf<RollingReturnPoint?>(null) }

    val summary = remember(fullHistory, selectedWindow) {
        FinanceMath.calculateRollingReturns(fullHistory, selectedWindow)
            ?.let { FinanceMath.normalizeRollingReturnSummary(it) }
    }

    CleanCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Rolling Returns", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (selectedWindow.annualized) "Annualized CAGR" else "Absolute Return",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                RollingWindow.entries.forEach { w ->
                    val active = w == selectedWindow
                    Surface(
                        onClick = {
                            selectedWindow = w
                            scrubbed = null
                        },
                        shape = RoundedCornerShape(7.dp),
                        color = if (active) MaterialTheme.colorScheme.surface else androidx.compose.ui.graphics.Color.Transparent,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(modifier = Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                            Text(
                                w.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (summary == null) {
                Text(
                    "Not enough historical NAV data for ${selectedWindow.label} rolling returns. Sync funds.db.tar.gz from GitHub Releases for complete history.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                scrubbed?.let { pt ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${pt.startDate} → ${pt.endDate}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(
                                FinanceMath.formatPercent(pt.returnPercent),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (pt.returnPercent >= 0) gainColor() else lossColor()
                            )
                        }
                    }
                }

                RollingReturnsChart(summary = summary, onScrub = { scrubbed = it })

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile("Average", summary.average, Modifier.weight(1f))
                    MetricTile("Median", summary.median, Modifier.weight(1f))
                    InfoTile("Non-negative", String.format("%.1f%%", summary.nonNegativePercent), Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile("Best (${summary.maxPoint.endDate})", summary.max, Modifier.weight(1f))
                    MetricTile("Worst (${summary.minPoint.endDate})", summary.min, Modifier.weight(1f))
                }

                Text("Return Distribution (${summary.points.size} windows)", style = MaterialTheme.typography.labelLarge)
                ReturnDistributionBars(buckets = summary.buckets)
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text(
                value,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun UlcerScoreRows(ulcerScoreResult: FreefincalUlcerScoreResult?) {
    if (ulcerScoreResult != null) {
        Row(Modifier.fillMaxWidth()) {
            Text("90d Ulcer Score", Modifier.weight(1.4f), style = MaterialTheme.typography.bodySmall)
            Text(
                formatUlcerScoreWithPeriods(ulcerScoreResult),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = if (ulcerScoreResult.ulcerScorePct >= 60.0) gainColor() else MaterialTheme.colorScheme.onSurface
            )
            Text(
                String.format("%.2f vs %.2f", ulcerScoreResult.fundAvgUlcer90d, ulcerScoreResult.benchAvgUlcer90d),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            ULCER_SCORE_PERIODS_LEGEND,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        Row(Modifier.fillMaxWidth()) {
            Text("90d Ulcer Score", Modifier.weight(1.4f), style = MaterialTheme.typography.bodySmall)
            Text(
                formatUlcerScoreWithPeriods(null),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                ULCER_SCORE_UNAVAILABLE_LABEL,
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            ULCER_SCORE_UNAVAILABLE_NOTE,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FreefincalCaptureCard(
    benchmarkScheme: Scheme?,
    captureRange: TimeRange,
    onSelectRange: (TimeRange) -> Unit,
    consistencyWindow: RollingWindow,
    onSelectConsistencyWindow: (RollingWindow) -> Unit,
    captureResult: FreefincalCaptureResult?,
    ulcerScoreResult: FreefincalUlcerScoreResult?,
    consistencyResult: FreefincalConsistencyResult?,
    onPickBenchmark: () -> Unit
) {
    val captureMeta = captureResult?.let { captureMetaOf(it) }
    val captureUi = capturePeriodUiText(captureMeta)
    val captureHeaderDescription = captureUi.accessibilityText

    CleanCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = (if (captureHeaderDescription != null) {
                    Modifier.clearAndSetSemantics { contentDescription = captureHeaderDescription }
                } else {
                    Modifier
                }).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Capture & Consistency", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TagBadge(
                        text = "freefincal",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    captureUi.badge?.let { TagBadge(it) }
                }
            }

            OutlinedButton(
                onClick = onPickBenchmark,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "Benchmark: ${benchmarkScheme?.let { "${it.schemeName} (#${it.schemeCode})" } ?: "Select benchmark"}",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                listOf(TimeRange.ONE_YEAR, TimeRange.THREE_YEARS, TimeRange.FIVE_YEARS, TimeRange.TEN_YEARS, TimeRange.MAX).forEach { r ->
                    val active = r == captureRange
                    Surface(
                        onClick = { onSelectRange(r) },
                        shape = RoundedCornerShape(7.dp),
                        color = if (active) MaterialTheme.colorScheme.surface else androidx.compose.ui.graphics.Color.Transparent,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(modifier = Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                            Text(
                                r.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            if (captureResult == null) {
                Text(
                    "Not enough overlapping monthly NAV data for the ${captureRange.label} period with this benchmark (the full selected period must be covered), or there are fewer than 3 common months. Try MAX or another benchmark, or sync funds.db.tar.gz from GitHub Releases.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                UlcerScoreRows(ulcerScoreResult)
            } else {
                Text(
                    "${captureResult.startDate} → ${captureResult.endDate} · ${captureResult.totalMonths} mo (${captureResult.upMonths} up / ${captureResult.downMonths} down)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // Partial-window disclosure: skipped interior months leave fewer monthly
                // returns than the requested window covers (MAX reports only the gap).
                PeriodCaption(captureUi.caption)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val ucr = captureResult.upsideCaptureRatioPct
                    val dcr = captureResult.downsideCaptureRatioPct
                    val cr = captureResult.captureRatio
                    val dcrNonPositive = dcr != null && dcr <= 0.0
                    CaptureKpiTile(
                        label = "Upside Cap",
                        value = ucr?.let { String.format("%.1f%%", it) } ?: "—",
                        hint = "≥100% good",
                        valueColor = when {
                            ucr == null -> MaterialTheme.colorScheme.onSurfaceVariant
                            ucr >= 100.0 -> gainColor()
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.weight(1f)
                    )
                    CaptureKpiTile(
                        label = "Downside Cap",
                        value = dcr?.let { String.format("%.1f%%", it) } ?: "—",
                        hint = "<100% good",
                        valueColor = when {
                            dcr == null -> MaterialTheme.colorScheme.onSurfaceVariant
                            dcr < 100.0 -> gainColor()
                            else -> lossColor()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    CaptureKpiTile(
                        label = "Capture Ratio",
                        value = when {
                            dcrNonPositive -> "N/M"
                            cr != null -> String.format("%.2f", cr)
                            else -> "—"
                        },
                        hint = if (dcrNonPositive) "DCR ≤ 0" else "UCR / DCR",
                        valueColor = when {
                            dcrNonPositive || cr == null -> MaterialTheme.colorScheme.onSurfaceVariant
                            cr >= 1.0 -> gainColor()
                            else -> lossColor()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                // Fund vs Benchmark CAGR & Ulcer Index breakdown
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth()) {
                            Text("Metric", Modifier.weight(1.4f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Fund", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Text("Benchmark", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        Row(Modifier.fillMaxWidth()) {
                            Text("Upside CAGR", Modifier.weight(1.4f), style = MaterialTheme.typography.bodySmall)
                            Text(captureResult.fundUpsideCagrPct?.let { FinanceMath.formatPercent(it) } ?: "—", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            Text(captureResult.benchUpsideCagrPct?.let { FinanceMath.formatPercent(it) } ?: "—", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        }
                        Row(Modifier.fillMaxWidth()) {
                            Text("Downside CAGR", Modifier.weight(1.4f), style = MaterialTheme.typography.bodySmall)
                            Text(captureResult.fundDownsideCagrPct?.let { FinanceMath.formatPercent(it) } ?: "—", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            Text(captureResult.benchDownsideCagrPct?.let { FinanceMath.formatPercent(it) } ?: "—", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        }
                        Row(Modifier.fillMaxWidth()) {
                            Text("Ulcer Index", Modifier.weight(1.4f), style = MaterialTheme.typography.bodySmall)
                            Text(captureResult.fundUlcerIndex?.let { String.format("%.2f", it) } ?: "—", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            Text(captureResult.benchUlcerIndex?.let { String.format("%.2f", it) } ?: "—", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        }
                        UlcerScoreRows(ulcerScoreResult)
                    }
                }
            }

            HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Rolling Consistency", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(RollingWindow.ONE_YEAR, RollingWindow.THREE_YEARS, RollingWindow.FIVE_YEARS).forEach { w ->
                        FilterChip(
                            selected = w == consistencyWindow,
                            onClick = { onSelectConsistencyWindow(w) },
                            label = { Text(w.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }

            if (consistencyResult == null) {
                Text(
                    "Need more overlapping history for ${consistencyWindow.label} rolling consistency.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InfoTile(
                        "Return Outperf",
                        String.format("%.1f%%", consistencyResult.returnOutperformanceConsistencyPct),
                        Modifier.weight(1f)
                    )
                    InfoTile(
                        "Upside Perf",
                        consistencyResult.upsidePerformanceConsistencyPct?.let { String.format("%.1f%%", it) } ?: "—",
                        Modifier.weight(1f)
                    )
                    InfoTile(
                        "Downside Prot",
                        consistencyResult.downsideProtectionConsistencyPct?.let { String.format("%.1f%%", it) } ?: "—",
                        Modifier.weight(1f)
                    )
                }
                Text(
                    "${consistencyResult.totalWindows} rolling ${consistencyWindow.label} windows (${consistencyResult.upsideWindows} up / ${consistencyResult.downsideWindows} down).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                "Uses exact freefincal monthly CAGR methodology: consecutive aligned months; Upside/Downside CAGR = (∏(1+r))^(12/N) − 1 across benchmark up (r≥0) and down (r<0) months; UCR = Fund/Bench × 100; DCR = Fund/Bench × 100; Capture Ratio = UCR/DCR (N/M when DCR ≤ 0). Index-fund NAVs proxy for TRI (AMFI data only). Rolling Consistency compares rolling windows on exact common NAV dates; ties (fund ≥ benchmark) count as consistent in every metric.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CaptureKpiTile(
    label: String,
    value: String,
    hint: String,
    valueColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = valueColor, maxLines = 1)
        Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

// Human-readable average-year duration display (Fall/Recovery/Total underwater time),
// not return discounting: XIRR/CAGR discounting uses actual days ÷ 365 in FinanceMath.
private fun formatDuration(days: Long): String {
    return when {
        days >= 365L -> String.format("%.1f yr", days / 365.25)
        days >= 30L -> "${(days / 30.4).toInt().coerceAtLeast(1)} mo"
        else -> "${days}d"
    }
}
