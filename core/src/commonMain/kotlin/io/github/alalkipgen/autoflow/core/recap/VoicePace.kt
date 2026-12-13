package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.watch.ClipMatcher
import kotlin.math.roundToLong

/**
 * Voice pace (GLOSSARY): the syllables per second a voice really speaks, learned from its own takes, so ✨ Write script's
 * syllables per scene, lint's Too long for Recap and the clip matcher's estimate use the voice's speed instead of a fixed
 * [DEFAULT]. Pure rules; [VoicePaceStore] keeps one value per voice.
 *
 * A project gives one [Sample] per voice: the median pace of its current takes, each measured without its lead (the clip
 * matcher's own pace). A sample with under [MIN_SPEECH_MS] of speech or [MIN_SYLLABLES] syllables, or a median outside
 * [MIN_PACE]–[MAX_PACE], teaches nothing. The first sample is the pace; each later one moves it by a weight that grows
 * with the sample's speech ([weight]), so a long project counts for more and one short project cannot swing it.
 */
object VoicePace {
    /** The rate without a measurement: lint's `maxSyllablesPerSecond`, 4 syllables a second. */
    const val DEFAULT = 4.0
    const val MIN_SPEECH_MS = 30_000L
    const val MIN_SYLLABLES = 60
    const val MIN_PACE = 2.0
    const val MAX_PACE = 8.0
    /** The rate budgets use stays within these, whatever was measured. */
    const val BUDGET_MIN = 3.0
    const val BUDGET_MAX = 5.0
    /** A sample of this much speech or more moves the pace by [MAX_WEIGHT]. */
    private const val FULL_WEIGHT_MS = 600_000.0
    private const val MIN_WEIGHT = 0.2
    private const val MAX_WEIGHT = 0.5

    /** One project's measure of one voice: the median [pace] of its current takes, their speech and syllables. */
    data class Sample(val pace: Double, val speechMs: Long, val syllables: Int)

    /** The voice a take or lock names: `provider/model/voice`; null without a provider or voice. */
    fun key(provider: String?, model: String?, voice: String?): String? =
        if (provider.isNullOrBlank() || voice.isNullOrBlank()) null else "$provider/${model.orEmpty()}/$voice"

    /** The sample of [takes] (syllables, speech ms each), or null when it teaches nothing. */
    fun sample(takes: List<Pair<Int, Long>>): Sample? {
        val use = takes.filter { (syl, ms) -> syl >= 3 && ms >= 1_000 }
        val speech = use.sumOf { it.second }
        val syllables = use.sumOf { it.first }
        if (speech < MIN_SPEECH_MS || syllables < MIN_SYLLABLES) return null
        val median = ClipMatcher.medianPace(use) ?: return null
        return Sample(median, speech, syllables).takeIf { median in MIN_PACE..MAX_PACE }
    }

    /** How far a sample of [speechMs] moves the pace: its speech over 10 minutes, within 0.2–0.5. */
    fun weight(speechMs: Long): Double = (speechMs / FULL_WEIGHT_MS).coerceIn(MIN_WEIGHT, MAX_WEIGHT)

    /** The pace after [sample]: the sample itself when there was none ([old] null), else moved toward it by [weight]. */
    fun update(old: Double?, sample: Sample): Double {
        if (old == null) return sample.pace
        val w = weight(sample.speechMs)
        return old * (1 - w) + sample.pace * w
    }

    /** The rate budgets use for a measured [pace]: rounded to 0.1, within [BUDGET_MIN]–[BUDGET_MAX]. */
    fun budgetRate(pace: Double): Double = ((pace * 10).roundToLong() / 10.0).coerceIn(BUDGET_MIN, BUDGET_MAX)

    /** A sample of one voice in a project, and a print of the takes it came from (the same takes never count twice). */
    data class Measured(val key: String, val sample: Sample, val print: String)

    /**
     * The samples of [story]'s blocks in [recap]: each block's current take (chosen, else newest, never stale) by the
     * voice it names, its syllables ([SpokenText]) over its speech without the lead. Takes without a provider or voice
     * (made before the voice lock) are left out.
     */
    fun samples(recap: RecapV2, story: RecapStory, lexicon: Lexicon = Lexicon.EMPTY): List<Measured> =
        story.blocks.mapNotNull { b ->
            val take = RecapRulesV2.currentTake(recap, b, lexicon) ?: return@mapNotNull null
            val key = key(take.provider, take.model, take.voice) ?: return@mapNotNull null
            Triple(key, take, AudioCheck.syllables(SpokenText.of(b, lexicon)))
        }.groupBy { it.first }.mapNotNull { (key, takes) ->
            val sample = sample(takes.map { (_, t, syl) -> syl to t.spokenMs }) ?: return@mapNotNull null
            val print = Sha256.hex(takes.map { it.second.audio.value }.sorted().joinToString("\n").encodeToByteArray()).take(16)
            Measured(key, sample, print)
        }
}
