package com.example.project

import com.example.cdg.CdgColor
import com.example.cdg.CdgConstants
import com.example.cdg.CdgEncoder
import com.example.cdg.CdgPacket
import com.example.lyrics.LyricLine
import com.example.lyrics.LyricSyllable
import com.example.lyrics.LyricVoice
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Compiles an event-based [CdgProject] into a 300 packets/sec CD+G stream.
 * - Preserves byte-identical original packets when [SourceMode.IMPORTED_CDG] has no edits.
 * - Inserts edits into empty packet slots unless [CdgProject.allowOverwriteOriginal] is enabled.
 * - Uses Smart Encoder frame diffing, smooth XOR wipes, auto-scheduler pre-draw, duet colors,
 *   title card, countdown dots, palette fades/cycling, and photo transitions.
 */
object CdgCompiler {

    private data class LyricPage(
        val lines: List<LyricLine>,
        val startMs: Long,
        val endMs: Long
    )

    private data class LyricSegment(
        val lines: List<LyricLine>,
        val startMs: Long,
        val endMs: Long
    )

    private data class WrappedLine(
        val text: String,
        val startMs: Long,
        val endMs: Long,
        val voice: LyricVoice,
        val syllables: List<LyricSyllable>
    )

    private data class PlacedSyllable(
        val mask: BooleanArray,
        val outlineMask: BooleanArray?,
        val startX: Int,
        val endX: Int,
        val minRow: Int,
        val maxRow: Int,
        val unsungColor: Int,
        val sungColor: Int,
        val unsungOutlineColor: Int,
        val sungOutlineColor: Int,
        val startMs: Long,
        val endMs: Long
    )

    private data class PreparedSlotLine(
        val line: LyricLine,
        val slot: Int,
        val bandTop: Int,
        val bandBottom: Int,
        val bandPixels: ByteArray, // (bandBottom - bandTop) * SCREEN_WIDTH
        val placedSyllables: List<PlacedSyllable>
    )

    private sealed interface SegmentOp {
        val timeMs: Long
        val priority: Int

        data class InitialDraw(
            override val timeMs: Long,
            val initialSlots: List<PreparedSlotLine>
        ) : SegmentOp {
            override val priority: Int get() = 0
        }

        data class WipeStep(
            override val timeMs: Long,
            val syllable: PlacedSyllable,
            val prevX: Int,
            val currX: Int
        ) : SegmentOp {
            override val priority: Int get() = 1
        }

        data class SlotSwap(
            override val timeMs: Long,
            val replacement: PreparedSlotLine
        ) : SegmentOp {
            override val priority: Int get() = 2
        }

        data class FinalClear(
            override val timeMs: Long
        ) : SegmentOp {
            override val priority: Int get() = 3
        }
    }

    private sealed interface TimelineDrawEvent {
        val sortTimeMs: Long
        val orderTieBreak: Int
        data class Clear(val event: ClearEvent) : TimelineDrawEvent {
            override val sortTimeMs: Long get() = event.timeMs
            override val orderTieBreak: Int get() = 0
        }
        data class Graphic(val layer: GraphicLayerItem) : TimelineDrawEvent {
            override val sortTimeMs: Long get() = layer.timeMs
            override val orderTieBreak: Int get() = 1
        }
        data class Lyrics(val pageIndex: Int, val page: LyricPage) : TimelineDrawEvent {
            override val sortTimeMs: Long get() = page.startMs
            override val orderTieBreak: Int get() = 2
        }
        data class RollingLyrics(val segmentIndex: Int, val segment: LyricSegment) : TimelineDrawEvent {
            override val sortTimeMs: Long get() = segment.startMs
            override val orderTieBreak: Int get() = 2
        }
    }

    fun compile(
        project: CdgProject,
        rasterizer: PixelTextRasterizer = BitmapFont5x7Rasterizer
    ): CompiledCdgResult {
        if (project.sourceMode == SourceMode.IMPORTED_CDG && !project.hasUserEditsOverOriginal) {
            return CompiledCdgResult(
                packets = project.originalPackets,
                budgetReport = analyzeBudget(project.originalPackets, emptyList(), 0)
            )
        }

        if (project.sourceMode == SourceMode.IMPORTED_CDG) {
            return compileOverImported(project, rasterizer)
        }

        return compileNewProject(project, rasterizer)
    }

