package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.registry.AiService
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.ondevice.ModelState
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.platform.SecretNames
import io.github.alalkipgen.autoflow.platform.SecureStorage
import io.github.alalkipgen.autoflow.platform.ToolLocator
import io.github.alalkipgen.autoflow.platform.getOrNull
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class CheckStatus { OK, WARN, FAIL, SKIPPED }

/** One line of the [CheckEverything] report: what was checked ([label]), how it went and why ([detail]); [id] names its row. */
data class CheckRow(val id: String, val label: UiText, val status: CheckStatus, val detail: UiNotice)

/** The last report ([rows] empty = not run yet) and whether a check runs now. */
data class CheckReport(val rows: List<CheckRow> = emptyList(), val running: Boolean = false)

/**
 * "Check everything": one button, one report — every saved Gemini key (1–5, one row each) and the Chatbox AI key (one
 * tiny request each, only when a key is saved), the Gemini voice (one short line, only when a Gemini key is saved), Chatbox AI
 * Transcribe (one second of silence, only when Transcribe is set to Chatbox AI, its key is saved and its model is not the text
 * model the key row just asked), the Edge voices (one
 * free sentence: endpoint + Sec-MS-GEC token), the model config, free storage, the on-device models and ffmpeg. Never shows a key.
 */
class CheckEverything(
    private val settings: SettingsStore,
    private val secrets: SecureStorage,
    private val models: LoadedModelConfig,
    private val fs: FileSystem,
    /** The app folder (also written to once) and the projects folder (as New project picks it), asked at each run. */
    private val folders: () -> List<String>,
    private val tools: ToolLocator,
    /** One tiny request with the Gemini key in that slot (1–[SecretNames.GEMINI_KEY_SLOTS]). */
    private val geminiKey: suspend (slot: Int) -> AiResult<Unit>,
    private val chatboxKey: (suspend () -> AiResult<Unit>)? = null,
    private val edgeVoice: (suspend () -> AiResult<ByteArray>)? = null,
    /** One short line with the Gemini voice chain; Ok = WAV bytes, `usage.model` = the voice model that answered. */
    private val geminiTts: (suspend () -> AiResult<ByteArray>)? = null,
    /** One second of silence to Chatbox AI Transcribe; asked only when Settings sends Transcribe to Chatbox AI. */
    private val chatboxTranscribe: (suspend () -> AiResult<Unit>)? = null,
    /** The on-device model files, when this build can run them. */
    private val onDevice: OnDeviceModelStore? = null,
) {
    private val _report = MutableStateFlow(CheckReport())
    val report: StateFlow<CheckReport> = _report.asStateFlow()

    /** Runs every check once (a second press while one runs does nothing) and keeps the report. */
    suspend fun runAll() {
        if (_report.value.running) return
        _report.update { it.copy(running = true) }
        try { _report.value = CheckReport(run()) } finally { _report.update { it.copy(running = false) } }
    }

    internal suspend fun run(): List<CheckRow> = buildList {
        val geminiRows = geminiKeys()
        addAll(geminiRows)
        geminiTts?.let { add(geminiVoice(it, saved = geminiRows.any { r -> r.status != CheckStatus.SKIPPED })) }
        val s = settings.state.value
        val chatboxText = s.chatboxTextModel.takeIf(String::isNotBlank) ?: models.config.chatbox.text.firstOrNull()
        chatboxKey?.let { add(key("chatbox", UiText.CHECK_CHATBOX_KEY, SecretNames.CHATBOX_LICENSE_KEY, it, chatboxText)) }
        chatboxTranscribe?.takeIf { s.transcribeService == AiService.CHATBOX }?.let {
            val hears = s.chatboxTranscribeModel.takeIf(String::isNotBlank) ?: models.config.chatbox.transcribeModels.firstOrNull()
            // The same model as text was just asked with the key: no second request.
            add(if (chatboxKey != null && hears != null && hears == chatboxText)
                CheckRow("chatbox-transcribe", UiText.CHECK_CHATBOX_TRANSCRIBE, CheckStatus.SKIPPED, UiNotice(UiText.CHECK_SAME_MODEL_AS_TEXT, "model" to hears))
            else key("chatbox-transcribe", UiText.CHECK_CHATBOX_TRANSCRIBE, SecretNames.CHATBOX_LICENSE_KEY, it, hears, UiText.CHECK_TRANSCRIBE_WORKS))
        }
        edgeVoice?.let { add(edge(it)) }
        add(modelConfig())
        onDevice?.let { store -> models.config.onDevice.asrPair.takeIf { it.isNotEmpty() }?.let { add(onDevice(store, it)) } }
        folders().distinct().forEachIndexed { i, f -> add(storage(i, f, write = i == 0)) }
        add(if (tools.findFfmpeg() != null) CheckRow("ffmpeg", UiText.CHECK_FFMPEG_ROW, CheckStatus.OK, UiNotice(UiText.CHECK_FFMPEG_FOUND))
            else CheckRow("ffmpeg", UiText.CHECK_FFMPEG_ROW, CheckStatus.FAIL, UiNotice(UiText.FFMPEG_NOT_FOUND)))
    }

    /**
     * One row per saved Gemini key, each asked once: key 1 alone keeps the plain "gemini" row; with another key saved
     * every detail starts with its key number. None saved = one skipped "gemini" row.
     */
    private suspend fun geminiKeys(): List<CheckRow> {
        val saved = (1..SecretNames.GEMINI_KEY_SLOTS).filter { !secrets.get(SecretNames.geminiKey(it)).getOrNull().isNullOrBlank() }
        if (saved.isEmpty()) return listOf(CheckRow("gemini", UiText.CHECK_GEMINI_KEY, CheckStatus.SKIPPED, UiNotice(UiText.CHECK_NO_KEY)))
        val first = models.config.text.candidates.firstOrNull()
        return saved.map { slot ->
            val row = ask(if (slot == 1) "gemini" else "gemini-$slot", UiText.CHECK_GEMINI_KEY, { geminiKey(slot) }, first)
            if (saved == listOf(1)) row else row.copy(detail = UiNotice(UiText.CHECK_KEY_SLOT, "slot" to slot, "detail" to row.detail))
        }
    }

    private suspend fun key(id: String, label: UiText, secret: String, call: suspend () -> AiResult<Unit>, first: String?,
                            works: UiText = UiText.KEY_WORKS): CheckRow {
        if (secrets.get(secret).getOrNull().isNullOrBlank()) return CheckRow(id, label, CheckStatus.SKIPPED, UiNotice(UiText.CHECK_NO_KEY))
        return ask(id, label, call, first, works)
    }

    /** The Gemini voice, asked only when a Gemini key is saved ([saved]); a later voice model answering is Look. */
    private suspend fun geminiVoice(call: suspend () -> AiResult<ByteArray>, saved: Boolean): CheckRow =
        if (!saved) CheckRow("gemini-tts", UiText.CHECK_GEMINI_TTS, CheckStatus.SKIPPED, UiNotice(UiText.CHECK_NO_KEY))
        else ask("gemini-tts", UiText.CHECK_GEMINI_TTS, call, models.config.tts.candidates.firstOrNull()?.id, UiText.TTS_WORKS)

    /** One call: Ok names the model that answered ([works]); not [first] = the first model did not answer (Look). */
    private suspend fun ask(id: String, label: UiText, call: suspend () -> AiResult<*>, first: String?, works: UiText = UiText.KEY_WORKS): CheckRow {
        return when (val r = answer(call)) {
            is AiResult.Ok -> {
                val answered = r.usage?.model
                // The first models.json candidate did not answer (retired or not in the plan): the next one did.
                if (first != null && answered != null && answered != first) CheckRow(id, label, CheckStatus.WARN,
                    UiNotice(UiText.CHECK_MODEL_FELL_BACK, "first" to first, "model" to answered))
                else CheckRow(id, label, CheckStatus.OK, UiNotice(works, "model" to (answered?.let { " ($it)" } ?: "")))
            }
            is AiResult.RateLimited -> CheckRow(id, label, CheckStatus.WARN, UiNotice(UiText.KEY_RATE_LIMIT))
            is AiResult.Failed -> CheckRow(id, label, CheckStatus.FAIL, UiNotice(UiText.RESULT_DETAIL, "detail" to r.msg))
            is AiResult.Deferred -> CheckRow(id, label, CheckStatus.WARN, UiNotice(UiText.RESULT_DETAIL, "detail" to r.instruction))
        }
    }

    /** A check that throws (a broken connection) is its row's failure, not the end of the whole run. */
    private suspend fun <T> answer(call: suspend () -> AiResult<T>): AiResult<T> = try { call() }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { AiResult.Failed("error", e.message ?: e::class.simpleName ?: "error") }

    private suspend fun edge(call: suspend () -> AiResult<ByteArray>): CheckRow = when (val r = answer(call)) {
        is AiResult.Ok -> CheckRow("edge", UiText.CHECK_EDGE, CheckStatus.OK, UiNotice(UiText.CHECK_EDGE_OK))
        is AiResult.RateLimited -> CheckRow("edge", UiText.CHECK_EDGE, CheckStatus.WARN, UiNotice(UiText.RESULT_DETAIL, "detail" to r.message))
        is AiResult.Failed -> CheckRow("edge", UiText.CHECK_EDGE, CheckStatus.FAIL, UiNotice(UiText.RESULT_DETAIL, "detail" to r.msg))
        is AiResult.Deferred -> CheckRow("edge", UiText.CHECK_EDGE, CheckStatus.WARN, UiNotice(UiText.RESULT_DETAIL, "detail" to r.instruction))
    }

    private fun modelConfig(): CheckRow {
        models.problem?.let { return CheckRow("models", UiText.CHECK_MODELS, CheckStatus.WARN, UiNotice(UiText.RESULT_DETAIL, "detail" to it)) }
        val c = models.config
        return CheckRow("models", UiText.CHECK_MODELS, CheckStatus.OK, UiNotice(UiText.CHECK_MODELS_OK, "source" to models.source,
            "text" to (c.text.candidates.firstOrNull() ?: "—"), "voice" to (c.tts.candidates.firstOrNull()?.id ?: "—")))
    }

    /** Optional files: not downloaded is Skipped (Gemini transcribes until then); half downloaded is Look. Never fetched here. */
    private fun onDevice(store: OnDeviceModelStore, pair: List<OnDeviceModel>): CheckRow {
        val names = pair.joinToString(", ") { it.name.ifBlank { it.id } }
        val size = size(pair.sumOf { it.bytes })
        val states = pair.map(store::state)
        return when {
            states.all { it == ModelState.READY } -> CheckRow("on-device", UiText.CHECK_ON_DEVICE, CheckStatus.OK, UiNotice(UiText.CHECK_ON_DEVICE_READY, "names" to names, "size" to size))
            states.any { it != ModelState.MISSING } -> CheckRow("on-device", UiText.CHECK_ON_DEVICE, CheckStatus.WARN, UiNotice(UiText.CHECK_ON_DEVICE_PARTIAL, "names" to names, "size" to size))
            else -> CheckRow("on-device", UiText.CHECK_ON_DEVICE, CheckStatus.SKIPPED, UiNotice(UiText.CHECK_ON_DEVICE_MISSING, "size" to size))
        }
    }

    private fun storage(i: Int, folder: String, write: Boolean): CheckRow {
        val id = "storage-$i"
        if (write) runCatching {
            fs.createDirectories(folder)
            val probe = joinPath(folder, PROBE)
            fs.writeDurably(probe, PROBE.encodeToByteArray())
            check(fs.read(probe).decodeToString() == PROBE)
        }.exceptionOrNull()?.let { e ->
            return CheckRow(id, UiText.CHECK_STORAGE, CheckStatus.FAIL, UiNotice(UiText.CHECK_CANNOT_WRITE, "folder" to folder, "detail" to (e.message ?: "")))
        }
        val free = fs.freeBytes(folder) ?: return CheckRow(id, UiText.CHECK_STORAGE, CheckStatus.SKIPPED, UiNotice(UiText.CHECK_FREE_UNKNOWN, "folder" to folder))
        val status = when {
            free < VERY_LOW_BYTES -> CheckStatus.FAIL
            free < LOW_BYTES -> CheckStatus.WARN
            else -> CheckStatus.OK
        }
        return CheckRow(id, UiText.CHECK_STORAGE, status, UiNotice(UiText.CHECK_FREE, "free" to size(free), "folder" to folder))
    }

    companion object {
        /** Below this a long video's work files may not fit (WARN); below [VERY_LOW_BYTES] an export may fail (FAIL). */
        const val LOW_BYTES = 2_000_000_000L
        const val VERY_LOW_BYTES = 500_000_000L
        /** Written (and overwritten) in the app folder to see it can be written. */
        const val PROBE = "check-everything.txt"

        fun size(bytes: Long): String = if (bytes >= 1_000_000_000L) "${bytes / 100_000_000L / 10.0} GB" else "${bytes / 1_000_000L} MB"
    }
}
