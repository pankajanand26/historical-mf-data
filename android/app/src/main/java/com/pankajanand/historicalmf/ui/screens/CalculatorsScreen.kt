package com.pankajanand.historicalmf.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pankajanand.historicalmf.data.MfRepository
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SchemeFilter
import com.pankajanand.historicalmf.ui.components.InvestedVsValueChart
import com.pankajanand.historicalmf.ui.components.SchemePickerDialog
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossColor
import java.time.LocalDate
import kotlin.math.roundToInt

@Composable
fun CalculatorsScreen(
    repository: MfRepository,
    preselectedSchemeCode: Int? = null,
    preselectedIsSip: Boolean = true,
    onConsumePreselection: () -> Unit = {}
) {
    val dataVersion by repository.dataVersion.collectAsState()
    var schemes by remember { mutableStateOf<List<Scheme>>(emptyList()) }
    var selectedScheme by remember { mutableStateOf<Scheme?>(null) }
    var schemeHistory by remember { mutableStateOf<List<NavPoint>>(emptyList()) }

    var isSip by remember { mutableStateOf(preselectedIsSip) }
    var isBacktestMode by remember { mutableStateOf(true) }
    var showPicker by remember { mutableStateOf(false) }

    // Shared inputs
    var amountText by remember { mutableStateOf(if (preselectedIsSip) "10000" else "100000") }
    var backtestYears by remember { mutableIntStateOf(5) }
    var stepUpPercent by remember { mutableDoubleStateOf(0.0) }

    // Projection inputs
    var expectedRate by remember { mutableDoubleStateOf(12.0) }
    var projectionYears by remember { mutableIntStateOf(10) }

    LaunchedEffect(dataVersion) {
        schemes = repository.searchSchemes(SchemeFilter(), limit = 500)
        if (selectedScheme == null && schemes.isNotEmpty()) {
            selectedScheme = schemes.firstOrNull { it.schemeCode == preselectedSchemeCode } ?: schemes.first()
        }
    }

    LaunchedEffect(preselectedSchemeCode, preselectedIsSip, schemes) {
        if (preselectedSchemeCode != null) {
            isSip = preselectedIsSip
            amountText = if (isSip) "10000" else "100000"
            isBacktestMode = true
            schemes.firstOrNull { it.schemeCode == preselectedSchemeCode }?.let {
                selectedScheme = it
            }
            onConsumePreselection()
        }
    }

    LaunchedEffect(selectedScheme?.schemeCode, dataVersion) {
        schemeHistory = selectedScheme?.let { repository.getNavHistory(it.schemeCode) } ?: emptyList()
    }

    val amount = amountText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0

    val endDate = remember(schemeHistory) { schemeHistory.lastOrNull()?.date ?: LocalDate.now() }
    val startDate = remember(schemeHistory, backtestYears, endDate) {
        val candidate = endDate.minusYears(backtestYears.toLong())
        val first = schemeHistory.firstOrNull()?.date
        if (first != null && candidate.isBefore(first)) first else candidate
    }

    val backtestResult = remember(isBacktestMode, isSip, selectedScheme, schemeHistory, amount, startDate, endDate, stepUpPercent) {
        val s = selectedScheme ?: return@remember null
        if (!isBacktestMode || schemeHistory.size < 2 || amount <= 0.0) return@remember null
        if (isSip) {
            FinanceMath.simulateSip(s.schemeCode, s.schemeName, schemeHistory, amount, startDate, endDate, stepUpPercent)
        } else {
            FinanceMath.simulateLumpsum(s.schemeCode, s.schemeName, schemeHistory, amount, startDate, endDate)
        }
    }

    val projectionResult = remember(isBacktestMode, isSip, amount, expectedRate, projectionYears, stepUpPercent) {
        if (isBacktestMode || amount <= 0.0) return@remember null
        if (isSip) {
            FinanceMath.projectSip(amount, expectedRate, projectionYears, stepUpPercent)
        } else {
            FinanceMath.projectLumpsum(amount, expectedRate, projectionYears)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
            Column {
                Text(
                    "Calculators",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )
                TabRow(selectedTabIndex = if (isSip) 0 else 1) {
                    Tab(
                        selected = isSip,
                        onClick = {
                            isSip = true
                            if (amountText == "100000") amountText = "10000"
                        },
                        text = { Text("SIP Calculator") }
                    )
                    Tab(
                        selected = !isSip,
                        onClick = {
                            isSip = false
                            if (amountText == "10000") amountText = "100000"
                        },
                        text = { Text("Lumpsum") }
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Mode switch: Historical Backtest vs Projection
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = isBacktestMode,
                    onClick = { isBacktestMode = true },
                    label = { Text("Historical Backtest") }
                )
                FilterChip(
                    selected = !isBacktestMode,
                    onClick = { isBacktestMode = false },
                    label = { Text("Future Projection") }
                )
            }

            // Inputs Card
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (isBacktestMode) {
                        Text("Select Mutual Fund", style = MaterialTheme.typography.labelLarge)
                        OutlinedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showPicker = true },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        selectedScheme?.schemeName ?: "Tap to choose a fund",
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    selectedScheme?.let {
                                        Text(
                                            "#${it.schemeCode} · ${it.plan} · ${it.optionType}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                            }
                        }
                    }

                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { txt -> amountText = txt.filter { it.isDigit() || it == '.' } },
                        label = { Text(if (isSip) "Monthly SIP Amount (₹)" else "One-Time Amount (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val presets = if (isSip) listOf("2500", "5000", "10000", "25000") else listOf("25000", "100000", "500000")
                        presets.forEach { preset ->
                            FilterChip(
                                selected = amountText == preset,
                                onClick = { amountText = preset },
                                label = { Text(FinanceMath.formatInr(preset.toDouble())) }
                            )
                        }
                    }

                    if (isBacktestMode) {
                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Lookback Period", style = MaterialTheme.typography.labelLarge)
                                Text("$backtestYears Years", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(1, 3, 5, 7, 10).forEach { y ->
                                    FilterChip(
                                        selected = backtestYears == y,
                                        onClick = { backtestYears = y },
                                        label = { Text("${y}Y") }
                                    )
                                }
                            }
                            Text(
                                "Window: $startDate → $endDate (${schemeHistory.size} NAV points available)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Expected Annual Return", style = MaterialTheme.typography.labelLarge)
                                Text("${String.format("%.1f%%", expectedRate)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            }
                            Slider(
                                value = expectedRate.toFloat(),
                                onValueChange = { expectedRate = (it * 2).roundToInt() / 2.0 },
                                valueRange = 1f..30f
                            )
                        }
                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Time Horizon", style = MaterialTheme.typography.labelLarge)
                                Text("$projectionYears Years", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            }
                            Slider(
                                value = projectionYears.toFloat(),
                                onValueChange = { projectionYears = it.roundToInt() },
                                valueRange = 1f..30f
                            )
                        }
                    }

                    if (isSip) {
                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Annual Step-Up", style = MaterialTheme.typography.labelLarge)
                                Text("${stepUpPercent.toInt()}% / yr", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            }
                            Slider(
                                value = stepUpPercent.toFloat(),
                                onValueChange = { stepUpPercent = it.roundToInt().toDouble() },
                                valueRange = 0f..25f
                            )
                        }
                    }
                }
            }

            // Results Card
            if (isBacktestMode && backtestResult != null) {
                val res = backtestResult
                val gainPositive = res.absoluteGain >= 0
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Backtest Result", style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            SummaryStat("Total Invested", FinanceMath.formatInr(res.totalInvested))
                            SummaryStat("Current Value", FinanceMath.formatInr(res.currentValue), bold = true)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            SummaryStat(
                                "Absolute Gain",
                                "${FinanceMath.formatInr(res.absoluteGain)} (${FinanceMath.formatPercent(res.absoluteReturnPercent)})",
                                valueColor = if (gainPositive) gainColor() else lossColor()
                            )
                            SummaryStat(
                                if (isSip) "XIRR (Annualized)" else "CAGR",
                                res.annualizedReturnPercent?.let { FinanceMath.formatPercent(it) } ?: "—",
                                valueColor = if ((res.annualizedReturnPercent ?: 0.0) >= 0) gainColor() else lossColor(),
                                bold = true
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            SummaryStat("Units Accumulated", String.format("%.3f", res.totalUnits))
                            SummaryStat("Avg Buy NAV", FinanceMath.formatNav(res.averageNav))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            SummaryStat("Installments", "${res.installmentsCount}")
                            SummaryStat("Period", "${res.effectiveStartDate} → ${res.effectiveEndDate}")
                        }
                        Spacer(Modifier.height(4.dp))
                        InvestedVsValueChart(series = res.series)
                    }
                }
            } else if (!isBacktestMode && projectionResult != null) {
                val res = projectionResult
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Projected Wealth", style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            SummaryStat("Total Invested", FinanceMath.formatInr(res.totalInvested))
                            SummaryStat("Estimated Value", FinanceMath.formatInr(res.estimatedValue), bold = true)
                        }
                        SummaryStat(
                            "Estimated Wealth Gain",
                            FinanceMath.formatInr(res.estimatedGain),
                            valueColor = gainColor(),
                            bold = true
                        )
                        InvestedVsValueChart(series = res.series)
                    }
                }
            } else if (isBacktestMode) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Text(
                        "Not enough historical NAV points for this scheme and date window. Try opening the scheme detail screen and tapping the cloud icon to fetch full history.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }
    }

    if (showPicker) {
        SchemePickerDialog(
            title = "Select Mutual Fund",
            schemes = schemes,
            onDismiss = { showPicker = false },
            onSelect = { selectedScheme = it }
        )
    }
}

@Composable
private fun SummaryStat(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    bold: Boolean = false
) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = if (bold) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold,
            color = valueColor
        )
    }
}
