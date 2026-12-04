package io.github.alalkipgen.autoflow.ui.e2e

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.storyboard.StoryboardGenerator
import io.github.alalkipgen.autoflow.core.lyrics.LyricLine
import io.github.alalkipgen.autoflow.core.lyrics.LyricTimings
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.media.render.Quality
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.export.ExportModel
import io.github.alalkipgen.autoflow.ui.handoff.FlowHandoffModel
import io.github.alalkipgen.autoflow.ui.input.InputModel
import io.github.alalkipgen.autoflow.ui.media.InProcessRenderQueue
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardJobs
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardResult
import io.github.alalkipgen.autoflow.ui.storyboard.StoryboardService
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement

/**
 * S-2e (PLAN Track S, Phase 15 F6): an automated end-to-end run of Music Video — no AI at all ("✎ Write it myself"),
 * a real ffmpeg for everything else (desktop; the Android run is `MusicVideoAndroidGraphTest`). Home → Music Video → 16:9,
 * 4 s clips → Import song (an 8 s tone, its length read by ffprobe) → the Burmese lyrics and their tapped times →
 * ✎ Write it myself: two shots with their lines → Flow handoff: a clip imported and accepted per shot → Export (1080p) on
 * the desktop render queue → read back: H.264 1920 × 1080 + AAC, the song's length, the song heard and not clipped, each
 * shot's own picture, the lyrics drawn under it while they are sung.
 */
class MusicVideoEndToEndTest {
    private val lines = listOf("ရွှေရောင် နေဝင်ချိန်", "ပုဂံ မြေပေါ်မှာ")

    /** Mean absolute difference (0–255) of the upper [rows] fraction of two grey frames (the picture above the lyrics). */
    private fun upperDiff(a: ByteArray, b: ByteArray, w: Int = 160, h: Int = 90, rows: Double = 0.5): Double {
        val to = (rows * h).toInt() * w
        var sum = 0L
        for (i in 0 until to) sum += abs((a[i].toInt() and 0xff) - (b[i].toInt() and 0xff))
        return sum.toDouble() / to
    }

