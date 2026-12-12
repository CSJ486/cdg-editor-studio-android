package com.example.tools

import com.example.cdg.CdgConstants
import com.example.cdg.CdgPacket
import com.example.project.CdgCompiler
import com.example.project.PacketBudgetReport
import kotlin.math.abs

enum class DoctorIssueSeverity {
    INFO,
    WARNING,
    ERROR
}

data class DoctorIssue(
    val title: String,
    val detail: String,
    val severity: DoctorIssueSeverity,
    val packetIndex: Int? = null
)

data class DoctorReport(
    val issues: List<DoctorIssue>,
    val badPacketIndices: List<Int>,
    val offScreenTileIndices: List<Int>,
    val overflowSeconds: List<Int>,
    val cdgDurationMs: Long,
    val audioDurationMs: Long
) {
    val isHealthy: Boolean get() = issues.isEmpty()
}

object CdgDoctor {

    fun diagnose(
        packets: List<CdgPacket>,
        audioDurationMs: Long,
        budgetReport: PacketBudgetReport? = null
    ): DoctorReport {
        val issues = mutableListOf<DoctorIssue>()
        val badPackets = mutableListOf<Int>()
        val offScreenTiles = mutableListOf<Int>()

        for (i in packets.indices) {
            val p = packets[i]
            if (p.isEmpty) continue
            if (!p.isGraphicsPacket) {
                badPackets.add(i)
                continue
            }
            if (!p.isKnownInstruction) {
                badPackets.add(i)
                continue
            }
            if (p.instruction == CdgConstants.INSTR_TILE_BLOCK ||
                p.instruction == CdgConstants.INSTR_TILE_BLOCK_XOR
            ) {
                val row = p.dataByte(2) and 0x1F
                val col = p.dataByte(3) and 0x3F
                if (row >= CdgConstants.TILES_Y || col >= CdgConstants.TILES_X) {
                    offScreenTiles.add(i)
                }
            }
        }

        if (badPackets.isNotEmpty()) {
            issues.add(
                DoctorIssue(
                    title = "${badPackets.size} Invalid/Unknown Packets",
                    detail = "Non-standard command or unknown instruction starting at packet #${badPackets.first()}",
                    severity = DoctorIssueSeverity.ERROR,
                    packetIndex = badPackets.first()
                )
            )
        }

        if (offScreenTiles.isNotEmpty()) {
            issues.add(
                DoctorIssue(
                    title = "${offScreenTiles.size} Out-of-Bounds Tiles",
                    detail = "Tile coordinates exceed 50x18 grid (e.g. packet #${offScreenTiles.first()})",
                    severity = DoctorIssueSeverity.WARNING,
                    packetIndex = offScreenTiles.first()
                )
            )
        }

        val overflowSecs = budgetReport?.overflowSeconds ?: emptyList()
        if (overflowSecs.isNotEmpty()) {
            issues.add(
                DoctorIssue(
                    title = "Packet Budget Saturated (${overflowSecs.size}s)",
                    detail = "Seconds ${overflowSecs.take(5).joinToString()} hit 300 pkt/s cap",
                    severity = DoctorIssueSeverity.WARNING,
                    packetIndex = overflowSecs.first() * CdgConstants.PACKETS_PER_SECOND
                )
            )
        }

        val lateCount = budgetReport?.lateWarnings?.size ?: 0
        if (lateCount > 0) {
            issues.add(
                DoctorIssue(
                    title = "$lateCount Late Graphics Warnings",
                    detail = budgetReport?.lateWarnings?.first()?.label ?: "Graphics rendered past target time",
                    severity = DoctorIssueSeverity.WARNING
                )
            )
        }

        val cdgDurMs = CdgCompiler.packetToMs(packets.size)
        val deltaMs = abs(cdgDurMs - audioDurationMs)
        if (audioDurationMs > 0 && deltaMs > 2000L) {
            issues.add(
                DoctorIssue(
                    title = "Audio / CD+G Length Mismatch",
                    detail = "CD+G is ${cdgDurMs / 1000}s vs Audio ${audioDurationMs / 1000}s",
                    severity = DoctorIssueSeverity.WARNING
                )
            )
        }

        return DoctorReport(
            issues = issues,
            badPacketIndices = badPackets,
            offScreenTileIndices = offScreenTiles,
            overflowSeconds = overflowSecs,
            cdgDurationMs = cdgDurMs,
            audioDurationMs = audioDurationMs
        )
    }

    /**
     * One-tap repair:
     * - Replaces invalid/unknown packets with empty idle packets
     * - Clamps or drops out-of-bounds tile packets
     * - Aligns stream length to [audioDurationMs]
     */
    fun repair(packets: List<CdgPacket>, audioDurationMs: Long): List<CdgPacket> {
        val repaired = packets.map { p ->
            when {
                p.isEmpty -> p
                !p.isGraphicsPacket || !p.isKnownInstruction -> CdgPacket.EMPTY
                p.instruction == CdgConstants.INSTR_TILE_BLOCK ||
                    p.instruction == CdgConstants.INSTR_TILE_BLOCK_XOR -> {
                    val row = p.dataByte(2) and 0x1F
                    val col = p.dataByte(3) and 0x3F
                    if (row >= CdgConstants.TILES_Y || col >= CdgConstants.TILES_X) {
                        CdgPacket.EMPTY
                    } else p
                }
                else -> p
            }
        }.toMutableList()

        val targetCount = CdgCompiler.msToPacket(audioDurationMs).coerceAtLeast(300)
        if (repaired.size < targetCount) {
            while (repaired.size < targetCount) repaired.add(CdgPacket.EMPTY)
        } else if (repaired.size > targetCount + 600) {
            // Only trim trailing empty packets safely
            while (repaired.size > targetCount && repaired.last().isEmpty) {
                repaired.removeAt(repaired.lastIndex)
            }
        }
        return repaired
    }

    /**
     * Shifts all graphics packets in time by [shiftMs] (positive = delay later, negative = earlier).
     */
    fun shiftPacketsByMs(packets: List<CdgPacket>, shiftMs: Long): List<CdgPacket> {
        val shiftPkts = CdgCompiler.msToPacket(abs(shiftMs)) * if (shiftMs < 0) -1 else 1
        if (shiftPkts == 0 || packets.isEmpty()) return packets
        val out = MutableList(packets.size) { CdgPacket.EMPTY }
        for (i in packets.indices) {
            val p = packets[i]
            if (p.isEmpty) continue
            val dst = (i + shiftPkts).coerceIn(0, out.lastIndex)
            var cursor = dst
            while (cursor < out.size && !out[cursor].isEmpty) cursor++
            if (cursor < out.size) out[cursor] = p
        }
        return out
    }
}
