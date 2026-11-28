package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.DspPreferencesRepository
import com.example.dsp.AudioTrackItem
import com.example.dsp.AutoEqState
import com.example.dsp.DspRackTab
import com.example.dsp.dspRackTabsFor
import com.example.dsp.DynamicsState
import com.example.dsp.MeteringData
import com.example.dsp.StaticEqState
import com.example.dsp.StudioAccentTheme
import com.example.dsp.UiModuleId
import com.example.dsp.UiModuleSize
import com.example.dsp.UiWorkspaceProfile
import com.example.dsp.UiWorkspaceState
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.PlusJakartaFontFamily
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorderHighlight
import com.example.ui.theme.StudioBorderSubtle
import com.example.ui.theme.StudioCardAnthracite
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioOledBlack
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Compact daily sound controls with optional expanded EQ and track-library destinations.
 * Adapts parameter density cleanly between COMPACT (essential macros),
 * STANDARD (progressive disclosure with expandable expert drawer),
 * and EXPANDED (all granular HiFi-Nerd mastering sliders open).
 */
@Composable
fun DspRackSection(
    selectedTab: DspRackTab,
    onSelectTab: (DspRackTab) -> Unit,
    dynamicsState: DynamicsState,
    autoEqState: AutoEqState,
    staticEqState: StaticEqState,
    meteringFlow: kotlinx.coroutines.flow.StateFlow<MeteringData>,
    tracks: List<AudioTrackItem>,
    currentTrack: AudioTrackItem?,
    isPlaying: Boolean = false,
    displaySize: UiModuleSize = UiModuleSize.STANDARD,
    alwaysExpandExpert: Boolean = false,
    primaryAccent: Color = StudioCyan,
    onToggleDynamics: (Boolean) -> Unit,
    onDynamicsPreset: (String) -> Unit,
    onUpdateDynamics: (
        preGainDb: Float,
        agcEnabled: Boolean,
        targetLoudnessDb: Float,
        maxBoostDb: Float,
        maxCutDb: Float,
        rmsWindowSeconds: Float,
        attackTimeMs: Float,
        releaseTimeMs: Float,
        freezeThresholdDb: Float,
        sidechainHpFreqHz: Float,
        limiterEnabled: Boolean,
        ceilingDb: Float,
        softKneeWidthDb: Float,
        limiterLookaheadMs: Float,
        limiterReleaseMs: Float
    ) -> Unit,
    onToggleAutoEq: (Boolean) -> Unit,
    onAutoEqPreset: (String) -> Unit,
    onUpdateAutoEqBandOffset: (Int, Float) -> Unit,
    onUpdateAutoEqParams: (
        maxDynamicBoostDb: Float,
        maxDynamicCutDb: Float,
        spectralTiltDb: Float,
        reactivitySpeedMs: Float,
        bandFreezeDropDb: Float
    ) -> Unit,
    onToggleStaticEq: (Boolean) -> Unit,
    onStaticEqPreset: (String) -> Unit,
    onUpdateStaticEqBand: (Int, Float?, Float?, Float?) -> Unit,
    onPickFilesClick: () -> Unit,
    onPickFolderClick: () -> Unit,
    onScanMediaStoreClick: () -> Unit,
    onPlayTrack: (AudioTrackItem) -> Unit,
    hiddenTrackIds: Set<String> = emptySet(),
    onToggleTrackVisibility: (AudioTrackItem) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val forceExpandAll = displaySize == UiModuleSize.EXPANDED || alwaysExpandExpert
    val isCompactMode = displaySize == UiModuleSize.COMPACT
    val visibleTabs = dspRackTabsFor(displaySize)
    val activeTab = if (selectedTab in visibleTabs) selectedTab else DspRackTab.LOUDNESS

    Surface(
        color = StudioCardAnthracite,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Compact mode keeps only the two everyday destinations: level and tracks.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurfaceElevated.copy(alpha = 0.75f))
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                visibleTabs.forEach { tab ->
                    val isSelected = tab == activeTab
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) primaryAccent else StudioOledBlack)
                            .clickable { onSelectTab(tab) }
                            .padding(vertical = 9.dp)
                            .testTag("tab_${tab.name.lowercase()}")
                    ) {
                        Text(
                            text = tab.title,
                            color = if (isSelected) StudioOledBlack else StudioTextSecondary,
                            fontFamily = SpaceGroteskFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            // Active Tab Body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                when (activeTab) {
                    DspRackTab.LOUDNESS -> LoudnessControlPanel(
                        state = dynamicsState,
                        isCompactMode = isCompactMode,
                        forceExpandAll = forceExpandAll,
                        primaryAccent = primaryAccent,
                        onToggleEnabled = onToggleDynamics,
                        onSelectPreset = onDynamicsPreset,
                        onUpdate = onUpdateDynamics
                    )
                    DspRackTab.AUTO_EQ -> AutoEqControlPanel(
                        state = autoEqState,
                        meteringFlow = meteringFlow,
                        isCompactMode = isCompactMode,
                        forceExpandAll = forceExpandAll,
                        primaryAccent = primaryAccent,
                        onToggleEnabled = onToggleAutoEq,
                        onSelectPreset = onAutoEqPreset,
                        onUpdateBandOffset = onUpdateAutoEqBandOffset,
                        onUpdateParams = onUpdateAutoEqParams
                    )
                    DspRackTab.STATIC_EQ -> StaticEqControlPanel(
                        state = staticEqState,
                        isCompactMode = isCompactMode,
                        forceExpandAll = forceExpandAll,
                        primaryAccent = primaryAccent,
                        onToggleEnabled = onToggleStaticEq,
                        onSelectPreset = onStaticEqPreset,
                        onUpdateBand = onUpdateStaticEqBand
                    )
                    DspRackTab.LIBRARY -> LibraryContentList(
                        tracks = tracks,
                        currentTrack = currentTrack,
                        isPlaying = isPlaying,
                        displaySize = displaySize,
                        primaryAccent = primaryAccent,
                        onPickFilesClick = onPickFilesClick,
                        onPickFolderClick = onPickFolderClick,
                        onScanMediaStoreClick = onScanMediaStoreClick,
                        onPlayTrack = onPlayTrack,
                        hiddenTrackIds = hiddenTrackIds,
                        onToggleTrackVisibility = onToggleTrackVisibility
                    )
                }

                // Keep advanced tone controls available in Minimal without adding more main tabs.
                if (isCompactMode && activeTab == DspRackTab.LOUDNESS) {
                    var showMoreSoundOptions by remember(displaySize) { mutableStateOf(false) }
                    var showAutoEqOptions by remember(displaySize) { mutableStateOf(false) }
                    var showToneEqOptions by remember(displaySize) { mutableStateOf(false) }

                    HorizontalDivider(color = StudioBorderSubtle)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showMoreSoundOptions = !showMoreSoundOptions }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "MORE SOUND OPTIONS",
                                color = primaryAccent,
                                fontFamily = SpaceGroteskFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            )
                            Text(
                                text = "Auto EQ and tone adjustment",
                                color = StudioTextMuted,
                                fontFamily = PlusJakartaFontFamily,
                                fontSize = 10.sp
                            )
                        }
                        Icon(
                            imageVector = if (showMoreSoundOptions) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = if (showMoreSoundOptions) "Hide sound options" else "Show sound options",
                            tint = primaryAccent
                        )
                    }

                    AnimatedVisibility(visible = showMoreSoundOptions) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CompactSoundOptionToggle(
                                title = "AUTO EQ",
                                expanded = showAutoEqOptions,
                                onClick = { showAutoEqOptions = !showAutoEqOptions }
                            )
                            AnimatedVisibility(visible = showAutoEqOptions) {
                                AutoEqControlPanel(
                                    state = autoEqState,
                                    meteringFlow = meteringFlow,
                                    isCompactMode = true,
                                    forceExpandAll = alwaysExpandExpert,
                                    primaryAccent = primaryAccent,
                                    onToggleEnabled = onToggleAutoEq,
                                    onSelectPreset = onAutoEqPreset,
                                    onUpdateBandOffset = onUpdateAutoEqBandOffset,
                                    onUpdateParams = onUpdateAutoEqParams
                                )
                            }

                            CompactSoundOptionToggle(
                                title = "TONE EQ",
                                expanded = showToneEqOptions,
                                onClick = { showToneEqOptions = !showToneEqOptions }
                            )
                            AnimatedVisibility(visible = showToneEqOptions) {
                                StaticEqControlPanel(
                                    state = staticEqState,
                                    isCompactMode = true,
                                    forceExpandAll = alwaysExpandExpert,
                                    primaryAccent = primaryAccent,
                                    onToggleEnabled = onToggleStaticEq,
                                    onSelectPreset = onStaticEqPreset,
                                    onUpdateBand = onUpdateStaticEqBand
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactSoundOptionToggle(
    title: String,
    expanded: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(StudioSurfaceElevated)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = StudioTextPrimary,
            fontFamily = SpaceGroteskFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp
        )
        Icon(
            imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = if (expanded) "Hide $title" else "Show $title",
            tint = StudioTextSecondary
        )
    }
}

