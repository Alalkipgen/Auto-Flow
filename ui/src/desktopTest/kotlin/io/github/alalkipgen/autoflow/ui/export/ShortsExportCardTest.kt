package io.github.alalkipgen.autoflow.ui.export

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.watch.ShortPicks
import io.github.alalkipgen.autoflow.media.render.RenderJob
import io.github.alalkipgen.autoflow.media.render.RenderQueue
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.render.ShortRender
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Export → Shorts in Movie Recap, Subtitles and Dubbing — the picks from the project's own times,
 * Make Short queues a 9:16 task with the clip's captions (`.ass` in clip time, the font copied), its progress and
 * where it was saved; a Burmese caption without a Burmese font says so; Dubbing waits for the finished dub and never
 * burns captions twice; every text fits at 360 / 1024 dp × font 1.0 / 2.0 × EN / MY.
 */
@OptIn(ExperimentalTestApi::class)
class ShortsExportCardTest {
    private class Queue : RenderQueue {
        val jobs = mutableListOf<RenderJob>()
        val states = mutableMapOf<String, MutableStateFlow<RenderState>>()
        override fun enqueue(job: RenderJob): String = "r${jobs.size}".also { jobs += job; states[it] = MutableStateFlow(RenderState.Queued) }
        override fun observe(id: String): Flow<RenderState> = states.getValue(id)
        override fun cancel(id: String) { states[id]?.value = RenderState.Cancelled }
    }

    private val font: ByteArray = Base64.getMimeDecoder().decode(javaClass.getResourceAsStream("/fonts/NotoSansMyanmar-subset.ttf.b64")!!.readBytes())

    /** Lines of 4 s every 5 s from 20 s to 140 s of a 10-minute video. */
    private val cues = (20_000L until 140_000 step 5_000).mapIndexed { i, t ->
        SubtitleCue("c${i + 1}", t, t + 4_000, "Line ${i + 1}", textMy = "စာကြောင်း ${i + 1}")
    }

