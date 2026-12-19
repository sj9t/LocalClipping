package com.localclipping.app.ai

import com.localclipping.app.data.CaptionSegment
import com.localclipping.app.data.ClipCandidate
import com.localclipping.app.network.HeatmapPeak
import java.util.Locale
import kotlin.math.abs

/**
 * Multi-signal highlight ranker & automatic clip title generator.
 * Combines audio energy/excitement, speech activity, scene-cut dynamics,
 * face presence, and optional YouTube heatmap peaks into ranked non-overlapping clips.
 */
class HighlightRanker {

    fun rankHighlights(
        durationMs: Long,
        targetClipDurationMs: Long,
        maxClips: Int,
        audioMetrics: AudioTimelineMetrics,
        visualMetrics: VisualTimelineMetrics,
        captions: List<CaptionSegment> = emptyList(),
        heatmapPeaks: List<HeatmapPeak> = emptyList(),
        baseTitle: String = "Video"
    ): List<ClipCandidate> {
        if (durationMs <= 0L) return emptyList()
        val clipDurMs = targetClipDurationMs.coerceIn(5_000L, durationMs)
        val count = maxClips.coerceIn(1, 5)

        val totalSec = (durationMs / 1000L).toInt().coerceAtLeast(1)
        val windowSec = (clipDurMs / 1000L).toInt().coerceAtLeast(5)
        val stepSec = if (totalSec <= windowSec) 1 else (windowSec / 3).coerceIn(3, 10)

        data class ScoredWindow(
            val startMs: Long,
            val endMs: Long,
            val score: Int,
            val signals: List<String>,
            val faceCenterX: Float,
            val sceneTags: List<String>,
            val reason: String
        )

        val scoredWindows = mutableListOf<ScoredWindow>()
        var s = 0
        while (s == 0 || s + windowSec <= totalSec) {
            val wStartMs = s * 1000L
            val wEndMs = (wStartMs + clipDurMs).coerceAtMost(durationMs)

            // 1. Audio energy & excitement peak (0..35)
            val audioSlice = if (audioMetrics.perSecondEnergy.isNotEmpty()) {
                val endIdx = (s + windowSec).coerceAtMost(audioMetrics.perSecondEnergy.size)
                val startIdx = s.coerceAtMost(endIdx - 1).coerceAtLeast(0)
                audioMetrics.perSecondEnergy.subList(startIdx, endIdx)
            } else emptyList()

            val avgEnergy = if (audioSlice.isNotEmpty()) audioSlice.average().toFloat() else 0.3f
            val peakEnergy = audioSlice.maxOrNull() ?: 0.3f
            val audioScore = ((avgEnergy * 0.6f + peakEnergy * 0.4f) * 35f).toInt().coerceIn(0, 35)

            // 2. Speech density (0..25)
            val speechSlice = if (audioMetrics.perSecondSpeechProb.isNotEmpty()) {
                val endIdx = (s + windowSec).coerceAtMost(audioMetrics.perSecondSpeechProb.size)
                val startIdx = s.coerceAtMost(endIdx - 1).coerceAtLeast(0)
                audioMetrics.perSecondSpeechProb.subList(startIdx, endIdx)
            } else emptyList()
            val speechRatio = if (speechSlice.isNotEmpty()) speechSlice.average().toFloat() else 0.25f
            val speechScore = (speechRatio * 25f).toInt().coerceIn(0, 25)

            // 3. Visual scene cuts & motion (0..20)
            val frameSamplesInWindow = visualMetrics.samples.filter { it.timestampMs in wStartMs..wEndMs }
            val cutsInWindow = visualMetrics.sceneCutTimesMs.count { it in wStartMs..wEndMs }
            val avgMotion = if (frameSamplesInWindow.isNotEmpty()) {
                frameSamplesInWindow.map { it.lumaDiffScore }.average().toFloat()
            } else 0.1f
            val visualScore = ((cutsInWindow * 5f + avgMotion * 30f)).toInt().coerceIn(0, 20)

            // 4. Face focus score (0..15)
            val faceSamples = frameSamplesInWindow.filter { it.faceCount > 0 }
            val facePresence = if (frameSamplesInWindow.isNotEmpty()) {
                faceSamples.size.toFloat() / frameSamplesInWindow.size.toFloat()
            } else 0f
            val faceScore = (facePresence * 15f).toInt().coerceIn(0, 15)
            val avgFaceX = if (faceSamples.isNotEmpty()) {
                faceSamples.map { it.faceCenterXNorm }.average().toFloat().coerceIn(0.15f, 0.85f)
            } else 0.5f

            // 5. Optional YouTube Heatmap boost (0..20)
            val heatmapBoost = heatmapPeaks
                .filter { it.startMs in wStartMs..wEndMs }
                .maxOfOrNull { (it.intensity * 20.0).toInt() } ?: 0

            val totalScore = (audioScore + speechScore + visualScore + faceScore + heatmapBoost)
                .coerceIn(15, 100)

            val signals = mutableListOf<String>()
            if (audioScore >= 18) signals.add("Audio Peak")
            if (speechScore >= 14) signals.add("Speech Active")
            if (cutsInWindow >= 1 || visualScore >= 10) signals.add("Dynamic Cuts")
            if (facePresence >= 0.4f) signals.add("Face Focus")
            if (heatmapBoost >= 10) signals.add("Most Replayed")
            if (signals.isEmpty()) signals.add("Balanced Segment")

            val sceneTags = frameSamplesInWindow.mapNotNull { it.sceneTag }.distinct().take(2)
            val reasonText = "${signals.joinToString(" • ")} (${formatClock(wStartMs)}–${formatClock(wEndMs)})"

            scoredWindows.add(
                ScoredWindow(
                    startMs = wStartMs,
                    endMs = wEndMs,
                    score = totalScore,
                    signals = signals,
                    faceCenterX = avgFaceX,
                    sceneTags = sceneTags,
                    reason = reasonText
                )
            )

            if (s + windowSec >= totalSec) break
            s += stepSec
        }

        // Select top non-overlapping candidates
        val minSpacingMs = (clipDurMs * 0.85f).toLong().coerceAtLeast(10_000L)
        val chosen = mutableListOf<ScoredWindow>()
        for (cand in scoredWindows.sortedByDescending { it.score }) {
            val overlaps = chosen.any { abs(it.startMs - cand.startMs) < minSpacingMs }
            if (!overlaps) {
                chosen.add(cand)
                if (chosen.size >= count) break
            }
        }

        // Guarantee at least 1 candidate even on very short videos
        if (chosen.isEmpty()) {
            chosen.add(
                ScoredWindow(
                    startMs = 0L,
                    endMs = clipDurMs,
                    score = 70,
                    signals = listOf("Full Clip"),
                    faceCenterX = 0.5f,
                    sceneTags = emptyList(),
                    reason = "Selected clip (${formatClock(0L)}–${formatClock(clipDurMs)})"
                )
            )
        }

        return chosen.sortedBy { it.startMs }.mapIndexed { idx, w ->
            val windowCaptions = captions.filter {
                val cStartMs = (it.startSec * 1000f).toLong()
                cStartMs in w.startMs..w.endMs
            }
            val smartTitle = generateSmartTitle(
                index = idx + 1,
                baseTitle = baseTitle,
                captions = windowCaptions,
                sceneTags = w.sceneTags,
                signals = w.signals
            )
            val hook = generateHookHeader(smartTitle, w.sceneTags, w.signals)
            ClipCandidate(
                index = idx + 1,
                startMs = w.startMs,
                endMs = w.endMs,
                score = w.score,
                title = smartTitle,
                hookTitle = hook,
                reason = w.reason,
                signals = w.signals,
                faceCenterXNorm = w.faceCenterX,
                sceneTags = w.sceneTags,
                selectedForBatch = true
            )
        }
    }

