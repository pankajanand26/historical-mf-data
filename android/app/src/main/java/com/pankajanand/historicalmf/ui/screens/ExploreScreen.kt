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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.derivedStateOf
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
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SchemeFilter
import com.pankajanand.historicalmf.domain.SortOption
import com.pankajanand.historicalmf.ui.components.SchemeDenseRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 100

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
    val listState = rememberLazyListState()

    var filter by remember { mutableStateOf(SchemeFilter()) }
    var schemes by remember { mutableStateOf<List<Scheme>>(emptyList()) }
    var totalCount by remember { mutableIntStateOf(0) }
    var isCountLoaded by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var sebiCategories by remember { mutableStateOf<List<com.pankajanand.historicalmf.domain.SebiCategoryInfo>>(emptyList()) }
    var amcs by remember { mutableStateOf<List<String>>(emptyList()) }
    var showFilterSheet by remember { mutableStateOf(false) }

    LaunchedEffect(dataVersion) {
        sebiCategories = repository.getDistinctSebiCategories()
        amcs = repository.getDistinctAmcs()
    }

    LaunchedEffect(filter, dataVersion) {
        if (filter.query.isNotEmpty()) delay(150)
        totalCount = repository.countSchemes(filter)
        schemes = repository.searchSchemes(filter, limit = PAGE_SIZE, offset = 0)
        isCountLoaded = true
        listState.scrollToItem(0)
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible >= schemes.size - 15 && schemes.size < totalCount && !isLoadingMore
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            isLoadingMore = true
            val next = repository.searchSchemes(filter, limit = PAGE_SIZE, offset = schemes.size)
            if (next.isNotEmpty()) {
                val existingIds = schemes.map { it.schemeCode }.toHashSet()
                schemes = schemes + next.filter { existingIds.add(it.schemeCode) }
            }
            isLoadingMore = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp
        ) {
            Column {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Explore Funds", style = MaterialTheme.typography.headlineMedium)
                            Text(
                                if (isCountLoaded) {
                                    "${FinanceMath.formatInr(totalCount.toDouble()).removePrefix("₹")} scheme plans matching"
                                } else {
                                    "Loading scheme plans..."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onGoToSync) {
                                Icon(
                                    Icons.Default.CloudSync,
                                    contentDescription = "Sync",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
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
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = filter.query,
                        onValueChange = { filter = filter.copy(query = it) },
                        placeholder = { Text("Fuzzy search (e.g. hdfc midcap, parag flexi, ISIN)") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(19.dp)) },
                        trailingIcon = {
                            if (filter.query.isNotEmpty()) {
                                IconButton(onClick = { filter = filter.copy(query = "") }) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear", modifier = Modifier.size(18.dp))
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf("Direct", "Regular").forEach { plan ->
                            FilterChip(
                                selected = filter.plan == plan,
                                onClick = { filter = filter.copy(plan = if (filter.plan == plan) "All" else plan) },
                                label = { Text(plan) }
                            )
                        }
                        listOf("Growth", "IDCW").forEach { opt ->
                            FilterChip(
                                selected = filter.optionType == opt,
                                onClick = {
                                    val newOpt = if (filter.optionType == opt) "All" else opt
                                    val daySortActive = filter.sort == SortOption.DAY_CHANGE_DESC || filter.sort == SortOption.DAY_CHANGE_ASC
                                    filter = filter.copy(
                                        optionType = newOpt,
                                        sort = if ((newOpt == "IDCW" || newOpt == "Bonus") && daySortActive) SortOption.NAME_ASC else filter.sort
                                    )
                                },
                                label = { Text(opt) }
                            )
                        }
                        filter.sebiGroup?.let { grp ->
                            if (filter.category == "All") {
                                FilterChip(
                                    selected = true,
                                    onClick = { filter = filter.copy(sebiGroup = null) },
                                    label = { Text(grp.label, maxLines = 1) },
                                    trailingIcon = {
                                        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp))
                                    }
                                )
                            }
                        }
                        if (filter.category != "All") {
                            FilterChip(
                                selected = true,
                                onClick = { filter = filter.copy(category = "All") },
                                label = {
                                    Text(
                                        filter.category,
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
                            label = { Text("Filters & Sort") },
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
                HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        // Dense column header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .padding(horizontal = 16.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "SCHEME (${schemes.size} OF $totalCount)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "SORT: ${filter.sort.label.uppercase()}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { showFilterSheet = true }
            )
        }
        HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)

        if (schemes.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No matching schemes found", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Try broadening your search query or clearing active filters.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(onClick = { filter = SchemeFilter() }) { Text("Clear Filters") }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(schemes, key = { it.schemeCode }) { scheme ->
                    SchemeDenseRow(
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
                                onShowMessage(err ?: if (added) "Added to Compare" else "Removed from Compare")
                            }
                        }
                    )
                }
                if (schemes.size < totalCount) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        }
                    }
                }
            }
        }
    }

    if (showFilterSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showFilterSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface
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

                Text("Sort by", style = MaterialTheme.typography.titleSmall)
                Column {
                    SortOption.entries.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val daySort = option == SortOption.DAY_CHANGE_DESC || option == SortOption.DAY_CHANGE_ASC
                                    filter = filter.copy(
                                        sort = option,
                                        optionType = if (daySort && (filter.optionType == "IDCW" || filter.optionType == "Bonus")) "Growth" else filter.optionType
                                    )
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = filter.sort == option,
                                onClick = {
                                    val daySort = option == SortOption.DAY_CHANGE_DESC || option == SortOption.DAY_CHANGE_ASC
                                    filter = filter.copy(
                                        sort = option,
                                        optionType = if (daySort && (filter.optionType == "IDCW" || filter.optionType == "Bonus")) "Growth" else filter.optionType
                                    )
                                }
                            )
                            Text(option.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }

                Text(
                    "1D gainers/losers rank Growth plans only — an IDCW NAV drop on a payout date is not an investor loss. Choosing a 1D sort while IDCW/Bonus is selected switches the option filter to Growth.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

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

                Text("Option", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("All", "Growth", "IDCW", "Bonus").forEach { opt ->
                        FilterChip(
                            selected = filter.optionType == opt,
                            onClick = {
                                val daySortActive = filter.sort == SortOption.DAY_CHANGE_DESC || filter.sort == SortOption.DAY_CHANGE_ASC
                                filter = filter.copy(
                                    optionType = opt,
                                    sort = if ((opt == "IDCW" || opt == "Bonus") && daySortActive) SortOption.NAME_ASC else filter.sort
                                )
                            },
                            label = { Text(opt) }
                        )
                    }
                }

                if (amcs.isNotEmpty()) {
                    Text("AMC (${amcs.size})", style = MaterialTheme.typography.titleSmall)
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

                Text("SEBI Group", style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = filter.sebiGroup == null,
                        onClick = { filter = filter.copy(sebiGroup = null, category = "All") },
                        label = { Text("All Groups") }
                    )
                    com.pankajanand.historicalmf.domain.SebiCategories.preferredGroupOrder.forEach { grp ->
                        FilterChip(
                            selected = filter.sebiGroup == grp,
                            onClick = { filter = filter.copy(sebiGroup = grp, category = "All") },
                            label = { Text(grp.label) }
                        )
                    }
                }

                val shownSebiCats = remember(sebiCategories, filter.sebiGroup) {
                    if (filter.sebiGroup == null) sebiCategories
                    else sebiCategories.filter { it.group == filter.sebiGroup }
                }
                if (shownSebiCats.isNotEmpty()) {
                    Text("SEBI Category (${shownSebiCats.size})", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = filter.category == "All",
                            onClick = { filter = filter.copy(category = "All") },
                            label = { Text("All Categories") }
                        )
                        shownSebiCats.forEach { info ->
                            FilterChip(
                                selected = filter.category == info.name,
                                onClick = { filter = filter.copy(category = info.name, sebiGroup = info.group) },
                                label = { Text(info.name) }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = { showFilterSheet = false },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Show $totalCount Funds")
                }
            }
        }
    }
}
