package com.example.ui

import android.app.Application
import android.content.ComponentName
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
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.data.DspPreferencesRepository
import com.example.dsp.AudioTrackItem
import com.example.dsp.AutoEqState
import com.example.dsp.CustomDspAudioProcessor
import com.example.dsp.DspRackTab
import com.example.dsp.DynamicsState
import com.example.dsp.MeteringData
import com.example.dsp.StaticEqState
import com.example.dsp.StudioAccentTheme
import com.example.dsp.UiModuleId
import com.example.dsp.UiModuleSize
import com.example.dsp.UiWorkspaceProfile
import com.example.dsp.UiWorkspaceState
import com.example.dsp.VisualizerMode
import com.example.service.DspEngineHolder
import com.example.service.PlaybackService
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

@OptIn(UnstableApi::class)
class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext
    private val repository = DspPreferencesRepository(appContext)
    private val dspProcessor: CustomDspAudioProcessor = DspEngineHolder.processor

    val autoEqState: StateFlow<AutoEqState> = repository.autoEqFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AutoEqState()
    )

    val staticEqState: StateFlow<StaticEqState> = repository.staticEqFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = StaticEqState()
    )

    val dynamicsState: StateFlow<DynamicsState> = repository.dynamicsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DynamicsState()
    )

    val workspaceState: StateFlow<UiWorkspaceState> = repository.workspaceFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = UiWorkspaceState()
    )

    private val _isLayoutEditMode = MutableStateFlow(false)
    val isLayoutEditMode: StateFlow<Boolean> = _isLayoutEditMode.asStateFlow()

    private val _isSettingsOpen = MutableStateFlow(false)
    val isSettingsOpen: StateFlow<Boolean> = _isSettingsOpen.asStateFlow()

    private val _meteringState = MutableStateFlow(MeteringData())
    val meteringState: StateFlow<MeteringData> = _meteringState.asStateFlow()

    private val _visualizerMode = MutableStateFlow(VisualizerMode.SPECTRUM_AUTO_EQ)
    val visualizerMode: StateFlow<VisualizerMode> = _visualizerMode.asStateFlow()

    private val _selectedTab = MutableStateFlow(DspRackTab.LOUDNESS)
    val selectedTab: StateFlow<DspRackTab> = _selectedTab.asStateFlow()

    private val _tracks = MutableStateFlow<List<AudioTrackItem>>(emptyList())
    val tracks: StateFlow<List<AudioTrackItem>> = _tracks.asStateFlow()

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

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var activePlayer: Player? = null
    private var localFallbackPlayer: ExoPlayer? = null
    private var meteringCollectorJob: Job? = null
    private var positionTickerJob: Job? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _isPlaying.value = isPlaying
            if (!isPlaying) {
                persistCurrentPosition()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val p = activePlayer ?: return
            val dur = p.duration
            if (dur != C.TIME_UNSET && dur > 0) {
                _durationMs.value = dur
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = mediaItem?.mediaId ?: return
            val found = _tracks.value.find { it.id == id || it.uriString == id }
            if (found != null) {
                _currentTrack.value = found
            }
        }
    }

    init {
        viewModelScope.launch {
            autoEqState.collect { dspProcessor.updateAutoEqState(it) }
        }
        viewModelScope.launch {
            staticEqState.collect { dspProcessor.updateStaticEqState(it) }
        }
        viewModelScope.launch {
            dynamicsState.collect { dspProcessor.updateDynamicsState(it) }
        }

        connectPlayerController()
        setUiVisible(true)
        initializeLibraryAndDemoSets()
    }

    private fun connectPlayerController() {
        val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
        if (isRobolectric) {
            ensureLocalFallbackPlayer()
            return
        }
        try {
            val sessionToken = SessionToken(
                appContext,
                ComponentName(appContext, PlaybackService::class.java)
            )
            val future = MediaController.Builder(appContext, sessionToken).buildAsync()
            controllerFuture = future
            future.addListener(
                {
                    try {
                        val controller = future.get()
                        attachPlayer(controller)
                    } catch (_: Throwable) {
                        ensureLocalFallbackPlayer()
                    }
                },
                MoreExecutors.directExecutor()
            )
        } catch (_: Throwable) {
            ensureLocalFallbackPlayer()
        }
    }

    private fun ensureLocalFallbackPlayer() {
        if (activePlayer != null) return
        try {
            val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
            val renderersFactory = object : DefaultRenderersFactory(appContext) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean
                ): AudioSink {
                    return DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(true)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .setAudioProcessors(arrayOf(dspProcessor))
                        .build()
                }
            }
            val player = ExoPlayer.Builder(appContext, renderersFactory)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    true
                )
                .setUsePlatformDiagnostics(!isRobolectric)
                .build()
            localFallbackPlayer = player
            attachPlayer(player)
        } catch (_: Throwable) {
            // Ignored in headless JVM test environments where AudioTrack is mocked
        }
    }

    private fun attachPlayer(player: Player) {
        activePlayer?.removeListener(playerListener)
        activePlayer = player
        player.addListener(playerListener)
        _isPlaying.value = player.isPlaying
        val dur = player.duration
        if (dur != C.TIME_UNSET && dur > 0) {
            _durationMs.value = dur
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
                    if (p.isPlaying) {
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
        viewModelScope.launch {
            repository.saveTrackPosition(current.uriString, pos)
            _tracks.value = _tracks.value.map {
                if (it.uriString == current.uriString) it.copy(lastPositionMs = pos) else it
            }
        }
    }

    fun setVisualizerMode(mode: VisualizerMode) {
        _visualizerMode.value = mode
        dspProcessor.setUiVisible(_isUiActive.value)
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
        val current = workspaceState.value
        val presetModules = UiWorkspaceState.presetModulesFor(profile)
        val alwaysExpand = profile == UiWorkspaceProfile.HIFI_NERD
        saveWorkspace(
            current.copy(
                profile = profile,
                modules = presetModules,
                alwaysExpandExpertSliders = alwaysExpand
            )
        )
    }

    fun setModuleVisibility(moduleId: UiModuleId, visible: Boolean) {
        val current = workspaceState.value
        val updated = current.modules.map {
            if (it.id == moduleId) it.copy(visible = visible) else it
        }
        // Ensure at least one module stays visible so the screen is never empty
        val finalModules = if (updated.none { it.visible }) {
            updated.map { if (it.id == UiModuleId.TRANSPORT_PLAYER) it.copy(visible = true) else it }
        } else {
            updated
        }
        saveWorkspace(
            current.copy(
                profile = UiWorkspaceProfile.CUSTOM,
                modules = finalModules
            )
        )
    }

    fun setModuleSize(moduleId: UiModuleId, size: UiModuleSize) {
        val current = workspaceState.value
        val updated = current.modules.map {
            if (it.id == moduleId) it.copy(size = size) else it
        }
        saveWorkspace(
            current.copy(
                profile = UiWorkspaceProfile.CUSTOM,
                modules = updated
            )
        )
    }

    fun cycleModuleSize(moduleId: UiModuleId) {
        val current = workspaceState.value
        val existing = current.modules.find { it.id == moduleId }?.size ?: UiModuleSize.STANDARD
        val next = when (existing) {
            UiModuleSize.COMPACT -> UiModuleSize.STANDARD
            UiModuleSize.STANDARD -> UiModuleSize.EXPANDED
            UiModuleSize.EXPANDED -> UiModuleSize.COMPACT
        }
        setModuleSize(moduleId, next)
    }

    fun moveModule(fromIndex: Int, toIndex: Int) {
        val current = workspaceState.value
        val list = current.modules.toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        val item = list.removeAt(fromIndex)
        list.add(toIndex, item)
        saveWorkspace(
            current.copy(
                profile = UiWorkspaceProfile.CUSTOM,
                modules = list
            )
        )
    }

    fun moveVisibleModule(moduleId: UiModuleId, directionDelta: Int) {
        val current = workspaceState.value
        val list = current.modules.toMutableList()
        val fromIdx = list.indexOfFirst { it.id == moduleId }
        if (fromIdx == -1) return
        val targetIdx = (fromIdx + directionDelta).coerceIn(0, list.lastIndex)
        if (targetIdx == fromIdx) return
        moveModule(fromIdx, targetIdx)
    }

    fun updateWorkspacePreferences(
        accentTheme: StudioAccentTheme = workspaceState.value.accentTheme,
        alwaysExpandExpertSliders: Boolean = workspaceState.value.alwaysExpandExpertSliders,
        autoResumeDjSets: Boolean = workspaceState.value.autoResumeDjSets,
        showDspChainFooter: Boolean = workspaceState.value.showDspChainFooter
    ) {
        val current = workspaceState.value
        saveWorkspace(
            current.copy(
                accentTheme = accentTheme,
                alwaysExpandExpertSliders = alwaysExpandExpertSliders,
                autoResumeDjSets = autoResumeDjSets,
                showDspChainFooter = showDspChainFooter
            )
        )
    }

    fun resetWorkspaceAndDspDefaults() {
        applyWorkspaceProfile(UiWorkspaceProfile.BALANCED_CLUB)
        applyAutoEqPreset(AutoEqState.PRESET_CLUB_REFERENCE)
        applyStaticEqPreset(StaticEqState.PRESET_JBL_TUNE_210)
        applyDynamicsPreset(DynamicsState.PRESET_SET_AND_FORGET)
    }

    private fun saveWorkspace(newState: UiWorkspaceState) {
        viewModelScope.launch {
            repository.saveWorkspaceState(newState)
        }
    }

    // =========================================================================
    // DSP Layer 1: Auto-EQ Controls
    // =========================================================================
    fun toggleAutoEqEnabled(enabled: Boolean) {
        updateAutoEq(autoEqState.value.copy(enabled = enabled))
    }

    fun applyAutoEqPreset(presetName: String) {
        updateAutoEq(DspPreferencesRepository.buildAutoEqPreset(presetName))
    }

    fun updateAutoEqTargetBand(bandIndex: Int, offsetDb: Float) {
        val current = autoEqState.value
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
        maxDynamicBoostDb: Float = autoEqState.value.maxDynamicBoostDb,
        maxDynamicCutDb: Float = autoEqState.value.maxDynamicCutDb,
        spectralTiltDb: Float = autoEqState.value.spectralTiltDb,
        reactivitySpeedMs: Float = autoEqState.value.reactivitySpeedMs,
        bandFreezeDropDb: Float = autoEqState.value.bandFreezeDropDb
    ) {
        updateAutoEq(
            autoEqState.value.copy(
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
        dspProcessor.updateAutoEqState(newState)
        viewModelScope.launch {
            repository.saveAutoEqState(newState)
        }
    }

    // =========================================================================
    // DSP Layer 2: Static Parametric EQ Controls
    // =========================================================================
    fun toggleStaticEqEnabled(enabled: Boolean) {
        updateStaticEq(staticEqState.value.copy(enabled = enabled))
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
        val current = staticEqState.value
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
        dspProcessor.updateStaticEqState(newState)
        viewModelScope.launch {
            repository.saveStaticEqState(newState)
        }
    }

    // =========================================================================
    // DSP Layer 3: Dynamics (Pre-Gain, Sidechain AGC & Lookahead Limiter)
    // =========================================================================
    fun toggleDynamicsEnabled(enabled: Boolean) {
        updateDynamics(dynamicsState.value.copy(enabled = enabled))
    }

    fun applyDynamicsPreset(presetName: String) {
        updateDynamics(DspPreferencesRepository.buildDynamicsPreset(presetName))
    }

    fun updateDynamicsParameters(
        preGainDb: Float = dynamicsState.value.preGainDb,
        agcEnabled: Boolean = dynamicsState.value.agcEnabled,
        targetLoudnessDb: Float = dynamicsState.value.targetLoudnessDb,
        maxBoostDb: Float = dynamicsState.value.maxBoostDb,
        maxCutDb: Float = dynamicsState.value.maxCutDb,
        rmsWindowSeconds: Float = dynamicsState.value.rmsWindowSeconds,
        attackTimeMs: Float = dynamicsState.value.attackTimeMs,
        releaseTimeMs: Float = dynamicsState.value.releaseTimeMs,
        freezeThresholdDb: Float = dynamicsState.value.freezeThresholdDb,
        sidechainHpFreqHz: Float = dynamicsState.value.sidechainHpFreqHz,
        limiterEnabled: Boolean = dynamicsState.value.limiterEnabled,
        ceilingDb: Float = dynamicsState.value.ceilingDb,
        softKneeWidthDb: Float = dynamicsState.value.softKneeWidthDb,
        limiterLookaheadMs: Float = dynamicsState.value.limiterLookaheadMs,
        limiterReleaseMs: Float = dynamicsState.value.limiterReleaseMs
    ) {
        updateDynamics(
            dynamicsState.value.copy(
                presetName = DynamicsState.PRESET_CUSTOM,
                preGainDb = preGainDb.coerceIn(0.0f, 18.0f),
                agcEnabled = agcEnabled,
                targetLoudnessDb = targetLoudnessDb.coerceIn(-24.0f, -6.0f),
                maxBoostDb = maxBoostDb.coerceIn(0.0f, 18.0f),
                maxCutDb = maxCutDb.coerceIn(-12.0f, 0.0f),
                rmsWindowSeconds = rmsWindowSeconds.coerceIn(0.5f, 5.0f),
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
        dspProcessor.updateDynamicsState(newState)
        viewModelScope.launch {
            repository.saveDynamicsState(newState)
        }
    }

    // =========================================================================
    // Transport & DJ-Set Navigation (-1m, -15s, +15s, +1m)
    // =========================================================================
    fun togglePlayPause() {
        if (activePlayer == null) {
            ensureLocalFallbackPlayer()
        }
        val player = activePlayer ?: return
        if (player.mediaItemCount == 0 && _tracks.value.isNotEmpty()) {
            playTrack(_tracks.value.first())
            return
        }
        if (player.isPlaying) {
            player.pause()
            persistCurrentPosition()
        } else {
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0L)
            }
            player.play()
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

    fun playTrack(track: AudioTrackItem, resumeSavedPosition: Boolean = workspaceState.value.autoResumeDjSets) {
        if (activePlayer == null) {
            ensureLocalFallbackPlayer()
        }
        val player = activePlayer ?: return
        persistCurrentPosition()

        viewModelScope.launch {
            val savedPos = if (resumeSavedPosition) {
                repository.getTrackPosition(track.uriString)
            } else {
                0L
            }
            val startPos = if (track.durationMs > 5000L && savedPos in 1000L..(track.durationMs - 2000L)) {
                savedPos
            } else {
                0L
            }

            _currentTrack.value = track.copy(lastPositionMs = startPos)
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

            player.setMediaItem(item, startPos)
            player.prepare()
            player.play()
        }
    }

    fun skipToNextTrack() {
        val list = _tracks.value
        if (list.isEmpty()) return
        val current = _currentTrack.value
        val idx = list.indexOfFirst { it.uriString == current?.uriString }
        val nextIdx = if (idx in 0 until list.lastIndex) idx + 1 else 0
        playTrack(list[nextIdx])
    }

    fun skipToPreviousTrack() {
        val list = _tracks.value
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
            val combined = (savedList + generatedStems).distinctBy { it.uriString }.map { item ->
                val savedPos = repository.getTrackPosition(item.uriString)
                item.copy(lastPositionMs = savedPos)
            }
            withContext(Dispatchers.Main) {
                _tracks.value = combined
                if (_currentTrack.value == null && combined.isNotEmpty()) {
                    _currentTrack.value = combined.first()
                    _durationMs.value = combined.first().durationMs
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
        viewModelScope.launch(Dispatchers.IO) {
            val found = mutableListOf<AudioTrackItem>()
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION
            )
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
            try {
                appContext.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    selection,
                    null,
                    "${MediaStore.Audio.Media.DATE_ADDED} DESC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    while (cursor.moveToNext() && found.size < 200) {
                        val id = cursor.getLong(idCol)
                        val title = cursor.getString(titleCol) ?: "Track $id"
                        val artist = cursor.getString(artistCol) ?: "Local Media"
                        val duration = cursor.getLong(durCol).coerceAtLeast(0L)
                        val contentUri = ContentUris.withAppendedId(
                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            id
                        )
                        val savedPos = repository.getTrackPosition(contentUri.toString())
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
            } catch (_: SecurityException) {
            }
            if (found.isNotEmpty()) {
                mergeAndPersistTracks(found)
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
        val savedPos = repository.getTrackPosition(uri.toString())
        return AudioTrackItem(
            id = uri.toString(),
            uriString = uri.toString(),
            title = title,
            artistOrFolder = artist,
            durationMs = duration,
            lastPositionMs = savedPos
        )
    }

    private suspend fun mergeAndPersistTracks(newItems: List<AudioTrackItem>) {
        if (newItems.isEmpty()) return
        val merged = (newItems + _tracks.value).distinctBy { it.uriString }
        val serialized = merged.filter { !it.isBuiltInDemo }.joinToString(separator = "\n") { item ->
            "${item.uriString}\t${item.title.replace("\t", " ")}\t${item.artistOrFolder.replace("\t", " ")}\t${item.durationMs}"
        }
        repository.saveTrackListMeta(serialized)
        withContext(Dispatchers.Main) {
            _tracks.value = merged
            if (_currentTrack.value == null && merged.isNotEmpty()) {
                playTrack(merged.first())
            }
        }
    }

    private suspend fun loadPersistedTracks(): List<AudioTrackItem> {
        val raw = repository.getSavedTrackListMeta()
        if (raw.isBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size >= 4) {
                val uriStr = parts[0]
                val savedPos = repository.getTrackPosition(uriStr)
                AudioTrackItem(
                    id = uriStr,
                    uriString = uriStr,
                    title = parts[1],
                    artistOrFolder = parts[2],
                    durationMs = parts[3].toLongOrNull() ?: 0L,
                    lastPositionMs = savedPos
                )
            } else {
                null
            }
        }
    }

    private suspend fun ensureSynthesizedClubStems(): List<AudioTrackItem> {
        val stemDir = File(appContext.filesDir, "dsp_reference_stems").apply { mkdirs() }

        val stem1File = File(stemDir, "dub_techno_sub_test_32hz.wav")
        if (!stem1File.exists() || stem1File.length() < 40_000L) {
            writeSynthesizedClubWav(
                targetFile = stem1File,
                durationSeconds = 24,
                subFreqHz = 32.0,
                kickFreqHz = 68.0,
                mudBoost = 0.20,
                includeDjBreak = true
            )
        }

        val stem2File = File(stemDir, "boomy_warehouse_set_250hz.wav")
        if (!stem2File.exists() || stem2File.length() < 40_000L) {
            writeSynthesizedClubWav(
                targetFile = stem2File,
                durationSeconds = 20,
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
                lastPositionMs = repository.getTrackPosition(uri1),
                isBuiltInDemo = true
            ),
            AudioTrackItem(
                id = uri2,
                uriString = uri2,
                title = "Warehouse Over-Boom 250Hz Test",
                artistOrFolder = "Built-in Auto-EQ De-Mud Reference (20s)",
                durationMs = 20_000L,
                lastPositionMs = repository.getTrackPosition(uri2),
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

        FileOutputStream(targetFile).use { fos ->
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
        }
    }

    override fun onCleared() {
        persistCurrentPosition()
        activePlayer?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        localFallbackPlayer?.release()
        localFallbackPlayer = null
        super.onCleared()
    }
}
