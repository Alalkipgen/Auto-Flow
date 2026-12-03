package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * G-SEP's fix round (Phase 15 F3d-3; Q-73 → D-215), frozen from dev on three other films (`docs/perf/separation.md`
 * § Fix round (dev)): the music stems of two engines — Spleeter (30 s windows with 2 s margins) and UVR-MDX-Net 9482
 * ([SECOND_KEEP] with [SECOND_MARGIN]) — combined per STFT bin, the quieter kept ([MinSpec]); then [Duck] lowers that
 * music where the voice stem (original − music) has speech. Two passes, so only one engine is loaded at a time: [first]
 * writes Spleeter's music (to a scratch file), [second] runs UVR and combines. Shared Kotlin; memory flat for any length.
 */
object VoiceRemoval {
    /** Pass 1 over [total] frames ([read] as in [SeparationWindows.run]): [engine]'s music, in order, to [write]. */
    suspend fun first(
        engine: OnDeviceSeparation,
        total: Long,
        read: (from: Long, count: Int) -> Pair<FloatArray, FloatArray>,
        write: (FloatArray, FloatArray) -> Unit,
        progress: (Double) -> Unit = {},
    ) = SeparationWindows.run(engine, total, read, { write(it.musicLeft, it.musicRight) }, progress)

    /**
     * Pass 2: [engine]'s music over the film, min-spec with pass 1's ([firstMusic] gives frames from … from + count of
     * it, always inside the film); each block's music and voice (original − music) go to [write] in order.
     */
    suspend fun second(
        engine: OnDeviceSeparation,
        total: Long,
        read: (from: Long, count: Int) -> Pair<FloatArray, FloatArray>,
        firstMusic: (from: Long, count: Int) -> Pair<FloatArray, FloatArray>,
        write: (Stems) -> Unit,
        progress: (Double) -> Unit = {},
    ) {
        val b = Cursor(engine, total, read, SECOND_KEEP, SECOND_MARGIN)
        val spec = MinSpec()
        val n = MinSpec.N
        var s = 0L
        while (s < total) {
            val e = minOf(s + BLOCK, total)
            val up = (e - s + MinSpec.HOP - 1) / MinSpec.HOP * MinSpec.HOP
            val (al, ar) = inside(total, s - n, s + up + n, firstMusic)
            val (bl, br) = b.take(s - n, s + up + n)
            val len = (e - s).toInt()
            val ml = spec.block(al, bl, len)
            val mr = spec.block(ar, br, len)
            val (ol, or) = read(s, len)
            write(Stems(FloatArray(len) { ol[it] - ml[it] }, FloatArray(len) { or[it] - mr[it] }, ml, mr))
            b.drop(e - n)
            progress(e.toDouble() / total)
            s = e
        }
    }

    /** Frames [from] until [to] of [read], silence outside the film. */
    private fun inside(total: Long, from: Long, to: Long, read: (Long, Int) -> Pair<FloatArray, FloatArray>): Pair<FloatArray, FloatArray> {
        val l = FloatArray((to - from).toInt())
        val r = FloatArray(l.size)
        val lo = maxOf(from, 0L)
        val hi = minOf(to, total)
        if (hi > lo) { val (a, c) = read(lo, (hi - lo).toInt()); a.copyInto(l, (lo - from).toInt()); c.copyInto(r, (lo - from).toInt()) }
        return l to r
    }

