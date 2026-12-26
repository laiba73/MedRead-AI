package com.medread.ai.core

/**
 * Decides which voice commands are accepted given the current scan, speech, cooldown, and TalkBack state.
 *
 *  - While TalkBack is actively speaking, all commands are ignored so the screen reader cannot trigger them.
 *  - While a scan is running (SCANNING), the app is speaking (SPEAKING or transient TTS), or during the
 *    short cooldown right after speech ends/fails/is cancelled, only "stop" is accepted.
 *  - Otherwise (idle and quiet), all commands are accepted.
 */
class VoiceCommandGate {

    fun shouldAccept(command: VoiceCommand, state: ScanState): Boolean {
        if (state == ScanState.IDLE) return true
        return command == VoiceCommand.STOP
    }

    fun shouldAccept(
        command: VoiceCommand,
        state: ScanState,
        speechActive: Boolean,
        inSpeechCooldown: Boolean,
        talkBackSpeaking: Boolean = false,
    ): Boolean {
        if (talkBackSpeaking) return false
        if (state == ScanState.IDLE && !speechActive && !inSpeechCooldown) return true
        return command == VoiceCommand.STOP
    }
}
