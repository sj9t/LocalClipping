package com.localclipping.app.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.effect.GaussianBlurWithFrameOverlaid
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.TextOverlay
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.localclipping.app.data.AspectRatioMode
import com.localclipping.app.data.CaptionSegment
import com.localclipping.app.data.CaptionStyle
import com.localclipping.app.data.CompressionPreset
import com.localclipping.app.data.ExportResolution
import com.localclipping.app.data.StorageManager
import com.localclipping.app.data.TransitionStyle
import com.localclipping.app.transcription.AudioDecoder
import com.localclipping.app.transcription.HinglishTransliterator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToInt

data class ClipRenderConfig(
    val inputFile: File,
    val outputFile: File,
    val segmentsMs: List<LongRange>,
    val aspectMode: AspectRatioMode,
    val resolution: ExportResolution,
    val compression: CompressionPreset,
    val transition: TransitionStyle,
    val captions: List<CaptionSegment> = emptyList(),
    val captionStyle: CaptionStyle = CaptionStyle.BOLD_AMBER,
    val hookTitle: String = "",
    val faceCenterXNorm: Float = 0.5f,
    val srcWidth: Int = 1920,
    val srcHeight: Int = 1080
)

@OptIn(UnstableApi::class)
class VideoProcessor(
    private val context: Context,
    private val storageManager: StorageManager = StorageManager(context)
) {
    companion object {
        private const val TAG = "VideoProcessor"
    }

    /**
     * Renders one or more non-silent segments into an exported MP4 with aspect conversion,
     * smart face-centered cropping or blur background, fade transitions, hook header,
     * burned-in captions, and resolution/bitrate compression.
     */
    suspend fun renderClip(
        config: ClipRenderConfig,
        onStatus: (String) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.inputFile.exists() && config.inputFile.length() > 0L) {
                "Source video file not found"
            }
            config.outputFile.parentFile?.mkdirs()
            if (config.outputFile.exists()) config.outputFile.delete()

            val validSegments = config.segmentsMs.filter { it.last - it.first >= 250L }
            require(validSegments.isNotEmpty()) { "Selected trim range is too short" }

            onStatus("Rendering ${config.aspectMode.shortLabel} (${config.resolution.label})...")
            val transformerResult = runMedia3Transformer(config, validSegments)
            if (transformerResult.isSuccess && config.outputFile.exists() && config.outputFile.length() > 8192L) {
                return@runCatching config.outputFile
            }

            // Fallback: lossless MediaExtractor + MediaMuxer single-span trim
            val first = validSegments.first()
            val last = validSegments.last()
            onStatus("Applying fast native trim fallback...")
            trimVideoNative(config.inputFile, config.outputFile, first.first, last.last)
            require(config.outputFile.exists() && config.outputFile.length() > 4096L) {
                "Export failed: output file is empty"
            }
            config.outputFile
        }
    }

    /**
     * Extracts clean AAC (.m4a) audio or 16kHz WAV audio from a video file.
     */
    suspend fun extractAudio(
        inputFile: File,
        outputFile: File,
        asWav: Boolean = false
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            outputFile.parentFile?.mkdirs()
            if (outputFile.exists()) outputFile.delete()
            if (asWav) {
                val pcmTmp = storageManager.createPrivateTempFile("audio_wav_", ".pcm")
                try {
                    val ok = AudioDecoder().decodeToPcm16k(inputFile, pcmTmp)
                    require(ok && pcmTmp.exists() && pcmTmp.length() > 0L) {
                        "Could not decode audio track from video"
                    }
                    writeWavFromPcm16k(pcmTmp, outputFile)
                } finally {
                    runCatching { pcmTmp.delete() }
                }
            } else {
                extractAacM4aNative(inputFile, outputFile)
            }
            require(outputFile.exists() && outputFile.length() > 0L) {
                "Extracted audio file was empty"
            }
            outputFile
        }
    }

    /**
     * Copies an exported MP4 to the public Android Gallery (`Movies/LocalClipping`).
     */
    suspend fun saveVideoToGallery(videoFile: File, displayTitle: String): Uri? = withContext(Dispatchers.IO) {
        if (!videoFile.exists()) return@withContext null
        val safeTitle = displayTitle.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifBlank { "Clip" }
        val fileName = "${safeTitle}_${System.currentTimeMillis()}.mp4"

        return@withContext try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/LocalClipping")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(videoFile).use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (e: Exception) {
            Log.e(TAG, "saveVideoToGallery failed: ${e.message}")
            null
        }
    }

    private suspend fun runMedia3Transformer(
        config: ClipRenderConfig,
        segments: List<LongRange>
    ): Result<File> = suspendCancellableCoroutine { cont ->
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            try {
                val outW = evenInt((config.aspectMode.width * config.resolution.scaleFactor).roundToInt())
                val outH = evenInt((config.aspectMode.height * config.resolution.scaleFactor).roundToInt())

                val totalClipDurationUs = segments.sumOf { (it.last - it.first).coerceAtLeast(0L) } * 1000L
                val baseVideoEffects = buildVideoEffects(
                    config = config,
                    outW = outW,
                    outH = outH,
                    totalDurationUs = totalClipDurationUs
                )

                val firstItemDurationOffset = 0L
                var accumMs = firstItemDurationOffset
                val editedItems = segments.mapIndexed { segIdx, range ->
                    val mediaItem = MediaItem.Builder()
                        .setUri(Uri.fromFile(config.inputFile))
                        .setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(range.first)
                                .setEndPositionMs(range.last)
                                .build()
                        )
                        .build()

                    val perSegmentEffects = if (segIdx == 0) {
                        baseVideoEffects
                    } else {
                        // Reuse spatial/transition effects without duplicating time-anchored overlays incorrectly
                        buildVideoEffects(
                            config = config.copy(captions = emptyList(), hookTitle = ""),
                            outW = outW,
                            outH = outH,
                            totalDurationUs = (range.last - range.first) * 1000L
                        )
                    }
                    accumMs += (range.last - range.first)

                    EditedMediaItem.Builder(mediaItem)
                        .setEffects(Effects(emptyList(), perSegmentEffects))
                        .build()
                }

                val sequence = EditedMediaItemSequence.Builder(editedItems).build()
                val composition = Composition.Builder(listOf(sequence)).build()

                val encoderFactory = DefaultEncoderFactory.Builder(context)
                    .setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder()
                            .setBitrate(config.compression.videoBitrateBps)
                            .build()
                    )
                    .setRequestedAudioEncoderSettings(
                        AudioEncoderSettings.Builder()
                            .setBitrate(config.compression.audioBitrateBps)
                            .build()
                    )
                    .setEnableFallback(true)
                    .build()

                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(encoderFactory)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(Result.success(config.outputFile))
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            Log.w(TAG, "Transformer error: ${exportException.message}")
                            if (cont.isActive) cont.resume(Result.failure(exportException))
                        }
                    })
                    .build()

                transformer.start(composition, config.outputFile.absolutePath)
                cont.invokeOnCancellation {
                    mainHandler.post { runCatching { transformer.cancel() } }
                }
            } catch (e: Exception) {
                if (cont.isActive) cont.resume(Result.failure(e))
            }
        }
    }

    private fun buildVideoEffects(
        config: ClipRenderConfig,
        outW: Int,
        outH: Int,
        totalDurationUs: Long
    ): List<Effect> {
        val effects = mutableListOf<Effect>()

        when (config.aspectMode) {
            AspectRatioMode.VERTICAL_9_16_BLUR -> {
                effects.add(Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_SCALE_TO_FIT))
                effects.add(GaussianBlurWithFrameOverlaid(24f, 3f, 1f, 1f))
            }
            AspectRatioMode.VERTICAL_9_16_SMART_CROP -> {
                val srcW = config.srcWidth.coerceAtLeast(1).toFloat()
                val srcH = config.srcHeight.coerceAtLeast(1).toFloat()
                val srcRatio = srcW / srcH
                val targetRatio = outW.toFloat() / outH.toFloat()
                if (srcRatio > targetRatio * 1.05f) {
                    val crop = computeSmartHorizontalCrop(srcRatio, targetRatio, config.faceCenterXNorm)
                    effects.add(crop)
                }
                effects.add(Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
            }
            AspectRatioMode.LANDSCAPE_16_9,
            AspectRatioMode.SQUARE_1_1,
            AspectRatioMode.PORTRAIT_4_5 -> {
                effects.add(Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_SCALE_TO_FIT))
            }
        }

        if (config.transition == TransitionStyle.FADE_IN_OUT && totalDurationUs > 1_200_000L) {
            effects.add(FadeRgbMatrixEffect(totalDurationUs, fadeDurationUs = 450_000L))
        }

        // Hook header overlay (for vertical/square/portrait formats)
        val cleanHook = config.hookTitle.trim()
        if (cleanHook.isNotEmpty() && config.aspectMode != AspectRatioMode.LANDSCAPE_16_9) {
            val formattedHook = formatHookText(cleanHook)
            val hookOverlay = object : TextOverlay() {
                override fun getText(presentationTimeUs: Long): SpannableString {
                    return SpannableString("  $formattedHook  ").apply {
                        setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setSpan(ForegroundColorSpan(Color.WHITE), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setSpan(BackgroundColorSpan(0xCC0F172A.toInt()), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }

                override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                    return OverlaySettings.Builder()
                        .setBackgroundFrameAnchor(0f, 0.78f)
                        .setOverlayFrameAnchor(0f, 0f)
                        .setScale(1.1f, 1.1f)
                        .build()
                }
            }
            effects.add(OverlayEffect(listOf(hookOverlay)))
        }

        // Burned-in timed captions
        if (config.captions.isNotEmpty()) {
            val style = config.captionStyle
            val captionAnchorY = if (config.aspectMode == AspectRatioMode.LANDSCAPE_16_9) -0.78f else -0.62f
            val captionOverlay = object : TextOverlay() {
                override fun getText(presentationTimeUs: Long): SpannableString {
                    val tSec = presentationTimeUs / 1_000_000f
                    val active = config.captions.firstOrNull { tSec >= it.startSec && tSec <= it.endSec }
                        ?: return SpannableString("")
                    val raw = HinglishTransliterator.transliterate(active.text)
                    val display = if (style.isUppercase) raw.uppercase(Locale.US) else raw
                    return SpannableString("  $display  ").apply {
                        setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setSpan(ForegroundColorSpan(style.textColorArgb), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setSpan(BackgroundColorSpan(style.bgColorArgb), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }

                override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                    return OverlaySettings.Builder()
                        .setBackgroundFrameAnchor(0f, captionAnchorY)
                        .setOverlayFrameAnchor(0f, 0f)
                        .setScale(1.15f, 1.15f)
                        .build()
                }
            }
            effects.add(OverlayEffect(listOf(captionOverlay)))
        }

        return effects
    }

    internal fun computeSmartHorizontalCrop(
        srcRatio: Float,
        targetRatio: Float,
        faceCenterXNorm: Float
    ): Crop {
        val visibleWidthFraction = (targetRatio / srcRatio).coerceIn(0.2f, 1.0f)
        val halfWidthNdc = visibleWidthFraction // NDC spans [-1, 1] -> total width 2.0
        val desiredCenterNdc = (faceCenterXNorm.coerceIn(0f, 1f) * 2f) - 1f
        val clampedCenter = desiredCenterNdc.coerceIn(-1f + halfWidthNdc, 1f - halfWidthNdc)
        val left = (clampedCenter - halfWidthNdc).coerceIn(-1f, 1f)
        val right = (clampedCenter + halfWidthNdc).coerceIn(-1f, 1f)
        return Crop(left, right, -1f, 1f)
    }

    private fun evenInt(v: Int): Int = (v / 2) * 2

    private fun formatHookText(raw: String): String {
        val words = raw.trim().split(Regex("\\s+")).take(7)
        return if (words.size > 4) {
            val mid = (words.size + 1) / 2
            "${words.take(mid).joinToString(" ")}\n${words.drop(mid).joinToString(" ")}"
        } else {
            words.joinToString(" ")
        }
    }

    private fun trimVideoNative(
        inputFile: File,
        outputFile: File,
        startMs: Long,
        endMs: Long
    ) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(inputFile.absolutePath)
            val trackMap = mutableMapOf<Int, Int>()
            var maxBufSize = 256 * 1024

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val retriever = MediaMetadataRetriever()
            runCatching {
                retriever.setDataSource(inputFile.absolutePath)
                val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
                if (rot != null) muxer.setOrientationHint(rot)
            }.also { runCatching { retriever.release() } }

            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    val muxIdx = muxer.addTrack(fmt)
                    trackMap[i] = muxIdx
                    if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        maxBufSize = maxOf(maxBufSize, fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                    }
                    extractor.selectTrack(i)
                }
            }

            require(trackMap.isNotEmpty()) { "No audio or video tracks found" }
            muxer.start()

            if (startMs > 0L) {
                extractor.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val endUs = endMs * 1000L
            val buf = ByteBuffer.allocate(maxBufSize)
            val info = MediaCodec.BufferInfo()

            while (true) {
                val trackIdx = extractor.sampleTrackIndex
                if (trackIdx < 0) break
                val pts = extractor.sampleTime
                if (pts > endUs) break

                val size = extractor.readSampleData(buf, 0)
                if (size < 0) break

                val muxIdx = trackMap[trackIdx]
                if (muxIdx != null) {
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = (pts - startMs * 1000L).coerceAtLeast(0L)
                    info.flags = extractor.sampleFlags
                    muxer.writeSampleData(muxIdx, buf, info)
                }
                extractor.advance()
            }
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun extractAacM4aNative(inputFile: File, outputFile: File) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(inputFile.absolutePath)
            var audioIdx = -1
            var audioFmt: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioIdx = i
                    audioFmt = fmt
                    break
                }
            }
            require(audioIdx >= 0 && audioFmt != null) { "No audio track found in video" }
            extractor.selectTrack(audioIdx)
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxTrack = muxer.addTrack(audioFmt)
            muxer.start()

            val buf = ByteBuffer.allocate(256 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val size = extractor.readSampleData(buf, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                info.flags = extractor.sampleFlags
                muxer.writeSampleData(muxTrack, buf, info)
                extractor.advance()
            }
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun writeWavFromPcm16k(pcmFile: File, wavFile: File) {
        val pcmSize = pcmFile.length().toInt()
        val byteRate = 16_000 * 2
        val header = ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcmSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1.toShort()) // PCM
            putShort(1.toShort()) // Mono
            putInt(16_000)
            putInt(byteRate)
            putShort(2.toShort())
            putShort(16.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmSize)
        }.array()

        FileOutputStream(wavFile).use { out ->
            out.write(header)
            FileInputStream(pcmFile).use { input -> input.copyTo(out) }
            out.flush()
        }
    }

    private class FadeRgbMatrixEffect(
        private val totalDurationUs: Long,
        private val fadeDurationUs: Long
    ) : RgbMatrix {
        override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
            val fadeInFactor = if (presentationTimeUs < fadeDurationUs) {
                (presentationTimeUs.toFloat() / fadeDurationUs.toFloat()).coerceIn(0f, 1f)
            } else 1f

            val remaining = totalDurationUs - presentationTimeUs
            val fadeOutFactor = if (remaining < fadeDurationUs) {
                (remaining.toFloat() / fadeDurationUs.toFloat()).coerceIn(0f, 1f)
            } else 1f

            val gain = minOf(fadeInFactor, fadeOutFactor)
            return floatArrayOf(
                gain, 0f, 0f, 0f,
                0f, gain, 0f, 0f,
                0f, 0f, gain, 0f,
                0f, 0f, 0f, 1f
            )
        }
    }
}
