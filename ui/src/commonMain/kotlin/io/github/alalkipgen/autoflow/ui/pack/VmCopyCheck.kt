package io.github.alalkipgen.autoflow.ui.pack

import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.media.audio.SoundMatch
import io.github.alalkipgen.autoflow.media.audio.SpanPcm
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * VM render's copy check (docs/specs/vm-work.md): a copy of the video that is not the same file renders only with the
 * phone video's picture size, its length within [LENGTH_SLACK_MS], and the package's aligned sound lining up with the
 * copy's sound within one frame on [SPANS] spans across the film. The copy's own record then serves this render.
 */
object VmCopyCheck {
    const val LENGTH_SLACK_MS = 1_000L
    const val SPANS = 5
    const val SPAN_MS = 20_000L
    const val MARGIN_MS = 1_000
    /** Spans with sound needed (fewer in a short film). */
    const val MIN_HEARD = 3
    private const val MIN_SPAN_MS = 3_000L

    /** [file] from [fromMs] to [toMs] as mono samples at [SpanPcm.RATE], read with [leadMs]; null when it cannot. */
    fun interface Read {
        suspend fun span(file: String, fromMs: Long, toMs: Long, leadMs: Long): ShortArray?
    }

    sealed interface Result {
        /** The copy passed: render with its own record. */
        data class Ok(val copy: SourceVideo) : Result
        data class Refused(val reason: String) : Result
    }

    /** [copy] = the copy's probe at [copyFile]; [sound] = the package's sound file, null when it has none. */
    suspend fun check(phone: SourceVideo, sound: String?, copy: SourceVideo, copyFile: String, read: Read): Result {
        if (copy.width != phone.width || copy.height != phone.height) {
            return Result.Refused("The copy is ${copy.width}×${copy.height}; the project's video is ${phone.width}×${phone.height}.")
        }
        if (abs(copy.durationMs - phone.durationMs) > LENGTH_SLACK_MS) {
            return Result.Refused("The copy is ${secs(copy.durationMs)} long; the project's video is ${secs(phone.durationMs)}.")
        }
        sound ?: return Result.Refused("The package has no sound to check another copy against: give the same file with --source.")
        val length = minOf(phone.durationMs, copy.durationMs)
        val spanMs = minOf(SPAN_MS, length - 2 * MARGIN_MS)
        if (spanMs < MIN_SPAN_MS) return Result.Refused("The video is too short to check another copy: give the same file with --source.")
        val frameMs = 1000.0 / (phone.fps?.takeIf { it > 0 } ?: 25.0)
        val room = length - 2 * MARGIN_MS - spanMs
        var heard = 0
        for (i in 0 until SPANS) {
            val from = MARGIN_MS + (room * (i + 0.5) / SPANS).roundToLong()
            val a = read.span(sound, from, from + spanMs, 0) ?: return Result.Refused("The package's sound cannot be read.")
            val b = read.span(copyFile, from - MARGIN_MS, from + spanMs + MARGIN_MS, copy.audioLeadMs)
                ?: return Result.Refused("The copy's sound cannot be read.")
            val lag = SoundMatch.lag(a, b, SpanPcm.RATE, MARGIN_MS) ?: continue
            heard++
            if (lag.score < SoundMatch.ALIKE) return Result.Refused("The copy's sound at ${secs(from)} is not the project's video's sound.")
            if (abs(lag.ms) > frameMs) {
                return Result.Refused("The copy's sound at ${secs(from)} is ${lag.ms} ms off the project's video, more than one frame.")
            }
        }
        if (heard < minOf(MIN_HEARD, SPANS)) return Result.Refused("The copy has too little sound to check: give the same file with --source.")
        return Result.Ok(copy)
    }

    private fun secs(ms: Long): String = "${ms / 60_000}:${((ms / 1000) % 60).toString().padStart(2, '0')}"
}
