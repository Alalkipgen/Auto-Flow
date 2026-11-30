package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.recap.RecapScriptGenerator
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.Character
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** P11-11 (§6.8, D-157): every ✨ Write script part gets the project's story memory; a suggested name is never a locked one. */
class RecapStoryMemoryTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)

    private class Answers : TextProvider {
        val prompts = mutableListOf<String>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt
            val scenes = Regex("""(?m)^scene (\d+):""").findAll(prompt).map { it.groupValues[1].toInt() }.toList()
            return AiResult.Ok(Json.parseToJsonElement("""{"segments":[${scenes.joinToString(",") { """{"scene":$it,"textMy":"t$it"}""" }}]}"""))
        }
    }

    private fun open(scenes: Int, ms: Long, cast: List<Character>) {
        val p = (store.create("/p/R.autoflow", "R", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        current.set(OpenProject("/p/R.autoflow", p.copy(characters = cast, recap = RecapV2(rightsConfirmed = true,
            movie = RecapMovie("source/movie.mp4", 9, scenes * ms), scenes = List(scenes) { RecapScene(it * ms, (it + 1) * ms, picked = true) }))))
    }

    @Test fun everyPartCarriesConfirmedFactsAndSuggestedHints() = runTest {
        open(7, 100_000, listOf(Character("JOHN", "ဂျွန်", gender = CastGender.MALE, ageGroup = CastAge.ADULT),
            Character("BOSS", "ဘော့စ်", confirmed = false)))
        val text = Answers()
        val m = RecapModel(session, fs, null, FakePicker(), this, RecapScriptGenerator(text))
        m.setSummary("A long day.")
        m.writeScript()!!.join()
        assertTrue(text.prompts.size >= 2, "a long recap goes in parts")
        text.prompts.forEach { p ->
            assertTrue("ဂျွန် (JOHN)" in p.substringAfter("Character names").substringBefore("\n\n"), p)
            assertFalse("ဘော့စ် (BOSS)" in p.substringAfter("Character names").lineSequence().drop(1).first(), "a suggested name is not locked")
            assertTrue("- ဂျွန် (JOHN): male, adult" in p && "NOT confirmed" in p && "- ဘော့စ် (BOSS)" in p, p)
        }
    }

    @Test fun aBibleOfNamesOnlyKeepsThePromptOfBefore() = runTest {
        open(3, 10_000, listOf(Character("MIRA", "မီရာ")))
        val text = Answers()
        val m = RecapModel(session, fs, null, FakePicker(), this, RecapScriptGenerator(text))
        m.setSummary("A long day.")
        m.writeScript()!!.join()
        val p = text.prompts.single()
        assertTrue("Character names (use exactly these spellings in textMy, never invent alternatives):\nမီရာ (MIRA)\n" in p, p)
        assertFalse("Story memory" in p)
        assertEquals(1, text.prompts.size)
    }
}
