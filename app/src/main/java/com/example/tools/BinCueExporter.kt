package com.example.tools

import android.content.Context
import android.net.Uri
import com.example.cdg.CdgConstants
import com.example.cdg.CdgPacket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * Experimental BIN + CUE exporter:
 * - CUE: TRACK 01 CDG
 * - BIN: 2448 bytes per sector = 2352 bytes PCM (44.1kHz 16-bit stereo) + 96 bytes R-W subcode (4 x 24-byte CD+G packets).
 */
object BinCueExporter {

    const val PCM_BYTES_PER_SECTOR = 2352 // 588 stereo 16-bit samples at 44100Hz = 1/75 sec
    const val SUBCODE_BYTES_PER_SECTOR = 96
    const val SECTOR_BYTES = PCM_BYTES_PER_SECTOR + SUBCODE_BYTES_PER_SECTOR // 2448
    const val PACKETS_PER_SECTOR = 4

    fun generateCueText(binFileName: String): String =
        "FILE \"$binFileName\" BINARY\n  TRACK 01 CDG\n    INDEX 01 00:00:00\n"

    /**
     * Packs 4 CD+G packets (4 x 24 = 96 bytes) into a 96-byte CD+G R-W subcode block.
     */
    fun packFourPacketsToSubcode96(
        packets: List<CdgPacket>,
        startPacketIdx: Int
    ): ByteArray {
        val subcode = ByteArray(SUBCODE_BYTES_PER_SECTOR)
        for (p in 0 until PACKETS_PER_SECTOR) {
            val pkt = packets.getOrElse(startPacketIdx + p) { CdgPacket.EMPTY }
            val raw = pkt.rawBytesCopy()
            val base = p * CdgConstants.PACKET_SIZE
            for (b in 0 until CdgConstants.PACKET_SIZE) {
                subcode[base + b] = (raw[b].toInt() and 0x3F).toByte()
            }
        }
        return subcode
    }

    suspend fun exportBinCue(
        context: Context,
        binOut: OutputStream,
        cueOut: OutputStream,
        binFileName: String,
        packets: List<CdgPacket>,
        audioPathOrUri: String?,
        durationMs: Long,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        cueOut.write(generateCueText(binFileName).toByteArray(Charsets.UTF_8))

        val pcmShorts = if (!audioPathOrUri.isNullOrBlank()) {
            Mp4Exporter.decodeTo44100StereoPcm(context, audioPathOrUri)
        } else {
            ShortArray(0)
        }

        val packetSectors = (packets.size + PACKETS_PER_SECTOR - 1) / PACKETS_PER_SECTOR
        val audioSectors = (pcmShorts.size / 1176) // 588 stereo frames = 1176 shorts per sector
        val minSectors = ((durationMs * 75L) / 1000L).toInt()
        val totalSectors = maxOf(packetSectors, audioSectors, minSectors, 75)

        val pcmSectorBytes = ByteArray(PCM_BYTES_PER_SECTOR)
        val pcmShortBuf = ByteBuffer.wrap(pcmSectorBytes).order(ByteOrder.LITTLE_ENDIAN)

        for (sec in 0 until totalSectors) {
            coroutineContext.ensureActive()
            pcmSectorBytes.fill(0)
            val shortStart = sec * 1176
            if (shortStart < pcmShorts.size) {
                val count = minOf(1176, pcmShorts.size - shortStart)
                pcmShortBuf.clear()
                for (k in 0 until count) {
                    pcmShortBuf.putShort(pcmShorts[shortStart + k])
                }
            }
            binOut.write(pcmSectorBytes)
            val subcode = packFourPacketsToSubcode96(packets, sec * PACKETS_PER_SECTOR)
            binOut.write(subcode)

            if (sec % 75 == 0 || sec == totalSectors - 1) {
                onProgress((sec + 1).toFloat() / totalSectors)
            }
        }
        binOut.flush()
    }
}
