package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.config.RemoteModelConfig
import io.github.alalkipgen.autoflow.ai.config.WebGet
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

/** M-1 (D-194 §5): the repo's models.json — once a day, last good kept, the user's file and fakes untouched. */
class RemoteModelsTest {
    private val fs = InMemoryFileSystem()
    private val settings = SettingsStore(fs, "/a/settings.json")
    private var answer: String? = GOOD
    private var calls = 0
    private val web = WebGet { url, max ->
        calls++
        assertEquals(RemoteModelConfig.URL, url)
        assertEquals(RemoteModelConfig.MAX_BYTES, max)
        answer
    }
    private var now = 1_000_000L

    private fun remote(build: String = "v1", get: WebGet? = web) = RemoteModels(fs, "/a", settings, get, build) { now }

    @Test
    fun nothingIsFetchedInFakeModeWithTheUsersFileOrWithoutNetwork() = runTest {
        assertEquals(RemoteModels.Check.SKIPPED, remote().checkIfDue(), "fake mode is offline")
        settings.update { it.copy(useFakeProviders = false, modelsConfigPath = "/mine/models.json") }
        assertEquals(RemoteModels.Check.SKIPPED, remote().checkIfDue(), "the user's own file wins")
        settings.update { it.copy(modelsConfigPath = null) }
        assertEquals(RemoteModels.Check.SKIPPED, remote(get = null).checkIfDue(), "tests and CI bind no WebGet")
        assertEquals(0, calls)
    }

    @Test
    fun aGoodFileIsKeptAndCheckedOnceADay() = runTest {
        settings.update { it.copy(useFakeProviders = false) }
        val r = remote()
        assertNull(r.lastGood())
        assertEquals(RemoteModels.Check.SAVED, r.checkIfDue())
        assertEquals(GOOD, r.lastGood())
        now += RemoteModelConfig.CHECK_EVERY_MS - 1
        assertEquals(RemoteModels.Check.NOT_DUE, r.checkIfDue())
        assertEquals(1, calls)

        now += 1
        answer = GOOD.replace("text-a", "text-b")
        assertEquals(RemoteModels.Check.SAVED, r.checkIfDue())
        assertEquals(answer, r.lastGood())
        assertEquals(listOf("text-b"), loadModelConfig(fs, null, r.lastGood()) { BUNDLED }.config.text.candidates)
    }

    @Test
    fun aBadOrMissingAnswerKeepsTheLastGoodCopy() = runTest {
        settings.update { it.copy(useFakeProviders = false) }
        val r = remote()
        r.checkIfDue()
        now += RemoteModelConfig.CHECK_EVERY_MS
        answer = GOOD.replace("text-a", "https://evil.example.com/x")
        assertEquals(RemoteModels.Check.REJECTED, r.checkIfDue())
        assertEquals(GOOD, r.lastGood())

        now += RemoteModelConfig.CHECK_EVERY_MS
        answer = null
        assertEquals(RemoteModels.Check.OFFLINE, r.checkIfDue())
        assertEquals(RemoteModels.Check.OFFLINE, r.checkIfDue(), "offline is retried at the next start")
        assertEquals(GOOD, r.lastGood())
    }

    @Test
    fun anAppUpdateStartsFromItsOwnBundledFile() = runTest {
        settings.update { it.copy(useFakeProviders = false) }
        remote("v1").checkIfDue()
        val updated = remote("v2")
        assertNull(updated.lastGood(), "fetched by another build")
        assertEquals(RemoteModels.Check.SAVED, updated.checkIfDue(), "due at once after the update")
        assertEquals(GOOD, updated.lastGood())
    }

    @Test
    fun loadOrderIsTheUsersFileThenGitHubThenBundled() {
        fs.createDirectories("/mine")
        fs.writeDurably("/mine/models.json", GOOD.replace("text-a", "mine").encodeToByteArray())
        assertEquals(listOf("mine"), loadModelConfig(fs, "/mine/models.json", GOOD) { BUNDLED }.config.text.candidates)
        val remote = loadModelConfig(fs, null, GOOD) { BUNDLED }
        assertEquals(LoadedModelConfig.REMOTE, remote.source)
        assertEquals(listOf("text-a"), remote.config.text.candidates)
        val broken = loadModelConfig(fs, "/mine/missing.json", GOOD) { BUNDLED }
        assertEquals(LoadedModelConfig.REMOTE, broken.source)
        assertEquals(true, broken.problem?.endsWith("using the GitHub models.json"))
        val bundled = loadModelConfig(fs, null, null) { BUNDLED }
        assertEquals(LoadedModelConfig.BUNDLED, bundled.source)
        assertEquals(listOf("bundled"), bundled.config.text.candidates)
    }

    private companion object {
        const val GOOD = """{"text": {"candidates": ["text-a"]}, "tts": {"candidates": [{"id": "tts-a", "langs": ["my"]}]}}"""
        const val BUNDLED = """{"text": {"candidates": ["bundled"]}, "tts": {"candidates": [{"id": "tts-a", "langs": ["my"]}]}}"""
    }
}
