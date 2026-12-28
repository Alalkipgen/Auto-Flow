package io.github.alalkipgen.autoflow.ui.link

import io.github.alalkipgen.autoflow.core.link.LinkChoice
import io.github.alalkipgen.autoflow.core.link.LinkFailure
import io.github.alalkipgen.autoflow.core.link.LinkSiteStatus
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.PlatformResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText

/** Where the link dialog is. */
sealed interface LinkStep {
    data object Enter : LinkStep
    data object Looking : LinkStep
    /** [choice]: the quality picked, the default at first. */
    data class Found(val look: LinkImport.Look.Found, val choice: LinkChoice = look.found.choice) : LinkStep
    /** [total] 0 = not known. */
    data class Downloading(val done: Long, val total: Long) : LinkStep
    /** [status]: a stopped site's own message; [needBytes]: what a too-big video needs. */
    data class Failed(val reason: LinkFailure, val status: LinkSiteStatus? = null, val needBytes: Long? = null) : LinkStep
}

/** The open link dialog: [title] is the pick's own title. */
data class LinkDialogState(val title: String, val text: String = "", val rights: Boolean = false, val step: LinkStep = LinkStep.Enter) {
    val canLook: Boolean get() = rights && text.isNotBlank() && (step == LinkStep.Enter || step is LinkStep.Failed)
}

/**
 * The link dialog's model (docs/specs/link-import.md). A video pick asks it ([ask]); it shows while the app's window is
 * up ([attach]) and answers with a picked file, a downloaded video or a cancel. One dialog at a time.
 */
class LinkDialogHost(
    private val import: LinkImport?,
    private val scope: CoroutineScope,
    private val language: () -> UiLanguage = { UiLanguage.ENGLISH },
) {
    sealed interface Answer {
        data object PickFile : Answer
        data class Downloaded(val path: String) : Answer
        data object Cancelled : Answer
    }

    private val _state = MutableStateFlow<LinkDialogState?>(null)
    val state: StateFlow<LinkDialogState?> = _state.asStateFlow()
    private var answer: CompletableDeferred<Answer>? = null
    private var job: Job? = null
    private val one = Mutex()
    private val windows = MutableStateFlow(0)

    /** The window that shows the dialog is up / gone; without one a pick goes straight to the file picker. */
    fun attach() = windows.update { it + 1 }
    fun detach() = windows.update { (it - 1).coerceAtLeast(0) }

    /**
     * A link shared to the app (Android's share sheet): the dialog opens with it once the window is up. Null = no
     * dialog here, or the window did not come up.
     */
    suspend fun askShared(text: String): Answer? {
        if (import == null) return null
        withTimeoutOrNull(WINDOW_WAIT_MS) { windows.first { it > 0 } } ?: return null
        return ask(UiText.LINK_SHARED_TITLE.text(language()), text)
    }

    /** Null = no dialog here (no window, or no link import on this build): the caller picks a file. */
    suspend fun ask(title: String, text: String = ""): Answer? {
        if (import == null || windows.value == 0) return null
        return one.withLock {
            val wait = CompletableDeferred<Answer>()
            answer = wait
            _state.value = LinkDialogState(title, text)
            try { wait.await() } finally {
                job?.cancel()
                job = null
                answer = null
                _state.value = null
            }
        }
    }

    fun edit(text: String) = _state.update { s -> s?.let { if (it.step is LinkStep.Downloading || it.step == LinkStep.Looking) it else it.copy(text = text, step = LinkStep.Enter) } }

    fun rights(on: Boolean) = _state.update { it?.copy(rights = on) }

    /**
     * Looks the link up. With one quality only, a known size that does not fit is refused here; with several, the check
     * runs when a download starts, so a smaller quality can still be picked.
     */
    fun look() {
        val s = _state.value ?: return
        val imp = import ?: return
        if (!s.canLook) return
        _state.update { it?.copy(step = LinkStep.Looking) }
        job = scope.launch {
            val step = when (val r = imp.look(s.text)) {
                is LinkImport.Look.Failed -> LinkStep.Failed(r.reason, r.status)
                is LinkImport.Look.Found -> {
                    val need = r.found.choice.bytes?.takeIf { r.found.choices.size == 1 }?.let(imp::need)
                    val free = imp.free()
                    if (need != null && free != null && free < need) LinkStep.Failed(LinkFailure.NO_SPACE, needBytes = need)
                    else LinkStep.Found(r)
                }
            }
            _state.update { it?.copy(step = step) }
        }
    }

    /** Picks another of the found qualities. */
    fun quality(choice: LinkChoice) = _state.update { s ->
        (s?.step as? LinkStep.Found)?.let { s.copy(step = it.copy(choice = choice)) } ?: s
    }

    /** Downloads the picked quality of the found video; the finished file answers the pick. */
    fun download() {
        val picked = _state.value?.step as? LinkStep.Found ?: return
        val imp = import ?: return
        val total = picked.choice.bytes ?: 0L
        _state.update { it?.copy(step = LinkStep.Downloading(0, total)) }
        job = scope.launch {
            var shown = -1L
            val r = imp.download(picked.look, picked.choice) { done, all ->
                // At most one change per 1/200 of the file (or per MiB when the size is not known).
                val step = if (all > 0) done * 200 / all else done shr 20
                if (step != shown) { shown = step; _state.update { s -> s?.copy(step = LinkStep.Downloading(done, all)) } }
            }
            when (r) {
                is LinkImport.Fetched.Ok -> answer?.complete(Answer.Downloaded(r.path))
                is LinkImport.Fetched.Failed -> _state.update { it?.copy(step = LinkStep.Failed(r.reason, needBytes = r.needBytes)) }
            }
        }
    }

    fun pickFile() { job?.cancel(); answer?.complete(Answer.PickFile) }

    /** Cancel / close: a running lookup or download stops and deletes what it made. */
    fun cancel() { job?.cancel(); answer?.complete(Answer.Cancelled) }

    companion object {
        private const val WINDOW_WAIT_MS = 15_000L
    }
}

/**
 * The app's file picker with link import: a project's video ([pickVideo]) opens the link dialog first; everything
 * else goes to [inner] unchanged.
 */
class LinkPicker(private val inner: FilePicker, private val host: LinkDialogHost) : FilePicker by inner {
    override suspend fun pickVideo(title: String, startDir: String?): PlatformResult<List<String>> =
        when (val a = host.ask(title)) {
            null, LinkDialogHost.Answer.PickFile -> inner.pickVideo(title, startDir)
            is LinkDialogHost.Answer.Downloaded -> PlatformResult.Ok(listOf(a.path))
            LinkDialogHost.Answer.Cancelled -> PlatformResult.Ok(emptyList())
        }
}
