package com.example.cdg

/**
 * Exact CD+G subcode decoder maintaining 300x216 indexed pixel VRAM,
 * 16-entry 12-bit palette, border color, transparency, and scroll offsets.
 */
class CdgDecoder {
    val pixels = ByteArray(CdgConstants.PIXEL_COUNT)
    val paletteColors = Array(16) { CdgColor.BLACK }
    val paletteArgb = IntArray(16) { CdgColor.BLACK.toArgb() }
    var borderColorIndex: Int = 0
        private set
    var transparentColorIndex: Int = -1
        private set
    var hOffset: Int = 0
        private set
    var vOffset: Int = 0
        private set
    var packetsProcessed: Int = 0
        private set

    fun reset() {
        pixels.fill(0)
        for (i in 0 until 16) {
            paletteColors[i] = CdgColor.BLACK
            paletteArgb[i] = CdgColor.BLACK.toArgb()
        }
        borderColorIndex = 0
        transparentColorIndex = -1
        hOffset = 0
        vOffset = 0
        packetsProcessed = 0
    }

    fun snapshot(): CdgDecoderSnapshot = CdgDecoderSnapshot(
        pixels = pixels.copyOf(),
        paletteColors = paletteColors.copyOf(),
        borderColorIndex = borderColorIndex,
        transparentColorIndex = transparentColorIndex,
        hOffset = hOffset,
        vOffset = vOffset,
        packetsProcessed = packetsProcessed
    )

    fun restore(snapshot: CdgDecoderSnapshot) {
        snapshot.pixels.copyInto(pixels)
        for (i in 0 until 16) {
            paletteColors[i] = snapshot.paletteColors[i]
            paletteArgb[i] = snapshot.paletteColors[i].toArgb()
        }
        borderColorIndex = snapshot.borderColorIndex
        transparentColorIndex = snapshot.transparentColorIndex
        hOffset = snapshot.hOffset
        vOffset = snapshot.vOffset
        packetsProcessed = snapshot.packetsProcessed
    }

    fun processPacket(packet: CdgPacket) {
        packetsProcessed++
        if (!packet.isGraphicsPacket) return

        when (packet.instruction) {
            CdgConstants.INSTR_MEMORY_PRESET -> {
                val color = packet.dataByte(0) and 0x0F
                val repeat = packet.dataByte(1) and 0x0F
                if (repeat == 0) {
                    pixels.fill(color.toByte())
                    borderColorIndex = color
                    hOffset = 0
                    vOffset = 0
                }
            }

            CdgConstants.INSTR_BORDER_PRESET -> {
                val color = packet.dataByte(0) and 0x0F
                borderColorIndex = color
                val cByte = color.toByte()
                // Top and bottom border rows (12 px each)
                for (y in 0 until CdgConstants.SAFE_TOP) {
                    val rowStart = y * CdgConstants.SCREEN_WIDTH
                    pixels.fill(cByte, rowStart, rowStart + CdgConstants.SCREEN_WIDTH)
                }
                for (y in CdgConstants.SAFE_BOTTOM until CdgConstants.SCREEN_HEIGHT) {
                    val rowStart = y * CdgConstants.SCREEN_WIDTH
                    pixels.fill(cByte, rowStart, rowStart + CdgConstants.SCREEN_WIDTH)
                }
                // Left and right border columns (6 px each)
                for (y in CdgConstants.SAFE_TOP until CdgConstants.SAFE_BOTTOM) {
                    val rowStart = y * CdgConstants.SCREEN_WIDTH
                    pixels.fill(cByte, rowStart, rowStart + CdgConstants.SAFE_LEFT)
                    pixels.fill(cByte, rowStart + CdgConstants.SAFE_RIGHT, rowStart + CdgConstants.SCREEN_WIDTH)
                }
            }

            CdgConstants.INSTR_TILE_BLOCK, CdgConstants.INSTR_TILE_BLOCK_XOR -> {
                val isXor = packet.instruction == CdgConstants.INSTR_TILE_BLOCK_XOR
                val color0 = packet.dataByte(0) and 0x0F
                val color1 = packet.dataByte(1) and 0x0F
                val row = packet.dataByte(2) and 0x1F
                val col = packet.dataByte(3) and 0x3F
                if (row >= CdgConstants.TILES_Y || col >= CdgConstants.TILES_X) return

                val baseX = col * CdgConstants.TILE_WIDTH
                val baseY = row * CdgConstants.TILE_HEIGHT
                for (dy in 0 until CdgConstants.TILE_HEIGHT) {
                    val rowBits = packet.dataByte(4 + dy) and 0x3F
                    val py = baseY + dy
                    val rowOffset = py * CdgConstants.SCREEN_WIDTH + baseX
                    for (dx in 0 until CdgConstants.TILE_WIDTH) {
                        val bit = (rowBits ushr (5 - dx)) and 0x01
                        val selected = if (bit == 0) color0 else color1
                        val idx = rowOffset + dx
                        if (isXor) {
                            pixels[idx] = ((pixels[idx].toInt() and 0x0F) xor selected).toByte()
                        } else {
                            pixels[idx] = selected.toByte()
                        }
                    }
                }
            }

            CdgConstants.INSTR_SCROLL_PRESET -> applyScroll(packet, copy = false)
            CdgConstants.INSTR_SCROLL_COPY -> applyScroll(packet, copy = true)

            CdgConstants.INSTR_DEFINE_TRANSPARENT -> {
                transparentColorIndex = packet.dataByte(0) and 0x0F
            }

            CdgConstants.INSTR_LOAD_COLORS_LOW -> loadColors(packet, startIndex = 0)
            CdgConstants.INSTR_LOAD_COLORS_HIGH -> loadColors(packet, startIndex = 8)
        }
    }

