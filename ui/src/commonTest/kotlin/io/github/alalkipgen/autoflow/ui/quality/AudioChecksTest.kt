package io.github.alalkipgen.autoflow.ui.quality

import io.github.alalkipgen.autoflow.core.audio.*
import io.github.alalkipgen.autoflow.core.audio.AudioFindingKind.*
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What the pill shows is worked out from the cached measurement, the speech text, the fit and the median take. */
class AudioChecksTest {
    private val clean = AudioMetrics(2.0, leadSec = .1, tailSec = .2, longestPauseSec = .3, silenceSec = .6, lufs = -16.0, truePeakDb = -2.0)
    private val fs = InMemoryFileSystem()
    private val checks = AudioChecks(fs, null, scope = CoroutineScope(Dispatchers.Unconfined))

    @Test fun theSpeechTextGivesTheRateAndTheFitCheckGivesNoFit() {
        assertEquals(emptyList(), checks.findings(clean, "ကျောင်းသားတွေ စာဖတ်နေကြတယ်"), "8 syllables in 1.4 s")
        assertEquals(listOf(SLOW), checks.findings(clean, "ကျောင်းသား").map { it.kind }, "2 syllables in 1.4 s")
        assertEquals(listOf(FAST, CUT_OFF).sorted(), checks.findings(clean, "က".repeat(14)).map { it.kind }.sorted(), "14 syllables in 1.4 s of speech = 10 / s")
        assertEquals(listOf(AudioFinding(NO_FIT, 0.7)), checks.findings(clean, overSec = 0.66))
        assertEquals(emptyList(), checks.findings(clean, overSec = 0.0))
        assertEquals(listOf(QUIETER), checks.findings(clean, medianLufs = -12.0).map { it.kind })
    }

    @Test fun aMixIsComparedWithItsTargetAndGetsNoSpeechRules() {
        val loud = clean.copy(lufs = -12.0, longestPauseSec = 4.0, leadSec = 2.0)
        assertEquals(listOf(LOUDER), checks.findings(loud, "က".repeat(30), overSec = 2.0, mix = true).map { it.kind })
        assertEquals(emptyList(), checks.findings(loud, mix = true, targetLufs = -12.5))
        assertEquals("Louder than the export target", AudioChecks.text(AudioFinding(LOUDER, 2.0), UiLanguage.ENGLISH, mix = true))
        assertEquals("ကြားမှာ ရပ်တာ ကြာတယ် (1.6 စက္ကန့်)", AudioChecks.text(AudioFinding(LONG_PAUSE, 1.6), UiLanguage.BURMESE))
    }

    @Test fun theMedianTakeIsMadeOfMeasuredTakesOnlyNotExports() {
        val cache = AudioCheckCache(fs, "/P")
        listOf("au_a" to -16.0, "au_b" to -18.0, "au_c" to -20.0, "${AudioChecks.MIX}e" to -5.0).forEach { (h, l) ->
            cache.put(AudioCheckResult(h, clean.copy(lufs = l), emptyList()))
            checks.request("/P", h, "/P/artifacts/$h.wav")
        }
        assertEquals(-18.0, checks.medianLufs("/P"))
        assertEquals(-17.0, checks.medianLufs("/P", listOf("au_a", "au_b", "au_missing")))
        assertNull(checks.medianLufs("/Other"))
    }

    /** A file not measured yet (no ffmpeg yet, not written yet) is measured on a later pass, not never again. */
    @Test fun aFileNotMeasuredYetIsAskedAgainOnALaterPass() = runTest {
        val later = AudioChecks(fs, null, scope = this)
        val key = AudioChecks.Key("/P", "au_x")
        later.request("/P", "au_x", "/P/artifacts/au_x.wav")
        advanceTimeBy(1_000)
        AudioCheckCache(fs, "/P").put(AudioCheckResult("au_x", clean, emptyList()))
        later.request("/P", "au_x", "/P/artifacts/au_x.wav")
        advanceTimeBy(1_000)
        assertNull(later.measured.value[key], "not asked again right away")
        advanceUntilIdle()
        later.request("/P", "au_x", "/P/artifacts/au_x.wav")
        advanceUntilIdle()
        assertEquals(clean, later.measured.value[key])
    }
}
