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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pankajanand.historicalmf.data.MfRepository
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.FreefincalCaptureResult
import com.pankajanand.historicalmf.domain.FreefincalConsistencyResult
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.ReturnsSummary
import com.pankajanand.historicalmf.domain.RiskMetrics
import com.pankajanand.historicalmf.domain.RollingWindow
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.TimeRange
import com.pankajanand.historicalmf.ui.components.CleanCard
import com.pankajanand.historicalmf.ui.components.NormalizedCompareChart
import com.pankajanand.historicalmf.ui.components.RangeSelectorRow
import com.pankajanand.historicalmf.ui.components.SchemeDenseRow
import com.pankajanand.historicalmf.ui.components.SchemePickerDialog
import com.pankajanand.historicalmf.ui.components.TagBadge
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossColor
import kotlinx.coroutines.launch

private data class CompareFundAnalytics(
    val scheme: Scheme,
    val history: List<NavPoint>,
    val returns: ReturnsSummary,
    val risk: RiskMetrics
)

@Composable
fun WatchlistCompareScreen(
    repository: MfRepository,
    onOpenScheme: (Int) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val dataVersion by repository.dataVersion.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var watchlist by remember { mutableStateOf<List<Scheme>>(emptyList()) }
    var compareList by remember { mutableStateOf<List<Scheme>>(emptyList()) }
    var compareAnalytics by remember { mutableStateOf<List<CompareFundAnalytics>>(emptyList()) }
    var compareRange by remember { mutableStateOf(TimeRange.THREE_YEARS) }
    var captureRange by remember { mutableStateOf(TimeRange.MAX) }
    var showAddComparePicker by remember { mutableStateOf(false) }

    var benchmarkCode by remember { mutableStateOf(120716) }
    var benchmarkScheme by remember { mutableStateOf<Scheme?>(null) }
    var benchmarkHistory by remember { mutableStateOf<List<NavPoint>>(emptyList()) }
    var showBenchmarkPicker by remember { mutableStateOf(false) }

    LaunchedEffect(dataVersion) {
        watchlist = repository.getWatchlistSchemes()
        compareList = repository.getCompareSchemes()
        compareAnalytics = compareList.map { s ->
            val hist = repository.getNavHistory(s.schemeCode)
            CompareFundAnalytics(
                scheme = s,
                history = hist,
                returns = FinanceMath.calculateReturnsSummary(hist),
                risk = FinanceMath.calculateRiskMetrics(hist)
            )
        }
    }

    LaunchedEffect(benchmarkCode, dataVersion) {
        benchmarkScheme = repository.getSchemeByCode(benchmarkCode)
        benchmarkHistory = repository.getNavHistory(benchmarkCode)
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

                if (compareAnalytics.isEmpty()) {
                    CleanCard {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("Compare up to 4 funds", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "View Base-100 normalized growth curves, trailing returns, CAGR, volatility, and max drawdown side by side.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    CleanCard {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("Normalized Growth (Base 100)", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(10.dp))
                            val normalized = remember(compareAnalytics, compareRange) {
                                compareAnalytics.map { item ->
                                    val filtered = FinanceMath.filterByRange(item.history, compareRange)
                                    item.scheme.schemeName to FinanceMath.normalizeSeriesTo100(filtered)
                                }
                            }
                            NormalizedCompareChart(seriesList = normalized)
                            Spacer(Modifier.height(10.dp))
                            RangeSelectorRow(selected = compareRange, onSelect = { compareRange = it })
                        }
                    }

                    // Rolling Return Comparison Overlay Chart (1M..5Y)
                    var rollingCompareWindow by remember { mutableStateOf(com.pankajanand.historicalmf.domain.RollingWindow.THREE_YEARS) }
                    val rollingSeries = remember(compareAnalytics, rollingCompareWindow) {
                        compareAnalytics.mapNotNull { item ->
                            val rr = FinanceMath.calculateRollingReturns(item.history, rollingCompareWindow)
                            if (rr != null) item.scheme.schemeName to rr else null
                        }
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
                                com.pankajanand.historicalmf.domain.RollingWindow.entries.forEach { w ->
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
                            com.pankajanand.historicalmf.ui.components.MultiRollingCompareChart(seriesList = rollingSeries)
                        }
                    }

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        compareList.forEach { s ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        s.schemeName.take(20),
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1
                                    )
                                    IconButton(
                                        onClick = { scope.launch { repository.toggleCompare(s.schemeCode) } },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                        }
                    }

                    // Freefincal Upside / Downside Capture Ratio & Consistency Comparison
                    FreefincalCaptureCompareCard(
                        compareAnalytics = compareAnalytics,
                        benchmarkScheme = benchmarkScheme,
                        benchmarkHistory = benchmarkHistory,
                        captureRange = captureRange,
                        onSelectRange = { captureRange = it },
                        onPickBenchmark = { showBenchmarkPicker = true },
                        onUseFirstFund = compareAnalytics.firstOrNull()?.let { first ->
                            if (first.scheme.schemeCode != benchmarkCode) {
                                { benchmarkCode = first.scheme.schemeCode }
                            } else null
                        }
                    )

                    CleanCard {
                        Column(
                            modifier = Modifier
                                .padding(16.dp)
                                .horizontalScroll(rememberScrollState())
                        ) {
                            Text("Side-by-Side Metrics", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(10.dp))
                            val labelW = 110.dp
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
                            ComparePctRow("1M Return", compareAnalytics.map { it.returns.oneMonth }, labelW, colW)
                            ComparePctRow("3M Return", compareAnalytics.map { it.returns.threeMonths }, labelW, colW)
                            ComparePctRow("6M Return", compareAnalytics.map { it.returns.sixMonths }, labelW, colW)
                            ComparePctRow("1Y Return", compareAnalytics.map { it.returns.oneYear }, labelW, colW)
                            ComparePctRow("3Y CAGR", compareAnalytics.map { it.returns.threeYearsCagr }, labelW, colW)
                            ComparePctRow("5Y CAGR", compareAnalytics.map { it.returns.fiveYearsCagr }, labelW, colW)
                            ComparePctRow("MAX Return", compareAnalytics.map { it.returns.maxReturn }, labelW, colW)
                            ComparePctRow(
                                "1Y Roll Avg",
                                compareAnalytics.map { FinanceMath.calculateRollingReturns(it.history, RollingWindow.ONE_YEAR)?.average },
                                labelW,
                                colW
                            )
                            ComparePctRow(
                                "3Y Roll Avg",
                                compareAnalytics.map { FinanceMath.calculateRollingReturns(it.history, RollingWindow.THREE_YEARS)?.average },
                                labelW,
                                colW
                            )
                            ComparePctRow(
                                "5Y Roll Avg",
                                compareAnalytics.map { FinanceMath.calculateRollingReturns(it.history, RollingWindow.FIVE_YEARS)?.average },
                                labelW,
                                colW
                            )
                            CompareRow("Volatility", compareAnalytics.map { it.risk.annualizedVolatility?.let { v -> String.format("%.2f%%", v) } ?: "—" }, labelW, colW)
                            CompareRow("Max Drawdown", compareAnalytics.map { it.risk.maxDrawdown?.let { v -> String.format("%.2f%%", v) } ?: "—" }, labelW, colW)
                            CompareRow("Ulcer Index", compareAnalytics.map { it.risk.ulcerIndex?.let { v -> String.format("%.2f", v) } ?: "—" }, labelW, colW)
                            CompareRow("Plan", compareAnalytics.map { it.scheme.plan }, labelW, colW)
                            CompareRow("Option", compareAnalytics.map { it.scheme.optionType }, labelW, colW)
                            CompareRow("AMC", compareAnalytics.map { it.scheme.shortAmc }, labelW, colW)
                            CompareRow("Category", compareAnalytics.map { it.scheme.shortCategory }, labelW, colW)
                            CompareRow("Code", compareAnalytics.map { "#${it.scheme.schemeCode}" }, labelW, colW)
                        }
                    }
                }
            }
        }
    }

    if (showAddComparePicker) {
        SchemePickerDialog(
            title = "Add Fund to Compare",
            repository = repository,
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
            onDismiss = { showBenchmarkPicker = false },
            onSelect = { chosen ->
                benchmarkCode = chosen.schemeCode
                showBenchmarkPicker = false
            }
        )
    }
}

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
        val b = benchmarkScheme ?: return@remember emptyList<Triple<CompareFundAnalytics, FreefincalCaptureResult?, Pair<FreefincalConsistencyResult?, FreefincalConsistencyResult?>>>()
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
            val cons3 = if (item.history.size >= 3 && benchmarkHistory.size >= 3) {
                FinanceMath.calculateFreefincalRollingConsistency(item.history, benchmarkHistory, RollingWindow.THREE_YEARS)
            } else null
            val cons5 = if (item.history.size >= 3 && benchmarkHistory.size >= 3) {
                FinanceMath.calculateFreefincalRollingConsistency(item.history, benchmarkHistory, RollingWindow.FIVE_YEARS)
            } else null
            Triple(item, cap, cons3 to cons5)
        }
    }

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

            if (results.isEmpty() || results.all { it.second == null }) {
                Text(
                    "Need overlapping monthly NAV history with the selected benchmark. Sync funds.db.tar.gz from GitHub Releases or pick another benchmark.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val labelW = 128.dp
                val colW = 132.dp
                Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text("Metric (${captureRange.label})", Modifier.width(labelW), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        results.forEach { (item, _, _) ->
                            Text(
                                item.scheme.schemeName,
                                Modifier.width(colW).padding(horizontal = 4.dp),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    CompareRow(
                        "Upside Cap %",
                        results.map { it.second?.upsideCaptureRatioPct?.let { v -> String.format("%.1f%%", v) } ?: "—" },
                        labelW,
                        colW
                    )
                    CompareRow(
                        "Downside Cap %",
                        results.map { it.second?.downsideCaptureRatioPct?.let { v -> String.format("%.1f%%", v) } ?: "—" },
                        labelW,
                        colW
                    )
                    CompareRow(
                        "Capture Ratio",
                        results.map { it.second?.captureRatio?.let { v -> String.format("%.2f", v) } ?: "—" },
                        labelW,
                        colW
                    )
                    CompareRow(
                        "Up / Down Mo",
                        results.map { it.second?.let { c -> "${c.upMonths} / ${c.downMonths}" } ?: "—" },
                        labelW,
                        colW
                    )
                    ComparePctRow("Fund Up CAGR", results.map { it.second?.fundUpsideCagrPct }, labelW, colW)
                    ComparePctRow("Bench Up CAGR", results.map { it.second?.benchUpsideCagrPct }, labelW, colW)
                    ComparePctRow("Fund Down CAGR", results.map { it.second?.fundDownsideCagrPct }, labelW, colW)
                    ComparePctRow("Bench Down CAGR", results.map { it.second?.benchDownsideCagrPct }, labelW, colW)
                    CompareRow(
                        "Ulcer Index",
                        results.map { it.second?.fundUlcerIndex?.let { v -> String.format("%.2f", v) } ?: "—" },
                        labelW,
                        colW
                    )
                    CompareRow(
                        "Bench Ulcer",
                        results.map { it.second?.benchUlcerIndex?.let { v -> String.format("%.2f", v) } ?: "—" },
                        labelW,
                        colW
                    )
                    CompareRow(
                        "3Y Ret Outperf",
                        results.map { it.third.first?.returnOutperformanceConsistencyPct?.let { v -> String.format("%.1f%%", v) } ?: "—" },
                        labelW,
                        colW
                    )
                    CompareRow(
                        "3Y Upside Perf",
                        results.map { it.third.first?.upsidePerformanceConsistencyPct?.let { v -> String.format("%.1f%%", v) } ?: "—" },
                        labelW,
                        colW
                    )
                    CompareRow(
                        "3Y Down Prot",
                        results.map { it.third.first?.downsideProtectionConsistencyPct?.let { v -> String.format("%.1f%%", v) } ?: "—" },
                        labelW,
                        colW
                    )
                    CompareRow(
                        "5Y Ret Outperf",
                        results.map { it.third.second?.returnOutperformanceConsistencyPct?.let { v -> String.format("%.1f%%", v) } ?: "—" },
                        labelW,
                        colW
                    )
                    CompareRow(
                        "5Y Upside Perf",
                        results.map { it.third.second?.upsidePerformanceConsistencyPct?.let { v -> String.format("%.1f%%", v) } ?: "—" },
                        labelW,
                        colW
                    )
                    CompareRow(
                        "5Y Down Prot",
                        results.map { it.third.second?.downsideProtectionConsistencyPct?.let { v -> String.format("%.1f%%", v) } ?: "—" },
                        labelW,
                        colW
                    )
                }
            }

            Text(
                "Exact freefincal monthly CAGR methodology: Upside/Downside CAGR = (∏(1+r))^(12/N) − 1 across benchmark up (r≥0) and down (r<0) months; UCR = Fund/Bench × 100 (≥100% good), DCR = Fund/Bench × 100 (<100% good), Capture Ratio = UCR/DCR. Index-fund NAVs proxy for TRI (AMFI data only).",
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
private fun ComparePctRow(label: String, values: List<Double?>, labelW: androidx.compose.ui.unit.Dp, colW: androidx.compose.ui.unit.Dp) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(labelW), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        values.forEach { v ->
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
        }
    }
    HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
}
