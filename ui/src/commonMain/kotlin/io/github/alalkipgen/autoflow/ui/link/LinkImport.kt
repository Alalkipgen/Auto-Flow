package io.github.alalkipgen.autoflow.ui.link

import io.github.alalkipgen.autoflow.ai.usage.DubLengthEstimate
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.link.LinkChoice
import io.github.alalkipgen.autoflow.core.link.LinkFailure
import io.github.alalkipgen.autoflow.core.link.LinkFetch
import io.github.alalkipgen.autoflow.core.link.LinkFiles
import io.github.alalkipgen.autoflow.core.link.LinkFound
import io.github.alalkipgen.autoflow.core.link.LinkLook
import io.github.alalkipgen.autoflow.core.link.LinkLookup
import io.github.alalkipgen.autoflow.core.link.LinkSite
import io.github.alalkipgen.autoflow.core.link.LinkSiteStatus
import io.github.alalkipgen.autoflow.core.link.LinkTarget
import io.github.alalkipgen.autoflow.core.link.LinkUrls
import io.github.alalkipgen.autoflow.media.link.LinkMerge
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Link import (docs/specs/link-import.md): a pasted link is looked up on its own site, signed out; after the user's
 * yes its files are downloaded into [workDir] (in ranges, going on from a part), merged by stream copy when the
 * picture and the sound come apart, and checked by a probe. The result is a video file the normal import then takes,
 * exactly like a picked file. Every part is deleted when it ends, and a cancel or failure deletes what it made.
 */
