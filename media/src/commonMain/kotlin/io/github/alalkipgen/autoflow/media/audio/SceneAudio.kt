package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.recap.AudioChunk
import io.github.alalkipgen.autoflow.media.render.RenderCompiler
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner

/**
 * The sound of one Transcribe request: only the movie ranges of [AudioChunk] — never the
 * picture, never the whole movie — cut (`-ss <in> -t <length>` per range), joined in order and encoded as mono
 * 16 kHz AAC at 32 kbit/s (`.m4a`, ≈ 2.4 MB for the 10-minute maximum).
 */
class SceneAudio(private val tools: ToolRunner, private val ffmpeg: String) {
    /** Writes [out]; null = done, else the reason. */
    suspend fun cut(movie: String, chunk: AudioChunk, out: String, workDir: String, leadMs: Long = 0): String? {
        if (chunk.scenes.isEmpty()) return "no scenes"
        val timeout = 120_000L + chunk.durationMs
        return when (val r = tools.run(listOf(ffmpeg) + args(movie, chunk, out, leadMs), workDir, timeout, keepOutput = false) {}) {
            is ToolExec.CannotStart -> "ffmpeg cannot start: ${r.message}"
            is ToolExec.Done -> when {
                r.timedOut -> "ffmpeg took longer than ${timeout / 1000} s"
                r.exitCode != 0 -> r.tail.lastOrNull { it.isNotBlank() } ?: "ffmpeg exit ${r.exitCode}"
                else -> null
            }
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val BITRATE = "32k"
        const val MIME = "audio/mp4"

        /** Each range on the picture's timeline (Source sound alignment: [leadMs] from the probe), exactly its length. */
        fun args(movie: String, chunk: AudioChunk, out: String, leadMs: Long = 0): List<String> = buildList {
            addAll(listOf("-hide_banner", "-y", "-nostdin"))
            chunk.scenes.forEach { s ->
                addAll(SourceSound.input(leadMs))
                addAll(listOf("-ss", secs(s.inMs), "-t", secs(SourceSound.readMs(s.durationMs, leadMs)), "-i", movie))
            }
            val n = chunk.scenes.size
            val graph = chunk.scenes.mapIndexed { i, s -> "[$i:a:0]${SourceSound.ALIGN},atrim=duration=${secs(s.durationMs)}[s$i]" }.joinToString(";") +
                ";" + (0 until n).joinToString("") { "[s$it]" } + "concat=n=$n:v=0:a=1[a]"
            addAll(listOf("-filter_complex", graph, "-map", "[a]", "-vn", "-sn", "-dn"))
            addAll(listOf("-ac", "1", "-ar", SAMPLE_RATE.toString(), "-c:a", "aac", "-b:a", BITRATE, "-f", "mp4", out))
        }

        /** Milliseconds → `s.mmm` (below zero = 0: a seek or length). */
        fun secs(ms: Long): String = RenderCompiler.sec(maxOf(0, ms))
    }
}
