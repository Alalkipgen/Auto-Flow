package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.bench.ReadBackGate.Line
import io.github.alalkipgen.autoflow.ai.bench.ReadBackGate.Take
import io.github.alalkipgen.autoflow.core.quality.ReadBackFinding.BAD
import io.github.alalkipgen.autoflow.core.quality.ReadBackFinding.DIFF
import io.github.alalkipgen.autoflow.core.quality.ReadBackFinding.SAME
import io.github.alalkipgen.autoflow.core.quality.ReadBackPick.Why
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** G-RB scoring (offline): the seeded set reads, and a bad take counts as caught only when the smart reading finds it too. */
class ReadBackGateTest {
    @Test fun theSeededSetHasSixtyLinesAndSixSeeds() {
        val lines = ReadBackGate.parse(File("../docs/perf/read-back/lines.tsv").readText())
        assertEquals(60, lines.size)
        assertEquals((1..60).toList(), lines.map { it.n })
        assertEquals(listOf(1, 6, 18, 21, 41, 58), lines.filter { it.seeded }.map { it.n })
        assertEquals(6, lines.count { it.voice == "Kore" })
        assertTrue(lines.all { it.voice in setOf("Kore", "Thiha", "Nilar") })
    }

    @Test fun aBadTakeIsCaughtOnlyWhenPickedAndFoundAgain() {
        val plain = Line(1, "Thiha", "ဟုတ်ကဲ့", "ဟုတ်ကဲ့")
        val seed = Line(2, "Thiha", "၁၅ မိနစ်", "၅၀ မိနစ်")
        val takes = listOf(Take(seed, Why.NUMBER, DIFF, BAD), Take(plain, null, DIFF, null), Take(plain.copy(n = 3), Why.SAMPLE, SAME, SAME),
            Take(seed.copy(n = 4), Why.NUMBER, BAD, SAME))
        val s = ReadBackGate.score(takes)
        assertEquals(listOf(3, 1, 2, 1, 1, 0), listOf(s.bad, s.caught, s.seededBad, s.seededCaught, s.naturalBad, s.naturalCaught))
        assertFalse(s.pass)
        assertTrue(ReadBackGate.score(takes.take(1) + takes[2]).pass)
        assertFalse(ReadBackGate.score(listOf(takes[2])).pass, "no bad take found: nothing to show")
        val md = ReadBackGate.markdown(takes, 10_000, 2_000, 2, 1, 30, "2026-12-02", listOf("a note"))
        assertTrue("**G-RB: FAIL** — smart catches 33 %" in md, md)
        assertTrue("tokens 20 % of reading every line" in md)
    }
}
