package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.HorizontalSplit
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.ViewStream
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.cdg.CdgColor
import com.example.lyrics.LyricLine
import com.example.lyrics.LyricSyllable
import com.example.lyrics.LyricVoice
import com.example.project.CdgProject
import com.example.project.LyricDisplayConfig
import com.example.project.LyricDisplayMode
import com.example.project.LyricTextAlignment
import com.example.project.LyricWipeStyle
import com.example.project.ScreenBackgroundPreset
import com.example.project.StudioFontOption
import com.example.ui.theme.ClipCrimson
import com.example.ui.theme.DuetMagenta
import com.example.ui.theme.PhosphorCyan
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioConsole
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.VuAmber
import kotlin.math.roundToInt

enum class TapSyncGranularity(val label: String) {
    LINE("By Line"),
    WORD("By Word"),
    SYLLABLE("By Syllable")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LyricStudioWorkspace(
    project: CdgProject,
    positionMs: Long,
    onImportLyricsFile: () -> Unit,
    onPasteLyricsClipboard: () -> Unit,
    onAddLyricLine: (String) -> Unit,
    onUpdateLyricLine: (LyricLine) -> Unit,
    onDeleteLyricLine: (String) -> Unit,
    onTapSyncMark: (lineIndex: Int, tokenIndex: Int, granularity: TapSyncGranularity) -> Unit,
    onSplitSyllables: (String) -> Unit,
    onAutoTimeUntimed: () -> Unit,
    onAddClearBreak: () -> Unit,
    onSelectScreenBackground: (ScreenBackgroundPreset) -> Unit,
    onSetOutlineGrayscale: (isSungOutline: Boolean, level0To15: Int) -> Unit,
    onApplyOutlinePreset: (unsungOutline: CdgColor, sungOutline: CdgColor) -> Unit,
    onUpdateConfig: (LyricDisplayConfig) -> Unit,
    onSeekMs: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var granularity by remember { mutableStateOf(TapSyncGranularity.WORD) }
    var activeLineIdx by remember { mutableIntStateOf(0) }
    var activeTokenIdx by remember { mutableIntStateOf(0) }
    var newLineText by remember { mutableStateOf("") }
    var showFontMenu by remember { mutableStateOf(false) }

    val lines = project.lyricLines
    val safeLineIdx = activeLineIdx.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
    val activeLine = lines.getOrNull(safeLineIdx)
    val cfg = project.lyricConfig
    val untimedCount = remember(lines) { lines.count { !it.isTimed && !it.isClearLine } }

    // Precompute visual rolling slot number (1..N) for each line index, resetting on <TIMED CLEAR>
    val slotLabels = remember(lines, cfg.linesPerPage) {
        val n = cfg.linesPerPage.coerceIn(2, 4)
        var counter = 0
        lines.map { line ->
            if (line.isClearLine) {
                counter = 0
                null
            } else {
                val slotNum = (counter % n) + 1
                counter++
                "L$slotNum"
            }
        }
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Import & Add bar
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = onImportLyricsFile,
                        modifier = Modifier.weight(1f).testTag("import_lyrics_file_button")
                    ) {
                        Icon(Icons.Default.FileOpen, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import File")
                    }
                    FilledTonalButton(
                        onClick = onPasteLyricsClipboard,
                        modifier = Modifier.weight(1f).testTag("paste_lyrics_clipboard_button")
                    ) {
                        Icon(Icons.Default.ContentPaste, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Paste Text")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = newLineText,
                        onValueChange = { newLineText = it },
                        label = { Text("Add lyric line") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("new_lyric_line_input")
                    )
                    Button(
                        onClick = {
                            if (newLineText.isNotBlank()) {
                                onAddLyricLine(newLineText.trim())
                                newLineText = ""
                            }
                        },
                        modifier = Modifier.testTag("add_lyric_line_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add line")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onAutoTimeUntimed,
                        enabled = untimedCount > 0,
                        modifier = Modifier.weight(1f).testTag("auto_time_lyrics_button")
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (untimedCount > 0) "Auto-Time ($untimedCount)" else "All Timed")
                    }
                    OutlinedButton(
                        onClick = onAddClearBreak,
                        modifier = Modifier.weight(1f).testTag("add_clear_break_button")
                    ) {
                        Icon(Icons.Default.HorizontalSplit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("+ Clear Break")
                    }
                }
            }
        }

        // Line Sync Layout (2 / 3 / 4 Lines + Rolling Swap vs Page Clear + Alignment & Wipe Style)
        Surface(
            color = StudioPanel,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.testTag("lyric_line_layout_card")
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.ViewStream, contentDescription = null, tint = SignalEmerald, modifier = Modifier.size(18.dp))
                        Text("Screen Lines & Sync Mode", style = MaterialTheme.typography.titleSmall)
                    }
                    Text(
                        text = "${cfg.linesPerPage} Lines • ${cfg.displayMode.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = PhosphorCyan
                    )
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(2, 3, 4).forEach { count ->
                        FilterChip(
                            selected = cfg.linesPerPage == count,
                            onClick = { onUpdateConfig(cfg.copy(linesPerPage = count)) },
                            label = { Text("$count Lines") },
                            modifier = Modifier.testTag("lyric_lines_$count")
                        )
                    }
                    LyricDisplayMode.entries.forEach { mode ->
                        FilterChip(
                            selected = cfg.displayMode == mode,
                            onClick = { onUpdateConfig(cfg.copy(displayMode = mode)) },
                            label = { Text(mode.label) },
                            modifier = Modifier.testTag("lyric_mode_${mode.name.lowercase()}")
                        )
                    }
                }

                Text(
                    text = if (cfg.displayMode == LyricDisplayMode.ROLLING_SWAP) {
                        val nextIdx = cfg.linesPerPage + 1
                        "Rolling Swap (${cfg.linesPerPage} lines): after Line 1 finishes, only Line 1 replaces in-place with Line $nextIdx while the other lines stay on screen."
                    } else {
                        "Page Clear (${cfg.linesPerPage} lines): sings all ${cfg.linesPerPage} lines on screen, then clears and draws the next page."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary
                )

                if (cfg.displayMode == LyricDisplayMode.ROLLING_SWAP) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Swap Delay: ${cfg.rollingReplaceDelayMs}ms",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.width(124.dp)
                        )
                        Slider(
                            value = cfg.rollingReplaceDelayMs.toFloat().coerceIn(0f, 800f),
                            onValueChange = { raw ->
                                val snapped = ((raw / 20f).roundToInt() * 20L).coerceIn(0L, 800L)
                                onUpdateConfig(cfg.copy(rollingReplaceDelayMs = snapped))
                            },
                            valueRange = 0f..800f,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("lyric_swap_delay_slider")
                        )
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    LyricTextAlignment.entries.forEach { align ->
                        FilterChip(
                            selected = cfg.textAlignment == align,
                            onClick = { onUpdateConfig(cfg.copy(textAlignment = align)) },
                            label = { Text(align.label) },
                            modifier = Modifier.testTag("lyric_align_${align.name.lowercase()}")
                        )
                    }
                    LyricWipeStyle.entries.forEach { style ->
                        FilterChip(
                            selected = cfg.wipeStyle == style,
                            onClick = { onUpdateConfig(cfg.copy(wipeStyle = style)) },
                            label = { Text(style.label) },
                            modifier = Modifier.testTag("lyric_wipe_${style.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // Tap-to-Sync Deck
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Tap-to-Sync Deck", style = MaterialTheme.typography.titleSmall, color = PhosphorCyan)
                    Text(formatMsShort(positionMs), style = MaterialTheme.typography.labelMedium, color = VuAmber)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TapSyncGranularity.entries.forEach { g ->
                        FilterChip(
                            selected = granularity == g,
                            onClick = {
                                granularity = g
                                activeTokenIdx = 0
                            },
                            label = { Text(g.label) },
                            modifier = Modifier.testTag("sync_mode_${g.name.lowercase()}")
                        )
                    }
                }

                if (activeLine != null) {
                    Surface(color = StudioObsidian, shape = MaterialTheme.shapes.small) {
                        Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                            Text(
                                text = "Line ${safeLineIdx + 1}/${lines.size}: ${activeLine.text.ifBlank { "<CLEAR>" }}",
                                style = MaterialTheme.typography.titleSmall
                            )
                            val tokens = if (activeLine.syllables.isNotEmpty()) activeLine.syllables
                            else activeLine.text.split(' ').filter { it.isNotEmpty() }.map {
                                LyricSyllable("$it ", activeLine.startMs, activeLine.endMs, true)
                            }
                            if (granularity != TapSyncGranularity.LINE && tokens.isNotEmpty()) {
                                val tIdx = activeTokenIdx.coerceIn(0, tokens.lastIndex)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(top = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    tokens.forEachIndexed { idx, syl ->
                                        val isCur = idx == tIdx
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(if (isCur) PhosphorCyan else StudioPanel)
                                                .clickable { activeTokenIdx = idx }
                                                .padding(horizontal = 6.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = syl.text.trim().ifBlank { "_" },
                                                style = MaterialTheme.typography.labelMedium,
                                                color = if (isCur) Color.Black else Color.White
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                onTapSyncMark(safeLineIdx, activeTokenIdx, granularity)
                                val lineTokCount = if (granularity == TapSyncGranularity.LINE) 1
                                else activeLine.syllables.size.coerceAtLeast(
                                    activeLine.text.split(' ').count { it.isNotEmpty() }
                                )
                                if (granularity == TapSyncGranularity.LINE || activeTokenIdx + 1 >= lineTokCount) {
                                    if (safeLineIdx + 1 < lines.size) {
                                        activeLineIdx = safeLineIdx + 1
                                        activeTokenIdx = 0
                                    }
                                } else {
                                    activeTokenIdx++
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = PhosphorCyan, contentColor = Color.Black),
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .testTag("tap_sync_button")
                        ) {
                            Icon(Icons.Default.TouchApp, null)
                            Spacer(Modifier.width(6.dp))
                            Text("TAP SYNC (${granularity.label})")
                        }

                        if (granularity == TapSyncGranularity.SYLLABLE) {
                            OutlinedButton(
                                onClick = { onSplitSyllables(activeLine.id) },
                                modifier = Modifier.height(54.dp)
                            ) {
                                Text("Split Syl")
                            }
                        }
                    }
                }
            }
        }

        // Editable Lyric Lines List
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Lines (${lines.size})", style = MaterialTheme.typography.titleSmall)
                lines.forEachIndexed { idx, line ->
                    val isSelected = idx == safeLineIdx
                    val slotTag = slotLabels.getOrNull(idx)
                    Surface(
                        color = if (isSelected) StudioConsole else StudioObsidian,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, if (isSelected) PhosphorCyan else StudioBorder, MaterialTheme.shapes.small)
                            .clickable {
                                activeLineIdx = idx
                                activeTokenIdx = 0
                                if (line.isTimed) onSeekMs(line.startMs)
                            }
                    ) {
                        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (slotTag != null && cfg.displayMode == LyricDisplayMode.ROLLING_SWAP) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(SignalEmerald.copy(alpha = 0.2f))
                                                .padding(horizontal = 5.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = slotTag,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = SignalEmerald
                                            )
                                        }
                                    }
                                    Text(
                                        text = if (line.isTimed) "${formatMsShort(line.startMs)} → ${formatMsShort(line.endMs)}" else "UNTIMED",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (line.isTimed) PhosphorCyan else VuAmber
                                    )
                                    if (line.hasEstimatedTiming) {
                                        Text("ESTIMATED", style = MaterialTheme.typography.labelSmall, color = VuAmber)
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    // Cycle voice M/F/D/Default
                                    FilterChip(
                                        selected = line.voice != LyricVoice.DEFAULT,
                                        onClick = {
                                            val voices = LyricVoice.entries
                                            val next = voices[(line.voice.ordinal + 1) % voices.size]
                                            onUpdateLyricLine(line.copy(voice = next))
                                        },
                                        label = {
                                            Text(
                                                when (line.voice) {
                                                    LyricVoice.DEFAULT -> "Std"
                                                    LyricVoice.MALE -> "M:"
                                                    LyricVoice.FEMALE -> "F:"
                                                    LyricVoice.DUET -> "D:"
                                                }
                                            )
                                        }
                                    )
                                    IconButton(onClick = { onDeleteLyricLine(line.id) }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete line", tint = ClipCrimson, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            if (isSelected) {
                                OutlinedTextField(
                                    value = line.text,
                                    onValueChange = { updated -> onUpdateLyricLine(line.copy(text = updated)) },
                                    singleLine = true,
                                    label = { Text("Line Text") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                Text(
                                    text = if (line.isClearLine) "<TIMED CLEAR>" else line.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (line.isClearLine) DuetMagenta else Color.White
                                )
                            }
                        }
                    }
                }
            }
        }

        // CD+G Background Screen & Black Text Outline / Drop Shadow
        val currentBgColor = project.palette.getOrElse(cfg.bgColorIndex) { CdgColor.BLACK }
        val activeBgPreset = ScreenBackgroundPreset.matchOrNull(currentBgColor)
        Surface(
            color = StudioPanel,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.testTag("lyric_bg_and_fx_card")
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("CD+G Background & Text Effects", style = MaterialTheme.typography.titleSmall, color = SignalEmerald)

                Text(
                    text = "Screen Background",
                    style = MaterialTheme.typography.labelMedium,
                    color = StudioTextSecondary
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ScreenBackgroundPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = activeBgPreset == preset,
                            onClick = { onSelectScreenBackground(preset) },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(Color(preset.color.toArgb()))
                                        .border(1.dp, StudioBorder, CircleShape)
                                )
                            },
                            label = { Text(preset.label) },
                            modifier = Modifier.testTag("lyric_bg_preset_${preset.name.lowercase()}")
                        )
                    }
                }

                val unsungOutlineCdg = project.palette.getOrElse(cfg.outlineColorIndex) { CdgColor.BLACK }
                val sungOutlineCdg = project.palette.getOrElse(cfg.sungOutlineColorIndex) { unsungOutlineCdg }
                val unsungFillCdg = project.palette.getOrElse(cfg.defaultUnsungColor) { CdgColor.WHITE }
                val sungFillCdg = project.palette.getOrElse(cfg.defaultSungColor) { CdgColor(15, 13, 0) }
                val shadowCdg = project.palette.getOrElse(cfg.shadowColorIndex) { CdgColor.BLACK }
                var previewWipeFraction by remember { mutableFloatStateOf(0.62f) }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Text Outline (${cfg.textOutlineThicknessPx}px) • ${unsungOutlineCdg.toHexRgb()} → ${sungOutlineCdg.toHexRgb()}",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = cfg.textOutlineEnabled,
                        onCheckedChange = { onUpdateConfig(cfg.copy(textOutlineEnabled = it)) },
                        modifier = Modifier.testTag("lyric_outline_switch")
                    )
                }
                if (cfg.textOutlineEnabled) {
                    // Live interactive outline & wipe roll preview (matches CD+G monitor rendering)
                    val samplePreviewText = activeLine?.text?.takeIf { it.isNotBlank() } ?: "Press Play, Wipe, and Create!"
                    LyricOutlineWipePreview(
                        sampleText = samplePreviewText,
                        wipeFraction = previewWipeFraction,
                        bgColor = Color(currentBgColor.toArgb()),
                        unsungFill = Color(unsungFillCdg.toArgb()),
                        sungFill = Color(sungFillCdg.toArgb()),
                        unsungOutline = Color(unsungOutlineCdg.toArgb()),
                        sungOutline = Color(sungOutlineCdg.toArgb()),
                        outlineThicknessPx = cfg.textOutlineThicknessPx,
                        shadowEnabled = cfg.textShadowEnabled,
                        shadowColor = Color(shadowCdg.toArgb()),
                        shadowOffsetX = cfg.textShadowOffsetX,
                        shadowOffsetY = cfg.textShadowOffsetY,
                        onWipeFractionChange = { previewWipeFraction = it }
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(1, 2).forEach { px ->
                            FilterChip(
                                selected = cfg.textOutlineThicknessPx == px,
                                onClick = { onUpdateConfig(cfg.copy(textOutlineThicknessPx = px)) },
                                label = { Text("Outline ${px}px") },
                                modifier = Modifier.testTag("lyric_outline_${px}px")
                            )
                        }
                        FilterChip(
                            selected = unsungOutlineCdg == CdgColor.BLACK && sungOutlineCdg == CdgColor.BLACK,
                            onClick = { onApplyOutlinePreset(CdgColor.BLACK, CdgColor.BLACK) },
                            label = { Text("Black") },
                            modifier = Modifier.testTag("lyric_outline_preset_black")
                        )
                        FilterChip(
                            selected = unsungOutlineCdg == CdgColor.BLACK && sungOutlineCdg == CdgColor.WHITE,
                            onClick = { onApplyOutlinePreset(CdgColor.BLACK, CdgColor.WHITE) },
                            leadingIcon = {
                                DualColorDot(Color.Black, Color.White)
                            },
                            label = { Text("Black → White") },
                            modifier = Modifier.testTag("lyric_outline_preset_black_to_white")
                        )
                        FilterChip(
                            selected = unsungOutlineCdg == CdgColor.WHITE && sungOutlineCdg == CdgColor.WHITE,
                            onClick = { onApplyOutlinePreset(CdgColor.WHITE, CdgColor.WHITE) },
                            label = { Text("White") },
                            modifier = Modifier.testTag("lyric_outline_preset_white")
                        )
                        FilterChip(
                            selected = unsungOutlineCdg == CdgColor.WHITE && sungOutlineCdg == CdgColor.BLACK,
                            onClick = { onApplyOutlinePreset(CdgColor.WHITE, CdgColor.BLACK) },
                            leadingIcon = {
                                DualColorDot(Color.White, Color.Black)
                            },
                            label = { Text("White → Black") },
                            modifier = Modifier.testTag("lyric_outline_preset_white_to_black")
                        )
                    }

                    // Unsung Outline Color (Black -> White slider + 16-color palette)
                    OutlineColorPickerSection(
                        title = "Unsung Outline Color (Before Wipe)",
                        selectedIndex = cfg.outlineColorIndex,
                        selectedColor = unsungOutlineCdg,
                        palette = project.palette,
                        sliderTag = "lyric_outline_unsung_bw_slider",
                        swatchTagPrefix = "lyric_outline_unsung_swatch",
                        onGrayscaleSlide = { level -> onSetOutlineGrayscale(false, level) },
                        onSelectPaletteIndex = { idx ->
                            onUpdateConfig(cfg.copy(textOutlineEnabled = true, outlineColorIndex = idx))
                        }
                    )

                    // Sung / Wipe Outline Color (Black -> White slider + 16-color palette)
                    OutlineColorPickerSection(
                        title = "Wipe / Sung Outline Color (Slide/Roll)",
                        selectedIndex = cfg.sungOutlineColorIndex,
                        selectedColor = sungOutlineCdg,
                        palette = project.palette,
                        sliderTag = "lyric_outline_sung_bw_slider",
                        swatchTagPrefix = "lyric_outline_sung_swatch",
                        onGrayscaleSlide = { level -> onSetOutlineGrayscale(true, level) },
                        onSelectPaletteIndex = { idx ->
                            onUpdateConfig(cfg.copy(textOutlineEnabled = true, sungOutlineColorIndex = idx))
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Black Drop Shadow (+${cfg.textShadowOffsetX}x, +${cfg.textShadowOffsetY}y)",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Switch(
                        checked = cfg.textShadowEnabled,
                        onCheckedChange = { onUpdateConfig(cfg.copy(textShadowEnabled = it)) },
                        modifier = Modifier.testTag("lyric_shadow_switch")
                    )
                }
                if (cfg.textShadowEnabled) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(1, 2, 3, 4).forEach { offset ->
                            FilterChip(
                                selected = cfg.textShadowOffsetX == offset && cfg.textShadowOffsetY == offset,
                                onClick = {
                                    onUpdateConfig(
                                        cfg.copy(textShadowOffsetX = offset, textShadowOffsetY = offset)
                                    )
                                },
                                label = { Text("Shadow ${offset}px") },
                                modifier = Modifier.testTag("lyric_shadow_offset_$offset")
                            )
                        }
                    }
                }
            }
        }

        // Title Card, Countdown Dots & Typography Settings
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Karaoke Styling & Typography", style = MaterialTheme.typography.titleSmall, color = SignalEmerald)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Title Card (${cfg.titleCardDurationMs}ms)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = cfg.titleCardEnabled,
                        onCheckedChange = { onUpdateConfig(cfg.copy(titleCardEnabled = it)) }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Countdown Dots (>${cfg.countdownThresholdMs}ms gap)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = cfg.countdownDotsEnabled,
                        onCheckedChange = { onUpdateConfig(cfg.copy(countdownDotsEnabled = it)) }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        OutlinedButton(onClick = { showFontMenu = true }) {
                            Text("Font: ${cfg.fontOption.displayName}")
                        }
                        DropdownMenu(expanded = showFontMenu, onDismissRequest = { showFontMenu = false }) {
                            StudioFontOption.entries.forEach { f ->
                                DropdownMenuItem(
                                    text = { Text(f.displayName) },
                                    onClick = {
                                        onUpdateConfig(cfg.copy(fontOption = f))
                                        showFontMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Size: ${cfg.fontSizePx}px", style = MaterialTheme.typography.labelMedium)
                }
                Slider(
                    value = cfg.fontSizePx.toFloat(),
                    onValueChange = { onUpdateConfig(cfg.copy(fontSizePx = it.roundToInt().coerceIn(12, 24))) },
                    valueRange = 12f..24f
                )
            }
        }
    }
}

