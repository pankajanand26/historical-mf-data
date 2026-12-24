package com.pankajanand.historicalmf.data

import com.pankajanand.historicalmf.domain.ParsedNavRecord
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * Parses AMFI historical CSVs (both legacy pre-2026 and 2026 Plan/Option schemas),
 * AMFI live NAVAll.txt, and the app's normalized bundled seed_nav.csv.
 */
object AmfiCsvParser {

    private val dateFormatters = listOf(
        DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("d-MMM-yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("d-MM-yyyy", Locale.ENGLISH)
    )

    private data class ColumnMap(
        val codeIdx: Int = 0,
        val nameIdx: Int = 1,
        val planIdx: Int = -1,
        val optionIdx: Int = -1,
        val isinPayoutIdx: Int = 2,
        val isinReinvIdx: Int = 3,
        val navIdx: Int = 4,
        val dateIdx: Int = 7,
        val amcIdx: Int = -1,
        val categoryIdx: Int = -1,
        val isNormalizedSeed: Boolean = false
    )

    fun parseStream(inputStream: InputStream, onBatch: (List<ParsedNavRecord>) -> Unit, batchSize: Int = 1000): Int {
        var total = 0
        val batch = ArrayList<ParsedNavRecord>(batchSize)
        var columns = ColumnMap()
        var currentCategory = ""
        var currentAmc = ""

        BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8)).use { reader ->
            var rawLine = reader.readLine()
            while (rawLine != null) {
                val line = rawLine.trim().removePrefix("\uFEFF")
                if (line.isNotEmpty()) {
                    when {
                        line.startsWith("Scheme Code", ignoreCase = true) ||
                            line.startsWith("scheme_code;", ignoreCase = true) -> {
                            columns = detectColumns(line)
                        }
                        !line.contains(';') -> {
                            if (line.startsWith("Open Ended", ignoreCase = true) ||
                                line.startsWith("Close Ended", ignoreCase = true) ||
                                line.startsWith("Interval Fund", ignoreCase = true) ||
                                line.startsWith("Interval Schemes", ignoreCase = true)
                            ) {
                                currentCategory = line
                            } else {
                                currentAmc = line
                            }
                        }
                        else -> {
                            val record = parseRow(line, columns, currentAmc, currentCategory)
                            if (record != null) {
                                batch.add(record)
                                total++
                                if (batch.size >= batchSize) {
                                    onBatch(batch)
                                    batch.clear()
                                }
                            }
                        }
                    }
                }
                rawLine = reader.readLine()
            }
        }

