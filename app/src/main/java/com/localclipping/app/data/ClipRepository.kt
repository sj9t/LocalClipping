package com.localclipping.app.data

import android.content.Context
import com.localclipping.app.data.db.ClipProjectEntity
import com.localclipping.app.data.db.ExportJobEntity
import com.localclipping.app.data.db.LocalClippingDatabase
import com.localclipping.app.data.db.SavedClipEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

data class VideoClipGroup(
    val parentTitle: String,
    val channel: String,
    val latestCreatedAt: Long,
    val thumbnailPath: String,
    val clips: List<SavedClipEntity>
)

class ClipRepository(context: Context) {
    private val db = LocalClippingDatabase.getInstance(context)
    private val projectDao = db.projectDao()
    private val clipDao = db.savedClipDao()
    private val jobDao = db.exportJobDao()

    val clipsFlow: Flow<List<SavedClipEntity>> = clipDao.observeAll().map { list ->
        list.filter { File(it.filePath).exists() }
    }

    val groupedClipsFlow: Flow<List<VideoClipGroup>> = clipsFlow.map { clips ->
        clips.groupBy { cleanParentTitle(it.parentTitle) }
            .map { (groupTitle, groupClips) ->
                val sorted = groupClips.sortedBy { it.clipNumber }
                val latest = sorted.maxOfOrNull { it.createdAt } ?: 0L
                val firstThumb = sorted.firstOrNull { File(it.filePath).exists() }?.filePath ?: ""
                val ch = sorted.firstOrNull()?.channel ?: "Local Video"
                VideoClipGroup(
                    parentTitle = groupTitle,
                    channel = ch,
                    latestCreatedAt = latest,
                    thumbnailPath = firstThumb,
                    clips = sorted
                )
            }
            .sortedByDescending { it.latestCreatedAt }
    }

    val recentJobsFlow: Flow<List<ExportJobEntity>> = jobDao.observeRecent()

    suspend fun saveProject(project: ClipProjectEntity) = withContext(Dispatchers.IO) {
        projectDao.upsert(project)
    }

    suspend fun saveClip(clip: SavedClipEntity) = withContext(Dispatchers.IO) {
        clipDao.upsert(clip)
    }

    suspend fun deleteClip(clipId: String) = withContext(Dispatchers.IO) {
        val existing = clipDao.getById(clipId)
        if (existing != null) {
            runCatching { File(existing.filePath).delete() }
            existing.srtPath?.let { p -> runCatching { File(p).delete() } }
            clipDao.deleteById(clipId)
        }
    }

    suspend fun upsertExportJob(job: ExportJobEntity) = withContext(Dispatchers.IO) {
        jobDao.upsert(job)
    }

    suspend fun updateExportJobStatus(
        id: String,
        status: String,
        progress: Int,
        outputPath: String? = null,
        error: String? = null
    ) = withContext(Dispatchers.IO) {
        jobDao.updateStatus(
            id = id,
            status = status,
            progress = progress,
            outputPath = outputPath,
            error = error,
            updatedAt = System.currentTimeMillis()
        )
    }

    suspend fun clearCompletedJobs() = withContext(Dispatchers.IO) {
        jobDao.clearCompleted()
    }

    companion object {
        fun cleanParentTitle(raw: String): String {
            return raw
                .replace(Regex("\\s*\\(Auto-Clip\\s*#?\\d+\\)"), "")
                .replace(Regex("\\s*\\(Clip\\s*#?\\d+\\)"), "")
                .replace(Regex("\\s*#\\d+$"), "")
                .trim()
                .ifBlank { "Untitled Video" }
        }
    }
}
