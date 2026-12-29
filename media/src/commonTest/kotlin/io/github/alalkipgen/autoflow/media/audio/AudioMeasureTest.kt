package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.audio.PcmScanner
import io.github.alalkipgen.autoflow.core.config.AudioCheckConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlinx.coroutines.test.runTest

/** AudioCheck's ffmpeg commands (the same on Android, Windows and Linux) and how their output becomes metrics. */
class AudioMeasureTest {
    @Test fun goldenCommands() {
        assertEquals(listOf("-hide_banner", "-nostdin", "-nostats", "-i", "takes/b1.wav", "-vn", "-af",
            "silencedetect=n=-40dB:d=0.050000,${AudioFilters.loudnormMeasure()}", "-f", "null", "-"),
            AudioMeasure.analyzeArgs("takes/b1.wav"))
        assertTrue("silencedetect=n=-35dB:d=0.100000," in AudioMeasure.analyzeArgs("a.wav", AudioCheckConfig(silenceDb = -35, minPauseMs = 100))[7])
        assertEquals(listOf("-hide_banner", "-y", "-nostdin", "-i", "a.m4a", "-t", "60", "-vn", "-ac", "1", "-ar", "48000", "-c:a", "pcm_s16le",
            "-f", "s16le", "w/audio-check.pcm"), AudioMeasure.pcmArgs("a.m4a", "w/audio-check.pcm", 0, 60))
        assertEquals(listOf("-hide_banner", "-y", "-nostdin", "-ss", "120", "-i", "a.m4a", "-vn"), AudioMeasure.pcmArgs("a.m4a", "o.pcm", 120, null).take(8),
            "the last window runs to the end")
        assertTrue("8000" in AudioMeasure.pcmArgs("a.m4a", "o.pcm", 0, 60, rate = 8_000), "adaptive silence's level scan reads 8 kHz")
    }

    @Test fun theLogAndTheScanBecomeMetrics() {
        val log = """
            Duration: 00:00:06.50, start: 0.000000, bitrate: 768 kb/s
            [silencedetect @ 0x1] silence_start: 0
            [silencedetect @ 0x1] silence_end: 0.8 | silence_duration: 0.8
            [silencedetect @ 0x1] silence_start: 2.0
            [silencedetect @ 0x1] silence_end: 3.6 | silence_duration: 1.6
            [silencedetect @ 0x1] silence_start: 3.9
            [silencedetect @ 0x1] silence_end: 4.1 | silence_duration: 0.2
            [silencedetect @ 0x1] silence_start: 5.0
            [Parsed_loudnorm_1 @ 0x2]
            { "input_i" : "-21.30", "input_tp" : "-9.10", "input_lra" : "2.40", "input_thresh" : "-31.50", "target_offset" : "0.20" }
        """.trimIndent()
        val scan = PcmScanner(sampleRate = 1_000).apply { feed(ByteArray(6_500 * 2)) }
        val m = AudioMeasure.metrics(log, scan, syllables = 20, slotSec = 7.0)
        assertEquals(6.5, m.durationSec, 1e-9)
        assertEquals(0.8, m.leadSec, 1e-9)
        assertEquals(1.5, m.tailSec, 1e-9, "a silence without an end runs to the end")
        assertEquals(1.6, m.longestPauseSec, 1e-9)
        assertEquals(4.1, m.silenceSec, 1e-9)
        assertEquals(-21.3, m.lufs); assertEquals(-9.1, m.truePeakDb); assertEquals(2.4, m.lra)
        assertEquals(20, m.syllables); assertEquals(7.0, m.slotSec)
        val silent = AudioMeasure.metrics("Duration: 00:00:02.00\n[silencedetect @ 0x1] silence_start: 0\n", PcmScanner())
        assertEquals(2.0, silent.durationSec, "no samples: the container's length")
        assertEquals(2.0, silent.leadSec); assertEquals(2.0, silent.tailSec)
        assertNull(silent.lufs)
    }

    /** Stands in for ffmpeg: the measuring pass logs [duration]; each window writes 1 ms of samples, then [decoded]. */
    private class WindowTools(private val fs: InMemoryFileSystem, private val duration: String?, private val decoded: (Int) -> ToolExec = { done(0) }) : ToolRunner {
        val windows = mutableListOf<List<String>>()

        override suspend fun run(command: List<String>, workDir: String, timeoutMs: Long, keepOutput: Boolean, onLine: (String) -> Unit): ToolExec {
            if (command.any { it.startsWith("silencedetect") }) {
                duration?.let { onLine("  Duration: $it, start: 0.000000, bitrate: 768 kb/s") }
                return done(0)
            }
            windows += command
            fs.writeDurably(command.last(), ByteArray(96) { 0x40 })
            return decoded(windows.lastIndex)
        }

        companion object {
            fun done(exit: Int) = ToolExec.Done(exit, "", listOf("broken"), 1, false)
        }
    }

    private fun scratch(fs: InMemoryFileSystem) = fs.read("/w/${AudioMeasure.SCRATCH}")

    @Test fun theScratchSamplesAreEmptiedAfterAFailureOrACancel() = runTest {
        val fs = InMemoryFileSystem().apply { createDirectories("/w") }
        val failed = AudioMeasure(WindowTools(fs, "00:02:30.00") { if (it == 1) WindowTools.done(1) else WindowTools.done(0) }, "ffmpeg", fs)
            .measure("a.wav", "/w", 1_000)
        assertIs<AudioMeasure.Result.Failed>(failed)
        assertEquals(0, scratch(fs).size)

        val cancelled = AudioMeasure(WindowTools(fs, "00:02:30.00") { throw CancellationException("stopped") }, "ffmpeg", fs)
        assertFailsWith<CancellationException> { cancelled.measure("a.wav", "/w", 1_000) }
        assertEquals(0, scratch(fs).size)
    }

    @Test fun onlyAnInputLongerThanTheWindowsStopsAtTheCap() = runTest {
        val fs = InMemoryFileSystem().apply { createDirectories("/w") }
        val long = WindowTools(fs, "03:30:00.00")
        val m = assertIs<AudioMeasure.Result.Measured>(AudioMeasure(long, "ffmpeg", fs).measure("a.wav", "/w", 1_000)).metrics
        assertEquals(AudioMeasure.MAX_WINDOWS, long.windows.size)
        assertTrue(long.windows.all { "-t" in it }, "the last window stops too")
        assertEquals(12_600.0, m.durationSec, 1e-9, "the length is the whole file's")
        assertFalse(m.endsInSignal, "the end was not scanned")
        assertEquals(0, scratch(fs).size)

        val short = WindowTools(fs, "00:02:30.00")
        AudioMeasure(short, "ffmpeg", fs).measure("a.wav", "/w", 1_000)
        assertEquals(listOf(true, true, false), short.windows.map { "-t" in it })

        val unknown = WindowTools(fs, null)
        AudioMeasure(unknown, "ffmpeg", fs).measure("a.wav", "/w", 1_000)
        assertEquals(1, unknown.windows.size)
        assertFalse("-t" in unknown.windows.single(), "an unknown length is read to the end, not cut at one window")
    }
}
