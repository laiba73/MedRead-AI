package com.medread.ai.core

/**
 * Decides which voice commands are accepted given the current scan/speech state.
 *
 * While a scan is running (SCANNING) or the app is speaking (SPEAKING), only "stop" is accepted, so
 * commands cannot interfere with an active scan or speech. While idle, all commands are accepted.
 */
class VoiceCommandGate {

    fun shouldAccept(command: VoiceCommand, state: ScanState): Boolean {
        if (state == ScanState.IDLE) return true
        return command == VoiceCommand.STOP
    }
}
