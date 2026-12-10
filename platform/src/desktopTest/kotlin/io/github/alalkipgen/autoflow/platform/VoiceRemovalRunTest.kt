package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSeparation
import io.github.alalkipgen.autoflow.core.ondevice.Stems
import io.github.alalkipgen.autoflow.core.ondevice.VoiceRemoval
import io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * `VoiceRemovalRun` — the voice removal pipeline as a queue task. With stand-in engines (music = half the
 * input from both, so min-spec keeps it) and the real ffmpeg (skipped without one): both m4a files, the music lowered
 * 3 dB only where the VAD heard speech, the voice the other half, the work folder gone; windows that join as one
 * run and a stop that keeps the made windows; and the refusals before any work. The real engines run in `SherpaSeparationTest` and `VoiceRemovalRealTest`.
 */
class VoiceRemovalRunTest {
    private val ffmpeg = System.getenv("AUTOFLOW_FFMPEG") ?: "ffmpeg"
    private val hasFfmpeg = runCatching { ProcessBuilder(ffmpeg, "-version").start().waitFor() == 0 }.getOrDefault(false)
    private val dir = Files.createTempDirectory("voice-removal").toFile()
    private val models = File(dir, "models").apply { mkdirs() }.let { m ->
        val f = listOf("vocals.int8.onnx", "accompaniment.int8.onnx", "UVR_MDXNET_9482.onnx", "silero_vad.onnx").map { File(m, it).apply { writeBytes(ByteArray(1)) }.path }
        VoiceRemovalJob.Models(f[0], f[1], f[2], f[3])
    }

    private object Tools : ToolRunner {
        override suspend fun run(command: List<String>, workDir: String, timeoutMs: Long, keepOutput: Boolean, onLine: (String) -> Unit): ToolExec =
            when (val r = ProcessRunner.run(command, File(workDir), timeoutMs, keepOutput, onLine)) {
                is ProcessRunner.Exec.Done -> ToolExec.Done(r.exitCode, r.output, r.tail, r.wallMs, r.timedOut)
                is ProcessRunner.Exec.CannotStart -> ToolExec.CannotStart(r.message)
            }
    }

    private class Half : OnDeviceSeparation, AutoCloseable {
        var closed = false
        override suspend fun separate(left: FloatArray, right: FloatArray) =
            Stems(FloatArray(left.size) { left[it] / 2 }, FloatArray(left.size) { right[it] / 2 }, FloatArray(left.size) { left[it] / 2 }, FloatArray(left.size) { right[it] / 2 })
        override fun close() { closed = true }
    }

    private fun run(memory: Long? = null, free: Long? = null, heard: List<Pair<Int, Int>> = listOf(16_000 to 32_000), engines: MutableList<Half> = mutableListOf()) =
        VoiceRemovalRun(FfmpegRunner(Tools, ffmpeg), memory = { memory }, freeBytes = { free },
            spleeter = { Half().also(engines::add) }, uvr = { Half().also(engines::add) }, stretches = { _, samples -> check(samples.size in 95_000..97_000); heard })

    private fun task(): MediaTaskJob {
        File(dir, "source").mkdirs()
        val wav = File(dir, "source/tone.wav")
        // Without ffmpeg (the Windows job) a stand-in file: the refusals come before anything reads it.
        if (!wav.isFile && !hasFfmpeg) wav.writeBytes(ByteArray(1_000))
        if (!wav.isFile) check(ProcessBuilder(ffmpeg, "-hide_banner", "-y", "-f", "lavfi", "-i", "sine=frequency=440:duration=6:sample_rate=44100",
            "-af", "volume=0.5", "-ac", "2", wav.path).redirectErrorStream(true).start().waitFor() == 0)
        return VoiceRemovalJob.task("source/tone.wav", wav.length(), 6_000, models, "test", VoiceRemoval.OFFERED_DB)
    }

