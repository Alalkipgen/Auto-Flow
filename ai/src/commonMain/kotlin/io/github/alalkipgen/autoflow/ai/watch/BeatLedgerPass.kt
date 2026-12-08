package io.github.alalkipgen.autoflow.ai.watch

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.plus
import io.github.alalkipgen.autoflow.ai.files.RemoteFile
import io.github.alalkipgen.autoflow.ai.retry.WirePart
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
 * The beat ledger pass: one window of the uploaded proxy at a time → its beats. What
 * code can fix without changing what a beat says is fixed with no request ([BeatRules.fix]: swapped times,
 * a beat reaching past the window cut to it or, with less than a second inside, left to the part that shows that time,
 * a too short beat widened, a too long one cut into parts, an importance outside 1–5; and in the answer, a bare list of
 * beats or times written as text — [Outcome.fixed]). Only the problems that need the picture or sound again — an empty
 * Burmese visual, a DIALOGUE beat without its words, an answer that is not the asked JSON — are asked again, with the
 * window's video, at most [rounds] times (one by default); what is still invalid is left out and reported, never
 * guessed. An answer that gave every time from the window's start instead of the film's is moved once. Before each
 * repair request [allow] is asked with the requests this window sent so far and the tokens they used (null when the
 * provider reported none) — the run's budget: false = no more requests; the beats still invalid are left out,
 * saying so.
 */
class BeatLedgerPass(private val provider: WatchProvider, private val rounds: Int = ROUNDS) {
    /**
     * One window's result: [beats] valid, cut to the window, in time order (numbered B001… within the window until
     * [BeatRules.merge] numbers the ledger); [unresolved] = beat n → why it was left out (0 = the whole answer);
     * [shifted] = the times were moved from window time to film time; [calls] = each request this window sent, in order
     * (its model, tokens and the thinking it asked for, as the provider reported them); [fixed] = beat n → what code
     * fixed in it with no request (0 = the whole answer).
     */
    class Outcome(val beats: List<Beat>, val unresolved: Map<Int, String>, val shifted: Boolean, val usage: Usage?, val requests: Int,
        val calls: List<Call> = emptyList(), val fixed: Map<Int, String> = emptyMap())

    /** One request of a window: [round] 0 = the first, 1… = a repair with the video; [usage] as the provider reported it (null = none). */
    data class Call(val round: Int, val usage: Usage?) {
        val repair: Boolean get() = round > 0
    }

