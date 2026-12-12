package io.github.alalkipgen.autoflow.core.ondevice

/**
 * On-device speech gate scoring (`docs/perf/on-device-asr.md`): the same rules for the on-device engine and for Gemini.
 * Text is lower-cased, full-width ASCII made plain, and everything that is not a letter, digit or combining mark (Thai
 * and Devanagari vowel signs) becomes a space. zh / yue / ja / ko / th are scored by character with spaces dropped
 * (CER); other languages (en, hi) by word (WER). With
 * [numberFree] the numbers are left out on both sides — FLEURS spells them, both engines write digits. Burmese is
 * scored by syllable after Read back's normaliser ([ReadBackCompare]): numbers are read as words on both sides, so
 * its number-free count is the same.
 */
object AsrScore {
    val CHARACTER_LANGS = setOf("zh", "yue", "ja", "ko", "th")
    val SYLLABLE_LANGS = setOf("my")
    private val readBack by lazy { io.github.alalkipgen.autoflow.core.quality.ReadBackCompare() }

    /** Edits and reference length; [rate] = edits / length (0 for an empty reference). */
    data class Count(val edits: Int, val length: Int) {
        val rate: Double get() = if (length == 0) 0.0 else edits.toDouble() / length
        operator fun plus(o: Count) = Count(edits + o.edits, length + o.length)
    }

    private val NUMERALS = "〇零一二三四五六七八九十百千万萬亿億两兩".toSet()
    private val NUMBER_WORDS = (
        "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen " +
            "eighteen nineteen twenty thirty forty fifty sixty seventy eighty ninety hundred thousand million billion percent"
        ).split(' ').toSet()

    fun normalize(text: String): String = buildString {
        for (c0 in text) {
            val c = if (c0 in '\uFF01'..'\uFF5E') (c0 - 0xFEE0) else c0
            append(if (c.isLetterOrDigit() || c.isMark()) c.lowercaseChar() else ' ')
        }
    }

    private fun Char.isMark() = category == CharCategory.NON_SPACING_MARK || category == CharCategory.COMBINING_SPACING_MARK ||
        category == CharCategory.ENCLOSING_MARK

    /** What is counted: Burmese syllables for [SYLLABLE_LANGS], characters (no spaces) for [CHARACTER_LANGS], else words. */
    fun units(text: String, lang: String, numberFree: Boolean = false): List<String> {
        if (lang in SYLLABLE_LANGS) return readBack.units(readBack.normalize(text))
        val plain = normalize(text)
        return if (lang in CHARACTER_LANGS) {
            plain.filter { !it.isWhitespace() && !(numberFree && (it.isDigit() || it in NUMERALS)) }.map { it.toString() }
        } else {
            plain.split(' ').filter { w -> w.isNotEmpty() && !(numberFree && (w in NUMBER_WORDS || w.any(Char::isDigit))) }
        }
    }

    fun count(ref: String, hyp: String, lang: String, numberFree: Boolean = false): Count {
        val r = units(ref, lang, numberFree)
        return Count(editDistance(r, units(hyp, lang, numberFree)), r.size)
    }

    /** Levenshtein distance (substitutions, insertions, deletions; each 1). */
    fun editDistance(a: List<String>, b: List<String>): Int {
        if (a.isEmpty()) return b.size
        var prev = IntArray(b.size + 1) { it }
        var cur = IntArray(b.size + 1)
        for (i in 1..a.size) {
            cur[0] = i
            for (j in 1..b.size) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            val t = prev; prev = cur; cur = t
        }
        return prev[b.size]
    }

    /** How many of [refStartsMs] (the reference cues) have a line starting within [toleranceMs] of them. */
    fun cueHits(refStartsMs: List<Long>, lineStartsMs: List<Long>, toleranceMs: Long = 300): Int {
        val lines = lineStartsMs.sorted()
        return refStartsMs.count { s ->
            var lo = 0
            var hi = lines.size
            while (lo < hi) { val m = (lo + hi) / 2; if (lines[m] < s - toleranceMs) lo = m + 1 else hi = m }
            lo < lines.size && lines[lo] <= s + toleranceMs
        }
    }

