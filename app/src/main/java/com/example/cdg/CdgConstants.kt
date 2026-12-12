package com.example.cdg

object CdgConstants {
    const val SCREEN_WIDTH = 300
    const val SCREEN_HEIGHT = 216
    const val PIXEL_COUNT = SCREEN_WIDTH * SCREEN_HEIGHT

    const val TILE_WIDTH = 6
    const val TILE_HEIGHT = 12
    const val TILES_X = 50
    const val TILES_Y = 18

    const val SAFE_LEFT = 6
    const val SAFE_TOP = 12
    const val SAFE_RIGHT = 294
    const val SAFE_BOTTOM = 204
    const val SAFE_WIDTH = 288
    const val SAFE_HEIGHT = 192
    const val SAFE_TILES_X = 48
    const val SAFE_TILES_Y = 16

    const val PACKET_SIZE = 24
    const val PACKETS_PER_SECOND = 300

    const val CDG_MASK = 0x3F
    const val CDG_COMMAND = 0x09

    const val INSTR_MEMORY_PRESET = 1
    const val INSTR_BORDER_PRESET = 2
    const val INSTR_TILE_BLOCK = 6
    const val INSTR_SCROLL_PRESET = 20
    const val INSTR_SCROLL_COPY = 24
    const val INSTR_DEFINE_TRANSPARENT = 28
    const val INSTR_LOAD_COLORS_LOW = 30
    const val INSTR_LOAD_COLORS_HIGH = 31
    const val INSTR_TILE_BLOCK_XOR = 38

    val KNOWN_INSTRUCTIONS = setOf(
        INSTR_MEMORY_PRESET,
        INSTR_BORDER_PRESET,
        INSTR_TILE_BLOCK,
        INSTR_SCROLL_PRESET,
        INSTR_SCROLL_COPY,
        INSTR_DEFINE_TRANSPARENT,
        INSTR_LOAD_COLORS_LOW,
        INSTR_LOAD_COLORS_HIGH,
        INSTR_TILE_BLOCK_XOR
    )

    fun instructionName(instruction: Int): String = when (instruction and CDG_MASK) {
        INSTR_MEMORY_PRESET -> "Memory Preset"
        INSTR_BORDER_PRESET -> "Border Preset"
        INSTR_TILE_BLOCK -> "Tile Block"
        INSTR_SCROLL_PRESET -> "Scroll Preset"
        INSTR_SCROLL_COPY -> "Scroll Copy"
        INSTR_DEFINE_TRANSPARENT -> "Define Transparent"
        INSTR_LOAD_COLORS_LOW -> "Load Colors 0-7"
        INSTR_LOAD_COLORS_HIGH -> "Load Colors 8-15"
        INSTR_TILE_BLOCK_XOR -> "Tile Block XOR"
        else -> "Unknown ($instruction)"
    }
}
