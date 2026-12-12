package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Healing
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MicExternalOn
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.cdg.CdgConstants
import com.example.cdg.CdgPacket
import com.example.project.GraphicTransition
import com.example.project.PacketBudgetReport
import com.example.tools.BatchPairItem
import com.example.tools.BatchProgress
import com.example.tools.DitherMode
import com.example.tools.DoctorIssueSeverity
import com.example.tools.DoctorReport
import com.example.tools.PhotoCropMode
import com.example.tools.QuantizedPhotoPreview
import com.example.ui.components.CdgMonitor
import com.example.ui.theme.ClipCrimson
import com.example.ui.theme.DuetMagenta
import com.example.ui.theme.PhosphorCyan
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.VuAmber
import kotlin.math.roundToLong

enum class StudioToolSection(val label: String) {
    BUDGET("Budget"),
    PHOTO("Photo->CDG"),
    SNAP("Smart Snap"),
    DOCTOR("Doctor"),
    INSPECTOR("Packets"),
    BATCH("Batch")
}

@Composable
fun ToolsWorkspace(
    packets: List<CdgPacket>,
    currentPacketIndex: Int,
    budgetReport: PacketBudgetReport?,
    doctorReport: DoctorReport?,
    onsetCount: Int,
    photoPreview: QuantizedPhotoPreview?,
    photoCropMode: PhotoCropMode,
    photoDitherMode: DitherMode,
    photoTransition: GraphicTransition,
    batchFolderPairs: List<BatchPairItem>,
    batchProgress: BatchProgress?,
    onLaunchStageMode: () -> Unit,
    onPickPhotoUri: (android.net.Uri) -> Unit,
    onPhotoOptionsChange: (PhotoCropMode, DitherMode, GraphicTransition) -> Unit,
    onApplyPhotoToTimeline: () -> Unit,
    onRunSmartSnap: (Long) -> Unit,
    onRunDoctorScan: () -> Unit,
    onDoctorRepair: () -> Unit,
    onShiftSyncMs: (Long) -> Unit,
    onSelectPacketIndex: (Int) -> Unit,
    onSavePacketEdit: (Int, CdgPacket) -> Unit,
    onPickBatchFolder: () -> Unit,
    onRunBatch: (exportZip: Boolean) -> Unit,
    onCancelBatch: () -> Unit,
    modifier: Modifier = Modifier
) {
    var section by remember { mutableStateOf(StudioToolSection.BUDGET) }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri?.let { onPickPhotoUri(it) }
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Stage Mode prominent card + Tool selector strip
        Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Studio Diagnostics & Utilities", style = MaterialTheme.typography.titleSmall)
                    Button(onClick = onLaunchStageMode, modifier = Modifier.testTag("launch_stage_mode_button")) {
                        Icon(Icons.Default.MicExternalOn, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Stage Mode")
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StudioToolSection.entries.forEach { s ->
                        FilterChip(
                            selected = section == s,
                            onClick = { section = s },
                            label = { Text(s.label) },
                            modifier = Modifier.testTag("tool_tab_${s.name.lowercase()}")
                        )
                    }
                }
            }
        }

        when (section) {
            StudioToolSection.BUDGET -> BudgetSection(budgetReport)
            StudioToolSection.PHOTO -> PhotoSection(
                preview = photoPreview,
                cropMode = photoCropMode,
                ditherMode = photoDitherMode,
                transition = photoTransition,
                onPickPhoto = {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onOptionsChange = onPhotoOptionsChange,
                onApply = onApplyPhotoToTimeline
            )
            StudioToolSection.SNAP -> SmartSnapSection(
                onsetCount = onsetCount,
                onRunSnap = onRunSmartSnap
            )
            StudioToolSection.DOCTOR -> DoctorSection(
                report = doctorReport,
                onScan = onRunDoctorScan,
                onRepair = onDoctorRepair,
                onShiftMs = onShiftSyncMs
            )
            StudioToolSection.INSPECTOR -> PacketInspectorSection(
                packets = packets,
                currentPacketIndex = currentPacketIndex,
                onSelectPacket = onSelectPacketIndex,
                onSavePacket = onSavePacketEdit
            )
            StudioToolSection.BATCH -> BatchMakerSection(
                pairs = batchFolderPairs,
                progress = batchProgress,
                onPickFolder = onPickBatchFolder,
                onRunBatch = onRunBatch,
                onCancelBatch = onCancelBatch
            )
        }
    }
}

