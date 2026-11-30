package io.github.alalkipgen.autoflow.ai.fake

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Availability
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.SceneSpan
import io.github.alalkipgen.autoflow.ai.Transcript
import io.github.alalkipgen.autoflow.ai.TranscriptSegment
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.TtsCapabilities
import io.github.alalkipgen.autoflow.ai.TtsProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.codec.Wav
import io.github.alalkipgen.autoflow.ai.speakers.SpeakerRequest
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Offline [TtsProvider]: a quiet sine tone as 16-bit mono WAV, [msPerChar] per character (0.5–30 s),
 * pitch picked from a hash of the inputs. Reports Burmese + designed voices, no replication.
 */
class FakeTtsProvider(
    private val delayMs: Long = 0,
    private val msPerChar: Int = 60,
) : TtsProvider {
    var calls: Int = 0
        private set

    override val capabilities = TtsCapabilities(
        replication = Availability.UNAVAILABLE,
        burmese = true,
        designedVoices = true,
    )

    override suspend fun speak(text: String, voice: VoiceRef, lang: String, style: String?, lockedModel: String?): AiResult<ByteArray> {
        calls++
        if (delayMs > 0) delay(delayMs)
        if (text.isBlank()) return AiResult.Failed("empty_text", "Nothing to speak")
        val seed = fakeSeed(text, voice.id, lang, style.orEmpty())
        val durationMs = (text.trim().length.toLong() * msPerChar).coerceIn(500L, 30_000L)
        val hz = 180.0 + (seed ushr 1) % 160
        val n = (SAMPLE_RATE * durationMs / 1000).toInt()
        val fade = SAMPLE_RATE / 100 // 10 ms ramps, no clicks
        val samples = ShortArray(n) { i ->
            val env = minOf(1.0, i.toDouble() / fade, (n - 1 - i).toDouble() / fade)
            (sin(2 * PI * hz * i / SAMPLE_RATE) * env * AMPLITUDE).roundToInt().toShort()
        }
        return AiResult.Ok(Wav.pcm16Mono(samples, SAMPLE_RATE), Usage(model = MODEL, latencyMs = delayMs))
    }

    companion object {
        const val MODEL = "fake-tts"
        const val SAMPLE_RATE = 24_000
        private const val AMPLITUDE = 6_000.0
    }
}

/**
 * Offline [TranscribeProvider]: contiguous [segmentMs] segments covering the audio (WAV duration, else
 * [fallbackDurationMs]); text cycles through [lines], or fixture lines in Burmese for `lang = "my"`. Given lyric lines
 * to align, it spreads them evenly over the audio.
 */
