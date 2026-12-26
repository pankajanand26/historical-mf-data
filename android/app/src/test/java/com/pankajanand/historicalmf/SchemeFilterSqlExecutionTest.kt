package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.DATABASE_SCHEMA_SQL
import com.pankajanand.historicalmf.data.LATEST_NAVS_FOR_SCHEME_SQL
import com.pankajanand.historicalmf.data.NAV_ON_OR_AFTER_SQL
import com.pankajanand.historicalmf.data.REFRESH_LATEST_NAV_ALL_SQL
import com.pankajanand.historicalmf.data.firstValidNavRow
import com.pankajanand.historicalmf.data.NAV_ON_OR_BEFORE_SQL
import com.pankajanand.historicalmf.data.NAV_UPSERT_SQL
import com.pankajanand.historicalmf.data.buildCategoryPeerSchemesQuery
import com.pankajanand.historicalmf.data.buildMonthEndNavHistoriesQuery
import com.pankajanand.historicalmf.data.buildPeerReturnWindowsQuery
import com.pankajanand.historicalmf.data.buildPickerSchemeFilter
import com.pankajanand.historicalmf.data.buildSchemeCountQuery
import com.pankajanand.historicalmf.data.buildSchemeSearchQuery
import com.pankajanand.historicalmf.data.filterFuzzyCatalog
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SchemeFilter
import com.pankajanand.historicalmf.domain.SortOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import com.pankajanand.historicalmf.domain.SebiCategories
import java.io.IOException
import java.time.LocalDate
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Executes the exact production picker SQL (schema, count, search) against a real SQLite
 * database via Python's stdlib sqlite3. Skips only if Python/sqlite3 is unavailable.
 */
class SchemeFilterSqlExecutionTest {

    private data class SqlResult(val columns: List<String>, val rows: List<List<String>>)

    private val schemes = listOf(
        Scheme(schemeCode = 1, schemeName = "Alpha Growth Fund", amc = "Alpha AMC", category = "Equity", plan = "Direct", optionType = "Growth", latestNav = 15.0, prevNav = 14.0),
        Scheme(schemeCode = 2, schemeName = "Beta Growth Fund", amc = "Beta AMC", category = "Equity", plan = "Direct", optionType = "Growth", latestNav = 12.0, prevNav = 11.0),
        Scheme(schemeCode = 3, schemeName = "Gamma Growth Fund", amc = "Gamma AMC", category = "Equity", plan = "Direct", optionType = "Growth", latestNav = 13.0, prevNav = 14.0),
        Scheme(schemeCode = 4, schemeName = "Delta IDCW Fund", amc = "Delta AMC", category = "Equity", plan = "Direct", optionType = "IDCW", latestNav = 20.0, prevNav = 21.0),
        Scheme(schemeCode = 5, schemeName = "Echo Growth Fund", amc = "Echo AMC", category = "Debt", plan = "Direct", optionType = "Growth", latestNav = 12.0, prevNav = 11.0),
        Scheme(schemeCode = 6, schemeName = "Zeta Growth Fund", amc = "Zeta AMC", category = "", plan = "Direct", optionType = " growth ", latestNav = 13.0, prevNav = 14.0),
        Scheme(schemeCode = 7, schemeName = "Eta Bonus Fund", amc = "Eta AMC", category = "Equity", plan = "Direct", optionType = "Bonus", latestNav = 25.0, prevNav = 26.0)
    )

    private val navCounts = mapOf(1 to 15, 2 to 12, 3 to 5, 4 to 20, 5 to 12, 6 to 13, 7 to 25)

    private fun sqlLiteral(value: String): String = "'" + value.replace("'", "''") + "'"

    private val seedSql: List<String> = buildList {
        for (s in schemes) {
            add(
                "INSERT INTO scheme_data (scheme_code, scheme_name, amc, category, plan, option_type, latest_nav, prev_nav) " +
                    "VALUES (${s.schemeCode}, ${sqlLiteral(s.schemeName)}, ${sqlLiteral(s.amc)}, ${sqlLiteral(s.category)}, ${sqlLiteral(s.plan)}, ${sqlLiteral(s.optionType)}, ${s.latestNav}, ${s.prevNav})"
            )
        }
        add("INSERT INTO watchlist (scheme_code, added_at) VALUES (2, 1)")
        add("INSERT INTO compare_list (scheme_code, added_at) VALUES (5, 1)")
        val baseDate = LocalDate.of(2025, 1, 1)
        for ((code, count) in navCounts) {
            for (day in 1..count) {
                val date = baseDate.plusDays((day - 1).toLong())
                add("INSERT INTO nav_data (scheme_code, date, nav) VALUES ($code, '$date', 10.0)")
            }
        }
    }

