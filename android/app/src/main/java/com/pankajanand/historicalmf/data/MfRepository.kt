package com.pankajanand.historicalmf.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.StatFs
import com.pankajanand.historicalmf.domain.DbStats
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.GitHubReleaseInfo
import com.pankajanand.historicalmf.domain.MarketSnapshot
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.PortfolioMath
import com.pankajanand.historicalmf.domain.PortfolioSummary
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SchemeFilter
import com.pankajanand.historicalmf.domain.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Cleans target/sibling plan histories with the shared NAV policy and applies the Direct/Regular
 * comparison minimum of two usable points; returns null when neither plan qualifies.
 */
internal fun cleanDirectRegularHistories(
    targetHistory: List<NavPoint>,
    siblingHistory: List<NavPoint>
): Pair<List<NavPoint>, List<NavPoint>>? {
    val target = FinanceMath.cleanPositiveNavByDate(targetHistory)
    val sibling = FinanceMath.cleanPositiveNavByDate(siblingHistory)
    if (target.size < 2 && sibling.size < 2) return null
    return target to sibling
}

class MfRepository(private val context: Context) {

    val dbHelper = MfDatabaseHelper(context)
    val syncService = MfSyncService()

    private val transactionRepository = PortfolioTransactionRepository(
        dbHelper,
        optionTypeForScheme = { code -> dbHelper.getSchemeByCode(code)?.optionType }
    ) { notifyChanged() }

    private val _dataVersion = MutableStateFlow(0L)
    val dataVersion: StateFlow<Long> = _dataVersion.asStateFlow()

    private val _themeMode = MutableStateFlow(ThemeMode.LIGHT)
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _riskFreeRate = MutableStateFlow(6.5)
    val riskFreeRate: StateFlow<Double> = _riskFreeRate.asStateFlow()

    @Volatile
    private var cachedCatalogForSearch: List<Scheme>? = null
    @Volatile
    private var cachedFilterKey: String = ""
    @Volatile
    private var cachedFuzzyResults: List<Scheme> = emptyList()

    private val peerCache = PeerDataCache()

    private fun notifyChanged() {
        cachedCatalogForSearch = null
        cachedFilterKey = ""
        cachedFuzzyResults = emptyList()
        peerCache.invalidate()
        _dataVersion.update { it + 1L }
    }

    suspend fun loadThemePreference() = withContext(Dispatchers.IO) {
        _themeMode.value = ThemeMode.fromKey(dbHelper.getMeta(MfDatabaseHelper.META_THEME_MODE))
        _riskFreeRate.value = dbHelper.getMeta(MfDatabaseHelper.META_RISK_FREE_RATE)?.toDoubleOrNull()?.coerceIn(0.0, 15.0) ?: 6.5
    }

    suspend fun setRiskFreeRate(ratePercent: Double) = withContext(Dispatchers.IO) {
        val safe = ratePercent.coerceIn(0.0, 15.0)
        dbHelper.setMeta(MfDatabaseHelper.META_RISK_FREE_RATE, safe.toString())
        _riskFreeRate.value = safe
    }

    suspend fun setThemeMode(mode: ThemeMode) = withContext(Dispatchers.IO) {
        dbHelper.setMeta(MfDatabaseHelper.META_THEME_MODE, mode.key)
        _themeMode.value = mode
    }

    /**
     * Loads the bundled historical seed (40 popular funds, 2006–2026) AND the full AMFI catalog
     * (9,240+ active scheme plans across 56 AMCs). Safe for upgrading earlier versions
     * without losing watchlist, compare list, or portfolio transactions.
     */
    suspend fun ensureSeedLoaded() = withContext(Dispatchers.IO) {
        loadThemePreference()
        ensureSeedCatalogLoaded(
            backend = object : SeedCatalogBackend {
                override fun isSeeded(): Boolean = dbHelper.isSeeded()
                override fun getMeta(key: String): String? = dbHelper.getMeta(key)
                override fun setMeta(key: String, value: String) = dbHelper.setMeta(key, value)
                override fun loadSeedCsv(): Int = loadAssetCsv("seed_nav.csv")
                override fun loadCatalogCsv(): Int = loadAssetCsv("catalog_latest.csv")
                override fun refreshLatestNavForAllSchemes() = dbHelper.refreshLatestNavForAllSchemes()
                override fun pruneNonGrowthCompareEntries() = dbHelper.pruneNonGrowthCompareEntries()
                override fun notifyChanged() = this@MfRepository.notifyChanged()
            },
            nowTimestamp = ::nowTimestamp
        )
    }

