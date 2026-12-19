package com.localclipping.app

import com.localclipping.app.data.TranscriptWord
import com.localclipping.app.transcription.CaptionGenerator
import com.localclipping.app.transcription.HinglishTransliterator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionAndHinglishTest {

    @Test
    fun `transliterates devanagari words cleanly and leaves ascii unchanged`() {
        assertFalse(HinglishTransliterator.hasDevanagari("Hello world"))
        assertEquals("Hello world", HinglishTransliterator.transliterate("Hello world"))

        val mixed = HinglishTransliterator.transliterate("यह वीडियो बहुत अच्छा है!")
        assertFalse("Should not contain Devanagari after transliteration: $mixed", HinglishTransliterator.hasDevanagari(mixed))
        assertTrue(mixed.contains("yeh"))
        assertTrue(mixed.contains("video"))
        assertTrue(mixed.contains("bahut"))
    }

    @Test
    fun `parses VTT and exports valid SRT`() {
        val vtt = """
            WEBVTT

            00:00:01.000 --> 00:00:03.500
            <c>First</c> line here

            00:00:04.000 --> 00:00:06.250
            Second caption line
        """.trimIndent()

        val parsed = CaptionGenerator.parseVttOrSrt(vtt, windowStartSec = 1.0f, windowEndSec = 10.0f)
        assertEquals(2, parsed.size)
        assertEquals("First line here", parsed[0].text)
        assertEquals(0.0f, parsed[0].startSec, 0.01f)

        val srt = CaptionGenerator.toSrtString(parsed)
        assertTrue(srt.contains("1\n00:00:00,000 --> 00:00:02,500\nFirst line here"))
        assertTrue(srt.contains("2\n00:00:03,000 --> 00:00:05,250\nSecond caption line"))
    }

    @Test
    fun `buildCaptions groups words by maxWordsPerSegment`() {
        val words = listOf(
            TranscriptWord("one", 10.0f, 10.4f),
            TranscriptWord("two", 10.5f, 10.9f),
            TranscriptWord("three", 11.0f, 11.4f),
            TranscriptWord("four", 11.5f, 11.9f),
            TranscriptWord("five", 12.0f, 12.5f)
        )
        val segments = CaptionGenerator.buildCaptions(words, maxWordsPerSegment = 3, offsetSeconds = 10.0f)
        assertEquals(2, segments.size)
        assertEquals("one two three", segments[0].text)
        assertEquals(0.0f, segments[0].startSec, 0.01f)
        assertEquals("four five", segments[1].text)
    }

    @Test
    fun `parses vosk JSON word timestamps`() {
        val tm = com.localclipping.app.transcription.TranscriptionManager()
        val words = mutableListOf<TranscriptWord>()
        val texts = mutableListOf<String>()
        val json = """{"text":"hello local clipping","result":[{"word":"hello","start":0.1,"end":0.4},{"word":"local","start":0.5,"end":0.8},{"word":"clipping","start":0.9,"end":1.3}]}"""
        tm.parseVoskJson(json, words, texts)
        assertEquals(3, words.size)
        assertEquals("hello", words[0].word)
        assertEquals(0.9f, words[2].startSec, 0.01f)
        assertEquals(listOf("hello local clipping"), texts)
    }
}
