package com.example.tools

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.audio.AudioAnalyzer
import com.example.cdg.CdgStreamCodec
import com.example.lyrics.EncodingDetector
import com.example.lyrics.LyricParsers
import com.example.lyrics.TextEncodingOption
import com.example.project.CdgCompiler
import com.example.project.CdgProject
import com.example.project.LyricDisplayConfig
import com.example.project.PixelTextRasterizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

data class BatchPairItem(
    val baseName: String,
    val audioFile: DocumentFile,
    val lyricsFile: DocumentFile
)

data class BatchProgress(
    val total: Int,
    val completed: Int,
    val currentName: String,
    val createdFiles: List<String>,
    val errors: List<String>,
    val isRunning: Boolean
)

object BatchMaker {
    private val AUDIO_EXTS = setOf("mp3", "wav", "ogg", "m4a", "aac", "flac")
    private val LYRIC_EXTS = setOf("lrc", "srt", "vtt", "ass", "ssa", "txt")

    fun scanFolderPairs(context: Context, treeUri: Uri): List<BatchPairItem> {
        val dir = DocumentFile.fromTreeUri(context, treeUri) ?: return emptyList()
        val files = dir.listFiles().filter { it.isFile && !it.name.isNullOrBlank() }

        val audioMap = mutableMapOf<String, DocumentFile>()
        val lyricMap = mutableMapOf<String, DocumentFile>()

        for (f in files) {
            val name = f.name ?: continue
            val ext = name.substringAfterLast('.', "").lowercase()
            val base = name.substringBeforeLast('.').trim().lowercase()
            if (ext in AUDIO_EXTS && !audioMap.containsKey(base)) {
                audioMap[base] = f
            } else if (ext in LYRIC_EXTS && !lyricMap.containsKey(base)) {
                lyricMap[base] = f
            }
        }

        return audioMap.keys.intersect(lyricMap.keys).sorted().map { key ->
            val a = audioMap[key]!!
            val l = lyricMap[key]!!
            val displayBase = a.name?.substringBeforeLast('.') ?: key
            BatchPairItem(displayBase, a, l)
        }
    }

    suspend fun processBatch(
        context: Context,
        treeUri: Uri,
        pairs: List<BatchPairItem>,
        templateConfig: LyricDisplayConfig,
        rasterizer: PixelTextRasterizer,
        exportAsZip: Boolean,
        onProgress: (BatchProgress) -> Unit
    ): BatchProgress = withContext(Dispatchers.IO) {
        val dir = DocumentFile.fromTreeUri(context, treeUri)
        val created = mutableListOf<String>()
        val errors = mutableListOf<String>()

        pairs.forEachIndexed { idx, pair ->
            if (!coroutineContext.isActive) {
                val cancelled = BatchProgress(pairs.size, idx, "Cancelled", created, errors, isRunning = false)
                onProgress(cancelled)
                return@withContext cancelled
            }
            onProgress(BatchProgress(pairs.size, idx, pair.baseName, created.toList(), errors.toList(), isRunning = true))
            try {
                val lyricBytes = context.contentResolver.openInputStream(pair.lyricsFile.uri)?.use { it.readBytes() }
                    ?: error("Cannot read lyrics")
                val (decoded, _) = EncodingDetector.decodeBytes(lyricBytes, TextEncodingOption.AUTO)
                val parsed = LyricParsers.parse(decoded, pair.lyricsFile.name)
                val analysis = AudioAnalyzer.analyze(context, pair.audioFile.uri.toString())

                val proj = CdgProject(
                    title = parsed.metadata.title.ifBlank { pair.baseName },
                    artist = parsed.metadata.artist,
                    durationMs = maxOf(analysis.durationMs, 5000L),
                    lyricLines = parsed.lines,
                    lyricConfig = templateConfig
                )
                val compiled = CdgCompiler.compile(proj, rasterizer)
                val cdgBytes = CdgStreamCodec.writeToBytes(compiled.packets)

                val outName = if (exportAsZip) "${pair.baseName}.zip" else "${pair.baseName}.cdg"
                val mime = if (exportAsZip) "application/zip" else "application/octet-stream"
                dir?.findFile(outName)?.delete()
                val outDoc = dir?.createFile(mime, outName) ?: error("Cannot create $outName")
                context.contentResolver.openOutputStream(outDoc.uri)?.use { out ->
                    if (exportAsZip) {
                        val audioExt = pair.audioFile.name?.substringAfterLast('.', "mp3") ?: "mp3"
                        ZipHandler.writeMp3GZip(
                            context = context,
                            outputStream = out,
                            baseName = pair.baseName,
                            cdgBytes = cdgBytes,
                            audioPathOrUri = pair.audioFile.uri.toString(),
                            audioExtFallback = audioExt
                        )
                    } else {
                        out.write(cdgBytes)
                    }
                }
                created.add(outName)
            } catch (e: Exception) {
                errors.add("${pair.baseName}: ${e.message ?: "failed"}")
            }
        }

        val done = BatchProgress(pairs.size, pairs.size, "Complete", created, errors, isRunning = false)
        onProgress(done)
        done
    }
}
