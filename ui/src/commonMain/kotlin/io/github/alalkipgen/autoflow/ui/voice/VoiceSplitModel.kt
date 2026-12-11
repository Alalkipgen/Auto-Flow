package io.github.alalkipgen.autoflow.ui.voice

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.MediaTypes
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.VoiceTool
import io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob
import io.github.alalkipgen.autoflow.media.probe.MediaInfo
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.FileShare
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.MediaTaskRun
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovalStatus
import io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovals
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.shell.VOICE_SCREEN
import io.github.alalkipgen.autoflow.ui.subtitles.localOffsetMs
import io.github.alalkipgen.autoflow.ui.subtitles.localStamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/** [music] / [voices] = the two files of the source with today's models (absolute; made or still to make); [ok] = [notice] is good news. */
data class VoiceSplitUi(val dir: String? = null, val busy: UiNotice? = null, val notice: UiNotice? = null, val ok: Boolean = false,
    val music: String? = null, val voices: String? = null)

/**
 * Voice & Audio → Separate voices and music: the chooser tile opens the picker at once (Cancel creates
 * nothing; shown only when this build has on-device voice removal), the audio or video is copied into `source/` of a new
 * Voice & Audio project, then Separate puts one `voice-removal` task on the render queue ([VoiceRemovals.task]: the
 * models downloaded on request, free memory checked first) — progress, Cancel and a Jobs row like every media task —
 * into two m4a files in `exports/voice-removal/`: music & effects (lowered 3 dB under speech) and the voices. Each can
 * be played, shared or saved to Music (a phone) or found with Open folder (a computer). The same file with the same
 * models is not separated again.
 */
