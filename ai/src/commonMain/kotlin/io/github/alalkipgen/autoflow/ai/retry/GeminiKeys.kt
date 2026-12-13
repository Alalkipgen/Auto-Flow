package io.github.alalkipgen.autoflow.ai.retry

import io.github.alalkipgen.autoflow.ai.usage.PacificTime
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.hash.Sha256
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** One saved Gemini key and its place in Settings (1 = the Gemini key card, 2–5 = More Gemini keys). Never printed. */
class KeySlot(val slot: Int, val key: String) {
    /** The first 16 hex characters of the key's SHA-256: what the Saved Gemini marks know of the key, never the key. */
    val print: String by lazy { Sha256.hex(key.encodeToByteArray()).take(16) }

    override fun toString(): String = "key $slot"
    override fun equals(other: Any?): Boolean = other is KeySlot && other.slot == slot && other.key == key
    override fun hashCode(): Int = slot * 31 + key.hashCode()
}

/** The calls inside run only on key [slot]: Watch's uploaded video belongs to the key that uploaded it. */
class PinnedKey(val slot: Int) : AbstractCoroutineContextElement(PinnedKey) {
    companion object Key : CoroutineContext.Key<PinnedKey>
}

/**
 * Gemini keys (GLOSSARY): up to [MAX] keys from Settings, used in order, each kept inside its own limits. [ModelChain]
 * asks which key a request goes to and tells what the answer said:
 * - a daily limit ([dailyLimit]) skips that model on that key until midnight Pacific, when Gemini's daily quotas reset;
 * - `limit: 0` ([noFreeQuota]) skips that model on that key until midnight Pacific too (billing may be turned on);
 * - a key Gemini refused ([refuse]) is skipped and marked in Settings until it is saved again ([forget]);
 * - a per-minute 429 ([busy]) makes that model on that key cool for the retry delay it asked for, this session only: the
 *   next call asks another key first, or waits for the first one free when all are cooling ([busyMs]);
 * - a daily limit, or the same key still limited after a minute's wait in all — or at once, when the wait would be
 *   long and a later key is still free for the model ([RetryPolicy.moveOnAfterMs]) — hands the work to the next key
 *   ([moveOn]), and the work stays there until that key reaches its own daily limit.
 * Saved Gemini marks (GLOSSARY): the daily, `limit: 0`, refused and spent marks are kept in [store] too, so a restart
 * does not ask again what the day already answered; each slot's marks belong to the key they were made with
 * ([KeySlot.print]), and a new key in a slot starts clean. The keys themselves are read from secure storage on every call
 * and never kept here: one read a request ([reading]), shared by the provider's key check and its [ModelChain], and
 * dropped when it ends.
 */
