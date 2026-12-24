package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.AmfiCsvParser
import com.pankajanand.historicalmf.domain.ParsedNavRecord
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream

class AmfiCsvParserTest {

    @Test
    fun parsesLegacyAmfiSchema() {
        val sample = """
            Scheme Code;Scheme Name;ISIN Div Payout/ISIN Growth;ISIN Div Reinvestment;Net Asset Value;Repurchase Price;Sale Price;Date

            Open Ended Schemes ( Equity Scheme - Multi Cap Fund )

            HDFC Mutual Fund
            118955;HDFC Flexi Cap Fund - Direct Plan - Growth Option;INF179K01UT0;;1234.5678;;;02-Jan-2025
            118956;HDFC Flexi Cap Fund - Direct Plan - IDCW;INF179K01UU8;INF179K01UV6;N.A.;;;02-Jan-2025
        """.trimIndent()

        val parsed = mutableListOf<ParsedNavRecord>()
        val count = AmfiCsvParser.parseStream(ByteArrayInputStream(sample.toByteArray()), { parsed.addAll(it) })
        assertEquals(1, count)
        val r = parsed.first()
        assertEquals(118955, r.schemeCode)
        assertEquals("HDFC Mutual Fund", r.amc)
        assertEquals("Open Ended Schemes ( Equity Scheme - Multi Cap Fund )", r.category)
        assertEquals("Direct", r.plan)
        assertEquals("Growth", r.optionType)
        assertEquals("INF179K01UT0", r.isinPayout)
        assertEquals(1234.5678, r.nav, 1e-6)
        assertEquals("2025-01-02", r.date)
    }

    @Test
    fun parsesNew2026AmfiSchemaWithPlanAndOption() {
        val sample = """
            Scheme Code;Scheme Name;Plan;Option;ISIN Div Payout/ISIN Growth;ISIN Div Reinvestment;Net Asset Value;Date

            Open Ended Schemes ( Equity Scheme - Multi Cap Fund )

            Aditya Birla Sun Life Mutual Fund
            148921;Aditya Birla Sun Life Multi-Cap Fund;Direct Plan;GROWTH;INF209KB1Y49;;23.42;21-Dec-2026
            148918;Aditya Birla Sun Life Multi-Cap Fund;Regular Plan;IDCW Payout;INF209KB1Y23;INF209KB1Y31;17.90;21-Dec-2026
        """.trimIndent()

        val parsed = mutableListOf<ParsedNavRecord>()
        val count = AmfiCsvParser.parseStream(ByteArrayInputStream(sample.toByteArray()), { parsed.addAll(it) })
        assertEquals(2, count)

        assertEquals(148921, parsed[0].schemeCode)
        assertEquals("Direct", parsed[0].plan)
        assertEquals("Growth", parsed[0].optionType)
        assertEquals("INF209KB1Y49", parsed[0].isinPayout)
        assertEquals(23.42, parsed[0].nav, 1e-6)
        assertEquals("2026-12-21", parsed[0].date)

        assertEquals(148918, parsed[1].schemeCode)
        assertEquals("Regular", parsed[1].plan)
        assertEquals("IDCW", parsed[1].optionType)
        assertEquals("INF209KB1Y31", parsed[1].isinReinvestment)
    }

    @Test
    fun parsesNormalizedSeedSchema() {
        val sample = """
            scheme_code;scheme_name;amc;category;plan;option;isin_payout;isin_reinvestment;nav;date
            120716;UTI Nifty 50 Index Fund;UTI Mutual Fund;Open Ended Schemes ( Other Scheme - Index Funds );Direct Plan;Growth;INF789F01XA0;;165.4321;2026-12-21
        """.trimIndent()

        val parsed = mutableListOf<ParsedNavRecord>()
        val count = AmfiCsvParser.parseStream(ByteArrayInputStream(sample.toByteArray()), { parsed.addAll(it) })
        assertEquals(1, count)
        assertEquals(120716, parsed[0].schemeCode)
        assertEquals("UTI Mutual Fund", parsed[0].amc)
        assertEquals("Direct", parsed[0].plan)
        assertEquals("Growth", parsed[0].optionType)
        assertEquals(165.4321, parsed[0].nav, 1e-6)
        assertEquals("2026-12-21", parsed[0].date)
    }

    @Test
    fun classifyOptionPrefersExplicitOptionOverNameTokens() {
        // Bonus plan of a fund whose name contains "Growth" (catalog codes 100376/118665)
        assertEquals("Bonus", AmfiCsvParser.classifyOption("Bonus Option", "Nippon India Growth Mid Cap Fund"))
        // Growth plan of a "Dividend Yield" fund (26 catalog schemes)
        assertEquals("Growth", AmfiCsvParser.classifyOption("GROWTH", "Aditya Birla Sun Life Dividend Yield Fund"))
        assertEquals("IDCW", AmfiCsvParser.classifyOption("Income Distribution cum Capital Withdrawal", "Some Fund"))
        assertEquals("IDCW", AmfiCsvParser.classifyOption("IDCW Payout", "Some Growth Fund"))
        // Blank/uninformative option falls back to the name (legacy schema)
        assertEquals("Growth", AmfiCsvParser.classifyOption("", "HDFC Flexi Cap Fund - Direct Plan - Growth Option"))
        assertEquals("IDCW", AmfiCsvParser.classifyOption("", "HDFC Flexi Cap Fund - Direct Plan - IDCW"))
        assertEquals("Other", AmfiCsvParser.classifyOption("", "Plain Fund"))
        // Legacy full-name rows (no Option column, e.g. NAVAll.txt): the trailing option
        // segment wins over generic fund-name tokens such as "Dividend Yield"/"Growth".
        assertEquals("Growth", AmfiCsvParser.classifyOption("", "HDFC Dividend Yield Fund - Regular Plan - Growth Option"))
        assertEquals("IDCW", AmfiCsvParser.classifyOption("", "HDFC Dividend Yield Fund - Regular Plan - IDCW Option"))
        assertEquals("Bonus", AmfiCsvParser.classifyOption("", "Nippon India Growth Mid Cap Fund - Direct Plan - Bonus Option"))
        assertEquals("IDCW", AmfiCsvParser.classifyOption("", "Some Fund - Direct Plan - Income Distribution cum Capital Withdrawal"))
    }
}
