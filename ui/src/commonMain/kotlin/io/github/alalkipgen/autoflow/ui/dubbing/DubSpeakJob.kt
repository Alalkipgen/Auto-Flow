package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ui.jobs.withSpeechBudget
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.TtsProvider
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.retry.isBusy
import io.github.alalkipgen.autoflow.ui.jobs.pauseText
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.recap.AiItemPaused
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.media.audio.PcmWav
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import io.github.alalkipgen.autoflow.ui.voice.VoiceSpeakJob
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import io.github.alalkipgen.autoflow.ui.jobs.SPEECH_UNREADABLE

/**
 * One line Speak sends: its cue id, take key and the exact text after the Lexicon. [lock]: the voice of
 * the line's speaker when it is not the request's own voice (never written otherwise, so one-voice jobs are as before).
 * [tone] / [style] the speaker's own style when it is not the request's ("" = no style), [speed] the
 * speaker's speed (null = normal) — none written otherwise.
 */
@Serializable
data class DubSpeakLine(
    val id: String,
    val key: String,
    val spoken: String,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val lock: VoiceLock? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val tone: String? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val style: String? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val speed: Double? = null,
)

/** What a DUB_TTS job speaks, fixed at Start (`.cache/jobs/<job>/request.json`). */
@Serializable
data class DubSpeakRequest(val lock: VoiceLock, val tone: String? = null, val style: String? = null, val lines: List<DubSpeakLine>) {
    /** The voice that says [line]: its own, else the request's. */
    fun lockOf(line: DubSpeakLine): VoiceLock = line.lock ?: lock

    /** What the lines a Gemini voice says say (each speaker's own voice counts; Edge lines send nothing to Gemini). */
    fun geminiSpoken(): List<String> = lines.filter { lockOf(it).provider != io.github.alalkipgen.autoflow.ui.voice.EdgeVoices.PROVIDER }.map { it.spoken }

    /** The style [line] is said in: its own, else the request's. */
    fun toneOf(line: DubSpeakLine): String? = if (line.tone == null) tone else line.tone.ifEmpty { null }

    /** The TTS style text for [line]: its own with its own tone, else the request's. */
    fun styleOf(line: DubSpeakLine): String? = if (line.tone == null) style else line.style

    /** Every voice this request speaks with, the request's own first. */
    val voices: List<VoiceLock> get() = (listOf(lock) + lines.mapNotNull { it.lock }).distinct()
}

/** A spoken line, saved before it joins the project (`<item>.json`), so it is never sent again. */
@Serializable
data class DubSpokenLine(val take: String, val key: String, val ms: Long, val leadMs: Long)

/**
 * Dub voices (docs/specs/dubbing.md): a resumable DUB_TTS job of the project folder, one item per line (cue id),
 * with the project's voice lock (exact model) and tone. Nothing is planned or sent unless `DubRules.canSpeak` allows
 * it (approved, unchanged script); each answer is an `au` artifact measured for its voice (silence trimmed) and
 * becomes that line's take only while the line still has the key it was spoken for — the other lines are untouched.
 * Each line is spoken with its speaker's voice (`DubRules.lockFor`); a line without one keeps the
 * project voice.
 */
