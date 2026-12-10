package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.audio.WavWords
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.text.WordTimes
import io.github.alalkipgen.autoflow.core.text.WordTiming

/**
 * Word timing of a voice take (docs/specs/voice-audio.md, Word timing): the Edge voice's own word boundaries when the
 * take still carries them (`WavWords`), else its pauses matched to the text's phrase breaks; in the take's own time,
 * over the text it says. Kept next to the take as `<take>.words.json`.
 */
object TakeWords {
    const val SUFFIX = ".words.json"

    /** Edge's word starts run this much (at most) ahead of the decoded sound: the mp3 decoder's delay. */
    private const val MAX_DECODER_DELAY_MS = 150L

    /** The word timing of take [wav] saying [text]; null when it is not a readable WAV, is silent or [text] has nothing to time. */
    fun of(wav: ByteArray, text: String): WordTimes? {
        val pcm = PcmWav.parse(wav) ?: return null
        val (lead, ms) = pcm.voicedMs() ?: return null
        val words = WavWords.read(wav)
        val spans = if (!words.isNullOrEmpty()) {
            // Edge counts from its own start; the decoded sound starts a little later (mp3 delay), so the first word
            // starts where the voice is first heard.
            val shift = (lead - words.first().startMs).coerceIn(0, MAX_DECODER_DELAY_MS)
            WordTiming.fromWords(text, words, shift, lead + ms)
        } else emptyList()
        val timed = spans.ifEmpty { WordTiming.anchored(text, lead, lead + ms, WordTiming.pauses(pcm.samples, pcm.rate, lead, lead + ms)) }
        return timed.takeIf { it.isNotEmpty() }?.let { WordTimes(text, it) }
    }

    /**
     * [of] for the take at [path] (absolute), read from its `<take>.words.json` while that was made for the same [text],
     * else made and saved there. Null when the take cannot be read or timed.
     */
    fun load(fs: FileSystem, path: String, text: String): WordTimes? {
        val side = path + SUFFIX
        if (fs.exists(side)) runCatching { CoreJson.decodeFromString(WordTimes.serializer(), fs.read(side).decodeToString()) }.getOrNull()
            ?.takeIf { it.text == text }?.let { return it }
        val bytes = runCatching { fs.read(path) }.getOrNull() ?: return null
        val times = of(bytes, text) ?: return null
        runCatching {
            fs.writeDurably("$side.tmp", CoreJson.encodeToString(WordTimes.serializer(), times).encodeToByteArray())
            fs.atomicMove("$side.tmp", side)
        }
        return times
    }
}
