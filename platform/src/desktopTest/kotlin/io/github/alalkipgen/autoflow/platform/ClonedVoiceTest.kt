package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.CloneLevel
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * The cloned voice with a stand-in for `llama-tts` (a shell script, so Linux only): the program's zip is unpacked once
 * and made executable, it runs in the model's folder with relative paths and the line in a file, and its take comes
 * back levelled; a program that fails says so.
 */
class ClonedVoiceTest {
    private val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")
    private val sha = "a".repeat(64)

    private fun wav(samples: FloatArray, rate: Int): ByteArray {
        val pcm = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { pcm.putShort((it.coerceIn(-1f, 1f) * 32767).toInt().toShort()) }
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + pcm.capacity()).put("WAVE".toByteArray()).put("fmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.capacity())
        return h.array() + pcm.array()
    }

    private fun sine(amp: Double, seconds: Double, rate: Int) = FloatArray((seconds * rate).toInt()) { (amp * sin(2 * PI * 440 * it / rate)).toFloat() }

    private fun zip(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { b ->
        ZipOutputStream(b).use { z -> entries.forEach { (n, bytes) -> z.putNextEntry(ZipEntry(n)); z.write(bytes); z.closeEntry() } }
    }.toByteArray()

    /** A store on disk whose "download" writes [content]'s bytes for each file name. */
    private fun store(root: File, content: Map<String, ByteArray>): OnDeviceModelStore {
        val fs = JvmFs()
        return OnDeviceModelStore(fs, root.path, object : ModelFiles {
            override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
                File(to).parentFile.mkdirs(); File(to).writeBytes(content.getValue(File(to).name)); return ModelFetch.Done
            }
            override fun deleteDir(dir: String) = File(dir).deleteRecursively()
        })
    }

