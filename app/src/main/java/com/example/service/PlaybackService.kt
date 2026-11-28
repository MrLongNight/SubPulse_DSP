package com.example.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.dsp.CustomDspAudioProcessor
import com.example.dsp.DspMath
import com.example.ui.MainActivity

/**
 * Shared singleton bridge ensuring that the MediaSessionService, hardware headset media buttons,
 * and PlayerViewModel share a single deterministic [ExoPlayer], [MediaSession], and
 * [CustomDspAudioProcessor] instance without IPC deadlocks or dual-AudioSink conflicts.
 */
@OptIn(UnstableApi::class)
object DspEngineHolder {
    val processor: CustomDspAudioProcessor = CustomDspAudioProcessor(outputFloatPcm = false)
    @Volatile private var globalLoudnessEnhancer: LoudnessEnhancer? = null

    /**
     * Try Android's global output-mix effect first so supported devices can apply the
     * compensation beyond SubPulse. If the OEM rejects session 0, fall back to SubPulse DSP.
     */
    @Synchronized
    fun updateOutputRoute(context: Context) {
        val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val headphonesConnected = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLE_HEADSET -> true
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> {
                    val name = device.productName.toString().lowercase()
                    name.isNotBlank() &&
                        listOf("speaker", "soundbar", "partybox", "boombox", "homepod", "echo")
                            .none(name::contains)
                }
                else -> false
            }
        }
        val compensation = if (headphonesConnected) {
            DspMath.deviceLoudnessCompensationDb(
                manufacturer = Build.MANUFACTURER,
                brand = Build.BRAND,
                model = Build.MODEL
            )
        } else 0.0f

        if (compensation > 0.0f) {
            val globalApplied = runCatching {
                val effect = globalLoudnessEnhancer ?: LoudnessEnhancer(0).also {
                    globalLoudnessEnhancer = it
                }
                check(effect.hasControl()) { "Global output-mix effect control unavailable" }
                effect.setTargetGain((compensation * 100.0f).toInt())
                effect.setEnabled(true)
                true
            }.getOrElse {
                releaseGlobalLoudnessEnhancer()
                false
            }
            // Avoid double gain: local DSP compensation is disabled when the global mix effect works.
            processor.setDeviceLoudnessCompensationDb(if (globalApplied) 0.0f else compensation)
        } else {
            releaseGlobalLoudnessEnhancer()
            processor.setDeviceLoudnessCompensationDb(0.0f)
        }
    }

    @Synchronized
    private fun releaseGlobalLoudnessEnhancer() {
        runCatching {
            globalLoudnessEnhancer?.setEnabled(false)
            globalLoudnessEnhancer?.release()
        }
        globalLoudnessEnhancer = null
    }

    @Synchronized
    fun clearOutputCompensation() {
        releaseGlobalLoudnessEnhancer()
        processor.setDeviceLoudnessCompensationDb(0.0f)
    }

    @Volatile
    private var sharedPlayer: ExoPlayer? = null

    @Volatile
    private var sharedMediaSession: MediaSession? = null

    @Volatile
    var onTogglePlayPauseAction: (() -> Unit)? = null

    @Volatile
    var onPlayAction: (() -> Unit)? = null

    @Volatile
    var onPauseAction: (() -> Unit)? = null

    @Volatile
    var onNextTrackAction: (() -> Unit)? = null

    @Volatile
    var onPreviousTrackAction: (() -> Unit)? = null

    @Synchronized
    fun getOrCreatePlayer(context: Context): ExoPlayer {
        val existing = sharedPlayer
        if (existing != null) return existing

        val appContext = context.applicationContext
        val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

        val dspProcessorChain = object : androidx.media3.common.audio.AudioProcessorChain {
            private val processors = arrayOf<androidx.media3.common.audio.AudioProcessor>(processor)

            override fun getAudioProcessors(): Array<androidx.media3.common.audio.AudioProcessor> = processors

            override fun applyPlaybackParameters(
                playbackParameters: androidx.media3.common.PlaybackParameters
            ): androidx.media3.common.PlaybackParameters = playbackParameters

            override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean = false

            override fun getMediaDuration(playoutDuration: Long): Long = playoutDuration

            override fun getSkippedOutputFrameCount(): Long = 0L
        }

        val renderersFactory = object : DefaultRenderersFactory(appContext) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessorChain(dspProcessorChain)
                    .build()
            }
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val created = ExoPlayer.Builder(appContext, renderersFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setUsePlatformDiagnostics(!isRobolectric)
            .build()

        sharedPlayer = created
        return created
    }

    /**
     * Handles hardware wired/wireless headset media key codes (`KEYCODE_HEADSETHOOK`,
     * `KEYCODE_MEDIA_PLAY_PAUSE`, `KEYCODE_MEDIA_PLAY`, `KEYCODE_MEDIA_PAUSE`,
     * `KEYCODE_MEDIA_NEXT`, `KEYCODE_MEDIA_PREVIOUS`).
     * Returns true if the keyCode was recognized and handled.
     */
    fun dispatchMediaKeyEvent(keyCode: Int): Boolean {
        val player = sharedPlayer
        return when (keyCode) {
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                val toggleHook = onTogglePlayPauseAction
                if (toggleHook != null) {
                    toggleHook.invoke()
                } else if (player != null) {
                    val active = player.isPlaying ||
                        (player.playWhenReady && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING))
                    if (active) {
                        player.pause()
                    } else {
                        if (player.playbackState == Player.STATE_IDLE) player.prepare()
                        else if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
                        player.playWhenReady = true
                        player.play()
                    }
                }
                true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                val playHook = onPlayAction
                if (playHook != null) {
                    playHook.invoke()
                } else if (player != null) {
                    if (player.playbackState == Player.STATE_IDLE) player.prepare()
                    else if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
                    player.playWhenReady = true
                    player.play()
                }
                true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP -> {
                val pauseHook = onPauseAction
                if (pauseHook != null) {
                    pauseHook.invoke()
                } else {
                    player?.pause()
                }
                true
            }
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                onNextTrackAction?.invoke()
                true
            }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                onPreviousTrackAction?.invoke()
                true
            }
            else -> false
        }
    }

    /**
     * Extracts a [KeyEvent] from a `MEDIA_BUTTON` [Intent] and dispatches it on `ACTION_DOWN`.
     */
    fun handleMediaButtonIntent(intent: Intent?): Boolean {
        if (intent == null || intent.action != Intent.ACTION_MEDIA_BUTTON) return false
        @Suppress("DEPRECATION")
        val keyEvent: KeyEvent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
        }
        if (keyEvent != null) {
            if (keyEvent.action == KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                return dispatchMediaKeyEvent(keyEvent.keyCode)
            }
            return true
        }
        return false
    }

    private fun buildSessionPendingIntent(context: Context): PendingIntent {
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildForwardingSessionPlayer(delegate: ExoPlayer): Player {
        return object : ForwardingPlayer(delegate) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands()
                    .buildUpon()
                    .add(Player.COMMAND_PLAY_PAUSE)
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    Player.COMMAND_PLAY_PAUSE,
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun play() {
                val playHook = onPlayAction
                if (playHook != null) {
                    playHook.invoke()
                } else {
                    if (delegate.playbackState == Player.STATE_IDLE) {
                        delegate.prepare()
                    } else if (delegate.playbackState == Player.STATE_ENDED) {
                        delegate.seekTo(0L)
                    }
                    delegate.playWhenReady = true
                    super.play()
                }
            }

            override fun pause() {
                val pauseHook = onPauseAction
                if (pauseHook != null) {
                    pauseHook.invoke()
                } else {
                    super.pause()
                }
            }

            override fun seekToNext() {
                val nextHook = onNextTrackAction
                if (nextHook != null) nextHook.invoke() else super.seekToNext()
            }

            override fun seekToNextMediaItem() {
                val nextHook = onNextTrackAction
                if (nextHook != null) nextHook.invoke() else super.seekToNextMediaItem()
            }

            override fun seekToPrevious() {
                val prevHook = onPreviousTrackAction
                if (prevHook != null) prevHook.invoke() else super.seekToPrevious()
            }

            override fun seekToPreviousMediaItem() {
                val prevHook = onPreviousTrackAction
                if (prevHook != null) prevHook.invoke() else super.seekToPreviousMediaItem()
            }
        }
    }

    /**
     * Ensures an active [MediaSession] is registered with the Android OS so wired 3.5mm / USB-C
     * headset inline buttons (`KEYCODE_HEADSETHOOK` / `KEYCODE_MEDIA_PLAY_PAUSE`) are routed
     * to SubPulse DSP immediately on app startup.
     */
    @Synchronized
    fun ensureMediaSession(context: Context): MediaSession? {
        val existing = sharedMediaSession
        if (existing != null) return existing

        val appContext = context.applicationContext
        val player = getOrCreatePlayer(appContext)
        val forwardingPlayer = buildForwardingSessionPlayer(player)
        val pendingIntent = buildSessionPendingIntent(appContext)

        val callback = object : MediaSession.Callback {
            override fun onMediaButtonEvent(
                session: MediaSession,
                controllerInfo: MediaSession.ControllerInfo,
                mediaButtonIntent: Intent
            ): Boolean {
                if (handleMediaButtonIntent(mediaButtonIntent)) {
                    return true
                }
                return super.onMediaButtonEvent(session, controllerInfo, mediaButtonIntent)
            }
        }

        val created = runCatching {
            MediaSession.Builder(appContext, forwardingPlayer)
                .setSessionActivity(pendingIntent)
                .setCallback(callback)
                .build()
        }.getOrNull()

        sharedMediaSession = created
        return created
    }

    @Synchronized
    fun getOrCreateMediaSession(
        service: MediaSessionService,
        sessionActivityPendingIntent: PendingIntent
    ): MediaSession? {
        return ensureMediaSession(service.applicationContext)
    }

    @Synchronized
    fun releaseMediaSession(session: MediaSession?) {
        if (session != null && session === sharedMediaSession) {
            try {
                session.release()
            } catch (_: Throwable) {
            }
            sharedMediaSession = null
        }
    }
}

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private lateinit var audioManager: AudioManager
    private val outputDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            DspEngineHolder.updateOutputRoute(this@PlaybackService)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            DspEngineHolder.updateOutputRoute(this@PlaybackService)
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.registerAudioDeviceCallback(outputDeviceCallback, null)
        DspEngineHolder.updateOutputRoute(this)
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = DspEngineHolder.getOrCreateMediaSession(this, sessionActivityPendingIntent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (DspEngineHolder.handleMediaButtonIntent(intent)) {
            return START_STICKY
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession ?: DspEngineHolder.ensureMediaSession(applicationContext)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0 || player.playbackState == Player.STATE_ENDED) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        audioManager.unregisterAudioDeviceCallback(outputDeviceCallback)
        DspEngineHolder.clearOutputCompensation()
        DspEngineHolder.releaseMediaSession(mediaSession)
        mediaSession = null
        super.onDestroy()
    }
}
