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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pankajanand.historicalmf.data.MfRepository
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.FreefincalCategoryRankItem
import com.pankajanand.historicalmf.domain.FreefincalSortOption
import com.pankajanand.historicalmf.domain.RollingWindow
import com.pankajanand.historicalmf.ui.components.CleanCard
import com.pankajanand.historicalmf.ui.components.SchemePickerDialog
import com.pankajanand.historicalmf.ui.components.TagBadge
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryRankingsScreen(
    repository: MfRepository,
    onBack: () -> Unit,
    onOpenScheme: (Int) -> Unit,
    onGoToSync: () -> Unit
) {
    val dataVersion by repository.dataVersion.collectAsState()

    var rollingWindow by remember { mutableStateOf(RollingWindow.THREE_YEARS) }
    var planFilter by remember { mutableStateOf("Direct") }
    var optionFilter by remember { mutableStateOf("Growth") }
    var sortOption by remember { mutableStateOf(FreefincalSortOption.RETURN_CONSISTENCY) }
    var consistentOnly by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf("All") }

    val benchmarkOverrides = remember { mutableStateMapOf<String, Int>() }
    var overrideTargetCategory by remember { mutableStateOf<String?>(null) }

    var isLoading by remember { mutableStateOf(true) }
    var rankingsByCategory by remember { mutableStateOf<Map<String, List<FreefincalCategoryRankItem>>>(emptyMap()) }

    val overrideVersion = benchmarkOverrides.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" }

    LaunchedEffect(dataVersion, rollingWindow, planFilter, optionFilter, overrideVersion) {
        isLoading = true
        rankingsByCategory = repository.computeFreefincalCategoryRankings(
            window = rollingWindow,
            planFilter = planFilter,
            optionFilter = optionFilter,
            benchmarkOverrides = benchmarkOverrides.toMap()
        )
        if (selectedCategory != "All" && selectedCategory !in rankingsByCategory.keys) {
            selectedCategory = "All"
        }
        isLoading = false
    }

    val categories = remember(rankingsByCategory) { rankingsByCategory.keys.toList() }

    val visibleSections = remember(rankingsByCategory, selectedCategory, sortOption, consistentOnly) {
        val keys = if (selectedCategory == "All") categories else listOfNotNull(selectedCategory.takeIf { it in rankingsByCategory })
        keys.mapNotNull { cat ->
            val raw = rankingsByCategory[cat].orEmpty()
            val filtered = if (consistentOnly) {
                raw.filter { item ->
                    when (sortOption) {
                        FreefincalSortOption.DOWNSIDE_PROTECTION -> (item.consistency?.downsideProtectionConsistencyPct ?: 0.0) >= 70.0
                        FreefincalSortOption.ULCER_SCORE -> (item.ulcerScore?.ulcerScorePct ?: 0.0) >= 70.0
                        else -> (item.consistency?.returnOutperformanceConsistencyPct ?: 0.0) >= 70.0
                    }
                }
            } else raw
            val sorted = FinanceMath.sortFreefincalRankings(filtered, sortOption)
            if (sorted.isNotEmpty() || !consistentOnly) cat to sorted else null
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Category Rankings", style = MaterialTheme.typography.titleMedium)
                            TagBadge(
                                text = "freefincal",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(onClick = onGoToSync) {
                            Icon(Icons.Default.CloudSync, contentDescription = "Sync", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                )
                HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(padding)
        ) {
            // Sticky controls strip
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Window + Plan + Option row
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(RollingWindow.ONE_YEAR, RollingWindow.THREE_YEARS, RollingWindow.FIVE_YEARS).forEach { w ->
                            FilterChip(
                                selected = rollingWindow == w,
                                onClick = { rollingWindow = w },
                                label = { Text("${w.label} Roll", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        listOf("Direct", "Regular", "All").forEach { p ->
                            FilterChip(
                                selected = planFilter == p,
                                onClick = { planFilter = p },
                                label = { Text(p, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        listOf("Growth", "All").forEach { opt ->
                            FilterChip(
                                selected = optionFilter == opt,
                                onClick = { optionFilter = opt },
                                label = { Text(if (opt == "All") "All Opt" else opt, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    // Sort / Freefincal screener method + >=70% threshold toggle
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FilterChip(
                            selected = consistentOnly,
                            onClick = { consistentOnly = !consistentOnly },
                            label = { Text("≥70% Only", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold) }
                        )
                        FreefincalSortOption.entries.forEach { opt ->
                            FilterChip(
                                selected = sortOption == opt,
                                onClick = { sortOption = opt },
                                label = { Text(opt.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    // Category filter pills
                    if (categories.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = selectedCategory == "All",
                                onClick = { selectedCategory = "All" },
                                label = { Text("All (${categories.size})", style = MaterialTheme.typography.labelSmall) }
                            )
                            categories.forEach { cat ->
                                val count = rankingsByCategory[cat]?.size ?: 0
                                FilterChip(
                                    selected = selectedCategory == cat,
                                    onClick = { selectedCategory = cat },
                                    label = { Text("$cat ($count)", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                                )
                            }
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)

            if (isLoading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator()
                        Text(
                            "Ranking categories using freefincal consistency, Ulcer Score & capture ratios...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (visibleSections.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (consistentOnly) "No funds meet ≥70% consistency for this filter" else "No ranked categories available",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            if (consistentOnly) "Turn off '≥70% Only' or try another rolling window / benchmark."
                            else "Sync funds.db.tar.gz from GitHub Releases to rank more schemes across all categories.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "Exact freefincal screener metrics (${rollingWindow.label} rolling): Return Outperf Consistency, Upside Perf Consistency, Downside Protection Consistency, 90d rolling Ulcer Score, and monthly CAGR Upside/Downside Capture Ratios. Tap any category's benchmark to change it.",
                                modifier = Modifier.padding(10.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    visibleSections.forEach { (cat, rankedItems) ->
                        val benchName = rankedItems.firstOrNull()?.benchmarkName
                            ?: rankingsByCategory[cat]?.firstOrNull()?.benchmarkName
                            ?: "Default"
                        val benchCode = rankedItems.firstOrNull()?.benchmarkCode
                            ?: rankingsByCategory[cat]?.firstOrNull()?.benchmarkCode

                        item(key = "header_$cat") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "$cat (${rankedItems.size})",
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "Bench: ${benchName.take(36)}${if (benchCode != null) " (#$benchCode)" else ""}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(onClick = { overrideTargetCategory = cat }) {
                                    Text("Benchmark", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        if (rankedItems.isEmpty()) {
                            item(key = "empty_$cat") {
                                Text(
                                    "No funds in $cat passed ≥70% filter.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            itemsIndexed(rankedItems, key = { _, it -> "${cat}_${it.scheme.schemeCode}" }) { idx, item ->
                                RankedFundCard(
                                    rank = idx + 1,
                                    item = item,
                                    rollingWindow = rollingWindow,
                                    sortOption = sortOption,
                                    onClick = { onOpenScheme(item.scheme.schemeCode) }
                                )
                            }
                        }
                    }

                    item {
                        Text(
                            "Note: Uses AMFI index-fund NAVs as proxies for TRI benchmarks (repo stores AMFI NAVs only). Bundled seed ranks 40 popular funds back to 2006; sync funds.db.tar.gz from GitHub Releases to rank all categories across the full dataset.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp, bottom = 12.dp)
                        )
                    }
                }
            }
        }
    }

    overrideTargetCategory?.let { targetCat ->
        SchemePickerDialog(
            title = "Benchmark for $targetCat",
            repository = repository,
            onDismiss = { overrideTargetCategory = null },
            onSelect = { chosen ->
                benchmarkOverrides[targetCat] = chosen.schemeCode
                overrideTargetCategory = null
            }
        )
    }
}

@Composable
private fun RankedFundCard(
    rank: Int,
    item: FreefincalCategoryRankItem,
    rollingWindow: RollingWindow,
    sortOption: FreefincalSortOption,
    onClick: () -> Unit
) {
    val retCons = item.consistency?.returnOutperformanceConsistencyPct
    val upCons = item.consistency?.upsidePerformanceConsistencyPct
    val dnCons = item.consistency?.downsideProtectionConsistencyPct
    val ulcerScore = item.ulcerScore?.ulcerScorePct
    val ucr = item.capture?.upsideCaptureRatioPct
    val dcr = item.capture?.downsideCaptureRatioPct
    val cr = item.capture?.captureRatio
    val isConsistent70 = when (sortOption) {
        FreefincalSortOption.DOWNSIDE_PROTECTION -> (dnCons ?: 0.0) >= 70.0
        FreefincalSortOption.ULCER_SCORE -> (ulcerScore ?: 0.0) >= 70.0
        else -> (retCons ?: 0.0) >= 70.0
    }

    CleanCard(onClick = onClick) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = if (rank == 1 || isConsistent70) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        "#$rank",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (rank == 1 || isConsistent70) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        item.scheme.schemeName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${item.scheme.plan} · ${item.startDate.year}–${item.endDate.year} (${item.dataPoints} pts) · #${item.scheme.schemeCode}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (item.scheme.schemeCode == item.benchmarkCode) {
                    TagBadge(
                        text = "Bench",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                } else if (isConsistent70) {
                    TagBadge(
                        text = "≥70%",
                        containerColor = gainColor().copy(alpha = 0.16f),
                        contentColor = gainColor()
                    )
                }
            }

            // Row 1: Freefincal Screener Consistency Metrics + 90d Ulcer Score
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RankMiniCell(
                    label = "${rollingWindow.label} Ret Cons",
                    value = retCons?.let { String.format("%.0f%%", it) } ?: "—",
                    valueColor = when {
                        retCons == null -> MaterialTheme.colorScheme.onSurfaceVariant
                        retCons >= 70.0 -> gainColor()
                        retCons < 40.0 -> lossColor()
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.weight(1f)
                )
                RankMiniCell(
                    label = "Up Perf",
                    value = upCons?.let { String.format("%.0f%%", it) } ?: "—",
                    valueColor = if ((upCons ?: 0.0) >= 60.0) gainColor() else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                RankMiniCell(
                    label = "Down Prot",
                    value = dnCons?.let { String.format("%.0f%%", it) } ?: "—",
                    valueColor = if ((dnCons ?: 0.0) >= 70.0) gainColor() else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                RankMiniCell(
                    label = "Ulcer Score",
                    value = ulcerScore?.let { String.format("%.0f%%", it) } ?: "—",
                    valueColor = if ((ulcerScore ?: 0.0) >= 60.0) gainColor() else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }

            // Row 2: Freefincal Monthly CAGR Capture Ratios & Ulcer Index
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RankMiniCell(
                    label = "Upside Cap",
                    value = ucr?.let { String.format("%.0f%%", it) } ?: "—",
                    valueColor = if ((ucr ?: 0.0) >= 100.0) gainColor() else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                RankMiniCell(
                    label = "Downside Cap",
                    value = dcr?.let { String.format("%.0f%%", it) } ?: "—",
                    valueColor = when {
                        dcr == null -> MaterialTheme.colorScheme.onSurfaceVariant
                        dcr < 100.0 -> gainColor()
                        else -> lossColor()
                    },
                    modifier = Modifier.weight(1f)
                )
                RankMiniCell(
                    label = "Capture Ratio",
                    value = cr?.let { String.format("%.2f", it) } ?: "—",
                    valueColor = when {
                        cr == null -> MaterialTheme.colorScheme.onSurfaceVariant
                        dcr != null && dcr < 0.0 -> gainColor()
                        cr >= 1.0 -> gainColor()
                        else -> lossColor()
                    },
                    modifier = Modifier.weight(1f)
                )
                RankMiniCell(
                    label = "Ulcer Idx",
                    value = item.ulcerIndex?.let { String.format("%.2f", it) } ?: "—",
                    valueColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun RankMiniCell(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), RoundedCornerShape(7.dp))
            .padding(vertical = 5.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = valueColor, maxLines = 1)
    }
}
