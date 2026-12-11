package io.github.alalkipgen.autoflow.core.voice.nara

import io.github.alalkipgen.autoflow.core.voice.nara.NaraTables as T

/**
 * Text → phonemes for Nara Mini v1 (the on-device Burmese voice), ported from its published Python frontend
 * (Apache-2.0): number reading (`my_numbers.py`), passages of at most 200 characters (`synthesize.py`), romanised
 * Burmese names (`nara_names.py`), the letter-to-sound rules ([NaraG2p]) and the phoneme characters (`char_map.py`,
 * `nara_frontend.py`). Same phonemes as the reference on the parity set (`NaraFrontendParityTest`).
 *
 * Latin words are the one difference: the reference sends them to eSpeak (GPL-3.0), which cannot ship in the app.
 * [latin] turns a Latin run into the model's phoneme characters instead (null drops it); the names keep their mapped
 * sounds (the reference passes their Latin letters through eSpeak a second time).
 */
class NaraFrontend(private val latin: (String) -> String? = { null }) {
    /** [text] with numbers in words, cut into passages the model speaks one at a time. */
    fun passages(text: String): List<String> = NaraText.splitSpeech(NaraNumbers.verbalize(text))

    /** The phoneme characters of one [passage] (the string whose characters index the voice's vocabulary). */
    fun phonemes(passage: String): String {
        val withSounds = StringBuilder()
        for ((part, isName) in NaraText.names(passage)) withSounds.append(if (isName) part else latinRuns(part))
        return phonemize(withSounds.toString())
    }

    private fun latinRuns(text: String): String {
        if (text.none { it in 'A'..'Z' || it in 'a'..'z' }) return text
        val out = StringBuilder()
        var last = 0
        for (m in LATIN_RUN.findAll(text)) {
            out.appendRange(text, last, m.range.first)
            latin(m.value)?.let { out.append(Py.strip(it)) }
            last = m.range.last + 1
        }
        out.appendRange(text, last, text.length)
        return Py.strip(MULTI_SPACE.replace(out.toString(), " "))
    }

    companion object {
        private val LATIN_RUN = Regex("[A-Za-z][A-Za-z'\\-. ]*[A-Za-z]|[A-Za-z]")
        private val MULTI_SPACE = Regex("  +")
        private val IPA = Regex("[A-Za-z\u00E6\u00F0\u03B8\u014B\u0292\u0250-\u02AF\u1D7B\u02C8\u02CC\u02D0]")
        private val KEEP = setOf(",", ".", "?", "!")

        /** The reference's `phonemize`: [NaraG2p] parses → phoneme characters, one space between tokens. */
        fun phonemize(text: String): String {
            val out = mutableListOf<String>()
            for (tok in Py.split(NaraG2p.g2p(text).first)) {
                when {
                    tok in KEEP -> out += tok
                    '-' in tok || tok in T.RHYME_SPLIT -> (if ('-' in tok) sylToChars(tok) else tok)?.let { out += it }
                    IPA.containsMatchIn(tok) -> out += tok
                    tok.isNotEmpty() && Py.isWord(tok[0]) && !tok[0].isDigit() -> sylToChars(tok)?.let { out += it }
                }
            }
            return out.joinToString(" ")
        }

        /** `char_map.syl_to_chars`; null where the reference hits a KeyError (the token is dropped). */
        fun sylToChars(syl: String): String? {
            val parts = syl.split('-')
            val tone = parts.last().takeIf { it == "\u02E7" || it == "\u02E5" || it == "\u02C0" }
            val core = if (tone != null) parts.dropLast(1) else parts
            if (core.isEmpty()) return null
            val sb = StringBuilder(T.CHAR[core[0]] ?: return null)
            for (m in core.subList(minOf(1, core.size), maxOf(minOf(1, core.size), core.size - 1))) sb.append(T.CHAR[m] ?: return null)
            for (c in T.RHYME_SPLIT[core.last()] ?: return null) sb.append(T.CHAR[c] ?: c)
            if (tone != null) sb.append(T.CHAR.getValue(tone))
            return sb.toString()
        }
    }
}

