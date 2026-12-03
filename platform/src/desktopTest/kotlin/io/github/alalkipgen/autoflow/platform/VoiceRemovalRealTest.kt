package io.github.alalkipgen.autoflow.platform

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
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * F5 U-6a (D-217): the voice-removal queue task with the real models (Spleeter, UVR-MDX-Net 9482, Silero VAD in
 * `AUTOFLOW_ON_DEVICE_MODELS`; the `on-device` job fetches them) and ffmpeg, on an upstream speech clip over made-up
 * chords: both m4a files the length of the source, the voices in the voice file and not in the music. Prints the time
 * and the process's memory before and at its peak (Linux `VmRSS`, `VmHWM`). Skipped (and said so) without the models or ffmpeg.
 */
class VoiceRemovalRealTest {
    private val ffmpeg = System.getenv("AUTOFLOW_FFMPEG") ?: "ffmpeg"
    private val models = System.getenv("AUTOFLOW_ON_DEVICE_MODELS")?.let(::File)
        ?.takeIf { d -> listOf("vocals.int8.onnx", "accompaniment.int8.onnx", "UVR_MDXNET_9482.onnx", "silero_vad.onnx", "test_wavs/en.wav").all { File(d, it).isFile } }
    private val hasFfmpeg = runCatching { ProcessBuilder(ffmpeg, "-version").start().waitFor() == 0 }.getOrDefault(false)

    private object Tools : ToolRunner {
        override suspend fun run(command: List<String>, workDir: String, timeoutMs: Long, keepOutput: Boolean, onLine: (String) -> Unit): ToolExec =
            when (val r = ProcessRunner.run(command, File(workDir), timeoutMs, keepOutput, onLine)) {
                is ProcessRunner.Exec.Done -> ToolExec.Done(r.exitCode, r.output, r.tail, r.wallMs, r.timedOut)
                is ProcessRunner.Exec.CannotStart -> ToolExec.CannotStart(r.message)
            }
    }

    /** RMS (dBFS) of [file], down-mixed, from [fromS] to [toS] seconds. */
    private fun level(file: File, fromS: Double, toS: Double): Double {
        val p = ProcessBuilder(ffmpeg, "-hide_banner", "-nostdin", "-i", file.path, "-ss", "$fromS", "-t", "${toS - fromS}", "-ac", "1", "-f", "f32le", "-")
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val b = ByteBuffer.wrap(p.inputStream.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        p.waitFor()
        var s = 0.0; var n = 0
        while (b.hasRemaining()) { val v = b.get(); s += v * v; n++ }
        return 20 * log10(sqrt(s / n) + 1e-9)
    }

    private fun seconds(file: File): Double {
        val p = ProcessBuilder(ffmpeg, "-hide_banner", "-nostdin", "-i", file.path, "-ac", "1", "-ar", "8000", "-f", "s16le", "-")
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val bytes = p.inputStream.readBytes().size
        p.waitFor()
        return bytes / 2 / 8000.0
    }

    /** Linux `/proc/self/status` [field] (`VmRSS`, `VmHWM`) in MB; null elsewhere. */
    private fun memoryMb(field: String): Long? = runCatching {
        File("/proc/self/status").readLines().firstOrNull { it.startsWith("$field:") }?.split(Regex("\\s+"))?.get(1)?.toLong()?.div(1024)
    }.getOrNull()

    @Test
    fun aSpeechClipOverChordsComesApartIntoTwoFiles() = runBlocking {
        val models = models
        if (models == null || !hasFfmpeg) { println("VoiceRemovalRealTest skipped (no voice-removal models in AUTOFLOW_ON_DEVICE_MODELS, or no ffmpeg)"); return@runBlocking }
        val dir = Files.createTempDirectory("voice-removal-real").toFile()
        try {
            // 20 s: chords all through, the 7 s speech clip from 3 s.
            val src = File(dir, "source/film.m4a").apply { parentFile.mkdirs() }
            val made = ProcessBuilder(
                ffmpeg, "-hide_banner", "-y", "-i", File(models, "test_wavs/en.wav").path,
                "-f", "lavfi", "-i", "sine=frequency=220:duration=20:sample_rate=44100", "-f", "lavfi", "-i", "sine=frequency=329.63:duration=20:sample_rate=44100",
                "-filter_complex", "[0:a]aresample=44100,adelay=3000,apad,volume=1.5[v];[1:a]volume=0.12[a];[2:a]volume=0.08[b];[v][a][b]amix=inputs=3:duration=longest:normalize=0,atrim=0:20[m]",
                "-map", "[m]", "-ac", "2", "-c:a", "aac", "-b:a", "192k", src.path,
            ).redirectErrorStream(true).start().let { it.inputStream.readBytes(); it.waitFor() }
            check(made == 0 && src.length() > 1000) { "could not make the test film" }
            val paths = VoiceRemovalJob.Models(
                File(models, "vocals.int8.onnx").path, File(models, "accompaniment.int8.onnx").path,
                File(models, "UVR_MDXNET_9482.onnx").path, File(models, "silero_vad.onnx").path,
            )
            val task = VoiceRemovalJob.task("source/film.m4a", src.length(), 20_000, paths, "real", VoiceRemoval.OFFERED_DB)
            val part = task.partPath(dir.path)
            val before = memoryMb("VmRSS")
            val start = System.nanoTime()
            val state = VoiceRemovalRun(FfmpegRunner(Tools, ffmpeg), memory = { null }).run(task, dir.path, part) {}
            val took = (System.nanoTime() - start) / 1e9
            assertIs<RenderState.Done>(state, "$state")
            val music = File(part)
            val voice = File(MediaTaskJob.absolute(dir.path, VoiceRemovalJob.parse(task.args)!!.voice))
            assertEquals(20.0, seconds(music), 0.2)
            assertEquals(20.0, seconds(voice), 0.2)
            val voiceInSpeech = level(voice, 4.0, 9.0)
            val voiceInChords = level(voice, 12.0, 19.0)
            val musicInChords = level(music, 12.0, 19.0)
            val chords = level(src, 12.0, 19.0)
            println(
                "VoiceRemovalRealTest: 20 s in %.1f s; voice file %.1f dB in the speech, %.1f dB over chords alone; music %.1f dB vs %.1f dB in the source; memory %s MB before, %s MB peak"
                    .format(took, voiceInSpeech, voiceInChords, musicInChords, chords, before ?: "?", memoryMb("VmHWM") ?: "?"),
            )
            assertTrue(voiceInSpeech - voiceInChords >= 15, "the voice file keeps the speech and not the chords")
            assertEquals(chords, musicInChords, 3.0, "the music file keeps the chords where nobody speaks")
        } finally {
            dir.deleteRecursively()
        }
    }
}
