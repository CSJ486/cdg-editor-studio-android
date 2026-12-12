package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.components.CdgMonitor
import com.example.ui.theme.PhosphorCyan
import com.example.ui.theme.StudioConsole
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.VuAmber
import kotlin.math.roundToInt

@Composable
fun StageModeScreen(
    title: String,
    artist: String,
    argbPixels: IntArray,
    frameRevision: Int,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    keySemitones: Int,
    tempoPercent: Int,
    crtScanlines: Boolean,
    onTogglePlay: () -> Unit,
    onSeekMs: (Long) -> Unit,
    onKeyChange: (Int) -> Unit,
    onTempoChange: (Int) -> Unit,
    onToggleCrt: () -> Unit,
    onExitStageMode: () -> Unit
) {
    BackHandler(onBack = onExitStageMode)

    Surface(
        color = StudioObsidian,
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("STAGE MODE • $title", style = MaterialTheme.typography.titleLarge, color = PhosphorCyan)
                    if (artist.isNotBlank()) {
                        Text(artist, style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = crtScanlines,
                        onClick = onToggleCrt,
                        leadingIcon = { Icon(Icons.Default.Tv, null) },
                        label = { Text("CRT") },
                        modifier = Modifier.testTag("stage_crt_toggle")
                    )
                    IconButton(onClick = onExitStageMode, modifier = Modifier.testTag("exit_stage_button")) {
                        Icon(Icons.Default.Close, contentDescription = "Exit Stage Mode")
                    }
                }
            }

            // Fullscreen Karaoke Display
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                CdgMonitor(
                    argbPixels = argbPixels,
                    frameRevision = frameRevision,
                    showCrtScanlines = crtScanlines
                )
            }

            // Stage Controls: Transport + Key (-6..+6) + Tempo (50..150%)
            Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(onClick = onTogglePlay, modifier = Modifier.testTag("stage_play_button")) {
                            Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null)
                            Spacer(Modifier.width(4.dp))
                            Text(if (isPlaying) "Pause" else "Sing")
                        }
                        Slider(
                            value = if (durationMs > 0) positionMs.toFloat() / durationMs else 0f,
                            onValueChange = { onSeekMs((it * durationMs).toLong()) },
                            modifier = Modifier.weight(1f)
                        )
                        Text(formatMsShort(positionMs), style = MaterialTheme.typography.labelMedium, color = PhosphorCyan)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Key: ${if (keySemitones > 0) "+$keySemitones" else "$keySemitones"} st",
                                style = MaterialTheme.typography.labelMedium,
                                color = VuAmber
                            )
                            Slider(
                                value = keySemitones.toFloat(),
                                onValueChange = { onKeyChange(it.roundToInt().coerceIn(-6, 6)) },
                                valueRange = -6f..6f,
                                steps = 11,
                                modifier = Modifier.testTag("stage_key_slider")
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Tempo: $tempoPercent%",
                                style = MaterialTheme.typography.labelMedium,
                                color = PhosphorCyan
                            )
                            Slider(
                                value = tempoPercent.toFloat(),
                                onValueChange = { onTempoChange((it / 5f).roundToInt() * 5) },
                                valueRange = 50f..150f,
                                modifier = Modifier.testTag("stage_tempo_slider")
                            )
                        }
                    }
                }
            }
        }
    }
}
