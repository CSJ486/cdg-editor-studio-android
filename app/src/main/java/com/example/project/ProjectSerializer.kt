package com.example.project

import android.content.Context
import android.util.Base64
import com.example.cdg.CdgColor
import com.example.cdg.CdgConstants
import com.example.cdg.CdgPacket
import com.example.cdg.CdgStreamCodec
import com.example.lyrics.LyricLine
import com.example.lyrics.LyricSyllable
import com.example.lyrics.LyricVoice
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * JSON persistence for Autosave & Crash Recovery.
 */
object ProjectSerializer {

    private const val AUTOSAVE_FILE = "autosave_project.json"
    private const val RECOVERY_FLAG_FILE = "session_active.flag"

    fun markSessionActive(context: Context) {
        File(context.filesDir, RECOVERY_FLAG_FILE).writeText(System.currentTimeMillis().toString())
    }

    fun clearSessionActiveFlag(context: Context) {
        File(context.filesDir, RECOVERY_FLAG_FILE).delete()
    }

    fun hasUncleanCrashSession(context: Context): Boolean =
        File(context.filesDir, RECOVERY_FLAG_FILE).exists() &&
            File(context.filesDir, AUTOSAVE_FILE).exists()

    fun hasAutosave(context: Context): Boolean =
        File(context.filesDir, AUTOSAVE_FILE).exists()

    fun saveAutosave(context: Context, project: CdgProject) {
        try {
            val json = toJson(project).toString()
            val target = File(context.filesDir, AUTOSAVE_FILE)
            val tmp = File(context.filesDir, "$AUTOSAVE_FILE.tmp")
            tmp.writeText(json, Charsets.UTF_8)
            tmp.renameTo(target)
        } catch (_: Exception) {
        }
    }

    fun loadAutosave(context: Context): CdgProject? {
        return try {
            val file = File(context.filesDir, AUTOSAVE_FILE)
            if (!file.exists()) return null
            fromJson(JSONObject(file.readText(Charsets.UTF_8)))
        } catch (_: Exception) {
            null
        }
    }

