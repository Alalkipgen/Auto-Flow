package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.config.TextModels
import io.github.alalkipgen.autoflow.ai.config.TtsCandidate
import io.github.alalkipgen.autoflow.ai.config.TtsModels
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.platform.SecretNames
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** One button, one report — keys, Edge, models, storage, ffmpeg; a key is never written in it. */
class CheckEverythingTest {
    private class FreeFs(val inner: InMemoryFileSystem = InMemoryFileSystem(), var free: Long? = 50_000_000_000L) : FileSystem by inner {
        override fun freeBytes(path: String): Long? = free
    }

    private val fs = FreeFs()
    private val settings = SettingsStore(fs, "/app/settings.json")
    private val secrets = MemorySecureStorage()
    private val tools = FakeTools(ffmpeg = "/usr/bin/ffmpeg")
    private val config = ModelConfig(text = TextModels(listOf("text-a", "text-b")), tts = TtsModels(listOf(TtsCandidate("tts-a", langs = listOf("my")))))
    private var models = LoadedModelConfig(config, "{}", LoadedModelConfig.BUNDLED, null)
    private val calls = mutableListOf<String>()
    private var gemini: AiResult<Unit> = AiResult.Ok(Unit, Usage("text-a", 1, 10))
    private var edge: AiResult<ByteArray> = AiResult.Ok(ByteArray(4))

    private fun check(chatbox: Boolean = true) = CheckEverything(settings, secrets, models, fs, { listOf("/app", "/projects") }, tools,
        geminiKey = { slot -> calls += if (slot == 1) "gemini" else "gemini-$slot"; gemini },
        chatboxKey = if (chatbox) ({ calls += "chatbox"; AiResult.Ok(Unit) }) else null,
        edgeVoice = { calls += "edge"; edge })

    private fun List<CheckRow>.status(id: String) = first { it.id == id }.status
    private fun List<CheckRow>.detail(id: String) = first { it.id == id }.detail.text(UiLanguage.ENGLISH)

    @Test
    fun theReportListsEveryCheckAndNeverAKey() = runTest {
        secrets.put(SecretNames.GEMINI_API_KEY, "AIza-secret")
        val rows = check().run()
        assertEquals(listOf("gemini", "chatbox", "edge", "models", "storage-0", "storage-1", "ffmpeg"), rows.map { it.id })
        assertEquals(CheckStatus.SKIPPED, rows.status("chatbox"), "no Chatbox AI key saved")
        assertTrue(rows.none { "AIza-secret" in it.detail.text(UiLanguage.ENGLISH) }, "never a key in the report")
    }

    @Test
    fun asksEachSavedKeyAndEdgeOnce() = runTest {
        secrets.put(SecretNames.GEMINI_API_KEY, "k")
        val rows = check().run()
        assertEquals(listOf("gemini", "edge"), calls, "no Chatbox AI key saved = not asked")
        assertEquals(CheckStatus.OK, rows.status("gemini"))
        assertEquals("Key works (text-a)", rows.detail("gemini"))
        assertEquals(CheckStatus.SKIPPED, rows.status("chatbox"))
        assertEquals(CheckStatus.OK, rows.status("edge"))
        assertEquals("${LoadedModelConfig.BUNDLED} · text: text-a · voice: tts-a", rows.detail("models"))
        assertEquals(CheckStatus.OK, rows.status("storage-0"))
        assertEquals("50.0 GB free · /app", rows.detail("storage-0"))
        assertEquals(CheckEverything.PROBE, fs.read("/app/${CheckEverything.PROBE}").decodeToString(), "the app folder is written to")
        assertFalse(fs.exists("/projects/${CheckEverything.PROBE}"), "nothing is left in the projects folder")
        assertEquals(CheckStatus.OK, rows.status("ffmpeg"))
        assertFalse(check(chatbox = false).run().any { it.id == "chatbox" })
    }

