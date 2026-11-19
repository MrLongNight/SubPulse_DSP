package com.example.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.dsp.StudioAccentTheme
import com.example.dsp.UiModuleConfig
import com.example.dsp.UiModuleId
import com.example.dsp.UiModuleSize
import com.example.dsp.UiWorkspaceProfile
import com.example.service.PlaybackService
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.PlusJakartaFontFamily
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.StudioBorderHighlight
import com.example.ui.theme.StudioBorderSubtle
import com.example.ui.theme.StudioCardAnthracite
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioOledBlack
import com.example.ui.theme.StudioPurple
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import android.view.KeyEvent
import com.example.service.DspEngineHolder
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private val viewModel: PlayerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            MyApplicationTheme {
                SubPulseDspStudioScreen(viewModel = viewModel)
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event == null || event.repeatCount == 0) {
            if (DspEngineHolder.dispatchMediaKeyEvent(keyCode)) {
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}

@Composable
fun SubPulseDspStudioScreen(
    viewModel: PlayerViewModel
) {
    val lifecycleOwner = LocalLifecycleOwner.current

    // Strict Sleep-Optimization: Pause FFT, metering flows & Canvas redraws on ON_STOP
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> viewModel.setUiVisible(true)
                Lifecycle.Event.ON_STOP -> viewModel.setUiVisible(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Notice: viewModel.meteringState is NOT collected here at the root screen!
    // It is passed as a StateFlow down to PrecisionMeterBar & SwitchableVisualizerArea so 45-fps
    // metering updates never cause LazyColumn or sliders/buttons to recompose.
    val visualizerMode by viewModel.visualizerMode.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val dynamicsState by viewModel.dynamicsState.collectAsStateWithLifecycle()
    val autoEqState by viewModel.autoEqState.collectAsStateWithLifecycle()
    val staticEqState by viewModel.staticEqState.collectAsStateWithLifecycle()
    val workspaceState by viewModel.workspaceState.collectAsStateWithLifecycle()
    val isLayoutEditMode by viewModel.isLayoutEditMode.collectAsStateWithLifecycle()
    val isSettingsOpen by viewModel.isSettingsOpen.collectAsStateWithLifecycle()
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val currentTrack by viewModel.currentTrack.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val currentPositionMs by viewModel.currentPositionMs.collectAsStateWithLifecycle()
    val durationMs by viewModel.durationMs.collectAsStateWithLifecycle()
    val isUiActive by viewModel.isUiActive.collectAsStateWithLifecycle()

    val primaryAccent = when (workspaceState.accentTheme) {
        StudioAccentTheme.CYBER_CYAN -> StudioCyan
        StudioAccentTheme.ANALOG_AMBER -> StudioPurple
        StudioAccentTheme.PURE_MONOCHROME -> StudioTextPrimary
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        viewModel.onAudioFilesPicked(uris)
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.onFolderTreePicked(treeUri)
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.scanDeviceMediaStoreAudio()
        }
    }

    val triggerPickFiles = { filePickerLauncher.launch(arrayOf("audio/*")) }
    val triggerPickFolder = { folderPickerLauncher.launch(null) }
    val triggerScanMedia = {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        audioPermissionLauncher.launch(permission)
    }

    if (isSettingsOpen) {
        WorkspaceSettingsDialog(
            workspaceState = workspaceState,
            primaryAccent = primaryAccent,
            onDismiss = { viewModel.setSettingsOpen(false) },
            onSelectProfile = { viewModel.applyWorkspaceProfile(it) },
            onToggleModuleVisibility = { id, vis -> viewModel.setModuleVisibility(id, vis) },
            onSelectModuleSize = { id, sz -> viewModel.setModuleSize(id, sz) },
            onMoveModule = { from, to -> viewModel.moveModule(from, to) },
            onUpdatePreferences = { theme, expand, resume, footer ->
                viewModel.updateWorkspacePreferences(theme, expand, resume, footer)
            },
            onResetDefaults = { viewModel.resetWorkspaceAndDspDefaults() }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        StudioOledBlack,
                        Color(0xFF0B0D16),
                        StudioOledBlack
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            StudioTopHeaderBar(
                activeProfile = workspaceState.profile,
                isLayoutEditMode = isLayoutEditMode,
                primaryAccent = primaryAccent,
                onSelectProfile = { viewModel.applyWorkspaceProfile(it) },
                onToggleEditMode = { viewModel.toggleLayoutEditMode() },
                onOpenSettings = { viewModel.setSettingsOpen(true) }
            )

            AnimatedVisibility(visible = isLayoutEditMode) {
                LiveEditModeToolbar(
                    allModules = workspaceState.modules,
                    primaryAccent = primaryAccent,
                    onRestoreModule = { viewModel.setModuleVisibility(it, true) },
                    onSelectProfile = { viewModel.applyWorkspaceProfile(it) }
                )
            }

            val visibleModules = remember(workspaceState.modules) {
                workspaceState.modules.filter { it.visible }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("modular_workspace_list"),
                contentPadding = PaddingValues(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(
                    items = visibleModules,
                    key = { _, item -> item.id.name }
                ) { _, moduleConfig ->
                    val globalIndex = workspaceState.modules.indexOfFirst { it.id == moduleConfig.id }

                    EditableWorkspaceModuleWrapper(
                        moduleConfig = moduleConfig,
                        isEditMode = isLayoutEditMode,
                        canMoveUp = globalIndex > 0,
                        canMoveDown = globalIndex in 0 until workspaceState.modules.lastIndex,
                        primaryAccent = primaryAccent,
                        onMoveUp = { viewModel.moveVisibleModule(moduleConfig.id, -1) },
                        onMoveDown = { viewModel.moveVisibleModule(moduleConfig.id, +1) },
                        onChangeSize = { sz -> viewModel.setModuleSize(moduleConfig.id, sz) },
                        onHideModule = { viewModel.setModuleVisibility(moduleConfig.id, false) }
                    ) {
                        when (moduleConfig.id) {
                            UiModuleId.PRECISION_METER -> PrecisionMeterBar(
                                meteringFlow = viewModel.meteringState,
                                displaySize = moduleConfig.size,
                                primaryAccent = primaryAccent
                            )

                            UiModuleId.VISUALIZER -> SwitchableVisualizerArea(
                                meteringFlow = viewModel.meteringState,
                                mode = visualizerMode,
                                isUiActive = isUiActive,
                                displaySize = moduleConfig.size,
                                primaryAccent = primaryAccent,
                                onModeCycle = { viewModel.setVisualizerMode(it) }
                            )

                            UiModuleId.QUICK_DSP_STRIP -> QuickDspChainStrip(
                                autoEqState = autoEqState,
                                staticEqState = staticEqState,
                                dynamicsState = dynamicsState,
                                displaySize = moduleConfig.size,
                                primaryAccent = primaryAccent,
                                onToggleAutoEq = { viewModel.toggleAutoEqEnabled(it) },
                                onToggleStaticEq = { viewModel.toggleStaticEqEnabled(it) },
                                onToggleDynamics = { viewModel.toggleDynamicsEnabled(it) },
                                onJumpToTab = { tab ->
                                    viewModel.selectTab(tab)
                                    viewModel.setModuleVisibility(UiModuleId.DSP_RACK, true)
                                }
                            )

                            UiModuleId.TRANSPORT_PLAYER -> DjTransportModule(
                                trackTitle = currentTrack?.title ?: "No Set Loaded",
                                trackSubtitle = currentTrack?.artistOrFolder ?: "Select a DJ set or built-in reference stem",
                                isPlaying = isPlaying,
                                currentPositionMs = currentPositionMs,
                                durationMs = durationMs,
                                displaySize = moduleConfig.size,
                                primaryAccent = primaryAccent,
                                onSeekTo = { viewModel.seekToPosition(it) },
                                onSeekRelative = { viewModel.seekRelative(it) },
                                onTogglePlayPause = { viewModel.togglePlayPause() },
                                onPreviousTrack = { viewModel.skipToPreviousTrack() },
                                onNextTrack = { viewModel.skipToNextTrack() }
                            )

                            UiModuleId.DSP_RACK -> DspRackSection(
                                selectedTab = selectedTab,
                                onSelectTab = { viewModel.selectTab(it) },
                                dynamicsState = dynamicsState,
                                autoEqState = autoEqState,
                                staticEqState = staticEqState,
                                meteringFlow = viewModel.meteringState,
                                tracks = tracks,
                                currentTrack = currentTrack,
                                isPlaying = isPlaying,
                                displaySize = moduleConfig.size,
                                alwaysExpandExpert = workspaceState.alwaysExpandExpertSliders,
                                primaryAccent = primaryAccent,
                                onToggleDynamics = { viewModel.toggleDynamicsEnabled(it) },
                                onDynamicsPreset = { viewModel.applyDynamicsPreset(it) },
                                onUpdateDynamics = { pre, agc, target, maxB, maxC, win, att, rel, frz, scHp, lim, ceil, knee, look, limRel ->
                                    viewModel.updateDynamicsParameters(
                                        preGainDb = pre,
                                        agcEnabled = agc,
                                        targetLoudnessDb = target,
                                        maxBoostDb = maxB,
                                        maxCutDb = maxC,
                                        rmsWindowSeconds = win,
                                        attackTimeMs = att,
                                        releaseTimeMs = rel,
                                        freezeThresholdDb = frz,
                                        sidechainHpFreqHz = scHp,
                                        limiterEnabled = lim,
                                        ceilingDb = ceil,
                                        softKneeWidthDb = knee,
                                        limiterLookaheadMs = look,
                                        limiterReleaseMs = limRel
                                    )
                                },
                                onToggleAutoEq = { viewModel.toggleAutoEqEnabled(it) },
                                onAutoEqPreset = { viewModel.applyAutoEqPreset(it) },
                                onUpdateAutoEqBandOffset = { idx, db -> viewModel.updateAutoEqTargetBand(idx, db) },
                                onUpdateAutoEqParams = { maxB, maxC, tilt, speed, freezeDrop ->
                                    viewModel.updateAutoEqParameters(
                                        maxDynamicBoostDb = maxB,
                                        maxDynamicCutDb = maxC,
                                        spectralTiltDb = tilt,
                                        reactivitySpeedMs = speed,
                                        bandFreezeDropDb = freezeDrop
                                    )
                                },
                                onToggleStaticEq = { viewModel.toggleStaticEqEnabled(it) },
                                onStaticEqPreset = { viewModel.applyStaticEqPreset(it) },
                                onUpdateStaticEqBand = { idx, freq, gain, q ->
                                    viewModel.updateStaticEqBand(idx, freq, gain, q)
                                },
                                onPickFilesClick = triggerPickFiles,
                                onPickFolderClick = triggerPickFolder,
                                onScanMediaStoreClick = triggerScanMedia,
                                onPlayTrack = { viewModel.playTrack(it) }
                            )

                            UiModuleId.TRACK_LIBRARY -> StandaloneLibraryModule(
                                tracks = tracks,
                                currentTrack = currentTrack,
                                isPlaying = isPlaying,
                                displaySize = moduleConfig.size,
                                primaryAccent = primaryAccent,
                                onPickFilesClick = triggerPickFiles,
                                onPickFolderClick = triggerPickFolder,
                                onScanMediaStoreClick = triggerScanMedia,
                                onPlayTrack = { viewModel.playTrack(it) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioTopHeaderBar(
    activeProfile: UiWorkspaceProfile,
    isLayoutEditMode: Boolean,
    primaryAccent: Color,
    onSelectProfile: (UiWorkspaceProfile) -> Unit,
    onToggleEditMode: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(StudioPurple.copy(alpha = 0.18f))
                    .border(1.dp, StudioPurple.copy(alpha = 0.65f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.GraphicEq,
                    contentDescription = null,
                    tint = StudioPurple,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column {
                Text(
                    text = "SUBPULSE DSP",
                    color = StudioTextPrimary,
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
                val nextProfile = when (activeProfile) {
                    UiWorkspaceProfile.SUPER_MINIMAL -> UiWorkspaceProfile.BALANCED_CLUB
                    UiWorkspaceProfile.BALANCED_CLUB -> UiWorkspaceProfile.HIFI_NERD
                    UiWorkspaceProfile.HIFI_NERD -> UiWorkspaceProfile.SUPER_MINIMAL
                    UiWorkspaceProfile.CUSTOM -> UiWorkspaceProfile.BALANCED_CLUB
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(StudioSurfaceElevated)
                        .border(1.dp, StudioBorderSubtle, RoundedCornerShape(6.dp))
                        .clickable { onSelectProfile(nextProfile) }
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                        .testTag("btn_cycle_workspace_profile")
                ) {
                    Text(
                        text = "MODE: ${activeProfile.displayName.uppercase()}",
                        color = StudioPurple,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isLayoutEditMode) StudioPurple else StudioCardAnthracite)
                    .border(
                        1.dp,
                        if (isLayoutEditMode) StudioPurple else StudioBorderSubtle,
                        RoundedCornerShape(10.dp)
                    )
                    .clickable { onToggleEditMode() }
                    .padding(horizontal = 10.dp)
                    .testTag("btn_toggle_edit_layout"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = if (isLayoutEditMode) Icons.Filled.Check else Icons.Filled.DashboardCustomize,
                        contentDescription = "Customize Layout",
                        tint = if (isLayoutEditMode) StudioOledBlack else StudioPurple,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (isLayoutEditMode) "DONE" else "LAYOUT",
                        color = if (isLayoutEditMode) StudioOledBlack else StudioTextPrimary,
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                }
            }

            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(StudioCardAnthracite)
                    .border(1.dp, StudioBorderSubtle, RoundedCornerShape(10.dp))
                    .testTag("btn_open_settings")
            ) {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = "Open Settings Menu",
                    tint = StudioTextPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun LiveEditModeToolbar(
    allModules: List<UiModuleConfig>,
    primaryAccent: Color,
    onRestoreModule: (UiModuleId) -> Unit,
    onSelectProfile: (UiWorkspaceProfile) -> Unit
) {
    val hiddenModules = allModules.filter { !it.visible }

    Surface(
        color = StudioSurfaceElevated,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, StudioPurple, RoundedCornerShape(14.dp))
            .testTag("live_edit_mode_toolbar")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "DRAG & DROP LAYOUT EDITOR",
                    color = StudioPurple,
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
                Text(
                    text = "Drag handles · Resize S/M/L · Show/Hide",
                    color = StudioTextSecondary,
                    fontFamily = PlusJakartaFontFamily,
                    fontSize = 11.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    UiWorkspaceProfile.SUPER_MINIMAL,
                    UiWorkspaceProfile.BALANCED_CLUB,
                    UiWorkspaceProfile.HIFI_NERD
                ).forEach { preset ->
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(StudioOledBlack)
                            .border(1.dp, StudioBorderHighlight, RoundedCornerShape(8.dp))
                            .clickable { onSelectProfile(preset) }
                            .padding(vertical = 7.dp)
                    ) {
                        Text(
                            text = preset.displayName,
                            color = StudioTextPrimary,
                            fontFamily = SpaceGroteskFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            if (hiddenModules.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "HIDDEN ELEMENTS (TAP TO SHOW):",
                        color = StudioPurple,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        hiddenModules.forEach { hidden ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(StudioOledBlack)
                                    .border(1.dp, StudioPurple, RoundedCornerShape(8.dp))
                                    .clickable { onRestoreModule(hidden.id) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag("restore_module_${hidden.id.name.lowercase()}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = null,
                                    tint = StudioPurple,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = hidden.id.title,
                                    color = StudioTextPrimary,
                                    fontFamily = PlusJakartaFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp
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
private fun EditableWorkspaceModuleWrapper(
    moduleConfig: UiModuleConfig,
    isEditMode: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    primaryAccent: Color,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onChangeSize: (UiModuleSize) -> Unit,
    onHideModule: () -> Unit,
    content: @Composable () -> Unit
) {
    if (!isEditMode) {
        content()
        return
    }

    var dragOffsetY by remember(moduleConfig.id) { mutableFloatStateOf(0f) }
    var isDragging by remember(moduleConfig.id) { mutableStateOf(false) }
    val dragThresholdPx = 140f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .offset { IntOffset(0, dragOffsetY.roundToInt()) }
            .clip(RoundedCornerShape(18.dp))
            .background(StudioSurfaceElevated.copy(alpha = 0.45f))
            .border(
                width = if (isDragging) 2.dp else 1.dp,
                color = if (isDragging) StudioPurple else primaryAccent.copy(alpha = 0.7f),
                shape = RoundedCornerShape(18.dp)
            )
            .padding(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .weight(1f)
                    .pointerInput(moduleConfig.id, canMoveUp, canMoveDown) {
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
                                if (dragOffsetY > dragThresholdPx && canMoveDown) {
                                    onMoveDown()
                                    dragOffsetY = 0f
                                } else if (dragOffsetY < -dragThresholdPx && canMoveUp) {
                                    onMoveUp()
                                    dragOffsetY = 0f
                                }
                            }
                        )
                    }
            ) {
                Icon(
                    imageVector = Icons.Filled.DragIndicator,
                    contentDescription = "Drag to Reorder",
                    tint = StudioPurple,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = moduleConfig.id.title.uppercase(),
                    color = StudioTextPrimary,
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowUp,
                    contentDescription = "Move Module Up",
                    tint = if (canMoveUp) StudioTextPrimary else StudioTextMuted.copy(alpha = 0.3f),
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(StudioOledBlack)
                        .clickable(enabled = canMoveUp) { onMoveUp() }
                )
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = "Move Module Down",
                    tint = if (canMoveDown) StudioTextPrimary else StudioTextMuted.copy(alpha = 0.3f),
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(StudioOledBlack)
                        .clickable(enabled = canMoveDown) { onMoveDown() }
                )

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(StudioOledBlack)
                        .border(1.dp, StudioBorderSubtle, RoundedCornerShape(8.dp))
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    UiModuleSize.entries.forEach { sz ->
                        val selected = moduleConfig.size == sz
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (selected) StudioPurple else Color.Transparent)
                                .clickable { onChangeSize(sz) }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = sz.shortLabel,
                                color = if (selected) StudioOledBlack else StudioTextSecondary,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(StudioOledBlack)
                        .border(1.dp, StudioBorderSubtle, RoundedCornerShape(7.dp))
                        .clickable { onHideModule() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.VisibilityOff,
                        contentDescription = "Hide Module",
                        tint = StudioPurple,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }

        content()
    }
}

@Composable
private fun DjTransportModule(
    trackTitle: String,
    trackSubtitle: String,
    isPlaying: Boolean,
    currentPositionMs: Long,
    durationMs: Long,
    displaySize: UiModuleSize,
    primaryAccent: Color,
    onSeekTo: (Long) -> Unit,
    onSeekRelative: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPreviousTrack: () -> Unit,
    onNextTrack: () -> Unit
) {
    Surface(
        color = StudioCardAnthracite,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(16.dp))
            .testTag("bottom_transport_bar")
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = 14.dp,
                vertical = if (displaySize == UiModuleSize.COMPACT) 10.dp else 14.dp
            ),
            verticalArrangement = Arrangement.spacedBy(if (displaySize == UiModuleSize.COMPACT) 6.dp else 10.dp)
        ) {
            if (displaySize == UiModuleSize.EXPANDED) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "MASTER DJ TRANSPORT DECK",
                        color = primaryAccent,
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                    Text(
                        text = "FLOAT32 BIT-PERFECT ENGINE",
                        color = StudioPurple,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = trackTitle,
                        color = StudioTextPrimary,
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = if (displaySize == UiModuleSize.EXPANDED) 16.sp else 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("current_track_title")
                    )
                    if (displaySize != UiModuleSize.COMPACT) {
                        Text(
                            text = trackSubtitle,
                            color = StudioTextSecondary,
                            fontFamily = PlusJakartaFontFamily,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Text(
                    text = "${formatDurationHhMmSs(currentPositionMs)} / ${formatDurationHhMmSs(durationMs)}",
                    color = primaryAccent,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (displaySize == UiModuleSize.EXPANDED) 13.sp else 11.sp,
                    modifier = Modifier.testTag("transport_timestamp")
                )
            }

            val safeMax = durationMs.coerceAtLeast(1L).toFloat()
            val safeValue = currentPositionMs.coerceIn(0L, durationMs.coerceAtLeast(1L)).toFloat()
            Slider(
                value = safeValue,
                onValueChange = { onSeekTo(it.toLong()) },
                valueRange = 0f..safeMax,
                colors = SliderDefaults.colors(
                    thumbColor = primaryAccent,
                    activeTrackColor = primaryAccent,
                    inactiveTrackColor = StudioSurfaceElevated
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .testTag("transport_seekbar")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onPreviousTrack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("btn_prev_track")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipPrevious,
                        contentDescription = "Previous Track",
                        tint = StudioTextSecondary
                    )
                }

                DjJumpButton(
                    label = "-1m",
                    primaryAccent = primaryAccent,
                    onClick = { onSeekRelative(-60_000L) },
                    testTag = "btn_jump_back_1m"
                )

                DjJumpButton(
                    label = "-15s",
                    primaryAccent = primaryAccent,
                    onClick = { onSeekRelative(-15_000L) },
                    testTag = "btn_jump_back_15s"
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(if (displaySize == UiModuleSize.EXPANDED) 56.dp else 50.dp)
                        .clip(CircleShape)
                        .background(if (isPlaying) StudioPurple else primaryAccent)
                        .clickable { onTogglePlayPause() }
                        .testTag("btn_play_pause")
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = StudioOledBlack,
                        modifier = Modifier.size(28.dp)
                    )
                }

                DjJumpButton(
                    label = "+15s",
                    primaryAccent = primaryAccent,
                    onClick = { onSeekRelative(15_000L) },
                    testTag = "btn_jump_fwd_15s"
                )

                DjJumpButton(
                    label = "+1m",
                    primaryAccent = primaryAccent,
                    onClick = { onSeekRelative(60_000L) },
                    testTag = "btn_jump_fwd_1m"
                )

                IconButton(
                    onClick = onNextTrack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("btn_next_track")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipNext,
                        contentDescription = "Next Track",
                        tint = StudioTextSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun DjJumpButton(
    label: String,
    primaryAccent: Color,
    onClick: () -> Unit,
    testTag: String
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(StudioSurfaceElevated)
            .border(1.dp, StudioBorderSubtle, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp)
            .testTag(testTag)
    ) {
        Text(
            text = label,
            color = primaryAccent,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp
        )
    }
}
