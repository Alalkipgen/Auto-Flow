package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.recap.BlockTake
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.media.audio.PcmWav
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession

/**
 * Take onset: where a Recap take's voice starts and how long it speaks, measured with the Dubbing measure
 * (`PcmWav.voicedMs`) — a new take when it is saved; a take saved without it in memory when its project is shown
 * ([ProjectSession.rememberOnsets]: the preview, the fit and the captions use it at once) and written with the next
 * save or the first render. No take is spoken again. A take that is not a WAV (or is silent) keeps its whole file.
 */
internal object TakeOnsets {
    /** [take] measured from its file's [bytes]. */
    fun measured(take: BlockTake, bytes: ByteArray?): BlockTake = take.withOnset(bytes?.let { PcmWav.parse(it)?.voicedMs() })

    /** [takes] of the project in [dir], each measured from its file (one that cannot be read keeps its whole file). */
    fun measure(fs: FileSystem, dir: String, takes: List<BlockTake>): List<BlockTake> {
        val store = ArtifactStore(fs, dir)
        return takes.map { t ->
            val file = (store.get(t.audio) as? CoreResult.Ok)?.value?.file
            val bytes = file?.let { f -> runCatching { fs.read(joinPath(joinPath(dir, ArtifactStore.ARTIFACTS_DIR), f)) }.getOrNull() }
            measured(t, bytes)
        }
    }

    /**
     * Measures the takes of [projectId] in [dir] saved without an onset and saves them; true when any was saved. A take
     * already measured in memory ([known] with its onset) is saved as it is, not measured again.
     */
    fun scan(session: ProjectSession, fs: FileSystem, dir: String, projectId: String, known: List<BlockTake> = emptyList()): Boolean {
        val takes = session.projectAt(dir)?.takeIf { it.id == projectId }?.recap?.takes ?: return false
        if (takes.none { it.speechMs == null }) return false
        val shown = known.filter { it.speechMs != null }.associateBy { it.block to it.audio }
        val missing = takes.filter { it.speechMs == null }
        val measured = (missing.mapNotNull { t -> shown[t.block to t.audio]?.let { t.copy(leadMs = it.leadMs, speechMs = it.speechMs) } } +
            measure(fs, dir, missing.filter { (it.block to it.audio) !in shown })).associateBy { it.block to it.audio }
        val r = session.update(dir, projectId) { p ->
            val recap = p.recap ?: return@update p
            p.copy(recap = recap.copy(takes = recap.takes.map { t -> if (t.speechMs == null) measured[t.block to t.audio] ?: t else t }))
        }
        return r is CoreResult.Ok
    }
}
