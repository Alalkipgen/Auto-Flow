package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.fake.FakeWatchProvider
import io.github.alalkipgen.autoflow.ai.files.FileState
import io.github.alalkipgen.autoflow.ai.files.RemoteFile
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.watch.BeatLedgerPass
import io.github.alalkipgen.autoflow.ai.watch.BeatLedgerPass.Call
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatRules
import io.github.alalkipgen.autoflow.core.watch.BeatType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** The watch bench's scoring and report, offline. */
class WatchBenchTest {
    private val ledger = listOf(
        Beat("B001", 10_000, 18_000, BeatType.DIALOGUE, "နှစ်ယောက် စကားပြော", "You're late, Thom."),
        Beat("B002", 20_000, 26_000, BeatType.VISUAL, "စက်ရုပ် ပေါ်လာ"),
    )
    private val cues = listOf(SrtCue(11_000, 13_000, "You're late"), SrtCue(21_000, 23_000, "Run!"))
    private val prices = WatchBench.Prices(usdPerMillion = mapOf("gemini-x" to WatchBench.Rate(0.5, 2.0)))

    private fun arm(name: String, fps: Double, vararg windows: WatchBench.WindowRun) = WatchBench.Arm(name, fps, 900_000, 850_000, 4_000, 2_000, 1,
        windows.toList(), CostEstimate(5_000, 9_000, 1, 900_000, 20), WatchBench.score(ledger, cues), ledger)

    @Test
    fun theLedgerIsComparedWithTheSubtitlesAlone() {
        val s = WatchBench.score(ledger, cues)
        assertEquals(1, s.covered, "the second cue lies in a VISUAL beat")
        assertEquals(2.0 / 3, s.wordRecall, 1e-9)
        assertEquals(1, s.visual)
        assertEquals(50_000, WatchBench.per10Min(10_000, 120_000))
    }

    @Test
    fun noAudioEntryKeepsTheMeasuredSplitAsReported() {
        // With no AUDIO entry the old split took a computed sound out of the text prompt, so "text prompt" showed 0.
        val first = Usage("gemini-x", promptTokens = 5_140, outputTokens = 600, promptByModality = mapOf("TEXT" to 470, "VIDEO" to 4_670))
        val s = WatchBench.split(listOf(Call(0, first)), 55.0, 1.0, 66, 32)
        assertEquals(WatchBench.Split(4_670, 0, 470, 600, 0, measured = true, soundNotItemized = true), s)
        assertEquals(5_740L, s.total, "the parts still add up to every token sent")
    }

    @Test
    fun theTokensAreSplitByWhatTheyPaidFor() {
        val first = Usage("gemini-x", promptTokens = 5_600, outputTokens = 700, thoughtTokens = 300, promptByModality = mapOf("TEXT" to 600, "VIDEO" to 3_500, "AUDIO" to 1_500))
        val calls = listOf(Call(0, first), Call(1, Usage("gemini-x", promptTokens = 800, outputTokens = 100)),
            Call(2, Usage("gemini-x", promptTokens = 5_000, outputTokens = 500, thoughtTokens = 50)))
        val s = WatchBench.split(calls, 55.0, 1.0, 66, 32)
        assertEquals(WatchBench.Split(3_500, 1_500, 600, 700, 300, 6_450, measured = true), s, "every repair resends the video")
        assertEquals(calls.sumOf { WatchBench.tokens(it.usage) }, s.total, "the parts add up to every token sent")
        val computed = WatchBench.split(listOf(Call(0, first.copy(promptByModality = null))), 55.0, 0.5, 66, 32)
        assertEquals(WatchBench.Split(1_815, 1_760, 2_025, 700, 300), computed, "no details: frames = s × fps × 66, sound = s × 32")
        assertEquals((5_600 * 0.5 + 1_000 * 2.0) / 1_000_000, prices.usd(first)!!, 1e-12)
        assertNull(prices.usd(first.copy(model = "unknown")), "a model without a rate is not priced")
    }

