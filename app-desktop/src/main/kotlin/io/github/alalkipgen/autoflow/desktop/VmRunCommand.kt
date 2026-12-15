package io.github.alalkipgen.autoflow.desktop

import io.github.alalkipgen.autoflow.ai.registry.aiModule
import io.github.alalkipgen.autoflow.platform.AppDirs
import io.github.alalkipgen.autoflow.platform.JvmRenderPackages
import io.github.alalkipgen.autoflow.platform.PackageFile
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.ui.di.uiModule
import io.github.alalkipgen.autoflow.ui.pack.VmRun
import io.github.alalkipgen.autoflow.ui.settings.AppInfo
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile
import io.github.alalkipgen.autoflow.ui.ondevice.ModelSetStatus
import io.github.alalkipgen.autoflow.ui.ondevice.OnDeviceModelSet
import io.github.alalkipgen.autoflow.ui.ondevice.SpeechOnDevice
import io.github.alalkipgen.autoflow.ui.ondevice.VoicesOnDevice
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.pack.ConfigOnly
import io.github.alalkipgen.autoflow.ui.pack.PackageRenderResult
import io.github.alalkipgen.autoflow.ui.pack.PackageRenderer
import io.github.alalkipgen.autoflow.ui.pack.RenderPlan
import io.github.alalkipgen.autoflow.ui.pack.VmRender
import io.github.alalkipgen.autoflow.ui.pack.VmVideo
import io.github.alalkipgen.autoflow.core.model.DubOriginal
import io.github.alalkipgen.autoflow.core.ondevice.VoiceRemoval
import io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovalStatus
import io.github.alalkipgen.autoflow.ui.ondevice.VoiceRemovals
import io.github.alalkipgen.autoflow.ui.pack.VmCopyCheck
import io.github.alalkipgen.autoflow.media.audio.SpanPcm
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.pack.VmLinkVideo
import io.github.alalkipgen.autoflow.ui.link.LinkImport
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.core.link.LinkLookup
import io.github.alalkipgen.autoflow.core.link.LinkFiles
import io.github.alalkipgen.autoflow.core.io.joinPath
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication

/**
 * `AutoFlow --run <package.zip> --home <folder> [--out <folder>] [--lang <code>] [--model <id>]` runs a Package for VM's
 * next stage without the window ([VmRun]): the package is unpacked into the output folder with its sound, run with the
 * app home [Args.home] (its on-device models stay there between runs; `--run` never downloads), and the return package
 * `<name>-back.zip` (and after transcribe `<name>.srt`) is written next to it, printed as `OUTPUT <path>`.
 *
 * Exit codes: 0 done, 1 failed, 2 bad arguments or stopped at a gate (the reason is printed).
 */
object VmRunCommand {
    const val FLAG = "--run"
    const val FETCH = "--fetch-models"
    const val LOG = "autoflow-run.log"
    const val OK = 0
    const val FAILED = 1
    const val STOPPED = 2

    val USAGE = """
        Usage: AutoFlow --run <package.zip> --home <folder> [--out <folder>] [--lang <code>] [--model <id>] [--source <file>]

          Runs a Package for VM (Dubbing > Package for VM) without opening the window, then writes
          <name>-back.zip for Open package on the phone (and <name>.srt after transcribe).
          --home   the app folder with the on-device models (fetched once; kept between runs)
          --out    where the project and the return go (default: the folder of the package)
          --lang   the spoken language (default: the one picked on the phone)
          --model  the on-device speech model (default: the one picked on the phone)
          --source the video for render, checked by size and length (else the video's link is
                   fetched into --home and kept there)
        Needs ffmpeg on PATH (Linux: sudo apt install ffmpeg).

        Usage: AutoFlow --fetch-models transcribe|speak|remove --home <folder> [--lang <code>] [--model <id>]

          Fetches the on-device models a run needs into --home (pinned SHA-256; a part fetched is kept).
          transcribe  the speech model of --lang (default: my) and Silero VAD
          speak       the on-device voice --model (default: the best for --lang) and its lexicon
          remove      voice removal (Remove the original voices) for render
    """.trimIndent()

    /** Link import's downloads on a VM, and the videos kept by link for later runs (in `--home`). */
    private const val LINK_WORK = "cache/vmlink"
    private const val LINK_KEPT = "videos"

