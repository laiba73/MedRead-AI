package com.medread.ai.core

/**
 * Extracts the recognized text from a Vosk result JSON string, e.g. `{"text":"scan"}`.
 * Returns null when the result does not contain a "text" field.
 */
object VoskHypothesis {

    private val TEXT_PATTERN = Regex("\"text\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

    fun text(json: String): String? {
        val match = TEXT_PATTERN.find(json) ?: return null
        return match.groupValues[1]
    }
}