    /**
     * The on-device speech gate rule for one language: on-device error ≤ Gemini's + [marginPoints] percentage points, both scored
     * number-free over the same clips.
     */
    fun passes(onDevice: Count, gemini: Count, marginPoints: Double = 3.0): Boolean = onDevice.rate * 100 <= gemini.rate * 100 + marginPoints

    /** The lowest floor a speech choice gets, in percent: a draft the user reads and fixes. */
    const val FLOOR_MIN = 15.0

    /** Within this many points of the bar or the floor, 25 more clips are run and the verdict is made on all 50. */
    const val EDGE_POINTS = 1.5

    /** At least this share of the letters a model writes must be in the language's own script(s). */
    const val SCRIPT_BAR = 0.95

    /** The speech floor for a [bar] in percent: max(2 × bar, [FLOOR_MIN]), no upper cap. Under it, a labeled choice. */
    fun floor(bar: Double): Double = maxOf(2 * bar, FLOOR_MIN)

    /** Under the bar but within the floor ([floor] of Gemini's error + [marginPoints]): a labeled choice. */
    fun withinFloor(onDevice: Count, gemini: Count, marginPoints: Double = 3.0): Boolean =
        onDevice.rate * 100 <= floor(gemini.rate * 100 + marginPoints)

    /** [errorPct] is within [EDGE_POINTS] of [barPct] or of its floor: 25 clips are not enough to judge it. */
    fun onEdge(errorPct: Double, barPct: Double): Boolean =
        kotlin.math.abs(errorPct - barPct) <= EDGE_POINTS || kotlin.math.abs(errorPct - floor(barPct)) <= EDGE_POINTS

    /** Each language's script as code-point ranges; a language not listed has no script check. */
    private val SCRIPTS: Map<String, List<CharRange>> = run {
        val latin = listOf('a'..'z', 'A'..'Z', '\u00C0'..'\u024F', '\u1E00'..'\u1EFF')
        val han = listOf('\u4E00'..'\u9FFF', '\u3400'..'\u4DBF', '\uF900'..'\uFAFF', '\u3005'..'\u3007')
        val kana = listOf('\u3040'..'\u30FF', '\u31F0'..'\u31FF', '\uFF66'..'\uFF9F')
        val hangul = listOf('\uAC00'..'\uD7AF', '\u1100'..'\u11FF', '\u3130'..'\u318F')
        mapOf(
            "en" to latin, "zh" to han, "yue" to han, "ja" to han + kana, "ko" to hangul + han,
            "th" to listOf('\u0E00'..'\u0E7F'), "hi" to listOf('\u0900'..'\u097F', '\uA8E0'..'\uA8FF'),
            "my" to listOf('\u1000'..'\u109F', '\uAA60'..'\uAA7F', '\uA9E0'..'\uA9FF'),
        )
    }

    /**
     * The script guard's count for [text] in [lang]: (letters and marks in the language's own script(s), all letters
     * and marks), or null for a language with no script listed. Latin letters in a non-Latin language count against
     * it: a model that guessed the wrong language writes the wrong script.
     */
    fun script(text: String, lang: String): Pair<Int, Int>? {
        val ranges = SCRIPTS[lang] ?: return null
        var own = 0
        var all = 0
        for (c in text) {
            if (!c.isLetter() && !c.isMark()) continue
            all++
            if (ranges.any { c in it }) own++
        }
        return own to all
    }

    /** At least [SCRIPT_BAR] of the letters are in the language's script (nothing written passes). */
    fun scriptPasses(count: Pair<Int, Int>?): Boolean = count == null || count.second == 0 || count.first >= count.second * SCRIPT_BAR
}
