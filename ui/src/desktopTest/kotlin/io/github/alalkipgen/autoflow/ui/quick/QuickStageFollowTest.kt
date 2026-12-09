package io.github.alalkipgen.autoflow.ui.quick

import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranscribeModel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A followed AI job that leaves the job list once it finished (Remove on the Jobs screen right as it ends) is not read
 * as stopped or cancelled when its work was done.
 */
class QuickStageFollowTest {
    private val running = AiJob("j1", AiJobKind.MEDIA_TRANSCRIBE, "/p/A.autoflow", listOf("c1"), AiJobState.RUNNING)

    private suspend fun follow(after: List<AiJob>, ok: Boolean): Boolean = kotlinx.coroutines.coroutineScope {
        val jobs = MutableStateFlow(listOf(running))
        val stage = async { followStage(running, jobs, { error("not resumed") }, { error("not started again") }) { ok } }
        yield()
        jobs.value = after
        stage.await()
    }

    @Test fun aJobRemovedOnceFinishedCountsWhenItsToolSaysItWentWell() = runTest {
        assertTrue(follow(emptyList(), ok = true), "removed after Done: the run goes on")
        assertFalse(follow(emptyList(), ok = false), "removed without a result: the run stops")
        assertTrue(follow(listOf(running.copy(state = AiJobState.DONE)), ok = false), "a Done job still counts by its state")
        assertFalse(follow(listOf(running.copy(state = AiJobState.FAILED)), ok = true))
    }

    @Test fun transcribeSaysDoneForARemovedJobThatWroteItsResult() {
        val done = UiNotice(UiText.SUB_TRANSCRIBE_DONE, "n" to 12) to true
        val cancelled = UiNotice(UiText.SUB_TRANSCRIBE_CANCELLED) to false
        assertEquals(done, SubtitleTranscribeModel.endNotice(null) { 12 }, "left the list with a result: Done, not Cancelled")
        assertEquals(cancelled, SubtitleTranscribeModel.endNotice(null) { null })
        assertEquals(done, SubtitleTranscribeModel.endNotice(AiJobState.DONE) { 12 })
        assertNull(SubtitleTranscribeModel.endNotice(AiJobState.DONE) { null }, "Done without a readable result says nothing")
        assertEquals(cancelled, SubtitleTranscribeModel.endNotice(AiJobState.CANCELLED) { 12 })
        assertNull(SubtitleTranscribeModel.endNotice(AiJobState.PAUSED) { 12 }, "Paused / Failed: the job card says why")
    }
}
