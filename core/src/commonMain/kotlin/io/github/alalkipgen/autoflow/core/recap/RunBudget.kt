package io.github.alalkipgen.autoflow.core.recap

import kotlinx.serialization.Serializable

/**
 * The token budget of one AI run, from Settings → AI: [limitTokens] = the optional cap
 * (null = off, the default; no cap until the owner sets one) and [confirmTokens] = `ai.confirmTokensPerRun`, above
 * which the high end of a run's estimate must be confirmed (default 300 k). Pure and in `:core`, so Android, Windows and
 * Linux check alike.
 *
 * Limit: the budget cannot promise exactly-once billing. If the app dies after the provider accepted a request
 * but before the answer was saved, the resumed run sends it again and both may be billed.
 */
@Serializable
data class RunBudget(val limitTokens: Long? = null, val confirmTokens: Long = DEFAULT_CONFIRM_TOKENS) {
    companion object {
        const val DEFAULT_CONFIRM_TOKENS = 300_000L
    }
}

/** Before Start: [SEND] as asked, [CONFIRM] the high end passes the confirm line, [OVER] it passes the set cap. */
enum class BudgetVerdict { SEND, CONFIRM, OVER }

/** Where a run stopped (nothing was sent): the usage recorded so far, the next request's high end, and the cap. */
@Serializable
data class BudgetStop(val usedTokens: Long, val nextTokens: Long, val limitTokens: Long)

/** The run budget check, the same for every run: before Start on each paid confirm card, and before each request or job item. */
object BudgetCheck {
    /** Before Start, on the whole run's estimate: [BudgetVerdict.OVER] past a set cap, [BudgetVerdict.CONFIRM] past the confirm line. */
    fun start(highTokens: Long, budget: RunBudget): BudgetVerdict {
        val limit = budget.limitTokens
        return when {
            limit != null && highTokens > limit -> BudgetVerdict.OVER
            highTokens > budget.confirmTokens -> BudgetVerdict.CONFIRM
            else -> BudgetVerdict.SEND
        }
    }

    /**
     * Before each request: the usage recorded so far ([usedTokens]) plus the high end of this request's estimate
     * ([nextTokens]) against the cap [limitTokens]. Null = send it; otherwise the run stops here, before sending.
     */
    fun next(usedTokens: Long, nextTokens: Long, limitTokens: Long?): BudgetStop? {
        val used = usedTokens.coerceAtLeast(0)
        val next = nextTokens.coerceAtLeast(0)
        // `used <= limit - next`, not `used + next <= limit`: a huge estimate must not overflow into "fits".
        return if (limitTokens == null || (next <= limitTokens && used <= limitTokens - next)) null else BudgetStop(used, next, limitTokens)
    }

    /**
     * The usage recorded so far, one entry per answered request as (the real tokens the provider reported, the high end of
     * its estimate): the real count, or the high end when the provider reported none — never less than was likely billed.
     */
    fun used(requests: List<Pair<Long?, Long>>): Long = requests.sumOf { (real, high) -> (real ?: high).coerceAtLeast(0) }

    /** One item's share of a run of [items] items whose estimate tops out at [highTokens], rounded up. */
    fun perItem(highTokens: Long, items: Int): Long {
        val high = highTokens.coerceAtLeast(0)
        return if (items <= 1) high else high / items + if (high % items == 0L) 0 else 1
    }
}
