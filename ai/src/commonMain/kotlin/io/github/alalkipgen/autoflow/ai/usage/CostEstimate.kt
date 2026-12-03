package io.github.alalkipgen.autoflow.ai.usage

import io.github.alalkipgen.autoflow.ai.readback.ReadBackReader
import io.github.alalkipgen.autoflow.core.watch.BeatWindow
import kotlin.math.ceil
import kotlin.math.roundToLong
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * `cost` in `config/models.json` (next-level §6.10): hints for the range shown before a run, never a price. Audio
 * input is [audioTokensPerSecond] (Gemini counts 32 per second); [outputTokensPerSecond] and
 * [promptTokensPerRequest] are written hypotheses until `docs/perf/` holds measured runs. The range is
 * [low] … [high] × the estimate.
 */
@Serializable
@SerialName("CostRates")
data class CostRates(
    val audioTokensPerSecond: Int = 32,
    val outputTokensPerSecond: Int = 12,
    val promptTokensPerRequest: Int = 300,
    val secondsPerRequest: Int = 20,
    /** Tokens per character of Burmese text sent or returned (P11-6c; a written hypothesis like the others). */
    val textTokensPerChar: Double = 1.0,
    /** Read burned-in subtitles: tokens per second of video and the share of its sheets sent after the C-1 dedupe (measured, D-195). */
    val ocrTokensPerSecond: Int = 107,
    val ocrSheetsSent: Double = 0.37,
    /**
     * Watch (F5 U-3, D-202): tokens and paid-tier US dollars per 10 min of video at 0.5 fps (`watch.slowFps`, the
     * default) and at 1 fps (`watch.fps`), measured by the C-7 live run 46986184713 (repairs included).
     */
    val watchSlowTokensPer10Min: Int = 48_247,
    val watchTokensPer10Min: Int = 66_904,
    val watchSlowUsdPer10Min: Double = 0.0272,
    val watchUsdPer10Min: Double = 0.0319,
    val low: Double = 0.8,
    val high: Double = 1.3,
)

