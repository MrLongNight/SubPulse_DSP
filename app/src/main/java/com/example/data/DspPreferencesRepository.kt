package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.dsp.AutoEqState
import com.example.dsp.DynamicsState
import com.example.dsp.StaticEqState
import com.example.dsp.StudioAccentTheme
import com.example.dsp.UiModuleConfig
import com.example.dsp.UiModuleId
import com.example.dsp.UiModuleSize
import com.example.dsp.UiWorkspaceProfile
import com.example.dsp.UiWorkspaceState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dspDataStore: DataStore<Preferences> by preferencesDataStore(name = "subpulse_dsp_settings")

class DspPreferencesRepository(private val context: Context) {

    companion object {
        // --- Auto-EQ Keys (v2 calibrated headroom-safe defaults) ---
        private val KEY_AUTO_EQ_ENABLED = booleanPreferencesKey("auto_eq_enabled_v2")
        private val KEY_AUTO_EQ_PRESET = stringPreferencesKey("auto_eq_preset_v2")
        private val KEY_AUTO_EQ_TARGET_0 = floatPreferencesKey("auto_eq_target_0_v2")
        private val KEY_AUTO_EQ_TARGET_1 = floatPreferencesKey("auto_eq_target_1_v2")
        private val KEY_AUTO_EQ_TARGET_2 = floatPreferencesKey("auto_eq_target_2_v2")
        private val KEY_AUTO_EQ_TARGET_3 = floatPreferencesKey("auto_eq_target_3_v2")
        private val KEY_AUTO_EQ_TARGET_4 = floatPreferencesKey("auto_eq_target_4_v2")
        private val KEY_AUTO_EQ_MAX_BOOST = floatPreferencesKey("auto_eq_max_boost_v2")
        private val KEY_AUTO_EQ_MAX_CUT = floatPreferencesKey("auto_eq_max_cut_v2")
        private val KEY_AUTO_EQ_TILT = floatPreferencesKey("auto_eq_tilt_v2")
        private val KEY_AUTO_EQ_SPEED = floatPreferencesKey("auto_eq_speed_v2")
        private val KEY_AUTO_EQ_FREEZE_DROP = floatPreferencesKey("auto_eq_freeze_drop_v2")

        // --- Static EQ Keys (v2) ---
        private val KEY_STATIC_EQ_ENABLED = booleanPreferencesKey("static_eq_enabled_v2")
        private val KEY_STATIC_EQ_PRESET = stringPreferencesKey("static_eq_preset_v2")
        private fun staticFreqKey(idx: Int) = floatPreferencesKey("static_eq_freq_v2_$idx")
        private fun staticGainKey(idx: Int) = floatPreferencesKey("static_eq_gain_v2_$idx")
        private fun staticQKey(idx: Int) = floatPreferencesKey("static_eq_q_v2_$idx")

        // --- Dynamics Keys (v2 calibrated dual-detector AGC & lookahead limiter) ---
        private val KEY_DYN_ENABLED = booleanPreferencesKey("dyn_enabled_v2")
        private val KEY_DYN_PRESET = stringPreferencesKey("dyn_preset_v2")
        private val KEY_DYN_PRE_GAIN = floatPreferencesKey("dyn_pre_gain_v2")
        private val KEY_DYN_AGC_ENABLED = booleanPreferencesKey("dyn_agc_enabled_v2")
        private val KEY_DYN_TARGET_LOUDNESS = floatPreferencesKey("dyn_target_loudness_v2")
        private val KEY_DYN_MAX_BOOST = floatPreferencesKey("dyn_max_boost_v2")
        private val KEY_DYN_MAX_CUT = floatPreferencesKey("dyn_max_cut_v2")
        private val KEY_DYN_RMS_WINDOW = floatPreferencesKey("dyn_rms_window_v2")
        private val KEY_DYN_ATTACK = floatPreferencesKey("dyn_attack_v2")
        private val KEY_DYN_RELEASE = floatPreferencesKey("dyn_release_v2")
        private val KEY_DYN_FREEZE_THRESH = floatPreferencesKey("dyn_freeze_thresh_v2")
        private val KEY_DYN_SC_HP_FREQ = floatPreferencesKey("dyn_sc_hp_freq_v2")
        private val KEY_DYN_LIMITER_ENABLED = booleanPreferencesKey("dyn_limiter_enabled_v2")
        private val KEY_DYN_CEILING = floatPreferencesKey("dyn_ceiling_v2")
        private val KEY_DYN_SOFT_KNEE = floatPreferencesKey("dyn_soft_knee_v2")
        private val KEY_DYN_LOOKAHEAD = floatPreferencesKey("dyn_lookahead_v2")
        private val KEY_DYN_LIMITER_RELEASE = floatPreferencesKey("dyn_limiter_release_v2")

        // --- Modular UI Workspace Keys ---
        private val KEY_UI_PROFILE = stringPreferencesKey("ui_workspace_profile")
        private val KEY_UI_MODULES_SERIALIZED = stringPreferencesKey("ui_modules_serialized_v1")
        private val KEY_UI_ACCENT_THEME = stringPreferencesKey("ui_accent_theme")
        private val KEY_UI_ALWAYS_EXPAND_EXPERT = booleanPreferencesKey("ui_always_expand_expert")
        private val KEY_UI_AUTO_RESUME_SETS = booleanPreferencesKey("ui_auto_resume_sets")
        private val KEY_UI_SHOW_CHAIN_FOOTER = booleanPreferencesKey("ui_show_chain_footer")

        // --- Saved Track Positions & Library URIs ---
        private val KEY_SAVED_TRACKS_META = stringPreferencesKey("saved_tracks_meta_v1")
        private val KEY_HIDDEN_TRACK_IDS = stringPreferencesKey("hidden_track_ids_v1")
        private val KEY_AUDIO_DEFAULTS_VERSION = intPreferencesKey("audio_defaults_version")
        private val KEY_MINIMAL_LAYOUT_VERSION = intPreferencesKey("minimal_layout_version")
        private fun trackPositionKey(trackKey: String) = longPreferencesKey("pos_${trackKey.hashCode()}")

        val AUTO_EQ_PRESETS = listOf(
            AutoEqState.PRESET_CLUB_REFERENCE,
            AutoEqState.PRESET_TAME_BOOMY,
            AutoEqState.PRESET_REVIVE_VINYL,
            AutoEqState.PRESET_CUSTOM
        )

        val STATIC_EQ_PRESETS = listOf(
            StaticEqState.PRESET_FLAT,
            StaticEqState.PRESET_JBL_TUNE_210,
            StaticEqState.PRESET_ANALOG_DUB,
            StaticEqState.PRESET_PUNCHY_TECHNO,
            StaticEqState.PRESET_CUSTOM
        )

        val DYNAMICS_PRESETS = listOf(
            DynamicsState.PRESET_SET_AND_FORGET,
            DynamicsState.PRESET_MAX_HARDWARE_BOOST,
            DynamicsState.PRESET_TRANSPARENT_MASTERING,
            DynamicsState.PRESET_CUSTOM
        )

        fun buildAutoEqPreset(name: String): AutoEqState = when (name) {
            AutoEqState.PRESET_CLUB_REFERENCE -> AutoEqState(
                enabled = true,
                presetName = AutoEqState.PRESET_CLUB_REFERENCE,
                targetBandOffsetsDb = listOf(2.0f, 1.5f, -2.0f, 0.0f, -1.0f),
                maxDynamicBoostDb = 3.0f,
                maxDynamicCutDb = -6.0f,
                spectralTiltDb = 0.0f,
                reactivitySpeedMs = 1400.0f,
                bandFreezeDropDb = -14.0f
            )
            AutoEqState.PRESET_TAME_BOOMY -> AutoEqState(
                enabled = true,
                presetName = AutoEqState.PRESET_TAME_BOOMY,
                targetBandOffsetsDb = listOf(1.5f, 0.0f, -3.5f, 0.5f, -1.0f),
                maxDynamicBoostDb = 2.0f,
                maxDynamicCutDb = -8.5f,
                spectralTiltDb = 0.8f,
                reactivitySpeedMs = 900.0f,
                bandFreezeDropDb = -13.0f
            )
            AutoEqState.PRESET_REVIVE_VINYL -> AutoEqState(
                enabled = true,
                presetName = AutoEqState.PRESET_REVIVE_VINYL,
                targetBandOffsetsDb = listOf(3.0f, 2.2f, -1.2f, 0.0f, -0.5f),
                maxDynamicBoostDb = 4.5f,
                maxDynamicCutDb = -5.0f,
                spectralTiltDb = -0.8f,
                reactivitySpeedMs = 1600.0f,
                bandFreezeDropDb = -15.0f
            )
            else -> AutoEqState(presetName = AutoEqState.PRESET_CUSTOM)
        }

        fun buildStaticEqPreset(name: String): StaticEqState {
            val base = StaticEqState.defaultJblBands()
            return when (name) {
                StaticEqState.PRESET_FLAT -> StaticEqState(
                    enabled = true,
                    presetName = StaticEqState.PRESET_FLAT,
                    bands = base.map { it.copy(gainDb = 0.0f) }
                )
                StaticEqState.PRESET_JBL_TUNE_210 -> StaticEqState(
                    enabled = true,
                    presetName = StaticEqState.PRESET_JBL_TUNE_210,
                    bands = base
                )
                StaticEqState.PRESET_ANALOG_DUB -> StaticEqState(
                    enabled = true,
                    presetName = StaticEqState.PRESET_ANALOG_DUB,
                    bands = listOf(
                        base[0].copy(frequencyHz = 34.0f, gainDb = 2.6f, qFactor = 0.707f),
                        base[1].copy(frequencyHz = 72.0f, gainDb = 1.2f, qFactor = 1.1f),
                        base[2].copy(frequencyHz = 240.0f, gainDb = -2.2f, qFactor = 1.3f),
                        base[3].copy(frequencyHz = 1100.0f, gainDb = -0.8f, qFactor = 0.9f),
                        base[4].copy(frequencyHz = 9500.0f, gainDb = -1.2f, qFactor = 0.707f)
                    )
                )
                StaticEqState.PRESET_PUNCHY_TECHNO -> StaticEqState(
                    enabled = true,
                    presetName = StaticEqState.PRESET_PUNCHY_TECHNO,
                    bands = listOf(
                        base[0].copy(frequencyHz = 32.0f, gainDb = 2.2f, qFactor = 0.707f),
                        base[1].copy(frequencyHz = 78.0f, gainDb = 1.8f, qFactor = 1.35f),
                        base[2].copy(frequencyHz = 260.0f, gainDb = -3.0f, qFactor = 1.5f),
                        base[3].copy(frequencyHz = 1400.0f, gainDb = 1.0f, qFactor = 1.1f),
                        base[4].copy(frequencyHz = 10500.0f, gainDb = 1.8f, qFactor = 0.707f)
                    )
                )
                else -> StaticEqState(presetName = StaticEqState.PRESET_CUSTOM, bands = base)
            }
        }

        fun buildDynamicsPreset(name: String): DynamicsState = when (name) {
            DynamicsState.PRESET_SET_AND_FORGET -> DynamicsState(
                enabled = true,
                presetName = DynamicsState.PRESET_SET_AND_FORGET,
                preGainDb = 0.0f,
                agcEnabled = true,
                targetLoudnessDb = -14.5f,
                maxBoostDb = 6.0f,
                maxCutDb = -12.0f,
                rmsWindowSeconds = 8.0f,
                attackTimeMs = 1200.0f,
                releaseTimeMs = 5500.0f,
                freezeThresholdDb = -48.0f,
                sidechainHpFreqHz = 38.0f,
                limiterEnabled = true,
                ceilingDb = -1.0f,
                softKneeWidthDb = 1.0f,
                limiterLookaheadMs = 4.0f,
                limiterReleaseMs = 180.0f
            )
            DynamicsState.PRESET_MAX_HARDWARE_BOOST -> DynamicsState(
                enabled = true,
                presetName = DynamicsState.PRESET_MAX_HARDWARE_BOOST,
                preGainDb = 7.0f,
                agcEnabled = true,
                targetLoudnessDb = -11.5f,
                maxBoostDb = 10.5f,
                maxCutDb = -8.5f,
                rmsWindowSeconds = 1.8f,
                attackTimeMs = 180.0f,
                releaseTimeMs = 2200.0f,
                freezeThresholdDb = -38.0f,
                sidechainHpFreqHz = 100.0f,
                limiterEnabled = true,
                ceilingDb = -0.15f,
                softKneeWidthDb = 2.5f,
                limiterLookaheadMs = 3.0f,
                limiterReleaseMs = 110.0f
            )
            DynamicsState.PRESET_TRANSPARENT_MASTERING -> DynamicsState(
                enabled = true,
                presetName = DynamicsState.PRESET_TRANSPARENT_MASTERING,
                preGainDb = 2.0f,
                agcEnabled = true,
                targetLoudnessDb = -15.0f,
                maxBoostDb = 5.5f,
                maxCutDb = -6.5f,
                rmsWindowSeconds = 3.0f,
                attackTimeMs = 350.0f,
                releaseTimeMs = 3500.0f,
                freezeThresholdDb = -34.0f,
                sidechainHpFreqHz = 85.0f,
                limiterEnabled = true,
                ceilingDb = -0.30f,
                softKneeWidthDb = 1.5f,
                limiterLookaheadMs = 2.5f,
                limiterReleaseMs = 140.0f
            )
            else -> DynamicsState(presetName = DynamicsState.PRESET_CUSTOM)
        }

        fun serializeModules(modules: List<UiModuleConfig>): String {
            return modules.joinToString(";") { "${it.id.name}:${it.visible}:${it.size.name}" }
        }

        fun deserializeModules(raw: String?, fallbackProfile: UiWorkspaceProfile): List<UiModuleConfig> {
            if (raw.isNullOrBlank()) {
                return UiWorkspaceState.presetModulesFor(fallbackProfile)
            }
            val parsed = mutableListOf<UiModuleConfig>()
            val seen = mutableSetOf<UiModuleId>()
            for (token in raw.split(";")) {
                val parts = token.split(":")
                if (parts.size == 3) {
                    val id = runCatching { UiModuleId.valueOf(parts[0]) }.getOrNull() ?: continue
                    val vis = parts[1].toBooleanStrictOrNull() ?: true
                    val sz = runCatching { UiModuleSize.valueOf(parts[2]) }.getOrDefault(UiModuleSize.STANDARD)
                    if (seen.add(id)) {
                        parsed.add(UiModuleConfig(id = id, visible = vis, size = sz))
                    }
                }
            }
            // Append any newly added module IDs that weren't in an older saved string
            val defaults = UiWorkspaceState.presetModulesFor(fallbackProfile)
            for (def in defaults) {
                if (seen.add(def.id)) {
                    parsed.add(def)
                }
            }
            return parsed
        }
    }