@Composable
private fun BudgetSection(report: PacketBudgetReport?) {
    Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Speed, null, tint = PhosphorCyan)
                Text("Packet Budget Meter (300 pkt/s limit)", style = MaterialTheme.typography.titleSmall)
            }
            if (report != null) {
                Text(
                    "Used: ${report.usedGraphicsPackets} / ${report.totalPackets} pkts • Peak: ${report.peakPacketsPerSecond}/s",
                    style = MaterialTheme.typography.labelMedium,
                    color = PhosphorCyan
                )
                // Heat map bar across seconds
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .background(StudioObsidian)
                        .border(1.dp, StudioBorder)
                ) {
                    val counts = report.perSecondCounts
                    if (counts.isNotEmpty()) {
                        val w = size.width / counts.size
                        counts.forEachIndexed { idx, c ->
                            val ratio = (c / 300f).coerceIn(0f, 1f)
                            val col = when {
                                c >= 295 -> ClipCrimson
                                c >= 210 -> VuAmber
                                c > 0 -> SignalEmerald
                                else -> StudioBorder.copy(alpha = 0.25f)
                            }
                            drawRect(
                                color = col,
                                topLeft = Offset(idx * w, size.height * (1f - ratio)),
                                size = Size((w - 1f).coerceAtLeast(2f), (size.height * ratio).coerceAtLeast(2f))
                            )
                        }
                    }
                }
                if (report.lateWarnings.isEmpty() && report.overflowSeconds.isEmpty()) {
                    Text(
                        "Auto-scheduler healthy: all lyrics & graphics pre-drawn on budget.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SignalEmerald
                    )
                } else {
                    report.lateWarnings.take(6).forEach { w ->
                        Text(
                            "⚠ ${w.label} (target ${formatMsShort(w.targetTimeMs)} -> ${formatMsShort(w.actualTimeMs)})",
                            style = MaterialTheme.typography.bodySmall,
                            color = VuAmber
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoSection(
    preview: QuantizedPhotoPreview?,
    cropMode: PhotoCropMode,
    ditherMode: DitherMode,
    transition: GraphicTransition,
    onPickPhoto: () -> Unit,
    onOptionsChange: (PhotoCropMode, DitherMode, GraphicTransition) -> Unit,
    onApply: () -> Unit
) {
    var showTransMenu by remember { mutableStateOf(false) }

    Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Image, null, tint = VuAmber)
                    Text("Photo to CD+G", style = MaterialTheme.typography.titleSmall)
                }
                FilledTonalButton(onClick = onPickPhoto, modifier = Modifier.testTag("pick_photo_button")) {
                    Text("Choose Photo")
                }
            }

            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PhotoCropMode.entries.forEach { m ->
                    FilterChip(
                        selected = cropMode == m,
                        onClick = { onOptionsChange(m, ditherMode, transition) },
                        label = { Text(m.label) }
                    )
                }
            }

            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DitherMode.entries.forEach { d ->
                    FilterChip(
                        selected = ditherMode == d,
                        onClick = { onOptionsChange(cropMode, d, transition) },
                        label = { Text(d.label) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    OutlinedButton(onClick = { showTransMenu = true }) {
                        Text("Transition: ${transition.label}")
                    }
                    DropdownMenu(expanded = showTransMenu, onDismissRequest = { showTransMenu = false }) {
                        GraphicTransition.entries.forEach { t ->
                            DropdownMenuItem(
                                text = { Text(t.label) },
                                onClick = {
                                    onOptionsChange(cropMode, ditherMode, t)
                                    showTransMenu = false
                                }
                            )
                        }
                    }
                }
                if (preview != null) {
                    Text(
                        "~${preview.estimatedPackets} pkts (${"%.2f".format(preview.estimatedDrawSeconds)}s draw)",
                        style = MaterialTheme.typography.labelMedium,
                        color = PhosphorCyan
                    )
                }
            }

            if (preview != null) {
                Box(modifier = Modifier.fillMaxWidth().height(144.dp), contentAlignment = Alignment.Center) {
                    CdgMonitor(argbPixels = preview.previewArgb, frameRevision = preview.hashCode())
                }
                Button(
                    onClick = onApply,
                    modifier = Modifier.fillMaxWidth().testTag("apply_photo_button")
                ) {
                    Text("Insert Photo at Playhead (${"%.2f".format(preview.estimatedDrawSeconds)}s)")
                }
            }
        }
    }
}

