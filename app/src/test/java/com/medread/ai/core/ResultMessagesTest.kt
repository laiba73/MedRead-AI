package com.medread.ai.core

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultMessagesTest {
    private val name = "Crocin 650"

    @Test
    fun expiredMedicineUsesExactWarningWording() {
        val expiry = ExpiryDate(2026, 8, 31, monthOnly = true)
        val result = ResultMessages.forMedicine(name, expiry, LocalDate.of(2026, 9, 1))
        assertTrue(result.expired)
        assertEquals(
            "Possible medicine name: Crocin 650. Expiry date: August 2026. " +
                "Warning! This medicine is expired. Do not use it.",
            result.text,
        )
    }

    @Test
    fun lastValidDayIsNotYetExpired() {
        val expiry = ExpiryDate(2026, 8, 31, monthOnly = true)
        val result = ResultMessages.forMedicine(name, expiry, LocalDate.of(2026, 8, 31))
        assertFalse(result.expired)
        assertEquals(
            "Possible medicine name: Crocin 650. Expiry date: August 2026. " +
                "The printed expiry date has not passed. Please confirm with a pharmacist.",
            result.text,
        )
    }

    @Test
    fun futureExpiryUsesPharmacistAdviceAndNeverSaysSafe() {
        val expiry = ExpiryDate(2027, 1, 31, monthOnly = true)
        val result = ResultMessages.forMedicine(name, expiry, LocalDate.of(2026, 12, 26))
        assertFalse(result.expired)
        assertTrue(result.text.startsWith("Possible medicine name: Crocin 650. Expiry date: January 2027."))
        assertTrue(result.text.endsWith(ResultMessages.NOT_EXPIRED_ADVICE))
        assertFalse(result.text.contains("safe", ignoreCase = true))
        assertFalse(result.text.contains("good to take", ignoreCase = true))
    }

    @Test
    fun fullDateIsSpokenWithDay() {
        val expiry = ExpiryDate(2026, 8, 15, monthOnly = false)
        val justBefore = ResultMessages.forMedicine(name, expiry, LocalDate.of(2026, 8, 14))
        val onDay = ResultMessages.forMedicine(name, expiry, LocalDate.of(2026, 8, 15))
        val after = ResultMessages.forMedicine(name, expiry, LocalDate.of(2026, 8, 16))
        assertTrue(justBefore.text.contains("Expiry date: 15 August 2026."))
        assertFalse(justBefore.expired)
        assertFalse(onDay.expired)
        assertTrue(onDay.text.contains("Expiry date: 15 August 2026."))
        assertTrue(after.expired)
        assertTrue(after.text.endsWith(ResultMessages.EXPIRED_WARNING))
    }

    @Test
    fun unsafeFallbackIsExactAndNeverGuesses() {
        val unsafe = ResultMessages.unsafe()
        assertEquals("I cannot read this safely. Turn the box or ask someone.", unsafe.text)
        assertFalse(unsafe.expired)
    }

    @Test
    fun auxiliaryWordingIsConservative() {
        assertEquals("MedRead is ready. Say Scan.", ResultMessages.LAUNCH)
        assertEquals("Listening", ResultMessages.LISTENING)
        assertEquals("Scanning", ResultMessages.SCANNING)
        assertEquals("Speaking", ResultMessages.SPEAKING)
        assertEquals("No result to repeat yet. Say Scan or tap the screen.", ResultMessages.NO_RESULT_TO_REPEAT)
        assertEquals("Warning! This medicine is expired. Do not use it.", ResultMessages.EXPIRED_WARNING)
        assertEquals(
            "The printed expiry date has not passed. Please confirm with a pharmacist.",
            ResultMessages.NOT_EXPIRED_ADVICE,
        )
    }

    @Test
    fun noSpokenMessageContainsTheWordStop() {
        val stopWord = Regex("\\bstop\\b", RegexOption.IGNORE_CASE)
        val expiredResult = ResultMessages.forMedicine(
            name,
            ExpiryDate(2026, 8, 31, monthOnly = true),
            LocalDate.of(2026, 9, 1),
        ).text
        val futureResult = ResultMessages.forMedicine(
            name,
            ExpiryDate(2027, 1, 31, monthOnly = true),
            LocalDate.of(2026, 12, 26),
        ).text
        val allMessages = listOf(
            ResultMessages.SCANNING,
            ResultMessages.UNSAFE,
            ResultMessages.EXPIRED_WARNING,
            ResultMessages.NOT_EXPIRED_ADVICE,
            ResultMessages.NO_RESULT_TO_REPEAT,
            ResultMessages.STOPPED,
            ResultMessages.READY,
            ResultMessages.LAUNCH,
            ResultMessages.LISTENING,
            ResultMessages.SPEAKING,
            ResultMessages.MIC_PERMISSION_NEEDED,
            ResultMessages.PERMISSIONS_NEEDED,
            ResultMessages.TORCH_UNAVAILABLE,
            ResultMessages.CAMERA_UNAVAILABLE,
            VoiceSetupMessages.TTS_MISSING,
            expiredResult,
            futureResult,
        )
        for (message in allMessages) {
            assertFalse("Spoken message must not contain 'stop': $message", stopWord.containsMatchIn(message))
        }
    }
}
