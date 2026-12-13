package io.github.alalkipgen.autoflow.core.text

import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.config.LintConfig
import io.github.alalkipgen.autoflow.core.config.PronounConfig
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.subtitles.Zawgyi

/**
 * One line to check: [display] = what is shown (`text` / `textMy`), [speech] = the effective speech text (after the
 * Lexicon and numbers). Pronoun rules (L11, dub lines only): [speaker] / [listener] = who says it to whom (speaker ids, null =
 * not known), [gender] = the speaker's when the user confirmed it.
 */
data class LintLine(
    val id: String,
    val display: String,
    val speech: String = display,
    val slotSec: Double? = null,
    val speaker: String? = null,
    val listener: String? = null,
    val gender: CastGender = CastGender.UNKNOWN,
)

/**
 * Project choices lint needs: L7 runs only while numbers-as-words is on, L9 only for reported-speech narration.
 * [maxSyllablesPerSecond] = L6's rate for these lines (a Recap story's Voice pace); null = `config/lint.json`'s.
 */
data class LintOptions(val numbersAsWords: Boolean = false, val reportedSpeech: Boolean = false, val maxSyllablesPerSecond: Double? = null)

/** L1's word: Latin letters with ' ’. - inside (Coca-Cola, don't); ✨ Suggest pronunciations looks for the same words. */
val LATIN_WORD = Regex("[A-Za-z]+(?:['’.-][A-Za-z]+)*")

/** The Burmese lint rules; L11 needs the dub lines' speakers. */
enum class LintRule(val code: String) {
    LATIN("L1"), OTHER_SCRIPT("L2"), ZAWGYI("L3"), SAME_ENDING("L4"), META_TALK("L5"), TOO_LONG("L6"), NUMBER("L7"),
    REPEAT("L8"), QUOTE("L9"), FORMATTING("L10"), PRONOUN("L11"),
}

enum class LintField { DISPLAY, SPEECH }

/** Lint never blocks: a finding is information or a warning. */
enum class LintSeverity { INFO, WARN }

/** NONE = warn only; DETERMINISTIC = [LintFinding.suggestion] is the fix (Preview → Apply); AI = ✨ fix / shorten. */
enum class LintFix { NONE, DETERMINISTIC, AI }

/**
 * A finding on line [lineId], in [field] from [start] until [end] (exclusive). [messageKey] names its UI string
 * (`lint_latin`, `numbers_ask`, …) and [params] fill it (`n`, `p`, `w`). [suggestion] replaces [start]..[end] when
 * there is one.
 */
data class LintFinding(
    val lineId: String,
    val rule: LintRule,
    val field: LintField,
    val start: Int,
    val end: Int,
    val messageKey: String,
    val severity: LintSeverity,
    val fix: LintFix,
    val suggestion: String? = null,
    val params: Map<String, String> = emptyMap(),
) {
    /** [text] with the suggestion in place; [text] itself when there is none. */
    fun apply(text: String): String =
        if (suggestion == null || start < 0 || end > text.length || start > end) text else text.substring(0, start) + suggestion + text.substring(end)
}

/**
 * Burmese lint: pure, the same on every platform; word lists and limits from
 * `config/lint.json`. Checks the display text and the effective speech text of each line and returns findings in
 * line order, then rule order. Nothing here changes a text; the UI shows the findings as chips.
 */
