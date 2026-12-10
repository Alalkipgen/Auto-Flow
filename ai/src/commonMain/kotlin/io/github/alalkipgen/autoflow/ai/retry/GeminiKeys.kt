package io.github.alalkipgen.autoflow.ai.retry

import io.github.alalkipgen.autoflow.ai.usage.PacificTime
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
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
 * - `limit: 0` ([noFreeQuota]) skips that model on that key for this session;
 * - a key Gemini refused ([refuse]) is skipped and marked in Settings until it is saved again ([forget]);
 * - a daily limit, or the same key still limited after a minute's wait in all — or at once, when the wait would be
 *   long and a later key is still free for the model ([RetryPolicy.moveOnAfterMs]) — hands the work to the next key
 *   ([moveOn]), and the work stays there until that key reaches its own daily limit.
 * The marks live in memory; the keys themselves are read from secure storage on every call and never kept here: one
 * read a request ([reading]), shared by the provider's key check and its [ModelChain], and dropped when it ends.
 */
class GeminiKeys(
    /** Slot 1 first; null or blank = nothing saved there. */
    private val read: suspend () -> List<String?>,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    /** What the answers said, per slot (`"<slot>/<model>"` for the per-model marks). A refused key keeps its hash only. */
    data class Marks(
        val start: Int = 1,
        val daily: Map<String, String> = emptyMap(),
        val noFree: Set<String> = emptySet(),
        val refused: Map<Int, Int> = emptyMap(),
        /** Slot → the quota day on which a call found every model it may ask at its daily limit on that key. */
        val spent: Map<Int, String> = emptyMap(),
    )

    private val _marks = MutableStateFlow(Marks())
    val marks: StateFlow<Marks> = _marks.asStateFlow()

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

    fun refused(k: KeySlot): Boolean = _marks.value.refused[k.slot] == k.key.hashCode()

    /** The slots Gemini refused whose key is still the one it refused. */
    suspend fun refusedSlots(): Set<Int> = saved().filter(::refused).map { it.slot }.toSet()

    fun atDailyLimit(k: KeySlot, model: String): Boolean = _marks.value.daily["${k.slot}/$model"] == UsageCounter.quotaDay(nowMs())

    fun noFreeQuota(k: KeySlot, model: String): Boolean = "${k.slot}/$model" in _marks.value.noFree

    /** True when [model] cannot be asked on [k] now. */
    fun skips(k: KeySlot, model: String): Boolean = refused(k) || atDailyLimit(k, model) || noFreeQuota(k, model)

    /** [k] reached its daily limit for [model]: skipped for it until midnight Pacific, and the work moves on ([moveOn]). */
    fun dailyLimit(k: KeySlot, model: String, saved: List<KeySlot>) {
        _marks.update { it.copy(daily = it.daily + ("${k.slot}/$model" to UsageCounter.quotaDay(nowMs()))) }
        moveOn(k, saved)
    }

    /** Every model [k] may ask is at its daily limit today (a Watch job moves its upload to another key). */
    fun spent(k: KeySlot): Boolean = _marks.value.spent[k.slot] == UsageCounter.quotaDay(nowMs())

    fun spend(k: KeySlot) = _marks.update { it.copy(spent = it.spent + (k.slot to UsageCounter.quotaDay(nowMs()))) }

    fun noFree(k: KeySlot, model: String) = _marks.update { it.copy(noFree = it.noFree + "${k.slot}/$model") }

    fun refuse(k: KeySlot) = _marks.update { it.copy(refused = it.refused + (k.slot to k.key.hashCode())) }

    /** The work on [k] goes on with the key after it in [saved] (nothing changes when it was already moved on). */
    fun moveOn(k: KeySlot, saved: List<KeySlot>) = _marks.update { m ->
        val o = order(m.start, saved)
        if (o.size < 2 || o.first() != k) m else m.copy(start = o[1].slot)
    }

    /** The key in [slot] was saved again or removed: nothing said about the old one applies. */
    fun forget(slot: Int) = _marks.update { m ->
        m.copy(daily = m.daily.filterKeys { !it.startsWith("$slot/") }, noFree = m.noFree.filterNot { it.startsWith("$slot/") }.toSet(),
            refused = m.refused - slot, spent = m.spent - slot)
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
