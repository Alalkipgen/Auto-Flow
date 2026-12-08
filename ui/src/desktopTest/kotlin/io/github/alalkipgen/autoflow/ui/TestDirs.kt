package io.github.alalkipgen.autoflow.ui

import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * A fresh temp folder that is deleted, with everything in it, when the test JVM exits, so repeated runs do not fill
 * the temp folder. A fixture shared by a test class's runs (a companion `by lazy`) keeps its folder until then.
 * Links inside are removed, never followed.
 */
internal fun testTempDir(prefix: String): File = Files.createTempDirectory(prefix).also { dir ->
    synchronized(made) { made += dir }
}.toFile()

private val made: MutableList<Path> = mutableListOf<Path>().also { dirs ->
    Runtime.getRuntime().addShutdownHook(Thread { synchronized(dirs) { dirs.forEach(::deleteTree) } })
}

private fun deleteTree(dir: Path) {
    if (!Files.exists(dir)) return
    runCatching { Files.walk(dir).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { runCatching { Files.deleteIfExists(it) } } } }
}