    fun toJson(project: CdgProject): JSONObject {
        val root = JSONObject()
        root.put("id", project.id)
        root.put("title", project.title)
        root.put("artist", project.artist)
        root.put("album", project.album)
        root.put("creator", project.creator)
        root.put("durationMs", project.durationMs)
        root.put("audioFilePath", project.audioFilePath ?: "")
        root.put("audioFileName", project.audioFileName ?: "")
        root.put("sourceMode", project.sourceMode.name)
        root.put("allowOverwriteOriginal", project.allowOverwriteOriginal)

        if (project.originalPackets.isNotEmpty()) {
            val raw = CdgStreamCodec.writeToBytes(project.originalPackets)
            root.put("originalPacketsB64", Base64.encodeToString(raw, Base64.NO_WRAP))
        }

        val palArr = JSONArray()
        project.palette.forEach { c ->
            palArr.put(JSONArray().apply { put(c.r4); put(c.g4); put(c.b4) })
        }
        root.put("palette", palArr)

        val palEvArr = JSONArray()
        project.paletteEvents.forEach { pe ->
            val obj = JSONObject()
            obj.put("id", pe.id)
            obj.put("timeMs", pe.timeMs)
            obj.put("fadeDurationMs", pe.fadeDurationMs)
            obj.put("cycleSteps", pe.cycleSteps)
            obj.put("cycleIntervalMs", pe.cycleIntervalMs)
            val cols = JSONArray()
            pe.colors.forEach { c -> cols.put(JSONArray().apply { put(c.r4); put(c.g4); put(c.b4) }) }
            obj.put("colors", cols)
            palEvArr.put(obj)
        }
        root.put("paletteEvents", palEvArr)

        val clearArr = JSONArray()
        project.clearEvents.forEach { ce ->
            clearArr.put(JSONObject().apply {
                put("id", ce.id)
                put("timeMs", ce.timeMs)
                put("colorIndex", ce.colorIndex)
                put("borderColorIndex", ce.borderColorIndex)
                put("isScreenClear", ce.isScreenClear)
            })
        }
        root.put("clearEvents", clearArr)

        val layersArr = JSONArray()
        project.graphicLayers.forEach { gl ->
            layersArr.put(JSONObject().apply {
                put("id", gl.id)
                put("timeMs", gl.timeMs)
                put("durationMs", gl.durationMs)
                put("name", gl.name)
                put("transition", gl.transition.name)
                put("transitionDurationMs", gl.transitionDurationMs)
                put("pixelsB64", Base64.encodeToString(gl.pixelsIndexed, Base64.NO_WRAP))
            })
        }
        root.put("graphicLayers", layersArr)

        val lyricsArr = JSONArray()
        project.lyricLines.forEach { line ->
            val sylArr = JSONArray()
            line.syllables.forEach { s ->
                sylArr.put(JSONObject().apply {
                    put("text", s.text)
                    put("startMs", s.startMs)
                    put("endMs", s.endMs)
                    put("isEstimated", s.isEstimated)
                })
            }
            lyricsArr.put(JSONObject().apply {
                put("id", line.id)
                put("text", line.text)
                put("startMs", line.startMs)
                put("endMs", line.endMs)
                put("voice", line.voice.name)
                put("isClearLine", line.isClearLine)
                put("isTimed", line.isTimed)
                put("syllables", sylArr)
            })
        }
        root.put("lyricLines", lyricsArr)

        val cfg = project.lyricConfig
        root.put("lyricConfig", JSONObject().apply {
            put("titleCardEnabled", cfg.titleCardEnabled)
            put("titleCardDurationMs", cfg.titleCardDurationMs)
            put("linesPerPage", cfg.linesPerPage)
            put("displayMode", cfg.displayMode.name)
            put("rollingReplaceDelayMs", cfg.rollingReplaceDelayMs)
            put("textAlignment", cfg.textAlignment.name)
            put("wipeStyle", cfg.wipeStyle.name)
            put("textOutlineEnabled", cfg.textOutlineEnabled)
            put("textOutlineThicknessPx", cfg.textOutlineThicknessPx)
            put("textShadowEnabled", cfg.textShadowEnabled)
            put("textShadowOffsetX", cfg.textShadowOffsetX)
            put("textShadowOffsetY", cfg.textShadowOffsetY)
            put("countdownDotsEnabled", cfg.countdownDotsEnabled)
            put("countdownThresholdMs", cfg.countdownThresholdMs)
            put("fontOption", cfg.fontOption.name)
            put("fontSizePx", cfg.fontSizePx)
            put("bgColorIndex", cfg.bgColorIndex)
            put("borderColorIndex", cfg.borderColorIndex)
            put("outlineColorIndex", cfg.outlineColorIndex)
            put("sungOutlineColorIndex", cfg.sungOutlineColorIndex)
            put("shadowColorIndex", cfg.shadowColorIndex)
            put("defaultUnsungColor", cfg.defaultUnsungColor)
            put("defaultSungColor", cfg.defaultSungColor)
            put("maleUnsungColor", cfg.maleUnsungColor)
            put("maleSungColor", cfg.maleSungColor)
            put("femaleUnsungColor", cfg.femaleUnsungColor)
            put("femaleSungColor", cfg.femaleSungColor)
            put("duetUnsungColor", cfg.duetUnsungColor)
            put("duetSungColor", cfg.duetSungColor)
        })

        val ovArr = JSONArray()
        project.rawOverrides.forEach { ov ->
            ovArr.put(JSONObject().apply {
                put("packetIndex", ov.packetIndex)
                put("rawB64", Base64.encodeToString(ov.packet.rawBytesCopy(), Base64.NO_WRAP))
            })
        }
        root.put("rawOverrides", ovArr)

        if (project.importedRegions.isNotEmpty()) {
            val regArr = JSONArray()
            project.importedRegions.forEach { r ->
                regArr.put(JSONObject().apply {
                    put("lyricLineId", r.lyricLineId)
                    put("originalStartMs", r.originalStartMs)
                    put("originalEndMs", r.originalEndMs)
                    put("originalText", r.originalText)
                    put("drawStartPkt", r.drawStartPkt)
                    put("wipeStartPkt", r.wipeStartPkt)
                    put("wipeEndPkt", r.wipeEndPkt)
                    put("minRow", r.minRow)
                    put("maxRow", r.maxRow)
                    put("minCol", r.minCol)
                    put("maxCol", r.maxCol)
                    put("lineSlotIndex", r.lineSlotIndex)
                })
            }
            root.put("importedRegions", regArr)
        }
        project.importedOriginalAlignment?.let { root.put("importedOriginalAlignment", it.name) }
        root.put("rebuildImportedFromTracks", project.rebuildImportedFromTracks)

        return root
    }

