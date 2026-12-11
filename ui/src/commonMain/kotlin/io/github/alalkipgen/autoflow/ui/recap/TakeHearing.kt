package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import io.github.alalkipgen.autoflow.core.text.BurmeseSyllables
import io.github.alalkipgen.autoflow.core.text.TimedWord
import io.github.alalkipgen.autoflow.core.text.WordTier
import io.github.alalkipgen.autoflow.media.audio.SpanPcm
import io.github.alalkipgen.autoflow.media.audio.TakeWords
import io.github.alalkipgen.autoflow.ui.media.MediaTools

/**
 * Word timing heard on the device (`docs/perf/on-device-asr-burmese.md`, Uses — the heard tokens were 30–36 ms from
 * Edge's own word times, the pauses 67–90 ms): a Burmese take without Edge's word boundaries is heard once by the
 * Burmese on-device speech model when that is downloaded ([engine], null otherwise), and its timing is saved next to
 * the take ([TakeWords.hear]). Nothing is downloaded or sent for it; without the model a take keeps its pauses.
 */
class TakeHearing(private val engine: () -> OnDeviceSpeech?, private val media: MediaTools?, private val fs: FileSystem) {
    /** True when the take at [path] saying [text] is timed by what was heard (now or before); [workDir] holds the scratch sound. */
    suspend fun hear(path: String, text: String, workDir: String): Boolean {
        if (text.none(BurmeseSyllables::isBurmese)) return false
        val times = TakeWords.hear(fs, path, text) { file, ms -> listen(file, ms, workDir) }
        return times?.spans?.any { it.tier == WordTier.TOKENS } == true
    }

    private suspend fun listen(file: String, ms: Long, workDir: String): List<TimedWord>? {
        val speech = engine() ?: return null
        val runner = media?.runner ?: return null
        val ffmpeg = media.ffmpeg() ?: return null
        val sound = SpanPcm(runner, ffmpeg, fs).read(file, 0, ms, workDir) as? SpanPcm.Result.Read ?: return null
        return runCatching { speech.transcribe(sound.samples, sound.rate, LANG) }.getOrNull()?.flatMap { it.tokens }
    }

    companion object {
        /** The one language this use was checked on. */
        const val LANG = "my"

        /** The project folder's scratch for the sound a take is heard from. */
        const val WORK_DIR = ".cache/take-hearing"
    }
}
