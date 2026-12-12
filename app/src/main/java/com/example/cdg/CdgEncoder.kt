package com.example.cdg

/**
 * Smart CD+G encoder:
 * - Palette diffing (skips unchanged banks)
 * - Frame diffing to emit the minimum number of Tile Block / Tile Block XOR packets
 * - Smooth karaoke wipe XOR tile encoding (color0=0, color1=unsung^sung)
 */
object CdgEncoder {

    fun encodePalette(
        newColors: List<CdgColor>,
        prevColors: List<CdgColor>? = null
    ): List<CdgPacket> {
        require(newColors.size == 16)
        val packets = mutableListOf<CdgPacket>()
        val lowChanged = prevColors == null || (0 until 8).any { newColors[it] != prevColors[it] }
        val highChanged = prevColors == null || (8 until 16).any { newColors[it] != prevColors[it] }
        if (lowChanged) {
            packets.add(CdgPacket.loadColors(highBank = false, colors = newColors.subList(0, 8)))
        }
        if (highChanged) {
            packets.add(CdgPacket.loadColors(highBank = true, colors = newColors.subList(8, 16)))
        }
        return packets
    }

    fun encodeScreenClear(colorIndex: Int, borderColorIndex: Int = colorIndex, repeatCount: Int = 2): List<CdgPacket> {
        val out = mutableListOf<CdgPacket>()
        for (r in 0 until repeatCount.coerceIn(1, 16)) {
            out.add(CdgPacket.memoryPreset(colorIndex, r))
        }
        if (borderColorIndex != colorIndex) {
            out.add(CdgPacket.borderPreset(borderColorIndex))
        }
        return out
    }

    /**
     * Encodes differences between [prevPixels] and [nextPixels] (both 300x216 indexed 0..15)
     * using the fewest Tile Block / Tile Block XOR packets per tile.
     */
    fun encodeFrameDiff(
        prevPixels: ByteArray,
        nextPixels: ByteArray,
        includeBorder: Boolean = false
    ): List<CdgPacket> {
        require(prevPixels.size == CdgConstants.PIXEL_COUNT)
        require(nextPixels.size == CdgConstants.PIXEL_COUNT)

        val packets = mutableListOf<CdgPacket>()
        val rowRange = if (includeBorder) 0 until CdgConstants.TILES_Y else 1 until (CdgConstants.TILES_Y - 1)
        val colRange = if (includeBorder) 0 until CdgConstants.TILES_X else 1 until (CdgConstants.TILES_X - 1)

        val prevTile = IntArray(72)
        val nextTile = IntArray(72)

        for (row in rowRange) {
            for (col in colRange) {
                var same = true
                val baseX = col * CdgConstants.TILE_WIDTH
                val baseY = row * CdgConstants.TILE_HEIGHT
                var k = 0
                for (dy in 0 until CdgConstants.TILE_HEIGHT) {
                    val off = (baseY + dy) * CdgConstants.SCREEN_WIDTH + baseX
                    for (dx in 0 until CdgConstants.TILE_WIDTH) {
                        val p = prevPixels[off + dx].toInt() and 0x0F
                        val n = nextPixels[off + dx].toInt() and 0x0F
                        prevTile[k] = p
                        nextTile[k] = n
                        if (p != n) same = false
                        k++
                    }
                }
                if (!same) {
                    packets.addAll(encodeOptimalTileDiff(row, col, prevTile, nextTile))
                }
            }
        }
        return packets
    }

    /**
     * Computes optimal packet sequence for a single 6x12 tile transitioning from [prevTile] to [nextTile].
     * Compares:
     * 1) Incremental XOR strategy (updating only differing pixels via XOR layers)
     * 2) Full Tile Block + XOR correction passes (starting from top 2 most frequent colors in [nextTile])
     * Returns whichever produces fewer packets.
     */
    internal fun encodeOptimalTileDiff(
        row: Int,
        col: Int,
        prevTile: IntArray,
        nextTile: IntArray
    ): List<CdgPacket> {
        // Strategy A: Direct XOR layers from prevTile
        val xorPackets = encodeViaXorOnly(row, col, prevTile, nextTile)

        // Strategy B: Base TileBlock (2 most frequent colors) + XOR passes for any remaining colors
        val copyPackets = encodeViaCopyPlusXor(row, col, nextTile)

        return if (xorPackets != null && xorPackets.size <= copyPackets.size) {
            xorPackets
        } else {
            copyPackets
        }
    }