    private fun loadAssetCsv(assetName: String): Int {
        var count = 0
        context.assets.open(assetName).use { input ->
            count = AmfiCsvParser.parseStream(
                inputStream = input,
                onBatch = { batch -> dbHelper.upsertRecords(batch) },
                batchSize = 2000
            )
        }
        return count
    }

    suspend fun resetToBundledSeed(): Int = withContext(Dispatchers.IO) {
        dbHelper.clearCatalogAndNav()
        val seedCount = loadAssetCsv("seed_nav.csv")
        val catCount = loadAssetCsv("catalog_latest.csv")
        dbHelper.refreshLatestNavForAllSchemes()
        dbHelper.setMeta(MfDatabaseHelper.META_SEED_LOADED, "true")
        dbHelper.setMeta(MfDatabaseHelper.META_FULL_CATALOG_LOADED, "true")
        dbHelper.setMeta(MfDatabaseHelper.META_OPTION_TYPES_FIXED, "true")
        dbHelper.setMeta(MfDatabaseHelper.META_OPTION_TYPES_FIXED_V3, "true")
        dbHelper.setMeta(MfDatabaseHelper.META_DATA_SOURCE, "Bundled AMFI Catalog (9,240+ funds, 2006–2026 seed)")
        dbHelper.setMeta(MfDatabaseHelper.META_LAST_SYNC, nowTimestamp())
        notifyChanged()
        seedCount + catCount
    }

    private fun getOrComputeFuzzyMatches(filter: SchemeFilter): List<Scheme> {
        val key = "${filter.query.trim().lowercase()}|${filter.plan}|${filter.optionType}|${filter.sebiGroup?.name ?: "ALL"}|${filter.category}|${filter.amc}|${filter.sort.name}|${filter.minNavPoints ?: "ALL"}|${filter.sortByNavPointsDesc}"
        if (key == cachedFilterKey && cachedCatalogForSearch != null) {
            return cachedFuzzyResults
        }
        val catalog = cachedCatalogForSearch ?: dbHelper.searchSchemes(SchemeFilter(), limit = 50_000, offset = 0).also {
            cachedCatalogForSearch = it
        }
        val minPoints = filter.minNavPoints
        val navCounts = if (minPoints != null || filter.sortByNavPointsDesc) {
            dbHelper.getNavCountsByScheme()
        } else {
            emptyMap()
        }
        // Mirror the SQL category predicate (raw-category IN list), including blank
        // categories, instead of comparing classified short names.
        val matchedCategories: Set<String>? =
            if (filter.sebiGroup != null || filter.category != "All") {
                com.pankajanand.historicalmf.domain.SebiCategories.matchingRawCategories(
                    allRawCategories = dbHelper.getDistinctCategories(),
                    sebiCategoryName = filter.category,
                    sebiGroup = filter.sebiGroup
                ).toSet()
            } else {
                null
            }
        val ranked = filterFuzzyCatalog(
            catalog = catalog,
            filter = filter,
            navCounts = navCounts,
            matchedCategories = matchedCategories
        )
        cachedFilterKey = key
        cachedFuzzyResults = ranked
        return ranked
    }

    suspend fun countSchemes(filter: SchemeFilter): Int = withContext(Dispatchers.IO) {
        if (filter.query.isBlank()) {
            dbHelper.countSchemes(filter)
        } else {
            getOrComputeFuzzyMatches(filter).size
        }
    }

    suspend fun searchSchemes(filter: SchemeFilter, limit: Int = 100, offset: Int = 0): List<Scheme> =
        withContext(Dispatchers.IO) {
            if (filter.query.isBlank()) {
                dbHelper.searchSchemes(filter, limit, offset)
            } else {
                val all = getOrComputeFuzzyMatches(filter)
                if (offset >= all.size) emptyList()
                else all.subList(offset, minOf(offset + limit, all.size))
            }
        }

    suspend fun getTopMovers(gainers: Boolean, limit: Int = 5): List<Scheme> =
        withContext(Dispatchers.IO) { dbHelper.getTopMovers(gainers, limit) }

    suspend fun getMarketSnapshot(): MarketSnapshot =
        withContext(Dispatchers.IO) { dbHelper.getMarketSnapshot() }

