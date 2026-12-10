package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.dubbing.DubExport
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Real ffmpeg: a voice offset moves that line's voice in the mix; the other lines stay at their time. */
class DubVoiceOffsetFfmpegTest {
    @Test fun aVoiceOffsetMovesTheVoiceInTheMix() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("DubVoiceOffsetFfmpegTest") ?: return
        val dir = Files.createTempDirectory("dub-offset").toFile()
        try {
            File(dir, "artifacts").mkdirs()
            RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-y", "-nostdin", "-f", "lavfi", "-i", "sine=f=440:d=0.8:sample_rate=24000",
                "-c:a", "pcm_s16le", "artifacts/t.wav"), dir)
            val lex = Lexicon.EMPTY
            val lock = VoiceLock("gemini", "tts-a", "Kore", "my")
            val doc = SubtitleDoc(source = "srt", nextId = 3, cues = listOf(
                SubtitleCue("c1", 1_000, 2_000, "One.", textMy = "တစ်။"),
                SubtitleCue("c2", 3_000, 4_000, "Two.", textMy = "နှစ်။"),
            ))
            val takes = doc.cues.associate { c -> c.id to DubTake(ArtifactId("au_${c.id.padStart(16, '0')}"), DubRules.takeKey(c, lex, lock, null), 800, 0) }
            val tool = DubRules.withVoiceOffset(DubbingTool(lock = lock, takes = takes), "c2", 750)
            val cues = DubExport.voiced(tool, doc, 6_000, 100, 1.0, lex).map { DubCue("artifacts/t.wav", it.atMs, it.leadMs, it.slotMs, it.speed) }
            assertEquals(listOf(1_000L, 3_750L), cues.map { it.atMs })
            RealFfmpeg.ok(listOf(ffmpeg) + DubMixer.stemArgs(cues, 6_000).map { if (it == MediaTaskJob.PART) "mix.wav" else it }, dir)
            val s = RealFfmpeg.samples(ffmpeg, File(dir, "mix.wav"), dir)
            val loud = RealFfmpeg.rms(s, 1_100, 1_700)
            assertTrue(loud > 0.05, "c1 sounds at its time: $loud")
            assertTrue(RealFfmpeg.rms(s, 3_050, 3_700) < loud / 100, "c2's time is silent: its voice moved")
            assertTrue(RealFfmpeg.rms(s, 3_800, 4_500) > loud / 2, "c2 sounds from 3.75 s")
        } finally {
            dir.deleteRecursively()
        }
    }
}
