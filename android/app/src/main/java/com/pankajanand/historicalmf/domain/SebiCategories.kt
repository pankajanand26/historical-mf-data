package com.pankajanand.historicalmf.domain

import java.util.Locale

/**
 * Official SEBI Mutual Fund broad groups (SEBI 2017 categorization + Flexi Cap 2020 +
 * SEBI Feb/Mar 2026 Master Circular adding Life Cycle Funds while retaining legacy categories).
 */
enum class SebiGroup(val label: String) {
    EQUITY("Equity"),
    DEBT("Debt"),
    HYBRID("Hybrid"),
    LIFE_CYCLE("Life Cycle"),
    OTHER("Other (Passive/FoF)"),
    SOLUTION_ORIENTED("Solution Oriented"),
    CLOSE_ENDED("Close Ended / Interval")
}

data class SebiCategoryInfo(
    val group: SebiGroup,
    val name: String
)

data class CategoryPeerGroup(
    val key: String,
    val label: String
)

/**
 * Deterministic mapping from all raw AMFI category strings (singular/plural, pre-SEBI legacy,
 * mojibake punctuation, and 2026 Master Circular labels) to official SEBI categories.
 */
object SebiCategories {

    /** Canonical display order inside each SEBI group. */
    val preferredGroupOrder: List<SebiGroup> = listOf(
        SebiGroup.EQUITY,
        SebiGroup.DEBT,
        SebiGroup.HYBRID,
        SebiGroup.OTHER,
        SebiGroup.LIFE_CYCLE,
        SebiGroup.SOLUTION_ORIENTED,
        SebiGroup.CLOSE_ENDED
    )