    val autoEqFlow: Flow<AutoEqState> = context.dspDataStore.data.map { prefs ->
        val def = AutoEqState()
        AutoEqState(
            enabled = prefs[KEY_AUTO_EQ_ENABLED] ?: def.enabled,
            presetName = prefs[KEY_AUTO_EQ_PRESET] ?: def.presetName,
            targetBandOffsetsDb = listOf(
                prefs[KEY_AUTO_EQ_TARGET_0] ?: def.targetBandOffsetsDb[0],
                prefs[KEY_AUTO_EQ_TARGET_1] ?: def.targetBandOffsetsDb[1],
                prefs[KEY_AUTO_EQ_TARGET_2] ?: def.targetBandOffsetsDb[2],
                prefs[KEY_AUTO_EQ_TARGET_3] ?: def.targetBandOffsetsDb[3],
                prefs[KEY_AUTO_EQ_TARGET_4] ?: def.targetBandOffsetsDb[4]
            ),
            maxDynamicBoostDb = prefs[KEY_AUTO_EQ_MAX_BOOST] ?: def.maxDynamicBoostDb,
            maxDynamicCutDb = prefs[KEY_AUTO_EQ_MAX_CUT] ?: def.maxDynamicCutDb,
            spectralTiltDb = prefs[KEY_AUTO_EQ_TILT] ?: def.spectralTiltDb,
            reactivitySpeedMs = prefs[KEY_AUTO_EQ_SPEED] ?: def.reactivitySpeedMs,
            bandFreezeDropDb = prefs[KEY_AUTO_EQ_FREEZE_DROP] ?: def.bandFreezeDropDb
        )
    }

