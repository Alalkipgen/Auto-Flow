package io.github.alalkipgen.autoflow.desktop

import io.github.alalkipgen.autoflow.platform.FileShare
import io.github.alalkipgen.autoflow.platform.PlatformResult
import java.awt.Desktop
import java.io.File

/** Export screens on the desktop: Open plays the mp4 in the default player, Open folder shows the exports; no share sheet. */
class DesktopFileShare : FileShare {
    override fun open(path: String, mime: String): PlatformResult<Unit> = try {
        val desktop = opener()
        if (desktop == null) {
            PlatformResult.Unsupported("Opening files is not available here; the video is in ${File(path).parent}")
        } else {
            desktop.open(File(path))
            PlatformResult.Ok(Unit)
        }
    } catch (e: Exception) {
        PlatformResult.Failed("Cannot open the video: ${e.message ?: e::class.simpleName}")
    }

    override val sharesFiles: Boolean get() = false

    override fun openFolder(path: String): PlatformResult<Unit> = try {
        val desktop = opener()
        val dir = File(path)
        when {
            desktop == null -> PlatformResult.Unsupported("Opening folders is not available here: $path")
            !dir.isDirectory -> PlatformResult.Failed("The folder is gone: $path")
            else -> { desktop.open(dir); PlatformResult.Ok(Unit) }
        }
    } catch (e: Exception) {
        PlatformResult.Failed("Cannot open the folder: ${e.message ?: e::class.simpleName}")
    }

    /** Asked before [Desktop.getDesktop], which throws on a system without it (headless, no desktop session). */
    private fun opener(): Desktop? =
        if (Desktop.isDesktopSupported()) Desktop.getDesktop().takeIf { it.isSupported(Desktop.Action.OPEN) } else null

    override fun share(path: String, mime: String, title: String): PlatformResult<Unit> =
        PlatformResult.Unsupported("There is no share sheet on the desktop; the video is in ${File(path).parent}")
}
