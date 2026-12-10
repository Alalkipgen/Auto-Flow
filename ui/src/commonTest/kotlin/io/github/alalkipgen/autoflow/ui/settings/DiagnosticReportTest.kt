package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.config.TextModels
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.platform.Clipboard
import io.github.alalkipgen.autoflow.platform.FileShare
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.SecretNames
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/** One plain report of this install — and never a key, wherever one shows up. */
class DiagnosticReportTest {
    private val fs = InMemoryFileSystem()
    private val settings = SettingsStore(fs, "/app/settings.json")
    private val secrets = MemorySecureStorage()
    private val models = LoadedModelConfig(ModelConfig(text = TextModels(listOf("text-a", "text-b"))), "{}", LoadedModelConfig.BUNDLED, null)
    private val copied = mutableListOf<String>()
    private val shared = mutableListOf<String>()
    private var phone = true
    private val share = object : FileShare {
        override fun open(path: String, mime: String) = PlatformResult.Ok(Unit)
        override fun share(path: String, mime: String, title: String): PlatformResult<Unit> { shared += "share $path"; return PlatformResult.Ok(Unit) }
        override val sharesFiles: Boolean get() = phone
        override fun openFolder(path: String): PlatformResult<Unit> { shared += "folder $path"; return PlatformResult.Ok(Unit) }
    }
    private val clock = object : Clock { override fun now() = Instant.parse("2026-12-02T17:45:30Z") }
    private val key = "AIzaSyD-thisIsTheUsersOwnKey123"
    private var jobs = listOf(
        AiJob("j1", AiJobKind.MEDIA_TRANSCRIBE, "/p/S.autoflow", items = listOf("k3"), state = AiJobState.FAILED, initialItemCount = 4,
            error = "Gemini: API key not valid https://generativelanguage.googleapis.com/x?key=$key"),
    )
    private val check = CheckEverything(settings, secrets, models, fs, { listOf("/app") }, FakeTools(ffmpeg = "/bin/ffmpeg"), { AiResult.Ok(Unit) })

    private fun report() = DiagnosticReport(settings, secrets, models, fs, "/app", FakeTools(ffmpeg = "/bin/ffmpeg"), AppInfo("1.0.0 (abc1234)", system = "Linux 6.1 (amd64)"),
        UsageCounter(fs, "/app/usage.json"), check, { jobs }, { setOf("text-a") }, Clipboard { copied += it; PlatformResult.Ok(Unit) }, share, clock)

    @Test
    fun theReportSaysWhatMattersAndNeverAKey() = runTest {
        secrets.put(SecretNames.GEMINI_API_KEY, key)
        secrets.put(SecretNames.CHATBOX_LICENSE_KEY, "cb-license-9876")
        jobs = jobs + AiJob("j2", AiJobKind.TTS_ALL, "/p/R.autoflow", state = AiJobState.DONE, initialItemCount = 2, error = "cb-license-9876 refused",
            tokens = io.github.alalkipgen.autoflow.core.recap.AiTokens(3, 5_000, 2_048, 300, 0))
        check.runAll()
        val text = report().text()
        jobs = jobs + AiJob("j3", AiJobKind.MEDIA_TRANSCRIBE, "/p/T.autoflow", items = listOf("a", "b", "c"), state = AiJobState.QUEUED, initialItemCount = 1)
        listOf("MEDIA_TRANSCRIBE QUEUED · 0/3 done").forEach { assertTrue(it in report().text(), "items added after the start: $it") }
        jobs = jobs.dropLast(1)
        listOf("Build: 1.0.0 (abc1234)", "System: Linux 6.1 (amd64)", "AI services: text: gemini · transcribe: gemini", "Gemini keys: set · saved: 1", "Chatbox AI key: set",
            "Text models: text-a, text-b", "Retired this session: text-a", "ffmpeg: /bin/ffmpeg", "Check everything:", "[OK] Gemini key",
            "MEDIA_TRANSCRIBE FAILED · 3/4 done", "TTS_ALL DONE · 2/2 done", "5300 tokens (2048 cached) in 3 requests").forEach { assertTrue(it in text, "missing \"$it\" in:\n$text") }
        assertFalse(key in text, "the Gemini key never appears")
        assertFalse("thisIsTheUsersOwnKey" in text)
        assertFalse("cb-license-9876" in text, "nor the Chatbox AI key")
        assertTrue("key=${DiagnosticReport.MASK}" in text)
    }

