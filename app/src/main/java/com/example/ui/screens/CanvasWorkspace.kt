package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.dp
import com.example.cdg.CdgColor
import com.example.project.CdgProject
import com.example.project.GraphicTransition
import com.example.project.StudioFontOption
import com.example.tools.CanvasDrawTool
import com.example.ui.theme.PhosphorCyan
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.VuAmber
import kotlin.math.roundToInt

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
    onUpdatePaletteColor: (Int, CdgColor) -> Unit,
    onAddPaletteFadeOrCycle: (fadeMs: Int, cycleSteps: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var showFontMenu by remember { mutableStateOf(false) }
    var selectedTransition by remember { mutableStateOf(GraphicTransition.NONE) }
    var showTransitionMenu by remember { mutableStateOf(false) }
    var fadeMs by remember { mutableIntStateOf(600) }
    var cycleSteps by remember { mutableIntStateOf(6) }

    val selectedColor = project.palette.getOrElse(activeColorIndex) { CdgColor.BLACK }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Drawing Tool Strip
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Canvas Tools (Tap/Drag Monitor Above)", style = MaterialTheme.typography.titleSmall)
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

                // Commit / Discard layer bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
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
                    Spacer(Modifier.weight(1f))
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
