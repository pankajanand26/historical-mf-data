package com.pankajanand.historicalmf.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pankajanand.historicalmf.data.MfRepository
import com.pankajanand.historicalmf.domain.DbStats
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.MarketSnapshot
import com.pankajanand.historicalmf.domain.PortfolioSummary
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.ThemeMode
import com.pankajanand.historicalmf.ui.components.CleanCard
import com.pankajanand.historicalmf.ui.components.SchemeDenseRow
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossColor
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    repository: MfRepository,
    onOpenScheme: (Int) -> Unit,
    onGoExplore: () -> Unit,
    onGoWatchlist: () -> Unit,
    onGoCalculators: (Boolean) -> Unit,
    onGoPortfolio: () -> Unit,
    onGoSync: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val dataVersion by repository.dataVersion.collectAsState()
    val themeMode by repository.themeMode.collectAsState()

    var snapshot by remember { mutableStateOf(MarketSnapshot()) }
    var isSnapshotLoaded by remember { mutableStateOf(false) }
    var dbStats by remember { mutableStateOf(DbStats()) }
    var portfolio by remember { mutableStateOf(PortfolioSummary()) }
    var watchlist by remember { mutableStateOf<List<Scheme>>(emptyList()) }
    var gainers by remember { mutableStateOf<List<Scheme>>(emptyList()) }
    var losers by remember { mutableStateOf<List<Scheme>>(emptyList()) }

    LaunchedEffect(dataVersion) {
        snapshot = repository.getMarketSnapshot()
        dbStats = repository.getDbStats()
        portfolio = repository.computePortfolioSummary()
        watchlist = repository.getWatchlistSchemes().take(4)
        gainers = repository.getTopMovers(gainers = true, limit = 5)
        losers = repository.getTopMovers(gainers = false, limit = 5)
        isSnapshotLoaded = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Minimalist White Top Header
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("MF Explorer", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            if (isSnapshotLoaded) {
                                "${FinanceMath.formatInr(snapshot.totalSchemes.toDouble()).removePrefix("₹")} scheme plans · ${snapshot.totalAmcs} AMCs · ${snapshot.latestDate ?: "—"}"
                            } else {
                                "Loading catalog..."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            scope.launch {
                                val next = when (themeMode) {
                                    ThemeMode.LIGHT -> ThemeMode.DARK
                                    ThemeMode.DARK -> ThemeMode.SYSTEM
                                    ThemeMode.SYSTEM -> ThemeMode.LIGHT
                                }
                                repository.setThemeMode(next)
                                onShowMessage("Theme: ${next.label}")
                            }
                        }) {
                            Icon(
                                if (themeMode == ThemeMode.DARK) Icons.Default.LightMode else Icons.Default.DarkMode,
                                contentDescription = "Toggle theme",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = onGoSync) {
                            Icon(
                                Icons.Default.CloudSync,
                                contentDescription = "Data Sync",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Search shortcut bar
            item {
                CleanCard(onClick = onGoExplore) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (isSnapshotLoaded) {
                                "Search all ${FinanceMath.formatInr(snapshot.totalSchemes.toDouble()).removePrefix("₹")} scheme plans, codes, ISINs..."
                            } else {
                                "Search mutual funds, codes, ISINs..."
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Portfolio Summary Card
            item {
                CleanCard(onClick = onGoPortfolio) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.AccountBalanceWallet,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("My Portfolio", style = MaterialTheme.typography.titleMedium)
                            }
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        if (!hasPortfolioActivity(portfolio)) {
                            Text(
                                "No holdings added yet",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "Record BUY/SELL orders to track P&L, XIRR, and allocation.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            val pos = portfolio.unrealizedPnl >= 0
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        FinanceMath.formatInr(portfolio.currentValue, 2),
                                        style = MaterialTheme.typography.headlineLarge,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "Holdings cost ${FinanceMath.formatInr(portfolio.totalInvested)} · Net invested ${FinanceMath.formatInr(portfolio.netInvested)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.End
                                ) {
                                    Text(
                                        "${if (pos) "+" else ""}${FinanceMath.formatInr(portfolio.unrealizedPnl)} (${FinanceMath.formatPercent(portfolio.unrealizedPnlPercent)})",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (pos) gainColor() else lossColor(),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    portfolio.xirrPercent?.let {
                                        Text(
                                            "XIRR ${FinanceMath.formatPercent(it)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (portfolio.holdings.any { it.isKnownNonGrowth }) {
                                        Text(
                                            "excl. unrecorded IDCW payouts/bonus units",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            // Total return block: visible even for fully redeemed
                            // portfolios (the summary row above already shows ₹0.00).
                            Spacer(Modifier.height(8.dp))
                            val totalReturnText = portfolioTotalReturnValue(portfolio)
                            Text(
                                PORTFOLIO_TOTAL_RETURN_LABEL,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                totalReturnText ?: "—",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (totalReturnText != null) {
                                    if (portfolioTotalReturnAmount(portfolio) >= 0) gainColor() else lossColor()
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            portfolioTotalReturnCaption(portfolio)?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Market Breadth KPI Row
            item {
                CleanCard {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("Market Snapshot", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            KpiCell(
                                "Scheme Plans",
                                if (isSnapshotLoaded) FinanceMath.formatInr(snapshot.totalSchemes.toDouble()).removePrefix("₹") else "—",
                                modifier = Modifier.weight(1f)
                            )
                            KpiCell(
                                "AMCs",
                                if (isSnapshotLoaded) "${snapshot.totalAmcs}" else "—",
                                modifier = Modifier.weight(1f)
                            )
                            KpiCell(
                                "Advancing",
                                if (isSnapshotLoaded) "${snapshot.gainersCount}" else "—",
                                valueColor = gainColor(),
                                modifier = Modifier.weight(1f)
                            )
                            KpiCell(
                                "Declining",
                                if (isSnapshotLoaded) "${snapshot.losersCount}" else "—",
                                valueColor = lossColor(),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (snapshot.gainersCount + snapshot.losersCount > 0) {
                            Spacer(Modifier.height(10.dp))
                            val total = (snapshot.gainersCount + snapshot.losersCount).toFloat()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight((snapshot.gainersCount / total).coerceAtLeast(0.01f))
                                        .height(6.dp)
                                        .background(gainColor())
                                )
                                Box(
                                    modifier = Modifier
                                        .weight((snapshot.losersCount / total).coerceAtLeast(0.01f))
                                        .height(6.dp)
                                        .background(lossColor())
                                )
                            }
                        }
                        if (isSnapshotLoaded) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Advancing/declining counts Growth plans only.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Quick Actions strip
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    QuickActionPill("SIP Calc", Icons.Default.Calculate) { onGoCalculators(true) }
                    QuickActionPill("Lumpsum", Icons.Default.TrendingUp) { onGoCalculators(false) }
                    QuickActionPill("Compare", Icons.Default.CompareArrows, onGoWatchlist)
                    QuickActionPill("GitHub Release", Icons.Default.CloudSync, onGoSync)
                }
            }

            // GitHub Release history notice banner if only light history is loaded
            if (isSnapshotLoaded && dbStats.navRowCount < 50_000) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onGoSync,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.CloudSync,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Full History Available on GitHub Releases",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    "All ${FinanceMath.formatInr(snapshot.totalSchemes.toDouble()).removePrefix("₹")} scheme plans are listed (40 popular funds include 2006–2026 seed NAVs). Download funds.db.tar.gz for complete history across every fund.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                )
                            }
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            // Watchlist preview
            if (watchlist.isNotEmpty()) {
                item {
                    SectionCard(
                        title = "Watchlist",
                        actionLabel = "View all",
                        onAction = onGoWatchlist
                    ) {
                        watchlist.forEach { scheme ->
                            SchemeDenseRow(
                                scheme = scheme,
                                onClick = { onOpenScheme(scheme.schemeCode) }
                            )
                        }
                    }
                }
            }

            // Top Gainers (1D)
            if (gainers.isNotEmpty()) {
                item {
                    SectionCard(
                        title = "Top Gainers (1D · Growth)",
                        leadingIcon = Icons.Default.TrendingUp,
                        leadingTint = gainColor(),
                        actionLabel = "Explore",
                        onAction = onGoExplore
                    ) {
                        gainers.forEach { scheme ->
                            SchemeDenseRow(
                                scheme = scheme,
                                onClick = { onOpenScheme(scheme.schemeCode) }
                            )
                        }
                    }
                }
            }

            // Top Losers (1D)
            if (losers.isNotEmpty()) {
                item {
                    SectionCard(
                        title = "Top Losers (1D · Growth)",
                        leadingIcon = Icons.Default.TrendingDown,
                        leadingTint = lossColor(),
                        actionLabel = "Explore",
                        onAction = onGoExplore
                    ) {
                        losers.forEach { scheme ->
                            SchemeDenseRow(
                                scheme = scheme,
                                onClick = { onOpenScheme(scheme.schemeCode) }
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun KpiCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface
) {
    Column(modifier = modifier) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = valueColor
        )
    }
}

@Composable
private fun QuickActionPill(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(13.dp)
                )
            }
            Spacer(Modifier.width(7.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    leadingIcon: ImageVector? = null,
    leadingTint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    CleanCard {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (leadingIcon != null) {
                        Icon(
                            leadingIcon,
                            contentDescription = null,
                            tint = leadingTint,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(title, style = MaterialTheme.typography.titleMedium)
                }
                if (actionLabel != null && onAction != null) {
                    TextButton(onClick = onAction) {
                        Text(actionLabel, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
            content()
        }
    }
}
