package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubOriginal
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.model.SubtitlesTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.media.audio.DubMixer
import io.github.alalkipgen.autoflow.media.audio.SourceSound
import io.github.alalkipgen.autoflow.media.render.BurnFit
import io.github.alalkipgen.autoflow.media.render.BurnLength
import io.github.alalkipgen.autoflow.media.render.BurnSize
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RenderJob
import io.github.alalkipgen.autoflow.media.render.RenderQueue
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.platform.FileShare
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.export.RecapFrames
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.MediaTasks
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.put
import kotlin.test.*

/** Dub Export: pre-flight, the mix steps one after another, Lower / Mute, burn, .srt and .wav. */
@OptIn(ExperimentalCoroutinesApi::class)
class DubExportModelTest {
    private val FMT = "aformat=sample_rates=48000:channel_layouts=stereo"

    @BeforeTest fun setupDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @AfterTest fun resetDispatcher() { Dispatchers.resetMain() }

    /**
     * The export can enqueue from `Dispatchers.Default` while a screen test waits for `jobs.size`, so a job's state is
     * stored before the job is listed, and both are safe to read from the test's thread.
     */
    internal class Queue : RenderQueue {
        val jobs: MutableList<RenderJob> = java.util.Collections.synchronizedList(mutableListOf())
        val states: MutableMap<String, MutableStateFlow<RenderState>> = java.util.concurrent.ConcurrentHashMap()
        /** Set: the next enqueue throws this (the background queue could not take the step). */
        @Volatile var refuse: String? = null
        override fun enqueue(job: RenderJob): String = synchronized(this) {
            refuse?.let { refuse = null; throw IllegalStateException(it) }
            "job${jobs.size + 1}".also { states[it] = MutableStateFlow(RenderState.Queued); jobs += job }
        }
        override fun observe(id: String): Flow<RenderState> = states.getValue(id)
        override fun cancel(id: String) { states.getValue(id).value = RenderState.Cancelled }
        fun task(i: Int): MediaTaskJob = jobs[i].mediaTask!!
        fun done(i: Int) { states.getValue("job${i + 1}").value = RenderState.Done(MediaTaskJob.absolute(jobs[i].workDir, task(i).output), 1, 1, null) }
    }

    private class Share : FileShare {
        val calls = mutableListOf<String>()
        override val sharesFiles = true
        override fun open(path: String, mime: String): PlatformResult<Unit> { calls += "open $path"; return PlatformResult.Ok(Unit) }
        override fun share(path: String, mime: String, title: String): PlatformResult<Unit> = PlatformResult.Ok(Unit)
        override suspend fun saveToGallery(path: String, mime: String, displayName: String): PlatformResult<String> = PlatformResult.Ok(displayName)
        override fun openFolder(path: String): PlatformResult<Unit> = PlatformResult.Ok(Unit)
    }

    private val font: ByteArray = Base64.getMimeDecoder().decode(javaClass.getResourceAsStream("/fonts/NotoSansMyanmar-subset.ttf.b64")!!.readBytes())

    private inner class Fixture(takes: Boolean = true, withFont: Boolean = false,
        language: io.github.alalkipgen.autoflow.ui.i18n.UiLanguage = io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.ENGLISH, tasks: Boolean = true,
        removals: io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovals? = null,
        background: kotlin.coroutines.CoroutineContext = Dispatchers.Unconfined,
        config: io.github.alalkipgen.autoflow.core.config.ToolsConfig = io.github.alalkipgen.autoflow.core.config.ToolsConfig(),
        free: Long? = null) {
        val fs = InMemoryFileSystem(); val store = ProjectStore(fs); val current = CurrentProject()
        val dir = "/p/Dub film.autoflow"
        val session = ProjectSession(fs, store, ProjectIndex(fs, "/app/projects.json"), current)
        val settings = SettingsStore(fs, "/app/s.json")
        val queue = Queue(); val share = Share()
        val lock = VoiceLock("gemini", "tts-a", "Kore", "my")
        val doc = SubtitleDoc(source = "srt", nextId = 3, cues = listOf(
            SubtitleCue("c1", 1_000, 3_000, "We have to leave tonight.", textMy = "ဒီည ထွက်သွားရမယ်။"),
            SubtitleCue("c2", 4_000, 6_000, "Before the rain starts.", textMy = "မိုးမရွာခင် သွားရမယ်။")))
        init {
            val created = (store.create(dir, "Dub film", Mode.DUBBING) as CoreResult.Ok).value
            val art = ArtifactStore(fs, dir)
            val st = (art.put(CoreJson.encodeToString(SubtitleDoc.serializer(), doc).encodeToByteArray(), ArtifactKind.SUBTITLES, "json") as CoreResult.Ok).value.id
            val t = if (!takes) emptyMap() else doc.cues.associate { c ->
                val au = (art.put("RIFF-${c.id}".encodeToByteArray(), ArtifactKind.AUDIO, "wav") as CoreResult.Ok).value.id
                c.id to DubTake(au, DubRules.takeKey(c, Lexicon.EMPTY, lock, null), 1_500, leadMs = 80)
            }
            val tool = DubRules.approve(DubbingTool(lock = lock, takes = t), 65_000, 600_000, doc, 1)!!
            current.set(OpenProject(dir, (store.save(dir, created.copy(dubbing = tool, subtitles = SubtitlesTool(
                video = SourceVideo("source/movie.mp4", 9, 65_000, 1920, 1080, 25.0), current = st))) as CoreResult.Ok).value))
            if (withFont) { fs.createDirectories("/fonts"); fs.writeDurably("/fonts/noto.ttf", font); settings.update { it.copy(fontPaths = listOf("/fonts/noto.ttf")) } }
        }
        val libraryStore = io.github.alalkipgen.autoflow.core.library.LibraryStore(fs, "/app/library")
        val library = io.github.alalkipgen.autoflow.ui.library.LibraryModel(libraryStore, session, MainScope(), fs)
        val picker = io.github.alalkipgen.autoflow.ui.settings.FakePicker()
        private val modelFs = if (free == null) fs else object : io.github.alalkipgen.autoflow.core.io.FileSystem by fs {
            override fun freeBytes(path: String): Long? = free
        }
        val model = DubExportModel(session, modelFs, MediaTasks(queue.takeIf { tasks }, MainScope()), MainScope(), RecapFrames(session, settings, fs), share = share,
            uiLanguage = { language }, library = library, picker = picker, removals = removals, background = background, config = config)
        fun args(i: Int) = queue.task(i).args
        fun graph(i: Int) = args(i)[args(i).indexOf("-filter_complex") + 1]
    }

