package com.medread.ai.core

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MedicineParserTest {
    private val parser = MedicineParser()

    // ---------------------------------------------------------------- supported date formats

    @Test
    fun mmYyyy_isValidUntilLastDayOfMonth() {
        val expiry = ExpiryDate(2026, 8, 31, monthOnly = true)
        assertEquals(listOf(expiry), parser.extractExpiryDates(listOf("EXP 08/2026")))
        assertEquals(LocalDate.of(2026, 8, 31), expiry.validUntil)
        assertFalse("Last day of the printed month is still valid", expiry.isExpiredOn(LocalDate.of(2026, 8, 31)))
        assertTrue("Next day is expired", expiry.isExpiredOn(LocalDate.of(2026, 9, 1)))
    }

    @Test
    fun mmYyyy_februaryUsesLeapYearLength() {
        val leap = parser.extractExpiryDates(listOf("EXP 02/2028")).single()
        assertEquals(29, leap.day)
        assertEquals(LocalDate.of(2028, 2, 29), leap.validUntil)

        val nonLeap = parser.extractExpiryDates(listOf("EXP 02/2026")).single()
        assertEquals(28, nonLeap.day)
        assertEquals(LocalDate.of(2026, 2, 28), nonLeap.validUntil)
    }

    @Test
    fun mmYy_usesLeading20CenturyAndEndOfMonth() {
        val expiry = parser.extractExpiryDates(listOf("EXP 08/26")).single()
        assertEquals(ExpiryDate(2026, 8, 31, monthOnly = true), expiry)

        val december = parser.extractExpiryDates(listOf("Exp. Date: 12/29")).single()
        assertEquals(LocalDate.of(2029, 12, 31), december.validUntil)

        val year2000 = parser.extractExpiryDates(listOf("EXP 01/00")).single()
        assertEquals(LocalDate.of(2000, 1, 31), year2000.validUntil)
    }

    @Test
    fun monthNameFormats_mapToLastDayOfMonth() {
        assertEquals(
            ExpiryDate(2026, 8, 31, monthOnly = true),
            parser.extractExpiryDates(listOf("EXP AUG 2026")).single(),
        )
        assertEquals(
            ExpiryDate(2026, 8, 31, monthOnly = true),
            parser.extractExpiryDates(listOf("Exp. Date: Aug. 2026")).single(),
        )
        assertEquals(
            ExpiryDate(2027, 9, 30, monthOnly = true),
            parser.extractExpiryDates(listOf("Expiry: September 2027")).single(),
        )
        assertEquals(
            ExpiryDate(2026, 9, 30, monthOnly = true),
            parser.extractExpiryDates(listOf("EXPIRES SEPT 2026")).single(),
        )
        assertEquals(
            ExpiryDate(2026, 12, 31, monthOnly = true),
            parser.extractExpiryDates(listOf("EXP December 2026")).single(),
        )
    }

    @Test
    fun ddMmYyyy_validatesThatExactDay() {
        val expiry = parser.extractExpiryDates(listOf("EXP 15/08/2026")).single()
        assertEquals(ExpiryDate(2026, 8, 15, monthOnly = false), expiry)
        assertEquals(LocalDate.of(2026, 8, 15), expiry.validUntil)
        assertFalse(expiry.isExpiredOn(LocalDate.of(2026, 8, 15)))
        assertTrue(expiry.isExpiredOn(LocalDate.of(2026, 8, 16)))
        assertEquals("15 August 2026", expiry.spokenDate())
    }

    @Test
    fun ddMmYyyy_acceptsLeapDayAndRejectsImpossibleDates() {
        val leapDay = parser.extractExpiryDates(listOf("EXP 29/02/2028")).single()
        assertEquals(LocalDate.of(2028, 2, 29), leapDay.validUntil)

        assertTrue(parser.extractExpiryDates(listOf("EXP 29/02/2026")).isEmpty())
        assertTrue(parser.extractExpiryDates(listOf("EXP 31/04/2026")).isEmpty())
        assertTrue(parser.extractExpiryDates(listOf("EXP 00/01/2026")).isEmpty())
        assertTrue(parser.extractExpiryDates(listOf("EXP 15/13/2026")).isEmpty())
    }

    @Test
    fun invalidMonthsAndOutOfRangeYearsAreIgnored() {
        assertTrue(parser.extractExpiryDates(listOf("EXP 13/2026")).isEmpty())
        assertTrue(parser.extractExpiryDates(listOf("EXP 00/2026")).isEmpty())
        assertTrue(parser.extractExpiryDates(listOf("EXP 08/1899")).isEmpty())
        assertTrue(parser.extractExpiryDates(listOf("EXP 08/2201")).isEmpty())
        assertTrue(parser.extractExpiryDates(listOf("EXP 08/2026")).isNotEmpty())
    }

    @Test
    fun unsupportedTwoDigitFullDateIsNotGuessed() {
        assertTrue(parser.extractExpiryDates(listOf("EXP 15/08/26")).isEmpty())
    }

    // ---------------------------------------------------------------- expiry anchors

    @Test
    fun allExpiryAnchorsAreRecognised() {
        val variants = listOf(
            "EXP 08/2026",
            "EXP. 08/2026",
            "EXP: 08/2026",
            "EXP DATE 08/2026",
            "EXP. DATE: 08/2026",
            "EXPIRY 08/2026",
            "EXPIRY DATE: 08/2026",
            "EXPIRES AUG 2026",
            "EXPIRATION 08/2026",
            "USE BEFORE 08/2026",
            "use before: 08/2026",
            "exp 08/2026",
        )
        for (line in variants) {
            assertEquals("Anchor not recognised in: $line", 1, parser.extractExpiryDates(listOf(line)).size)
        }
    }

    @Test
    fun unanchoredDatesAreNeverTreatedAsExpiry() {
        val lines = listOf(
            "Best before 08/2026",
            "Packed on 01/2024",
            "08/2026",
            "Price valid till 12/2026",
        )
        assertTrue(parser.extractExpiryDates(lines).isEmpty())
        assertEquals(ParseResult.MissingExpiry, parser.parseLines(lines + "Crocin 650"))
    }

    // ---------------------------------------------------------------- ignored fields

    @Test
    fun manufacturingDatesAreIgnored() {
        val lines = listOf(
            "Crocin 650",
            "MFG 01/2024",
            "Mfg. Date: 05/2023",
            "MFD 11/2022",
            "Manufactured: 01/2024",
            "Manufacturing date 03/2024",
            "DOM 04/2023",
        )
        assertTrue(parser.extractExpiryDates(lines).isEmpty())
        assertEquals(ParseResult.MissingExpiry, parser.parseLines(lines))
    }

    @Test
    fun lotBatchAndPriceNumbersAreIgnored() {
        val lines = listOf(
            "Crocin 650",
            "LOT 08/2026",
            "Batch No. 09/2026",
            "B.No. 10/26",
            "B. No. 11/2027",
            "MRP 08/2026",
            "MRP Rs. 120.00",
            "Price 12/2026",
            "QTY 08/2026",
        )
        assertTrue(parser.extractExpiryDates(lines).isEmpty())
        assertEquals(ParseResult.MissingExpiry, parser.parseLines(lines))
    }

    @Test
    fun expiryOnSameLineAsManufacturingDateReadsOnlyExpiry() {
        assertEquals(
            listOf(ExpiryDate(2026, 8, 31, monthOnly = true)),
            parser.extractExpiryDates(listOf("MFG 01/2024 EXP 08/2026")),
        )
        assertEquals(
            listOf(ExpiryDate(2026, 8, 31, monthOnly = true)),
            parser.extractExpiryDates(listOf("EXP 08/2026 MFG 01/2024")),
        )
        assertEquals(
            listOf(ExpiryDate(2024, 1, 31, monthOnly = true)),
            parser.extractExpiryDates(listOf("EXP 01/2024 MFG 08/2026")),
        )
    }

    @Test
    fun expiryOnSameLineAsLotAndMrpStopsAtNextField() {
        assertEquals(
            listOf(ExpiryDate(2026, 8, 31, monthOnly = true)),
            parser.extractExpiryDates(listOf("EXP 08/2026 LOT 01/2025 MRP 120.00")),
        )
        assertEquals(
            listOf(ExpiryDate(2026, 8, 31, monthOnly = true)),
            parser.extractExpiryDates(listOf("EXP 08/2026 B.No. 10/2026 MRP 08/2026")),
        )
    }

    @Test
    fun manufacturingDateOnAdjacentLineNeverLeaksIntoExpiry() {
        val result = parser.parseLines(listOf("Crocin 650", "MFG 01/2024", "EXP 08/2026", "MRP Rs. 120"))
        assertEquals(ParseResult.Ok("Crocin 650", ExpiryDate(2026, 8, 31, monthOnly = true)), result)
    }

    // ---------------------------------------------------------------- conflicts and missing data

    @Test
    fun twoDifferentExpiryLinesAreAConflict() {
        assertEquals(
            ParseResult.Conflict,
            parser.parseLines(listOf("Crocin 650", "EXP 08/2026", "EXP 09/2026")),
        )
    }

    @Test
    fun twoDifferentDatesOnOneExpiryLineAreAConflict() {
        assertEquals(
            ParseResult.Conflict,
            parser.parseLines(listOf("Crocin 650", "EXP 08/2026 / 09/2026")),
        )
    }

    @Test
    fun monthOnlyAndFullDateForSameMonthAreAConflict() {
        assertEquals(
            ParseResult.Conflict,
            parser.parseLines(listOf("Crocin 650", "EXP 08/2026", "Use Before 15/08/2026")),
        )
    }

    @Test
    fun separateExpiryAnchorsOnOneLineCanConflict() {
        assertEquals(
            ParseResult.Conflict,
            parser.parseLines(listOf("Crocin 650", "MFG 01/2024 EXP 08/2026 EXP 09/2026")),
        )
    }

    @Test
    fun identicalExpiryInDifferentFormatsIsNotAConflict() {
        val result = parser.parseLines(listOf("Crocin 650", "EXP 08/2026", "Expiry: AUG 2026"))
        assertEquals(ParseResult.Ok("Crocin 650", ExpiryDate(2026, 8, 31, monthOnly = true)), result)
    }

    @Test
    fun missingExpiryIsReportedEvenWhenNameExists() {
        assertEquals(ParseResult.MissingExpiry, parser.parseLines(listOf("Crocin 650", "MRP Rs. 120")))
        assertEquals(ParseResult.MissingExpiry, parser.parseLines(listOf("Crocin 650", "EXP")))
        assertEquals(ParseResult.MissingExpiry, parser.parseLines(emptyList()))
    }

    @Test
    fun missingNameIsReportedWhenExpiryExistsWithoutCredibleName() {
        assertEquals(ParseResult.MissingName, parser.parseLines(listOf("EXP 08/2026")))
        assertEquals(
            ParseResult.MissingName,
            parser.parseLines(listOf("Rx only", "Store in a cool dry place", "Tablets", "Mfg. Date 01/2024", "EXP 08/2026")),
        )
        assertEquals(
            ParseResult.MissingName,
            parser.parseLines(listOf("LOT 12345", "B.No. 456", "MRP 120.00", "EXP 08/2026")),
        )
    }

    // ---------------------------------------------------------------- name heuristic

    @Test
    fun plausibleBrandLineBecomesPossibleName() {
        assertEquals("Crocin 650", parser.extractMedicineName(listOf("Crocin 650", "EXP 08/2026")))
        assertEquals(
            "Paracetamol Tablets",
            parser.extractMedicineName(listOf("Store in a cool dry place", "Paracetamol Tablets", "EXP 08/2026")),
        )
        assertEquals(
            "GSK",
            parser.extractMedicineName(listOf("Rx only", "Made in India", "GSK", "EXP 08/2026")),
        )
    }

    @Test
    fun nonNameLinesAreSkipped() {
        val lines = listOf(
            "Keep out of reach of children",
            "Dosage: as directed by the physician",
            "Each tablet contains Paracetamol 650 mg",
            "Mfg. Lic. No. 12345",
            "Made in India",
            "Rx only",
            "Tablets",
            "123456789 AB",
            "AB",
        )
        assertNull(parser.extractMedicineName(lines))
    }

    @Test
    fun nameIsCappedToSixtyCharacters() {
        val longLine = "ABCDEFGHIJ ".repeat(9).trim() // 98 characters, 9 words
        assertNull("More than eight words is not a credible name line", parser.extractMedicineName(listOf(longLine)))

        val manyChars = "A".repeat(75) // one very long token, 75 chars, 3..80 so considered
        assertEquals("A".repeat(60), parser.extractMedicineName(listOf(manyChars)))
    }

    @Test
    fun parseTextSplitsLinesAndNormalisesUnicodeSpacesAndDashes() {
        val text = "Crocin 650\nMFG\u00A001\u20132024\nEXP\u202F08/2026\nMRP\u00A0Rs. 120"
        assertEquals(
            ParseResult.Ok("Crocin 650", ExpiryDate(2026, 8, 31, monthOnly = true)),
            parser.parseText(text),
        )
    }

    @Test
    fun expiryDateComparisonAndNotExpiredHelper() {
        val earlier = ExpiryDate(2026, 7, 31, monthOnly = true)
        val later = ExpiryDate(2026, 8, 31, monthOnly = true)
        assertTrue(earlier < later)
        assertTrue(later.isNotExpiredOn(LocalDate.of(2026, 8, 1)))
        assertFalse(earlier.isNotExpiredOn(LocalDate.of(2026, 8, 1)))
    }
}
