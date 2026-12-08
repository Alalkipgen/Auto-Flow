package io.github.alalkipgen.autoflow.core.store

import io.github.alalkipgen.autoflow.core.CoreError
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.Artifact
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.model.CoreJson
import kotlin.time.Clock

/**
 * Immutable, content-hash named artifacts under `<project>/artifacts/`.
 * Data file `<kind>_<hash12>.<ext>` plus sidecar `<kind>_<hash12>.meta.json`. Files are written to a `.tmp-` name and
 * renamed into place, and an existing artifact file is never rewritten. Putting identical bytes again returns the
 * first record unchanged (dedupe).
 */
class ArtifactStore(
    private val fs: FileSystem,
    projectDir: String,
    private val clock: Clock = Clock.System,
) {
    private val dir = joinPath(projectDir, ARTIFACTS_DIR)

    fun put(
        bytes: ByteArray,
        kind: ArtifactKind,
        ext: String,
        shot: Int? = null,
        inputs: Map<String, String> = emptyMap(),
        provider: String? = null,
        model: String? = null,
        note: String? = null,
    ): CoreResult<Artifact> {
        if (!EXT.matches(ext)) return CoreResult.Err(CoreError.InvalidInput("Invalid file extension: \"$ext\""))
        val hex = Sha256.hex(bytes)
        val id = ArtifactId.of(kind, hex)
        return io(metaPath(id)) {
            fs.createDirectories(dir)
            val metaPath = metaPath(id)
            if (fs.exists(metaPath)) {
                val existing = when (val r = decodeMeta(metaPath, id)) {
                    is CoreResult.Ok -> r.value
                    is CoreResult.Err -> return r
                }
                return ensureData(joinPath(dir, existing.file), bytes, hex, id) ?: CoreResult.Ok(existing)
            }
            val file = "$id.$ext"
            ensureData(joinPath(dir, file), bytes, hex, id)?.let { return it }
            val artifact = Artifact(
                id = id, kind = kind, file = file, shot = shot, inputs = inputs, provider = provider, model = model,
                createdAt = clock.now(), note = note,
            )
            writeNew(metaPath, CoreJson.encodeToString(artifact).encodeToByteArray())
            CoreResult.Ok(artifact)
        }
    }

    /**
     * As [put] for the file at [from], read a part at a time and copied (never moved), so a video too large for memory
     * can be kept: the same content-hash name, dedupe and write-once data file. A [from] that cannot be read is an
     * [CoreError.Io] naming [from].
     */
    fun putFile(
        from: String,
        kind: ArtifactKind,
        ext: String,
        shot: Int? = null,
        inputs: Map<String, String> = emptyMap(),
        provider: String? = null,
        model: String? = null,
        note: String? = null,
    ): CoreResult<Artifact> {
        if (!EXT.matches(ext)) return CoreResult.Err(CoreError.InvalidInput("Invalid file extension: \"$ext\""))
        val hex = try { fileHex(from) } catch (e: Exception) { return CoreResult.Err(CoreError.Io(from, e.message ?: e.toString())) }
        val id = ArtifactId.of(kind, hex)
        return io(metaPath(id)) {
            fs.createDirectories(dir)
            val metaPath = metaPath(id)
            if (fs.exists(metaPath)) {
                val existing = when (val r = decodeMeta(metaPath, id)) {
                    is CoreResult.Ok -> r.value
                    is CoreResult.Err -> return r
                }
                return ensureFile(joinPath(dir, existing.file), from, hex, id) ?: CoreResult.Ok(existing)
            }
            val file = "$id.$ext"
            ensureFile(joinPath(dir, file), from, hex, id)?.let { return it }
            val artifact = Artifact(
                id = id, kind = kind, file = file, shot = shot, inputs = inputs, provider = provider, model = model,
                createdAt = clock.now(), note = note,
            )
            writeNew(metaPath, CoreJson.encodeToString(artifact).encodeToByteArray())
            CoreResult.Ok(artifact)
        }
    }

    /**
     * Re-record the [inputs] of an existing artifact when identical bytes were produced again from newer inputs
     * (a recompile that gives the same prompt). Only the sidecar's `inputs` change (atomic rewrite); the data file
     * stays write-once. Without this, a deduplicated artifact would keep its first inputs and stay ⚠ Stale forever.
     */
    fun recordInputs(id: ArtifactId, inputs: Map<String, String>): CoreResult<Artifact> = when (val r = get(id)) {
        is CoreResult.Err -> r
        is CoreResult.Ok -> if (r.value.inputs == inputs) r else io(metaPath(id)) {
            val updated = r.value.copy(inputs = inputs)
            writeNew(metaPath(id), CoreJson.encodeToString(updated).encodeToByteArray())
            CoreResult.Ok(updated)
        }
    }

    fun get(id: ArtifactId): CoreResult<Artifact> = io(metaPath(id)) {
        // An id from a damaged or hand-edited project never names a path outside `artifacts/`.
        if (!id.isWellFormed) return CoreResult.Err(CoreError.InvalidInput("Not an artifact id: \"$id\""))
        val path = metaPath(id)
        if (!fs.exists(path)) CoreResult.Err(CoreError.NotFound(path)) else decodeMeta(path, id)
    }

    fun readBytes(id: ArtifactId): CoreResult<ByteArray> = when (val r = get(id)) {
        is CoreResult.Err -> r
        is CoreResult.Ok -> io(joinPath(dir, r.value.file)) {
            val path = joinPath(dir, r.value.file)
            if (!fs.exists(path)) CoreResult.Err(CoreError.NotFound(path)) else CoreResult.Ok(fs.read(path))
        }
    }

    /**
     * Removes artifact [id] (data file and sidecar) that [put] just made and nothing points to — its project save
     * failed. Never for an artifact that was there before the put: identical bytes are one artifact (dedupe).
     */
    fun discardNew(id: ArtifactId) {
        val artifact = (get(id) as? CoreResult.Ok)?.value ?: return
        runCatching { fs.deleteFile(joinPath(dir, artifact.file)) }
        runCatching { fs.deleteFile(metaPath(id)) }
    }

    /** True when both the sidecar and the data file are present. */
    fun exists(id: ArtifactId): Boolean = (get(id) as? CoreResult.Ok)?.let { fs.exists(joinPath(dir, it.value.file)) } ?: false

    /** Artifacts recorded for [shot], oldest first. A sidecar that cannot be read fails the whole call. */
    fun listByShot(shot: Int): CoreResult<List<Artifact>> = io(dir) {
        val result = mutableListOf<Artifact>()
        for (name in fs.list(dir)) {
            if (name.startsWith('.') || !name.endsWith(META_SUFFIX)) continue
            val id = ArtifactId(name.removeSuffix(META_SUFFIX))
            when (val r = decodeMeta(joinPath(dir, name), id)) {
                is CoreResult.Ok -> if (r.value.shot == shot) result += r.value
                is CoreResult.Err -> return r
            }
        }
        CoreResult.Ok(result.sortedWith(compareBy({ it.createdAt }, { it.id.value })))
    }

    /**
     * Every artifact, found by scanning the `<kind>_<hash12>.meta.json` sidecars in `artifacts/`, oldest first.
     * No index is needed, so the artifact list can always be rebuilt from the folder. Unreadable sidecars are
     * listed in [ArtifactScan.unreadable] instead of failing the scan.
     */
    fun scan(): CoreResult<ArtifactScan> = io(dir) {
        val found = mutableListOf<Artifact>()
        val unreadable = mutableListOf<String>()
        for (name in fs.list(dir)) {
            if (name.startsWith('.') || !name.endsWith(META_SUFFIX)) continue
            when (val r = decodeMeta(joinPath(dir, name), ArtifactId(name.removeSuffix(META_SUFFIX)))) {
                is CoreResult.Ok -> found += r.value
                is CoreResult.Err -> unreadable += name
            }
        }
        CoreResult.Ok(ArtifactScan(found.sortedWith(compareBy({ it.createdAt }, { it.id.value })), unreadable.sorted()))
    }

    /** Writes the data file if missing; returns an error if a different file already holds this id. */
    private fun ensureData(path: String, bytes: ByteArray, hex: String, id: ArtifactId): CoreResult.Err? {
        if (!fs.exists(path)) {
            writeNew(path, bytes)
            return null
        }
        return if (fileHex(path) == hex) null else CoreResult.Err(CoreError.HashCollision(id))
    }

    /** As [ensureData] for the file at [from], copied and checked a part at a time. */
    private fun ensureFile(path: String, from: String, hex: String, id: ArtifactId): CoreResult.Err? {
        if (!fs.exists(path)) {
            val tmp = joinPath(dir, ".tmp-" + path.substringAfterLast('/'))
            fs.copyDurably(from, tmp)
            fs.atomicMove(tmp, path)
            return null
        }
        return if (fileHex(path) == hex) null else CoreResult.Err(CoreError.HashCollision(id))
    }

    private fun fileHex(path: String): String {
        val hasher = Sha256.Hasher()
        var at = 0L
        while (true) {
            val part = fs.readRange(path, at, READ_PART)
            if (part.isEmpty()) break
            hasher.update(part)
            at += part.size
        }
        return hasher.digest().toHexString()
    }

    private fun writeNew(path: String, bytes: ByteArray) {
        val tmp = joinPath(dir, ".tmp-" + path.substringAfterLast('/'))
        fs.writeDurably(tmp, bytes)
        fs.atomicMove(tmp, path)
    }

    /**
     * The sidecar at [path] for [id]. Its data file must be `<id>.<ext>` in `artifacts/`: a sidecar naming any other
     * file (`../…`, an absolute path, another artifact) is Corrupt, so it can never read or reuse a file elsewhere.
     */
    private fun decodeMeta(path: String, id: ArtifactId): CoreResult<Artifact> = try {
        val artifact = CoreJson.decodeFromString<Artifact>(fs.read(path).decodeToString())
        when {
            artifact.id != id -> CoreResult.Err(CoreError.Corrupt(path, "sidecar id ${artifact.id} does not match file name"))
            !id.isWellFormed -> CoreResult.Err(CoreError.Corrupt(path, "sidecar name $id is not an artifact id"))
            !ownFile(artifact) -> CoreResult.Err(CoreError.Corrupt(path, "sidecar file ${artifact.file} is not $id.<ext>"))
            else -> CoreResult.Ok(artifact)
        }
    } catch (e: IllegalArgumentException) {
        CoreResult.Err(CoreError.Corrupt(path, e.message ?: "invalid artifact sidecar"))
    }

    private fun ownFile(artifact: Artifact): Boolean =
        artifact.file.startsWith("${artifact.id}.") && EXT.matches(artifact.file.substring(artifact.id.value.length + 1))

    private fun metaPath(id: ArtifactId) = joinPath(dir, "$id$META_SUFFIX")

    private inline fun <T> io(path: String, block: () -> CoreResult<T>): CoreResult<T> = try {
        block()
    } catch (e: Exception) {
        CoreResult.Err(CoreError.Io(path, e.message ?: e.toString()))
    }

    companion object {
        const val ARTIFACTS_DIR = "artifacts"
        const val META_SUFFIX = ".meta.json"
        /** How much of a file [putFile] reads at a time. */
        private const val READ_PART = 1 shl 20
        private val EXT = Regex("[a-z0-9]{1,8}")
    }
}

/** Result of [ArtifactStore.scan]: readable artifacts (oldest first) and the names of sidecars that could not be read. */
data class ArtifactScan(val artifacts: List<Artifact>, val unreadable: List<String>)
