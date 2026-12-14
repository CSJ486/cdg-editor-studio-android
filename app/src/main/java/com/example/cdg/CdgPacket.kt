package com.example.cdg

/**
 * Immutable wrapper around an exact 24-byte CD+G subcode packet.
 * Preserves all parity bytes and unknown packet bytes verbatim.
 */
class CdgPacket private constructor(private val bytes: ByteArray) {

    val commandRaw: Int get() = bytes[0].toInt() and 0xFF
    val command: Int get() = bytes[0].toInt() and CdgConstants.CDG_MASK
    val instructionRaw: Int get() = bytes[1].toInt() and 0xFF
    val instruction: Int get() = bytes[1].toInt() and CdgConstants.CDG_MASK

    val isGraphicsPacket: Boolean get() = command == CdgConstants.CDG_COMMAND
    val isKnownInstruction: Boolean get() = isGraphicsPacket && instruction in CdgConstants.KNOWN_INSTRUCTIONS

    val isEmpty: Boolean
        get() = bytes.all { it == 0.toByte() }

    fun rawBytesCopy(): ByteArray = bytes.copyOf()

    fun dataByte(index: Int): Int {
        require(index in 0..15)
        return bytes[4 + index].toInt() and 0xFF
    }

    fun dataBytesCopy(): ByteArray = bytes.copyOfRange(4, 20)
    fun parityQCopy(): ByteArray = bytes.copyOfRange(2, 4)
    fun parityPCopy(): ByteArray = bytes.copyOfRange(20, 24)

    fun byteAt(index: Int): Byte = bytes[index]

    fun writeTo(dest: ByteArray, offset: Int) {
        bytes.copyInto(dest, destinationOffset = offset)
    }

    fun writeMaskedSubcodeTo(dest: ByteArray, offset: Int) {
        for (i in 0 until CdgConstants.PACKET_SIZE) {
            dest[offset + i] = (bytes[i].toInt() and CdgConstants.CDG_MASK).toByte()
        }
    }

    fun tileRow(): Int = dataByte(2) and 0x1F
    fun tileCol(): Int = dataByte(3) and 0x3F

    fun withShiftedTileCol(newCol: Int): CdgPacket {
        if (!isGraphicsPacket ||
            (instruction != CdgConstants.INSTR_TILE_BLOCK && instruction != CdgConstants.INSTR_TILE_BLOCK_XOR)
        ) {
            return this
        }
        val copy = bytes.copyOf()
        copy[4 + 3] = (newCol.coerceIn(0, CdgConstants.TILES_X - 1) and 0x3F).toByte()
        return CdgPacket(copy)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CdgPacket) return false
        return bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int = bytes.contentHashCode()

    override fun toString(): String {
        val label = if (isGraphicsPacket) CdgConstants.instructionName(instruction) else "Non-CDG ($command)"
        return "CdgPacket($label)"
    }

