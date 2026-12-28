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
import io.github.alalkipgen.autoflow.ai.config.ImageMode
import io.github.alalkipgen.autoflow.ai.config.ModelCapability
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.edge.EdgeSocket
import io.github.alalkipgen.autoflow.ai.edge.EdgeTtsProvider
import io.github.alalkipgen.autoflow.ai.edge.KtorEdgeSocket
import io.github.alalkipgen.autoflow.ai.files.FileStore
import io.github.alalkipgen.autoflow.ai.files.RemoteFile
import io.github.alalkipgen.autoflow.ai.files.UploadStatus
import io.github.alalkipgen.autoflow.ai.gemini.GeminiFiles
import io.github.alalkipgen.autoflow.ai.gemini.GeminiOcrProvider
import io.github.alalkipgen.autoflow.ai.gemini.GeminiWatchProvider
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.ai.watch.WatchProvider
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTextProvider
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTranscribeProvider
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTtsProvider
import io.github.alalkipgen.autoflow.ai.manual.ManualDesk
import io.github.alalkipgen.autoflow.ai.manual.ManualImageProvider
import io.github.alalkipgen.autoflow.ai.manual.ManualRun
import io.github.alalkipgen.autoflow.ai.manual.ManualTextProvider
import io.github.alalkipgen.autoflow.ai.retry.GeminiKeys
import io.github.alalkipgen.autoflow.ai.retry.GeminiMarksStore
import io.github.alalkipgen.autoflow.ai.retry.ModelChain
import io.github.alalkipgen.autoflow.ai.retry.PinnedKey
import io.github.alalkipgen.autoflow.ai.retry.RetryPolicy
import io.github.alalkipgen.autoflow.ai.retry.RetiredModels
import io.github.alalkipgen.autoflow.ai.speakers.SpeakerRequest
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement

/** What :ai needs from the host app; bound in the app modules from :platform (settings, secure storage, clipboard). */
interface AiHost {
    /** From SecureStorage; null or blank when not set. Never logged or persisted by :ai. */
    suspend fun apiKey(): String?

    /** Every Gemini key slot in order (slot 1 = [apiKey]); null or blank = nothing saved there. Never logged by :ai. */
    suspend fun apiKeys(): List<String?> = listOf(apiKey())

    fun copyToClipboard(text: String)

    fun openUrl(url: String)

    /** Edge voices: an mp3 as 16-bit PCM WAV (ffmpeg); null when it cannot be decoded here. */
    suspend fun mp3ToWav(mp3: ByteArray): ByteArray? = null

    /** The on-device voice [id] (a `tts` model of `onDevice`), loaded; null until its files are downloaded or in a build without them. */
    fun onDeviceVoice(id: String): io.github.alalkipgen.autoflow.core.ondevice.OnDeviceVoice? = null

    /** The service for text calls (Script, Translate, Shorten, Storyboard): [AiService.GEMINI] or [AiService.MANUAL] (always offered). */
    fun textService(): String = AiService.GEMINI
}

/** Settings values of [AiHost.textService]; anything else means Gemini. */
object AiService {
    const val GEMINI = "gemini"
    /** Text by copy and paste with any chatbot ([ManualTextProvider]); never for Transcribe. */
    const val MANUAL = "manual"
}

/**
 * The providers behind each [Engine]; [router] picks the engine per call, so switching a setting takes effect without
 * restarting. Real = [GeminiTextProvider] + [ManualImageProvider] + [GeminiTranscribeProvider] (audio input on the
 * text models) + [GeminiTtsProvider], or [EdgeTtsProvider] when the voice lock names the Edge model, or
 * [io.github.alalkipgen.autoflow.ai.ondevice.OnDeviceTtsProvider] when it names an on-device voice.
 * The HTTP client is created on first real call.
 */