    /** RMS of [file]'s left channel from [fromS] to [toS] seconds (ffmpeg decodes it). */
    private fun rms(file: File, fromS: Double, toS: Double): Double {
        val p = ProcessBuilder(ffmpeg, "-hide_banner", "-nostdin", "-i", file.path, "-ss", "$fromS", "-t", "${toS - fromS}", "-ac", "1", "-f", "f32le", "-")
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val b = ByteBuffer.wrap(p.inputStream.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        p.waitFor()
        var s = 0.0; var n = 0
        while (b.hasRemaining()) { val v = b.get(); s += v * v; n++ }
        return sqrt(s / n)
    }

    /** The voice for the speech scan is read in pieces straight into the samples, the same values as one whole read. */
    @Test
    fun theVoiceIsReadInPiecesAsTheSameSamples() {
        val n = 100_003
        val want = ShortArray(n) { ((it * 37) % 65_536 - 32_768).toShort() }
        val bytes = ByteBuffer.allocate(n * 2 + 1).order(ByteOrder.LITTLE_ENDIAN).apply { asShortBuffer().put(want) }.array()
        val f = Files.createTempFile("voice16k", ".pcm").toFile()
        try {
            f.writeBytes(bytes) // an odd last byte is no sample
            assertTrue(want.contentEquals(VoiceRemovalRun.readPcm16(f)))
        } finally {
            f.delete()
        }
    }

    @Test
    fun bothStemsAreWrittenAndTheMusicIsLoweredOnlyUnderSpeech() = runBlocking {
        if (!hasFfmpeg) {
            if (System.getenv("AUTOFLOW_EXPECT_FFMPEG") == "1") kotlin.test.fail("AUTOFLOW_EXPECT_FFMPEG=1 but no ffmpeg on PATH / AUTOFLOW_FFMPEG")
            println("VoiceRemovalRunTest skipped (no ffmpeg)"); return@runBlocking
        }
        val t = task()
        val part = t.partPath(dir.path)
        val engines = mutableListOf<Half>()
        val seen = mutableListOf<Double>()
        val state = run(engines = engines).run(t, dir.path, part) { seen += it }
        assertIs<RenderState.Done>(state, "$state")
        val music = File(part)
        val voice = File(MediaTaskJob.absolute(dir.path, VoiceRemovalJob.parse(t.args)!!.voice))
        assertTrue(music.length() > 1000 && voice.isFile && voice.length() > 1000)
        assertFalse(File("$part.work").exists(), "the scratch folder is deleted")
        assertEquals(2, engines.size); assertTrue(engines.all { it.closed }, "each engine is closed after its pass")
        assertEquals(1.0, seen.last()); assertEquals(seen.sorted(), seen)
        val under = rms(music, 1.2, 1.8) // inside the VAD's 1 … 2 s (±50 ms, smoothed over 100 ms)
        val clear = rms(music, 3.2, 3.8)
        assertEquals(-VoiceRemoval.OFFERED_DB, 20 * kotlin.math.log10(under / clear), 0.2)
        assertEquals(rms(voice, 3.2, 3.8), clear, clear * 0.03) // half each, away from the lowered stretch
    }

    /** A scratch file that ends early fails the task with a plain reason (no exception out of the task). */
    @Test
    fun aWorkFileThatEndsEarlyFailsTheTaskInsteadOfThrowing() = runBlocking {
        if (!hasFfmpeg) { println("VoiceRemovalRunTest skipped (no ffmpeg)"); return@runBlocking }
        val t = task()
        val part = t.partPath(dir.path)
        // Between the passes the first pass's music file loses its second half (as on a full or failing disk).
        val cut = { java.io.RandomAccessFile(File("$part.work/scratch/spleeter.f32"), "rw").use { it.setLength(it.length() / 2) }; Half() }
        val state = VoiceRemovalRun(FfmpegRunner(Tools, ffmpeg), memory = { null }, freeBytes = { null },
            spleeter = { Half() }, uvr = { cut() }, stretches = { _, _ -> emptyList() }).run(t, dir.path, part) {}
        val failed = assertIs<RenderState.Failed>(state, "$state")
        assertTrue(failed.reason.startsWith("the voice removal work files could not be read or written"), failed.reason)
        assertTrue(File("$part.work").isDirectory, "the work folder stays for the next run")
        assertFalse(File(part).exists())
    }

    /** In 2-s windows the 6-s sound comes out as one run makes it, and a stop in the third window keeps the first two. */
    @Test
    fun windowsJoinAsOneRunAndAStopKeepsTheMadeOnes() = runBlocking {
        if (!hasFfmpeg) { println("VoiceRemovalRunTest skipped (no ffmpeg)"); return@runBlocking }
        val t = task()
        val part = t.partPath(dir.path)
        val music = File(part.removeSuffix(".part.m4a") + ".m4a")
        fun windowed(spleeter: () -> OnDeviceSeparation, heard: MutableList<Int> = mutableListOf()) = VoiceRemovalRun(FfmpegRunner(Tools, ffmpeg),
            memory = { null }, freeBytes = { null }, spleeter = { spleeter() }, uvr = { Half() }, stretches = { _, s -> heard += s.size; emptyList() },
            windowFrames = 2L * 44_100, marginFrames = 44_100L / 2)
        // One run, then the same in windows: the same music, sample for sample within the encoding.
        assertIs<RenderState.Done>(VoiceRemovalRun(FfmpegRunner(Tools, ffmpeg), memory = { null }, freeBytes = { null },
            spleeter = { Half() }, uvr = { Half() }, stretches = { _, _ -> emptyList() }).run(t, dir.path, part) {})
        File(part).renameTo(music)
        val once = samples(music)
        File(dir, "exports/voice-removal/other.part.m4a.work").mkdirs()
        var opened = 0
        val stopped = runCatching { windowed({ if (++opened == 3) throw kotlinx.coroutines.CancellationException("stopped"); Half() }).run(t, dir.path, part) {} }
        assertIs<kotlinx.coroutines.CancellationException>(stopped.exceptionOrNull())
        val work = File("$part.work")
        assertTrue(listOf("0.music.flac", "0.voice.flac", "1.music.flac", "1.voice.flac").all { File(work, it).isFile }, "${work.list()?.toList()}")
        assertFalse(File(work, "2.music.flac").exists())
        assertFalse(File(dir, "exports/voice-removal/other.part.m4a.work").exists(), "another source's work folder goes")
        // Export again: only the third window is made.
        opened = 0
        val heard = mutableListOf<Int>()
        assertIs<RenderState.Done>(windowed({ opened++; Half() }, heard).run(t, dir.path, part) {})
        assertEquals(1, opened, "only the window the stop left")
        assertEquals(1, heard.size); assertTrue(heard.single() in 41_000..42_200, "the VAD reads one window (its 2 s and the context before it): ${heard.single()}")
        assertFalse(work.exists(), "the work folder goes once both files are made")
        val joined = samples(File(part))
        assertEquals(once.size.toDouble(), joined.size.toDouble(), 2_048.0, "the same length")
        val n = minOf(once.size, joined.size)
        val diff = sqrt((0 until n).sumOf { ((once[it] - joined[it]) * (once[it] - joined[it])).toDouble() } / n)
        val level = sqrt((0 until n).sumOf { (once[it] * once[it]).toDouble() } / n)
        assertTrue(diff < level * 0.02, "windows join without a gap or a jump: ${diff / level}")
    }

    /** [file]'s left channel as 44.1 kHz float samples. */
    private fun samples(file: File): FloatArray {
        val p = ProcessBuilder(ffmpeg, "-hide_banner", "-nostdin", "-i", file.path, "-ac", "1", "-ar", "44100", "-f", "f32le", "-")
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val b = ByteBuffer.wrap(p.inputStream.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        p.waitFor()
        return FloatArray(b.remaining()).also { b.get(it) }
    }

    @Test
    fun itRefusesBeforeAnyWorkWithoutModelsMemoryOrStorage() = runBlocking {
        val t = task()
        val part = t.partPath(dir.path)
        File(models.vad).delete()
        assertTrue(assertIs<RenderState.Failed>(run().run(t, dir.path, part) {}).reason.contains("not downloaded"))
        File(models.vad).writeBytes(ByteArray(1))
        val low = assertIs<RenderState.Failed>(run(memory = VoiceRemoval.MEMORY_BYTES - 1).run(t, dir.path, part) {})
        assertTrue(low.reason.startsWith("not enough free memory"), low.reason)
        if (hasFfmpeg) {
            val full = assertIs<RenderState.Failed>(run(free = 1_000_000).run(t, dir.path, part) {})
            assertTrue(full.reason.startsWith("not enough free storage"), full.reason)
            assertFalse(File("$part.work/scratch").exists(), "refused before the window is read")
        }
        assertFalse(File(part).exists())
    }

    @Test
    fun deviceMemoryReadsMemAvailable() {
        assertEquals(2_048L * 1024, DeviceMemory.parseMeminfo("MemTotal:  8000 kB\nMemFree:  10 kB\nMemAvailable:    2048 kB\n"))
        assertEquals(null, DeviceMemory.parseMeminfo("MemTotal: 1 kB"))
    }

    /**
     * Source sound alignment: a film whose sound starts 0.278 s after its picture, or 0.2 s before it, with a click at
     * 0.30 s of the picture — the music & effects keep the click at 0.30 s ±10 ms.
     */
    @Test
    fun theMusicStartsAtTheFirstVideoFrame() = runBlocking {
        if (!hasFfmpeg) { println("VoiceRemovalRunTest skipped (no ffmpeg)"); return@runBlocking }
        for (leadMs in listOf(278L, -200L)) {
            File(dir, "source").mkdirs()
            val clickAt = (300 - leadMs) / 1000.0
            fun ff(vararg a: String) = check(ProcessBuilder(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin") + a).directory(dir)
                .redirectErrorStream(true).start().let { p -> p.inputStream.readBytes(); p.waitFor() } == 0) { a.joinToString(" ") }
            ff("-f", "lavfi", "-i", "color=c=black:s=64x36:r=24:d=4", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "source/pic.mp4")
            ff("-f", "lavfi", "-i", "aevalsrc='if(between(t,$clickAt,${clickAt + 0.02}),0.9*sin(2*PI*1000*t),0)':s=44100:d=4", "-ac", "2", "source/snd.wav")
            val shift = arrayOf("-itsoffset", "%.3f".format(java.util.Locale.ROOT, kotlin.math.abs(leadMs) / 1000.0))
            val pic = arrayOf("-i", "source/pic.mp4"); val snd = arrayOf("-i", "source/snd.wav")
            ff(*(if (leadMs > 0) pic + shift + snd else shift + pic + snd), "-map", "0:v", "-map", "1:a", "-c:v", "copy", "-c:a", "aac", "-b:a", "192k",
                "-t", "4", "source/film-$leadMs.mp4")
            val film = File(dir, "source/film-$leadMs.mp4")
            val t = VoiceRemovalJob.task("source/film-$leadMs.mp4", film.length(), 4_000, models, "test", VoiceRemoval.OFFERED_DB, leadMs)
            assertEquals(leadMs, VoiceRemovalJob.parse(t.args)!!.leadMs)
            val part = t.partPath(dir.path)
            val state = VoiceRemovalRun(FfmpegRunner(Tools, ffmpeg), memory = { null }, freeBytes = { null }, spleeter = { Half() }, uvr = { Half() },
                stretches = { _, _ -> emptyList() }).run(t, dir.path, part) {}
            assertIs<RenderState.Done>(state, "$state")
            val p = ProcessBuilder(ffmpeg, "-hide_banner", "-nostdin", "-i", part, "-ac", "1", "-ar", "48000", "-f", "f32le", "-")
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val b = ByteBuffer.wrap(p.inputStream.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            p.waitFor()
            val samples = FloatArray(b.remaining()).also { b.get(it) }
            val at = samples.indexOfFirst { kotlin.math.abs(it) > 0.2f } * 1000.0 / 48_000
            assertTrue(kotlin.math.abs(at - 300) <= 10, "sound $leadMs ms after the picture: the click at $at ms, not 300 ms")
        }
    }
}
