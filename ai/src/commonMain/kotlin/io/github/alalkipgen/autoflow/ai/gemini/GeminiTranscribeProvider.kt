package io.github.alalkipgen.autoflow.ai.gemini

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.SceneSpan
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.Transcript
import io.github.alalkipgen.autoflow.ai.TranscriptSegment
import io.github.alalkipgen.autoflow.ai.config.WatchThinking
import io.github.alalkipgen.autoflow.ai.retry.Attempt
import io.github.alalkipgen.autoflow.ai.retry.JsonWire
import io.github.alalkipgen.autoflow.ai.retry.ModelChain
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.ai.speakers.SpeakerPrompt
import io.github.alalkipgen.autoflow.ai.speakers.SpeakerRequest
import io.ktor.client.HttpClient
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.Json

/**
 * Lyric timing with Gemini audio input: the song goes inline (`inlineData`, so at most [MAX_AUDIO_BYTES]) with
 * the known lyric lines, and the structured answer gives each line's start / end in seconds. Without lines it
 * transcribes into timed segments. An answer that misses or repeats a line is retried / falls back like invalid JSON.
 */
class GeminiTranscribeProvider(
    private val http: HttpClient,
    private val apiKey: suspend () -> String?,
    private val candidates: List<String>,
    private val chain: ModelChain = ModelChain(),
    private val baseUrl: String = GeminiTextProvider.DEFAULT_BASE_URL,
    /** Chatbox AI sends the same prompts and audio as OpenAI-compatible chat completions (`input_audio`). */
    private val wire: JsonWire = GeminiJsonWire(http, baseUrl),
    /** The model picked in Settings (Chatbox AI), tried before [candidates]; null = only [candidates]. */
    private val picked: () -> String? = { null },
    /**
     * What a lyric or scene transcription asks each model to think (Gemini `thinkingConfig`, the same forms as
     * `text.thinking`); [WatchThinking.Default] (the default) sends nothing, so the model thinks as it does by default.
     */
    private val thinking: (String) -> WatchThinking = { WatchThinking.Default },
) : TranscribeProvider {
    override suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<Transcript> = chain.reading { transcribeOnce(audio, lang, mime, lines) }

    private suspend fun transcribeOnce(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<Transcript> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", wire.noKey)
        if (audio.isEmpty()) return AiResult.Failed("empty_audio", "Audio is empty")
        if (audio.size > MAX_AUDIO_BYTES) {
            return AiResult.Failed("audio_too_big", "The song is too big to send (${audio.size / 1_000_000} MB, at most ${MAX_AUDIO_BYTES / 1_000_000} MB)")
        }
        val (prompt, schema) = if (lines.isEmpty()) transcribePrompt(lang) to SEGMENTS_SCHEMA else alignPrompt(lang, lines) to LINES_SCHEMA
        val body = bodies(prompt, schema, mime to audio)
        return chain.run<Transcript>(models(), key) { model, k ->
            when (val a: Attempt<JsonElement> = wire.post(model, k, body(model))) {
                is Attempt.Success -> {
                    val segments = if (lines.isEmpty()) segments(a.value) else aligned(a.value, lines)
                    if (segments == null) {
                        Attempt.Transient("invalid_timings", "$model did not time every lyric line")
                    } else {
                        a.carrying(Transcript(lang, segments))
                    }
                }
                is Attempt.Transient -> a
                is Attempt.Limited -> a
                is Attempt.Unavailable -> a
                is Attempt.Fatal -> a
            }
        }
    }

    /**
     * Scene transcription: the joined scene audio inline, the prompt listing "scene i: start–end s" in this audio's
     * time, the answer `{scenes:[{scene, lines:[{start, end, text}]}]}`. A missing or repeated scene, or a line outside
     * its scene (more than [SCENE_TOLERANCE_MS], also read as clock times) for over [MAX_OUTSIDE_SHARE] of the
     * lines, is asked once more, then fails ("invalid_scenes", not a busy model); fewer such lines are dropped.
     */
    override suspend fun transcribeScenes(audio: ByteArray, mime: String, scenes: List<SceneSpan>, lang: String?): AiResult<List<List<TranscriptSegment>>> = chain.reading { transcribeScenesOnce(audio, mime, scenes, lang) }

    private suspend fun transcribeScenesOnce(audio: ByteArray, mime: String, scenes: List<SceneSpan>, lang: String?): AiResult<List<List<TranscriptSegment>>> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", wire.noKey)
        if (audio.isEmpty()) return AiResult.Failed("empty_audio", "Audio is empty")
        if (scenes.isEmpty()) return AiResult.Failed("no_scenes", "No scenes to transcribe")
        if (audio.size > MAX_AUDIO_BYTES) {
            return AiResult.Failed("audio_too_big", "The scenes' sound is too big to send (${audio.size / 1_000_000} MB, at most ${MAX_AUDIO_BYTES / 1_000_000} MB)")
        }
        val body = bodies(scenesPrompt(scenes, lang), SCENES_SCHEMA, mime to audio)
        var invalid = 0
        return chain.run<List<List<TranscriptSegment>>>(models(), key) { model, k ->
            when (val a: Attempt<JsonElement> = wire.post(model, k, body(model))) {
                is Attempt.Success -> {
                    val lines = sceneLines(a.value, scenes)
                    when {
                        lines != null -> a.carrying(lines)
                        ++invalid < 2 -> Attempt.Transient("invalid_scenes", "$model did not give every scene's lines inside its time")
                        else -> Attempt.Fatal("invalid_scenes", "$model did not give every scene's lines inside its time (asked twice)")
                    }
                }
                is Attempt.Transient -> a
                is Attempt.Limited -> a
                is Attempt.Unavailable -> a
                is Attempt.Fatal -> a
            }
        }
    }

    /**
     * One call's request body per model: built once for each distinct [thinking] (the audio base64-encoded once per
     * setting). Without a setting it is [JsonWire.body] as it is, byte for byte.
     */
    private fun bodies(prompt: String, schema: JsonSchema, media: Pair<String, ByteArray>): (String) -> String {
        val built = mutableMapOf<WatchThinking, String>()
        return { model ->
            val t = thinking(model)
            built.getOrPut(t) {
                if (t == WatchThinking.Default) wire.body(prompt, schema, system = null, temperature = null, media = media)
                else wire.partsBody(listOf(WirePart.Media(media.first, media.second), WirePart.Text(prompt)), schema, null, null, null, t)
            }
        }
    }

    /**
     * Read back: each clip inline between its marker texts, then the prompt; the raw answer is checked by
     * `ai/readback` (every n once, repairs ask only the invalid clips). All clips together stay under [MAX_AUDIO_BYTES].
     */
    override suspend fun readClips(clips: List<ReadClip>, lang: String, note: String?): AiResult<JsonElement> = chain.reading { readClipsOnce(clips, lang, note) }

    private suspend fun readClipsOnce(clips: List<ReadClip>, lang: String, note: String?): AiResult<JsonElement> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", wire.noKey)
        if (clips.isEmpty() || clips.any { it.audio.isEmpty() }) return AiResult.Failed("empty_audio", "Audio is empty")
        val bytes = clips.sumOf { it.audio.size.toLong() }
        if (bytes > MAX_AUDIO_BYTES) {
            return AiResult.Failed("audio_too_big", "The clips are too big to send together (${bytes / 1_000_000} MB, at most ${MAX_AUDIO_BYTES / 1_000_000} MB)")
        }
        val parts = clips.flatMap { listOf(WirePart.Text(clipStart(it.n)), WirePart.Media(it.mime, it.audio), WirePart.Text(clipEnd(it.n))) } +
            WirePart.Text(readBackPrompt(clips.map { it.n }, lang, note))
        val body = wire.partsBody(parts, CLIPS_SCHEMA, system = null, temperature = null)
        return chain.run(models(), key) { model, k -> wire.post(model, k, body) }
    }

    /** Speaker pass (the speaker bench and Find speakers): [SpeakerPrompt.parts] (samples, then each line's sound between markers, then the text). */
    override suspend fun speakerLines(request: SpeakerRequest): AiResult<JsonElement> = chain.reading { speakerLinesOnce(request) }

    private suspend fun speakerLinesOnce(request: SpeakerRequest): AiResult<JsonElement> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", wire.noKey)
        if (request.lines.isEmpty() || request.lines.any { it.audio.isEmpty() }) return AiResult.Failed("empty_audio", "Audio is empty")
        val bytes = request.lines.sumOf { it.audio.size.toLong() } + request.samples.sumOf { it.audio.size.toLong() }
        if (bytes > MAX_AUDIO_BYTES) {
            return AiResult.Failed("audio_too_big", "The lines are too big to send together (${bytes / 1_000_000} MB, at most ${MAX_AUDIO_BYTES / 1_000_000} MB)")
        }
        val body = wire.partsBody(SpeakerPrompt.parts(request), SpeakerPrompt.SCHEMA, system = null, temperature = null)
        return chain.run(models(), key) { model, k -> wire.post(model, k, body) }
    }

    private fun models(): List<String> = (listOfNotNull(picked()?.trim()?.takeIf { it.isNotEmpty() }) + candidates).distinct()

    companion object {
        /** Inline request data is limited to 20 MB; base64 adds a third. */
        const val MAX_AUDIO_BYTES = 14_000_000

        /** How far a line may lie outside its scene (rounding of one-decimal seconds) before the answer is invalid. */
        const val SCENE_TOLERANCE_MS = 500L

        internal fun scenesPrompt(scenes: List<SceneSpan>, lang: String?): String = buildString {
            append("The audio joins ").append(scenes.size).append(if (scenes.size == 1) " scene" else " scenes")
            append(" of a movie, one after another. Their times in this audio, in seconds:\n")
            scenes.forEachIndexed { i, s -> append("scene ").append(i + 1).append(": ").append(secs(s.startMs)).append('–').append(secs(s.endMs)).append(" s\n") }
            append("\nTranscribe what the people say in each scene, in the language they speak (do not translate")
            if (!lang.isNullOrBlank()) append("; it is probably ").append(lang)
            append("). For every spoken line give its text and when it starts (start) and ends (end), in seconds from ")
            append("the beginning of this audio with one decimal (83.5 = 1:23.5, 600.0 = 10:00); every line lies inside its scene's times. Music, sound ")
            append("effects and silence are not lines: a scene without speech has an empty list. Answer every scene ")
            append("number exactly once.")
        }

        fun clipStart(n: Int) = "--- START OF CLIP $n ---"
        fun clipEnd(n: Int) = "--- END OF CLIP $n ---"

        internal fun readBackPrompt(numbers: List<Int>, lang: String, note: String?): String = buildString {
            append(if (numbers.size == 1) "The clip above is" else "The ${numbers.size} clips above are")
            append(" generated speech, each between its markers (--- START OF CLIP n --- and --- END OF CLIP n ---). ")
            append("The language is ").append(if (lang == "my") "Burmese (Myanmar script)" else lang).append(". ")
            append("Write down exactly what is said in each clip, word for word, as you hear it: do not correct, complete, ")
            append("shorten or translate it, and write numbers the way they are spoken. Answer every clip number exactly ")
            append("once: ").append(numbers.joinToString(", ")).append('.')
            if (!note.isNullOrBlank()) append("\n\n").append(note)
        }

        internal val CLIPS_SCHEMA = schema(
            """{"type":"object","properties":{"clips":{"type":"array","items":{"type":"object","properties":{""" +
                """"n":{"type":"integer"},"text":{"type":"string"}},"required":["n","text"]}}},"required":["clips"]}""",
        )

        /** One decimal, rounded: 42_480 → "42.5". */
        private fun secs(ms: Long): String { val d = (ms + 50) / 100; return "${d / 10}.${d % 10}" }

        /**
         * At most this share of an answer's lines may be dropped (outside their scene, or past the
         * audio), and at most this share may start more than [BACK_MS] before the line above it in scene order; more
         * means another time base (each scene from 0) and the answer is asked again.
         */
        const val MAX_OUTSIDE_SHARE = 0.25

        /** How far a line may start before the one above it (scene order) without counting as going back. */
        const val BACK_MS = 1_000L

        private class RawLine(val scene: Int, val start: Double, val end: Double, val text: String)

        private class Placed(val byScene: List<List<TranscriptSegment>>, val dropped: Int, val back: Int)

        /**
         * Each scene's lines (audio time, kept inside the scene), or null when the answer is not usable.
         *
         * Clock times (seen in the cost bench, runs 47222736301 and 47225233356): models often write a time from a minute on as a
         * clock with the colon left out — 157.7 for 1:57.7, 926.1 for 9:26.1 — and then give a line the scene whose
         * seconds match that number, not its own. So an answer with a time of 100 or more is also read as clock times
         * (minutes · 100 + seconds; a seconds part of 60 or more cannot be one, and drops its line), each line in the
         * scene its start falls in when it is not in its own; that reading wins when it drops fewer lines. Either way a
         * line that overlaps its scene (within [SCENE_TOLERANCE_MS]) is clipped to it, and one still outside every
         * scene is dropped — up to [MAX_OUTSIDE_SHARE] of the lines.
         */
        internal fun sceneLines(value: JsonElement, scenes: List<SceneSpan>): List<List<TranscriptSegment>>? {
            val items = ((value as? JsonObject)?.get("scenes") as? JsonArray) ?: return null
            val seen = mutableSetOf<Int>()
            val raw = mutableListOf<RawLine>()
            for (item in items) {
                val o = item as? JsonObject ?: return null
                val n = o.num("scene")?.toInt() ?: return null
                if (n !in 1..scenes.size || !seen.add(n)) return null
                val lines = (o["lines"] as? JsonArray) ?: return null
                for (line in lines) {
                    val l = line as? JsonObject ?: return null
                    val start = l.num("start") ?: return null
                    val end = l.num("end") ?: return null
                    val text = (l["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (text.isNotEmpty()) raw += RawLine(n - 1, start, maxOf(start, end), text)
                }
            }
            if (seen.size != scenes.size) return null
            val lines = raw.sortedBy { it.scene }
            val seconds = place(lines, scenes, ::ms, byTime = false)
            val clock = if (lines.any { it.end >= 100.0 }) place(lines, scenes, ::clockMs, byTime = true) else null
            val best = if (clock != null && clock.dropped < seconds.dropped) clock else seconds
            if (best.dropped > lines.size * MAX_OUTSIDE_SHARE) return null
            if (best.back > maxOf(1.0, (lines.size - 1) * MAX_OUTSIDE_SHARE)) return null
            return best.byScene
        }

        private fun place(lines: List<RawLine>, scenes: List<SceneSpan>, read: (Double) -> Long?, byTime: Boolean): Placed {
            val out = List(scenes.size) { mutableListOf<TranscriptSegment>() }
            var dropped = 0
            var back = 0
            var previous: Long? = null
            for (l in lines) {
                val start = read(l.start)
                val end = read(l.end)
                if (start == null || end == null) {
                    dropped++
                    continue
                }
                if (previous != null && start < previous - BACK_MS) back++
                previous = start
                val own = scenes[l.scene]
                val k = when {
                    end >= own.startMs - SCENE_TOLERANCE_MS && start <= own.endMs + SCENE_TOLERANCE_MS -> l.scene
                    byTime -> scenes.indexOfFirst { start >= it.startMs && start < it.endMs }.takeIf { it >= 0 }
                    else -> null
                }
                if (k == null) {
                    dropped++
                    continue
                }
                val span = scenes[k]
                val from = start.coerceIn(span.startMs, span.endMs)
                out[k] += TranscriptSegment(from, maxOf(start, end).coerceIn(from, span.endMs), l.text)
            }
            return Placed(out.map { it.sortedBy { s -> s.startMs } }, dropped, back)
        }

        private fun ms(seconds: Double): Long = (seconds * 1000).roundToLong()

        /** 157.7 → 117 700 (1:57.7); under 100 it is seconds as written; null when the seconds part is 60 or more. */
        private fun clockMs(t: Double): Long? {
            val minutes = (t / 100).toLong()
            if (minutes == 0L) return ms(t)
            val secs = t - minutes * 100
            return if (secs >= 60.0) null else ms(minutes * 60 + secs)
        }

        internal fun alignPrompt(lang: String, lines: List<String>): String = buildString {
            append("The audio is a song (language: ").append(lang).append("). Below are its lyric lines, numbered, in the order they are sung; ")
            append("each line is sung once. For every line give when the singer starts it (start) and finishes it (end), ")
            append("in seconds from the beginning of the audio with one decimal (83.5 = 1:23.5). Listen to the vocals, ")
            append("not the instruments; lines never overlap and starts only increase. Answer every line number exactly once.\n\n")
            lines.forEachIndexed { i, line -> append(i + 1).append(". ").append(line).append('\n') }
        }

        internal fun transcribePrompt(lang: String): String =
            "Transcribe the vocals of this audio (language: $lang) line by line. For each sung line give its text and " +
                "when it starts and ends, in seconds from the beginning with one decimal."

        /** One segment per line in order, or null when a line is missing, repeated or has no valid start. */
        internal fun aligned(value: JsonElement, lines: List<String>): List<TranscriptSegment>? {
            val items = ((value as? JsonObject)?.get("lines") as? JsonArray) ?: return null
            val byLine = mutableMapOf<Int, Pair<Double, Double?>>()
            for (item in items) {
                val o = item as? JsonObject ?: return null
                val n = o.num("line")?.toInt() ?: return null
                val start = o.num("start")?.takeIf { it >= 0 } ?: return null
                if (n !in 1..lines.size || n in byLine) return null
                byLine[n] = start to o.num("end")
            }
            if (byLine.size != lines.size) return null
            return lines.indices.map { i ->
                val (start, end) = byLine.getValue(i + 1)
                val startMs = (start * 1000).roundToLong()
                TranscriptSegment(startMs, end?.let { (it * 1000).roundToLong() }?.takeIf { it > startMs } ?: startMs, lines[i])
            }
        }

        internal fun segments(value: JsonElement): List<TranscriptSegment>? {
            val items = ((value as? JsonObject)?.get("segments") as? JsonArray) ?: return null
            return items.mapNotNull { item ->
                val o = item as? JsonObject ?: return@mapNotNull null
                val text = (o["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val start = o.num("start") ?: return@mapNotNull null
                val end = o.num("end") ?: start
                if (text.isEmpty() || start < 0) null else TranscriptSegment((start * 1000).roundToLong(), (maxOf(end, start) * 1000).roundToLong(), text)
            }.sortedBy { it.startMs }
        }

        private fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.intOrNull?.toDouble() }

        private fun schema(text: String) = JsonSchema(Json.parseToJsonElement(text).jsonObject)

        internal val LINES_SCHEMA = schema(
            """{"type":"object","properties":{"lines":{"type":"array","items":{"type":"object","properties":{""" +
                """"line":{"type":"integer"},"start":{"type":"number"},"end":{"type":"number"}},"required":["line","start","end"]}}},"required":["lines"]}""",
        )
        internal val SCENES_SCHEMA = schema(
            """{"type":"object","properties":{"scenes":{"type":"array","items":{"type":"object","properties":{""" +
                """"scene":{"type":"integer"},"lines":{"type":"array","items":{"type":"object","properties":{""" +
                """"start":{"type":"number"},"end":{"type":"number"},"text":{"type":"string"}},"required":["start","end","text"]}}},""" +
                """"required":["scene","lines"]}}},"required":["scenes"]}""",
        )
        internal val SEGMENTS_SCHEMA = schema(
            """{"type":"object","properties":{"segments":{"type":"array","items":{"type":"object","properties":{""" +
                """"text":{"type":"string"},"start":{"type":"number"},"end":{"type":"number"}},"required":["text","start","end"]}}},"required":["segments"]}""",
        )
    }
}
