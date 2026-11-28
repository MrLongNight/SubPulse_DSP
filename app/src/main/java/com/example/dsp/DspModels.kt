package com.example.dsp

import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow

enum class VisualizerMode(val displayName: String) {
    CLASSIC_LEVEL_METER("CLASSIC LEVEL & BANDS"),
    SPECTRUM_AUTO_EQ("RTA SPECTRUM (dBFS / Hz)"),
    SCOPE_WAVE("WAVE & CLIPPING SCOPE"),
    OFF("OFF (PURE AUDIO)")
}

enum class DspRackTab(val title: String) {
    LOUDNESS("LEVEL"),
    AUTO_EQ("AUTO EQ"),
    STATIC_EQ("TONE EQ"),
    LIBRARY("TRACKS")
}

/**
 * Modular UI elements that the user can freely show/hide, resize, and reorder via drag & drop.
 */
enum class UiModuleId(val title: String, val subtitle: String) {
    PRECISION_METER("Output Meter", "Stereo output level and peak safety"),
    VISUALIZER("Audio Analysis", "Detailed frequency and waveform analysis"),
    TRANSPORT_PLAYER("Player", "Play, pause and seek through a DJ set"),
    QUICK_DSP_STRIP("Sound Status", "Current sound processing status"),
    DSP_RACK("Sound", "Automatic level control and optional tone settings"),
    TRACK_LIBRARY("Track Library", "All local audio tracks")
}

/**
 * Display size per module — scales each element from ultra-minimal to full HiFi-Nerd telemetry.
 */
enum class UiModuleSize(val shortLabel: String, val displayName: String) {
    COMPACT("S", "Compact"),
    STANDARD("M", "Standard"),
    EXPANDED("L", "Expanded (HiFi)")
}

/** The everyday sound panel exposes only level control and the track library. */
fun dspRackTabsFor(size: UiModuleSize): List<DspRackTab> =
    if (size == UiModuleSize.COMPACT) {
        listOf(DspRackTab.LOUDNESS, DspRackTab.LIBRARY)
    } else {
        DspRackTab.entries
    }


/**
 * Workspace complexity presets from Super Minimal to HiFi Nerd.
 */
enum class UiWorkspaceProfile(val displayName: String, val tagline: String) {
    SUPER_MINIMAL("Super Minimal", "Player, output meter and essential sound controls"),
    BALANCED_CLUB("Balanced Studio", "Essential meters, visualizer, transport & collapsible rack"),
    HIFI_NERD("HiFi Nerd", "All 6 modules expanded with full mastering telemetry & sliders"),
    CUSTOM("Custom Layout", "Individually arranged via Drag & Drop")
}

enum class StudioAccentTheme(val displayName: String) {
    CYBER_CYAN("Cyan & Neon Purple"),
    ANALOG_AMBER("Royal Studio Purple"),
    PURE_MONOCHROME("Minimal Monochrome")
}

data class UiModuleConfig(
    val id: UiModuleId,
    val visible: Boolean = true,
    val size: UiModuleSize = UiModuleSize.STANDARD
)

