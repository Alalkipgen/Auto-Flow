package io.github.alalkipgen.autoflow.ui.jobs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.ui.components.GlassFact
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.quality.grouped
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/**
 * The line under a source option — a free one (an `.srt`, a track) says nothing goes to an AI
 * service (green `check-circle`); an AI one ([estimate] not null) shows its ≈ token range and requests (`coins`, muted),
 * so the card reads free first, then what the AI options cost. Tagged [tag].
 */
@Composable
internal fun SourceCost(estimate: CostEstimate?, tag: String, modifier: Modifier = Modifier) {
    if (estimate == null) GlassFact(AfIcons.Fill.CheckCircle, My.breakSyllables(tr(UiText.COST_FREE)), modifier, colour = AutoFlowColors.SuccessText,
        iconColour = AutoFlowColors.Green, caption = true, textModifier = Modifier.testTag(tag))
    else GlassFact(AfIcons.Regular.Coins, My.breakSyllables(tr(UiText.COST_RANGE, "lo" to grouped(estimate.lowTokens),
        "hi" to grouped(estimate.highTokens), "n" to estimate.requests)), modifier, colour = AutoFlowColors.Muted, caption = true,
        textModifier = Modifier.testTag(tag))
}

/** The `cost` rates of `config/models.json` for the estimates the confirm cards make themselves; the built-in ones by default. */
val LocalCostRates = staticCompositionLocalOf { CostRates() }

/**
 * A confirm card's cost line before an AI run: ≈ the token range and the requests (`coins`), tagged [tag]; "…"
 * while [estimate] is not known yet. Never a price and never a live quota (the API sends no rate-limit headers).
 */
@Composable
internal fun RunCost(estimate: CostEstimate?, tag: String, modifier: Modifier = Modifier) =
    GlassFact(AfIcons.Regular.Coins, if (estimate == null) "…" else My.breakSyllables(tr(UiText.COST_RANGE, "lo" to grouped(estimate.lowTokens),
        "hi" to grouped(estimate.highTokens), "n" to estimate.requests)), modifier, textModifier = Modifier.testTag(tag))
