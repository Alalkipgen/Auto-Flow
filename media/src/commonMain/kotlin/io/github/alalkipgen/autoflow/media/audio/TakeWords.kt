package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.audio.WavWords
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.text.TimedWord
import io.github.alalkipgen.autoflow.core.text.WordTier
import io.github.alalkipgen.autoflow.core.text.WordTimes
import io.github.alalkipgen.autoflow.core.text.WordTiming

/**
 * Word timing of a voice take (docs/specs/voice-audio.md, Word timing): the Edge voice's own word boundaries when the
 * take still carries them (`WavWords`), else what on-device speech heard in it ([hear]: its tokens aligned to the text),
 * else its pauses matched to the text's phrase breaks; in the take's own time, over the text it says. Kept next to the
 * take as `<take>.words.json`.
 */
object TakeWords {
    const val SUFFIX = ".words.json"

    /** Edge's word starts run this much (at most) ahead of the decoded sound: the mp3 decoder's delay. */
    private const val MAX_DECODER_DELAY_MS = 150L

    /**
     * The word timing of take [wav] saying [text] ([heard]: on-device speech's tokens of it, in its time, if any); null when
     * it is not a readable WAV, is silent or [text] has nothing to time.
     */
    fun of(wav: ByteArray, text: String, heard: List<TimedWord>? = null): WordTimes? {
        val pcm = PcmWav.parse(wav) ?: return null
        val (lead, ms) = pcm.voicedMs() ?: return null
        val words = WavWords.read(wav)
        val spans = if (!words.isNullOrEmpty()) {
            // Edge counts from its own start; the decoded sound starts a little later (mp3 delay), so the first word
            // starts where the voice is first heard.
            val shift = (lead - words.first().startMs).coerceIn(0, MAX_DECODER_DELAY_MS)
            WordTiming.fromWords(text, words, shift, lead + ms)
        } else emptyList()
        val timed = spans.ifEmpty { heard?.let { WordTiming.fromHeard(text, it, lead, lead + ms) }.orEmpty() }.ifEmpty { WordTiming.anchored(text, lead, lead + ms, WordTiming.pauses(pcm.samples, pcm.rate, lead, lead + ms)) }
        return timed.takeIf { it.isNotEmpty() }?.let { WordTimes(text, it) }
    }

    /**
     * [of] for the take at [path] (absolute), read from its `<take>.words.json` while that was made for the same [text],
     * else made and saved there. Null when the take cannot be read or timed.
     */
    fun load(fs: FileSystem, path: String, text: String): WordTimes? {
        saved(fs, path, text)?.let { return it }
        val bytes = runCatching { fs.read(path) }.getOrNull() ?: return null
        return of(bytes, text)?.also { save(fs, path, it) }
    }

    /**
     * [load] with on-device speech: a take without Edge's word boundaries and not yet timed by what was heard is given to
     * [listen] (the take's path and length in ms → its tokens, null when it cannot be heard now) and its timing saved
     * from the tokens; any other take is [load]ed as it is.
     */
    suspend fun hear(fs: FileSystem, path: String, text: String, listen: suspend (String, Long) -> List<TimedWord>?): WordTimes? {
        val saved = saved(fs, path, text)
        if (saved != null && saved.spans.any { it.tier == WordTier.EDGE || it.tier == WordTier.TOKENS }) return saved
        val bytes = runCatching { fs.read(path) }.getOrNull() ?: return saved
        if (!WavWords.read(bytes).isNullOrEmpty()) return load(fs, path, text)
        val pcm = PcmWav.parse(bytes) ?: return saved
        val tokens = listen(path, pcm.samples.size * 1000L / pcm.rate)?.takeIf { it.isNotEmpty() } ?: return saved ?: load(fs, path, text)
        val times = of(bytes, text, tokens) ?: return saved
        save(fs, path, times)
        return times
    }

    /** The saved timing of the take at [path] when it was made for the same [text]. */
    private fun saved(fs: FileSystem, path: String, text: String): WordTimes? {
        val side = path + SUFFIX
        if (!fs.exists(side)) return null
        return runCatching { CoreJson.decodeFromString(WordTimes.serializer(), fs.read(side).decodeToString()) }.getOrNull()?.takeIf { it.text == text }
    }

    private fun save(fs: FileSystem, path: String, times: WordTimes) {
        val side = path + SUFFIX
        runCatching {
            fs.writeDurably("$side.tmp", CoreJson.encodeToString(WordTimes.serializer(), times).encodeToByteArray())
            fs.atomicMove("$side.tmp", side)
        }
    }
}
