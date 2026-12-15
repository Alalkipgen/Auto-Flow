package io.github.alalkipgen.autoflow.ui.pack

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.JvmRenderPackages
import io.github.alalkipgen.autoflow.ui.export.RecapFrames
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.PackageVideos
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Config only — a render package without the videos, and Open package asking for them back. */
@OptIn(ExperimentalTestApi::class)
class ConfigOnlyTest {
    private val tmp: File = Files.createTempDirectory("af-config-only").toFile()
    private val root = tmp.path.replace('\\', '/')
    private val fs = JvmFs()
    private val store = ProjectStore(fs)
    private val index = ProjectIndex(fs, "$root/app/projects.json")
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, index, current)
    private val settings = SettingsStore(fs, "$root/app/settings.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = "$root/projects/Film.autoflow"
    /** The fake ffprobe: a file's length is its first byte × 1 s. */
    private val length: suspend (String) -> Long? = { f -> File(f).readBytes().firstOrNull()?.let { (it.toInt() and 0xFF) * 1_000L } }

    @AfterTest
    fun cleanup() {
        scope.cancel()
        tmp.deleteRecursively()
    }

    private fun video(path: String, size: Int, seconds: Int) = File(path).apply { parentFile.mkdirs(); writeBytes(ByteArray(size) { seconds.toByte() }) }.path

    private fun subtitles(): OpenProject {
        val p = (store.create(dir, "Film", Mode.SUBTITLES) as CoreResult.Ok).value
        video("$dir/source/movie.mp4", 100, 2)
        val saved = (store.save(dir, p.copy(subtitles = SubtitlesTool(video = SourceVideo("source/movie.mp4", 100, 2_000, 320, 240, 25.0)))) as CoreResult.Ok).value
        return OpenProject(dir, saved).also(current::set)
    }

    private suspend fun configOnlyZip(): File {
        subtitles()
        val model = RenderPackageModel(session, fs, JvmRenderPackages(), RecapFrames(session, settings, fs), lexicon = { Lexicon() },
            share = null, scope = scope, length = length)
        model.pack(RenderPlan(mode = Mode.SUBTITLES), configOnly = true)
        val s = withTimeout(60_000) { model.state.first { it.dir == dir && !it.busy } }
        assertTrue(s.ok, s.notice?.text(UiLanguage.ENGLISH))
        return File(assertNotNull(s.zip))
    }

    @Test
    fun configOnlyLeavesOutTheSourceVideoAndListsItInRenderJson() = runBlocking {
        val zip = configOnlyZip()
        assertEquals("Film-config-only.zip", zip.name)
        ZipFile(zip).use { z ->
            val names = z.entries().toList().map { it.name }
            assertTrue("Film.autoflow/project.json" in names, names.toString())
            assertFalse("Film.autoflow/source/movie.mp4" in names, "the video stays out")
            val plan = CoreJson.decodeFromString(RenderPlan.serializer(), z.getInputStream(z.getEntry("Film.autoflow/render.json")).readBytes().decodeToString())
            assertEquals(listOf(LeftOutVideo("source/movie.mp4", 100, 2_000)), plan.leftOut)
        }
    }

    @Test
    fun musicVideoLeavesOutEveryShotVideoAndAsksBackOnlyTheAcceptedOnes() = runBlocking {
        val p = (store.create(dir, "Song", Mode.MUSIC_VIDEO) as CoreResult.Ok).value
        assertEquals(ConfigOnly.Plan(emptySet(), emptyList()), ConfigOnly.plan(p, dir, fs, length), "song, lyrics and storyboard only: packed as it is")
        val artifacts = ArtifactStore(fs, dir)
        val take = (artifacts.put(ByteArray(300) { 4 }, ArtifactKind.VIDEO, "mp4", 1) as CoreResult.Ok).value
        val accepted = (artifacts.put(ByteArray(200) { 5 }, ArtifactKind.VIDEO, "mp4", 1) as CoreResult.Ok).value
        val shots = listOf(Shot(1, 0, 5_000, videos = listOf(take.id, accepted.id), acceptedVideo = accepted.id), Shot(2, 5_000, 5_000))
        val plan = ConfigOnly.plan(p.copy(shots = shots), dir, fs, length)
        assertEquals(setOf("artifacts/${take.file}", "artifacts/${accepted.file}"), plan.leave)
        assertEquals(listOf(LeftOutVideo("artifacts/${accepted.file}", 200, 5_000, shot = 1)), plan.wanted)
    }

    @Test
    fun aVideoSharedByTwoShotsIsAskedBackOnceAndOneWhoseSizeCannotBeReadIsPacked() = runBlocking {
        val p = (store.create(dir, "Song", Mode.MUSIC_VIDEO) as CoreResult.Ok).value
        val artifacts = ArtifactStore(fs, dir)
        val shared = (artifacts.put(ByteArray(300) { 200.toByte() }, ArtifactKind.VIDEO, "mp4", 1) as CoreResult.Ok).value
        val other = (artifacts.put(ByteArray(200) { 5 }, ArtifactKind.VIDEO, "mp4", 2) as CoreResult.Ok).value
        // Shot 1 keeps the video as a version only; shot 2 and shot 3 both accepted it.
        val shots = listOf(Shot(1, 0, 5_000, videos = listOf(shared.id)), Shot(2, 5_000, 5_000, videos = listOf(other.id), acceptedVideo = shared.id),
            Shot(3, 10_000, 5_000, acceptedVideo = shared.id))
        val plan = ConfigOnly.plan(p.copy(shots = shots), dir, fs, length)
        assertEquals(setOf("artifacts/${shared.file}", "artifacts/${other.file}"), plan.leave)
        assertEquals(listOf(LeftOutVideo("artifacts/${shared.file}", 300, 200_000, shot = 2)), plan.wanted, "asked back once; 200 s, not negative")
        val unreadable = object : FileSystem by fs {
            override fun size(path: String): Long = if (path.endsWith(shared.file)) throw java.io.IOException("unreadable") else fs.size(path)
        }
        val packed = ConfigOnly.plan(p.copy(shots = shots), dir, unreadable, length)
        assertEquals(setOf("artifacts/${other.file}"), packed.leave, "a video whose size cannot be read stays in the package")
        assertEquals(emptyList(), packed.wanted)
    }

    /** A `.ts` import was rewrapped: the owner's own file is accepted by its size and rewrapped again on the way in. */
    @Test
    fun theOwnersOriginalTsIsAcceptedAndRewrappedOnTheWayIn(): Unit = runBlocking {
        val p = (store.create(dir, "Film", Mode.DUBBING) as CoreResult.Ok).value
        video("$dir/source/movie.mkv", 90, 2)
        val saved = (store.save(dir, p.copy(subtitles = SubtitlesTool(video = SourceVideo("source/movie.mkv", 90, 2_000, 320, 240, 25.0,
            originalSizeBytes = 120)))) as CoreResult.Ok).value
        val plan = ConfigOnly.plan(saved, dir, fs, length)
        val wanted = plan.wanted.single()
        assertEquals(120, wanted.originalSizeBytes)
        val ts = video("$root/in/movie.ts", 120, 2)
        val match = assertIs<ConfigOnly.Match.Ok>(ConfigOnly.match(listOf(wanted), listOf(ts), fs, length))
        val other = "$root/other.autoflow"
        val rewrapped = mutableListOf<String>()
        val rewrap = object : io.github.alalkipgen.autoflow.ui.projects.MovieRewrap {
            override suspend fun needed(path: String) = true
            override suspend fun write(from: String, to: String): Boolean {
                rewrapped += from
                File(to).writeBytes(ByteArray(90) { 2 })
                return true
            }
        }
        assertEquals(null, ConfigOnly.copyIn(fs, other, match.files, rewrap))
        assertEquals(listOf(ts), rewrapped)
        assertEquals(90, File("$other/source/movie.mkv").length())
        assertEquals("Cannot rewrap movie.ts as the project's video.", ConfigOnly.copyIn(fs, "$root/third.autoflow", match.files))
        assertFalse(File("$root/third.autoflow/source/movie.mkv.tmp").exists())
        val noOriginal = wanted.copy(originalSizeBytes = 0)
        assertIs<ConfigOnly.Match.Wrong>(ConfigOnly.match(listOf(noOriginal), listOf(ts), fs, length), "an older package knows only the copy")
    }

    @Test
    fun eachVideoIsFoundBySizeAndLengthAndAnotherOneSaysWhatWasExpected() = runBlocking {
        val wanted = LeftOutVideo("source/movie.mp4", 100, 2_000)
        val right = video("$root/in/movie.mp4", 100, 2)
        val longer = video("$root/in/longer.mp4", 100, 9)
        val bigger = video("$root/in/bigger.mp4", 150, 2)
        assertEquals(ConfigOnly.Match.Ok(listOf(wanted to right)), ConfigOnly.match(listOf(wanted), listOf(right), fs, length))
        val wrong = assertIs<ConfigOnly.Match.Wrong>(ConfigOnly.match(listOf(wanted), listOf(longer), fs, length))
        assertEquals("longer.mp4 is not the package's video: it expected 100 B and 0:02; this file is 100 B and 0:09.",
            ConfigOnly.notice(wrong)!!.text(UiLanguage.ENGLISH))
        assertIs<ConfigOnly.Match.Wrong>(ConfigOnly.match(listOf(wanted), listOf(bigger), fs, length))
        // Music Video: several videos from the chosen files, in any order; a missing one is named by its shot.
        val one = LeftOutVideo("artifacts/vd_aaaaaaaaaaaa.mp4", 100, 2_000, shot = 1)
        val three = LeftOutVideo("artifacts/vd_bbbbbbbbbbbb.mp4", 150, 2_000, shot = 3)
        assertEquals(ConfigOnly.Match.Ok(listOf(one to right, three to bigger)), ConfigOnly.match(listOf(one, three), listOf(longer, bigger, right), fs, length))
        val missing = assertIs<ConfigOnly.Match.NotFound>(ConfigOnly.match(listOf(one, three), listOf(right, longer), fs, length))
        assertEquals(UiNotice(UiText.PACKAGE_SHOT_VIDEO_NOT_FOUND, "n" to 3, "size" to "150 B", "length" to "0:02"), ConfigOnly.notice(missing))
    }

    @Test
    fun openPackageAsksForTheVideoRefusesAnotherOneThenCopiesItIn() = runBlocking {
        val zip = configOnlyZip()
        val other = "$root/other".also { fs.createDirectories(it) }
        val picker = FakePicker(folder = other, files = listOf(zip.path))
        val dash = DashboardModel(fs, store, index, settings, picker, current, packages = JvmRenderPackages(), videoLength = length)
        assertFalse(dash.openPackage(), "it waits for the video")
        val ask = assertNotNull(dash.packageVideos.value)
        assertEquals(listOf(LeftOutVideo("source/movie.mp4", 100, 2_000)), ask.wanted)
        assertFalse(File("$other/Film.autoflow").exists(), "nothing is unpacked before the video is found")

        picker.files = listOf(video("$root/in/other.mp4", 100, 7))
        assertFalse(dash.choosePackageVideos())
        assertEquals(UiText.PACKAGE_VIDEO_WRONG, dash.packageVideos.value?.problem?.key)
        assertFalse(File("$other/Film.autoflow").exists())

        picker.files = listOf(video("$root/in/movie.mp4", 100, 2))
        assertTrue(dash.choosePackageVideos(), dash.state.value.message)
        assertNull(dash.packageVideos.value)
        assertEquals("$other/Film.autoflow", current.state.value?.dir)
        assertContentEquals(File("$root/in/movie.mp4").readBytes(), File("$other/Film.autoflow/source/movie.mp4").readBytes())
        assertFalse(File("$other/Film.autoflow/source/movie.mp4.tmp").exists())
    }

    @Test
    fun cancelOpensNothing() = runBlocking {
        val zip = configOnlyZip()
        val other = "$root/other".also { fs.createDirectories(it) }
        val dash = DashboardModel(fs, store, index, settings, FakePicker(folder = other, files = listOf(zip.path)), current,
            packages = JvmRenderPackages(), videoLength = length)
        assertFalse(dash.openPackage())
        dash.cancelPackageVideos()
        assertNull(dash.packageVideos.value)
        assertFalse(File("$other/Film.autoflow").exists())
    }

    @Test
    fun theDialogListsTheVideosAndTheProblemInEnglishAndBurmese() = runComposeUiTest {
        val sample = PackageVideos("p.zip", "/d", listOf(LeftOutVideo("artifacts/vd_aaaaaaaaaaaa.mp4", 12_300_000, 5_000, shot = 1),
            LeftOutVideo("artifacts/vd_bbbbbbbbbbbb.mp4", 9_000_000, 4_000, shot = 2)),
            problem = UiNotice(UiText.PACKAGE_SHOT_VIDEO_NOT_FOUND, "n" to 2, "size" to "9.0 MB", "length" to "0:04"))
        var language by mutableStateOf(UiLanguage.ENGLISH)
        var v by mutableStateOf<PackageVideos?>(null)
        var chosen = 0
        setContent {
            CompositionLocalProvider(LocalUiLanguage provides language) {
                v?.let { PackageVideosDialog(it, { chosen++ }, { v = null }) }
            }
        }
        for (l in listOf(UiLanguage.ENGLISH, UiLanguage.BURMESE)) {
            language = l
            v = sample
            waitForIdle()
            assertEquals(2, onAllNodesWithTag("package-video-row", useUnmergedTree = true).fetchSemanticsNodes().size, l.name)
            onNodeWithTag("package-videos-problem", useUnmergedTree = true).assertExists()
            onNodeWithTag("package-videos-choose").performClick()
            v = sample.copy(busy = true)
            waitForIdle()
            onNodeWithTag("package-videos-choose").assertIsNotEnabled()
            v = sample
            waitForIdle()
            onNodeWithTag("package-videos-cancel").performClick()
            onNodeWithTag("package-videos").assertDoesNotExist()
        }
        assertEquals(2, chosen)
    }
}
