package io.github.alalkipgen.autoflow.ai.watch

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.fake.FakeWatchProvider
import io.github.alalkipgen.autoflow.ai.files.FileState
import io.github.alalkipgen.autoflow.ai.files.RemoteFile
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatRules
import io.github.alalkipgen.autoflow.core.watch.BeatType
import io.github.alalkipgen.autoflow.core.watch.BeatWindow
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class BeatLedgerPassTest {
    private val video = RemoteFile("files/v1", "https://x/files/v1", "video/mp4", 9_000_000, FileState.ACTIVE)
    private val window = BeatWindow(2, 100_000, 155_000)

    private fun beat(n: Int, start: Double, end: Double, type: String = "VISUAL", visual: String = "လူတစ်ယောက် လမ်းလျှောက်သည်", dialogue: String = "", importance: Int = 3, cast: String = "") =
        """{"n":$n,"start":$start,"end":$end,"type":"$type","visualMy":"$visual","dialogue":"$dialogue","castIds":[$cast],"importance":$importance}"""

    private fun answer(vararg beats: String) = """{"beats":[${beats.joinToString(",")}]}"""

    @Test
    fun aWindowIsAskedAboutItsOwnPartAndItsBeatsComeBackInFilmTime() = runTest {
        val fake = FakeWatchProvider()
        val earlier = listOf(Beat("B007", 98_000, 104_000, BeatType.DIALOGUE, "တံခါးဖွင့်", "Open the door"))
        val r = assertIs<AiResult.Ok<BeatLedgerPass.Outcome>>(BeatLedgerPass(fake).run(video, window, 1.0, listOf(CastHint("C1", "the tall man")), earlier)).value
        val (ref, prompt) = fake.calls.single()
        assertEquals(WirePart.FileRef("video/mp4", "https://x/files/v1", 100_000, 155_000, 1.0), ref)
        assertTrue(prompt.startsWith(WatchLedgerPrompt.INSTRUCTIONS))
        assertTrue("This part: 100 s to 155 s of the film (1:40–2:35)." in prompt, prompt)
        assertTrue("C1: the tall man" in prompt && "98–104 s DIALOGUE: တံခါးဖွင့် — \"Open the door\"" in prompt, prompt)
        assertEquals(5, r.beats.size)
        assertEquals(listOf("B001", "B002", "B003", "B004", "B005"), r.beats.map { it.id })
        assertEquals(101_000L to 109_000L, r.beats.first().startMs to r.beats.first().endMs)
        assertEquals(listOf("C1"), r.beats[1].castIds)
        assertEquals(emptyMap(), r.unresolved)
        assertEquals(1, r.requests)
        assertEquals(5_000, r.usage?.promptTokens)
    }

    @Test
    fun repairsAskOnlyTheInvalidBeatsAndWhatStaysInvalidIsLeftOut() = runTest {
        val fake = FakeWatchProvider(listOf(
            answer(beat(1, 101.0, 108.0), beat(2, 150.0, 160.0, "DIALOGUE", dialogue = "Run!"), beat(3, 110.0, 140.0, "MIXED", dialogue = "No")),
            answer(beat(2, 148.0, 154.0, "DIALOGUE", dialogue = "Run!"), beat(3, 110.0, 135.0, "MIXED", dialogue = "No"), beat(1, 0.0, 0.5)),
            answer(beat(3, 110.0, 133.0, "MIXED", dialogue = "No")),
        ))
        val r = assertIs<AiResult.Ok<BeatLedgerPass.Outcome>>(BeatLedgerPass(fake).run(video, window, 1.0)).value
        assertEquals(3, r.requests)
        assertTrue("Answer again only beats 2, 3 (keep their n)" in fake.calls[1].second, fake.calls[1].second)
        assertTrue("beat 2: it is outside this part (150–160 s; the part is 100–155 s)" in fake.calls[1].second)
        assertTrue("Answer again only beats 3 (keep their n)" in fake.calls[2].second)
        assertEquals(listOf(101_000L, 148_000L), r.beats.map { it.startMs }, "a beat already valid is not replaced by a repair answer")
        assertEquals(mapOf(3 to "it is longer than 20 seconds (split it)"), r.unresolved)
    }

    @Test
    fun aRepairThatWouldPassTheBudgetIsNotSent() = runTest {
        // P13-6 (§6.10): before each repair the run is asked with what this window sent so far; false = no more requests.
        val fake = FakeWatchProvider(listOf(
            answer(beat(1, 101.0, 108.0), beat(2, 150.0, 160.0, "DIALOGUE", dialogue = "Run!")),
            answer(beat(2, 148.0, 154.0, "DIALOGUE", dialogue = "Run!")),
        ))
        val asked = mutableListOf<Pair<Int, Long?>>()
        val r = assertIs<AiResult.Ok<BeatLedgerPass.Outcome>>(BeatLedgerPass(fake).run(video, window, 1.0) { n, tokens -> asked += n to tokens; false }).value
        assertEquals(1, fake.calls.size, "the repair was not sent")
        assertEquals(1, r.requests)
        assertEquals(listOf(1 to r.usage?.let { (it.promptTokens ?: 0).toLong() + (it.outputTokens ?: 0) + (it.thoughtTokens ?: 0) }), asked)
        assertEquals(listOf(101_000L), r.beats.map { it.startMs }, "the valid beat stays")
        assertTrue(r.unresolved.getValue(2).endsWith("not asked again: the run's budget would be passed"), r.unresolved.toString())
    }

    @Test
    fun timesGivenFromTheWindowsStartAreMovedOnce() = runTest {
        val fake = FakeWatchProvider(listOf(answer(beat(1, 2.0, 9.0), beat(2, 20.0, 30.0), beat(3, 40.0, 52.0))))
        val r = assertIs<AiResult.Ok<BeatLedgerPass.Outcome>>(BeatLedgerPass(fake).run(video, window, 1.0)).value
        assertTrue(r.shifted)
        assertEquals(listOf(102_000L, 120_000L, 140_000L), r.beats.map { it.startMs })
    }

    @Test
    fun aWrongShapeIsAskedAgainWholeAndAFailedFirstRequestIsReturned() = runTest {
        val fake = FakeWatchProvider(listOf("""{"lines":[]}""", answer(beat(1, 101.0, 108.0), beat(2, 101.0, 107.0))))
        val r = assertIs<AiResult.Ok<BeatLedgerPass.Outcome>>(BeatLedgerPass(fake).run(video, window, 1.0)).value
        assertTrue("was not the asked JSON (no beats list)" in fake.calls[1].second)
        assertEquals(1, r.beats.size, "the same moment twice in one answer is kept once")
        val failing = object : WatchProvider {
            override suspend fun watch(video: WirePart.FileRef, prompt: String, schema: io.github.alalkipgen.autoflow.ai.JsonSchema, system: String?) =
                AiResult.RateLimited(30_000, "quota")
        }
        assertEquals(AiResult.RateLimited(30_000, "quota"), BeatLedgerPass(failing).run(video, window, 1.0))
    }

    @Test
    fun aWholeFilmIsWatchedWindowByWindowIntoOneLedger() = runTest {
        val fake = FakeWatchProvider()
        var ledger = emptyList<Beat>()
        for (w in BeatRules.windows(120_000)) {
            val r = assertIs<AiResult.Ok<BeatLedgerPass.Outcome>>(BeatLedgerPass(fake).run(video, w, 1.0, earlier = ledger)).value
            ledger = BeatRules.merge(ledger, r.beats)
        }
        assertEquals((1..ledger.size).map { BeatRules.id(it) }, ledger.map { it.id })
        assertTrue(ledger.zipWithNext().all { (a, b) -> !BeatRules.duplicate(a, b) })
        assertTrue(ledger.all { it.endMs <= 120_000 })
    }

    @Test
    fun theWatchEstimateCountsFramesSoundAnswerAndPrompt() {
        val windows = BeatRules.windows(600_000)
        val e = CostEstimate.watch(windows, 1.0, 66, 9_800_000, CostRates())
        val seconds = windows.sumOf { it.endMs - it.startMs } / 1000.0
        val mid = seconds * (66 + 32 + 12) + windows.size * (300 + CostEstimate.WATCH_RULES_TOKENS)
        assertEquals((mid * 0.8).roundToLong(), e.lowTokens)
        assertEquals((mid * 1.3).roundToLong(), e.highTokens)
        assertEquals(windows.size, e.requests)
        assertEquals(9_800_000, e.uploadBytes)
        assertEquals(0, CostEstimate.watch(emptyList(), 1.0, 66, 0).requests)
    }
}
