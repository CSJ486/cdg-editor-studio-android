package com.example.lyrics

import java.util.UUID
import kotlin.math.roundToLong

object LyricParsers {

    fun detectFormat(rawText: String, fileName: String? = null): LyricFormat {
        val ext = fileName?.substringAfterLast('.', "")?.lowercase()
        val lines = rawText.lines()
        val nonEmpty = lines.map { it.trim() }.filter { it.isNotEmpty() }

        if (ext == "srt") return LyricFormat.SRT
        if (ext == "vtt") return LyricFormat.VTT
        if (ext == "ass" || ext == "ssa") return LyricFormat.ASS

        if (nonEmpty.firstOrNull()?.startsWith("WEBVTT", ignoreCase = true) == true) {
            return LyricFormat.VTT
        }
        if (lines.any { it.trimStart().startsWith("[Script Info]", ignoreCase = true) } ||
            lines.any { it.trimStart().startsWith("Dialogue:", ignoreCase = true) }
        ) {
            return LyricFormat.ASS
        }
        if (lines.any { Regex("""\d{2}:\d{2}:\d{2}[,.]\d{3}\s*-->\s*\d{2}:\d{2}:\d{2}[,.]\d{3}""").containsMatchIn(it) }) {
            return LyricFormat.SRT
        }
        if (lines.any { it.trimStart().startsWith("#BPM:", ignoreCase = true) } ||
            lines.any { Regex("""^[:*FR]\s+\d+\s+\d+\s+-?\d+\s+.*""").matches(it.trimStart()) }
        ) {
            return LyricFormat.ULTRASTAR
        }
        val hasLrcTag = lines.any { Regex("""\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?]""").containsMatchIn(it) }
        if (hasLrcTag || ext == "lrc") {
            val hasEnhanced = lines.any { Regex("""<\d{1,3}:\d{2}(?:[.:]\d{1,3})?>""").containsMatchIn(it) }
            return if (hasEnhanced) LyricFormat.ENHANCED_LRC else LyricFormat.LRC
        }
        return LyricFormat.PLAIN_TEXT
    }

    fun parse(
        rawText: String,
        fileName: String? = null,
        forcedFormat: LyricFormat? = null,
        encoding: TextEncodingOption = TextEncodingOption.UTF_8,
        extraOffsetMs: Long = 0L
    ): LyricImportResult {
        val format = forcedFormat ?: detectFormat(rawText, fileName)
        val result = when (format) {
            LyricFormat.LRC, LyricFormat.ENHANCED_LRC -> parseLrc(rawText, encoding)
            LyricFormat.SRT -> parseSrt(rawText, encoding)
            LyricFormat.VTT -> parseVtt(rawText, encoding)
            LyricFormat.ASS -> parseAss(rawText, encoding)
            LyricFormat.ULTRASTAR -> parseUltraStar(rawText, encoding)
            LyricFormat.PLAIN_TEXT -> parsePlainText(rawText, encoding)
        }
        if (extraOffsetMs == 0L) return result
        val shifted = result.lines.map { line ->
            if (!line.isTimed) line
            else {
                val newStart = (line.startMs - extraOffsetMs).coerceAtLeast(0L)
                val newEnd = (line.endMs - extraOffsetMs).coerceAtLeast(newStart + 100L)
                line.copy(
                    startMs = newStart,
                    endMs = newEnd,
                    syllables = line.syllables.map { syl ->
                        val s = (syl.startMs - extraOffsetMs).coerceAtLeast(0L)
                        val e = (syl.endMs - extraOffsetMs).coerceAtLeast(s + 20L)
                        syl.copy(startMs = s, endMs = e)
                    }
                )
            }
        }
        return result.copy(lines = shifted)
    }