class FakeTranscribeProvider(
    private val delayMs: Long = 0,
    private val lines: List<String> = emptyList(),
    private val segmentMs: Long = 4_000,
    private val fallbackDurationMs: Long = 30_000,
    /** P11-3: what read-back hears in a clip; null = a fixture line. */
    private val readBack: (ReadClip) -> String? = { null },
    /** P12-0: the speaker-pass answer for a request; null = [fakeSpeakers]. */
    private val speakers: (SpeakerRequest) -> JsonElement? = { null },
) : TranscribeProvider {
    var calls: Int = 0
        private set

    override suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<Transcript> {
        calls++
        if (delayMs > 0) delay(delayMs)
        if (audio.isEmpty()) return AiResult.Failed("empty_audio", "Audio is empty")
        val duration = (Wav.parse(audio)?.durationMs ?: fallbackDurationMs).coerceAtLeast(1)
        if (lines.isNotEmpty()) {
            // Alignment: the known lines spread evenly over the audio, in order.
            val each = duration / lines.size
            val segments = lines.mapIndexed { i, line -> TranscriptSegment(i * each, if (i == lines.lastIndex) duration else (i + 1) * each, line) }
            return AiResult.Ok(Transcript(lang, segments), Usage(model = MODEL, latencyMs = delayMs))
        }
        val step = segmentMs.coerceAtLeast(1)
        val pool = this.lines.ifEmpty { FakeFixtures.pool(lang) }
        val offset = if (this.lines.isNotEmpty()) 0 else {
            ((fakeSeed(lang, audio.size.toString(), audio.take(64).joinToString(",")) ushr 1) % pool.size).toInt()
        }
        val segments = (0 until ((duration + step - 1) / step).toInt()).map { i ->
            TranscriptSegment(
                startMs = i * step,
                endMs = minOf(duration, (i + 1) * step),
                text = pool[(offset + i) % pool.size],
            )
        }
        return AiResult.Ok(Transcript(lang, segments), Usage(model = MODEL, latencyMs = delayMs))
    }

    /** Offline scene mode (5B-1): one fixture line per [segmentMs] inside each scene, in the scene's own time. */
    override suspend fun transcribeScenes(audio: ByteArray, mime: String, scenes: List<SceneSpan>, lang: String?): AiResult<List<List<TranscriptSegment>>> {
        calls++
        if (delayMs > 0) delay(delayMs)
        if (audio.isEmpty()) return AiResult.Failed("empty_audio", "Audio is empty")
        val pool = this.lines.ifEmpty { FakeFixtures.pool(lang ?: "my") }
        val step = segmentMs.coerceAtLeast(1)
        var n = 0
        val perScene = scenes.map { s ->
            generateSequence(s.startMs) { it + step }.takeWhile { it < s.endMs }
                .map { start -> TranscriptSegment(start, minOf(s.endMs, start + step), pool[n++ % pool.size]) }.toList()
        }
        return AiResult.Ok(perScene, Usage(model = MODEL, latencyMs = delayMs))
    }

    /** Offline read-back (P11-3): every clip once, its text from [readBack] or a fixture line. */
    override suspend fun readClips(clips: List<ReadClip>, lang: String, note: String?): AiResult<JsonElement> {
        calls++
        if (delayMs > 0) delay(delayMs)
        if (clips.isEmpty() || clips.any { it.audio.isEmpty() }) return AiResult.Failed("empty_audio", "Audio is empty")
        val pool = this.lines.ifEmpty { FakeFixtures.pool(lang) }
        val answer = buildJsonObject {
            putJsonArray("clips") {
                clips.forEach { c -> addJsonObject { put("n", c.n); put("text", readBack(c) ?: pool[(c.n - 1).mod(pool.size)]) } }
            }
        }
        return AiResult.Ok(answer, Usage(model = MODEL, latencyMs = delayMs))
    }

    /** Offline speaker pass (P12-0): [speakers]'s answer, else [fakeSpeakers]. */
    override suspend fun speakerLines(request: SpeakerRequest): AiResult<JsonElement> {
        calls++
        if (delayMs > 0) delay(delayMs)
        if (request.lines.isEmpty() || request.lines.any { it.audio.isEmpty() }) return AiResult.Failed("empty_audio", "Audio is empty")
        return AiResult.Ok(speakers(request) ?: fakeSpeakers(request), Usage(model = MODEL, latencyMs = delayMs))
    }

    companion object {
        const val MODEL = "fake-transcribe"

        /** Two speakers taking turns, line by line: the known ones (else S1 male, S2 female); each line's gender is its speaker's. */
        fun fakeSpeakers(request: SpeakerRequest): JsonElement {
            val ids = request.known.map { it.id }.ifEmpty { listOf("S1", "S2") }
            val genders = request.known.associate { it.id to it.gender.name }.ifEmpty { mapOf("S1" to "MALE", "S2" to "FEMALE") }
            return buildJsonObject {
                putJsonArray("speakers") {
                    if (request.known.isEmpty()) {
                        addJsonObject { put("id", "S1"); put("gender", "MALE"); put("age", "ADULT"); put("voice", "fake low voice") }
                        addJsonObject { put("id", "S2"); put("gender", "FEMALE"); put("age", "ADULT"); put("voice", "fake high voice") }
                    }
                }
                putJsonArray("lines") {
                    request.lines.forEach { l -> val id = ids[(l.n - 1).mod(ids.size)]; addJsonObject { put("n", l.n); put("heard", "line ${l.n}"); put("gender", genders.getValue(id)); put("speaker", id) } }
                }
            }
        }
    }
}
