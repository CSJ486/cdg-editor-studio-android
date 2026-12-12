package com.example.tools

import android.content.Context
import android.media.AudioFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import com.example.cdg.CdgConstants
import com.example.cdg.CdgDecoder
import com.example.cdg.CdgPacket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class Mp4AspectRatio(
    val label: String,
    val fileTag: String
) {
    RATIO_16_9("16:9", "16x9"),
    RATIO_4_3("4:3", "4x3")
}

enum class Mp4ResolutionPreset(
    val label: String,
    val height: Int,
    val width16x9: Int,
    val scaledWidth16x9: Int,
    val width4x3: Int,
    val scaledHeight4x3: Int
) {
    P480(
        label = "480p",
        height = 480,
        width16x9 = 848,
        scaledWidth16x9 = 668,
        width4x3 = 640,
        scaledHeight4x3 = 460
    ),
    P720(
        label = "720p",
        height = 720,
        width16x9 = 1280,
        scaledWidth16x9 = 1000,
        width4x3 = 960,
        scaledHeight4x3 = 692
    ),
    P1080(
        label = "1080p",
        height = 1080,
        width16x9 = 1920,
        scaledWidth16x9 = 1500,
        width4x3 = 1440,
        scaledHeight4x3 = 1036
    );

    fun widthFor(aspectRatio: Mp4AspectRatio): Int = when (aspectRatio) {
        Mp4AspectRatio.RATIO_16_9 -> width16x9
        Mp4AspectRatio.RATIO_4_3 -> width4x3
    }

    fun scaledWidthFor(aspectRatio: Mp4AspectRatio): Int = when (aspectRatio) {
        Mp4AspectRatio.RATIO_16_9 -> scaledWidth16x9
        Mp4AspectRatio.RATIO_4_3 -> width4x3
    }

    fun scaledHeightFor(aspectRatio: Mp4AspectRatio): Int = when (aspectRatio) {
        Mp4AspectRatio.RATIO_16_9 -> height
        Mp4AspectRatio.RATIO_4_3 -> scaledHeight4x3
    }

    val width: Int get() = width16x9
    val scaledWidth: Int get() = scaledWidth16x9
    val scaledHeight: Int get() = height
    val xOffset: Int get() = ((width - scaledWidth) / 2) and 1.inv()
    val yOffset: Int get() = ((height - scaledHeight) / 2) and 1.inv()
}

enum class Mp4FrameRatePreset(
    val label: String,
    val fpsValue: Double?
) {
    FPS_15("15", 15.0),
    FPS_24("24", 24.0),
    FPS_25("25", 25.0),
    FPS_29_97("29.97", 30_000.0 / 1001.0),
    FPS_30("30", 30.0),
    FPS_48("48", 48.0),
    FPS_50("50", 50.0),
    FPS_59_94("59.94", 60_000.0 / 1001.0),
    CUSTOM("Custom", null)
}

data class Mp4ExportConfig(
    val resolution: Mp4ResolutionPreset = Mp4ResolutionPreset.P1080,
    val fps: Double = 30.0,
    val aspectRatio: Mp4AspectRatio = Mp4AspectRatio.RATIO_16_9
) {
    val width: Int get() = resolution.widthFor(aspectRatio)
    val height: Int get() = resolution.height
    val scaledWidth: Int get() = resolution.scaledWidthFor(aspectRatio)
    val scaledHeight: Int get() = resolution.scaledHeightFor(aspectRatio)
    val xOffset: Int get() = ((width - scaledWidth) / 2) and 1.inv()
    val yOffset: Int get() = ((height - scaledHeight) / 2) and 1.inv()
    val safeFps: Double get() = fps.coerceIn(1.0, 120.0)
    val integerFps: Int get() = safeFps.roundToInt().coerceIn(1, 120)
    val targetBitrate: Int
        get() {
            val pixelFactor = (width.toDouble() * height.toDouble()) / (848.0 * 480.0)
            val fpsFactor = (safeFps / 30.0).coerceIn(0.6, 2.0)
            return (1_200_000.0 * pixelFactor * fpsFactor).roundToInt().coerceIn(800_000, 10_000_000)
        }
}

/**
 * Exports CD+G + audio to H.264/AAC MP4 at 480p, 720p, or 1080p in 16:9 or 4:3
 * with configurable integer or fractional (29.97, 59.94, custom) frame rates.
 */
object Mp4Exporter {

