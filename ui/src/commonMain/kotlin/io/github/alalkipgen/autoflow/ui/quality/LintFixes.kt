package io.github.alalkipgen.autoflow.ui.quality

import io.github.alalkipgen.autoflow.ui.jobs.aiDetail
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.lint.LintFixLine
import io.github.alalkipgen.autoflow.ai.lint.LintFixer
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.core.text.LintField
import io.github.alalkipgen.autoflow.core.text.LintFinding
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A line ✨ Fix flagged lines sends: [line] for the AI, its number [n] on screen, and whether the answer goes to the speech text. */
data class LintFixAsk(val line: LintFixLine, val n: Int, val speech: Boolean = false)

/** One suggestion: line [id] (#[n]) said [old], the AI offers [new]; [applied] = Apply went through, [stale] = the line changed since. */
data class LintFixRow(val id: String, val n: Int, val old: String, val new: String, val speech: Boolean, val applied: Boolean = false, val stale: Boolean = false)

/** The run of one screen and project ([key]): [busy] while asking, then the suggestions and how many lines came back unusable. */
data class LintFixRun(val key: String, val busy: Boolean = true, val rows: List<LintFixRow> = emptyList(), val unresolved: Int = 0, val error: String? = null)

/**
 * ✨ Fix flagged lines: asks first with the lines and the token range, then one ID-locked
 * request ([LintFixer]) with the flagged lines only. Answers are suggestions: nothing changes until the user applies a line,
 * and a line whose text changed since the request is not applied. One run at a time for the whole app.
 */
class LintFixes(private val fixer: LintFixer?, private val scope: CoroutineScope, private val rates: CostRates = CostRates()) {
    private val _run = MutableStateFlow<LintFixRun?>(null)
    val run: StateFlow<LintFixRun?> = _run.asStateFlow()
    val available: Boolean get() = fixer != null

    fun estimate(asks: List<LintFixAsk>): CostEstimate = CostEstimate.text(asks.sumOf { a -> a.line.text.length + a.line.problems.sumOf { it.length } }, rates)

    /** [manual]: Manual AI for this run — the request waits for a pasted answer. */
    fun start(key: String, asks: List<LintFixAsk>, manual: Boolean = false): Job? {
        val f = fixer ?: return null
        if (asks.isEmpty() || _run.value?.busy == true) return null
        _run.value = LintFixRun(key)
        return scope.launch(io.github.alalkipgen.autoflow.ai.manual.ManualRun.of(manual)) {
            try {
                val r = try { f.fix(asks.map { it.line }) } catch (e: CancellationException) { throw e } catch (e: Exception) { AiResult.Failed("error", e.message ?: "") }
                _run.value = when (r) {
                    is AiResult.Ok -> LintFixRun(key, false, asks.mapNotNull { a ->
                        r.value.texts[a.line.id]?.takeIf { it != a.line.text }?.let { LintFixRow(a.line.id, a.n, a.line.text, it, a.speech) }
                    }, r.value.unresolved.size, r.value.unresolved.values.firstOrNull())
                    is AiResult.RateLimited -> LintFixRun(key, false, error = r.message.ifBlank { "rate limited" })
                    is AiResult.Failed -> LintFixRun(key, false, error = r.msg.ifBlank { r.code })
                    is AiResult.Deferred -> LintFixRun(key, false, error = r.instruction)
                }
            } finally {
                // Stopped (Manual AI cancelled, the app closing): Fix can be asked again.
                _run.update { r -> if (r?.busy == true) null else r }
            }
        }
    }

    /** After Apply: [ok] = the text was changed, false = the line had changed since the request (not applied). */
    fun applied(id: String, ok: Boolean) {
        _run.value = _run.value?.let { r -> r.copy(rows = r.rows.map { if (it.id == id) it.copy(applied = ok, stale = !ok) else it }) }
    }

    fun dismiss() { if (_run.value?.busy != true) _run.value = null }

    companion object {
        /**
         * The line to send for [findings], or null when none is for the AI ([LintFixer.problem]). Display findings fix
         * [display]; with only speech findings and a [speech] text, that is fixed instead (captions keep their text).
         */
        fun ask(id: String, n: Int, findings: List<LintFinding>?, display: String, speech: String? = null): LintFixAsk? {
            val ai = findings.orEmpty().mapNotNull { f -> LintFixer.problem(f)?.let { f to it } }
            if (ai.isEmpty()) return null
            val shown = ai.filter { it.first.field == LintField.DISPLAY }
            return if (shown.isNotEmpty() || speech == null) LintFixAsk(LintFixLine(id, display, shown.ifEmpty { ai }.map { it.second }.distinct()), n)
            else LintFixAsk(LintFixLine(id, speech, ai.map { it.second }.distinct()), n, speech = true)
        }
    }
}

/**
 * The ✨ Fix flagged lines button with its approval dialog (lines + token range) and, once answered, the suggestions
 * dialog: each line before → after with Apply ([apply] returns false when the line changed since).
 */
