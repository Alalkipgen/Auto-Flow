package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.TtsProvider
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** D-2 (specs/dubbing.md §4–§5): one take per line, only for an approved script; a redo of one line leaves the others. */
class DubSpeakJobTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val jobs = AiJobStore(fs, "/files/ai-jobs")
    private val dir = "/p/Dub.autoflow"
    private val config = ToolsConfig()
    private val lexicon = Lexicon(listOf(LexiconEntry("AF", "Auto Flow")))
    private val lock = VoiceLock("gemini", "tts-a", "Kore", "my")
    private val doc = SubtitleDoc(source = "srt", nextId = 4, cues = listOf(
        SubtitleCue("c1", 0, 1_500, "Hi.", textMy = "AF ပါ။"),
        SubtitleCue("c2", 2_000, 4_000, "How are you?", textMy = "နေကောင်းလား။"),
        SubtitleCue("c3", 4_500, 6_000, "Fine.", textMy = "ကောင်းပါတယ်။"),
    ))

    private val calls = mutableListOf<Pair<String, String?>>()
    private val styles = mutableListOf<String?>()
    private val voices = mutableListOf<String>()
    private val busy = mutableSetOf<Int>()
    private val fake = FakeTtsProvider(msPerChar = 100)
    private val tts = object : TtsProvider by fake {
        override suspend fun speak(text: String, voice: VoiceRef, lang: String, style: String?, lockedModel: String?): AiResult<ByteArray> {
            calls += text to lockedModel
            styles += style
            voices += voice.id
            if (calls.size in busy) return AiResult.Failed("http_503", "overloaded")
            return fake.speak(text, voice, lang, style, lockedModel)
        }
    }
    private val job = DubSpeakJob(session, fs, tts, config, { lexicon })
    private val versions = SubtitleVersions(session, fs, kotlin.time.Clock.System)

    private fun setUp(approved: Boolean = true, doc: SubtitleDoc = this.doc,
        speakers: List<io.github.alalkipgen.autoflow.core.model.DubSpeaker> = emptyList(), voice: VoiceLock = lock, tone: String = "news") {
        val p = (store.create(dir, "Dub", Mode.DUBBING) as CoreResult.Ok).value
        val st = (ArtifactStore(fs, dir).put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc).encodeToByteArray(),
            ArtifactKind.SUBTITLES, "json") as CoreResult.Ok).value.id
        val tool = DubbingTool(lock = voice, tone = tone, speakers = speakers)
        store.save(dir, p.copy(subtitles = SubtitlesTool(video = SourceVideo("source/movie.mp4", 9, 8_000, 1920, 1080, 25.0), current = st),
            dubbing = if (approved) DubRules.approve(tool, 8_000, config.dubbing.maxSourceMs, doc, 1)!! else tool))
    }

    private fun project() = (store.open(dir) as CoreResult.Ok).value
    private fun takes() = project().dubbing!!.takes
    private fun TestScope.runner(with: DubSpeakJob = job): Pair<CoroutineScope, DesktopAiJobRunner> {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        return scope to DesktopAiJobRunner(jobs, scope, RecapJobProcessor({ null }, { null }, { null }, { null }, { with }), pacer = { RpmPacer(1_000) })
    }

    /** P12-6 (D-170): each line is spoken in its speaker's voice (no flag since F5 U-6g); a line without one keeps the project voice. */
    @Test fun eachSpeakerSpeaksInTheirOwnVoiceAndAChangedVoiceRedoesOnlyTheirLines() = runTest {
        val puck = VoiceLock("gemini", "tts-b", "Puck", "my")
        val edge = VoiceLock("edge", "edge", "my-MM-NilarNeural", "my")
        val cast = doc.copy(cues = doc.cues.mapIndexed { i, c -> c.copy(speaker = listOf("S1", "S2", null)[i]) })
        setUp(doc = cast, speakers = listOf(io.github.alalkipgen.autoflow.core.model.DubSpeaker("S1", voice = puck),
            io.github.alalkipgen.autoflow.core.model.DubSpeaker("S2")))
        val on = job
        val request = on.plan(dir)!!
        assertEquals(listOf(puck, null, null), request.lines.map { it.lock }, "S1 has its own voice; S2 and the unnamed line keep the project's")
        assertEquals(DubRules.takeKey(cast.cues[0], lexicon, puck, "news"), request.lines[0].key)
        assertEquals(DubRules.takeKey(cast.cues[1], lexicon, lock, "news"), request.lines[1].key)
        assertFalse(CoreJson.encodeToString(DubSpeakLine.serializer(), request.lines[1]).contains("lock"), "a line's own voice is never written while it has none")
        assertEquals(listOf(lock, puck), request.voices)
        val (scope, r) = runner(on)
        val id = on.enqueue(r, dir, request)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(listOf("tts-b", "tts-a", "tts-a"), calls.map { it.second }, "each line with its own voice's exact model")
        assertEquals(listOf("Puck", "Kore", "Kore"), voices)
        val tool = project().dubbing!!
        assertTrue(cast.cues.all { DubRules.currentTake(tool, it, lexicon) != null }, "every line is current for its own voice")
        assertTrue(on.plan(dir)!!.lines.isEmpty())

        // S2 gets a voice: only S2's line is planned again, with that voice.
        store.save(dir, project().let { p -> p.copy(dubbing = p.dubbing!!.copy(speakers = p.dubbing!!.speakers.map { s -> if (s.id == "S2") s.copy(voice = edge) else s })) })
        val again = on.plan(dir)!!
        assertEquals(listOf("c2"), again.lines.map { it.id })
        assertEquals(edge, again.lines.single().lock)
        assertEquals(minOf(on.rpm(lock), on.rpm(edge)), on.rpm(again), "several voices go at the slowest one's pace")
        scope.cancel()
    }

    /** F5 U-6f (D-193, D-194): Elder on an Edge voice — each line is restyled by ffmpeg, then measured and stored. */
    @Test fun elderRestylesEachEdgeLineBeforeItIsMeasuredAndStored() = runTest {
        val edge = VoiceLock("edge", "", "my-MM-NilarNeural", "my")
        setUp(voice = edge, tone = io.github.alalkipgen.autoflow.core.voice.VoiceTakes.ELDER)
        val runs = mutableListOf<List<String>>()
        val elder = io.github.alalkipgen.autoflow.ui.voice.ElderStyle(fs) { args, _, _ ->
            runs += args
            // 0.2 s of silence, then 1.0 s (+ 10 ms per run) of voice: the fit is measured on this audio.
            val voiced = 48_000 + 480 * runs.size
            fs.writeDurably(args.last(), io.github.alalkipgen.autoflow.media.audio.PcmWav.encode(48_000,
                FloatArray(9_600 + voiced) { if (it < 9_600) 0f else 0.25f }))
            0 to ""
        }
        val styled = DubSpeakJob(session, fs, tts, config, { lexicon }, elder = elder)
        val request = styled.plan(dir)!!
        assertNull(request.style, "Elder has no TTS style text")
        val (scope, r) = runner(styled)
        val id = styled.enqueue(r, dir, request)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(3, runs.size)
        assertTrue(runs.all { it.contains(io.github.alalkipgen.autoflow.media.audio.VoiceStyle.filter(io.github.alalkipgen.autoflow.media.audio.VoiceStyle.STRONG)) })
        assertEquals(listOf("my-MM-NilarNeural"), voices.distinct())
        val takes = takes()
        assertEquals(listOf(1_010L, 1_020L, 1_030L), listOf("c1", "c2", "c3").map { takes.getValue(it).ms }, "the styled voice's length")
        assertEquals(listOf(200L, 200L, 200L), listOf("c1", "c2", "c3").map { takes.getValue(it).leadMs })
        scope.cancel()
    }

    /**
     * F5 U-2 (D-222): a speaker's own style and speed (a voice card's) — its lines get that style's TTS text and are made
     * slower with ffmpeg after TTS, then measured; the other lines keep the project's style at the normal speed, and their
     * request lines write nothing new.
     */
    @Test fun aSpeakersOwnStyleAndSpeedSayOnlyTheirLines() = runTest {
        val cast = doc.copy(cues = doc.cues.mapIndexed { i, c -> c.copy(speaker = listOf("S1", "S2", null)[i]) })
        setUp(doc = cast, speakers = listOf(io.github.alalkipgen.autoflow.core.model.DubSpeaker("S1", tone = "calm", speed = 0.9),
            io.github.alalkipgen.autoflow.core.model.DubSpeaker("S2")))
        val runs = mutableListOf<List<String>>()
        val after = io.github.alalkipgen.autoflow.ui.voice.ElderStyle(fs) { args, _, _ ->
            runs += args
            fs.writeDurably(args.last(), io.github.alalkipgen.autoflow.media.audio.PcmWav.encode(48_000, FloatArray(48_000 * 2) { 0.25f }))
            0 to ""
        }
        val on = DubSpeakJob(session, fs, tts, config, { lexicon }, elder = after)
        val request = on.plan(dir)!!
        assertEquals(listOf("calm", null, null), request.lines.map { it.tone })
        assertEquals(listOf(0.9, null, null), request.lines.map { it.speed })
        assertEquals(DubRules.takeKey(cast.cues[0], lexicon, lock, "calm", 0.9), request.lines[0].key)
        assertEquals(DubRules.takeKey(cast.cues[1], lexicon, lock, "news"), request.lines[1].key, "the project's style, the key of before")
        val plain = CoreJson.encodeToString(DubSpeakLine.serializer(), request.lines[1])
        assertFalse("tone" in plain || "style" in plain || "speed" in plain, plain)
        val (scope, r) = runner(on)
        val id = on.enqueue(r, dir, request)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(listOf(config.tts.style("calm"), config.tts.style("news"), config.tts.style("news")), styles)
        assertEquals(1, runs.size, "only S1's line is re-timed")
        assertTrue(runs.single().contains("atempo=0.9"), runs.single().toString())
        assertEquals(2_000L, takes().getValue("c1").ms, "the take is measured after the speed change")
        val tool = project().dubbing!!
        assertTrue(cast.cues.all { DubRules.currentTake(tool, it, lexicon) != null })
        // S1 back to normal speed: only its line is planned again.
        store.save(dir, project().let { p -> p.copy(dubbing = p.dubbing!!.copy(speakers = p.dubbing!!.speakers.map { s -> if (s.id == "S1") s.copy(speed = null) else s })) })
        assertEquals(listOf("c1"), on.plan(dir)!!.lines.map { it.id })
        scope.cancel()
    }

    @Test fun nothingIsPlannedOrSentBeforeApproval() {
        setUp(approved = false)
        assertNull(job.plan(dir))
        assertTrue(calls.isEmpty())
    }

    @Test fun speaksEveryLineMeasuresTheVoiceAndRedoOfOneLineLeavesTheOthers() = runTest {
        setUp()
        val request = job.plan(dir)!!
        assertEquals(listOf("c1", "c2", "c3"), request.lines.map { it.id })
        assertEquals("Auto Flow ပါ။", request.lines[0].spoken, "the Lexicon is applied before TTS")
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, request)
        advanceUntilIdle()
        assertEquals(AiJobKind.DUB_TTS, jobs.load(id)!!.kind)
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(listOf("tts-a", "tts-a", "tts-a"), calls.map { it.second }, "the locked model, never another one")
        val first = takes()
        assertEquals(setOf("c1", "c2", "c3"), first.keys)
        val c1 = first.getValue("c1")
        val chars = "Auto Flow ပါ။".length
        assertTrue(c1.ms in (chars * 100L - 25)..(chars * 100L), "voice length without the fades: ${c1.ms}")
        assertTrue(c1.leadMs in 0..10, "lead ${c1.leadMs}")
        assertEquals(ArtifactKind.AUDIO, (ArtifactStore(fs, dir).get(c1.au) as CoreResult.Ok).value.id.kind)
        assertTrue(job.plan(dir)!!.lines.isEmpty(), "every line has its take")

        val redo = job.plan(dir, only = setOf("c2"))!!
        assertEquals(listOf("c2"), redo.lines.map { it.id })
        job.enqueue(r, dir, redo)
        advanceUntilIdle()
        assertEquals(4, calls.size, "↻ sends exactly that line")
        val after = takes()
        assertEquals(first.getValue("c1"), after.getValue("c1"))
        assertEquals(first.getValue("c3"), after.getValue("c3"))
        assertEquals(first.getValue("c2").key, after.getValue("c2").key, "the same line, lock and tone (the fake voice is identical, so the content-addressed take is too)")
        scope.cancel()
    }

    @Test fun busyPausesResumeSendsOnlyTheRestAndAChangedLineIsNotSent() = runTest {
        setUp()
        busy += 2
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, job.plan(dir)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.PAUSED, jobs.load(id)!!.state)
        assertEquals(listOf("c2", "c3"), jobs.load(id)!!.items)
        assertEquals(setOf("c1"), takes().keys)
        r.enqueue(jobs.load(id)!!) // Resume (or the app restarted)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state)
        assertEquals(4, calls.size, "only the lines left, c2 once more")
        assertEquals(setOf("c1", "c2", "c3"), takes().keys)

        // c3 changes after Start: its old take stays but is no longer current, and nothing is sent or attached.
        val id2 = job.enqueue(r, dir, job.plan(dir, only = setOf("c3"))!!)
        current.set(OpenProject(dir, project())) // the owner edits the open project
        val edited = DubRules.setSpoken(versions.read(dir, project().subtitles!!.current!!)!!, "c3", "ကောင်းတယ်ဗျ။")
        assertTrue(versions.save(dir, edited) is CoreResult.Ok)
        val before = calls.size
        val old = takes().getValue("c3")
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id2)!!.state)
        assertEquals(before, calls.size, "the line changed after Start (and the approval was cleared), so nothing was sent")
        assertEquals(old, takes().getValue("c3"))
        assertNull(project().dubbing!!.scriptApproved, "the edit cleared the approval")
        assertNull(job.plan(dir), "no voice until the new script is approved")
        scope.cancel()
    }
}
