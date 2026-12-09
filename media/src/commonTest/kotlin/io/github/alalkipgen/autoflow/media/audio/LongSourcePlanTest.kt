package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.dubbing.DubSpan
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.RemovalWindows
import io.github.alalkipgen.autoflow.media.render.DubPicture
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.render.FilterGraphFile
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A whole day of source (docs/specs/dubbing.md, Long sources) planned without ffmpeg: the voice windows, the picture
 * pieces and the voice-removal windows cover 24 h end to end with no gap and no cue cut, and every command the
 * export would start keeps each argument under [FilterGraphFile.INLINE_MAX] and the whole command under Windows' limit.
 */
class LongSourcePlanTest {
    private val day = 24L * 3_600_000
    private val everyMs = 7_400L

    /** A line every 7.4 s, each up to 3.5 s, from 997 takes (a long dub reuses no file but the names repeat here). */
    private fun cues(totalMs: Long) = (0 until totalMs / everyMs).map { k ->
        DubCue("artifacts/au_${k % 997}.wav", k * everyMs, 40, 3_500)
    }

    private fun spans(totalMs: Long) = cues(totalMs).map { DubSpan(it.atMs, it.atMs + 3_000) }

    /** Remembers every command and answers each one with success. */
    private class Tools : ToolRunner {
        val commands = mutableListOf<List<String>>()
        override suspend fun run(command: List<String>, workDir: String, timeoutMs: Long, keepOutput: Boolean, onLine: (String) -> Unit): ToolExec {
            commands += command
            return ToolExec.Done(0, "", emptyList(), 5, false)
        }
    }

    @Test fun aDayOfVoiceIsCutBetweenLinesInTenMinuteWindows() {
        val cues = cues(day)
        val cuts = DubMixer.windows(cues, day)
        assertTrue(cuts.size in 144..145, "${cuts.size} windows")
        assertEquals(0L, cuts.first().first)
        assertEquals(day, cuts.last().second)
        cuts.zipWithNext().forEach { (a, b) -> assertEquals(a.second, b.first, "no gap at ${a.second}") }
        cuts.dropLast(1).forEach { (from, to) -> assertTrue(to - from in 600_000L..603_500L, "$from–$to") }
        val ends = cuts.map { it.second }.toSet()
        cues.forEach { c -> assertTrue(ends.none { it > c.atMs && it < c.atMs + c.maxMs }, "a cut inside the line at ${c.atMs}") }
    }

    @Test fun everyCommandOfADayKeepsItsArgumentsShort() = runTest {
        val fs = InMemoryFileSystem()
        val tools = Tools()
        val runner = FfmpegRunner(tools, "ffmpeg", fs)
        val voice = DubMixer.voicePlan(cues(day), day, 50)
        assertTrue(voice.windows.size in 144..145)
        assertEquals(cues(day).size, voice.windows.sumOf { w -> w.stems.sumOf { s -> s.args.count { it == "-i" } } }, "every line in one stem")
        val sound = DubSound(0.15, 1.0, spans(day), 300, DubBgm("music.mp3", 0.3, 0.1))
        val audio = DubMixer.audioArgs("source/movie.mp4", voice.list, day, sound, true, "192k")
        assertTrue(FilterGraphFile.longGraphs(audio).isNotEmpty(), "a day's ducking needs a graph file")
        val picture = DubMixer.picturePlan("source/movie.mp4", day, DubPicture(ass = "exports/dub.ass"), assKey = "ass-key")!!
        assertEquals(144, picture.pieces.size)
        assertEquals(day, picture.pieces.sumOf { it.durationMs }, "the pieces make the whole day")
        val jobs = voice.tasks + MediaTaskJob(DubMixer.AUDIO, audio, "exports/dub-parts/audio.m4a", day) + picture.pieces +
            MediaTaskJob(DubMixer.EXPORT, DubMixer.joinArgs(picture.list, "exports/dub-parts/audio.m4a", day), "exports/dub.mp4", day)
        for (job in jobs) {
            val args = job.args.map { if (it == MediaTaskJob.PART) "/work/${job.output}.part" else it }
            assertIs<FfmpegRunner.Outcome.Rendered>(runner.render(args, "/work", job.durationMs))
        }
        assertEquals(jobs.size, tools.commands.size)
        for (cmd in tools.commands) {
            assertTrue(cmd.all { it.length <= FilterGraphFile.INLINE_MAX }, "an argument of ${cmd.maxOf { it.length }} characters")
            assertTrue(cmd.sumOf { it.length + 3 } < 32_767, "a command of ${cmd.sumOf { it.length + 3 }} characters")
        }
        assertEquals(emptyList<String>(), fs.list("/work/${FilterGraphFile.DIR}"), "no graph file left")
    }

    @Test fun theDuckingGrowsInStepWithTheLength() {
        val hour = 3_600_000L
        val one = DubMixer.envelope(spans(hour), 0.15, 1.0, 300).length.toDouble()
        val whole = DubMixer.envelope(spans(day), 0.15, 1.0, 300).length.toDouble()
        val ratio = whole / one
        assertTrue(ratio in 22.0..28.0, "a day's ducking is $ratio × an hour's")
    }

    @Test fun aDayOfVoiceRemovalIsWindowedWithoutOverflow() {
        val total = day / 1000 * 44_100
        assertTrue(total > Int.MAX_VALUE, "more frames than an Int holds")
        val windows = RemovalWindows.of(total)
        assertEquals(144, windows.size)
        assertEquals(0L, windows.first().keepFrom)
        assertEquals(total, windows.last().keepTo)
        assertTrue(windows.last().last && windows.dropLast(1).none { it.last })
        windows.zipWithNext().forEach { (a, b) ->
            assertEquals(RemovalWindows.FADE, a.keepTo - b.keepFrom, "window ${b.index} shares the fade with the one before")
            assertTrue(a.readFrom <= a.keepFrom && a.readTo >= a.keepTo && a.readFrom >= 0)
        }
        assertTrue(windows.all { it.readTo - it.readFrom <= RemovalWindows.SIZE + 2 * RemovalWindows.MARGIN + RemovalWindows.FADE + 4_410 })
    }
}
