package com.example.data.animation

import com.example.domain.model.SfxCueSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Generates synchronized 44.1 kHz 16-bit mono/stereo PCM WAV audio containing
 * ambient synth progression background music and frame-accurate procedural SFX cues.
 */
@Singleton
class AudioSynthesizer @Inject constructor() {

    companion object {
        const val SAMPLE_RATE = 44_100
    }

    suspend fun synthesizeSoundtrackWav(
        outputWav: File,
        durationSeconds: Float,
        musicMood: String,
        sfxCues: List<SfxCueSpec>
    ): File = withContext(Dispatchers.Default) {
        outputWav.parentFile?.mkdirs()
        val totalSamples = (durationSeconds.coerceIn(0.5f, 60f) * SAMPLE_RATE).toInt()
        val mixBuffer = DoubleArray(totalSamples)

        // 1. Background music layer (soft harmonic chord arpeggio)
        if (!musicMood.equals("none", ignoreCase = true)) {
            val chordRoots = when (musicMood.lowercase()) {
                "cinematic_pad" -> doubleArrayOf(130.81, 146.83, 164.81, 196.00) // C3, D3, E3, G3
                "ambient_pulse" -> doubleArrayOf(220.00, 261.63, 293.66, 329.63) // A3, C4, D4, E4
                else -> doubleArrayOf(261.63, 329.63, 392.00, 440.00)            // C4, E4, G4, A4
            }
            val barLengthSec = 2.5
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / SAMPLE_RATE
                val barIdx = ((t / barLengthSec).toInt()) % chordRoots.size
                val root = chordRoots[barIdx]
                val barPhase = (t % barLengthSec) / barLengthSec
                val pulseEnv = 0.55 + 0.45 * sin(2.0 * PI * 2.0 * t)
                val edgeFade = (minOf(t / 0.4, (durationSeconds - t) / 0.6)).coerceIn(0.0, 1.0)
                val tone = 0.6 * sin(2.0 * PI * root * t) +
                    0.28 * sin(2.0 * PI * (root * 1.5) * t) +
                    0.12 * sin(2.0 * PI * (root * 2.0) * t) * (1.0 - barPhase * 0.3)
                mixBuffer[i] += tone * 0.14 * pulseEnv * edgeFade
            }
        }

        // 2. Synchronized Sound Effects
        var noiseState = 0x5A17C9E3L
        sfxCues.forEach { cue ->
            val startSample = (cue.atSec * SAMPLE_RATE).toInt().coerceIn(0, totalSamples - 1)
            val sfxLen = when (cue.type.lowercase()) {
                "whoosh" -> (0.38 * SAMPLE_RATE).toInt()
                "chime" -> (0.55 * SAMPLE_RATE).toInt()
                "impact" -> (0.28 * SAMPLE_RATE).toInt()
                "pop" -> (0.14 * SAMPLE_RATE).toInt()
                else -> (0.12 * SAMPLE_RATE).toInt() // footstep
            }
            val gain = cue.gain.coerceIn(0f, 1f).toDouble()

            for (k in 0 until sfxLen) {
                val dst = startSample + k
                if (dst >= totalSamples) break
                val localT = k.toDouble() / SAMPLE_RATE
                val frac = k.toDouble() / sfxLen.toDouble()
                val sample = when (cue.type.lowercase()) {
                    "whoosh" -> {
                        noiseState = (noiseState * 1103515245L + 12345L) and 0x7FFFFFFFL
                        val white = (noiseState.toDouble() / 0x3FFFFFFF) - 1.0
                        val bellEnv = sin(PI * frac)
                        white * bellEnv * 0.35
                    }
                    "chime" -> {
                        val env = exp(-localT * 6.5)
                        (0.65 * sin(2.0 * PI * 880.0 * localT) + 0.35 * sin(2.0 * PI * 1318.5 * localT)) * env * 0.45
                    }
                    "impact" -> {
                        val env = exp(-localT * 14.0)
                        val freq = 140.0 * exp(-localT * 8.0) + 45.0
                        sin(2.0 * PI * freq * localT) * env * 0.55
                    }
                    "pop" -> {
                        val env = exp(-localT * 26.0)
                        val freq = 520.0 * (1.0 - frac * 0.55)
                        sin(2.0 * PI * freq * localT) * env * 0.45
                    }
                    else -> { // footstep
                        val env = exp(-localT * 32.0)
                        sin(2.0 * PI * 98.0 * localT) * env * 0.4
                    }
                }
                mixBuffer[dst] += sample * gain
            }
        }

        // Write 16-bit PCM mono WAV header + samples
        writeWav16BitMono(outputWav, mixBuffer)
        outputWav
    }

    private fun writeWav16BitMono(file: File, samples: DoubleArray) {
        val numSamples = samples.size
        val byteRate = SAMPLE_RATE * 2
        val dataSize = numSamples * 2
        val chunkSize = 36 + dataSize

        BufferedOutputStream(FileOutputStream(file)).use { out ->
            fun writeAscii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
            fun writeIntLE(v: Int) {
                out.write(v and 0xFF)
                out.write((v ushr 8) and 0xFF)
                out.write((v ushr 16) and 0xFF)
                out.write((v ushr 24) and 0xFF)
            }
            fun writeShortLE(v: Int) {
                out.write(v and 0xFF)
                out.write((v ushr 8) and 0xFF)
            }

            writeAscii("RIFF")
            writeIntLE(chunkSize)
            writeAscii("WAVE")
            writeAscii("fmt ")
            writeIntLE(16) // PCM subchunk size
            writeShortLE(1) // PCM format
            writeShortLE(1) // Mono
            writeIntLE(SAMPLE_RATE)
            writeIntLE(byteRate)
            writeShortLE(2) // Block align
            writeShortLE(16) // Bits per sample
            writeAscii("data")
            writeIntLE(dataSize)

            val pcmBytes = ByteArray(dataSize)
            for (i in 0 until numSamples) {
                val clamped = samples[i].coerceIn(-0.98, 0.98)
                val s = (clamped * 32767.0).toInt().toShort().toInt()
                pcmBytes[i * 2] = (s and 0xFF).toByte()
                pcmBytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
            }
            out.write(pcmBytes)
        }
    }
}
