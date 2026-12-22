package com.pankajanand.historicalmf.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.pankajanand.historicalmf.domain.DbStats
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.ParsedNavRecord
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SchemeFilter
import com.pankajanand.historicalmf.domain.SortOption
import com.pankajanand.historicalmf.domain.TxType
import java.io.File
import java.time.LocalDate

class MfDatabaseHelper(private val context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS scheme_data (
                scheme_code INTEGER PRIMARY KEY,
                scheme_name TEXT NOT NULL,
                amc TEXT NOT NULL DEFAULT '',
                category TEXT NOT NULL DEFAULT '',
                plan TEXT NOT NULL DEFAULT 'Other',
                option_type TEXT NOT NULL DEFAULT 'Other',
                isin_payout TEXT NOT NULL DEFAULT '',
                isin_reinvestment TEXT NOT NULL DEFAULT '',
                latest_nav REAL,
                latest_date TEXT,
                prev_nav REAL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS nav_data (
                scheme_code INTEGER NOT NULL,
                date TEXT NOT NULL,
                nav REAL NOT NULL,
                PRIMARY KEY (scheme_code, date)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS watchlist (
                scheme_code INTEGER PRIMARY KEY,
                added_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS compare_list (
                scheme_code INTEGER PRIMARY KEY,
                added_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS portfolio_transactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                scheme_code INTEGER NOT NULL,
                tx_type TEXT NOT NULL,
                date TEXT NOT NULL,
                amount REAL NOT NULL,
                nav REAL NOT NULL,
                units REAL NOT NULL,
                notes TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS sync_metadata (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL("CREATE INDEX IF NOT EXISTS idx_scheme_name ON scheme_data(scheme_name)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_scheme_amc ON scheme_data(amc)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_scheme_category ON scheme_data(category)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_scheme_isin_p ON scheme_data(isin_payout)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_scheme_isin_r ON scheme_data(isin_reinvestment)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_nav_code_date ON nav_data(scheme_code, date)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tx_scheme ON portfolio_transactions(scheme_code, date)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    fun isSeeded(): Boolean {
        val db = readableDatabase
        db.rawQuery("SELECT COUNT(*) FROM scheme_data", null).use { c ->
            return c.moveToFirst() && c.getInt(0) > 0
        }
    }

    fun upsertRecords(records: List<ParsedNavRecord>) {
        if (records.isEmpty()) return
        val db = writableDatabase
        val schemeStmt = db.compileStatement(
            """
            INSERT INTO scheme_data (
                scheme_code, scheme_name, amc, category, plan, option_type, isin_payout, isin_reinvestment
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(scheme_code) DO UPDATE SET
                scheme_name = CASE WHEN excluded.scheme_name != '' THEN excluded.scheme_name ELSE scheme_data.scheme_name END,
                amc = CASE WHEN excluded.amc != '' THEN excluded.amc ELSE scheme_data.amc END,
                category = CASE WHEN excluded.category != '' THEN excluded.category ELSE scheme_data.category END,
                plan = CASE WHEN excluded.plan != 'Other' THEN excluded.plan ELSE scheme_data.plan END,
                option_type = CASE WHEN excluded.option_type != 'Other' THEN excluded.option_type ELSE scheme_data.option_type END,
                isin_payout = CASE WHEN excluded.isin_payout != '' THEN excluded.isin_payout ELSE scheme_data.isin_payout END,
                isin_reinvestment = CASE WHEN excluded.isin_reinvestment != '' THEN excluded.isin_reinvestment ELSE scheme_data.isin_reinvestment END
            """.trimIndent()
        )
        val navStmt = db.compileStatement(
            "INSERT OR REPLACE INTO nav_data (scheme_code, date, nav) VALUES (?, ?, ?)"
        )

        db.beginTransaction()
        try {
            val seenSchemes = HashSet<Int>()
            for (r in records) {
                if (seenSchemes.add(r.schemeCode)) {
                    schemeStmt.clearBindings()
                    schemeStmt.bindLong(1, r.schemeCode.toLong())
                    schemeStmt.bindString(2, r.schemeName)
                    schemeStmt.bindString(3, r.amc)
                    schemeStmt.bindString(4, r.category)
                    schemeStmt.bindString(5, r.plan)
                    schemeStmt.bindString(6, r.optionType)
                    schemeStmt.bindString(7, r.isinPayout)
                    schemeStmt.bindString(8, r.isinReinvestment)
                    schemeStmt.execute()
                }
                navStmt.clearBindings()
                navStmt.bindLong(1, r.schemeCode.toLong())
                navStmt.bindString(2, r.date)
                navStmt.bindDouble(3, r.nav)
                navStmt.execute()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            schemeStmt.close()
            navStmt.close()
        }
    }

    fun upsertNavHistoryForScheme(schemeCode: Int, points: List<NavPoint>, schemeName: String? = null, amc: String? = null, category: String? = null) {
        if (points.isEmpty()) return
        val db = writableDatabase
        val navStmt = db.compileStatement(
            "INSERT OR REPLACE INTO nav_data (scheme_code, date, nav) VALUES (?, ?, ?)"
        )
        db.beginTransaction()
        try {
            if (!schemeName.isNullOrBlank()) {
                val cv = ContentValues().apply {
                    put("scheme_code", schemeCode)
                    put("scheme_name", schemeName)
                    put("amc", amc.orEmpty())
                    put("category", category.orEmpty())
                    put("plan", AmfiCsvParser.classifyPlan("", schemeName))
                    put("option_type", AmfiCsvParser.classifyOption("", schemeName))
                }
                db.insertWithOnConflict("scheme_data", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
            for (p in points) {
                navStmt.clearBindings()
                navStmt.bindLong(1, schemeCode.toLong())
                navStmt.bindString(2, p.date.toString())
                navStmt.bindDouble(3, p.nav)
                navStmt.execute()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            navStmt.close()
        }
        refreshLatestNavForSchemes(setOf(schemeCode))
    }

    fun refreshLatestNavForAllSchemes() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL(
                """
                UPDATE scheme_data
                SET latest_date = (
                    SELECT n.date FROM nav_data n
                    WHERE n.scheme_code = scheme_data.scheme_code
                    ORDER BY n.date DESC LIMIT 1
                ),
                latest_nav = (
                    SELECT n.nav FROM nav_data n
                    WHERE n.scheme_code = scheme_data.scheme_code
                    ORDER BY n.date DESC LIMIT 1
                ),
                prev_nav = (
                    SELECT n.nav FROM nav_data n
                    WHERE n.scheme_code = scheme_data.scheme_code
                    ORDER BY n.date DESC LIMIT 1 OFFSET 1
                )
                """.trimIndent()
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun refreshLatestNavForSchemes(schemeCodes: Set<Int>) {
        if (schemeCodes.isEmpty()) return
        val db = writableDatabase
        val stmt = db.compileStatement(
            """
            UPDATE scheme_data
            SET latest_date = ?, latest_nav = ?, prev_nav = ?
            WHERE scheme_code = ?
            """.trimIndent()
        )
        db.beginTransaction()
        try {
            for (code in schemeCodes) {
                var latestDate: String? = null
                var latestNav: Double? = null
                var prevNav: Double? = null
                db.rawQuery(
                    "SELECT date, nav FROM nav_data WHERE scheme_code = ? ORDER BY date DESC LIMIT 2",
                    arrayOf(code.toString())
                ).use { c ->
                    if (c.moveToFirst()) {
                        latestDate = c.getString(0)
                        latestNav = c.getDouble(1)
                        if (c.moveToNext()) {
                            prevNav = c.getDouble(1)
                        }
                    }
                }
                stmt.clearBindings()
                if (latestDate != null) stmt.bindString(1, latestDate) else stmt.bindNull(1)
                if (latestNav != null) stmt.bindDouble(2, latestNav!!) else stmt.bindNull(2)
                if (prevNav != null) stmt.bindDouble(3, prevNav!!) else stmt.bindNull(3)
                stmt.bindLong(4, code.toLong())
                stmt.executeUpdateDelete()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            stmt.close()
        }
    }

    fun clearCatalogAndNav() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("nav_data", null, null)
            db.delete("scheme_data", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun buildFilterWhere(filter: SchemeFilter): Pair<String, Array<String>> {
        val whereClauses = mutableListOf<String>()
        val args = mutableListOf<String>()

        val q = filter.query.trim()
        if (q.isNotEmpty()) {
            val like = "%$q%"
            whereClauses.add(
                "(s.scheme_name LIKE ? OR CAST(s.scheme_code AS TEXT) LIKE ? OR s.isin_payout LIKE ? OR s.isin_reinvestment LIKE ? OR s.amc LIKE ? OR s.category LIKE ?)"
            )
            repeat(6) { args.add(like) }
        }
        if (filter.plan != "All") {
            whereClauses.add("s.plan = ?")
            args.add(filter.plan)
        }
        if (filter.optionType != "All") {
            whereClauses.add("s.option_type = ?")
            args.add(filter.optionType)
        }
        if (filter.sebiGroup != null || filter.category != "All") {
            val allRaw = getDistinctCategories()
            val matched = com.pankajanand.historicalmf.domain.SebiCategories.matchingRawCategories(
                allRawCategories = allRaw,
                sebiCategoryName = filter.category,
                sebiGroup = filter.sebiGroup
            )
            if (matched.isEmpty()) {
                whereClauses.add("1 = 0")
            } else {
                val placeholders = matched.joinToString(",") { "?" }
                whereClauses.add("s.category IN ($placeholders)")
                args.addAll(matched)
            }
        }
        if (filter.amc != "All") {
            whereClauses.add("s.amc = ?")
            args.add(filter.amc)
        }

        val whereSql = if (whereClauses.isEmpty()) "" else "WHERE " + whereClauses.joinToString(" AND ")
        return whereSql to args.toTypedArray()
    }

    fun countSchemes(filter: SchemeFilter): Int {
        val (whereSql, args) = buildFilterWhere(filter)
        return readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM scheme_data s $whereSql",
            args
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    fun searchSchemes(filter: SchemeFilter, limit: Int = 100, offset: Int = 0): List<Scheme> {
        val db = readableDatabase
        val (whereSql, args) = buildFilterWhere(filter)
        val orderSql = when (filter.sort) {
            SortOption.NAME_ASC -> "s.scheme_name ASC"
            SortOption.NAV_DESC -> "COALESCE(s.latest_nav, 0) DESC"
            SortOption.DAY_CHANGE_DESC ->
                "CASE WHEN s.prev_nav IS NOT NULL AND s.prev_nav > 0 AND s.latest_nav IS NOT NULL THEN ((s.latest_nav - s.prev_nav) / s.prev_nav) ELSE -999 END DESC"
            SortOption.DAY_CHANGE_ASC ->
                "CASE WHEN s.prev_nav IS NOT NULL AND s.prev_nav > 0 AND s.latest_nav IS NOT NULL THEN ((s.latest_nav - s.prev_nav) / s.prev_nav) ELSE 999 END ASC"
            SortOption.CODE_ASC -> "s.scheme_code ASC"
        }

        val sql = """
            SELECT s.scheme_code, s.scheme_name, s.amc, s.category, s.plan, s.option_type,
                   s.isin_payout, s.isin_reinvestment, s.latest_nav, s.latest_date, s.prev_nav,
                   CASE WHEN w.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_watch,
                   CASE WHEN c.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_comp
            FROM scheme_data s
            LEFT JOIN watchlist w ON w.scheme_code = s.scheme_code
            LEFT JOIN compare_list c ON c.scheme_code = s.scheme_code
            $whereSql
            ORDER BY $orderSql
            LIMIT $limit OFFSET $offset
        """.trimIndent()

        return db.rawQuery(sql, args).use { cursor ->
            val result = mutableListOf<Scheme>()
            while (cursor.moveToNext()) {
                result.add(readScheme(cursor))
            }
            result
        }
    }

    fun getTopMovers(gainers: Boolean, limit: Int = 5): List<Scheme> {
        val db = readableDatabase
        val order = if (gainers) "DESC" else "ASC"
        val filterCond = if (gainers) "((s.latest_nav - s.prev_nav) / s.prev_nav) > 0" else "((s.latest_nav - s.prev_nav) / s.prev_nav) < 0"
        val sql = """
            SELECT s.scheme_code, s.scheme_name, s.amc, s.category, s.plan, s.option_type,
                   s.isin_payout, s.isin_reinvestment, s.latest_nav, s.latest_date, s.prev_nav,
                   CASE WHEN w.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_watch,
                   CASE WHEN c.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_comp
            FROM scheme_data s
            LEFT JOIN watchlist w ON w.scheme_code = s.scheme_code
            LEFT JOIN compare_list c ON c.scheme_code = s.scheme_code
            WHERE s.latest_nav IS NOT NULL AND s.prev_nav IS NOT NULL AND s.prev_nav > 0
              AND s.option_type = 'Growth'
              AND ABS((s.latest_nav - s.prev_nav) / s.prev_nav) < 0.25
              AND $filterCond
            ORDER BY ((s.latest_nav - s.prev_nav) / s.prev_nav) $order
            LIMIT $limit
        """.trimIndent()
        return db.rawQuery(sql, null).use { cursor ->
            val list = mutableListOf<Scheme>()
            while (cursor.moveToNext()) list.add(readScheme(cursor))
            list
        }
    }

    fun getMarketSnapshot(): com.pankajanand.historicalmf.domain.MarketSnapshot {
        val db = readableDatabase
        fun queryInt(sql: String): Int = db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        val latestDate = db.rawQuery("SELECT MAX(latest_date) FROM scheme_data", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        return com.pankajanand.historicalmf.domain.MarketSnapshot(
            totalSchemes = queryInt("SELECT COUNT(*) FROM scheme_data"),
            totalAmcs = queryInt("SELECT COUNT(DISTINCT amc) FROM scheme_data WHERE amc != ''"),
            totalCategories = queryInt("SELECT COUNT(DISTINCT category) FROM scheme_data WHERE category != ''"),
            gainersCount = queryInt("SELECT COUNT(*) FROM scheme_data WHERE latest_nav IS NOT NULL AND prev_nav IS NOT NULL AND prev_nav > 0 AND latest_nav > prev_nav"),
            losersCount = queryInt("SELECT COUNT(*) FROM scheme_data WHERE latest_nav IS NOT NULL AND prev_nav IS NOT NULL AND prev_nav > 0 AND latest_nav < prev_nav"),
            flatCount = queryInt("SELECT COUNT(*) FROM scheme_data WHERE latest_nav IS NOT NULL AND prev_nav IS NOT NULL AND prev_nav > 0 AND latest_nav = prev_nav"),
            latestDate = latestDate
        )
    }

    fun getSchemeByCode(schemeCode: Int): Scheme? {
        val db = readableDatabase
        val sql = """
            SELECT s.scheme_code, s.scheme_name, s.amc, s.category, s.plan, s.option_type,
                   s.isin_payout, s.isin_reinvestment, s.latest_nav, s.latest_date, s.prev_nav,
                   CASE WHEN w.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_watch,
                   CASE WHEN c.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_comp
            FROM scheme_data s
            LEFT JOIN watchlist w ON w.scheme_code = s.scheme_code
            LEFT JOIN compare_list c ON c.scheme_code = s.scheme_code
            WHERE s.scheme_code = ?
        """.trimIndent()
        return db.rawQuery(sql, arrayOf(schemeCode.toString())).use { cursor ->
            if (cursor.moveToFirst()) readScheme(cursor) else null
        }
    }

    fun getNavHistory(schemeCode: Int): List<NavPoint> {
        val db = readableDatabase
        return db.rawQuery(
            "SELECT date, nav FROM nav_data WHERE scheme_code = ? ORDER BY date ASC",
            arrayOf(schemeCode.toString())
        ).use { cursor ->
            val list = ArrayList<NavPoint>(cursor.count)
            while (cursor.moveToNext()) {
                val dateStr = cursor.getString(0)
                val nav = cursor.getDouble(1)
                try {
                    list.add(NavPoint(LocalDate.parse(dateStr), nav))
                } catch (_: Exception) {
                }
            }
            list
        }
    }

    fun getNavOnOrAfterDate(schemeCode: Int, date: LocalDate): Pair<LocalDate, Double>? {
        val db = readableDatabase
        db.rawQuery(
            "SELECT date, nav FROM nav_data WHERE scheme_code = ? AND date >= ? ORDER BY date ASC LIMIT 1",
            arrayOf(schemeCode.toString(), date.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                return LocalDate.parse(c.getString(0)) to c.getDouble(1)
            }
        }
        db.rawQuery(
            "SELECT date, nav FROM nav_data WHERE scheme_code = ? AND date <= ? ORDER BY date DESC LIMIT 1",
            arrayOf(schemeCode.toString(), date.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                return LocalDate.parse(c.getString(0)) to c.getDouble(1)
            }
        }
        return null
    }

    fun getDistinctCategories(): List<String> = queryDistinctColumn("category")
    fun getDistinctAmcs(): List<String> = queryDistinctColumn("amc")

    private fun queryDistinctColumn(col: String): List<String> {
        val db = readableDatabase
        return db.rawQuery(
            "SELECT DISTINCT $col FROM scheme_data WHERE $col != '' ORDER BY $col ASC",
            null
        ).use { c ->
            val list = mutableListOf<String>()
            while (c.moveToNext()) list.add(c.getString(0))
            list
        }
    }

    // Watchlist
    fun getWatchlistSchemes(): List<Scheme> {
        val db = readableDatabase
        val sql = """
            SELECT s.scheme_code, s.scheme_name, s.amc, s.category, s.plan, s.option_type,
                   s.isin_payout, s.isin_reinvestment, s.latest_nav, s.latest_date, s.prev_nav,
                   1 AS is_watch,
                   CASE WHEN c.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_comp
            FROM watchlist w
            INNER JOIN scheme_data s ON s.scheme_code = w.scheme_code
            LEFT JOIN compare_list c ON c.scheme_code = s.scheme_code
            ORDER BY w.added_at DESC
        """.trimIndent()
        return db.rawQuery(sql, null).use { c ->
            val list = mutableListOf<Scheme>()
            while (c.moveToNext()) list.add(readScheme(c))
            list
        }
    }

    fun toggleWatchlist(schemeCode: Int): Boolean {
        val db = writableDatabase
        val exists = db.rawQuery("SELECT 1 FROM watchlist WHERE scheme_code = ?", arrayOf(schemeCode.toString())).use { it.moveToFirst() }
        return if (exists) {
            db.delete("watchlist", "scheme_code = ?", arrayOf(schemeCode.toString()))
            false
        } else {
            val cv = ContentValues().apply {
                put("scheme_code", schemeCode)
                put("added_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("watchlist", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            true
        }
    }

    // Compare list (up to 4)
    fun getCompareSchemes(): List<Scheme> {
        val db = readableDatabase
        val sql = """
            SELECT s.scheme_code, s.scheme_name, s.amc, s.category, s.plan, s.option_type,
                   s.isin_payout, s.isin_reinvestment, s.latest_nav, s.latest_date, s.prev_nav,
                   CASE WHEN w.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_watch,
                   1 AS is_comp
            FROM compare_list c
            INNER JOIN scheme_data s ON s.scheme_code = c.scheme_code
            LEFT JOIN watchlist w ON w.scheme_code = s.scheme_code
            ORDER BY c.added_at ASC
        """.trimIndent()
        return db.rawQuery(sql, null).use { c ->
            val list = mutableListOf<Scheme>()
            while (c.moveToNext()) list.add(readScheme(c))
            list
        }
    }

    fun toggleCompare(schemeCode: Int): Pair<Boolean, String?> {
        val db = writableDatabase
        val exists = db.rawQuery("SELECT 1 FROM compare_list WHERE scheme_code = ?", arrayOf(schemeCode.toString())).use { it.moveToFirst() }
        if (exists) {
            db.delete("compare_list", "scheme_code = ?", arrayOf(schemeCode.toString()))
            return false to null
        }
        val count = db.rawQuery("SELECT COUNT(*) FROM compare_list", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        if (count >= 4) {
            return false to "You can compare up to 4 funds at once."
        }
        val cv = ContentValues().apply {
            put("scheme_code", schemeCode)
            put("added_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("compare_list", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return true to null
    }

    fun clearCompareList() {
        writableDatabase.delete("compare_list", null, null)
    }

    // Portfolio transactions
    fun getAllTransactions(): List<PortfolioTransaction> {
        val db = readableDatabase
        val sql = """
            SELECT t.id, t.scheme_code, COALESCE(s.scheme_name, 'Scheme #' || t.scheme_code),
                   t.tx_type, t.date, t.amount, t.nav, t.units, t.notes
            FROM portfolio_transactions t
            LEFT JOIN scheme_data s ON s.scheme_code = t.scheme_code
            ORDER BY t.date DESC, t.id DESC
        """.trimIndent()
        return db.rawQuery(sql, null).use { c ->
            val list = mutableListOf<PortfolioTransaction>()
            while (c.moveToNext()) {
                list.add(
                    PortfolioTransaction(
                        id = c.getLong(0),
                        schemeCode = c.getInt(1),
                        schemeName = c.getString(2),
                        txType = if (c.getString(3).equals("SELL", true)) TxType.SELL else TxType.BUY,
                        date = LocalDate.parse(c.getString(4)),
                        amount = c.getDouble(5),
                        nav = c.getDouble(6),
                        units = c.getDouble(7),
                        notes = c.getString(8).orEmpty()
                    )
                )
            }
            list
        }
    }

    fun insertTransaction(tx: PortfolioTransaction): Long {
        val cv = ContentValues().apply {
            put("scheme_code", tx.schemeCode)
            put("tx_type", tx.txType.name)
            put("date", tx.date.toString())
            put("amount", tx.amount)
            put("nav", tx.nav)
            put("units", tx.units)
            put("notes", tx.notes)
        }
        return writableDatabase.insert("portfolio_transactions", null, cv)
    }

    fun deleteTransaction(id: Long) {
        writableDatabase.delete("portfolio_transactions", "id = ?", arrayOf(id.toString()))
    }

    // Metadata
    fun setMeta(key: String, value: String) {
        val cv = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        writableDatabase.insertWithOnConflict("sync_metadata", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getMeta(key: String): String? {
        return readableDatabase.rawQuery("SELECT value FROM sync_metadata WHERE key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun getDbStats(): DbStats {
        val db = readableDatabase
        fun queryInt(sql: String): Int = db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        var earliest: String? = null
        var latest: String? = null
        db.rawQuery("SELECT MIN(date), MAX(date) FROM nav_data", null).use { c ->
            if (c.moveToFirst()) {
                earliest = c.getString(0)
                latest = c.getString(1)
            }
        }
        val dbFile = context.getDatabasePath(DB_NAME)
        val sizeBytes = if (dbFile.exists()) dbFile.length() else 0L
        return DbStats(
            schemeCount = queryInt("SELECT COUNT(*) FROM scheme_data"),
            navRowCount = queryInt("SELECT COUNT(*) FROM nav_data"),
            amcCount = queryInt("SELECT COUNT(DISTINCT amc) FROM scheme_data WHERE amc != ''"),
            categoryCount = queryInt("SELECT COUNT(DISTINCT category) FROM scheme_data WHERE category != ''"),
            earliestDate = earliest,
            latestDate = latest,
            dbSizeBytes = sizeBytes,
            lastSyncTime = getMeta(META_LAST_SYNC),
            dataSource = getMeta(META_DATA_SOURCE) ?: "Offline seed"
        )
    }

    /**
     * Safely imports records from an external historical-mf-data SQLite database (`funds.db`).
     * Validates numeric NAVs and dates to gracefully skip malformed rows from upstream schema shifts.
     */
    fun importFromExternalFundsDb(externalDbFile: File, onProgress: (String) -> Unit): Pair<Int, Int> {
        val extDb = SQLiteDatabase.openDatabase(externalDbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        var schemeImported = 0
        var navImported = 0
        try {
            val destDb = writableDatabase
            val hasIsin = extDb.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='isin_data'",
                null
            ).use { it.moveToFirst() }

            onProgress("Importing schemes...")
            val schemeSql = if (hasIsin) {
                """
                SELECT s.scheme_code, s.scheme_name, COALESCE(i.isin_payout, ''), COALESCE(i.isin_reinvestment, '')
                FROM scheme_data s
                LEFT JOIN (
                    SELECT scheme_code, MAX(isin_payout) AS isin_payout, MAX(isin_reinvestment) AS isin_reinvestment
                    FROM isin_data GROUP BY scheme_code
                ) i ON i.scheme_code = s.scheme_code
                """.trimIndent()
            } else {
                "SELECT scheme_code, scheme_name, '', '' FROM scheme_data"
            }

            val schemeStmt = destDb.compileStatement(
                """
                INSERT INTO scheme_data (
                    scheme_code, scheme_name, plan, option_type, isin_payout, isin_reinvestment
                ) VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(scheme_code) DO UPDATE SET
                    scheme_name = CASE WHEN excluded.scheme_name != '' THEN excluded.scheme_name ELSE scheme_data.scheme_name END,
                    plan = CASE WHEN excluded.plan != 'Other' THEN excluded.plan ELSE scheme_data.plan END,
                    option_type = CASE WHEN excluded.option_type != 'Other' THEN excluded.option_type ELSE scheme_data.option_type END,
                    isin_payout = CASE WHEN excluded.isin_payout != '' THEN excluded.isin_payout ELSE scheme_data.isin_payout END,
                    isin_reinvestment = CASE WHEN excluded.isin_reinvestment != '' THEN excluded.isin_reinvestment ELSE scheme_data.isin_reinvestment END
                """.trimIndent()
            )
            destDb.beginTransaction()
            try {
                extDb.rawQuery(schemeSql, null).use { c ->
                    while (c.moveToNext()) {
                        val code = c.getInt(0)
                        val name = c.getString(1).orEmpty().trim()
                        if (name.isEmpty()) continue
                        val isinP = AmfiCsvParser.cleanToken(c.getString(2).orEmpty())
                        val isinR = AmfiCsvParser.cleanToken(c.getString(3).orEmpty())
                        // Skip rows where legacy script shifted Plan/Option into ISIN columns
                        val safeIsinP = if (isinP.startsWith("INF")) isinP else ""
                        val safeIsinR = if (isinR.startsWith("INF")) isinR else ""
                        schemeStmt.clearBindings()
                        schemeStmt.bindLong(1, code.toLong())
                        schemeStmt.bindString(2, name)
                        schemeStmt.bindString(3, AmfiCsvParser.classifyPlan("", name))
                        schemeStmt.bindString(4, AmfiCsvParser.classifyOption("", name))
                        schemeStmt.bindString(5, safeIsinP)
                        schemeStmt.bindString(6, safeIsinR)
                        schemeStmt.execute()
                        schemeImported++
                    }
                }
                destDb.setTransactionSuccessful()
            } finally {
                destDb.endTransaction()
                schemeStmt.close()
            }

            onProgress("Importing historical NAV rows...")
            val navStmt = destDb.compileStatement(
                "INSERT OR REPLACE INTO nav_data (scheme_code, date, nav) VALUES (?, ?, ?)"
            )
            val batchSize = 10_000
            var inBatch = 0
            destDb.beginTransaction()
            try {
                extDb.rawQuery("SELECT scheme_code, date, nav FROM nav_data", null).use { c ->
                    while (c.moveToNext()) {
                        val code = c.getInt(0)
                        val rawDate = c.getString(1).orEmpty().trim()
                        val rawNav = c.getString(2).orEmpty().trim()
                        val nav = rawNav.toDoubleOrNull() ?: continue
                        if (nav <= 0.0 || nav.isNaN() || nav.isInfinite()) continue
                        val isoDate = AmfiCsvParser.parseDateIso(rawDate) ?: continue
                        navStmt.clearBindings()
                        navStmt.bindLong(1, code.toLong())
                        navStmt.bindString(2, isoDate)
                        navStmt.bindDouble(3, nav)
                        navStmt.execute()
                        navImported++
                        inBatch++
                        if (inBatch >= batchSize) {
                            destDb.setTransactionSuccessful()
                            destDb.endTransaction()
                            onProgress("Imported $navImported NAV rows...")
                            destDb.beginTransaction()
                            inBatch = 0
                        }
                    }
                }
                destDb.setTransactionSuccessful()
            } finally {
                destDb.endTransaction()
                navStmt.close()
            }

            onProgress("Refreshing latest NAV cache...")
            refreshLatestNavForAllSchemes()
        } finally {
            extDb.close()
        }
        return schemeImported to navImported
    }

    private fun readScheme(cursor: android.database.Cursor): Scheme {
        return Scheme(
            schemeCode = cursor.getInt(0),
            schemeName = cursor.getString(1),
            amc = cursor.getString(2),
            category = cursor.getString(3),
            plan = cursor.getString(4),
            optionType = cursor.getString(5),
            isinPayout = cursor.getString(6),
            isinReinvestment = cursor.getString(7),
            latestNav = if (cursor.isNull(8)) null else cursor.getDouble(8),
            latestDate = if (cursor.isNull(9)) null else cursor.getString(9),
            prevNav = if (cursor.isNull(10)) null else cursor.getDouble(10),
            isWatchlisted = cursor.getInt(11) == 1,
            isCompared = cursor.getInt(12) == 1
        )
    }

    fun getSchemesInCategoryAndOption(
        amc: String? = null,
        category: String,
        optionType: String,
        planFilter: String? = null,
        limit: Int = 80
    ): List<Scheme> {
        val db = readableDatabase
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (!amc.isNullOrBlank()) {
            clauses.add("s.amc = ?")
            args.add(amc)
        }
        if (category.isNotBlank()) {
            clauses.add("s.category = ?")
            args.add(category)
        }
        if (optionType.isNotBlank()) {
            clauses.add("s.option_type = ?")
            args.add(optionType)
        }
        if (!planFilter.isNullOrBlank()) {
            clauses.add("s.plan = ?")
            args.add(planFilter)
        }
        val whereSql = if (clauses.isEmpty()) "" else "WHERE " + clauses.joinToString(" AND ")
        val sql = """
            SELECT s.scheme_code, s.scheme_name, s.amc, s.category, s.plan, s.option_type,
                   s.isin_payout, s.isin_reinvestment, s.latest_nav, s.latest_date, s.prev_nav,
                   CASE WHEN w.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_watch,
                   CASE WHEN c.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_comp
            FROM scheme_data s
            LEFT JOIN watchlist w ON w.scheme_code = s.scheme_code
            LEFT JOIN compare_list c ON c.scheme_code = s.scheme_code
            $whereSql
            ORDER BY (SELECT COUNT(*) FROM nav_data n WHERE n.scheme_code = s.scheme_code) DESC, s.scheme_name ASC
            LIMIT $limit
        """.trimIndent()
        return db.rawQuery(sql, args.toTypedArray()).use { cursor ->
            val list = mutableListOf<Scheme>()
            while (cursor.moveToNext()) list.add(readScheme(cursor))
            list
        }
    }

    fun getSchemesWithMinHistoryInCategory(
        category: String,
        optionType: String,
        plan: String,
        minPoints: Int = 5,
        limit: Int = 80
    ): List<Scheme> {
        val db = readableDatabase
        val sql = """
            SELECT s.scheme_code, s.scheme_name, s.amc, s.category, s.plan, s.option_type,
                   s.isin_payout, s.isin_reinvestment, s.latest_nav, s.latest_date, s.prev_nav,
                   CASE WHEN w.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_watch,
                   CASE WHEN c.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_comp
            FROM scheme_data s
            INNER JOIN (
                SELECT scheme_code, COUNT(*) AS cnt FROM nav_data GROUP BY scheme_code HAVING cnt >= $minPoints
            ) nc ON nc.scheme_code = s.scheme_code
            LEFT JOIN watchlist w ON w.scheme_code = s.scheme_code
            LEFT JOIN compare_list c ON c.scheme_code = s.scheme_code
            WHERE s.category = ? AND s.option_type = ? AND s.plan = ?
            ORDER BY nc.cnt DESC
            LIMIT $limit
        """.trimIndent()
        return db.rawQuery(sql, arrayOf(category, optionType, plan)).use { cursor ->
            val list = mutableListOf<Scheme>()
            while (cursor.moveToNext()) list.add(readScheme(cursor))
            list
        }
    }

    fun getSchemesWithMinHistory(
        minPoints: Int = 12,
        planFilter: String = "Direct",
        optionFilter: String = "Growth",
        limit: Int = 600
    ): List<Scheme> {
        val db = readableDatabase
        val whereClauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (planFilter != "All") {
            whereClauses.add("s.plan = ?")
            args.add(planFilter)
        }
        if (optionFilter != "All") {
            whereClauses.add("s.option_type = ?")
            args.add(optionFilter)
        }
        val whereSql = if (whereClauses.isNotEmpty()) "WHERE " + whereClauses.joinToString(" AND ") else ""
        val sql = """
            SELECT s.scheme_code, s.scheme_name, s.amc, s.category, s.plan, s.option_type,
                   s.isin_payout, s.isin_reinvestment, s.latest_nav, s.latest_date, s.prev_nav,
                   CASE WHEN w.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_watch,
                   CASE WHEN c.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_comp
            FROM scheme_data s
            INNER JOIN (
                SELECT scheme_code, COUNT(*) AS cnt FROM nav_data GROUP BY scheme_code HAVING cnt >= $minPoints
            ) nc ON nc.scheme_code = s.scheme_code
            LEFT JOIN watchlist w ON w.scheme_code = s.scheme_code
            LEFT JOIN compare_list c ON c.scheme_code = s.scheme_code
            $whereSql
            ORDER BY nc.cnt DESC
            LIMIT $limit
        """.trimIndent()
        return db.rawQuery(sql, args.toTypedArray()).use { cursor ->
            val list = mutableListOf<Scheme>()
            while (cursor.moveToNext()) list.add(readScheme(cursor))
            list
        }
    }

    fun getNavCountsByScheme(): Map<Int, Int> {
        val db = readableDatabase
        val map = HashMap<Int, Int>()
        db.rawQuery("SELECT scheme_code, COUNT(*) FROM nav_data GROUP BY scheme_code", null).use { c ->
            while (c.moveToNext()) {
                map[c.getInt(0)] = c.getInt(1)
            }
        }
        return map
    }

    fun getAllSchemesFiltered(
        planFilter: String = "All",
        optionFilter: String = "All"
    ): List<Scheme> {
        val db = readableDatabase
        val whereClauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (planFilter != "All") {
            whereClauses.add("s.plan = ?")
            args.add(planFilter)
        }
        if (optionFilter != "All") {
            whereClauses.add("s.option_type = ?")
            args.add(optionFilter)
        }
        val whereSql = if (whereClauses.isNotEmpty()) "WHERE " + whereClauses.joinToString(" AND ") else ""
        val sql = """
            SELECT s.scheme_code, s.scheme_name, s.amc, s.category, s.plan, s.option_type,
                   s.isin_payout, s.isin_reinvestment, s.latest_nav, s.latest_date, s.prev_nav,
                   CASE WHEN w.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_watch,
                   CASE WHEN c.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_comp
            FROM scheme_data s
            LEFT JOIN watchlist w ON w.scheme_code = s.scheme_code
            LEFT JOIN compare_list c ON c.scheme_code = s.scheme_code
            $whereSql
            ORDER BY s.scheme_name ASC
        """.trimIndent()
        return db.rawQuery(sql, args.toTypedArray()).use { cursor ->
            val list = mutableListOf<Scheme>()
            while (cursor.moveToNext()) list.add(readScheme(cursor))
            list
        }
    }

    fun getSchemesWithMinHistoryInCategories(
        rawCategories: List<String>,
        optionType: String,
        plan: String,
        minPoints: Int = 5,
        limit: Int = 200
    ): List<Scheme> {
        if (rawCategories.isEmpty()) return emptyList()
        val db = readableDatabase
        val placeholders = rawCategories.joinToString(",") { "?" }
        val sql = """
            SELECT s.scheme_code, s.scheme_name, s.amc, s.category, s.plan, s.option_type,
                   s.isin_payout, s.isin_reinvestment, s.latest_nav, s.latest_date, s.prev_nav,
                   CASE WHEN w.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_watch,
                   CASE WHEN c.scheme_code IS NOT NULL THEN 1 ELSE 0 END AS is_comp
            FROM scheme_data s
            INNER JOIN (
                SELECT scheme_code, COUNT(*) AS cnt FROM nav_data GROUP BY scheme_code HAVING cnt >= $minPoints
            ) nc ON nc.scheme_code = s.scheme_code
            LEFT JOIN watchlist w ON w.scheme_code = s.scheme_code
            LEFT JOIN compare_list c ON c.scheme_code = s.scheme_code
            WHERE s.category IN ($placeholders) AND s.option_type = ? AND s.plan = ?
            ORDER BY nc.cnt DESC
            LIMIT $limit
        """.trimIndent()
        val args = (rawCategories + listOf(optionType, plan)).toTypedArray()
        return db.rawQuery(sql, args).use { cursor ->
            val list = mutableListOf<Scheme>()
            while (cursor.moveToNext()) list.add(readScheme(cursor))
            list
        }
    }

    companion object {
        const val DB_NAME = "mf_explorer.db"
        const val DB_VERSION = 4
        const val META_LAST_SYNC = "last_sync_time"
        const val META_DATA_SOURCE = "data_source"
        const val META_SEED_LOADED = "seed_loaded"
        const val META_FULL_CATALOG_LOADED = "full_catalog_2006_v3"
        const val META_THEME_MODE = "theme_mode"
        const val META_RISK_FREE_RATE = "risk_free_rate_pct"
    }
}
