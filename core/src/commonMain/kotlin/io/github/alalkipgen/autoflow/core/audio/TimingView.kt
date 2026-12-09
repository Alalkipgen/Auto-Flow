package io.github.alalkipgen.autoflow.core.audio

import io.github.alalkipgen.autoflow.core.config.ToolsConfig

/**
 * Timing by eye: what the timing strip draws for one line — the short-term level as
 * bars, the measured speech ([AdaptiveSilence] with [DISPLAY], shorter pauses than cutting so a breath between words
 * shows) and the line marks, all in a [Window] around the line. Pure; the levels come from [LevelMeter]. Nothing here
 * says how the speech sounds — only where there is sound.
 */
object TimingView {
    /** Sound shown before and after the line. */
    const val PAD_MS = 1_500L
    /** The longest window read for one strip. */
    const val MAX_MS = 20_000L
    const val BARS = 96
    /** A start or end this far from the speech gets a note under the strip. */
    const val NOTE_MS = 250L
    val DISPLAY = ToolsConfig.Silence(mode = ToolsConfig.Silence.ADAPTIVE, minPauseMs = 200, minSpeechMs = 100, frameMs = 20)

    data class Window(val startMs: Long, val endMs: Long) {
        val lengthMs: Long get() = endMs - startMs
        /** Where [ms] falls, 0 … 1. */
        fun at(ms: Long): Float = if (lengthMs <= 0) 0f else ((ms - startMs).toFloat() / lengthMs).coerceIn(0f, 1f)
    }

    data class Line(val startMs: Long, val endMs: Long, val current: Boolean = false)

    /** [bars] 0 … 1 from the floor to full scale; [speech] in ms of the whole sound; null [floorDb] = nothing to measure. */
    data class View(val window: Window, val bars: List<Float>, val speech: List<AdaptiveSilence.Span>, val lines: List<Line>,
        val floorDb: Double?) {
        /** How far the current line's start / end sit from the speech under it, ms (+ = the speech comes later); null = none. */
        val startOffsetMs: Long? get() = offset({ it.startMs }) { it.startMs }
        val endOffsetMs: Long? get() = offset({ it.endMs }) { it.endMs }

        private fun offset(edge: (AdaptiveSilence.Span) -> Long, mark: (Line) -> Long): Long? {
            val l = lines.firstOrNull { it.current } ?: return null
            // An edge on the window's own edge is where the reading stopped, not where the speech did.
            return speech.filter { it.endMs > l.startMs - NEAR_MS && it.startMs < l.endMs + NEAR_MS }.map(edge)
                .filter { (it != window.startMs || it == 0L) && it != window.endMs }.minByOrNull { kotlin.math.abs(it - mark(l)) }?.minus(mark(l))
        }
    }

    /** Speech this close outside a line still counts as its speech. */
    private const val NEAR_MS = 500L

    /** [PAD_MS] around the line in whole seconds (the sound is read from a whole second), inside `[0, totalMs]`, at most [MAX_MS]. */
    fun window(startMs: Long, endMs: Long, totalMs: Long? = null): Window {
        val from = (startMs - PAD_MS).coerceAtLeast(0) / 1000 * 1000
        var to = (maxOf(endMs, startMs) + PAD_MS + 999) / 1000 * 1000
        if (totalMs != null && totalMs > 0) to = to.coerceAtMost(totalMs)
        to = to.coerceAtMost(from + MAX_MS)
        return Window(from, maxOf(from, to))
    }

    /** The strip for [all] levels ([frameMs] each, read from [asked]'s start) and the [lines] that touch the window. */
    fun view(asked: Window, all: FloatArray, frameMs: Int, lines: List<Line>, c: ToolsConfig.Silence = DISPLAY): View {
        // Only what was read and lies in the window: a sound that ends early gives a shorter window, never squeezed bars.
        val levels = all.copyOf(minOf(all.size.toLong(), (asked.lengthMs + frameMs - 1) / frameMs.coerceAtLeast(1)).toInt())
        val window = Window(asked.startMs, minOf(asked.endMs, asked.startMs + levels.size.toLong() * frameMs))
        val shown = lines.filter { it.endMs > window.startMs && it.startMs < window.endMs }
        val found = AdaptiveSilence.find(levels, frameMs, c)
            ?: return View(window, emptyList(), emptyList(), shown, null)
        val speech = found.speech.map { AdaptiveSilence.Span(window.startMs + it.startMs, minOf(window.endMs, window.startMs + it.endMs)) }
            .filter { it.endMs > it.startMs }
        val floor = found.floorDb
        // From the floor to 0 dB; a floor at or above 0 (a hand-edited tools.json) still gives bars, never NaN.
        val range = (-floor).coerceAtLeast(1.0)
        val count = minOf(BARS, levels.size)
        val bars = List(count) { b ->
            var top = LevelMeter.SILENT_DB
            for (i in b * levels.size / count until (b + 1) * levels.size / count) top = maxOf(top, levels[i])
            ((top - floor) / range).toFloat().coerceIn(0f, 1f)
        }
        return View(window, bars, speech, shown, floor)
    }
}
