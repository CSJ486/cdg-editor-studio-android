package com.example

import com.example.cdg.CdgConstants
import com.example.cdg.CdgPacket
import com.example.lyrics.LyricLine
import com.example.lyrics.LyricSyllable
import com.example.tools.BinCueExporter
import com.example.tools.CdgDoctor
import com.example.tools.Mp4AspectRatio
import com.example.tools.Mp4ExportConfig
import com.example.tools.Mp4Exporter
import com.example.tools.Mp4FrameRatePreset
import com.example.tools.Mp4ResolutionPreset
import com.example.tools.SmartSnapEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsAndExportsTest {

    @Test
    fun `smart snap aligns syllables within window to audio onsets`() {
        val line = LyricLine(
            id = "1",
            text = "Hello world",
            startMs = 1000L,
            endMs = 2200L,
            syllables = listOf(
                LyricSyllable("Hello ", 1020L, 1500L, isEstimated = true),
                LyricSyllable("world", 1560L, 2100L, isEstimated = true)
            )
        )
        val onsets = listOf(500L, 1000L, 1500L, 2500L)
        val snapped = SmartSnapEngine.snapToOnsets(listOf(line), onsets, maxSnapWindowMs = 100L)
        assertEquals(2, snapped.snappedSyllablesCount)
        assertEquals(1000L, snapped.updatedLines[0].syllables[0].startMs)
        assertEquals(1500L, snapped.updatedLines[0].syllables[1].startMs)
        assertFalse(snapped.updatedLines[0].syllables[0].isEstimated)
    }

    @Test
    fun `cdg doctor detects and repairs bad packets and out of bounds tiles`() {
        val badPkt = CdgPacket.fromRaw(ByteArray(24) { 0x11 }) // invalid command 0x11 != 0x09
        val outOfBoundsTile = CdgPacket.tileBlock(0, 1, row = 25, col = 55, pixelRows = IntArray(12))
        val stream = listOf(badPkt, outOfBoundsTile, CdgPacket.memoryPreset(0))

        val report = CdgDoctor.diagnose(stream, audioDurationMs = 10_000L)
        assertEquals(listOf(0), report.badPacketIndices)
        assertEquals(listOf(1), report.offScreenTileIndices)
        assertFalse(report.isHealthy)

        val repaired = CdgDoctor.repair(stream, audioDurationMs = 10_000L)
        assertEquals(3000, repaired.size)
        assertTrue(repaired[0].isEmpty)
        assertTrue(repaired[1].isEmpty)
        assertEquals(CdgConstants.INSTR_MEMORY_PRESET, repaired[2].instruction)
    }

    @Test
    fun `bin cue exporter generates TRACK 01 CDG and 96-byte subcode block`() {
        val cue = BinCueExporter.generateCueText("test_song.bin")
        assertTrue(cue.contains("TRACK 01 CDG"))
        assertTrue(cue.contains("FILE \"test_song.bin\" BINARY"))

        val packets = listOf(
            CdgPacket.memoryPreset(2),
            CdgPacket.borderPreset(3),
            CdgPacket.EMPTY,
            CdgPacket.defineTransparent(1)
        )
        val sub96 = BinCueExporter.packFourPacketsToSubcode96(packets, 0)
        assertEquals(96, sub96.size)
        assertEquals(0x09, sub96[0].toInt() and 0x3F)
        assertEquals(CdgConstants.INSTR_MEMORY_PRESET, sub96[1].toInt() and 0x3F)
        assertEquals(CdgConstants.INSTR_BORDER_PRESET, sub96[25].toInt() and 0x3F)
        assertEquals(CdgConstants.INSTR_DEFINE_TRANSPARENT, sub96[73].toInt() and 0x3F)
        assertEquals(2448, BinCueExporter.SECTOR_BYTES)
    }

    @Test
    fun `bin cue batched sector writer produces exact 2448-byte sectors with minimal write calls`() {
        val packets = listOf(
            CdgPacket.memoryPreset(2),
            CdgPacket.borderPreset(3),
            CdgPacket.EMPTY,
            CdgPacket.defineTransparent(1)
        )
        val pcm = ShortArray(BinCueExporter.PCM_SHORTS_PER_SECTOR) { idx ->
            if (idx == 0) 0x1234.toShort() else 0
        }
        val totalSectors = 300 // 4 seconds of CD+G
        var writeCalls = 0
        val out = java.io.ByteArrayOutputStream()
        val countingOut = object : java.io.OutputStream() {
            override fun write(b: Int) { writeCalls++; out.write(b) }
            override fun write(b: ByteArray, off: Int, len: Int) { writeCalls++; out.write(b, off, len) }
        }
        BinCueExporter.writeSectorsFromPcm(countingOut, packets, pcm, totalSectors)
        val bytes = out.toByteArray()
        assertEquals(totalSectors * BinCueExporter.SECTOR_BYTES, bytes.size)
        // 300 sectors in 128-sector batches = only 3 write syscalls (instead of 600 unbuffered writes)
        assertTrue("Expected <= 4 batched writes, got $writeCalls", writeCalls <= 4)
        // Little-endian PCM sample 0x1234 at byte 0..1
        assertEquals(0x34, bytes[0].toInt() and 0xFF)
        assertEquals(0x12, bytes[1].toInt() and 0xFF)
        // Subcode packet 0 command at offset 2352
        assertEquals(0x09, bytes[BinCueExporter.PCM_BYTES_PER_SECTOR].toInt() and 0x3F)
    }

    @Test
    fun `mp4 exporter 5x scale geometry places 300x216 at exact 1500x1080 centered in 1920x1080`() {
        val argb = IntArray(CdgConstants.PIXEL_COUNT) { 0xFF000000.toInt() }
        // White pixel at top-left (0,0) -> maps to x=210..214, y=0..4
        argb[0] = 0xFFFFFFFF.toInt()
        val yuv = ByteArray(Mp4Exporter.VIDEO_WIDTH * Mp4Exporter.VIDEO_HEIGHT * 3 / 2)
        Mp4Exporter.renderScaled5xCenteredYuv(argb, yuv, semiPlanar = true)

        // Left letterbox (x=209, y=0) must be black (Y=16)
        assertEquals(16, yuv[0 * 1920 + 209].toInt() and 0xFF)
        // Scaled top-left corner (x=210, y=0) and (x=214, y=4) must be white (Y=235)
        assertEquals(235, yuv[0 * 1920 + 210].toInt() and 0xFF)
        assertEquals(235, yuv[4 * 1920 + 214].toInt() and 0xFF)
        // Next CD+G pixel (x=215, y=0) is black (Y=16)
        assertEquals(16, yuv[0 * 1920 + 215].toInt() and 0xFF)
    }

    @Test
    fun `mp4 exporter honors codec stride and sliceHeight alignment for 1088 slice height`() {
        val argb = IntArray(CdgConstants.PIXEL_COUNT) { 0xFF000000.toInt() }
        argb[0] = 0xFFFFFFFF.toInt()
        val stride = 2048
        val sliceHeight = 1088
        val yuv = ByteArray(stride * sliceHeight + 2 * ((stride / 2) * (sliceHeight / 2)))
        Mp4Exporter.renderScaled5xCenteredYuv(argb, yuv, stride, sliceHeight, semiPlanar = true)

        assertEquals(16, yuv[0 * stride + 209].toInt() and 0xFF)
        assertEquals(235, yuv[0 * stride + 210].toInt() and 0xFF)
        assertEquals(235, yuv[4 * stride + 214].toInt() and 0xFF)
        // UV plane starts at stride * sliceHeight; neutral chroma is 128
        val uvBase = stride * sliceHeight
        assertEquals(128, yuv[uvBase].toInt() and 0xFF)
    }

    @Test
    fun `mp4 exporter scales 480p and 720p centered with even alignment and supports NTSC frame rates`() {
        val argb = IntArray(CdgConstants.PIXEL_COUNT) { 0xFF000000.toInt() }
        argb[0] = 0xFFFFFFFF.toInt()

        val cfg480 = Mp4ExportConfig(Mp4ResolutionPreset.P480, Mp4FrameRatePreset.FPS_29_97.fpsValue!!)
        val yuv480 = ByteArray(cfg480.width * cfg480.height * 3 / 2)
        Mp4Exporter.renderScaledCenteredYuv(argb, yuv480, cfg480)
        assertEquals(848, cfg480.width)
        assertEquals(480, cfg480.height)
        assertEquals(90, cfg480.xOffset)
        assertEquals(16, yuv480[cfg480.xOffset - 1].toInt() and 0xFF)
        assertEquals(235, yuv480[cfg480.xOffset].toInt() and 0xFF)
        assertEquals(29.97, cfg480.safeFps, 0.01)

        val cfg720 = Mp4ExportConfig(Mp4ResolutionPreset.P720, Mp4FrameRatePreset.FPS_59_94.fpsValue!!)
        val yuv720 = ByteArray(cfg720.width * cfg720.height * 3 / 2)
        Mp4Exporter.renderScaledCenteredYuv(argb, yuv720, cfg720)
        assertEquals(1280, cfg720.width)
        assertEquals(720, cfg720.height)
        assertEquals(140, cfg720.xOffset)
        assertEquals(16, yuv720[cfg720.xOffset - 1].toInt() and 0xFF)
        assertEquals(235, yuv720[cfg720.xOffset].toInt() and 0xFF)
        assertEquals(59.94, cfg720.safeFps, 0.01)
    }

    @Test
    fun `mp4 exporter supports 4_3 aspect ratio across 480p 720p and 1080p with even offsets`() {
        val argb = IntArray(CdgConstants.PIXEL_COUNT) { 0xFF000000.toInt() }
        argb[0] = 0xFFFFFFFF.toInt()

        val cfg480 = Mp4ExportConfig(Mp4ResolutionPreset.P480, 30.0, Mp4AspectRatio.RATIO_4_3)
        assertEquals(640, cfg480.width)
        assertEquals(480, cfg480.height)
        assertEquals(0, cfg480.xOffset)
        assertEquals(10, cfg480.yOffset)
        val yuv480 = ByteArray(cfg480.width * cfg480.height * 3 / 2)
        Mp4Exporter.renderScaledCenteredYuv(argb, yuv480, cfg480)
        // Row above yOffset is black letterbox (Y=16), row at yOffset starts white (Y=235)
        assertEquals(16, yuv480[(cfg480.yOffset - 1) * cfg480.width].toInt() and 0xFF)
        assertEquals(235, yuv480[cfg480.yOffset * cfg480.width].toInt() and 0xFF)

        val cfg720 = Mp4ExportConfig(Mp4ResolutionPreset.P720, 25.0, Mp4AspectRatio.RATIO_4_3)
        assertEquals(960, cfg720.width)
        assertEquals(720, cfg720.height)
        assertEquals(14, cfg720.yOffset)

        val cfg1080 = Mp4ExportConfig(Mp4ResolutionPreset.P1080, 50.0, Mp4AspectRatio.RATIO_4_3)
        assertEquals(1440, cfg1080.width)
        assertEquals(1080, cfg1080.height)
        assertEquals(22, cfg1080.yOffset)
    }
}
