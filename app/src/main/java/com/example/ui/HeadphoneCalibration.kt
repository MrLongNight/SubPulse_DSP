package com.example.ui

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Subjective output-level comparison. The generated tone is digitally bounded;
 * this is not an SPL meter and cannot determine the acoustic level at the eardrum.
 */
@Composable
fun HeadphoneCalibrationDialog(onDismiss: () -> Unit) {
    var gainIndex by remember { mutableIntStateOf(0) }
    val gainsDb = listOf(0, 3, 6, 9)
    val player = remember { CalibrationTonePlayer() }

    DisposableEffect(Unit) {
        onDispose { player.release() }
    }

    AlertDialog(
        onDismissRequest = {
            player.stop()
            onDismiss()
        },
        title = { Text("Kopfhörer-Test") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("JBL 210 · Vergleich mit konstantem 1-kHz-Testton")
                Text("Verstärkung: +${gainsDb[gainIndex]} dB", style = MaterialTheme.typography.titleMedium)
                Slider(
                    value = gainIndex.toFloat(),
                    onValueChange = {
                        player.stop()
                        gainIndex = it.roundToInt().coerceIn(0, gainsDb.lastIndex)
                    },
                    valueRange = 0f..3f,
                    steps = 2
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    gainsDb.forEachIndexed { index, db ->
                        TextButton(onClick = {
                            player.stop()
                            gainIndex = index
                        }) { Text("+$db") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { player.play(gainsDb[gainIndex]) }) { Text("Testton abspielen") }
                    OutlinedButton(onClick = { player.stop() }) { Text("Stopp") }
                }
                Text(
                    "Der Testton startet mit niedrigem Pegel und läuft kurz. Lautstärke zuerst am Telefon niedrig einstellen. " +
                        "Bei unangenehmer Lautstärke sofort stoppen. Nicht bei hoher Lautstärke testen.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "Hinweis: Das Ergebnis ist ein Hörvergleich, keine Messung in dB SPL. " +
                        "Es ermittelt weder die tatsächliche Lautstärke am Ohr noch garantiert es Verzerrungsfreiheit des analogen Ausgangs.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                player.stop()
                onDismiss()
            }) { Text("Schließen") }
        }
    )
}

private class CalibrationTonePlayer {
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var track: AudioTrack? = null
    @Volatile private var generation = 0

    fun play(gainDb: Int) {
        val request = synchronized(this) { ++generation }
        executor.execute {
            if (request != generation) return@execute
            val sampleRate = 48_000
            val frames = sampleRate * 2
            val amplitude = (0.0631 * Math.pow(10.0, gainDb / 20.0)).coerceAtMost(0.18)
            val pcm = ShortArray(frames * 2)
            for (frame in 0 until frames) {
                val sample = (sin(2.0 * PI * 1_000.0 * frame / sampleRate) * amplitude * Short.MAX_VALUE)
                    .roundToInt().toShort()
                pcm[frame * 2] = sample
                pcm[frame * 2 + 1] = sample
            }
            val minBuffer = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) return@execute
            val audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuffer, pcm.size * 2))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track = audioTrack
            if (request != generation) {
                track = null
                audioTrack.release()
                return@execute
            }
            try {
                audioTrack.write(pcm, 0, pcm.size)
                audioTrack.play()
                var elapsedMs = 0
                while (elapsedMs < 2_100 && request == generation) {
                    Thread.sleep(50)
                    elapsedMs += 50
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally {
                if (track === audioTrack) track = null
                audioTrack.release()
            }
        }
    }

    fun stop() {
        synchronized(this) { generation++ }
        val active = track
        try {
            active?.pause()
            active?.flush()
        } catch (_: IllegalStateException) {
            // Track may have completed and released on the playback worker.
        }
    }

    fun release() {
        stop()
        executor.shutdownNow()
    }
}
