package io.github.alalkipgen.autoflow.core.subtitles

import io.github.alalkipgen.autoflow.core.recap.Srt
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.text.BurmeseLint

/**
 * Translate with a chat app (docs/specs/vm-work.md): the lines Translate would send go out as `.srt`, numbered from 1
 * in time order; the chat app's answer comes back from a file or a paste and fills the same lines. Pure.
 */
object ChatTranslate {
    /** What is wrong with the answer, file-wide ([cue] = the first cue it concerns) or for one line. */
    enum class Problem { NO_CUES, COUNT, NUMBER, TIME, EMPTY, TOO_LONG, OTHER_SCRIPT, ZAWGYI, NOT_BURMESE }

    /** One cue read from the answer: its number as written (null = none), times and text. */
    data class Cue(val number: Int?, val startMs: Long, val endMs: Long, val text: String)

    data class Issue(val cue: Int, val problem: Problem, val expected: String = "", val got: String = "")

    sealed interface Check {
        /** The whole answer is refused; nothing is saved. */
        data class Refused(val issue: Issue) : Check
        /** [good] lines fill their cues ([SubtitleTranslate.apply]); [bad] lines stay as they are. */
        data class Ok(val good: List<TranslatedLine>, val bad: List<Issue>) : Check
    }

    /** The lines to send: Translate's own ([SubtitleTranslate.todo]), in time order, within [fromMs]–[toMs] when given. */
    fun lines(doc: SubtitleDoc, replaceEdited: Boolean, fromMs: Long? = null, toMs: Long? = null): List<SubtitleCue> =
        SubtitleTranslate.todo(doc, replaceEdited).filter { c -> (fromMs == null || c.startMs >= fromMs) && (toMs == null || c.startMs < toMs) }

    /** [lines] as `.srt`, numbered from 1, with their original text. */
    fun srt(lines: List<SubtitleCue>): String = Srt.write(lines.map { SrtCue(it.startMs, it.endMs, it.text) })

    /** The exported file's name in `exports/`: the project, `orig`, the version, then `chat` (`chat-all` with typed lines). */
    fun fileName(project: String, version: String, replaceEdited: Boolean): String =
        SubtitleExport.fileName(project, TextChoice.ORIGINAL, version).removeSuffix(".srt") + if (replaceEdited) "-chat-all.srt" else "-chat.srt"

    /**
     * The cues of a chat app's answer: a code fence and talk around the cues are dropped, `→` reads as `-->`, a time
     * without hours or with `.` reads as usual, and Myanmar digits in number and time lines count as digits.
     */
    fun parse(text: String): List<Cue> {
        val rows = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
            .map { if (it.trim().startsWith("```")) "" else it } // a fence ends a cue's text like a blank line
        val cues = mutableListOf<Cue>()
        var i = 0
        while (i < rows.size) {
            val m = TIME.matchEntire(digits(rows[i]).trim())
            if (m == null) { i++; continue }
            val number = rows.getOrNull(i - 1)?.let { digits(it).trim().toIntOrNull() }
            val body = mutableListOf<String>()
            var j = i + 1
            while (j < rows.size && rows[j].isNotBlank() && !time(rows[j])) { body += rows[j].trim(); j++ }
            // A number line right before the next time line belongs to the next cue.
            if (body.isNotEmpty() && j < rows.size && time(rows[j]) && digits(body.last()).trim().toIntOrNull() != null) {
                body.removeAt(body.lastIndex)
            }
            cues += Cue(number, ms(m.groupValues, 1), ms(m.groupValues, 5), body.joinToString("\n"))
            i = j
        }
        return cues
    }

    /**
     * [answer] against the [sent] lines: refused when the count, a number or a time differs (the first such cue
     * named); else every line is checked as the text service checks it, plus Zawgyi and "not Burmese".
     */
    fun check(sent: List<SubtitleCue>, answer: List<Cue>): Check {
        if (answer.isEmpty()) return Check.Refused(Issue(0, Problem.NO_CUES))
        sent.indices.firstOrNull { k -> answer.getOrNull(k)?.let { it.startMs != sent[k].startMs || it.endMs != sent[k].endMs } ?: false }?.let { k ->
            return Check.Refused(Issue(k + 1, Problem.TIME, span(sent[k].startMs, sent[k].endMs), span(answer[k].startMs, answer[k].endMs)))
        }
        if (answer.size != sent.size) return Check.Refused(Issue(minOf(answer.size, sent.size) + 1, Problem.COUNT, "${sent.size}", "${answer.size}"))
        answer.withIndex().firstOrNull { (k, c) -> c.number != null && c.number != k + 1 }?.let { (k, c) ->
            return Check.Refused(Issue(k + 1, Problem.NUMBER, "${k + 1}", "${c.number}"))
        }
        val good = mutableListOf<TranslatedLine>()
        val bad = mutableListOf<Issue>()
        sent.forEachIndexed { k, c ->
            val text = answer[k].text.trim()
            val problem = when {
                text.isEmpty() -> Problem.EMPTY
                Zawgyi.likely(text) -> Problem.ZAWGYI
                text.length > maxLength(c.text) -> Problem.TOO_LONG
                LINT.otherScriptProblem(text) != null -> Problem.OTHER_SCRIPT
                text.none { it in MYANMAR } || text == c.text.trim() -> Problem.NOT_BURMESE
                else -> null
            }
            if (problem == null) good += TranslatedLine(c.id, text, myHash(c.text)) else bad += Issue(k + 1, problem)
        }
        return Check.Ok(good, bad)
    }

    /** The text service's length rule (the same as `SubtitleTranslator.maxLength`). */
    fun maxLength(original: String): Int = 8 * original.length + 80

    private val LINT = BurmeseLint()
    private val MYANMAR = '\u1000'..'\u109F'
    private val TIME = Regex("""(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[,.](\d{1,3})\s*(?:-->|->|→|—>|–>)\s*(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[,.](\d{1,3})""")

    private fun time(row: String) = TIME.matchEntire(digits(row).trim()) != null

    private fun digits(s: String): String = buildString(s.length) { s.forEach { append(if (it in '\u1040'..'\u1049') '0' + (it - '\u1040') else it) } }

    private fun ms(g: List<String>, at: Int): Long =
        (g[at].ifEmpty { "0" }.toLong() * 3_600_000) + g[at + 1].toLong() * 60_000 + g[at + 2].toLong() * 1000 + g[at + 3].padEnd(3, '0').toLong()

    private fun span(startMs: Long, endMs: Long) = "${Srt.stamp(startMs)} --> ${Srt.stamp(endMs)}"
}
