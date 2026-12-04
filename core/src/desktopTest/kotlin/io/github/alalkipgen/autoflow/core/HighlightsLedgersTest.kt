package io.github.alalkipgen.autoflow.core

import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.Highlights
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The Shorts finder on the three committed ledgers of the same film (`docs/perf/watch-bench/`: the watch bench
 * baseline and the watch levers' arms A and B) — pins the clips and the agreement in `docs/perf/highlights.md`.
 */
class HighlightsLedgersTest {
    private fun ledger(name: String): List<Beat> = Json { ignoreUnknownKeys = true }
        .decodeFromString(ListSerializer(Beat.serializer()), File("../docs/perf/watch-bench/$name.json").readText())

    private fun times(clips: List<Highlights.Highlight>) = clips.map { "${it.startMs / 1000}–${it.endMs / 1000}" }

    @Test fun theReportsClipsAndAgreement() {
        val base = Highlights.find(ledger("ledger"))
        val a = Highlights.find(ledger("ledger-a"))
        val b = Highlights.find(ledger("ledger-b"))
        assertEquals(listOf("346–405", "405–455", "531–588", "190–224", "8–64"), times(base))
        assertEquals(listOf("445–501", "338–382", "530–588", "200–221", "400–445"), times(a))
        assertEquals(listOf("160–205", "345–395", "7–63", "425–477", "242–265"), times(b))
        assertEquals(listOf(5, 4, 4, 4, 4), base.map { it.peak })
        // Two 1 fps runs (the noise floor), then 1 fps against 0.5 fps.
        assertEquals(4, Highlights.agreement(base, a))
        assertEquals(2, Highlights.agreement(a, b))
        assertEquals(3, Highlights.agreement(base, b))
        assertEquals(3, Highlights.agreement(base.take(3), a)) // the baseline's best three are all among Arm A's five
        // Every importance-5 beat is in a clip, in all three ledgers; importance ≥ 4: 17 / 18, 10 / 14, 11 / 12.
        val ledgers = listOf(ledger("ledger") to base, ledger("ledger-a") to a, ledger("ledger-b") to b)
        for ((ledger, clips) in ledgers)
            assertEquals(emptyList(), ledger.filter { it.importance >= 5 }.map { it.id }.filter { id -> clips.none { id in it.beatIds } })
        assertEquals(listOf(17 to 18, 10 to 14, 11 to 12), ledgers.map { (ledger, clips) ->
            ledger.filter { it.importance >= 4 }.let { seeds -> seeds.count { s -> clips.any { s.id in it.beatIds } } to seeds.size }
        })
        assertEquals(listOf(255L, 224L, 226L), ledgers.map { (_, clips) -> clips.sumOf { it.durationMs } / 1000 })
    }
}
