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
 * Speaker pass (next-level §8; benched by P12-0, run as a job by P12-2): who says each line, one audio chunk at a time,
 * with the speakers of the earlier chunks. The answer is checked by the shared rules (§6.7): every line once, its
 * speaker a listed id or "unsure"; repair rounds ask again only the lines still invalid. Everything stays a suggestion
 * (R7): nothing here is confirmed.
 */
class SpeakerPass(private val provider: TranscribeProvider, private val repair: IdRepair = IdRepair()) {
    /** A line by the caller's [id] (a cue id), in source time. */
    data class Line(val id: String, val startMs: Long, val endMs: Long, val text: String)

    /** One request's span of the source ([startMs]…[endMs]) and its lines. */
    data class Chunk(val startMs: Long, val endMs: Long, val lines: List<Line>)

    /**
     * One chunk's result: each line id → its speaker id, or null for "unsure"; [speakers] = the known ones plus the new
     * ones this chunk used; [unresolved] = line id → why it still has no usable answer (never guessed).
     */
    data class Outcome(
        val speakers: List<KnownSpeaker>,
        val lines: Map<String, String?>,
        val unresolved: Map<String, String>,
        val usage: Usage?,
        val requests: Int,
    )

    /**
     * Asks who speaks the lines of [chunk]; [audio] is the source from [Chunk.startMs] to [Chunk.endMs]. A failed first
     * request is returned as it is.
     */
    suspend fun run(audio: ByteArray, mime: String, chunk: Chunk, known: List<KnownSpeaker>, lang: String? = null): AiResult<Outcome> {
        val byNumber = chunk.lines.withIndex().associate { (i, l) -> (i + 1).toString() to l }
        val registry = known.associateBy { it.id }.toMutableMap()
        val rules = IdRules(checks = listOf { _, speaker -> if (speaker == SpeakerPrompt.UNSURE || speaker in registry) null else "speaker $speaker is not in the speakers list" })
        val r = repair.run(byNumber.keys.toList(), rules, decode = { decode(it, registry) }) { ids, problems ->
            val lines = ids.map { n -> byNumber.getValue(n).let { l -> SpeakerLineIn(n.toInt(), l.startMs - chunk.startMs, l.endMs - chunk.startMs, l.text) } }
            val note = if (problems.isEmpty()) null else IdRepair.repairNote(ids, problems)
            provider.speakerLines(audio, mime, SpeakerRequest(lines, registry.values.toList(), lang, note))
        }
        return when (r) {
            is AiResult.Ok -> {
                val lines = r.value.texts.entries.associate { (n, s) -> byNumber.getValue(n).id to s.takeUnless { it == SpeakerPrompt.UNSURE } }
                val keep = lines.values.filterNotNull().toSet() + known.map { it.id }
                val speakers = registry.values.filter { it.id in keep }
                    .sortedWith(compareBy({ it.id.drop(1).toIntOrNull() ?: Int.MAX_VALUE }, { it.id }))
                AiResult.Ok(Outcome(speakers, lines, r.value.unresolved.mapKeys { (n, _) -> byNumber.getValue(n).id }, r.value.usage, r.value.requests), r.value.usage)
            }
            is AiResult.Failed -> r
            is AiResult.RateLimited -> r
            is AiResult.Deferred -> r
        }
    }

    /**
     * The answer's lines as (n, speaker); its speakers join [registry]: a new id is added, a known one keeps what it has
     * (a confirmed one is never changed; an unknown gender or age may be filled in).
     */
    private fun decode(value: JsonElement, registry: MutableMap<String, KnownSpeaker>): List<IdItem> {
        val o = value as? JsonObject ?: throw IllegalArgumentException("not an object")
        (o["speakers"] as? JsonArray)?.forEach { item ->
            val s = item as? JsonObject ?: return@forEach
            val id = s.str("id")?.takeIf { ID.matches(it) } ?: return@forEach
            val gender = s.str("gender")?.let { g -> CastGender.entries.firstOrNull { it.name == g.uppercase() } } ?: CastGender.UNKNOWN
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
            val n = l?.str("n")?.toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 }?.toInt()
            val speaker = l?.str("speaker")?.trim()?.let { if (it.equals(SpeakerPrompt.UNSURE, ignoreCase = true)) SpeakerPrompt.UNSURE else it.uppercase() }
            IdItem(n?.toString(), speaker)
        }
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()

    companion object {
        /** A chunk's lines span at most a minute of source (P12-2 may move it to config/tools.json). */
        const val DEFAULT_CHUNK_MS = 60_000L

        /** Sound kept before the first and after the last line of a chunk. */
        const val PAD_MS = 300L

        private const val MAX_VOICE = 160
        private val ID = Regex("S[1-9][0-9]{0,2}")

        /**
         * Splits [lines] (in time order) into chunks of at most [maxMs] of source each, cut only between lines; a line
         * longer than [maxMs] gets a chunk of its own. Each chunk spans its lines plus [padMs] (not below 0).
         */
        fun plan(lines: List<Line>, maxMs: Long = DEFAULT_CHUNK_MS, padMs: Long = PAD_MS): List<Chunk> {
            val out = mutableListOf<Chunk>()
            var group = mutableListOf<Line>()
            for (l in lines.sortedBy { it.startMs }) {
                if (group.isNotEmpty() && l.endMs - group.first().startMs > maxMs) { out += chunkOf(group, padMs); group = mutableListOf() }
                group += l
            }
            if (group.isNotEmpty()) out += chunkOf(group, padMs)
            return out
        }

        private fun chunkOf(lines: List<Line>, padMs: Long) =
            Chunk((lines.first().startMs - padMs).coerceAtLeast(0), lines.maxOf { it.endMs } + padMs, lines)
    }
}
