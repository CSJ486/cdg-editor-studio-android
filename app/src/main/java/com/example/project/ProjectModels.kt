package com.example.project

import com.example.cdg.CdgColor
import com.example.cdg.CdgConstants
import com.example.cdg.CdgPacket
import com.example.lyrics.LyricLine
import java.util.UUID

enum class SourceMode {
    NEW_PROJECT,
    IMPORTED_CDG
}

enum class GraphicTransition(val label: String) {
    NONE("Instant"),
    WIPE("Horizontal Wipe"),
    BLINDS("Venetian Blinds"),
    DISSOLVE("Pixel Dissolve"),
    IRIS("Center Iris")
}

data class PaletteEvent(
    val id: String = UUID.randomUUID().toString(),
    val timeMs: Long,
    val colors: List<CdgColor>,
    val fadeDurationMs: Int = 0,
    val cycleSteps: Int = 0,
    val cycleIntervalMs: Int = 150
)

data class ClearEvent(
    val id: String = UUID.randomUUID().toString(),
    val timeMs: Long,
    val colorIndex: Int = 0,
    val borderColorIndex: Int = 0,
    val isScreenClear: Boolean = true
)

data class GraphicLayerItem(
    val id: String = UUID.randomUUID().toString(),
    val timeMs: Long,
    val durationMs: Long = 3000L,
    val name: String = "Graphic",
    val pixelsIndexed: ByteArray, // 300 * 216
    val transition: GraphicTransition = GraphicTransition.NONE,
    val transitionDurationMs: Int = 800
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GraphicLayerItem) return false
        return id == other.id && timeMs == other.timeMs && durationMs == other.durationMs &&
            name == other.name && transition == other.transition &&
            transitionDurationMs == other.transitionDurationMs &&
            pixelsIndexed.contentEquals(other.pixelsIndexed)
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + timeMs.hashCode()
        result = 31 * result + pixelsIndexed.contentHashCode()
        return result
    }
}

data class RawPacketOverride(
    val packetIndex: Int,
    val packet: CdgPacket
)

enum class LyricDisplayMode(val label: String) {
    ROLLING_SWAP("Rolling Swap"),
    FULL_PAGE("Page Clear")
}

enum class LyricTextAlignment(val label: String) {
    LEFT("Left"),
    CENTER("Center"),
    RIGHT("Right"),
    ALTERNATING_LEFT_RIGHT("Alt L/R"),
    FIRST_LEFT_SECOND_RIGHT("1st L / 2nd R")
}

enum class LyricWipeStyle(val label: String) {
    SMOOTH_PIXEL("Smooth Wipe"),
    SYLLABLE_SNAP("Word Snap")
}

enum class ScreenBackgroundPreset(
    val label: String,
    val color: CdgColor
) {
    BLACK("Black Screen", CdgColor(0, 0, 0)),
    GREEN("Green Screen", CdgColor(0, 15, 0)),
    BLUE("Blue Screen", CdgColor(0, 0, 15)),
    RED("Red Screen", CdgColor(15, 0, 0));

    companion object {
        fun matchOrNull(color: CdgColor): ScreenBackgroundPreset? =
            entries.firstOrNull { it.color == color }
    }
}

data class LyricDisplayConfig(
    val titleCardEnabled: Boolean = true,
    val titleCardDurationMs: Long = 2800L,
    val linesPerPage: Int = 2,
    val displayMode: LyricDisplayMode = LyricDisplayMode.ROLLING_SWAP,
    val rollingReplaceDelayMs: Long = 180L,
    val textAlignment: LyricTextAlignment = LyricTextAlignment.CENTER,
    val wipeStyle: LyricWipeStyle = LyricWipeStyle.SMOOTH_PIXEL,
    val textOutlineEnabled: Boolean = true,
    val textOutlineThicknessPx: Int = 1,
    val textShadowEnabled: Boolean = true,
    val textShadowOffsetX: Int = 2,
    val textShadowOffsetY: Int = 2,
    val countdownDotsEnabled: Boolean = true,
    val countdownThresholdMs: Long = 4500L,
    val fontOption: StudioFontOption = StudioFontOption.SPACE_GROTESK,
    val fontSizePx: Int = 18,
    val bgColorIndex: Int = 0,
    val borderColorIndex: Int = 0,
    val outlineColorIndex: Int = 5,
    val sungOutlineColorIndex: Int = 5,
    val shadowColorIndex: Int = 5,
    val defaultUnsungColor: Int = 1,
    val defaultSungColor: Int = 2,
    val maleUnsungColor: Int = 6,
    val maleSungColor: Int = 7,
    val femaleUnsungColor: Int = 8,
    val femaleSungColor: Int = 9,
    val duetUnsungColor: Int = 10,
    val duetSungColor: Int = 11
)

