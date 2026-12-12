package io.github.alalkipgen.autoflow.ui.ondevice

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.MediaTypes
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.ondevice.CloneLevel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.media.audio.PcmWav
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The cloned voice's reference clip ("My voice"): one audio or video file the user chooses after the consent line,
 * cut by ffmpeg to its first [MAX_SECONDS] s as 16 kHz mono WAV (as the gate's reference voices) and kept only on this
 * device ([OnDeviceModelStore.myVoice]); under [MIN_SECONDS] s or silent, it is not kept. [remove] deletes the clip;
 * takes already made stay in their jobs. Nothing is sent anywhere. Null [store] = this build has no on-device voices.
 */
class MyVoice(
    private val store: OnDeviceModelStore?,
    private val fs: FileSystem,
    private val picker: FilePicker?,
    private val media: () -> MediaTools?,
    private val scope: CoroutineScope,
    private val uiLanguage: () -> UiLanguage = { UiLanguage.ENGLISH },
) {
    sealed interface State {
        data object None : State
        data object Working : State
        /** The clip is here: [seconds] long. */
        data class Ready(val seconds: Int) : State
        data class Failed(val notice: UiNotice) : State
    }

    private val _state = MutableStateFlow<State>(State.None)
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    init { refresh() }

    /** Reads the clip again (on opening the card); a clip being made keeps its state, a failure stays shown. */
    fun refresh(): State {
        if (job?.isActive == true || _state.value is State.Failed) return _state.value
        return read().also { _state.value = it }
    }

    private fun read(): State {
        val s = store ?: return State.None
        if (!s.hasMyVoice()) return State.None
        val wav = runCatching { PcmWav.parse(fs.read(s.myVoice())) }.getOrNull() ?: return State.None
        return State.Ready(wav.samples.size / wav.rate.coerceAtLeast(1))
    }

    /** Choose a clip…: only with [consent] given (the card's switch); the clip before stays until the new one is kept. */
    fun choose(consent: Boolean): Job? {
        if (!consent || job?.isActive == true) return null
        val s = store ?: return null
        val p = picker ?: return failed(UiNotice(UiText.CHOOSE_FILES_UNAVAILABLE))
        return scope.launch {
            val from = when (val r = p.pickFiles(UiText.MY_VOICE_PICK.text(uiLanguage()), MediaTypes.AUDIO_EXTENSIONS + MediaTypes.VIDEO_EXTENSIONS)) {
                is PlatformResult.Ok -> r.value.firstOrNull() ?: return@launch
                is PlatformResult.Failed -> { failed(UiNotice(UiText.MY_VOICE_FAILED, "detail" to r.reason)); return@launch }
                is PlatformResult.Unsupported -> { failed(UiNotice(UiText.CHOOSE_FILES_UNAVAILABLE)); return@launch }
            }
            _state.value = State.Working
            _state.value = try {
                withContext(Dispatchers.Default) { keep(s, from) }
            } catch (e: CancellationException) {
                _state.value = read()
                throw e
            } catch (e: Exception) {
                State.Failed(UiNotice(UiText.MY_VOICE_FAILED, "detail" to (e.message ?: e::class.simpleName)))
            }
        }.also { job = it }
    }

    /** [from] as the reference clip: the new clip replaces the old one only once it is checked. */
    internal suspend fun keep(s: OnDeviceModelStore, from: String): State {
        val tools = media()
        val runner = tools?.runner ?: return State.Failed(UiNotice(UiText.MY_VOICE_NO_FFMPEG))
        val ffmpeg = tools.ffmpeg() ?: return State.Failed(UiNotice(UiText.MY_VOICE_NO_FFMPEG))
        val dir = joinPath(s.root, OnDeviceModelStore.MY_VOICE)
        fs.createDirectories(dir)
        val tmp = joinPath(dir, NEW_FILE)
        try {
            val cmd = listOf(ffmpeg, "-hide_banner", "-nostdin", "-y", "-i", from, "-vn", "-t", "$MAX_SECONDS", "-ac", "1", "-ar", "$RATE",
                "-c:a", "pcm_s16le", "-f", "wav", tmp)
            when (val r = runner.run(cmd, dir, TIMEOUT_MS, keepOutput = false) {}) {
                is ToolExec.CannotStart -> return State.Failed(UiNotice(UiText.MY_VOICE_FAILED, "detail" to r.message))
                is ToolExec.Done -> if (r.exitCode != 0 || r.timedOut || !fs.exists(tmp)) {
                    return State.Failed(UiNotice(UiText.MY_VOICE_UNREADABLE))
                }
            }
            val wav = PcmWav.parse(fs.read(tmp)) ?: return State.Failed(UiNotice(UiText.MY_VOICE_UNREADABLE))
            val seconds = wav.samples.size / wav.rate.coerceAtLeast(1)
            if (seconds < MIN_SECONDS) return State.Failed(UiNotice(UiText.MY_VOICE_TOO_SHORT, "seconds" to seconds))
            if (CloneLevel.lufs(wav.samples, wav.rate) == null) return State.Failed(UiNotice(UiText.MY_VOICE_SILENT))
            fs.atomicMove(tmp, s.myVoice())
            return State.Ready(seconds)
        } finally {
            fs.deleteFile(tmp)
        }
    }

    /** Remove: deletes the clip (not the takes already in jobs); true when no clip is left. */
    fun remove(): Boolean {
        val s = store ?: return false
        if (job?.isActive == true) return false
        val ok = s.deleteMyVoice()
        _state.value = read()
        return ok && !s.hasMyVoice()
    }

    /** Hides a failure (the card's close), showing the clip as it is. */
    fun dismiss() {
        if (_state.value is State.Failed) _state.value = read()
    }

    private fun failed(notice: UiNotice): Job? {
        _state.value = State.Failed(notice)
        return null
    }

    companion object {
        const val MIN_SECONDS = 10
        const val MAX_SECONDS = 30
        const val RATE = 16_000
        private const val NEW_FILE = "new-reference.wav"
        private const val TIMEOUT_MS = 120_000L
    }
}
