package com.localclipping.app.ai

import android.graphics.Bitmap
import android.media.FaceDetector
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

data class FrameVisualSample(
    val timestampMs: Long,
    val lumaDiffScore: Float, // 0f..1f scene cut / motion strength
    val faceCount: Int,
    val faceCenterXNorm: Float,
    val sceneTag: String?
)

data class VisualTimelineMetrics(
    val samples: List<FrameVisualSample>,
    val sceneCutTimesMs: List<Long>
)

/**
 * Samples video frames locally to compute scene-cut transitions, visual motion,
 * face presence & horizontal focal position (UltraFace ONNX or Android FaceDetector),
 * and semantic scene tags (MobileNetV2 ONNX when installed).
 */
class SceneDetector(
    private val onnxRunner: OnnxModelRunner? = null
) {
    companion object {
        private const val TAG = "SceneDetector"
        private const val SCENE_CUT_THRESHOLD = 0.28f
    }

    suspend fun analyzeVideoFrames(
        videoFile: File,
        durationMs: Long,
        ultraFaceModel: File? = null,
        sceneModel: File? = null,
        maxSamples: Int = 45
    ): VisualTimelineMetrics = withContext(Dispatchers.Default) {
        if (!videoFile.exists() || durationMs <= 0L) {
            return@withContext VisualTimelineMetrics(emptyList(), emptyList())
        }

        val retriever = MediaMetadataRetriever()
        val samples = mutableListOf<FrameVisualSample>()
        val sceneCuts = mutableListOf<Long>()

        try {
            retriever.setDataSource(videoFile.absolutePath)
            val stepMs = (durationMs / maxSamples.coerceAtLeast(1)).coerceAtLeast(1500L)
            var prevHist: FloatArray? = null
            var tMs = 500L
            var sampleIdx = 0

            while (tMs < durationMs) {
                val bmp = extractThumbnailFrame(retriever, tMs * 1000L)
                if (bmp != null) {
                    val hist = computeLumaHistogram(bmp)
                    val diff = prevHist?.let { histogramDiff(it, hist) } ?: 0f
                    prevHist = hist

                    if (diff >= SCENE_CUT_THRESHOLD) {
                        sceneCuts.add(tMs)
                    }

                    // Run face detection (UltraFace ONNX preferred, Android FaceDetector fallback)
                    val faceRes = if (ultraFaceModel != null && onnxRunner != null && ultraFaceModel.exists()) {
                        onnxRunner.detectFaces(ultraFaceModel, bmp)
                    } else {
                        detectFacesFallback(bmp)
                    }

                    // Run scene classification every 4th frame when MobileNetV2 is installed
                    val sceneTag = if (
                        sceneModel != null && onnxRunner != null &&
                        sceneModel.exists() && sampleIdx % 4 == 0
                    ) {
                        onnxRunner.classifyScene(sceneModel, bmp)?.label
                    } else {
                        null
                    }

                    samples.add(
                        FrameVisualSample(
                            timestampMs = tMs,
                            lumaDiffScore = diff,
                            faceCount = faceRes?.faceCount ?: 0,
                            faceCenterXNorm = faceRes?.primaryCenterXNorm ?: 0.5f,
                            sceneTag = sceneTag
                        )
                    )
                    bmp.recycle()
                    sampleIdx++
                }
                tMs += stepMs
            }
        } catch (e: Exception) {
            Log.w(TAG, "Frame analysis warning: ${e.message}")
        } finally {
            runCatching { retriever.release() }
        }

        VisualTimelineMetrics(samples, sceneCuts)
    }

    private fun extractThumbnailFrame(retriever: MediaMetadataRetriever, timeUs: Long): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 240)
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { raw ->
                    val scaled = Bitmap.createScaledBitmap(raw, 320, 240, true)
                    if (scaled != raw) raw.recycle()
                    scaled
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun detectFacesFallback(bmp: Bitmap): FaceDetectionResult {
        return try {
            val rgb565 = bmp.copy(Bitmap.Config.RGB_565, false) ?: return FaceDetectionResult(0, 0f, 0.5f)
            val detector = FaceDetector(rgb565.width, rgb565.height, 3)
            val faces = arrayOfNulls<FaceDetector.Face>(3)
            val found = detector.findFaces(rgb565, faces)
            rgb565.recycle()
            if (found <= 0) return FaceDetectionResult(0, 0f, 0.5f)
            val best = faces.filterNotNull().maxByOrNull { it.confidence() }
            val mid = android.graphics.PointF()
            best?.getMidPoint(mid)
            val cx = if (best != null && bmp.width > 0) (mid.x / bmp.width).coerceIn(0.15f, 0.85f) else 0.5f
            FaceDetectionResult(found, best?.confidence() ?: 0.5f, cx)
        } catch (_: Exception) {
            FaceDetectionResult(0, 0f, 0.5f)
        }
    }

    internal fun computeLumaHistogram(bmp: Bitmap): FloatArray {
        val bins = FloatArray(16)
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        for (px in pixels) {
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val luma = (77 * r + 150 * g + 29 * b) shr 8
            val bin = (luma * 15 / 255).coerceIn(0, 15)
            bins[bin] += 1f
        }
        val total = pixels.size.toFloat().coerceAtLeast(1f)
        for (i in bins.indices) bins[i] /= total
        return bins
    }

    internal fun histogramDiff(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var sum = 0f
        for (i in a.indices) {
            sum += abs(a[i] - b[i])
        }
        return (sum * 0.5f).coerceIn(0f, 1f)
    }
}
