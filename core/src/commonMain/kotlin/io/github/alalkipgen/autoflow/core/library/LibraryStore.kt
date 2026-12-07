package io.github.alalkipgen.autoflow.core.library

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Loads and saves the [Library] from `<libraryRoot>/library.json`.
 *
 * [libraryRoot] = `<app data>/library`.
 * File assets sit in `<libraryRoot>/files/`.
 * Projects never reference library paths — Apply copies each file into the project.
 */
class LibraryStore(
    private val fs: FileSystem,
    private val libraryRoot: String,
) {
    private val jsonPath get() = joinPath(libraryRoot, "library.json")

    private val _lexicon = MutableStateFlow(Lexicon(readLibrary().lexicon.toList()))
    /** The last successfully loaded/saved pronunciation snapshot, shared by speech, jobs and rendering. */
    val lexicon: StateFlow<Lexicon> = _lexicon.asStateFlow()

    fun load(): Library = readLibrary().also { _lexicon.value = Lexicon(it.lexicon.toList()) }

    private fun readLibrary(): Library {
        if (!fs.exists(jsonPath)) return Library()
        return runCatching {
            CoreJson.decodeFromString(Library.serializer(), fs.read(jsonPath).decodeToString())
        }.getOrDefault(Library())
    }

    fun save(lib: Library) {
        fs.createDirectories(libraryRoot)
        val tmp = "$jsonPath.tmp"
        fs.writeDurably(tmp, CoreJson.encodeToString(Library.serializer(), lib).encodeToByteArray())
        fs.atomicMove(tmp, jsonPath)
        _lexicon.value = Lexicon(lib.lexicon.toList())
    }

    /**
     * Path to a library file asset, given its relative path (`files/<name>`, e.g. `files/logo.png`).
     * @throws IllegalArgumentException for anything else (`../`, an absolute path, a folder): a damaged or
     * hand-edited `library.json` never reads or copies a file outside `files/`.
     */
    fun assetPath(relative: String): String = joinPath(libraryRoot, FILES_DIR + "/" + assetName(relative))

    /**
     * Copies a library asset into [destDir] using the filename component.
     * Returns the destination path.
     */
    fun copyAsset(relative: String, destDir: String): String {
        val src = assetPath(relative)
        val dest = joinPath(destDir, assetName(relative))
        fs.copyDurably(src, dest)
        return dest
    }

    /**
     * Copies an arbitrary file [srcAbsolute] into the Library's `files/` directory under [destName] (a plain file name).
     * Returns the relative path (`files/<destName>`) for storage in a [BrandKit] or similar.
     * Silently returns null when [srcAbsolute] does not exist.
     */
    fun copyAssetFromPath(srcAbsolute: String, destName: String): String? {
        require(plainName(destName)) { "Not a Library file name: \"$destName\"" }
        if (!fs.exists(srcAbsolute)) return null
        val filesDir = joinPath(libraryRoot, FILES_DIR)
        fs.createDirectories(filesDir)
        val dest = joinPath(filesDir, destName)
        fs.copyDurably(srcAbsolute, dest)
        return "$FILES_DIR/$destName"
    }

    private fun assetName(relative: String): String {
        val name = relative.removePrefix("$FILES_DIR/")
        require(relative.startsWith("$FILES_DIR/") && plainName(name)) { "Not a Library file: \"$relative\"" }
        return name
    }

    private fun plainName(name: String) = name.isNotBlank() && name != "." && name != ".." && name.none { it in "/\\:" || it.code < 32 }

    private companion object {
        const val FILES_DIR = "files"
    }
}
