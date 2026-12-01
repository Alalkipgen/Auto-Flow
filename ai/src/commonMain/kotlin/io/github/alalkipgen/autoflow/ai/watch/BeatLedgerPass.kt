package io.github.alalkipgen.autoflow.ai.watch

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.files.RemoteFile
import io.github.alalkipgen.autoflow.ai.retry.WirePart
import io.github.alalkipgen.autoflow.ai.validate.IdRepair
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatRules
import io.github.alalkipgen.autoflow.core.watch.BeatType
import io.github.alalkipgen.autoflow.core.watch.BeatWindow
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * The beat ledger pass (next-level §6.9, D-173): one window of the uploaded proxy at a time → its beats. Each beat is
 * checked by [BeatRules.problem] (inside the window, 1–20 s, importance 1–5, Burmese visual, words for a DIALOGUE
 * beat); repair rounds (§6.7, at most [rounds]) ask again only the invalid beats; what is still invalid is left out and
 * reported, never guessed. An answer that gave every time from the window's start instead of the film's is moved once.
 * Before each repair request [allow] is asked with the requests this window sent so far and the tokens they used (null
 * when the provider reported none) — P13-6, the §6.10 budget: false = no more requests; the beats still invalid are left
 * out, saying so.
 */
class BeatLedgerPass(private val provider: WatchProvider, private val rounds: Int = IdRepair.MAX_ROUNDS) {
    /**
     * One window's result: [beats] valid, cut to the window, in time order (numbered B001… within the window until
     * [BeatRules.merge] numbers the ledger); [unresolved] = beat n → why it was left out (0 = the whole answer);
     * [shifted] = the times were moved from window time to film time; [calls] = each request this window sent, in order
     * (P13-0b T1: its model, tokens and the thinking it asked for, as the provider reported them).
     */
    class Outcome(val beats: List<Beat>, val unresolved: Map<Int, String>, val shifted: Boolean, val usage: Usage?, val requests: Int,
        val calls: List<Call> = emptyList())

    /** One request of a window: [round] 0 = the first, 1… = the repairs; [usage] as the provider reported it (null = none). */
    data class Call(val round: Int, val usage: Usage?)

    suspend fun run(video: RemoteFile, window: BeatWindow, fps: Double, cast: List<CastHint> = emptyList(), earlier: List<Beat> = emptyList(),
        allow: (requests: Int, tokens: Long?) -> Boolean = { _, _ -> true }): AiResult<Outcome> {
        val ref = WirePart.FileRef(video.mime, video.uri, window.startMs, window.endMs, fps)
        val known = cast.map { it.id }.toSet()
        val good = mutableMapOf<Int, Beat>()
        var problems = emptyMap<Int, String>()
        var shape: String? = null
        var shift: Long? = null
        var usage: Usage? = null
        var requests = 0
        val calls = mutableListOf<Call>()
        var stopped = false
        while (requests <= rounds) {
            if (requests > 0 && !allow(requests, usage.tokens())) { stopped = true; break }
            val note = when {
                requests == 0 -> null
                shape != null -> WatchLedgerPrompt.shapeNote(shape)
                else -> WatchLedgerPrompt.repairNote(problems)
            }
            val r = provider.watch(ref, WatchLedgerPrompt.text(window, cast, earlier, note), WatchLedgerPrompt.SCHEMA)
            if (r !is AiResult.Ok) {
                if (requests == 0) return r.notOk()
                break
            }
            calls += Call(requests, r.usage)
            requests++
            usage = usage.plus(r.usage)
            val raw = try {
                decode(r.value, known)
            } catch (e: IllegalArgumentException) {
                shape = e.message ?: "invalid answer"
                continue
            }
            val wanted = if (shape != null || good.isEmpty() && problems.isEmpty()) null else problems.keys
            shape = null
            val by = shift ?: (if (relative(raw.map { it.second }, window)) window.startMs else 0L).also { shift = it }
            val next = problems.toMutableMap()
            for ((n, b) in raw) {
                if (if (wanted == null) n in good else n !in wanted) continue
                val beat = b.copy(startMs = b.startMs + by, endMs = b.endMs + by)
                val p = BeatRules.problem(beat, window)
                if (p == null) {
                    good[n] = BeatRules.clamp(beat, window)
                    next.remove(n)
                } else next[n] = p
            }
            problems = next
            if (problems.isEmpty()) break
        }
        val unresolved = when {
            shape != null -> mapOf(0 to "the answer was not the asked JSON ($shape)" + if (stopped) "; $BUDGET" else "")
            stopped -> problems.mapValues { "${it.value}; $BUDGET" }
            else -> problems
        }
        val beats = good.entries.sortedBy { it.key }.map { it.value }.fold(emptyList<Beat>()) { kept, b -> if (kept.any { BeatRules.duplicate(it, b) }) kept else kept + b }
        return AiResult.Ok(Outcome(BeatRules.number(beats), unresolved, (shift ?: 0L) != 0L, usage, requests, calls), usage)
    }

