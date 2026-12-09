package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * A day-long dub (docs/specs/dubbing.md, Long sources): a Dub script of 10 000 lines is saved as a new version, read
 * back the same and listed in the Voice step with its takes — each in seconds, not minutes.
 */
class LongDubDocTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val dir = "/p/Day.autoflow"
    private val day = 24L * 3_600_000
    private val lock = VoiceLock("gemini", "tts-a", "Kore", "my")
    private val doc = SubtitleDoc(source = "srt", nextId = 10_001, cues = (1..10_000).map { k ->
        val at = (k - 1) * 8_600L
        SubtitleCue("c$k", at, at + 3_000, "Line number $k, spoken in full.", textMy = "စာကြောင်း $k ကို အပြည့်ပြောပါ။")
    })

    init {
        val p = (store.create(dir, "Day", Mode.DUBBING) as CoreResult.Ok).value
        val takes = doc.cues.filterIndexed { i, _ -> i % 2 == 0 }.associate { c ->
            c.id to DubTake(ArtifactId("au_" + c.id.drop(1).padStart(12, '0')), DubRules.takeKey(c, Lexicon.EMPTY, lock, null), 2_500)
        }
        val saved = (store.save(dir, p.copy(dubbing = DubbingTool(lock = lock, takes = takes),
            subtitles = SubtitlesTool(video = SourceVideo("source/movie.mp4", 9, day, 1920, 1080, 25.0)))) as CoreResult.Ok).value
        current.set(OpenProject(dir, saved))
    }

    private fun <T> timed(what: String, limitMs: Long, block: () -> T): T {
        val mark = TimeSource.Monotonic.markNow()
        val r = block()
        val ms = mark.elapsedNow().inWholeMilliseconds
        assertTrue(ms < limitMs, "$what took $ms ms")
        return r
    }

    @Test fun tenThousandLinesSaveLoadAndList() {
        val versions = SubtitleVersions(session, fs, Clock.System)
        val (id, saved) = timed("save", 10_000) { (versions.save(dir, doc) as CoreResult.Ok).value }
        assertEquals(id, session.open!!.project.subtitles!!.current)
        val read = timed("load", 10_000) { assertNotNull(versions.read(dir, id)) }
        assertEquals(saved, read)
        assertEquals(10_000, read.cues.size)

        val model = DubVoiceModel(session, null, null, CoroutineScope(Dispatchers.Unconfined))
        val rows = timed("list", 10_000) { model.rows(session.open, read) }
        assertEquals(10_000, rows.size)
        assertEquals(5_000, rows.count { it.take != null }, "every other line has its take")
        assertEquals(10_000, rows.last().n)
        assertTrue(rows.zipWithNext().all { (a, b) -> a.startMs < b.startMs })
    }
}
