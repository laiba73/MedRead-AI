package com.medread.ai.core

import java.time.LocalDate

/** A fully formed, safety-reviewed utterance plus whether it is an urgent expiry warning. */
data class SpokenResult(
    val text: String,
    val expired: Boolean,
)

/**
 * Central source of every spoken result. Keeping these strings in pure Kotlin lets unit tests lock down
 * the exact wording. The app never tells anyone that a medicine is "safe" or "good to take": a date that
 * has not passed is only reported as "not passed yet" and the user is told to confirm with a pharmacist.
 *
 * No spoken message contains the word "stop": while the app is speaking, only a "stop" voice command is
 * accepted so the app never hears its own voice.
 */
object ResultMessages {
    const val SCANNING = "Scanning"
    const val UNSAFE = "I cannot read this safely. Turn the box or ask someone."
    const val EXPIRED_WARNING = "Warning! This medicine is expired. Do not use it."
    const val NOT_EXPIRED_ADVICE = "The printed expiry date has not passed. Please confirm with a pharmacist."
    const val NO_RESULT_TO_REPEAT = "No result to repeat yet. Say Scan or tap the screen."
    const val STOPPED = "Done. Tap the screen or say Scan."
    const val READY = "Ready. Tap the screen or say Scan."
    const val LAUNCH = "MedRead is ready. Say Scan."
    const val LISTENING = "Listening"
    const val SPEAKING = "Speaking"
    const val MIC_PERMISSION_NEEDED =
        "Microphone permission is needed for voice commands. Allow microphone access for MedRead AI in " +
            "Android Settings. Android's permission dialog may need TalkBack or help the first time."
    const val PERMISSIONS_NEEDED =
        "MedRead AI needs camera and microphone permissions. Tap Continue to allow them. " +
            "Android's permission dialog may need TalkBack or help the first time."
    const val TORCH_UNAVAILABLE = "Torch is not available on this camera."
    const val CAMERA_UNAVAILABLE =
        "Camera could not start. Close other camera apps and restart MedRead AI."

    fun unsafe(): SpokenResult = SpokenResult(UNSAFE, expired = false)

    /**
     * Builds the result for a medicine that passed the parser and two-frame stability checks.
     *
     * The printed expiry date is inclusive: on the last valid day the medicine is "not expired"; from the
     * following day it is expired. Month-only dates are stored with their last calendar day, so a box
     * printed "EXP 08/2026" is valid through 31 August 2026.
     */
    fun forMedicine(name: String, expiry: ExpiryDate, today: LocalDate): SpokenResult {
        val detected = "Possible medicine name: $name. Expiry date: ${expiry.spokenDate()}."
        return if (expiry.isExpiredOn(today)) {
            SpokenResult("$detected $EXPIRED_WARNING", expired = true)
        } else {
            SpokenResult("$detected $NOT_EXPIRED_ADVICE", expired = false)
        }
    }
}
