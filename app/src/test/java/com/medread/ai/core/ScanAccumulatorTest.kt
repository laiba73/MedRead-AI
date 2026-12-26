package com.medread.ai.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanAccumulatorTest {
    private val accumulator = ScanAccumulator()
    private val crocinLines = listOf("Crocin 650", "EXP 08/2026", "MRP Rs. 120")
    private val expectedExpiry = ExpiryDate(2026, 8, 31, monthOnly = true)

    @Test
    fun oneGoodFrameIsNotEnough() {
        assertEquals(ScanDecision.Pending, accumulator.onFrame(crocinLines, 0.92f))
    }

    @Test
    fun twoConsecutiveAgreeingFramesAreAccepted() {
        assertEquals(ScanDecision.Pending, accumulator.onFrame(crocinLines, 0.92f))
        val decision = accumulator.onFrame(listOf("Crocin 650", "Expiry: AUG 2026"), 0.81f)
        assertEquals(ScanDecision.Accepted("Crocin 650", expectedExpiry), decision)
    }

    @Test
    fun rejectedFrameBreaksTheConsecutiveStreak() {
        assertEquals(ScanDecision.Pending, accumulator.onFrame(crocinLines, 0.92f))
        accumulator.onRejectedFrame()
        assertEquals(ScanDecision.Pending, accumulator.onFrame(crocinLines, 0.92f))
        assertTrue(accumulator.onFrame(crocinLines, 0.92f) is ScanDecision.Accepted)
    }

    @Test
    fun lowConfidenceFrameIsRejectedAndBreaksTheStreak() {
        assertEquals(ScanDecision.Pending, accumulator.onFrame(crocinLines, 0.90f))
        assertEquals(
            ScanDecision.RejectedLowConfidence,
            accumulator.onFrame(crocinLines, ScanAccumulator.DEFAULT_MIN_OCR_CONFIDENCE - 0.01f),
        )
        assertEquals("Previous frame must have been forgotten", ScanDecision.Pending, accumulator.onFrame(crocinLines, 0.90f))
        assertTrue(accumulator.onFrame(crocinLines, 0.90f) is ScanDecision.Accepted)
    }

    @Test
    fun nonFiniteConfidenceIsRejected() {
        assertEquals(ScanDecision.RejectedLowConfidence, accumulator.onFrame(crocinLines, Float.NaN))
        assertEquals(ScanDecision.RejectedLowConfidence, accumulator.onFrame(crocinLines, Float.POSITIVE_INFINITY))
        assertEquals(ScanDecision.RejectedLowConfidence, accumulator.onFrame(crocinLines, -1f))
    }

    @Test
    fun confidenceExactlyAtThresholdIsAccepted() {
        assertEquals(
            ScanDecision.Pending,
            accumulator.onFrame(crocinLines, ScanAccumulator.DEFAULT_MIN_OCR_CONFIDENCE),
        )
    }

    @Test
    fun unavailableConfidenceStillRequiresTwoAgreeingFrames() {
        assertEquals(ScanDecision.Pending, accumulator.onFrame(crocinLines, null))
        assertTrue(accumulator.onFrame(crocinLines, null) is ScanDecision.Accepted)
    }

    @Test
    fun customConfidenceThresholdIsRespected() {
        val strict = ScanAccumulator(minOcrConfidence = 0.9f)
        assertEquals(ScanDecision.RejectedLowConfidence, strict.onFrame(crocinLines, 0.89f))
        assertEquals(ScanDecision.Pending, strict.onFrame(crocinLines, 0.90f))
    }

    @Test
    fun twoConsecutiveFramesWithoutExpiryAreUnsafe() {
        val noExpiry = listOf("Crocin 650", "MRP Rs. 120")
        assertEquals(ScanDecision.Pending, accumulator.onFrame(noExpiry, 0.9f))
        assertEquals(ScanDecision.Unsafe(UnsafeReason.MISSING_EXPIRY), accumulator.onFrame(noExpiry, 0.9f))
    }

    @Test
    fun blurryFrameResetsMissingExpiryStreakAndTimeoutIsUnreadable() {
        val noExpiry = listOf("Crocin 650", "MRP Rs. 120")
        assertEquals(ScanDecision.Pending, accumulator.onFrame(noExpiry, 0.9f))
        accumulator.onRejectedFrame()
        assertEquals("Rejected frame must clear stale unsafe reason", ScanDecision.Unsafe(UnsafeReason.UNREADABLE), accumulator.timeoutDecision())
        assertEquals(ScanDecision.Pending, accumulator.onFrame(noExpiry, 0.9f))
    }

    @Test
    fun timeoutAfterOneMissingExpiryFrameReportsMissingExpiry() {
        val noExpiry = listOf("Crocin 650", "MRP Rs. 120")
        assertEquals(ScanDecision.Pending, accumulator.onFrame(noExpiry, 0.9f))
        assertEquals(ScanDecision.Unsafe(UnsafeReason.MISSING_EXPIRY), accumulator.timeoutDecision())
    }

    @Test
    fun timeoutWithNoGoodFramesIsUnreadable() {
        assertEquals(ScanDecision.Unsafe(UnsafeReason.UNREADABLE), accumulator.timeoutDecision())
    }

    @Test
    fun twoConsecutiveFramesWithoutNameAreUnsafe() {
        val noName = listOf("EXP 08/2026")
        assertEquals(ScanDecision.Pending, accumulator.onFrame(noName, 0.9f))
        assertEquals(ScanDecision.Unsafe(UnsafeReason.MISSING_NAME), accumulator.onFrame(noName, 0.9f))
    }

    @Test
    fun conflictInsideOneFrameIsImmediatelyUnsafe() {
        val conflict = listOf("Crocin 650", "EXP 08/2026", "EXP 09/2026")
        assertEquals(ScanDecision.Unsafe(UnsafeReason.CONFLICT), accumulator.onFrame(conflict, 0.95f))
    }

    @Test
    fun conflictBetweenTwoFramesIsUnsafe() {
        assertEquals(ScanDecision.Pending, accumulator.onFrame(crocinLines, 0.9f))
        val otherMonth = listOf("Crocin 650", "EXP 09/2026")
        assertEquals(ScanDecision.Unsafe(UnsafeReason.CONFLICT), accumulator.onFrame(otherMonth, 0.9f))
    }

    @Test
    fun accumulatorRecoversAfterUnsafeDecisionWithFreshFrames() {
        val noExpiry = listOf("Crocin 650", "MRP Rs. 120")
        accumulator.onFrame(noExpiry, 0.9f)
        assertEquals(ScanDecision.Unsafe(UnsafeReason.MISSING_EXPIRY), accumulator.onFrame(noExpiry, 0.9f))

        assertEquals(ScanDecision.Pending, accumulator.onFrame(crocinLines, 0.9f))
        assertEquals(ScanDecision.Accepted("Crocin 650", expectedExpiry), accumulator.onFrame(crocinLines, 0.9f))
    }

    @Test
    fun missingExpiryThenValidFrameThenAgreementStillNeedsTwoValidFrames() {
        val noExpiry = listOf("Crocin 650", "MRP Rs. 120")
        assertEquals(ScanDecision.Pending, accumulator.onFrame(noExpiry, 0.9f))
        assertEquals(ScanDecision.Pending, accumulator.onFrame(crocinLines, 0.9f))
        assertEquals(ScanDecision.Accepted("Crocin 650", expectedExpiry), accumulator.onFrame(crocinLines, 0.9f))
    }

    @Test
    fun differentNameOnSecondFrameStillAcceptsStableExpiry() {
        assertEquals(ScanDecision.Pending, accumulator.onFrame(crocinLines, 0.9f))
        val decision = accumulator.onFrame(listOf("Crocin 650mg", "EXP 08/2026"), 0.9f)
        assertEquals(ScanDecision.Accepted("Crocin 650", expectedExpiry), decision)
    }
}
