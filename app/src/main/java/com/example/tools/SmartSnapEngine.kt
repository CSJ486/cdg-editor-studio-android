package com.example.tools

import com.example.lyrics.LyricLine
import kotlin.math.abs

data class SmartSnapResult(
    val updatedLines: List<LyricLine>,
    val snappedSyllablesCount: Int
)

object SmartSnapEngine {

    /**
     * Snaps syllable start timestamps (and line start timestamps) to the nearest detected
     * audio onset within [maxSnapWindowMs], preserving monotonic order and clearing `isEstimated`.
     */
    fun snapToOnsets(
        lines: List<LyricLine>,
        onsetsMs: List<Long>,
        maxSnapWindowMs: Long = 180L
    ): SmartSnapResult {
        if (onsetsMs.isEmpty()) return SmartSnapResult(lines, 0)
        var snappedCount = 0

        fun findNearestOnset(targetMs: Long): Long? {
            var best: Long? = null
            var bestDist = Long.MAX_VALUE
            for (onset in onsetsMs) {
                val dist = abs(onset - targetMs)
                if (dist <= maxSnapWindowMs && dist < bestDist) {
                    bestDist = dist
                    best = onset
                }
            }
            return best
        }

        val updated = lines.map { line ->
            if (!line.isTimed || line.isClearLine) return@map line
            if (line.syllables.isEmpty()) {
                val snappedStart = findNearestOnset(line.startMs)
                if (snappedStart != null) {
                    snappedCount++
                    line.copy(
                        startMs = snappedStart,
                        endMs = maxOf(snappedStart + 200L, line.endMs)
                    )
                } else line
            } else {
                val newSyls = line.syllables.toMutableList()
                var prevEnd = 0L
                for (i in newSyls.indices) {
                    val s = newSyls[i]
                    val candidate = findNearestOnset(s.startMs)
                    val newStart = if (candidate != null && candidate >= prevEnd) {
                        snappedCount++
                        candidate
                    } else {
                        maxOf(s.startMs, prevEnd)
                    }
                    val nextStartHint = newSyls.getOrNull(i + 1)?.startMs
                    val newEnd = if (nextStartHint != null && nextStartHint > newStart + 40L) {
                        maxOf(s.endMs, newStart + 50L)
                    } else {
                        maxOf(s.endMs, newStart + 80L)
                    }
                    newSyls[i] = s.copy(
                        startMs = newStart,
                        endMs = newEnd,
                        isEstimated = if (candidate != null) false else s.isEstimated
                    )
                    prevEnd = newStart + 30L
                }
                line.copy(
                    startMs = newSyls.first().startMs,
                    endMs = maxOf(line.endMs, newSyls.last().endMs),
                    syllables = newSyls
                )
            }
        }

        return SmartSnapResult(updatedLines = updated, snappedSyllablesCount = snappedCount)
    }
}
