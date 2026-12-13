package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.recap.BlockTake
import io.github.alalkipgen.autoflow.core.recap.RecapBlock
import io.github.alalkipgen.autoflow.core.recap.RecapCaptions
import io.github.alalkipgen.autoflow.core.recap.RecapClip
import io.github.alalkipgen.autoflow.core.recap.RecapMovie
import io.github.alalkipgen.autoflow.core.recap.RecapStory
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.SpokenText
import io.github.alalkipgen.autoflow.core.recap.Srt
import io.github.alalkipgen.autoflow.core.recap.TakeSource
import io.github.alalkipgen.autoflow.media.render.RenderCompiler.ClipMedia
import io.github.alalkipgen.autoflow.media.render.RenderCompiler.Compiled
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Film moments in the render: the block's clips play the film's own sound (no take, no caption), each clip gets its
 * own gain, a film clip fades at its edges, the music goes down under it, and a story without film moments compiles
 * to the same audio graph as before.
 */
class FilmMomentRenderTest {
    private val a = RecapBlock("b_a", listOf(RecapClip(0, 2_000)), "ကောင်လေး")
    private val b = RecapBlock("b_b", listOf(RecapClip(3_000, 5_000)), "သူငယ်ချင်း")
    private val story = RecapStory(source = RecapStory.SOURCE_MANUAL, blocks = listOf(a, b))
    private val recap = RecapV2(rightsConfirmed = true, movie = RecapMovie("source/movie.mp4", 9, 10_000, 1920, 1080),
        story = ArtifactId("rs_aaaaaaaaaaaa"), storyApproved = true, captions = RecapCaptions(burn = true))
    private fun take(block: RecapBlock, audio: String, ms: Long) =
        BlockTake(block.id, ArtifactId(audio), TakeSource.TTS, durationMs = ms, spokenHash = SpokenText.hash(block))
    private val files = { t: BlockTake -> "artifacts/${t.audio.value}.wav" }
    private val voiced = recap.copy(takes = listOf(take(a, "va_aaaaaaaaaaaa", 1_200), take(b, "va_bbbbbbbbbbbb", 1_500)))
    private val withFilm = story.copy(blocks = listOf(a, b.copy(film = true)))

    private val env = RenderCompiler.Env(resolve = { null }, songPath = null, assPath = "exports/x.ass", fontsDir = "fonts",
        outputPath = "exports/x.mp4", resolveSource = { ClipMedia("/p/$it", hasAudio = true) }, voicePath = { "/p/$it" })
    private fun chains(g: RenderGraph): List<String> {
        val args = assertIs<Compiled.Ok>(RenderCompiler.compile(g, env)).args
        return args[args.indexOf("-filter_complex") + 1].split(';')
    }

    @Test fun aFilmMomentIsNeitherVoicedNorCaptionedAndItsClipsAreMarked() {
        val g = RecapRender.graph(voiced, withFilm, Ratio.R16_9, Quality.PREVIEW, files, null)
        assertEquals(listOf(false, true), g.clips.map { it.film })
        assertEquals(listOf("artifacts/va_aaaaaaaaaaaa.wav"), g.voice!!.cues.map { it.file }, "block b's take is kept but not played")
        val job = RecapRender.job(voiced, withFilm, Ratio.R16_9, "/p", Quality.PREVIEW, files, "Padauk", ".cache/fonts", "exports/x", "x")
        assertEquals(listOf("ကောင်လေး"), Srt.parse(job.srt!!).map { it.text })
        assertEquals(listOf("ကောင်လေး"), job.graph.overlays.map { it.text })
        // The preview's timeline is the same layout: the same clips, marked the same, and no voice for block b.
        val t = RecapRender.timeline(voiced, withFilm, files, g.output)
        assertEquals(listOf(false, true), t.clips.map { it.film })
        assertEquals(g.clips.map { it.durationMs }, t.clips.map { it.outputToMs - it.outputFromMs })
        assertEquals(listOf("artifacts/va_aaaaaaaaaaaa.wav"), t.voice.map { it.file })
        assertEquals(listOf("ကောင်လေး"), t.captions.map { it.text })
        // Without the flag nothing is marked and both takes play.
        val plain = RecapRender.graph(voiced, story, Ratio.R16_9, Quality.PREVIEW, files, null)
        assertFalse(plain.hasFilm)
        assertEquals(2, plain.voice!!.cues.size)
    }

