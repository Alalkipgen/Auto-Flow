package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The voice track in windows: cut only where no line sounds, each line placed from its window, one edit = one window. */
class DubVoiceWindowsTest {
    /** A line every 1.5–4.5 s over [totalMs], each sounding up to 0.6–3 s (some overlap the next). */
    private fun lines(totalMs: Long, seed: Int = 5): List<DubCue> {
        val r = Random(seed)
        val out = mutableListOf<DubCue>()
        var t = 300L
        while (t < totalMs - 3_000) {
            out += DubCue("artifacts/t${out.size % 7}.wav", t, r.nextLong(0, 120), r.nextLong(600, 3_000))
            t += r.nextLong(1_500, 4_500)
        }
        return out
    }

    private fun assertWindows(cues: List<DubCue>, totalMs: Long, plan: DubVoicePlan, windowMs: Long) {
        val w = plan.windows
        assertEquals(0L, w.first().startMs)
        assertEquals(totalMs, w.last().endMs)
        w.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs, "the windows follow each other") }
        // A cut moves on only through lines that sound into each other: seconds, not minutes.
        w.dropLast(1).forEach { assertTrue(it.endMs - it.startMs in windowMs..windowMs + 60_000, "${it.startMs}–${it.endMs}") }
        for (cut in w.dropLast(1).map { it.endMs }) {
            cues.forEach { c -> assertTrue(cut <= c.atMs || cut >= c.atMs + c.maxMs, "the cut at $cut falls inside the line at ${c.atMs}") }
        }
        // Every line in exactly one window, placed from the window's start.
        val placed = w.sumOf { win -> win.stems.sumOf { s -> s.args.count { it == "-i" } } }
        assertEquals(cues.size, placed)
        for (c in cues) {
            val win = w.single { c.atMs >= it.startMs && c.atMs < it.endMs }
            assertTrue(win.stems.any { s -> "adelay=${c.atMs - win.startMs}:all=1" in s.args[s.args.indexOf("-filter_complex") + 1] }, "line at ${c.atMs}")
        }
        w.forEach { win -> win.tasks.forEach { assertEquals(win.endMs - win.startMs, it.durationMs) } }
    }

    @Test fun noCutFallsInsideALine() {
        val total = 2 * 3_600_000L
        val cues = lines(total)
        val plan = DubMixer.voicePlan(cues, total, group = 50)
        assertWindows(cues, total, plan, DubMixer.WINDOW_MS)
        assertEquals(12, plan.windows.size)
        assertEquals(plan.windows.map { "file '${it.voice.output.substringAfterLast('/')}'" }, plan.listText.lines().drop(1).filter { it.isNotEmpty() })
    }

    @Test fun aCutWaitsForTheLinesSoundingThere() {
        val cues = listOf(DubCue("a.wav", 9_500, 0, 1_000), DubCue("b.wav", 10_400, 0, 500), DubCue("c.wav", 20_900, 0, 500))
        // a and b sound 9.5–10.9 s together; c starts right at the next cut, so it opens the third window.
        assertEquals(listOf(0L to 10_900L, 10_900L to 20_900L, 20_900L to 25_000L), DubMixer.windows(cues, 25_000, 10_000))
        assertEquals(listOf(0L to 10_000L, 10_000L to 20_000L, 20_000L to 25_000L), DubMixer.windows(emptyList(), 25_000, 10_000), "no lines: even cuts")
        assertEquals(listOf(0L to 4_000L), DubMixer.windows(cues.take(1), 4_000, 10_000))
        val plan = DubMixer.voicePlan(cues, 25_000, group = 50, windowMs = 10_000)
        assertEquals(listOf(2, 0, 1), plan.windows.map { w -> w.stems.single().args.count { it == "-i" } }, "a window without lines is silence")
        assertTrue("adelay=0:all=1" in plan.windows[2].stems.single().args.joinToString(" "))
    }

    @Test fun oneEditedLineRebuildsOneWindow() {
        val total = 30 * 60_000L
        val cues = lines(total)
        val plan = DubMixer.voicePlan(cues, total, group = 50)
        val i = cues.indexOfFirst { it.atMs > 12 * 60_000 }
        val edited = DubMixer.voicePlan(cues.toMutableList().also { it[i] = it[i].copy(file = "artifacts/new.wav") }, total, group = 50)
        val changed = plan.windows.indices.filter { plan.windows[it].voice.output != edited.windows[it].voice.output }
        assertEquals(listOf(1), changed, "only the window of the edited line")
        assertEquals(1, plan.windows[1].stems.indices.count { plan.windows[1].stems[it].output != edited.windows[1].stems[it].output }, "and only its stem")
        assertTrue(plan.list != edited.list)
    }

    @Test fun aDayLongDubGrowsByTheWindow() {
        val day = 24 * 3_600_000L
        val cues = lines(day)
        val plan = DubMixer.voicePlan(cues, day, group = 50)
        assertWindows(cues, day, plan, DubMixer.WINDOW_MS)
        assertEquals(144, plan.windows.size)
        // Each window's WAV is its own length (48 000 stereo 16-bit samples a second): a day is ~16.6 GB in 144 files, no one above 4 GiB.
        assertEquals(day, plan.windows.sumOf { it.endMs - it.startMs })
        assertTrue(plan.windows.all { (it.endMs - it.startMs) * 192 < 4L * 1024 * 1024 * 1024 })
        assertEquals(plan.windows.size, plan.tasks.count { it.kind == DubMixer.VOICE })
    }

    /** Real ffmpeg: the windows one after another sound exactly like one mix of the whole length, to the sample. */
    @Test fun theWindowsSoundLikeOneMix() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("DubVoiceWindowsTest") ?: return
        val dir = Files.createTempDirectory("dub-windows").toFile()
        try {
            File(dir, "artifacts").mkdirs()
            for ((k, hz) in listOf(440, 660, 880, 550, 990, 330, 770).withIndex()) RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin",
                "-f", "lavfi", "-i", "sine=f=$hz:d=1.3:sample_rate=24000", "-c:a", "pcm_s16le", "artifacts/t$k.wav"), dir)
            val total = 35_000L
            val cues = lines(total, seed = 3).map { it.copy(maxMs = minOf(it.maxMs, 1_300)) }
            fun run(task: MediaTaskJob) {
                val out = File(dir, task.output).also { it.parentFile.mkdirs() }
                if (!out.exists()) RealFfmpeg.ok(listOf(ffmpeg) + task.args.map { if (it == MediaTaskJob.PART) out.path else it }, dir)
            }
            val plan = DubMixer.voicePlan(cues, total, group = 4, windowMs = 10_000)
            assertTrue(plan.windows.size >= 3, plan.windows.toString())
            plan.tasks.forEach(::run)
            File(dir, plan.list).writeText(plan.listText)
            run(MediaTaskJob(DubMixer.VOICE, DubMixer.wavArgs(plan.list), "exports/windows.wav", total))
            run(MediaTaskJob(DubMixer.STEM, DubMixer.stemArgs(cues, total), "exports/one.wav", total))
            val windows = RealFfmpeg.samples(ffmpeg, File(dir, "exports/windows.wav"), dir)
            val one = RealFfmpeg.samples(ffmpeg, File(dir, "exports/one.wav"), dir)
            assertEquals((total * 48).toInt(), windows.size, "exactly the video's length")
            assertEquals(one.size, windows.size)
            val worst = one.indices.maxOf { abs(one[it] - windows[it]) }
            assertTrue(worst <= 2.0 / 32_768, "the same sound to the sample: $worst")
        } finally {
            dir.deleteRecursively()
        }
    }
}
