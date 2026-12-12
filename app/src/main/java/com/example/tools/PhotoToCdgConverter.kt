package com.example.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import com.example.cdg.CdgColor
import com.example.cdg.CdgConstants
import com.example.cdg.CdgEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

enum class PhotoCropMode(val label: String) {
    CENTER_CROP("Center Crop (Fill)"),
    FIT_CONTAIN("Fit Inside (Letterbox)"),
    SAFE_AREA("Fit Safe Area (288x192)")
}

enum class DitherMode(val label: String) {
    NONE("None (Posterized)"),
    ORDERED_BAYER("Bayer 4x4"),
    FLOYD_STEINBERG("Floyd-Steinberg")
}

data class QuantizedPhotoPreview(
    val palette: List<CdgColor>,
    val pixelsIndexed: ByteArray,
    val previewArgb: IntArray,
    val estimatedPackets: Int,
    val estimatedDrawSeconds: Float
)

object PhotoToCdgConverter {

    private val BAYER_4X4 = arrayOf(
        intArrayOf(0, 8, 2, 10),
        intArrayOf(12, 4, 14, 6),
        intArrayOf(3, 11, 1, 9),
        intArrayOf(15, 7, 13, 5)
    )

    suspend fun loadBitmapFromUri(context: Context, uri: Uri): Bitmap = withContext(Dispatchers.IO) {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            decoder.isMutableRequired = false
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }

    suspend fun convert(
        source: Bitmap,
        cropMode: PhotoCropMode,
        ditherMode: DitherMode,
        prevScreenPixels: ByteArray? = null
    ): QuantizedPhotoPreview = withContext(Dispatchers.Default) {
        val w = CdgConstants.SCREEN_WIDTH
        val h = CdgConstants.SCREEN_HEIGHT
        val scaledArgb = resizeToCdgFrame(source, cropMode)

        // Extract 16-color palette via Median-Cut quantized to 4-bit CD+G RGB
        val palette = extractMedianCutPalette(scaledArgb, maxColors = 16)
        val indexed = quantizeAndDither(scaledArgb, w, h, palette, ditherMode)

        val previewArgb = IntArray(CdgConstants.PIXEL_COUNT) { idx ->
            palette[indexed[idx].toInt() and 0x0F].toArgb()
        }

        val baseline = prevScreenPixels ?: ByteArray(CdgConstants.PIXEL_COUNT) { 0 }
        val diffPackets = CdgEncoder.encodePalette(palette) +
            CdgEncoder.encodeFrameDiff(baseline, indexed, includeBorder = (cropMode != PhotoCropMode.SAFE_AREA))
        val pktCount = diffPackets.size
        val drawSec = pktCount / CdgConstants.PACKETS_PER_SECOND.toFloat()

        QuantizedPhotoPreview(
            palette = palette,
            pixelsIndexed = indexed,
            previewArgb = previewArgb,
            estimatedPackets = pktCount,
            estimatedDrawSeconds = drawSec
        )
    }

    private fun resizeToCdgFrame(source: Bitmap, cropMode: PhotoCropMode): IntArray {
        val targetW = if (cropMode == PhotoCropMode.SAFE_AREA) CdgConstants.SAFE_WIDTH else CdgConstants.SCREEN_WIDTH
        val targetH = if (cropMode == PhotoCropMode.SAFE_AREA) CdgConstants.SAFE_HEIGHT else CdgConstants.SCREEN_HEIGHT

        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)

        val out = IntArray(CdgConstants.PIXEL_COUNT) { 0xFF000000.toInt() }
        val srcPixels = IntArray(srcW * srcH)
        source.getPixels(srcPixels, 0, srcW, 0, 0, srcW, srcH)

        val offsetX = if (cropMode == PhotoCropMode.SAFE_AREA) CdgConstants.SAFE_LEFT else 0
        val offsetY = if (cropMode == PhotoCropMode.SAFE_AREA) CdgConstants.SAFE_TOP else 0

        val scale = if (cropMode == PhotoCropMode.CENTER_CROP) {
            maxOf(targetW.toFloat() / srcW, targetH.toFloat() / srcH)
        } else {
            minOf(targetW.toFloat() / srcW, targetH.toFloat() / srcH)
        }

        val drawW = (srcW * scale).roundToInt().coerceAtLeast(1)
        val drawH = (srcH * scale).roundToInt().coerceAtLeast(1)
        val startX = offsetX + (targetW - drawW) / 2
        val startY = offsetY + (targetH - drawH) / 2

