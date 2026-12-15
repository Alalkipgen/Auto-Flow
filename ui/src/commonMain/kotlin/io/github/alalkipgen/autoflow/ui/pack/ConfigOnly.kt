package io.github.alalkipgen.autoflow.ui.pack

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import io.github.alalkipgen.autoflow.ui.settings.BackupModel
import kotlin.math.abs
import io.github.alalkipgen.autoflow.ui.projects.MovieRewrap
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A video a Config only package left out: where it goes in the project and how to know it again. */
@Serializable
@SerialName("LeftOutVideo")
data class LeftOutVideo(
    /** In the project folder: `source/movie.mp4`, `artifacts/vd_….mp4`. */
    val path: String,
    val sizeBytes: Long,
    /** 0 = its length could not be read when it was packed; then only the size is checked. */
    val durationMs: Long,
    /** Music Video: the shot whose accepted video it is. */
    val shot: Int? = null,
    /** The owner's own file when import rewrapped it (`.ts`): it is accepted too and rewrapped again on the way in. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val originalSizeBytes: Long = 0,
)

/**
 * Config only: a render package without the big videos. Movie Recap, Subtitles and Dubbing leave out the source video;
 * Music Video leaves out the shots' videos (a project without any is packed as it is). `render.json` lists the videos
 * the render needs back ([RenderPlan.leftOut]); Open package and `AutoFlow --render --source` ask for them, check each
 * by size and length, and copy them into the project as an import does.
 */
object ConfigOnly {
    /** Lengths read on two devices may differ by a few frames; a different video differs by more. */
    const val LENGTH_SLACK_MS = 1_000L

    /** What a Config only package of a project leaves out ([leave], project paths) and the videos its render needs back. */
    data class Plan(val leave: Set<String>, val wanted: List<LeftOutVideo>)

    suspend fun plan(project: Project, dir: String, fs: FileSystem, length: suspend (String) -> Long?): Plan = when (project.mode) {
        Mode.MOVIE_RECAP -> source(project.recap?.movie?.let { it.file to it.durationMs }, dir, fs)
        Mode.SUBTITLES, Mode.DUBBING -> source(project.subtitles?.video?.let { it.file to it.durationMs }, dir, fs,
            project.subtitles?.video?.originalSizeBytes ?: 0L)
        Mode.MUSIC_VIDEO -> shots(project, dir, fs, length)
        Mode.VOICE_AUDIO -> Plan(emptySet(), emptyList())
    }

    private fun source(video: Pair<String, Long>?, dir: String, fs: FileSystem, originalSizeBytes: Long = 0): Plan {
        val (path, durationMs) = video ?: return Plan(emptySet(), emptyList())
        val size = runCatching { fs.size(joinPath(dir, path)) }.getOrNull() ?: return Plan(emptySet(), emptyList())
        return Plan(setOf(path), listOf(LeftOutVideo(path, size, durationMs, originalSizeBytes = originalSizeBytes)))
    }

    /**
     * Every shot's videos are left out; the render needs back only the accepted ones, each file once (a video that is
     * one shot's version and another shot's accepted video is still asked back). A video whose size cannot be read is
     * packed as it is.
     */
    private suspend fun shots(project: Project, dir: String, fs: FileSystem, length: suspend (String) -> Long?): Plan {
        val artifacts = ArtifactStore(fs, dir)
        val leave = mutableSetOf<String>()
        val kept = mutableSetOf<String>()
        val wanted = mutableListOf<LeftOutVideo>()
        for (shot in project.shots) for (id in (shot.videos + listOfNotNull(shot.acceptedVideo)).distinct()) {
            val file = (artifacts.get(id) as? CoreResult.Ok)?.value?.file ?: continue
            val path = "${ArtifactStore.ARTIFACTS_DIR}/$file"
            val full = joinPath(dir, path)
            if (!fs.exists(full)) continue
            leave += path
            if (id != shot.acceptedVideo || wanted.any { it.path == path } || path in kept) continue
            val size = runCatching { fs.size(full) }.getOrNull()
            if (size == null) { kept += path; continue }
            wanted += LeftOutVideo(path, size, length(full) ?: 0L, shot.number)
        }
        return Plan(leave - kept, wanted)
    }

    /** The left-out videos of [plan] that are not in the project at [dir] yet. */
    fun missing(plan: RenderPlan?, dir: String, fs: FileSystem): List<LeftOutVideo> =
        plan?.leftOut.orEmpty().filter { !fs.exists(joinPath(dir, it.path)) }

    /** The [wanted] videos the project at [dir] does not hold already (the same path and size). */
    fun notHeld(wanted: List<LeftOutVideo>, dir: String, fs: FileSystem): List<LeftOutVideo> =
        wanted.filter { w -> runCatching { fs.size(joinPath(dir, w.path)) }.getOrNull() != w.sizeBytes }

    /**
     * True when [project] was saved after the package was made ([RenderPlan.packedFrom]), or the package does not say
     * when: replacing it would lose work, so Open as copy is the default.
     */
    fun changed(project: Project, plan: RenderPlan?): Boolean {
        val packed = plan?.packedFrom?.takeIf { it.projectId == project.id }?.updatedAt ?: return true
        return project.updatedAt > packed
    }

    sealed interface Match {
        /** Each wanted video and the chosen file that is it. */
        data class Ok(val files: List<Pair<LeftOutVideo, String>>) : Match
        /** One video asked for, one file chosen, and it is another video. */
        data class Wrong(val wanted: LeftOutVideo, val file: String, val sizeBytes: Long, val durationMs: Long?) : Match
        /** None of the chosen files is [wanted]. */
        data class NotFound(val wanted: LeftOutVideo) : Match
    }

    /** Finds each [wanted] video among [files] by size, then length. */
    suspend fun match(wanted: List<LeftOutVideo>, files: List<String>, fs: FileSystem, length: suspend (String) -> Long?): Match {
        val sizes = files.associateWith { runCatching { fs.size(it) }.getOrDefault(-1L) }
        val lengths = mutableMapOf<String, Long?>()
        suspend fun lengthOf(f: String) = if (f in lengths) lengths[f] else length(f).also { lengths[f] = it }
        suspend fun fits(w: LeftOutVideo, f: String): Boolean =
            (sizes[f] == w.sizeBytes || original(w, sizes.getValue(f))) && (w.durationMs <= 0 || lengthOf(f)?.let { abs(it - w.durationMs) <= LENGTH_SLACK_MS } ?: true)
        val found = mutableListOf<Pair<LeftOutVideo, String>>()
        for (w in wanted) {
            val hit = files.firstOrNull { f -> found.none { it.second == f } && fits(w, f) }
            if (hit == null) {
                if (wanted.size == 1 && files.size == 1) return Match.Wrong(w, files[0], sizes.getValue(files[0]), lengthOf(files[0]))
                return Match.NotFound(w)
            }
            found += w to hit
        }
        return Match.Ok(found)
    }

    /** True when a file of [size] is [w]'s original (the `.ts` the owner imported), not the rewrapped copy. */
    private fun original(w: LeftOutVideo, size: Long) = w.originalSizeBytes > 0 && size == w.originalSizeBytes && size != w.sizeBytes

    /**
     * Copies each matched file into the project at [dir] as an import does (temp file, then an atomic rename). The
     * owner's original `.ts` is rewrapped as import did ([rewrap]); without one it is refused.
     */
    suspend fun copyIn(fs: FileSystem, dir: String, files: List<Pair<LeftOutVideo, String>>, rewrap: MovieRewrap? = null): String? {
        for ((video, from) in files) {
            val target = joinPath(dir, video.path)
            val name = from.replace('\\', '/').substringAfterLast('/')
            try {
                fs.createDirectories(target.substringBeforeLast('/'))
                if (original(video, fs.size(from))) {
                    val ok = rewrap?.write(from, "$target.tmp") == true
                    if (!ok) { runCatching { fs.deleteFile("$target.tmp") }; return "Cannot rewrap $name as the project's video." }
                } else {
                    fs.copyDurably(from, "$target.tmp")
                }
                fs.atomicMove("$target.tmp", target)
            } catch (e: Exception) {
                return "Cannot copy $name into the project: ${e.message ?: e::class.simpleName}"
            }
        }
        return null
    }

    /** Why [m] was refused, in the words the dialog and `AutoFlow --render` use; null for [Match.Ok]. */
    fun notice(m: Match): UiNotice? = when (m) {
        is Match.Ok -> null
        is Match.Wrong -> UiNotice(UiText.PACKAGE_VIDEO_WRONG, "file" to m.file.replace('\\', '/').substringAfterLast('/'),
            "size" to BackupModel.fileSize(m.wanted.sizeBytes), "length" to length(m.wanted.durationMs),
            "fileSize" to BackupModel.fileSize(m.sizeBytes), "fileLength" to length(m.durationMs ?: 0L))
        is Match.NotFound -> m.wanted.shot?.let { n -> UiNotice(UiText.PACKAGE_SHOT_VIDEO_NOT_FOUND, "n" to n, *expected(m.wanted)) }
            ?: UiNotice(UiText.PACKAGE_VIDEO_NOT_FOUND, *expected(m.wanted))
    }

    /** One row of the dialog: the video (or shot n's) with its size and length. */
    fun row(v: LeftOutVideo): UiNotice = v.shot?.let { UiNotice(UiText.PACKAGE_SHOT_VIDEO_ROW, "n" to it, *expected(v)) }
        ?: UiNotice(UiText.PACKAGE_VIDEO_ROW, *expected(v))

    private fun expected(v: LeftOutVideo) = arrayOf("size" to BackupModel.fileSize(v.sizeBytes), "length" to length(v.durationMs))

    private fun length(ms: Long) = if (ms > 0) RecapModel.clock(ms) else "?"
}