    /** What `--fetch-models` can fetch. */
    val TASKS = listOf("transcribe", "speak", "remove")

    data class Args(val input: File, val home: File, val out: File?, val lang: String?, val model: String?, val source: File? = null)

    /** The arguments, or why they are wrong; null = help. */
    fun parse(args: List<String>): Pair<Args?, String?> {
        if (args.any { it == "--help" || it == "-h" }) return null to null
        val rest = if (args.firstOrNull() == FLAG) args.drop(1) else args
        val v = mutableMapOf<String, String>()
        var input: String? = null
        var i = 0
        while (i < rest.size) {
            val a = rest[i]
            if (a in setOf("--home", "--out", "--lang", "--model", "--source")) {
                v[a] = rest.getOrNull(i + 1)?.takeIf { !it.startsWith("--") } ?: return null to "$a needs a value."
                i += 2
                continue
            }
            if (a.startsWith("--") || input != null) return null to "Unknown argument: $a"
            input = a
            i++
        }
        val file = File(input ?: return null to "Give the package to run.").absoluteFile
        val home = v["--home"] ?: return null to "--home is needed: the folder with the on-device models."
        return Args(file, File(home).absoluteFile, v["--out"]?.let { File(it).absoluteFile }, v["--lang"], v["--model"],
            v["--source"]?.let { File(it).absoluteFile }) to null
    }