class ProviderRegistry(
    private val host: AiHost,
    val config: ModelConfig,
    usage: UsageCounter? = null,
    private val http: Lazy<HttpClient> = lazy { defaultAiHttpClient() },
    private val edgeSocket: Lazy<EdgeSocket> = lazy { KtorEdgeSocket() },
    /** Where the Gemini keys' marks are kept between runs (Saved Gemini marks); null = this session only. */
    marks: GeminiMarksStore? = null,
) {
    /** Who answers each task. */
    val router = CapabilityRouter(host, config.tts.edge.model) { id -> config.onDevice.voices.any { it.id == id } }

    /** Text models that answered "not found" this session go last in every Gemini text chain. */
    val retired = RetiredModels()

    /** The Gemini keys every Gemini chain and the File API use, each inside its own limits. */
    val geminiKeys = GeminiKeys({ host.apiKeys() }, store = marks)

    /** The key a Gemini call goes with: the pinned one (Watch's upload), else the one the work is on now. */
    private suspend fun geminiKey(): String? {
        val saved = geminiKeys.saved()
        val pinned = currentCoroutineContext()[PinnedKey]?.slot ?: return geminiKeys.order(saved).firstOrNull()?.key ?: host.apiKey()
        return saved.firstOrNull { it.slot == pinned }?.key
    }

    private val gemini by lazy {
        GeminiTextProvider(http.value, ::geminiKey, config.text.candidates, ModelChain(usage = usage, retired = retired, keys = geminiKeys),
            thinking = config.text.thinkingByModel)
    }
    /**
     * Settings → Test and Check everything's key rows: [gemini] with a chain that ends at a per-minute 429 instead of
     * waiting (a 429 already says the key was accepted), so a busy key is a Look row at once, not minutes of waiting.
     */
    private val geminiKeyTest by lazy {
        GeminiTextProvider(http.value, ::geminiKey, config.text.candidates,
            ModelChain(RetryPolicy(attemptTimeoutMs = RetryPolicy.SMALL_ATTEMPT_MS, limitEndsCall = true), usage = usage, retired = retired, keys = geminiKeys),
            thinking = config.text.thinkingByModel)
    }
    private val geminiTranscribe by lazy {
        GeminiTranscribeProvider(http.value, ::geminiKey, config.text.candidates, ModelChain(usage = usage, retired = retired, keys = geminiKeys))
    }
    private val geminiTts by lazy {
        // Pass all TtsCandidate entries; GeminiTtsProvider filters by language on each speak call.
        GeminiTtsProvider(
            http.value, ::geminiKey, config.tts.candidates,
            TtsCapabilities(replication = config.tts.replicationAvailability),
            ModelChain(usage = usage, keys = geminiKeys),
        )
    }
    private val edgeTts by lazy { EdgeTtsProvider(config.tts.edge, edgeSocket.value, host::mp3ToWav) }
    private val onDeviceTts by lazy { io.github.alalkipgen.autoflow.ai.ondevice.OnDeviceTtsProvider(host::onDeviceVoice) }
    private val manualImage = ManualImageProvider(host::copyToClipboard, host::openUrl, config.image.manualUrl)

    /** The requests waiting for a pasted answer and the answers pasted so far (one per app session). */
    val manualDesk = ManualDesk()
    private val manualText = ManualTextProvider(manualDesk)

    val text: TextProvider = object : TextProvider {
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> =
            textNow(manual = kotlinx.coroutines.currentCoroutineContext()[ManualRun] != null).json(prompt, schema, system)

        override val service: String get() = router.engine(AiTask.TEXT).label
    }

    /**
     * The service chosen in Settings; Manual sends nothing at all. A run started with Manual on its confirm card
     * ([manual]) asks the desk.
     */
    private fun textNow(manual: Boolean): TextProvider =
        if (manual || router.engine(AiTask.TEXT) == Engine.MANUAL) manualText else gemini

    val image: ImageProvider = object : ImageProvider {
        override suspend fun image(prompt: String, ratio: Ratio, refImages: List<ByteArray>): AiResult<ByteArray> =
            manualImage.image(prompt, ratio, refImages)
    }

    val tts: TtsProvider = object : TtsProvider {
        override val capabilities: TtsCapabilities
            get() = TtsCapabilities(replication = config.tts.replicationAvailability)

        override suspend fun speak(text: String, voice: VoiceRef, lang: String, style: String?, lockedModel: String?): AiResult<ByteArray> =
            when (router.engine(AiTask.TTS, lockedModel)) {
                Engine.EDGE -> edgeTts
                Engine.ON_DEVICE -> onDeviceTts
                else -> geminiTts
            }.speak(text, voice, lang, style, lockedModel)
    }

    /** True when [lockedModel] is the Edge voices' model id (`tts.edge.model`): no API key, no Gemini fallback. */
    fun isEdge(lockedModel: String?): Boolean = router.isEdge(lockedModel)

    /** True when [lockedModel] is an on-device voice: no API key, nothing sent. */
    fun isOnDevice(lockedModel: String?): Boolean = router.isOnDevice(lockedModel)

    val transcribe: TranscribeProvider = object : TranscribeProvider {
        override val service: String get() = router.engine(AiTask.TRANSCRIBE).label

        override suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<Transcript> =
            geminiTranscribe.transcribe(audio, lang, mime, lines)

        override suspend fun transcribeScenes(audio: ByteArray, mime: String, scenes: List<SceneSpan>, lang: String?): AiResult<List<List<TranscriptSegment>>> =
            geminiTranscribe.transcribeScenes(audio, mime, scenes, lang)

        override suspend fun readClips(clips: List<ReadClip>, lang: String, note: String?): AiResult<JsonElement> =
            geminiTranscribe.readClips(clips, lang, note)

        override suspend fun speakerLines(request: SpeakerRequest): AiResult<JsonElement> = geminiTranscribe.speakerLines(request)
    }

    private val geminiWatch by lazy {
        GeminiWatchProvider(http.value, ::geminiKey, config.text.candidates, ModelChain(usage = usage, retired = retired, keys = geminiKeys),
            config.watch.mediaResolution,
            thinking = config.watch.thinkingByModel)
    }
    private val geminiFiles by lazy { GeminiFiles(http.value, ::geminiKey) }

    /**
     * Watch Mode: always Gemini with the Gemini key — an uploaded file is tied to the key that uploaded it and
     * only Gemini's wire reads one, so Settings' text service does not apply.
     */
    val watch: WatchProvider = object : WatchProvider {
        override suspend fun watch(video: WirePart.FileRef, prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> =
            geminiWatch.watch(video, prompt, schema, system)
    }

    private val geminiOcr by lazy {
        GeminiOcrProvider(http.value, ::geminiKey, config.text.candidates,
            ModelChain(RetryPolicy(attemptTimeoutMs = RetryPolicy.SMALL_ATTEMPT_MS), usage = usage, retired = retired, keys = geminiKeys),
            thinking = config.watch.thinkingByModel)
    }

    /**
     * Read burned-in subtitles: Gemini with the Gemini key, the models and thinking levels of the bench that
     * passed (`text.candidates`, `watch.thinking`, the service's own picture resolution) — a picture request,
     * so Settings' text service (Manual) does not apply.
     */
    val ocr: io.github.alalkipgen.autoflow.ai.ocr.OcrProvider = object : io.github.alalkipgen.autoflow.ai.ocr.OcrProvider {
        override suspend fun readStrips(sheet: ByteArray, mime: String, rows: Int, ask: List<Int>, note: String?) =
            geminiOcr.readStrips(sheet, mime, rows, ask, note)
    }

    /** The File API Watch Mode uploads its proxy to (Gemini). */
    val files: FileStore = object : FileStore {
        override suspend fun start(sizeBytes: Long, mime: String, displayName: String): AiResult<String> = geminiFiles.start(sizeBytes, mime, displayName)
        override suspend fun query(url: String): AiResult<UploadStatus> = geminiFiles.query(url)
        override suspend fun send(url: String, offset: Long, bytes: ByteArray, last: Boolean): AiResult<RemoteFile?> = geminiFiles.send(url, offset, bytes, last)
        override suspend fun get(name: String): AiResult<RemoteFile?> = geminiFiles.get(name)
        override suspend fun delete(name: String): AiResult<Unit> = geminiFiles.delete(name)
    }

    /** What the UI may offer right now. Pictures are made by hand. */
    fun capability(imageApiProbe: Availability = Availability.UNKNOWN): ModelCapability =
        ModelCapability.from(config, imageApiProbe).copy(imageMode = ImageMode.MANUAL)

    /**
     * Settings → "Test": one tiny Gemini request with the key in [slot] (only that key, whatever its marks said), whatever
     * text service Settings picks. It counts toward today's usage like any other call. `RateLimited` still means the key
     * itself was accepted: a per-minute 429 ends the test at once, never waited for ([geminiKeyTest]).
     */
    suspend fun testGeminiKey(slot: Int = 1): AiResult<Unit> = when (val r = keyTest(slot)) {
        is AiResult.Ok -> AiResult.Ok(Unit, r.usage)
        is AiResult.RateLimited -> r
        is AiResult.Failed -> r
        is AiResult.Deferred -> r
    }

    private suspend fun keyTest(slot: Int): AiResult<JsonElement> {
        geminiKeys.forget(slot)
        return withContext(PinnedKey(slot)) { geminiKeyTest.json(KEY_TEST_PROMPT, KEY_TEST_SCHEMA) }
    }

    /**
     * Settings → "Test Gemini TTS": speaks [TTS_TEST_TEXT] with the Gemini TTS chain, whatever voice a
     * project picked. Ok = WAV bytes; `usage.model` names the model that answered.
     */
    suspend fun testGeminiTts(voice: String = TTS_TEST_VOICE): AiResult<ByteArray> =
        geminiTts.speak(TTS_TEST_TEXT, VoiceRef(voice), "my", TTS_TEST_STYLE)

    /**
     * "Check everything": one short Burmese sentence with the first Burmese Edge voice — the Edge endpoint and its
     * Sec-MS-GEC token. Free (no key). Ok = WAV bytes.
     */
    suspend fun testEdgeVoice(): AiResult<ByteArray> {
        val edge = config.tts.edge
        val voice = edge.voicesFor("my").firstOrNull() ?: edge.voices.firstOrNull()
            ?: return AiResult.Failed("edge_not_configured", "Edge voices are not set up in config/models.json")
        return edgeTts.speak(EDGE_TEST_TEXT, VoiceRef(voice.id), "my", null, edge.model)
    }

    fun close() {
        if (http.isInitialized()) http.value.close()
        if (edgeSocket.isInitialized()) (edgeSocket.value as? KtorEdgeSocket)?.close()
    }

    companion object {
        /** "Test Gemini TTS" sentence: "Hello, this is a test of the Auto Flow movie recap voice." */
        const val TTS_TEST_TEXT = "မင်္ဂလာပါ။ ဒါက Auto Flow ရဲ့ ရုပ်ရှင်အကျဉ်းချုပ် အသံ စမ်းသပ်မှု ဖြစ်ပါတယ်။"
        const val TTS_TEST_VOICE = "Charon"
        /** "Hello." */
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

/**
 * Engine from the classpath (CIO on desktop, OkHttp on Android). [HttpTimeout] replaces the engines' short defaults.
 * Redirects are not followed ([redirects] = false, the AI calls): Ktor drops only `Authorization` when a redirect goes to
 * another host and keeps `x-goog-api-key`, and no Gemini or File API call is ever redirected, so a 3xx fails
 * with its status. A plain public download that sends nothing of ours ([KtorWebGet][io.github.alalkipgen.autoflow.ai.config.KtorWebGet]) follows them.
 */
fun defaultAiHttpClient(redirects: Boolean = false): HttpClient = HttpClient { aiDefaults(redirects) }

/** The settings of [defaultAiHttpClient], kept apart so a test engine gets exactly them. */
internal fun HttpClientConfig<*>.aiDefaults(redirects: Boolean = false) {
    expectSuccess = false
    followRedirects = redirects
    install(HttpTimeout) {
        requestTimeoutMillis = 180_000
        socketTimeoutMillis = 180_000
        connectTimeoutMillis = 20_000
    }
}
