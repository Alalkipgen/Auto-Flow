package io.github.alalkipgen.autoflow.ai.retry

import io.github.alalkipgen.autoflow.ai.AiCodes
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.recap.AiRunTiming
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.AiTokens
import kotlin.coroutines.coroutineContext
import io.github.alalkipgen.autoflow.core.recap.timedAiStage
import kotlin.time.TimeSource
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Model fallback knobs. Defaults are the decision values; tests may shrink them. */
data class RetryPolicy(
    val maxTries: Int = 3,
    val baseDelayMs: Long = 1_000,
    val maxRetryAfterMs: Long = 60_000,
    val attemptTimeoutMs: Long = 180_000,
    /**
     * A per-minute 429 that asks to wait longer than this hands an unpinned call to the next key still free for the
     * model at once (a 429 is not billed); the last free key, or a pinned one, waits as before.
     */
    val moveOnAfterMs: Long = 10_000,
    /** A per-minute 429 ends the call at once ([AiResult.RateLimited]): the key test, where a 429 already says the key was accepted. */
    val limitEndsCall: Boolean = false,
) {
    /** Wait after the [failedTries]-th failed try of one model: base, 2·base, 4·base … */
    fun backoffMs(failedTries: Int): Long = baseDelayMs shl (failedTries - 1).coerceIn(0, 20)

    companion object {
        /**
         * [attemptTimeoutMs] of a small request with a small answer (a subtitle sheet, the key test): an answer that
         * has not come in 90 s is not coming, and the job pauses sooner. Text (Write script parts are sized for up to
         * 1.5 × 100 s), audio and Watch keep 180 s, so a slow answer is not paid for twice.
         */
        const val SMALL_ATTEMPT_MS = 90_000L
    }
}

/** One request to one model, classified for [ModelChain]. Providers map HTTP results onto these. */
sealed interface Attempt<out T> {
    data class Success<out T>(val value: T, val promptTokens: Int? = null, val outputTokens: Int? = null, val thoughtTokens: Int? = null,
        val promptByModality: Map<String, Int>? = null, val cachedTokens: Int? = null) : Attempt<T> {
        /** The same answer's token counts (prompt, output, thinking, cache, modality) with the provider's own [value]. */
        fun <R> carrying(value: R): Success<R> = Success(value, promptTokens, outputTokens, thoughtTokens, promptByModality, cachedTokens)
    }

    /** 500/503 or an unusable answer: retry the same model with backoff. */
    data class Transient(val code: String, val msg: String) : Attempt<Nothing>

    /**
     * 429: waited for in-call only when [retryAfterMs] ≤ [RetryPolicy.maxRetryAfterMs], else next model. [daily] = the
     * answer named a daily quota: with [GeminiKeys] the next key asks, nothing is waited for.
     */
    data class Limited(val retryAfterMs: Long?, val msg: String, val daily: Boolean = false) : Attempt<Nothing>

    /** Model missing, retired or not allowed for this key: go to the next candidate at once. */
    data class Unavailable(val code: String, val msg: String) : Attempt<Nothing>

    /**
     * Bad key, bad request, blocked content, no network, an answer cut off at the output limit: stop; another model will not
     * help. [NetworkFailure.NOT_CONNECTED] (the request never left the device) is asked again on the same model first.
     */
    data class Fatal(val code: String, val msg: String) : Attempt<Nothing>
}

/**
 * Runs one stage call over the ordered `candidates` list from `config/models.json`: backoff on transient
 * errors, short 429 waits, next candidate on long 429 / unavailable. A timeout or a lost connection ends the call
 * (`timeout` / `network`, the job pauses): the request may already have reached the model and been billed, so another
 * model is not asked to do the same work again. A request that never left the device is asked again on the same model
 * and key, with backoff, before the call ends with `network`. Each request that left the device is counted in [usage]. Cancellation
 * propagates unchanged, so a cancelled call never yields a partial result.
 */
