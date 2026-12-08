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

/**
 * [path] (`build/...`) under this module's build folder, which the Gradle test task passes in, so evidence lands in
 * `ui/build/...` whatever the working directory is. Outside Gradle it stays relative to the working directory.
 */
internal fun buildPath(path: String): String {
    val build = System.getProperty("autoflow.buildDir") ?: return path
    return File(build, path.removePrefix("build/")).path
}

/** The repository folder: passed in by the Gradle test task, else the nearest parent with `settings.gradle.kts`. */
internal fun repositoryRoot(): File = System.getProperty("autoflow.rootDir")?.let(::File)
    ?: generateSequence(File("").absoluteFile) { it.parentFile }.firstOrNull { File(it, "settings.gradle.kts").isFile }
    ?: error("No settings.gradle.kts above ${File("").absolutePath}: run the test from the repository")

private fun deleteTree(dir: Path) {
    if (!Files.exists(dir)) return
    runCatching { Files.walk(dir).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { runCatching { Files.deleteIfExists(it) } } } }
}
