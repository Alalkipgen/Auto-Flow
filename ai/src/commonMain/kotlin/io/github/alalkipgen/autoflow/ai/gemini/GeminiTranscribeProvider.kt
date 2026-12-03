package io.github.alalkipgen.autoflow.ai.gemini

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.SceneSpan
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.Transcript
import io.github.alalkipgen.autoflow.ai.TranscriptSegment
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
 * Lyric timing with Gemini audio input (D-31): the song goes inline (`inlineData`, so at most [MAX_AUDIO_BYTES]) with
 * the known lyric lines, and the structured answer gives each line's start / end in seconds. Without lines it
 * transcribes into timed segments. An answer that misses or repeats a line is retried / falls back like invalid JSON.
 */
class GeminiTranscribeProvider(
    private val http: HttpClient,
    private val apiKey: suspend () -> String?,
    private val candidates: List<String>,
    private val chain: ModelChain = ModelChain(),
    private val baseUrl: String = GeminiTextProvider.DEFAULT_BASE_URL,
    /** F-4: Chatbox AI sends the same prompts and audio as OpenAI-compatible chat completions (`input_audio`). */
    private val wire: JsonWire = GeminiJsonWire(http, baseUrl),
    /** D-109: the model picked in Settings (Chatbox AI), tried before [candidates]; null = only [candidates]. */
    private val picked: () -> String? = { null },
) : TranscribeProvider {
    override suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<Transcript> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", wire.noKey)
        if (audio.isEmpty()) return AiResult.Failed("empty_audio", "Audio is empty")
        if (audio.size > MAX_AUDIO_BYTES) {
            return AiResult.Failed("audio_too_big", "The song is too big to send (${audio.size / 1_000_000} MB, at most ${MAX_AUDIO_BYTES / 1_000_000} MB)")
        }
        val (prompt, schema) = if (lines.isEmpty()) transcribePrompt(lang) to SEGMENTS_SCHEMA else alignPrompt(lang, lines) to LINES_SCHEMA
        val body = wire.body(prompt, schema, system = null, temperature = null, media = mime to audio)
        return chain.run<Transcript>(models()) { model ->
            when (val a: Attempt<JsonElement> = wire.post(model, key, body)) {
                is Attempt.Success -> {
                    val segments = if (lines.isEmpty()) segments(a.value) else aligned(a.value, lines)
                    if (segments == null) {
                        Attempt.Transient("invalid_timings", "$model did not time every lyric line")
                    } else {
                        Attempt.Success(Transcript(lang, segments), a.promptTokens, a.outputTokens)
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
     * 5B-1 / D-44 scene mode: the joined scene audio inline, the prompt listing "scene i: start–end s" in this audio's
     * time, the answer `{scenes:[{scene, lines:[{start, end, text}]}]}`. A missing or repeated scene, or a line outside
     * its scene (more than [SCENE_TOLERANCE_MS], also read as a clock time — D-226) for over [MAX_OUTSIDE_SHARE] of the
     * lines, is asked once more, then fails ("invalid_scenes", not a busy model); fewer such lines are dropped.
     */
    override suspend fun transcribeScenes(audio: ByteArray, mime: String, scenes: List<SceneSpan>, lang: String?): AiResult<List<List<TranscriptSegment>>> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", wire.noKey)
        if (audio.isEmpty()) return AiResult.Failed("empty_audio", "Audio is empty")
        if (scenes.isEmpty()) return AiResult.Failed("no_scenes", "No scenes to transcribe")
        if (audio.size > MAX_AUDIO_BYTES) {
            return AiResult.Failed("audio_too_big", "The scenes' sound is too big to send (${audio.size / 1_000_000} MB, at most ${MAX_AUDIO_BYTES / 1_000_000} MB)")
        }
        val body = wire.body(scenesPrompt(scenes, lang), SCENES_SCHEMA, system = null, temperature = null, media = mime to audio)
        var invalid = 0
        return chain.run<List<List<TranscriptSegment>>>(models()) { model ->
            when (val a: Attempt<JsonElement> = wire.post(model, key, body)) {
                is Attempt.Success -> {
                    val lines = sceneLines(a.value, scenes)
                    when {
                        lines != null -> Attempt.Success(lines, a.promptTokens, a.outputTokens)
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
     * P11-3 read-back (§6.5): each clip inline between its marker texts, then the prompt; the raw answer is checked by
     * `ai/readback` (every n once, repairs ask only the invalid clips). All clips together stay under [MAX_AUDIO_BYTES].
     */
    override suspend fun readClips(clips: List<ReadClip>, lang: String, note: String?): AiResult<JsonElement> {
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
        return chain.run(models()) { model -> wire.post(model, key, body) }
    }

    /** P12-0 / P12-2 speaker pass: [SpeakerPrompt.parts] (samples, then each line's sound between markers, then the text). */
    override suspend fun speakerLines(request: SpeakerRequest): AiResult<JsonElement> {
        val key = apiKey()?.trim().orEmpty()
        if (key.isEmpty()) return AiResult.Failed("no_api_key", wire.noKey)
        if (request.lines.isEmpty() || request.lines.any { it.audio.isEmpty() }) return AiResult.Failed("empty_audio", "Audio is empty")
        val bytes = request.lines.sumOf { it.audio.size.toLong() } + request.samples.sumOf { it.audio.size.toLong() }
        if (bytes > MAX_AUDIO_BYTES) {
            return AiResult.Failed("audio_too_big", "The lines are too big to send together (${bytes / 1_000_000} MB, at most ${MAX_AUDIO_BYTES / 1_000_000} MB)")
        }
        val body = wire.partsBody(SpeakerPrompt.parts(request), SpeakerPrompt.SCHEMA, system = null, temperature = null)
        return chain.run(models()) { model -> wire.post(model, key, body) }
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
         * G-COST (D-226): at most this share of an answer's lines may lie wholly outside their scene; they are dropped.
         * More means the answer used another time base (each scene from 0) and is asked again.
         */
        const val MAX_OUTSIDE_SHARE = 0.25

        /** D-226: an answer is read as clock times when at least this share of its times from 60 s on has seconds < 60. */
        const val CLOCK_SHARE = 0.9

        private class RawLine(val start: Double, val end: Double, val text: String)

        /**
         * Each scene's lines (audio time, kept inside the scene), or null when the answer is not usable.
         *
         * D-226 (the cost bench's 10-minute chunk, run 47222736301): models often write a time from a minute on as a
         * clock with the colon left out — 157.7 for 1:57.7, 926.1 for 9:26.1. When a line lies wholly outside its scene
         * and the answer's times look like that (from 60 s on, at least [CLOCK_SHARE] of them have seconds < 60), every
         * time is read as minutes · 100 + seconds. A line that overlaps its scene (within [SCENE_TOLERANCE_MS]) is clipped
         * to it; a line still wholly outside is dropped, up to [MAX_OUTSIDE_SHARE] of the answer's lines.
         */
        internal fun sceneLines(value: JsonElement, scenes: List<SceneSpan>): List<List<TranscriptSegment>>? {
            val items = ((value as? JsonObject)?.get("scenes") as? JsonArray) ?: return null
            val raw = mutableMapOf<Int, List<RawLine>>()
            for (item in items) {
                val o = item as? JsonObject ?: return null
                val n = o.num("scene")?.toInt() ?: return null
                if (n !in 1..scenes.size || n in raw) return null
                val lines = (o["lines"] as? JsonArray) ?: return null
                raw[n] = lines.mapNotNull { line ->
                    val l = line as? JsonObject ?: return null
                    val start = l.num("start") ?: return null
                    val end = l.num("end") ?: return null
                    val text = (l["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (text.isEmpty()) null else RawLine(start, maxOf(start, end), text)
                }
            }
            if (raw.size != scenes.size) return null
            fun outside(start: Long, end: Long, span: SceneSpan) = end < span.startMs - SCENE_TOLERANCE_MS || start > span.endMs + SCENE_TOLERANCE_MS
            val anyOutside = raw.any { (n, lines) -> lines.any { outside(ms(it.start), ms(it.end), scenes[n - 1]) } }
            val clock = anyOutside && clockLike(raw.values.flatten().flatMap { listOf(it.start, it.end) })
            var spoken = 0
            var dropped = 0
            val byScene = raw.mapValues { (n, lines) ->
                val span = scenes[n - 1]
                lines.mapNotNull { l ->
                    spoken++
                    val start = if (clock) clockMs(l.start) else ms(l.start)
                    val end = if (clock) clockMs(l.end) else ms(l.end)
                    if (outside(start, end, span)) {
                        dropped++
                        return@mapNotNull null
                    }
                    val from = start.coerceIn(span.startMs, span.endMs)
                    TranscriptSegment(from, end.coerceIn(from, span.endMs), l.text)
                }.sortedBy { it.startMs }
            }
            if (dropped > spoken * MAX_OUTSIDE_SHARE) return null
            return scenes.indices.map { byScene.getValue(it + 1) }
        }

        private fun ms(seconds: Double): Long = (seconds * 1000).roundToLong()

        /** 157.7 → 117 700 (1:57.7); under 100 s it is seconds as written; a seconds part over 59.9 counts as 59.9. */
        private fun clockMs(t: Double): Long {
            val minutes = (t / 100).toLong()
            if (minutes == 0L) return ms(t)
            return ms(minutes * 60 + minOf(t - minutes * 100, 59.9))
        }

        /** From 60 s on, at least [CLOCK_SHARE] of the times (and three or more) have a seconds part under 60. */
        private fun clockLike(times: List<Double>): Boolean {
            val late = times.filter { it >= 60.0 }
            return late.size >= 3 && late.count { it % 100 < 60 } >= late.size * CLOCK_SHARE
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