/** A run's cost as a range (§6.10): tokens [lowTokens]–[highTokens], [requests] requests, [uploadBytes] sent, about [seconds]. */
data class CostEstimate(val lowTokens: Long, val highTokens: Long, val requests: Int, val uploadBytes: Long, val seconds: Long) {
    companion object {
        /**
         * Read-back of clips given as (duration ms, bytes): the audio tokens, the expected transcript and each request's
         * prompt, in batches as [ReadBackReader.batches] makes them (counted by [clipsPerRequest]; repairs not included).
         */
        fun readBack(clips: List<Pair<Long, Long>>, clipsPerRequest: Int, rates: CostRates = CostRates()): CostEstimate {
            if (clips.isEmpty()) return CostEstimate(0, 0, 0, 0, 0)
            val requests = ceil(clips.size / clipsPerRequest.coerceAtLeast(1).toDouble()).toInt()
            val audioSeconds = clips.sumOf { it.first.coerceAtLeast(0) } / 1000.0
            val tokens = audioSeconds * (rates.audioTokensPerSecond + rates.outputTokensPerSecond) + requests * rates.promptTokensPerRequest
            return CostEstimate(
                lowTokens = (tokens * rates.low).roundToLong(),
                highTokens = (tokens * rates.high).roundToLong(),
                requests = requests,
                uploadBytes = clips.sumOf { it.second.coerceAtLeast(0) },
                seconds = requests.toLong() * rates.secondsPerRequest,
            )
        }

        /**
         * The speaker pass (P12-2, next-level §8): one request per part, given as (sound ms sent — the lines' clips and the
         * voice samples —, lines). Per request the prompt and the rules (~[SPEAKER_RULES_TOKENS]); per line the words
         * heard, the gender and the speaker (~[SPEAKER_LINE_TOKENS], thinking included). Calibrated on the P12-0 bench
         * (`docs/perf/speaker-bench.md`: 6 requests, 48 lines ≈ 14 000 tokens); repairs not included.
         */
        fun speakerPass(parts: List<Pair<Long, Int>>, uploadBytes: Long = 0, rates: CostRates = CostRates()): CostEstimate {
            if (parts.isEmpty()) return CostEstimate(0, 0, 0, 0, 0)
            val audioSeconds = parts.sumOf { it.first.coerceAtLeast(0) } / 1000.0
            val lines = parts.sumOf { it.second.coerceAtLeast(0) }
            val tokens = audioSeconds * rates.audioTokensPerSecond + lines * SPEAKER_LINE_TOKENS +
                parts.size * (rates.promptTokensPerRequest + SPEAKER_RULES_TOKENS)
            return CostEstimate((tokens * rates.low).roundToLong(), (tokens * rates.high).roundToLong(), parts.size, uploadBytes,
                parts.size.toLong() * rates.secondsPerRequest)
        }

        /**
         * Watch Mode's beat ledger (P13-0, §6.10): per window its frames at [fps] × [frameTokens] (config
         * `watch.tokensPerFrame` for the media resolution), its sound × `audioTokensPerSecond`, the beats written back
         * (`outputTokensPerSecond`) and the prompt (~[WATCH_RULES_TOKENS] with the earlier beats); [uploadBytes] = the
         * proxy's size (one upload for the whole run). Repairs not included; calibrated by the watch bench
         * (`docs/perf/watch-bench.md`).
         */
        fun watch(windows: List<BeatWindow>, fps: Double, frameTokens: Int, uploadBytes: Long, rates: CostRates = CostRates()): CostEstimate {
            if (windows.isEmpty()) return CostEstimate(0, 0, 0, uploadBytes.coerceAtLeast(0), 0)
            val seconds = windows.sumOf { (it.endMs - it.startMs).coerceAtLeast(0) } / 1000.0
            val tokens = seconds * (fps * frameTokens + rates.audioTokensPerSecond + rates.outputTokensPerSecond) +
                windows.size * (rates.promptTokensPerRequest + WATCH_RULES_TOKENS)
            return CostEstimate((tokens * rates.low).roundToLong(), (tokens * rates.high).roundToLong(), windows.size,
                uploadBytes.coerceAtLeast(0), windows.size.toLong() * rates.secondsPerRequest)
        }

        const val WATCH_RULES_TOKENS = 500

        /**
         * Watch from a measured run (F5 U-3, D-202): [tokensPer10Min] scaled to [durationMs], × `low` … `high`, one
         * request per window of [windows]; [uploadBytes] = the proxy's size.
         */
        fun watchMeasured(durationMs: Long, windows: Int, tokensPer10Min: Int, uploadBytes: Long, rates: CostRates = CostRates()): CostEstimate {
            if (durationMs <= 0 || windows <= 0) return CostEstimate(0, 0, 0, uploadBytes.coerceAtLeast(0), 0)
            val tokens = tokensPer10Min.coerceAtLeast(0) * durationMs / TEN_MINUTES_MS.toDouble()
            return CostEstimate((tokens * rates.low).roundToLong(), (tokens * rates.high).roundToLong(), windows,
                uploadBytes.coerceAtLeast(0), windows.toLong() * rates.secondsPerRequest)
        }

        /** About what [durationMs] costs at [usdPer10Min] (paid tier, D-202), in US dollars; never a price. */
        fun usd(durationMs: Long, usdPer10Min: Double): Double = usdPer10Min.coerceAtLeast(0.0) * durationMs.coerceAtLeast(0) / TEN_MINUTES_MS

        private const val TEN_MINUTES_MS = 600_000L

        /**
         * Transcribe (C-8, the source card): [audioMs] of sound in [requests] requests — the audio tokens, the expected
         * transcript and each request's prompt, like [readBack]; repairs not included.
         */
        fun transcribe(audioMs: Long, requests: Int, uploadBytes: Long = 0, rates: CostRates = CostRates()): CostEstimate {
            if (audioMs <= 0 || requests <= 0) return CostEstimate(0, 0, 0, 0, 0)
            val tokens = audioMs / 1000.0 * (rates.audioTokensPerSecond + rates.outputTokensPerSecond) + requests * rates.promptTokensPerRequest
            return CostEstimate((tokens * rates.low).roundToLong(), (tokens * rates.high).roundToLong(), requests, uploadBytes.coerceAtLeast(0),
                requests.toLong() * rates.secondsPerRequest)
        }

        /**
         * Read burned-in subtitles (C-8): [videoMs] of video at `ocrTokensPerSecond` and `ocrSheetsSent` of its [sheets]
         * (the C-1 live run: 570 s, 42 of 114 sheets, 60 852 tokens); a video whose subtitles the scan cannot see sends
         * every sheet (not included, like repairs).
         */
        fun ocr(videoMs: Long, sheets: Int, rates: CostRates = CostRates()): CostEstimate {
            if (videoMs <= 0 || sheets <= 0) return CostEstimate(0, 0, 0, 0, 0)
            val tokens = videoMs / 1000.0 * rates.ocrTokensPerSecond
            val requests = ceil(sheets * rates.ocrSheetsSent.coerceIn(0.0, 1.0)).toInt().coerceIn(1, sheets)
            return CostEstimate((tokens * rates.low).roundToLong(), (tokens * rates.high).roundToLong(), requests, 0,
                requests.toLong() * rates.secondsPerRequest)
        }

        const val SPEAKER_LINE_TOKENS = 60
        const val SPEAKER_RULES_TOKENS = 700

        /**
         * A text request (P11-6c ✨ Fix flagged lines): [chars] characters sent and about as many back, plus the
         * prompt, in one request; repairs not included.
         */
        fun text(chars: Int, rates: CostRates = CostRates()): CostEstimate {
            if (chars <= 0) return CostEstimate(0, 0, 0, 0, 0)
            val tokens = 2 * chars * rates.textTokensPerChar + rates.promptTokensPerRequest
            return CostEstimate((tokens * rates.low).roundToLong(), (tokens * rates.high).roundToLong(), 1, 0, rates.secondsPerRequest.toLong())
        }
    }
}
