package io.github.alalkipgen.autoflow.ui.e2e

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.SceneSpan
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.Transcript as AiTranscript
import io.github.alalkipgen.autoflow.ai.TranscriptSegment
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.ai.usage.UsageCounter
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.QuickStage
import io.github.alalkipgen.autoflow.core.model.QuickTool
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.ui.dubbing.DubExportModel
import io.github.alalkipgen.autoflow.ui.dubbing.DubScriptModel
import io.github.alalkipgen.autoflow.ui.dubbing.DubSpeakJob
import io.github.alalkipgen.autoflow.ui.dubbing.DubVoiceModel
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
import io.github.alalkipgen.autoflow.ui.quick.QuickRunModel
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranscribeModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateJob
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesModel
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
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
 * S-2c (PLAN Track S, Phase 15 F6) and Quick Dub (F5 U-5): automated end-to-end runs of Dubbing — fakes for Gemini
 * (speech → text, translation, voices), a real ffmpeg for everything else (desktop; the Android run is
 * `DubbingAndroidGraphTest`). Home → Dubbing → pick a film (copied in, ffprobe) → Transcribe (the sound cut by ffmpeg,
 * fake Gemini) → Translate → Dub script → Approve → Voice (Speak every line, fake TTS, real WAV) → Export (the desktop
 * render queue) → the dubbed video read back: H.264 + AAC at the film's size and length, the voice louder than the
 * lowered original under every line. Quick Dub does the same from its one card with the one approval.
 */
class DubbingEndToEndTest {
    private val lock = VoiceLock("gemini", "tts-a", "Charon", "my")

    /** Gemini speech → text: a line every 4 s of each chunk it hears (times inside the chunk). */
    private class Speech : TranscribeProvider {
        var calls = 0
        override suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<AiTranscript> = error("not used")
        override suspend fun transcribeScenes(audio: ByteArray, mime: String, scenes: List<SceneSpan>, lang: String?): AiResult<List<List<TranscriptSegment>>> {
            calls++
            assertTrue(audio.isNotEmpty(), "ffmpeg cut the sound")
            return AiResult.Ok(scenes.map { s ->
                (1_000L until (s.endMs - s.startMs - 1_000) step 4_000).mapIndexed { i, t -> TranscriptSegment(t, t + 2_000, "Line ${i + 1}.") }
            }, Usage("e2e"))
        }
    }