    fun classify(rawCategory: String): SebiCategoryInfo {
        val raw = rawCategory
            .replace("\u00E2\u20AC\u2122", "'")
            .replace("’", "'")
            .replace("**", "")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (raw.isBlank()) return SebiCategoryInfo(SebiGroup.OTHER, "Other Schemes")
        val lower = raw.lowercase(Locale.ENGLISH)

        // 1. Close Ended & Interval Schemes
        if (lower.startsWith("close ended")) {
            return when {
                lower.contains("elss") -> SebiCategoryInfo(SebiGroup.CLOSE_ENDED, "Close Ended - ELSS")
                lower.contains("fixed term") || lower.contains("fmp") -> SebiCategoryInfo(SebiGroup.CLOSE_ENDED, "Close Ended - Fixed Term Plan")
                else -> SebiCategoryInfo(SebiGroup.CLOSE_ENDED, "Close Ended - Income / Debt")
            }
        }
        if (lower.startsWith("interval fund")) {
            return SebiCategoryInfo(SebiGroup.CLOSE_ENDED, "Interval - Income")
        }

        // 2. Life Cycle Funds (SEBI Feb/Mar 2026 circular)
        if (lower.contains("life cycle")) {
            return when {
                lower.contains("30 year") -> SebiCategoryInfo(SebiGroup.LIFE_CYCLE, "Life Cycle Fund - 30 Years")
                lower.contains("15 year") -> SebiCategoryInfo(SebiGroup.LIFE_CYCLE, "Life Cycle Fund - 15 Years")
                lower.contains("10 year") -> SebiCategoryInfo(SebiGroup.LIFE_CYCLE, "Life Cycle Fund - 10 Years")
                lower.contains("5 year") -> SebiCategoryInfo(SebiGroup.LIFE_CYCLE, "Life Cycle Fund - 5 Years")
                else -> SebiCategoryInfo(SebiGroup.LIFE_CYCLE, "Life Cycle Fund")
            }
        }

        // 3. Solution Oriented (Legacy Children's & Retirement)
        if (lower.contains("children")) {
            return SebiCategoryInfo(SebiGroup.SOLUTION_ORIENTED, "Children's Fund")
        }
        if (lower.contains("retirement")) {
            return SebiCategoryInfo(SebiGroup.SOLUTION_ORIENTED, "Retirement Fund")
        }

        // 4. Other Schemes: Index Funds, ETFs, Fund of Funds
        if (lower.contains("index fund")) {
            return SebiCategoryInfo(SebiGroup.OTHER, "Index Funds")
        }
        if (lower.contains("etf")) {
            return when {
                lower.contains("gold") -> SebiCategoryInfo(SebiGroup.OTHER, "Gold ETF")
                lower.contains("silver") -> SebiCategoryInfo(SebiGroup.OTHER, "Silver ETF")
                lower.contains("debt") -> SebiCategoryInfo(SebiGroup.OTHER, "Debt ETF")
                lower.contains("equity") -> SebiCategoryInfo(SebiGroup.OTHER, "Equity ETF")
                lower.contains("hybrid") -> SebiCategoryInfo(SebiGroup.OTHER, "Hybrid ETF")
                lower.contains("overseas") -> SebiCategoryInfo(SebiGroup.OTHER, "Overseas ETF")
                else -> SebiCategoryInfo(SebiGroup.OTHER, "Other ETFs")
            }
        }
        if (lower.contains("fof") || lower.contains("fund of funds")) {
            return if (lower.contains("overseas")) {
                SebiCategoryInfo(SebiGroup.OTHER, "Fund of Funds - Overseas")
            } else {
                SebiCategoryInfo(SebiGroup.OTHER, "Fund of Funds - Domestic")
            }
        }

        // 5. Debt / Income Schemes (check BEFORE Equity so "Income/Debt - Sectoral Fund" stays Debt!)
        if (lower.contains("debt") || lower.contains("income/") || lower.contains("money market") || lower.contains("gilt")) {
            return when {
                lower.contains("overnight") -> SebiCategoryInfo(SebiGroup.DEBT, "Overnight Fund")
                lower.contains("liquid") -> SebiCategoryInfo(SebiGroup.DEBT, "Liquid Fund")
                lower.contains("ultra short to short") || lower.contains("low duration") -> SebiCategoryInfo(SebiGroup.DEBT, "Low Duration Fund")
                lower.contains("ultra short") -> SebiCategoryInfo(SebiGroup.DEBT, "Ultra Short Duration Fund")
                lower.contains("money market") -> SebiCategoryInfo(SebiGroup.DEBT, "Money Market Fund")
                lower.contains("short term") || lower.contains("short duration") -> SebiCategoryInfo(SebiGroup.DEBT, "Short Duration Fund")
                lower.contains("medium to long") -> SebiCategoryInfo(SebiGroup.DEBT, "Medium to Long Duration Fund")
                lower.contains("medium term") || lower.contains("medium duration") -> SebiCategoryInfo(SebiGroup.DEBT, "Medium Duration Fund")
                lower.contains("long term") || lower.contains("long duration") -> SebiCategoryInfo(SebiGroup.DEBT, "Long Duration Fund")
                lower.contains("dynamic bond") || lower.contains("dynamic term") -> SebiCategoryInfo(SebiGroup.DEBT, "Dynamic Bond Fund")
                lower.contains("corporate bond") -> SebiCategoryInfo(SebiGroup.DEBT, "Corporate Bond Fund")
                lower.contains("credit risk") -> SebiCategoryInfo(SebiGroup.DEBT, "Credit Risk Fund")
                lower.contains("banking and psu") || lower.contains("banking & psu") -> SebiCategoryInfo(SebiGroup.DEBT, "Banking and PSU Fund")
                lower.contains("10-year") || lower.contains("constant maturity") -> SebiCategoryInfo(SebiGroup.DEBT, "Gilt Fund (10Y Constant Duration)")
                lower.contains("gilt") -> SebiCategoryInfo(SebiGroup.DEBT, "Gilt Fund")
                lower.contains("floater") || lower.contains("floating interest") -> SebiCategoryInfo(SebiGroup.DEBT, "Floater Fund")
                lower.contains("sectoral") -> SebiCategoryInfo(SebiGroup.DEBT, "Sectoral Debt Fund")
                else -> SebiCategoryInfo(SebiGroup.DEBT, "Other Debt")
            }
        }

        // 6. Hybrid Schemes
        if (lower.contains("hybrid") || lower.contains("balanced advantage") || lower.contains("dynamic asset allocation") || lower.contains("arbitrage") || lower.contains("equity savings") || lower.contains("multi asset")) {
            return when {
                lower.contains("conservative hybrid") -> SebiCategoryInfo(SebiGroup.HYBRID, "Conservative Hybrid Fund")
                lower.contains("balanced hybrid") -> SebiCategoryInfo(SebiGroup.HYBRID, "Balanced Hybrid Fund")
                lower.contains("aggressive hybrid") -> SebiCategoryInfo(SebiGroup.HYBRID, "Aggressive Hybrid Fund")
                lower.contains("balanced advantage") || lower.contains("dynamic asset allocation") -> SebiCategoryInfo(SebiGroup.HYBRID, "Dynamic Asset Allocation / Balanced Advantage")
                lower.contains("multi asset") -> SebiCategoryInfo(SebiGroup.HYBRID, "Multi Asset Allocation Fund")
                lower.contains("arbitrage") -> SebiCategoryInfo(SebiGroup.HYBRID, "Arbitrage Fund")
                lower.contains("equity savings") -> SebiCategoryInfo(SebiGroup.HYBRID, "Equity Savings Fund")
                else -> SebiCategoryInfo(SebiGroup.HYBRID, "Other Hybrid")
            }
        }

        // 7. Equity Schemes
        if (lower.contains("equity") || lower.contains("elss") ||
            lower.contains("flexi cap") || lower.contains("multi cap") ||
            lower.contains("large & mid") || lower.contains("large and mid") ||
            lower.contains("large cap") || lower.contains("mid cap") ||
            lower.contains("small cap") || lower.contains("focused") || lower.contains("focussed") ||
            lower.contains("dividend yield") || lower.contains("contra") || lower.contains("value") ||
            lower.contains("sectoral") || lower.contains("thematic")
        ) {
            return when {
                lower.contains("elss") -> SebiCategoryInfo(SebiGroup.EQUITY, "ELSS")
                lower.contains("flexi cap") -> SebiCategoryInfo(SebiGroup.EQUITY, "Flexi Cap Fund")
                lower.contains("multi cap") -> SebiCategoryInfo(SebiGroup.EQUITY, "Multi Cap Fund")
                lower.contains("large & mid") || lower.contains("large and mid") -> SebiCategoryInfo(SebiGroup.EQUITY, "Large & Mid Cap Fund")
                lower.contains("large cap") -> SebiCategoryInfo(SebiGroup.EQUITY, "Large Cap Fund")
                lower.contains("mid cap") -> SebiCategoryInfo(SebiGroup.EQUITY, "Mid Cap Fund")
                lower.contains("small cap") -> SebiCategoryInfo(SebiGroup.EQUITY, "Small Cap Fund")
                lower.contains("focused") || lower.contains("focussed") -> SebiCategoryInfo(SebiGroup.EQUITY, "Focused Fund")
                lower.contains("dividend yield") -> SebiCategoryInfo(SebiGroup.EQUITY, "Dividend Yield Fund")
                lower.contains("contra") -> SebiCategoryInfo(SebiGroup.EQUITY, "Contra Fund")
                lower.contains("value") -> SebiCategoryInfo(SebiGroup.EQUITY, "Value Fund")
                lower.contains("sectoral") || lower.contains("thematic") -> SebiCategoryInfo(SebiGroup.EQUITY, "Sectoral / Thematic")
                else -> SebiCategoryInfo(SebiGroup.EQUITY, "Other Equity")
            }
        }

        return SebiCategoryInfo(SebiGroup.OTHER, raw.replace("Open Ended Schemes", "").replace("(", "").replace(")", "").trim().ifBlank { "Other Schemes" })
    }