data class UiWorkspaceState(
    val profile: UiWorkspaceProfile = UiWorkspaceProfile.SUPER_MINIMAL,
    val modules: List<UiModuleConfig> = presetModulesFor(UiWorkspaceProfile.SUPER_MINIMAL),
    val accentTheme: StudioAccentTheme = StudioAccentTheme.CYBER_CYAN,
    val alwaysExpandExpertSliders: Boolean = false,
    val autoResumeDjSets: Boolean = true,
    val showDspChainFooter: Boolean = true
) {
    companion object {
        fun presetModulesFor(profile: UiWorkspaceProfile): List<UiModuleConfig> = when (profile) {
            UiWorkspaceProfile.SUPER_MINIMAL -> listOf(
                UiModuleConfig(UiModuleId.TRANSPORT_PLAYER, visible = true, size = UiModuleSize.STANDARD),
                UiModuleConfig(UiModuleId.PRECISION_METER, visible = true, size = UiModuleSize.STANDARD),
                UiModuleConfig(UiModuleId.DSP_RACK, visible = true, size = UiModuleSize.COMPACT),
                UiModuleConfig(UiModuleId.TRACK_LIBRARY, visible = false, size = UiModuleSize.EXPANDED),
                UiModuleConfig(UiModuleId.VISUALIZER, visible = false, size = UiModuleSize.COMPACT),
                UiModuleConfig(UiModuleId.QUICK_DSP_STRIP, visible = false, size = UiModuleSize.COMPACT)
            )

            UiWorkspaceProfile.BALANCED_CLUB -> listOf(
                UiModuleConfig(UiModuleId.PRECISION_METER, visible = true, size = UiModuleSize.COMPACT),
                UiModuleConfig(UiModuleId.VISUALIZER, visible = true, size = UiModuleSize.STANDARD),
                UiModuleConfig(UiModuleId.TRANSPORT_PLAYER, visible = true, size = UiModuleSize.STANDARD),
                UiModuleConfig(UiModuleId.QUICK_DSP_STRIP, visible = true, size = UiModuleSize.COMPACT),
                UiModuleConfig(UiModuleId.DSP_RACK, visible = true, size = UiModuleSize.STANDARD),
                UiModuleConfig(UiModuleId.TRACK_LIBRARY, visible = false, size = UiModuleSize.STANDARD)
            )

            UiWorkspaceProfile.HIFI_NERD -> listOf(
                UiModuleConfig(UiModuleId.PRECISION_METER, visible = true, size = UiModuleSize.EXPANDED),
                UiModuleConfig(UiModuleId.VISUALIZER, visible = true, size = UiModuleSize.EXPANDED),
                UiModuleConfig(UiModuleId.QUICK_DSP_STRIP, visible = true, size = UiModuleSize.EXPANDED),
                UiModuleConfig(UiModuleId.TRANSPORT_PLAYER, visible = true, size = UiModuleSize.EXPANDED),
                UiModuleConfig(UiModuleId.DSP_RACK, visible = true, size = UiModuleSize.EXPANDED),
                UiModuleConfig(UiModuleId.TRACK_LIBRARY, visible = true, size = UiModuleSize.STANDARD)
            )

            UiWorkspaceProfile.CUSTOM -> presetModulesFor(UiWorkspaceProfile.BALANCED_CLUB)
        }
    }
}

data class AutoEqState(
    val enabled: Boolean = false,
    val presetName: String = PRESET_CLUB_REFERENCE,
    val targetBandOffsetsDb: List<Float> = listOf(2.0f, 1.5f, -2.0f, 0.0f, -1.0f),
    val maxDynamicBoostDb: Float = 3.0f,
    val maxDynamicCutDb: Float = -6.0f,
    val spectralTiltDb: Float = 0.0f,
    val reactivitySpeedMs: Float = 1400.0f,
    val bandFreezeDropDb: Float = -14.0f
) {
    companion object {
        const val PRESET_CLUB_REFERENCE = "Club Reference (Auto-Balance)"
        const val PRESET_TAME_BOOMY = "Tame Boomy / Muddy Sets"
        const val PRESET_REVIVE_VINYL = "Revive Thin Vinyl Rips"
        const val PRESET_CUSTOM = "Custom"

        val ANCHOR_FREQUENCIES_HZ = floatArrayOf(32.0f, 75.0f, 250.0f, 1200.0f, 10000.0f)
        val ANCHOR_LABELS = listOf("32 Hz Sub", "75 Hz Punch", "250 Hz Mud/Body", "1.2 kHz Mid", "10 kHz Air")
    }
}

data class ParametricBand(
    val index: Int,
    val label: String,
    val filterType: BiquadFilter.FilterType,
    val frequencyHz: Float,
    val gainDb: Float,
    val qFactor: Float,
    val minFreqHz: Float,
    val maxFreqHz: Float
)

data class StaticEqState(
    val enabled: Boolean = false,
    val presetName: String = PRESET_FLAT,
    val bands: List<ParametricBand> = defaultFlatBands()
) {
    companion object {
        const val PRESET_FLAT = "Flat / Bypass"
        const val PRESET_JBL_TUNE_210 = "JBL Tune 210 Hardware-Fix"
        const val PRESET_ANALOG_DUB = "Analog Dub Warmth"
        const val PRESET_PUNCHY_TECHNO = "Punchy Techno"
        const val PRESET_CUSTOM = "Custom"

        fun defaultFlatBands(): List<ParametricBand> = defaultJblBands().map { it.copy(gainDb = 0.0f) }

        fun defaultJblBands(): List<ParametricBand> = listOf(
            ParametricBand(
                index = 0,
                label = "Band 1 · Deep Sub Shelf",
                filterType = BiquadFilter.FilterType.LOW_SHELF,
                frequencyHz = 32.0f,
                gainDb = 1.6f,
                qFactor = 0.707f,
                minFreqHz = 20.0f,
                maxFreqHz = 65.0f
            ),
            ParametricBand(
                index = 1,
                label = "Band 2 · Kick Punch Peak",
                filterType = BiquadFilter.FilterType.PEAKING,
                frequencyHz = 75.0f,
                gainDb = 0.5f,
                qFactor = 1.2f,
                minFreqHz = 45.0f,
                maxFreqHz = 160.0f
            ),
            ParametricBand(
                index = 2,
                label = "Band 3 · Upper-Bass De-Boom",
                filterType = BiquadFilter.FilterType.PEAKING,
                frequencyHz = 250.0f,
                gainDb = -2.5f,
                qFactor = 1.4f,
                minFreqHz = 140.0f,
                maxFreqHz = 600.0f
            ),
            ParametricBand(
                index = 3,
                label = "Band 4 · Synth / Vocal Presence",
                filterType = BiquadFilter.FilterType.PEAKING,
                frequencyHz = 1200.0f,
                gainDb = 0.8f,
                qFactor = 1.0f,
                minFreqHz = 500.0f,
                maxFreqHz = 4500.0f
            ),
            ParametricBand(
                index = 4,
                label = "Band 5 · Hi-Hat Air Shelf",
                filterType = BiquadFilter.FilterType.HIGH_SHELF,
                frequencyHz = 10000.0f,
                gainDb = 1.4f,
                qFactor = 0.707f,
                minFreqHz = 4000.0f,
                maxFreqHz = 18000.0f
            )
        )
    }
}