@Composable
internal fun LintFixButton(fixes: LintFixes, key: String, asks: List<LintFixAsk>, enabled: Boolean, tag: String, apply: (LintFixRow) -> Boolean) {
    val run by fixes.run.collectAsState()
    val mine = run?.takeIf { it.key == key }
    var asking by remember(key) { mutableStateOf(false) }
    var manual by remember(key) { mutableStateOf(false) }
    if (!fixes.available || (asks.isEmpty() && mine == null)) return
    val title = My.breakSyllables(tr(UiText.FIX_AI))
    if (mine?.busy == true) AfText(My.breakSyllables(tr(UiText.LINT_FIX_RUNNING)), Modifier.testTag("$tag-running"), color = AutoFlowColors.Cyan)
    else if (asks.isNotEmpty()) GlassButton(title, { fixes.dismiss(); asking = true }, Modifier.testTag(tag), enabled = enabled && run?.busy != true, small = true)
    if (asking) {
        val e = remember(asks) { fixes.estimate(asks) }
        val over = !manual && io.github.alalkipgen.autoflow.ui.jobs.overBudget(e)
        GlassDialog({ asking = false }, AfIcons.Fill.MagicWand, AutoFlowColors.Cyan, title, Modifier.testTag("$tag-dialog"), footer = {
            GlassDialogButtons(GlassDialogAction(tr(UiText.CANCEL), { asking = false }, tag = "$tag-cancel"),
                GlassDialogAction(tr(UiText.SEND), { fixes.start(key, asks, manual); asking = false }, ButtonKind.Primary, enabled = !over, tag = "$tag-go"))
        }) {
        GlassFact(AfIcons.Regular.ListNumbers, tr(UiText.LINT_FIX_LINES, "n" to asks.size), textModifier = Modifier.testTag("$tag-lines"))
        GlassFact(AfIcons.Regular.Coins, tr(UiText.COST_RANGE, "lo" to grouped(e.lowTokens), "hi" to grouped(e.highTokens), "n" to e.requests),
            textModifier = Modifier.testTag("$tag-cost"))
        if (over) io.github.alalkipgen.autoflow.ui.jobs.RunBudgetOver(e, "$tag-cost-over")
        GlassFact(AfIcons.Regular.Info, tr(UiText.LINT_FIX_INFO), caption = true, colour = AutoFlowColors.Muted)
        io.github.alalkipgen.autoflow.ui.manual.ManualRunSwitch(manual, { manual = it }, "$tag-manual")
        }
    }
    if (mine == null || mine.busy) return
    GlassDialog({ fixes.dismiss() }, AfIcons.Fill.MagicWand, AutoFlowColors.Cyan, title, Modifier.testTag("$tag-result"), footer = {
        GlassDialogButtons(GlassDialogAction(tr(UiText.CLOSE), { fixes.dismiss() }, tag = "$tag-close"))
    }) {
        mine.rows.forEach { row ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AfText(My.breakSyllables(tr(UiText.LINT_FIX_LINE, "n" to row.n)), bold = true, type = AfType.Caption)
                AfText(My.breakSyllables(row.old), muted = true, decoration = TextDecoration.LineThrough)
                AfText(My.breakSyllables(row.new), Modifier.testTag("$tag-${row.id}-new"))
                when {
                    row.applied -> GlassFact(AfIcons.Fill.CheckCircle, tr(UiText.LINT_FIX_APPLIED), iconColour = AutoFlowColors.Green,
                        textModifier = Modifier.testTag("$tag-${row.id}-applied"))
                    row.stale -> GlassFact(AfIcons.Fill.Warn, tr(UiText.LINT_FIX_CHANGED), iconColour = AutoFlowColors.Amber,
                        textModifier = Modifier.testTag("$tag-${row.id}-stale"))
                    else -> GlassButton(My.breakSyllables(tr(UiText.APPLY)), { fixes.applied(row.id, apply(row)) }, Modifier.testTag("$tag-${row.id}-apply"),
                        kind = ButtonKind.Primary, icon = AfIcons.Regular.Check, small = true, enabled = enabled)
                }
            }
        }
        if (mine.unresolved > 0) GlassFact(AfIcons.Fill.Warn, tr(UiText.LINT_FIX_NOT_FIXED, "n" to mine.unresolved, "e" to (mine.error ?: "")),
            iconColour = AutoFlowColors.Amber, textModifier = Modifier.testTag("$tag-unresolved"))
        else if (mine.error != null) GlassFact(AfIcons.Fill.Warn, tr(UiText.AI_DETAIL, "detail" to aiDetail(mine.error)), iconColour = AutoFlowColors.Amber,
            textModifier = Modifier.testTag("$tag-error"))
        else if (mine.rows.isEmpty()) GlassFact(AfIcons.Regular.Info, tr(UiText.LINT_FIX_SAME), textModifier = Modifier.testTag("$tag-same"))
    }
}
