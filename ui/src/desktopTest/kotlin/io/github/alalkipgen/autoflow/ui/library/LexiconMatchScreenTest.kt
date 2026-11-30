package io.github.alalkipgen.autoflow.ui.library

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.library.Library
import io.github.alalkipgen.autoflow.core.library.LibraryStore
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import io.github.alalkipgen.autoflow.core.recap.RecapBlock
import io.github.alalkipgen.autoflow.core.recap.RecapClip
import io.github.alalkipgen.autoflow.core.recap.RecapStory
import io.github.alalkipgen.autoflow.core.recap.RecapV2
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
import io.github.alalkipgen.autoflow.ui.textFitProblems
import io.github.alalkipgen.autoflow.ui.theme.LocalUiFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Library → Lexicon: "Also inside words" and the "Matches changed" mark (P11-1, next-level §6.1). */
@OptIn(ExperimentalTestApi::class)
class LexiconMatchScreenTest {
    private val entries = listOf(LexiconEntry("Ann", "အန်"), LexiconEntry("NASA", "နာဆာ"))

    private fun model(lexicon: List<LexiconEntry> = entries): Triple<LibraryModel, LibraryStore, CoroutineScope> {
        val fs = InMemoryFileSystem()
        val store = LibraryStore(fs, "/h/library").apply { save(Library(lexicon = lexicon)) }
        val projects = ProjectStore(fs)
        val project = assertIs<CoreResult.Ok<io.github.alalkipgen.autoflow.core.model.Project>>(projects.create("/P", "P", Mode.MOVIE_RECAP)).value
        val story = RecapStory(source = "manual", blocks = listOf(RecapBlock("b1", listOf(RecapClip(0, 1000)), "Anna met Ann."),
            RecapBlock("b2", listOf(RecapClip(1000, 2000)), "NASA က ပြောတယ်")))
        val id = assertIs<CoreResult.Ok<io.github.alalkipgen.autoflow.core.model.Artifact>>(ArtifactStore(fs, "/P")
            .put(CoreJson.encodeToString(RecapStory.serializer(), story).encodeToByteArray(), ArtifactKind.RECAP_SCRIPT, "json")).value.id
        val saved = assertIs<CoreResult.Ok<io.github.alalkipgen.autoflow.core.model.Project>>(
            projects.save("/P", project.copy(recap = RecapV2(story = id)))).value
        val current = CurrentProject().apply { set(OpenProject("/P", saved)) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ProjectSession(fs, projects, ProjectIndex(fs, "/h/index.json"), current)
        return Triple(LibraryModel(store, session, scope, fs), store, scope)
    }

    @Test fun onlyAnUnreviewedEntryWhoseMatchesChangedIsMarkedAndKeepWholeWordsSavesFalse() = runDesktopComposeUiTest(width = 360, height = 900) {
        val (model, store, scope) = model()
        setContent { CompositionLocalProvider(LocalCompact provides true, LocalUiFontFamily provides BurmeseTestFont.family) { LibraryScreen(model, focusLexicon = true) } }
        onNodeWithTag("library-lexicon-changed-0").assertExists()
        onNodeWithTag("library-lexicon-changed-1").assertDoesNotExist() // NASA matches the same words as before
        onNodeWithTag("library-lexicon-inside-0").assertIsOff()
        onNodeWithTag("library-lexicon-keep-0").performClick()
        waitForIdle()
        assertEquals(false, store.load().lexicon[0].inside)
        assertEquals(null, store.load().lexicon[1].inside, "the other entry is untouched")
        onNodeWithTag("library-lexicon-changed-0").assertDoesNotExist()
        scope.cancel()
    }

    @Test fun alsoInsideWordsSavesTrueAndRemovesTheMark() = runDesktopComposeUiTest(width = 360, height = 900) {
        val (model, store, scope) = model()
        setContent { CompositionLocalProvider(LocalCompact provides true, LocalUiFontFamily provides BurmeseTestFont.family) { LibraryScreen(model, focusLexicon = true) } }
        onNodeWithTag("library-lexicon-inside-0").performClick()
        waitForIdle()
        assertEquals(true, store.load().lexicon[0].inside)
        onNodeWithTag("library-lexicon-inside-0").assertIsOn()
        onNodeWithTag("library-lexicon-changed-0").assertDoesNotExist()
        onNodeWithTag("library-lexicon-inside-0").performClick()
        waitForIdle()
        assertEquals(false, store.load().lexicon[0].inside, "turning it off again saves whole words, not null")
        scope.cancel()
    }

    /** Layout matrix (next-level R2): 360 / 412 / 840 / 1024 dp × font 1.0 / 1.3 / 2.0 × EN / MY, the mark shown. */
    @Test fun markAndSwitchFitEveryWidthFontAndLanguage() {
        for (width in listOf(360, 412, 840, 1024)) for (font in listOf(1f, 1.3f, 2f)) for (language in UiLanguage.entries) {
            runDesktopComposeUiTest(width = width, height = 1400) {
                val (model, _, scope) = model()
                setContent {
                    CompositionLocalProvider(LocalCompact provides (width < 840), LocalDensity provides Density(1f, font),
                        LocalUiLanguage provides language, LocalUiFontFamily provides BurmeseTestFont.family) { LibraryScreen(model, focusLexicon = true) }
                }
                onNodeWithTag("library-lexicon-changed-0").assertExists()
                assertEquals(emptyList(), textFitProblems(width, font, strict = true), "$width dp × $font × ${language.code}")
                scope.cancel()
            }
        }
    }
}
