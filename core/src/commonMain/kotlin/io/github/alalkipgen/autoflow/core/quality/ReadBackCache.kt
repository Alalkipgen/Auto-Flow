package io.github.alalkipgen.autoflow.core.quality

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.CoreJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What read-back heard in one take or line (P11-3b), with the model that heard it. */
@Serializable
@SerialName("ReadBackHeard")
data class ReadBackHeard(val hash: String, val heard: String, val model: String? = null)

/**
 * Read-back results of one project by artifact hash, under `<project>/.cache/read-back/<hash>.json` (§6.5): a take is
 * read back once and the paid answer kept; the comparison is worked out each time it is shown. Safe to delete (the
 * next run asks again); artifacts are never touched.
 */
class ReadBackCache(private val fs: FileSystem, projectDir: String) {
    private val dir = joinPath(joinPath(projectDir, ".cache"), "read-back")

    fun get(hash: String): ReadBackHeard? = path(hash)?.takeIf(fs::exists)?.let { p ->
        runCatching { CoreJson.decodeFromString(ReadBackHeard.serializer(), fs.read(p).decodeToString()) }.getOrNull()?.takeIf { it.hash == hash }
    }

    fun put(heard: ReadBackHeard) {
        val p = path(heard.hash) ?: return
        fs.createDirectories(dir)
        fs.writeDurably("$p.tmp", CoreJson.encodeToString(ReadBackHeard.serializer(), heard).encodeToByteArray())
        fs.atomicMove("$p.tmp", p)
    }

    /** Only plain hex-like names: a hash never leaves the cache folder. */
    private fun path(hash: String): String? = hash.takeIf { it.isNotEmpty() && it.length <= 128 && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } }
        ?.let { joinPath(dir, "$it.json") }
}
