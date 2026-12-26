package com.medread.ai.core

/**
 * Plain-language setup guidance shown on screen (and read by TalkBack) and spoken when an offline voice
 * component is missing. Android does not let an app silently install a speech pack, so MedRead AI explains
 * exactly where to enable one and keeps every button usable in the meantime.
 */
object VoiceSetupMessages {
    const val TTS_MISSING =
        "Offline English text to speech is not ready. Open Android Settings, then System, Languages and input, " +
            "Text to speech output. Install or enable an offline English voice, for example English United States. " +
            "Then return to MedRead AI and tap Retry voice."

    const val SPEECH_MISSING =
        "Offline English voice commands are not ready. Open Android Settings, then System, Languages and input, " +
            "Voice input or On-device recognition, and download English. On some phones open Google, Settings, " +
            "Voice, Offline speech recognition and download English United States. Then return to MedRead AI and " +
            "tap Retry voice. You can still tap the screen or use the buttons."

    const val BOTH_MISSING =
        "Offline voice is not fully set up. Open Android Settings, then System, Languages and input. Install or " +
            "enable an offline English voice under Text to speech output, and download offline English under " +
            "Voice input or On-device recognition. On some phones offline speech recognition is under Google, " +
            "Settings, Voice, Offline speech recognition. Then return to MedRead AI and tap Retry voice. You can " +
            "still tap the screen or use the buttons."

    const val MIC_DENIED =
        "Microphone permission is off, so voice commands are unavailable. You can still tap the screen or use the " +
            "Scan, Repeat, and Torch buttons. To enable voice commands, allow microphone access for MedRead AI " +
            "in Android Settings."

    /** Persistent on-screen notice for the current permission / offline-voice state. */
    fun notice(ttsMissing: Boolean, speechMissing: Boolean, micDenied: Boolean): String? {
        if (micDenied) return MIC_DENIED
        return when {
            ttsMissing && speechMissing -> BOTH_MISSING
            ttsMissing -> TTS_MISSING
            speechMissing -> SPEECH_MISSING
            else -> null
        }
    }
}
