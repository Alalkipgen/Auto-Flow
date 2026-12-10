package io.github.alalkipgen.autoflow.core.audio

import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.text.TimedWord
import kotlinx.serialization.builtins.ListSerializer

/**
 * A voice's own word times carried inside its WAV, in an `afwd` chunk before the sound (players and ffmpeg skip
 * chunks they do not know). Only bytes kept as they are keep it: a take changed after TTS (a style, a speed, cut
 * pauses) is written again without it, and Word timing then finds its words from its pauses.
 */
object WavWords {
    const val CHUNK = "afwd"

    /** [wav] with [words] (ms from the start of its sound) added before its `data` chunk; [wav] itself when it is not a WAV. */
    fun embed(wav: ByteArray, words: List<TimedWord>): ByteArray {
        val data = chunkAt(wav, "data") ?: return wav
        if (words.isEmpty()) return wav
        val body = CoreJson.encodeToString(ListSerializer(TimedWord.serializer()), words).encodeToByteArray()
        val pad = body.size and 1
        val chunk = ByteArray(8 + body.size + pad)
        CHUNK.encodeToByteArray().copyInto(chunk)
        putInt(chunk, 4, body.size)
        body.copyInto(chunk, 8)
        val out = wav.copyOfRange(0, data) + chunk + wav.copyOfRange(data, wav.size)
        // A RIFF size left unset by a streamed write (0 or all ones) stays unset.
        val riff = int(wav, 4)
        if (riff != 0 && riff != -1) putInt(out, 4, riff + chunk.size)
        return out
    }

    /** The words in [wav]'s `afwd` chunk, null when it has none. */
    fun read(wav: ByteArray): List<TimedWord>? {
        val at = chunkAt(wav, CHUNK) ?: return null
        val size = int(wav, at + 4)
        if (size < 0 || at + 8 + size > wav.size) return null
        return runCatching { CoreJson.decodeFromString(ListSerializer(TimedWord.serializer()), wav.decodeToString(at + 8, at + 8 + size)) }.getOrNull()
    }

    /** Where chunk [id] starts in [wav] (its 8-byte header), null when it is not there or [wav] is not a WAV. */
    private fun chunkAt(wav: ByteArray, id: String): Int? {
        if (wav.size < 12 || wav.decodeToString(0, 4) != "RIFF" || wav.decodeToString(8, 12) != "WAVE") return null
        var pos = 12
        while (pos + 8 <= wav.size) {
            val name = wav.decodeToString(pos, pos + 4)
            if (name == id) return pos
            if (name == "data") return null
            val size = int(wav, pos + 4)
            if (size < 0) return null
            pos += 8 + size + (size and 1)
        }
        return null
    }

    private fun int(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)

    private fun putInt(b: ByteArray, at: Int, v: Int) {
        for (i in 0..3) b[at + i] = (v ushr (8 * i)).toByte()
    }
}
