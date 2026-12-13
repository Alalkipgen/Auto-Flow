package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.recap.SrtCue

/** One compiled movie interval. Identity is a story block ID + its clip ordinal, never a picked-scene index. */
data class RecapTimelineClip(
    val blockId: String,
    val clipOrdinal: Int,
    val outputFromMs: Long,
    val outputToMs: Long,
    val sourceFromMs: Long,
    val sourceRate: Float,
    val movieDurationMs: Long,
    /** Freeze frame: only this much of the movie plays, then its last frame holds (null = the whole interval plays). */
    val sourceDurationMs: Long? = null,
    /** A film moment's interval: the render plays the film's own sound here; the preview marks it (🎬 Film moment). */
    val film: Boolean = false,
) {
    val key: String get() = "$blockId:$clipOrdinal"
    val durationMs: Long get() = outputToMs - outputFromMs
    /**
     * The export holds the last movie frame when a fitted interval runs beyond EOF, and after a held clip's played
     * length (the frame on screen just before it ends, as the export's last read frame).
     */
    fun sourceAt(outputMs: Long): Long {
        val held = sourceDurationMs?.let { sourceFromMs + it - 1 } ?: Long.MAX_VALUE
        return (sourceFromMs + ((outputMs - outputFromMs).coerceIn(0, durationMs) * sourceRate).toLong())
            .coerceAtMost(held).coerceIn(0, (movieDurationMs - 1).coerceAtLeast(0))
    }
    /** Freeze frame: the output time from which the last played frame holds; null when the whole interval plays. */
    val holdFromMs: Long? get() = sourceDurationMs?.let { outputFromMs + (it / sourceRate).toLong() }?.takeIf { it < outputToMs }

    /** Only invert within THIS interval: repeated/disjoint source ranges are not globally invertible. */
    fun outputAt(sourceMs: Long): Long = (outputFromMs + ((sourceMs - sourceFromMs).coerceAtLeast(0) / sourceRate).toLong())
        .coerceIn(outputFromMs, outputToMs)
}

/**
 * Shared explicit output timeline for player seeking, active block/clip, captions and native layers. [voice] are the
 * render's voice cues: each voiced block's take at its output start + its block lead (`FitRow.leadMs`), at its SmartFit speed,
 * its own lead cut (take onset).
 */
data class RecapTimeline(val clips: List<RecapTimelineClip>, val captions: List<SrtCue>, val voice: List<VoiceCue> = emptyList(),
    /** Word karaoke steps of the [captions] that have them. */
    val karaoke: Map<SrtCue, List<KaraokeStep>> = emptyMap()) {
    val durationMs: Long get() = clips.lastOrNull()?.outputToMs ?: 0
    fun clipAt(outputMs: Long): RecapTimelineClip? = clips.firstOrNull { outputMs >= it.outputFromMs && outputMs < it.outputToMs }
    fun captionsAt(outputMs: Long): List<SrtCue> = captions.filter { outputMs >= it.startMs && outputMs < it.endMs }

    /** The voice cue speaking at [outputMs] (the last one started), or null before the first. */
    fun voiceAt(outputMs: Long): VoiceCue? = voice.lastOrNull { it.startMs <= outputMs }
}
