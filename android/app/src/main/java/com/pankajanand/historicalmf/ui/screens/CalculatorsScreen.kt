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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pankajanand.historicalmf.data.MfRepository
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SipDataIssue
import com.pankajanand.historicalmf.domain.SipSimulationOutcome
import com.pankajanand.historicalmf.ui.components.CleanCard
import com.pankajanand.historicalmf.ui.components.InvestedVsValueChart
import com.pankajanand.historicalmf.ui.components.NavPriceReturnNotice
import com.pankajanand.historicalmf.ui.components.PeriodCaption
import com.pankajanand.historicalmf.ui.components.SchemePickerDialog
import com.pankajanand.historicalmf.ui.components.TagBadge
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
    var selectedScheme by remember { mutableStateOf<Scheme?>(null) }
    var schemeHistory by remember { mutableStateOf<List<NavPoint>>(emptyList()) }

    var isSip by remember { mutableStateOf(preselectedIsSip) }
    var isBacktestMode by remember { mutableStateOf(true) }
    var showPicker by remember { mutableStateOf(false) }

    var amountText by remember { mutableStateOf(if (preselectedIsSip) "10000" else "100000") }
    var backtestYears by remember { mutableIntStateOf(5) }
    var stepUpPercent by remember { mutableDoubleStateOf(0.0) }

    var expectedRate by remember { mutableDoubleStateOf(12.0) }
    var projectionYears by remember { mutableIntStateOf(10) }

    LaunchedEffect(dataVersion) {
        if (selectedScheme == null) {
            selectedScheme = preselectedSchemeCode?.let { repository.getSchemeByCode(it) }
                ?: repository.getSchemeByCode(118955) // HDFC Flexi Cap Direct Growth default with 96-month seed history
                ?: repository.searchSchemes(com.pankajanand.historicalmf.domain.SchemeFilter(), limit = 1, offset = 0).firstOrNull()
        }
    }

    LaunchedEffect(preselectedSchemeCode, preselectedIsSip) {
        if (preselectedSchemeCode != null) {
            isSip = preselectedIsSip
            amountText = if (isSip) "10000" else "100000"
            isBacktestMode = true
            repository.getSchemeByCode(preselectedSchemeCode)?.let { selectedScheme = it }
            onConsumePreselection()
        }
    }

    LaunchedEffect(selectedScheme?.schemeCode, dataVersion) {
        schemeHistory = selectedScheme?.let { repository.getNavHistory(it.schemeCode) } ?: emptyList()
    }

    val amount = amountText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
    // Historical backtests (SIP XIRR / lumpsum CAGR) need Growth NAVs, which approximate
    // total return. IDCW/Bonus NAV price histories exclude distributions/bonus units.
    val backtestAllowed = selectedScheme?.supportsTotalReturnAnalytics == true
    // schemeHistory comes from repository.getNavHistory, already cleaned. The requested
    // window is passed to the simulators unclamped: each simulator selects its own
    // effective start (first NAV on/after the requested start), so values are unchanged
    // while the result's requested-vs-effective metadata stays truthful.
    val endDate = remember(schemeHistory) { schemeHistory.lastOrNull()?.date ?: LocalDate.now() }
    val requestedStartDate = remember(endDate, backtestYears) {
        endDate.minusYears(backtestYears.toLong())
    }

    val sipOutcome = remember(isBacktestMode, isSip, selectedScheme, schemeHistory, amount, requestedStartDate, endDate, stepUpPercent, backtestAllowed) {
        val s = selectedScheme
        if (!isBacktestMode || !isSip || !backtestAllowed || s == null || schemeHistory.size < 2 || amount <= 0.0) {
            null
        } else {
            FinanceMath.simulateSipOutcome(s.schemeCode, s.schemeName, schemeHistory, amount, requestedStartDate, endDate, stepUpPercent)
        }
    }

    val backtestResult = remember(isBacktestMode, isSip, selectedScheme, schemeHistory, amount, requestedStartDate, endDate, stepUpPercent, sipOutcome, backtestAllowed) {
        val s = selectedScheme ?: return@remember null
        if (!isBacktestMode || !backtestAllowed || schemeHistory.size < 2 || amount <= 0.0) return@remember null
        if (isSip) {
            (sipOutcome as? SipSimulationOutcome.Completed)?.result
        } else {
            FinanceMath.simulateLumpsum(s.schemeCode, s.schemeName, schemeHistory, amount, requestedStartDate, endDate)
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
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column {
                Text(
                    "Tools & Calculators",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )
                TabRow(
                    selectedTabIndex = if (isSip) 0 else 1,
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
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
                HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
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

            CleanCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (isBacktestMode) {
                        Text("Mutual Fund", style = MaterialTheme.typography.labelLarge)
                        OutlinedCard(
                            modifier = Modifier.fillMaxWidth().clickable { showPicker = true },
                            shape = RoundedCornerShape(10.dp)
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
                        selectedScheme?.takeIf { !it.supportsTotalReturnAnalytics }?.let { scheme ->
                            NavPriceReturnNotice(optionType = scheme.optionType)
                            Text(
                                "Choose a Growth plan above to run historical SIP/lumpsum backtests. Future projections do not use NAV history.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { txt -> amountText = txt.filter { it.isDigit() || it == '.' } },
                        label = { Text(if (isSip) "Monthly SIP Amount (₹)" else "One-Time Amount (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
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
                                        enabled = backtestAllowed,
                                        onClick = { backtestYears = y },
                                        label = { Text("${y}Y") }
                                    )
                                }
                            }
                            val lookbackLabel = "${backtestYears}Y"
                            val lookbackMonths = backtestYears * 12L
                            val simMeta = backtestResult?.let {
                                periodMetaOf(
                                    it.effectiveStartDate, it.effectiveEndDate, it.days, it.isCompletePeriod,
                                    lookbackLabel, lookbackMonths
                                )
                            }
                            // Disclose the requested window; when the effective start is
                            // more than normal drift after the requested start, also show
                            // how much of the requested lookback was actually covered.
                            val clampedSuffix = if (
                                simMeta != null &&
                                simMeta.startDate != null &&
                                simMeta.startDate!!.isAfter(requestedStartDate.plusDays(PERIOD_DRIFT_DISCLOSURE_DAYS)) &&
                                simMeta.days != null
                            ) {
                                " · ${formatCoverage(simMeta.days!!)} of $lookbackLabel requested"
                            } else {
                                ""
                            }
                            Text(
                                if (backtestAllowed) {
                                    "Window: ${formatPeriodDate(requestedStartDate)} → ${formatPeriodDate(endDate)}$clampedSuffix (${schemeHistory.size} NAV points locally)"
                                } else {
                                    "Historical backtest unavailable for non-Growth plans — choose a Growth plan."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Expected Annual Return", style = MaterialTheme.typography.labelLarge)
                                Text(String.format("%.1f%%", expectedRate), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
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

            if (isBacktestMode && backtestResult != null) {
                val res = backtestResult
                val gainPositive = res.absoluteGain >= 0
                val lookbackLabel = "${backtestYears}Y"
                val lookbackMonths = backtestYears * 12L
                val simMeta = periodMetaOf(
                    res.effectiveStartDate, res.effectiveEndDate, res.days, res.isCompletePeriod,
                    lookbackLabel, lookbackMonths
                )
                val periodCaptionText = periodRequestedCaption(simMeta, lookbackLabel, lookbackMonths)
                val periodA11y = periodAccessibilityText(
                    "Period",
                    "${formatPeriodDate(res.effectiveStartDate)} to ${formatPeriodDate(res.effectiveEndDate)}",
                    simMeta,
                    lookbackLabel,
                    lookbackMonths
                )
                CleanCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Backtest Result", style = MaterialTheme.typography.titleMedium)
                            if (!res.isCompletePeriod) {
                                TagBadge(PARTIAL_PERIOD_BADGE)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            CalcStat("Total Invested", FinanceMath.formatInr(res.totalInvested))
                            CalcStat("Current Value", FinanceMath.formatInr(res.currentValue), bold = true)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            CalcStat(
                                "Absolute Gain",
                                "${FinanceMath.formatInr(res.absoluteGain)} (${FinanceMath.formatPercent(res.absoluteReturnPercent)})",
                                valueColor = if (gainPositive) gainColor() else lossColor()
                            )
                            CalcStat(
                                if (isSip) "XIRR (Annualized)" else "CAGR",
                                res.annualizedReturnPercent?.let { FinanceMath.formatPercent(it) } ?: "—",
                                valueColor = if ((res.annualizedReturnPercent ?: 0.0) >= 0) gainColor() else lossColor(),
                                bold = true
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            CalcStat("Units Accumulated", String.format("%.3f", res.totalUnits))
                            CalcStat("Avg Buy NAV", FinanceMath.formatNav(res.averageNav))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            CalcStat("Installments", "${res.installmentsCount}")
                            CalcStat(
                                "Period",
                                "${formatPeriodDate(res.effectiveStartDate)} → ${formatPeriodDate(res.effectiveEndDate)}",
                                contentDescription = periodA11y
                            )
                        }
                        // Complete windows stay caption-free; partial ones disclose the
                        // covered share of the requested lookback.
                        PeriodCaption(periodCaptionText)
                        PeriodCaption(annualizationBasisNote(isSip))
                        InvestedVsValueChart(series = res.series)
                    }
                }
            } else if (!isBacktestMode && projectionResult != null) {
                val res = projectionResult
                CleanCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Projected Wealth", style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            CalcStat("Total Invested", FinanceMath.formatInr(res.totalInvested))
                            CalcStat("Estimated Value", FinanceMath.formatInr(res.estimatedValue), bold = true)
                        }
                        CalcStat(
                            "Estimated Wealth Gain",
                            FinanceMath.formatInr(res.estimatedGain),
                            valueColor = gainColor(),
                            bold = true
                        )
                        InvestedVsValueChart(series = res.series)
                    }
                }
            } else if (isBacktestMode && backtestAllowed) {
                val sipIssue = (sipOutcome as? SipSimulationOutcome.InsufficientData)?.reason
                val message = when {
                    isSip && sipIssue == SipDataIssue.SPARSE_HISTORY ->
                        "The available NAV history is too sparse to price every monthly SIP installment on a distinct NAV date. Try a shorter lookback or import more complete historical NAVs."
                    isSip && sipIssue == SipDataIssue.NO_USABLE_HISTORY ->
                        "No NAV history is available on or after the backtest start date. Sync full historical NAVs or choose a shorter lookback."
                    else ->
                        "Only ${schemeHistory.size} NAV point(s) stored locally for this scheme. Open Sync → GitHub Release Archive (funds.db.tar.gz) to import complete historical NAVs for every fund."
                }
                CleanCard {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }
    }

    if (showPicker) {
        SchemePickerDialog(
            title = "Select Mutual Fund",
            repository = repository,
            growthOnly = true,
            onDismiss = { showPicker = false },
            onSelect = { selectedScheme = it }
        )
    }
}

@Composable
private fun CalcStat(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    bold: Boolean = false,
    contentDescription: String? = null
) {
    val description = contentDescription
    Column(
        modifier = if (description != null) {
            Modifier.clearAndSetSemantics { this.contentDescription = description }
        } else {
            Modifier
        }
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = if (bold) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold,
            color = valueColor
        )
    }
}