    /** The duck is padded (−0.15 s / +0.25 s) and Preflight has the coverage (no flag). */
    @Test fun theDuckIsPaddedAndPreflightHasCoverage() {
        val f = Fixture()
        f.model.setOriginalDuck(true)
        // c1 1 000 → 2 500 and c2 4 000 → 5 500, padded: 850 → 2 750 and 3 850 → 5 750 (1 100 ms apart: still two spans).
        assertEquals(listOf(io.github.alalkipgen.autoflow.core.dubbing.DubSpan(850, 2_750), io.github.alalkipgen.autoflow.core.dubbing.DubSpan(3_850, 5_750)),
            f.model.previewSpans(f.session.open, f.doc))
        // Each 2 s line is heard back up for 250 ms at its end: under the 300 ms limit.
        val r = f.model.coverage(f.session.open, f.doc)!!
        assertTrue(r.clean, r.toString()); assertEquals(emptyList(), r.leaks); assertEquals(2, r.voices); assertEquals(0, r.measured)
        // c1's take measured by AudioCheck (from .cache/audio-check/): the voice is placed by it; the duck stays the mix's.
        val takes = f.model.coverageTakes(f.session.open, f.doc)
        assertEquals(2, takes.size)
        io.github.alalkipgen.autoflow.core.audio.AudioCheckCache(f.fs, f.dir).put(io.github.alalkipgen.autoflow.core.audio.AudioCheckResult(takes[0].value,
            io.github.alalkipgen.autoflow.core.audio.AudioMetrics(1.68, leadSec = 0.08, tailSec = 0.6), emptyList()))
        val measured = f.model.coverage(f.session.open, f.doc)!!
        assertEquals(1, measured.measured)
        assertTrue(measured.clean, measured.toString())
    }

    /** Each speaker's voice is mixed and the quieter one is brought up to the project voice. */
    @Test fun twoVoicesAreMixedAtAnEvenLevel() {
        val puck = VoiceLock("gemini", "tts-a", "Puck", "my")
        fun wav(amp: Double) = io.github.alalkipgen.autoflow.media.audio.PcmWav.encode(24_000,
            FloatArray(24_000) { (amp * kotlin.math.sin(2 * kotlin.math.PI * 300 * it / 24_000)).toFloat() })
        run {
            val f = Fixture()
            val doc = f.doc.copy(cues = f.doc.cues.mapIndexed { i, c -> c.copy(speaker = "S${i + 1}") })
            val art = ArtifactStore(f.fs, f.dir)
            val loud = (art.put(wav(0.4), ArtifactKind.AUDIO, "wav") as CoreResult.Ok).value.id
            val quiet = (art.put(wav(0.16), ArtifactKind.AUDIO, "wav") as CoreResult.Ok).value.id
            f.session.update(f.dir, f.session.open!!.project.id) { p -> p.copy(dubbing = p.dubbing!!.copy(
                speakers = listOf(io.github.alalkipgen.autoflow.core.model.DubSpeaker("S1"), io.github.alalkipgen.autoflow.core.model.DubSpeaker("S2", voice = puck)),
                takes = mapOf("c1" to DubTake(loud, DubRules.takeKey(doc.cues[0], Lexicon.EMPTY, f.lock, null), 1_000),
                    "c2" to DubTake(quiet, DubRules.takeKey(doc.cues[1], Lexicon.EMPTY, puck, null), 1_000)))) }
            assertTrue(f.model.check(f.session.open, doc)!!.ok)
            f.model.start(doc)
            val g = f.graph(0)
            assertTrue("[0:a]aformat=sample_rates=48000:channel_layouts=stereo,atrim" in g, "the project voice is left as it is: $g")
            assertTrue("[1:a]aformat=sample_rates=48000:channel_layouts=stereo,volume=8dB,atrim" in g, "0.16 against 0.4: 8 dB up: $g")
        }
        // one voice (the fixture as it is): the command of before, no level change
        val one = Fixture()
        one.model.start(one.doc)
        assertFalse("volume" in one.graph(0))
    }

    /** Without the media tools the export says so in the owner's language (was an English-only text). */
    @Test fun noMediaToolsSaysSoInTheOwnersLanguage() {
        val f = Fixture(tasks = false)
        assertNull(f.model.start(f.doc))
        assertEquals(UiText.V3_DUB_CANNOT_MAKE, f.model.state.value.notice?.key)
        assertEquals("ဒီနေရာမှာ ဗီဒီယို ထုတ်လို့ မရပါ။", f.model.state.value.notice?.text(io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.BURMESE))
    }

    /** Stopped while a step runs, or a step the queue cannot take: Export comes back and says why. */
    @Test fun aStoppedOrRefusedExportGivesExportBack() {
        val f = Fixture()
        val job = assertNotNull(f.model.start(f.doc))
        assertTrue(f.model.state.value.busy)
        job.cancel()
        assertFalse(f.model.state.value.busy, "stopped while the first step runs")
        f.queue.refuse = "queue closed"
        f.model.start(f.doc)
        assertFalse(f.model.state.value.busy)
        assertEquals(UiNotice(UiText.RESULT_DETAIL, "detail" to "queue closed"), f.model.state.value.notice)
    }

    /** The Jobs / notification title of each step is in the owner's language (was always English). */
    @Test fun theJobsTitleIsInTheOwnersLanguage() {
        val f = Fixture(language = io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.BURMESE)
        f.model.start(f.doc)
        assertEquals("Dub film · ${UiText.DUB_EXPORT_MIXING.my}", f.queue.jobs.single().title)
        val en = Fixture()
        en.model.start(en.doc)
        assertEquals("Dub film · ${UiText.DUB_EXPORT_MIXING.en}", en.queue.jobs.single().title)
    }

    /** The checklist's "All {n} lines have a voice" counts the lines that are spoken. */
    @Test fun spokenLinesCountsTheLinesWithWords() {
        val f = Fixture()
        assertEquals(2, f.model.spokenLines(f.doc))
        assertEquals(1, f.model.spokenLines(f.doc.copy(cues = f.doc.cues + SubtitleCue("c3", 7_000, 8_000, "", textMy = "")).let { d ->
            d.copy(cues = d.cues.drop(1)) }))
    }

    @Test fun nothingStartsUntilEveryLineHasAVoice() {
        val f = Fixture(takes = false)
        assertEquals(listOf("c1", "c2"), f.model.check(f.current.state.value, f.doc)!!.noVoice)
        assertNull(f.model.start(f.doc))
        assertTrue(f.queue.jobs.isEmpty())
        assertEquals(UiText.DUB_EXPORT_NOT_READY, f.model.state.value.notice?.key)
    }

    /** Too little disk for the stages still to make: Export says both sizes in GB and queues nothing; enough disk starts. */
    @Test fun tooLittleDiskForTheStagesLeftStartsNothing() {
        val low = Fixture(free = 100_000_000)
        low.model.start(low.doc)
        assertTrue(low.queue.jobs.isEmpty())
        val notice = assertNotNull(low.model.state.value.notice)
        assertEquals(UiText.DUB_DISK_LOW, notice.key)
        assertTrue("0.1 GB" in notice.text(io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.ENGLISH), notice.toString())
        assertFalse(low.model.state.value.busy)
        val plenty = Fixture(free = 10_000_000_000)
        plenty.model.start(plenty.doc)
        assertEquals(listOf(DubMixer.STEM), plenty.queue.jobs.map { it.mediaTask!!.kind })
    }

