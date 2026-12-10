package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.core.recap.withBudget
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.retry.isBusy
import io.github.alalkipgen.autoflow.ui.jobs.aiDetail
import io.github.alalkipgen.autoflow.ui.jobs.pauseText
import io.github.alalkipgen.autoflow.ai.speakers.KnownSpeaker
import io.github.alalkipgen.autoflow.ai.speakers.SpeakerPass
import io.github.alalkipgen.autoflow.ai.speakers.VoiceSample
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.dubbing.DubSpeakers
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.AiItemPaused
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.subtitles.SpeakerConfidence
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.media.audio.PcmWav
import io.github.alalkipgen.autoflow.media.audio.SpanPcm
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlin.time.Clock

/** One line the speaker pass asks about: its cue id and source times. */
@Serializable
data class SpeakerLineSpec(val cue: String, val startMs: Long, val endMs: Long)

/** One request of the pass (an item `p<n>`): its lines in time order. */
@Serializable
data class SpeakerPartSpec(val id: String, val lines: List<SpeakerLineSpec>)

/**
 * A speaker as the job keeps it between parts: what the model said ([voiceEn], gender, age), a name only when the
 * user [confirmed] it, and the line whose sound is the voice's sample ([sample]).
 */
@Serializable
data class SpeakerSpec(
    val id: String,
    val gender: CastGender = CastGender.UNKNOWN,
    val ageGroup: CastAge = CastAge.UNKNOWN,
    val voiceEn: String = "",
    val name: String? = null,
    val confirmed: Boolean = false,
    val sample: SpeakerLineSpec? = null,
)

/** What a DUB_SPEAKERS job asks, fixed at Start (`.cache/jobs/<job>/request.json`). */
@Serializable
data class DubSpeakerRequest(val videoKey: String, val lang: String? = null, val parts: List<SpeakerPartSpec>, val known: List<SpeakerSpec> = emptyList())

/**
 * One answered part, saved before the next is sent (`<item>.json`), so a restart never sends it again: each line's
 * speaker (null = unsure), the lines still unusable after the repairs, and every speaker so far.
 */
@Serializable
data class DubSpeakerPart(
    val lines: Map<String, String?>,
    val unresolved: Map<String, String> = emptyMap(),
    val speakers: List<SpeakerSpec>,
    val model: String? = null,
    val tokens: Long? = null,
)

/** The pass's summary once joined into the project (`result.json`). */
@Serializable
data class DubSpeakerResult(val speakers: Int, val suggested: Int, val unsure: Int, val kept: Int)

/** The sound of a span of the video as mono 16-bit samples, or the reason it could not be read. */
fun interface SpeakerSound {
    suspend fun read(movie: String, fromMs: Long, toMs: Long, workDir: String): SpanPcm.Result
}

/**
 * Speaker pass of a Dubbing project: a resumable DUB_SPEAKERS job of the project folder,
 * one item per part ([SpeakerPass.plan]: ≤ 60 s, ≤ 30 lines), sent in order — each part gets the speakers of the parts
 * before and one voice sample each, so ids carry over. Only each line's own sound is sent (cut from the video), never
 * the words. Each answered part is saved in the job folder before the next is sent; Resume (or a restart) sends only
 * the parts not saved. When the last part is saved, the answers join the project: lines the user confirmed are never
 * touched, the others become SUGGESTED (or UNSURE), and new speakers join `dubbing.speakers` unconfirmed.
 */
