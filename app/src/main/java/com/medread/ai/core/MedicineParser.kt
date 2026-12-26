package com.medread.ai.core

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/**
 * A printed expiry date reduced to the last calendar day on which the medicine is still valid.
 *
 * Month-only dates (MM/YYYY, MM/YY, MMM YYYY) are valid until the last day of that month.
 * Full dates (DD/MM/YYYY) are valid until that exact day (inclusive).
 */
data class ExpiryDate(
    val year: Int,
    val month: Int,
    val day: Int,
    val monthOnly: Boolean,
) : Comparable<ExpiryDate> {
    init {
        require(month in 1..12) { "month out of range: $month" }
        require(year in 1900..2200) { "year out of range: $year" }
        require(day in 1..YearMonth.of(year, month).lengthOfMonth()) { "invalid day $day for $year-$month" }
    }

    /** Last calendar day on which the medicine is still within its printed expiry date. */
    val validUntil: LocalDate get() = LocalDate.of(year, month, day)

    fun isExpiredOn(today: LocalDate): Boolean = validUntil.isBefore(today)

    fun isNotExpiredOn(today: LocalDate): Boolean = !isExpiredOn(today)

    /** Human-friendly date used only after the parser has accepted a printed expiry line. */
    fun spokenDate(): String {
        val monthName = validUntil.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        return if (monthOnly) "$monthName $year" else "$day $monthName $year"
    }

    override fun compareTo(other: ExpiryDate): Int = validUntil.compareTo(other.validUntil)
}

sealed class ParseResult {
    data class Ok(val medicineName: String, val expiry: ExpiryDate) : ParseResult()
    object MissingExpiry : ParseResult()
    object MissingName : ParseResult()
    object Conflict : ParseResult()
}

/**
 * Pure Kotlin parser for printed medicine-box text. No Android classes, no regex state, no I/O.
 *
 * Safety rules:
 *  - Expiry dates are read ONLY from lines that contain an expiry anchor (EXP, EXP., EXPIRY, EXPIRES,
 *    EXPIRATION, USE BEFORE). A date on any other line is ignored.
 *  - Manufacturing dates (MFG/MFD/Manufactured), batch/lot numbers, MRP/price and other fields are ignored
 *    even when they contain a date that looks like an expiry date.
 *  - Supported printed formats: DD/MM/YYYY, MM/YYYY, MM/YY and MMM YYYY (month name + 4-digit year).
 *  - Missing expiry dates, missing medicine names and conflicting expiry dates are reported explicitly -
 *    the parser never guesses a date.
 *  - The medicine name is only a heuristic "possible name" taken from the first plausible text line.
 */
class MedicineParser {

    /** Returns every distinct expiry date found on anchored expiry lines. */
    fun extractExpiryDates(lines: List<String>): List<ExpiryDate> =
        lines.flatMap { expiryDatesFromLine(it) }.distinct()

    /** Parses one line and returns the expiry dates attached to its expiry anchor(s). */
    fun expiryDatesFromLine(line: String): List<ExpiryDate> {
        val text = normalizeLine(line)
        if (text.isEmpty()) return emptyList()

        val anchors = EXPIRY_ANCHOR.findAll(text).toList()
        if (anchors.isEmpty()) return emptyList()

        val fields = NON_EXPIRY_FIELD.findAll(text).toList()
        val anchorStarts = anchors.map { it.range.first }
        val found = mutableListOf<ExpiryDate>()

        for (anchor in anchors) {
            val start = anchor.range.last + 1
            val nextAnchorStart = anchorStarts.filter { it >= start }.minOrNull()
            val nextFieldStart = fields.map { it.range.first }.filter { it >= start }.minOrNull()
            val end = listOfNotNull(nextAnchorStart, nextFieldStart).minOrNull() ?: text.length
            if (end <= start) continue
            val segment = text.substring(start.coerceAtMost(text.length), end.coerceAtMost(text.length))
            found += parseDatesInSegment(segment)
        }
        return found.distinct()
    }

