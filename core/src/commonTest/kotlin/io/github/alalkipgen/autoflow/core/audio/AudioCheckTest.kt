package io.github.alalkipgen.autoflow.core.audio

import io.github.alalkipgen.autoflow.core.config.AudioCheckConfig
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.audio.AudioFindingKind.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P11-2a (next-level §6.4): every AudioCheck rule (hit, miss, edge), the PCM scan and the cache. */
class AudioCheckTest {
    /** A clean 3 s take: 0.2 s lead, 0.3 s tail, a 0.5 s pause, −16 LUFS, 12 syllables in 2 s of speech. */
    private val clean = AudioMetrics(3.0, leadSec = 0.2, tailSec = 0.3, longestPauseSec = 0.5, silenceSec = 1.0, lufs = -16.0,
        truePeakDb = -3.0, lra = 4.0, syllables = 12, slotSec = 4.0)

    private fun kinds(m: AudioMetrics, median: Double? = -16.0) = AudioCheck.findings(m, medianLufs = median).map { it.kind }

    @Test fun aCleanTakeHasNoFindings() {
        assertEquals(emptyList(), AudioCheck.findings(clean, medianLufs = -16.0))
        assertEquals(6.0, clean.rate)
    }

    @Test fun loudnessIsComparedWithTheMedianTakeOrTheExportTarget() {
        assertEquals(listOf(QUIETER), kinds(clean.copy(lufs = -19.5)))
        assertEquals(AudioFinding(QUIETER, 3.5), AudioCheck.findings(clean.copy(lufs = -19.5), medianLufs = -16.0).single())
        assertEquals(listOf(LOUDER), kinds(clean.copy(lufs = -12.9)))
        assertEquals(emptyList(), kinds(clean.copy(lufs = -19.0)), "exactly 3 LU is still fine")
        assertEquals(emptyList(), kinds(clean.copy(lufs = -30.0), median = null), "no median: nothing to compare")
        val mix = AudioMetrics(60.0, leadSec = 5.0, lufs = -15.2, truePeakDb = -1.2)
        assertEquals(listOf(QUIETER), AudioCheck.findings(mix, subject = AudioSubject.MIX).map { it.kind }, "an export outside −14 ± 1")
        assertEquals(emptyList(), AudioCheck.findings(mix.copy(lufs = -14.8), subject = AudioSubject.MIX), "a mix gets no speech rules (the lead)")
        assertEquals(-16.0, AudioCheck.median(listOf(-30.0, -16.0, -15.0)))
        assertEquals(-15.5, AudioCheck.median(listOf(-16.0, -15.0)))
        assertNull(AudioCheck.median(emptyList()))
    }

    @Test fun peaksClippingPausesAndEdges() {
        assertEquals(listOf(PEAK), kinds(clean.copy(truePeakDb = -0.9)))
        assertEquals(emptyList(), kinds(clean.copy(truePeakDb = -1.0)))
        assertEquals(listOf(CLIPPING), kinds(clean.copy(clippedRuns = 1)))
        assertEquals(listOf(LONG_PAUSE), kinds(clean.copy(longestPauseSec = 1.3)))
        assertEquals(emptyList(), kinds(clean.copy(longestPauseSec = 1.2)))
        assertEquals(listOf(LEAD), kinds(clean.copy(leadSec = 0.7)))
        assertEquals(listOf(TAIL), kinds(clean.copy(tailSec = 1.1)))
    }

    @Test fun cutOffRateAndFit() {
        assertEquals(listOf(CUT_OFF), kinds(clean.copy(tailSec = 0.0, endsInSignal = true)), "signal in the last frame, no tail")
        assertEquals(emptyList(), kinds(clean.copy(tailSec = 0.1, endsInSignal = true)), "a tail of 0.1 s is a normal ending")
        assertEquals(listOf(FAST), kinds(clean.copy(syllables = 16)))
        assertEquals(listOf(CUT_OFF, FAST), kinds(clean.copy(syllables = 20)), "10 syllables / s: words are probably missing")
        assertEquals(listOf(SLOW), kinds(clean.copy(syllables = 3)))
        assertEquals(emptyList(), kinds(clean.copy(syllables = null)), "no text: no rate rules")
        assertEquals(AudioFinding(NO_FIT, 0.4), AudioCheck.findings(clean.copy(slotSec = 3.0), medianLufs = -16.0).single(), "take + 0.4 s tail vs slot")
        assertEquals(emptyList(), kinds(clean.copy(slotSec = 3.4)))
    }

    @Test fun thresholdsComeFromTheConfig() {
        val strict = AudioCheckConfig(maxPauseSec = 0.4, maxRate = 5.5)
        assertEquals(listOf(LONG_PAUSE, FAST), AudioCheck.findings(clean, strict, medianLufs = -16.0).map { it.kind })
    }

    @Test fun syllablesCountBurmeseSyllablesLatinWordsAndNumbers() {
        assertEquals(2, AudioCheck.syllables("ကျောင်းသား"))
        assertEquals(4, AudioCheck.syllables("ကျောင်း Wi-Fi 20"), "ကျောင်း · Wi · Fi · 20")
        assertEquals(0, AudioCheck.syllables(" ။ "))
    }

    @Test fun pcmRunsAcrossChunksCountOnceAndTheLastFrameIsRead() {
        fun pcm(vararg samples: Int) = ByteArray(samples.size * 2) { i -> val s = samples[i / 2]; (if (i % 2 == 0) s and 0xFF else (s shr 8) and 0xFF).toByte() }
        val s = PcmScanner(sampleRate = 1_000, frameMs = 2)
        val bytes = pcm(0, 32767, 32767, 32767, 32767, 0, -32768, -32768, 100, -32768, -32768, -32768, 0, 0)
        s.feed(bytes, 0, 7) // a split inside a sample and inside a run
        s.feed(bytes, 7, bytes.size)
        assertEquals(2, s.clippedRuns, "4 × +full, then only 2 × −full (too short), then 3 × −full")
        assertEquals(14, s.samples)
        assertFalse(s.endsInSignal(), "the last 2 ms are silent")
        s.feed(pcm(16000, 16000))
        assertTrue(s.endsInSignal())
        assertEquals(0.016, s.durationSec, 1e-9)
        assertFalse(PcmScanner().endsInSignal(), "no samples")
        val square = PcmScanner(sampleRate = 1_000, frameMs = 2)
        square.feed(pcm(32767, 32767, 32767, -32768, -32768, -32768, 32767, 32767, 32767))
        assertEquals(3, square.clippedRuns, "a full-scale square wave: each flat top or bottom is its own run")
    }

    @Test fun resultsAreCachedByHashAndNeverLeaveTheFolder() {
        val fs = InMemoryFileSystem()
        val cache = AudioCheckCache(fs, "/p/Film.autoflow")
        val r = AudioCheckResult("ab12", clean, AudioCheck.findings(clean))
        assertNull(cache.get("ab12"))
        cache.put(r)
        assertEquals(r, cache.get("ab12"))
        assertTrue(fs.exists("/p/Film.autoflow/.cache/audio-check/ab12.json"))
        cache.put(r.copy(hash = "../x"))
        assertNull(cache.get("../x"))
        fs.writeDurably("/p/Film.autoflow/.cache/audio-check/cd34.json", "{ broken".encodeToByteArray())
        assertNull(cache.get("cd34"), "an unreadable file is measured again")
    }
}
