package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.config.RemoteModelConfig
import io.github.alalkipgen.autoflow.ai.config.WebGet
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath

/**
 * M-1 (D-194 §5): the repo's `config/models.json`, checked at most once a day ([RemoteModelConfig.CHECK_EVERY_MS]) and
 * kept as the last good copy in `<root>/models.remote.json`; [loadModelConfig] uses it at the next start, after the
 * user's own file and before the bundled one. Nothing is fetched in fake mode, with the user's own file, or without
 * [web] (tests, CI). The copy is tied to the [build] that fetched it, so an app update starts from its own bundled file.
 */
class RemoteModels(
    private val fs: FileSystem,
    private val root: String,
    private val settings: SettingsStore,
    private val web: WebGet?,
    private val build: String,
    private val now: () -> Long,
) {
    enum class Check { SKIPPED, NOT_DUE, OFFLINE, REJECTED, SAVED }

    private val copyPath = joinPath(root, "models.remote.json")
    private val checkedPath = joinPath(root, "models.remote.checked")

    /** The last good copy for this build, re-checked, else null. */
    fun lastGood(): String? = stamp()?.takeIf { it.second == build }?.let {
        runCatching { fs.read(copyPath).decodeToString() }.getOrNull()?.takeIf { RemoteModelConfig.problem(it) == null }
    }

    suspend fun checkIfDue(): Check {
        val s = settings.state.value
        if (web == null || s.useFakeProviders || !s.modelsConfigPath.isNullOrBlank()) return Check.SKIPPED
        val last = stamp()
        if (last != null && last.second == build && now() - last.first in 0 until RemoteModelConfig.CHECK_EVERY_MS) return Check.NOT_DUE
        val text = web.text(RemoteModelConfig.URL, RemoteModelConfig.MAX_BYTES) ?: return Check.OFFLINE
        val problem = RemoteModelConfig.problem(text)
        if (problem == null) write(copyPath, text)
        write(checkedPath, "${now()} $build")
        return if (problem == null) Check.SAVED else Check.REJECTED
    }

    /** `<epoch ms> <build>` of the last answered check. */
    private fun stamp(): Pair<Long, String>? = runCatching { fs.read(checkedPath).decodeToString() }.getOrNull()?.trim()?.let { line ->
        line.substringBefore(' ').toLongOrNull()?.let { it to line.substringAfter(' ', "") }
    }

    private fun write(path: String, text: String) {
        fs.createDirectories(root)
        fs.writeDurably("$path.tmp", text.encodeToByteArray())
        fs.atomicMove("$path.tmp", path)
    }
}