    val staticEqFlow: Flow<StaticEqState> = context.dspDataStore.data.map { prefs ->
        val def = StaticEqState()
        val bands = def.bands.mapIndexed { idx, defaultBand ->
            defaultBand.copy(
                frequencyHz = prefs[staticFreqKey(idx)] ?: defaultBand.frequencyHz,
                gainDb = prefs[staticGainKey(idx)] ?: defaultBand.gainDb,
                qFactor = prefs[staticQKey(idx)] ?: defaultBand.qFactor
            )
        }
        StaticEqState(
            enabled = prefs[KEY_STATIC_EQ_ENABLED] ?: def.enabled,
            presetName = prefs[KEY_STATIC_EQ_PRESET] ?: def.presetName,
            bands = bands
        )
    }

    val dynamicsFlow: Flow<DynamicsState> = context.dspDataStore.data.map { prefs ->
        val def = DynamicsState()
        DynamicsState(
            enabled = prefs[KEY_DYN_ENABLED] ?: def.enabled,
            presetName = prefs[KEY_DYN_PRESET] ?: def.presetName,
            preGainDb = prefs[KEY_DYN_PRE_GAIN] ?: def.preGainDb,
            agcEnabled = prefs[KEY_DYN_AGC_ENABLED] ?: def.agcEnabled,
            targetLoudnessDb = prefs[KEY_DYN_TARGET_LOUDNESS] ?: def.targetLoudnessDb,
            maxBoostDb = prefs[KEY_DYN_MAX_BOOST] ?: def.maxBoostDb,
            maxCutDb = prefs[KEY_DYN_MAX_CUT] ?: def.maxCutDb,
            rmsWindowSeconds = prefs[KEY_DYN_RMS_WINDOW] ?: def.rmsWindowSeconds,
            attackTimeMs = prefs[KEY_DYN_ATTACK] ?: def.attackTimeMs,
            releaseTimeMs = prefs[KEY_DYN_RELEASE] ?: def.releaseTimeMs,
            freezeThresholdDb = prefs[KEY_DYN_FREEZE_THRESH] ?: def.freezeThresholdDb,
            sidechainHpFreqHz = prefs[KEY_DYN_SC_HP_FREQ] ?: def.sidechainHpFreqHz,
            limiterEnabled = prefs[KEY_DYN_LIMITER_ENABLED] ?: def.limiterEnabled,
            ceilingDb = prefs[KEY_DYN_CEILING] ?: def.ceilingDb,
            softKneeWidthDb = prefs[KEY_DYN_SOFT_KNEE] ?: def.softKneeWidthDb,
            limiterLookaheadMs = prefs[KEY_DYN_LOOKAHEAD] ?: def.limiterLookaheadMs,
            limiterReleaseMs = prefs[KEY_DYN_LIMITER_RELEASE] ?: def.limiterReleaseMs
        )
    }

