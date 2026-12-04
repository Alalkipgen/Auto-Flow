package io.github.alalkipgen.autoflow.core.ondevice

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Phase 15 F3d: a film through a separation engine one window at a time (the real engine: `SherpaSeparationTest`). */
class SeparationWindowsTest {
    /** Music = the input, no voice; it also checks that every window carries its margins of sound or silence. */
    private class Echo : OnDeviceSeparation {
        val sizes = mutableListOf<Int>()
        override suspend fun separate(left: FloatArray, right: FloatArray): Stems {
            sizes += left.size
            return Stems(FloatArray(left.size), FloatArray(left.size), left.copyOf(), right.copyOf())
        }
    }

    @Test
    fun theKeptMiddlesCoverTheFilmOnceWithAMarginEachSide() {
        val w = SeparationWindows.of(25, keep = 10, margin = 3)
        assertEquals(listOf(0L to 10L, 10L to 20L, 20L to 25L), w.map { it.keepFrom to it.keepTo })
        assertEquals(listOf(-3L to 13L, 7L to 23L, 17L to 28L), w.map { it.from to it.to })
        assertEquals(emptyList(), SeparationWindows.of(0))
        assertEquals(1, SeparationWindows.of(SeparationWindows.KEEP.toLong()).size)
    }

    @Test
    fun aFilmComesBackWholeAndInOrder() = runTest {
        val total = 25
        val left = FloatArray(total) { it + 1f }
        val right = FloatArray(total) { -(it + 1f) }
        val reads = mutableListOf<Pair<Long, Int>>()
        val music = mutableListOf<Float>()
        val back = mutableListOf<Float>()
        val progress = mutableListOf<Double>()
        val engine = Echo()
        SeparationWindows.run(engine, total.toLong(), { from, count ->
            reads += from to count
            left.copyOfRange(from.toInt(), from.toInt() + count) to right.copyOfRange(from.toInt(), from.toInt() + count)
        }, { s -> music += s.musicLeft.toList(); back += s.musicRight.toList(); assertTrue(s.voiceLeft.all { it == 0f }) }, { progress += it }, keep = 10, margin = 3)
        assertContentEquals(left.toList(), music)
        assertContentEquals(right.toList(), back)
        assertEquals(listOf(0L to 13, 7L to 16, 17L to 8), reads, "reads stay inside the film")
        assertEquals(listOf(16, 16, 11), engine.sizes, "beyond the film's ends the engine hears silence")
        assertEquals(1.0, progress.last())
    }

    @Test
    fun anEngineThatLosesFramesIsAnError() = runTest {
        val short = object : OnDeviceSeparation {
            override suspend fun separate(left: FloatArray, right: FloatArray) = FloatArray(left.size - 1).let { Stems(it, it, it, it) }
        }
        assertFailsWith<IllegalStateException> {
            SeparationWindows.run(short, 5, { _, n -> FloatArray(n) to FloatArray(n) }, {}, keep = 10, margin = 1)
        }
    }
}
