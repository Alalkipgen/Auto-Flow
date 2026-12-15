package io.github.alalkipgen.autoflow.ui.pack

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.dubbing.VmStage
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.SourceVideo
import io.github.alalkipgen.autoflow.core.subtitles.MediaTranscribeRequest
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleExport
import io.github.alalkipgen.autoflow.core.subtitles.TextChoice
import io.github.alalkipgen.autoflow.platform.PackageFile
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.RenderPackages
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.DashboardModel
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranscribeModel
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleVersions
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import kotlin.time.Clock

/**
 * VM run: a Package for VM's next stage on a computer without the window, with the same jobs and rules as the screens,
 * then the return package (`<name>-back.zip`, Config only, no sound) for Open package over project on the phone. Runs
 * transcribe today: on device, from the package's sound (Sound in package), with the video's record kept, so its work
 * key and Resume match the phone's. The original lines also go out as `<name>.srt`, and `run.log` rides along.
 */
class VmRun(
    private val dashboard: DashboardModel,
    private val session: ProjectSession,
    private val fs: FileSystem,
    private val packages: RenderPackages,
    /** On-device transcribe of the open project ([transcribeWith]); null = not in this build. */
    private val transcribe: VmTranscribe?,
    private val app: String,
    private val clock: Clock = Clock.System,
    /** Peak memory of this run for `run.log` (Linux: VmHWM), or null. */
    private val peakMemory: () -> String? = { null },
) {
    sealed interface Result {
        /** [back] = the return package; [srt] = the original lines. */
        data class Done(val back: String, val srt: String?) : Result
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
        when (stage) {
            VmStage.TRANSCRIBE -> transcribe(dir, plan, lang ?: quick?.lang, m)?.let { return it }
            VmStage.SPEAK, VmStage.RENDER -> return Result.Stopped("This version of the app runs only transcribe on a VM; $stage is not here yet.")
        }
        val how = m?.takeIf { it.isNotEmpty() } ?: "the language's own"
        val runLog = listOfNotNull("stage $stage", "model $how", "time ${(clock.now() - started).inWholeSeconds} s",
            peakMemory()?.let { "peak memory $it" }, "app $app").joinToString("\n", postfix = "\n")
        log(runLog.trimEnd().lines().joinToString("\n") { "RUN $it" })
        val project = session.projectAt(dir) ?: return Result.Failed("Cannot read the project in $dir.")
        val doc = project.subtitles?.current?.let { SubtitleVersions(session, fs, clock).read(dir, it) }
        val srt = doc?.let { joinPath(out, "$name.srt").also { path -> fs.writeDurably(path, SubtitleExport.srt(it, TextChoice.ORIGINAL).encodeToByteArray()) } }
        // The return: the phone's own packedFrom (Replace stays the main button there), no stage left, no sound.
        val back = plan.copy(app = app, run = null, sound = null, doc = null, docVersion = null)
        val zip = joinPath(out, "$name-back.zip")
        val folder = dir.trimEnd('/').substringAfterLast('/')
        val extras = listOf(PackageFile(RenderPlan.FILE, CoreJson.encodeToString(RenderPlan.serializer(), back).encodeToByteArray()),
            PackageFile(RUN_LOG, runLog.encodeToByteArray()))
        return when (val r = packages.pack(dir, folder, extras, zip, leave = plan.leftOut.map { it.path }.toSet())) {
            is PlatformResult.Ok -> Result.Done(r.value.zip, srt)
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
    }
}

/** Transcribes the open project at `dir` on device; null = done, else why not. */
fun interface VmTranscribe {
    suspend fun run(dir: String, lang: String?, model: String?): VmRun.Result?
}
