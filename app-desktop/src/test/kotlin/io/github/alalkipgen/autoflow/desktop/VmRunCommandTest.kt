package io.github.alalkipgen.autoflow.desktop

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.platform.AppDirs
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.JvmRenderPackages
import io.github.alalkipgen.autoflow.platform.PackageFile
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.pack.PackageSound
import io.github.alalkipgen.autoflow.ui.pack.RenderPlan
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** `AutoFlow --run` — arguments, exit codes, and a package unpacked with its sound that stops at a gate. */
class VmRunCommandTest {
    private val tmp: File = Files.createTempDirectory("af-vm-run").toFile()

    @AfterTest
    fun cleanup() { tmp.deleteRecursively() }

    @Test
    fun argumentsAreReadAndBadOnesAreRefused() {
        val (a, bad) = VmRunCommand.parse(listOf("--run", "p.zip", "--home", "h", "--out", "o", "--lang", "my", "--model", "nara"))
        assertNull(bad)
        assertEquals(VmRunCommand.Args(File("p.zip").absoluteFile, File("h").absoluteFile, File("o").absoluteFile, "my", "nara"), a)
        assertEquals(File("v.mp4").absoluteFile, VmRunCommand.parse(listOf("--run", "p.zip", "--home", "h", "--source", "v.mp4")).first?.source)
        assertEquals("--home is needed: the folder with the on-device models.", VmRunCommand.parse(listOf("--run", "p.zip")).second)
        assertEquals("--out needs a value.", VmRunCommand.parse(listOf("--run", "p.zip", "--home", "h", "--out")).second)
        assertTrue(VmRunCommand.parse(listOf("--run", "p.zip", "q.zip", "--home", "h")).second!!.startsWith("Unknown argument"))
        assertEquals(null to null, VmRunCommand.parse(listOf("--run", "--help")), "help")
        val out = ByteArrayOutputStream()
        assertEquals(VmRunCommand.OK, VmRunCommand.run(listOf("--run", "-h"), PrintStream(out), PrintStream(ByteArrayOutputStream())))
        assertTrue("Usage: AutoFlow --run" in out.toString())
        assertEquals(VmRunCommand.STOPPED, VmRunCommand.run(listOf("--run", File(tmp, "missing.zip").path, "--home", tmp.path),
            PrintStream(ByteArrayOutputStream()), PrintStream(ByteArrayOutputStream())))
    }

    @Test
    fun fetchModelsNeedsAKnownTaskAndAHome() {
        val err = ByteArrayOutputStream()
        assertEquals(VmRunCommand.STOPPED, VmRunCommand.fetch(listOf("--fetch-models", "--home", tmp.path), PrintStream(ByteArrayOutputStream()), PrintStream(err)))
        assertTrue("Give what to fetch: transcribe, speak, remove." in err.toString(), err.toString())
        assertEquals(VmRunCommand.STOPPED, VmRunCommand.fetch(listOf("--fetch-models", "voices", "--home", tmp.path), PrintStream(ByteArrayOutputStream()), PrintStream(ByteArrayOutputStream())))
        val noHome = ByteArrayOutputStream()
        assertEquals(VmRunCommand.STOPPED, VmRunCommand.fetch(listOf("--fetch-models", "transcribe"), PrintStream(ByteArrayOutputStream()), PrintStream(noHome)))
        assertTrue("--home is needed" in noHome.toString(), noHome.toString())
        assertNull(System.getProperty(AppDirs.HOME_OVERRIDE_PROPERTY))
    }

    /** A transcribe package on a home without on-device models: unpacked with its sound, then exit 2 saying how to fetch them. */
    @Test
    fun aHomeWithoutModelsStopsAtTheGate() {
        val fs = JvmFs()
        val store = ProjectStore(fs)
        val dir = File(tmp, "phone/Film.autoflow").path
        val p = (store.create(dir, "Film", Mode.DUBBING) as CoreResult.Ok).value
        val video = SourceVideo("source/movie.mp4", 100, 2_000, 320, 240, 25.0)
        store.save(dir, p.copy(subtitles = SubtitlesTool(video = video)))
        val sound = File(tmp, "sound.flac").apply { writeBytes(ByteArray(30) { 1 }) }
        val plan = RenderPlan(format = RenderPlan.FORMAT, mode = Mode.DUBBING, run = "TRANSCRIBE", sound = PackageSound(PackageFile.SOUND, "100-2000", 2_000))
        val zip = File(tmp, "vm/Film-config-only.zip")
        assertIs<PlatformResult.Ok<*>>(runBlocking { JvmRenderPackages().pack(dir, "Film.autoflow", listOf(
            PackageFile(RenderPlan.FILE, CoreJson.encodeToString(RenderPlan.serializer(), plan).encodeToByteArray()),
            PackageFile(PackageFile.SOUND, ByteArray(0), file = sound.path)), zip.path) })
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = VmRunCommand.run(listOf("--run", zip.path, "--home", File(tmp, "home").path, "--lang", "my"), PrintStream(out), PrintStream(err))
        assertEquals(VmRunCommand.STOPPED, code, "$out\n$err")
        assertTrue("--fetch-models transcribe" in err.toString(), err.toString())
        assertTrue(File(tmp, "vm/Film.autoflow/sound.flac").isFile, "the sound comes out of the zip for the run")
        assertTrue(File(tmp, "vm/${VmRunCommand.LOG}").isFile)
        assertNull(System.getProperty(AppDirs.HOME_OVERRIDE_PROPERTY))
    }
}
