package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import io.github.alalkipgen.autoflow.platform.PlatformResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** App-wide settings in `~/.autoflow/settings.json`. Never holds the API key (that is SecureStorage, D-19). */
@Serializable
data class AppSettings(
    val schemaVersion: Int = 1,
    /** UI preference only; old/unknown settings use English. Never written to project.json. */
    val uiLanguage: String = "en",
    /** First run uses offline fakes; the user switches to Real after saving and testing a key. */
    val useFakeProviders: Boolean = true,
    val ffmpegPath: String? = null,
    /** VLC 3.x folder (D-16); null = auto-detect. */
    val vlcPath: String? = null,
    val fontPaths: List<String> = emptyList(),
    /** Used instead of the bundled `config/models.json` when set; read at start-up. */
    val modelsConfigPath: String? = null,
    val defaultRatio: Ratio = Ratio.R9_16,
    val defaultClipMs: Long = 8_000,
    /** Parent folder used for the last new project; the Dashboard suggests it next time. */
    val projectsDir: String? = null,
    /** Self-test → "Preview features": flag key (`studioV2`, `labs.speakerDub`, …) → on / off over `config/features.json` (D-41). */
    val featureOverrides: Map<String, Boolean> = emptyMap(),
    /** F-4 (D-93): `gemini` or `chatbox` — who answers Script, Translate, Shorten and Storyboard calls. */
    val textService: String = "gemini",
    /** F-4: `gemini` or `chatbox` — who answers Transcribe (audio) calls. */
    val transcribeService: String = "gemini",
    /** D-109: the Chatbox AI model picked for text calls (tried before models.json's `chatbox.text`); blank = none. */
    val chatboxTextModel: String = "",
    /** D-109: the Chatbox AI model picked for Transcribe (before `chatbox.transcribe`); blank = none. */
    val chatboxTranscribeModel: String = "",
    /** D-109: Chatbox AI `reasoning_effort`: `low`, `medium`, `high`; blank = none sent (the model's own). */
    val chatboxEffort: String = "",
    /** P13-6 (next-level §6.10): a run stops before the request that would pass this many tokens; null = no cap (the default, Q-57). */
    val aiBudgetTokensPerRun: Long? = null,
    /** P13-6 (§6.10 `ai.confirmTokensPerRun`): a run whose estimate's high end passes this must be started anyway. */
    val aiConfirmTokensPerRun: Long = RunBudget.DEFAULT_CONFIRM_TOKENS,
) {
    /** The budget per run of Settings → AI (§6.10); a cap or line of 0 or less counts as none / the default. */
    fun budget(): RunBudget = RunBudget(aiBudgetTokensPerRun?.takeIf { it > 0 },
        aiConfirmTokensPerRun.takeIf { it > 0 } ?: RunBudget.DEFAULT_CONFIRM_TOKENS)
}

/**
 * Loads and saves [AppSettings]. Missing file = defaults. An unreadable file also gives defaults, sets [problem] and is
 * left untouched until the next change replaces it. Saves go to `.tmp`, then an atomic rename. Call from one thread
 * (the UI thread).
 */
class SettingsStore(private val fs: FileSystem, private val path: String) {
    private val _state: MutableStateFlow<AppSettings>
    val state: StateFlow<AppSettings>

    var problem: String? = null
        private set

    init {
        _state = MutableStateFlow(read())
        state = _state.asStateFlow()
    }

    fun update(change: (AppSettings) -> AppSettings): PlatformResult<Unit> {
        val next = change(_state.value)
        if (next == _state.value) return PlatformResult.Ok(Unit)
        return try {
            val dir = path.substringBeforeLast('/', "")
            if (dir.isNotEmpty()) fs.createDirectories(dir)
            fs.writeDurably("$path.tmp", json.encodeToString(AppSettings.serializer(), next).encodeToByteArray())
            fs.atomicMove("$path.tmp", path)
            _state.value = next
            problem = null
            PlatformResult.Ok(Unit)
        } catch (e: Exception) {
            PlatformResult.Failed("Cannot save settings: ${e.message ?: e::class.simpleName}")
        }
    }

    private fun read(): AppSettings = try {
        if (fs.exists(path)) json.decodeFromString(AppSettings.serializer(), fs.read(path).decodeToString()) else AppSettings()
    } catch (e: Exception) {
        problem = "settings.json could not be read, so defaults are used: ${e.message ?: e::class.simpleName}"
        AppSettings()
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = true; prettyPrint = true }
    }
}