@Composable
private fun DualColorDot(leftColor: Color, rightColor: Color) {
    Canvas(
        modifier = Modifier
            .size(14.dp)
            .clip(CircleShape)
            .border(1.dp, StudioBorder, CircleShape)
    ) {
        drawRect(color = leftColor, size = size.copy(width = size.width / 2f))
        drawRect(
            color = rightColor,
            topLeft = androidx.compose.ui.geometry.Offset(size.width / 2f, 0f),
            size = size.copy(width = size.width / 2f)
        )
    }
}

@Composable
private fun LyricOutlineWipePreview(
    sampleText: String,
    wipeFraction: Float,
    bgColor: Color,
    unsungFill: Color,
    sungFill: Color,
    unsungOutline: Color,
    sungOutline: Color,
    outlineThicknessPx: Int,
    shadowEnabled: Boolean,
    shadowColor: Color,
    shadowOffsetX: Int,
    shadowOffsetY: Int,
    onWipeFractionChange: (Float) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(StudioObsidian)
            .border(1.dp, StudioBorder, RoundedCornerShape(8.dp))
            .padding(8.dp)
            .testTag("lyric_outline_preview_card"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Live Outline Wipe Preview",
                style = MaterialTheme.typography.labelSmall,
                color = PhosphorCyan
            )
            Text(
                text = "${(wipeFraction * 100).roundToInt()}% Wiped",
                style = MaterialTheme.typography.labelSmall,
                color = StudioTextSecondary
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(bgColor)
                .border(1.dp, StudioBorder, RoundedCornerShape(6.dp))
                .clipToBounds(),
            contentAlignment = Alignment.Center
        ) {
            val clampedFrac = wipeFraction.coerceIn(0f, 1f)
            // Unsung layer (full width)
            OutlinedSampleText(
                text = sampleText,
                fillColor = unsungFill,
                outlineColor = unsungOutline,
                outlineThickness = outlineThicknessPx,
                shadowEnabled = shadowEnabled,
                shadowColor = shadowColor,
                shadowOffsetX = shadowOffsetX,
                shadowOffsetY = shadowOffsetY
            )
            // Sung / Wiped layer (clipped horizontally at wipeFraction to show live Black->White outline slide/roll)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        clipRect(left = 0f, top = 0f, right = size.width * clampedFrac, bottom = size.height) {
                            this@drawWithContent.drawContent()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                OutlinedSampleText(
                    text = sampleText,
                    fillColor = sungFill,
                    outlineColor = sungOutline,
                    outlineThickness = outlineThicknessPx,
                    shadowEnabled = shadowEnabled,
                    shadowColor = shadowColor,
                    shadowOffsetX = shadowOffsetX,
                    shadowOffsetY = shadowOffsetY
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Slide Preview", style = MaterialTheme.typography.labelSmall, color = StudioTextSecondary)
            Slider(
                value = wipeFraction,
                onValueChange = onWipeFractionChange,
                valueRange = 0f..1f,
                modifier = Modifier
                    .weight(1f)
                    .height(24.dp)
                    .testTag("lyric_outline_preview_wipe_slider")
            )
        }
    }
}

