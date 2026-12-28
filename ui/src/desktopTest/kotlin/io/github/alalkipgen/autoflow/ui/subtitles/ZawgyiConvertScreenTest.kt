package io.github.alalkipgen.autoflow.ui.subtitles

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleOps
import io.github.alalkipgen.autoflow.media.playback.MovieSnapshot
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** The Zawgyi warning's Convert button: it keeps unsaved edits, converts, and goes away. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class ZawgyiConvertScreenTest {
    @BeforeTest fun setupDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @AfterTest fun resetDispatcher() { Dispatchers.resetMain() }

    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val index = ProjectIndex(fs, "/app/projects.json")
    private val dir = "/p/Clip.autoflow"
    private val session = ProjectSession(fs, store, index, current)
    private val model: SubtitlesModel
    private val editor = SubtitleEditorModel(session, fs, MainScope())

    init {
        val created = (store.create(dir, "Clip", Mode.SUBTITLES) as CoreResult.Ok).value
        val project = created.copy(subtitles = SubtitlesTool(video = SourceVideo("source/movie.mp4", 9, 60_000, 1920, 1080, 25.0)))
        current.set(OpenProject(dir, (store.save(dir, project) as CoreResult.Ok).value))
        fs.createDirectories("/in")
        fs.writeDurably("/in/a.srt", "1\n00:00:01,000 --> 00:00:02,000\n\u1031\u107E\u1000\u102C\u1004\u1039\n".encodeToByteArray())
        model = SubtitlesModel(session, fs, DashboardModel(fs, store, index, SettingsStore(fs, "/app/s.json"), FakePicker(), current),
            FakePicker(files = listOf("/in/a.srt")), MainScope(), probe = { null })
    }

    private fun texts(): List<String> {
        val id = (store.open(dir) as CoreResult.Ok).value.subtitles!!.current!!
        val bytes = (ArtifactStore(fs, dir).readBytes(id) as CoreResult.Ok).value
        return io.github.alalkipgen.autoflow.core.model.CoreJson.decodeFromString(SubtitleDoc.serializer(), bytes.decodeToString()).cues.map { it.text }
    }

    private fun ComposeUiTest.show(language: UiLanguage) = setContent {
        CompositionLocalProvider(LocalUiLanguage provides language) {
            SubtitlesScreen(model, session, editor, player = { _, _, m, report ->
                LaunchedEffect(Unit) { report(MovieSnapshot()) }
                Box(m)
            })
        }
    }

    private fun convert(language: UiLanguage) = runComposeUiTest {
        show(language)
        model.importSrt()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("subtitles-zawgyi-convert")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("subtitles-zawgyi-convert").assertTextContains(UiText.SUB_ZAWGYI_CONVERT.text(language))
        waitUntil(timeoutMillis = 5_000) { editor.state.value.draft != null }
        val id = editor.state.value.draft!!.doc.cues.single().id
        editor.edit { SubtitleOps.setText(it, id, "\u1031\u107E\u1000\u102C\u1004\u1039 (2)") }
        onNodeWithTag("subtitles-zawgyi-convert").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("subtitles-warning")).fetchSemanticsNodes().isEmpty() }
        waitUntil(timeoutMillis = 5_000) { texts() == listOf("ကြောင် (2)") }
        assertEquals(0, onAllNodes(hasTestTag("subtitles-zawgyi-convert")).fetchSemanticsNodes().size)
    }

    @Test fun convertsInEnglish() = convert(UiLanguage.ENGLISH)
    @Test fun convertsInBurmese() = convert(UiLanguage.BURMESE)
}
