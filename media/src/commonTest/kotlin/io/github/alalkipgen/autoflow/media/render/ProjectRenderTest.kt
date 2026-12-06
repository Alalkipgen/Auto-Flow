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

    /** A 9:16 lyric of [lines] lines sits above the apps' bottom 20 %. */
    private fun tallBottom(lines: Int) = SafeArea.lyricCenterY(io.github.alalkipgen.autoflow.core.model.LyricPosition.BOTTOM,
        RenderPresets.export(Ratio.R9_16), lines, 72, false, SafeArea.lineEm(font))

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
                Overlay("မိုးတွေရွာနေတယ်\nည", 0, 8_000, font, 72, anim = Anim.FADE, centerY = tallBottom(2)),
                Overlay("နောက်ဆုံး", 16_000, 21_000, font, 72, anim = Anim.FADE, centerY = tallBottom(1)),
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
                Overlay("မိုးတွေ", 1_200, 4_000, font, 72, anim = Anim.FADE, centerY = tallBottom(1)),
                Overlay("ည", 9_500, 15_000, font, 72, anim = Anim.FADE, centerY = tallBottom(1)),
                Overlay("နောက်ဆုံး", 19_000, 21_000, font, 72, anim = Anim.FADE, centerY = tallBottom(1)),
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
    fun lyricSizeFollowsTheOutput() {
        assertEquals(72, ProjectRender.lyricSizePx(RenderPresets.export(Ratio.R16_9)))
        assertEquals(36, ProjectRender.lyricSizePx(RenderPresets.preview(Ratio.R9_16)))
    }

    private fun lyricProject(ratio: Ratio, lyrics: String) = project(ratio).copy(shots = listOf(Shot(1, 0, 8_000, lyricsMy = lyrics, acceptedVideo = v1)))

    /** Every part: at most [lines] lines, each within [share] of the safe width, inside [from, to), one after another. */
    private fun assertFits(overlays: List<Overlay>, lines: Int, output: Output, share: Double, from: Long, to: Long) {
        assertTrue(overlays.isNotEmpty())
        overlays.forEach { o ->
            val shown = o.text.split('\n')
            assertTrue(shown.size <= lines, "more than $lines lines: ${o.text}")
            val room = SafeArea.width(output) * share
            shown.forEach { l ->
                val px = io.github.alalkipgen.autoflow.core.text.CaptionWidth.em(l) * o.sizePx + 2 * AssWriter.edgePx(o)
                assertTrue(px <= room, "line wider than $room px ($px): $l")
            }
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
        listOf(1, 2).forEach { lines ->
            val g = ProjectRender.graph(lyricProject(Ratio.R9_16, lyrics), Quality.EXPORT, null, { onDisk[it] }, font, fit = BurnFit(lines, BurnLength.SHORT))
            assertFits(g.overlays, lines, g.output, 0.65, 0, 8_000)
            assertEquals(lyrics.split(Regex("\\s+")), g.overlays.flatMap { it.text.split(Regex("\\s+")) }, "every word shown once, in order")
        }
        val auto = ProjectRender.graph(lyricProject(Ratio.R16_9, lyrics), Quality.EXPORT, null, { onDisk[it] }, font)
        assertTrue(auto.overlays.all { !it.text.contains('\n') }, "landscape default: one line")
        val long = ProjectRender.graph(lyricProject(Ratio.R16_9, lyrics), Quality.EXPORT, null, { onDisk[it] }, font,
            fit = BurnFit(1, BurnLength.LONG))
        assertFits(long.overlays, 1, long.output, 1.0, 0, 8_000)
        assertTrue(long.overlays.size < auto.overlays.size, "Long lines → fewer parts")
        assertTrue(long.overlays.maxOf { it.text.length } > auto.overlays.maxOf { it.text.length }, "Long = longer lines than Short")
    }

    @Test
    fun burmeseWithoutSpacesBreaksOnlyBetweenSyllables() {
        val burmese = "မိုးတွေရွာနေတယ်ညမှာတစ်ယောက်တည်းလမ်းလျှောက်နေတယ်မင်းကိုသတိရနေတယ်အမြဲတမ်း"
        val g = ProjectRender.graph(lyricProject(Ratio.R9_16, burmese), Quality.EXPORT, null, { onDisk[it] }, font, fit = BurnFit(1, BurnLength.SHORT))
        assertFits(g.overlays, 1, g.output, 0.65, 0, 8_000)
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
        assertFits(g.overlays, 1, g.output, 0.65, 2_000, 7_000)
    }

    /** The project's lyric style reaches every overlay; lyrics stay inside the safe area. */
    @Test
    fun lyricStyleAndPositionStayInsideTheSafeArea() {
        val styled = project().let { p ->
            p.copy(settings = p.settings.copy(lyricStyle = io.github.alalkipgen.autoflow.core.recap.CaptionStyle(
                size = io.github.alalkipgen.autoflow.core.recap.CaptionSize.L, colour = "#FFE14D", box = true)))
        }
        val g = ProjectRender.graph(styled, Quality.EXPORT, null, { onDisk[it] }, font)
        val base = ProjectRender.lyricSizePx(g.output)
        assertTrue(g.overlays.isNotEmpty())
        g.overlays.forEach { o ->
            assertEquals("#FFE14D", o.color)
            assertTrue(o.box)
            assertEquals(kotlin.math.round(base * 1.2).toInt(), o.sizePx)
            val bottom = o.centerY!! + SafeArea.blockHeight(g.output, o.text.lines().size, o.sizePx, o.box, SafeArea.lineEm(font)) / 2f
            assertTrue(bottom <= 1f - SafeArea.TALL.bottom + 0.02f, "a 9:16 lyric stays above the apps' bottom 20 %")
        }
        val top = ProjectRender.graph(styled.copy(settings = styled.settings.copy(lyricPosition = io.github.alalkipgen.autoflow.core.model.LyricPosition.TOP)),
            Quality.EXPORT, null, { onDisk[it] }, font)
        top.overlays.forEach { o -> assertTrue(o.centerY!! - SafeArea.blockHeight(top.output, o.text.lines().size, o.sizePx, o.box, SafeArea.lineEm(font)) / 2f >= SafeArea.TALL.top - 0.001f) }
        // Wide frames without a style render exactly as before: white, automatic outline, the renderer's bottom margin.
        val wide = ProjectRender.graph(project(Ratio.R16_9), Quality.EXPORT, null, { onDisk[it] }, font)
        wide.overlays.forEach { o -> assertEquals(null, o.centerY); assertEquals("#FFFFFF", o.color); assertEquals(false, o.box) }
        assertEquals(0.5f, SafeArea.lyricCenterY(io.github.alalkipgen.autoflow.core.model.LyricPosition.MIDDLE, wide.output, 2, 40, false))
    }

    /**
     * The song's fades and volume go to its audio chain; a section change dissolves for 0.5 s while
     * every shot keeps its start (the shot before is held longer) and the video keeps its length.
     */
    @Test
    fun songSoundAndSectionDissolveKeepTheTiming() {
        val plain = ProjectRender.graph(project(), Quality.EXPORT, "source/song.mp3", { onDisk[it] }, font)
        assertEquals(AudioTrack("source/song.mp3"), plain.audio)
        assertTrue(plain.clips.all { it.transition == Transition.CUT })
        val p = project().let { p ->
            p.copy(settings = p.settings.copy(songFadeInMs = 2_000, songFadeOutMs = 3_000, songVolume = 0.5, sectionDissolve = true),
                shots = p.shots.map { s -> s.copy(section = if (s.number == 1) io.github.alalkipgen.autoflow.core.model.Section.VERSE
                    else io.github.alalkipgen.autoflow.core.model.Section.CHORUS) })
        }
        val g = ProjectRender.graph(p, Quality.EXPORT, "source/song.mp3", { onDisk[it] }, font)
        assertEquals(AudioTrack("source/song.mp3", fadeInMs = 2_000, fadeOutMs = 3_000, volume = 0.5), g.audio)
        assertEquals(listOf(8_500L, 8_000L, 5_000L), g.clips.map { it.durationMs }, "shot 1 is held 0.5 s into the dissolve")
        assertEquals(listOf(Transition.CUT, Transition.CROSSFADE, Transition.CUT), g.clips.map { it.transition }, "only verse → chorus")
        assertEquals(21_000, g.durationMs, "the video keeps its length")
        assertEquals(plain.overlays.map { it.startMs }, g.overlays.map { it.startMs }, "the lyrics keep their times")
        val env = RenderCompiler.Env(
            resolve = { id -> onDisk[id]?.let { RenderCompiler.ClipMedia(it, hasAudio = true) } },
            songPath = "source/song.mp3", assPath = "x.ass", fontsDir = ".cache/fonts", outputPath = "x.part.mp4", placeholderFont = font,
        )
        val ok = assertIs<RenderCompiler.Compiled.Ok>(RenderCompiler.compile(g, env))
        assertEquals(21_000, ok.durationMs)
        val filter = ok.args[ok.args.indexOf("-filter_complex") + 1]
        assertTrue(",volume=0.5,afade=t=in:st=0.000:d=2.000,afade=t=out:st=18.000:d=3.000" in filter, filter)
        assertTrue("xfade=transition=fade:duration=0.500:offset=8.000" in filter, filter)
    }

    /** Captions in the original, both languages (the translation under each line) or the translation only. */
    @Test
    fun captionsShowTheChosenLanguages() {
        val tr = listOf(io.github.alalkipgen.autoflow.core.lyrics.LyricTranslation("နောက်ဆုံး", "The last"))
        fun texts(langs: io.github.alalkipgen.autoflow.core.lyrics.CaptionLangs) = project().let { p ->
            ProjectRender.graph(p.copy(lyricTranslations = tr, settings = p.settings.copy(captionLangs = langs)), Quality.EXPORT, null, { onDisk[it] }, font)
        }.overlays.map { it.text }
        assertTrue("နောက်ဆုံး" in texts(io.github.alalkipgen.autoflow.core.lyrics.CaptionLangs.ORIGINAL))
        assertTrue("နောက်ဆုံး\nThe last" in texts(io.github.alalkipgen.autoflow.core.lyrics.CaptionLangs.BOTH), "${texts(io.github.alalkipgen.autoflow.core.lyrics.CaptionLangs.BOTH)}")
        val only = texts(io.github.alalkipgen.autoflow.core.lyrics.CaptionLangs.TRANSLATION)
        assertTrue("The last" in only && only.none { "နောက်ဆုံး" in it }, "$only")
        assertTrue(only.any { "မိုးတွေရွာနေတယ်" in it }, "a line with no translation stays in its original")
    }

    /** The title and end cards over the first / last 3 s, 1.4× the lyrics, centred; none without a font. */
    @Test
    fun titleAndEndCardsShowAtTheStartAndTheEnd() {
        val p = project().let { it.copy(settings = it.settings.copy(titleCard = "  Rain  ", endCard = "Thanks for watching")) }
        val g = ProjectRender.graph(p, Quality.EXPORT, null, { onDisk[it] }, font)
        val size = kotlin.math.round(ProjectRender.lyricSizePx(g.output) * 1.4).toInt()
        val title = g.overlays.single { it.text == "Rain" }
        assertEquals(Triple(0L, 3_000L, size), Triple(title.startMs, title.endMs, title.sizePx))
        assertEquals(0.5f, title.centerY)
        val end = g.overlays.single { it.text.startsWith("Thanks") }
        assertEquals(18_000L to 21_000L, end.startMs to end.endMs)
        val middle = ProjectRender.graph(p.copy(settings = p.settings.copy(lyricPosition = io.github.alalkipgen.autoflow.core.model.LyricPosition.MIDDLE)),
            Quality.EXPORT, null, { onDisk[it] }, font).overlays.single { it.text == "Rain" }
        assertTrue(middle.centerY!! < 0.3f, "lyrics in the middle → the card goes to the top")
        assertTrue(ProjectRender.graph(p, Quality.EXPORT, null, { onDisk[it] }, null).overlays.isEmpty())
        assertEquals(ProjectRender.graph(project(), Quality.EXPORT, null, { onDisk[it] }, font).overlays.size + 2, g.overlays.size)
    }

    /** Line karaoke — with synced timings the next line shows dimmed under the sung one; without, nothing changes. */
    @Test
    fun karaokeShowsTheNextLineDimmedBelow() {
        val timings = listOf(LyricLine("one", 0, 2_000), LyricLine("two", 2_000, 4_000), LyricLine("three", 12_000, 14_000))
        val p = project(Ratio.R16_9).let { it.copy(settings = it.settings.copy(karaoke = true)) }
        val g = ProjectRender.graph(p, Quality.EXPORT, null, { onDisk[it] }, font, timings)
        val atStart = g.overlays.filter { it.startMs == 0L }
        assertEquals(listOf("one", "two"), atStart.map { it.text })
        assertEquals(listOf("#FFFFFF", "#8CFFFFFF"), atStart.map { it.color })
        assertTrue(atStart[0].centerY!! < atStart[1].centerY!!, "the next line is below")
        val lineEm = SafeArea.lineEm(font)
        val (sung, next) = atStart
        assertTrue(next.centerY!! + SafeArea.blockHeight(g.output, 1, next.sizePx, next.box, lineEm) / 2f <= 1f - SafeArea.OTHER.bottom + 0.001f)
        // libass draws Noto Sans Myanmar's lines 2.18 em apart: the two blocks, with their outlines, never overlap.
        assertTrue(sung.centerY!! + SafeArea.blockHeight(g.output, 1, sung.sizePx, sung.box, lineEm) / 2f <=
            next.centerY!! - SafeArea.blockHeight(g.output, 1, next.sizePx, next.box, lineEm) / 2f + 0.0001f, "the sung line and the next one overlap")
        assertEquals(listOf("two"), g.overlays.filter { it.startMs == 2_000L }.map { it.text }, "\"three\" is 8 s later: not shown early")
        val off = ProjectRender.graph(p.copy(settings = p.settings.copy(karaoke = false)), Quality.EXPORT, null, { onDisk[it] }, font, timings)
        assertEquals(3, off.overlays.size)
        assertEquals(ProjectRender.graph(project(Ratio.R16_9), Quality.EXPORT, null, { onDisk[it] }, font).overlays,
            ProjectRender.graph(p, Quality.EXPORT, null, { onDisk[it] }, font).overlays, "without timings karaoke changes nothing")
    }

    /** The watermark is one IMAGE layer over the whole video, inside the 9:16 safe area at any corner. */
    @Test
    fun theWatermarkIsAnImageLayerInsideTheSafeArea() {
        assertTrue(ProjectRender.graph(project(), Quality.EXPORT, null, { onDisk[it] }, font).layers.isEmpty())
        io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor.entries.forEach { a ->
            val marked = project().let { p -> p.copy(settings = p.settings.copy(mvWatermark =
                io.github.alalkipgen.autoflow.core.model.DubWatermark("library/watermark-ab.png", a, 22))) }
            val g = ProjectRender.graph(marked, Quality.EXPORT, null, { onDisk[it] }, font, markAspect = 0.5f)
            val layer = g.layers.single()
            assertEquals(io.github.alalkipgen.autoflow.core.recap.LayerType.IMAGE, layer.type)
            assertEquals("library/watermark-ab.png", layer.params.image)
            assertEquals(0L, layer.fromMs); assertNull(layer.toMs)
            val (x, y, w, h) = layer.rect
            assertEquals(0.22f, w, 0.001f)
            assertEquals(0.22f * g.output.width * 0.5f / g.output.height, h, 0.001f)
            assertTrue(x >= SafeArea.TALL.side - 0.001f || a == io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor.CENTER, "$a x=$x")
            assertTrue(x + w <= 1f - SafeArea.TALL.side + 0.001f, "$a right edge")
            assertTrue(y >= SafeArea.TALL.top - 0.001f && y + h <= 1f - SafeArea.TALL.bottom + 0.001f, "$a y=$y h=$h")
        }
    }

}
