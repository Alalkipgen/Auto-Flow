package io.github.alalkipgen.autoflow.ui.voice

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.TtsProvider
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.fake.FakeTtsProvider
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.VoiceTool
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.voice.VoiceTakes
import io.github.alalkipgen.autoflow.media.audio.PcmWav
import io.github.alalkipgen.autoflow.media.audio.VoiceStyle
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** V-1e with the offline fake TTS: only parts without a take are sent, with the exact lock and tone; busy pauses, Resume goes on. */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceSpeakJobTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), CurrentProject())
    private val jobs = AiJobStore(fs, "/files/ai-jobs")
    private val dir = "/p/Voice.autoflow"
    private val config = ToolsConfig(tts = ToolsConfig.Tts(maxCharsPerPart = 10))
    private val lexicon = Lexicon(listOf(LexiconEntry("AF", "Auto Flow")))
    private val lock = VoiceLock("gemini", "tts-a", "Kore", "my")

    private data class Call(val text: String, val voice: String, val style: String?, val model: String?)
    private val calls = mutableListOf<Call>()
    private val busy = mutableSetOf<Int>()
    private val fake = FakeTtsProvider()
    private val tts = object : TtsProvider by fake {
        override suspend fun speak(text: String, voice: VoiceRef, lang: String, style: String?, lockedModel: String?): AiResult<ByteArray> {
            calls += Call(text, voice.id, style, lockedModel)
            if (calls.size in busy) return AiResult.Failed("http_503", "overloaded")
            return fake.speak(text, voice, lang, style, lockedModel)
        }
    }
    private val job = VoiceSpeakJob(session, fs, tts, config, { lexicon })
    private val kept = ArtifactId("au_000000000001")

    init {
        val p = (store.create(dir, "Voice", Mode.VOICE_AUDIO) as CoreResult.Ok).value
        val v = VoiceTakes.plan(VoiceTool(task = VoiceTool.TASK_TEXT, text = "AF one.\nTwo here.\nThree.", lock = lock, tone = "news"), 10, lexicon)
        store.save(dir, p.copy(voice = v.copy(parts = v.parts.map { if (it.id == "p2") it.copy(take = kept) else it })))
    }

    private fun voice() = (store.open(dir) as CoreResult.Ok).value.voice!!
    private fun TestScope.runner(): Pair<CoroutineScope, DesktopAiJobRunner> {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        return scope to DesktopAiJobRunner(jobs, scope, RecapJobProcessor({ null }, { null }, { null }, { job }), pacer = { RpmPacer(1_000) })
    }

    @Test fun speaksOnlyPartsWithoutATakeWithTheLockAndToneAndKeepsTheirTakes() = runTest {
        val request = job.plan(dir)!!
        assertEquals(listOf("p1", "p3"), request.parts.map { it.id })
        assertEquals("Auto Flow one.", request.parts.first().spoken, "the Lexicon is applied before TTS")
        assertTrue(calls.isEmpty(), "planning sends nothing")
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, request)
        advanceUntilIdle()
        val saved = jobs.load(id)!!
        assertEquals(AiJobKind.TEXT_TTS, saved.kind)
        assertEquals(AiJobState.DONE, saved.state, saved.error)
        assertEquals(listOf(Call("Auto Flow one.", "Kore", config.tts.style("news"), "tts-a"), Call("Three.", "Kore", config.tts.style("news"), "tts-a")), calls)
        val parts = voice().parts
        assertEquals(kept, parts[1].take, "a part with a take is never sent again")
        for (p in listOf(parts[0], parts[2])) {
            val a = (ArtifactStore(fs, dir).get(p.take!!) as CoreResult.Ok).value
            assertEquals(ArtifactKind.AUDIO, a.id.kind)
        }
        assertTrue(job.plan(dir)!!.parts.isEmpty(), "every part has its take")
        assertEquals(listOf("p1"), job.plan(dir, only = setOf("p1"))!!.parts.map { it.id }, "↻ sends exactly that part")
        scope.cancel()
    }

    /** F5 U-6f (D-193, D-194): Elder on an Edge voice = the plain take restyled by ffmpeg (`elder-strong`), stored as the take. */
    @Test fun elderRestylesTheEdgeTakeWithFfmpegBeforeItIsStored() = runTest {
        val edge = VoiceLock("edge", "", "my-MM-ThihaNeural", "my")
        val p = (store.open(dir) as CoreResult.Ok).value
        store.save(dir, p.copy(voice = VoiceTakes.plan(p.voice!!.copy(lock = edge, tone = VoiceTakes.ELDER), 10, lexicon)))
        val runs = mutableListOf<List<String>>()
        val elder = ElderStyle(fs) { args, _, _ ->
            runs += args
            assertTrue(fs.exists(args[args.indexOf("-i") + 1]), "the plain take is written first")
            fs.writeDurably(args.last(), PcmWav.encode(48_000, FloatArray(4_800 + runs.size) { 0.25f }))
            0 to ""
        }
        val styled = VoiceSpeakJob(session, fs, tts, config, { lexicon }, elder = elder)
        val request = styled.plan(dir)!!
        assertEquals(listOf("p4", "p5", "p6"), request.parts.map { it.id }, "Elder is in the take key: every part is new (fresh ids)")
        assertNull(request.style, "Elder has no TTS style text")
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val r = DesktopAiJobRunner(jobs, scope, RecapJobProcessor({ null }, { null }, { null }, { styled }), pacer = { RpmPacer(1_000) })
        val id = styled.enqueue(r, dir, request)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(3, runs.size)
        assertTrue(runs.all { it.contains(VoiceStyle.filter(VoiceStyle.STRONG)) }, "the elder-strong chain")
        assertEquals(listOf("my-MM-ThihaNeural"), calls.map { it.voice }.distinct())
        assertTrue(calls.all { it.style == null })
        val artifacts = ArtifactStore(fs, dir)
        val takes = voice().parts.map { assertNotNull(it.take) }
        assertEquals(listOf(4_801, 4_802, 4_803), takes.map { PcmWav.parse((artifacts.readBytes(it) as CoreResult.Ok).value)!!.samples.size },
            "each stored take is the styled audio, not the plain one")
        assertTrue((artifacts.get(takes[0]) as CoreResult.Ok).value.note.orEmpty().endsWith(" elder"))

        // No ffmpeg in this build: an Elder part fails, saying so, and nothing is stored for it.
        val v = voice()
        store.save(dir, (store.open(dir) as CoreResult.Ok).value.copy(voice = VoiceTakes.plan(v.copy(text = v.text + "\nFour."), 10, lexicon)))
        val bare = VoiceSpeakJob(session, fs, tts, config, { lexicon })
        val redo = bare.plan(dir)!!
        assertEquals(1, redo.parts.size, "only the new part")
        val r2 = DesktopAiJobRunner(jobs, scope, RecapJobProcessor({ null }, { null }, { null }, { bare }), pacer = { RpmPacer(1_000) })
        val id2 = bare.enqueue(r2, dir, redo)
        advanceUntilIdle()
        assertEquals(AiJobState.FAILED, jobs.load(id2)!!.state)
        assertEquals(ElderStyle.NO_FFMPEG, jobs.load(id2)!!.error)
        assertNull(voice().parts.last().take)
        scope.cancel()
    }

    @Test fun busyPausesResumeSendsOnlyTheRestAndAChangedPartIsNotSent() = runTest {
        busy += 2
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, job.plan(dir)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.PAUSED, jobs.load(id)!!.state)
        assertEquals(listOf("p3"), jobs.load(id)!!.items)
        assertNotNull(voice().parts[0].take)
        val first = calls.size
        r.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state)
        assertEquals(first + 1, calls.size, "only the part left")

        val p = (store.open(dir) as CoreResult.Ok).value
        val id2 = job.enqueue(r, dir, job.plan(dir, only = setOf("p3"))!!)
        store.save(dir, p.copy(voice = VoiceTakes.plan(p.voice!!.copy(text = "AF one.\nTwo here.\nChanged."), 10, lexicon)))
        val before = calls.size
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id2)!!.state)
        assertEquals(before, calls.size, "the part changed after Start, so nothing was sent")
        assertNull(voice().parts[2].take)
        scope.cancel()
    }
}