    /** Extracts the first plausible medicine name from OCR lines, or null when none looks credible. */
    fun extractMedicineName(lines: List<String>): String? {
        for (raw in lines) {
            val line = normalizeLine(raw)
                .trim('.', ',', ':', ';', '-', '/', '|', '_', ' ')
            if (line.length !in 3..80) continue
            if (EXPIRY_ANCHOR.containsMatchIn(line)) continue
            if (NON_EXPIRY_FIELD.containsMatchIn(line)) continue
            if (DATE_TOKEN.containsMatchIn(line)) continue
            if (NON_NAME_PATTERN.containsMatchIn(line)) continue
            if (GENERIC_FORM_PATTERN.matches(line)) continue
            val letters = line.count { it.isLetter() }
            val digits = line.count { it.isDigit() }
            if (letters < 3 || digits > letters) continue
            val words = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.size > 8) continue
            return line.take(60).trim()
        }
        return null
    }

    /** Parses all OCR lines into either a name + expiry, or a safe "cannot read" reason. */
    fun parseLines(lines: List<String>): ParseResult {
        val expiries = extractExpiryDates(lines)
        if (expiries.size > 1) return ParseResult.Conflict
        if (expiries.isEmpty()) return ParseResult.MissingExpiry
        val name = extractMedicineName(lines) ?: return ParseResult.MissingName
        return ParseResult.Ok(name, expiries.single())
    }

    fun parseText(text: String): ParseResult = parseLines(text.lines())

    private fun parseDatesInSegment(segment: String): List<ExpiryDate> =
        DATE_TOKEN.findAll(segment).mapNotNull { toExpiryDate(it) }.toList()

    private fun toExpiryDate(match: MatchResult): ExpiryDate? {
        val g = match.groupValues
        return try {
            when {
                g[1].isNotEmpty() -> {
                    val day = g[1].toInt()
                    val month = g[2].toInt()
                    val year = g[3].toInt()
                    if (year !in 1900..2200 || month !in 1..12) return null
                    val maxDay = YearMonth.of(year, month).lengthOfMonth()
                    if (day !in 1..maxDay) return null
                    ExpiryDate(year, month, day, monthOnly = false)
                }
                g[4].isNotEmpty() -> monthOnly(g[4].toInt(), g[5].toInt())
                g[6].isNotEmpty() -> monthOnly(g[6].toInt(), 2000 + g[7].toInt())
                g[8].isNotEmpty() -> monthOnly(monthNumber(g[8]), g[9].toInt())
                else -> null
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun monthOnly(month: Int, year: Int): ExpiryDate? {
        if (month !in 1..12 || year !in 1900..2200) return null
        val day = YearMonth.of(year, month).lengthOfMonth()
        return ExpiryDate(year, month, day, monthOnly = true)
    }

    private fun monthNumber(name: String): Int = when (name.uppercase(Locale.US).take(3)) {
        "JAN" -> 1
        "FEB" -> 2
        "MAR" -> 3
        "APR" -> 4
        "MAY" -> 5
        "JUN" -> 6
        "JUL" -> 7
        "AUG" -> 8
        "SEP" -> 9
        "OCT" -> 10
        "NOV" -> 11
        "DEC" -> 12
        else -> 0
    }

    private fun normalizeLine(line: String): String = line
        .replace('\u00A0', ' ')
        .replace('\u2007', ' ')
        .replace('\u202F', ' ')
        .replace('\u2013', '-')
        .replace('\u2014', '-')
        .replace('\u2212', '-')
        .replace('\u2044', '/')
        .replace(Regex("\\s+"), " ")
        .trim()

    companion object {
        private const val MONTH_PATTERN =
            "(?:JAN(?:UARY)?|FEB(?:RUARY)?|MAR(?:CH)?|APR(?:IL)?|MAY|JUN(?:E)?|JUL(?:Y)?|" +
                "AUG(?:UST)?|SEP(?:T(?:EMBER)?)?|OCT(?:OBER)?|NOV(?:EMBER)?|DEC(?:EMBER)?)"

        /**
         * Ordered alternatives:
         *  1-3: DD/MM/YYYY   4-5: MM/YYYY   6-7: MM/YY   8-9: MMM YYYY
         * Look-arounds stop a partial date being cut out of a longer numeric token (e.g. 15/08/26).
         */
        private val DATE_TOKEN = Regex(
            "(?<![\\d/])(?:(\\d{1,2})\\s*[/.\\-]\\s*(\\d{1,2})\\s*[/.\\-]\\s*(\\d{4})" +
                "|(\\d{1,2})\\s*[/.\\-]\\s*(\\d{4})" +
                "|(\\d{1,2})\\s*[/.\\-]\\s*(\\d{2})" +
                "|($MONTH_PATTERN)\\.?[\\s\\-.,']*(\\d{4}))(?![\\d/])",
            setOf(RegexOption.IGNORE_CASE),
        )

        private val EXPIRY_ANCHOR = Regex(
            "\\bEXP(?:IRY|IRES|IRATION)?\\b\\.?|\\bUSE\\s+BEFORE\\b",
            setOf(RegexOption.IGNORE_CASE),
        )

        private val NON_EXPIRY_FIELD = Regex(
            "\\b(?:MFG|MFD|MFG\\.?\\s*DATE|MANUFACTURED?|MANUFACTURING|DOM|LOT|BATCH(?:\\s*NO)?|" +
                "B\\.?\\s*NO|MRP|M\\.?R\\.?P|PRICE|RETAIL|RS|QTY|QUANTITY|NET\\s+CONTENT|PACK(?:ING)?\\s+SIZE)\\b\\.?",
            setOf(RegexOption.IGNORE_CASE),
        )

        private val NON_NAME_PATTERN = Regex(
            "\\b(?:STORE|KEEP\\s+OUT|REACH\\s+OF\\s+CHILDREN|CHILDREN|DOSAGE|DOSE|DIRECTIONS?|" +
                "HOW\\s+TO\\s+USE|LEAFLET|PRESCRIPTION|SCHEDULE|WARNING|CAUTION|FOR\\s+ORAL|FOR\\s+EXTERNAL|" +
                "MANUFACTURED?|MANUFACTURING|MARKETED|MARKETER|LTD|PVT|LIMITED|BATCH|LOT|MRP|M\\.?R\\.?P|" +
                "PRICE|RETAIL|EXPIRY|EXPIRES|EXPIRATION|MFG|MFD|B\\.?\\s*NO|NET\\s+CONTENT|QUANTITY|QTY|" +
                "COMPOSITION|EACH\\s+(?:TABLET|CAPSULE)|CONTAINS|USAGE|INDICATIONS?|SIDE\\s+EFFECTS?|" +
                "RX(?:\\s+ONLY)?|OTC|MADE\\s+IN|PRODUCT\\s+OF|DISTRIBUTED\\s+BY|STORE\\s+IN|PROTECT\\s+FROM|" +
                "DO\\s+NOT|SHAKE\\s+WELL|READ\\s+THE|SEE\\s+LEAFLET|FOR\\s+USE\\s+ONLY)\\b",
            setOf(RegexOption.IGNORE_CASE),
        )

        private val GENERIC_FORM_PATTERN = Regex(
            "^\\s*(?:TABLETS?|CAPSULES?|SYRUP|SUSPENSION|INJECTION|CREAM|OINTMENT|DROPS?|GEL|LOTION|" +
                "SOLUTION|SACHET|POWDER)(?:\\s+(?:IP|BP|USP))?\\s*$",
            setOf(RegexOption.IGNORE_CASE),
        )
    }
}