    fun run(args: List<String>, out: PrintStream = System.out, err: PrintStream = System.err): Int {
        val (a, bad) = parse(args)
        if (a == null) {
            if (bad == null) { out.println(USAGE); return OK }
            err.println(bad); err.println(); err.println(USAGE); return STOPPED
        }
        if (!a.input.isFile) { err.println("Not found: ${a.input.path}"); return STOPPED }
        val outDir = a.out ?: a.input.parentFile ?: File(".").absoluteFile
        if (!outDir.isDirectory && !outDir.mkdirs()) { err.println("Cannot make the folder ${outDir.path}"); return STOPPED }
        val logFile = File(outDir, LOG)
        fun line(text: String) { out.println(text); runCatching { logFile.appendText(text + "\n") } }
        fun fail(reason: String, code: Int): Int { err.println("FAILED $reason"); runCatching { logFile.appendText("FAILED $reason\n") }; return code }
        val previousHome = System.getProperty(AppDirs.HOME_OVERRIDE_PROPERTY)
        var app: KoinApplication? = null
        try {
            System.setProperty(AppDirs.HOME_OVERRIDE_PROPERTY, a.home.path)
            val koin = koinApplication { modules(desktopModule(), uiModule, aiModule) }.also { app = it }.koin
            line("UNPACK ${a.input.path} -> ${outDir.path}")
            val folder = when (val r = runBlocking { JvmRenderPackages().unpack(a.input.path, outDir.path) }) {
                is PlatformResult.Ok -> r.value.singleOrNull() ?: return fail("The package must hold one project.", STOPPED)
                is PlatformResult.Failed -> return fail(r.reason, STOPPED)
                is PlatformResult.Unsupported -> return fail(r.reason, STOPPED)
            }
            val dir = File(outDir, folder.folder)
            sound(a.input, folder.original, dir)
            line("PROJECT ${dir.path}")
            val name = a.input.name.removeSuffix(".zip")
            val vm = VmRun(koin.get(), koin.get(), koin.get(), JvmRenderPackages(), koin.getOrNull<io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranscribeModel>()
                ?.let { VmRun.transcribeWith(it) }, koin.getOrNull<io.github.alalkipgen.autoflow.ui.dubbing.DubVoiceModel>()
                ?.let { v -> VmRun.speakWith(v) { koin.getOrNull<VoicesOnDevice>()?.readyFor(it.model) == true } }, render(koin, a, ::line), app = koin.getOrNull<AppInfo>()?.version.orEmpty(), peakMemory = ::peakMemory)
            return when (val r = runBlocking { vm.run(dir.path.replace('\\', '/'), outDir.path.replace('\\', '/'), name, a.lang, a.model, ::line) }) {
                is VmRun.Result.Done -> {
                    r.srt?.let { line("SRT $it") }
                    // The finished video stays in --out; the return leaves it out, like exports/.
                    r.video?.let { made -> File(made).takeIf { it.isFile }?.let { f ->
                        val copy = File(outDir, f.name)
                        if (f.canonicalPath != copy.canonicalPath) Files.copy(f.toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        line("VIDEO ${copy.path}")
                    } }
                    line("OUTPUT ${r.back}")
                    OK
                }
                is VmRun.Result.Stopped -> fail(r.reason, STOPPED)
                is VmRun.Result.Failed -> fail(r.reason, FAILED)
            }
        } catch (e: Exception) {
            return fail("${e::class.simpleName}: ${e.message}", FAILED)
        } finally {
            app?.let { stopBackgroundWork(it.koin); it.close() }
            if (previousHome == null) System.clearProperty(AppDirs.HOME_OVERRIDE_PROPERTY) else System.setProperty(AppDirs.HOME_OVERRIDE_PROPERTY, previousHome)
        }
    }

    /**
     * `--fetch-models <task> --home <folder> [--lang] [--model]`: the on-device models of [TASKS] into the home that `--run`
     * uses (`--run` never downloads): transcribe's speech model and VAD, or speak's voice and lexicon. Exit 0 here, 1 the download failed, 2 bad arguments or not for this computer.
     */
    fun fetch(args: List<String>, out: PrintStream = System.out, err: PrintStream = System.err): Int {
        val rest = args.drop(1)
        val task = rest.firstOrNull()?.takeIf { !it.startsWith("--") }
        if (task == null || task !in TASKS) { err.println("Give what to fetch: ${TASKS.joinToString()}."); err.println(); err.println(USAGE); return STOPPED }
        val (a, bad) = parse(listOf(FLAG, "-") + rest.drop(1))
        if (a == null) { err.println(bad ?: USAGE); return STOPPED }
        val previousHome = System.getProperty(AppDirs.HOME_OVERRIDE_PROPERTY)
        var app: KoinApplication? = null
        try {
            System.setProperty(AppDirs.HOME_OVERRIDE_PROPERTY, a.home.path)
            val koin = koinApplication { modules(desktopModule(), uiModule, aiModule) }.also { app = it }.koin
            if (task == "remove") return fetchRemoval(koin, a, out, err)
            val lang = a.lang ?: "my"
            val speech: OnDeviceModelSet = if (task == "speak") {
                val voices = koin.getOrNull<VoicesOnDevice>()
                val id = a.model ?: voices?.choices(lang)?.firstOrNull()?.id
                if (voices == null || id == null) { err.println("FAILED On-device voices for $lang are not offered on this computer."); return STOPPED }
                voices.use(id)
                if (voices.models.isEmpty()) { err.println("FAILED $id is not an on-device voice of this app."); return STOPPED }
                voices
            } else {
                val s = koin.getOrNull<SpeechOnDevice>()
                if (s == null || !s.offers(lang)) { err.println("FAILED On-device transcribe of $lang is not offered on this computer."); return STOPPED }
                s.use(lang, a.model)
                s
            }
            if (speech.refresh() == ModelSetStatus.Ready) { out.println("READY ${speech.models.joinToString { it.id }}"); return OK }
            out.println("FETCH ${speech.models.joinToString { it.id }} -> ${a.home.path}")
            val job = speech.download()
                ?: return speech.deviceCheck()?.let { err.println("FAILED This computer does not fit these models: ${it.fit}"); STOPPED } ?: STOPPED
            var shown = -1
            runBlocking {
                val watch = launch { speech.status.collect { st -> if (st is ModelSetStatus.Downloading && st.total > 0) {
                    val pct = (st.done * 100 / st.total).toInt()
                    if (pct >= shown + 5) { shown = pct; out.println("PROGRESS $pct%") }
                } } }
                job.join()
                watch.cancel()
            }
            return when (val st = speech.refresh()) {
                ModelSetStatus.Ready -> { out.println("READY ${speech.models.joinToString { it.id }}"); OK }
                is ModelSetStatus.DownloadFailed -> { err.println("FAILED ${st.reason}"); FAILED }
                else -> { err.println("FAILED The models are not all here ($st)."); FAILED }
            }
        } catch (e: Exception) {
            err.println("FAILED ${e::class.simpleName}: ${e.message}")
            return FAILED
        } finally {
            app?.let { stopBackgroundWork(it.koin); it.close() }
            if (previousHome == null) System.clearProperty(AppDirs.HOME_OVERRIDE_PROPERTY) else System.setProperty(AppDirs.HOME_OVERRIDE_PROPERTY, previousHome)
        }
    }

    /** `--fetch-models remove`: voice removal's models ([VoiceRemovals]) into the home, so VM render can Remove the original voices. */
    private fun fetchRemoval(koin: org.koin.core.Koin, a: Args, out: PrintStream, err: PrintStream): Int {
        val removals = koin.getOrNull<VoiceRemovals>()
        if (removals == null || removals.refresh() == VoiceRemovalStatus.Unavailable) {
            err.println("FAILED Voice removal is not offered on this computer."); return STOPPED
        }
        val ids = removals.models.joinToString { it.id }
        if (removals.refresh() !is VoiceRemovalStatus.NeedsDownload && removals.refresh() !is VoiceRemovalStatus.DownloadFailed) {
            out.println("READY $ids"); return OK
        }
        out.println("FETCH $ids -> ${a.home.path}")
        val job = removals.download() ?: run { err.println("FAILED The download did not start."); return FAILED }
        var shown = -1
        runBlocking {
            val watch = launch { removals.status.collect { st -> if (st is VoiceRemovalStatus.Downloading && st.total > 0) {
                val pct = (st.done * 100 / st.total).toInt()
                if (pct >= shown + 5) { shown = pct; out.println("PROGRESS $pct%") }
            } } }
            job.join()
            watch.cancel()
        }
        return when (val st = removals.refresh()) {
            VoiceRemovalStatus.Ready, is VoiceRemovalStatus.LowMemory -> { out.println("READY $ids"); OK }
            is VoiceRemovalStatus.DownloadFailed -> { err.println("FAILED ${st.reason}"); FAILED }
            else -> { err.println("FAILED The models are not all here ($st)."); FAILED }
        }
    }

    /** VM render: the left-out video from `--source` (by size and length, as `--render`), then the same export as `--render`. */
    private fun render(koin: org.koin.core.Koin, a: Args, line: (String) -> Unit) = object : VmRender {
        private val fs = koin.get<FileSystem>()
        private val media = koin.get<MediaTools>()

        override suspend fun video(dir: String): VmVideo {
            removal(dir)?.let { return VmVideo.Missing(it) }
            val plan = RenderPlan.read(fs, dir)
            if (ConfigOnly.missing(plan, dir, fs).isEmpty()) return VmVideo.There
            val source = a.source ?: when (val got = fetched(dir, plan)) {
                null -> return VmVideo.Missing("Render needs the video: give it with --source <file>.")
                is VmLinkVideo.Got.Failed -> return VmVideo.Missing(got.reason)
                is VmLinkVideo.Got.Ok -> File(got.path)
            }
            val same = HeadlessRender.sources(File(dir), source, fs, media) ?: return VmVideo.There
            return copy(dir, plan, source) ?: VmVideo.Refused(same.first)
        }

        /**
         * Not the same file: the copy check (one video), then the copy goes in at the video's path and the record takes
         * its own size, length and lead for this render (VmRun gives the return the phone's). Null = no check here.
         */
        private suspend fun copy(dir: String, plan: RenderPlan?, source: File): VmVideo? {
            val session = koin.get<ProjectSession>()
            val project = session.projectAt(dir) ?: return null
            val phone = project.subtitles?.video?.takeIf { v -> plan?.leftOut?.map { it.path } == listOf(v.file) } ?: return null
            val runner = media.runner ?: return null
            val ffmpeg = media.ffmpeg() ?: return null
            val work = joinPath(koin.get<AppDirs>().root, LINK_WORK)
            val info = (MediaProbe(runner, media.ffprobe() ?: return null).probe(source.path, work) as? MediaProbe.Result.Ok)?.info
                ?: return VmVideo.Refused("The copy ${source.name} cannot be read.")
            val copy = phone.copy(sizeBytes = source.length(), durationMs = info.durationMs, width = info.width ?: 0, height = info.height ?: 0,
                fps = info.fps ?: phone.fps, audioLeadMs = info.audioLeadMs, originalSizeBytes = 0)
            val sound = plan?.sound?.file?.let { joinPath(dir, it) }?.takeIf { fs.exists(it) }
            line("CHECK ${source.name}")
            val pcm = SpanPcm(runner, ffmpeg, fs)
            val read = VmCopyCheck.Read { file, from, to, lead -> (pcm.read(file, from, to, work, leadMs = lead) as? SpanPcm.Result.Read)?.samples }
            return when (val r = VmCopyCheck.check(phone, sound, copy, source.path, read)) {
                is VmCopyCheck.Result.Refused -> VmVideo.Refused(r.reason)
                is VmCopyCheck.Result.Ok -> {
                    val at = File(dir, phone.file).apply { parentFile.mkdirs() }
                    Files.copy(source.toPath(), at.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    session.update(dir, project.id) { p -> p.copy(subtitles = p.subtitles?.copy(video = r.copy)) }
                    line("COPY ${source.name} passed the copy check")
                    VmVideo.There
                }
            }
        }

        /** Remove the original voices renders only with voice removal here (never Lower instead); why not, or null. */
        private fun removal(dir: String): String? {
            val p = koin.get<ProjectSession>().projectAt(dir) ?: return null
            if (p.dubbing?.original?.mode != DubOriginal.REMOVE || p.subtitles?.video?.hasAudio == false) return null
            return when (val st = koin.getOrNull<VoiceRemovals>()?.refresh()) {
                VoiceRemovalStatus.Ready -> null
                is VoiceRemovalStatus.LowMemory -> "Remove the original voices needs ${VoiceRemoval.MEMORY_BYTES / 1_000_000} MB of free memory; this VM has ${st.free / 1_000_000} MB."
                null, VoiceRemovalStatus.Unavailable -> "Remove the original voices needs voice removal, which this computer does not offer."
                else -> "Remove the original voices needs voice removal here: run AutoFlow --fetch-models remove --home ${a.home.path} first."
            }
        }

        /** The video by its link (the package's pasted one, else Link import's), kept in `--home`; null = no link. */
        private suspend fun fetched(dir: String, plan: RenderPlan?): VmLinkVideo.Got? {
            val video = koin.get<ProjectSession>().projectAt(dir)?.subtitles?.video
            val link = plan?.videoLink ?: video?.link ?: return null
            val import = LinkImport(koin.getOrNull<LinkLookup>() ?: return null, koin.getOrNull<LinkFiles>() ?: return null, fs, media,
                joinPath(koin.get<AppDirs>().root, LINK_WORK), koin.get<ModelConfig>()::linkSite)
            line("FETCH $link")
            var shown = -1
            return VmLinkVideo(import, fs, joinPath(koin.get<AppDirs>().root, LINK_KEPT)).fetch(link, video?.let { minOf(it.width, it.height) }?.takeIf { it > 0 }) { done, total ->
                val pct = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else -1
                if (pct >= shown + 5) { shown = pct; line("FETCH $pct%") }
            }
        }

        override suspend fun render(dir: String): PackageRenderResult {
            var shown = -1
            return PackageRenderer(koin.get(), koin.get(), koin.get(), koin.get(), koin.get(), koin.get(), koin.getOrNull()).render(dir) { f ->
                val pct = (f * 100).toInt().coerceIn(0, 100)
                if (pct >= shown + 5) { shown = pct; line("PROGRESS $pct%") }
            }
        }
    }

    /** Sound in package: opening leaves it out of a project, so the VM takes it from the zip ([original] = its folder there). */
    private fun sound(zip: File, original: String, dir: File) {
        ZipFile(zip).use { z ->
            val entry = z.getEntry("${original.trimEnd('/')}/${PackageFile.SOUND}") ?: return
            z.getInputStream(entry).use { Files.copy(it, File(dir, PackageFile.SOUND).toPath(), StandardCopyOption.REPLACE_EXISTING) }
        }
    }

    /** Linux: the process's peak resident memory (`VmHWM`); null elsewhere. */
    private fun peakMemory(): String? = runCatching {
        File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmHWM:") }?.substringAfter(':')?.trim()
    }.getOrNull()
}