    /** Export reads the takes and writes its files on the background context: start returns before any of it runs. */
    @Test fun theExportIsPreparedOffTheMainThread() {
        val later = ArrayDeque<Runnable>()
        val background = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { later += block }
        }
        val f = Fixture(background = background)
        assertNotNull(f.model.start(f.doc))
        assertTrue(f.model.state.value.busy, "Export cannot be pressed twice meanwhile")
        assertTrue(f.queue.jobs.isEmpty() && f.model.state.value.srt == null, "nothing read, written or queued yet")
        while (later.isNotEmpty()) later.removeFirst().run()
        assertEquals(listOf(DubMixer.STEM), f.queue.jobs.map { it.mediaTask!!.kind })
        assertEquals(4, f.model.state.value.total)
        assertNotNull(f.model.state.value.srt)
    }

    /** Stems left behind by a stop after their window's voice was made are deleted at the next export. */
    @Test fun stemsOfAMadeWindowAreDeletedAtTheNextExport() {
        val f = Fixture()
        val first = assertNotNull(f.model.start(f.doc))
        val stem = f.queue.task(0).output
        f.fs.writeDurably("${f.dir}/$stem", byteArrayOf(2)); f.queue.done(0)
        val voice = f.queue.task(1).output
        assertEquals(DubMixer.VOICE, f.queue.task(1).kind)
        f.fs.writeDurably("${f.dir}/$voice", byteArrayOf(3))
        // Stopped once the voice was written, before its stems were deleted: the next export finds both.
        first.cancel()
        assertFalse(f.model.state.value.busy)
        assertTrue(f.fs.exists("${f.dir}/$stem"))
        f.model.start(f.doc)
        assertFalse(f.fs.exists("${f.dir}/$stem"), "the made window's stems are deleted")
        assertTrue(f.fs.exists("${f.dir}/$voice"), "its voice stays")
    }

    /** A window whose voice is made is not made again, its stems go once it is, and parts of earlier lines are deleted. */
    @Test fun madeWindowsAreReusedAndOldPartsAreDeleted() {
        val f = Fixture()
        val parts = "${f.dir}/${DubMixer.PARTS_DIR}"
        f.fs.createDirectories(parts)
        for (name in listOf("stem-0000000000000000.wav", "voice-0000000000000000.wav", "voice-1111.part.wav")) f.fs.writeDurably("$parts/$name", byteArrayOf(1))
        f.model.start(f.doc)
        assertFalse(f.fs.exists("$parts/stem-0000000000000000.wav") || f.fs.exists("$parts/voice-0000000000000000.wav"), "parts of earlier lines are deleted")
        assertTrue(f.fs.exists("$parts/voice-1111.part.wav"), "a file still being written stays while the export runs")
        val stem = f.queue.task(0).output
        f.fs.writeDurably("${f.dir}/$stem", byteArrayOf(2)); f.queue.done(0)
        val voice = f.queue.task(1).output
        f.fs.writeDurably("${f.dir}/$voice", byteArrayOf(3)); f.queue.done(1)
        assertFalse(f.fs.exists("${f.dir}/$stem"), "a stem goes once its window is made")
        val list = f.args(2).let { it[it.indexOf("concat") + 2] }
        assertEquals("ffconcat version 1.0\nfile '${voice.substringAfterLast('/')}'\n", f.fs.read("${f.dir}/$list").decodeToString())
        val sound = f.queue.task(2).output
        f.fs.writeDurably("${f.dir}/$sound", byteArrayOf(4)); f.queue.done(2)
        f.queue.done(3)
        assertFalse(f.model.state.value.busy)
        assertFalse(f.fs.exists("$parts/voice-1111.part.wav"), "once the video is made, unfinished files go too")
        assertTrue(f.fs.exists("${f.dir}/$voice") && f.fs.exists("${f.dir}/$list") && f.fs.exists("${f.dir}/$sound"), "the voice and the sound are kept for the next export")
        // Export again (say, another caption size): the made window is not made again.
        f.model.start(f.doc)
        assertEquals(listOf(DubMixer.AUDIO), f.queue.jobs.drop(4).map { it.mediaTask!!.kind }, "a made sound is reused by the queue")
        assertEquals(2, f.model.state.value.total)
    }

    /** A long burned picture in pieces (here 30 s for a 65 s video): a stop keeps the made piece, Export again makes the rest. */
    @Test fun aLongBurnedPictureIsMadeInPiecesAndAStopKeepsTheMadeOnes() {
        val f = Fixture(withFont = true, config = io.github.alalkipgen.autoflow.core.config.ToolsConfig(
            dubbing = io.github.alalkipgen.autoflow.core.config.ToolsConfig.Dubbing(pictureSegmentMs = 30_000)))
        fun finish(i: Int) { f.fs.writeDurably("${f.dir}/${f.queue.task(i).output}", byteArrayOf(1)); f.queue.done(i) }
        fun kinds(from: Int) = f.queue.jobs.drop(from).map { it.mediaTask!!.kind }
        f.model.setBurn(true)
        f.model.start(f.doc)
        assertEquals(6, f.model.state.value.total, "stem, voice, sound, two pieces, video")
        (0..3).forEach(::finish)
        assertEquals(listOf(DubMixer.STEM, DubMixer.VOICE, DubMixer.AUDIO, DubMixer.PICTURE, DubMixer.PICTURE), kinds(0))
        assertFalse("-ss" in f.args(3))
        assertEquals("30.000", f.args(4)[f.args(4).indexOf("-ss") + 1], "the second piece starts at 30 s")
        assertEquals(UiText.DUB_EXPORT_PICTURE, stepText(DubMixer.PICTURE))
        val pieces = listOf(f.queue.task(3).output, f.queue.task(4).output)
        f.model.cancel()
        assertFalse(f.model.state.value.busy)

        f.model.start(f.doc)
        assertEquals(3, f.model.state.value.total, "the sound (made), the piece not made, the video")
        f.queue.done(5); finish(6)
        assertEquals(listOf(DubMixer.AUDIO, DubMixer.PICTURE, DubMixer.EXPORT), kinds(5))
        assertEquals(pieces[1], f.queue.task(6).output, "only the piece the stop left")
        val list = f.args(7).let { it[it.indexOf("concat") + 2] }
        assertEquals("ffconcat version 1.0\n" + pieces.zip(listOf("30.000", "35.000")).joinToString("") { (p, s) ->
            "file '${p.substringAfterLast('/')}'\ninpoint 0\nduration $s\n" }, f.fs.read("${f.dir}/$list").decodeToString())
        assertEquals(listOf("copy", "copy"), listOf(f.args(7)[f.args(7).indexOf("-c:v") + 1], f.args(7)[f.args(7).indexOf("-c:a") + 1]), "joined, never encoded again")
        val sound = f.queue.task(5).output
        val video = f.queue.task(7).output
        f.fs.writeDurably("${f.dir}/$video", byteArrayOf(2)); f.queue.done(7)
        assertFalse(f.model.state.value.busy)
        assertTrue((pieces + list).none { f.fs.exists("${f.dir}/$it") }, "the pieces go once the video is made")
        assertTrue(f.fs.exists("${f.dir}/$sound"), "the sound stays for another look")

        f.model.start(f.doc)
        f.queue.done(8)
        assertEquals(listOf(DubMixer.AUDIO, DubMixer.EXPORT), kinds(8), "a made video makes no piece again")
        assertEquals(2, f.model.state.value.total)
    }

    @Test fun stemsThenVoiceThenTheVideoOneAfterAnotherWithTheOriginalLowered() {
        val f = Fixture()
        assertTrue(f.model.check(f.current.state.value, f.doc)!!.ok)
        f.model.start(f.doc)
        assertEquals(listOf(DubMixer.STEM), f.queue.jobs.map { it.mediaTask!!.kind }, "the next step waits for this one")
        assertEquals(4, f.model.state.value.total)
        assertTrue(f.args(0).filter { it.startsWith("artifacts/au_") }.size == 2, "both takes from the project's artifacts")
        assertTrue("atrim=start=0.080" in f.graph(0), "the lead silence is skipped")
        f.queue.done(0)
        assertEquals(DubMixer.VOICE, f.queue.task(1).kind)
        assertEquals(listOf(f.queue.task(0).output), f.args(1).filterIndexed { i, _ -> i > 0 && f.args(1)[i - 1] == "-i" })
        f.queue.done(1)
        val sound = f.queue.task(2)
        assertEquals(DubMixer.AUDIO, sound.kind)
        assertTrue("volume=0.15" in f.graph(2), "Lower 15 %")
        assertTrue(sound.output.startsWith(DubMixer.PARTS_DIR + "/audio-") && sound.output.endsWith(".m4a"), sound.output)
        f.queue.done(2)
        val export = f.queue.task(3)
        assertEquals(DubMixer.EXPORT, export.kind)
        assertEquals(listOf("source/movie.mp4", sound.output), export.args.filterIndexed { i, _ -> i > 0 && export.args[i - 1] == "-i" })
        assertTrue("copy" in f.args(3) && "-filter_complex" !in f.args(3), "the picture and the sound copied")
        assertEquals("source/movie.mp4", export.syncSource, "the drift probes hear the original under the dub")
        assertTrue(export.output.startsWith("exports/Dub-film-my-") && "-dub-" in export.output && export.output.endsWith(".mp4"), export.output)
        assertNull(f.model.done())
        f.queue.done(3)
        assertEquals("${f.dir}/${export.output}", f.model.done())
        assertFalse(f.model.state.value.busy)
        val srt = f.fs.read(f.model.state.value.srt!!).decodeToString()
        assertTrue("ဒီည ထွက်သွားရမယ်။" in srt && "leave" !in srt, "the .srt is the Burmese subtitle text")
        f.model.open()
        assertEquals(listOf("open ${f.dir}/${export.output}"), f.share.calls)
    }

    /** Remove runs voice removal first and plays its music & effects at full; where it cannot, Lower 15 % and why. */
    @Test fun removeTheOriginalVoicesRunsVoiceRemovalFirstOrLowersAndSaysWhy() = kotlinx.coroutines.runBlocking {
        val sha = "b".repeat(64)
        val catalog = io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog(models = listOf(
            io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel("spleeter", io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.SEPARATION, files = listOf(
                io.github.alalkipgen.autoflow.core.ondevice.ModelFile("vocals.int8.onnx", "https://x/v", 4, sha),
                io.github.alalkipgen.autoflow.core.ondevice.ModelFile("accompaniment.int8.onnx", "https://x/a", 4, sha))),
            io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel("uvr", io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.SEPARATION,
                files = listOf(io.github.alalkipgen.autoflow.core.ondevice.ModelFile("UVR_MDXNET_9482.onnx", "https://x/u", 6, sha))),
            io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel("vad", io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.VAD,
                files = listOf(io.github.alalkipgen.autoflow.core.ondevice.ModelFile("silero_vad.onnx", "https://x/s", 2, sha)))))
        val modelFs = InMemoryFileSystem()
        val files = object : io.github.alalkipgen.autoflow.core.ondevice.ModelFiles {
            override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): io.github.alalkipgen.autoflow.core.ondevice.ModelFetch {
                modelFs.writeDurably(to, ByteArray(bytes.toInt())); progress(bytes); return io.github.alalkipgen.autoflow.core.ondevice.ModelFetch.Done
            }
            override fun deleteDir(dir: String) = true
        }
        var free: Long? = 8L shl 30
        val removals = io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovals(io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore(modelFs, "/app/models", files),
            { catalog }, { free }, MainScope())
        val f = Fixture(removals = removals)
        val open = f.current.state.value!!
        f.session.update(open.dir, open.project.id) { p -> p.copy(dubbing = p.dubbing!!.copy(original = DubOriginal(DubOriginal.REMOVE, 1.0))) }

        // not downloaded yet: the original at 15 %, and the step says why
        f.model.start(f.doc)
        assertEquals(DubMixer.STEM, f.queue.task(0).kind)
        assertEquals(4, f.model.state.value.total)
        assertEquals(UiText.DUB_REMOVE_NO_MODELS, f.model.state.value.removeFallback?.key)
        f.queue.done(0); f.queue.done(1)
        assertTrue("[0:a]${SourceSound.ALIGN},$FMT,volume=0.15[orig]" in f.graph(2), f.graph(2))
        f.queue.done(2); f.queue.done(3)

        removals.download()!!.join()
        assertEquals(io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovalStatus.Ready, removals.status.value)
        f.model.start(f.doc)
        val removal = f.queue.task(4)
        assertEquals(io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob.KIND, removal.kind, "voice removal runs first")
        assertEquals("source/movie.mp4", io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob.parse(removal.args)!!.source)
        assertEquals(5, f.model.state.value.total)
        assertNull(f.model.state.value.removeFallback)
        f.queue.done(4); f.queue.done(5); f.queue.done(6)
        val sound = f.queue.task(7)
        assertEquals(DubMixer.AUDIO, sound.kind)
        val list = sound.args[sound.args.indexOf("concat") + 2]
        assertTrue(list.startsWith(DubMixer.PARTS_DIR + "/voice-") && list.endsWith(".ffconcat"), list)
        assertEquals(listOf(list, removal.output), sound.args.filterIndexed { i, _ -> i > 0 && sound.args[i - 1] == "-i" }, "not the video's own sound")
        assertTrue("[1:a]$FMT,atrim=duration=65.000,asetpts=PTS-STARTPTS,volume=1[orig]" in f.graph(7), f.graph(7))
        f.queue.done(7)
        val export = f.queue.task(8)
        assertEquals(DubMixer.EXPORT, export.kind)
        f.queue.done(8)
        assertEquals("${f.dir}/${export.output}", f.model.done())
        assertEquals(0.15f, f.model.previewOriginal(f.current.state.value), "the preview plays the original lowered")

        // too little free memory now: lowered again, with the numbers
        free = 1_000_000_000L
        f.model.start(f.doc)
        assertEquals(DubMixer.STEM, f.queue.task(9).kind)
        val why = assertNotNull(f.model.state.value.removeFallback)
        assertEquals(UiText.DUB_REMOVE_LOW_MEMORY, why.key)
        assertTrue("1.0 GB" in why.text(io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.ENGLISH), why.text(io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.ENGLISH))
    }

    @Test fun muteBurnAndWavAndAFailedStepStopsTheRest() {
        val f = Fixture(withFont = true)
        val open = f.current.state.value!!
        f.session.update(open.dir, open.project.id) { p -> p.copy(dubbing = p.dubbing!!.copy(original = DubOriginal(DubOriginal.MUTE, 0.0))) }
        f.model.setBurn(true)
        assertTrue(f.current.state.value!!.project.dubbing!!.burnSubtitles)
        assertTrue(DubRules.isApproved(f.current.state.value!!.project.dubbing, f.doc), "options never touch the approval")
        f.model.setWav(true)
        f.model.start(f.doc)
        assertEquals(5, f.model.state.value.total, "stem, voice, the kept .wav, sound, video")
        f.queue.done(0)
        f.queue.states.getValue("job2").value = RenderState.Failed("ffmpeg failed (exit 1)")
        assertEquals(2, f.queue.jobs.size, "a failed step stops the chain")
        assertFalse(f.model.state.value.busy)
        f.model.start(f.doc) // Export again: the same tasks (finished files are reused by the queue)
        assertEquals(f.queue.task(0), f.queue.task(2))
        f.queue.done(2); f.queue.done(3)
        val kept = f.queue.task(4)
        assertTrue(kept.output.startsWith("exports/") && "-voice-" in kept.output && kept.output.endsWith(".wav"))
        f.queue.done(4)
        assertEquals(DubMixer.wavArgs(f.args(5).let { it[it.indexOf("concat") + 2] }), kept.args, "the kept .wav is the voice the video reads")
        assertTrue("volume" !in f.graph(5), "Mute = only the voice")
        f.queue.done(5)
        val g = f.graph(6)
        assertTrue(g.startsWith("[0:v]ass=") && "libx264" in f.args(6), "burned")
        assertNull(f.queue.task(6).syncSource, "a muted original has nothing to compare")
        assertTrue(f.fs.exists("${f.dir}/.cache/burn/" + g.substringAfter("filename=.cache/burn/").substringBefore(":")))
    }

    /** Owner, 2026-11-21: a landscape dub burns 1 short line by default; size, lines and length are chosen, each its own video. */
    @Test fun burnedSubtitlesFitTheFrameAndTheChoiceNamesTheVideo() {
        val f = Fixture(withFont = true)
        f.model.setBurn(true)
        assertEquals(BurnFit(1, BurnLength.SHORT), f.model.fit(), "1920×1080 → 1 short line")
        fun assOf(i: Int): Pair<String, String> {
            val name = f.graph(i).substringAfter("filename=").substringBefore(":fontsdir")
            return name to f.fs.read("${f.dir}/$name").decodeToString()
        }
        f.model.start(f.doc); f.queue.done(0); f.queue.done(1); f.queue.done(2)
        val (oneName, one) = assOf(3)
        assertTrue(oneName.endsWith("-dub-medium-1l-short.ass"), oneName)
        assertTrue(one.lines().filter { it.startsWith("Dialogue:") }.none { "\\N" in it }, "one line at a time")
        f.queue.done(3)
        f.model.setSize(BurnSize.SMALL)
        f.model.setFit(BurnFit(2, BurnLength.LONG))
        assertEquals(BurnFit(2, BurnLength.LONG), f.model.fit())
        f.model.start(f.doc)
        f.queue.done(4); f.queue.done(5); f.queue.done(6)
        val (twoName, _) = assOf(7)
        assertTrue(twoName.endsWith("-dub-small-2l-long.ass"), twoName)
        assertTrue(f.queue.task(7).output != f.queue.task(3).output, "another choice makes another video")
        assertEquals(io.github.alalkipgen.autoflow.core.recap.CaptionSize.S, f.session.open!!.project.dubbing!!.captionStyle.size,
            "the choice stays in the project")
    }

    @Test fun burningWithoutABurmeseFontSaysSo() {
        val f = Fixture()
        f.model.setBurn(true)
        assertNull(f.model.start(f.doc))
        assertTrue(f.queue.jobs.isEmpty())
        assertEquals(UiText.DUB_BURN_NO_FONT, f.model.state.value.notice?.key)
    }

    /** The boxes are saved in the project, the subtitles sit on the bottom box, and the export draws boxes then subtitles. */
    @Test fun boxesAreSavedPreviewedAndDrawnUnderTheSubtitles() {
        val f = Fixture(withFont = true)
        f.model.toggleBox(io.github.alalkipgen.autoflow.core.model.DubMaskKind.BOTTOM)
        f.model.toggleBox(io.github.alalkipgen.autoflow.core.model.DubMaskKind.CUSTOM)
        assertEquals(1, f.model.state.value.box, "a new box is picked")
        f.model.fillBox(1, "#ffffff")
        f.model.setBlurStrength(io.github.alalkipgen.autoflow.core.recap.MaskStrength.LIGHT)
        val tool = f.session.open!!.project.dubbing!!
        assertEquals(listOf(io.github.alalkipgen.autoflow.core.model.DubMaskKind.BOTTOM, io.github.alalkipgen.autoflow.core.model.DubMaskKind.CUSTOM),
            tool.masks.map { it.kind })
        assertEquals(listOf(null, "#FFFFFF"), tool.masks.map { it.fill })
        // Without subtitles the boxes alone make a new mp4 (the picture is no longer copied).
        f.model.start(f.doc); f.queue.done(0); f.queue.done(1); f.queue.done(2)
        val plain = f.graph(3)
        assertTrue(plain.startsWith("[0:v]split[dm0a][dm0b];") && "gblur=sigma=12[dm0c]" in plain && "color=0xFFFFFF@1:t=fill[dm1]" in plain &&
            plain.endsWith("[dm1]null[vout]"), plain)
        assertTrue(f.queue.task(3).output.endsWith(".mp4") && "libx264" in f.args(3) && "0:v:0" !in f.args(3))
        f.queue.done(3)
        f.model.setBurn(true)
        assertTrue(f.model.previewCaptions(f.session.open, f.doc).all { o -> o.centerY?.let { kotlin.math.abs(it - .885f) < 1e-4f } == true },
            "the subtitles sit on the bottom box")
        f.model.start(f.doc); f.queue.done(4); f.queue.done(5); f.queue.done(6)
        val burned = f.graph(7)
        assertTrue(Regex("\\[dm1\\]ass=filename=[^;]*-y885\\.ass:fontsdir=[^;]*\\[vout\\]$").containsMatchIn(burned), burned)
        f.queue.done(7)
        f.model.setCaptionsOnBox(false)
        assertTrue(f.model.previewCaptions(f.session.open, f.doc).all { it.centerY == null }, "the usual place")
        f.model.removeBox(0); f.model.removeBox(0)
        assertEquals(emptyList(), f.model.masks())
        assertNull(f.model.state.value.box)
    }

    /**
     * Set watermark… copies the image into the project under a name made from its bytes (a new image = a new
     * video); a Brand Kit's watermark or logo image can be used instead (only the image, and the kit's width). The export
     * reads it as input 2 and draws it over the boxes, under the subtitles; a missing image stops it with a notice.
     */
    @Test fun watermarkIsSetFromAFileOrABrandKitAndDrawnOverTheBoxes() {
        val f = Fixture(withFont = true)
        val hex = io.github.alalkipgen.autoflow.core.hash.Sha256::hex
        val png = byteArrayOf(1, 2, 3, 4)
        f.fs.createDirectories("/pick"); f.fs.writeDurably("/pick/Logo.PNG", png)
        f.picker.files = listOf("/pick/Logo.PNG")
        assertNull(f.model.watermark())
        f.model.importWatermark()
        assertTrue(f.model.state.value.markOk, "${f.model.state.value.markNotice}")
        val mark = f.model.watermark()!!
        assertEquals(io.github.alalkipgen.autoflow.core.model.DubWatermark("library/watermark-${hex(png).take(12)}.png"), mark)
        assertContentEquals(png, f.fs.read("${f.dir}/${mark.file}"))
        assertContentEquals(png, f.model.watermarkBytes(f.session.open))
        f.model.setWatermarkWidth(80); f.model.setWatermarkAnchor(io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor.TOP_LEFT)
        assertEquals(55, f.model.watermark()!!.widthPercent, "at most 55 % (Recap's limit)")
        // The export: the image is input 2, 55 % of 1920 = 1056 px, over the top strip, under the subtitles.
        f.model.toggleBox(io.github.alalkipgen.autoflow.core.model.DubMaskKind.TOP)
        f.model.setBurn(true)
        f.model.start(f.doc); f.queue.done(0); f.queue.done(1); f.queue.done(2)
        val args = f.args(3)
        assertEquals(mark.file, args[args.indexOf("-filter_complex") - 1])
        assertEquals(3, args.count { it == "-i" })
        val g = f.graph(3)
        assertTrue(g.startsWith("[0:v]split[dm0a][dm0b];") && "[2:v]scale=1056:-2,format=yuva420p,colorchannelmixer=aa=0.75[dwi];" +
            "[dm0][dwi]overlay=x=main_w*0.02:y=main_h*0.02[dw];[dw]ass=" in g, g)
        f.queue.done(3)
        // A Brand Kit's watermark, then its logo: only the image (and the kit's width for its watermark).
        f.fs.createDirectories("/app/library/files")
        f.fs.writeDurably("/app/library/files/bk_w.png", byteArrayOf(9, 9)); f.fs.writeDurably("/app/library/files/bk_l.jpg", byteArrayOf(7))
        f.libraryStore.save(f.libraryStore.load().copy(brandKits = listOf(io.github.alalkipgen.autoflow.core.library.BrandKit("bk1", "Studio",
            logo = "files/bk_l.jpg", watermark = "files/bk_w.png", watermarkWidthPercent = 13))))
        f.library.refresh()
        assertEquals(listOf(DubKitImage("bk1", "Studio", false), DubKitImage("bk1", "Studio", true)), f.model.kitImages())
        f.model.useKitImage("bk1", logo = false)
        assertTrue(f.model.state.value.markOk, "${f.model.state.value.markNotice}")
        assertEquals(io.github.alalkipgen.autoflow.core.model.DubWatermark("library/watermark-${hex(byteArrayOf(9, 9)).take(12)}.png",
            io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor.TOP_LEFT, 13), f.model.watermark())
        f.model.useKitImage("bk1", logo = true)
        assertEquals(io.github.alalkipgen.autoflow.core.model.DubWatermark("library/watermark-${hex(byteArrayOf(7)).take(12)}.jpg",
            io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor.TOP_LEFT, 13), f.model.watermark(), "a logo keeps the width and place")
        assertEquals(DubbingTool.DEFAULT_CAPTIONS, f.model.style(), "the kit is not applied")
        f.model.start(f.doc); f.queue.done(4); f.queue.done(5); f.queue.done(6)
        assertNotEquals(f.queue.task(3).output, f.queue.task(7).output, "another image, another video")
        f.queue.done(7)
        // The image is gone: the export says so instead of failing in FFmpeg.
        f.session.update(f.dir, f.session.open!!.project.id) { p -> p.copy(dubbing = p.dubbing!!.copy(watermark = mark.copy(file = "library/gone.png"))) }
        assertNull(f.model.start(f.doc))
        assertEquals(UiText.DUB_WATERMARK_MISSING, f.model.state.value.notice?.key)
        f.model.removeWatermark()
        assertNull(f.model.watermark())
        assertNull(f.model.state.value.markNotice)
        f.picker.unsupported = true
        f.model.importWatermark()
        assertEquals(UiText.CHOOSE_FILES_UNAVAILABLE, f.model.state.value.markNotice?.key)
    }

    /**
     * The original can come back up between lines, and background music (a file or the Library's) is copied into the
     * project, looped under the dub and lowered while the voice speaks — the preview follows the same spans as the export.
     */
    @Test fun soundDucksTheOriginalAndAddsMusicFromAFileOrTheLibrary() {
        val f = Fixture()
        val hex = io.github.alalkipgen.autoflow.core.hash.Sha256::hex
        val open = { f.session.open }
        // the takes are 1 500 ms from each line: c1 1 000 → 2 500, c2 4 000 → 5 500, padded −150 / +250 ms:
        // 850 → 2 750 and 3 850 → 5 750 (1 100 ms apart: two spans)
        assertEquals(emptyList(), f.model.previewSpans(open(), f.doc), "nothing ducks yet")
        assertEquals(0.15f, f.model.previewOriginalAt(open(), emptyList(), 3_200))
        f.model.setOriginalDuck(true)
        assertTrue(f.session.open!!.project.dubbing!!.original.duck)
        val spans = f.model.previewSpans(open(), f.doc)
        assertEquals(listOf(io.github.alalkipgen.autoflow.core.dubbing.DubSpan(850, 2_750), io.github.alalkipgen.autoflow.core.dubbing.DubSpan(3_850, 5_750)), spans)
        assertEquals(1f, f.model.previewOriginalAt(open(), spans, 3_200), "between lines: back up")
        assertEquals(0.15f, f.model.previewOriginalAt(open(), spans, 1_500), 1e-6f, "under the voice: 15 %")
        f.model.start(f.doc); f.queue.done(0); f.queue.done(1)
        assertTrue("volume='1-0.85*min(1,if(lt(t,3.550),clip(min((t-0.550)/0.300,(3.050-t)/0.300),0,1),clip(min((t-3.550)/0.300,(6.050-t)/0.300),0,1)))':eval=frame[orig]" in f.graph(2), f.graph(2))
        assertEquals(2, f.args(2).count { it == "-i" }, "no music input yet")
        f.queue.done(2); f.queue.done(3)

        // Add music… copies the chosen file under a name made from its bytes, at Medium, lowered under the voice.
        val tune = byteArrayOf(5, 6, 7)
        f.fs.createDirectories("/pick"); f.fs.writeDurably("/pick/Calm Tune.MP3", tune)
        f.picker.files = listOf("/pick/Calm Tune.MP3")
        f.model.importMusic()
        assertTrue(f.model.state.value.soundOk, "${f.model.state.value.soundNotice}")
        val music = f.model.music()!!
        assertEquals(io.github.alalkipgen.autoflow.core.model.DubMusic("library/music-${hex(tune).take(12)}.mp3", "Calm Tune.MP3", 0.18, true), music)
        assertContentEquals(tune, f.fs.read("${f.dir}/${music.file}"))
        assertEquals("${f.dir}/${music.file}", f.model.previewMusicFile(open()))
        assertEquals(0.18f, f.model.previewMusicAt(open(), spans, 3_200), 1e-6f)
        assertEquals(0.063f, f.model.previewMusicAt(open(), spans, 1_500), 1e-6f)
        f.model.setMusicVolume(0.3)
        f.model.start(f.doc); f.queue.done(4); f.queue.done(5)
        val args = f.args(6)
        assertEquals(listOf("-stream_loop", "-1", "-i", music.file), args.subList(args.indexOf("-filter_complex") - 4, args.indexOf("-filter_complex")))
        assertTrue("[2:a]aformat=sample_rates=48000:channel_layouts=stereo,atrim=duration=65.000,asetpts=PTS-STARTPTS,volume='0.3-0.195*min(1," in f.graph(6), f.graph(6))
        assertTrue(f.graph(6).endsWith("[orig][dub][bgm]amix=inputs=3:duration=longest:normalize=0[aout]"))
        f.queue.done(6)
        assertNotEquals(f.queue.task(3).output, f.queue.task(7).output, "music makes another video")
        f.queue.done(7)
        // Not lowered under the voice, the original kept at 15 % throughout: constant levels.
        f.model.setMusicDuck(false); f.model.setOriginalDuck(false)
        assertEquals(emptyList(), f.model.previewSpans(open(), f.doc))
        assertEquals(0.3f, f.model.previewMusicAt(open(), emptyList(), 1_500), 1e-6f)
        f.model.start(f.doc); f.queue.done(8); f.queue.done(9)
        assertTrue("[0:a]${SourceSound.ALIGN},aformat=sample_rates=48000:channel_layouts=stereo,volume=0.15[orig]" in f.graph(10) && ",volume=0.3,afade=t=in:st=0:d=1.500," in f.graph(10), f.graph(10))
        f.queue.done(10); f.queue.done(11)

        // From the Library: its file is copied in (the name it has there), keeping the volume and ducking chosen.
        f.fs.createDirectories("/app/library/files"); f.fs.writeDurably("/app/library/files/m1.m4a", byteArrayOf(8, 8))
        f.libraryStore.save(f.libraryStore.load().copy(music = listOf(io.github.alalkipgen.autoflow.core.library.MusicItem("m1", "Rain", "files/m1.m4a", 30_000))))
        f.library.refresh()
        assertEquals(listOf("m1"), f.model.libraryMusic().map { it.id })
        f.model.useLibraryMusic("m1")
        assertEquals(io.github.alalkipgen.autoflow.core.model.DubMusic("library/music-${hex(byteArrayOf(8, 8)).take(12)}.m4a", "Rain", 0.3, false), f.model.music())
        // The file is gone: the export says so instead of failing in FFmpeg.
        f.session.update(f.dir, f.session.open!!.project.id) { p -> p.copy(dubbing = p.dubbing!!.copy(music = p.dubbing!!.music!!.copy(file = "library/music-gone.m4a"))) }
        assertNull(f.model.previewMusicFile(open()))
        assertNull(f.model.start(f.doc))
        assertEquals(UiText.DUB_MUSIC_MISSING, f.model.state.value.notice?.key)
        f.model.removeMusic()
        assertNull(f.model.music())
        assertNull(f.model.state.value.soundNotice)
        // Mute: the original is silent in the preview whatever the ducking.
        f.session.update(f.dir, f.session.open!!.project.id) { p -> p.copy(dubbing = p.dubbing!!.copy(original = DubOriginal(DubOriginal.MUTE, 0.0, duck = true))) }
        assertEquals(0f, f.model.previewOriginalAt(open(), spans, 3_200))
        f.picker.unsupported = true
        f.model.importMusic()
        assertEquals(UiText.CHOOSE_FILES_UNAVAILABLE, f.model.state.value.soundNotice?.key)
    }

    /** 720p scales the finished picture (a new mp4); 1080p of a 1080p video keeps it as it is (the picture copied). */
    @Test fun aSmallerVideoSizeScalesThePictureAndNeverEnlargesIt() {
        val f = Fixture()
        assertEquals(0, f.model.videoSize())
        assertNull(f.model.outSize())
        f.model.setVideoSize(1080)
        assertEquals(1080, f.session.open!!.project.dubbing!!.size)
        assertNull(f.model.outSize(), "1080p of a 1920 × 1080 video = its own size")
        f.model.start(f.doc); f.queue.done(0); f.queue.done(1); f.queue.done(2)
        assertTrue("copy" in f.args(3) && "-filter_complex" !in f.args(3), "nothing drawn, not smaller: the picture copied")
        f.queue.done(3)
        f.model.setVideoSize(720)
        assertEquals(1280 to 720, f.model.outSize())
        f.model.start(f.doc); f.queue.done(4); f.queue.done(5); f.queue.done(6)
        assertTrue(f.graph(7) == "[0:v]scale=1280:720[vout]" && "libx264" in f.args(7), f.graph(7))
        assertTrue(f.queue.task(7).output.endsWith(".mp4"))
        assertNotEquals(f.queue.task(3).output, f.queue.task(7).output, "another size, another video")
        f.queue.done(7)
        f.model.setVideoSize(480)
        assertEquals(0, f.model.videoSize(), "only Original / 1080p / 720p")
    }

    /**
     * A Brand Kit sets its caption style and its watermark (else its logo) image, at its width, in one tap; this
     * look (caption style + watermark) is saved as a Brand Kit Movie Recap can use too.
     */
    @Test fun brandKitAppliesCaptionsAndWatermarkInOneTapAndSavesThisLook() {
        val f = Fixture(withFont = true)
        val hex = io.github.alalkipgen.autoflow.core.hash.Sha256::hex
        val look = DubbingTool.DEFAULT_CAPTIONS.copy(size = io.github.alalkipgen.autoflow.core.recap.CaptionSize.L, box = false, strokeWidth = 3)
        f.fs.createDirectories("/app/library/files")
        f.fs.writeDurably("/app/library/files/bk_w.png", byteArrayOf(9, 9)); f.fs.writeDurably("/app/library/files/bk_l.jpg", byteArrayOf(7))
        f.libraryStore.save(f.libraryStore.load().copy(brandKits = listOf(
            io.github.alalkipgen.autoflow.core.library.BrandKit("bk1", "Studio", logo = "files/bk_l.jpg", watermark = "files/bk_w.png",
                captionStyle = CoreJson.encodeToString(io.github.alalkipgen.autoflow.core.recap.CaptionStyle.serializer(), look), watermarkWidthPercent = 13),
            io.github.alalkipgen.autoflow.core.library.BrandKit("bk2", "Logo only", logo = "files/bk_l.jpg"),
            io.github.alalkipgen.autoflow.core.library.BrandKit("bk3", "Colours", colours = listOf("#112233")))))
        f.library.refresh()
        assertEquals(listOf(DubKit("bk1", "Studio", true, true, false), DubKit("bk2", "Logo only", false, true, true), DubKit("bk3", "Colours", false, false, false)),
            f.model.kits())
        // One tap: the caption style and the kit's watermark (not its logo) at the kit's width; subtitles are off, so it says so.
        f.model.applyKit("bk1")
        assertEquals(look, f.model.style())
        assertEquals(io.github.alalkipgen.autoflow.core.model.DubWatermark("library/watermark-${hex(byteArrayOf(9, 9)).take(12)}.png",
            io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor.BOTTOM_RIGHT, 13), f.model.watermark())
        assertContentEquals(byteArrayOf(9, 9), f.fs.read("${f.dir}/${f.model.watermark()!!.file}"))
        assertEquals(UiText.DUB_KIT_APPLIED_SUBS_OFF, f.model.state.value.kitNotice?.key)
        assertEquals("Caption style · Watermark", (f.model.state.value.kitNotice!!.arguments["what"] as io.github.alalkipgen.autoflow.ui.i18n.UiNotice).text(io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.ENGLISH))
        assertTrue(f.model.state.value.kitOk)
        // A logo-only kit: its logo becomes the watermark, the place and width chosen are kept, the caption style stays.
        f.model.setWatermarkAnchor(io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor.TOP_LEFT)
        f.model.setBurn(true)
        f.model.applyKit("bk2")
        assertEquals(io.github.alalkipgen.autoflow.core.model.DubWatermark("library/watermark-${hex(byteArrayOf(7)).take(12)}.jpg",
            io.github.alalkipgen.autoflow.core.recap.WatermarkAnchor.TOP_LEFT, 13), f.model.watermark())
        assertEquals(look, f.model.style())
        assertEquals(UiText.DUB_KIT_APPLIED, f.model.state.value.kitNotice?.key)
        // Nothing usable here: said, nothing changed.
        f.model.applyKit("bk3")
        assertEquals(UiText.DUB_KIT_NOTHING, f.model.state.value.kitNotice?.key)
        assertFalse(f.model.state.value.kitOk)
        assertEquals("library/watermark-${hex(byteArrayOf(7)).take(12)}.jpg", f.model.watermark()!!.file)
        // The burn uses what the kit set.
        f.model.start(f.doc); f.queue.done(0); f.queue.done(1); f.queue.done(2)
        assertEquals(f.model.watermark()!!.file, f.args(3)[f.args(3).indexOf("-filter_complex") - 1])
        f.queue.done(3)
        // Save this look as a Brand Kit…: the caption style and the watermark image with its width, in the Library.
        f.model.saveKit("My dub look")
        assertTrue(f.model.state.value.kitOk, "${f.model.state.value.kitNotice}")
        val saved = f.libraryStore.load().brandKits.last()
        assertEquals("My dub look", saved.name)
        assertEquals(look, CoreJson.decodeFromString(io.github.alalkipgen.autoflow.core.recap.CaptionStyle.serializer(), saved.captionStyle!!))
        assertContentEquals(byteArrayOf(7), f.fs.read(f.library.assetPath(saved.watermark!!)))
        assertEquals(13, saved.watermarkWidthPercent)
        assertEquals(DubKit(saved.id, "My dub look", true, true, false), f.model.kits().last())
        f.model.saveKit(" ")
        assertEquals(UiText.V3_LIBRARY_NAME_REQUIRED, f.model.state.value.kitNotice?.key)
    }

    /**
     * The caption style is saved in the project, the preview shows the overlays the burn writes, and each look /
     * size is its own video; the default keeps the boxed white Medium and its old name.
     */
    @Test fun captionStyleIsSavedPreviewedAndBurned() {
        val f = Fixture(withFont = true)
        f.model.setBurn(true)
        assertEquals(DubbingTool.DEFAULT_CAPTIONS, f.model.style())
        assertTrue(f.model.previewCaptions(f.session.open, f.doc).all { it.box && it.color == "#FFFFFF" && it.strokeWidth == 0 })
        f.model.setCaptionStyle { it.copy(colour = "#FFE14D", box = false, strokeWidth = 6, strokeColour = "#FF4444") }
        val saved = f.session.open!!.project.dubbing!!.captionStyle
        assertEquals(io.github.alalkipgen.autoflow.core.recap.CaptionStyle(colour = "#FFE14D", strokeWidth = 6, strokeColour = "#FF4444"), saved)
        val preview = f.model.previewCaptions(f.session.open, f.doc)
        assertTrue(preview.isNotEmpty() && preview.all { !it.box && it.color == "#FFE14D" && it.strokeWidth == 6 && it.strokeColour == "#FF4444" })
        f.model.start(f.doc); f.queue.done(0); f.queue.done(1); f.queue.done(2)
        val name = f.graph(3).substringAfter("filename=").substringBefore(":fontsdir")
        assertTrue(Regex(".*-dub-medium-1l-short-[0-9a-f]{8}\\.ass").matches(name), name)
        val ass = f.fs.read("${f.dir}/$name").decodeToString()
        assertTrue("&H004DE1FF" in ass && "&H004444FF" in ass, ass)
        // Each part's text (a boxed part also has its one box drawn under it).
        assertEquals(preview.size, ass.lines().count { it.startsWith("Dialogue:") && "\\p1}" !in it }, "the preview shows every part the burn draws")
        f.queue.done(3)
        f.model.setCustomSize(1.4f)
        assertEquals(1.4f, f.model.style().customSizeFactor)
        f.model.start(f.doc); f.queue.done(4); f.queue.done(5); f.queue.done(6)
        val big = f.graph(7).substringAfter("filename=").substringBefore(":fontsdir")
        assertTrue(big.contains("-dub-x1.4-1l-short-"), big)
        assertTrue(f.queue.task(7).output != f.queue.task(3).output, "another size makes another video")
        f.queue.done(7)
        f.model.setSize(BurnSize.LARGE)
        assertEquals(null, f.model.style().customSizeFactor)
        f.model.setCustomColour("12ab34"); assertEquals("#12AB34", f.model.style().customColour)
        f.model.setCustomColour("zz"); assertEquals(null, f.model.style().customColour)
        f.model.setCustomSize(9f); assertEquals(3f, f.model.style().customSizeFactor, "at most 3 × Medium")
    }

    /** Save caption style… keeps the Dubbing style in the Library; the preset applies back to a Dubbing project. */
    @Test fun captionStyleIsSharedThroughTheLibrary() {
        val f = Fixture()
        f.model.setCaptionStyle { it.copy(colour = "#7FE7FF", box = false, strokeWidth = 3, customSizeFactor = 1.4f) }
        f.model.saveCaptionStyle("Cyan outline")
        assertTrue(f.model.state.value.styleOk, "${f.model.state.value.styleNotice}")
        assertEquals(UiText.V3_LIBRARY_SAVED, f.model.state.value.styleNotice?.key)
        val preset = f.libraryStore.load().presets.single()
        assertEquals("Cyan outline", preset.name)
        f.model.setCaptionStyle { DubbingTool.DEFAULT_CAPTIONS }
        f.library.refresh(); f.library.applyPreset(preset.id)
        assertTrue(f.library.state.value.messageOk, "${f.library.state.value.notice}")
        assertEquals(io.github.alalkipgen.autoflow.core.recap.CaptionStyle(colour = "#7FE7FF", strokeWidth = 3, customSizeFactor = 1.4f), f.model.style())
        // A preset saved before caption styles (size / colour / box only) keeps the rest of the project's style.
        f.libraryStore.save(f.libraryStore.load().copy(presets = listOf(io.github.alalkipgen.autoflow.core.library.Preset("old", "Old", io.github.alalkipgen.autoflow.core.library.PresetKind.CAPTION,
            kotlinx.serialization.json.buildJsonObject { put("size", "S"); put("colour", "#FF4444"); put("box", true) }))))
        f.library.refresh(); f.library.applyPreset("old")
        assertEquals(io.github.alalkipgen.autoflow.core.recap.CaptionStyle(size = io.github.alalkipgen.autoflow.core.recap.CaptionSize.S, colour = "#FF4444", box = true,
            strokeWidth = 3, customSizeFactor = 1.4f), f.model.style())
    }
}
