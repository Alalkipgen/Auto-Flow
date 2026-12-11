package io.github.alalkipgen.autoflow.core.quality

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.text.BurmeseSyllables
import io.github.alalkipgen.autoflow.core.text.MyNumberWords
import io.github.alalkipgen.autoflow.core.text.NumberSpeech
import kotlin.math.roundToInt

/** How far what was heard is from the text. */
enum class ReadBackFinding { SAME, DIFF, BAD }

/** One step of the syllable diff: [intended] missing from what was heard, [heard] extra, or one changed into the other. */
data class ReadBackOp(val kind: Kind, val intended: String? = null, val heard: String? = null) {
    enum class Kind { SAME, MISSING, EXTRA, CHANGED }
}

/** [cer] = syllable edits ÷ intended syllables (1.0 when the text is empty but something was heard). */
data class ReadBackResult(val cer: Double, val finding: ReadBackFinding, val ops: List<ReadBackOp>) {
    /** For "{p} % different": rounded, at most 100. */
    val percent: Int get() = (cer * 100).roundToInt().coerceIn(0, 100)
}

/**
 * Compares the text a voice was given with what read-back heard, on Android, Windows and Linux alike.
 * Both sides are normalised the same way — Myanmar NFC ([nfc]), SAFE numbers read as words ([NumberSpeech]),
 * remaining Myanmar digits as ASCII, Latin lower case, and only letters, marks and digits kept (spaces, punctuation,
 * ၊ ။ and zero-width characters go) — then split into Burmese syllables ([BurmeseSyllables]; any other character is
 * one unit). The [Lexicon], when given, is applied to the intended text first (pass it with the written text, not
 * with text that already went through it). With [soundAlike] two Burmese syllables that sound alike count as the same
 * ([soundKey]): for a reader that writes what it hears (on-device speech) rather than the spelling it knows.
 */