    private inner class Harness(scope: CoroutineScope, mode: Mode, withFont: Boolean = true, dubbed: Boolean = false, burned: Boolean = false) {
        val fs = InMemoryFileSystem()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
        val settings = SettingsStore(fs, "/h/s.json")
        val queue = Queue()
        val dir = "/p/Film.autoflow"
        val model = ShortsModel(session, fs, MediaTasks(queue, scope), RecapFrames(session, settings, fs))

        init {
            val created = (store.create(dir, "Film", mode) as CoreResult.Ok).value
            val video = SourceVideo("source/movie.mp4", 9, 600_000, 1920, 1080, 25.0)
            val project = when (mode) {
                Mode.MOVIE_RECAP -> {
                    fs.createDirectories("$dir/source")
                    fs.writeDurably("$dir/source/subtitles.srt", cues.joinToString("\n\n") { c ->
                        "${c.id.drop(1)}\n${srt(c.startMs)} --> ${srt(c.endMs)}\n${c.text}" }.encodeToByteArray())
                    created.copy(recap = RecapV2(rightsConfirmed = true, movie = RecapMovie("source/movie.mp4", 9, 600_000, 1920, 1080),
                        scenes = listOf(RecapScene(0, 300_000), RecapScene(300_000, 600_000)),
                        sources = io.github.alalkipgen.autoflow.core.recap.RecapSources(subtitles = "source/subtitles.srt")))
                }
                else -> {
                    val doc = SubtitleDoc(source = "srt", nextId = cues.size + 1, cues = cues)
                    val st = (ArtifactStore(fs, dir).put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc).encodeToByteArray(), ArtifactKind.SUBTITLES, "json")
                        as CoreResult.Ok).value.id
                    val p = created.copy(subtitles = SubtitlesTool(video = video, current = st))
                    if (mode == Mode.DUBBING) p.copy(dubbing = DubbingTool(burnSubtitles = burned)) else p
                }
            }
            current.set(OpenProject(dir, (store.save(dir, project) as CoreResult.Ok).value))
            if (dubbed) {
                val base = io.github.alalkipgen.autoflow.core.subtitles.SubtitleExport.fileName("Film", io.github.alalkipgen.autoflow.core.subtitles.TextChoice.BURMESE,
                    session.open!!.project.subtitles!!.current!!.value, "srt").removeSuffix(".srt")
                fs.createDirectories("$dir/exports")
                fs.writeDurably("$dir/exports/$base-dub-0123abcd.mp4", byteArrayOf(1))
                fs.writeDurably("$dir/exports/$base-dub-ffffffff.part.mp4", byteArrayOf(1))
            }
            if (withFont) { fs.createDirectories("/fonts"); fs.writeDurably("/fonts/noto.ttf", font); settings.update { it.copy(fontPaths = listOf("/fonts/noto.ttf")) } }
        }

        private fun srt(ms: Long) = "%02d:%02d:%02d,%03d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
    }

    private fun ComposeUiTest.text(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }

    @Test fun eachProjectKindCutsShortsFromItsOwnVideoAndTimes() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            // Movie Recap: the movie, its .srt lines and scene cuts.
            val recap = Harness(scope, Mode.MOVIE_RECAP)
            val r = assertNotNull(recap.model.source())
            assertEquals("source/movie.mp4", r.file)
            assertEquals(cues.size, r.cues.size)
            assertEquals(listOf(0L, 300_000L), r.cuts)
            val picks = recap.model.picks(r)
            assertTrue(picks.isNotEmpty() && picks.all { !it.idea && it.startMs in 20_000..140_000 }, "$picks")
            // Subtitles: the video and the Burmese lines (the default choice when there is Burmese).
            val subs = assertNotNull(Harness(scope, Mode.SUBTITLES).model.source())
            assertEquals("source/movie.mp4", subs.file)
            assertEquals("စာကြောင်း 1", subs.cues.first().text)
            // Dubbing: none before the dub is exported; then the finished dub (never a .part), Burmese lines, captions only once.
            assertTrue(assertNotNull(Harness(scope, Mode.DUBBING).model.source()).needsDub)
            val dub = assertNotNull(Harness(scope, Mode.DUBBING, dubbed = true).model.source())
            assertTrue(!dub.needsDub && dub.file.startsWith("exports/") && dub.file.endsWith("-dub-0123abcd.mp4"), dub.file)
            val burned = Harness(scope, Mode.DUBBING, dubbed = true, burned = true)
            val b = assertNotNull(burned.model.source())
            assertTrue(b.captionsBurned)
            assertTrue(!burned.model.captioned(b, burned.model.picks(b).first()), "the dub already has its subtitles")
            // Music Video and Voice have no long video to cut.
            val other = Harness(scope, Mode.VOICE_AUDIO)
            assertNull(other.model.source())
        } finally {
            scope.cancel()
        }
    }

    @Test fun makeShortQueuesTheTaskWithClipTimeCaptionsAndTheFont() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val h = Harness(scope, Mode.SUBTITLES)
            val source = h.model.source()!!
            val pick = h.model.picks(source).first()
            val run = assertNotNull(h.model.make(pick))
            assertEquals(ShortRender.KIND, run.kind)
            val job = h.queue.jobs.single().mediaTask!!
            assertEquals(ShortRender.output("source/movie.mp4", pick.startMs, pick.endMs, captions = true), job.output)
            assertEquals(pick.durationMs, job.durationMs)
            val ass = ShortRender.assPath("source/movie.mp4", pick.startMs, pick.endMs)
            assertTrue(job.args.any { "ass=filename=" in it && ass in it }, "${job.args}")
            val text = h.fs.read("${h.dir}/$ass").decodeToString()
            val first = ShortPicks.clipCues(source.cues, pick.startMs, pick.endMs).first()
            assertTrue("PlayResX: 1080" in text && "PlayResY: 1920" in text, text.take(400))
            // Letters the font has not are switched to a fallback font ({\fn…}), so compare the text without tags.
            val shown = text.replace(Regex("\\{[^}]*}"), "")
            assertTrue(first.text in shown && first.startMs < 5_000, "clip time: $first")
            assertTrue(h.fs.list("${h.dir}/${RecapFrames.FONTS_DIR}").isNotEmpty(), "the font is copied for the burn")
            // Asked again while it runs → the same run, nothing new queued; captions off → another file, no .ass.
            assertEquals(run.id, h.model.make(pick)?.id)
            h.model.setCaptions(false)
            h.model.make(pick)
            val plain = h.queue.jobs.last().mediaTask!!
            assertEquals(ShortRender.output("source/movie.mp4", pick.startMs, pick.endMs, captions = false), plain.output)
            assertTrue(plain.args.none { "ass=" in it })
            // A Burmese caption needs a Burmese font.
            val bare = Harness(scope, Mode.SUBTITLES, withFont = false)
            assertNull(bare.model.make(bare.model.picks(bare.model.source()!!).first()))
            assertEquals(UiText.SUB_BURN_NO_FONT, bare.model.state.value.notice?.key)
            assertTrue(bare.queue.jobs.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    /** Position on the Shorts card moves the Shorts' captions only: saved as settings.shortsPlace, in the file name and the .ass. */
    @Test fun thePositionOnTheShortsCardIsSavedForTheShortsOnly() = runDesktopComposeUiTest(width = 412, height = 2400) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val h = Harness(scope, Mode.SUBTITLES)
            setContent {
                CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family, LocalShorts provides h.model) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp)) { ShortsExportCard() }
                }
            }
            onNodeWithTag("shorts-caption-place-AUTO").assertExists()
            onNodeWithTag("shorts-caption-place-drag").assertDoesNotExist()
            onNodeWithTag("shorts-caption-place-TOP").performScrollTo().performMouseInput { click() }
            waitForIdle()
            onNodeWithTag("shorts-caption-place-up").performScrollTo().performMouseInput { click() }
            waitForIdle()
            val place = io.github.alalkipgen.autoflow.core.recap.CaptionPlace(io.github.alalkipgen.autoflow.core.model.LyricPosition.TOP, dy = -.01f)
            assertEquals(place, h.session.open!!.project.settings.shortsPlace)
            assertNull(h.session.open!!.project.subtitles!!.burnPlace, "the Subtitles video keeps its own place")
            val pick = h.model.picks(h.model.source()!!).first()
            h.model.make(pick)
            val job = h.queue.jobs.single().mediaTask!!
            assertEquals(ShortRender.output("source/movie.mp4", pick.startMs, pick.endMs, captions = true, place = place.key()), job.output)
            val ass = h.fs.read("${h.dir}/${ShortRender.assPath("source/movie.mp4", pick.startMs, pick.endMs)}").decodeToString()
            assertTrue(Regex("""\\an8\\pos""").containsMatchIn(ass), ass.lines().filter { it.startsWith("Dialogue") }.take(2).toString())
            onNodeWithTag("shorts-caption-place-reset").performScrollTo().performMouseInput { click() }
            waitForIdle()
            assertNull(h.session.open!!.project.settings.shortsPlace)
        } finally {
            scope.cancel()
        }
    }

    @Test fun theCardListsPicksMakesAShortAndFitsEveryLayout() {
        for (width in listOf(360, 1024)) for (scale in listOf(1f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 2400) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val h = Harness(scope, Mode.SUBTITLES)
                    setContent {
                        CompositionLocalProvider(LocalDensity provides Density(1f, scale), LocalUiLanguage provides language,
                            LocalUiFontFamily provides BurmeseTestFont.family, LocalShorts provides h.model) {
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp)) { ShortsExportCard() }
                        }
                    }
                    onNodeWithTag("shorts-export").assertExists()
                    // How the stretches are picked sits behind the header's ⓘ.
                    onNode(hasText(My.breakSyllables(UiText.SHORTS_EXPORT_INTRO.text(language)))).assertDoesNotExist()
                    onNodeWithTag("shorts-export-info").performMouseInput { click() }; waitForIdle()
                    onNode(hasText(My.breakSyllables(UiText.SHORTS_EXPORT_INTRO.text(language))) and hasAnyAncestor(hasTestTag("info-dialog"))).assertExists()
                    assertEquals(emptyList(), textFitProblems(width, scale, strict = true), "info $width/$scale/${language.code}")
                    onNodeWithTag("info-close").performMouseInput { click() }; waitForIdle()
                    onNodeWithTag("shorts-export-captions").assertExists()
                    val first = text("shorts-export-line-0")
                    assertTrue(first.startsWith("1. ") && "%" in first, first)
                    assertEquals(emptyList(), textFitProblems(width, scale, strict = true), "$width/$scale/${language.code}")
                    onNodeWithTag("shorts-export-make-0").performScrollTo().performMouseInput { click() }
                    waitForIdle()
                    assertEquals(1, h.queue.jobs.size)
                    onNodeWithTag("shorts-export-cancel-0").assertExists()
                    h.queue.states.getValue("r0").value = RenderState.Running(.4, 1.0)
                    waitForIdle()
                    assertTrue("40" in text("shorts-export-state-0"), text("shorts-export-state-0"))
                    val out = h.queue.jobs.single().mediaTask!!.output
                    h.queue.states.getValue("r0").value = RenderState.Done("${h.dir}/$out", 900, 60_000, null)
                    waitForIdle()
                    assertTrue(out.removePrefix("shorts/") in text("shorts-export-state-0"))
                    assertEquals(emptyList(), textFitProblems(width, scale, strict = true), "done $width/$scale/${language.code}")
                } finally {
                    scope.cancel()
                }
            }
    }

    @Test fun dubbingWaitsForTheFinishedDubAndTheCardHidesWithoutAVideo() = runDesktopComposeUiTest(width = 400, height = 1200) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dub = Harness(scope, Mode.DUBBING)
            val voice = Harness(scope, Mode.VOICE_AUDIO)
            var which by mutableStateOf(dub)
            setContent {
                CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family, LocalShorts provides which.model) {
                    Column { ShortsExportCard() }
                }
            }
            onNodeWithTag("shorts-export-needs-dub").assertExists()
            onNodeWithTag("shorts-export-make-0").assertDoesNotExist()
            onNodeWithTag("shorts-export-info").assertDoesNotExist()
            which = voice
            waitForIdle()
            onNodeWithTag("shorts-export").assertDoesNotExist()
        } finally {
            scope.cancel()
        }
    }
}