class DubSpeakJob(
    private val session: ProjectSession,
    private val fs: FileSystem,
    private val tts: TtsProvider?,
    private val config: ToolsConfig = ToolsConfig(),
    private val lexicon: () -> Lexicon = { Lexicon.EMPTY },
    private val clock: Clock = Clock.System,
    /** `tts.edge.rpm`: an Edge lock's pace. */
    private val edgeRpm: Int = io.github.alalkipgen.autoflow.ai.config.EdgeTtsConfig().rpm,
    /** The Elder tone after TTS (lines with an Edge voice); null = no ffmpeg (an Elder line then fails, saying so). */
    private val elder: io.github.alalkipgen.autoflow.ui.voice.ElderStyle? = null,
) {
    private val versions = SubtitleVersions(session, fs, clock)
    val available: Boolean get() = tts != null

    /** Requests per minute a job with [lock] sends: Edge's own pace, else Gemini's [VoiceSpeakJob.RPM]. */
    fun rpm(lock: VoiceLock?): Int = io.github.alalkipgen.autoflow.ui.voice.EdgeVoices.rpm(lock, edgeRpm)

    /** A job with several voices goes at the slowest one's pace, so no provider gets more than its own limit. */
    fun rpm(request: DubSpeakRequest): Int = request.voices.minOf { rpm(it) }

    /** The project's dub settings as Speak sees them. */
    private fun view(p: Project) = p.dubbing

    /** The project at [dir] and its current `st`, when the script may be voiced (lock set, `DubRules.canSpeak`). */
    private fun speakable(dir: String): Pair<Project, SubtitleDoc>? {
        val p = session.projectAt(dir) ?: return null
        val doc = p.subtitles?.current?.let { versions.read(dir, it) } ?: return null
        if (p.dubbing?.lock == null) return null
        val limit = DubRules.limitMs(p.dubbing, p.subtitles?.video, config.dubbing)
        return if (DubRules.canSpeak(p.subtitles?.video?.durationMs, limit, p.dubbing, doc) == null) p to doc else null
    }

    /** What Speak would send now: the lines without a current take, or exactly [only] (↻ one line). Null when blocked. */
    fun plan(dir: String, only: Set<String>? = null): DubSpeakRequest? {
        val (p, doc) = speakable(dir) ?: return null
        val d = view(p)!!
        val lock = d.lock!!
        val lex = lexicon()
        val ids = only?.let { o -> doc.cues.map { it.id }.filter { it in o } } ?: DubRules.toSpeak(d, doc, lex)
        val lines = doc.cues.filter { it.id in ids }.map { c ->
            val voice = DubRules.lockFor(d, c) ?: lock
            val tone = DubRules.toneFor(d, c)
            val speed = DubRules.speedFor(d, c)
            val own = tone != d.tone
            DubSpeakLine(c.id, DubRules.takeKey(c, lex, voice, tone, speed), DubRules.sayText(c, lex), voice.takeIf { it != lock },
                tone = if (own) tone.orEmpty() else null, style = if (own) config.tts.style(tone) else null, speed = speed)
        }.filter { it.spoken.isNotEmpty() }
        return DubSpeakRequest(lock, d.tone, config.tts.style(d.tone), lines)
    }

    suspend fun enqueue(runner: AiJobRunner, dir: String, request: DubSpeakRequest, limitTokens: Long? = null,
        rates: io.github.alalkipgen.autoflow.ai.usage.CostRates = io.github.alalkipgen.autoflow.ai.usage.CostRates()): String {
        val project = session.projectAt(dir) ?: error("The project in $dir cannot be read")
        val id = "dv-${project.id}-${clock.now().toEpochMilliseconds()}-${kotlin.random.Random.nextInt(0x1000000).toString(16)}"
        fs.createDirectories(VideoTranscriber.jobDir(dir, id))
        fs.writeDurably(joinPath(VideoTranscriber.jobDir(dir, id), VideoTranscriber.REQUEST),
            CoreJson.encodeToString(DubSpeakRequest.serializer(), request).encodeToByteArray())
        val key = Sha256.hex((listOf(project.id, request.lock.toString(), request.tone.orEmpty()) +
            request.lines.map { l -> "${l.id}:${l.key}" + (l.lock?.let { ":$it" } ?: "") }).joinToString("|").encodeToByteArray())
        return runner.enqueue(AiJob(id, AiJobKind.DUB_TTS, dir, request.lines.map { it.id }, rpm = rpm(request), inputKey = key)
            .withSpeechBudget(limitTokens, request.geminiSpoken(), rates))
    }

    /** One line of job [jobId]: [AiItemPaused] when the model is busy, an exception when the request failed (Resume retries it). */
    suspend fun runItem(dir: String, jobId: String, item: String) {
        val folder = VideoTranscriber.jobDir(dir, jobId)
        val request = runCatching {
            CoreJson.decodeFromString(DubSpeakRequest.serializer(), fs.read(joinPath(folder, VideoTranscriber.REQUEST)).decodeToString())
        }.getOrNull() ?: error("This dub voice job's request is missing in $dir")
        val line = request.lines.firstOrNull { it.id == item } ?: error("This dub voice job has an unknown line: $item")
        val path = joinPath(folder, "$item.json")
        val saved = runCatching { CoreJson.decodeFromString(DubSpokenLine.serializer(), fs.read(path).decodeToString()) }.getOrNull()
        val (project, doc) = speakable(dir) ?: return // not approved any more: no voice is made, none is attached
        // The line changed or went away since Start: nothing is sent for it.
        if (saved == null && keyOf(project, doc, item) != line.key) return
        val spoken = saved
            ?: speak(dir, folder, request, line).also {
                timedAiStage(AiTimingStage.SAVE) {
                    fs.writeDurably("$path.tmp", CoreJson.encodeToString(DubSpokenLine.serializer(), it).encodeToByteArray())
                    fs.atomicMove("$path.tmp", path)
                }
            }
        session.update(dir, project.id) { p ->
            val now = p.subtitles?.current?.let { versions.read(dir, it) }
            if (now == null || keyOf(p, now, item) != spoken.key) p
            else p.copy(dubbing = p.dubbing?.let { it.copy(takes = it.takes + (item to DubTake(ArtifactId(spoken.take), spoken.key, spoken.ms, spoken.leadMs))) })
        }
    }

    /** True when line [item] of job [jobId] was spoken and its take is the line's take in the project now (not skipped). */
    fun hasSavedLine(dir: String, jobId: String, item: String): Boolean {
        val path = joinPath(VideoTranscriber.jobDir(dir, jobId), "$item.json")
        val spoken = runCatching { CoreJson.decodeFromString(DubSpokenLine.serializer(), fs.read(path).decodeToString()) }.getOrNull() ?: return false
        return session.projectAt(dir)?.dubbing?.takes?.get(item)?.au?.value == spoken.take
    }

    private fun keyOf(p: Project, doc: SubtitleDoc, id: String): String? {
        val d = view(p) ?: return null
        val cue = doc.cues.firstOrNull { it.id == id } ?: return null
        if (d.lock == null) return null
        return DubRules.lockFor(d, cue)?.let { DubRules.takeKey(cue, lexicon(), it, DubRules.toneFor(d, cue), DubRules.speedFor(d, cue)) }
    }

    private suspend fun speak(dir: String, folder: String, request: DubSpeakRequest, line: DubSpeakLine): DubSpokenLine {
        val t = tts ?: error(VoiceSpeakJob.NO_TTS)
        val lock = request.lockOf(line)
        val model = lock.model.takeIf { it.isNotBlank() }
        return when (val r = t.speak(line.spoken, VoiceRef(lock.voice), lock.lang, request.styleOf(line), model)) {
            is AiResult.Ok -> {
                // Elder = the Edge take restyled with ffmpeg before it is measured and stored.
                val elderly = io.github.alalkipgen.autoflow.core.voice.VoiceTakes.elder(lock, request.toneOf(line))
                val styled = if (!elderly) r.value
                    else (elder ?: error(io.github.alalkipgen.autoflow.ui.voice.ElderStyle.NO_FFMPEG)).apply(folder, line.id, r.value)
                // The speaker's speed, after the style, so the take is measured as it is heard.
                val bytes = if (line.speed == null) styled
                    else (elder ?: error(io.github.alalkipgen.autoflow.ui.voice.ElderStyle.NO_FFMPEG_SPEED)).speed(folder, line.id, styled, line.speed)
                val wav = timedAiStage(AiTimingStage.PARSE) { PcmWav.parse(bytes) } ?: error(SPEECH_UNREADABLE)
                val (lead, ms) = wav.voicedMs() ?: error("The speech audio is silent")
                when (val put = ArtifactStore(fs, dir, clock).put(bytes, ArtifactKind.AUDIO, "wav", provider = lock.provider,
                    model = r.usage?.model?.takeIf { it.isNotBlank() } ?: model, note = "dub ${line.id} voice ${lock.voice}${if (elderly) " elder" else ""}${line.speed?.let { " speed $it" }.orEmpty()}")) {
                    is CoreResult.Ok -> DubSpokenLine(put.value.id.value, line.key, ms, lead)
                    is CoreResult.Err -> error(put.error.message)
                }
            }
            is AiResult.RateLimited -> throw AiItemPaused("${model ?: io.github.alalkipgen.autoflow.ui.voice.EdgeVoices.ttsName(lock)} is busy (${r.message.ifBlank { "rate limited" }}). Resume to go on.")
            is AiResult.Failed -> if (r.isBusy()) throw AiItemPaused(r.pauseText(model ?: io.github.alalkipgen.autoflow.ui.voice.EdgeVoices.ttsName(lock)))
                else error("${io.github.alalkipgen.autoflow.ui.voice.EdgeVoices.ttsName(lock)}: ${r.msg}")
            is AiResult.Deferred -> error(r.instruction)
        }
    }
}
