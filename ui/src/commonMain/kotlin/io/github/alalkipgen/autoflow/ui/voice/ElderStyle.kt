package io.github.alalkipgen.autoflow.ui.voice

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.media.audio.VoiceStyle

/**
 * F5 U-6f (D-193, D-194): the Elder tone — an Edge take made older-sounding with [VoiceStyle.STRONG] (`elder-strong`:
 * about two semitones lower, 15 % slower, highs from 5 kHz, a slight tremor; ffmpeg's own filters, so the same on
 * Android, Windows and Linux). The plain take and the styled one are written in the Speak job's [folder] as
 * `<name>.plain.wav` / `<name>.elder.wav`; [ffmpeg] runs the binary (args after it, the working folder, a timeout) and
 * gives its exit code and output, or null when there is no ffmpeg.
 */
class ElderStyle(
    private val fs: FileSystem,
    private val ffmpeg: suspend (List<String>, String, Long) -> Pair<Int, String>?,
) {
    /** [wav] in the Elder style (48 kHz 16-bit mono wav); an exception says why it could not be made (Resume retries). */
    suspend fun apply(folder: String, name: String, wav: ByteArray): ByteArray {
        fs.createDirectories(folder)
        val plain = joinPath(folder, "$name.plain.wav")
        val styled = joinPath(folder, "$name.elder.wav")
        fs.writeDurably(plain, wav)
        val r = ffmpeg(VoiceStyle.args(plain, VoiceStyle.STRONG, styled), folder, TIMEOUT_MS) ?: error(NO_FFMPEG)
        if (r.first != 0 || !fs.exists(styled)) error("The Elder style could not be made (ffmpeg ${r.first}): ${r.second.lines().lastOrNull { it.isNotBlank() }.orEmpty()}")
        return fs.read(styled)
    }

    companion object {
        const val TIMEOUT_MS = 120_000L
        const val NO_FFMPEG = "The Elder style needs ffmpeg, which is not found. Set it up in Settings, then Resume."
    }
}
