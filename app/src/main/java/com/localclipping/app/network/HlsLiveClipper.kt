package com.localclipping.app.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import kotlin.math.ceil

data class HlsSegment(
    val durationSec: Double,
    val url: String
)

data class ParsedHlsMediaPlaylist(
    val initSegmentUrl: String?,
    val segments: List<HlsSegment>
)

/**
 * Pure-Kotlin concurrent HLS live DVR clip downloader.
 * Supports stepping backwards via `/sq/<N>` sequence numbers when a live sliding
 * window is shorter than the desired duration (10s / 20s / 30s).
 */
class HlsLiveClipper(
    private val httpClient: OkHttpClient = HttpClientProvider.client
) {
    companion object {
        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }

    suspend fun downloadLiveClip(
        manifestUrl: String,
        outputFile: File,
        targetDurationSec: Int
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val masterOrMediaText = fetchText(manifestUrl)
                ?: throw IllegalStateException("Failed to fetch HLS playlist")

            var activePlaylistUrl = manifestUrl
            var activeText = masterOrMediaText

            if (!activeText.contains("#EXTINF:")) {
                val subUrl = pickHighestQualitySubPlaylist(activeText, activePlaylistUrl)
                    ?: throw IllegalStateException("No media sub-playlist found in HLS master")
                activePlaylistUrl = subUrl
                activeText = fetchText(subUrl)
                    ?: throw IllegalStateException("Failed to fetch HLS media playlist")
            }

            val parsed = parseMediaPlaylist(activeText, activePlaylistUrl)
            if (parsed.segments.isEmpty()) {
                throw IllegalStateException("HLS playlist contained zero segments")
            }

            val selectedSegments = selectSegmentsForDuration(parsed.segments, targetDurationSec)
            val semaphore = Semaphore(6)

            val initBytes: ByteArray? = parsed.initSegmentUrl?.let { fetchBytes(it) }
            val segmentBytesList = selectedSegments.mapIndexed { idx, seg ->
                async {
                    semaphore.withPermit {
                        idx to fetchBytes(seg.url)
                    }
                }
            }.awaitAll().sortedBy { it.first }

            outputFile.parentFile?.mkdirs()
            FileOutputStream(outputFile).use { out ->
                if (initBytes != null && initBytes.isNotEmpty()) {
                    out.write(initBytes)
                }
                for ((_, bytes) in segmentBytesList) {
                    if (bytes != null && bytes.isNotEmpty()) {
                        out.write(bytes)
                    }
                }
                out.flush()
            }

            if (!outputFile.exists() || outputFile.length() < 16_384L) {
                throw IllegalStateException("Downloaded live clip was empty or too small")
            }
            outputFile
        }
    }

    internal fun pickHighestQualitySubPlaylist(masterContent: String, baseUrl: String): String? {
        val lines = masterContent.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val candidates = mutableListOf<Pair<Int, String>>()
        for (i in lines.indices) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF:") && i + 1 < lines.size) {
                val next = lines[i + 1]
                if (!next.startsWith("#")) {
                    val bw = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    candidates.add(bw to resolveUrl(baseUrl, next))
                }
            }
        }
        if (candidates.isNotEmpty()) {
            return candidates.maxByOrNull { it.first }?.second
        }
        val fallback = lines.lastOrNull { !it.startsWith("#") && it.contains(".m3u8") } ?: return null
        return resolveUrl(baseUrl, fallback)
    }

    internal fun parseMediaPlaylist(content: String, baseUrl: String): ParsedHlsMediaPlaylist {
        val lines = content.lines().map { it.trim() }.filter { it.isNotEmpty() }
        var initUrl: String? = null
        val segments = mutableListOf<HlsSegment>()
        var currentDur = 2.0

        for (line in lines) {
            when {
                line.startsWith("#EXT-X-MAP:") -> {
                    val uri = Regex("""URI=["']([^"']+)["']""").find(line)?.groupValues?.get(1)
                    if (!uri.isNullOrBlank()) {
                        initUrl = resolveUrl(baseUrl, uri)
                    }
                }
                line.startsWith("#EXTINF:") -> {
                    val dur = Regex("""#EXTINF:\s*([\d.]+)""").find(line)?.groupValues?.get(1)?.toDoubleOrNull()
                    if (dur != null && dur > 0.0) currentDur = dur
                }
                !line.startsWith("#") -> {
                    segments.add(HlsSegment(currentDur, resolveUrl(baseUrl, line)))
                    currentDur = 2.0
                }
            }
        }
        return ParsedHlsMediaPlaylist(initUrl, segments)
    }

    internal fun selectSegmentsForDuration(
        segments: List<HlsSegment>,
        targetDurationSec: Int
    ): List<HlsSegment> {
        if (segments.isEmpty()) return emptyList()
        val target = targetDurationSec.coerceAtLeast(5).toDouble()
        val manifestDur = segments.sumOf { it.durationSec }
        val avgDur = (manifestDur / segments.size).coerceAtLeast(0.5)

        if (manifestDur < target) {
            val missing = target - manifestDur
            val neededBack = ceil(missing / avgDur).toInt()
            val firstUrl = segments.first().url
            val backSegments = mutableListOf<HlsSegment>()

            val sqMatch = Regex("""/sq/(\d+)""").find(firstUrl)
            if (sqMatch != null) {
                val curSq = sqMatch.groupValues[1].toLong()
                for (k in neededBack downTo 1) {
                    val pastSq = curSq - k
                    if (pastSq >= 0) {
                        val pastUrl = firstUrl.replace(Regex("""/sq/\d+"""), "/sq/$pastSq")
                        backSegments.add(HlsSegment(avgDur, pastUrl))
                    }
                }
            }
            return backSegments + segments
        }

        val chosen = mutableListOf<HlsSegment>()
        var accum = 0.0
        for (seg in segments.asReversed()) {
            chosen.add(seg)
            accum += seg.durationSec
            if (accum >= target - 0.2) break
        }
        return chosen.asReversed()
    }

    private fun resolveUrl(base: String, ref: String): String {
        return try {
            URI(base).resolve(ref).toString()
        } catch (_: Exception) {
            ref
        }
    }

    private fun fetchText(url: String): String? {
        val req = Request.Builder().url(url).header("User-Agent", MOBILE_UA).build()
        return try {
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchBytes(url: String): ByteArray? {
        val req = Request.Builder().url(url).header("User-Agent", MOBILE_UA).build()
        return try {
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.bytes() else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