    @Test fun musicVideoFromTheSongAndTwoClipsToTheExport() = runBlocking {
        if (!RealMedia.available("MusicVideoEndToEndTest")) return@runBlocking
        val root = Files.createTempDirectory("af-mv-e2e").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fs = JvmFs()
            val store = ProjectStore(fs)
            val current = CurrentProject()
            val index = ProjectIndex(fs, File(root, "projects.json").path)
            val settings = SettingsStore(fs, File(root, "settings.json").path)
            settings.update { it.copy(fontPaths = listOf(RealMedia.burmeseFont(File(root, "fonts/noto.ttf")).path)) }
            val picker = FakePicker()
            val dashboard = DashboardModel(fs, store, index, settings, picker, current, projectsHome = File(root, "projects").path)
            val session = ProjectSession(fs, store, index, current)
            val media = MediaTools(settings, RealMedia.locator, RealMedia.tools)
            val noAi = object : TextProvider {
                override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> = error("no AI in Write it myself")
            }
            val jobs = StoryboardJobs(StoryboardService(session, StoryboardGenerator(noAi)), scope)
            val song = File(root, "Bagan song.wav").also {
                RealMedia.ff("-f", "lavfi", "-i", "aevalsrc=0.5*sin(2*PI*440*t):s=48000:d=8", "-c:a", "pcm_s16le", it.path)
            }
            // Two still clips a shot apart: SMPTE bars, then RGB test bars (each 6 s, longer than its 4 s shot).
            val clips = listOf("smptebars", "rgbtestsrc").mapIndexed { i, src ->
                File(root, "flow-${i + 1}.mp4").also {
                    RealMedia.ff("-f", "lavfi", "-i", "$src=s=640x360:r=25:d=6", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", it.path)
                }
            }

            // Home → Music Video → the Input page: 16:9, 4 s clips, the song (its length from ffprobe), the lyrics.
            assertTrue(dashboard.createMusicVideo(File(root, "projects").path, "Bagan Sunset"), dashboard.state.value.message.toString())
            assertEquals(Mode.MUSIC_VIDEO, session.open!!.project.mode)
            val input = InputModel(session, jobs, picker, media)
            input.setRatio(Ratio.R16_9)
            input.setClipMs(4_000)
            picker.files = listOf(song.path)
            input.importSong()
            assertEquals(8_000L, session.open!!.project.settings.durationMs, input.state.value.toString())
            input.setLyrics(lines.joinToString("\n"))
            assertTrue(input.save())
            // The lines' tapped times (what tap-to-sync saves).
            session.saveLyricTimings(LyricTimings(lines = listOf(LyricLine(lines[0], 500, 3_500), LyricLine(lines[1], 4_500, 7_500))))

            // ✎ Write it myself: two 4 s shots, each with its sung line; no AI request.
            val wrote = CompletableDeferred<Unit>()
            assertTrue(input.writeItMyself { wrote.complete(Unit) })
            withTimeout(10_000) { wrote.await() }
            val shots = session.open!!.project.shots
            assertEquals(listOf(0L to 4_000L, 4_000L to 4_000L), shots.map { it.startMs to it.durationMs })
            assertEquals(lines, shots.map { it.lyricsMy.trim() })

            // Flow handoff: import a clip for each shot and accept it.
            val handoff = FlowHandoffModel(session, { PlatformResult.Ok(Unit) }, { PlatformResult.Ok(Unit) }, picker, fs = fs, media = media)
            shots.forEachIndexed { i, s ->
                picker.files = listOf(clips[i].path)
                handoff.pickAndImportVideo(s.number) { File(it).readBytes() }
                handoff.acceptVideo(s.number)
            }
            assertTrue(session.open!!.project.shots.all { it.acceptedVideo != null }, session.open!!.project.shots.toString())

            // Export (1080p) on the desktop render queue.
            val export = ExportModel(session, settings, fs, InProcessRenderQueue(fs, media, scope), null, null, scope)
            export.refresh()
            assertTrue(export.state.value.canRender, export.state.value.toString())
            export.render(Quality.EXPORT)
            val run = assertNotNull(export.state.value.run, export.state.value.notice.toString())
            withTimeout(300_000) { while (export.state.value.run?.state?.finished != true) delay(100) }
            assertIs<RenderState.Done>(export.state.value.run!!.state, export.state.value.run!!.state.toString())

            val out = File(run.output)
            assertEquals("export.mp4", out.name)
            val streams = RealMedia.streams(out)
            assertTrue(streams.any { it == "h264,video,1920,1080" } && streams.any { it.startsWith("aac,audio") }, streams.toString())
            RealMedia.assertSeconds(8.0, out)
            val (peak, mean) = RealMedia.volume(out)
            assertTrue(peak in 0.2..0.99 && mean > -20, "the song (mono, −3 dB per side in stereo), not clipped: peak $peak, mean $mean dB")
            // Each shot shows its own clip; the line is drawn under the picture while it is sung.
            val shot1 = RealMedia.grey(out, 2_000); val shot2 = RealMedia.grey(out, 6_000)
            val bars = RealMedia.grey(clips[0], 2_000); val rgb = RealMedia.grey(clips[1], 2_000)
            assertTrue(upperDiff(shot1, bars) < upperDiff(shot1, rgb) && upperDiff(shot2, rgb) < upperDiff(shot2, bars),
                "shot 1 ${upperDiff(shot1, bars)} / ${upperDiff(shot1, rgb)}, shot 2 ${upperDiff(shot2, rgb)} / ${upperDiff(shot2, bars)}")
            // The clips are still pictures: inside a shot only the sung line changes the frame, and only under the picture.
            val before1 = RealMedia.grey(out, 200); val after2 = RealMedia.grey(out, 7_900)
            val lyric1 = RealMedia.lowerDiff(shot1, before1); val lyric2 = RealMedia.lowerDiff(shot2, after2)
            val still = maxOf(upperDiff(shot1, before1), upperDiff(shot2, after2))
            assertTrue(lyric1 > 1.0 && lyric2 > 1.0 && still < lyric1.coerceAtMost(lyric2) / 2,
                "the lines drawn while sung: $lyric1 / $lyric2, the picture above them $still")
            assertEquals(emptyList(), out.parentFile.list()!!.filter { ".part" in it })
            // S-3: the reference render and its AudioCheck report — the song under every shot, no clipping.
            ReferenceRender.check("music-video", out, null, shots.map { ReferenceRender.Span("shot ${it.number}", it.startMs, it.startMs + it.durationMs) })
            println("MusicVideoEndToEndTest: ${out.name} ${out.length()} bytes, streams $streams, peak $peak mean $mean dB, lyrics $lyric1 / $lyric2")
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }
}
