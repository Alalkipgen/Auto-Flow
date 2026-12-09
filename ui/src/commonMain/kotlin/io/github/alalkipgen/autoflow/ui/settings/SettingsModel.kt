package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.retry.GeminiKeys
import io.github.alalkipgen.autoflow.ai.retry.KeySlot
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.media.FfmpegCapabilities
import io.github.alalkipgen.autoflow.media.FfmpegCheck
import io.github.alalkipgen.autoflow.media.OverlayBackend
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.SecretNames
import io.github.alalkipgen.autoflow.platform.SecureStorage
import io.github.alalkipgen.autoflow.platform.ToolLocator
import io.github.alalkipgen.autoflow.platform.UrlOpener
import io.github.alalkipgen.autoflow.platform.getOrNull
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import io.github.alalkipgen.autoflow.ui.jobs.foregroundRunId
import io.github.alalkipgen.autoflow.ui.jobs.withGeminiProgress
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class GeminiDiagnosticRun(val id: String, val label: UiText)

/** A saved Gemini key in slot 1–5: `••••abcd`, never the whole key; [refused] = Gemini did not accept it. */
data class SavedGeminiKey(val slot: Int, val masked: String, val refused: Boolean = false)

/** The chat models Chatbox AI offers now (Settings → Choose model), while [loading], or why they could not be read. */
data class ChatboxModelList(val ids: List<String> = emptyList(), val loading: Boolean = false, val problem: String? = null)

/** Everything the Settings screen shows. [message] is the result of the last action. */
data class SettingsUiState(
    val settings: AppSettings,
    val keyState: KeyState,
    /** `••••abcd` for a saved key; never the whole key. */
    val maskedKey: String?,
    val geminiTest: GeminiDiagnosticRun? = null,
    val usageToday: Map<String, Int> = emptyMap(),
    /** Today's requests per Gemini key slot (1–5). */
    val usageByKey: Map<Int, Int> = emptyMap(),
    /** Gemini did not accept key 1: it is skipped until it is saved again. */
    val keyRefused: Boolean = false,
    /** Gemini keys 2–5 that are saved, in order. */
    val moreKeys: List<SavedGeminiKey> = emptyList(),
    /** The VLC folder playback will use: the configured one if valid, else the detected one. */
    val vlcDir: String?,
    /** ffmpeg ships inside the app (Android): no path or VLC rows; [ffmpegFound] says if the install has it. */
    val toolsBundled: Boolean = false,
    val ffmpegFound: Boolean = true,
    /** Last ffmpeg version check, e.g. `ffmpeg 7.0.2 · libass ✓ → text overlays: libass`; null = not run. */
    val ffmpegCheck: String? = null,
    val ffmpegNotice: UiNotice? = null,
    /** True when the check found a problem (no libass or ffmpeg did not answer). */
    val ffmpegCheckWarn: Boolean = false,
    val models: LoadedModelConfig,
    val message: String? = null,
    val notice: UiNotice? = null,
    /** WAV of the last "Test Gemini TTS", for ▶. */
    val ttsSample: String? = null,
    /** The Chatbox AI license key's state and `••••abcd`; never the whole key. */
    val chatboxKeyState: KeyState = KeyState.MISSING,
    val maskedChatboxKey: String? = null,
) {
    val testing: Boolean get() = geminiTest != null

    /** Every saved Gemini key in slot order: key 1 (when saved) first, then [moreKeys]. */
    val savedKeys: List<SavedGeminiKey>
        get() = listOfNotNull(SavedGeminiKey(1, maskedKey.orEmpty(), keyRefused).takeIf { keyState == KeyState.SET }) + moreKeys

    /** The Gemini keys as one state, by the rule of [geminiKeyState]: key 1's state, or SET when only a later key is saved. */
    val geminiKeysState: KeyState
        get() = when {
            keyState == KeyState.SET || keyState == KeyState.UNSUPPORTED -> keyState
            moreKeys.isNotEmpty() -> KeyState.SET
            else -> keyState
        }
}

