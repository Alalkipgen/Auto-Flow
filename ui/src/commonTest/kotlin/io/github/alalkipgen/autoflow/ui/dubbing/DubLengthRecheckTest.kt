package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.projects.StepClock
import kotlin.test.*

/**
 * The length card after Transcribe (docs/specs/dubbing.md, Rules): Approve of an agreed long dub asks again only when
 * the real lines make it more than 25 % dearer than the card the owner agreed to; Continue saves the line count, so a
 * few more lines later do not ask again; a short video never asks, and an Edge voice counts only the text.
 */
class DubLengthRecheckTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/app/projects.json", StepClock()), current)
    private val dir = "/p/Dub.autoflow"
    private val film = SourceVideo("source/movie.mp4", 4_000_000_000, 7_200_000, 1920, 1080, 25.0)

    private fun doc(lines: Int) = SubtitleDoc(source = "srt", nextId = lines + 1, cues = (1..lines).map {
        SubtitleCue("c$it", it * 4_000L, it * 4_000L + 2_000, "Line.", textMy = "သွားမယ်")
    })

    private fun open(lines: Int, video: SourceVideo = film, tool: DubbingTool = DubRules.consent(DubbingTool(), video)): DubScriptModel {
        val base = current.state.value?.project ?: (store.create(dir, "Dub", Mode.DUBBING) as CoreResult.Ok).value.copy(dubbing = tool)
        val st = (ArtifactStore(fs, dir).put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc(lines)).encodeToByteArray(),
            ArtifactKind.SUBTITLES, "json") as CoreResult.Ok).value.id
        val p = (store.save(dir, base.copy(subtitles = SubtitlesTool(video = video, current = st))) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        return DubScriptModel(session, fs, phone = false, budget = { RunBudget(confirmTokens = Long.MAX_VALUE) }).also { it.open() }
    }

    @Test fun linesWithinTheFirstEstimateApproveAtOnce() {
        val m = open(800)
        assertNull(m.linesAsk())
        assertTrue(m.approve())
    }

    @Test fun manyMoreLinesAskAgainAndContinueSavesTheCount() {
        val m = open(1_600)
        val ask = assertNotNull(m.linesAsk(), "1 600 lines in 2 h is far past the 57–81 per 10 min the first card said")
        assertEquals(1_600L, ask.edge.lines.high)
        assertFalse(m.approve(), "Approve waits for the card")
        assertEquals(UiText.DUB_LENGTH_AGAIN, m.state.value.notice?.key)
        assertNull(current.state.value!!.project.dubbing!!.scriptApproved)

        assertTrue(m.agreeLines())
        assertEquals(1_600, current.state.value!!.project.dubbing!!.lengthLines)
        assertNull(m.linesAsk(), "asked once for these lines")
        assertTrue(m.approve())

        // A few more lines later: still within 25 % of what was agreed.
        val more = open(1_700)
        assertNull(more.linesAsk())
    }

    @Test fun aReplacedVideoCountsByLengthAgain() {
        val tool = DubRules.consent(DubbingTool(), film).copy(lengthLines = 1_600)
        assertNull(DubRules.consent(tool, film.copy(sizeBytes = 1)).lengthLines, "a new consent starts from the length")
    }

    @Test fun aShortVideoNeverAsks() {
        assertNull(open(400, film.copy(durationMs = 540_000), DubbingTool()).linesAsk(), "under 10 minutes there is no card")
    }

    @Test fun anEdgeVoiceCountsOnlyTheTextAndStaysWithinTheFirstCard() {
        val edge = DubRules.consent(DubbingTool(), film).copy(lock = VoiceLock("edge", "edge-tts", "my-MM-NilarNeural", "my"))
        assertNull(open(1_600, film, edge).linesAsk(), "the same 1 600 lines ask again with Gemini voices, not with Edge")
    }
}