    suspend fun getSchemeByCode(schemeCode: Int): Scheme? =
        withContext(Dispatchers.IO) { dbHelper.getSchemeByCode(schemeCode) }

    /**
     * Stored history cleaned with the shared NAV policy (positive finite NAVs only, sorted,
     * last-in-input wins per date), so legacy/corrupt rows never reach analytics or charts.
     * Cleaning is idempotent, so callers that clean again are unaffected.
     */
    suspend fun getNavHistory(schemeCode: Int): List<NavPoint> =
        withContext(Dispatchers.IO) {
            FinanceMath.cleanPositiveNavByDate(dbHelper.getNavHistory(schemeCode))
        }

    /**
     * Automatically finds the opposite plan variant (Direct <-> Regular) for the same fund
     * and computes 1Y/3Y/5Y return gaps plus 5Y ₹1L lumpsum and ₹10k/mo SIP wealth impact.
     *
     * Returns null for non-Growth plans: IDCW/Bonus NAV price returns omit distributions or
     * bonus units, so the apparent Direct/Regular cost gap would be distorted.
     */
    suspend fun getDirectRegularComparison(
        scheme: Scheme,
        schemeHistory: List<NavPoint>
    ): com.pankajanand.historicalmf.domain.DirectRegularComparison? = withContext(Dispatchers.IO) {
        if (!scheme.supportsTotalReturnAnalytics) return@withContext null
        val targetPlan = when (scheme.plan) {
            "Direct" -> "Regular"
            "Regular" -> "Direct"
            else -> return@withContext null
        }
        val candidates = dbHelper.getSchemesInCategoryAndOption(
            amc = scheme.amc.ifBlank { null },
            category = scheme.category,
            optionType = scheme.optionType,
            planFilter = targetPlan,
            limit = 150
        )
        if (candidates.isEmpty()) return@withContext null

        val baseNorm = stripPlanAndOptionTokens(scheme.schemeName)
        if (baseNorm.isBlank()) return@withContext null

        val match = candidates.firstOrNull { c ->
            stripPlanAndOptionTokens(c.schemeName) == baseNorm
        } ?: candidates
            .map { c -> c to com.pankajanand.historicalmf.domain.FuzzySearch.damerauLevenshtein(baseNorm, stripPlanAndOptionTokens(c.schemeName), 3) }
            .filter { it.second <= 3 }
            .minByOrNull { it.second }
            ?.first
            ?: return@withContext null

        val prepared = cleanDirectRegularHistories(
            targetHistory = schemeHistory,
            siblingHistory = dbHelper.getNavHistory(match.schemeCode)
        ) ?: return@withContext null
        val targetHist = prepared.first
        val siblingHist = prepared.second

        val isViewingDirect = scheme.plan == "Direct"
        val directScheme = if (isViewingDirect) scheme else match
        val directHist = if (isViewingDirect) targetHist else siblingHist
        val regularScheme = if (isViewingDirect) match else scheme
        val regularHist = if (isViewingDirect) siblingHist else targetHist

        FinanceMath.calculateDirectRegularComparison(
            directScheme = directScheme,
            directHistory = directHist,
            regularScheme = regularScheme,
            regularHistory = regularHist,
            isViewingDirect = isViewingDirect
        )
    }

    private fun stripPlanAndOptionTokens(name: String): String {
        val stopWords = setOf(
            "direct", "regular", "plan", "growth", "option", "opt",
            "idcw", "dividend", "payout", "reinvestment", "reinv", "institutional"
        )
        return com.pankajanand.historicalmf.domain.FuzzySearch.normalize(name)
            .split(' ')
            .filter { it.isNotEmpty() && it !in stopWords }
            .joinToString(" ")
    }

