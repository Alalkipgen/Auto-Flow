package io.github.alalkipgen.autoflow.core.audio

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.subtitles.MediaChunks
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** P11-9 (next-level §7, D-156): the adaptive floor on synthetic quiet speech, speech over a music bed and noise. */
class AdaptiveSilenceTest {
    private val rate = 8_000
    private val c = ToolsConfig.Silence(mode = ToolsConfig.Silence.ADAPTIVE)

    /** A stand-in for speech: a 440 Hz tone at [db] dBFS RMS that swells, so it is not one steady level. */
    private data class Part(val sec: Double, val speechDb: Double?)

    private fun amp(db: Double) = 10.0.pow(db / 20) * kotlin.math.sqrt(2.0)

    /** [parts] in order over a [bedDb] 220 Hz music bed and [noiseDb] white noise (null = none) → s16le PCM. */
    private fun pcm(parts: List<Part>, bedDb: Double? = null, noiseDb: Double? = null, seed: Int = 7): ByteArray {
        val random = Random(seed)
        val total = parts.sumOf { (it.sec * rate).roundToInt() }
        val out = ByteArray(total * 2)
        var i = 0
        for (p in parts) {
            val n = (p.sec * rate).roundToInt()
            for (k in 0 until n) {
                val t = i.toDouble() / rate
                var v = 0.0
                p.speechDb?.let { v += amp(it) * (0.85 + 0.15 * sin(2 * PI * 3 * t)) * sin(2 * PI * 440 * t) }
                bedDb?.let { v += amp(it) * sin(2 * PI * 220 * t) }
                noiseDb?.let { v += 10.0.pow(it / 20) * kotlin.math.sqrt(3.0) * (random.nextDouble() * 2 - 1) }
                val s = (v * 32767).roundToInt().coerceIn(-32768, 32767)
                out[2 * i] = s.toByte(); out[2 * i + 1] = (s shr 8).toByte()
                i++
            }
        }
        return out
    }

    private fun levels(bytes: ByteArray): FloatArray = LevelMeter(rate, c.frameMs).apply {
        var at = 0
        while (at < bytes.size) { val to = minOf(bytes.size, at + 999); feed(bytes, at, to); at = to } // odd chunks on purpose
    }.levels()

    /** Where the silent parts are, ms. */
    private fun gaps(parts: List<Part>): List<Pair<Long, Long>> {
        var t = 0L
        return parts.mapNotNull { p -> val start = t; t += (p.sec * 1000).roundToInt(); if (p.speechDb == null) start to t else null }
    }

    private fun assertPausesAreTheGaps(found: List<AdaptiveSilence.Span>, parts: List<Part>, why: String) {
        val expected = gaps(parts).filter { it.second - it.first >= c.minPauseMs }
        assertEquals(expected.size, found.size, "$why: $found vs $expected")
        found.zip(expected).forEach { (f, e) ->
            assertTrue(abs(f.startMs - e.first) <= 2L * c.frameMs && abs(f.endMs - e.second) <= 2L * c.frameMs, "$why: $f vs $e")
        }
    }

    private val talk = listOf(Part(0.8, null), Part(2.0, 0.0), Part(1.0, null), Part(1.5, 0.0), Part(0.5, null), Part(2.5, 0.0),
        Part(1.2, null), Part(1.8, 0.0), Part(0.9, null))

    private fun talkAt(db: Double) = talk.map { if (it.speechDb != null) it.copy(speechDb = db) else it }

    @Test fun meterGivesTheRmsOfEveryFrame() {
        val m = LevelMeter(rate, 50)
        m.feed(pcm(listOf(Part(0.1, -20.0))) + ByteArray(800 * 2) + ByteArray(150 * 2))
        val l = m.levels()
        assertEquals(4, l.size, "a frame at least half full counts, a smaller rest does not")
        assertTrue(abs(l[0] - -20.0) < 2.0 && abs(l[1] - -20.0) < 2.0, l.toList().toString())
        assertEquals(LevelMeter.SILENT_DB, l[2]); assertEquals(LevelMeter.SILENT_DB, l[3])
        assertEquals(0, LevelMeter(rate).levels().size)
    }

