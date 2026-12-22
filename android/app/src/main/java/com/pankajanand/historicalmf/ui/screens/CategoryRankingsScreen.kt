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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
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
import com.pankajanand.historicalmf.domain.FreefincalCategoryBundle
import com.pankajanand.historicalmf.domain.FreefincalCategoryRankItem
import com.pankajanand.historicalmf.domain.FreefincalSortOption
import com.pankajanand.historicalmf.domain.RollingWindow
import com.pankajanand.historicalmf.domain.SebiCategories
import com.pankajanand.historicalmf.domain.SebiGroup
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
    var selectedGroup by remember { mutableStateOf<SebiGroup?>(SebiGroup.EQUITY) }
    var selectedCategory by remember { mutableStateOf("All") }
    var planFilter by remember { mutableStateOf("Direct") }
    var optionFilter by remember { mutableStateOf("Growth") }
    var sortOption by remember { mutableStateOf(FreefincalSortOption.RETURN_CONSISTENCY) }
    var consistentOnly by remember { mutableStateOf(false) }

    val benchmarkOverrides = remember { mutableStateMapOf<String, Int>() }
    val expandedUnranked = remember { mutableStateMapOf<String, Boolean>() }
    var overrideTargetCategory by remember { mutableStateOf<String?>(null) }

    var isLoading by remember { mutableStateOf(true) }
    var bundles by remember { mutableStateOf<List<FreefincalCategoryBundle>>(emptyList()) }

    val overrideVersion = benchmarkOverrides.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" }

    LaunchedEffect(dataVersion, rollingWindow, selectedGroup, planFilter, optionFilter, overrideVersion) {
        isLoading = true
        bundles = repository.computeFreefincalCategoryRankings(
            window = rollingWindow,
            sebiGroupFilter = selectedGroup,
            selectedCategoryName = "All",
            planFilter = planFilter,
            optionFilter = optionFilter,
            benchmarkOverrides = benchmarkOverrides.toMap()
        )
        if (selectedCategory != "All" && bundles.none { it.info.name == selectedCategory }) {
            selectedCategory = "All"
        }
        isLoading = false
    }

    val visibleBundles = remember(bundles, selectedCategory, sortOption, consistentOnly) {
        val chosen = if (selectedCategory == "All") bundles else bundles.filter { it.info.name == selectedCategory }
        chosen.map { bundle ->
            val filtered = if (consistentOnly) {
                bundle.rankedItems.filter { item ->
                    when (sortOption) {
                        FreefincalSortOption.DOWNSIDE_PROTECTION -> (item.consistency?.downsideProtectionConsistencyPct ?: 0.0) >= 70.0
                        FreefincalSortOption.ULCER_SCORE -> (item.ulcerScore?.ulcerScorePct ?: 0.0) >= 70.0
                        else -> (item.consistency?.returnOutperformanceConsistencyPct ?: 0.0) >= 70.0
                    }
                }
            } else bundle.rankedItems
            bundle.copy(rankedItems = FinanceMath.sortFreefincalRankings(filtered, sortOption))
        }
    }

    val totalPlansShown = remember(visibleBundles) { visibleBundles.sumOf { it.totalPlansInCategory } }
    val totalRankedShown = remember(visibleBundles) { visibleBundles.sumOf { it.rankedItems.size } }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                    title = {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("SEBI Category Rankings", style = MaterialTheme.typography.titleMedium)
                                TagBadge(
                                    text = "freefincal",
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            if (!isLoading) {
                                Text(
                                    "$totalRankedShown ranked · $totalPlansShown total plans (${visibleBundles.size} SEBI categories)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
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
            // Controls panel
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // 1. Official SEBI Group chips
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SebiCategories.preferredGroupOrder.forEach { grp ->
                            FilterChip(
                                selected = selectedGroup == grp,
                                onClick = {
                                    selectedGroup = grp
                                    selectedCategory = "All"
                                },
                                label = { Text(grp.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                            )
                        }
                        FilterChip(
                            selected = selectedGroup == null,
                            onClick = {
                                selectedGroup = null
                                selectedCategory = "All"
                            },
                            label = { Text("All Groups", style = MaterialTheme.typography.labelSmall) }
                        )
                    }

                    // 2. Window + Plan + Option row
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

                    // 3. Freefincal Sort + >=70% filter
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

                    // 4. Specific SEBI Category chips (showing ranked / total plans!)
                    if (bundles.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = selectedCategory == "All",
                                onClick = { selectedCategory = "All" },
                                label = { Text("All (${bundles.size})", style = MaterialTheme.typography.labelSmall) }
                            )
                            bundles.forEach { b ->
                                FilterChip(
                                    selected = selectedCategory == b.info.name,
                                    onClick = { selectedCategory = b.info.name },
                                    label = {
                                        Text(
                                            "${b.info.name} (${b.rankedItems.size}/${b.totalPlansInCategory})",
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1
                                        )
                                    }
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
                            "Analyzing all funds across SEBI categories...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (visibleBundles.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "No schemes found for this SEBI group / filter.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
                                "Grouped by official SEBI 2026 mutual fund categories (merges all AMFI singular/plural/legacy labels). Ranked funds show freefincal ${rollingWindow.label} rolling consistency, 90d Ulcer Score & monthly CAGR capture ratios. Expand any category to inspect all remaining plans needing full history sync.",
                                modifier = Modifier.padding(10.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    visibleBundles.forEach { bundle ->
                        val cat = bundle.info.name
                        val isExpanded = expandedUnranked[cat] == true

                        item(key = "header_${bundle.info.group.name}_$cat") {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                cat,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            TagBadge(text = bundle.info.group.label)
                                        }
                                        Text(
                                            "${bundle.rankedItems.size} ranked / ${bundle.totalPlansInCategory} total · Bench: ${bundle.benchmarkName.take(28)} (#${bundle.benchmarkCode})",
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
                        }

                        if (bundle.rankedItems.isEmpty()) {
                            item(key = "empty_ranked_${bundle.info.group.name}_$cat") {
                                Text(
                                    if (consistentOnly) "No analyzed funds in $cat passed the ≥70% filter."
                                    else "No funds in $cat have ≥12 NAV points locally yet. Sync funds.db.tar.gz to analyze all ${bundle.totalPlansInCategory} plans.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                        } else {
                            itemsIndexed(bundle.rankedItems, key = { _, it -> "r_${cat}_${it.scheme.schemeCode}" }) { idx, item ->
                                RankedFundCard(
                                    rank = idx + 1,
                                    item = item,
                                    rollingWindow = rollingWindow,
                                    sortOption = sortOption,
                                    onClick = { onOpenScheme(item.scheme.schemeCode) }
                                )
                            }
                        }

                        if (bundle.unrankedSchemes.isNotEmpty()) {
                            item(key = "toggle_unranked_${bundle.info.group.name}_$cat") {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { expandedUnranked[cat] = !isExpanded }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "${if (isExpanded) "Hide" else "Show"} ${bundle.unrankedSchemes.size} more ${if (bundle.unrankedSchemes.size == 1) "plan" else "plans"} (need full history sync)",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Icon(
                                            if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                            if (isExpanded) {
                                items(bundle.unrankedSchemes, key = { (s, _) -> "u_${cat}_${s.schemeCode}" }) { (scheme, pts) ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.fillMaxWidth().clickable { onOpenScheme(scheme.schemeCode) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    scheme.schemeName,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    "#${scheme.schemeCode} · ${scheme.plan} · ${scheme.optionType} · ${scheme.shortAmc}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1
                                                )
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            TagBadge(
                                                text = "$pts pts",
                                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                item(key = "sync_cta_${bundle.info.group.name}_$cat") {
                                    TextButton(onClick = onGoToSync) {
                                        Icon(Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Sync funds.db.tar.gz to rank all ${bundle.totalPlansInCategory} plans")
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Text(
                            "Uses official SEBI 2026 categories + AMFI index-fund NAVs as proxies for TRI benchmarks (repo stores AMFI NAVs only).",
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
            showHistoryFilter = true,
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
