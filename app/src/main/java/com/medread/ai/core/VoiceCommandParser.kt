package com.medread.ai.core

import java.util.Locale

enum class VoiceCommand { SCAN, REPEAT, TORCH_ON, TORCH_OFF, STOP }

/**
 * Pure whole-utterance voice-command matcher.
 *
 * The only accepted commands are the ones the app documents: "scan", "start scan", "start scanning",
 * "repeat", "torch on", "torch off", and "stop". Anything else — including a sentence that merely
 * contains a command word — is rejected. Case, spacing and punctuation are normalised first.
 */
object VoiceCommandParser {

    private val PHRASES: Map<String, VoiceCommand> = buildMap {
        fun add(command: VoiceCommand, vararg phrases: String) {
            for (phrase in phrases) put(phrase, command)
        }
        add(
            VoiceCommand.SCAN,
            "scan", "start scan", "start scanning",
        )
        add(
            VoiceCommand.REPEAT,
            "repeat",
        )
        add(
            VoiceCommand.TORCH_ON,
            "torch on",
        )
        add(
            VoiceCommand.TORCH_OFF,
            "torch off",
        )
        add(
            VoiceCommand.STOP,
            "stop",
        )
    }

    /** The exact command phrases accepted by the parser. */
    val COMMAND_PHRASES: List<String> = PHRASES.keys.toList()

    private val PUNCTUATION = Regex("[^a-z0-9' ]")
    private val SPACES = Regex("\\s+")

    fun parse(rawText: String): VoiceCommand? {
        val text = normalize(rawText)
        if (text.isEmpty()) return null
        return PHRASES[text]
    }

    private fun normalize(raw: String): String = raw
        .lowercase(Locale.US)
        .replace(PUNCTUATION, " ")
        .replace(SPACES, " ")
        .trim()
}
