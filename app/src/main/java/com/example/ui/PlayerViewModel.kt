package com.example.ui

import android.app.Application
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.example.BuildConfig
import com.example.data.DspPreferencesRepository
import com.example.diagnostics.DeveloperDiagnostics
import com.example.dsp.AudioTrackItem
import com.example.dsp.AutoEqState
import com.example.dsp.CustomDspAudioProcessor
import com.example.dsp.DspRackTab
import com.example.dsp.DynamicsState
import com.example.dsp.MeteringData
import com.example.dsp.StaticEqState
import com.example.dsp.SetAudioFileAnalyzer
import com.example.dsp.SetAnalysisResult
import com.example.dsp.SetNormalizationIntensity
import com.example.dsp.StudioAccentTheme
import com.example.dsp.UiModuleId
import com.example.dsp.UiModuleSize
import com.example.dsp.UiWorkspaceProfile
import com.example.dsp.UiWorkspaceState
import com.example.dsp.VisualizerMode
import com.example.service.DspEngineHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import kotlin.math.PI
import kotlin.math.sin

@OptIn(UnstableApi::class, FlowPreview::class)
class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext
    private val repository = DspPreferencesRepository(appContext)
    private val dspProcessor: CustomDspAudioProcessor = DspEngineHolder.processor

    // Immediate in-memory StateFlows so UI sliders, switches, tabs, and drag & drop respond with 0ms latency
    private val _autoEqState = MutableStateFlow(AutoEqState())
    val autoEqState: StateFlow<AutoEqState> = _autoEqState.asStateFlow()

    private val _staticEqState = MutableStateFlow(StaticEqState())
    val staticEqState: StateFlow<StaticEqState> = _staticEqState.asStateFlow()

    private val _dynamicsState = MutableStateFlow(DynamicsState())
    val dynamicsState: StateFlow<DynamicsState> = _dynamicsState.asStateFlow()

    private val _workspaceState = MutableStateFlow(UiWorkspaceState())
    val workspaceState: StateFlow<UiWorkspaceState> = _workspaceState.asStateFlow()

    private val _isLayoutEditMode = MutableStateFlow(false)
    val isLayoutEditMode: StateFlow<Boolean> = _isLayoutEditMode.asStateFlow()

    private val _isSettingsOpen = MutableStateFlow(false)
    val isSettingsOpen: StateFlow<Boolean> = _isSettingsOpen.asStateFlow()

    private val _meteringState = MutableStateFlow(MeteringData())
    val meteringState: StateFlow<MeteringData> = _meteringState.asStateFlow()

    private val _visualizerMode = MutableStateFlow(VisualizerMode.OFF)
    val visualizerMode: StateFlow<VisualizerMode> = _visualizerMode.asStateFlow()

    private val _selectedTab = MutableStateFlow(DspRackTab.LOUDNESS)
    val selectedTab: StateFlow<DspRackTab> = _selectedTab.asStateFlow()

    private val _tracks = MutableStateFlow<List<AudioTrackItem>>(emptyList())
    val tracks: StateFlow<List<AudioTrackItem>> = _tracks.asStateFlow()

    private val _hiddenTrackIds = MutableStateFlow<Set<String>>(emptySet())
    val hiddenTrackIds: StateFlow<Set<String>> = _hiddenTrackIds.asStateFlow()

    private val _currentTrack = MutableStateFlow<AudioTrackItem?>(null)
    val currentTrack: StateFlow<AudioTrackItem?> = _currentTrack.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentPositionMs = MutableStateFlow(0L)
    val currentPositionMs: StateFlow<Long> = _currentPositionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _isUiActive = MutableStateFlow(true)
    val isUiActive: StateFlow<Boolean> = _isUiActive.asStateFlow()

    private var activePlayer: Player? = null
    private var meteringCollectorJob: Job? = null
    private var positionTickerJob: Job? = null
    private var setAnalysisJob: Job? = null
    @Volatile private var playRequestId: Long = 0L
    private val analyzedSetResults = ConcurrentHashMap<String, SetAnalysisResult>()
    private val _currentSetAnalysis = MutableStateFlow<SetAnalysisResult?>(null)
    val currentSetAnalysis: StateFlow<SetAnalysisResult?> = _currentSetAnalysis.asStateFlow()
    private val libraryMutationMutex = Mutex()
    private val _isAnalyzingSet = MutableStateFlow(false)
    val isAnalyzingSet: StateFlow<Boolean> = _isAnalyzingSet.asStateFlow()
    private val _setNormalizationIntensity = MutableStateFlow(SetNormalizationIntensity.MID)
    val setNormalizationIntensity: StateFlow<SetNormalizationIntensity> = _setNormalizationIntensity.asStateFlow()

    fun cycleSetNormalizationIntensity() {
        _setNormalizationIntensity.value = when (_setNormalizationIntensity.value) {
            SetNormalizationIntensity.SOFT -> SetNormalizationIntensity.MID
            SetNormalizationIntensity.MID -> SetNormalizationIntensity.EXTREME
            SetNormalizationIntensity.EXTREME -> SetNormalizationIntensity.SOFT
        }
        analyzedSetResults.clear()
    }
    @Volatile
    private var pendingPlayOnInit: Boolean = false

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val p = activePlayer
            _isPlaying.value = isPlaying || (p?.playWhenReady == true && p.playbackState == Player.STATE_READY)
            if (!isPlaying) {
                persistCurrentPosition()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            val p = activePlayer ?: return
            _isPlaying.value = p.isPlaying || (playWhenReady && p.playbackState == Player.STATE_READY)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val p = activePlayer ?: return
            val dur = p.duration
            if (dur != C.TIME_UNSET && dur > 0) {
                _durationMs.value = dur
            }
            when (playbackState) {
                Player.STATE_READY -> {
                    _isPlaying.value = p.isPlaying || p.playWhenReady
                }
                Player.STATE_ENDED -> {
                    _isPlaying.value = false
                }
                else -> Unit
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = mediaItem?.mediaId ?: return
            val found = _tracks.value.find { it.id == id || it.uriString == id }
            if (found != null) {
                _currentTrack.value = found
            }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            DeveloperDiagnostics.recordException("player", error)
            _isPlaying.value = false
            // If an external persisted URI lost permission or failed to decode, fall back to built-in demo stem and play
            val fallbackDemo = _tracks.value.firstOrNull {
                it.isBuiltInDemo && it.uriString != _currentTrack.value?.uriString
            } ?: _tracks.value.firstOrNull { it.isBuiltInDemo }
            if (fallbackDemo != null && _currentTrack.value?.uriString != fallbackDemo.uriString) {
                playTrack(fallbackDemo, resumeSavedPosition = false, autoPlay = true)
            }
        }
    }

    init {
        DeveloperDiagnostics.record("app", "PlayerViewModel initialized")
        attachSharedPlayer()
        loadInitialPreferencesAndSetupDebouncedPersistence()
        setUiVisible(true)
        initializeLibraryAndDemoSets()
    }

    private fun attachSharedPlayer() {
        try {
            val player = DspEngineHolder.getOrCreatePlayer(appContext)
            activePlayer?.removeListener(playerListener)
            activePlayer = player
            player.addListener(playerListener)
            _isPlaying.value = player.isPlaying
            val dur = player.duration
            if (dur != C.TIME_UNSET && dur > 0) {
                _durationMs.value = dur
            }

            DspEngineHolder.onTogglePlayPauseAction = { togglePlayPause() }
            DspEngineHolder.onPlayAction = {
                val p = activePlayer
                val currentlyActive = p != null && (
                    p.isPlaying ||
                        (p.playWhenReady && (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING))
                    )
                if (!currentlyActive) {
                    togglePlayPause()
                }
            }
            DspEngineHolder.onPauseAction = {
                val p = activePlayer
                val currentlyActive = p != null && (
                    p.isPlaying ||
                        (p.playWhenReady && (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING))
                    )
                if (currentlyActive) {
                    togglePlayPause()
                }
            }
            DspEngineHolder.onNextTrackAction = { skipToNextTrack() }
            DspEngineHolder.onPreviousTrackAction = { skipToPreviousTrack() }
            DspEngineHolder.ensureMediaSession(appContext)
        } catch (_: Throwable) {
        }
    }

    private fun loadInitialPreferencesAndSetupDebouncedPersistence() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                repository.migrateAudioDefaultsIfRequired()
                val loadedAuto = repository.autoEqFlow.first()
                val loadedStatic = repository.staticEqFlow.first()
                val loadedDyn = repository.dynamicsFlow.first()
                val loadedWorkspace = repository.workspaceFlow.first()

                _autoEqState.value = loadedAuto
                _staticEqState.value = loadedStatic
                _dynamicsState.value = loadedDyn
                _workspaceState.value = loadedWorkspace

                dspProcessor.updateAutoEqState(loadedAuto)
                dspProcessor.updateStaticEqState(loadedStatic)
                dspProcessor.updateDynamicsState(loadedDyn)
            }.onFailure { DeveloperDiagnostics.recordException("preferences-load", it) }

            // Debounced non-blocking background persistence so rapid slider drags never queue DataStore locks
            launch {
                _autoEqState.drop(1).debounce(250L).collectLatest { state ->
                    runCatching { repository.saveAutoEqState(state) }
                }
            }
            launch {
                _staticEqState.drop(1).debounce(250L).collectLatest { state ->
                    runCatching { repository.saveStaticEqState(state) }
                }
            }
            launch {
                _dynamicsState.drop(1).debounce(250L).collectLatest { state ->
                    runCatching { repository.saveDynamicsState(state) }
                }
            }
            launch {
                _workspaceState.drop(1).debounce(200L).collectLatest { state ->
                    runCatching { repository.saveWorkspaceState(state) }
                }
            }
        }
    }

    /**
     * Strict sleep/background optimization:
     * When visible == false (Lifecycle.Event.ON_STOP or screen off),
     * pauses Stage 5 FFT & metering in CustomDspAudioProcessor and stops UI flow collection.
     */
    fun setUiVisible(visible: Boolean) {
        _isUiActive.value = visible
        dspProcessor.setUiVisible(visible)

        if (visible) {
            startMeteringCollection()
            startPositionTicker()
        } else {
            meteringCollectorJob?.cancel()
            meteringCollectorJob = null
            positionTickerJob?.cancel()
            positionTickerJob = null
            persistCurrentPosition()
        }
    }

    private fun startMeteringCollection() {
        if (meteringCollectorJob?.isActive == true) return
        meteringCollectorJob = viewModelScope.launch {
            dspProcessor.meteringFlow.collect { data ->
                _meteringState.value = data
            }
        }
    }

    private fun startPositionTicker() {
        if (positionTickerJob?.isActive == true) return
        positionTickerJob = viewModelScope.launch {
            var saveTick = 0
            while (isActive) {
                val p = activePlayer
                if (p != null) {
                    val pos = p.currentPosition.coerceAtLeast(0L)
                    _currentPositionMs.value = pos
                    val dur = p.duration
                    if (dur != C.TIME_UNSET && dur > 0) {
                        _durationMs.value = dur
                    }
                    val playingNow = p.isPlaying || (p.playWhenReady && p.playbackState == Player.STATE_READY)
                    if (_isPlaying.value != playingNow) {
                        _isPlaying.value = playingNow
                    }
                    if (playingNow) {
                        saveTick++
                        if (saveTick >= 20) {
                            saveTick = 0
                            persistCurrentPosition()
                        }
                    }
                }
                delay(250L)
            }
        }
    }

    private fun persistCurrentPosition() {
        val current = _currentTrack.value ?: return
        val pos = _currentPositionMs.value
        if (pos <= 0L) return
        _tracks.value = _tracks.value.map {
            if (it.uriString == current.uriString) it.copy(lastPositionMs = pos) else it
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repository.saveTrackPosition(current.uriString, pos) }
        }
    }

    fun setVisualizerMode(mode: VisualizerMode) {
        _visualizerMode.value = mode
        dspProcessor.setDetailedVisualizationEnabled(
            mode == VisualizerMode.SPECTRUM_AUTO_EQ || mode == VisualizerMode.SCOPE_WAVE
        )
        DeveloperDiagnostics.record("visualizer", "mode=" + mode.name)
    }

    fun selectTab(tab: DspRackTab) {
        _selectedTab.value = tab
    }

    // =========================================================================
    // Modular Workspace, Layout Drag & Drop, Size & Settings Menu Controls
    // =========================================================================
    fun toggleLayoutEditMode() {
        _isLayoutEditMode.value = !_isLayoutEditMode.value
    }

    fun setLayoutEditMode(enabled: Boolean) {
        _isLayoutEditMode.value = enabled
    }

    fun setSettingsOpen(open: Boolean) {
        _isSettingsOpen.value = open
    }

    fun applyWorkspaceProfile(profile: UiWorkspaceProfile) {
        val current = _workspaceState.value
        val presetModules = UiWorkspaceState.presetModulesFor(profile)
        val alwaysExpand = profile == UiWorkspaceProfile.HIFI_NERD
        _workspaceState.value = current.copy(
            profile = profile,
            modules = presetModules,
            alwaysExpandExpertSliders = alwaysExpand
        )
    }

    fun setModuleVisibility(moduleId: UiModuleId, visible: Boolean) {
        val current = _workspaceState.value
        val updated = current.modules.map {
            if (it.id == moduleId) it.copy(visible = visible) else it
        }
        val finalModules = if (updated.none { it.visible }) {
            updated.map { if (it.id == UiModuleId.TRANSPORT_PLAYER) it.copy(visible = true) else it }
        } else {
            updated
        }
        _workspaceState.value = current.copy(
            profile = UiWorkspaceProfile.CUSTOM,
            modules = finalModules
        )
    }

    fun setModuleSize(moduleId: UiModuleId, size: UiModuleSize) {
        val current = _workspaceState.value
        val updated = current.modules.map {
            if (it.id == moduleId) it.copy(size = size) else it
        }
        _workspaceState.value = current.copy(
            profile = UiWorkspaceProfile.CUSTOM,
            modules = updated
        )
    }

    fun moveModule(fromIndex: Int, toIndex: Int) {
        val current = _workspaceState.value
        val list = current.modules.toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        val item = list.removeAt(fromIndex)
        list.add(toIndex, item)
        _workspaceState.value = current.copy(
            profile = UiWorkspaceProfile.CUSTOM,
            modules = list
        )
    }

    fun moveVisibleModule(moduleId: UiModuleId, directionDelta: Int) {
        val current = _workspaceState.value
        val list = current.modules
        val fromIdx = list.indexOfFirst { it.id == moduleId }
        if (fromIdx == -1) return
        val targetIdx = (fromIdx + directionDelta).coerceIn(0, list.lastIndex)
        if (targetIdx == fromIdx) return
        moveModule(fromIdx, targetIdx)
    }

    fun updateWorkspacePreferences(
        accentTheme: StudioAccentTheme = _workspaceState.value.accentTheme,
        alwaysExpandExpertSliders: Boolean = _workspaceState.value.alwaysExpandExpertSliders,
        autoResumeDjSets: Boolean = _workspaceState.value.autoResumeDjSets,
        showDspChainFooter: Boolean = _workspaceState.value.showDspChainFooter
    ) {
        val current = _workspaceState.value
        _workspaceState.value = current.copy(
            accentTheme = accentTheme,
            alwaysExpandExpertSliders = alwaysExpandExpertSliders,
            autoResumeDjSets = autoResumeDjSets,
            showDspChainFooter = showDspChainFooter
        )
    }

    fun resetWorkspaceAndDspDefaults() {
        applyWorkspaceProfile(UiWorkspaceProfile.BALANCED_CLUB)
        applyAutoEqPreset(AutoEqState.PRESET_CLUB_REFERENCE)
        applyStaticEqPreset(StaticEqState.PRESET_JBL_TUNE_210)
        applyDynamicsPreset(DynamicsState.PRESET_SET_AND_FORGET)
    }

    // =========================================================================
    // DSP Layer 1: Auto-EQ Controls (Synchronous in-memory update)
    // =========================================================================
    fun toggleAutoEqEnabled(enabled: Boolean) {
        updateAutoEq(_autoEqState.value.copy(enabled = enabled))
    }

    fun applyAutoEqPreset(presetName: String) {
        updateAutoEq(DspPreferencesRepository.buildAutoEqPreset(presetName))
    }

    fun updateAutoEqTargetBand(bandIndex: Int, offsetDb: Float) {
        val current = _autoEqState.value
        val updatedOffsets = current.targetBandOffsetsDb.toMutableList()
        if (bandIndex in updatedOffsets.indices) {
            updatedOffsets[bandIndex] = offsetDb.coerceIn(-10.0f, 10.0f)
        }
        updateAutoEq(
            current.copy(
                presetName = AutoEqState.PRESET_CUSTOM,
                targetBandOffsetsDb = updatedOffsets
            )
        )
    }

    fun updateAutoEqParameters(
        maxDynamicBoostDb: Float = _autoEqState.value.maxDynamicBoostDb,
        maxDynamicCutDb: Float = _autoEqState.value.maxDynamicCutDb,
        spectralTiltDb: Float = _autoEqState.value.spectralTiltDb,
        reactivitySpeedMs: Float = _autoEqState.value.reactivitySpeedMs,
        bandFreezeDropDb: Float = _autoEqState.value.bandFreezeDropDb
    ) {
        updateAutoEq(
            _autoEqState.value.copy(
                presetName = AutoEqState.PRESET_CUSTOM,
                maxDynamicBoostDb = maxDynamicBoostDb.coerceIn(0.0f, 8.0f),
                maxDynamicCutDb = maxDynamicCutDb.coerceIn(-10.0f, 0.0f),
                spectralTiltDb = spectralTiltDb.coerceIn(-4.0f, 4.0f),
                reactivitySpeedMs = reactivitySpeedMs.coerceIn(200.0f, 5000.0f),
                bandFreezeDropDb = bandFreezeDropDb.coerceIn(-24.0f, -8.0f)
            )
        )
    }

    private fun updateAutoEq(newState: AutoEqState) {
        _autoEqState.value = newState
        dspProcessor.updateAutoEqState(newState)
    }

    // =========================================================================
    // DSP Layer 2: Static Parametric EQ Controls (Synchronous in-memory update)
    // =========================================================================
    fun toggleStaticEqEnabled(enabled: Boolean) {
        updateStaticEq(_staticEqState.value.copy(enabled = enabled))
    }

    fun applyStaticEqPreset(presetName: String) {
        updateStaticEq(DspPreferencesRepository.buildStaticEqPreset(presetName))
    }

    fun updateStaticEqBand(
        bandIndex: Int,
        frequencyHz: Float? = null,
        gainDb: Float? = null,
        qFactor: Float? = null
    ) {
        val current = _staticEqState.value
        val updatedBands = current.bands.mapIndexed { idx, band ->
            if (idx == bandIndex) {
                band.copy(
                    frequencyHz = (frequencyHz ?: band.frequencyHz).coerceIn(band.minFreqHz, band.maxFreqHz),
                    gainDb = (gainDb ?: band.gainDb).coerceIn(-12.0f, 12.0f),
                    qFactor = (qFactor ?: band.qFactor).coerceIn(0.4f, 4.0f)
                )
            } else {
                band
            }
        }
        updateStaticEq(
            current.copy(
                presetName = StaticEqState.PRESET_CUSTOM,
                bands = updatedBands
            )
        )
    }

    private fun updateStaticEq(newState: StaticEqState) {
        _staticEqState.value = newState
        dspProcessor.updateStaticEqState(newState)
    }

    // =========================================================================
    // DSP Layer 3: Dynamics (Synchronous in-memory update)
    // =========================================================================
    fun toggleDynamicsEnabled(enabled: Boolean) {
        updateDynamics(_dynamicsState.value.copy(enabled = enabled))
    }

    fun applyDynamicsPreset(presetName: String) {
        updateDynamics(DspPreferencesRepository.buildDynamicsPreset(presetName))
    }

    fun updateDynamicsParameters(
        preGainDb: Float = _dynamicsState.value.preGainDb,
        agcEnabled: Boolean = _dynamicsState.value.agcEnabled,
        targetLoudnessDb: Float = _dynamicsState.value.targetLoudnessDb,
        maxBoostDb: Float = _dynamicsState.value.maxBoostDb,
        maxCutDb: Float = _dynamicsState.value.maxCutDb,
        rmsWindowSeconds: Float = _dynamicsState.value.rmsWindowSeconds,
        attackTimeMs: Float = _dynamicsState.value.attackTimeMs,
        releaseTimeMs: Float = _dynamicsState.value.releaseTimeMs,
        freezeThresholdDb: Float = _dynamicsState.value.freezeThresholdDb,
        sidechainHpFreqHz: Float = _dynamicsState.value.sidechainHpFreqHz,
        limiterEnabled: Boolean = _dynamicsState.value.limiterEnabled,
        ceilingDb: Float = _dynamicsState.value.ceilingDb,
        softKneeWidthDb: Float = _dynamicsState.value.softKneeWidthDb,
        limiterLookaheadMs: Float = _dynamicsState.value.limiterLookaheadMs,
        limiterReleaseMs: Float = _dynamicsState.value.limiterReleaseMs
    ) {
        updateDynamics(
            _dynamicsState.value.copy(
                presetName = DynamicsState.PRESET_CUSTOM,
                preGainDb = preGainDb.coerceIn(0.0f, 18.0f),
                agcEnabled = agcEnabled,
                targetLoudnessDb = targetLoudnessDb.coerceIn(-24.0f, -6.0f),
                maxBoostDb = maxBoostDb.coerceIn(0.0f, 18.0f),
                maxCutDb = maxCutDb.coerceIn(-12.0f, 0.0f),
                rmsWindowSeconds = rmsWindowSeconds.coerceIn(1.0f, 12.0f),
                attackTimeMs = attackTimeMs.coerceIn(50.0f, 2000.0f),
                releaseTimeMs = releaseTimeMs.coerceIn(500.0f, 8000.0f),
                freezeThresholdDb = freezeThresholdDb.coerceIn(-60.0f, -20.0f),
                sidechainHpFreqHz = sidechainHpFreqHz.coerceIn(20.0f, 180.0f),
                limiterEnabled = limiterEnabled,
                ceilingDb = ceilingDb.coerceIn(-3.0f, -0.05f),
                softKneeWidthDb = softKneeWidthDb.coerceIn(0.0f, 6.0f),
                limiterLookaheadMs = limiterLookaheadMs.coerceIn(0.5f, 5.0f),
                limiterReleaseMs = limiterReleaseMs.coerceIn(10.0f, 500.0f)
            )
        )
    }

    private fun updateDynamics(newState: DynamicsState) {
        _dynamicsState.value = newState
        dspProcessor.updateDynamicsState(newState)
    }

    fun recordAudioPermission(granted: Boolean) {
        DeveloperDiagnostics.record("permission", "READ_MEDIA_AUDIO granted=" + granted)
    }

    fun toggleTrackVisibility(track: AudioTrackItem) {
        val updated = _hiddenTrackIds.value.toMutableSet()
        val key = track.uriString
        if (!updated.add(key)) updated.remove(key)
        _hiddenTrackIds.value = updated
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repository.saveHiddenTrackIds(updated) }
                .onFailure { DeveloperDiagnostics.recordException("library-hide", it) }
        }
        DeveloperDiagnostics.record("library", "track visibility changed, hidden=" + updated.size)
    }

    fun exportDiagnosticLog(destination: Uri) {
        DeveloperDiagnostics.record("export", "diagnostic export requested")
        val player = activePlayer
        val meter = _meteringState.value
        val report = buildString {
            appendLine("SubPulse DSP diagnostic report")
            appendLine("App version: " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")")
            appendLine("Device: " + Build.MANUFACTURER + " " + Build.MODEL)
            appendLine("Android API: " + Build.VERSION.SDK_INT)
            appendLine("Tracks: " + _tracks.value.size + "; hidden: " + _hiddenTrackIds.value.size)
            appendLine("Playback: state=" + player?.playbackState + ", playing=" + player?.isPlaying + ", positionMs=" + player?.currentPosition)
            appendLine("DSP: enabled=" + _dynamicsState.value.enabled + ", AGC=" + _dynamicsState.value.agcEnabled + ", target=" + _dynamicsState.value.targetLoudnessDb + " dBFS")
            appendLine("Auto-EQ enabled=" + _autoEqState.value.enabled + "; Static-EQ enabled=" + _staticEqState.value.enabled)
            appendLine("Meter L/R peak=" + meter.preLimiterPeakLeftDb + "/" + meter.preLimiterPeakRightDb + " dBFS")
            appendLine("Meter L/R RMS=" + meter.rmsLeftDb + "/" + meter.rmsRightDb + " dBFS")
            appendLine("AGC gain=" + meter.currentAgcGainDb + " dB; limiter GR=" + meter.limiterGainReductionDb + " dB")
            appendLine("Clip L/R=" + meter.preLimiterClipLeft + "/" + meter.preLimiterClipRight)
            appendLine("Note: track names, media URIs and file paths are intentionally excluded.")
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val output = appContext.contentResolver.openOutputStream(destination, "wt")
                    ?: error("Unable to open selected export destination")
                output.bufferedWriter(StandardCharsets.UTF_8).use {
                    it.write(DeveloperDiagnostics.exportText(report))
                }
                DeveloperDiagnostics.record("export", "diagnostic export completed")
            }.onFailure {
                DeveloperDiagnostics.recordException("diagnostic-export", it)
            }
        }
    }

    // =========================================================================
    // Transport & DJ-Set Navigation (-1m, -15s, +15s, +1m)
    // =========================================================================
    fun togglePlayPause() {
        if (activePlayer == null) {
            attachSharedPlayer()
        }
        val player = activePlayer ?: return
        if (_tracks.value.isEmpty()) {
            pendingPlayOnInit = true
            return
        }
        val targetTrack = _currentTrack.value ?: _tracks.value.first()
        if (player.mediaItemCount == 0 || player.currentMediaItem == null) {
            playTrack(targetTrack, autoPlay = true, forceReload = true)
            return
        }
        val currentlyActive = player.isPlaying ||
            (player.playWhenReady && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING))
        if (currentlyActive) {
            player.pause()
            _isPlaying.value = false
            persistCurrentPosition()
        } else {
            player.volume = 1.0f
            when (player.playbackState) {
                Player.STATE_IDLE -> {
                    player.prepare()
                    player.playWhenReady = true
                    player.play()
                }
                Player.STATE_ENDED -> {
                    player.seekTo(0L)
                    player.playWhenReady = true
                    player.play()
                }
                else -> {
                    player.playWhenReady = true
                    player.play()
                }
            }
        }
    }

    fun seekToPosition(positionMs: Long) {
        val player = activePlayer ?: return
        val dur = _durationMs.value
        val target = if (dur > 0) positionMs.coerceIn(0L, dur) else positionMs.coerceAtLeast(0L)
        player.seekTo(target)
        _currentPositionMs.value = target
        persistCurrentPosition()
    }

    fun seekRelative(deltaMs: Long) {
        val player = activePlayer ?: return
        val current = player.currentPosition.coerceAtLeast(0L)
        val dur = _durationMs.value
        val next = if (dur > 0) (current + deltaMs).coerceIn(0L, dur) else (current + deltaMs).coerceAtLeast(0L)
        player.seekTo(next)
        _currentPositionMs.value = next
        persistCurrentPosition()
    }

    fun playTrack(
        track: AudioTrackItem,
        resumeSavedPosition: Boolean = _workspaceState.value.autoResumeDjSets,
        autoPlay: Boolean = true,
        forceReload: Boolean = false
    ) {
        if (activePlayer == null) {
            attachSharedPlayer()
        }
        val player = activePlayer ?: return

        // If user taps the already loaded track in the library while it's loaded, toggle or start playback smoothly
        if (!forceReload &&
            autoPlay &&
            _currentTrack.value?.uriString == track.uriString &&
            player.mediaItemCount > 0 &&
            player.currentMediaItem?.mediaId == track.uriString
        ) {
            if (player.isPlaying) {
                player.pause()
                _isPlaying.value = false
                persistCurrentPosition()
            } else {
                player.volume = 1.0f
                if (player.playbackState == Player.STATE_IDLE) {
                    player.prepare()
                } else if (player.playbackState == Player.STATE_ENDED) {
                    player.seekTo(0L)
                }
                player.playWhenReady = true
                player.play()
            }
            return
        }

        persistCurrentPosition()

        val savedPos = if (resumeSavedPosition) track.lastPositionMs else 0L
        val startPos = if (track.durationMs > 5000L && savedPos in 1000L..(track.durationMs - 2000L)) {
            savedPos
        } else {
            0L
        }

        DeveloperDiagnostics.record("player", "load track durationMs=" + track.durationMs + ", autoPlay=" + autoPlay)
        _currentTrack.value = track.copy(lastPositionMs = startPos)
        _currentSetAnalysis.value = null
        _currentPositionMs.value = startPos
        _durationMs.value = track.durationMs

        val item = MediaItem.Builder()
            .setMediaId(track.uriString)
            .setUri(Uri.parse(track.uriString))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artistOrFolder)
                    .build()
            )
            .build()

        // Decode and analyze the complete DJ set before starting playback. Only chunk-sized PCM
        // buffers exist during analysis; the result is one constant gain for the entire file.
        val requestId = ++playRequestId
        val selectedIntensity = _setNormalizationIntensity.value
        setAnalysisJob?.cancel()
        _isAnalyzingSet.value = true
        dspProcessor.setFixedSetGainDb(null)
        setAnalysisJob = viewModelScope.launch {
            val analysisKey = "${track.uriString}#${selectedIntensity.name}"
            val analysisResult = analyzedSetResults[analysisKey] ?: withContext(Dispatchers.IO) {
                SetAudioFileAnalyzer.analyze(
                    context = appContext,
                    uri = Uri.parse(track.uriString),
                    intensity = selectedIntensity,
                    shouldCancel = { requestId != playRequestId }
                )
            }?.also { analyzedSetResults[analysisKey] = it }

            if (requestId != playRequestId) return@launch
            _currentSetAnalysis.value = analysisResult
            dspProcessor.setFixedSetGainDb(analysisResult?.fixedGainDb)
            _isAnalyzingSet.value = false
            player.volume = 1.0f
            player.setMediaItem(item, startPos)
            player.prepare()
            if (autoPlay) {
                player.playWhenReady = true
                player.play()
            } else {
                player.playWhenReady = false
            }
        }
    }

    fun skipToNextTrack() {
        val list = _tracks.value.filterNot { it.uriString in _hiddenTrackIds.value }
        if (list.isEmpty()) return
        val current = _currentTrack.value
        val idx = list.indexOfFirst { it.uriString == current?.uriString }
        val nextIdx = if (idx in 0 until list.lastIndex) idx + 1 else 0
        playTrack(list[nextIdx])
    }

    fun skipToPreviousTrack() {
        val list = _tracks.value.filterNot { it.uriString in _hiddenTrackIds.value }
        if (list.isEmpty()) return
        val current = _currentTrack.value
        val idx = list.indexOfFirst { it.uriString == current?.uriString }
        val prevIdx = if (idx > 0) idx - 1 else list.lastIndex
        playTrack(list[prevIdx])
    }

    // =========================================================================
    // Local Library: SAF File/Folder Picker + MediaStore + Built-in Synth Stems
    // =========================================================================
    private fun initializeLibraryAndDemoSets() {
        viewModelScope.launch(Dispatchers.IO) {
            val generatedStems = ensureSynthesizedClubStems()
            val savedList = loadPersistedTracks()
            val hiddenIds = repository.getHiddenTrackIds()
            val initialTracks = (savedList + generatedStems).distinctBy { it.uriString }.map { item ->
                val savedPos = runCatching { repository.getTrackPosition(item.uriString) }.getOrDefault(0L)
                item.copy(lastPositionMs = savedPos)
            }
            withContext(Dispatchers.Main) {
                // A permission-triggered MediaStore scan can finish before this initial load.
                // Merge the already discovered rows instead of replacing them.
                val combined = (initialTracks + _tracks.value).distinctBy { it.uriString }
                _tracks.value = combined
                _hiddenTrackIds.value = hiddenIds
                DeveloperDiagnostics.record("library", "initialised tracks=" + combined.size + ", hidden=" + hiddenIds.size)
                if (_currentTrack.value == null && combined.isNotEmpty()) {
                    val initial = combined.first()
                    val shouldAutoPlay = pendingPlayOnInit
                    pendingPlayOnInit = false
                    val player = activePlayer
                    if (player != null && player.mediaItemCount == 0) {
                        playTrack(initial, autoPlay = shouldAutoPlay, forceReload = true)
                    } else {
                        _currentTrack.value = initial
                        _durationMs.value = initial.durationMs
                    }
                }
            }
        }
    }

    fun onAudioFilesPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val resolver = appContext.contentResolver
            val newItems = mutableListOf<AudioTrackItem>()
            for (uri in uris) {
                try {
                    resolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                }
                val item = inspectAudioUri(uri, "SAF Audio File")
                if (item != null) {
                    newItems.add(item)
                }
            }
            mergeAndPersistTracks(newItems)
        }
    }

    fun onFolderTreePicked(treeUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                appContext.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
            val rootDoc = DocumentFile.fromTreeUri(appContext, treeUri) ?: return@launch
            val folderName = rootDoc.name ?: "DJ Set Folder"
            val discovered = mutableListOf<AudioTrackItem>()
            collectAudioDocumentsRecursively(rootDoc, folderName, discovered, depth = 0)
            mergeAndPersistTracks(discovered)
        }
    }

    fun scanDeviceMediaStoreAudio() {
        DeveloperDiagnostics.record("library", "MediaStore scan started")
        viewModelScope.launch(Dispatchers.IO) {
            val found = mutableListOf<AudioTrackItem>()
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION
            )
            val existingPositions = _tracks.value.associate { it.uriString to it.lastPositionMs }
            try {
                appContext.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    "${MediaStore.Audio.Media.DATE_ADDED} DESC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val title = cursor.getString(titleCol) ?: "Track $id"
                        val artist = cursor.getString(artistCol) ?: "Local Media"
                        val duration = cursor.getLong(durCol).coerceAtLeast(0L)
                        val contentUri = ContentUris.withAppendedId(
                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            id
                        )
                        val savedPos = existingPositions[contentUri.toString()] ?: 0L
                        found.add(
                            AudioTrackItem(
                                id = contentUri.toString(),
                                uriString = contentUri.toString(),
                                title = title,
                                artistOrFolder = artist,
                                durationMs = duration,
                                lastPositionMs = savedPos
                            )
                        )
                    }
                }
            } catch (error: SecurityException) {
                DeveloperDiagnostics.recordException("library-permission", error)
            } catch (error: Throwable) {
                DeveloperDiagnostics.recordException("library-scan", error)
            }
            DeveloperDiagnostics.record("library", "MediaStore scan completed tracks=" + found.size)
            if (found.isNotEmpty()) {
                mergeAndPersistTracks(found, autoPlayFirst = false)
            }
        }
    }

    private suspend fun collectAudioDocumentsRecursively(
        dir: DocumentFile,
        folderLabel: String,
        out: MutableList<AudioTrackItem>,
        depth: Int
    ) {
        if (depth > 3 || out.size >= 150) return
        for (file in dir.listFiles()) {
            if (file.isDirectory) {
                collectAudioDocumentsRecursively(file, file.name ?: folderLabel, out, depth + 1)
            } else if (file.isFile) {
                val mime = file.type ?: ""
                val name = file.name ?: ""
                val isAudio = mime.startsWith("audio/") ||
                    name.endsWith(".mp3", ignoreCase = true) ||
                    name.endsWith(".flac", ignoreCase = true) ||
                    name.endsWith(".wav", ignoreCase = true) ||
                    name.endsWith(".m4a", ignoreCase = true) ||
                    name.endsWith(".ogg", ignoreCase = true) ||
                    name.endsWith(".opus", ignoreCase = true)
                if (isAudio) {
                    val item = inspectAudioUri(file.uri, folderLabel, fallbackName = name)
                    if (item != null) out.add(item)
                }
            }
        }
    }

    private suspend fun inspectAudioUri(
        uri: Uri,
        defaultFolder: String,
        fallbackName: String? = null
    ): AudioTrackItem? {
        val retriever = MediaMetadataRetriever()
        var title = fallbackName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Audio Set"
        var artist = defaultFolder
        var duration = 0L
        try {
            retriever.setDataSource(appContext, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }?.let {
                title = it
            }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }?.let {
                artist = it
            }
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Throwable) {
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {
            }
        }
        val savedPos = runCatching { repository.getTrackPosition(uri.toString()) }.getOrDefault(0L)
        return AudioTrackItem(
            id = uri.toString(),
            uriString = uri.toString(),
            title = title,
            artistOrFolder = artist,
            durationMs = duration,
            lastPositionMs = savedPos
        )
    }

    private suspend fun mergeAndPersistTracks(newItems: List<AudioTrackItem>, autoPlayFirst: Boolean = true) {
        if (newItems.isEmpty()) return
        libraryMutationMutex.withLock {
            val merged = withContext(Dispatchers.Main) {
                // Compute against the latest state on Main so concurrent scans/imports cannot
                // overwrite rows discovered by an earlier operation.
                val updated = (newItems + _tracks.value).distinctBy { it.uriString }
                _tracks.value = updated
                if (autoPlayFirst) playTrack(newItems.first(), autoPlay = true)
                DeveloperDiagnostics.record("library", "merged=" + newItems.size + ", total=" + updated.size)
                updated
            }
            val serialized = merged.filter { !it.isBuiltInDemo }.joinToString(separator = "\n") { item ->
                "${item.uriString}\t${item.title.replace("\t", " ")}\t${item.artistOrFolder.replace("\t", " ")}\t${item.durationMs}"
            }
            runCatching { repository.saveTrackListMeta(serialized) }
                .onFailure { DeveloperDiagnostics.recordException("library-persist", it) }
        }
    }

    private fun isUriReadable(uriString: String): Boolean {
        return try {
            val uri = Uri.parse(uriString)
            when (uri.scheme?.lowercase()) {
                "file" -> {
                    val path = uri.path ?: return false
                    val f = File(path)
                    f.exists() && f.isFile && f.length() > 44L
                }
                "content" -> {
                    appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                        afd.length != 0L
                    } ?: false
                }
                else -> false
            }
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun loadPersistedTracks(): List<AudioTrackItem> {
        val raw = runCatching { repository.getSavedTrackListMeta() }.getOrDefault("")
        if (raw.isBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size >= 4) {
                val uriStr = parts[0]
                if (!isUriReadable(uriStr)) {
                    null
                } else {
                    val savedPos = runCatching { repository.getTrackPosition(uriStr) }.getOrDefault(0L)
                    AudioTrackItem(
                        id = uriStr,
                        uriString = uriStr,
                        title = parts[1],
                        artistOrFolder = parts[2],
                        durationMs = parts[3].toLongOrNull() ?: 0L,
                        lastPositionMs = savedPos
                    )
                }
            } else {
                null
            }
        }
    }

    private suspend fun ensureSynthesizedClubStems(): List<AudioTrackItem> {
        val stemDir = File(appContext.filesDir, "dsp_reference_stems").apply { mkdirs() }

        val stem1DurationSec = 24
        val stem1ExpectedBytes = 44L + 44100L * stem1DurationSec * 4L
        val stem1File = File(stemDir, "dub_techno_sub_test_32hz.wav")
        if (!stem1File.exists() || stem1File.length() != stem1ExpectedBytes) {
            writeSynthesizedClubWav(
                targetFile = stem1File,
                durationSeconds = stem1DurationSec,
                subFreqHz = 32.0,
                kickFreqHz = 68.0,
                mudBoost = 0.20,
                includeDjBreak = true
            )
        }

        val stem2DurationSec = 20
        val stem2ExpectedBytes = 44L + 44100L * stem2DurationSec * 4L
        val stem2File = File(stemDir, "boomy_warehouse_set_250hz.wav")
        if (!stem2File.exists() || stem2File.length() != stem2ExpectedBytes) {
            writeSynthesizedClubWav(
                targetFile = stem2File,
                durationSeconds = stem2DurationSec,
                subFreqHz = 36.0,
                kickFreqHz = 75.0,
                mudBoost = 0.65,
                includeDjBreak = false
            )
        }

        val uri1 = Uri.fromFile(stem1File).toString()
        val uri2 = Uri.fromFile(stem2File).toString()

        return listOf(
            AudioTrackItem(
                id = uri1,
                uriString = uri1,
                title = "Berlin Dub Sub-32Hz & DJ Break Test",
                artistOrFolder = "Built-in Full-Range DSP Reference (24s)",
                durationMs = 24_000L,
                lastPositionMs = runCatching { repository.getTrackPosition(uri1) }.getOrDefault(0L),
                isBuiltInDemo = true
            ),
            AudioTrackItem(
                id = uri2,
                uriString = uri2,
                title = "Warehouse Over-Boom 250Hz Test",
                artistOrFolder = "Built-in Auto-EQ De-Mud Reference (20s)",
                durationMs = 20_000L,
                lastPositionMs = runCatching { repository.getTrackPosition(uri2) }.getOrDefault(0L),
                isBuiltInDemo = true
            )
        )
    }

    private fun writeSynthesizedClubWav(
        targetFile: File,
        durationSeconds: Int,
        subFreqHz: Double,
        kickFreqHz: Double,
        mudBoost: Double,
        includeDjBreak: Boolean
    ) {
        val sampleRate = 44100
        val totalFrames = sampleRate * durationSeconds
        val dataBytes = totalFrames * 4
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.tmp")

        FileOutputStream(tempFile).use { fos ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(36 + dataBytes)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16)
            header.putShort(1)
            header.putShort(2)
            header.putInt(sampleRate)
            header.putInt(sampleRate * 4)
            header.putShort(4)
            header.putShort(16)
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(dataBytes)
            fos.write(header.array())

            val chunkFrames = 2048
            val chunkBuf = ByteBuffer.allocate(chunkFrames * 4).order(ByteOrder.LITTLE_ENDIAN)
            var frameIdx = 0
            val bpm = 128.0
            val framesPerBeat = (sampleRate * 60.0 / bpm).toInt()

            while (frameIdx < totalFrames) {
                chunkBuf.clear()
                val framesToWrite = minOf(chunkFrames, totalFrames - frameIdx)
                for (i in 0 until framesToWrite) {
                    val globalFrame = frameIdx + i
                    val t = globalFrame.toDouble() / sampleRate
                    val beatPos = (globalFrame % framesPerBeat).toDouble() / framesPerBeat

                    val inDjBreak = includeDjBreak && (t in 10.0..15.0)

                    val kickEnv = (1.0 - beatPos).coerceIn(0.0, 1.0).let { it * it * it }
                    val pitchSweep = kickFreqHz + 65.0 * (1.0 - beatPos).coerceAtLeast(0.0).let { it * it * it * it }
                    val subWave = if (inDjBreak) 0.0 else sin(2.0 * PI * subFreqHz * t) * 0.42 * (0.4 + 0.6 * kickEnv)
                    val kickWave = if (inDjBreak) 0.0 else sin(2.0 * PI * pitchSweep * t) * 0.38 * kickEnv

                    val mudWave = if (inDjBreak) 0.0 else sin(2.0 * PI * 250.0 * t) * mudBoost * 0.35
                    val dubChord = (sin(2.0 * PI * 1180.0 * t) + 0.6 * sin(2.0 * PI * 1770.0 * t)) *
                        (if (inDjBreak) 0.04 else 0.14)
                    val hatEnv = if (beatPos in 0.5..0.72) (0.72 - beatPos) * 4.0 else 0.0
                    val hiHat = sin(2.0 * PI * 9800.0 * t + sin(2.0 * PI * 3400.0 * t) * 3.0) * 0.12 * hatEnv

                    val left = (subWave + kickWave + mudWave + dubChord * 1.05 + hiHat * 0.9).coerceIn(-0.98, 0.98)
                    val right = (subWave + kickWave + mudWave + dubChord * 0.95 - hiHat * 0.9).coerceIn(-0.98, 0.98)

                    chunkBuf.putShort((left * 32767.0).toInt().toShort())
                    chunkBuf.putShort((right * 32767.0).toInt().toShort())
                }
                fos.write(chunkBuf.array(), 0, framesToWrite * 4)
                frameIdx += framesToWrite
            }
            fos.fd.sync()
        }
        if (targetFile.exists()) {
            targetFile.delete()
        }
        tempFile.renameTo(targetFile)
    }

    override fun onCleared() {
        setAnalysisJob?.cancel()
        _isAnalyzingSet.value = false
        persistCurrentPosition()
        activePlayer?.removeListener(playerListener)
        super.onCleared()
    }
}
