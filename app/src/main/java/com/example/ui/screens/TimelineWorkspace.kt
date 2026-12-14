package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.cdg.CdgConstants
import com.example.lyrics.LyricLine
import com.example.lyrics.LyricVoice
import com.example.project.CdgProject
import com.example.project.PacketBudgetReport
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
import kotlin.math.roundToLong

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimelineWorkspace(
    project: CdgProject,
    budgetReport: PacketBudgetReport?,
    waveformPeaks: List<Float>,
    onsetsMs: List<Long>,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean = false,
    onTogglePlay: (() -> Unit)? = null,
    onSeekMs: (Long, Boolean) -> Unit,
    onDragLyricLine: (String, Long, Long) -> Unit,
    onDragGraphicLayer: (String, Long, Long) -> Unit,
    onDragPaletteEvent: (String, Long) -> Unit,
    onDragClearEvent: (String, Long) -> Unit,
    onAddClearAtPlayhead: () -> Unit,
    onDeleteClear: (String) -> Unit,
    onToggleOverwriteOriginal: (Boolean) -> Unit,
    onImportCdg: () -> Unit = {},
    onResetImportedEdits: () -> Unit = {},
    onOpenPacketInspectorAt: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var showOnsets by remember { mutableStateOf(true) }
    var autoFollowPlayhead by remember { mutableStateOf(true) }
    var isDraggingTimelineItem by remember { mutableStateOf(false) }
    var selectedLyricId by remember { mutableStateOf<String?>(null) }
    val scrollState = rememberScrollState()
    val density = LocalDensity.current

    val latestOnSeekMs by rememberUpdatedState(onSeekMs)
    val latestDurationMs by rememberUpdatedState(durationMs)

    val totalSec = (durationMs / 1000f).coerceAtLeast(5f)
    val pxPerSec = 56f * zoom
    val trackWidthDp = (totalSec * pxPerSec).dp.coerceAtLeast(360.dp)
    val trackWidthPx = with(density) { trackWidthDp.toPx() }
    val msToPx: (Long) -> Float = { ms ->
        val dur = durationMs.coerceAtLeast(1L).toFloat()
        val ratio = (ms.toFloat() / dur).coerceIn(0f, 1f)
        ratio * trackWidthPx.coerceAtLeast(0f)
    }
    val pxToMs: (Float) -> Long = { px ->
        val w = trackWidthPx.coerceAtLeast(1f)
        val ratio = (px / w).coerceIn(0f, 1f)
        (ratio * durationMs.coerceAtLeast(1L).toFloat()).roundToLong()
    }
    // Signed pixel delta -> signed milliseconds (allows negative values for sliding LEFT / shortening!)
    val deltaPxToMs: (Float) -> Long = { deltaPx ->
        val w = trackWidthPx.coerceAtLeast(1f)
        val dur = durationMs.coerceAtLeast(1L).toFloat()
        if (deltaPx.isFinite()) ((deltaPx / w) * dur).roundToLong() else 0L
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Quick Transport & Scrub Bar (Guaranteed never-freeze seeking & playback control)
        Surface(
            color = StudioPanel,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().testTag("timeline_transport_card")
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (onTogglePlay != null) {
                        FilledTonalButton(
                            onClick = onTogglePlay,
                            modifier = Modifier.testTag("timeline_play_pause")
                        ) {
                            Icon(
                                if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(if (isPlaying) "Pause" else "Play")
                        }
                    }

                    // Non-freezing scrubber slider with local scrub tracking
                    var isScrubbingSlider by remember { mutableStateOf(false) }
                    var sliderScrubMs by remember { mutableLongStateOf(positionMs) }
                    val displayPosMs = if (isScrubbingSlider) sliderScrubMs else positionMs
                    Slider(
                        value = if (durationMs > 0) (displayPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f,
                        onValueChange = { frac ->
                            val targetMs = (frac.coerceIn(0f, 1f) * durationMs).toLong().coerceIn(0L, durationMs)
                            isScrubbingSlider = true
                            sliderScrubMs = targetMs
                            onSeekMs(targetMs, true)
                        },
                        onValueChangeFinished = {
                            val finalMs = sliderScrubMs.coerceIn(0L, durationMs)
                            isScrubbingSlider = false
                            onSeekMs(finalMs, false)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp)
                            .testTag("timeline_seek_slider")
                    )

                    Text(
                        text = "${formatMsShort(displayPosMs)} / ${formatMsShort(durationMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = PhosphorCyan
                    )
                }

                // Quick jump buttons (-5s, -1s, +1s, +5s) + Auto-Follow toggle
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    OutlinedButton(
                        onClick = { onSeekMs((positionMs - 5000L).coerceAtLeast(0L), false) },
                        modifier = Modifier.testTag("timeline_jump_back_5s")
                    ) {
                        Icon(Icons.Default.FastRewind, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(2.dp))
                        Text("-5s")
                    }
                    OutlinedButton(
                        onClick = { onSeekMs((positionMs - 1000L).coerceAtLeast(0L), false) },
                        modifier = Modifier.testTag("timeline_jump_back_1s")
                    ) {
                        Text("-1s")
                    }
                    OutlinedButton(
                        onClick = { onSeekMs((positionMs + 1000L).coerceAtMost(durationMs), false) },
                        modifier = Modifier.testTag("timeline_jump_fwd_1s")
                    ) {
                        Text("+1s")
                    }
                    OutlinedButton(
                        onClick = { onSeekMs((positionMs + 5000L).coerceAtMost(durationMs), false) },
                        modifier = Modifier.testTag("timeline_jump_fwd_5s")
                    ) {
                        Text("+5s")
                        Spacer(Modifier.width(2.dp))
                        Icon(Icons.Default.FastForward, contentDescription = null, modifier = Modifier.size(14.dp))
                    }

                    FilterChip(
                        selected = autoFollowPlayhead,
                        onClick = { autoFollowPlayhead = !autoFollowPlayhead },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Navigation,
                                contentDescription = null,
                                tint = if (autoFollowPlayhead) Color.Black else PhosphorCyan,
                                modifier = Modifier.size(14.dp)
                            )
                        },
                        label = { Text(if (autoFollowPlayhead) "Following Line" else "Follow Off") },
                        modifier = Modifier.testTag("timeline_auto_follow")
                    )
                }
            }
        }

        // Timeline Toolbar (Zoom, Onsets, Import CDG, Clear @Now)
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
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
                }
                FilterChip(
                    selected = showOnsets,
                    onClick = { showOnsets = !showOnsets },
                    label = { Text("Onsets (${onsetsMs.size})") },
                    modifier = Modifier.testTag("timeline_onsets_toggle")
                )
                FilterChip(
                    selected = project.sourceMode == SourceMode.IMPORTED_CDG,
                    onClick = onImportCdg,
                    leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Import CDG") },
                    modifier = Modifier.testTag("timeline_import_cdg_button")
                )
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
            Surface(
                color = StudioPanelElevated,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.testTag("imported_cdg_edit_banner")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Imported CD+G Edit Mode (${project.originalPackets.size} pkts)",
                                style = MaterialTheme.typography.titleSmall,
                                color = PhosphorCyan
                            )
                            Text(
                                if (project.allowOverwriteOriginal)
                                    "Direct edit: overwrites original packets where needed"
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
                    if (project.hasUserEditsOverOriginal) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "Edits: ${project.lyricLines.size} lyrics • ${project.graphicLayers.size} layers • ${project.clearEvents.size} clears",
                                style = MaterialTheme.typography.labelSmall,
                                color = VuAmber,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = onResetImportedEdits,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("reset_imported_cdg_edits_button")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Reset Edits", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }

        // Scrollable multi-track grid with Auto-Following White Line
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

                // Horizontally Scrollable Tracks with Viewport Measurement for Auto-Follow
                BoxWithConstraints(
                    modifier = Modifier.weight(1f)
                ) {
                    val viewportWidthPx = constraints.maxWidth.toFloat()
                    val playX = msToPx(positionMs)
                    val latestPlayX by rememberUpdatedState(playX)
                    val latestIsPlaying by rememberUpdatedState(isPlaying)
                    val latestAutoFollow by rememberUpdatedState(autoFollowPlayhead)
                    val latestIsDragging by rememberUpdatedState(isDraggingTimelineItem)

                    // Smooth auto-follow via snapshotFlow (zero coroutine restart churn at 60fps):
                    // - While playing: continuously keeps the moving white line framed at ~35% viewport width
                    // - While paused: scrolls the white line into view if an external seek jumps off-screen
                    LaunchedEffect(trackWidthPx, viewportWidthPx) {
                        snapshotFlow { Triple(latestPlayX, latestIsPlaying, latestAutoFollow) }
                            .distinctUntilChanged()
                            .collect { (currentPlayX, playingNow, followEnabled) ->
                                if (!followEnabled || latestIsDragging) return@collect
                                if (!viewportWidthPx.isFinite() || viewportWidthPx <= 0f || !currentPlayX.isFinite()) return@collect
                                val maxScroll = scrollState.maxValue.toFloat().coerceAtLeast(0f)
                                if (maxScroll <= 0f) return@collect

                                if (playingNow) {
                                    val targetScroll = (currentPlayX - viewportWidthPx * 0.35f)
                                        .coerceIn(0f, maxScroll)
                                        .roundToInt()
                                    if (kotlin.math.abs(scrollState.value - targetScroll) > 2) {
                                        scrollState.scrollTo(targetScroll)
                                    }
                                } else {
                                    val margin = viewportWidthPx * 0.12f
                                    val visibleLeft = scrollState.value.toFloat() + margin
                                    val visibleRight = scrollState.value.toFloat() + viewportWidthPx - margin
                                    if (currentPlayX < visibleLeft || currentPlayX > visibleRight) {
                                        val targetScroll = (currentPlayX - viewportWidthPx * 0.35f)
                                            .coerceIn(0f, maxScroll)
                                            .roundToInt()
                                        scrollState.scrollTo(targetScroll)
                                    }
                                }
                            }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(scrollState, enabled = !isDraggingTimelineItem)
                    ) {
                        Box(
                            modifier = Modifier.width(trackWidthDp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                // 1. Time Ruler (Tap to seek & Drag to scrub)
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(24.dp)
                                        .background(StudioObsidian)
                                        .pointerInput(durationMs, trackWidthPx) {
                                            detectTapGestures { offset ->
                                                latestOnSeekMs(pxToMs(offset.x).coerceIn(0L, latestDurationMs), false)
                                            }
                                        }
                                        .pointerInput(durationMs, trackWidthPx) {
                                            var lastDragMs = 0L
                                            detectHorizontalDragGestures(
                                                onDragStart = { offset ->
                                                    isDraggingTimelineItem = true
                                                    lastDragMs = pxToMs(offset.x).coerceIn(0L, latestDurationMs)
                                                    latestOnSeekMs(lastDragMs, true)
                                                },
                                                onHorizontalDrag = { change, _ ->
                                                    change.consume()
                                                    lastDragMs = pxToMs(change.position.x).coerceIn(0L, latestDurationMs)
                                                    latestOnSeekMs(lastDragMs, true)
                                                },
                                                onDragEnd = {
                                                    isDraggingTimelineItem = false
                                                    latestOnSeekMs(lastDragMs, false)
                                                },
                                                onDragCancel = {
                                                    isDraggingTimelineItem = false
                                                    latestOnSeekMs(lastDragMs, false)
                                                }
                                            )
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

                                // 2. Audio Waveform + Onset Markers (Tap to seek & Drag to scrub)
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .background(StudioObsidian)
                                        .pointerInput(durationMs, trackWidthPx) {
                                            detectTapGestures { offset ->
                                                latestOnSeekMs(pxToMs(offset.x).coerceIn(0L, latestDurationMs), false)
                                            }
                                        }
                                        .pointerInput(durationMs, trackWidthPx) {
                                            var lastDragMs = 0L
                                            detectHorizontalDragGestures(
                                                onDragStart = { offset ->
                                                    isDraggingTimelineItem = true
                                                    lastDragMs = pxToMs(offset.x).coerceIn(0L, latestDurationMs)
                                                    latestOnSeekMs(lastDragMs, true)
                                                },
                                                onHorizontalDrag = { change, _ ->
                                                    change.consume()
                                                    lastDragMs = pxToMs(change.position.x).coerceIn(0L, latestDurationMs)
                                                    latestOnSeekMs(lastDragMs, true)
                                                },
                                                onDragEnd = {
                                                    isDraggingTimelineItem = false
                                                    latestOnSeekMs(lastDragMs, false)
                                                },
                                                onDragCancel = {
                                                    isDraggingTimelineItem = false
                                                    latestOnSeekMs(lastDragMs, false)
                                                }
                                            )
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

                                // 3. Lyrics Track (draggable left/right + trimmable)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp)
                                        .background(StudioObsidian)
                                ) {
                                    project.lyricLines.filter { it.isTimed }.forEach { line ->
                                        val xPx = msToPx(line.startMs)
                                        val wPx = msToPx((line.endMs - line.startMs).coerceAtLeast(450L)).coerceAtLeast(44f)
                                        val chipColor = when {
                                            line.isClearLine -> ClipCrimson
                                            line.voice == LyricVoice.MALE -> PhosphorCyan
                                            line.voice == LyricVoice.FEMALE -> DuetMagenta
                                            line.voice == LyricVoice.DUET -> VuAmber
                                            else -> SignalEmerald
                                        }
                                        DraggableTimelineBlock(
                                            blockId = line.id,
                                            label = if (line.isClearLine) "CLR" else line.text,
                                            subBadge = if (line.hasEstimatedTiming) "EST" else null,
                                            accent = chipColor,
                                            isSelected = selectedLyricId == line.id,
                                            xPx = xPx,
                                            widthPx = wPx,
                                            heightDp = 38.dp,
                                            onDraggingChanged = { dragging ->
                                                isDraggingTimelineItem = dragging
                                                if (dragging) selectedLyricId = line.id
                                            },
                                            onDragDelta = { deltaPx ->
                                                val deltaMs = deltaPxToMs(deltaPx)
                                                val dur = (line.endMs - line.startMs).coerceAtLeast(200L)
                                                val maxStart = (durationMs - 200L).coerceAtLeast(0L)
                                                val newStart = (line.startMs + deltaMs).coerceIn(0L, maxStart)
                                                onDragLyricLine(line.id, newStart, newStart + dur)
                                                selectedLyricId = line.id
                                            },
                                            onTrimEndDelta = { deltaPx ->
                                                val deltaMs = deltaPxToMs(deltaPx)
                                                val newEnd = (line.endMs + deltaMs).coerceAtLeast(line.startMs + 200L)
                                                onDragLyricLine(line.id, line.startMs, newEnd)
                                                selectedLyricId = line.id
                                            },
                                            onTap = {
                                                selectedLyricId = line.id
                                                onSeekMs(line.startMs, false)
                                            },
                                            testTag = "timeline_lyric_block_${line.id}"
                                        )
                                    }
                                }

                                // 4. Graphic Layers Track (draggable left/right + trimmable)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp)
                                        .background(StudioObsidian)
                                ) {
                                    project.graphicLayers.forEach { layer ->
                                        val xPx = msToPx(layer.timeMs)
                                        val wPx = msToPx(layer.durationMs.coerceAtLeast(600L)).coerceAtLeast(48f)
                                        DraggableTimelineBlock(
                                            blockId = layer.id,
                                            label = layer.name,
                                            subBadge = layer.transition.name.take(3),
                                            accent = VuAmber,
                                            isSelected = false,
                                            xPx = xPx,
                                            widthPx = wPx,
                                            heightDp = 34.dp,
                                            onDraggingChanged = { dragging -> isDraggingTimelineItem = dragging },
                                            onDragDelta = { deltaPx ->
                                                val newStart = (layer.timeMs + deltaPxToMs(deltaPx)).coerceAtLeast(0L)
                                                onDragGraphicLayer(layer.id, newStart, layer.durationMs)
                                            },
                                            onTrimEndDelta = { deltaPx ->
                                                val newDur = (layer.durationMs + deltaPxToMs(deltaPx)).coerceAtLeast(300L)
                                                onDragGraphicLayer(layer.id, layer.timeMs, newDur)
                                            },
                                            onTap = { onSeekMs(layer.timeMs, false) }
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
                                        val wPx = msToPx(spanMs).coerceAtLeast(42f)
                                        DraggableTimelineBlock(
                                            blockId = pe.id,
                                            label = if (pe.fadeDurationMs > 0) "Fade" else "Pal",
                                            subBadge = if (pe.cycleSteps > 0) "CYC" else null,
                                            accent = DuetMagenta,
                                            isSelected = false,
                                            xPx = xPx,
                                            widthPx = wPx,
                                            heightDp = 28.dp,
                                            onDraggingChanged = { dragging -> isDraggingTimelineItem = dragging },
                                            onDragDelta = { deltaPx ->
                                                onDragPaletteEvent(pe.id, (pe.timeMs + deltaPxToMs(deltaPx)).coerceAtLeast(0L))
                                            },
                                            onTrimEndDelta = null,
                                            onTap = { onSeekMs(pe.timeMs, false) }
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
                                            blockId = ce.id,
                                            label = "CLR #${ce.colorIndex}",
                                            subBadge = null,
                                            accent = ClipCrimson,
                                            isSelected = false,
                                            xPx = xPx,
                                            widthPx = 60f,
                                            heightDp = 28.dp,
                                            onDraggingChanged = { dragging -> isDraggingTimelineItem = dragging },
                                            onDragDelta = { deltaPx ->
                                                onDragClearEvent(ce.id, (ce.timeMs + deltaPxToMs(deltaPx)).coerceAtLeast(0L))
                                            },
                                            onTrimEndDelta = null,
                                            onTap = { onSeekMs(ce.timeMs, false) },
                                            onDelete = { onDeleteClear(ce.id) }
                                        )
                                    }
                                }

                                // 7. Raw Packets Density / Heat Map Track
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(36.dp)
                                        .background(StudioObsidian)
                                        .pointerInput(durationMs, trackWidthPx) {
                                            detectTapGestures { offset ->
                                                val tMs = pxToMs(offset.x).coerceIn(0L, latestDurationMs)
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

                            // Prominent Glowing White Playhead Line Overlay following playback
                            Canvas(
                                modifier = Modifier
                                    .matchParentSize()
                                    .testTag("timeline_playhead_line")
                            ) {
                                val clampedX = playX.coerceIn(0f, size.width)
                                // Soft outer glow beam
                                drawLine(
                                    color = Color(0x77FFFFFF),
                                    start = Offset(clampedX, 0f),
                                    end = Offset(clampedX, size.height),
                                    strokeWidth = 7.dp.toPx()
                                )
                                // Crisp pure white core line spanning all tracks
                                drawLine(
                                    color = Color.White,
                                    start = Offset(clampedX, 0f),
                                    end = Offset(clampedX, size.height),
                                    strokeWidth = 2.5.dp.toPx()
                                )

                                // Top playhead needle / cap on the ruler
                                val needlePath = Path().apply {
                                    moveTo(clampedX - 9.dp.toPx(), 0f)
                                    lineTo(clampedX + 9.dp.toPx(), 0f)
                                    lineTo(clampedX, 16.dp.toPx())
                                    close()
                                }
                                drawPath(needlePath, Color.White)

                                // Bottom playhead anchor
                                val bottomAnchorPath = Path().apply {
                                    moveTo(clampedX - 6.dp.toPx(), size.height)
                                    lineTo(clampedX + 6.dp.toPx(), size.height)
                                    lineTo(clampedX, size.height - 10.dp.toPx())
                                    close()
                                }
                                drawPath(bottomAnchorPath, Color.White)
                            }

                            // Draggable Scrubber Head Handle positioned right at the top needle
                            val handleX = if (playX.isFinite()) (playX - with(density) { 24.dp.toPx() }).roundToInt() else 0
                            Box(
                                modifier = Modifier
                                    .offset { IntOffset(handleX, 0) }
                                    .size(48.dp, 28.dp)
                                    .pointerInput(durationMs, trackWidthPx) {
                                        var dragPx = 0f
                                        detectHorizontalDragGestures(
                                            onDragStart = {
                                                isDraggingTimelineItem = true
                                                dragPx = if (latestPlayX.isFinite()) latestPlayX else 0f
                                            },
                                            onHorizontalDrag = { change, dragAmount ->
                                                change.consume()
                                                dragPx = (dragPx + dragAmount).coerceIn(0f, trackWidthPx)
                                                latestOnSeekMs(pxToMs(dragPx).coerceIn(0L, latestDurationMs), true)
                                            },
                                            onDragEnd = {
                                                isDraggingTimelineItem = false
                                                latestOnSeekMs(pxToMs(dragPx).coerceIn(0L, latestDurationMs), false)
                                            },
                                            onDragCancel = {
                                                isDraggingTimelineItem = false
                                                latestOnSeekMs(pxToMs(dragPx).coerceIn(0L, latestDurationMs), false)
                                            }
                                        )
                                    }
                                    .testTag("timeline_playhead_handle")
                            )
                        }
                    }
                }
            }
        }

        // Selected Lyric Fine-Tune Sync Bar (placed below the tracks so selecting/dragging never jumps the track)
        val selectedLine = project.lyricLines.firstOrNull { it.id == selectedLyricId && it.isTimed }
        if (selectedLine != null) {
            SelectedLyricSyncBar(
                line = selectedLine,
                playheadMs = positionMs,
                durationMs = durationMs,
                onUpdateLineTiming = { newStart, newEnd ->
                    onDragLyricLine(selectedLine.id, newStart, newEnd)
                },
                onDismiss = { selectedLyricId = null }
            )
        }

        Spacer(Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedLyricSyncBar(
    line: LyricLine,
    playheadMs: Long,
    durationMs: Long,
    onUpdateLineTiming: (Long, Long) -> Unit,
    onDismiss: () -> Unit
) {
    val lineDur = (line.endMs - line.startMs).coerceAtLeast(200L)
    val maxStart = (durationMs - 200L).coerceAtLeast(0L)
    Surface(
        color = StudioPanelElevated,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, SignalEmerald.copy(alpha = 0.6f), MaterialTheme.shapes.medium)
            .testTag("timeline_selected_lyric_card")
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (line.isClearLine) "<TIMED CLEAR>" else line.text,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Sync: ${formatMsShort(line.startMs)} → ${formatMsShort(line.endMs)} (${lineDur}ms)",
                        style = MaterialTheme.typography.labelSmall,
                        color = SignalEmerald,
                        modifier = Modifier.testTag("timeline_selected_lyric_timing")
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Close lyric sync bar", modifier = Modifier.size(16.dp))
                }
            }
            val compactPad = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val nextStart = (line.startMs - 500L).coerceIn(0L, maxStart)
                        onUpdateLineTiming(nextStart, nextStart + lineDur)
                    },
                    contentPadding = compactPad,
                    modifier = Modifier.testTag("timeline_nudge_left_500")
                ) { Text("-0.5s") }
                OutlinedButton(
                    onClick = {
                        val nextStart = (line.startMs - 100L).coerceIn(0L, maxStart)
                        onUpdateLineTiming(nextStart, nextStart + lineDur)
                    },
                    contentPadding = compactPad,
                    modifier = Modifier.testTag("timeline_nudge_left_100")
                ) { Text("-0.1s") }
                OutlinedButton(
                    onClick = {
                        val nextStart = (line.startMs + 100L).coerceIn(0L, maxStart)
                        onUpdateLineTiming(nextStart, nextStart + lineDur)
                    },
                    contentPadding = compactPad,
                    modifier = Modifier.testTag("timeline_nudge_right_100")
                ) { Text("+0.1s") }
                OutlinedButton(
                    onClick = {
                        val nextStart = (line.startMs + 500L).coerceIn(0L, maxStart)
                        onUpdateLineTiming(nextStart, nextStart + lineDur)
                    },
                    contentPadding = compactPad,
                    modifier = Modifier.testTag("timeline_nudge_right_500")
                ) { Text("+0.5s") }
                FilledTonalButton(
                    onClick = {
                        val nextStart = playheadMs.coerceIn(0L, maxStart)
                        onUpdateLineTiming(nextStart, nextStart + lineDur)
                    },
                    contentPadding = compactPad,
                    modifier = Modifier.testTag("timeline_move_to_playhead")
                ) { Text("Set @Line") }
                OutlinedButton(
                    onClick = {
                        val nextEnd = (line.endMs - 200L).coerceAtLeast(line.startMs + 200L)
                        onUpdateLineTiming(line.startMs, nextEnd)
                    },
                    contentPadding = compactPad,
                    modifier = Modifier.testTag("timeline_trim_shorter")
                ) { Text("Dur -0.2s") }
                OutlinedButton(
                    onClick = {
                        onUpdateLineTiming(line.startMs, line.endMs + 200L)
                    },
                    contentPadding = compactPad,
                    modifier = Modifier.testTag("timeline_trim_longer")
                ) { Text("Dur +0.2s") }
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
    blockId: String,
    label: String,
    subBadge: String?,
    accent: Color,
    isSelected: Boolean,
    xPx: Float,
    widthPx: Float,
    heightDp: androidx.compose.ui.unit.Dp,
    onDraggingChanged: (Boolean) -> Unit,
    onDragDelta: (Float) -> Unit,
    onTrimEndDelta: ((Float) -> Unit)?,
    onTap: () -> Unit,
    onDelete: (() -> Unit)? = null,
    testTag: String? = null
) {
    val density = LocalDensity.current
    var dragAccum by remember(blockId, xPx) { mutableFloatStateOf(0f) }
    var trimAccum by remember(blockId, widthPx) { mutableFloatStateOf(0f) }
    var isDragging by remember(blockId) { mutableStateOf(false) }

    val currentXPx by rememberUpdatedState(xPx)
    val currentOnDragDelta by rememberUpdatedState(onDragDelta)
    val currentOnTrimEndDelta by rememberUpdatedState(onTrimEndDelta)
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnDraggingChanged by rememberUpdatedState(onDraggingChanged)

    val baseWidthDp = with(density) { widthPx.coerceAtLeast(28f).toDp() }
    val liveWidthDp = with(density) { (widthPx + trimAccum).coerceAtLeast(28f).toDp() }
    val clampedTranslationX = ((xPx + dragAccum).coerceAtLeast(0f)) - xPx
    val trimHandleWidth = if (baseWidthDp >= 48.dp) 14.dp else 10.dp

    // Outer Box stays at static (xPx, baseWidthDp) during the gesture so pointerInput
    // receives exact, oscillation-free screen-pixel drag deltas.
    Box(
        modifier = Modifier
            .offset { IntOffset(xPx.roundToInt(), 3) }
            .zIndex(if (isDragging) 10f else if (isSelected) 5f else 0f)
            .width(baseWidthDp)
            .height(heightDp)
            .pointerInput(blockId) {
                detectTapGestures(onTap = { currentOnTap() })
            }
            .pointerInput(blockId) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        isDragging = true
                        currentOnDraggingChanged(true)
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val minAccum = -currentXPx
                        dragAccum = (dragAccum + dragAmount).coerceAtLeast(minAccum)
                    },
                    onDragEnd = {
                        val committed = dragAccum
                        dragAccum = 0f
                        isDragging = false
                        currentOnDraggingChanged(false)
                        if (committed != 0f) {
                            currentOnDragDelta(committed)
                        }
                    },
                    onDragCancel = {
                        val committed = dragAccum
                        dragAccum = 0f
                        isDragging = false
                        currentOnDraggingChanged(false)
                        if (committed != 0f) {
                            currentOnDragDelta(committed)
                        }
                    }
                )
            }
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        contentAlignment = Alignment.CenterStart
    ) {
        // Visual representation translates/resizes smoothly without mutating pointer coordinates
        Row(
            modifier = Modifier
                .wrapContentWidth(align = Alignment.Start, unbounded = true)
                .graphicsLayer { translationX = clampedTranslationX }
                .width(liveWidthDp)
                .height(heightDp)
                .clip(RoundedCornerShape(6.dp))
                .background(accent.copy(alpha = if (isDragging || isSelected) 0.42f else 0.24f))
                .border(
                    width = if (isDragging || isSelected) 2.dp else 1.dp,
                    color = if (isDragging) Color.White else accent,
                    shape = RoundedCornerShape(6.dp)
                )
                .padding(start = 5.dp, end = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (subBadge != null) "[$subBadge] $label" else label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 3.dp)
            )
            if (onDelete != null) {
                Spacer(Modifier.width(20.dp))
            }
            if (onTrimEndDelta != null) {
                Box(
                    modifier = Modifier
                        .width(trimHandleWidth)
                        .height(heightDp)
                        .background(accent.copy(alpha = 0.8f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .height(14.dp)
                            .background(Color.White.copy(alpha = 0.9f), RoundedCornerShape(1.dp))
                    )
                }
            }
        }

        if (onDelete != null) {
            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(20.dp)
            ) {
                Icon(Icons.Default.Delete, contentDescription = "Delete", modifier = Modifier.size(12.dp), tint = ClipCrimson)
            }
        }

        if (onTrimEndDelta != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(trimHandleWidth)
                    .height(heightDp)
                    .pointerInput(blockId) {
                        detectHorizontalDragGestures(
                            onDragStart = {
                                isDragging = true
                                currentOnDraggingChanged(true)
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                trimAccum += dragAmount
                            },
                            onDragEnd = {
                                val committed = trimAccum
                                trimAccum = 0f
                                isDragging = false
                                currentOnDraggingChanged(false)
                                if (committed != 0f) {
                                    currentOnTrimEndDelta?.invoke(committed)
                                }
                            },
                            onDragCancel = {
                                val committed = trimAccum
                                trimAccum = 0f
                                isDragging = false
                                currentOnDraggingChanged(false)
                                if (committed != 0f) {
                                    currentOnTrimEndDelta?.invoke(committed)
                                }
                            }
                        )
                    }
            )
        }
    }
}
