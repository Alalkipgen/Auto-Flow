package io.github.alalkipgen.autoflow.ai.usage

import io.github.alalkipgen.autoflow.ai.usage.DubLengthEstimate.Input
import io.github.alalkipgen.autoflow.ai.usage.DubLengthEstimate.Voice
import io.github.alalkipgen.autoflow.core.recap.BudgetVerdict
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The whole-dub estimate grows in step with the length, from 10 minutes to 24 hours, and says what a long dub needs. */
class DubLengthEstimateTest {
    private val tenMin = 600_000L

    private fun near(expected: Double, actual: Long, what: String) =
        assertTrue(abs(actual - expected) <= maxOf(2.0, expected * 0.001), "$what: $actual, expected about $expected")

    @Test fun tenMinutesTwoHoursTenHoursAndADayAreLinear() {
        val all = Input(tenMin, voice = Voice.GEMINI, readBack = true, removeVoices = true, burned = true, phone = true, sourceBytes = 100_000_000)
        val base = DubLengthEstimate.of(all)
        assertEquals(DubLengthEstimate.Span(57, 81), base.lines, "57–81 lines a 10 minutes")
        for (k in listOf(12, 60, 144)) {
            val e = DubLengthEstimate.of(all.copy(durationMs = tenMin * k, sourceBytes = 100_000_000L * k))
            assertEquals(DubLengthEstimate.Span(57L * k, 81L * k), e.lines)
            near(base.cost.lowTokens * k.toDouble(), e.cost.lowTokens, "low tokens ×$k")
            near(base.cost.highTokens * k.toDouble(), e.cost.highTokens, "high tokens ×$k")
            near(base.times.total.high * k.toDouble(), e.times.total.high, "time ×$k")
            near((base.diskBytes - DubLengthEstimate.DISK_MARGIN_BYTES - DubLengthEstimate.REMOVAL_SCRATCH_BYTES) * k.toDouble(),
                e.diskBytes - DubLengthEstimate.DISK_MARGIN_BYTES - DubLengthEstimate.REMOVAL_SCRATCH_BYTES, "disk ×$k")
            assertTrue(e.cost.lowTokens in 1..e.cost.highTokens && e.cost.requests > 0 && e.usdHigh > e.usdLow, "no overflow at ×$k")
        }
        val day = DubLengthEstimate.of(all.copy(durationMs = tenMin * 144, sourceBytes = 14_400_000_000))
        assertTrue(day.cost.highTokens < 100_000_000, "a day of dub stays a plain number: ${day.cost.highTokens}")
        assertEquals(DubLengthEstimate.Span(0, 0), DubLengthEstimate.of(Input(-5)).lines, "no length, no lines")
    }

    @Test fun afterTranscribeTheRealLinesCountAndASecondCardOnlyPast25Percent() {
        val first = DubLengthEstimate.of(Input(tenMin * 12))
        val real = DubLengthEstimate.of(Input(tenMin * 12, lines = 900))
        assertEquals(DubLengthEstimate.Span(900, 900), real.lines)
        assertFalse(DubLengthEstimate.asksAgain(first, real), "900 lines are within the first card's range")
        val many = DubLengthEstimate.of(Input(tenMin * 12, lines = 2_400))
        assertTrue(DubLengthEstimate.asksAgain(first, many), "${many.cost.highTokens} vs ${first.cost.highTokens}")
    }

    @Test fun geminiVoicesArePacedByTheirRequestsAMinuteAndSuggestEdgeWhenLong() {
        val edge = DubLengthEstimate.of(Input(tenMin * 12, lines = 1_000))
        val gemini = DubLengthEstimate.of(Input(tenMin * 12, lines = 1_000, voice = Voice.GEMINI))
        assertEquals(DubLengthEstimate.Span(2_400, 2_400), edge.times.voice, "Edge: 2.4 s a line")
        assertEquals(DubLengthEstimate.Span(20_000, 20_000), gemini.times.voice, "3 a minute: 1,000 lines in 5.6 h")
        assertTrue(gemini.suggestEdge)
        assertFalse(edge.suggestEdge)
        assertTrue(gemini.cost.highTokens > edge.cost.highTokens && gemini.cost.requests == edge.cost.requests + 1_000)
        assertEquals(DubLengthEstimate.Span(4_000, 4_000), DubLengthEstimate.of(Input(tenMin * 12, lines = 1_000, voice = Voice.GEMINI,
            ttsRpm = 15)).times.voice, "a higher limit, a shorter wait")
    }