    /**
     * Computes peer ranking (1Y / 3Y / 5Y rank & Top X%) and returns peer histories
     * for drawing the Category Average overlay curve on the NAV chart.
     *
     * Restricted to Growth plans: ranking IDCW/Bonus NAV price returns would compare
     * NAVs depressed by payouts/bonus units rather than investor total returns.
     */
    suspend fun getCategoryPeersAnalytics(
        scheme: Scheme,
        schemeHistory: List<NavPoint>
    ): Pair<com.pankajanand.historicalmf.domain.CategoryPeerRanking?, List<List<NavPoint>>> = withContext(Dispatchers.IO) {
        if (!scheme.supportsTotalReturnAnalytics) return@withContext (null to emptyList())
        val cleanedSchemeHistory = FinanceMath.cleanPositiveNavByDate(schemeHistory)
        if (scheme.category.isBlank() || cleanedSchemeHistory.size < 2) return@withContext (null to emptyList())
        val sebiInfo = com.pankajanand.historicalmf.domain.SebiCategories.classify(scheme.category)
        val peerGroup = com.pankajanand.historicalmf.domain.SebiCategories.peerGroupFor(
            rawCategory = scheme.category,
            schemeName = scheme.schemeName,
            amc = scheme.amc
        )
        val matchedRaw = com.pankajanand.historicalmf.domain.SebiCategories.matchingRawCategories(
            allRawCategories = dbHelper.getDistinctCategories(),
            sebiCategoryName = sebiInfo.name,
            sebiGroup = sebiInfo.group
        )
        val categoryPeers = dbHelper.getSchemesWithMinHistoryInCategories(
            rawCategories = matchedRaw.ifEmpty { listOf(scheme.category) },
            optionType = scheme.optionType,
            plan = scheme.plan,
            minPoints = 5
        )
        val groupPeers = categoryPeers.filter { p ->
            com.pankajanand.historicalmf.domain.SebiCategories.peerGroupFor(
                rawCategory = p.category,
                schemeName = p.schemeName,
                amc = p.amc
            ).key == peerGroup.key
        }
        val peers = groupPeers.filter { it.schemeCode != scheme.schemeCode }
        if (peers.isEmpty()) return@withContext (null to emptyList())

        // Include the target when present so the group cache is target-independent and can
        // be reused when another fund in the same peer group is opened.
        val allGroupSchemeCodes = groupPeers.map { it.schemeCode }
        val peerSchemeCodes = peers.map { it.schemeCode }
        val rawCategoriesKey = matchedRaw.ifEmpty { listOf(scheme.category) }.joinToString("\u0001")
        val groupKey = PeerGroupCacheKey(
            peerGroupKey = peerGroup.key,
            rawCategoriesKey = rawCategoriesKey,
            optionType = scheme.optionType,
            plan = scheme.plan
        )
        val cacheVersion = _dataVersion.value
        // Peers are fetched in batched SQL queries: month-end-only histories for the overlay,
        // and sparse endpoint/baseline windows for ranking, avoiding per-peer full daily loads.
        // Results are cached per dataVersion/peer group so revisiting the screen or another fund
        // in the same peer group avoids rescanning nav_data.
        val monthEndHistories = peerCache.monthEndHistories(cacheVersion, groupKey) ?: run {
            val loaded = dbHelper.getMonthEndNavHistories(allGroupSchemeCodes)
            peerCache.putMonthEndHistories(cacheVersion, groupKey, loaded)
            loaded
        }
        val peerHistories = peerSchemeCodes.mapNotNull { code ->
            monthEndHistories[code]?.takeIf { it.isNotEmpty() }
        }
        if (peerHistories.isEmpty()) return@withContext (null to emptyList())

        // cleanedSchemeHistory.size >= 2 is guaranteed by the gate above.
        val commonEndDate = cleanedSchemeHistory.last().date
        val returnKey = PeerReturnCacheKey(groupKey, commonEndDate)
        val peerReturnMap = peerCache.peerReturnHistories(cacheVersion, returnKey) ?: run {
            val loaded = dbHelper.getNavHistoriesForPeerReturns(allGroupSchemeCodes, commonEndDate)
            peerCache.putPeerReturnHistories(cacheVersion, returnKey, loaded)
            loaded
        }
        val peerReturnHistories = peerSchemeCodes.mapNotNull { code ->
            peerReturnMap[code]?.takeIf { it.isNotEmpty() }
        }
        val stats = FinanceMath.computeCategoryPeerStats(cleanedSchemeHistory, peerReturnHistories)
            ?: return@withContext (null to emptyList())
        if (stats.totalPeers < 2) return@withContext (null to peerHistories)

        val ranking = com.pankajanand.historicalmf.domain.CategoryPeerRanking(
            categoryLabel = peerGroup.label,
            optionType = "${scheme.plan} · ${scheme.optionType}",
            totalPeers = stats.totalPeers,
            rank1Y = stats.rank1Y,
            total1Y = stats.total1Y,
            topPercent1Y = stats.topPercent1Y,
            rank3Y = stats.rank3Y,
            total3Y = stats.total3Y,
            topPercent3Y = stats.topPercent3Y,
            rank5Y = stats.rank5Y,
            total5Y = stats.total5Y,
            topPercent5Y = stats.topPercent5Y,
            categoryAvg1Y = stats.categoryAvg1Y,
            categoryAvg3Y = stats.categoryAvg3Y,
            categoryAvg5Y = stats.categoryAvg5Y
        )
        ranking to peerHistories
    }

