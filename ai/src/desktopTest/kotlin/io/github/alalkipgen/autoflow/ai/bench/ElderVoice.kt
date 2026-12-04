package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.media.audio.VoiceStyle
import java.util.Locale
import kotlin.math.abs

/** One elder-voice bench take: [voice] saying sentence [sentence] (1-based) in [style] ([ElderVoice.PLAIN] or a preset id). */
data class StyleTake(val voice: String, val sentence: Int, val style: String, val seconds: Double, val cer: Double?, val f0: Double?, val findings: List<String>)

/** A preset on one voice: mean CERs, the median pitch and length ratios against the plain takes, new findings, the verdict. */
data class StyleResult(val voice: String, val style: String, val cer: Double?, val plainCer: Double?, val pitch: Double?, val length: Double?,
    val newFindings: Int, val why: List<String>) {
    val pass: Boolean get() = why.isEmpty()
}

/**
 * The elder voice rule (docs/perf/elder-voice.md, fixed before the run; pure, so normal CI tests it with made-up takes). A
 * preset passes on a voice when every sentence read back plain is read back in the style too, its mean CER is at most
 * the plain mean + [CER_MARGIN] (the Voice Bench margin), no take gets an AudioCheck finding its plain take did not
 * have, and the measured change is the one asked for: the median pitch ratio within ±[PITCH_TOLERANCE] of the preset's
 * pitch and the median length ratio within ±[LENGTH_TOLERANCE] (relative) of 1 ÷ its tempo. The Elder tone offers the strongest
 * preset that passes on every voice measured, with at least [MIN_VOICES] voices; none = no Elder tone.
 */
object ElderVoice {
    const val PLAIN = "plain"

    /** The bench's lighter preset, kept here for the bench's record only (it failed on CER; v1.0 removed it from the app). */
    val LIGHT = VoiceStyle.Preset("elder-light", pitch = 0.94, tempo = 0.92, lowpassHz = 7_000, warmthDb = 2.0)

    /** The presets the bench compares, lightest first. */
    val PRESETS = listOf(LIGHT, VoiceStyle.STRONG)
    const val CER_MARGIN = VoiceBenchReport.CER_MARGIN
    const val PITCH_TOLERANCE = 0.03
    const val LENGTH_TOLERANCE = 0.05
    const val MIN_VOICES = 2

    fun results(takes: List<StyleTake>, presets: List<VoiceStyle.Preset> = PRESETS): List<StyleResult> =
        takes.map { it.voice }.distinct().flatMap { voice -> presets.map { p -> result(takes.filter { it.voice == voice }, voice, p) } }

    private fun result(takes: List<StyleTake>, voice: String, p: VoiceStyle.Preset): StyleResult {
        val plain = takes.filter { it.style == PLAIN }.associateBy { it.sentence }
        val styled = takes.filter { it.style == p.id }.associateBy { it.sentence }
        val read = plain.values.filter { it.cer != null }.map { it.sentence }
        val why = mutableListOf<String>()
        if (read.isEmpty()) why += "no plain take read back"
        val missing = read.filter { styled[it]?.cer == null }
        if (missing.isNotEmpty()) why += "not read back: sentence ${missing.joinToString()}"
        val both = read - missing.toSet()
        val cer = both.takeIf { it.isNotEmpty() }?.map { styled.getValue(it).cer!! }?.average()
        val plainCer = both.takeIf { it.isNotEmpty() }?.map { plain.getValue(it).cer!! }?.average()
        if (cer != null && plainCer != null && cer > plainCer + CER_MARGIN + 1e-9) why += "CER ${f3(cer)} > ${f3(plainCer)} + $CER_MARGIN"
        val pairs = plain.keys.filter { it in styled }
        val pitch = median(pairs.mapNotNull { s -> styled.getValue(s).f0?.let { f -> plain.getValue(s).f0?.let { f / it } } })
        val length = median(pairs.mapNotNull { s -> plain.getValue(s).seconds.takeIf { it > 0 }?.let { styled.getValue(s).seconds / it } })
        when {
            pitch == null -> why += "pitch not measured"
            abs(pitch - p.pitch) > PITCH_TOLERANCE + 1e-9 -> why += "pitch ×${f3(pitch)}, wanted ×${f2(p.pitch)}"
        }
        when {
            length == null -> why += "length not measured"
            abs(length * p.tempo - 1) > LENGTH_TOLERANCE + 1e-9 -> why += "length ×${f3(length)}, wanted ×${f3(1 / p.tempo)}"
        }
        val newFindings = pairs.count { s -> (styled.getValue(s).findings.toSet() - plain.getValue(s).findings.toSet()).isNotEmpty() }
        if (newFindings > 0) why += "$newFindings take(s) with a new AudioCheck finding"
        return StyleResult(voice, p.id, cer, plainCer, pitch, length, newFindings, why)
    }

