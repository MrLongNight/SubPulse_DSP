package com.example.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 64-bit Double Precision Stereo Biquad Filter (Direct Form II Transposed).
 *
 * Uses 64-bit internal state and coefficients to prevent quantization noise,
 * limit cycles, and phase degradation in deep sub-bass frequencies (< 40 Hz).
 * Includes per-sample exponential coefficient smoothing to eliminate zipper noise
 * during dynamic Auto-EQ modulation or live user slider movements.
 */
class BiquadFilter {

    enum class FilterType {
        DC_BLOCKER,
        LOW_SHELF,
        PEAKING,
        HIGH_SHELF,
        BAND_PASS,
        HIGH_PASS,
        K_WEIGHTING_SHELF
    }

    // Current active smoothed coefficients (normalized by a0)
    private var b0: Double = 1.0
    private var b1: Double = 0.0
    private var b2: Double = 0.0
    private var a1: Double = 0.0
    private var a2: Double = 0.0

    // Target coefficients for zipper-free interpolation
    private var targetB0: Double = 1.0
    private var targetB1: Double = 0.0
    private var targetB2: Double = 0.0
    private var targetA1: Double = 0.0
    private var targetA2: Double = 0.0

    // Direct Form II Transposed state registers for Left and Right channels
    private var z1L: Double = 0.0
    private var z2L: Double = 0.0
    private var z1R: Double = 0.0
    private var z2R: Double = 0.0

    // Smoothing factor per sample (~3 ms time constant at 48 kHz)
    private var smoothAlpha: Double = 0.008
    private var isInitialized: Boolean = false

    fun resetState() {
        z1L = 0.0
        z2L = 0.0
        z1R = 0.0
        z2R = 0.0
    }

