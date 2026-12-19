package com.localclipping.app

import com.localclipping.app.ai.AudioAnalyzer
import com.localclipping.app.data.SilenceInterval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioAnalyzerTest {

    @Test
    fun `detects silence gaps between loud tone bursts`() {
        val sr = AudioAnalyzer.SAMPLE_RATE
        val totalSeconds = 6
        val samples = FloatArray(sr * totalSeconds)

        // 0s..2s loud tone, 2s..4s silence, 4s..6s loud tone
        for (i in 0 until sr * 2) {
            samples[i] = (0.5 * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
        }
        for (i in (sr * 4) until (sr * 6)) {
            samples[i] = (0.6 * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
        }

        val analyzer = AudioAnalyzer()
        val metrics = analyzer.analyzeSamples(samples, silenceThresholdDb = -35f, minSilenceDurationMs = 700L)

        assertEquals(6, metrics.perSecondEnergy.size)
        assertTrue("Expected at least one silence interval", metrics.silenceIntervals.isNotEmpty())
        val gap = metrics.silenceIntervals.first()
        assertTrue("Gap start should be near 2000ms, was ${gap.startMs}", gap.startMs in 1900L..2300L)
        assertTrue("Gap end should be near 4000ms, was ${gap.endMs}", gap.endMs in 3700L..4100L)
    }

    @Test
    fun `computeKeepSegments splits window around silence intervals`() {
        val analyzer = AudioAnalyzer()
        val silences = listOf(
            SilenceInterval(2_000L, 4_000L),
            SilenceInterval(7_000L, 8_500L)
        )

        val kept = analyzer.computeKeepSegments(0L, 10_000L, silences)
        assertEquals(3, kept.size)
        assertEquals(0L..2_000L, kept[0])
        assertEquals(4_000L..7_000L, kept[1])
        assertEquals(8_500L..10_000L, kept[2])
    }
}
