package io.github.alalkipgen.autoflow.core.io

/**
 * Minimal file access used by the :core stores. Paths are `/`-separated strings. Implementations may throw; the
 * stores catch and map failures to `CoreError.Io`. There is deliberately no delete: artifacts are write-once and
 * the app never deletes them (AGENTS.md).
 */
interface FileSystem {
    fun exists(path: String): Boolean

    /** Stable folder identity for the rebuildable recents index, not an authorization check. */
    fun canonicalPath(path: String): String = path.trimEnd('/').ifEmpty { "/" }

    /** Creates [path] and any missing parents. No-op when it already exists. */
    fun createDirectories(path: String)

    /** Names (not paths) of the direct children of [path]; empty when [path] is not a directory. */
    fun list(path: String): List<String>

    fun read(path: String): ByteArray

    /** Creates or truncates [path], writes [bytes], and forces them to storage (fsync) before returning. */
    fun writeDurably(path: String, bytes: ByteArray)

    /** Renames [from] to [to] atomically, replacing [to] if it exists. */
    fun atomicMove(from: String, to: String)

    /** Removes the file [path] if it is there; false when nothing was removed (a file system that cannot remove keeps it). */
    fun deleteFile(path: String): Boolean = false

    /** Bytes free for the app on the storage that holds [path] (or its nearest existing parent); null = unknown. */
    fun freeBytes(path: String): Long? = null

    /** Size of the file at [path] in bytes. Implementations should not read the file for this. */
    fun size(path: String): Long = read(path).size.toLong()

    /**
     * Up to [length] bytes of [path] from [offset] (fewer at the end of the file, none past it): a large file read a part
     * at a time (Watch Mode uploads its proxy in chunks). Implementations should not read the whole file.
     */
    fun readRange(path: String, offset: Long, length: Int): ByteArray {
        val all = read(path)
        val from = offset.coerceIn(0, all.size.toLong()).toInt()
        return all.copyOfRange(from, from + minOf(length.coerceAtLeast(0), all.size - from))
    }

    /**
     * Copies [from] to [to] (created or truncated) and forces it to storage. Implementations should stream: this is
     * used for files too large for memory (a movie).
     */
    fun copyDurably(from: String, to: String) = writeDurably(to, read(from))

    /**
     * Runs [block] while holding the exclusive lock of the project folder [dir]: other threads of this
     * process wait, and on java.nio ([io.github.alalkipgen.autoflow.platform.JvmFs]) so do other processes (an OS
     * file lock on `<dir>/.cache/project.lock`, e.g. a second desktop window). Re-entrant. The default runs [block]
     * directly: for single-threaded test doubles such as [InMemoryFileSystem].
     */
    fun <T> withFolderLock(dir: String, block: () -> T): T = block()
}

/** Joins a directory and a child name with `/`. */
fun joinPath(dir: String, name: String): String = if (dir.endsWith('/')) dir + name else "$dir/$name"
