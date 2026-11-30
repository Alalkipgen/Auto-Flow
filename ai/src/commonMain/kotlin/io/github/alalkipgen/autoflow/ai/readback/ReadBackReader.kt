package io.github.alalkipgen.autoflow.ai.readback

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.validate.IdItem
import io.github.alalkipgen.autoflow.ai.validate.IdRepair
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Read-back (P11-3, next-level §6.5): what a speech-recognition model hears in each generated clip. Clips go in
 * batches of at most [clipsPerRequest] (and [maxBytes] together), numbered 1…k inside each request; the answer is
 * checked by the shared rules (§6.7) and repair rounds ask again only the clips still missing or unusable. Clips that
 * stay unusable come back in [Outcome.unresolved] with the reason; nothing is invented.
 */
class ReadBackReader(
    private val provider: TranscribeProvider,
    private val clipsPerRequest: Int = DEFAULT_CLIPS_PER_REQUEST,
    private val maxBytes: Long = MAX_BYTES,
    private val repair: IdRepair = IdRepair(),
) {
    /** By the caller's clip numbers: what was heard, and why the rest could not be read. */
    data class Outcome(val texts: Map<Int, String>, val unresolved: Map<Int, String>, val usage: Usage?, val requests: Int)

    /** The requests [clips] go in, in order: at most [clipsPerRequest] each and [maxBytes] together (a bigger clip alone). */
    fun batches(clips: List<ReadClip>): List<List<ReadClip>> {
        val out = mutableListOf<List<ReadClip>>()
        var batch = mutableListOf<ReadClip>()
        var bytes = 0L
        for (c in clips) {
            if (batch.isNotEmpty() && (batch.size >= clipsPerRequest.coerceAtLeast(1) || bytes + c.audio.size > maxBytes)) {
                out += batch; batch = mutableListOf(); bytes = 0
            }
            batch += c; bytes += c.audio.size
        }
        if (batch.isNotEmpty()) out += batch
        return out
    }

    /**
     * Reads every clip of [clips] (their [ReadClip.n] = the caller's numbers, unique). A failed first request is
     * returned as it is; when a later request fails, its clips and the ones after it are unresolved (no more requests).
     */
    suspend fun read(clips: List<ReadClip>, lang: String = "my", progress: (done: Int, total: Int) -> Unit = { _, _ -> }): AiResult<Outcome> {
        val texts = mutableMapOf<Int, String>()
        val unresolved = mutableMapOf<Int, String>()
        var usage: Usage? = null
        var requests = 0
        val batches = batches(clips)
        for ((i, batch) in batches.withIndex()) {
            val local = batch.withIndex().associate { (k, c) -> (k + 1).toString() to c }
            val r = repair.run(local.keys.toList(), decode = ::items) { ids, problems ->
                val note = if (problems.isEmpty()) null else IdRepair.repairNote(ids, problems)
                provider.readClips(ids.map { id -> local.getValue(id).let { c -> ReadClip(id.toInt(), c.audio, c.mime) } }, lang, note)
            }
            when (r) {
                is AiResult.Ok -> {
                    r.value.texts.forEach { (id, text) -> texts[local.getValue(id).n] = text }
                    r.value.unresolved.forEach { (id, why) -> unresolved[local.getValue(id).n] = why }
                    usage = usage.plus(r.value.usage)
                    requests += r.value.requests
                }
                else -> {
                    if (i == 0) return r.failure()
                    val why = r.message()
                    batches.drop(i).flatten().forEach { unresolved[it.n] = why }
                    break
                }
            }
            progress(i + 1, batches.size)
        }
        return AiResult.Ok(Outcome(texts, unresolved, usage, requests), usage)
    }

    private fun items(value: JsonElement): List<IdItem> {
        val clips = (value as? JsonObject)?.get("clips") as? JsonArray ?: throw IllegalArgumentException("no clips list")
        return clips.map { item ->
            val o = item as? JsonObject
            val n = (o?.get("n") as? JsonPrimitive)?.contentOrNull?.trim()?.toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 }?.toInt()
            IdItem(n?.toString(), (o?.get("text") as? JsonPrimitive)?.contentOrNull)
        }
    }

    private fun AiResult<*>.failure(): AiResult<Nothing> = when (this) {
        is AiResult.Failed -> this
        is AiResult.RateLimited -> this
        is AiResult.Deferred -> this
        is AiResult.Ok -> error("not a failure")
    }

    private fun AiResult<*>.message(): String = when (this) {
        is AiResult.Failed -> msg.ifBlank { code }
        is AiResult.RateLimited -> message.ifBlank { "rate limited" }
        is AiResult.Deferred -> instruction
        is AiResult.Ok -> ""
    }

    private fun Usage?.plus(other: Usage?): Usage? = when {
        other == null -> this
        this == null -> other
        else -> Usage(other.model, attempts + other.attempts, latencyMs + other.latencyMs, sum(promptTokens, other.promptTokens),
            sum(outputTokens, other.outputTokens), sum(thoughtTokens, other.thoughtTokens))
    }

    private fun sum(a: Int?, b: Int?) = if (a == null && b == null) null else (a ?: 0) + (b ?: 0)

    companion object {
        /** `readBack.clipsPerRequest` (config/tools.json) default. */
        const val DEFAULT_CLIPS_PER_REQUEST = 10

        /** Inline request data limit with base64 (as [io.github.alalkipgen.autoflow.ai.gemini.GeminiTranscribeProvider.MAX_AUDIO_BYTES]). */
        const val MAX_BYTES = 14_000_000L
    }
}
