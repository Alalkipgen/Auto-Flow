package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.text.CaptionWidth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Recap captions in short timed chunks: at most two lines on screen at a time, each line measured in em. */
class CaptionChunksTest {
    private fun squash(s: String) = s.filterNot { it.isWhitespace() }

    private fun assertLinesFit(chunks: List<String>, maxEm: Double) {
        chunks.forEach { c ->
            val lines = c.split('\n')
            assertTrue(lines.size <= 2, "more than two lines: $c")
            lines.forEach { l ->
                assertTrue(CaptionWidth.em(l) <= maxEm, "too wide (${CaptionWidth.em(l)} em): $l")
                assertFalse(l.isBlank())
                assertFalse(l.first() in '\u102B'..'\u103E', "line starts with a combining mark: $l")
                assertFalse(l.last() == '\u1039', "line ends with a virama: $l")
            }
        }
    }

    @Test
    fun shortTextStaysOneCue() {
        val cue = SrtCue(200, 5_200, "ကောင်လေး")
        assertEquals(listOf(cue), CaptionChunks.split(listOf(cue), 10.0))
    }

    @Test
    fun longBurmeseNarrationBecomesTwoLineChunksOverTheSameTime() {
        val text = "ဒီဇာတ်ကားမှာ ကောင်လေးဟာ သူ့သူငယ်ချင်းကို ရှာဖို့ မြို့ကြီးဆီ ခရီးထွက်ခဲ့ပါတယ်။ " +
            "လမ်းမှာ သူဟာ အန္တရာယ်တွေ အများကြီးနဲ့ ကြုံတွေ့ခဲ့ရပြီး၊ နောက်ဆုံးမှာတော့ သူငယ်ချင်းကို ပြန်တွေ့ခဲ့ပါတယ်။"
        val out = CaptionChunks.split(listOf(SrtCue(1_000, 13_000, text)), 10.0)
        assertTrue(out.size >= 4, "chunks: ${out.size}")
        assertLinesFit(out.map { it.text }, 10.0)
        assertEquals(1_000, out.first().startMs)
        assertEquals(13_000, out.last().endMs)
        out.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs, "back to back") }
        assertTrue(out.all { it.endMs > it.startMs })
        assertEquals(squash(text), squash(out.joinToString("") { it.text }), "no text lost or changed")
        assertTrue(out.any { it.text.endsWith("ပါတယ်။") && "လမ်းမှာ" !in it.text }, "the second sentence starts a new chunk")
    }

    @Test
    fun burmeseWithoutSpacesIsCutOnlyBetweenSyllables() {
        val text = "ကျွန်တော်တို့ဟာအင်္ဂလိပ်စာကိုလေ့လာနေကြပြီးမြန်မာစာကိုလည်းဆက်လက်လေ့လာနေကြပါတယ်"
        val chunks = CaptionChunks.chunks(text, 10.0)
        assertLinesFit(chunks, 10.0)
        assertEquals(text, chunks.joinToString("") { it.replace("\n", "") })
        // Kinzi (င်္) and asat endings stay whole.
        val lines = chunks.flatMap { it.split('\n') }
        assertTrue(lines.none { it.startsWith("္") || it.startsWith("်") })
    }

    @Test
    fun syllableBoundaries() {
        val s = "ကျွန်တော်"
        // က|ျွ န် တော်: only before တ.
        val starts = s.indices.filter { CaptionChunks.isSyllableStart(s, it) }
        assertEquals(listOf(s.indexOf('တ')), starts)
        val stacked = "မန္တလေး"
        assertFalse(CaptionChunks.isSyllableStart(stacked, stacked.indexOf('တ')), "stacked under the virama")
        assertTrue(CaptionChunks.isSyllableStart(stacked, stacked.indexOf('လ')))
    }

    /** A consonant with a dot below (or anusvara) before its asat is the end of the syllable before, never a new one. */
    @Test
    fun aDotBelowBeforeTheAsatKeepsTheSyllableWhole() {
        for (word in listOf("ကြည့်", "သည့်", "ပြည့်", "ကန့်", "မြင့်", "ကြံ့")) {
            val inside = word.indices.drop(1).filter { CaptionChunks.isSyllableStart(word, it) }
            assertEquals(emptyList(), inside, word)
        }
        // A run of them without spaces is cut only between whole syllables.
        val text = "ကြည့်ရှုသူများအတွက်ပြည့်စုံသည့်ကန့်သတ်ချက်မြင့်မားသည့်ကြည့်ရှုမှု".repeat(2)
        val lines = CaptionChunks.chunks(text, 4.0, 1)
        assertEquals(text, lines.joinToString(""))
        assertTrue(lines.none { it.startsWith("ည့်") || it.startsWith("န့်") || it.startsWith("င့်") }, lines.toString())
    }

    @Test
    fun aNumberStaysWithTheWordAfterIt() {
        val text = "ကျွန်တော် ဈေးထဲမှာ ပန်းသီး 3 ခုပါ ဝယ်ခဲ့တယ် ၁၂ နာရီ ကြာတယ် ၁၂၃ခု"
        val digits = ('0'..'9') + ('၀'..'၉')
        for (em in listOf(4.0, 5.0, 6.0, 7.0, 8.0, 9.0)) {
            val lines = CaptionChunks.chunks(text, em, 1)
            assertEquals(squash(text), squash(lines.joinToString("")))
            assertTrue(lines.dropLast(1).none { it.last() in digits }, "a line ends with a number at $em em: $lines")
        }
    }

    /** A sentence on two lines is two lines of about the same width, not a long one over a stub. */
    @Test
    fun twoLinesAreBalanced() {
        val text = "ဒီဇာတ်ကားမှာ ကောင်လေးဟာ သူ့သူငယ်ချင်းကို ရှာဖို့ ခရီးထွက်ခဲ့တယ်"
        val em = CaptionWidth.em(text) * 0.8
        val chunk = CaptionChunks.chunks(text, em).single().split('\n')
        assertEquals(2, chunk.size)
        val (top, bottom) = chunk.map { CaptionWidth.em(it) }
        assertTrue(kotlin.math.abs(top - bottom) < CaptionWidth.em(text) * 0.3, "$chunk: $top / $bottom em")
        assertTrue(top <= em && bottom <= em)
    }

    @Test
    fun latinWordsAreNotCutAndClauseMarksArePreferred() {
        val text = "The hero walks into the city, looking for his old friend."
        val chunks = CaptionChunks.chunks(text, 17.0)
        assertLinesFit(chunks, 17.0)
        val lines = chunks.flatMap { it.split('\n') }
        assertEquals(listOf("The hero walks into the city,", "looking for his old friend."), lines)
    }

    /** Burmese, English and Chinese lines are measured, so each fills about the same width. */
    @Test
    fun linesAreMeasuredNotCounted() {
        val my = CaptionChunks.lines("ကျွန်တော်တို့ဟာ အင်္ဂလိပ်စာကို လေ့လာနေကြပြီး မြန်မာစာကိုလည်း ဆက်လက်လေ့လာနေကြပါတယ်", 8.0)
        val zh = CaptionChunks.lines("我们正在学习英语，同时也在继续学习缅甸语和中文，每天都很努力", 8.0)
        for (l in my + zh) assertTrue(CaptionWidth.em(l) <= 8.0, l)
        assertTrue(zh.first().length <= 8, "a Chinese letter is 1 em: ${zh.first()}")
        assertTrue(my.first().length > 8, "a Burmese line holds more letters than 8 em of Chinese: ${my.first()}")
    }

    @Test
    fun sentencesAndShortOnesShareAChunk() {
        assertEquals(listOf("ဟုတ်ကဲ့။", "ဒါပေမဲ့ 3.5 နာရီကြာတယ်။"), CaptionChunks.sentences("ဟုတ်ကဲ့။ ဒါပေမဲ့ 3.5 နာရီကြာတယ်။"))
        assertEquals(listOf("ဟုတ်ကဲ့။\nဒါပေမဲ့ 3.5 နာရီကြာတယ်။"), CaptionChunks.chunks("ဟုတ်ကဲ့။ ဒါပေမဲ့ 3.5 နာရီကြာတယ်။", 14.0))
    }

    /** A short last chunk is not a flash: every chunk gets at least the shortest subtitle time when the cue has room. */
    @Test
    fun noChunkOnlyFlashes() {
        val text = "ဒီဇာတ်ကားမှာ ကောင်လေးဟာ သူ့သူငယ်ချင်းကို ရှာဖို့ မြို့ကြီးဆီ ခရီးထွက်ခဲ့ပါတယ် နော်"
        val out = CaptionChunks.split(listOf(SrtCue(0, 6_000, text)), 6.0, 1)
        assertTrue(out.size >= 3, out.toString())
        assertTrue(out.all { it.endMs - it.startMs >= CaptionChunks.MIN_CHUNK_MS }, out.map { it.endMs - it.startMs }.toString())
        assertEquals(0L to 6_000L, out.first().startMs to out.last().endMs)
        out.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs) }
        // A cue too short for that keeps the plain shares.
        val tight = CaptionChunks.split(listOf(SrtCue(0, 1_000, text)), 6.0, 1)
        assertEquals(1_000L, tight.last().endMs)
        assertEquals(listOf(0L, 500L, 1_000L), CaptionChunks.edges(0, 1_000, listOf(1, 1)))
        assertEquals(listOf(0L, 728L, 2_000L), CaptionChunks.edges(0, 2_000, listOf(1, 20)), "the stub gets 700 ms and its share of the rest")
        assertEquals(listOf(0L, 1_000L, 3_000L), CaptionChunks.edges(0, 3_000, listOf(1, 2)), "no stub: the plain shares")
    }

    @Test
    fun chunkEdgesTimeTheChunksInTakeTime() {
        val text = "The hero walks into the city. He looks for his old friend. Nobody knows him there."
        val chunks = CaptionChunks.chunks(text, 10.0)
        assertTrue(chunks.size >= 2, chunks.toString())
        // One edge per chunk start plus the last end: each chunk exactly there.
        val edges = (0..chunks.size).map { 100L + it * 700L }
        val exact = CaptionChunks.timed(text, 10_000, edges, 10.0)
        assertEquals(chunks, exact.map { it.text })
        assertEquals(edges.zipWithNext(), exact.map { it.startMs to it.endMs })
        // Just [start, end]: the chunks share that window, one after the other.
        val window = CaptionChunks.timed(text, 10_000, listOf(500L, 4_500L), 10.0)
        assertEquals(500L, window.first().startMs)
        assertEquals(4_500L, window.last().endMs)
        assertTrue(window.zipWithNext().all { (a, b) -> a.endMs == b.startMs })
        // Invalid edges (past the take, not increasing, too few): automatic over the whole take.
        val automatic = CaptionChunks.timed(text, 3_000, null, 10.0)
        assertEquals(0L to 3_000L, automatic.first().startMs to automatic.last().endMs)
        for (bad in listOf(listOf(500L, 4_500L), listOf(900L, 400L), listOf(100L), listOf(-1L, 800L))) {
            assertEquals(automatic, CaptionChunks.timed(text, 3_000, bad, 10.0), bad.toString())
        }
    }
}
