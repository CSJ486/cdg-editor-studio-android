package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.project.CdgProject
import com.example.project.SourceMode
import com.example.tools.Mp4AspectRatio
import com.example.tools.Mp4FrameRatePreset
import com.example.tools.Mp4ResolutionPreset
import com.example.ui.theme.DuetMagenta
import com.example.ui.theme.PhosphorCyan
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.VuAmber
import java.util.Locale

data class ExportTaskState(
    val isExporting: Boolean = false,
    val progress: Float = 0f,
    val label: String = ""
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportWorkspace(
    project: CdgProject,
    packetCount: Int,
    hasUnsavedEdits: Boolean = false,
    exportState: ExportTaskState,
    mp4Resolution: Mp4ResolutionPreset,
    mp4AspectRatio: Mp4AspectRatio,
    mp4FrameRatePreset: Mp4FrameRatePreset,
    mp4CustomFpsText: String,
    onSelectMp4Resolution: (Mp4ResolutionPreset) -> Unit,
    onSelectMp4AspectRatio: (Mp4AspectRatio) -> Unit,
    onSelectMp4FrameRatePreset: (Mp4FrameRatePreset) -> Unit,
    onChangeMp4CustomFpsText: (String) -> Unit,
    onImportCdg: () -> Unit = {},
    onSaveProjectDraft: () -> Unit = {},
    onExportCdg: () -> Unit,
    onExportZip: () -> Unit,
    onExportPng: () -> Unit,
    onExportLrc: (enhanced: Boolean) -> Unit,
    onExportMp4: () -> Unit,
    onExportBinCue: () -> Unit,
    onCancelExport: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (exportState.isExporting) {
            Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(exportState.label, style = MaterialTheme.typography.titleSmall, color = PhosphorCyan)
                    LinearProgressIndicator(
                        progress = { exportState.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(onClick = onCancelExport, modifier = Modifier.fillMaxWidth().testTag("cancel_export_button")) {
                        Text("Cancel Export")
                    }
                }
            }
        }

        // Import CDG & Editable Project Drafts (Continue Editing)
        Surface(
            color = StudioPanel,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.testTag("export_import_project_card")
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Import CDG & Continue Editing", style = MaterialTheme.typography.titleSmall, color = SignalEmerald)
                Text(
                    when {
                        hasUnsavedEdits ->
                            "Editing not done yet? Save an editable draft (.cdgproj) to resume later, or import a .CDG / .ZIP / .cdgproj to edit."
                        project.sourceMode == SourceMode.IMPORTED_CDG ->
                            "Editing imported .CDG (${project.originalPackets.size} packets). Import another file or save your editable draft."
                        else ->
                            "Import an existing .CDG, MP3+G .ZIP, or .cdgproj draft to edit lyrics, graphics, outline colors, and sync."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hasUnsavedEdits) VuAmber else StudioTextSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = onImportCdg,
                        enabled = !exportState.isExporting,
                        modifier = Modifier.weight(1f).testTag("export_import_cdg_button")
                    ) {
                        Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import CDG")
                    }
                    OutlinedButton(
                        onClick = onSaveProjectDraft,
                        enabled = !exportState.isExporting,
                        modifier = Modifier.weight(1f).testTag("export_save_project_button")
                    ) {
                        Icon(Icons.Default.Save, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save Draft")
                    }
                }
            }
        }

        // Karaoke Binary & Package Exports
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("CD+G & Audio Packages", style = MaterialTheme.typography.titleSmall, color = PhosphorCyan)
                Text(
                    "Stream: $packetCount packets (${project.sourceMode.name})",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onExportCdg,
                        enabled = !exportState.isExporting,
                        modifier = Modifier.weight(1f).testTag("export_cdg_button")
                    ) {
                        Icon(Icons.Default.Save, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(".CDG")
                    }
                    Button(
                        onClick = onExportZip,
                        enabled = !exportState.isExporting,
                        modifier = Modifier.weight(1f).testTag("export_zip_button")
                    ) {
                        Icon(Icons.Default.FolderZip, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("MP3+G .ZIP")
                    }
                }
            }
        }

        // Video & Image Exports
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val effectiveFps = (mp4FrameRatePreset.fpsValue
                    ?: (mp4CustomFpsText.replace(',', '.').toDoubleOrNull() ?: 30.0))
                    .coerceIn(1.0, 120.0)
                val fpsLabel = if (mp4FrameRatePreset == Mp4FrameRatePreset.CUSTOM) {
                    String.format(Locale.US, "%.2f", effectiveFps)
                } else {
                    mp4FrameRatePreset.label
                }

                val outWidth = mp4Resolution.widthFor(mp4AspectRatio)
                val outHeight = mp4Resolution.height

                Text("Video & Frame Export", style = MaterialTheme.typography.titleSmall, color = VuAmber)
                Text(
                    "Output: ${outWidth}×${outHeight} (${mp4Resolution.label} ${mp4AspectRatio.label}) • ${fpsLabel} fps • H.264/AAC",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary,
                    modifier = Modifier.testTag("mp4_output_summary")
                )

                Text("Aspect Ratio", style = MaterialTheme.typography.labelMedium, color = PhosphorCyan)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Mp4AspectRatio.entries.forEach { ratio ->
                        val ratioTag = ratio.label.replace(':', '_')
                        FilterChip(
                            selected = mp4AspectRatio == ratio,
                            onClick = { onSelectMp4AspectRatio(ratio) },
                            enabled = !exportState.isExporting,
                            label = { Text(ratio.label) },
                            modifier = Modifier.testTag("mp4_aspect_$ratioTag")
                        )
                    }
                }

                Text("Resolution", style = MaterialTheme.typography.labelMedium, color = PhosphorCyan)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Mp4ResolutionPreset.entries.forEach { res ->
                        val w = res.widthFor(mp4AspectRatio)
                        FilterChip(
                            selected = mp4Resolution == res,
                            onClick = { onSelectMp4Resolution(res) },
                            enabled = !exportState.isExporting,
                            label = { Text("${res.label} (${w}×${res.height})") },
                            modifier = Modifier.testTag("mp4_res_${res.label.lowercase()}")
                        )
                    }
                }

                Text("Frame Rate (FPS)", style = MaterialTheme.typography.labelMedium, color = PhosphorCyan)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Mp4FrameRatePreset.entries.forEach { preset ->
                        val tagSuffix = preset.label.lowercase().replace('.', '_')
                        FilterChip(
                            selected = mp4FrameRatePreset == preset,
                            onClick = { onSelectMp4FrameRatePreset(preset) },
                            enabled = !exportState.isExporting,
                            label = { Text(if (preset == Mp4FrameRatePreset.CUSTOM) "Custom" else "${preset.label} fps") },
                            modifier = Modifier.testTag("mp4_fps_$tagSuffix")
                        )
                    }
                }

                if (mp4FrameRatePreset == Mp4FrameRatePreset.CUSTOM) {
                    OutlinedTextField(
                        value = mp4CustomFpsText,
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() || it == '.' || it == ',' }
                            onChangeMp4CustomFpsText(filtered)
                        },
                        label = { Text("Custom FPS (1 – 120)") },
                        singleLine = true,
                        enabled = !exportState.isExporting,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth().testTag("mp4_custom_fps_input")
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = onExportMp4,
                        enabled = !exportState.isExporting,
                        modifier = Modifier.weight(1f).testTag("export_mp4_button")
                    ) {
                        Icon(Icons.Default.Movie, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("MP4 ${mp4Resolution.label} (${mp4AspectRatio.label})")
                    }
                    FilledTonalButton(
                        onClick = onExportPng,
                        enabled = !exportState.isExporting,
                        modifier = Modifier.weight(1f).testTag("export_png_button")
                    ) {
                        Icon(Icons.Default.Image, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("PNG Frame")
                    }
                }
            }
        }

        // Lyrics Exports
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Lyrics Export", style = MaterialTheme.typography.titleSmall, color = SignalEmerald)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = { onExportLrc(false) },
                        enabled = !exportState.isExporting,
                        modifier = Modifier.weight(1f).testTag("export_lrc_button")
                    ) {
                        Icon(Icons.Default.Lyrics, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Standard .LRC")
                    }
                    FilledTonalButton(
                        onClick = { onExportLrc(true) },
                        enabled = !exportState.isExporting,
                        modifier = Modifier.weight(1f).testTag("export_enhanced_lrc_button")
                    ) {
                        Icon(Icons.Default.Lyrics, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Enhanced .LRC")
                    }
                }
            }
        }

        // Experimental BIN + CUE
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Experimental Disc Image", style = MaterialTheme.typography.titleSmall, color = DuetMagenta)
                Text(
                    "BIN + CUE (TRACK 01 CDG, 2448 bytes/sector = 2352 PCM 44.1kHz stereo + 96 subcode). Pick an output folder.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary
                )
                OutlinedButton(
                    onClick = onExportBinCue,
                    enabled = !exportState.isExporting,
                    modifier = Modifier.fillMaxWidth().testTag("export_bincue_button")
                ) {
                    Icon(Icons.Default.Album, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Export BIN + CUE to Folder")
                }
            }
        }
    }
}
