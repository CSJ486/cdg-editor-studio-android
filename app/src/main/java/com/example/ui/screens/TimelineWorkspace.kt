package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.cdg.CdgConstants
import com.example.lyrics.LyricLine
import com.example.lyrics.LyricVoice
import com.example.project.CdgProject
import com.example.project.ClearEvent
import com.example.project.GraphicLayerItem
import com.example.project.PacketBudgetReport
import com.example.project.PaletteEvent
import com.example.project.SourceMode
import com.example.ui.theme.ClipCrimson
import com.example.ui.theme.DuetMagenta
import com.example.ui.theme.PhosphorCyan
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioConsole
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioPanelElevated
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.VuAmber
import kotlin.math.roundToInt

@Composable
fun TimelineWorkspace(
    project: CdgProject,
    budgetReport: PacketBudgetReport?,
    waveformPeaks: List<Float>,
    onsetsMs: List<Long>,
    positionMs: Long,
    durationMs: Long,
    onSeekMs: (Long) -> Unit,
    onDragLyricLine: (String, Long, Long) -> Unit,
    onDragGraphicLayer: (String, Long, Long) -> Unit,
    onDragPaletteEvent: (String, Long) -> Unit,
    onDragClearEvent: (String, Long) -> Unit,
    onAddClearAtPlayhead: () -> Unit,
    onDeleteClear: (String) -> Unit,
    onToggleOverwriteOriginal: (Boolean) -> Unit,
    onOpenPacketInspectorAt: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var showOnsets by remember { mutableStateOf(true) }
    val scrollState = rememberScrollState()
    val density = LocalDensity.current

    val totalSec = (durationMs / 1000f).coerceAtLeast(5f)
    val pxPerSec = 56f * zoom
    val trackWidthDp = (totalSec * pxPerSec).dp.coerceAtLeast(360.dp)
    val trackWidthPx = with(density) { trackWidthDp.toPx() }
    val msToPx: (Long) -> Float = { ms -> ((ms.toFloat() / durationMs.coerceAtLeast(1L)) * trackWidthPx) }
    val pxToMs: (Float) -> Long = { px -> ((px / trackWidthPx) * durationMs.coerceAtLeast(1L)).toLong() }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Timeline toolbar
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(
                        onClick = { zoom = (zoom / 1.4f).coerceAtLeast(0.5f) },
                        modifier = Modifier.testTag("timeline_zoom_out")
                    ) {
                        Icon(Icons.Default.ZoomOut, contentDescription = "Zoom out timeline")
                    }
                    Text("${(zoom * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                    IconButton(
                        onClick = { zoom = (zoom * 1.4f).coerceAtMost(8f) },
                        modifier = Modifier.testTag("timeline_zoom_in")
                    ) {
                        Icon(Icons.Default.ZoomIn, contentDescription = "Zoom in timeline")
                    }
                    FilterChip(
                        selected = showOnsets,
                        onClick = { showOnsets = !showOnsets },
                        label = { Text("Onsets (${onsetsMs.size})") },
                        modifier = Modifier.testTag("timeline_onsets_toggle")
                    )
                }

                FilterChip(
                    selected = false,
                    onClick = onAddClearAtPlayhead,
                    leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Clear @Now") },
                    modifier = Modifier.testTag("add_clear_event_button")
                )
            }
        }

        if (project.sourceMode == SourceMode.IMPORTED_CDG) {
            Surface(color = StudioPanelElevated, shape = MaterialTheme.shapes.small) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Imported CD+G Edit Mode", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (project.allowOverwriteOriginal)
                                "Overwriting original packets allowed"
                            else
                                "Safe mode: edits only use empty packet slots",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextSecondary
                        )
                    }
                    Switch(
                        checked = project.allowOverwriteOriginal,
                        onCheckedChange = onToggleOverwriteOriginal,
                        modifier = Modifier.testTag("allow_overwrite_switch")
                    )
                }
            }
        }

        // Scrollable multi-track grid
        Surface(
            color = StudioConsole,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, StudioBorder, MaterialTheme.shapes.medium)
        ) {
            Row(modifier = Modifier.fillMaxWidth()) {
                // Fixed Track Headers
                Column(
                    modifier = Modifier
                        .width(78.dp)
                        .background(StudioPanel)
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TrackHeader("RULER", 24.dp, StudioTextSecondary)
                    TrackHeader("AUDIO", 52.dp, PhosphorCyan)
                    TrackHeader("LYRICS", 44.dp, SignalEmerald)
                    TrackHeader("IMAGES", 40.dp, VuAmber)
                    TrackHeader("PALETTE", 34.dp, DuetMagenta)
                    TrackHeader("CLEARS", 34.dp, ClipCrimson)
                    TrackHeader("PACKETS", 36.dp, PhosphorCyan)
                }

                // Horizontally Scrollable Tracks
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(scrollState)
                ) {
                    Column(
                        modifier = Modifier
                            .width(trackWidthDp)
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // 1. Time Ruler (tap to seek)
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(24.dp)
                                .background(StudioObsidian)
                                .pointerInput(durationMs, trackWidthPx) {
                                    detectTapGestures { offset ->
                                        onSeekMs(pxToMs(offset.x).coerceIn(0L, durationMs))
                                    }
                                }
                        ) {
                            val secStep = if (zoom < 0.8f) 5 else if (zoom < 2f) 2 else 1
                            var s = 0
                            while (s * 1000L <= durationMs) {
                                val x = msToPx(s * 1000L)
                                drawLine(StudioBorder, Offset(x, 4f), Offset(x, size.height), strokeWidth = 1.5f)
                                s += secStep
                            }
                        }

                        // 2. Audio Waveform + Onset Markers
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .background(StudioObsidian)
                                .pointerInput(durationMs, trackWidthPx) {
                                    detectTapGestures { offset ->
                                        onSeekMs(pxToMs(offset.x).coerceIn(0L, durationMs))
                                    }
                                }
                        ) {
                            val midY = size.height / 2f
                            if (waveformPeaks.isNotEmpty()) {
                                val step = size.width / waveformPeaks.size
                                waveformPeaks.forEachIndexed { idx, amp ->
                                    val h = (amp * size.height * 0.9f).coerceAtLeast(2f)
                                    val x = idx * step
                                    drawRect(
                                        color = PhosphorCyan.copy(alpha = 0.72f),
                                        topLeft = Offset(x, midY - h / 2f),
                                        size = Size((step * 0.8f).coerceAtLeast(1.5f), h)
                                    )
                                }
                            }
                            if (showOnsets) {
                                onsetsMs.forEach { t ->
                                    val x = msToPx(t)
                                    drawLine(VuAmber.copy(alpha = 0.7f), Offset(x, 0f), Offset(x, size.height), 1.5f)
                                }
                            }
                        }

                        // 3. Lyrics Track (draggable + trimmable)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .background(StudioObsidian)
                        ) {
                            project.lyricLines.filter { it.isTimed }.forEach { line ->
                                val xPx = msToPx(line.startMs)
                                val wPx = msToPx((line.endMs - line.startMs).coerceAtLeast(450L)).coerceAtLeast(36f)
                                val chipColor = when {
                                    line.isClearLine -> ClipCrimson
                                    line.voice == LyricVoice.MALE -> PhosphorCyan
                                    line.voice == LyricVoice.FEMALE -> DuetMagenta
                                    line.voice == LyricVoice.DUET -> VuAmber
                                    else -> SignalEmerald
                                }
                                DraggableTimelineBlock(
                                    label = if (line.isClearLine) "CLR" else line.text,
                                    subBadge = if (line.hasEstimatedTiming) "EST" else null,
                                    accent = chipColor,
                                    xPx = xPx,
                                    widthPx = wPx,
                                    heightDp = 38.dp,
                                    onDragDelta = { deltaPx ->
                                        val deltaMs = pxToMs(deltaPx)
                                        val newStart = (line.startMs + deltaMs).coerceAtLeast(0L)
                                        val dur = (line.endMs - line.startMs).coerceAtLeast(200L)
                                        onDragLyricLine(line.id, newStart, newStart + dur)
                                    },
                                    onTrimEndDelta = { deltaPx ->
                                        val newEnd = (line.endMs + pxToMs(deltaPx)).coerceAtLeast(line.startMs + 200L)
                                        onDragLyricLine(line.id, line.startMs, newEnd)
                                    },
                                    onTap = { onSeekMs(line.startMs) }
                                )
                            }
                        }

                        // 4. Graphic Layers Track (draggable + trimmable)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .background(StudioObsidian)
                        ) {
                            project.graphicLayers.forEach { layer ->
                                val xPx = msToPx(layer.timeMs)
                                val wPx = msToPx(layer.durationMs.coerceAtLeast(600L)).coerceAtLeast(44f)
                                DraggableTimelineBlock(
                                    label = layer.name,
                                    subBadge = layer.transition.name.take(3),
                                    accent = VuAmber,
                                    xPx = xPx,
                                    widthPx = wPx,
                                    heightDp = 34.dp,
                                    onDragDelta = { deltaPx ->
                                        val newStart = (layer.timeMs + pxToMs(deltaPx)).coerceAtLeast(0L)
                                        onDragGraphicLayer(layer.id, newStart, layer.durationMs)
                                    },
                                    onTrimEndDelta = { deltaPx ->
                                        val newDur = (layer.durationMs + pxToMs(deltaPx)).coerceAtLeast(300L)
                                        onDragGraphicLayer(layer.id, layer.timeMs, newDur)
                                    },
                                    onTap = { onSeekMs(layer.timeMs) }
                                )
                            }
                        }

                        // 5. Palette Events Track
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(34.dp)
                                .background(StudioObsidian)
                        ) {
                            project.paletteEvents.forEach { pe ->
                                val xPx = msToPx(pe.timeMs)
                                val spanMs = (pe.fadeDurationMs + pe.cycleSteps * pe.cycleIntervalMs).toLong().coerceAtLeast(400L)
                                val wPx = msToPx(spanMs).coerceAtLeast(38f)
                                DraggableTimelineBlock(
                                    label = if (pe.fadeDurationMs > 0) "Fade" else "Pal",
                                    subBadge = if (pe.cycleSteps > 0) "CYC" else null,
                                    accent = DuetMagenta,
                                    xPx = xPx,
                                    widthPx = wPx,
                                    heightDp = 28.dp,
                                    onDragDelta = { deltaPx ->
                                        onDragPaletteEvent(pe.id, (pe.timeMs + pxToMs(deltaPx)).coerceAtLeast(0L))
                                    },
                                    onTrimEndDelta = null,
                                    onTap = { onSeekMs(pe.timeMs) }
                                )
                            }
                        }

                        // 6. Clears Track
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(34.dp)
                                .background(StudioObsidian)
                        ) {
                            project.clearEvents.forEach { ce ->
                                val xPx = msToPx(ce.timeMs)
                                DraggableTimelineBlock(
                                    label = "CLR #${ce.colorIndex}",
                                    subBadge = null,
                                    accent = ClipCrimson,
                                    xPx = xPx,
                                    widthPx = 56f,
                                    heightDp = 28.dp,
                                    onDragDelta = { deltaPx ->
                                        onDragClearEvent(ce.id, (ce.timeMs + pxToMs(deltaPx)).coerceAtLeast(0L))
                                    },
                                    onTrimEndDelta = null,
                                    onTap = { onSeekMs(ce.timeMs) },
                                    onDelete = { onDeleteClear(ce.id) }
                                )
                            }
                        }

                        // 7. Raw Packets Density / Heat Map Track (tap to open Packet Inspector at second)
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp)
                                .background(StudioObsidian)
                                .pointerInput(durationMs, trackWidthPx) {
                                    detectTapGestures { offset ->
                                        val tMs = pxToMs(offset.x).coerceIn(0L, durationMs)
                                        onOpenPacketInspectorAt(((tMs * CdgConstants.PACKETS_PER_SECOND) / 1000L).toInt())
                                    }
                                }
                        ) {
                            val perSec = budgetReport?.perSecondCounts ?: emptyList()
                            perSec.forEachIndexed { sec, count ->
                                val x0 = msToPx(sec * 1000L)
                                val x1 = msToPx((sec + 1) * 1000L)
                                val ratio = (count / 300f).coerceIn(0f, 1f)
                                val barColor = when {
                                    count >= 295 -> ClipCrimson
                                    count >= 210 -> VuAmber
                                    count > 0 -> PhosphorCyan
                                    else -> StudioBorder.copy(alpha = 0.25f)
                                }
                                val h = (ratio * size.height).coerceAtLeast(2f)
                                drawRect(
                                    color = barColor,
                                    topLeft = Offset(x0, size.height - h),
                                    size = Size((x1 - x0 - 1f).coerceAtLeast(2f), h)
                                )
                            }
                        }
                    }

                    // Playhead Line Overlay
                    val playX = msToPx(positionMs)
                    Canvas(
                        modifier = Modifier
                            .matchParentSize()
                    ) {
                        drawLine(
                            color = Color.White,
                            start = Offset(playX, 0f),
                            end = Offset(playX, size.height),
                            strokeWidth = 2.5f
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackHeader(title: String, height: androidx.compose.ui.unit.Dp, accent: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            maxLines = 1
        )
    }
}