/** Python's whitespace and word characters, so the port splits and matches where the reference does. */
/** [Py.WS] without braces, for regex literals (RegexPortabilityTest reads `${` as a bare brace). */
private const val PWS = Py.WS

internal object Py {
    /** `str.isspace()`. */
    fun isSpace(c: Char): Boolean = c in " \t\n\r\u000B\u000C\u001C\u001D\u001E\u001F\u0085\u00A0\u1680\u2028\u2029\u202F\u205F\u3000" ||
        c in '\u2000'..'\u200A'

    /** A regex class for `\s`. */
    const val WS = "[ \\t\\n\\r\\u000B\\u000C\\u001C-\\u001F\\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]"

    /** `\w`: letters, digits and other numbers, underscore (not combining marks). */
    fun isWord(c: Char): Boolean = c.isLetterOrDigit() || c == '_' ||
        c.category == CharCategory.LETTER_NUMBER || c.category == CharCategory.OTHER_NUMBER

    fun strip(s: String): String = s.trim { isSpace(it) }

    /** `str.split()`: runs of whitespace, no empty parts. */
    fun split(s: String): List<String> {
        val out = mutableListOf<String>()
        var start = -1
        for (i in s.indices) {
            if (isSpace(s[i])) { if (start >= 0) { out += s.substring(start, i); start = -1 } }
            else if (start < 0) start = i
        }
        if (start >= 0) out += s.substring(start)
        return out
    }
}

/** Passages and names, as the reference's `synthesize.split_speech` and `nara_names.replace_names`. */
internal object NaraText {
    private val SENTENCE = Regex("(?<=[\u104B!?\u2026\n])$PWS*")
    private val CLAUSE = Regex("(?<=\u104A)$PWS*")

    fun splitSpeech(text: String, limit: Int = 200): List<String> {
        val units = mutableListOf<String>()
        for (sentence in SENTENCE.split(text)) for (c in CLAUSE.split(sentence)) {
            var clause = c
            while (clause.length > limit) {
                var cut = clause.lastIndexOf(' ', limit - 1)
                if (cut <= 0) cut = limit
                units += clause.substring(0, cut)
                clause = Py.strip(clause.substring(cut))
            }
            if (Py.strip(clause).isNotEmpty()) units += Py.strip(clause)
        }
        val pieces = mutableListOf<String>()
        var current = ""
        for (unit in units) {
            if (current.isNotEmpty() && current.length + 1 + unit.length > limit) {
                pieces += current
                current = unit
            } else current = Py.strip("$current $unit")
        }
        if (current.isNotEmpty()) pieces += current
        return pieces
    }

    /** [text] cut into parts, each flagged true where it is a name's mapped sound (`\b[A-Z][a-z]+\b|\bU\b`). */
    fun names(text: String): List<Pair<String, Boolean>> {
        val words = mutableListOf<IntRange>()
        var p = 0
        while (p < text.length) {
            val boundary = p == 0 || !Py.isWord(text[p - 1])
            if (boundary && text[p] in 'A'..'Z') {
                var j = p + 1
                while (j < text.length && text[j] in 'a'..'z') j++
                if (j > p + 1 && (j == text.length || !Py.isWord(text[j]))) { words += p until j; p = j; continue }
                if (text[p] == 'U' && (p + 1 == text.length || !Py.isWord(text[p + 1]))) { words += p..p; p++; continue }
            }
            p++
        }
        fun lower(r: IntRange) = text.substring(r).lowercase()
        val keep = words.indices.filter { i ->
            val w = lower(words[i])
            if (w !in T.NAME_MAP) return@filter false
            if (w !in T.AMBIG) return@filter true
            val prevOk = i > 0 && lower(words[i - 1]) in T.NAME_MAP && Py.strip(text.substring(words[i - 1].last + 1, words[i].first)).isEmpty()
            val nextOk = i + 1 < words.size && lower(words[i + 1]) in T.NAME_MAP && Py.strip(text.substring(words[i].last + 1, words[i + 1].first)).isEmpty()
            prevOk || nextOk
        }.toSet()
        val out = mutableListOf<Pair<String, Boolean>>()
        var last = 0
        for (i in words.indices) if (i in keep) {
            if (words[i].first > last) out += text.substring(last, words[i].first) to false
            out += T.NAME_MAP.getValue(lower(words[i])) to true
            last = words[i].last + 1
        }
        if (last < text.length || out.isEmpty()) out += text.substring(last) to false
        return out
    }
}

