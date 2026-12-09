package io.github.alalkipgen.autoflow.ai.speakers

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.validate.IdItem
import io.github.alalkipgen.autoflow.ai.validate.IdRepair
import io.github.alalkipgen.autoflow.ai.validate.IdRules
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Speaker pass (benched by the speaker bench, run as a job by Find speakers): who says each line, a group of lines at a time,
 * each line's own sound, with the speakers of the earlier groups and one voice sample each. The answer is checked by the
 * shared rules: every line once, its speaker a listed id or "unsure", the line's voice gender not against its
 * speaker's; repair rounds ask again only the lines still invalid. Everything stays a suggestion.
 */
class SpeakerPass(private val provider: TranscribeProvider, private val repair: IdRepair = IdRepair()) {
    /** A line by the caller's [id] (a cue id), in source time. */
    data class Line(val id: String, val startMs: Long, val endMs: Long)

    /** One request's lines and the span of the source they cover. */
    data class Chunk(val startMs: Long, val endMs: Long, val lines: List<Line>)

    /**
     * One request's result: each line id → its speaker id, or null for "unsure"; [speakers] = the known ones plus the
     * new ones these lines used; [samples] = the voice samples so far (one per speaker); [unresolved] = line id → why it
     * still has no usable answer (never guessed); [heard] = the words the model heard in each answered line's clip.
     */
    class Outcome(
        val speakers: List<KnownSpeaker>,
        val lines: Map<String, String?>,
        val unresolved: Map<String, String>,
        val samples: List<VoiceSample>,
        val heard: Map<String, String>,
        val usage: Usage?,
        val requests: Int,
    )

    /**
     * Asks who speaks the lines of [chunk]; [clips] = each line id's own sound (the line ± [LINE_PAD_MS]). A failed
     * first request is returned as it is.
     */
    suspend fun run(
        chunk: Chunk,
        clips: Map<String, ByteArray>,
        known: List<KnownSpeaker>,
        samples: List<VoiceSample> = emptyList(),
        lang: String? = null,
        mime: String = "audio/wav",
    ): AiResult<Outcome> {
        val byNumber = chunk.lines.withIndex().associate { (i, l) -> (i + 1).toString() to l }
        // The speakers the requests list: the known ones and those a line already kept names. An answer's own speakers
        // (new ones, filled-in genders) are in [round] for its checks, and join only when one of its kept lines names them,
        // so a speaker made up in an answer whose lines were refused is not offered to the repair round as known.
        val registry = known.associateBy { it.id }.toMutableMap()
        var round = registry.toMutableMap()
        val kept = mutableMapOf<String, String>()
        val lineGender = mutableMapOf<String, CastGender>()
        val heard = mutableMapOf<String, String>()
        fun keepRound() = round.values.filter { it.id in kept.values }.forEach { registry[it.id] = it }
        val rules = IdRules(checks = listOf { n, speaker -> check(speaker, round[speaker], lineGender[n], n).also { if (it == null) kept[n] = speaker } })
        val r = repair.run(byNumber.keys.toList(), rules, decode = { lineGender.clear(); round = registry.toMutableMap(); decode(it, round, lineGender, heard) }) { ids, problems ->
            keepRound()
            val lines = ids.map { n -> SpeakerLineIn(n.toInt(), clips[byNumber.getValue(n).id] ?: ByteArray(0), mime) }
            val note = if (problems.isEmpty()) null else IdRepair.repairNote(ids, problems)
            val sent = samples.filter { it.speakerId in registry }
            provider.speakerLines(SpeakerRequest(lines, registry.values.toList(), sent, lang, note))
        }
        return when (r) {
            is AiResult.Ok -> {
                keepRound()
                val lines = r.value.texts.entries.associate { (n, s) -> byNumber.getValue(n).id to s.takeUnless { it == SpeakerPrompt.UNSURE } }
                val keep = lines.values.filterNotNull().toSet() + known.map { it.id }
                val speakers = registry.values.filter { it.id in keep }.sortedWith(compareBy({ it.id.drop(1).toIntOrNull() ?: Int.MAX_VALUE }, { it.id }))
                val unresolved = r.value.unresolved.mapKeys { (n, _) -> byNumber.getValue(n).id }
                val words = heard.filterKeys { it in r.value.texts }.mapKeys { (n, _) -> byNumber.getValue(n).id }
                AiResult.Ok(Outcome(speakers, lines, unresolved, samples(samples, speakers, chunk, lines, clips, mime), words, r.value.usage, r.value.requests), r.value.usage)
            }
            is AiResult.Failed -> r
            is AiResult.RateLimited -> r
            is AiResult.Deferred -> r
        }
    }