    private fun loadColors(packet: CdgPacket, startIndex: Int) {
        for (i in 0 until 8) {
            val byteA = packet.byteAt(4 + i * 2)
            val byteB = packet.byteAt(4 + i * 2 + 1)
            val color = CdgColor.fromCdgBytes(byteA, byteB)
            paletteColors[startIndex + i] = color
            paletteArgb[startIndex + i] = color.toArgb()
        }
    }

    private fun applyScroll(packet: CdgPacket, copy: Boolean) {
        val fillColor = (packet.dataByte(0) and 0x0F).toByte()
        val hByte = packet.dataByte(1) and 0x3F
        val vByte = packet.dataByte(2) and 0x3F

        val hCmd = (hByte ushr 4) and 0x03
        val hOff = (hByte and 0x07).coerceAtMost(5)
        val vCmd = (vByte ushr 4) and 0x03
        val vOff = (vByte and 0x0F).coerceAtMost(11)

        hOffset = hOff
        vOffset = vOff

        val w = CdgConstants.SCREEN_WIDTH
        val h = CdgConstants.SCREEN_HEIGHT
        val tw = CdgConstants.TILE_WIDTH
        val th = CdgConstants.TILE_HEIGHT

        if (hCmd == 1 || hCmd == 2) {
            val temp = pixels.copyOf()
            for (y in 0 until h) {
                val rowOff = y * w
                for (x in 0 until w) {
                    pixels[rowOff + x] = when (hCmd) {
                        1 -> { // Right by 6px
                            val srcX = x - tw
                            if (srcX >= 0) temp[rowOff + srcX]
                            else if (copy) temp[rowOff + (x + w - tw)]
                            else fillColor
                        }
                        else -> { // Left by 6px
                            val srcX = x + tw
                            if (srcX < w) temp[rowOff + srcX]
                            else if (copy) temp[rowOff + (x - w + tw)]
                            else fillColor
                        }
                    }
                }
            }
        }

        if (vCmd == 1 || vCmd == 2) {
            val temp = pixels.copyOf()
            for (y in 0 until h) {
                val dstOff = y * w
                when (vCmd) {
                    1 -> { // Down by 12px
                        val srcY = y - th
                        if (srcY >= 0) {
                            temp.copyInto(pixels, dstOff, srcY * w, srcY * w + w)
                        } else if (copy) {
                            val wrapY = y + h - th
                            temp.copyInto(pixels, dstOff, wrapY * w, wrapY * w + w)
                        } else {
                            pixels.fill(fillColor, dstOff, dstOff + w)
                        }
                    }
                    else -> { // Up by 12px
                        val srcY = y + th
                        if (srcY < h) {
                            temp.copyInto(pixels, dstOff, srcY * w, srcY * w + w)
                        } else if (copy) {
                            val wrapY = y - h + th
                            temp.copyInto(pixels, dstOff, wrapY * w, wrapY * w + w)
                        } else {
                            pixels.fill(fillColor, dstOff, dstOff + w)
                        }
                    }
                }
            }
        }
    }