@Composable
private fun SmartSnapSection(onsetCount: Int, onRunSnap: (Long) -> Unit) {
    var windowMs by remember { mutableLongStateOf(180L) }
    Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.GraphicEq, null, tint = SignalEmerald)
                Text("Smart Snap (Audio Onset Alignment)", style = MaterialTheme.typography.titleSmall)
            }
            Text("Detected $onsetCount audio beat/note onsets in waveform.", style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
            Text("Snap tolerance: ±$windowMs ms", style = MaterialTheme.typography.labelMedium, color = PhosphorCyan)
            Slider(
                value = windowMs.toFloat(),
                onValueChange = { windowMs = (it / 20f).roundToLong() * 20L },
                valueRange = 60f..360f
            )
            Button(
                onClick = { onRunSnap(windowMs) },
                enabled = onsetCount > 0,
                modifier = Modifier.fillMaxWidth().testTag("run_smart_snap_button")
            ) {
                Icon(Icons.Default.AutoFixHigh, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Snap Syllables to Nearest Onsets")
            }
        }
    }
}

@Composable
private fun DoctorSection(
    report: DoctorReport?,
    onScan: () -> Unit,
    onRepair: () -> Unit,
    onShiftMs: (Long) -> Unit
) {
    Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Healing, null, tint = DuetMagenta)
                    Text("CD+G Doctor", style = MaterialTheme.typography.titleSmall)
                }
                FilledTonalButton(onClick = onScan, modifier = Modifier.testTag("doctor_scan_button")) {
                    Text("Scan")
                }
            }

            if (report != null) {
                if (report.isHealthy) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.CheckCircle, null, tint = SignalEmerald)
                        Text("All checks passed! Stream & audio length match.", color = SignalEmerald, style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    report.issues.forEach { issue ->
                        val col = when (issue.severity) {
                            DoctorIssueSeverity.ERROR -> ClipCrimson
                            DoctorIssueSeverity.WARNING -> VuAmber
                            DoctorIssueSeverity.INFO -> PhosphorCyan
                        }
                        Surface(color = col.copy(alpha = 0.14f), shape = MaterialTheme.shapes.small) {
                            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                                Text(issue.title, style = MaterialTheme.typography.labelLarge, color = col)
                                Text(issue.detail, style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
                            }
                        }
                    }
                    Button(
                        onClick = onRepair,
                        modifier = Modifier.fillMaxWidth().testTag("doctor_repair_button")
                    ) {
                        Text("One-Tap Repair Stream")
                    }
                }
            }

            Text("Global Sync Shift (ms)", style = MaterialTheme.typography.labelMedium, color = PhosphorCyan)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(-250L to "-250ms", -50L to "-50ms", 50L to "+50ms", 250L to "+250ms").forEach { (ms, lbl) ->
                    OutlinedButton(
                        onClick = { onShiftMs(ms) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(lbl, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun PacketInspectorSection(
    packets: List<CdgPacket>,
    currentPacketIndex: Int,
    onSelectPacket: (Int) -> Unit,
    onSavePacket: (Int, CdgPacket) -> Unit
) {
    val safeIdx = currentPacketIndex.coerceIn(0, (packets.size - 1).coerceAtLeast(0))
    val pkt = packets.getOrNull(safeIdx)
    var hexInput by remember(safeIdx, pkt) {
        mutableStateOf(
            pkt?.rawBytesCopy()?.joinToString(" ") { "%02X".format(it) } ?: ""
        )
    }
    var hexError by remember { mutableStateOf<String?>(null) }

    Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Terminal, null, tint = PhosphorCyan)
                    Text("Packet Inspector (#$safeIdx)", style = MaterialTheme.typography.titleSmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = { onSelectPacket((safeIdx - 1).coerceAtLeast(0)) }) { Text("-1") }
                    OutlinedButton(onClick = { onSelectPacket((safeIdx + 1).coerceAtMost((packets.size - 1).coerceAtLeast(0))) }) { Text("+1") }
                }
            }

            if (pkt != null) {
                val decodedSummary = buildString {
                    append("Cmd: 0x%02X (masked 0x%02X)".format(pkt.commandRaw, pkt.command))
                    append(" • Instr: ${pkt.instruction} (${CdgConstants.instructionName(pkt.instruction)})")
                    if (pkt.isGraphicsPacket && (pkt.instruction == 6 || pkt.instruction == 38)) {
                        append("\nC0=${pkt.dataByte(0) and 0x0F}, C1=${pkt.dataByte(1) and 0x0F}, Row=${pkt.dataByte(2) and 0x1F}, Col=${pkt.dataByte(3) and 0x3F}")
                    } else if (pkt.isGraphicsPacket && (pkt.instruction == 1 || pkt.instruction == 2 || pkt.instruction == 28)) {
                        append("\nColor=${pkt.dataByte(0) and 0x0F}, Repeat=${pkt.dataByte(1) and 0x0F}")
                    }
                }
                Surface(color = StudioObsidian, shape = MaterialTheme.shapes.small) {
                    Text(decodedSummary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.fillMaxWidth().padding(8.dp))
                }

                OutlinedTextField(
                    value = hexInput,
                    onValueChange = { hexInput = it; hexError = null },
                    label = { Text("24-byte Hex (48 hex chars)") },
                    textStyle = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.fillMaxWidth().testTag("packet_hex_input")
                )
                hexError?.let { Text(it, color = ClipCrimson, style = MaterialTheme.typography.bodySmall) }

                Button(
                    onClick = {
                        val cleaned = hexInput.replace(Regex("""\s+"""), "")
                        if (cleaned.length != 48 || !cleaned.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                            hexError = "Enter exactly 24 bytes (48 hex characters)"
                        } else {
                            val bytes = ByteArray(24) { i ->
                                cleaned.substring(i * 2, i * 2 + 2).toInt(16).toByte()
                            }
                            onSavePacket(safeIdx, CdgPacket.fromRaw(bytes))
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("save_packet_hex_button")
                ) {
                    Text("Apply Packet Edit")
                }
            }
        }
    }
}

@Composable
private fun BatchMakerSection(
    pairs: List<BatchPairItem>,
    progress: BatchProgress?,
    onPickFolder: () -> Unit,
    onRunBatch: (Boolean) -> Unit,
    onCancelBatch: () -> Unit
) {
    var exportZip by remember { mutableStateOf(false) }

    Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.FolderCopy, null, tint = VuAmber)
                    Text("Batch Maker", style = MaterialTheme.typography.titleSmall)
                }
                FilledTonalButton(onClick = onPickFolder, modifier = Modifier.testTag("batch_pick_folder_button")) {
                    Text("Choose Folder")
                }
            }

            Text(
                "Pairs audio + lyric files with matching base names using current Lyric Studio template.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioTextSecondary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Package as MP3+G .zip", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = exportZip, onCheckedChange = { exportZip = it })
            }

            if (pairs.isNotEmpty()) {
                Text("Found ${pairs.size} matched pairs:", style = MaterialTheme.typography.labelMedium, color = SignalEmerald)
                pairs.take(6).forEach { p ->
                    Text("• ${p.baseName} (${p.audioFile.name} + ${p.lyricsFile.name})", style = MaterialTheme.typography.bodySmall)
                }
                if (progress?.isRunning == true) {
                    LinearProgressIndicator(
                        progress = { progress.completed.toFloat() / progress.total.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Processing ${progress.currentName} (${progress.completed}/${progress.total})", style = MaterialTheme.typography.labelSmall)
                    OutlinedButton(onClick = onCancelBatch, modifier = Modifier.fillMaxWidth()) {
                        Text("Cancel Batch")
                    }
                } else {
                    Button(
                        onClick = { onRunBatch(exportZip) },
                        modifier = Modifier.fillMaxWidth().testTag("run_batch_button")
                    ) {
                        Text("Generate ${pairs.size} Files")
                    }
                }
            }

            if (progress != null && !progress.isRunning) {
                Text(
                    "Created ${progress.createdFiles.size} files (${progress.errors.size} errors)",
                    style = MaterialTheme.typography.labelMedium,
                    color = PhosphorCyan
                )
            }
        }
    }
}
