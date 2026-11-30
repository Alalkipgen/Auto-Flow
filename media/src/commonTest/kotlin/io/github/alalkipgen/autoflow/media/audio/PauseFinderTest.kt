package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.media.tool.FakeToolRunner
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P11-9 (D-156): which ffmpeg commands each silence mode runs, the window loop, and the −40 dB fallback. */
class PauseFinderTest {
    private val adaptive = ToolsConfig.Silence(mode = ToolsConfig.Silence.ADAPTIVE)
    private val log = "[silencedetect @ 0x1] silence_start: 1.5\n[silencedetect @ 0x1] silence_end: 2.5 | silence_duration: 1.0\n"
    private fun done(output: String = "") = ToolExec.Done(0, output, emptyList(), 1, false)

    @Test fun fixedRunsTheCallersSilencedetectAsBefore() = runTest {
        val tools = FakeToolRunner { done(log) }
        val found = PauseFinder(tools, "ffmpeg", InMemoryFileSystem()).find("v.mp4", "/p", "/p/.cache", 1_000, ToolsConfig.Silence(), -35, 400)!!
        assertEquals(listOf(listOf("ffmpeg") + AudioFilters.silenceDetectArgs("v.mp4", 400, -35)), tools.commands)
        assertEquals(listOf(AudioFilters.Silence(1.5, 2.5)), found.pauses)
        assertNull(found.floorDb)
    }

    @Test fun adaptiveReadsWindowsUntilTheSoundEnds() = runTest {
        val fs = InMemoryFileSystem().apply { createDirectories("/p/.cache") }
        val full = PauseFinder.RATE * 2 * AudioMeasure.WINDOW_SEC
        val windows = mutableListOf<Int>()
        val tools = FakeToolRunner { cmd ->
            val out = cmd.last()
            windows += cmd.indexOf("-ss").let { if (it < 0) 0 else cmd[it + 1].toInt() }
            // a full minute of silence, then 2 s of a loud square wave
            fs.writeDurably(out, if (windows.size == 1) ByteArray(full) else ByteArray(PauseFinder.RATE * 2 * 2) { i -> if (i % 2 == 1) (if (i % 32 < 16) 0x40 else 0xC0).toByte() else 0 })
            done()
        }
        val found = PauseFinder(tools, "ffmpeg", fs).find("v.mp4", "/p", "/p/.cache", 1_000, adaptive, -35, 400)!!
        assertEquals(listOf(0, 60), windows, "a short window is the last")
        assertTrue(tools.commands.all { "8000" in it && it.last() == "/p/.cache/${PauseFinder.SCRATCH}" })
        assertEquals(adaptive.floorMinDb, found.floorDb)
        assertEquals(listOf(AudioFilters.Silence(0.0, 60.0)), found.pauses)
        assertEquals(0, fs.read("/p/.cache/${PauseFinder.SCRATCH}").size, "the scratch is emptied")
    }

    @Test fun adaptiveFallsBackToFortyDecibelsWhenTheSamplesCannotBeRead() = runTest {
        val tools = FakeToolRunner { cmd -> if ("s16le" in cmd) ToolExec.Done(1, "", listOf("Invalid data"), 1, false) else done(log) }
        val found = PauseFinder(tools, "ffmpeg", InMemoryFileSystem()).find("v.mp4", "/p", "/p/.cache", 1_000, adaptive, -35, 400)!!
        assertEquals(listOf("ffmpeg") + AudioFilters.silenceDetectArgs("v.mp4", adaptive.minPauseMs, AudioFilters.SILENCE_THRESHOLD_DB), tools.commands.last())
        assertNull(found.floorDb)
        assertEquals(1, found.pauses.size)
        assertNull(PauseFinder(FakeToolRunner { ToolExec.CannotStart("no ffmpeg") }, "ffmpeg", InMemoryFileSystem())
            .find("v.mp4", "/p", "/p/.cache", 1_000, adaptive, -35, 400), "ffmpeg cannot start: no pauses at all")
    }
}
