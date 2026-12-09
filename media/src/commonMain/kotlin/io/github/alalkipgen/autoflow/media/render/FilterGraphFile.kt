package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import kotlin.random.Random

/**
 * Long filter graphs go to a file instead of the command line: one argument is at most 128 KiB on Linux and Android,
 * a whole command at most 32 767 characters on Windows, and a long dub's ducking or a long recap passes both.
 * ffmpeg 7 and newer read the graph with `-/filter_complex <file>`; an older ffmpeg that does not know that form is
 * given `-filter_complex_script <file>` (the same file) instead.
 */
object FilterGraphFile {
    /** A graph up to this many characters stays on the command line (short commands and their logs as before). */
    const val INLINE_MAX = 4_000

    /** Where the graph files are written while ffmpeg runs, under the work folder. */
    const val DIR = ".cache/ffmpeg-graphs"

    private val GRAPH_OPTIONS = setOf("-filter_complex", "-lavfi")

    /** The graphs of [args] that are too long to pass inline: the index of each value. */
    fun longGraphs(args: List<String>): List<Int> =
        args.indices.filter { i -> i > 0 && args[i - 1] in GRAPH_OPTIONS && args[i].length > INLINE_MAX }

    /** [args] with the values at [files] (index → graph file) read from those files, in the ffmpeg 7+ form or the [old] one. */
    fun use(args: List<String>, files: Map<Int, String>, old: Boolean = false): List<String> = args.mapIndexed { i, a ->
        when {
            i + 1 in files -> if (old) "-filter_complex_script" else "-/filter_complex"
            i in files -> files.getValue(i)
            else -> a
        }
    }

    /** The graph file could not be written (a full disk, a folder that cannot be written). */
    class CannotWrite(message: String) : Exception(message)

    /** True when ffmpeg's [tail] says it does not know `-/filter_complex` (an ffmpeg older than 7). */
    fun unknownForm(tail: List<String>): Boolean = tail.any { "Unrecognized option '/filter_complex'" in it }

    /**
     * Runs [block] with the long graphs of [args] in files under [workDir] (deleted afterwards, also on failure and
     * cancel); [args] as they are when nothing is long or there is no [fs] to write with.
     */
    suspend fun <T> withFiles(fs: FileSystem?, workDir: String, args: List<String>, block: suspend (Map<Int, String>) -> T): T {
        val long = longGraphs(args)
        if (fs == null || long.isEmpty()) return block(emptyMap())
        val dir = joinPath(workDir, DIR)
        val files = long.associateWith { joinPath(dir, "graph-${Random.nextLong().toULong().toString(16)}.txt") }
        try {
            try {
                fs.createDirectories(dir)
                files.forEach { (i, path) -> fs.writeDurably(path, args[i].encodeToByteArray()) }
            } catch (e: Exception) {
                throw CannotWrite("cannot write the filter graph to $dir: ${e.message}")
            }
            return block(files)
        } finally {
            files.values.forEach { runCatching { fs.deleteFile(it) } }
        }
    }
}
