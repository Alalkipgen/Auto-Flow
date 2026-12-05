package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.recap.BlockTake
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.RecapBlock
import io.github.alalkipgen.autoflow.core.recap.RecapClip
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapStory
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.SpokenText
import io.github.alalkipgen.autoflow.core.recap.Srt
import io.github.alalkipgen.autoflow.core.recap.TakeSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Recap caption fit: Lines (1 / 2) and Length (Short / Long) of Movie Recap's captions, in the burn and the `.srt`. */
class RecapCaptionFitTest {
    private val text = "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen " +
        "seventeen eighteen nineteen twenty twenty-one twenty-two twenty-three twenty-four"
    private val block = RecapBlock("b_a", listOf(RecapClip(0, 9_000)), text)
    private val story = RecapStory(source = RecapStory.SOURCE_MANUAL, blocks = listOf(block))
    private val recap = RecapV2(
        rightsConfirmed = true,
        movie = RecapMovie("source/movie.mp4", 9, 10_000, 1920, 1080),
        story = ArtifactId("rs_aaaaaaaaaaaa"),
        storyApproved = true,
        takes = listOf(BlockTake(block.id, ArtifactId("va_aaaaaaaaaaaa"), TakeSource.TTS, durationMs = 8_000, spokenHash = SpokenText.hash(block))),
    )
    private val files = { t: BlockTake -> "artifacts/${t.audio.value}.wav" }
    private val output = RecapRender.outputFor(recap, Ratio.R9_16, Quality.PREVIEW)

    private fun job(r: RecapV2, subtitles: ToolsConfig.Subtitles = ToolsConfig.Subtitles()) =
        RecapRender.job(r, story, Ratio.R9_16, "/p", Quality.PREVIEW, files, "Padauk", ".cache/fonts", "exports/x", "x", subtitles = subtitles)
    private fun cues(r: RecapV2) = Srt.parse(job(r).srt!!)

    @Test fun theDefaultIsTwoLinesAndLongSoOldProjectsRenderTheSame() {
        assertEquals(BurnFit(2, BurnLength.LONG), RecapRender.captionFit(recap))
        val long = RecapRender.lineChars(output, recap.captionStyle)
        assertEquals(long, RecapRender.lineChars(output, recap.captionStyle, BurnLength.LONG))
        // The chunks the render made before the fit existed: two lines of the long length.
        val before = CaptionChunks.chunks(text, long, 2)
        assertEquals(before, cues(recap).map { it.text })
        assertEquals(cues(recap), cues(recap.copy(captionLines = 2, captionLength = "LONG")))
        // Never written while default: older project files keep their bytes.
        val json = CoreJson.encodeToString(RecapV2.serializer(), recap)
        assertFalse("captionLines" in json || "captionLength" in json, json)
        val chosen = recap.copy(captionLines = 1, captionLength = "SHORT")
        assertEquals(chosen, CoreJson.decodeFromString(RecapV2.serializer(), CoreJson.encodeToString(RecapV2.serializer(), chosen)))
    }

    @Test fun oneLineShowsOneLineAtATimeInTheBurnAndTheSrt() {
        val one = recap.copy(captionLines = 1)
        val job = job(one)
        val srt = Srt.parse(job.srt!!)
        assertTrue(srt.size > cues(recap).size, "one line needs more chunks")
        assertTrue(srt.none { '\n' in it.text }, srt.toString())
        assertEquals(srt.map { Triple(it.startMs, it.endMs, it.text) }, job.graph.overlays.map { Triple(it.startMs, it.endMs, it.text) })
        // The chunks still share the take: 0.2 s lead … the take's end.
        assertEquals(200L, srt.first().startMs); assertEquals(8_200L, srt.last().endMs)
    }

    @Test fun shortIsShorterBySubtitlesRatio() {
        val style = CaptionStyle()
        val long = RecapRender.lineChars(output, style)
        assertEquals(kotlin.math.round(long * 30.0 / 42).toInt(), RecapRender.lineChars(output, style, BurnLength.SHORT))
        // The ratio comes from `config/tools.json` subtitles, not from code.
        assertEquals(kotlin.math.round(long * 0.5).toInt(),
            RecapRender.lineChars(output, style, BurnLength.SHORT, ToolsConfig.Subtitles(maxCharsPerLine = 40, shortCharsPerLine = 20)))
        val short = recap.copy(captionLength = "SHORT")
        val chars = RecapRender.lineChars(output, style, BurnLength.SHORT)
        val srt = cues(short)
        assertTrue(srt.size > cues(recap).size, "shorter lines need more chunks")
        assertTrue(srt.all { c -> c.text.split('\n').let { it.size <= 2 && it.all { l -> l.length <= chars } } }, srt.toString())
        val half = Srt.parse(job(short, ToolsConfig.Subtitles(maxCharsPerLine = 40, shortCharsPerLine = 20)).srt!!)
        assertTrue(half.size > srt.size, "the config's ratio is used")
    }
}
