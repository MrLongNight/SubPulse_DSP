package com.example

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.DspPreferencesRepository
import com.example.dsp.AutoEqState
import com.example.dsp.BiquadFilter
import com.example.dsp.CustomDspAudioProcessor
import com.example.dsp.DspMath
import com.example.dsp.DynamicsState
import com.example.dsp.StaticEqState
import com.example.dsp.UiModuleId
import com.example.dsp.UiModuleSize
import com.example.dsp.UiWorkspaceProfile
import com.example.dsp.UiWorkspaceState
import com.example.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("SubPulse DSP", appName)
    }

    @Test
    fun `dc blocker preserves 30Hz sub bass while removing pure dc offset`() {
        val filter = BiquadFilter()
        val sampleRate = 48000.0
        filter.configure(
            type = BiquadFilter.FilterType.DC_BLOCKER,
            frequencyHz = 3.0,
            sampleRateHz = sampleRate,
            immediate = true
        )

        val totalSamples = 48000
        var sumSqTail = 0.0
        var meanTail = 0.0
        val tailCount = 12000

        for (n in 0 until totalSamples) {
            val subSine = sin(2.0 * PI * 30.0 * n / sampleRate) * 0.8
            val inputWithDc = subSine + 0.5
            val out = filter.processLeft(inputWithDc)
            if (n >= totalSamples - tailCount) {
                sumSqTail += out * out
                meanTail += out
            }
        }

        val rmsOut = sqrt(sumSqTail / tailCount)
        val expectedRms = 0.8 / sqrt(2.0)
        val dcResidual = abs(meanTail / tailCount)

        assertTrue("30 Hz sub-bass RMS should be preserved (got $rmsOut vs $expectedRms)", rmsOut > expectedRms * 0.98)
        assertTrue("DC offset should be removed (got $dcResidual)", dcResidual < 0.05)
    }

    @Test
    fun `custom dsp processor enforces brickwall ceiling and processes 16bit pcm to float`() {
        val processor = CustomDspAudioProcessor()
        val dynState = DynamicsState(
            enabled = true,
            preGainDb = 12.0f,
            agcEnabled = true,
            targetLoudnessDb = -8.0f,
            ceilingDb = -0.5f,
            softKneeWidthDb = 2.0f,
            limiterLookaheadMs = 2.0f
        )
        processor.updateDynamicsState(dynState)
        processor.updateAutoEqState(AutoEqState(enabled = true))
        processor.updateStaticEqState(StaticEqState(enabled = true))
        processor.setUiVisible(true)

        val outFormat = processor.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        assertEquals(C.ENCODING_PCM_FLOAT, outFormat.encoding)
        assertEquals(2, outFormat.channelCount)

        val numFrames = 4096
        val inputBuf = ByteBuffer.allocateDirect(numFrames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until numFrames) {
            val wave = (sin(2.0 * PI * 40.0 * i / 48000.0) * 28000.0).toInt().toShort()
            inputBuf.putShort(wave)
            inputBuf.putShort(wave)
        }
        inputBuf.flip()

        processor.queueInput(inputBuf)
        val outBuf = processor.getOutput()
        assertTrue("Output buffer should contain processed float samples", outBuf.remaining() > 0)

        val ceilingLinear = DspMath.dbToLinear(dynState.ceilingDb) + 1e-4f
        var maxObservedAbs = 0f
        while (outBuf.remaining() >= 4) {
            val sample = outBuf.float
            val absSample = abs(sample)
            if (absSample > maxObservedAbs) {
                maxObservedAbs = absSample
            }
        }
        assertTrue(
            "No output sample ($maxObservedAbs) may exceed ceilingLinear ($ceilingLinear)",
            maxObservedAbs <= ceilingLinear
        )
    }

    @Test
    fun `modular workspace profiles and drag drop serialization preserve order size and visibility`() {
        val minimal = UiWorkspaceState.presetModulesFor(UiWorkspaceProfile.SUPER_MINIMAL)
        val hifi = UiWorkspaceState.presetModulesFor(UiWorkspaceProfile.HIFI_NERD)

        // Super Minimal hides dense meters & rack while keeping Transport & Compact Visualizer visible
        assertTrue(minimal.first().id == UiModuleId.TRANSPORT_PLAYER && minimal.first().visible)
        assertFalse(minimal.find { it.id == UiModuleId.DSP_RACK }!!.visible)

        // HiFi Nerd enables all 6 modules in Expanded/Standard sizes
        assertTrue(hifi.all { it.visible })
        assertEquals(UiModuleSize.EXPANDED, hifi.find { it.id == UiModuleId.DSP_RACK }!!.size)

        // Test drag-and-drop reordering + custom sizing serialization roundtrip
        val customOrder = hifi.reversed().mapIndexed { idx, cfg ->
            if (idx == 0) cfg.copy(size = UiModuleSize.COMPACT, visible = false) else cfg
        }
        val serialized = DspPreferencesRepository.serializeModules(customOrder)
        val restored = DspPreferencesRepository.deserializeModules(serialized, UiWorkspaceProfile.CUSTOM)

        assertEquals(customOrder.map { it.id }, restored.map { it.id })
        assertEquals(UiModuleSize.COMPACT, restored.first().size)
        assertFalse(restored.first().visible)
    }

    @Test
    fun `main activity launches and initializes dsp studio ui cleanly`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertTrue(activity != null)
            }
        }
    }

    @Test
    fun `playback service initializes exoplayer without wake lock security exception`() {
        val controller = org.robolectric.Robolectric.buildService(com.example.service.PlaybackService::class.java)
        val service = controller.create().get()
        assertTrue(service != null)
        controller.destroy()
    }

    @Test
    fun `default audio sink configures and processes 16bit pcm with custom dsp processor chain`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val processor = CustomDspAudioProcessor(outputFloatPcm = false)
        val chain = object : androidx.media3.common.audio.AudioProcessorChain {
            private val processors = arrayOf<androidx.media3.common.audio.AudioProcessor>(processor)
            override fun getAudioProcessors(): Array<androidx.media3.common.audio.AudioProcessor> = processors
            override fun applyPlaybackParameters(playbackParameters: androidx.media3.common.PlaybackParameters): androidx.media3.common.PlaybackParameters =
                playbackParameters
            override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean = false
            override fun getMediaDuration(playoutDuration: Long): Long = playoutDuration
            override fun getSkippedOutputFrameCount(): Long = 0L
        }
        val sink = androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(false)
            .setAudioProcessorChain(chain)
            .build()

        val format16 = androidx.media3.common.Format.Builder()
            .setSampleMimeType(androidx.media3.common.MimeTypes.AUDIO_RAW)
            .setPcmEncoding(C.ENCODING_PCM_16BIT)
            .setChannelCount(2)
            .setSampleRate(44100)
            .build()

        sink.configure(format16, 0, null)
        sink.play()

        val numFrames = 1024
        val inputBuf = ByteBuffer.allocateDirect(numFrames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until numFrames) {
            val s = (sin(2.0 * PI * 40.0 * i / 44100.0) * 16000.0).toInt().toShort()
            inputBuf.putShort(s)
            inputBuf.putShort(s)
        }
        inputBuf.flip()

        val handled = sink.handleBuffer(inputBuf, 0L, 1)
        assertTrue("DefaultAudioSink should accept 16-bit PCM processed buffer", handled || !inputBuf.hasRemaining())
    }

    @Test
    fun `exoplayer and player viewmodel prepare and play wav track without error`() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = com.example.ui.PlayerViewModel(app)
        val mainShadowLooper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())

        // Wait for IO coroutine initializeLibraryAndDemoSets to finish
        val deadline = System.currentTimeMillis() + 5000L
        while (vm.tracks.value.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
            mainShadowLooper.idle()
        }

        assertTrue("Tracks should be initialized", vm.tracks.value.isNotEmpty())
        val player = com.example.service.DspEngineHolder.getOrCreatePlayer(app)
        var capturedError: Throwable? = null
        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                capturedError = error
            }
        })

        vm.togglePlayPause()
        mainShadowLooper.idle()

        for (i in 0 until 25) {
            Thread.sleep(50)
            mainShadowLooper.idle()
            if (capturedError != null) break
        }

        if (capturedError != null) {
            throw AssertionError("ExoPlayer encountered playback error: ${capturedError?.message}", capturedError)
        }
        assertTrue("Player should have a media item loaded", player.mediaItemCount > 0)
        assertTrue(
            "Player playWhenReady should be true (suppression=${player.playbackSuppressionReason}, state=${player.playbackState})",
            player.playWhenReady
        )
        assertTrue("ViewModel isPlaying state should be true during active playback", vm.isPlaying.value)
        assertTrue("DSP metering should measure active signal above -60 dBFS", vm.meteringState.value.peakLeftDb > -59.0f)
    }
}
