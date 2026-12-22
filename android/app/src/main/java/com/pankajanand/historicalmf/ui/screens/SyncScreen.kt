package com.pankajanand.historicalmf.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pankajanand.historicalmf.data.MfRepository
import com.pankajanand.historicalmf.domain.DbStats
import com.pankajanand.historicalmf.domain.GitHubReleaseInfo
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SchemeFilter
import com.pankajanand.historicalmf.domain.SyncStatus
import com.pankajanand.historicalmf.ui.components.SchemePickerDialog
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossColor
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun SyncScreen(
    repository: MfRepository,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dataVersion by repository.dataVersion.collectAsState()

    var stats by remember { mutableStateOf(DbStats()) }
    var releaseInfo by remember { mutableStateOf<GitHubReleaseInfo?>(null) }
    var status by remember { mutableStateOf<SyncStatus>(SyncStatus.Idle) }
    var wifiOnly by remember { mutableStateOf(true) }
    var showFullArchiveWarning by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var showSchemeHistoryPicker by remember { mutableStateOf(false) }
    var allSchemes by remember { mutableStateOf<List<Scheme>>(emptyList()) }
    val cancelFlag = remember { AtomicBoolean(false) }

    val isBusy = status is SyncStatus.Running

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            var displayName = "imported_file"
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) displayName = c.getString(idx)
            }
            scope.launch {
                status = SyncStatus.Running("Importing $displayName...")
                try {
                    val msg = repository.importLocalUri(uri, displayName) { p ->
                        status = SyncStatus.Running(p)
                    }
                    status = SyncStatus.Success(msg)
                    onShowMessage(msg)
                } catch (e: Exception) {
                    status = SyncStatus.Error("Import failed: ${e.message}")
                }
            }
        }
    }

    LaunchedEffect(dataVersion) {
        stats = repository.getDbStats()
        allSchemes = repository.searchSchemes(SchemeFilter(), limit = 500)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text("Data Sync Manager", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Offline-first SQLite synced with pankajanand26/historical-mf-data & AMFI",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Active status banner
            when (val s = status) {
                is SyncStatus.Running -> {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(s.message, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                TextButton(onClick = { cancelFlag.set(true) }) { Text("Cancel") }
                            }
                            if (s.progress != null) {
                                LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                is SyncStatus.Success -> {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text(
                            s.message,
                            color = gainColor(),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
                is SyncStatus.Error -> {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text(
                            s.message,
                            color = lossColor(),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
                SyncStatus.Idle -> Unit
            }

            // Local DB stats card
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Offline Database Stats", style = MaterialTheme.typography.titleMedium)
                    }
                    StatRow("Schemes Indexed", "${stats.schemeCount}")
                    StatRow("Historical NAV Rows", "${stats.navRowCount}")
                    StatRow("AMCs / Categories", "${stats.amcCount} / ${stats.categoryCount}")
                    StatRow("Date Coverage", if (stats.earliestDate != null) "${stats.earliestDate} → ${stats.latestDate}" else "—")
                    StatRow("SQLite Size on Disk", formatBytes(stats.dbSizeBytes))
                    StatRow("Last Synced", stats.lastSyncTime ?: "Never")
                    StatRow("Current Source", stats.dataSource)
                }
            }

            // Quick Daily Sync card
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CloudSync, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Fast Daily Sync (Recommended)", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "Downloads compact daily AMFI CSVs (~820 KB each) containing all ~8,000+ schemes directly into your local SQLite database.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        enabled = !isBusy,
                        onClick = {
                            scope.launch {
                                cancelFlag.set(false)
                                status = SyncStatus.Running("Checking latest daily CSV on GitHub...")
                                try {
                                    val (date, rows) = repository.syncLatestDayFromGitHub { msg ->
                                        status = SyncStatus.Running(msg)
                                    }
                                    status = SyncStatus.Success("Synced $rows NAV rows for $date from GitHub")
                                } catch (e: Exception) {
                                    status = SyncStatus.Error("Daily sync failed: ${e.message}")
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sync Latest GitHub CSV")
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = !isBusy,
                            onClick = {
                                scope.launch {
                                    status = SyncStatus.Running("Backfilling last 7 days...", 0f)
                                    try {
                                        val (files, rows) = repository.syncRecentDaysFromGitHub(7) { msg, p ->
                                            status = SyncStatus.Running(msg, p)
                                        }
                                        status = SyncStatus.Success("Synced $files daily CSVs ($rows rows)")
                                    } catch (e: Exception) {
                                        status = SyncStatus.Error("Backfill failed: ${e.message}")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Last 7 Days") }
                        OutlinedButton(
                            enabled = !isBusy,
                            onClick = {
                                scope.launch {
                                    status = SyncStatus.Running("Backfilling last 30 days...", 0f)
                                    try {
                                        val (files, rows) = repository.syncRecentDaysFromGitHub(30) { msg, p ->
                                            status = SyncStatus.Running(msg, p)
                                        }
                                        status = SyncStatus.Success("Synced $files daily CSVs ($rows rows)")
                                    } catch (e: Exception) {
                                        status = SyncStatus.Error("Backfill failed: ${e.message}")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Last 30 Days") }
                    }
                    OutlinedButton(
                        enabled = !isBusy,
                        onClick = {
                            scope.launch {
                                status = SyncStatus.Running("Fetching live AMFI NAVAll.txt...")
                                try {
                                    val count = repository.syncLiveAmfi { msg ->
                                        status = SyncStatus.Running(msg)
                                    }
                                    status = SyncStatus.Success("Synced $count live NAV records from AMFI")
                                } catch (e: Exception) {
                                    status = SyncStatus.Error("AMFI sync failed: ${e.message}")
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Sync Live AMFI Today (NAVAll.txt)") }
                    OutlinedButton(
                        enabled = !isBusy && allSchemes.isNotEmpty(),
                        onClick = { showSchemeHistoryPicker = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Fetch Full History for One Fund (MFapi.in)") }
                }
            }

            // GitHub Releases Full Archive card
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("GitHub Release Archive", style = MaterialTheme.typography.titleMedium)
                    }
                    releaseInfo?.let { r ->
                        StatRow("Latest Release", r.tagName)
                        StatRow("Published", r.publishedAt.take(10))
                        StatRow("Asset", "${r.assetName} (${formatBytes(r.assetSizeBytes)})")
                    } ?: Text(
                        "Check the latest release tag and funds.db.tar.gz size from pankajanand26/historical-mf-data.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Require Wi-Fi for full archive", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = !isBusy,
                            onClick = {
                                scope.launch {
                                    status = SyncStatus.Running("Checking latest GitHub Release...")
                                    try {
                                        val info = repository.checkLatestGitHubRelease()
                                        releaseInfo = info
                                        status = SyncStatus.Success("Latest release: ${info.tagName} (${formatBytes(info.assetSizeBytes)})")
                                    } catch (e: Exception) {
                                        status = SyncStatus.Error("Release check failed: ${e.message}")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Check Release") }
                        Button(
                            enabled = !isBusy && releaseInfo?.downloadUrl?.isNotBlank() == true,
                            onClick = {
                                if (wifiOnly && !repository.isOnWifi()) {
                                    status = SyncStatus.Error("Connect to Wi-Fi or turn off Wi-Fi-only toggle before downloading the full archive.")
                                } else {
                                    showFullArchiveWarning = true
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Download DB") }
                    }
                }
            }

            // Local file import & reset
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Local Import & Maintenance", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(
                        enabled = !isBusy,
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import Local .csv / .db / .tar.gz")
                    }
                    OutlinedButton(
                        enabled = !isBusy,
                        onClick = { showResetConfirm = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Reset Catalog to Bundled Seed")
                    }
                }
            }
        }
    }

    if (showFullArchiveWarning && releaseInfo != null) {
        val r = releaseInfo!!
        AlertDialog(
            onDismissRequest = { showFullArchiveWarning = false },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Large Download Warning") },
            text = {
                Text(
                    "The full archive ${r.assetName} (${r.tagName}) is ${formatBytes(r.assetSizeBytes)} compressed and even larger once extracted. For everyday use, Fast Daily Sync + MFapi.in full-history fetch is much faster and lighter. Continue?"
                )
            },
            confirmButton = {
                Button(onClick = {
                    showFullArchiveWarning = false
                    scope.launch {
                        cancelFlag.set(false)
                        status = SyncStatus.Running("Starting full archive download...", 0f)
                        try {
                            val (sCount, nCount) = repository.downloadAndImportFullRelease(
                                release = r,
                                isCancelled = { cancelFlag.get() },
                                onProgress = { msg, p -> status = SyncStatus.Running(msg, p) }
                            )
                            status = SyncStatus.Success("Imported $sCount schemes & $nCount NAV rows from ${r.tagName}")
                        } catch (e: Exception) {
                            status = SyncStatus.Error("Archive import stopped: ${e.message}")
                        }
                    }
                }) { Text("Download & Import") }
            },
            dismissButton = {
                TextButton(onClick = { showFullArchiveWarning = false }) { Text("Cancel") }
            }
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset Local Catalog?") },
            text = {
                Text("This clears synced schemes and NAV history and reloads the bundled 38-fund seed dataset. Your watchlist, compare list, and portfolio transactions are kept.")
            },
            confirmButton = {
                Button(onClick = {
                    showResetConfirm = false
                    scope.launch {
                        status = SyncStatus.Running("Reloading bundled seed...")
                        val rows = repository.resetToBundledSeed()
                        status = SyncStatus.Success("Reloaded bundled seed ($rows rows)")
                    }
                }) { Text("Reset") }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showSchemeHistoryPicker) {
        SchemePickerDialog(
            title = "Fetch Full History (MFapi.in)",
            schemes = allSchemes,
            onDismiss = { showSchemeHistoryPicker = false },
            onSelect = { scheme ->
                scope.launch {
                    status = SyncStatus.Running("Fetching full history for ${scheme.schemeName}...")
                    try {
                        val rows = repository.syncSchemeFullHistory(scheme.schemeCode)
                        status = SyncStatus.Success("Synced $rows historical NAVs for ${scheme.schemeName}")
                    } catch (e: Exception) {
                        status = SyncStatus.Error("MFapi sync failed: ${e.message}")
                    }
                }
            }
        )
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.ENGLISH, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.ENGLISH, "%.1f MB", mb)
        kb >= 1.0 -> String.format(Locale.ENGLISH, "%.1f KB", kb)
        else -> "$bytes B"
    }
}