/** Settings screen logic. Actions return quickly except the `suspend` ones, which the screen launches. */
class SettingsModel(
    private val settings: SettingsStore,
    private val secrets: SecureStorage,
    private val status: ProviderStatusModel,
    private val usage: UsageCounter,
    private val models: LoadedModelConfig,
    private val tools: ToolLocator,
    private val picker: FilePicker,
    private val urls: UrlOpener,
    /** One tiny Gemini request with the key in the given slot (1–5). */
    private val testKeyCall: suspend (slot: Int) -> AiResult<Unit>,
    /** Runs ffmpeg for the version check; null = no check (tests, previews). */
    private val ffmpegRunner: ToolRunner? = null,
    /** One real Gemini TTS request; Ok = WAV bytes. Null = no button. */
    private val testTtsCall: (suspend () -> AiResult<ByteArray>)? = null,
    /** Keeps the "Test Gemini TTS" sample for ▶; returns its path or null. */
    private val saveTtsSample: (ByteArray) -> String? = { null },
    private val builtInFonts: BuiltInFonts? = null,
    /** One tiny Chatbox AI request with the saved license key; null = no Chatbox AI section. */
    private val testChatboxCall: (suspend () -> AiResult<Unit>)? = null,
    /** Chatbox AI's chat models now (`GET /models`); null = no model list (choosing stays on models.json). */
    private val chatboxModelsCall: (suspend () -> AiResult<List<String>>)? = null,
    /** Diagnostics → Check everything; null = no card. */
    val checkEverything: CheckEverything? = null,
    /** Diagnostics → Diagnostic report; null = no card. */
    val diagnosticReport: DiagnosticReport? = null,
    /** What the AI calls learned about each Gemini key (refused, daily limits); null = no marks (tests, previews). */
    private val geminiKeys: GeminiKeys? = null,
) {
    val appSettings: StateFlow<AppSettings> get() = settings.state

    fun setUiLanguage(language: UiLanguage) {
        when (val result = settings.update { it.copy(uiLanguage = language.code) }) {
            is PlatformResult.Ok -> _state.value = _state.value.copy(settings = settings.state.value)
            is PlatformResult.Failed -> done(result.reason)
            is PlatformResult.Unsupported -> done(result.reason)
        }
    }

    val builtInFontPaths: List<String> get() = builtInFonts?.paths.orEmpty()
    val canTestTts: Boolean get() = testTtsCall != null

    private val _state = MutableStateFlow(snapshot(message = settings.problem ?: models.problem))
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()
    private var testJob: Job? = null

    private fun language() = UiLanguage.fromCode(settings.state.value.uiLanguage)

    fun saveKey(input: String) {
        if (input.isBlank()) report(UiNotice(UiText.KEY_ENTER_FIRST))
        else if (savedElsewhere(input.trim(), 1)) report(UiNotice(UiText.KEY_ALREADY_SAVED))
        else { geminiKeys?.forget(1); result(secrets.put(SecretNames.GEMINI_API_KEY, input.trim()), UiNotice(UiText.KEY_SAVED)) }
    }

    fun removeKey() {
        geminiKeys?.forget(1)
        result(secrets.remove(SecretNames.GEMINI_API_KEY), UiNotice(UiText.KEY_REMOVED))
    }

    /**
     * The Gemini card's one field: [input] goes to key 1 while it is empty or cannot be read (saving it again), else to
     * the first empty slot 2–5.
     */
    fun addGeminiKey(input: String) {
        if (secrets.get(SecretNames.GEMINI_API_KEY).getOrNull().isNullOrBlank()) saveKey(input) else saveMoreKey(input)
    }

    /** [input] goes to the first empty slot 2–5; five saved = remove one first. */
    fun saveMoreKey(input: String) {
        val key = input.trim()
        val slot = (2..SecretNames.GEMINI_KEY_SLOTS).firstOrNull { secrets.get(SecretNames.geminiKey(it)).getOrNull().isNullOrBlank() }
        when {
            key.isEmpty() -> report(UiNotice(UiText.KEY_ENTER_FIRST))
            savedElsewhere(key, 0) -> report(UiNotice(UiText.KEY_ALREADY_SAVED))
            slot == null -> report(UiNotice(UiText.MORE_KEYS_FULL))
            else -> { geminiKeys?.forget(slot); result(secrets.put(SecretNames.geminiKey(slot), key), UiNotice(UiText.KEY_SAVED)) }
        }
    }

    fun removeMoreKey(slot: Int) {
        if (slot !in 2..SecretNames.GEMINI_KEY_SLOTS) return
        geminiKeys?.forget(slot)
        result(secrets.remove(SecretNames.geminiKey(slot)), UiNotice(UiText.KEY_REMOVED))
    }

    /** The same key already in another slot than [slot] (two slots of one key would share its limits and count it twice). */
    private fun savedElsewhere(key: String, slot: Int): Boolean =
        (1..SecretNames.GEMINI_KEY_SLOTS).any { it != slot && secrets.get(SecretNames.geminiKey(it)).getOrNull()?.trim() == key }

    /** Chatbox AI is offered when the app can test it and `config/models.json` sets it up. */
    val chatboxOffered: Boolean get() = testChatboxCall != null && models.config.chatbox.available

    fun saveChatboxKey(input: String) {
        if (input.isBlank()) report(UiNotice(UiText.KEY_ENTER_FIRST))
        else result(secrets.put(SecretNames.CHATBOX_LICENSE_KEY, input.trim()), UiNotice(UiText.KEY_SAVED))
    }

    /** Removing the key also sends text and Transcribe on Chatbox AI back to Gemini, so nothing waits for a key that is gone. */
    fun removeChatboxKey() {
        fun off(service: String) = if (service == io.github.alalkipgen.autoflow.ai.registry.AiService.CHATBOX) io.github.alalkipgen.autoflow.ai.registry.AiService.GEMINI else service
        settings.update { it.copy(textService = off(it.textService), transcribeService = off(it.transcribeService)) }
        result(secrets.remove(SecretNames.CHATBOX_LICENSE_KEY), UiNotice(UiText.KEY_REMOVED))
    }

    fun setTextService(service: String) = change { it.copy(textService = service) }

    fun setTranscribeService(service: String) = change { it.copy(transcribeService = service) }

    /** The first `chatbox.text` / `chatbox.transcribe` model of models.json — used when none is picked. */
    val chatboxDefaultTextModel: String get() = models.config.chatbox.text.firstOrNull().orEmpty()
    val chatboxDefaultTranscribeModel: String get() = models.config.chatbox.transcribeModels.firstOrNull().orEmpty()

    private val _chatboxModels = MutableStateFlow(ChatboxModelList())
    val chatboxModels: StateFlow<ChatboxModelList> = _chatboxModels.asStateFlow()

    /** Reads the model list from Chatbox AI (no points are used); a failure keeps the last list and says why. */
    suspend fun loadChatboxModels() {
        val call = chatboxModelsCall ?: return
        if (_chatboxModels.value.loading) return
        _chatboxModels.value = _chatboxModels.value.copy(loading = true, problem = null)
        val result = try { call() } catch (e: kotlinx.coroutines.CancellationException) {
            _chatboxModels.value = _chatboxModels.value.copy(loading = false); throw e
        } catch (e: Exception) {
            // A call that throws (a broken connection) is said like a failed answer, and the list can be asked again.
            AiResult.Failed("error", e.message ?: e::class.simpleName ?: "error")
        }
        _chatboxModels.value = when (result) {
            is AiResult.Ok -> ChatboxModelList(result.value)
            is AiResult.Failed -> _chatboxModels.value.copy(loading = false, problem = result.msg)
            is AiResult.RateLimited -> _chatboxModels.value.copy(loading = false, problem = result.message.ifBlank { UiText.KEY_RATE_LIMIT.text(language()) })
            is AiResult.Deferred -> _chatboxModels.value.copy(loading = false, problem = result.instruction)
        }
    }

    /** The Chatbox AI model for text calls; blank = the models.json chain. */
    fun setChatboxTextModel(id: String) = change { it.copy(chatboxTextModel = id.trim()) }

    /** The Chatbox AI model for Transcribe; blank = the models.json chain. */
    fun setChatboxTranscribeModel(id: String) = change { it.copy(chatboxTranscribeModel = id.trim()) }

    /** `low` / `medium` / `high`, or blank = no `reasoning_effort` sent. */
    fun setChatboxEffort(effort: String) = change { it.copy(chatboxEffort = effort.trim().lowercase()) }

    suspend fun testChatboxKey() = runDiagnostic(UiText.JOB_TEST_CHATBOX_KEY) {
        val call = testChatboxCall ?: return@runDiagnostic
        keyResult(call())
    }

    /** Tests the first saved Gemini key (key 1, else the next saved one); nothing is sent when no key is saved. */
    suspend fun testKey() {
        val slot = state.value.savedKeys.firstOrNull()?.slot ?: return
        runDiagnostic(UiText.JOB_TEST_GEMINI_KEY) { keyResult(testKeyCall(slot)) }
    }

    private suspend fun keyResult(result: AiResult<Unit>) {
        currentCoroutineContext().ensureActive()
        val text = when (val r = result) {
            is AiResult.Ok -> UiNotice(UiText.KEY_WORKS, "model" to (r.usage?.model?.let { " ($it)" } ?: ""))
            is AiResult.RateLimited -> UiNotice(UiText.KEY_RATE_LIMIT)
            is AiResult.Failed -> UiNotice(UiText.RESULT_DETAIL, "detail" to r.msg)
            is AiResult.Deferred -> UiNotice(UiText.RESULT_DETAIL, "detail" to r.instruction)
        }
        refreshUsage()
        report(text)
    }

    /** Settings → Test Gemini TTS: speaks one Burmese sentence and names the model that answered. */
    suspend fun testTts() = runDiagnostic(UiText.TEST_TTS) {
        val call = testTtsCall ?: return@runDiagnostic
        val result = call()
        currentCoroutineContext().ensureActive()
        var sample: String? = null
        val text = when (val r = result) {
            is AiResult.Ok -> {
                sample = timedAiStage(AiTimingStage.SAVE) { saveTtsSample(r.value) }
                UiNotice(if (sample != null) UiText.TTS_WORKS_PLAY else UiText.TTS_WORKS, "model" to (r.usage?.model?.let { " ($it)" } ?: ""))
            }
            is AiResult.RateLimited -> UiNotice(UiText.TTS_RATE_LIMIT, "detail" to (r.message.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""))
            is AiResult.Failed -> UiNotice(UiText.TTS_FAILED, "detail" to r.msg)
            is AiResult.Deferred -> UiNotice(UiText.RESULT_DETAIL, "detail" to r.instruction)
        }
        refreshUsage()
        report(text)
        _state.value = _state.value.copy(ttsSample = sample)
    }

    private suspend fun runDiagnostic(label: UiText, block: suspend () -> Unit) = coroutineScope {
        if (testJob != null) return@coroutineScope
        val run = GeminiDiagnosticRun(foregroundRunId(), label)
        testJob = coroutineContext.job
        _state.value = _state.value.copy(geminiTest = run, message = null, notice = null)
        try { withGeminiProgress(run.id) { block() } }
        finally {
            testJob = null
            _state.value = _state.value.copy(geminiTest = null)
        }
    }

    internal fun cancelGeminiTest(id: String) {
        if (_state.value.geminiTest?.id != id) return
        testJob?.cancel()
        report(UiNotice(UiText.JOB_CANCELLED))
    }

    suspend fun refreshUsage() {
        _state.value = _state.value.copy(usageToday = usage.today(), usageByKey = usage.todayByKey())
    }

    /** Reopening Settings after Self-test must show what the other settings model saved. */
    fun refresh() { _state.value = snapshot(message = settings.problem ?: models.problem).copy(geminiTest = _state.value.geminiTest) }

    /** The cap per run in tokens; null (or 0) = no cap. */
    fun setBudgetTokens(tokens: Long?) = change { it.copy(aiBudgetTokensPerRun = tokens?.takeIf { t -> t > 0 }) }

    /** A run above this many tokens must be started anyway. */
    fun setConfirmTokens(tokens: Long) = change { it.copy(aiConfirmTokensPerRun = tokens.takeIf { t -> t > 0 } ?: RunBudget.DEFAULT_CONFIRM_TOKENS) }

    fun setDefaultRatio(ratio: Ratio) = change { it.copy(defaultRatio = ratio) }

    fun setDefaultClipMs(ms: Long) = change { it.copy(defaultClipMs = ms) }

    fun setFfmpegPath(path: String?) {
        change { it.copy(ffmpegPath = path?.trim()?.ifEmpty { null }) }
        _state.value = _state.value.copy(ffmpegCheck = null, ffmpegNotice = null, ffmpegCheckWarn = false)
    }

    /**
     * ffmpeg version check: `-version` / `-filters` / `-encoders` of the configured ffmpeg (else the one on
     * PATH; on Android the bundled one) → version and overlay backend (libass, else the PNG fallback).
     */
    suspend fun checkFfmpeg() {
        val runner = ffmpegRunner ?: return
        val path = settings.state.value.ffmpegPath.takeUnless { tools.bundled } ?: tools.findFfmpeg()
        if (path == null) return showCheck(UiNotice(UiText.FFMPEG_SET_PATH), warn = true)
        showCheck(UiNotice(UiText.FFMPEG_CHECKING), warn = false)
        when (val r = FfmpegCheck.run(runner, path, path.substringBeforeLast('/', "."))) {
            is FfmpegCheck.Failed -> showCheck(UiNotice(UiText.RESULT_DETAIL, "detail" to r.message), warn = true)
            is FfmpegCheck.Ok -> showCheck(describeNotice(r.caps), warn = !r.caps.hasAss || !r.caps.hasLibx264)
        }
    }

    private fun showCheck(text: UiNotice, warn: Boolean) {
        _state.value = _state.value.copy(ffmpegCheck = text.text(UiLanguage.ENGLISH), ffmpegNotice = text, ffmpegCheckWarn = warn)
    }

    fun detectFfmpeg() {
        val found = tools.findFfmpeg() ?: return report(UiNotice(UiText.FFMPEG_NOT_FOUND))
        setFfmpegPath(found)
    }

    suspend fun browseFfmpeg() = picked(picker.pickFiles(UiText.CHOOSE_FFMPEG.text(language()))) { setFfmpegPath(it.first()) }

    fun setVlcPath(dir: String?) {
        val d = dir?.trim()?.ifEmpty { null }
        if (d != null && !tools.isVlcDir(d)) return report(UiNotice(UiText.VLC_DIR_INVALID, "dir" to d))
        change { it.copy(vlcPath = d) }
    }

    suspend fun browseVlc() = picked(picker.pickFolder(UiText.CHOOSE_VLC_FOLDER.text(language()))) { setVlcPath(it) }

    fun openVlcDownload() = done(urls.open(VLC_DOWNLOAD_URL).text(null))

    suspend fun addFonts() = picked(picker.pickFiles(UiText.ADD_FONTS_PICKER.text(language()), setOf("ttf", "otf"), multiple = true)) { fonts ->
        change { s -> s.copy(fontPaths = (s.fontPaths + fonts).distinct()) }
    }

    fun removeFont(path: String) = change { it.copy(fontPaths = it.fontPaths - path) }

    suspend fun browseModelsConfig() = picked(picker.pickFiles(UiText.CHOOSE_MODELS.text(language()), setOf("json"))) { setModelsConfigPath(it.first()) }

    fun setModelsConfigPath(path: String?) = change(note = UiNotice(UiText.MODEL_RESTART)) {
        it.copy(modelsConfigPath = path?.trim()?.ifEmpty { null })
    }

    private fun change(note: UiNotice? = null, edit: (AppSettings) -> AppSettings) = result(settings.update(edit), note)

    private fun result(result: PlatformResult<Unit>, ok: UiNotice?) {
        when (result) {
            is PlatformResult.Ok -> if (ok == null) done(null) else report(ok)
            is PlatformResult.Failed -> done(result.reason)
            is PlatformResult.Unsupported -> done(result.reason)
        }
    }

    private fun report(notice: UiNotice) = done(notice.text(UiLanguage.ENGLISH), notice)

    private fun <T> picked(result: PlatformResult<T?>, use: (T) -> Unit) {
        when (result) {
            is PlatformResult.Ok -> result.value?.takeUnless { it is List<*> && it.isEmpty() }?.let(use)
            is PlatformResult.Failed -> done(result.reason)
            is PlatformResult.Unsupported -> done(result.reason)
        }
    }

    private fun done(message: String?, notice: UiNotice? = null) {
        status.refreshKey()
        _state.value = snapshot(message, notice).copy(
            geminiTest = _state.value.geminiTest,
            usageToday = _state.value.usageToday,
            usageByKey = _state.value.usageByKey,
            ffmpegCheck = _state.value.ffmpegCheck,
            ffmpegNotice = _state.value.ffmpegNotice,
            ffmpegCheckWarn = _state.value.ffmpegCheckWarn,
        )
    }

    private fun refused(slot: Int, key: String?): Boolean =
        key?.trim()?.takeIf { it.isNotEmpty() }?.let { geminiKeys?.refused(KeySlot(slot, it)) } ?: false

    private fun snapshot(message: String?, notice: UiNotice? = null): SettingsUiState {
        val s = settings.state.value
        val key = secrets.get(SecretNames.GEMINI_API_KEY)
        val chatbox = secrets.get(SecretNames.CHATBOX_LICENSE_KEY)
        return SettingsUiState(
            chatboxKeyState = chatbox.toKeyState(),
            maskedChatboxKey = chatbox.getOrNull()?.takeIf { it.isNotBlank() }?.let { "••••" + it.takeLast(4) },
            settings = s,
            keyState = key.toKeyState(),
            maskedKey = key.getOrNull()?.takeIf { it.isNotBlank() }?.let { "••••" + it.takeLast(4) },
            keyRefused = refused(1, key.getOrNull()),
            moreKeys = (2..SecretNames.GEMINI_KEY_SLOTS).mapNotNull { slot ->
                secrets.get(SecretNames.geminiKey(slot)).getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { SavedGeminiKey(slot, "••••" + it.takeLast(4), refused(slot, it)) }
            },
            vlcDir = s.vlcPath?.takeIf(tools::isVlcDir) ?: tools.findVlc(),
            toolsBundled = tools.bundled,
            ffmpegFound = !tools.bundled || tools.findFfmpeg() != null,
            models = models,
            message = message,
            notice = notice,
        )
    }

    private fun PlatformResult<Unit>.text(ok: String?): String? = when (this) {
        is PlatformResult.Ok -> ok
        is PlatformResult.Failed -> reason
        is PlatformResult.Unsupported -> reason
    }

    companion object {
        /** One line for Settings → Tools. */
        fun describe(c: FfmpegCapabilities, language: UiLanguage = UiLanguage.ENGLISH): String = describeNotice(c).text(language)

        private fun describeNotice(c: FfmpegCapabilities): UiNotice {
            fun mark(ok: Boolean) = if (ok) "✓" else "✗"
            return UiNotice(UiText.FFMPEG_DESCRIPTION, "version" to c.version, "ass" to mark(c.hasAss),
                "x264" to mark(c.hasLibx264), "aac" to mark(c.hasAac),
                "overlays" to if (c.overlayBackend == OverlayBackend.LIBASS) "libass" else UiNotice(UiText.PNG_FALLBACK))
        }

        const val VLC_DOWNLOAD_URL = "https://www.videolan.org/vlc/"
        val CLIP_LENGTHS_MS = listOf(8_000L, 10_000L, 5_000L)
        /** The caps offered per run (tokens); the first is used when the cap is turned on. */
        val BUDGET_CHOICES = listOf(500_000L, 100_000L, 250_000L, 1_000_000L, 2_000_000L)
        /** The confirm lines offered (tokens); 300 k is the default. */
        val CONFIRM_CHOICES = listOf(100_000L, 300_000L, 600_000L, 1_000_000L)
    }
}
