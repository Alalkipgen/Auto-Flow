package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.dubbing.DubLevel
import io.github.alalkipgen.autoflow.core.dubbing.DubLevels
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.*

/** BS.1770 loudness of a take, and a dub with 2–3 voices mixed within ±2 LU of each other. */
class DubVoiceLevelsTest {
    private fun sine(hz: Double, amp: Double, rate: Int, ms: Long, leadMs: Long = 0, tailMs: Long = 0): FloatArray {
        val lead = (leadMs * rate / 1000).toInt(); val n = (ms * rate / 1000).toInt(); val tail = (tailMs * rate / 1000).toInt()
        return FloatArray(lead + n + tail) { i -> if (i < lead || i >= lead + n) 0f else (amp * sin(2 * PI * hz * (i - lead) / rate)).toFloat() }
    }

    @Test fun loudnessIsBs1770ForAnySampleRateAndGatesSilence() {
        for (rate in listOf(48_000, 24_000, 16_000)) {
            val l = Loudness.integrated(sine(1_000.0, 0.1, rate, 2_000), rate)!!
            assertTrue(abs(l - -23.0) <= 0.2, "a 1 kHz sine at 0.1 is −23 LUFS at $rate Hz: $l")
        }
        // 3 s of silence around 1 s of tone: the silent blocks are gated out (only the blocks over the edges count, as in BS.1770)
        val padded = sine(1_000.0, 0.1, 24_000, 1_000, leadMs = 1_500, tailMs = 1_500)
        val gated = Loudness.integrated(padded, 24_000)!!
        assertTrue(gated in -24.5..-23.0, "the silence does not pull it down to the 4 s average (−29): $gated")
        RealFfmpeg.orSkip("DubVoiceLevelsTest")?.let { (ffmpeg, _) ->
            val dir = RealFfmpeg.tempDir("loudness")
            try {
                for ((name, x) in listOf("tone" to sine(440.0, 0.2, 24_000, 2_000), "padded" to padded)) {
                    File(dir, "$name.wav").writeBytes(PcmWav.encode(24_000, x))
                    val log = RealFfmpeg.run(listOf(ffmpeg, "-hide_banner", "-nostdin", "-i", File(dir, "$name.wav").path, "-af", "ebur128", "-f", "null", "-")).second
                    val theirs = Regex("""I:\s+(-?[0-9.]+) LUFS""").findAll(log).last().groupValues[1].toDouble()
                    val ours = Loudness.integrated(x, 24_000)!!
                    assertTrue(abs(ours - theirs) <= 0.3, "$name: ours $ours LUFS, ffmpeg ebur128 $theirs LUFS")
                }
            } finally { dir.deleteRecursively() }
        }
        assertNull(Loudness.integrated(FloatArray(24_000), 24_000), "silence has no loudness")
        assertNull(Loudness.integrated(FloatArray(0), 24_000))
        val short = Loudness.integrated(sine(1_000.0, 0.1, 24_000, 200), 24_000)!!
        assertTrue(abs(short - -23.0) <= 0.5, "shorter than one block: one block ($short)")
        assertEquals(0.5, Loudness.peak(PcmWav(24_000, floatArrayOf(0.1f, -0.5f, 0.25f))), 1e-6)
    }

    @Test fun oneVoiceKeepsTheChainAsBeforeAndAGainIsOneVolumeFilter() {
        val c = DubCue("takes/a.wav", 500, 150, 1_400)
        assertEquals(DubMixer.chain(0, c, "c0"), DubMixer.chain(0, c.copy(gainDb = 0.0), "c0"))
        assertFalse("volume" in DubMixer.chain(0, c, "c0"))
        assertTrue(DubMixer.chain(0, c.copy(gainDb = -6.5), "c0").startsWith("[0:a]aformat=sample_rates=48000:channel_layouts=stereo,volume=-6.5dB,atrim="))
        assertNotEquals(DubMixer.stemArgs(listOf(c), 3_000), DubMixer.stemArgs(listOf(c.copy(gainDb = 3.0)), 3_000), "a gain makes a new stem")
    }

    @Test fun realFfmpegMixesThreeVoicesWithinTwoLuOfEachOther() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("DubVoiceLevelsTest") ?: return
        val dir = RealFfmpeg.tempDir("dub-levels")
        try {
            File(dir, "takes").mkdirs()
            val a = VoiceLock("gemini", "tts-a", "Kore", "my"); val b = VoiceLock("gemini", "tts-a", "Puck", "my")
            val c = VoiceLock("edge", "edge", "my-MM-ThihaNeural", "my")
            // voice, pitch, level: A at 0.3 (the project voice), B much quieter, C much louder — 24 kHz mono, as TTS gives
            val takes = listOf(Triple(a, 220.0, 0.3), Triple(b, 330.0, 0.1), Triple(c, 180.0, 0.6), Triple(a, 240.0, 0.3), Triple(b, 300.0, 0.11), Triple(c, 200.0, 0.55))
            val levels = takes.mapIndexed { i, (v, hz, amp) ->
                val bytes = PcmWav.encode(24_000, sine(hz, amp, 24_000, 1_200, leadMs = 150, tailMs = 300))
                File(dir, "takes/t$i.wav").writeBytes(bytes)
                val wav = PcmWav.parse(bytes)!!
                DubLevel("t$i", v, Loudness.integrated(wav), Loudness.peak(wav))
            }
            val gains = DubLevels.gains(levels, a)
            assertNull(gains["t0"], "the project voice stays")
            assertTrue((gains["t1"] ?: 0.0) > 5 && (gains["t2"] ?: 0.0) < -3, "B up, C down: $gains")
            fun cues(g: Map<String, Double>) = takes.indices.map { i -> DubCue("takes/t$i.wav", 200L + i * 1_700, 150, 1_500, gainDb = g["t$i"] ?: 0.0) }
            fun mix(name: String, g: Map<String, Double>): FloatArray {
                val plan = DubMixer.voicePlan(cues(g), 10_500, group = 4)
                var last: File? = null
                for (t in plan.tasks) {
                    val out = File(dir, "$name-${t.output.substringAfterLast('/')}")
                    RealFfmpeg.ok(listOf(ffmpeg) + t.args.map { arg -> if (arg == MediaTaskJob.PART) out.path else plan.windows.flatMap { it.stems }.firstOrNull { it.output == arg }
                        ?.let { File(dir, "$name-${it.output.substringAfterLast('/')}").path } ?: arg }, dir)
                    last = out
                }
                return RealFfmpeg.samples(ffmpeg, last!!, dir)
            }
            fun spread(s: FloatArray): Double {
                val each = takes.indices.map { i ->
                    val from = ((200L + i * 1_700 + 100) * 48).toInt(); val to = ((200L + i * 1_700 + 1_200) * 48).toInt()
                    Loudness.integrated(s.copyOfRange(from, to), 48_000)!!
                }
                return each.max() - each.min()
            }
            val before = spread(mix("plain", emptyMap()))
            assertTrue(before > 10, "the voices differ a lot before: $before LU")
            val even = mix("even", gains)
            val after = spread(even)
            assertTrue(after <= 2.0, "mixed voices within ±2 LU of each other: $after LU (gains $gains)")
            val peak = even.maxOf { abs(it) }
            assertTrue(peak < 0.99, "nothing clips: $peak")
        } finally {
            dir.deleteRecursively()
        }
    }
}
