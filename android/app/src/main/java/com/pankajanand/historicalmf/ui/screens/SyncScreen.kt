package com.pankajanand.historicalmf.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import com.pankajanand.historicalmf.domain.SyncStatus
import com.pankajanand.historicalmf.ui.components.CleanCard
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossColor
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncScreen(
    repository: MfRepository,
    onBack: (() -> Unit)? = null,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dataVersion by repository.dataVersion.collectAsState()

    var stats by remember { mutableStateOf(DbStats()) }
    var freeBytes by remember { mutableLongStateOf(0L) }
    var releaseInfo by remember { mutableStateOf<GitHubReleaseInfo?>(null) }
    var status by remember { mutableStateOf<SyncStatus>(SyncStatus.Idle) }
    var wifiOnly by remember { mutableStateOf(true) }
    var showFullArchiveWarning by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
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
        freeBytes = repository.getAvailableStorageBytes()
    }

    // Automatically check latest GitHub Release asset on screen open
    LaunchedEffect(Unit) {
        if (releaseInfo == null) {
            try {
                releaseInfo = repository.checkLatestGitHubRelease()
            } catch (_: Exception) {
            }
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                    title = { Text("Data Sync", style = MaterialTheme.typography.titleLarge) },
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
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
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Active status banner
            when (val s = status) {
                is SyncStatus.Running -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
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
                    CleanCard {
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
                    CleanCard {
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

            // PRIMARY: GitHub Release Asset (funds.db.tar.gz)
            CleanCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("GitHub Release Database (Primary)", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "Downloads funds.db.tar.gz directly from pankajanand26/historical-mf-data Releases for complete historical NAV data across all mutual funds.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    releaseInfo?.let { r ->
                        StatRow("Latest Data Release", r.tagName)
                        StatRow("Published", r.publishedAt.take(10))
                        StatRow("Archive Asset", "${r.assetName} (${formatBytes(r.assetSizeBytes)})")
                        StatRow("Available Free Storage", formatBytes(freeBytes))
                    } ?: Text(
                        "Tap Check Release to inspect the latest funds.db.tar.gz asset.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Require Wi-Fi for release download", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = !isBusy,
                            onClick = {
                                scope.launch {
                                    status = SyncStatus.Running("Checking latest GitHub data release...")
                                    try {
                                        val info = repository.checkLatestGitHubRelease()
                                        releaseInfo = info
                                        status = SyncStatus.Success("Latest release: ${info.tagName} (${formatBytes(info.assetSizeBytes)})")
                                    } catch (e: Exception) {
                                        status = SyncStatus.Error("Release check failed: ${e.message}")
                                    }
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("Check Release") }
                        Button(
                            enabled = !isBusy && releaseInfo?.downloadUrl?.isNotBlank() == true,
                            onClick = {
                                if (wifiOnly && !repository.isOnWifi()) {
                                    status = SyncStatus.Error("Connect to Wi-Fi or turn off the Wi-Fi-only toggle before downloading funds.db.tar.gz.")
                                } else {
                                    showFullArchiveWarning = true
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("Download & Import") }
                    }
                }
            }

            // Local DB stats card
            CleanCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                    StatRow("Source", stats.dataSource)
                }
            }

            // Lightweight Daily GitHub CSV Updates
            CleanCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CloudSync, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Quick Daily Update (GitHub Repo CSV)", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "Updates the latest NAVs for all active schemes using daily CSV files (~820 KB each) from the GitHub repository.",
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
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sync Latest Day CSV")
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
                            shape = RoundedCornerShape(10.dp),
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
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("Last 30 Days") }
                    }
                }
            }

            // Local file import & reset
            CleanCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Local Import & Maintenance", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(
                        enabled = !isBusy,
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import Local .db / .tar.gz / .csv")
                    }
                    OutlinedButton(
                        enabled = !isBusy,
                        onClick = { showResetConfirm = true },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Reset Catalog to Bundled 9,240+ Funds")
                    }
                }
            }
        }
    }

    if (showFullArchiveWarning && releaseInfo != null) {
        val r = releaseInfo!!
        AlertDialog(
            onDismissRequest = { showFullArchiveWarning = false },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Download GitHub Release Archive") },
            text = {
                Text(
                    "Release ${r.tagName} (${r.assetName}) is ${formatBytes(r.assetSizeBytes)} compressed and expands larger on disk.\n\nAvailable storage: ${formatBytes(freeBytes)}\n\nKeep the app open while downloading and importing."
                )
            },
            confirmButton = {
                Button(onClick = {
                    showFullArchiveWarning = false
                    scope.launch {
                        cancelFlag.set(false)
                        status = SyncStatus.Running("Starting download of ${r.assetName}...", 0f)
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
                Text("This reloads the bundled 9,240+ active 2026 mutual fund catalog and the 2006–2026 historical seed (40 popular funds). Your watchlist, compare list, and portfolio transactions are kept.")
            },
            confirmButton = {
                Button(onClick = {
                    showResetConfirm = false
                    scope.launch {
                        status = SyncStatus.Running("Reloading bundled catalog...")
                        val rows = repository.resetToBundledSeed()
                        status = SyncStatus.Success("Reloaded bundled catalog ($rows NAV rows)")
                    }
                }) { Text("Reset") }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("Cancel") }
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
        HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant)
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
