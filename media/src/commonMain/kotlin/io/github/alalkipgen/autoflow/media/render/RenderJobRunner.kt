package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.media.audio.AudioFilters
import io.github.alalkipgen.autoflow.media.probe.MediaProbe

/**
 * Does one [RenderJob] (shared by the Android worker and desktop): probes the clips for sound when it is used,
 * reads the font size factors from the fonts dir, compiles, writes `.ass` + `.rendergraph.json`, runs ffmpeg into
 * `<name>.part.mp4` and renames it to `<name>.mp4` only on success, so a failed render never replaces a good export.
 */
class RenderJobRunner(
    private val fs: FileSystem,
    private val ffmpeg: FfmpegRunner,
    private val probe: MediaProbe,
    /** Media tasks done in this process, by [MediaTaskJob.kind] (voice removal); any other kind is ffmpeg. */
    private val inProcess: Map<String, InProcessTask> = emptyMap(),
) {
    /** Compiled [graph] of [job] with its [env]; or why it cannot be compiled. */
    private sealed interface Prepared {
        data class Ready(val env: RenderCompiler.Env, val compiled: RenderCompiler.Compiled.Ok) : Prepared

        data class Failed(val state: RenderState.Failed) : Prepared
    }

    /**
     * "Exact frame" ([ExactFrame]): the still at [atMs] of [job]'s output, written to [image] (relative to the
     * project folder or absolute; `.png` or `.jpg`). Only the clip under [atMs] is decoded. A failure never leaves a
     * half-written image: ffmpeg writes `<name>.part.<ext>` first.
     */
    suspend fun frame(job: RenderJob, atMs: Long, image: String): RenderState {
        val abs = { p: String -> if (isAbsolute(p)) p else joinPath(job.workDir, p) }
        val window = ExactFrame.window(job.graph, atMs)
        val target = abs(image)
        val ext = target.substringAfterLast('.', "png")
        val part = target.removeSuffix(".$ext") + ".part.$ext"
        val (env, compiled) = when (val p = prepare(job, window.graph, assPath = "$target.ass", outputPath = part)) {
            is Prepared.Failed -> return p.state
            is Prepared.Ready -> p.env to p.compiled
        }
        try {
            fs.createDirectories(target.substringBeforeLast('/', "."))
            compiled.ass?.let { fs.writeDurably(env.assPath, it.encodeToByteArray()) }
            compiled.layerAssFiles.forEach { (path, text) -> fs.writeDurably(path, text.encodeToByteArray()) }
        } catch (e: Exception) {
            return RenderState.Failed("cannot write to ${target.substringBeforeLast('/')}: ${e.message}")
        }
        val args = ExactFrame.stillArgs(compiled.args, window.seekMs, part)
        return when (val r = ffmpeg.render(args, job.workDir, compiled.durationMs)) {
            is FfmpegRunner.Outcome.CannotStart -> RenderState.Failed("ffmpeg cannot start: ${r.message}")
            is FfmpegRunner.Outcome.Failed ->
                RenderState.Failed(if (r.timedOut) "ffmpeg took too long and was stopped" else "ffmpeg failed (exit ${r.exitCode})", r.tail)
            is FfmpegRunner.Outcome.Rendered -> try {
                if (!fs.exists(part)) return RenderState.Failed("ffmpeg wrote no frame at ${RenderCompiler.sec(atMs)} s")
                fs.atomicMove(part, target)
                RenderState.Done(target, r.wallMs, compiled.durationMs, r.maxRssKb)
            } catch (e: Exception) {
                RenderState.Failed("cannot save $target: ${e.message}")
            }
        }
    }

    /** Probes the clips (for sound) and the sources, reads the font factors and compiles [graph]. */
    private suspend fun prepare(job: RenderJob, graph: RenderGraph, assPath: String, outputPath: String): Prepared {
        val abs = { p: String -> if (isAbsolute(p)) p else joinPath(job.workDir, p) }
        val clipSound = graph.voice?.let { it.clipsVolume > 0 || graph.hasFilm } ?: (graph.audio == null || !graph.audio.muteClips)
        val media = mutableMapOf<ArtifactId, RenderCompiler.ClipMedia>()
        for (id in graph.clips.mapNotNull { it.artifact }.distinct()) {
            val path = job.files[id.value]?.let(abs) ?: continue
            val hasAudio = if (clipSound) {
                when (val r = probe.probe(path, job.workDir)) {
                    is MediaProbe.Result.Ok -> r.info.hasAudio
                    is MediaProbe.Result.Failed -> return Prepared.Failed(RenderState.Failed("cannot read the video $id: ${r.reason}"))
                }
            } else {
                false
            }
            media[id] = RenderCompiler.ClipMedia(path, hasAudio)
        }
        val sources = mutableMapOf<String, RenderCompiler.ClipMedia>()
        for (src in graph.clips.filter { it.artifact == null }.mapNotNull { it.source }.distinct()) {
            val path = abs(src)
            if (!fs.exists(path)) continue
            val info = if (clipSound) {
                when (val r = probe.probe(path, job.workDir)) {
                    is MediaProbe.Result.Ok -> r.info
                    is MediaProbe.Result.Failed -> return Prepared.Failed(RenderState.Failed("cannot read $src: ${r.reason}"))
                }
            } else {
                null
            }
            sources[src] = RenderCompiler.ClipMedia(path, info?.hasAudio == true, info?.audioLeadMs ?: 0)
        }
        val fontsDir = abs(job.fontsDir)
        val scales = fontScales(fontsDir)
        val fallback = fontFallback(fontsDir)
        val env = RenderCompiler.Env(
            resolve = { media[it] },
            songPath = job.songPath?.let(abs),
            assPath = assPath,
            fontsDir = fontsDir,
            outputPath = outputPath,
            assScale = { scales[it] },
            placeholderFont = job.placeholderFont,
            resolveSource = { sources[it] },
            voicePath = { f -> abs(f).takeIf { fs.exists(it) } },
            backgroundImageFile = graph.backgroundImageFile?.let { abs(it).takeIf { p -> fs.exists(p) } },
            // Layer images: an artifact id (`im_…`) through the job's files, else a project path such as
            // the Brand Kit watermark; null when the file is not there, which fails the compile.
            resolveLayerImage = { image -> abs(job.files[image] ?: image).takeIf { p -> fs.exists(p) } },
            fallback = fallback,
        )
        return when (val c = RenderCompiler.compile(graph, env)) {
            is RenderCompiler.Compiled.Invalid -> Prepared.Failed(RenderState.Failed(c.reason))
            is RenderCompiler.Compiled.Ok -> Prepared.Ready(env, c)
        }
    }

    suspend fun run(job: RenderJob, onProgress: (FfmpegProgress.Progress) -> Unit = {}): RenderState {
        job.mediaTask?.let { return runTask(job.workDir, it, onProgress) }
        val abs = { p: String -> if (isAbsolute(p)) p else joinPath(job.workDir, p) }
        val graph = job.graph
        val out = abs(job.outputName)
        val (env, compiled) = when (val p = prepare(job, graph, assPath = "$out.ass", outputPath = partPath(job))) {
            is Prepared.Failed -> return p.state
            is Prepared.Ready -> p.env to p.compiled
        }
        try {
            fs.createDirectories(out.substringBeforeLast('/', "."))
            compiled.ass?.let { fs.writeDurably(env.assPath, it.encodeToByteArray()) }
            compiled.layerAssFiles.forEach { (path, text) -> fs.writeDurably(path, text.encodeToByteArray()) }
            fs.writeDurably("$out.rendergraph.json", CoreJson.encodeToString(RenderGraph.serializer(), graph).encodeToByteArray())
        } catch (e: Exception) {
            return RenderState.Failed("cannot write to ${out.substringBeforeLast('/')}: ${e.message}")
        }
        // Two-pass loudness: pass 1 runs only the sound chains with a measuring `loudnorm`
        // (no picture, nothing written); its JSON numbers go into pass 2 — the real render — as measured_I / TP /
        // LRA / thresh / offset. Numbers missing or not finite (silence, a failed pass) → the one-pass `loudnorm`
        // the graph was compiled with, and the result says so ([RenderState.Loudness]).
        var loudness: RenderState.Loudness? = null
        val args = graph.voice?.loudnessLufs?.let { lufs ->
            val measureArgs = compiled.measureArgs ?: return@let null
            val measured = AudioFilters.parseMeasurement(ffmpeg.measure(measureArgs, job.workDir, compiled.durationMs))
            if (measured == null) {
                loudness = RenderState.Loudness(lufs, null, "the loudness could not be measured, so one-pass loudnorm was used")
                return@let null
            }
            when (val c2 = RenderCompiler.compile(graph, env, measured)) {
                is RenderCompiler.Compiled.Ok -> c2.args.also { loudness = RenderState.Loudness(lufs, measured, null) }
                is RenderCompiler.Compiled.Invalid -> return RenderState.Failed(c2.reason)
            }
        } ?: compiled.args

        return when (val r = ffmpeg.render(args, job.workDir, compiled.durationMs, onProgress = onProgress)) {
            is FfmpegRunner.Outcome.CannotStart -> RenderState.Failed("ffmpeg cannot start: ${r.message}")
            is FfmpegRunner.Outcome.Failed ->
                RenderState.Failed(if (r.timedOut) "ffmpeg took too long and was stopped" else "ffmpeg failed (exit ${r.exitCode})", r.tail)
            is FfmpegRunner.Outcome.Rendered -> try {
                fs.atomicMove(env.outputPath, "$out.mp4")
                job.srt?.let { fs.writeDurably("$out.srt", it.encodeToByteArray()) }
                RenderState.Done("$out.mp4", r.wallMs, compiled.durationMs, r.maxRssKb, loudness).also { done ->
                    // How this render ended, beside the mp4 for the Export screen after a restart. Best effort:
                    // the video is already saved, and a missing or stale record is simply not shown (RenderResult.read).
                    val sync = syncCheck(done.output, job.workDir, compiled.durationMs, graph.output.fps.toDouble())
                        ?.let { it.withDrift(pictureDrift(job, done.output, r.wallMs)) }
                    runCatching { fs.writeDurably(RenderResult.path(done.output), RenderResult.of(done, fs.size(done.output), sync).encode()) }
                }
            } catch (e: Exception) {
                RenderState.Failed("cannot save $out.mp4: ${e.message}")
            }
        }
    }

    /** A [MediaTaskJob]: ffmpeg into its part file, then the rename; an output already there is the result. */
    private suspend fun runTask(workDir: String, task: MediaTaskJob, onProgress: (FfmpegProgress.Progress) -> Unit): RenderState {
        val out = MediaTaskJob.absolute(workDir, task.output)
        if (fs.exists(out)) return RenderState.Done(out, 0, task.durationMs, null)
        val part = task.partPath(workDir)
        try {
            fs.createDirectories(out.substringBeforeLast('/', "."))
        } catch (e: Exception) {
            return RenderState.Failed("cannot write to ${out.substringBeforeLast('/')}: ${e.message}")
        }
        inProcess[task.kind]?.let { own -> return runOwn(own, workDir, task, out, part, onProgress) }
        val args = task.args.map { if (it == MediaTaskJob.PART) part else it }
        return when (val r = ffmpeg.render(args, workDir, task.durationMs, onProgress = onProgress)) {
            is FfmpegRunner.Outcome.CannotStart -> RenderState.Failed("ffmpeg cannot start: ${r.message}")
            is FfmpegRunner.Outcome.Failed ->
                RenderState.Failed(if (r.timedOut) "ffmpeg took too long and was stopped" else "ffmpeg failed (exit ${r.exitCode})", r.tail)
            is FfmpegRunner.Outcome.Rendered -> try {
                if (!fs.exists(part)) return RenderState.Failed("ffmpeg wrote nothing to ${part.substringAfterLast('/')}")
                fs.atomicMove(part, out)
                RenderState.Done(out, r.wallMs, task.durationMs, r.maxRssKb).also { done ->
                    // A finished dub or burned video: its sync check beside it, as for a render (best effort).
                    if (task.kind in SYNC_CHECKED) {
                        val sync = syncCheck(out, workDir, task.durationMs, null)
                            ?.let { s -> task.syncSource?.let { s.withDrift(soundDrift(workDir, task, out, r.wallMs)) } ?: s }
                        runCatching { fs.writeDurably(RenderResult.path(out), RenderResult.of(done, fs.size(out), sync).encode()) }
                    }
                }
            } catch (e: Exception) {
                RenderState.Failed("cannot save $out: ${e.message}")
            }
        }
    }

    /** An [InProcessTask]: its own work into [part], then the same rename as an ffmpeg task. */
    private suspend fun runOwn(own: InProcessTask, workDir: String, task: MediaTaskJob, out: String, part: String,
        onProgress: (FfmpegProgress.Progress) -> Unit): RenderState {
        val started = kotlin.time.TimeSource.Monotonic.markNow()
        val state = own.run(task, workDir, part) { f ->
            val fraction = f.coerceIn(0.0, 1.0)
            onProgress(FfmpegProgress.Progress((task.durationMs * fraction).toLong(), fraction, null, false))
        }
        if (state !is RenderState.Done) return state
        return try {
            if (!fs.exists(part)) return RenderState.Failed("${task.kind} wrote nothing to ${part.substringAfterLast('/')}")
            fs.atomicMove(part, out)
            RenderState.Done(out, started.elapsedNow().inWholeMilliseconds, task.durationMs, state.maxRssKb)
        } catch (e: Exception) {
            RenderState.Failed("cannot save $out: ${e.message}")
        }
    }

    /** Family → libass size factor for every `.ttf` / `.otf` in [dir] (unreadable fonts are skipped). */
    private fun fontScales(dir: String): Map<String, Double> = runCatching {
        fs.list(dir).filter { it.lowercase().endsWith(".ttf") || it.lowercase().endsWith(".otf") }
            .mapNotNull { name -> runCatching { FontInfo.parse(fs.read(joinPath(dir, name))) }.getOrNull() }
            .associate { it.family to it.assScale }
    }.getOrDefault(emptyMap())

    /** Every font in [dir] (`.ttf` / `.otf` / `.ttc`) with its characters, for the captions' fallback; null = none. */
    private fun fontFallback(dir: String): FontFallback? = runCatching {
        fs.list(dir).filter { n -> FONT_TYPES.any { n.lowercase().endsWith(it) } }.sorted()
            .mapNotNull { name -> runCatching { FontFallback.Face.of(fs.read(joinPath(dir, name))) }.getOrNull() }
            .takeIf { it.isNotEmpty() }?.let(::FontFallback)
    }.getOrNull()

    /** Sync check of the finished [file] made for [totalMs] at [fps]; null when it cannot be read (never a failure). */
    private suspend fun syncCheck(file: String, workDir: String, totalMs: Long, fps: Double?): SyncCheck? =
        runCatching { probe.streams(file, workDir) }.getOrNull()?.let { SyncCheck.of(it, totalMs, fps) }

    /**
     * Drift probes ([DriftProbe]) of a finished render [video]: the largest drift in ms at the probed cuts, null when
     * none could tell (a graph with crossfades is not probed: its frames need the whole graph). Never a failure. The
     * last cut is always probed; each other only while the probes have taken under 5 % of the render's [wallMs].
     */
    internal suspend fun pictureDrift(job: RenderJob, video: String, wallMs: Long = Long.MAX_VALUE): Long? {
        val graph = job.graph
        val fps = graph.output.fps
        if (fps <= 0 || graph.clips.any { it.crossfadeMs > 0 }) return null
        val dir = joinPath(job.workDir, PROBE_DIR)
        val drifts = budgeted(DriftProbe.clips(graph).reversed(), wallMs) { k ->
            val n = DriftProbe.frame(graph, k)
            probing(dir, "$k") { planned, strip ->
                val window = ExactFrame.window(graph, DriftProbe.frameMs(n, fps))
                val compiled = (prepare(job, window.graph, assPath = "$planned.ass", outputPath = planned) as? Prepared.Ready)?.compiled
                    ?: return@probing null
                try {
                    compiled.ass?.let { fs.writeDurably("$planned.ass", it.encodeToByteArray()) }
                    compiled.layerAssFiles.forEach { (path, text) -> fs.writeDurably(path, text.encodeToByteArray()) }
                    val from = DriftProbe.stripFrom(n)
                    if (!probeRun(DriftProbe.plannedArgs(compiled.args, window.seekMs, planned), job.workDir)) return@probing null
                    if (!probeRun(DriftProbe.stripArgs(video, from, 2 * DriftProbe.REACH + 1, fps, strip), job.workDir)) return@probing null
                    val i = DriftProbe.match(fs.read(planned), fs.read(strip)) ?: return@probing null
                    kotlin.math.abs(i - (n - from)) * 1000 / fps
                } finally {
                    compiled.layerAssFiles.keys.forEach { runCatching { fs.deleteFile(it) } }
                }
            }
        }
        return drifts.maxOrNull()
    }

    /** Drift probes of a finished dub [video]: its sound against the source's own at each point; null = none could tell. */
    internal suspend fun soundDrift(workDir: String, task: MediaTaskJob, video: String, wallMs: Long = Long.MAX_VALUE): Long? {
        val source = MediaTaskJob.absolute(workDir, task.syncSource ?: return null)
        val dir = joinPath(workDir, PROBE_DIR)
        return budgeted(DriftProbe.windows(task.durationMs).reversed(), wallMs) { from ->
            probing(dir, "s$from") { src, out ->
                if (!probeRun(DriftProbe.soundArgs(source, from, src, task.syncLeadMs), workDir)) return@probing null
                if (!probeRun(DriftProbe.soundArgs(video, from, out), workDir)) return@probing null
                DriftProbe.lagMs(DriftProbe.samples(fs.read(src)), DriftProbe.samples(fs.read(out)))?.let { kotlin.math.abs(it) }
            }
        }.maxOrNull()
    }

    /** [probe] of each point from the last, the first always and the rest while under 5 % of [wallMs]; the results. */
    private suspend fun <T> budgeted(points: List<T>, wallMs: Long, probe: suspend (T) -> Long?): List<Long> {
        val started = kotlin.time.TimeSource.Monotonic.markNow()
        val out = mutableListOf<Long>()
        for ((i, p) in points.withIndex()) {
            if (i > 0 && started.elapsedNow().inWholeMilliseconds * 20 >= wallMs) break
            probe(p)?.let(out::add)
        }
        return out
    }

    /** One probe with two scratch files in [dir], deleted after; any error is "cannot tell" (a stop still stops). */
    private suspend fun probing(dir: String, name: String, block: suspend (String, String) -> Long?): Long? {
        val a = joinPath(dir, "$name-a.raw")
        val b = joinPath(dir, "$name-b.raw")
        return try {
            fs.createDirectories(dir)
            block(a, b)
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            listOf(a, b, "$a.ass").forEach { runCatching { fs.deleteFile(it) } }
        }
    }

    private suspend fun probeRun(args: List<String>, workDir: String): Boolean =
        ffmpeg.render(args, workDir, DriftProbe.WINDOW_MS, timeoutMs = PROBE_TIMEOUT_MS) is FfmpegRunner.Outcome.Rendered &&
            fs.exists(args.last())

    companion object {
        private val FONT_TYPES = listOf(".ttf", ".otf", ".ttc")
        private const val PROBE_DIR = ".cache/sync-probe"
        private const val PROBE_TIMEOUT_MS = 120_000L

        /** Media tasks whose output is a finished video: the dub export and the burned subtitles. */
        val SYNC_CHECKED = setOf(io.github.alalkipgen.autoflow.media.audio.DubMixer.EXPORT, MediaTaskJob.SUBTITLE_BURN)

        /**
         * Where [run] writes [job]'s video before the rename: `<workDir>/<outputName>.part.mp4` (a media task: its
         * [MediaTaskJob.partPath]). Owned by that job
         * alone, so the queue deletes it after a cancel or a failure — never the finished `<name>.mp4`.
         */
        fun partPath(job: RenderJob): String = job.mediaTask?.partPath(job.workDir)
            ?: (job.outputName.let { if (isAbsolute(it)) it else joinPath(job.workDir, it) } + ".part.mp4")

        private fun isAbsolute(p: String) = p.startsWith("/") || (p.length > 2 && p[1] == ':' && (p[2] == '/' || p[2] == '\\'))
    }
}
