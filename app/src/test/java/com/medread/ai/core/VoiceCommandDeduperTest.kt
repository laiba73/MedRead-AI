package com.medread.ai.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandDeduperTest {

    @Test
    fun firstCommandIsAccepted() {
        val deduper = VoiceCommandDeduper()
        assertTrue(deduper.accept(VoiceCommand.SCAN, nowMs = 1000L))
    }

    @Test
    fun duplicateOfTheSameCommandWithinTheWindowIsIgnored() {
        val deduper = VoiceCommandDeduper()
        assertTrue(deduper.accept(VoiceCommand.SCAN, nowMs = 1000L))
        // 500ms later: still inside the dedup window.
        assertFalse(deduper.accept(VoiceCommand.SCAN, nowMs = 1500L))
    }

    @Test
    fun sameCommandAfterTheWindowIsAcceptedAgain() {
        val deduper = VoiceCommandDeduper()
        assertTrue(deduper.accept(VoiceCommand.SCAN, nowMs = 1000L))
        // 1600ms after the first, outside the window.
        assertTrue(deduper.accept(VoiceCommand.SCAN, nowMs = 2600L))
    }

    @Test
    fun aDifferentCommandIsAcceptedImmediately() {
        val deduper = VoiceCommandDeduper()
        assertTrue(deduper.accept(VoiceCommand.SCAN, nowMs = 1000L))
        assertTrue(deduper.accept(VoiceCommand.REPEAT, nowMs = 1100L))
        assertTrue(deduper.accept(VoiceCommand.STOP, nowMs = 1200L))
    }

    @Test
    fun resetAllowsTheSameCommandImmediately() {
        val deduper = VoiceCommandDeduper()
        assertTrue(deduper.accept(VoiceCommand.SCAN, nowMs = 1000L))
        assertFalse(deduper.accept(VoiceCommand.SCAN, nowMs = 1200L))
        deduper.reset()
        assertTrue(deduper.accept(VoiceCommand.SCAN, nowMs = 1200L))
    }

    @Test
    fun clockRegressionDoesNotSwallowCommand() {
        val deduper = VoiceCommandDeduper()
        assertTrue(deduper.accept(VoiceCommand.SCAN, nowMs = 5000L))
        assertTrue(deduper.accept(VoiceCommand.SCAN, nowMs = 1000L))
    }
}
