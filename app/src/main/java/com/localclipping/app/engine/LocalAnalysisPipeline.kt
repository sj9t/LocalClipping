package com.localclipping.app.engine

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.localclipping.app.ai.AudioAnalyzer
import com.localclipping.app.ai.HighlightRanker
import com.localclipping.app.ai.OnnxModelRunner
import com.localclipping.app.ai.SceneDetector
import com.localclipping.app.data.CaptionSegment
import com.localclipping.app.data.StorageManager
import com.localclipping.app.data.VideoAnalysisSummary
import com.localclipping.app.network.HeatmapPeak
import com.localclipping.app.network.InnerTubeClient
import com.localclipping.app.transcription.AudioDecoder
import com.localclipping.app.transcription.CaptionGenerator
import com.localclipping.app.transcription.ModelManager
import com.localclipping.app.transcription.TranscriptionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Coordinates end-to-end local-first video ingestion, audio/VAD analysis,
 * scene-cut & face/object detection, offline Vosk speech transcription,
 * and multi-signal highlight ranking.
 */
class LocalAnalysisPipeline(
    private val context: Context,
    private val storageManager: StorageManager,
    private val modelManager: ModelManager,
    private val innerTubeClient: InnerTubeClient = InnerTubeClient()
) {
    private val audioDecoder = AudioDecoder()
    private val audioAnalyzer = AudioAnalyzer()
    private val onnxRunner = OnnxModelRunner(context)
    private val sceneDetector = SceneDetector(onnxRunner)
    private val highlightRanker = HighlightRanker()

    suspend fun analyzeLocalUri(
        uri: Uri,
        preferredSpeechModelId: String,
        targetClipDurationSec: Int,
        maxClips: Int,
        onProgress: (String) -> Unit
    ): Result<VideoAnalysisSummary> = withContext(Dispatchers.IO) {
        runCatching {
            onProgress("Importing local video into private workspace...")
            val displayName = queryDisplayName(uri) ?: "Local Video"
            val workFile = storageManager.createPrivateTempFile("local_src_", ".mp4")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(workFile).use { out -> input.copyTo(out) }
            } ?: throw IllegalStateException("Unable to read selected video")

            analyzeFile(
                videoFile = workFile,
                title = displayName.substringBeforeLast('.'),
                channel = "Local Device",
                preferredSpeechModelId = preferredSpeechModelId,
                targetClipDurationSec = targetClipDurationSec,
                maxClips = maxClips,
                heatmapPeaks = emptyList(),
                externalCaptions = emptyList(),
                onProgress = onProgress
            )
        }
    }

    suspend fun analyzeYouTubeUrl(
        url: String,
        preferredSpeechModelId: String,
        targetClipDurationSec: Int,
        maxClips: Int,
        onProgress: (String) -> Unit
    ): Result<VideoAnalysisSummary> = withContext(Dispatchers.IO) {
        runCatching {
            onProgress("Fetching public video metadata...")
            val info = innerTubeClient.fetchPublicStreamInfo(url).getOrThrow()
            if (info.isLive) {
                throw IllegalStateException("This URL is a live stream. Open the Live Radar tab to monitor and capture live clips.")
            }

            val mediaUrl = info.progressiveMp4Url ?: info.directVideoUrl
                ?: throw IllegalStateException("No downloadable progressive MP4 stream found for this public video.")

            onProgress("Downloading public video stream locally...")
            val localFile = storageManager.createPrivateTempFile("yt_src_${info.videoId}_", ".mp4")
            innerTubeClient.downloadFile(mediaUrl, localFile) { read, total ->
                if (total > 0L) {
                    val pct = ((read * 100L) / total).toInt().coerceIn(0, 100)
                    onProgress("Downloading video ($pct%)...")
                }
            }.getOrThrow()

            val webCaptions = info.captionTrackUrl?.let { capUrl ->
                onProgress("Fetching public subtitle track...")
                val rawVtt = innerTubeClient.fetchPublicCaptionsText(capUrl)
                if (!rawVtt.isNullOrBlank()) CaptionGenerator.parseVttOrSrt(rawVtt) else emptyList()
            } ?: emptyList()

            analyzeFile(
                videoFile = localFile,
                title = info.title,
                channel = info.channel,
                preferredSpeechModelId = preferredSpeechModelId,
                targetClipDurationSec = targetClipDurationSec,
                maxClips = maxClips,
                heatmapPeaks = info.heatmapPeaks,
                externalCaptions = webCaptions,
                onProgress = onProgress
            )
        }
    }

    suspend fun analyzeFile(
        videoFile: File,
        title: String,
        channel: String,
        preferredSpeechModelId: String,
        targetClipDurationSec: Int,
        maxClips: Int,
        heatmapPeaks: List<HeatmapPeak>,
        externalCaptions: List<CaptionSegment>,
        onProgress: (String) -> Unit
    ): VideoAnalysisSummary = withContext(Dispatchers.IO) {
        require(videoFile.exists() && videoFile.length() > 0L) { "Video file is missing or empty" }

        val (durationMs, width, height) = readMediaDimensions(videoFile)
        require(durationMs > 0L) { "Could not read video duration" }

        // 1. Decode 16kHz PCM for Audio DSP + Silero VAD + Vosk ASR
        onProgress("Decoding audio waveform locally...")
        val pcmFile = storageManager.createPrivateTempFile("analyze_pcm_", ".pcm")
        val decodedOk = audioDecoder.decodeToPcm16k(videoFile, pcmFile)

        val sileroFile = modelManager.getOnnxModelFile("silero_vad_v5")
        onProgress(
            if (sileroFile != null) "Running Silero VAD & audio energy analysis..."
            else "Analyzing audio energy & silence gaps..."
        )
        val audioMetrics = if (decodedOk) {
            audioAnalyzer.analyzePcmFile(
                pcmFile = pcmFile,
                sileroVadFile = sileroFile,
                onnxRunner = onnxRunner
            )
        } else {
            com.localclipping.app.ai.AudioTimelineMetrics(emptyList(), emptyList(), emptyList())
        }

        // 2. Offline Vosk transcription if installed and no external captions
        var captions = externalCaptions
        var speechModelUsed: String? = null
        if (decodedOk) {
            val installedVosk = modelManager.getAnyInstalledVoskModelDir(preferredSpeechModelId)
            if (installedVosk != null) {
                val (modelId, modelDir) = installedVosk
                onProgress("Transcribing speech offline ($modelId)...")
                val tm = TranscriptionManager()
                try {
                    if (tm.loadModel(modelDir)) {
                        val res = tm.transcribePcmFile(pcmFile)
                        if (res != null && res.words.isNotEmpty()) {
                            captions = CaptionGenerator.buildCaptions(res.words, maxWordsPerSegment = 4)
                            speechModelUsed = modelId
                        }
                    }
                } finally {
                    tm.close()
                }
            }
        }
        runCatching { pcmFile.delete() }

        // 3. Visual scene-cut, face focus & scene tag analysis
        val ultraFaceFile = modelManager.getOnnxModelFile("ultraface_rfb_320")
        val sceneFile = modelManager.getOnnxModelFile("mobilenet_v2")
        onProgress("Detecting scene cuts, faces & visual peaks...")
        val visualMetrics = sceneDetector.analyzeVideoFrames(
            videoFile = videoFile,
            durationMs = durationMs,
            ultraFaceModel = ultraFaceFile,
            sceneModel = sceneFile
        )

        // 4. Multi-signal highlight ranking
        onProgress("Ranking top viral/highlight moments...")
        val candidates = highlightRanker.rankHighlights(
            durationMs = durationMs,
            targetClipDurationMs = targetClipDurationSec * 1000L,
            maxClips = maxClips,
            audioMetrics = audioMetrics,
            visualMetrics = visualMetrics,
            captions = captions,
            heatmapPeaks = heatmapPeaks,
            baseTitle = title
        )

        VideoAnalysisSummary(
            sourcePath = videoFile.absolutePath,
            title = title,
            channel = channel,
            durationMs = durationMs,
            width = width,
            height = height,
            candidates = candidates,
            silenceIntervals = audioMetrics.silenceIntervals,
            sceneCutTimesMs = visualMetrics.sceneCutTimesMs,
            captions = captions,
            speechModelUsed = speechModelUsed
        )
    }

    private fun readMediaDimensions(file: File): Triple<Long, Int, Int> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1920
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1080
            Triple(dur, w, h)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    fun destroy() {
        onnxRunner.close()
    }
}