    val workspaceFlow: Flow<UiWorkspaceState> = context.dspDataStore.data.map { prefs ->
        val profile = prefs[KEY_UI_PROFILE]?.let {
            runCatching { UiWorkspaceProfile.valueOf(it) }.getOrNull()
        } ?: UiWorkspaceProfile.SUPER_MINIMAL
        val modules = deserializeModules(prefs[KEY_UI_MODULES_SERIALIZED], profile)
        val accent = prefs[KEY_UI_ACCENT_THEME]?.let {
            runCatching { StudioAccentTheme.valueOf(it) }.getOrNull()
        } ?: StudioAccentTheme.CYBER_CYAN

        UiWorkspaceState(
            profile = profile,
            modules = modules,
            accentTheme = accent,
            alwaysExpandExpertSliders = prefs[KEY_UI_ALWAYS_EXPAND_EXPERT] ?: false,
            autoResumeDjSets = prefs[KEY_UI_AUTO_RESUME_SETS] ?: true,
            showDspChainFooter = prefs[KEY_UI_SHOW_CHAIN_FOOTER] ?: true
        )
    }

    suspend fun saveWorkspaceState(state: UiWorkspaceState) {
        context.dspDataStore.edit { prefs ->
            prefs[KEY_UI_PROFILE] = state.profile.name
            prefs[KEY_UI_MODULES_SERIALIZED] = serializeModules(state.modules)
            prefs[KEY_UI_ACCENT_THEME] = state.accentTheme.name
            prefs[KEY_UI_ALWAYS_EXPAND_EXPERT] = state.alwaysExpandExpertSliders
            prefs[KEY_UI_AUTO_RESUME_SETS] = state.autoResumeDjSets
            prefs[KEY_UI_SHOW_CHAIN_FOOTER] = state.showDspChainFooter
        }
    }