class ReadBackCompare(
    private val thresholds: ToolsConfig.ReadBack = ToolsConfig.ReadBack(),
    private val numbers: NumberSpeech = NumberSpeech(),
    private val soundAlike: Boolean = false,
) {
    fun normalize(text: String): String {
        val spoken = numbers.speak(nfc(text))
        val out = StringBuilder(spoken.length)
        for (c in spoken) {
            val ch = MyNumberWords.toAscii(c).lowercaseChar()
            if (ch.isLetterOrDigit() || ch.category in MARKS) out.append(ch)
        }
        return out.toString()
    }

    /** The comparison units of normalised [text]: Burmese syllables, and every other character on its own. */
    fun units(text: String): List<String> {
        val out = mutableListOf<String>()
        var start = 0
        for (i in 1..text.length) {
            if (i == text.length || BurmeseSyllables.isBoundary(text, i)) {
                if (i > start) out += text.substring(start, i)
                start = i
            }
        }
        return out
    }

    fun compare(intended: String, heard: String, lexicon: Lexicon? = null): ReadBackResult {
        val a = units(normalize(lexicon?.apply(intended) ?: intended))
        val b = units(normalize(heard))
        val ops = if (soundAlike) diff(a, b, a.map(::soundKey), b.map(::soundKey)) else diff(a, b, a, b)
        val edits = ops.count { it.kind != ReadBackOp.Kind.SAME }
        val cer = when {
            a.isNotEmpty() -> edits.toDouble() / a.size
            b.isEmpty() -> 0.0
            else -> 1.0
        }
        val finding = when {
            cer > thresholds.badCer -> ReadBackFinding.BAD
            cer > thresholds.diffCer -> ReadBackFinding.DIFF
            else -> ReadBackFinding.SAME
        }
        return ReadBackResult(cer, finding, ops)
    }

    /** Levenshtein alignment of [a] (intended) and [b] (heard), compared by their keys [ka] and [kb], as diff steps in text order. */
    private fun diff(a: List<String>, b: List<String>, ka: List<String>, kb: List<String>): List<ReadBackOp> {
        val d = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in 0..a.size) d[i][0] = i
        for (j in 0..b.size) d[0][j] = j
        for (i in 1..a.size) for (j in 1..b.size) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (ka[i - 1] == kb[j - 1]) 0 else 1)
        }
        val ops = ArrayDeque<ReadBackOp>()
        var i = a.size
        var j = b.size
        while (i > 0 || j > 0) {
            when {
                i > 0 && j > 0 && ka[i - 1] == kb[j - 1] && d[i][j] == d[i - 1][j - 1] -> { ops.addFirst(ReadBackOp(ReadBackOp.Kind.SAME, a[i - 1], b[j - 1])); i--; j-- }
                i > 0 && j > 0 && d[i][j] == d[i - 1][j - 1] + 1 -> { ops.addFirst(ReadBackOp(ReadBackOp.Kind.CHANGED, a[i - 1], b[j - 1])); i--; j-- }
                i > 0 && d[i][j] == d[i - 1][j] + 1 -> { ops.addFirst(ReadBackOp(ReadBackOp.Kind.MISSING, intended = a[i - 1])); i-- }
                else -> { ops.addFirst(ReadBackOp(ReadBackOp.Kind.EXTRA, heard = b[j - 1])); j-- }
            }
        }
        return ops.toList()
    }

    companion object {
        private val MARKS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK)

        /** Burmese finals that rhyme alike: -န် -မ် -ံ (one nasal rhyme), -တ် -ပ် (one stop rhyme). */
        private val FINALS = listOf("\u1019\u103A" to "\u1014\u103A", "\u1036" to "\u1014\u103A", "\u1015\u103A" to "\u1010\u103A")

        /**
         * Burmese initials by where they are said — plain, aspirated and voiced alike (spelling and sound part at syllable
         * joins, where a plain consonant is voiced): က ခ ဂ ဃ · စ ဆ ဇ ဈ · ဋ ဌ ဍ ဎ တ ထ ဒ ဓ · ပ ဖ ဗ ဘ · ဏ န · ယ ရ (ရ is said y) ·
         * လ ဠ · ဉ ည; and the medials ျ ြ (both said y).
         */
        private val ALIKE = mapOf(
            '\u1001' to '\u1000', '\u1002' to '\u1000', '\u1003' to '\u1000',
            '\u1006' to '\u1005', '\u1007' to '\u1005', '\u1008' to '\u1005',
            '\u100B' to '\u1010', '\u100C' to '\u1010', '\u100D' to '\u1010', '\u100E' to '\u1010', '\u1011' to '\u1010', '\u1012' to '\u1010', '\u1013' to '\u1010',
            '\u1016' to '\u1015', '\u1017' to '\u1015', '\u1018' to '\u1015',
            '\u100F' to '\u1014', '\u101B' to '\u101A', '\u1020' to '\u101C', '\u1009' to '\u100A', '\u103C' to '\u103B',
        )

        /** How Burmese syllable [unit] sounds, for [soundAlike]: alike finals, initials and medials as one;
         * after its first letter, the letters and marks in a fixed order. */
        fun soundKey(unit: String): String {
            if (unit.none { BurmeseSyllables.isBurmese(it) }) return unit
            var s = unit
            for ((from, to) in FINALS) s = s.replace(from, to)
            val k = s.map { ALIKE[it] ?: it }
            return k.first() + k.drop(1).sorted().joinToString("")
        }

        /**
         * Unicode NFC for Myanmar text (common code has no normaliser): ဥ + ီ (U+1025 U+102E) composes to ဦ (U+1026),
         * and the marks with a combining class are put in canonical order (dot below U+1037 before virama U+1039 /
         * asat U+103A). Other text is returned as it is.
         */
        fun nfc(text: String): String {
            if (text.none { it in '\u1025'..'\u103A' }) return text
            val chars = text.replace("\u1025\u102E", "\u1026").toCharArray()
            var k = 1
            while (k < chars.size) {
                val cc = ccc(chars[k])
                if (cc != 0 && ccc(chars[k - 1]) > cc) {
                    val t = chars[k]; chars[k] = chars[k - 1]; chars[k - 1] = t
                    if (k > 1) k-- else k++
                } else {
                    k++
                }
            }
            return chars.concatToString()
        }

        private fun ccc(c: Char): Int = when (c) {
            '\u1037' -> 7
            '\u1039', '\u103A' -> 9
            else -> 0
        }
    }
}
