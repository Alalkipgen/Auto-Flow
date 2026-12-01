package io.github.alalkipgen.autoflow.ui.voice

import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.media.audio.Denoise
import io.github.alalkipgen.autoflow.ui.settings.BundledConfig

/**
 * N-11b (D-187): RNNoise's model (`config/denoise/rnnoise-std.rnnn`, D-186) copied once into `<app dir>/denoise/`,
 * because ffmpeg's `arnndn` reads it from a file. Rewritten when missing or not the pinned SHA-256; [path] is null when
 * the app does not ship it, the shipped bytes are not the pinned model, or the folder cannot be written.
 */
class DenoiseModel(private val fs: FileSystem, private val dir: String?, private val source: BundledConfig?) {
    val path: String? by lazy { install() }

    private fun install(): String? {
        val target = dir ?: return null
        return runCatching {
            val path = joinPath(target, Denoise.MODEL)
            if (fs.exists(path) && Sha256.hex(fs.read(path)) == Denoise.MODEL_SHA256) return@runCatching path
            val bytes = source?.configBytes("$DIR/${Denoise.MODEL}")?.takeIf { Sha256.hex(it) == Denoise.MODEL_SHA256 }
                ?: return@runCatching null
            fs.createDirectories(target)
            fs.writeDurably(path, bytes)
            path
        }.getOrNull()
    }

    companion object {
        /** The folder in `config/` and in the app dir. */
        const val DIR = "denoise"
    }
}
