package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.SebiCategories
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerRankingTest {

    private fun twoPointHistory(
        oneYearReturnPercent: Double,
        endDate: LocalDate = LocalDate.of(2025, 1, 31)
    ): List<NavPoint> = listOf(
        NavPoint(endDate.minusMonths(12), 100.0),
        NavPoint(endDate, 100.0 * (1.0 + oneYearReturnPercent / 100.0))
    )

    @Test
    fun rankAndTopPercentTiesShareWorstRankInsteadOfAllLookingTopOnePercent() {
        val allTied = List(100) { 10.0 }
        val (rank, total, topPct) = FinanceMath.computeRankAndTopPercent(10.0, allTied)
        assertEquals(100, rank)
        assertEquals(100, total)
        assertEquals(100, topPct)

        // 20 is best; the three 10s (target + two peers) occupy ranks 2-4, so the target
        // conservatively shares the worst tied rank 4/5 -> Top 80%, not #2 Top 40%.
        val tiedGroup = listOf(20.0, 10.0, 10.0, 10.0, 5.0)
        val (tiedRank, tiedTotal, tiedTopPct) = FinanceMath.computeRankAndTopPercent(10.0, tiedGroup)
        assertEquals(4, tiedRank)
        assertEquals(5, tiedTotal)
        assertEquals(80, tiedTopPct)
    }

    @Test
    fun returnSummaryEndingOnUsesOnlyTheCommonEndDateAndRejectsStaleSeries() {
        val commonEnd = LocalDate.of(2025, 1, 31)
        val futurePeer = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2025, 1, 31), 120.0),
            NavPoint(LocalDate.of(2025, 3, 31), 10.0)
        )

        val aligned = FinanceMath.calculateReturnsSummaryEndingOn(futurePeer, commonEnd)
        assertNotNull(aligned)
        assertEquals(20.0, aligned!!.oneYear!!, 1e-9)

        val stalePeer = listOf(
            NavPoint(LocalDate.of(2023, 12, 31), 100.0),
            NavPoint(LocalDate.of(2024, 12, 31), 150.0)
        )
        assertNull(FinanceMath.calculateReturnsSummaryEndingOn(stalePeer, commonEnd))
    }

    @Test
    fun categoryPeerStatsAlignToCommonEndDropStalePeersAndExcludeTargetFromAverages() {
        val target = twoPointHistory(10.0)
        val stalePeer = twoPointHistory(50.0, LocalDate.of(2024, 12, 31))
        val futurePeer = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2025, 1, 31), 120.0),
            NavPoint(LocalDate.of(2025, 3, 31), 10.0)
        )

        val stats = FinanceMath.computeCategoryPeerStats(target, listOf(stalePeer, futurePeer))

        assertNotNull(stats)
        // Only the target and the peer with a NAV exactly on the common end date remain.
        assertEquals(2, stats!!.totalPeers)
        assertEquals(2, stats.total1Y)
        assertEquals(20.0, stats.categoryAvg1Y!!, 1e-9)
        assertEquals(2, stats.rank1Y)
        assertEquals(100, stats.topPercent1Y)
        assertNull(stats.categoryAvg3Y)
        assertNull(stats.categoryAvg5Y)
    }

    @Test
    fun categoryPeerStatsHandleTiesAndExcludeTargetFromPeerAverage() {
        val target = twoPointHistory(10.0)
        val peers = listOf(10.0, 10.0, 5.0, 20.0).map { twoPointHistory(it) }

        val stats = FinanceMath.computeCategoryPeerStats(target, peers)!!

        assertEquals(5, stats.totalPeers)
        assertEquals(5, stats.total1Y)
        assertEquals(4, stats.rank1Y)
        assertEquals(80, stats.topPercent1Y)
        // (10 + 10 + 5 + 20) / 4 = 11.25; including the target's 10 would be 11.0.
        assertEquals(11.25, stats.categoryAvg1Y!!, 1e-9)
    }

    @Test
    fun categoryPeerStatsIncludeAllPeersBeyondTheOld120Cap() {
        val target = twoPointHistory(100.5)
        val peers = (1..150).map { i -> twoPointHistory(i.toDouble()) }

        val stats = FinanceMath.computeCategoryPeerStats(target, peers)!!

        assertEquals(151, stats.totalPeers)
        assertEquals(151, stats.total1Y)
        // 50 peers beat 100.5%; with target included the unique rank is 51 of 151.
        assertEquals(51, stats.rank1Y)
        assertEquals(34, stats.topPercent1Y)
        assertEquals(75.5, stats.categoryAvg1Y!!, 1e-9)
    }

    @Test
    fun categoryPeerStatsReportPeriodSpecificTotalsWhenTargetLacksLongerHistory() {
        val end = LocalDate.of(2025, 1, 31)
        fun longHistory(annualReturnPercent: Double): List<NavPoint> {
            val rate = annualReturnPercent / 100.0
            return (0..60).map { offset ->
                val date = end.minusMonths((60 - offset).toLong())
                val years = offset / 12.0
                NavPoint(date, 100.0 * Math.pow(1.0 + rate, years))
            }
        }
        val target = twoPointHistory(10.0, end)
        val peers = listOf(
            twoPointHistory(15.0, end),
            longHistory(12.0),
            longHistory(8.0)
        )

        val stats = FinanceMath.computeCategoryPeerStats(target, peers)!!

        assertEquals(4, stats.totalPeers)
        assertEquals(4, stats.total1Y)
        assertEquals(3, stats.rank1Y)
        assertEquals(75, stats.topPercent1Y)
        assertEquals((15.0 + 12.0 + 8.0) / 3.0, stats.categoryAvg1Y!!, 1e-9)
        // Target has no 3Y/5Y history, so only the two long peers are ranked/averaged there.
        assertNull(stats.rank3Y)
        assertEquals(2, stats.total3Y)
        assertEquals(10.0, stats.categoryAvg3Y!!, 0.05)
        assertNull(stats.rank5Y)
        assertEquals(2, stats.total5Y)
        assertEquals(10.0, stats.categoryAvg5Y!!, 0.05)
    }

    @Test
    fun categoryPeerStatsDeduplicatePeerDatesWithLastWinsAndIgnoreNonPositiveNavs() {
        val target = twoPointHistory(10.0)
        val peer = listOf(
            NavPoint(LocalDate.of(2024, 1, 31), 100.0),
            NavPoint(LocalDate.of(2025, 1, 31), 120.0),
            NavPoint(LocalDate.of(2025, 1, 31), 130.0), // duplicate date: last wins -> +30%
            NavPoint(LocalDate.of(2025, 1, 15), 0.0), // non-positive ignored
            NavPoint(LocalDate.of(2025, 1, 20), -5.0) // non-positive ignored
        )

        val stats = FinanceMath.computeCategoryPeerStats(target, listOf(peer))!!

        assertEquals(2, stats.totalPeers)
        assertEquals(2, stats.total1Y)
        assertEquals(30.0, stats.categoryAvg1Y!!, 1e-9)
        assertEquals(2, stats.rank1Y)
        assertEquals(100, stats.topPercent1Y)
    }

    @Test
    fun returnSummaryOnSparseBaselineWindowsMatchesFullDailyHistory() {
        val end = LocalDate.of(2025, 1, 31)
        val start = LocalDate.of(2020, 1, 31)
        val full = generateSequence(start) { it.plusDays(1) }
            .takeWhile { !it.isAfter(end) }
            .mapIndexed { i, date -> NavPoint(date, 100.0 * Math.pow(1.12, i / 365.25)) }
            .toList()
        val targets = listOf(12L, 36L, 60L).map { months -> end.minusMonths(months) }
        val sparse = full.filter { point ->
            point.date == end || targets.any { target ->
                Math.abs(java.time.temporal.ChronoUnit.DAYS.between(target, point.date)) <=
                    com.pankajanand.historicalmf.domain.FinanceMath.MAX_PERIOD_BASELINE_STALENESS_DAYS
            }
        }

        val fullSummary = FinanceMath.calculateReturnsSummaryEndingOn(full, end)!!
        val sparseSummary = FinanceMath.calculateReturnsSummaryEndingOn(sparse, end)!!

        assertEquals(fullSummary.oneYear!!, sparseSummary.oneYear!!, 1e-9)
        assertEquals(fullSummary.threeYearsCagr!!, sparseSummary.threeYearsCagr!!, 1e-9)
        assertEquals(fullSummary.fiveYearsCagr!!, sparseSummary.fiveYearsCagr!!, 1e-9)
        assertTrue(sparse.size < full.size / 3)
    }

    @Test
    fun peerGroupsSplitIndexFundsByAssetClassAndSectoralFundsByTheme() {
        val indexDebtRaw = "Open Ended Schemes ( Index Funds - Debt Funds )"
        val indexEquityRaw = "Open Ended Schemes ( Index Funds - Equity Funds )"
        val indexHybridRaw = "Open Ended Schemes ( Index Funds - Hybrid Fund )"
        val indexOtherRaw = "Open Ended Schemes ( Other Scheme - Index Funds )"

        val debt = SebiCategories.peerGroupFor(indexDebtRaw, "Axis CRISIL-IBX Gilt Index Fund", "Axis Mutual Fund")
        val debtByName = SebiCategories.peerGroupFor(indexOtherRaw, "Tata Nifty G-Sec Dec 2029 Index Fund", "Tata Mutual Fund")
        val equity = SebiCategories.peerGroupFor(indexEquityRaw, "Groww Nifty 50 Index Fund", "Groww Mutual Fund")
        val equityByName = SebiCategories.peerGroupFor(indexOtherRaw, "UTI Nifty 50 Index Fund", "UTI Mutual Fund")
        val hybrid = SebiCategories.peerGroupFor(indexHybridRaw, "HDFC Nifty LargeMidcap250 Plus 8-13 yr G-sec 70:30 Index Fund", "HDFC Mutual Fund")
        val hybridByName = SebiCategories.peerGroupFor(indexOtherRaw, "Nifty LargeMidcap250 Plus 8-13 yr G-sec 70:30 Index Fund", "Test Mutual Fund")

        assertEquals(debt.key, debtByName.key)
        assertEquals(equity.key, equityByName.key)
        assertEquals(hybrid.key, hybridByName.key)
        assertNotEquals(debt.key, equity.key)
        assertNotEquals(debt.key, hybrid.key)
        assertNotEquals(equity.key, hybrid.key)
        assertEquals("Index Funds - Debt", debt.label)
        assertEquals("Index Funds - Equity (Broad Market)", equity.label)
        assertEquals("Index Funds - Hybrid", hybrid.label)

        val sectoralRaw = "Open Ended Schemes ( Equity Scheme - Sectoral/ Thematic )"
        val banking = SebiCategories.peerGroupFor(sectoralRaw, "HDFC Banking & Financial Services Fund", "HDFC Mutual Fund")
        val tech = SebiCategories.peerGroupFor(sectoralRaw, "HDFC Technology Fund", "HDFC Mutual Fund")
        val pharma = SebiCategories.peerGroupFor(sectoralRaw, "Nippon India Pharma Fund", "Nippon India Mutual Fund")
        val infra = SebiCategories.peerGroupFor(sectoralRaw, "HDFC Infrastructure Fund", "HDFC Mutual Fund")

        assertNotEquals(banking.key, tech.key)
        assertNotEquals(banking.key, pharma.key)
        assertNotEquals(tech.key, pharma.key)
        assertNotEquals(infra.key, banking.key)
        assertEquals("Sectoral / Thematic - Banking & Financial Services", banking.label)

        // AMC prefix "Bank of India" must not be mistaken for a banking-sector fund.
        val bankOfIndiaMfg = SebiCategories.peerGroupFor(
            sectoralRaw,
            "BANK OF INDIA MANUFACTURING & INFRASTRUCTURE FUND",
            "Bank of India Mutual Fund"
        )
        assertNotEquals(banking.key, bankOfIndiaMfg.key)

        // Quant AMC prefix must not force every Quant fund into the Quant strategy group.
        val quantBusinessCycle = SebiCategories.peerGroupFor(
            sectoralRaw,
            "Quant Business Cycle Fund",
            "Quant Mutual Fund"
        )
        val tataBusinessCycle = SebiCategories.peerGroupFor(
            sectoralRaw,
            "Tata Business Cycle Fund",
            "Tata Mutual Fund"
        )
        assertEquals(tataBusinessCycle.key, quantBusinessCycle.key)
        assertEquals("Sectoral / Thematic - Business Cycle & Special Opportunities", quantBusinessCycle.label)
        val quantStrategy = SebiCategories.peerGroupFor(sectoralRaw, "SBI Quant Fund", "SBI Mutual Fund")
        assertNotEquals(quantStrategy.key, quantBusinessCycle.key)

        val largeCap = SebiCategories.peerGroupFor(
            "Open Ended Schemes ( Equity Scheme - Large Cap Fund )",
            "HDFC Large Cap Fund",
            "HDFC Mutual Fund"
        )
        assertEquals("Large Cap Fund", largeCap.label)
    }

    @Test
    fun indexPeerGroupKeepsTargetMaturityDebtCombinationsOutOfHybridBucket() {
        val indexOtherRaw = "Open Ended Schemes ( Other Scheme - Index Funds )"
        val debtNames = listOf(
            "Nippon India Nifty AAA CPSE Bond Plus SDL - Apr 2027 Maturity 60:40 Index Fund",
            "SBI CPSE Bond Plus SDL Sep 2026 50:50 Index Fund",
            "Aditya Birla Sun Life Crisil IBX 60:40 SDL+AAA PSU-APR 2027 Index Fund",
            "DSP Nifty SDL Plus G-Sec Jun 2028 30:70 Index Fund",
            "HDFC NIFTY SDL Plus G-Sec Jun 2027 40:60 Index Fund"
        )
        debtNames.forEach { name ->
            val group = SebiCategories.peerGroupFor(indexOtherRaw, name, "Test Mutual Fund")
            assertEquals("Misclassified: $name", "Index Funds - Debt", group.label)
        }

        val hybridNames = listOf(
            "HDFC Nifty LargeMidcap250 Plus 8-13 yr G-sec 70:30 Index Fund",
            "Mirae Asset Nifty200 Momentum 30 Plus 8-13yr G-Sec 75:25 Index Fund",
            "Nifty Midcap150 Plus 8-13 yr G-Sec 70:30 Index Fund"
        )
        hybridNames.forEach { name ->
            val group = SebiCategories.peerGroupFor(indexOtherRaw, name, "Test Mutual Fund")
            assertEquals("Misclassified: $name", "Index Funds - Hybrid", group.label)
        }
    }

    @Test
    fun sectoralPeerGroupMatchesWholeWordsAndRecognisesExportsAndUsBluechip() {
        val sectoralRaw = "Open Ended Schemes ( Equity Scheme - Sectoral/ Thematic )"

        val exportsServices = SebiCategories.peerGroupFor(
            sectoralRaw,
            "ICICI Prudential Exports & Services Fund",
            "ICICI Prudential Mutual Fund"
        )
        assertEquals(
            "Sectoral / Thematic - Consumption, FMCG & Services",
            exportsServices.label
        )

        val exportOpportunities = SebiCategories.peerGroupFor(
            sectoralRaw,
            "HSBC India Export Opportunities Fund",
            "HSBC Mutual Fund"
        )
        assertEquals(
            "Sectoral / Thematic - Consumption, FMCG & Services",
            exportOpportunities.label
        )

        val usBluechip = SebiCategories.peerGroupFor(
            sectoralRaw,
            "ICICI Prudential US Bluechip Equity Fund",
            "ICICI Prudential Mutual Fund"
        )
        assertEquals("Sectoral / Thematic - International & MNC", usBluechip.label)
    }

    @Test
    fun sectoralPeerGroupRecognisesPluralConglomeratesAndCommaAcronym() {
        val sectoralRaw = "Open Ended Schemes ( Equity Scheme - Sectoral/ Thematic )"

        val conglomerates = SebiCategories.peerGroupFor(
            sectoralRaw,
            "Baroda BNP Paribas Business Conglomerates Fund",
            "Baroda BNP Paribas Mutual Fund"
        )
        assertEquals(
            "Sectoral / Thematic - Business Cycle & Special Opportunities",
            conglomerates.label
        )

        val comma = SebiCategories.peerGroupFor(
            sectoralRaw,
            "SBI COMMA Fund",
            "SBI Mutual Fund"
        )
        assertEquals("Sectoral / Thematic - Energy, Power & Resources", comma.label)
    }

    @Test
    fun indexEquityPeerGroupsSplitBroadSectorFactorAndOverseasFunds() {
        val equityRaw = "Open Ended Schemes ( Index Funds - Equity Funds )"
        val otherRaw = "Open Ended Schemes ( Other Scheme - Index Funds )"
        fun group(name: String, raw: String = equityRaw) =
            SebiCategories.peerGroupFor(raw, name, "Test Mutual Fund")

        val broad = listOf(
            group("Groww Nifty 50 Index Fund"),
            group("HDFC BSE Sensex Index Fund", otherRaw),
            group("SBI NIFTY INDEX FUND"),
            group("HDFC Nifty Midcap 150 Index Fund"),
            group("Zerodha CASE Nifty MidSmallcap400 50:50 Index Fund", otherRaw)
        )
        broad.forEach { assertEquals("Index Funds - Equity (Broad Market)", it.label) }
        assertEquals(1, broad.map { it.key }.toSet().size)

        val sector = listOf(
            group("HDFC Nifty Bank Index Fund"),
            group("Nippon India Nifty IT Index Fund"),
            group("Navi NiftyIT Index Fund"),
            group("ICICI Prudential Nifty Pharma Index Fund"),
            group("Tata Nifty500 Multicap India Manufacturing 50:30:20 Index Fund", otherRaw),
            group("Mirae Asset Nifty MidSmall IT and Telecom Index Fund"),
            group("Edelweiss MSCI India Domestic & World Healthcare 45 Index Fund")
        )
        sector.forEach { assertEquals("Index Funds - Equity (Sector & Thematic)", it.label) }
        assertEquals(1, sector.map { it.key }.toSet().size)
        assertNotEquals(broad.first().key, sector.first().key)

        val factor = listOf(
            group("Axis Nifty500 Momentum 50 Index Fund"),
            group("HDFC NIFTY50 Equal Weight Index Fund"),
            group("Bandhan Nifty Alpha 50 Index Fund"),
            group("DSP Nifty Top 10 Equal Weight Index Fund"),
            group("ICICI Prudential Nifty 200 Momentum 30 Index Fund")
        )
        factor.forEach { assertEquals("Index Funds - Equity (Factor & Strategy)", it.label) }
        assertEquals(1, factor.map { it.key }.toSet().size)
        assertNotEquals(broad.first().key, factor.first().key)
        assertNotEquals(sector.first().key, factor.first().key)

        val overseas = listOf(
            group("ICICI Prudential NASDAQ 100 Index Fund"),
            group("Motilal Oswal S&P 500 Index Fund")
        )
        overseas.forEach { assertEquals("Index Funds - Equity (Overseas)", it.label) }
        assertEquals(1, overseas.map { it.key }.toSet().size)
        assertNotEquals(broad.first().key, overseas.first().key)
        assertNotEquals(sector.first().key, overseas.first().key)
    }
}