data class CdgProject(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "Untitled Karaoke",
    val artist: String = "",
    val album: String = "",
    val creator: String = "CD+G Editor Studio",
    val durationMs: Long = 30_000L,
    val audioFilePath: String? = null,
    val audioFileName: String? = null,
    val sourceMode: SourceMode = SourceMode.NEW_PROJECT,
    val originalPackets: List<CdgPacket> = emptyList(),
    val allowOverwriteOriginal: Boolean = false,
    val palette: List<CdgColor> = CdgColor.defaultStudioPalette(),
    val paletteEvents: List<PaletteEvent> = emptyList(),
    val clearEvents: List<ClearEvent> = emptyList(),
    val graphicLayers: List<GraphicLayerItem> = emptyList(),
    val lyricLines: List<LyricLine> = emptyList(),
    val lyricConfig: LyricDisplayConfig = LyricDisplayConfig(),
    val rawOverrides: List<RawPacketOverride> = emptyList(),
    val importedRegions: List<ImportedLyricRegion> = emptyList(),
    val importedOriginalPalette: List<CdgColor>? = null,
    val importedOriginalAlignment: LyricTextAlignment? = null,
    val importedOriginalGraphicIds: Set<String> = emptySet(),
    val importedOriginalClearIds: Set<String> = emptySet(),
    val importedOriginalPaletteEventIds: Set<String> = emptySet(),
    val rebuildImportedFromTracks: Boolean = false
) {
    val hasImportedPaletteEdit: Boolean
        get() = importedOriginalPalette != null && palette != importedOriginalPalette

    val hasImportedAlignmentEdit: Boolean
        get() = importedOriginalAlignment != null && lyricConfig.textAlignment != importedOriginalAlignment

    val hasImportedRegionTimingEdit: Boolean
        get() {
            if (importedRegions.isEmpty()) return false
            val byId = lyricLines.associateBy { it.id }
            return importedRegions.any { r ->
                val line = byId[r.lyricLineId]
                line == null || line.startMs != r.originalStartMs || line.endMs != r.originalEndMs
            }
        }

    val hasImportedTextEdit: Boolean
        get() {
            if (importedRegions.isEmpty()) return false
            val byId = lyricLines.associateBy { it.id }
            if (lyricLines.size > importedRegions.size) return true
            return importedRegions.any { r ->
                val line = byId[r.lyricLineId]
                line != null && line.text != r.originalText
            }
        }

    val hasNewOverlayEvents: Boolean
        get() = paletteEvents.any { it.id !in importedOriginalPaletteEventIds } ||
            clearEvents.any { it.id !in importedOriginalClearIds } ||
            graphicLayers.any { it.id !in importedOriginalGraphicIds } ||
            (importedRegions.isEmpty() && lyricLines.isNotEmpty())

    val hasUserEditsOverOriginal: Boolean
        get() = rebuildImportedFromTracks ||
            rawOverrides.isNotEmpty() ||
            hasImportedPaletteEdit ||
            hasImportedAlignmentEdit ||
            hasImportedRegionTimingEdit ||
            hasImportedTextEdit ||
            hasNewOverlayEvents
}

data class LateGraphicWarning(
    val label: String,
    val targetTimeMs: Long,
    val actualTimeMs: Long
)

data class PacketBudgetReport(
    val totalPackets: Int,
    val usedGraphicsPackets: Int,
    val emptyPackets: Int,
    val perSecondCounts: List<Int>,
    val peakPacketsPerSecond: Int,
    val overflowSeconds: List<Int>,
    val lateWarnings: List<LateGraphicWarning>,
    val unplacedPacketsCount: Int = 0
)

data class CompiledCdgResult(
    val packets: List<CdgPacket>,
    val budgetReport: PacketBudgetReport
)
