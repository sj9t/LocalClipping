package com.localclipping.app

import com.localclipping.app.ai.AudioTimelineMetrics
import com.localclipping.app.ai.FrameVisualSample
import com.localclipping.app.ai.HighlightRanker
import com.localclipping.app.ai.VisualTimelineMetrics
import com.localclipping.app.data.CaptionSegment
import com.localclipping.app.network.HeatmapPeak
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class HighlightRankerTest {

    @Test
    fun `ranks peak window highest and enforces non-overlapping clips`() {
        val durationSec = 90
        val energy = MutableList(durationSec) { 0.15f }
        val speech = MutableList(durationSec) { 0.2f }
        // Strong peak around 40s..55s
        for (i in 40..55) {
            energy[i] = 0.95f
            speech[i] = 0.90f
        }
        // Secondary peak around 10s..20s
        for (i in 10..20) {
            energy[i] = 0.70f
            speech[i] = 0.65f
        }

        val visualSamples = listOf(
            FrameVisualSample(42_000L, 0.45f, 1, 0.35f, "Studio / Podcast"),
            FrameVisualSample(45_000L, 0.35f, 1, 0.38f, "Studio / Podcast")
        )
        val captions = listOf(
            CaptionSegment("breaking down the biggest reveal right now", 41f, 46f)
        )
        val heatmap = listOf(
            HeatmapPeak(42_000L, 5_000L, 0.96)
        )

        val ranker = HighlightRanker()
        val candidates = ranker.rankHighlights(
            durationMs = durationSec * 1000L,
            targetClipDurationMs = 15_000L,
            maxClips = 3,
            audioMetrics = AudioTimelineMetrics(energy, speech, emptyList()),
            visualMetrics = VisualTimelineMetrics(visualSamples, listOf(42_000L)),
            captions = captions,
            heatmapPeaks = heatmap,
            baseTitle = "Tech Podcast"
        )

        assertEquals(3, candidates.size)
        val best = candidates.maxByOrNull { it.score }!!
        assertTrue("Highest ranked clip should cover the 40s peak", best.startMs in 30_000L..45_000L)
        assertTrue("Smart title should pull transcript snippet", best.title.contains("Breaking", ignoreCase = true))

        // Verify non-overlapping spacing
        for (i in 0 until candidates.size - 1) {
            val gap = abs(candidates[i + 1].startMs - candidates[i].startMs)
            assertTrue("Candidates must be non-overlapping, gap=$gap", gap >= 12_000L)
        }
    }
}
