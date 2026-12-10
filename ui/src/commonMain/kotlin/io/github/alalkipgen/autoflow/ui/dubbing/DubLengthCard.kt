package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.ai.usage.DubLengthEstimate
import io.github.alalkipgen.autoflow.core.recap.BudgetVerdict
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.jobs.RunCost
import io.github.alalkipgen.autoflow.ui.quality.grouped
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/**
 * The length card as a glass dialog (docs/specs/dubbing.md, Rules): the whole dub's lines, tokens and US dollar hint,
 * the time with Edge voices and with Gemini voices, the disk, the budget line and on a phone Android's background
 * limit (and Quick Dub's note); [note] says why it is shown again after Transcribe. Continue only when the disk and
 * the budget allow it; Back and a tap outside cancel.
 */
@Composable
internal fun DubLengthDialog(ask: DubLengthAsk, onContinue: () -> Unit, onCancel: () -> Unit, note: String? = null) {
    val e = ask.edge
    val g = ask.gemini
    GlassDialog(onCancel, AfIcons.Regular.Clock, AutoFlowColors.Amber,
        My.breakSyllables(tr(UiText.DUB_LENGTH_TITLE, "length" to RecapModel.clock(ask.durationMs))), Modifier.testTag("dub-length"), footer = {
            GlassDialogButtons(GlassDialogAction(My.breakSyllables(tr(UiText.CANCEL)), onCancel, tag = "dub-length-cancel"),
                GlassDialogAction(My.breakSyllables(tr(if (ask.verdict == BudgetVerdict.CONFIRM) UiText.START_ANYWAY else UiText.DUB_LENGTH_CONTINUE)),
                    onContinue, ButtonKind.Primary, enabled = ask.canContinue, tag = "dub-length-continue"))
        }) {
        note?.let { GlassCallout(AfIcons.Regular.Info, My.breakSyllables(it), AutoFlowColors.Cyan, textModifier = Modifier.testTag("dub-length-again")) }
        AfText(My.breakSyllables(tr(UiText.DUB_LENGTH_INTRO)), muted = true)
        GlassFact(AfIcons.Regular.ListNumbers, My.breakSyllables(tr(UiText.DUB_LENGTH_LINES, "lo" to e.lines.low, "hi" to e.lines.high)),
            textModifier = Modifier.testTag("dub-length-lines"))
        RunCost(e.cost, "dub-length-cost")
        GlassFact(AfIcons.Regular.Info, My.breakSyllables(tr(UiText.DUB_LENGTH_USD, "lo" to usd(e.usdLow), "hi" to usd(e.usdHigh))),
            caption = true, textModifier = Modifier.testTag("dub-length-usd"))
        val ai = DubLengthEstimate.Span(e.times.transcribe.low + e.times.translate.low, e.times.transcribe.high + e.times.translate.high)
        GlassFact(AfIcons.Regular.Timer, My.breakSyllables(tr(UiText.DUB_LENGTH_TIME, "ai" to time(ai), "voice" to time(e.times.voice))),
            textModifier = Modifier.testTag("dub-length-time"))
        GlassFact(AfIcons.Regular.Dub, My.breakSyllables(tr(UiText.DUB_LENGTH_GEMINI, "time" to time(g.times.voice),
            "rpm" to DubLengthEstimate.GEMINI_TTS_RPM, "tokens" to grouped(g.cost.highTokens - e.cost.highTokens), "usd" to usd(g.usd.voice.high))),
            textModifier = Modifier.testTag("dub-length-gemini"))
        if (g.suggestEdge) AfText(My.breakSyllables(tr(UiText.DUB_LENGTH_EDGE)), Modifier.testTag("dub-length-edge"), muted = true)
        val free = ask.freeBytes
        GlassFact(AfIcons.Regular.Folder, My.breakSyllables(if (free == null) tr(UiText.DUB_LENGTH_DISK_NEED, "need" to DubLengthAsk.gb(ask.needBytes))
            else tr(UiText.DUB_LENGTH_DISK, "need" to DubLengthAsk.gb(ask.needBytes), "free" to DubLengthAsk.gb(free))),
            textModifier = Modifier.testTag("dub-length-disk"))
        if (!ask.enoughDisk) GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(ask.diskNotice().text(LocalUiLanguage.current)), AutoFlowColors.Amber,
            textModifier = Modifier.testTag("dub-length-disk-low"))
        when (ask.verdict) {
            BudgetVerdict.SEND -> Unit
            BudgetVerdict.CONFIRM -> GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.DUB_LENGTH_BUDGET_CONFIRM,
                "hi" to grouped(e.cost.highTokens), "line" to grouped(ask.budget.confirmTokens))), AutoFlowColors.Amber,
                textModifier = Modifier.testTag("dub-length-budget"))
            BudgetVerdict.OVER -> GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.DUB_LENGTH_BUDGET_OVER,
                "hi" to grouped(e.cost.highTokens), "limit" to grouped(ask.budget.limitTokens ?: 0))), AutoFlowColors.Amber,
                textModifier = Modifier.testTag("dub-length-budget"))
        }
        if (ask.phone) GlassCallout(AfIcons.Regular.Info, My.breakSyllables(tr(UiText.DUB_LENGTH_PHONE, "edge" to e.appOpens, "gemini" to g.appOpens)),
            AutoFlowColors.Cyan, textModifier = Modifier.testTag("dub-length-phone"))
        if (ask.quick && ask.phone) AfText(My.breakSyllables(tr(UiText.DUB_LENGTH_QUICK)), Modifier.testTag("dub-length-quick"), muted = true)
    }
}

@Composable
private fun time(s: DubLengthEstimate.Span): String = DubLengthAsk.span(s).let { (unit, n) -> tr(unit, "n" to n) }

/** Dollars with cents, at least one cent. */
private fun usd(v: Double): String {
    val cents = kotlin.math.ceil(v.coerceAtLeast(0.0) * 100).toLong().coerceAtLeast(1)
    return "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
}
