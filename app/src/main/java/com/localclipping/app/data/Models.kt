package com.localclipping.app.data

import kotlinx.serialization.Serializable

enum class AspectRatioMode(
    val label: String,
    val shortLabel: String,
    val width: Int,
    val height: Int
) {
    VERTICAL_9_16_BLUR("9:16 Shorts (Blur BG)", "9:16 Blur", 1080, 1920),
    VERTICAL_9_16_SMART_CROP("9:16 Smart Face Crop", "9:16 Crop", 1080, 1920),
    LANDSCAPE_16_9("16:9 Landscape HD", "16:9 HD", 1920, 1080),
    SQUARE_1_1("1:1 Square Feed", "1:1", 1080, 1080),
    PORTRAIT_4_5("4:5 Portrait", "4:5", 1080, 1350)
}

enum class ExportResolution(val label: String, val scaleFactor: Float) {
    FHD_1080P("1080p Full HD", 1.0f),
    HD_720P("720p HD", 720f / 1080f),
    SD_480P("480p Compact", 480f / 1080f)
}

enum class CompressionPreset(val label: String, val videoBitrateBps: Int, val audioBitrateBps: Int) {
    HIGH("High Quality", 8_000_000, 192_000),
    BALANCED("Balanced", 4_500_000, 128_000),
    COMPACT("Compact (Small File)", 2_000_000, 96_000)
}

enum class CaptionStyle(
    val id: String,
    val displayName: String,
    val sampleText: String,
    val textColorArgb: Int,
    val bgColorArgb: Int,
    val isUppercase: Boolean
) {
    BOLD_AMBER("bold_amber", "Highlight Gold", "KEY MOMENT", 0xFFFACC15.toInt(), 0xCC0F172A.toInt(), true),
    ELECTRIC_CYAN("electric_cyan", "Electric Cyan", "NEXT LEVEL", 0xFF22D3EE.toInt(), 0xCC090D16.toInt(), true),
    CLEAN_MINIMAL("clean_minimal", "Clean White", "Clear Captions", 0xFFFFFFFF.toInt(), 0xAA1E293B.toInt(), false),
    EMERALD_POP("emerald_pop", "Emerald Pop", "BIG REACTION", 0xFF4ADE80.toInt(), 0xCC0F172A.toInt(), true),
    CORAL_WARM("coral_warm", "Coral Warm", "MUST WATCH", 0xFFFB923C.toInt(), 0xCC1C1917.toInt(), true),
    HIGH_CONTRAST("high_contrast", "High Contrast", "READABLE", 0xFF0F172A.toInt(), 0xEEF8FAFC.toInt(), false)
}

enum class LiveClipDuration(val seconds: Int, val label: String) {
    TEN_SEC(10, "10s Quick"),
    TWENTY_SEC(20, "20s Reel"),
    THIRTY_SEC(30, "30s Story"),
    AUTO(20, "Auto (20s)")
}

enum class TransitionStyle(val label: String) {
    NONE("None"),
    FADE_IN_OUT("Fade In & Out")
}

@Serializable
data class SilenceInterval(
    val startMs: Long,
    val endMs: Long
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

@Serializable
data class ClipCandidate(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val score: Int, // 0..100
    val title: String,
    val hookTitle: String,
    val reason: String,
    val signals: List<String> = emptyList(),
    val faceCenterXNorm: Float = 0.5f, // 0..1 horizontal focus for 9:16 smart crop
    val sceneTags: List<String> = emptyList(),
    val selectedForBatch: Boolean = true
) {
    val durationSec: Int get() = ((endMs - startMs) / 1000L).toInt().coerceAtLeast(1)
}

@Serializable
data class TranscriptWord(
    val word: String,
    val startSec: Float,
    val endSec: Float
)

@Serializable
data class CaptionSegment(
    val text: String,
    val startSec: Float,
    val endSec: Float,
    val words: List<TranscriptWord> = emptyList()
)

data class TranscriptResult(
    val fullText: String,
    val words: List<TranscriptWord>
)

@Serializable
data class VideoAnalysisSummary(
    val sourcePath: String,
    val title: String,
    val channel: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val candidates: List<ClipCandidate>,
    val silenceIntervals: List<SilenceInterval>,
    val sceneCutTimesMs: List<Long>,
    val captions: List<CaptionSegment> = emptyList(),
    val speechModelUsed: String? = null
)

data class LiveChatStats(
    val newComments: Int = 0,
    val totalComments: Int = 0,
    val commentsInWindow: Int = 0,
    val currentRate: Float = 0f,
    val baselineRate: Float = 0.5f,
    val hypeLevel: Int = 0,
    val isSpike: Boolean = false,
    val spikeMessage: String = "",
    val isMonitoring: Boolean = false,
    val isConnecting: Boolean = false,
    val errorMsg: String? = null
)

enum class ModelKind {
    SPEECH_VOSK,
    ONNX_VAD,
    ONNX_FACE,
    ONNX_SCENE
}

enum class DownloadStatus {
    IDLE,
    DOWNLOADING,
    EXTRACTING,
    COMPLETED,
    FAILED
}

data class AppModelInfo(
    val id: String,
    val displayName: String,
    val description: String,
    val license: String,
    val sizeLabel: String,
    val expectedBytes: Long,
    val downloadUrl: String,
    val fileName: String,
    val sha256: String?, // null for zip archives verified by content structure
    val kind: ModelKind,
    val hardwareNote: String,
    val recommended: Boolean = false
)

data class ModelDownloadState(
    val modelId: String,
    val status: DownloadStatus = DownloadStatus.IDLE,
    val progressPercent: Int = 0,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val errorMsg: String? = null
)

data class StorageSummary(
    val clipsBytes: Long,
    val clipsCount: Int,
    val modelsBytes: Long,
    val modelsCount: Int,
    val cacheBytes: Long,
    val audioExportsBytes: Long
) {
    val totalBytes: Long get() = clipsBytes + modelsBytes + cacheBytes + audioExportsBytes
}
