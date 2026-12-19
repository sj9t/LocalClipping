package com.localclipping.app.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.exp

data class FaceDetectionResult(
    val faceCount: Int,
    val maxConfidence: Float,
    val primaryCenterXNorm: Float // 0f..1f
)

data class SceneTagResult(
    val label: String,
    val confidence: Float
)

/**
 * Real on-device ONNX Runtime inference wrapper for open-weight models:
 * - Silero VAD v5 ([1, 512], state [2, 1, 128], sr=16000)
 * - UltraFace-RFB-320 ([1, 3, 240, 320] -> scores [1, 4420, 2], boxes [1, 4420, 4])
 * - MobileNetV2-12 ([1, 3, 224, 224] -> logits [1, 1000])
 */
class OnnxModelRunner(private val context: Context) {
    companion object {
        private const val TAG = "OnnxModelRunner"
        private val IMAGENET_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val IMAGENET_STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    }

    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private var vadSession: OrtSession? = null
    private var faceSession: OrtSession? = null
    private var sceneSession: OrtSession? = null
    private var loadedVadPath: String? = null
    private var loadedFacePath: String? = null
    private var loadedScenePath: String? = null

    private val synsetLabels: List<String> by lazy {
        runCatching {
            context.assets.open("imagenet_synset.txt").bufferedReader().useLines { lines ->
                lines.map { line ->
                    val spaceIdx = line.indexOf(' ')
                    val raw = if (spaceIdx > 0) line.substring(spaceIdx + 1) else line
                    raw.substringBefore(',').trim()
                }.toList()
            }
        }.getOrDefault(emptyList())
    }

