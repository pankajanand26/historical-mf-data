package com.pankajanand.historicalmf.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.FreefincalCaptureResult
import com.pankajanand.historicalmf.domain.FreefincalConsistencyResult
import com.pankajanand.historicalmf.domain.FreefincalUlcerScoreResult
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.ReturnsSummary
import com.pankajanand.historicalmf.domain.RiskMetrics
import com.pankajanand.historicalmf.domain.RollingWindow
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SebiCategories
import com.pankajanand.historicalmf.domain.TimeRange
import com.pankajanand.historicalmf.ui.components.CleanCard
import com.pankajanand.historicalmf.ui.components.MultiRollingCompareChart
import com.pankajanand.historicalmf.ui.components.NormalizedCompareChart
import com.pankajanand.historicalmf.ui.components.PeriodCaption
import com.pankajanand.historicalmf.ui.components.RangeSelectorRow
import com.pankajanand.historicalmf.ui.components.SchemeDenseRow
import com.pankajanand.historicalmf.ui.components.SchemePickerDialog
import com.pankajanand.historicalmf.ui.components.TagBadge
import com.pankajanand.historicalmf.ui.theme.chartSeriesColors
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossColor
import kotlinx.coroutines.launch

private data class CompareFundAnalytics(
    val scheme: Scheme,
    val history: List<NavPoint>,
    val returns: ReturnsSummary,
    /** One range selection per fund: the same window feeds risk metrics and charts. */
    val rangePoints: List<NavPoint>,
    val rangeRisk: RiskMetrics
)

private data class NormalizedCompareData(
    val series: List<Pair<String, List<Pair<java.time.LocalDate, Double>>>>,
    val colorIndices: List<Int>,
    val overlapDates: Pair<java.time.LocalDate, java.time.LocalDate>?,
    val excludedNotes: List<String>
)

private data class RollingCompareData(
    val series: List<Pair<String, com.pankajanand.historicalmf.domain.RollingReturnSummary>>,
    val colorIndices: List<Int>,
    val excludedNotes: List<String>
)

private fun buildCompareLabels(schemes: List<Scheme>): Map<Int, String> {
    val nameCounts = schemes.groupingBy { it.schemeName }.eachCount()
    val firstPass = schemes.map { s ->
        val base = if ((nameCounts[s.schemeName] ?: 0) > 1) {
            "${s.schemeName} (${s.plan})"
        } else {
            s.schemeName
        }
        s.schemeCode to base
    }
    val labelCounts = firstPass.groupingBy { it.second }.eachCount()
    return firstPass.associate { (code, label) ->
        code to if ((labelCounts[label] ?: 0) > 1) "$label #$code" else label
    }
}