    /** The preset the Elder tone offers: the strongest (last in [presets]) that passes on every voice; null = none, or too few voices. */
    fun decide(results: List<StyleResult>, presets: List<VoiceStyle.Preset> = PRESETS): String? {
        val voices = results.map { it.voice }.distinct()
        if (voices.size < MIN_VOICES) return null
        return presets.lastOrNull { p -> results.filter { it.style == p.id }.let { rs -> rs.size == voices.size && rs.all { it.pass } } }?.id
    }

    fun csv(takes: List<StyleTake>): String = buildString {
        appendLine("voice,sentence,style,seconds,cer,f0,findings")
        takes.forEach { t -> appendLine("${t.voice},${t.sentence},${t.style},${f2(t.seconds)},${t.cer?.let(::f3) ?: ""},${t.f0?.let(::f1) ?: ""},${t.findings.joinToString(" ")}") }
    }

    /** `docs/perf/elder-voice.md`'s run section: per voice and style the CER, pitch and length, findings, the verdict. */
    fun markdown(takes: List<StyleTake>, results: List<StyleResult>, decision: String?, date: String, notes: List<String>): String = buildString {
        appendLine("# Elder voice bench — $date")
        appendLine()
        appendLine("N-18a (D-188). Mean read-back CER (lower is better), median pitch and length against the plain take, takes with a new AudioCheck finding. Waveforms: `elder-voice/<voice>.png` (rows = sentences, columns = plain, " +
            PRESETS.joinToString(", ") { it.id } + ").")
        appendLine()
        appendLine("| Voice | Style | CER | plain CER | pitch | length | new findings | verdict |")
        appendLine("|---|---|---|---|---|---|---|---|")
        results.forEach { r ->
            appendLine("| ${r.voice} | ${r.style} | ${r.cer?.let(::f3) ?: "—"} | ${r.plainCer?.let(::f3) ?: "—"} | ${r.pitch?.let { "×" + f3(it) } ?: "—"} | " +
                "${r.length?.let { "×" + f3(it) } ?: "—"} | ${r.newFindings} | ${if (r.pass) "pass" else "fail: " + r.why.joinToString("; ")} |")
        }
        appendLine()
        val plain = takes.filter { it.style == PLAIN }
        appendLine("Plain takes: ${plain.size}, read back ${plain.count { it.cer != null }}; styled takes: ${takes.size - plain.size}, read back ${takes.count { it.style != PLAIN && it.cer != null }}.")
        appendLine()
        appendLine(if (decision == null) "**Decision rule (N-18a):** no preset passed on every voice (or fewer than $MIN_VOICES voices were measured) → no N-18b; N-18 stays a spike."
            else "**Decision rule (N-18a):** N-18b offers **$decision** (the strongest preset that passed on every voice).")
        if (notes.isNotEmpty()) { appendLine(); notes.forEach { appendLine("- $it") } }
    }

    private fun median(v: List<Double>): Double? = v.sorted().let { s -> if (s.isEmpty()) null else if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2 }
    private fun f1(d: Double) = String.format(Locale.ROOT, "%.1f", d)
    private fun f2(d: Double) = String.format(Locale.ROOT, "%.2f", d)
    private fun f3(d: Double) = String.format(Locale.ROOT, "%.3f", d)
}
