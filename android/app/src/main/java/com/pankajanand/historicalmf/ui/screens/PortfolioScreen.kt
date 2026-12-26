package com.pankajanand.historicalmf.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pankajanand.historicalmf.data.MfRepository
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.HoldingSummary
import com.pankajanand.historicalmf.domain.PortfolioMath
import com.pankajanand.historicalmf.domain.PortfolioSummary
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.TxType
import com.pankajanand.historicalmf.ui.components.AllocationBreakdownCard
import com.pankajanand.historicalmf.ui.components.CleanCard
import com.pankajanand.historicalmf.ui.components.SchemePickerDialog
import com.pankajanand.historicalmf.ui.components.TagBadge
import com.pankajanand.historicalmf.ui.theme.gainBgColor
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossBgColor
import com.pankajanand.historicalmf.ui.theme.lossColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun PortfolioScreen(
    repository: MfRepository,
    preselectedSchemeCode: Int? = null,
    onConsumePreselection: () -> Unit = {},
    onOpenScheme: (Int) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dataVersion by repository.dataVersion.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var summary by remember { mutableStateOf(PortfolioSummary()) }
    var transactions by remember { mutableStateOf<List<PortfolioTransaction>>(emptyList()) }
    var showAddDialog by remember { mutableStateOf(false) }
    var preselectedScheme by remember { mutableStateOf<Scheme?>(null) }

    LaunchedEffect(dataVersion) {
        summary = repository.computePortfolioSummary()
        transactions = repository.getAllTransactions()
    }

    LaunchedEffect(preselectedSchemeCode) {
        if (preselectedSchemeCode != null) {
            preselectedScheme = repository.getSchemeByCode(preselectedSchemeCode)
            showAddDialog = true
            onConsumePreselection()
        }
    }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    scope.launch {
                        preselectedScheme = repository.getSchemeByCode(118955)
                        showAddDialog = true
                    }
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add transaction")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(padding)
        ) {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Portfolio", style = MaterialTheme.typography.headlineMedium)
                        if (transactions.isNotEmpty()) {
                            IconButton(onClick = {
                                val csv = repository.exportTransactionsCsv(transactions)
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/csv"
                                    putExtra(Intent.EXTRA_SUBJECT, "MF Portfolio Transactions")
                                    putExtra(Intent.EXTRA_TEXT, csv)
                                }
                                context.startActivity(Intent.createChooser(intent, "Export Portfolio CSV"))
                            }) {
                                Icon(Icons.Default.Share, contentDescription = "Export CSV")
                            }
                        }
                    }
                    TabRow(
                        selectedTabIndex = selectedTab,
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        Tab(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            text = { Text("Holdings (${summary.holdings.size})") }
                        )
                        Tab(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            text = { Text("Transactions (${transactions.size})") }
                        )
                    }
                    HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
                }
            }

            if (selectedTab == 0) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item { PortfolioHeroCard(summary) }

                    if (summary.holdings.isEmpty()) {
                        item {
                            CleanCard {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text("No holdings yet", style = MaterialTheme.typography.titleMedium)
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        "Tap + to record your first BUY transaction. NAV is auto-filled from your local SQLite database.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(14.dp))
                                    Button(
                                        onClick = { showAddDialog = true },
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text("Add Transaction")
                                    }
                                }
                            }
                        }
                    } else {
                        item {
                            CleanCard {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Category Allocation", style = MaterialTheme.typography.titleMedium)
                                    Spacer(Modifier.height(10.dp))
                                    AllocationBreakdownCard(slices = summary.categoryAllocation)
                                }
                            }
                        }
                        if (summary.amcAllocation.size > 1) {
                            item {
                                CleanCard {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("AMC Allocation", style = MaterialTheme.typography.titleMedium)
                                        Spacer(Modifier.height(10.dp))
                                        AllocationBreakdownCard(slices = summary.amcAllocation)
                                    }
                                }
                            }
                        }
                        items(summary.holdings, key = { it.schemeCode }) { holding ->
                            HoldingCard(
                                holding = holding,
                                onClick = { onOpenScheme(holding.schemeCode) }
                            )
                        }
                    }
                }
            } else {
                if (transactions.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "No transactions recorded yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(transactions, key = { it.id }) { tx ->
                            TransactionCard(
                                tx = tx,
                                onDelete = {
                                    scope.launch {
                                        val invalidated = repository.deleteTransaction(tx.id)
                                        onShowMessage(deleteTransactionMessage(invalidated.size))
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddTransactionDialog(
            repository = repository,
            initialScheme = preselectedScheme,
            onDismiss = { showAddDialog = false },
            onSave = { tx ->
                val error = repository.tryAddTransaction(tx)
                if (error == null) {
                    showAddDialog = false
                    onShowMessage("${tx.txType.label} transaction saved")
                }
                error
            }
        )
    }
}

@Composable
private fun PortfolioHeroCard(summary: PortfolioSummary) {
    val pnlPos = summary.unrealizedPnl >= 0
    // Redeemed or break-even portfolios still have a story to tell; only a truly empty
    // portfolio falls back to the minimal layout.
    val hasActivity = hasPortfolioActivity(summary)
    CleanCard {
        Column(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
            Text(
                "CURRENT PORTFOLIO VALUE",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Text(
                FinanceMath.formatInr(summary.currentValue, decimals = 2),
                style = MaterialTheme.typography.headlineLarge
            )
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HeroStat(
                    "Holdings Cost",
                    FinanceMath.formatInr(summary.totalInvested),
                    modifier = Modifier.weight(1f)
                )
                HeroStat(
                    "Net Invested",
                    FinanceMath.formatInr(summary.netInvested),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(10.dp))
            if (hasActivity) {
                // Total return leads the hero: it covers fully redeemed portfolios too.
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val totalReturnText = portfolioTotalReturnValue(summary)
                    HeroStat(
                        PORTFOLIO_TOTAL_RETURN_LABEL,
                        totalReturnText ?: "—",
                        valueColor = if (totalReturnText != null) {
                            if (portfolioTotalReturnAmount(summary) >= 0) gainColor() else lossColor()
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.weight(1f),
                        caption = portfolioTotalReturnCaption(summary)
                    )
                    HeroStat(
                        "XIRR",
                        summary.xirrPercent?.let { FinanceMath.formatPercent(it) } ?: "—",
                        valueColor = if (summary.xirrPercent != null) {
                            if (summary.xirrPercent!! >= 0) gainColor() else lossColor()
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HeroStat(
                        "Total P&L",
                        "${if (summary.totalPnl >= 0) "+" else ""}${FinanceMath.formatInr(summary.totalPnl)}",
                        valueColor = if (summary.totalPnl >= 0) gainColor() else lossColor(),
                        modifier = Modifier.weight(1f)
                    )
                    HeroStat(
                        "Unrealized P&L",
                        "${if (pnlPos) "+" else ""}${FinanceMath.formatInr(summary.unrealizedPnl)} (${FinanceMath.formatPercent(summary.unrealizedPnlPercent)})",
                        valueColor = if (pnlPos) gainColor() else lossColor(),
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HeroStat(
                        "1D Change",
                        "${if (summary.dayChangeValue >= 0) "+" else ""}${FinanceMath.formatInr(summary.dayChangeValue, 2)}",
                        valueColor = if (summary.dayChangeValue >= 0) gainColor() else lossColor(),
                        modifier = Modifier.weight(1f)
                    )
                    if (summary.realizedPnl != 0.0) {
                        HeroStat(
                            "Realized",
                            FinanceMath.formatInr(summary.realizedPnl),
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        // Keep the two-column alignment when Realized is hidden.
                        Spacer(Modifier.weight(1f))
                    }
                }
            } else {
                // Empty portfolio keeps the previous minimal layout.
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HeroStat(
                        "Total P&L",
                        "${if (summary.totalPnl >= 0) "+" else ""}${FinanceMath.formatInr(summary.totalPnl)}",
                        valueColor = if (summary.totalPnl >= 0) gainColor() else lossColor(),
                        modifier = Modifier.weight(1f)
                    )
                    HeroStat(
                        "Unrealized P&L",
                        "${if (pnlPos) "+" else ""}${FinanceMath.formatInr(summary.unrealizedPnl)} (${FinanceMath.formatPercent(summary.unrealizedPnlPercent)})",
                        valueColor = if (pnlPos) gainColor() else lossColor(),
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HeroStat(
                        "XIRR",
                        summary.xirrPercent?.let { FinanceMath.formatPercent(it) } ?: "—",
                        valueColor = if (summary.xirrPercent != null) {
                            if (summary.xirrPercent!! >= 0) gainColor() else lossColor()
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.weight(1f)
                    )
                    HeroStat(
                        "1D Change",
                        "${if (summary.dayChangeValue >= 0) "+" else ""}${FinanceMath.formatInr(summary.dayChangeValue, 2)}",
                        valueColor = if (summary.dayChangeValue >= 0) gainColor() else lossColor(),
                        modifier = Modifier.weight(1f)
                    )
                    if (summary.realizedPnl != 0.0) {
                        HeroStat(
                            "Realized",
                            FinanceMath.formatInr(summary.realizedPnl),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            if (summary.dividendIncome > 0.0 || summary.bonusUnits > 0.0) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (summary.dividendIncome > 0.0) {
                        HeroStat(
                            "Dividend Income",
                            FinanceMath.formatInr(summary.dividendIncome),
                            valueColor = gainColor(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (summary.bonusUnits > 0.0) {
                        HeroStat(
                            "Bonus Units",
                            String.format("%.3f", summary.bonusUnits),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            portfolioBasisNote(summary)?.let { note ->
                Spacer(Modifier.height(2.dp))
                Text(
                    note,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (hasActivity) {
                Spacer(Modifier.height(2.dp))
                Text(
                    PORTFOLIO_TOTAL_RETURN_FOOTNOTE,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun HeroStat(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier,
    caption: String? = null
) {
    Column(modifier = modifier.semantics(mergeDescendants = true) {}) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            value,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (!caption.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                caption,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HoldingCard(holding: HoldingSummary, onClick: () -> Unit) {
    val pnlPos = holding.unrealizedPnl >= 0
    CleanCard(onClick = onClick) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(holding.schemeName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${String.format("%.3f", holding.unitsHeld)} units · Avg ${FinanceMath.formatNav(holding.avgBuyNav)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    holdingBasisLabel(holding)?.let { label ->
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (holding.dividendIncome > 0.0 || holding.bonusUnits > 0.0) {
                        val extras = buildList {
                            if (holding.dividendIncome > 0.0) {
                                add("Div ${FinanceMath.formatInr(holding.dividendIncome)}")
                            }
                            if (holding.bonusUnits > 0.0) {
                                add("Bonus ${String.format("%.3f", holding.bonusUnits)} units")
                            }
                        }.joinToString(" · ")
                        Text(
                            extras,
                            style = MaterialTheme.typography.labelSmall,
                            color = gainColor()
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(FinanceMath.formatInr(holding.currentValue, 2), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "${if (pnlPos) "+" else ""}${FinanceMath.formatInr(holding.unrealizedPnl)} (${FinanceMath.formatPercent(holding.unrealizedPnlPercent)})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (pnlPos) gainColor() else lossColor()
                    )
                }
            }
            HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Cost ${FinanceMath.formatInr(holding.investedValue)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("NAV ${FinanceMath.formatNav(holding.latestNav)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "XIRR ${holding.xirrPercent?.let { FinanceMath.formatPercent(it) } ?: "—"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if ((holding.xirrPercent ?: 0.0) >= 0) gainColor() else lossColor()
                )
            }
        }
    }
}

@Composable
private fun TransactionCard(tx: PortfolioTransaction, onDelete: () -> Unit) {
    val (badgeBg, badgeFg) = when (tx.txType) {
        TxType.BUY, TxType.DIVIDEND -> gainBgColor() to gainColor()
        TxType.SELL -> lossBgColor() to lossColor()
        TxType.BONUS -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    }
    CleanCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TagBadge(
                        text = tx.txType.label,
                        containerColor = badgeBg,
                        contentColor = badgeFg
                    )
                    Text(tx.date.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(tx.schemeName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                when (tx.txType) {
                    TxType.DIVIDEND -> Text(
                        "${FinanceMath.formatInr(tx.amount, 2)} dividend income",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TxType.BONUS -> Text(
                        "${String.format("%.4f", tx.units)} bonus units",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TxType.BUY, TxType.SELL -> Text(
                        "${FinanceMath.formatInr(PortfolioMath.canonicalTradeAmount(tx), 2)} · ${String.format("%.4f", tx.units)} units @ ${FinanceMath.formatNav(tx.nav)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (tx.notes.isNotBlank()) {
                    Text(tx.notes, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun AddTransactionDialog(
    repository: MfRepository,
    initialScheme: Scheme?,
    onDismiss: () -> Unit,
    onSave: suspend (PortfolioTransaction) -> String?
) {
    val scope = rememberCoroutineScope()
    var selectedScheme by remember { mutableStateOf(initialScheme) }
    var txType by remember { mutableStateOf(TxType.BUY) }
    var dateText by remember { mutableStateOf(LocalDate.now().toString()) }
    var amountText by remember { mutableStateOf("10000") }
    var navText by remember { mutableStateOf(selectedScheme?.latestNav?.toString() ?: "") }
    var unitsText by remember { mutableStateOf("") }
    var notesText by remember { mutableStateOf("") }
    var showPicker by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    LaunchedEffect(selectedScheme?.schemeCode, dateText, txType) {
        if (txType != TxType.BUY && txType != TxType.SELL) return@LaunchedEffect
        val code = selectedScheme?.schemeCode ?: return@LaunchedEffect
        val parsedDate = try { LocalDate.parse(dateText.trim()) } catch (_: Exception) { null } ?: return@LaunchedEffect
        val found = repository.getNavOnOrAfterDate(code, parsedDate)
        if (found != null) {
            navText = String.format(java.util.Locale.ENGLISH, "%.4f", found.second)
            unitsTextFor(amountText, found.second)?.let { unitsText = it }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text("Add Transaction") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth().clickable(enabled = !isSaving) { showPicker = true },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            selectedScheme?.schemeName ?: "Tap to select fund",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TxType.entries.forEach { t ->
                        FilterChip(
                            selected = txType == t,
                            onClick = {
                                if (txType != t) {
                                    txType = t
                                    errorMsg = null
                                    val reset = resetTransactionFieldsForType(t)
                                    amountText = reset.amountText
                                    navText = reset.navText
                                    unitsText = reset.unitsText
                                }
                            },
                            enabled = !isSaving,
                            label = { Text(t.label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    enabled = !isSaving,
                    label = { Text("Date (YYYY-MM-DD)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                when (txType) {
                    TxType.DIVIDEND -> {
                        OutlinedTextField(
                            value = amountText,
                            onValueChange = { txt ->
                                amountText = txt.filter { it.isDigit() || it == '.' }
                            },
                            enabled = !isSaving,
                            label = { Text("Dividend amount (₹)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "Cash distribution received. Included in XIRR and dividend income.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TxType.BONUS -> {
                        OutlinedTextField(
                            value = unitsText,
                            onValueChange = { txt ->
                                unitsText = txt.filter { it.isDigit() || it == '.' }
                            },
                            enabled = !isSaving,
                            label = { Text("Bonus units") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "Bonus units allotted at zero cost: lowers average cost per unit with no cash flow.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TxType.BUY, TxType.SELL -> {
                        OutlinedTextField(
                            value = amountText,
                            onValueChange = { txt ->
                                amountText = txt.filter { it.isDigit() || it == '.' }
                                unitsTextFor(amountText, navText)?.let { unitsText = it }
                            },
                            enabled = !isSaving,
                            label = { Text("Amount (₹)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = navText,
                                onValueChange = { txt ->
                                    navText = txt.filter { it.isDigit() || it == '.' }
                                    unitsTextFor(amountText, navText)?.let { unitsText = it }
                                },
                                enabled = !isSaving,
                                label = { Text("NAV (₹)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = unitsText,
                                onValueChange = { txt ->
                                    unitsText = txt.filter { it.isDigit() || it == '.' }
                                    amountTextFor(unitsText, navText)?.let { amountText = it }
                                },
                                enabled = !isSaving,
                                label = { Text("Units") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Text(
                            "Units and NAV are authoritative; Amount is calculated as Units × NAV.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OutlinedTextField(
                    value = notesText,
                    onValueChange = { notesText = it },
                    enabled = !isSaving,
                    label = { Text("Notes (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                errorMsg?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isSaving,
                onClick = {
                    when (
                        val result = parseTransactionForm(
                            scheme = selectedScheme,
                            txType = txType,
                            dateText = dateText,
                            navText = navText,
                            amountText = amountText,
                            unitsText = unitsText,
                            notesText = notesText
                        )
                    ) {
                        is TransactionFormResult.Invalid -> errorMsg = result.message
                        is TransactionFormResult.Valid -> {
                            errorMsg = null
                            isSaving = true
                            scope.launch {
                                try {
                                    val saveError = onSave(result.transaction)
                                    if (saveError != null) {
                                        errorMsg = saveError
                                        isSaving = false
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    errorMsg = "Could not save transaction. Please try again."
                                    isSaving = false
                                }
                            }
                        }
                    }
                }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) { Text("Cancel") }
        }
    )

    if (showPicker) {
        SchemePickerDialog(
            title = "Select Mutual Fund",
            repository = repository,
            onDismiss = { showPicker = false },
            onSelect = { selectedScheme = it }
        )
    }
}