    @Test
    fun everyGeminiKeyCountsNotOnlyTheFirst() = runTest {
        assertTrue("Gemini keys: missing · saved: none" in report().text())
        secrets.put(SecretNames.geminiKey(2), "AIzaSecondKey-4321")
        secrets.put(SecretNames.geminiKey(4), "AIzaFourthKey-8765")
        val text = report().text()
        assertTrue("Gemini keys: set · saved: 2, 4" in text, "only keys 2 and 4 saved:\n$text")
        assertFalse("SecondKey" in text || "FourthKey" in text, "never a key")
    }

    @Test
    fun anythingShapedLikeAKeyIsMaskedEvenWhenItIsNotSaved() {
        val r = report()
        assertEquals("a ${DiagnosticReport.MASK} b token=${DiagnosticReport.MASK}&x=1", r.mask("a AIzaSyAnotherKeyNotSaved_123 b token=abc.def&x=1"))
    }

    @Test
    fun secretsPasswordsAndAccessTokensAreMasked() {
        val m = DiagnosticReport.MASK
        assertEquals("u?access_token=$m&secret=$m&password=$m&client_secret=$m x", report().mask("u?access_token=ya29.a0Af&secret=s3cr3t&password=hunter2&client_secret=abc x"))
        assertEquals("Authorization: Bearer $m end", report().mask("Authorization: Bearer ya29.a0AfH6SMB-xyz== end"))
    }

    @Test
    fun headerAndJsonFormsOfAKeyNoLongerSavedAreMasked() {
        val m = DiagnosticReport.MASK
        assertEquals("x-goog-api-key: $m | X-Api-Key:$m | \"apiKey\": \"$m\", 'license_key':'$m' | Authorization: $m end",
            report().mask("x-goog-api-key: oldkey-1234 | X-Api-Key:abc123 | \"apiKey\": \"cb-old-license\", 'license_key':'L-99' | Authorization: Basic dXNlcjpwYXNz end"))
        assertEquals("{\"token\":\"$m\",\"password\": \"$m\"}", report().mask("{\"token\":\"t0k3n\",\"password\": \"hunter2\"}"))
        val plain = "prompt tokens: 1200, keys: 2 saved, Gemini key 2: busy, model: gemini-3.5-flash"
        assertEquals(plain, report().mask(plain), "counts and names stay readable")
    }

    @Test
    fun aSavedKeyNotShapedLikeAGoogleKeyIsMaskedToo() = runTest {
        val saved = "plainSavedKey-7788"
        secrets.put(SecretNames.geminiKey(3), saved)
        jobs = jobs + AiJob("j3", AiJobKind.TTS_ALL, "/p/R.autoflow", state = AiJobState.FAILED, initialItemCount = 1, error = "refused for $saved today")
        val text = report().text()
        assertFalse(saved in text, "a saved key never appears:\n$text")
        assertTrue("refused for ${DiagnosticReport.MASK} today" in text, text)
    }

    @Test
    fun copyAndSaveOnAPhoneAndOnAComputer() = runTest {
        val r = report()
        r.copy()
        assertEquals(1, copied.size)
        assertEquals(UiText.REPORT_COPIED, r.notice.value?.key)
        val path = assertNotNull(r.save())
        assertEquals("/app/diagnostics/report-20261202-174530.txt", path)
        assertEquals(copied.single(), fs.read(path).decodeToString())
        assertEquals(listOf("share $path"), shared, "Android: the share sheet")
        phone = false
        r.save()
        assertEquals("folder /app/diagnostics", shared.last(), "Windows / Linux: its folder")
        assertEquals(UiText.REPORT_SAVED, r.notice.value?.key)
    }
}
