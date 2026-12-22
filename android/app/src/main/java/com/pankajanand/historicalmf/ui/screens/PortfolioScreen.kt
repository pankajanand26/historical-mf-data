package com.pankajanand.historicalmf.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pankajanand.historicalmf.data.MfRepository
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.HoldingSummary
import com.pankajanand.historicalmf.domain.PortfolioSummary
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SchemeFilter
import com.pankajanand.historicalmf.domain.TxType
import com.pankajanand.historicalmf.ui.components.AllocationBreakdownCard
import com.pankajanand.historicalmf.ui.components.SchemePickerDialog
import com.pankajanand.historicalmf.ui.components.TagBadge
import com.pankajanand.historicalmf.ui.theme.gainBgColor
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossBgColor
import com.pankajanand.historicalmf.ui.theme.lossColor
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
    var allSchemes by remember { mutableStateOf<List<Scheme>>(emptyList()) }
    var showAddDialog by remember { mutableStateOf(false) }
    var preselectedScheme by remember { mutableStateOf<Scheme?>(null) }

    LaunchedEffect(dataVersion) {
        summary = repository.computePortfolioSummary()
        transactions = repository.getAllTransactions()
        allSchemes = repository.searchSchemes(SchemeFilter(), limit = 500)
    }

    LaunchedEffect(preselectedSchemeCode, allSchemes) {
        if (preselectedSchemeCode != null) {
            preselectedScheme = allSchemes.firstOrNull { it.schemeCode == preselectedSchemeCode }
                ?: repository.getSchemeByCode(preselectedSchemeCode)
            showAddDialog = true
            onConsumePreselection()
        }
    }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    preselectedScheme = allSchemes.firstOrNull()
                    showAddDialog = true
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
            Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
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
                    TabRow(selectedTabIndex = selectedTab) {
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
                }
            }

            if (selectedTab == 0) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        PortfolioHeroCard(summary)
                    }

                    if (summary.holdings.isEmpty()) {
                        item {
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text("No holdings yet", style = MaterialTheme.typography.titleMedium)
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        "Tap + to record your first BUY transaction. NAV is auto-filled from your offline AMFI database.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(14.dp))
                                    Button(onClick = {
                                        preselectedScheme = allSchemes.firstOrNull()
                                        showAddDialog = true
                                    }) {
                                        Text("Add Transaction")
                                    }
                                }
                            }
                        }
                    } else {
                        item {
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Category Allocation", style = MaterialTheme.typography.titleMedium)
                                    Spacer(Modifier.height(10.dp))
                                    AllocationBreakdownCard(slices = summary.categoryAllocation)
                                }
                            }
                        }
                        if (summary.amcAllocation.size > 1) {
                            item {
                                Card(
                                    shape = RoundedCornerShape(16.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                ) {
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
                                        repository.deleteTransaction(tx.id)
                                        onShowMessage("Transaction deleted")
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
            schemes = allSchemes,
            initialScheme = preselectedScheme,
            onDismiss = { showAddDialog = false },
            onSave = { tx ->
                scope.launch {
                    repository.addTransaction(tx)
                    showAddDialog = false
                    onShowMessage("${tx.txType.label} transaction saved")
                }
            }
        )
    }
}

@Composable
private fun PortfolioHeroCard(summary: PortfolioSummary) {
    val pnlPos = summary.unrealizedPnl >= 0
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
            Text(
                "Current Value",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
            )
            Text(
                FinanceMath.formatInr(summary.currentValue, decimals = 2),
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onPrimary
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                HeroStat("Invested", FinanceMath.formatInr(summary.totalInvested))
                HeroStat(
                    "Unrealized P&L",
                    "${FinanceMath.formatInr(summary.unrealizedPnl)} (${FinanceMath.formatPercent(summary.unrealizedPnlPercent)})"
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                HeroStat(
                    "XIRR",
                    summary.xirrPercent?.let { FinanceMath.formatPercent(it) } ?: "—"
                )
                HeroStat(
                    "1D Change",
                    "${if (summary.dayChangeValue >= 0) "+" else ""}${FinanceMath.formatInr(summary.dayChangeValue, 2)} (${FinanceMath.formatPercent(summary.dayChangePercent)})"
                )
                if (summary.realizedPnl != 0.0) {
                    HeroStat("Realized", FinanceMath.formatInr(summary.realizedPnl))
                }
            }
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String) {
    Column {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f)
        )
        Text(
            value,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimary
        )
    }
}

