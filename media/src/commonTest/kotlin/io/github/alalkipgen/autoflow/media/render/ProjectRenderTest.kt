package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.lyrics.LyricLine
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.model.Shot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ProjectRenderTest {
    private val v1 = ArtifactId("vd_111111111111")
    private val v3 = ArtifactId("vd_333333333333")
    private val gone = ArtifactId("vd_999999999999")
    private val onDisk = mapOf(v1 to "artifacts/vd_111111111111.mp4", v3 to "artifacts/vd_333333333333.mp4")
    private val font = "Noto Sans Myanmar"

    private fun project(ratio: Ratio = Ratio.R9_16) = Project(
        id = "p1", name = "Rain", mode = Mode.MUSIC_VIDEO,
        createdAt = Instant.parse("2026-11-11T08:00:00Z"), updatedAt = Instant.parse("2026-11-11T08:00:00Z"),
        settings = ProjectSettings(ratio = ratio, durationMs = 21_000),
        shots = listOf(
            Shot(3, 16_000, 5_000, lyricsMy = "နောက်ဆုံး", acceptedVideo = v3),
            Shot(1, 0, 8_000, lyricsMy = "မိုးတွေရွာနေတယ်\n\n  ည  ", acceptedVideo = v1),
            Shot(2, 8_000, 8_000, lyricsMy = "", videos = listOf(gone)),
            Shot(4, 21_000, 0, lyricsMy = "zero length"),
        ),
    )

    @Test
    fun shotsBecomeClipsInOrderWithPlaceholdersSongAndLyrics() {
        val g = ProjectRender.graph(project(), Quality.EXPORT, "source/song.mp3", { onDisk[it] }, font)
        assertEquals(
            listOf(
                Clip(v1, trimOutMs = 8_000),
                Clip(null, trimOutMs = 8_000, label = "#02 — pending"),
                Clip(v3, trimOutMs = 5_000),
            ),
            g.clips,
        )
        assertEquals(21_000, g.durationMs)
        assertEquals(AudioTrack("source/song.mp3"), g.audio)
        assertTrue(g.audio!!.muteClips)
        assertEquals(RenderPresets.export(Ratio.R9_16), g.output)
        assertEquals(
            listOf(
                Overlay("မိုးတွေရွာနေတယ်\nည", 0, 8_000, font, 72, anim = Anim.FADE),
                Overlay("နောက်ဆုံး", 16_000, 21_000, font, 72, anim = Anim.FADE),
            ),
            g.overlays,
        )
    }

    @Test
    fun syncedTimingsGiveOneOverlayPerLineCutAtTheEnd() {
        val timings = listOf(
            LyricLine("မိုးတွေ", 1_200, 4_000),
            LyricLine("ရွာနေတယ်", 4_000, 4_000),
            LyricLine("ည", 9_500, 15_000),
            LyricLine("နောက်ဆုံး", 19_000, 25_000),
            LyricLine("after the video", 21_000, 23_000),
        )
        val g = ProjectRender.graph(project(), Quality.EXPORT, null, { onDisk[it] }, font, timings)
        assertEquals(
            listOf(
                Overlay("မိုးတွေ", 1_200, 4_000, font, 72, anim = Anim.FADE),
                Overlay("ည", 9_500, 15_000, font, 72, anim = Anim.FADE),
                Overlay("နောက်ဆုံး", 19_000, 21_000, font, 72, anim = Anim.FADE),
            ),
            g.overlays,
            "per-line times replace per-shot lyrics; empty spans and lines after the end are dropped",
        )
        assertEquals(emptyList(), ProjectRender.graph(project(), Quality.EXPORT, null, { onDisk[it] }, null, timings).overlays)
        assertEquals(2, ProjectRender.graph(project(), Quality.EXPORT, null, { onDisk[it] }, font, emptyList()).overlays.size, "no lines → per shot")
    }

    @Test
    fun missingFilesFontAndSongDegradeGracefully() {
        val p = project().let { it.copy(shots = it.shots.map { s -> if (s.number == 1) s.copy(acceptedVideo = gone) else s }) }
        val g = ProjectRender.graph(p, Quality.PREVIEW, null, { onDisk[it] }, font = null)
        assertEquals(listOf(null, null, v3), g.clips.map { it.artifact })
        assertEquals("#01 — pending", g.clips[0].label)
        assertNull(g.audio)
        assertEquals(emptyList(), g.overlays, "no font → no lyric overlays")
        assertEquals(540, g.output.width)
    }

    @Test
    fun jobListsOnlyTheVideosItUsesAndCompiles() {
        val job = ProjectRender.job(
            project(), "/p/Rain.autoflow", Quality.PREVIEW, "source/song.mp3", { onDisk[it] }, font,
            fontsDir = ".cache/fonts", outputName = "exports/rain-preview", title = "Rain · Preview",
        )
        assertEquals(mapOf(v1.value to onDisk[v1], v3.value to onDisk[v3]), job.files)
        assertEquals("source/song.mp3", job.songPath)
        assertEquals(font, job.placeholderFont)
        assertEquals(36, job.graph.overlays.first().sizePx)
        val env = RenderCompiler.Env(
            resolve = { id -> job.files[id.value]?.let { RenderCompiler.ClipMedia(it, hasAudio = true) } },
            songPath = job.songPath,
            assPath = "exports/rain-preview.ass",
            fontsDir = job.fontsDir,
            outputPath = "exports/rain-preview.part.mp4",
            placeholderFont = job.placeholderFont,
        )
        val ok = assertIs<RenderCompiler.Compiled.Ok>(RenderCompiler.compile(job.graph, env))
        assertEquals(21_000, ok.durationMs)
        assertTrue(ok.ass!!.contains("#02 — pending"))
        assertTrue(ok.ass.contains("နောက်ဆုံး"))
    }

    @Test
    fun lyricSizeAndLineLengthFollowTheOutput() {
        assertEquals(72, ProjectRender.lyricSizePx(RenderPresets.export(Ratio.R16_9)))
        assertEquals(22, ProjectRender.lineChars(RenderPresets.export(Ratio.R9_16)))
        assertEquals(28, ProjectRender.lineChars(RenderPresets.export(Ratio.R1_1)))
        assertEquals(40, ProjectRender.lineChars(RenderPresets.export(Ratio.R16_9)))
    }

    private fun lyricProject(ratio: Ratio, lyrics: String) = project(ratio).copy(shots = listOf(Shot(1, 0, 8_000, lyricsMy = lyrics, acceptedVideo = v1)))

    /** Every part: at most [lines] lines, each within the frame's fitting length, inside [from, to), one after another. */
    private fun assertFits(overlays: List<Overlay>, lines: Int, chars: Int, from: Long, to: Long) {
        assertTrue(overlays.isNotEmpty())
        overlays.forEach { o ->
            val shown = o.text.split('\n')
            assertTrue(shown.size <= lines, "more than $lines lines: ${o.text}")
            shown.forEach { assertTrue(it.length <= chars, "line longer than $chars: $it") }
            assertTrue(o.startMs >= from && o.endMs <= to && o.endMs > o.startMs, "outside its time: $o")
            assertEquals(72, o.sizePx)
            assertEquals(Anim.FADE, o.anim)
        }
        overlays.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs, "parts follow one another") }
        assertEquals(from, overlays.first().startMs)
        assertEquals(to, overlays.last().endMs)
    }

    @Test
    fun fourLineShotLyricsNeverShowMoreLinesThanChosen() {
        val lyrics = "the rain keeps falling on the empty street tonight\nand I keep walking where you used to wait for me\n" +
            "every window holds a light that is not mine\nso I sing it to the night"
        val chars = 22 // 1080 px wide at 72 px text: 1080 × 0.9 / (72 × 0.6)
        listOf(1, 2).forEach { lines ->
            val g = ProjectRender.graph(lyricProject(Ratio.R9_16, lyrics), Quality.EXPORT, null, { onDisk[it] }, font, fit = BurnFit(lines, BurnLength.SHORT))
            assertFits(g.overlays, lines, chars, 0, 8_000)
            assertEquals(lyrics.split(Regex("\\s+")), g.overlays.flatMap { it.text.split(Regex("\\s+")) }, "every word shown once, in order")
        }
        val auto = ProjectRender.graph(lyricProject(Ratio.R16_9, lyrics), Quality.EXPORT, null, { onDisk[it] }, font)
        assertTrue(auto.overlays.all { !it.text.contains('\n') }, "landscape default: one line")
        val long = ProjectRender.graph(lyricProject(Ratio.R16_9, lyrics), Quality.EXPORT, null, { onDisk[it] }, font,
            fit = BurnFit(1, BurnLength.LONG), maxChars = 42)
        assertTrue(long.overlays.size <= auto.overlays.size, "Long lines → no more parts")
        assertTrue(long.overlays.any { it.text.length > 30 }, "Long = longer lines than Short")
    }

    @Test
    fun burmeseWithoutSpacesBreaksOnlyBetweenSyllables() {
        val burmese = "မိုးတွေရွာနေတယ်ညမှာတစ်ယောက်တည်းလမ်းလျှောက်နေတယ်မင်းကိုသတိရနေတယ်အမြဲတမ်း"
        val g = ProjectRender.graph(lyricProject(Ratio.R9_16, burmese), Quality.EXPORT, null, { onDisk[it] }, font, fit = BurnFit(1, BurnLength.SHORT))
        assertFits(g.overlays, 1, 22, 0, 8_000)
        assertTrue(g.overlays.size > 1, "a long line is shown in parts")
        assertEquals(burmese, g.overlays.joinToString("") { it.text.replace(" ", "") }, "nothing lost or repeated")
        var at = 0
        g.overlays.forEach { o ->
            if (at > 0) assertTrue(CaptionChunks.isSyllableStart(burmese, at), "part starts mid-syllable at $at: ${o.text}")
            at += o.text.length
        }
    }

    @Test
    fun syncedLinePartsStayInsideTheLinesTime() {
        val line = "the rain keeps falling on the empty street tonight and I keep walking"
        val g = ProjectRender.graph(project(), Quality.EXPORT, null, { onDisk[it] }, font, listOf(LyricLine(line, 2_000, 7_000)),
            fit = BurnFit(1, BurnLength.SHORT))
        assertFits(g.overlays, 1, 22, 2_000, 7_000)
    }
}
