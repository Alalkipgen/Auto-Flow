package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.io.FileSystem
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

/**
 * The :core [FileSystem] port on java.nio, shared by desktop and Android. Paths may use `/` or the native
 * separator. Writes are forced to storage (`FileChannel.force`) and renames use `ATOMIC_MOVE`; there is no fallback
 * to a non-atomic move. Failures are thrown as `IOException`s, which the stores map to `CoreError.Io`.
 *
 * On Windows a rename over a file that a virus scanner or indexer has just opened can fail for a moment
 * (`AccessDeniedException`), so [atomicMove] retries that case a few times before giving up.
 */
class JvmFs internal constructor(
    private val move: (Path, Path) -> Unit,
    private val sleep: (Long) -> Unit,
    private val moveAttempts: Int,
) : FileSystem, InboxFileDeletion by JvmInboxFileDeletion {
    constructor() : this(::nioAtomicMove, Thread::sleep, MOVE_ATTEMPTS)

    override fun exists(path: String): Boolean = Files.exists(p(path))

    override fun canonicalPath(path: String): String = p(path).toFile().canonicalPath.replace(java.io.File.separatorChar, '/')

    override fun createDirectories(path: String) {
        Files.createDirectories(p(path))
    }

    override fun list(path: String): List<String> {
        val dir = p(path)
        if (!Files.isDirectory(dir)) return emptyList()
        return Files.newDirectoryStream(dir).use { entries -> entries.map { it.fileName.toString() } }.sorted()
    }

    override fun read(path: String): ByteArray = Files.readAllBytes(p(path))

    override fun writeDurably(path: String, bytes: ByteArray) {
        val opts = arrayOf(StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)
        FileChannel.open(p(path), *opts).use { ch ->
            val buf = ByteBuffer.wrap(bytes)
            while (buf.hasRemaining()) ch.write(buf)
            ch.force(true)
        }
    }

    override fun size(path: String): Long = Files.size(p(path))

    /** The file store's answer, so a full disk reads 0 rather than unknown; `File.usableSpace` only when the store cannot tell. */
    override fun freeBytes(path: String): Long? = runCatching {
        val there = generateSequence(p(path).toAbsolutePath().toFile()) { it.parentFile }.firstOrNull { it.exists() }
            ?: return@runCatching null
        knownFreeBytes(store = { Files.getFileStore(there.toPath()).usableSpace }, file = { there.usableSpace })
    }.getOrNull()

    /** Reads only the asked part (Watch Mode's chunked upload never holds the whole proxy in memory). */
    override fun readRange(path: String, offset: Long, length: Int): ByteArray =
        FileChannel.open(p(path), StandardOpenOption.READ).use { ch ->
            val from = offset.coerceAtLeast(0)
            val buf = ByteBuffer.allocate((ch.size() - from).coerceIn(0, length.coerceAtLeast(0).toLong()).toInt())
            var at = from
            while (buf.hasRemaining()) {
                val n = ch.read(buf, at)
                if (n < 0) break
                at += n
            }
            buf.array().copyOf(buf.position())
        }

    /** Streams with a 1 MiB buffer, then fsyncs (a movie of several GB never sits in memory). */
    override fun copyDurably(from: String, to: String) {
        val opts = arrayOf(StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)
        FileChannel.open(p(from), StandardOpenOption.READ).use { src ->
            FileChannel.open(p(to), *opts).use { dst ->
                val buf = ByteBuffer.allocate(1 shl 20)
                while (src.read(buf) >= 0) {
                    buf.flip()
                    while (buf.hasRemaining()) dst.write(buf)
                    buf.clear()
                }
                dst.force(true)
            }
        }
    }

    override fun deleteFile(path: String): Boolean = p(path).let { Files.isRegularFile(it) && Files.deleteIfExists(it) }

    override fun atomicMove(from: String, to: String) {
        val src = p(from)
        val dst = p(to)
        var attempt = 1
        while (true) {
            try {
                move(src, dst)
                break
            } catch (e: AccessDeniedException) {
                if (attempt >= moveAttempts) throw e
                sleep(RETRY_DELAY_MS * attempt)
                attempt++
            }
        }
        syncDirectory(dst.toAbsolutePath().parent)
    }

    /**
     * One [ReentrantLock] per folder for the threads of this process (shared by every JvmFs), plus an OS
     * `FileChannel.lock` on `<dir>/.cache/project.lock` for other processes; the OS lock is taken once per outermost
     * call because the JVM refuses a second overlapping lock from the same process. `.cache/` is never backed up.
     * Never creates [dir] itself. When the folder is missing or read-only, or its file system cannot lock (some
     * network shares), only the in-process lock is held: a missing or read-only folder cannot be written anyway, and
     * a share without locks gets no protection from other processes (a documented limit). On Windows the folder's name
     * is compared without case, as Windows does.
     */
    override fun <T> withFolderLock(dir: String, block: () -> T): T = withPathLock(dir) { folder, lock ->
        if (lock.holdCount > 1) return@withPathLock block()
        val channel = openLockFile(folder) ?: return@withPathLock block()
        try {
            val osLock = try {
                channel.lock()
            } catch (e: IOException) {
                null
            } catch (e: OverlappingFileLockException) {
                null // this process holds it under another name of the folder (a link): only this name's lock, as on a share
            }
            try {
                block()
            } finally {
                osLock?.release()
            }
        } finally {
            channel.close()
        }
    }

    /** Same process lock, without touching the folder. For moving an app-owned directory out of the namespace. */
    internal fun <T> withPathLock(dir: String, block: (Path, ReentrantLock) -> T): T {
        val folder = p(dir).toAbsolutePath().normalize()
        val lock = FOLDER_LOCKS.computeIfAbsent(lockKey(folder)) { ReentrantLock() }
        lock.lock()
        try {
            return block(folder, lock)
        } finally {
            lock.unlock()
        }
    }

    private fun openLockFile(folder: Path): FileChannel? {
        if (!Files.isDirectory(folder)) return null
        return try {
            val file = folder.resolve(LOCK_DIR).resolve(LOCK_FILE)
            Files.createDirectories(file.parent)
            FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        } catch (e: IOException) {
            null
        }
    }

    private fun p(path: String): Path = Paths.get(path)

    private fun lockKey(folder: Path): String = folderLockKey(folder.toString(), WINDOWS)

    private companion object {
        const val MOVE_ATTEMPTS = 5
        const val RETRY_DELAY_MS = 20L
        const val LOCK_DIR = ".cache"
        const val LOCK_FILE = "project.lock"
        val FOLDER_LOCKS = ConcurrentHashMap<String, ReentrantLock>()
        val WINDOWS = System.getProperty("os.name").orEmpty().startsWith("Windows")
    }
}

/** The process lock's key for [folder]: Windows names `C:\Work\A` and `c:\work\a` the same folder, so they share one. */
internal fun folderLockKey(folder: String, windows: Boolean): String = if (windows) folder.lowercase(Locale.ROOT) else folder

private fun nioAtomicMove(src: Path, dst: Path) {
    Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

/** Makes the rename itself durable where the OS allows opening a directory (Linux, Android); a no-op on Windows. */
private fun syncDirectory(dir: Path?) {
    if (dir == null) return
    try {
        FileChannel.open(dir, StandardOpenOption.READ).use { it.force(true) }
    } catch (_: Exception) {
        // Best effort: Windows cannot open a directory as a channel, and the data file itself is already forced.
    }
}

/**
 * Free bytes from [store] (`FileStore.usableSpace`: it throws when it cannot tell, so its 0 is a full disk), else from
 * [file] (`File.usableSpace`, whose 0 also means "cannot tell", so 0 there is unknown); null = unknown.
 */
internal fun knownFreeBytes(store: () -> Long, file: () -> Long): Long? =
    runCatching(store).getOrNull()?.takeIf { it >= 0 } ?: runCatching(file).getOrNull()?.takeIf { it > 0 }
