package io.github.alalkipgen.autoflow.android.render

import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.media.render.Clip
import io.github.alalkipgen.autoflow.media.render.RenderGraph
import io.github.alalkipgen.autoflow.media.render.RenderJob
import io.github.alalkipgen.autoflow.media.render.RenderPresets
import java.io.File
import java.nio.file.Files
import java.util.UUID

/** A fresh temp folder, deleted with everything in it (links removed, never followed) when the test JVM exits. */
fun tempDir(): File = Files.createTempDirectory("af-render").also { dir -> synchronized(made) { made += dir } }.toFile()

private val made = mutableListOf<java.nio.file.Path>().also { dirs ->
    Runtime.getRuntime().addShutdownHook(Thread {
        synchronized(dirs) {
            dirs.filter { Files.exists(it) }.forEach { dir ->
                runCatching { Files.walk(dir).use { p -> p.sorted(Comparator.reverseOrder()).forEach { runCatching { Files.deleteIfExists(it) } } } }
            }
        }
    })
}

fun newId(): String = UUID.randomUUID().toString()

fun testJob(dir: File, title: String = "Test") = RenderJob(
    title = title,
    graph = RenderGraph(clips = listOf(Clip(null, trimOutMs = 1_000, label = "#01")), output = RenderPresets.preview(Ratio.R9_16)),
    workDir = dir.path,
    files = emptyMap(),
    fontsDir = "fonts",
    outputName = "exports/test",
)
