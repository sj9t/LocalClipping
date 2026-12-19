package com.localclipping.app.transcription

import android.util.Log
import com.localclipping.app.data.TranscriptResult
import com.localclipping.app.data.TranscriptWord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.FileInputStream

/**
 * Offline speech recognition manager backed by Vosk (Apache-2.0).
 * Produces word-level timestamps for burned-in captions and SRT export.
 */
class TranscriptionManager {
    companion object {
        private const val TAG = "TranscriptionManager"
        private const val SAMPLE_RATE_HZ = 16_000f
        private val jsonParser = Json { ignoreUnknownKeys = true }
    }

    private var voskModel: Model? = null
    private var loadedModelDir: String? = null
    private val audioDecoder = AudioDecoder()

    suspend fun loadModel(modelDir: File): Boolean = withContext(Dispatchers.IO) {
        if (!modelDir.exists() || !modelDir.isDirectory) return@withContext false
        if (loadedModelDir == modelDir.absolutePath && voskModel != null) return@withContext true

        close()
        return@withContext try {
            voskModel = Model(modelDir.absolutePath)
            loadedModelDir = modelDir.absolutePath
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load Vosk model from ${modelDir.absolutePath}: ${e.message}")
            voskModel = null
            loadedModelDir = null
            false
        }
    }

    suspend fun transcribePcmFile(pcmFile: File): TranscriptResult? = withContext(Dispatchers.IO) {
        val model = voskModel ?: return@withContext null
        if (!pcmFile.exists() || pcmFile.length() == 0L) return@withContext null

        var recognizer: Recognizer? = null
        return@withContext try {
            recognizer = Recognizer(model, SAMPLE_RATE_HZ).apply {
                setWords(true)
            }
            val buffer = ByteArray(4096)
            val words = mutableListOf<TranscriptWord>()
            val textParts = mutableListOf<String>()

            FileInputStream(pcmFile).use { fis ->
                while (true) {
                    val read = fis.read(buffer)
                    if (read <= 0) break
                    if (recognizer.acceptWaveForm(buffer, read)) {
                        parseVoskJson(recognizer.result, words, textParts)
                    }
                }
            }
            parseVoskJson(recognizer.finalResult, words, textParts)

            TranscriptResult(
                fullText = textParts.joinToString(" ").trim(),
                words = words
            )
        } catch (e: Exception) {
            Log.e(TAG, "Vosk transcription error: ${e.message}")
            null
        } finally {
            runCatching { recognizer?.close() }
        }
    }

    suspend fun transcribeVideoWindow(
        videoFile: File,
        tempPcmFile: File,
        startMs: Long = 0L,
        endMs: Long = -1L
    ): TranscriptResult? = withContext(Dispatchers.IO) {
        if (voskModel == null) return@withContext null
        val decoded = audioDecoder.decodeToPcm16k(videoFile, tempPcmFile, startMs, endMs)
        if (!decoded) return@withContext null
        return@withContext try {
            transcribePcmFile(tempPcmFile)
        } finally {
            runCatching { tempPcmFile.delete() }
        }
    }

    internal fun parseVoskJson(
        rawJson: String?,
        outWords: MutableList<TranscriptWord>,
        outTexts: MutableList<String>
    ) {
        if (rawJson.isNullOrBlank()) return
        runCatching {
            val obj = jsonParser.parseToJsonElement(rawJson).jsonObject
            val text = obj["text"]?.jsonPrimitive?.content?.trim() ?: ""
            if (text.isNotEmpty()) outTexts.add(text)
            val arr = obj["result"] as? JsonArray ?: return
            for (elem in arr) {
                val item = elem as? JsonObject ?: continue
                val word = item["word"]?.jsonPrimitive?.content?.trim() ?: ""
                val start = item["start"]?.jsonPrimitive?.floatOrNull ?: -1f
                val end = item["end"]?.jsonPrimitive?.floatOrNull ?: -1f
                if (word.isNotEmpty() && start >= 0f && end >= start) {
                    outWords.add(TranscriptWord(word, start, end))
                }
            }
        }
    }

    fun close() {
        runCatching { voskModel?.close() }
        voskModel = null
        loadedModelDir = null
    }
}
