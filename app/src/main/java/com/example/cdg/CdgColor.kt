package com.example.cdg

import kotlin.math.roundToInt

/**
 * 12-bit CD+G palette color (4 bits each for R, G, B).
 */
data class CdgColor(
    val r4: Int,
    val g4: Int,
    val b4: Int
) {
    init {
        require(r4 in 0..15) { "r4 out of range: $r4" }
        require(g4 in 0..15) { "g4 out of range: $g4" }
        require(b4 in 0..15) { "b4 out of range: $b4" }
    }

    val r8: Int get() = r4 * 17
    val g8: Int get() = g4 * 17
    val b8: Int get() = b4 * 17

    fun toArgb(alpha: Int = 0xFF): Int =
        ((alpha and 0xFF) shl 24) or (r8 shl 16) or (g8 shl 8) or b8

    /**
     * Encode as CD+G byte pair:
     * byteA & 0x3F = rrrrgg
     * byteB & 0x3F = ggbbbb
     */
    fun toCdgBytes(): Pair<Byte, Byte> {
        val byteA = (((r4 and 0x0F) shl 2) or ((g4 ushr 2) and 0x03)) and 0x3F
        val byteB = (((g4 and 0x03) shl 4) or (b4 and 0x0F)) and 0x3F
        return byteA.toByte() to byteB.toByte()
    }

    fun toHexRgb(): String = "#%02X%02X%02X".format(r8, g8, b8)

    companion object {
        val BLACK = CdgColor(0, 0, 0)
        val WHITE = CdgColor(15, 15, 15)

        fun fromCdgBytes(byteA: Byte, byteB: Byte): CdgColor {
            val a = byteA.toInt() and 0x3F
            val b = byteB.toInt() and 0x3F
            val r4 = (a ushr 2) and 0x0F
            val g4 = ((a and 0x03) shl 2) or ((b ushr 4) and 0x03)
            val b4 = b and 0x0F
            return CdgColor(r4, g4, b4)
        }

        fun fromArgb(argb: Int): CdgColor {
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            return CdgColor(
                r4 = (r / 17.0).roundToInt().coerceIn(0, 15),
                g4 = (g / 17.0).roundToInt().coerceIn(0, 15),
                b4 = (b / 17.0).roundToInt().coerceIn(0, 15)
            )
        }

        fun defaultStudioPalette(): List<CdgColor> = listOf(
            CdgColor(0, 0, 0),    // 0: Black screen background
            CdgColor(15, 15, 15), // 1: Crisp white unsung
            CdgColor(0, 14, 15),  // 2: Neon cyan sung
            CdgColor(15, 11, 0),  // 3: Warm amber highlight / duet accent
            CdgColor(15, 4, 9),   // 4: Duet magenta
            CdgColor(0, 0, 0),    // 5: Pure black text outline & drop shadow
            CdgColor(0, 9, 12),   // 6: Male unsung cyan-tint
            CdgColor(0, 15, 7),   // 7: Male sung emerald
            CdgColor(15, 9, 12),  // 8: Female unsung rose
            CdgColor(15, 2, 7),   // 9: Female sung hot pink
            CdgColor(13, 13, 15), // 10: Duet unsung ice
            CdgColor(15, 13, 2),  // 11: Duet sung gold
            CdgColor(3, 4, 6),    // 12: Slate border
            CdgColor(8, 2, 12),   // 13: Retro violet
            CdgColor(14, 4, 2),   // 14: Crimson warning
            CdgColor(5, 12, 4)    // 15: Retro green
        )
    }
}
