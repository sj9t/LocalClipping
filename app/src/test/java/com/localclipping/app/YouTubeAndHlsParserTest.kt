package com.localclipping.app

import com.localclipping.app.network.HlsLiveClipper
import com.localclipping.app.network.HlsSegment
import com.localclipping.app.network.InnerTubeClient
import com.localclipping.app.network.LiveChatMonitor
import com.localclipping.app.network.YouTubeUrlParser
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeAndHlsParserTest {

    @Test
    fun `url parser extracts video IDs and timestamps across formats`() {
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://youtu.be/dQw4w9WgXcQ?t=1m30s"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://www.youtube.com/live/dQw4w9WgXcQ?feature=share"))
        assertEquals(90, YouTubeUrlParser.extractTimestampSeconds("https://youtu.be/dQw4w9WgXcQ?t=1m30s"))
        assertEquals(125, YouTubeUrlParser.extractTimestampSeconds("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=125"))
    }

    @Test
    fun `hls clipper backtracks sequence numbers when manifest shorter than target`() {
        val clipper = HlsLiveClipper()
        val segments = listOf(
            HlsSegment(2.0, "https://cdn.example.com/hls/sq/100/seg.ts"),
            HlsSegment(2.0, "https://cdn.example.com/hls/sq/101/seg.ts"),
            HlsSegment(2.0, "https://cdn.example.com/hls/sq/102/seg.ts")
        )
        val selected = clipper.selectSegmentsForDuration(segments, targetDurationSec = 10)
        assertEquals(5, selected.size)
        assertTrue(selected.first().url.contains("/sq/98/"))
        assertTrue(selected.last().url.contains("/sq/102/"))
    }

    @Test
    fun `innertube client refuses DRM streams without bypass`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("<html></html>"))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "playabilityStatus": {"status": "OK"},
                      "videoDetails": {"title": "Protected Video", "author": "Test", "lengthSeconds": "120"},
                      "streamingData": {
                        "formats": [
                          {"mimeType": "video/mp4", "url": "https://example.com/v.mp4", "drmFamilies": ["WIDEVINE"]}
                        ]
                      }
                    }
                    """.trimIndent()
                )
            )

            val client = InnerTubeClient(baseUrl = server.url("/").toString().removeSuffix("/"))
            val res = client.fetchPublicStreamInfo("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
            assertTrue("Expected failure on DRM stream", res.isFailure)
            assertTrue(res.exceptionOrNull()?.message?.contains("DRM") == true)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `live chat monitor detects spike and respects cooldown`() {
        val monitor = LiveChatMonitor()
        val now = 1_000_000L
        val quiet = monitor.computeStats(newComments = 1, nowMs = now)
        assertFalse(quiet.isSpike)

        val spike = monitor.computeStats(newComments = 40, nowMs = now + 5_000L)
        assertTrue("Expected spike on sudden 40-comment burst", spike.isSpike)
        assertTrue(spike.hypeLevel >= 50)

        // Within 45s cooldown should not trigger second spike
        val cooldown = monitor.computeStats(newComments = 20, nowMs = now + 10_000L)
        assertFalse(cooldown.isSpike)
    }

    @Test
    fun `innertube client extracts public non-DRM stream and heatmap`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val html = """{"heatMarkerRenderer":{"timeRangeStartMillis":42000,"markerDurationMillis":5000,"heatMarkerIntensityScoreNormalized":0.95}}"""
            server.enqueue(MockResponse().setResponseCode(200).setBody(html))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "playabilityStatus": {"status": "OK"},
                      "videoDetails": {"title": "Public Demo", "author": "OpenDev", "lengthSeconds": "180"},
                      "streamingData": {
                        "formats": [
                          {"mimeType": "video/mp4", "height": 720, "url": "https://cdn.example.com/720.mp4"}
                        ]
                      },
                      "captions": {
                        "playerCaptionsTracklistRenderer": {
                          "captionTracks": [
                            {"languageCode": "en", "baseUrl": "https://cdn.example.com/captions"}
                          ]
                        }
                      }
                    }
                    """.trimIndent()
                )
            )

            val client = InnerTubeClient(baseUrl = server.url("/").toString().removeSuffix("/"))
            val res = client.fetchPublicStreamInfo("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
            assertTrue("Expected success on public non-DRM stream", res.isSuccess)
            val info = res.getOrThrow()
            assertEquals("Public Demo", info.title)
            assertEquals("https://cdn.example.com/720.mp4", info.progressiveMp4Url)
            assertEquals("https://cdn.example.com/captions", info.captionTrackUrl)
            assertEquals(1, info.heatmapPeaks.size)
            assertEquals(42_000L, info.heatmapPeaks.first().startMs)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `live chat monitor parses get_live_chat JSON actions and deduplicates IDs`() {
        val monitor = LiveChatMonitor()
        val json = """
            {
              "continuationContents": {
                "liveChatContinuation": {
                  "continuations": [
                    {"invalidationContinuationData": {"continuation": "next_tok_2"}}
                  ],
                  "actions": [
                    {"addChatItemAction": {"item": {"liveChatTextMessageRenderer": {"id": "m1"}}}},
                    {"addChatItemAction": {"item": {"liveChatTextMessageRenderer": {"id": "m1"}}}},
                    {"addChatItemAction": {"item": {"liveChatPaidMessageRenderer": {"id": "m2"}}}}
                  ]
                }
              }
            }
        """.trimIndent()

        val count = monitor.parseLiveChatResponse(json)
        assertEquals(2, count)
    }
}