class DubSpeakerJob(
    private val session: ProjectSession,
    private val fs: FileSystem,
    private val provider: TranscribeProvider?,
    private val media: MediaTools? = null,
    private val rates: CostRates = CostRates(),
    private val sound: SpeakerSound? = null,
    private val clock: Clock = Clock.System,
) {
    private val versions = SubtitleVersions(session, fs, clock)
    val available: Boolean get() = provider != null

    /** Why the pass cannot run on [dir] now, or null: no project / video / sound / lines. */
    fun blocker(dir: String): Blocker? {
        val p = session.projectAt(dir) ?: return Blocker.NO_PROJECT
        val video = p.subtitles?.video ?: return Blocker.NO_VIDEO
        if (!video.hasAudio) return Blocker.NO_SOUND
        val doc = p.subtitles?.current?.let { versions.read(dir, it) } ?: return Blocker.NO_LINES
        return if (asked(doc).isEmpty()) Blocker.ALL_CONFIRMED else null
    }

    enum class Blocker { NO_PROJECT, NO_VIDEO, NO_SOUND, NO_LINES, ALL_CONFIRMED }

    /** What Find speakers would send now: every line whose speaker the user has not confirmed, in parts. Null when blocked. */
    fun plan(dir: String): DubSpeakerRequest? {
        if (blocker(dir) != null) return null
        val p = session.projectAt(dir) ?: return null
        val doc = p.subtitles?.current?.let { versions.read(dir, it) } ?: return null
        val lines = asked(doc).map { SpeakerPass.Line(it.id, it.startMs, it.endMs) }
        val parts = SpeakerPass.plan(lines).mapIndexed { i, c -> SpeakerPartSpec("p${i + 1}", c.lines.map { SpeakerLineSpec(it.id, it.startMs, it.endMs) }) }
        return DubSpeakerRequest(VideoTranscriber.videoKey(p.subtitles!!.video!!), doc.lang, parts, known(p, doc))
    }

    /** The cost range of [request]: each line's clip (± the pad) and up to the known speakers' samples per part. */
    fun estimate(request: DubSpeakerRequest): CostEstimate {
        var speakers = request.known.size
        val parts = request.parts.map { part ->
            val clips = part.lines.sumOf { it.endMs - it.startMs + 2 * SpeakerPass.LINE_PAD_MS }
            val samples = minOf(speakers, MAX_SAMPLES) * SpeakerPass.SAMPLE_MS
            speakers = minOf(speakers + NEW_PER_PART, MAX_SAMPLES)
            (clips + samples) to part.lines.size
        }
        val bytes = parts.sumOf { it.first } * SpanPcm.RATE * 2 / 1000
        return CostEstimate.speakerPass(parts, bytes, rates)
    }

    suspend fun enqueue(runner: AiJobRunner, dir: String, request: DubSpeakerRequest, limitTokens: Long? = null, highTokens: Long = 0): String {
        val project = session.projectAt(dir) ?: error("The project in $dir cannot be read")
        val id = "ds-${project.id}-${clock.now().toEpochMilliseconds()}-${kotlin.random.Random.nextInt(0x1000000).toString(16)}"
        fs.createDirectories(VideoTranscriber.jobDir(dir, id))
        fs.writeDurably(joinPath(VideoTranscriber.jobDir(dir, id), VideoTranscriber.REQUEST),
            CoreJson.encodeToString(DubSpeakerRequest.serializer(), request).encodeToByteArray())
        val key = Sha256.hex((listOf(project.id, request.videoKey) + request.parts.flatMap { p -> p.lines.map { "${it.cue}:${it.startMs}-${it.endMs}" } })
            .joinToString("|").encodeToByteArray())
        return runner.enqueue(AiJob(id, AiJobKind.DUB_SPEAKERS, dir, request.parts.map { it.id }, rpm = RPM, inputKey = key).withBudget(limitTokens, highTokens))
    }

    /** True when part [item] of job [jobId] is saved. */
    fun isItemDone(dir: String, jobId: String, item: String): Boolean = fs.exists(joinPath(VideoTranscriber.jobDir(dir, jobId), "$item.json"))

    /** The summary of a joined job, or null while it is not joined. */
    fun result(dir: String, jobId: String): DubSpeakerResult? = runCatching {
        CoreJson.decodeFromString(DubSpeakerResult.serializer(), fs.read(joinPath(VideoTranscriber.jobDir(dir, jobId), VideoTranscriber.RESULT)).decodeToString())
    }.getOrNull()

    /**
     * Part [item] of job [jobId]: [AiItemPaused] when the model is only busy (Resume goes on), an exception when it
     * failed (the job keeps this part and the rest; saved parts stay). The last part joins the answers into the project.
     */
    suspend fun runItem(dir: String, jobId: String, item: String) {
        val folder = VideoTranscriber.jobDir(dir, jobId)
        val request = request(dir, jobId) ?: error("This speaker job's request is missing in $dir")
        val index = request.parts.indexOfFirst { it.id == item }.takeIf { it >= 0 } ?: error("This speaker job has an unknown part: $item")
        if (!isItemDone(dir, jobId, item)) {
            val p = provider ?: error(NO_GEMINI)
            val before = request.parts.take(index).map { part(folder, it.id) ?: error("Part ${it.id} of this speaker job is missing; start again") }
            val known = before.lastOrNull()?.speakers ?: request.known
            val movie = movie(dir, request)
            val spec = request.parts[index]
            val clips = timedAiStage(AiTimingStage.MEDIA_PREP) { clips(movie, spec.lines, folder) }
            val samples = timedAiStage(AiTimingStage.MEDIA_PREP) { samples(movie, known, folder) }
            val chunk = SpeakerPass.Chunk(spec.lines.first().startMs, spec.lines.maxOf { it.endMs }, spec.lines.map { SpeakerPass.Line(it.cue, it.startMs, it.endMs) })
            when (val r = SpeakerPass(p).run(chunk, clips, known.map { it.toKnown() }, samples, request.lang)) {
                is AiResult.Ok -> timedAiStage(AiTimingStage.SAVE) {
                    val o = r.value
                    val times = (request.parts.flatMap { it.lines } + known.mapNotNull { it.sample }).associateBy { it.cue }
                    val sampleOf = o.samples.associate { it.speakerId to it.lineId }
                    val speakers = o.speakers.map { s ->
                        val old = known.firstOrNull { it.id == s.id }
                        SpeakerSpec(s.id, s.gender, s.ageGroup, s.voice, s.name.takeIf { s.confirmed }, s.confirmed,
                            old?.sample ?: sampleOf[s.id]?.let { times[it] })
                    }
                    val usage = r.usage
                    val saved = DubSpeakerPart(o.lines, o.unresolved, speakers, usage?.model,
                        usage?.let { (it.promptTokens ?: 0).toLong() + (it.outputTokens ?: 0) + (it.thoughtTokens ?: 0) }?.takeIf { it > 0 })
                    val path = joinPath(folder, "$item.json")
                    fs.writeDurably("$path.tmp", CoreJson.encodeToString(DubSpeakerPart.serializer(), saved).encodeToByteArray())
                    fs.atomicMove("$path.tmp", path)
                }
                is AiResult.RateLimited -> throw AiItemPaused(r.pauseText(p.service))
                is AiResult.Failed -> if (r.isBusy()) throw AiItemPaused(r.pauseText(p.service)) else error(aiDetail(p.service, r.msg))
                is AiResult.Deferred -> error(r.instruction)
            }
        }
        finish(dir, jobId, request, index)
    }

    /**
     * Once every part is saved (and not yet joined): the answers join the current `st` and `dubbing.speakers`. Part
     * [index] was just saved; while a later part is not, nothing joins yet. A saved part that cannot be read fails the
     * job, so it never ends as done without its answers.
     */
    private fun finish(dir: String, jobId: String, request: DubSpeakerRequest, index: Int) {
        val folder = VideoTranscriber.jobDir(dir, jobId)
        if (fs.exists(joinPath(folder, VideoTranscriber.RESULT))) return
        if (request.parts.drop(index + 1).any { !isItemDone(dir, jobId, it.id) }) return
        val parts = request.parts.map { part(folder, it.id) ?: error("Part ${it.id} of this speaker job cannot be read; start again") }
        val answers = parts.fold(emptyMap<String, String?>()) { acc, p -> acc + p.lines }
        val unresolved = parts.flatMap { it.unresolved.keys }.toSet() - answers.keys
        val found = parts.last().speakers
        val project = session.projectAt(dir) ?: error("The project in $dir cannot be read")
        var problem: String? = null
        var result: DubSpeakerResult? = null
        val updated = session.update(dir, project.id) { p ->
            if (p.subtitles?.video?.let(VideoTranscriber::videoKey) != request.videoKey) { problem = VIDEO_CHANGED; return@update p }
            val tool = p.subtitles ?: SubtitlesTool()
            val doc = tool.current?.let { versions.read(dir, it) } ?: run { problem = NO_LINES; return@update p }
            var suggested = 0; var unsure = 0; var kept = 0
            val cues = doc.cues.map { c ->
                when {
                    DubSpeakers.confidence(c) == SpeakerConfidence.CONFIRMED && (c.id in answers || c.id in unresolved) -> c.also { kept++ }
                    c.id in answers -> answers[c.id].let { s ->
                        if (s == null) unsure++ else suggested++
                        c.copy(speaker = s, speakerConfidence = if (s == null) SpeakerConfidence.UNSURE else SpeakerConfidence.SUGGESTED)
                    }
                    c.id in unresolved -> c.copy(speaker = null, speakerConfidence = SpeakerConfidence.UNSURE).also { unsure++ }
                    else -> c
                }
            }
            val speakers = merge(p.dubbing?.speakers.orEmpty(), found, cues)
            result = DubSpeakerResult(speakers.size, suggested, unsure, kept)
            if (cues == doc.cues && speakers == p.dubbing?.speakers.orEmpty()) return@update p
            val next = doc.copy(derivedFrom = tool.current, cues = cues)
            when (val put = ArtifactStore(fs, dir, clock).put(CoreJson.encodeToString(SubtitleDoc.serializer(), next).encodeToByteArray(), ArtifactKind.SUBTITLES, "json")) {
                is CoreResult.Ok -> p.copy(subtitles = tool.copy(current = put.value.id),
                    dubbing = p.dubbing?.let { d -> DubRules.afterEdit(d, next, doc).copy(speakers = speakers) })
                is CoreResult.Err -> { problem = put.error.message; p }
            }
        }
        problem?.let { error(it) }
        (updated as? CoreResult.Err)?.let { error(it.error.message) }
        fs.writeDurably(joinPath(folder, VideoTranscriber.RESULT), CoreJson.encodeToString(DubSpeakerResult.serializer(), result!!).encodeToByteArray())
    }

    private fun request(dir: String, jobId: String): DubSpeakerRequest? = runCatching {
        CoreJson.decodeFromString(DubSpeakerRequest.serializer(), fs.read(joinPath(VideoTranscriber.jobDir(dir, jobId), VideoTranscriber.REQUEST)).decodeToString())
    }.getOrNull()

    private fun part(folder: String, item: String): DubSpeakerPart? = runCatching {
        CoreJson.decodeFromString(DubSpeakerPart.serializer(), fs.read(joinPath(folder, "$item.json")).decodeToString())
    }.getOrNull()

    private fun movie(dir: String, request: DubSpeakerRequest): String {
        val project = session.projectAt(dir) ?: error("The project in $dir cannot be read")
        val video = project.subtitles?.video ?: error("${project.name} has no video")
        if (VideoTranscriber.videoKey(video) != request.videoKey) error(VIDEO_CHANGED)
        if (!video.hasAudio) error(NO_SOUND)
        return joinPath(dir, video.file)
    }

    /** Each line's own sound (± [SpeakerPass.LINE_PAD_MS]) as a 16 kHz WAV, from one read of the part's span. */
    private suspend fun clips(movie: String, lines: List<SpeakerLineSpec>, folder: String): Map<String, ByteArray> {
        val from = (lines.first().startMs - SpeakerPass.LINE_PAD_MS).coerceAtLeast(0)
        val to = lines.maxOf { it.endMs } + SpeakerPass.LINE_PAD_MS
        val pcm = read(movie, from, to, folder)
        return lines.associate { l -> l.cue to wav(pcm, from, l.startMs - SpeakerPass.LINE_PAD_MS, l.endMs + SpeakerPass.LINE_PAD_MS) }
    }

    /** The known speakers' samples, each cut once and kept in the job folder (`sample-<cue>.wav`). */
    private suspend fun samples(movie: String, known: List<SpeakerSpec>, folder: String): List<VoiceSample> = known.mapNotNull { s ->
        val l = s.sample ?: return@mapNotNull null
        val path = joinPath(folder, "sample-${l.cue}.wav")
        val bytes = runCatching { fs.read(path) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: run {
            val from = (l.startMs - SpeakerPass.LINE_PAD_MS).coerceAtLeast(0)
            wav(read(movie, from, l.endMs + SpeakerPass.LINE_PAD_MS, folder), from, from, l.endMs + SpeakerPass.LINE_PAD_MS)
                .also { fs.writeDurably(path, it) }
        }
        VoiceSample(s.id, bytes, MIME, l.cue)
    }

    private suspend fun read(movie: String, fromMs: Long, toMs: Long, folder: String): SpanPcm.Result.Read {
        val r = sound?.read(movie, fromMs, toMs, folder) ?: run {
            val runner = media?.runner ?: error(NO_FFMPEG)
            val ffmpeg = media.ffmpeg() ?: error(NO_FFMPEG)
            withContext(Dispatchers.Default) { SpanPcm(runner, ffmpeg, fs).read(movie, fromMs, toMs, folder) }
        }
        return when (r) {
            is SpanPcm.Result.Read -> r
            is SpanPcm.Result.Failed -> error("Cannot read the sound: ${r.reason}")
        }
    }

    companion object {
        /** Requests per minute (a part is one request; the pass is light, like a translation batch). */
        const val RPM = 6

        /** At most this many voice samples go with a request (the speakers with the most lines first would be better). */
        const val MAX_SAMPLES = 8

        /** New speakers assumed per part for the estimate. */
        private const val NEW_PER_PART = 2
        const val MIME = "audio/wav"

        const val NO_GEMINI = "Gemini is not set up, so the speakers cannot be found."
        const val NO_FFMPEG = VideoTranscriber.NO_FFMPEG
        const val NO_SOUND = "The video has no sound."
        const val NO_LINES = "The project has no lines."
        const val VIDEO_CHANGED = "The video changed since Find speakers started; start it again."

        /** Lines the pass asks about: text and a length, and a speaker the user has not confirmed. */
        internal fun asked(doc: SubtitleDoc) = doc.cues.filter { c ->
            c.endMs > c.startMs && (c.text.isNotBlank() || !c.spokenMy.isNullOrBlank()) && DubSpeakers.confidence(c) != SpeakerConfidence.CONFIRMED
        }

        /**
         * The speakers a run starts from: the confirmed ones and those a confirmed line uses, each with a sample — its own,
         * else its confirmed line closest to [SpeakerPass.SAMPLE_MS].
         */
        internal fun known(p: Project, doc: SubtitleDoc): List<SpeakerSpec> {
            val confirmedLines = doc.cues.filter { it.speaker != null && DubSpeakers.confidence(it) == SpeakerConfidence.CONFIRMED }
            val used = confirmedLines.mapNotNull { it.speaker }.toSet()
            return DubSpeakers.sorted(p.dubbing?.speakers.orEmpty().filter { it.confirmed || it.id in used }).map { s ->
                val own = s.sampleCue?.let { id -> doc.cues.firstOrNull { it.id == id } }
                val line = own ?: confirmedLines.filter { it.speaker == s.id }.minByOrNull { kotlin.math.abs(it.endMs - it.startMs - SpeakerPass.SAMPLE_MS) }
                SpeakerSpec(s.id, s.gender, s.ageGroup, s.voiceEn, s.nameMy.takeIf { s.confirmed && it.isNotBlank() }, s.confirmed,
                    line?.let { SpeakerLineSpec(it.id, it.startMs, it.endMs) })
            }
        }

        /**
         * `dubbing.speakers` after a run: every confirmed speaker and every speaker a line still uses keeps what the user
         * set (an unconfirmed one may get the pass's age and description where it had none); the pass's new ones join
         * unconfirmed; unconfirmed speakers no line uses any more are dropped. The pass's gender never joins (Find speakers'
         * gender missed its gate, 65 % of 90 %) — it stays in the job's parts only; the user chooses it.
         */
        internal fun merge(old: List<DubSpeaker>, found: List<SpeakerSpec>, cues: List<io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue>): List<DubSpeaker> {
            val used = cues.mapNotNull { it.speaker }.toSet()
            val byId = found.associateBy { it.id }
            val kept = old.filter { it.confirmed || it.id in used }.map { s ->
                val f = byId[s.id]
                if (s.confirmed || f == null) s
                else s.copy(ageGroup = if (s.ageGroup == CastAge.UNKNOWN) f.ageGroup else s.ageGroup,
                    voiceEn = s.voiceEn.ifBlank { f.voiceEn }, sampleCue = s.sampleCue ?: f.sample?.cue)
            }
            val have = kept.map { it.id }.toSet()
            val added = found.filter { it.id !in have && it.id in used }.map { f ->
                DubSpeaker(f.id, ageGroup = f.ageGroup, confirmed = false, voiceEn = f.voiceEn, sampleCue = f.sample?.cue)
            }
            return DubSpeakers.sorted(kept + added)
        }

        /** [from]-based [pcm] between [startMs] and [endMs] (kept inside it) as a WAV. */
        private fun wav(pcm: SpanPcm.Result.Read, from: Long, startMs: Long, endMs: Long): ByteArray {
            val a = ((startMs - from).coerceAtLeast(0) * pcm.rate / 1000).toInt().coerceIn(0, pcm.samples.size)
            val b = ((endMs - from) * pcm.rate / 1000).toInt().coerceIn(a, pcm.samples.size)
            return PcmWav.encode(pcm.rate, FloatArray(b - a) { pcm.samples[a + it] / 32768f })
        }

        private fun SpeakerSpec.toKnown() = KnownSpeaker(id, gender, ageGroup, voiceEn, name, confirmed)
    }
}
