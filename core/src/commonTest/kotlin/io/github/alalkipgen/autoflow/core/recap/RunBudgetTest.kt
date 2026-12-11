package io.github.alalkipgen.autoflow.core.recap

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The budget check is in `:core` — the high end before Start against the confirm line
 * and the optional cap; before each request the usage so far plus the request's high end, so a run that would pass the
 * cap stops before sending.
 */
class RunBudgetTest {
    @Test fun defaultsAreNoCapAndAConfirmAbove300k() {
        val b = RunBudget()
        assertNull(b.limitTokens, "no cap until the owner sets one")
        assertEquals(300_000L, b.confirmTokens)
        assertEquals(BudgetVerdict.SEND, BudgetCheck.start(300_000, b), "the line itself is not above it")
        assertEquals(BudgetVerdict.CONFIRM, BudgetCheck.start(300_001, b))
    }

    @Test fun aCapBelowTheHighEndIsOverAndWinsOverTheConfirm() {
        assertEquals(BudgetVerdict.OVER, BudgetCheck.start(200_001, RunBudget(limitTokens = 200_000)))
        assertEquals(BudgetVerdict.OVER, BudgetCheck.start(400_000, RunBudget(limitTokens = 200_000)))
        assertEquals(BudgetVerdict.CONFIRM, BudgetCheck.start(400_000, RunBudget(limitTokens = 500_000)))
        assertEquals(BudgetVerdict.SEND, BudgetCheck.start(100_000, RunBudget(limitTokens = 200_000)))
        assertEquals(BudgetVerdict.SEND, BudgetCheck.start(600_000, RunBudget(limitTokens = 1_000_000, confirmTokens = 1_000_000)))
    }

    @Test fun eachRequestIsCheckedWithTheUsageSoFarAndStopsBeforeSending() {
        assertNull(BudgetCheck.next(0, 999_999_999, null), "no cap: always send")
        assertNull(BudgetCheck.next(60_000, 40_000, 100_000), "exactly the cap is allowed")
        assertEquals(BudgetStop(60_001, 40_000, 100_000), BudgetCheck.next(60_001, 40_000, 100_000))
        assertEquals(BudgetStop(0, 120_000, 100_000), BudgetCheck.next(0, 120_000, 100_000), "even the first request")
        assertEquals(BudgetStop(0, 5, 0), BudgetCheck.next(-3, 5, 0), "nothing below zero")
        assertEquals(BudgetStop(Long.MAX_VALUE, 1, 100_000), BudgetCheck.next(Long.MAX_VALUE, 1, 100_000), "no overflow into fits")
        assertEquals(BudgetStop(1, Long.MAX_VALUE, Long.MAX_VALUE), BudgetCheck.next(1, Long.MAX_VALUE, Long.MAX_VALUE))
        assertNull(BudgetCheck.next(0, Long.MAX_VALUE, Long.MAX_VALUE))
    }

    @Test fun theUsageCountsRealTokensElseTheHighEnd() {
        assertEquals(0, BudgetCheck.used(emptyList()))
        assertEquals(5_600 + 9_000 + 5_000, BudgetCheck.used(listOf(5_600L to 8_000L, null to 9_000L, 5_000L to 4_000L)))
    }

    @Test fun oneItemIsItsShareOfTheRunRoundedUp() {
        assertEquals(400, BudgetCheck.perItem(1_200, 3))
        assertEquals(401, BudgetCheck.perItem(1_201, 3))
        assertEquals(1_200, BudgetCheck.perItem(1_200, 1))
        assertEquals(1_200, BudgetCheck.perItem(1_200, 0), "no items: the whole run")
        assertEquals(0, BudgetCheck.perItem(-5, 3))
    }

    @Test fun aRunStopsAtTheFirstRequestThatWouldPassTheCap() {
        // Property: walking any run request by request, the sent total never passes the cap, and it stops exactly once.
        val random = kotlin.random.Random(13)
        repeat(200) {
            val highs = List(random.nextInt(1, 12)) { random.nextLong(1_000, 60_000) }
            val reals = highs.map { h -> if (random.nextInt(4) == 0) null else (h * random.nextDouble(0.5, 1.0)).toLong() }
            val cap = random.nextLong(1_000, 400_000)
            val sent = mutableListOf<Pair<Long?, Long>>()
            var stop: BudgetStop? = null
            for (i in highs.indices) {
                stop = BudgetCheck.next(BudgetCheck.used(sent), highs[i], cap)
                if (stop != null) break
                sent += reals[i] to highs[i]
            }
            assertTrue(BudgetCheck.used(sent) <= cap, "sent ${BudgetCheck.used(sent)} > cap $cap")
            if (sent.size < highs.size) assertEquals(BudgetCheck.used(sent), stop!!.usedTokens)
            else assertNull(stop)
        }
    }
}