    @Test
    fun minNavPointsCountSearchAndFuzzySetMatchRealSqlite() {
        val filter = SchemeFilter(
            optionType = "Growth",
            minNavPoints = 12,
            sortByNavPointsDesc = true
        )
        val results = querySqlite(
            listOf(
                buildSchemeCountQuery(filter, emptyList()),
                buildSchemeSearchQuery(filter, limit = 100, offset = 0, matchedCategories = emptyList())
            )
        )

        assertEquals("4", results[0].rows.single().single())
        assertEquals(listOf("1", "6", "2", "5"), results[1].rows.map { it[0] })
        assertEquals(results[0].rows.single().single().toInt(), results[1].rows.size)

        // Typed query path uses fuzzy ranking with the same minNavPoints threshold.
        val pickerFilter = buildPickerSchemeFilter(query = "Growth Fund", withHistoryOnly = true, growthOnly = true)
        assertEquals(12, pickerFilter.minNavPoints)
        assertEquals(false, pickerFilter.sortByNavPointsDesc)
        val fuzzy = filterFuzzyCatalog(schemes, pickerFilter, navCounts, matchedCategories = null)
        assertEquals(setOf("1", "2", "5", "6"), fuzzy.map { it.schemeCode.toString() }.toSet())
        assertEquals(results[1].rows.map { it[0] }.toSet(), fuzzy.map { it.schemeCode.toString() }.toSet())

        // Pagination slice of the same ordering: [1, 6, 2, 5] -> offset 2, limit 2.
        val page = querySqlite(
            listOf(buildSchemeSearchQuery(filter, limit = 2, offset = 2, matchedCategories = emptyList()))
        )
        assertEquals(listOf("2", "5"), page[0].rows.map { it[0] })
    }

    @Test
    fun defaultAndLikePlanAmcFiltersExecuteAgainstSqlite() {
        val defaultFilter = SchemeFilter()
        val defaultResults = querySqlite(
            listOf(
                buildSchemeCountQuery(defaultFilter, emptyList()),
                buildSchemeSearchQuery(defaultFilter, 100, 0, emptyList())
            )
        )
        assertEquals("7", defaultResults[0].rows.single().single())
        assertEquals(
            listOf("1", "2", "4", "5", "7", "3", "6"),
            defaultResults[1].rows.map { it[0] }
        )
        assertEquals(defaultResults[0].rows.single().single().toInt(), defaultResults[1].rows.size)

        // Watchlist/compare joins are populated for codes 2 and 5 in the seed.
        val watchIdx = defaultResults[1].columns.indexOf("is_watch")
        val compIdx = defaultResults[1].columns.indexOf("is_comp")
        val byCode = defaultResults[1].rows.associateBy { it[0] }
        assertEquals("1", byCode.getValue("2")[watchIdx])
        assertEquals("1", byCode.getValue("5")[compIdx])
        assertEquals("0", byCode.getValue("1")[watchIdx])
        assertEquals("0", byCode.getValue("1")[compIdx])

        val like = querySqlite(
            listOf(buildSchemeSearchQuery(SchemeFilter(query = "Alpha"), 100, 0, emptyList()))
        )
        assertEquals("Alpha Growth Fund", like[0].rows.single()[1])

        val planAmc = querySqlite(
            listOf(
                buildSchemeSearchQuery(
                    SchemeFilter(plan = "Direct", amc = "Beta AMC"),
                    100,
                    0,
                    emptyList()
                )
            )
        )
        assertEquals(listOf("2"), planAmc[0].rows.map { it[0] })
    }

    @Test
    fun emptyMatchedCategoriesYieldZeroRowsInSql() {
        val filter = SchemeFilter(category = "Equity")
        val results = querySqlite(
            listOf(
                buildSchemeCountQuery(filter, emptyList()),
                buildSchemeSearchQuery(filter, 100, 0, emptyList())
            )
        )
        assertEquals("0", results[0].rows.single().single())
        assertTrue("expected no rows but was ${results[1].rows}", results[1].rows.isEmpty())
    }