@Composable
private fun OutlinedSampleText(
    text: String,
    fillColor: Color,
    outlineColor: Color,
    outlineThickness: Int,
    shadowEnabled: Boolean,
    shadowColor: Color,
    shadowOffsetX: Int,
    shadowOffsetY: Int
) {
    val t = outlineThickness.coerceIn(1, 2).dp
    val style = MaterialTheme.typography.titleMedium.copy(
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold
    )
    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
        if (shadowEnabled) {
            Text(
                text = text,
                style = style,
                color = shadowColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.offset(x = shadowOffsetX.dp, y = shadowOffsetY.dp)
            )
        }
        val offsets = listOf(
            -t to 0.dp, t to 0.dp, 0.dp to -t, 0.dp to t,
            -t to -t, t to -t, -t to t, t to t
        )
        offsets.forEach { (ox, oy) ->
            Text(
                text = text,
                style = style,
                color = outlineColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.offset(x = ox, y = oy)
            )
        }
        Text(
            text = text,
            style = style,
            color = fillColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun OutlineColorPickerSection(
    title: String,
    selectedIndex: Int,
    selectedColor: CdgColor,
    palette: List<CdgColor>,
    sliderTag: String,
    swatchTagPrefix: String,
    onGrayscaleSlide: (Int) -> Unit,
    onSelectPaletteIndex: (Int) -> Unit
) {
    val lumaLevel = ((selectedColor.r4 + selectedColor.g4 + selectedColor.b4) / 3f).coerceIn(0f, 15f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(StudioObsidian)
            .border(1.dp, StudioBorder, RoundedCornerShape(8.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = Color.White)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(Color(selectedColor.toArgb()))
                        .border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape)
                )
                Text(
                    text = selectedColor.toHexRgb(),
                    style = MaterialTheme.typography.labelSmall,
                    color = PhosphorCyan
                )
            }
        }

        // Black -> White smooth shade slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Black", style = MaterialTheme.typography.labelSmall, color = StudioTextSecondary)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(28.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Brush.horizontalGradient(listOf(Color.Black, Color.Gray, Color.White)))
                        .border(0.5.dp, StudioBorder, RoundedCornerShape(3.dp))
                )
                Slider(
                    value = lumaLevel,
                    onValueChange = { onGrayscaleSlide(it.roundToInt().coerceIn(0, 15)) },
                    valueRange = 0f..15f,
                    steps = 14,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(sliderTag)
                )
            }
            Text("White", style = MaterialTheme.typography.labelSmall, color = Color.White)
        }

        // Full 16-color CD+G palette swatches
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            palette.take(16).forEachIndexed { idx, cdgColor ->
                val isSelected = idx == selectedIndex
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(cdgColor.toArgb()))
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) PhosphorCyan else StudioBorder,
                            shape = CircleShape
                        )
                        .clickable { onSelectPaletteIndex(idx) }
                        .testTag("${swatchTagPrefix}_$idx")
                )
            }
        }
    }
}
