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

    @Test fun theDefaultFollowsTheFrame() {
        // 9:16 and 1:1: two Long lines; 16:9: one Short line.
        assertEquals(BurnFit(2, BurnLength.LONG), RecapRender.captionFit(recap, output))
        assertEquals(BurnFit(2, BurnLength.LONG), RecapRender.captionFit(recap, RecapRender.outputFor(recap, Ratio.R1_1, Quality.PREVIEW)))
        assertEquals(BurnFit(1, BurnLength.SHORT), RecapRender.captionFit(recap, RecapRender.outputFor(recap, Ratio.R16_9, Quality.PREVIEW)))
        val chunks = RecapRender.captionChunks(text, recap, output, "Padauk")
        assertEquals(chunks, cues(recap).map { it.text })
        assertEquals(cues(recap), cues(recap.copy(captionLines = 2, captionLength = "LONG")))
        // Never written while automatic: older project files keep their bytes.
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

    @Test fun shortIsAboutTwoThirdsOfLongMeasured() {
        val long = RecapRender.captionLines(recap.copy(captionLength = "LONG"), output, "Padauk")
        val shortLines = RecapRender.captionLines(recap.copy(captionLength = "SHORT"), output, "Padauk")
        assertTrue(shortLines.maxPx < long.maxPx * 0.7 && shortLines.maxPx > long.maxPx * 0.6, "${shortLines.maxPx} vs ${long.maxPx}")
        val short = recap.copy(captionLength = "SHORT")
        val srt = cues(short)
        assertTrue(srt.size > cues(recap).size, "shorter lines need more chunks")
        assertTrue(srt.all { c -> c.text.split('\n').let { it.size <= 2 && it.all { l -> shortLines.fits(l) } } }, srt.toString())
    }

    /** A custom size factor (here 2.5) uses its own size for the fit: the lines never run past the safe area. */
    @Test fun aCustomSizeIsFittedAtItsRealSize() {
        val big = recap.copy(captionStyle = CaptionStyle(customSizeFactor = 2.5f))
        val g = job(big).graph
        g.overlays.forEach { o ->
            val b = CaptionLayout.block(o, g.output.width, g.output.height)
            assertTrue(b.width <= g.output.width * (1 - 2 * SafeArea.TALL.side) + 1, "${o.text}: ${b.width}")
        }
    }
}
