package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTranscribeProvider
import io.github.alalkipgen.autoflow.ai.speakers.SpeakerRequest
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.dubbing.DubSpeakers
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SpeakerConfidence
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.media.audio.SpanPcm
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

/**
 * Find speakers asks only about lines the user has not confirmed, part by part with the speakers
 * so far; a restart keeps the parts already answered; the answers stay suggestions and never touch a confirmed line.
 */
class DubSpeakerJobTest {
    private val fs = InMemoryFileSystem()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)
    private val jobs = AiJobStore(fs, "/files/ai-jobs")
    private val dir = "/p/Dub.autoflow"
    private val versions = SubtitleVersions(session, fs, kotlin.time.Clock.System)

    // c1 is the user's (confirmed); c2 + c3 are one part, c4 + c5 (more than a minute later) the next.
    private val doc = SubtitleDoc(source = "srt", nextId = 7, cues = listOf(
        SubtitleCue("c1", 5_000, 8_000, "I am Mya.", textMy = "မြပါ။", speaker = "S1"),
        SubtitleCue("c2", 10_000, 12_000, "Hello.", textMy = "မင်္ဂလာပါ။"),
        SubtitleCue("c3", 30_000, 32_000, "Who's there?", textMy = "ဘယ်သူလဲ။"),
        SubtitleCue("c4", 80_000, 82_000, "Me.", textMy = "ကျွန်မပါ။"),
        SubtitleCue("c5", 100_000, 102_500, "Come in.", textMy = "ဝင်ခဲ့။"),
        SubtitleCue("c6", 110_000, 110_000, "", textMy = ""),
    ))
    private val mya = DubSpeaker("S1", "မြ", CastGender.FEMALE, confirmed = true)

    private val asked = mutableListOf<SpeakerRequest>()
    private val busy = mutableSetOf<Int>()
    private val answers = listOf(
        """{"speakers":[{"id":"S2","gender":"MALE","age":"ADULT","voice":"low, calm"}],
           "lines":[{"n":1,"speaker":"S2","gender":"MALE","heard":"hello"},{"n":2,"speaker":"unsure","gender":"UNKNOWN"}]}""",
        """{"speakers":[],"lines":[{"n":1,"speaker":"S1","gender":"FEMALE"},{"n":2,"speaker":"S2","gender":"MALE"}]}""",
    )
    private val fake = FakeTranscribeProvider(speakers = { r -> Json.parseToJsonElement(answers[minOf(asked.size - 1, answers.lastIndex)]) })
    private val provider = object : TranscribeProvider by fake {
        override suspend fun speakerLines(request: SpeakerRequest): AiResult<kotlinx.serialization.json.JsonElement> {
            if (asked.size + 1 + busyCalls in busy) { busyCalls++; return AiResult.Failed("http_503", "overloaded") }
            asked += request
            return fake.speakerLines(request)
        }
    }
    private var busyCalls = 0
    private val reads = mutableListOf<Pair<Long, Long>>()
    private val sound = SpeakerSound { _, from, to, _ -> reads += from to to; SpanPcm.Result.Read(ShortArray(((to - from) * 16).toInt()) { 1000 }, 16_000) }
    private fun job() = DubSpeakerJob(session, fs, provider, sound = sound)
    private val job = job()

    private fun setUp(audio: Boolean = true, cues: List<SubtitleCue> = doc.cues) {
        val p = (store.create(dir, "Dub", Mode.DUBBING) as CoreResult.Ok).value
        val st = (ArtifactStore(fs, dir).put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc.copy(cues = cues)).encodeToByteArray(),
            ArtifactKind.SUBTITLES, "json") as CoreResult.Ok).value.id
        store.save(dir, p.copy(subtitles = SubtitlesTool(video = SourceVideo("source/movie.mp4", 9, 120_000, 1920, 1080, 25.0, hasAudio = audio), current = st),
            dubbing = DubbingTool(speakers = listOf(mya))))
    }

    private fun project() = (store.open(dir) as CoreResult.Ok).value
    private fun cues() = versions.read(dir, project().subtitles!!.current!!)!!.cues.associateBy { it.id }
    private fun TestScope.runner(j: DubSpeakerJob = job): Pair<CoroutineScope, DesktopAiJobRunner> {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        return scope to DesktopAiJobRunner(jobs, scope, RecapJobProcessor({ null }, { null }, { null }, { null }, { null }, { j }), pacer = { RpmPacer(1_000) })
    }

    @Test fun planAsksOnlyUnconfirmedLinesInPartsWithTheConfirmedSpeakersAndAnEstimate() {
        setUp()
        val r = job.plan(dir)!!
        assertEquals(listOf("p1" to listOf("c2", "c3"), "p2" to listOf("c4", "c5")), r.parts.map { p -> p.id to p.lines.map { it.cue } },
            "c1 is confirmed and c6 has no text or length")
        assertEquals(listOf("S1"), r.known.map { it.id })
        assertEquals("c1", r.known.single().sample?.cue, "the sample is a line the user confirmed")
        assertEquals("မြ", r.known.single().name)
        val e = job.estimate(r)
        assertEquals(2, e.requests)
        assertTrue(e.lowTokens in 1 until e.highTokens, "$e")
        assertTrue(e.uploadBytes > 0)
        assertTrue(asked.isEmpty() && reads.isEmpty(), "nothing is read or sent before Start")
    }

    @Test fun blockersNoSoundAndEveryLineConfirmed() {
        setUp(audio = false)
        assertEquals(DubSpeakerJob.Blocker.NO_SOUND, job.blocker(dir))
        assertNull(job.plan(dir))
        store.save(dir, project().let { p -> p.copy(subtitles = p.subtitles!!.copy(video = p.subtitles!!.video!!.copy(hasAudio = true))) })
        assertNull(job.blocker(dir))
        current.set(OpenProject(dir, project()))
        assertTrue(versions.save(dir, doc.copy(cues = doc.cues.map { DubSpeakers.assign(it, "S1") })) is CoreResult.Ok)
        assertEquals(DubSpeakerJob.Blocker.ALL_CONFIRMED, job.blocker(dir))
        val fs2 = InMemoryFileSystem()
        val s2 = ProjectSession(fs2, ProjectStore(fs2), ProjectIndex(fs2, "/h/projects.json"), CurrentProject())
        assertEquals(DubSpeakerJob.Blocker.NO_PROJECT, DubSpeakerJob(s2, fs2, provider).blocker(dir))
    }

    @Test fun everyPartGoesInOrderWithTheSpeakersSoFarAndTheAnswersStaySuggestions() = runTest {
        setUp()
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, job.plan(dir)!!)
        advanceUntilIdle()
        assertEquals(AiJobKind.DUB_SPEAKERS, jobs.load(id)!!.kind)
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(2, asked.size)
        assertEquals(listOf("S1"), asked[0].known.map { it.id })
        assertEquals(listOf("S1"), asked[0].samples.map { it.speakerId }, "the confirmed speaker's voice goes first")
        assertEquals(listOf("S1", "S2"), asked[1].known.map { it.id }, "the second part knows the speaker the first one found")
        assertEquals(CastGender.MALE, asked[1].known[1].gender, "between parts the pass keeps its own gender")
        assertEquals(listOf("S1", "S2"), asked[1].samples.map { it.speakerId }.sorted())
        assertTrue(asked.all { q -> q.lines.all { it.audio.size > 44 } }, "each line is its own clip")

        val c = cues()
        assertEquals("S1" to null, c.getValue("c1").speaker to c.getValue("c1").speakerConfidence, "the confirmed line is untouched")
        assertEquals("S2" to SpeakerConfidence.SUGGESTED, c.getValue("c2").speaker to c.getValue("c2").speakerConfidence)
        assertEquals(null to SpeakerConfidence.UNSURE, c.getValue("c3").speaker to c.getValue("c3").speakerConfidence)
        assertEquals("S1" to SpeakerConfidence.SUGGESTED, c.getValue("c4").speaker to c.getValue("c4").speakerConfidence)
        assertEquals("S2" to SpeakerConfidence.SUGGESTED, c.getValue("c5").speaker to c.getValue("c5").speakerConfidence)
        val speakers = project().dubbing!!.speakers
        assertEquals(mya, speakers[0], "a confirmed speaker never changes")
        assertEquals(DubSpeaker("S2", ageGroup = io.github.alalkipgen.autoflow.core.model.CastAge.ADULT, voiceEn = "low, calm",
            sampleCue = "c2"), speakers[1], "a new speaker joins unconfirmed, without a name or the pass's gender")
        assertEquals(DubSpeakerResult(2, 3, 1, 0), job.result(dir, id))
        assertEquals(4, DubSpeakers.toCheck(c.values.toList(), speakers).size)
        scope.cancel()
    }

    /** Find speakers' gender missed its gate (65 % of 90 %), so the pass's gender never joins; the user's stays. */
    @Test fun thePassGenderNeverJoinsTheProject() {
        val found = listOf(SpeakerSpec("S1", CastGender.FEMALE, CastAge.ADULT, "soft"), SpeakerSpec("S2", CastGender.MALE, CastAge.CHILD, "high"))
        val lines = listOf(SubtitleCue("c1", 0, 1_000, "a", speaker = "S1"), SubtitleCue("c2", 1_000, 2_000, "b", speaker = "S2"))
        val joined = DubSpeakerJob.merge(listOf(DubSpeaker("S1")), found, lines)
        assertEquals(listOf(CastGender.UNKNOWN, CastGender.UNKNOWN), joined.map { it.gender })
        assertEquals(listOf(CastAge.ADULT, CastAge.CHILD), joined.map { it.ageGroup }, "age and the voice's description still join")
        assertEquals(listOf("soft", "high"), joined.map { it.voiceEn })
        assertEquals(CastGender.MALE, DubSpeakerJob.merge(listOf(DubSpeaker("S1", gender = CastGender.MALE)), found, lines)[0].gender, "the user's gender stays")
    }

    @Test fun aRestartKeepsTheAnsweredPartAndNeverTouchesALineConfirmedMeanwhile() = runTest {
        setUp()
        busy += 2
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, job.plan(dir)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.PAUSED, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(listOf("p2"), jobs.load(id)!!.items)
        assertTrue(job.isItemDone(dir, id, "p1"))
        assertNull(cues().getValue("c2").speaker, "nothing joins the project before the last part")
        scope.cancel()

        // The user confirms c4 while the job waits; then the app restarts (a new job object and runner) and resumes.
        current.set(OpenProject(dir, project()))
        val edited = versions.read(dir, project().subtitles!!.current!!)!!.let { d -> d.copy(cues = d.cues.map { if (it.id == "c4") DubSpeakers.assign(it, "S2") else it }) }
        assertTrue(versions.save(dir, edited) is CoreResult.Ok)
        val again = job()
        val (scope2, r2) = runner(again)
        r2.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.DONE, jobs.load(id)!!.state, jobs.load(id)!!.error)
        assertEquals(2, asked.size, "p1 was not sent again")
        val c = cues()
        assertEquals("S2" to SpeakerConfidence.CONFIRMED, c.getValue("c4").speaker to c.getValue("c4").speakerConfidence, "the user's choice stays")
        assertEquals("S2" to SpeakerConfidence.SUGGESTED, c.getValue("c2").speaker to c.getValue("c2").speakerConfidence)
        assertEquals(DubSpeakerResult(2, 2, 1, 1), again.result(dir, id))
        assertTrue(fs.exists(VideoTranscriber.jobDir(dir, id) + "/sample-c1.wav"), "a voice sample is cut once and kept")
        scope2.cancel()
    }

    /** A saved part that cannot be read fails the job instead of ending it as done without its answers. */
    @Test fun aDamagedSavedPartFailsTheJob() = runTest {
        setUp()
        busy += 2
        val (scope, r) = runner()
        val id = job.enqueue(r, dir, job.plan(dir)!!)
        advanceUntilIdle()
        assertEquals(listOf("p2"), jobs.load(id)!!.items)
        fs.writeDurably(VideoTranscriber.jobDir(dir, id) + "/p1.json", "{".encodeToByteArray())
        r.enqueue(jobs.load(id)!!)
        advanceUntilIdle()
        assertEquals(AiJobState.FAILED, jobs.load(id)!!.state)
        assertNull(job.result(dir, id), "not joined")
        assertNull(cues().getValue("c2").speaker, "no answer joins the project")
        scope.cancel()
    }

    @Test fun theModelAsksFirstAndSaysWhatWasFound() = runTest {
        setUp()
        val (scope, r) = runner()
        current.set(OpenProject(dir, project()))
        val model = DubSpeakersModel(session, job, r, scope)
        val open = session.open!!
        assertEquals(DubSpeakersSummary(1, 0, 4), model.summary(open, versions.read(dir, open.project.subtitles!!.current!!)!!))
        model.ask()
        val s = model.state.value
        assertEquals(dir, s.dir)
        assertEquals(2, s.confirm!!.parts.size)
        assertEquals(2, s.estimate!!.requests)
        assertTrue(asked.isEmpty(), "the confirm card sends nothing")
        model.start()
        advanceUntilIdle()
        assertEquals(UiText.DUB_SPEAKERS_DONE, model.state.value.notice?.key, "${model.state.value}")
        assertEquals(mapOf("n" to 2, "s" to 3, "u" to 1), model.state.value.notice!!.arguments)
        val unavailable = DubSpeakersModel(session, DubSpeakerJob(session, fs, null), r, scope)
        unavailable.ask()
        assertEquals(UiText.DUB_SPEAKERS_UNAVAILABLE, unavailable.state.value.notice?.key)
        scope.cancel()
    }

    @Test fun theSpanReaderAsksFfmpegForMonoSixteenKilohertzSamples() {
        val a = SpanPcm.args("/m.mp4", "/w/span.pcm", 1_500, 4_000)
        assertEquals(listOf("-ss", "1.500", "-t", "2.500"), a.subList(a.indexOf("-ss"), a.indexOf("-ss") + 4), "$a")
        assertTrue(a.containsAll(listOf("-ac", "1", "-ar", "16000", "pcm_s16le", "s16le")), "$a")
        assertEquals("/w/span.pcm", a.last())
    }
}