    private fun getOrCreateSession(
        file: File,
        current: OrtSession?,
        currentPath: String?,
        assign: (OrtSession?, String?) -> Unit
    ): OrtSession? {
        if (!file.exists()) return null
        if (current != null && currentPath == file.absolutePath) return current
        runCatching { current?.close() }
        return try {
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
            }
            val session = env.createSession(file.absolutePath, opts)
            assign(session, file.absolutePath)
            session
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open ONNX session ${file.name}: ${e.message}")
            assign(null, null)
            null
        }
    }

    /**
     * Runs Silero VAD v5 over 16kHz float samples ([-1f, 1f]) in 512-sample chunks.
     * Returns per-chunk speech probabilities (each chunk = 32 ms).
     */
    fun runSileroVad(vadModelFile: File, pcm16kFloats: FloatArray): List<Float>? {
        val session = getOrCreateSession(vadModelFile, vadSession, loadedVadPath) { s, p ->
            vadSession = s
            loadedVadPath = p
        } ?: return null

        val chunkSize = 512
        if (pcm16kFloats.size < chunkSize) return emptyList()

        val probs = ArrayList<Float>(pcm16kFloats.size / chunkSize)
        var stateData = FloatArray(2 * 1 * 128)
        val srTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(16_000L)), longArrayOf())

        try {
            var offset = 0
            while (offset + chunkSize <= pcm16kFloats.size) {
                val slice = pcm16kFloats.copyOfRange(offset, offset + chunkSize)
                val inputTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(slice), longArrayOf(1, chunkSize.toLong()))
                val stateTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(stateData), longArrayOf(2, 1, 128))

                session.run(
                    mapOf(
                        "input" to inputTensor,
                        "state" to stateTensor,
                        "sr" to srTensor
                    )
                ).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val outArr = result[0].value as? Array<FloatArray>
                    val prob = outArr?.getOrNull(0)?.getOrNull(0) ?: 0f
                    probs.add(prob.coerceIn(0f, 1f))

                    @Suppress("UNCHECKED_CAST")
                    val nextState = result[1].value as? Array<Array<FloatArray>>
                    if (nextState != null && nextState.size == 2) {
                        var k = 0
                        for (a in 0 until 2) {
                            val row = nextState[a][0]
                            for (b in row.indices) {
                                stateData[k++] = row[b]
                            }
                        }
                    }
                }
                inputTensor.close()
                stateTensor.close()
                offset += chunkSize
            }
            return probs
        } catch (e: Exception) {
            Log.e(TAG, "Silero VAD inference failed: ${e.message}")
            return null
        } finally {
            runCatching { srTensor.close() }
        }
    }

    /**
     * Runs UltraFace-RFB-320 on a Bitmap frame.
     * Input: [1, 3, 240, 320] normalized via (pixel - 127f) / 128f.
     */
    fun detectFaces(faceModelFile: File, bitmap: Bitmap, confidenceThreshold: Float = 0.60f): FaceDetectionResult? {
        val session = getOrCreateSession(faceModelFile, faceSession, loadedFacePath) { s, p ->
            faceSession = s
            loadedFacePath = p
        } ?: return null

        val w = 320
        val h = 240
        val resized = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val pixels = IntArray(w * h)
        resized.getPixels(pixels, 0, w, 0, 0, w, h)
        if (resized != bitmap) resized.recycle()

        val nchw = FloatArray(3 * h * w)
        val planeSize = h * w
        for (i in pixels.indices) {
            val px = pixels[i]
            val r = ((px shr 16) and 0xFF)
            val g = ((px shr 8) and 0xFF)
            val b = (px and 0xFF)
            nchw[i] = (r - 127f) / 128f
            nchw[planeSize + i] = (g - 127f) / 128f
            nchw[2 * planeSize + i] = (b - 127f) / 128f
        }

        return try {
            val inputTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(nchw), longArrayOf(1, 3, h.toLong(), w.toLong()))
            inputTensor.use { tensor ->
                session.run(mapOf("input" to tensor)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val scores = (result["scores"].get().value as Array<Array<FloatArray>>)[0]
                    @Suppress("UNCHECKED_CAST")
                    val boxes = (result["boxes"].get().value as Array<Array<FloatArray>>)[0]

                    var count = 0
                    var bestConf = 0f
                    var bestCenterX = 0.5f

                    for (i in scores.indices) {
                        val conf = scores[i][1]
                        if (conf >= confidenceThreshold) {
                            count++
                            if (conf > bestConf) {
                                bestConf = conf
                                val x1 = boxes[i][0].coerceIn(0f, 1f)
                                val x2 = boxes[i][2].coerceIn(0f, 1f)
                                bestCenterX = ((x1 + x2) * 0.5f).coerceIn(0.15f, 0.85f)
                            }
                        }
                    }
                    FaceDetectionResult(count, bestConf, bestCenterX)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "UltraFace inference failed: ${e.message}")
            null
        }
    }

    /**
     * Runs MobileNetV2-12 on a Bitmap frame to extract top semantic scene/object tags.
     */
    fun classifyScene(sceneModelFile: File, bitmap: Bitmap): SceneTagResult? {
        val session = getOrCreateSession(sceneModelFile, sceneSession, loadedScenePath) { s, p ->
            sceneSession = s
            loadedScenePath = p
        } ?: return null

        val size = 224
        val resized = Bitmap.createScaledBitmap(bitmap, size, size, true)
        val pixels = IntArray(size * size)
        resized.getPixels(pixels, 0, size, 0, 0, size, size)
        if (resized != bitmap) resized.recycle()

        val nchw = FloatArray(3 * size * size)
        val planeSize = size * size
        for (i in pixels.indices) {
            val px = pixels[i]
            val r = ((px shr 16) and 0xFF) / 255f
            val g = ((px shr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f
            nchw[i] = (r - IMAGENET_MEAN[0]) / IMAGENET_STD[0]
            nchw[planeSize + i] = (g - IMAGENET_MEAN[1]) / IMAGENET_STD[1]
            nchw[2 * planeSize + i] = (b - IMAGENET_MEAN[2]) / IMAGENET_STD[2]
        }

        return try {
            val inputTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(nchw), longArrayOf(1, 3, size.toLong(), size.toLong()))
            inputTensor.use { tensor ->
                session.run(mapOf("input" to tensor)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val logits = (result[0].value as Array<FloatArray>)[0]
                    val probs = softmax(logits)
                    var bestIdx = 0
                    var bestProb = -1f
                    for (i in probs.indices) {
                        if (probs[i] > bestProb) {
                            bestProb = probs[i]
                            bestIdx = i
                        }
                    }
                    val rawLabel = synsetLabels.getOrNull(bestIdx) ?: "Scene #$bestIdx"
                    SceneTagResult(mapToFriendlyCategory(rawLabel), bestProb)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "MobileNetV2 inference failed: ${e.message}")
            null
        }
    }

    private fun softmax(logits: FloatArray): FloatArray {
        val maxVal = logits.maxOrNull() ?: 0f
        val exps = FloatArray(logits.size)
        var sum = 0.0
        for (i in logits.indices) {
            val v = exp((logits[i] - maxVal).toDouble())
            exps[i] = v.toFloat()
            sum += v
        }
        val denom = sum.toFloat().coerceAtLeast(1e-6f)
        for (i in exps.indices) exps[i] /= denom
        return exps
    }

    internal fun mapToFriendlyCategory(synsetLabel: String): String {
        val l = synsetLabel.lowercase()
        return when {
            l.contains("microphone") || l.contains("studio") || l.contains("acoustic") -> "Studio / Podcast"
            l.contains("stage") || l.contains("guitar") || l.contains("drum") || l.contains("piano") -> "Music / Stage"
            l.contains("monitor") || l.contains("screen") || l.contains("laptop") || l.contains("joystick") -> "Tech / Gaming"
            l.contains("ball") || l.contains("racket") || l.contains("ski") || l.contains("stadium") -> "Sports / Action"
            l.contains("mountain") || l.contains("beach") || l.contains("valley") || l.contains("forest") -> "Outdoors"
            l.contains("pizza") || l.contains("burger") || l.contains("espresso") || l.contains("plate") -> "Food / Kitchen"
            l.contains("car") || l.contains("motorcycle") || l.contains("racer") || l.contains("street") -> "Street / Auto"
            else -> synsetLabel.replaceFirstChar { it.uppercase() }
        }
    }

    fun close() {
        runCatching { vadSession?.close() }
        runCatching { faceSession?.close() }
        runCatching { sceneSession?.close() }
        vadSession = null
        faceSession = null
        sceneSession = null
        loadedVadPath = null
        loadedFacePath = null
        loadedScenePath = null
    }
}
