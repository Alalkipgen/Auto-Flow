package io.github.alalkipgen.autoflow.ui.e2e

import io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.VoiceTool
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.media.audio.VideoSound
import io.github.alalkipgen.autoflow.media.audio.VoiceJoin
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.platform.JvmFs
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
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitlesModel
import io.github.alalkipgen.autoflow.ui.voice.ADD
import io.github.alalkipgen.autoflow.ui.voice.SOUND_ONLY
import io.github.alalkipgen.autoflow.ui.voice.VideoSoundModel
import io.github.alalkipgen.autoflow.ui.voice.VoiceAudioModel
import io.github.alalkipgen.autoflow.ui.voice.VoiceExportModel
import io.github.alalkipgen.autoflow.ui.voice.VoiceSpeakJob
import io.github.alalkipgen.autoflow.ui.voice.VoiceSpeakModel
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

/**
 * S-2d (PLAN Track S, Phase 15 F6): automated end-to-end runs of Voice & Audio — a fake voice ([FakeTtsProvider], real
 * WAV takes) and a real ffmpeg for everything else (desktop; the Android run is `VoiceAudioAndroidGraphTest`).
 * Home → Voice & Audio → Text → Speak every part (one job) → Save wav (the takes joined once) and Save m4a (a media task on
 * the desktop render queue) → read back with ffprobe. Then Video sound: a film → Save the sound only (m4a) → Add the voice on
 * top at 4 s (the film lowered under it) → the picture copied bit for bit, the voice heard where it was put.
 */
class VoiceAudioEndToEndTest {
    private val text = "The rain starts at dawn.\nWe leave before it.\nTrust me on this one."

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
        val config = ToolsConfig(tts = ToolsConfig.Tts(maxCharsPerPart = 30))
        val tts = FakeTtsProvider()
        val speakJob = VoiceSpeakJob(session, fs, tts, config)
        val runner = DesktopAiJobRunner(AiJobStore(fs, File(root, "ai-jobs").path), scope,
            RecapJobProcessor({ null }, { null }, { null }, { speakJob }), pacer = { RpmPacer(6_000) })
        val tasks = MediaTasks(InProcessRenderQueue(fs, media, scope), scope)
        val voice = VoiceAudioModel(session, dashboard, config, scope, models = listOf("tts-a"))
        val speak = VoiceSpeakModel(session, speakJob, runner, scope)
        val export = VoiceExportModel(session, fs, tasks, config, null, scope)
        val video = VideoSoundModel(session, fs, dashboard, picker, tasks, export, config, scope, SubtitlesModel.probeWith(media))

        /** Waits for the media task that writes the file the export panel follows; returns the saved file. */
        suspend fun saved(label: String): File {
            val out = assertNotNull(export.state.value.file, "$label: nothing started ${export.state.value.notice}")
            withTimeout(120_000) { while (tasks.forOutput(out)?.state?.finished != true) delay(50) }
            assertIs<RenderState.Done>(tasks.forOutput(out)!!.state, "$label: ${tasks.forOutput(out)!!.state}")
            return File(assertNotNull(export.ready(), label)).also { assertEquals("exports", it.parentFile.name, it.path) }
        }

        /** Where each part plays in the joined voice: the takes one after another with the gap between them. */
        fun partSpans(): List<ReferenceRender.Span> {
            var at = 0L
            return session.open!!.project.voice!!.parts.mapIndexed { i, p ->
                val ms = (RealMedia.seconds(File(assertNotNull(voice.takePath(p.take!!)))) * 1000).toLong()
                ReferenceRender.Span("part ${i + 1}", at, at + ms).also { at += ms + config.tts.partGapMs }
            }
        }

