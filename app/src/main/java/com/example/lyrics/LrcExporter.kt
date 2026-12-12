package com.example.lyrics

object LrcExporter {

    fun export(
        metadata: LyricMetadata,
        lines: List<LyricLine>,
        enhanced: Boolean
    ): String {
        val sb = StringBuilder()
        if (metadata.title.isNotBlank()) sb.appendLine("[ti:${metadata.title}]")
        if (metadata.artist.isNotBlank()) sb.appendLine("[ar:${metadata.artist}]")
        if (metadata.album.isNotBlank()) sb.appendLine("[al:${metadata.album}]")
        if (metadata.creator.isNotBlank()) sb.appendLine("[by:${metadata.creator}]")
        metadata.lengthMs?.let { len ->
            val totalSec = len / 1000L
            sb.appendLine("[length:%02d:%02d]".format(totalSec / 60L, totalSec % 60L))
        }
        if (sb.isNotEmpty()) sb.appendLine()

        val sorted = lines.filter { it.isTimed }.sortedBy { it.startMs }
        for (line in sorted) {
            val lineTag = formatBracketTag(line.startMs)
            if (line.isClearLine || line.text.isBlank()) {
                sb.appendLine(lineTag)
                continue
            }
            val voicePrefix = line.voice.lrcPrefix
            if (enhanced && line.syllables.isNotEmpty()) {
                val sylBody = line.syllables.joinToString("") { syl ->
                    "${formatAngleTag(syl.startMs)}${syl.text}"
                }
                sb.appendLine("$lineTag$voicePrefix$sylBody")
            } else {
                sb.appendLine("$lineTag$voicePrefix${line.text}")
            }
        }
        return sb.toString()
    }

    private fun formatBracketTag(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val totalSec = clamped / 1000L
        val min = totalSec / 60L
        val sec = totalSec % 60L
        val cs = (clamped % 1000L) / 10L
        return "[%02d:%02d.%02d]".format(min, sec, cs)
    }

    private fun formatAngleTag(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val totalSec = clamped / 1000L
        val min = totalSec / 60L
        val sec = totalSec % 60L
        val cs = (clamped % 1000L) / 10L
        return "<%02d:%02d.%02d>".format(min, sec, cs)
    }
}
