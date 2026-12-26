package com.medread.ai.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandGateTest {

    private val gate = VoiceCommandGate()

    @Test
    fun whileIdleEveryCommandIsAccepted() {
        for (command in listOf(VoiceCommand.SCAN, VoiceCommand.REPEAT, VoiceCommand.TORCH_ON, VoiceCommand.TORCH_OFF, VoiceCommand.STOP)) {
            assertTrue("$command should be accepted while idle", gate.shouldAccept(command, ScanState.IDLE))
        }
    }

    @Test
    fun whileScanningOnlyStopIsAccepted() {
        for (command in listOf(VoiceCommand.SCAN, VoiceCommand.REPEAT, VoiceCommand.TORCH_ON, VoiceCommand.TORCH_OFF)) {
            assertFalse("$command must be ignored while scanning", gate.shouldAccept(command, ScanState.SCANNING))
        }
        assertTrue(gate.shouldAccept(VoiceCommand.STOP, ScanState.SCANNING))
    }

    @Test
    fun whileSpeakingOnlyStopIsAccepted() {
        for (command in listOf(VoiceCommand.SCAN, VoiceCommand.REPEAT, VoiceCommand.TORCH_ON, VoiceCommand.TORCH_OFF)) {
            assertFalse("$command must be ignored while speaking", gate.shouldAccept(command, ScanState.SPEAKING))
        }
        assertTrue(gate.shouldAccept(VoiceCommand.STOP, ScanState.SPEAKING))
    }

    @Test
    fun whileTransientSpeechOrCooldownIsActiveOnlyStopIsAccepted() {
        for (command in listOf(VoiceCommand.SCAN, VoiceCommand.REPEAT, VoiceCommand.TORCH_ON, VoiceCommand.TORCH_OFF)) {
            assertFalse(
                "$command must be ignored during transient speech",
                gate.shouldAccept(command, ScanState.IDLE, speechActive = true, inSpeechCooldown = false),
            )
            assertFalse(
                "$command must be ignored during speech cooldown",
                gate.shouldAccept(command, ScanState.IDLE, speechActive = false, inSpeechCooldown = true),
            )
        }
        assertTrue(gate.shouldAccept(VoiceCommand.STOP, ScanState.IDLE, speechActive = true, inSpeechCooldown = false))
        assertTrue(gate.shouldAccept(VoiceCommand.STOP, ScanState.IDLE, speechActive = false, inSpeechCooldown = true))
    }

    @Test
    fun whileTalkBackIsSpeakingAllCommandsAreIgnored() {
        for (command in VoiceCommand.entries) {
            assertFalse(
                "$command must be ignored while TalkBack is speaking",
                gate.shouldAccept(
                    command,
                    ScanState.IDLE,
                    speechActive = false,
                    inSpeechCooldown = false,
                    talkBackSpeaking = true,
                ),
            )
        }
    }
}