    fun parseLrc(rawText: String, encoding: TextEncodingOption = TextEncodingOption.UTF_8): LyricImportResult {
        var title = ""
        var artist = ""
        var album = ""
        var creator = ""
        var lengthMs: Long? = null
        var offsetMs = 0L

        val badLines = mutableListOf<BadLyricLine>()
        val timeTagRegex = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
        val metaTagRegex = Regex("""^\[([a-zA-Z]+):(.*)]$""")
        val enhancedTagRegex = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")

        data class RawTimedLine(
            val rawTimeMs: Long,
            val body: String,
            val lineNumber: Int
        )

        val entries = mutableListOf<RawTimedLine>()
        var hasEnhancedTags = false

        rawText.lines().forEachIndexed { idx, raw ->
            val lineNum = idx + 1
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return@forEachIndexed

            val timeMatches = timeTagRegex.findAll(trimmed).toList()
            if (timeMatches.isNotEmpty()) {
                // Ensure tags are at prefix or inline; strip all leading [mm:ss...] tags for body
                var bodyStart = 0
                for (m in timeMatches) {
                    if (m.range.first == bodyStart || trimmed.substring(bodyStart, m.range.first).isBlank()) {
                        bodyStart = m.range.last + 1
                    }
                }
                val body = trimmed.substring(bodyStart).trim()
                for (m in timeMatches) {
                    val ms = parseTimestampParts(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                    if (ms == null) {
                        badLines.add(BadLyricLine(lineNum, raw, "Invalid LRC timestamp"))
                    } else {
                        entries.add(RawTimedLine(ms, body, lineNum))
                    }
                }
            } else {
                val metaMatch = metaTagRegex.matchEntire(trimmed)
                if (metaMatch != null) {
                    val key = metaMatch.groupValues[1].lowercase()
                    val value = metaMatch.groupValues[2].trim()
                    when (key) {
                        "ti" -> title = value
                        "ar" -> artist = value
                        "al" -> album = value
                        "by" -> creator = value
                        "length" -> lengthMs = parseLengthTag(value)
                        "offset" -> offsetMs = value.toLongOrNull() ?: run {
                            badLines.add(BadLyricLine(lineNum, raw, "Invalid offset value"))
                            0L
                        }
                    }
                } else {
                    badLines.add(BadLyricLine(lineNum, raw, "Missing LRC timestamp or metadata tag"))
                }
            }
        }

        // Apply LRC offset: positive offset means show earlier -> subtract offsetMs
        val sorted = entries.map { entry ->
            entry.copy(rawTimeMs = (entry.rawTimeMs - offsetMs).coerceAtLeast(0L))
        }.sortedBy { it.rawTimeMs }

        val lines = mutableListOf<LyricLine>()
        for (i in sorted.indices) {
            val item = sorted[i]
            val nextTime = sorted.getOrNull(i + 1)?.rawTimeMs
            val defaultEnd = if (nextTime != null && nextTime > item.rawTimeMs) {
                minOf(nextTime, item.rawTimeMs + 8000L)
            } else {
                item.rawTimeMs + 4000L
            }

            if (item.body.isEmpty()) {
                lines.add(
                    LyricLine(
                        id = UUID.randomUUID().toString(),
                        text = "",
                        startMs = item.rawTimeMs,
                        endMs = item.rawTimeMs,
                        voice = LyricVoice.DEFAULT,
                        syllables = emptyList(),
                        isClearLine = true,
                        isTimed = true
                    )
                )
                continue
            }

            val (voice, contentAfterVoice) = extractVoicePrefix(item.body)
            val enhMatches = enhancedTagRegex.findAll(contentAfterVoice).toList()
            if (enhMatches.isNotEmpty()) {
                hasEnhancedTags = true
                val syllables = parseEnhancedSyllables(contentAfterVoice, enhMatches, item.rawTimeMs, defaultEnd, offsetMs)
                val cleanText = syllables.joinToString("") { it.text }.trim()
                val endMs = syllables.lastOrNull()?.endMs?.coerceAtLeast(item.rawTimeMs + 200L) ?: defaultEnd
                lines.add(
                    LyricLine(
                        id = UUID.randomUUID().toString(),
                        text = cleanText,
                        startMs = item.rawTimeMs,
                        endMs = endMs,
                        voice = voice,
                        syllables = syllables,
                        isClearLine = false,
                        isTimed = true
                    )
                )
            } else {
                val syllables = estimateWordSyllables(contentAfterVoice, item.rawTimeMs, defaultEnd)
                lines.add(
                    LyricLine(
                        id = UUID.randomUUID().toString(),
                        text = contentAfterVoice,
                        startMs = item.rawTimeMs,
                        endMs = defaultEnd,
                        voice = voice,
                        syllables = syllables,
                        isClearLine = false,
                        isTimed = true
                    )
                )
            }
        }

        return LyricImportResult(
            format = if (hasEnhancedTags) LyricFormat.ENHANCED_LRC else LyricFormat.LRC,
            metadata = LyricMetadata(
                title = title,
                artist = artist,
                album = album,
                creator = creator,
                lengthMs = lengthMs,
                offsetMs = offsetMs
            ),
            lines = lines,
            badLines = badLines,
            detectedEncoding = encoding
        )
    }

    private fun parseEnhancedSyllables(
        content: String,
        matches: List<MatchResult>,
        lineStartMs: Long,
        lineEndMs: Long,
        offsetMs: Long
    ): List<LyricSyllable> {
        val rawTokens = mutableListOf<Pair<Long, String>>()
        // Text before first <tag> if any
        if (matches.first().range.first > 0) {
            val prefix = content.substring(0, matches.first().range.first)
            if (prefix.isNotEmpty()) {
                rawTokens.add(lineStartMs to prefix)
            }
        }
        for (i in matches.indices) {
            val m = matches[i]
            val rawMs = parseTimestampParts(m.groupValues[1], m.groupValues[2], m.groupValues[3]) ?: lineStartMs
            val tMs = (rawMs - offsetMs).coerceAtLeast(0L)
            val textEnd = if (i + 1 < matches.size) matches[i + 1].range.first else content.length
            val tokenText = content.substring(m.range.last + 1, textEnd)
            if (tokenText.isNotEmpty()) {
                rawTokens.add(tMs to tokenText)
            }
        }
        if (rawTokens.isEmpty()) return emptyList()
        return rawTokens.mapIndexed { idx, (start, text) ->
            val end = rawTokens.getOrNull(idx + 1)?.first?.coerceAtLeast(start + 40L)
                ?: maxOf(lineEndMs, start + 350L)
            LyricSyllable(text = text, startMs = start, endMs = end, isEstimated = false)
        }
    }

    fun parseSrt(rawText: String, encoding: TextEncodingOption = TextEncodingOption.UTF_8): LyricImportResult {
        val blocks = rawText.replace("\r\n", "\n").split(Regex("""\n\s*\n"""))
        val lines = mutableListOf<LyricLine>()
        val badLines = mutableListOf<BadLyricLine>()
        val timeRegex = Regex("""(\d{1,2}):(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{3})""")

        var lineCounter = 1
        for (block in blocks) {
            val trimmedBlock = block.trim()
            if (trimmedBlock.isEmpty()) continue
            val blockLines = trimmedBlock.lines()
            val timingIdx = blockLines.indexOfFirst { timeRegex.containsMatchIn(it) }
            if (timingIdx == -1) {
                badLines.add(BadLyricLine(lineCounter, blockLines.first(), "Missing SRT timing range"))
                lineCounter += blockLines.size + 1
                continue
            }
            val match = timeRegex.find(blockLines[timingIdx])!!
            val startMs = hmsToMs(
                match.groupValues[1].toLong(),
                match.groupValues[2].toLong(),
                match.groupValues[3].toLong(),
                match.groupValues[4].toLong()
            )
            val endMs = hmsToMs(
                match.groupValues[5].toLong(),
                match.groupValues[6].toLong(),
                match.groupValues[7].toLong(),
                match.groupValues[8].toLong()
            ).coerceAtLeast(startMs + 100L)

            val rawBody = blockLines.drop(timingIdx + 1)
                .joinToString(" ")
                .replace(Regex("""<[^>]+>"""), "")
                .trim()
            if (rawBody.isNotEmpty()) {
                val (voice, clean) = extractVoicePrefix(rawBody)
                lines.add(
                    LyricLine(
                        id = UUID.randomUUID().toString(),
                        text = clean,
                        startMs = startMs,
                        endMs = endMs,
                        voice = voice,
                        syllables = estimateWordSyllables(clean, startMs, endMs),
                        isClearLine = false,
                        isTimed = true
                    )
                )
            }
            lineCounter += blockLines.size + 1
        }

        return LyricImportResult(
            format = LyricFormat.SRT,
            metadata = LyricMetadata(),
            lines = lines.sortedBy { it.startMs },
            badLines = badLines,
            detectedEncoding = encoding
        )
    }

    fun parseVtt(rawText: String, encoding: TextEncodingOption = TextEncodingOption.UTF_8): LyricImportResult {
        val normalized = rawText.replace("\r\n", "\n")
        val blocks = normalized.split(Regex("""\n\s*\n"""))
        val lines = mutableListOf<LyricLine>()
        val badLines = mutableListOf<BadLyricLine>()
        val timeRegex = Regex("""(?:(\d{1,2}):)?(\d{2}):(\d{2})\.(\d{3})\s*-->\s*(?:(\d{1,2}):)?(\d{2}):(\d{2})\.(\d{3})""")
        val inlineCueRegex = Regex("""<(?:(\d{1,2}):)?(\d{2}):(\d{2})\.(\d{3})>""")

        var lineCounter = 1
        for ((idx, block) in blocks.withIndex()) {
            val trimmed = block.trim()
            if (trimmed.isEmpty()) continue
            val blockLines = trimmed.lines()
            if (idx == 0 && blockLines.first().startsWith("WEBVTT", ignoreCase = true)) {
                lineCounter += blockLines.size + 1
                continue
            }
            if (blockLines.first().startsWith("NOTE", ignoreCase = true) ||
                blockLines.first().startsWith("STYLE", ignoreCase = true)
            ) {
                lineCounter += blockLines.size + 1
                continue
            }
            val timingIdx = blockLines.indexOfFirst { timeRegex.containsMatchIn(it) }
            if (timingIdx == -1) {
                badLines.add(BadLyricLine(lineCounter, blockLines.first(), "Missing WebVTT cue timing"))
                lineCounter += blockLines.size + 1
                continue
            }
            val m = timeRegex.find(blockLines[timingIdx])!!
            val startMs = hmsToMs(
                m.groupValues[1].toLongOrNull() ?: 0L,
                m.groupValues[2].toLong(),
                m.groupValues[3].toLong(),
                m.groupValues[4].toLong()
            )
            val endMs = hmsToMs(
                m.groupValues[5].toLongOrNull() ?: 0L,
                m.groupValues[6].toLong(),
                m.groupValues[7].toLong(),
                m.groupValues[8].toLong()
            ).coerceAtLeast(startMs + 100L)

            val rawBody = blockLines.drop(timingIdx + 1).joinToString(" ").trim()
            if (rawBody.isEmpty()) {
                lineCounter += blockLines.size + 1
                continue
            }
            val inlineMatches = inlineCueRegex.findAll(rawBody).toList()
            val (voice, bodyNoVoice) = extractVoicePrefix(rawBody)
            if (inlineMatches.isNotEmpty()) {
                val tokens = mutableListOf<Pair<Long, String>>()
                if (inlineMatches.first().range.first > 0) {
                    val pre = bodyNoVoice.substring(0, inlineMatches.first().range.first)
                        .replace(Regex("""</?[^>]+>"""), "")
                    if (pre.isNotEmpty()) tokens.add(startMs to pre)
                }
                for (i in inlineMatches.indices) {
                    val im = inlineMatches[i]
                    val tMs = hmsToMs(
                        im.groupValues[1].toLongOrNull() ?: 0L,
                        im.groupValues[2].toLong(),
                        im.groupValues[3].toLong(),
                        im.groupValues[4].toLong()
                    )
                    val endIdx = if (i + 1 < inlineMatches.size) inlineMatches[i + 1].range.first else bodyNoVoice.length
                    val tok = bodyNoVoice.substring(im.range.last + 1, endIdx)
                        .replace(Regex("""</?[^>]+>"""), "")
                    if (tok.isNotEmpty()) tokens.add(tMs to tok)
                }
                val syls = tokens.mapIndexed { i, (s, txt) ->
                    val e = tokens.getOrNull(i + 1)?.first?.coerceAtLeast(s + 40L) ?: endMs
                    LyricSyllable(txt, s, e, isEstimated = false)
                }
                val clean = syls.joinToString("") { it.text }.trim()
                lines.add(
                    LyricLine(
                        id = UUID.randomUUID().toString(),
                        text = clean,
                        startMs = startMs,
                        endMs = endMs,
                        voice = voice,
                        syllables = syls,
                        isTimed = true
                    )
                )
            } else {
                val clean = bodyNoVoice.replace(Regex("""<[^>]+>"""), "").trim()
                lines.add(
                    LyricLine(
                        id = UUID.randomUUID().toString(),
                        text = clean,
                        startMs = startMs,
                        endMs = endMs,
                        voice = voice,
                        syllables = estimateWordSyllables(clean, startMs, endMs),
                        isTimed = true
                    )
                )
            }
            lineCounter += blockLines.size + 1
        }

        return LyricImportResult(
            format = LyricFormat.VTT,
            metadata = LyricMetadata(),
            lines = lines.sortedBy { it.startMs },
            badLines = badLines,
            detectedEncoding = encoding
        )
    }

    fun parseAss(rawText: String, encoding: TextEncodingOption = TextEncodingOption.UTF_8): LyricImportResult {
        var title = ""
        var creator = ""
        val lines = mutableListOf<LyricLine>()
        val badLines = mutableListOf<BadLyricLine>()
        val assTimeRegex = Regex("""(\d+):(\d{2}):(\d{2})\.(\d{2,3})""")
        val kTagRegex = Regex("""\{\\[^}]*?[kK][fo]?(\d+)[^}]*\}""")

        rawText.lines().forEachIndexed { idx, raw ->
            val lineNum = idx + 1
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return@forEachIndexed
            when {
                trimmed.startsWith("Title:", ignoreCase = true) -> title = trimmed.substringAfter(':').trim()
                trimmed.startsWith("Original Script:", ignoreCase = true) -> creator = trimmed.substringAfter(':').trim()
                trimmed.startsWith("Dialogue:", ignoreCase = true) -> {
                    val payload = trimmed.substringAfter(':').trim()
                    val parts = payload.split(',', limit = 10)
                    if (parts.size < 10) {
                        badLines.add(BadLyricLine(lineNum, raw, "ASS Dialogue line has fewer than 10 fields"))
                        return@forEachIndexed
                    }
                    val startMs = parseAssTimestamp(parts[1].trim(), assTimeRegex)
                    val endMs = parseAssTimestamp(parts[2].trim(), assTimeRegex)
                    if (startMs == null || endMs == null) {
                        badLines.add(BadLyricLine(lineNum, raw, "Invalid ASS timestamp"))
                        return@forEachIndexed
                    }
                    val style = parts[3].trim().lowercase()
                    val actor = parts[4].trim().lowercase()
                    val voiceHint = when {
                        style.contains("male") || actor == "m" || style.contains("p1") -> LyricVoice.MALE
                        style.contains("female") || actor == "f" || style.contains("p2") -> LyricVoice.FEMALE
                        style.contains("duet") || actor == "d" -> LyricVoice.DUET
                        else -> LyricVoice.DEFAULT
                    }

                    val rawDialogue = parts[9].replace("\\N", " ").replace("\\n", " ")
                    val kMatches = kTagRegex.findAll(rawDialogue).toList()
                    if (kMatches.isNotEmpty()) {
                        val syllables = mutableListOf<LyricSyllable>()
                        var cursorMs = startMs
                        for (i in kMatches.indices) {
                            val m = kMatches[i]
                            val cs = m.groupValues[1].toLongOrNull() ?: 0L
                            val durMs = (cs * 10L).coerceAtLeast(20L)
                            val txtEnd = if (i + 1 < kMatches.size) kMatches[i + 1].range.first else rawDialogue.length
                            val segText = rawDialogue.substring(m.range.last + 1, txtEnd)
                                .replace(Regex("""\{[^}]*\}"""), "")
                            if (segText.isNotEmpty()) {
                                syllables.add(
                                    LyricSyllable(
                                        text = segText,
                                        startMs = cursorMs,
                                        endMs = cursorMs + durMs,
                                        isEstimated = false
                                    )
                                )
                            }
                            cursorMs += durMs
                        }
                        val clean = syllables.joinToString("") { it.text }.trim()
                        if (clean.isNotEmpty()) {
                            lines.add(
                                LyricLine(
                                    id = UUID.randomUUID().toString(),
                                    text = clean,
                                    startMs = startMs,
                                    endMs = maxOf(endMs, cursorMs),
                                    voice = voiceHint,
                                    syllables = syllables,
                                    isTimed = true
                                )
                            )
                        }
                    } else {
                        val clean = rawDialogue.replace(Regex("""\{[^}]*\}"""), "").trim()
                        if (clean.isNotEmpty()) {
                            val (extractedVoice, textBody) = extractVoicePrefix(clean)
                            val finalVoice = if (extractedVoice != LyricVoice.DEFAULT) extractedVoice else voiceHint
                            lines.add(
                                LyricLine(
                                    id = UUID.randomUUID().toString(),
                                    text = textBody,
                                    startMs = startMs,
                                    endMs = maxOf(endMs, startMs + 200L),
                                    voice = finalVoice,
                                    syllables = estimateWordSyllables(textBody, startMs, maxOf(endMs, startMs + 200L)),
                                    isTimed = true
                                )
                            )
                        }
                    }
                }
            }
        }

        return LyricImportResult(
            format = LyricFormat.ASS,
            metadata = LyricMetadata(title = title, creator = creator),
            lines = lines.sortedBy { it.startMs },
            badLines = badLines,
            detectedEncoding = encoding
        )
    }

    fun parseUltraStar(rawText: String, encoding: TextEncodingOption = TextEncodingOption.UTF_8): LyricImportResult {
        var title = ""
        var artist = ""
        var bpm = 120.0
        var gapMs = 0.0
        var isRelative = false
        var currentVoice = LyricVoice.DEFAULT

        val badLines = mutableListOf<BadLyricLine>()
        val currentLineSyllables = mutableListOf<LyricSyllable>()
        val outputLines = mutableListOf<LyricLine>()
        var relativeBeatOffset = 0.0

        fun beatToMs(beat: Double): Long = (gapMs + (beat * 15000.0) / bpm).roundToLong().coerceAtLeast(0L)

        fun flushLine() {
            if (currentLineSyllables.isEmpty()) return
            val fullText = currentLineSyllables.joinToString("") { it.text }.trim()
            if (fullText.isNotEmpty()) {
                outputLines.add(
                    LyricLine(
                        id = UUID.randomUUID().toString(),
                        text = fullText,
                        startMs = currentLineSyllables.first().startMs,
                        endMs = currentLineSyllables.last().endMs,
                        voice = currentVoice,
                        syllables = currentLineSyllables.toList(),
                        isTimed = true
                    )
                )
            }
            currentLineSyllables.clear()
        }

        rawText.lines().forEachIndexed { idx, raw ->
            val lineNum = idx + 1
            val trimmed = raw.trimEnd()
            if (trimmed.isBlank()) return@forEachIndexed
            val s = trimmed.trimStart()

            if (s.startsWith("#")) {
                val key = s.substring(1).substringBefore(':').uppercase()
                val value = s.substringAfter(':', "").trim()
                when (key) {
                    "TITLE" -> title = value
                    "ARTIST" -> artist = value
                    "BPM" -> {
                        val parsed = value.replace(',', '.').toDoubleOrNull()
                        if (parsed != null && parsed > 0.0) bpm = parsed
                        else badLines.add(BadLyricLine(lineNum, raw, "Invalid UltraStar BPM"))
                    }
                    "GAP" -> {
                        val parsed = value.replace(',', '.').toDoubleOrNull()
                        if (parsed != null) gapMs = parsed
                        else badLines.add(BadLyricLine(lineNum, raw, "Invalid UltraStar GAP"))
                    }
                    "RELATIVE" -> isRelative = value.equals("yes", ignoreCase = true)
                }
                return@forEachIndexed
            }

            if (s.equals("E", ignoreCase = true)) {
                flushLine()
                return@forEachIndexed
            }

            if (s.matches(Regex("""^P\s*1$""", RegexOption.IGNORE_CASE))) {
                flushLine()
                currentVoice = LyricVoice.MALE
                relativeBeatOffset = 0.0
                return@forEachIndexed
            }
            if (s.matches(Regex("""^P\s*2$""", RegexOption.IGNORE_CASE))) {
                flushLine()
                currentVoice = LyricVoice.FEMALE
                relativeBeatOffset = 0.0
                return@forEachIndexed
            }

            if (s.startsWith("-")) {
                flushLine()
                if (isRelative) {
                    val parts = s.split(Regex("""\s+"""))
                    val b = parts.getOrNull(1)?.replace(',', '.')?.toDoubleOrNull()
                    if (b != null) relativeBeatOffset += b
                }
                return@forEachIndexed
            }

            // Note line: <type> <startBeat> <durationBeats> <pitch> <text>
            val noteMatch = Regex("""^([:*FR])\s+(-?\d+(?:[.,]\d+)?)\s+(\d+(?:[.,]\d+)?)\s+-?\d+\s?(.*)$""").matchEntire(s)
            if (noteMatch != null) {
                val beat = noteMatch.groupValues[2].replace(',', '.').toDouble() + relativeBeatOffset
                val durBeats = noteMatch.groupValues[3].replace(',', '.').toDouble().coerceAtLeast(0.25)
                val sylText = noteMatch.groupValues[4].replace('~', ' ')
                val startMs = beatToMs(beat)
                val endMs = beatToMs(beat + durBeats).coerceAtLeast(startMs + 40L)
                currentLineSyllables.add(
                    LyricSyllable(
                        text = sylText,
                        startMs = startMs,
                        endMs = endMs,
                        isEstimated = false
                    )
                )
            } else {
                badLines.add(BadLyricLine(lineNum, raw, "Unrecognized UltraStar line"))
            }
        }
        flushLine()

        return LyricImportResult(
            format = LyricFormat.ULTRASTAR,
            metadata = LyricMetadata(title = title, artist = artist),
            lines = outputLines.sortedBy { it.startMs },
            badLines = badLines,
            detectedEncoding = encoding
        )
    }

    fun parsePlainText(rawText: String, encoding: TextEncodingOption = TextEncodingOption.UTF_8): LyricImportResult {
        val lines = rawText.lines().mapIndexedNotNull { _, raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) null
            else {
                val (voice, clean) = extractVoicePrefix(trimmed)
                LyricLine(
                    id = UUID.randomUUID().toString(),
                    text = clean,
                    startMs = 0L,
                    endMs = 0L,
                    voice = voice,
                    syllables = emptyList(),
                    isClearLine = false,
                    isTimed = false
                )
            }
        }
        return LyricImportResult(
            format = LyricFormat.PLAIN_TEXT,
            metadata = LyricMetadata(),
            lines = lines,
            badLines = emptyList(),
            detectedEncoding = encoding
        )
    }

