package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.lyrics.LyricImportResult
import com.example.lyrics.TextEncodingOption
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

data class LyricsImportSession(
    val rawBytes: ByteArray,
    val fileName: String?,
    val selectedEncoding: TextEncodingOption,
    val offsetMs: Long,
    val preview: LyricImportResult
)

@Composable
fun LyricsImportPreviewDialog(
    session: LyricsImportSession,
    onChangeEncoding: (TextEncodingOption) -> Unit,
    onChangeOffset: (Long) -> Unit,
    onConfirmReplace: () -> Unit,
    onConfirmAppend: () -> Unit,
    onDismiss: () -> Unit
) {
    var showEncodingMenu by remember { mutableStateOf(false) }
    var showBadLines by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Lyrics Import Preview", style = MaterialTheme.typography.titleLarge)
                Text(
                    "${session.preview.format.displayName} • ${session.preview.detectedEncoding.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = PhosphorCyan
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (session.preview.metadata.title.isNotBlank() || session.preview.metadata.artist.isNotBlank()) {
                    Surface(color = StudioPanel, shape = MaterialTheme.shapes.small) {
                        Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                            if (session.preview.metadata.title.isNotBlank()) {
                                Text("Title: ${session.preview.metadata.title}", style = MaterialTheme.typography.titleSmall)
                            }
                            if (session.preview.metadata.artist.isNotBlank()) {
                                Text("Artist: ${session.preview.metadata.artist}", style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
                            }
                        }
                    }
                }

                // Encoding selector with live re-decode preview
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Encoding:", style = MaterialTheme.typography.labelMedium)
                    Box {
                        OutlinedButton(onClick = { showEncodingMenu = true }, modifier = Modifier.testTag("encoding_picker_button")) {
                            Text(session.selectedEncoding.label)
                        }
                        DropdownMenu(expanded = showEncodingMenu, onDismissRequest = { showEncodingMenu = false }) {
                            TextEncodingOption.entries.forEach { enc ->
                                DropdownMenuItem(
                                    text = { Text(enc.label) },
                                    onClick = {
                                        onChangeEncoding(enc)
                                        showEncodingMenu = false
                                    }
                                )
                            }
                        }
                    }
                }

                // Offset slider
                Column {
                    Text("Shift Offset: ${session.offsetMs} ms (positive = earlier)", style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = session.offsetMs.toFloat(),
                        onValueChange = { onChangeOffset((it / 50f).roundToLong() * 50L) },
                        valueRange = -5000f..5000f,
                        modifier = Modifier.testTag("import_offset_slider")
                    )
                }

                // Bad lines warning
                if (session.preview.badLines.isNotEmpty()) {
                    Surface(color = ClipCrimson.copy(alpha = 0.16f), shape = MaterialTheme.shapes.small) {
                        Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "${session.preview.badLines.size} bad/skipped lines",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ClipCrimson
                                )
                                TextButton(onClick = { showBadLines = !showBadLines }) {
                                    Text(if (showBadLines) "Hide" else "Details")
                                }
                            }
                            if (showBadLines) {
                                session.preview.badLines.take(8).forEach { bad ->
                                    Text(
                                        "L${bad.lineNumber}: ${bad.reason} (${bad.rawText.take(32)})",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = StudioTextSecondary
                                    )
                                }
                            }
                        }
                    }
                }

                Text(
                    "Parsed Lines (${session.preview.lines.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = SignalEmerald
                )

                Surface(
                    color = StudioObsidian,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .border(1.dp, StudioBorder, MaterialTheme.shapes.small)
                ) {
                    LazyColumn(modifier = Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(session.preview.lines) { line ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val timeTag = if (line.isTimed) formatMsShort(line.startMs) else "--:--"
                                Text(timeTag, style = MaterialTheme.typography.labelSmall, color = PhosphorCyan)
                                if (line.hasEstimatedTiming) {
                                    Text("EST", style = MaterialTheme.typography.labelSmall, color = VuAmber)
                                }
                                Text(
                                    text = if (line.isClearLine) "<CLEAR LYRICS>" else "${line.voice.lrcPrefix}${line.text}",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (line.isClearLine) DuetMagenta else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onConfirmAppend, modifier = Modifier.testTag("import_append_button")) {
                    Text("Append")
                }
                Button(onClick = onConfirmReplace, modifier = Modifier.testTag("import_replace_button")) {
                    Text("Replace")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

fun formatMsShort(ms: Long): String {
    val c = ms.coerceAtLeast(0L)
    val min = c / 60000L
    val sec = (c % 60000L) / 1000L
    val cs = (c % 1000L) / 10L
    return "%02d:%02d.%02d".format(min, sec, cs)
}
