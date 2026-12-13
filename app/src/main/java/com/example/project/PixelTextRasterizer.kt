package com.example.project

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.cdg.CdgConstants

enum class StudioFontOption(val displayName: String) {
    SPACE_GROTESK("Space Grotesk"),
    PLUS_JAKARTA("Plus Jakarta Sans"),
    JETBRAINS_MONO("JetBrains Mono"),
    PACIFICO("Pacifico"),
    BEBAS_NEUE("Bebas Neue"),
    PRESS_START_2P("Press Start 2P"),
    SOURCE_SANS_OTF("Source Sans OTF"),
    SANS_BOLD("System Sans Bold"),
    SERIF("System Serif"),
    MONOSPACE("System Mono"),
    PIXEL_5X7("Retro Pixel 5x7")
}

data class TextMask(
    val width: Int,
    val height: Int,
    val pixels: BooleanArray // width * height
)

interface PixelTextRasterizer {
    fun measureTextWidth(text: String, font: StudioFontOption, fontSizePx: Int): Int
    fun lineHeight(font: StudioFontOption, fontSizePx: Int): Int
    fun rasterize(text: String, font: StudioFontOption, fontSizePx: Int): TextMask
}

/**
 * Crisp non-anti-aliased Android Typeface rasterizer (minSdk 26+).
 */
class AndroidTextRasterizer(private val context: Context) : PixelTextRasterizer {

    private val typefaceCache = mutableMapOf<StudioFontOption, Typeface>()

    private fun typefaceFor(option: StudioFontOption): Typeface =
        typefaceCache.getOrPut(option) {
            when (option) {
                StudioFontOption.SPACE_GROTESK ->
                    ResourcesCompat.getFont(context, R.font.space_grotesk) ?: Typeface.DEFAULT_BOLD
                StudioFontOption.PLUS_JAKARTA ->
                    ResourcesCompat.getFont(context, R.font.plus_jakarta_sans) ?: Typeface.DEFAULT
                StudioFontOption.JETBRAINS_MONO ->
                    ResourcesCompat.getFont(context, R.font.jetbrains_mono) ?: Typeface.MONOSPACE
                StudioFontOption.PACIFICO ->
                    ResourcesCompat.getFont(context, R.font.pacifico) ?: Typeface.DEFAULT
                StudioFontOption.BEBAS_NEUE ->
                    ResourcesCompat.getFont(context, R.font.bebas_neue) ?: Typeface.DEFAULT_BOLD
                StudioFontOption.PRESS_START_2P ->
                    ResourcesCompat.getFont(context, R.font.press_start_2p) ?: Typeface.MONOSPACE
                StudioFontOption.SOURCE_SANS_OTF ->
                    ResourcesCompat.getFont(context, R.font.source_sans_otf) ?: Typeface.DEFAULT
                StudioFontOption.SANS_BOLD -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                StudioFontOption.SERIF -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
                StudioFontOption.MONOSPACE -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                StudioFontOption.PIXEL_5X7 -> Typeface.MONOSPACE
            }
        }

    private fun makePaint(font: StudioFontOption, fontSizePx: Int): Paint = Paint().apply {
        isAntiAlias = false
        isFilterBitmap = false
        isDither = false
        color = Color.WHITE
        textSize = fontSizePx.toFloat().coerceAtLeast(8f)
        typeface = typefaceFor(font)
    }

    override fun measureTextWidth(text: String, font: StudioFontOption, fontSizePx: Int): Int {
        if (font == StudioFontOption.PIXEL_5X7) {
            return BitmapFont5x7Rasterizer.measureTextWidth(text, font, fontSizePx)
        }
        if (text.isEmpty()) return 0
        val paint = makePaint(font, fontSizePx)
        return paint.measureText(text).toInt().coerceAtLeast(1)
    }

    override fun lineHeight(font: StudioFontOption, fontSizePx: Int): Int {
        if (font == StudioFontOption.PIXEL_5X7) {
            return BitmapFont5x7Rasterizer.lineHeight(font, fontSizePx)
        }
        val paint = makePaint(font, fontSizePx)
        val fm = paint.fontMetricsInt
        return (fm.descent - fm.ascent).coerceAtLeast(fontSizePx)
    }