    /**
     * Smart default benchmark scheme code (AMFI index-fund proxy, user-overridable in UI).
     */
    fun defaultBenchmarkCodeFor(info: SebiCategoryInfo, plan: String): Int {
        val isRegular = plan.contains("Regular", ignoreCase = true)
        return when (info.group) {
            SebiGroup.DEBT -> 119800 // SBI Liquid Fund Direct Growth (AMFI debt/cash proxy)
            SebiGroup.EQUITY -> when (info.name) {
                "Mid Cap Fund", "Small Cap Fund" -> 147622 // Motilal Oswal Nifty Midcap 150 Index Direct
                else -> if (isRegular) 100822 else 120716 // UTI Nifty 50 Index Reg / Dir
            }
            else -> if (isRegular) 100822 else 120716
        }
    }

    /**
     * Peer-analytics bucket for a scheme. Most categories map directly to their SEBI category,
     * but two overly broad buckets are split:
     * - Index Funds -> Debt / Hybrid / Equity sub-groups (raw category first, scheme name
     *   fallback). Equity index funds are further split into Broad Market, Sector & Thematic,
     *   Factor & Strategy, and Overseas buckets so unrelated indices are not ranked together.
     * - Sectoral / Thematic -> sector/theme sub-groups inferred from the scheme name after
     *   stripping the AMC prefix so AMC brands (e.g. "Quant", "Bank of India") do not pose as themes.
     */
    fun peerGroupFor(rawCategory: String, schemeName: String = "", amc: String = ""): CategoryPeerGroup {
        val info = classify(rawCategory)
        val nameWithoutAmc = stripAmcPrefix(schemeName, amc)
        return when (info.name) {
            "Index Funds" -> indexPeerGroup(rawCategory, nameWithoutAmc)
            "Sectoral / Thematic" -> sectoralPeerGroup(nameWithoutAmc)
            else -> CategoryPeerGroup(key = "${info.group.name}:${info.name}", label = info.name)
        }
    }

