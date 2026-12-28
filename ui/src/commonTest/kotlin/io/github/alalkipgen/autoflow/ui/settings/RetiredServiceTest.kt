package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.registry.AiService
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.SecretNames
import io.github.alalkipgen.autoflow.platform.SecureStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An install that used a removed AI service moves to Gemini and drops its saved key; Gemini keys stay. */
class RetiredServiceTest {
    private val fs = InMemoryFileSystem()
    private val oldKey = "chatbox.licenseKey"

    private fun load(json: String): SettingsStore {
        fs.createDirectories("/a")
        fs.writeDurably("/a/settings.json", json.encodeToByteArray())
        return SettingsStore(fs, "/a/settings.json")
    }

    @Test
    fun savedSettingsOfTheRemovedServiceBecomeGemini() {
        val settings = load(
            """{"textService":"chatbox","transcribeService":"chatbox","chatboxTextModel":"m-1",
               "chatboxTranscribeModel":"m-2","chatboxEffort":"high","uiLanguage":"my"}""",
        )
        assertNull(settings.problem)
        assertEquals(AiService.GEMINI, settings.state.value.textService)
        assertEquals("my", settings.state.value.uiLanguage, "other choices are kept")
        val saved = fs.read("/a/settings.json").decodeToString()
        assertFalse("chatbox" in saved, "rewritten without the old fields: $saved")
        assertEquals(AiService.GEMINI, SettingsStore(fs, "/a/settings.json").state.value.textService)
    }

    @Test
    fun manualAiStaysPicked() {
        val json = """{"textService":"manual","transcribeService":"chatbox"}"""
        val settings = load(json)
        assertNull(settings.problem)
        assertEquals(AiService.MANUAL, settings.state.value.textService)
        assertEquals(json, fs.read("/a/settings.json").decodeToString(), "nothing to migrate")
    }

    @Test
    fun theOldKeyIsRemovedAndGeminiKeysAreNot() {
        val secrets = MemorySecureStorage()
        secrets.values[oldKey] = "old-license"
        (1..SecretNames.GEMINI_KEY_SLOTS).forEach { secrets.values[SecretNames.geminiKey(it)] = "gemini-$it" }
        removeRetiredSecrets(secrets)
        assertFalse(oldKey in secrets.values)
        assertEquals((1..SecretNames.GEMINI_KEY_SLOTS).map { "gemini-$it" }, (1..SecretNames.GEMINI_KEY_SLOTS).map { secrets.values[SecretNames.geminiKey(it)] })
    }

    @Test
    fun nothingHappensWhenTheOldKeyCannotBeReadOrIsAbsent() {
        val removed = mutableListOf<String>()
        fun storage(answer: PlatformResult<String?>) = object : SecureStorage {
            override fun get(name: String): PlatformResult<String?> = answer
            override fun put(name: String, value: String): PlatformResult<Unit> = PlatformResult.Ok(Unit)
            override fun remove(name: String): PlatformResult<Unit> { removed += name; return PlatformResult.Ok(Unit) }
        }
        listOf(PlatformResult.Ok(null), PlatformResult.Ok(""), PlatformResult.Unsupported("needs Windows"), PlatformResult.Failed("cannot decrypt"))
            .forEach { removeRetiredSecrets(storage(it)) }
        assertEquals(emptyList(), removed)

        val throwing = object : SecureStorage by MemorySecureStorage() {
            override fun get(name: String): PlatformResult<String?> = error("broken store")
        }
        removeRetiredSecrets(throwing)
        assertTrue(removed.isEmpty())
    }
}
