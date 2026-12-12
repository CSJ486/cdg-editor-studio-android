package com.example

import com.example.cdg.CdgColor
import com.example.cdg.CdgConstants
import com.example.cdg.CdgDecoder
import com.example.cdg.CdgEncoder
import com.example.cdg.CdgPacket
import com.example.cdg.CdgSnapshotCache
import com.example.cdg.CdgStreamCodec
import com.example.lyrics.LyricLine
import com.example.project.BitmapFont5x7Rasterizer
import com.example.project.CdgCompiler
import com.example.project.CdgProject
import com.example.project.ClearEvent
import com.example.project.SourceMode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CdgEngineTest {

    @Test
    fun `color 4bit encode decode and 8bit 17x conversion`() {
        for (r in 0..15) {
            for (g in 0..15) {
                for (b in listOf(0, 5, 10, 15)) {
                    val c = CdgColor(r, g, b)
                    val (a, byteB) = c.toCdgBytes()
                    assertTrue((a.toInt() and 0xC0) == 0)
                    assertTrue((byteB.toInt() and 0xC0) == 0)
                    val decoded = CdgColor.fromCdgBytes(a, byteB)
                    assertEquals(c, decoded)
                    assertEquals(r * 17, decoded.r8)
                    assertEquals(g * 17, decoded.g8)
                    assertEquals(b * 17, decoded.b8)
                }
            }
        }
    }

    @Test
    fun `decoder memory preset border preset and define transparent`() {
        val decoder = CdgDecoder()
        decoder.processPacket(CdgPacket.memoryPreset(colorIndex = 3, repeat = 0))
        assertEquals(3, decoder.pixels[0].toInt())
        assertEquals(3, decoder.pixels[100 * 300 + 150].toInt())

        decoder.processPacket(CdgPacket.borderPreset(colorIndex = 9))
        assertEquals(9, decoder.borderColorIndex)
        assertEquals(9, decoder.pixels[0].toInt()) // top-left border
        assertEquals(9, decoder.pixels[215 * 300 + 299].toInt()) // bottom-right border
        assertEquals(9, decoder.pixels[50 * 300 + 2].toInt()) // left border
        assertEquals(3, decoder.pixels[50 * 300 + 100].toInt()) // inner safe area untouched

        decoder.processPacket(CdgPacket.defineTransparent(colorIndex = 7))
        assertEquals(7, decoder.transparentColorIndex)
    }

    @Test
    fun `decoder tile block and tile block xor`() {
        val decoder = CdgDecoder()
        decoder.processPacket(CdgPacket.memoryPreset(0))
        val rows = IntArray(12) { 0b101010 } // alternating 1,0,1,0,1,0 (bit 5 leftmost)
        decoder.processPacket(CdgPacket.tileBlock(color0 = 2, color1 = 5, row = 1, col = 1, pixelRows = rows, xor = false))

        val baseX = 1 * 6
        val baseY = 1 * 12
        assertEquals(5, decoder.pixels[baseY * 300 + baseX].toInt())
        assertEquals(2, decoder.pixels[baseY * 300 + baseX + 1].toInt())
        assertEquals(5, decoder.pixels[baseY * 300 + baseX + 2].toInt())

        // XOR toggle with color0 = 0, color1 = 2 ^ 5 = 7 on bit5=1 -> 5 ^ 7 = 2; bit4=0 -> 2 ^ 0 = 2
        val xorRows = IntArray(12) { 0b100000 }
        decoder.processPacket(CdgPacket.tileBlock(color0 = 0, color1 = 2 xor 5, row = 1, col = 1, pixelRows = xorRows, xor = true))
        assertEquals(2, decoder.pixels[baseY * 300 + baseX].toInt())
        assertEquals(2, decoder.pixels[baseY * 300 + baseX + 1].toInt())
        assertEquals(5, decoder.pixels[baseY * 300 + baseX + 2].toInt()) // untouched
    }

    @Test
    fun `decoder scroll preset and scroll copy`() {
        val decoder = CdgDecoder()
        decoder.processPacket(CdgPacket.memoryPreset(1))
        // Paint col 1, row 1 with color 4
        decoder.processPacket(CdgPacket.tileBlock(4, 4, row = 1, col = 1, pixelRows = IntArray(12) { 0x3F }))
        assertEquals(4, decoder.pixels[12 * 300 + 6].toInt())

        // Scroll right by 6px (hCmd=1) and fill new col 0 with color 7 (Scroll Preset)
        decoder.processPacket(CdgPacket.scroll(colorIndex = 7, hCmd = 1, hOffset = 3, vCmd = 0, vOffset = 0, copy = false))
        assertEquals(3, decoder.hOffset)
        assertEquals(7, decoder.pixels[12 * 300 + 0].toInt()) // new left area filled
        assertEquals(4, decoder.pixels[12 * 300 + 12].toInt()) // shifted right to col 2

        // Scroll left by 6px with copy (wraps left col 0 to col 49)
        decoder.processPacket(CdgPacket.scroll(colorIndex = 0, hCmd = 2, hOffset = 0, vCmd = 0, vOffset = 0, copy = true))
        assertEquals(7, decoder.pixels[12 * 300 + 294].toInt())
        assertEquals(4, decoder.pixels[12 * 300 + 6].toInt())
    }

    @Test
    fun `smart encoder multi-color tile diff round-trip is lossless`() {
        val prev = ByteArray(CdgConstants.PIXEL_COUNT) { 0 }
        val next = ByteArray(CdgConstants.PIXEL_COUNT) { 0 }
        // Paint a 6x12 tile at (row=3, col=4) using 5 distinct colors
        val bx = 4 * 6
        val by = 3 * 12
        for (dy in 0 until 12) {
            for (dx in 0 until 6) {
                next[(by + dy) * 300 + (bx + dx)] = ((dx + dy) % 5 + 1).toByte()
            }
        }
        val packets = CdgEncoder.encodeFrameDiff(prev, next)
        assertTrue(packets.size <= 5) // 1 base TileBlock + up to 4 XOR layers

        val decoder = CdgDecoder()
        decoder.processPacket(CdgPacket.memoryPreset(0))
        packets.forEach { decoder.processPacket(it) }
        assertArrayEquals(next, decoder.pixels)
    }

    @Test
    fun `wipe step toggles only newly sung pixels`() {
        val decoder = CdgDecoder()
        val unsung = 1
        val sung = 2
        decoder.processPacket(CdgPacket.memoryPreset(0))
        // Paint 1 tile of unsung pixels in half the tile
        val tileRows = IntArray(12) { 0b111100 }
        decoder.processPacket(CdgPacket.tileBlock(0, unsung, row = 2, col = 5, pixelRows = tileRows))

        val maskStep1 = BooleanArray(CdgConstants.PIXEL_COUNT)
        val maskStep2 = BooleanArray(CdgConstants.PIXEL_COUNT)
        val bx = 5 * 6
        val by = 2 * 12
        for (dy in 0 until 12) {
            maskStep1[(by + dy) * 300 + bx] = true
            maskStep1[(by + dy) * 300 + bx + 1] = true
            maskStep2[(by + dy) * 300 + bx + 2] = true
            maskStep2[(by + dy) * 300 + bx + 3] = true
        }

        CdgEncoder.encodeWipeStep(maskStep1, unsung, sung).forEach { decoder.processPacket(it) }
        assertEquals(sung, decoder.pixels[by * 300 + bx].toInt())
        assertEquals(sung, decoder.pixels[by * 300 + bx + 1].toInt())
        assertEquals(unsung, decoder.pixels[by * 300 + bx + 2].toInt())

        CdgEncoder.encodeWipeStep(maskStep2, unsung, sung).forEach { decoder.processPacket(it) }
        assertEquals(sung, decoder.pixels[by * 300 + bx + 2].toInt())
        assertEquals(sung, decoder.pixels[by * 300 + bx + 3].toInt())
        assertEquals(0, decoder.pixels[by * 300 + bx + 4].toInt())
    }

    @Test
    fun `open then save with no edits is byte-identical preserving unknown packets and parity`() {
        val unknownRaw = ByteArray(24) { (it + 7).toByte() }
        unknownRaw[0] = 0x15 // Non-CDG command
        val cdgWithParity = CdgPacket.build(
            command = 0x49, // (0x49 & 0x3F) == 0x09
            instruction = 0x81, // (0x81 & 0x3F) == 1 (Memory Preset)
            data = ByteArray(16) { 0x02 },
            parityQ = byteArrayOf(0xAA.toByte(), 0x55),
            parityP = byteArrayOf(0x11, 0x22, 0x33, 0x44)
        )
        val originalBytes = CdgStreamCodec.writeToBytes(
            listOf(CdgPacket.fromRaw(unknownRaw), cdgWithParity, CdgPacket.EMPTY)
        )

        val parsedPackets = CdgStreamCodec.readFromBytes(originalBytes)
        val project = CdgProject(
            sourceMode = SourceMode.IMPORTED_CDG,
            originalPackets = parsedPackets,
            durationMs = 1000L
        )
        val compiled = CdgCompiler.compile(project, BitmapFont5x7Rasterizer)
        val savedBytes = CdgStreamCodec.writeToBytes(compiled.packets)
        assertArrayEquals(originalBytes, savedBytes)
    }

    @Test
    fun `edits on imported cdg only use empty slots unless overwrite enabled`() {
        val busyPacket = CdgPacket.borderPreset(4)
        val original = List(300) { idx -> if (idx < 10) busyPacket else CdgPacket.EMPTY }
        val projectNoOverwrite = CdgProject(
            sourceMode = SourceMode.IMPORTED_CDG,
            originalPackets = original,
            allowOverwriteOriginal = false,
            durationMs = 1000L,
            clearEvents = listOf(ClearEvent(timeMs = 0L, colorIndex = 2))
        )
        val compiledSafe = CdgCompiler.compile(projectNoOverwrite, BitmapFont5x7Rasterizer)
        for (i in 0 until 10) {
            assertEquals(busyPacket, compiledSafe.packets[i])
        }
        assertFalse(compiledSafe.packets.drop(10).all { it.isEmpty })
    }

    @Test
    fun `snapshot cache renders same state as sequential decode`() {
        val packets = mutableListOf<CdgPacket>()
        packets.addAll(CdgEncoder.encodePalette(CdgColor.defaultStudioPalette()))
        packets.add(CdgPacket.memoryPreset(1))
        repeat(400) { idx ->
            val col = (idx % 48) + 1
            val row = ((idx / 48) % 16) + 1
            packets.add(CdgPacket.tileBlock(1, 2, row, col, IntArray(12) { 0x2A }))
        }

        val cache = CdgSnapshotCache(intervalPackets = 100)
        cache.setStream(packets)

        val directDecoder = CdgDecoder()
        for (i in 0 until 275) directDecoder.processPacket(packets[i])
        val directArgb = IntArray(CdgConstants.PIXEL_COUNT)
        directDecoder.renderArgb(directArgb)

        val cachedArgb = IntArray(CdgConstants.PIXEL_COUNT)
        cache.renderAtPacket(275, cachedArgb)

        assertArrayEquals(directArgb, cachedArgb)

        // Incremental forward stepping and backward jump must stay bit-exact
        val incArgb = IntArray(CdgConstants.PIXEL_COUNT)
        val seqDec = CdgDecoder()
        for (target in listOf(280, 310, 350, 120, 125, 399)) {
            cache.renderAtPacket(target, incArgb)
            seqDec.reset()
            for (i in 0 until target) seqDec.processPacket(packets[i])
            seqDec.renderArgb(directArgb)
            assertArrayEquals("Mismatch at packet $target", directArgb, incArgb)
        }
    }

    @Test
    fun `memory preset repeat non-zero preserves drawn pixels and repeat zero resets scroll`() {
        val decoder = CdgDecoder()
        decoder.processPacket(CdgPacket.memoryPreset(colorIndex = 1, repeat = 0))
        decoder.processPacket(CdgPacket.scroll(colorIndex = 1, hCmd = 0, hOffset = 4, vCmd = 0, vOffset = 6, copy = false))
        decoder.processPacket(CdgPacket.tileBlock(1, 5, row = 2, col = 2, pixelRows = IntArray(12) { 0x3F }))

        // Repeat > 0 is error-correction duplicate and must not wipe subsequent tile
        decoder.processPacket(CdgPacket.memoryPreset(colorIndex = 1, repeat = 1))
        assertEquals(5, decoder.pixels[(2 * 12) * 300 + (2 * 6)].toInt())

        // Repeat == 0 clears screen and resets scroll offsets
        decoder.processPacket(CdgPacket.memoryPreset(colorIndex = 2, repeat = 0))
        assertEquals(2, decoder.pixels[(2 * 12) * 300 + (2 * 6)].toInt())
        assertEquals(0, decoder.hOffset)
        assertEquals(0, decoder.vOffset)
    }

    @Test
    fun `compiler keeps lyrics clean when graphic layer occurs later on timeline`() {
        val lateGraphic = ByteArray(CdgConstants.PIXEL_COUNT) { 7 }
        val proj = CdgProject(
            title = "Chrono Test",
            durationMs = 10_000L,
            lyricLines = listOf(
                LyricLine(
                    id = "l1",
                    text = "HELLO",
                    startMs = 2000L,
                    endMs = 3500L,
                    isTimed = true
                )
            ),
            graphicLayers = listOf(
                com.example.project.GraphicLayerItem(
                    timeMs = 7000L,
                    durationMs = 2000L,
                    name = "Late Slide",
                    pixelsIndexed = lateGraphic
                )
            )
        )
        val compiled = CdgCompiler.compile(proj, BitmapFont5x7Rasterizer)
        val dec = CdgDecoder()
        val earlyPkt = CdgCompiler.msToPacket(2500L).coerceAtMost(compiled.packets.size)
        for (i in 0 until earlyPkt) dec.processPacket(compiled.packets[i])
        // At 2.5s (well before the 7.0s graphic layer), color 7 must NOT appear as glitch artifacts
        val glitchPixels = dec.pixels.count { (it.toInt() and 0x0F) == 7 }
        assertEquals(0, glitchPixels)
    }
}
