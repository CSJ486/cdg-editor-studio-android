package com.example.project

import com.example.cdg.CdgColor
import com.example.cdg.CdgConstants
import com.example.cdg.CdgDecoder
import com.example.cdg.CdgPacket
import com.example.lyrics.LyricLine
import java.util.Locale
import kotlin.math.abs

/**
 * Links an extracted editable [LyricLine] back to the exact packet range and tile
 * bounding box inside an imported raw .CDG stream so timeline drags and alignment
 * changes directly move/reposition the imported CD+G packets in real time.
 */
data class ImportedLyricRegion(
    val lyricLineId: String,
    val originalStartMs: Long,
    val originalEndMs: Long,
    val originalText: String,
    val drawStartPkt: Int,
    val wipeStartPkt: Int,
    val wipeEndPkt: Int,
    val minRow: Int,
    val maxRow: Int,
    val minCol: Int,
    val maxCol: Int,
    val lineSlotIndex: Int = 0
)

data class DecompiledCdgResult(
    val palette: List<CdgColor>,
    val paletteEvents: List<PaletteEvent>,
    val clearEvents: List<ClearEvent>,
    val graphicLayers: List<GraphicLayerItem>,
    val lyricLines: List<LyricLine>,
    val lyricConfig: LyricDisplayConfig,
    val importedRegions: List<ImportedLyricRegion>
)

/**
 * Analyzes any raw .CDG packet stream and extracts editable Timeline tracks
 * (Lyrics wipe lines, Graphic pages, Palette changes, Screen Clears) plus
 * detected display settings and packet-to-line region mappings.
 */
object CdgDecompiler {

    private data class RawWipeBand(
        val startPkt: Int,
        var endPkt: Int,
        var minRow: Int,
        var maxRow: Int,
        var minCol: Int,
        var maxCol: Int,
        var lastCol: Int,
        var packetCount: Int,
        val unsungCounts: MutableMap<Int, Int> = mutableMapOf(),
        val sungCounts: MutableMap<Int, Int> = mutableMapOf()
    )

    private data class RowDrawBurst(
        val startPkt: Int,
        var endPkt: Int,
        var minRow: Int,
        var maxRow: Int
    )