@Composable
fun WatchlistCompareScreen(
    repository: MfRepository,
    onOpenScheme: (Int) -> Unit,
    onGoToSync: () -> Unit = {},
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val dataVersion by repository.dataVersion.collectAsState()
    val riskFreeRate by repository.riskFreeRate.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var watchlist by remember { mutableStateOf<List<Scheme>>(emptyList()) }
    var compareList by remember { mutableStateOf<List<Scheme>>(emptyList()) }
    var rawHistories by remember { mutableStateOf<Map<Int, List<NavPoint>>>(emptyMap()) }
    var compareRange by remember { mutableStateOf(TimeRange.THREE_YEARS) }
    var alignCommonPeriod by remember { mutableStateOf(true) }
    var rollingCompareWindow by remember { mutableStateOf(RollingWindow.THREE_YEARS) }
    var captureRange by remember { mutableStateOf(TimeRange.MAX) }
    var showAddComparePicker by remember { mutableStateOf(false) }

    var manualBenchmarkSelected by remember { mutableStateOf(false) }
    var benchmarkCode by remember { mutableStateOf(120716) }
    var benchmarkScheme by remember { mutableStateOf<Scheme?>(null) }
    var benchmarkHistory by remember { mutableStateOf<List<NavPoint>>(emptyList()) }
    var showBenchmarkPicker by remember { mutableStateOf(false) }

    LaunchedEffect(dataVersion) {
        watchlist = repository.getWatchlistSchemes()
        val comp = repository.getCompareSchemes().filter { it.supportsTotalReturnAnalytics }
        compareList = comp
        val map = LinkedHashMap<Int, List<NavPoint>>(comp.size)
        for (s in comp) {
            map[s.schemeCode] = repository.getNavHistory(s.schemeCode)
        }
        rawHistories = map

        if (!manualBenchmarkSelected && comp.isNotEmpty()) {
            val allMidOrSmall = comp.all { it.shortCategory == "Mid Cap Fund" || it.shortCategory == "Small Cap Fund" }
            val allRegular = comp.all { it.plan.contains("Regular", ignoreCase = true) }
            benchmarkCode = when {
                allMidOrSmall -> 147622
                allRegular -> 100822
                else -> SebiCategories.defaultBenchmarkCodeFor(comp.first().sebiInfo, comp.first().plan)
            }
        }
    }

    LaunchedEffect(benchmarkCode, dataVersion) {
        // Defence-in-depth: capture analytics require a Growth benchmark (pickers are
        // already growthOnly, but never compute capture against an IDCW/Bonus NAV).
        val loaded = repository.getSchemeByCode(benchmarkCode)?.takeIf { it.supportsTotalReturnAnalytics }
        benchmarkScheme = loaded
        benchmarkHistory = if (loaded != null) repository.getNavHistory(benchmarkCode) else emptyList()
    }

    val compareAnalytics = remember(compareList, rawHistories, compareRange, riskFreeRate) {
        compareList.map { s ->
            // rawHistories values come from repository.getNavHistory, already cleaned.
            val hist = rawHistories[s.schemeCode].orEmpty()
            // One selection per fund: the risk window and the normalized comparison chart
            // input come from the same range slice.
            val selection = FinanceMath.selectRange(hist, compareRange)
            CompareFundAnalytics(
                scheme = s,
                history = hist,
                returns = FinanceMath.calculateReturnsSummary(hist),
                rangePoints = selection.rangePoints,
                rangeRisk = FinanceMath.calculateRiskMetrics(selection.rangePoints, riskFreeRate)
            )
        }
    }

    val lowHistoryFunds = remember(compareAnalytics) {
        compareAnalytics.filter { it.history.size < 6 }
    }

    val compareLabels = remember(compareList) { buildCompareLabels(compareList) }
    val seriesColors = chartSeriesColors()

    // Common overlapping window calculation for apples-to-apples Base-100 comparison.
    // Ignore low-history (< 6 pts) funds when computing commonStart/commonEnd so a 2-pt
    // catalog-only fund cannot collapse or drop full-history funds.
    val normalizedData = remember(compareAnalytics, compareLabels, compareRange, alignCommonPeriod) {
        val ranged = mutableListOf<Triple<Int, String, List<NavPoint>>>()
        val baseExcluded = mutableListOf<String>()

        compareAnalytics.forEachIndexed { idx, item ->
            val label = compareLabels[item.scheme.schemeCode] ?: item.scheme.schemeName
            val cleaned = item.rangePoints
            if (cleaned.size >= 2) {
                ranged.add(Triple(idx, label, cleaned))
            } else {
                baseExcluded.add("${label.take(22)} (${item.history.size} pts)")
            }
        }

        if (ranged.isEmpty()) {
            NormalizedCompareData(emptyList(), emptyList(), null, baseExcluded)
        } else if (alignCommonPeriod && ranged.size >= 2) {
            val richFunds = ranged.filter { it.third.size >= 6 }
            val overlapPool = when {
                richFunds.size >= 2 -> richFunds
                richFunds.size == 1 -> richFunds
                else -> ranged
            }
            val commonStart = overlapPool.maxOf { it.third.first().date }
            val commonEnd = overlapPool.minOf { it.third.last().date }

            if (commonEnd.isAfter(commonStart)) {
                val alignedSeries = mutableListOf<Pair<String, List<Pair<java.time.LocalDate, Double>>>>()
                val alignedColors = mutableListOf<Int>()
                val excluded = baseExcluded.toMutableList()

                for ((idx, label, pts) in ranged) {
                    val sliced = pts.filter { !it.date.isBefore(commonStart) && !it.date.isAfter(commonEnd) }
                    if (sliced.size >= 2) {
                        val norm = FinanceMath.normalizeSeriesTo100(sliced)
                        if (norm.size >= 2) {
                            alignedSeries.add(label to norm)
                            alignedColors.add(idx)
                        } else {
                            excluded.add("${label.take(22)} (no valid NAVs in window)")
                        }
                    } else {
                        val reason = if (pts.size < 6) "only ${pts.size} pts" else "no overlap in range"
                        excluded.add("${label.take(22)} ($reason)")
                    }
                }

                if (alignedSeries.isNotEmpty()) {
                    val datesLabel = if (alignedSeries.size >= 2 && richFunds.size >= 2) {
                        commonStart to commonEnd
                    } else null
                    NormalizedCompareData(alignedSeries, alignedColors, datesLabel, excluded)
                } else {
                    val fallback = ranged.mapNotNull { (idx, label, pts) ->
                        val norm = FinanceMath.normalizeSeriesTo100(pts)
                        if (norm.size >= 2) Triple(idx, label, norm) else null
                    }
                    NormalizedCompareData(
                        series = fallback.map { it.second to it.third },
                        colorIndices = fallback.map { it.first },
                        overlapDates = null,
                        excludedNotes = baseExcluded
                    )
                }
            } else {
                val fallback = ranged.mapNotNull { (idx, label, pts) ->
                    val norm = FinanceMath.normalizeSeriesTo100(pts)
                    if (norm.size >= 2) Triple(idx, label, norm) else null
                }
                NormalizedCompareData(
                    series = fallback.map { it.second to it.third },
                    colorIndices = fallback.map { it.first },
                    overlapDates = null,
                    excludedNotes = baseExcluded
                )
            }
        } else {
            val all = ranged.mapNotNull { (idx, label, pts) ->
                val norm = FinanceMath.normalizeSeriesTo100(pts)
                if (norm.size >= 2) Triple(idx, label, norm) else null
            }
            NormalizedCompareData(
                series = all.map { it.second to it.third },
                colorIndices = all.map { it.first },
                overlapDates = null,
                excludedNotes = baseExcluded
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column {
                Text(
                    "Watchlist",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )
                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("Saved (${watchlist.size})") }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("Compare (${compareList.size}/4)") }
                    )
                }
                HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        if (selectedTab == 0) {
            if (watchlist.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Your watchlist is empty", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Tap the bookmark icon on any fund in Explore to track it here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Tap the ⇄ icon on up to 4 funds to compare side-by-side.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { selectedTab = 1 }) {
                                Icon(Icons.Default.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Compare (${compareList.size}/4)", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(watchlist, key = { it.schemeCode }) { scheme ->
                            SchemeDenseRow(
                                scheme = scheme,
                                onClick = { onOpenScheme(scheme.schemeCode) },
                                onToggleWatchlist = {
                                    scope.launch {
                                        repository.toggleWatchlist(scheme.schemeCode)
                                        onShowMessage("Removed from Watchlist")
                                    }
                                },
                                onToggleCompare = {
                                    scope.launch {
                                        val (added, err) = repository.toggleCompare(scheme.schemeCode)
                                        onShowMessage(err ?: if (added) "Added to Compare" else "Removed from Compare")
                                    }
                                }
                            )
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { showAddComparePicker = true },
                        enabled = compareList.size < 4,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add Fund (${compareList.size}/4)")
                    }
                    if (compareList.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    repository.clearCompareList()
                                    onShowMessage("Compare list cleared")
                                }
                            },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Clear")
                        }
                    }
                }

                Text(
                    "Compare analytics are restricted to Growth plans: IDCW/Bonus NAV changes exclude distributions and bonus units, so they are not total returns.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Quick-add chips from Watchlist (Growth funds not already in compare)
                val addableFromWatchlist = watchlist.filter { w ->
                    w.supportsTotalReturnAnalytics && compareList.none { it.schemeCode == w.schemeCode }
                }
                if (compareList.size < 4 && addableFromWatchlist.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("From Watchlist:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        addableFromWatchlist.take(6).forEach { w ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    scope.launch {
                                        val (added, err) = repository.toggleCompare(w.schemeCode)
                                        onShowMessage(err ?: if (added) "Added ${w.schemeName}" else "Removed")
                                    }
                                },
                                label = { Text("+ ${w.schemeName.take(18)}", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                            )
                        }
                    }
                }

                if (compareAnalytics.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        compareAnalytics.forEachIndexed { idx, a ->
                            val pts = a.history.size
                            val chipColor = seriesColors[idx % seriesColors.size]
                            val chipLabel = compareLabels[a.scheme.schemeCode] ?: a.scheme.schemeName
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(chipColor)
                                    )
                                    Spacer(Modifier.width(7.dp))
                                    Column {
                                        Text(
                                            chipLabel.take(20),
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1
                                        )
                                        Text(
                                            "$pts pts · ${a.scheme.shortCategory}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (pts >= 12) MaterialTheme.colorScheme.onSurfaceVariant else lossColor()
                                        )
                                    }
                                    IconButton(
                                        onClick = { scope.launch { repository.toggleCompare(a.scheme.schemeCode) } },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                if (lowHistoryFunds.isNotEmpty()) {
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
                                "${lowHistoryFunds.joinToString(", ") { it.scheme.schemeName.take(22) }} ${if (lowHistoryFunds.size == 1) "has" else "have"} fewer than 6 NAV points locally. Tap to sync funds.db.tar.gz for full comparison charts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                if (compareAnalytics.isEmpty()) {
                    CleanCard {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("Compare up to 4 funds", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "View aligned Base-100 normalized growth curves, rolling returns, freefincal Capture Ratios & Ulcer Score, risk ratios, and max drawdown side-by-side.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    // 1. Normalized Growth (Common Period aligned Base 100)
                    CleanCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Normalized Growth (Base 100)", style = MaterialTheme.typography.titleMedium)
                                FilterChip(
                                    selected = alignCommonPeriod,
                                    onClick = { alignCommonPeriod = !alignCommonPeriod },
                                    label = { Text(if (alignCommonPeriod) "Common Dates" else "Individual", style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                            normalizedData.overlapDates?.let { (start, end) ->
                                Text(
                                    "Aligned overlapping window: ${formatPeriodDate(start)} → ${formatPeriodDate(end)} (all funds start at 100)" +
                                        overlapWindowSuffix(start, end, compareRange.label, compareRange.months),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (alignCommonPeriod && normalizedData.overlapDates == null && normalizedData.series.isNotEmpty()) {
                                PeriodCaption("No common overlap — showing individual windows")
                            }
                            NormalizedCompareChart(
                                seriesList = normalizedData.series,
                                colorIndices = normalizedData.colorIndices
                            )
                            if (normalizedData.excludedNotes.isNotEmpty()) {
                                Text(
                                    "Not plotted: ${normalizedData.excludedNotes.joinToString(" · ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            RangeSelectorRow(selected = compareRange, onSelect = { compareRange = it })
                        }
                    }

                    // 2. Rolling Return Comparison Overlay Chart (1M..5Y)
                    val rollingData = remember(compareAnalytics, compareLabels, rollingCompareWindow) {
                        val series = mutableListOf<Pair<String, com.pankajanand.historicalmf.domain.RollingReturnSummary>>()
                        val colorIndices = mutableListOf<Int>()
                        val excluded = mutableListOf<String>()
                        compareAnalytics.forEachIndexed { idx, item ->
                            val label = compareLabels[item.scheme.schemeCode] ?: item.scheme.schemeName
                            val rr = FinanceMath.calculateRollingReturns(item.history, rollingCompareWindow)
                            if (rr != null && rr.points.size >= 2) {
                                series.add(label to rr)
                                colorIndices.add(idx)
                            } else {
                                excluded.add("${label.take(22)} (needs ${rollingCompareWindow.label} history)")
                            }
                        }
                        RollingCompareData(series, colorIndices, excluded)
                    }
                    CleanCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Rolling Return Comparison", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    if (rollingCompareWindow.annualized) "CAGR" else "Abs",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                RollingWindow.entries.forEach { w ->
                                    val active = w == rollingCompareWindow
                                    Surface(
                                        onClick = { rollingCompareWindow = w },
                                        shape = RoundedCornerShape(7.dp),
                                        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(modifier = Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                            Text(
                                                w.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                            MultiRollingCompareChart(
                                seriesList = rollingData.series,
                                colorIndices = rollingData.colorIndices
                            )
                            if (rollingData.excludedNotes.isNotEmpty()) {
                                Text(
                                    "Not plotted: ${rollingData.excludedNotes.joinToString(" · ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // 3. Freefincal Upside / Downside Capture Ratio & Consistency Comparison
                    FreefincalCaptureCompareCard(
                        compareAnalytics = compareAnalytics,
                        benchmarkScheme = benchmarkScheme,
                        benchmarkHistory = benchmarkHistory,
                        captureRange = captureRange,
                        onSelectRange = { captureRange = it },
                        onPickBenchmark = { showBenchmarkPicker = true },
                        onUseFirstFund = compareAnalytics.firstOrNull()?.let { first ->
                            if (first.scheme.schemeCode != benchmarkCode) {
                                {
                                    manualBenchmarkSelected = true
                                    benchmarkCode = first.scheme.schemeCode
                                }
                            } else null
                        }
                    )

                    // 4. Side-by-Side Metrics Matrix (range- & Rf-aware risk ratios!)
                    // Trailing-return rows carry per-fund window notes from each fund's own
                    // summary metadata; complete windows stay caption-free.
                    fun trailingExtras(range: TimeRange, rowLabel: String, values: List<Double?>): Pair<List<String?>, List<String?>> {
                        val metas = compareAnalytics.map { periodMetaOf(it.returns.periodReturns[range], range.label, range.months) }
                        val captions = values.mapIndexed { i, v ->
                            if (v == null) null else periodTileCaption(metas[i], range.label, range.months)
                        }
                        val descriptions = values.mapIndexed { i, v ->
                            val caption = captions[i]
                            if (caption == null || v == null) {
                                null
                            } else {
                                periodAccessibilityText(rowLabel, FinanceMath.formatPercent(v), metas[i], range.label, range.months)
                            }
                        }
                        return captions to descriptions
                    }
                    val oneMonthValues = compareAnalytics.map { it.returns.oneMonth }
                    val threeMonthValues = compareAnalytics.map { it.returns.threeMonths }
                    val sixMonthValues = compareAnalytics.map { it.returns.sixMonths }
                    val oneYearValues = compareAnalytics.map { it.returns.oneYear }
                    val threeYearValues = compareAnalytics.map { it.returns.threeYearsCagr }
                    val fiveYearValues = compareAnalytics.map { it.returns.fiveYearsCagr }
                    val (oneMonthCaps, oneMonthDescs) = trailingExtras(TimeRange.ONE_MONTH, "1M Return", oneMonthValues)
                    val (threeMonthCaps, threeMonthDescs) = trailingExtras(TimeRange.THREE_MONTHS, "3M Return", threeMonthValues)
                    val (sixMonthCaps, sixMonthDescs) = trailingExtras(TimeRange.SIX_MONTHS, "6M Return", sixMonthValues)
                    val (oneYearCaps, oneYearDescs) = trailingExtras(TimeRange.ONE_YEAR, "1Y Return", oneYearValues)
                    val (threeYearCaps, threeYearDescs) = trailingExtras(TimeRange.THREE_YEARS, "3Y CAGR", threeYearValues)
                    val (fiveYearCaps, fiveYearDescs) = trailingExtras(TimeRange.FIVE_YEARS, "5Y CAGR", fiveYearValues)
                    val anyTrailingCaption = listOf(oneMonthCaps, threeMonthCaps, sixMonthCaps, oneYearCaps, threeYearCaps, fiveYearCaps)
                        .any { caps -> caps.any { !it.isNullOrBlank() } }
                    val anyRangeClamped = compareAnalytics.any { a ->
                        overlapWindowSuffix(
                            a.rangePoints.firstOrNull()?.date,
                            a.rangePoints.lastOrNull()?.date,
                            compareRange.label,
                            compareRange.months
                        ).isNotEmpty()
                    }
                    CleanCard {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                Text("Side-by-Side Metrics (${compareRange.label} Risk · Rf ${String.format("%.1f%%", riskFreeRate)})", style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.height(10.dp))
                                val labelW = 118.dp
                                val colW = 135.dp

                                Row(Modifier.padding(vertical = 4.dp)) {
                                    Text("Metric", Modifier.width(labelW), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                    compareAnalytics.forEach { a ->
                                        TextButton(
                                            onClick = { onOpenScheme(a.scheme.schemeCode) },
                                            modifier = Modifier.width(colW),
                                            contentPadding = PaddingValues(horizontal = 4.dp)
                                        ) {
                                            Text(
                                                a.scheme.schemeName,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                                HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
                                CompareRow("Latest NAV", compareAnalytics.map { it.scheme.latestNav?.let { n -> FinanceMath.formatNav(n) } ?: "—" }, labelW, colW)
                                ComparePctRow("1D Change", compareAnalytics.map { it.scheme.dayChangePercent }, labelW, colW)
                                ComparePctRow("1M Return", oneMonthValues, labelW, colW, captions = oneMonthCaps, contentDescriptions = oneMonthDescs)
                                ComparePctRow("3M Return", threeMonthValues, labelW, colW, captions = threeMonthCaps, contentDescriptions = threeMonthDescs)
                                ComparePctRow("6M Return", sixMonthValues, labelW, colW, captions = sixMonthCaps, contentDescriptions = sixMonthDescs)
                                ComparePctRow("1Y Return", oneYearValues, labelW, colW, captions = oneYearCaps, contentDescriptions = oneYearDescs)
                                ComparePctRow("3Y CAGR", threeYearValues, labelW, colW, captions = threeYearCaps, contentDescriptions = threeYearDescs)
                                ComparePctRow("5Y CAGR", fiveYearValues, labelW, colW, captions = fiveYearCaps, contentDescriptions = fiveYearDescs)
                                ComparePctRow("MAX Return", compareAnalytics.map { it.returns.maxReturn }, labelW, colW)
                                CompareRow("Sharpe (${compareRange.label})", compareAnalytics.map { it.rangeRisk.sharpeRatio?.let { v -> String.format("%.2f", v) } ?: "—" }, labelW, colW)
                                CompareRow("Sortino (${compareRange.label})", compareAnalytics.map { it.rangeRisk.sortinoRatio?.let { v -> String.format("%.2f", v) } ?: "—" }, labelW, colW)
                                CompareRow("Calmar (${compareRange.label})", compareAnalytics.map { it.rangeRisk.calmarRatio?.let { v -> String.format("%.2f", v) } ?: "—" }, labelW, colW)
                                CompareRow("Volatility", compareAnalytics.map { it.rangeRisk.annualizedVolatility?.let { v -> String.format("%.2f%%", v) } ?: "—" }, labelW, colW)
                                CompareRow("Downside Dev", compareAnalytics.map { it.rangeRisk.downsideDeviation?.let { v -> String.format("%.2f%%", v) } ?: "—" }, labelW, colW)
                                CompareRow("Max Drawdown", compareAnalytics.map { it.rangeRisk.maxDrawdown?.let { v -> String.format("%.2f%%", v) } ?: "—" }, labelW, colW)
                                CompareRow("Ulcer Index", compareAnalytics.map { it.rangeRisk.ulcerIndex?.let { v -> String.format("%.2f", v) } ?: "—" }, labelW, colW)
                                CompareRow("SEBI Group", compareAnalytics.map { it.scheme.sebiGroup.label }, labelW, colW)
                                CompareRow("SEBI Category", compareAnalytics.map { it.scheme.shortCategory }, labelW, colW)
                                CompareRow("Plan / Option", compareAnalytics.map { "${it.scheme.plan} · ${it.scheme.optionType}" }, labelW, colW)
                                CompareRow("Data Points", compareAnalytics.map { "${it.history.size}" }, labelW, colW)
                                CompareRow(
                                    "Date Span",
                                    compareAnalytics.map {
                                        if (it.history.isNotEmpty()) "${it.history.first().date.year}–${it.history.last().date.year}" else "—"
                                    },
                                    labelW,
                                    colW
                                )
                                CompareRow("AMC", compareAnalytics.map { it.scheme.shortAmc }, labelW, colW)
                                CompareRow("Code", compareAnalytics.map { "#${it.scheme.schemeCode}" }, labelW, colW)
                            }
                            if (anyTrailingCaption) {
                                PeriodCaption("Trailing returns use each fund's latest NAV date; notes flag partial or off-target windows.")
                            }
                            if (anyRangeClamped) {
                                PeriodCaption("Risk ratios use each fund's available NAVs in ${compareRange.label}.")
                            }
                            PeriodCaption(CAGR_BASIS_NOTE)
                        }
                    }
                }
            }
        }
    }

    if (showAddComparePicker) {
        SchemePickerDialog(
            title = "Add Growth Fund to Compare",
            repository = repository,
            showHistoryFilter = true,
            growthOnly = true,
            onDismiss = { showAddComparePicker = false },
            onSelect = { scheme ->
                scope.launch {
                    val (added, err) = repository.toggleCompare(scheme.schemeCode)
                    onShowMessage(err ?: if (added) "Added ${scheme.schemeName}" else "Removed from Compare")
                }
            }
        )
    }

    if (showBenchmarkPicker) {
        SchemePickerDialog(
            title = "Select Benchmark Fund",
            repository = repository,
            showHistoryFilter = true,
            growthOnly = true,
            onDismiss = { showBenchmarkPicker = false },
            onSelect = { chosen ->
                manualBenchmarkSelected = true
                benchmarkCode = chosen.schemeCode
                showBenchmarkPicker = false
            }
        )
    }
}

private data class CompareCaptureRowData(
    val item: CompareFundAnalytics,
    val capture: FreefincalCaptureResult?,
    val ulcerScore: FreefincalUlcerScoreResult?,
    val cons3: FreefincalConsistencyResult?,
    val cons5: FreefincalConsistencyResult?
)

@Composable
private fun FreefincalCaptureCompareCard(
    compareAnalytics: List<CompareFundAnalytics>,
    benchmarkScheme: Scheme?,
    benchmarkHistory: List<NavPoint>,
    captureRange: TimeRange,
    onSelectRange: (TimeRange) -> Unit,
    onPickBenchmark: () -> Unit,
    onUseFirstFund: (() -> Unit)?
) {
    val results = remember(compareAnalytics, benchmarkScheme, benchmarkHistory, captureRange) {
        val b = benchmarkScheme?.takeIf { it.supportsTotalReturnAnalytics } ?: return@remember emptyList<CompareCaptureRowData>()
        compareAnalytics.map { item ->
            val cap = if (item.history.size >= 3 && benchmarkHistory.size >= 3) {
                FinanceMath.calculateFreefincalCapture(
                    fundCode = item.scheme.schemeCode,
                    fundName = item.scheme.schemeName,
                    fundHistory = item.history,
                    benchmarkCode = b.schemeCode,
                    benchmarkName = b.schemeName,
                    benchmarkHistory = benchmarkHistory,
                    periodLabel = captureRange.label,
                    periodMonths = captureRange.months
                )
            } else null
            val us = if (item.history.size >= 3 && benchmarkHistory.size >= 3) {
                FinanceMath.calculateFreefincalUlcerScore(item.history, benchmarkHistory, periodMonths = captureRange.months)
            } else null
            val cons3 = if (item.history.size >= 3 && benchmarkHistory.size >= 3) {
                FinanceMath.calculateFreefincalRollingConsistency(item.history, benchmarkHistory, RollingWindow.THREE_YEARS)
            } else null
            val cons5 = if (item.history.size >= 3 && benchmarkHistory.size >= 3) {
                FinanceMath.calculateFreefincalRollingConsistency(item.history, benchmarkHistory, RollingWindow.FIVE_YEARS)
            } else null
            CompareCaptureRowData(item, cap, us, cons3, cons5)
        }
    }

    // Shared capture-window disclosure across the funds that produced a capture:
    // counts vs the requested window, minority-partial and variance notes, plus the
    // common date range when every fund's window is identical.
    val captureMetas = results.map { it.capture?.let { c -> captureMetaOf(c) } }
    val mergedCaptureMeta = mergeCaptureMeta(captureMetas)
    val captureFundCount = captureMetas.count { it != null }
    val partialFundCount = captureMetas.count { it?.isCompletePeriod == false }
    val captureActualMonthsVary = captureMetas.mapNotNull { it?.actualMonths }.distinct().size > 1
    val sharedCaptureWindow = results.mapNotNull { it.capture }.map { it.startDate to it.endDate }.distinct().size == 1
    val sharedCaptureRangeText = if (sharedCaptureWindow) {
        results.firstNotNullOfOrNull { it.capture }?.let { formatCompactMonthYearRange(it.startDate, it.endDate) }
    } else {
        null
    }
    val captureWindowUi = captureSharedWindowUiText(
        mergedCaptureMeta, partialFundCount, captureFundCount, captureActualMonthsVary, sharedCaptureRangeText
    )

    CleanCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Capture Ratios & Consistency", style = MaterialTheme.typography.titleMedium)
                TagBadge(
                    text = "freefincal",
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onPickBenchmark,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        "Bench: ${benchmarkScheme?.let { "${it.schemeName} (#${it.schemeCode})" } ?: "Select"}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                if (onUseFirstFund != null) {
                    TextButton(onClick = onUseFirstFund) {
                        Text("Use #1", style = MaterialTheme.typography.labelSmall)
                    }
                }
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

            if (results.isEmpty() || results.all { it.capture == null }) {
                Text(
                    "Not enough overlapping monthly NAV data for the ${captureRange.label} period with the selected benchmark (the full selected period must be covered), or too few funds have history. Try MAX, sync funds.db.tar.gz from GitHub Releases, or pick funds marked with history.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                if (captureFundCount > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        captureWindowUi.badge?.let { TagBadge(it) }
                        PeriodCaption(captureWindowUi.caption, Modifier.weight(1f))
                    }
                }
                val labelW = 128.dp
                val colW = 132.dp
                Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text("Metric (${captureRange.label})", Modifier.width(labelW), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        results.forEach { r ->
                            Text(
                                r.item.scheme.schemeName,
                                Modifier.width(colW).padding(horizontal = 4.dp),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    // Varying capture windows get an explicit per-fund "Window" row so
                    // every other row is read against the fund's own measured window;
                    // each cell leads with that capture's actual date range.
                    if (!sharedCaptureWindow) {
                        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Window", Modifier.width(labelW), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            results.forEach { r ->
                                val capture = r.capture
                                val cell = captureWindowCellUiText(
                                    capture?.let { captureMetaOf(it) },
                                    capture?.startDate,
                                    capture?.endDate
                                )
                                val cellText = cell.caption ?: "—"
                                val cellDescription = cell.accessibilityText
                                Text(
                                    cellText,
                                    (if (cellDescription != null) {
                                        Modifier.clearAndSetSemantics { contentDescription = cellDescription }
                                    } else {
                                        Modifier
                                    }).width(colW).padding(horizontal = 4.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    CompareRow("Upside Cap %", results.map { it.capture?.upsideCaptureRatioPct?.let { v -> String.format("%.1f%%", v) } ?: "—" }, labelW, colW)
                    CompareRow("Downside Cap %", results.map { it.capture?.downsideCaptureRatioPct?.let { v -> String.format("%.1f%%", v) } ?: "—" }, labelW, colW)
                    CompareRow(
                        "Capture Ratio",
                        results.map { r ->
                            val c = r.capture
                            val dcr = c?.downsideCaptureRatioPct
                            when {
                                c == null -> "—"
                                dcr != null && dcr <= 0.0 -> "N/M"
                                c.captureRatio != null -> String.format("%.2f", c.captureRatio)
                                else -> "—"
                            }
                        },
                        labelW,
                        colW
                    )
                    CompareRow("90d Ulcer Score", results.map { formatUlcerScoreWithPeriods(it.ulcerScore) }, labelW, colW)
                    CompareRow("Up / Down Mo", results.map { it.capture?.let { c -> "${c.upMonths} / ${c.downMonths}" } ?: "—" }, labelW, colW)
                    ComparePctRow("Fund Up CAGR", results.map { it.capture?.fundUpsideCagrPct }, labelW, colW)
                    ComparePctRow("Bench Up CAGR", results.map { it.capture?.benchUpsideCagrPct }, labelW, colW)
                    ComparePctRow("Fund Down CAGR", results.map { it.capture?.fundDownsideCagrPct }, labelW, colW)
                    ComparePctRow("Bench Down CAGR", results.map { it.capture?.benchDownsideCagrPct }, labelW, colW)
                    CompareRow("Ulcer Index", results.map { it.capture?.fundUlcerIndex?.let { v -> String.format("%.2f", v) } ?: "—" }, labelW, colW)
                    CompareRow("Bench Ulcer", results.map { it.capture?.benchUlcerIndex?.let { v -> String.format("%.2f", v) } ?: "—" }, labelW, colW)
                    CompareRow("3Y Ret Outperf", results.map { it.cons3?.returnOutperformanceConsistencyPct?.let { v -> String.format("%.1f%%", v) } ?: "—" }, labelW, colW)
                    CompareRow("3Y Upside Perf", results.map { it.cons3?.upsidePerformanceConsistencyPct?.let { v -> String.format("%.1f%%", v) } ?: "—" }, labelW, colW)
                    CompareRow("3Y Down Prot", results.map { it.cons3?.downsideProtectionConsistencyPct?.let { v -> String.format("%.1f%%", v) } ?: "—" }, labelW, colW)
                    CompareRow("5Y Ret Outperf", results.map { it.cons5?.returnOutperformanceConsistencyPct?.let { v -> String.format("%.1f%%", v) } ?: "—" }, labelW, colW)
                    CompareRow("5Y Upside Perf", results.map { it.cons5?.upsidePerformanceConsistencyPct?.let { v -> String.format("%.1f%%", v) } ?: "—" }, labelW, colW)
                    CompareRow("5Y Down Prot", results.map { it.cons5?.downsideProtectionConsistencyPct?.let { v -> String.format("%.1f%%", v) } ?: "—" }, labelW, colW)
                }
            }

            Text(
                "Exact freefincal monthly CAGR methodology: consecutive aligned months; Upside/Downside CAGR = (∏(1+r))^(12/N) − 1 across benchmark up (r≥0) and down (r<0) months; UCR = Fund/Bench × 100, DCR = Fund/Bench × 100, Capture Ratio = UCR/DCR (N/M when DCR ≤ 0). Index-fund NAVs proxy for TRI (AMFI data only). 90d Ulcer Score = % of comparable stress periods (zero-drawdown ties excluded) where fund's rolling 90-day Ulcer Index < benchmark's; parentheses show comparable/aligned sampled period counts (Np/Na); — = unavailable (no comparable stress periods or <3 aligned sampled month-ends). Rolling Consistency compares rolling windows on exact common NAV dates; ties (fund ≥ benchmark) count as consistent in every metric.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CompareRow(label: String, values: List<String>, labelW: androidx.compose.ui.unit.Dp, colW: androidx.compose.ui.unit.Dp) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(labelW), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        values.forEach { v ->
            Text(v, Modifier.width(colW).padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun ComparePctRow(
    label: String,
    values: List<Double?>,
    labelW: androidx.compose.ui.unit.Dp,
    colW: androidx.compose.ui.unit.Dp,
    captions: List<String?> = emptyList(),
    contentDescriptions: List<String?> = emptyList()
) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(labelW), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        values.forEachIndexed { idx, v ->
            val caption = captions.getOrNull(idx)
            val description = contentDescriptions.getOrNull(idx)
            if (caption.isNullOrBlank()) {
                Text(
                    v?.let { FinanceMath.formatPercent(it) } ?: "—",
                    Modifier.width(colW).padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = when {
                        v == null -> MaterialTheme.colorScheme.onSurfaceVariant
                        v >= 0 -> gainColor()
                        else -> lossColor()
                    }
                )
            } else {
                Column(
                    modifier = (if (description != null) {
                        Modifier.clearAndSetSemantics { contentDescription = description }
                    } else {
                        Modifier
                    }).width(colW).padding(horizontal = 4.dp)
                ) {
                    Text(
                        v?.let { FinanceMath.formatPercent(it) } ?: "—",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = when {
                            v == null -> MaterialTheme.colorScheme.onSurfaceVariant
                            v >= 0 -> gainColor()
                            else -> lossColor()
                        }
                    )
                    PeriodCaption(caption, maxLines = 2)
                }
            }
        }
    }
    HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
}
