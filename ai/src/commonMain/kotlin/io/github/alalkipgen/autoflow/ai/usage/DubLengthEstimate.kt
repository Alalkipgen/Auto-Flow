package io.github.alalkipgen.autoflow.ai.usage

import io.github.alalkipgen.autoflow.core.recap.BudgetCheck
import io.github.alalkipgen.autoflow.core.recap.BudgetVerdict
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * What dubbing a whole video asks for, shown before a dub past the length limit starts (docs/specs/dubbing.md
 * "Length"). Pure and linear in the length, from the 10-minute cost bench (docs/perf/cost-bench.md, run 47229329481 and
 * 47225233356): before Transcribe the lines come from the length (57–81 a 10 minutes), after it from the real count.
 * Times are paced by each provider's requests a minute (Gemini voices 3 a minute), not by `secondsPerRequest`. Tokens and
 * US dollars are hints, never a price: each stage is priced on its own (Transcribe, Translate and Read back at the bench's
 * rate a token, Gemini voices at their model's `prices` rate — the text in, the audio out — which is far dearer a token).
 */
object DubLengthEstimate {
    enum class Voice { GEMINI, EDGE }

    /** [lines] = the real line count once transcribed (null = from the length); [freeBytes] null = unknown. */
    data class Input(
        val durationMs: Long,
        val lines: Int? = null,
        val voice: Voice = Voice.EDGE,
        val readBack: Boolean = false,
        val removeVoices: Boolean = false,
        val burned: Boolean = false,
        val phone: Boolean = false,
        val sourceBytes: Long = 0,
        val freeBytes: Long? = null,
        val ttsRpm: Int = GEMINI_TTS_RPM,
    )

    /** From [low] to [high]. */
    data class Span(val low: Long, val high: Long)

    /** US dollars from [low] to [high]. */
    data class Dollars(val low: Double, val high: Double) {
        operator fun plus(o: Dollars) = Dollars(low + o.low, high + o.high)
    }

    /** US dollars of each stage (0 for a stage the dub does not run). */
    data class Usd(val transcribe: Dollars, val translate: Dollars, val voice: Dollars, val readBack: Dollars) {
        val total: Dollars get() = transcribe + translate + voice + readBack
    }

    /** Seconds of each stage; [voice] = Gemini paced by its rpm, or Edge's measured time a line. */
    data class Times(val transcribe: Span, val translate: Span, val voice: Span, val readBack: Span) {
        val total: Span get() = Span(transcribe.low + translate.low + voice.low + readBack.low, transcribe.high + translate.high + voice.high + readBack.high)
    }

    /**
     * [cost] = every AI request of the dub (Transcribe, Translate, Gemini voices, Read back); [usd] = each stage's paid-tier
     * US dollars, [usdLow]…[usdHigh] their sum; [diskBytes] = the copy, the work files and the output, against [freeBytes];
     * [appOpens] = how often a phone run will probably need the app opened (Android's 6 hours a day in the background).
     */
    data class Result(val lines: Span, val cost: CostEstimate, val usd: Usd, val times: Times,
        val diskBytes: Long, val freeBytes: Long?, val appOpens: Int, val suggestEdge: Boolean) {
        val usdLow: Double get() = usd.total.low
        val usdHigh: Double get() = usd.total.high
        val enoughDisk: Boolean? get() = freeBytes?.let { it >= diskBytes }

        /** The run budget's verdict on the whole dub (Settings → AI: the confirm line and the cap). */
        fun budget(budget: RunBudget): BudgetVerdict = BudgetCheck.start(cost.highTokens, budget)
    }

    /** [voiceRate] = the Gemini voice model's rate (`ModelConfig.voiceRate`); null = the bench's rate a token for the voices too. */
    fun of(input: Input, rates: CostRates = CostRates(), voiceRate: PriceRate? = null): Result {
        val ms = input.durationMs.coerceAtLeast(0)
        val tens = ms / TEN_MINUTES_MS.toDouble()
        val lines = input.lines?.coerceAtLeast(0)?.toLong()?.let { Span(it, it) }
            ?: Span(ceil(tens * LINES_LOW).toLong(), ceil(tens * LINES_HIGH).toLong())
        val gemini = input.voice == Voice.GEMINI
        val voiceIn = voiceInputPerLine(rates)
        val voiceOut = voiceOutputPerLine(rates)
        fun tokens(n: Long): Double = tens * TRANSCRIBE_TOKENS + n * TRANSLATE_TOKENS_PER_LINE +
            (if (gemini) n * (voiceIn + voiceOut) else 0.0) + (if (input.readBack) n * READ_BACK_TOKENS_PER_LINE else 0.0)
        fun requests(n: Long): Long = ceil(tens).toLong() + ceil(n / TRANSLATE_LINES_PER_REQUEST.toDouble()).toLong() +
            (if (gemini) n else 0L) + (if (input.readBack) ceil(n / READ_BACK_CLIPS_PER_REQUEST.toDouble()).toLong() else 0L)
        val low = (tokens(lines.low) * rates.low).roundToLong()
        val high = (tokens(lines.high) * rates.high).roundToLong()
        val rpm = input.ttsRpm.coerceAtLeast(1)
        // Per line, not per whole request, so the times grow in step with the length.
        fun per(n: Long, perRequest: Int, seconds: Long) = (n * seconds / perRequest.toDouble()).roundToLong()
        val times = Times(
            transcribe = Span((tens * TRANSCRIBE_SECONDS_LOW).roundToLong(), (tens * TRANSCRIBE_SECONDS_HIGH).roundToLong()),
            translate = Span(per(lines.low, TRANSLATE_LINES_PER_REQUEST, TRANSLATE_SECONDS_LOW), per(lines.high, TRANSLATE_LINES_PER_REQUEST, TRANSLATE_SECONDS_HIGH)),
            voice = if (gemini) Span(per(lines.low, rpm, 60), per(lines.high, rpm, 60))
                else Span(lines.low * EDGE_MS_PER_LINE / 1000, lines.high * EDGE_MS_PER_LINE / 1000),
            readBack = if (!input.readBack) Span(0, 0) else Span(per(lines.low, READ_BACK_CLIPS_PER_REQUEST, READ_BACK_SECONDS_LOW),
                per(lines.high, READ_BACK_CLIPS_PER_REQUEST, READ_BACK_SECONDS_HIGH)),
        )
        val cost = CostEstimate(low, high, requests(lines.high).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), 0, times.total.high)
        val hours = ms / 3_600_000.0
        val source = input.sourceBytes.coerceAtLeast(0)
        val disk = source * (if (input.burned) 3 else 2) + (hours * (VOICE_BYTES_PER_HOUR + DUB_AUDIO_BYTES_PER_HOUR)).roundToLong() +
            (if (input.removeVoices) REMOVAL_SCRATCH_BYTES + (hours * REMOVAL_BYTES_PER_HOUR).roundToLong() else 0L) + DISK_MARGIN_BYTES
        val opens = if (!input.phone) 0 else (ceil(times.total.high / BACKGROUND_SECONDS.toDouble()).toInt() - 1).coerceAtLeast(0)
        fun dollars(perUnit: (Long) -> Double) = Dollars(perUnit(lines.low) * rates.low, perUnit(lines.high) * rates.high)
        val usd = Usd(
            transcribe = dollars { tens * TRANSCRIBE_TOKENS * USD_PER_TOKEN },
            translate = dollars { n -> n * TRANSLATE_TOKENS_PER_LINE * USD_PER_TOKEN },
            voice = if (!gemini) Dollars(0.0, 0.0) else dollars { n ->
                voiceRate?.usd(n * voiceIn, n * voiceOut) ?: (n * (voiceIn + voiceOut) * USD_PER_TOKEN)
            },
            readBack = if (!input.readBack) Dollars(0.0, 0.0) else dollars { n -> n * READ_BACK_TOKENS_PER_LINE * USD_PER_TOKEN },
        )
        return Result(lines, cost, usd, times, disk, input.freeBytes, opens, gemini && times.voice.high > LONG_VOICE_SECONDS)
    }

    /** After Transcribe: a second card only when the real lines make the dub more than 25 % dearer than the first card said. */
    fun asksAgain(first: Result, now: Result): Boolean = now.cost.highTokens * 4 > first.cost.highTokens * 5

    /** A Gemini voice line (as [CostEstimate.speech]): what goes in — its text and the request's prompt … */
    private fun voiceInputPerLine(rates: CostRates): Double = SPOKEN_CHARS_PER_LINE * rates.textTokensPerChar + rates.promptTokensPerRequest

    /** … and what comes out: about 4 s of speech as audio tokens. */
    private fun voiceOutputPerLine(rates: CostRates): Double =
        SPOKEN_CHARS_PER_LINE / rates.speechCharsPerSecond.coerceAtLeast(0.1) * rates.audioTokensPerSecond

    private const val TEN_MINUTES_MS = 600_000L
    const val LINES_LOW = 57
    const val LINES_HIGH = 81
    const val GEMINI_TTS_RPM = 3
    private const val TRANSCRIBE_TOKENS = 17_909.0
    private const val TRANSCRIBE_SECONDS_LOW = 240.0
    private const val TRANSCRIBE_SECONDS_HIGH = 360.0
    private const val TRANSLATE_TOKENS_PER_LINE = 66.0
    private const val TRANSLATE_LINES_PER_REQUEST = 30
    private const val TRANSLATE_SECONDS_LOW = 10L
    private const val TRANSLATE_SECONDS_HIGH = 30L
    private const val READ_BACK_TOKENS_PER_LINE = 119.0
    private const val READ_BACK_CLIPS_PER_REQUEST = 10
    private const val READ_BACK_SECONDS_LOW = 20L
    private const val READ_BACK_SECONDS_HIGH = 30L
    private const val SPOKEN_CHARS_PER_LINE = 40.0
    private const val EDGE_MS_PER_LINE = 2_400L
    /** Paid tier, the bench's Dubbing flow with Edge voices (free), so its tokens are all text-model tokens: $0.0219 for 28,385. */
    const val USD_PER_TOKEN = 0.0219 / 28_385.0
    /** Voice windows (48 kHz stereo 16-bit) and the mixed dub sound (AAC). */
    const val VOICE_BYTES_PER_HOUR = 691_200_000L
    const val DUB_AUDIO_BYTES_PER_HOUR = 90_000_000L
    /** Remove original voices: one window's scratch, and its music and voice pairs (FLAC, then AAC). */
    const val REMOVAL_SCRATCH_BYTES = 850_000_000L
    const val REMOVAL_BYTES_PER_HOUR = 900_000_000L
    const val DISK_MARGIN_BYTES = 500_000_000L
    /** Android 15 gives an app's foreground work 6 hours a day in the background. */
    private const val BACKGROUND_SECONDS = 6 * 3_600L
    /** Gemini voices past this many seconds: the card suggests Edge. */
    private const val LONG_VOICE_SECONDS = 3_600L
}