    @Test
    fun everySavedGeminiKeyIsAskedNotOnlyKeyOne() = runTest {
        secrets.put(SecretNames.geminiKey(2), "AIza-second")
        val only2 = check(chatbox = false).run()
        assertEquals(listOf("gemini-2", "edge"), calls, "key 2 alone is still asked")
        assertEquals(listOf("gemini-2", "edge"), only2.map { it.id }.take(2))
        assertEquals(CheckStatus.OK, only2.status("gemini-2"))
        assertEquals("Key 2 · Key works (text-a)", only2.detail("gemini-2"))

        calls.clear()
        secrets.put(SecretNames.GEMINI_API_KEY, "AIza-first")
        secrets.put(SecretNames.geminiKey(4), "AIza-fourth")
        gemini = AiResult.Failed("http_400", "API key not valid")
        val three = check(chatbox = false).run()
        assertEquals(listOf("gemini", "gemini-2", "gemini-4", "edge"), calls, "each saved key once, in order")
        assertEquals(listOf("gemini", "gemini-2", "gemini-4"), three.map { it.id }.take(3))
        assertEquals("Key 1 · API key not valid", three.detail("gemini"))
        assertEquals(CheckStatus.FAIL, three.status("gemini-4"))
        assertTrue(three.none { "AIza" in it.detail.text(UiLanguage.ENGLISH) }, "never a key in the report")
    }

    @Test
    fun problemsAreFlagged() = runTest {
        secrets.put(SecretNames.GEMINI_API_KEY, "k")
        gemini = AiResult.Ok(Unit, Usage("text-b", 2, 10))
        edge = AiResult.Failed("http_403", "Edge said 403")
        models = LoadedModelConfig(config, "{}", "/mine/models.json", "models.json: no text model")
        fs.free = 300_000_000L
        tools.ffmpeg = null
        val rows = check().run()
        assertEquals(CheckStatus.WARN, rows.status("gemini"))
        assertEquals("Key works, but text-a did not answer; text-b did. Check models.json.", rows.detail("gemini"))
        assertEquals(CheckStatus.FAIL, rows.status("edge"))
        assertEquals(CheckStatus.WARN, rows.status("models"))
        assertEquals(CheckStatus.FAIL, rows.status("storage-0"))
        assertEquals("300 MB free · /app", rows.detail("storage-0"))
        assertEquals(CheckStatus.FAIL, rows.status("ffmpeg"))

        gemini = AiResult.Failed("http_400", "API key not valid")
        fs.free = 1_500_000_000L
        val again = check().run()
        assertEquals(CheckStatus.FAIL, again.status("gemini"))
        assertEquals(CheckStatus.WARN, again.status("storage-0"))
        fs.free = null
        assertEquals(CheckStatus.SKIPPED, check().run().status("storage-1"))
    }

    @Test
    fun theReportIsKeptAndOneRunAtATime() = runTest {
        val c = check()
        assertTrue(c.report.value.rows.isEmpty())
        c.runAll()
        assertFalse(c.report.value.running)
        assertEquals(UiText.CHECK_GEMINI_KEY, c.report.value.rows.first().label)
    }

    @Test
    fun onDeviceModelsAreOptionalAndNeverFetchedByTheCheck() = runTest {
        val sha = "a".repeat(64)
        val asr = OnDeviceModel("asr", OnDeviceModel.ASR, "SenseVoice", files = listOf(ModelFile("m.onnx", "https://x/m", 4, sha)))
        val vad = OnDeviceModel("vad", OnDeviceModel.VAD, "Silero VAD", files = listOf(ModelFile("v.onnx", "https://x/v", 2, sha)))
        models = LoadedModelConfig(config.copy(onDevice = OnDeviceCatalog("sherpa-onnx", listOf(asr, vad))), "{}", LoadedModelConfig.BUNDLED, null)
        val fetched = mutableListOf<String>()
        val files = object : ModelFiles {
            override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
                fetched += url; fs.writeDurably(to, ByteArray(bytes.toInt())); return ModelFetch.Done
            }
            override fun deleteDir(dir: String) = true
        }
        val store = OnDeviceModelStore(fs, "/app/models", files)
        fun rows() = CheckEverything(settings, secrets, models, fs, { listOf("/app") }, tools, geminiKey = { gemini }, onDevice = store)

        val missing = rows().run()
        assertEquals(listOf("gemini", "models", "on-device", "storage-0", "ffmpeg"), missing.map { it.id })
        assertEquals(CheckStatus.SKIPPED, missing.status("on-device"))
        assertTrue("optional" in missing.detail("on-device"))
        assertEquals(emptyList(), fetched)

        store.fetch(asr)
        assertEquals(CheckStatus.WARN, rows().run().status("on-device"))
        store.fetch(vad)
        assertEquals("Ready: SenseVoice, Silero VAD (0 MB)", rows().run().detail("on-device"))
        assertEquals(CheckStatus.OK, rows().run().status("on-device"))
        assertTrue(check().run().none { it.id == "on-device" }, "no store (a build without the engine) = no row")
    }
}
