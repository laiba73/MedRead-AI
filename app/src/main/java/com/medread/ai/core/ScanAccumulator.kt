package com.medread.ai.core

import java.time.LocalDate

enum class UnsafeReason { CONFLICT, MISSING_EXPIRY, MISSING_NAME, UNREADABLE }

sealed class ScanDecision {
    /** First valid frame is remembered; a second consecutive sharp, confident frame is still needed. */
    object Pending : ScanDecision()

    /** The frame's OCR confidence was too low. The consecutive-frame streak is reset. */
    object RejectedLowConfidence : ScanDecision()

    /** Two consecutive sharp, confident frames agreed (or two consecutive frames were unreadable). */
    data class Accepted(val medicineName: String, val expiry: ExpiryDate) : ScanDecision()
    data class Unsafe(val reason: UnsafeReason) : ScanDecision()
}

/**
 * Multi-frame stability + anti-misidentification logic (pure Kotlin, no Android imports).
 *
 *  - A blurry frame or a low-OCR-confidence frame resets the consecutive-frame streak.
 *  - One good frame is only remembered as pending; OCR text is accepted only when two consecutive good
 *    frames give the same expiry validity date.
 *  - Two different expiry dates (inside one frame or across two frames) are a conflict -> never guess.
 *  - Two consecutive good frames with no expiry date / no credible medicine name are reported unsafe.
 */
class ScanAccumulator(
    private val parser: MedicineParser = MedicineParser(),
    private val minOcrConfidence: Float = DEFAULT_MIN_OCR_CONFIDENCE,
) {
    private var firstValid: ParseResult.Ok? = null
    private var lastUnsafe: UnsafeReason? = null
    private var missingExpiryStreak = 0
    private var missingNameStreak = 0

    fun reset() {
        firstValid = null
        lastUnsafe = null
        missingExpiryStreak = 0
        missingNameStreak = 0
    }

    /** A blurry / dark / over-exposed frame breaks the "2 consecutive sharp frames" requirement. */
    fun onRejectedFrame() {
        firstValid = null
        lastUnsafe = null
        missingExpiryStreak = 0
        missingNameStreak = 0
    }

    /**
     * Feed one sharp frame's OCR lines and its aggregate OCR confidence (0..1).
     *
     * [ocrConfidence] is null only when the OCR engine did not report a usable confidence value for any
     * line; in that case the sharpness gate and the conservative parser still apply, and two agreeing
     * frames are still required. A reported confidence below [minOcrConfidence] rejects the frame.
     * [today] is accepted for API symmetry; expiry comparison happens when the result is spoken.
     */
    @Suppress("UNUSED_PARAMETER")
    fun onFrame(lines: List<String>, ocrConfidence: Float?, today: LocalDate? = null): ScanDecision {
        if (ocrConfidence != null && (!ocrConfidence.isFinite() || ocrConfidence < minOcrConfidence)) {
            onRejectedFrame()
            return ScanDecision.RejectedLowConfidence
        }
        return when (val parsed = parser.parseLines(lines)) {
            is ParseResult.Conflict -> {
                reset()
                ScanDecision.Unsafe(UnsafeReason.CONFLICT)
            }
            ParseResult.MissingExpiry -> {
                firstValid = null
                missingNameStreak = 0
                missingExpiryStreak++
                if (missingExpiryStreak >= REQUIRED_FRAMES) {
                    reset()
                    lastUnsafe = UnsafeReason.MISSING_EXPIRY
                    ScanDecision.Unsafe(UnsafeReason.MISSING_EXPIRY)
                } else {
                    lastUnsafe = UnsafeReason.MISSING_EXPIRY
                    ScanDecision.Pending
                }
            }
            ParseResult.MissingName -> {
                firstValid = null
                missingExpiryStreak = 0
                missingNameStreak++
                if (missingNameStreak >= REQUIRED_FRAMES) {
                    reset()
                    lastUnsafe = UnsafeReason.MISSING_NAME
                    ScanDecision.Unsafe(UnsafeReason.MISSING_NAME)
                } else {
                    lastUnsafe = UnsafeReason.MISSING_NAME
                    ScanDecision.Pending
                }
            }
            is ParseResult.Ok -> {
                missingExpiryStreak = 0
                missingNameStreak = 0
                val previous = firstValid
                if (previous == null) {
                    firstValid = parsed
                    ScanDecision.Pending
                } else if (previous.expiry.validUntil == parsed.expiry.validUntil) {
                    reset()
                    ScanDecision.Accepted(previous.medicineName, previous.expiry)
                } else {
                    reset()
                    ScanDecision.Unsafe(UnsafeReason.CONFLICT)
                }
            }
        }
    }

    /** Called when the scan window times out before two agreeing frames were obtained. */
    fun timeoutDecision(): ScanDecision.Unsafe =
        ScanDecision.Unsafe(lastUnsafe ?: UnsafeReason.UNREADABLE)

    companion object {
        const val REQUIRED_FRAMES = 2
        const val DEFAULT_MIN_OCR_CONFIDENCE = 0.55f
    }
}
