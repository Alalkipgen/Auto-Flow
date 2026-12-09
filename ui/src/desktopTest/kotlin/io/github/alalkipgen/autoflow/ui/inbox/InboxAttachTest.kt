package io.github.alalkipgen.autoflow.ui.inbox

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.HandoffState
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Attach a shot: the file is copied in parts off the caller's thread, and the shot changes in the project as it is then. */
class InboxAttachTest {
    private val base = InMemoryFileSystem()
    private val readers: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    /** Runs once, while the inbox file is being read (another change to the project during the copy). */
    private var duringCopy: (() -> Unit)? = null
    private val fs = object : FileSystem by base {
        override fun read(path: String): ByteArray = if ("/inbox/" in path) error("read whole: $path") else base.read(path)
        override fun readRange(path: String, offset: Long, length: Int): ByteArray {
            if ("/inbox/" in path) {
                readers += Thread.currentThread().name
                duringCopy?.also { duringCopy = null }?.invoke()
            }
            return base.readRange(path, offset, length)
        }
    }
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val dir = "/p/Music.autoflow"
    private val video = ByteArray(2_500_000) { (it % 251).toByte() }

    init {
        val p = (store.create(dir, "Music", Mode.MUSIC_VIDEO) as CoreResult.Ok).value
        current.set(OpenProject(dir, p))
        session.save(p.copy(shots = listOf(Shot(1, 0, 1_000), Shot(2, 1_000, 1_000))))
        fs.createDirectories("$dir/inbox")
        fs.writeDurably("$dir/inbox/clip.mp4", video)
    }

    @Test fun aVideoIsCopiedInPartsOffTheCallersThreadAndKeepsChangesMadeMeanwhile() = runBlocking {
        val model = InboxModel(session, fs)
        val item = model.refresh().items.single()
        val id = session.open!!.project.id
        duringCopy = { session.update(dir, id) { it.copy(name = "Music (renamed)") } }
        model.attach(item, 2)
        assertEquals(UiText.VIDEO_ATTACHED, model.current().notice?.key, model.current().message)
        val p = session.open!!.project
        assertEquals("Music (renamed)", p.name, "a change made during the copy is kept")
        val shot = p.shots.single { it.number == 2 }
        assertEquals(HandoffState.IMPORTED, shot.handoff.state)
        val artifact = assertNotNull((ArtifactStore(fs, dir).get(shot.videos.single()) as? CoreResult.Ok)?.value)
        assertContentEquals(video, base.read("$dir/artifacts/${artifact.file}"))
        assertTrue(readers.isNotEmpty() && Thread.currentThread().name !in readers, "read on $readers")
        assertFalse(fs.exists("$dir/inbox/clip.mp4"), "moved out of the inbox")
    }

    /** Leaving the Inbox while the copy runs (its screen's scope cancelled): the copy still ends in the shot and leaves the Inbox. */
    @Test fun leavingTheInboxDuringTheCopyStillAttachesTheFile() = runBlocking {
        val model = InboxModel(session, fs)
        val item = model.refresh().items.single()
        val screen = launch(Dispatchers.Default, start = CoroutineStart.LAZY) { model.attach(item, 1) }
        duringCopy = { screen.cancel() }
        screen.start()
        screen.join()
        assertTrue(screen.isCancelled)
        val shot = session.open!!.project.shots.single { it.number == 1 }
        val artifact = assertNotNull((ArtifactStore(fs, dir).get(shot.videos.single()) as? CoreResult.Ok)?.value, "the copy is attached")
        assertContentEquals(video, base.read("$dir/artifacts/${artifact.file}"))
        assertEquals(HandoffState.IMPORTED, shot.handoff.state)
        assertFalse(fs.exists("$dir/inbox/clip.mp4"), "moved out of the inbox")
    }

    @Test fun aFileGoneSinceTheScanSaysItCannotBeRead() = runBlocking {
        val model = InboxModel(session, fs)
        val item = model.refresh().items.single()
        base.atomicMove("$dir/inbox/clip.mp4", "/elsewhere.mp4")
        model.attach(item, 1)
        assertEquals(UiText.NAMED_FILE_UNREADABLE, model.current().notice?.key)
        assertTrue(session.open!!.project.shots.all { it.videos.isEmpty() })
    }
}
