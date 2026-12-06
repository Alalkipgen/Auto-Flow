package io.github.alalkipgen.autoflow.ui.preview

import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.Modifier
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import io.github.alalkipgen.autoflow.media.render.BurnLength
import io.github.alalkipgen.autoflow.media.render.BurnFit
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ui.components.ProjectShortcutHost
import io.github.alalkipgen.autoflow.ui.components.ProjectTopBar
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.TextChoice
import io.github.alalkipgen.autoflow.core.subtitles.TimeText
import io.github.alalkipgen.autoflow.media.audio.DubCue
import io.github.alalkipgen.autoflow.media.playback.MovieRequest
import io.github.alalkipgen.autoflow.media.render.BatteryReader
import io.github.alalkipgen.autoflow.media.render.BatteryReading
import io.github.alalkipgen.autoflow.media.render.Clip
import io.github.alalkipgen.autoflow.media.render.Overlay
import io.github.alalkipgen.autoflow.media.render.ProjectRender
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.dubbing.DubPreviewClock
import io.github.alalkipgen.autoflow.ui.export.ExportModel
import io.github.alalkipgen.autoflow.ui.export.MusicPreviewClock
import io.github.alalkipgen.autoflow.ui.export.MusicVideoPreview
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.recap.ProjectPanes
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.subtitles.Playhead
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlePreview
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import java.util.Base64
import kotlin.test.*
import kotlinx.coroutines.MainScope

/** The previews before a render — Dub / Subtitles burn, the phone Preview page and the Music Video page. */
@OptIn(ExperimentalTestApi::class)
class ToolPreviewTest {
    @Test fun theDubPreviewPlaysEachTakeInItsSlotFromItsLeadAtItsSpeed() {
        val a = DubCue("/a.wav", 1_000, 120, 1_900)
        val b = DubCue("/b.wav", 3_000, 0, 2_900, 1.04)
        val cues = listOf(a, b)
        assertNull(DubPreviewClock.at(cues, 999))
        assertEquals(a, DubPreviewClock.at(cues, 1_000))
        assertEquals(620, DubPreviewClock.offset(a, 1_500))
        assertNull(DubPreviewClock.at(cues, 2_900), "the slot ends; silence until the next line")
        assertEquals(b, DubPreviewClock.at(cues, 4_000))
        assertEquals(1_040, DubPreviewClock.offset(b, 4_000))
    }