    suspend fun saveAutoEqState(state: AutoEqState) {
        context.dspDataStore.edit { prefs ->
            prefs[KEY_AUTO_EQ_ENABLED] = state.enabled
            prefs[KEY_AUTO_EQ_PRESET] = state.presetName
            prefs[KEY_AUTO_EQ_TARGET_0] = state.targetBandOffsetsDb.getOrElse(0) { 2.0f }
            prefs[KEY_AUTO_EQ_TARGET_1] = state.targetBandOffsetsDb.getOrElse(1) { 1.5f }
            prefs[KEY_AUTO_EQ_TARGET_2] = state.targetBandOffsetsDb.getOrElse(2) { -2.0f }
            prefs[KEY_AUTO_EQ_TARGET_3] = state.targetBandOffsetsDb.getOrElse(3) { 0.0f }
            prefs[KEY_AUTO_EQ_TARGET_4] = state.targetBandOffsetsDb.getOrElse(4) { -1.0f }
            prefs[KEY_AUTO_EQ_MAX_BOOST] = state.maxDynamicBoostDb
            prefs[KEY_AUTO_EQ_MAX_CUT] = state.maxDynamicCutDb
            prefs[KEY_AUTO_EQ_TILT] = state.spectralTiltDb
            prefs[KEY_AUTO_EQ_SPEED] = state.reactivitySpeedMs
            prefs[KEY_AUTO_EQ_FREEZE_DROP] = state.bandFreezeDropDb
        }
    }