    private fun encodeViaXorOnly(
        row: Int,
        col: Int,
        prevTile: IntArray,
        nextTile: IntArray
    ): List<CdgPacket>? {
        val current = prevTile.copyOf()
        val packets = mutableListOf<CdgPacket>()

        // Fast check: collect distinct non-zero XOR masks needed
        while (true) {
            val diffMasks = IntArray(16)
            var totalDiff = 0
            for (i in 0 until 72) {
                val m = current[i] xor nextTile[i]
                if (m != 0) {
                    diffMasks[m]++
                    totalDiff++
                }
            }
            if (totalDiff == 0) return packets

            // Find the single XOR mask that resolves the most pixels without corrupting already-correct pixels
            // Actually XOR(0, m) only changes pixels where bit == 1! So we can cleanly pick any single mask `m`
            // and set bit=1 ONLY for pixels where (current[i] xor nextTile[i]) == m!
            var bestMask = 0
            var bestCount = 0
            for (m in 1 until 16) {
                if (diffMasks[m] > bestCount) {
                    bestCount = diffMasks[m]
                    bestMask = m
                }
            }
            if (bestMask == 0) return null

            val rows = IntArray(CdgConstants.TILE_HEIGHT)
            for (dy in 0 until CdgConstants.TILE_HEIGHT) {
                var bits = 0
                for (dx in 0 until CdgConstants.TILE_WIDTH) {
                    val idx = dy * CdgConstants.TILE_WIDTH + dx
                    if ((current[idx] xor nextTile[idx]) == bestMask) {
                        bits = bits or (1 shl (5 - dx))
                        current[idx] = current[idx] xor bestMask
                    }
                }
                rows[dy] = bits
            }
            packets.add(CdgPacket.tileBlock(color0 = 0, color1 = bestMask, row = row, col = col, pixelRows = rows, xor = true))
            if (packets.size > 15) return null
        }
    }

    private fun encodeViaCopyPlusXor(
        row: Int,
        col: Int,
        nextTile: IntArray
    ): List<CdgPacket> {
        val counts = IntArray(16)
        for (i in 0 until 72) counts[nextTile[i]]++

        val usedColors = (0 until 16).filter { counts[it] > 0 }.sortedByDescending { counts[it] }
        if (usedColors.isEmpty()) return emptyList()
        if (usedColors.size == 1) {
            val c0 = usedColors[0]
            return listOf(CdgPacket.tileBlock(c0, c0, row, col, IntArray(12)))
        }

        val c0 = usedColors[0]
        val c1 = usedColors[1]
        val current = IntArray(72)
        val baseRows = IntArray(CdgConstants.TILE_HEIGHT)
        for (dy in 0 until CdgConstants.TILE_HEIGHT) {
            var bits = 0
            for (dx in 0 until CdgConstants.TILE_WIDTH) {
                val idx = dy * CdgConstants.TILE_WIDTH + dx
                if (nextTile[idx] == c1) {
                    bits = bits or (1 shl (5 - dx))
                    current[idx] = c1
                } else {
                    current[idx] = c0
                }
            }
            baseRows[dy] = bits
        }

        val packets = mutableListOf<CdgPacket>()
        packets.add(CdgPacket.tileBlock(c0, c1, row, col, baseRows, xor = false))

        // Every remaining color currently holds c0 in `current`, so XOR with (c0 xor ck) converts it to ck!
        for (ci in 2 until usedColors.size) {
            val ck = usedColors[ci]
            val xorColor = c0 xor ck
            val xorRows = IntArray(CdgConstants.TILE_HEIGHT)
            for (dy in 0 until CdgConstants.TILE_HEIGHT) {
                var bits = 0
                for (dx in 0 until CdgConstants.TILE_WIDTH) {
                    val idx = dy * CdgConstants.TILE_WIDTH + dx
                    if (nextTile[idx] == ck) {
                        bits = bits or (1 shl (5 - dx))
                    }
                }
                xorRows[dy] = bits
            }
            packets.add(CdgPacket.tileBlock(0, xorColor, row, col, xorRows, xor = true))
        }
        return packets
    }

    /**
     * Smooth karaoke wipe using XOR tiles:
     * color0 = 0, color1 = unsungColor ^ sungColor.
     * Covers ONLY pixels in [newlyWipedMask] (300x216 boolean) so each step toggles newly sung pixels once.
     */
    fun encodeWipeStep(
        newlyWipedMask: BooleanArray,
        unsungColor: Int,
        sungColor: Int,
        minRow: Int = 1,
        maxRow: Int = CdgConstants.TILES_Y - 2,
        minCol: Int = 1,
        maxCol: Int = CdgConstants.TILES_X - 2
    ): List<CdgPacket> {
        val xorColor = (unsungColor and 0x0F) xor (sungColor and 0x0F)
        if (xorColor == 0) return emptyList()

        val packets = mutableListOf<CdgPacket>()
        for (row in minRow..maxRow) {
            val baseY = row * CdgConstants.TILE_HEIGHT
            for (col in minCol..maxCol) {
                val baseX = col * CdgConstants.TILE_WIDTH
                var anyBit = false
                val rows = IntArray(CdgConstants.TILE_HEIGHT)
                for (dy in 0 until CdgConstants.TILE_HEIGHT) {
                    val off = (baseY + dy) * CdgConstants.SCREEN_WIDTH + baseX
                    var bits = 0
                    for (dx in 0 until CdgConstants.TILE_WIDTH) {
                        if (newlyWipedMask[off + dx]) {
                            bits = bits or (1 shl (5 - dx))
                            anyBit = true
                        }
                    }
                    rows[dy] = bits
                }
                if (anyBit) {
                    packets.add(
                        CdgPacket.tileBlock(
                            color0 = 0,
                            color1 = xorColor,
                            row = row,
                            col = col,
                            pixelRows = rows,
                            xor = true
                        )
                    )
                }
            }
        }
        return packets
    }
}