/** Number reading, as the reference's `my_numbers.verbalize`. */
internal object NaraNumbers {
    private const val D = "[0-9\u1040-\u1049]"
    private val ANY_DIGIT = Regex(D)
    private val WA_RUN = Regex("(?:[\u1040-\u1049]|\u101D(?![\u102B-\u103E]))+")
    private val MY_DIGIT = Regex("[\u1040-\u1049]")
    private val NUM = Regex("($D{1,3}(?:,$D{3})+|$D+)(?:\\.($D+))?([kK](?![A-Za-z]))?($PWS?%)?($PWS?(?:Ks|KS|ks|MMK|mmk|Kyats?|kyats?)(?![\\p{L}\\p{N}_]))?")
    private val SPACES = Regex("[ \t]{2,}")
    private val SPACE_BEFORE_MARK = Regex(" (?=[!?.,\u104B\u104A])")

    fun verbalize(input: String): String {
        if (!ANY_DIGIT.containsMatchIn(input)) return input
        var text = WA_RUN.replace(input) { if (MY_DIGIT.containsMatchIn(it.value)) it.value.replace('\u101D', '\u1040') else it.value }
        text = NUM.replace(text) { say(it) }
        text = SPACES.replace(text, " ")
        return Py.strip(SPACE_BEFORE_MARK.replace(text, ""))
    }

    private fun ascii(s: String) = buildString { for (c in s) append(if (c in '\u1040'..'\u1049') '0' + (c - '\u1040') else c) }

    private fun say(m: MatchResult): String {
        val g = m.groups
        val raw = ascii(g[1]!!.value).replace(",", "")
        val frac = g[2]?.value
        var out = if ((raw.length > 1 && raw[0] == '0' && frac == null) || raw.length > 10) digitByDigit(raw) else {
            var n = raw.toLong()
            if (g[3] != null) n *= 1000
            numberWords(n) + (frac?.let { " \u1012\u101E\u1019 " + digitByDigit(ascii(it)) } ?: "")
        }
        if (g[4] != null) out += " \u101B\u102C\u1001\u102D\u102F\u1004\u103A\u1014\u103E\u102F\u1014\u103A\u1038"
        if (g[5] != null) out += " \u1000\u103B\u1015\u103A"
        return " $out "
    }

    private fun digitByDigit(s: String) = s.map { T.DIGITS[it - '0'] }.joinToString(" ")

    fun numberWords(n: Long): String {
        if (n == 0L) return T.DIGITS[0]
        if (n < 100_000) return belowLakh(n)
        val lakhs = n / 100_000
        val rest = n % 100_000
        return numberWords(lakhs) + "\u101E\u102D\u1014\u103A\u1038" + (if (rest != 0L) belowLakh(rest) else "")
    }

    private fun belowLakh(n: Long): String {
        val s = n.toString()
        val parts = s.indices.mapNotNull { i -> (s[i] - '0').takeIf { it != 0 }?.let { it to s.length - 1 - i } }
        return parts.mapIndexed { j, (d, place) ->
            if (place == 0) T.DIGITS[d] else {
                var unit = T.PLACES.getValue(place)
                if (j < parts.size - 1) unit = T.CREAKY[unit] ?: unit
                (if (d == 1 && place == 1 && j == 0) "" else T.DIGITS[d]) + unit
            }
        }.joinToString("")
    }
}
