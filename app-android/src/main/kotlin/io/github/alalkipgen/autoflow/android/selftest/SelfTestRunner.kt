package io.github.alalkipgen.autoflow.android.selftest

import android.content.Context
import android.graphics.BitmapFactory
import io.github.alalkipgen.autoflow.android.render.ProcessToolRunner
import io.github.alalkipgen.autoflow.android.selftest.SelfTestState.Status
import io.github.alalkipgen.autoflow.core.dubbing.DubSpan
import io.github.alalkipgen.autoflow.media.FfmpegBenchmark
import io.github.alalkipgen.autoflow.media.FfmpegCapabilities
import io.github.alalkipgen.autoflow.media.audio.Denoise
import io.github.alalkipgen.autoflow.media.audio.DubMixer
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.selftest.Engine
import io.github.alalkipgen.autoflow.media.selftest.RenderOutcome
import io.github.alalkipgen.autoflow.media.selftest.RenderResult
import io.github.alalkipgen.autoflow.media.selftest.SelfTestRenders
import io.github.alalkipgen.autoflow.media.selftest.SelfTestReport
import io.github.alalkipgen.autoflow.platform.AndroidToolLocator
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.ProcessRunner
import io.github.alalkipgen.autoflow.platform.ProcessRunner.Exec
import java.io.File
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Self-test on the phone: device info → test media from the APK → exec the bundled ffmpeg (capabilities) → the three
 * renders with time / peak RSS / ffprobe / a frame each. If exec is refused, the Media3 fallback runs instead.
 */