    @Test
    fun theProgramRunsInTheModelsFolderAndItsTakeComesBackLevelled() {
        if (windows) return
        val root = Files.createTempDirectory("clone").toFile()
        try {
            val take = wav(sine(0.9, 1.0, 48_000), 48_000)
            // The stand-in writes its arguments beside it and the take to -o, as llama-tts does.
            val script = """
                #!/bin/sh
                here=${'$'}(dirname "${'$'}0")
                printf '%s\n' "${'$'}@" > "${'$'}here/args.txt"; pwd > "${'$'}here/pwd.txt"
                while [ ${'$'}# -gt 0 ]; do case "${'$'}1" in -o) out="${'$'}2";; -f) cp "${'$'}2" "${'$'}here/line.txt";; esac; shift; done
                cp "${'$'}here/take.wav" "${'$'}out"
            """.trimIndent()
            val program = zip(mapOf("llama-tts" to script.toByteArray(), "take.wav" to take, "libllama.so.1" to ByteArray(3)))
            val files = mapOf("VoxCPM2-Q4_K_M.gguf" to ByteArray(4), "mmproj-VoxCPM2-Q8_0.gguf" to ByteArray(5), "llama-tts-linux-x64.zip" to program)
            val clone = OnDeviceModel("voxcpm2", OnDeviceModel.CLONE, gate = mapOf("my" to "below"), files = listOf(
                ModelFile("VoxCPM2-Q4_K_M.gguf", "https://x/a", 4, sha), ModelFile("mmproj-VoxCPM2-Q8_0.gguf", "https://x/b", 5, sha)))
            val tool = OnDeviceModel("llama-tts-linux-x64", OnDeviceModel.PROGRAM, os = OnDeviceModel.OS_LINUX_X64,
                files = listOf(ModelFile("llama-tts-linux-x64.zip", "https://x/c", program.size.toLong(), sha)))
            val catalog = OnDeviceCatalog(models = listOf(clone, tool)).forPlatform(null, OnDeviceModel.OS_LINUX_X64)
            val s = store(root, files)
            val engines = JvmOnDeviceEngines()
            assertNull(engines.voice(s, catalog, "voxcpm2"), "nothing downloaded")
            runBlocking { s.fetch(clone); s.fetch(tool) }
            assertNull(engines.voice(s, catalog, "voxcpm2"), "no reference clip yet")
            File(s.myVoice()).also { it.parentFile.mkdirs() }.writeBytes(wav(sine(0.05, 12.0, 16_000), 16_000))
            val voice = assertNotNull(engines.voice(s, catalog, "voxcpm2"))
            assertSame(voice, engines.voice(s, catalog, "voxcpm2"), "kept while the clip and the files stay")

            val spoken = runBlocking { voice.speak("  မင်္ဂလာပါ။  ") }
            val bin = File(s.dir(tool), "bin")
            assertTrue(File(bin, "llama-tts").canExecute())
            assertEquals(File(s.dir(clone)).canonicalPath, File(bin, "pwd.txt").readText().trim().let { File(it).canonicalPath })
            val args = File(bin, "args.txt").readLines()
            assertEquals(listOf("-m", "VoxCPM2-Q4_K_M.gguf", "-mm", "mmproj-VoxCPM2-Q8_0.gguf", "--tts-speaker-file", "../my-voice/reference.wav"), args.take(6))
            assertEquals(listOf("-c", "2048", "-t"), args.drop(10).take(3))
            assertEquals(listOf("--seed", "42"), args.takeLast(2))
            assertTrue(args[7].startsWith("../my-voice/line-") && args[9].startsWith("../my-voice/take-"), args.toString())
            assertEquals("မင်္ဂလာပါ။", File(bin, "line.txt").readText(), "the line in UTF-8, trimmed")
            assertEquals(listOf("reference.wav"), File(s.myVoice()).parentFile.list()!!.toList(), "the line and the take are cleaned up")
            // Levelled to the reference (−20 LUFS after the clamp), under the limit, with the tail; no word times.
            assertEquals(48_000, spoken.rate)
            assertEquals(48_000 + (48_000 * CloneLevel.TAIL_SEC).toInt(), spoken.samples.size)
            assertEquals(-20.0, CloneLevel.lufs(spoken.samples.copyOf(48_000), 48_000)!!, 0.2)
            assertTrue(spoken.samples.all { abs(it) <= 10.0.pow(CloneLevel.LIMIT_DB / 20) + 1e-3 })
            assertTrue(spoken.words.isEmpty())

            // A new clip makes a new voice; a program that fails says why.
            File(bin, "llama-tts").writeText("#!/bin/sh\necho 'error: failed to load model' >&2\nexit 3\n")
            File(s.myVoice()).writeBytes(wav(sine(0.2, 12.0, 16_000), 16_000))
            File(s.myVoice()).setLastModified(System.currentTimeMillis() + 5_000)
            val next = assertNotNull(engines.voice(s, catalog, "voxcpm2"))
            assertTrue(next !== voice)
            val e = assertFailsWith<IllegalStateException> { runBlocking { next.speak("မင်္ဂလာပါ") } }
            assertTrue(e.message!!.contains("exit 3") && e.message!!.contains("failed to load model"), e.message)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun onAPhoneTheAppsOwnProgramRunsWithTheShortSettings() {
        if (windows) return
        val root = Files.createTempDirectory("clone-phone").toFile()
        try {
            val take = wav(sine(0.5, 1.0, 48_000), 48_000)
            val bundled = File(root, "lib/libllamatts.so").also { f ->
                f.parentFile.mkdirs()
                File(f.parentFile, "take.wav").writeBytes(take)
                f.writeText("#!/bin/sh\nhere=${'$'}(dirname \"${'$'}0\")\nprintf '%s\\n' \"${'$'}@\" > \"${'$'}here/args.txt\"\n" +
                    "while [ ${'$'}# -gt 0 ]; do case \"${'$'}1\" in -o) out=\"${'$'}2\";; esac; shift; done\ncp \"${'$'}here/take.wav\" \"${'$'}out\"\n")
                f.setExecutable(true, true)
            }
            val files = mapOf("VoxCPM2-Q4_K_M.gguf" to ByteArray(4), "mmproj-VoxCPM2-Q8_0.gguf" to ByteArray(5))
            val clone = OnDeviceModel("voxcpm2", OnDeviceModel.CLONE, gate = mapOf("my" to "below"), peakRamMb = 5139,
                phone = io.github.alalkipgen.autoflow.core.ondevice.PhoneFigures("test phone", 80.0, 4100), files = listOf(
                    ModelFile("VoxCPM2-Q4_K_M.gguf", "https://x/a", 4, sha), ModelFile("mmproj-VoxCPM2-Q8_0.gguf", "https://x/b", 5, sha)))
            val catalog = OnDeviceCatalog(models = listOf(clone)).forPlatform(OnDeviceModel.ANDROID_MAX_PEAK_MB, "android", phoneClone = true)
            val s = store(root, files)
            runBlocking { s.fetch(clone) }
            // 14 s of a voice with a pause at 7.5–8.0 s: the phone's reference ends in its middle.
            val clip = FloatArray(14 * 16_000) { i -> if (i in 120_000 until 128_000) 0f else (0.3 * sin(2 * PI * 220 * i / 16_000)).toFloat() }
            File(s.myVoice()).also { it.parentFile.mkdirs() }.writeBytes(wav(clip, 16_000))
            assertNull(JvmOnDeviceEngines().voice(s, catalog, "voxcpm2"), "no program in the app")
            val voice = assertNotNull(JvmOnDeviceEngines(bundled).voice(s, catalog, "voxcpm2"))
            runBlocking { voice.speak("မင်္ဂလာပါ") }
            val args = File(bundled.parentFile, "args.txt").readLines()
            assertEquals(listOf("--tts-speaker-file", "../my-voice/${ClonedVoice.SHORT_REFERENCE}"), args.drop(4).take(2))
            assertEquals(listOf("-c", "1024"), args.drop(10).take(2))
            val short = assertNotNull(io.github.alalkipgen.autoflow.media.audio.PcmWav.parse(File(File(s.myVoice()).parentFile, ClonedVoice.SHORT_REFERENCE).readBytes()))
            assertEquals(124_000.0, short.samples.size.toDouble(), 3.0)
            // The Self-test's 10-minute run: any clip, cut beside it.
            val example = File(root, "selftest/example.wav").also { it.parentFile.mkdirs(); it.writeBytes(wav(clip, 16_000)) }
            assertNull(ClonedVoice.forPhone(s, clone, bundled, File(example.parentFile, "none.wav")))
            runBlocking { assertNotNull(ClonedVoice.forPhone(s, clone, bundled, example)).speak("မင်္ဂလာပါ") }
            val cut = File(s.dir(clone)).toPath().relativize(File(example.parentFile, ClonedVoice.SHORT_REFERENCE).toPath()).toString()
            assertEquals(cut, File(bundled.parentFile, "args.txt").readLines()[5])
            assertTrue(s.deleteMyVoice() && !File(File(s.myVoice()).parentFile, ClonedVoice.SHORT_REFERENCE).exists(), "Remove deletes the cut too")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun aZipWithAFolderInANameIsNotUnpacked() {
        val dir = Files.createTempDirectory("unpack").toFile()
        try {
            val bad = File(dir, "bad.zip").also { it.writeBytes(zip(mapOf("../evil" to ByteArray(1)))) }
            assertNull(ClonedVoice.unpack(bad, File(dir, "bin"), sha))
            assertTrue(!File(dir, "evil").exists() && !File(dir, "bin").exists())
            val good = File(dir, "good.zip").also { it.writeBytes(zip(mapOf("llama-tts" to "x".toByteArray()))) }
            val bin = assertNotNull(ClonedVoice.unpack(good, File(dir, "bin"), sha))
            File(bin, "llama-tts").writeText("kept")
            assertEquals("kept", File(assertNotNull(ClonedVoice.unpack(good, bin, sha)), "llama-tts").readText(), "the same zip is not unpacked again")
            assertEquals("x", File(assertNotNull(ClonedVoice.unpack(good, bin, "b".repeat(64))), "llama-tts").readText(), "a new zip is")
        } finally {
            dir.deleteRecursively()
        }
    }
}
