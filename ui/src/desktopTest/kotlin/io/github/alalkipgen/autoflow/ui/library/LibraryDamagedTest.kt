package io.github.alalkipgen.autoflow.ui.library

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.library.Library
import io.github.alalkipgen.autoflow.core.library.LibraryHealth
import io.github.alalkipgen.autoflow.core.library.LibraryStore
import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.pack.RenderPlan
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel

/**
 * A Library file that cannot be read: the Library screen says so and offers Restore the last good copy / Start a
 * new Library; saving from the screen or opening a render package leaves the file exactly as it is.
 */
@OptIn(ExperimentalTestApi::class)
class LibraryDamagedTest {
    private val fs = InMemoryFileSystem()
    private val clock = object : Clock { override fun now() = Instant.fromEpochMilliseconds(42) }
    private val good = Library(lexicon = listOf(LexiconEntry("AI", "အေအိုင်")))
    private val broken = "not json".encodeToByteArray()
    private val session = ProjectSession(fs, ProjectStore(fs), ProjectIndex(fs, "/h/projects.json"), CurrentProject())

    private fun damagedStore(withBackup: Boolean): LibraryStore {
        LibraryStore(fs, "/lib").apply { save(good); if (withBackup) save(good.copy(lexicon = emptyList())) }
        fs.writeDurably("/lib/library.json", broken)
        return LibraryStore(fs, "/lib", clock)
    }

    @Test fun savingAndOpeningAPackageLeaveADamagedLibraryAsItIs() {
        val store = damagedStore(withBackup = false)
        val model = LibraryModel(store, session, CoroutineScope(Dispatchers.Unconfined), fs)
        model.saveBrandKitFrom("Look", io.github.alalkipgen.autoflow.core.recap.CaptionStyle(), null, null)
        assertEquals(UiNotice(UiText.LIBRARY_DAMAGED_NOT_SAVED), model.state.value.notice)
        assertEquals(0, RenderPlan.mergeLexicon(store, listOf(LexiconEntry("TV", "တီဗီ"))))
        assertContentEquals(broken, fs.read("/lib/library.json"))
        assertIs<LibraryHealth.Damaged>(model.state.value.health)
    }

    /** Pronunciation suggestions a damaged Library cannot take say how to fix the Library, not the file error. */
    @Test fun suggestionsForADamagedLibrarySayHowToFixIt() = kotlinx.coroutines.runBlocking {
        val store = damagedStore(withBackup = false)
        val scope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Unconfined)
        try {
            val suggestions = io.github.alalkipgen.autoflow.ui.quality.LexiconSuggestions(store, null,
                io.github.alalkipgen.autoflow.core.config.LexiconStarter(entries = emptyList()), scope)
            val plan = io.github.alalkipgen.autoflow.ui.quality.LexiconSuggestPlan(
                starter = listOf(io.github.alalkipgen.autoflow.core.recap.LexiconSuggest.entry("TV", "တီဗီ")))
            suggestions.start(plan, saved = {})!!.join()
            assertEquals(UiNotice(UiText.LIBRARY_DAMAGED_NOT_SAVED), suggestions.run.value?.saveError)
            assertContentEquals(broken, fs.read("/lib/library.json"))
        } finally { scope.cancel() }
    }

    @Test fun restoreTheLastGoodCopyFromTheLibraryScreen() = runComposeUiTest {
        val store = damagedStore(withBackup = true)
        val model = LibraryModel(store, session, CoroutineScope(Dispatchers.Unconfined), fs)
        setContent { LibraryScreen(model) }
        onNodeWithTag("library-damaged").assertIsDisplayed()
        onNodeWithTag("library-restore-backup").performClick()
        waitForIdle()
        assertEquals(good, store.load())
        assertEquals(LibraryHealth.Ok, model.state.value.health)
        assertEquals(UiNotice(UiText.LIBRARY_RESTORED, "name" to "library.json.damaged-42"), model.state.value.notice)
        assertContentEquals(broken, fs.read("/lib/library.json.damaged-42"))
        onNodeWithTag("library-damaged").assertDoesNotExist()
    }

    @Test fun startANewLibraryWhenThereIsNoGoodCopy() = runComposeUiTest {
        val store = damagedStore(withBackup = false)
        val model = LibraryModel(store, session, CoroutineScope(Dispatchers.Unconfined), fs)
        setContent { LibraryScreen(model) }
        onNodeWithTag("library-restore-backup").assertDoesNotExist()
        onNodeWithTag("library-start-new").performClick()
        waitForIdle()
        assertEquals(Library(), store.load())
        assertEquals(UiNotice(UiText.LIBRARY_STARTED_NEW, "name" to "library.json.damaged-42"), model.state.value.notice)
        assertContentEquals(broken, fs.read("/lib/library.json.damaged-42"))
    }
}
