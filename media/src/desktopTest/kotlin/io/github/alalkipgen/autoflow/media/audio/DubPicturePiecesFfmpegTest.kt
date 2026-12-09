package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.media.render.BurnLength
import io.github.alalkipgen.autoflow.media.render.BurnLook
import io.github.alalkipgen.autoflow.media.render.BurnSize
import io.github.alalkipgen.autoflow.media.render.DubPicture
import io.github.alalkipgen.autoflow.media.render.FontInfo
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import io.github.alalkipgen.autoflow.media.render.SubtitleBurn
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A burned picture made in pieces with real ffmpeg (30 s, cut every 10 s) and joined: every frame is at its source
 * time — constant and variable frame rate — and the subtitles show where the video's times put them, across a cut too.
 */
class DubPicturePiecesFfmpegTest {
    @Test fun piecesJoinWithEveryFrameAndSubtitleInPlace() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("DubPicturePiecesFfmpegTest") ?: return
        val font = RealFfmpeg.anyFont() ?: error("no TrueType font for the burned text")
        val dir = RealFfmpeg.tempDir("dub-pieces")
        try {
            File(dir, "source").mkdirs(); File(dir, "fonts").mkdirs(); File(dir, "exports/dub-parts").mkdirs()
            font.copyTo(File(dir, "fonts/${font.name}"))
            val info = FontInfo.parse(font.readBytes())!!
            // a line across the cut at 10 s, and one in the third piece
            File(dir, "a.ass").writeText(SubtitleBurn.ass(listOf(SrtCue(8_500, 11_500, "One"), SrtCue(21_000, 22_500, "Two")), 320, 180,
                info.family, BurnLook.BOXED, BurnSize.LARGE, BurnLength.LONG, info.assScale))
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "sine=f=440:r=48000:d=30",
                "-c:a", "aac", "-b:a", "64k", "audio.m4a"), dir)
            val picture = DubPicture(ass = "a.ass", fontsDir = "fonts")
            // 25 fps, and the same with every fourth frame 13 ms late (a 1/90000 clock)
            val sources = mapOf("cfr" to emptyList(), "vfr" to listOf("-vf", "settb=1/90000,setpts='N*3600+eq(mod(N,4),1)*1170'",
                "-fps_mode", "passthrough", "-enc_time_base", "1/90000"))
            for ((name, extra) in sources) {
                val src = "source/$name.mp4"
                RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=25:d=30") + extra +
                    listOf("-c:v", "libx264", "-preset", "ultrafast", "-g", "50", "-pix_fmt", "yuv420p", src), dir)
                val plan = assertNotNull(DubMixer.picturePlan(src, 30_000, picture, "ultrafast", segmentMs = 10_000))
                assertEquals(3, plan.pieces.size)
                for (p in plan.pieces) RealFfmpeg.ok(listOf(ffmpeg) + p.args.map { if (it == MediaTaskJob.PART) p.output else it }, dir)
                File(dir, plan.list).writeText(plan.listText)
                val joined = File(dir, "$name-joined.mp4")
                RealFfmpeg.ok(listOf(ffmpeg) + DubMixer.joinArgs(plan.list, "audio.m4a", 30_000).map { if (it == MediaTaskJob.PART) joined.path else it }, dir)
                assertTrue(abs(RealFfmpeg.durationMs(ffprobe, joined) - 30_000) <= 50, "$name: the video's length")

                val want = times(ffprobe, File(dir, src))
                val got = times(ffprobe, joined)
                assertEquals(want.size, got.size, "$name: every frame once")
                assertTrue(want.zip(got).all { (a, b) -> abs(a - b) <= 0.001 }, "$name: each frame at its own time")

                // the subtitles against the source picture: there in the lines (the cut at 10 s, the third piece), not outside
                fun drawn(ms: Long): Double = RealFfmpeg.diff(RealFfmpeg.frame(ffmpeg, joined, ms, dir), RealFfmpeg.frame(ffmpeg, File(dir, src), ms, dir), 0, 90, 320, 180)
                val shown = listOf(9_000L, 10_000L, 11_000L, 21_500L).associateWith(::drawn)
                val hidden = listOf(8_000L, 12_000L, 20_500L, 23_000L).associateWith(::drawn)
                assertTrue(shown.values.min() > 3 * hidden.values.max(), "$name: subtitles $shown, none $hidden")
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Each frame's time (s) as ffprobe reads it. */
    private fun times(ffprobe: String, file: File): List<Double> =
        RealFfmpeg.run(listOf(ffprobe, "-v", "error", "-select_streams", "v:0", "-show_entries", "frame=pts_time", "-of", "csv=p=0", file.path))
            .second.lines().map { it.trim().trimEnd(',') }.filter { it.isNotEmpty() }.map { it.toDouble() }
}