    @Test fun theBurnPreviewDrawsTheBurnOverlayUnderThePlayheadAndFollowsTheVolume() = runDesktopComposeUiTest(width = 412, height = 760) {
        val playhead = Playhead()
        val requests = mutableListOf<MovieRequest>()
        val volumeState = androidx.compose.runtime.mutableStateOf(0.4f)
        val burned = listOf(Overlay("ဒီည ထွက်သွားရမယ်။", 1_000, 3_000, "", 54, box = true),
            Overlay("မိုးမရွာခင်", 4_000, 6_000, "", 54, strokeWidth = 4))
        setContent {
            CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family) {
                SubtitlePreview("/m.mp4", SourceVideo("source/m.mp4", 9, 8_000, 1920, 1080, 25.0),
                    listOf(SubtitleCue("c1", 1_000, 3_000, "We leave tonight.", textMy = "plain")), TextChoice.BURMESE, playhead,
                    { _, r, m, _ -> requests += r; Box(m) }, tag = "burn", burned = burned, volume = volumeState.value)
            }
        }
        onNodeWithTag("burn-burned-line").assertDoesNotExist()
        playhead.seek(1_500)
        waitForIdle()
        onNodeWithTag("burn-burned-line").assertExists()
        onNodeWithText("ဒီည ထွက်သွားရမယ်။").assertExists()
        onNodeWithText("plain").assertDoesNotExist() // the burn's own text, not the editor's plain line
        assertFalse(requests.last().muted)
        assertEquals(0.4f, requests.last().volume)
        playhead.seek(4_500)
        waitForIdle()
        onNodeWithText("မိုးမရွာခင်").assertExists() // the outline look: one readable text, the stroke copy is hidden
        playhead.seek(3_500)
        waitForIdle()
        onNodeWithTag("burn-burned-line").assertDoesNotExist()
        volumeState.value = 0f
        waitForIdle()
        assertTrue(requests.last().muted, "Mute on Voice mutes the preview's movie sound")
    }

    @Test fun phonesOpenThePreviewAsASecondPageFromTheTopBar() = runDesktopComposeUiTest(width = 412, height = 700) {
        setContent {
            CompositionLocalProvider(LocalUiLanguage provides UiLanguage.BURMESE) {
                ProjectShortcutHost { Column {
                    ProjectTopBar("Rain", 3, "Voice", {})
                    ProjectPanes(412f, { AfText("list") }, { AfText("editor") }, { AfText("preview") })
                } }
            }
        }
        onNodeWithTag("project-single-pane").assertExists()
        onNodeWithText("editor").assertExists()
        onNodeWithText("preview").assertDoesNotExist()
        onNodeWithTag("project-page-edit").assertDoesNotExist()
        onNodeWithTag("project-page-preview").assertContentDescriptionEquals(UiText.PROJECT_PAGE_PREVIEW.text(UiLanguage.BURMESE))
            .assertHeightIsAtLeast(48.dp).performMouseInput { click() }
        onNodeWithText("preview").assertIsDisplayed()
        onNodeWithText("editor").assertDoesNotExist()
        onNodeWithTag("project-preview-page").assertExists()
        onNodeWithTag("project-page-edit").assertContentDescriptionEquals(UiText.EDIT.text(UiLanguage.BURMESE)).performMouseInput { click() }
        onNodeWithText("editor").assertExists()
        onNodeWithText("list").assertDoesNotExist()
    }

    @Test fun aTopBarWithoutPanesOrAWideWindowHasNoPageToggle() = runDesktopComposeUiTest(width = 900, height = 600) {
        var wide by mutableStateOf(true)
        setContent {
            ProjectShortcutHost { Column {
                ProjectTopBar("Rain", 3, "Voice", {})
                ProjectPanes(if (wide) 900f else 412f, { AfText("list") }, { AfText("editor") }, { AfText("preview") })
            } }
        }
        onNodeWithTag("project-page-preview").assertDoesNotExist()
        wide = false
        waitForIdle()
        onNodeWithTag("project-page-preview").performMouseInput { click() }
        onNodeWithText("preview").assertExists()
        wide = true
        waitForIdle()
        onNodeWithTag("project-page-edit").assertDoesNotExist()
        onNodeWithTag("project-page-preview").assertDoesNotExist()
        wide = false
        waitForIdle()
        onNodeWithText("editor").assertExists() // leaving the phone layout returns to Edit
    }

    @Test fun wideWindowsKeepThePreviewPaneAndNoPageChips() = runDesktopComposeUiTest(width = 900, height = 600) {
        setContent { ProjectPanes(900f, { AfText("list") }, { AfText("editor") }, { AfText("preview") }) }
        onNodeWithText("preview").assertExists()
        onNodeWithText("editor").assertExists()
        onNodeWithTag("project-page-preview").assertDoesNotExist()
    }

    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val settings = SettingsStore(fs, "/a/settings.json")
    private val dir = "/p/Rain.autoflow"
    private val font: ByteArray = Base64.getMimeDecoder().decode(
        javaClass.getResourceAsStream("/fonts/NotoSansMyanmar-subset.ttf.b64")!!.readBytes())

    /** Shot 1 accepted with a lyric, shot 2 pending; a song and a Burmese font. Returns the accepted video's file. */
    private fun musicVideo(): String {
        val p = (store.create(dir, "Rain", Mode.MUSIC_VIDEO, ProjectSettings()) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        val art = (session.artifacts()!!.put(byteArrayOf(1, 2, 3), ArtifactKind.VIDEO, "mp4", 1) as CoreResult.Ok).value
        session.save(p.copy(shots = listOf(
            Shot(1, 0, 8_000, lyricsMy = "မိုးတွေရွာနေတယ်", acceptedVideo = art.id),
            Shot(2, 8_000, 5_000, lyricsMy = ""))))
        fs.createDirectories("/cache")
        fs.writeDurably("/cache/s.mp3", byteArrayOf(7))
        session.importSong("/cache/s.mp3")
        fs.createDirectories("/fonts")
        fs.writeDurably("/fonts/noto.ttf", font)
        settings.update { it.copy(fontPaths = listOf("/fonts/noto.ttf")) }
        return "$dir/${ArtifactStore.ARTIFACTS_DIR}/${art.file}"
    }

    private fun model() = ExportModel(session, settings, fs, null, null, BatteryReader { BatteryReading(80, charging = false) }, MainScope())

    @Test fun theMusicPreviewIsTheRendersOwnGraphWithAbsoluteFilesAndNothingSaved() {
        val m = model()
        assertNull(m.musicPreview(), "no project")
        val video = musicVideo()
        val before = session.open!!.project
        val preview = assertNotNull(m.musicPreview())
        assertEquals(listOf(8_000L, 5_000L), preview.graph.clips.map { it.durationMs })
        assertEquals(video, preview.files[preview.graph.clips[0].artifact!!])
        assertEquals(ProjectRender.pendingLabel(2), preview.graph.clips[1].label)
        assertEquals(listOf("မိုးတွေရွာနေတယ်"), preview.graph.overlays.map { it.text.replace("\n", "") })
        assertEquals(session.songPath(), preview.song)
        assertEquals(before, session.open!!.project, "a preview never saves a timeline")
        assertEquals(listOf(0L, 8_000L), MusicPreviewClock.starts(preview.graph.clips))
        assertEquals(0, MusicPreviewClock.index(listOf(0L, 8_000L), 7_999))
        assertEquals(1, MusicPreviewClock.index(listOf(0L, 8_000L), 8_000))
        assertEquals(0, MusicPreviewClock.index(MusicPreviewClock.starts(listOf(Clip(null, trimOutMs = 1_000))), 0))
    }

    @Test fun theMusicPreviewPlaysTheShotsAndLyricsOnOneClockWithoutARender() = runDesktopComposeUiTest(width = 412, height = 860) {
        val video = musicVideo()
        val m = model()
        val requests = mutableListOf<Pair<String, MovieRequest>>()
        setContent {
            CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family) {
                Column { MusicVideoPreview(m) { path, r, mod, _ -> requests += path to r; Box(mod) } }
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("mv-preview-video").fetchSemanticsNodes().isNotEmpty() }
        // The hint is folded behind ⓘ (Music Video plan G).
        onNodeWithTag("mv-preview-hint").assertDoesNotExist()
        onNodeWithTag("mv-preview-hint-toggle").performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithTag("mv-preview-hint").assertExists()
        assertEquals(video, requests.last().first)
        assertTrue(requests.last().second.muted, "the render drops the clips' sound for the song")
        assertFalse(requests.last().second.playing)
        onNode(hasText("မိုး", substring = true) and hasAnyAncestor(hasTestTag("mv-preview-lyric"))).assertExists()
        mainClock.autoAdvance = false
        onNodeWithTag("mv-preview-play").performMouseInput { click() }
        mainClock.advanceTimeBy(1_000)
        assertTrue(requests.last().second.playing)
        mainClock.advanceTimeBy(8_000)
        onNodeWithTag("mv-preview-card-label").assertTextEquals(ProjectRender.pendingLabel(2))
        onNode(hasText("မိုး", substring = true) and hasAnyAncestor(hasTestTag("mv-preview-lyric"))).assertDoesNotExist()
        onNodeWithTag("mv-preview-time").assert(hasText("#2", substring = true))
        mainClock.advanceTimeBy(6_000)
        onNodeWithTag("mv-preview-play").assertContentDescriptionEquals(UiText.SUB_PLAY.text(UiLanguage.ENGLISH))
        assertTrue(runCatching { fs.list("$dir/exports") }.getOrDefault(emptyList()).isEmpty(), "nothing was rendered")
    }

    /** The lyric fit chips under the picture are saved in the project and used by the preview (and the render). */
    @Test fun theMusicPreviewLyricFitIsSavedInTheProject() = runDesktopComposeUiTest(width = 412, height = 1400) {
        musicVideo()
        val long = "မိုးတွေရွာနေတယ် ညမှာတစ်ယောက်တည်း လမ်းလျှောက်နေတယ်\nမင်းကိုသတိရနေတယ် အမြဲတမ်း\nနောက်တစ်ကြောင်း ရှိသေးတယ်"
        session.save(session.open!!.project.let { p -> p.copy(shots = p.shots.map { if (it.number == 1) it.copy(lyricsMy = long) else it }) })
        val m = model()
        assertEquals(BurnFit(2, BurnLength.LONG), m.lyricFit(), "9:16 default: two long lines")
        setContent {
            CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family) {
                Column(Modifier.verticalScroll(rememberScrollState())) { MusicVideoPreview(m) { _, _, mod, _ -> Box(mod) } }
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("mv-lyric-fit").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("mv-lyric-fit-lines-1").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(1, session.open!!.project.settings.lyricLines)
        assertEquals(BurnFit(1, BurnLength.LONG), m.lyricFit(), "the line count keeps the shown length")
        val overlays = assertNotNull(m.musicPreview()).graph.overlays
        assertTrue(overlays.size > 1 && overlays.none { it.text.contains('\n') }, overlays.toString())
        onNodeWithTag("mv-lyric-fit-length-SHORT").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals("SHORT", session.open!!.project.settings.lyricLength)
        assertEquals(BurnFit(1, BurnLength.SHORT), m.lyricFit())
    }

    /** Style & Preview — the lyric style and place are saved and the preview draws the render's overlays. */
    @Test fun theMusicLyricStyleIsSavedAndDrawnInsideTheSafeArea() = runDesktopComposeUiTest(width = 412, height = 1800) {
        musicVideo()
        val m = model()
        setContent {
            CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family) {
                Column(Modifier.verticalScroll(rememberScrollState())) { MusicVideoPreview(m) { _, _, mod, _ -> Box(mod) } }
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("mv-lyric-style").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Style & Preview").assertExists()
        onNodeWithTag("mv-caption-look").assertDoesNotExist()
        onNodeWithTag("mv-lyric-style").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-caption-colour-Yellow").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-burn-size-LARGE").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-lyric-place-TOP").performScrollTo().performMouseInput { click() }
        waitForIdle()
        val s = session.open!!.project.settings
        assertEquals("#FFE14D", s.lyricStyle?.effectiveColour)
        assertEquals(io.github.alalkipgen.autoflow.core.recap.CaptionSize.L, s.lyricStyle?.size)
        assertEquals(io.github.alalkipgen.autoflow.core.model.LyricPosition.TOP, s.lyricPosition)
        val graph = assertNotNull(m.musicPreview()).graph
        assertTrue(graph.overlays.isNotEmpty() && graph.overlays.all { it.color == "#FFE14D" && (it.centerY ?: 1f) < 0.5f }, graph.overlays.toString())
        // The arrows nudge the lyrics 1 % at a time (saved as settings.lyricPlace, drawn at once); Reset puts them back.
        onNodeWithTag("mv-lyric-place-right").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-lyric-place-down").performScrollTo().performMouseInput { click() }
        waitForIdle()
        assertEquals(io.github.alalkipgen.autoflow.core.recap.CaptionPlace(dx = .01f, dy = .01f), session.open!!.project.settings.lyricPlace)
        assertEquals(io.github.alalkipgen.autoflow.core.model.LyricPosition.TOP, session.open!!.project.settings.lyricPosition)
        onNodeWithTag("mv-lyric-place-nudge").assertExists()
        val nudged = assertNotNull(m.musicPreview()).graph.overlays
        assertTrue(nudged.isNotEmpty() && nudged.all { it.nudgeX == .01f && it.nudgeY == .01f }, nudged.toString())
        onNodeWithTag("mv-lyric-place-reset").performScrollTo().performMouseInput { click() }
        waitForIdle()
        assertNull(session.open!!.project.settings.lyricPlace)
        assertEquals(io.github.alalkipgen.autoflow.core.model.LyricPosition.BOTTOM, session.open!!.project.settings.lyricPosition)
        onNodeWithTag("mv-lyric-place-reset").assertDoesNotExist()
        // Move on the preview: a drag on the picture moves the lyrics and is saved when it ends; one that ends close to
        // the place snaps back to it; turning it off takes the drag layer away.
        onNodeWithTag("mv-preview-caption-drag").assertDoesNotExist()
        onNodeWithTag("mv-lyric-place-drag").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-lyric-place-drag-hint").assertExists()
        fun drag(fx: Float, fy: Float) {
            onNodeWithTag("mv-preview-caption-drag").performScrollTo().performTouchInput {
                // Away from the middle, where the big Play button sits over the picture.
                val from = androidx.compose.ui.geometry.Offset(width * .2f, height * .75f)
                down(from)
                for (i in 1..10) moveTo(from + androidx.compose.ui.geometry.Offset(width * fx * i / 10, height * fy * i / 10))
                up()
            }
            waitForIdle()
        }
        drag(.25f, -.15f)
        val dragged = assertNotNull(session.open!!.project.settings.lyricPlace)
        assertTrue(dragged.dx in .18f..0.25f && dragged.dy in -.15f..-.08f, dragged.toString())
        val moved = assertNotNull(m.musicPreview()).graph.overlays
        assertTrue(moved.isNotEmpty() && moved.all { it.nudgeX == dragged.dx && it.nudgeY == dragged.dy }, moved.toString())
        onNodeWithTag("mv-lyric-place-reset").performScrollTo().performMouseInput { click() }
        waitForIdle()
        // The gesture's own slop makes a tiny drag on the picture unreliable, so this one is set on the move itself.
        io.github.alalkipgen.autoflow.ui.subtitles.CaptionMove.dragY = .012f
        io.github.alalkipgen.autoflow.ui.subtitles.CaptionMove.commit()
        waitForIdle()
        assertNull(session.open!!.project.settings.lyricPlace, "a drag that ends within 1.5 % of the place snaps to it")
        onNodeWithTag("mv-lyric-place-drag").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-preview-caption-drag").assertDoesNotExist()
        onNodeWithTag("mv-safe-area").assertDoesNotExist()
        onNodeWithTag("mv-safe-area-toggle").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-safe-area").assertExists()
    }

    /** A [w] × [h] PNG, so the watermark's own aspect is known. */
    private fun png(w: Int, h: Int): ByteArray = java.io.ByteArrayOutputStream().also {
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB), "png", it)
    }.toByteArray()

    /**
     * Style & Preview has the Dubbing Brand Kit and Watermark cards; Apply sets the kit's lyric style and
     * its watermark in the Music Video settings, drawn on the preview and in the export inside the safe area at the
     * image's own aspect; a corner and Remove are saved at once.
     */
    @Test fun theMusicBrandKitAndWatermarkAreSavedAndDrawnInsideTheSafeArea() = runDesktopComposeUiTest(width = 412, height = 2600) {
        musicVideo()
        val libraryStore = io.github.alalkipgen.autoflow.core.library.LibraryStore(fs, "/app/library")
        val library = io.github.alalkipgen.autoflow.ui.library.LibraryModel(libraryStore, session, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined), fs)
        fs.createDirectories("/app/library/files")
        fs.writeDurably("/app/library/files/bk_w.png", png(40, 20))
        val yellow = io.github.alalkipgen.autoflow.core.recap.CaptionStyle(colour = "#FFE14D")
        libraryStore.save(libraryStore.load().copy(brandKits = listOf(io.github.alalkipgen.autoflow.core.library.BrandKit("bk1", "Studio",
            watermark = "files/bk_w.png", watermarkWidthPercent = 13,
            captionStyle = io.github.alalkipgen.autoflow.core.model.CoreJson.encodeToString(io.github.alalkipgen.autoflow.core.recap.CaptionStyle.serializer(), yellow)))))
        library.refresh()
        val m = ExportModel(session, settings, fs, null, null, BatteryReader { BatteryReading(80, charging = false) }, MainScope(), library = library)
        setContent {
            CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family) {
                Column(Modifier.verticalScroll(rememberScrollState())) { MusicVideoPreview(m) { _, _, mod, _ -> Box(mod) } }
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("mv-style-kit").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("mv-style-watermark").assertExists()
        onNodeWithTag("mv-watermark-set").assertExists()
        onNodeWithTag("mv-preview-watermark").assertDoesNotExist()
        onNodeWithTag("mv-kit-apply-bk1").performScrollTo().performMouseInput { click() }
        waitForIdle()
        val s = session.open!!.project.settings
        assertEquals("#FFE14D", s.lyricStyle?.effectiveColour)
        val mark = assertNotNull(s.mvWatermark)
        assertEquals(13, mark.widthPercent)
        assertTrue(fs.exists("$dir/${mark.file}"), "the image is copied into the project")
        onNodeWithTag("mv-kit-notice").assertExists()
        val g = assertNotNull(m.musicPreview()).graph
        val layer = g.layers.single()
        assertEquals(mark.file, layer.params.image)
        assertEquals(0.13f * g.output.width * 0.5f / g.output.height, layer.rect[3], 0.001f, "the image's own aspect (20 / 40)")
        assertTrue(layer.rect[1] + layer.rect[3] <= 1f - io.github.alalkipgen.autoflow.media.render.SafeArea.TALL.bottom + 0.001f)
        onNodeWithTag("mv-preview-watermark").assertExists()
        onNodeWithTag("mv-watermark-at-TOP_LEFT").performScrollTo().performMouseInput { click() }
        waitForIdle()
        assertEquals(io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor.TOP_LEFT, session.open!!.project.settings.mvWatermark?.anchor)
        assertEquals(io.github.alalkipgen.autoflow.media.render.SafeArea.TALL.side, assertNotNull(m.musicPreview()).graph.layers.single().rect[0], 0.001f)
        onNodeWithTag("mv-watermark-remove").performScrollTo().performMouseInput { click() }
        waitForIdle()
        assertNull(session.open!!.project.settings.mvWatermark)
        assertTrue(assertNotNull(m.musicPreview()).graph.layers.isEmpty())
        onNodeWithTag("mv-preview-watermark").assertDoesNotExist()
    }

    /**
     * Song & transitions saves the fades, the volume and the section dissolve; the preview's graph mixes
     * them like the export, and its clock starts a dissolving shot on its own song time.
     */
    @Test fun theMusicSongSoundAndDissolveAreSavedAndPlayedByThePreview() = runDesktopComposeUiTest(width = 412, height = 2600) {
        musicVideo()
        session.save(session.open!!.project.let { p -> p.copy(shots = p.shots.map { s -> s.copy(section =
            if (s.number == 1) io.github.alalkipgen.autoflow.core.model.Section.VERSE else io.github.alalkipgen.autoflow.core.model.Section.CHORUS) }) })
        val m = model()
        setContent {
            CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family) {
                Column(Modifier.verticalScroll(rememberScrollState())) { MusicVideoPreview(m) { _, _, mod, _ -> Box(mod) } }
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("mv-song-sound").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("mv-fade-in-0").assertDoesNotExist()
        onNodeWithTag("mv-song-sound").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-fade-in-2000").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-fade-out-3000").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-volume-50").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-dissolve").performScrollTo().performMouseInput { click() }
        waitForIdle()
        val s = session.open!!.project.settings
        assertEquals(listOf(2_000, 3_000), listOf(s.songFadeInMs, s.songFadeOutMs))
        assertEquals(0.5, s.songVolume)
        assertTrue(s.sectionDissolve)
        val g = assertNotNull(m.musicPreview()).graph
        assertEquals(io.github.alalkipgen.autoflow.media.render.AudioTrack(g.audio!!.file, fadeInMs = 2_000, fadeOutMs = 3_000, volume = 0.5), g.audio)
        assertEquals(io.github.alalkipgen.autoflow.media.render.Transition.CROSSFADE, g.clips[1].transition)
        assertEquals(listOf(0L, 8_000L), MusicPreviewClock.starts(g.clips), "shot 2 still starts at 0:08")
        assertEquals(13_000, g.durationMs)
        assertEquals(0.5f, MusicPreviewClock.fade(1_000, 13_000, 2_000, 3_000), 0.001f)
        assertEquals(1f, MusicPreviewClock.fade(5_000, 13_000, 2_000, 3_000), 0.001f)
        assertEquals(0f, MusicPreviewClock.fade(13_000, 13_000, 2_000, 3_000), 0.001f)
        onNodeWithTag("mv-volume-50").assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "selected"))
    }

    /** The title / end cards are saved with Save and drawn with the lyric; karaoke waits for synced timings. */
    @Test fun theMusicTitleCardIsSavedAndDrawnAndKaraokeNeedsTimings() = runDesktopComposeUiTest(width = 412, height = 2600) {
        musicVideo()
        val m = model()
        setContent {
            CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family) {
                Column(Modifier.verticalScroll(rememberScrollState())) { MusicVideoPreview(m) { _, _, mod, _ -> Box(mod) } }
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("mv-cards").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("mv-title-card").assertDoesNotExist()
        onNodeWithTag("mv-cards").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-cards-save").assertIsNotEnabled()
        onNode(hasContentDescription(UiText.MV_TITLE_CARD.text(UiLanguage.ENGLISH)) and hasAnyAncestor(hasTestTag("mv-title-card")))
            .performClick().performTextReplacement("  Rain Song ")
        waitForIdle()
        onNodeWithTag("mv-cards-save").performScrollTo().performMouseInput { click() }
        waitForIdle()
        val s = session.open!!.project.settings
        assertEquals("Rain Song" to "", s.titleCard to s.endCard)
        val g = assertNotNull(m.musicPreview()).graph
        assertEquals(listOf("Rain Song"), g.overlays.filter { it.startMs == 0L && it.endMs == 3_000L }.map { it.text })
        // At 0:00 the lyric and the title card are both drawn, as the export burns them.
        onNode(hasText("Rain Song") and hasAnyAncestor(hasTestTag("mv-preview-lyric-1"))).assertExists()
        onNode(hasText("မိုး", substring = true) and hasAnyAncestor(hasTestTag("mv-preview-lyric"))).assertExists()
        onNodeWithTag("mv-karaoke").assertIsNotEnabled()
        onNode(hasText(My.breakSyllables(UiText.MV_KARAOKE_NEEDS_TIMING.text(UiLanguage.ENGLISH)))).assertExists()
        // UI clean-up 4: where the cards show and how karaoke looks are behind the box's one ⓘ.
        onNode(hasText(My.breakSyllables(UiText.MV_CARDS_HINT.text(UiLanguage.ENGLISH)))).assertDoesNotExist()
        onNodeWithTag("mv-cards-info").performScrollTo().performMouseInput { click() }
        onNode(hasText(My.breakSyllables(UiText.MV_KARAOKE_HINT.text(UiLanguage.ENGLISH)))).performScrollTo().assertIsDisplayed()
        onNodeWithTag("info-close").performScrollTo().performMouseInput { click() }
        onNodeWithTag("info-dialog").assertDoesNotExist()
    }

    /** Answers every translate batch with "MY " + each line, counting the requests and the lines sent. */
    private class FakeTranslateText : io.github.alalkipgen.autoflow.ai.TextProvider {
        val sent = mutableListOf<String>()
        override suspend fun json(prompt: String, schema: io.github.alalkipgen.autoflow.ai.JsonSchema, system: String?):
            io.github.alalkipgen.autoflow.ai.AiResult<kotlinx.serialization.json.JsonElement> {
            val lines = kotlinx.serialization.json.Json.parseToJsonElement(prompt).let { (it as kotlinx.serialization.json.JsonObject)["lines"] as kotlinx.serialization.json.JsonArray }
            val out = kotlinx.serialization.json.buildJsonObject {
                put("lines", kotlinx.serialization.json.JsonArray(lines.map { l ->
                    val o = l as kotlinx.serialization.json.JsonObject
                    val text = (o["text"] as kotlinx.serialization.json.JsonPrimitive).content
                    sent += text
                    kotlinx.serialization.json.buildJsonObject { put("id", o["id"]!!); put("textMy", kotlinx.serialization.json.JsonPrimitive("MY $text")) }
                }))
            }
            return io.github.alalkipgen.autoflow.ai.AiResult.Ok(out)
        }
    }

    /**
     * Caption languages — choosing Original + Burmese opens the confirm card (no AI call), Translate sends
     * only lines without Burmese, the captions show both; a changed lyric line is the only one sent again.
     */
    @Test fun theMusicCaptionsTranslateOnlyAfterTheConfirmCardAndOnlyNewLines() = runDesktopComposeUiTest(width = 412, height = 2600) {
        musicVideo()
        session.writeLyrics("Rain on the window\nI wait for you")
        session.save(session.open!!.project.let { p -> p.copy(shots = p.shots.map { s ->
            s.copy(lyricsMy = if (s.number == 1) "Rain on the window" else "I wait for you") }) })
        val text = FakeTranslateText()
        val c = io.github.alalkipgen.autoflow.ui.export.MvCaptionsModel(session, io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator(text),
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined))
        val m = model()
        setContent {
            CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family) {
                Column(Modifier.verticalScroll(rememberScrollState())) { MusicVideoPreview(m, c) { _, _, mod, _ -> Box(mod) } }
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("mv-caption-langs").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("mv-caption-langs").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-captions-BOTH").performScrollTo().performMouseInput { click() }
        waitForIdle()
        assertEquals(io.github.alalkipgen.autoflow.core.lyrics.CaptionLangs.BOTH, session.open!!.project.settings.captionLangs)
        assertTrue(text.sent.isEmpty(), "no AI call before the confirm card")
        onNodeWithTag("mv-translate-card").assertExists()
        onNodeWithTag("mv-translate-confirm").performScrollTo().performMouseInput { click() }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("mv-translate-notice").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("Rain on the window", "I wait for you"), text.sent)
        assertEquals(2, session.open!!.project.lyricTranslations.size)
        waitForIdle()
        val g = assertNotNull(m.musicPreview()).graph
        assertTrue(g.overlays.any { it.text.startsWith("Rain on the window\nMY Rain on the") }, g.overlays.map { it.text }.toString())
        // A lyric change: only the changed line has no Burmese; it is the only line sent.
        session.save(session.open!!.project.let { p -> p.copy(shots = p.shots.map { s -> if (s.number == 2) s.copy(lyricsMy = "Still here") else s }) })
        waitForIdle()
        onNodeWithTag("mv-captions-missing").assertExists()
        onNodeWithTag("mv-translate").performScrollTo().performMouseInput { click() }
        waitForIdle()
        onNodeWithTag("mv-translate-confirm").performScrollTo().performMouseInput { click() }
        waitUntil(timeoutMillis = 5_000) { session.open!!.project.lyricTranslations.size == 3 }
        assertEquals(listOf("Rain on the window", "I wait for you", "Still here"), text.sent)
        // Burmese only uses the translations; Original goes back without any call.
        onNodeWithTag("mv-captions-TRANSLATION").performScrollTo().performMouseInput { click() }
        waitForIdle()
        assertTrue(assertNotNull(m.musicPreview()).graph.overlays.all { it.text.startsWith("MY ") })
        onNodeWithTag("mv-captions-ORIGINAL").performScrollTo().performMouseInput { click() }
        waitForIdle()
        assertEquals(3, text.sent.size)
        assertTrue(assertNotNull(m.musicPreview()).graph.overlays.none { "MY " in it.text })
    }

    /** −5 s / +5 s on the one clock, a shot tick goes to that shot, "#n · lyric" under the picture, Fullscreen opens and exits. */
    @Test fun theMusicPreviewSeeksFiveSecondsJumpsToAShotAndOpensFullscreen() = runDesktopComposeUiTest(width = 412, height = 860) {
        musicVideo()
        val m = model()
        setContent {
            CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family) {
                Column { MusicVideoPreview(m) { _, _, mod, _ -> Box(mod) } }
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("mv-preview-video").fetchSemanticsNodes().isNotEmpty() }
        fun time(text: String) = onNodeWithTag("mv-preview-time").assert(hasText(text, substring = true))
        fun press(tag: String) { onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); waitForIdle() }
        onNodeWithTag("mv-preview-big-play").assertExists()
        onNode(hasText("#1 · ", substring = true) and hasText("မိုး", substring = true) and hasTestTag("mv-preview-shot")).assertExists()
        press("mv-preview-forward"); time("#1 · ${TimeText.show(5_000)}")
        press("mv-preview-forward"); time("#2 · ${TimeText.show(10_000)}")
        onNodeWithTag("mv-preview-shot").assertTextEquals("#2")
        onNodeWithTag("mv-preview-big-play").assertDoesNotExist()
        press("mv-preview-back"); time("#1 · ${TimeText.show(5_000)}")
        press("mv-preview-back"); press("mv-preview-back"); time("#1 · ${TimeText.show(0)}")
        onNodeWithTag("mv-preview-tick-2").assertContentDescriptionEquals("#2 · ${TimeText.show(8_000)}")
        press("mv-preview-tick-2"); time("#2 · ${TimeText.show(8_000)}")
        press("mv-preview-tick-1"); time("#1 · ${TimeText.show(0)}")
        press("mv-preview-fullscreen")
        onNodeWithTag("mv-preview-fullscreen-window").assertExists()
        onNode(hasText("#1") and hasAnyAncestor(hasTestTag("mv-preview-fullscreen-shot")), useUnmergedTree = true).assertExists()
        press("mv-preview-fullscreen-exit")
        onNodeWithTag("mv-preview-fullscreen-window").assertDoesNotExist()
        onNodeWithTag("mv-preview-video").assertExists()
    }

    /** Nothing to preview yet: the dashed box with the Burmese line (no picture, no controls). */
    @Test fun theMusicPreviewWithNoShotsIsTheDashedBoxInBurmese() = runDesktopComposeUiTest(width = 412, height = 860) {
        val p = (store.create(dir, "Rain", Mode.MUSIC_VIDEO, ProjectSettings()) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        val m = model()
        setContent {
            CompositionLocalProvider(LocalUiFontFamily provides BurmeseTestFont.family, LocalUiLanguage provides UiLanguage.BURMESE) {
                Column { MusicVideoPreview(m) { _, _, mod, _ -> Box(mod) } }
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("mv-preview-empty").fetchSemanticsNodes().isNotEmpty() }
        onNode(hasText(My.breakSyllables(UiText.MV_PREVIEW_EMPTY.text(UiLanguage.BURMESE))) and hasAnyAncestor(hasTestTag("mv-preview-empty")))
            .assertExists()
        onNodeWithTag("mv-preview-video").assertDoesNotExist()
        onNodeWithTag("mv-preview-play").assertDoesNotExist()
    }
}
