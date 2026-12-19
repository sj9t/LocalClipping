package com.localclipping.app.ai

import com.localclipping.app.data.SilenceInterval
import java.io.File
import java.io.FileInputStream
import kotlin.math.log10
import kotlin.math.sqrt

data class AudioTimelineMetrics(
    val perSecondEnergy: List<Float>, // normalized 0f..1f per second
    val perSecondSpeechProb: List<Float>, // 0f..1f per second
    val silenceIntervals: List<SilenceInterval>
)

/**
 * Pure-Kotlin 16kHz PCM audio signal analyzer + optional Silero VAD v5 integration.
 * Detects RMS energy peaks and silence/dead-space intervals cleanly offline.
 */
class AudioAnalyzer {
    companion object {
        const val SAMPLE_RATE = 16_000
    }

    fun analyzePcmFile(
        pcmFile: File,
        sileroVadFile: File? = null,
        onnxRunner: OnnxModelRunner? = null,
        silenceThresholdDb: Float = -36f,
        minSilenceDurationMs: Long = 750L
    ): AudioTimelineMetrics {
        if (!pcmFile.exists() || pcmFile.length() < 3200L) {
            return AudioTimelineMetrics(emptyList(), emptyList(), emptyList())
        }

        val samples = readPcm16LeAsFloats(pcmFile)
        return analyzeSamples(
            samples = samples,
            sileroVadFile = sileroVadFile,
            onnxRunner = onnxRunner,
            silenceThresholdDb = silenceThresholdDb,
            minSilenceDurationMs = minSilenceDurationMs
        )
    }

    fun analyzeSamples(
        samples: FloatArray,
        sileroVadFile: File? = null,
        onnxRunner: OnnxModelRunner? = null,
        silenceThresholdDb: Float = -36f,
        minSilenceDurationMs: Long = 750L
    ): AudioTimelineMetrics {
        if (samples.isEmpty()) return AudioTimelineMetrics(emptyList(), emptyList(), emptyList())

        val frameSamples = SAMPLE_RATE / 10 // 100ms frames
        val frameCount = samples.size / frameSamples
        if (frameCount == 0) return AudioTimelineMetrics(emptyList(), emptyList(), emptyList())

        val frameDb = FloatArray(frameCount)
        val frameEnergy = FloatArray(frameCount)
        for (f in 0 until frameCount) {
            val start = f * frameSamples
            var sumSq = 0.0
            for (i in start until start + frameSamples) {
                val s = samples[i].toDouble()
                sumSq += s * s
            }
            val rms = sqrt(sumSq / frameSamples).toFloat().coerceAtLeast(1e-6f)
            frameEnergy[f] = rms
            frameDb[f] = (20.0 * log10(rms.toDouble())).toFloat()
        }

        val maxEnergy = frameEnergy.maxOrNull()?.coerceAtLeast(1e-4f) ?: 1f

        // Optional neural Silero VAD probabilities (32ms chunks -> aggregated per 100ms and 1s)
        val vadChunkProbs = if (sileroVadFile != null && onnxRunner != null && sileroVadFile.exists()) {
            onnxRunner.runSileroVad(sileroVadFile, samples)
        } else {
            null
        }

        val totalSeconds = (samples.size / SAMPLE_RATE).coerceAtLeast(1)
        val perSecEnergy = MutableList(totalSeconds) { 0f }
        val perSecSpeech = MutableList(totalSeconds) { 0f }

        for (sec in 0 until totalSeconds) {
            val fStart = (sec * 10).coerceAtMost(frameCount - 1)
            val fEnd = ((sec + 1) * 10).coerceAtMost(frameCount)
            var sumE = 0f
            var activeFrames = 0
            for (f in fStart until fEnd) {
                sumE += frameEnergy[f] / maxEnergy
                if (frameDb[f] > silenceThresholdDb) activeFrames++
            }
            val span = (fEnd - fStart).coerceAtLeast(1)
            perSecEnergy[sec] = (sumE / span).coerceIn(0f, 1f)

            if (vadChunkProbs != null && vadChunkProbs.isNotEmpty()) {
                val cStart = ((sec * SAMPLE_RATE) / 512).coerceIn(0, vadChunkProbs.lastIndex)
                val cEnd = (((sec + 1) * SAMPLE_RATE) / 512).coerceIn(cStart + 1, vadChunkProbs.size)
                var sumP = 0f
                for (c in cStart until cEnd) sumP += vadChunkProbs[c]
                perSecSpeech[sec] = (sumP / (cEnd - cStart).coerceAtLeast(1)).coerceIn(0f, 1f)
            } else {
                perSecSpeech[sec] = (activeFrames.toFloat() / span).coerceIn(0f, 1f)
            }
        }

        // Detect silence intervals (100ms resolution)
        val silenceIntervals = detectSilenceIntervals(
            frameDb = frameDb,
            vadChunkProbs = vadChunkProbs,
            silenceThresholdDb = silenceThresholdDb,
            minSilenceDurationMs = minSilenceDurationMs
        )

        return AudioTimelineMetrics(
            perSecondEnergy = perSecEnergy,
            perSecondSpeechProb = perSecSpeech,
            silenceIntervals = silenceIntervals
        )
    }

