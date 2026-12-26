package com.medread.ai.core

/**
 * Builds the Vosk grammar for the command recognizer.
 *
 * The grammar is restricted to the accepted commands plus the catch-all "[unk]" token, so Vosk only
 * ever emits one of the command phrases or "[unk]". This keeps the recognizer offline (bundled model)
 * and prevents it from guessing arbitrary words.
 */
object VoskGrammar {

    /** The only commands the grammar may recognize. */
    val COMMANDS: List<String> = listOf(
        "scan", "start scan", "start scanning",
        "repeat", "torch on", "torch off", "stop",
    )

    const val UNK_TOKEN = "[unk]"

    /** Vosk expects the grammar as a JSON array of strings. */
    fun json(): String {
        val entries = COMMANDS + UNK_TOKEN
        return entries.joinToString(", ", prefix = "[", postfix = "]") { "\"$it\"" }
    }
}
