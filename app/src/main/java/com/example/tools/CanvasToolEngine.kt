package com.example.tools

import com.example.cdg.CdgConstants
import com.example.project.PixelTextRasterizer
import com.example.project.StudioFontOption
import kotlin.math.abs
import kotlin.math.roundToInt

enum class CanvasDrawTool(val label: String) {
    PENCIL("Pencil"),
    LINE("Line"),
    RECT_OUTLINE("Rect"),
    RECT_FILL("Fill Rect"),
    OVAL_OUTLINE("Oval"),
    OVAL_FILL("Fill Oval"),
    FLOOD_FILL("Fill"),
    TEXT("Text")
}

object CanvasToolEngine {

    fun setPixel(buffer: ByteArray, x: Int, y: Int, colorIndex: Int, brushSize: Int = 1) {
        val half = brushSize / 2
        val c = (colorIndex and 0x0F).toByte()
        for (dy in -half..half) {
            val py = y + dy
            if (py !in 0 until CdgConstants.SCREEN_HEIGHT) continue
            val rowOff = py * CdgConstants.SCREEN_WIDTH
            for (dx in -half..half) {
                val px = x + dx
                if (px in 0 until CdgConstants.SCREEN_WIDTH) {
                    buffer[rowOff + px] = c
                }
            }
        }
    }

    fun drawLine(buffer: ByteArray, x0: Int, y0: Int, x1: Int, y1: Int, colorIndex: Int, brushSize: Int = 1) {
        var cx = x0
        var cy = y0
        val dx = abs(x1 - x0)
        val sx = if (x0 < x1) 1 else -1
        val dy = -abs(y1 - y0)
        val sy = if (y0 < y1) 1 else -1
        var err = dx + dy
        while (true) {
            setPixel(buffer, cx, cy, colorIndex, brushSize)
            if (cx == x1 && cy == y1) break
            val e2 = 2 * err
            if (e2 >= dy) {
                err += dy
                cx += sx
            }
            if (e2 <= dx) {
                err += dx
                cy += sy
            }
        }
    }

    fun drawRect(
        buffer: ByteArray,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        colorIndex: Int,
        filled: Boolean,
        brushSize: Int = 1
    ) {
        val left = minOf(x0, x1).coerceIn(0, CdgConstants.SCREEN_WIDTH - 1)
        val right = maxOf(x0, x1).coerceIn(0, CdgConstants.SCREEN_WIDTH - 1)
        val top = minOf(y0, y1).coerceIn(0, CdgConstants.SCREEN_HEIGHT - 1)
        val bottom = maxOf(y0, y1).coerceIn(0, CdgConstants.SCREEN_HEIGHT - 1)
        val c = (colorIndex and 0x0F).toByte()

        if (filled) {
            for (y in top..bottom) {
                val off = y * CdgConstants.SCREEN_WIDTH
                buffer.fill(c, off + left, off + right + 1)
            }
        } else {
            drawLine(buffer, left, top, right, top, colorIndex, brushSize)
            drawLine(buffer, left, bottom, right, bottom, colorIndex, brushSize)
            drawLine(buffer, left, top, left, bottom, colorIndex, brushSize)
            drawLine(buffer, right, top, right, bottom, colorIndex, brushSize)
        }
    }

    fun drawOval(
        buffer: ByteArray,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        colorIndex: Int,
        filled: Boolean,
        brushSize: Int = 1
    ) {
        val left = minOf(x0, x1)
        val right = maxOf(x0, x1)
        val top = minOf(y0, y1)
        val bottom = maxOf(y0, y1)
        val rx = ((right - left) / 2f).coerceAtLeast(1f)
        val ry = ((bottom - top) / 2f).coerceAtLeast(1f)
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f

        for (y in top.coerceIn(0, CdgConstants.SCREEN_HEIGHT - 1)..bottom.coerceIn(0, CdgConstants.SCREEN_HEIGHT - 1)) {
            for (x in left.coerceIn(0, CdgConstants.SCREEN_WIDTH - 1)..right.coerceIn(0, CdgConstants.SCREEN_WIDTH - 1)) {
                val nx = (x - cx) / rx
                val ny = (y - cy) / ry
                val d = nx * nx + ny * ny
                if (filled) {
                    if (d <= 1.0f) setPixel(buffer, x, y, colorIndex, 1)
                } else {
                    val inner = ((abs(x - cx) - 1f).coerceAtLeast(0f) / rx).let { ix ->
                        val iy = (abs(y - cy) - 1f).coerceAtLeast(0f) / ry
                        ix * ix + iy * iy
                    }
                    if (d <= 1.05f && inner >= 0.85f) {
                        setPixel(buffer, x, y, colorIndex, brushSize)
                    }
                }
            }
        }
    }

