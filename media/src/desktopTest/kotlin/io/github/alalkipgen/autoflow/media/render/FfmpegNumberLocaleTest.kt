package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.media.render.RenderCompiler.ClipMedia
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Smart Fit SPEED (`atempo`) and SLOW_VIDEO (`setpts`) numbers on a system set to Burmese, German or Arabic:
 * ffmpeg reads only ASCII digits with a dot, so the filters must not follow the system language.
 */
class FfmpegNumberLocaleTest {
    private val tags = listOf("my-MM", "de-DE", "fr-FR", "ar-EG")
    private val movie = ArtifactId("vd_aaaaaaaaaaaa")

    private fun <T> under(tag: String, block: () -> T): T {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(tag))
        try { return block() } finally { Locale.setDefault(before) }
    }

    private fun slowGraph() = RenderGraph(
        clips = listOf(Clip(movie, trimOutMs = 1_000, slowFactor = 0.5f)),
        output = RenderPresets.export(Ratio.R16_9),
    )

    private fun env(dir: String) = RenderCompiler.Env(
        resolve = { if (it == movie) ClipMedia("$dir/movie.mp4", hasAudio = false) else null },
        songPath = null,
        assPath = "$dir/out.ass",
        fontsDir = "$dir/fonts",
        outputPath = "$dir/out.mp4",
    )

    private fun filters(c: RenderCompiler.Compiled.Ok) = c.args[c.args.indexOf("-filter_complex") + 1]

    @Test fun atempoUsesAsciiDigitsAndADot() {
        for (tag in tags) under(tag) {
            assertEquals("atempo=1.5000", Atempo.chain(1.5f), tag)
            assertEquals("atempo=2.0000,atempo=1.2500", Atempo.chain(2.5f), tag)
        }
    }

    @Test fun slowMotionSetptsUsesAsciiDigitsAndADot() {
        val english = under("en-US") { filters(assertIs<RenderCompiler.Compiled.Ok>(RenderCompiler.compile(slowGraph(), env("p")))) }
        assertTrue("setpts=2.0000*PTS," in english, english)
        for (tag in tags) under(tag) {
            val compiled = assertIs<RenderCompiler.Compiled.Ok>(RenderCompiler.compile(slowGraph(), env("p")))
            assertEquals(english, filters(compiled), "$tag gives the same filtergraph as en-US")
        }
    }

    /** Real ffmpeg under Burmese: the sped-up voice and the slowed clip both render. */
    @Test fun aBurmeseSystemRendersSpeedAndSlowMotion() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("FfmpegNumberLocaleTest") ?: return
        val dir = RealFfmpeg.tempDir("ffmpeg-number-locale")
        try {
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "sine=f=440:sample_rate=48000:d=3", "voice.wav"), dir)
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "color=c=gray:s=320x180:r=25:d=2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "movie.mp4"), dir)
            under("my-MM") {
                RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-i", "voice.wav", "-af", Atempo.chain(1.5f), "fast.wav"), dir)
                val compiled = assertIs<RenderCompiler.Compiled.Ok>(RenderCompiler.compile(slowGraph(), env(dir.path)))
                RealFfmpeg.ok(listOf(ffmpeg) + compiled.args, dir)
            }
            val fast = RealFfmpeg.durationMs(ffprobe, File(dir, "fast.wav"))
            assertTrue(fast in 1_900L..2_100L, "3 s at 1.5× lasts about 2 s, got $fast ms")
            assertTrue(RealFfmpeg.durationMs(ffprobe, File(dir, "out.mp4")) in 900L..1_100L, "the slowed clip rendered")
        } finally { dir.deleteRecursively() }
    }
}
