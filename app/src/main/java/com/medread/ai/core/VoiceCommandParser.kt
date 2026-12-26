package com.medread.ai.core

import java.util.Locale

enum class VoiceCommand { SCAN, REPEAT, TORCH_ON, TORCH_OFF, STOP }

/**
 * Pure whole-utterance voice-command matcher.
 *
 * Commands are matched ONLY when the complete (normalised) utterance is one of the accepted phrases, so
 * background conversation or MedRead AI's own speech ("Scanning...", "Possible medicine name...") never
 * triggers a command. Optional wake-like prefixes ("MedRead", "Med Read", "Hey MedRead") and "please" are
 * stripped before matching.
 */
object VoiceCommandParser {

    private val PHRASES: Map<String, VoiceCommand> = buildMap {
        fun add(command: VoiceCommand, vararg phrases: String) {
            for (phrase in phrases) put(phrase, command)
        }
        add(
            VoiceCommand.SCAN,
            "scan", "read", "read it", "read medicine", "read the medicine", "read box", "read the box",
            "scan medicine", "scan the medicine", "scan box", "scan the box", "read medicine box",
            "read the medicine box", "scan medicine box", "scan the medicine box", "read label", "scan label",
        )
        add(
            VoiceCommand.REPEAT,
            "repeat", "repeat that", "repeat it", "say again", "say that again", "read again", "repeat result",
        )
        add(
            VoiceCommand.TORCH_ON,
            "torch on", "turn on torch", "turn torch on", "turn the torch on", "light on", "turn on light",
            "turn the light on", "flashlight on", "turn on flashlight", "turn flashlight on",
            "turn the flashlight on",
        )
        add(
            VoiceCommand.TORCH_OFF,
            "torch off", "turn off torch", "turn torch off", "turn the torch off", "light off", "turn off light",
            "turn the light off", "flashlight off", "turn off flashlight", "turn flashlight off",
            "turn the flashlight off",
        )
        add(
            VoiceCommand.STOP,
            "stop", "cancel", "stop reading", "stop scan", "stop scanning", "be quiet", "quiet",
        )
    }

    private val WAKE_PREFIXES = listOf("hey medread", "hey med read", "medread", "med read")
    private val PUNCTUATION = Regex("[^a-z0-9' ]")
    private val SPACES = Regex("\\s+")

    fun parse(rawText: String): VoiceCommand? {
        var text = normalize(rawText)
        if (text.isEmpty()) return null
        for (prefix in WAKE_PREFIXES) {
            if (text == prefix) return null
            if (text.startsWith("$prefix ")) {
                text = text.removePrefix("$prefix ").trim()
                break
            }
        }
        if (text.startsWith("please ")) text = text.removePrefix("please ").trim()
        if (text.endsWith(" please")) text = text.removeSuffix(" please").trim()
        if (text.isEmpty()) return null
        return PHRASES[text]
    }

    private fun normalize(raw: String): String = raw
        .lowercase(Locale.US)
        .replace(PUNCTUATION, " ")
        .replace(SPACES, " ")
        .trim()
}
