package com.medread.ai.core

import kotlin.math.max

/** Result of checking one camera frame's luma plane for focus and exposure. */
data class FrameQuality(
    val sharpness: Float,
    val meanLuma: Float,
    val acceptable: Boolean,
)

/**
 * Pure Kotlin frame-quality gate for CameraX YUV_420_888 luma planes.
 *
 * A blurry, too-dark or over-exposed frame must never feed the OCR accumulator because it could inject
 * garbage text or a wrong expiry date. Sharpness is the variance of the 4-neighbour Laplacian on a sampled
 * grid of the luma plane; a flat or smoothly blurred image has near-zero Laplacian variance.
 */
object FrameQualityAnalyzer {
    const val DEFAULT_MIN_SHARPNESS = 40f
    const val DEFAULT_MIN_MEAN_LUMA = 25f
    const val DEFAULT_MAX_MEAN_LUMA = 240f
    const val DEFAULT_SAMPLE_STEP = 2

    fun analyzeLuma(
        luma: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int = width,
        pixelStride: Int = 1,
        sampleStep: Int = DEFAULT_SAMPLE_STEP,
        minSharpness: Float = DEFAULT_MIN_SHARPNESS,
        minMeanLuma: Float = DEFAULT_MIN_MEAN_LUMA,
        maxMeanLuma: Float = DEFAULT_MAX_MEAN_LUMA,
    ): FrameQuality {
        if (width <= 0 || height <= 0 || rowStride <= 0 || pixelStride <= 0 || sampleStep <= 0) {
            return FrameQuality(0f, 0f, acceptable = false)
        }
        val required = (height - 1).toLong() * rowStride + (width - 1).toLong() * pixelStride + 1
        if (required > luma.size.toLong()) {
            return FrameQuality(0f, 0f, acceptable = false)
        }

        var lumaSum = 0L
        var lumaCount = 0L
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                lumaSum += luma[y * rowStride + x * pixelStride].toInt() and 0xFF
                lumaCount++
                x += sampleStep
            }
            y += sampleStep
        }
        val meanLuma = if (lumaCount == 0L) 0f else lumaSum.toFloat() / lumaCount.toFloat()

        val stepBytes = sampleStep * pixelStride
        val stepRow = sampleStep * rowStride
        var lapSum = 0.0
        var lapSquareSum = 0.0
        var lapCount = 0L
        y = sampleStep
        while (y < height - sampleStep) {
            var x = sampleStep
            while (x < width - sampleStep) {
                val index = y * rowStride + x * pixelStride
                val center = luma[index].toInt() and 0xFF
                val up = luma[index - stepRow].toInt() and 0xFF
                val down = luma[index + stepRow].toInt() and 0xFF
                val left = luma[index - stepBytes].toInt() and 0xFF
                val right = luma[index + stepBytes].toInt() and 0xFF
                val laplacian = (4 * center - up - down - left - right).toDouble()
                lapSum += laplacian
                lapSquareSum += laplacian * laplacian
                lapCount++
                x += sampleStep
            }
            y += sampleStep
        }

        val sharpness = if (lapCount == 0L) {
            0f
        } else {
            val mean = lapSum / lapCount
            max(0.0, lapSquareSum / lapCount - mean * mean).toFloat()
        }
        val acceptable = lapCount > 0L &&
            sharpness >= minSharpness &&
            meanLuma in minMeanLuma..maxMeanLuma
        return FrameQuality(sharpness, meanLuma, acceptable)
    }
}