    @Test
    fun categoryPredicateMatchesFuzzyRawCategoryFiltering() {
        // Production resolver maps SEBI names to raw AMFI category strings. The seed
        // below uses simplified category labels, so the SQL/fuzzy parity part uses the
        // equivalent matched list; the blank-category part goes through the resolver.
        val realisticRaw = listOf(
            "Open Ended Schemes ( Equity Scheme - Flexi Cap Fund )",
            "Open Ended Schemes ( Debt Scheme - Liquid Fund )",
            ""
        )
        assertEquals(
            listOf("Open Ended Schemes ( Equity Scheme - Flexi Cap Fund )"),
            SebiCategories.matchingRawCategories(realisticRaw, "Flexi Cap Fund", null)
        )
        val allRaw = listOf("Equity", "Debt", "")
        val matchedCategories = listOf("Equity")
        val sqlFilter = SchemeFilter(category = "Equity")
        val results = querySqlite(
            listOf(buildSchemeSearchQuery(sqlFilter, 100, 0, matchedCategories))
        )
        assertEquals(setOf("1", "2", "3", "4", "7"), results[0].rows.map { it[0] }.toSet())

        val fuzzyFilter = SchemeFilter(query = "Fund", category = "Equity")
        val fuzzy = filterFuzzyCatalog(schemes, fuzzyFilter, navCounts, matchedCategories.toSet())
        assertEquals(setOf("1", "2", "3", "4", "7"), fuzzy.map { it.schemeCode.toString() }.toSet())

        // Blank raw category classifies as "Other Schemes" and must be included end-to-end.
        val otherMatched = SebiCategories.matchingRawCategories(
            allRawCategories = allRaw,
            sebiCategoryName = "Other Schemes",
            sebiGroup = null
        )
        assertEquals(listOf(""), otherMatched)
        val otherResults = querySqlite(
            listOf(
                buildSchemeSearchQuery(
                    SchemeFilter(category = "Other Schemes"),
                    100,
                    0,
                    otherMatched
                )
            )
        )
        assertEquals(listOf("6"), otherResults[0].rows.map { it[0] })
    }

    @Test
    fun dayChangeGrowthOnlyPredicateMatchesFuzzyWithTrimmedOption() {
        val sqlFilter = SchemeFilter(sort = SortOption.DAY_CHANGE_DESC)
        val results = querySqlite(
            listOf(buildSchemeSearchQuery(sqlFilter, 100, 0, emptyList()))
        )
        assertEquals(setOf("1", "2", "3", "5", "6"), results[0].rows.map { it[0] }.toSet())
        // Ordering: +9.09% (Beta, Echo by name), +7.14% (Alpha), -7.14% (Gamma, Zeta).
        assertEquals(listOf("2", "5", "1", "3", "6"), results[0].rows.map { it[0] })

        val fuzzyFilter = SchemeFilter(query = "Fund", sort = SortOption.DAY_CHANGE_DESC)
        val fuzzy = filterFuzzyCatalog(schemes, fuzzyFilter, navCounts, matchedCategories = null)
        assertEquals(setOf("1", "2", "3", "5", "6"), fuzzy.map { it.schemeCode.toString() }.toSet())

        // Ascending day-change and NAV sorts execute with the same Growth predicate.
        val ascNav = querySqlite(
            listOf(
                buildSchemeSearchQuery(
                    SchemeFilter(sort = SortOption.DAY_CHANGE_ASC),
                    100,
                    0,
                    emptyList()
                ),
                buildSchemeSearchQuery(
                    SchemeFilter(sort = SortOption.NAV_DESC),
                    100,
                    0,
                    emptyList()
                )
            )
        )
        assertEquals(listOf("3", "6", "1", "2", "5"), ascNav[0].rows.map { it[0] })
        // NAV_DESC is not Growth-restricted (only 1D day sorts are): Bonus 25, IDCW 20 first.
        assertEquals(listOf("7", "4", "1", "3", "6", "2", "5"), ascNav[1].rows.map { it[0] })
    }

    @Test
    fun categoryPeerQueryReturnsAllPeersWithoutTruncation() {
        val rawCategory = "Open Ended Schemes ( Equity Scheme - Flexi Cap Fund )"
        val extraSql = buildList {
            for (i in 1..130) {
                val code = 5000 + i
                add(
                    "INSERT INTO scheme_data (scheme_code, scheme_name, amc, category, plan, option_type, latest_nav, prev_nav) " +
                        "VALUES ($code, 'Peer Fund $i', 'Peer AMC', ${sqlLiteral(rawCategory)}, 'Direct', 'Growth', 10.0, 9.0)"
                )
                for (day in 1..5) {
                    add("INSERT INTO nav_data (scheme_code, date, nav) VALUES ($code, '${LocalDate.of(2025, 1, day)}', 10.0)")
                }
            }
        }
        val query = buildCategoryPeerSchemesQuery(
            rawCategories = listOf(rawCategory),
            optionType = "Growth",
            plan = "Direct",
            minPoints = 5
        )

        val results = querySqlite(listOf(query), extraSql)

        assertEquals(130, results[0].rows.size)
    }

