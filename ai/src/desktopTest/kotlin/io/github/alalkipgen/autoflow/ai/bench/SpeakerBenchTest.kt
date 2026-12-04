package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Speaker bench scoring without a key: the scripts parse, ids are matched to names the best way, the gate is pooled. */
class SpeakerBenchTest {
    private val clip = SpeakerBench.parse(
        "t", "# c\n@lang en\n@voice A v-a MALE ADULT\n@voice B v-b FEMALE CHILD\nA: one\nB: two\nA: three\nA: four\n",
    )

    @Test
    fun theThreeBenchScriptsParse() {
        val clips = File("../docs/perf/speaker-bench").listFiles { f -> f.name.startsWith("clip-") && f.extension == "txt" }.orEmpty().sortedBy { it.name }
            .map { SpeakerBench.parse(it.nameWithoutExtension, it.readText()) }
        assertEquals(listOf("clip-1", "clip-2", "clip-3"), clips.map { it.name })
        assertEquals(listOf(2, 3, 4), clips.map { it.voices.size })
        assertTrue(clips.all { c -> c.lines.size >= 14 && c.voices.keys.all { v -> c.lines.any { it.first == v } } }, "every voice speaks")
        assertTrue(clips.any { c -> c.voices.values.count { it.gender == CastGender.MALE } >= 2 }, "two men in one clip")
        assertTrue(clips.any { c -> c.voices.values.any { it.age == CastAge.CHILD } })
        assertEquals(BenchVoice("v-b", CastGender.FEMALE, CastAge.CHILD), clip.voices["B"])
        assertEquals(listOf("A" to "one", "B" to "two", "A" to "three", "A" to "four"), clip.lines)
    }

    @Test
    fun theTimelineLeadsThenTakesTurnsWithGaps() {
        assertEquals(listOf(600L to 1_600L, 2_050L to 2_550L, 2_800L to 4_800L), SpeakerBench.timeline(listOf(1_000, 500, 2_000)))
    }

    @Test
    fun takesLoseTheirSilenceButKeepAMargin() {
        val take = ShortArray(1_000) { i -> if (i in 300..599) 2_000 else 10 }
        assertEquals(300 + 2 * 60, SpeakerBench.trim(take, rate = 1_000).size)
        assertEquals(1_000, SpeakerBench.trim(ShortArray(1_000), rate = 1_000).size, "all quiet stays as it is")
    }

    @Test
    fun idsAreMatchedOneToOneTheBestWay() {
        assertEquals(mapOf("S2" to "A", "S1" to "B"), SpeakerBench.bestMapping(listOf("A", "B", "A", "A"), listOf("S2", "S1", "S2", "S2")))
        // One id for both people: only one name can be right.
        assertEquals(mapOf("S1" to "A"), SpeakerBench.bestMapping(listOf("A", "B", "A", "A"), listOf("S1", "S1", "S1", "S1")))
        // A split speaker: the extra id maps to nothing.
        assertEquals(mapOf("S1" to "A", "S2" to "B"), SpeakerBench.bestMapping(listOf("A", "B", "A", "A"), listOf("S1", "S2", "S3", "S1")))
    }

    @Test
    fun unsureAndUnresolvedAreWrongAndTheGateIsPooled() {
        val s = SpeakerBench.score(clip, listOf("S1", "S2", null, null), mapOf("S1" to CastGender.MALE, "S2" to CastGender.MALE), unresolved = 1, found = 2)
        assertEquals(SpeakerScore("t", 4, 2, 1, 1, 1, 2, 2, mapOf("S1" to "A", "S2" to "B")), s)
        assertFalse(SpeakerBench.passes(listOf(s)))
        val perfect = SpeakerBench.score(clip, listOf("S1", "S2", "S1", "S1"), mapOf("S1" to CastGender.MALE, "S2" to CastGender.FEMALE), 0, 2)
        assertTrue(SpeakerBench.passes(List(9) { perfect } + s), "38 / 40 speaker, 37 / 40 gender")
        assertFalse(SpeakerBench.passes(emptyList()))
        val md = SpeakerBench.markdown(listOf(s), listOf(listOf("t", "1", "A", "S1 → A", "MALE", "yes")), "2026-11-30", "m", listOf("a note"))
        assertTrue("not passed" in md && "| t | 4 | 2 / 2 | 2 / 4 (50 %) | 1 / 4 (25 %) | 1 | 1 |" in md && "- a note" in md, md)
    }
}