    private fun stripAmcPrefix(schemeName: String, amc: String): String {
        val name = schemeName.trim()
        val amcBase = amc.replace("Mutual Fund", "", ignoreCase = true).trim()
        if (name.isEmpty() || amcBase.isEmpty()) return name
        if (!name.startsWith(amcBase, ignoreCase = true)) return name
        return name.substring(amcBase.length).trimStart(' ', '-', '–', '—', ':', '.')
    }

    private fun indexPeerGroup(rawCategory: String, schemeName: String): CategoryPeerGroup {
        val raw = rawCategory.lowercase(Locale.ENGLISH)
        val name = schemeName.lowercase(Locale.ENGLISH)
        val assetClass = when {
            raw.contains("index funds - debt") -> "debt"
            raw.contains("index funds - hybrid") -> "hybrid"
            raw.contains("index funds - equity") -> "equity"
            isHybridIndexName(name) -> "hybrid"
            isDebtIndexName(name) -> "debt"
            else -> "equity"
        }
        return when (assetClass) {
            "debt" -> CategoryPeerGroup("index:debt", "Index Funds - Debt")
            "hybrid" -> CategoryPeerGroup("index:hybrid", "Index Funds - Hybrid")
            else -> equityIndexPeerGroup(name)
        }
    }

    private val indexEquityFactorKeywords = listOf(
        "momentum", "quality", "value", "alpha", "low volatility", "low-volatility",
        "equal weight", "shariah", "enhanced value"
    )

    private val indexEquitySectorKeywords = listOf(
        "banking", "bank", "bankex", "financial services", "financials", "bfsi",
        "information technology", "technology", "teck", "tech", "digital", "internet",
        "telecom", "it", "niftyit", "pharma", "healthcare", "health", "medical", "auto", "automotive",
        "realty", "real estate", "reit", "reits", "housing", "infrastructure", "infra",
        "energy", "power", "metal", "commodities", "consumption", "consumer", "fmcg",
        "manufacturing", "defence", "defense", "chemical", "tourism", "railways",
        "capital market", "capital markets", "sector leaders", "business group",
        "business groups", "clean environment", "environment", "services", "psu"
    )

