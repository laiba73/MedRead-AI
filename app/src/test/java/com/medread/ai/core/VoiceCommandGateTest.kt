package com.medread.ai.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandGateTest {

    private val gate = VoiceCommandGate()

    @Test
    fun whileIdleEveryCommandIsAccepted() {
        for (command in listOf(VoiceCommand.SCAN, VoiceCommand.REPEAT, VoiceCommand.TORCH_ON, VoiceCommand.TORCH_OFF, VoiceCommand.STOP)) {
            assertTrue(gate.shouldAccept(command, ScanState.IDLE), "$command should be accepted while idle")
        }
    }

    @Test
    fun whileScanningOnlyStopIsAccepted() {
        for (command in listOf(VoiceCommand.SCAN, VoiceCommand.REPEAT, VoiceCommand.TORCH_ON, VoiceCommand.TORCH_OFF)) {
            assertFalse(gate.shouldAccept(command, ScanState.SCANNING), "$command must be ignored while scanning")
        }
        assertTrue(gate.shouldAccept(VoiceCommand.STOP, ScanState.SCANNING))
    }

    @Test
    fun whileSpeakingOnlyStopIsAccepted() {
        for (command in listOf(VoiceCommand.SCAN, VoiceCommand.REPEAT, VoiceCommand.TORCH_ON, VoiceCommand.TORCH_OFF)) {
            assertFalse(gate.shouldAccept(command, ScanState.SPEAKING), "$command must be ignored while speaking")
        }
        assertTrue(gate.shouldAccept(VoiceCommand.STOP, ScanState.SPEAKING))
    }
}