class GeminiKeys(
    /** Slot 1 first; null or blank = nothing saved there. */
    private val read: suspend () -> List<String?>,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** Where the marks are kept between runs; null = this session only. */
    private val store: GeminiMarksStore? = null,
) {
    /** What the answers said, per slot (`"<slot>/<model>"` for the per-model marks). */
    data class Marks(
        val start: Int = 1,
        /** Slot → [KeySlot.print] of the key the slot's marks were made with; the marks of another key do not apply. */
        val prints: Map<Int, String> = emptyMap(),
        val daily: Map<String, String> = emptyMap(),
        /** `"<slot>/<model>"` → the quota day Gemini answered `limit: 0`. */
        val noFree: Map<String, String> = emptyMap(),
        val refused: Set<Int> = emptySet(),
        /** Slot → the quota day on which a call found every model it may ask at its daily limit on that key. */
        val spent: Map<Int, String> = emptyMap(),
        /** `"<slot>/<model>"` → when (epoch ms) the retry delay of its last per-minute 429 ends. Never saved. */
        val busy: Map<String, Long> = emptyMap(),
    ) {
        /** Today's marks only (the saved part: no [start], no [busy]); a slot with none left loses its print. */
        fun of(day: String): Marks {
            val daily = daily.filterValues { it == day }
            val noFree = noFree.filterValues { it == day }
            val spent = spent.filterValues { it == day }
            val used = refused + spent.keys + (daily.keys + noFree.keys).mapNotNull { it.substringBefore('/').toIntOrNull() }
            return Marks(prints = prints.filterKeys { it in used }, daily = daily, noFree = noFree, refused = refused, spent = spent)
        }
    }

    private val _marks = MutableStateFlow(store?.load()?.of(today()) ?: Marks())
    val marks: StateFlow<Marks> = _marks.asStateFlow()

    private fun today(): String = UsageCounter.quotaDay(nowMs())

    /** True when the slot's marks were made with [k]'s key. */
    private fun Marks.own(k: KeySlot): Boolean = prints[k.slot] == k.print

    /** The marks with [k]'s slot claimed for its key: another key's marks there are dropped first. */
    private fun Marks.claim(k: KeySlot): Marks = if (own(k)) this else without(k.slot).let { it.copy(prints = it.prints + (k.slot to k.print)) }

    /** [f] on the marks with [k]'s slot claimed, then saved. */
    private fun mark(k: KeySlot, f: (Marks) -> Marks) {
        _marks.update { f(it.claim(k)) }
        save()
    }

    private fun save() {
        store?.save { _marks.value.of(today()) }
    }

    private fun Marks.without(slot: Int): Marks {
        fun other(key: String) = !key.startsWith("$slot/")
        return copy(prints = prints - slot, daily = daily.filterKeys(::other), noFree = noFree.filterKeys(::other), refused = refused - slot,
            spent = spent - slot, busy = busy.filterKeys(::other))
    }

    /** The saved keys in slot order, at most [MAX]: inside [reading] the keys it read, else read now. */
    suspend fun saved(): List<KeySlot> = currentCoroutineContext()[Read]?.takeIf { it.ring === this }?.keys ?: readNow()

    private suspend fun readNow(): List<KeySlot> = read().take(MAX).mapIndexedNotNull { i, k ->
        k?.trim()?.takeIf { it.isNotEmpty() }?.let { KeySlot(i + 1, it) }
    }

    /**
     * [block] (one request: the provider's key check and its chain) with the saved keys read once for all of it; the
     * keys live in [block]'s coroutine context only, so the next request reads them again (a key saved meanwhile counts).
     */
    suspend fun <T> reading(block: suspend () -> T): T =
        if (currentCoroutineContext()[Read]?.ring === this) block() else withContext(Read(this, readNow())) { block() }

    /** The keys [reading] read for its block (never printed). */
    private class Read(val ring: GeminiKeys, val keys: List<KeySlot>) : AbstractCoroutineContextElement(Read) {
        companion object Key : CoroutineContext.Key<Read>
        override fun toString(): String = "Gemini keys read"
    }

    /** [saved] from the key the work is on now, then the ones after it, then the ones before it. */
    fun order(saved: List<KeySlot>): List<KeySlot> = order(_marks.value.start, saved)

    private fun order(start: Int, saved: List<KeySlot>): List<KeySlot> {
        val i = saved.indexOfFirst { it.slot >= start }
        return if (i <= 0) saved else saved.drop(i) + saved.take(i)
    }

    /** The slot new work goes to first (the per-key request pacer); 1 until a key hands the work on. */
    fun current(): Int = _marks.value.start

    fun refused(k: KeySlot): Boolean = _marks.value.let { k.slot in it.refused && it.own(k) }

    /** The slots Gemini refused whose key is still the one it refused. */
    suspend fun refusedSlots(): Set<Int> = saved().filter(::refused).map { it.slot }.toSet()

    fun atDailyLimit(k: KeySlot, model: String): Boolean = _marks.value.let { it.own(k) && it.daily["${k.slot}/$model"] == today() }

    fun noFreeQuota(k: KeySlot, model: String): Boolean = _marks.value.let { it.own(k) && it.noFree["${k.slot}/$model"] == today() }

    /** True when [model] cannot be asked on [k] now. */
    fun skips(k: KeySlot, model: String): Boolean = refused(k) || atDailyLimit(k, model) || noFreeQuota(k, model)

    /** [k] reached its daily limit for [model]: skipped for it until midnight Pacific, and the work moves on ([moveOn]). */
    fun dailyLimit(k: KeySlot, model: String, saved: List<KeySlot>) {
        mark(k) { it.copy(daily = it.daily + ("${k.slot}/$model" to today())) }
        moveOn(k, saved)
    }

    /** Every model [k] may ask is at its daily limit today (a Watch job moves its upload to another key). */
    fun spent(k: KeySlot): Boolean = _marks.value.let { it.own(k) && it.spent[k.slot] == today() }

    fun spend(k: KeySlot) = mark(k) { it.copy(spent = it.spent + (k.slot to today())) }

    fun noFree(k: KeySlot, model: String) = mark(k) { it.copy(noFree = it.noFree + ("${k.slot}/$model" to today())) }

    fun refuse(k: KeySlot) = mark(k) { it.copy(refused = it.refused + k.slot) }

    /** [model] on [k] answered a per-minute 429 asking to wait [waitMs]: it cools until then (this session only). */
    fun busy(k: KeySlot, model: String, waitMs: Long) = _marks.update { m ->
        m.claim(k).let { it.copy(busy = it.busy + ("${k.slot}/$model" to nowMs() + waitMs.coerceAtLeast(0))) }
    }

    /** Milliseconds until [model] on [k] is no longer cooling after a per-minute 429; 0 = it may be asked now. */
    fun busyMs(k: KeySlot, model: String): Long = _marks.value.let { m ->
        if (!m.own(k)) 0 else ((m.busy["${k.slot}/$model"] ?: 0) - nowMs()).coerceAtLeast(0)
    }

    /** The work on [k] goes on with the key after it in [saved] (nothing changes when it was already moved on). */
    fun moveOn(k: KeySlot, saved: List<KeySlot>) = _marks.update { m ->
        val o = order(m.start, saved)
        if (o.size < 2 || o.first() != k) m else m.copy(start = o[1].slot)
    }

    /** The key in [slot] was saved again, removed or tested: nothing said about the old one applies. */
    fun forget(slot: Int) {
        _marks.update { it.without(slot) }
        save()
    }

    /** Milliseconds until the next midnight Pacific ([PacificTime], as [UsageCounter]). */
    fun msToReset(): Long = msToReset(nowMs())

    companion object {
        const val MAX = 5
        /** The start of the pause every job writes when no key has a daily request left. */
        const val ALL_AT_LIMIT = "All keys at their daily limit"

        /** Milliseconds from [nowMs] until the next midnight Pacific, when Gemini's daily quotas reset. */
        fun msToReset(nowMs: Long): Long = PacificTime.msToMidnight(nowMs)

        /** 5 h 12 min, 40 min, 1 min. */
        fun left(ms: Long): String {
            val min = ((ms + 59_999) / 60_000).coerceAtLeast(1)
            return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
        }
    }
}
