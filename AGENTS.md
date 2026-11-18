# SubPulse DSP — Architecture & Audio Engineering Rules (AGENTS.md)

## 1. 100% Full-Range Signal Path (Sub-Bass Preservation)
- **NEVER** place a high-pass filter above 5 Hz in the audible audio path (`queueInput()`). Electronic music genres (House, Techno, Dub, Drum & Bass, Ambient) rely on fundamental sub-bass energy between **20 Hz and 45 Hz**.
- Only a **1st-order 3 Hz DC-Blocker** (`BiquadFilter.FilterType.DC_BLOCKER`) is permitted at Stage 0 of the audible chain to remove pure DC offset without introducing phase shift or attenuation in the 20–40 Hz punch region.
- High-pass filters (`sidechainHpFreqHz`, 20–180 Hz) are strictly restricted to the **inaudible sidechain detector branch** of the K-Weighted AGC so heavy sub-bass kicks do not cause broadband gain pumping.

## 2. Strict Prohibition of Android `audiofx` APIs
- **NEVER** import or instantiate `android.media.audiofx.Equalizer`, `android.media.audiofx.LoudnessEnhancer`, `android.media.audiofx.DynamicsProcessing`, or `android.media.audiofx.Visualizer`.
- Those system effects vary across OEM firmware, introduce multiband crossover phase smearing, or require `android.permission.RECORD_AUDIO`.
- All DSP processing, True-Peak/RMS dBFS metering, and 2048-sample Radix-2 Cooley-Tukey FFT spectrum analysis **MUST** run inside `CustomDspAudioProcessor` (`androidx.media3.common.audio.AudioProcessor`) operating on 32-bit floating-point stereo PCM frames with 64-bit `Double` internal filter state.

## 3. Zero-Allocation Audio Thread (`queueInput`)
- Inside `CustomDspAudioProcessor.queueInput(inputBuffer: ByteBuffer)`, **NEVER** allocate heap objects, boxed primitives, collections, or new `FloatArray`/`DoubleArray` instances.
- All lookahead ring buffers, FFT windows, bit-reversal tables, trig lookup tables, and metering scratch arrays must be pre-allocated during `onConfigure()` / initialization and reused in-place to prevent GC pauses and audio dropouts.

## 4. Three Strictly Decoupled DSP Layers
Do not merge or simplify any of the three independent DSP stages:
1. **Stage 1 — 5-Band Dynamic Auto-EQ (Spectral Balancer):** Measures per-band running RMS energy (32 Hz, 75 Hz, 250 Hz, 1200 Hz, 10000 Hz) relative to broadband RMS, compares against `targetBandOffsetsDb` + `spectralTiltDb`, applies **DJ Break/Kill Freeze** (`bandFreezeDropDb`) so intentional DJ bass kills fade smoothly toward `0.0 dB` instead of boosting noise, and applies asymmetric attack/release smoothing (4x faster cuts for resonances than boosts).
2. **Stage 2 — 5-Band Parametric Static EQ:** Full 64-bit biquad cascade (`LOW_SHELF`, `PEAKING`, `HIGH_SHELF`) with per-sample coefficient smoothing to eliminate zipper noise during live slider drags, including hardware compensation presets such as *JBL Tune 210 Hardware-Fix*.
3. **Stage 3 & 4 — Pre-Gain, K-Weighted Sidechain AGC & True-Stereo Lookahead Brickwall Limiter:** Makeup `preGainDb` followed by a K-weighted + high-pass sidechain RMS detector with **DJ Break Freeze** (`freezeThresholdDb`), feeding a `tanh` soft-knee saturator and pre-allocated lookahead ring-buffer true-stereo brickwall limiter at `ceilingDb`.

## 5. Sleep & Background CPU Optimization
- When the UI leaves the foreground (`Lifecycle.Event.ON_STOP` -> `setUiVisible(false)`), Stage 5 (2048-point FFT, 64-band log mapping, oscilloscope capture, and `SharedFlow` emissions) **MUST** be completely bypassed in `CustomDspAudioProcessor`, and Compose Canvas redraw loops must pause for 0% wasted background CPU/battery usage.
