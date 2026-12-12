package com.example.lyrics

enum class LyricFormat(val displayName: String) {
    LRC("LRC"),
    ENHANCED_LRC("Enhanced LRC"),
    SRT("SRT SubRip"),
    VTT("WebVTT"),
    ASS("ASS/SSA Karaoke"),
    ULTRASTAR("UltraStar TXT"),
    PLAIN_TEXT("Plain Text")
}

enum class LyricVoice(val label: String, val lrcPrefix: String) {
    DEFAULT("Default", ""),
    MALE("Male (M:)", "M: "),
    FEMALE("Female (F:)", "F: "),
    DUET("Duet (D:)", "D: ")
}

enum class TextEncodingOption(val label: String, val charsetName: String?) {
    AUTO("Auto (UTF-8 / UTF-16)", null),
    UTF_8("UTF-8", "UTF-8"),
    UTF_16LE("UTF-16 LE", "UTF-16LE"),
    UTF_16BE("UTF-16 BE", "UTF-16BE"),
    WINDOWS_1252("Windows-1252", "windows-1252"),
    SHIFT_JIS("Shift_JIS", "Shift_JIS"),
    GBK("GBK", "GBK"),
    BIG5("Big5", "Big5"),
    EUC_KR("EUC-KR", "EUC-KR")
}

data class LyricMetadata(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val creator: String = "",
    val lengthMs: Long? = null,
    val offsetMs: Long = 0L
)

data class LyricSyllable(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val isEstimated: Boolean = false
)

data class LyricLine(
    val id: String,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val voice: LyricVoice = LyricVoice.DEFAULT,
    val syllables: List<LyricSyllable> = emptyList(),
    val isClearLine: Boolean = false,
    val isTimed: Boolean = true
) {
    val hasEstimatedTiming: Boolean
        get() = syllables.any { it.isEstimated }
}

data class BadLyricLine(
    val lineNumber: Int,
    val rawText: String,
    val reason: String
)

data class LyricImportResult(
    val format: LyricFormat,
    val metadata: LyricMetadata,
    val lines: List<LyricLine>,
    val badLines: List<BadLyricLine>,
    val detectedEncoding: TextEncodingOption
)