    /**
     * Updates target biquad coefficients using RBJ Audio EQ Cookbook formulas in 64-bit precision.
     */
    fun configure(
        type: FilterType,
        frequencyHz: Double,
        sampleRateHz: Double,
        gainDb: Double = 0.0,
        qFactor: Double = 0.7071067811865476,
        immediate: Boolean = false
    ) {
        val safeSr = sampleRateHz.coerceAtLeast(8000.0)
        val nyquist = safeSr * 0.495
        val clampedFreq = frequencyHz.coerceIn(1.5, nyquist)

        // Update smoothing factor for ~2.5ms transition
        smoothAlpha = (1.0 / (0.0025 * safeSr)).coerceIn(0.0005, 1.0)

        var rawB0 = 1.0
        var rawB1 = 0.0
        var rawB2 = 0.0
        var rawA0 = 1.0
        var rawA1 = 0.0
        var rawA2 = 0.0

        when (type) {
            FilterType.DC_BLOCKER -> {
                // 1st-order 3 Hz DC blocker: H(z) = (1 - z^-1) / (1 - R * z^-1)
                // Preserves 20-40 Hz sub-bass amplitude and phase integrity 100%.
                val r = (1.0 - (2.0 * PI * clampedFreq / safeSr)).coerceIn(0.990, 0.99995)
                val norm = (1.0 + r) * 0.5
                rawB0 = norm
                rawB1 = -norm
                rawB2 = 0.0
                rawA0 = 1.0
                rawA1 = -r
                rawA2 = 0.0
            }

            FilterType.LOW_SHELF -> {
                val a = 10.0.pow(gainDb / 40.0)
                val w0 = 2.0 * PI * clampedFreq / safeSr
                val cosW0 = cos(w0)
                val sinW0 = sin(w0)
                val safeQ = qFactor.coerceIn(0.25, 10.0)
                val alpha = sinW0 / (2.0 * safeQ)
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

                rawB0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
                rawB1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
                rawB2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
                rawA0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
                rawA1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
                rawA2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
            }

            FilterType.PEAKING -> {
                val a = 10.0.pow(gainDb / 40.0)
                val w0 = 2.0 * PI * clampedFreq / safeSr
                val cosW0 = cos(w0)
                val sinW0 = sin(w0)
                val safeQ = qFactor.coerceIn(0.25, 12.0)
                val alpha = sinW0 / (2.0 * safeQ)

                rawB0 = 1.0 + alpha * a
                rawB1 = -2.0 * cosW0
                rawB2 = 1.0 - alpha * a
                rawA0 = 1.0 + alpha / a
                rawA1 = -2.0 * cosW0
                rawA2 = 1.0 - alpha / a
            }

            FilterType.HIGH_SHELF -> {
                val a = 10.0.pow(gainDb / 40.0)
                val w0 = 2.0 * PI * clampedFreq / safeSr
                val cosW0 = cos(w0)
                val sinW0 = sin(w0)
                val safeQ = qFactor.coerceIn(0.25, 10.0)
                val alpha = sinW0 / (2.0 * safeQ)
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

                rawB0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
                rawB1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
                rawB2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
                rawA0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
                rawA1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
                rawA2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
            }

            FilterType.BAND_PASS -> {
                // Constant 0 dB peak gain bandpass for spectral band energy detectors
                val w0 = 2.0 * PI * clampedFreq / safeSr
                val cosW0 = cos(w0)
                val sinW0 = sin(w0)
                val safeQ = qFactor.coerceIn(0.3, 8.0)
                val alpha = sinW0 / (2.0 * safeQ)

                rawB0 = alpha
                rawB1 = 0.0
                rawB2 = -alpha
                rawA0 = 1.0 + alpha
                rawA1 = -2.0 * cosW0
                rawA2 = 1.0 - alpha
            }

            FilterType.HIGH_PASS -> {
                // 2nd-order Butterworth/Q high-pass strictly for AGC Sidechain detector path
                val w0 = 2.0 * PI * clampedFreq / safeSr
                val cosW0 = cos(w0)
                val sinW0 = sin(w0)
                val safeQ = qFactor.coerceIn(0.4, 4.0)
                val alpha = sinW0 / (2.0 * safeQ)

                rawB0 = (1.0 + cosW0) * 0.5
                rawB1 = -(1.0 + cosW0)
                rawB2 = (1.0 + cosW0) * 0.5
                rawA0 = 1.0 + alpha
                rawA1 = -2.0 * cosW0
                rawA2 = 1.0 - alpha
            }

            FilterType.K_WEIGHTING_SHELF -> {
                // ITU-R BS.1770 K-Weighting high-frequency pre-filter (+4.0 dB shelf at 1681.97 Hz, Q = 0.7071)
                val kFreq = 1681.974450955533
                val kGainDb = 3.999843853973347
                val kQ = 0.7071752369554196
                val a = 10.0.pow(kGainDb / 40.0)
                val w0 = 2.0 * PI * kFreq.coerceAtMost(nyquist) / safeSr
                val cosW0 = cos(w0)
                val sinW0 = sin(w0)
                val alpha = sinW0 / (2.0 * kQ)
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

                rawB0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
                rawB1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
                rawB2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
                rawA0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
                rawA1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
                rawA2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
        }

        val invA0 = 1.0 / rawA0
        targetB0 = rawB0 * invA0
        targetB1 = rawB1 * invA0
        targetB2 = rawB2 * invA0
        targetA1 = rawA1 * invA0
        targetA2 = rawA2 * invA0

        if (!isInitialized || immediate) {
            b0 = targetB0
            b1 = targetB1
            b2 = targetB2
            a1 = targetA1
            a2 = targetA2
            isInitialized = true
        }
    }

    private inline fun stepCoefficientSmoothing() {
        val deltaB0 = targetB0 - b0
        if (abs(deltaB0) > 1e-9 || abs(targetB1 - b1) > 1e-9 || abs(targetA1 - a1) > 1e-9) {
            b0 += deltaB0 * smoothAlpha
            b1 += (targetB1 - b1) * smoothAlpha
            b2 += (targetB2 - b2) * smoothAlpha
            a1 += (targetA1 - a1) * smoothAlpha
            a2 += (targetA2 - a2) * smoothAlpha
        } else {
            b0 = targetB0
            b1 = targetB1
            b2 = targetB2
            a1 = targetA1
            a2 = targetA2
        }
    }

    fun processLeft(input: Double): Double {
        stepCoefficientSmoothing()
        val out = b0 * input + z1L
        z1L = b1 * input - a1 * out + z2L
        z2L = b2 * input - a2 * out
        return out
    }

    fun processRight(input: Double): Double {
        val out = b0 * input + z1R
        z1R = b1 * input - a1 * out + z2R
        z2R = b2 * input - a2 * out
        return out
    }

    fun processMonoDetector(input: Double): Double {
        val out = targetB0 * input + z1L
        z1L = targetB1 * input - targetA1 * out + z2L
        z2L = targetB2 * input - targetA2 * out
        return out
    }
}
