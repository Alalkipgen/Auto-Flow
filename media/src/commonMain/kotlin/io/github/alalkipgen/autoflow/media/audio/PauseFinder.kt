package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.audio.AdaptiveSilence
import io.github.alalkipgen.autoflow.core.audio.LevelMeter
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner

/**
 * The pauses of a sound, for cutting it. `silence.mode` fixed = `silencedetect` at the
 * caller's own threshold and gap, as before. Adaptive = the sound read as mono [RATE] Hz PCM in windows of
 * [AudioMeasure.WINDOW_SEC] into one scratch file of [scratchDir] → [LevelMeter] → [AdaptiveSilence]; when the samples
 * cannot be read or there are none, `silencedetect` at [AudioFilters.SILENCE_THRESHOLD_DB] with the adaptive min pause.
 * Null = ffmpeg failed.
 */
class PauseFinder(private val tools: ToolRunner, private val ffmpeg: String, private val fs: FileSystem) {
    /** [floorDb] = the adaptive floor used; null = a fixed threshold. */
    data class Found(val pauses: List<AudioFilters.Silence>, val floorDb: Double?)

    /** [leadMs] = the video's Source sound alignment lead, so pauses land on the picture's timeline (0 for a sound file). */
    suspend fun find(input: String, workDir: String, scratchDir: String, timeoutMs: Long, silence: ToolsConfig.Silence,
        fixedDb: Int, fixedGapMs: Long, leadMs: Long = 0): Found? {
        if (silence.adaptive) adaptive(input, workDir, scratchDir, timeoutMs, silence, leadMs)?.let { return it }
        val (db, gap) = if (silence.adaptive) AudioFilters.SILENCE_THRESHOLD_DB to silence.minPauseMs else fixedDb to fixedGapMs
        val r = tools.run(listOf(ffmpeg) + AudioFilters.silenceDetectArgs(input, gap, db, leadMs), workDir, timeoutMs, keepOutput = true) {}
        if (r !is ToolExec.Done || r.timedOut || r.exitCode != 0) return null
        return Found(AudioFilters.parseSilences(r.output), null)
    }

    private suspend fun adaptive(input: String, workDir: String, scratchDir: String, timeoutMs: Long, c: ToolsConfig.Silence, leadMs: Long): Found? {
        val meter = LevelMeter(RATE, c.frameMs.coerceAtLeast(1))
        val scratch = joinPath(scratchDir, SCRATCH)
        val full = RATE * 2L * AudioMeasure.WINDOW_SEC
        try {
            for (w in 0 until AudioMeasure.MAX_WINDOWS) {
                val r = tools.run(listOf(ffmpeg) + AudioMeasure.pcmArgs(input, scratch, w * AudioMeasure.WINDOW_SEC, AudioMeasure.WINDOW_SEC, RATE, leadMs),
                    workDir, timeoutMs, keepOutput = false) {}
                if (r !is ToolExec.Done || r.timedOut || r.exitCode != 0) return null
                val bytes = runCatching { fs.read(scratch) }.getOrElse { if (w == 0) return null else ByteArray(0) }
                meter.feed(bytes)
                if (bytes.size < full) break
            }
        } finally {
            runCatching { fs.writeDurably(scratch, ByteArray(0)) } // the scratch stays, empty: FileSystem has no delete
        }
        val found = AdaptiveSilence.find(meter.levels(), meter.frameMs, c) ?: return null
        return Found(found.pauses.map { AudioFilters.Silence(it.startMs / 1000.0, it.endMs / 1000.0) }, found.floorDb)
    }

    companion object {
        /** Enough for a level: speech energy sits well below 4 kHz, and a minute is under 1 MB. */
        const val RATE = 8_000
        const val SCRATCH = "pause-levels.pcm"
    }
}
