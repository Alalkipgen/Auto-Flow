package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.bench.NumbersGate.Variant
import io.github.alalkipgen.autoflow.core.text.NumberSpeech
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The P11-5 numbers gate (next-level §6.2) with made-up read-backs; the live run is `VoiceBenchLiveTest.numbersGate`. */
class NumbersGateTest {
    private val lines = File("../docs/perf/voice-bench/numbers.my.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
    private val numbers = NumberSpeech()

    @Test fun theNumbersFileHasFiveLinesWithOneSafeNumberEach() {
        assertEquals(5, lines.size)
        lines.forEach { line ->
            val tokens = numbers.analyze(line)
            assertEquals(1, tokens.size, line)
            assertEquals(NumberSpeech.Kind.SAFE, tokens.single().kind, line)
            assertNotEquals(line, NumbersGate.text(line, Variant.WORDS), "words change the line: $line")
            assertEquals(line, NumbersGate.text(line, Variant.DIGITS))
        }
    }

    @Test fun aNumberHeardAsWordsOrWrittenBackAsDigitsIsRightAndAnotherNumberIsWrong() {
        val line = lines[1]
        assertEquals(0, NumbersGate.errors(line, NumbersGate.text(line, Variant.WORDS)))
        assertEquals(0, NumbersGate.errors(line, line), "a transcript may write the digits back")
        assertEquals(0, NumbersGate.errors(line, line.replace(" ", "")), "spaces do not matter")
        assertEquals(1, NumbersGate.errors(line, line.replace("၃,၅၀၀", "၃,၀၀၀")))
        assertEquals(1, NumbersGate.errors(line, line.replace("၃,၅၀၀", "")))
    }

    private fun takes(wrongDigits: Set<Int>, wrongWords: Set<Int> = emptySet(), wordFindings: Map<Int, List<String>> = emptyMap(), unread: Set<Pair<Int, Variant>> = emptySet()) =
        lines.indices.flatMap { i ->
            Variant.entries.map { v ->
                val wrong = (if (v == Variant.DIGITS) wrongDigits else wrongWords).contains(i + 1)
                val heard = if (wrong) lines[i].replace(Regex("[၀-၉][၀-၉,.]*"), "") else NumbersGate.text(lines[i], Variant.WORDS)
                GateTake(i + 1, v, heard.takeUnless { (i + 1 to v) in unread }, if (v == Variant.WORDS) wordFindings[i + 1].orEmpty() else listOf("PEAK"))
            }
        }

    @Test fun fewerNumberErrorsWithWordsAndNoNewFindingPasses() {
        val d = NumbersGate.decide(lines, takes(wrongDigits = setOf(1, 4)))
        assertTrue(d.pass, d.reason)
        assertEquals(GateDecision(true, 5, 2, 0, emptyList(), d.reason), d)
        val md = NumbersGate.markdown(lines, takes(setOf(1, 4)), d, "Kore", "2026-11-30", listOf("a note"))
        assertTrue("**Gate: PASS**" in md && "| **All** | 5 | **2** | **0** |" in md && "- a note" in md, md)
    }

    @Test fun noGainANewFindingOrAMissingReadBackFails() {
        val same = NumbersGate.decide(lines, takes(wrongDigits = setOf(2), wrongWords = setOf(3)))
        assertFalse(same.pass); assertTrue("did not lower" in same.reason, same.reason)
        val clipped = NumbersGate.decide(lines, takes(wrongDigits = setOf(2), wordFindings = mapOf(5 to listOf("PEAK", "CLIPPING"))))
        assertFalse(clipped.pass); assertEquals(listOf("line 5 CLIPPING"), clipped.newFindings)
        val unread = NumbersGate.decide(lines, takes(wrongDigits = setOf(2), unread = setOf(4 to Variant.WORDS)))
        assertFalse(unread.pass); assertTrue("4 words" in unread.reason, unread.reason)
        assertTrue("**Gate: FAIL**" in NumbersGate.markdown(lines, takes(setOf(2)), unread, "Kore", "2026-11-30", emptyList()))
    }
}