    private fun compileOverImported(
        project: CdgProject,
        rasterizer: PixelTextRasterizer
    ): CompiledCdgResult {
        // If user edited lyric text, enabled Rebuild from Tracks, or selected a two-color outline wipe
        // on decompiled lyrics, rebuild cleanly from the editable tracks so every text/outline/alignment edit renders crisp.
        val hasDistinctOutlineWipe = project.importedRegions.isNotEmpty() &&
            project.lyricConfig.textOutlineEnabled &&
            project.lyricConfig.outlineColorIndex != project.lyricConfig.sungOutlineColorIndex
        if (project.rebuildImportedFromTracks || project.hasImportedTextEdit || hasDistinctOutlineWipe) {
            val cleanProject = project.copy(
                sourceMode = SourceMode.NEW_PROJECT,
                originalPackets = emptyList(),
                rawOverrides = emptyList(),
                // Exclude auto-extracted snapshot layers when rebuilding cleanly from lyrics so old pixels don't cover new lyrics
                graphicLayers = project.graphicLayers.filter { it.id !in project.importedOriginalGraphicIds },
                lyricConfig = project.lyricConfig.copy(titleCardEnabled = false)
            )
            return compileNewProject(cleanProject, rasterizer, isOverlay = false)
        }

        val slots = project.originalPackets.toMutableList()
        val maxEditedMs = maxOf(
            project.durationMs,
            project.lyricLines.filter { it.isTimed }.maxOfOrNull { it.endMs + 500L } ?: 0L
        )
        val minSlots = msToPacket(maxEditedMs)
        while (slots.size < minSlots) {
            slots.add(CdgPacket.EMPTY)
        }

        // 1) Live Palette / Screen Background / Outline Recoloring on imported CD+G
        if (project.hasImportedPaletteEdit) {
            val pal = project.palette.take(16).let { if (it.size == 16) it else CdgColor.defaultStudioPalette() }
            val lowPkt = CdgPacket.loadColors(highBank = false, colors = pal.subList(0, 8))
            val highPkt = CdgPacket.loadColors(highBank = true, colors = pal.subList(8, 16))
            var replacedLow = false
            var replacedHigh = false
            for (i in slots.indices) {
                val p = slots[i]
                if (!p.isGraphicsPacket) continue
                if (p.instruction == CdgConstants.INSTR_LOAD_COLORS_LOW) {
                    slots[i] = lowPkt
                    replacedLow = true
                } else if (p.instruction == CdgConstants.INSTR_LOAD_COLORS_HIGH) {
                    slots[i] = highPkt
                    replacedHigh = true
                }
            }
            if (!replacedLow && slots.isNotEmpty()) slots[0] = lowPkt
            if (!replacedHigh && slots.size > 1) slots[1] = highPkt
        }

        // 2) Live Horizontal Position / Alignment Shifting & Timeline Lyric Block Timing Moves
        if (project.importedRegions.isNotEmpty() &&
            (project.hasImportedAlignmentEdit || project.hasImportedRegionTimingEdit)
        ) {
            val currentLinesById = project.lyricLines.associateBy { it.id }
            val movedEntries = mutableListOf<Pair<Int, CdgPacket>>()

            project.importedRegions.forEachIndexed { rIdx, region ->
                val line = currentLinesById[region.lyricLineId]
                val widthCols = (region.maxCol - region.minCol).coerceAtLeast(1)
                val targetMinCol = if (project.hasImportedAlignmentEdit) {
                    computeAlignedMinCol(
                        alignment = project.lyricConfig.textAlignment,
                        slotIndex = region.lineSlotIndex,
                        widthCols = widthCols
                    )
                } else {
                    region.minCol
                }
                val deltaCol = targetMinCol - region.minCol
                val deltaPkts = if (line != null) {
                    msToPacket(line.startMs) - msToPacket(region.originalStartMs)
                } else {
                    0
                }

                // Extend window slightly past wipeEndPkt to also shift/move trailing row-clear tiles before next line in same slot
                val nextSameRowStart = project.importedRegions
                    .drop(rIdx + 1)
                    .firstOrNull { nxt -> nxt.minRow <= region.maxRow && nxt.maxRow >= region.minRow }
                    ?.drawStartPkt ?: slots.size
                val effectiveEndPkt = minOf(region.wipeEndPkt + 180, nextSameRowStart - 1, slots.size - 1)
                val startPkt = region.drawStartPkt.coerceIn(0, slots.size - 1)

                for (pktIdx in startPkt..effectiveEndPkt) {
                    val pkt = slots[pktIdx]
                    if (!pkt.isGraphicsPacket) continue
                    val isTile = pkt.instruction == CdgConstants.INSTR_TILE_BLOCK ||
                        pkt.instruction == CdgConstants.INSTR_TILE_BLOCK_XOR
                    if (!isTile) continue
                    val row = pkt.tileRow()
                    val col = pkt.tileCol()
                    if (row !in region.minRow..region.maxRow) continue
                    if (col !in (region.minCol - 1)..(region.maxCol + 1)) continue

                    if (line == null) {
                        // Line was deleted by user -> remove its tile packets cleanly
                        slots[pktIdx] = CdgPacket.EMPTY
                    } else {
                        val updatedPkt = if (deltaCol != 0) {
                            pkt.withShiftedTileCol((col + deltaCol).coerceIn(1, CdgConstants.TILES_X - 2))
                        } else {
                            pkt
                        }
                        if (deltaPkts != 0) {
                            slots[pktIdx] = CdgPacket.EMPTY
                            val targetIdx = (pktIdx + deltaPkts).coerceAtLeast(8)
                            movedEntries.add(targetIdx to updatedPkt)
                        } else if (deltaCol != 0) {
                            slots[pktIdx] = updatedPkt
                        }
                    }
                }
            }

            // Re-insert time-shifted packets into their new timestamps
            movedEntries.sortBy { it.first }
            for ((targetIdx, pkt) in movedEntries) {
                while (slots.size <= targetIdx + 30) {
                    slots.add(CdgPacket.EMPTY)
                }
                var cursor = targetIdx
                while (cursor < slots.size && !slots[cursor].isEmpty) {
                    cursor++
                    if (cursor >= slots.size) slots.add(CdgPacket.EMPTY)
                }
                slots[cursor] = pkt
            }
        }

        // 3) Apply direct raw overrides (Packet Inspector / CD+G Doctor)
        for (ov in project.rawOverrides) {
            if (ov.packetIndex in slots.indices) {
                slots[ov.packetIndex] = ov.packet
            }
        }

        // 4) Overlay ONLY newly added user events (new lyrics, new canvas layers, new clears, new palette events)
        val newPaletteEvents = project.paletteEvents.filter { it.id !in project.importedOriginalPaletteEventIds }
        val newClearEvents = project.clearEvents.filter { it.id !in project.importedOriginalClearIds }
        val newGraphicLayers = project.graphicLayers.filter { it.id !in project.importedOriginalGraphicIds }
        val newLyrics = if (project.importedRegions.isEmpty()) project.lyricLines else emptyList()

        val hasHighLevelEdits = newPaletteEvents.isNotEmpty() ||
            newClearEvents.isNotEmpty() ||
            newGraphicLayers.isNotEmpty() ||
            newLyrics.isNotEmpty()

        if (!hasHighLevelEdits) {
            return CompiledCdgResult(
                packets = slots,
                budgetReport = analyzeBudget(slots, emptyList(), 0)
            )
        }

        val overlayProject = project.copy(
            sourceMode = SourceMode.NEW_PROJECT,
            originalPackets = emptyList(),
            rawOverrides = emptyList(),
            paletteEvents = newPaletteEvents,
            clearEvents = newClearEvents,
            graphicLayers = newGraphicLayers,
            lyricLines = newLyrics,
            lyricConfig = project.lyricConfig.copy(titleCardEnabled = false)
        )
        val overlay = compileNewProject(overlayProject, rasterizer, isOverlay = true)
        val lateWarnings = mutableListOf<LateGraphicWarning>()
        var unplaced = 0

        for (i in overlay.packets.indices) {
            val pkt = overlay.packets[i]
            if (pkt.isEmpty) continue
            if (i >= slots.size) {
                while (slots.size <= i) slots.add(CdgPacket.EMPTY)
            }
            if (project.allowOverwriteOriginal || slots[i].isEmpty) {
                slots[i] = pkt
            } else {
                // Search nearby empty slot within +/- 150 packets (0.5s)
                var placed = false
                for (offset in 1..150) {
                    val forward = i + offset
                    if (forward < slots.size && slots[forward].isEmpty) {
                        slots[forward] = pkt
                        placed = true
                        break
                    }
                }
                if (!placed) {
                    unplaced++
                }
            }
        }
        if (unplaced > 0) {
            lateWarnings.add(
                LateGraphicWarning(
                    label = "$unplaced edited packets skipped (no empty slots; enable Overwrite to force)",
                    targetTimeMs = 0L,
                    actualTimeMs = 0L
                )
            )
        }

        return CompiledCdgResult(
            packets = slots,
            budgetReport = analyzeBudget(slots, lateWarnings + overlay.budgetReport.lateWarnings, unplaced)
        )
    }

    private fun computeAlignedMinCol(
        alignment: LyricTextAlignment,
        slotIndex: Int,
        widthCols: Int
    ): Int {
        val safeLeftCol = 2
        val safeRightCol = CdgConstants.TILES_X - 3 // 47 (1-tile margin inside safe area 1..48)
        val maxStartCol = (safeRightCol - widthCols).coerceAtLeast(safeLeftCol)
        val centerCol = ((safeLeftCol + maxStartCol) / 2).coerceIn(safeLeftCol, maxStartCol)
        return when (alignment) {
            LyricTextAlignment.LEFT -> safeLeftCol
            LyricTextAlignment.CENTER -> centerCol
            LyricTextAlignment.RIGHT -> maxStartCol
            LyricTextAlignment.FIRST_LEFT_SECOND_RIGHT -> if (slotIndex == 0) safeLeftCol else maxStartCol
            LyricTextAlignment.ALTERNATING_LEFT_RIGHT -> if (slotIndex % 2 == 0) safeLeftCol else maxStartCol
        }
    }

