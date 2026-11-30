package io.github.alalkipgen.autoflow.ui.memory

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P11-11b (§6.8, D-157): the Characters card edits the story memory in project.json; flag `prompts.storyMemory` off = none sent. */
@OptIn(ExperimentalTestApi::class)
class StoryMemoryCardTest {
    private class Fixture {
        val fs = InMemoryFileSystem()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
        val model = StoryMemoryModel(session)

        fun open(cast: List<Character>) {
            val p = (store.create(DIR, "R", Mode.MOVIE_RECAP) as CoreResult.Ok).value
            val saved = (store.update(DIR) { it.copy(characters = cast, recap = RecapV2(rightsConfirmed = true,
                movie = RecapMovie("source/movie.mp4", 9, 30_000), scenes = List(3) { RecapScene(it * 10_000L, (it + 1) * 10_000L, picked = true) })) }
                as CoreResult.Ok).value
            check(saved.id == p.id)
            current.set(OpenProject(DIR, saved))
        }

        fun cast() = current.state.value!!.project.characters
        fun onDisk() = (store.open(DIR) as CoreResult.Ok).value.characters
    }

    private class Answers : TextProvider {
        val prompts = mutableListOf<String>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt
            val scenes = Regex("""(?m)^scene (\d+):""").findAll(prompt).map { it.groupValues[1].toInt() }.toList()
            return AiResult.Ok(Json.parseToJsonElement("""{"segments":[${scenes.joinToString(",") { """{"scene":$it,"textMy":"t$it"}""" }}]}"""))
        }
    }

    @Test fun theModelEditsTheCastInProjectJson() {
        val f = Fixture().apply { open(listOf(Character("BOSS", "ဘော့စ်", castId = "P004", confirmed = false))) }
        assertTrue(f.model.add())
        assertEquals(Character("CHAR1", castId = "P005"), f.cast()[1], "a new entry is confirmed, with the next token and cast id")
        assertTrue(f.model.saveTexts(1, "  ဂျွန်  ", "john smith", "   "))
        assertEquals(Character("JOHN_SMITH", "ဂျွန်", castId = "P005"), f.cast()[1])
        assertTrue(f.model.saveTexts(1, "ဂျွန်", " ", "မြမြရဲ့ အစ်ကို"))
        assertEquals("JOHN_SMITH", f.cast()[1].token, "a blank name in the movie keeps the token")
        assertEquals("မြမြရဲ့ အစ်ကို", f.cast()[1].relationsMy)
        assertTrue(f.model.setGender(1, CastGender.MALE))
        assertTrue(f.model.setAge(1, CastAge.ADULT))
        assertTrue(f.model.setAge(1, null))
        assertEquals(CastGender.MALE, f.cast()[1].gender)
        assertNull(f.cast()[1].ageGroup)
        assertFalse(f.cast()[0].confirmed)
        assertTrue(f.model.confirm(0))
        assertTrue(f.cast()[0].confirmed)
        assertTrue(f.model.remove(0))
        assertEquals(listOf("JOHN_SMITH"), f.cast().map { it.token })
        assertEquals(f.cast(), f.onDisk(), "every change is written to project.json")
        assertEquals("P001", StoryMemoryModel.nextCastId(emptyList()))
    }

    @Test fun noProjectChangesNothing() {
        val f = Fixture()
        assertFalse(f.model.add())
        assertFalse(f.model.confirm(0))
    }

    @Test fun theFlagOffSendsNoStoryMemory() = runTest {
        val f = Fixture().apply {
            open(listOf(Character("JOHN", "ဂျွန်", gender = CastGender.MALE, relationsMy = "မြမြရဲ့ အစ်ကို"), Character("BOSS", "ဘော့စ်", confirmed = false)))
        }
        val text = Answers()
        var on = true
        val m = RecapModel(f.session, f.fs, null, FakePicker(), this, RecapScriptGenerator(text), storyMemory = { on })
        m.setSummary("A long day.")
        m.writeScript()!!.join()
        assertTrue("Story memory" in text.prompts.last())
        assertTrue("မြမြရဲ့ အစ်ကို" in text.prompts.last())
        on = false
        m.writeScript()!!.join()
        assertFalse("Story memory" in text.prompts.last())
        assertFalse("ဘော့စ်" in text.prompts.last(), "a suggested name is never sent as a locked one")
        assertTrue("ဂျွန် (JOHN)" in text.prompts.last(), "the locked names stay")
    }

    /** Suggested → amber pill + Confirm; chips save; every text fits at 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 × EN / MY. */
    @Test fun theCardConfirmsAndFitsEveryLayout() {
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 1400) {
                val f = Fixture().apply {
                    open(listOf(Character("JOHN", "ဂျွန်", castId = "P001", gender = CastGender.MALE, relationsMy = "မြမြရဲ့ အစ်ကို"),
                        Character("BOSS", "ဘော့စ်", castId = "P002", confirmed = false)))
                }
                setContent {
                    CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                        LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
                            StoryMemoryCard(f.model, enabled = true)
                        }
                    }
                }
                waitForIdle()
                fun label(key: UiText) = key.text(language)
                fun state(on: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, on)
                fun chip(key: UiText, row: String) = onNode(hasClickAction() and (hasText(label(key)) or hasText(My.breakSyllables(label(key)))) and
                    hasAnyAncestor(hasTestTag(row)))
                onNode(hasTestTag("cast-state-0")).assert(state("confirmed"))
                onNode(hasTestTag("cast-state-1")).assert(state("suggested"))
                chip(UiText.CAST_MALE, "cast-gender-0").assert(state("selected"))
                chip(UiText.CAST_NOT_SAID, "cast-age-0").assert(state("selected"))
                val where = "${language.code} $width/$font"
                assertEquals(emptyList(), textFitProblems(width, font), where)
                val mine = listOf(UiText.STORY_MEMORY_HELP, UiText.CAST_CONFIRMED, UiText.CAST_SUGGESTED, UiText.CAST_CONFIRM, UiText.CAST_GENDER,
                    UiText.CAST_AGE, UiText.CAST_NOT_SAID, UiText.CAST_MALE, UiText.CAST_FEMALE, UiText.CAST_CHILD, UiText.CAST_ADULT, UiText.CAST_ELDER)
                    .map { label(it) }
                assertEquals(emptyList(), textFitProblems(width, font, strict = true).filter { p ->
                    val plain = p.replace("\u200B", "")
                    mine.any { it in plain }
                }, where)
                onNode(hasTestTag("cast-confirm-1")).performSemanticsAction(SemanticsActions.OnClick)
                waitForIdle()
                assertTrue(f.cast()[1].confirmed)
                onNode(hasTestTag("cast-state-1")).assert(state("confirmed"))
                chip(UiText.CAST_ELDER, "cast-age-1").performSemanticsAction(SemanticsActions.OnClick)
                waitForIdle()
                assertEquals(CastAge.ELDER, f.onDisk()[1].ageGroup)
            }
    }

    companion object { const val DIR = "/p/R.autoflow" }
}
