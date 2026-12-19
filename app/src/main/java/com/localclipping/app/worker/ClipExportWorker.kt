package com.localclipping.app.worker

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.localclipping.app.R
import com.localclipping.app.data.AspectRatioMode
import com.localclipping.app.data.CaptionSegment
import com.localclipping.app.data.CaptionStyle
import com.localclipping.app.data.ClipRepository
import com.localclipping.app.data.CompressionPreset
import com.localclipping.app.data.ExportResolution
import com.localclipping.app.data.StorageManager
import com.localclipping.app.data.TransitionStyle
import com.localclipping.app.data.db.ExportJobEntity
import com.localclipping.app.data.db.SavedClipEntity
import com.localclipping.app.engine.ClipRenderConfig
import com.localclipping.app.engine.VideoProcessor
import com.localclipping.app.transcription.CaptionGenerator
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * WorkManager foreground worker that renders clips reliably in the background
 * (surviving screen off / app switch) and records status in Room.
 */
class ClipExportWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_JOB_ID = "job_id"
        const val KEY_PROJECT_ID = "project_id"
        const val KEY_INPUT_PATH = "input_path"
        const val KEY_PARENT_TITLE = "parent_title"
        const val KEY_CLIP_TITLE = "clip_title"
        const val KEY_CHANNEL = "channel"
        const val KEY_SEGMENTS_JSON = "segments_json"
        const val KEY_ASPECT_MODE = "aspect_mode"
        const val KEY_RESOLUTION = "resolution"
        const val KEY_COMPRESSION = "compression"
        const val KEY_TRANSITION = "transition"
        const val KEY_CAPTIONS_JSON = "captions_json"
        const val KEY_CAPTION_STYLE = "caption_style"
        const val KEY_HOOK_TITLE = "hook_title"
        const val KEY_FACE_CENTER_X = "face_center_x"
        const val KEY_SRC_WIDTH = "src_width"
        const val KEY_SRC_HEIGHT = "src_height"
        const val KEY_AI_SCORE = "ai_score"
        const val KEY_CLIP_NUMBER = "clip_number"
        const val KEY_OUTPUT_PATH = "output_path"

        suspend fun enqueue(
            context: Context,
            repository: ClipRepository,
            projectId: String?,
            inputFile: File,
            parentTitle: String,
            clipTitle: String,
            channel: String,
            segmentsMs: List<LongRange>,
            aspectMode: AspectRatioMode,
            resolution: ExportResolution,
            compression: CompressionPreset,
            transition: TransitionStyle,
            captions: List<CaptionSegment>,
            captionStyle: CaptionStyle,
            hookTitle: String,
            faceCenterXNorm: Float,
            srcWidth: Int,
            srcHeight: Int,
            aiScore: Int,
            clipNumber: Int
        ): UUID {
            val jobId = UUID.randomUUID().toString()
            val segPairs = segmentsMs.map { listOf(it.first, it.last) }
            val inputData = workDataOf(
                KEY_JOB_ID to jobId,
                KEY_PROJECT_ID to projectId,
                KEY_INPUT_PATH to inputFile.absolutePath,
                KEY_PARENT_TITLE to parentTitle,
                KEY_CLIP_TITLE to clipTitle,
                KEY_CHANNEL to channel,
                KEY_SEGMENTS_JSON to Json.encodeToString(segPairs),
                KEY_ASPECT_MODE to aspectMode.name,
                KEY_RESOLUTION to resolution.name,
                KEY_COMPRESSION to compression.name,
                KEY_TRANSITION to transition.name,
                KEY_CAPTIONS_JSON to Json.encodeToString(captions),
                KEY_CAPTION_STYLE to captionStyle.name,
                KEY_HOOK_TITLE to hookTitle,
                KEY_FACE_CENTER_X to faceCenterXNorm,
                KEY_SRC_WIDTH to srcWidth,
                KEY_SRC_HEIGHT to srcHeight,
                KEY_AI_SCORE to aiScore,
                KEY_CLIP_NUMBER to clipNumber
            )

            val request = OneTimeWorkRequestBuilder<ClipExportWorker>()
                .setInputData(inputData)
                .build()

            val now = System.currentTimeMillis()
            repository.upsertExportJob(
                ExportJobEntity(
                    id = jobId,
                    workRequestId = request.id.toString(),
                    title = clipTitle,
                    status = "QUEUED",
                    progressPercent = 0,
                    outputPath = null,
                    errorMessage = null,
                    createdAt = now,
                    updatedAt = now
                )
            )
            WorkManager.getInstance(context).enqueue(request)
            return request.id
        }
    }

    override suspend fun doWork(): Result {
        val jobId = inputData.getString(KEY_JOB_ID) ?: UUID.randomUUID().toString()
        val repo = ClipRepository(applicationContext)
        val storage = StorageManager(applicationContext)
        val clipTitle = inputData.getString(KEY_CLIP_TITLE) ?: "Exporting Clip"

        setForeground(createForegroundInfo(jobId.hashCode(), clipTitle, 10))
        repo.updateExportJobStatus(jobId, "RUNNING", 15)

        val inputPath = inputData.getString(KEY_INPUT_PATH)
            ?: return failJob(repo, jobId, "Missing input path")
        val inputFile = File(inputPath)
        if (!inputFile.exists()) {
            return failJob(repo, jobId, "Source video missing")
        }

        val segPairs: List<List<Long>> = runCatching {
            Json.decodeFromString<List<List<Long>>>(inputData.getString(KEY_SEGMENTS_JSON) ?: "[]")
        }.getOrDefault(emptyList())
        val segments = segPairs.mapNotNull { pair ->
            if (pair.size == 2) pair[0]..pair[1] else null
        }

        val aspectMode = enumValueOrDefault(inputData.getString(KEY_ASPECT_MODE), AspectRatioMode.VERTICAL_9_16_BLUR)
        val resolution = enumValueOrDefault(inputData.getString(KEY_RESOLUTION), ExportResolution.FHD_1080P)
        val compression = enumValueOrDefault(inputData.getString(KEY_COMPRESSION), CompressionPreset.BALANCED)
        val transition = enumValueOrDefault(inputData.getString(KEY_TRANSITION), TransitionStyle.NONE)
        val captionStyle = enumValueOrDefault(inputData.getString(KEY_CAPTION_STYLE), CaptionStyle.BOLD_AMBER)
        val captions: List<CaptionSegment> = runCatching {
            Json.decodeFromString<List<CaptionSegment>>(inputData.getString(KEY_CAPTIONS_JSON) ?: "[]")
        }.getOrDefault(emptyList())

        val clipId = UUID.randomUUID().toString()
        val outFile = File(storage.clipsDir(), "localclip_${System.currentTimeMillis()}_${clipId.take(6)}.mp4")

        val config = ClipRenderConfig(
            inputFile = inputFile,
            outputFile = outFile,
            segmentsMs = segments,
            aspectMode = aspectMode,
            resolution = resolution,
            compression = compression,
            transition = transition,
            captions = captions,
            captionStyle = captionStyle,
            hookTitle = inputData.getString(KEY_HOOK_TITLE) ?: "",
            faceCenterXNorm = inputData.getFloat(KEY_FACE_CENTER_X, 0.5f),
            srcWidth = inputData.getInt(KEY_SRC_WIDTH, 1920),
            srcHeight = inputData.getInt(KEY_SRC_HEIGHT, 1080)
        )

        val processor = VideoProcessor(applicationContext, storage)
        val res = processor.renderClip(config)
        val rendered = res.getOrNull()
            ?: return failJob(repo, jobId, res.exceptionOrNull()?.message ?: "Render failed")

        val srtPath = if (captions.isNotEmpty()) {
            val srtFile = File(storage.subtitlesDir(), "${rendered.nameWithoutExtension}.srt")
            CaptionGenerator.exportSrtFile(captions, srtFile).absolutePath
        } else null

        val durationSec = (segments.sumOf { (it.last - it.first).coerceAtLeast(0L) } / 1000L).toInt().coerceAtLeast(1)
        repo.saveClip(
            SavedClipEntity(
                id = clipId,
                projectId = inputData.getString(KEY_PROJECT_ID),
                parentTitle = inputData.getString(KEY_PARENT_TITLE) ?: clipTitle,
                title = clipTitle,
                channel = inputData.getString(KEY_CHANNEL) ?: "Local Video",
                filePath = rendered.absolutePath,
                srtPath = srtPath,
                aspectMode = aspectMode.name,
                resolution = resolution.label,
                durationSec = durationSec,
                fileSizeBytes = rendered.length(),
                aiScore = inputData.getInt(KEY_AI_SCORE, 80),
                hookTitle = config.hookTitle,
                clipNumber = inputData.getInt(KEY_CLIP_NUMBER, 1),
                createdAt = System.currentTimeMillis()
            )
        )

        repo.updateExportJobStatus(jobId, "SUCCEEDED", 100, rendered.absolutePath, null)
        return Result.success(Data.Builder().putString(KEY_OUTPUT_PATH, rendered.absolutePath).build())
    }

    private suspend fun failJob(repo: ClipRepository, jobId: String, msg: String): Result {
        repo.updateExportJobStatus(jobId, "FAILED", 0, null, msg)
        return Result.failure(Data.Builder().putString("error", msg).build())
    }

    private fun createForegroundInfo(notificationId: Int, title: String, progress: Int): ForegroundInfo {
        val channelId = applicationContext.getString(R.string.export_notification_channel_id)
        val notification: Notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Exporting: $title")
            .setContentText("Processing locally on device...")
            .setProgress(100, progress, progress <= 10)
            .setOngoing(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private inline fun <reified T : Enum<T>> enumValueOrDefault(name: String?, default: T): T {
        return name?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: default
    }
}
