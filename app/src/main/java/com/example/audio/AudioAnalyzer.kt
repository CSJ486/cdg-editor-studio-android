package com.example.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

data class AudioAnalysisResult(
    val durationMs: Long,
    val waveformPeaks: List<Float>, // Normalized 0f..1f bins (~10 bins/sec)
    val onsetTimestampsMs: List<Long>
)

object AudioAnalyzer {

    suspend fun analyze(context: Context, pathOrUri: String): AudioAnalysisResult = withContext(Dispatchers.IO) {
        val file = if (!pathOrUri.startsWith("content://") && !pathOrUri.startsWith("file://")) {
            File(pathOrUri)
        } else null

        if (file != null && file.exists() && file.extension.equals("wav", ignoreCase = true)) {
            analyzeWavFile(file)?.let { return@withContext it }
        }

        analyzeViaMediaCodec(context, pathOrUri)
    }

    private fun analyzeWavFile(file: File): AudioAnalysisResult? {
        return try {
            FileInputStream(file).use { fis ->
                val header = ByteArray(44)
                if (fis.read(header) < 44) return null
                val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                if (header[0] != 'R'.code.toByte() || header[8] != 'W'.code.toByte()) return null
                val channels = bb.getShort(22).toInt().coerceAtLeast(1)
                val sampleRate = bb.getInt(24).coerceAtLeast(8000)
                val bitsPerSample = bb.getShort(34).toInt().coerceAtLeast(8)
                if (bitsPerSample != 16) return null

                val bytesPerFrame = channels * 2
                val dataBytes = (file.length() - 44L).coerceAtLeast(0L)
                val totalFrames = dataBytes / bytesPerFrame
                val durationMs = (totalFrames * 1000L) / sampleRate

                val windowFrames = (sampleRate / 50).coerceAtLeast(1) // 20ms window
                val chunkBuf = ByteArray(windowFrames * bytesPerFrame)
                val energies = mutableListOf<Float>()

                while (true) {
                    val read = fis.read(chunkBuf)
                    if (read <= 0) break
                    val framesRead = read / bytesPerFrame
                    var sumSq = 0.0
                    var peak = 0f
                    val buf = ByteBuffer.wrap(chunkBuf, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                    for (f in 0 until framesRead) {
                        var mono = 0f
                        for (c in 0 until channels) {
                            mono += buf.getShort().toFloat() / 32768f
                        }
                        mono /= channels
                        sumSq += mono * mono
                        val a = abs(mono)
                        if (a > peak) peak = a
                    }
                    val rms = sqrt(sumSq / framesRead.coerceAtLeast(1)).toFloat()
                    energies.add(max(rms, peak * 0.5f))
                }

                buildAnalysisFromWindows(durationMs, windowMs = 20L, energies = energies)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun analyzeViaMediaCodec(context: Context, pathOrUri: String): AudioAnalysisResult {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            if (pathOrUri.startsWith("content://") || pathOrUri.startsWith("file://")) {
                extractor.setDataSource(context, Uri.parse(pathOrUri), null)
            } else {
                extractor.setDataSource(pathOrUri)
            }
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    format = f
                    break
                }
            }
            if (audioTrack < 0 || format == null) {
                return AudioAnalysisResult(30_000L, List(100) { 0.1f }, emptyList())
            }
            extractor.selectTrack(audioTrack)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else 30_000_000L
            val durationMs = (durationUs / 1000L).coerceAtLeast(1000L)
            val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 44100
            val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2

            val mime = format.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val windowSamples = ((sampleRate * channels) / 50).coerceAtLeast(1) // ~20ms
            var sampleAcc = 0
            var sumSq = 0.0
            val energies = mutableListOf<Float>()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 5000)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        while (shortBuf.hasRemaining()) {
                            val s = shortBuf.get().toFloat() / 32768f
                            sumSq += s * s
                            sampleAcc++
                            if (sampleAcc >= windowSamples) {
                                energies.add(sqrt(sumSq / sampleAcc).toFloat())
                                sumSq = 0.0
                                sampleAcc = 0
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }
            if (sampleAcc > 0) {
                energies.add(sqrt(sumSq / sampleAcc).toFloat())
            }
            return buildAnalysisFromWindows(durationMs, windowMs = 20L, energies = energies)
        } catch (_: Exception) {
            return AudioAnalysisResult(30_000L, List(100) { 0.15f }, emptyList())
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private fun buildAnalysisFromWindows(
        durationMs: Long,
        windowMs: Long,
        energies: List<Float>
    ): AudioAnalysisResult {
        if (energies.isEmpty()) {
            return AudioAnalysisResult(durationMs, List(100) { 0.1f }, emptyList())
        }
        val maxE = energies.maxOrNull()?.coerceAtLeast(0.001f) ?: 1f
        val norm = energies.map { (it / maxE).coerceIn(0f, 1f) }

        // Downsample to ~10 bins/sec (capped between 80 and 1200 bins) for smooth timeline rendering
        val targetBins = ((durationMs / 100L).toInt()).coerceIn(80, 1200)
        val peaks = List(targetBins) { b ->
            val start = (b * norm.size) / targetBins
            val end = (((b + 1) * norm.size) / targetBins).coerceAtLeast(start + 1).coerceAtMost(norm.size)
            var m = 0f
            for (i in start until end) {
                if (norm[i] > m) m = norm[i]
            }
            m
        }

        // Onset detection via positive energy flux + adaptive local threshold
        val flux = FloatArray(norm.size)
        for (i in 1 until norm.size) {
            flux[i] = max(0f, norm[i] - norm[i - 1])
        }
        val onsets = mutableListOf<Long>()
        var lastOnsetMs = -200L
        val halfWin = 6
        for (i in 1 until flux.size - 1) {
            var localSum = 0f
            var count = 0
            for (j in (i - halfWin).coerceAtLeast(0)..(i + halfWin).coerceAtMost(flux.lastIndex)) {
                localSum += flux[j]
                count++
            }
            val threshold = (localSum / count.coerceAtLeast(1)) * 1.85f + 0.045f
            val isLocalMax = flux[i] > flux[i - 1] && flux[i] >= flux[i + 1]
            if (isLocalMax && flux[i] > threshold) {
                val tMs = i * windowMs
                if (tMs - lastOnsetMs >= 130L) {
                    onsets.add(tMs)
                    lastOnsetMs = tMs
                }
            }
        }

        return AudioAnalysisResult(
            durationMs = durationMs,
            waveformPeaks = peaks,
            onsetTimestampsMs = onsets
        )
    }
}
