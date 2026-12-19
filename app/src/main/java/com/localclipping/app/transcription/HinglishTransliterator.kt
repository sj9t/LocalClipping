package com.localclipping.app.transcription

/**
 * Rule-based Devanagari-to-Latin (Hinglish) transliterator so Hindi Vosk
 * transcripts render legibly in Latin-script caption styles on Android.
 */
object HinglishTransliterator {
    private val commonWords = mapOf(
        "यह" to "yeh", "ये" to "yeh", "वह" to "woh", "वो" to "woh",
        "तो" to "toh", "पर" to "par", "कर" to "kar", "है" to "hai",
        "हैं" to "hain", "हो" to "ho", "का" to "ka", "के" to "ke",
        "की" to "ki", "को" to "ko", "से" to "se", "में" to "mein",
        "ने" to "ne", "भी" to "bhi", "और" to "aur", "क्या" to "kya",
        "नहीं" to "nahi", "नही" to "nahi", "हाँ" to "haan", "हां" to "haan",
        "ठीक" to "theek", "आप" to "aap", "सब" to "sab", "बहुत" to "bahut",
        "अच्छा" to "achha", "कैसे" to "kaise", "मेरा" to "mera", "मेरी" to "meri",
        "मेरे" to "mere", "देखो" to "dekho", "सुनो" to "suno", "क्यों" to "kyon",
        "थोड़ा" to "thoda", "ज्यादा" to "zyada", "पहले" to "pehle", "बाद" to "baad",
        "लोग" to "log", "अब" to "ab", "जब" to "jab", "तब" to "tab",
        "वीडियो" to "video", "क्लिप" to "clip", "चैनल" to "channel",
        "सब्सक्राइब" to "subscribe", "लाइक" to "like", "शेयर" to "share"
    )

    private val vowels = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee",
        'उ' to "u", 'ऊ' to "oo", 'ऋ' to "ri", 'ए' to "e",
        'ऐ' to "ai", 'ओ' to "o", 'औ' to "au"
    )

    private val matras = mapOf(
        'ा' to "aa", 'ि' to "i", 'ी' to "ee", 'ु' to "u", 'ू' to "oo",
        'ृ' to "ri", 'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au"
    )

    private val consonants = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "ng",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "ny",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v",
        'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
        '\u0958' to "q", '\u0959' to "kh", '\u095A' to "gh",
        '\u095B' to "z", '\u095C' to "r", '\u095D' to "rh", '\u095E' to "f"
    )

    fun hasDevanagari(text: String): Boolean {
        return text.any { it in '\u0900'..'\u097F' }
    }

    fun transliterate(text: String): String {
        if (!hasDevanagari(text)) return text
        val tokens = text.split(Regex("""(?<=\s)|(?=\s)"""))
        return tokens.joinToString("") { token ->
            if (token.isBlank() || !hasDevanagari(token)) {
                token
            } else {
                transliterateWord(token)
            }
        }
    }

    private fun transliterateWord(word: String): String {
        val leadingPunct = word.takeWhile { it in "\"'([{-|" }
        val trailingPunct = word.takeLastWhile { it in "।,.?!;:-'\")]|" }
        val core = word.removePrefix(leadingPunct).removeSuffix(trailingPunct)
        if (core.isEmpty()) return word

        commonWords[core]?.let { return "$leadingPunct$it$trailingPunct" }

        val sb = StringBuilder()
        var i = 0
        while (i < core.length) {
            val ch = core[i]
            val next = core.getOrNull(i + 1)

            // Handle nukta combos
            if (next == '़' && consonants.containsKey(ch)) {
                val base = when (ch) {
                    'क' -> "q"
                    'ज' -> "z"
                    'फ' -> "f"
                    'ड' -> "r"
                    'ढ' -> "rh"
                    else -> consonants[ch] ?: ""
                }
                i += 2
                i = appendVowelAfterConsonant(core, i, base, sb)
                continue
            }

            when {
                vowels.containsKey(ch) -> {
                    sb.append(vowels[ch])
                    i++
                }
                consonants.containsKey(ch) -> {
                    val base = consonants[ch]!!
                    i++
                    i = appendVowelAfterConsonant(core, i, base, sb)
                }
                ch == 'ं' || ch == 'ँ' -> {
                    sb.append('n')
                    i++
                }
                ch == 'ः' -> {
                    sb.append('h')
                    i++
                }
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return "$leadingPunct$sb$trailingPunct"
    }

    private fun appendVowelAfterConsonant(word: String, nextIdx: Int, base: String, sb: StringBuilder): Int {
        val next = word.getOrNull(nextIdx)
        return when {
            next == '्' -> { // halant suppresses inherent 'a'
                sb.append(base)
                nextIdx + 1
            }
            next != null && matras.containsKey(next) -> {
                sb.append(base).append(matras[next])
                nextIdx + 1
            }
            nextIdx >= word.length -> { // schwa deletion at word end
                sb.append(base)
                nextIdx
            }
            else -> {
                sb.append(base).append('a')
                nextIdx
            }
        }
    }
}
