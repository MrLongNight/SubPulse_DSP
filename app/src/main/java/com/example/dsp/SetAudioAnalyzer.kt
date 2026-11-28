package com.example.dsp

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * One-pass analysis of one complete, continuous DJ set.
 *
 * Feed decoded interleaved PCM in chunks before playback. The resulting gain is a single
 * constant value for the entire set; it is not an envelope follower or real-time AGC.
 */
enum class SetNormalizationIntensity(val targetRmsDbfs: Float) {
    SOFT(-18.0f),
    MID(-14.0f),
    EXTREME(-10.0f)
}

data class SetAnalysisResult(
    val rmsDbfs: Float,
    val peakDbfs: Float,
    val fixedGainDb: Float,
    val normalizedRmsDbfs: Float,
    val normalizedPeakDbfs: Float,
    val waveform: FloatArray
)

class SetAudioAnalyzer(
    private val totalFrames: Long,
    private val waveformBucketCount: Int = 128,
    private val ceilingDbfs: Float = -1.0f,
    private val maxGainDb: Float = 24.0f
) {
    private val waveformPeaks = FloatArray(waveformBucketCount)
    private var processedFrames = 0L
    private var sumSquares = 0.0
    private var sampleCount = 0L
    private var peak = 0.0

    init {
        require(totalFrames > 0L) { "A set must contain at least one audio frame" }
        require(waveformBucketCount > 0) { "Waveform must contain at least one bucket" }
        require(ceilingDbfs < 0.0f) { "Peak ceiling must remain below 0 dBFS" }
        require(maxGainDb >= 0.0f) { "Maximum gain cannot be negative" }
    }

    /** Adds interleaved floating-point PCM. Extra frames beyond the declared set length are ignored. */
    fun addPcm(interleavedPcm: FloatArray, channelCount: Int) {
        require(channelCount > 0) { "Channel count must be positive" }
        require(interleavedPcm.size % channelCount == 0) {
            "PCM sample count must be divisible by channel count"
        }

        val incomingFrames = interleavedPcm.size / channelCount
        val framesToRead = min(incomingFrames.toLong(), totalFrames - processedFrames).toInt()
        for (frame in 0 until framesToRead) {
            val absoluteFrame = processedFrames + frame
            val bucket = min(
                waveformBucketCount - 1,
                (absoluteFrame * waveformBucketCount / totalFrames).toInt()
            )
            val base = frame * channelCount
            for (channel in 0 until channelCount) {
                val raw = interleavedPcm[base + channel]
                val sample = if (raw.isFinite()) raw.toDouble() else 0.0
                val magnitude = abs(sample)
                sumSquares += sample * sample
                sampleCount++
                peak = max(peak, magnitude)
                waveformPeaks[bucket] = max(waveformPeaks[bucket], magnitude.toFloat())
            }
        }
        processedFrames += framesToRead
    }

    fun finish(intensity: SetNormalizationIntensity, allowPartial: Boolean = false): SetAnalysisResult {
        check(processedFrames > 0L && sampleCount > 0L) { "No decoded audio frames were analyzed" }
        if (!allowPartial) {
            check(processedFrames == totalFrames) { "Analyze the complete set before calculating its fixed gain" }
        }
        val rms = sqrt(sumSquares / sampleCount)
        val rmsDb = amplitudeToDbfs(rms)
        val peakDb = amplitudeToDbfs(peak)
        val loudnessGain = intensity.targetRmsDbfs - rmsDb
        val peakSafeGain = ceilingDbfs - peakDb
        val fixedGain = min(loudnessGain, peakSafeGain).coerceIn(-24.0f, maxGainDb)
        val normalizedWaveform = FloatArray(waveformBucketCount) { index ->
            (waveformPeaks[index] * dbToLinear(fixedGain)).coerceIn(0.0f, 1.0f)
        }

        return SetAnalysisResult(
            rmsDbfs = rmsDb,
            peakDbfs = peakDb,
            fixedGainDb = fixedGain,
            normalizedRmsDbfs = rmsDb + fixedGain,
            normalizedPeakDbfs = peakDb + fixedGain,
            waveform = normalizedWaveform
        )
    }

    private fun amplitudeToDbfs(amplitude: Double): Float =
        if (amplitude <= 0.0 || !amplitude.isFinite()) -96.0f
        else (20.0 * ln(amplitude) / ln(10.0)).toFloat().coerceIn(-96.0f, 12.0f)

    private fun dbToLinear(db: Float): Float =
        Math.pow(10.0, db.toDouble() / 20.0).toFloat()
}
