package io.github.alalkipgen.autoflow.core.watch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** P13-3b (next-level §9): the Beats card's edits — each a new ledger numbered B001… in time order again. */
class BeatEditsTest {
    private fun beat(n: Int, start: Long, end: Long, type: BeatType = BeatType.VISUAL, visual: String = "မြင်ကွင်း $n", said: String = "",
        cast: List<String> = emptyList(), importance: Int = 3) = Beat(BeatRules.id(n), start, end, type, visual, said, cast, importance)

    private val ledger = BeatLedger(movieKey = "9000-120000", fps = 1.0, windows = 3, beats = listOf(
        beat(1, 1_000, 9_000),
        beat(2, 10_000, 16_000, BeatType.DIALOGUE, said = "Run!", cast = listOf("c1"), importance = 4),
        beat(3, 20_000, 30_000, cast = listOf("c2")),
        beat(4, 31_000, 40_000)))

    @Test fun textIsTrimmedAndKeepsTheIds() {
        val l = BeatEdits.text(ledger, "B002", "  လူနှစ်ယောက် ပြေးတယ် ", " Run now! ")!!
        assertEquals("လူနှစ်ယောက် ပြေးတယ်" to "Run now!", l.beats[1].visualMy to l.beats[1].dialogue)
        assertEquals(ledger.beats.map { it.id }, l.beats.map { it.id })
        assertSame(ledger, BeatEdits.text(ledger, "B001", "မြင်ကွင်း 1", ""), "no change = the same ledger")
        assertNull(BeatEdits.text(ledger, "B009", "x", ""))
    }

    @Test fun timesMoveTheBeatAndRenumberInTimeOrder() {
        val l = BeatEdits.times(ledger, "B004", 500, 900)!!
        assertEquals(listOf("B001", "B002", "B003", "B004"), l.beats.map { it.id })
        assertEquals("မြင်ကွင်း 4", l.beats[0].visualMy, "the moved beat is first now")
        assertEquals(500L to 900L, l.beats[0].startMs to l.beats[0].endMs)
        assertTrue(BeatLedgers.numbered(l))
        assertEquals(BeatIssue.TOO_SHORT, BeatLedgers.issue(l.beats[0], 120_000), "a short beat may be saved; it blocks the approval")
        assertNull(BeatEdits.times(ledger, "B001", 5_000, 5_000))
        assertNull(BeatEdits.times(ledger, "B001", -1, 5_000))
    }

    @Test fun importanceStaysWithinOneToFive() {
        assertEquals(5, BeatEdits.importance(ledger, "B002", 9)!!.beats[1].importance)
        assertEquals(1, BeatEdits.importance(ledger, "B002", 0)!!.beats[1].importance)
        assertEquals(2, BeatEdits.importance(ledger, "B001", 2)!!.beats[0].importance)
    }

    @Test fun deleteRenumbers() {
        val l = BeatEdits.delete(ledger, "B002")!!
        assertEquals(listOf("B001", "B002", "B003"), l.beats.map { it.id })
        assertEquals(listOf("မြင်ကွင်း 1", "မြင်ကွင်း 3", "မြင်ကွင်း 4"), l.beats.map { it.visualMy })
        assertNull(BeatEdits.delete(ledger, "B042"))
    }

    @Test fun mergeJoinsTwoBeatsUpToTwentySeconds() {
        assertTrue(BeatEdits.canMerge(ledger, "B001"))
        val l = BeatEdits.mergeWithNext(ledger, "B001")!!
        assertEquals(3, l.beats.size)
        val m = l.beats[0]
        assertEquals("B001", m.id)
        assertEquals(1_000L to 16_000L, m.startMs to m.endMs)
        assertEquals(BeatType.MIXED, m.type, "a visual and a dialogue beat")
        assertEquals("မြင်ကွင်း 1 မြင်ကွင်း 2", m.visualMy)
        assertEquals("Run!", m.dialogue)
        assertEquals(listOf("c1"), m.castIds)
        assertEquals(4, m.importance, "the higher importance")
        assertEquals(listOf("B001", "B002", "B003"), l.beats.map { it.id })

        assertTrue(BeatEdits.canMerge(ledger, "B002"), "10–30 s is exactly 20 s")
        assertEquals(BeatType.VISUAL, BeatEdits.joined(ledger.beats[2], ledger.beats[3])!!.type, "the same type stays")
        assertNull(BeatEdits.mergeWithNext(ledger, "B004"), "the last beat has no next")
    }

    @Test fun aMergeLongerThanTwentySecondsIsRefused() {
        val l = ledger.copy(beats = listOf(beat(1, 0, 8_000), beat(2, 9_000, 21_000)))
        assertFalse(BeatEdits.canMerge(l, "B001"))
        assertNull(BeatEdits.mergeWithNext(l, "B001"))
        val exact = ledger.copy(beats = listOf(beat(1, 0, 8_000), beat(2, 9_000, 20_000)))
        assertTrue(BeatEdits.canMerge(exact, "B001"), "exactly 20 s is allowed")
        assertEquals(listOf("c2", "c1"), BeatEdits.joined(beat(5, 0, 2_000, cast = listOf("c2")), beat(6, 3_000, 5_000, cast = listOf("c1", "c2")))!!.castIds)
    }
}