    private val indexEquityOverseasKeywords = listOf(
        "s&p 500", "nasdaq", "hang seng", "dow jones", "ftse", "nikkei", "msci world",
        "global", "overseas", "us equity", "us bluechip", "world", "japan", "taiwan",
        "asian", "emerging markets", "greater china", "europe"
    )

    private val indexEquityBroadKeywords = listOf(
        "nifty 50", "nifty50", "nifty 100", "nifty100", "nifty 200", "nifty200",
        "nifty 500", "nifty500", "nifty next 50", "nifty next50", "nifty total market",
        "nifty largemidcap", "nifty large midcap", "nifty midcap", "nifty smallcap",
        "nifty small cap", "nifty midsmallcap", "nifty mid smallcap", "nifty microcap",
        "nifty index", "bse sensex", "sensex", "bse 500", "bse500", "bse 1000",
        "bse1000", "bse total market", "bse midcap", "bse smallcap", "midsmallcap"
    )

    private fun equityIndexPeerGroup(name: String): CategoryPeerGroup {
        val (bucketKey, bucketLabel) = when {
            indexEquityFactorKeywords.any { containsWholeWord(name, it) } ->
                "factor" to "Factor & Strategy"
            indexEquitySectorKeywords.any { containsWholeWord(name, it) } ->
                "sector" to "Sector & Thematic"
            indexEquityOverseasKeywords.any { containsWholeWord(name, it) } ->
                "overseas" to "Overseas"
            indexEquityBroadKeywords.any { name.contains(it) } ->
                "broad" to "Broad Market"
            else -> "other" to "Other"
        }
        return CategoryPeerGroup(
            key = "index:equity:$bucketKey",
            label = "Index Funds - Equity ($bucketLabel)"
        )
    }

    private val hybridRatioPattern = Regex("\\d{1,2}\\s*:\\s*\\d{1,2}")

    private fun isHybridIndexName(name: String): Boolean {
        val hasDebtLeg = listOf("g-sec", "gsec", "g sec", "gilt", "sdl", "bond", "debt", "aaa")
            .any { name.contains(it) }
        if (!hasDebtLeg) return false
        val hasHybridWeighting = hybridRatioPattern.containsMatchIn(name) ||
            containsWholeWord(name, "plus")
        if (!hasHybridWeighting) return false
        // Debt+debt target-maturity combinations (Bond Plus SDL, SDL Plus G-Sec, etc.) carry
        // ratios/Plus but no equity leg; equity-only ratio indices (e.g. MidSmallcap 50:50)
        // carry no debt leg. Only names with both legs are genuine hybrids.
        val hasEquityLeg = listOf(
            "large", "midcap", "smallcap", "momentum", "equity", "multicap", "sensex",
            "total market", "nifty50", "nifty100", "nifty200", "nifty500",
            "nifty 50", "nifty 100", "nifty 200", "nifty 500", "nifty next 50"
        ).any { name.contains(it) }
        return hasEquityLeg
    }

    private fun isDebtIndexName(name: String): Boolean = listOf(
        "g-sec", "gsec", "g sec", "gilt", "sdl", "bond", "debt", "crisil",
        "t-bill", "tbill", "treasury", "money market", "liquid", "overnight",
        "duration", "aaa", "nbfc"
    ).any { name.contains(it) }

    private data class SectoralPeerTheme(
        val key: String,
        val label: String,
        val keywords: List<String>
    )

