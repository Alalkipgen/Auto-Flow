package io.github.alalkipgen.autoflow.core.library

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock

/** Whether `library.json` could be read the last time it was loaded or saved. */
sealed interface LibraryHealth {
    data object Ok : LibraryHealth

    /** The file is there but cannot be read; it is left exactly as it is. [backupAvailable] = a readable `.bak`. */
    data class Damaged(val reason: String, val backupAvailable: Boolean) : LibraryHealth
}

/** A save refused because `library.json` cannot be read: saving would replace everything in it. */
class LibraryDamagedException(val path: String, val reason: String) :
    IllegalStateException("The Library file $path cannot be read ($reason), so nothing was saved.")

/**
 * Loads and saves the [Library] from `<libraryRoot>/library.json`.
 *
 * [libraryRoot] = `<app data>/library`.
 * File assets sit in `<libraryRoot>/files/`.
 * Projects never reference library paths — Apply copies each file into the project.
 *
 * A `library.json` that cannot be read is never replaced: [load] shows an empty Library and [health] says
 * Damaged, [save] refuses, and only the user's choice ([restoreBackup] or [startNew]) changes it, keeping the
 * damaged file as `library.json.damaged-<time>`. Each save keeps the readable file it replaces as `library.json.bak`.
 *
 * Every change runs under [FileSystem.withFolderLock] of [libraryRoot], so two saves never share a temp file.
 */
class LibraryStore(
    private val fs: FileSystem,
    private val libraryRoot: String,
    private val clock: Clock = Clock.System,
) {
    private val jsonPath get() = joinPath(libraryRoot, FILE)
    private val backupPath get() = joinPath(libraryRoot, BACKUP_FILE)

    private val _health = MutableStateFlow<LibraryHealth>(LibraryHealth.Ok)
    /** Damaged while `library.json` cannot be read; updated by every load and save. */
    val health: StateFlow<LibraryHealth> = _health.asStateFlow()

    private val _lexicon = MutableStateFlow(Lexicon(readLibrary().lexicon.toList()))
    /** The last successfully loaded/saved pronunciation snapshot, shared by speech, jobs and rendering. */
    val lexicon: StateFlow<Lexicon> = _lexicon.asStateFlow()

    fun load(): Library = readLibrary().also { _lexicon.value = Lexicon(it.lexicon.toList()) }

    private fun readLibrary(): Library {
        val (library, problem) = readFile(jsonPath) ?: (Library() to null)
        _health.value = if (problem == null) LibraryHealth.Ok
            else LibraryHealth.Damaged(problem, backupReadable())
        return library
    }

    private fun backupReadable() = readFile(backupPath)?.let { it.second == null } == true

    /** Null when [path] does not exist; else the Library, or an empty one and why it could not be read. */
    private fun readFile(path: String): Pair<Library, String?>? {
        if (!fs.exists(path)) return null
        return try {
            CoreJson.decodeFromString(Library.serializer(), fs.read(path).decodeToString()) to null
        } catch (e: Exception) {
            Library() to (e.message?.lineSequence()?.firstOrNull()?.take(200) ?: "invalid JSON")
        }
    }

    /** @throws LibraryDamagedException when `library.json` cannot be read (it is left as it is). */
    fun save(lib: Library) {
        fs.createDirectories(libraryRoot)
        fs.withFolderLock(libraryRoot) {
            val onDisk = readFile(jsonPath)
            onDisk?.second?.let { problem ->
                readLibrary()
                throw LibraryDamagedException(jsonPath, problem)
            }
            val tmp = "$jsonPath.tmp"
            fs.writeDurably(tmp, CoreJson.encodeToString(Library.serializer(), lib).encodeToByteArray())
            // Only a readable Library becomes the backup, so the last good copy is never replaced by a damaged one.
            if (onDisk != null) {
                val bakTmp = "$backupPath.tmp"
                fs.copyDurably(jsonPath, bakTmp)
                fs.atomicMove(bakTmp, backupPath)
            }
            fs.atomicMove(tmp, jsonPath)
            _health.value = LibraryHealth.Ok
            _lexicon.value = Lexicon(lib.lexicon.toList())
        }
    }

    /**
     * Puts the last good copy (`library.json.bak`) back, keeping the damaged file as `library.json.damaged-<time>`.
     * Answers that file's name; null when there is no readable backup (nothing is changed).
     */
    fun restoreBackup(): String? = fs.withFolderLock(libraryRoot) {
        if (!backupReadable()) return@withFolderLock null
        val kept = keepDamaged()
        val tmp = "$jsonPath.tmp"
        fs.copyDurably(backupPath, tmp)
        fs.atomicMove(tmp, jsonPath)
        load()
        kept
    }

    /** Starts an empty Library, keeping the damaged file as `library.json.damaged-<time>` (its name; null = none). */
    fun startNew(): String? = fs.withFolderLock(libraryRoot) {
        val kept = keepDamaged()
        load()
        kept
    }

    /** Moves an unreadable `library.json` aside; a readable one is never moved. */
    private fun keepDamaged(): String? {
        if (readFile(jsonPath)?.second == null) return null
        val name = "$FILE.damaged-${clock.now().toEpochMilliseconds()}"
        fs.atomicMove(jsonPath, joinPath(libraryRoot, name))
        return name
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

    companion object {
        const val FILE = "library.json"
        const val BACKUP_FILE = "library.json.bak"
        private const val FILES_DIR = "files"
    }
}
