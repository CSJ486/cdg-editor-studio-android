package com.example.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioAnalyzer
import com.example.audio.PlaybackEngine
import com.example.cdg.CdgColor
import com.example.cdg.CdgConstants
import com.example.cdg.CdgDecoder
import com.example.cdg.CdgSnapshotCache
import com.example.cdg.CdgStreamCodec
import com.example.lyrics.EncodingDetector
import com.example.lyrics.LrcExporter
import com.example.lyrics.LyricLine
import com.example.lyrics.LyricMetadata
import com.example.lyrics.LyricParsers
import com.example.lyrics.LyricSyllable
import com.example.lyrics.TextEncodingOption
import com.example.project.AndroidTextRasterizer
import com.example.project.CdgCompiler
import com.example.project.CdgDecompiler
import com.example.project.CdgProject
import com.example.project.CdgProjectCompanion
import com.example.project.ClearEvent
import com.example.project.DemoProjectFactory
import com.example.project.GraphicLayerItem
import com.example.project.GraphicTransition
import com.example.project.LyricDisplayConfig
import com.example.project.PaletteEvent
import com.example.project.ProjectSerializer
import com.example.project.RawPacketOverride
import com.example.project.ScreenBackgroundPreset
import com.example.project.SourceMode
import com.example.project.StudioFontOption
import com.example.tools.BatchMaker
import com.example.tools.BatchPairItem
import com.example.tools.BatchProgress
import com.example.tools.BinCueExporter
import com.example.tools.CanvasDrawTool
import com.example.tools.CanvasToolEngine
import com.example.tools.CdgDoctor
import com.example.tools.DitherMode
import com.example.tools.DoctorReport
import com.example.tools.Mp4AspectRatio
import com.example.tools.Mp4ExportConfig
import com.example.tools.Mp4Exporter
import com.example.tools.Mp4FrameRatePreset
import com.example.tools.Mp4ResolutionPreset
import com.example.tools.PhotoCropMode
import com.example.tools.PhotoToCdgConverter
import com.example.tools.QuantizedPhotoPreview
import com.example.tools.SmartSnapEngine
import com.example.tools.ZipHandler
import com.example.ui.screens.ExportTaskState
import com.example.ui.screens.LyricsImportSession
import com.example.ui.screens.TapSyncGranularity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class StudioTab(val label: String) {
    TIMELINE("Timeline"),
    CANVAS("Canvas"),
    LYRICS("Lyrics"),
    TOOLS("Studio Tools"),
    EXPORT("Export")
}

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext
    val rasterizer = AndroidTextRasterizer(appContext)
    val playback = PlaybackEngine(appContext, viewModelScope)

    private val _project = MutableStateFlow(createBlankProject())
    val project: StateFlow<CdgProject> = _project.asStateFlow()

    private val _activeTab = MutableStateFlow(StudioTab.TIMELINE)
    val activeTab: StateFlow<StudioTab> = _activeTab.asStateFlow()

    private val _compiled = MutableStateFlow<com.example.project.CompiledCdgResult?>(null)
    val compiled: StateFlow<com.example.project.CompiledCdgResult?> = _compiled.asStateFlow()

    private val _waveformPeaks = MutableStateFlow<List<Float>>(emptyList())
    val waveformPeaks: StateFlow<List<Float>> = _waveformPeaks.asStateFlow()

    private val _onsetTimestampsMs = MutableStateFlow<List<Long>>(emptyList())
    val onsetTimestampsMs: StateFlow<List<Long>> = _onsetTimestampsMs.asStateFlow()

    private val frameBuffers = Array(2) { IntArray(CdgConstants.PIXEL_COUNT) }
    private var activeFrameBufferIndex = 0
    private val _frameArgbState = MutableStateFlow(frameBuffers[0])
    val frameArgbState: StateFlow<IntArray> = _frameArgbState.asStateFlow()
    val frameArgb: IntArray get() = _frameArgbState.value

    private val _frameRevision = MutableStateFlow(0)
    val frameRevision: StateFlow<Int> = _frameRevision.asStateFlow()

    private val _currentPacketIndex = MutableStateFlow(0)
    val currentPacketIndex: StateFlow<Int> = _currentPacketIndex.asStateFlow()

    val previewScanSpeed: StateFlow<Float> = playback.scanSpeed
    private val _isCustomScanSpeed = MutableStateFlow(false)
    val isCustomScanSpeed: StateFlow<Boolean> = _isCustomScanSpeed.asStateFlow()
    private val _customScanSpeedText = MutableStateFlow("4")
    val customScanSpeedText: StateFlow<String> = _customScanSpeedText.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _showCrashRecoveryBanner = MutableStateFlow(false)
    val showCrashRecoveryBanner: StateFlow<Boolean> = _showCrashRecoveryBanner.asStateFlow()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()
    private val _hasUnsavedEdits = MutableStateFlow(false)
    val hasUnsavedEdits: StateFlow<Boolean> = _hasUnsavedEdits.asStateFlow()

    // Canvas state
    private val _canvasTool = MutableStateFlow(CanvasDrawTool.PENCIL)
    val canvasTool: StateFlow<CanvasDrawTool> = _canvasTool.asStateFlow()
    private val _canvasColorIndex = MutableStateFlow(2)
    val canvasColorIndex: StateFlow<Int> = _canvasColorIndex.asStateFlow()
    private val _brushSize = MutableStateFlow(2)
    val brushSize: StateFlow<Int> = _brushSize.asStateFlow()
    private val _showTileGrid = MutableStateFlow(false)
    val showTileGrid: StateFlow<Boolean> = _showTileGrid.asStateFlow()
    private val _showSafeArea = MutableStateFlow(true)
    val showSafeArea: StateFlow<Boolean> = _showSafeArea.asStateFlow()
    private val _canvasTextInput = MutableStateFlow("KARAOKE")
    val canvasTextInput: StateFlow<String> = _canvasTextInput.asStateFlow()
    private val _canvasFont = MutableStateFlow(StudioFontOption.SPACE_GROTESK)
    val canvasFont: StateFlow<StudioFontOption> = _canvasFont.asStateFlow()
    private val _canvasFontSize = MutableStateFlow(18)
    val canvasFontSize: StateFlow<Int> = _canvasFontSize.asStateFlow()
    private val _hasCanvasDraft = MutableStateFlow(false)
    val hasCanvasDraft: StateFlow<Boolean> = _hasCanvasDraft.asStateFlow()

    private var canvasDraftPixels: ByteArray? = null
    private var shapeBaselinePixels: ByteArray? = null
    private var dragStartX = 0
    private var dragStartY = 0
    private var lastDrawX = 0
    private var lastDrawY = 0

    // Lyrics import preview state
    private val _lyricsImportSession = MutableStateFlow<LyricsImportSession?>(null)
    val lyricsImportSession: StateFlow<LyricsImportSession?> = _lyricsImportSession.asStateFlow()

    // Stage Mode state
    private val _isStageMode = MutableStateFlow(false)
    val isStageMode: StateFlow<Boolean> = _isStageMode.asStateFlow()
    private val _stageKeySemitones = MutableStateFlow(0)
    val stageKeySemitones: StateFlow<Int> = _stageKeySemitones.asStateFlow()
    private val _stageTempoPercent = MutableStateFlow(100)
    val stageTempoPercent: StateFlow<Int> = _stageTempoPercent.asStateFlow()
    private val _stageCrtScanlines = MutableStateFlow(true)
    val stageCrtScanlines: StateFlow<Boolean> = _stageCrtScanlines.asStateFlow()

    // Photo to CD+G state
    private var pendingPhotoBitmap: android.graphics.Bitmap? = null
    private val _photoCropMode = MutableStateFlow(PhotoCropMode.CENTER_CROP)
    val photoCropMode: StateFlow<PhotoCropMode> = _photoCropMode.asStateFlow()
    private val _photoDitherMode = MutableStateFlow(DitherMode.FLOYD_STEINBERG)
    val photoDitherMode: StateFlow<DitherMode> = _photoDitherMode.asStateFlow()
    private val _photoTransition = MutableStateFlow(GraphicTransition.WIPE)
    val photoTransition: StateFlow<GraphicTransition> = _photoTransition.asStateFlow()
    private val _photoPreview = MutableStateFlow<QuantizedPhotoPreview?>(null)
    val photoPreview: StateFlow<QuantizedPhotoPreview?> = _photoPreview.asStateFlow()

    // Doctor state
    private val _doctorReport = MutableStateFlow<DoctorReport?>(null)
    val doctorReport: StateFlow<DoctorReport?> = _doctorReport.asStateFlow()

    // Batch Maker state
    private var batchTreeUri: Uri? = null
    private val _batchPairs = MutableStateFlow<List<BatchPairItem>>(emptyList())
    val batchPairs: StateFlow<List<BatchPairItem>> = _batchPairs.asStateFlow()
    private val _batchProgress = MutableStateFlow<BatchProgress?>(null)
    val batchProgress: StateFlow<BatchProgress?> = _batchProgress.asStateFlow()
    private var batchJob: Job? = null

    // Export state
    private val _exportState = MutableStateFlow(ExportTaskState())
    val exportState: StateFlow<ExportTaskState> = _exportState.asStateFlow()
    private val _mp4Resolution = MutableStateFlow(Mp4ResolutionPreset.P1080)
    val mp4Resolution: StateFlow<Mp4ResolutionPreset> = _mp4Resolution.asStateFlow()
    private val _mp4AspectRatio = MutableStateFlow(Mp4AspectRatio.RATIO_16_9)
    val mp4AspectRatio: StateFlow<Mp4AspectRatio> = _mp4AspectRatio.asStateFlow()
    private val _mp4FrameRatePreset = MutableStateFlow(Mp4FrameRatePreset.FPS_30)
    val mp4FrameRatePreset: StateFlow<Mp4FrameRatePreset> = _mp4FrameRatePreset.asStateFlow()
    private val _mp4CustomFpsText = MutableStateFlow("30")
    val mp4CustomFpsText: StateFlow<String> = _mp4CustomFpsText.asStateFlow()
    private var exportJob: Job? = null

    private val undoStack = ArrayDeque<CdgProject>()
    private val redoStack = ArrayDeque<CdgProject>()
    private var snapshotCache = CdgSnapshotCache(intervalPackets = 150)
    private var lastRenderedPacket: Int = -1
    private var lastRenderedCache: CdgSnapshotCache? = null

    private var compileJob: Job? = null
    private var autosaveJob: Job? = null

    init {
        if (ProjectSerializer.hasUncleanCrashSession(appContext)) {
            _showCrashRecoveryBanner.value = true
        }
        ProjectSerializer.markSessionActive(appContext)
        loadAudioAndCompile(_project.value, reloadAudio = true)

        viewModelScope.launch {
            playback.positionMs.collectLatest { ms ->
                val pktIdx = CdgCompiler.msToPacket(ms).coerceIn(
                    0,
                    (_compiled.value?.packets?.size ?: 0)
                )
                _currentPacketIndex.value = pktIdx
                renderMonitorFrame(pktIdx, force = false)
            }
        }
    }

    private fun renderMonitorFrame(pktIdx: Int, force: Boolean = true) {
        val total = _compiled.value?.packets?.size ?: 0
        val clampedPkt = pktIdx.coerceIn(0, total)
        val draft = canvasDraftPixels
        val showingCanvasDraft = _activeTab.value == StudioTab.CANVAS && draft != null
        if (!force && !showingCanvasDraft && clampedPkt == lastRenderedPacket && snapshotCache === lastRenderedCache) {
            return
        }
        val nextBufferIndex = 1 - activeFrameBufferIndex
        val targetBuffer = frameBuffers[nextBufferIndex]
        snapshotCache.renderAtPacket(clampedPkt, targetBuffer)
        if (showingCanvasDraft) {
            val pal = _project.value.palette
            for (i in 0 until CdgConstants.PIXEL_COUNT) {
                val cIdx = draft[i].toInt() and 0x0F
                targetBuffer[i] = pal.getOrElse(cIdx) { CdgColor.BLACK }.toArgb()
            }
        }
        lastRenderedPacket = clampedPkt
        lastRenderedCache = snapshotCache
        activeFrameBufferIndex = nextBufferIndex
        _frameArgbState.value = targetBuffer
        _frameRevision.value++
    }

    fun selectTab(tab: StudioTab) {
        _activeTab.value = tab
        renderMonitorFrame(_currentPacketIndex.value, force = true)
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun postStatus(msg: String) {
        _statusMessage.value = msg
    }

    fun restoreCrashSession() {
        viewModelScope.launch(Dispatchers.IO) {
            val recovered = ProjectSerializer.loadAutosave(appContext)
            _showCrashRecoveryBanner.value = false
            if (recovered != null) {
                withContext(Dispatchers.Main) {
                    applyProjectReplacement(recovered, reloadAudio = true, pushUndo = false)
                    _statusMessage.value = "Recovered previous studio session"
                }
            }
        }
    }

    fun dismissCrashRecovery() {
        _showCrashRecoveryBanner.value = false
    }

    fun updateProject(pushUndo: Boolean = true, transform: (CdgProject) -> CdgProject) {
        val current = _project.value
        val next = transform(current)
        if (next == current) return
        if (pushUndo) {
            undoStack.addLast(current)
            if (undoStack.size > 40) undoStack.removeFirst()
            redoStack.clear()
            updateUndoRedoFlags()
        }
        val audioChanged = next.audioFilePath != current.audioFilePath
        _project.value = next
        _hasUnsavedEdits.value = true
        loadAudioAndCompile(next, reloadAudio = audioChanged)
        scheduleAutosave(next)
    }

    fun applyProjectReplacement(newProject: CdgProject, reloadAudio: Boolean, pushUndo: Boolean = true) {
        if (pushUndo) {
            undoStack.addLast(_project.value)
            if (undoStack.size > 40) undoStack.removeFirst()
            redoStack.clear()
            updateUndoRedoFlags()
        }
        canvasDraftPixels = null
        _hasCanvasDraft.value = false
        _project.value = newProject
        loadAudioAndCompile(newProject, reloadAudio = reloadAudio)
        scheduleAutosave(newProject)
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(_project.value)
        updateUndoRedoFlags()
        val audioChanged = prev.audioFilePath != _project.value.audioFilePath
        _project.value = prev
        loadAudioAndCompile(prev, reloadAudio = audioChanged)
        scheduleAutosave(prev)
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(_project.value)
        updateUndoRedoFlags()
        val audioChanged = next.audioFilePath != _project.value.audioFilePath
        _project.value = next
        loadAudioAndCompile(next, reloadAudio = audioChanged)
        scheduleAutosave(next)
    }

    private fun updateUndoRedoFlags() {
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = redoStack.isNotEmpty()
    }

    private fun createBlankProject(
        title: String = "Untitled Project",
        artist: String = "",
        durationMs: Long = 30_000L
    ): CdgProject = CdgProject(
        title = title.ifBlank { "Untitled Project" },
        artist = artist,
        durationMs = durationMs.coerceIn(5_000L, 600_000L),
        sourceMode = SourceMode.NEW_PROJECT,
        lyricConfig = LyricDisplayConfig(titleCardEnabled = false)
    )

    fun createNewProject(
        title: String = "Untitled Project",
        artist: String = "",
        durationMs: Long = 30_000L
    ) {
        playback.pause()
        val fresh = createBlankProject(title = title, artist = artist, durationMs = durationMs)
        applyProjectReplacement(fresh, reloadAudio = true, pushUndo = true)
        _hasUnsavedEdits.value = false
        playback.seekTo(0L)
        _statusMessage.value = "Created blank project"
    }

    fun loadDemoProject() {
        playback.pause()
        val demo = DemoProjectFactory.createDemoProject(appContext)
        applyProjectReplacement(demo, reloadAudio = true, pushUndo = true)
        _hasUnsavedEdits.value = false
        _statusMessage.value = "Loaded built-in demo: Neon Midnight"
    }

    fun openUri(uri: Uri) {
        val name = queryFileName(uri) ?: "imported"
        val ext = name.substringAfterLast('.', "").lowercase()
        when (ext) {
            "cdg" -> openCdgUri(uri, name)
            "zip" -> openZipUri(uri, name)
            "cdgproj", "json" -> openProjectFileUri(uri, name)
            "lrc", "srt", "vtt", "ass", "ssa", "txt" -> openLyricsUri(uri, name)
            else -> openAutoDetectedUri(uri, name)
        }
    }

    private fun openAutoDetectedUri(uri: Uri, name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val head = appContext.contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(512)
                val n = input.read(buf)
                if (n > 0) buf.copyOf(n) else ByteArray(0)
            } ?: ByteArray(0)

            val trimmedHead = String(head, Charsets.UTF_8).trimStart()
            val isZip = head.size >= 4 &&
                head[0] == 0x50.toByte() && head[1] == 0x4B.toByte() &&
                head[2] == 0x03.toByte() && head[3] == 0x04.toByte()
            val isProjectJson = trimmedHead.startsWith("{") &&
                (trimmedHead.contains("\"lyricConfig\"") || trimmedHead.contains("\"sourceMode\""))
            val looksLikeCdg = head.size >= CdgConstants.PACKET_SIZE &&
                (0 until minOf(head.size / CdgConstants.PACKET_SIZE, 16)).any { p ->
                    (head[p * CdgConstants.PACKET_SIZE].toInt() and CdgConstants.CDG_MASK) == CdgConstants.CDG_COMMAND
                }

            withContext(Dispatchers.Main) {
                when {
                    isZip -> openZipUri(uri, name)
                    isProjectJson -> openProjectFileUri(uri, name)
                    looksLikeCdg -> openCdgUri(uri, name)
                    else -> attachAudioUri(uri, name)
                }
            }
        }
    }

    fun openSharedText(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        startLyricsImportPreview(bytes, "shared_lyrics.txt")
    }

    fun openLyricsUri(uri: Uri, fileName: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@launch
            val name = fileName ?: queryFileName(uri)
            withContext(Dispatchers.Main) {
                startLyricsImportPreview(bytes, name)
            }
        }
    }

    fun startLyricsImportPreview(bytes: ByteArray, fileName: String?) {
        val (decoded, detected) = EncodingDetector.decodeBytes(bytes, TextEncodingOption.AUTO)
        val parsed = LyricParsers.parse(decoded, fileName = fileName, encoding = detected)
        _lyricsImportSession.value = LyricsImportSession(
            rawBytes = bytes,
            fileName = fileName,
            selectedEncoding = TextEncodingOption.AUTO,
            offsetMs = 0L,
            preview = parsed
        )
    }

    fun updateImportEncoding(encoding: TextEncodingOption) {
        val cur = _lyricsImportSession.value ?: return
        val (decoded, effective) = EncodingDetector.decodeBytes(cur.rawBytes, encoding)
        val parsed = LyricParsers.parse(
            decoded,
            fileName = cur.fileName,
            encoding = effective,
            extraOffsetMs = cur.offsetMs
        )
        _lyricsImportSession.value = cur.copy(selectedEncoding = encoding, preview = parsed)
    }

    fun updateImportOffset(offsetMs: Long) {
        val cur = _lyricsImportSession.value ?: return
        val (decoded, effective) = EncodingDetector.decodeBytes(cur.rawBytes, cur.selectedEncoding)
        val parsed = LyricParsers.parse(
            decoded,
            fileName = cur.fileName,
            encoding = effective,
            extraOffsetMs = offsetMs
        )
        _lyricsImportSession.value = cur.copy(offsetMs = offsetMs, preview = parsed)
    }

    fun confirmLyricsImport(replace: Boolean) {
        val session = _lyricsImportSession.value ?: return
        val res = session.preview
        updateProject { proj ->
            val mergedLines = if (replace) res.lines else (proj.lyricLines + res.lines).sortedBy {
                if (it.isTimed) it.startMs else Long.MAX_VALUE
            }
            proj.copy(
                title = if (replace && res.metadata.title.isNotBlank()) res.metadata.title else proj.title,
                artist = if (replace && res.metadata.artist.isNotBlank()) res.metadata.artist else proj.artist,
                album = if (replace && res.metadata.album.isNotBlank()) res.metadata.album else proj.album,
                lyricLines = mergedLines
            )
        }
        _lyricsImportSession.value = null
        _activeTab.value = StudioTab.LYRICS
        _statusMessage.value = "Imported ${res.lines.size} lines (${res.format.displayName})"
    }

    fun dismissLyricsImport() {
        _lyricsImportSession.value = null
    }

    private fun buildImportedCdgProject(
        bytes: ByteArray,
        titleName: String,
        audioFilePath: String?,
        audioFileName: String?,
        embeddedProjectJson: String? = null
    ): Pair<CdgProject, String>? {
        // 1) Try embedded .cdgproj (from ZIP) or local Studio companion cache (exact full editable restore!)
        val restoredCompanion: CdgProject? = embeddedProjectJson?.let { raw ->
            runCatching { ProjectSerializer.fromJson(org.json.JSONObject(raw)) }.getOrNull()
        } ?: CdgProjectCompanion.findCompanion(appContext, bytes)

        if (restoredCompanion != null) {
            val resolvedAudioPath = audioFilePath?.takeIf { File(it).exists() }
                ?: restoredCompanion.audioFilePath?.takeIf { File(it).exists() }
            val resolvedAudioName = when {
                audioFilePath != null && File(audioFilePath).exists() -> audioFileName
                resolvedAudioPath != null -> restoredCompanion.audioFileName
                else -> null
            }
            val fullProject = restoredCompanion.copy(
                title = restoredCompanion.title.ifBlank { titleName.ifBlank { "Imported CD+G" } },
                audioFilePath = resolvedAudioPath,
                audioFileName = resolvedAudioName
            )
            return fullProject to "Restored editable CD+G (${fullProject.lyricLines.size} lines, ${fullProject.graphicLayers.size} layers)"
        }

        // 2) Decompile raw .CDG packet stream into editable Timeline tracks + live region mappings
        val packets = CdgStreamCodec.readFromBytes(bytes)
        if (packets.isEmpty()) return null
        val durationMs = CdgCompiler.packetToMs(packets.size).coerceAtLeast(3000L)
        val decompiled = CdgDecompiler.decompile(packets)
        val imported = CdgProject(
            title = titleName.ifBlank { "Imported CD+G" },
            durationMs = durationMs,
            audioFilePath = audioFilePath,
            audioFileName = audioFileName,
            sourceMode = SourceMode.IMPORTED_CDG,
            originalPackets = packets,
            allowOverwriteOriginal = true,
            palette = decompiled.palette,
            paletteEvents = decompiled.paletteEvents,
            clearEvents = decompiled.clearEvents,
            graphicLayers = decompiled.graphicLayers,
            lyricLines = decompiled.lyricLines,
            lyricConfig = decompiled.lyricConfig,
            importedRegions = decompiled.importedRegions,
            importedOriginalPalette = decompiled.palette,
            importedOriginalAlignment = decompiled.lyricConfig.textAlignment,
            importedOriginalGraphicIds = decompiled.graphicLayers.map { it.id }.toSet(),
            importedOriginalClearIds = decompiled.clearEvents.map { it.id }.toSet(),
            importedOriginalPaletteEventIds = decompiled.paletteEvents.map { it.id }.toSet()
        )
        val summary = "Imported .cdg: ${decompiled.lyricLines.size} lyric lines, " +
            "${decompiled.graphicLayers.size} scenes, ${decompiled.clearEvents.size} clears"
        return imported to summary
    }

    fun openCdgUri(uri: Uri, fileName: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@launch
            val name = (fileName ?: queryFileName(uri) ?: "Imported").substringBeforeLast('.')
            val curAudioPath = _project.value.audioFilePath
            val curAudioName = _project.value.audioFileName
            val built = withContext(Dispatchers.Default) {
                buildImportedCdgProject(
                    bytes = bytes,
                    titleName = name,
                    audioFilePath = curAudioPath,
                    audioFileName = curAudioName
                )
            }
            withContext(Dispatchers.Main) {
                if (built == null) {
                    _statusMessage.value = "Selected file contains no valid CD+G packets"
                } else {
                    val (imported, msg) = built
                    playback.pause()
                    applyProjectReplacement(imported, reloadAudio = imported.audioFilePath != curAudioPath, pushUndo = true)
                    _hasUnsavedEdits.value = false
                    playback.seekTo(0L)
                    _statusMessage.value = msg
                }
            }
        }
    }

    fun importCdgBytes(bytes: ByteArray, titleName: String) {
        val built = buildImportedCdgProject(
            bytes = bytes,
            titleName = titleName,
            audioFilePath = _project.value.audioFilePath,
            audioFileName = _project.value.audioFileName
        )
        if (built == null) {
            _statusMessage.value = "Selected file contains no valid CD+G packets"
            return
        }
        val (imported, msg) = built
        playback.pause()
        applyProjectReplacement(imported, reloadAudio = false, pushUndo = true)
        _hasUnsavedEdits.value = false
        playback.seekTo(0L)
        _statusMessage.value = msg
    }

    fun openZipUri(uri: Uri, fileName: String? = null) {
        viewModelScope.launch {
            val extracted = ZipHandler.extractMp3GZip(appContext, uri)
            if (extracted == null) {
                _statusMessage.value = "No .cdg found inside ZIP"
                return@launch
            }
            val built = withContext(Dispatchers.Default) {
                buildImportedCdgProject(
                    bytes = extracted.cdgBytes,
                    titleName = extracted.baseName,
                    audioFilePath = extracted.audioFile?.absolutePath,
                    audioFileName = extracted.audioFile?.name,
                    embeddedProjectJson = extracted.projectJson
                )
            }
            if (built == null) {
                _statusMessage.value = "ZIP contains no valid CD+G packets"
                return@launch
            }
            val (imported, msg) = built
            playback.pause()
            applyProjectReplacement(imported, reloadAudio = true, pushUndo = true)
            _hasUnsavedEdits.value = false
            playback.seekTo(0L)
            _statusMessage.value = msg
        }
    }

    fun openProjectFileUri(uri: Uri, fileName: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val rawText = appContext.contentResolver.openInputStream(uri)?.use {
                    it.bufferedReader(Charsets.UTF_8).readText()
                } ?: return@launch
                val restored = ProjectSerializer.fromJson(org.json.JSONObject(rawText))
                val validAudioPath = restored.audioFilePath?.takeIf { File(it).exists() }
                val cleanProject = restored.copy(
                    audioFilePath = validAudioPath,
                    audioFileName = if (validAudioPath != null) restored.audioFileName else null
                )
                withContext(Dispatchers.Main) {
                    playback.pause()
                    applyProjectReplacement(cleanProject, reloadAudio = true, pushUndo = true)
                    _hasUnsavedEdits.value = false
                    playback.seekTo(0L)
                    _statusMessage.value = "Opened editable project: ${cleanProject.title}"
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Could not open project file: ${e.message ?: "invalid format"}"
                }
            }
        }
    }

    fun resetImportedEdits() {
        val current = _project.value
        if (current.sourceMode != SourceMode.IMPORTED_CDG || !current.hasUserEditsOverOriginal) return
        val decompiled = CdgDecompiler.decompile(current.originalPackets)
        updateProject { proj ->
            proj.copy(
                palette = decompiled.palette,
                paletteEvents = decompiled.paletteEvents,
                clearEvents = decompiled.clearEvents,
                graphicLayers = decompiled.graphicLayers,
                lyricLines = decompiled.lyricLines,
                lyricConfig = decompiled.lyricConfig,
                rawOverrides = emptyList(),
                importedRegions = decompiled.importedRegions,
                importedOriginalPalette = decompiled.palette,
                importedOriginalAlignment = decompiled.lyricConfig.textAlignment,
                importedOriginalGraphicIds = decompiled.graphicLayers.map { it.id }.toSet(),
                importedOriginalClearIds = decompiled.clearEvents.map { it.id }.toSet(),
                importedOriginalPaletteEventIds = decompiled.paletteEvents.map { it.id }.toSet(),
                rebuildImportedFromTracks = false
            )
        }
        _statusMessage.value = "Reset edits back to original imported .CDG"
    }

    fun attachAudioUri(uri: Uri, fileName: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val name = fileName ?: queryFileName(uri) ?: "audio"
            val destFile = File(appContext.filesDir, "audio_${System.currentTimeMillis()}_$name")
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output -> input.copyTo(output) }
            }
            val analysis = AudioAnalyzer.analyze(appContext, destFile.absolutePath)
            withContext(Dispatchers.Main) {
                _waveformPeaks.value = analysis.waveformPeaks
                _onsetTimestampsMs.value = analysis.onsetTimestampsMs
                updateProject {
                    it.copy(
                        audioFilePath = destFile.absolutePath,
                        audioFileName = name,
                        durationMs = maxOf(analysis.durationMs, 5000L)
                    )
                }
                _statusMessage.value = "Loaded audio: $name"
            }
        }
    }

    // Canvas drawing actions
    fun setCanvasTool(tool: CanvasDrawTool) { _canvasTool.value = tool }
    fun setCanvasColor(idx: Int) { _canvasColorIndex.value = idx.coerceIn(0, 15) }
    fun setBrushSize(size: Int) { _brushSize.value = size.coerceIn(1, 5) }
    fun toggleTileGrid() { _showTileGrid.value = !_showTileGrid.value }
    fun toggleSafeArea() { _showSafeArea.value = !_showSafeArea.value }
    fun setCanvasText(txt: String) { _canvasTextInput.value = txt }
    fun setCanvasFont(font: StudioFontOption) { _canvasFont.value = font }
    fun setCanvasFontSize(px: Int) { _canvasFontSize.value = px.coerceIn(8, 32) }

    private fun ensureCanvasDraft(): ByteArray {
        val existing = canvasDraftPixels
        if (existing != null) return existing
        val dec = CdgDecoder()
        val pkts = _compiled.value?.packets ?: emptyList()
        val limit = _currentPacketIndex.value.coerceIn(0, pkts.size)
        for (i in 0 until limit) dec.processPacket(pkts[i])
        val copy = dec.pixels.copyOf()
        canvasDraftPixels = copy
        _hasCanvasDraft.value = true
        return copy
    }

    fun onCanvasTap(x: Int, y: Int) {
        val buf = ensureCanvasDraft()
        val color = _canvasColorIndex.value
        when (_canvasTool.value) {
            CanvasDrawTool.PENCIL -> CanvasToolEngine.setPixel(buf, x, y, color, _brushSize.value)
            CanvasDrawTool.FLOOD_FILL -> CanvasToolEngine.floodFill(buf, x, y, color)
            CanvasDrawTool.TEXT -> {
                val cfg = _project.value.lyricConfig
                CanvasToolEngine.stampText(
                    buffer = buf,
                    text = _canvasTextInput.value,
                    x = x,
                    y = y,
                    colorIndex = color,
                    font = _canvasFont.value,
                    fontSizePx = _canvasFontSize.value,
                    rasterizer = rasterizer,
                    outlineColorIndex = if (cfg.textOutlineEnabled) cfg.outlineColorIndex else null,
                    outlineThicknessPx = cfg.textOutlineThicknessPx,
                    shadowColorIndex = if (cfg.textShadowEnabled) cfg.shadowColorIndex else null,
                    shadowOffsetX = cfg.textShadowOffsetX,
                    shadowOffsetY = cfg.textShadowOffsetY
                )
            }
            else -> CanvasToolEngine.setPixel(buf, x, y, color, _brushSize.value)
        }
        renderMonitorFrame(_currentPacketIndex.value)
    }

    fun onCanvasDragStart(x: Int, y: Int) {
        val buf = ensureCanvasDraft()
        dragStartX = x
        dragStartY = y
        lastDrawX = x
        lastDrawY = y
        shapeBaselinePixels = buf.copyOf()
        if (_canvasTool.value == CanvasDrawTool.PENCIL) {
            CanvasToolEngine.setPixel(buf, x, y, _canvasColorIndex.value, _brushSize.value)
            renderMonitorFrame(_currentPacketIndex.value)
        }
    }

    fun onCanvasDragMove(x: Int, y: Int) {
        val buf = ensureCanvasDraft()
        val color = _canvasColorIndex.value
        val brush = _brushSize.value
        when (_canvasTool.value) {
            CanvasDrawTool.PENCIL -> {
                CanvasToolEngine.drawLine(buf, lastDrawX, lastDrawY, x, y, color, brush)
                lastDrawX = x
                lastDrawY = y
            }
            CanvasDrawTool.LINE -> {
                shapeBaselinePixels?.copyInto(buf)
                CanvasToolEngine.drawLine(buf, dragStartX, dragStartY, x, y, color, brush)
            }
            CanvasDrawTool.RECT_OUTLINE -> {
                shapeBaselinePixels?.copyInto(buf)
                CanvasToolEngine.drawRect(buf, dragStartX, dragStartY, x, y, color, filled = false, brushSize = brush)
            }
            CanvasDrawTool.RECT_FILL -> {
                shapeBaselinePixels?.copyInto(buf)
                CanvasToolEngine.drawRect(buf, dragStartX, dragStartY, x, y, color, filled = true, brushSize = brush)
            }
            CanvasDrawTool.OVAL_OUTLINE -> {
                shapeBaselinePixels?.copyInto(buf)
                CanvasToolEngine.drawOval(buf, dragStartX, dragStartY, x, y, color, filled = false, brushSize = brush)
            }
            CanvasDrawTool.OVAL_FILL -> {
                shapeBaselinePixels?.copyInto(buf)
                CanvasToolEngine.drawOval(buf, dragStartX, dragStartY, x, y, color, filled = true, brushSize = brush)
            }
            else -> {}
        }
        renderMonitorFrame(_currentPacketIndex.value)
    }

    fun onCanvasDragEnd() {
        shapeBaselinePixels = null
    }

    fun commitCanvasLayer(transition: GraphicTransition) {
        val draft = ensureCanvasDraft().copyOf()
        val tMs = playback.positionMs.value
        updateProject { proj ->
            proj.copy(
                graphicLayers = proj.graphicLayers + GraphicLayerItem(
                    timeMs = tMs,
                    durationMs = 3000L,
                    name = "Canvas ${proj.graphicLayers.size + 1}",
                    pixelsIndexed = draft,
                    transition = transition,
                    transitionDurationMs = if (transition == GraphicTransition.NONE) 0 else 700
                )
            )
        }
        canvasDraftPixels = null
        _hasCanvasDraft.value = false
        _statusMessage.value = "Added Canvas graphic layer at ${com.example.ui.screens.formatMsShort(tMs)}"
    }

    fun discardCanvasDraft() {
        canvasDraftPixels = null
        _hasCanvasDraft.value = false
        renderMonitorFrame(_currentPacketIndex.value)
    }

    fun canvasFillSafeArea() {
        val buf = ensureCanvasDraft()
        CanvasToolEngine.fillSafeArea(buf, _canvasColorIndex.value)
        renderMonitorFrame(_currentPacketIndex.value)
    }

    fun canvasStampRetroFrame() {
        val buf = ensureCanvasDraft()
        val primary = _canvasColorIndex.value
        val accent = ((primary + 1) % 16).let { if (it == 0) 2 else it }
        CanvasToolEngine.drawRetroFrame(buf, primaryColor = primary, accentColor = accent)
        renderMonitorFrame(_currentPacketIndex.value)
    }

    fun canvasFlipHorizontal() {
        val buf = ensureCanvasDraft()
        CanvasToolEngine.flipHorizontal(buf)
        renderMonitorFrame(_currentPacketIndex.value)
    }

    fun canvasFlipVertical() {
        val buf = ensureCanvasDraft()
        CanvasToolEngine.flipVertical(buf)
        renderMonitorFrame(_currentPacketIndex.value)
    }

    fun canvasInvertColors() {
        val buf = ensureCanvasDraft()
        CanvasToolEngine.invertColors(buf)
        renderMonitorFrame(_currentPacketIndex.value)
    }

    fun deleteGraphicLayer(id: String) {
        updateProject { proj ->
            proj.copy(graphicLayers = proj.graphicLayers.filterNot { it.id == id })
        }
        _statusMessage.value = "Removed graphic layer"
    }

    fun updatePaletteColor(index: Int, color: CdgColor) {
        updateProject { proj ->
            val nextPal = proj.palette.toMutableList()
            if (index in nextPal.indices) nextPal[index] = color
            proj.copy(palette = nextPal)
        }
    }

    fun applyScreenBackground(preset: ScreenBackgroundPreset) {
        updateProject { proj ->
            val cfg = proj.lyricConfig
            val bgIdx = cfg.bgColorIndex.coerceIn(0, 15)
            val outlineIdx = cfg.outlineColorIndex.coerceIn(0, 15)
            val shadowIdx = cfg.shadowColorIndex.coerceIn(0, 15)

            fun patchPalette(source: List<CdgColor>): List<CdgColor> {
                val next = if (source.size == 16) source.toMutableList() else CdgColor.defaultStudioPalette().toMutableList()
                next[bgIdx] = preset.color
                if (outlineIdx != bgIdx) next[outlineIdx] = CdgColor.BLACK
                if (shadowIdx != bgIdx) next[shadowIdx] = CdgColor.BLACK
                return next
            }

            proj.copy(
                palette = patchPalette(proj.palette),
                paletteEvents = proj.paletteEvents.map { ev ->
                    ev.copy(colors = patchPalette(ev.colors))
                },
                lyricConfig = cfg.copy(borderColorIndex = bgIdx)
            )
        }
        _statusMessage.value = "CD+G background: ${preset.label}"
    }

    fun addPaletteFadeOrCycle(fadeMs: Int, cycleSteps: Int) {
        val tMs = playback.positionMs.value
        updateProject { proj ->
            val shifted = proj.palette.toMutableList()
            if (fadeMs > 0) {
                val c = shifted[2]
                shifted[2] = CdgColor(15 - c.r4, c.g4, 15 - c.b4)
            }
            proj.copy(
                paletteEvents = proj.paletteEvents + PaletteEvent(
                    timeMs = tMs,
                    colors = shifted,
                    fadeDurationMs = fadeMs,
                    cycleSteps = cycleSteps,
                    cycleIntervalMs = 160
                )
            )
        }
        _statusMessage.value = if (fadeMs > 0) "Added Palette Fade" else "Added Color Cycle"
    }

    // Timeline editing actions
    fun moveLyricLine(id: String, newStartMs: Long, newEndMs: Long) {
        val safeStart = newStartMs.coerceAtLeast(0L)
        val safeEnd = newEndMs.coerceAtLeast(safeStart + 200L)
        updateProject { proj ->
            val updated = proj.lyricLines.map { line ->
                if (line.id != id) line
                else {
                    val durScale = if (line.endMs > line.startMs) {
                        (safeEnd - safeStart).toDouble() / (line.endMs - line.startMs).toDouble()
                    } else 1.0
                    line.copy(
                        startMs = safeStart,
                        endMs = safeEnd,
                        isTimed = true,
                        syllables = line.syllables.map { s ->
                            val relStart = ((s.startMs - line.startMs) * durScale).toLong()
                            val relEnd = ((s.endMs - line.startMs) * durScale).toLong().coerceAtLeast(relStart + 40L)
                            val sStart = (safeStart + relStart).coerceAtLeast(0L)
                            val sEnd = (safeStart + relEnd).coerceAtLeast(sStart + 40L)
                            s.copy(startMs = sStart, endMs = sEnd)
                        }
                    )
                }
            }
            proj.copy(lyricLines = updated)
        }
    }

    fun moveGraphicLayer(id: String, newTimeMs: Long, newDurationMs: Long) {
        updateProject { proj ->
            proj.copy(
                graphicLayers = proj.graphicLayers.map {
                    if (it.id == id) it.copy(timeMs = newTimeMs, durationMs = newDurationMs) else it
                },
                importedOriginalGraphicIds = proj.importedOriginalGraphicIds - id
            )
        }
    }

    fun movePaletteEvent(id: String, newTimeMs: Long) {
        updateProject { proj ->
            proj.copy(
                paletteEvents = proj.paletteEvents.map {
                    if (it.id == id) it.copy(timeMs = newTimeMs) else it
                },
                importedOriginalPaletteEventIds = proj.importedOriginalPaletteEventIds - id
            )
        }
    }

    fun moveClearEvent(id: String, newTimeMs: Long) {
        updateProject { proj ->
            proj.copy(
                clearEvents = proj.clearEvents.map {
                    if (it.id == id) it.copy(timeMs = newTimeMs) else it
                },
                importedOriginalClearIds = proj.importedOriginalClearIds - id
            )
        }
    }

    fun addClearAtPlayhead() {
        val tMs = playback.positionMs.value
        updateProject { proj ->
            proj.copy(
                clearEvents = proj.clearEvents + ClearEvent(
                    timeMs = tMs,
                    colorIndex = proj.lyricConfig.bgColorIndex,
                    borderColorIndex = proj.lyricConfig.borderColorIndex
                )
            )
        }
    }

    fun deleteClearEvent(id: String) {
        updateProject { proj -> proj.copy(clearEvents = proj.clearEvents.filterNot { it.id == id }) }
    }

    fun toggleAllowOverwriteOriginal(allow: Boolean) {
        updateProject { it.copy(allowOverwriteOriginal = allow) }
    }

    // Lyric Studio actions
    fun addLyricLine(text: String) {
        val lastEnd = _project.value.lyricLines.filter { it.isTimed }.maxOfOrNull { it.endMs } ?: 2000L
        val start = maxOf(lastEnd + 300L, playback.positionMs.value)
        val end = start + 3000L
        val newLine = LyricLine(
            id = UUID.randomUUID().toString(),
            text = text,
            startMs = start,
            endMs = end,
            syllables = LyricParsers.estimateWordSyllables(text, start, end),
            isTimed = true
        )
        updateProject { it.copy(lyricLines = it.lyricLines + newLine) }
    }

    fun updateLyricLine(updated: LyricLine) {
        updateProject { proj ->
            proj.copy(lyricLines = proj.lyricLines.map { if (it.id == updated.id) updated else it })
        }
    }

    fun deleteLyricLine(id: String) {
        updateProject { proj -> proj.copy(lyricLines = proj.lyricLines.filterNot { it.id == id }) }
    }

    fun updateLyricConfig(cfg: LyricDisplayConfig) {
        updateProject { it.copy(lyricConfig = cfg) }
    }

    /**
     * Adjusts the Unsung or Sung/Wipe outline color smoothly along Black (0) -> White (15)
     * using dedicated palette slots (12 = custom unsung outline, 13 = custom sung outline)
     * so background (0), text fills (1..2), and black shadow (5) are never disturbed.
     */
    fun setLyricOutlineGrayscale(isSungOutline: Boolean, level0To15: Int) {
        val lvl = level0To15.coerceIn(0, 15)
        val slot = if (isSungOutline) 13 else 12
        val color = CdgColor(lvl, lvl, lvl)
        updateProject { proj ->
            val pal = proj.palette.toMutableList()
            while (pal.size < 16) pal.add(CdgColor.BLACK)
            pal[slot] = color
            val nextCfg = if (isSungOutline) {
                proj.lyricConfig.copy(textOutlineEnabled = true, sungOutlineColorIndex = slot)
            } else {
                proj.lyricConfig.copy(textOutlineEnabled = true, outlineColorIndex = slot)
            }
            proj.copy(palette = pal, lyricConfig = nextCfg)
        }
    }

    /**
     * Applies an outline wipe preset (e.g. Black -> White) cleanly using guaranteed Black/White colors.
     */
    fun applyLyricOutlinePreset(unsungOutline: CdgColor, sungOutline: CdgColor) {
        updateProject { proj ->
            val pal = proj.palette.toMutableList()
            while (pal.size < 16) pal.add(CdgColor.BLACK)
            val unsungIdx = if (unsungOutline == CdgColor.BLACK && pal[5] == CdgColor.BLACK) {
                5
            } else if (unsungOutline == CdgColor.WHITE && pal[1] == CdgColor.WHITE) {
                1
            } else {
                pal[12] = unsungOutline
                12
            }
            val sungIdx = if (sungOutline == unsungOutline) {
                unsungIdx
            } else if (sungOutline == CdgColor.WHITE && pal[1] == CdgColor.WHITE) {
                1
            } else if (sungOutline == CdgColor.BLACK && pal[5] == CdgColor.BLACK) {
                5
            } else {
                pal[13] = sungOutline
                13
            }
            proj.copy(
                palette = pal,
                lyricConfig = proj.lyricConfig.copy(
                    textOutlineEnabled = true,
                    outlineColorIndex = unsungIdx,
                    sungOutlineColorIndex = sungIdx
                )
            )
        }
    }

    fun addClearLineAtPlayhead() {
        val tMs = playback.positionMs.value
        val clearLine = LyricLine(
            id = UUID.randomUUID().toString(),
            text = "",
            startMs = tMs,
            endMs = tMs + 100L,
            syllables = emptyList(),
            isTimed = true
        )
        updateProject { proj ->
            val merged = (proj.lyricLines + clearLine).sortedBy { if (it.isTimed) it.startMs else Long.MAX_VALUE }
            proj.copy(lyricLines = merged)
        }
        _statusMessage.value = "Inserted lyric clear break at ${com.example.ui.screens.formatMsShort(tMs)}"
    }

    fun autoTimeUntimedLyrics() {
        val proj = _project.value
        val untimedIndices = proj.lyricLines.mapIndexedNotNull { idx, line ->
            if (!line.isTimed && !line.isClearLine) idx else null
        }
        if (untimedIndices.isEmpty()) {
            _statusMessage.value = "All lyric lines are already timed"
            return
        }
        val titleOffset = if (proj.lyricConfig.titleCardEnabled) proj.lyricConfig.titleCardDurationMs + 600L else 1000L
        val lastTimedEnd = proj.lyricLines.filter { it.isTimed && !it.isClearLine }.maxOfOrNull { it.endMs }
        val startBase = maxOf(titleOffset, (lastTimedEnd ?: 0L) + 400L)
        val totalDuration = maxOf(proj.durationMs, playback.durationMs.value, startBase + untimedIndices.size * 2600L)
        val availableMs = (totalDuration - startBase - 600L).coerceAtLeast(untimedIndices.size * 1200L)
        val slotMs = (availableMs / untimedIndices.size).coerceIn(1400L, 4200L)
        val singMs = (slotMs * 0.85).toLong().coerceAtLeast(900L)

        updateProject { current ->
            val mutable = current.lyricLines.toMutableList()
            untimedIndices.forEachIndexed { order, lineIdx ->
                val line = mutable[lineIdx]
                val s = startBase + order * slotMs
                val e = s + singMs
                mutable[lineIdx] = line.copy(
                    startMs = s,
                    endMs = e,
                    syllables = LyricParsers.estimateWordSyllables(line.text, s, e),
                    isTimed = true
                )
            }
            val newDur = maxOf(current.durationMs, (mutable.maxOfOrNull { it.endMs } ?: 0L) + 1500L)
            current.copy(lyricLines = mutable, durationMs = newDur)
        }
        _statusMessage.value = "Auto-timed ${untimedIndices.size} untimed lyric line(s)"
    }

    fun splitLineIntoSyllables(lineId: String) {
        updateProject { proj ->
            val updated = proj.lyricLines.map { line ->
                if (line.id != lineId) line
                else {
                    val words = line.text.split(' ').filter { it.isNotEmpty() }
                    val parts = mutableListOf<String>()
                    words.forEachIndexed { wIdx, w ->
                        val pieces = splitWordIntoSyllables(w)
                        pieces.forEachIndexed { pIdx, p ->
                            parts.add(if (pIdx == pieces.lastIndex && wIdx < words.lastIndex) "$p " else p)
                        }
                    }
                    val total = (line.endMs - line.startMs).coerceAtLeast(parts.size * 80L)
                    val step = total / parts.size.coerceAtLeast(1)
                    val syls = parts.mapIndexed { idx, txt ->
                        val s = line.startMs + idx * step
                        val e = if (idx == parts.lastIndex) line.endMs else s + step
                        LyricSyllable(txt, s, e, isEstimated = true)
                    }
                    line.copy(syllables = syls)
                }
            }
            proj.copy(lyricLines = updated)
        }
    }

    private fun splitWordIntoSyllables(word: String): List<String> {
        if (word.length <= 3) return listOf(word)
        val vowels = setOf('a', 'e', 'i', 'o', 'u', 'y', 'A', 'E', 'I', 'O', 'U', 'Y')
        val out = mutableListOf<String>()
        var cur = StringBuilder()
        var seenVowel = false
        for (i in word.indices) {
            val ch = word[i]
            cur.append(ch)
            if (ch in vowels) {
                seenVowel = true
            } else if (seenVowel && i + 1 < word.length && word[i + 1] in vowels && cur.length >= 2) {
                out.add(cur.toString())
                cur = StringBuilder()
                seenVowel = false
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return if (out.isEmpty()) listOf(word) else out
    }

    fun tapSyncMark(lineIdx: Int, tokenIdx: Int, granularity: TapSyncGranularity) {
        val nowMs = playback.positionMs.value
        updateProject { proj ->
            val lines = proj.lyricLines.toMutableList()
            val target = lines.getOrNull(lineIdx) ?: return@updateProject proj
            if (granularity == TapSyncGranularity.LINE) {
                val dur = (target.endMs - target.startMs).takeIf { it > 300L } ?: 3000L
                val nextStart = lines.getOrNull(lineIdx + 1)?.takeIf { it.isTimed }?.startMs
                val endMs = if (nextStart != null && nextStart > nowMs + 200L) minOf(nowMs + dur, nextStart - 50L) else nowMs + dur
                val updatedSyls = LyricParsers.estimateWordSyllables(target.text, nowMs, endMs)
                    .map { it.copy(isEstimated = false) }
                lines[lineIdx] = target.copy(startMs = nowMs, endMs = endMs, syllables = updatedSyls, isTimed = true)
            } else {
                val existing = if (target.syllables.isNotEmpty()) target.syllables.toMutableList()
                else target.text.split(' ').filter { it.isNotEmpty() }.map {
                    LyricSyllable("$it ", nowMs, nowMs + 400L, isEstimated = false)
                }.toMutableList()
                if (tokenIdx in existing.indices) {
                    if (tokenIdx > 0) {
                        val prev = existing[tokenIdx - 1]
                        existing[tokenIdx - 1] = prev.copy(
                            endMs = maxOf(prev.startMs + 60L, nowMs),
                            isEstimated = false
                        )
                    }
                    val cur = existing[tokenIdx]
                    val nextEnd = maxOf(nowMs + 350L, cur.endMs)
                    existing[tokenIdx] = cur.copy(startMs = nowMs, endMs = nextEnd, isEstimated = false)
                    val newLineStart = if (tokenIdx == 0) nowMs else minOf(target.startMs, existing.first().startMs)
                    val newLineEnd = maxOf(existing.last().endMs, nowMs + 350L)
                    lines[lineIdx] = target.copy(
                        startMs = newLineStart,
                        endMs = newLineEnd,
                        syllables = existing,
                        isTimed = true
                    )
                }
            }
            proj.copy(lyricLines = lines)
        }
    }

    // Playback, scan speed & scrub
    fun setPreviewScanSpeed(speed: Float, isCustom: Boolean = false) {
        val clamped = speed.coerceIn(PlaybackEngine.MIN_SCAN_SPEED, PlaybackEngine.MAX_SCAN_SPEED)
        _isCustomScanSpeed.value = isCustom
        playback.setScanSpeed(clamped)
        if (!isCustom) {
            _customScanSpeedText.value = if (clamped % 1f == 0f) {
                clamped.toInt().toString()
            } else {
                String.format(java.util.Locale.US, "%.2f", clamped).trimEnd('0').trimEnd('.')
            }
        }
    }

    fun setCustomScanSpeedText(text: String) {
        _isCustomScanSpeed.value = true
        _customScanSpeedText.value = text
        val parsed = text.replace(',', '.').toFloatOrNull()
        if (parsed != null && parsed > 0f) {
            playback.setScanSpeed(parsed)
        }
    }

    fun scanStep(direction: Int) {
        val stepPackets = (150f * playback.scanSpeed.value).toInt().coerceIn(30, 6000)
        stepPacket(direction * stepPackets)
    }

    fun stepPacket(delta: Int) {
        playback.pause()
        val total = _compiled.value?.packets?.size ?: 0
        val nextPkt = (_currentPacketIndex.value + delta).coerceIn(0, total)
        val ms = CdgCompiler.packetToMs(nextPkt)
        playback.seekTo(ms)
        _currentPacketIndex.value = nextPkt
        renderMonitorFrame(nextPkt)
    }

    fun seekToPacket(packetIndex: Int) {
        playback.pause()
        val total = _compiled.value?.packets?.size ?: 0
        val clamped = packetIndex.coerceIn(0, total)
        val ms = CdgCompiler.packetToMs(clamped)
        playback.seekTo(ms)
        _currentPacketIndex.value = clamped
        renderMonitorFrame(clamped)
    }

    fun seekToMs(ms: Long, isScrubbing: Boolean = false) {
        playback.seekTo(ms, isScrubbing = isScrubbing)
        val total = _compiled.value?.packets?.size ?: 0
        val pkt = CdgCompiler.msToPacket(ms.coerceAtLeast(0L)).coerceIn(0, total)
        _currentPacketIndex.value = pkt
        renderMonitorFrame(pkt, force = false)
    }

    private fun loadAudioAndCompile(project: CdgProject, reloadAudio: Boolean) {
        if (reloadAudio) {
            playback.loadAudio(project.audioFilePath, project.durationMs)
            val path = project.audioFilePath
            if (!path.isNullOrBlank()) {
                viewModelScope.launch {
                    val analysis = AudioAnalyzer.analyze(appContext, path)
                    _waveformPeaks.value = analysis.waveformPeaks
                    _onsetTimestampsMs.value = analysis.onsetTimestampsMs
                }
            } else {
                _waveformPeaks.value = emptyList()
                _onsetTimestampsMs.value = emptyList()
            }
        } else {
            playback.setDurationFallback(project.durationMs)
        }

        compileJob?.cancel()
        compileJob = viewModelScope.launch(Dispatchers.Default) {
            val result = CdgCompiler.compile(project, rasterizer)
            // Adaptive snapshot spacing caps RAM usage on 4+ minute songs while keeping seeks <1ms
            val interval = (result.packets.size / 160).coerceIn(150, 450)
            val builtCache = CdgSnapshotCache.build(result.packets, intervalPackets = interval)
            val pkt = CdgCompiler.msToPacket(playback.positionMs.value).coerceIn(0, result.packets.size)
            withContext(Dispatchers.Main) {
                snapshotCache = builtCache
                _compiled.value = result
                _currentPacketIndex.value = pkt
                renderMonitorFrame(pkt, force = true)
            }
        }
    }

    private fun scheduleAutosave(project: CdgProject) {
        autosaveJob?.cancel()
        autosaveJob = viewModelScope.launch(Dispatchers.IO) {
            delay(500L)
            ProjectSerializer.saveAutosave(appContext, project)
        }
    }

    // Phase 3: Stage Mode, Photo-to-CD+G, Smart Snap, CD+G Doctor, Packet Inspector, Batch Maker
    fun setStageMode(enabled: Boolean) { _isStageMode.value = enabled }
    fun setStageKey(semitones: Int) {
        val clamped = semitones.coerceIn(-6, 6)
        _stageKeySemitones.value = clamped
        playback.setTempoAndKey(_stageTempoPercent.value, clamped)
    }
    fun setStageTempo(tempoPct: Int) {
        val clamped = tempoPct.coerceIn(50, 150)
        _stageTempoPercent.value = clamped
        playback.setTempoAndKey(clamped, _stageKeySemitones.value)
    }
    fun toggleStageCrt() { _stageCrtScanlines.value = !_stageCrtScanlines.value }

    fun loadPhotoForConversion(uri: Uri) {
        viewModelScope.launch {
            val bmp = PhotoToCdgConverter.loadBitmapFromUri(appContext, uri)
            pendingPhotoBitmap = bmp
            recomputePhotoPreview()
        }
    }

    fun updatePhotoOptions(crop: PhotoCropMode, dither: DitherMode, transition: GraphicTransition) {
        _photoCropMode.value = crop
        _photoDitherMode.value = dither
        _photoTransition.value = transition
        recomputePhotoPreview()
    }

    private fun recomputePhotoPreview() {
        val bmp = pendingPhotoBitmap ?: return
        viewModelScope.launch {
            val preview = PhotoToCdgConverter.convert(bmp, _photoCropMode.value, _photoDitherMode.value)
            _photoPreview.value = preview
        }
    }

    fun applyPhotoToTimeline() {
        val preview = _photoPreview.value ?: return
        val tMs = playback.positionMs.value
        val durMs = (preview.estimatedDrawSeconds * 1000f).toLong().coerceAtLeast(1500L)
        updateProject { proj ->
            proj.copy(
                paletteEvents = proj.paletteEvents + PaletteEvent(
                    timeMs = tMs,
                    colors = preview.palette,
                    fadeDurationMs = 0
                ),
                graphicLayers = proj.graphicLayers + GraphicLayerItem(
                    timeMs = tMs,
                    durationMs = durMs + 2000L,
                    name = "Photo Slide",
                    pixelsIndexed = preview.pixelsIndexed,
                    transition = _photoTransition.value,
                    transitionDurationMs = if (_photoTransition.value == GraphicTransition.NONE) 0 else 800
                )
            )
        }
        _statusMessage.value = "Inserted Photo (~${preview.estimatedPackets} packets)"
    }

    fun runSmartSnap(windowMs: Long) {
        val onsets = _onsetTimestampsMs.value
        if (onsets.isEmpty()) {
            _statusMessage.value = "No audio onsets detected"
            return
        }
        val result = SmartSnapEngine.snapToOnsets(_project.value.lyricLines, onsets, windowMs)
        updateProject { it.copy(lyricLines = result.updatedLines) }
        _statusMessage.value = "Smart Snap aligned ${result.snappedSyllablesCount} syllables to audio onsets"
    }

    fun runDoctorScan() {
        val comp = _compiled.value ?: return
        _doctorReport.value = CdgDoctor.diagnose(
            packets = comp.packets,
            audioDurationMs = playback.durationMs.value,
            budgetReport = comp.budgetReport
        )
    }

    fun runDoctorRepair() {
        val comp = _compiled.value ?: return
        val repaired = CdgDoctor.repair(comp.packets, playback.durationMs.value)
        updateProject { proj ->
            if (proj.sourceMode == SourceMode.IMPORTED_CDG) {
                proj.copy(originalPackets = repaired, rawOverrides = emptyList())
            } else {
                proj.copy(
                    sourceMode = SourceMode.IMPORTED_CDG,
                    originalPackets = repaired,
                    allowOverwriteOriginal = true
                )
            }
        }
        _doctorReport.value = CdgDoctor.diagnose(repaired, playback.durationMs.value)
        _statusMessage.value = "CD+G stream repaired"
    }

    fun shiftSyncMs(deltaMs: Long) {
        updateProject { proj ->
            if (proj.sourceMode == SourceMode.IMPORTED_CDG && proj.lyricLines.isEmpty()) {
                val base = _compiled.value?.packets ?: proj.originalPackets
                val shifted = CdgDoctor.shiftPacketsByMs(base, deltaMs)
                proj.copy(originalPackets = shifted)
            } else {
                val shiftedLyrics = proj.lyricLines.map { line ->
                    if (!line.isTimed) line
                    else line.copy(
                        startMs = (line.startMs + deltaMs).coerceAtLeast(0L),
                        endMs = (line.endMs + deltaMs).coerceAtLeast(100L),
                        syllables = line.syllables.map { s ->
                            s.copy(
                                startMs = (s.startMs + deltaMs).coerceAtLeast(0L),
                                endMs = (s.endMs + deltaMs).coerceAtLeast(40L)
                            )
                        }
                    )
                }
                val shiftedLayers = proj.graphicLayers.map { it.copy(timeMs = (it.timeMs + deltaMs).coerceAtLeast(0L)) }
                proj.copy(lyricLines = shiftedLyrics, graphicLayers = shiftedLayers)
            }
        }
        _statusMessage.value = "Shifted sync by ${if (deltaMs > 0) "+$deltaMs" else "$deltaMs"} ms"
    }

    fun savePacketOverride(packetIndex: Int, newPacket: com.example.cdg.CdgPacket) {
        updateProject { proj ->
            val currentPackets = _compiled.value?.packets ?: proj.originalPackets
            if (proj.sourceMode == SourceMode.IMPORTED_CDG) {
                val filtered = proj.rawOverrides.filterNot { it.packetIndex == packetIndex }
                proj.copy(rawOverrides = filtered + RawPacketOverride(packetIndex, newPacket))
            } else {
                val mutable = currentPackets.toMutableList()
                if (packetIndex in mutable.indices) mutable[packetIndex] = newPacket
                proj.copy(
                    sourceMode = SourceMode.IMPORTED_CDG,
                    originalPackets = mutable,
                    allowOverwriteOriginal = false
                )
            }
        }
        _statusMessage.value = "Updated packet #$packetIndex"
    }

    fun selectBatchFolder(treeUri: Uri) {
        batchTreeUri = treeUri
        viewModelScope.launch(Dispatchers.IO) {
            val pairs = BatchMaker.scanFolderPairs(appContext, treeUri)
            withContext(Dispatchers.Main) {
                _batchPairs.value = pairs
                _batchProgress.value = null
                _statusMessage.value = "Found ${pairs.size} matched audio+lyrics pairs"
            }
        }
    }

    fun runBatchMaker(exportAsZip: Boolean) {
        val uri = batchTreeUri ?: return
        val pairs = _batchPairs.value
        if (pairs.isEmpty()) return
        batchJob?.cancel()
        batchJob = viewModelScope.launch {
            BatchMaker.processBatch(
                context = appContext,
                treeUri = uri,
                pairs = pairs,
                templateConfig = _project.value.lyricConfig,
                rasterizer = rasterizer,
                exportAsZip = exportAsZip,
                onProgress = { _batchProgress.value = it }
            )
        }
    }

    fun cancelBatchMaker() {
        batchJob?.cancel()
        _batchProgress.value = _batchProgress.value?.copy(isRunning = false, currentName = "Cancelled")
    }

    // Phase 4: Exports with progress and cancellation
    fun cancelExport() {
        exportJob?.cancel()
        _exportState.value = ExportTaskState(isExporting = false)
        _statusMessage.value = "Export cancelled"
    }

    fun exportProjectFile(uri: Uri) {
        val proj = _project.value
        startExportJob("Saving editable project (.cdgproj)...") {
            withContext(Dispatchers.IO) {
                val jsonBytes = ProjectSerializer.toJson(proj).toString().toByteArray(Charsets.UTF_8)
                _exportState.value = ExportTaskState(true, 0.7f, "Writing ${jsonBytes.size} bytes...")
                appContext.contentResolver.openOutputStream(uri)?.use { it.write(jsonBytes) }
            }
            _hasUnsavedEdits.value = false
            _statusMessage.value = "Saved editable project draft (.cdgproj)"
        }
    }

    fun exportCdg(uri: Uri) {
        val packets = _compiled.value?.packets ?: return
        val proj = _project.value
        startExportJob("Exporting .cdg...") {
            withContext(Dispatchers.IO) {
                val bytes = CdgStreamCodec.writeToBytes(packets)
                CdgProjectCompanion.saveCompanion(appContext, bytes, proj)
                _exportState.value = ExportTaskState(true, 0.6f, "Writing ${bytes.size} bytes...")
                appContext.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            }
            _hasUnsavedEdits.value = false
            _statusMessage.value = "Exported .cdg (${packets.size} packets)"
        }
    }

    fun exportZip(uri: Uri) {
        val packets = _compiled.value?.packets ?: return
        val proj = _project.value
        startExportJob("Packaging MP3+G .zip...") {
            val bytes = CdgStreamCodec.writeToBytes(packets)
            withContext(Dispatchers.IO) {
                CdgProjectCompanion.saveCompanion(appContext, bytes, proj)
                val projJson = ProjectSerializer.toJson(proj).toString()
                appContext.contentResolver.openOutputStream(uri)?.use { out ->
                    ZipHandler.writeMp3GZip(
                        context = appContext,
                        outputStream = out,
                        baseName = proj.title.ifBlank { "karaoke" },
                        cdgBytes = bytes,
                        audioPathOrUri = proj.audioFilePath,
                        projectJson = projJson,
                        onProgress = { p -> _exportState.value = ExportTaskState(true, p, "Packaging ZIP...") }
                    )
                }
            }
            _hasUnsavedEdits.value = false
            _statusMessage.value = "Exported MP3+G ZIP"
        }
    }

    fun exportPngFrame(uri: Uri) {
        startExportJob("Exporting PNG frame...") {
            val bmp = android.graphics.Bitmap.createBitmap(
                CdgConstants.SCREEN_WIDTH,
                CdgConstants.SCREEN_HEIGHT,
                android.graphics.Bitmap.Config.ARGB_8888
            )
            bmp.setPixels(frameArgb, 0, CdgConstants.SCREEN_WIDTH, 0, 0, CdgConstants.SCREEN_WIDTH, CdgConstants.SCREEN_HEIGHT)
            withContext(Dispatchers.IO) {
                appContext.contentResolver.openOutputStream(uri)?.use { out ->
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                }
                bmp.recycle()
            }
            _statusMessage.value = "Exported 300x216 PNG frame"
        }
    }

    fun exportLrc(uri: Uri, enhanced: Boolean) {
        val proj = _project.value
        startExportJob(if (enhanced) "Exporting Enhanced LRC..." else "Exporting LRC...") {
            val meta = LyricMetadata(
                title = proj.title,
                artist = proj.artist,
                album = proj.album,
                creator = proj.creator,
                lengthMs = proj.durationMs
            )
            val content = LrcExporter.export(meta, proj.lyricLines, enhanced = enhanced)
            withContext(Dispatchers.IO) {
                appContext.contentResolver.openOutputStream(uri)?.use {
                    it.write(content.toByteArray(Charsets.UTF_8))
                }
            }
            _statusMessage.value = if (enhanced) "Exported Enhanced .lrc" else "Exported .lrc"
        }
    }

    fun setMp4Resolution(res: Mp4ResolutionPreset) {
        _mp4Resolution.value = res
    }

    fun setMp4AspectRatio(ratio: Mp4AspectRatio) {
        _mp4AspectRatio.value = ratio
    }

    fun setMp4FrameRatePreset(preset: Mp4FrameRatePreset) {
        _mp4FrameRatePreset.value = preset
        preset.fpsValue?.let { v ->
            if (preset != Mp4FrameRatePreset.FPS_29_97 && preset != Mp4FrameRatePreset.FPS_59_94) {
                _mp4CustomFpsText.value = v.toInt().toString()
            } else {
                _mp4CustomFpsText.value = preset.label
            }
        }
    }

    fun setMp4CustomFpsText(text: String) {
        _mp4CustomFpsText.value = text
    }

    private fun currentMp4Config(): Mp4ExportConfig {
        val preset = _mp4FrameRatePreset.value
        val fps = preset.fpsValue
            ?: (_mp4CustomFpsText.value.replace(',', '.').toDoubleOrNull() ?: 30.0)
        return Mp4ExportConfig(
            resolution = _mp4Resolution.value,
            fps = fps.coerceIn(1.0, 120.0),
            aspectRatio = _mp4AspectRatio.value
        )
    }

    fun exportMp4(uri: Uri) {
        val proj = _project.value
        val existingPackets = _compiled.value?.packets
        val targetDuration = maxOf(playback.durationMs.value, proj.durationMs)
        val cfg = currentMp4Config()
        val fpsDesc = _mp4FrameRatePreset.value.let {
            if (it == Mp4FrameRatePreset.CUSTOM) String.format(java.util.Locale.US, "%.2f", cfg.safeFps) else it.label
        }
        startExportJob("Preparing MP4 ${cfg.width}x${cfg.height} (${cfg.aspectRatio.label}) @ ${fpsDesc}fps...") {
            try {
                val packets = existingPackets ?: withContext(Dispatchers.Default) {
                    CdgCompiler.compile(proj, rasterizer).packets
                }
                Mp4Exporter.exportMp4(
                    context = appContext,
                    outputUri = uri,
                    packets = packets,
                    audioPathOrUri = proj.audioFilePath,
                    durationMs = targetDuration,
                    config = cfg,
                    onProgress = { p, lbl -> _exportState.value = ExportTaskState(true, p, lbl) }
                )
                _statusMessage.value = "Exported ${cfg.resolution.label} ${cfg.aspectRatio.label} (${cfg.width}x${cfg.height}) MP4 @ ${fpsDesc}fps"
            } catch (t: Throwable) {
                runCatching {
                    android.provider.DocumentsContract.deleteDocument(appContext.contentResolver, uri)
                }
                throw t
            }
        }
    }

    fun exportBinCueToFolder(treeUri: Uri) {
        val packets = _compiled.value?.packets ?: return
        val proj = _project.value
        val base = proj.title.replace(Regex("""[^a-zA-Z0-9._ -]"""), "_").ifBlank { "karaoke" }
        startExportJob("Writing BIN + CUE (2448 B/sector)...") {
            withContext(Dispatchers.IO) {
                val dir = androidx.documentfile.provider.DocumentFile.fromTreeUri(appContext, treeUri)
                    ?: error("Cannot open folder")
                val binName = "$base.bin"
                val cueName = "$base.cue"
                dir.findFile(binName)?.delete()
                dir.findFile(cueName)?.delete()
                val binDoc = dir.createFile("application/octet-stream", binName) ?: error("Cannot create $binName")
                val cueDoc = dir.createFile("text/plain", cueName) ?: error("Cannot create $cueName")
                appContext.contentResolver.openOutputStream(binDoc.uri)?.use { binOut ->
                    appContext.contentResolver.openOutputStream(cueDoc.uri)?.use { cueOut ->
                        BinCueExporter.exportBinCue(
                            context = appContext,
                            binOut = binOut,
                            cueOut = cueOut,
                            binFileName = binName,
                            packets = packets,
                            audioPathOrUri = proj.audioFilePath,
                            durationMs = maxOf(playback.durationMs.value, proj.durationMs),
                            onProgress = { p -> _exportState.value = ExportTaskState(true, p, "Writing BIN + CUE (${(p * 100).toInt()}%)") }
                        )
                    }
                }
            }
            _statusMessage.value = "Exported $base.bin + $base.cue"
        }
    }

    private fun startExportJob(initialLabel: String, block: suspend () -> Unit) {
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            _exportState.value = ExportTaskState(isExporting = true, progress = 0.02f, label = initialLabel)
            try {
                block()
            } catch (_: kotlinx.coroutines.CancellationException) {
                // Cancelled cleanly
            } catch (e: Exception) {
                _statusMessage.value = "Export failed: ${e.message ?: "unknown error"}"
            } finally {
                _exportState.value = ExportTaskState(isExporting = false)
            }
        }
    }

    private fun queryFileName(uri: Uri): String? {
        return appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        } ?: uri.lastPathSegment
    }

    override fun onCleared() {
        super.onCleared()
        ProjectSerializer.saveAutosave(appContext, _project.value)
        ProjectSerializer.clearSessionActiveFlag(appContext)
        playback.release()
    }
}