class BurmeseLint(
    private val config: LintConfig = LintConfig(),
    private val numbers: NumberSpeech = NumberSpeech(),
    pronounConfig: PronounConfig = PronounConfig(),
) {
    private val endings = config.endings.filter { it.isNotBlank() }.sortedByDescending { it.length }

    /** L11's words (`config/pronouns.json`); the Dub script also takes its listener gap from here. */
    val pronouns = BurmesePronouns(pronounConfig)

    fun check(lines: List<LintLine>, options: LintOptions = LintOptions()): List<LintFinding> {
        val endingOf = lines.map { ending(it.display) }
        val runs = sameEndingRuns(endingOf)
        val pronounsOf = pronounFindings(lines)
        return lines.flatMapIndexed { i, line ->
            buildList {
                addAll(latin(line))
                addAll(otherScript(line))
                if (Zawgyi.likely(line.display)) add(finding(line, LintRule.ZAWGYI, LintField.DISPLAY, 0, line.display.length, "lint_zawgyi", LintSeverity.WARN, LintFix.NONE))
                runs[i]?.let { n ->
                    val e = endingOf[i]!!
                    val at = endingStart(line.display, e)
                    add(finding(line, LintRule.SAME_ENDING, LintField.DISPLAY, at, at + e.length, "lint_ending", LintSeverity.INFO, LintFix.AI, params = mapOf("n" to "$n")))
                }
                addAll(metaTalk(line))
                tooLong(line, options.maxSyllablesPerSecond ?: config.maxSyllablesPerSecond)?.let { add(it) }
                if (options.numbersAsWords) addAll(ambiguousNumbers(line))
                repeat(line, lines.getOrNull(i - 1))?.let { add(it) }
                if (options.reportedSpeech) quote(line)?.let { add(it) }
                addAll(formatting(line))
                pronounsOf[i]?.let { addAll(it) }
            }
        }
    }

    /** L2 as a line check for AI answers (the AI answer checks, `IdRules.checks`): a problem in plain English, or null. */
    fun otherScriptProblem(text: String): String? =
        otherScriptRuns(text).firstOrNull()?.let { (s, e) -> "it has letters from another script (\"${text.substring(s, e)}\"); write it in Burmese" }

    /** [text] without Markdown or stray symbols (L10's deterministic fix): spaces left doubled are joined. */
    fun stripFormatting(text: String): String {
        var out = text
        config.formatting.filter { it.isNotEmpty() }.forEach { out = out.replace(it, "") }
        return out.replace(Regex(" {2,}"), " ").trim()
    }

    // L1: Latin letters left in the speech text after the Lexicon → add a pronunciation (Pronunciation suggestions offer one).
    private fun latin(line: LintLine): List<LintFinding> =
        LATIN_WORD.findAll(line.speech).map { m ->
            finding(line, LintRule.LATIN, LintField.SPEECH, m.range.first, m.range.last + 1, "lint_latin", LintSeverity.WARN, LintFix.AI, params = mapOf("p" to m.value))
        }.toList()

    // L2: letters of another script (Han, kana, Hangul, Thai, Cyrillic, Devanagari …) in the display or speech text.
    private fun otherScript(line: LintLine): List<LintFinding> {
        val display = otherScriptRuns(line.display).map { (s, e) -> scriptFinding(line, LintField.DISPLAY, line.display, s, e) }
        val speech = if (line.speech == line.display) emptyList() else otherScriptRuns(line.speech).map { (s, e) -> scriptFinding(line, LintField.SPEECH, line.speech, s, e) }
        return display + speech
    }

    private fun scriptFinding(line: LintLine, field: LintField, text: String, s: Int, e: Int) =
        finding(line, LintRule.OTHER_SCRIPT, field, s, e, "lint_script", LintSeverity.WARN, LintFix.AI, params = mapOf("p" to text.substring(s, e)))

    private fun otherScriptRuns(text: String): List<Pair<Int, Int>> {
        val runs = mutableListOf<Pair<Int, Int>>()
        var i = 0
        while (i < text.length) {
            if (!foreign(text[i])) { i++; continue }
            var j = i + 1
            while (j < text.length && (foreign(text[j]) || text[j].isSurrogate() || text[j].category in MARKS)) j++
            runs += i to j
            i = j
        }
        return runs
    }

    /** A letter that is neither Latin (L1's job) nor Burmese; CJK beyond the BMP counts too. */
    private fun foreign(c: Char): Boolean = when {
        c.isHighSurrogate() -> c in '\uD840'..'\uD87F' // CJK Extension B…F
        !c.isLetter() -> false
        c.code < 0x0250 -> false // Latin, Latin-1, Latin Extended A / B
        c in '\u1E00'..'\u1EFF' -> false // Latin Extended Additional (Vietnamese)
        c in '\u1000'..'\u109F' || c in '\uAA60'..'\uAA7F' || c in '\uA9E0'..'\uA9FF' -> false // Myanmar
        else -> true
    }

    /** L4: the longest configured ending [text] ends with (sentence punctuation ignored), at a syllable start. */
    private fun ending(text: String): String? {
        val t = trimEnd(text)
        return endings.firstOrNull { t.endsWith(it) && BurmeseSyllables.isBoundary(t, t.length - it.length) }
    }

    private fun endingStart(text: String, ending: String) = trimEnd(text).length - ending.length

    private fun trimEnd(text: String) = text.trimEnd { it.isWhitespace() || it in "။၊.!?…\"”’)" }

    /** Line index → run length, for every line inside a run of ≥ `sameEndingRun` equal endings. */
    private fun sameEndingRuns(endings: List<String?>): Map<Int, Int> {
        val out = mutableMapOf<Int, Int>()
        var i = 0
        while (i < endings.size) {
            var j = i + 1
            while (endings[i] != null && j < endings.size && endings[j] == endings[i]) j++
            if (endings[i] != null && j - i >= config.sameEndingRun.coerceAtLeast(2)) for (k in i until j) out[k] = j - i
            i = j
        }
        return out
    }

    // L5: talk about the video, matched on syllable boundaries.
    private fun metaTalk(line: LintLine): List<LintFinding> = config.metaTalk.filter { it.isNotBlank() }.flatMap { p ->
        Regex(Regex.escape(p)).findAll(line.display)
            .filter { BurmeseSyllables.isBoundary(line.display, it.range.first) && BurmeseSyllables.isBoundary(line.display, it.range.last + 1) }
            .map { finding(line, LintRule.META_TALK, LintField.DISPLAY, it.range.first, it.range.last + 1, "lint_meta", LintSeverity.INFO, LintFix.AI, params = mapOf("p" to p)) }
            .toList()
    }.sortedBy { it.start }

    // L6: more syllables than the slot can hold at [max] (`maxSyllablesPerSecond`, or the story's Voice pace) → Shorten.
    private fun tooLong(line: LintLine, max: Double): LintFinding? {
        val slot = line.slotSec?.takeIf { it > 0 } ?: return null
        val rate = AudioCheck.syllables(line.speech) / slot
        return if (rate > max) finding(line, LintRule.TOO_LONG, LintField.SPEECH, 0, line.speech.length, "lint_long", LintSeverity.WARN, LintFix.AI,
            params = mapOf("r" to ((rate * 10).toInt() / 10.0).toString())) else null
    }

    // L7: an AMBIGUOUS number left in the speech text → "Say “…”?" when the converter has a suggestion.
    private fun ambiguousNumbers(line: LintLine): List<LintFinding> = numbers.analyze(line.speech).filter { it.kind == NumberSpeech.Kind.AMBIGUOUS }.map { t ->
        finding(line, LintRule.NUMBER, LintField.SPEECH, t.start, t.end, "numbers_ask", LintSeverity.INFO,
            if (t.spoken != null) LintFix.DETERMINISTIC else LintFix.NONE, t.spoken, mapOf("w" to (t.spoken ?: t.written)))
    }

    // L8: an empty line, or the same text as the line before.
    private fun repeat(line: LintLine, before: LintLine?): LintFinding? = when {
        line.display.isBlank() -> finding(line, LintRule.REPEAT, LintField.DISPLAY, 0, line.display.length, "lint_empty", LintSeverity.WARN, LintFix.NONE)
        before != null && squash(before.display) == squash(line.display) ->
            finding(line, LintRule.REPEAT, LintField.DISPLAY, 0, line.display.length, "lint_repeat", LintSeverity.WARN, LintFix.NONE)
        else -> null
    }

    private fun squash(text: String) = text.filterNot { it.isWhitespace() || it == '\u200B' }

    // L9: direct-quote marks in reported-speech narration → ✨ fix.
    private fun quote(line: LintLine): LintFinding? {
        val at = config.quoteMarks.filter { it.isNotEmpty() }.flatMap { m -> Regex(Regex.escape(m)).findAll(line.display).map { it.range } }
        if (at.isEmpty()) return null
        return finding(line, LintRule.QUOTE, LintField.DISPLAY, at.minOf { it.first }, at.maxOf { it.last } + 1, "lint_quote", LintSeverity.INFO, LintFix.AI)
    }

    // L10: Markdown or stray symbols → the whole text with them stripped (Preview → Apply).
    private fun formatting(line: LintLine): List<LintFinding> {
        fun one(field: LintField, text: String): LintFinding? {
            if (config.formatting.none { it.isNotEmpty() && it in text }) return null
            return finding(line, LintRule.FORMATTING, field, 0, text.length, "lint_format", LintSeverity.WARN, LintFix.DETERMINISTIC, stripFormatting(text))
        }
        return listOfNotNull(one(LintField.DISPLAY, line.display), if (line.speech == line.display) null else one(LintField.SPEECH, line.speech))
    }

    /**
     * L11 on the speech text — the words the dub voice says — of the lines with a [LintLine.speaker]: a
     * confirmed man's line with a woman's "I" (ကျွန်မ) or the other way round (warn), and a speaker → listener pair
     * leaving the register most of its lines keep (info; [BurmesePronouns.registers]). [LintFinding.params]: `p` = the
     * word, `w` = the word to use (the pair's own word for that person, else the table's), `n` = the pair's lines in
     * its register, `g` = the speaker's gender.
     */
    private fun pronounFindings(lines: List<LintLine>): Map<Int, List<LintFinding>> {
        if (lines.none { it.speaker != null }) return emptyMap()
        val registers = pronouns.registers(lines.map { PronounLine(it.id, it.speech, it.speaker, it.listener) })
        return lines.indices.associateWith { i ->
            val line = lines[i]
            val speaker = line.speaker ?: return@associateWith emptyList()
            val pair = line.listener?.takeIf { it != speaker }?.let { registers[SpeakerPair(speaker, it)] }
            pronouns.find(line.speech).mapNotNull { h ->
                when {
                    h.person == PronounPerson.I && h.gender != null && line.gender != CastGender.UNKNOWN && h.gender != line.gender ->
                        finding(line, LintRule.PRONOUN, LintField.SPEECH, h.start, h.end, "lint_pronoun_gender", LintSeverity.WARN, LintFix.AI,
                            params = mapOf("p" to h.word, "w" to (pronouns.word(line.gender, h.person, h.register) ?: ""), "g" to line.gender.name))
                    pair != null && h.register != pair.register ->
                        finding(line, LintRule.PRONOUN, LintField.SPEECH, h.start, h.end, "lint_pronoun_pair", LintSeverity.INFO, LintFix.AI,
                            params = mapOf("p" to h.word, "w" to expected(h, line.gender, pair), "n" to "${pair.lines}", "g" to line.gender.name))
                    else -> null
                }
            }
        }.filterValues { it.isNotEmpty() }
    }

    /** The word the pair uses for [h]'s person in its register, else the table's for [gender], else the pair's first word. */
    private fun expected(h: PronounHit, gender: CastGender, pair: PairRegister): String =
        pair.words.firstOrNull { w -> pronouns.find(w).firstOrNull()?.person == h.person }
            ?: pronouns.word(gender, h.person, pair.register) ?: pair.words.firstOrNull().orEmpty()

    private fun finding(line: LintLine, rule: LintRule, field: LintField, start: Int, end: Int, key: String, severity: LintSeverity, fix: LintFix,
        suggestion: String? = null, params: Map<String, String> = emptyMap()) = LintFinding(line.id, rule, field, start, end, key, severity, fix, suggestion, params)

    private companion object {
        /** Vowel signs and tone marks of another script stay in its run (Thai, Devanagari). */
        val MARKS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK)
    }
}