    const val VIDEO_WIDTH = 1920
    const val VIDEO_HEIGHT = 1080
    const val SCALED_WIDTH = 1500 // 300 * 5
    const val SCALED_HEIGHT = 1080 // 216 * 5
    const val X_OFFSET = (VIDEO_WIDTH - SCALED_WIDTH) / 2 // 210
    const val FPS = 30

    private data class CandidateEncoder(
        val name: String?,
        val colorFormat: Int,
        val supportsBaseline: Boolean,
        val useInputImage: Boolean
    )

    suspend fun exportMp4(
        context: Context,
        outputUri: Uri,
        packets: List<CdgPacket>,
        audioPathOrUri: String?,
        durationMs: Long,
        config: Mp4ExportConfig = Mp4ExportConfig(),
        onProgress: (Float, String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val tempFile = File(context.cacheDir, "export_${System.currentTimeMillis()}.mp4")
        try {
            onProgress(0.03f, "Preparing audio...")
            val rawPcm = if (!audioPathOrUri.isNullOrBlank()) {
                decodeTo44100StereoPcm(context, audioPathOrUri)
            } else {
                ShortArray(0)
            }
            val pcmAudio = when {
                rawPcm.isEmpty() -> ShortArray(0)
                rawPcm.size < 2048 -> ShortArray(2048).also { rawPcm.copyInto(it) }
                (rawPcm.size and 1) != 0 -> rawPcm.copyOf(rawPcm.size - 1)
                else -> rawPcm
            }

            val packetsDurationMs = (packets.size * 1000L) / CdgConstants.PACKETS_PER_SECOND
            val audioDurationMs = if (pcmAudio.isNotEmpty()) ((pcmAudio.size / 2L) * 1000L) / 44100L else 0L
            val totalDurationMs = maxOf(durationMs, packetsDurationMs, audioDurationMs, 1000L)
            val safeFps = config.safeFps
            val totalFrames = ceil((totalDurationMs * safeFps) / 1000.0).toInt().coerceAtLeast(15)

            val candidates = selectCandidateAvcEncoders(config)
            var lastError: Exception? = null
            var encodedOk = false

            for ((idx, candidate) in candidates.withIndex()) {
                coroutineContext.ensureActive()
                if (tempFile.exists()) tempFile.delete()
                try {
                    encodeWithCandidate(
                        candidate = candidate,
                        config = config,
                        tempFile = tempFile,
                        packets = packets,
                        pcmAudio = pcmAudio,
                        totalFrames = totalFrames,
                        onProgress = onProgress
                    )
                    verifyMp4Readable(tempFile)
                    encodedOk = true
                    break
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    lastError = e
                    if (idx < candidates.lastIndex) {
                        onProgress(0.05f, "Retrying with fallback encoder...")
                    }
                }
            }

            if (!encodedOk) {
                throw lastError ?: IllegalStateException("No working H.264 encoder available on this device")
            }

            onProgress(0.95f, "Writing MP4 to destination...")
            val outStream = context.contentResolver.openOutputStream(outputUri, "wt")
                ?: context.contentResolver.openOutputStream(outputUri)
                ?: throw IllegalStateException("Cannot open destination output stream")
            outStream.use { out ->
                FileInputStream(tempFile).use { inp -> inp.copyTo(out) }
                out.flush()
            }
            onProgress(1.0f, "MP4 Export Complete")
        } finally {
            tempFile.delete()
        }
    }

    private suspend fun encodeWithCandidate(
        candidate: CandidateEncoder,
        config: Mp4ExportConfig,
        tempFile: File,
        packets: List<CdgPacket>,
        pcmAudio: ShortArray,
        totalFrames: Int,
        onProgress: (Float, String) -> Unit
    ) {
        val outWidth = config.width
        val outHeight = config.height
        val safeFps = config.safeFps

        var videoCodec: MediaCodec? = null
        var audioCodec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outWidth, outHeight).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, candidate.colorFormat)
                setInteger(MediaFormat.KEY_BIT_RATE, config.targetBitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, config.integerFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                if (candidate.supportsBaseline) {
                    setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                    setInteger(
                        MediaFormat.KEY_LEVEL,
                        if (outHeight >= 1080 && safeFps > 31.0) MediaCodecInfo.CodecProfileLevel.AVCLevel42
                        else if (outHeight >= 1080) MediaCodecInfo.CodecProfileLevel.AVCLevel4
                        else MediaCodecInfo.CodecProfileLevel.AVCLevel31
                    )
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                }
            }