    @Test
    fun monthEndNavHistoriesQueryReturnsOnlyLastPositiveNavPerMonth() {
        val code = 6001
        val extraSql = buildList {
            for (date in listOf("2024-12-31", "2025-01-05", "2025-01-20", "2025-02-27")) {
                add("INSERT INTO nav_data (scheme_code, date, nav) VALUES ($code, '$date', 100.0)")
            }
            add("INSERT INTO nav_data (scheme_code, date, nav) VALUES ($code, '2025-01-31', 0.0)")
        }
        val finiteSql = listOf(
            // +Inf at month-end must not win; a large finite NAV (1.5e308) must be included.
            "INSERT INTO nav_data (scheme_code, date, nav) VALUES ($code, '2025-03-30', 1.5e308)",
            "INSERT INTO nav_data (scheme_code, date, nav) VALUES ($code, '2025-03-31', 1e999)"
        )
        val query = buildMonthEndNavHistoriesQuery(listOf(code))

        val results = querySqlite(listOf(query), extraSql + finiteSql)

        assertEquals(
            listOf("2024-12-31", "2025-01-20", "2025-02-27", "2025-03-30"),
            results[0].rows.map { it[1] }
        )
    }

    @Test
    fun peerReturnWindowsQueryReturnsOnlyCommonEndAndBaselineCandidateRows() {
        val code = 6002
        val rows = listOf(
            "2019-12-01" to 100.0, // before 5Y ±45d window
            "2019-12-31" to 101.0, // inside 5Y window
            "2020-01-31" to 102.0, // exact 5Y target
            "2022-01-15" to 103.0, // inside 3Y window
            "2022-06-15" to 104.0, // between windows
            "2023-12-16" to 104.5, // one day before 1Y window (target 2024-01-31 minus 45d)
            "2023-12-17" to 104.6, // exact 1Y window start
            "2024-01-31" to 105.0, // exact 1Y target
            "2024-02-01" to 0.0, // non-positive ignored
            "2024-03-10" to 106.0, // inside 1Y window
            "2024-03-16" to 106.5, // exact 1Y window end (target plus 45d)
            "2024-03-17" to 106.6, // one day after 1Y window
            "2024-04-01" to 107.0, // after 1Y ±45d window
            "2025-01-31" to 108.0 // exact common end
        )
        val extraSql = rows.map { (date, nav) ->
            "INSERT INTO nav_data (scheme_code, date, nav) VALUES ($code, '$date', $nav)"
        } + listOf(
            // +Inf inside the 1Y window must be excluded; a large finite NAV (1.5e308)
            // inside the same window must be included.
            "INSERT INTO nav_data (scheme_code, date, nav) VALUES ($code, '2024-01-15', 1e999)",
            "INSERT INTO nav_data (scheme_code, date, nav) VALUES ($code, '2024-02-15', 1.5e308)"
        )
        val query = buildPeerReturnWindowsQuery(
            schemeCodes = listOf(code),
            commonEnd = LocalDate.of(2025, 1, 31),
            toleranceDays = 45L
        )

        val results = querySqlite(listOf(query), extraSql)

        assertEquals(
            listOf(
                "2019-12-31", "2020-01-31", "2022-01-15", "2023-12-17",
                "2024-01-31", "2024-02-15", "2024-03-10", "2024-03-16", "2025-01-31"
            ),
            results[0].rows.map { it[1] }
        )
    }

    @Test
    fun duplicateNavDatesUseLastWriteWinsAtStorageBoundary() {
        val results = querySqlite(
            queries = listOf(
                "SELECT nav, COUNT(*) FROM nav_data WHERE scheme_code = 1 AND date = '2025-01-01' GROUP BY date" to emptyArray()
            ),
            extraSeedSql = listOf(
                navUpsertLiteral(1, "2025-01-01", 777.0),
                navUpsertLiteral(1, "2025-01-01", 888.0)
            )
        )
        assertEquals(listOf("888.0", "1"), results[0].rows.single())
    }

