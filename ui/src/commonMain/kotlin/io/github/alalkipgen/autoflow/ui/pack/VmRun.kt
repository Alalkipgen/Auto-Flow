package io.github.alalkipgen.autoflow.ui.pack

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.dubbing.VmStage
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.subtitles.MediaTranscribeRequest
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleExport
import io.github.alalkipgen.autoflow.core.subtitles.TextChoice
import io.github.alalkipgen.autoflow.platform.PackageFile
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.RenderPackages
import io.github.alalkipgen.autoflow.ui.dubbing.DubVoiceModel
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranscribeModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import io.github.alalkipgen.autoflow.ui.voice.EdgeVoices
import io.github.alalkipgen.autoflow.ui.voice.OnDeviceVoices
import kotlin.time.Clock

/**
 * VM run: a Package for VM's next stage on a computer without the window, with the same jobs and rules as the screens,
 * then the return package (`<name>-back.zip`, Config only, no sound) for Open package over project on the phone. Runs
 * transcribe on device, from the package's sound (Sound in package), with the video's record kept, so its work key and
 * Resume match the phone's (the original lines also go out as `<name>.srt`); speak, with the project's voices when a
 * VM can run them (Edge, On-device in `--home`); and render ([VmRender]): after speak when the video is at hand, or as
 * the stage. The finished video stays out of the return. `run.log` rides along.
 */
