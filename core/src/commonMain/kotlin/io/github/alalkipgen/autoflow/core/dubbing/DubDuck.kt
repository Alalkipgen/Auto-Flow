package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc

/** Where the dub's voice is heard: from [startMs] to [endMs] (ms of the video). */
data class DubSpan(val startMs: Long, val endMs: Long)

/**
 * Ducking by the dub's own timeline: the voice spans are known before the mix (each line from its start to where
 * its voice stops), so the original sound and the background music go down while the Burmese voice speaks and come back
 * between lines — the same in the preview and in the export, with no compressor guessing from the sound. Lines closer than
 * [holdMs] stay down together (no pumping in short pauses); each change is a [rampMs] linear fade outside the span.
 */
object DubDuck {
    /** The music while the voice speaks, as a share of its volume. */
    const val MUSIC_UNDER_VOICE = 0.35

    /**
     * The voice spans of every line that has a current take (as [DubExport.voiced] places it): the line's voice start
     * (`DubRules.places`) to its voice's end at its speed, cut at its slot.
     */
    fun voiceSpans(tool: DubbingTool?, doc: SubtitleDoc, videoMs: Long, minGapMs: Long, maxVoiceSpeed: Double, lexicon: Lexicon,
        limits: Map<String, Double> = emptyMap()): List<DubSpan> {
        val places = DubRules.places(tool, doc, videoMs, minGapMs, lexicon, maxVoiceSpeed, limits)
        return doc.cues.mapIndexedNotNull { i, c ->
            if (DubRules.sayText(c, lexicon).isEmpty()) return@mapIndexedNotNull null
            val take = DubRules.currentTake(tool, c, lexicon) ?: return@mapIndexedNotNull null
            val at = places[i]
            val speed = DubFit.of(take.ms, c.endMs - c.startMs, at.slotMs, DubRules.speedLimit(tool, c, maxVoiceSpeed, limits)).speed.coerceAtLeast(1.0)
            val heard = minOf(kotlin.math.ceil(take.ms / speed).toLong(), at.slotMs).coerceAtLeast(1)
            DubSpan(at.startMs, at.startMs + heard)
        }
    }

    /**
     * The spans the original and the music go down in: [voiceSpans], padded (dub coverage; every project now
     * ) by `dubbing.duckPadStartMs` before each voice and `duckPadEndMs` after it, then [merge]d.
     */
    fun spans(tool: DubbingTool?, doc: SubtitleDoc, videoMs: Long, c: ToolsConfig.Dubbing, lexicon: Lexicon,
        limits: Map<String, Double> = emptyMap()): List<DubSpan> {
        val voice = voiceSpans(tool, doc, videoMs, c.minGapMs, c.maxVoiceSpeed, lexicon, limits)
        return merge(pad(voice, c.duckPadStartMs, c.duckPadEndMs), c.duckHoldMs, c.duckRampMs)
    }

    /** Each span [startMs] earlier (never before 0) and [endMs] later. */
    fun pad(spans: List<DubSpan>, startMs: Long, endMs: Long): List<DubSpan> =
        spans.map { DubSpan((it.startMs - startMs.coerceAtLeast(0)).coerceAtLeast(0), it.endMs + endMs.coerceAtLeast(0)) }

    /** [spans] in time order, joined when the pause between two is shorter than [holdMs] or than two ramps. */
    fun merge(spans: List<DubSpan>, holdMs: Long, rampMs: Long): List<DubSpan> {
        val gap = maxOf(holdMs, 2 * ramp(rampMs))
        val out = mutableListOf<DubSpan>()
        spans.filter { it.endMs > it.startMs }.sortedBy { it.startMs }.forEach { s ->
            val last = out.lastOrNull()
            if (last != null && s.startMs - last.endMs < gap) out[out.size - 1] = last.copy(endMs = maxOf(last.endMs, s.endMs)) else out += s
        }
        return out
    }

    /** How far down the sound is at [atMs], 0 (between lines) – 1 (under the voice), over [merge]d [spans]. */
    fun depth(atMs: Long, spans: List<DubSpan>, rampMs: Long): Double {
        val r = ramp(rampMs).toDouble()
        val sum = spans.sumOf { s -> minOf((atMs - (s.startMs - r)) / r, ((s.endMs + r) - atMs) / r).coerceIn(0.0, 1.0) }
        return sum.coerceAtMost(1.0)
    }

    /** The level at [atMs]: [under] while the voice speaks, [between] between lines, linear in the ramps. */
    fun level(atMs: Long, spans: List<DubSpan>, under: Double, between: Double, rampMs: Long): Double =
        between - (between - under) * depth(atMs, spans, rampMs)

    /** Where chosen music is kept in the project: `library/music-<12 hex of its SHA-256>.<ext>` (a new file = a new name). */
    fun musicFile(hash: String, ext: String): String = "library/music-${hash.take(12)}.$ext"

    /** A ramp is at least 20 ms (never a division by zero). */
    fun ramp(rampMs: Long): Long = rampMs.coerceAtLeast(20)
}
