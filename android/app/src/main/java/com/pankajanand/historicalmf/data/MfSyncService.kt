package com.pankajanand.historicalmf.data

import com.pankajanand.historicalmf.domain.GitHubReleaseInfo
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.ParsedNavRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

class MfSyncService {

    companion object {
        const val GITHUB_OWNER = "pankajanand26"
        const val GITHUB_REPO = "historical-mf-data"
        const val LATEST_RELEASE_API = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
        const val RAW_CSV_BASE = "https://raw.githubusercontent.com/$GITHUB_OWNER/$GITHUB_REPO/master/data"
        const val AMFI_LIVE_URL = "https://www.amfiindia.com/spages/NAVAll.txt"
        const val MFAPI_BASE = "https://api.mfapi.in/mf"
    }

    suspend fun fetchLatestGitHubRelease(): GitHubReleaseInfo = withContext(Dispatchers.IO) {
        val conn = openConnection(LATEST_RELEASE_API)
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("GitHub API returned HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "unknown")
            val published = json.optString("published_at", "")
            val assets = json.optJSONArray("assets")
            var assetName = "funds.db.tar.gz"
            var assetSize = 0L
            var downloadUrl = ""
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    val name = a.optString("name", "")
                    if (name.endsWith(".tar.gz") || name.endsWith(".db")) {
                        assetName = name
                        assetSize = a.optLong("size", 0L)
                        downloadUrl = a.optString("browser_download_url", "")
                        break
                    }
                }
            }
            GitHubReleaseInfo(
                tagName = tag,
                publishedAt = published,
                assetName = assetName,
                assetSizeBytes = assetSize,
                downloadUrl = downloadUrl
            )
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Fetches a specific date's CSV from raw GitHub (`data/YYYY/MM/DD.csv`).
     * Returns null on 404 (e.g., weekends/market holidays).
     */
    suspend fun fetchDailyCsvFromGitHub(
        date: LocalDate,
        onBatch: (List<ParsedNavRecord>) -> Unit
    ): Int? = withContext(Dispatchers.IO) {
        val url = String.format(
            Locale.ENGLISH,
            "%s/%04d/%02d/%02d.csv",
            RAW_CSV_BASE,
            date.year,
            date.monthValue,
            date.dayOfMonth
        )
        val conn = openConnection(url)
        try {
            val code = conn.responseCode
            if (code == 404) return@withContext null
            if (code !in 200..299) {
                throw IllegalStateException("GitHub raw returned HTTP $code for $date")
            }
            conn.inputStream.use { stream ->
                AmfiCsvParser.parseStream(stream, onBatch)
            }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun fetchLiveAmfiNavAll(
        onBatch: (List<ParsedNavRecord>) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        val conn = openConnection(AMFI_LIVE_URL)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("AMFI returned HTTP $code")
            }
            conn.inputStream.use { stream ->
                AmfiCsvParser.parseStream(stream, onBatch)
            }
        } finally {
            conn.disconnect()
        }
    }

    data class SchemeFullHistoryResponse(
        val schemeName: String,
        val amc: String,
        val category: String,
        val points: List<NavPoint>
    )

    suspend fun fetchFullHistoryFromMfApi(schemeCode: Int): SchemeFullHistoryResponse = withContext(Dispatchers.IO) {
        val conn = openConnection("$MFAPI_BASE/$schemeCode")
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("MFapi returned HTTP $code for scheme $schemeCode")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val meta = json.optJSONObject("meta")
            val schemeName = meta?.optString("scheme_name", "").orEmpty()
            val amc = meta?.optString("fund_house", "").orEmpty()
            val category = meta?.optString("scheme_category", "").orEmpty()
            val data = json.optJSONArray("data")
            val fmt = DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.ENGLISH)
            val points = mutableListOf<NavPoint>()
            if (data != null) {
                for (i in 0 until data.length()) {
                    val item = data.getJSONObject(i)
                    val dateStr = item.optString("date", "")
                    val navStr = item.optString("nav", "")
                    val nav = navStr.toDoubleOrNull() ?: continue
                    if (nav <= 0.0) continue
                    try {
                        points.add(NavPoint(LocalDate.parse(dateStr, fmt), nav))
                    } catch (_: Exception) {
                    }
                }
            }
            SchemeFullHistoryResponse(
                schemeName = schemeName,
                amc = amc,
                category = category,
                points = points.sortedBy { it.date }
            )
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadAndExtractReleaseDb(
        downloadUrl: String,
        expectedBytes: Long,
        tempTarGzFile: File,
        extractedDbFile: File,
        isCancelled: () -> Boolean,
        onProgress: (String, Float?) -> Unit
    ) = withContext(Dispatchers.IO) {
        val conn = openConnection(downloadUrl, readTimeoutMs = 120_000)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Download failed with HTTP $code")
            }
            val totalBytes = if (conn.contentLengthLong > 0) conn.contentLengthLong else expectedBytes
            var downloaded = 0L
            val buf = ByteArray(64 * 1024)
            BufferedInputStream(conn.inputStream, 64 * 1024).use { input ->
                FileOutputStream(tempTarGzFile).use { output ->
                    while (true) {
                        if (isCancelled()) {
                            throw InterruptedException("Download cancelled")
                        }
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        downloaded += n
                        if (totalBytes > 0) {
                            val pct = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            val mbDone = downloaded / (1024.0 * 1024.0)
                            val mbTotal = totalBytes / (1024.0 * 1024.0)
                            onProgress(
                                String.format(Locale.ENGLISH, "Downloading %.1f / %.1f MB...", mbDone, mbTotal),
                                pct * 0.7f
                            )
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }

        if (isCancelled()) throw InterruptedException("Cancelled")
        onProgress("Extracting funds.db...", 0.75f)
        val ok = tempTarGzFile.inputStream().use { input ->
            AmfiCsvParser.extractDbFromTarGz(input, extractedDbFile) { bytes ->
                if (isCancelled()) throw InterruptedException("Cancelled")
                val mb = bytes / (1024.0 * 1024.0)
                onProgress(String.format(Locale.ENGLISH, "Extracted %.1f MB...", mb), 0.85f)
            }
        }
        tempTarGzFile.delete()
        if (!ok) {
            throw IllegalStateException("No SQLite .db file found inside archive")
        }
    }

    private fun openConnection(urlStr: String, readTimeoutMs: Int = 30_000): HttpURLConnection {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15_000
        conn.readTimeout = readTimeoutMs
        conn.setRequestProperty("User-Agent", "HistoricalMFExplorer-Android/1.0")
        return conn
    }
}
