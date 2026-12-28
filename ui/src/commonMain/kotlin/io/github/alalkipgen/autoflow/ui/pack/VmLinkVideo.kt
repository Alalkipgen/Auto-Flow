package io.github.alalkipgen.autoflow.ui.pack

import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.ui.link.LinkImport

/**
 * VM render's video from a link: the app's own Link import at the phone video's picture height, kept in [keptDir]
 * by link, so a later run of the same project takes it without downloading again.
 */
class VmLinkVideo(private val import: LinkImport, private val fs: FileSystem, private val keptDir: String) {
    sealed interface Got {
        data class Ok(val path: String) : Got
        data class Failed(val reason: String) : Got
    }

    /** [progress] gets the bytes so far and the total (0 when unknown). */
    suspend fun fetch(link: String, height: Int?, progress: (Long, Long) -> Unit = { _, _ -> }): Got {
        val key = Sha256.hex(link.trim().encodeToByteArray()).take(KEY_CHARS)
        kept(key)?.let { return Got.Ok(it) }
        val found = when (val look = import.look(link, height)) {
            is LinkImport.Look.Found -> look
            is LinkImport.Look.Failed -> return Got.Failed(failed(look.reason.name, look.detail))
        }
        return when (val r = import.download(found, progress = progress)) {
            is LinkImport.Fetched.Failed -> Got.Failed(failed(r.reason.name, r.detail))
            is LinkImport.Fetched.Ok -> {
                fs.createDirectories(keptDir)
                val to = joinPath(keptDir, "$key.${r.path.substringAfterLast('.')}")
                fs.atomicMove(r.path, to)
                runCatching { fs.deleteFile(r.path + LinkImport.LINK_SUFFIX) }
                Got.Ok(to)
            }
        }
    }

    private fun kept(key: String): String? =
        runCatching { fs.list(keptDir) }.getOrDefault(emptyList()).firstOrNull { it.startsWith("$key.") }?.let { joinPath(keptDir, it) }

    private fun failed(reason: String, detail: String) =
        "The video link could not be fetched (${reason.lowercase()}${detail.takeIf { it.isNotEmpty() }?.let { ", $it" }.orEmpty()}). " +
            "Put the video on the VM and give it with --source <file>."

    companion object {
        private const val KEY_CHARS = 16
    }
}
