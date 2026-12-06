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
import io.github.alalkipgen.autoflow.core.text.CaptionWidth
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

    @Test fun theDefaultFollowsTheFrameAndIsNeverWritten() {
        assertEquals(BurnFit(2, BurnLength.LONG), RecapRender.captionFit(recap, output), "9:16: two Long lines")
        assertEquals(BurnFit(2, BurnLength.LONG), RecapRender.captionFit(recap, RenderPresets.preview(Ratio.R1_1)), "1:1: two Long lines")
        assertEquals(BurnFit(1, BurnLength.SHORT), RecapRender.captionFit(recap, RenderPresets.preview(Ratio.R16_9)), "16:9: one Short line")
        // A line count saved before the length could be chosen kept the Long length.
        assertEquals(BurnFit(1, BurnLength.LONG), RecapRender.captionFit(recap.copy(captionLines = 1), RenderPresets.preview(Ratio.R16_9)))
        val maxEm = RecapRender.lineEm(recap, output)
        assertEquals(CaptionChunks.chunks(text, maxEm, 2), cues(recap).map { it.text })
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

    @Test fun shortIsAShareOfTheSafeWidth() {
        val long = recap.copy(captionLength = "LONG")
        val short = recap.copy(captionLength = "SHORT")
        val px = RecapRender.captionSizePx(output, recap.captionStyle).toDouble()
        val edge = AssWriter.OUTLINE_EM * px
        // Long = the whole safe width, less the outline on both sides.
        val safe = SafeArea.textWidthPx(output.width, output.height).toDouble()
        assertEquals((safe - 2 * edge) / px, RecapRender.lineEm(long, output), 1e-4)
        assertEquals((safe * 0.65 - 2 * edge) / px, RecapRender.lineEm(short, output), 1e-4)
        // The share comes from config/tools.json subtitles, not from code.
        assertEquals((safe * 0.5 - 2 * edge) / px,
            RecapRender.lineEm(short, output, ToolsConfig.Subtitles(shortLineShare = 0.5)), 1e-4)
        val srt = cues(short)
        assertTrue(srt.size > cues(long).size, "shorter lines need more chunks")
        val maxEm = RecapRender.lineEm(short, output)
        assertTrue(srt.all { c -> c.text.split('\n').let { it.size <= 2 && it.all { l -> CaptionWidth.em(l) <= maxEm } } }, srt.toString())
        val half = Srt.parse(job(short, ToolsConfig.Subtitles(shortLineShare = 0.5)).srt!!)
        assertTrue(half.size > srt.size, "the config's share is used")
    }

    /** The same lines at every size: the 540p preview and the 720p / 1080p exports measure in shares of the frame. */
    @Test fun previewAndExportBreakTheSameLines() {
        for (ratio in listOf(Ratio.R9_16, Ratio.R16_9, Ratio.R1_1)) {
            val sizes = listOf(RenderPresets.preview(ratio), RenderPresets.exportAt(ratio, 720), RenderPresets.exportAt(ratio, 1080))
            val texts = sizes.map { o -> RecapRender.captions(recap, story, files, o).map { it.text } }
            assertEquals(1, texts.distinct().size, "$ratio: $texts")
        }
    }

    /** A large custom size makes the lines shorter, so they stay inside the safe area. */
    @Test fun aLargeCustomSizeKeepsTheLinesInsideTheSafeArea() {
        for (factor in listOf(1.0f, 1.4f, 2.0f, 3.0f)) {
            val big = recap.copy(captionStyle = CaptionStyle(customSizeFactor = factor))
            val px = RecapRender.captionSizePx(output, big.captionStyle)
            val edge = AssWriter.edgePx(px, false, 0)
            RecapRender.captions(big, story, files, output).flatMap { it.text.split('\n') }.forEach { l ->
                assertTrue(CaptionWidth.em(l) * px + 2 * edge <= SafeArea.textWidthPx(output.width, output.height) + 0.5, "$factor: $l")
            }
        }
    }
}