    @Test
    fun theConfigHasARateForEveryWatchModel() {
        val json = File("../config/models.json").readText()
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(json)).value
        val p = WatchBench.Prices.parse(json)
        assertEquals(emptyList(), config.text.candidates - p.usdPerMillion.keys)
        assertTrue(p.asOf.isNotEmpty() && p.source.startsWith("https://"))
        assertEquals(emptyList(), config.tts.candidates.map { it.id }.filter { config.prices.rate(it) == null }, "every Gemini voice model has a rate")
        assertEquals(config.prices.rate(config.tts.candidates.first().id), config.voiceRate)
        assertTrue(config.voiceRate!!.output > config.prices.rate(config.text.candidates.first())!!.output, "audio out costs more than text out")
    }

    @Test
    fun theReportStatesTheGatesPerArmAndEveryWindow() {
        val a = WatchBench.WindowRun(0, 0, 55_000, 2, 1, 2, 5_500, 700, 300, "gemini-x", 9_000, false,
            WatchBench.Split(3_630, 1_260, 110, 600, 250, 650), codeFixes = 1, videoRepairs = 1, thinking = "minimal", usd = 0.004)
        val b = WatchBench.WindowRun(0, 0, 55_000, 2, 0, 1, 3_000, 600, 200, "gemini-y", 7_000, false,
            WatchBench.Split(1_815, 1_000, 185, 600, 200), thinking = "low", usd = null)
        val md = WatchBench.markdown(WatchBench.Run("2026-12-01", "Test film", 55_000, listOf(arm("A", 1.0, a), arm("B", 0.5, b)), listOf("a note"),
            round = "watch repairs", setup = "Repairs: in code first"))
        assertTrue(md.startsWith("# Watch bench (watch repairs) — 2026-12-01"), md)
        assertTrue("media resolution LOW; Arm A proxy 1 fps, Arm B proxy 0.5 fps. Repairs: in code first." in md, md)
        assertTrue("| Tokens per 10-min part (prompt + output + thinking), Arm A, 1 fps | ≤ 60 000 | 70 909 (prompt only 60 000) | FAIL |" in md, md)
        assertTrue("| Tokens per 10-min part (prompt + output + thinking), Arm B, 0.5 fps | ≤ 60 000 | 41 454 (prompt only 32 727) | PASS |" in md, md)
        assertTrue("| The estimate range holds, Arm B, 0.5 fps | 5 000–9 000 | 3 800 | FAIL |" in md, md)
        assertTrue("| – frames | 39 600 | 19 800 |" in md && "| – repairs (with the video) | 7 090 | 0 |" in md, md)
        assertTrue("| USD per 10 min (paid tier) | \$0.0436 | – |" in md, md)
        assertTrue("| Beats fixed in code · repairs sent | 1 · 1 | 0 · 0 |" in md, md)
        assertTrue("## Watch gate" in md && "| Tokens per 10 min ≤ 60 000 | 70 909 FAIL | 41 454 PASS |" in md, md)
        assertTrue("| A | gemini-x | 1 | 70 909 | 2.0 | 1 |" in md, "the models differ: metrics per model\n$md")
        assertTrue("| 1 | 0:00–0:55 | 2 | 1 | 2 | 1 | 1 | 5 500 | 700 | 300 | gemini-x | minimal | 9 |" in md, md)
        assertTrue("| B002 | 0:20–0:26 | VISUAL | 3 | စက်ရုပ် ပေါ်လာ |  |" in md, md)
        assertTrue("- a note" in md)
    }

    @Test
    fun aFakeTwoArmRunIsReportedWindowByWindow() = runTest {
        val video = RemoteFile("files/v1", "https://x/files/v1", "video/mp4", 9_000_000, FileState.ACTIVE)
        val pass = BeatLedgerPass(FakeWatchProvider())
        val arms = listOf("A" to 1.0, "B" to 0.5).map { (name, fps) ->
            var kept = emptyList<Beat>()
            val runs = BeatRules.windows(120_000).map { w ->
                val o = assertIs<AiResult.Ok<BeatLedgerPass.Outcome>>(pass.run(video, w, fps, earlier = kept)).value
                kept = BeatRules.merge(kept, o.beats)
                WatchBench.window(w, o, 1_000, fps, 66, 32, WatchBench.Prices(usdPerMillion = mapOf("fake-watch" to WatchBench.Rate(1.0, 1.0))))
            }
            WatchBench.Arm(name, fps, 0, 0, 0, 0, 0, runs, CostEstimate(0, 1, runs.size, 0, 0), null, kept)
        }
        val b = arms[1].windows.first()
        assertEquals(WatchBench.Split(1_815, 1_760, 1_425, 600, 0), b.split, "the fake reports no details: computed at 0.5 fps")
        assertEquals(5_600 / 1_000_000.0, b.usd!!, 1e-12)
        val md = WatchBench.markdown(WatchBench.Run("2026-12-01", "Fake", 120_000, arms, emptyList(), round = "watch levers", baseline = arms[0].ledger))
        assertTrue("| Requests | ${arms[0].windows.size} | ${arms[1].windows.size} |" in md, md)
        val n = arms[0].ledger.size
        assertTrue("| F — baseline beats an Arm A beat matches (noise floor) | 100 % ($n / $n) |" in md && "### Arm A beats no Arm B beat matches (0)" in md, md)
        assertTrue("## Arm B, 0.5 fps" in md && "By model" !in md, md)
    }

    @Test
    fun gWatchJudgesOneArmByTheCoverageBarsAndTheTokenGate() {
        // Watch gate criteria (docs/perf/watch-bench.md): the watch levers' arm B numbers — cost and VISUAL fail, the rest pass.
        val w = WatchBench.WindowRun(0, 0, 600_000, 57, 1, 12, 58_000, 5_500, 0, "gemini-x", 9_000, false)
        val b = WatchBench.Arm("B", 0.5, 0, 0, 0, 0, 1, listOf(w), CostEstimate(0, 1, 1, 0, 0), WatchBench.SubtitleScore(76, 57, 0.88, 24, 57), emptyList())
        assertEquals(listOf(
            "Tokens per 10 min ≤ 60 000: 63 500" to false,
            "Cue coverage ≥ 70 %: 75 %" to true,
            "Word coverage ≥ 83 %: 88 %" to true,
            "VISUAL beats ≥ 28: 24" to false,
            "Gaps ≤ 1 per 10 min: 1.0" to true,
        ), WatchBench.gWatch(b))
        assertNull(WatchBench.gWatch(WatchBench.Arm("A", 1.0, 0, 0, 0, 0, 1, listOf(w), CostEstimate(0, 1, 1, 0, 0), null, emptyList())), "no subtitles, no verdict")
    }
}
