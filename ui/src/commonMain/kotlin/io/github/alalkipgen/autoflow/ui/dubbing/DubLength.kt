package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.ai.usage.PriceRate
import io.github.alalkipgen.autoflow.ai.usage.DubLengthEstimate
import io.github.alalkipgen.autoflow.core.recap.BudgetVerdict
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlin.math.ceil

/**
 * The length card (docs/specs/dubbing.md, Rules): a dub past `dubbing.maxSourceMs` shows what the whole dub needs
 * before anything starts — the lines, tokens and a US dollar hint, the time of each stage with Edge voices ([edge]) and
 * with Gemini voices ([gemini]), the disk it needs against the free space, and on a phone Android's background limit —
 * and goes on only with Continue. [copied]: the video is already in the project (its length could only be read after
 * the copy), so its bytes are not needed again and Cancel deletes it. [quick]: a Quick Dub, which runs every step itself.
 */
data class DubLengthAsk(
    val durationMs: Long,
    val edge: DubLengthEstimate.Result,
    val gemini: DubLengthEstimate.Result,
    val sourceBytes: Long,
    val phone: Boolean,
    val quick: Boolean,
    val budget: RunBudget,
    val copied: Boolean = false,
) {
    /** The disk the dub still needs: the work files and the output, and the copy unless it is made already. */
    val needBytes: Long get() = edge.diskBytes - if (copied) sourceBytes.coerceAtLeast(0) else 0
    val freeBytes: Long? get() = edge.freeBytes

    /** False only when the free space is known and smaller than [needBytes] — the one hard stop. */
    val enoughDisk: Boolean get() = freeBytes?.let { it >= needBytes } ?: true

    /** The run budget's verdict on the whole dub with Edge voices (the least it costs). */
    val verdict: BudgetVerdict get() = edge.budget(budget)

    /** Continue is offered: the disk is enough and the dub is within the budget a run. */
    val canContinue: Boolean get() = enoughDisk && verdict != BudgetVerdict.OVER

    /** The refusal when the disk is not enough, with both sizes in GB. */
    fun diskNotice(): UiNotice = UiNotice(UiText.DUB_DISK_LOW, "need" to gb(needBytes), "free" to gb(freeBytes ?: 0))

    companion object {
        /** The card for a video of [durationMs] and [sourceBytes] with [freeBytes] free where the project is (null = unknown). */
        fun of(durationMs: Long, sourceBytes: Long, freeBytes: Long?, phone: Boolean, quick: Boolean, budget: RunBudget,
            rates: CostRates = CostRates(), removeVoices: Boolean = false, copied: Boolean = false, lines: Int? = null,
            voiceRate: PriceRate? = null): DubLengthAsk {
            val input = DubLengthEstimate.Input(durationMs, lines, voice = DubLengthEstimate.Voice.EDGE, removeVoices = removeVoices, phone = phone,
                sourceBytes = sourceBytes.coerceAtLeast(0), freeBytes = freeBytes)
            return DubLengthAsk(durationMs, DubLengthEstimate.of(input, rates, voiceRate),
                DubLengthEstimate.of(input.copy(voice = DubLengthEstimate.Voice.GEMINI), rates, voiceRate), sourceBytes, phone, quick, budget, copied)
        }

        /** Bytes in GB with one decimal, at least 0.1 (the card never says 0 GB for a need). */
        fun gb(bytes: Long): String {
            val tenths = ceil(bytes.coerceAtLeast(0) / 100_000_000.0).toLong().coerceAtLeast(1)
            return "${tenths / 10}.${tenths % 10}"
        }

        /** A time range of seconds as whole minutes, hours or days — the unit of its upper end. */
        fun span(s: DubLengthEstimate.Span): Pair<UiText, String> {
            val hi = s.high.coerceAtLeast(0)
            return when {
                hi < 90 * 60 -> UiText.MINUTES to "${up(s.low, 60)}–${up(hi, 60).coerceAtLeast(1)}"
                hi < 48 * 3_600 -> UiText.DUB_HOURS to "${up(s.low, 3_600)}–${up(hi, 3_600)}"
                else -> UiText.DUB_DAYS to "${up(s.low, 86_400)}–${up(hi, 86_400)}"
            }
        }

        private fun up(seconds: Long, unit: Long): Long = (seconds.coerceAtLeast(0) + unit - 1) / unit
    }
}
