package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.DATABASE_SCHEMA_SQL
import com.pankajanand.historicalmf.data.buildPickerSchemeFilter
import com.pankajanand.historicalmf.data.buildSchemeCountQuery
import com.pankajanand.historicalmf.data.buildSchemeSearchQuery
import com.pankajanand.historicalmf.data.filterFuzzyCatalog
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SchemeFilter
import com.pankajanand.historicalmf.domain.SortOption
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException
import java.util.Base64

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

    private val seedSql: List<String> = buildList {
        for (s in schemes) {
            add(
                "INSERT INTO scheme_data (scheme_code, scheme_name, amc, category, plan, option_type, latest_nav, prev_nav) " +
                    "VALUES (${s.schemeCode}, '${s.schemeName}', '${s.amc}', '${s.category}', '${s.plan}', '${s.optionType}', ${s.latestNav}, ${s.prevNav})"
            )
        }
        for ((code, count) in navCounts) {
            for (day in 1..count) {
                add("INSERT INTO nav_data (scheme_code, date, nav) VALUES ($code, '2025-01-${String.format("%02d", day)}', 10.0)")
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
    }

    @Test
    fun categoryPredicateMatchesFuzzyRawCategoryFiltering() {
        val matchedCategories = listOf("Equity")
        val sqlFilter = SchemeFilter(category = "Equity")
        val results = querySqlite(
            listOf(buildSchemeSearchQuery(sqlFilter, 100, 0, matchedCategories))
        )
        assertEquals(setOf("1", "2", "3", "4", "7"), results[0].rows.map { it[0] }.toSet())

        val fuzzyFilter = SchemeFilter(query = "Fund", category = "Equity")
        val fuzzy = filterFuzzyCatalog(schemes, fuzzyFilter, navCounts, matchedCategories.toSet())
        assertEquals(setOf("1", "2", "3", "4", "7"), fuzzy.map { it.schemeCode.toString() }.toSet())
    }

    @Test
    fun dayChangeGrowthOnlyPredicateMatchesFuzzyWithTrimmedOption() {
        val sqlFilter = SchemeFilter(sort = SortOption.DAY_CHANGE_DESC)
        val results = querySqlite(
            listOf(buildSchemeSearchQuery(sqlFilter, 100, 0, emptyList()))
        )
        assertEquals(setOf("1", "2", "3", "5", "6"), results[0].rows.map { it[0] }.toSet())

        val fuzzyFilter = SchemeFilter(query = "Fund", sort = SortOption.DAY_CHANGE_DESC)
        val fuzzy = filterFuzzyCatalog(schemes, fuzzyFilter, navCounts, matchedCategories = null)
        assertEquals(setOf("1", "2", "3", "5", "6"), fuzzy.map { it.schemeCode.toString() }.toSet())
    }

    private fun b64(value: String): String =
        Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun unb64(value: String): String =
        String(Base64.getDecoder().decode(value), Charsets.UTF_8).removePrefix("V")

    private fun querySqlite(queries: List<Pair<String, Array<String>>>): List<SqlResult> {
        val payload = buildString {
            for (sql in DATABASE_SCHEMA_SQL + seedSql) appendLine("E\t${b64(sql)}")
            for ((sql, args) in queries) {
                append("Q\t${b64(sql)}")
                for (arg in args) append("\t${b64(arg)}")
                appendLine()
            }
        }
        val process = try {
            ProcessBuilder("python3", "-c", PYTHON_HELPER).start()
        } catch (_: IOException) {
            assumeTrue("python3 with sqlite3 is required for SQL execution tests", false)
            return emptyList()
        }
        process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write(payload)
        }
        val output = process.inputStream.bufferedReader(Charsets.UTF_8).readText()
        val exit = process.waitFor()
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
