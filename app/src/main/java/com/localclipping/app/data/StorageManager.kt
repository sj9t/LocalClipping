package com.localclipping.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class StorageManager(private val context: Context) {
    fun clipsDir(): File = File(context.filesDir, "clips").apply { mkdirs() }
    fun subtitlesDir(): File = File(context.filesDir, "subtitles").apply { mkdirs() }
    fun audioExportsDir(): File = File(context.filesDir, "audio_exports").apply { mkdirs() }
    fun modelsRootDir(): File = File(context.getExternalFilesDir(null) ?: context.filesDir, "models").apply { mkdirs() }
    fun tempWorkDir(): File = File(context.cacheDir, "clip_work").apply { mkdirs() }

    /** Create an isolated temporary file inside app-private cache (never world-readable /tmp). */
    fun createPrivateTempFile(prefix: String, suffix: String): File {
        return File.createTempFile(prefix, suffix, tempWorkDir())
    }

    suspend fun computeSummary(): StorageSummary = withContext(Dispatchers.IO) {
        val clips = clipsDir().listFiles()?.filter { it.isFile } ?: emptyList()
        val audio = audioExportsDir().listFiles()?.filter { it.isFile } ?: emptyList()
        val modelFiles = walkFiles(modelsRootDir())
        val cacheFiles = walkFiles(context.cacheDir)

        StorageSummary(
            clipsBytes = clips.sumOf { it.length() },
            clipsCount = clips.size,
            modelsBytes = modelFiles.sumOf { it.length() },
            modelsCount = modelFiles.size,
            cacheBytes = cacheFiles.sumOf { it.length() },
            audioExportsBytes = audio.sumOf { it.length() }
        )
    }

    suspend fun clearTempCache(): Long = withContext(Dispatchers.IO) {
        val before = walkFiles(context.cacheDir).sumOf { it.length() }
        context.cacheDir.listFiles()?.forEach { child ->
            runCatching { child.deleteRecursively() }
        }
        tempWorkDir()
        before
    }

    private fun walkFiles(root: File): List<File> {
        if (!root.exists()) return emptyList()
        return root.walkTopDown().filter { it.isFile }.toList()
    }

    companion object {
        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
            return String.format(Locale.US, "%.2f GB", mb / 1024.0)
        }
    }
}
