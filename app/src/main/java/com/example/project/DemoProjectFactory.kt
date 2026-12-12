package com.example.project

import android.content.Context
import com.example.cdg.CdgColor
import com.example.cdg.CdgConstants
import com.example.lyrics.LyricParsers
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.sin

/**
 * Generates a real 44.1kHz 16-bit stereo PCM WAV backing track and loads a real LRC
 * through [LyricParsers] for the built-in offline demo project.
 */
object DemoProjectFactory {

    private const val DEMO_WAV_NAME = "demo_neon_midnight.wav"
    private const val SAMPLE_RATE = 44100
    private const val DURATION_SEC = 24

    val DEMO_LRC = """
        [ti:Neon Midnight]
        [ar:Studio Synth & Duet]
        [al:CD+G Demo Sessions]
        [by:CD+G Editor Studio]
        [length:00:24]
        [offset:0]

        [00:05.00]M: <00:05.00>Lights <00:05.50>come <00:06.00>up <00:06.50>on <00:07.00>Neon <00:07.60>Ave
        [00:08.50]M: <00:08.50>Retro <00:09.10>pixels <00:09.80>ride <00:10.40>the <00:10.90>wave
        [00:12.00]F: <00:12.00>Sing <00:12.60>along <00:13.30>in <00:13.80>stereo <00:14.60>gold
        [00:15.50]D: <00:15.50>Every <00:16.20>lyric <00:16.90>crystal <00:17.80>bold!
        [00:19.00]
        [00:20.00]D: <00:20.00>Press <00:20.50>Play, <00:21.10>Wipe, <00:21.70>and <00:22.20>Create!
    """.trimIndent()

    fun createDemoProject(context: Context): CdgProject {
        val wavFile = File(context.filesDir, DEMO_WAV_NAME)
        if (!wavFile.exists() || wavFile.length() < 1000L) {
            writeSynthWav(wavFile)
        }

        val parsed = LyricParsers.parseLrc(DEMO_LRC)

        // Create a retro pixel equalizer badge graphic layer that appears during the instrumental break
        val eqLayerPixels = ByteArray(CdgConstants.PIXEL_COUNT) { 0 }
        for (bar in 0 until 12) {
            val bx = 66 + bar * 14
            val barHeight = 16 + ((bar * 7) % 24)
            val color = if (bar % 2 == 0) 2 else 3
            for (y in (176 - barHeight) until 176) {
                for (x in bx until bx + 10) {
                    eqLayerPixels[y * CdgConstants.SCREEN_WIDTH + x] = color.toByte()
                }
            }
        }

        val paletteShift = CdgColor.defaultStudioPalette().toMutableList().apply {
            this[12] = CdgColor(2, 5, 8)
            this[13] = CdgColor(10, 3, 14)
        }

        return CdgProject(
            title = parsed.metadata.title.ifBlank { "Neon Midnight" },
            artist = parsed.metadata.artist.ifBlank { "Studio Synth & Duet" },
            album = parsed.metadata.album,
            creator = parsed.metadata.creator,
            durationMs = DURATION_SEC * 1000L,
            audioFilePath = wavFile.absolutePath,
            audioFileName = DEMO_WAV_NAME,
            sourceMode = SourceMode.NEW_PROJECT,
            palette = CdgColor.defaultStudioPalette(),
            paletteEvents = listOf(
                PaletteEvent(
                    timeMs = 11_800L,
                    colors = paletteShift,
                    fadeDurationMs = 600,
                    cycleSteps = 6,
                    cycleIntervalMs = 200
                )
            ),
            lyricLines = parsed.lines,
            graphicLayers = listOf(
                GraphicLayerItem(
                    timeMs = 18_900L,
                    durationMs = 1_100L,
                    name = "Retro EQ Break",
                    pixelsIndexed = eqLayerPixels,
                    transition = GraphicTransition.BLINDS,
                    transitionDurationMs = 400
                )
            )
        )
    }