class VoiceSplitModel(
    private val session: ProjectSession,
    private val fs: FileSystem,
    private val dashboard: DashboardModel,
    private val picker: FilePicker?,
    private val tasks: MediaTasks,
    val removals: VoiceRemovals,
    private val share: FileShare?,
    private val scope: CoroutineScope,
    private val probe: suspend (String) -> MediaInfo?,
    private val clock: Clock = Clock.System,
    private val offsetMs: (Long) -> Int = ::localOffsetMs,
    private val uiLanguage: () -> UiLanguage = { UiLanguage.ENGLISH },
) {
    private val _state = MutableStateFlow(VoiceSplitUi())
    val state: StateFlow<VoiceSplitUi> = _state.asStateFlow()
    val runs = tasks.runs
    private var job: Job? = null

    /** Whether the chooser offers this task: the build has the engine and the model list names the three models. */
    val offered: Boolean get() = removals.models.isNotEmpty()

    /** Home → Voice & Audio → Separate voices and music: pick, create, copy, probe. [onOpened] once the project is open. */
    fun start(onOpened: () -> Unit = {}): Job? {
        val p = picker ?: run { _state.value = VoiceSplitUi(notice = UiNotice(UiText.CHOOSE_FILES_UNAVAILABLE)); return null }
        if (job?.isActive == true) return null
        return scope.launch {
            var dir: String? = null
            fun fail(notice: UiNotice) { _state.value = VoiceSplitUi(dir, notice = notice) }
            val from = when (val r = p.pickFiles(UiText.VA_PICK_SOUND.text(uiLanguage()), VoiceCleanModel.EXTENSIONS)) {
                is PlatformResult.Ok -> r.value.firstOrNull() ?: return@launch
                is PlatformResult.Failed -> return@launch fail(UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
                is PlatformResult.Unsupported -> return@launch fail(UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
            }
            val first = probe(from)
            if (first != null && !first.hasAudio) return@launch fail(UiNotice(UiText.VA_NO_SOUND))
            val parent = dashboard.lastParent ?: dashboard.pickParent() ?: return@launch
            val base = from.replace('\\', '/').substringAfterLast('/').substringBeforeLast('.').ifBlank { "Sound" }
            if (!dashboard.createVoice(parent, "$base · ${localStamp(clock.now(), offsetMs)}", VoiceTool(task = VoiceTool.TASK_SPLIT))) {
                return@launch fail(dashboard.state.value.notice ?: UiNotice(UiText.RESULT_DETAIL, "detail" to dashboard.state.value.message))
            }
            val open = session.open ?: return@launch
            dir = open.dir
            onOpened()
            _state.value = VoiceSplitUi(dir, busy = UiNotice(UiText.VA_COPYING))
            val ext = from.substringAfterLast('.', "").lowercase()
            val copied = withContext(Dispatchers.Default) { if (ext in ProjectSession.SONG_EXTENSIONS) session.importSong(from) else session.importMovie(from) }
            val copy = when (copied) {
                is CoreResult.Ok -> copied.value
                is CoreResult.Err -> return@launch fail(UiNotice(UiText.RESULT_DETAIL, "detail" to copied.error.message))
            }
            val path = when (val s = session.settleMovie(copy)) {
                is ProjectSession.Settled.Ready -> s.path
                is ProjectSession.Settled.Refused -> return@launch fail(s.notice)
            }
            val info = first?.takeIf { path == copy } ?: probe(path) ?: return@launch fail(UiNotice(UiText.VA_UNREADABLE))
            if (!info.hasAudio) return@launch fail(UiNotice(UiText.VA_NO_SOUND))
            val source = SourceVideo(path.removePrefix(open.dir.trimEnd('/') + "/"), runCatching { fs.size(path) }.getOrDefault(0L),
                info.durationMs, info.width ?: 0, info.height ?: 0, info.fps, hasAudio = true, audioLeadMs = info.audioLeadMs)
            when (val saved = session.update(open.dir, open.project.id) { it.copy(voice = (it.voice ?: VoiceTool(task = VoiceTool.TASK_SPLIT)).copy(source = source)) }) {
                is CoreResult.Ok -> { _state.value = VoiceSplitUi(dir); show() }
                is CoreResult.Err -> fail(UiNotice(UiText.RESULT_DETAIL, "detail" to saved.error.message))
            }
        }.also { job = it }
    }

    /** On opening the step: the models and free memory read again, and the two files of this source named (made or not). */
    fun show() {
        val open = session.open ?: return
        removals.refresh()
        val task = task() ?: return
        val keep = _state.value.takeIf { it.dir == open.dir } ?: VoiceSplitUi(open.dir)
        _state.value = keep.copy(music = MediaTaskJob.absolute(open.dir, task.output), voices = voicesOf(open.dir, task))
    }

    /** Separate: the `voice-removal` task on the render queue (nothing new when both files are already there). */
    fun split(): MediaTaskRun? {
        val open = session.open ?: return null
        if (job?.isActive == true) return null
        if (!tasks.available) return say(open.dir, UiNotice(UiText.RESULT_DETAIL, "detail" to "This app cannot make audio files here."))
        val status = removals.refresh()
        if (status != VoiceRemovalStatus.Ready) return null // the voice-removal card says why (download, memory)
        val task = task() ?: return null
        val music = MediaTaskJob.absolute(open.dir, task.output)
        val voices = voicesOf(open.dir, task) ?: return null
        tasks.forOutput(music)?.takeIf { !it.state.finished }?.let { return it }
        // Both files already there: nothing runs again — no task, no Jobs row, no Android notification. A run of them
        // that did not finish in this session falls through, and the queue finds the files done at once.
        val last = tasks.forOutput(music)
        if (fs.exists(music) && fs.exists(voices) && (last == null || last.state is RenderState.Done)) {
            _state.value = VoiceSplitUi(open.dir, music = music, voices = voices)
            return last
        }
        // A music file without its voices (the voices deleted by hand) is made again, not reused alone.
        if (fs.exists(music) && !fs.exists(voices)) runCatching {
            fs.createDirectories(joinPath(open.dir, ".cache/replaced"))
            fs.atomicMove(music, joinPath(open.dir, ".cache/replaced/" + music.substringAfterLast('/')))
        }
        val run = tasks.start(task, open.dir, "${open.project.name} · ${UiText.VA_SPLIT.en}", VOICE_SCREEN) ?: return null
        _state.value = VoiceSplitUi(open.dir, music = run.output, voices = voices)
        return run
    }

    fun cancel() { _state.value.music?.let(tasks::forOutput)?.let { tasks.cancel(it.id) } }

    /** The run of the current music file, if one was started in this session. */
    fun run(): MediaTaskRun? = _state.value.music?.let(tasks::forOutput)

    /** Both files when they are there: the music after its task is Done (or from before), the voices beside it. */
    fun ready(): Pair<String, String>? {
        val s = _state.value
        val music = s.music ?: return null
        val voices = s.voices ?: return null
        val r = run()
        if (r != null && r.state !is RenderState.Done) return null
        return (music to voices).takeIf { fs.exists(music) && fs.exists(voices) }
    }

    val sharesFiles: Boolean get() = share?.sharesFiles == true

    fun share(path: String, title: String) = result(share?.share(path, MediaTypes.mimeOf(path), title) ?: unsupported(path))
    fun openFolder(path: String) = result(share?.openFolder(path.substringBeforeLast('/')) ?: unsupported(path))

    fun saveToMusic(path: String): Job? {
        val to = share ?: return null.also { result(unsupported(path)) }
        return scope.launch {
            when (val r = to.saveToMusic(path, MediaTypes.mimeOf(path), path.substringAfterLast('/'))) {
                is PlatformResult.Ok -> keep(UiNotice(UiText.VA_SAVED_MUSIC, "path" to r.value), ok = true)
                is PlatformResult.Failed -> keep(UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
                is PlatformResult.Unsupported -> keep(UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
            }
        }
    }

    private fun task(): MediaTaskJob? {
        val source = session.open?.project?.voice?.source ?: return null
        return removals.task(source.file, source.sizeBytes, source.durationMs, source.audioLeadMs)
    }

    private fun voicesOf(dir: String, task: MediaTaskJob): String? = VoiceRemovalJob.parse(task.args)?.let { MediaTaskJob.absolute(dir, it.voice) }

    private fun unsupported(path: String) = PlatformResult.Unsupported("The file is in $path")
    private fun result(r: PlatformResult<Unit>) = when (r) {
        is PlatformResult.Ok -> keep(null)
        is PlatformResult.Failed -> keep(UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
        is PlatformResult.Unsupported -> keep(UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
    }
    private fun keep(notice: UiNotice?, ok: Boolean = false) { _state.value = _state.value.copy(notice = notice, ok = ok) }
    private fun <T> say(dir: String, notice: UiNotice): T? { _state.value = (_state.value.takeIf { it.dir == dir } ?: VoiceSplitUi(dir)).copy(busy = null, notice = notice, ok = false); return null }
}
