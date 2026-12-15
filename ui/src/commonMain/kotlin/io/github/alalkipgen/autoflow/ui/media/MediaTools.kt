package io.github.alalkipgen.autoflow.ui.media

import io.github.alalkipgen.autoflow.media.audio.SourceSound
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.platform.ToolLocator
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore

/**
 * Where ffmpeg / ffprobe are for the screens (desktop: the Settings path, else `PATH`; Android: bundled) and
 * the [runner] that starts them. [runner] is null when the app binds no `ToolRunner`; then nothing is probed.
 */
class MediaTools(private val settings: SettingsStore, private val tools: ToolLocator, val runner: ToolRunner?) {
    fun ffmpeg(): String? = settings.state.value.ffmpegPath.takeUnless { tools.bundled } ?: tools.findFfmpeg()

    /** Existing Settings override; null lets the desktop backend discover installed VLC. */
    fun vlcDir(): String? = settings.state.value.vlcPath ?: tools.findVlc()

    fun ffprobe(): String? = tools.findFfprobe() ?: ffmpeg()?.let(::probeNextTo)

    /** Length of the audio in [file] (ffprobe), or null when it cannot be read or has no audio stream. */
    suspend fun audioDurationMs(file: String): Long? {
        val run = runner ?: return null
        val probe = ffprobe() ?: return null
        val r = MediaProbe(run, probe).probe(file, parentOf(file))
        return (r as? MediaProbe.Result.Ok)?.info?.takeIf { it.hasAudio && it.durationMs > 0 }?.durationMs
    }

    /** Length of the video in [file] (ffprobe), or null when it cannot be read or has no picture. */
    suspend fun videoDurationMs(file: String): Long? {
        val run = runner ?: return null
        val probe = ffprobe() ?: return null
        val r = MediaProbe(run, probe).probe(file, parentOf(file))
        return (r as? MediaProbe.Result.Ok)?.info?.takeIf { it.hasVideo && it.durationMs > 0 }?.durationMs
    }

    /** Sound in package: [video]'s sound as 16 kHz mono FLAC at [out] ([SourceSound.packageArgs]); false when it cannot. */
    suspend fun packageSound(video: String, out: String, leadMs: Long): Boolean {
        val run = runner ?: return false
        val ff = ffmpeg() ?: return false
        val r = run.run(listOf(ff) + SourceSound.packageArgs(video, out, leadMs), parentOf(out), SOUND_TIMEOUT_MS, keepOutput = false) {}
        return r is ToolExec.Done && !r.timedOut && r.exitCode == 0
    }

    companion object {
        private const val SOUND_TIMEOUT_MS = 30 * 60_000L

        /**
         * `…/ffmpeg.exe` → `…/ffprobe.exe`, `…/libffmpeg.so` → `…/libffprobe.so`; `/` or `\` separators. A name
         * without `ffmpeg` (a renamed binary) → `ffprobe` (`.exe` kept) in the same folder, never the ffmpeg itself.
         */
        fun probeNextTo(ffmpeg: String): String {
            val cut = maxOf(ffmpeg.lastIndexOf('/'), ffmpeg.lastIndexOf('\\')) + 1
            val name = ffmpeg.substring(cut)
            val probe = if (name.contains("ffmpeg", ignoreCase = true)) name.replace("ffmpeg", "ffprobe", ignoreCase = true)
                else "ffprobe" + if (name.endsWith(".exe", ignoreCase = true)) ".exe" else ""
            return ffmpeg.substring(0, cut) + probe
        }

        fun parentOf(file: String): String {
            val cut = maxOf(file.lastIndexOf('/'), file.lastIndexOf('\\'))
            return if (cut > 0) file.substring(0, cut) else "."
        }
    }
}
