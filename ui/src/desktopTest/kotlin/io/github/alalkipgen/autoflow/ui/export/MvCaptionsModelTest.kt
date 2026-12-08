package io.github.alalkipgen.autoflow.ui.export

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.Json

/** Music Video captions: Translate is never left busy, and a batch counts only once it is saved in the project. */
class MvCaptionsModelTest {
    private val base = InMemoryFileSystem()
    /** Set: the project can no longer be saved. */
    private var full = false
    private val fs = object : FileSystem by base {
        override fun writeDurably(path: String, bytes: ByteArray) =
            if (full && path.contains("project.json")) throw IOException("disk full") else base.writeDurably(path, bytes)
    }
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val dir = "/p/Rain.autoflow"

    init {
        val p = (store.create(dir, "Rain", Mode.MUSIC_VIDEO) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        session.writeLyrics("Rain on the window\nI wait for you")
        session.save(p.copy(shots = listOf(Shot(1, 0, 4_000, lyricsMy = "Rain on the window"), Shot(2, 4_000, 4_000, lyricsMy = "I wait for you"))))
    }

    /** Answers every line with "MY <line>". */
    private val answers = object : TextProvider {
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            val lines = Json.parseToJsonElement(prompt).jsonObject.getValue("lines").jsonArray
            return AiResult.Ok(buildJsonObject {
                put("lines", JsonArray(lines.map { l ->
                    val o = l.jsonObject
                    buildJsonObject { put("id", o.getValue("id")); put("textMy", JsonPrimitive("MY ${o.getValue("text").jsonPrimitive.content}")) }
                }))
            })
        }
    }

    private fun <T> withScope(block: suspend (CoroutineScope) -> T): T {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        return try { runBlocking { block(scope) } } finally { scope.cancel() }
    }

    @Test fun answersThatCannotBeSavedAreNotCounted() = withScope { scope ->
        val m = MvCaptionsModel(session, SubtitleTranslator(answers), scope)
        full = true
        assertNotNull(m.translate()).join()
        val s = m.state.value
        assertFalse(s.busy)
        assertEquals(UiText.MV_TRANSLATE_FAILED, s.notice?.key)
        assertEquals(0, s.notice?.arguments?.get("n"), "nothing is in the project")
        assertTrue(session.open!!.project.lyricTranslations.isEmpty())
        full = false
        assertNotNull(m.translate()).join()
        assertEquals(UiText.MV_TRANSLATED, m.state.value.notice?.key)
        assertEquals(2, session.open!!.project.lyricTranslations.size)
    }

    @Test fun aStoppedOrFailedTranslateCanBeAskedAgain() = withScope { scope ->
        val waiting = MvCaptionsModel(session, SubtitleTranslator(object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> = awaitCancellation()
        }), scope)
        val job = assertNotNull(waiting.translate())
        assertTrue(waiting.state.value.busy)
        job.cancel(); job.join()
        assertFalse(waiting.state.value.busy, "stopped")
        val failing = MvCaptionsModel(session, SubtitleTranslator(object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> = throw IOException("offline")
        }), scope)
        assertNotNull(failing.translate()).join()
        assertFalse(failing.state.value.busy)
        assertEquals(UiText.MV_TRANSLATE_FAILED, failing.state.value.notice?.key)
    }
}
