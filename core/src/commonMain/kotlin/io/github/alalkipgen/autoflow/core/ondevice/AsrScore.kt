package io.github.alalkipgen.autoflow.core.ondevice

/**
 * On-device speech gate scoring (`docs/perf/on-device-asr.md`): the same rules for the on-device engine and for Gemini.
 * Text is lower-cased, full-width ASCII made plain, and everything that is not a letter or digit becomes a space.
 * zh / yue / ja / ko are scored by character with spaces dropped (CER); other languages by word (WER). With
 * [numberFree] the numbers are left out on both sides — FLEURS spells them, both engines write digits. Burmese is
 * scored by syllable after Read back's normaliser ([ReadBackCompare]): numbers are read as words on both sides, so
 * its number-free count is the same.
 */
object AsrScore {
    val CHARACTER_LANGS = setOf("zh", "yue", "ja", "ko")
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
            append(if (c.isLetterOrDigit()) c.lowercaseChar() else ' ')
        }
    }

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
}
