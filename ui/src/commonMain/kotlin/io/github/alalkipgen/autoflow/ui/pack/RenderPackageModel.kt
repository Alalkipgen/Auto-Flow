package io.github.alalkipgen.autoflow.ui.pack

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.alalkipgen.autoflow.core.dubbing.VmStage
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.library.LibraryHealth
import io.github.alalkipgen.autoflow.core.library.LibraryStore
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.platform.FileShare
import io.github.alalkipgen.autoflow.platform.PackageFile
import io.github.alalkipgen.autoflow.platform.PlatformResult
import io.github.alalkipgen.autoflow.platform.RenderPackages
import io.github.alalkipgen.autoflow.ui.export.RecapFrames
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.settings.BackupModel
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * `render.json` of a render package: the choices of the export screen that are not saved in the project
 * (Dubbing / Subtitles burn look, size, lines, line length, text, `.wav`), the subtitle version it showed, the font
 * file it used (`fonts/…`) and the pronunciation fixes (Library) the voice takes were made with — so the project
 * renders the same elsewhere. Names are the enum names of `:media` / `:core`; unknown values fall back to defaults.
 */
@Serializable
data class RenderPlan(
    val format: String = FORMAT,
    val version: Int = 1,
    val mode: Mode,
    /** The app that wrote it (`0.4.2 (sha)`). */
    val app: String = "",
    /** Movie Recap / Music Video: `PREVIEW` or `EXPORT`. */
    val quality: String? = null,
    val look: String? = null,
    val size: String? = null,
    /** Lines on screen and line length; null = by the video's frame. */
    val lines: Int? = null,
    val length: String? = null,
    /** Subtitles: `ORIGINAL`, `BURMESE` or `BOTH`. */
    val text: String? = null,
    /** Dubbing: keep the voice track as `.wav` too. */
    val wav: Boolean = false,
    /** Dubbing / Subtitles: the subtitle version and its document, as the export showed them. */
    val docVersion: String? = null,
    val doc: SubtitleDoc? = null,
    /** `fonts/<file>` inside the project, or null (no Burmese font). */
    val font: String? = null,
    val lexicon: List<LexiconEntry> = emptyList(),
    /** Config only: the videos left out, which opening the package asks for again ([ConfigOnly]). */
    val leftOut: List<LeftOutVideo> = emptyList(),
    /** The project as it was packed; a project saved later renders its own doc ([PackageRenderer]). */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val packedFrom: PackedFrom? = null,
    /** Package for VM: the stage a VM run starts at ([VmStage] name); null = nothing to run, render as today. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val run: String? = null,
    /** Sound in package: the left-out video's sound ([PackageFile.SOUND]) when a VM runs (transcribe, the copy check). */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val sound: PackageSound? = null,
    /** VM render: a link the owner pasted for the left-out video (an old project, his own cloud copy); null = the project's own `SourceVideo.link` or `--source`. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val videoLink: String? = null,
) {
    companion object {
        const val FORMAT = "autoflow-render"
        /** In the project folder of the package. */
        const val FILE = "render.json"

        /**
         * Adds the package's pronunciation fixes that the Library does not have yet (a `written` it already has keeps its
         * own `spoken`), so the takes made with them are not shown as changed. Answers how many were added. A Library
         * file that cannot be read is left as it is (the Library screen offers its backup) and one that cannot be
         * written adds nothing: the package still opens.
         */
        fun mergeLexicon(library: LibraryStore, entries: List<LexiconEntry>): Int {
            val lib = library.load()
            if (library.health.value is LibraryHealth.Damaged) return 0
            val known = lib.lexicon.map { it.written }.toSet()
            val added = entries.filter { it.written.isNotEmpty() && it.written !in known }.distinctBy { it.written }
            if (added.isEmpty()) return 0
            return if (runCatching { library.save(lib.copy(lexicon = lib.lexicon + added)) }.isSuccess) added.size else 0
        }

        fun read(fs: FileSystem, projectDir: String): RenderPlan? = runCatching {
            val path = joinPath(projectDir, FILE)
            if (!fs.exists(path)) null else decode(fs.read(path))
        }.getOrNull()

        fun decode(bytes: ByteArray): RenderPlan? = runCatching {
            CoreJson.decodeFromString(serializer(), bytes.decodeToString()).takeIf { it.format == FORMAT }
        }.getOrNull()
    }
}

/** The project a package was made from: its id and the `updatedAt` of the `project.json` it holds. */
@Serializable
@SerialName("PackedFrom")
data class PackedFrom(val projectId: String, val updatedAt: Instant)

/**
 * Sound in package: [file] in the package's project folder holds the sound of the video [videoKey] (size-length, as
 * transcribe keys its work), 16 kHz mono FLAC on the picture's timeline (read with lead 0).
 */
@Serializable
@SerialName("PackageSound")
data class PackageSound(val file: String, val videoKey: String, val durationMs: Long)

