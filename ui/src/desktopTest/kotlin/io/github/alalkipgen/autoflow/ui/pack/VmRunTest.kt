package io.github.alalkipgen.autoflow.ui.pack

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.QuickRun
import io.github.alalkipgen.autoflow.core.model.QuickTool
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.JvmRenderPackages
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.voice.EdgeVoices
import io.github.alalkipgen.autoflow.ui.voice.OnDeviceVoices
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** VM run: transcribe from the package's sound with the video's record kept, speak with voices a VM runs, then the return package. */
class VmRunTest {
    private val tmp: File = Files.createTempDirectory("af-vm-run").toFile()
    private val root = tmp.path.replace('\\', '/')
    private val fs = JvmFs()
    private val store = ProjectStore(fs)
    private val index = ProjectIndex(fs, "$root/app/projects.json")
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, index, current)
    private val dash = DashboardModel(fs, store, index, SettingsStore(fs, "$root/app/settings.json"), FakePicker(), current)
    private val dir = "$root/work/Film.autoflow"
    private val out = "$root/out".also { File(it).mkdirs() }
    private val video = SourceVideo("source/movie.mp4", 100, 2_000, 320, 240, 25.0, audioLeadMs = 120)

    @AfterTest
    fun cleanup() { tmp.deleteRecursively() }

    /** A Package for VM unpacked on the VM: no video, its sound, `render.json` naming [run]. */
    private fun unpacked(run: String? = "TRANSCRIBE", videoKey: String = "100-2000"): RenderPlan {
        val p = (store.create(dir, "Film", Mode.DUBBING) as CoreResult.Ok).value
        val saved = (store.save(dir, p.copy(subtitles = SubtitlesTool(video = video, quick = QuickRun(QuickTool.DUB, lang = "my", model = "nara")))) as CoreResult.Ok).value
        File("$dir/sound.flac").writeBytes(ByteArray(40) { 3 })
        val plan = RenderPlan(format = RenderPlan.FORMAT, mode = Mode.DUBBING, run = run, sound = PackageSound("sound.flac", videoKey, 2_000),
            packedFrom = PackedFrom(saved.id, saved.updatedAt), leftOut = listOf(LeftOutVideo("source/movie.mp4", 100, 2_000)))
        File("$dir/render.json").writeText(CoreJson.encodeToString(RenderPlan.serializer(), plan))
        return plan
    }

    private val heard = mutableListOf<Triple<SourceVideo?, String?, String?>>()

    /** The fake on-device transcribe: what the project's video was, then a new version with two lines. */
    private val transcribe = VmTranscribe { d, lang, model ->
        val p = session.projectAt(d)!!
        heard += Triple(p.subtitles?.video, lang, model)
        val doc = SubtitleDoc(source = "tx:x", nextId = 3, cues = listOf(SubtitleCue("c1", 1_000, 2_000, "Hello"), SubtitleCue("c2", 2_500, 3_000, "World")))
        val id = (ArtifactStore(fs, d).put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc).encodeToByteArray(), ArtifactKind.SUBTITLES, "json") as CoreResult.Ok).value.id
        session.update(d, p.id) { it.copy(subtitles = it.subtitles?.copy(current = id)) }
        null
    }

    /** The fake Speak: one take for line c1, saved as the job saves it. */
    private val speak = VmSpeak { d ->
        val au = (ArtifactStore(fs, d).put(ByteArray(64) { 1 }, ArtifactKind.AUDIO, "wav") as CoreResult.Ok).value.id
        val p = session.projectAt(d)!!
        session.update(d, p.id) { it.copy(dubbing = it.dubbing?.copy(takes = mapOf("c1" to DubTake(au, "k1", 900)))) }
        null
    }

    /** The fake VM render: [video] answers, then the export lands in `exports/` and the video is copied in. */
    private fun render(video: VmVideo) = object : VmRender {
        override suspend fun video(dir: String) = video.also {
            if (it == VmVideo.There) File("$dir/source").mkdirs().also { File("$dir/source/movie.mp4").writeBytes(ByteArray(100)) }
        }
        override suspend fun render(dir: String) =
            PackageRenderResult.Done(File("$dir/exports/Film.mp4").apply { parentFile.mkdirs(); writeBytes(ByteArray(8)) }.path.replace('\\', '/'))
    }

    private fun vm(t: VmTranscribe? = transcribe, s: VmSpeak? = speak, r: VmRender? = null) =
        VmRun(dash, session, fs, JvmRenderPackages(), t, s, r, app = "9.9.9", peakMemory = { "512 MB" })

    @Test
    fun transcribeHearsThePackagesSoundAndTheReturnKeepsThePhonesRecord() = runBlocking {
        val plan = unpacked()
        val done = assertIs<VmRun.Result.Done>(vm().run(dir, out, "Film"))
        val (during, lang, model) = heard.single()
        assertEquals(video.copy(file = "sound.flac", audioLeadMs = 0), during, "the sound is read with lead 0; size and length stay the video's")
        assertEquals("my" to "nara", lang to model, "the Quick run's language and model")
        assertEquals(video, session.projectAt(dir)!!.subtitles?.video, "the video's record is back")
        val srt = File(done.srt!!).readText()
        assertTrue("00:00:01,000 --> 00:00:02,000" in srt && "Hello" in srt && "World" in srt, srt)
        assertEquals(File("$out/Film-back.zip").canonicalFile, File(done.back).canonicalFile)
        ZipFile(done.back).use { z ->
            val names = z.entries().toList().map { it.name }
            assertFalse(names.any { it.endsWith("sound.flac") }, "the return leaves the sound out: $names")
            val log = z.getInputStream(z.getEntry("Film.autoflow/run.log")).readBytes().decodeToString()
            assertTrue("stage TRANSCRIBE" in log && "model nara" in log && "peak memory 512 MB" in log && "app 9.9.9" in log, log)
            val back = RenderPlan.decode(z.getInputStream(z.getEntry("Film.autoflow/render.json")).readBytes())!!
            assertNull(back.run, "nothing left for a VM")
            assertNull(back.sound)
            assertEquals("9.9.9", back.app)
            assertEquals(plan.packedFrom, back.packedFrom, "the phone's own packedFrom")
            assertEquals(plan.leftOut, back.leftOut)
        }
    }

    @Test
    fun gatesStopBeforeAnythingRuns() = runBlocking {
        unpacked(run = null)
        assertIs<VmRun.Result.Stopped>(vm().run(dir, out, "Film"), "made with Render package, not Package for VM")
        File(dir).deleteRecursively()
        unpacked(videoKey = "999-2000")
        val wrong = assertIs<VmRun.Result.Stopped>(vm().run(dir, out, "Film"))
        assertTrue("not from the project's video" in wrong.reason, wrong.reason)
        File("$dir/render.json").writeText(File("$dir/render.json").readText().replace("999-2000", "100-2000"))
        val stop = assertIs<VmRun.Result.Stopped>(vm(VmTranscribe { _, _, _ -> VmRun.Result.Stopped("models missing") }).run(dir, out, "Film"))
        assertEquals("models missing", stop.reason)
        assertTrue(heard.isEmpty())
        assertEquals(video, session.projectAt(dir)!!.subtitles?.video, "the record is back after a stop too")
        assertFalse(File("$out/Film-back.zip").exists())
    }

    @Test
    fun speakReturnsTheTakesWithoutAnSrt(): Unit = runBlocking {
        unpacked(run = "SPEAK")
        val id = session.projectAt(dir)!!.id
        session.update(dir, id) { it.copy(dubbing = DubbingTool(lock = VoiceLock(EdgeVoices.PROVIDER, "edge-tts", "NilarNeural", "my"))) }
        val done = assertIs<VmRun.Result.Done>(vm().run(dir, out, "Film"))
        assertNull(done.srt, "the .srt is transcribe's")
        ZipFile(done.back).use { z ->
            val names = z.entries().toList().map { it.name }
            assertTrue(names.any { it.startsWith("Film.autoflow/${ArtifactStore.ARTIFACTS_DIR}/") && it.endsWith(".wav") }, "the take rides back: $names")
            val log = z.getInputStream(z.getEntry("Film.autoflow/run.log")).readBytes().decodeToString()
            assertTrue("stage SPEAK" in log && "voice edge edge-tts NilarNeural" in log, log)
        }
        File(dir).deleteRecursively()
        unpacked(run = "RENDER")
        assertIs<VmRun.Result.Stopped>(vm().run(dir, out, "Film"), "render is not in this build")
    }

    @Test
    fun renderMakesTheVideoAndTheReturnLeavesItOut(): Unit = runBlocking {
        unpacked(run = "RENDER")
        val done = assertIs<VmRun.Result.Done>(vm(r = render(VmVideo.There)).run(dir, out, "Film"))
        assertEquals("$dir/exports/Film.mp4", done.video)
        ZipFile(done.back).use { z ->
            val names = z.entries().toList().map { it.name }
            assertFalse(names.any { it.endsWith(".mp4") }, "neither the video nor the export rides back: $names")
            val log = z.getInputStream(z.getEntry("Film.autoflow/run.log")).readBytes().decodeToString()
            assertTrue("stage RENDER" in log && "video Film.mp4" in log, log)
        }
        File(dir).deleteRecursively()
        unpacked(run = "RENDER")
        val stop = assertIs<VmRun.Result.Stopped>(vm(r = render(VmVideo.Missing("give it with --source"))).run(dir, out, "Film"))
        assertEquals("give it with --source", stop.reason)
        val gate = object : VmRender {
            override suspend fun video(dir: String) = VmVideo.There
            override suspend fun render(dir: String) = PackageRenderResult.Failed("2 lines are too long", blocked = true)
        }
        assertEquals("2 lines are too long", assertIs<VmRun.Result.Stopped>(vm(r = gate).run(dir, out, "Film"), "a gate before render: exit 2").reason)
    }

    @Test
    fun aCopyRendersWithItsOwnRecordAndTheReturnKeepsThePhones(): Unit = runBlocking {
        unpacked(run = "RENDER")
        val copy = video.copy(sizeBytes = 90, durationMs = 2_300, audioLeadMs = 0)
        val seen = mutableListOf<SourceVideo?>()
        val checked = object : VmRender {
            override suspend fun video(dir: String): VmVideo {
                val p = session.projectAt(dir)!!
                session.update(dir, p.id) { it.copy(subtitles = it.subtitles?.copy(video = copy)) }
                return VmVideo.There
            }
            override suspend fun render(dir: String): PackageRenderResult {
                seen += session.projectAt(dir)!!.subtitles?.video
                return PackageRenderResult.Done("$dir/exports/Film.mp4")
            }
        }
        val done = assertIs<VmRun.Result.Done>(vm(r = checked).run(dir, out, "Film"))
        assertEquals(listOf<SourceVideo?>(copy), seen, "the render reads the copy's size, length and lead")
        ZipFile(done.back).use { z ->
            val project = CoreJson.decodeFromString(io.github.alalkipgen.autoflow.core.model.Project.serializer(),
                z.getInputStream(z.getEntry("Film.autoflow/project.json")).readBytes().decodeToString())
            assertEquals(video, project.subtitles?.video, "the phone's record goes back")
        }
    }

    @Test
    fun speakRendersWhenTheVideoIsAtHand(): Unit = runBlocking {
        unpacked(run = "SPEAK")
        val done = assertIs<VmRun.Result.Done>(vm(r = render(VmVideo.There)).run(dir, out, "Film"))
        assertEquals("$dir/exports/Film.mp4", done.video, "speak, then render")
        File(dir).deleteRecursively()
        unpacked(run = "SPEAK")
        val takes = assertIs<VmRun.Result.Done>(vm(r = render(VmVideo.Missing("no video"))).run(dir, out, "Film"))
        assertNull(takes.video, "the takes still go back")
        ZipFile(takes.back).use { z ->
            val log = z.getInputStream(z.getEntry("Film.autoflow/run.log")).readBytes().decodeToString()
            assertTrue("render skipped: no video" in log, log)
        }
        File(dir).deleteRecursively()
        unpacked(run = "SPEAK")
        assertIs<VmRun.Result.Stopped>(vm(r = render(VmVideo.Refused("not the project's video"))).run(dir, out, "Film"))
    }

    @Test
    fun aVmSpeaksOnlyWithVoicesItCanRun() {
        val edge = VoiceLock(EdgeVoices.PROVIDER, "edge-tts", "NilarNeural", "my")
        val nara = VoiceLock(OnDeviceVoices.PROVIDER, "nara-mini", "Nara", "my")
        val mine = VoiceLock(OnDeviceVoices.PROVIDER, "voxcpm2", OnDeviceVoices.CLONE_VOICE, "my")
        val gemini = VoiceLock("gemini", "gemini-tts", "Charon", "my")
        assertNull(VmRun.refused(listOf(edge, nara), ready = { true }))
        assertTrue("Gemini key" in VmRun.refused(listOf(edge, gemini), ready = { true })!!)
        assertTrue("--fetch-models speak --model nara-mini" in VmRun.refused(listOf(nara), ready = { false })!!)
        assertTrue("My voice needs your clip" in VmRun.refused(listOf(mine), ready = { false })!!)
        assertNull(VmRun.refused(listOf(mine), ready = { true }), "My voice where its clip is")
    }
}
