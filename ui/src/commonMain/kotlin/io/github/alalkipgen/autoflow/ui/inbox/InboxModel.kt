package io.github.alalkipgen.autoflow.ui.inbox

import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.core.CoreError
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.model.HandoffState
import io.github.alalkipgen.autoflow.core.workflow.Inputs
import io.github.alalkipgen.autoflow.platform.InboxFileDeletion
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

enum class InboxItemKind { VIDEO, IMAGE, OTHER }

/** What a file in the Inbox (or waiting in the share folder) is, by its extension. */
internal fun inboxKindOf(name: String): InboxItemKind = when (name.substringAfterLast('.').lowercase()) {
    "mp4", "mov" -> InboxItemKind.VIDEO
    "png", "jpg", "jpeg" -> InboxItemKind.IMAGE
    else -> InboxItemKind.OTHER
}

data class InboxItem(
    val name: String,
    val path: String,
    val kind: InboxItemKind,
    val projectId: String,
)

data class InboxUiState(
    val projectName: String? = null,
    val items: List<InboxItem> = emptyList(),
    val shotNumbers: List<Int> = emptyList(),
    /** Each shot's start (ms) by its number, for the Choose shot chips ("Shot 4 0:24"). */
    val shotStartsMs: Map<Int, Long> = emptyMap(),
    val message: String? = null,
    val notice: UiNotice? = null,
    val inboxDir: String? = null,
    val projectId: String? = null,
)

internal data class InboxDeleteRequest(val name: String, val confirm: () -> Boolean)

/**
 * Inbox screen: lists files in `<project>/inbox/`, lets the user attach a video or image to a shot.
 * No live watcher — the list is refreshed when the screen is opened or "Refresh" is tapped.
 * Done files are moved to `.cache/inbox-done/` (spec).
 */
class InboxModel(private val session: ProjectSession, private val fs: FileSystem) {
    private val deletion = fs as? InboxFileDeletion
    internal val canDelete get() = deletion != null
    private val _state = MutableStateFlow(InboxUiState())
    val state: Flow<InboxUiState> = session.state.map { open ->
        _state.value.copy(
            projectName = open?.project?.name,
            shotNumbers = open?.project?.shots?.map { it.number } ?: emptyList(),
            shotStartsMs = open?.project?.shots?.associate { it.number to it.startMs } ?: emptyMap(),
            inboxDir = open?.let { joinPath(it.dir, INBOX_DIR) },
            projectId = open?.project?.id,
        )
    }
    private val _message = MutableStateFlow<String?>(null)
    private val _notice = MutableStateFlow<UiNotice?>(null)
    private fun reportNotice(notice: UiNotice?) {
        _message.value = notice?.text(UiLanguage.ENGLISH)
        _notice.value = notice
    }
    val message = _message.asStateFlow()

    fun current(): InboxUiState {
        val open = session.open
        return _state.value.copy(
            projectName = open?.project?.name,
            shotNumbers = open?.project?.shots?.map { it.number } ?: emptyList(),
            shotStartsMs = open?.project?.shots?.associate { it.number to it.startMs } ?: emptyMap(),
            message = _message.value,
            notice = _notice.value,
            inboxDir = open?.let { joinPath(it.dir, INBOX_DIR) },
            projectId = open?.project?.id,
        )
    }

    /** Scan the inbox folder and return the items. */
    fun refresh(): InboxUiState {
        val open = session.open ?: run {
            reportNotice(UiNotice(UiText.NO_PROJECT_OPEN))
            return current().copy(items = emptyList())
        }
        val dir = joinPath(open.dir, INBOX_DIR)
        val items = try {
            if (!fs.exists(dir)) {
                fs.createDirectories(dir)
                emptyList()
            } else {
                fs.list(dir)
                    .filter { name -> !name.startsWith(".") }
                    .map { name ->
                        InboxItem(
                            name = name,
                            path = joinPath(dir, name),
                            projectId = open.project.id,
                            kind = inboxKindOf(name),
                        )
                    }
                    .sortedBy { it.name }
            }
        } catch (e: Exception) {
            reportNotice(UiNotice(UiText.INBOX_READ_FAILED, "detail" to (e.message ?: e::class.simpleName)))
            emptyList()
        }
        val next = current().copy(items = items, message = _message.value, notice = _notice.value)
        _state.value = next
        return next
    }

    internal fun deleteRequest(item: InboxItem): InboxDeleteRequest? {
        val open = session.open ?: return null
        val dir = joinPath(open.dir, INBOX_DIR)
        if (item.projectId != open.project.id || item.path != joinPath(dir, item.name)) return null
        val delete = deletion?.prepareInboxDeletion(dir, item.name) ?: return null
        return InboxDeleteRequest(item.name) {
            val active = session.open
            active != null && active.dir == open.dir && active.project.id == item.projectId && delete()
        }
    }

