package com.medread.ai.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanStateMachineTest {
    private val machine = ScanStateMachine()

    @Test
    fun initialStateIsIdle() {
        assertEquals(ScanState.IDLE, machine.state)
    }

    @Test
    fun happyPathIsIdleScanningSpeakingIdle() {
        assertTrue(machine.requestScan())
        assertEquals(ScanState.SCANNING, machine.state)
        assertTrue(machine.requestResultSpeech())
        assertEquals(ScanState.SPEAKING, machine.state)
        assertTrue(machine.onSpeechFinished())
        assertEquals(ScanState.IDLE, machine.state)
    }

    @Test
    fun scanIsLockedUntilFinished() {
        assertTrue(machine.requestScan())
        assertFalse("Second scan while scanning must be ignored", machine.requestScan())
        assertEquals(ScanState.SCANNING, machine.state)
        assertFalse("Speech completion cannot fire while scanning", machine.onSpeechFinished())
        assertEquals(ScanState.SCANNING, machine.state)

        assertTrue(machine.requestResultSpeech())
        assertFalse("Scan while speaking must be ignored", machine.requestScan())
        assertFalse("Second result while speaking must be ignored", machine.requestResultSpeech())
        assertEquals(ScanState.SPEAKING, machine.state)
        assertTrue("Speech completion finishes the speaking state", machine.onSpeechFinished())
        assertEquals(ScanState.IDLE, machine.state)
        assertFalse("Speech completion finishes exactly once", machine.onSpeechFinished())
    }

    @Test
    fun resultSpeechOnlyAcceptedFromScanning() {
        assertFalse(machine.requestResultSpeech())
        assertEquals(ScanState.IDLE, machine.state)
        machine.requestScan()
        machine.requestResultSpeech()
        assertFalse(machine.requestResultSpeech())
    }

    @Test
    fun stopReturnsImmediatelyFromEveryState() {
        assertFalse("Already idle", machine.stop())
        assertEquals(ScanState.IDLE, machine.state)

        machine.requestScan()
        assertTrue(machine.stop())
        assertEquals(ScanState.IDLE, machine.state)
        assertFalse("Speech completion after stop must not change state", machine.onSpeechFinished())
        assertEquals(ScanState.IDLE, machine.state)

        machine.requestScan()
        machine.requestResultSpeech()
        assertTrue(machine.stop())
        assertEquals(ScanState.IDLE, machine.state)
        assertFalse(machine.onSpeechFinished())
        assertEquals(ScanState.IDLE, machine.state)
    }

    @Test
    fun tapStartsScanCancelsScanAndInterruptsSpeech() {
        assertEquals(TapAction.START_SCAN, machine.onTap())
        assertEquals(ScanState.SCANNING, machine.state)
        assertFalse("A tap-triggered scan must not double start", machine.requestScan())

        assertEquals(TapAction.CANCEL_SCAN, machine.onTap())
        assertEquals(ScanState.IDLE, machine.state)

        machine.requestScan()
        machine.requestResultSpeech()
        assertEquals(TapAction.STOP_SPEECH, machine.onTap())
        assertEquals(ScanState.IDLE, machine.state)
        assertFalse(machine.onSpeechFinished())
    }

    @Test
    fun repeatReplaysFromIdleOrSpeakingButNotWhileScanning() {
        assertTrue("Repeat from idle may announce a short info message", machine.requestRepeatSpeech())
        assertEquals(ScanState.SPEAKING, machine.state)
        assertTrue(machine.onSpeechFinished())
        assertEquals(ScanState.IDLE, machine.state)

        assertTrue(machine.requestRepeatSpeech())
        assertEquals(ScanState.SPEAKING, machine.state)
        assertTrue("Repeat while speaking replaces current utterance", machine.requestRepeatSpeech())
        assertEquals(ScanState.SPEAKING, machine.state)
        assertTrue(machine.onSpeechFinished())

        machine.requestScan()
        assertFalse(machine.requestRepeatSpeech())
        assertEquals(ScanState.SCANNING, machine.state)
    }

    @Test
    fun informationalSpeechRunsOnlyFromIdle() {
        assertTrue(machine.requestInfoSpeech())
        assertEquals(ScanState.SPEAKING, machine.state)
        assertFalse(machine.requestInfoSpeech())
        assertTrue(machine.onSpeechFinished())
        assertEquals(ScanState.IDLE, machine.state)

        machine.requestScan()
        assertFalse(machine.requestInfoSpeech())
        assertEquals(ScanState.SCANNING, machine.state)
    }
}
