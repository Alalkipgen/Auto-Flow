package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import java.util.Locale

/** One bench voice: the Edge voice that speaks a name's lines, and the truth for that name. */
data class BenchVoice(val edgeId: String, val gender: CastGender, val age: CastAge)

/** One bench clip script (a `.txt` file in `docs/perf/speaker-bench/`): `@lang`, `@voice NAME edge-id GENDER AGE`, then `NAME: words`. */
data class BenchClip(val name: String, val lang: String, val voices: Map<String, BenchVoice>, val lines: List<Pair<String, String>>)

/** One clip's score: lines whose speaker / gender is right after the best one-to-one id → name mapping. */
data class SpeakerScore(
    val clip: String,
    val lines: Int,
    val speakerRight: Int,
    val genderRight: Int,
    val unsure: Int,
    val unresolved: Int,
    val truthSpeakers: Int,
    val foundSpeakers: Int,
    val mapping: Map<String, String>,
)

/** P12-0 speaker bench (next-level §8): scripts, the clip timeline, scoring and the report. Pure; desktop test code. */
object SpeakerBench {
    /** The gate (§8 P12-0): speaker ≥ 85 %, gender ≥ 90 %, over all bench lines together. */
    const val SPEAKER_GATE = 0.85
    const val GENDER_GATE = 0.90

    /** Silence before the first line, and between lines in turn (ms) — some short, some long, like a conversation. */
    const val LEAD_MS = 600L
    val GAPS_MS = listOf(450L, 250L, 700L, 350L, 900L, 300L)

    fun parse(name: String, text: String): BenchClip {
        var lang = ""
        val voices = linkedMapOf<String, BenchVoice>()
        val lines = mutableListOf<Pair<String, String>>()
        for (raw in text.lines()) {
            val line = raw.trim()
            when {
                line.isEmpty() || line.startsWith("#") -> Unit
                line.startsWith("@lang ") -> lang = line.removePrefix("@lang ").trim()
                line.startsWith("@voice ") -> {
                    val p = line.removePrefix("@voice ").trim().split(Regex("\\s+"))
                    require(p.size == 4) { "$name: @voice needs NAME edge-id GENDER AGE: $line" }
                    voices[p[0]] = BenchVoice(p[1], CastGender.valueOf(p[2]), CastAge.valueOf(p[3]))
                }
                else -> {
                    val who = line.substringBefore(':', "").trim()
                    val words = line.substringAfter(':', "").trim()
                    require(who in voices && words.isNotEmpty()) { "$name: not a NAME: words line of a known voice: $line" }
                    lines += who to words
                }
            }
        }
        require(lang.isNotEmpty() && lines.isNotEmpty()) { "$name: needs @lang and lines" }
        return BenchClip(name, lang, voices, lines)
    }

    /**
     * [samples] without the silence before the first and after the last sample louder than [floor] (about −36 dBFS),
     * keeping [marginMs] each side, so a line's time is its speech, like a subtitle cue. All quiet → unchanged.
     */
    fun trim(samples: ShortArray, rate: Int, floor: Int = 500, marginMs: Int = 60): ShortArray {
        val first = samples.indexOfFirst { kotlin.math.abs(it.toInt()) > floor }
        if (first < 0) return samples
        val last = samples.indexOfLast { kotlin.math.abs(it.toInt()) > floor }
        val margin = rate * marginMs / 1000
        return samples.copyOfRange((first - margin).coerceAtLeast(0), (last + 1 + margin).coerceAtMost(samples.size))
    }

    /** Each line's (start, end) in the clip from the takes' lengths: [LEAD_MS], then the [GAPS_MS] in turn. */
    fun timeline(takeMs: List<Long>): List<Pair<Long, Long>> {
        var t = LEAD_MS
        return takeMs.mapIndexed { i, ms -> (t to t + ms).also { t += ms + GAPS_MS[i % GAPS_MS.size] } }
    }

