package com.example

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Output
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.StudioTab
import com.example.ui.StudioViewModel
import com.example.ui.components.CdgMonitor
import com.example.ui.screens.CanvasWorkspace
import com.example.ui.screens.ExportWorkspace
import com.example.ui.screens.LyricStudioWorkspace
import com.example.ui.screens.LyricsImportPreviewDialog
import com.example.ui.screens.StageModeScreen
import com.example.ui.screens.TimelineWorkspace
import com.example.ui.screens.ToolsWorkspace
import com.example.ui.screens.formatMsShort
import com.example.ui.theme.CdgStudioTheme
import com.example.ui.theme.PhosphorCyan
import com.example.ui.theme.StudioConsole
import com.example.ui.theme.StudioPanel
import com.example.ui.theme.VuAmber

class MainActivity : ComponentActivity() {
    private val viewModel: StudioViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)
        setContent {
            CdgStudioTheme {
                StudioAppRoot(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return
        if (action == Intent.ACTION_VIEW) {
            intent.data?.let { uri -> viewModel.openUri(uri) }
        } else if (action == Intent.ACTION_SEND) {
            val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (streamUri != null) {
                viewModel.openUri(streamUri)
            } else {
                intent.getStringExtra(Intent.EXTRA_TEXT)?.let { sharedTxt ->
                    viewModel.openSharedText(sharedTxt)
                }
            }
        }
    }
}

@Composable
fun StudioAppRoot(viewModel: StudioViewModel) {
    val context = LocalContext.current
    val project by viewModel.project.collectAsStateWithLifecycle()
    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val compiled by viewModel.compiled.collectAsStateWithLifecycle()
    val waveformPeaks by viewModel.waveformPeaks.collectAsStateWithLifecycle()
    val onsetsMs by viewModel.onsetTimestampsMs.collectAsStateWithLifecycle()
    val frameArgb by viewModel.frameArgbState.collectAsStateWithLifecycle()
    val frameRev by viewModel.frameRevision.collectAsStateWithLifecycle()
    val isPlaying by viewModel.playback.isPlaying.collectAsStateWithLifecycle()
    val positionMs by viewModel.playback.positionMs.collectAsStateWithLifecycle()
    val durationMs by viewModel.playback.durationMs.collectAsStateWithLifecycle()
    val packetIndex by viewModel.currentPacketIndex.collectAsStateWithLifecycle()
    val previewScanSpeed by viewModel.previewScanSpeed.collectAsStateWithLifecycle()
    val isCustomScanSpeed by viewModel.isCustomScanSpeed.collectAsStateWithLifecycle()
    val customScanSpeedText by viewModel.customScanSpeedText.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val showRecovery by viewModel.showCrashRecoveryBanner.collectAsStateWithLifecycle()
    val canUndo by viewModel.canUndo.collectAsStateWithLifecycle()
    val canRedo by viewModel.canRedo.collectAsStateWithLifecycle()
    val hasUnsavedEdits by viewModel.hasUnsavedEdits.collectAsStateWithLifecycle()

    val canvasTool by viewModel.canvasTool.collectAsStateWithLifecycle()
    val canvasColor by viewModel.canvasColorIndex.collectAsStateWithLifecycle()
    val brushSize by viewModel.brushSize.collectAsStateWithLifecycle()
    val showTileGrid by viewModel.showTileGrid.collectAsStateWithLifecycle()
    val showSafeArea by viewModel.showSafeArea.collectAsStateWithLifecycle()
    val canvasText by viewModel.canvasTextInput.collectAsStateWithLifecycle()
    val canvasFont by viewModel.canvasFont.collectAsStateWithLifecycle()
    val canvasFontSize by viewModel.canvasFontSize.collectAsStateWithLifecycle()
    val hasCanvasDraft by viewModel.hasCanvasDraft.collectAsStateWithLifecycle()

    val lyricsImportSession by viewModel.lyricsImportSession.collectAsStateWithLifecycle()
    val isStageMode by viewModel.isStageMode.collectAsStateWithLifecycle()
    val stageKey by viewModel.stageKeySemitones.collectAsStateWithLifecycle()
    val stageTempo by viewModel.stageTempoPercent.collectAsStateWithLifecycle()
    val stageCrt by viewModel.stageCrtScanlines.collectAsStateWithLifecycle()

    if (isStageMode) {
        StageModeScreen(
            title = project.title,
            artist = project.artist,
            argbPixels = frameArgb,
            frameRevision = frameRev,
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = durationMs,
            keySemitones = stageKey,
            tempoPercent = stageTempo,
            crtScanlines = stageCrt,
            onTogglePlay = viewModel.playback::togglePlayPause,
            onSeekMs = viewModel::seekToMs,
            onKeyChange = viewModel::setStageKey,
            onTempoChange = viewModel::setStageTempo,
            onToggleCrt = viewModel::toggleStageCrt,
            onExitStageMode = { viewModel.setStageMode(false) }
        )
        return
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(activeTab) {
        snackbarHostState.currentSnackbarData?.dismiss()
    }
    LaunchedEffect(statusMessage) {
        statusMessage?.let {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(it)
            viewModel.clearStatusMessage()
        }
    }

    var showNewProjectDialog by remember { mutableStateOf(false) }
    var showUnsavedImportDialog by remember { mutableStateOf(false) }
    var pendingImportAfterSave by remember { mutableStateOf(false) }

    val openProjectDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.openUri(it) }
    }
    val saveProjectDraftDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            viewModel.exportProjectFile(uri)
            if (pendingImportAfterSave) {
                pendingImportAfterSave = false
                openProjectDoc.launch(arrayOf("*/*"))
            }
        } else {
            pendingImportAfterSave = false
        }
    }
    val openAudioDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.attachAudioUri(it) }
    }
    val openLyricsDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.openLyricsUri(it) }
    }

    val safeDraftName = project.title.replace(Regex("""[^a-zA-Z0-9._ -]"""), "_").ifBlank { "karaoke" }
    val launchImportCdg: () -> Unit = {
        if (hasUnsavedEdits) {
            showUnsavedImportDialog = true
        } else {
            openProjectDoc.launch(arrayOf("*/*"))
        }
    }
    val launchSaveProjectDraft: () -> Unit = {
        pendingImportAfterSave = false
        saveProjectDraftDoc.launch("$safeDraftName.cdgproj")
    }

    lyricsImportSession?.let { session ->
        LyricsImportPreviewDialog(
            session = session,
            onChangeEncoding = viewModel::updateImportEncoding,
            onChangeOffset = viewModel::updateImportOffset,
            onConfirmReplace = { viewModel.confirmLyricsImport(replace = true) },
            onConfirmAppend = { viewModel.confirmLyricsImport(replace = false) },
            onDismiss = viewModel::dismissLyricsImport
        )
    }

    val tabs = listOf(
        StudioTab.TIMELINE to Icons.Default.Timeline,
        StudioTab.CANVAS to Icons.Default.Brush,
        StudioTab.LYRICS to Icons.Default.Lyrics,
        StudioTab.TOOLS to Icons.Default.Build,
        StudioTab.EXPORT to Icons.Default.Output
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideScreen = maxWidth >= 720.dp
        val compactMonitorHeight = (maxHeight * 0.28f).coerceIn(132.dp, 190.dp)

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!isWideScreen) {
                    NavigationBar(containerColor = StudioConsole) {
                        tabs.forEach { (tab, icon) ->
                            NavigationBarItem(
                                selected = activeTab == tab,
                                onClick = { viewModel.selectTab(tab) },
                                icon = { Icon(icon, contentDescription = tab.label) },
                                label = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isWideScreen) {
                    NavigationRail(containerColor = StudioConsole) {
                        tabs.forEach { (tab, icon) ->
                            NavigationRailItem(
                                selected = activeTab == tab,
                                onClick = { viewModel.selectTab(tab) },
                                icon = { Icon(icon, contentDescription = tab.label) },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("rail_${tab.name.lowercase()}")
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    // Header Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(StudioConsole)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = project.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (hasUnsavedEdits) {
                                    Text(
                                        text = "• Unsaved",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = VuAmber,
                                        maxLines = 1,
                                        modifier = Modifier.testTag("unsaved_edits_badge")
                                    )
                                }
                            }
                            Text(
                                text = "${formatMsShort(positionMs)} / ${formatMsShort(durationMs)} • Pkt $packetIndex/${compiled?.packets?.size ?: 0}",
                                style = MaterialTheme.typography.labelSmall,
                                color = PhosphorCyan
                            )
                        }
                        Row {
                            IconButton(onClick = { viewModel.undo() }, enabled = canUndo, modifier = Modifier.testTag("undo_button")) {
                                Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                            }
                            IconButton(onClick = { viewModel.redo() }, enabled = canRedo, modifier = Modifier.testTag("redo_button")) {
                                Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
                            }
                            IconButton(onClick = launchImportCdg, modifier = Modifier.testTag("open_file_button")) {
                                Icon(Icons.Default.FolderOpen, contentDescription = "Import CDG/ZIP/Project")
                            }
                            IconButton(onClick = { openAudioDoc.launch(arrayOf("audio/*")) }, modifier = Modifier.testTag("open_audio_button")) {
                                Icon(Icons.Default.AudioFile, contentDescription = "Load Audio")
                            }
                            IconButton(onClick = { showNewProjectDialog = true }, modifier = Modifier.testTag("new_project_button")) {
                                Icon(Icons.Default.Add, contentDescription = "New Blank Project")
                            }
                        }
                    }

                    if (showRecovery) {
                        Surface(color = VuAmber.copy(alpha = 0.2f), modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Previous autosaved session found", style = MaterialTheme.typography.bodySmall)
                                Row {
                                    TextButton(onClick = { viewModel.dismissCrashRecovery() }) { Text("Dismiss") }
                                    Button(onClick = { viewModel.restoreCrashSession() }) { Text("Recover") }
                                }
                            }
                        }
                    }

                    // Split Layout on Wide Screens (Monitor left, Workspace right); Stacked on Compact
                    if (isWideScreen) {
                        Row(modifier = Modifier.weight(1f).fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(modifier = Modifier.weight(0.45f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    CdgMonitor(
                                        argbPixels = frameArgb,
                                        frameRevision = frameRev,
                                        showTileGrid = activeTab == StudioTab.CANVAS && showTileGrid,
                                        showSafeArea = showSafeArea,
                                        interactiveDrawing = activeTab == StudioTab.CANVAS,
                                        onPixelTap = viewModel::onCanvasTap,
                                        onDragStart = viewModel::onCanvasDragStart,
                                        onDragMove = viewModel::onCanvasDragMove,
                                        onDragEnd = viewModel::onCanvasDragEnd
                                    )
                                }
                                TransportDeck(
                                    isPlaying = isPlaying,
                                    positionMs = positionMs,
                                    durationMs = durationMs,
                                    scanSpeed = previewScanSpeed,
                                    isCustomScanSpeed = isCustomScanSpeed,
                                    customScanSpeedText = customScanSpeedText,
                                    onSeekMs = viewModel::seekToMs,
                                    onTogglePlay = viewModel.playback::togglePlayPause,
                                    onStepPacket = viewModel::stepPacket,
                                    onScanStep = viewModel::scanStep,
                                    onSelectScanSpeed = viewModel::setPreviewScanSpeed,
                                    onCustomScanSpeedTextChange = viewModel::setCustomScanSpeedText
                                )
                            }
                            Box(modifier = Modifier.weight(0.55f).fillMaxHeight()) {
                                ActiveWorkspaceHost(
                                    activeTab = activeTab,
                                    viewModel = viewModel,
                                    context = context,
                                    hasUnsavedEdits = hasUnsavedEdits,
                                    onLaunchLyricsPicker = { openLyricsDoc.launch(arrayOf("*/*")) },
                                    onImportCdg = launchImportCdg,
                                    onSaveProjectDraft = launchSaveProjectDraft
                                )
                            }
                        }
                    } else {
                        Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().height(compactMonitorHeight),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CdgMonitor(
                                        argbPixels = frameArgb,
                                        frameRevision = frameRev,
                                        showTileGrid = activeTab == StudioTab.CANVAS && showTileGrid,
                                        showSafeArea = showSafeArea,
                                        interactiveDrawing = activeTab == StudioTab.CANVAS,
                                        onPixelTap = viewModel::onCanvasTap,
                                        onDragStart = viewModel::onCanvasDragStart,
                                        onDragMove = viewModel::onCanvasDragMove,
                                        onDragEnd = viewModel::onCanvasDragEnd
                                    )
                                }
                                TransportDeck(
                                    isPlaying = isPlaying,
                                    positionMs = positionMs,
                                    durationMs = durationMs,
                                    scanSpeed = previewScanSpeed,
                                    isCustomScanSpeed = isCustomScanSpeed,
                                    customScanSpeedText = customScanSpeedText,
                                    onSeekMs = viewModel::seekToMs,
                                    onTogglePlay = viewModel.playback::togglePlayPause,
                                    onStepPacket = viewModel::stepPacket,
                                    onScanStep = viewModel::scanStep,
                                    onSelectScanSpeed = viewModel::setPreviewScanSpeed,
                                    onCustomScanSpeedTextChange = viewModel::setCustomScanSpeedText
                                )
                            }
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                ActiveWorkspaceHost(
                                    activeTab = activeTab,
                                    viewModel = viewModel,
                                    context = context,
                                    hasUnsavedEdits = hasUnsavedEdits,
                                    onLaunchLyricsPicker = { openLyricsDoc.launch(arrayOf("*/*")) },
                                    onImportCdg = launchImportCdg,
                                    onSaveProjectDraft = launchSaveProjectDraft
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showNewProjectDialog) {
            NewBlankProjectDialog(
                onCreateBlank = { title, artist, durMs ->
                    showNewProjectDialog = false
                    viewModel.createNewProject(title, artist, durMs)
                },
                onImportCdg = {
                    showNewProjectDialog = false
                    launchImportCdg()
                },
                onLoadDemo = {
                    showNewProjectDialog = false
                    viewModel.loadDemoProject()
                },
                onDismiss = { showNewProjectDialog = false }
            )
        }

        if (showUnsavedImportDialog) {
            UnsavedEditsImportDialog(
                projectTitle = project.title,
                onSaveDraftAndImport = {
                    showUnsavedImportDialog = false
                    pendingImportAfterSave = true
                    saveProjectDraftDoc.launch("$safeDraftName.cdgproj")
                },
                onImportAnyway = {
                    showUnsavedImportDialog = false
                    openProjectDoc.launch(arrayOf("*/*"))
                },
                onDismiss = { showUnsavedImportDialog = false }
            )
        }
    }
}