    fun estimateWordSyllables(text: String, startMs: Long, endMs: Long): List<LyricSyllable> {
        val words = Regex("""\S+\s*""").findAll(text).map { it.value }.toList()
        if (words.isEmpty()) return emptyList()
        val totalSpan = (endMs - startMs).coerceAtLeast(words.size * 60L)
        val totalChars = words.sumOf { it.trim().length.coerceAtLeast(1) }.coerceAtLeast(1)
        var cursor = startMs
        return words.mapIndexed { idx, word ->
            val weight = word.trim().length.coerceAtLeast(1)
            val dur = if (idx == words.lastIndex) {
                (startMs + totalSpan - cursor).coerceAtLeast(40L)
            } else {
                ((totalSpan * weight) / totalChars).coerceAtLeast(40L)
            }
            val syl = LyricSyllable(
                text = word,
                startMs = cursor,
                endMs = cursor + dur,
                isEstimated = true
            )
            cursor += dur
            syl
        }
    }

    private fun extractVoicePrefix(text: String): Pair<LyricVoice, String> {
        val trimmed = text.trimStart()
        return when {
            trimmed.startsWith("M:", ignoreCase = false) ->
                LyricVoice.MALE to trimmed.substring(2).trimStart()
            trimmed.startsWith("F:", ignoreCase = false) ->
                LyricVoice.FEMALE to trimmed.substring(2).trimStart()
            trimmed.startsWith("D:", ignoreCase = false) ->
                LyricVoice.DUET to trimmed.substring(2).trimStart()
            else -> LyricVoice.DEFAULT to trimmed
        }
    }

