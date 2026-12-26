package com.medread.ai.core

/**
 * Plain-language setup guidance shown on screen (and read by TalkBack) when the offline English
 * text-to-speech voice is missing.
 *
 * Voice commands are no longer provided by Android SpeechRecognizer; they use the bundled Vosk model
 * (vosk-model-small-en-us), so there are no language-pack download messages.
 */
object VoiceSetupMessages {

    const val TTS_MISSING =
        "Offline English text to speech is not ready. MedRead AI needs an offline English voice to " +
            "speak its messages. No offline voice is installed on this device."
}
