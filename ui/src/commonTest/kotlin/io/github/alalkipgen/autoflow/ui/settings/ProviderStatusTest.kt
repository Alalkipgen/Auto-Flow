package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.SecretNames
import io.github.alalkipgen.autoflow.platform.SecureStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class ProviderStatusTest {
    private val fs = InMemoryFileSystem()

    @Test
    fun hostSendsTextAndTranscribeWhereSettingsSay() = runTest {
        val settings = SettingsStore(fs, "/c/settings.json")
        val secrets = MemorySecureStorage()
        val host = AppAiHost(settings, secrets, { PlatformResult.Ok(Unit) }, { PlatformResult.Ok(Unit) })
        assertEquals("gemini", host.textService())
        assertEquals("gemini", host.transcribeService())
        assertNull(host.chatboxKey())
        secrets.put(SecretNames.CHATBOX_LICENSE_KEY, "LIC")
        settings.update { it.copy(textService = "chatbox") }
        assertEquals("chatbox", host.textService())
        assertEquals("gemini", host.transcribeService())
        assertEquals("LIC", host.chatboxKey())
        val status = ProviderStatusModel(settings, secrets)
        assertEquals("Gemini API ● No key", status.currentWarning(), "Transcribe still goes to Gemini, which has no key")
        settings.update { it.copy(transcribeService = "chatbox") }
        assertNull(status.currentWarning(), "the Chatbox key is set and nothing goes to Gemini")
        secrets.remove(SecretNames.CHATBOX_LICENSE_KEY)
        status.refreshKey()
        assertEquals("Chatbox AI ● No key", status.warning.first())
    }

    /** Home shows an AI line only when AI cannot run as set up — never "Flow ● Manual". */
    @Test
    fun homeWarningOnlyWhenAiIsNotReady() = runTest {
        val settings = SettingsStore(fs, "/d/settings.json")
        val secrets = MemorySecureStorage()
        val model = ProviderStatusModel(settings, secrets)
        assertEquals("Gemini API ● No key", model.warning.first(), "a fresh install asks for a key")

        secrets.put(SecretNames.GEMINI_API_KEY, "test-key-not-real")
        model.refreshKey()
        assertNull(model.warning.first())
        assertNull(model.currentWarning())

        settings.update { it.copy(textService = "chatbox") }
        assertEquals("Chatbox AI ● No key", model.warning.first())
        secrets.put(SecretNames.CHATBOX_LICENSE_KEY, "LIC")
        model.refreshKey()
        assertNull(model.warning.first())

        // Text on Gemini, Transcribe on Chatbox AI without its key: Home says so.
        settings.update { it.copy(textService = "gemini", transcribeService = "chatbox") }
        secrets.remove(SecretNames.CHATBOX_LICENSE_KEY)
        model.refreshKey()
        assertEquals("Chatbox AI ● No key", model.warning.first())

        assertEquals("Gemini API ● Windows only", providerWarning(MemorySecureStorage(unsupported = true).geminiKeyState()))
        assertEquals("Gemini API ● Key မရှိ", providerWarning(KeyState.UNREADABLE, io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.BURMESE))
    }

    /** Settings' API keys row: Saved when any Gemini key or the Chatbox AI key (when offered) is saved. */
    @Test
    fun apiKeysStateIsSavedWhenAnyKeyIs() {
        val set = KeyState.SET
        val missing = KeyState.MISSING
        val unreadable = KeyState.UNREADABLE
        val unsupported = KeyState.UNSUPPORTED
        listOf(
            Triple(set, null, set), Triple(missing, set, set), Triple(missing, missing, missing), Triple(missing, null, missing),
            Triple(unreadable, missing, unreadable), Triple(missing, unreadable, unreadable), Triple(unsupported, unsupported, unsupported),
        ).forEach { (gemini, chatbox, want) -> assertEquals(want, apiKeysState(gemini, chatbox), "$gemini, $chatbox") }
    }

    /** Settings counts the Gemini keys by Home's rule: any saved key (1–5) is SET. */
    @Test
    fun settingsGeminiKeysStateMatchesHome() {
        val unreadable = object : SecureStorage {
            override fun get(name: String): PlatformResult<String?> = PlatformResult.Failed("cannot decrypt")
            override fun put(name: String, value: String): PlatformResult<Unit> = PlatformResult.Failed("cannot encrypt")
            override fun remove(name: String): PlatformResult<Unit> = PlatformResult.Ok(Unit)
        }
        val storages = mapOf(
            "none" to MemorySecureStorage(),
            "only key 1" to MemorySecureStorage().apply { values[SecretNames.GEMINI_API_KEY] = "first-key-0001" },
            "only key 2" to MemorySecureStorage().apply { values[SecretNames.geminiKey(2)] = "second-key-0002" },
            "unreadable" to unreadable,
            "unsupported" to MemorySecureStorage(unsupported = true),
        )
        val settings = SettingsStore(fs, "/e/settings.json")
        storages.forEach { (name, secrets) ->
            val model = SettingsModel(settings, secrets, ProviderStatusModel(settings, secrets), UsageCounter(fs, "/e/usage.json"),
                loadModelConfig(fs, null) { TEST_MODELS_JSON }, FakeTools(), FakePicker(), { PlatformResult.Ok(Unit) }, { AiResult.Ok(Unit) })
            assertEquals(secrets.geminiKeyState(), model.state.value.geminiKeysState, name)
        }
        assertEquals(KeyState.SET, MemorySecureStorage().apply { values[SecretNames.geminiKey(2)] = "k-2" }.geminiKeyState())
    }

    @Test
    fun hostReadsTheKeyFromSecureStorage() = runTest {
        val settings = SettingsStore(fs, "/a/settings.json")
        val secrets = MemorySecureStorage()
        val copied = mutableListOf<String>()
        val opened = mutableListOf<String>()
        val host = AppAiHost(settings, secrets, { copied += it; PlatformResult.Ok(Unit) }, { opened += it; PlatformResult.Ok(Unit) })
        assertNull(host.apiKey())
        secrets.put(SecretNames.GEMINI_API_KEY, "test-key-not-real")
        assertEquals("test-key-not-real", host.apiKey())
        host.copyToClipboard("prompt")
        host.openUrl("https://aistudio.google.com/")
        assertEquals(listOf("prompt"), copied)
        assertEquals(listOf("https://aistudio.google.com/"), opened)
    }

    /** The five Gemini key slots come from one read of secure storage, not five. */
    @Test
    fun theGeminiKeysAreReadInOneGo() = runTest {
        val settings = SettingsStore(fs, "/c/settings.json")
        val memory = MemorySecureStorage()
        memory.put(SecretNames.geminiKey(1), "k1")
        memory.put(SecretNames.geminiKey(4), " ")
        memory.put(SecretNames.geminiKey(5), "k5")
        var singles = 0
        var batches = 0
        val counting = object : SecureStorage by memory {
            override fun get(name: String): PlatformResult<String?> { singles++; return memory.get(name) }
            override fun getAll(names: List<String>): PlatformResult<Map<String, String?>> { batches++; return memory.getAll(names) }
        }
        val host = AppAiHost(settings, counting, { PlatformResult.Ok(Unit) }, { PlatformResult.Ok(Unit) })
        assertEquals(listOf("k1", null, null, null, "k5"), host.apiKeys(), "a blank slot is no key")
        assertEquals(1 to 0, batches to singles)
        val unreadable = object : SecureStorage by memory {
            override fun getAll(names: List<String>): PlatformResult<Map<String, String?>> = PlatformResult.Failed("cannot decrypt")
        }
        assertEquals(List(5) { null }, AppAiHost(settings, unreadable, { PlatformResult.Ok(Unit) }, { PlatformResult.Ok(Unit) }).apiKeys())
    }
}
