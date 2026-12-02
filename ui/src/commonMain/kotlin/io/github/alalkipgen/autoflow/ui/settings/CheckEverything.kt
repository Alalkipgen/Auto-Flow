package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.AiResult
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
 * M-5 (D-194 §5) "Check everything": one button, one report — AI mode, the Gemini and Chatbox AI keys (one tiny request
 * each, only when a key is saved), the Edge voices (one free sentence: endpoint + Sec-MS-GEC token), the model config,
 * free storage, the on-device models (F3) and ffmpeg. Never shows a key. In fake mode nothing leaves the device: the key and Edge rows are skipped.
 */
class CheckEverything(
    private val settings: SettingsStore,
    private val secrets: SecureStorage,
    private val models: LoadedModelConfig,
    private val fs: FileSystem,
    /** The app folder (also written to once) and the projects folder (as New project picks it), asked at each run. */
    private val folders: () -> List<String>,
    private val tools: ToolLocator,
    private val geminiKey: suspend () -> AiResult<Unit>,
    private val chatboxKey: (suspend () -> AiResult<Unit>)? = null,
    private val edgeVoice: (suspend () -> AiResult<ByteArray>)? = null,
    /** Phase 15 F3 (M-4): the on-device model files, when this build can run them. */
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
        val fake = settings.state.value.useFakeProviders
        add(if (fake) CheckRow("mode", UiText.CHECK_AI_MODE, CheckStatus.WARN, UiNotice(UiText.CHECK_FAKE_ON))
            else CheckRow("mode", UiText.CHECK_AI_MODE, CheckStatus.OK, UiNotice(UiText.CHECK_REAL_ON)))
        add(key("gemini", UiText.CHECK_GEMINI_KEY, SecretNames.GEMINI_API_KEY, geminiKey.takeUnless { fake }, models.config.text.candidates.firstOrNull()))
        chatboxKey?.let { add(key("chatbox", UiText.CHECK_CHATBOX_KEY, SecretNames.CHATBOX_LICENSE_KEY, it.takeUnless { fake }, null)) }
        edgeVoice?.let { add(if (fake) CheckRow("edge", UiText.CHECK_EDGE, CheckStatus.SKIPPED, UiNotice(UiText.CHECK_FAKE_SKIPPED)) else edge(it)) }
        add(modelConfig())
        onDevice?.let { store -> models.config.onDevice.asrPair.takeIf { it.isNotEmpty() }?.let { add(onDevice(store, it)) } }
        folders().distinct().forEachIndexed { i, f -> add(storage(i, f, write = i == 0)) }
        add(if (tools.findFfmpeg() != null) CheckRow("ffmpeg", UiText.CHECK_FFMPEG_ROW, CheckStatus.OK, UiNotice(UiText.CHECK_FFMPEG_FOUND))
            else CheckRow("ffmpeg", UiText.CHECK_FFMPEG_ROW, CheckStatus.FAIL, UiNotice(UiText.FFMPEG_NOT_FOUND)))
    }

    private suspend fun key(id: String, label: UiText, secret: String, call: (suspend () -> AiResult<Unit>)?, first: String?): CheckRow {
        if (secrets.get(secret).getOrNull().isNullOrBlank()) return CheckRow(id, label, CheckStatus.SKIPPED, UiNotice(UiText.CHECK_NO_KEY))
        if (call == null) return CheckRow(id, label, CheckStatus.SKIPPED, UiNotice(UiText.CHECK_FAKE_SKIPPED))
        return when (val r = call()) {
            is AiResult.Ok -> {
                val answered = r.usage?.model
                // M-3: the first models.json candidate did not answer (retired or not in the plan): the next one did.
                if (first != null && answered != null && answered != first) CheckRow(id, label, CheckStatus.WARN,
                    UiNotice(UiText.CHECK_MODEL_FELL_BACK, "first" to first, "model" to answered))
                else CheckRow(id, label, CheckStatus.OK, UiNotice(UiText.KEY_WORKS, "model" to (answered?.let { " ($it)" } ?: "")))
            }
            is AiResult.RateLimited -> CheckRow(id, label, CheckStatus.WARN, UiNotice(UiText.KEY_RATE_LIMIT))
            is AiResult.Failed -> CheckRow(id, label, CheckStatus.FAIL, UiNotice(UiText.RESULT_DETAIL, "detail" to r.msg))
            is AiResult.Deferred -> CheckRow(id, label, CheckStatus.WARN, UiNotice(UiText.RESULT_DETAIL, "detail" to r.instruction))
        }
    }

    private suspend fun edge(call: suspend () -> AiResult<ByteArray>): CheckRow = when (val r = call()) {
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