    internal fun generateSmartTitle(
        index: Int,
        baseTitle: String,
        captions: List<CaptionSegment>,
        sceneTags: List<String>,
        signals: List<String>
    ): String {
        val transcriptWords = captions
            .flatMap { it.text.split(" ") }
            .map { it.replace(Regex("[^A-Za-z0-9'-]"), "").trim() }
            .filter { it.length >= 4 }

        if (transcriptWords.size >= 3) {
            val snippet = transcriptWords.take(5).joinToString(" ")
            return "Clip #$index: ${snippet.replaceFirstChar { it.uppercase() }}"
        }
        val tagPart = sceneTags.firstOrNull() ?: signals.firstOrNull() ?: "Highlight"
        val cleanBase = baseTitle.take(24).trim().ifBlank { "Video" }
        return "$cleanBase • $tagPart #$index"
    }

    private fun generateHookHeader(
        smartTitle: String,
        sceneTags: List<String>,
        signals: List<String>
    ): String {
        val cleaned = smartTitle
            .replace(Regex("^Clip #\\d+:\\s*"), "")
            .replace(Regex("\\s*#\\d+$"), "")
            .trim()
        if (cleaned.length in 6..36) return cleaned.uppercase(Locale.US)
        val tag = sceneTags.firstOrNull() ?: signals.firstOrNull() ?: "HIGHLIGHT"
        return tag.uppercase(Locale.US)
    }

    private fun formatClock(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d", m, s)
    }
}
