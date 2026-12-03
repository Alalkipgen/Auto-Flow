package io.github.alalkipgen.autoflow.core.ondevice

import kotlinx.coroutines.test.runTest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Phase 15 F3d-3: min-spec of two engines' music and the lowering under speech (the real engines: `SeparationBenchTest`). */
class VoiceRemovalTest {
    /** Music = [k] × the input, the voice the rest. */
    private class Scale(val k: Float) : OnDeviceSeparation {
        override suspend fun separate(left: FloatArray, right: FloatArray) =
            Stems(FloatArray(left.size) { left[it] * (1 - k) }, FloatArray(left.size) { right[it] * (1 - k) }, FloatArray(left.size) { left[it] * k }, FloatArray(left.size) { right[it] * k })
    }

    private fun film(n: Int, seed: Int): Pair<FloatArray, FloatArray> {
        val r = Random(seed)
        return FloatArray(n) { (0.5 * sin(2 * PI * 440 * it / 44_100) + 0.1 * r.nextDouble(-1.0, 1.0)).toFloat() } to FloatArray(n) { (0.3 * r.nextDouble(-1.0, 1.0)).toFloat() }
    }

    @Test
    fun minSpecGivesBackTheSoundWhenBothEstimatesAgree() {
        val (a, _) = film(10 * MinSpec.HOP + 2 * MinSpec.N, 1)
        val y = MinSpec().block(a, a.copyOf(), 10 * MinSpec.HOP - 7)
        y.indices.forEach { assertEquals(a[MinSpec.N + it], y[it], 1e-5f) }
    }

    @Test
    fun theQuieterMusicIsKeptAndBlocksJoinExactly() = runTest {
        val total = 2 * 1280 * MinSpec.HOP + 12_345 // three blocks, the last one short of a whole hop
        val (l, r) = film(total, 2)
        val music = ArrayList<Float>(total)
        val voice = ArrayList<Float>(total)
        val firstL = FloatArray(total); val firstR = FloatArray(total)
        var at = 0
        val read = { from: Long, n: Int -> l.copyOfRange(from.toInt(), from.toInt() + n) to r.copyOfRange(from.toInt(), from.toInt() + n) }
        VoiceRemoval.first(Scale(0.5f), total.toLong(), read, { a, b -> a.copyInto(firstL, at); b.copyInto(firstR, at); at += a.size })
        assertEquals(total, at)
        VoiceRemoval.second(Scale(0.25f), total.toLong(), read, { from, n -> firstL.copyOfRange(from.toInt(), from.toInt() + n) to firstR.copyOfRange(from.toInt(), from.toInt() + n) }, { s ->
            music += s.musicLeft.toList(); voice += s.voiceLeft.toList()
            assertTrue(s.musicRight.indices.all { abs(s.musicRight[it] + s.voiceRight[it]) <= 1f })
        })
        assertEquals(total, music.size)
        for (i in 0 until total step 997) {
            assertEquals(0.25f * l[i], music[i], 1e-4f, "music at $i")
            assertEquals(l[i] - music[i], voice[i], 1e-6f, "voice at $i")
        }
    }

    @Test
    fun theMusicIsLoweredOnlyUnderSpeechWithShortRamps() {
        val second = 44_100
        val duck = Duck(listOf(16_000 to 32_000), 6.0) // speech 1 s … 2 s
        val n = 3 * second
        val l = FloatArray(n) { 1f }
        val r = FloatArray(n) { 1f }
        duck.apply(0, l, r)
        val low = 10.0.pow(-6.0 / 20).toFloat()
        assertEquals(1f, l[second / 2], 1e-6f)
        assertEquals(low, l[3 * second / 2], 1e-6f)
        assertEquals(1f, l[2 * second + 2 * Duck.RAMP + 1], 1e-6f)
        assertEquals((1 + low) / 2, l[second - Duck.RAMP], 1e-3f) // the edge of the widened stretch: half-way
        // Block by block gives the same gain.
        val parts = FloatArray(n) { 1f }
        for (from in 0 until n step 30_001) {
            val m = minOf(30_001, n - from)
            val a = FloatArray(m) { 1f }
            duck.apply(from.toLong(), a, FloatArray(m) { 1f })
            a.copyInto(parts, from)
        }
        assertTrue(l.indices.all { l[it] == parts[it] && l[it] == r[it] })
    }
}
