package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.model.Shot
import kotlinx.coroutines.runBlocking
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.fail
import kotlin.time.Instant

/**
 * Lyric fit with a real ffmpeg: a Music Video shot whose lyrics have four long lines is rendered as the Export render does
 * ([ProjectRender.job]); the frame shows as many text rows at the bottom as the chosen fit (1 or 2), never four.
 */
class ProjectLyricFitFfmpegTest {
    private val lyrics = "the rain keeps falling on the empty street tonight\nand I keep walking where you used to wait for me\n" +
        "every window holds a light that is not mine\nso I sing it to the night"

    /** Bands of rows with bright (text) pixels in the lower [share] of the frame. */
    private fun textRows(img: BufferedImage, share: Double = 0.3): Int {
        var bands = 0
        var inBand = false
        for (y in (img.height * (1 - share)).toInt() until img.height) {
            var bright = 0
            for (x in 0 until img.width) {
                val p = img.getRGB(x, y)
                if (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF) > 600) bright++
            }
            val text = bright >= 2
            if (text && !inBand) bands++
            inBand = text
        }
        return bands
    }

    @Test
    fun renderedLyricsShowAtMostTheChosenLines() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("ProjectLyricFitFfmpegTest") ?: return
        val font = RealFfmpeg.anyFont() ?: fail("the lyric fit gate requires a real font")
        val dir = RealFfmpeg.tempDir("mv-lyric-fit")
        try {
            File(dir, "fonts").mkdirs()
            font.copyTo(File(dir, "fonts/${font.name}"))
            val family = FontInfo.parse(font.readBytes())!!.family
            val project = Project(
                id = "p1", name = "Rain", mode = Mode.MUSIC_VIDEO,
                createdAt = Instant.parse("2026-11-11T08:00:00Z"), updatedAt = Instant.parse("2026-11-11T08:00:00Z"),
                settings = ProjectSettings(ratio = Ratio.R9_16, durationMs = 4_000),
                shots = listOf(Shot(1, 0, 4_000, lyricsMy = lyrics)),
            )
            val runner = RealFfmpeg.runner(ffmpeg, ffprobe)
            listOf(1, 2).forEach { lines ->
                val job = ProjectRender.job(project, dir.path, Quality.PREVIEW, null, { null }, family, "fonts",
                    outputName = "exports/fit$lines", title = "fit $lines", fit = BurnFit(lines, BurnLength.SHORT))
                val png = ".cache/fit$lines.png"
                val first = job.graph.overlays.first()
                assertIs<RenderState.Done>(runBlocking { runner.frame(job, (first.startMs + first.endMs) / 2, png) })
                assertEquals(lines, textRows(ImageIO.read(File(dir, png))), "text rows at the bottom with $lines line(s)")
            }
        } finally { dir.deleteRecursively() }
    }
}
