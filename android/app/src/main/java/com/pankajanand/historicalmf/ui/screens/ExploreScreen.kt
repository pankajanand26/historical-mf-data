package com.pankajanand.historicalmf.ui.screens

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import com.pankajanand.historicalmf.domain.DbStats
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SchemeFilter
import com.pankajanand.historicalmf.domain.SortOption
import com.pankajanand.historicalmf.ui.components.ChangePill
import com.pankajanand.historicalmf.ui.components.TagBadge
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreScreen(
    repository: MfRepository,
    onOpenScheme: (Int) -> Unit,
    onGoToSync: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val dataVersion by repository.dataVersion.collectAsState()

    var filter by remember { mutableStateOf(SchemeFilter()) }
    var schemes by remember { mutableStateOf<List<Scheme>>(emptyList()) }
    var categories by remember { mutableStateOf<List<String>>(emptyList()) }
    var amcs by remember { mutableStateOf<List<String>>(emptyList()) }
    var stats by remember { mutableStateOf(DbStats()) }
    var showFilterSheet by remember { mutableStateOf(false) }

    LaunchedEffect(dataVersion) {
        categories = repository.getDistinctCategories()
        amcs = repository.getDistinctAmcs()
        stats = repository.getDbStats()
    }

    LaunchedEffect(filter, dataVersion) {
        if (filter.query.isNotEmpty()) delay(150)
        schemes = repository.searchSchemes(filter, limit = 300)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Header
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("MF Explorer", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "${stats.schemeCount} schemes · Latest ${stats.latestDate ?: "—"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { showFilterSheet = true }) {
                        BadgedBox(
                            badge = {
                                if (filter.activeFilterCount > 0) {
                                    Badge { Text("${filter.activeFilterCount}") }
                                }
                            }
                        ) {
                            Icon(Icons.Default.FilterList, contentDescription = "Filters")
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = filter.query,
                    onValueChange = { filter = filter.copy(query = it) },
                    placeholder = { Text("Search name, scheme code, ISIN, AMC...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (filter.query.isNotEmpty()) {
                            IconButton(onClick = { filter = filter.copy(query = "") }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                // Quick filter chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf("Direct", "Regular").forEach { plan ->
                        FilterChip(
                            selected = filter.plan == plan,
                            onClick = {
                                filter = filter.copy(plan = if (filter.plan == plan) "All" else plan)
                            },
                            label = { Text(plan) }
                        )
                    }
                    listOf("Growth", "IDCW").forEach { opt ->
                        FilterChip(
                            selected = filter.optionType == opt,
                            onClick = {
                                filter = filter.copy(optionType = if (filter.optionType == opt) "All" else opt)
                            },
                            label = { Text(opt) }
                        )
                    }
                    if (filter.category != "All") {
                        FilterChip(
                            selected = true,
                            onClick = { filter = filter.copy(category = "All") },
                            label = {
                                Text(
                                    filter.category
                                        .replace("Open Ended Schemes", "")
                                        .replace("(", "")
                                        .replace(")", "")
                                        .trim(),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            trailingIcon = {
                                Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                        )
                    }
                    if (filter.amc != "All") {
                        FilterChip(
                            selected = true,
                            onClick = { filter = filter.copy(amc = "All") },
                            label = { Text(filter.amc.replace("Mutual Fund", "").trim()) },
                            trailingIcon = {
                                Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                        )
                    }
                    FilterChip(
                        selected = false,
                        onClick = { showFilterSheet = true },
                        label = { Text("More Filters") },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer
                        )
                    )
                    if (filter.activeFilterCount > 0 || filter.query.isNotEmpty()) {
                        TextButton(onClick = { filter = SchemeFilter(sort = filter.sort) }) {
                            Text("Reset")
                        }
                    }
                }
            }
        }

        if (schemes.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (stats.schemeCount == 0) "No mutual fund data loaded yet"
                        else "No matching schemes found",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (stats.schemeCount == 0) "Sync daily AMFI CSVs from GitHub or load the seed dataset."
                        else "Try broadening your search or clearing filters.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(16.dp))
                    if (stats.schemeCount == 0) {
                        Button(onClick = onGoToSync) { Text("Go to Data Sync") }
                    } else {
                        Button(onClick = { filter = SchemeFilter() }) { Text("Clear Filters") }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "Showing ${schemes.size}${if (schemes.size >= 300) "+" else ""} schemes",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Sort: ${filter.sort.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { showFilterSheet = true }
                        )
                    }
                }
                items(schemes, key = { it.schemeCode }) { scheme ->
                    SchemeCard(
                        scheme = scheme,
                        onClick = { onOpenScheme(scheme.schemeCode) },
                        onToggleWatchlist = {
                            scope.launch {
                                val added = repository.toggleWatchlist(scheme.schemeCode)
                                onShowMessage(if (added) "Added to Watchlist" else "Removed from Watchlist")
                            }
                        },
                        onToggleCompare = {
                            scope.launch {
                                val (added, err) = repository.toggleCompare(scheme.schemeCode)
                                if (err != null) onShowMessage(err)
                                else onShowMessage(if (added) "Added to Compare" else "Removed from Compare")
                            }
                        }
                    )
                }
            }
        }
    }

    if (showFilterSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showFilterSheet = false },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Filter & Sort", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { filter = SchemeFilter() }) { Text("Clear all") }
                }

                // Sort
                Text("Sort by", style = MaterialTheme.typography.titleSmall)
                Column {
                    SortOption.entries.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { filter = filter.copy(sort = option) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = filter.sort == option,
                                onClick = { filter = filter.copy(sort = option) }
                            )
                            Text(option.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }

                HorizontalDivider()

                // Plan
                Text("Plan", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("All", "Direct", "Regular").forEach { plan ->
                        FilterChip(
                            selected = filter.plan == plan,
                            onClick = { filter = filter.copy(plan = plan) },
                            label = { Text(plan) }
                        )
                    }
                }

                // Option
                Text("Option", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("All", "Growth", "IDCW", "Bonus").forEach { opt ->
                        FilterChip(
                            selected = filter.optionType == opt,
                            onClick = { filter = filter.copy(optionType = opt) },
                            label = { Text(opt) }
                        )
                    }
                }

                // AMC
                if (amcs.isNotEmpty()) {
                    Text("AMC (Fund House)", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = filter.amc == "All",
                            onClick = { filter = filter.copy(amc = "All") },
                            label = { Text("All AMCs") }
                        )
                        amcs.forEach { amc ->
                            FilterChip(
                                selected = filter.amc == amc,
                                onClick = { filter = filter.copy(amc = amc) },
                                label = { Text(amc.replace("Mutual Fund", "").trim()) }
                            )
                        }
                    }
                }

                // Category
                if (categories.isNotEmpty()) {
                    Text("Category", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = filter.category == "All",
                            onClick = { filter = filter.copy(category = "All") },
                            label = { Text("All Categories") }
                        )
                        categories.forEach { cat ->
                            val short = cat
                                .replace("Open Ended Schemes", "")
                                .replace("(", "")
                                .replace(")", "")
                                .trim()
                            FilterChip(
                                selected = filter.category == cat,
                                onClick = { filter = filter.copy(category = cat) },
                                label = { Text(short) }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = { showFilterSheet = false },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Apply Filters")
                }
            }
        }
    }
}

@Composable
fun SchemeCard(
    scheme: Scheme,
    onClick: () -> Unit,
    onToggleWatchlist: () -> Unit,
    onToggleCompare: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        scheme.schemeName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "${scheme.shortAmc} · #${scheme.schemeCode}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        scheme.latestNav?.let { FinanceMath.formatNav(it) } ?: "—",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(2.dp))
                    ChangePill(scheme.dayChangePercent)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TagBadge(
                        text = scheme.plan,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    TagBadge(text = scheme.optionType)
                    if (scheme.category.isNotBlank()) {
                        TagBadge(text = scheme.shortCategory, modifier = Modifier.weight(1f, fill = false))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onToggleCompare, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Default.CompareArrows,
                            contentDescription = "Compare",
                            tint = if (scheme.isCompared) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onToggleWatchlist, modifier = Modifier.size(34.dp)) {
                        Icon(
                            if (scheme.isWatchlisted) Icons.Default.Bookmark else Icons.Outlined.BookmarkBorder,
                            contentDescription = "Watchlist",
                            tint = if (scheme.isWatchlisted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}