    @Test
    fun navOnOrAfterDateQueriesSkipInvalidRows() {
        val results = querySqlite(
            queries = listOf(
                (NAV_ON_OR_AFTER_SQL to arrayOf("99", "2025-01-02")),
                (NAV_ON_OR_BEFORE_SQL to arrayOf("99", "2025-01-04"))
            ),
            extraSeedSql = listOf(
                "INSERT INTO nav_data (scheme_code, date, nav) VALUES (99, '2025-01-01', 99.0)",
                "INSERT INTO nav_data (scheme_code, date, nav) VALUES (99, '2025-01-02', 0.0)",
                // Unparseable date sorting before any later valid row: must be skipped, not LIMIT-consumed.
                "INSERT INTO nav_data (scheme_code, date, nav) VALUES (99, '2025-01-02x', 50.0)",
                "INSERT INTO nav_data (scheme_code, date, nav) VALUES (99, '2025-01-03', -1.0)",
                "INSERT INTO nav_data (scheme_code, date, nav) VALUES (99, '2025-01-04', 1e999)",
                "INSERT INTO nav_data (scheme_code, date, nav) VALUES (99, '2025-01-05', 123.0)",
                "INSERT INTO nav_data (scheme_code, date, nav) VALUES (99, '2025-01-06', 1.5e308)"
            )
        )
        // Raw SQL rows prove the SQL predicates exclude 0/negative/+Inf while passing the
        // unparseable-date row through for the Kotlin helper to skip.
        assertEquals(
            listOf(listOf("2025-01-02x", "50.0"), listOf("2025-01-05", "123.0"), listOf("2025-01-06", "1.5e+308")),
            results[0].rows
        )
        assertEquals(
            listOf(listOf("2025-01-02x", "50.0"), listOf("2025-01-01", "99.0")),
            results[1].rows
        )
        // Production acceptance: scan rows until the first parseable date with a usable NAV.
        assertEquals(
            LocalDate.of(2025, 1, 5) to 123.0,
            firstValidNavRow(results[0].rows.asSequence().map { it[0] to it[1].toDouble() })
        )
        assertEquals(
            LocalDate.of(2025, 1, 1) to 99.0,
            firstValidNavRow(results[1].rows.asSequence().map { it[0] to it[1].toDouble() })
        )
        assertTrue(results[0].columns == listOf("date", "nav"))
    }

    @Test
    fun firstValidNavRowSkipsInvalidNavsAndDates() {
        val rows = sequenceOf(
            "2025-01-01" to 0.0,
            "2025-01-02" to -1.0,
            "2025-01-03" to Double.NaN,
            "2025-01-04" to Double.POSITIVE_INFINITY,
            "not-a-date" to 10.0,
            "2025-01-05" to 42.0
        )
        assertEquals(LocalDate.of(2025, 1, 5) to 42.0, firstValidNavRow(rows))
        assertNull(firstValidNavRow(sequenceOf("2025-01-01" to 0.0, "bad" to Double.NaN)))
    }

    @Test
    fun refreshLatestNavQueriesSkipInvalidRows() {
        val results = querySqlite(
            queries = listOf(
                "SELECT latest_date, latest_nav, prev_nav FROM scheme_data WHERE scheme_code = 77" to emptyArray(),
                (LATEST_NAVS_FOR_SCHEME_SQL to arrayOf("77"))
            ),
            extraSeedSql = listOf(
                "INSERT INTO scheme_data (scheme_code, scheme_name) VALUES (77, 'Legacy Fund')",
                "INSERT INTO nav_data (scheme_code, date, nav) VALUES (77, '2025-01-01', 100.0)",
                "INSERT INTO nav_data (scheme_code, date, nav) VALUES (77, '2025-01-02', 110.0)",
                "INSERT INTO nav_data (scheme_code, date, nav) VALUES (77, '2025-01-03', 1e999)",
                "INSERT INTO nav_data (scheme_code, date, nav) VALUES (77, '2025-01-04', 0.0)",
                "INSERT INTO nav_data (scheme_code, date, nav) VALUES (77, '2025-01-05', -5.0)",
                REFRESH_LATEST_NAV_ALL_SQL
            )
        )
        assertEquals(listOf("2025-01-02", "110.0", "100.0"), results[0].rows.single())
        assertEquals(
            listOf(listOf("2025-01-02", "110.0"), listOf("2025-01-01", "100.0")),
            results[1].rows
        )
    }

