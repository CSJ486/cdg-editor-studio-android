package com.example

import com.example.lyrics.EncodingDetector
import com.example.lyrics.LrcExporter
import com.example.lyrics.LyricFormat
import com.example.lyrics.LyricParsers
import com.example.lyrics.LyricVoice
import com.example.lyrics.TextEncodingOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricParsersTest {

    @Test
    fun `lrc parses tags multiple timestamps voices clear line and positive offset`() {
        val lrc = """
            [ti:Starlight]
            [ar:Retro Band]
            [al:Volume 1]
            [by:Editor]
            [length:03:15]
            [offset:500]
            [00:02.00][00:10.000]M: Hello world
            [00:05.50]F: Second line
            [00:07.00]
            [00:08.5]D: Together now
            Bad line without tag
        """.trimIndent()

        val result = LyricParsers.parseLrc(lrc)
        assertEquals(LyricFormat.LRC, result.format)
        assertEquals("Starlight", result.metadata.title)
        assertEquals("Retro Band", result.metadata.artist)
        assertEquals("Volume 1", result.metadata.album)
        assertEquals(195_000L, result.metadata.lengthMs)
        assertEquals(500L, result.metadata.offsetMs)
        assertEquals(1, result.badLines.size)

        // 5 entries: [00:02] shifted -500 -> 1500ms, [00:05.50] -> 5000ms, [00:07] clear -> 6500ms, [00:08.5] -> 8000ms, [00:10] -> 9500ms
        assertEquals(5, result.lines.size)
        assertEquals(1500L, result.lines[0].startMs)
        assertEquals(LyricVoice.MALE, result.lines[0].voice)
        assertEquals("Hello world", result.lines[0].text)
        assertTrue(result.lines[0].hasEstimatedTiming)

        assertEquals(LyricVoice.FEMALE, result.lines[1].voice)
        assertTrue(result.lines[2].isClearLine)
        assertEquals(6500L, result.lines[2].startMs)
        assertEquals(LyricVoice.DUET, result.lines[3].voice)
        assertEquals(9500L, result.lines[4].startMs)
    }

    @Test
    fun `enhanced lrc parses inline word timings without estimated flag`() {
        val lrc = "[00:12.00]<00:12.00>Sing <00:12.50>with <00:13.00>me"
        val res = LyricParsers.parseLrc(lrc)
        assertEquals(LyricFormat.ENHANCED_LRC, res.format)
        assertEquals(1, res.lines.size)
        val line = res.lines.first()
        assertEquals(3, line.syllables.size)
        assertFalse(line.hasEstimatedTiming)
        assertEquals(12000L, line.syllables[0].startMs)
        assertEquals(12500L, line.syllables[1].startMs)
        assertEquals(13000L, line.syllables[2].startMs)
    }

    @Test
    fun `srt parser handles multi-line cues and html tags`() {
        val srt = """
            1
            00:00:01,500 --> 00:00:04,000
            <i>First</i> line

            2
            00:00:05,000 --> 00:00:07,250
            F: Second line
        """.trimIndent()
        val res = LyricParsers.parse(srt, "test.srt")
        assertEquals(LyricFormat.SRT, res.format)
        assertEquals(2, res.lines.size)
        assertEquals(1500L, res.lines[0].startMs)
        assertEquals(4000L, res.lines[0].endMs)
        assertEquals("First line", res.lines[0].text)
        assertEquals(LyricVoice.FEMALE, res.lines[1].voice)
    }

    @Test
    fun `vtt parser handles webvtt cues and inline karaoke timestamps`() {
        val vtt = """
            WEBVTT

            00:01.000 --> 00:03.500
            <00:01.000>Neon <00:02.000>lights
        """.trimIndent()
        val res = LyricParsers.parse(vtt, "test.vtt")
        assertEquals(LyricFormat.VTT, res.format)
        assertEquals(1, res.lines.size)
        assertEquals(2, res.lines[0].syllables.size)
        assertEquals(1000L, res.lines[0].syllables[0].startMs)
        assertEquals(2000L, res.lines[0].syllables[1].startMs)
    }

    @Test
    fun `ass parser handles k and kf karaoke tags`() {
        val ass = """
            [Script Info]
            Title: Karaoke Test
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:02.00,0:00:05.00,Male,,0,0,0,,{\k50}Hel{\kf100}lo
        """.trimIndent()
        val res = LyricParsers.parse(ass, "test.ass")
        assertEquals(LyricFormat.ASS, res.format)
        assertEquals("Karaoke Test", res.metadata.title)
        assertEquals(1, res.lines.size)
        val line = res.lines[0]
        assertEquals(LyricVoice.MALE, line.voice)
        assertEquals(2, line.syllables.size)
        assertEquals(2000L, line.syllables[0].startMs)
        assertEquals(2500L, line.syllables[0].endMs)
        assertEquals(2500L, line.syllables[1].startMs)
        assertEquals(3500L, line.syllables[1].endMs)
    }

    @Test
    fun `ultrastar parser supports comma decimals gap bpm formula and P1 P2 duets`() {
        val txt = """
            #TITLE:Synth Dream
            #ARTIST:Duo
            #BPM:150,0
            #GAP:1000,5
            P1
            : 0 4 60 Hel
            * 4 4 62 lo
            -
            P2
            : 8 4 64 World
            E
        """.trimIndent()
        // ms = 1000.5 + beat * 15000 / 150 = 1000.5 + beat * 100
        val res = LyricParsers.parse(txt, "song.txt")
        assertEquals(LyricFormat.ULTRASTAR, res.format)
        assertEquals(2, res.lines.size)
        assertEquals(LyricVoice.MALE, res.lines[0].voice)
        assertEquals(1001L, res.lines[0].startMs)
        assertEquals(1801L, res.lines[0].endMs)
        assertEquals(LyricVoice.FEMALE, res.lines[1].voice)
        assertEquals(1801L, res.lines[1].startMs)
    }

    @Test
    fun `plain text parser creates untimed lines`() {
        val res = LyricParsers.parse("Line one\n\nM: Line two", "lyrics.txt")
        assertEquals(LyricFormat.PLAIN_TEXT, res.format)
        assertEquals(2, res.lines.size)
        assertFalse(res.lines[0].isTimed)
        assertEquals(LyricVoice.MALE, res.lines[1].voice)
    }

    @Test
    fun `encoding detector detects utf16 and utf8`() {
        val sample = "[ti:Café]\n[00:01.00]Bonjour"
        val utf16Bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + sample.toByteArray(Charsets.UTF_16LE)
        val (decoded, detected) = EncodingDetector.decodeBytes(utf16Bytes, TextEncodingOption.AUTO)
        assertEquals(TextEncodingOption.UTF_16LE, detected)
        assertTrue(decoded.contains("Café"))
    }

    @Test
    fun `lrc exporter roundtrips enhanced lrc`() {
        val lrc = "[ti:Roundtrip]\n[00:01.00]M: <00:01.00>Hi <00:01.50>there"
        val parsed = LyricParsers.parseLrc(lrc)
        val exported = LrcExporter.export(parsed.metadata, parsed.lines, enhanced = true)
        val reparsed = LyricParsers.parseLrc(exported)
        assertEquals("Roundtrip", reparsed.metadata.title)
        assertEquals(LyricFormat.ENHANCED_LRC, reparsed.format)
        assertEquals(1000L, reparsed.lines[0].syllables[0].startMs)
        assertEquals(1500L, reparsed.lines[0].syllables[1].startMs)
    }
}