    private fun compileNewProject(
        project: CdgProject,
        rasterizer: PixelTextRasterizer,
        isOverlay: Boolean = false
    ): CompiledCdgResult {
        val cfg = project.lyricConfig
        val maxLyricMs = project.lyricLines.filter { it.isTimed }.maxOfOrNull { it.endMs } ?: 0L
        val maxLayerMs = project.graphicLayers.maxOfOrNull { it.timeMs + it.durationMs } ?: 0L
        val maxClearMs = project.clearEvents.maxOfOrNull { it.timeMs } ?: 0L
        val maxPalMs = project.paletteEvents.maxOfOrNull { it.timeMs + it.fadeDurationMs } ?: 0L
        val effectiveDurationMs = maxOf(project.durationMs, maxLyricMs + 800L, maxLayerMs, maxClearMs, maxPalMs, 5000L)

        val totalPackets = msToPacket(effectiveDurationMs).coerceAtLeast(300)
        val slots = ArrayList<CdgPacket?>(totalPackets)
        repeat(totalPackets) { slots.add(null) }

        val lateWarnings = mutableListOf<LateGraphicWarning>()
        var currentPalette = project.palette.take(16).let {
            if (it.size == 16) it else CdgColor.defaultStudioPalette()
        }
        val screenPixels = ByteArray(CdgConstants.PIXEL_COUNT) { cfg.bgColorIndex.toByte() }

        fun ensureSlotCapacity(index: Int) {
            while (slots.size <= index) {
                slots.add(null)
            }
        }

        fun placePackets(
            targetIdx: Int,
            packets: List<CdgPacket>,
            earliestIdx: Int = targetIdx,
            label: String = "Graphic",
            targetTimeMs: Long = packetToMs(targetIdx)
        ): Int {
            if (packets.isEmpty()) return targetIdx
            var cursor = earliestIdx.coerceAtLeast(0)
            var lastPlaced = cursor
            for (pkt in packets) {
                ensureSlotCapacity(cursor)
                while (cursor < slots.size && slots[cursor] != null) {
                    cursor++
                    ensureSlotCapacity(cursor)
                }
                slots[cursor] = pkt
                lastPlaced = cursor
                cursor++
            }
            if (lastPlaced > targetIdx + 15) { // > 50ms late
                lateWarnings.add(
                    LateGraphicWarning(
                        label = label,
                        targetTimeMs = targetTimeMs,
                        actualTimeMs = packetToMs(lastPlaced)
                    )
                )
            }
            return lastPlaced + 1
        }

        // 1) Initial palette & screen clear at t = 0 (skipped when overlaying on an imported CD+G)
        var initCursor = if (isOverlay) {
            0
        } else {
            placePackets(
                targetIdx = 0,
                packets = CdgEncoder.encodePalette(currentPalette) +
                    CdgEncoder.encodeScreenClear(cfg.bgColorIndex, cfg.borderColorIndex, repeatCount = 2),
                earliestIdx = 0,
                label = "Initial Clear"
            )
        }

        // 2) Title Card (if enabled and fits before first lyric or graphic; skipped on imported CD+G overlays)
        val firstLyricMs = project.lyricLines.filter { it.isTimed && !it.isClearLine }.minOfOrNull { it.startMs }
            ?: Long.MAX_VALUE
        if (!isOverlay && cfg.titleCardEnabled && (project.title.isNotBlank() || project.artist.isNotBlank())) {
            val titleEndMs = minOf(cfg.titleCardDurationMs, (firstLyricMs - 500L).coerceAtLeast(1200L))
            if (titleEndMs > 900L) {
                val titleFrame = renderTitleCard(project, cfg, rasterizer)
                val drawDiff = CdgEncoder.encodeFrameDiff(screenPixels, titleFrame)
                titleFrame.copyInto(screenPixels)
                initCursor = placePackets(
                    targetIdx = initCursor,
                    packets = drawDiff,
                    earliestIdx = initCursor,
                    label = "Title Card"
                )
                // Clear title card before lyrics start
                val clearTarget = msToPacket(titleEndMs)
                val blankFrame = ByteArray(CdgConstants.PIXEL_COUNT) { cfg.bgColorIndex.toByte() }
                val clearDiff = CdgEncoder.encodeFrameDiff(screenPixels, blankFrame)
                blankFrame.copyInto(screenPixels)
                placePackets(
                    targetIdx = clearTarget,
                    packets = clearDiff,
                    earliestIdx = maxOf(initCursor, clearTarget - 30),
                    label = "Title Card Clear"
                )
            }
        }

        // 3) Palette Events (instant, fades, and color cycling)
        for (pe in project.paletteEvents.sortedBy { it.timeMs }) {
            val startIdx = msToPacket(pe.timeMs)
            val targetColors = pe.colors.take(16).let { if (it.size == 16) it else currentPalette }
            if (pe.fadeDurationMs > 0) {
                val steps = (pe.fadeDurationMs / 80).coerceIn(2, 24)
                val prev = currentPalette
                for (s in 1..steps) {
                    val t = s.toFloat() / steps
                    val blended = (0 until 16).map { idx ->
                        val c0 = prev[idx]
                        val c1 = targetColors[idx]
                        CdgColor(
                            r4 = (c0.r4 + (c1.r4 - c0.r4) * t).roundToInt().coerceIn(0, 15),
                            g4 = (c0.g4 + (c1.g4 - c0.g4) * t).roundToInt().coerceIn(0, 15),
                            b4 = (c0.b4 + (c1.b4 - c0.b4) * t).roundToInt().coerceIn(0, 15)
                        )
                    }
                    val stepIdx = startIdx + msToPacket((pe.fadeDurationMs.toLong() * s) / steps)
                    placePackets(stepIdx, CdgEncoder.encodePalette(blended, currentPalette), stepIdx, "Palette Fade")
                    currentPalette = blended
                }
            } else {
                placePackets(startIdx, CdgEncoder.encodePalette(targetColors, currentPalette), startIdx, "Palette Change")
                currentPalette = targetColors
            }
            if (pe.cycleSteps > 0) {
                var rotating = currentPalette.toMutableList()
                for (step in 1..pe.cycleSteps) {
                    val rotated = rotating.toMutableList()
                    // Rotate palette indices 12..15 (accent slots) so lyrics stay readable
                    val tail = rotating[15]
                    for (k in 15 downTo 13) rotated[k] = rotating[k - 1]
                    rotated[12] = tail
                    val stepIdx = startIdx + msToPacket(pe.fadeDurationMs.toLong() + step.toLong() * pe.cycleIntervalMs)
                    placePackets(stepIdx, CdgEncoder.encodePalette(rotated, rotating), stepIdx, "Color Cycle")
                    rotating = rotated
                }
                currentPalette = rotating
            }
        }

        // 4) Compile Clear Events, Graphic Layers, and Lyric Pages/Rolling Segments in strict chronological order
        //    so screenPixels always reflects the exact decoded VRAM state before every frame diff.
        val timedLyrics = project.lyricLines.filter { it.isTimed }.sortedBy { it.startMs }
        val interruptTimesMs = (project.clearEvents.map { it.timeMs } + project.graphicLayers.map { it.timeMs }).sorted()
        val pages = if (cfg.displayMode == LyricDisplayMode.FULL_PAGE) {
            buildLyricPages(timedLyrics, cfg, rasterizer)
        } else emptyList()
        val rollingSegments = if (cfg.displayMode == LyricDisplayMode.ROLLING_SWAP) {
            buildRollingSegments(timedLyrics, cfg, rasterizer, interruptTimesMs)
        } else emptyList()

        var prevPageEndIdx = if (isOverlay) {
            0
        } else {
            maxOf(initCursor, msToPacket(if (cfg.titleCardEnabled) cfg.titleCardDurationMs else 400L))
        }
        val stepMask = BooleanArray(CdgConstants.PIXEL_COUNT)
        val outlineStepMask = BooleanArray(CdgConstants.PIXEL_COUNT)

        val orderedEvents = buildList<TimelineDrawEvent> {
            project.clearEvents.forEach { add(TimelineDrawEvent.Clear(it)) }
            project.graphicLayers.forEach { add(TimelineDrawEvent.Graphic(it)) }
            pages.forEachIndexed { idx, p -> add(TimelineDrawEvent.Lyrics(idx, p)) }
            rollingSegments.forEachIndexed { idx, seg -> add(TimelineDrawEvent.RollingLyrics(idx, seg)) }
        }.sortedWith(compareBy<TimelineDrawEvent> { it.sortTimeMs }.thenBy { it.orderTieBreak })

        for (ev in orderedEvents) {
            when (ev) {
                is TimelineDrawEvent.Clear -> {
                    val ce = ev.event
                    val idx = msToPacket(ce.timeMs)
                    val pkts = if (ce.isScreenClear) {
                        screenPixels.fill(ce.colorIndex.toByte())
                        CdgEncoder.encodeScreenClear(ce.colorIndex, ce.borderColorIndex, repeatCount = 1)
                    } else {
                        listOf(CdgPacket.borderPreset(ce.borderColorIndex))
                    }
                    prevPageEndIdx = maxOf(prevPageEndIdx, placePackets(idx, pkts, idx, "Screen Clear", ce.timeMs))
                }

                is TimelineDrawEvent.Graphic -> {
                    val layer = ev.layer
                    val startIdx = msToPacket(layer.timeMs)
                    if (layer.transition == GraphicTransition.NONE || layer.transitionDurationMs <= 0) {
                        val diff = CdgEncoder.encodeFrameDiff(screenPixels, layer.pixelsIndexed)
                        layer.pixelsIndexed.copyInto(screenPixels)
                        prevPageEndIdx = maxOf(prevPageEndIdx, placePackets(startIdx, diff, startIdx, layer.name, layer.timeMs))
                    } else {
                        val steps = 8
                        val stepDurMs = (layer.transitionDurationMs / steps).coerceAtLeast(50)
                        for (s in 1..steps) {
                            val progress = s.toFloat() / steps
                            val intermediate = blendTransitionFrame(screenPixels, layer.pixelsIndexed, layer.transition, progress)
                            val diff = CdgEncoder.encodeFrameDiff(screenPixels, intermediate)
                            intermediate.copyInto(screenPixels)
                            val stepIdx = msToPacket(layer.timeMs + (s - 1) * stepDurMs.toLong())
                            prevPageEndIdx = maxOf(
                                prevPageEndIdx,
                                placePackets(stepIdx, diff, stepIdx, "${layer.name} (${layer.transition.label})", layer.timeMs)
                            )
                        }
                    }
                }

                is TimelineDrawEvent.Lyrics -> {
                    val pageIndex = ev.pageIndex
                    val page = ev.page

                    val prevEndMs = if (pageIndex == 0) {
                        if (cfg.titleCardEnabled) cfg.titleCardDurationMs else 0L
                    } else {
                        pages[pageIndex - 1].endMs
                    }
                    val gapMs = page.startMs - prevEndMs
                    if (cfg.countdownDotsEnabled && gapMs >= cfg.countdownThresholdMs) {
                        scheduleCountdownDots(
                            pageStartMs = page.startMs,
                            screenPixels = screenPixels,
                            cfg = cfg,
                            placePackets = { tIdx, pkts, earliest, lbl ->
                                placePackets(tIdx, pkts, earliest, lbl, packetToMs(tIdx))
                            }
                        )
                    }

                    val slotCount = page.lines.size.coerceAtLeast(1)
                    val layout = computeSlotLayout(slotCount, cfg, rasterizer)
                    val targetPagePixels = screenPixels.copyOf()
                    clearSafeArea(targetPagePixels, cfg.bgColorIndex.toByte())
                    val pageWipeAssigned = BooleanArray(CdgConstants.PIXEL_COUNT)
                    val placedSyllables = mutableListOf<PlacedSyllable>()

                    page.lines.forEachIndexed { lineIdx, line ->
                        val bandTop = layout.bandTops[lineIdx]
                        val bandBottom = layout.bandBottoms[lineIdx]
                        val lineY = layout.lineYs[lineIdx]
                        placedSyllables.addAll(
                            rasterizeLineIntoBuffer(
                                line = line,
                                lineY = lineY,
                                clipTop = bandTop,
                                clipBottom = bandBottom,
                                targetPixels = targetPagePixels,
                                wipeAssigned = pageWipeAssigned,
                                cfg = cfg,
                                rasterizer = rasterizer,
                                lineIndex = lineIdx
                            )
                        )
                    }

                    val pageStartIdx = msToPacket(page.startMs)
                    val pageDrawPackets = CdgEncoder.encodeFrameDiff(screenPixels, targetPagePixels)
                    targetPagePixels.copyInto(screenPixels)
                    val idealPreDrawLead = maxOf(pageDrawPackets.size + 30, 150)
                    val preDrawStartIdx = maxOf(prevPageEndIdx, (pageStartIdx - idealPreDrawLead).coerceAtLeast(0))
                    placePackets(
                        targetIdx = pageStartIdx,
                        packets = pageDrawPackets,
                        earliestIdx = preDrawStartIdx,
                        label = "Lyric Page ${pageIndex + 1} Pre-Draw",
                        targetTimeMs = page.startMs
                    )

                    for (ps in placedSyllables) {
                        emitSyllableWipes(
                            ps = ps,
                            wipeStyle = cfg.wipeStyle,
                            stepMask = stepMask,
                            outlineStepMask = outlineStepMask,
                            screenPixels = screenPixels,
                            placePackets = { tIdx, pkts, earliest, lbl, tMs ->
                                placePackets(tIdx, pkts, earliest, lbl, tMs)
                            }
                        )
                    }

                    val nextPageStartMs = pages.getOrNull(pageIndex + 1)?.startMs ?: (page.endMs + 1000L)
                    val clearAtMs = minOf(page.endMs + 250L, nextPageStartMs - 150L).coerceAtLeast(page.endMs)
                    val clearIdx = msToPacket(clearAtMs)
                    val clearedBuf = screenPixels.copyOf()
                    clearSafeArea(clearedBuf, cfg.bgColorIndex.toByte())
                    val clearPkts = CdgEncoder.encodeFrameDiff(screenPixels, clearedBuf)
                    clearedBuf.copyInto(screenPixels)
                    prevPageEndIdx = placePackets(clearIdx, clearPkts, clearIdx, "Page Clear", clearAtMs)
                }

                is TimelineDrawEvent.RollingLyrics -> {
                    val segIndex = ev.segmentIndex
                    val seg = ev.segment
                    if (seg.lines.isEmpty()) continue

                    val prevEndMs = if (segIndex == 0) {
                        if (cfg.titleCardEnabled) cfg.titleCardDurationMs else 0L
                    } else {
                        rollingSegments[segIndex - 1].endMs
                    }
                    val gapMs = seg.startMs - prevEndMs
                    if (cfg.countdownDotsEnabled && gapMs >= cfg.countdownThresholdMs) {
                        scheduleCountdownDots(
                            pageStartMs = seg.startMs,
                            screenPixels = screenPixels,
                            cfg = cfg,
                            placePackets = { tIdx, pkts, earliest, lbl ->
                                placePackets(tIdx, pkts, earliest, lbl, packetToMs(tIdx))
                            }
                        )
                    }

                    val slotCount = cfg.linesPerPage.coerceIn(2, 4)
                    val activeSlots = minOf(slotCount, seg.lines.size)
                    val layout = computeSlotLayout(slotCount, cfg, rasterizer)
                    val tempFullBuf = ByteArray(CdgConstants.PIXEL_COUNT)
                    val tempWipeAssigned = BooleanArray(CdgConstants.PIXEL_COUNT)

                    val prepared = seg.lines.mapIndexed { k, line ->
                        val slot = k % slotCount
                        val bandTop = layout.bandTops[slot]
                        val bandBottom = layout.bandBottoms[slot]
                        val lineY = layout.lineYs[slot]
                        val bg = cfg.bgColorIndex.toByte()
                        val bandStart = bandTop * CdgConstants.SCREEN_WIDTH
                        val bandEnd = bandBottom * CdgConstants.SCREEN_WIDTH
                        tempFullBuf.fill(bg, bandStart, bandEnd)
                        tempWipeAssigned.fill(false, bandStart, bandEnd)

                        val placed = rasterizeLineIntoBuffer(
                            line = line,
                            lineY = lineY,
                            clipTop = bandTop,
                            clipBottom = bandBottom,
                            targetPixels = tempFullBuf,
                            wipeAssigned = tempWipeAssigned,
                            cfg = cfg,
                            rasterizer = rasterizer,
                            lineIndex = slot
                        )
                        val bandCopy = tempFullBuf.copyOfRange(bandStart, bandEnd)
                        PreparedSlotLine(
                            line = line,
                            slot = slot,
                            bandTop = bandTop,
                            bandBottom = bandBottom,
                            bandPixels = bandCopy,
                            placedSyllables = placed
                        )
                    }

                    // Collect all segment operations chronologically so slot swaps and concurrent wipes never collide
                    val ops = mutableListOf<SegmentOp>()
                    ops.add(SegmentOp.InitialDraw(seg.startMs, prepared.take(activeSlots)))

                    for (k in prepared.indices) {
                        val prep = prepared[k]
                        for (ps in prep.placedSyllables) {
                            if (cfg.wipeStyle == LyricWipeStyle.SYLLABLE_SNAP) {
                                if (ps.endX > ps.startX) {
                                    ops.add(SegmentOp.WipeStep(ps.startMs, ps, ps.startX, ps.endX))
                                }
                            } else {
                                val widthPx = (ps.endX - ps.startX).coerceAtLeast(1)
                                val durMs = (ps.endMs - ps.startMs).coerceAtLeast(40L)
                                val numSteps = (durMs / 35L).toInt().coerceIn(2, widthPx.coerceAtMost(24))
                                var prevX = ps.startX
                                for (step in 1..numSteps) {
                                    val currX = if (step == numSteps) ps.endX else {
                                        ps.startX + ((widthPx * step) / numSteps)
                                    }
                                    if (currX > prevX) {
                                        val tMs = ps.startMs + ((durMs * (step - 1)) / numSteps)
                                        ops.add(SegmentOp.WipeStep(tMs, ps, prevX, currX))
                                        prevX = currX
                                    }
                                }
                            }
                        }

                        // Once line k finishes, swap its slot in-place with line k + slotCount while other lines stay on screen
                        val nextIdx = k + slotCount
                        if (nextIdx < prepared.size) {
                            val nextLine = prepared[nextIdx].line
                            val delayMs = cfg.rollingReplaceDelayMs.coerceIn(0L, 1200L)
                            val latestSwapMs = (nextLine.startMs - 320L).coerceAtLeast(prep.line.endMs + 20L)
                            val swapAtMs = (prep.line.endMs + delayMs).coerceAtMost(latestSwapMs)
                            ops.add(SegmentOp.SlotSwap(swapAtMs, prepared[nextIdx]))
                        }
                    }

                    val nextSegStartMs = rollingSegments.getOrNull(segIndex + 1)?.startMs ?: (seg.endMs + 1000L)
                    val clearAtMs = minOf(seg.endMs + 250L, nextSegStartMs - 150L).coerceAtLeast(seg.endMs)
                    ops.add(SegmentOp.FinalClear(clearAtMs))

                    ops.sortWith(compareBy<SegmentOp> { it.timeMs }.thenBy { it.priority })

                    for (op in ops) {
                        when (op) {
                            is SegmentOp.InitialDraw -> {
                                val targetBuf = screenPixels.copyOf()
                                clearSafeArea(targetBuf, cfg.bgColorIndex.toByte())
                                for (slotLine in op.initialSlots) {
                                    applyBandIntoBuffer(targetBuf, slotLine)
                                }
                                val drawPkts = CdgEncoder.encodeFrameDiff(screenPixels, targetBuf)
                                targetBuf.copyInto(screenPixels)
                                val targetIdx = msToPacket(op.timeMs)
                                val idealLead = maxOf(drawPkts.size + 30, 150)
                                val earliestIdx = maxOf(prevPageEndIdx, (targetIdx - idealLead).coerceAtLeast(0))
                                placePackets(
                                    targetIdx = targetIdx,
                                    packets = drawPkts,
                                    earliestIdx = earliestIdx,
                                    label = "Rolling Lyrics ${segIndex + 1} Pre-Draw",
                                    targetTimeMs = op.timeMs
                                )
                            }

                            is SegmentOp.WipeStep -> {
                                val ps = op.syllable
                                val hasOutlineWipe = ps.outlineMask != null && ps.unsungOutlineColor != ps.sungOutlineColor
                                stepMask.fill(false)
                                if (hasOutlineWipe) outlineStepMask.fill(false)
                                var anyFg = false
                                var anyOutline = false
                                for (row in ps.minRow..ps.maxRow) {
                                    val y0 = row * CdgConstants.TILE_HEIGHT
                                    val y1 = y0 + CdgConstants.TILE_HEIGHT
                                    for (py in y0 until y1) {
                                        val rowOff = py * CdgConstants.SCREEN_WIDTH
                                        for (px in op.prevX until op.currX) {
                                            val idx = rowOff + px
                                            if (ps.mask[idx]) {
                                                stepMask[idx] = true
                                                screenPixels[idx] = ps.sungColor.toByte()
                                                anyFg = true
                                            } else if (hasOutlineWipe && ps.outlineMask[idx]) {
                                                outlineStepMask[idx] = true
                                                screenPixels[idx] = ps.sungOutlineColor.toByte()
                                                anyOutline = true
                                            }
                                        }
                                    }
                                }
                                if (anyFg || anyOutline) {
                                    val minCol = (op.prevX / CdgConstants.TILE_WIDTH).coerceIn(1, CdgConstants.TILES_X - 2)
                                    val maxCol = ((op.currX - 1) / CdgConstants.TILE_WIDTH).coerceIn(1, CdgConstants.TILES_X - 2)
                                    val wipePkts = ArrayList<CdgPacket>()
                                    if (anyFg) {
                                        wipePkts.addAll(
                                            CdgEncoder.encodeWipeStep(
                                                newlyWipedMask = stepMask,
                                                unsungColor = ps.unsungColor,
                                                sungColor = ps.sungColor,
                                                minRow = ps.minRow,
                                                maxRow = ps.maxRow,
                                                minCol = minCol,
                                                maxCol = maxCol
                                            )
                                        )
                                    }
                                    if (anyOutline) {
                                        wipePkts.addAll(
                                            CdgEncoder.encodeWipeStep(
                                                newlyWipedMask = outlineStepMask,
                                                unsungColor = ps.unsungOutlineColor,
                                                sungColor = ps.sungOutlineColor,
                                                minRow = ps.minRow,
                                                maxRow = ps.maxRow,
                                                minCol = minCol,
                                                maxCol = maxCol
                                            )
                                        )
                                    }
                                    val tIdx = msToPacket(op.timeMs)
                                    placePackets(tIdx, wipePkts, tIdx, "Lyric Wipe", op.timeMs)
                                }
                            }

                            is SegmentOp.SlotSwap -> {
                                val targetBuf = screenPixels.copyOf()
                                applyBandIntoBuffer(targetBuf, op.replacement)
                                val diffPkts = CdgEncoder.encodeFrameDiff(screenPixels, targetBuf)
                                targetBuf.copyInto(screenPixels)
                                val tIdx = msToPacket(op.timeMs)
                                placePackets(tIdx, diffPkts, tIdx, "Line Slot ${op.replacement.slot + 1} Swap", op.timeMs)
                            }

                            is SegmentOp.FinalClear -> {
                                val clearedBuf = screenPixels.copyOf()
                                clearSafeArea(clearedBuf, cfg.bgColorIndex.toByte())
                                val clearPkts = CdgEncoder.encodeFrameDiff(screenPixels, clearedBuf)
                                clearedBuf.copyInto(screenPixels)
                                val clearIdx = msToPacket(op.timeMs)
                                prevPageEndIdx = placePackets(clearIdx, clearPkts, clearIdx, "Lyrics Clear", op.timeMs)
                            }
                        }
                    }
                }
            }
        }

        val finalPackets = slots.map { it ?: CdgPacket.EMPTY }
        return CompiledCdgResult(
            packets = finalPackets,
            budgetReport = analyzeBudget(finalPackets, lateWarnings, 0)
        )
    }

