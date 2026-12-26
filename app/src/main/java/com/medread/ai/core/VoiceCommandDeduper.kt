package com.medread.ai.core

/**
 * Ignores duplicate command results.
 *
 * Vosk can emit the same recognized command more than once for one spoken utterance, and the same
 * command may be heard again shortly after. A command is only dispatched the first time it is seen;
 * a repeat of the same command within [DEDUP_WINDOW_MS] is a duplicate and is ignored.
 */
class VoiceCommandDeduper {

    private var lastCommand: VoiceCommand? = null
    private var lastTimeMs: Long = 0L

    companion object {
        const val DEDUP_WINDOW_MS = 1500L
    }

    fun accept(command: VoiceCommand, nowMs: Long): Boolean {
        val elapsed = nowMs - lastTimeMs
        if (lastCommand == command && elapsed >= 0L && elapsed < DEDUP_WINDOW_MS) return false
        lastCommand = command
        lastTimeMs = nowMs
        return true
    }

    fun reset() {
        lastCommand = null
        lastTimeMs = 0L
    }
}