@Composable
private fun HoldingCard(holding: HoldingSummary, onClick: () -> Unit) {
    val pnlPos = holding.unrealizedPnl >= 0
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        holding.schemeName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${String.format("%.3f", holding.unitsHeld)} units · Avg ${FinanceMath.formatNav(holding.avgBuyNav)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        FinanceMath.formatInr(holding.currentValue, 2),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "${if (pnlPos) "+" else ""}${FinanceMath.formatInr(holding.unrealizedPnl)} (${FinanceMath.formatPercent(holding.unrealizedPnlPercent)})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (pnlPos) gainColor() else lossColor()
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "Invested: ${FinanceMath.formatInr(holding.investedValue)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "NAV: ${FinanceMath.formatNav(holding.latestNav)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "XIRR: ${holding.xirrPercent?.let { FinanceMath.formatPercent(it) } ?: "—"}",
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
    val isBuy = tx.txType == TxType.BUY
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TagBadge(
                        text = tx.txType.label,
                        containerColor = if (isBuy) gainBgColor() else lossBgColor(),
                        contentColor = if (isBuy) gainColor() else lossColor()
                    )
                    Text(tx.date.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(tx.schemeName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${FinanceMath.formatInr(tx.amount, 2)} · ${String.format("%.4f", tx.units)} units @ ${FinanceMath.formatNav(tx.nav)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
    schemes: List<Scheme>,
    initialScheme: Scheme?,
    onDismiss: () -> Unit,
    onSave: (PortfolioTransaction) -> Unit
) {
    var selectedScheme by remember { mutableStateOf(initialScheme ?: schemes.firstOrNull()) }
    var txType by remember { mutableStateOf(TxType.BUY) }
    var dateText by remember { mutableStateOf(LocalDate.now().toString()) }
    var amountText by remember { mutableStateOf("10000") }
    var navText by remember { mutableStateOf(selectedScheme?.latestNav?.toString() ?: "") }
    var unitsText by remember { mutableStateOf("") }
    var notesText by remember { mutableStateOf("") }
    var showPicker by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    // Auto-lookup historical NAV when scheme or date changes
    LaunchedEffect(selectedScheme?.schemeCode, dateText) {
        val code = selectedScheme?.schemeCode ?: return@LaunchedEffect
        val parsedDate = try { LocalDate.parse(dateText.trim()) } catch (_: Exception) { null } ?: return@LaunchedEffect
        val found = repository.getNavOnOrAfterDate(code, parsedDate)
        if (found != null) {
            navText = String.format(java.util.Locale.ENGLISH, "%.4f", found.second)
            val amt = amountText.toDoubleOrNull()
            if (amt != null && found.second > 0) {
                unitsText = String.format(java.util.Locale.ENGLISH, "%.4f", amt / found.second)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Transaction") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth().clickable { showPicker = true },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            selectedScheme?.schemeName ?: "Select Mutual Fund",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TxType.entries.forEach { t ->
                        FilterChip(
                            selected = txType == t,
                            onClick = { txType = t },
                            label = { Text(t.label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text("Date (YYYY-MM-DD)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { txt ->
                        amountText = txt.filter { it.isDigit() || it == '.' }
                        val amt = amountText.toDoubleOrNull()
                        val nav = navText.toDoubleOrNull()
                        if (amt != null && nav != null && nav > 0) {
                            unitsText = String.format(java.util.Locale.ENGLISH, "%.4f", amt / nav)
                        }
                    },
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
                            val amt = amountText.toDoubleOrNull()
                            val nav = navText.toDoubleOrNull()
                            if (amt != null && nav != null && nav > 0) {
                                unitsText = String.format(java.util.Locale.ENGLISH, "%.4f", amt / nav)
                            }
                        },
                        label = { Text("NAV (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = unitsText,
                        onValueChange = { txt ->
                            unitsText = txt.filter { it.isDigit() || it == '.' }
                            val u = unitsText.toDoubleOrNull()
                            val nav = navText.toDoubleOrNull()
                            if (u != null && nav != null && nav > 0) {
                                amountText = String.format(java.util.Locale.ENGLISH, "%.2f", u * nav)
                            }
                        },
                        label = { Text("Units") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = notesText,
                    onValueChange = { notesText = it },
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
            Button(onClick = {
                val s = selectedScheme
                val date = try { LocalDate.parse(dateText.trim()) } catch (_: Exception) { null }
                val nav = navText.toDoubleOrNull()
                val amount = amountText.toDoubleOrNull()
                val units = unitsText.toDoubleOrNull() ?: if (amount != null && nav != null && nav > 0) amount / nav else null
                when {
                    s == null -> errorMsg = "Please choose a mutual fund."
                    date == null -> errorMsg = "Enter date as YYYY-MM-DD."
                    nav == null || nav <= 0 -> errorMsg = "Enter a valid NAV."
                    amount == null || amount <= 0 -> errorMsg = "Enter a valid amount."
                    units == null || units <= 0 -> errorMsg = "Enter valid units."
                    else -> onSave(
                        PortfolioTransaction(
                            schemeCode = s.schemeCode,
                            schemeName = s.schemeName,
                            txType = txType,
                            date = date,
                            amount = amount,
                            nav = nav,
                            units = units,
                            notes = notesText.trim()
                        )
                    )
                }
            }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )

    if (showPicker) {
        SchemePickerDialog(
            title = "Select Mutual Fund",
            schemes = schemes,
            onDismiss = { showPicker = false },
            onSelect = { selectedScheme = it }
        )
    }
}
