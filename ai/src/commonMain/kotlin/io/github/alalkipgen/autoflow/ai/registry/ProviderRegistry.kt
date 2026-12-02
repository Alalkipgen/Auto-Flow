package io.github.alalkipgen.autoflow.ai.registry

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Availability
import io.github.alalkipgen.autoflow.ai.ImageProvider
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Transcript
import io.github.alalkipgen.autoflow.ai.SceneSpan
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.TranscriptSegment
import io.github.alalkipgen.autoflow.ai.TtsCapabilities
import io.github.alalkipgen.autoflow.ai.TtsProvider
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.chatbox.ChatCompletionsWire
import io.github.alalkipgen.autoflow.ai.config.ImageMode
import io.github.alalkipgen.autoflow.ai.config.ModelCapability
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.edge.EdgeSocket
import io.github.alalkipgen.autoflow.ai.edge.EdgeTtsProvider
import io.github.alalkipgen.autoflow.ai.edge.KtorEdgeSocket
import io.github.alalkipgen.autoflow.ai.fake.FakeFiles
import io.github.alalkipgen.autoflow.ai.fake.FakeImageProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeOcrProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeWatchProvider
import io.github.alalkipgen.autoflow.ai.files.FileStore
import io.github.alalkipgen.autoflow.ai.files.RemoteFile
import io.github.alalkipgen.autoflow.ai.files.UploadStatus
import io.github.alalkipgen.autoflow.ai.gemini.GeminiFiles
import io.github.alalkipgen.autoflow.ai.gemini.GeminiOcrProvider
import io.github.alalkipgen.autoflow.ai.gemini.GeminiWatchProvider
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.ai.watch.WatchProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTranscribeProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTextProvider
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTranscribeProvider
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTtsProvider
import io.github.alalkipgen.autoflow.ai.manual.ManualDesk
import io.github.alalkipgen.autoflow.ai.manual.ManualImageProvider
import io.github.alalkipgen.autoflow.ai.manual.ManualRun
import io.github.alalkipgen.autoflow.ai.manual.ManualTextProvider
import io.github.alalkipgen.autoflow.ai.retry.ModelChain
import io.github.alalkipgen.autoflow.ai.retry.RetiredModels
import io.github.alalkipgen.autoflow.ai.speakers.SpeakerRequest
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.serialization.json.JsonElement

/** What :ai needs from the host app; bound in the app modules from :platform (settings, secure storage, clipboard). */
interface AiHost {
    /** The settings flag: true → offline fakes, false → Gemini text + manual images. Read on every call. */
    fun useFakeProviders(): Boolean

    /** From SecureStorage; null or blank when not set. Never logged or persisted by :ai. */
    suspend fun apiKey(): String?

    fun copyToClipboard(text: String)

    fun openUrl(url: String)

    /** Edge voices (D-86): an mp3 as 16-bit PCM WAV (ffmpeg); null when it cannot be decoded here. */
    suspend fun mp3ToWav(mp3: ByteArray): ByteArray? = null

    /**
     * F-4 (D-93): the service for text calls (Script, Translate, Shorten, Storyboard): [AiService.GEMINI],
     * [AiService.CHATBOX] or [AiService.MANUAL] (N-14b, D-182; always offered since C-5, D-198).
     */
    fun textService(): String = AiService.GEMINI

    /** F-4: the service for Transcribe (audio in the request). */
    fun transcribeService(): String = AiService.GEMINI

    /** The Chatbox AI license key from SecureStorage; null or blank when not set. Never logged or persisted by :ai. */
    suspend fun chatboxKey(): String? = null

    /** D-109: the Chatbox AI model picked in Settings for text calls, tried before `chatbox.text`; null = none picked. */
    fun chatboxTextModel(): String? = null

    /** D-109: the Chatbox AI model picked for Transcribe (it must take audio), tried before `chatbox.transcribe`. */
    fun chatboxTranscribeModel(): String? = null

    /** D-109: Chatbox AI `reasoning_effort` (`low` / `medium` / `high`); null = none sent (the model's own). */
    fun chatboxEffort(): String? = null
}

/** Settings values of [AiHost.textService] / [AiHost.transcribeService]; anything else means Gemini. */
object AiService {
    const val GEMINI = "gemini"
    const val CHATBOX = "chatbox"
    /** N-14b (D-182): text by copy and paste with any chatbot ([ManualTextProvider]); never for Transcribe. */
    const val MANUAL = "manual"
}