        for (y in offsetY until offsetY + targetH) {
            val sy = (((y - startY).toFloat() / drawH) * srcH).toInt()
            if (sy !in 0 until srcH) continue
            for (x in offsetX until offsetX + targetW) {
                val sx = (((x - startX).toFloat() / drawW) * srcW).toInt()
                if (sx !in 0 until srcW) continue
                out[y * CdgConstants.SCREEN_WIDTH + x] = srcPixels[sy * srcW + sx]
            }
        }
        return out
    }

    private fun extractMedianCutPalette(argb: IntArray, maxColors: Int): List<CdgColor> {
        // Sample pixels (every 2nd pixel for speed)
        val samples = ArrayList<Int>(argb.size / 2)
        for (i in argb.indices step 2) {
            samples.add(argb[i])
        }

        data class Bucket(val pixels: List<Int>) {
            fun rangeChannel(): Int {
                var minR = 255; var maxR = 0
                var minG = 255; var maxG = 0
                var minB = 255; var maxB = 0
                for (p in pixels) {
                    val r = (p ushr 16) and 0xFF
                    val g = (p ushr 8) and 0xFF
                    val b = p and 0xFF
                    if (r < minR) minR = r; if (r > maxR) maxR = r
                    if (g < minG) minG = g; if (g > maxG) maxG = g
                    if (b < minB) minB = b; if (b > maxB) maxB = b
                }
                val dr = maxR - minR
                val dg = maxG - minG
                val db = maxB - minB
                return when {
                    dr >= dg && dr >= db -> 0
                    dg >= dr && dg >= db -> 1
                    else -> 2
                }
            }
        }

        val buckets = mutableListOf(Bucket(samples))
        while (buckets.size < maxColors) {
            val largestIdx = buckets.indices.maxByOrNull { buckets[it].pixels.size } ?: break
            val b = buckets[largestIdx]
            if (b.pixels.size < 2) break
            val ch = b.rangeChannel()
            val sorted = b.pixels.sortedBy { p ->
                when (ch) {
                    0 -> (p ushr 16) and 0xFF
                    1 -> (p ushr 8) and 0xFF
                    else -> p and 0xFF
                }
            }
            val mid = sorted.size / 2
            buckets.removeAt(largestIdx)
            buckets.add(Bucket(sorted.subList(0, mid)))
            buckets.add(Bucket(sorted.subList(mid, sorted.size)))
        }

        val colors = buckets.map { bucket ->
            var sr = 0L; var sg = 0L; var sb = 0L
            for (p in bucket.pixels) {
                sr += (p ushr 16) and 0xFF
                sg += (p ushr 8) and 0xFF
                sb += p and 0xFF
            }
            val count = bucket.pixels.size.coerceAtLeast(1)
            val avgArgb = (0xFF shl 24) or
                (((sr / count).toInt() and 0xFF) shl 16) or
                (((sg / count).toInt() and 0xFF) shl 8) or
                ((sb / count).toInt() and 0xFF)
            CdgColor.fromArgb(avgArgb)
        }.distinct().toMutableList()

        // Ensure index 0 is black/dark if missing, and pad to 16 entries
        while (colors.size < 16) {
            colors.add(CdgColor.BLACK)
        }
        return colors.take(16)
    }

    private fun quantizeAndDither(
        argb: IntArray,
        w: Int,
        h: Int,
        palette: List<CdgColor>,
        ditherMode: DitherMode
    ): ByteArray {
        val out = ByteArray(w * h)
        val rf = FloatArray(w * h)
        val gf = FloatArray(w * h)
        val bf = FloatArray(w * h)

        for (i in argb.indices) {
            rf[i] = ((argb[i] ushr 16) and 0xFF).toFloat()
            gf[i] = ((argb[i] ushr 8) and 0xFF).toFloat()
            bf[i] = (argb[i] and 0xFF).toFloat()
        }

        fun nearestColorIdx(r: Float, g: Float, b: Float): Int {
            val ri = r.coerceIn(0f, 255f)
            val gi = g.coerceIn(0f, 255f)
            val bi = b.coerceIn(0f, 255f)
            var bestIdx = 0
            var bestDist = Float.MAX_VALUE
            for (i in palette.indices) {
                val c = palette[i]
                val dr = ri - c.r8
                val dg = gi - c.g8
                val db = bi - c.b8
                val d = dr * dr * 0.30f + dg * dg * 0.59f + db * db * 0.11f
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            return bestIdx
        }

        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                var r = rf[idx]
                var g = gf[idx]
                var b = bf[idx]

                if (ditherMode == DitherMode.ORDERED_BAYER) {
                    val threshold = (BAYER_4X4[y and 3][x and 3] / 16f - 0.5f) * 34f
                    r += threshold
                    g += threshold
                    b += threshold
                }

                val cIdx = nearestColorIdx(r, g, b)
                out[idx] = cIdx.toByte()

                if (ditherMode == DitherMode.FLOYD_STEINBERG) {
                    val chosen = palette[cIdx]
                    val errR = r - chosen.r8
                    val errG = g - chosen.g8
                    val errB = b - chosen.b8

                    fun addErr(nx: Int, ny: Int, weight: Float) {
                        if (nx in 0 until w && ny in 0 until h) {
                            val nIdx = ny * w + nx
                            rf[nIdx] += errR * weight
                            gf[nIdx] += errG * weight
                            bf[nIdx] += errB * weight
                        }
                    }
                    addErr(x + 1, y, 7f / 16f)
                    addErr(x - 1, y + 1, 3f / 16f)
                    addErr(x, y + 1, 5f / 16f)
                    addErr(x + 1, y + 1, 1f / 16f)
                }
            }
        }
        return out
    }
}