    companion object {
        val EMPTY: CdgPacket = CdgPacket(ByteArray(CdgConstants.PACKET_SIZE))

        fun fromRaw(raw: ByteArray): CdgPacket {
            require(raw.size == CdgConstants.PACKET_SIZE) {
                "CD+G packet must be 24 bytes, got ${raw.size}"
            }
            return CdgPacket(raw.copyOf())
        }

        fun build(
            command: Int = CdgConstants.CDG_COMMAND,
            instruction: Int,
            data: ByteArray = ByteArray(16),
            parityQ: ByteArray = ByteArray(2),
            parityP: ByteArray = ByteArray(4)
        ): CdgPacket {
            val out = ByteArray(CdgConstants.PACKET_SIZE)
            out[0] = (command and 0xFF).toByte()
            out[1] = (instruction and 0xFF).toByte()
            parityQ.copyInto(out, destinationOffset = 2, startIndex = 0, endIndex = minOf(2, parityQ.size))
            data.copyInto(out, destinationOffset = 4, startIndex = 0, endIndex = minOf(16, data.size))
            parityP.copyInto(out, destinationOffset = 20, startIndex = 0, endIndex = minOf(4, parityP.size))
            return CdgPacket(out)
        }

        fun memoryPreset(colorIndex: Int, repeat: Int = 0): CdgPacket {
            val data = ByteArray(16)
            data[0] = (colorIndex and 0x0F).toByte()
            data[1] = (repeat and 0x0F).toByte()
            return build(instruction = CdgConstants.INSTR_MEMORY_PRESET, data = data)
        }

        fun borderPreset(colorIndex: Int): CdgPacket {
            val data = ByteArray(16)
            data[0] = (colorIndex and 0x0F).toByte()
            return build(instruction = CdgConstants.INSTR_BORDER_PRESET, data = data)
        }

        fun defineTransparent(colorIndex: Int): CdgPacket {
            val data = ByteArray(16)
            data[0] = (colorIndex and 0x0F).toByte()
            return build(instruction = CdgConstants.INSTR_DEFINE_TRANSPARENT, data = data)
        }

        fun loadColors(highBank: Boolean, colors: List<CdgColor>): CdgPacket {
            require(colors.size == 8) { "Load Colors expects 8 colors, got ${colors.size}" }
            val data = ByteArray(16)
            for (i in 0 until 8) {
                val (a, b) = colors[i].toCdgBytes()
                data[i * 2] = a
                data[i * 2 + 1] = b
            }
            return build(
                instruction = if (highBank) CdgConstants.INSTR_LOAD_COLORS_HIGH else CdgConstants.INSTR_LOAD_COLORS_LOW,
                data = data
            )
        }

        fun tileBlock(
            color0: Int,
            color1: Int,
            row: Int,
            col: Int,
            pixelRows: IntArray,
            xor: Boolean = false
        ): CdgPacket {
            require(pixelRows.size == CdgConstants.TILE_HEIGHT)
            val data = ByteArray(16)
            data[0] = (color0 and 0x0F).toByte()
            data[1] = (color1 and 0x0F).toByte()
            data[2] = (row and 0x1F).toByte()
            data[3] = (col and 0x3F).toByte()
            for (y in 0 until CdgConstants.TILE_HEIGHT) {
                data[4 + y] = (pixelRows[y] and 0x3F).toByte()
            }
            return build(
                instruction = if (xor) CdgConstants.INSTR_TILE_BLOCK_XOR else CdgConstants.INSTR_TILE_BLOCK,
                data = data
            )
        }

        fun scroll(
            colorIndex: Int,
            hCmd: Int,
            hOffset: Int,
            vCmd: Int,
            vOffset: Int,
            copy: Boolean
        ): CdgPacket {
            val data = ByteArray(16)
            data[0] = (colorIndex and 0x0F).toByte()
            data[1] = (((hCmd and 0x03) shl 4) or (hOffset and 0x07)).toByte()
            data[2] = (((vCmd and 0x03) shl 4) or (vOffset and 0x0F)).toByte()
            return build(
                instruction = if (copy) CdgConstants.INSTR_SCROLL_COPY else CdgConstants.INSTR_SCROLL_PRESET,
                data = data
            )
        }
    }
}

object CdgStreamCodec {
    fun readFromBytes(bytes: ByteArray): List<CdgPacket> {
        val count = bytes.size / CdgConstants.PACKET_SIZE
        val list = ArrayList<CdgPacket>(count)
        for (i in 0 until count) {
            val start = i * CdgConstants.PACKET_SIZE
            list.add(CdgPacket.fromRaw(bytes.copyOfRange(start, start + CdgConstants.PACKET_SIZE)))
        }
        return list
    }

    fun writeToBytes(packets: List<CdgPacket>): ByteArray {
        val out = ByteArray(packets.size * CdgConstants.PACKET_SIZE)
        for (i in packets.indices) {
            packets[i].writeTo(out, i * CdgConstants.PACKET_SIZE)
        }
        return out
    }
}