        if (batch.isNotEmpty()) {
            onBatch(batch)
            batch.clear()
        }
        return total
    }

    private fun detectColumns(headerLine: String): ColumnMap {
        val headers = headerLine.split(';').map { it.trim().lowercase(Locale.ENGLISH) }
        if (headers.firstOrNull() == "scheme_code" && headers.contains("amc") && headers.contains("category")) {
            return ColumnMap(
                codeIdx = headers.indexOf("scheme_code"),
                nameIdx = headers.indexOf("scheme_name"),
                amcIdx = headers.indexOf("amc"),
                categoryIdx = headers.indexOf("category"),
                planIdx = headers.indexOf("plan"),
                optionIdx = headers.indexOf("option"),
                isinPayoutIdx = headers.indexOf("isin_payout"),
                isinReinvIdx = headers.indexOf("isin_reinvestment"),
                navIdx = headers.indexOf("nav"),
                dateIdx = headers.indexOf("date"),
                isNormalizedSeed = true
            )
        }

        val codeIdx = headers.indexOfFirst { it.contains("scheme code") }.takeIf { it >= 0 } ?: 0
        val nameIdx = headers.indexOfFirst { it.contains("scheme name") || it.contains("nav name") }.takeIf { it >= 0 } ?: 1
        val planIdx = headers.indexOfFirst { it == "plan" }
        val optionIdx = headers.indexOfFirst { it == "option" }
        val isinPayoutIdx = headers.indexOfFirst { it.contains("payout") || it.contains("growth") }.takeIf { it >= 0 } ?: 2
        val isinReinvIdx = headers.indexOfFirst { it.contains("reinvestment") }.takeIf { it >= 0 } ?: 3
        val navIdx = headers.indexOfFirst { it.contains("net asset value") || it == "nav" }.takeIf { it >= 0 } ?: 4
        val dateIdx = headers.indexOfFirst { it == "date" }.takeIf { it >= 0 } ?: (headers.size - 1)

        return ColumnMap(
            codeIdx = codeIdx,
            nameIdx = nameIdx,
            planIdx = planIdx,
            optionIdx = optionIdx,
            isinPayoutIdx = isinPayoutIdx,
            isinReinvIdx = isinReinvIdx,
            navIdx = navIdx,
            dateIdx = dateIdx
        )
    }

    private fun parseRow(
        line: String,
        cols: ColumnMap,
        currentAmc: String,
        currentCategory: String
    ): ParsedNavRecord? {
        val parts = line.split(';')
        val maxRequired = maxOf(cols.codeIdx, cols.nameIdx, cols.navIdx, cols.dateIdx)
        if (parts.size <= maxRequired) return null

        val code = parts[cols.codeIdx].trim().toIntOrNull() ?: return null
        val name = parts[cols.nameIdx].trim()
        if (name.isEmpty()) return null

        val navRaw = parts[cols.navIdx].trim()
        val nav = navRaw.toDoubleOrNull() ?: return null
        if (nav <= 0.0 || nav.isNaN() || nav.isInfinite()) return null

        val isoDate = parseDateIso(parts[cols.dateIdx].trim()) ?: return null

        val rawPlan = if (cols.planIdx in parts.indices) parts[cols.planIdx].trim() else ""
        val rawOpt = if (cols.optionIdx in parts.indices) parts[cols.optionIdx].trim() else ""
        val isinP = if (cols.isinPayoutIdx in parts.indices) cleanToken(parts[cols.isinPayoutIdx]) else ""
        val isinR = if (cols.isinReinvIdx in parts.indices) cleanToken(parts[cols.isinReinvIdx]) else ""
        val amc = if (cols.amcIdx in parts.indices) parts[cols.amcIdx].trim() else currentAmc
        val category = if (cols.categoryIdx in parts.indices) parts[cols.categoryIdx].trim() else currentCategory

        val normalizedPlan = classifyPlan(rawPlan, name)
        val normalizedOption = classifyOption(rawOpt, name)

        return ParsedNavRecord(
            schemeCode = code,
            schemeName = name,
            amc = amc,
            category = category,
            plan = normalizedPlan,
            optionType = normalizedOption,
            isinPayout = isinP,
            isinReinvestment = isinR,
            nav = nav,
            date = isoDate
        )
    }

    fun cleanToken(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed == "-" || trimmed.equals("N.A.", true) || trimmed.equals("NA", true)) "" else trimmed
    }

    fun classifyPlan(rawPlan: String, schemeName: String): String {
        val combined = "$rawPlan $schemeName".lowercase(Locale.ENGLISH)
        return when {
            combined.contains("direct") -> "Direct"
            combined.contains("regular") -> "Regular"
            else -> "Other"
        }
    }

    fun classifyOption(rawOption: String, schemeName: String): String {
        fun classifyToken(value: String): String? {
            val normalized = value.lowercase(Locale.ENGLISH)
            return when {
                normalized.contains("idcw") || normalized.contains("dividend") ||
                    normalized.contains("income distribution") -> "IDCW"
                // Bonus before Growth: a Bonus plan of a fund whose name contains
                // "Growth" must never be stored as a Growth (total-return) plan.
                normalized.contains("bonus") -> "Bonus"
                normalized.contains("growth") -> "Growth"
                else -> null
            }
        }
        // The explicit AMFI option field wins over fund-name tokens (e.g. a Growth plan
        // of a "Dividend Yield" fund, or a Bonus plan of a "Growth" fund). The scheme
        // name is only a fallback for legacy rows with a blank/uninformative option.
        return classifyToken(rawOption)
            ?: classifyTrailingOption(schemeName)
            ?: classifyToken(schemeName)
            ?: "Other"
    }

    /**
     * Legacy NAVAll rows embed the option as the trailing name segment
     * ("… - Regular Plan - Growth Option", "… - Direct Plan - IDCW"). That trailing
     * segment must win over generic fund-name tokens, otherwise a Dividend Yield
     * fund's Growth plan ("…Dividend Yield Fund - Regular Plan - Growth Option")
     * is misclassified as IDCW by the "dividend" token.
     */
    private fun classifyTrailingOption(schemeName: String): String? {
        val normalized = schemeName.trim().lowercase(Locale.ENGLISH)
        if (normalized.endsWith("income distribution cum capital withdrawal")) return "IDCW"
        val match = Regex("""(growth|idcw|bonus|dividend)( option)?$""").find(normalized) ?: return null
        return when (match.groupValues[1]) {
            "growth" -> "Growth"
            "bonus" -> "Bonus"
            else -> "IDCW"
        }
    }

    fun parseDateIso(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        for (fmt in dateFormatters) {
            try {
                return LocalDate.parse(s, fmt).toString()
            } catch (_: Exception) {
            }
        }
        return null
    }

    /**
     * Minimal pure-Kotlin streaming extractor for funds.db.tar.gz (no Apache Commons dependency).
     * Extracts the first *.db file entry into [destinationFile].
     */
    fun extractDbFromTarGz(
        inputStream: InputStream,
        destinationFile: File,
        onBytesExtracted: (Long) -> Unit = {}
    ): Boolean {
        GZIPInputStream(BufferedInputStream(inputStream, 64 * 1024), 64 * 1024).use { gz ->
            val header = ByteArray(512)
            while (true) {
                val read = readFully(gz, header)
                if (read < 512) break
                // Two zero blocks mark end of tar archive
                if (header.all { it == 0.toByte() }) break

                val name = parseTarString(header, 0, 100)
                val sizeStr = parseTarString(header, 124, 12).trim()
                val size = sizeStr.toLongOrNull(8) ?: 0L
                val typeFlag = header[156].toInt().toChar()

                val isRegularFile = typeFlag == '0' || typeFlag == '\u0000'
                if (isRegularFile && name.endsWith(".db", ignoreCase = true)) {
                    var remaining = size
                    var written = 0L
                    val buf = ByteArray(64 * 1024)
                    FileOutputStream(destinationFile).use { out ->
                        while (remaining > 0L) {
                            val toRead = minOf(buf.size.toLong(), remaining).toInt()
                            val n = gz.read(buf, 0, toRead)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            remaining -= n
                            written += n
                            onBytesExtracted(written)
                        }
                    }
                    return written > 0L
                } else {
                    // Skip non-db entry + padding to 512-byte boundary
                    val padded = ((size + 511L) / 512L) * 512L
                    skipFully(gz, padded)
                }
            }
        }
        return false
    }

    private fun parseTarString(buf: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val limit = minOf(buf.size, offset + length)
        while (end < limit && buf[end] != 0.toByte()) {
            end++
        }
        return String(buf, offset, end - offset, Charsets.US_ASCII)
    }

    private fun readFully(stream: InputStream, target: ByteArray): Int {
        var total = 0
        while (total < target.size) {
            val n = stream.read(target, total, target.size - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun skipFully(stream: InputStream, bytes: Long) {
        var remaining = bytes
        val skipBuf = ByteArray(8192)
        while (remaining > 0L) {
            val n = stream.read(skipBuf, 0, minOf(skipBuf.size.toLong(), remaining).toInt())
            if (n <= 0) break
            remaining -= n
        }
    }
}