    fun fromJson(root: JSONObject): CdgProject {
        val origPackets = if (root.has("originalPacketsB64")) {
            CdgStreamCodec.readFromBytes(Base64.decode(root.getString("originalPacketsB64"), Base64.DEFAULT))
        } else emptyList()

        val palette = mutableListOf<CdgColor>()
        val palArr = root.optJSONArray("palette")
        if (palArr != null) {
            for (i in 0 until palArr.length()) {
                val c = palArr.getJSONArray(i)
                palette.add(CdgColor(c.getInt(0), c.getInt(1), c.getInt(2)))
            }
        }

        val paletteEvents = mutableListOf<PaletteEvent>()
        val palEvArr = root.optJSONArray("paletteEvents")
        if (palEvArr != null) {
            for (i in 0 until palEvArr.length()) {
                val o = palEvArr.getJSONObject(i)
                val cols = mutableListOf<CdgColor>()
                val ca = o.getJSONArray("colors")
                for (j in 0 until ca.length()) {
                    val c = ca.getJSONArray(j)
                    cols.add(CdgColor(c.getInt(0), c.getInt(1), c.getInt(2)))
                }
                paletteEvents.add(
                    PaletteEvent(
                        id = o.getString("id"),
                        timeMs = o.getLong("timeMs"),
                        colors = cols,
                        fadeDurationMs = o.optInt("fadeDurationMs", 0),
                        cycleSteps = o.optInt("cycleSteps", 0),
                        cycleIntervalMs = o.optInt("cycleIntervalMs", 150)
                    )
                )
            }
        }

        val clearEvents = mutableListOf<ClearEvent>()
        val clArr = root.optJSONArray("clearEvents")
        if (clArr != null) {
            for (i in 0 until clArr.length()) {
                val o = clArr.getJSONObject(i)
                clearEvents.add(
                    ClearEvent(
                        id = o.getString("id"),
                        timeMs = o.getLong("timeMs"),
                        colorIndex = o.getInt("colorIndex"),
                        borderColorIndex = o.getInt("borderColorIndex"),
                        isScreenClear = o.optBoolean("isScreenClear", true)
                    )
                )
            }
        }

        val layers = mutableListOf<GraphicLayerItem>()
        val layArr = root.optJSONArray("graphicLayers")
        if (layArr != null) {
            for (i in 0 until layArr.length()) {
                val o = layArr.getJSONObject(i)
                val px = Base64.decode(o.getString("pixelsB64"), Base64.DEFAULT)
                if (px.size == CdgConstants.PIXEL_COUNT) {
                    layers.add(
                        GraphicLayerItem(
                            id = o.getString("id"),
                            timeMs = o.getLong("timeMs"),
                            durationMs = o.optLong("durationMs", 3000L),
                            name = o.optString("name", "Layer"),
                            pixelsIndexed = px,
                            transition = runCatching {
                                GraphicTransition.valueOf(o.getString("transition"))
                            }.getOrDefault(GraphicTransition.NONE),
                            transitionDurationMs = o.optInt("transitionDurationMs", 800)
                        )
                    )
                }
            }
        }

        val lines = mutableListOf<LyricLine>()
        val lyrArr = root.optJSONArray("lyricLines")
        if (lyrArr != null) {
            for (i in 0 until lyrArr.length()) {
                val o = lyrArr.getJSONObject(i)
                val syls = mutableListOf<LyricSyllable>()
                val sa = o.optJSONArray("syllables")
                if (sa != null) {
                    for (j in 0 until sa.length()) {
                        val so = sa.getJSONObject(j)
                        syls.add(
                            LyricSyllable(
                                text = so.getString("text"),
                                startMs = so.getLong("startMs"),
                                endMs = so.getLong("endMs"),
                                isEstimated = so.optBoolean("isEstimated", false)
                            )
                        )
                    }
                }
                lines.add(
                    LyricLine(
                        id = o.getString("id"),
                        text = o.getString("text"),
                        startMs = o.getLong("startMs"),
                        endMs = o.getLong("endMs"),
                        voice = runCatching { LyricVoice.valueOf(o.getString("voice")) }.getOrDefault(LyricVoice.DEFAULT),
                        syllables = syls,
                        isClearLine = o.optBoolean("isClearLine", false),
                        isTimed = o.optBoolean("isTimed", true)
                    )
                )
            }
        }

        val cfgObj = root.optJSONObject("lyricConfig")
        val cfg = if (cfgObj != null) {
            LyricDisplayConfig(
                titleCardEnabled = cfgObj.optBoolean("titleCardEnabled", true),
                titleCardDurationMs = cfgObj.optLong("titleCardDurationMs", 2800L),
                linesPerPage = cfgObj.optInt("linesPerPage", 2).coerceIn(2, 4),
                displayMode = runCatching {
                    LyricDisplayMode.valueOf(cfgObj.optString("displayMode"))
                }.getOrDefault(LyricDisplayMode.ROLLING_SWAP),
                rollingReplaceDelayMs = cfgObj.optLong("rollingReplaceDelayMs", 180L).coerceIn(0L, 1200L),
                textAlignment = runCatching {
                    LyricTextAlignment.valueOf(cfgObj.optString("textAlignment"))
                }.getOrDefault(LyricTextAlignment.CENTER),
                wipeStyle = runCatching {
                    LyricWipeStyle.valueOf(cfgObj.optString("wipeStyle"))
                }.getOrDefault(LyricWipeStyle.SMOOTH_PIXEL),
                textOutlineEnabled = cfgObj.optBoolean("textOutlineEnabled", true),
                textOutlineThicknessPx = cfgObj.optInt("textOutlineThicknessPx", 1).coerceIn(1, 2),
                textShadowEnabled = cfgObj.optBoolean("textShadowEnabled", true),
                textShadowOffsetX = cfgObj.optInt("textShadowOffsetX", 2).coerceIn(1, 4),
                textShadowOffsetY = cfgObj.optInt("textShadowOffsetY", 2).coerceIn(1, 4),
                countdownDotsEnabled = cfgObj.optBoolean("countdownDotsEnabled", true),
                countdownThresholdMs = cfgObj.optLong("countdownThresholdMs", 4500L),
                fontOption = runCatching {
                    StudioFontOption.valueOf(cfgObj.optString("fontOption"))
                }.getOrDefault(StudioFontOption.SPACE_GROTESK),
                fontSizePx = cfgObj.optInt("fontSizePx", 18),
                bgColorIndex = cfgObj.optInt("bgColorIndex", 0),
                borderColorIndex = cfgObj.optInt("borderColorIndex", 0),
                outlineColorIndex = cfgObj.optInt("outlineColorIndex", 5),
                sungOutlineColorIndex = cfgObj.optInt("sungOutlineColorIndex", cfgObj.optInt("outlineColorIndex", 5)),
                shadowColorIndex = cfgObj.optInt("shadowColorIndex", 5),
                defaultUnsungColor = cfgObj.optInt("defaultUnsungColor", 1),
                defaultSungColor = cfgObj.optInt("defaultSungColor", 2),
                maleUnsungColor = cfgObj.optInt("maleUnsungColor", 6),
                maleSungColor = cfgObj.optInt("maleSungColor", 7),
                femaleUnsungColor = cfgObj.optInt("femaleUnsungColor", 8),
                femaleSungColor = cfgObj.optInt("femaleSungColor", 9),
                duetUnsungColor = cfgObj.optInt("duetUnsungColor", 10),
                duetSungColor = cfgObj.optInt("duetSungColor", 11)
            )
        } else LyricDisplayConfig()

        val overrides = mutableListOf<RawPacketOverride>()
        val ovArr = root.optJSONArray("rawOverrides")
        if (ovArr != null) {
            for (i in 0 until ovArr.length()) {
                val o = ovArr.getJSONObject(i)
                val raw = Base64.decode(o.getString("rawB64"), Base64.DEFAULT)
                if (raw.size == CdgConstants.PACKET_SIZE) {
                    overrides.add(RawPacketOverride(o.getInt("packetIndex"), CdgPacket.fromRaw(raw)))
                }
            }
        }

        val importedRegions = mutableListOf<ImportedLyricRegion>()
        val regArr = root.optJSONArray("importedRegions")
        if (regArr != null) {
            for (i in 0 until regArr.length()) {
                val o = regArr.getJSONObject(i)
                importedRegions.add(
                    ImportedLyricRegion(
                        lyricLineId = o.getString("lyricLineId"),
                        originalStartMs = o.getLong("originalStartMs"),
                        originalEndMs = o.getLong("originalEndMs"),
                        originalText = o.optString("originalText", ""),
                        drawStartPkt = o.getInt("drawStartPkt"),
                        wipeStartPkt = o.getInt("wipeStartPkt"),
                        wipeEndPkt = o.getInt("wipeEndPkt"),
                        minRow = o.getInt("minRow"),
                        maxRow = o.getInt("maxRow"),
                        minCol = o.getInt("minCol"),
                        maxCol = o.getInt("maxCol"),
                        lineSlotIndex = o.optInt("lineSlotIndex", 0)
                    )
                )
            }
        }
        val origAlign = root.optString("importedOriginalAlignment").takeIf { it.isNotBlank() }?.let {
            runCatching { LyricTextAlignment.valueOf(it) }.getOrNull()
        }

        return CdgProject(
            id = root.optString("id", "recovered"),
            title = root.optString("title", "Untitled"),
            artist = root.optString("artist", ""),
            album = root.optString("album", ""),
            creator = root.optString("creator", "CD+G Editor Studio"),
            durationMs = root.optLong("durationMs", 30_000L),
            audioFilePath = root.optString("audioFilePath").ifBlank { null },
            audioFileName = root.optString("audioFileName").ifBlank { null },
            sourceMode = runCatching {
                SourceMode.valueOf(root.optString("sourceMode"))
            }.getOrDefault(SourceMode.NEW_PROJECT),
            originalPackets = origPackets,
            allowOverwriteOriginal = root.optBoolean("allowOverwriteOriginal", false),
            palette = if (palette.size == 16) palette else CdgColor.defaultStudioPalette(),
            paletteEvents = paletteEvents,
            clearEvents = clearEvents,
            graphicLayers = layers,
            lyricLines = lines,
            lyricConfig = cfg,
            rawOverrides = overrides,
            importedRegions = importedRegions,
            importedOriginalAlignment = origAlign,
            rebuildImportedFromTracks = root.optBoolean("rebuildImportedFromTracks", false)
        )
    }
}