class ModelChain(
    private val policy: RetryPolicy = RetryPolicy(),
    private val usage: UsageCounter? = null,
    /** Shared by the chains of one registry; null = every call starts at the first candidate. */
    private val retired: RetiredModels? = null,
    /** The Gemini keys of one registry; null = every request goes with the one key the provider passes. */
    private val keys: GeminiKeys? = null,
) {
    /**
     * [block] — one request of a provider: its key check and its [run]s — with the saved Gemini keys read once for all
     * of it ([GeminiKeys.reading]); without [keys] just [block].
     */
    suspend fun <T> reading(block: suspend () -> T): T {
        val ring = keys ?: return block()
        return ring.reading(block)
    }

    /**
     * [run] with the API key: without [keys] every request goes with [key]. With them, every saved key (in
     * [GeminiKeys.order], or only the [PinnedKey]) asks a model before any key asks the next one, each key inside its
     * own limits: a per-minute 429 is waited for on the same key, up to a minute in all, then the work moves to the next
     * key — at once when the wait would be longer than [RetryPolicy.moveOnAfterMs] and a later key is still free for the
     * model (not with a [PinnedKey]); a daily one, `limit: 0`, a refused key or a 403 (the key may not do this work: skipped for the rest of the
     * call, the next calls start on the next key; a [PinnedKey] stops) goes to the next key at once; a missing model (404)
     * or a server error that stays goes to the next model; a timeout or a lost connection ends the call. A key still
     * cooling after a per-minute 429 ([GeminiKeys.busyMs]) is not asked while another key may ask the model; when every
     * key that may ask it is cooling, the call waits for the first one free (within [RetryPolicy.maxRetryAfterMs], else
     * the next model). Every key at its daily limit: [AiResult.RateLimited] until
     * midnight Pacific ([GeminiKeys.ALL_AT_LIMIT]). [key] is used when no key is saved in the list (tests, a key set
     * another way).
     */
    suspend fun <T> run(candidates: List<String>, key: String, attempt: suspend (model: String, key: String) -> Attempt<T>): AiResult<T> {
        val ring = keys ?: return run(candidates) { attempt(it, key) }
        if (candidates.isEmpty()) return AiResult.Failed("no_model", "No candidate models configured")
        val saved = ring.saved().ifEmpty { listOf(KeySlot(1, key)) }
        val pinned = coroutineContext[PinnedKey]?.slot
        val slots = if (pinned != null) saved.filter { it.slot == pinned } else ring.order(saved)
        if (slots.isEmpty()) return AiResult.Failed("no_api_key", "Gemini key $pinned is no longer saved in Settings")
        var attempts = 0
        var limited: Attempt.Limited? = null
        var daily = false
        var last: Attempt<Nothing>? = null
        /** Keys that answered 403 to this call: the key is valid but may not do this work, so the next key asks. */
        val denied = mutableSetOf<Int>()
        models@ for (model in retired?.order(candidates) ?: candidates) {
            // Every key that may ask the model is cooling after a per-minute 429: wait for the first one free, as the
            // 429 itself would have made the call wait, without asking again first.
            val cooling = slots.filter { it.slot !in denied && !ring.skips(it, model) }.minOfOrNull { ring.busyMs(it, model) } ?: 0L
            if (cooling in 1..policy.maxRetryAfterMs) {
                timedAiStage(AiTimingStage.RETRY_WAIT, status = 429, retryDelayMs = cooling) { delay(cooling) }
            }
            keys@ for (k in slots) {
                when {
                    k.slot in denied -> continue@keys
                    ring.refused(k) -> { if (last == null) last = Attempt.Fatal(INVALID_KEY, "Gemini did not accept key ${k.slot}. Check it in Settings."); continue@keys }
                    ring.noFreeQuota(k, model) -> continue@keys
                    ring.atDailyLimit(k, model) -> { daily = true; continue@keys }
                    ring.busyMs(k, model) > 0 -> {
                        val busy = Attempt.Limited(ring.busyMs(k, model), "$model asked key ${k.slot} to wait before the next request")
                        limited = listOfNotNull(limited, busy).minBy { it.retryAfterMs ?: Long.MAX_VALUE }
                        continue@keys
                    }
                }
                var tries = 0
                var waited = 0L
                while (true) {
                    tries++
                    attempts++
                    val mark = TimeSource.Monotonic.markNow()
                    val outcome = ask(model, k.slot) { attempt(model, k.key) }
                    when (outcome) {
                        // A pinned key has no other to hand the work to.
                        is Attempt.Fatal if outcome.code == PERMISSION_DENIED && pinned == null -> {
                            denied += k.slot
                            ring.moveOn(k, saved)
                            last = outcome
                            continue@keys
                        }
                        is Attempt.Success -> {
                            retired?.answered(model)
                            return answered(outcome, model, attempts, mark)
                        }
                        is Attempt.Fatal -> {
                            if (outcome.code == NetworkFailure.NOT_CONNECTED) {
                                if (tries >= policy.maxTries) return AiResult.Failed(NetworkFailure.NETWORK, outcome.msg)
                                timedAiStage(AiTimingStage.RETRY_WAIT) { delay(policy.backoffMs(tries)) }
                                continue
                            }
                            if (outcome.code != INVALID_KEY) return AiResult.Failed(outcome.code, outcome.msg)
                            ring.refuse(k)
                            last = outcome
                            continue@keys
                        }
                        is Attempt.Unavailable -> {
                            if (outcome.code == AiCodes.TIMEOUT) return AiResult.Failed(outcome.code, outcome.msg)
                            last = outcome
                            if (outcome.code == NO_FREE_QUOTA) {
                                ring.noFree(k, model)
                                continue@keys
                            }
                            if (outcome.code == RetiredModels.MODEL_UNAVAILABLE) retired?.retire(model)
                            continue@models
                        }
                        is Attempt.Transient -> {
                            last = outcome
                            if (tries >= policy.maxTries) continue@models
                            timedAiStage(AiTimingStage.RETRY_WAIT) { delay(policy.backoffMs(tries)) }
                        }
                        is Attempt.Limited -> {
                            if (outcome.daily) {
                                ring.dailyLimit(k, model, saved)
                                daily = true
                                continue@keys
                            }
                            if (policy.limitEndsCall) return AiResult.RateLimited(outcome.retryAfterMs, outcome.msg)
                            val wait = (outcome.retryAfterMs ?: policy.backoffMs(tries)).coerceAtLeast(0)
                            ring.busy(k, model, wait)
                            // The minute is the whole wait on one key (a 59 s delay after a 59 s wait moves on); a long
                            // wait goes to a later key that is still free for this model first, so no key idles meanwhile.
                            val later = pinned == null && wait > policy.moveOnAfterMs &&
                                slots.drop(slots.indexOf(k) + 1).any { it.slot !in denied && !ring.skips(it, model) && ring.busyMs(it, model) == 0L }
                            if (waited + wait > policy.maxRetryAfterMs || tries >= MINUTE_TRIES || later) {
                                limited = listOfNotNull(limited, outcome).minBy { it.retryAfterMs ?: Long.MAX_VALUE }
                                if (pinned == null) ring.moveOn(k, saved)
                                continue@keys
                            }
                            timedAiStage(AiTimingStage.RETRY_WAIT, status = 429, retryDelayMs = wait) { delay(wait) }
                            waited += wait
                        }
                    }
                }
            }
        }
        limited?.let { return AiResult.RateLimited(it.retryAfterMs, it.msg) }
        if (daily) {
            val models = retired?.order(candidates) ?: candidates
            slots.filter { k -> models.all { ring.atDailyLimit(k, it) || ring.noFreeQuota(k, it) } }.forEach(ring::spend)
            val reset = ring.msToReset()
            return AiResult.RateLimited(reset, "${GeminiKeys.ALL_AT_LIMIT}; they reset at midnight Pacific, in ${GeminiKeys.left(reset)}")
        }
        return when (val l = last) {
            is Attempt.Transient -> AiResult.Failed(l.code, l.msg)
            is Attempt.Unavailable -> AiResult.Failed(l.code, l.msg)
            is Attempt.Fatal -> AiResult.Failed(l.code, l.msg)
            else -> AiResult.Failed("failed", "All candidate models failed")
        }
    }

    private suspend fun <T> answered(outcome: Attempt.Success<T>, model: String, attempts: Int, mark: TimeSource.Monotonic.ValueTimeMark): AiResult<T> {
        // The job's log counts what every answered request reported, the cached part too.
        coroutineContext[AiRunTiming]?.addTokens(AiTokens.of(outcome.promptTokens, outcome.cachedTokens, outcome.outputTokens, outcome.thoughtTokens))
        return AiResult.Ok(
            outcome.value,
            Usage(model, attempts, mark.elapsedNow().inWholeMilliseconds, outcome.promptTokens, outcome.outputTokens, outcome.thoughtTokens,
                promptByModality = outcome.promptByModality, cachedTokens = outcome.cachedTokens),
        )
    }

    /**
     * One request within [RetryPolicy.attemptTimeoutMs], counted in [usage] for [model] (and key [slot]) once it is over.
     * A request that never left the device ([NetworkFailure.NOT_CONNECTED]) is not counted; a timed-out, failed or
     * cancelled one is, since it may have reached the model (the count errs high).
     */
    private suspend fun <T> ask(model: String, slot: Int?, attempt: suspend () -> Attempt<T>): Attempt<T> {
        var outcome: Attempt<T>? = null
        try {
            return (withTimeoutOrNull(policy.attemptTimeoutMs) { attempt() }
                ?: Attempt.Unavailable(AiCodes.TIMEOUT, "$model gave no answer within ${policy.attemptTimeoutMs / 1000} s"))
                .also { outcome = it }
        } finally {
            val left = (outcome as? Attempt.Fatal)?.code != NetworkFailure.NOT_CONNECTED
            if (left && usage != null) withContext(NonCancellable) { usage.record(model, slot) }
        }
    }

    suspend fun <T> run(candidates: List<String>, attempt: suspend (model: String) -> Attempt<T>): AiResult<T> {
        if (candidates.isEmpty()) return AiResult.Failed("no_model", "No candidate models configured")
        var attempts = 0
        var limited: Attempt.Limited? = null
        var last: Attempt<Nothing>? = null
        for (model in retired?.order(candidates) ?: candidates) {
            var tries = 0
            while (tries < policy.maxTries) {
                tries++
                attempts++
                val mark = TimeSource.Monotonic.markNow()
                val outcome = ask(model, null) { attempt(model) }
                if (outcome is Attempt.Success) retired?.answered(model)
                when (outcome) {
                    is Attempt.Success -> return answered(outcome, model, attempts, mark)
                    is Attempt.Fatal -> {
                        if (outcome.code != NetworkFailure.NOT_CONNECTED) return AiResult.Failed(outcome.code, outcome.msg)
                        if (tries >= policy.maxTries) return AiResult.Failed(NetworkFailure.NETWORK, outcome.msg)
                        timedAiStage(AiTimingStage.RETRY_WAIT) { delay(policy.backoffMs(tries)) }
                    }
                    is Attempt.Unavailable -> {
                        if (outcome.code == AiCodes.TIMEOUT) return AiResult.Failed(outcome.code, outcome.msg)
                        if (outcome.code == RetiredModels.MODEL_UNAVAILABLE) retired?.retire(model)
                        last = outcome
                        break
                    }
                    is Attempt.Transient -> {
                        last = outcome
                        if (tries < policy.maxTries) timedAiStage(AiTimingStage.RETRY_WAIT) { delay(policy.backoffMs(tries)) }
                    }
                    is Attempt.Limited -> {
                        if (policy.limitEndsCall) return AiResult.RateLimited(outcome.retryAfterMs, outcome.msg)
                        val wait = outcome.retryAfterMs?.coerceAtLeast(0)
                        if (wait != null && wait <= policy.maxRetryAfterMs && tries < policy.maxTries) {
                            timedAiStage(AiTimingStage.RETRY_WAIT, status = 429, retryDelayMs = wait) { delay(wait) }
                        } else {
                            limited = listOfNotNull(limited, outcome).minBy { it.retryAfterMs ?: Long.MAX_VALUE }
                            break
                        }
                    }
                }
            }
        }
        limited?.let { return AiResult.RateLimited(it.retryAfterMs, it.msg) }
        return when (val l = last) {
            is Attempt.Transient -> AiResult.Failed(l.code, l.msg)
            is Attempt.Unavailable -> AiResult.Failed(l.code, l.msg)
            else -> AiResult.Failed("failed", "All candidate models failed")
        }
    }
}

/**
 * Voice lock: true when the model was only busy (429, 5xx, timeout, an empty / unreadable answer after
 * the model fallback retries) or the network failed — the job pauses ("<model> is busy · Resume", "No connection to
 * <service> · Resume"). False for 400 / 404 / key / blocked: the job fails ("Model unavailable · Change voice…"). Never a
 * reason to switch models.
 */
fun AiResult<*>.isBusy(): Boolean = when (this) {
    is AiResult.RateLimited -> true
    is AiResult.Failed -> code in BUSY_CODES || code.startsWith("http_5")
    else -> false
}

private val BUSY_CODES = setOf(AiCodes.TIMEOUT, "empty_response", "invalid_response", "invalid_audio", NetworkFailure.NETWORK)

private const val INVALID_KEY = "invalid_api_key"
private const val PERMISSION_DENIED = "permission_denied"
private const val NO_FREE_QUOTA = "no_free_quota"

/** A per-minute 429 is asked again at most this often on one key (short retry delays add up to the minute first). */
private const val MINUTE_TRIES = 10
