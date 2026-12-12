package com.example.tools

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import com.example.cdg.CdgConstants
import com.example.cdg.CdgPacket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.OutputStream
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * High-speed streaming BIN + CUE exporter:
 * - CUE: TRACK 01 CDG
 * - BIN: 2448 bytes per sector = 2352 bytes PCM (44.1kHz 16-bit stereo LE) + 96 bytes R-W subcode (4 x 24-byte CD+G packets).
 *
 * Uses streaming MediaCodec audio decoding (<1 MB RAM), zero per-sector heap allocations,
 * 128-sector (~313 KB) batched writes for fast SAF I/O, and background thread priority
 * with cooperative yielding so the phone UI never lags.
 */
object BinCueExporter {

    const val PCM_BYTES_PER_SECTOR = 2352 // 588 stereo 16-bit samples at 44100Hz = 1/75 sec
    const val PCM_FRAMES_PER_SECTOR = 588
    const val PCM_SHORTS_PER_SECTOR = PCM_FRAMES_PER_SECTOR * 2 // 1176
    const val SUBCODE_BYTES_PER_SECTOR = 96
    const val SECTOR_BYTES = PCM_BYTES_PER_SECTOR + SUBCODE_BYTES_PER_SECTOR // 2448
    const val PACKETS_PER_SECTOR = 4
    private const val SECTORS_PER_BATCH = 128 // ~313 KB per write syscall (~1.7s of CD audio)
    private const val PROGRESS_INTERVAL_MS = 120L

    fun generateCueText(binFileName: String): String =
        "FILE \"$binFileName\" BINARY\n  TRACK 01 CDG\n    INDEX 01 00:00:00\n"

    /**
     * Packs 4 CD+G packets (4 x 24 = 96 bytes) directly into [dest] at [destOffset]
     * with zero heap allocations.
     */
    fun packFourPacketsInto(
        packets: List<CdgPacket>,
        startPacketIdx: Int,
        dest: ByteArray,
        destOffset: Int
    ) {
        val size = packets.size
        for (p in 0 until PACKETS_PER_SECTOR) {
            val idx = startPacketIdx + p
            val outOff = destOffset + p * CdgConstants.PACKET_SIZE
            if (idx < size) {
                packets[idx].writeMaskedSubcodeTo(dest, outOff)
            } else {
                dest.fill(0, outOff, outOff + CdgConstants.PACKET_SIZE)
            }
        }
    }

    /**
     * Packs 4 CD+G packets (4 x 24 = 96 bytes) into a new 96-byte CD+G R-W subcode block.
     */
    fun packFourPacketsToSubcode96(
        packets: List<CdgPacket>,
        startPacketIdx: Int
    ): ByteArray {
        val subcode = ByteArray(SUBCODE_BYTES_PER_SECTOR)
        packFourPacketsInto(packets, startPacketIdx, subcode, 0)
        return subcode
    }

    /**
     * Pure-JVM batched sector writer from an in-memory 44.1kHz stereo PCM ShortArray (used by tests/helpers).
     */
    fun writeSectorsFromPcm(
        binOut: OutputStream,
        packets: List<CdgPacket>,
        pcmShorts: ShortArray,
        totalSectors: Int
    ) {
        val batchBuffer = ByteArray(SECTORS_PER_BATCH * SECTOR_BYTES)
        var batchCount = 0
        for (sec in 0 until totalSectors) {
            val secOffset = batchCount * SECTOR_BYTES
            val shortStart = sec * PCM_SHORTS_PER_SECTOR
            if (shortStart < pcmShorts.size) {
                val avail = minOf(PCM_SHORTS_PER_SECTOR, pcmShorts.size - shortStart)
                var dst = secOffset
                for (k in 0 until avail) {
                    val sample = pcmShorts[shortStart + k].toInt()
                    batchBuffer[dst] = (sample and 0xFF).toByte()
                    batchBuffer[dst + 1] = ((sample ushr 8) and 0xFF).toByte()
                    dst += 2
                }
                if (avail < PCM_SHORTS_PER_SECTOR) {
                    batchBuffer.fill(0, dst, secOffset + PCM_BYTES_PER_SECTOR)
                }
            } else {
                batchBuffer.fill(0, secOffset, secOffset + PCM_BYTES_PER_SECTOR)
            }
            packFourPacketsInto(packets, sec * PACKETS_PER_SECTOR, batchBuffer, secOffset + PCM_BYTES_PER_SECTOR)
            batchCount++
            if (batchCount == SECTORS_PER_BATCH) {
                binOut.write(batchBuffer, 0, batchCount * SECTOR_BYTES)
                batchCount = 0
            }
        }
        if (batchCount > 0) {
            binOut.write(batchBuffer, 0, batchCount * SECTOR_BYTES)
        }
        binOut.flush()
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
        val prevPriority = runCatching { Process.getThreadPriority(Process.myTid()) }.getOrNull()
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }

