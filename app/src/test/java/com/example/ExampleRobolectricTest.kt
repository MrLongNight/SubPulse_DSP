package com.example

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.DspPreferencesRepository
import com.example.diagnostics.DeveloperDiagnostics
import com.example.dsp.AutoEqState
import com.example.dsp.BiquadFilter
import com.example.dsp.CustomDspAudioProcessor
import com.example.dsp.DspMath
import com.example.dsp.DspRackTab
import com.example.dsp.OutputMeterStatus
import com.example.dsp.dspRackTabsFor
import com.example.dsp.dspRackTabsFor
import com.example.dsp.DynamicsState
import com.example.dsp.StaticEqState
import com.example.dsp.SetAudioAnalyzer
import com.example.dsp.SetNormalizationIntensity
import com.example.dsp.SetAnalysisResult
import com.example.dsp.UiModuleId
import com.example.dsp.UiModuleSize
import com.example.dsp.UiWorkspaceProfile
import com.example.dsp.UiWorkspaceState
import com.example.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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
    fun `dBFS conversion reports calibrated values below old minus 60 dB floor`() {
        assertEquals(0.0f, DspMath.linearAmplitudeToDbfs(1.0), 0.001f)
        assertEquals(-20.0f, DspMath.linearAmplitudeToDbfs(0.1), 0.01f)
        assertEquals(3.5218f, DspMath.linearAmplitudeToDbfs(1.5), 0.01f)
        assertEquals(-80.0f, DspMath.linearAmplitudeToDbfs(0.0001, minDb = -100.0f), 0.01f)
        assertEquals(-96.0f, DspMath.linearAmplitudeToDbfs(0.0), 0.0f)
    }

    @Test
    fun `nubia Z2462N receives only a modest three decibel AGC loudness compensation`() {
        assertEquals(
            3.0f,
            DspMath.deviceLoudnessCompensationDb("nubia", "nubia", "Z2462N"),
            0.001f
        )
        assertEquals(
            3.0f,
            DspMath.deviceLoudnessCompensationDb("unknown", "NUBIA", "Z2462N"),
            0.001f
        )
        assertEquals(
            0.0f,
            DspMath.deviceLoudnessCompensationDb("Samsung", "Samsung", "Z2462N"),
            0.001f
        )
        assertEquals(
            0.0f,
            DspMath.deviceLoudnessCompensationDb("nubia", "nubia", "NX729J"),
            0.001f
        )
    }

    @Test
    fun `AGC target gain respects peak headroom before boost and cut limits`() {
        val quietTrackGain = DspMath.calculateAgcTargetGainDb(
            targetLoudnessDb = -14.5,
            measuredLoudnessDb = -22.5,
            maxHeadroomSafeGainDb = 3.0,
            maxBoostDb = 6.0,
            maxCutDb = -12.0
        )
        assertEquals(3.0, quietTrackGain, 0.0001)

        val loudTrackGain = DspMath.calculateAgcTargetGainDb(
            targetLoudnessDb = -14.5,
            measuredLoudnessDb = -8.0,
            maxHeadroomSafeGainDb = 0.0,
            maxBoostDb = 6.0,
            maxCutDb = -12.0
        )
        assertEquals(-6.5, loudTrackGain, 0.0001)

        val extremeQuietGain = DspMath.calculateAgcTargetGainDb(
            targetLoudnessDb = -14.5,
            measuredLoudnessDb = -50.0,
            maxHeadroomSafeGainDb = 30.0,
            maxBoostDb = 6.0,
            maxCutDb = -12.0
        )
        assertEquals(6.0, extremeQuietGain, 0.0001)
    }

    @Test
    fun `default playback configuration keeps tonal processing neutral`() {
        val autoEq = AutoEqState()
        val staticEq = StaticEqState()
        val dynamics = DynamicsState()

        assertFalse("Dynamic spectral correction is opt-in by default", autoEq.enabled)
        assertFalse("Static EQ is bypassed by default", staticEq.enabled)
        assertTrue("Flat EQ preset contains no gain changes", staticEq.bands.all { it.gainDb == 0.0f })
        assertTrue("Broadband level matching stays enabled", dynamics.enabled && dynamics.agcEnabled)
        assertEquals(-14.5f, dynamics.targetLoudnessDb, 0.001f)
        assertEquals(-1.0f, dynamics.ceilingDb, 0.001f)
    }

    @Test
    fun `developer diagnostics scrub local media paths and retain readable event details`() {
        DeveloperDiagnostics.record(
            "test",
            "failed to open content://media/external/audio/123 file:///storage/emulated/0/Music/private-set.flac"
        )
        val exported = DeveloperDiagnostics.exportText("Unit test diagnostics")
        assertTrue(exported.contains("Unit test diagnostics"))
        assertTrue(exported.contains("[media-uri]"))
        assertTrue(exported.contains("[storage-path]"))
        assertFalse(exported.contains("content://media/external/audio/123"))
        assertFalse(exported.contains("private-set.flac"))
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

        // Minimal home has only the player, one output meter and one entry point for sound tuning.
        assertEquals(
            setOf(UiModuleId.TRANSPORT_PLAYER, UiModuleId.PRECISION_METER, UiModuleId.DSP_RACK),
            minimal.filter { it.visible }.map { it.id }.toSet()
        )
        assertEquals(UiModuleSize.COMPACT, minimal.find { it.id == UiModuleId.DSP_RACK }!!.size)
        assertFalse(minimal.find { it.id == UiModuleId.TRACK_LIBRARY }!!.visible)
        assertFalse(minimal.find { it.id == UiModuleId.VISUALIZER }!!.visible)
        assertFalse(minimal.find { it.id == UiModuleId.QUICK_DSP_STRIP }!!.visible)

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
    fun `compact sound controls expose only level and tracks destinations`() {
        assertEquals(
            listOf(DspRackTab.LOUDNESS, DspRackTab.LIBRARY),
            dspRackTabsFor(UiModuleSize.COMPACT)
        )
        assertEquals(DspRackTab.entries, dspRackTabsFor(UiModuleSize.STANDARD))
    }

    @Test
    fun `output meter status distinguishes safe output from limiter activity and overload`() {
        val safe = com.example.dsp.MeteringData(
            peakLeftDb = -5.0f,
            peakRightDb = -6.0f
        )
        assertEquals(OutputMeterStatus.HEADROOM_OK, DspMath.outputMeterStatus(safe))
        assertEquals(
            OutputMeterStatus.PEAK_PROTECTION_ACTIVE,
            DspMath.outputMeterStatus(safe.copy(limiterGainReductionDb = -1.2f))
        )
        assertEquals(
            OutputMeterStatus.HIGH_PEAK_BEFORE_PROTECTION,
            DspMath.outputMeterStatus(safe.copy(preLimiterClipLeft = true))
        )
        assertEquals(
            OutputMeterStatus.OUTPUT_ABOVE_ZERO,
            DspMath.outputMeterStatus(safe.copy(peakRightDb = 0.0f))
        )
    }

    @Test
    fun `output meter uses post limiter peaks and reports pre limiter clipping separately`() {
        val metering = com.example.dsp.MeteringData(
            peakLeftDb = -7.13f,
            peakRightDb = -7.85f,
            preLimiterPeakLeftDb = 1.8f,
            preLimiterPeakRightDb = -0.5f,
            preLimiterClipLeft = false,
            preLimiterClipRight = false
        )

        assertEquals(-7.13f, DspMath.outputPeakDbfs(metering), 0.001f)
        assertFalse(DspMath.hasPreLimiterClipping(metering))

        val clippedInput = metering.copy(preLimiterClipRight = true)
        assertEquals(-7.13f, DspMath.outputPeakDbfs(clippedInput), 0.001f)
        assertTrue(DspMath.hasPreLimiterClipping(clippedInput))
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
            throw AssertionError("ExoPlayer encountered playback error: ${capturedError.message}", capturedError)
        }
        assertTrue("Player should have a media item loaded", player.mediaItemCount > 0)
        assertTrue(
            "Player playWhenReady should be true (suppression=${player.playbackSuppressionReason}, state=${player.playbackState})",
            player.playWhenReady
        )
        assertTrue("ViewModel isPlaying state should be true during active playback", vm.isPlaying.value)
        assertTrue("DSP metering should measure active signal above -60 dBFS", vm.meteringState.value.peakLeftDb > -59.0f)
    }

    @Test
    fun `default settings boost quiet passages and prevent overdrive on hot 0dBFS dj drops`() {
        val processor = CustomDspAudioProcessor(outputFloatPcm = true)
        val defaultDyn = DynamicsState()
        processor.updateAutoEqState(AutoEqState())
        processor.updateStaticEqState(StaticEqState())
        processor.updateDynamicsState(defaultDyn)
        processor.setUiVisible(true)

        val sr = 48000
        processor.configure(AudioFormat(sr, 2, C.ENCODING_PCM_16BIT))

        // Phase 1: Quiet DJ passage (-20 dBFS, ~0.10 amplitude) for 1.5 seconds -> AGC should boost
        val quietFrames = sr + (sr / 2)
        val quietBuf = ByteBuffer.allocateDirect(quietFrames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until quietFrames) {
            val t = i.toDouble() / sr
            val sig = (sin(2.0 * PI * 40.0 * t) * 0.06 + sin(2.0 * PI * 400.0 * t) * 0.04)
            val s = (sig * 32767.0).toInt().toShort()
            quietBuf.putShort(s)
            quietBuf.putShort(s)
        }
        quietBuf.flip()
        processor.queueInput(quietBuf)
        processor.getOutput()
        val gainDuringQuiet = processor.meteringFlow.replayCache.lastOrNull()?.currentAgcGainDb ?: 0f
        assertTrue("AGC should actively boost quiet DJ passage (got $gainDuringQuiet dB)", gainDuringQuiet > 1.0f)

        // Phase 2: Sudden hot 0 dBFS drop (full-scale sub-bass + kick + synth) for 0.5 seconds
        // Verify fast headroom guard pulls AGC gain down and output never clips ceilingDb
        val hotFrames = sr / 2
        val hotBuf = ByteBuffer.allocateDirect(hotFrames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until hotFrames) {
            val t = i.toDouble() / sr
            val sig = (sin(2.0 * PI * 36.0 * t) * 0.55 + sin(2.0 * PI * 80.0 * t) * 0.30 + sin(2.0 * PI * 1200.0 * t) * 0.14)
                .coerceIn(-0.99, 0.99)
            val s = (sig * 32767.0).toInt().toShort()
            hotBuf.putShort(s)
            hotBuf.putShort(s)
        }
        hotBuf.flip()
        processor.queueInput(hotBuf)
        val hotOut = processor.getOutput()

        val ceilingLinear = DspMath.dbToLinear(defaultDyn.ceilingDb) + 1e-4f
        var maxHotPeak = 0f
        while (hotOut.remaining() >= 4) {
            val sample = abs(hotOut.float)
            if (sample > maxHotPeak) maxHotPeak = sample
        }

        val gainDuringHotDrop = processor.meteringFlow.replayCache.lastOrNull()?.currentAgcGainDb ?: 0f
        assertTrue(
            "Fast headroom guard should reduce AGC gain on hot drops (quiet=$gainDuringQuiet dB -> hot=$gainDuringHotDrop dB)",
            gainDuringHotDrop < gainDuringQuiet
        )
        assertTrue(
            "No sample during hot drop ($maxHotPeak) may exceed default ceiling ($ceilingLinear)",
            maxHotPeak <= ceilingLinear
        )
    }

    @Test
    fun `5-band metering distinguishes bass-only overdrive from upper frequency bands`() {
        val processor = CustomDspAudioProcessor(outputFloatPcm = true)
        processor.updateAutoEqState(AutoEqState(enabled = false))
        processor.updateStaticEqState(StaticEqState(enabled = false))
        processor.updateDynamicsState(
            DynamicsState(
                enabled = true,
                preGainDb = 12.0f,
                agcEnabled = false,
                limiterEnabled = true,
                ceilingDb = -0.2f
            )
        )
        processor.setUiVisible(true)
        processor.setDetailedVisualizationEnabled(true)

        val sr = 48000
        processor.configure(AudioFormat(sr, 2, C.ENCODING_PCM_16BIT))

        // Feed a pure 35 Hz sub-bass sine at 0.85 amplitude (+12 dB preGain drives pre-limiter > +10 dBFS in 32Hz/75Hz bands)
        val numFrames = sr / 2
        val buf = ByteBuffer.allocateDirect(numFrames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until numFrames) {
            val t = i.toDouble() / sr
            val subOnly = sin(2.0 * PI * 35.0 * t) * 0.85
            val s = (subOnly * 32767.0).toInt().toShort()
            buf.putShort(s)
            buf.putShort(s)
        }
        buf.flip()
        processor.queueInput(buf)
        processor.getOutput()

        val telemetry = processor.meteringFlow.replayCache.lastOrNull()
        assertTrue("Telemetry should be emitted when UI is visible", telemetry != null)
        val data = telemetry!!

        assertTrue(
            "Pre-limiter peak (${data.preLimiterPeakLeftDb} dBFS) should indicate overdrive > 0 dBFS",
            data.preLimiterPeakLeftDb > 3.0f
        )
        assertTrue(
            "32 Hz sub-bass band (${data.bandPeakDb[0]} dBFS) should report > 0 dBFS overload",
            data.bandPeakDb[0] > 0.0f
        )
        assertTrue(
            "1.2 kHz mid band (${data.bandPeakDb[3]} dBFS) should remain well below 0 dBFS when only sub-bass overdrives",
            data.bandPeakDb[3] < -12.0f
        )
        assertTrue(
            "10 kHz high band (${data.bandPeakDb[4]} dBFS) should remain well below 0 dBFS when only sub-bass overdrives",
            data.bandPeakDb[4] < -20.0f
        )
        assertTrue("Left pre-limiter channel should be flagged at or above 0 dBFS", data.preLimiterClipLeft)
        assertTrue("Right pre-limiter channel should be flagged at or above 0 dBFS", data.preLimiterClipRight)
    }

    @Test
    fun `wired headset media button key event and intent toggle play and pause reliably`() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = com.example.ui.PlayerViewModel(app)
        val mainShadowLooper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())

        val deadline = System.currentTimeMillis() + 5000L
        while (vm.tracks.value.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
            mainShadowLooper.idle()
        }
        assertTrue("Tracks should be loaded", vm.tracks.value.isNotEmpty())
        val player = com.example.service.DspEngineHolder.getOrCreatePlayer(app)
        player.pause()
        mainShadowLooper.idle()

        // 1. Simulate wired headset inline button press (KEYCODE_HEADSETHOOK) via MEDIA_BUTTON Intent -> starts playback
        val downIntent = android.content.Intent(android.content.Intent.ACTION_MEDIA_BUTTON).apply {
            putExtra(
                android.content.Intent.EXTRA_KEY_EVENT,
                android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_HEADSETHOOK)
            )
        }
        val handledStart = com.example.service.DspEngineHolder.handleMediaButtonIntent(downIntent)
        mainShadowLooper.idle()
        assertTrue("KEYCODE_HEADSETHOOK intent should be handled", handledStart)
        assertTrue("Player playWhenReady should become true after headset button press", player.playWhenReady)

        // 2. Simulate second wired headset button press (KEYCODE_HEADSETHOOK) -> pauses playback
        val handledPause = com.example.service.DspEngineHolder.dispatchMediaKeyEvent(android.view.KeyEvent.KEYCODE_HEADSETHOOK)
        mainShadowLooper.idle()
        assertTrue("Second KEYCODE_HEADSETHOOK should be handled", handledPause)
        assertFalse("Player playWhenReady should become false after second headset button press", player.playWhenReady)
    }

    @Test
    fun `set analysis calculates one fixed gain for the complete continuous set`() {
        val analyzer = SetAudioAnalyzer(totalFrames = 48_000L)
        val samples = FloatArray(48_000 * 2) { 0.1f }
        analyzer.addPcm(samples, channelCount = 2)

        val result = analyzer.finish(SetNormalizationIntensity.MID)

        assertEquals(128, result.waveform.size)
        assertEquals(0.2f, result.waveform.first(), 0.002f)
        assertEquals(0.2f, result.waveform.last(), 0.002f)
        assertEquals(-20.0f, result.rmsDbfs, 0.02f)
        assertEquals(-20.0f, result.peakDbfs, 0.02f)
        assertEquals(6.0f, result.fixedGainDb, 0.02f)
        assertEquals(-14.0f, result.normalizedRmsDbfs, 0.02f)
        assertEquals(-14.0f, result.normalizedPeakDbfs, 0.02f)
    }

    @Test
    fun `set analysis limits fixed gain by the whole set peak ceiling`() {
        val analyzer = SetAudioAnalyzer(totalFrames = 100L)
        val samples = FloatArray(200) { 0.01f }
        samples[80] = 0.95f
        samples[81] = 0.95f
        analyzer.addPcm(samples, channelCount = 2)

        val result = analyzer.finish(SetNormalizationIntensity.EXTREME)

        assertEquals(-1.0f, result.normalizedPeakDbfs, 0.02f)
        assertTrue("The whole-set gain must respect the peak ceiling", result.fixedGainDb < 1.0f)
    }

    @Test
    fun `set analysis intensity changes loudness target without changing peak safety`() {
        fun analyze(intensity: SetNormalizationIntensity): SetAnalysisResult {
            val analyzer = SetAudioAnalyzer(totalFrames = 1000L)
            analyzer.addPcm(FloatArray(2000) { 0.05f }, channelCount = 2)
            return analyzer.finish(intensity)
        }

        val soft = analyze(SetNormalizationIntensity.SOFT)
        val mid = analyze(SetNormalizationIntensity.MID)
        val extreme = analyze(SetNormalizationIntensity.EXTREME)

        assertTrue(soft.fixedGainDb < mid.fixedGainDb)
        assertTrue(mid.fixedGainDb < extreme.fixedGainDb)
        assertTrue(extreme.normalizedPeakDbfs <= -1.0f + 0.02f)
    }


    @Test
    fun `set analysis refuses to calculate normalization before the entire set was analyzed`() {
        val analyzer = SetAudioAnalyzer(totalFrames = 100L)
        analyzer.addPcm(FloatArray(100) { 0.1f }, channelCount = 1)

        assertThrows(IllegalStateException::class.java) {
            analyzer.finish(SetNormalizationIntensity.MID)
        }
    }


    @Test
    fun `fixed set gain applies the same gain without live AGC`() {
        val processor = CustomDspAudioProcessor()
        processor.updateDynamicsState(
            DynamicsState(enabled = false, agcEnabled = false, limiterEnabled = false)
        )
        processor.setFixedSetGainDb(6.0f)
        processor.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))

        val input = ByteBuffer.allocateDirect(4096 * 4).order(ByteOrder.nativeOrder())
        var inputSumSquares = 0.0
        repeat(4096) { frame ->
            val sample = (0.1 * sin(2.0 * PI * 1000.0 * frame / 48000.0))
            val quantized = (sample * 32767.0).toInt().toShort()
            input.putShort(quantized)
            input.putShort(quantized)
            val normalized = quantized.toDouble() / 32768.0
            inputSumSquares += normalized * normalized * 2.0
        }
        input.flip()

        processor.queueInput(input)
        val output = processor.getOutput()
        var sumSquares = 0.0
        var count = 0
        while (output.remaining() >= 4) {
            val sample = output.float.toDouble()
            sumSquares += sample * sample
            count++
        }

        val inputRms = sqrt(inputSumSquares / (4096.0 * 2.0))
        val outputRms = sqrt(sumSquares / count)
        val measuredGain = outputRms / inputRms
        assertTrue("Fixed +6 dB gain should apply a constant ~1.995x amplitude factor", measuredGain in 1.90..2.08)
    }

}
