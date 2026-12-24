package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.FuzzySearch
import com.pankajanand.historicalmf.domain.Scheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FuzzySearchTest {

    private val sampleSchemes = listOf(
        Scheme(
            schemeCode = 118989,
            schemeName = "HDFC Mid-Cap Fund",
            amc = "HDFC Mutual Fund",
            category = "Open Ended Schemes ( Equity Scheme - Mid Cap Fund )",
            plan = "Direct",
            optionType = "Growth",
            isinPayout = "INF179K01XQ0"
        ),
        Scheme(
            schemeCode = 118834,
            schemeName = "Mirae Asset Large & Midcap Fund",
            amc = "Mirae Asset Mutual Fund",
            category = "Open Ended Schemes ( Equity Schemes - Large & Mid Cap Fund )",
            plan = "Direct",
            optionType = "Growth",
            isinPayout = "INF769K01BI1"
        ),
        Scheme(
            schemeCode = 120586,
            schemeName = "ICICI Prudential Large Cap Fund (erstwhile Bluechip Fund)",
            amc = "ICICI Prudential Mutual Fund",
            category = "Open Ended Schemes ( Equity Scheme - Large Cap Fund )",
            plan = "Direct",
            optionType = "Growth",
            isinPayout = "INF109K016L0"
        ),
        Scheme(
            schemeCode = 148921,
            schemeName = "Aditya Birla Sun Life Multi-Cap Fund",
            amc = "Aditya Birla Sun Life Mutual Fund",
            category = "Open Ended Schemes ( Equity Scheme - Multi Cap Fund )",
            plan = "Direct",
            optionType = "Growth",
            isinPayout = "INF209KB1Y49"
        ),
        Scheme(
            schemeCode = 120716,
            schemeName = "UTI Nifty 50 Index Fund",
            amc = "UTI Mutual Fund",
            category = "Open Ended Schemes ( Other Scheme - Index Funds )",
            plan = "Direct",
            optionType = "Growth",
            isinPayout = "INF789F01XA0"
        ),
        Scheme(
            schemeCode = 122639,
            schemeName = "Parag Parikh Flexi Cap Fund",
            amc = "PPFAS Mutual Fund",
            category = "Open Ended Schemes ( Equity Scheme - Flexi Cap Fund )",
            plan = "Direct",
            optionType = "Growth",
            isinPayout = "INF879O01027"
        )
    )

    @Test
    fun handlesHyphensAndCompactSpacing() {
        val r1 = FuzzySearch.filterAndRank(sampleSchemes, "hdfc mid cap")
        assertEquals(118989, r1.first().schemeCode)

        val r2 = FuzzySearch.filterAndRank(sampleSchemes, "hdfc midcap")
        assertEquals(118989, r2.first().schemeCode)

        val r3 = FuzzySearch.filterAndRank(sampleSchemes, "uti nifty50")
        assertEquals(120716, r3.first().schemeCode)
    }

    @Test
    fun handlesAmpersandAndParenthesesAndWordOrder() {
        val r1 = FuzzySearch.filterAndRank(sampleSchemes, "mirae large and midcap")
        assertEquals(118834, r1.first().schemeCode)

        val r2 = FuzzySearch.filterAndRank(sampleSchemes, "bluechip icici")
        assertEquals(120586, r2.first().schemeCode)

        val r3 = FuzzySearch.filterAndRank(sampleSchemes, "absl multicap")
        assertEquals(148921, r3.first().schemeCode)
    }

    @Test
    fun handlesTyposAndTranspositions() {
        val r1 = FuzzySearch.filterAndRank(sampleSchemes, "paragh parikh flxei")
        assertEquals(122639, r1.first().schemeCode)

        val r2 = FuzzySearch.filterAndRank(sampleSchemes, "hdcf midcp")
        assertTrue(r2.any { it.schemeCode == 118989 })
    }

    @Test
    fun historyTiebreakPrefersMoreNavPointsForEqualRelevance() {
        val schemes = listOf(
            Scheme(schemeCode = 1, schemeName = "Test Fund", plan = "Direct", optionType = "Growth"),
            Scheme(schemeCode = 2, schemeName = "Test Fund", plan = "Direct", optionType = "Growth")
        )
        val counts = mapOf(1 to 10, 2 to 100)

        val plain = FuzzySearch.filterAndRank(schemes, "test fund")
        assertEquals(1, plain.first().schemeCode)

        val historyFirst = FuzzySearch.filterAndRank(
            schemes = schemes,
            rawQuery = "test fund",
            navCounts = counts,
            sortByHistoryDesc = true
        )
        assertEquals(2, historyFirst.first().schemeCode)
    }

    @Test
    fun exactCodeAndIsinRankFirst() {
        val rCode = FuzzySearch.filterAndRank(sampleSchemes, "120716")
        assertEquals(120716, rCode.first().schemeCode)

        val rIsin = FuzzySearch.filterAndRank(sampleSchemes, "inf879o01027")
        assertEquals(122639, rIsin.first().schemeCode)
    }
}
