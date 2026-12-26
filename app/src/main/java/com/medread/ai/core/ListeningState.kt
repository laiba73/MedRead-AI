package com.medread.ai.core

/** The only three statuses displayed prominently on the camera screen. */
enum class DisplayStatus(val label: String) {
    LISTENING(ResultMessages.LISTENING),
    SCANNING(ResultMessages.SCANNING),
    SPEAKING(ResultMessages.SPEAKING),
}

/**
 * Determines whether Vosk may actively listen on the microphone.
 *
 * Listening starts only after BOTH camera and microphone permissions are granted, while the app is
 * in the foreground and the bundled Vosk model is ready.
 */
fun canStartVoiceListening(
    foreground: Boolean,
    cameraGranted: Boolean,
    microphoneGranted: Boolean,
    modelReady: Boolean,
    destroyed: Boolean = false,
): Boolean = foreground && cameraGranted && microphoneGranted && modelReady && !destroyed

/**
 * Pure Kotlin tracker for voice-command gating, speech echo cooldown, TalkBack coexistence,
 * duplicate filtering, and the single prominent screen status ("Listening", "Scanning", or "Speaking").
 */
class ListeningStateTracker(
    private val gate: VoiceCommandGate = VoiceCommandGate(),
    private val deduper: VoiceCommandDeduper = VoiceCommandDeduper(),
    private val speechResumeDelayMs: Long = SPEECH_RESUME_DELAY_MS,
    private val talkBackResumeDelayMs: Long = TALKBACK_RESUME_DELAY_MS,
) {
    var speechActive: Boolean = false
        private set
    private var speechCooldownUntilMs: Long = 0L

    var talkBackSpeaking: Boolean = false
        private set
    private var talkBackCooldownUntilMs: Long = 0L

    fun onSpeechStarted() {
        speechActive = true
        speechCooldownUntilMs = 0L
    }

    /**
     * Call whenever speech ends, fails, or is cancelled. Only "stop" is accepted during the short
     * cooldown window; all commands resume automatically once [speechResumeDelayMs] elapses.
     */
    fun onSpeechEnded(nowMs: Long) {
        if (!speechActive && speechCooldownUntilMs > nowMs) return
        speechActive = false
        speechCooldownUntilMs = nowMs + speechResumeDelayMs
    }

    fun onTalkBackSpeakingChanged(speaking: Boolean, nowMs: Long) {
        if (speaking) {
            talkBackSpeaking = true
            talkBackCooldownUntilMs = 0L
        } else if (talkBackSpeaking) {
            talkBackSpeaking = false
            talkBackCooldownUntilMs = nowMs + talkBackResumeDelayMs
        }
    }

    fun isInSpeechCooldown(nowMs: Long): Boolean = !speechActive && nowMs < speechCooldownUntilMs

    fun isTalkBackBlocked(nowMs: Long): Boolean = talkBackSpeaking || nowMs < talkBackCooldownUntilMs

    /**
     * Evaluates the state gate first and only then records/checks deduplication. Checking the gate
     * first ensures an ignored echo heard during speech cannot suppress a real command spoken shortly
     * after speech ends.
     */
    fun shouldAcceptCommand(command: VoiceCommand, scanState: ScanState, nowMs: Long): Boolean {
        val allowed = gate.shouldAccept(
            command = command,
            state = scanState,
            speechActive = speechActive,
            inSpeechCooldown = isInSpeechCooldown(nowMs),
            talkBackSpeaking = isTalkBackBlocked(nowMs),
        )
        if (!allowed) return false
        return deduper.accept(command, nowMs)
    }

    /** Returns the large status label shown over the camera: Listening, Scanning, or Speaking. */
    fun displayStatus(scanState: ScanState): DisplayStatus = when {
        scanState == ScanState.SCANNING -> DisplayStatus.SCANNING
        scanState == ScanState.SPEAKING || speechActive -> DisplayStatus.SPEAKING
        else -> DisplayStatus.LISTENING
    }

    fun resetDeduper() {
        deduper.reset()
    }

    companion object {
        const val SPEECH_RESUME_DELAY_MS = 600L
        const val TALKBACK_RESUME_DELAY_MS = 600L
    }
}
