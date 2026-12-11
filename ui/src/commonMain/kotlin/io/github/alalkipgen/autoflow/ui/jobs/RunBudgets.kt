package io.github.alalkipgen.autoflow.ui.jobs

import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.BudgetCheck
import io.github.alalkipgen.autoflow.core.recap.BudgetVerdict
import io.github.alalkipgen.autoflow.core.recap.RunBudget
import io.github.alalkipgen.autoflow.core.recap.withBudget
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.quality.grouped

/** [estimate]'s high end passes this budget's cap ([BudgetVerdict.OVER]): the run is refused at Start, as a dub is. */
fun RunBudget.refuses(estimate: CostEstimate?): Boolean =
    estimate != null && BudgetCheck.start(estimate.highTokens, this) == BudgetVerdict.OVER

/** The refusal of [estimate] at this budget's cap, as a notice (a model's Start says it when the card was not seen). */
fun RunBudget.overNotice(estimate: CostEstimate): UiNotice =
    UiNotice(UiText.RUN_BUDGET_OVER, "hi" to grouped(estimate.highTokens), "limit" to grouped(limitTokens ?: 0))

/**
 * A voice job with the run's budget [limitTokens]: [spoken] = what its Gemini lines say (Edge lines send nothing to
 * Gemini), one item's high end = its longest line's. No Gemini line, no cap.
 */
fun AiJob.withSpeechBudget(limitTokens: Long?, spoken: List<String>, rates: CostRates): AiJob =
    if (limitTokens == null || spoken.isEmpty()) this
    else withBudget(limitTokens, CostEstimate.speech(spoken, rates).highTokens, spoken.maxOf { CostEstimate.speech(listOf(it), rates).highTokens })
