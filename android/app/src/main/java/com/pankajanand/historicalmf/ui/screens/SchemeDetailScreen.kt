package com.pankajanand.historicalmf.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pankajanand.historicalmf.data.MfRepository
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.TimeRange
import com.pankajanand.historicalmf.ui.components.ChangePill
import com.pankajanand.historicalmf.ui.components.NavHistoryChart
import com.pankajanand.historicalmf.ui.components.RangeSelectorRow
import com.pankajanand.historicalmf.ui.components.TagBadge
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossColor
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchemeDetailScreen(
    schemeCode: Int,
    repository: MfRepository,
    onBack: () -> Unit,
    onOpenCalculator: (Int, Boolean) -> Unit, // schemeCode, isSip
    onAddToPortfolio: (Int) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val dataVersion by repository.dataVersion.collectAsState()

    var scheme by remember { mutableStateOf<Scheme?>(null) }
    var fullHistory by remember { mutableStateOf<List<NavPoint>>(emptyList()) }
    var selectedRange by remember { mutableStateOf(TimeRange.ONE_YEAR) }
    var scrubbedPoint by remember { mutableStateOf<NavPoint?>(null) }
    var isFetchingHistory by remember { mutableStateOf(false) }

    LaunchedEffect(schemeCode, dataVersion) {
        scheme = repository.getSchemeByCode(schemeCode)
        fullHistory = repository.getNavHistory(schemeCode)
    }

    val rangePoints = remember(fullHistory, selectedRange) {
        FinanceMath.filterByRange(fullHistory, selectedRange)
    }
    val returnsSummary = remember(fullHistory) {
        FinanceMath.calculateReturnsSummary(fullHistory)
    }
    val riskMetrics = remember(rangePoints) {
        FinanceMath.calculateRiskMetrics(rangePoints)
    }

    val rangeReturn = remember(rangePoints) {
        if (rangePoints.size >= 2) {
            val first = rangePoints.first()
            val last = rangePoints.last()
            val days = ChronoUnit.DAYS.between(first.date, last.date)
            val absRet = FinanceMath.calculateAbsoluteReturn(first.nav, last.nav)
            val cagr = if (days >= 365L) FinanceMath.calculateCagr(first.nav, last.nav, days) else null
            absRet to cagr
        } else null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        scheme?.schemeName ?: "Scheme #$schemeCode",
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
                    IconButton(
                        enabled = !isFetchingHistory,
                        onClick = {
                            scope.launch {
                                isFetchingHistory = true
                                try {
                                    val count = repository.syncSchemeFullHistory(schemeCode)
                                    onShowMessage("Synced $count full historical NAV points from MFapi.in")
                                } catch (e: Exception) {
                                    onShowMessage("History sync failed: ${e.message}")
                                } finally {
                                    isFetchingHistory = false
                                }
                            }
                        }
                    ) {
                        if (isFetchingHistory) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.CloudDownload, contentDescription = "Fetch full history")
                        }
                    }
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Hero card
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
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
                        TagBadge(s.shortAmc)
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
                            ChangePill(s.dayChangePercent)
                        } else if (rangePoints.isNotEmpty()) {
                            val diff = FinanceMath.calculateAbsoluteReturn(rangePoints.first().nav, scrubbedPoint!!.nav)
                            ChangePill(diff)
                        }
                    }

                    rangeReturn?.let { (absRet, cagr) ->
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            absRet?.let {
                                Text(
                                    "${selectedRange.label}: ${FinanceMath.formatPercent(it)}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (it >= 0) gainColor() else lossColor()
                                )
                            }
                            cagr?.let {
                                Text(
                                    "CAGR: ${FinanceMath.formatPercent(it)}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (it >= 0) gainColor() else lossColor()
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    NavHistoryChart(
                        points = rangePoints,
                        onScrub = { scrubbedPoint = it }
                    )
                    Spacer(Modifier.height(12.dp))
                    RangeSelectorRow(
                        selected = selectedRange,
                        onSelect = { selectedRange = it }
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Tip: Tap or drag across the chart to inspect any historical NAV. Tap the cloud icon above to fetch daily history from MFapi.in.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Quick Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onOpenCalculator(s.schemeCode, true) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Calculate, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("SIP", maxLines = 1)
                }
                OutlinedButton(
                    onClick = { onOpenCalculator(s.schemeCode, false) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Lumpsum", maxLines = 1)
                }
                OutlinedButton(
                    onClick = { onAddToPortfolio(s.schemeCode) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Invest", maxLines = 1)
                }
            }

            // Trailing Returns
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Historical Returns", style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile("1M Abs", returnsSummary.oneMonth, Modifier.weight(1f))
                        MetricTile("3M Abs", returnsSummary.threeMonths, Modifier.weight(1f))
                        MetricTile("6M Abs", returnsSummary.sixMonths, Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile("1Y Abs", returnsSummary.oneYear, Modifier.weight(1f))
                        MetricTile("3Y CAGR", returnsSummary.threeYearsCagr, Modifier.weight(1f))
                        MetricTile("5Y CAGR", returnsSummary.fiveYearsCagr, Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile(
                            if (returnsSummary.maxIsAnnualized) "MAX CAGR" else "MAX Abs",
                            returnsSummary.maxReturn,
                            Modifier.weight(1f)
                        )
                        InfoTile(
                            "Volatility (${selectedRange.label})",
                            riskMetrics.annualizedVolatility?.let { String.format("%.2f%%", it) } ?: "—",
                            Modifier.weight(1f)
                        )
                        InfoTile(
                            "Max Drawdown",
                            riskMetrics.maxDrawdown?.let { String.format("%.2f%%", it) } ?: "—",
                            Modifier.weight(1f)
                        )
                    }
                }
            }

            // Scheme Details
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Scheme Information", style = MaterialTheme.typography.titleMedium)
                    DetailRow("Scheme Code", s.schemeCode.toString())
                    DetailRow("AMC", s.amc.ifBlank { "—" })
                    DetailRow("Category", s.shortCategory)
                    DetailRow("Plan / Option", "${s.plan} · ${s.optionType}")
                    DetailRow("ISIN (Growth / Payout)", s.isinPayout.ifBlank { "—" })
                    DetailRow("ISIN (Reinvestment)", s.isinReinvestment.ifBlank { "—" })
                    DetailRow("Recorded NAV Points", "${fullHistory.size}")
                    DetailRow(
                        "Date Coverage",
                        if (fullHistory.isNotEmpty()) "${fullHistory.first().date} → ${fullHistory.last().date}" else "—"
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricTile(label: String, value: Double?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    }
}

@Composable
private fun InfoTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Text(value, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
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
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    }
}
