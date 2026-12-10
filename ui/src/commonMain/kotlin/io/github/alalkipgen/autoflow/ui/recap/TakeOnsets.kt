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
 * (`PcmWav.voicedMs`) — a new take when it is saved, a take saved without it once, on the first open or render of its
 * project, then saved. No take is spoken again. A take that is not a WAV (or is silent) keeps its whole file.
 */
internal object TakeOnsets {
    /** [take] measured from its file's [bytes]. */
    fun measured(take: BlockTake, bytes: ByteArray?): BlockTake = take.withOnset(bytes?.let { PcmWav.parse(it)?.voicedMs() })

    /** Measures the takes of [projectId] in [dir] saved without an onset and saves them; true when any was measured. */
    fun scan(session: ProjectSession, fs: FileSystem, dir: String, projectId: String): Boolean {
        val takes = session.projectAt(dir)?.takeIf { it.id == projectId }?.recap?.takes ?: return false
        if (takes.none { it.speechMs == null }) return false
        val store = ArtifactStore(fs, dir)
        val measured = takes.filter { it.speechMs == null }.associate { t ->
            val file = (store.get(t.audio) as? CoreResult.Ok)?.value?.file
            val bytes = file?.let { f -> runCatching { fs.read(joinPath(joinPath(dir, ArtifactStore.ARTIFACTS_DIR), f)) }.getOrNull() }
            (t.block to t.audio) to measured(t, bytes)
        }
        val r = session.update(dir, projectId) { p ->
            val recap = p.recap ?: return@update p
            p.copy(recap = recap.copy(takes = recap.takes.map { t -> if (t.speechMs == null) measured[t.block to t.audio] ?: t else t }))
        }
        return r is CoreResult.Ok
    }
}