    suspend fun getNavCountsByScheme(): Map<Int, Int> =
        withContext(Dispatchers.IO) { dbHelper.getNavCountsByScheme() }

    suspend fun getDistinctSebiCategories(): List<com.pankajanand.historicalmf.domain.SebiCategoryInfo> =
        withContext(Dispatchers.IO) {
            val raw = dbHelper.getDistinctCategories()
            val groupOrder = com.pankajanand.historicalmf.domain.SebiCategories.preferredGroupOrder
            raw.map { com.pankajanand.historicalmf.domain.SebiCategories.classify(it) }
                .distinctBy { it.group to it.name }
                .sortedWith(compareBy({ groupOrder.indexOf(it.group).let { i -> if (i < 0) 99 else i } }, { it.name }))
        }

    suspend fun getNavOnOrAfterDate(schemeCode: Int, date: LocalDate): Pair<LocalDate, Double>? =
        withContext(Dispatchers.IO) { dbHelper.getNavOnOrAfterDate(schemeCode, date) }

    suspend fun getDistinctCategories(): List<String> =
        withContext(Dispatchers.IO) { dbHelper.getDistinctCategories() }

    suspend fun getDistinctAmcs(): List<String> =
        withContext(Dispatchers.IO) { dbHelper.getDistinctAmcs() }

    suspend fun getWatchlistSchemes(): List<Scheme> =
        withContext(Dispatchers.IO) { dbHelper.getWatchlistSchemes() }

    suspend fun toggleWatchlist(schemeCode: Int): Boolean = withContext(Dispatchers.IO) {
        val result = dbHelper.toggleWatchlist(schemeCode)
        notifyChanged()
        result
    }

    suspend fun getCompareSchemes(): List<Scheme> =
        withContext(Dispatchers.IO) { dbHelper.getCompareSchemes() }

    /**
     * Toggles [schemeCode] in the compare list. Adding a non-Growth plan is rejected with
     * a user-facing reason because NAV price returns exclude IDCW/Bonus distributions;
     * existing (legacy) entries can still be removed.
     */
    suspend fun toggleCompare(schemeCode: Int): Pair<Boolean, String?> = withContext(Dispatchers.IO) {
        val scheme = dbHelper.getSchemeByCode(schemeCode)
        if (scheme == null) return@withContext false to "Scheme not found."
        if (!scheme.isCompared && !scheme.supportsTotalReturnAnalytics) {
            val label = scheme.optionType.ifBlank { "IDCW/Bonus" }
            return@withContext false to "Compare analytics are available for Growth plans only. $label NAV price returns exclude distributions and bonus units."
        }
        val res = dbHelper.toggleCompare(schemeCode)
        // Only refresh on an actual change; cap rejections (err != null) changed nothing.
        if (res.second == null) notifyChanged()
        res
    }

    suspend fun clearCompareList() = withContext(Dispatchers.IO) {
        dbHelper.clearCompareList()
        notifyChanged()
    }

    suspend fun getAllTransactions(): List<PortfolioTransaction> =
        transactionRepository.getAllTransactions()

    /**
     * Saves [tx], returning a user-facing error message for invalid input or null on success.
     * Unexpected persistence failures are thrown.
     */
    suspend fun tryAddTransaction(tx: PortfolioTransaction): String? =
        transactionRepository.tryAddTransaction(tx)

    /** Deletes a transaction; returns later SELLs of the scheme it leaves without enough units. */
    suspend fun deleteTransaction(id: Long): List<PortfolioTransaction> =
        transactionRepository.deleteTransaction(id)

    suspend fun getDbStats(): DbStats =
        withContext(Dispatchers.IO) { dbHelper.getDbStats() }

    suspend fun checkLatestGitHubRelease(): GitHubReleaseInfo =
        syncService.fetchLatestGitHubRelease()