            videoCodec = if (candidate.name != null) {
                MediaCodec.createByCodecName(candidate.name)
            } else {
                MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            }
            videoCodec.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            videoCodec.start()

            val inFmt = runCatching { videoCodec.inputFormat }.getOrNull()
            val inputStride = inFmt?.getIntOrDefault(MediaFormat.KEY_STRIDE, outWidth)
                ?.coerceAtLeast(outWidth) ?: outWidth
            val inputSliceHeight = inFmt?.getIntOrDefault(MediaFormat.KEY_SLICE_HEIGHT, outHeight)
                ?.coerceAtLeast(outHeight) ?: outHeight
            @Suppress("DEPRECATION")
            val isSemiPlanar = candidate.colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar

            if (pcmAudio.isNotEmpty()) {
                val aacFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, 2).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                }
                audioCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                    configure(aacFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    start()
                }
            }

            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            var videoTrackIndex = -1
            var audioTrackIndex = -1
            var writtenVideoSamples = 0
            var lastVideoPtsUs = -1L
            var lastAudioPtsUs = -1L

            val videoInfo = MediaCodec.BufferInfo()
            val audioInfo = MediaCodec.BufferInfo()
            val pendingVideoSamples = mutableListOf<Pair<ByteArray, MediaCodec.BufferInfo>>()
            val pendingAudioSamples = mutableListOf<Pair<ByteArray, MediaCodec.BufferInfo>>()

            val decoder = CdgDecoder()
            val frameArgb = IntArray(CdgConstants.PIXEL_COUNT)
            val neededYuvSize = inputStride * inputSliceHeight + 2 * ((inputStride / 2) * (inputSliceHeight / 2))
            val fallbackYuvBuffer = ByteArray(neededYuvSize)
            val xLookup = IntArray(config.scaledWidth) { dx -> (dx * CdgConstants.SCREEN_WIDTH) / config.scaledWidth }
            val yLookup = IntArray(config.scaledHeight) { dy -> (dy * CdgConstants.SCREEN_HEIGHT) / config.scaledHeight }

            var packetCursor = 0
            var frameIndex = 0
            var videoInputDone = false
            var videoOutputDone = false

            var audioSampleCursor = 0
            var audioInputDone = audioCodec == null
            var audioOutputDone = audioCodec == null

            fun writeSampleSafely(trackIdx: Int, bytes: ByteBuffer, info: MediaCodec.BufferInfo, isVideo: Boolean) {
                val m = muxer
                val cleanFlags = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                var pts = info.presentationTimeUs.coerceAtLeast(0L)
                if (isVideo) {
                    if (pts <= lastVideoPtsUs) pts = lastVideoPtsUs + 1L
                    lastVideoPtsUs = pts
                    writtenVideoSamples++
                } else {
                    if (pts <= lastAudioPtsUs) pts = lastAudioPtsUs + 1L
                    lastAudioPtsUs = pts
                }
                val cleanInfo = MediaCodec.BufferInfo().apply {
                    set(info.offset, info.size, pts, cleanFlags)
                }
                m.writeSampleData(trackIdx, bytes, cleanInfo)
            }

            fun tryStartMuxer() {
                if (muxerStarted) return
                val m = muxer
                val needAudio = audioCodec != null
                if (videoTrackIndex >= 0 && (!needAudio || audioTrackIndex >= 0)) {
                    m.start()
                    muxerStarted = true
                    pendingVideoSamples.forEach { (bytes, info) ->
                        writeSampleSafely(videoTrackIndex, ByteBuffer.wrap(bytes), info, isVideo = true)
                    }
                    pendingVideoSamples.clear()
                    pendingAudioSamples.forEach { (bytes, info) ->
                        writeSampleSafely(audioTrackIndex, ByteBuffer.wrap(bytes), info, isVideo = false)
                    }
                    pendingAudioSamples.clear()
                }
            }

            var stallLoops = 0
            while (!videoOutputDone || !audioOutputDone) {
                coroutineContext.ensureActive()
                var progressed = false

                val pauseVideoWaitAudio = !muxerStarted && audioCodec != null && pendingVideoSamples.size >= 8
                if (!videoInputDone && !pauseVideoWaitAudio) {
                    val inIdx = videoCodec.dequeueInputBuffer(2000)
                    if (inIdx >= 0) {
                        progressed = true
                        if (frameIndex >= totalFrames) {
                            videoCodec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            videoInputDone = true
                        } else {
                            val ptsUs = ((frameIndex.toDouble() * 1_000_000.0) / safeFps).roundToLong()
                            val targetPacket = (((frameIndex.toDouble() / safeFps) * CdgConstants.PACKETS_PER_SECOND))
                                .toInt().coerceIn(0, packets.size)
                            while (packetCursor < targetPacket) {
                                decoder.processPacket(packets[packetCursor])
                                packetCursor++
                            }
                            decoder.renderArgb(frameArgb)

                            val bufCap = runCatching { videoCodec.getInputBuffer(inIdx)?.capacity() }.getOrNull()
                                ?: (inputStride * inputSliceHeight * 3 / 2)
                            val img = if (candidate.useInputImage) {
                                runCatching { videoCodec.getInputImage(inIdx) }.getOrNull()
                            } else null

                            if (img != null) {
                                try {
                                    renderScaledCenteredToImage(
                                        argb300x216 = frameArgb,
                                        image = img,
                                        config = config,
                                        xLookup = xLookup,
                                        yLookup = yLookup
                                    )
                                } finally {
                                    img.close()
                                }
                                videoCodec.queueInputBuffer(inIdx, 0, bufCap, ptsUs, 0)
                            } else {
                                val buf = videoCodec.getInputBuffer(inIdx)!!
                                buf.clear()
                                renderScaledCenteredYuv(
                                    argb300x216 = frameArgb,
                                    yuvOut = fallbackYuvBuffer,
                                    config = config,
                                    stride = inputStride,
                                    sliceHeight = inputSliceHeight,
                                    semiPlanar = isSemiPlanar,
                                    xLookup = xLookup,
                                    yLookup = yLookup
                                )
                                val writeLen = minOf(fallbackYuvBuffer.size, buf.remaining())
                                buf.put(fallbackYuvBuffer, 0, writeLen)
                                videoCodec.queueInputBuffer(inIdx, 0, writeLen, ptsUs, 0)
                            }

                            frameIndex++
                            if (frameIndex % 10 == 0 || frameIndex == totalFrames) {
                                onProgress((frameIndex.toFloat() / totalFrames) * 0.9f, "Encoding frame $frameIndex / $totalFrames")
                            }
                        }
                    }
                }

                while (!videoOutputDone) {
                    val outIdx = videoCodec.dequeueOutputBuffer(videoInfo, 1000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            progressed = true
                            if (videoTrackIndex < 0) {
                                videoTrackIndex = muxer.addTrack(videoCodec.outputFormat)
                                tryStartMuxer()
                            }
                        }
                        outIdx >= 0 -> {
                            progressed = true
                            val outBuf = videoCodec.getOutputBuffer(outIdx)
                            if (outBuf != null && (videoInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && videoInfo.size > 0) {
                                outBuf.position(videoInfo.offset)
                                outBuf.limit(videoInfo.offset + videoInfo.size)
                                if (muxerStarted) {
                                    writeSampleSafely(videoTrackIndex, outBuf, videoInfo, isVideo = true)
                                } else {
                                    val copy = ByteArray(videoInfo.size)
                                    outBuf.get(copy)
                                    val infoCopy = MediaCodec.BufferInfo().apply {
                                        set(0, videoInfo.size, videoInfo.presentationTimeUs, videoInfo.flags)
                                    }
                                    pendingVideoSamples.add(copy to infoCopy)
                                }
                            }
                            videoCodec.releaseOutputBuffer(outIdx, false)
                            if ((videoInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                videoOutputDone = true
                            }
                        }
                        else -> break
                    }
                }

                val pauseAudioWaitVideo = !muxerStarted && pendingAudioSamples.size >= 24
                if (!audioInputDone && !pauseAudioWaitVideo && audioCodec != null) {
                    val inIdx = audioCodec.dequeueInputBuffer(1000)
                    if (inIdx >= 0) {
                        progressed = true
                        val buf = audioCodec.getInputBuffer(inIdx)!!
                        buf.clear()
                        if (audioSampleCursor >= pcmAudio.size) {
                            audioCodec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            audioInputDone = true
                        } else {
                            val maxEvenShorts = minOf(buf.capacity() / 2, pcmAudio.size - audioSampleCursor) and 1.inv()
                            if (maxEvenShorts <= 0) {
                                audioCodec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                audioInputDone = true
                            } else {
                                val chunkBytes = ByteArray(maxEvenShorts * 2)
                                ByteBuffer.wrap(chunkBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    .put(pcmAudio, audioSampleCursor, maxEvenShorts)
                                buf.put(chunkBytes)
                                val ptsUs = ((audioSampleCursor / 2).toLong() * 1_000_000L) / 44100L
                                audioCodec.queueInputBuffer(inIdx, 0, chunkBytes.size, ptsUs, 0)
                                audioSampleCursor += maxEvenShorts
                            }
                        }
                    }
                }

                while (!audioOutputDone && audioCodec != null) {
                    val outIdx = audioCodec.dequeueOutputBuffer(audioInfo, 1000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            progressed = true
                            if (audioTrackIndex < 0) {
                                audioTrackIndex = muxer.addTrack(audioCodec.outputFormat)
                                tryStartMuxer()
                            }
                        }
                        outIdx >= 0 -> {
                            progressed = true
                            val outBuf = audioCodec.getOutputBuffer(outIdx)
                            if (outBuf != null && (audioInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && audioInfo.size > 0) {
                                outBuf.position(audioInfo.offset)
                                outBuf.limit(audioInfo.offset + audioInfo.size)
                                if (muxerStarted) {
                                    writeSampleSafely(audioTrackIndex, outBuf, audioInfo, isVideo = false)
                                } else {
                                    val copy = ByteArray(audioInfo.size)
                                    outBuf.get(copy)
                                    val infoCopy = MediaCodec.BufferInfo().apply {
                                        set(0, audioInfo.size, audioInfo.presentationTimeUs, audioInfo.flags)
                                    }
                                    pendingAudioSamples.add(copy to infoCopy)
                                }
                            }
                            audioCodec.releaseOutputBuffer(outIdx, false)
                            if ((audioInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                audioOutputDone = true
                            }
                        }
                        else -> break
                    }
                }

                if (progressed) {
                    stallLoops = 0
                } else {
                    stallLoops++
                    if (stallLoops > 2000) {
                        throw IllegalStateException("MediaCodec stalled before completing export")
                    }
                }
            }

            if (!muxerStarted || writtenVideoSamples <= 0) {
                throw IllegalStateException("MP4 muxer did not receive valid video frames")
            }
        } finally {
            runCatching { videoCodec?.stop() }
            runCatching { videoCodec?.release() }
            runCatching { audioCodec?.stop() }
            runCatching { audioCodec?.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    private fun verifyMp4Readable(mp4File: File) {
        if (!mp4File.exists() || mp4File.length() < 256L) {
            throw IllegalStateException("Exported MP4 file is empty")
        }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(mp4File.absolutePath)
            if (extractor.trackCount <= 0) {
                throw IllegalStateException("Exported MP4 contains no media tracks")
            }
            var videoTrack = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/")) {
                    videoTrack = i
                    break
                }
            }
            if (videoTrack < 0) {
                throw IllegalStateException("Exported MP4 contains no video track")
            }
            extractor.selectTrack(videoTrack)
            if (extractor.sampleTrackIndex < 0) {
                throw IllegalStateException("Exported MP4 video track has no readable samples")
            }
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun renderScaledCenteredToImage(
        argb300x216: IntArray,
        image: Image,
        config: Mp4ExportConfig,
        xLookup: IntArray,
        yLookup: IntArray
    ) {
        val outWidth = config.width
        val outHeight = config.height
        val scaledW = config.scaledWidth
        val scaledH = config.scaledHeight
        val xOff = config.xOffset
        val yOff = config.yOffset

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride

        val blackRow = ByteArray(outWidth) { 16 }
        if (yPixelStride == 1) {
            for (row in 0 until outHeight) {
                yBuf.position(row * yRowStride)
                yBuf.put(blackRow)
            }
        } else {
            for (row in 0 until outHeight) {
                val base = row * yRowStride
                for (col in 0 until outWidth) {
                    yBuf.put(base + col * yPixelStride, 16)
                }
            }
        }

        val halfW = outWidth / 2
        val halfH = outHeight / 2
        val neutralRow = ByteArray(halfW) { 128.toByte() }
        if (uPixelStride == 1) {
            for (row in 0 until halfH) {
                uBuf.position(row * uRowStride)
                uBuf.put(neutralRow)
            }
        } else {
            for (row in 0 until halfH) {
                val base = row * uRowStride
                for (col in 0 until halfW) {
                    uBuf.put(base + col * uPixelStride, 128.toByte())
                }
            }
        }
        if (vPixelStride == 1) {
            for (row in 0 until halfH) {
                vBuf.position(row * vRowStride)
                vBuf.put(neutralRow)
            }
        } else {
            for (row in 0 until halfH) {
                val base = row * vRowStride
                for (col in 0 until halfW) {
                    vBuf.put(base + col * vPixelStride, 128.toByte())
                }
            }
        }

        val yScaledRow = ByteArray(scaledW)
        var lastSy = -1
        for (dy in 0 until scaledH) {
            val sy = yLookup[dy]
            val py = yOff + dy
            val writeUvRow = (py and 1) == 0

            if (sy != lastSy || writeUvRow) {
                val srcRow = sy * CdgConstants.SCREEN_WIDTH
                val uvRow = py ushr 1
                val uBase = uvRow * uRowStride
                val vBase = uvRow * vRowStride

                for (dx in 0 until scaledW) {
                    val sx = xLookup[dx]
                    val argb = argb300x216[srcRow + sx]
                    val r = (argb ushr 16) and 0xFF
                    val g = (argb ushr 8) and 0xFF
                    val b = argb and 0xFF

                    val yVal = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(16, 235).toByte()
                    yScaledRow[dx] = yVal

                    if (writeUvRow) {
                        val px = xOff + dx
                        if ((px and 1) == 0) {
                            val uvCol = px ushr 1
                            val uVal = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(16, 240).toByte()
                            val vVal = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(16, 240).toByte()
                            uBuf.put(uBase + uvCol * uPixelStride, uVal)
                            vBuf.put(vBase + uvCol * vPixelStride, vVal)
                        }
                    }
                }
                lastSy = sy
            }

            if (yPixelStride == 1) {
                yBuf.position(py * yRowStride + xOff)
                yBuf.put(yScaledRow)
            } else {
                val base = py * yRowStride + xOff * yPixelStride
                for (col in 0 until scaledW) {
                    yBuf.put(base + col * yPixelStride, yScaledRow[col])
                }
            }
        }
    }

    /**
     * Exact 5x nearest-neighbor scale (300x216 -> 1500x1080) centered at x=210 in 1920x1080 YUV420.
     */
    internal fun renderScaled5xCenteredYuv(argb300x216: IntArray, yuvOut: ByteArray, semiPlanar: Boolean) {
        renderScaled5xCenteredYuv(
            argb300x216 = argb300x216,
            yuvOut = yuvOut,
            stride = VIDEO_WIDTH,
            sliceHeight = VIDEO_HEIGHT,
            semiPlanar = semiPlanar
        )
    }

    internal fun renderScaled5xCenteredYuv(
        argb300x216: IntArray,
        yuvOut: ByteArray,
        stride: Int,
        sliceHeight: Int,
        semiPlanar: Boolean
    ) {
        val cfg = Mp4ExportConfig(Mp4ResolutionPreset.P1080, 30.0)
        val xLookup = IntArray(cfg.scaledWidth) { dx -> (dx * CdgConstants.SCREEN_WIDTH) / cfg.scaledWidth }
        val yLookup = IntArray(cfg.scaledHeight) { dy -> (dy * CdgConstants.SCREEN_HEIGHT) / cfg.scaledHeight }
        renderScaledCenteredYuv(argb300x216, yuvOut, cfg, stride, sliceHeight, semiPlanar, xLookup, yLookup)
    }

    internal fun renderScaledCenteredYuv(
        argb300x216: IntArray,
        yuvOut: ByteArray,
        config: Mp4ExportConfig,
        stride: Int = config.width,
        sliceHeight: Int = config.height,
        semiPlanar: Boolean = true,
        xLookup: IntArray = IntArray(config.scaledWidth) { dx -> (dx * CdgConstants.SCREEN_WIDTH) / config.scaledWidth },
        yLookup: IntArray = IntArray(config.scaledHeight) { dy -> (dy * CdgConstants.SCREEN_HEIGHT) / config.scaledHeight }
    ) {
        val yPlaneSize = stride * sliceHeight
        val uvBase = yPlaneSize
        val uStride = stride / 2
        val vPlaneOffset = (stride / 2) * (sliceHeight / 2)

        yuvOut.fill(16.toByte(), 0, minOf(yPlaneSize, yuvOut.size))
        if (yPlaneSize < yuvOut.size) {
            yuvOut.fill(128.toByte(), yPlaneSize, yuvOut.size)
        }

        val scaledW = config.scaledWidth
        val scaledH = config.scaledHeight
        val xOff = config.xOffset
        val yOff = config.yOffset

        for (dy in 0 until scaledH) {
            val sy = yLookup[dy]
            val py = yOff + dy
            val rowOff = py * stride + xOff
            val srcRow = sy * CdgConstants.SCREEN_WIDTH
            val writeUvRow = (py and 1) == 0
            val uvRow = py ushr 1

            for (dx in 0 until scaledW) {
                val sx = xLookup[dx]
                val argb = argb300x216[srcRow + sx]
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF

                val yVal = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(16, 235).toByte()
                yuvOut[rowOff + dx] = yVal

                if (writeUvRow) {
                    val px = xOff + dx
                    if ((px and 1) == 0) {
                        val uvCol = px ushr 1
                        val uVal = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(16, 240).toByte()
                        val vVal = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(16, 240).toByte()
                        if (semiPlanar) {
                            val idx = uvBase + uvRow * stride + uvCol * 2
                            if (idx + 1 < yuvOut.size) {
                                yuvOut[idx] = uVal
                                yuvOut[idx + 1] = vVal
                            }
                        } else {
                            val idxU = uvBase + uvRow * uStride + uvCol
                            val idxV = uvBase + vPlaneOffset + uvRow * uStride + uvCol
                            if (idxV < yuvOut.size) {
                                yuvOut[idxU] = uVal
                                yuvOut[idxV] = vVal
                            }
                        }
                    }
                }
            }
        }
    }

    private fun selectCandidateAvcEncoders(config: Mp4ExportConfig): List<CandidateEncoder> {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val ranked = mutableListOf<Pair<Int, CandidateEncoder>>()

        for (info in list.codecInfos) {
            if (!info.isEncoder) continue
            if (info.supportedTypes.none { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }) continue

            val caps = runCatching { info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC) }.getOrNull()
                ?: continue
            val sizeOk = runCatching {
                caps.videoCapabilities?.isSizeSupported(config.width, config.height) ?: true
            }.getOrDefault(true)
            if (!sizeOk) continue

            val rateOk = runCatching {
                caps.videoCapabilities?.areSizeAndRateSupported(config.width, config.height, config.safeFps) ?: true
            }.getOrDefault(true)

            val supportsBaseline = caps.profileLevels?.any {
                it.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline
            } ?: false

            val lowerName = info.name.lowercase()
            val isGoldfish = lowerName.contains("goldfish")
            val isGoogleSoftware = lowerName.contains("c2.android.avc") || lowerName.contains("omx.google.h264")
            val isSoftware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isSoftwareOnly else isGoogleSoftware

            val baseRank = when {
                isGoldfish -> 400
                !isSoftware && rateOk -> 0
                !isSoftware -> 50
                isGoogleSoftware && rateOk -> 100
                isGoogleSoftware -> 150
                else -> 250
            }

            @Suppress("DEPRECATION")
            val semiPlanarFormat = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
            @Suppress("DEPRECATION")
            val planarFormat = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
            val formats = caps.colorFormats
            if (formats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)) {
                ranked.add((baseRank + 0) to CandidateEncoder(info.name, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible, supportsBaseline, true))
            }
            if (formats.contains(semiPlanarFormat)) {
                ranked.add((baseRank + 1) to CandidateEncoder(info.name, semiPlanarFormat, supportsBaseline, false))
            }
            if (formats.contains(planarFormat)) {
                ranked.add((baseRank + 2) to CandidateEncoder(info.name, planarFormat, supportsBaseline, false))
            }
        }

        val ordered = ranked.sortedBy { it.first }.map { it.second }.toMutableList()
        ordered.add(CandidateEncoder(null, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible, false, true))
        @Suppress("DEPRECATION")
        ordered.add(CandidateEncoder(null, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar, false, false))
        return ordered.distinctBy { it.name to it.colorFormat }
    }

    /**
     * Decodes audio source into 44.1kHz 16-bit interleaved stereo PCM ShortArray.
     */
    fun decodeTo44100StereoPcm(context: Context, pathOrUri: String): ShortArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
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
            if (track < 0 || format == null) return ShortArray(0)
            extractor.selectTrack(track)

            var srcRate = format.getIntOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
            var srcCh = format.getIntOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2)
            var pcmEncoding = format.getIntOrDefault(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return ShortArray(0)
            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            val chunkSize = 65536
            val chunks = mutableListOf<ShortArray>()
            var curChunk = ShortArray(chunkSize)
            var curPos = 0
            var totalShorts = 0

            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            var idlePolls = 0
            var tmpShorts = ShortArray(8192)
            var tmpFloats = FloatArray(8192)

            fun appendBulkShorts(src: ShortArray, count: Int) {
                var srcOff = 0
                var remaining = count
                while (remaining > 0) {
                    val space = curChunk.size - curPos
                    if (space <= 0) {
                        chunks.add(curChunk)
                        curChunk = ShortArray(chunkSize)
                        curPos = 0
                        continue
                    }
                    val n = minOf(remaining, space)
                    src.copyInto(curChunk, curPos, srcOff, srcOff + n)
                    curPos += n
                    srcOff += n
                    remaining -= n
                    totalShorts += n
                }
            }

            while (!outDone) {
                var didWork = false
                if (!inDone) {
                    val idx = codec.dequeueInputBuffer(0L)
                    if (idx >= 0) {
                        didWork = true
                        val buf = codec.getInputBuffer(idx)!!
                        val sz = extractor.readSampleData(buf, 0)
                        if (sz < 0) {
                            codec.queueInputBuffer(idx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inDone = true
                        } else {
                            codec.queueInputBuffer(idx, 0, sz, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, if (didWork) 0L else 1000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        didWork = true
                        val outFmt = codec.outputFormat
                        srcRate = outFmt.getIntOrDefault(MediaFormat.KEY_SAMPLE_RATE, srcRate)
                        srcCh = outFmt.getIntOrDefault(MediaFormat.KEY_CHANNEL_COUNT, srcCh)
                        pcmEncoding = outFmt.getIntOrDefault(MediaFormat.KEY_PCM_ENCODING, pcmEncoding)
                    }
                    outIdx >= 0 -> {
                        didWork = true
                        val buf = codec.getOutputBuffer(outIdx)
                        if (buf != null && info.size > 0) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                val fb = buf.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                                val count = fb.remaining()
                                if (count > 0) {
                                    if (tmpFloats.size < count) tmpFloats = FloatArray(count)
                                    if (tmpShorts.size < count) tmpShorts = ShortArray(count)
                                    fb.get(tmpFloats, 0, count)
                                    for (i in 0 until count) {
                                        tmpShorts[i] = (tmpFloats[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                                    }
                                    appendBulkShorts(tmpShorts, count)
                                }
                            } else {
                                val sb = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                val count = sb.remaining()
                                if (count > 0) {
                                    if (tmpShorts.size < count) tmpShorts = ShortArray(count)
                                    sb.get(tmpShorts, 0, count)
                                    appendBulkShorts(tmpShorts, count)
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outDone = true
                        }
                    }
                }
                if (didWork) {
                    idlePolls = 0
                } else {
                    idlePolls++
                    if (inDone && idlePolls > 400) break
                }
            }

            if (totalShorts == 0) return ShortArray(0)

            val allRaw = ShortArray(totalShorts)
            var offset = 0
            for (c in chunks) {
                c.copyInto(allRaw, offset)
                offset += c.size
            }
            if (curPos > 0) {
                curChunk.copyInto(allRaw, offset, 0, curPos)
            }

            val safeCh = srcCh.coerceAtLeast(1)
            val srcFrames = totalShorts / safeCh
            if (srcFrames <= 0) return ShortArray(0)

            if (srcRate == 44100 && safeCh == 2) {
                return if ((allRaw.size and 1) == 0) allRaw else allRaw.copyOf(allRaw.size - 1)
            }

            val dstFrames = ((srcFrames.toLong() * 44100L) / srcRate.coerceAtLeast(8000)).toInt().coerceAtLeast(1)
            val out = ShortArray(dstFrames * 2)
            val stepFixed = (srcFrames.toLong() shl 32) / dstFrames.toLong()
            var posFixed = 0L
            val maxSrcFrame = srcFrames - 1
            for (f in 0 until dstFrames) {
                val sf = (posFixed ushr 32).toInt().coerceAtMost(maxSrcFrame)
                posFixed += stepFixed
                val base = sf * safeCh
                val l = allRaw[base]
                val r = if (safeCh >= 2) allRaw[base + 1] else l
                out[f * 2] = l
                out[f * 2 + 1] = r
            }
            return out
        } catch (_: Exception) {
            return ShortArray(0)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun MediaFormat.getIntOrDefault(key: String, defaultValue: Int): Int {
        return if (containsKey(key)) getInteger(key) else defaultValue
    }
}
