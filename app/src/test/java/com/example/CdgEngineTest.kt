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
import com.example.project.LyricDisplayConfig
import com.example.project.LyricDisplayMode
import com.example.project.LyricTextAlignment
import com.example.project.LyricWipeStyle
import com.example.project.ScreenBackgroundPreset
import com.example.project.SourceMode
import com.example.tools.CanvasToolEngine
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

    @Test
    fun `two line rolling swap replaces finished slot in place while keeping other line on screen`() {
        val cfg = LyricDisplayConfig(
            titleCardEnabled = false,
            countdownDotsEnabled = false,
            linesPerPage = 2,
            displayMode = LyricDisplayMode.ROLLING_SWAP,
            rollingReplaceDelayMs = 150L,
            fontSizePx = 14
        )
        val proj = CdgProject(
            title = "Lollipop",
            durationMs = 12_000L,
            lyricConfig = cfg,
            lyricLines = listOf(
                LyricLine(id = "l1", text = "LOLLIPOP LOLLIPOP", startMs = 2000L, endMs = 3500L, isTimed = true),
                LyricLine(id = "l2", text = "OH LOLI LOLI", startMs = 4000L, endMs = 5500L, isTimed = true),
                LyricLine(id = "l3", text = "LOLLIPOP POP", startMs = 6000L, endMs = 7500L, isTimed = true),
                LyricLine(id = "l4", text = "OH LOLI BABY", startMs = 8000L, endMs = 9500L, isTimed = true)
            )
        )
        val compiled = CdgCompiler.compile(proj, BitmapFont5x7Rasterizer)

        fun decodeAtMs(ms: Long): ByteArray {
            val dec = CdgDecoder()
            val limit = CdgCompiler.msToPacket(ms).coerceIn(0, compiled.packets.size)
            for (i in 0 until limit) dec.processPacket(compiled.packets[i])
            return dec.pixels
        }

        fun countColorInBand(pixels: ByteArray, yStart: Int, yEnd: Int, color: Int): Int {
            var count = 0
            for (y in yStart until yEnd) {
                val off = y * CdgConstants.SCREEN_WIDTH
                for (x in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT) {
                    if ((pixels[off + x].toInt() and 0x0F) == color) count++
                }
            }
            return count
        }

        val midY = (CdgConstants.SAFE_TOP + CdgConstants.SAFE_BOTTOM) / 2

        // At 1.95s (just before line 1 starts), both slot 0 and slot 1 are pre-drawn in unsung color (1)
        val atStart = decodeAtMs(1950L)
        assertTrue(countColorInBand(atStart, CdgConstants.SAFE_TOP, midY, cfg.defaultUnsungColor) > 20)
        assertTrue(countColorInBand(atStart, midY, CdgConstants.SAFE_BOTTOM, cfg.defaultUnsungColor) > 20)

        // At 4.7s (line 0 finished at 3.5s and swapped in-place to line 2; line 1 is mid-singing)
        val afterFirstSwap = decodeAtMs(4700L)
        val topUnsung = countColorInBand(afterFirstSwap, CdgConstants.SAFE_TOP, midY, cfg.defaultUnsungColor)
        val topSung = countColorInBand(afterFirstSwap, CdgConstants.SAFE_TOP, midY, cfg.defaultSungColor)
        val botSung = countColorInBand(afterFirstSwap, midY, CdgConstants.SAFE_BOTTOM, cfg.defaultSungColor)
        assertTrue("Slot 0 should contain newly swapped unsung Line 3", topUnsung > 20)
        assertEquals("Slot 0 should have zero leftover sung pixels from Line 1", 0, topSung)
        assertTrue("Slot 1 should remain on screen actively wiping Line 2", botSung > 10)

        // At 6.7s (line 1 finished at 5.5s and swapped in-place to line 3; line 2 is mid-singing in Slot 0)
        val afterSecondSwap = decodeAtMs(6700L)
        val topSung2 = countColorInBand(afterSecondSwap, CdgConstants.SAFE_TOP, midY, cfg.defaultSungColor)
        val botUnsung2 = countColorInBand(afterSecondSwap, midY, CdgConstants.SAFE_BOTTOM, cfg.defaultUnsungColor)
        val botSung2 = countColorInBand(afterSecondSwap, midY, CdgConstants.SAFE_BOTTOM, cfg.defaultSungColor)
        assertTrue("Slot 0 should be actively singing Line 3", topSung2 > 10)
        assertTrue("Slot 1 should contain newly swapped unsung Line 4", botUnsung2 > 20)
        assertEquals("Slot 1 should have zero leftover sung pixels from Line 2", 0, botSung2)
    }

    @Test
    fun `three and four line rolling swap alignment and word snap render cleanly`() {
        fun decodeAtMs(packets: List<CdgPacket>, ms: Long): ByteArray {
            val dec = CdgDecoder()
            val limit = CdgCompiler.msToPacket(ms).coerceIn(0, packets.size)
            for (i in 0 until limit) dec.processPacket(packets[i])
            return dec.pixels
        }

        fun avgXOfColor(pixels: ByteArray, color: Int): Double {
            var sumX = 0L
            var count = 0
            for (y in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM) {
                val off = y * CdgConstants.SCREEN_WIDTH
                for (x in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT) {
                    if ((pixels[off + x].toInt() and 0x0F) == color) {
                        sumX += x
                        count++
                    }
                }
            }
            return if (count == 0) 0.0 else sumX.toDouble() / count.toDouble()
        }

        for (lineCount in listOf(3, 4)) {
            val cfg = LyricDisplayConfig(
                titleCardEnabled = false,
                countdownDotsEnabled = false,
                linesPerPage = lineCount,
                displayMode = LyricDisplayMode.ROLLING_SWAP,
                rollingReplaceDelayMs = 120L,
                textAlignment = if (lineCount == 3) LyricTextAlignment.LEFT else LyricTextAlignment.RIGHT,
                wipeStyle = if (lineCount == 3) LyricWipeStyle.SYLLABLE_SNAP else LyricWipeStyle.SMOOTH_PIXEL,
                fontSizePx = 12
            )
            val lines = (0 until lineCount + 2).map { idx ->
                val s = 2000L + idx * 1800L
                LyricLine(
                    id = "l_$idx",
                    text = "LINE ${idx + 1}",
                    startMs = s,
                    endMs = s + 1200L,
                    isTimed = true
                )
            }
            val proj = CdgProject(
                title = "Rolling $lineCount",
                durationMs = 16_000L,
                lyricConfig = cfg,
                lyricLines = lines
            )
            val compiled = CdgCompiler.compile(proj, BitmapFont5x7Rasterizer)
            assertTrue(compiled.packets.isNotEmpty())

            // Verify alignment positioning on pre-drawn lines at 1.95s
            val initialFrame = decodeAtMs(compiled.packets, 1950L)
            val avgX = avgXOfColor(initialFrame, cfg.defaultUnsungColor)
            if (lineCount == 3) {
                assertTrue("Left-aligned lines should sit left of center (avgX=$avgX)", avgX in 1.0..140.0)
            } else {
                assertTrue("Right-aligned lines should sit right of center (avgX=$avgX)", avgX > 160.0)
            }

            // Locate Slot 0's vertical pixel range from the top-most rendered unsung row
            var slot0MinY = CdgConstants.SAFE_BOTTOM
            for (y in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM) {
                val off = y * CdgConstants.SCREEN_WIDTH
                var rowHasText = false
                for (x in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT) {
                    if ((initialFrame[off + x].toInt() and 0x0F) == cfg.defaultUnsungColor) {
                        rowHasText = true
                        break
                    }
                }
                if (rowHasText) {
                    slot0MinY = y
                    break
                }
            }
            val slot0EndY = (slot0MinY + 14).coerceAtMost(CdgConstants.SAFE_BOTTOM)

            // After Line 0 ends at 3200ms + 120ms swap delay, Slot 0 swaps in-place while Line 1 sings at 4400ms
            val midFrame = decodeAtMs(compiled.packets, 4400L)
            var slot0Sung = 0
            var slot0Unsung = 0
            for (y in slot0MinY until slot0EndY) {
                val off = y * CdgConstants.SCREEN_WIDTH
                for (x in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT) {
                    val c = midFrame[off + x].toInt() and 0x0F
                    if (c == cfg.defaultSungColor) slot0Sung++
                    if (c == cfg.defaultUnsungColor) slot0Unsung++
                }
            }
            assertEquals("Slot 0 in $lineCount-line rolling mode should be cleared of sung Line 0", 0, slot0Sung)
            assertTrue("Slot 0 in $lineCount-line rolling mode should show newly swapped Line ${lineCount + 1}", slot0Unsung > 10)
        }
    }

    @Test
    fun `canvas tool utilities fill frame flip and invert safely within safe area`() {
        val buf = ByteArray(CdgConstants.PIXEL_COUNT) { 0 }
        CanvasToolEngine.fillSafeArea(buf, colorIndex = 3)
        assertEquals(0, buf[0].toInt()) // Border untouched
        assertEquals(3, buf[CdgConstants.SAFE_TOP * CdgConstants.SCREEN_WIDTH + CdgConstants.SAFE_LEFT].toInt())

        // Mark asymmetric pixel then test horizontal and vertical flips
        val px = CdgConstants.SAFE_LEFT + 2
        val py = CdgConstants.SAFE_TOP + 3
        CanvasToolEngine.setPixel(buf, px, py, colorIndex = 9, brushSize = 1)
        CanvasToolEngine.flipHorizontal(buf)
        val mirroredX = (CdgConstants.SAFE_RIGHT - 1) - 2
        assertEquals(9, buf[py * CdgConstants.SCREEN_WIDTH + mirroredX].toInt())

        CanvasToolEngine.flipVertical(buf)
        val mirroredY = (CdgConstants.SAFE_BOTTOM - 1) - 3
        assertEquals(9, buf[mirroredY * CdgConstants.SCREEN_WIDTH + mirroredX].toInt())

        CanvasToolEngine.invertColors(buf)
        assertEquals(15 - 9, buf[mirroredY * CdgConstants.SCREEN_WIDTH + mirroredX].toInt())

        CanvasToolEngine.drawRetroFrame(buf, primaryColor = 2, accentColor = 4)
        val frameX = CdgConstants.SAFE_LEFT + 4
        val frameY = CdgConstants.SAFE_TOP + 4
        assertEquals(4, buf[frameY * CdgConstants.SCREEN_WIDTH + frameX].toInt())
    }

    @Test
    fun `screen background presets and black text outline and shadow render accurately`() {
        for (preset in ScreenBackgroundPreset.entries) {
            val palette = CdgColor.defaultStudioPalette().toMutableList().apply {
                this[0] = preset.color
                this[5] = CdgColor.BLACK
            }
            val cfgBase = LyricDisplayConfig(
                titleCardEnabled = false,
                countdownDotsEnabled = false,
                linesPerPage = 2,
                textOutlineEnabled = false,
                textShadowEnabled = false,
                fontSizePx = 14
            )
            val cfgOutlineAndShadow = cfgBase.copy(
                textOutlineEnabled = true,
                textOutlineThicknessPx = 2,
                textShadowEnabled = true,
                textShadowOffsetX = 3,
                textShadowOffsetY = 3
            )
            val line = LyricLine(id = "fx1", text = "KARAOKE", startMs = 1500L, endMs = 3000L, isTimed = true)

            val plainCompiled = CdgCompiler.compile(
                CdgProject(title = "FX", durationMs = 5000L, palette = palette, lyricLines = listOf(line), lyricConfig = cfgBase),
                BitmapFont5x7Rasterizer
            )
            val fxCompiled = CdgCompiler.compile(
                CdgProject(title = "FX", durationMs = 5000L, palette = palette, lyricLines = listOf(line), lyricConfig = cfgOutlineAndShadow),
                BitmapFont5x7Rasterizer
            )

            val plainDec = CdgDecoder()
            val fxDec = CdgDecoder()
            val samplePkt = CdgCompiler.msToPacket(1450L)
            for (i in 0 until samplePkt.coerceAtMost(plainCompiled.packets.size)) plainDec.processPacket(plainCompiled.packets[i])
            for (i in 0 until samplePkt.coerceAtMost(fxCompiled.packets.size)) fxDec.processPacket(fxCompiled.packets[i])

            // Verify screen & border decoded ARGB matches the Black / Green / Blue / Red Screen preset
            val fxArgb = IntArray(CdgConstants.PIXEL_COUNT)
            fxDec.renderArgb(fxArgb)
            assertEquals("Border should match ${preset.label}", preset.color.toArgb(), fxArgb[0])
            assertEquals("Background corner should match ${preset.label}", preset.color.toArgb(), fxArgb[15 * 300 + 15])

            // Verify black outline + drop shadow pixels (index 5 = #000000) appear ONLY when enabled
            val plainFxCount = plainDec.pixels.count { (it.toInt() and 0x0F) == 5 }
            val enabledFxCount = fxDec.pixels.count { (it.toInt() and 0x0F) == 5 }
            assertEquals("No outline/shadow pixels when disabled", 0, plainFxCount)
            assertTrue("Expected black outline & shadow pixels when enabled", enabledFxCount > 40)
            assertEquals("Outline/shadow palette slot #5 must be pure black", CdgColor.BLACK, fxDec.paletteColors[5])
        }
    }

    @Test
    fun `outline color wipes smoothly from black to white in rolling and page clear modes`() {
        for (mode in listOf(LyricDisplayMode.ROLLING_SWAP, LyricDisplayMode.FULL_PAGE)) {
            val palette = CdgColor.defaultStudioPalette().toMutableList().apply {
                this[0] = ScreenBackgroundPreset.BLUE.color
                this[5] = CdgColor.BLACK
                this[13] = CdgColor.WHITE
            }
            val cfg = LyricDisplayConfig(
                titleCardEnabled = false,
                countdownDotsEnabled = false,
                linesPerPage = 2,
                displayMode = mode,
                wipeStyle = LyricWipeStyle.SMOOTH_PIXEL,
                defaultUnsungColor = 1,
                defaultSungColor = 3,
                textOutlineEnabled = true,
                textOutlineThicknessPx = 1,
                outlineColorIndex = 5,       // Black before wipe
                sungOutlineColorIndex = 13,  // White after wipe
                textShadowEnabled = false,
                fontSizePx = 14
            )
            val line = LyricLine(
                id = "ow1",
                text = "PRESS PLAY WIPE",
                startMs = 1500L,
                endMs = 3000L,
                isTimed = true
            )
            val compiled = CdgCompiler.compile(
                CdgProject(
                    title = "Outline Wipe",
                    durationMs = 5000L,
                    palette = palette,
                    lyricLines = listOf(line),
                    lyricConfig = cfg
                ),
                BitmapFont5x7Rasterizer
            )

            fun decodeAtMs(ms: Long): ByteArray {
                val dec = CdgDecoder()
                val limit = CdgCompiler.msToPacket(ms).coerceIn(0, compiled.packets.size)
                for (i in 0 until limit) dec.processPacket(compiled.packets[i])
                return dec.pixels
            }

            // Before wipe: outline is black (5), zero white sung-outline (13)
            val before = decodeAtMs(1450L)
            val beforeBlack = before.count { (it.toInt() and 0x0F) == 5 }
            val beforeWhite = before.count { (it.toInt() and 0x0F) == 13 }
            assertTrue("[$mode] Expected black outline pixels before wipe", beforeBlack > 40)
            assertEquals("[$mode] Expected zero white outline pixels before wipe", 0, beforeWhite)

            // Mid wipe: both black unsung outline and white sung outline coexist as the wipe slides across
            val mid = decodeAtMs(2250L)
            val midBlack = mid.count { (it.toInt() and 0x0F) == 5 }
            val midWhite = mid.count { (it.toInt() and 0x0F) == 13 }
            assertTrue("[$mode] Expected remaining black outline mid-wipe ($midBlack)", midBlack > 10)
            assertTrue("[$mode] Expected swept white outline mid-wipe ($midWhite)", midWhite > 10)

            // After wipe: outline has transitioned completely from black (5) to white (13)
            val after = decodeAtMs(3150L)
            val afterBlack = after.count { (it.toInt() and 0x0F) == 5 }
            val afterWhite = after.count { (it.toInt() and 0x0F) == 13 }
            assertEquals("[$mode] Expected all black outline pixels to finish wiping to white", 0, afterBlack)
            assertEquals("[$mode] Expected exact outline pixel count preserved after wipe", beforeBlack, afterWhite)
        }
    }

    @Test
    fun `editing imported cdg overlays new lyrics cleanly without wiping original opening packets`() {
        val originalPackets = MutableList(1200) { CdgPacket.EMPTY }
        val palPkts = CdgEncoder.encodePalette(CdgColor.defaultStudioPalette())
        originalPackets[0] = palPkts[0]
        originalPackets[1] = palPkts[1]
        originalPackets[2] = CdgPacket.memoryPreset(colorIndex = 0, repeat = 0)
        originalPackets[3] = CdgPacket.borderPreset(colorIndex = 4)
        originalPackets[4] = CdgPacket.tileBlock(
            color0 = 0,
            color1 = 7,
            row = 2,
            col = 2,
            pixelRows = IntArray(12) { 0x3F }
        )

        val editedImported = CdgProject(
            title = "Imported Edit",
            durationMs = 4000L,
            sourceMode = SourceMode.IMPORTED_CDG,
            originalPackets = originalPackets,
            allowOverwriteOriginal = true,
            lyricConfig = LyricDisplayConfig(
                titleCardEnabled = true, // Even if true, overlay mode must NOT clobber t=0!
                countdownDotsEnabled = false,
                defaultUnsungColor = 1,
                defaultSungColor = 2,
                textOutlineEnabled = false,
                textShadowEnabled = false,
                fontSizePx = 14
            ),
            lyricLines = listOf(
                LyricLine(
                    id = "edit1",
                    text = "EDITED LINE",
                    startMs = 2000L,
                    endMs = 3200L,
                    isTimed = true
                )
            )
        )

        val compiled = CdgCompiler.compile(editedImported, BitmapFont5x7Rasterizer)

        // At 0.3s: original border (4) and opening graphic tile (7) must remain untouched
        val earlyDec = CdgDecoder()
        val earlyPkt = CdgCompiler.msToPacket(300L).coerceAtMost(compiled.packets.size)
        for (i in 0 until earlyPkt) earlyDec.processPacket(compiled.packets[i])
        assertEquals(4, earlyDec.borderColorIndex)
        assertEquals(7, earlyDec.pixels[(2 * 12) * CdgConstants.SCREEN_WIDTH + (2 * 6)].toInt())

        // At 2.6s: overlaid lyric wipe is actively drawn on top of the imported stream
        val midDec = CdgDecoder()
        val midPkt = CdgCompiler.msToPacket(2600L).coerceAtMost(compiled.packets.size)
        for (i in 0 until midPkt) midDec.processPacket(compiled.packets[i])
        val sungCount = midDec.pixels.count { (it.toInt() and 0x0F) == 2 }
        assertTrue("Expected overlaid edited lyrics to render sung pixels ($sungCount)", sungCount > 15)
    }

    @Test
    fun `decompiler extracts lyric lines scenes and supports live position move and background edits on imported cdg`() {
        // 1) Build a raw Green Screen 2-line karaoke .CDG stream
        val greenPalette = CdgColor.defaultStudioPalette().toMutableList().apply {
            this[0] = ScreenBackgroundPreset.GREEN.color
        }
        val sourceProject = CdgProject(
            title = "Green Screen Test",
            durationMs = 8000L,
            palette = greenPalette,
            lyricConfig = LyricDisplayConfig(
                titleCardEnabled = false,
                countdownDotsEnabled = false,
                linesPerPage = 2,
                displayMode = LyricDisplayMode.ROLLING_SWAP,
                textAlignment = LyricTextAlignment.CENTER,
                textOutlineEnabled = true,
                textShadowEnabled = false,
                fontSizePx = 14
            ),
            lyricLines = listOf(
                LyricLine(id = "src1", text = "SO YOURE LEAVIN", startMs = 2000L, endMs = 3500L, isTimed = true),
                LyricLine(id = "src2", text = "IN THE MORNIN", startMs = 4000L, endMs = 5500L, isTimed = true)
            )
        )
        val rawBytes = CdgStreamCodec.writeToBytes(CdgCompiler.compile(sourceProject, BitmapFont5x7Rasterizer).packets)
        val rawPackets = CdgStreamCodec.readFromBytes(rawBytes)

        // 2) Decompile raw .CDG without any companion metadata
        val decompiled = com.example.project.CdgDecompiler.decompile(rawPackets)
        assertEquals("Expected 2 extracted lyric wipe lines", 2, decompiled.lyricLines.size)
        assertEquals("Expected 2 imported lyric regions", 2, decompiled.importedRegions.size)
        assertTrue("Expected extracted graphic scene layers", decompiled.graphicLayers.isNotEmpty())
        assertEquals("Expected Green Screen palette extracted", ScreenBackgroundPreset.GREEN.color, decompiled.palette[0])
        assertTrue("Line 1 start near 2000ms (${decompiled.lyricLines[0].startMs})", decompiled.lyricLines[0].startMs in 1700L..2300L)
        assertTrue("Line 2 start near 4000ms (${decompiled.lyricLines[1].startMs})", decompiled.lyricLines[1].startMs in 3700L..4300L)

        val importedBase = CdgProject(
            title = "Imported Raw",
            durationMs = CdgCompiler.packetToMs(rawPackets.size),
            sourceMode = SourceMode.IMPORTED_CDG,
            originalPackets = rawPackets,
            allowOverwriteOriginal = true,
            palette = decompiled.palette,
            paletteEvents = decompiled.paletteEvents,
            clearEvents = decompiled.clearEvents,
            graphicLayers = decompiled.graphicLayers,
            lyricLines = decompiled.lyricLines,
            lyricConfig = decompiled.lyricConfig,
            importedRegions = decompiled.importedRegions,
            importedOriginalPalette = decompiled.palette,
            importedOriginalAlignment = decompiled.lyricConfig.textAlignment,
            importedOriginalGraphicIds = decompiled.graphicLayers.map { it.id }.toSet(),
            importedOriginalClearIds = decompiled.clearEvents.map { it.id }.toSet(),
            importedOriginalPaletteEventIds = decompiled.paletteEvents.map { it.id }.toSet()
        )

        fun avgXInYBand(pixels: ByteArray, yStart: Int, yEnd: Int, color: Int): Double {
            var sumX = 0L
            var count = 0
            for (y in yStart until yEnd) {
                val off = y * CdgConstants.SCREEN_WIDTH
                for (x in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT) {
                    if ((pixels[off + x].toInt() and 0x0F) == color) {
                        sumX += x
                        count++
                    }
                }
            }
            return if (count == 0) 0.0 else sumX.toDouble() / count.toDouble()
        }

        // 3) Live Position / Alignment Change: switch CENTER -> FIRST_LEFT_SECOND_RIGHT
        val repositioned = importedBase.copy(
            lyricConfig = importedBase.lyricConfig.copy(textAlignment = LyricTextAlignment.FIRST_LEFT_SECOND_RIGHT)
        )
        val reposPackets = CdgCompiler.compile(repositioned, BitmapFont5x7Rasterizer).packets
        val posDec = CdgDecoder()
        val samplePkt = CdgCompiler.msToPacket(1950L).coerceAtMost(reposPackets.size)
        for (i in 0 until samplePkt) posDec.processPacket(reposPackets[i])
        val midY = (CdgConstants.SAFE_TOP + CdgConstants.SAFE_BOTTOM) / 2
        val topAvgX = avgXInYBand(posDec.pixels, CdgConstants.SAFE_TOP, midY, decompiled.lyricConfig.defaultUnsungColor)
        val botAvgX = avgXInYBand(posDec.pixels, midY, CdgConstants.SAFE_BOTTOM, decompiled.lyricConfig.defaultUnsungColor)
        assertTrue("1st line should move LEFT (topAvgX=$topAvgX)", topAvgX in 1.0..135.0)
        assertTrue("2nd line should move RIGHT (botAvgX=$botAvgX)", botAvgX > 165.0)

        // 4) Live Timeline Move: slide Line 1 left by -1000ms (starts around 1000ms instead of 2000ms)
        val movedLine1 = importedBase.lyricLines.mapIndexed { idx, line ->
            if (idx == 0) line.copy(startMs = (line.startMs - 1000L).coerceAtLeast(100L), endMs = (line.endMs - 1000L).coerceAtLeast(400L))
            else line
        }
        val movedPackets = CdgCompiler.compile(importedBase.copy(lyricLines = movedLine1), BitmapFont5x7Rasterizer).packets
        val moveDec = CdgDecoder()
        val at1500 = CdgCompiler.msToPacket(1500L).coerceAtMost(movedPackets.size)
        for (i in 0 until at1500) moveDec.processPacket(movedPackets[i])
        val sungAt1500 = moveDec.pixels.count { (it.toInt() and 0x0F) == decompiled.lyricConfig.defaultSungColor }
        assertTrue("Expected moved Line 1 to already be wiping at 1.5s ($sungAt1500)", sungAt1500 > 10)

        // 5) Live Background Recolor: switch Green Screen -> Blue Screen on imported CD+G
        val bluePal = importedBase.palette.toMutableList().apply { this[0] = ScreenBackgroundPreset.BLUE.color }
        val recoloredPackets = CdgCompiler.compile(importedBase.copy(palette = bluePal), BitmapFont5x7Rasterizer).packets
        val bgDec = CdgDecoder()
        for (i in 0 until CdgCompiler.msToPacket(500L).coerceAtMost(recoloredPackets.size)) bgDec.processPacket(recoloredPackets[i])
        val argb = IntArray(CdgConstants.PIXEL_COUNT)
        bgDec.renderArgb(argb)
        assertEquals(ScreenBackgroundPreset.BLUE.color.toArgb(), argb[15 * 300 + 15])
    }
}



