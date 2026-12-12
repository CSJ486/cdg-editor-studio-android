package com.example.ui.screens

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Button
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cdg.CdgColor
import com.example.project.CdgProject
import com.example.project.GraphicTransition
import com.example.project.ScreenBackgroundPreset
import com.example.project.StudioFontOption
import com.example.tools.CanvasDrawTool
import com.example.ui.theme.ClipCrimson
import com.example.ui.theme.PhosphorCyan
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.VuAmber
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CanvasWorkspace(
    project: CdgProject,
    activeTool: CanvasDrawTool,
    activeColorIndex: Int,
    brushSize: Int,
    showTileGrid: Boolean,
    showSafeArea: Boolean,
    canvasTextInput: String,
    canvasFont: StudioFontOption,
    canvasFontSize: Int,
    hasActiveCanvasDraft: Boolean,
    isPlaying: Boolean,
    scanSpeed: Float,
    isCustomScanSpeed: Boolean,
    customScanSpeedText: String,
    onSelectTool: (CanvasDrawTool) -> Unit,
    onSelectColor: (Int) -> Unit,
    onBrushSizeChange: (Int) -> Unit,
    onToggleTileGrid: () -> Unit,
    onToggleSafeArea: () -> Unit,
    onCanvasTextChange: (String) -> Unit,
    onCanvasFontChange: (StudioFontOption) -> Unit,
    onCanvasFontSizeChange: (Int) -> Unit,
    onCommitCanvasLayer: (GraphicTransition) -> Unit,
    onDiscardCanvasDraft: () -> Unit,
    onFillSafeArea: () -> Unit,
    onStampRetroFrame: () -> Unit,
    onFlipHorizontal: () -> Unit,
    onFlipVertical: () -> Unit,
    onInvertColors: () -> Unit,
    onDeleteGraphicLayer: (String) -> Unit,
    onSeekMs: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onScanStep: (Int) -> Unit,
    onSelectScanSpeed: (Float, Boolean) -> Unit,
    onCustomScanSpeedTextChange: (String) -> Unit,
    onSelectScreenBackground: (ScreenBackgroundPreset) -> Unit,
    onUpdatePaletteColor: (Int, CdgColor) -> Unit,
    onAddPaletteFadeOrCycle: (fadeMs: Int, cycleSteps: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var showFontMenu by remember { mutableStateOf(false) }
    var selectedTransition by remember { mutableStateOf(GraphicTransition.NONE) }
    var showTransitionMenu by remember { mutableStateOf(false) }
    val fadeMs by remember { mutableIntStateOf(600) }
    val cycleSteps by remember { mutableIntStateOf(6) }

    val selectedColor = project.palette.getOrElse(activeColorIndex) { CdgColor.BLACK }
    val speedPresets = listOf(
        0.5f to "0.5x",
        1.0f to "1x",
        2.0f to "2x",
        4.0f to "4x",
        8.0f to "8x"
    )
    val speedLabel = if (scanSpeed % 1f == 0f) {
        "${scanSpeed.toInt()}x"
    } else {
        "${String.format(Locale.US, "%.2f", scanSpeed).trimEnd('0').trimEnd('.')}x"
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Dedicated Preview Scan Speed Card inside Canvas Tab
        Surface(
            color = StudioPanel,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.testTag("canvas_scan_speed_card")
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
                        Icon(Icons.Default.Speed, contentDescription = null, tint = PhosphorCyan, modifier = Modifier.size(18.dp))
                        Text("Preview Scan Speed", style = MaterialTheme.typography.titleSmall)
                    }
                    Text(
                        text = if (scanSpeed <= 2.01f) "$speedLabel • Audio Sync" else "$speedLabel • Fast Visual Scan",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (abs(scanSpeed - 1f) > 0.01f) VuAmber else SignalEmerald,
                        modifier = Modifier.testTag("canvas_scan_speed_badge")
                    )
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    speedPresets.forEach { (spd, label) ->
                        val tag = "canvas_scan_speed_${label.replace('.', '_')}"
                        FilterChip(
                            selected = !isCustomScanSpeed && abs(scanSpeed - spd) < 0.01f,
                            onClick = { onSelectScanSpeed(spd, false) },
                            label = { Text(label) },
                            modifier = Modifier.testTag(tag)
                        )
                    }
                    FilterChip(
                        selected = isCustomScanSpeed,
                        onClick = { onSelectScanSpeed(scanSpeed, true) },
                        label = { Text("Custom") },
                        modifier = Modifier.testTag("canvas_scan_speed_custom")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Slider(
                        value = scanSpeed.coerceIn(0.25f, 20f),
                        onValueChange = { raw ->
                            val snapped = (raw * 4f).roundToInt() / 4f
                            onSelectScanSpeed(snapped, true)
                            onCustomScanSpeedTextChange(
                                if (snapped % 1f == 0f) snapped.toInt().toString()
                                else String.format(Locale.US, "%.2f", snapped).trimEnd('0').trimEnd('.')
                            )
                        },
                        valueRange = 0.25f..20f,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("canvas_scan_speed_slider")
                    )
                    OutlinedTextField(
                        value = customScanSpeedText,
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() || it == '.' || it == ',' }
                            onCustomScanSpeedTextChange(filtered)
                        },
                        label = { Text("Speed x") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .width(86.dp)
                            .testTag("canvas_scan_speed_input")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { onScanStep(-1) },
                        modifier = Modifier.weight(1f).testTag("canvas_scan_back_button")
                    ) {
                        Icon(Icons.Default.FastRewind, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("-$speedLabel")
                    }
                    FilledTonalButton(
                        onClick = onTogglePlay,
                        modifier = Modifier.weight(1.2f).testTag("canvas_scan_play_button")
                    ) {
                        Icon(
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (isPlaying) "Pause" else "Scan Play")
                    }
                    OutlinedButton(
                        onClick = { onScanStep(1) },
                        modifier = Modifier.weight(1f).testTag("canvas_scan_fwd_button")
                    ) {
                        Text("+$speedLabel")
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.FastForward, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        // Drawing Tool Strip
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Canvas Tools (Tap/Drag Monitor)", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = showTileGrid,
                            onClick = onToggleTileGrid,
                            leadingIcon = { Icon(Icons.Default.GridOn, null, modifier = Modifier.size(16.dp)) },
                            label = { Text("Grid") },
                            modifier = Modifier.testTag("toggle_tile_grid")
                        )
                        FilterChip(
                            selected = showSafeArea,
                            onClick = onToggleSafeArea,
                            label = { Text("Safe") },
                            modifier = Modifier.testTag("toggle_safe_area")
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CanvasDrawTool.entries.forEach { tool ->
                        val icon = when (tool) {
                            CanvasDrawTool.PENCIL -> Icons.Default.Brush
                            CanvasDrawTool.LINE -> Icons.Default.HorizontalRule
                            CanvasDrawTool.RECT_OUTLINE, CanvasDrawTool.RECT_FILL -> Icons.Default.CropSquare
                            CanvasDrawTool.OVAL_OUTLINE, CanvasDrawTool.OVAL_FILL -> Icons.Default.Circle
                            CanvasDrawTool.FLOOD_FILL -> Icons.Default.FormatColorFill
                            CanvasDrawTool.TEXT -> Icons.Default.TextFields
                        }
                        FilterChip(
                            selected = activeTool == tool,
                            onClick = { onSelectTool(tool) },
                            leadingIcon = { Icon(icon, null, modifier = Modifier.size(16.dp)) },
                            label = { Text(tool.label) },
                            modifier = Modifier.testTag("canvas_tool_${tool.name.lowercase()}")
                        )
                    }
                }

                // Brush size slider
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Size: ${brushSize}px", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(72.dp))
                    Slider(
                        value = brushSize.toFloat(),
                        onValueChange = { onBrushSizeChange(it.roundToInt().coerceIn(1, 5)) },
                        valueRange = 1f..5f,
                        steps = 3,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (activeTool == CanvasDrawTool.TEXT) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = canvasTextInput,
                            onValueChange = onCanvasTextChange,
                            label = { Text("Stamp Text (No AA)") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("canvas_text_input")
                        )
                        Box {
                            OutlinedButton(onClick = { showFontMenu = true }) {
                                Text(canvasFont.displayName.take(10))
                            }
                            DropdownMenu(expanded = showFontMenu, onDismissRequest = { showFontMenu = false }) {
                                StudioFontOption.entries.forEach { f ->
                                    DropdownMenuItem(
                                        text = { Text(f.displayName) },
                                        onClick = {
                                            onCanvasFontChange(f)
                                            showFontMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Font: ${canvasFontSize}px", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(76.dp))
                        Slider(
                            value = canvasFontSize.toFloat(),
                            onValueChange = { onCanvasFontSizeChange(it.roundToInt().coerceIn(8, 32)) },
                            valueRange = 8f..32f,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Quick Pixel Actions
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    OutlinedButton(
                        onClick = onFillSafeArea,
                        modifier = Modifier.testTag("canvas_action_fill_bg")
                    ) {
                        Text("Fill BG")
                    }
                    OutlinedButton(
                        onClick = onStampRetroFrame,
                        modifier = Modifier.testTag("canvas_action_retro_frame")
                    ) {
                        Text("Retro Frame")
                    }
                    OutlinedButton(
                        onClick = onFlipHorizontal,
                        modifier = Modifier.testTag("canvas_action_flip_h")
                    ) {
                        Text("Flip H")
                    }
                    OutlinedButton(
                        onClick = onFlipVertical,
                        modifier = Modifier.testTag("canvas_action_flip_v")
                    ) {
                        Text("Flip V")
                    }
                    OutlinedButton(
                        onClick = onInvertColors,
                        modifier = Modifier.testTag("canvas_action_invert")
                    ) {
                        Text("Invert")
                    }
                }

                // Commit / Discard layer bar
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box {
                        OutlinedButton(onClick = { showTransitionMenu = true }) {
                            Text("Transition: ${selectedTransition.label}")
                        }
                        DropdownMenu(expanded = showTransitionMenu, onDismissRequest = { showTransitionMenu = false }) {
                            GraphicTransition.entries.forEach { t ->
                                DropdownMenuItem(
                                    text = { Text(t.label) },
                                    onClick = {
                                        selectedTransition = t
                                        showTransitionMenu = false
                                    }
                                )
                            }
                        }
                    }
                    if (hasActiveCanvasDraft) {
                        OutlinedButton(onClick = onDiscardCanvasDraft) {
                            Text("Clear Draft")
                        }
                    }
                    Button(
                        onClick = { onCommitCanvasLayer(selectedTransition) },
                        modifier = Modifier.testTag("commit_canvas_layer_button")
                    ) {
                        Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add to Timeline")
                    }
                }
            }
        }

        // 16-Color Palette Editor + Fades & Cycling
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Palette, null, tint = VuAmber, modifier = Modifier.size(18.dp))
                        Text("16-Color 12-Bit Palette", style = MaterialTheme.typography.titleSmall)
                    }
                    Text(
                        text = "#$activeColorIndex • ${selectedColor.toHexRgb()}",
                        style = MaterialTheme.typography.labelMedium,
                        color = PhosphorCyan
                    )
                }

                // CD+G Screen Background Presets (Black / Green / Blue / Red Screen)
                val bgColor = project.palette.getOrElse(project.lyricConfig.bgColorIndex) { CdgColor.BLACK }
                val activeBgPreset = ScreenBackgroundPreset.matchOrNull(bgColor)
                Text(
                    text = "CD+G Screen Background",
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
                            modifier = Modifier.testTag("canvas_bg_preset_${preset.name.lowercase()}")
                        )
                    }
                }

                // Two rows of 8 swatches
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (row in 0..1) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            for (col in 0..7) {
                                val idx = row * 8 + col
                                val c = project.palette.getOrElse(idx) { CdgColor.BLACK }
                                val isSel = idx == activeColorIndex
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(Color(c.toArgb()))
                                        .border(
                                            width = if (isSel) 3.dp else 1.dp,
                                            color = if (isSel) PhosphorCyan else StudioBorder,
                                            shape = CircleShape
                                        )
                                        .clickable { onSelectColor(idx) }
                                        .testTag("palette_swatch_$idx"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "$idx",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (c.r4 + c.g4 + c.b4 > 22) Color.Black else Color.White
                                    )
                                }
                            }
                        }
                    }
                }

                // 4-bit RGB sliders for active swatch
                RgbSliderRow("R4", selectedColor.r4, Color(0xFFFF5252)) { r ->
                    onUpdatePaletteColor(activeColorIndex, selectedColor.copy(r4 = r))
                }
                RgbSliderRow("G4", selectedColor.g4, Color(0xFF69F0AE)) { g ->
                    onUpdatePaletteColor(activeColorIndex, selectedColor.copy(g4 = g))
                }
                RgbSliderRow("B4", selectedColor.b4, Color(0xFF40C4FF)) { b ->
                    onUpdatePaletteColor(activeColorIndex, selectedColor.copy(b4 = b))
                }

                // Palette Fade & Color Cycling controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = { onAddPaletteFadeOrCycle(fadeMs, 0) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("add_palette_fade_button")
                    ) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Fade ${fadeMs}ms")
                    }
                    FilledTonalButton(
                        onClick = { onAddPaletteFadeOrCycle(0, cycleSteps) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("add_color_cycle_button")
                    ) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Cycle x$cycleSteps")
                    }
                }
            }
        }

        // Committed Graphic Layers List
        if (project.graphicLayers.isNotEmpty()) {
            Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.Layers, contentDescription = null, tint = SignalEmerald, modifier = Modifier.size(18.dp))
                        Text("Committed Layers (${project.graphicLayers.size})", style = MaterialTheme.typography.titleSmall)
                    }
                    project.graphicLayers.sortedBy { it.timeMs }.forEach { layer ->
                        Surface(
                            color = StudioObsidian,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, StudioBorder, MaterialTheme.shapes.small)
                                .clickable { onSeekMs(layer.timeMs) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = layer.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${formatMsShort(layer.timeMs)} • ${layer.transition.label}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = StudioTextSecondary
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteGraphicLayer(layer.id) },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Delete graphic layer",
                                        tint = ClipCrimson,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RgbSliderRow(label: String, value4: Int, tint: Color, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$label: $value4 (${value4 * 17})", style = MaterialTheme.typography.labelSmall, color = tint, modifier = Modifier.width(68.dp))
        Slider(
            value = value4.toFloat(),
            onValueChange = { onChange(it.roundToInt().coerceIn(0, 15)) },
            valueRange = 0f..15f,
            steps = 14,
            modifier = Modifier.weight(1f)
        )
    }
}