@Composable
private fun ActiveWorkspaceHost(
    activeTab: StudioTab,
    viewModel: StudioViewModel,
    context: Context,
    hasUnsavedEdits: Boolean,
    onLaunchLyricsPicker: () -> Unit,
    onImportCdg: () -> Unit,
    onSaveProjectDraft: () -> Unit
) {
    val project by viewModel.project.collectAsStateWithLifecycle()
    val compiled by viewModel.compiled.collectAsStateWithLifecycle()
    val waveformPeaks by viewModel.waveformPeaks.collectAsStateWithLifecycle()
    val onsetsMs by viewModel.onsetTimestampsMs.collectAsStateWithLifecycle()
    val positionMs by viewModel.playback.positionMs.collectAsStateWithLifecycle()
    val durationMs by viewModel.playback.durationMs.collectAsStateWithLifecycle()
    val isPlaying by viewModel.playback.isPlaying.collectAsStateWithLifecycle()
    val previewScanSpeed by viewModel.previewScanSpeed.collectAsStateWithLifecycle()
    val isCustomScanSpeed by viewModel.isCustomScanSpeed.collectAsStateWithLifecycle()
    val customScanSpeedText by viewModel.customScanSpeedText.collectAsStateWithLifecycle()
    val canvasTool by viewModel.canvasTool.collectAsStateWithLifecycle()
    val canvasColor by viewModel.canvasColorIndex.collectAsStateWithLifecycle()
    val brushSize by viewModel.brushSize.collectAsStateWithLifecycle()
    val showTileGrid by viewModel.showTileGrid.collectAsStateWithLifecycle()
    val showSafeArea by viewModel.showSafeArea.collectAsStateWithLifecycle()
    val canvasText by viewModel.canvasTextInput.collectAsStateWithLifecycle()
    val canvasFont by viewModel.canvasFont.collectAsStateWithLifecycle()
    val canvasFontSize by viewModel.canvasFontSize.collectAsStateWithLifecycle()
    val hasCanvasDraft by viewModel.hasCanvasDraft.collectAsStateWithLifecycle()

    when (activeTab) {
        StudioTab.TIMELINE -> TimelineWorkspace(
            project = project,
            budgetReport = compiled?.budgetReport,
            waveformPeaks = waveformPeaks,
            onsetsMs = onsetsMs,
            positionMs = positionMs,
            durationMs = durationMs,
            isPlaying = isPlaying,
            onTogglePlay = viewModel.playback::togglePlayPause,
            onSeekMs = { ms, isScrubbing -> viewModel.seekToMs(ms, isScrubbing) },
            onDragLyricLine = viewModel::moveLyricLine,
            onDragGraphicLayer = viewModel::moveGraphicLayer,
            onDragPaletteEvent = viewModel::movePaletteEvent,
            onDragClearEvent = viewModel::moveClearEvent,
            onAddClearAtPlayhead = viewModel::addClearAtPlayhead,
            onDeleteClear = viewModel::deleteClearEvent,
            onToggleOverwriteOriginal = viewModel::toggleAllowOverwriteOriginal,
            onImportCdg = onImportCdg,
            onResetImportedEdits = viewModel::resetImportedEdits,
            onOpenPacketInspectorAt = { pkt ->
                viewModel.seekToPacket(pkt)
                viewModel.selectTab(StudioTab.TOOLS)
            },
            modifier = Modifier.fillMaxSize()
        )
        StudioTab.CANVAS -> CanvasWorkspace(
            project = project,
            activeTool = canvasTool,
            activeColorIndex = canvasColor,
            brushSize = brushSize,
            showTileGrid = showTileGrid,
            showSafeArea = showSafeArea,
            canvasTextInput = canvasText,
            canvasFont = canvasFont,
            canvasFontSize = canvasFontSize,
            hasActiveCanvasDraft = hasCanvasDraft,
            isPlaying = isPlaying,
            scanSpeed = previewScanSpeed,
            isCustomScanSpeed = isCustomScanSpeed,
            customScanSpeedText = customScanSpeedText,
            onSelectTool = viewModel::setCanvasTool,
            onSelectColor = viewModel::setCanvasColor,
            onBrushSizeChange = viewModel::setBrushSize,
            onToggleTileGrid = viewModel::toggleTileGrid,
            onToggleSafeArea = viewModel::toggleSafeArea,
            onCanvasTextChange = viewModel::setCanvasText,
            onCanvasFontChange = viewModel::setCanvasFont,
            onCanvasFontSizeChange = viewModel::setCanvasFontSize,
            onCommitCanvasLayer = viewModel::commitCanvasLayer,
            onDiscardCanvasDraft = viewModel::discardCanvasDraft,
            onFillSafeArea = viewModel::canvasFillSafeArea,
            onStampRetroFrame = viewModel::canvasStampRetroFrame,
            onFlipHorizontal = viewModel::canvasFlipHorizontal,
            onFlipVertical = viewModel::canvasFlipVertical,
            onInvertColors = viewModel::canvasInvertColors,
            onDeleteGraphicLayer = viewModel::deleteGraphicLayer,
            onSeekMs = viewModel::seekToMs,
            onTogglePlay = viewModel.playback::togglePlayPause,
            onScanStep = viewModel::scanStep,
            onSelectScanSpeed = viewModel::setPreviewScanSpeed,
            onCustomScanSpeedTextChange = viewModel::setCustomScanSpeedText,
            onSelectScreenBackground = viewModel::applyScreenBackground,
            onUpdatePaletteColor = viewModel::updatePaletteColor,
            onAddPaletteFadeOrCycle = viewModel::addPaletteFadeOrCycle,
            modifier = Modifier.fillMaxSize()
        )
        StudioTab.LYRICS -> LyricStudioWorkspace(
            project = project,
            positionMs = positionMs,
            onImportLyricsFile = onLaunchLyricsPicker,
            onPasteLyricsClipboard = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val txt = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                if (txt.isNullOrBlank()) {
                    viewModel.postStatus("Clipboard is empty")
                } else {
                    viewModel.startLyricsImportPreview(txt.toByteArray(Charsets.UTF_8), "clipboard.txt")
                }
            },
            onAddLyricLine = viewModel::addLyricLine,
            onUpdateLyricLine = viewModel::updateLyricLine,
            onDeleteLyricLine = viewModel::deleteLyricLine,
            onTapSyncMark = viewModel::tapSyncMark,
            onSplitSyllables = viewModel::splitLineIntoSyllables,
            onAutoTimeUntimed = viewModel::autoTimeUntimedLyrics,
            onAddClearBreak = viewModel::addClearLineAtPlayhead,
            onSelectScreenBackground = viewModel::applyScreenBackground,
            onSetOutlineGrayscale = viewModel::setLyricOutlineGrayscale,
            onApplyOutlinePreset = viewModel::applyLyricOutlinePreset,
            onUpdateConfig = viewModel::updateLyricConfig,
            onSeekMs = viewModel::seekToMs,
            modifier = Modifier.fillMaxSize()
        )
        StudioTab.TOOLS -> {
            val doctorReport by viewModel.doctorReport.collectAsStateWithLifecycle()
            val photoPreview by viewModel.photoPreview.collectAsStateWithLifecycle()
            val photoCrop by viewModel.photoCropMode.collectAsStateWithLifecycle()
            val photoDither by viewModel.photoDitherMode.collectAsStateWithLifecycle()
            val photoTrans by viewModel.photoTransition.collectAsStateWithLifecycle()
            val batchPairs by viewModel.batchPairs.collectAsStateWithLifecycle()
            val batchProgress by viewModel.batchProgress.collectAsStateWithLifecycle()
            val currentPacket by viewModel.currentPacketIndex.collectAsStateWithLifecycle()

            val batchFolderPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocumentTree()
            ) { uri ->
                uri?.let { viewModel.selectBatchFolder(it) }
            }

            ToolsWorkspace(
                packets = compiled?.packets ?: emptyList(),
                currentPacketIndex = currentPacket,
                budgetReport = compiled?.budgetReport,
                doctorReport = doctorReport,
                onsetCount = onsetsMs.size,
                photoPreview = photoPreview,
                photoCropMode = photoCrop,
                photoDitherMode = photoDither,
                photoTransition = photoTrans,
                batchFolderPairs = batchPairs,
                batchProgress = batchProgress,
                onLaunchStageMode = { viewModel.setStageMode(true) },
                onPickPhotoUri = viewModel::loadPhotoForConversion,
                onPhotoOptionsChange = viewModel::updatePhotoOptions,
                onApplyPhotoToTimeline = viewModel::applyPhotoToTimeline,
                onRunSmartSnap = viewModel::runSmartSnap,
                onRunDoctorScan = viewModel::runDoctorScan,
                onDoctorRepair = viewModel::runDoctorRepair,
                onShiftSyncMs = viewModel::shiftSyncMs,
                onSelectPacketIndex = viewModel::seekToPacket,
                onSavePacketEdit = viewModel::savePacketOverride,
                onPickBatchFolder = { batchFolderPicker.launch(null) },
                onRunBatch = viewModel::runBatchMaker,
                onCancelBatch = viewModel::cancelBatchMaker,
                modifier = Modifier.fillMaxSize()
            )
        }
        StudioTab.EXPORT -> {
            val exportState by viewModel.exportState.collectAsStateWithLifecycle()
            val mp4Resolution by viewModel.mp4Resolution.collectAsStateWithLifecycle()
            val mp4AspectRatio by viewModel.mp4AspectRatio.collectAsStateWithLifecycle()
            val mp4FrameRatePreset by viewModel.mp4FrameRatePreset.collectAsStateWithLifecycle()
            val mp4CustomFpsText by viewModel.mp4CustomFpsText.collectAsStateWithLifecycle()
            val safeTitle = project.title.replace(Regex("""[^a-zA-Z0-9._ -]"""), "_").ifBlank { "karaoke" }

            val saveCdg = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
                uri?.let { viewModel.exportCdg(it) }
            }
            val saveZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                uri?.let { viewModel.exportZip(it) }
            }
            val savePng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
                uri?.let { viewModel.exportPngFrame(it) }
            }
            val saveLrc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
                uri?.let { viewModel.exportLrc(it, enhanced = false) }
            }
            val saveEnhancedLrc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
                uri?.let { viewModel.exportLrc(it, enhanced = true) }
            }
            val saveMp4 = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
                uri?.let { viewModel.exportMp4(it) }
            }
            val saveBinCueFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                uri?.let { viewModel.exportBinCueToFolder(it) }
            }

            ExportWorkspace(
                project = project,
                packetCount = compiled?.packets?.size ?: 0,
                hasUnsavedEdits = hasUnsavedEdits,
                exportState = exportState,
                mp4Resolution = mp4Resolution,
                mp4AspectRatio = mp4AspectRatio,
                mp4FrameRatePreset = mp4FrameRatePreset,
                mp4CustomFpsText = mp4CustomFpsText,
                onSelectMp4Resolution = viewModel::setMp4Resolution,
                onSelectMp4AspectRatio = viewModel::setMp4AspectRatio,
                onSelectMp4FrameRatePreset = viewModel::setMp4FrameRatePreset,
                onChangeMp4CustomFpsText = viewModel::setMp4CustomFpsText,
                onImportCdg = onImportCdg,
                onSaveProjectDraft = onSaveProjectDraft,
                onExportCdg = { saveCdg.launch("$safeTitle.cdg") },
                onExportZip = { saveZip.launch("$safeTitle.zip") },
                onExportPng = { savePng.launch("$safeTitle.png") },
                onExportLrc = { enhanced ->
                    if (enhanced) saveEnhancedLrc.launch("${safeTitle}_enhanced.lrc")
                    else saveLrc.launch("$safeTitle.lrc")
                },
                onExportMp4 = { saveMp4.launch("${safeTitle}_${mp4Resolution.label}_${mp4AspectRatio.fileTag}.mp4") },
                onExportBinCue = { saveBinCueFolder.launch(null) },
                onCancelExport = viewModel::cancelExport,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransportDeck(
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    scanSpeed: Float,
    isCustomScanSpeed: Boolean,
    customScanSpeedText: String,
    onSeekMs: (Long, Boolean) -> Unit,
    onTogglePlay: () -> Unit,
    onStepPacket: (Int) -> Unit,
    onScanStep: (Int) -> Unit,
    onSelectScanSpeed: (Float, Boolean) -> Unit,
    onCustomScanSpeedTextChange: (String) -> Unit
) {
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

    var showScanSpeedPanel by remember { mutableStateOf(false) }
    var isScrubbingDeck by remember { mutableStateOf(false) }
    var deckScrubFraction by remember { mutableStateOf(0f) }

    Surface(color = StudioPanel, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val displayFrac = if (isScrubbingDeck) {
                    deckScrubFraction
                } else if (durationMs > 0) {
                    (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                } else 0f
                Slider(
                    value = displayFrac,
                    onValueChange = { frac ->
                        isScrubbingDeck = true
                        deckScrubFraction = frac.coerceIn(0f, 1f)
                        onSeekMs((deckScrubFraction * durationMs).toLong().coerceIn(0L, durationMs), true)
                    },
                    onValueChangeFinished = {
                        val finalMs = (deckScrubFraction * durationMs).toLong().coerceIn(0L, durationMs)
                        isScrubbingDeck = false
                        onSeekMs(finalMs, false)
                    },
                    modifier = Modifier.weight(1f).height(28.dp).testTag("preview_scrubber")
                )
                TextButton(
                    onClick = { showScanSpeedPanel = !showScanSpeedPanel },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp).testTag("scan_speed_toggle_button")
                ) {
                    Text(
                        text = speedLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (showScanSpeedPanel || kotlin.math.abs(scanSpeed - 1f) > 0.01f) VuAmber else PhosphorCyan
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { onScanStep(-1) }, modifier = Modifier.testTag("step_back_10")) {
                    Icon(Icons.Default.FastRewind, contentDescription = "Scan backward ($speedLabel)")
                }
                IconButton(onClick = { onStepPacket(-1) }, modifier = Modifier.testTag("step_back_1")) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Step -1 packet")
                }
                FilledTonalButton(onClick = onTogglePlay, modifier = Modifier.testTag("play_pause_button")) {
                    Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text(if (isPlaying) "Pause" else "Play")
                }
                IconButton(onClick = { onStepPacket(1) }, modifier = Modifier.testTag("step_fwd_1")) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Step +1 packet")
                }
                IconButton(onClick = { onScanStep(1) }, modifier = Modifier.testTag("step_fwd_10")) {
                    Icon(Icons.Default.FastForward, contentDescription = "Scan forward ($speedLabel)")
                }
            }

            if (showScanSpeedPanel) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    speedPresets.forEach { (spd, label) ->
                        val tag = "scan_speed_${label.replace('.', '_')}"
                        FilterChip(
                            selected = !isCustomScanSpeed && kotlin.math.abs(scanSpeed - spd) < 0.01f,
                            onClick = { onSelectScanSpeed(spd, false) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag(tag)
                        )
                    }
                    FilterChip(
                        selected = isCustomScanSpeed,
                        onClick = { onSelectScanSpeed(scanSpeed, true) },
                        label = { Text("Custom", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("scan_speed_custom")
                    )
                }

                if (isCustomScanSpeed) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                            modifier = Modifier.weight(1f).height(28.dp).testTag("scan_speed_custom_slider")
                        )
                        OutlinedTextField(
                            value = customScanSpeedText,
                            onValueChange = { raw ->
                                val filtered = raw.filter { it.isDigit() || it == '.' || it == ',' }
                                onCustomScanSpeedTextChange(filtered)
                            },
                            label = { Text("x") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.width(68.dp).testTag("scan_speed_custom_input")
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewBlankProjectDialog(
    onCreateBlank: (title: String, artist: String, durationMs: Long) -> Unit,
    onImportCdg: () -> Unit,
    onLoadDemo: () -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember { mutableStateOf("Untitled Project") }
    var artist by remember { mutableStateOf("") }
    var durationMs by remember { mutableLongStateOf(30_000L) }
    val presets = listOf(30_000L to "30s", 60_000L to "1m", 180_000L to "3m", 240_000L to "4m")

    BackHandler(onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .imePadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(min = 280.dp, max = 560.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "New Blank Project",
                    style = MaterialTheme.typography.headlineSmall,
                    color = AlertDialogDefaults.titleContentColor
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Track Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("new_project_title_input")
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    label = { Text("Artist (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("new_project_artist_input")
                )
                Text(
                    text = "Default Timeline Length",
                    style = MaterialTheme.typography.labelSmall,
                    color = AlertDialogDefaults.textContentColor
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    presets.forEach { (ms, label) ->
                        FilterChip(
                            selected = durationMs == ms,
                            onClick = { durationMs = ms },
                            label = { Text(label) }
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilledTonalButton(
                        onClick = onImportCdg,
                        modifier = Modifier.testTag("dialog_import_cdg_button")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import CDG")
                    }
                    OutlinedButton(
                        onClick = onLoadDemo,
                        modifier = Modifier.testTag("dialog_load_demo_button")
                    ) {
                        Text("Load Demo")
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = { onCreateBlank(title, artist, durationMs) },
                        modifier = Modifier.testTag("confirm_new_blank_button")
                    ) {
                        Text("Create Blank")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnsavedEditsImportDialog(
    projectTitle: String,
    onSaveDraftAndImport: () -> Unit,
    onImportAnyway: () -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(min = 280.dp, max = 560.dp)
                .testTag("unsaved_edits_import_dialog")
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Editing Not Finished Yet",
                    style = MaterialTheme.typography.headlineSmall,
                    color = AlertDialogDefaults.titleContentColor
                )
                Text(
                    text = "\"$projectTitle\" has unsaved edits. Save an editable draft (.cdgproj) first so you can resume editing later, or continue to Import CDG now?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AlertDialogDefaults.textContentColor
                )
                Spacer(Modifier.height(4.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("unsaved_dialog_cancel")
                    ) {
                        Text("Cancel")
                    }
                    OutlinedButton(
                        onClick = onImportAnyway,
                        modifier = Modifier.testTag("unsaved_dialog_import_anyway")
                    ) {
                        Text("Import CDG")
                    }
                    Button(
                        onClick = onSaveDraftAndImport,
                        modifier = Modifier.testTag("unsaved_dialog_save_draft")
                    ) {
                        Text("Save Draft & Import")
                    }
                }
            }
        }
    }
}