data class DynamicsState(
    val enabled: Boolean = true,
    val presetName: String = PRESET_SET_AND_FORGET,
    val preGainDb: Float = 0.0f,
    val agcEnabled: Boolean = true,
    val targetLoudnessDb: Float = -14.5f,
    val maxBoostDb: Float = 6.0f,
    val maxCutDb: Float = -12.0f,
    val rmsWindowSeconds: Float = 8.0f,
    val attackTimeMs: Float = 1200.0f,
    val releaseTimeMs: Float = 5500.0f,
    val freezeThresholdDb: Float = -48.0f,
    val sidechainHpFreqHz: Float = 38.0f,
    val limiterEnabled: Boolean = true,
    val ceilingDb: Float = -1.0f,
    val softKneeWidthDb: Float = 1.0f,
    val limiterLookaheadMs: Float = 4.0f,
    val limiterReleaseMs: Float = 180.0f
) {
    companion object {
        const val PRESET_SET_AND_FORGET = "Set-And-Forget Leveler"
        const val PRESET_MAX_HARDWARE_BOOST = "Maximum Hardware Boost"
        const val PRESET_TRANSPARENT_MASTERING = "Transparent Mastering"
        const val PRESET_CUSTOM = "Custom"
    }
}

enum class OutputMeterStatus {
    HEADROOM_OK,
    PEAK_PROTECTION_ACTIVE,
    HIGH_PEAK_BEFORE_PROTECTION,
    OUTPUT_ABOVE_ZERO
}

data class MeteringData(
    val peakLeftDb: Float = -60.0f,
    val peakRightDb: Float = -60.0f,
    val rmsLeftDb: Float = -60.0f,
    val rmsRightDb: Float = -60.0f,
    val preLimiterPeakLeftDb: Float = -60.0f,
    val preLimiterPeakRightDb: Float = -60.0f,
    val peakHoldLeftDb: Float = -60.0f,
    val peakHoldRightDb: Float = -60.0f,
    val currentAgcGainDb: Float = 0.0f,
    val isAgcFrozen: Boolean = false,
    val limiterGainReductionDb: Float = 0.0f,
    val preLimiterClipLeft: Boolean = false,
    val preLimiterClipRight: Boolean = false,
    val dynamicEqGainsDb: FloatArray = FloatArray(5) { 0.0f },
    val bandPeakDb: FloatArray = FloatArray(5) { -60.0f },
    val bandRmsDb: FloatArray = FloatArray(5) { -60.0f },
    val bandPeakHoldDb: FloatArray = FloatArray(5) { -60.0f },
    val fftMagnitudesDb: FloatArray = FloatArray(64) { -60.0f },
    val waveformSamples: FloatArray = FloatArray(128) { 0.0f },
    val subBassEnergyDb: Float = -60.0f
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MeteringData) return false
        return peakLeftDb == other.peakLeftDb &&
            peakRightDb == other.peakRightDb &&
            rmsLeftDb == other.rmsLeftDb &&
            rmsRightDb == other.rmsRightDb &&
            preLimiterPeakLeftDb == other.preLimiterPeakLeftDb &&
            preLimiterPeakRightDb == other.preLimiterPeakRightDb &&
            peakHoldLeftDb == other.peakHoldLeftDb &&
            peakHoldRightDb == other.peakHoldRightDb &&
            currentAgcGainDb == other.currentAgcGainDb &&
            isAgcFrozen == other.isAgcFrozen &&
            limiterGainReductionDb == other.limiterGainReductionDb &&
            preLimiterClipLeft == other.preLimiterClipLeft &&
            preLimiterClipRight == other.preLimiterClipRight &&
            subBassEnergyDb == other.subBassEnergyDb &&
            dynamicEqGainsDb.contentEquals(other.dynamicEqGainsDb) &&
            bandPeakDb.contentEquals(other.bandPeakDb) &&
            bandRmsDb.contentEquals(other.bandRmsDb) &&
            bandPeakHoldDb.contentEquals(other.bandPeakHoldDb) &&
            fftMagnitudesDb.contentEquals(other.fftMagnitudesDb) &&
            waveformSamples.contentEquals(other.waveformSamples)
    }

    override fun hashCode(): Int {
        var result = peakLeftDb.hashCode()
        result = 31 * result + peakRightDb.hashCode()
        result = 31 * result + rmsLeftDb.hashCode()
        result = 31 * result + rmsRightDb.hashCode()
        result = 31 * result + preLimiterPeakLeftDb.hashCode()
        result = 31 * result + preLimiterPeakRightDb.hashCode()
        result = 31 * result + peakHoldLeftDb.hashCode()
        result = 31 * result + peakHoldRightDb.hashCode()
        result = 31 * result + currentAgcGainDb.hashCode()
        result = 31 * result + isAgcFrozen.hashCode()
        result = 31 * result + limiterGainReductionDb.hashCode()
        result = 31 * result + preLimiterClipLeft.hashCode()
        result = 31 * result + preLimiterClipRight.hashCode()
        result = 31 * result + subBassEnergyDb.hashCode()
        result = 31 * result + dynamicEqGainsDb.contentHashCode()
        result = 31 * result + bandPeakDb.contentHashCode()
        result = 31 * result + bandRmsDb.contentHashCode()
        result = 31 * result + bandPeakHoldDb.contentHashCode()
        result = 31 * result + fftMagnitudesDb.contentHashCode()
        result = 31 * result + waveformSamples.contentHashCode()
        return result
    }
}