    suspend fun run(video: RemoteFile, window: BeatWindow, fps: Double, cast: List<CastHint> = emptyList(), earlier: List<Beat> = emptyList(),
        allow: (requests: Int, tokens: Long?) -> Boolean = { _, _ -> true }): AiResult<Outcome> {
        val ref = WirePart.FileRef(video.mime, video.uri, window.startMs, window.endMs, fps)
        val known = cast.map { it.id }.toSet()
        val good = mutableMapOf<Int, List<Beat>>()
        var problems = emptyMap<Int, String>()
        var shape: String? = null
        var shift: Long? = null
        var shifted = false
        var usage: Usage? = null
        var requests = 0
        val calls = mutableListOf<Call>()
        val fixed = mutableMapOf<Int, String>()
        var stopped = false
        fun fix(n: Int, what: String) { fixed[n] = fixed[n]?.let { if (what in it) it else "$it; $what" } ?: what }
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
                decode(r.value, known, ::fix)
            } catch (e: IllegalArgumentException) {
                shape = e.message ?: "invalid answer"
                continue
            }
            val wanted = if (shape != null || good.isEmpty() && problems.isEmpty()) null else problems.keys
            shape = null
            // Each answer in its own time base when that is clear (a repair may count from the film's start although
            // the first answer counted from the window's); an unclear one keeps the first answer's base.
            val by = base(raw.map { it.second }, window) ?: shift ?: 0L
            if (shift == null) shift = by
            if (by != 0L) shifted = true
            val next = problems.toMutableMap()
            for ((n, b) in raw) {
                if (if (wanted == null) n in good else n !in wanted) continue
                val f = BeatRules.fix(b.copy(startMs = b.startMs + by, endMs = b.endMs + by), window)
                f.notes.forEach { fix(n, it) }
                val p = f.beats.firstNotNullOfOrNull { BeatRules.problem(it, window) }
                if (p == null) {
                    good[n] = f.beats.map { BeatRules.clamp(it, window) }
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
        val kept = good.entries.sortedBy { it.key }.flatMap { it.value }.fold(emptyList<Beat>()) { kept, b ->
            if (kept.any { BeatRules.duplicate(it, b) }) kept else kept + b
        }
        return AiResult.Ok(Outcome(BeatRules.number(kept), unresolved, shifted, usage, requests, calls, fixed), usage)
    }

    /**
     * The answer's beats as (n, beat) in film or window time, as given; throws on a wrong shape. The fixes that keep the
     * meaning are made here and noted by [fix]: a bare list of beats, times written as text.
     */
    private fun decode(value: JsonElement, known: Set<String>, fix: (Int, String) -> Unit): List<Pair<Int, Beat>> {
        val beats = ((value as? JsonObject)?.get("beats") as? JsonArray)
            ?: (value as? JsonArray)?.also { fix(0, BARE_LIST) }
            ?: throw IllegalArgumentException("no beats list")
        return beats.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val n = o.num("n")?.takeIf { it % 1.0 == 0.0 && it >= 1 }?.toInt() ?: return@mapNotNull null
            fun time(key: String) = o.num(key) ?: clock(o.str(key))?.also { fix(n, TEXT_TIMES) }
            val start = time("start") ?: return@mapNotNull null
            val end = time("end") ?: return@mapNotNull null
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

    /**
     * How far to move [beats] into film time: the window's start when most lie inside the window only when moved by it
     * (the model counted from the window's start), 0 when most lie inside only as given; null when it is not clear.
     */
    private fun base(beats: List<Beat>, w: BeatWindow, edge: Long = BeatRules.EDGE_MS): Long? {
        if (w.startMs == 0L) return 0L
        if (beats.isEmpty()) return null
        fun inside(b: Beat, by: Long) = b.startMs + by >= w.startMs - edge && b.endMs + by <= w.endMs + edge
        val asGiven = beats.count { inside(it, 0) }
        val moved = beats.count { inside(it, w.startMs) }
        return when {
            moved > asGiven && moved * 2 > beats.size -> w.startMs
            asGiven > moved && asGiven * 2 > beats.size -> 0L
            else -> null
        }
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()
    private fun JsonObject.num(key: String) = (this[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.trim()?.toDoubleOrNull() }

    /** "1:42", "1:02:03", "102s" or "102.5 s" → seconds; null for anything else (never a guess). */
    private fun clock(text: String?): Double? {
        val t = text?.trim()?.removeSuffix("s")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (':' !in t) return t.toDoubleOrNull()?.takeIf { it >= 0 }
        val parts = t.split(':').map { it.toDoubleOrNull() ?: return null }
        if (parts.size !in 2..3 || parts.any { it < 0 } || parts.drop(1).any { it >= 60 } || parts.dropLast(1).any { it % 1.0 != 0.0 }) return null
        return parts.fold(0.0) { acc, x -> acc * 60 + x }
    }

    companion object {
        /** At most one repair with the video per window (watch levers bench, arm B: two windows sent two each, and one still left its beat out). */
        const val ROUNDS = 1
        private const val MAX_VISUAL = 300
        private const val MAX_DIALOGUE = 1_000
        private const val BUDGET = "not asked again: the run's budget would be passed"
        private const val BARE_LIST = "the beats came as a bare list"
        private const val TEXT_TIMES = "times written as text were read as seconds"

        private fun Usage?.tokens(): Long? = this?.let { u ->
            listOfNotNull(u.promptTokens, u.outputTokens, u.thoughtTokens).takeIf { it.isNotEmpty() }?.sumOf { it.toLong() }
        }

        private fun AiResult<*>.notOk(): AiResult<Nothing> = when (this) {
            is AiResult.Ok -> AiResult.Failed("internal", "not a failure")
            is AiResult.RateLimited -> this
            is AiResult.Failed -> this
            is AiResult.Deferred -> this
        }
    }
}