    @Test fun withoutFilmMomentsTheAudioGraphIsTheSameAsBefore() {
        val g = RecapRender.graph(voiced, story, Ratio.R16_9, Quality.PREVIEW, files, null)
        val c = chains(g)
        assertTrue(c.any { it.startsWith("[aseq]volume=${g.voice!!.clipsVolume}[base]") }, c.toString())
        assertFalse(c.any { "afade=t=in:st=0:d=0.150" in it || "eval=frame" in it || "anull[base]" in it }, c.toString())
        // Each clip's sound chain ends as before: no gain of its own.
        assertTrue(c.single { it.endsWith("[a0]") }.endsWith("asetpts=PTS-STARTPTS[a0]"), c.toString())
        assertTrue(c.single { it.endsWith("[a1]") }.endsWith("asetpts=PTS-STARTPTS[a1]"), c.toString())
    }

    @Test fun eachClipGetsItsOwnGainAndAFilmClipFadesAndPlaysTheMovieTrack() {
        val bed = "exports/voice-removal/k-music.m4a"
        val g = RenderGraph(
            clips = listOf(Clip(null, trimInMs = 0, trimOutMs = 2_000, source = "source/movie.mp4"),
                Clip(null, trimInMs = 3_000, trimOutMs = 5_000, source = "source/movie.mp4", film = true)),
            output = RenderPresets.preview(Ratio.R16_9),
            voice = VoiceTrack(listOf(VoiceCue("artifacts/va.wav", 200)), clipsVolume = 0.2, clipsSound = bed, music = MusicBed("audio/m.wav", 0.5)),
        )
        val c = chains(g)
        assertTrue(c.any { it.startsWith("[aseq]anull[base]") }, c.toString())
        val narrated = c.single { it.endsWith("[a0]") }
        assertTrue(narrated.endsWith("asetpts=PTS-STARTPTS,volume=0.2[a0]"), narrated)
        val film = c.single { it.endsWith("[a1]") }
        assertTrue(film.endsWith("asetpts=PTS-STARTPTS,volume=1.0,afade=t=in:st=0:d=0.150,afade=t=out:st=1.850:d=0.150[a1]"), film)
        // The narrated clip reads the music & effects file; the film moment the movie's own track (voices included).
        val args = assertIs<Compiled.Ok>(RenderCompiler.compile(g, env)).args
        val inputs = args.indices.filter { args[it] == "-i" }.map { args[it + 1] }
        assertEquals(1, inputs.count { it == "/p/$bed" }, inputs.toString())
        assertFalse(narrated.startsWith("[0:a]"), narrated)
        assertTrue(film.startsWith("[${inputs.lastIndexOf("/p/source/movie.mp4")}:a]"), film)
        // The music goes down over the film clip (2–4 s), ramping 150 ms outside it.
        val music = c.single { it.endsWith("[bgm]") }
        // Down to 0.35 of its volume (1 − 0.65) from 2 s to 4 s, ramping from 1.85 s and back by 4.15 s.
        assertTrue(music.endsWith(",volume='1-0.65*min(1,clip(min((t-1.850)/0.150,(4.150-t)/0.150),0,1))':eval=frame[bgm]"), music)
    }

    @Test fun theFilmsSoundIsUsedEvenWithTheMovieVolumeAtZero() {
        val g = RenderGraph(
            clips = listOf(Clip(null, trimOutMs = 2_000, source = "source/movie.mp4"),
                Clip(null, trimInMs = 3_000, trimOutMs = 5_000, source = "source/movie.mp4", film = true)),
            output = RenderPresets.preview(Ratio.R16_9),
            voice = VoiceTrack(listOf(VoiceCue("artifacts/va.wav", 200)), clipsVolume = 0.0),
        )
        val c = chains(g)
        assertTrue(c.single { it.endsWith("[a0]") }.endsWith("volume=0.0[a0]"), c.toString())
        assertTrue(c.single { it.endsWith("[a1]") }.contains("volume=1.0,afade"), c.toString())
        // No film moment and the movie at zero: no clip sound at all, as before.
        val none = chains(g.copy(clips = g.clips.map { it.copy(film = false) }))
        assertFalse(none.any { it.endsWith("[a0]") || it.endsWith("[a1]") }, none.toString())
    }

    @Test fun theFlagIsNeverWrittenWhileFalse() {
        val json = io.github.alalkipgen.autoflow.core.model.CoreJson
        assertFalse("film" in json.encodeToString(Clip.serializer(), Clip(null, trimOutMs = 1_000, source = "source/movie.mp4")))
        assertTrue("film" in json.encodeToString(Clip.serializer(), Clip(null, trimOutMs = 1_000, source = "source/movie.mp4", film = true)))
    }
}
