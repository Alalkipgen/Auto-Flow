package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath

/** Keeps a file picked for a setting in the app folder [root], so the saved path outlives the picker's temporary copy. */
class SettingsFiles(private val fs: FileSystem, private val root: String) {
    /** `<root>/added-fonts/<hash>.ttf`, so the same font added twice is one file. Null = it could not be kept. */
    fun keepFont(path: String): String? = runCatching {
        val name = Sha256.hex(fs.read(path)).take(16) + "." + path.substringAfterLast('.').lowercase()
        keep(path, joinPath(root, FONTS_DIR), name)
    }.getOrNull()

    /** `<root>/models-config.json`, replaced by the next pick. Null = it could not be kept. */
    fun keepModelsConfig(path: String): String? = runCatching { keep(path, root, MODELS_CONFIG) }.getOrNull()

    private fun keep(from: String, dir: String, name: String): String {
        fs.createDirectories(dir)
        val to = joinPath(dir, name)
        fs.copyDurably(from, "$to.tmp")
        fs.atomicMove("$to.tmp", to)
        return to
    }

    companion object {
        const val FONTS_DIR = "added-fonts"
        const val MODELS_CONFIG = "models-config.json"
    }
}
