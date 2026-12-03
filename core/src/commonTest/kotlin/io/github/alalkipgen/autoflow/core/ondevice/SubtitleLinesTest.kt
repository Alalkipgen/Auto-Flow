package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Phase 15 F4d: which on-device OCR lines are subtitles, on made-up strips of a 1000 px band. */
class SubtitleLinesTest {
    private val w = 1000

    /** A line [half] px each side of [centre], text height [core]. */
    private fun line(text: String, centre: Int = 500, half: Int = 200, core: Int = 20, confidence: Float = 0.95f, top: Int = 100) =
        OcrLine(text, centre - half, top, centre + half, top + core + 8, core, confidence)

    /** Each subtitle shown in 4 strips in a row, plus [extra] (strip → lines). */
    private fun film(subs: List<OcrLine>, extra: Map<Int, List<OcrLine>> = emptyMap()): List<List<OcrLine>> {
        val strips = subs.flatMap { s -> List(4) { listOf(s) } }
        return strips.mapIndexed { n, l -> l + extra[n].orEmpty() }
    }

    private val subs = listOf("Where are you going", "I have failed", "These are dragon lands", "Get him, Scales!").map { line(it) }

    @Test
    fun theFilmSaysWhereAndHowBigItsSubtitlesAre() {
        val look = SubtitleLines.look(film(subs + line("Hey", half = 40, core = 24)), w)!!
        assertEquals(500.0, look.centre)
        assertEquals(20.0, look.core)
        assertTrue(look.centred)
        assertNull(SubtitleLines.look(listOf(listOf(line("3")), emptyList()), w), "no line with letters, no look")
        assertEquals(listOf(emptyList(), emptyList()), SubtitleLines.keep(listOf(listOf(line("3")), emptyList()), w))
    }

    @Test
    fun offTheCentreOfACentredFilmIsNeverASubtitle() {
        val sign = line("BANK", centre = 150, half = 60)
        val beside = line("Platform 9", centre = 820, half = 80)
        val kept = SubtitleLines.keep(film(subs, (0..15).associateWith { listOf(sign, beside) }), w)
        assertTrue(kept.all { strip -> strip.none { it.text == "BANK" || it.text == "Platform 9" } })
        assertEquals(16, kept.count { it.size == 1 }, "every subtitle stays")
        val near = line("Where are you going", centre = 530) // 30 px ≤ 0.04 × 1000
        assertEquals(listOf(near), SubtitleLines.keep(film(listOf(near) + subs.drop(1)), w)[0])
    }

    @Test
    fun oneReasonAloneNeverDropsALine() {
        val reply = line("谢谢", half = 30, core = 29) // big (1.45 ×), shown long, read surely
        val faint = line("I never said that", confidence = 0.6f)
        val kept = SubtitleLines.keep(film(subs + reply + faint), w)
        assertEquals(listOf(reply), kept[16])
        assertEquals(listOf(faint), kept[20])
    }

    @Test
    fun twoReasonsDropALine() {
        val letter = line("A", half = 10) // one letter, seen in one strip
        val digit = line("3", half = 10, confidence = 0.6f) // no letter, unsure
        val small = line("caption text", core = 9, confidence = 0.65f) // small, unsure
        val strips = film(subs, mapOf(1 to listOf(letter), 6 to listOf(digit), 7 to listOf(digit), 10 to listOf(small), 11 to listOf(small)))
        val kept = SubtitleLines.keep(strips, w)
        assertEquals(strips.map { s -> s.filter { it in subs } }, kept)
    }

    @Test
    fun aFilmWhoseSubtitlesAreNotCentredIsNotJudgedByPlace() {
        // Left-aligned subtitles: every line starts at 50 px, so their centres spread with their width.
        val left = listOf(300, 520, 760, 900).mapIndexed { i, right -> OcrLine("Line number $i here", 50, 100, right, 128, 20, 0.95f) }
        val sign = line("BANK", centre = 150, half = 60)
        val strips = film(left, (0..15).associateWith { listOf(sign) })
        assertEquals(false, SubtitleLines.look(strips, w)!!.centred)
        assertEquals(strips, SubtitleLines.keep(strips, w), "a sure, subtitle-sized line stays where nothing says where subtitles stand")
    }
}
