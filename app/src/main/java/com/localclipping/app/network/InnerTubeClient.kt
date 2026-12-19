package com.localclipping.app.network

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
        private val jsonParser = Json { ignoreUnknownKeys = true }
    }

    suspend fun fetchPublicStreamInfo(rawUrl: String): Result<PublicStreamInfo> = withContext(Dispatchers.IO) {
        val videoId = YouTubeUrlParser.extractVideoId(rawUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid YouTube video or live stream URL."))

        val watchInfo = runCatching { fetchWatchPageHtml(videoId) }.getOrNull()

        val playerJson = queryAndroidPlayer(videoId)
            ?: return@withContext Result.failure(IllegalStateException("Could not reach video metadata endpoint. Check network connectivity."))

        val playability = playerJson["playabilityStatus"] as? JsonObject
        val status = playability?.get("status")?.jsonPrimitive?.content ?: ""
        val reason = playability?.get("reason")?.jsonPrimitive?.content ?: ""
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

        val details = playerJson["videoDetails"] as? JsonObject
        val title = details?.get("title")?.jsonPrimitive?.content?.ifBlank { null } ?: "Video Stream"
        val channel = details?.get("author")?.jsonPrimitive?.content?.ifBlank { null } ?: "Creator"
        val durationSec = details?.get("lengthSeconds")?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        val isLiveFlag = details?.get("isLive")?.jsonPrimitive?.booleanOrNull ?: false
        val wasLive = details?.get("isLiveContent")?.jsonPrimitive?.booleanOrNull ?: false
        val isLive = isLiveFlag || (wasLive && durationSec == 0)

        val streamingData = playerJson["streamingData"] as? JsonObject
            ?: return@withContext Result.failure(IllegalStateException("No playable public stream data returned for this video."))

        val hlsManifestUrl = streamingData["hlsManifestUrl"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }

        // Strictly reject DRM-protected formats (never bypass DRM)
        val formats = (streamingData["formats"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.filter { !it.containsKey("drmFamilies") && !it["url"]?.jsonPrimitive?.content.isNullOrBlank() }
            ?: emptyList()

        val adaptiveFormats = (streamingData["adaptiveFormats"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.filter { !it.containsKey("drmFamilies") && !it["url"]?.jsonPrimitive?.content.isNullOrBlank() }
            ?: emptyList()

        if (hlsManifestUrl == null && formats.isEmpty() && adaptiveFormats.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("Stream is DRM-protected or lacks direct public URLs. DRM bypass is not supported.")
            )
        }

        val progressiveMp4 = formats
            .filter { it["mimeType"]?.jsonPrimitive?.content?.contains("video/mp4") == true }
            .maxByOrNull { it["height"]?.jsonPrimitive?.intOrNull ?: 0 }
            ?.get("url")?.jsonPrimitive?.content
            ?: formats.maxByOrNull { it["height"]?.jsonPrimitive?.intOrNull ?: 0 }?.get("url")?.jsonPrimitive?.content

        val bestAdaptiveVideo = adaptiveFormats
            .filter {
                val mime = it["mimeType"]?.jsonPrimitive?.content ?: ""
                val h = it["height"]?.jsonPrimitive?.intOrNull ?: 0
                mime.contains("video/mp4") && h in 360..1080
            }
            .maxByOrNull { it["height"]?.jsonPrimitive?.intOrNull ?: 0 }
            ?.get("url")?.jsonPrimitive?.content

        val bestAdaptiveAudio = adaptiveFormats
            .filter { it["mimeType"]?.jsonPrimitive?.content?.contains("audio/mp4") == true }
            .maxByOrNull { it["bitrate"]?.jsonPrimitive?.intOrNull ?: 0 }
            ?.get("url")?.jsonPrimitive?.content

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

    private fun queryAndroidPlayer(videoId: String): JsonObject? {
        val payload = buildJsonObject {
            put("videoId", videoId)
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "ANDROID")
                    put("clientVersion", "19.44.38")
                    put("androidSdkVersion", 34)
                    put("hl", "en")
                    put("gl", "US")
                }
            }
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
                jsonParser.parseToJsonElement(raw).jsonObject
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

    internal fun extractCaptionUrl(playerJson: JsonObject): String? {
        val tracks = (playerJson["captions"] as? JsonObject)
            ?.let { it["playerCaptionsTracklistRenderer"] as? JsonObject }
            ?.let { it["captionTracks"] as? JsonArray }
            ?: return null

        var fallbackUrl: String? = null
        for (elem in tracks) {
            val track = elem as? JsonObject ?: continue
            val lang = track["languageCode"]?.jsonPrimitive?.content ?: ""
            val url = track["baseUrl"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: continue
            if (lang.startsWith("en")) return url
            if (fallbackUrl == null) fallbackUrl = url
        }
        return fallbackUrl
    }
}