/** The Render package card's state for the project at [dir]. [progress] 0–1 while writing. */
data class RenderPackageUi(val dir: String? = null, val busy: Boolean = false, val progress: Float = 0f, val zip: String? = null,
    val notice: UiNotice? = null, val ok: Boolean = false)

/**
 * Makes the open project's render package: [RenderPlan] + the font as extras, the zip written to the
 * project's `exports/` (never inside a package), then on a phone a copy in `Download/AutoFlow/` (survives uninstall,
 * shows in Files, can be shared); the desktop shows the exports folder. A [ConfigOnly] package leaves out the videos.
 */
class RenderPackageModel(
    private val session: ProjectSession,
    private val fs: FileSystem,
    private val packages: RenderPackages?,
    private val frames: RecapFrames?,
    private val lexicon: () -> Lexicon,
    private val share: FileShare?,
    private val scope: CoroutineScope,
    private val app: String = "",
    /** A video's length (ffprobe), for a Config only package's Music Video shots; null when it cannot be read. */
    private val length: suspend (String) -> Long? = { null },
    /** Writes a video's sound for Sound in package ([MediaTools.packageSound][io.github.alalkipgen.autoflow.ui.media.MediaTools.packageSound]). */
    private val packageSound: (suspend (video: String, out: String, leadMs: Long) -> Boolean)? = null,
) {
    private val _state = MutableStateFlow(RenderPackageUi())
    val state: StateFlow<RenderPackageUi> = _state.asStateFlow()
    private var job: Job? = null

    val available: Boolean get() = packages != null
    val projects: StateFlow<OpenProject?> get() = session.state
    val sharesFiles: Boolean get() = share?.sharesFiles == true

    /** Writes the package of the open project with [plan]'s choices, without its videos when [configOnly]; one at a time. */
    fun pack(plan: RenderPlan, configOnly: Boolean = false) {
        val p = packages ?: return
        val open = session.open ?: return
        // A run whose answer is shown is done even while its coroutine still ends, so Make package works again at once.
        if (job?.isActive == true && _state.value.busy) return
        val font = frames?.font(open.dir)
        val fontPath = font?.let { "${RecapFrames.PACKAGED_FONTS_DIR}/${it.fileName}" }
        val folder = open.dir.trimEnd('/').substringAfterLast('/').let { if (it.endsWith(SUFFIX)) it else "$it$SUFFIX" }
        val name = "${safeName(open.project.name)}-${if (configOnly) "config-only" else "render-package"}.zip"
        val zip = joinPath(joinPath(open.dir, EXPORTS_DIR), name)
        _state.value = RenderPackageUi(open.dir, busy = true)
        val soundFile = joinPath(joinPath(open.dir, ProjectSession.CACHE_DIR), PackageFile.SOUND)
        val run = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val left = if (configOnly) ConfigOnly.plan(open.project, open.dir, fs, length) else ConfigOnly.Plan(emptySet(), emptyList())
                // Sound in package: the VM transcribes from the video's sound, and checks another copy of the video
                // against it before render; written next to the project and packed. Transcribe cannot go without it.
                val sound = if (configOnly && plan.run != null) {
                    val video = open.project.subtitles?.video
                    val write = packageSound
                    val written = video != null && write != null &&
                        runCatching { fs.createDirectories(soundFile.substringBeforeLast('/')) }.let { write(joinPath(open.dir, video.file), soundFile, video.audioLeadMs) }
                    when {
                        written -> PackageSound(PackageFile.SOUND, VideoTranscriber.videoKey(video!!), video.durationMs)
                        plan.run == VmStage.TRANSCRIBE.name -> { _state.value = RenderPackageUi(open.dir, notice = UiNotice(UiText.PACKAGE_VM_NO_SOUND)); return@launch }
                        else -> null // the VM then renders only the same file
                    }
                } else null
                val full = plan.copy(format = RenderPlan.FORMAT, app = app, font = fontPath, lexicon = lexicon().confirmed, leftOut = left.wanted,
                    packedFrom = PackedFrom(open.project.id, open.project.updatedAt), sound = sound)
                val extras = listOfNotNull(
                    PackageFile(RenderPlan.FILE, CoreJson.encodeToString(RenderPlan.serializer(), full).encodeToByteArray()),
                    font?.let { PackageFile(fontPath!!, it.bytes) },
                    sound?.let { PackageFile(it.file, ByteArray(0), file = soundFile) },
                )
                val r = p.pack(open.dir, folder, extras, zip, { pr -> _state.update { if (it.dir == open.dir) it.copy(progress = pr.fraction) else it } },
                    leave = left.leave)
                // The sound is gone before the card says done, so it is never seen in the project.
                runCatching { if (fs.exists(soundFile)) fs.deleteFile(soundFile) }
                _state.value = when (r) {
                    is PlatformResult.Ok -> {
                        // A phone keeps a copy where uninstalling does not delete it; the desktop file stays in exports.
                        val copy = if (sharesFiles) share?.saveToDownloads(r.value.zip, ZIP_MIME, name) else null
                        val location = (copy as? PlatformResult.Ok)?.value ?: r.value.zip
                        RenderPackageUi(open.dir, zip = r.value.zip, ok = true, notice = UiNotice(UiText.PACKAGE_SAVED, "location" to location,
                            "size" to BackupModel.fileSize(r.value.zipBytes), "n" to r.value.files))
                    }
                    is PlatformResult.Failed -> RenderPackageUi(open.dir, notice = UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
                    is PlatformResult.Unsupported -> RenderPackageUi(open.dir, notice = UiNotice(UiText.RESULT_DETAIL, "detail" to r.reason))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = RenderPackageUi(open.dir, notice = UiNotice(UiText.RESULT_DETAIL, "detail" to (e.message ?: e::class.simpleName.orEmpty())))
            } finally {
                // Stopped or failed too: Make package comes back, unless a newer run owns the card (and the sound) now.
                if (job === coroutineContext[Job]) {
                    runCatching { if (fs.exists(soundFile)) fs.deleteFile(soundFile) }
                    _state.update { if (it.dir == open.dir && it.busy) it.copy(busy = false) else it }
                }
            }
        }
        job = run
        run.start()
    }

    /** Package for VM: where a VM run of the open Dubbing project starts now ([VmStage.next]); [limitMs] = its length limit. */
    fun vmStage(limitMs: Long, doc: SubtitleDoc?): VmStage? = session.open?.project?.let { p ->
        VmStage.next(p.subtitles?.video?.durationMs, limitMs, p.dubbing, doc, lexicon())
    }

    /**
     * Package for VM: why the VM could not speak with the open project's voices ([VmRun.refused] on the phone's side), or
     * null. A Gemini voice needs a key a VM run does not use; My voice only when the owner says the VM has his clip
     * ([myClip]). Only a package that starts at speak asks.
     */
    fun vmVoice(stage: VmStage?, myClip: Boolean): UiText? {
        if (stage != VmStage.SPEAK) return null
        val voices = VmRun.voicesOf(session.open?.project?.dubbing)
        return when {
            voices.any { !io.github.alalkipgen.autoflow.ui.voice.freeVoice(it) } -> UiText.PACKAGE_VM_VOICE_KEY
            !myClip && voices.any { io.github.alalkipgen.autoflow.ui.voice.OnDeviceVoices.isClone(it) } -> UiText.PACKAGE_VM_MY_VOICE
            else -> null
        }
    }

    /** Package for VM: the package starts at speak and a line speaks with My voice, so the dialog asks about the clip. */
    fun vmMyVoice(stage: VmStage?): Boolean =
        stage == VmStage.SPEAK && VmRun.voicesOf(session.open?.project?.dubbing).any { io.github.alalkipgen.autoflow.ui.voice.OnDeviceVoices.isClone(it) }

    /** VM render: the open project's own link to its video (Link import), or null. */
    fun vmLink(): String? = session.open?.project?.subtitles?.video?.link

    /** VM render: a VM run of [stage] renders, so the dialog says where the VM gets the video. */
    fun vmRenders(stage: VmStage?): Boolean = stage == VmStage.SPEAK || stage == VmStage.RENDER

    /** Package for VM: a Config only package whose `render.json` names the stage the VM starts at, and [link] the owner pasted. */
    fun packForVm(plan: RenderPlan, stage: VmStage?, link: String? = null) =
        pack(plan.copy(run = stage?.name, videoLink = link?.trim()?.takeIf { it.isNotEmpty() && vmRenders(stage) }), configOnly = true)

    fun share(title: String) = done()?.let { result(share?.share(it, ZIP_MIME, title)) }
    fun openFolder() = done()?.let { result(share?.openFolder(it.substringBeforeLast('/'))) }

    private fun done(): String? = _state.value.takeIf { it.dir == session.open?.dir && !it.busy }?.zip

    private fun result(r: PlatformResult<Unit>?) {
        val why = when (r) {
            is PlatformResult.Failed -> r.reason
            is PlatformResult.Unsupported -> r.reason
            else -> return
        }
        _state.update { it.copy(notice = UiNotice(UiText.RESULT_DETAIL, "detail" to why), ok = false) }
    }

    companion object {
        const val ZIP_MIME = "application/zip"
        private const val SUFFIX = ".autoflow"
        private const val EXPORTS_DIR = "exports"

        /** A file name part from a project name: letters, digits, `-` and `_` (Burmese letters kept). */
        fun safeName(name: String): String = name.map { if (it.isLetterOrDigit() || it == '-' || it == '_' || it.code in 0x1000..0x109F) it else '-' }
            .joinToString("").trim('-').ifEmpty { "project" }
    }
}

/** The app's render package model; null where packages are not available (tests, or no binding). */
val LocalRenderPackages = staticCompositionLocalOf<RenderPackageModel?> { null }