/**
 * Standalone Audio & DJ-Set Crate Module (`TRACK_LIBRARY`) so the user can place
 * the track crate independently anywhere on the screen via drag & drop.
 */
@Composable
fun StandaloneLibraryModule(
    tracks: List<AudioTrackItem>,
    currentTrack: AudioTrackItem?,
    isPlaying: Boolean = false,
    displaySize: UiModuleSize,
    primaryAccent: Color,
    onPickFilesClick: () -> Unit,
    onPickFolderClick: () -> Unit,
    onScanMediaStoreClick: () -> Unit,
    onPlayTrack: (AudioTrackItem) -> Unit,
    hiddenTrackIds: Set<String> = emptySet(),
    onToggleTrackVisibility: (AudioTrackItem) -> Unit = {},
    modifier: Modifier = Modifier
) {
    Surface(
        color = StudioCardAnthracite,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(16.dp))
            .testTag("standalone_library_module")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "DJ CRATE & LOCAL SETS (${tracks.size})",
                    color = primaryAccent,
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
                Text(
                    text = "AUTO-RESUME MEMORY",
                    color = StudioTextMuted,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.sp
                )
            }

            LibraryContentList(
                tracks = tracks,
                currentTrack = currentTrack,
                isPlaying = isPlaying,
                displaySize = displaySize,
                primaryAccent = primaryAccent,
                onPickFilesClick = onPickFilesClick,
                onPickFolderClick = onPickFolderClick,
                onScanMediaStoreClick = onScanMediaStoreClick,
                onPlayTrack = onPlayTrack,
                hiddenTrackIds = hiddenTrackIds,
                onToggleTrackVisibility = onToggleTrackVisibility
            )
        }
    }
}

