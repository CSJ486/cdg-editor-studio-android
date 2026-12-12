package com.example.project

import com.example.cdg.CdgColor
import com.example.cdg.CdgConstants
import com.example.cdg.CdgEncoder
import com.example.cdg.CdgPacket
import com.example.lyrics.LyricLine
import com.example.lyrics.LyricSyllable
import com.example.lyrics.LyricVoice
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

    private data class WrappedLine(
        val text: String,
        val startMs: Long,
        val endMs: Long,
        val voice: LyricVoice,
        val syllables: List<LyricSyllable>
    )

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
        val slots = project.originalPackets.toMutableList()
        val minSlots = msToPacket(project.durationMs)
        while (slots.size < minSlots) {
            slots.add(CdgPacket.EMPTY)
        }

        // Apply direct raw overrides (Packet Inspector / CD+G Doctor)
        for (ov in project.rawOverrides) {
            if (ov.packetIndex in slots.indices) {
                slots[ov.packetIndex] = ov.packet
            }
        }

        // Compile overlay events into an isolated virtual stream, then merge into empty slots
        val overlayProject = project.copy(
            sourceMode = SourceMode.NEW_PROJECT,
            originalPackets = emptyList(),
            rawOverrides = emptyList()
        )
        val overlay = compileNewProject(overlayProject, rasterizer)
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

    private fun compileNewProject(
        project: CdgProject,
        rasterizer: PixelTextRasterizer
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

        // 1) Initial palette & screen clear at t = 0
        var initCursor = placePackets(
            targetIdx = 0,
            packets = CdgEncoder.encodePalette(currentPalette) +
                CdgEncoder.encodeScreenClear(cfg.bgColorIndex, cfg.borderColorIndex, repeatCount = 2),
            earliestIdx = 0,
            label = "Initial Clear"
        )

        // 2) Title Card (if enabled and fits before first lyric or graphic)
        val firstLyricMs = project.lyricLines.filter { it.isTimed && !it.isClearLine }.minOfOrNull { it.startMs }
            ?: Long.MAX_VALUE
        if (cfg.titleCardEnabled && (project.title.isNotBlank() || project.artist.isNotBlank())) {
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

        // 4) Compile Clear Events, Graphic Layers, and Lyric Pages in strict chronological order
        //    so screenPixels always reflects the exact decoded VRAM state before every frame diff.
        val timedLyrics = project.lyricLines.filter { it.isTimed }.sortedBy { it.startMs }
        val pages = buildLyricPages(timedLyrics, cfg, rasterizer)
        var prevPageEndIdx = maxOf(initCursor, msToPacket(if (cfg.titleCardEnabled) cfg.titleCardDurationMs else 400L))

        val orderedEvents = buildList<TimelineDrawEvent> {
            project.clearEvents.forEach { add(TimelineDrawEvent.Clear(it)) }
            project.graphicLayers.forEach { add(TimelineDrawEvent.Graphic(it)) }
            pages.forEachIndexed { idx, p -> add(TimelineDrawEvent.Lyrics(idx, p)) }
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

                    // Countdown dots if gap from previous page (or intro) >= threshold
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

                    // Layout lines vertically centered in safe area
                    val lineHeight = rasterizer.lineHeight(cfg.fontOption, cfg.fontSizePx)
                    val lineSpacing = (lineHeight * 0.45f).roundToInt().coerceAtLeast(6)
                    val totalBlockHeight = page.lines.size * lineHeight + (page.lines.size - 1) * lineSpacing
                    val topY = CdgConstants.SAFE_TOP + ((CdgConstants.SAFE_HEIGHT - totalBlockHeight) / 2).coerceAtLeast(8)

                    // Build target unsung page buffer & per-syllable pixel masks (disjoint per pixel to prevent double-XOR)
                    val targetPagePixels = screenPixels.copyOf()
                    clearSafeArea(targetPagePixels, cfg.bgColorIndex.toByte())
                    val pageWipeAssigned = BooleanArray(CdgConstants.PIXEL_COUNT)

                    data class PlacedSyllable(
                        val mask: BooleanArray,
                        val startX: Int,
                        val endX: Int,
                        val minRow: Int,
                        val maxRow: Int,
                        val unsungColor: Int,
                        val sungColor: Int,
                        val startMs: Long,
                        val endMs: Long
                    )

                    val placedSyllables = mutableListOf<PlacedSyllable>()

                    page.lines.forEachIndexed { lineIdx, line ->
                        val lineY = topY + lineIdx * (lineHeight + lineSpacing)
                        val lineWidth = rasterizer.measureTextWidth(line.text, cfg.fontOption, cfg.fontSizePx)
                            .coerceAtMost(CdgConstants.SAFE_WIDTH - 12)
                        val startX = CdgConstants.SAFE_LEFT + ((CdgConstants.SAFE_WIDTH - lineWidth) / 2).coerceAtLeast(4)

                        val (unsungColor, sungColor) = voiceColors(line.voice, cfg)

                        var cursorX = startX
                        val syls = if (line.syllables.isNotEmpty()) {
                            line.syllables
                        } else {
                            listOf(LyricSyllable(line.text, line.startMs, line.endMs, isEstimated = true))
                        }

                        for (syl in syls) {
                            val mask = rasterizer.rasterize(syl.text, cfg.fontOption, cfg.fontSizePx)
                            val sylMaskFull = BooleanArray(CdgConstants.PIXEL_COUNT)
                            var minPy = CdgConstants.SAFE_BOTTOM
                            var maxPy = CdgConstants.SAFE_TOP

                            // 1px dark outline around text pixels
                            for (my in 0 until mask.height) {
                                for (mx in 0 until mask.width) {
                                    if (mask.pixels[my * mask.width + mx]) {
                                        val px = cursorX + mx
                                        val py = lineY + my
                                        if (px in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT &&
                                            py in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM
                                        ) {
                                            for (oy in -1..1) {
                                                for (ox in -1..1) {
                                                    if (ox == 0 && oy == 0) continue
                                                    val npx = px + ox
                                                    val npy = py + oy
                                                    if (npx in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT &&
                                                        npy in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM
                                                    ) {
                                                        val nIdx = npy * CdgConstants.SCREEN_WIDTH + npx
                                                        if (targetPagePixels[nIdx].toInt() == cfg.bgColorIndex) {
                                                            targetPagePixels[nIdx] = cfg.outlineColorIndex.toByte()
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Fill unsung glyph foreground pixels (each pixel owned by at most one syllable)
                            for (my in 0 until mask.height) {
                                for (mx in 0 until mask.width) {
                                    if (mask.pixels[my * mask.width + mx]) {
                                        val px = cursorX + mx
                                        val py = lineY + my
                                        if (px in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT &&
                                            py in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM
                                        ) {
                                            val idx = py * CdgConstants.SCREEN_WIDTH + px
                                            targetPagePixels[idx] = unsungColor.toByte()
                                            if (!pageWipeAssigned[idx]) {
                                                pageWipeAssigned[idx] = true
                                                sylMaskFull[idx] = true
                                                if (py < minPy) minPy = py
                                                if (py > maxPy) maxPy = py
                                            }
                                        }
                                    }
                                }
                            }

                            val sylEndX = (cursorX + mask.width).coerceAtMost(CdgConstants.SAFE_RIGHT)
                            if (minPy <= maxPy) {
                                placedSyllables.add(
                                    PlacedSyllable(
                                        mask = sylMaskFull,
                                        startX = cursorX.coerceAtLeast(CdgConstants.SAFE_LEFT),
                                        endX = sylEndX,
                                        minRow = (minPy / CdgConstants.TILE_HEIGHT).coerceIn(1, CdgConstants.TILES_Y - 2),
                                        maxRow = (maxPy / CdgConstants.TILE_HEIGHT).coerceIn(1, CdgConstants.TILES_Y - 2),
                                        unsungColor = unsungColor,
                                        sungColor = sungColor,
                                        startMs = syl.startMs,
                                        endMs = syl.endMs
                                    )
                                )
                            }

                            cursorX += rasterizer.measureTextWidth(syl.text, cfg.fontOption, cfg.fontSizePx)
                        }
                    }

                    // Auto-scheduler: draw page ahead of startMs so it's ready before singing starts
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

                    // Smooth XOR wipe per syllable, covering only newly sung pixels in each step
                    val stepMask = BooleanArray(CdgConstants.PIXEL_COUNT)
                    for (ps in placedSyllables) {
                        val widthPx = (ps.endX - ps.startX).coerceAtLeast(1)
                        val durMs = (ps.endMs - ps.startMs).coerceAtLeast(40L)
                        val numSteps = (durMs / 35L).toInt().coerceIn(2, widthPx.coerceAtMost(24))
                        var prevX = ps.startX
                        for (step in 1..numSteps) {
                            val currX = if (step == numSteps) ps.endX else {
                                ps.startX + ((widthPx * step) / numSteps)
                            }
                            if (currX > prevX) {
                                stepMask.fill(false)
                                var any = false
                                for (row in ps.minRow..ps.maxRow) {
                                    val y0 = row * CdgConstants.TILE_HEIGHT
                                    val y1 = y0 + CdgConstants.TILE_HEIGHT
                                    for (py in y0 until y1) {
                                        val rowOff = py * CdgConstants.SCREEN_WIDTH
                                        for (px in prevX until currX) {
                                            val idx = rowOff + px
                                            if (ps.mask[idx]) {
                                                stepMask[idx] = true
                                                screenPixels[idx] = ps.sungColor.toByte()
                                                any = true
                                            }
                                        }
                                    }
                                }
                                if (any) {
                                    val wipePackets = CdgEncoder.encodeWipeStep(
                                        newlyWipedMask = stepMask,
                                        unsungColor = ps.unsungColor,
                                        sungColor = ps.sungColor,
                                        minRow = ps.minRow,
                                        maxRow = ps.maxRow,
                                        minCol = (prevX / CdgConstants.TILE_WIDTH).coerceIn(1, CdgConstants.TILES_X - 2),
                                        maxCol = ((currX - 1) / CdgConstants.TILE_WIDTH).coerceIn(1, CdgConstants.TILES_X - 2)
                                    )
                                    val tMs = ps.startMs + ((durMs * (step - 1)) / numSteps)
                                    val tIdx = msToPacket(tMs)
                                    placePackets(tIdx, wipePackets, tIdx, "Lyric Wipe", tMs)
                                }
                                prevX = currX
                            }
                        }
                    }

                    // Clear page after last syllable
                    val nextPageStartMs = pages.getOrNull(pageIndex + 1)?.startMs ?: (page.endMs + 1000L)
                    val clearAtMs = minOf(page.endMs + 250L, nextPageStartMs - 150L).coerceAtLeast(page.endMs)
                    val clearIdx = msToPacket(clearAtMs)
                    val clearedBuf = screenPixels.copyOf()
                    clearSafeArea(clearedBuf, cfg.bgColorIndex.toByte())
                    val clearPkts = CdgEncoder.encodeFrameDiff(screenPixels, clearedBuf)
                    clearedBuf.copyInto(screenPixels)
                    prevPageEndIdx = placePackets(clearIdx, clearPkts, clearIdx, "Page Clear", clearAtMs)
                }
            }
        }

        val finalPackets = slots.map { it ?: CdgPacket.EMPTY }
        return CompiledCdgResult(
            packets = finalPackets,
            budgetReport = analyzeBudget(finalPackets, lateWarnings, 0)
        )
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
            outlineColorIndex = cfg.outlineColorIndex,
            font = cfg.fontOption,
            fontSizePx = (cfg.fontSizePx + 2).coerceAtMost(24),
            rasterizer = rasterizer
        )
        if (project.artist.isNotBlank()) {
            drawCenteredText(
                frame = frame,
                text = project.artist,
                y = 114,
                colorIndex = cfg.duetSungColor,
                outlineColorIndex = cfg.outlineColorIndex,
                font = cfg.fontOption,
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
        outlineColorIndex: Int,
        font: StudioFontOption,
        fontSizePx: Int,
        rasterizer: PixelTextRasterizer
    ) {
        val mask = rasterizer.rasterize(text, font, fontSizePx)
        val startX = ((CdgConstants.SCREEN_WIDTH - mask.width) / 2).coerceAtLeast(CdgConstants.SAFE_LEFT)
        for (my in 0 until mask.height) {
            for (mx in 0 until mask.width) {
                if (mask.pixels[my * mask.width + mx]) {
                    val px = startX + mx
                    val py = y + my
                    if (px in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT &&
                        py in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM
                    ) {
                        for (oy in -1..1) {
                            for (ox in -1..1) {
                                val nx = px + ox
                                val ny = py + oy
                                if (nx in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT &&
                                    ny in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM
                                ) {
                                    val idx = ny * CdgConstants.SCREEN_WIDTH + nx
                                    if (ox == 0 && oy == 0) {
                                        frame[idx] = colorIndex.toByte()
                                    } else if (frame[idx].toInt() != colorIndex) {
                                        frame[idx] = outlineColorIndex.toByte()
                                    }
                                }
                            }
                        }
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