    /** One engine's music, stitched from its windows' kept middles and handed out in order. */
    private class Cursor(
        private val engine: OnDeviceSeparation,
        private val total: Long,
        private val read: (Long, Int) -> Pair<FloatArray, FloatArray>,
        keep: Int,
        margin: Int,
    ) {
        private val windows = SeparationWindows.of(total, keep, margin)
        private var next = 0
        private var base = 0L
        private var size = 0
        private var left = FloatArray(0)
        private var right = FloatArray(0)

        /** Music frames [from] until [to] (never before what was dropped); silence outside the film. */
        suspend fun take(from: Long, to: Long): Pair<FloatArray, FloatArray> {
            while (base + size < minOf(to, total)) {
                val st = SeparationWindows.window(engine, windows[next++], total, read)
                if (left.size < size + st.size) { left = left.copyOf(size + st.size); right = right.copyOf(size + st.size) }
                st.musicLeft.copyInto(left, size); st.musicRight.copyInto(right, size); size += st.size
            }
            val l = FloatArray((to - from).toInt())
            val r = FloatArray(l.size)
            val lo = maxOf(from, 0L)
            val hi = minOf(to, total)
            check(lo >= base || hi <= lo) { "frame $lo was already dropped" }
            if (hi > lo) {
                left.copyInto(l, (lo - from).toInt(), (lo - base).toInt(), (hi - base).toInt())
                right.copyInto(r, (lo - from).toInt(), (lo - base).toInt(), (hi - base).toInt())
            }
            return l to r
        }

        fun drop(before: Long) {
            val d = (before - base).coerceIn(0L, size.toLong()).toInt()
            left.copyInto(left, 0, d, size); right.copyInto(right, 0, d, size)
            base += d; size -= d
        }
    }

    const val SECOND_KEEP = 8 * OnDeviceSeparation.SAMPLE_RATE
    const val SECOND_MARGIN = 1 * OnDeviceSeparation.SAMPLE_RATE

    /** The two depths G-SEP's fix round judges, in the order they are preferred (D-215). */
    val DUCK_DB = listOf(3.0, 6.0)

    /** G-SEP passed at 3 dB (run 47124554684, D-216): the depth the app offers; 6 dB is not used. */
    const val OFFERED_DB = 3.0

    /**
     * Free memory a device needs before it starts (F5 U-6a, D-217): UVR's pass is the peak — G-SEP's run measured
     * 2.93 GB peak RSS for the whole bench process, and `VoiceRemovalRealTest` 86 MB → 2 451 MB for the task alone in a
     * fresh process (≈ 2.4 GB more); 3 GB leaves ≈ 25 % over that (`docs/perf/separation.md` § In the app).
     */
    const val MEMORY_BYTES = 3_000_000_000L
    private const val BLOCK = 1280L * MinSpec.HOP
}

/**
 * Per STFT bin (periodic Hann [N], hop [HOP]) the quieter of two estimates ("min-spec"), then overlap-added back —
 * per channel, on the hop grid of the whole film (frames start at k × HOP − N), so blocks join exactly.
 */
internal class MinSpec {
    private val fft = Fft(N)
    private val re = DoubleArray(N)
    private val im = DoubleArray(N)
    private val m = Array(2) { DoubleArray(N + 2) } // two frames' half spectra, re / im interleaved
    private val wsum = DoubleArray(HOP) { ph -> (0 until N / HOP).sumOf { j -> WINDOW[ph + j * HOP].let { it * it } } }

    /** [a] and [b] cover the block's frames − N until whole hops + N; gives the block's [len] frames. */
    fun block(a: FloatArray, b: FloatArray, len: Int): FloatArray {
        val up = a.size - 2 * N
        val y = DoubleArray(up)
        val frames = (up + N) / HOP - 1
        var pending = -1
        for (f in 0 until frames) {
            val q = (f + 1) * HOP
            for (j in 0 until N) { re[j] = a[q + j] * WINDOW[j]; im[j] = b[q + j] * WINDOW[j] }
            fft.transform(re, im, inverse = false)
            val out = m[f % 2]
            for (k in 0..N / 2) {
                val zr = re[k]; val zi = im[k]; val wr = re[(N - k) % N]; val wi = im[(N - k) % N]
                val ar = (zr + wr) / 2; val ai = (zi - wi) / 2 // the first signal's bin
                val br = (zi + wi) / 2; val bi = (wr - zr) / 2 // the second's
                if (ar * ar + ai * ai <= br * br + bi * bi) { out[2 * k] = ar; out[2 * k + 1] = ai } else { out[2 * k] = br; out[2 * k + 1] = bi }
            }
            if (f % 2 == 1) { inverse(y, pending, q); pending = -1 } else pending = q
        }
        if (pending >= 0) { m[1].fill(0.0); inverse(y, pending, -1) }
        return FloatArray(len) { (y[it] / maxOf(wsum[it % HOP], 1e-3)).toFloat() }
    }

