package com.example.project

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Stores a local companion copy of the full editable [CdgProject] keyed by the SHA-256
 * hash of exported .CDG bytes. When a user re-imports a .CDG file they exported from
 * CD+G Editor Studio (even unfinished), all exact lyric text, syllable timings, positions,
 * outline colors, and graphic layers restore automatically.
 */
object CdgProjectCompanion {

    private const val CACHE_DIR_NAME = "cdg_companion_cache"
    private const val MAX_CACHED_PROJECTS = 40

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    fun saveCompanion(context: Context, cdgBytes: ByteArray, project: CdgProject) {
        if (cdgBytes.isEmpty()) return
        runCatching {
            val dir = File(context.filesDir, CACHE_DIR_NAME).apply { mkdirs() }
            val hash = sha256Hex(cdgBytes)
            val target = File(dir, "$hash.json")
            val tmp = File(dir, "$hash.json.tmp")
            tmp.writeText(ProjectSerializer.toJson(project).toString(), Charsets.UTF_8)
            tmp.renameTo(target)
            pruneOldEntries(dir)
        }
    }

    fun findCompanion(context: Context, cdgBytes: ByteArray): CdgProject? {
        if (cdgBytes.isEmpty()) return null
        return runCatching {
            val dir = File(context.filesDir, CACHE_DIR_NAME)
            val file = File(dir, "${sha256Hex(cdgBytes)}.json")
            if (!file.exists()) return@runCatching null
            ProjectSerializer.fromJson(JSONObject(file.readText(Charsets.UTF_8)))
        }.getOrNull()
    }

    private fun pruneOldEntries(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return
        if (files.size <= MAX_CACHED_PROJECTS) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_CACHED_PROJECTS)
            .forEach { it.delete() }
    }
}