/**
 * The providers behind each [Engine]; [router] picks the engine per call, so switching a setting takes effect without
 * restarting. Real = [GeminiTextProvider] + [ManualImageProvider] (D-14) + [GeminiTranscribeProvider] (audio input on the
 * text models, D-31) + [GeminiTtsProvider] (D-34), or [EdgeTtsProvider] when the voice lock names the Edge model (D-86).
 * Text and Transcribe go to Chatbox AI instead when Settings chooses it (F-4, D-93): the same prompts as OpenAI-compatible
 * chat completions. The HTTP client is created on first real call.
 */
class ProviderRegistry(
    private val host: AiHost,
    val config: ModelConfig,
    usage: UsageCounter? = null,
    private val http: Lazy<HttpClient> = lazy { defaultAiHttpClient() },
    private val edgeSocket: Lazy<EdgeSocket> = lazy { KtorEdgeSocket() },
    fakeDelayMs: Long = 400,
) {
    /** Who answers each task (D-194 §F1). */
    val router = CapabilityRouter(host, config.tts.edge.model)

    val usingFakes: Boolean get() = host.useFakeProviders()

    /** M-3 (D-194): text models that answered "not found" this session go last in every text chain. */
    val retired = RetiredModels()

    private val fakeText = FakeTextProvider(fakeDelayMs)
    private val fakeImage = FakeImageProvider(fakeDelayMs)
    private val fakeTts = FakeTtsProvider(fakeDelayMs)
    private val fakeTranscribe = FakeTranscribeProvider(fakeDelayMs)
    private val gemini by lazy {
        GeminiTextProvider(http.value, { host.apiKey() }, config.text.candidates, ModelChain(usage = usage, retired = retired))
    }
    private val geminiTranscribe by lazy {
        GeminiTranscribeProvider(http.value, { host.apiKey() }, config.text.candidates, ModelChain(usage = usage, retired = retired))
    }
    private val geminiTts by lazy {
        // Pass all TtsCandidate entries; GeminiTtsProvider filters by language on each speak() call (D-35).
        GeminiTtsProvider(
            http.value, { host.apiKey() }, config.tts.candidates,
            TtsCapabilities(replication = config.tts.replicationAvailability),
            ModelChain(usage = usage),
        )
    }
    private val chatboxWire by lazy { ChatCompletionsWire(http.value, config.chatbox.baseUrl, effort = { host.chatboxEffort() }) }
    private val chatboxText by lazy {
        GeminiTextProvider(http.value, { host.chatboxKey() }, config.chatbox.text, ModelChain(retired = retired), wire = chatboxWire,
            picked = { host.chatboxTextModel() })
    }
    private val chatboxTranscribe by lazy {
        GeminiTranscribeProvider(http.value, { host.chatboxKey() }, config.chatbox.transcribeModels, ModelChain(retired = retired), wire = chatboxWire,
            picked = { host.chatboxTranscribeModel() })
    }
    private val edgeTts by lazy { EdgeTtsProvider(config.tts.edge, edgeSocket.value, host::mp3ToWav) }
    private val manualImage = ManualImageProvider(host::copyToClipboard, host::openUrl, config.image.manualUrl)

    /** N-14b (D-182): the requests waiting for a pasted answer and the answers pasted so far (one per app session). */
    val manualDesk = ManualDesk()
    private val manualText = ManualTextProvider(manualDesk)

    val text: TextProvider = object : TextProvider {
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> =
            textNow(manual = kotlinx.coroutines.currentCoroutineContext()[ManualRun] != null).json(prompt, schema, system)
    }

    /**
     * Fakes, else the service chosen in Settings (F-4); Chatbox AI calls are not counted in Gemini's daily usage, and
     * Manual (N-14b) sends nothing at all. A run started with Manual on its confirm card ([manual], C-5) asks the desk.
     */
    private fun textNow(manual: Boolean): TextProvider = when (router.engine(AiTask.TEXT)) {
        Engine.FAKE -> fakeText
        Engine.CHATBOX -> if (manual) manualText else chatboxText
        Engine.MANUAL -> manualText
        else -> if (manual) manualText else gemini
    }

    private fun transcribeNow(): TranscribeProvider = when (router.engine(AiTask.TRANSCRIBE)) {
        Engine.FAKE -> fakeTranscribe
        Engine.CHATBOX -> chatboxTranscribe
        else -> geminiTranscribe
    }

    val image: ImageProvider = object : ImageProvider {
        override suspend fun image(prompt: String, ratio: Ratio, refImages: List<ByteArray>): AiResult<ByteArray> =
            (if (router.engine(AiTask.IMAGE) == Engine.FAKE) fakeImage else manualImage).image(prompt, ratio, refImages)
    }

    val tts: TtsProvider = object : TtsProvider {
        override val capabilities: TtsCapabilities
            get() = if (router.engine(AiTask.TTS) == Engine.FAKE) fakeTts.capabilities else TtsCapabilities(replication = config.tts.replicationAvailability)

        override suspend fun speak(text: String, voice: VoiceRef, lang: String, style: String?, lockedModel: String?): AiResult<ByteArray> =
            when (router.engine(AiTask.TTS, lockedModel)) {
                Engine.FAKE -> fakeTts
                Engine.EDGE -> edgeTts
                else -> geminiTts
            }.speak(text, voice, lang, style, lockedModel)
    }

    /** True when [lockedModel] is the Edge voices' model id (`tts.edge.model`): no API key, no Gemini fallback. */
    fun isEdge(lockedModel: String?): Boolean = router.isEdge(lockedModel)

    val transcribe: TranscribeProvider = object : TranscribeProvider {
        override suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<Transcript> =
            transcribeNow().transcribe(audio, lang, mime, lines)

        override suspend fun transcribeScenes(audio: ByteArray, mime: String, scenes: List<SceneSpan>, lang: String?): AiResult<List<List<TranscriptSegment>>> =
            transcribeNow().transcribeScenes(audio, mime, scenes, lang)

        override suspend fun readClips(clips: List<ReadClip>, lang: String, note: String?): AiResult<JsonElement> =
            transcribeNow().readClips(clips, lang, note)

        override suspend fun speakerLines(request: SpeakerRequest): AiResult<JsonElement> = transcribeNow().speakerLines(request)
    }

    private val fakeWatch = FakeWatchProvider()
    private val fakeFiles = FakeFiles(now = { kotlin.time.Clock.System.now().toEpochMilliseconds() })
    private val geminiWatch by lazy {
        GeminiWatchProvider(http.value, { host.apiKey() }, config.text.candidates, ModelChain(usage = usage, retired = retired), config.watch.mediaResolution,
            thinking = config.watch.thinkingByModel)
    }
    private val geminiFiles by lazy { GeminiFiles(http.value, { host.apiKey() }) }

    /**
     * Watch Mode (P13-3a): always Gemini with the Gemini key — an uploaded file is tied to the key that uploaded it and
     * only Gemini's wire reads one (D-172), so Settings' text / transcription service does not apply. Fakes offline.
     */
    val watch: WatchProvider = object : WatchProvider {
        private fun now(): WatchProvider = if (router.engine(AiTask.WATCH) == Engine.FAKE) fakeWatch else geminiWatch

        override suspend fun watch(video: WirePart.FileRef, prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> =
            now().watch(video, prompt, schema, system)

        override suspend fun ask(prompt: String, schema: JsonSchema, system: String?) = now().ask(prompt, schema, system)
    }

    private val fakeOcr = FakeOcrProvider()
    private val geminiOcr by lazy {
        GeminiOcrProvider(http.value, { host.apiKey() }, config.text.candidates, ModelChain(usage = usage, retired = retired),
            thinking = { model -> io.github.alalkipgen.autoflow.ai.config.WatchThinking.parse(config.watch.thinking[model]) })
    }

    /**
     * Read burned-in subtitles (N-9b, D-190): Gemini with the Gemini key, the models and thinking levels of the bench that
     * passed (D-189: `text.candidates`, `watch.thinking`, the service's own picture resolution) — a picture request,
     * so Settings' text service (Chatbox AI, Manual) does not apply. Fakes offline.
     */
    val ocr: io.github.alalkipgen.autoflow.ai.ocr.OcrProvider = object : io.github.alalkipgen.autoflow.ai.ocr.OcrProvider {
        override suspend fun readStrips(sheet: ByteArray, mime: String, rows: Int, ask: List<Int>, note: String?) =
            (if (router.engine(AiTask.OCR) == Engine.FAKE) fakeOcr else geminiOcr).readStrips(sheet, mime, rows, ask, note)
    }

    /** The File API Watch Mode uploads its proxy to (Gemini; offline fakes keep the bytes in memory). */
    val files: FileStore = object : FileStore {
        private fun now(): FileStore = if (router.engine(AiTask.WATCH) == Engine.FAKE) fakeFiles else geminiFiles
        override suspend fun start(sizeBytes: Long, mime: String, displayName: String): AiResult<String> = now().start(sizeBytes, mime, displayName)
        override suspend fun query(url: String): AiResult<UploadStatus> = now().query(url)
        override suspend fun send(url: String, offset: Long, bytes: ByteArray, last: Boolean): AiResult<RemoteFile?> = now().send(url, offset, bytes, last)
        override suspend fun get(name: String): AiResult<RemoteFile?> = now().get(name)
        override suspend fun delete(name: String): AiResult<Unit> = now().delete(name)
    }

    /** What the UI may offer right now. Fakes can do everything offline. */
    fun capability(imageApiProbe: Availability = Availability.UNKNOWN): ModelCapability =
        if (usingFakes) {
            ModelCapability(
                textModels = listOf(FakeTextProvider.MODEL),
                imageMode = ImageMode.API,
                imageRatios = Ratio.entries,
                ttsBurmese = true,  // fakes support all languages
                ttsReplication = Availability.UNAVAILABLE,
            )
        } else {
            ModelCapability.from(config, imageApiProbe).copy(imageMode = ImageMode.MANUAL) // GeminiImageProvider deferred (D-14)
        }

    /**
     * Settings → "Test": one tiny real Gemini request with the saved key, whatever the Fake/Real setting. It counts
     * toward today's usage like any other call. `RateLimited` still means the key itself was accepted.
     */
    suspend fun testGeminiKey(): AiResult<Unit> = when (val r = gemini.json(KEY_TEST_PROMPT, KEY_TEST_SCHEMA)) {
        is AiResult.Ok -> AiResult.Ok(Unit, r.usage)
        is AiResult.RateLimited -> r
        is AiResult.Failed -> r
        is AiResult.Deferred -> r
    }

    /**
     * Settings → Chatbox AI "Test" (F-4): one tiny request with the saved license key and the picked text model (D-109),
     * else the first `chatbox.text` model.
     */
    suspend fun testChatboxKey(): AiResult<Unit> = when (val r = chatboxText.json(KEY_TEST_PROMPT, KEY_TEST_SCHEMA)) {
        is AiResult.Ok -> AiResult.Ok(Unit, r.usage)
        is AiResult.RateLimited -> r
        is AiResult.Failed -> r
        is AiResult.Deferred -> r
    }

    /** Settings → Chatbox AI → Choose model (D-109): the chat models Chatbox AI offers now, whatever the Fake/Real setting. */
    suspend fun chatboxModels(): AiResult<List<String>> = chatboxWire.models(host.chatboxKey())

    /**
     * Settings → "Test Gemini TTS (S5)": speaks [TTS_TEST_TEXT] with the real Gemini TTS chain, whatever the
     * Fake/Real setting. Ok = WAV bytes; `usage.model` names the model that answered.
     */
    suspend fun testGeminiTts(voice: String = TTS_TEST_VOICE): AiResult<ByteArray> =
        geminiTts.speak(TTS_TEST_TEXT, VoiceRef(voice), "my", TTS_TEST_STYLE)

    /**
     * M-5 "Check everything": one short Burmese sentence with the first Burmese Edge voice — the Edge endpoint and its
     * Sec-MS-GEC token, whatever the Fake/Real setting. Free (no key). Ok = WAV bytes.
     */
    suspend fun testEdgeVoice(): AiResult<ByteArray> {
        val edge = config.tts.edge
        val voice = edge.voices.firstOrNull { it.lang.startsWith("my") } ?: edge.voices.firstOrNull()
            ?: return AiResult.Failed("edge_not_configured", "Edge voices are not set up in config/models.json")
        return edgeTts.speak(EDGE_TEST_TEXT, VoiceRef(voice.id), "my", null, edge.model)
    }

    fun close() {
        if (http.isInitialized()) http.value.close()
        if (edgeSocket.isInitialized()) (edgeSocket.value as? KtorEdgeSocket)?.close()
    }

    companion object {
        /** S5 sentence: "Hello, this is a test of the Auto Flow movie recap voice." */
        const val TTS_TEST_TEXT = "မင်္ဂလာပါ။ ဒါက Auto Flow ရဲ့ ရုပ်ရှင်အကျဉ်းချုပ် အသံ စမ်းသပ်မှု ဖြစ်ပါတယ်။"
        const val TTS_TEST_VOICE = "Charon"
        /** M-5: "Hello." */
        const val EDGE_TEST_TEXT = "မင်္ဂလာပါ။"
        const val TTS_TEST_STYLE = "calm, clear movie recap narrator"
    }
}

private const val KEY_TEST_PROMPT = "Connection test. Reply with ok = true."
private val KEY_TEST_SCHEMA = JsonSchema(
    kotlinx.serialization.json.buildJsonObject {
        put("type", kotlinx.serialization.json.JsonPrimitive("object"))
        put("properties", kotlinx.serialization.json.buildJsonObject {
            put("ok", kotlinx.serialization.json.buildJsonObject { put("type", kotlinx.serialization.json.JsonPrimitive("boolean")) })
        })
        put("required", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("ok"))))
    },
)

/** Engine from the classpath (CIO on desktop, OkHttp on Android). [HttpTimeout] replaces the engines' short defaults. */
fun defaultAiHttpClient(): HttpClient = HttpClient {
    expectSuccess = false
    install(HttpTimeout) {
        requestTimeoutMillis = 120_000
        socketTimeoutMillis = 120_000
        connectTimeoutMillis = 20_000
    }
}
