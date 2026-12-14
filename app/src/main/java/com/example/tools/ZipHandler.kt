package com.example.tools

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ExtractedMp3G(
    val cdgBytes: ByteArray,
    val audioFile: File?,
    val baseName: String,
    val projectJson: String? = null
)

object ZipHandler {

    private val AUDIO_EXTS = setOf("mp3", "wav", "ogg", "m4a", "aac", "flac")

    suspend fun extractMp3GZip(context: Context, uri: Uri): ExtractedMp3G? = withContext(Dispatchers.IO) {
        val workDir = File(context.cacheDir, "imported_zip_${System.currentTimeMillis()}").apply { mkdirs() }
        var cdgBytes: ByteArray? = null
        var audioFile: File? = null
        var projectJson: String? = null
        var baseName = "Imported"

        context.contentResolver.openInputStream(uri)?.use { rawIn ->
            ZipInputStream(rawIn).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val safeName = File(entry.name).name
                        val ext = safeName.substringAfterLast('.', "").lowercase()
                        if (ext == "cdg" && cdgBytes == null) {
                            cdgBytes = zis.readBytes()
                            baseName = safeName.substringBeforeLast('.')
                        } else if (ext in AUDIO_EXTS && audioFile == null) {
                            val outFile = File(workDir, safeName)
                            FileOutputStream(outFile).use { zis.copyTo(it) }
                            audioFile = outFile
                        } else if (ext == "cdgproj" && projectJson == null) {
                            projectJson = zis.readBytes().toString(Charsets.UTF_8)
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        val bytes = cdgBytes ?: return@withContext null
        ExtractedMp3G(cdgBytes = bytes, audioFile = audioFile, baseName = baseName, projectJson = projectJson)
    }

    suspend fun writeMp3GZip(
        context: Context,
        outputStream: OutputStream,
        baseName: String,
        cdgBytes: ByteArray,
        audioPathOrUri: String?,
        audioExtFallback: String = "wav",
        projectJson: String? = null,
        onProgress: (Float) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        val safeBase = baseName.replace(Regex("""[^a-zA-Z0-9._ -]"""), "_").ifBlank { "karaoke" }
        onProgress(0.1f)
        ZipOutputStream(outputStream).use { zos ->
            zos.putNextEntry(ZipEntry("$safeBase.cdg"))
            zos.write(cdgBytes)
            zos.closeEntry()
            onProgress(0.45f)

            if (!audioPathOrUri.isNullOrBlank()) {
                val audioInput: InputStream? = if (audioPathOrUri.startsWith("content://") || audioPathOrUri.startsWith("file://")) {
                    context.contentResolver.openInputStream(Uri.parse(audioPathOrUri))
                } else {
                    val f = File(audioPathOrUri)
                    if (f.exists()) f.inputStream() else null
                }
                val ext = audioPathOrUri.substringAfterLast('.', audioExtFallback)
                    .substringBefore('?')
                    .lowercase()
                    .takeIf { it in AUDIO_EXTS } ?: audioExtFallback
                audioInput?.use { input ->
                    zos.putNextEntry(ZipEntry("$safeBase.$ext"))
                    input.copyTo(zos)
                    zos.closeEntry()
                }
            }
            onProgress(0.85f)

            if (!projectJson.isNullOrBlank()) {
                zos.putNextEntry(ZipEntry("$safeBase.cdgproj"))
                zos.write(projectJson.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            onProgress(1.0f)
        }
    }
}

