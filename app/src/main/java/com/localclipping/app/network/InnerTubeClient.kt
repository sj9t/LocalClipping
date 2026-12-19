package com.localclipping.app.network

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class HeatmapPeak(
    val startMs: Long,
    val durationMs: Long,
    val intensity: Double
)

data class PublicStreamInfo(
    val videoId: String,
    val title: String,
    val channel: String,
    val durationSec: Int,
    val isLive: Boolean,
    val wasLive: Boolean,
    val concurrentViewers: Long,
    val hlsManifestUrl: String?,
    val directVideoUrl: String?,
    val directAudioUrl: String?,
    val progressiveMp4Url: String?,
    val captionTrackUrl: String?,
    val heatmapPeaks: List<HeatmapPeak>
)

/**
 * Pure-Kotlin client for publicly accessible, non-DRM YouTube metadata,
 * captions, Most-Replayed heatmap peaks, and progressive/HLS streams.
 *
 * Strictly respects access controls: refuses DRM-protected, private,
 * age-restricted, or paywalled content without attempting any bypass.
 */
class InnerTubeClient(
    private val httpClient: OkHttpClient = HttpClientProvider.client,
    private val baseUrl: String = "https://www.youtube.com"
) {
    companion object {
        private const val TAG = "InnerTubeClient"
        private const val ANDROID_UA =
            "com.google.android.youtube/19.44.38 (Linux; U; Android 14; en_US) gzip"
        private const val WEB_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }

    suspend fun fetchPublicStreamInfo(rawUrl: String): Result<PublicStreamInfo> = withContext(Dispatchers.IO) {
        val videoId = YouTubeUrlParser.extractVideoId(rawUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid YouTube video or live stream URL."))

        // 1. Fetch public watch page for InnerTube key, playability & heatmap data
        val watchInfo = runCatching { fetchWatchPageHtml(videoId) }.getOrNull()

        // 2. Query Android InnerTube player endpoint for public non-DRM streams
        val playerJson = queryAndroidPlayer(videoId)
            ?: return@withContext Result.failure(IllegalStateException("Could not reach video metadata endpoint. Check network connectivity."))

        val playability = playerJson.optJSONObject("playabilityStatus")
        val status = playability?.optString("status", "") ?: ""
        val reason = playability?.optString("reason", "") ?: ""
        if (status != "OK") {
            val friendly = when {
                reason.contains("private", ignoreCase = true) ->
                    "This video is private and cannot be accessed."
                reason.contains("age", ignoreCase = true) || reason.contains("sign in", ignoreCase = true) ->
                    "This video is restricted or requires sign-in. Local Clipping respects access controls and does not bypass restrictions."
                reason.contains("members", ignoreCase = true) ->
                    "This video is members-only and cannot be accessed."
                reason.isNotBlank() -> reason
                else -> "Video unavailable (status: $status)."
            }
            return@withContext Result.failure(IllegalStateException(friendly))
        }

        val details = playerJson.optJSONObject("videoDetails") ?: JSONObject()
        val title = details.optString("title", "Video Stream").ifBlank { "Video Stream" }
        val channel = details.optString("author", "Creator").ifBlank { "Creator" }
        val durationSec = details.optString("lengthSeconds", "0").toIntOrNull() ?: 0
        val isLive = details.optBoolean("isLive", false) || details.optBoolean("isLiveContent", false) && durationSec == 0
        val wasLive = details.optBoolean("isLiveContent", false)

        val streamingData = playerJson.optJSONObject("streamingData")
        if (streamingData == null) {
            return@withContext Result.failure(IllegalStateException("No playable public stream data returned for this video."))
        }

        val hlsManifestUrl = streamingData.optString("hlsManifestUrl").takeIf { it.isNotBlank() }

        // Strictly reject DRM-protected formats (never bypass DRM)
        val formats = mutableListOf<JSONObject>()
        streamingData.optJSONArray("formats")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (!obj.has("drmFamilies") && obj.optString("url").isNotBlank()) {
                    formats.add(obj)
                }
            }
        }
        val adaptiveFormats = mutableListOf<JSONObject>()
        streamingData.optJSONArray("adaptiveFormats")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (!obj.has("drmFamilies") && obj.optString("url").isNotBlank()) {
                    adaptiveFormats.add(obj)
                }
            }
        }

        if (hlsManifestUrl == null && formats.isEmpty() && adaptiveFormats.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("Stream is DRM-protected or lacks direct public URLs. DRM bypass is not supported.")
            )
        }

        val progressiveMp4 = formats
            .filter { it.optString("mimeType").contains("video/mp4") }
            .maxByOrNull { it.optInt("height", 0) }
            ?.optString("url")
            ?: formats.maxByOrNull { it.optInt("height", 0) }?.optString("url")

        val bestAdaptiveVideo = adaptiveFormats
            .filter {
                val mime = it.optString("mimeType")
                val h = it.optInt("height", 0)
                mime.contains("video/mp4") && h in 360..1080
            }
            .maxByOrNull { it.optInt("height", 0) }
            ?.optString("url")

        val bestAdaptiveAudio = adaptiveFormats
            .filter { it.optString("mimeType").contains("audio/mp4") }
            .maxByOrNull { it.optInt("bitrate", 0) }
            ?.optString("url")

        val captionTrackUrl = extractCaptionUrl(playerJson)
        val heatmapPeaks = watchInfo?.let { parseHeatmapFromHtml(it) } ?: emptyList()

        Result.success(
            PublicStreamInfo(
                videoId = videoId,
                title = title,
                channel = channel,
                durationSec = durationSec,
                isLive = isLive,
                wasLive = wasLive,
                concurrentViewers = 0L,
                hlsManifestUrl = hlsManifestUrl,
                directVideoUrl = bestAdaptiveVideo,
                directAudioUrl = bestAdaptiveAudio,
                progressiveMp4Url = progressiveMp4,
                captionTrackUrl = captionTrackUrl,
                heatmapPeaks = heatmapPeaks
            )
        )
    }

    suspend fun downloadFile(
        url: String,
        destFile: File,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            destFile.parentFile?.mkdirs()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", ANDROID_UA)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code} while downloading media")
                }
                val body = resp.body ?: throw IllegalStateException("Empty response body")
                val total = body.contentLength()
                val partFile = File(destFile.parentFile, "${destFile.name}.part")
                FileOutputStream(partFile).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(16 * 1024)
                        var copied = 0L
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            copied += read
                            onProgress(copied, total)
                        }
                        out.flush()
                    }
                }
                if (destFile.exists()) destFile.delete()
                if (!partFile.renameTo(destFile)) {
                    partFile.copyTo(destFile, overwrite = true)
                    partFile.delete()
                }
                destFile
            }
        }
    }

    suspend fun fetchPublicCaptionsText(captionUrl: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val vttUrl = if (captionUrl.contains("fmt=")) captionUrl else "$captionUrl&fmt=vtt"
            val req = Request.Builder()
                .url(vttUrl)
                .header("User-Agent", WEB_UA)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrNull()
    }

    private fun queryAndroidPlayer(videoId: String): JSONObject? {
        val payload = JSONObject().apply {
            put("videoId", videoId)
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "ANDROID")
                    put("clientVersion", "19.44.38")
                    put("androidSdkVersion", 34)
                    put("hl", "en")
                    put("gl", "US")
                })
            })
            put("contentCheckOk", false)
            put("racyCheckOk", false)
        }
        val req = Request.Builder()
            .url("$baseUrl/youtubei/v1/player?prettyPrint=false")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", ANDROID_UA)
            .header("Content-Type", "application/json")
            .build()

        return try {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string() ?: return null
                JSONObject(raw)
            }
        } catch (e: Exception) {
            Log.w(TAG, "queryAndroidPlayer failed: ${e.message}")
            null
        }
    }

    private fun fetchWatchPageHtml(videoId: String): String? {
        val req = Request.Builder()
            .url("$baseUrl/watch?v=$videoId")
            .header("User-Agent", WEB_UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }

    internal fun parseHeatmapFromHtml(html: String): List<HeatmapPeak> {
        val results = mutableListOf<HeatmapPeak>()
        val markerRegex = Regex(
            """"heatMarkerRenderer":\s*\{\s*"timeRangeStartMillis":\s*(\d+),\s*"markerDurationMillis":\s*(\d+),\s*"heatMarkerIntensityScoreNormalized":\s*([0-9.]+)"""
        )
        for (m in markerRegex.findAll(html)) {
            val start = m.groupValues[1].toLongOrNull() ?: continue
            val dur = m.groupValues[2].toLongOrNull() ?: 5000L
            val score = m.groupValues[3].toDoubleOrNull() ?: 0.0
            results.add(HeatmapPeak(start, dur, score))
        }
        return results.sortedByDescending { it.intensity }
    }

    internal fun extractCaptionUrl(playerJson: JSONObject): String? {
        val tracks: JSONArray = playerJson
            .optJSONObject("captions")
            ?.optJSONObject("playerCaptionsTracklistRenderer")
            ?.optJSONArray("captionTracks")
            ?: return null

        var fallbackUrl: String? = null
        for (i in 0 until tracks.length()) {
            val track = tracks.optJSONObject(i) ?: continue
            val lang = track.optString("languageCode")
            val url = track.optString("baseUrl").takeIf { it.isNotBlank() } ?: continue
            if (lang.startsWith("en")) return url
            if (fallbackUrl == null) fallbackUrl = url
        }
        return fallbackUrl
    }
}