class LinkImport(
    private val lookup: LinkLookup,
    private val files: LinkFiles,
    private val fs: FileSystem,
    private val media: MediaTools?,
    /** Where downloads are made (a cache folder); emptied of older downloads when a new one starts. */
    val workDir: String,
    /** `linkSites` from the current `config/models.json`. */
    private val status: (LinkSite) -> LinkSiteStatus = { LinkSiteStatus() },
    private val now: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    /** What a lookup gives the dialog. */
    sealed interface Look {
        data class Found(val target: LinkTarget, val found: LinkFound) : Look
        /** [status] is set for a stopped site (its message). */
        data class Failed(val reason: LinkFailure, val status: LinkSiteStatus? = null, val detail: String = "") : Look
    }

    /** What a download gives. */
    sealed interface Fetched {
        data class Ok(val path: String) : Fetched
        /** [needBytes]: the free space a too-big video needs. */
        data class Failed(val reason: LinkFailure, val detail: String = "", val needBytes: Long? = null) : Fetched
    }

    /** [height]: the picture height wanted (VM render), else the best up to 1080p. */
    suspend fun look(text: String, height: Int? = null): Look {
        val target = LinkUrls.classify(text)?.copy(height = height) ?: return Look.Failed(LinkFailure.NOT_A_VIDEO)
        val s = status(target.site)
        if (!s.on) return Look.Failed(LinkFailure.STOPPED, s)
        return when (val r = lookup.look(target)) {
            is LinkLook.Found -> Look.Found(target, r.found)
            is LinkLook.Failed -> Look.Failed(r.reason, detail = r.detail)
        }
    }

    /** The bytes a download of [bytes] needs here: the parts and the merged file, plus the margin. */
    fun need(bytes: Long): Long = bytes.coerceAtLeast(0) * 2 + DubLengthEstimate.DISK_MARGIN_BYTES

    /** Free bytes where downloads are made (null = unknown). */
    fun free(): Long? = runCatching { fs.createDirectories(workDir); fs.freeBytes(workDir) }.getOrNull()

    /**
     * Downloads [choice] (by default [look]'s); [progress] gets the bytes so far and the total (0 when unknown). A size
     * not yet known is read first, and a known size that does not fit is refused. A signed link that ran out gets one
     * fresh lookup at the same height, and no other quality is taken instead. Ok holds the finished video's path in
     * [workDir].
     */
    suspend fun download(
        look: Look.Found,
        choice: LinkChoice = look.found.choice,
        progress: (Long, Long) -> Unit,
    ): Fetched = withContext(Dispatchers.Default) {
        clearOld()
        val wanted = if (choice.bytes == null) lookup.sized(choice) else choice
        wanted.bytes?.let { b ->
            free()?.let { f -> if (f < need(b)) return@withContext Fetched.Failed(LinkFailure.NO_SPACE, needBytes = need(b)) }
        }
        val stem = joinPath(workDir, "link-${now()}")
        val made = mutableListOf<String>()
        try {
            var found = look.found
            var current = wanted
            var refreshed = false
            while (true) {
                val total = current.bytes ?: 0L
                val picture = if (current.offer.sound == null) "$stem.${current.container}" else "$stem.picture"
                val sound = current.offer.sound?.let { "$stem.sound" }
                made += listOfNotNull(picture, sound)
                var pictureDone = 0L
                val r1 = files.download(current.offer.picture, picture) { pictureDone = it; progress(it, total) }
                val r2 = if (r1 == LinkFetch.Done && sound != null) files.download(current.offer.sound!!, sound) { progress(pictureDone + it, total) } else r1
                when (r2) {
                    LinkFetch.Done -> {
                        val out = if (sound == null) picture else "$stem.${current.container}".also { made += it }
                        if (sound != null && !merge(picture, sound, out)) return@withContext fail(made, LinkFailure.CHANGED, "merge")
                        if (!checked(out, found.durationMs, needsSound = found.site != LinkSite.DIRECT)) return@withContext fail(made, LinkFailure.CHANGED, "check")
                        made.filter { it != out }.forEach(files::clear)
                        // The import keeps the link in the project (SourceVideo.link), read from next to the file.
                        runCatching { fs.writeDurably(out + LINK_SUFFIX, look.target.url.encodeToByteArray()) }
                        return@withContext Fetched.Ok(out)
                    }
                    LinkFetch.Expired -> {
                        if (refreshed) return@withContext fail(made, LinkFailure.NETWORK, "expired")
                        refreshed = true
                        // A fresh lookup gives new signed links; the parts go on only when they are the same files.
                        val again = lookup.look(look.target.copy(height = current.offer.height)) as? LinkLook.Found
                            ?: return@withContext fail(made, LinkFailure.NETWORK, "expired")
                        val next = again.found.choice
                        if (next.offer.height != current.offer.height) return@withContext fail(made, LinkFailure.CHANGED, "quality")
                        if (next.bytes != current.bytes) made.forEach(files::clear)
                        found = again.found
                        current = next
                    }
                    is LinkFetch.Failed -> return@withContext fail(made, r2.reason, r2.detail)
                }
            }
            @Suppress("UNREACHABLE_CODE") Fetched.Failed(LinkFailure.NETWORK)
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            made.forEach(files::clear)
            throw e
        }
    }

    /** Deletes every earlier download in [workDir] (its import has copied it by now). */
    fun clearOld() {
        runCatching { fs.list(workDir).forEach { name -> runCatching { fs.deleteFile(joinPath(workDir, name)) } } }
    }

    private fun fail(made: List<String>, reason: LinkFailure, detail: String): Fetched {
        made.forEach(files::clear)
        return Fetched.Failed(reason, detail)
    }

    private suspend fun merge(picture: String, sound: String, out: String): Boolean {
        val runner = media?.runner ?: return false
        val ffmpeg = media.ffmpeg() ?: return false
        val r = runner.run(listOf(ffmpeg) + LinkMerge.args(picture, sound, out), workDir, MERGE_TIMEOUT_MS, keepOutput = false) {}
        return (r as? ToolExec.Done)?.exitCode == 0
    }

    /** The probe check; without ffprobe here (tests) the file only has to exist. */
    private suspend fun checked(file: String, statedMs: Long?, needsSound: Boolean): Boolean {
        val runner = media?.runner
        val ffprobe = media?.ffprobe()
        if (runner == null || ffprobe == null) return fs.exists(file)
        val info = (MediaProbe(runner, ffprobe).probe(file, workDir) as? MediaProbe.Result.Ok)?.info ?: return false
        return LinkMerge.check(info, statedMs, needsSound)
    }

    companion object {
        /** Under the app folder; emptied when a download starts. */
        const val DIR = "cache/linkimport"
        private const val MERGE_TIMEOUT_MS = 30 * 60_000L

        /** Next to a downloaded video: the link it came from. */
        const val LINK_SUFFIX = ".link"

        /** The link the video at [path] was downloaded from by Link import, or null (a picked file). */
        fun linkOf(fs: FileSystem, path: String): String? =
            runCatching { fs.read(path + LINK_SUFFIX).decodeToString().trim().ifEmpty { null } }.getOrNull()
    }
}
