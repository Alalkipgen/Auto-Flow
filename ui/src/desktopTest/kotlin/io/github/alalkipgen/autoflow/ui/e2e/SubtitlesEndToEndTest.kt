package io.github.alalkipgen.autoflow.ui.e2e

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleOps
import io.github.alalkipgen.autoflow.core.subtitles.TextChoice
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.ui.export.RecapFrames
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.media.InProcessRenderQueue
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleBurnModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleEditorModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleExportModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateJob
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesModel
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * S-2b (PLAN Track S, Phase 15 F6): one automated end-to-end run of Subtitles — a fake text AI, a real ffmpeg for
 * everything else (desktop; the Android run is `SubtitlesAndroidGraphTest`). Home → Subtitles → pick a film that
 * carries an English text track (copied in, read with ffprobe) → Source: use the track (real extraction + the strict
 * import) → Translate to Burmese (one job, fake Gemini) → edit one line in the editor and save (a new version) →
 * Export the Burmese `.srt` and **Video with subtitles** (the burn task on the desktop render queue) → the file is
 * read back: H.264 + AAC at the film's size and length, and the picture changes under the line only while it is shown.
 */
class SubtitlesEndToEndTest {
    /** Gemini as Translate sees it: every line back as "MY:" + its English, and how many lines it was sent. */
    private class Gemini : TextProvider {
        val sent = mutableListOf<String>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            val input = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject
            val lines = input["lines"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject["text"]!!.jsonPrimitive.content }
            sent += lines.map { it.second }
            return AiResult.Ok(buildJsonObject { putJsonArray("lines") { lines.forEach { (id, t) -> addJsonObject { put("id", id); put("textMy", "MY:$t") } } } }, Usage("e2e"))
        }
    }

    @Test fun subtitlesFromTheFilmsTrackToTheBurnedInVideo() = runBlocking {
        if (!RealMedia.available("SubtitlesEndToEndTest")) return@runBlocking
        val root = Files.createTempDirectory("af-subtitles-e2e").toFile()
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
            val config = ToolsConfig()

            // The film: 12 s with sound and an English mov_text track of three lines.
            val srt = File(root, "en.srt").apply { writeText("1\n00:00:01,000 --> 00:00:03,000\nWe have to leave tonight.\n\n" +
                "2\n00:00:04,500 --> 00:00:06,500\nBefore the rain starts.\n\n3\n00:00:08,000 --> 00:00:10,000\nTrust me.\n") }
            val film = RealMedia.film(File(root, "Rain film.mp4"), 12, "-i", srt.path, "-map", "0:v", "-map", "1:a", "-map", "2:s",
                "-c:s", "mov_text", "-metadata:s:s:0", "language=eng")

            // Home → Subtitles → pick the film: a new Subtitles project with the film copied into source/ and probed.
            val model = SubtitlesModel(session, fs, dashboard, picker, scope, probe = SubtitlesModel.probeWith(media),
                extract = SubtitlesModel.extractWith(media))
            picker.files = listOf(film.path)
            var opened = 0
            model.start { opened++ }!!.join()
            assertEquals(1, opened)
            val open = assertNotNull(session.open)
            assertEquals(Mode.SUBTITLES, open.project.mode)
            val dir = File(open.dir)
            val video = assertNotNull(open.project.subtitles?.video, model.state.value.notice.toString())
            assertEquals(640 to 360, video.width to video.height)
            assertTrue(abs(video.durationMs - 12_000) <= 100 && video.hasAudio, video.toString())
            assertTrue(File(dir, video.file).isFile && video.file.startsWith("source/"), video.file)

            // Source: the film's text track, extracted by ffmpeg and imported strictly → the first version.
            val track = assertNotNull(model.state.value.tracks?.singleOrNull { it.isText }, model.state.value.tracks.toString())
            assertEquals("eng", track.language)
            model.useTrack(track)!!.join()
            fun doc(): SubtitleDoc {
                val id = assertNotNull(session.open!!.project.subtitles?.current)
                return CoreJson.decodeFromString(SubtitleDoc.serializer(), (ArtifactStore(fs, dir.path).readBytes(id) as CoreResult.Ok).value.decodeToString())
            }
            val first = doc()
            assertEquals(listOf("We have to leave tonight.", "Before the rain starts.", "Trust me."), first.cues.map { it.text })
            assertEquals(listOf(1_000L, 4_500L, 8_000L), first.cues.map { it.startMs })
            assertTrue(first.cues.all { it.textMy == null })

            // Translate to Burmese: the confirm card counts three lines; Start sends them as one job.
            val gemini = Gemini()
            val translateJob = SubtitleTranslateJob(session, fs, SubtitleTranslator(gemini), config)
            val runner = DesktopAiJobRunner(AiJobStore(fs, File(root, "ai-jobs").path), scope, RecapJobProcessor({ null }, { null }, { translateJob }),
                pacer = { RpmPacer(6_000) })
            val translate = SubtitleTranslateModel(session, translateJob, runner, config, scope)
            assertNull(translate.ask())
            assertEquals(3, translate.state.value.confirm?.lines)
            assertTrue(gemini.sent.isEmpty(), "nothing is sent before Start")
            translate.start()!!.join()
            val translated = doc()
            assertEquals(first.cues.map { "MY:${it.text}" }, translated.cues.map { it.textMy }, translate.state.value.notice.toString())
            assertEquals(3, gemini.sent.size)

            // The editor: one line in real Burmese, saved as a new version.
            val editor = SubtitleEditorModel(session, fs, scope)
            editor.open()
            editor.edit { SubtitleOps.setTextMy(it, translated.cues[0].id, "ဒီည ထွက်သွားရမယ်။") }
            assertTrue(editor.save(), editor.state.value.notice.toString())
            val version = assertNotNull(session.open!!.project.subtitles?.current)
            val final = doc()
            assertEquals("ဒီည ထွက်သွားရမယ်။", final.cues[0].textMy)

            // Export: the Burmese .srt …
            val srtOut = File(assertNotNull(SubtitleExportModel(session, fs, null, scope).write(final, version, TextChoice.BURMESE)))
            assertTrue(srtOut.isFile && srtOut.parentFile.name == "exports", srtOut.path)
            val text = srtOut.readText()
            assertTrue("ဒီည ထွက်သွားရမယ်။" in text && "MY:Trust me." in text && "00:00:04,500 --> 00:00:06,500" in text, text)

            // … and Video with subtitles: the burn task on the desktop render queue with the real ffmpeg.
            val burner = SubtitleBurnModel(session, fs, MediaTasks(InProcessRenderQueue(fs, media, scope), scope), RecapFrames(session, settings, fs, media), media)
            burner.start(final, version, TextChoice.BURMESE)
            assertNotNull(burner.state.value.output, burner.state.value.notice.toString())
            withTimeout(300_000) { while (burner.run()?.state?.finished != true) delay(100) }
            val done = assertIs<RenderState.Done>(burner.run()!!.state, burner.run()!!.state.toString())
            val out = File(done.output)
            assertTrue(out.isFile && out.length() > 0 && out.parentFile.name == "exports", done.output)
            val streams = RealMedia.streams(out)
            assertTrue(streams.any { it == "h264,video,640,360" }, streams.toString())
            assertTrue(streams.any { it.startsWith("aac,audio") }, streams.toString())
            RealMedia.assertSeconds(12.0, out)
            // The line is burned in: under it the picture differs from the film while it is shown, and hardly otherwise.
            val src = File(dir, video.file)
            val shown = RealMedia.lowerDiff(RealMedia.grey(src, 2_000), RealMedia.grey(out, 2_000))
            val hidden = RealMedia.lowerDiff(RealMedia.grey(src, 7_200), RealMedia.grey(out, 7_200))
            assertTrue(shown > 1.0 && shown > hidden * 4, "difference under the line: shown $shown, hidden $hidden")
            assertEquals(emptyList(), File(dir, "exports").list()!!.filter { it.endsWith(".part") || ".part." in it })
            // S-3: the reference render and its AudioCheck report — the film's own sound kept under every line.
            ReferenceRender.check("subtitles", out, null, final.cues.map { ReferenceRender.Span("line ${it.id}", it.startMs, it.endMs) })
            println("SubtitlesEndToEndTest: ${out.name} ${out.length()} bytes, streams $streams, render ${done.wallMs} ms, diff $shown / $hidden")
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }
}
