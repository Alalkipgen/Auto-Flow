package io.github.alalkipgen.autoflow.core.subtitles

/**
 * Changed-strips dedupe (`docs/perf/ocr-dedupe.md`): which subtitle strips need reading. Strips are [add]ed in time order as
 * 8-bit gray pictures of the subtitle band ([width] × [height], [size]); a strip whose text strokes are the same as the first
 * strip of its run joins the run and is not sent — it shows what that first strip shows. Text strokes are thin bright
 * lines with darker pixels on both sides ([mask]), so a moving picture behind the same subtitle stays the same run,
 * and a new, changed or gone subtitle starts a new one. Two strips with (almost) no stroke are the same; a run never
 * passes [MAX_RUN] strips (10 s at 2 fps), so a subtitle the strokes miss is still looked at. [faint] = strips with
 * (almost) no stroke: when one of them is read with text, the strokes cannot see this video's subtitles and every
 * strip is read instead. Pure Kotlin, the same on Android, Windows and Linux.
 */
class OcrDedupe(val width: Int, val height: Int) {
    init { require(width >= 8 && height >= 8 && width.toLong() * height <= MAX_PIXELS) { "bad strip size" } }

    private var rep: BooleanArray? = null
    private var repStrokes = 0
    private var run = 0
    private val _reps = mutableListOf<Int>()
    private val _faint = mutableListOf<Int>()

    /** Strips added so far. */
    var count: Int = 0
        private set

    /** The first strip of each run, in order: the strips to read. */
    val reps: List<Int> get() = _reps

    /** Strips with fewer than [MIN_STROKES] stroke pixels. */
    val faint: List<Int> get() = _faint

    /** One strip: [width] × [height] gray bytes of [gray] from [offset]. */
    fun add(gray: ByteArray, offset: Int = 0) {
        require(offset >= 0 && offset.toLong() + width * height <= gray.size) { "short strip" }
        val m = mask(gray, offset, width, height)
        val n = m.count { it }
        if (n < MIN_STROKES) _faint += count
        val r = rep
        val same = r != null && run < MAX_RUN &&
            ((repStrokes < MIN_STROKES && n < MIN_STROKES) || (overlap(r, m, width, height) >= SAME && overlap(m, r, width, height) >= SAME))
        if (same) run++ else { rep = m; repStrokes = n; run = 1; _reps += count }
        count++
    }

    companion object {
        /** The most pixels a strip may have (far above [size]'s 1280 × 160), so `width × height` never wraps. */
        private const val MAX_PIXELS = 16_777_216L

        /** Strip pixels for the video's short side: the bench film (1280 × 534) at half size, where the strokes were tuned. */
        const val SHORT_SIDE = 267
        /** A stroke pixel is at least this bright … */
        const val BRIGHT = 180
        /** … and has a pixel at least this much darker within [REACH] px on both sides (left and right, or above and below). */
        const val CONTRAST = 110
        const val REACH = 2
        /** Same strokes: at least this share of each strip's stroke pixels has one within 1 px in the other. */
        const val SAME = 0.7
        /** Fewer stroke pixels = no subtitle seen. */
        const val MIN_STROKES = 8
        /** A run is at most this many strips long. */
        const val MAX_RUN = 20

        /**
         * The strips' width and height for a [videoWidth] × [videoHeight] video of which [share] is the band: the short
         * side at [SHORT_SIDE] px, so subtitle strokes (sized by the video's height, or a phone video's width) are as
         * thick as in the bench whatever the shape — 640 × 84 for the bench film, 474 × 84 for 16∶9. Even; width
         * 160–1280, height 16–160; an unknown size counts as 16∶9.
         */
        fun size(videoWidth: Int, videoHeight: Int, share: Double): Pair<Int, Int> {
            val (w, h) = if (videoWidth > 0 && videoHeight > 0) videoWidth to videoHeight else 1280 to 720
            val scale = SHORT_SIDE.toDouble() / minOf(w, h)
            return ((w * scale).toInt() / 2 * 2).coerceIn(160, 1280) to ((h * share * scale).toInt() / 2 * 2).coerceIn(16, 160)
        }

        /** The stroke pixels of one strip. */
        fun mask(gray: ByteArray, offset: Int, w: Int, h: Int): BooleanArray {
            require(w > 0 && h > 0 && w.toLong() * h <= MAX_PIXELS && offset >= 0 && offset.toLong() + w.toLong() * h <= gray.size) { "bad strip" }
            val out = BooleanArray(w * h)
            fun at(x: Int, y: Int): Int = gray[offset + y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)].toInt() and 0xFF
            for (y in 0 until h) for (x in 0 until w) {
                val v = at(x, y)
                if (v < BRIGHT) continue
                val dark = v - CONTRAST
                var left = false; var right = false; var up = false; var down = false
                for (d in 1..REACH) {
                    if (at(x - d, y) <= dark) left = true
                    if (at(x + d, y) <= dark) right = true
                    if (at(x, y - d) <= dark) up = true
                    if (at(x, y + d) <= dark) down = true
                }
                out[y * w + x] = (left && right) || (up && down)
            }
            return out
        }

        /** The share of [a]'s stroke pixels that have one of [b]'s within 1 px (1.0 when [a] has none). */
        fun overlap(a: BooleanArray, b: BooleanArray, w: Int, h: Int): Double {
            var total = 0; var near = 0
            for (y in 0 until h) for (x in 0 until w) {
                if (!a[y * w + x]) continue
                total++
                var hit = false
                for (dy in -1..1) for (dx in -1..1) {
                    val yy = y + dy; val xx = x + dx
                    if (!hit && yy in 0 until h && xx in 0 until w && b[yy * w + xx]) hit = true
                }
                if (hit) near++
            }
            return if (total == 0) 1.0 else near.toDouble() / total
        }
    }
}