    private val sectoralPeerThemes: List<SectoralPeerTheme> = listOf(
        SectoralPeerTheme(
            "banking", "Banking & Financial Services",
            listOf("banking", "financial services", "bfsi")
        ),
        SectoralPeerTheme(
            "technology", "Technology & Digital",
            listOf("technology", "teck", "digital", "information technology", "semiconductor", "software")
        ),
        SectoralPeerTheme(
            "pharma", "Pharma & Healthcare",
            listOf("pharma", "healthcare", "health & wellness", "health and wellness", "medical", "wellness")
        ),
        SectoralPeerTheme(
            "infrastructure", "Infrastructure, Logistics & Real Estate",
            listOf(
                "infrastructure", "infra", "transportation", "logistics", "housing", "realty",
                "real estate", "construction", "cement", "ports", "railway", "roads"
            )
        ),
        SectoralPeerTheme(
            "manufacturing", "Manufacturing, Auto & Defence",
            listOf("manufacturing", "manufacture", "defence", "defense", "automotive", "capital goods", "industrial", "machinery")
        ),
        SectoralPeerTheme(
            "consumption", "Consumption, FMCG & Services",
            listOf("consumption", "consumer", "fmcg", "rural", "retail", "food", "services", "export", "exports")
        ),
        SectoralPeerTheme(
            "energy", "Energy, Power & Resources",
            listOf("energy", "power", "natural resources", "resources", "commodities", "comma", "oil", "gas", "metal", "mining")
        ),
        SectoralPeerTheme(
            "esg", "ESG & Ethical",
            listOf("esg", "ethical", "sustainable", "best-in-class", "best in class")
        ),
        SectoralPeerTheme(
            "quant", "Quant, Factor & Momentum",
            listOf("quant", "momentum", "multi-factor", "multifactor", "minimum variance", "quantamental", "quality", "low volatility", "factor")
        ),
        SectoralPeerTheme(
            "international", "International & MNC",
            listOf("mnc", "international", "overseas", "global", "us equity", "us bluechip", "bluechip", "japan", "taiwan", "asian", "emerging markets", "greater china", "europe", "world")
        ),
        SectoralPeerTheme(
            "psu", "PSU & Public Sector",
            listOf("psu", "public sector")
        ),
        SectoralPeerTheme(
            "innovation", "Innovation & New Age",
            listOf("innovation", "innovative", "ipo", "recently listed", "startup", "start-up", "new age")
        ),
        SectoralPeerTheme(
            "business_cycle", "Business Cycle & Special Opportunities",
            listOf("business cycle", "business cycles", "special opportunities", "opportunities", "conglomerate", "conglomerates", "pioneer", "t.i.g.e.r", "build india", "sector rotation")
        )
    )

    private fun sectoralPeerGroup(schemeName: String): CategoryPeerGroup {
        val name = schemeName.lowercase(Locale.ENGLISH)
        val theme = sectoralPeerThemes.firstOrNull { theme ->
            theme.keywords.any { containsWholeWord(name, it) }
        }
        return if (theme != null) {
            CategoryPeerGroup("sectoral:${theme.key}", "Sectoral / Thematic - ${theme.label}")
        } else {
            CategoryPeerGroup("sectoral:other", "Sectoral / Thematic - Other")
        }
    }

    private fun containsWholeWord(name: String, keyword: String): Boolean {
        var start = name.indexOf(keyword)
        while (start >= 0) {
            val beforeOk = start == 0 || !name[start - 1].isLetterOrDigit()
            val end = start + keyword.length
            val afterOk = end == name.length || !name[end].isLetterOrDigit()
            if (beforeOk && afterOk) return true
            start = name.indexOf(keyword, start + 1)
        }
        return false
    }

    /** Given all raw categories present in SQLite, returns raw strings matching a SEBI category name. */
    fun matchingRawCategories(
        allRawCategories: List<String>,
        sebiCategoryName: String,
        sebiGroup: SebiGroup? = null
    ): List<String> {
        return allRawCategories.filter { raw ->
            val info = classify(raw)
            (sebiCategoryName == "All" || info.name == sebiCategoryName) &&
                (sebiGroup == null || info.group == sebiGroup)
        }
    }
}