    suspend fun saveStaticEqState(state: StaticEqState) {
        context.dspDataStore.edit { prefs ->
            prefs[KEY_STATIC_EQ_ENABLED] = state.enabled
            prefs[KEY_STATIC_EQ_PRESET] = state.presetName
            state.bands.forEachIndexed { idx, band ->
                prefs[staticFreqKey(idx)] = band.frequencyHz
                prefs[staticGainKey(idx)] = band.gainDb
                prefs[staticQKey(idx)] = band.qFactor
            }
        }
    }

    suspend fun saveDynamicsState(state: DynamicsState) {
        context.dspDataStore.edit { prefs ->
            prefs[KEY_DYN_ENABLED] = state.enabled
            prefs[KEY_DYN_PRESET] = state.presetName
            prefs[KEY_DYN_PRE_GAIN] = state.preGainDb
            prefs[KEY_DYN_AGC_ENABLED] = state.agcEnabled
            prefs[KEY_DYN_TARGET_LOUDNESS] = state.targetLoudnessDb
            prefs[KEY_DYN_MAX_BOOST] = state.maxBoostDb
            prefs[KEY_DYN_MAX_CUT] = state.maxCutDb
            prefs[KEY_DYN_RMS_WINDOW] = state.rmsWindowSeconds
            prefs[KEY_DYN_ATTACK] = state.attackTimeMs
            prefs[KEY_DYN_RELEASE] = state.releaseTimeMs
            prefs[KEY_DYN_FREEZE_THRESH] = state.freezeThresholdDb
            prefs[KEY_DYN_SC_HP_FREQ] = state.sidechainHpFreqHz
            prefs[KEY_DYN_LIMITER_ENABLED] = state.limiterEnabled
            prefs[KEY_DYN_CEILING] = state.ceilingDb
            prefs[KEY_DYN_SOFT_KNEE] = state.softKneeWidthDb
            prefs[KEY_DYN_LOOKAHEAD] = state.limiterLookaheadMs
            prefs[KEY_DYN_LIMITER_RELEASE] = state.limiterReleaseMs
        }
    }

