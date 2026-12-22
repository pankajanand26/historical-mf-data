package com.pankajanand.historicalmf.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.StatFs
import com.pankajanand.historicalmf.domain.AllocationSlice
import com.pankajanand.historicalmf.domain.CashFlow
import com.pankajanand.historicalmf.domain.DbStats
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.GitHubReleaseInfo
import com.pankajanand.historicalmf.domain.HoldingSummary
import com.pankajanand.historicalmf.domain.MarketSnapshot
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.PortfolioSummary
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SchemeFilter
import com.pankajanand.historicalmf.domain.ThemeMode
import com.pankajanand.historicalmf.domain.TxType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class MfRepository(private val context: Context) {

    val dbHelper = MfDatabaseHelper(context)
    val syncService = MfSyncService()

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

    private fun notifyChanged() {
        cachedCatalogForSearch = null
        cachedFilterKey = ""
        cachedFuzzyResults = emptyList()
        _dataVersion.value = _dataVersion.value + 1L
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
        val needsSeed = !dbHelper.isSeeded()
        val needsFullCatalog = dbHelper.getMeta(MfDatabaseHelper.META_FULL_CATALOG_LOADED) != "true"
        if (needsSeed || needsFullCatalog) {
            loadAssetCsv("seed_nav.csv")
            dbHelper.setMeta(MfDatabaseHelper.META_SEED_LOADED, "true")
            loadAssetCsv("catalog_latest.csv")
            dbHelper.setMeta(MfDatabaseHelper.META_FULL_CATALOG_LOADED, "true")
            dbHelper.refreshLatestNavForAllSchemes()
            dbHelper.setMeta(MfDatabaseHelper.META_DATA_SOURCE, "Bundled AMFI Catalog (9,240+ funds, 2006–2026 seed) — Sync GitHub Release for all history")
            dbHelper.setMeta(MfDatabaseHelper.META_LAST_SYNC, nowTimestamp())
            notifyChanged()
        }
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
        dbHelper.setMeta(MfDatabaseHelper.META_DATA_SOURCE, "Bundled AMFI Catalog (9,240+ funds, 2006–2026 seed)")
        dbHelper.setMeta(MfDatabaseHelper.META_LAST_SYNC, nowTimestamp())
        notifyChanged()
        seedCount + catCount
    }

    private fun getOrComputeFuzzyMatches(filter: SchemeFilter): List<Scheme> {
        val key = "${filter.query.trim().lowercase()}|${filter.plan}|${filter.optionType}|${filter.sebiGroup?.name ?: "ALL"}|${filter.category}|${filter.amc}|${filter.sort.name}"
        if (key == cachedFilterKey && cachedCatalogForSearch != null) {
            return cachedFuzzyResults
        }
        val catalog = cachedCatalogForSearch ?: dbHelper.searchSchemes(SchemeFilter(), limit = 50_000, offset = 0).also {
            cachedCatalogForSearch = it
        }
        val prefiltered = catalog.filter { s ->
            (filter.plan == "All" || s.plan == filter.plan) &&
                (filter.optionType == "All" || s.optionType == filter.optionType) &&
                (filter.sebiGroup == null || s.sebiGroup == filter.sebiGroup) &&
                (filter.category == "All" || s.shortCategory == filter.category) &&
                (filter.amc == "All" || s.amc == filter.amc)
        }
        val ranked = com.pankajanand.historicalmf.domain.FuzzySearch.filterAndRank(prefiltered, filter.query, filter.sort)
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

    suspend fun getNavHistory(schemeCode: Int): List<NavPoint> =
        withContext(Dispatchers.IO) { dbHelper.getNavHistory(schemeCode) }

    /**
     * Automatically finds the opposite plan variant (Direct <-> Regular) for the same fund
     * and computes 1Y/3Y/5Y return gaps plus 5Y ₹1L lumpsum and ₹10k/mo SIP wealth impact.
     */
    suspend fun getDirectRegularComparison(
        scheme: Scheme,
        schemeHistory: List<NavPoint>
    ): com.pankajanand.historicalmf.domain.DirectRegularComparison? = withContext(Dispatchers.IO) {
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

        val siblingHist = dbHelper.getNavHistory(match.schemeCode)
        if (schemeHistory.size < 2 && siblingHist.size < 2) return@withContext null

        val isViewingDirect = scheme.plan == "Direct"
        val directScheme = if (isViewingDirect) scheme else match
        val directHist = if (isViewingDirect) schemeHistory else siblingHist
        val regularScheme = if (isViewingDirect) match else scheme
        val regularHist = if (isViewingDirect) siblingHist else schemeHistory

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
     */
    suspend fun getCategoryPeersAnalytics(
        scheme: Scheme,
        schemeHistory: List<NavPoint>
    ): Pair<com.pankajanand.historicalmf.domain.CategoryPeerRanking?, List<List<NavPoint>>> = withContext(Dispatchers.IO) {
        if (scheme.category.isBlank() || schemeHistory.size < 2) return@withContext (null to emptyList())
        val sebiInfo = com.pankajanand.historicalmf.domain.SebiCategories.classify(scheme.category)
        val matchedRaw = com.pankajanand.historicalmf.domain.SebiCategories.matchingRawCategories(
            allRawCategories = dbHelper.getDistinctCategories(),
            sebiCategoryName = sebiInfo.name,
            sebiGroup = sebiInfo.group
        )
        val peers = dbHelper.getSchemesWithMinHistoryInCategories(
            rawCategories = matchedRaw.ifEmpty { listOf(scheme.category) },
            optionType = scheme.optionType,
            plan = scheme.plan,
            minPoints = 5,
            limit = 120
        )
        if (peers.size < 2) return@withContext (null to emptyList())

        val peerHistories = ArrayList<List<NavPoint>>(peers.size)
        val ret1YList = mutableListOf<Double>()
        val ret3YList = mutableListOf<Double>()
        val ret5YList = mutableListOf<Double>()

        for (p in peers) {
            val h = if (p.schemeCode == scheme.schemeCode) schemeHistory else dbHelper.getNavHistory(p.schemeCode)
            if (h.size < 5) continue
            if (p.schemeCode != scheme.schemeCode) peerHistories.add(h)
            val rs = FinanceMath.calculateReturnsSummary(h)
            rs.oneYear?.let { ret1YList.add(it) }
            rs.threeYearsCagr?.let { ret3YList.add(it) }
            rs.fiveYearsCagr?.let { ret5YList.add(it) }
        }

        if (peerHistories.isEmpty()) return@withContext (null to emptyList())
        val targetRet = FinanceMath.calculateReturnsSummary(schemeHistory)
        val (r1, t1, p1) = FinanceMath.computeRankAndTopPercent(targetRet.oneYear, ret1YList)
        val (r3, t3, p3) = FinanceMath.computeRankAndTopPercent(targetRet.threeYearsCagr, ret3YList)
        val (r5, t5, p5) = FinanceMath.computeRankAndTopPercent(targetRet.fiveYearsCagr, ret5YList)

        val ranking = com.pankajanand.historicalmf.domain.CategoryPeerRanking(
            categoryLabel = sebiInfo.name,
            optionType = "${scheme.plan} · ${scheme.optionType}",
            totalPeers = peerHistories.size + 1,
            rank1Y = r1,
            total1Y = t1,
            topPercent1Y = p1,
            rank3Y = r3,
            total3Y = t3,
            topPercent3Y = p3,
            rank5Y = r5,
            total5Y = t5,
            topPercent5Y = p5,
            categoryAvg1Y = if (ret1YList.isNotEmpty()) ret1YList.average() else null,
            categoryAvg3Y = if (ret3YList.isNotEmpty()) ret3YList.average() else null,
            categoryAvg5Y = if (ret5YList.isNotEmpty()) ret5YList.average() else null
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

    /**
     * Loads official SEBI categories with ZERO hidden schemes:
     * - Every scheme in each matching SEBI category is accounted for in [totalPlansInCategory]
     * - Schemes with >= 12 NAV points get full freefincal analysis (consistency, 90d Ulcer Score, capture ratios)
     * - Remaining schemes are preserved in [unrankedSchemes] so users always see the complete SEBI category list
     */
    suspend fun computeFreefincalCategoryRankings(
        window: com.pankajanand.historicalmf.domain.RollingWindow = com.pankajanand.historicalmf.domain.RollingWindow.THREE_YEARS,
        sebiGroupFilter: com.pankajanand.historicalmf.domain.SebiGroup? = null,
        selectedCategoryName: String = "All",
        planFilter: String = "Direct",
        optionFilter: String = "Growth",
        benchmarkOverrides: Map<String, Int> = emptyMap(),
        minHistoryPoints: Int = 12
    ): List<com.pankajanand.historicalmf.domain.FreefincalCategoryBundle> = withContext(Dispatchers.IO) {
        val allSchemes = dbHelper.getAllSchemesFiltered(
            planFilter = planFilter,
            optionFilter = optionFilter
        )
        if (allSchemes.isEmpty()) return@withContext emptyList()

        val navCounts = dbHelper.getNavCountsByScheme()
        val groupOrder = com.pankajanand.historicalmf.domain.SebiCategories.preferredGroupOrder

        val grouped = allSchemes
            .groupBy { com.pankajanand.historicalmf.domain.SebiCategories.classify(it.category) }
            .filter { (info, _) ->
                (sebiGroupFilter == null || info.group == sebiGroupFilter) &&
                    (selectedCategoryName == "All" || info.name == selectedCategoryName)
            }
            .entries
            .sortedWith(
                compareBy(
                    { groupOrder.indexOf(it.key.group).let { i -> if (i < 0) 99 else i } },
                    { it.key.name }
                )
            )

        val histCache = HashMap<Int, List<NavPoint>>()
        val schemeCache = HashMap<Int, Scheme>()
        for (s in allSchemes) schemeCache[s.schemeCode] = s

        fun loadScheme(code: Int): Scheme? {
            schemeCache[code]?.let { return it }
            return dbHelper.getSchemeByCode(code)?.also { schemeCache[code] = it }
        }

        fun loadHist(code: Int): List<NavPoint> {
            histCache[code]?.let { return it }
            return dbHelper.getNavHistory(code).also { histCache[code] = it }
        }

        val bundles = ArrayList<com.pankajanand.historicalmf.domain.FreefincalCategoryBundle>(grouped.size)
        for ((sebiInfo, catSchemes) in grouped) {
            val withHistory = catSchemes.filter { (navCounts[it.schemeCode] ?: 0) >= minHistoryPoints }
            val unranked = catSchemes
                .filter { (navCounts[it.schemeCode] ?: 0) < minHistoryPoints }
                .map { it to (navCounts[it.schemeCode] ?: 0) }
                .sortedBy { it.first.schemeName }

            val defaultBenchCode = benchmarkOverrides[sebiInfo.name]
                ?: com.pankajanand.historicalmf.domain.SebiCategories.defaultBenchmarkCodeFor(sebiInfo, planFilter)
            val benchScheme = loadScheme(defaultBenchCode)?.takeIf { (navCounts[it.schemeCode] ?: 0) >= minHistoryPoints }
                ?: loadScheme(120716)?.takeIf { (navCounts[it.schemeCode] ?: 0) >= minHistoryPoints }
                ?: loadScheme(100822)?.takeIf { (navCounts[it.schemeCode] ?: 0) >= minHistoryPoints }
                ?: withHistory.maxByOrNull { navCounts[it.schemeCode] ?: 0 }

            val rankedItems = if (benchScheme != null && withHistory.isNotEmpty()) {
                val benchHist = loadHist(benchScheme.schemeCode)
                withHistory.mapNotNull { s ->
                    val hist = loadHist(s.schemeCode)
                    if (hist.size < minHistoryPoints) return@mapNotNull null
                    val cons = FinanceMath.calculateFreefincalRollingConsistency(hist, benchHist, window)
                    val cap = FinanceMath.calculateFreefincalCapture(
                        fundCode = s.schemeCode,
                        fundName = s.schemeName,
                        fundHistory = hist,
                        benchmarkCode = benchScheme.schemeCode,
                        benchmarkName = benchScheme.schemeName,
                        benchmarkHistory = benchHist,
                        periodLabel = "MAX",
                        periodMonths = null
                    )
                    val ulcerScore = FinanceMath.calculateFreefincalUlcerScore(hist, benchHist, periodMonths = null)
                    val risk = FinanceMath.calculateRiskMetrics(hist)
                    com.pankajanand.historicalmf.domain.FreefincalCategoryRankItem(
                        scheme = s,
                        normalizedCategory = sebiInfo.name,
                        benchmarkCode = benchScheme.schemeCode,
                        benchmarkName = benchScheme.schemeName,
                        dataPoints = hist.size,
                        startDate = hist.first().date,
                        endDate = hist.last().date,
                        consistency = cons,
                        capture = cap,
                        ulcerScore = ulcerScore,
                        ulcerIndex = risk.ulcerIndex,
                        maxDrawdown = risk.maxDrawdown
                    )
                }
            } else emptyList()

            bundles.add(
                com.pankajanand.historicalmf.domain.FreefincalCategoryBundle(
                    info = sebiInfo,
                    benchmarkCode = benchScheme?.schemeCode ?: defaultBenchCode,
                    benchmarkName = benchScheme?.schemeName ?: "Default Benchmark",
                    totalPlansInCategory = catSchemes.size,
                    rankedItems = rankedItems,
                    unrankedSchemes = unranked
                )
            )
        }
        bundles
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

    suspend fun toggleCompare(schemeCode: Int): Pair<Boolean, String?> = withContext(Dispatchers.IO) {
        val res = dbHelper.toggleCompare(schemeCode)
        notifyChanged()
        res
    }

    suspend fun clearCompareList() = withContext(Dispatchers.IO) {
        dbHelper.clearCompareList()
        notifyChanged()
    }

    suspend fun getAllTransactions(): List<PortfolioTransaction> =
        withContext(Dispatchers.IO) { dbHelper.getAllTransactions() }

    suspend fun addTransaction(tx: PortfolioTransaction): Long = withContext(Dispatchers.IO) {
        val id = dbHelper.insertTransaction(tx)
        notifyChanged()
        id
    }

    suspend fun deleteTransaction(id: Long) = withContext(Dispatchers.IO) {
        dbHelper.deleteTransaction(id)
        notifyChanged()
    }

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
        val txs = dbHelper.getAllTransactions().sortedWith(compareBy({ it.date }, { it.id }))
        if (txs.isEmpty()) return@withContext PortfolioSummary()

        val grouped = txs.groupBy { it.schemeCode }
        val holdings = mutableListOf<HoldingSummary>()
        val portfolioCashFlows = mutableListOf<CashFlow>()
        var totalRealized = 0.0
        val today = LocalDate.now()

        for ((code, schemeTxs) in grouped) {
            val scheme = dbHelper.getSchemeByCode(code)
            var unitsHeld = 0.0
            var avgCostNav = 0.0
            var realizedForScheme = 0.0
            val schemeFlows = mutableListOf<CashFlow>()

            for (tx in schemeTxs) {
                if (tx.txType == TxType.BUY) {
                    val totalCostBefore = unitsHeld * avgCostNav
                    val newUnits = unitsHeld + tx.units
                    avgCostNav = if (newUnits > 0) (totalCostBefore + tx.amount) / newUnits else 0.0
                    unitsHeld = newUnits
                    val flow = CashFlow(tx.date, -tx.amount)
                    schemeFlows.add(flow)
                    portfolioCashFlows.add(flow)
                } else {
                    val sellUnits = minOf(tx.units, unitsHeld)
                    realizedForScheme += (tx.nav - avgCostNav) * sellUnits
                    unitsHeld = (unitsHeld - sellUnits).coerceAtLeast(0.0)
                    if (unitsHeld < 1e-6) {
                        unitsHeld = 0.0
                        avgCostNav = 0.0
                    }
                    val flow = CashFlow(tx.date, tx.amount)
                    schemeFlows.add(flow)
                    portfolioCashFlows.add(flow)
                }
            }

            totalRealized += realizedForScheme

            if (unitsHeld > 1e-6) {
                val latestNav = scheme?.latestNav ?: schemeTxs.last().nav
                val prevNav = scheme?.prevNav
                val currentVal = unitsHeld * latestNav
                val investedVal = unitsHeld * avgCostNav
                val unrealized = currentVal - investedVal
                val unrealizedPct = if (investedVal > 0) (unrealized / investedVal) * 100.0 else 0.0
                val dayChange = if (prevNav != null && prevNav > 0) unitsHeld * (latestNav - prevNav) else 0.0

                val valuationDate = scheme?.latestDate?.let {
                    try { LocalDate.parse(it) } catch (_: Exception) { today }
                } ?: today

                val flowsWithCurrent = schemeFlows + CashFlow(valuationDate, currentVal)
                val xirr = FinanceMath.calculateXirr(flowsWithCurrent)

                holdings.add(
                    HoldingSummary(
                        schemeCode = code,
                        schemeName = scheme?.schemeName ?: "Scheme #$code",
                        amc = scheme?.shortAmc ?: "Other AMC",
                        category = scheme?.shortCategory ?: "Other",
                        unitsHeld = unitsHeld,
                        avgBuyNav = avgCostNav,
                        latestNav = latestNav,
                        prevNav = prevNav,
                        latestDate = scheme?.latestDate,
                        investedValue = investedVal,
                        currentValue = currentVal,
                        unrealizedPnl = unrealized,
                        unrealizedPnlPercent = unrealizedPct,
                        realizedPnl = realizedForScheme,
                        dayChangeValue = dayChange,
                        xirrPercent = xirr
                    )
                )
            }
        }

        val totalInvested = holdings.sumOf { it.investedValue }
        val totalCurrent = holdings.sumOf { it.currentValue }
        val totalUnrealized = totalCurrent - totalInvested
        val totalUnrealizedPct = if (totalInvested > 0) (totalUnrealized / totalInvested) * 100.0 else 0.0
        val totalDayChange = holdings.sumOf { it.dayChangeValue }
        val prevTotalVal = totalCurrent - totalDayChange
        val totalDayChangePct = if (prevTotalVal > 0) (totalDayChange / prevTotalVal) * 100.0 else 0.0

        val allFlowsWithCurrent = if (totalCurrent > 0) {
            portfolioCashFlows + CashFlow(today, totalCurrent)
        } else {
            portfolioCashFlows
        }
        val portfolioXirr = FinanceMath.calculateXirr(allFlowsWithCurrent)

        PortfolioSummary(
            totalInvested = totalInvested,
            currentValue = totalCurrent,
            unrealizedPnl = totalUnrealized,
            unrealizedPnlPercent = totalUnrealizedPct,
            realizedPnl = totalRealized,
            dayChangeValue = totalDayChange,
            dayChangePercent = totalDayChangePct,
            xirrPercent = portfolioXirr,
            holdings = holdings.sortedByDescending { it.currentValue },
            categoryAllocation = buildAllocation(holdings, totalCurrent) { it.category },
            amcAllocation = buildAllocation(holdings, totalCurrent) { it.amc }
        )
    }

    private fun buildAllocation(
        holdings: List<HoldingSummary>,
        totalCurrent: Double,
        keySelector: (HoldingSummary) -> String
    ): List<AllocationSlice> {
        if (totalCurrent <= 0) return emptyList()
        return holdings
            .groupBy(keySelector)
            .map { (k, list) ->
                val v = list.sumOf { it.currentValue }
                AllocationSlice(label = k, value = v, percent = (v / totalCurrent) * 100.0)
            }
            .sortedByDescending { it.value }
    }

    fun exportTransactionsCsv(txs: List<PortfolioTransaction>): String {
        val sb = StringBuilder()
        sb.appendLine("id,scheme_code,scheme_name,type,date,amount_inr,nav,units,notes")
        for (t in txs) {
            val safeName = t.schemeName.replace("\"", "\"\"")
            val safeNotes = t.notes.replace("\"", "\"\"")
            sb.appendLine(
                "${t.id},${t.schemeCode},\"$safeName\",${t.txType.name},${t.date},${t.amount},${t.nav},${t.units},\"$safeNotes\""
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
