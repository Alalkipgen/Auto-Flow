package io.github.alalkipgen.autoflow.ui.library

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.lexicon.LexiconSuggester
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.LexiconStarter
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.library.Library
import io.github.alalkipgen.autoflow.core.library.LibraryStore
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.*
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.BurmeseTestFont
import io.github.alalkipgen.autoflow.ui.components.LocalCompact
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.quality.LexiconSuggestions
import io.github.alalkipgen.autoflow.ui.quality.LocalLexiconSuggestions
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Library → Lexicon: ✨ Suggest pronunciations and the Suggested rows with Confirm / Edit / Reject. */
@OptIn(ExperimentalTestApi::class)
class LexiconSuggestScreenTest {
    /** Answers every asked word with "အန်နာ"; counts the requests. */
    private class Ai : TextProvider {
        var requests = 0
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            requests++
            val ids = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject.getValue("words").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
            return AiResult.Ok(buildJsonObject { putJsonArray("words") { ids.forEach { id -> addJsonObject { put("id", id); put("spoken", "အန်နာ") } } } })
        }
    }

    private class Setup(val model: LibraryModel, val store: LibraryStore, val suggestions: LexiconSuggestions, val ai: Ai, val scope: CoroutineScope)

    private fun setup(lexicon: List<LexiconEntry>): Setup {
        val fs = InMemoryFileSystem()
        val store = LibraryStore(fs, "/h/library").apply { save(Library(lexicon = lexicon)) }
        val projects = ProjectStore(fs)
        val project = assertIs<CoreResult.Ok<io.github.alalkipgen.autoflow.core.model.Project>>(projects.create("/P", "P", Mode.MOVIE_RECAP)).value
        val story = RecapStory(source = "manual", blocks = listOf(RecapBlock("b1", listOf(RecapClip(0, 1000)), "Facebook ပေါ်မှာ Anna က ပြောတယ်"),
            RecapBlock("b2", listOf(RecapClip(1000, 2000)), "CEO ကို တွေ့တယ်")))
        val id = assertIs<CoreResult.Ok<io.github.alalkipgen.autoflow.core.model.Artifact>>(ArtifactStore(fs, "/P")
            .put(CoreJson.encodeToString(RecapStory.serializer(), story).encodeToByteArray(), ArtifactKind.RECAP_SCRIPT, "json")).value.id
        val saved = assertIs<CoreResult.Ok<io.github.alalkipgen.autoflow.core.model.Project>>(projects.save("/P", project.copy(recap = RecapV2(story = id)))).value
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ProjectSession(fs, projects, ProjectIndex(fs, "/h/index.json"), CurrentProject().apply { set(OpenProject("/P", saved)) })
        val ai = Ai()
        val starter = LexiconStarter(entries = listOf(LexiconEntry("Facebook", "ဖေ့စ်ဘွတ်")))
        return Setup(LibraryModel(store, session, scope, fs), store, LexiconSuggestions(store, LexiconSuggester(ai), starter, scope), ai, scope)
    }

    private val ceo = LexiconEntry("CEO", "စီအီးအို", inside = false)

    @Test fun suggestAsksFirstThenSavesSuggestedEntriesThatTtsDoesNotUse() = runDesktopComposeUiTest(width = 412, height = 1200) {
        val s = setup(listOf(ceo))
        setContent {
            CompositionLocalProvider(LocalCompact provides true, LocalUiFontFamily provides BurmeseTestFont.family, LocalLexiconSuggestions provides s.suggestions) {
                LibraryScreen(s.model, focusLexicon = true)
            }
        }
        onNodeWithTag("library-lexicon-suggest").performClick()
        onNodeWithTag("library-lexicon-suggest-words").assertTextContains("1 English words", substring = true)
        onNodeWithTag("library-lexicon-suggest-starter").assertTextContains("1 found in the starter list", substring = true)
        onNodeWithTag("library-lexicon-suggest-cancel").performClick()
        assertEquals(0, s.ai.requests, "Cancel sends nothing")
        assertEquals(listOf(ceo), s.store.load().lexicon)
        onNodeWithTag("library-lexicon-suggest").performClick()
        onNodeWithTag("library-lexicon-suggest-go").performClick()
        waitForIdle()
        assertEquals(1, s.ai.requests, "one request for the word the starter list does not have")
        assertEquals(listOf(ceo, LexiconSuggest.entry("Facebook", "ဖေ့စ်ဘွတ်"), LexiconSuggest.entry("Anna", "အန်နာ")), s.store.load().lexicon)
        assertEquals("ဗီ Facebook ပေါ်မှာ Anna", s.store.lexicon.value.apply("ဗီ Facebook ပေါ်မှာ Anna"), "unconfirmed entries never reach TTS")
        onNodeWithTag("library-lexicon-suggest-done").assertTextContains("2 suggestions added", substring = true)
        onNodeWithTag("library-lexicon-suggested-1").assertExists()
        onNodeWithTag("library-lexicon-suggested-2").assertExists()
        onNodeWithTag("library-lexicon-suggested-0").assertDoesNotExist()
        onNodeWithTag("library-lexicon-suggest").assertDoesNotExist() // nothing left to suggest
        s.scope.cancel()
    }

    /** Suggestions the Library cannot take (a full disk) are never shown as added, and the screen is not told so. */
    @Test fun suggestionsThatCannotBeSavedAreNotShownAsAdded() = kotlinx.coroutines.runBlocking {
        val base = InMemoryFileSystem()
        var full = false
        val fs = object : io.github.alalkipgen.autoflow.core.io.FileSystem by base {
            override fun writeDurably(path: String, bytes: ByteArray) = if (full) throw java.io.IOException("disk full") else base.writeDurably(path, bytes)
        }
        val store = LibraryStore(fs, "/h/library").apply { save(Library(lexicon = listOf(ceo))) }
        full = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val suggestions = LexiconSuggestions(store, null, LexiconStarter(entries = emptyList()), scope)
            var told = false
            suggestions.start(io.github.alalkipgen.autoflow.ui.quality.LexiconSuggestPlan(starter = listOf(LexiconSuggest.entry("Facebook", "ဖေ့စ်ဘွတ်"))),
                saved = { told = true })!!.join()
            val r = kotlin.test.assertNotNull(suggestions.run.value)
            kotlin.test.assertFalse(r.busy)
            assertEquals(0, r.added)
            assertEquals(io.github.alalkipgen.autoflow.ui.i18n.UiNotice(io.github.alalkipgen.autoflow.ui.i18n.UiText.SAVE_FAILED, "detail" to "disk full"), r.saveError)
            kotlin.test.assertFalse(told, "nothing was added")
            assertEquals(listOf(ceo), store.load().lexicon)
        } finally { scope.cancel() }
    }

    @Test fun confirmEditRejectRoundTrip() = runDesktopComposeUiTest(width = 412, height = 1200) {
        val s = setup(listOf(ceo, LexiconSuggest.entry("Facebook", "ဖေ့စ်ဘွတ်"), LexiconSuggest.entry("Anna", "အန်နာ")))
        setContent {
            CompositionLocalProvider(LocalCompact provides true, LocalUiFontFamily provides BurmeseTestFont.family, LocalLexiconSuggestions provides s.suggestions) {
                LibraryScreen(s.model, focusLexicon = true)
            }
        }
        onNodeWithTag("library-lexicon-edit-1").performClick()
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("library-lexicon-field-1"))).performTextReplacement("ဖေ့ဘွတ်")
        onNodeWithTag("library-lexicon-save-1").performClick()
        waitForIdle()
        assertEquals(LexiconSuggest.entry("Facebook", "ဖေ့ဘွတ်"), s.store.load().lexicon[1], "an edit stays suggested")
        assertEquals("Facebook", s.store.lexicon.value.apply("Facebook"))
        onNodeWithTag("library-lexicon-confirm-1").performClick()
        waitForIdle()
        assertEquals(LexiconEntry("Facebook", "ဖေ့ဘွတ်", inside = false), s.store.load().lexicon[1])
        assertEquals("ဖေ့ဘွတ်", s.store.lexicon.value.apply("Facebook"), "a confirmed entry is spoken")
        onNodeWithTag("library-lexicon-inside-1").assertExists()
        onNodeWithTag("library-lexicon-reject-2").performClick()
        waitForIdle()
        assertEquals(listOf(ceo, LexiconEntry("Facebook", "ဖေ့ဘွတ်", inside = false)), s.store.load().lexicon)
        s.scope.cancel()
    }

    /** Layout matrix: 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 × EN / MY — rows, then the approval dialog. */
    @Test fun suggestedRowsAndTheDialogFitEveryWidthFontAndLanguage() {
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries) {
            runDesktopComposeUiTest(width = width, height = 1600) {
                val s = setup(listOf(ceo, LexiconSuggest.entry("Coca-Cola", "ကိုကာကိုလာ")))
                setContent {
                    CompositionLocalProvider(LocalCompact provides (width < 840), LocalDensity provides Density(1f, font), LocalUiLanguage provides language,
                        LocalUiFontFamily provides BurmeseTestFont.family, LocalLexiconSuggestions provides s.suggestions) { LibraryScreen(s.model, focusLexicon = true) }
                }
                onNodeWithTag("library-lexicon-suggested-1").assertExists()
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "rows $width dp × $font × ${language.code}")
                onNodeWithTag("library-lexicon-suggest").performClick()
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "dialog $width dp × $font × ${language.code}")
                s.scope.cancel()
            }
        }
    }
}
