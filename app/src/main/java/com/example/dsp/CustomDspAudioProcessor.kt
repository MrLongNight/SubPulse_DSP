package com.example.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Zero-Allocation, Full-Range 64-Bit Internal Precision Media3 AudioProcessor.
 *
 * Implements the 5-stage mastering & club sound pipeline without Android AudioFX APIs:
 * - Stage 0: 3 Hz 1st-Order DC-Blocker (100% Sub-Bass preservation down to 10 Hz).
 * - Stage 1: Adaptive 5-Band Dynamic Auto-EQ (Spectral Balancer) with DJ Break/Kill Freeze.
 * - Stage 2: 5-Band Full-Parametric Static EQ (including JBL Tune 210 Hardware-Fix).
 * - Stage 3: Pre-Gain + K-Weighted Sidechain AGC with High-Pass Detector & Break Freeze.
 * - Stage 4: Soft-Knee Tanh Clipper & True-Stereo Lookahead Brickwall Limiter.
 * - Stage 5: Sleep-Optimized True-Peak/RMS Metering + 2048-Sample Radix-2 FFT (~45 fps).
 */
@UnstableApi
class CustomDspAudioProcessor(
    private val outputFloatPcm: Boolean = true
) : AudioProcessor {

    companion object {
        private const val FFT_SIZE = 2048
        private const val FFT_HALF = FFT_SIZE / 2
        private const val NUM_LOG_BANDS = 64
        private const val NUM_AUTO_EQ_BANDS = 5
        private const val NUM_STATIC_EQ_BANDS = 5
        private const val SCOPE_SAMPLES = 128
        private const val MAX_LOOKAHEAD_SAMPLES = 512 // Covers up to 5.0 ms at 96 kHz
        private const val AUTO_EQ_UPDATE_INTERVAL = 32
        private const val MIN_DB = -60.0f
        private const val EPSILON = 1e-12
    }

    // Thread-safe atomic state references updated from UI / DataStore
    private val autoEqRef = AtomicReference(AutoEqState())
    private val staticEqRef = AtomicReference(StaticEqState())
    private val dynamicsRef = AtomicReference(DynamicsState())

    private val autoEqDirty = AtomicBoolean(true)
    private val staticEqDirty = AtomicBoolean(true)
    private val dynamicsDirty = AtomicBoolean(true)
    private val isUiVisible = AtomicBoolean(true)

    private val _meteringFlow = MutableSharedFlow<MeteringData>(
        replay = 1,
        extraBufferCapacity = 2,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val meteringFlow: SharedFlow<MeteringData> = _meteringFlow.asSharedFlow()

    private var inputAudioFormat: AudioFormat = AudioFormat.NOT_SET
    private var outputAudioFormat: AudioFormat = AudioFormat.NOT_SET
    private var sampleRateHz: Double = 48000.0
    private var channelCount: Int = 2
    private var inputEnded: Boolean = false

    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var internalByteBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER

    // --- Stage 0: 3 Hz DC Blocker ---
    private val dcBlockerFilter = BiquadFilter()

    // --- Stage 1: 5-Band Dynamic Auto-EQ ---
    private val autoEqDetectorFilters = Array(NUM_AUTO_EQ_BANDS) { BiquadFilter() }
    private val autoEqAudioFilters = Array(NUM_AUTO_EQ_BANDS) { BiquadFilter() }
    private val autoEqBandEnergyEnv = DoubleArray(NUM_AUTO_EQ_BANDS) { 1e-6 }
    private val currentDynamicEqGainsDb = FloatArray(NUM_AUTO_EQ_BANDS) { 0.0f }
    private var broadbandEnergyEnv: Double = 1e-6
    private var autoEqSampleCounter: Int = 0

    // Intrinsic broadband energy compensation offsets so pink-like electronic music
    // measures flat against the target offsets
    private val bandIntrinsicReferenceOffsetsDb = doubleArrayOf(-6.5, -5.0, -7.0, -10.5, -15.5)

    // --- Stage 2: 5-Band Parametric Static EQ ---
    private val staticEqFilters = Array(NUM_STATIC_EQ_BANDS) { BiquadFilter() }

    // --- Stage 3: Sidechain K-Weighted AGC ---
    private val agcSidechainHpFilter = BiquadFilter()
    private val agcSidechainKFilter = BiquadFilter()
    private var agcSidechainMeanSquare: Double = 1e-6
    private var currentAgcGainDb: Double = 0.0
    private var isAgcFrozenState: Boolean = false

    // --- Stage 4: True-Stereo Lookahead Brickwall Limiter ---
    private val lookaheadBufferL = DoubleArray(MAX_LOOKAHEAD_SAMPLES)
    private val lookaheadBufferR = DoubleArray(MAX_LOOKAHEAD_SAMPLES)
    private var lookaheadWriteIdx: Int = 0
    private var lookaheadSamples: Int = 96
    private var limiterEnvelopeGain: Double = 1.0
    private var minLimiterGainInFrame: Double = 1.0

    // --- Stage 5: Pre-allocated FFT & Metering Buffers (Zero GC in queueInput) ---
    private val fftRingBuffer = DoubleArray(FFT_SIZE)
    private var fftWriteIdx: Int = 0
    private var samplesSinceLastMeterEmit: Int = 0
    private var meterEmitIntervalSamples: Int = 1066 // ~45 fps at 48 kHz

    private val hannWindow = DoubleArray(FFT_SIZE)
    private val bitReversedIndices = IntArray(FFT_SIZE)
    private val fftReal = DoubleArray(FFT_SIZE)
    private val fftImag = DoubleArray(FFT_SIZE)
    private val twiddleCos = DoubleArray(FFT_HALF)
    private val twiddleSin = DoubleArray(FFT_HALF)
    private val logBandStartBin = IntArray(NUM_LOG_BANDS)
    private val logBandEndBin = IntArray(NUM_LOG_BANDS)
    private val smoothedFftDb = FloatArray(NUM_LOG_BANDS) { MIN_DB }

    // Reusable emission arrays (dual-buffered to avoid allocation while keeping flow safe)
    private val emitDynamicGainsA = FloatArray(NUM_AUTO_EQ_BANDS)
    private val emitDynamicGainsB = FloatArray(NUM_AUTO_EQ_BANDS)
    private val emitFftA = FloatArray(NUM_LOG_BANDS) { MIN_DB }
    private val emitFftB = FloatArray(NUM_LOG_BANDS) { MIN_DB }
    private val emitWaveA = FloatArray(SCOPE_SAMPLES)
    private val emitWaveB = FloatArray(SCOPE_SAMPLES)
    private var useBufferA: Boolean = true

    private var accumPeakL: Double = 0.0
    private var accumPeakR: Double = 0.0
    private var accumSumSqL: Double = 0.0
    private var accumSumSqR: Double = 0.0
    private var accumCount: Int = 0
    private var scopeWriteIdx: Int = 0
    private val liveScopeRing = FloatArray(SCOPE_SAMPLES)

    init {
        precomputeFftTables()
    }

    private fun precomputeFftTables() {
        val bits = 11 // 2^11 = 2048
        for (i in 0 until FFT_SIZE) {
            hannWindow[i] = 0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))
            var reversed = 0
            var temp = i
            for (b in 0 until bits) {
                reversed = (reversed shl 1) or (temp and 1)
                temp = temp shr 1
            }
            bitReversedIndices[i] = reversed
        }
        for (k in 0 until FFT_HALF) {
            val angle = -2.0 * PI * k / FFT_SIZE
            twiddleCos[k] = cos(angle)
            twiddleSin[k] = sin(angle)
        }
        rebuildLogBins(48000.0)
    }

    private fun rebuildLogBins(sr: Double) {
        val minFreq = 20.0
        val maxFreq = min(20000.0, sr * 0.48)
        val logMin = ln(minFreq)
        val logMax = ln(maxFreq)

        for (b in 0 until NUM_LOG_BANDS) {
            val f0 = exp(logMin + (logMax - logMin) * (b.toDouble() / NUM_LOG_BANDS))
            val f1 = exp(logMin + (logMax - logMin) * ((b + 1).toDouble() / NUM_LOG_BANDS))
            val bin0 = ((f0 * FFT_SIZE) / sr).toInt().coerceIn(1, FFT_HALF - 1)
            val bin1 = max(bin0, ((f1 * FFT_SIZE) / sr).toInt().coerceIn(1, FFT_HALF - 1))
            logBandStartBin[b] = bin0
            logBandEndBin[b] = bin1
        }
    }

    fun updateAutoEqState(state: AutoEqState) {
        autoEqRef.set(state)
        autoEqDirty.set(true)
    }

    fun updateStaticEqState(state: StaticEqState) {
        staticEqRef.set(state)
        staticEqDirty.set(true)
    }

    fun updateDynamicsState(state: DynamicsState) {
        dynamicsRef.set(state)
        dynamicsDirty.set(true)
    }

    fun setUiVisible(visible: Boolean) {
        isUiVisible.set(visible)
    }

    override fun configure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.channelCount != 1 && inputAudioFormat.channelCount != 2) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        val encoding = inputAudioFormat.encoding
        val supported = encoding == C.ENCODING_PCM_16BIT ||
            encoding == C.ENCODING_PCM_24BIT ||
            encoding == C.ENCODING_PCM_32BIT ||
            encoding == C.ENCODING_PCM_FLOAT
        if (!supported) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }

        this.inputAudioFormat = inputAudioFormat
        this.sampleRateHz = inputAudioFormat.sampleRate.toDouble().coerceAtLeast(8000.0)
        this.channelCount = inputAudioFormat.channelCount
        // Internal DSP runs at 64-bit Double / 32-bit Float precision; output format is configurable
        // between 32-bit Float PCM and 16-bit Stereo PCM for universal AudioTrack / Emulator compatibility
        this.outputAudioFormat = AudioFormat(
            inputAudioFormat.sampleRate,
            2,
            if (outputFloatPcm) C.ENCODING_PCM_FLOAT else C.ENCODING_PCM_16BIT
        )

        meterEmitIntervalSamples = (sampleRateHz / 45.0).toInt().coerceAtLeast(256)
        rebuildLogBins(sampleRateHz)
        configureAllFilters(immediate = true)
        return outputAudioFormat
    }

    private fun configureAllFilters(immediate: Boolean) {
        // Stage 0: 3 Hz DC Blocker
        dcBlockerFilter.configure(
            type = BiquadFilter.FilterType.DC_BLOCKER,
            frequencyHz = 3.0,
            sampleRateHz = sampleRateHz,
            immediate = immediate
        )

        // Stage 1: Dynamic Auto-EQ detector & audio filters
        val anchors = AutoEqState.ANCHOR_FREQUENCIES_HZ
        for (i in 0 until NUM_AUTO_EQ_BANDS) {
            val freq = anchors[i].toDouble()
            autoEqDetectorFilters[i].configure(
                type = BiquadFilter.FilterType.BAND_PASS,
                frequencyHz = freq,
                sampleRateHz = sampleRateHz,
                qFactor = 1.1,
                immediate = true
            )
            val filterType = when (i) {
                0 -> BiquadFilter.FilterType.LOW_SHELF
                NUM_AUTO_EQ_BANDS - 1 -> BiquadFilter.FilterType.HIGH_SHELF
                else -> BiquadFilter.FilterType.PEAKING
            }
            val q = if (i == 0 || i == NUM_AUTO_EQ_BANDS - 1) 0.707 else 1.15
            val gain = if (autoEqRef.get().enabled) currentDynamicEqGainsDb[i].toDouble() else 0.0
            autoEqAudioFilters[i].configure(
                type = filterType,
                frequencyHz = freq,
                sampleRateHz = sampleRateHz,
                gainDb = gain,
                qFactor = q,
                immediate = immediate
            )
        }

        // Stage 2: Static EQ
        refreshStaticEqFilters(immediate)

        // Stage 3: Sidechain AGC filters
        refreshDynamicsFilters(immediate)
    }

    private fun refreshStaticEqFilters(immediate: Boolean) {
        val st = staticEqRef.get()
        val bands = st.bands
        for (i in 0 until NUM_STATIC_EQ_BANDS) {
            val band = bands.getOrNull(i)
            if (band != null) {
                val effectiveGain = if (st.enabled) band.gainDb.toDouble() else 0.0
                staticEqFilters[i].configure(
                    type = band.filterType,
                    frequencyHz = band.frequencyHz.toDouble(),
                    sampleRateHz = sampleRateHz,
                    gainDb = effectiveGain,
                    qFactor = band.qFactor.toDouble(),
                    immediate = immediate
                )
            }
        }
    }

    private fun refreshDynamicsFilters(immediate: Boolean) {
        val dyn = dynamicsRef.get()
        agcSidechainHpFilter.configure(
            type = BiquadFilter.FilterType.HIGH_PASS,
            frequencyHz = dyn.sidechainHpFreqHz.toDouble().coerceIn(20.0, 180.0),
            sampleRateHz = sampleRateHz,
            qFactor = 0.7071,
            immediate = immediate
        )
        agcSidechainKFilter.configure(
            type = BiquadFilter.FilterType.K_WEIGHTING_SHELF,
            frequencyHz = 1681.97,
            sampleRateHz = sampleRateHz,
            immediate = immediate
        )
        lookaheadSamples = ((dyn.limiterLookaheadMs.toDouble().coerceIn(0.5, 5.0) * 0.001) * sampleRateHz)
            .toInt()
            .coerceIn(1, MAX_LOOKAHEAD_SAMPLES - 1)
    }

    override fun isActive(): Boolean = inputAudioFormat != AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return

        if (staticEqDirty.compareAndSet(true, false)) {
            refreshStaticEqFilters(immediate = false)
        }
        if (dynamicsDirty.compareAndSet(true, false)) {
            refreshDynamicsFilters(immediate = false)
        }
        if (autoEqDirty.compareAndSet(true, false)) {
            val autoEq = autoEqRef.get()
            if (!autoEq.enabled) {
                val anchors = AutoEqState.ANCHOR_FREQUENCIES_HZ
                for (i in 0 until NUM_AUTO_EQ_BANDS) {
                    currentDynamicEqGainsDb[i] = 0.0f
                    val filterType = when (i) {
                        0 -> BiquadFilter.FilterType.LOW_SHELF
                        NUM_AUTO_EQ_BANDS - 1 -> BiquadFilter.FilterType.HIGH_SHELF
                        else -> BiquadFilter.FilterType.PEAKING
                    }
                    autoEqAudioFilters[i].configure(
                        type = filterType,
                        frequencyHz = anchors[i].toDouble(),
                        sampleRateHz = sampleRateHz,
                        gainDb = 0.0,
                        qFactor = if (i == 0 || i == NUM_AUTO_EQ_BANDS - 1) 0.707 else 1.15,
                        immediate = false
                    )
                }
            }
        }

        val frameCount = countInputFrames(inputBuffer.remaining(), inputAudioFormat.encoding, channelCount)
        if (frameCount <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }
        val bytesPerOutputSample = if (outputFloatPcm) 4 else 2
        val requiredOutputBytes = frameCount * 2 * bytesPerOutputSample

        if (internalByteBuffer.capacity() < requiredOutputBytes) {
            internalByteBuffer = ByteBuffer.allocateDirect(requiredOutputBytes).order(ByteOrder.nativeOrder())
        } else {
            internalByteBuffer.clear()
        }

        val autoEq = autoEqRef.get()
        val staticEq = staticEqRef.get()
        val dyn = dynamicsRef.get()
        val uiActive = isUiVisible.get()

        // Precompute per-sample time constants outside the sample loop (zero allocation)
        val reactSec = (autoEq.reactivitySpeedMs.toDouble().coerceIn(200.0, 5000.0)) * 0.001
        val autoEqEnergyAlpha = 1.0 - exp(-1.0 / (sampleRateHz * (reactSec * 0.35).coerceAtLeast(0.08)))
        val autoEqBoostBlockAlpha = 1.0 - exp(-AUTO_EQ_UPDATE_INTERVAL.toDouble() / (sampleRateHz * reactSec))
        val autoEqCutBlockAlpha = 1.0 - exp(-AUTO_EQ_UPDATE_INTERVAL.toDouble() / (sampleRateHz * (reactSec * 0.25)))

        val preGainLinear = if (dyn.enabled) 10.0.pow(dyn.preGainDb.toDouble() / 20.0) else 1.0
        val rmsWindowSec = dyn.rmsWindowSeconds.toDouble().coerceIn(0.5, 5.0)
        val agcRmsAlpha = 1.0 - exp(-1.0 / (sampleRateHz * rmsWindowSec))
        val agcAttackAlpha = 1.0 - exp(-1.0 / (sampleRateHz * (dyn.attackTimeMs.toDouble().coerceIn(50.0, 2000.0) * 0.001)))
        val agcReleaseAlpha = 1.0 - exp(-1.0 / (sampleRateHz * (dyn.releaseTimeMs.toDouble().coerceIn(500.0, 8000.0) * 0.001)))

        val ceilingLin = 10.0.pow(dyn.ceilingDb.toDouble().coerceIn(-3.0, -0.05) / 20.0)
        val kneeWidthDb = dyn.softKneeWidthDb.toDouble().coerceIn(0.0, 6.0)
        val kneeStartLin = 10.0.pow((dyn.ceilingDb.toDouble() - kneeWidthDb) / 20.0)
        val limiterReleaseAlpha = exp(-1.0 / (sampleRateHz * (dyn.limiterReleaseMs.toDouble().coerceIn(10.0, 500.0) * 0.001)))
        val limiterAttackStep = 1.0 / lookaheadSamples.toDouble().coerceAtLeast(1.0)

        val encoding = inputAudioFormat.encoding
        val isMono = channelCount == 1

        for (frame in 0 until frameCount) {
            // Read and normalize input PCM frame to [-1.0, +1.0] Double
            var sampleL: Double
            var sampleR: Double

            when (encoding) {
                C.ENCODING_PCM_16BIT -> {
                    sampleL = inputBuffer.short.toDouble() / 32768.0
                    sampleR = if (isMono) sampleL else inputBuffer.short.toDouble() / 32768.0
                }
                C.ENCODING_PCM_24BIT -> {
                    sampleL = read24BitSample(inputBuffer)
                    sampleR = if (isMono) sampleL else read24BitSample(inputBuffer)
                }
                C.ENCODING_PCM_32BIT -> {
                    sampleL = inputBuffer.int.toDouble() / 2147483648.0
                    sampleR = if (isMono) sampleL else inputBuffer.int.toDouble() / 2147483648.0
                }
                else -> {
                    sampleL = inputBuffer.float.toDouble()
                    sampleR = if (isMono) sampleL else inputBuffer.float.toDouble()
                }
            }

            // =========================================================================
            // STAGE 0: 3 Hz 1st-Order DC-Blocker (Full-Range Sub-Bass 10 Hz+ Preserved)
            // =========================================================================
            sampleL = dcBlockerFilter.processLeft(sampleL)
            sampleR = dcBlockerFilter.processRight(sampleR)

            // =========================================================================
            // STAGE 1: Adaptive 5-Band Dynamic Auto-EQ (Spectral Balancer)
            // =========================================================================
            if (autoEq.enabled) {
                val monoIn = 0.5 * (sampleL + sampleR)
                val monoSq = monoIn * monoIn
                broadbandEnergyEnv += (monoSq - broadbandEnergyEnv) * autoEqEnergyAlpha

                for (b in 0 until NUM_AUTO_EQ_BANDS) {
                    val bandOut = autoEqDetectorFilters[b].processMonoDetector(monoIn)
                    val bandSq = bandOut * bandOut
                    autoEqBandEnergyEnv[b] += (bandSq - autoEqBandEnergyEnv[b]) * autoEqEnergyAlpha
                }

                autoEqSampleCounter++
                if (autoEqSampleCounter >= AUTO_EQ_UPDATE_INTERVAL) {
                    autoEqSampleCounter = 0
                    val totalRmsDb = 10.0 * log10(max(broadbandEnergyEnv, EPSILON))
                    val freezeDropThreshold = autoEq.bandFreezeDropDb.toDouble()
                    val maxBoost = autoEq.maxDynamicBoostDb.toDouble()
                    val maxCut = autoEq.maxDynamicCutDb.toDouble()
                    val tilt = autoEq.spectralTiltDb.toDouble()
                    val anchors = AutoEqState.ANCHOR_FREQUENCIES_HZ

                    for (b in 0 until NUM_AUTO_EQ_BANDS) {
                        val bandRmsDb = 10.0 * log10(max(autoEqBandEnergyEnv[b], EPSILON))
                        val relativeBandDb = bandRmsDb - totalRmsDb - bandIntrinsicReferenceOffsetsDb[b]

                        // Tilt pivots around Band 2 (250 Hz): -1.0 .. +1.0 normalized
                        val tiltWeight = (b - 2) * 0.5
                        val targetOffsetDb = autoEq.targetBandOffsetsDb.getOrElse(b) { 0.0f }.toDouble() +
                            (tilt * tiltWeight)

                        val deltaFromReferenceDb = relativeBandDb - targetOffsetDb

                        // Break / Kill-Freeze: if the signal is very quiet OR a DJ killed this band
                        // below bandFreezeDropDb, smoothly relax dynamic gain back toward 0.0 dB
                        val desiredGainDb: Double = if (totalRmsDb < -52.0 || deltaFromReferenceDb < freezeDropThreshold) {
                            0.0
                        } else {
                            (-deltaFromReferenceDb * 0.65).coerceIn(maxCut, maxBoost)
                        }

                        val currentGain = currentDynamicEqGainsDb[b].toDouble()
                        // Asymmetric smoothing: cut fast (0.25x reactivitySpeedMs) to tame boom/resonances,
                        // boost slowly (1.0x reactivitySpeedMs) for natural musical body
                        val stepAlpha = if (desiredGainDb < currentGain) autoEqCutBlockAlpha else autoEqBoostBlockAlpha
                        val updatedGain = (currentGain + (desiredGainDb - currentGain) * stepAlpha)
                            .coerceIn(maxCut, maxBoost)

                        currentDynamicEqGainsDb[b] = updatedGain.toFloat()

                        val filterType = when (b) {
                            0 -> BiquadFilter.FilterType.LOW_SHELF
                            NUM_AUTO_EQ_BANDS - 1 -> BiquadFilter.FilterType.HIGH_SHELF
                            else -> BiquadFilter.FilterType.PEAKING
                        }
                        autoEqAudioFilters[b].configure(
                            type = filterType,
                            frequencyHz = anchors[b].toDouble(),
                            sampleRateHz = sampleRateHz,
                            gainDb = updatedGain,
                            qFactor = if (b == 0 || b == NUM_AUTO_EQ_BANDS - 1) 0.707 else 1.15,
                            immediate = false
                        )
                    }
                }

                for (b in 0 until NUM_AUTO_EQ_BANDS) {
                    sampleL = autoEqAudioFilters[b].processLeft(sampleL)
                    sampleR = autoEqAudioFilters[b].processRight(sampleR)
                }
            }

            // =========================================================================
            // STAGE 2: 5-Band Parametric Static EQ (Hardware & Tonal Correction)
            // =========================================================================
            if (staticEq.enabled) {
                for (b in 0 until NUM_STATIC_EQ_BANDS) {
                    sampleL = staticEqFilters[b].processLeft(sampleL)
                    sampleR = staticEqFilters[b].processRight(sampleR)
                }
            }

            // =========================================================================
            // STAGE 3: Pre-Gain & K-Weighted Sidechain AGC
            // =========================================================================
            if (dyn.enabled) {
                sampleL *= preGainLinear
                sampleR *= preGainLinear

                if (dyn.agcEnabled) {
                    // Sidechain-only detector path: High-Pass (removes sub-bass pumping) + K-Weighting Shelf
                    val sidechainMono = 0.5 * (sampleL + sampleR)
                    val hpFiltered = agcSidechainHpFilter.processMonoDetector(sidechainMono)
                    val kWeighted = agcSidechainKFilter.processMonoDetector(hpFiltered)
                    val scSq = kWeighted * kWeighted

                    agcSidechainMeanSquare += (scSq - agcSidechainMeanSquare) * agcRmsAlpha
                    val measuredLoudnessDb = 10.0 * log10(max(agcSidechainMeanSquare, EPSILON))

                    if (measuredLoudnessDb < dyn.freezeThresholdDb.toDouble()) {
                        // DJ Break Freeze: Hold currentAgcGainDb steady during quiet breakdowns
                        isAgcFrozenState = true
                    } else {
                        isAgcFrozenState = false
                        val rawNeededGainDb = dyn.targetLoudnessDb.toDouble() - measuredLoudnessDb
                        val targetAgcDb = rawNeededGainDb.coerceIn(
                            dyn.maxCutDb.toDouble(),
                            dyn.maxBoostDb.toDouble()
                        )
                        // When signal gets louder, reduce gain using attackTimeMs;
                        // when signal gets quieter, increase gain using releaseTimeMs
                        val coeff = if (targetAgcDb < currentAgcGainDb) agcAttackAlpha else agcReleaseAlpha
                        currentAgcGainDb += (targetAgcDb - currentAgcGainDb) * coeff
                    }

                    val agcLinear = 10.0.pow(currentAgcGainDb / 20.0)
                    sampleL *= agcLinear
                    sampleR *= agcLinear
                } else {
                    isAgcFrozenState = false
                    currentAgcGainDb = 0.0
                }

                // =====================================================================
                // STAGE 4: Soft-Knee Tanh Clipper & True-Stereo Lookahead Limiter
                // =====================================================================
                if (dyn.limiterEnabled) {
                    sampleL = applySoftKneeTanh(sampleL, kneeStartLin, ceilingLin, kneeWidthDb)
                    sampleR = applySoftKneeTanh(sampleR, kneeStartLin, ceilingLin, kneeWidthDb)

                    // True-Stereo peak detection prior to lookahead delay output
                    val incomingPeak = max(abs(sampleL), abs(sampleR))
                    val requiredGain = if (incomingPeak > ceilingLin) {
                        ceilingLin / incomingPeak
                    } else {
                        1.0
                    }

                    // Write current sample into pre-allocated lookahead ring buffer
                    val delayedL = lookaheadBufferL[lookaheadWriteIdx]
                    val delayedR = lookaheadBufferR[lookaheadWriteIdx]
                    lookaheadBufferL[lookaheadWriteIdx] = sampleL
                    lookaheadBufferR[lookaheadWriteIdx] = sampleR
                    lookaheadWriteIdx = (lookaheadWriteIdx + 1) % lookaheadSamples

                    // Update limiter gain envelope with fast lookahead attack & smooth release
                    if (requiredGain < limiterEnvelopeGain) {
                        val diff = limiterEnvelopeGain - requiredGain
                        limiterEnvelopeGain -= max(diff * limiterAttackStep * 2.5, diff * 0.35)
                        if (limiterEnvelopeGain < requiredGain) {
                            limiterEnvelopeGain = requiredGain
                        }
                    } else {
                        limiterEnvelopeGain = requiredGain + (limiterEnvelopeGain - requiredGain) * limiterReleaseAlpha
                    }

                    // Brickwall safety check on the delayed output sample so no sample EVER exceeds ceilingDb
                    val outPeakAfterEnv = max(abs(delayedL), abs(delayedR)) * limiterEnvelopeGain
                    val effectiveGain = if (outPeakAfterEnv > ceilingLin && outPeakAfterEnv > EPSILON) {
                        limiterEnvelopeGain * (ceilingLin / outPeakAfterEnv)
                    } else {
                        limiterEnvelopeGain
                    }

                    if (effectiveGain < minLimiterGainInFrame) {
                        minLimiterGainInFrame = effectiveGain
                    }

                    sampleL = (delayedL * effectiveGain).coerceIn(-ceilingLin, ceilingLin)
                    sampleR = (delayedR * effectiveGain).coerceIn(-ceilingLin, ceilingLin)
                } else {
                    minLimiterGainInFrame = 1.0
                }
            } else {
                isAgcFrozenState = false
                currentAgcGainDb = 0.0
                minLimiterGainInFrame = 1.0
            }

            if (!sampleL.isFinite()) sampleL = 0.0
            if (!sampleR.isFinite()) sampleR = 0.0

            // Write Stereo PCM output (32-bit Float or 16-bit Signed Short after full 64-bit DSP chain)
            if (outputFloatPcm) {
                internalByteBuffer.putFloat(sampleL.toFloat())
                internalByteBuffer.putFloat(sampleR.toFloat())
            } else {
                val outShortL = (sampleL.coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
                val outShortR = (sampleR.coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
                internalByteBuffer.putShort(outShortL)
                internalByteBuffer.putShort(outShortR)
            }

            // =========================================================================
            // STAGE 5: Sleep-Optimized True-Peak/RMS Metering & 2048-Sample FFT
            // =========================================================================
            if (uiActive) {
                val absL = abs(sampleL)
                val absR = abs(sampleR)
                if (absL > accumPeakL) accumPeakL = absL
                if (absR > accumPeakR) accumPeakR = absR
                accumSumSqL += sampleL * sampleL
                accumSumSqR += sampleR * sampleR
                accumCount++

                val monoPost = 0.5 * (sampleL + sampleR)
                fftRingBuffer[fftWriteIdx] = monoPost
                fftWriteIdx = (fftWriteIdx + 1) and (FFT_SIZE - 1)

                if ((accumCount and 7) == 0) {
                    liveScopeRing[scopeWriteIdx] = monoPost.toFloat()
                    scopeWriteIdx = (scopeWriteIdx + 1) and (SCOPE_SAMPLES - 1)
                }

                samplesSinceLastMeterEmit++
                if (samplesSinceLastMeterEmit >= meterEmitIntervalSamples) {
                    samplesSinceLastMeterEmit = 0
                    computeAndEmitMetering()
                }
            }
        }

        if (inputBuffer.hasRemaining()) {
            inputBuffer.position(inputBuffer.limit())
        }
        internalByteBuffer.flip()
        outputBuffer = internalByteBuffer
    }

    private inline fun applySoftKneeTanh(
        sample: Double,
        kneeStartLin: Double,
        ceilingLin: Double,
        kneeWidthDb: Double
    ): Double {
        if (kneeWidthDb <= 0.05) return sample
        val absX = abs(sample)
        if (absX <= kneeStartLin) return sample
        val headroom = (ceilingLin - kneeStartLin).coerceAtLeast(1e-5)
        val excess = (absX - kneeStartLin) / headroom
        val saturated = kneeStartLin + headroom * tanh(excess)
        return if (sample >= 0.0) saturated else -saturated
    }

    private fun computeAndEmitMetering() {
        val count = accumCount.coerceAtLeast(1)
        val peakLDb = linearToDbClamped(accumPeakL)
        val peakRDb = linearToDbClamped(accumPeakR)
        val rmsLDb = linearToDbClamped(sqrt(accumSumSqL / count))
        val rmsRDb = linearToDbClamped(sqrt(accumSumSqR / count))
        val limiterGrDb = (20.0 * log10(minLimiterGainInFrame.coerceIn(0.001, 1.0)))
            .toFloat()
            .coerceIn(-24.0f, 0.0f)

        accumPeakL = 0.0
        accumPeakR = 0.0
        accumSumSqL = 0.0
        accumSumSqR = 0.0
        accumCount = 0
        minLimiterGainInFrame = 1.0

        // Copy windowed time-domain samples into bit-reversed positions for Radix-2 FFT
        val ringStart = fftWriteIdx
        for (i in 0 until FFT_SIZE) {
            val ringIdx = (ringStart + i) and (FFT_SIZE - 1)
            val windowed = fftRingBuffer[ringIdx] * hannWindow[i]
            val revIdx = bitReversedIndices[i]
            fftReal[revIdx] = windowed
            fftImag[revIdx] = 0.0
        }

        // In-place Iterative Radix-2 Cooley-Tukey FFT (2048 samples)
        var size = 2
        while (size <= FFT_SIZE) {
            val halfSize = size shr 1
            val tableStep = FFT_SIZE / size
            var i = 0
            while (i < FFT_SIZE) {
                var k = 0
                for (j in i until (i + halfSize)) {
                    val l = j + halfSize
                    val wx = twiddleCos[k]
                    val wy = twiddleSin[k]
                    val tr = wx * fftReal[l] - wy * fftImag[l]
                    val ti = wx * fftImag[l] + wy * fftReal[l]
                    fftReal[l] = fftReal[j] - tr
                    fftImag[l] = fftImag[j] - ti
                    fftReal[j] += tr
                    fftImag[j] += ti
                    k += tableStep
                }
                i += size
            }
            size = size shl 1
        }

        val targetFftOut = if (useBufferA) emitFftA else emitFftB
        val targetDynOut = if (useBufferA) emitDynamicGainsA else emitDynamicGainsB
        val targetWaveOut = if (useBufferA) emitWaveA else emitWaveB
        useBufferA = !useBufferA

        val normFactor = 2.0 / FFT_SIZE
        var subBassSum = 0.0
        var subBassCount = 0

        for (band in 0 until NUM_LOG_BANDS) {
            val b0 = logBandStartBin[band]
            val b1 = logBandEndBin[band]
            var maxMag = 0.0
            for (bin in b0..b1) {
                val re = fftReal[bin]
                val im = fftImag[bin]
                val mag = sqrt(re * re + im * im) * normFactor
                if (mag > maxMag) maxMag = mag
            }
            // Apply mild visual +3 dB/oct perceptual slope so high frequencies remain readable
            val slopeBoostDb = (band.toFloat() / NUM_LOG_BANDS) * 9.0f
            val rawDb = (linearToDbClamped(maxMag) + slopeBoostDb).coerceIn(MIN_DB, 0.0f)
            val prev = smoothedFftDb[band]
            val smoothed = if (rawDb > prev) {
                prev + (rawDb - prev) * 0.55f
            } else {
                prev + (rawDb - prev) * 0.22f
            }
            smoothedFftDb[band] = smoothed
            targetFftOut[band] = smoothed

            if (band < 10) {
                subBassSum += smoothed
                subBassCount++
            }
        }

        for (i in 0 until NUM_AUTO_EQ_BANDS) {
            targetDynOut[i] = currentDynamicEqGainsDb[i]
        }

        val scStart = scopeWriteIdx
        for (i in 0 until SCOPE_SAMPLES) {
            targetWaveOut[i] = liveScopeRing[(scStart + i) and (SCOPE_SAMPLES - 1)]
        }

        val subBassDb = if (subBassCount > 0) (subBassSum / subBassCount).toFloat() else MIN_DB

        _meteringFlow.tryEmit(
            MeteringData(
                peakLeftDb = peakLDb,
                peakRightDb = peakRDb,
                rmsLeftDb = rmsLDb,
                rmsRightDb = rmsRDb,
                currentAgcGainDb = currentAgcGainDb.toFloat(),
                isAgcFrozen = isAgcFrozenState,
                limiterGainReductionDb = limiterGrDb,
                dynamicEqGainsDb = targetDynOut,
                fftMagnitudesDb = targetFftOut,
                waveformSamples = targetWaveOut,
                subBassEnergyDb = subBassDb
            )
        )
    }

    private inline fun linearToDbClamped(linear: Double): Float {
        if (linear <= 0.001) return MIN_DB
        return (20.0 * log10(linear)).toFloat().coerceIn(MIN_DB, 0.0f)
    }

    private fun countInputFrames(bytes: Int, encoding: Int, channels: Int): Int {
        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> 2
        }
        val frameSize = (bytesPerSample * channels).coerceAtLeast(1)
        return bytes / frameSize
    }

    private fun read24BitSample(buffer: ByteBuffer): Double {
        val b0 = buffer.get().toInt() and 0xFF
        val b1 = buffer.get().toInt() and 0xFF
        val b2 = buffer.get().toInt() // Sign-extended MSB
        val combined = (b2 shl 16) or (b1 shl 8) or b0
        return combined.toDouble() / 8388608.0
    }

    override fun queueEndOfStream() {
        inputEnded = true
    }

    override fun getOutput(): ByteBuffer {
        val out = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return out
    }

    override fun isEnded(): Boolean = inputEnded && outputBuffer === AudioProcessor.EMPTY_BUFFER

    override fun flush() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        inputEnded = false
        lookaheadWriteIdx = 0
        lookaheadBufferL.fill(0.0)
        lookaheadBufferR.fill(0.0)
        limiterEnvelopeGain = 1.0
        minLimiterGainInFrame = 1.0
        dcBlockerFilter.resetState()
        for (i in 0 until NUM_AUTO_EQ_BANDS) {
            autoEqDetectorFilters[i].resetState()
            autoEqAudioFilters[i].resetState()
        }
        for (i in 0 until NUM_STATIC_EQ_BANDS) {
            staticEqFilters[i].resetState()
        }
        agcSidechainHpFilter.resetState()
        agcSidechainKFilter.resetState()
    }

    override fun reset() {
        flush()
        inputAudioFormat = AudioFormat.NOT_SET
        outputAudioFormat = AudioFormat.NOT_SET
        internalByteBuffer = AudioProcessor.EMPTY_BUFFER
    }
}
