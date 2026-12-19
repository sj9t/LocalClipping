package com.localclipping.app.network

object YouTubeUrlParser {
    private val ID_PATTERNS = listOf(
        Regex("""^([A-Za-z0-9_-]{11})(?:[?&].*)?$"""),
        Regex("""youtu\.be/([A-Za-z0-9_-]{11})"""),
        Regex("""[?&]v=([A-Za-z0-9_-]{11})"""),
        Regex("""/shorts/([A-Za-z0-9_-]{11})"""),
        Regex("""/embed/([A-Za-z0-9_-]{11})"""),
        Regex("""/live/([A-Za-z0-9_-]{11})""")
    )

    private val TIME_PARAM = Regex("""[?&#]t=([0-9hms]+)""")

    fun extractVideoId(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        for (pattern in ID_PATTERNS) {
            val match = pattern.find(trimmed)
            if (match != null) {
                return match.groupValues[1]
            }
        }
        return null
    }

    fun normalizeWatchUrl(rawUrl: String): String? {
        val id = extractVideoId(rawUrl) ?: return null
        return "https://www.youtube.com/watch?v=$id"
    }

    fun extractTimestampSeconds(rawUrl: String): Int? {
        val m = TIME_PARAM.find(rawUrl) ?: return null
        val value = m.groupValues[1]
        value.toIntOrNull()?.let { return if (it > 0) it else null }
        val hrs = Regex("""(\d+)h""").find(value)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val mins = Regex("""(\d+)m""").find(value)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val secs = Regex("""(\d+)s""").find(value)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val total = hrs * 3600 + mins * 60 + secs
        return if (total > 0) total else null
    }

    fun extractTimestampFromText(text: String): List<Int> {
        val regex = Regex("""\b(?:(\d{1,2}):)?([0-5]?\d):([0-5]\d)\b""")
        return regex.findAll(text).mapNotNull { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0
            val min = m.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            val sec = m.groupValues[3].toIntOrNull() ?: return@mapNotNull null
            val total = h * 3600 + min * 60 + sec
            if (total > 0) total else null
        }.toList()
    }
}
