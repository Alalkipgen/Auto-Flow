package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.audio.AudioMetrics
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.model.DubOriginal
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import kotlin.math.ceil
import kotlin.math.roundToLong

/** Where line [n] ([id])'s dub voice speaks in the mix; [measured] = placed by its take's AudioCheck, else by the take's voiced length. */
data class DubVoice(val id: String, val n: Int, val startMs: Long, val endMs: Long, val measured: Boolean = false)

enum class DubCoverageKind { NOT_DUBBED, OVERLAP, LEAK }

/** One finding on line [n] ([id]): [ms] = how long its voice runs into line [other]'s (OVERLAP) or the original voice is heard (LEAK). */
data class DubCoverageFinding(val kind: DubCoverageKind, val id: String, val n: Int, val ms: Long = 0, val other: String? = null)

/**
 * Dub coverage for the Export pre-flight: the original's spoken lines with no dub voice in the mix ([notDubbed]: nothing to
 * say, or no current take yet), voices running into another by more than `dubbing.maxOverlapMs` ([overlaps]), and —
 * only while the original is lowered under the voice (Lower + duck) — the dubbed lines where the original is heard
 * back up for `dubbing.minLeakMs` or more ([leaks]; a line without a voice is only in [notDubbed]; null = it is not ducked, so there are no gaps). [measured] of the [voices] were placed by AudioCheck. Warn only.
 */
data class DubCoverageReport(val notDubbed: List<DubCoverageFinding>, val overlaps: List<DubCoverageFinding>,
    val leaks: List<DubCoverageFinding>?, val voices: Int, val measured: Int) {
    val clean: Boolean get() = notDubbed.isEmpty() && overlaps.isEmpty() && leaks.orEmpty().isEmpty()
}

/**
 * Coverage of a dub, measured from the timelines and AudioCheck, never by listening: the
 * subtitle times say where the original speaks, the mix's placement (as [DubExport.voiced]: at the line's start, the
 * take's lead skipped, at its speed, cut at its slot) and each take's AudioCheck (its lead and tail silences, when
 * measured) say where the dub's voice speaks, and the duck spans ([DubDuck.spans], padded) say where the original is down.
 */
object DubCoverage {
    private val SOUND_TAG = Regex("""\[[^\]]*]|\([^)]*\)|[♪♫♬#*]""")

    /** The original says something: letters or digits are left once sound tags (`[door slams]`, `(music)`, ♪) are taken out. */
    fun isSpeech(text: String): Boolean = SOUND_TAG.replace(text, " ").any { it.isLetterOrDigit() }

    /**
     * Each voiced line's voice in the mix. With its take's AudioCheck [metrics] (by artifact hash) the voice is the
     * take's speech — from its lead silence to where its tail silence starts — else the take's voiced length.
     */
    fun voices(tool: DubbingTool?, doc: SubtitleDoc, videoMs: Long, minGapMs: Long, maxVoiceSpeed: Double, lexicon: Lexicon,
        limits: Map<String, Double> = emptyMap(), metrics: (hash: String) -> AudioMetrics? = { null }): List<DubVoice> {
        val places = DubRules.places(tool, doc, videoMs, minGapMs, lexicon, maxVoiceSpeed, limits)
        return doc.cues.mapIndexedNotNull { i, c ->
            if (DubRules.sayText(c, lexicon).isEmpty()) return@mapIndexedNotNull null
            val take = DubRules.currentTake(tool, c, lexicon) ?: return@mapIndexedNotNull null
            val at = places[i]
            val speed = DubFit.of(take.ms, c.endMs - c.startMs, at.slotMs, DubRules.speedLimit(tool, c, maxVoiceSpeed, limits)).speed.coerceAtLeast(1.0)
            val m = metrics(take.au.value)?.takeIf { it.durationSec > 0 }
            val from = m?.let { (it.leadSec * 1000).roundToLong() - take.leadMs }?.coerceAtLeast(0) ?: 0
            val to = m?.let { ((it.durationSec - it.tailSec) * 1000).roundToLong() - take.leadMs } ?: take.ms
            val start = at.startMs + ceil(from / speed).toLong()
            val end = at.startMs + minOf(ceil(to / speed).toLong(), at.slotMs)
            DubVoice(c.id, i + 1, start, maxOf(end, start + 1), m != null)
        }
    }

    fun check(tool: DubbingTool?, doc: SubtitleDoc, videoMs: Long, c: ToolsConfig.Dubbing, lexicon: Lexicon,
        limits: Map<String, Double> = emptyMap(), metrics: (hash: String) -> AudioMetrics? = { null }): DubCoverageReport {
        val voices = voices(tool, doc, videoMs, c.minGapMs, c.maxVoiceSpeed, lexicon, limits, metrics)
        val voiced = voices.map { it.id }.toSet()
        val notDubbed = doc.cues.mapIndexedNotNull { i, cue ->
            DubCoverageFinding(DubCoverageKind.NOT_DUBBED, cue.id, i + 1).takeIf { isSpeech(cue.text) && cue.id !in voiced }
        }
        val sorted = voices.sortedWith(compareBy({ it.startMs }, { it.n }))
        val overlaps = sorted.mapIndexedNotNull { k, v ->
            sorted.drop(k + 1).takeWhile { it.startMs < v.endMs }.map { o -> o to minOf(v.endMs, o.endMs) - o.startMs }.maxByOrNull { it.second }
                ?.takeIf { it.second > c.maxOverlapMs }?.let { (o, ms) -> DubCoverageFinding(DubCoverageKind.OVERLAP, v.id, v.n, ms, o.id) }
        }.sortedBy { it.n }
        val original = tool?.original ?: DubOriginal()
        val leaks = if (!original.ducked) null else {
            val down = DubDuck.spans(tool, doc, videoMs, c, lexicon, limits)
            doc.cues.mapIndexedNotNull { i, cue ->
                // A line without a voice is NOT_DUBBED already: it is not counted again here.
                if (!isSpeech(cue.text) || cue.endMs <= cue.startMs || cue.id !in voiced) return@mapIndexedNotNull null
                val heard = (cue.endMs - cue.startMs) - covered(cue.startMs, cue.endMs, down)
                DubCoverageFinding(DubCoverageKind.LEAK, cue.id, i + 1, heard).takeIf { heard >= c.minLeakMs }
            }
        }
        return DubCoverageReport(notDubbed, overlaps, leaks, voices.size, voices.count { it.measured })
    }

    /** How much of [startMs]…[endMs] the (merged, non-overlapping) [spans] cover. */
    private fun covered(startMs: Long, endMs: Long, spans: List<DubSpan>): Long =
        spans.sumOf { s -> (minOf(endMs, s.endMs) - maxOf(startMs, s.startMs)).coerceAtLeast(0) }
}
