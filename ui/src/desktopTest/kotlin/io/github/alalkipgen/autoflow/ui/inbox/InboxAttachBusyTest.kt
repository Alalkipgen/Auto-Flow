package io.github.alalkipgen.autoflow.ui.inbox

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

/** While a file is copied to a shot the Inbox says so (EN / MY) and Attach to shot waits; then the attached callout shows. */
@OptIn(ExperimentalTestApi::class)
class InboxAttachBusyTest {
    @Test fun aCopyInProgressIsSaidAndAnotherAttachWaits() {
        for (language in UiLanguage.entries) {
            val base = InMemoryFileSystem()
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            val fs = object : FileSystem by base {
                override fun readRange(path: String, offset: Long, length: Int): ByteArray {
                    if ("/inbox/" in path) { started.countDown(); release.await(10, TimeUnit.SECONDS) }
                    return base.readRange(path, offset, length)
                }
            }
            val store = ProjectStore(fs)
            val current = CurrentProject()
            val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
            val dir = "/p/Music.autoflow"
            val p = (store.create(dir, "Music", Mode.MUSIC_VIDEO) as CoreResult.Ok).value
            current.set(OpenProject(dir, p))
            session.save(p.copy(shots = listOf(Shot(1, 0, 1_000), Shot(2, 1_000, 1_000))))
            fs.createDirectories("$dir/inbox")
            fs.writeDurably("$dir/inbox/clip.mp4", ByteArray(1_000) { it.toByte() })
            fs.writeDurably("$dir/inbox/still.png", byteArrayOf(1, 2, 3))
            val model = InboxModel(session, fs)
            try {
                runDesktopComposeUiTest(width = 360, height = 1400) {
                    fun inRow(name: String, tag: String) = onNode(hasTestTag(tag) and hasAnyAncestor(hasTestTag("inbox-file-$name")))
                    fun tap(node: SemanticsNodeInteraction) { node.performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle() }
                    setContent { CompositionLocalProvider(LocalUiLanguage provides language) { InboxScreen(model) } }
                    waitForIdle()
                    tap(inRow("clip.mp4", "inbox-attach"))
                    tap(inRow("clip.mp4", "inbox-shot-2"))
                    waitUntil(timeoutMillis = 10_000) { started.count == 0L }
                    waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("inbox-attaching").fetchSemanticsNodes().isNotEmpty() }
                    val busy = UiText.INBOX_ATTACHING.text(language, "name" to "clip.mp4")
                    onNode(hasAnyAncestor(hasTestTag("inbox-attaching")) and (hasText(busy) or hasText(My.breakSyllables(busy))),
                        useUnmergedTree = true).assertExists()
                    inRow("still.png", "inbox-attach").assertIsNotEnabled()
                    inRow("clip.mp4", "inbox-attach").assertIsNotEnabled()

                    release.countDown()
                    waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("inbox-attaching").fetchSemanticsNodes().isEmpty() }
                    waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("inbox-message").fetchSemanticsNodes().isNotEmpty() }
                    val done = UiText.VIDEO_ATTACHED.text(language, "n" to 2)
                    onNode(hasAnyAncestor(hasTestTag("inbox-message")) and (hasText(done, substring = true) or hasText(My.breakSyllables(done), substring = true)),
                        useUnmergedTree = true).assertExists()
                    inRow("still.png", "inbox-attach").assertIsEnabled()
                    assertEquals(1, session.open!!.project.shots.single { it.number == 2 }.videos.size, language.code)
                }
            } finally { release.countDown() }
        }
    }
}
