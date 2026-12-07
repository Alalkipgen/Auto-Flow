package io.github.alalkipgen.autoflow.media.ocr

import io.github.alalkipgen.autoflow.media.render.RenderCompiler
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * The pictures for reading burned-in subtitles: the source sampled at [fps] from a start time, only the
 * bottom [bottomShare] of each frame (where subtitles are burned), scaled to [width] and stacked [rows] to a sheet,
 * top first, with [padding] magenta pixels between the strips (a short last sheet is magenta below its last strip) —
 * one JPEG per sheet, so one picture request reads [rows] frames. ffmpeg's own `fps`, `crop`, `scale` and `tile`
 * filters and its JPEG encoder: the same command on Android, Windows and Linux (checked in CI on all three).
 * `round=up`: strip n is the frame on screen at exactly n ÷ [fps] (the default rounding keeps the last frame before
 * half a step later, measured in `OcrSheetsTest`).
 */
data class OcrSheets(val fps: Double = 2.0, val rows: Int = 10, val width: Int = 768, val bottomShare: Double = 0.32, val padding: Int = 6) {
    init {
        require(fps > 0 && rows > 0 && width >= 16 && bottomShare > 0 && bottomShare <= 1 && padding >= 0) { "bad OCR sheet settings" }
    }

    /** The time between two strips. */
    val stepMs: Long get() = (1000.0 / fps).roundToLong()

    /** [picks]: only these frames (0 = the first from the start time), stacked in order; null = every frame. */
    fun filter(picks: List<Int>? = null): String {
        require(picks == null || picks.isNotEmpty()) { "no frames picked" } // `select=''` is an ffmpeg error
        val select = picks?.let { p -> "select='${p.joinToString("+") { "eq(n,$it)" }}'," }.orEmpty()
        return "fps=${num(fps)}:round=up,$select${band()},scale=$width:-2,tile=1x$rows:padding=$padding:color=magenta"
    }

    /** [durationMs] of [source] from [startMs] → `pattern` (e.g. `sheets/%04d.jpg`, numbered from 1); [picks]: one sheet of those frames. */
    fun args(source: String, startMs: Long, durationMs: Long, pattern: String, picks: List<Int>? = null): List<String> =
        listOf("-y", "-nostdin", "-ss", RenderCompiler.sec(startMs), "-t", RenderCompiler.sec(durationMs), "-i", source,
            "-an", "-sn", "-dn", "-vf", filter(picks)) + (if (picks != null) listOf("-frames:v", "1") else emptyList()) +
            listOf("-q:v", "2", "-f", "image2", pattern)

    /** The same frames' band as raw 8-bit gray strips, [scanWidth] × [height] each, for `OcrDedupe`. */
    fun scanFilter(scanWidth: Int, height: Int): String = "fps=${num(fps)}:round=up,${band()},scale=$scanWidth:$height,format=gray"

    /** [durationMs] of [source] from [startMs] → [out]: the strips of [scanFilter], one after another. */
    fun scanArgs(source: String, startMs: Long, durationMs: Long, scanWidth: Int, height: Int, out: String): List<String> =
        listOf("-y", "-nostdin", "-ss", RenderCompiler.sec(startMs), "-t", RenderCompiler.sec(durationMs), "-i", source,
            "-an", "-sn", "-dn", "-vf", scanFilter(scanWidth, height), "-f", "rawvideo", out)

    /** Only [picks] (0 = the first frame from the start time), the band at [width] × [height] as RGB for on-device OCR. */
    fun stripFilter(picks: List<Int>, width: Int, height: Int): String =
        if (picks.isEmpty()) throw IllegalArgumentException("no frames picked") else "fps=${num(fps)}:round=up,select='${picks.joinToString("+") { "eq(n,$it)" }}',${band()},scale=$width:$height,format=rgb24"

    /** [durationMs] of [source] from [startMs] → [out]: the [picks]' strips of [stripFilter] as raw RGB, one after another. */
    fun stripArgs(source: String, startMs: Long, durationMs: Long, picks: List<Int>, width: Int, height: Int, out: String): List<String> =
        listOf("-y", "-nostdin", "-ss", RenderCompiler.sec(startMs), "-t", RenderCompiler.sec(durationMs), "-i", source,
            "-an", "-sn", "-dn", "-vf", stripFilter(picks, width, height), "-fps_mode", "passthrough", "-f", "rawvideo", out)

    /** The band of a [videoWidth] × [videoHeight] picture as on-device OCR reads it — the film's width, at most [maxWidth], even sides. */
    fun bandSize(videoWidth: Int, videoHeight: Int, maxWidth: Int = 1280): Pair<Int, Int> {
        if (videoWidth <= 0 || videoHeight <= 0) return maxWidth to ((maxWidth * 9 / 16) * bottomShare).toInt() / 2 * 2
        val w = minOf(videoWidth, maxWidth) / 2 * 2
        val h = (videoHeight * bottomShare * w / videoWidth).toInt() / 2 * 2
        return w to maxOf(2, h)
    }

    private fun band(): String {
        val share = num(bottomShare)
        return "crop=iw:ih*$share:0:ih-ih*$share"
    }

    /** The source time of strip [strip] (0 = top) on sheet [sheet] (0 = the first file). */
    fun atMs(startMs: Long, sheet: Int, strip: Int): Long = startMs + ((sheet.toLong() * rows + strip) * 1000.0 / fps).roundToLong()

    /** Sheets for [durationMs] (at most: ffmpeg may stop one frame early). */
    fun sheets(durationMs: Long): Int = ceil(ceil(durationMs * fps / 1000.0) / rows).toInt()

    private fun num(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()
}