        /** Home → Voice & Audio → Text → Speak every part → Save wav: the joined voice in `exports/`. */
        suspend fun voiceWav(): File {
            voice.begin()
            voice.choose(VoiceTool.TASK_TEXT)
            voice.setText(text)
            assertEquals(3, voice.parts(text))
            voice.createWithText()!!.join()
            val open = assertNotNull(session.open, voice.state.value.notice.toString())
            assertEquals(Mode.VOICE_AUDIO, open.project.mode)
            assertEquals(3, open.project.voice!!.parts.size)

            assertNull(speak.ask())
            assertEquals(3, speak.state.value.confirm?.parts?.size, speak.state.value.notice.toString())
            assertEquals(0, tts.calls, "nothing is spoken before Start")
            speak.start()!!.join()
            assertEquals(3, tts.calls)
            val parts = session.open!!.project.voice!!.parts
            assertTrue(parts.all { it.take != null }, "every part voiced: $parts")

            val wav = File(assertNotNull(export.saveWav(), export.state.value.notice.toString()))
            assertTrue(wav.parentFile.name == "exports" && wav.name.endsWith(".wav"), wav.path)
            val takes = parts.sumOf { RealMedia.seconds(File(assertNotNull(voice.takePath(it.take!!)))) }
            RealMedia.assertSeconds(takes + 2 * config.tts.partGapMs / 1000.0, wav, 0.05)
            return wav
        }
    }

    private fun <T> app(name: String, body: suspend App.() -> T) = runBlocking {
        if (!RealMedia.available(name)) return@runBlocking
        val root = Files.createTempDirectory("af-voice-e2e").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try { App(root, scope).body() } finally { scope.cancel(); root.deleteRecursively() }
    }

    @Test fun textToVoiceSavedAsWavAndM4a() = app("VoiceAudioEndToEndTest") {
        val wav = voiceWav()
        assertTrue(RealMedia.streams(wav).single().startsWith("pcm_s16le,audio"), RealMedia.streams(wav).toString())
        val (peak, mean) = RealMedia.volume(wav)
        assertTrue(peak in 0.05..0.99 && mean > -40, "a voice, not silence and not clipped: peak $peak, mean $mean dB")
        val joined = session.open!!.project.voice!!.joined
        assertNotNull(joined, "the takes joined once")

        // Save m4a: a media task on the desktop render queue → AAC in an audio m4a, as long as the wav.
        val run = assertNotNull(export.saveM4a(), export.state.value.notice.toString())
        assertEquals(VoiceJoin.VOICE_M4A, run.kind)
        val m4a = saved("Save m4a")
        assertTrue(m4a.name.endsWith(".m4a"), m4a.path)
        assertEquals(listOf("aac,audio"), RealMedia.streams(m4a).map { it.substringBefore(",,").removeSuffix(",") }, RealMedia.streams(m4a).toString())
        assertEquals("ftypM4A ", String(m4a.readBytes().copyOfRange(4, 12)), "an audio m4a")
        RealMedia.assertSeconds(RealMedia.seconds(wav), m4a, 0.1)
        assertEquals(joined, session.open!!.project.voice!!.joined, "made once")
        assertEquals(emptyList(), m4a.parentFile.list()!!.filter { ".part" in it })
        // S-3: the reference renders and their AudioCheck reports — every part heard in the wav and in the m4a.
        val spans = partSpans()
        ReferenceRender.check("voice-wav", wav, null, spans)
        ReferenceRender.check("voice-m4a", m4a, null, spans)
        println("VoiceAudioEndToEndTest: ${wav.name} ${RealMedia.seconds(wav)} s, ${m4a.name} ${m4a.length()} bytes, peak $peak mean $mean dB")
    }

    @Test fun videoSoundSavesTheSoundAndPutsTheVoiceOnTopOfTheFilm() = app("VideoSoundEndToEndTest") {
        val wav = voiceWav()
        val film = RealMedia.film(File(root, "Rain film.mp4"), 12)

        // Home → Voice & Audio → Video sound → pick the film: a new project with the film in source/.
        picker.files = listOf(film.path)
        video.start()!!.join()
        val source = assertNotNull(session.open!!.project.voice?.source, video.state.value.notice.toString())
        assertEquals(VoiceTool.TASK_VIDEO_SOUND, session.open!!.project.voice?.task)
        assertTrue(abs(source.durationMs - 12_000) <= 100 && source.width == 640 && source.hasAudio, source.toString())

        // Save the sound only → m4a.
        video.setAction(SOUND_ONLY)
        video.save("m4a")!!.join()
        val sound = saved("Sound only")
        assertTrue(sound.name.endsWith("-sound.m4a"), sound.name)
        assertEquals(listOf("aac,audio"), RealMedia.streams(sound).map { it.removeSuffix(",") }.map { it.substringBefore(",,") }, RealMedia.streams(sound).toString())
        RealMedia.assertSeconds(12.0, sound)

        // Add on top: the voice at 4 s, twice as loud, the film lowered under it → a video; the picture is never re-encoded.
        picker.files = listOf(wav.path)
        video.setAction(ADD)
        video.pickSound()!!.join()
        assertNotNull(video.state.value.sound, video.state.value.notice.toString())
        video.setStart(4_000)
        video.setVolume(2.0)
        video.save()!!.join()
        val out = saved("Add on top")
        assertEquals(VideoSound.ADD, tasks.forOutput(export.state.value.file!!)!!.kind)
        assertTrue(out.name.endsWith(".mp4") && "-added-" in out.name, out.name)
        val streams = RealMedia.streams(out)
        assertTrue(streams.any { it == "h264,video,640,360" } && streams.any { it.startsWith("aac,audio") }, streams.toString())
        RealMedia.assertSeconds(12.0, out)
        fun picture(f: File) = RealMedia.ff("-i", f.path, "-map", "0:v:0", "-c", "copy", "-f", "md5", "-").trim()
        assertEquals(picture(film), picture(out), "the picture copied, not re-encoded")
        val alone = RealMedia.volume(out, 1_000, 3_000).second
        val withVoice = RealMedia.volume(out, 4_300, 5_100).second
        assertTrue(withVoice > alone + 4, "the voice at 4 s: $withVoice dB, the film alone $alone dB")
        assertEquals(emptyList(), out.parentFile.list()!!.filter { ".part" in it })
        // S-3: the reference render and its AudioCheck report — the film alone, then the voice where it was put.
        val voiceMs = (RealMedia.seconds(wav) * 1000).toLong()
        ReferenceRender.check("video-sound-add", out, null, listOf(ReferenceRender.Span("film alone", 1_000, 3_000),
            ReferenceRender.Span("the voice on top", 4_000, 4_000 + voiceMs)))
        println("VideoSoundEndToEndTest: ${sound.name}, ${out.name} streams $streams, film alone $alone dB, with the voice $withVoice dB")
    }
}