class SelfTestRunner(
    private val context: Context,
    private val startNotes: List<String> = emptyList(),
    private val onProgress: (String, Int?) -> Unit,
) {
    enum class Mode { ALL, MEDIA3_ONLY }

    private val work = File(context.cacheDir, "selftest")

    @Volatile private var cancelRequested = false

    @Volatile private var active: Job? = null
    private val inDir = File(work, "in")
    private val outDir = File(work, "out")

    /** Report and frame PNGs, kept after the run (Android/data/<app>/files/selftest). */
    val publicDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "selftest")

    suspend fun run(mode: Mode): SelfTestReport = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val startedAt = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z", Locale.ROOT))
        val notes = startNotes.toMutableList()
        val renders = mutableListOf<RenderResult>()
        var caps: FfmpegCapabilities? = null
        var execError: String? = null
        val screenOffDuring = mutableSetOf<String>()
        work.deleteRecursively()
        publicDir.deleteRecursively()
        outDir.mkdirs()
        publicDir.mkdirs()

        SelfTestState.step("Device info", Status.OK)
        val buildInfo = asset("ffmpeg/BUILDINFO.txt")
        val sections = listOf(DeviceInfo.device(context), DeviceInfo.app(context), DeviceInfo.binary(context, buildInfo))
        if (buildInfo == null) notes += "assets/ffmpeg/BUILDINFO.txt is missing: this APK was not built by CI with the bundled ffmpeg"

        val inputs = extractFixtures()
        if (inputs == null) {
            SelfTestState.step("Test media", Status.FAILED, "not in this APK (CI generates it)")
            notes += "Test media (assets/selftest) is missing from the APK, so nothing could be rendered"
        } else {
            SelfTestState.step("Test media", Status.OK, "2 clips × 8 s 1080×1920, 20 s mp3, Burmese .ass, Noto Sans Myanmar")
        }

        val tools = AndroidToolLocator(context.applicationInfo.nativeLibraryDir)
        val ffmpeg = tools.findFfmpeg()
        if (inputs != null && mode == Mode.ALL) {
            SelfTestState.step("Run ffmpeg", Status.RUNNING)
            execError = if (ffmpeg == null) "libffmpeg.so is not in nativeLibraryDir" else null
            if (ffmpeg != null) {
                when (val v = cancellable { exec(listOf(ffmpeg, "-hide_banner", "-version")) }) {
                    null -> {} // cancelled
                    is Exec.CannotStart -> execError = v.message
                    is Exec.Done -> if (v.exitCode != 0) {
                        execError = "ffmpeg -version exited with ${v.exitCode}: ${v.tail.takeLast(3).joinToString(" / ")}"
                    } else {
                        // A refused or failed probe is an ffmpeg that cannot run here: the Media3 fallback runs instead.
                        val filters = cancellable { exec(listOf(ffmpeg, "-hide_banner", "-filters")) }
                        val encoders = cancellable { exec(listOf(ffmpeg, "-hide_banner", "-encoders")) }
                        execError = probeError("-filters", filters) ?: probeError("-encoders", encoders)
                        caps = FfmpegCapabilities.parse(v.output, (filters as? Exec.Done)?.output.orEmpty(), (encoders as? Exec.Done)?.output.orEmpty())
                    }
                }
            }
            SelfTestState.step(
                "Run ffmpeg",
                if (execError == null) Status.OK else Status.FAILED,
                execError ?: "ffmpeg ${caps?.version}, libass ${if (caps?.hasAss == true) "yes" else "NO"}",
            )
            if (execError == null && ffmpeg != null) {
                cancellable { denoiseCheck(ffmpeg, caps, inputs.song) }?.let { notes += it }
                cancellable { graphFileCheck(ffmpeg) }?.let { notes += it }
                for (r in SelfTestRenders.all(inputs)) {
                    val result = cancellable { ffmpegRender(ffmpeg, tools.findFfprobe(), r) { screenOffDuring += r.id } }
                        ?: RenderResult(r.id, r.title, Engine.FFMPEG, 0, null, null, RenderOutcome.Cancelled).also(::finishStep)
                    renders += result
                    if (cancelRequested) break
                }
            } else if (!cancelRequested) {
                notes += "ffmpeg could not run, so the Media3 fallback ran instead"
            }
        }
        if (inputs != null && !cancelRequested && (mode == Mode.MEDIA3_ONLY || execError != null)) {
            for (spec in Media3Fallback.SPECS) {
                SelfTestState.step(spec.title, Status.RUNNING)
                val interactiveAtStart = DeviceInfo.interactive(context)
                val r = cancellable { Media3Fallback.render(context, inputs, spec, publicDir) { p -> onProgress("${spec.title}: $p%", p) } }
                    ?: RenderResult(spec.id, spec.title, Engine.MEDIA3, 0, null, null, RenderOutcome.Cancelled)
                if (!interactiveAtStart || !DeviceInfo.interactive(context)) screenOffDuring += spec.id
                renders += r
                finishStep(r)
                if (cancelRequested) break
            }
        }
        if (cancelRequested) notes += "Cancelled by the user"
        if (screenOffDuring.isNotEmpty()) notes += "Screen was off during ${screenOffDuring.joinToString()}, and the run continued (foreground service)"
        notes += "At the end: battery ${DeviceInfo.battery(context)}, thermal ${DeviceInfo.thermal(context)}"
        notes += "Peak RSS: ffmpeg rows = maxrss of the ffmpeg process (-benchmark); Media3 rows = the app process"
        SelfTestReport(startedAt, System.currentTimeMillis() - t0, sections, caps, execError, renders, notes)
    }

    /** Stops the current step; [run] still returns a partial report (verdict INCOMPLETE). */
    fun cancel() {
        cancelRequested = true
        active?.cancel()
    }

    /** Runs [block] as a child job that [cancel] can stop without cancelling [run] itself; null when cancelled. */
    private suspend fun <T> cancellable(block: suspend () -> T): T? = coroutineScope {
        if (cancelRequested) return@coroutineScope null
        val job = async { block() }
        active = job
        try {
            job.await()
        } catch (e: CancellationException) {
            if (cancelRequested) null else throw e
        } finally {
            active = null
        }
    }

    fun save(report: SelfTestReport): String {
        val md = report.toMarkdown()
        runCatching { File(publicDir, REPORT).apply { parentFile?.mkdirs() }.writeText(md) }
        return md
    }

    private suspend fun ffmpegRender(ffmpeg: String, ffprobe: String?, r: SelfTestRenders.Render, onScreenOff: () -> Unit): RenderResult {
        SelfTestState.step(r.title, Status.RUNNING)
        val command = listOf(ffmpeg) + r.args
        var lastPercent = -1
        val result = ProcessRunner.run(command, work, RENDER_TIMEOUT_MS) { line ->
            val t = TIME.find(line)?.groupValues ?: return@run
            val s = t[1].toInt() * 3600 + t[2].toInt() * 60 + t[3].toDouble()
            val p = (s * 100 / TOTAL_S).toInt().coerceIn(0, 100)
            if (p != lastPercent) {
                lastPercent = p
                onProgress("${r.title}: $p%", p)
                if (!DeviceInfo.interactive(context)) onScreenOff()
            }
        }
        val outcome = when (result) {
            is Exec.CannotStart -> RenderOutcome.Failed(result.message, null, ProcessRunner.commandLine(command), null)
            is Exec.Done -> {
                val out = File(r.output)
                if (result.exitCode == 0 && !result.timedOut && out.length() > 0) {
                    val probe = ffprobe?.let { p ->
                        (exec(listOf(p) + SelfTestRenders.probeArgs(r.output)) as? Exec.Done)?.takeIf { it.exitCode == 0 }?.output
                    }?.let(SelfTestRenders::summarizeProbe)
                    val png = File(publicDir, "${r.id}.png")
                    val frame = (exec(listOf(ffmpeg) + SelfTestRenders.frameArgs(r.output, png.path)) as? Exec.Done)?.exitCode == 0 && png.isFile
                    RenderOutcome.Ok(out.length(), probe, if (frame) png.path else null)
                } else {
                    val reason = if (result.timedOut) "timed out after ${RENDER_TIMEOUT_MS / 60_000} min" else "ffmpeg exited with ${result.exitCode}"
                    RenderOutcome.Failed(reason, result.exitCode, ProcessRunner.commandLine(command), result.tail.joinToString("\n"))
                }
            }
        }
        val wall = (result as? Exec.Done)?.wallMs ?: 0
        val rss = (result as? Exec.Done)?.tail?.joinToString("\n")?.let(FfmpegBenchmark::maxRssKb)
        return RenderResult(r.id, r.title, Engine.FFMPEG, wall, rss, "ffmpeg maxrss", outcome).also(::finishStep)
    }

    /** Why a capability probe ([what] = `-filters` / `-encoders`) failed; null = it ran, or the run was cancelled. */
    private fun probeError(what: String, r: Exec?): String? = when (r) {
        null -> null
        is Exec.CannotStart -> "ffmpeg $what could not run: ${r.message}"
        is Exec.Done -> if (r.exitCode == 0) null else "ffmpeg $what exited with ${r.exitCode}: ${r.tail.takeLast(3).joinToString(" / ")}"
    }

    private fun finishStep(r: RenderResult) {
        val o = r.outcome
        SelfTestState.step(
            r.title,
            when (o) { is RenderOutcome.Ok -> Status.OK; is RenderOutcome.Failed -> Status.FAILED; RenderOutcome.Cancelled -> Status.SKIPPED },
            when (o) {
                is RenderOutcome.Ok -> "${SelfTestReport.seconds(r.wallMs)}, ${r.peakRssKb?.let { "${it / 1024} MB" } ?: "RSS n/a"}"
                is RenderOutcome.Failed -> o.reason
                RenderOutcome.Cancelled -> "cancelled"
            },
        )
        (o as? RenderOutcome.Ok)?.framePng?.let { SelfTestState.frame(r.id, it) }
    }

    /** `arnndn` once with the shipped RNNoise model, on 2 s of the test song; the result as a report note. */
    private suspend fun denoiseCheck(ffmpeg: String, caps: FfmpegCapabilities?, song: String): String {
        val label = "Speech denoise (arnndn)"
        fun failed(detail: String) = "Speech denoise: $detail".also { SelfTestState.step(label, Status.FAILED, detail) }
        if (caps?.let(Denoise::available) != true) return failed("this ffmpeg has no arnndn filter")
        val model = File(work, Denoise.MODEL)
        if (runCatching { context.assets.open("denoise/${Denoise.MODEL}").use { i -> model.outputStream().use { i.copyTo(it) } } }.isFailure) {
            return failed("denoise/${Denoise.MODEL} is missing from the APK")
        }
        val t0 = System.currentTimeMillis()
        val r = exec(listOf(ffmpeg, "-hide_banner", "-nostdin", "-t", "2", "-i", song, "-vn", "-af", Denoise.filter(model.absolutePath), "-f", "null", "-"))
        val ms = System.currentTimeMillis() - t0
        if (r !is Exec.Done || r.exitCode != 0) return failed("arnndn failed: " + ((r as? Exec.Done)?.tail?.takeLast(2)?.joinToString(" / ") ?: (r as Exec.CannotStart).message))
        SelfTestState.step(label, Status.OK, "2 s of sound in $ms ms")
        return "Speech denoise: arnndn with ${Denoise.MODEL} ran on 2 s of sound in $ms ms"
    }

    /**
     * A long dub's ducking (3 000 voice spans, a graph longer than one command-line argument may be) on 2 s of sound,
     * the way an export runs it: the graph from a file. The result as a report note.
     */
    private suspend fun graphFileCheck(ffmpeg: String): String {
        val label = "Long filter graph (from a file)"
        val spans = List(3_000) { k -> DubSpan(k * 1_000L + 200, k * 1_000L + 700) }
        val graph = "anullsrc=r=48000:cl=stereo:d=2,volume='${DubMixer.envelope(spans, 0.15, 1.0, 100)}':eval=frame[a]"
        val args = listOf("-hide_banner", "-y", "-nostdin", "-filter_complex", graph, "-map", "[a]", "-f", "null", "-")
        val t0 = System.currentTimeMillis()
        val r = FfmpegRunner(ProcessToolRunner(), ffmpeg, JvmFs()).render(args, work.path, 2_000)
        val ms = System.currentTimeMillis() - t0
        val kb = graph.length / 1024
        val failure = when (r) {
            is FfmpegRunner.Outcome.Rendered -> null
            is FfmpegRunner.Outcome.Failed -> "exit ${r.exitCode}: ${r.tail.takeLast(2).joinToString(" / ")}"
            is FfmpegRunner.Outcome.CannotStart -> r.message
        }
        if (failure != null) {
            SelfTestState.step(label, Status.FAILED, failure)
            return "Long filter graph: $kb KB failed: $failure"
        }
        SelfTestState.step(label, Status.OK, "$kb KB in $ms ms")
        return "Long filter graph: $kb KB read from a file ran in $ms ms"
    }

    private suspend fun exec(command: List<String>): Exec = ProcessRunner.run(command, work, SHORT_TIMEOUT_MS, keepOutput = true)

    private fun asset(path: String): String? = runCatching { context.assets.open(path).use { it.readBytes().decodeToString() } }.getOrNull()

    /** Copies assets/selftest/ (CI fixtures, tools/selftest-fixtures.sh) to the cache; null when the APK has none. */
    private fun extractFixtures(): SelfTestRenders.Inputs? {
        if (!extractFixtures(context, inDir)) return null
        val i = SelfTestRenders.Inputs(
            clip1 = File(inDir, "clip1.mp4").path,
            clip2 = File(inDir, "clip2.mp4").path,
            song = File(inDir, "song.mp3").path,
            ass = File(inDir, "lyrics.ass").path,
            fontsDir = File(inDir, "fonts").path,
            outDir = outDir.path,
        )
        return i.takeIf { listOf(it.clip1, it.clip2, it.song, it.ass).all { p -> File(p).isFile } }
    }

    companion object {
        const val REPORT = "report.md"
        private const val FIXTURES = "selftest"
        private const val TOTAL_S = 16.0
        private const val RENDER_TIMEOUT_MS = 20 * 60_000L
        private const val SHORT_TIMEOUT_MS = 60_000L
        private val TIME = Regex("""time=(\d+):(\d+):(\d+(?:\.\d+)?)""")

        /** Copies assets/selftest/ (clip1.mp4, clip2.mp4, song.mp3, lyrics.ass, fonts/) into [to]; false when missing. */
        fun extractFixtures(context: Context, to: File): Boolean {
            fun copy(path: String, to: File): Boolean {
                val children = context.assets.list(path).orEmpty()
                if (children.isEmpty()) {
                    return runCatching { context.assets.open(path).use { i -> to.outputStream().use { i.copyTo(it) } }; true }.getOrDefault(false)
                }
                to.mkdirs()
                return children.all { copy("$path/$it", File(to, it)) }
            }
            return copy(FIXTURES, to)
        }

        /** Decodes a frame PNG for the on-screen thumbnail. */
        fun thumbnail(path: String) = runCatching { BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 2 }) }.getOrNull()
    }
}