    private data class SlotLayout(
        val lineYs: IntArray,
        val bandTops: IntArray,
        val bandBottoms: IntArray
    )

    private fun computeSlotLayout(
        slotCount: Int,
        cfg: LyricDisplayConfig,
        rasterizer: PixelTextRasterizer
    ): SlotLayout {
        val count = slotCount.coerceIn(1, 4)
        val lineHeight = rasterizer.lineHeight(cfg.fontOption, cfg.fontSizePx)
        val idealSpacing = (lineHeight * 0.45f).roundToInt().coerceAtLeast(6)
        val maxSpacing = if (count > 1) {
            ((CdgConstants.SAFE_HEIGHT - 16 - count * lineHeight) / (count - 1)).coerceAtLeast(4)
        } else idealSpacing
        val lineSpacing = minOf(idealSpacing, maxSpacing)
        val totalBlockHeight = count * lineHeight + (count - 1) * lineSpacing
        val minTop = CdgConstants.SAFE_TOP + 4
        val maxTop = (CdgConstants.SAFE_BOTTOM - totalBlockHeight - 4).coerceAtLeast(minTop)
        val topY = (CdgConstants.SAFE_TOP + ((CdgConstants.SAFE_HEIGHT - totalBlockHeight) / 2)).coerceIn(minTop, maxTop)

        val lineYs = IntArray(count) { s -> topY + s * (lineHeight + lineSpacing) }
        val topOutlinePad = if (cfg.textOutlineEnabled) cfg.textOutlineThicknessPx.coerceIn(1, 2) + 2 else 2
        val bottomFxPad = maxOf(
            if (cfg.textOutlineEnabled) cfg.textOutlineThicknessPx.coerceIn(1, 2) + 2 else 2,
            if (cfg.textShadowEnabled) cfg.textShadowOffsetY.coerceIn(1, 4) + 2 else 2
        )
        val bandTops = IntArray(count)
        val bandBottoms = IntArray(count)
        for (s in 0 until count) {
            bandTops[s] = if (s == 0) {
                (lineYs[0] - topOutlinePad).coerceAtLeast(CdgConstants.SAFE_TOP)
            } else {
                (lineYs[s - 1] + lineHeight + lineSpacing / 2).coerceIn(CdgConstants.SAFE_TOP, CdgConstants.SAFE_BOTTOM)
            }
            bandBottoms[s] = if (s == count - 1) {
                (lineYs[s] + lineHeight + bottomFxPad).coerceAtMost(CdgConstants.SAFE_BOTTOM)
            } else {
                (lineYs[s] + lineHeight + lineSpacing / 2).coerceIn(bandTops[s] + 1, CdgConstants.SAFE_BOTTOM)
            }
        }
        return SlotLayout(lineYs, bandTops, bandBottoms)
    }