    suspend fun migrateAudioDefaultsIfRequired() {
        context.dspDataStore.edit { prefs ->
            if ((prefs[KEY_AUDIO_DEFAULTS_VERSION] ?: 0) < 1) {
                val autoPreset = prefs[KEY_AUTO_EQ_PRESET]
                if (autoPreset == null || autoPreset == AutoEqState.PRESET_CLUB_REFERENCE) {
                    prefs[KEY_AUTO_EQ_ENABLED] = false
                }
                val staticPreset = prefs[KEY_STATIC_EQ_PRESET]
                if (staticPreset == null || staticPreset == StaticEqState.PRESET_JBL_TUNE_210) {
                    prefs[KEY_STATIC_EQ_ENABLED] = false
                    prefs[KEY_STATIC_EQ_PRESET] = StaticEqState.PRESET_FLAT
                    for (i in 0 until 5) prefs[staticGainKey(i)] = 0.0f
                }
                val dynamicsPreset = prefs[KEY_DYN_PRESET]
                if (dynamicsPreset == null || dynamicsPreset == DynamicsState.PRESET_SET_AND_FORGET) {
                    val defaults = DynamicsState()
                    prefs[KEY_DYN_ENABLED] = defaults.enabled
                    prefs[KEY_DYN_PRE_GAIN] = defaults.preGainDb
                    prefs[KEY_DYN_AGC_ENABLED] = defaults.agcEnabled
                    prefs[KEY_DYN_TARGET_LOUDNESS] = defaults.targetLoudnessDb
                    prefs[KEY_DYN_MAX_BOOST] = defaults.maxBoostDb
                    prefs[KEY_DYN_MAX_CUT] = defaults.maxCutDb
                    prefs[KEY_DYN_RMS_WINDOW] = defaults.rmsWindowSeconds
                    prefs[KEY_DYN_ATTACK] = defaults.attackTimeMs
                    prefs[KEY_DYN_RELEASE] = defaults.releaseTimeMs
                    prefs[KEY_DYN_FREEZE_THRESH] = defaults.freezeThresholdDb
                    prefs[KEY_DYN_SC_HP_FREQ] = defaults.sidechainHpFreqHz
                    prefs[KEY_DYN_LIMITER_ENABLED] = defaults.limiterEnabled
                    prefs[KEY_DYN_CEILING] = defaults.ceilingDb
                    prefs[KEY_DYN_SOFT_KNEE] = defaults.softKneeWidthDb
                    prefs[KEY_DYN_LOOKAHEAD] = defaults.limiterLookaheadMs
                    prefs[KEY_DYN_LIMITER_RELEASE] = defaults.limiterReleaseMs
                }
                prefs[KEY_AUDIO_DEFAULTS_VERSION] = 1
            }

            // Existing installs can retain the old four-card "Super Minimal" layout.
            // Update only the named preset; never overwrite a user-created CUSTOM layout.
            if ((prefs[KEY_MINIMAL_LAYOUT_VERSION] ?: 0) < 1) {
                val storedProfile = prefs[KEY_UI_PROFILE]
                val hasStoredLayout = prefs[KEY_UI_MODULES_SERIALIZED] != null
                val isLegacyMinimal = storedProfile == UiWorkspaceProfile.SUPER_MINIMAL.name ||
                    (storedProfile == null && !hasStoredLayout)
                if (isLegacyMinimal) {
                    prefs[KEY_UI_PROFILE] = UiWorkspaceProfile.SUPER_MINIMAL.name
                    prefs[KEY_UI_MODULES_SERIALIZED] = serializeModules(
                        UiWorkspaceState.presetModulesFor(UiWorkspaceProfile.SUPER_MINIMAL)
                    )
                }
                prefs[KEY_MINIMAL_LAYOUT_VERSION] = 1
            }
        }
    }

    suspend fun saveHiddenTrackIds(trackIds: Set<String>) {
        context.dspDataStore.edit { prefs ->
            prefs[KEY_HIDDEN_TRACK_IDS] = trackIds.joinToString("\n")
        }
    }

    suspend fun getHiddenTrackIds(): Set<String> {
        val prefs = context.dspDataStore.data.first()
        return prefs[KEY_HIDDEN_TRACK_IDS]?.lineSequence()
            ?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
    }

    suspend fun saveTrackPosition(uriString: String, positionMs: Long) {
        context.dspDataStore.edit { prefs ->
            prefs[trackPositionKey(uriString)] = positionMs.coerceAtLeast(0L)
        }
    }

    suspend fun getTrackPosition(uriString: String): Long {
        val prefs = context.dspDataStore.data.first()
        return prefs[trackPositionKey(uriString)] ?: 0L
    }

    suspend fun saveTrackListMeta(serialized: String) {
        context.dspDataStore.edit { prefs ->
            prefs[KEY_SAVED_TRACKS_META] = serialized
        }
    }

    suspend fun getSavedTrackListMeta(): String {
        val prefs = context.dspDataStore.data.first()
        return prefs[KEY_SAVED_TRACKS_META] ?: ""
    }
}
