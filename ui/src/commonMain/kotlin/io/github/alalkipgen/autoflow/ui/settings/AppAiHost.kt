package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ai.registry.AiHost
import io.github.alalkipgen.autoflow.ai.registry.CapabilityRouter
import io.github.alalkipgen.autoflow.ai.registry.Engine
import io.github.alalkipgen.autoflow.platform.Clipboard
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.SecretNames
import io.github.alalkipgen.autoflow.platform.SecureStorage
import io.github.alalkipgen.autoflow.platform.UrlOpener
import io.github.alalkipgen.autoflow.platform.getOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine

/** [AiHost] from the app's settings and :platform services. The key is read from SecureStorage on every call. */
class AppAiHost(
    private val settings: SettingsStore,
    private val secrets: SecureStorage,
    private val clipboard: Clipboard,
    private val urls: UrlOpener,
    /** Edge voices: mp3 → WAV with ffmpeg; null = cannot decode here. */
    private val mp3Decoder: (suspend (ByteArray) -> ByteArray?)? = null,
    /** On-device voices: a voice id → the loaded voice; null until it is downloaded. */
    private val voices: ((String) -> io.github.alalkipgen.autoflow.core.ondevice.OnDeviceVoice?)? = null,
) : AiHost {
    override suspend fun apiKey(): String? = secrets.get(SecretNames.GEMINI_API_KEY).getOrNull()?.takeIf { it.isNotBlank() }

    /** Every Gemini key slot from one read of secure storage (one decryption a request); unreadable = none. */
    override suspend fun apiKeys(): List<String?> {
        val names = (1..SecretNames.GEMINI_KEY_SLOTS).map(SecretNames::geminiKey)
        val read = secrets.getAll(names).getOrNull().orEmpty()
        return names.map { read[it]?.takeIf { k -> k.isNotBlank() } }
    }

    override fun copyToClipboard(text: String) {
        clipboard.copyText(text)
    }

    override fun openUrl(url: String) {
        urls.open(url)
    }

    override suspend fun mp3ToWav(mp3: ByteArray): ByteArray? = mp3Decoder?.invoke(mp3)

    override fun onDeviceVoice(id: String): io.github.alalkipgen.autoflow.core.ondevice.OnDeviceVoice? = voices?.invoke(id)

    override fun textService(): String = settings.state.value.textService

    override fun transcribeService(): String = settings.state.value.transcribeService

    override suspend fun chatboxKey(): String? = secrets.get(SecretNames.CHATBOX_LICENSE_KEY).getOrNull()?.takeIf { it.isNotBlank() }

    override fun chatboxTextModel(): String? = settings.state.value.chatboxTextModel.takeIf { it.isNotBlank() }

    override fun chatboxTranscribeModel(): String? = settings.state.value.chatboxTranscribeModel.takeIf { it.isNotBlank() }

    override fun chatboxEffort(): String? = settings.state.value.chatboxEffort.takeIf { it.isNotBlank() }
}

enum class KeyState { SET, MISSING, UNREADABLE, UNSUPPORTED }

/** Key 1's state, or SET when only another Gemini key (2–5) is saved: the calls use that one. */
fun SecureStorage.geminiKeyState(): KeyState {
    val first = get(SecretNames.GEMINI_API_KEY).toKeyState()
    if (first == KeyState.SET || first == KeyState.UNSUPPORTED) return first
    val other = (2..SecretNames.GEMINI_KEY_SLOTS).any { get(SecretNames.geminiKey(it)).toKeyState() == KeyState.SET }
    return if (other) KeyState.SET else first
}

/**
 * Settings' one API keys row: SET when any Gemini key or the Chatbox AI key is saved; else UNREADABLE when either
 * cannot be read; else the Gemini state. [chatbox] is null when Chatbox AI is not offered.
 */
internal fun apiKeysState(gemini: KeyState, chatbox: KeyState?): KeyState = when {
    gemini == KeyState.SET || chatbox == KeyState.SET -> KeyState.SET
    gemini == KeyState.UNREADABLE || chatbox == KeyState.UNREADABLE -> KeyState.UNREADABLE
    else -> gemini
}

fun SecureStorage.chatboxKeyState(): KeyState = get(SecretNames.CHATBOX_LICENSE_KEY).toKeyState()

internal fun PlatformResult<String?>.toKeyState(): KeyState = when (this) {
    is PlatformResult.Ok -> if (value.isNullOrBlank()) KeyState.MISSING else KeyState.SET
    is PlatformResult.Failed -> KeyState.UNREADABLE
    is PlatformResult.Unsupported -> KeyState.UNSUPPORTED
}

/**
 * Home's AI line: null while AI calls can run — the Chatbox AI key when Settings sends text or Transcribe there
 * ([chatbox] = its key state), and a Gemini key when either still goes to Gemini ([gemini]) — so Home shows nothing;
 * otherwise the provider state (no key, Windows-only key storage) as a warning that opens Settings.
 * "Flow ● Manual" is never shown: Flow is always manual.
 */
fun providerWarning(key: KeyState, language: UiLanguage = UiLanguage.ENGLISH, chatbox: KeyState? = null, gemini: Boolean = chatbox == null): String? = when {
    chatbox != null && chatbox != KeyState.SET -> UiText.AI_CHATBOX_NO_KEY.text(language)
    !gemini || key == KeyState.SET -> null
    key == KeyState.UNSUPPORTED -> UiText.AI_WINDOWS.text(language)
    else -> UiText.AI_NO_KEY.text(language)
}

/** Live AI provider warning for Home. Call [refreshKey] after the key is saved or removed. */
class ProviderStatusModel(private val settings: SettingsStore, private val secrets: SecureStorage) {
    private val key = MutableStateFlow(secrets.geminiKeyState())
    private val chatbox = MutableStateFlow(secrets.chatboxKeyState())

    /** Home's AI warning ([providerWarning]); null while AI is ready. */
    val warning: Flow<String?> = combine(settings.state, key, chatbox) { s, k, c -> warningText(s, k, c) }

    fun currentWarning(): String? = warningText(settings.state.value, key.value, chatbox.value)

    private fun warningText(s: AppSettings, k: KeyState, c: KeyState): String? {
        val engines = listOf(CapabilityRouter.textEngine(s.textService), CapabilityRouter.transcribeEngine(s.transcribeService))
        return providerWarning(k, UiLanguage.fromCode(s.uiLanguage), c.takeIf { Engine.CHATBOX in engines }, gemini = Engine.GEMINI in engines)
    }

    fun refreshKey() {
        key.value = secrets.geminiKeyState()
        chatbox.value = secrets.chatboxKeyState()
    }
}