    private fun navUpsertLiteral(schemeCode: Int, date: String, nav: Double): String {
        val normalized = NAV_UPSERT_SQL.replace(Regex("""\s+"""), " ").trim()
        assertTrue(
            "NAV_UPSERT_SQL must be INSERT OR REPLACE INTO nav_data (scheme_code, date, nav) VALUES ...",
            normalized.startsWith(
                "INSERT OR REPLACE INTO nav_data (scheme_code, date, nav) VALUES"
            )
        )
        val placeholders = Regex("""\(\s*\?\s*,\s*\?\s*,\s*\?\s*\)""")
        val match = placeholders.find(NAV_UPSERT_SQL)
        assertTrue("NAV_UPSERT_SQL must contain a (?, ?, ?) tuple for test binding", match != null)
        val bound = NAV_UPSERT_SQL.replaceRange(match!!.range, "($schemeCode, '$date', $nav)")
        assertTrue("NAV_UPSERT_SQL placeholder replacement must change the SQL", bound != NAV_UPSERT_SQL)
        return bound
    }

    private fun b64(value: String): String =
        Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun unb64(value: String): String =
        String(Base64.getDecoder().decode(value), Charsets.UTF_8).removePrefix("V")

    private fun querySqlite(
        queries: List<Pair<String, Array<String>>>,
        extraSeedSql: List<String> = emptyList()
    ): List<SqlResult> {
        val payload = buildString {
            for (sql in DATABASE_SCHEMA_SQL + seedSql + extraSeedSql) appendLine("E\t${b64(sql)}")
            for ((sql, args) in queries) {
                append("Q\t${b64(sql)}")
                for (arg in args) append("\t${b64(arg)}")
                appendLine()
            }
        }
        val process = try {
            ProcessBuilder("python3", "-c", PYTHON_HELPER)
                .redirectErrorStream(true)
                .start()
        } catch (_: IOException) {
            assumeTrue("python3 with sqlite3 is required for SQL execution tests", false)
            return emptyList()
        }
        // Drain stdout/stderr (merged) concurrently while writing stdin so a full
        // pipe buffer can never deadlock, and bound the helper with a timeout.
        val outputHolder = arrayOfNulls<String>(1)
        val reader = Thread {
            outputHolder[0] = process.inputStream.bufferedReader(Charsets.UTF_8).readText()
        }
        reader.start()
        process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write(payload)
        }
        val finished = process.waitFor(30, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            reader.join(5000)
            fail("SQLite helper timed out after 30s:\n${outputHolder[0].orEmpty()}")
        }
        reader.join()
        val exit = process.exitValue()
        val output = outputHolder[0].orEmpty()
        if (exit != 0) {
            if (output.contains("No module named") && output.contains("sqlite3")) {
                assumeTrue("python3 sqlite3 module unavailable", false)
                return emptyList()
            }
            fail("SQLite helper failed (exit $exit):\n$output")
        }

        val results = mutableListOf<SqlResult>()
        var columns: List<String>? = null
        var rows = mutableListOf<List<String>>()
        for (line in output.lines()) {
            when {
                line == "EOR" -> {
                    columns?.let { results.add(SqlResult(it, rows)) }
                    columns = null
                    rows = mutableListOf()
                }
                line.startsWith("C\t") -> {
                    columns = line.split('\t').drop(1).map(::unb64)
                }
                line.startsWith("R\t") -> {
                    rows.add(line.split('\t').drop(1).map(::unb64))
                }
            }
        }
        assertEquals(queries.size, results.size)
        return results
    }

    companion object {
        private val PYTHON_HELPER = """
            import sys, sqlite3, base64
            con = sqlite3.connect(':memory:')
            cur = con.cursor()
            def enc(v):
                return base64.b64encode(('V' + v).encode('utf-8')).decode('ascii')
            for raw in sys.stdin:
                line = raw.rstrip('\n')
                if not line:
                    continue
                parts = line.split('\t')
                kind = parts[0]
                if kind == 'E':
                    cur.execute(base64.b64decode(parts[1]).decode('utf-8'))
                elif kind == 'Q':
                    sql = base64.b64decode(parts[1]).decode('utf-8')
                    args = [base64.b64decode(p).decode('utf-8') for p in parts[2:]]
                    cur.execute(sql, args)
                    cols = [d[0] for d in cur.description]
                    print('C\t' + '\t'.join(enc(c) for c in cols))
                    for row in cur.fetchall():
                        print('R\t' + '\t'.join(enc('' if v is None else str(v)) for v in row))
                    print('EOR')
            con.commit()
        """.trimIndent()
    }
}
