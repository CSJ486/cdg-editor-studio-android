package com.example.lyrics

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

object EncodingDetector {

    fun detectEncoding(bytes: ByteArray): TextEncodingOption {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return TextEncodingOption.UTF_8
        }
        if (bytes.size >= 2) {
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                return TextEncodingOption.UTF_16LE
            }
            if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                return TextEncodingOption.UTF_16BE
            }
        }

        // Heuristic for UTF-16 without BOM: frequent null bytes at odd/even indices
        if (bytes.size >= 4) {
            var evenZeros = 0
            var oddZeros = 0
            val sampleLen = minOf(bytes.size, 200)
            for (i in 0 until sampleLen) {
                if (bytes[i] == 0.toByte()) {
                    if (i % 2 == 0) evenZeros++ else oddZeros++
                }
            }
            if (oddZeros > sampleLen / 6 && evenZeros < sampleLen / 10) {
                return TextEncodingOption.UTF_16LE
            }
            if (evenZeros > sampleLen / 6 && oddZeros < sampleLen / 10) {
                return TextEncodingOption.UTF_16BE
            }
        }

        // Strict UTF-8 check
        val utf8Decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        try {
            utf8Decoder.decode(ByteBuffer.wrap(bytes))
            return TextEncodingOption.UTF_8
        } catch (_: Exception) {
            // Fall back to Windows-1252 as default single-byte encoding
        }
        return TextEncodingOption.WINDOWS_1252
    }

    fun decodeBytes(
        bytes: ByteArray,
        choice: TextEncodingOption = TextEncodingOption.AUTO
    ): Pair<String, TextEncodingOption> {
        val effective = if (choice == TextEncodingOption.AUTO) detectEncoding(bytes) else choice
        val charset = try {
            Charset.forName(effective.charsetName ?: "UTF-8")
        } catch (_: Exception) {
            Charsets.UTF_8
        }
        var text = String(bytes, charset)
        // Strip BOM if present
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1)
        }
        return text to effective
    }
}