    suspend fun syncLatestDayFromGitHub(onProgress: (String) -> Unit): Pair<LocalDate, Int> =
        withContext(Dispatchers.IO) {
            val today = LocalDate.now()
            val affectedSchemes = HashSet<Int>()
            for (daysBack in 0..7) {
                val target = today.minusDays(daysBack.toLong())
                onProgress("Checking $target on GitHub...")
                val count = syncService.fetchDailyCsvFromGitHub(target) { batch ->
                    batch.forEach { affectedSchemes.add(it.schemeCode) }
                    dbHelper.upsertRecords(batch)
                }
                if (count != null && count > 0) {
                    onProgress("Updating latest NAV index...")
                    dbHelper.refreshLatestNavForSchemes(affectedSchemes)
                    dbHelper.setMeta(MfDatabaseHelper.META_LAST_SYNC, nowTimestamp())
                    dbHelper.setMeta(MfDatabaseHelper.META_DATA_SOURCE, "GitHub Daily CSV ($target)")
                    notifyChanged()
                    return@withContext target to count
                }
            }
            throw IllegalStateException("No daily CSV found in the last 7 days on GitHub.")
        }

    suspend fun syncRecentDaysFromGitHub(
        days: Int,
        onProgress: (String, Float) -> Unit
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val today = LocalDate.now()
        val affectedSchemes = HashSet<Int>()
        var filesSynced = 0
        var rowsSynced = 0
        for (i in 0 until days) {
            val target = today.minusDays(i.toLong())
            onProgress("Fetching $target (${i + 1}/$days)...", (i + 1).toFloat() / days.toFloat())
            val count = try {
                syncService.fetchDailyCsvFromGitHub(target) { batch ->
                    batch.forEach { affectedSchemes.add(it.schemeCode) }
                    dbHelper.upsertRecords(batch)
                }
            } catch (_: Exception) {
                null
            }
            if (count != null && count > 0) {
                filesSynced++
                rowsSynced += count
            }
        }
        onProgress("Updating latest NAV cache...", 1f)
        dbHelper.refreshLatestNavForSchemes(affectedSchemes)
        dbHelper.setMeta(MfDatabaseHelper.META_LAST_SYNC, nowTimestamp())
        dbHelper.setMeta(MfDatabaseHelper.META_DATA_SOURCE, "GitHub CSV Backfill ($filesSynced days)")
        notifyChanged()
        filesSynced to rowsSynced
    }

    suspend fun syncLiveAmfi(onProgress: (String) -> Unit): Int = withContext(Dispatchers.IO) {
        onProgress("Downloading AMFI NAVAll.txt...")
        val affectedSchemes = HashSet<Int>()
        val count = syncService.fetchLiveAmfiNavAll { batch ->
            batch.forEach { affectedSchemes.add(it.schemeCode) }
            dbHelper.upsertRecords(batch)
        }
        onProgress("Updating latest NAV index...")
        dbHelper.refreshLatestNavForSchemes(affectedSchemes)
        dbHelper.setMeta(MfDatabaseHelper.META_LAST_SYNC, nowTimestamp())
        dbHelper.setMeta(MfDatabaseHelper.META_DATA_SOURCE, "Live AMFI NAVAll.txt")
        notifyChanged()
        count
    }

    suspend fun downloadAndImportFullRelease(
        release: GitHubReleaseInfo,
        isCancelled: () -> Boolean,
        onProgress: (String, Float?) -> Unit
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val tempDir = File(context.cacheDir, "mf_import").apply { mkdirs() }
        val tarGz = File(tempDir, "funds.db.tar.gz")
        val extracted = File(tempDir, "funds.db")
        try {
            syncService.downloadAndExtractReleaseDb(
                downloadUrl = release.downloadUrl,
                expectedBytes = release.assetSizeBytes,
                tempTarGzFile = tarGz,
                extractedDbFile = extracted,
                isCancelled = isCancelled,
                onProgress = onProgress
            )
            onProgress("Merging funds.db into local storage...", 0.9f)
            val result = dbHelper.importFromExternalFundsDb(extracted) { msg ->
                onProgress(msg, 0.95f)
            }
            dbHelper.setMeta(MfDatabaseHelper.META_LAST_SYNC, nowTimestamp())
            dbHelper.setMeta(MfDatabaseHelper.META_DATA_SOURCE, "GitHub Release ${release.tagName}")
            notifyChanged()
            result
        } finally {
            tarGz.delete()
            extracted.delete()
        }
    }

