package io.github.alalkipgen.autoflow.platform

import com.sun.jna.Platform
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Kernel32Util
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSeparation
import io.github.alalkipgen.autoflow.core.ondevice.SeparationWindows
import io.github.alalkipgen.autoflow.core.ondevice.Stems
import io.github.alalkipgen.autoflow.core.ondevice.VoiceRemoval
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * With Spleeter's two models and UVR-MDX-Net 9482 (F3d-3) in `AUTOFLOW_ON_DEVICE_MODELS` (the `on-device`
 * job and the Windows job fetch them from the `models-1` mirror): an upstream speech clip over made-up chords is split on sherpa-onnx's own runtime
 * (one ONNX Runtime in the process), window by window with joins inside the clip. Skipped (and said so) without the
 * models; the quality gate is the voice removal gate on a film (`docs/perf/separation.md`).
 */
class SherpaSeparationTest {
    private val dir = System.getenv("AUTOFLOW_ON_DEVICE_MODELS")?.let(::File)?.takeIf { File(it, "vocals.int8.onnx").isFile && File(it, "UVR_MDXNET_9482.onnx").isFile }

    @Test
    fun aVoiceAndChordsComeApartOnSherpaOnnxsRuntime() = split("Spleeter", 6.0, 6.0) { sep, uvr, n, read, write ->
        // 3 s kept a window: two joins inside the 7 s clip.
        SeparationWindows.run(sep, n, read, write, keep = 3 * OnDeviceSeparation.SAMPLE_RATE, margin = OnDeviceSeparation.SAMPLE_RATE)
    }

    /** F3d-3: Spleeter ∧ UVR-MDX-Net 9482 (min-spec, `VoiceRemoval`) on the same clip, both on the one runtime. */
    @Test
    fun theFixRoundPairSplitsTheSameClip() = split("VoiceRemoval", 6.0, 6.0) { sep, uvr, n, read, write ->
        val l = ArrayList<Float>(); val r = ArrayList<Float>()
        VoiceRemoval.first(sep, n, read, { a, b -> l += a.toList(); r += b.toList() })
        VoiceRemoval.second(uvr, n, read, { from, c -> l.subList(from.toInt(), from.toInt() + c).toFloatArray() to r.subList(from.toInt(), from.toInt() + c).toFloatArray() }, write)
    }

    private fun split(
        name: String,
        musicBar: Double,
        voiceBar: Double,
        run: suspend (SherpaSeparation, SherpaSeparation, Long, (Long, Int) -> Pair<FloatArray, FloatArray>, (Stems) -> Unit) -> Unit,
    ) {
        val dir = dir
        if (dir == null) { println("SherpaSeparationTest skipped (no Spleeter / UVR in AUTOFLOW_ON_DEVICE_MODELS)"); return }
        val voice = speech(File(dir, "test_wavs/en.wav"))
        val n = voice.size
        val music = FloatArray(n) { i ->
            val t = i.toDouble() / OnDeviceSeparation.SAMPLE_RATE
            (listOf(220.0 to .5, 277.18 to .4, 329.63 to .4, 440.0 to .2).sumOf { (f, a) -> sin(2 * PI * f * t) * a } * (0.6 + 0.4 * sin(2 * PI * 0.25 * t))).toFloat()
        }
        scaleTo(voice, 0.075); scaleTo(music, 0.075)
        val left = FloatArray(n) { voice[it] + music[it] }
        val right = FloatArray(n) { 0.8f * voice[it] + music[it] }
        val gotVoice = ArrayList<Float>(n)
        val gotMusic = ArrayList<Float>(n)
        SherpaSeparation.open(File(dir, "vocals.int8.onnx"), File(dir, "accompaniment.int8.onnx")).use { sep ->
            SherpaSeparation.openUvr(File(dir, "UVR_MDXNET_9482.onnx")).use { uvr ->
                runBlocking {
                    run(sep, uvr, n.toLong(), { from, count -> left.copyOfRange(from.toInt(), from.toInt() + count) to right.copyOfRange(from.toInt(), from.toInt() + count) },
                        { gotVoice += it.voiceLeft.toList(); gotMusic += it.musicLeft.toList() })
                }
                assertEquals(1, loadedRuntimes().size, "ONNX Runtime libraries in this process: ${loadedRuntimes()}")
            }
        }
        assertEquals(n, gotMusic.size)
        val musicGain = sdr(music, gotMusic.toFloatArray()) - sdr(music, left)
        val voiceGain = sdr(voice, gotVoice.toFloatArray()) - sdr(voice, left)
        println("SherpaSeparationTest: $name music SDR +%.1f dB, voice SDR +%.1f dB over the mix".format(musicGain, voiceGain))
        assertTrue(musicGain >= musicBar && voiceGain >= voiceBar, "$name: music +$musicGain dB, voice +$voiceGain dB (Linux, 2026-12-03: Spleeter +11.7 / +11.7, VoiceRemoval +11.6 / +11.6)")
        assertTrue(gotMusic.all { it.isFinite() && kotlin.math.abs(it) < 1f } && gotVoice.all { it.isFinite() && kotlin.math.abs(it) < 1f })
    }

    /** A 16-bit mono WAV at [OnDeviceSeparation.SAMPLE_RATE] (linear interpolation; enough for a test). */
    private fun speech(wav: File): FloatArray {
        val b = ByteBuffer.wrap(wav.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val rate = b.getInt(24)
        var at = 12
        while (String(wav.readBytes(), at, 4, Charsets.US_ASCII) != "data") at += 8 + b.getInt(at + 4)
        val pcm = FloatArray(b.getInt(at + 4) / 2) { b.getShort(at + 8 + 2 * it) / 32768f }
        return FloatArray((pcm.size.toLong() * OnDeviceSeparation.SAMPLE_RATE / rate).toInt()) { i ->
            val x = i.toDouble() * rate / OnDeviceSeparation.SAMPLE_RATE
            val k = x.toInt().coerceAtMost(pcm.size - 2)
            (pcm[k] + (pcm[k + 1] - pcm[k]) * (x - k)).toFloat()
        }
    }

    private fun scaleTo(x: FloatArray, rms: Double) {
        val g = (rms / kotlin.math.sqrt(x.sumOf { it.toDouble() * it } / x.size)).toFloat()
        for (i in x.indices) x[i] *= g
    }

    private fun sdr(ref: FloatArray, est: FloatArray): Double =
        10 * log10(ref.sumOf { it.toDouble() * it } / ref.indices.sumOf { val d = (ref[it] - est[it]).toDouble(); d * d })

    private fun loadedRuntimes(): Set<String> = if (Platform.isWindows()) {
        Kernel32Util.getModules(Kernel32.INSTANCE.GetCurrentProcessId())
            .filter { it.szModule().equals("onnxruntime.dll", ignoreCase = true) }.map { it.szExePath() }.toSet()
    } else {
        File("/proc/self/maps").readLines().map { it.substringAfterLast(' ') }.filter { "libonnxruntime" in it }.toSet()
    }
}
