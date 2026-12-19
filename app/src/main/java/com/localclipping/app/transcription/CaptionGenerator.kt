package com.localclipping.app.transcription

import com.localclipping.app.data.CaptionSegment
import com.localclipping.app.data.TranscriptWord
import java.io.File
import java.util.Locale

object CaptionGenerator {
    private val TIMELINE_REGEX = Regex(
        """(?:(\d{2}):)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(?:(\d{2}):)?(\d{2}):(\d{2})[.,](\d{3})"""
    )

    fun buildCaptions(
        words: List<TranscriptWord>,
        maxWordsPerSegment: Int = 4,
        offsetSeconds: Float = 0f,
        transliterateHinglish: Boolean = true
    ): List<CaptionSegment> {
        if (words.isEmpty()) return emptyList()
        val segments = mutableListOf<CaptionSegment>()
        val chunkSize = maxWordsPerSegment.coerceIn(1, 8)

        var i = 0
        while (i < words.size) {
            val slice = words.subList(i, (i + chunkSize).coerceAtMost(words.size))
            val start = (slice.first().startSec - offsetSeconds).coerceAtLeast(0f)
            val end = (slice.last().endSec - offsetSeconds).coerceAtLeast(start + 0.35f)
            val normalizedText = slice.joinToString(" ") { w ->
                val txt = if (transliterateHinglish) HinglishTransliterator.transliterate(w.word) else w.word
                txt.trim()
            }.trim()

            if (normalizedText.isNotEmpty()) {
                val shiftedWords = slice.map { w ->
                    w.copy(
                        word = if (transliterateHinglish) HinglishTransliterator.transliterate(w.word) else w.word,
                        startSec = (w.startSec - offsetSeconds).coerceAtLeast(0f),
                        endSec = (w.endSec - offsetSeconds).coerceAtLeast(0.1f)
                    )
                }
                segments.add(
                    CaptionSegment(
                        text = normalizedText,
                        startSec = start,
                        endSec = end,
                        words = shiftedWords
                    )
                )
            }
            i += chunkSize
        }
        return segments
    }

    fun parseVttOrSrt(
        rawContent: String,
        windowStartSec: Float = 0f,
        windowEndSec: Float = Float.MAX_VALUE
    ): List<CaptionSegment> {
        if (rawContent.isBlank()) return emptyList()
        val lines = rawContent.lines()
        val segments = mutableListOf<CaptionSegment>()

        var idx = 0
        while (idx < lines.size) {
            val line = lines[idx].trim()
            val match = TIMELINE_REGEX.find(line)
            if (match == null) {
                idx++
                continue
            }

            val startSec = toSeconds(
                match.groupValues[1],
                match.groupValues[2],
                match.groupValues[3],
                match.groupValues[4]
            )
            val endSec = toSeconds(
                match.groupValues[5],
                match.groupValues[6],
                match.groupValues[7],
                match.groupValues[8]
            )

            idx++
            val textLines = mutableListOf<String>()
            while (idx < lines.size && lines[idx].isNotBlank()) {
                val cleaned = lines[idx]
                    .replace(Regex("""<[^>]+>"""), "")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                if (cleaned.isNotEmpty() && !cleaned.startsWith("NOTE") && !cleaned.startsWith("WEBVTT")) {
                    textLines.add(cleaned)
                }
                idx++
            }

            val fullLine = textLines.joinToString(" ").trim()
            if (fullLine.isNotEmpty() && endSec > windowStartSec && startSec < windowEndSec) {
                val relStart = (startSec - windowStartSec).coerceAtLeast(0f)
                val relEnd = (endSec - windowStartSec).coerceAtLeast(relStart + 0.3f)
                val wordTokens = fullLine.split(" ").filter { it.isNotBlank() }
                val step = (relEnd - relStart) / wordTokens.size.coerceAtLeast(1)
                val words = wordTokens.mapIndexed { wIdx, w ->
                    TranscriptWord(
                        word = w,
                        startSec = relStart + wIdx * step,
                        endSec = relStart + (wIdx + 1) * step
                    )
                }
                segments.add(CaptionSegment(fullLine, relStart, relEnd, words))
            }
        }
        return segments
    }

    fun toSrtString(segments: List<CaptionSegment>): String {
        val sb = StringBuilder()
        segments.forEachIndexed { index, seg ->
            sb.append(index + 1).append('\n')
            sb.append(formatSrtTime(seg.startSec))
                .append(" --> ")
                .append(formatSrtTime(seg.endSec))
                .append('\n')
            sb.append(seg.text).append("\n\n")
        }
        return sb.toString()
    }

    fun exportSrtFile(segments: List<CaptionSegment>, destFile: File): File {
        destFile.parentFile?.mkdirs()
        destFile.writeText(toSrtString(segments), Charsets.UTF_8)
        return destFile
    }

    fun formatSrtTime(seconds: Float): String {
        val totalMs = (seconds.coerceAtLeast(0f) * 1000f).toLong()
        val ms = totalMs % 1000L
        val totalSec = totalMs / 1000L
        val s = totalSec % 60L
        val m = (totalSec / 60L) % 60L
        val h = totalSec / 3600L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, ms)
    }

    private fun toSeconds(h: String, m: String, s: String, ms: String): Float {
        val hrs = h.toIntOrNull() ?: 0
        val mins = m.toIntOrNull() ?: 0
        val secs = s.toIntOrNull() ?: 0
        val millis = ms.toIntOrNull() ?: 0
        return hrs * 3600f + mins * 60f + secs + millis / 1000f
    }
}