    suspend fun importLocalUri(uri: Uri, displayName: String, onProgress: (String) -> Unit): String =
        withContext(Dispatchers.IO) {
            val lower = displayName.lowercase()
            val tempDir = File(context.cacheDir, "mf_import").apply { mkdirs() }
            when {
                lower.endsWith(".csv") || lower.endsWith(".txt") -> {
                    onProgress("Parsing $displayName...")
                    val affected = HashSet<Int>()
                    val count = context.contentResolver.openInputStream(uri)?.use { stream ->
                        AmfiCsvParser.parseStream(stream, { batch ->
                            batch.forEach { affected.add(it.schemeCode) }
                            dbHelper.upsertRecords(batch)
                        })
                    } ?: throw IllegalStateException("Could not open selected file")
                    dbHelper.refreshLatestNavForSchemes(affected)
                    dbHelper.setMeta(MfDatabaseHelper.META_LAST_SYNC, nowTimestamp())
                    dbHelper.setMeta(MfDatabaseHelper.META_DATA_SOURCE, "Imported CSV ($displayName)")
                    notifyChanged()
                    "Imported $count NAV records from $displayName"
                }
                lower.endsWith(".gz") || lower.endsWith(".tgz") -> {
                    val extracted = File(tempDir, "local_funds.db")
                    try {
                        onProgress("Extracting $displayName...")
                        val ok = context.contentResolver.openInputStream(uri)?.use { stream ->
                            AmfiCsvParser.extractDbFromTarGz(stream, extracted)
                        } ?: false
                        if (!ok) throw IllegalStateException("No .db file found in archive")
                        val (s, n) = dbHelper.importFromExternalFundsDb(extracted, onProgress)
                        dbHelper.setMeta(MfDatabaseHelper.META_LAST_SYNC, nowTimestamp())
                        dbHelper.setMeta(MfDatabaseHelper.META_DATA_SOURCE, "Imported Archive ($displayName)")
                        notifyChanged()
                        "Imported $s schemes and $n NAV rows"
                    } finally {
                        extracted.delete()
                    }
                }
                lower.endsWith(".db") || lower.endsWith(".sqlite") -> {
                    val localCopy = File(tempDir, "local_import.db")
                    try {
                        onProgress("Copying $displayName...")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(localCopy).use { output -> input.copyTo(output) }
                        } ?: throw IllegalStateException("Could not open selected file")
                        val (s, n) = dbHelper.importFromExternalFundsDb(localCopy, onProgress)
                        dbHelper.setMeta(MfDatabaseHelper.META_LAST_SYNC, nowTimestamp())
                        dbHelper.setMeta(MfDatabaseHelper.META_DATA_SOURCE, "Imported DB ($displayName)")
                        notifyChanged()
                        "Imported $s schemes and $n NAV rows"
                    } finally {
                        localCopy.delete()
                    }
                }
                else -> throw IllegalArgumentException("Unsupported file type: $displayName. Choose a .csv, .txt, .db, or .tar.gz file.")
            }
        }

    suspend fun computePortfolioSummary(): PortfolioSummary = withContext(Dispatchers.IO) {
        buildPortfolioSummary(
            // Canonicalized ledger reads keep the summary on the same (units, nav) basis
            // as validation, export and display.
            transactions = transactionRepository.getAllTransactions(),
            schemeForCode = dbHelper::getSchemeByCode
        )
    }

    fun exportTransactionsCsv(txs: List<PortfolioTransaction>): String {
        val sb = StringBuilder()
        sb.appendLine("id,scheme_code,scheme_name,type,date,amount_inr,nav,units,notes")
        for (t in txs) {
            val safeName = t.schemeName.replace("\"", "\"\"")
            val safeNotes = t.notes.replace("\"", "\"\"")
            val amount = PortfolioMath.canonicalTradeAmount(t)
            sb.appendLine(
                "${t.id},${t.schemeCode},\"$safeName\",${t.txType.name},${t.date},$amount,${t.nav},${t.units},\"$safeNotes\""
            )
        }
        return sb.toString()
    }

    fun getAvailableStorageBytes(): Long {
        return try {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes
        } catch (_: Exception) {
            0L
        }
    }

    fun isOnWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun nowTimestamp(): String =
        LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm"))
}
