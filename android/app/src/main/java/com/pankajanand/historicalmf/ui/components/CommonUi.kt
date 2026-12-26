package com.pankajanand.historicalmf.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.pankajanand.historicalmf.data.MfRepository
import com.pankajanand.historicalmf.data.buildPickerSchemeFilter
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.TimeRange
import com.pankajanand.historicalmf.ui.theme.gainBgColor
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossBgColor
import com.pankajanand.historicalmf.ui.theme.lossColor
import kotlinx.coroutines.delay

@Composable
fun CleanCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    if (onClick != null) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            onClick = onClick,
            shape = shape,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            content = content
        )
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            content = content
        )
    }
}

@Composable
fun ChangePill(percent: Double?, modifier: Modifier = Modifier, prefix: String? = null) {
    if (percent == null) return
    val positive = percent >= 0.0
    val fg = if (positive) gainColor() else lossColor()
    val bg = if (positive) gainBgColor() else lossBgColor()
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = (prefix?.let { "$it " } ?: "") + FinanceMath.formatPercent(percent),
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/**
 * Prominent disclosure for non-Growth plans: AMFI history gives NAV price changes only,
 * excluding IDCW distributions and Bonus unit issues, so total-return analytics are not
 * available. Shown wherever a restricted IDCW/Bonus/Other plan can be selected.
 */
@Composable
fun NavPriceReturnNotice(
    optionType: String,
    modifier: Modifier = Modifier
) {
    val label = optionType.ifBlank { "IDCW/Bonus" }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.18f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                "NAV price return only",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Text(
                "$label plans can drop in NAV when distributions or bonus units are paid. AMFI NAV history has no payout/bonus data, so NAV changes understate total return and are not comparable with Growth plans.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Text(
                "Return analytics (peer rankings, comparisons, risk/capture metrics, rolling returns, heatmaps and historical backtests) are restricted to Growth plans.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
            )
        }
    }
}

@Composable
fun TagBadge(
    text: String,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier: Modifier = Modifier
) {
    if (text.isBlank()) return
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(containerColor)
            .padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Small disclosure caption for period/baseline metadata (partial windows, baseline drift,
 * basis notes). Renders nothing for null/blank text, so callers pass conditional captions
 * and complete windows stay caption-free.
 */
@Composable
fun PeriodCaption(
    text: String?,
    modifier: Modifier = Modifier,
    maxLines: Int = 3
) {
    if (text.isNullOrBlank()) return
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

/**
 * Compact dense Apple-Stocks / Coin inspired scheme row with hairline divider.
 */
@Composable
fun SchemeDenseRow(
    scheme: Scheme,
    onClick: () -> Unit,
    onToggleWatchlist: (() -> Unit)? = null,
    onToggleCompare: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    scheme.schemeName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${scheme.shortAmc} · ${scheme.plan}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TagBadge(
                        text = scheme.optionType,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                    if (scheme.category.isNotBlank()) {
                        Text(
                            scheme.shortCategory,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    scheme.latestNav?.let { FinanceMath.formatNav(it) } ?: "—",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(2.dp))
                if (scheme.dayChangePercent != null) {
                    ChangePill(
                        scheme.dayChangePercent,
                        prefix = if (scheme.supportsTotalReturnAnalytics) null else "NAV"
                    )
                } else {
                    Text(
                        scheme.latestDate ?: "—",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (onToggleCompare != null || onToggleWatchlist != null) {
                Spacer(Modifier.width(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onToggleCompare != null) {
                        IconButton(onClick = onToggleCompare, modifier = Modifier.size(30.dp)) {
                            Icon(
                                Icons.Default.CompareArrows,
                                contentDescription = "Compare",
                                tint = if (scheme.isCompared) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (onToggleWatchlist != null) {
                        IconButton(onClick = onToggleWatchlist, modifier = Modifier.size(30.dp)) {
                            Icon(
                                if (scheme.isWatchlisted) Icons.Default.Bookmark else Icons.Outlined.BookmarkBorder,
                                contentDescription = "Watchlist",
                                tint = if (scheme.isWatchlisted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = 16.dp),
            thickness = 0.75.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        )
    }
}

@Composable
fun RangeSelectorRow(
    selected: TimeRange,
    onSelect: (TimeRange) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        TimeRange.entries.forEach { range ->
            val isSelected = range == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (isSelected) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable { onSelect(range) }
                    .padding(vertical = 6.dp, horizontal = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = range.label,
                    maxLines = 1,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Live SQL-backed searchable picker that searches across ALL 9,240+ schemes in SQLite.
 * Set [growthOnly] for analytics contexts (compare, benchmark, historical backtest) where
 * IDCW/Bonus NAV price histories are not comparable with Growth total-return analytics.
 */
@Composable
fun SchemePickerDialog(
    title: String,
    repository: MfRepository,
    showHistoryFilter: Boolean = false,
    growthOnly: Boolean = false,
    onDismiss: () -> Unit,
    onSelect: (Scheme) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var withHistoryOnly by remember { mutableStateOf(showHistoryFilter) }
    var navCounts by remember { mutableStateOf<Map<Int, Int>>(emptyMap()) }
    var results by remember { mutableStateOf<List<Scheme>>(emptyList()) }
    var totalCount by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        navCounts = repository.getNavCountsByScheme()
    }

    LaunchedEffect(query, withHistoryOnly, growthOnly) {
        if (query.isNotEmpty()) delay(150)
        val filter = buildPickerSchemeFilter(
            query = query,
            withHistoryOnly = withHistoryOnly,
            growthOnly = growthOnly
        )
        totalCount = repository.countSchemes(filter)
        results = repository.searchSchemes(filter, limit = 100, offset = 0)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "$totalCount matching ${if (growthOnly) "Growth " else ""}plans",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (growthOnly) {
                            Text(
                                "Growth plans only — IDCW/Bonus NAV price histories are not used for analytics.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Fuzzy search name, code, ISIN, AMC...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (showHistoryFilter) {
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.FilterChip(
                            selected = withHistoryOnly,
                            onClick = { withHistoryOnly = true },
                            label = { Text("With History (≥12 pts)", style = MaterialTheme.typography.labelSmall) }
                        )
                        androidx.compose.material3.FilterChip(
                            selected = !withHistoryOnly,
                            onClick = { withHistoryOnly = false },
                            label = { Text("All Plans", style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    contentPadding = PaddingValues(vertical = 2.dp)
                ) {
                    items(results, key = { it.schemeCode }) { scheme ->
                        val pts = navCounts[scheme.schemeCode] ?: 0
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelect(scheme)
                                    onDismiss()
                                }
                                .padding(vertical = 9.dp, horizontal = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    scheme.schemeName,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (navCounts.isNotEmpty()) {
                                    Spacer(Modifier.width(6.dp))
                                    TagBadge(
                                        text = "$pts pts",
                                        containerColor = if (pts >= 12) gainColor().copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant,
                                        contentColor = if (pts >= 12) gainColor() else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "#${scheme.schemeCode} · ${scheme.plan} · ${scheme.optionType} · ${scheme.shortCategory}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                scheme.latestNav?.let {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        FinanceMath.formatNav(it),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}
