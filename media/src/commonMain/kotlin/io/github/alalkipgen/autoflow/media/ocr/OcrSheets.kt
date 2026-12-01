package io.github.alalkipgen.autoflow.media.ocr

import io.github.alalkipgen.autoflow.media.render.RenderCompiler
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * The pictures for reading burned-in subtitles (N-9, D-189): the source sampled at [fps] from a start time, only the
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

    fun filter(): String {
        val share = num(bottomShare)
        return "fps=${num(fps)}:round=up,crop=iw:ih*$share:0:ih-ih*$share,scale=$width:-2,tile=1x$rows:padding=$padding:color=magenta"
    }

    /** [durationMs] of [source] from [startMs] → `pattern` (e.g. `sheets/%04d.jpg`, numbered from 1). */
    fun args(source: String, startMs: Long, durationMs: Long, pattern: String): List<String> =
        listOf("-y", "-nostdin", "-ss", RenderCompiler.sec(startMs), "-t", RenderCompiler.sec(durationMs), "-i", source,
            "-an", "-sn", "-dn", "-vf", filter(), "-q:v", "2", "-f", "image2", pattern)

    /** The source time of strip [strip] (0 = top) on sheet [sheet] (0 = the first file). */
    fun atMs(startMs: Long, sheet: Int, strip: Int): Long = startMs + ((sheet.toLong() * rows + strip) * 1000.0 / fps).roundToLong()

    /** Sheets for [durationMs] (at most: ffmpeg may stop one frame early). */
    fun sheets(durationMs: Long): Int = ceil(ceil(durationMs * fps / 1000.0) / rows).toInt()

    private fun num(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()
}