        val audioStream = if (!audioPathOrUri.isNullOrBlank()) {
            StreamingPcm44100Decoder.open(context, audioPathOrUri)
        } else {
            null
        }

        try {
            cueOut.write(generateCueText(binFileName).toByteArray(Charsets.UTF_8))
            cueOut.flush()

            val packetSectors = (packets.size + PACKETS_PER_SECTOR - 1) / PACKETS_PER_SECTOR
            val minDurationSectors = ((durationMs.coerceAtLeast(0L) * 75L) / 1000L).toInt()
            val audioDurationSectors = audioStream?.estimatedSectors ?: 0
            val expectedMinSectors = maxOf(packetSectors, minDurationSectors, audioDurationSectors, 75)

            val batchBuffer = ByteArray(SECTORS_PER_BATCH * SECTOR_BYTES)
            var batchCount = 0
            var sec = 0
            var lastProgressTimeMs = 0L

            while (sec < expectedMinSectors || (audioStream != null && !audioStream.isFinished)) {
                coroutineContext.ensureActive()
                val secOffset = batchCount * SECTOR_BYTES

                // Fill 2352 bytes of 44.1kHz 16-bit stereo LE PCM straight into batchBuffer
                val filledBytes = audioStream?.readSectorPcmBytes(batchBuffer, secOffset) ?: 0
                if (filledBytes < PCM_BYTES_PER_SECTOR) {
                    batchBuffer.fill(0, secOffset + filledBytes, secOffset + PCM_BYTES_PER_SECTOR)
                }

                // Pack 96 bytes of R-W subcode straight into batchBuffer (zero allocations)
                packFourPacketsInto(packets, sec * PACKETS_PER_SECTOR, batchBuffer, secOffset + PCM_BYTES_PER_SECTOR)

                batchCount++
                sec++

                if (batchCount == SECTORS_PER_BATCH) {
                    binOut.write(batchBuffer, 0, batchCount * SECTOR_BYTES)
                    batchCount = 0

                    val now = System.currentTimeMillis()
                    if (now - lastProgressTimeMs >= PROGRESS_INTERVAL_MS) {
                        lastProgressTimeMs = now
                        val denom = maxOf(expectedMinSectors, sec + 1)
                        onProgress((sec.toFloat() / denom).coerceIn(0f, 0.99f))
                    }
                    // Yield between 313 KB chunks so UI thread, touch input, and cancellation stay responsive
                    yield()
                }
            }

            if (batchCount > 0) {
                binOut.write(batchBuffer, 0, batchCount * SECTOR_BYTES)
            }
            binOut.flush()
            onProgress(1f)
        } finally {
            audioStream?.close()
            if (prevPriority != null) {
                runCatching { Process.setThreadPriority(prevPriority) }
            }
        }
    }

    /**
     * Low-memory streaming MediaCodec decoder that emits 44.1kHz 16-bit stereo LE PCM
     * on demand in 2352-byte CD sectors using bulk buffer reads and 32.32 fixed-point resampling.
     */
    private class StreamingPcm44100Decoder private constructor(
        private val extractor: MediaExtractor,
        private val codec: MediaCodec,
        initialSampleRate: Int,
        initialChannels: Int,
        initialPcmEncoding: Int,
        val estimatedSectors: Int
    ) {
        private var srcRate: Int = initialSampleRate.coerceAtLeast(8000)
        private var srcCh: Int = initialChannels.coerceAtLeast(1)
        private var pcmEncoding: Int = initialPcmEncoding

        private val bufferInfo = MediaCodec.BufferInfo()
        private var inputDone = false
        private var outputDone = false
        private var idlePolls = 0

        // Compact stereo-44.1kHz byte FIFO (64 KB) so we never allocate whole-song arrays
        private var fifo = ByteArray(65536)
        private var fifoHead = 0
        private var fifoTail = 0

        // Reusable scratch arrays for bulk codec reads
        private var shortScratch = ShortArray(8192)
        private var floatScratch = FloatArray(8192)

        // 32.32 fixed-point fractional frame cursor for zero-allocation resampling
        private var resamplePhaseFrac: Long = 0L

        val isFinished: Boolean
            get() = outputDone && (fifoTail - fifoHead) <= 0

        fun readSectorPcmBytes(dest: ByteArray, destOffset: Int): Int {
            while ((fifoTail - fifoHead) < PCM_BYTES_PER_SECTOR && !outputDone) {
                pumpCodecOnce()
            }
            val avail = fifoTail - fifoHead
            if (avail <= 0) return 0
            val toCopy = minOf(PCM_BYTES_PER_SECTOR, avail)
            fifo.copyInto(dest, destOffset, fifoHead, fifoHead + toCopy)
            fifoHead += toCopy
            if (fifoHead == fifoTail) {
                fifoHead = 0
                fifoTail = 0
            } else if (fifoHead >= 32768) {
                val rem = fifoTail - fifoHead
                fifo.copyInto(fifo, 0, fifoHead, fifoTail)
                fifoHead = 0
                fifoTail = rem
            }
            return toCopy
        }

        private fun ensureFifoCapacity(extraBytes: Int) {
            val avail = fifoTail - fifoHead
            if (fifoTail + extraBytes <= fifo.size) return
            if (avail + extraBytes <= fifo.size) {
                if (avail > 0) fifo.copyInto(fifo, 0, fifoHead, fifoTail)
                fifoHead = 0
                fifoTail = avail
                return
            }
            val nextCap = maxOf(fifo.size * 2, avail + extraBytes + 8192)
            val grown = ByteArray(nextCap)
            if (avail > 0) fifo.copyInto(grown, 0, fifoHead, fifoTail)
            fifo = grown
            fifoHead = 0
            fifoTail = avail
        }

        private fun pumpCodecOnce() {
            var didWork = false
            // Feed up to 4 input packets per pump to keep hardware/software decoder pipeline full
            var fed = 0
            while (!inputDone && fed < 4) {
                val inIdx = codec.dequeueInputBuffer(0L)
                if (inIdx < 0) break
                didWork = true
                fed++
                val buf = codec.getInputBuffer(inIdx) ?: continue
                val sz = extractor.readSampleData(buf, 0)
                if (sz < 0) {
                    codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    codec.queueInputBuffer(inIdx, 0, sz, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }

            val timeoutUs = if (didWork) 0L else 1000L
            val outIdx = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
            when {
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    didWork = true
                    val outFmt = codec.outputFormat
                    if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        srcRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                    }
                    if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        srcCh = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                    }
                    if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    }
                }
                outIdx >= 0 -> {
                    didWork = true
                    val buf = codec.getOutputBuffer(outIdx)
                    if (buf != null && bufferInfo.size > 0) {
                        buf.position(bufferInfo.offset)
                        buf.limit(bufferInfo.offset + bufferInfo.size)
                        appendDecodedBuffer(buf)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }

            if (didWork) {
                idlePolls = 0
            } else {
                idlePolls++
                if (inputDone && idlePolls > 200) {
                    outputDone = true
                }
            }
        }

        private fun appendDecodedBuffer(buf: java.nio.ByteBuffer) {
            val ch = srcCh
            val rate = srcRate
            val sampleCount: Int

            if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                val fb = buf.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                sampleCount = fb.remaining()
                if (sampleCount <= 0) return
                if (floatScratch.size < sampleCount) floatScratch = FloatArray(sampleCount)
                if (shortScratch.size < sampleCount) shortScratch = ShortArray(sampleCount)
                fb.get(floatScratch, 0, sampleCount)
                for (i in 0 until sampleCount) {
                    val v = floatScratch[i].coerceIn(-1f, 1f)
                    shortScratch[i] = (v * 32767f).toInt().toShort()
                }
            } else {
                val byteLen = buf.remaining()
                if (byteLen <= 0) return
                // Fast zero-conversion path: already 44.1kHz stereo 16-bit LE PCM!
                if (rate == 44100 && ch == 2) {
                    val alignedLen = byteLen and 3.inv()
                    if (alignedLen > 0) {
                        ensureFifoCapacity(alignedLen)
                        buf.get(fifo, fifoTail, alignedLen)
                        fifoTail += alignedLen
                    }
                    return
                }
                val sb = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                sampleCount = sb.remaining()
                if (sampleCount <= 0) return
                if (shortScratch.size < sampleCount) shortScratch = ShortArray(sampleCount)
                sb.get(shortScratch, 0, sampleCount)
            }

            val srcFrames = sampleCount / ch
            if (srcFrames <= 0) return

            if (rate == 44100 && ch == 2) {
                val outBytes = srcFrames * 4
                ensureFifoCapacity(outBytes)
                var dst = fifoTail
                val shorts = shortScratch
                for (i in 0 until srcFrames * 2) {
                    val v = shorts[i].toInt()
                    fifo[dst] = (v and 0xFF).toByte()
                    fifo[dst + 1] = ((v ushr 8) and 0xFF).toByte()
                    dst += 2
                }
                fifoTail = dst
                return
            }

            if (rate == 44100) {
                val outBytes = srcFrames * 4
                ensureFifoCapacity(outBytes)
                var dst = fifoTail
                val shorts = shortScratch
                for (f in 0 until srcFrames) {
                    val base = f * ch
                    val l = shorts[base].toInt()
                    val r = if (ch >= 2) shorts[base + 1].toInt() else l
                    fifo[dst] = (l and 0xFF).toByte()
                    fifo[dst + 1] = ((l ushr 8) and 0xFF).toByte()
                    fifo[dst + 2] = (r and 0xFF).toByte()
                    fifo[dst + 3] = ((r ushr 8) and 0xFF).toByte()
                    dst += 4
                }
                fifoTail = dst
                return
            }

            // 32.32 fixed-point resampling from [rate] Hz -> 44100 Hz
            val stepFixed = (rate.toLong() shl 32) / 44100L
            val limitFixed = srcFrames.toLong() shl 32
            val maxOutFrames = (((srcFrames.toLong() * 44100L) / rate) + 4L).toInt()
            ensureFifoCapacity(maxOutFrames * 4)

            var posFixed = resamplePhaseFrac
            var dst = fifoTail
            val shorts = shortScratch
            while (posFixed < limitFixed) {
                val sf = (posFixed ushr 32).toInt()
                val base = sf * ch
                val l = shorts[base].toInt()
                val r = if (ch >= 2) shorts[base + 1].toInt() else l
                fifo[dst] = (l and 0xFF).toByte()
                fifo[dst + 1] = ((l ushr 8) and 0xFF).toByte()
                fifo[dst + 2] = (r and 0xFF).toByte()
                fifo[dst + 3] = ((r ushr 8) and 0xFF).toByte()
                dst += 4
                posFixed += stepFixed
            }
            resamplePhaseFrac = posFixed - limitFixed
            fifoTail = dst
        }

        fun close() {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { extractor.release() }
        }

        companion object {
            fun open(context: Context, pathOrUri: String): StreamingPcm44100Decoder? {
                val extractor = MediaExtractor()
                var codec: MediaCodec? = null
                return try {
                    if (pathOrUri.startsWith("content://") || pathOrUri.startsWith("file://")) {
                        extractor.setDataSource(context, Uri.parse(pathOrUri), null)
                    } else {
                        extractor.setDataSource(pathOrUri)
                    }
                    var track = -1
                    var format: MediaFormat? = null
                    for (i in 0 until extractor.trackCount) {
                        val f = extractor.getTrackFormat(i)
                        if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) {
                            track = i
                            format = f
                            break
                        }
                    }
                    if (track < 0 || format == null) {
                        extractor.release()
                        return null
                    }
                    extractor.selectTrack(track)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: run {
                        extractor.release()
                        return null
                    }
                    val rate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
                    val ch = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
                    val enc = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                    val durUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
                    val estSectors = ((durUs.coerceAtLeast(0L) * 75L) / 1_000_000L).toInt()

                    codec = MediaCodec.createDecoderByType(mime).apply {
                        configure(format, null, null, 0)
                        start()
                    }
                    StreamingPcm44100Decoder(extractor, codec, rate, ch, enc, estSectors)
                } catch (_: Exception) {
                    runCatching { codec?.stop() }
                    runCatching { codec?.release() }
                    runCatching { extractor.release() }
                    null
                }
            }
        }
    }
}
