package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import io.github.alalkipgen.autoflow.ai.prompts.ScriptPresetPrompts
import io.github.alalkipgen.autoflow.ai.recap.RecapScriptGenerator
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapScene
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.ScriptCategory
import io.github.alalkipgen.autoflow.core.recap.ScriptPreset
import io.github.alalkipgen.autoflow.core.recap.ScriptTelling
import io.github.alalkipgen.autoflow.core.recap.ScriptTone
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
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P11-8c (D-155): the ✨ Write script presets — saved per recap, sent only while flag `prompts.presets` is on, fit every layout. */
@OptIn(ExperimentalTestApi::class)
class ScriptPresetsTest {
    private class Fixture {
        val fs = InMemoryFileSystem()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
        val picker = FakePicker()

        fun open(scenes: Int, ms: Long) {
            val p = (store.create("/p/R.autoflow", "R", Mode.MOVIE_RECAP) as CoreResult.Ok).value
            val list = List(scenes) { RecapScene(it * ms, (it + 1) * ms, picked = true) }
            current.set(OpenProject("/p/R.autoflow", p.copy(recap = RecapV2(rightsConfirmed = true,
                movie = RecapMovie("source/movie.mp4", 9, scenes * ms), scenes = list))))
        }

        fun recap() = current.state.value!!.project.recap!!
    }

    /** Answers every scene a prompt lists; [fail] can stop a call. */
    private class Answers(var fail: (call: Int) -> AiResult<JsonElement>? = { null }) : TextProvider {
        val prompts = mutableListOf<String>()
        val asked = mutableListOf<List<Int>>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt
            val scenes = Regex("""(?m)^scene (\d+):""").findAll(prompt).map { it.groupValues[1].toInt() }.toList()
            asked += scenes
            fail(asked.size)?.let { return it }
            return AiResult.Ok(Json.parseToJsonElement("""{"segments":[${scenes.joinToString(",") { """{"scene":$it,"textMy":"t$it"}""" }}]}"""))
        }
    }

    private val preset = ScriptPreset(ScriptCategory.ANIME, ScriptTone.CASUAL, ScriptTelling.CONDENSED)

    @Test fun presetsAreSavedAndReachThePromptOnlyWhileTheFlagIsOn() = runTest {
        val f = Fixture().apply { open(3, 10_000) }
        val text = Answers()
        var on = true
        val m = RecapModel(f.session, f.fs, null, f.picker, this, RecapScriptGenerator(text), presets = { on })
        assertTrue(m.presetsOn)
        m.setPreset(preset)
        assertEquals(preset, f.recap().preset)
        m.setSummary("A long day.")
        m.writeScript()!!.join()
        val lines = ScriptPresetPrompts.lines(preset)
        assertEquals(3, lines.size)
        lines.forEach { assertTrue(it in text.prompts.last(), it) }
        on = false
        assertFalse(m.presetsOn)
        m.writeScript()!!.join()
        lines.forEach { assertFalse(it in text.prompts.last(), it) }
        assertEquals(preset, f.recap().preset, "turning the flag off keeps the recap's choice")
        // Nothing picked again = none saved.
        m.setPreset(ScriptPreset())
        assertNull(f.recap().preset)
    }

    @Test fun aChangedPresetDoesNotReuseTheKeptParts() = runTest {
        val f = Fixture().apply { open(7, 100_000) }
        val text = Answers { call -> if (call == 2) AiResult.RateLimited(60_000L) else null }
        val m = RecapModel(f.session, f.fs, null, f.picker, this, RecapScriptGenerator(text), presets = { true })
        m.setSummary("A long day.")
        m.writeScript()!!.join()
        assertTrue(f.fs.exists("/p/R.autoflow/.cache/script-draft.json"))
        text.fail = { null }
        m.setPreset(ScriptPreset(telling = ScriptTelling.TO_THE_POINT))
        m.writeScript()!!.join()
        assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7)), text.asked.drop(2))
    }

    /** The three rows (AI decides first), a tap saves, and every text fits at 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 × EN / MY. */
    @Test fun theWritingOptionsOfferThePresetsAndFitEveryLayout() {
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries)
            runDesktopComposeUiTest(width = width, height = 900) {
                val f = Fixture().apply { open(3, 10_000) }
                val m = RecapModel(f.session, f.fs, null, f.picker, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                    RecapScriptGenerator(Answers()), presets = { true })
                m.refresh()
                setContent {
                    CompositionLocalProvider(LocalCompact provides (width < 600), LocalDensity provides Density(1f, font),
                        LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) {
                        val s by m.state.collectAsState()
                        val open by f.current.state.collectAsState()
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
                            ScriptCard(m, s, open!!.project.recap!!, studioOptions = true)
                        }
                    }
                }
                waitForIdle()
                fun label(key: UiText) = key.text(language)
                fun chip(key: UiText, row: String) = onNode(hasClickAction() and (hasText(label(key)) or hasText(My.breakSyllables(label(key)))) and
                    hasAnyAncestor(hasTestTag(row)))
                fun selected(on: Boolean) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, if (on) "selected" else "not selected")
                for (row in listOf("preset-category", "preset-tone", "preset-telling")) chip(UiText.HOOK_DEFAULT, row).assert(selected(true))
                chip(UiText.CATEGORY_ANIME, "preset-category").assert(selected(false)).performSemanticsAction(SemanticsActions.OnClick)
                waitForIdle()
                assertEquals(ScriptPreset(category = ScriptCategory.ANIME), f.recap().preset)
                chip(UiText.CATEGORY_ANIME, "preset-category").assert(selected(true))
                chip(UiText.HOOK_DEFAULT, "preset-category").assert(selected(false))
                chip(UiText.TELLING_CONDENSED, "preset-telling").performSemanticsAction(SemanticsActions.OnClick)
                waitForIdle()
                assertEquals(ScriptPreset(category = ScriptCategory.ANIME, telling = ScriptTelling.CONDENSED), f.recap().preset)
                val where = "${language.code} $width/$font"
                assertEquals(emptyList(), textFitProblems(width, font), where)
                // The strict rule (D-100) for the new texts: never clipped or cut inside a word.
                val mine = (listOf(UiText.SCRIPT_CONTENT, UiText.SCRIPT_TONE, UiText.SCRIPT_TELLING) +
                    ScriptCategory.entries.map { it.label() } + ScriptTone.entries.map { it.label() } + ScriptTelling.entries.map { it.label() })
                    .map { label(it) }
                assertEquals(emptyList(), textFitProblems(width, font, strict = true).filter { p ->
                    val plain = p.replace("\u200B", "")
                    mine.any { it in plain }
                }, where)
            }
    }
}
