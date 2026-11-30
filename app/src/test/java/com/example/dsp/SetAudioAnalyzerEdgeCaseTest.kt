package com.example.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SetAudioAnalyzerEdgeCaseTest {

    @Test
    fun extraDecodedFramesCannotChangeWholeSetStatisticsOrWaveform() {
        val analyzer = SetAudioAnalyzer(totalFrames = 2L)
        analyzer.addPcm(floatArrayOf(0.1f, 0.2f, 0.99f, 0.99f), channelCount = 1)

        val result = analyzer.finish(SetNormalizationIntensity.SOFT)

        val expectedRmsDb = 20.0 * kotlin.math.log10(kotlin.math.sqrt((0.01 + 0.04) / 2.0))
        val expectedPeakDb = 20.0 * kotlin.math.log10(0.2)
        assertEquals(expectedRmsDb.toFloat(), result.rmsDbfs, 0.01f)
        assertEquals(expectedPeakDb.toFloat(), result.peakDbfs, 0.01f)
        assertTrue("Extra frames must not leak into the final waveform", result.waveform[0] < 0.3f)
        assertTrue(result.normalizedPeakDbfs <= -1.0f + 0.01f)
    }

    @Test
    fun nonFiniteSamplesAreSilencedInsteadOfPoisoningSetStatistics() {
        val analyzer = SetAudioAnalyzer(totalFrames = 4L)
        analyzer.addPcm(floatArrayOf(0.25f, Float.NaN, Float.POSITIVE_INFINITY, -0.25f), channelCount = 1)

        val result = analyzer.finish(SetNormalizationIntensity.MID)

        val expectedRms = kotlin.math.sqrt(0.125 / 4.0)
        val expectedRmsDb = 20.0 * kotlin.math.log10(expectedRms)
        val expectedPeakDb = 20.0 * kotlin.math.log10(0.25)
        val expectedNormalizedWaveformPeak =
            0.25f * Math.pow(10.0, result.fixedGainDb.toDouble() / 20.0).toFloat()

        assertEquals(expectedRmsDb.toFloat(), result.rmsDbfs, 0.01f)
        assertEquals(expectedPeakDb.toFloat(), result.peakDbfs, 0.01f)
        assertTrue(result.fixedGainDb.isFinite())
        assertTrue(result.waveform.all { it.isFinite() })
        assertEquals(expectedNormalizedWaveformPeak, result.waveform.max(), 0.001f)
    }

    @Test
    fun invalidChannelLayoutIsRejectedBeforeMutatingAnalyzer() {
        val analyzer = SetAudioAnalyzer(totalFrames = 2L)

        assertThrows(IllegalArgumentException::class.java) {
            analyzer.addPcm(floatArrayOf(0.1f, 0.2f, 0.3f), channelCount = 2)
        }

        analyzer.addPcm(floatArrayOf(0.1f, 0.1f, 0.2f, 0.2f), channelCount = 2)
        val result = analyzer.finish(SetNormalizationIntensity.MID)
        assertTrue(result.rmsDbfs.isFinite())
    }

    @Test
    fun silenceNeverProducesUnboundedPositiveGain() {
        val analyzer = SetAudioAnalyzer(totalFrames = 16L)
        analyzer.addPcm(FloatArray(32), channelCount = 2)

        val result = analyzer.finish(SetNormalizationIntensity.EXTREME)

        assertEquals(24.0f, result.fixedGainDb, 0.001f)
        assertEquals(-96.0f, result.rmsDbfs, 0.001f)
        assertTrue(result.waveform.all { it == 0.0f })
    }
}
