package io.github.alalkipgen.autoflow.ui.export

import io.github.alalkipgen.autoflow.ai.prompts.PromptsV2
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.audio.AudioCheckCache
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.quality.ReadBackCache
import io.github.alalkipgen.autoflow.core.quality.ReadBackCompare
import io.github.alalkipgen.autoflow.core.quality.ReadBackFinding
import io.github.alalkipgen.autoflow.core.recap.FitStatus
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.PreflightCheck
import io.github.alalkipgen.autoflow.core.recap.RecapFit
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.recap.RecapStory
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.SmartFitConfig
import io.github.alalkipgen.autoflow.core.recap.SpokenText
import io.github.alalkipgen.autoflow.core.text.LintLine
import io.github.alalkipgen.autoflow.core.text.LintOptions
import io.github.alalkipgen.autoflow.core.text.LintRule
import io.github.alalkipgen.autoflow.core.text.NumberSpeech
import io.github.alalkipgen.autoflow.ui.quality.AudioChecks
import io.github.alalkipgen.autoflow.ui.quality.LintChecks
import io.github.alalkipgen.autoflow.ui.quality.ReadBacks
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.merge

/**
 * The quality part of the Export pre-flight, by story block — lint, AMBIGUOUS numbers, the
 * AudioCheck of each playing take and of the last export's mix, and read-back. Read from what is already known (the
 * project's `.cache/audio-check/` and `.cache/read-back/`); nothing is sent or paid for here, and a take not measured
 * yet is only asked of the local AudioCheck. Each part comes through its lambda (null = not set up): [lint],
 * [audio], [readBack]; numbers count while numbers-as-words is on. Warn only — the export gates stay as they are.
 */
class PreflightQuality(
    private val fs: FileSystem,
    private val lint: () -> LintChecks? = { null },
    private val audio: () -> AudioChecks? = { null },
    private val readBack: () -> ReadBacks? = { null },
) {
    /** A measurement or read-back that landed (the Export screen refreshes its report). */
    val changes: Flow<Any> get() = merge(*listOfNotNull<Flow<Any>>(audio()?.measured, readBack()?.heard).toTypedArray())

    /** The last export's mix: its AudioCheck hash ([AudioChecks.mixHash]) and loudness target. */
    data class Mix(val hash: String, val targetLufs: Double?)

    fun of(dir: String, recap: RecapV2, story: RecapStory, lexicon: Lexicon = Lexicon.EMPTY, fit: SmartFitConfig = SmartFitConfig(),
        mix: Mix? = null): PreflightCheck.Quality {
        val rows = RecapFit.rows(recap, story, lexicon, fit).associateBy { it.block }
        val spoken = story.blocks.associate { it.id to SpokenText.of(it, lexicon) }
        val takes = story.blocks.mapNotNull { b -> RecapRulesV2.currentTake(recap, b, lexicon)?.let { b.id to it.audio.value } }.toMap()
        val lintCounts = lint()?.check(story.blocks.filter { !it.film }.map { b -> LintLine(b.id, b.textMy, spoken.getValue(b.id), RecapFit.budgetMs(rows[b.id]?.sceneMs ?: b.durationMs, recap.blockLead(b.id)) / 1000.0) },
            LintOptions(numbersAsWords = lexicon.numbers != null, reportedSpeech = story.prompts == PromptsV2.VERSION,
                maxSyllablesPerSecond = story.rate))
            ?.mapValues { (_, found) -> found.count { it.rule != LintRule.NUMBER } }
        val numbers = lexicon.numbers?.let { n -> spoken.mapValues { (_, text) -> n.analyze(text).count { it.kind == NumberSpeech.Kind.AMBIGUOUS } } }
        val checks = audio()
        val audioCounts = checks?.let { c ->
            c.requestArtifacts(dir, takes.values.map { io.github.alalkipgen.autoflow.core.model.ArtifactId(it) })
            val cache = AudioCheckCache(fs, dir)
            val metrics = takes.mapNotNull { (block, hash) -> cache.get(hash)?.metrics?.let { block to it } }.toMap()
            val median = AudioCheck.median(metrics.values.mapNotNull { it.lufs })
            metrics.mapValues { (block, m) ->
                val over = rows[block]?.takeIf { it.status == FitStatus.RUNS_ON }?.let { it.overMs / 1000.0 }
                c.findings(m, spoken[block], median, over).size
            }
        }
        val mixCount = if (checks == null || mix == null) null else AudioCheckCache(fs, dir).get(mix.hash)?.metrics?.let { m ->
            checks.findings(m, mix = true, targetLufs = mix.targetLufs ?: AudioCheck.DEFAULT_TARGET_LUFS).size
        }
        val heard = readBack()?.let { rb ->
            val cache = ReadBackCache(fs, dir)
            val compare = ReadBackCompare(rb.config)
            takes.filterKeys { spoken[it]?.isNotBlank() == true }.mapValues { (block, hash) ->
                cache.get(hash)?.let { compare.compare(spoken.getValue(block), it.heard).finding != ReadBackFinding.SAME }
            }
        }
        return PreflightCheck.Quality(lint = lintCounts, numbers = numbers, audio = audioCounts, readBack = heard, mix = mixCount)
    }
}