data class AudioTrackItem(
    val id: String,
    val uriString: String,
    val title: String,
    val artistOrFolder: String,
    val durationMs: Long,
    val lastPositionMs: Long = 0L,
    val isBuiltInDemo: Boolean = false
)

object DspMath {
    /**
     * Small compensation for the Nubia Z2462N headphone/output path.
     * Kept model-specific and applied as an AGC target offset so the existing headroom
     * guard and lookahead limiter remain responsible for peak safety.
     */
    fun deviceLoudnessCompensationDb(manufacturer: String, brand: String, model: String): Float {
        val isNubia = manufacturer.contains("nubia", ignoreCase = true) ||
            brand.contains("nubia", ignoreCase = true)
        return if (isNubia && model.contains("Z2462N", ignoreCase = true)) 3.0f else 0.0f
    }

    fun dbToLinear(db: Float): Float = 10.0.pow(db.toDouble() / 20.0).toFloat()
    fun dbToLinearDouble(db: Double): Double = 10.0.pow(db / 20.0)

    fun linearAmplitudeToDbfs(
        amplitude: Double,
        minDb: Float = -96.0f,
        maxDb: Float = 12.0f
    ): Float {
        if (!amplitude.isFinite() || amplitude <= 0.0) return minDb
        return (20.0 * log10(amplitude)).toFloat().coerceIn(minDb, maxDb)
    }

    fun outputPeakDbfs(metering: MeteringData): Float =
        maxOf(metering.peakLeftDb, metering.peakRightDb)

    fun hasPreLimiterClipping(metering: MeteringData): Boolean =
        metering.preLimiterClipLeft || metering.preLimiterClipRight

    fun outputMeterStatus(metering: MeteringData): OutputMeterStatus = when {
        outputPeakDbfs(metering) >= 0.0f -> OutputMeterStatus.OUTPUT_ABOVE_ZERO
        hasPreLimiterClipping(metering) -> OutputMeterStatus.HIGH_PEAK_BEFORE_PROTECTION
        metering.limiterGainReductionDb < -0.1f -> OutputMeterStatus.PEAK_PROTECTION_ACTIVE
        else -> OutputMeterStatus.HEADROOM_OK
    }

    fun calculateAgcTargetGainDb(
        targetLoudnessDb: Double,
        measuredLoudnessDb: Double,
        maxHeadroomSafeGainDb: Double,
        maxBoostDb: Double,
        maxCutDb: Double
    ): Double {
        val lower = min(maxCutDb, maxBoostDb)
        val upper = maxOf(maxCutDb, maxBoostDb)
        return min(targetLoudnessDb - measuredLoudnessDb, maxHeadroomSafeGainDb)
            .coerceIn(lower, upper)
    }
}
