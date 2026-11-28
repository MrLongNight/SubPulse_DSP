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
import java.util.concurrent.atomic.AtomicLong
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
        private const val MAX_OUTPUT_FRAMES_PER_CALL = 65_536
        private const val AUTO_EQ_UPDATE_INTERVAL = 32
        private const val MIN_DB = -96.0f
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
    private val detailedVisualizationEnabled = AtomicBoolean(false)

    // The audio thread emits a singleton signal only. Consumers copy a stable snapshot elsewhere,
    // keeping MeteringData construction and array allocation out of queueInput().
    private val _meteringFlow = MutableSharedFlow<Unit>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val meteringFlow: SharedFlow<Unit> = _meteringFlow.asSharedFlow()
    private val meteringSnapshotVersion = AtomicLong(0L)

    private var inputAudioFormat: AudioFormat = AudioFormat.NOT_SET
    private var outputAudioFormat: AudioFormat = AudioFormat.NOT_SET
    private var sampleRateHz: Double = 48000.0
    private var channelCount: Int = 2
    private var inputEnded: Boolean = false

    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var internalByteBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private val tailOutputBuffer: ByteBuffer = ByteBuffer.allocateDirect(
        MAX_LOOKAHEAD_SAMPLES * 2 * if (outputFloatPcm) 4 else 2
    ).order(ByteOrder.nativeOrder())
    private var lookaheadBufferedSamples: Int = 0
    private var tailFramesRemaining: Int = 0

    // --- Stage 0: 3 Hz DC Blocker ---
    private val dcBlockerFilter = BiquadFilter()

    // --- Stage 1: 5-Band Dynamic Auto-EQ ---
    private val autoEqDetectorFilters = Array(NUM_AUTO_EQ_BANDS) { BiquadFilter() }
    private val autoEqAudioFilters = Array(NUM_AUTO_EQ_BANDS) { BiquadFilter() }
    private val autoEqBandEnergyEnv = DoubleArray(NUM_AUTO_EQ_BANDS) { 1e-6 }
    private val currentDynamicEqGainsDb = FloatArray(NUM_AUTO_EQ_BANDS) { 0.0f }
    private val lastConfiguredDynamicEqGainsDb = FloatArray(NUM_AUTO_EQ_BANDS) { Float.NaN }
    private var broadbandEnergyEnv: Double = 1e-6
    private var autoEqSampleCounter: Int = 0

    // Intrinsic band-to-broadband energy offsets calibrated for Q=1.1 2nd-order bandpass detectors
    // on modern full-range electronic music (32 Hz, 75 Hz, 250 Hz, 1.2 kHz, 10 kHz)
    private val bandIntrinsicReferenceOffsetsDb = doubleArrayOf(-11.0, -8.0, -9.5, -12.0, -16.5)

    // --- Stage 2: 5-Band Parametric Static EQ ---
    private val staticEqFilters = Array(NUM_STATIC_EQ_BANDS) { BiquadFilter() }

    // --- Stage 3: Dual-Detector Sidechain K-Weighted AGC + Fast Crest Headroom Guard ---
    private val agcSidechainHpFilter = BiquadFilter()
    private val agcSidechainKFilter = BiquadFilter()
    private var agcSidechainMeanSquare: Double = 1e-4
    private var agcWarmupSamples: Int = 0
    private var agcFastPeakEnv: Double = 0.0
    private var currentAgcGainDb: Double = 0.0
    private var isAgcFrozenState: Boolean = false

    // --- Stage 4: True-Stereo Lookahead Brickwall Limiter (Linear Envelope Soft-Knee + Sub-Bass Hold) ---
    private val lookaheadBufferL = DoubleArray(MAX_LOOKAHEAD_SAMPLES)
    private val lookaheadBufferR = DoubleArray(MAX_LOOKAHEAD_SAMPLES)
    private var lookaheadWriteIdx: Int = 0
    private var lookaheadSamples: Int = 120
    private var limiterEnvelopeGain: Double = 1.0
    private var limiterHoldCounter: Int = 0
    private var limiterHoldMaxSamples: Int = 576 // ~12 ms at 48 kHz (covers a full 40 Hz sub-bass half-cycle)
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
    private val emitBandPeakA = FloatArray(NUM_AUTO_EQ_BANDS) { MIN_DB }
    private val emitBandPeakB = FloatArray(NUM_AUTO_EQ_BANDS) { MIN_DB }
    private val emitBandRmsA = FloatArray(NUM_AUTO_EQ_BANDS) { MIN_DB }
    private val emitBandRmsB = FloatArray(NUM_AUTO_EQ_BANDS) { MIN_DB }
    private val emitBandHoldA = FloatArray(NUM_AUTO_EQ_BANDS) { MIN_DB }
    private val emitBandHoldB = FloatArray(NUM_AUTO_EQ_BANDS) { MIN_DB }
    private val emitFftA = FloatArray(NUM_LOG_BANDS) { MIN_DB }
    private val emitFftB = FloatArray(NUM_LOG_BANDS) { MIN_DB }
    private val emitWaveA = FloatArray(SCOPE_SAMPLES)
    private val emitWaveB = FloatArray(SCOPE_SAMPLES)
    private var useBufferA: Boolean = true
    @Volatile private var latestDynamicEqGainsDb: FloatArray = emitDynamicGainsA
    @Volatile private var latestBandPeakDb: FloatArray = emitBandPeakA
    @Volatile private var latestBandRmsDb: FloatArray = emitBandRmsA
    @Volatile private var latestBandPeakHoldDb: FloatArray = emitBandHoldA
    @Volatile private var latestFftMagnitudesDb: FloatArray = emitFftA
    @Volatile private var latestWaveformSamples: FloatArray = emitWaveA

    // Post-EQ / Post-AGC 5-Band Frequency Overload & Level Metering Filters (32Hz, 75Hz, 250Hz, 1.2kHz, 10kHz)
    private val postMeterBandFilters = Array(NUM_AUTO_EQ_BANDS) { BiquadFilter() }
    private val postMeterBandQs = doubleArrayOf(0.85, 0.85, 0.80, 0.70, 0.65)
    private val postMeterBandGainComp = doubleArrayOf(1.15, 1.15, 1.20, 1.25, 1.38)
    private val accumBandPeak = DoubleArray(NUM_AUTO_EQ_BANDS)
    private val accumBandSumSq = DoubleArray(NUM_AUTO_EQ_BANDS)
    private val bandPeakHoldDbState = FloatArray(NUM_AUTO_EQ_BANDS) { MIN_DB }
    private val bandHoldCountState = IntArray(NUM_AUTO_EQ_BANDS)

    @Volatile private var latestPeakLeftDb: Float = MIN_DB
    @Volatile private var latestPeakRightDb: Float = MIN_DB
    @Volatile private var latestRmsLeftDb: Float = MIN_DB
    @Volatile private var latestRmsRightDb: Float = MIN_DB
    @Volatile private var latestPreLimiterPeakLeftDb: Float = MIN_DB
    @Volatile private var latestPreLimiterPeakRightDb: Float = MIN_DB
    @Volatile private var latestPeakHoldLeftDb: Float = MIN_DB
    @Volatile private var latestPeakHoldRightDb: Float = MIN_DB
    @Volatile private var latestCurrentAgcGainDb: Float = 0.0f
    @Volatile private var latestIsAgcFrozen: Boolean = false
    @Volatile private var latestLimiterGainReductionDb: Float = 0.0f
    @Volatile private var latestPreLimiterClipLeft: Boolean = false
    @Volatile private var latestPreLimiterClipRight: Boolean = false
    @Volatile private var latestSubBassEnergyDb: Float = MIN_DB

    private var accumPeakL: Double = 0.0
    private var accumPeakR: Double = 0.0
    private var accumPreLimPeakL: Double = 0.0
    private var accumPreLimPeakR: Double = 0.0
    private var accumSumSqL: Double = 0.0
    private var accumSumSqR: Double = 0.0
    private var accumCount: Int = 0
    private var peakHoldLeftDbState: Float = MIN_DB
    private var peakHoldRightDbState: Float = MIN_DB
    private var peakHoldLeftCounter: Int = 0
    private var peakHoldRightCounter: Int = 0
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

    /** Returns a stable UI-side copy of the latest audio-thread metering snapshot. */
    fun snapshotMeteringData(): MeteringData {
        while (true) {
            val versionBefore = meteringSnapshotVersion.get()
            if ((versionBefore and 1L) != 0L) continue

            val peakLeft = latestPeakLeftDb
            val peakRight = latestPeakRightDb
            val rmsLeft = latestRmsLeftDb
            val rmsRight = latestRmsRightDb
            val preLeft = latestPreLimiterPeakLeftDb
            val preRight = latestPreLimiterPeakRightDb
            val holdLeft = latestPeakHoldLeftDb
            val holdRight = latestPeakHoldRightDb
            val agcGain = latestCurrentAgcGainDb
            val agcFrozen = latestIsAgcFrozen
            val limiterGain = latestLimiterGainReductionDb
            val preClipLeft = latestPreLimiterClipLeft
            val preClipRight = latestPreLimiterClipRight
            val dynamicGains = latestDynamicEqGainsDb.copyOf()
            val bandPeak = latestBandPeakDb.copyOf()
            val bandRms = latestBandRmsDb.copyOf()
            val bandHold = latestBandPeakHoldDb.copyOf()
            val fft = latestFftMagnitudesDb.copyOf()
            val waveform = latestWaveformSamples.copyOf()
            val subBass = latestSubBassEnergyDb

            val versionAfter = meteringSnapshotVersion.get()
            if (versionBefore == versionAfter && (versionAfter and 1L) == 0L) {
                return MeteringData(
                    peakLeftDb = peakLeft,
                    peakRightDb = peakRight,
                    rmsLeftDb = rmsLeft,
                    rmsRightDb = rmsRight,
                    preLimiterPeakLeftDb = preLeft,
                    preLimiterPeakRightDb = preRight,
                    peakHoldLeftDb = holdLeft,
                    peakHoldRightDb = holdRight,
                    currentAgcGainDb = agcGain,
                    isAgcFrozen = agcFrozen,
                    limiterGainReductionDb = limiterGain,
                    preLimiterClipLeft = preClipLeft,
                    preLimiterClipRight = preClipRight,
                    dynamicEqGainsDb = dynamicGains,
                    bandPeakDb = bandPeak,
                    bandRmsDb = bandRms,
                    bandPeakHoldDb = bandHold,
                    fftMagnitudesDb = fft,
                    waveformSamples = waveform,
                    subBassEnergyDb = subBass
                )
            }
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

    fun setDetailedVisualizationEnabled(enabled: Boolean) {
        detailedVisualizationEnabled.set(enabled)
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
        val outputBytesPerSample = if (outputFloatPcm) 4 else 2
        val outputCapacityBytes = MAX_OUTPUT_FRAMES_PER_CALL * 2 * outputBytesPerSample
        if (internalByteBuffer.capacity() < outputCapacityBytes) {
            internalByteBuffer = ByteBuffer.allocateDirect(outputCapacityBytes).order(ByteOrder.nativeOrder())
        }

        meterEmitIntervalSamples = (sampleRateHz / 20.0).toInt().coerceAtLeast(512)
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
            lastConfiguredDynamicEqGainsDb[i] = gain.toFloat()
            postMeterBandFilters[i].configure(
                type = BiquadFilter.FilterType.BAND_PASS,
                frequencyHz = freq,
                sampleRateHz = sampleRateHz,
                qFactor = postMeterBandQs[i],
                immediate = true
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
        lookaheadWriteIdx %= lookaheadSamples
        lookaheadBufferedSamples = lookaheadBufferedSamples.coerceAtMost(lookaheadSamples)
        limiterHoldMaxSamples = (sampleRateHz * 0.012).toInt().coerceAtLeast(64)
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
                    lastConfiguredDynamicEqGainsDb[i] = 0.0f
                }
            }
        }

        val availableFrameCount = countInputFrames(inputBuffer.remaining(), inputAudioFormat.encoding, channelCount)
        if (availableFrameCount <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }
        val frameCount = min(availableFrameCount, MAX_OUTPUT_FRAMES_PER_CALL)
        internalByteBuffer.clear()

        val autoEq = autoEqRef.get()
        val staticEq = staticEqRef.get()
        val dyn = dynamicsRef.get()
        val uiActive = isUiVisible.get()
        val analyzerActive = uiActive && detailedVisualizationEnabled.get()

        // Precompute per-sample time constants outside the sample loop (zero allocation)
        val reactSec = (autoEq.reactivitySpeedMs.toDouble().coerceIn(200.0, 5000.0)) * 0.001
        val autoEqEnergyAlpha = 1.0 - exp(-1.0 / (sampleRateHz * (reactSec * 0.30).coerceAtLeast(0.06)))
        val autoEqBoostBlockAlpha = 1.0 - exp(-AUTO_EQ_UPDATE_INTERVAL.toDouble() / (sampleRateHz * reactSec))
        val autoEqCutBlockAlpha = 1.0 - exp(-AUTO_EQ_UPDATE_INTERVAL.toDouble() / (sampleRateHz * (reactSec * 0.22).coerceAtLeast(0.05)))
        val autoEqFastOverloadCutAlpha = 1.0 - exp(-AUTO_EQ_UPDATE_INTERVAL.toDouble() / (sampleRateHz * (reactSec * 0.08).coerceAtLeast(0.03)))

        val preGainLinear = if (dyn.enabled) 10.0.pow(dyn.preGainDb.toDouble() / 20.0) else 1.0
        val rmsWindowSec = dyn.rmsWindowSeconds.toDouble().coerceIn(1.0, 12.0)
        val agcRmsAlpha = 1.0 - exp(-1.0 / (sampleRateHz * rmsWindowSec))
        val agcWarmupAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 1.5))
        val agcPeakAttackAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.0025)) // 2.5 ms fast transient crest detector
        val agcPeakReleaseAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.220)) // 220 ms smooth crest decay
        val agcAttackAlpha = 1.0 - exp(-1.0 / (sampleRateHz * (dyn.attackTimeMs.toDouble().coerceIn(50.0, 2000.0) * 0.001)))
        val agcFastOverloadAttackAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.018)) // 18 ms anti-overdrive clamp on sudden drops
        val agcReleaseAlpha = 1.0 - exp(-1.0 / (sampleRateHz * (dyn.releaseTimeMs.toDouble().coerceIn(500.0, 8000.0) * 0.001)))

        val ceilingDbDouble = dyn.ceilingDb.toDouble().coerceIn(-3.0, -0.05)
        val ceilingLin = 10.0.pow(ceilingDbDouble / 20.0)
        val kneeWidthDb = dyn.softKneeWidthDb.toDouble().coerceIn(0.0, 6.0)
        val kneeStartLin = 10.0.pow((ceilingDbDouble - kneeWidthDb) / 20.0)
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

                    // Progressive headroom protection: when input broadband RMS is already hot (> -14 dBFS),
                    // taper positive Auto-EQ boosts so loud DJ drops are never over-boosted into clipping,
                    // while keeping 100% of dynamic resonance/mud cuts active
                    val boostHeadroomScale = when {
                        totalRmsDb <= -14.5 -> 1.0
                        totalRmsDb >= -7.5 -> 0.20
                        else -> 1.0 - 0.80 * ((totalRmsDb - (-14.5)) / 7.0)
                    }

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
                        val rawDesiredGainDb: Double = if (totalRmsDb < -52.0 || deltaFromReferenceDb < freezeDropThreshold) {
                            0.0
                        } else {
                            (-deltaFromReferenceDb * 0.60).coerceIn(maxCut, maxBoost)
                        }
                        val desiredGainDb = if (rawDesiredGainDb > 0.0) {
                            rawDesiredGainDb * boostHeadroomScale
                        } else {
                            rawDesiredGainDb
                        }

                        val currentGain = currentDynamicEqGainsDb[b].toDouble()
                        // Asymmetric smoothing: cut fast (and extra-fast when cutting excess energy below 0 dB)
                        // to tame boom/resonances on drops, boost slowly for natural musical body
                        val stepAlpha = when {
                            desiredGainDb < currentGain && desiredGainDb < 0.0 -> autoEqFastOverloadCutAlpha
                            desiredGainDb < currentGain -> autoEqCutBlockAlpha
                            else -> autoEqBoostBlockAlpha
                        }
                        val updatedGain = (currentGain + (desiredGainDb - currentGain) * stepAlpha)
                            .coerceIn(maxCut, maxBoost)

                        currentDynamicEqGainsDb[b] = updatedGain.toFloat()

                        // Avoid repeated trigonometric/power coefficient work for negligible gain movement.
                        if (abs(updatedGain - lastConfiguredDynamicEqGainsDb[b].toDouble()) >= 0.01) {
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
                            lastConfiguredDynamicEqGainsDb[b] = updatedGain.toFloat()
                        }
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
            // STAGE 3: Pre-Gain & Dual-Detector K-Weighted Sidechain AGC
            // =========================================================================
            var preLimiterL = sampleL
            var preLimiterR = sampleR

            if (dyn.enabled) {
                sampleL *= preGainLinear
                sampleR *= preGainLinear

                if (dyn.agcEnabled) {
                    // 1. Inaudible sidechain detector path: High-Pass (prevents sub-bass pumping) + K-Weighting Shelf
                    val sidechainMono = 0.5 * (sampleL + sampleR)
                    val hpFiltered = agcSidechainHpFilter.processMonoDetector(sidechainMono)
                    val kWeighted = agcSidechainKFilter.processMonoDetector(hpFiltered)
                    val scSq = kWeighted * kWeighted
                    // Acquire a track's loudness quickly, then use the slow programme window.
                    // This is a detector-only path: the resulting gain is identical for L/R.
                    val rmsAlpha = if (agcWarmupSamples < (sampleRateHz * 1.5).toInt()) {
                        agcWarmupSamples++
                        agcWarmupAlpha
                    } else {
                        agcRmsAlpha
                    }
                    agcSidechainMeanSquare += (scSq - agcSidechainMeanSquare) * rmsAlpha

                    // The fast peak detector is a headroom constraint only, never the loudness target.
                    val preAgcPeak = max(abs(sampleL), abs(sampleR))
                    if (preAgcPeak > agcFastPeakEnv) {
                        agcFastPeakEnv += (preAgcPeak - agcFastPeakEnv) * agcPeakAttackAlpha
                    } else {
                        agcFastPeakEnv += (preAgcPeak - agcFastPeakEnv) * agcPeakReleaseAlpha
                    }
                    val kLoudnessDb = 10.0 * log10(max(agcSidechainMeanSquare, EPSILON))
                    val effectiveLoudnessDb = kLoudnessDb + 2.5

                    // Maximum gain allowed before fast peak envelope would exceed ceilingDb + 0.6 dB
                    // (guarantees loud DJ set passages are automatically turned down instead of overdriven)
                    val fastPeakDb = 20.0 * log10(max(agcFastPeakEnv, 1e-6))
                    val maxHeadroomSafeGainDb = (ceilingDbDouble - 1.0) - fastPeakDb

                    if (kLoudnessDb < dyn.freezeThresholdDb.toDouble()) {
                        // DJ Break Freeze: Hold currentAgcGainDb steady during quiet breakdowns,
                        // but still clamp downward if a sudden loud drop transient arrives
                        isAgcFrozenState = true
                        if (currentAgcGainDb > maxHeadroomSafeGainDb) {
                            val clampedTarget = maxHeadroomSafeGainDb.coerceIn(
                                dyn.maxCutDb.toDouble(),
                                dyn.maxBoostDb.toDouble()
                            )
                            currentAgcGainDb += (clampedTarget - currentAgcGainDb) * agcFastOverloadAttackAlpha
                        }
                    } else {
                        isAgcFrozenState = false
                        val targetAgcDb = DspMath.calculateAgcTargetGainDb(
                            targetLoudnessDb = dyn.targetLoudnessDb.toDouble(),
                            measuredLoudnessDb = effectiveLoudnessDb,
                            maxHeadroomSafeGainDb = maxHeadroomSafeGainDb,
                            maxBoostDb = dyn.maxBoostDb.toDouble(),
                            maxCutDb = dyn.maxCutDb.toDouble()
                        )
                        // Use fast overload attack (18 ms) if current gain is pushing peaks above safe ceiling headroom;
                        // otherwise use musical attackTimeMs / releaseTimeMs
                        val isOverdrivingHeadroom = (fastPeakDb + currentAgcGainDb) > (ceilingDbDouble - 0.5)
                        val coeff = when {
                            targetAgcDb < currentAgcGainDb && isOverdrivingHeadroom -> agcFastOverloadAttackAlpha
                            targetAgcDb < currentAgcGainDb -> agcAttackAlpha
                            else -> agcReleaseAlpha
                        }
                        currentAgcGainDb += (targetAgcDb - currentAgcGainDb) * coeff
                    }

                    val agcLinear = 10.0.pow(currentAgcGainDb / 20.0)
                    sampleL *= agcLinear
                    sampleR *= agcLinear
                } else {
                    isAgcFrozenState = false
                    currentAgcGainDb = 0.0
                }

                // Capture Pre-Limiter stereo signal (after Auto-EQ, Static-EQ, Pre-Gain & AGC)
                // so the Level Meters & 5-Band Overload Meters display true overdrive above 0 dBFS
                preLimiterL = if (sampleL.isFinite()) sampleL else 0.0
                preLimiterR = if (sampleR.isFinite()) sampleR else 0.0

                // =====================================================================
                // STAGE 4: Soft-Knee & True-Stereo Lookahead Brickwall Limiter
                // =====================================================================
                if (dyn.limiterEnabled) {
                    // Compute Soft-Knee + Brickwall gain reduction in the linear envelope domain
                    // PRIOR to lookahead delay so sub-bass sine waves are never wave-shaped into square waves
                    val incomingPeak = max(abs(sampleL), abs(sampleR))
                    val requiredGain = computeSoftKneeLimiterGain(
                        peakLin = incomingPeak,
                        kneeStartLin = kneeStartLin,
                        ceilingLin = ceilingLin,
                        kneeWidthDb = kneeWidthDb
                    )

                    // Write current sample into pre-allocated lookahead ring buffer
                    val delayedL = lookaheadBufferL[lookaheadWriteIdx]
                    val delayedR = lookaheadBufferR[lookaheadWriteIdx]
                    lookaheadBufferL[lookaheadWriteIdx] = sampleL
                    lookaheadBufferR[lookaheadWriteIdx] = sampleR
                    lookaheadWriteIdx = (lookaheadWriteIdx + 1) % lookaheadSamples
                    if (lookaheadBufferedSamples < lookaheadSamples) lookaheadBufferedSamples++

                    // Update limiter gain envelope with lookahead attack, 12 ms sub-bass half-cycle hold, & smooth release
                    if (requiredGain < limiterEnvelopeGain) {
                        val diff = limiterEnvelopeGain - requiredGain
                        limiterEnvelopeGain -= max(diff * limiterAttackStep * 2.2, diff * 0.30)
                        if (limiterEnvelopeGain < requiredGain) {
                            limiterEnvelopeGain = requiredGain
                        }
                        limiterHoldCounter = limiterHoldMaxSamples
                    } else if (limiterHoldCounter > 0) {
                        limiterHoldCounter--
                    } else {
                        limiterEnvelopeGain = requiredGain + (limiterEnvelopeGain - requiredGain) * limiterReleaseAlpha
                    }

                    // Brickwall safety check on the delayed output sample so no sample EVER exceeds ceilingDb
                    val outPeakAfterEnv = max(abs(delayedL), abs(delayedR)) * limiterEnvelopeGain
                    val effectiveGain = if (outPeakAfterEnv > ceilingLin && outPeakAfterEnv > EPSILON) {
                        val forcedGain = limiterEnvelopeGain * (ceilingLin / outPeakAfterEnv)
                        limiterEnvelopeGain = forcedGain
                        limiterHoldCounter = limiterHoldMaxSamples
                        forcedGain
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
                    lookaheadBufferedSamples = 0
                }
            } else {
                lookaheadBufferedSamples = 0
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
            // STAGE 5: Sleep-Optimized True-Peak/RMS, 5-Band Overload & 2048-Sample FFT
            // =========================================================================
            if (uiActive) {
                val absL = abs(sampleL)
                val absR = abs(sampleR)
                if (absL > accumPeakL) accumPeakL = absL
                if (absR > accumPeakR) accumPeakR = absR

                val absPreL = abs(preLimiterL)
                val absPreR = abs(preLimiterR)
                if (absPreL > accumPreLimPeakL) accumPreLimPeakL = absPreL
                if (absPreR > accumPreLimPeakR) accumPreLimPeakR = absPreR

                accumSumSqL += sampleL * sampleL
                accumSumSqR += sampleR * sampleR
                accumCount++

                if (analyzerActive) {
                    // Optional 5-band and FFT analysis; the normal player skips this whole branch.
                    val monoPreLimiter = 0.5 * (preLimiterL + preLimiterR)
                    for (b in 0 until NUM_AUTO_EQ_BANDS) {
                        val bandOut = postMeterBandFilters[b].processMonoDetector(monoPreLimiter) * postMeterBandGainComp[b]
                        val absBand = abs(bandOut)
                        if (absBand > accumBandPeak[b]) accumBandPeak[b] = absBand
                        accumBandSumSq[b] += bandOut * bandOut
                    }
                    fftRingBuffer[fftWriteIdx] = monoPreLimiter
                    fftWriteIdx = (fftWriteIdx + 1) and (FFT_SIZE - 1)
                    val monoPost = 0.5 * (sampleL + sampleR)
                    if ((accumCount and 7) == 0) {
                        liveScopeRing[scopeWriteIdx] = monoPost.toFloat()
                        scopeWriteIdx = (scopeWriteIdx + 1) and (SCOPE_SAMPLES - 1)
                    }
                }
                samplesSinceLastMeterEmit++
                if (samplesSinceLastMeterEmit >= meterEmitIntervalSamples) {
                    samplesSinceLastMeterEmit = 0
                    computeAndEmitMetering(analyzerActive)
                }
            }
        }

        // Leave remaining input frames for the next queueInput call after Media3 drains this output.
        internalByteBuffer.flip()
        outputBuffer = internalByteBuffer
    }

    /**
     * Computes the linear envelope gain factor using a tanh soft-knee saturation law
     * in the gain-envelope domain rather than memoryless per-sample wave-shaping.
     * Preserves 100% pure sinusoidal sub-bass waveforms while smoothly limiting peaks to [ceilingLin].
     */
    private inline fun computeSoftKneeLimiterGain(
        peakLin: Double,
        kneeStartLin: Double,
        ceilingLin: Double,
        kneeWidthDb: Double
    ): Double {
        if (peakLin <= EPSILON) return 1.0
        if (kneeWidthDb <= 0.05) {
            return if (peakLin > ceilingLin) (ceilingLin / peakLin) else 1.0
        }
        if (peakLin <= kneeStartLin) return 1.0
        val headroom = (ceilingLin - kneeStartLin).coerceAtLeast(1e-5)
        val excess = (peakLin - kneeStartLin) / headroom
        val softTargetPeak = kneeStartLin + headroom * tanh(excess)
        return (softTargetPeak / peakLin).coerceIn(0.01, 1.0)
    }

    private fun computeAndEmitMetering(includeAnalyzer: Boolean) {
        val count = accumCount.coerceAtLeast(1)
        val peakLDb = linearToDbClamped(accumPeakL)
        val peakRDb = linearToDbClamped(accumPeakR)
        val preLimPeakLDb = linearToDbUnclamped(max(accumPreLimPeakL, accumPeakL))
        val preLimPeakRDb = linearToDbUnclamped(max(accumPreLimPeakR, accumPeakR))
        val rmsLDb = linearToDbClamped(sqrt(accumSumSqL / count))
        val rmsRDb = linearToDbClamped(sqrt(accumSumSqR / count))
        val limiterGrDb = (20.0 * log10(minLimiterGainInFrame.coerceIn(0.001, 1.0)))
            .toFloat()
            .coerceIn(-24.0f, 0.0f)

        // Output peak hold follows the post-limiter signal shown by the normal meter.
        // Pre-limiter overload is reported independently through preLimiterClipLeft/Right.
        if (peakLDb >= peakHoldLeftDbState) {
            peakHoldLeftDbState = peakLDb
            peakHoldLeftCounter = 29
        } else if (peakHoldLeftCounter > 0) {
            peakHoldLeftCounter--
        } else {
            peakHoldLeftDbState = max(peakLDb, (peakHoldLeftDbState - 0.45f).coerceAtLeast(MIN_DB))
        }

        if (peakRDb >= peakHoldRightDbState) {
            peakHoldRightDbState = peakRDb
            peakHoldRightCounter = 29
        } else if (peakHoldRightCounter > 0) {
            peakHoldRightCounter--
        } else {
            peakHoldRightDbState = max(peakRDb, (peakHoldRightDbState - 0.45f).coerceAtLeast(MIN_DB))
        }

        // Publish under a seqlock so readers can retry if the audio thread updates during copying.
        meteringSnapshotVersion.incrementAndGet()
        val targetFftOut = if (useBufferA) emitFftA else emitFftB
        val targetDynOut = if (useBufferA) emitDynamicGainsA else emitDynamicGainsB
        val targetBandPeakOut = if (useBufferA) emitBandPeakA else emitBandPeakB
        val targetBandRmsOut = if (useBufferA) emitBandRmsA else emitBandRmsB
        val targetBandHoldOut = if (useBufferA) emitBandHoldA else emitBandHoldB
        val targetWaveOut = if (useBufferA) emitWaveA else emitWaveB
        useBufferA = !useBufferA

        if (includeAnalyzer) {
            for (b in 0 until NUM_AUTO_EQ_BANDS) {
                val bPeakDb = linearToDbUnclamped(accumBandPeak[b])
                val bRmsDb = linearToDbUnclamped(sqrt(accumBandSumSq[b] / count))
                if (bPeakDb >= bandPeakHoldDbState[b]) {
                    bandPeakHoldDbState[b] = bPeakDb
                    bandHoldCountState[b] = 29
                } else if (bandHoldCountState[b] > 0) {
                    bandHoldCountState[b]--
                } else {
                    bandPeakHoldDbState[b] = max(bPeakDb, (bandPeakHoldDbState[b] - 0.45f).coerceAtLeast(MIN_DB))
                }
                targetBandPeakOut[b] = bPeakDb
                targetBandRmsOut[b] = bRmsDb
                targetBandHoldOut[b] = bandPeakHoldDbState[b]
                accumBandPeak[b] = 0.0
                accumBandSumSq[b] = 0.0
            }
        } else {
            targetBandPeakOut.fill(MIN_DB)
            targetBandRmsOut.fill(MIN_DB)
            targetBandHoldOut.fill(MIN_DB)
            targetFftOut.fill(MIN_DB)
            targetWaveOut.fill(0.0f)
        }

        accumPeakL = 0.0
        accumPeakR = 0.0
        accumPreLimPeakL = 0.0
        accumPreLimPeakR = 0.0
        accumSumSqL = 0.0
        accumSumSqR = 0.0
        accumCount = 0
        minLimiterGainInFrame = 1.0

        var subBassDb = MIN_DB
        if (includeAnalyzer) {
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
    
            // Coherent gain compensation for Hann window (2.0 * 2.0 / FFT_SIZE = 4.0 / FFT_SIZE)
            val normFactor = 4.0 / FFT_SIZE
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
                // True calibrated dBFS reading up to +6.0 dBFS so frequency-specific overloads (> 0 dBFS) are visible
                val rawDb = linearToDbUnclamped(maxMag).coerceIn(MIN_DB, 6.0f)
                val prev = smoothedFftDb[band]
                val smoothed = if (rawDb > prev) {
                    prev + (rawDb - prev) * 0.65f
                } else {
                    prev + (rawDb - prev) * 0.24f
                }
                smoothedFftDb[band] = smoothed
                targetFftOut[band] = smoothed
    
                if (band < 10) {
                    subBassSum += smoothed
                    subBassCount++
                }
            }
    
    
            subBassDb = if (subBassCount > 0) (subBassSum / subBassCount).toFloat() else MIN_DB
        }

        for (i in 0 until NUM_AUTO_EQ_BANDS) {
            targetDynOut[i] = currentDynamicEqGainsDb[i]
        }

        val scStart = scopeWriteIdx
        for (i in 0 until SCOPE_SAMPLES) {
            targetWaveOut[i] = liveScopeRing[(scStart + i) and (SCOPE_SAMPLES - 1)]
        }

        latestPeakLeftDb = peakLDb
        latestPeakRightDb = peakRDb
        latestRmsLeftDb = rmsLDb
        latestRmsRightDb = rmsRDb
        latestPreLimiterPeakLeftDb = preLimPeakLDb
        latestPreLimiterPeakRightDb = preLimPeakRDb
        latestPeakHoldLeftDb = peakHoldLeftDbState
        latestPeakHoldRightDb = peakHoldRightDbState
        latestCurrentAgcGainDb = currentAgcGainDb.toFloat()
        latestIsAgcFrozen = isAgcFrozenState
        latestLimiterGainReductionDb = limiterGrDb
        latestPreLimiterClipLeft = preLimPeakLDb >= 0.0f
        latestPreLimiterClipRight = preLimPeakRDb >= 0.0f
        latestSubBassEnergyDb = subBassDb
        latestDynamicEqGainsDb = targetDynOut
        latestBandPeakDb = targetBandPeakOut
        latestBandRmsDb = targetBandRmsOut
        latestBandPeakHoldDb = targetBandHoldOut
        latestFftMagnitudesDb = targetFftOut
        latestWaveformSamples = targetWaveOut
        meteringSnapshotVersion.incrementAndGet()
        _meteringFlow.tryEmit(Unit)
    }

    private inline fun linearToDbClamped(linear: Double): Float =
        DspMath.linearAmplitudeToDbfs(linear, minDb = MIN_DB, maxDb = 0.0f)

    private inline fun linearToDbUnclamped(linear: Double): Float =
        DspMath.linearAmplitudeToDbfs(linear, minDb = MIN_DB, maxDb = 12.0f)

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
        tailFramesRemaining = lookaheadBufferedSamples
        lookaheadBufferedSamples = 0
    }

    override fun getOutput(): ByteBuffer {
        val out = outputBuffer
        if (out !== AudioProcessor.EMPTY_BUFFER) {
            outputBuffer = AudioProcessor.EMPTY_BUFFER
            return out
        }

        if (inputEnded && tailFramesRemaining > 0) {
            val dyn = dynamicsRef.get()
            val ceiling = if (dyn.enabled) DspMath.dbToLinearDouble(dyn.ceilingDb.toDouble().coerceIn(-3.0, -0.05)) else 1.0
            tailOutputBuffer.clear()
            repeat(tailFramesRemaining) {
                val delayedL = lookaheadBufferL[lookaheadWriteIdx]
                val delayedR = lookaheadBufferR[lookaheadWriteIdx]
                lookaheadWriteIdx = (lookaheadWriteIdx + 1) % lookaheadSamples
                val outL = (delayedL * limiterEnvelopeGain).coerceIn(-ceiling, ceiling)
                val outR = (delayedR * limiterEnvelopeGain).coerceIn(-ceiling, ceiling)
                if (outputFloatPcm) {
                    tailOutputBuffer.putFloat(outL.toFloat())
                    tailOutputBuffer.putFloat(outR.toFloat())
                } else {
                    tailOutputBuffer.putShort((outL * 32767.0).toInt().coerceIn(-32768, 32767).toShort())
                    tailOutputBuffer.putShort((outR * 32767.0).toInt().coerceIn(-32768, 32767).toShort())
                }
            }
            tailOutputBuffer.flip()
            tailFramesRemaining = 0
            return tailOutputBuffer
        }
        return AudioProcessor.EMPTY_BUFFER
    }

    override fun isEnded(): Boolean =
        inputEnded && outputBuffer === AudioProcessor.EMPTY_BUFFER && tailFramesRemaining == 0

    override fun flush() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        inputEnded = false
        lookaheadWriteIdx = 0
        lookaheadBufferedSamples = 0
        tailFramesRemaining = 0
        tailOutputBuffer.clear()
        lookaheadBufferL.fill(0.0)
        lookaheadBufferR.fill(0.0)
        limiterEnvelopeGain = 1.0
        limiterHoldCounter = 0
        minLimiterGainInFrame = 1.0
        agcSidechainMeanSquare = 1e-4
        agcWarmupSamples = 0
        agcFastPeakEnv = 0.0
        dcBlockerFilter.resetState()
        for (i in 0 until NUM_AUTO_EQ_BANDS) {
            autoEqDetectorFilters[i].resetState()
            autoEqAudioFilters[i].resetState()
            postMeterBandFilters[i].resetState()
            accumBandPeak[i] = 0.0
            accumBandSumSq[i] = 0.0
            bandPeakHoldDbState[i] = MIN_DB
            bandHoldCountState[i] = 0
        }
        peakHoldLeftDbState = MIN_DB
        peakHoldRightDbState = MIN_DB
        peakHoldLeftCounter = 0
        peakHoldRightCounter = 0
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