    fun decompile(packets: List<CdgPacket>): DecompiledCdgResult {
        val decoder = CdgDecoder()
        val paletteEvents = mutableListOf<PaletteEvent>()
        val clearEvents = mutableListOf<ClearEvent>()
        val graphicLayers = mutableListOf<GraphicLayerItem>()

        var sawInitialLow = false
        var sawInitialHigh = false
        var initialPaletteCaptured = false
        var initialPalette = CdgColor.defaultStudioPalette()
        var bgColorIndex = 0
        var borderColorIndex = 0
        var sawInitialClear = false

        var pendingPalEventPkt = -1
        var lastPalEventPkt = -1

        // Track when each tile (row*50 + col) was last painted with normal TileBlock
        // so multi-color TileBlock+TileBlockXor layers (e.g. outline/shadow) are NOT mistaken for karaoke wipes.
        val lastNormalDrawPkt = IntArray(CdgConstants.TILES_X * CdgConstants.TILES_Y) { -10000 }
        val rowDrawHistory = mutableListOf<RowDrawBurst>()
        var activeDrawBurst: RowDrawBurst? = null

        // Track visual scene bursts for IMAGES track (title cards, lyric pages, graphics)
        var sceneBurstStartPkt = -1
        var sceneBurstLastPkt = -1
        var sceneBurstTileCount = 0

        // Track karaoke wipes (TileBlockXor sweeps over already-drawn tiles)
        val rawWipes = mutableListOf<RawWipeBand>()
        var activeWipe: RawWipeBand? = null

        fun flushSceneBurst(endPktForDuration: Int) {
            if (sceneBurstStartPkt >= 0 && sceneBurstTileCount >= 6 && graphicLayers.size < 40) {
                val startMs = CdgCompiler.packetToMs(sceneBurstStartPkt)
                val endMs = CdgCompiler.packetToMs(endPktForDuration.coerceAtLeast(sceneBurstLastPkt + 150))
                val durMs = (endMs - startMs).coerceIn(800L, 12_000L)
                // Verify frame has non-background content before saving as a GraphicLayerItem
                var nonBg = 0
                val px = decoder.pixels
                for (i in px.indices) {
                    if ((px[i].toInt() and 0x0F) != bgColorIndex) {
                        nonBg++
                        if (nonBg >= 24) break
                    }
                }
                if (nonBg >= 24) {
                    graphicLayers.add(
                        GraphicLayerItem(
                            id = "imp_gfx_${graphicLayers.size + 1}",
                            timeMs = startMs,
                            durationMs = durMs,
                            name = "Scene ${graphicLayers.size + 1}",
                            pixelsIndexed = px.copyOf()
                        )
                    )
                }
            }
            sceneBurstStartPkt = -1
            sceneBurstLastPkt = -1
            sceneBurstTileCount = 0
        }

        fun flushWipe() {
            val w = activeWipe ?: return
            if (w.packetCount >= 2 || (w.maxCol - w.minCol) >= 1) {
                rawWipes.add(w)
            }
            activeWipe = null
        }

        fun flushPaletteEvent() {
            if (pendingPalEventPkt >= 0) {
                paletteEvents.add(
                    PaletteEvent(
                        id = "imp_pal_${paletteEvents.size + 1}",
                        timeMs = CdgCompiler.packetToMs(pendingPalEventPkt),
                        colors = decoder.paletteColors.toList()
                    )
                )
                pendingPalEventPkt = -1
            }
        }

        for (pktIdx in packets.indices) {
            val pkt = packets[pktIdx]

            // Close pending grouped palette event once 250ms (75 pkts) pass
            if (pendingPalEventPkt >= 0 && pktIdx - lastPalEventPkt > 75) {
                flushPaletteEvent()
            }
            // Close pending scene draw burst once 350ms (105 pkts) of idle pass
            if (sceneBurstStartPkt >= 0 && pktIdx - sceneBurstLastPkt > 105) {
                flushSceneBurst(pktIdx)
            }
            // Close active row draw burst once 200ms pass
            activeDrawBurst?.let { db ->
                if (pktIdx - db.endPkt > 60) {
                    rowDrawHistory.add(db)
                    activeDrawBurst = null
                }
            }
            // Close active wipe once 450ms (135 pkts) pass
            activeWipe?.let { w ->
                if (pktIdx - w.endPkt > 135) {
                    flushWipe()
                }
            }

            if (!pkt.isGraphicsPacket) {
                continue
            }

            when (pkt.instruction) {
                CdgConstants.INSTR_LOAD_COLORS_LOW, CdgConstants.INSTR_LOAD_COLORS_HIGH -> {
                    decoder.processPacket(pkt)
                    if (!initialPaletteCaptured && pktIdx < 450) {
                        if (pkt.instruction == CdgConstants.INSTR_LOAD_COLORS_LOW) sawInitialLow = true
                        if (pkt.instruction == CdgConstants.INSTR_LOAD_COLORS_HIGH) sawInitialHigh = true
                        initialPalette = decoder.paletteColors.toList()
                        if (sawInitialLow && sawInitialHigh) {
                            initialPaletteCaptured = true
                        }
                    } else {
                        if (pendingPalEventPkt < 0) pendingPalEventPkt = pktIdx
                        lastPalEventPkt = pktIdx
                    }
                }

                CdgConstants.INSTR_MEMORY_PRESET -> {
                    val color = pkt.dataByte(0) and 0x0F
                    val repeat = pkt.dataByte(1) and 0x0F
                    if (repeat == 0) {
                        flushWipe()
                        flushSceneBurst(pktIdx)
                        if (!sawInitialClear && pktIdx < 60) {
                            bgColorIndex = color
                            sawInitialClear = true
                        } else if (pktIdx >= 60) {
                            clearEvents.add(
                                ClearEvent(
                                    id = "imp_clr_${clearEvents.size + 1}",
                                    timeMs = CdgCompiler.packetToMs(pktIdx),
                                    colorIndex = color,
                                    borderColorIndex = borderColorIndex,
                                    isScreenClear = true
                                )
                            )
                        }
                    }
                    decoder.processPacket(pkt)
                }

                CdgConstants.INSTR_BORDER_PRESET -> {
                    borderColorIndex = pkt.dataByte(0) and 0x0F
                    decoder.processPacket(pkt)
                }

                CdgConstants.INSTR_TILE_BLOCK -> {
                    val c0 = pkt.dataByte(0) and 0x0F
                    val c1 = pkt.dataByte(1) and 0x0F
                    val row = pkt.tileRow()
                    val col = pkt.tileCol()
                    if (row in 1 until (CdgConstants.TILES_Y - 1) && col in 1 until (CdgConstants.TILES_X - 1)) {
                        var hasNonBg = false
                        if (c0 != bgColorIndex || c1 != bgColorIndex) {
                            for (y in 0 until CdgConstants.TILE_HEIGHT) {
                                val bits = pkt.dataByte(4 + y) and 0x3F
                                if ((bits != 0 && c1 != bgColorIndex) || (bits != 0x3F && c0 != bgColorIndex)) {
                                    hasNonBg = true
                                    break
                                }
                            }
                        }
                        if (hasNonBg) {
                            lastNormalDrawPkt[row * CdgConstants.TILES_X + col] = pktIdx
                            val db = activeDrawBurst
                            if (db != null && pktIdx - db.endPkt <= 60 && row in (db.minRow - 2)..(db.maxRow + 2)) {
                                db.endPkt = pktIdx
                                if (row < db.minRow) db.minRow = row
                                if (row > db.maxRow) db.maxRow = row
                            } else {
                                if (db != null) rowDrawHistory.add(db)
                                activeDrawBurst = RowDrawBurst(pktIdx, pktIdx, row, row)
                            }
                            if (sceneBurstStartPkt < 0) sceneBurstStartPkt = pktIdx
                            sceneBurstLastPkt = pktIdx
                            sceneBurstTileCount++
                        }
                    }
                    decoder.processPacket(pkt)
                }

                CdgConstants.INSTR_TILE_BLOCK_XOR -> {
                    val c0 = pkt.dataByte(0) and 0x0F
                    val c1 = pkt.dataByte(1) and 0x0F
                    val row = pkt.tileRow()
                    val col = pkt.tileCol()
                    val validSafeTile = row in 1 until (CdgConstants.TILES_Y - 1) && col in 1 until (CdgConstants.TILES_X - 1)
                    val tileIdx = if (validSafeTile) row * CdgConstants.TILES_X + col else -1

                    // Inspect pixel changes BEFORE mutating decoder VRAM:
                    // - bgToFgPixels: drawing new text/graphics onto background via XOR (e.g. CdgEncoder optimal tile diff)
                    // - fgToFgPixels: karaoke wipe sweeping over already-drawn text (unsung -> sung)
                    var bgToFgPixels = 0
                    var fgToFgPixels = 0
                    var dominantOld = -1
                    var dominantNew = -1

                    if (validSafeTile && (c0 != 0 || c1 != 0)) {
                        val baseX = col * CdgConstants.TILE_WIDTH
                        val baseY = row * CdgConstants.TILE_HEIGHT
                        val oldCounts = IntArray(16)
                        for (dy in 0 until CdgConstants.TILE_HEIGHT) {
                            val bits = pkt.dataByte(4 + dy) and 0x3F
                            val yOff = (baseY + dy) * CdgConstants.SCREEN_WIDTH
                            for (dx in 0 until CdgConstants.TILE_WIDTH) {
                                val bit = (bits shr (5 - dx)) and 1
                                val xorVal = if (bit == 1) c1 else c0
                                if (xorVal == 0) continue
                                val oldColor = decoder.pixels[yOff + baseX + dx].toInt() and 0x0F
                                val newColor = oldColor xor xorVal
                                if (oldColor == bgColorIndex && newColor != bgColorIndex) {
                                    bgToFgPixels++
                                } else if (oldColor != bgColorIndex && newColor != bgColorIndex) {
                                    oldCounts[oldColor]++
                                    fgToFgPixels++
                                }
                            }
                        }
                        if (fgToFgPixels > 0) {
                            var bestCnt = 0
                            for (c in 0 until 16) {
                                if (oldCounts[c] > bestCnt) {
                                    bestCnt = oldCounts[c]
                                    dominantOld = c
                                    dominantNew = c xor c1
                                }
                            }
                        }
                    }

                    decoder.processPacket(pkt)

                    if (validSafeTile && bgToFgPixels > 0) {
                        // Track XOR-drawn tile in draw history and visual scene burst
                        lastNormalDrawPkt[tileIdx] = pktIdx
                        val db = activeDrawBurst
                        if (db != null && pktIdx - db.endPkt <= 60 && row in (db.minRow - 2)..(db.maxRow + 2)) {
                            db.endPkt = pktIdx
                            if (row < db.minRow) db.minRow = row
                            if (row > db.maxRow) db.maxRow = row
                        } else {
                            if (db != null) rowDrawHistory.add(db)
                            activeDrawBurst = RowDrawBurst(pktIdx, pktIdx, row, row)
                        }
                        if (sceneBurstStartPkt < 0) sceneBurstStartPkt = pktIdx
                        sceneBurstLastPkt = pktIdx
                        sceneBurstTileCount++
                    }

                    val isLikelyKaraokeWipe = validSafeTile &&
                        (c0 == 0 && c1 != 0) &&
                        fgToFgPixels > 0 &&
                        bgToFgPixels == 0 &&
                        dominantNew != bgColorIndex &&
                        (pktIdx - lastNormalDrawPkt[tileIdx] > 12)

                    if (isLikelyKaraokeWipe) {
                        val cur = activeWipe
                        val sameBand = cur != null &&
                            (pktIdx - cur.endPkt <= 135) &&
                            row in (cur.minRow - 1)..(cur.maxRow + 1) &&
                            !(col < cur.lastCol - 4 && (cur.maxCol - cur.minCol) >= 4)

                        val target = if (sameBand) {
                            cur.endPkt = pktIdx
                            if (row < cur.minRow) cur.minRow = row
                            if (row > cur.maxRow) cur.maxRow = row
                            if (col < cur.minCol) cur.minCol = col
                            if (col > cur.maxCol) cur.maxCol = col
                            if (col > cur.lastCol) cur.lastCol = col
                            cur.packetCount++
                            cur
                        } else {
                            flushWipe()
                            RawWipeBand(
                                startPkt = pktIdx,
                                endPkt = pktIdx,
                                minRow = row,
                                maxRow = row,
                                minCol = col,
                                maxCol = col,
                                lastCol = col,
                                packetCount = 1
                            ).also { activeWipe = it }
                        }
                        if (dominantOld >= 0) {
                            target.unsungCounts[dominantOld] = (target.unsungCounts[dominantOld] ?: 0) + fgToFgPixels
                            target.sungCounts[dominantNew] = (target.sungCounts[dominantNew] ?: 0) + fgToFgPixels
                        }
                    }
                }

                else -> decoder.processPacket(pkt)
            }
        }

        flushWipe()
        flushPaletteEvent()
        flushSceneBurst(packets.size)
        activeDrawBurst?.let { rowDrawHistory.add(it) }

        // Cluster vertical row bands to determine linesPerPage & each line's slot index (0 = top, 1 = 2nd, ...)
        val rowCenters = mutableListOf<Double>()
        for (w in rawWipes) {
            val cy = (w.minRow + w.maxRow) / 2.0
            val matchedIdx = rowCenters.indexOfFirst { abs(it - cy) <= 0.9 }
            if (matchedIdx < 0) {
                rowCenters.add(cy)
            }
        }
        rowCenters.sort()
        val detectedLinesPerPage = rowCenters.size.coerceIn(2, 4)

        // Build editable LyricLines & ImportedLyricRegions
        val globalUnsungCounts = mutableMapOf<Int, Int>()
        val globalSungCounts = mutableMapOf<Int, Int>()
        val lyricLines = mutableListOf<LyricLine>()
        val importedRegions = mutableListOf<ImportedLyricRegion>()

        var slot0LeftBias = 0
        var slot1RightBias = 0
        var leftBiasCount = 0
        var rightBiasCount = 0

        rawWipes.forEachIndexed { idx, w ->
            val startMs = CdgCompiler.packetToMs(w.startPkt)
            val endMs = CdgCompiler.packetToMs(w.endPkt).coerceAtLeast(startMs + 250L)
            val cy = (w.minRow + w.maxRow) / 2.0
            val slotIdx = rowCenters.indices.minByOrNull { abs(rowCenters[it] - cy) } ?: (idx % detectedLinesPerPage)

            // Find matching draw burst that painted THIS exact slot before it wiped
            val prevSameSlotWipeEnd = rawWipes.take(idx)
                .lastOrNull { prev ->
                    val prevCy = (prev.minRow + prev.maxRow) / 2.0
                    abs(prevCy - cy) <= 0.9 && prev.minRow <= w.maxRow && prev.maxRow >= w.minRow
                }
                ?.endPkt ?: 0
            val matchingDraw = rowDrawHistory.lastOrNull { db ->
                db.startPkt >= prevSameSlotWipeEnd &&
                    db.endPkt <= w.startPkt + 30 &&
                    db.startPkt >= (w.startPkt - 3600).coerceAtLeast(0) &&
                    db.minRow <= w.maxRow && db.maxRow >= w.minRow
            }
            val drawStartPkt = matchingDraw?.startPkt ?: w.startPkt

            w.unsungCounts.forEach { (c, n) -> globalUnsungCounts[c] = (globalUnsungCounts[c] ?: 0) + n }
            w.sungCounts.forEach { (c, n) -> globalSungCounts[c] = (globalSungCounts[c] ?: 0) + n }

            // Measure horizontal alignment bias in safe area (cols 1..48)
            val leftMargin = (w.minCol - 1).coerceAtLeast(0)
            val rightMargin = (48 - w.maxCol).coerceAtLeast(0)
            val isLeft = leftMargin + 4 < rightMargin
            val isRight = rightMargin + 4 < leftMargin
            if (isLeft) leftBiasCount++
            if (isRight) rightBiasCount++
            if (slotIdx == 0 && isLeft) slot0LeftBias++
            if (slotIdx == 1 && isRight) slot1RightBias++

            val lineId = "imp_line_${idx + 1}"
            val labelText = "Line ${idx + 1} (${formatTimeLabel(startMs)})"
            lyricLines.add(
                LyricLine(
                    id = lineId,
                    text = labelText,
                    startMs = startMs,
                    endMs = endMs,
                    isTimed = true
                )
            )
            importedRegions.add(
                ImportedLyricRegion(
                    lyricLineId = lineId,
                    originalStartMs = startMs,
                    originalEndMs = endMs,
                    originalText = labelText,
                    drawStartPkt = drawStartPkt,
                    wipeStartPkt = w.startPkt,
                    wipeEndPkt = w.endPkt,
                    minRow = w.minRow,
                    maxRow = w.maxRow,
                    minCol = w.minCol,
                    maxCol = w.maxCol,
                    lineSlotIndex = slotIdx
                )
            )
        }

        val detectedAlignment = when {
            rawWipes.size >= 2 && slot0LeftBias > 0 && slot1RightBias > 0 ->
                LyricTextAlignment.FIRST_LEFT_SECOND_RIGHT
            rawWipes.isNotEmpty() && leftBiasCount > rawWipes.size / 2 ->
                LyricTextAlignment.LEFT
            rawWipes.isNotEmpty() && rightBiasCount > rawWipes.size / 2 ->
                LyricTextAlignment.RIGHT
            else -> LyricTextAlignment.CENTER
        }

        val detectedUnsung = globalUnsungCounts.maxByOrNull { it.value }?.key ?: 1
        val detectedSung = globalSungCounts.maxByOrNull { it.value }?.key ?: 2
        val cfg = LyricDisplayConfig(
            titleCardEnabled = false,
            linesPerPage = detectedLinesPerPage,
            textAlignment = detectedAlignment,
            bgColorIndex = bgColorIndex,
            borderColorIndex = borderColorIndex,
            defaultUnsungColor = detectedUnsung,
            defaultSungColor = detectedSung
        )

        return DecompiledCdgResult(
            palette = initialPalette,
            paletteEvents = paletteEvents,
            clearEvents = clearEvents,
            graphicLayers = graphicLayers,
            lyricLines = lyricLines,
            lyricConfig = cfg,
            importedRegions = importedRegions
        )
    }

    private fun formatTimeLabel(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}