    /**
     * Render current 300x216 indexed VRAM into an ARGB IntArray (must have length >= 64,800).
     */
    fun renderArgb(out: IntArray, applyTransparency: Boolean = false) {
        val w = CdgConstants.SCREEN_WIDTH
        val h = CdgConstants.SCREEN_HEIGHT
        val hOff = hOffset
        val vOff = vOffset
        val trans = if (applyTransparency) transparentColorIndex else -1
        val px = pixels
        val pal = paletteArgb

        if (hOff == 0 && vOff == 0) {
            if (trans < 0) {
                for (i in 0 until CdgConstants.PIXEL_COUNT) {
                    out[i] = pal[px[i].toInt() and 0x0F]
                }
            } else {
                for (i in 0 until CdgConstants.PIXEL_COUNT) {
                    val colorIdx = px[i].toInt() and 0x0F
                    out[i] = if (colorIdx == trans) 0x00000000 else pal[colorIdx]
                }
            }
        } else {
            val borderIdx = borderColorIndex and 0x0F
            val borderArgb = if (borderIdx == trans) 0x00000000 else pal[borderIdx]
            for (y in 0 until h) {
                val dstRow = y * w
                if (y < CdgConstants.SAFE_TOP || y >= CdgConstants.SAFE_BOTTOM) {
                    out.fill(borderArgb, dstRow, dstRow + w)
                    continue
                }
                val srcY = (y + vOff) % h
                val srcRow = srcY * w
                out.fill(borderArgb, dstRow, dstRow + CdgConstants.SAFE_LEFT)
                for (x in CdgConstants.SAFE_LEFT until CdgConstants.SAFE_RIGHT) {
                    val srcX = (x + hOff) % w
                    val colorIdx = px[srcRow + srcX].toInt() and 0x0F
                    out[dstRow + x] = if (colorIdx == trans) 0x00000000 else pal[colorIdx]
                }
                out.fill(borderArgb, dstRow + CdgConstants.SAFE_RIGHT, dstRow + w)
            }
        }
    }
}

class CdgDecoderSnapshot(
    val pixels: ByteArray,
    val paletteColors: Array<CdgColor>,
    val borderColorIndex: Int,
    val transparentColorIndex: Int,
    val hOffset: Int,
    val vOffset: Int,
    val packetsProcessed: Int
)

/**
 * Snapshot cache for instant timeline scrubbing across large CD+G streams.
 * Caches decoder state every [intervalPackets] packets.
 */
class CdgSnapshotCache(
    private val intervalPackets: Int = 150
) {
    private var cachedPackets: List<CdgPacket> = emptyList()
    private val snapshots = ArrayList<CdgDecoderSnapshot>()
    private val decoder = CdgDecoder()
    private var lastRenderedPacket: Int = -1

    fun setStream(packets: List<CdgPacket>) {
        cachedPackets = packets
        snapshots.clear()
        decoder.reset()
        lastRenderedPacket = -1
        if (packets.isEmpty()) return

        snapshots.add(decoder.snapshot()) // index 0 (before packet 0)
        for (i in packets.indices) {
            decoder.processPacket(packets[i])
            if ((i + 1) % intervalPackets == 0) {
                snapshots.add(decoder.snapshot())
            }
        }
        decoder.restore(snapshots[0])
        lastRenderedPacket = 0
    }

    /**
     * Renders state right after [packetCount] packets (0..cachedPackets.size) into [outArgb].
     * Uses O(delta) incremental stepping during sequential playback and high-speed scanning.
     */
    fun renderAtPacket(packetCount: Int, outArgb: IntArray, applyTransparency: Boolean = false): CdgDecoder {
        val target = packetCount.coerceIn(0, cachedPackets.size)
        if (snapshots.isEmpty()) {
            decoder.reset()
            lastRenderedPacket = 0
            decoder.renderArgb(outArgb, applyTransparency)
            return decoder
        }

        val current = lastRenderedPacket
        if (current in 0..target && (target - current) <= intervalPackets) {
            for (i in current until target) {
                decoder.processPacket(cachedPackets[i])
            }
        } else {
            val snapIdx = (target / intervalPackets).coerceIn(0, snapshots.lastIndex)
            decoder.restore(snapshots[snapIdx])
            val start = snapIdx * intervalPackets
            for (i in start until target) {
                decoder.processPacket(cachedPackets[i])
            }
        }
        lastRenderedPacket = target
        decoder.renderArgb(outArgb, applyTransparency)
        return decoder
    }

    fun renderAtTimeMs(timeMs: Long, outArgb: IntArray, applyTransparency: Boolean = false): CdgDecoder {
        val packetCount = ((timeMs.coerceAtLeast(0L) * CdgConstants.PACKETS_PER_SECOND) / 1000L).toInt()
        return renderAtPacket(packetCount, outArgb, applyTransparency)
    }

    companion object {
        fun build(packets: List<CdgPacket>, intervalPackets: Int = 150): CdgSnapshotCache {
            return CdgSnapshotCache(intervalPackets).apply { setStream(packets) }
        }
    }
}