    /**
     * The one-to-one mapping of answered ids to truth names with the most lines right (ties: the lower id first).
     * [predicted] per line: a speaker id, or null (unsure / unresolved).
     */
    fun bestMapping(truth: List<String>, predicted: List<String?>): Map<String, String> {
        val ids = predicted.filterNotNull().distinct().sortedWith(compareBy({ it.drop(1).toIntOrNull() ?: Int.MAX_VALUE }, { it }))
        val names = truth.distinct()
        val count = HashMap<Pair<String, String>, Int>()
        truth.zip(predicted).forEach { (t, p) -> if (p != null) count.merge(p to t, 1, Int::plus) }
        var best = emptyMap<String, String>()
        var bestScore = -1
        fun dfs(i: Int, used: Set<String>, acc: Map<String, String>, score: Int) {
            if (i == ids.size) { if (score > bestScore) { bestScore = score; best = acc }; return }
            for (n in names) if (n !in used) dfs(i + 1, used + n, acc + (ids[i] to n), score + (count[ids[i] to n] ?: 0))
            dfs(i + 1, used, acc, score)
        }
        dfs(0, emptySet(), emptyMap(), 0)
        return best
    }

    fun score(clip: BenchClip, predicted: List<String?>, genders: Map<String, CastGender>, unresolved: Int, found: Int): SpeakerScore {
        val truth = clip.lines.map { it.first }
        val mapping = bestMapping(truth, predicted)
        val speakerRight = truth.zip(predicted).count { (t, p) -> p != null && mapping[p] == t }
        val genderRight = truth.zip(predicted).count { (t, p) -> p != null && genders[p] == clip.voices.getValue(t).gender }
        return SpeakerScore(clip.name, truth.size, speakerRight, genderRight, predicted.count { it == null } - unresolved, unresolved,
            clip.voices.size, found, mapping)
    }

    fun passes(scores: List<SpeakerScore>): Boolean {
        val n = scores.sumOf { it.lines }.takeIf { it > 0 } ?: return false
        return scores.sumOf { it.speakerRight }.toDouble() / n >= SPEAKER_GATE && scores.sumOf { it.genderRight }.toDouble() / n >= GENDER_GATE
    }

    fun markdown(scores: List<SpeakerScore>, perLine: List<List<String>>, date: String, model: String, notes: List<String>): String = buildString {
        val n = scores.sumOf { it.lines }
        append("# Speaker bench (P12-0) — next-level §8\n\n")
        append("Date: ").append(date).append(" · model: ").append(model).append(" · prompt: `docs/prompts/speaker-pass.md` v1\n\n")
        append("Gate: speaker ≥ ").append(pct(SPEAKER_GATE)).append(", gender ≥ ").append(pct(GENDER_GATE)).append(" over all lines → **")
        append(if (passes(scores)) "passed" else "not passed").append("**\n\n")
        append("| Clip | Lines | Speakers (truth / found) | Speaker right | Gender right | Unsure | Unresolved |\n|---|---|---|---|---|---|---|\n")
        for (s in scores) {
            append("| ").append(s.clip).append(" | ").append(s.lines).append(" | ").append(s.truthSpeakers).append(" / ").append(s.foundSpeakers)
            append(" | ").append(ratio(s.speakerRight, s.lines)).append(" | ").append(ratio(s.genderRight, s.lines))
            append(" | ").append(s.unsure).append(" | ").append(s.unresolved).append(" |\n")
        }
        append("| **All** | ").append(n).append(" | ").append(scores.sumOf { it.truthSpeakers }).append(" / ").append(scores.sumOf { it.foundSpeakers })
        append(" | ").append(ratio(scores.sumOf { it.speakerRight }, n)).append(" | ").append(ratio(scores.sumOf { it.genderRight }, n))
        append(" | ").append(scores.sumOf { it.unsure }).append(" | ").append(scores.sumOf { it.unresolved }).append(" |\n\n")
        append("Unsure and unresolved lines count as wrong. Ids are matched to the script's names one to one, the best way.\n\n")
        append("## Lines\n\n| Clip | Line | Truth | Answer | Gender | Speaker ok |\n|---|---|---|---|---|---|\n")
        perLine.forEach { append("| ").append(it.joinToString(" | ")).append(" |\n") }
        if (notes.isNotEmpty()) { append("\n## Notes\n\n"); notes.forEach { append("- ").append(it).append('\n') } }
    }

    private fun pct(d: Double) = String.format(Locale.ROOT, "%.0f %%", d * 100)
    private fun ratio(a: Int, n: Int) = if (n == 0) "–" else String.format(Locale.ROOT, "%d / %d (%.0f %%)", a, n, a * 100.0 / n)
}
