package com.medread.ai.core

enum class ScanState { IDLE, SCANNING, SPEAKING }

enum class TapAction { START_SCAN, CANCEL_SCAN, STOP_SPEECH }

/**
 * Anti-spam state machine: IDLE -> SCANNING -> SPEAKING -> IDLE.
 *
 * Only one scan can run at a time. A scan trigger is ignored while scanning or speaking, a result is only
 * accepted from SCANNING, and speech completion only returns to IDLE from SPEAKING. Stop always returns to
 * IDLE immediately. Pure Kotlin so every transition is covered by JVM unit tests.
 */
class ScanStateMachine {
    var state: ScanState = ScanState.IDLE
        private set

    /** Voice "Scan"/"Read" (or programmatic scan trigger). Ignored unless IDLE. */
    fun requestScan(): Boolean {
        if (state != ScanState.IDLE) return false
        state = ScanState.SCANNING
        return true
    }

    /** A scan result is ready to be spoken. Only valid while SCANNING. */
    fun requestResultSpeech(): Boolean {
        if (state != ScanState.SCANNING) return false
        state = ScanState.SPEAKING
        return true
    }

    /** A short informational announcement (torch unavailable, nothing to repeat). Only from IDLE. */
    fun requestInfoSpeech(): Boolean {
        if (state != ScanState.IDLE) return false
        state = ScanState.SPEAKING
        return true
    }

    /** "Repeat" replays the last result. Ignored while SCANNING; from IDLE/SPEAKING it ends in SPEAKING. */
    fun requestRepeatSpeech(): Boolean = when (state) {
        ScanState.SCANNING -> false
        ScanState.IDLE, ScanState.SPEAKING -> {
            state = ScanState.SPEAKING
            true
        }
    }

    /** TTS finished the current utterance. Only SPEAKING returns to IDLE. */
    fun onSpeechFinished(): Boolean {
        if (state != ScanState.SPEAKING) return false
        state = ScanState.IDLE
        return true
    }

    /** "Stop" or a tap during SCANNING/SPEAKING. Always leaves the machine IDLE. */
    fun stop(): Boolean {
        val wasActive = state != ScanState.IDLE
        state = ScanState.IDLE
        return wasActive
    }

    /**
     * Tap anywhere on the camera preview:
     *  - IDLE -> start a scan (SCANNING)
     *  - SCANNING -> cancel the scan (IDLE)
     *  - SPEAKING -> interrupt speech immediately (IDLE)
     */
    fun onTap(): TapAction = when (state) {
        ScanState.IDLE -> {
            state = ScanState.SCANNING
            TapAction.START_SCAN
        }
        ScanState.SCANNING -> {
            state = ScanState.IDLE
            TapAction.CANCEL_SCAN
        }
        ScanState.SPEAKING -> {
            state = ScanState.IDLE
            TapAction.STOP_SPEECH
        }
    }
}
