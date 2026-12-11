package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ai.usage.DubLengthEstimate
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.dubbing.DubBlock
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.BudgetVerdict
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.projects.StepClock
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlin.test.*

/**
 * The length card on the Video step (docs/specs/dubbing.md, Rules): a replaced video (or a project from before the
 * card) asks again, Continue saves the consent for that video and the steps open; the card's numbers, units and budget.
 */
class DubLengthAskTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/app/projects.json", StepClock()), current)
    private val dir = "/p/Dub.autoflow"
    private val film = SourceVideo("source/movie.mp4", 4_000_000_000, 7_200_000, 1920, 1080, 25.0)

    private fun open(video: SourceVideo, tool: DubbingTool = DubbingTool(), config: ToolsConfig = ToolsConfig()): DubScriptModel {
        val created = (store.create(dir, "Dub", Mode.DUBBING) as CoreResult.Ok).value
        val p = (store.save(dir, created.copy(dubbing = tool, subtitles = SubtitlesTool(video = video))) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        return DubScriptModel(session, fs, config, phone = false)
    }

    @Test fun aReplacedVideoAsksAgainAndContinueOpensTheSteps() {
        val before = film.copy(sizeBytes = 3_000_000_000)
        val m = open(film, DubRules.consent(DubbingTool(), before))
        assertEquals(DubBlock.TOO_LONG, m.gates(current.state.value, null).video, "the consent was for the old file")
        val ask = assertNotNull(m.lengthAsk())
        assertTrue(ask.copied, "the video is in the project already")
        assertEquals(10L, m.maxMinutes)
        assertTrue(m.agreeLength())
        assertEquals(DubRules.videoKey(film), current.state.value!!.project.dubbing?.lengthOk)
        assertNull(m.gates(current.state.value, null).video, "Video opens")
        assertNull(m.lengthAsk(), "asked once for this video")
    }

    @Test fun pastASetCeilingTheLockSaysItsMinutesAndThereIsNoCard() {
        val m = open(film, config = ToolsConfig().let { it.copy(dubbing = it.dubbing.copy(customMaxMs = 3_600_000)) })
        assertEquals(DubBlock.TOO_LONG, m.gates(current.state.value, null).video)
        assertNull(m.lengthAsk())
        assertFalse(m.agreeLength())
        assertEquals(60L, m.maxMinutes)
    }

    @Test fun theCardCountsTheCopyOnlyWhenItIsNotMadeYet() {
        val fresh = DubLengthAsk.of(7_200_000, 4_000_000_000, null, phone = true, quick = true, budget = RunBudget())
        val copied = fresh.copy(copied = true)
        assertEquals(fresh.needBytes - 4_000_000_000, copied.needBytes)
        assertTrue(fresh.enoughDisk, "unknown free space never refuses")
        val low = DubLengthAsk.of(7_200_000, 4_000_000_000, 5_000_000_000, phone = false, quick = false, budget = RunBudget())
        assertFalse(low.enoughDisk)
        assertFalse(low.canContinue)
        assertEquals(UiText.DUB_DISK_LOW, low.diskNotice().key)
        assertEquals("10.1", low.diskNotice().arguments["need"], "two copies of the film, the windows, the sound and the margin")
        assertEquals("5.0", low.diskNotice().arguments["free"])
    }

    @Test fun geminiVoicesArePricedAtTheVoiceModelsRateAndEdgeVoicesAreFree() {
        val rate = io.github.alalkipgen.autoflow.ai.usage.PriceRate(0.5, 9.0)
        val ask = DubLengthAsk.of(7_200_000, 0, null, phone = false, quick = false, budget = RunBudget(), voiceRate = rate)
        val blended = DubLengthAsk.of(7_200_000, 0, null, phone = false, quick = false, budget = RunBudget())
        assertEquals(0.0, ask.edge.usd.voice.high)
        assertTrue(ask.gemini.usd.voice.high > blended.gemini.usd.voice.high, "${ask.gemini.usd.voice} vs ${blended.gemini.usd.voice}")
        assertEquals(blended.edge.usdHigh, ask.edge.usdHigh, 1e-12, "the card's own line (Edge voices) is the same")
    }

    @Test fun theBudgetLineAndTheCapAreTheRunBudgets() {
        val ask = DubLengthAsk.of(36_000_000, 0, null, phone = false, quick = false, budget = RunBudget(confirmTokens = 300_000))
        assertEquals(BudgetVerdict.CONFIRM, ask.verdict, "ten hours pass the confirm line")
        assertTrue(ask.canContinue)
        val capped = ask.copy(budget = RunBudget(limitTokens = 100_000))
        assertEquals(BudgetVerdict.OVER, capped.verdict)
        assertFalse(capped.canContinue, "a dub past the cap a run cannot start")
    }

    @Test fun timesAreSaidInTheUnitOfTheirUpperEnd() {
        assertEquals(UiText.MINUTES to "4–6", DubLengthAsk.span(DubLengthEstimate.Span(240, 360)))
        assertEquals(UiText.DUB_HOURS to "2–3", DubLengthAsk.span(DubLengthEstimate.Span(4_000, 9_000)))
        assertEquals(UiText.DUB_DAYS to "3–4", DubLengthAsk.span(DubLengthEstimate.Span(200_000, 300_000)))
        assertEquals("0.1", DubLengthAsk.gb(1))
        assertEquals("1.5", DubLengthAsk.gb(1_450_000_000))
    }
}
