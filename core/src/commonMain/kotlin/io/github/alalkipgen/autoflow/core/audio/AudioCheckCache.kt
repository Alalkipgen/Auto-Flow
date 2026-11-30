package io.github.alalkipgen.autoflow.core.audio

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.CoreJson

/**
 * AudioCheck results of one project by artifact hash, under `<project>/.cache/audio-check/<hash>.json` (§6.4):
 * derived and recomputable, so a missing or unreadable file is simply measured again; artifacts are never touched.
 */
class AudioCheckCache(private val fs: FileSystem, projectDir: String) {
    private val dir = joinPath(joinPath(projectDir, ".cache"), "audio-check")

    fun get(hash: String): AudioCheckResult? = path(hash)?.takeIf(fs::exists)?.let { p ->
        runCatching { CoreJson.decodeFromString(AudioCheckResult.serializer(), fs.read(p).decodeToString()) }.getOrNull()?.takeIf { it.hash == hash }
    }

    fun put(result: AudioCheckResult) {
        val p = path(result.hash) ?: return
        fs.createDirectories(dir)
        fs.writeDurably("$p.tmp", CoreJson.encodeToString(AudioCheckResult.serializer(), result).encodeToByteArray())
        fs.atomicMove("$p.tmp", p)
    }

    /** Only plain hex-like names: a hash never leaves the cache folder. */
    private fun path(hash: String): String? = hash.takeIf { it.isNotEmpty() && it.length <= 128 && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } }
        ?.let { joinPath(dir, "$it.json") }
}