    fun floodFill(buffer: ByteArray, startX: Int, startY: Int, fillColor: Int) {
        if (startX !in 0 until CdgConstants.SCREEN_WIDTH || startY !in 0 until CdgConstants.SCREEN_HEIGHT) return
        val target = buffer[startY * CdgConstants.SCREEN_WIDTH + startX].toInt() and 0x0F
        val replacement = fillColor and 0x0F
        if (target == replacement) return

        val queue = IntArray(CdgConstants.PIXEL_COUNT)
        var head = 0
        var tail = 0
        val startIdx = startY * CdgConstants.SCREEN_WIDTH + startX
        buffer[startIdx] = replacement.toByte()
        queue[tail++] = startIdx

        while (head < tail) {
            val idx = queue[head++]
            val x = idx % CdgConstants.SCREEN_WIDTH
            val y = idx / CdgConstants.SCREEN_WIDTH
            if (x > 0) {
                val n = idx - 1
                if ((buffer[n].toInt() and 0x0F) == target) {
                    buffer[n] = replacement.toByte()
                    queue[tail++] = n
                }
            }
            if (x + 1 < CdgConstants.SCREEN_WIDTH) {
                val n = idx + 1
                if ((buffer[n].toInt() and 0x0F) == target) {
                    buffer[n] = replacement.toByte()
                    queue[tail++] = n
                }
            }
            if (y > 0) {
                val n = idx - CdgConstants.SCREEN_WIDTH
                if ((buffer[n].toInt() and 0x0F) == target) {
                    buffer[n] = replacement.toByte()
                    queue[tail++] = n
                }
            }
            if (y + 1 < CdgConstants.SCREEN_HEIGHT) {
                val n = idx + CdgConstants.SCREEN_WIDTH
                if ((buffer[n].toInt() and 0x0F) == target) {
                    buffer[n] = replacement.toByte()
                    queue[tail++] = n
                }
            }
        }
    }

    fun stampText(
        buffer: ByteArray,
        text: String,
        x: Int,
        y: Int,
        colorIndex: Int,
        font: StudioFontOption,
        fontSizePx: Int,
        rasterizer: PixelTextRasterizer,
        outlineColorIndex: Int? = null,
        outlineThicknessPx: Int = 1,
        shadowColorIndex: Int? = null,
        shadowOffsetX: Int = 2,
        shadowOffsetY: Int = 2
    ) {
        val mask = rasterizer.rasterize(text, font, fontSizePx)

        // Pass 1: Optional drop shadow
        if (shadowColorIndex != null) {
            val sc = (shadowColorIndex and 0x0F).toByte()
            val sx = shadowOffsetX.coerceIn(1, 4)
            val sy = shadowOffsetY.coerceIn(1, 4)
            val steps = maxOf(sx, sy)
            for (my in 0 until mask.height) {
                for (mx in 0 until mask.width) {
                    if (!mask.pixels[my * mask.width + mx]) continue
                    for (st in 1..steps) {
                        val px = x + mx + ((sx * st) + steps - 1) / steps
                        val py = y + my + ((sy * st) + steps - 1) / steps
                        if (px in 0 until CdgConstants.SCREEN_WIDTH && py in 0 until CdgConstants.SCREEN_HEIGHT) {
                            buffer[py * CdgConstants.SCREEN_WIDTH + px] = sc
                        }
                    }
                }
            }
        }

        // Pass 2: Optional outline
        if (outlineColorIndex != null) {
            val oc = (outlineColorIndex and 0x0F).toByte()
            val r = outlineThicknessPx.coerceIn(1, 2)
            for (my in 0 until mask.height) {
                for (mx in 0 until mask.width) {
                    if (!mask.pixels[my * mask.width + mx]) continue
                    for (oy in -r..r) {
                        for (ox in -r..r) {
                            if (ox == 0 && oy == 0) continue
                            if (r == 2 && abs(ox) == 2 && abs(oy) == 2) continue
                            val px = x + mx + ox
                            val py = y + my + oy
                            if (px in 0 until CdgConstants.SCREEN_WIDTH && py in 0 until CdgConstants.SCREEN_HEIGHT) {
                                buffer[py * CdgConstants.SCREEN_WIDTH + px] = oc
                            }
                        }
                    }
                }
            }
        }

        // Pass 3: Foreground glyph
        val c = (colorIndex and 0x0F).toByte()
        for (my in 0 until mask.height) {
            val py = y + my
            if (py !in 0 until CdgConstants.SCREEN_HEIGHT) continue
            val rowOff = py * CdgConstants.SCREEN_WIDTH
            for (mx in 0 until mask.width) {
                if (mask.pixels[my * mask.width + mx]) {
                    val px = x + mx
                    if (px in 0 until CdgConstants.SCREEN_WIDTH) {
                        buffer[rowOff + px] = c
                    }
                }
            }
        }
    }