    private fun check(speaker: String, s: KnownSpeaker?, voice: CastGender?, n: String): String? = when {
        speaker == SpeakerPrompt.UNSURE -> null
        s == null -> "speaker $speaker is not in the speakers list"
        voice != null && voice != CastGender.UNKNOWN && s.gender != CastGender.UNKNOWN && voice != s.gender ->
            "the voice of line $n is ${voice.name} but $speaker is ${s.gender.name}"
        else -> null
    }

    /**
     * The answer's lines as (n, speaker) and their voice genders; its speakers join [registry]: a new id is added, a
     * known one keeps what it has (a confirmed one never changes; an unknown gender or age may be filled in).
     */
    private fun decode(
        value: JsonElement,
        registry: MutableMap<String, KnownSpeaker>,
        lineGender: MutableMap<String, CastGender>,
        heard: MutableMap<String, String>,
    ): List<IdItem> {
        val o = value as? JsonObject ?: throw IllegalArgumentException("not an object")
        (o["speakers"] as? JsonArray)?.forEach { item ->
            val s = item as? JsonObject ?: return@forEach
            val id = s.str("id")?.uppercase()?.takeIf { ID.matches(it) } ?: return@forEach
            val gender = gender(s.str("gender"))
            val age = s.str("age")?.let { a -> CastAge.entries.firstOrNull { it.name == a.uppercase() } } ?: CastAge.UNKNOWN
            val voice = s.str("voice").orEmpty().take(MAX_VOICE)
            val old = registry[id]
            registry[id] = when {
                old == null -> KnownSpeaker(id, gender, age, voice)
                old.confirmed -> old
                else -> old.copy(
                    gender = if (old.gender == CastGender.UNKNOWN) gender else old.gender,
                    ageGroup = if (old.ageGroup == CastAge.UNKNOWN) age else old.ageGroup,
                    voice = old.voice.ifBlank { voice },
                )
            }
        }
        val lines = o["lines"] as? JsonArray ?: throw IllegalArgumentException("no lines list")
        return lines.map { item ->
            val l = item as? JsonObject
            val n = l?.str("n")?.toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 }?.toInt()?.toString()
            val speaker = l?.str("speaker")?.let { if (it.equals(SpeakerPrompt.UNSURE, ignoreCase = true)) SpeakerPrompt.UNSURE else it.uppercase() }
            if (n != null) { lineGender[n] = gender(l.str("gender")); l.str("heard")?.takeIf { it.isNotEmpty() }?.let { heard[n] = it.take(MAX_HEARD) } }
            IdItem(n, speaker)
        }
    }

    private fun gender(text: String?) = text?.let { g -> CastGender.entries.firstOrNull { it.name == g.uppercase() } } ?: CastGender.UNKNOWN

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()

    companion object {
        /** A request's lines span at most a minute of source (it may move to config/tools.json). */
        const val DEFAULT_CHUNK_MS = 60_000L

        /** At most this many lines (clips) in one request. */
        const val MAX_LINES = 30

        /** Sound kept before and after each line in its clip. */
        const val LINE_PAD_MS = 150L

        /** A voice sample is the speaker's line closest to this length. */
        const val SAMPLE_MS = 3_000L

        private const val MAX_VOICE = 160
        private const val MAX_HEARD = 400
        private val ID = Regex("S[1-9][0-9]{0,2}")

        /**
         * Splits [lines] (in time order) into requests of at most [maxLines] lines spanning at most [maxMs] of source;
         * a line longer than [maxMs] gets a request of its own.
         */
        fun plan(lines: List<Line>, maxMs: Long = DEFAULT_CHUNK_MS, maxLines: Int = MAX_LINES): List<Chunk> {
            val out = mutableListOf<Chunk>()
            var group = mutableListOf<Line>()
            for (l in lines.sortedBy { it.startMs }) {
                if (group.isNotEmpty() && (l.endMs - group.first().startMs > maxMs || group.size >= maxLines)) { out += chunkOf(group); group = mutableListOf() }
                group += l
            }
            if (group.isNotEmpty()) out += chunkOf(group)
            return out
        }

        private fun chunkOf(lines: List<Line>) = Chunk(lines.first().startMs, lines.maxOf { it.endMs }, lines)

        /** [old] plus, for each speaker without one, its line closest to [SAMPLE_MS] in this request. */
        internal fun samples(old: List<VoiceSample>, speakers: List<KnownSpeaker>, chunk: Chunk, lines: Map<String, String?>, clips: Map<String, ByteArray>, mime: String): List<VoiceSample> {
            val have = old.map { it.speakerId }.toSet()
            val added = speakers.filter { it.id !in have }.mapNotNull { s ->
                chunk.lines.filter { lines[it.id] == s.id && clips[it.id]?.isNotEmpty() == true }
                    .minByOrNull { kotlin.math.abs(it.endMs - it.startMs - SAMPLE_MS) }
                    ?.let { VoiceSample(s.id, clips.getValue(it.id), mime, it.id) }
            }
            return old.filter { o -> speakers.any { it.id == o.speakerId } } + added
        }
    }
}
