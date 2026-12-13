package io.github.alalkipgen.autoflow.ui.export

import io.github.alalkipgen.autoflow.media.audio.TakeWords
import io.github.alalkipgen.autoflow.ui.recap.TakeOnsets
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.ProjectWrites
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.recap.RecapStory
import io.github.alalkipgen.autoflow.core.recap.Layer
import io.github.alalkipgen.autoflow.core.recap.LayerParams
import io.github.alalkipgen.autoflow.core.recap.LayerType
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.StateFlow
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.probe.FrameGrab
import io.github.alalkipgen.autoflow.media.probe.MediaInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.alalkipgen.autoflow.media.render.ExactFrame
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.render.FontFallback
import io.github.alalkipgen.autoflow.media.render.FontInfo
import io.github.alalkipgen.autoflow.media.render.Quality
import io.github.alalkipgen.autoflow.media.render.RecapRender
import io.github.alalkipgen.autoflow.media.render.RenderJob
import io.github.alalkipgen.autoflow.media.render.RenderJobRunner
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.core.text.CaptionWidths
import io.github.alalkipgen.autoflow.ui.settings.BuiltInFonts
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import io.github.alalkipgen.autoflow.ui.theme.UiFont
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The Movie Recap render job and its "Exact frames", shared by the Style controls on the Recap screen
 * and the Export screen so both use one graph: [job] is exactly what Export renders, [frame] is one still of it made
 * by the export compiler ([RenderJobRunner.frame]) into `.cache/frames/<t>.png`. One ffmpeg at a time.
 */
