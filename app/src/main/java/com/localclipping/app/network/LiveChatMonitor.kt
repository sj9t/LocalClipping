package com.localclipping.app.network

import android.util.Log
import com.localclipping.app.data.LiveChatStats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.ArrayDeque

/**
 * Real-time YouTube Live Chat comment velocity monitor.
 * Computes EMA baseline velocity over a 30s sliding window to detect
 * audience excitement spikes without external servers or LLMs.
 */
class LiveChatMonitor(
    private val httpClient: OkHttpClient = HttpClientProvider.client,
    private val baseUrl: String = "https://www.youtube.com",
    private val windowSecs: Int = 30,
    private val spikeMultiplier: Float = 2.2f
) {
    companion object {
        private const val TAG = "LiveChatMonitor"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private val jsonParser = Json { ignoreUnknownKeys = true }
    }

    private val _stats = MutableStateFlow(LiveChatStats())
    val stats: StateFlow<LiveChatStats> = _stats.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null

    private var apiKey: String? = null
    private var continuation: String? = null
    private val timestamps = ArrayDeque<Long>()
    private val seenIds = HashSet<String>()
    private var baselineRate = 0.5f
    private var lastSpikeMs = 0L
    private var totalSeen = 0

    fun start(rawUrl: String) {
        val videoId = YouTubeUrlParser.extractVideoId(rawUrl)
        if (videoId == null) {
            _stats.value = LiveChatStats(errorMsg = "Please enter a valid YouTube Live Stream URL.")
            return
        }
        if (pollJob?.isActive == true) return

        resetCounters()
        _stats.value = LiveChatStats(isConnecting = true)

        pollJob = scope.launch {
            val initOk = initializeChat(videoId)
            if (!initOk) {
                _stats.value = LiveChatStats(
                    isConnecting = false,
                    isMonitoring = false,
                    errorMsg = "Live chat is unavailable on this stream (offline or disabled)."
                )
                return@launch
            }
            _stats.value = _stats.value.copy(isConnecting = false, isMonitoring = true, errorMsg = null)

            while (isActive) {
                val newCount = fetchNextBatch()
                val updated = computeStats(newCount, System.currentTimeMillis())
                _stats.value = updated
                delay(5_000L)
            }
        }
    }

    fun stop() {
        pollJob?.cancel()
        pollJob = null
        _stats.value = _stats.value.copy(isMonitoring = false, isConnecting = false)
    }

    fun destroy() {
        stop()
        scope.cancel()
    }

    private fun resetCounters() {
        timestamps.clear()
        seenIds.clear()
        baselineRate = 0.5f
        lastSpikeMs = 0L
        totalSeen = 0
        apiKey = null
        continuation = null
    }

    private fun initializeChat(videoId: String): Boolean {
        return try {
            val req = Request.Builder()
                .url("$baseUrl/live_chat?v=$videoId")
                .header("User-Agent", DESKTOP_UA)
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            val html = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false
                resp.body?.string() ?: return false
            }

            apiKey = Regex(""""INNERTUBE_API_KEY":\s*"([^"]+)"""").find(html)?.groupValues?.get(1)
            continuation = Regex(""""continuation":\s*"([^"]+)"""").find(html)?.groupValues?.get(1)

            val initialActions = Regex(""""liveChatTextMessageRenderer":\s*\{""").findAll(html).count()
            val now = System.currentTimeMillis()
            repeat(initialActions) {
                timestamps.addLast(now)
                totalSeen++
            }
            !apiKey.isNullOrBlank() && !continuation.isNullOrBlank()
        } catch (e: Exception) {
            Log.w(TAG, "initializeChat error: ${e.message}")
            false
        }
    }

    private fun fetchNextBatch(): Int {
        val key = apiKey ?: return 0
        val cont = continuation ?: return 0

        val bodyJson = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB")
                    put("clientVersion", "2.20241101.00.00")
                    put("hl", "en")
                    put("gl", "US")
                }
            }
            put("continuation", cont)
        }

        val req = Request.Builder()
            .url("$baseUrl/youtubei/v1/live_chat/get_live_chat?key=$key")
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", DESKTOP_UA)
            .build()

        return try {
            val raw = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return 0
                resp.body?.string() ?: return 0
            }
            parseLiveChatResponse(raw)
        } catch (e: Exception) {
            Log.w(TAG, "fetchNextBatch error: ${e.message}")
            0
        }
    }

    internal fun parseLiveChatResponse(rawJson: String): Int {
        val root = jsonParser.parseToJsonElement(rawJson).jsonObject
        val liveCont = (root["continuationContents"] as? JsonObject)
            ?.get("liveChatContinuation") as? JsonObject
            ?: return 0

        val continuations = liveCont["continuations"] as? JsonArray
        if (continuations != null && continuations.isNotEmpty()) {
            val first = continuations[0] as? JsonObject
            val data = (first?.get("invalidationContinuationData") as? JsonObject)
                ?: (first?.get("timedContinuationData") as? JsonObject)
            data?.get("continuation")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let {
                continuation = it
            }
        }

        val actions = liveCont["actions"] as? JsonArray ?: return 0
        var newMsgs = 0
        for (elem in actions) {
            val item = (elem as? JsonObject)
                ?.get("addChatItemAction")?.let { it as? JsonObject }
                ?.get("item")?.let { it as? JsonObject }
                ?: continue
            val renderer = (item["liveChatTextMessageRenderer"] as? JsonObject)
                ?: (item["liveChatPaidMessageRenderer"] as? JsonObject)
                ?: continue
            val id = renderer["id"]?.jsonPrimitive?.content ?: ""
            if (id.isNotBlank()) {
                if (!seenIds.add(id)) continue
                if (seenIds.size > 1200) seenIds.clear()
            }
            newMsgs++
        }
        return newMsgs
    }

    internal fun computeStats(newComments: Int, nowMs: Long): LiveChatStats {
        repeat(newComments) {
            timestamps.addLast(nowMs)
            totalSeen++
        }
        val cutoff = nowMs - windowSecs * 1000L
        while (timestamps.isNotEmpty() && timestamps.first() < cutoff) {
            timestamps.removeFirst()
        }

        val inWindow = timestamps.size
        val currentRate = inWindow.toFloat() / windowSecs.coerceAtLeast(1)
        baselineRate = 0.85f * baselineRate + 0.15f * currentRate.coerceAtLeast(0.1f)

        val isSpike = inWindow >= 3 &&
            currentRate >= baselineRate * spikeMultiplier &&
            (nowMs - lastSpikeMs) > 45_000L

        if (isSpike) lastSpikeMs = nowMs

        val ratio = currentRate / (baselineRate * 2.5f).coerceAtLeast(0.01f)
        val hype = (ratio * 100f).toInt().coerceIn(if (inWindow > 0) 5 else 0, 100)

        return LiveChatStats(
            newComments = newComments,
            totalComments = totalSeen,
            commentsInWindow = inWindow,
            currentRate = currentRate,
            baselineRate = baselineRate,
            hypeLevel = hype,
            isSpike = isSpike,
            spikeMessage = if (isSpike) "Chat velocity spike detected!" else "",
            isMonitoring = true,
            isConnecting = false,
            errorMsg = null
        )
    }
}