    /**
     * Attach [item] to shot [shotNumber]:
     * - VIDEO → save as `vd` artifact, state = IMPORTED
     * - IMAGE → save as `im` artifact, set as chosenRef
     *
     * The file is copied a part at a time off the main thread (a video can be large), then the shot is changed in the
     * project as it is by then, in the folder the item came from. Once the copy starts it ends in the shot even when the
     * Inbox is left meanwhile: a copy that is never attached would stay unused while the file waits in the Inbox.
     */
    suspend fun attach(item: InboxItem, shotNumber: Int) {
        if (item.kind == InboxItemKind.OTHER) { reportNotice(UiNotice(UiText.INBOX_CANNOT_ATTACH)); return }
        val open = session.open ?: run { reportNotice(UiNotice(UiText.NO_PROJECT_OPEN)); return }
        val shot = open.project.shots.firstOrNull { it.number == shotNumber } ?: run { reportNotice(UiNotice(UiText.SHOT_NOT_FOUND, "n" to shotNumber)); return }
        val artifacts = session.artifacts() ?: run { reportNotice(UiNotice(UiText.NO_PROJECT_OPEN)); return }
        withContext(NonCancellable) { copyAndAttach(item, open, shot, artifacts) }
    }

    private suspend fun copyAndAttach(item: InboxItem, open: OpenProject, shot: Shot, artifacts: ArtifactStore) {
        val ext = item.name.substringAfterLast('.').lowercase()
        val video = item.kind == InboxItemKind.VIDEO
        val put = withContext(Dispatchers.IO) {
            if (video) {
                val inputs = buildMap {
                    shot.promptIr?.let { put(Inputs.PROMPT_IR, it.value) }
                    shot.chosenRef?.let { put(Inputs.REF, it.value) }
                }
                artifacts.putFile(item.path, ArtifactKind.VIDEO, ext, shot.number, inputs, provider = "inbox", note = shot.handoff.pass.name.lowercase())
            } else {
                val inputs = shot.promptIr?.let { mapOf(Inputs.PROMPT_IR to it.value) } ?: emptyMap()
                artifacts.putFile(item.path, ArtifactKind.IMAGE, ext, shot.number, inputs, provider = "inbox")
            }
        }
        val artifact = when (put) {
            is CoreResult.Ok -> put.value
            is CoreResult.Err -> {
                val unreadable = (put.error as? CoreError.Io)?.path == item.path
                reportNotice(when {
                    unreadable -> UiNotice(UiText.NAMED_FILE_UNREADABLE, "name" to item.name)
                    video -> UiNotice(UiText.SAVE_VIDEO_FAILED, "detail" to put.error.message)
                    else -> UiNotice(UiText.SAVE_IMAGE_FAILED, "detail" to put.error.message)
                })
                return
            }
        }
        val saved = session.update(open.dir, open.project.id) { p ->
            p.copy(shots = p.shots.map { s ->
                when {
                    s.number != shot.number -> s
                    video -> s.copy(videos = (s.videos + artifact.id).distinct(), handoff = s.handoff.copy(state = HandoffState.IMPORTED))
                    else -> s.copy(refImages = (s.refImages + artifact.id).distinct(), chosenRef = s.chosenRef ?: artifact.id,
                        approvals = s.approvals.copy(ref = false))
                }
            })
        }
        when (saved) {
            is CoreResult.Ok -> {
                reportNotice(UiNotice(if (video) UiText.VIDEO_ATTACHED else UiText.IMAGE_ATTACHED, "n" to shot.number))
                moveToArchive(open.dir, item)
            }
            is CoreResult.Err -> reportNotice(UiNotice(UiText.SAVE_FAILED, "detail" to saved.error.message))
        }
    }

    private fun moveToArchive(dir: String, item: InboxItem) {
        try {
            val doneDir = joinPath(dir, DONE_DIR)
            fs.createDirectories(doneDir)
            val dest = joinPath(doneDir, item.name)
            fs.atomicMove(item.path, dest)
        } catch (e: Exception) {
            // The file is attached; it only stays in the Inbox — said, so it is not attached again by mistake.
            reportNotice(UiNotice(UiText.INBOX_ARCHIVE_FAILED, "name" to item.name, "detail" to (e.message ?: e::class.simpleName)))
        }
    }

    companion object {
        const val INBOX_DIR = "inbox"
        const val DONE_DIR = ".cache/inbox-done"
    }
}
