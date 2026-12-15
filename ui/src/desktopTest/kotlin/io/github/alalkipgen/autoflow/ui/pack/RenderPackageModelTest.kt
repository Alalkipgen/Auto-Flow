package io.github.alalkipgen.autoflow.ui.pack

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.library.LibraryStore
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.JvmRenderPackages
import io.github.alalkipgen.autoflow.platform.PackageFile
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.export.RecapFrames
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.PackageOver
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.voice.OnDeviceVoices
import java.io.File
import java.nio.file.Files
import java.util.Base64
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

/** Render package — the zip, its `render.json` and font, Open package, and the packaged font. */
@OptIn(ExperimentalTestApi::class)
class RenderPackageModelTest {
    private val tmp: File = Files.createTempDirectory("af-render-package").toFile()
    private val root = tmp.path.replace('\\', '/')
    private val fs = JvmFs()
    private val store = ProjectStore(fs)
    private val index = ProjectIndex(fs, "$root/app/projects.json")
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, index, current)
    private val settings = SettingsStore(fs, "$root/app/settings.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = "$root/projects/Film.autoflow"
    private val font: ByteArray = Base64.getMimeDecoder().decode(javaClass.getResourceAsStream("/fonts/NotoSansMyanmar-subset.ttf.b64")!!.readBytes())

    @AfterTest
    fun cleanup() {
        scope.cancel()
        tmp.deleteRecursively()
    }

    private fun open(): OpenProject {
        val p = (store.create(dir, "ရုပ်ရှင် Film", Mode.SUBTITLES) as CoreResult.Ok).value
        fs.createDirectories("$dir/source")
        fs.writeDurably("$dir/source/movie.mp4", ByteArray(100) { 1 })
        fs.createDirectories("$dir/exports")
        fs.writeDurably("$dir/exports/old.mp4", ByteArray(10))
        val saved = (store.save(dir, p.copy(subtitles = SubtitlesTool(video = SourceVideo("source/movie.mp4", 100, 2_000, 320, 240, 25.0)))) as CoreResult.Ok).value
        return OpenProject(dir, saved).also(current::set)
    }

    private fun settingsFont() {
        fs.createDirectories("$root/fonts")
        fs.writeDurably("$root/fonts/noto.ttf", font)
        settings.update { it.copy(fontPaths = listOf("$root/fonts/noto.ttf")) }
    }

    private fun model(packageSound: (suspend (String, String, Long) -> Boolean)? = null) = RenderPackageModel(session, fs, JvmRenderPackages(),
        RecapFrames(session, settings, fs), lexicon = { Lexicon(listOf(LexiconEntry("AI", "အေအိုင်"))) }, share = null, scope = scope,
        app = "0.4.2 (test)", packageSound = packageSound)

    @Test
    fun packWritesTheChoicesTheFontAndTheFixesIntoExports() = runBlocking {
        val opened = open()
        settingsFont()
        val model = model()
        model.pack(RenderPlan(mode = Mode.SUBTITLES, look = "BOXED", text = "BURMESE", lines = 2, length = "LONG"))
        val s = withTimeout(60_000) { model.state.first { it.dir == dir && !it.busy } }
        assertTrue(s.ok, s.notice?.text(UiLanguage.ENGLISH))
        assertEquals(UiText.PACKAGE_SAVED, s.notice?.key)
        val zip = File(assertNotNull(s.zip))
        assertEquals("ရုပ်ရှင်-Film-render-package.zip", zip.name)
        assertEquals("$dir/exports", zip.parentFile.path.replace('\\', '/'))
        ZipFile(zip).use { z ->
            val names = z.entries().toList().map { it.name }
            assertTrue("Film.autoflow/project.json" in names, names.toString())
            assertTrue("Film.autoflow/source/movie.mp4" in names)
            assertFalse(names.any { "/exports/" in it }, "a package never holds itself or other exports")
            val fontEntry = names.single { it.startsWith("Film.autoflow/fonts/") }
            assertContentEquals(font, z.getInputStream(z.getEntry(fontEntry)).readBytes())
            val plan = CoreJson.decodeFromString(RenderPlan.serializer(), z.getInputStream(z.getEntry("Film.autoflow/render.json")).readBytes().decodeToString())
            assertEquals(Mode.SUBTITLES, plan.mode)
            assertEquals("BOXED", plan.look)
            assertEquals(2, plan.lines)
            assertEquals("0.4.2 (test)", plan.app)
            assertEquals(fontEntry.removePrefix("Film.autoflow/"), plan.font)
            assertEquals(listOf(LexiconEntry("AI", "အေအိုင်")), plan.lexicon)
            assertEquals(PackedFrom(opened.project.id, opened.project.updatedAt), plan.packedFrom)
        }
    }

    /** A project saved after packing (a VM run, an edit) renders its own doc; an older app's plan keeps the package's. */
    @Test
    fun aProjectSavedAfterPackingDropsThePackagesDoc() {
        val packedAt = kotlin.time.Instant.parse("2026-12-14T10:00:00Z")
        val doc = io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc(source = "srt", nextId = 1, cues = emptyList())
        val plan = RenderPlan(mode = Mode.DUBBING, docVersion = "st_0123456789ab", doc = doc, size = "MEDIUM",
            packedFrom = PackedFrom("p1", packedAt))
        assertEquals(plan, fresh(plan, packedAt), "the project as packed")
        assertEquals(plan, fresh(plan, null), "a save time that cannot be read")
        val later = fresh(plan, packedAt + kotlin.time.Duration.parse("1s"))
        assertNull(later.doc)
        assertNull(later.docVersion)
        assertEquals("MEDIUM", later.size, "the other choices stay")
        val old = plan.copy(packedFrom = null)
        assertEquals(old, fresh(old, packedAt + kotlin.time.Duration.parse("1s")))
        assertFalse("packedFrom" in CoreJson.encodeToString(RenderPlan.serializer(), old), "written only when set")
    }

    /** A package that fails part way, or is stopped, never leaves Make package waiting. */
    @Test
    fun aFailedOrStoppedPackageGivesMakePackageBack() = runBlocking<Unit> {
        open()
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        var fail = true
        val packages = object : io.github.alalkipgen.autoflow.platform.RenderPackages by JvmRenderPackages() {
            override suspend fun pack(projectDir: String, folder: String, extras: List<PackageFile>, zip: String,
                onProgress: (io.github.alalkipgen.autoflow.platform.BackupProgress) -> Unit, leave: Set<String>):
                PlatformResult<io.github.alalkipgen.autoflow.platform.PackedProject> {
                if (fail) throw java.io.IOException("disk full")
                started.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val model = RenderPackageModel(session, fs, packages, RecapFrames(session, settings, fs), lexicon = { Lexicon.EMPTY }, share = null, scope = scope)
        model.pack(RenderPlan(mode = Mode.SUBTITLES))
        val failed = withTimeout(10_000) { model.state.first { it.dir == dir && !it.busy } }
        assertEquals(UiNotice(UiText.RESULT_DETAIL, "detail" to "disk full"), failed.notice)
        assertFalse(failed.ok)
        // Stopped part way (the app's scope cancelled): the card is not left busy.
        fail = false
        model.pack(RenderPlan(mode = Mode.SUBTITLES), configOnly = true)
        withTimeout(10_000) { started.await() }
        assertTrue(model.state.value.busy)
        scope.coroutineContext[kotlinx.coroutines.Job]!!.children.forEach { it.cancel() }
        withTimeout(10_000) { model.state.first { !it.busy } }
    }

    @Test
    fun openPackageUnpacksIntoTheChosenFolderAddsOnlyNewFixesAndOpensIt() = runBlocking {
        open()
        val zip = "$root/Film-render-package.zip"
        val plan = RenderPlan(mode = Mode.SUBTITLES, lexicon = listOf(LexiconEntry("AI", "အေအိုင်"), LexiconEntry("TV", "တီဗွီ")))
        val extras = listOf(PackageFile(RenderPlan.FILE, CoreJson.encodeToString(RenderPlan.serializer(), plan).encodeToByteArray()))
        assertIs<PlatformResult.Ok<*>>(JvmRenderPackages().pack(dir, "Film.autoflow", extras, zip))
        val library = LibraryStore(fs, "$root/app/library")
        library.save(library.load().copy(lexicon = listOf(LexiconEntry("TV", "တီဗီ"))))
        val other = "$root/other"
        fs.createDirectories(other)
        val dash = DashboardModel(fs, store, index, settings, FakePicker(folder = other, files = listOf(zip)), current,
            packages = JvmRenderPackages(), library = library)
        assertTrue(dash.openPackage(), dash.state.value.message)
        assertEquals("$other/Film.autoflow", current.state.value?.dir)
        assertEquals("ရုပ်ရှင် Film", current.state.value?.project?.name)
        assertEquals(UiText.PACKAGE_OPENED, dash.state.value.notice?.key)
        assertEquals(listOf(LexiconEntry("TV", "တီဗီ"), LexiconEntry("AI", "အေအိုင်")), library.load().lexicon.toList(),
            "the Library's own TV stays; only AI is added")
    }

    private suspend fun packed(configOnly: Boolean): String {
        val model = model()
        model.pack(RenderPlan(mode = Mode.SUBTITLES), configOnly)
        val s = withTimeout(60_000) { model.state.first { it.dir == dir && !it.busy } }
        assertTrue(s.ok, s.notice?.text(UiLanguage.ENGLISH))
        return assertNotNull(s.zip)
    }

    private fun projectFolders() = File("$root/projects").list()!!.filter { it.endsWith(".autoflow") }.sorted()

    /** One package opened twice leaves one project and one video: Replace, and the video it holds is not asked for. */
    @Test
    fun aPackageOpenedTwiceOverItsProjectLeavesOneProjectAndOneVideo() = runBlocking {
        val opened = open()
        index.record(dir, opened.project)
        val zip = packed(configOnly = true)
        val dash = DashboardModel(fs, store, index, settings, FakePicker(folder = "$root/projects", files = listOf(zip)), current,
            packages = JvmRenderPackages())
        repeat(2) {
            assertFalse(dash.openPackage())
            val over = assertNotNull(dash.packageOver.value)
            assertEquals(dir, over.target)
            assertFalse(over.changed, "the project is as it was packed")
            assertTrue(dash.replaceWithPackage(), dash.state.value.message)
            assertNull(dash.packageVideos.value, "the project holds the left-out video")
            assertEquals(UiText.PACKAGE_REPLACED, dash.state.value.notice?.key)
        }
        assertEquals(listOf("Film.autoflow"), projectFolders())
        assertEquals(listOf("movie.mp4"), File("$dir/source").list()!!.toList())
        assertEquals(opened.project.id, current.state.value?.project?.id)
        assertTrue(File("$dir/project.json.bak").isFile)
    }

    /** A VM's return from another app version says so before Replace; a newer project format is refused before unpacking. */
    @Test
    fun aPackageFromAnotherVersionSaysSoAndANewerFormatIsRefused() = runBlocking {
        val opened = open()
        index.record(dir, opened.project)
        val zip = packed(configOnly = true)
        fun dash(app: String, zip: String) = DashboardModel(fs, store, index, settings, FakePicker(folder = "$root/projects", files = listOf(zip)), current,
            packages = JvmRenderPackages(), app = app)
        val other = dash("0.5.0", zip)
        assertFalse(other.openPackage())
        assertEquals("0.4.2 (test)", assertNotNull(other.packageOver.value).otherApp)
        val same = dash("0.4.2 (test)", zip)
        assertFalse(same.openPackage())
        assertNull(assertNotNull(same.packageOver.value).otherApp)
        // The same package with a project.json from a newer format.
        val newer = "$root/newer.zip"
        java.util.zip.ZipFile(zip).use { z -> java.util.zip.ZipOutputStream(File(newer).outputStream()).use { out ->
            for (e in z.entries()) {
                out.putNextEntry(java.util.zip.ZipEntry(e.name))
                val bytes = z.getInputStream(e).readBytes()
                out.write(if (e.name.endsWith("/project.json")) bytes.decodeToString().replace(Regex("\"schemaVersion\"\\s*:\\s*\\d+"), "\"schemaVersion\": 99").encodeToByteArray() else bytes)
                out.closeEntry()
            }
        } }
        val refused = dash("0.4.2 (test)", newer)
        assertFalse(refused.openPackage())
        assertEquals(UiText.PACKAGE_NEWER, refused.state.value.notice?.key)
        assertNull(refused.packageOver.value, "nothing asked, nothing unpacked")
        assertEquals(listOf("Film.autoflow"), projectFolders())
    }

    @Test
    fun theOverDialogSaysWhichVersionMadeThePackage() = runComposeUiTest {
        val o = PackageOver("p.zip", root, dir, "Film.autoflow", changed = false, wanted = emptyList(), otherApp = "0.5.0")
        setContent { PackageOverDialog(o, {}, {}, {}) }
        onNodeWithTag("package-over-app").assertExists()
        onNodeWithText(UiNotice(UiText.PACKAGE_OTHER_APP, "app" to "0.5.0").text(UiLanguage.ENGLISH), substring = true).assertExists()
    }

    /** A project saved after packing is a conflict: the dialog says so, and Open as copy keeps both. */
    @Test
    fun aProjectChangedAfterPackingOpensAsACopy() = runBlocking {
        val opened = open()
        index.record(dir, opened.project)
        val zip = packed(configOnly = false)
        store.update(dir) { it.copy(name = "Edited") }
        val dash = DashboardModel(fs, store, index, settings, FakePicker(folder = "$root/projects", files = listOf(zip)), current,
            packages = JvmRenderPackages())
        assertFalse(dash.openPackage())
        assertTrue(assertNotNull(dash.packageOver.value).changed)
        assertTrue(dash.openPackageAsCopy(), dash.state.value.message)
        assertEquals(listOf("Film (restored).autoflow", "Film.autoflow"), projectFolders())
        assertEquals("Edited", (store.open(dir) as CoreResult.Ok).value.name, "the project here is untouched")
    }

    /** Package for VM: a Config only package whose render.json names the stage the VM starts at. */
    @Test
    fun packageForVmLeavesOutTheVideoAndNamesTheNextStage() = runBlocking {
        val p = (store.create(dir, "Dub", Mode.DUBBING) as CoreResult.Ok).value
        fs.createDirectories("$dir/source")
        fs.writeDurably("$dir/source/movie.mp4", ByteArray(100) { 1 })
        val saved = (store.save(dir, p.copy(subtitles = SubtitlesTool(video = SourceVideo("source/movie.mp4", 100, 2_000, 320, 240, 25.0)))) as CoreResult.Ok).value
        current.set(OpenProject(dir, saved))
        val written = mutableListOf<Pair<String, String>>()
        val model = model { video, out, _ -> written += video to out; File(out).writeBytes(ByteArray(10) { 7 }); true }
        val stage = model.vmStage(600_000, null)
        assertEquals(io.github.alalkipgen.autoflow.core.dubbing.VmStage.TRANSCRIBE, stage, "Video step: no lines yet")
        model.packForVm(RenderPlan(mode = Mode.DUBBING), stage)
        val s = withTimeout(60_000) { model.state.first { it.dir == dir && !it.busy } }
        assertTrue(s.ok, s.notice?.text(UiLanguage.ENGLISH))
        ZipFile(assertNotNull(s.zip)).use { z ->
            assertFalse(z.entries().toList().any { it.name.endsWith("movie.mp4") }, "Config only")
            val plan = CoreJson.decodeFromString(RenderPlan.serializer(), z.getInputStream(z.getEntry("Film.autoflow/render.json")).readBytes().decodeToString())
            assertEquals("TRANSCRIBE", plan.run)
            assertEquals(listOf("source/movie.mp4"), plan.leftOut.map { it.path })
            assertEquals(PackageSound("sound.flac", "100-2000", 2_000), plan.sound, "Sound in package: the VM transcribes")
            assertEquals(10, z.getInputStream(z.getEntry("Film.autoflow/sound.flac")).readBytes().size)
        }
        assertEquals(listOf("$dir/source/movie.mp4"), written.map { it.first })
        assertFalse(File(written.single().second).exists(), "the sound is never kept in the project")
        model.packForVm(RenderPlan(mode = Mode.DUBBING), io.github.alalkipgen.autoflow.core.dubbing.VmStage.SPEAK)
        val speak = withTimeout(60_000) { model.state.first { it.dir == dir && !it.busy } }
        ZipFile(assertNotNull(speak.zip)).use { z ->
            assertEquals("100-2000", RenderPlan.decode(z.getInputStream(z.getEntry("Film.autoflow/render.json")).readBytes())?.sound?.videoKey, "the copy check's sound")
        }
        val failed = model { _, _, _ -> false }
        failed.packForVm(RenderPlan(mode = Mode.DUBBING), stage)
        val f = withTimeout(60_000) { failed.state.first { it.dir == dir && !it.busy && it.notice != null } }
        assertEquals(UiText.PACKAGE_VM_NO_SOUND, f.notice?.key, "no sound, no package")
        failed.packForVm(RenderPlan(mode = Mode.DUBBING), io.github.alalkipgen.autoflow.core.dubbing.VmStage.RENDER)
        val noSound = withTimeout(60_000) { failed.state.first { it.dir == dir && !it.busy } }
        ZipFile(assertNotNull(noSound.zip)).use { z ->
            assertNull(RenderPlan.decode(z.getInputStream(z.getEntry("Film.autoflow/render.json")).readBytes())?.sound, "render goes without it")
        }
        assertFalse("\"run\"" in CoreJson.encodeToString(RenderPlan.serializer(), RenderPlan(mode = Mode.DUBBING)), "written only when set")
    }

    @Test
    fun thePackageForVmDialogSaysWhereTheVmStarts() = runComposeUiTest {
        open()
        val model = model()
        setContent { PackageForVmDialog(model, { RenderPlan(mode = Mode.SUBTITLES) }, io.github.alalkipgen.autoflow.core.dubbing.VmStage.SPEAK) {} }
        onNodeWithText(UiText.PACKAGE_VM_SPEAK.text(UiLanguage.ENGLISH)).assertExists()
        onNodeWithTag("package-vm-make").performClick()
        waitUntil(timeoutMillis = 60_000) { onAllNodesWithTag("package-vm-notice").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("SPEAK", RenderPlan.decode(JvmRenderPackages().let { p -> runBlocking { (p.read(assertNotNull(model.state.value.zip), RenderPlan.FILE) as PlatformResult.Ok).value!! } })?.run)
    }

    /** VM render: the dialog says where the VM gets the video; a pasted link goes into render.json, a bad one keeps Make off. */
    @Test
    fun thePackageForVmDialogSaysWhereTheVmGetsTheVideo() = runComposeUiTest {
        open()
        val model = model()
        val render = io.github.alalkipgen.autoflow.core.dubbing.VmStage.RENDER
        setContent { PackageForVmDialog(model, { RenderPlan(mode = Mode.SUBTITLES) }, render) {} }
        onNodeWithTag("package-vm-link").assertDoesNotExist()
        val field = onNodeWithContentDescription(UiText.PACKAGE_VM_LINK_HINT.text(UiLanguage.ENGLISH))
        field.performTextInput("not a link")
        onNodeWithTag("package-vm-link-bad").assertExists()
        onNodeWithTag("package-vm-make").assertIsNotEnabled()
        field.performTextClearance()
        field.performTextInput("https://youtu.be/dQw4w9WgXcQ")
        onNodeWithTag("package-vm-link-bad").assertDoesNotExist()
        onNodeWithTag("package-vm-make").performClick()
        waitUntil(timeoutMillis = 60_000) { onAllNodesWithTag("package-vm-notice").fetchSemanticsNodes().isNotEmpty() }
        val plan = RenderPlan.decode(JvmRenderPackages().let { p -> runBlocking { (p.read(assertNotNull(model.state.value.zip), RenderPlan.FILE) as PlatformResult.Ok).value!! } })
        assertEquals("https://youtu.be/dQw4w9WgXcQ", plan?.videoLink)
        // A project from Link import: its own link, nothing to paste.
        val video = session.projectAt(dir)!!.subtitles!!.video!!.copy(link = "https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        current.set(OpenProject(dir, (store.save(dir, session.projectAt(dir)!!.let { it.copy(subtitles = it.subtitles!!.copy(video = video)) }) as CoreResult.Ok).value))
        assertEquals(video.link, model.vmLink())
        assertFalse(model.vmRenders(io.github.alalkipgen.autoflow.core.dubbing.VmStage.TRANSCRIBE), "transcribe needs no video")
    }

    /** Package for VM at speak: a Gemini voice stops Make; My voice waits for "The VM has my clip". */
    @Test
    fun thePackageForVmDialogGivesTheVmOnlyVoicesItRuns() = runComposeUiTest {
        val o = open()
        fun voice(lock: VoiceLock) = current.set(OpenProject(dir, (store.save(dir, session.projectAt(dir)!!.copy(dubbing = DubbingTool(lock = lock))) as CoreResult.Ok).value))
        voice(VoiceLock("gemini", "gemini-tts", "Charon", "my"))
        val model = model()
        val speak = io.github.alalkipgen.autoflow.core.dubbing.VmStage.SPEAK
        assertEquals(UiText.PACKAGE_VM_VOICE_KEY, model.vmVoice(speak, myClip = true))
        assertNull(model.vmVoice(io.github.alalkipgen.autoflow.core.dubbing.VmStage.RENDER, myClip = false), "only speak asks")
        voice(VoiceLock(OnDeviceVoices.PROVIDER, "voxcpm2", OnDeviceVoices.CLONE_VOICE, "my"))
        setContent { PackageForVmDialog(model, { RenderPlan(mode = Mode.DUBBING) }, speak) {} }
        onNodeWithTag("package-vm-voice").assertExists()
        onNodeWithTag("package-vm-make").assertIsNotEnabled()
        onNodeWithTag("package-vm-clip").performClick()
        onNodeWithTag("package-vm-voice").assertDoesNotExist()
        onNodeWithTag("package-vm-make").assertIsEnabled()
        assertEquals(dir, o.dir)
    }

    @Test
    fun aPackagedFontIsUsedBeforeTheSettingsFonts() {
        open()
        val frames = RecapFrames(session, settings, fs)
        assertNull(frames.font(), "no Settings font, no built-ins")
        fs.createDirectories("$dir/${RecapFrames.PACKAGED_FONTS_DIR}")
        fs.writeDurably("$dir/${RecapFrames.PACKAGED_FONTS_DIR}/Packaged.ttf", font)
        val packaged = assertNotNull(frames.font())
        assertContentEquals(font, packaged.bytes)
        assertNull(frames.font(projectDir = null), "another project does not see it")
    }

    @Test
    fun theCardMakesThePackageAndShowsWhereItWent() = runComposeUiTest {
        open()
        settingsFont()
        val model = model()
        setContent { CompositionLocalProvider(LocalRenderPackages provides model) { RenderPackageCard({ RenderPlan(mode = Mode.SUBTITLES) }) } }
        onNodeWithTag("render-package").assertExists()
        onNodeWithTag("render-package-make").assertDoesNotExist()
        onNodeWithText("+").performClick()
        onNodeWithTag("render-package-make").performClick()
        waitUntil(timeoutMillis = 60_000) { onAllNodesWithTag("render-package-folder").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("render-package-notice").assertExists()
        assertTrue(File("$dir/exports/ရုပ်ရှင်-Film-render-package.zip").isFile)
    }

    @Test
    fun withoutPackagesTheCardIsNotShown() = runComposeUiTest {
        setContent { RenderPackageCard({ RenderPlan(mode = Mode.SUBTITLES) }) }
        onNodeWithTag("render-package").assertDoesNotExist()
    }

    @Test
    fun safeNamesKeepBurmeseLettersAndDigits() {
        assertEquals("ရုပ်ရှင်-Film-2", RenderPackageModel.safeName("ရုပ်ရှင် Film 2"))
        assertEquals("project", RenderPackageModel.safeName("///"))
    }
}