    fun fillSafeArea(buffer: ByteArray, colorIndex: Int) {
        val c = (colorIndex and 0x0F).toByte()
        for (y in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM) {
            val rowOff = y * CdgConstants.SCREEN_WIDTH
            buffer.fill(c, rowOff + CdgConstants.SAFE_LEFT, rowOff + CdgConstants.SAFE_RIGHT)
        }
    }

    fun drawRetroFrame(buffer: ByteArray, primaryColor: Int, accentColor: Int) {
        val left = CdgConstants.SAFE_LEFT + 4
        val right = CdgConstants.SAFE_RIGHT - 5
        val top = CdgConstants.SAFE_TOP + 4
        val bottom = CdgConstants.SAFE_BOTTOM - 5
        drawRect(buffer, left, top, right, bottom, primaryColor, filled = false, brushSize = 2)
        drawRect(buffer, left + 5, top + 5, right - 5, bottom - 5, accentColor, filled = false, brushSize = 1)
        // Retro corner diamond accents
        drawRect(buffer, left - 1, top - 1, left + 7, top + 7, accentColor, filled = true)
        drawRect(buffer, right - 7, top - 1, right + 1, top + 7, accentColor, filled = true)
        drawRect(buffer, left - 1, bottom - 7, left + 7, bottom + 1, accentColor, filled = true)
        drawRect(buffer, right - 7, bottom - 7, right + 1, bottom + 1, accentColor, filled = true)
    }

    fun flipHorizontal(buffer: ByteArray) {
        val left = CdgConstants.SAFE_LEFT
        val right = CdgConstants.SAFE_RIGHT - 1
        val mid = (right - left + 1) / 2
        for (y in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM) {
            val rowOff = y * CdgConstants.SCREEN_WIDTH
            for (dx in 0 until mid) {
                val i1 = rowOff + left + dx
                val i2 = rowOff + right - dx
                val tmp = buffer[i1]
                buffer[i1] = buffer[i2]
                buffer[i2] = tmp
            }
        }
    }

    fun flipVertical(buffer: ByteArray) {
        val top = CdgConstants.SAFE_TOP
        val bottom = CdgConstants.SAFE_BOTTOM - 1
        val mid = (bottom - top + 1) / 2
        for (dy in 0 until mid) {
            val row1 = (top + dy) * CdgConstants.SCREEN_WIDTH
            val row2 = (bottom - dy) * CdgConstants.SCREEN_WIDTH
            for (x in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT) {
                val tmp = buffer[row1 + x]
                buffer[row1 + x] = buffer[row2 + x]
                buffer[row2 + x] = tmp
            }
        }
    }

    fun invertColors(buffer: ByteArray) {
        for (y in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM) {
            val rowOff = y * CdgConstants.SCREEN_WIDTH
            for (x in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT) {
                val idx = rowOff + x
                val cur = buffer[idx].toInt() and 0x0F
                buffer[idx] = (15 - cur).toByte()
            }
        }
    }
}
