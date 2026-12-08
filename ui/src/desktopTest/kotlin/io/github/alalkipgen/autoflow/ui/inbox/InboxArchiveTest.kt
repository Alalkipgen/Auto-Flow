package io.github.alalkipgen.autoflow.ui.inbox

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
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** A file attached to its shot that cannot be moved out of the Inbox is said, not kept quiet. */
class InboxArchiveTest {
    @Test fun anAttachedFileThatStaysInTheInboxIsSaid() {
        val mem = InMemoryFileSystem()
        val fs = object : FileSystem by mem {
            override fun atomicMove(from: String, to: String) {
                if ("/${InboxModel.DONE_DIR}/" in to) error("read-only folder") else mem.atomicMove(from, to)
            }
        }
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val session = ProjectSession(fs, store, ProjectIndex(fs, "/app/recents.json"), current)
        val dir = "/p/Music.autoflow"
        val project = (store.create(dir, "Music", Mode.MUSIC_VIDEO) as CoreResult.Ok).value
        current.set(OpenProject(dir, project))
        session.save(project.copy(shots = listOf(Shot(1, 0, 1_000))))
        fs.createDirectories("$dir/${InboxModel.INBOX_DIR}")
        fs.writeDurably("$dir/${InboxModel.INBOX_DIR}/clip.mp4", byteArrayOf(1, 2, 3))
        val model = InboxModel(session, fs)
        runBlocking { model.attach(model.refresh().items.single(), 1) }
        assertEquals(1, session.open!!.project.shots.single().videos.size, "attached")
        assertEquals(UiText.INBOX_ARCHIVE_FAILED, model.current().notice?.key)
        assertEquals(listOf("clip.mp4"), model.refresh().items.map { it.name }, "still listed, as the notice says")
    }
}
