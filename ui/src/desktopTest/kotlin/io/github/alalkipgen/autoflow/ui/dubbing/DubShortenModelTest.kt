package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.dubbing.DubShortener
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.dubbing.DubFit
import io.github.alalkipgen.autoflow.core.dubbing.DubFitKind
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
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
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.*

/** Shorten only TOO_LONG lines, show old / new, Use per line → one new version, approval cleared. */
class DubShortenModelTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val dir = "/p/Dub.autoflow"
    private val lock = VoiceLock("gemini", "tts-a", "Kore", "my")
    private val doc = SubtitleDoc(source = "srt", nextId = 3, cues = listOf(
        SubtitleCue("c1", 0, 1_500, "We have to leave tonight.", textMy = "ဒီည ကျွန်တော်တို့ ထွက်သွားကြရမယ်။"),
        SubtitleCue("c2", 2_000, 4_000, "Now.", textMy = "အခု။"),
    ))
    private val prompts = mutableListOf<String>()
    private val text = object : TextProvider {
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt
            return AiResult.Ok(Json.parseToJsonElement("""{"lines":[{"id":"c1","spokenMy":"ဒီည ထွက်ရမယ်။"}]}"""), Usage("t"))
        }
    }

    init {
        val p = (store.create(dir, "Dub", Mode.DUBBING) as CoreResult.Ok).value
        val st = (ArtifactStore(fs, dir).put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc).encodeToByteArray(),
            ArtifactKind.SUBTITLES, "json") as CoreResult.Ok).value.id
        val take = { c: SubtitleCue, ms: Long -> DubTake(ArtifactId("au_00000000000${c.id.last()}"), DubRules.takeKey(c, Lexicon.EMPTY, lock, null), ms) }
        val tool = DubRules.approve(DubbingTool(lock = lock, takes = mapOf("c1" to take(doc.cues[0], 3_000), "c2" to take(doc.cues[1], 600))),
            8_000, 600_000, doc, 1)!!
        val saved = (store.save(dir, p.copy(dubbing = tool, subtitles = SubtitlesTool(
            video = SourceVideo("source/movie.mp4", 9, 8_000, 1920, 1080, 25.0), current = st))) as CoreResult.Ok).value
        current.set(OpenProject(dir, saved))
    }

    @Test fun onlyTooLongLinesAreSentAndChosenOnesBecomeOneNewVersion() = runTest {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val voice = DubVoiceModel(session, null, null, scope)
        val script = DubScriptModel(session, fs).also { it.open() }
        val m = DubShortenModel(DubShortener(text), scope)
        val rows = voice.rows(current.state.value, doc)
        val lines = m.lines(rows, doc)
        val chars = doc.cues[0].textMy!!.length
        assertEquals(listOf("c1"), lines.map { it.id }, "c2 fits: never sent")
        assertEquals(chars * 1_900 * 95 / (3_000 * 100), lines.single().maxChars, "chars × slot / take × 0.95")

        m.ask(dir, rows, doc)
        advanceUntilIdle()
        val sent = Json.parseToJsonElement(prompts.single()).jsonObject["lines"]!!.jsonArray.single().jsonObject
        assertEquals(lines.single().maxChars, sent["maxChars"]!!.jsonPrimitive.int)
        val row = m.state.value.rows.single()
        assertEquals(doc.cues[0].textMy, row.old)
        assertEquals("ဒီည ထွက်ရမယ်။", row.new)
        assertFalse(m.use(script), "nothing chosen yet: nothing saved")
        val before = current.state.value!!.project.subtitles!!.current

        m.toggle("c1")
        assertTrue(m.use(script))
        val p = current.state.value!!.project
        assertNotEquals(before, p.subtitles!!.current, "one new st version")
        val now = SubtitleVersions(session, fs, kotlin.time.Clock.System).read(dir, p.subtitles!!.current!!)!!
        assertEquals("ဒီည ထွက်ရမယ်။", now.cues[0].spokenMy)
        assertEquals(doc.cues[0].textMy, now.cues[0].textMy, "the subtitle text is never changed")
        assertNull(p.dubbing!!.scriptApproved, "a spoken-line change clears the approval")
        assertEquals(listOf("c1"), DubRules.toSpeak(p.dubbing, now, Lexicon.EMPTY), "only the changed line needs a new voice")
        assertEquals(UiText.DUB_SHORTEN_USED, script.state.value.notice?.key)
        assertTrue(m.state.value.rows.isEmpty())
        scope.cancel()
    }

    /** Stopped while Gemini is asked (screen closed, Manual AI cancelled): Shorten can be asked again. */
    @Test fun aStoppedShortenCanBeAskedAgain() = runTest {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val waiting = object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> = kotlinx.coroutines.awaitCancellation()
        }
        val m = DubShortenModel(DubShortener(waiting), scope)
        val rows = DubVoiceModel(session, null, null, scope).rows(current.state.value, doc)
        val job = assertNotNull(m.ask(dir, rows, doc))
        advanceUntilIdle()
        assertTrue(m.state.value.busy)
        job.cancel()
        advanceUntilIdle()
        assertFalse(m.state.value.busy)
        assertNotNull(m.ask(dir, rows, doc), "asked again")
        scope.cancel()
    }

    /** A long video: 30 lines per request, each answer shown at once; a failed batch keeps the rows before it. */
    @Test fun longListsGoThirtyLinesAtATimeAndAFailedBatchKeepsTheEarlierRows() = runTest {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val cues = (1..70).map { SubtitleCue("c$it", it * 2_000L, it * 2_000L + 1_000, "Line.", textMy = "ကျွန်တော်တို့ ဒီည ထွက်သွားကြရမယ်နော်") }
        val long = SubtitleDoc(source = "srt", nextId = 71, cues = cues)
        val rows = cues.mapIndexed { i, c ->
            DubVoiceRow(i + 1, c.id, c.startMs, c.endMs, 1_000, DubRules.spoken(c), DubTake(ArtifactId("au_000000000001"), "k", 3_000), false,
                DubFit(DubFitKind.TOO_LONG))
        }
        val sent = mutableListOf<List<String>>()
        val second = CompletableDeferred<Unit>()
        val batches = object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
                val ids = Json.parseToJsonElement(prompt).jsonObject["lines"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
                sent += ids
                if (sent.size == 2) second.await()
                if (sent.size == 3) return AiResult.Failed("http_503", "busy")
                return AiResult.Ok(Json.parseToJsonElement(ids.joinToString(",", "{\"lines\":[", "]}") { "{\"id\":\"$it\",\"spokenMy\":\"သွားမယ်\"}" }))
            }
        }
        val m = DubShortenModel(DubShortener(batches), scope)
        val script = DubScriptModel(session, fs).also { it.open() }
        assertNotNull(m.ask(dir, rows, long))
        advanceUntilIdle()
        assertEquals(listOf(30, 30), sent.map { it.size }, "the second batch is being asked")
        assertTrue(m.state.value.busy)
        assertEquals((1..30).map { "c$it" }, m.state.value.rows.map { it.id }, "the first answer is shown while the next is asked")
        m.toggle("c1")
        assertFalse(m.use(script), "Use waits for the last batch")
        m.dismiss()
        assertEquals(30, m.state.value.rows.size, "Back waits too")

        second.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(30, 30, 10), sent.map { it.size })
        assertEquals((1..70).map { "c$it" }, sent.flatten(), "every line once, in order")
        val s = m.state.value
        assertFalse(s.busy)
        assertEquals((1..60).map { "c$it" }, s.rows.map { it.id }, "the failed batch keeps the rows before it")
        assertTrue(s.rows.first().use, "the choice made while busy is kept")
        assertEquals(UiText.AI_DETAIL, s.notice?.key)
        assertNotNull(m.ask(dir, rows, long), "Shorten can be asked again")
        scope.cancel()
    }

    @Test fun withoutGeminiItSaysSo() {
        val m = DubShortenModel(null, CoroutineScope(Job()))
        m.ask(dir, emptyList(), doc)
        assertEquals(UiText.GEMINI_UNAVAILABLE, m.state.value.notice?.key)
    }
}
