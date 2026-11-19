package com.example.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.dsp.CustomDspAudioProcessor
import com.example.ui.MainActivity

/**
 * Shared singleton bridge ensuring that the MediaSessionService and PlayerViewModel
 * share a single deterministic [ExoPlayer] and [CustomDspAudioProcessor] instance
 * without IPC deadlocks or dual-AudioSink conflicts.
 */
@OptIn(UnstableApi::class)
object DspEngineHolder {
    val processor: CustomDspAudioProcessor = CustomDspAudioProcessor(outputFloatPcm = false)

    @Volatile
    private var sharedPlayer: ExoPlayer? = null

    @Volatile
    private var sharedMediaSession: MediaSession? = null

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
            .setAudioAttributes(audioAttributes, false)
            .setHandleAudioBecomingNoisy(false)
            .setWakeMode(C.WAKE_MODE_NONE)
            .setUsePlatformDiagnostics(!isRobolectric)
            .build()

        sharedPlayer = created
        return created
    }

    @Synchronized
    fun getOrCreateMediaSession(
        service: MediaSessionService,
        sessionActivityPendingIntent: PendingIntent
    ): MediaSession? {
        val player = getOrCreatePlayer(service.applicationContext)
        try {
            sharedMediaSession?.release()
        } catch (_: Throwable) {
        }
        sharedMediaSession = null

        val created = runCatching {
            MediaSession.Builder(service, player)
                .setSessionActivity(sessionActivityPendingIntent)
                .build()
        }.getOrNull()
        sharedMediaSession = created
        return created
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

    override fun onCreate() {
        super.onCreate()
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

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0 || player.playbackState == Player.STATE_ENDED) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        DspEngineHolder.releaseMediaSession(mediaSession)
        mediaSession = null
        super.onDestroy()
    }
}