    @Test fun quietSpeechKeepsItsQuietPartsAndFindsTheGaps() {
        val soft = Part(0.7, -35.5) // a softer phrase, no gap before or after it
        val parts = listOf(Part(0.8, null), Part(1.2, -31.0), soft, Part(1.0, -31.0), Part(1.0, null), Part(1.5, -32.0), Part(0.5, null),
            Part(2.0, -31.0), Part(1.2, null), Part(1.8, -31.0), Part(0.9, null))
        val l = levels(pcm(parts, noiseDb = -70.0))
        val found = AdaptiveSilence.find(l, c.frameMs, c)!!
        assertEquals(c.floorMinDb, found.floorDb, "a quiet room clamps the floor at −37 dB")
        assertPausesAreTheGaps(found.pauses, parts, "quiet speech")
        // The transcription's fixed −35 dB / 0.4 s hears the soft phrase as a pause: a cut there would split speech.
        val gaps = gaps(parts)
        val fixed = AdaptiveSilence.pauses(l, c.frameMs, -35.0, 400)
        assertTrue(fixed.any { p -> gaps.none { p.startMs >= it.first - 100 && p.endMs <= it.second + 100 } }, fixed.toString())
    }

    @Test fun speechOverAMusicBedFindsTheGapsTheFixedFloorCannot() {
        val parts = talkAt(-12.0)
        val l = levels(pcm(parts, bedDb = -30.0, noiseDb = -60.0))
        val found = AdaptiveSilence.find(l, c.frameMs, c)!!
        assertTrue(found.floorDb > -30.0 && found.floorDb <= c.floorMaxDb, "the floor sits just above the bed: ${found.floorDb}")
        assertPausesAreTheGaps(found.pauses, parts, "music bed")
        assertEquals(emptyList(), AdaptiveSilence.pauses(l, c.frameMs, -40.0, c.minPauseMs), "−40 dB hears the bed as speech")
    }

    @Test fun noiseAloneIsNeverSpeechAndLoudNoiseHasNoFalsePauses() {
        val parts = talkAt(-18.0)
        val found = AdaptiveSilence.find(levels(pcm(parts, noiseDb = -45.0)), c.frameMs, c)!!
        assertEquals(c.floorMinDb, found.floorDb)
        assertPausesAreTheGaps(found.pauses, parts, "speech in noise")
        val loud = AdaptiveSilence.find(levels(pcm(listOf(Part(8.0, null)), noiseDb = -20.0)), c.frameMs, c)!!
        assertEquals(c.floorMaxDb, loud.floorDb, "a loud room clamps the floor at −27 dB")
        assertEquals(emptyList(), loud.pauses)
    }

    @Test fun shortGapsAreNoPausesAndShortSoundsAreNoSpeech() {
        val parts = listOf(Part(1.0, -10.0), Part(0.8, null), Part(0.15, -10.0), Part(0.8, null), Part(1.0, -10.0), Part(0.5, null),
            Part(0.6, -10.0), Part(0.7, null), Part(1.0, -10.0))
        val found = AdaptiveSilence.find(levels(pcm(parts, noiseDb = -70.0)), c.frameMs, c)!!
        fun near(s: AdaptiveSilence.Span, a: Long, b: Long) = abs(s.startMs - a) <= 100 && abs(s.endMs - b) <= 100
        assertEquals(3, found.pauses.size, found.toString())
        assertTrue(near(found.pauses[0], 1_000, 1_800) && near(found.pauses[1], 1_950, 2_750) && near(found.pauses[2], 4_850, 5_550),
            "the click keeps two measured pauses; 0.5 s is no pause, 0.7 s is: $found")
        assertEquals(3, found.speech.size, found.toString())
        assertTrue(near(found.speech[0], 0, 1_000) && near(found.speech[1], 2_750, 4_850) && near(found.speech[2], 5_550, 6_550),
            "a 0.15 s click is no speech; speech goes on over a 0.5 s gap: $found")
        assertEquals(null, AdaptiveSilence.find(FloatArray(0), 50, c))
    }

    @Test fun everyChunkCutLiesInsideMeasuredSilence() {
        val random = Random(11)
        val parts = buildList {
            repeat(30) { add(Part(0.6 + random.nextDouble() * 1.8, -14.0 - random.nextDouble() * 12)); add(Part(0.8 + random.nextDouble() * 0.7, null)) }
        }
        val bytes = pcm(parts, bedDb = -31.0, noiseDb = -55.0)
        val found = AdaptiveSilence.find(levels(bytes), c.frameMs, c)!!
        val durationMs = bytes.size / 2 * 1000L / rate
        val chunks = MediaChunks.plan(durationMs, found.pauses.map { MediaChunks.Pause(it.startMs, it.endMs) }, 6_000, 4_000, 500)
        assertTrue(chunks.size > 10)
        val gaps = gaps(parts)
        chunks.zipWithNext().forEach { (a, b) ->
            assertEquals(a.endMs, b.startMs, "a pause cut, never a hard cut with overlap")
            assertTrue(gaps.any { b.startMs in it.first..it.second }, "cut at ${b.startMs} ms lies inside a gap")
        }
    }
}