    private fun applyBandIntoBuffer(targetBuf: ByteArray, slotLine: PreparedSlotLine) {
        val w = CdgConstants.SCREEN_WIDTH
        for (py in slotLine.bandTop until slotLine.bandBottom) {
            val srcOff = (py - slotLine.bandTop) * w + CdgConstants.SAFE_LEFT
            val dstOff = py * w + CdgConstants.SAFE_LEFT
            slotLine.bandPixels.copyInto(
                destination = targetBuf,
                destinationOffset = dstOff,
                startIndex = srcOff,
                endIndex = srcOff + CdgConstants.SAFE_WIDTH
            )
        }
    }

    private fun rasterizeLineIntoBuffer(
        line: LyricLine,
        lineY: Int,
        clipTop: Int,
        clipBottom: Int,
        targetPixels: ByteArray,
        wipeAssigned: BooleanArray,
        cfg: LyricDisplayConfig,
        rasterizer: PixelTextRasterizer,
        lineIndex: Int = 0
    ): List<PlacedSyllable> {
        val lineWidth = rasterizer.measureTextWidth(line.text, cfg.fontOption, cfg.fontSizePx)
            .coerceAtMost(CdgConstants.SAFE_WIDTH - 12)
        val startX = when (cfg.textAlignment) {
            LyricTextAlignment.LEFT -> CdgConstants.SAFE_LEFT + 8
            LyricTextAlignment.CENTER -> CdgConstants.SAFE_LEFT + ((CdgConstants.SAFE_WIDTH - lineWidth) / 2).coerceAtLeast(4)
            LyricTextAlignment.RIGHT -> (CdgConstants.SAFE_RIGHT - 8 - lineWidth).coerceAtLeast(CdgConstants.SAFE_LEFT + 4)
            LyricTextAlignment.ALTERNATING_LEFT_RIGHT -> {
                if (lineIndex % 2 == 0) CdgConstants.SAFE_LEFT + 8
                else (CdgConstants.SAFE_RIGHT - 8 - lineWidth).coerceAtLeast(CdgConstants.SAFE_LEFT + 4)
            }
            LyricTextAlignment.FIRST_LEFT_SECOND_RIGHT -> {
                if (lineIndex == 0) CdgConstants.SAFE_LEFT + 8
                else (CdgConstants.SAFE_RIGHT - 8 - lineWidth).coerceAtLeast(CdgConstants.SAFE_LEFT + 4)
            }
        }

        val (unsungColor, sungColor) = voiceColors(line.voice, cfg)
        var cursorX = startX
        val syls = if (line.syllables.isNotEmpty()) {
            line.syllables
        } else {
            listOf(LyricSyllable(line.text, line.startMs, line.endMs, isEstimated = true))
        }

        // Pre-rasterize every syllable so shadow, outline, and foreground render in clean non-overlapping passes
        data class RasterizedSyl(val syl: LyricSyllable, val mask: TextMask, val x: Int)
        val rasterized = ArrayList<RasterizedSyl>(syls.size)
        for (syl in syls) {
            val mask = rasterizer.rasterize(syl.text, cfg.fontOption, cfg.fontSizePx)
            rasterized.add(RasterizedSyl(syl, mask, cursorX))
            cursorX += rasterizer.measureTextWidth(syl.text, cfg.fontOption, cfg.fontSizePx)
        }

        // Pass 1: Black drop shadow (clipped strictly to this slot band)
        if (cfg.textShadowEnabled) {
            val shadowColor = (cfg.shadowColorIndex and 0x0F).toByte()
            val sx = cfg.textShadowOffsetX.coerceIn(1, 4)
            val sy = cfg.textShadowOffsetY.coerceIn(1, 4)
            val steps = maxOf(sx, sy)
            for (item in rasterized) {
                val mask = item.mask
                val baseX = item.x
                for (my in 0 until mask.height) {
                    val py = lineY + my
                    for (mx in 0 until mask.width) {
                        if (!mask.pixels[my * mask.width + mx]) continue
                        val px = baseX + mx
                        for (st in 1..steps) {
                            val dx = ((sx * st) + steps - 1) / steps
                            val dy = ((sy * st) + steps - 1) / steps
                            val spx = px + dx
                            val spy = py + dy
                            if (spx in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT &&
                                spy in clipTop until clipBottom
                            ) {
                                targetPixels[spy * CdgConstants.SCREEN_WIDTH + spx] = shadowColor
                            }
                        }
                    }
                }
            }
        }

        // Precompute full foreground glyph mask for the line so outline pixels never collide with glyph pixels
        val lineGlyphMask = BooleanArray(CdgConstants.PIXEL_COUNT)
        for (item in rasterized) {
            val mask = item.mask
            val baseX = item.x
            for (my in 0 until mask.height) {
                val py = lineY + my
                if (py !in clipTop until clipBottom) continue
                for (mx in 0 until mask.width) {
                    if (mask.pixels[my * mask.width + mx]) {
                        val px = baseX + mx
                        if (px in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT) {
                            lineGlyphMask[py * CdgConstants.SCREEN_WIDTH + px] = true
                        }
                    }
                }
            }
        }

        // Pass 2: Crisp 1px or 2px text outline (clipped strictly to this slot band)
        // Also records per-syllable outline wipe masks when sungOutlineColorIndex != outlineColorIndex!
        val unsungOutlineColor = cfg.outlineColorIndex and 0x0F
        val sungOutlineColor = cfg.sungOutlineColorIndex and 0x0F
        val shouldWipeOutline = cfg.textOutlineEnabled && unsungOutlineColor != sungOutlineColor
        val outlineWipeAssigned = if (shouldWipeOutline) BooleanArray(CdgConstants.PIXEL_COUNT) else null
        val perSylOutlineMasks = if (shouldWipeOutline) Array(rasterized.size) { BooleanArray(CdgConstants.PIXEL_COUNT) } else null
        val outlineRadius = if (cfg.textOutlineEnabled) cfg.textOutlineThicknessPx.coerceIn(1, 2) else 0

        if (cfg.textOutlineEnabled) {
            val outlineColorByte = unsungOutlineColor.toByte()
            val radius = outlineRadius
            rasterized.forEachIndexed { sylIdx, item ->
                val mask = item.mask
                val baseX = item.x
                val sylOutline = perSylOutlineMasks?.get(sylIdx)
                for (my in 0 until mask.height) {
                    val py = lineY + my
                    for (mx in 0 until mask.width) {
                        if (!mask.pixels[my * mask.width + mx]) continue
                        val px = baseX + mx
                        if (px in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT &&
                            py in clipTop until clipBottom
                        ) {
                            for (oy in -radius..radius) {
                                for (ox in -radius..radius) {
                                    if (ox == 0 && oy == 0) continue
                                    if (radius == 2 && abs(ox) == 2 && abs(oy) == 2) continue
                                    val npx = px + ox
                                    val npy = py + oy
                                    if (npx in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT &&
                                        npy in clipTop until clipBottom
                                    ) {
                                        val nIdx = npy * CdgConstants.SCREEN_WIDTH + npx
                                        if (!lineGlyphMask[nIdx]) {
                                            targetPixels[nIdx] = outlineColorByte
                                            if (sylOutline != null && outlineWipeAssigned != null && !outlineWipeAssigned[nIdx]) {
                                                outlineWipeAssigned[nIdx] = true
                                                sylOutline[nIdx] = true
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Pass 3: Unsung foreground glyph pixels (always clean on top of shadow & outline; owned by at most one syllable)
        val placedSyllables = mutableListOf<PlacedSyllable>()
        rasterized.forEachIndexed { sylIdx, item ->
            val mask = item.mask
            val baseX = item.x
            val syl = item.syl
            val sylMaskFull = BooleanArray(CdgConstants.PIXEL_COUNT)
            val sylOutline = perSylOutlineMasks?.get(sylIdx)
            var minPy = clipBottom
            var maxPy = clipTop

            for (my in 0 until mask.height) {
                val py = lineY + my
                if (py !in clipTop until clipBottom) continue
                for (mx in 0 until mask.width) {
                    if (mask.pixels[my * mask.width + mx]) {
                        val px = baseX + mx
                        if (px in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT) {
                            val idx = py * CdgConstants.SCREEN_WIDTH + px
                            targetPixels[idx] = unsungColor.toByte()
                            if (!wipeAssigned[idx]) {
                                wipeAssigned[idx] = true
                                sylMaskFull[idx] = true
                                if (py < minPy) minPy = py
                                if (py > maxPy) maxPy = py
                            }
                        }
                    }
                }
            }

            if (sylOutline != null && minPy <= maxPy) {
                minPy = (minPy - outlineRadius).coerceAtLeast(clipTop)
                maxPy = (maxPy + outlineRadius).coerceAtMost(clipBottom - 1)
            }
            val sylStartX = (baseX - if (sylOutline != null) outlineRadius else 0)
                .coerceAtLeast(CdgConstants.SAFE_LEFT)
            val sylEndX = (baseX + mask.width + if (sylOutline != null) outlineRadius else 0)
                .coerceAtMost(CdgConstants.SAFE_RIGHT)
            if (minPy <= maxPy) {
                placedSyllables.add(
                    PlacedSyllable(
                        mask = sylMaskFull,
                        outlineMask = sylOutline,
                        startX = sylStartX,
                        endX = sylEndX,
                        minRow = (minPy / CdgConstants.TILE_HEIGHT).coerceIn(1, CdgConstants.TILES_Y - 2),
                        maxRow = (maxPy / CdgConstants.TILE_HEIGHT).coerceIn(1, CdgConstants.TILES_Y - 2),
                        unsungColor = unsungColor,
                        sungColor = sungColor,
                        unsungOutlineColor = unsungOutlineColor,
                        sungOutlineColor = sungOutlineColor,
                        startMs = syl.startMs,
                        endMs = syl.endMs
                    )
                )
            }
        }
        return placedSyllables
    }

    private fun emitSyllableWipes(
        ps: PlacedSyllable,
        wipeStyle: LyricWipeStyle,
        stepMask: BooleanArray,
        outlineStepMask: BooleanArray,
        screenPixels: ByteArray,
        placePackets: (Int, List<CdgPacket>, Int, String, Long) -> Int
    ) {
        val hasOutlineWipe = ps.outlineMask != null && ps.unsungOutlineColor != ps.sungOutlineColor

        fun emitSlice(x0: Int, x1: Int, tMs: Long, label: String) {
            stepMask.fill(false)
            if (hasOutlineWipe) outlineStepMask.fill(false)
            var anyFg = false
            var anyOutline = false
            for (row in ps.minRow..ps.maxRow) {
                val y0 = row * CdgConstants.TILE_HEIGHT
                val y1 = y0 + CdgConstants.TILE_HEIGHT
                for (py in y0 until y1) {
                    val rowOff = py * CdgConstants.SCREEN_WIDTH
                    for (px in x0 until x1) {
                        val idx = rowOff + px
                        if (ps.mask[idx]) {
                            stepMask[idx] = true
                            screenPixels[idx] = ps.sungColor.toByte()
                            anyFg = true
                        } else if (hasOutlineWipe && ps.outlineMask[idx]) {
                            outlineStepMask[idx] = true
                            screenPixels[idx] = ps.sungOutlineColor.toByte()
                            anyOutline = true
                        }
                    }
                }
            }
            if (anyFg || anyOutline) {
                val minCol = (x0 / CdgConstants.TILE_WIDTH).coerceIn(1, CdgConstants.TILES_X - 2)
                val maxCol = ((x1 - 1) / CdgConstants.TILE_WIDTH).coerceIn(1, CdgConstants.TILES_X - 2)
                val wipePackets = ArrayList<CdgPacket>()
                if (anyFg) {
                    wipePackets.addAll(
                        CdgEncoder.encodeWipeStep(
                            newlyWipedMask = stepMask,
                            unsungColor = ps.unsungColor,
                            sungColor = ps.sungColor,
                            minRow = ps.minRow,
                            maxRow = ps.maxRow,
                            minCol = minCol,
                            maxCol = maxCol
                        )
                    )
                }
                if (anyOutline) {
                    wipePackets.addAll(
                        CdgEncoder.encodeWipeStep(
                            newlyWipedMask = outlineStepMask,
                            unsungColor = ps.unsungOutlineColor,
                            sungColor = ps.sungOutlineColor,
                            minRow = ps.minRow,
                            maxRow = ps.maxRow,
                            minCol = minCol,
                            maxCol = maxCol
                        )
                    )
                }
                val tIdx = msToPacket(tMs)
                placePackets(tIdx, wipePackets, tIdx, label, tMs)
            }
        }

        if (wipeStyle == LyricWipeStyle.SYLLABLE_SNAP) {
            if (ps.endX <= ps.startX) return
            emitSlice(ps.startX, ps.endX, ps.startMs, "Lyric Snap")
            return
        }

        val widthPx = (ps.endX - ps.startX).coerceAtLeast(1)
        val durMs = (ps.endMs - ps.startMs).coerceAtLeast(40L)
        val numSteps = (durMs / 35L).toInt().coerceIn(2, widthPx.coerceAtMost(24))
        var prevX = ps.startX
        for (step in 1..numSteps) {
            val currX = if (step == numSteps) ps.endX else {
                ps.startX + ((widthPx * step) / numSteps)
            }
            if (currX > prevX) {
                val tMs = ps.startMs + ((durMs * (step - 1)) / numSteps)
                emitSlice(prevX, currX, tMs, "Lyric Wipe")
                prevX = currX
            }
        }
    }

    private fun buildRollingSegments(
        lines: List<LyricLine>,
        cfg: LyricDisplayConfig,
        rasterizer: PixelTextRasterizer,
        interruptTimesMs: List<Long>
    ): List<LyricSegment> {
        val maxLineW = CdgConstants.SAFE_WIDTH - 24
        val segments = mutableListOf<LyricSegment>()
        val current = mutableListOf<LyricLine>()

        fun flushSegment() {
            if (current.isEmpty()) return
            segments.add(
                LyricSegment(
                    lines = current.toList(),
                    startMs = current.first().startMs,
                    endMs = current.maxOf { it.endMs }
                )
            )
            current.clear()
        }

        for (line in lines) {
            if (line.isClearLine || line.text.isBlank()) {
                flushSegment()
                continue
            }
            val prevEnd = current.lastOrNull()?.endMs
            if (prevEnd != null) {
                val hasLongGap = (line.startMs - prevEnd) >= cfg.countdownThresholdMs
                val hasInterrupt = interruptTimesMs.any { it in (prevEnd + 1)..line.startMs }
                if (hasLongGap || hasInterrupt) {
                    flushSegment()
                }
            }

            val wrapped = wrapLyricLine(line, maxLineW, cfg.fontOption, cfg.fontSizePx, rasterizer)
            for (wl in wrapped) {
                current.add(
                    LyricLine(
                        id = line.id,
                        text = wl.text,
                        startMs = wl.startMs,
                        endMs = wl.endMs,
                        voice = wl.voice,
                        syllables = wl.syllables,
                        isClearLine = false,
                        isTimed = true
                    )
                )
            }
        }
        flushSegment()
        return segments
    }

    private fun buildLyricPages(
        lines: List<LyricLine>,
        cfg: LyricDisplayConfig,
        rasterizer: PixelTextRasterizer
    ): List<LyricPage> {
        val maxLineW = CdgConstants.SAFE_WIDTH - 24
        val pages = mutableListOf<LyricPage>()
        val currentPage = mutableListOf<LyricLine>()
        val maxLines = cfg.linesPerPage.coerceIn(2, 4)

        fun flushPage() {
            if (currentPage.isEmpty()) return
            pages.add(
                LyricPage(
                    lines = currentPage.toList(),
                    startMs = currentPage.first().startMs,
                    endMs = currentPage.maxOf { it.endMs }
                )
            )
            currentPage.clear()
        }

        for (line in lines) {
            if (line.isClearLine || line.text.isBlank()) {
                flushPage()
                continue
            }
            val prevEnd = currentPage.lastOrNull()?.endMs
            if (prevEnd != null && (line.startMs - prevEnd) >= cfg.countdownThresholdMs) {
                flushPage()
            }

            // Word-wrap line to fit safe area
            val wrapped = wrapLyricLine(line, maxLineW, cfg.fontOption, cfg.fontSizePx, rasterizer)
            for (wl in wrapped) {
                currentPage.add(
                    LyricLine(
                        id = line.id,
                        text = wl.text,
                        startMs = wl.startMs,
                        endMs = wl.endMs,
                        voice = wl.voice,
                        syllables = wl.syllables,
                        isClearLine = false,
                        isTimed = true
                    )
                )
                if (currentPage.size >= maxLines) {
                    flushPage()
                }
            }
        }
        flushPage()
        return pages
    }

    private fun wrapLyricLine(
        line: LyricLine,
        maxWidthPx: Int,
        font: StudioFontOption,
        fontSizePx: Int,
        rasterizer: PixelTextRasterizer
    ): List<WrappedLine> {
        if (rasterizer.measureTextWidth(line.text, font, fontSizePx) <= maxWidthPx) {
            return listOf(
                WrappedLine(line.text, line.startMs, line.endMs, line.voice, line.syllables)
            )
        }
        val tokens = if (line.syllables.isNotEmpty()) line.syllables else {
            listOf(LyricSyllable(line.text, line.startMs, line.endMs, isEstimated = true))
        }
        val result = mutableListOf<WrappedLine>()
        val bucket = mutableListOf<LyricSyllable>()
        var accText = StringBuilder()

        for (tok in tokens) {
            val candidate = accText.toString() + tok.text
            if (bucket.isNotEmpty() && rasterizer.measureTextWidth(candidate.trimEnd(), font, fontSizePx) > maxWidthPx) {
                result.add(
                    WrappedLine(
                        text = accText.toString().trim(),
                        startMs = bucket.first().startMs,
                        endMs = bucket.last().endMs,
                        voice = line.voice,
                        syllables = bucket.toList()
                    )
                )
                bucket.clear()
                accText = StringBuilder()
            }
            bucket.add(tok)
            accText.append(tok.text)
        }
        if (bucket.isNotEmpty()) {
            result.add(
                WrappedLine(
                    text = accText.toString().trim(),
                    startMs = bucket.first().startMs,
                    endMs = bucket.last().endMs,
                    voice = line.voice,
                    syllables = bucket.toList()
                )
            )
        }
        return result
    }

    private fun renderTitleCard(
        project: CdgProject,
        cfg: LyricDisplayConfig,
        rasterizer: PixelTextRasterizer
    ): ByteArray {
        val frame = ByteArray(CdgConstants.PIXEL_COUNT) { cfg.bgColorIndex.toByte() }
        // Decorative retro double frame inside safe area
        val accent = cfg.defaultSungColor.toByte()
        for (x in 16 until CdgConstants.SCREEN_WIDTH - 16) {
            frame[24 * CdgConstants.SCREEN_WIDTH + x] = accent
            frame[(CdgConstants.SCREEN_HEIGHT - 25) * CdgConstants.SCREEN_WIDTH + x] = accent
        }
        for (y in 24 until CdgConstants.SCREEN_HEIGHT - 24) {
            frame[y * CdgConstants.SCREEN_WIDTH + 16] = accent
            frame[y * CdgConstants.SCREEN_WIDTH + (CdgConstants.SCREEN_WIDTH - 17)] = accent
        }

        drawCenteredText(
            frame = frame,
            text = project.title.ifBlank { "CD+G Karaoke" },
            y = 76,
            colorIndex = cfg.defaultUnsungColor,
            cfg = cfg,
            fontSizePx = (cfg.fontSizePx + 2).coerceAtMost(24),
            rasterizer = rasterizer
        )
        if (project.artist.isNotBlank()) {
            drawCenteredText(
                frame = frame,
                text = project.artist,
                y = 114,
                colorIndex = cfg.duetSungColor,
                cfg = cfg,
                fontSizePx = (cfg.fontSizePx - 2).coerceAtLeast(12),
                rasterizer = rasterizer
            )
        }
        return frame
    }

    private fun drawCenteredText(
        frame: ByteArray,
        text: String,
        y: Int,
        colorIndex: Int,
        cfg: LyricDisplayConfig,
        fontSizePx: Int,
        rasterizer: PixelTextRasterizer
    ) {
        val mask = rasterizer.rasterize(text, cfg.fontOption, fontSizePx)
        val startX = ((CdgConstants.SCREEN_WIDTH - mask.width) / 2).coerceAtLeast(CdgConstants.SAFE_LEFT)

        // Pass 1: Drop shadow
        if (cfg.textShadowEnabled) {
            val shadowColor = (cfg.shadowColorIndex and 0x0F).toByte()
            val sx = cfg.textShadowOffsetX.coerceIn(1, 4)
            val sy = cfg.textShadowOffsetY.coerceIn(1, 4)
            val steps = maxOf(sx, sy)
            for (my in 0 until mask.height) {
                for (mx in 0 until mask.width) {
                    if (!mask.pixels[my * mask.width + mx]) continue
                    val px = startX + mx
                    val py = y + my
                    for (st in 1..steps) {
                        val spx = px + ((sx * st) + steps - 1) / steps
                        val spy = py + ((sy * st) + steps - 1) / steps
                        if (spx in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT &&
                            spy in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM
                        ) {
                            frame[spy * CdgConstants.SCREEN_WIDTH + spx] = shadowColor
                        }
                    }
                }
            }
        }

        // Pass 2: Outline
        if (cfg.textOutlineEnabled) {
            val outlineColor = (cfg.outlineColorIndex and 0x0F).toByte()
            val radius = cfg.textOutlineThicknessPx.coerceIn(1, 2)
            for (my in 0 until mask.height) {
                for (mx in 0 until mask.width) {
                    if (!mask.pixels[my * mask.width + mx]) continue
                    val px = startX + mx
                    val py = y + my
                    if (px in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT &&
                        py in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM
                    ) {
                        for (oy in -radius..radius) {
                            for (ox in -radius..radius) {
                                if (ox == 0 && oy == 0) continue
                                if (radius == 2 && abs(ox) == 2 && abs(oy) == 2) continue
                                val nx = px + ox
                                val ny = py + oy
                                if (nx in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT &&
                                    ny in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM
                                ) {
                                    frame[ny * CdgConstants.SCREEN_WIDTH + nx] = outlineColor
                                }
                            }
                        }
                    }
                }
            }
        }

        // Pass 3: Foreground glyph
        val fgColor = (colorIndex and 0x0F).toByte()
        for (my in 0 until mask.height) {
            for (mx in 0 until mask.width) {
                if (mask.pixels[my * mask.width + mx]) {
                    val px = startX + mx
                    val py = y + my
                    if (px in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT &&
                        py in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM
                    ) {
                        frame[py * CdgConstants.SCREEN_WIDTH + px] = fgColor
                    }
                }
            }
        }
    }

    private fun scheduleCountdownDots(
        pageStartMs: Long,
        screenPixels: ByteArray,
        cfg: LyricDisplayConfig,
        placePackets: (Int, List<CdgPacket>, Int, String) -> Int
    ) {
        val dotY = CdgConstants.SAFE_TOP + 16
        val dotStartX = 24
        val dotSpacing = 14
        val dotCount = 4
        for (remaining in dotCount downTo 0) {
            val tMs = (pageStartMs - remaining * 700L - 350L).coerceAtLeast(0L)
            val targetFrame = screenPixels.copyOf()
            // Clear dot strip
            for (y in dotY - 4..dotY + 6) {
                for (x in dotStartX - 4..dotStartX + dotCount * dotSpacing + 6) {
                    targetFrame[y * CdgConstants.SCREEN_WIDTH + x] = cfg.bgColorIndex.toByte()
                }
            }
            for (d in 0 until remaining) {
                val cx = dotStartX + d * dotSpacing
                for (dy in -3..3) {
                    for (dx in -3..3) {
                        if (dx * dx + dy * dy <= 10) {
                            targetFrame[(dotY + dy) * CdgConstants.SCREEN_WIDTH + (cx + dx)] =
                                cfg.duetSungColor.toByte()
                        }
                    }
                }
            }
            val diff = CdgEncoder.encodeFrameDiff(screenPixels, targetFrame)
            targetFrame.copyInto(screenPixels)
            val idx = msToPacket(tMs)
            placePackets(idx, diff, idx, "Countdown Dots")
        }
    }

    private fun blendTransitionFrame(
        prev: ByteArray,
        next: ByteArray,
        transition: GraphicTransition,
        progress: Float
    ): ByteArray {
        val out = prev.copyOf()
        val w = CdgConstants.SCREEN_WIDTH
        val h = CdgConstants.SCREEN_HEIGHT
        when (transition) {
            GraphicTransition.NONE -> next.copyInto(out)
            GraphicTransition.WIPE -> {
                val limitX = (w * progress).roundToInt()
                for (y in 0 until h) {
                    val row = y * w
                    for (x in 0 until limitX) {
                        out[row + x] = next[row + x]
                    }
                }
            }
            GraphicTransition.BLINDS -> {
                val bandH = 18
                val fillRows = (bandH * progress).roundToInt()
                for (y in 0 until h) {
                    if (y % bandH < fillRows) {
                        next.copyInto(out, y * w, y * w, (y + 1) * w)
                    }
                }
            }
            GraphicTransition.DISSOLVE -> {
                for (i in 0 until CdgConstants.PIXEL_COUNT) {
                    val hash = ((i * 2654435761L) ushr 24) and 0xFF
                    if (hash <= (progress * 255).roundToInt()) {
                        out[i] = next[i]
                    }
                }
            }
            GraphicTransition.IRIS -> {
                val cx = w / 2f
                val cy = h / 2f
                val maxR = hypot(cx.toDouble(), cy.toDouble())
                val currR = maxR * progress
                for (y in 0 until h) {
                    val dy = y - cy
                    for (x in 0 until w) {
                        val dx = x - cx
                        if (hypot(dx.toDouble(), dy.toDouble()) <= currR) {
                            out[y * w + x] = next[y * w + x]
                        }
                    }
                }
            }
        }
        return out
    }

    private fun clearSafeArea(buffer: ByteArray, bg: Byte) {
        for (y in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM) {
            val rowOff = y * CdgConstants.SCREEN_WIDTH
            buffer.fill(bg, rowOff + CdgConstants.SAFE_LEFT, rowOff + CdgConstants.SAFE_RIGHT)
        }
    }

    private fun voiceColors(voice: LyricVoice, cfg: LyricDisplayConfig): Pair<Int, Int> = when (voice) {
        LyricVoice.DEFAULT -> cfg.defaultUnsungColor to cfg.defaultSungColor
        LyricVoice.MALE -> cfg.maleUnsungColor to cfg.maleSungColor
        LyricVoice.FEMALE -> cfg.femaleUnsungColor to cfg.femaleSungColor
        LyricVoice.DUET -> cfg.duetUnsungColor to cfg.duetSungColor
    }

    fun analyzeBudget(
        packets: List<CdgPacket>,
        lateWarnings: List<LateGraphicWarning>,
        unplaced: Int
    ): PacketBudgetReport {
        val totalSec = ceil(packets.size / CdgConstants.PACKETS_PER_SECOND.toDouble()).toInt().coerceAtLeast(1)
        val perSecond = IntArray(totalSec)
        var used = 0
        for (i in packets.indices) {
            if (!packets[i].isEmpty) {
                used++
                val sec = (i / CdgConstants.PACKETS_PER_SECOND).coerceIn(0, totalSec - 1)
                perSecond[sec]++
            }
        }
        val peak = perSecond.maxOrNull() ?: 0
        val overflowSecs = perSecond.indices.filter { perSecond[it] >= CdgConstants.PACKETS_PER_SECOND }
        return PacketBudgetReport(
            totalPackets = packets.size,
            usedGraphicsPackets = used,
            emptyPackets = packets.size - used,
            perSecondCounts = perSecond.toList(),
            peakPacketsPerSecond = peak,
            overflowSeconds = overflowSecs,
            lateWarnings = lateWarnings,
            unplacedPacketsCount = unplaced
        )
    }

    fun msToPacket(ms: Long): Int =
        ((ms.coerceAtLeast(0L) * CdgConstants.PACKETS_PER_SECOND) / 1000L).toInt()

    fun packetToMs(packetIndex: Int): Long =
        (packetIndex.toLong() * 1000L) / CdgConstants.PACKETS_PER_SECOND
}