@Composable
private fun LoudnessControlPanel(
    state: DynamicsState,
    isCompactMode: Boolean,
    forceExpandAll: Boolean,
    primaryAccent: Color,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectPreset: (String) -> Unit,
    onUpdate: (
        preGainDb: Float,
        agcEnabled: Boolean,
        targetLoudnessDb: Float,
        maxBoostDb: Float,
        maxCutDb: Float,
        rmsWindowSeconds: Float,
        attackTimeMs: Float,
        releaseTimeMs: Float,
        freezeThresholdDb: Float,
        sidechainHpFreqHz: Float,
        limiterEnabled: Boolean,
        ceilingDb: Float,
        softKneeWidthDb: Float,
        limiterLookaheadMs: Float,
        limiterReleaseMs: Float
    ) -> Unit
) {
    var showExpert by remember { mutableStateOf(false) }
    val expertOpen = forceExpandAll || showExpert

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PresetAndBypassHeader(
            stageTitle = "AUTOMATIC LEVEL CONTROL",
            enabled = state.enabled,
            activePreset = state.presetName,
            presets = DspPreferencesRepository.DYNAMICS_PRESETS,
            primaryAccent = primaryAccent,
            onToggleEnabled = onToggleEnabled,
            onSelectPreset = onSelectPreset,
            switchTestTag = "dynamics_bypass_switch",
            displayPresetLabel = { preset ->
                when (preset) {
                    DynamicsState.PRESET_SET_AND_FORGET -> "Recommended"
                    DynamicsState.PRESET_MAX_HARDWARE_BOOST -> "More volume"
                    DynamicsState.PRESET_TRANSPARENT_MASTERING -> "Gentler"
                    DynamicsState.PRESET_CUSTOM -> "Custom"
                    else -> preset
                }
            }
        )

        Text(
            text = when (state.presetName) {
                DynamicsState.PRESET_SET_AND_FORGET -> "Balances differences between tracks. A good starting point for everyday listening."
                DynamicsState.PRESET_MAX_HARDWARE_BOOST -> "Pushes playback louder and can make the limiter work harder."
                DynamicsState.PRESET_TRANSPARENT_MASTERING -> "Makes gentler level changes and preserves more of the original dynamics."
                else -> "Your own settings. Change one control at a time and listen to the result."
            },
            color = StudioTextMuted,
            fontFamily = PlusJakartaFontFamily,
            fontSize = 10.sp
        )

        // Primary control: the target level is the one setting most people need to adjust.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(StudioOledBlack)
                .border(1.dp, StudioBorderSubtle, RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DspSliderRow(
                label = "Target playback loudness",
                valueText = String.format(Locale.US, "%5.1f dBFS", state.targetLoudnessDb),
                description = "Sets the average level the app aims for. Higher is louder; lower leaves more peak headroom.",
                value = state.targetLoudnessDb,
                valueRange = -24.0f..-6.0f,
                accentColor = primaryAccent,
                onValueChange = {
                    onUpdate(
                        state.preGainDb, state.agcEnabled, it, state.maxBoostDb, state.maxCutDb,
                        state.rmsWindowSeconds, state.attackTimeMs, state.releaseTimeMs, state.freezeThresholdDb,
                        state.sidechainHpFreqHz, state.limiterEnabled, state.ceilingDb, state.softKneeWidthDb,
                        state.limiterLookaheadMs, state.limiterReleaseMs
                    )
                }
            )

            if (!isCompactMode) {
                DspSliderRow(
                    label = "Brickwall Limiter Ceiling",
                    valueText = String.format(Locale.US, "%5.2f dBFS", state.ceilingDb),
                    value = state.ceilingDb,
                    valueRange = -3.0f..-0.05f,
                    accentColor = StudioCyan,
                    onValueChange = {
                        onUpdate(
                            state.preGainDb, state.agcEnabled, state.targetLoudnessDb, state.maxBoostDb, state.maxCutDb,
                            state.rmsWindowSeconds, state.attackTimeMs, state.releaseTimeMs, state.freezeThresholdDb,
                            state.sidechainHpFreqHz, state.limiterEnabled, it, state.softKneeWidthDb,
                            state.limiterLookaheadMs, state.limiterReleaseMs
                        )
                    }
                )
            }
        }

        // Progressive Disclosure Button for Standard/Compact mode
        if (!forceExpandAll) {
            ExpertAccordionButton(
                expanded = showExpert,
                label = if (showExpert) "Hide advanced controls" else "Advanced controls",
                primaryAccent = primaryAccent,
                onClick = { showExpert = !showExpert }
            )
        }

        AnimatedVisibility(visible = expertOpen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(StudioOledBlack)
                    .border(1.dp, StudioBorderSubtle, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "ADVANCED LEVEL CONTROL",
                    color = primaryAccent,
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )
                Text(
                    text = "These settings affect how quickly and how strongly the automatic leveler reacts. Most people can leave them unchanged.",
                    color = StudioTextMuted,
                    fontFamily = PlusJakartaFontFamily,
                    fontSize = 10.sp
                )
                DspSliderRow(
                    label = "Input trim before automatic level control",
                    valueText = String.format(Locale.US, "%+5.1f dB", state.preGainDb),
                    value = state.preGainDb,
                    valueRange = 0.0f..18.0f,
                    accentColor = StudioAmber,
                    onValueChange = {
                        onUpdate(
                            it, state.agcEnabled, state.targetLoudnessDb, state.maxBoostDb, state.maxCutDb,
                            state.rmsWindowSeconds, state.attackTimeMs, state.releaseTimeMs, state.freezeThresholdDb,
                            state.sidechainHpFreqHz, state.limiterEnabled, state.ceilingDb, state.softKneeWidthDb,
                            state.limiterLookaheadMs, state.limiterReleaseMs
                        )
                    }
                )
                HorizontalDivider(color = StudioBorderSubtle)
                Text(
                    text = "AGC RANGE & DJ BREAK PROTECTION",
                    color = primaryAccent,
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )

                DspSliderRow(
                    label = "Maximum automatic boost",
                    valueText = String.format(Locale.US, "%+5.1f dB", state.maxBoostDb),
                    value = state.maxBoostDb,
                    valueRange = 0.0f..18.0f,
                    accentColor = StudioAmber,
                    onValueChange = {
                        onUpdate(
                            state.preGainDb, state.agcEnabled, state.targetLoudnessDb, it, state.maxCutDb,
                            state.rmsWindowSeconds, state.attackTimeMs, state.releaseTimeMs, state.freezeThresholdDb,
                            state.sidechainHpFreqHz, state.limiterEnabled, state.ceilingDb, state.softKneeWidthDb,
                            state.limiterLookaheadMs, state.limiterReleaseMs
                        )
                    }
                )

                DspSliderRow(
                    label = "Maximum automatic reduction",
                    valueText = String.format(Locale.US, "%5.1f dB", state.maxCutDb),
                    value = state.maxCutDb,
                    valueRange = -12.0f..0.0f,
                    accentColor = StudioCyan,
                    onValueChange = {
                        onUpdate(
                            state.preGainDb, state.agcEnabled, state.targetLoudnessDb, state.maxBoostDb, it,
                            state.rmsWindowSeconds, state.attackTimeMs, state.releaseTimeMs, state.freezeThresholdDb,
                            state.sidechainHpFreqHz, state.limiterEnabled, state.ceilingDb, state.softKneeWidthDb,
                            state.limiterLookaheadMs, state.limiterReleaseMs
                        )
                    }
                )

                DspSliderRow(
                    label = "Treat very quiet sections as breaks",
                    valueText = String.format(Locale.US, "%5.1f dBFS", state.freezeThresholdDb),
                    value = state.freezeThresholdDb,
                    valueRange = -60.0f..-20.0f,
                    accentColor = StudioAmber,
                    onValueChange = {
                        onUpdate(
                            state.preGainDb, state.agcEnabled, state.targetLoudnessDb, state.maxBoostDb, state.maxCutDb,
                            state.rmsWindowSeconds, state.attackTimeMs, state.releaseTimeMs, it,
                            state.sidechainHpFreqHz, state.limiterEnabled, state.ceilingDb, state.softKneeWidthDb,
                            state.limiterLookaheadMs, state.limiterReleaseMs
                        )
                    }
                )

                DspSliderRow(
                    label = "Low-frequency filtering for level detection",
                    valueText = String.format(Locale.US, "%4.0f Hz", state.sidechainHpFreqHz),
                    value = state.sidechainHpFreqHz,
                    valueRange = 20.0f..180.0f,
                    accentColor = primaryAccent,
                    onValueChange = {
                        onUpdate(
                            state.preGainDb, state.agcEnabled, state.targetLoudnessDb, state.maxBoostDb, state.maxCutDb,
                            state.rmsWindowSeconds, state.attackTimeMs, state.releaseTimeMs, state.freezeThresholdDb,
                            it, state.limiterEnabled, state.ceilingDb, state.softKneeWidthDb,
                            state.limiterLookaheadMs, state.limiterReleaseMs
                        )
                    }
                )

                DspSliderRow(
                    label = "Loudness averaging time",
                    valueText = String.format(Locale.US, "%4.1f s", state.rmsWindowSeconds),
                    value = state.rmsWindowSeconds,
                    valueRange = 1.0f..12.0f,
                    accentColor = primaryAccent,
                    onValueChange = {
                        onUpdate(
                            state.preGainDb, state.agcEnabled, state.targetLoudnessDb, state.maxBoostDb, state.maxCutDb,
                            it, state.attackTimeMs, state.releaseTimeMs, state.freezeThresholdDb,
                            state.sidechainHpFreqHz, state.limiterEnabled, state.ceilingDb, state.softKneeWidthDb,
                            state.limiterLookaheadMs, state.limiterReleaseMs
                        )
                    }
                )

                DspSliderRow(
                    label = "How quickly the leveler turns volume down",
                    valueText = String.format(Locale.US, "%4.0f ms", state.attackTimeMs),
                    value = state.attackTimeMs,
                    valueRange = 50.0f..2000.0f,
                    accentColor = primaryAccent,
                    onValueChange = {
                        onUpdate(
                            state.preGainDb, state.agcEnabled, state.targetLoudnessDb, state.maxBoostDb, state.maxCutDb,
                            state.rmsWindowSeconds, it, state.releaseTimeMs, state.freezeThresholdDb,
                            state.sidechainHpFreqHz, state.limiterEnabled, state.ceilingDb, state.softKneeWidthDb,
                            state.limiterLookaheadMs, state.limiterReleaseMs
                        )
                    }
                )

                DspSliderRow(
                    label = "How quickly the leveler restores volume",
                    valueText = String.format(Locale.US, "%4.0f ms", state.releaseTimeMs),
                    value = state.releaseTimeMs,
                    valueRange = 500.0f..8000.0f,
                    accentColor = primaryAccent,
                    onValueChange = {
                        onUpdate(
                            state.preGainDb, state.agcEnabled, state.targetLoudnessDb, state.maxBoostDb, state.maxCutDb,
                            state.rmsWindowSeconds, state.attackTimeMs, it, state.freezeThresholdDb,
                            state.sidechainHpFreqHz, state.limiterEnabled, state.ceilingDb, state.softKneeWidthDb,
                            state.limiterLookaheadMs, state.limiterReleaseMs
                        )
                    }
                )

                HorizontalDivider(color = StudioBorderSubtle)

                Text(
                    text = "LOOKAHEAD LIMITER & TANH SATURATION",
                    color = StudioAmber,
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )

                DspSliderRow(
                    label = "Tanh Soft-Knee Width",
                    valueText = String.format(Locale.US, "%4.1f dB", state.softKneeWidthDb),
                    value = state.softKneeWidthDb,
                    valueRange = 0.0f..6.0f,
                    accentColor = StudioAmber,
                    onValueChange = {
                        onUpdate(
                            state.preGainDb, state.agcEnabled, state.targetLoudnessDb, state.maxBoostDb, state.maxCutDb,
                            state.rmsWindowSeconds, state.attackTimeMs, state.releaseTimeMs, state.freezeThresholdDb,
                            state.sidechainHpFreqHz, state.limiterEnabled, state.ceilingDb, it,
                            state.limiterLookaheadMs, state.limiterReleaseMs
                        )
                    }
                )

                DspSliderRow(
                    label = "Limiter Lookahead Buffer",
                    valueText = String.format(Locale.US, "%4.1f ms", state.limiterLookaheadMs),
                    value = state.limiterLookaheadMs,
                    valueRange = 0.5f..5.0f,
                    accentColor = primaryAccent,
                    onValueChange = {
                        onUpdate(
                            state.preGainDb, state.agcEnabled, state.targetLoudnessDb, state.maxBoostDb, state.maxCutDb,
                            state.rmsWindowSeconds, state.attackTimeMs, state.releaseTimeMs, state.freezeThresholdDb,
                            state.sidechainHpFreqHz, state.limiterEnabled, state.ceilingDb, state.softKneeWidthDb,
                            it, state.limiterReleaseMs
                        )
                    }
                )

                DspSliderRow(
                    label = "Limiter Release Time",
                    valueText = String.format(Locale.US, "%4.0f ms", state.limiterReleaseMs),
                    value = state.limiterReleaseMs,
                    valueRange = 10.0f..500.0f,
                    accentColor = primaryAccent,
                    onValueChange = {
                        onUpdate(
                            state.preGainDb, state.agcEnabled, state.targetLoudnessDb, state.maxBoostDb, state.maxCutDb,
                            state.rmsWindowSeconds, state.attackTimeMs, state.releaseTimeMs, state.freezeThresholdDb,
                            state.sidechainHpFreqHz, state.limiterEnabled, state.ceilingDb, state.softKneeWidthDb,
                            state.limiterLookaheadMs, it
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun AutoEqControlPanel(
    state: AutoEqState,
    meteringFlow: kotlinx.coroutines.flow.StateFlow<MeteringData>,
    isCompactMode: Boolean,
    forceExpandAll: Boolean,
    primaryAccent: Color,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectPreset: (String) -> Unit,
    onUpdateBandOffset: (Int, Float) -> Unit,
    onUpdateParams: (
        maxDynamicBoostDb: Float,
        maxDynamicCutDb: Float,
        spectralTiltDb: Float,
        reactivitySpeedMs: Float,
        bandFreezeDropDb: Float
    ) -> Unit
) {
    var showExpert by remember { mutableStateOf(false) }
    val expertOpen = forceExpandAll || showExpert

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PresetAndBypassHeader(
            stageTitle = "5-BAND DYNAMIC SPECTRAL BALANCER",
            enabled = state.enabled,
            activePreset = state.presetName,
            presets = DspPreferencesRepository.AUTO_EQ_PRESETS,
            primaryAccent = primaryAccent,
            onToggleEnabled = onToggleEnabled,
            onSelectPreset = onSelectPreset,
            switchTestTag = "autoeq_bypass_switch"
        )

        // Live 5-Band Dynamic Delta Readout Bar (collects meteringFlow locally so sliders don't recompose)
        AutoEqLiveDeltaBar(
            meteringFlow = meteringFlow,
            primaryAccent = primaryAccent
        )

        // Essential Macro Controls (Spectral Tilt + Reactivity)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(StudioOledBlack)
                .border(1.dp, StudioBorderSubtle, RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DspSliderRow(
                label = "Spectral Tilt (Warm Sub <-> Bright Air)",
                valueText = String.format(Locale.US, "%+4.1f dB", state.spectralTiltDb),
                value = state.spectralTiltDb,
                valueRange = -4.0f..4.0f,
                accentColor = primaryAccent,
                onValueChange = {
                    onUpdateParams(state.maxDynamicBoostDb, state.maxDynamicCutDb, it, state.reactivitySpeedMs, state.bandFreezeDropDb)
                }
            )

            if (!isCompactMode) {
                DspSliderRow(
                    label = "Max Dynamic Cut (De-Boom)",
                    valueText = String.format(Locale.US, "%5.1f dB", state.maxDynamicCutDb),
                    value = state.maxDynamicCutDb,
                    valueRange = -10.0f..0.0f,
                    accentColor = StudioCyan,
                    onValueChange = {
                        onUpdateParams(state.maxDynamicBoostDb, it, state.spectralTiltDb, state.reactivitySpeedMs, state.bandFreezeDropDb)
                    }
                )

                DspSliderRow(
                    label = "Max Dynamic Boost",
                    valueText = String.format(Locale.US, "%+4.1f dB", state.maxDynamicBoostDb),
                    value = state.maxDynamicBoostDb,
                    valueRange = 0.0f..8.0f,
                    accentColor = StudioAmber,
                    onValueChange = {
                        onUpdateParams(it, state.maxDynamicCutDb, state.spectralTiltDb, state.reactivitySpeedMs, state.bandFreezeDropDb)
                    }
                )
            }
        }

        if (!forceExpandAll) {
            ExpertAccordionButton(
                expanded = showExpert,
                label = if (showExpert) "Hide 5-Band Target Curve & DJ-Freeze Sliders" else "Show 5-Band Target Curve & DJ-Freeze Sliders",
                primaryAccent = primaryAccent,
                onClick = { showExpert = !showExpert }
            )
        }

        AnimatedVisibility(visible = expertOpen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(StudioOledBlack)
                    .border(1.dp, StudioBorderSubtle, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "5-BAND REFERENCE TARGET OFFSETS",
                    color = primaryAccent,
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )

                AutoEqState.ANCHOR_LABELS.forEachIndexed { idx, label ->
                    val offset = state.targetBandOffsetsDb.getOrElse(idx) { 0f }
                    DspSliderRow(
                        label = "Target · $label",
                        valueText = String.format(Locale.US, "%+4.1f dB", offset),
                        value = offset,
                        valueRange = -8.0f..8.0f,
                        accentColor = primaryAccent,
                        onValueChange = { onUpdateBandOffset(idx, it) }
                    )
                }

                HorizontalDivider(color = StudioBorderSubtle)

                DspSliderRow(
                    label = "Reactivity Speed",
                    valueText = String.format(Locale.US, "%4.0f ms", state.reactivitySpeedMs),
                    value = state.reactivitySpeedMs,
                    valueRange = 200.0f..5000.0f,
                    accentColor = primaryAccent,
                    onValueChange = {
                        onUpdateParams(state.maxDynamicBoostDb, state.maxDynamicCutDb, state.spectralTiltDb, it, state.bandFreezeDropDb)
                    }
                )

                DspSliderRow(
                    label = "DJ-Cut Freeze Drop Threshold",
                    valueText = String.format(Locale.US, "%5.1f dB", state.bandFreezeDropDb),
                    value = state.bandFreezeDropDb,
                    valueRange = -24.0f..-8.0f,
                    accentColor = StudioAmber,
                    onValueChange = {
                        onUpdateParams(state.maxDynamicBoostDb, state.maxDynamicCutDb, state.spectralTiltDb, state.reactivitySpeedMs, it)
                    }
                )
            }
        }
    }
}

@Composable
private fun AutoEqLiveDeltaBar(
    meteringFlow: kotlinx.coroutines.flow.StateFlow<MeteringData>,
    primaryAccent: Color
) {
    val metering by meteringFlow.collectAsStateWithLifecycle()
    val liveDynamicGainsDb = metering.dynamicEqGainsDb
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(StudioOledBlack)
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        val shortFreqs = listOf("32Hz SUB", "75Hz KICK", "250Hz BODY", "1.2kHz MID", "10kHz AIR")
        for (i in 0 until 5) {
            val delta = liveDynamicGainsDb.getOrElse(i) { 0f }
            val c = when {
                delta > 0.15f -> StudioAmber
                delta < -0.15f -> StudioCyan
                else -> primaryAccent
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = shortFreqs[i],
                    color = StudioTextSecondary,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 9.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = String.format(Locale.US, "%+4.1fdB", delta),
                    color = c,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun StaticEqControlPanel(
    state: StaticEqState,
    isCompactMode: Boolean,
    forceExpandAll: Boolean,
    primaryAccent: Color,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectPreset: (String) -> Unit,
    onUpdateBand: (Int, Float?, Float?, Float?) -> Unit
) {
    var selectedBandIndex by remember { mutableIntStateOf(0) }
    var showAllParametric by remember { mutableStateOf(false) }
    val showFullList = forceExpandAll || showAllParametric

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PresetAndBypassHeader(
            stageTitle = "5-BAND PARAMETRIC HARDWARE EQ",
            enabled = state.enabled,
            activePreset = state.presetName,
            presets = DspPreferencesRepository.STATIC_EQ_PRESETS,
            primaryAccent = primaryAccent,
            onToggleEnabled = onToggleEnabled,
            onSelectPreset = onSelectPreset,
            switchTestTag = "staticeq_bypass_switch"
        )

        if (!showFullList) {
            // Clean Band Selector Pills + Focused Band Card (Zero visual clutter!)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val shortNames = listOf("32Hz", "75Hz", "250Hz", "1.2k", "10k")
                state.bands.forEachIndexed { idx, band ->
                    val isSelected = idx == selectedBandIndex
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) primaryAccent.copy(alpha = 0.18f) else StudioOledBlack)
                            .border(
                                1.dp,
                                if (isSelected) primaryAccent else StudioBorderSubtle,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { selectedBandIndex = idx }
                            .padding(vertical = 8.dp)
                    ) {
                        Text(
                            text = shortNames.getOrElse(idx) { "B${idx + 1}" },
                            color = if (isSelected) primaryAccent else StudioTextSecondary,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = String.format(Locale.US, "%+.1fdB", band.gainDb),
                            color = if (band.gainDb >= 0f) StudioAmber else StudioCyan,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            val activeBand = state.bands.getOrNull(selectedBandIndex) ?: state.bands.first()
            ParametricBandCard(
                band = activeBand,
                showFreqAndQ = !isCompactMode,
                primaryAccent = primaryAccent,
                onUpdateBand = onUpdateBand
            )

            ExpertAccordionButton(
                expanded = showAllParametric,
                label = "Expand All 5 Parametric Bands Simultaneously",
                primaryAccent = primaryAccent,
                onClick = { showAllParametric = true }
            )
        } else {
            if (!forceExpandAll) {
                ExpertAccordionButton(
                    expanded = true,
                    label = "Switch to Single-Band Focused View",
                    primaryAccent = primaryAccent,
                    onClick = { showAllParametric = false }
                )
            }
            state.bands.forEach { band ->
                ParametricBandCard(
                    band = band,
                    showFreqAndQ = true,
                    primaryAccent = primaryAccent,
                    onUpdateBand = onUpdateBand
                )
            }
        }
    }
}

@Composable
private fun ParametricBandCard(
    band: com.example.dsp.ParametricBand,
    showFreqAndQ: Boolean,
    primaryAccent: Color,
    onUpdateBand: (Int, Float?, Float?, Float?) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(StudioOledBlack)
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${band.label} [${band.filterType.name}]",
                color = primaryAccent,
                fontFamily = SpaceGroteskFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp
            )
            Text(
                text = String.format(
                    Locale.US,
                    "%.0fHz · %+.1fdB · Q %.2f",
                    band.frequencyHz,
                    band.gainDb,
                    band.qFactor
                ),
                color = StudioTextPrimary,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp
            )
        }

        DspSliderRow(
            label = "Band Gain",
            valueText = String.format(Locale.US, "%+5.1f dB", band.gainDb),
            value = band.gainDb,
            valueRange = -12.0f..12.0f,
            accentColor = if (band.gainDb >= 0f) StudioAmber else StudioCyan,
            onValueChange = { onUpdateBand(band.index, null, it, null) }
        )

        if (showFreqAndQ) {
            DspSliderRow(
                label = "Center Frequency",
                valueText = String.format(Locale.US, "%5.0f Hz", band.frequencyHz),
                value = band.frequencyHz,
                valueRange = band.minFreqHz..band.maxFreqHz,
                accentColor = primaryAccent,
                onValueChange = { onUpdateBand(band.index, it, null, null) }
            )

            DspSliderRow(
                label = "Q-Factor (Bandwidth)",
                valueText = String.format(Locale.US, "%5.2f", band.qFactor),
                value = band.qFactor,
                valueRange = 0.4f..4.0f,
                accentColor = primaryAccent,
                onValueChange = { onUpdateBand(band.index, null, null, it) }
            )
        }
    }
}

@Composable
private fun LibraryContentList(
    tracks: List<AudioTrackItem>,
    currentTrack: AudioTrackItem?,
    isPlaying: Boolean = false,
    displaySize: UiModuleSize,
    primaryAccent: Color,
    onPickFilesClick: () -> Unit,
    onPickFolderClick: () -> Unit,
    onScanMediaStoreClick: () -> Unit,
    onPlayTrack: (AudioTrackItem) -> Unit,
    hiddenTrackIds: Set<String>,
    onToggleTrackVisibility: (AudioTrackItem) -> Unit
) {
    var showHiddenTracks by remember { mutableStateOf(false) }
    val visibleTracks = tracks.filter { showHiddenTracks || it.uriString !in hiddenTrackIds }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onPickFilesClick,
                colors = ButtonDefaults.buttonColors(containerColor = primaryAccent, contentColor = StudioOledBlack),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f).testTag("btn_pick_audio_files")
            ) {
                Icon(Icons.Filled.AudioFile, contentDescription = "Add Files", modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("FILES", fontFamily = SpaceGroteskFontFamily, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }
            Button(
                onClick = onPickFolderClick,
                colors = ButtonDefaults.buttonColors(containerColor = StudioSurfaceElevated, contentColor = primaryAccent),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f).testTag("btn_pick_folder")
            ) {
                Icon(Icons.Filled.FolderOpen, contentDescription = "Add Folder", modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("FOLDER", fontFamily = SpaceGroteskFontFamily, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }
            Button(
                onClick = onScanMediaStoreClick,
                colors = ButtonDefaults.buttonColors(containerColor = StudioSurfaceElevated, contentColor = StudioAmber),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f).testTag("btn_scan_mediastore")
            ) {
                Icon(Icons.Filled.LibraryMusic, contentDescription = "Scan Device", modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("SCAN", fontFamily = SpaceGroteskFontFamily, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = tracks.size.toString() + " audio tracks",
                color = StudioTextSecondary,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp
            )
            if (hiddenTrackIds.isNotEmpty()) {
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(7.dp)).background(StudioSurfaceElevated)
                        .clickable { showHiddenTracks = !showHiddenTracks }
                        .padding(horizontal = 8.dp, vertical = 5.dp).testTag("toggle_hidden_tracks"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = if (showHiddenTracks) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                        contentDescription = null, tint = primaryAccent, modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = (if (showHiddenTracks) "HIDE" else "SHOW") + " HIDDEN (" + hiddenTrackIds.size + ")",
                        color = primaryAccent, fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold, fontSize = 9.sp
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (visibleTracks.isEmpty()) {
                item(key = "empty-library") {
                    Text(
                        text = if (tracks.isEmpty()) "No audio tracks found. Allow audio access or select a folder." else "No visible tracks.",
                        color = StudioTextMuted, fontFamily = PlusJakartaFontFamily, fontSize = 12.sp,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            }
            items(items = visibleTracks, key = { it.uriString }) { track ->
                val isCurrent = track.uriString == currentTrack?.uriString
                val isHidden = track.uriString in hiddenTrackIds
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (isCurrent) StudioSurfaceElevated else StudioOledBlack)
                        .border(1.dp, if (isCurrent) primaryAccent else StudioBorderSubtle, RoundedCornerShape(12.dp))
                        .padding(start = 10.dp, end = 5.dp, top = 7.dp, bottom = 7.dp)
                        .testTag("track_item_" + track.id.hashCode()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !isHidden) { onPlayTrack(track) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Box(
                            modifier = Modifier.size(32.dp).clip(CircleShape)
                                .background(if (isCurrent) primaryAccent.copy(alpha = 0.2f) else StudioSurfaceElevated),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isCurrent && isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isCurrent && isPlaying) "Pause current track" else "Play track",
                                tint = if (isCurrent) primaryAccent else StudioTextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                color = if (isHidden) StudioTextMuted else if (isCurrent) primaryAccent else StudioTextPrimary,
                                fontFamily = SpaceGroteskFontFamily, fontWeight = FontWeight.Bold,
                                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = track.artistOrFolder, color = StudioTextSecondary,
                                fontFamily = PlusJakartaFontFamily, fontSize = 11.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = formatDurationHhMmSs(track.durationMs), color = StudioTextPrimary,
                            fontFamily = JetBrainsMonoFontFamily, fontSize = 10.sp, fontWeight = FontWeight.Bold
                        )
                        if (track.lastPositionMs > 1000L) {
                            Text(
                                text = "RESUME @ " + formatDurationHhMmSs(track.lastPositionMs),
                                color = StudioAmber, fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 8.sp, fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    IconButton(
                        onClick = { onToggleTrackVisibility(track) },
                        modifier = Modifier.size(34.dp).testTag("toggle_track_visibility_" + track.id.hashCode())
                    ) {
                        Icon(
                            imageVector = if (isHidden) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                            contentDescription = if (isHidden) "Show track" else "Hide track",
                            tint = if (isHidden) primaryAccent else StudioTextMuted,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpertAccordionButton(
    expanded: Boolean,
    label: String,
    primaryAccent: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(StudioSurfaceElevated)
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp)
            .testTag("btn_toggle_expert_sliders"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Tune,
                contentDescription = null,
                tint = primaryAccent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                color = StudioTextPrimary,
                fontFamily = PlusJakartaFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp
            )
        }
        Icon(
            imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = null,
            tint = primaryAccent,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun PresetAndBypassHeader(
    stageTitle: String,
    enabled: Boolean,
    activePreset: String,
    presets: List<String>,
    primaryAccent: Color,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectPreset: (String) -> Unit,
    switchTestTag: String,
    displayPresetLabel: (String) -> String = { it }
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stageTitle,
                color = if (enabled) primaryAccent else StudioTextMuted,
                fontFamily = SpaceGroteskFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (enabled) "ACTIVE" else "BYPASS",
                    color = if (enabled) primaryAccent else StudioCyan,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp
                )
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggleEnabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = StudioOledBlack,
                        checkedTrackColor = primaryAccent,
                        uncheckedThumbColor = StudioTextSecondary,
                        uncheckedTrackColor = StudioOledBlack
                    ),
                    modifier = Modifier.testTag(switchTestTag)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            presets.forEach { preset ->
                val selected = preset == activePreset
                FilterChip(
                    selected = selected,
                    onClick = { onSelectPreset(preset) },
                    label = {
                        Text(
                            text = displayPresetLabel(preset),
                            fontFamily = PlusJakartaFontFamily,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = primaryAccent.copy(alpha = 0.20f),
                        selectedLabelColor = primaryAccent,
                        containerColor = StudioOledBlack,
                        labelColor = StudioTextSecondary
                    )
                )
            }
        }
    }
}

@Composable
private fun DspSliderRow(
    label: String,
    valueText: String,
    description: String? = null,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accentColor: Color,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = StudioTextSecondary,
                fontFamily = PlusJakartaFontFamily,
                fontSize = 12.sp
            )
            Text(
                text = valueText,
                color = accentColor,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
        if (!description.isNullOrBlank()) {
            Text(
                text = description,
                color = StudioTextMuted,
                fontFamily = PlusJakartaFontFamily,
                fontSize = 10.sp
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = StudioSurfaceElevated
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
        )
    }
}

/**
 * Dedicated Settings & Workspace Customizer Modal (`WorkspaceSettingsDialog`).
 * Allows users to:
 * 1. Switch between "Super Minimal", "Balanced Studio", and "HiFi Nerd" complexity profiles.
 * 2. Show/Hide any of the 6 App Elements.
 * 3. Resize any App Element between Compact (S), Standard (M), and Expanded (L).
 * 4. Drag & Drop (or shift Up/Down) to customize the exact vertical order of App Elements.
 * 5. Customize Accent Theme, Expert Slider behavior, and DJ Set Auto-Resume.
 */
@Composable
fun WorkspaceSettingsDialog(
    workspaceState: UiWorkspaceState,
    primaryAccent: Color,
    onDismiss: () -> Unit,
    onSelectProfile: (UiWorkspaceProfile) -> Unit,
    onToggleModuleVisibility: (UiModuleId, Boolean) -> Unit,
    onSelectModuleSize: (UiModuleId, UiModuleSize) -> Unit,
    onMoveModule: (Int, Int) -> Unit,
    onUpdatePreferences: (
        accentTheme: StudioAccentTheme,
        alwaysExpandExpert: Boolean,
        autoResumeSets: Boolean,
        showFooter: Boolean
    ) -> Unit,
    onResetDefaults: () -> Unit,
    onExportLogs: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = StudioCardAnthracite,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .border(1.dp, StudioBorderHighlight, RoundedCornerShape(22.dp))
                .testTag("settings_menu_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "STUDIO WORKSPACE & SETTINGS",
                            color = primaryAccent,
                            fontFamily = SpaceGroteskFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp
                        )
                        Text(
                            text = "Customize layout from Super Minimal to HiFi Nerd",
                            color = StudioTextSecondary,
                            fontFamily = PlusJakartaFontFamily,
                            fontSize = 12.sp
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("btn_close_settings")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close Settings",
                            tint = StudioTextPrimary
                        )
                    }
                }

                // Section 1: Workspace Complexity Profiles (Super Minimal -> Balanced -> HiFi Nerd)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "1. QUICK WORKSPACE PROFILES",
                        color = StudioTextPrimary,
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )

                    val selectableProfiles = listOf(
                        UiWorkspaceProfile.SUPER_MINIMAL,
                        UiWorkspaceProfile.BALANCED_CLUB,
                        UiWorkspaceProfile.HIFI_NERD
                    )

                    selectableProfiles.forEach { profile ->
                        val isSelected = workspaceState.profile == profile
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) primaryAccent.copy(alpha = 0.16f) else StudioOledBlack)
                                .border(
                                    1.dp,
                                    if (isSelected) primaryAccent else StudioBorderSubtle,
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { onSelectProfile(profile) }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .testTag("profile_${profile.name.lowercase()}"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = profile.displayName.uppercase(Locale.US),
                                    color = if (isSelected) primaryAccent else StudioTextPrimary,
                                    fontFamily = SpaceGroteskFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = profile.tagline,
                                    color = StudioTextSecondary,
                                    fontFamily = PlusJakartaFontFamily,
                                    fontSize = 11.sp
                                )
                            }
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(primaryAccent)
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = "ACTIVE",
                                        color = StudioOledBlack,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = StudioBorderSubtle)

                // Section 2: Drag & Drop Module Order, Visibility & Size (S / M / L)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "2. APP ELEMENTS · DRAG & DROP / SIZE / VISIBILITY",
                                color = StudioTextPrimary,
                                fontFamily = SpaceGroteskFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            Text(
                                text = "Drag the handle or use arrows to reorder · Tap S / M / L to resize",
                                color = StudioTextSecondary,
                                fontFamily = PlusJakartaFontFamily,
                                fontSize = 11.sp
                            )
                        }
                    }

                    val modules = workspaceState.modules
                    val rowHeightPx = 140f

                    modules.forEachIndexed { index, mod ->
                        var dragOffsetY by remember(mod.id) { mutableFloatStateOf(0f) }
                        var isDragging by remember(mod.id) { mutableStateOf(false) }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .offset { IntOffset(0, dragOffsetY.roundToInt()) }
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isDragging) StudioSurfaceElevated else StudioOledBlack)
                                .border(
                                    1.dp,
                                    if (isDragging) primaryAccent else if (mod.visible) StudioBorderSubtle else StudioOledBlack,
                                    RoundedCornerShape(12.dp)
                                )
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                                .testTag("settings_module_row_${mod.id.name.lowercase()}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Drag Handle + Up/Down controls
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .pointerInput(mod.id, index, modules.size) {
                                        detectDragGestures(
                                            onDragStart = { isDragging = true },
                                            onDragEnd = {
                                                isDragging = false
                                                dragOffsetY = 0f
                                            },
                                            onDragCancel = {
                                                isDragging = false
                                                dragOffsetY = 0f
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragOffsetY += dragAmount.y
                                                if (dragOffsetY > rowHeightPx && index < modules.lastIndex) {
                                                    onMoveModule(index, index + 1)
                                                    dragOffsetY -= rowHeightPx
                                                } else if (dragOffsetY < -rowHeightPx && index > 0) {
                                                    onMoveModule(index, index - 1)
                                                    dragOffsetY += rowHeightPx
                                                }
                                            }
                                        )
                                    }
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.KeyboardArrowUp,
                                    contentDescription = "Move Up",
                                    tint = if (index > 0) StudioTextSecondary else StudioTextMuted.copy(alpha = 0.3f),
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clickable(enabled = index > 0) { onMoveModule(index, index - 1) }
                                )
                                Icon(
                                    imageVector = Icons.Filled.DragIndicator,
                                    contentDescription = "Drag to Reorder",
                                    tint = primaryAccent,
                                    modifier = Modifier.size(20.dp)
                                )
                                Icon(
                                    imageVector = Icons.Filled.KeyboardArrowDown,
                                    contentDescription = "Move Down",
                                    tint = if (index < modules.lastIndex) StudioTextSecondary else StudioTextMuted.copy(alpha = 0.3f),
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clickable(enabled = index < modules.lastIndex) { onMoveModule(index, index + 1) }
                                )
                            }

                            // Module Title & Subtitle
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = mod.id.title,
                                    color = if (mod.visible) StudioTextPrimary else StudioTextMuted,
                                    fontFamily = SpaceGroteskFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = mod.id.subtitle,
                                    color = StudioTextSecondary,
                                    fontFamily = PlusJakartaFontFamily,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            // 3-Size Segmented Picker (S / M / L)
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(StudioCardAnthracite)
                                    .border(1.dp, StudioBorderSubtle, RoundedCornerShape(8.dp))
                                    .padding(2.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                UiModuleSize.entries.forEach { sz ->
                                    val selectedSize = mod.size == sz
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (selectedSize) primaryAccent else Color.Transparent)
                                            .clickable { onSelectModuleSize(mod.id, sz) }
                                            .padding(horizontal = 8.dp, vertical = 5.dp)
                                            .testTag("size_${mod.id.name.lowercase()}_${sz.shortLabel.lowercase()}")
                                    ) {
                                        Text(
                                            text = sz.shortLabel,
                                            color = if (selectedSize) StudioOledBlack else StudioTextSecondary,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                            }

                            // Visibility Eye Toggle
                            IconButton(
                                onClick = { onToggleModuleVisibility(mod.id, !mod.visible) },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("vis_toggle_${mod.id.name.lowercase()}")
                            ) {
                                Icon(
                                    imageVector = if (mod.visible) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                                    contentDescription = if (mod.visible) "Hide Element" else "Show Element",
                                    tint = if (mod.visible) primaryAccent else StudioTextMuted
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = StudioBorderSubtle)

                // Section 3: Studio Visual & Playback Preferences
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "3. APPEARANCE & BEHAVIOR",
                        color = StudioTextPrimary,
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )

                    // Accent Theme Selector
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StudioAccentTheme.entries.forEach { theme ->
                            val selected = workspaceState.accentTheme == theme
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) primaryAccent.copy(alpha = 0.2f) else StudioOledBlack)
                                    .border(
                                        1.dp,
                                        if (selected) primaryAccent else StudioBorderSubtle,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable {
                                        onUpdatePreferences(
                                            theme,
                                            workspaceState.alwaysExpandExpertSliders,
                                            workspaceState.autoResumeDjSets,
                                            workspaceState.showDspChainFooter
                                        )
                                    }
                                    .padding(vertical = 8.dp, horizontal = 6.dp)
                            ) {
                                Text(
                                    text = theme.displayName,
                                    color = if (selected) primaryAccent else StudioTextSecondary,
                                    fontFamily = PlusJakartaFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 10.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    SettingsToggleRow(
                        title = "Always Unfold All Mastering Sliders",
                        subtitle = "Show all granular HiFi-Nerd sliders without collapsing",
                        checked = workspaceState.alwaysExpandExpertSliders,
                        primaryAccent = primaryAccent,
                        onCheckedChange = {
                            onUpdatePreferences(
                                workspaceState.accentTheme,
                                it,
                                workspaceState.autoResumeDjSets,
                                workspaceState.showDspChainFooter
                            )
                        }
                    )

                    SettingsToggleRow(
                        title = "Auto-Resume Long DJ Sets",
                        subtitle = "Automatically jump to last saved timestamp when loading a set",
                        checked = workspaceState.autoResumeDjSets,
                        primaryAccent = primaryAccent,
                        onCheckedChange = {
                            onUpdatePreferences(
                                workspaceState.accentTheme,
                                workspaceState.alwaysExpandExpertSliders,
                                it,
                                workspaceState.showDspChainFooter
                            )
                        }
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(
                        text = "DEVELOPER DIAGNOSTICS",
                        color = StudioTextSecondary,
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                    Text(
                        text = "Exportiert DSP-, Player- und Fehlerereignisse. Mediennamen und URIs werden ausgelassen.",
                        color = StudioTextMuted,
                        fontFamily = PlusJakartaFontFamily,
                        fontSize = 10.sp
                    )
                    Button(
                        onClick = onExportLogs,
                        colors = ButtonDefaults.buttonColors(containerColor = StudioSurfaceElevated, contentColor = primaryAccent),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("btn_export_diagnostic_log")
                    ) {
                        Icon(Icons.Filled.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("EXPORT LOG FILE", fontFamily = SpaceGroteskFontFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }

                // Reset & Done Footer Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onResetDefaults,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StudioSurfaceElevated,
                            contentColor = StudioAmber
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("RESET DEFAULTS", fontFamily = SpaceGroteskFontFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }

                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = primaryAccent,
                            contentColor = StudioOledBlack
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("btn_settings_done")
                    ) {
                        Text("APPLY & CLOSE", fontFamily = SpaceGroteskFontFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    primaryAccent: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(StudioOledBlack)
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = StudioTextPrimary,
                fontFamily = PlusJakartaFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp
            )
            Text(
                text = subtitle,
                color = StudioTextSecondary,
                fontFamily = PlusJakartaFontFamily,
                fontSize = 10.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = StudioOledBlack,
                checkedTrackColor = primaryAccent,
                uncheckedThumbColor = StudioTextSecondary,
                uncheckedTrackColor = StudioCardAnthracite
            )
        )
    }
}

fun formatDurationHhMmSs(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0L)) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
}