    /** Both half spectra in [m] back to sound at once (one real, one imaginary), overlap-added at [q1] and [q2]. */
    private fun inverse(y: DoubleArray, q1: Int, q2: Int) {
        val x = m[0]; val z = m[1]
        for (k in 0 until N) {
            val h = if (k <= N / 2) k else N - k
            val s = if (k <= N / 2) 1.0 else -1.0 // the upper half is the conjugate
            re[k] = x[2 * h] - s * z[2 * h + 1]; im[k] = s * x[2 * h + 1] + z[2 * h]
        }
        fft.transform(re, im, inverse = true)
        for (j in 0 until N) {
            val o1 = q1 - N + j
            if (o1 in y.indices) y[o1] += re[j] * WINDOW[j]
            val o2 = q2 - N + j
            if (q2 >= 0 && o2 in y.indices) y[o2] += im[j] * WINDOW[j]
        }
    }

    companion object {
        const val N = 4096
        const val HOP = 1024
        val WINDOW = DoubleArray(N) { 0.5 - 0.5 * cos(2 * PI * it / N) }
    }
}

/**
 * The music lowered by [db] where speech was heard in the voice stem: each [stretches] (start, end in
 * [OnDeviceSpeech.RATE] samples) widened by [RAMP] each side, the gain smoothed over 2 × [RAMP] + 1 frames (outside the
 * film counts as not lowered). Applied block by block in place.
 */
class Duck(stretches: List<Pair<Int, Int>>, db: Double) {
    private val low = 10.0.pow(-db / 20)
    private val spans: List<LongArray> = stretches
        .map { (a, b) -> longArrayOf(maxOf(0L, a.toLong() * R / OnDeviceSpeech.RATE - RAMP), b.toLong() * R / OnDeviceSpeech.RATE + RAMP) }
        .sortedBy { it[0] }
        .fold(mutableListOf<LongArray>()) { acc, s -> acc.also { if (it.isNotEmpty() && s[0] <= it.last()[1]) it.last()[1] = maxOf(it.last()[1], s[1]) else it += s } }

    /** Frames [from] … from + size of [left] / [right], lowered in place. */
    fun apply(from: Long, left: FloatArray, right: FloatArray) {
        val lo = from - RAMP
        val n = left.size + 2 * RAMP
        val inside = IntArray(n + 1) // prefix count of lowered frames from lo
        val marks = IntArray(n + 1)
        for (s in spans) {
            if (s[1] <= lo || s[0] >= lo + n) continue
            marks[(maxOf(s[0], lo) - lo).toInt()]++
            marks[(minOf(s[1], lo + n) - lo).toInt()]--
        }
        var on = 0
        for (i in 0 until n) { on += marks[i]; inside[i + 1] = inside[i] + if (on > 0 && lo + i >= 0) 1 else 0 }
        for (i in left.indices) {
            val c = inside[i + 2 * RAMP + 1] - inside[i]
            if (c == 0) continue
            val g = (1.0 - (1.0 - low) * c / (2 * RAMP + 1)).toFloat()
            left[i] *= g; right[i] *= g
        }
    }

    companion object {
        private const val R = OnDeviceSeparation.SAMPLE_RATE
        const val RAMP = R / 20 // 50 ms
    }
}

/** In-place radix-2 complex FFT of a power-of-two [n]; the inverse divides by [n]. */
internal class Fft(private val n: Int) {
    private val cosT = DoubleArray(n / 2) { cos(2 * PI * it / n) }
    private val sinT = DoubleArray(n / 2) { sin(2 * PI * it / n) }
    private val rev = IntArray(n).also { r ->
        val bits = 31 - n.countLeadingZeroBits()
        for (i in 0 until n) { var x = i; var y = 0; repeat(bits) { y = (y shl 1) or (x and 1); x = x shr 1 }; r[i] = y }
    }

    fun transform(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        for (i in 0 until n) { val j = rev[i]; if (j > i) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t } }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            for (start in 0 until n step size) {
                for (j in 0 until half) {
                    val wr = cosT[j * step]; val wi = if (inverse) sinT[j * step] else -sinT[j * step]
                    val a = start + j; val b = a + half
                    val tr = re[b] * wr - im[b] * wi; val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti
                }
            }
            size *= 2
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }
}