class VmRun(
    private val dashboard: DashboardModel,
    private val session: ProjectSession,
    private val fs: FileSystem,
    private val packages: RenderPackages,
    /** On-device transcribe of the open project ([transcribeWith]); null = not in this build. */
    private val transcribe: VmTranscribe?,
    /** Speak of the open project ([speakWith]); null = not in this build. */
    private val speak: VmSpeak?,
    /** VM render: the video into the project, then the export; null = not in this build. */
    private val render: VmRender? = null,
    private val app: String,
    private val clock: Clock = Clock.System,
    /** Peak memory of this run for `run.log` (Linux: VmHWM), or null. */
    private val peakMemory: () -> String? = { null },
) {
    sealed interface Result {
        /** [back] = the return package; [srt] = the original lines; [video] = the finished video (in the project's exports). */
        data class Done(val back: String, val srt: String?, val video: String? = null) : Result
        /** A gate stopped it before anything ran (exit 2): [reason] says which. */
        data class Stopped(val reason: String) : Result
        data class Failed(val reason: String) : Result
    }

    /**
     * Runs the package unpacked at [dir] and writes the return to [out] as `<name>-back.zip`. [lang] / [model] override the
     * Quick run's transcribe language and on-device model.
     */
    suspend fun run(dir: String, out: String, name: String, lang: String? = null, model: String? = null, log: (String) -> Unit = {}): Result {
        val plan = RenderPlan.read(fs, dir) ?: return Result.Stopped("This is not an Auto Flow package (no render.json).")
        val stage = VmStage.of(plan.run) ?: return Result.Stopped("This package has nothing for a VM to run. Make it with Package for VM.")
        if (!dashboard.open(dir)) return Result.Failed(dashboard.state.value.notice?.text(UiLanguage.ENGLISH) ?: "Cannot open the project in $dir.")
        val started = clock.now()
        log("STAGE $stage")
        val quick = session.open?.project?.subtitles?.quick
        val m = model ?: quick?.model
        var made: String? = null
        val phoneVideo = session.projectAt(dir)?.subtitles?.video
        var skipped: String? = null
        // Render after speak or as the stage: the video first (a gate when it is not the project's), then the export.
        suspend fun renderNow(r: VmRender): Result? = when (val x = r.render(dir)) {
            is PackageRenderResult.Done -> { made = x.output; log("RENDERED ${x.output}"); null }
            is PackageRenderResult.Failed -> if (x.blocked) Result.Stopped(x.reason) else Result.Failed(x.reason)
        }
        when (stage) {
            VmStage.TRANSCRIBE -> transcribe(dir, plan, lang ?: quick?.lang, m)?.let { return it }
            VmStage.SPEAK -> {
                (speak ?: return Result.Stopped("Speak is not available in this build.")).run(dir)?.let { return it }
                val r = render
                if (r == null) skipped = "render is not in this build"
                else when (val v = r.video(dir)) {
                    VmVideo.There -> renderNow(r)?.let { return it }
                    is VmVideo.Missing -> skipped = v.reason
                    is VmVideo.Refused -> return Result.Stopped(v.reason)
                }
            }
            VmStage.RENDER -> {
                val r = render ?: return Result.Stopped("Render is not available in this build.")
                when (val v = r.video(dir)) {
                    VmVideo.There -> renderNow(r)?.let { return it }
                    is VmVideo.Missing -> return Result.Stopped(v.reason)
                    is VmVideo.Refused -> return Result.Stopped(v.reason)
                }
            }
        }
        // The copy check may have pointed the record at another copy for this render; the return keeps the phone's.
        phoneVideo?.let { v -> session.projectAt(dir)?.takeIf { it.subtitles?.video != v }?.let { point(dir, it.id, v) } }
        skipped?.let { log("RENDER skipped: $it") }
        val how = when (stage) {
            VmStage.TRANSCRIBE -> "model ${m?.takeIf { it.isNotEmpty() } ?: "the language's own"}"
            VmStage.SPEAK -> "voice ${voices(dir).joinToString { "${it.provider} ${it.model} ${it.voice}" }}"
            VmStage.RENDER -> null
        }
        val rendered = made?.let { "video ${it.substringAfterLast('/')}" } ?: skipped?.let { "render skipped: $it" }
        val runLog = listOfNotNull("stage $stage", how, rendered, "time ${(clock.now() - started).inWholeSeconds} s",
            peakMemory()?.let { "peak memory $it" }, "app $app").joinToString("\n", postfix = "\n")
        log(runLog.trimEnd().lines().joinToString("\n") { "RUN $it" })
        val project = session.projectAt(dir) ?: return Result.Failed("Cannot read the project in $dir.")
        val doc = project.subtitles?.current?.takeIf { stage == VmStage.TRANSCRIBE }?.let { SubtitleVersions(session, fs, clock).read(dir, it) }
        val srt = doc?.let { joinPath(out, "$name.srt").also { path -> fs.writeDurably(path, SubtitleExport.srt(it, TextChoice.ORIGINAL).encodeToByteArray()) } }
        // The return: the phone's own packedFrom (Replace stays the main button there), no stage left, no sound.
        val back = plan.copy(app = app, run = null, sound = null, doc = null, docVersion = null)
        val zip = joinPath(out, "$name-back.zip")
        val folder = dir.trimEnd('/').substringAfterLast('/')
        val extras = listOf(PackageFile(RenderPlan.FILE, CoreJson.encodeToString(RenderPlan.serializer(), back).encodeToByteArray()),
            PackageFile(RUN_LOG, runLog.encodeToByteArray()))
        return when (val r = packages.pack(dir, folder, extras, zip, leave = plan.leftOut.map { it.path }.toSet())) {
            is PlatformResult.Ok -> Result.Done(r.value.zip, srt, made)
            is PlatformResult.Failed -> Result.Failed(r.reason)
            is PlatformResult.Unsupported -> Result.Failed(r.reason)
        }
    }

    /** Transcribe from the package's sound: the project's video record points at it for the run, then back. Null = done. */
    private suspend fun transcribe(dir: String, plan: RenderPlan, lang: String?, model: String?): Result? {
        val t = transcribe ?: return Result.Stopped("Transcribe is not available in this build.")
        val project = session.open?.project ?: return Result.Failed("Cannot open the project in $dir.")
        val video = project.subtitles?.video ?: return Result.Stopped("The project has no video to transcribe.")
        val sound = plan.sound ?: return Result.Stopped("The package has no sound to transcribe. Make it again with Package for VM.")
        if (sound.videoKey != VideoTranscriber.videoKey(video)) return Result.Stopped("The package's sound is not from the project's video.")
        if (!fs.exists(joinPath(dir, sound.file))) return Result.Stopped("The package's sound file ${sound.file} is missing.")
        if (!point(dir, project.id, video.copy(file = sound.file, audioLeadMs = 0, hasAudio = true))) return Result.Failed("Cannot save the project in $dir.")
        try {
            return t.run(dir, lang, model)
        } finally {
            point(dir, project.id, video)
        }
    }

    private fun voices(dir: String): List<VoiceLock> = voicesOf(session.projectAt(dir)?.dubbing)

    private fun point(dir: String, id: String, video: SourceVideo): Boolean =
        session.update(dir, id) { p -> p.copy(subtitles = p.subtitles?.copy(video = video)) } is CoreResult.Ok

    companion object {
        /** Stage, model, time and peak memory of the run, in the return package's project folder. */
        const val RUN_LOG = "run.log"

        /** The Quick run's transcribe on device (the same job as the screens); models missing stop at a gate. */
        fun transcribeWith(t: SubtitleTranscribeModel) = VmTranscribe { dir, lang, model ->
            t.startQuick(lang, MediaTranscribeRequest.ON_DEVICE, model)?.join()
            val s = t.state.value
            if (s.dir == dir && s.ok) return@VmTranscribe null
            val notice = s.notice ?: return@VmTranscribe Result.Failed("Transcribe did not finish.")
            val gate = notice.key in setOf(UiText.OD_MODELS_MISSING, UiText.TRANSCRIPTION_UNAVAILABLE)
            val text = notice.text(UiLanguage.ENGLISH) + if (gate) " Fetch them with --fetch-models transcribe --home <the same folder>." else ""
            if (gate) Result.Stopped(text) else Result.Failed(text)
        }

        /** A project's voices: its lock and each speaker's. */
        fun voicesOf(tool: DubbingTool?): List<VoiceLock> =
            tool?.let { d -> (listOfNotNull(d.lock) + d.speakers.mapNotNull { it.voice }).distinct() }.orEmpty()

        /**
         * Why a VM cannot speak with [voices], or null: a Gemini voice needs a key a VM run does not use; an on-device one
         * must be in `--home` ([ready]); My voice only where its clip is.
         */
        fun refused(voices: List<VoiceLock>, ready: (VoiceLock) -> Boolean): String? {
            for (v in voices) when {
                v.provider == EdgeVoices.PROVIDER -> Unit
                v.provider != OnDeviceVoices.PROVIDER ->
                    return "The voice ${v.voice} (${v.model}) needs a Gemini key, which a VM run does not use. Pick an Edge or On-device voice on the phone, then Package for VM again."
                ready(v) -> Unit
                OnDeviceVoices.isClone(v) -> return "My voice needs your clip on this computer; it is kept only on the device where you made it."
                else -> return "The on-device voice ${v.voice} is not in --home. Fetch it with --fetch-models speak --model ${v.model} --home <the same folder>."
            }
            return null
        }

        /** Speak's Start with every line that has no current take (the same job as the screens); voices a VM cannot run stop at a gate. */
        fun speakWith(v: DubVoiceModel, ready: (VoiceLock) -> Boolean) = VmSpeak { dir ->
            v.ask()
            val asked = v.state.value
            val c = asked.confirm ?: return@VmSpeak if (asked.ok) null
                else Result.Stopped(asked.notice?.text(UiLanguage.ENGLISH) ?: "There is nothing to speak.")
            refused(c.voices, ready)?.let { v.dismiss(); return@VmSpeak Result.Stopped(it) }
            v.start()?.join()
            val s = v.state.value
            if (s.ok) return@VmSpeak null
            val job = v.jobs.value.lastOrNull { it.kind == AiJobKind.DUB_TTS && it.project == dir }
            Result.Failed(job?.error ?: s.notice?.text(UiLanguage.ENGLISH) ?: "Speak did not finish.")
        }
    }
}

/** VM render of the project at `dir`: its left-out video first ([video]), then the screens' own export ([render], as `--render`). */
interface VmRender {
    suspend fun video(dir: String): VmVideo
    suspend fun render(dir: String): PackageRenderResult
}

/** Where the left-out video stands for VM render. */
sealed interface VmVideo {
    /** In the project (it was there, or a given or fetched copy passed the check). */
    data object There : VmVideo
    /** No video given and none to fetch, or what render needs is not here (voice removal): [reason] says how. */
    data class Missing(val reason: String) : VmVideo
    /** A given or fetched video is not the project's: [reason]. */
    data class Refused(val reason: String) : VmVideo
}

/** Speaks the open project at `dir`; null = every line has its take, else why not. */
fun interface VmSpeak {
    suspend fun run(dir: String): VmRun.Result?
}

/** Transcribes the open project at `dir` on device; null = done, else why not. */
fun interface VmTranscribe {
    suspend fun run(dir: String, lang: String?, model: String?): VmRun.Result?
}