@Composable
private fun DraggableTimelineBlock(
    label: String,
    subBadge: String?,
    accent: Color,
    xPx: Float,
    widthPx: Float,
    heightDp: androidx.compose.ui.unit.Dp,
    onDragDelta: (Float) -> Unit,
    onTrimEndDelta: ((Float) -> Unit)?,
    onTap: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val widthDp = with(LocalDensity.current) { widthPx.toDp() }
    var dragAccum by remember(xPx) { mutableFloatStateOf(0f) }

    Row(
        modifier = Modifier
            .offset { IntOffset((xPx + dragAccum).roundToInt(), 3) }
            .width(widthDp)
            .height(heightDp)
            .clip(RoundedCornerShape(6.dp))
            .background(accent.copy(alpha = 0.22f))
            .border(1.dp, accent, RoundedCornerShape(6.dp))
            .pointerInput(xPx) {
                detectTapGestures(onTap = { onTap() })
            }
            .pointerInput(xPx) {
                detectDragGestures(
                    onDrag = { change, dragAmount ->
                        change.consume()
                        dragAccum += dragAmount.x
                    },
                    onDragEnd = {
                        if (dragAccum != 0f) {
                            onDragDelta(dragAccum)
                            dragAccum = 0f
                        }
                    },
                    onDragCancel = { dragAccum = 0f }
                )
            }
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = if (subBadge != null) "[$subBadge] $label" else label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (onDelete != null) {
            IconButton(onClick = onDelete, modifier = Modifier.size(20.dp)) {
                Icon(Icons.Default.Delete, contentDescription = "Delete", modifier = Modifier.size(12.dp), tint = ClipCrimson)
            }
        }
        if (onTrimEndDelta != null) {
            Box(
                modifier = Modifier
                    .width(10.dp)
                    .height(heightDp)
                    .background(accent.copy(alpha = 0.7f))
                    .pointerInput(widthPx) {
                        var trimAccum = 0f
                        detectDragGestures(
                            onDrag = { change, dragAmount ->
                                change.consume()
                                trimAccum += dragAmount.x
                            },
                            onDragEnd = {
                                if (trimAccum != 0f) onTrimEndDelta(trimAccum)
                                trimAccum = 0f
                            },
                            onDragCancel = { trimAccum = 0f }
                        )
                    }
            )
        }
    }
}