    private fun parseTimestampParts(minStr: String, secStr: String, fracStr: String): Long? {
        val min = minStr.toLongOrNull() ?: return null
        val sec = secStr.toLongOrNull() ?: return null
        val ms = when (fracStr.length) {
            0 -> 0L
            1 -> (fracStr.toLongOrNull() ?: return null) * 100L
            2 -> (fracStr.toLongOrNull() ?: return null) * 10L
            else -> (fracStr.take(3).toLongOrNull() ?: return null)
        }
        return min * 60_000L + sec * 1_000L + ms
    }

    private fun parseLengthTag(value: String): Long? {
        val parts = value.split(':')
        return if (parts.size == 2) {
            val m = parts[0].trim().toLongOrNull() ?: return null
            val s = parts[1].trim().toLongOrNull() ?: return null
            (m * 60L + s) * 1000L
        } else null
    }

    private fun parseAssTimestamp(raw: String, regex: Regex): Long? {
        val m = regex.matchEntire(raw) ?: return null
        val h = m.groupValues[1].toLongOrNull() ?: return null
        val min = m.groupValues[2].toLongOrNull() ?: return null
        val s = m.groupValues[3].toLongOrNull() ?: return null
        val fracStr = m.groupValues[4]
        val ms = if (fracStr.length == 2) (fracStr.toLongOrNull() ?: 0L) * 10L else (fracStr.toLongOrNull() ?: 0L)
        return hmsToMs(h, min, s, ms)
    }

    private fun hmsToMs(h: Long, m: Long, s: Long, ms: Long): Long =
        ((h * 3600L) + (m * 60L) + s) * 1000L + ms
}