    @Test fun eachStageIsPricedOnItsOwnAndGeminiVoicesAtTheirModelsRate() {
        val tts = PriceRate(input = 0.5, output = 9.0)
        val input = Input(tenMin * 12, lines = 1_000, voice = Voice.GEMINI, readBack = true)
        val priced = DubLengthEstimate.of(input, voiceRate = tts)
        // A line: 40 characters + a 300-token prompt in, 4 s of speech at 32 tokens a second out; ×1.3 for the high end.
        assertEquals(1_000 * (340 * 0.5 + 128 * 9.0) / 1_000_000 * 1.3, priced.usd.voice.high, 1e-9)
        assertEquals(1_000 * (340 * 0.5 + 128 * 9.0) / 1_000_000 * 0.8, priced.usd.voice.low, 1e-9)
        val u = priced.usd
        assertEquals(u.transcribe.high + u.translate.high + u.voice.high + u.readBack.high, priced.usdHigh, 1e-12)
        assertEquals(u.transcribe.low + u.translate.low + u.voice.low + u.readBack.low, priced.usdLow, 1e-12)
        val blended = DubLengthEstimate.of(input)
        assertTrue(priced.usd.voice.high > blended.usd.voice.high * 2, "audio out is dearer than the bench's text rate")
        assertEquals(blended.usd.transcribe, priced.usd.transcribe, "the text stages keep the bench's rate")
        assertEquals(priced.cost, blended.cost, "tokens and the budget do not change with the price")
        val edge = DubLengthEstimate.of(input.copy(voice = Voice.EDGE), voiceRate = tts)
        assertEquals(DubLengthEstimate.Dollars(0.0, 0.0), edge.usd.voice, "Edge voices are free")
        assertEquals(DubLengthEstimate.Dollars(0.0, 0.0), DubLengthEstimate.of(input.copy(readBack = false)).usd.readBack)
    }

    @Test fun aPriceBelowZeroOrNotANumberIsNoPrice() {
        val p = ModelPrices(usdPerMillion = mapOf("a" to PriceRate(0.5, 9.0), "b" to PriceRate(-1.0, 9.0),
            "c" to PriceRate(0.5, Double.POSITIVE_INFINITY), "d" to PriceRate(Double.NaN, 1.0)))
        assertEquals(PriceRate(0.5, 9.0), p.rate("a"))
        assertEquals(listOf(null, null, null, null), listOf("b", "c", "d", "missing").map { p.rate(it) })
    }

    @Test fun theDiskCountsTheCopyTheWorkFilesAndTheOutputAgainstWhatIsFree() {
        val hour = 6 * tenMin
        val e = DubLengthEstimate.of(Input(hour, sourceBytes = 2_000_000_000, freeBytes = 6_000_000_000))
        assertEquals(2 * 2_000_000_000L + DubLengthEstimate.VOICE_BYTES_PER_HOUR + DubLengthEstimate.DUB_AUDIO_BYTES_PER_HOUR +
            DubLengthEstimate.DISK_MARGIN_BYTES, e.diskBytes)
        assertEquals(true, e.enoughDisk)
        val burned = DubLengthEstimate.of(Input(hour, sourceBytes = 2_000_000_000, freeBytes = 6_000_000_000, burned = true, removeVoices = true))
        assertEquals(e.diskBytes + 2_000_000_000L + DubLengthEstimate.REMOVAL_SCRATCH_BYTES + DubLengthEstimate.REMOVAL_BYTES_PER_HOUR, burned.diskBytes)
        assertEquals(false, burned.enoughDisk)
        assertEquals(null, DubLengthEstimate.of(Input(hour)).enoughDisk, "free space unknown")
    }

    @Test fun aPhoneRunSaysHowOftenTheAppMustBeOpenedAndTheBudgetLineTriggers() {
        val gemini = Input(tenMin * 60, voice = Voice.GEMINI, phone = true)
        val e = DubLengthEstimate.of(gemini)
        assertTrue(e.appOpens >= 4, "a 10-hour Gemini dub on a phone: ${e.times.total.high} s, ${e.appOpens} opens")
        assertEquals(0, DubLengthEstimate.of(gemini.copy(phone = false)).appOpens, "the computer has no background limit")
        assertEquals(0, DubLengthEstimate.of(Input(tenMin, phone = true)).appOpens)
        assertEquals(BudgetVerdict.SEND, DubLengthEstimate.of(Input(tenMin)).budget(RunBudget()))
        assertEquals(BudgetVerdict.CONFIRM, DubLengthEstimate.of(Input(tenMin * 12)).budget(RunBudget()), "2 hours pass the 300 k confirm line")
        assertEquals(BudgetVerdict.OVER, e.budget(RunBudget(limitTokens = 1_000_000)))
    }
}
