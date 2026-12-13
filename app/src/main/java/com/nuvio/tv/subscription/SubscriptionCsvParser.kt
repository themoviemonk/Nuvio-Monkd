package com.nuvio.tv.subscription

import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

object SubscriptionCsvParser {

    private val dateFormatters: List<DateTimeFormatter> = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE, // yyyy-MM-dd
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("dd-MMM-yy").toFormatter(Locale.ENGLISH),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d-MMM-yy").toFormatter(Locale.ENGLISH),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("dd-MMM-yyyy").toFormatter(Locale.ENGLISH),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d-MMM-yyyy").toFormatter(Locale.ENGLISH),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("dd MMM yyyy").toFormatter(Locale.ENGLISH),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d MMM yyyy").toFormatter(Locale.ENGLISH),
        DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("d/M/yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.ENGLISH)
    )

    fun normalizeCode(code: String): String {
        return code.trim().replace(Regex("[\\s-]+"), "").uppercase(Locale.ENGLISH)
    }

    fun parseExpiryDate(raw: String): LocalDate? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return null
        for (formatter in dateFormatters) {
            try {
                return LocalDate.parse(cleaned, formatter)
            } catch (_: Exception) {
                // Try next format
            }
        }
        return null
    }

    fun parseHttpDateToUtcLocalDate(httpDateHeader: String?): Pair<LocalDate, Long>? {
        val raw = httpDateHeader?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return try {
            val zdt = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME)
            val utcZdt = zdt.withZoneSameInstant(ZoneOffset.UTC)
            utcZdt.toLocalDate() to utcZdt.toInstant().toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }

    fun findRecordByCode(csvText: String, targetCode: String): SubscriptionRecord? {
        val normalizedTarget = normalizeCode(targetCode)
        if (normalizedTarget.isEmpty()) return null

        val lines = csvText.lineSequence()
            .map { it.trimEnd('\r') }
            .filter { it.isNotBlank() }
            .toList()

        if (lines.isEmpty()) return null

        // Default column indices for: C-CODE, DATE, PLAN, MAX CONNECTION, DURATION, EXPIRY, STATUS
        var codeIdx = 0
        var dateIdx = 1
        var planIdx = 2
        var maxConnIdx = 3
        var durationIdx = 4
        var expiryIdx = 5
        var statusIdx = 6
        var startRow = 0

        val firstCols = splitCsvLine(lines.first()).map { it.trim().uppercase(Locale.ENGLISH) }
        val looksLikeHeader = firstCols.any {
            it.contains("C-CODE") || it == "CODE" || it.contains("STATUS") || it.contains("EXPIRY")
        }
        if (looksLikeHeader) {
            startRow = 1
            firstCols.indexOfFirst { it.contains("CODE") }.takeIf { it >= 0 }?.let { codeIdx = it }
            firstCols.indexOfFirst { it == "DATE" || it.contains("START") }.takeIf { it >= 0 }?.let { dateIdx = it }
            firstCols.indexOfFirst { it.contains("PLAN") }.takeIf { it >= 0 }?.let { planIdx = it }
            maxConnIdx = firstCols.indexOfFirst {
                it.contains("MAX") || it.contains("CONN") || it.contains("DEVICE") || it.contains("LIMIT")
            }
            firstCols.indexOfFirst { it.contains("DURATION") }.takeIf { it >= 0 }?.let { durationIdx = it }
            firstCols.indexOfFirst { it.contains("EXPIRY") || it.contains("EXPIRE") }.takeIf { it >= 0 }?.let { expiryIdx = it }
            firstCols.indexOfFirst { it.contains("STATUS") }.takeIf { it >= 0 }?.let { statusIdx = it }
        }

        for (i in startRow until lines.size) {
            val cols = splitCsvLine(lines[i])
            val rowCode = cols.getOrNull(codeIdx)?.trim().orEmpty()
            if (rowCode.isEmpty()) continue
            if (normalizeCode(rowCode) != normalizedTarget) continue

            val startDateRaw = cols.getOrNull(dateIdx)?.trim().orEmpty()
            val plan = cols.getOrNull(planIdx)?.trim().orEmpty().ifEmpty { "TheMovieMonk" }
            val maxConnections = if (maxConnIdx >= 0) {
                cols.getOrNull(maxConnIdx)?.trim()?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            } else {
                1
            }
            val durationRaw = cols.getOrNull(durationIdx)?.trim().orEmpty()
            val expiryRaw = cols.getOrNull(expiryIdx)?.trim().orEmpty()
            val status = cols.getOrNull(statusIdx)?.trim().orEmpty()

            val expiryDate = parseExpiryDate(expiryRaw) ?: LocalDate.of(1970, 1, 1)
            return SubscriptionRecord(
                code = rowCode,
                startDateRaw = startDateRaw,
                plan = plan,
                maxConnections = maxConnections,
                durationRaw = durationRaw,
                expiryDate = expiryDate,
                status = status
            )
        }
        return null
    }

    internal fun splitCsvLine(line: String): List<String> {
        // Support tab-separated lines as a fallback if no commas exist outside quotes
        if (!line.contains(',') && line.contains('\t')) {
            return line.split('\t').map { it.trim() }
        }
        val result = ArrayList<String>(8)
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == ',' && !inQuotes -> {
                    result.add(current.toString().trim())
                    current.setLength(0)
                }
                else -> current.append(ch)
            }
            i++
        }
        result.add(current.toString().trim())
        return result
    }
}