    internal fun detectSilenceIntervals(
        frameDb: FloatArray,
        vadChunkProbs: List<Float>?,
        silenceThresholdDb: Float,
        minSilenceDurationMs: Long
    ): List<SilenceInterval> {
        val frameMs = 100L
        val results = mutableListOf<SilenceInterval>()
        var silenceStartFrame = -1

        for (f in frameDb.indices) {
            val isEnergySilent = frameDb[f] < silenceThresholdDb
            val isVadSilent = if (vadChunkProbs != null && vadChunkProbs.isNotEmpty()) {
                val cIdx = ((f * 1600) / 512).coerceIn(0, vadChunkProbs.lastIndex)
                vadChunkProbs[cIdx] < 0.25f
            } else {
                true
            }
            val silent = isEnergySilent && isVadSilent

            if (silent && silenceStartFrame < 0) {
                silenceStartFrame = f
            } else if (!silent && silenceStartFrame >= 0) {
                val rawStartMs = silenceStartFrame * frameMs
                val rawEndMs = f * frameMs
                if (rawEndMs - rawStartMs >= minSilenceDurationMs) {
                    // Pad 120ms inside edges so word onsets/releases aren't clipped
                    val paddedStart = rawStartMs + 120L
                    val paddedEnd = rawEndMs - 120L
                    if (paddedEnd - paddedStart >= 250L) {
                        results.add(SilenceInterval(paddedStart, paddedEnd))
                    }
                }
                silenceStartFrame = -1
            }
        }

        if (silenceStartFrame >= 0) {
            val rawStartMs = silenceStartFrame * frameMs
            val rawEndMs = frameDb.size * frameMs
            if (rawEndMs - rawStartMs >= minSilenceDurationMs) {
                val paddedStart = rawStartMs + 120L
                val paddedEnd = rawEndMs - 120L
                if (paddedEnd - paddedStart >= 250L) {
                    results.add(SilenceInterval(paddedStart, paddedEnd))
                }
            }
        }
        return results
    }

    /**
     * Converts silence intervals inside [windowStartMs, windowEndMs] into kept non-silent segments.
     */
    fun computeKeepSegments(
        windowStartMs: Long,
        windowEndMs: Long,
        silenceIntervals: List<SilenceInterval>
    ): List<LongRange> {
        if (windowEndMs <= windowStartMs) return emptyList()
        val relevant = silenceIntervals
            .filter { it.endMs > windowStartMs && it.startMs < windowEndMs }
            .sortedBy { it.startMs }

        if (relevant.isEmpty()) return listOf(windowStartMs..windowEndMs)

        val kept = mutableListOf<LongRange>()
        var cursor = windowStartMs
        for (silence in relevant) {
            val sStart = silence.startMs.coerceIn(windowStartMs, windowEndMs)
            val sEnd = silence.endMs.coerceIn(windowStartMs, windowEndMs)
            if (sStart - cursor >= 250L) {
                kept.add(cursor..sStart)
            }
            if (sEnd > cursor) {
                cursor = sEnd
            }
        }
        if (windowEndMs - cursor >= 250L) {
            kept.add(cursor..windowEndMs)
        }
        return if (kept.isEmpty()) listOf(windowStartMs..windowEndMs) else kept
    }

    private fun readPcm16LeAsFloats(pcmFile: File): FloatArray {
        val totalSamples = (pcmFile.length() / 2L).toInt().coerceAtMost(SAMPLE_RATE * 60 * 30) // cap 30m in RAM
        val floats = FloatArray(totalSamples)
        val buf = ByteArray(16 * 1024)
        var outIdx = 0

        FileInputStream(pcmFile).use { fis ->
            while (outIdx < totalSamples) {
                val read = fis.read(buf)
                if (read <= 0) break
                val pairs = read / 2
                for (i in 0 until pairs) {
                    if (outIdx >= totalSamples) break
                    val lo = buf[i * 2].toInt() and 0xFF
                    val hi = buf[i * 2 + 1].toInt()
                    val sample = ((hi shl 8) or lo).toShort()
                    floats[outIdx++] = sample / 32768.0f
                }
            }
        }
        return if (outIdx == totalSamples) floats else floats.copyOf(outIdx)
    }
}