    private fun writeSynthWav(file: File) {
        val numSamples = SAMPLE_RATE * DURATION_SEC
        val dataBytes = numSamples * 4 // 16-bit stereo
        val out = ByteArray(44 + dataBytes)

        // RIFF WAV header
        fun putAscii(offset: Int, s: String) {
            for (i in s.indices) out[offset + i] = s[i].code.toByte()
        }
        fun putIntLE(offset: Int, v: Int) {
            out[offset] = (v and 0xFF).toByte()
            out[offset + 1] = ((v ushr 8) and 0xFF).toByte()
            out[offset + 2] = ((v ushr 16) and 0xFF).toByte()
            out[offset + 3] = ((v ushr 24) and 0xFF).toByte()
        }
        fun putShortLE(offset: Int, v: Int) {
            out[offset] = (v and 0xFF).toByte()
            out[offset + 1] = ((v ushr 8) and 0xFF).toByte()
        }

        putAscii(0, "RIFF")
        putIntLE(4, 36 + dataBytes)
        putAscii(8, "WAVE")
        putAscii(12, "fmt ")
        putIntLE(16, 16) // PCM chunk size
        putShortLE(20, 1) // PCM format
        putShortLE(22, 2) // Stereo
        putIntLE(24, SAMPLE_RATE)
        putIntLE(28, SAMPLE_RATE * 4)
        putShortLE(32, 4)
        putShortLE(34, 16)
        putAscii(36, "data")
        putIntLE(40, dataBytes)

        // 120 BPM (0.5s per beat) synth-pop progression (Am - F - C - G) with kick/snare transients for onset detection!
        val bassFreqs = doubleArrayOf(110.0, 87.31, 130.81, 98.0)
        val chordRoots = doubleArrayOf(220.0, 174.61, 261.63, 196.0)

        for (i in 0 until numSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            val beatIdx = (t / 0.5).toInt()
            val beatPhase = (t % 0.5) / 0.5
            val chordIdx = (beatIdx / 4) % 4

            val bass = sin(2.0 * PI * bassFreqs[chordIdx] * t) * 0.25
            val pad1 = sin(2.0 * PI * chordRoots[chordIdx] * t) * 0.14
            val pad2 = sin(2.0 * PI * chordRoots[chordIdx] * 1.25 * t) * 0.10
            val pad3 = sin(2.0 * PI * chordRoots[chordIdx] * 1.5 * t) * 0.10

            // Kick/click transient on each beat for crisp waveform & Smart Snap onset peaks
            val kickEnv = if (beatPhase < 0.12) (1.0 - beatPhase / 0.12) else 0.0
            val kick = sin(2.0 * PI * (60.0 + 120.0 * kickEnv) * beatPhase) * kickEnv * 0.45

            // Subtle stereo shimmer
            val leadFreq = chordRoots[chordIdx] * (if (beatIdx % 2 == 0) 2.0 else 1.5)
            val leadEnv = if (beatPhase < 0.35) (1.0 - beatPhase / 0.35) else 0.0
            val lead = sin(2.0 * PI * leadFreq * t) * leadEnv * 0.12

            val fadeOut = if (t > DURATION_SEC - 1.5) ((DURATION_SEC - t) / 1.5).coerceIn(0.0, 1.0) else 1.0
            val l = ((bass + pad1 + pad2 + kick + lead * 0.8) * fadeOut).coerceIn(-0.98, 0.98)
            val r = ((bass + pad1 + pad3 + kick + lead * 1.1) * fadeOut).coerceIn(-0.98, 0.98)

            val sL = (l * 32767.0).toInt().coerceIn(-32768, 32767)
            val sR = (r * 32767.0).toInt().coerceIn(-32768, 32767)
            val pos = 44 + i * 4
            putShortLE(pos, sL)
            putShortLE(pos + 2, sR)
        }

        FileOutputStream(file).use { it.write(out) }
    }
}
