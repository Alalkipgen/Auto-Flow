package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.quality.ReadBackCompare
import io.github.alalkipgen.autoflow.core.text.NumberSpeech

/** One numbers-gate take: line [line] (1-based) spoken as [variant]; [heard] null = not read back. */
data class GateTake(val line: Int, val variant: NumbersGate.Variant, val heard: String?, val findings: List<String>)

/** The P11-5 default gate (next-level §6.2): [pass] → new projects get "Read numbers as words" on. */
data class GateDecision(val pass: Boolean, val numbers: Int, val digitErrors: Int, val wordErrors: Int, val newFindings: List<String>, val reason: String)

/**
 * The numbers default gate, pure so normal CI tests it with made-up read-backs. Number errors are counted on the
 * SAFE number spans of each line: a span is wrong when its words are not in what was heard, both sides normalised
 * the read-back way (§6.3: NFC, digits → words, no spaces, punctuation or zero-width characters) — so a transcript
 * that writes the number back as digits still counts as right.
 */
object NumbersGate {
    enum class Variant { DIGITS, WORDS }

    /** The SAFE numbers of [line] — the spans the gate scores. */
    fun spans(line: String, numbers: NumberSpeech = NumberSpeech()): List<NumberSpeech.Token> =
        numbers.analyze(line).filter { it.kind == NumberSpeech.Kind.SAFE }

    /** What the TTS gets for [variant]: the line as written, or with its SAFE numbers read as words. */
    fun text(line: String, variant: Variant, numbers: NumberSpeech = NumberSpeech()): String =
        if (variant == Variant.WORDS) numbers.speak(line) else line

    /** How many SAFE numbers of [line] are missing from [heard]. */
    fun errors(line: String, heard: String, numbers: NumberSpeech = NumberSpeech(), compare: ReadBackCompare = ReadBackCompare(numbers = numbers)): Int {
        val said = compare.normalize(heard)
        return spans(line, numbers).count { compare.normalize(it.spoken ?: it.written) !in said }
    }

    /**
     * Pass = every take was read back, fewer number errors with words than with digits, and no words take has an
     * AudioCheck finding its digits take did not have. Anything else keeps the switch off for new projects.
     */
    fun decide(lines: List<String>, takes: List<GateTake>, numbers: NumberSpeech = NumberSpeech()): GateDecision {
        val count = lines.sumOf { spans(it, numbers).size }
        fun take(line: Int, v: Variant) = takes.firstOrNull { it.line == line && it.variant == v }
        fun errors(v: Variant) = lines.indices.sumOf { i ->
            take(i + 1, v)?.heard?.let { errors(lines[i], it, numbers) } ?: spans(lines[i], numbers).size
        }
        val missing = lines.indices.flatMap { i -> Variant.entries.filter { take(i + 1, it)?.heard == null }.map { "${i + 1} ${it.name.lowercase()}" } }
        val digit = errors(Variant.DIGITS)
        val word = errors(Variant.WORDS)
        val newFindings = lines.indices.flatMap { i ->
            val before = take(i + 1, Variant.DIGITS)?.findings.orEmpty().toSet()
            (take(i + 1, Variant.WORDS)?.findings.orEmpty().toSet() - before).map { "line ${i + 1} $it" }
        }
        val reason = when {
            missing.isNotEmpty() -> "not every take was read back (${missing.joinToString()})"
            word >= digit -> "numbers as words did not lower the number errors ($word with words, $digit with digits)"
            newFindings.isNotEmpty() -> "new AudioCheck findings with words (${newFindings.joinToString()})"
            else -> "fewer number errors with words ($word) than with digits ($digit) and no new AudioCheck findings"
        }
        return GateDecision(missing.isEmpty() && word < digit && newFindings.isEmpty(), count, digit, word, newFindings, reason)
    }

    /** `docs/perf/voice-bench/numbers-gate.md`: per line errors and findings, what was heard, and the gate. */
    fun markdown(lines: List<String>, takes: List<GateTake>, decision: GateDecision, voice: String, date: String, notes: List<String>, numbers: NumberSpeech = NumberSpeech()): String = buildString {
        fun take(line: Int, v: Variant) = takes.firstOrNull { it.line == line && it.variant == v }
        fun cell(line: Int, v: Variant) = take(line, v)?.heard?.let { errors(lines[line - 1], it, numbers).toString() } ?: "—"
        fun warn(line: Int, v: Variant) = take(line, v)?.findings?.takeIf { it.isNotEmpty() }?.joinToString(" ") ?: "—"
        appendLine("# Numbers gate — $date")
        appendLine()
        appendLine("Next-level §6.2 (P11-5). Voice **$voice** speaks each line of `numbers.my.txt` twice: digits as written, then numbers as words (the P11-5 converter). Errors = SAFE numbers whose words are not in the read-back (both sides normalised the read-back way, §6.3); findings = AudioCheck.")
        appendLine()
        appendLine("| # | Numbers | Errors (digits) | Errors (words) | Findings (digits) | Findings (words) |")
        appendLine("|---|---|---|---|---|---|")
        lines.forEachIndexed { i, l ->
            val n = i + 1
            appendLine("| $n | ${spans(l, numbers).joinToString(" ") { it.written }} | ${cell(n, Variant.DIGITS)} | ${cell(n, Variant.WORDS)} | ${warn(n, Variant.DIGITS)} | ${warn(n, Variant.WORDS)} |")
        }
        appendLine("| **All** | ${decision.numbers} | **${decision.digitErrors}** | **${decision.wordErrors}** | | |")
        appendLine()
        appendLine("**Gate: ${if (decision.pass) "PASS" else "FAIL"}** — ${decision.reason}. " +
            if (decision.pass) "New projects get “Read numbers as words” on by default; existing projects stay as they are." else "“Read numbers as words” stays off by default (opt-in per project).")
        appendLine()
        appendLine("Heard (read-back text):")
        appendLine()
        lines.indices.forEach { i ->
            Variant.entries.forEach { v -> appendLine("- ${i + 1} ${v.name.lowercase()}: ${take(i + 1, v)?.heard ?: "—"}") }
        }
        if (notes.isNotEmpty()) { appendLine(); notes.forEach { appendLine("- $it") } }
    }
}
