package com.medread.ai.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameQualityTest {

    private fun checkerboard(
        width: Int,
        height: Int,
        rowStride: Int = width,
        pixelStride: Int = 1,
        dark: Int = 40,
        bright: Int = 215,
        // Two-pixel cells stay visible when the analyser samples every second pixel.
        blockSize: Int = 2,
    ): ByteArray {
        val data = ByteArray(height * rowStride)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val cell = (x / blockSize + y / blockSize) % 2
                data[y * rowStride + x * pixelStride] = (if (cell == 0) dark else bright).toByte()
            }
        }
        return data
    }

    @Test
    fun flatFrameHasNoSharpnessAndIsRejected() {
        val luma = ByteArray(48 * 48) { 128.toByte() }
        val quality = FrameQualityAnalyzer.analyzeLuma(luma, 48, 48)
        assertEquals(0f, quality.sharpness, 0.001f)
        assertEquals(128f, quality.meanLuma, 0.001f)
        assertFalse(quality.acceptable)
    }

    @Test
    fun smoothGradientIsRejectedAsBlurry() {
        val width = 64
        val height = 32
        val luma = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                luma[y * width + x] = (x * 4).toByte()
            }
        }
        val quality = FrameQualityAnalyzer.analyzeLuma(luma, width, height)
        assertEquals(0f, quality.sharpness, 0.001f)
        assertFalse(quality.acceptable)
    }

    @Test
    fun sharpHighContrastFrameIsAccepted() {
        val width = 48
        val height = 48
        val quality = FrameQualityAnalyzer.analyzeLuma(checkerboard(width, height), width, height)
        assertTrue("Expected high Laplacian variance, was ${quality.sharpness}", quality.sharpness > 10_000f)
        assertEquals(127.5f, quality.meanLuma, 1f)
        assertTrue(quality.acceptable)
    }

    @Test
    fun sharpFrameWithLargerTextBlocksIsAccepted() {
        val width = 64
        val height = 48
        val luma = checkerboard(width, height, dark = 70, bright = 190, blockSize = 6)
        val quality = FrameQualityAnalyzer.analyzeLuma(luma, width, height)
        assertTrue(quality.sharpness > FrameQualityAnalyzer.DEFAULT_MIN_SHARPNESS)
        assertEquals(130f, quality.meanLuma, 1f)
        assertTrue(quality.acceptable)
    }

    @Test
    fun tooDarkFrameIsRejectedEvenWhenSharp() {
        val width = 40
        val height = 40
        val luma = checkerboard(width, height, dark = 5, bright = 25)
        val quality = FrameQualityAnalyzer.analyzeLuma(luma, width, height)
        assertTrue(quality.sharpness > FrameQualityAnalyzer.DEFAULT_MIN_SHARPNESS)
        assertTrue(quality.meanLuma < FrameQualityAnalyzer.DEFAULT_MIN_MEAN_LUMA)
        assertFalse(quality.acceptable)
    }

    @Test
    fun overExposedFrameIsRejectedEvenWhenSharp() {
        val width = 40
        val height = 40
        val luma = checkerboard(width, height, dark = 244, bright = 255)
        val quality = FrameQualityAnalyzer.analyzeLuma(luma, width, height)
        assertTrue(quality.meanLuma > FrameQualityAnalyzer.DEFAULT_MAX_MEAN_LUMA)
        assertFalse(quality.acceptable)
    }

    @Test
    fun paddedRowStrideIsHandledWithoutReadingPadding() {
        val width = 32
        val height = 24
        val rowStride = 64
        val luma = checkerboard(width, height, rowStride = rowStride)
        val quality = FrameQualityAnalyzer.analyzeLuma(luma, width, height, rowStride = rowStride, pixelStride = 1)
        assertEquals("Padding bytes must not affect mean luma", 127.5f, quality.meanLuma, 1f)
        assertTrue(quality.acceptable)
    }

    @Test
    fun pixelStrideGreaterThanOneIsHandled() {
        val width = 32
        val height = 24
        val pixelStride = 2
        val rowStride = width * pixelStride
        val luma = ByteArray(height * rowStride) { 0 }
        val active = checkerboard(width, height, rowStride = rowStride, pixelStride = pixelStride)
        active.copyInto(luma)
        val quality = FrameQualityAnalyzer.analyzeLuma(
            luma,
            width,
            height,
            rowStride = rowStride,
            pixelStride = pixelStride,
        )
        assertEquals(127.5f, quality.meanLuma, 1f)
        assertTrue(quality.acceptable)
    }

    @Test
    fun undersizedBufferIsRejectedSafely() {
        val quality = FrameQualityAnalyzer.analyzeLuma(ByteArray(10), width = 32, height = 32)
        assertEquals(0f, quality.sharpness, 0.001f)
        assertEquals(0f, quality.meanLuma, 0.001f)
        assertFalse(quality.acceptable)
    }

    @Test
    fun invalidDimensionsOrStepAreRejectedSafely() {
        assertFalse(FrameQualityAnalyzer.analyzeLuma(ByteArray(16), 0, 4).acceptable)
        assertFalse(FrameQualityAnalyzer.analyzeLuma(ByteArray(16), 4, 0).acceptable)
        assertFalse(FrameQualityAnalyzer.analyzeLuma(ByteArray(16), 4, 4, rowStride = 0).acceptable)
        assertFalse(FrameQualityAnalyzer.analyzeLuma(ByteArray(16), 4, 4, pixelStride = 0).acceptable)
        assertFalse(FrameQualityAnalyzer.analyzeLuma(ByteArray(16), 4, 4, sampleStep = 0).acceptable)
    }

    @Test
    fun frameWithNoInteriorSamplesIsRejected() {
        val luma = checkerboard(4, 4)
        val quality = FrameQualityAnalyzer.analyzeLuma(luma, 4, 4, sampleStep = 2)
        assertEquals(0f, quality.sharpness, 0.001f)
        assertFalse(quality.acceptable)
    }

    @Test
    fun thresholdsCanBeTightenedByCaller() {
        val width = 48
        val height = 48
        val luma = checkerboard(width, height)
        val baseline = FrameQualityAnalyzer.analyzeLuma(luma, width, height)
        assertTrue(baseline.acceptable)
        val strict = FrameQualityAnalyzer.analyzeLuma(luma, width, height, minSharpness = baseline.sharpness + 1f)
        assertFalse(strict.acceptable)
    }
}
