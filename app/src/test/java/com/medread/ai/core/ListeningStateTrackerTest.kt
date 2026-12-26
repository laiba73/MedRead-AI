package com.medread.ai.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningStateTrackerTest {

    @Test
    fun listeningStartsOnlyWhenForegroundBothPermissionsAndModelReady() {
        assertTrue(
            canStartVoiceListening(
                foreground = true,
                cameraGranted = true,
                microphoneGranted = true,
                modelReady = true,
            ),
        )
        assertFalse(
            canStartVoiceListening(
                foreground = false,
                cameraGranted = true,
                microphoneGranted = true,
                modelReady = true,
            ),
        )
        assertFalse(
            canStartVoiceListening(
                foreground = true,
                cameraGranted = false,
                microphoneGranted = true,
                modelReady = true,
            ),
        )
        assertFalse(
            canStartVoiceListening(
                foreground = true,
                cameraGranted = true,
                microphoneGranted = false,
                modelReady = true,
            ),
        )
        assertFalse(
            canStartVoiceListening(
                foreground = true,
                cameraGranted = true,
                microphoneGranted = true,
                modelReady = false,
            ),
        )
        assertFalse(
            canStartVoiceListening(
                foreground = true,
                cameraGranted = true,
                microphoneGranted = true,
                modelReady = true,
                destroyed = true,
            ),
        )
    }

    @Test
    fun transientSpeechBlocksOtherCommandsAndShowsSpeaking() {
        val tracker = ListeningStateTracker()
        assertEquals(DisplayStatus.LISTENING, tracker.displayStatus(ScanState.IDLE))

        tracker.onSpeechStarted()
        assertEquals(DisplayStatus.SPEAKING, tracker.displayStatus(ScanState.IDLE))
        assertFalse(tracker.shouldAcceptCommand(VoiceCommand.SCAN, ScanState.IDLE, nowMs = 1000L))
        assertFalse(tracker.shouldAcceptCommand(VoiceCommand.REPEAT, ScanState.IDLE, nowMs = 1000L))
        assertFalse(tracker.shouldAcceptCommand(VoiceCommand.TORCH_ON, ScanState.IDLE, nowMs = 1000L))
        assertTrue(tracker.shouldAcceptCommand(VoiceCommand.STOP, ScanState.IDLE, nowMs = 1000L))
    }

    @Test
    fun allCommandsResumeShortlyAfterSpeechEnds() {
        val tracker = ListeningStateTracker(speechResumeDelayMs = 600L)
        tracker.onSpeechStarted()
        tracker.onSpeechEnded(nowMs = 2000L)

        assertEquals(DisplayStatus.LISTENING, tracker.displayStatus(ScanState.IDLE))
        assertFalse(tracker.shouldAcceptCommand(VoiceCommand.SCAN, ScanState.IDLE, nowMs = 2300L))
        assertFalse(tracker.shouldAcceptCommand(VoiceCommand.SCAN, ScanState.IDLE, nowMs = 2599L))
        assertTrue(tracker.shouldAcceptCommand(VoiceCommand.SCAN, ScanState.IDLE, nowMs = 2600L))
    }

    @Test
    fun rejectedEchoWhileSpeakingDoesNotSuppressRealCommandAfterCooldown() {
        val tracker = ListeningStateTracker(speechResumeDelayMs = 600L)
        tracker.onSpeechStarted()
        // App hears its own voice saying "Scan" at t=1000 -> rejected by gate.
        assertFalse(tracker.shouldAcceptCommand(VoiceCommand.SCAN, ScanState.IDLE, nowMs = 1000L))

        tracker.onSpeechEnded(nowMs = 1100L)
        // User says "Scan" right after cooldown ends (t=1700, only 700ms after echo, < 1500ms dedup window).
        assertTrue(tracker.shouldAcceptCommand(VoiceCommand.SCAN, ScanState.IDLE, nowMs = 1700L))
        // Duplicate immediately after IS ignored.
        assertFalse(tracker.shouldAcceptCommand(VoiceCommand.SCAN, ScanState.IDLE, nowMs = 2000L))
    }

    @Test
    fun talkBackSpeakingAndCooldownBlockAllCommands() {
        val tracker = ListeningStateTracker(talkBackResumeDelayMs = 600L)
        tracker.onTalkBackSpeakingChanged(speaking = true, nowMs = 1000L)
        assertFalse(tracker.shouldAcceptCommand(VoiceCommand.SCAN, ScanState.IDLE, nowMs = 1200L))
        assertFalse(tracker.shouldAcceptCommand(VoiceCommand.STOP, ScanState.IDLE, nowMs = 1200L))

        tracker.onTalkBackSpeakingChanged(speaking = false, nowMs = 2000L)
        assertFalse(tracker.shouldAcceptCommand(VoiceCommand.SCAN, ScanState.IDLE, nowMs = 2500L))
        assertTrue(tracker.shouldAcceptCommand(VoiceCommand.SCAN, ScanState.IDLE, nowMs = 2600L))
    }

    @Test
    fun displayStatusPrioritizesScanningThenSpeakingThenListening() {
        val tracker = ListeningStateTracker()
        assertEquals(DisplayStatus.LISTENING, tracker.displayStatus(ScanState.IDLE))

        tracker.onSpeechStarted()
        assertEquals(DisplayStatus.SPEAKING, tracker.displayStatus(ScanState.IDLE))
        // Even while "Scanning" prompt is spoken, status remains Scanning.
        assertEquals(DisplayStatus.SCANNING, tracker.displayStatus(ScanState.SCANNING))

        tracker.onSpeechEnded(nowMs = 1000L)
        assertEquals(DisplayStatus.SCANNING, tracker.displayStatus(ScanState.SCANNING))
        assertEquals(DisplayStatus.SPEAKING, tracker.displayStatus(ScanState.SPEAKING))
        assertEquals(DisplayStatus.LISTENING, tracker.displayStatus(ScanState.IDLE))
    }
}
