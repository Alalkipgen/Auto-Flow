package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.voice.nara.NaraLatin
import io.github.alalkipgen.autoflow.core.voice.nara.NaraLexicon
import io.github.alalkipgen.autoflow.core.voice.nara.NaraSynthesis
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class NaraMiniVoiceTest {
    @Test
    fun readsVoiceJson() {
        val meta = NaraMiniVoice.meta("""{"sample_rate":24000,"vocab":{"a":5,"ab":9,"က":7},"centers":[10,40],"styles":[[0.5,1.0],[2.0,3.0]]}""")
        assertEquals(mapOf('a'.code to 5L, 'က'.code to 7L), meta.vocab)
        assertEquals(listOf(10, 40), meta.centers)
        assertEquals(listOf(2.0f, 3.0f), meta.style(35).toList())
        assertFailsWith<IllegalArgumentException> { NaraMiniVoice.meta("""{"sample_rate":22050,"vocab":{},"centers":[1],"styles":[[1.0]]}""") }
        assertFailsWith<IllegalArgumentException> { NaraMiniVoice.meta("""{"vocab":{},"centers":[1,2],"styles":[[1.0]]}""") }
    }

    /**
     * The Kotlin voice against the reference Python run (ONNX Runtime, start pad capped at 8 frames) on the five
     * Voice Bench sentences: the same length to the sample and the same sound. The decoder adds noise of
     * its own (two Python runs of one passage correlate at about 0.996), so the bar is 0.99, not equality. Skipped unless AUTOFLOW_NARA_MINI (a
     * voice folder: encoder.onnx, decoder.onnx, voice.json) and AUTOFLOW_NARA_REF (nara-ref-<line>.f32, little-endian
     * float32) are set.
     */
    @Test
    fun matchesTheReference() = runBlocking {
        val dir = System.getenv("AUTOFLOW_NARA_MINI")?.let(::File)
        val ref = System.getenv("AUTOFLOW_NARA_REF")?.let(::File)
        if (dir?.isDirectory != true || ref?.isDirectory != true) { println("NaraMiniVoice reference skipped (set AUTOFLOW_NARA_MINI, AUTOFLOW_NARA_REF)"); return@runBlocking }
        val lines = File("../docs/perf/voice-bench/sentences.my.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        NaraMiniVoice.open(File(dir, "encoder.onnx"), File(dir, "decoder.onnx"), File(dir, "voice.json"), 2).use { voice ->
            lines.forEachIndexed { i, line ->
                val want = floats(File(ref, "nara-ref-${i + 1}.f32"))
                val t0 = System.nanoTime()
                val got = voice.speak(line)
                val ms = (System.nanoTime() - t0) / 1_000_000
                val r = correlation(got.samples, want)
                println("line ${i + 1}: ${got.samples.size} vs ${want.size} samples, r = ${"%.5f".format(r)}, ${got.words.size} words, $ms ms")
                assertEquals(NaraSynthesis.RATE, got.rate)
                assertEquals(want.size, got.samples.size, "line ${i + 1} length")
                assertTrue(r > 0.99, "line ${i + 1} correlation $r")
                assertTrue(got.words.isNotEmpty() && got.words.zipWithNext().all { (a, b) -> b.startMs >= a.startMs }, "line ${i + 1} word times")
                assertTrue(got.words.last().startMs + got.words.last().durationMs <= got.samples.size * 1000L / NaraSynthesis.RATE + 1)
            }
        }
    }

    /**
     * Every Nara Mini voice in AUTOFLOW_ON_DEVICE_MODELS (CI's on-device job: `nara-mini-<voice>.encoder.onnx`,
     * `.decoder.onnx`, `.voice.json` and `misaki-us-gold.json` in one folder) speaks the Voice Bench sentences and a line
     * with English words: sound of a plausible length, finite, with word times in order. Skipped when no voice is there.
     */
    @Test
    fun mirroredVoicesSpeak() = runBlocking {
        val dir = System.getenv("AUTOFLOW_ON_DEVICE_MODELS")?.let(::File)
        val voices = dir?.listFiles { f -> f.name.startsWith("nara-mini-") && f.name.endsWith(".encoder.onnx") }?.map { it.name.removeSuffix(".encoder.onnx") }?.sorted().orEmpty()
        if (voices.isEmpty()) { println("NaraMiniVoiceTest skipped (no nara-mini-<voice>.encoder.onnx in AUTOFLOW_ON_DEVICE_MODELS)"); return@runBlocking }
        val lexicon = File(dir, "misaki-us-gold.json").takeIf { it.isFile }?.let { NaraLexicon.parse(it.readText()) }.orEmpty()
        val lines = File("../docs/perf/voice-bench/sentences.my.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") } +
            "Google Maps နဲ့ YouTube ကို ဖွင့်ပါ။"
        for (id in voices) {
            NaraMiniVoice.open(File(dir, "$id.encoder.onnx"), File(dir, "$id.decoder.onnx"), File(dir, "$id.voice.json"), SherpaSpeech.defaultThreads(), NaraLatin(lexicon)).use { voice ->
                var audio = 0.0
                val t0 = System.nanoTime()
                lines.forEachIndexed { i, line ->
                    val got = voice.speak(line)
                    val sec = got.samples.size.toDouble() / got.rate
                    audio += sec
                    assertTrue(sec in 0.5..30.0, "$id line ${i + 1}: $sec s")
                    assertTrue(got.samples.all { it.isFinite() }, "$id line ${i + 1}: not finite")
                    assertTrue(got.words.isNotEmpty() && got.words.zipWithNext().all { (a, b) -> b.startMs >= a.startMs }, "$id line ${i + 1}: word times")
                }
                val wall = (System.nanoTime() - t0) / 1e9
                println("on-device voice $id: ${"%.1f".format(audio)} s of sound in ${"%.1f".format(wall)} s (real-time factor ${"%.3f".format(wall / audio)}), lexicon ${lexicon.size} words")
            }
        }
    }

    private fun floats(f: File): FloatArray {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(b.remaining()).also { b.get(it) }
    }

    private fun correlation(a: FloatArray, b: FloatArray): Double {
        val n = minOf(a.size, b.size)
        var ab = 0.0; var aa = 0.0; var bb = 0.0
        for (i in 0 until n) { ab += a[i] * b[i].toDouble(); aa += a[i] * a[i].toDouble(); bb += b[i] * b[i].toDouble() }
        return ab / sqrt(aa * bb)
    }
}