    /** The answer's beats as (n, beat) in film or window time, as given; throws on a wrong shape. */
    private fun decode(value: JsonElement, known: Set<String>): List<Pair<Int, Beat>> {
        val beats = ((value as? JsonObject)?.get("beats") as? JsonArray) ?: throw IllegalArgumentException("no beats list")
        return beats.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val n = o.num("n")?.takeIf { it % 1.0 == 0.0 && it >= 1 }?.toInt() ?: return@mapNotNull null
            val start = o.num("start") ?: return@mapNotNull null
            val end = o.num("end") ?: return@mapNotNull null
            n to Beat(
                id = BeatRules.id(n),
                startMs = (start * 1000).roundToLong(),
                endMs = (end * 1000).roundToLong(),
                type = BeatType.entries.firstOrNull { it.name == o.str("type")?.uppercase() } ?: BeatType.MIXED,
                visualMy = o.str("visualMy").orEmpty().take(MAX_VISUAL),
                dialogue = o.str("dialogue").orEmpty().take(MAX_DIALOGUE),
                castIds = (o["castIds"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }.filter { it in known }.distinct(),
                importance = o.num("importance")?.toInt() ?: 0,
            )
        }
    }

    /** Most beats lie inside the window only when moved by its start: the model counted from the window's start. */
    private fun relative(beats: List<Beat>, w: BeatWindow): Boolean {
        if (w.startMs == 0L || beats.isEmpty()) return false
        fun inside(b: Beat, by: Long) = b.startMs + by >= w.startMs - BeatRules.EDGE_MS && b.endMs + by <= w.endMs + BeatRules.EDGE_MS
        val asGiven = beats.count { inside(it, 0) }
        val moved = beats.count { inside(it, w.startMs) }
        return moved > asGiven && moved * 2 > beats.size
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()
    private fun JsonObject.num(key: String) = (this[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.trim()?.toDoubleOrNull() }

    private companion object {
        const val MAX_VISUAL = 300
        const val MAX_DIALOGUE = 1_000
        const val BUDGET = "not asked again: the run's budget would be passed"

        fun Usage?.tokens(): Long? = this?.let { u ->
            listOfNotNull(u.promptTokens, u.outputTokens, u.thoughtTokens).takeIf { it.isNotEmpty() }?.sumOf { it.toLong() }
        }

        fun Usage?.plus(other: Usage?): Usage? = when {
            other == null -> this
            this == null -> other
            else -> Usage(other.model, attempts + other.attempts, latencyMs + other.latencyMs, sum(promptTokens, other.promptTokens),
                sum(outputTokens, other.outputTokens), sum(thoughtTokens, other.thoughtTokens))
        }

        fun sum(a: Int?, b: Int?) = if (a == null && b == null) null else (a ?: 0) + (b ?: 0)

        fun AiResult<*>.notOk(): AiResult<Nothing> = when (this) {
            is AiResult.Ok -> AiResult.Failed("internal", "not a failure")
            is AiResult.RateLimited -> this
            is AiResult.Failed -> this
            is AiResult.Deferred -> this
        }
    }
}