    private class Gemini : TextProvider {
        var lines = 0
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            val input = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject
            val got = input["lines"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject["text"]!!.jsonPrimitive.content }
            lines += got.size
            return AiResult.Ok(buildJsonObject { putJsonArray("lines") { got.forEach { (id, t) -> addJsonObject { put("id", id); put("textMy", "စကား ${t.filter(Char::isDigit)}") } } } }, Usage("e2e"))
        }
    }

    private inner class App(val root: File, val scope: CoroutineScope) {
        val fs = JvmFs()
        val store = ProjectStore(fs)
        val current = CurrentProject()
        val index = ProjectIndex(fs, File(root, "projects.json").path)
        val settings = SettingsStore(fs, File(root, "settings.json").path)
        val picker = FakePicker()
        val dashboard = DashboardModel(fs, store, index, settings, picker, current, projectsHome = File(root, "projects").path)
        val session = ProjectSession(fs, store, index, current)
        val media = MediaTools(settings, RealMedia.locator, RealMedia.tools)
        val config = ToolsConfig()
        val speech = Speech()
        val gemini = Gemini()
        val tts = FakeTtsProvider()
        val transcriber = VideoTranscriber(session, fs, media, speech, config)
        val translateJob = SubtitleTranslateJob(session, fs, SubtitleTranslator(gemini), config)
        val speak = DubSpeakJob(session, fs, tts, config)
        val runner = DesktopAiJobRunner(AiJobStore(fs, File(root, "ai-jobs").path), scope,
            RecapJobProcessor({ null }, { transcriber }, { translateJob }, { null }, { speak }), pacer = { RpmPacer(6_000) })
        val subtitles = SubtitlesModel(session, fs, dashboard, picker, scope, probe = SubtitlesModel.probeWith(media), extract = SubtitlesModel.extractWith(media))
        val transcribe = SubtitleTranscribeModel(session, transcriber, runner, UsageCounter(fs, File(root, "usage.json").path), config, scope)
        val translate = SubtitleTranslateModel(session, translateJob, runner, config, scope)
        val script = DubScriptModel(session, fs, config)
        val voice = DubVoiceModel(session, speak, runner, scope, config, models = listOf("tts-a"))
        val export = DubExportModel(session, fs, MediaTasks(InProcessRenderQueue(fs, media, scope), scope), scope, RecapFrames(session, settings, fs, media), config)
        val film = RealMedia.film(File(root, "Rain film.mp4"), 12)

        fun dir() = File(session.open!!.dir)
        fun doc(): SubtitleDoc {
            val id = assertNotNull(session.open!!.project.subtitles?.current, "no lines yet")
            return CoreJson.decodeFromString(SubtitleDoc.serializer(), (ArtifactStore(fs, dir().path).readBytes(id) as CoreResult.Ok).value.decodeToString())
        }

        /** The dubbed video, read back with ffprobe: size, codecs, length, and the voice over the lowered film under each line. */
        fun checkDubbed(path: String?, doc: SubtitleDoc, label: String, flow: String) {
            val out = File(assertNotNull(path, "no dubbed video: ${export.state.value.notice} ${export.current()?.state}"))
            assertTrue(out.isFile && out.parentFile.name == "exports" && "-dub-" in out.name, out.path)
            val streams = RealMedia.streams(out)
            assertTrue(streams.any { it == "h264,video,640,360" } && streams.any { it.startsWith("aac,audio") }, streams.toString())
            RealMedia.assertSeconds(12.0, out)
            val gap = RealMedia.volume(out, 11_200, 11_900).second
            doc.cues.forEach { c ->
                val line = RealMedia.volume(out, c.startMs + 150, c.startMs + 450).second
                assertTrue(line > gap + 6, "$label line ${c.id}: voice $line dB, film alone $gap dB")
            }
            assertEquals(emptyList(), out.parentFile.list()!!.filter { ".part" in it })
            // S-3: the reference render and its AudioCheck report — every dub line heard, no clipping.
            ReferenceRender.check(flow, out, null, doc.cues.map { ReferenceRender.Span("dub line ${it.id}", it.startMs, it.endMs) })
            println("$label: ${out.name} ${out.length()} bytes, streams $streams, film alone ${gap} dB")
        }
    }

    private fun <T> app(name: String, body: suspend App.() -> T) = runBlocking {
        if (!RealMedia.available(name)) return@runBlocking
        val root = Files.createTempDirectory("af-dub-e2e").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try { App(root, scope).body() } finally { scope.cancel(); root.deleteRecursively() }
    }

    @Test fun dubbingStepByStepFromTheFilmToTheDubbedVideo() = app("DubbingEndToEndTest") {
        // Home → Dubbing → pick the film.
        picker.files = listOf(film.path)
        subtitles.start(dubbing = true) {}!!.join()
        assertEquals(Mode.DUBBING, session.open?.project?.mode)
        val video = assertNotNull(session.open!!.project.subtitles?.video, subtitles.state.value.notice.toString())
        assertTrue(abs(video.durationMs - 12_000) <= 100 && video.hasAudio && video.width == 640, video.toString())

        // Video → Transcribe: the confirm card, then one job; ffmpeg cuts the sound, Gemini (fake) hears it.
        transcribe.ask()!!.join()
        assertNotNull(transcribe.state.value.confirm, transcribe.state.value.notice.toString())
        assertEquals(0, speech.calls, "nothing is sent before Start")
        transcribe.start()!!.join()
        val heard = doc()
        assertEquals(listOf("Line 1.", "Line 2.", "Line 3."), heard.cues.map { it.text }, transcribe.state.value.notice.toString())
        assertEquals(listOf(1_000L, 5_000L, 9_000L), heard.cues.map { it.startMs })

        // Translate → Burmese.
        assertNull(translate.ask())
        translate.start()!!.join()
        assertEquals(listOf("စကား 1", "စကား 2", "စကား 3"), doc().cues.map { it.textMy }, translate.state.value.notice.toString())

        // Dub script → Approve.
        script.open()
        assertTrue(script.approve(), script.state.value.toString())
        val approved = doc()
        assertTrue(DubRules.isApproved(session.open!!.project.dubbing!!, approved))

        // Voice: the voice, then Speak every line.
        voice.setLock(lock)
        assertNull(voice.ask())
        assertEquals(3, voice.state.value.confirm?.lines?.size, voice.state.value.notice.toString())
        voice.start()!!.join()
        assertEquals(3, tts.calls)
        val tool = session.open!!.project.dubbing!!
        assertTrue(approved.cues.all { DubRules.currentTake(tool, it, Lexicon.EMPTY) != null }, "every line has its take")

        // Export: the dubbed video on the desktop render queue.
        assertNotNull(export.start(approved), export.state.value.notice.toString())
        withTimeout(300_000) { while (export.done() == null && export.current()?.state?.finished != true || export.state.value.busy) delay(100) }
        checkDubbed(export.done(), approved, "DubbingEndToEndTest", "dubbing")
    }

    @Test fun quickDubFromItsCardWithTheOneApprovalToTheDubbedVideo() = app("QuickDubEndToEndTest") {
        val quick = QuickRunModel(session, transcribe, translate, script, voice, export, scope)
        assertTrue(quick.offered(QuickTool.DUB), "Home offers Quick Dub here")
        // Home → Quick Dub → pick the film: the project starts on its one Quick card.
        picker.files = listOf(film.path)
        subtitles.start(dubbing = true, quick = QuickTool.DUB) {}!!.join()
        assertEquals(QuickStage.CONFIRM, session.open?.project?.subtitles?.quick?.stage, subtitles.state.value.notice.toString())
        assertEquals(lock, quick.quickLock(), "no Edge here: the Voice step's Gemini default")
        assertEquals(0, speech.calls + gemini.lines + tts.calls, "nothing is sent before Start")

        // Start (the one confirm) → Transcribe → Translate by themselves, then it waits on the Dub script.
        assertNotNull(quick.start(), quick.state.value.notice.toString())
        withTimeout(120_000) { while (session.open?.project?.subtitles?.quick?.stage != QuickStage.REVIEW) delay(50) }
        delay(300)
        assertEquals(0, tts.calls, "nothing is spoken before the Dub script's Approve")
        assertEquals(listOf("စကား 1", "စကား 2", "စကား 3"), doc().cues.map { it.textMy })

        // The one approval: the Dub script's Approve → Speak every line → the dubbed video, by itself.
        script.open()
        assertTrue(script.approve())
        withTimeout(300_000) { while (quick.state.value.finished != QuickTool.DUB) delay(100) }
        assertNull(session.open?.project?.subtitles?.quick, "the run ends with the export draft")
        assertEquals(3, tts.calls)
        checkDubbed(export.done(), doc(), "QuickDubEndToEndTest", "quick-dub")
    }
}