class RecapFrames(
    private val session: ProjectSession,
    private val settings: SettingsStore,
    private val fs: FileSystem,
    private val media: MediaTools? = null,
    private val builtInFonts: BuiltInFonts? = null,
    /** The Library snapshot used by preview, Exact frames, export and their stale checks. */
    val lexicon: StateFlow<Lexicon>? = null,
    private val previewCacheDir: String? = null,
    /** Smart Fit limits from `config/tools.json`: the same fit as the screens. */
    private val smartFit: io.github.alalkipgen.autoflow.core.recap.SmartFitConfig = io.github.alalkipgen.autoflow.core.recap.SmartFitConfig(),
    /** `config/tools.json` subtitles: the Short / Long ratio of the Recap caption fit. */
    private val subtitles: io.github.alalkipgen.autoflow.core.config.ToolsConfig.Subtitles = io.github.alalkipgen.autoflow.core.config.ToolsConfig.Subtitles(),
    /**
     * The device's font folders a missing caption character is taken from; null = Android's (`/system/fonts`,
     * `/product/fonts`) on Android, none on a computer, whose libass asks fontconfig itself.
     */
    private val deviceFontDirs: List<String>? = null,
) {
    private val lock = Mutex()

    /** What each device font draws (null = nothing libass can), read once ([installFont]). */
    @kotlin.concurrent.Volatile
    private var deviceFaces: Map<String, FontFallback.Face?> = emptyMap()
    private val posterLock = Mutex()

    internal data class PreviewMedia(val info: MediaInfo, val poster: ByteArray?)
    internal fun previewVlcDir() = media?.vlcDir()

    /** Read the actual encoded asset, not the project setting. Use one bounded app-cache scratch slot. */
    internal suspend fun inspectPreview(path: String): PreviewMedia? = withContext(Dispatchers.Default) {
        val runner = media?.runner ?: return@withContext null
        val probe = media.ffprobe() ?: return@withContext null
        val info = (MediaProbe(runner, probe).probe(path, MediaTools.parentOf(path)) as? MediaProbe.Result.Ok)?.info
            ?.takeIf { it.hasVideo && (it.width ?: 0) > 0 && (it.height ?: 0) > 0 } ?: return@withContext null
        val dir = previewCacheDir
        val ffmpeg = media.ffmpeg()
        val poster = if (dir == null || ffmpeg == null) null else posterLock.withLock {
            val target = joinPath(dir, "poster.jpg")
            if (runCatching { fs.createDirectories(dir) }.isFailure) null
            else if (FrameGrab(runner, ffmpeg).thumb(path, 0L, target, dir, width = 480) == FrameGrab.Result.Ok)
                runCatching { fs.read(target) }.getOrNull() else null
        }
        PreviewMedia(info, poster)
    }

    class LyricFont(val family: String, val fileName: String, val bytes: ByteArray)

    /** A finished still: [file] (absolute) and its PNG / JPEG bytes, at [atMs] of the output. */
    data class Frame(val atMs: Long, val file: String, val bytes: ByteArray) {
        override fun equals(other: Any?) = other is Frame && other.atMs == atMs && other.file == file && other.bytes.contentEquals(bytes)
        override fun hashCode() = 31 * (31 * atMs.hashCode() + file.hashCode()) + bytes.contentHashCode()
    }

    sealed interface Result {
        data class Ok(val frame: Frame) : Result

        data class Failed(val reason: String) : Result
    }

    /**
     * The Burmese font (Pyidaungsu, else Noto Sans Myanmar; regular weight first) from Settings or built in, or null.
     * A project from a render package carries the font its render used in `fonts/`; then only those
     * count, so the video looks the same on the phone, the PC and the server that renders it.
     */
    fun font(projectDir: String? = session.open?.dir): LyricFont? {
        val paths = projectDir?.let(::packagedFonts).orEmpty().ifEmpty { BuiltInFonts.withBuiltIns(settings.state.value.fontPaths, builtInFonts) }
        val read = paths.mapNotNull { path ->
            val bytes = runCatching { fs.read(path) }.getOrNull() ?: return@mapNotNull null
            val info = FontInfo.parse(bytes) ?: return@mapNotNull null
            Triple(path, bytes, UiFont.Candidate(path, info.family, FontInfo.weightClass(bytes) ?: 400))
        }
        val best = UiFont.pick(read.map { it.third }).firstOrNull() ?: return null
        val (path, bytes, _) = read.first { it.first == best.path }
        val ext = path.substringAfterLast('.', "ttf").lowercase().takeIf { it == "ttf" || it == "otf" } ?: "ttf"
        val safe = best.family.filter { it.isLetterOrDigit() }.ifEmpty { "lyrics" }
        return LyricFont(best.family, "$safe.$ext", bytes)
    }

    private fun packagedFonts(dir: String): List<String> = runCatching {
        val fonts = joinPath(dir, PACKAGED_FONTS_DIR)
        if (!fs.exists(fonts)) emptyList()
        else fs.list(fonts).filter { it.substringAfterLast('.').lowercase() in setOf("ttf", "otf") }.sorted().map { joinPath(fonts, it) }
    }.getOrDefault(emptyList())

    /** The caption font's family for measuring lines ([font]'s), read once per font list; null = none. */
    fun fontFamily(projectDir: String? = session.open?.dir): String? {
        val key = projectDir?.let(::packagedFonts).orEmpty().ifEmpty { BuiltInFonts.withBuiltIns(settings.state.value.fontPaths, builtInFonts) }
        familyCache?.takeIf { it.first == key }?.let { return it.second }
        return font(projectDir)?.family.also { familyCache = key to it }
    }

    private var familyCache: Pair<List<String>, String?>? = null

    /**
     * Copies [font] into the project's `.cache/fonts` (libass reads fonts only from there), and built-in Pyidaungsu
     * beside it: the `.ass` draws the characters the caption font lacks (Noto Sans Myanmar has no Latin letters or
     * digits) in Pyidaungsu, and Android's libass has no fontconfig to find another font. For the characters of [text]
     * neither has (Chinese, Japanese, emoji, ♪ …) it copies the first other font that has them — the Settings fonts, the
     * built-in ones, then the device's own ([deviceFontDirs]) — which the `.ass` names ([fallback]). Only outlines count
     * (libass draws no colour bitmaps, so Android's emoji font is never one). A character no font has never stops the
     * burn: it stays in the caption font for the system to draw. Null = done; else why not.
     */
    fun installFont(open: OpenProject, font: LyricFont?, text: String = ""): String? {
        font ?: return null
        val fallback = if (font.family == CaptionWidths.FALLBACK_FAMILY) null
            else builtInFonts?.paths?.firstOrNull { it.substringAfterLast('/').substringAfterLast('\\') == FALLBACK_FILE }
                ?.let { p -> runCatching { fs.read(p) }.getOrNull() }
        listOfNotNull(font.fileName to font.bytes, fallback?.let { FALLBACK_FILE to it }).forEach { (name, bytes) ->
            copyFont(open, name, bytes)?.let { return it }
        }
        val main = FontFallback.Face.of(font.bytes) ?: return null
        val pyidaungsu = fallback?.let { FontFallback.Face.of(it) }
        var needed = FontFallback.codePoints(text)
            .filter { FontFallback.needsGlyph(it) && !FontFallback.isMark(it) && !main.has(it) && pyidaungsu?.has(it) != true }.distinct()
        if (needed.isEmpty()) return null
        val skip = setOfNotNull(main.family, pyidaungsu?.family)
        for ((path, device) in fallbackCandidates()) {
            if (needed.isEmpty()) break
            // The device's fonts do not change while the app runs: each is read for what it draws once.
            val known = if (device) deviceFaces[path] else null
            if (device && known == null && path in deviceFaces) continue
            var bytes = if (known == null) runCatching { fs.read(path) }.getOrNull() else null
            val face = known ?: bytes?.let { FontFallback.Face.of(it) }
            if (device && known == null) deviceFaces = deviceFaces + (path to face)
            if (face == null || face.family in skip) continue
            val covers = needed.filter(face::has)
            if (covers.isEmpty()) continue
            bytes = bytes ?: runCatching { fs.read(path) }.getOrNull() ?: continue
            val ext = path.substringAfterLast('.', "ttf").lowercase().takeIf { it in FONT_TYPES } ?: "ttf"
            copyFont(open, "fallback-${face.family.filter { it.isLetterOrDigit() }.ifEmpty { "font" }}.$ext", bytes)?.let { return it }
            needed = needed - covers.toSet()
        }
        return null
    }

    /** The fonts in the project's `.cache/fonts`, for the characters a caption's own font has not; null = none. */
    fun fallback(open: OpenProject): FontFallback? = runCatching {
        val dir = joinPath(open.dir, FONTS_DIR)
        fs.list(dir).filter { n -> n.substringAfterLast('.').lowercase() in FONT_TYPES }.sorted()
            .mapNotNull { name -> runCatching { FontFallback.Face.of(fs.read(joinPath(dir, name))) }.getOrNull() }
            .takeIf { it.isNotEmpty() }?.let(::FontFallback)
    }.getOrNull()

    /** Writes [bytes] as [fileName] in `.cache/fonts` unless the same file is there; null = done. */
    private fun copyFont(open: OpenProject, fileName: String, bytes: ByteArray): String? = runCatching {
        fs.createDirectories(joinPath(open.dir, FONTS_DIR))
        val target = joinPath(joinPath(open.dir, FONTS_DIR), fileName)
        if (fs.exists(target) && fs.read(target).contentEquals(bytes)) return null
        fs.writeDurably("$target.tmp", bytes)
        fs.atomicMove("$target.tmp", target)
    }.exceptionOrNull()?.let { "Cannot copy the font into the project: ${it.message}" }

    /**
     * Fonts to take a missing character from, in order: Settings, built in, then the device's own ([deviceFontDirs]),
     * its usual text fonts first (Roboto, Noto CJK, symbols) so a digit is not drawn in a clock or handwriting font.
     */
    private fun fallbackCandidates(): Sequence<Pair<String, Boolean>> = sequence {
        yieldAll(BuiltInFonts.withBuiltIns(settings.state.value.fontPaths, builtInFonts).map { it to false })
        for (dir in deviceFontDirs ?: if (isAndroid()) SYSTEM_FONT_DIRS else emptyList()) {
            val names = runCatching { if (fs.exists(dir)) fs.list(dir) else emptyList() }.getOrDefault(emptyList())
            yieldAll(names.filter { n -> n.substringAfterLast('.').lowercase() in FONT_TYPES }
                .sortedWith(compareBy<String>({ n -> PREFERRED_FALLBACKS.indexOfFirst { n.startsWith(it, ignoreCase = true) }.let { if (it < 0) Int.MAX_VALUE else it } }, { it }))
                .map { joinPath(dir, it) to true })
        }
    }

    /** Android: its ffmpeg finds no font by itself (a computer's libass asks fontconfig for a missing character). */
    private fun isAndroid(): Boolean = runCatching { fs.exists("/system/fonts") && !fs.exists("/etc/fonts") }.getOrDefault(false)

    /** The story of [open] — read from [open]'s own folder, not whichever project is open by the time this runs. */
    internal fun story(open: OpenProject): RecapStory? {
        val id = open.project.recap?.story ?: return null
        val bytes = (ArtifactStore(fs, open.dir).readBytes(id) as? CoreResult.Ok)?.value ?: return null
        return runCatching { io.github.alalkipgen.autoflow.core.model.CoreJson.decodeFromString(RecapStory.serializer(), bytes.decodeToString()) }.getOrNull()
    }

    /** `artifacts/<file>` of [id] in [open]'s folder when the file is there. */
    private fun artifactFile(open: OpenProject, id: ArtifactId): String? {
        val artifact = (ArtifactStore(fs, open.dir).get(id) as? CoreResult.Ok)?.value ?: return null
        return joinPath(ArtifactStore.ARTIFACTS_DIR, artifact.file).takeIf { fs.exists(joinPath(open.dir, it)) }
    }

    /**
     * The recap render: movie clips, takes, looks, captions (burned in when wanted and a font is set) + `.srt`;
     * [movieSound] = the movie's music & effects from voice removal, played as the movie's sound.
     */
    /**
     * Take onset before a render: the takes of [open] saved without it are measured and saved, so the render cuts each
     * take's lead; the project as it is now. The saved file decides, not [open]: the preview may already show onsets
     * measured in memory ([ProjectSession.rememberOnsets]), which the first render saves as they are. Browsing changes no file.
     */
    fun withOnsets(open: OpenProject): OpenProject =
        if (TakeOnsets.scan(session, fs, open.dir, open.project.id, known = open.project.recap?.takes.orEmpty()))
            session.projectAt(open.dir)?.let { open.copy(project = it) } ?: open
        else open

    fun job(open: OpenProject, quality: Quality, font: String?, name: String, title: String, movieSound: String? = null): RenderJob? {
        val recap = open.project.recap ?: return null
        val story = story(open) ?: return null
        if (recap.movie == null) return null
        // Use per-recap output ratio when set; fall back to project-level ratio.
        val ratio = recap.visual.outputRatio ?: open.project.settings.ratio
        // v2-native: every clip of every block, all layers, the chosen take, the caption chunk edges.
        return RecapRender.job(
            recap, story, ratio, open.dir, quality, { artifactFile(open, it.audio) }, font, FONTS_DIR,
            outputName = name,
            title = title,
            bgmFile = recap.audio.bgm?.let { artifactFile(open, it) },
            // Layer images are artifacts (`im_…`); the watermark is a project path the runner finds itself.
            imageFile = { id -> ArtifactId(id).takeIf { it.isWellFormed }?.let { artifactFile(open, it) } },
            lexicon = lexicon?.value ?: Lexicon.EMPTY,
            fit = smartFit,
            movieSound = movieSound,
            subtitles = subtitles,
            takeWords = { file: String, text: String -> TakeWords.load(fs, joinPath(open.dir, file), text) }.takeIf { open.project.settings.wordKaraoke },
        )
    }

    /**
     * Output times worth a look (pre-flight thumbnails): the middle of each caption cue, else of each clip —
     * at most [max], spread over the whole recap.
     */
    fun sampleTimes(max: Int = 6, open: OpenProject? = session.open): List<Long> {
        open ?: return emptyList()
        val job = job(open, Quality.PREVIEW, font()?.family, "exports/preview", "frames") ?: return emptyList()
        return spread(sampleCandidates(job), max)
    }

    /** The time the Style preview's Exact frame shows: the first caption's middle, else the first clip's. */
    fun firstTime(open: OpenProject? = session.open): Long? = sampleTimes(1, open).firstOrNull()

    /**
     * What a frame of [open] would show, as a stable hash of its Preview render job (graph, files, captions): equal
     * hashes = the same picture, so a thumbnail made from another hash is out of date. Null = no job (yet).
     */
    fun fingerprint(open: OpenProject? = session.open): String? {
        open ?: return null
        val job = job(open, Quality.PREVIEW, font()?.family, "exports/preview", "frames") ?: return null
        return Sha256.hex(FINGERPRINT_JSON.encodeToString(RenderJob.serializer(), job).encodeToByteArray())
    }

    /**
     * Renders the still at [atMs] of the recap ([quality]: Preview = 540p, quick; Export = the export size) into
     * [image] (relative to the project; default `.cache/frames/<t>.png`). [extra] may add to the graph (the Publish
     * Kit's title layer). [open] = the project to render (default: the one open now); its own folder is used
     * throughout, so a project switched to meanwhile is never read or written.
     */
    suspend fun frame(
        atMs: Long,
        quality: Quality = Quality.PREVIEW,
        image: String = joinPath(FRAMES_DIR, ExactFrame.cacheName(atMs)),
        extra: (RenderJob) -> RenderJob = { it },
        open: OpenProject? = session.open,
    ): Result {
        open ?: return Result.Failed("No project is open.")
        val tools = media ?: return Result.Failed(NO_FFMPEG)
        val runner = tools.runner ?: return Result.Failed(NO_FFMPEG)
        val ffmpeg = tools.ffmpeg() ?: return Result.Failed(NO_FFMPEG)
        val font = font()
        val job = job(open, quality, font?.family, "exports/frame", "Exact frame")?.let(extra)
            ?: return Result.Failed("Import the movie and write the script first.")
        return lock.withLock {
            val release = ProjectWrites.awaitWriter(fs.canonicalPath(open.dir))
            try {
                if (session.projectAt(open.dir)?.id != open.project.id) return@withLock Result.Failed("Project unavailable")
                installFont(open, font, job.graph.overlays.joinToString("\n") { it.text })?.let { return@withLock Result.Failed(it) }
                val ffprobe = tools.ffprobe() ?: ffmpeg
                when (val r = RenderJobRunner(fs, FfmpegRunner(runner, ffmpeg, fs), MediaProbe(runner, ffprobe)).frame(job, atMs, image)) {
                    is RenderState.Done -> runCatching { fs.read(r.output) }.getOrNull()?.let { Result.Ok(Frame(atMs, r.output, it)) }
                        ?: Result.Failed("The frame was made but cannot be read.")
                    is RenderState.Failed -> Result.Failed(listOf(r.reason, r.tail.lastOrNull { it.isNotBlank() }.orEmpty()).filter { it.isNotBlank() }.joinToString(": "))
                    else -> Result.Failed("The frame was not made.")
                }
            } finally { release() }
        }
    }

    /**
     * The Publish Kit thumbnail: the export-size frame of [open] at [atMs] with [title] as a TEXT layer on
     * the lower third and no burned-in captions (they would cover the title), into [image] (`exports/<name>.thumb.jpg`).
     */
    suspend fun thumbnail(open: OpenProject, atMs: Long, title: String, image: String): Result {
        if (title.isBlank()) return Result.Failed("Write the video title first.")
        val family = font()?.family
        return frame(atMs, Quality.EXPORT, image, extra = { withTitle(it, title, family) }, open = open)
    }

    companion object {
        const val FONTS_DIR = ".cache/fonts"

        /** The built-in font the `.ass` falls back to, installed beside every caption font. */
        const val FALLBACK_FILE = "Pyidaungsu-Regular.ttf"

        /** Android's font folders. */
        private val SYSTEM_FONT_DIRS = listOf("/system/fonts", "/product/fonts")

        /** Android fonts tried first for a missing character (file name starts), before the rest by name. */
        private val PREFERRED_FALLBACKS = listOf("Roboto-Regular", "NotoSansCJK-Regular", "NotoSerifCJK-Regular", "NotoSansSymbols-Regular",
            "NotoSansSymbols2-Regular", "DroidSansFallback", "NotoSans-Regular", "Roboto")
        private val FONT_TYPES = setOf("ttf", "otf", "ttc")
        /** A render package's font folder (`RenderPackage.FONTS` in :platform). */
        const val PACKAGED_FONTS_DIR = "fonts"
        const val FRAMES_DIR = ".cache/frames"
        private val FINGERPRINT_JSON = Json { encodeDefaults = true }

        /** Where the thumbnail's title goes: the lower third, inside the frame ([x, y, w, h] of the output). */
        val TITLE_RECT = listOf(0.06f, 0.64f, 0.88f, 0.28f)

        /**
         * [job] with [title] as the topmost TEXT layer over the whole output, in [font] (the captions' Burmese font;
         * named on the layer because the captions it would otherwise borrow it from are taken out).
         */
        fun withTitle(job: RenderJob, title: String, font: String?): RenderJob {
            val family = font ?: job.graph.overlays.firstOrNull()?.font ?: job.placeholderFont
            val layer = Layer("publish-title", LayerType.TEXT, rect = TITLE_RECT, params = LayerParams(textMy = title.trim(), style = family.orEmpty()))
            return job.copy(graph = job.graph.copy(overlays = emptyList(), layers = job.graph.layers + layer))
        }

        /** Caption middles, else clip middles, of [job]'s output (ms). */
        fun sampleCandidates(job: RenderJob): List<Long> {
            val captions = job.srt?.let { srtMids(it) }.orEmpty()
            return captions.ifEmpty {
                var at = 0L
                job.graph.clips.map { c -> (at + c.durationMs / 2).also { at += c.durationMs } }
            }
        }

        /**
         * At most [max] of [times], first and last included, evenly spread. One = the first (it used to divide by
         * `max - 1` = 0 and throw, so "Exact frame" crashed on a recap with two or more captions).
         */
        fun spread(times: List<Long>, max: Int): List<Long> = when {
            max <= 0 -> emptyList()
            times.size <= max -> times
            max == 1 -> times.take(1)
            else -> (0 until max).map { i -> times[i * (times.size - 1) / (max - 1)] }
        }
        const val NO_FFMPEG = "ffmpeg was not found: set its path in Settings → Tools (or add it to PATH)"

        /** Middle of every cue of an `.srt` (ms). */
        fun srtMids(srt: String): List<Long> {
            val time = Regex("""(\d+):(\d+):(\d+)[,.](\d+)\s*-->\s*(\d+):(\d+):(\d+)[,.](\d+)""")
            return time.findAll(srt).map { m ->
                val g = m.groupValues.drop(1).map { it.toLong() }
                val a = ((g[0] * 60 + g[1]) * 60 + g[2]) * 1000 + g[3]
                val b = ((g[4] * 60 + g[5]) * 60 + g[6]) * 1000 + g[7]
                (a + b) / 2
            }.toList()
        }
    }
}
