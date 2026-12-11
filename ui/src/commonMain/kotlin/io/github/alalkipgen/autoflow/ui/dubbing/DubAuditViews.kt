package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ai.dubbing.AuditIssue
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.quality.grouped
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/** ✨ Check lines (AppShell provides it; no flag); null hides the button. */
val LocalDubAudit = staticCompositionLocalOf<DubAuditModel?> { null }

private fun issueText(i: AuditIssue) = when (i) {
    AuditIssue.MEANING -> UiText.AUDIT_MEANING
    AuditIssue.PRONOUN -> UiText.AUDIT_PRONOUN
    AuditIssue.LATIN -> UiText.AUDIT_LATIN
    AuditIssue.LENGTH -> UiText.AUDIT_LENGTH
}

/**
 * ✨ Check lines on the Dub script: the button asks first (lines to send, lines checked before, token range,
 * what it flags); while it runs, "Checking lines… n / m"; then the results dialog — each flagged line with what is
 * wrong, before → after and Apply ([apply] returns false when the line changed since). "Results (n)" opens the saved
 * results of the script as it is now.
 */
@Composable
internal fun DubAuditButton(audit: DubAuditModel, open: OpenProject, doc: SubtitleDoc, rows: List<DubScriptRow>, speakers: Boolean,
    apply: (DubAuditRow) -> Boolean) {
    if (!audit.available) return
    val run by audit.run.collectAsState()
    val mine = run?.takeIf { it.dir == open.dir }
    var asking by remember(open.dir) { mutableStateOf(false) }
    var manual by remember(open.dir) { mutableStateOf(false) }
    var showing by remember(open.dir) { mutableStateOf(false) }
    val title = My.breakSyllables(tr(UiText.AUDIT_CHECK))
    val saved = remember(doc, rows, speakers, mine?.busy) { if (mine?.busy == true) null else audit.saved(open, doc, rows, speakers) }
    if (mine?.busy == true) AfText(My.breakSyllables(tr(UiText.AUDIT_RUNNING, "done" to mine.done, "total" to mine.total)),
        Modifier.testTag("dub-audit-running"), color = AutoFlowColors.Cyan)
    else {
        GlassButton(title, { audit.dismiss(); asking = true }, Modifier.testTag("dub-audit"), enabled = run?.busy != true && rows.isNotEmpty(), small = true)
        val flagged = saved?.rows?.size ?: 0
        if (flagged > 0) GlassButton(My.breakSyllables(tr(UiText.AUDIT_RESULTS, "n" to flagged)), { audit.show(saved); showing = true },
            Modifier.testTag("dub-audit-results"), enabled = run?.busy != true, small = true)
    }
    if (asking) {
        val plan = remember(doc, rows, speakers) { audit.plan(open, doc, rows, speakers) }
        GlassDialog({ asking = false }, AfIcons.Fill.MagicWand, AutoFlowColors.Cyan, title, Modifier.testTag("dub-audit-dialog"), footer = {
            GlassDialogButtons(GlassDialogAction(tr(UiText.CANCEL), { asking = false }, tag = "dub-audit-cancel"),
                GlassDialogAction(tr(UiText.SEND), { audit.start(open, doc, rows, speakers, manual); asking = false; showing = true }, ButtonKind.Primary,
                    enabled = manual || !io.github.alalkipgen.autoflow.ui.jobs.overBudget(plan.estimate), tag = "dub-audit-go"))
        }) {
            GlassFact(AfIcons.Regular.ListNumbers, tr(UiText.AUDIT_SEND, "n" to plan.todo), textModifier = Modifier.testTag("dub-audit-lines"))
            if (plan.lines > plan.todo) GlassFact(AfIcons.Regular.CheckCircle, tr(UiText.AUDIT_KNOWN, "n" to plan.lines - plan.todo),
                textModifier = Modifier.testTag("dub-audit-known"))
            GlassFact(AfIcons.Regular.Coins, tr(UiText.COST_RANGE, "lo" to grouped(plan.estimate.lowTokens), "hi" to grouped(plan.estimate.highTokens),
                "n" to plan.estimate.requests), textModifier = Modifier.testTag("dub-audit-cost"))
            if (!manual && io.github.alalkipgen.autoflow.ui.jobs.overBudget(plan.estimate)) io.github.alalkipgen.autoflow.ui.jobs.RunBudgetOver(plan.estimate, "dub-audit-cost-over")
            GlassFact(AfIcons.Regular.Info, tr(UiText.AUDIT_INFO), caption = true, colour = AutoFlowColors.Muted)
            io.github.alalkipgen.autoflow.ui.manual.ManualRunSwitch(manual, { manual = it }, "dub-audit-manual")
        }
    }
    if (!showing || mine == null || mine.busy) return
    val language = LocalUiLanguage.current
    GlassDialog({ showing = false; audit.dismiss() }, AfIcons.Fill.MagicWand, AutoFlowColors.Cyan, title, Modifier.testTag("dub-audit-result"), footer = {
        GlassDialogButtons(GlassDialogAction(tr(UiText.CLOSE), { showing = false; audit.dismiss() }, tag = "dub-audit-close"))
    }) {
        mine.rows.forEach { row ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AfText(My.breakSyllables(tr(UiText.LINT_FIX_LINE, "n" to row.n) + " · " + row.issues.joinToString(" · ") { issueText(it).text(language) }),
                    Modifier.testTag("dub-audit-${row.id}-issues"), bold = true, type = AfType.Caption)
                AfText(My.breakSyllables(row.old), muted = true, decoration = TextDecoration.LineThrough)
                AfText(My.breakSyllables(row.new), Modifier.testTag("dub-audit-${row.id}-new"))
                when {
                    row.applied -> GlassFact(AfIcons.Fill.CheckCircle, tr(UiText.LINT_FIX_APPLIED), iconColour = AutoFlowColors.Green,
                        textModifier = Modifier.testTag("dub-audit-${row.id}-applied"))
                    row.stale -> GlassFact(AfIcons.Fill.Warn, tr(UiText.LINT_FIX_CHANGED), iconColour = AutoFlowColors.Amber,
                        textModifier = Modifier.testTag("dub-audit-${row.id}-stale"))
                    else -> GlassButton(My.breakSyllables(tr(UiText.APPLY)), { audit.applied(row.id, apply(row)) }, Modifier.testTag("dub-audit-${row.id}-apply"),
                        kind = ButtonKind.Primary, icon = AfIcons.Regular.Check, small = true)
                }
            }
        }
        if (mine.unresolved > 0) GlassFact(AfIcons.Fill.Warn, tr(UiText.AUDIT_NOT_CHECKED, "n" to mine.unresolved, "e" to (mine.error ?: "")),
            iconColour = AutoFlowColors.Amber, textModifier = Modifier.testTag("dub-audit-unresolved"))
        else if (mine.rows.isEmpty()) GlassFact(AfIcons.Fill.CheckCircle, tr(UiText.AUDIT_NONE, "n" to mine.checked), iconColour = AutoFlowColors.Green,
            textModifier = Modifier.testTag("dub-audit-none"))
    }
}
