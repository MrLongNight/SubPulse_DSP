package com.example.dsp

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.max

/**
 * Decodes a complete compressed audio file in bounded chunks and calculates one fixed gain.
 * Decoded PCM is discarded after each chunk; no hour-long PCM buffer is retained.
 */
object SetAudioFileAnalyzer {

    fun analyze(
        context: Context,
        uri: Uri,
        intensity: SetNormalizationIntensity = SetNormalizationIntensity.MID,
        shouldCancel: () -> Boolean = { Thread.currentThread().isInterrupted }
    ): SetAnalysisResult? {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        return try {
            extractor.setDataSource(context, uri, null)
            val audioTrackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null

            val sourceFormat = extractor.getTrackFormat(audioTrackIndex)
            val mime = sourceFormat.getString(MediaFormat.KEY_MIME) ?: return null
            if (!sourceFormat.containsKey(MediaFormat.KEY_DURATION) ||
                !sourceFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)
            ) return null

            val durationUs = sourceFormat.getLong(MediaFormat.KEY_DURATION)
            val sourceRate = sourceFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            if (durationUs <= 0L || sourceRate <= 0) return null

            val expectedFrames = max(1L, durationUs * sourceRate / 1_000_000L)
            val analyzer = SetAudioAnalyzer(expectedFrames, waveformBucketCount = 128)
            extractor.selectTrack(audioTrackIndex)
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(sourceFormat, null, null, 0)
            decoder.start()

            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false
            var outputRate = sourceRate
            var outputChannels = sourceFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = android.media.AudioFormat.ENCODING_PCM_16BIT

            while (!outputEnded) {
                check(!shouldCancel()) { "Set analysis cancelled" }

                if (!inputEnded) {
                    val inputIndex = decoder.dequeueInputBuffer(10_000L)
                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex) ?: error("Decoder input buffer unavailable")
                        inputBuffer.clear()
                        val size = extractor.readSampleData(inputBuffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(
                                inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputEnded = true
                        } else {
                            val presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                            decoder.queueInputBuffer(inputIndex, 0, size, presentationTimeUs, 0)
                            extractor.advance()
                        }
                    }
                }

                when (val outputIndex = decoder.dequeueOutputBuffer(info, 10_000L)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = decoder.outputFormat
                        outputRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        outputChannels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (outputIndex >= 0) {
                        if (info.size > 0) {
                            val outputBuffer = decoder.getOutputBuffer(outputIndex)
                                ?: error("Decoder output buffer unavailable")
                            outputBuffer.position(info.offset)
                            outputBuffer.limit(info.offset + info.size)
                            val pcm = outputBuffer.slice().order(ByteOrder.LITTLE_ENDIAN)
                            val samples = when (pcmEncoding) {
                                android.media.AudioFormat.ENCODING_PCM_FLOAT -> {
                                    val count = pcm.remaining() / 4
                                    FloatArray(count) { pcm.float }
                                }
                                android.media.AudioFormat.ENCODING_PCM_16BIT -> {
                                    val count = pcm.remaining() / 2
                                    FloatArray(count) { pcm.short / 32768.0f }
                                }
                                else -> error("Unsupported decoded PCM encoding: $pcmEncoding")
                            }
                            if (outputChannels > 0 && samples.isNotEmpty()) {
                                analyzer.addPcm(samples, outputChannels)
                            }
                        }
                        outputEnded = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        decoder.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }

            analyzer.finish(intensity, allowPartial = true)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }
}