    override fun rasterize(text: String, font: StudioFontOption, fontSizePx: Int): TextMask {
        if (font == StudioFontOption.PIXEL_5X7) {
            return BitmapFont5x7Rasterizer.rasterize(text, font, fontSizePx)
        }
        if (text.isEmpty()) return TextMask(1, 1, BooleanArray(1))
        val paint = makePaint(font, fontSizePx)
        val fm = paint.fontMetricsInt
        val w = (paint.measureText(text).toInt() + 2).coerceIn(1, CdgConstants.SCREEN_WIDTH)
        val h = (fm.descent - fm.ascent + 2).coerceIn(1, CdgConstants.SCREEN_HEIGHT)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        val canvas = Canvas(bmp)
        canvas.drawText(text, 1f, (-fm.ascent + 1).toFloat(), paint)
        val argb = IntArray(w * h)
        bmp.getPixels(argb, 0, w, 0, 0, w, h)
        bmp.recycle()
        val mask = BooleanArray(w * h) { i -> ((argb[i] ushr 24) and 0xFF) >= 96 }
        return TextMask(w, h, mask)
    }
}

/**
 * Deterministic 5x7 crisp bitmap font rasterizer (works on JVM tests and retro pixel text mode).
 */
object BitmapFont5x7Rasterizer : PixelTextRasterizer {
    private val glyphs: Map<Char, IntArray> = mapOf(
        'A' to intArrayOf(0x0E, 0x11, 0x11, 0x1F, 0x11, 0x11, 0x11),
        'B' to intArrayOf(0x1E, 0x11, 0x11, 0x1E, 0x11, 0x11, 0x1E),
        'C' to intArrayOf(0x0E, 0x11, 0x10, 0x10, 0x10, 0x11, 0x0E),
        'D' to intArrayOf(0x1E, 0x11, 0x11, 0x11, 0x11, 0x11, 0x1E),
        'E' to intArrayOf(0x1F, 0x10, 0x10, 0x1E, 0x10, 0x10, 0x1F),
        'F' to intArrayOf(0x1F, 0x10, 0x10, 0x1E, 0x10, 0x10, 0x10),
        'G' to intArrayOf(0x0E, 0x11, 0x10, 0x17, 0x11, 0x11, 0x0F),
        'H' to intArrayOf(0x11, 0x11, 0x11, 0x1F, 0x11, 0x11, 0x11),
        'I' to intArrayOf(0x0E, 0x04, 0x04, 0x04, 0x04, 0x04, 0x0E),
        'J' to intArrayOf(0x07, 0x02, 0x02, 0x02, 0x12, 0x12, 0x0C),
        'K' to intArrayOf(0x11, 0x12, 0x14, 0x18, 0x14, 0x12, 0x11),
        'L' to intArrayOf(0x10, 0x10, 0x10, 0x10, 0x10, 0x10, 0x1F),
        'M' to intArrayOf(0x11, 0x1B, 0x15, 0x15, 0x11, 0x11, 0x11),
        'N' to intArrayOf(0x11, 0x19, 0x15, 0x13, 0x11, 0x11, 0x11),
        'O' to intArrayOf(0x0E, 0x11, 0x11, 0x11, 0x11, 0x11, 0x0E),
        'P' to intArrayOf(0x1E, 0x11, 0x11, 0x1E, 0x10, 0x10, 0x10),
        'Q' to intArrayOf(0x0E, 0x11, 0x11, 0x11, 0x15, 0x12, 0x0D),
        'R' to intArrayOf(0x1E, 0x11, 0x11, 0x1E, 0x14, 0x12, 0x11),
        'S' to intArrayOf(0x0F, 0x10, 0x10, 0x0E, 0x01, 0x01, 0x1E),
        'T' to intArrayOf(0x1F, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04),
        'U' to intArrayOf(0x11, 0x11, 0x11, 0x11, 0x11, 0x11, 0x0E),
        'V' to intArrayOf(0x11, 0x11, 0x11, 0x11, 0x11, 0x0A, 0x04),
        'W' to intArrayOf(0x11, 0x11, 0x11, 0x15, 0x15, 0x1B, 0x11),
        'X' to intArrayOf(0x11, 0x11, 0x0A, 0x04, 0x0A, 0x11, 0x11),
        'Y' to intArrayOf(0x11, 0x11, 0x0A, 0x04, 0x04, 0x04, 0x04),
        'Z' to intArrayOf(0x1F, 0x01, 0x02, 0x04, 0x08, 0x10, 0x1F),
        '0' to intArrayOf(0x0E, 0x11, 0x13, 0x15, 0x19, 0x11, 0x0E),
        '1' to intArrayOf(0x04, 0x0C, 0x04, 0x04, 0x04, 0x04, 0x0E),
        '2' to intArrayOf(0x0E, 0x11, 0x01, 0x06, 0x08, 0x10, 0x1F),
        '3' to intArrayOf(0x1E, 0x01, 0x01, 0x0E, 0x01, 0x01, 0x1E),
        '4' to intArrayOf(0x02, 0x06, 0x0A, 0x12, 0x1F, 0x02, 0x02),
        '5' to intArrayOf(0x1F, 0x10, 0x1E, 0x01, 0x01, 0x11, 0x0E),
        '6' to intArrayOf(0x06, 0x08, 0x10, 0x1E, 0x11, 0x11, 0x0E),
        '7' to intArrayOf(0x1F, 0x01, 0x02, 0x04, 0x08, 0x08, 0x08),
        '8' to intArrayOf(0x0E, 0x11, 0x11, 0x0E, 0x11, 0x11, 0x0E),
        '9' to intArrayOf(0x0E, 0x11, 0x11, 0x0F, 0x01, 0x02, 0x0C),
        ' ' to intArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00),
        '.' to intArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x0C, 0x0C),
        ',' to intArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x04, 0x08),
        '!' to intArrayOf(0x04, 0x04, 0x04, 0x04, 0x04, 0x00, 0x04),
        '?' to intArrayOf(0x0E, 0x11, 0x01, 0x02, 0x04, 0x00, 0x04),
        '-' to intArrayOf(0x00, 0x00, 0x00, 0x1F, 0x00, 0x00, 0x00),
        '+' to intArrayOf(0x00, 0x04, 0x04, 0x1F, 0x04, 0x04, 0x00),
        ':' to intArrayOf(0x00, 0x0C, 0x0C, 0x00, 0x0C, 0x0C, 0x00),
        '\'' to intArrayOf(0x04, 0x04, 0x08, 0x00, 0x00, 0x00, 0x00),
        '/' to intArrayOf(0x01, 0x02, 0x02, 0x04, 0x08, 0x08, 0x10),
        '(' to intArrayOf(0x02, 0x04, 0x08, 0x08, 0x08, 0x04, 0x02),
        ')' to intArrayOf(0x08, 0x04, 0x02, 0x02, 0x02, 0x04, 0x08),
        '&' to intArrayOf(0x0C, 0x12, 0x14, 0x08, 0x15, 0x12, 0x0D)
    )

    private fun scaleFor(fontSizePx: Int): Int = (fontSizePx / 8).coerceIn(1, 3)

    override fun measureTextWidth(text: String, font: StudioFontOption, fontSizePx: Int): Int {
        val scale = scaleFor(fontSizePx)
        return (text.length * 6 * scale).coerceAtLeast(1)
    }

    override fun lineHeight(font: StudioFontOption, fontSizePx: Int): Int {
        val scale = scaleFor(fontSizePx)
        return 9 * scale
    }

    override fun rasterize(text: String, font: StudioFontOption, fontSizePx: Int): TextMask {
        if (text.isEmpty()) return TextMask(1, 1, BooleanArray(1))
        val scale = scaleFor(fontSizePx)
        val w = (text.length * 6 * scale).coerceIn(1, CdgConstants.SCREEN_WIDTH)
        val h = (8 * scale).coerceIn(1, CdgConstants.SCREEN_HEIGHT)
        val mask = BooleanArray(w * h)
        text.uppercase().forEachIndexed { idx, ch ->
            val rows = glyphs[ch] ?: glyphs[' ']!!
            val baseX = idx * 6 * scale
            for (ry in 0 until 7) {
                val bits = rows[ry]
                for (rx in 0 until 5) {
                    if (((bits ushr (4 - rx)) and 1) == 1) {
                        for (sy in 0 until scale) {
                            for (sx in 0 until scale) {
                                val px = baseX + rx * scale + sx
                                val py = ry * scale + sy
                                if (px < w && py < h) {
                                    mask[py * w + px] = true
                                }
                            }
                        }
                    }
                }
            }
        }
        return TextMask(w, h, mask)
    }
}
