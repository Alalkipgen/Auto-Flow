package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceVoice
import io.github.alalkipgen.autoflow.core.ondevice.SpokenAudio
import io.github.alalkipgen.autoflow.core.voice.nara.NaraEncoded
import io.github.alalkipgen.autoflow.core.voice.nara.NaraFrontend
import io.github.alalkipgen.autoflow.core.voice.nara.NaraGraphs
import io.github.alalkipgen.autoflow.core.voice.nara.NaraLatin
import io.github.alalkipgen.autoflow.core.voice.nara.NaraSynthesis
import io.github.alalkipgen.autoflow.core.voice.nara.NaraVoiceMeta
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.float
import kotlinx.serialization.json.intOrNull

/**
 * A Nara Mini v1 voice on sherpa-onnx's ONNX Runtime ([SharedOrt]): its encoder and decoder loaded by path (once,
 * kept until [close]), its `voice.json`, the Kotlin frontend. One class for Android, Windows and Linux.
 */
class NaraMiniVoice private constructor(private val graphs: OrtGraphs, meta: NaraVoiceMeta, latin: (String) -> String?) : OnDeviceVoice {
    private val synthesis = NaraSynthesis(graphs, meta, NaraFrontend(latin))

    override suspend fun speak(text: String, speed: Double): SpokenAudio = synthesis.speak(text, speed)

    override fun close() = graphs.close()

    private class OrtGraphs(private val encoder: OrtModel, private val decoder: OrtModel) : NaraGraphs {
        override fun encode(tokens: LongArray, style: FloatArray): NaraEncoded {
            val out = encoder.run(mapOf(
                "tokens" to OrtTensor(tokens, longArrayOf(1, tokens.size.toLong())),
                "style" to OrtTensor(style, longArrayOf(1, style.size.toLong())),
            ), listOf("durations", "prosody", "text"))
            return NaraEncoded(out.getValue("durations").longs, out.getValue("prosody").data, out.getValue("text").data)
        }

        override fun decode(prosody: FloatArray, text: FloatArray, frames: Int, style: FloatArray): FloatArray =
            decoder.run(mapOf(
                "prosody" to OrtTensor(prosody, longArrayOf(1, NaraSynthesis.PROSODY.toLong(), frames.toLong())),
                "text" to OrtTensor(text, longArrayOf(1, NaraSynthesis.TEXT.toLong(), frames.toLong())),
                "style" to OrtTensor(style, longArrayOf(1, style.size.toLong())),
            ), listOf("audio")).getValue("audio").data

        override fun close() {
            encoder.close()
            decoder.close()
        }
    }

    companion object {
        /** The voice in [encoder], [decoder] and [voiceJson], [threads] per graph; Latin words through [latin]. */
        fun open(encoder: File, decoder: File, voiceJson: File, threads: Int, latin: (String) -> String? = NaraLatin()): NaraMiniVoice {
            val meta = meta(voiceJson.readText())
            val ort = SharedOrt.get()
            val enc = ort.open(encoder, threads)
            val dec = runCatching { ort.open(decoder, threads) }.getOrElse { enc.close(); throw it }
            return NaraMiniVoice(OrtGraphs(enc, dec), meta, latin)
        }

        /** `voice.json`: vocab (one character → id), centers and styles, sample_rate. */
        fun meta(json: String): NaraVoiceMeta {
            val o = Json.parseToJsonElement(json).jsonObject
            val vocab = o.getValue("vocab").jsonObject.entries.filter { it.key.length == 1 }
                .associate { (k, v) -> k[0].code to v.jsonPrimitive.long }
            val centers = o.getValue("centers").jsonArray.map { it.jsonPrimitive.int }
            val styles = o.getValue("styles").jsonArray.map { s -> s.jsonArray.map { it.jsonPrimitive.float }.toFloatArray() }
            require(centers.size == styles.size && styles.isNotEmpty()) { "voice.json has ${centers.size} centers and ${styles.size} styles" }
            val rate = o["sample_rate"]?.jsonPrimitive?.intOrNull ?: NaraSynthesis.RATE
            require(rate == NaraSynthesis.RATE) { "Nara Mini speaks at ${NaraSynthesis.RATE} Hz, voice.json says $rate" }
            return NaraVoiceMeta(vocab, centers, styles, rate)
        }
    }
}
