package io.github.alalkipgen.autoflow.ui.quality

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.core.quality.ReadBackFinding
import io.github.alalkipgen.autoflow.core.quality.ReadBackOp
import io.github.alalkipgen.autoflow.core.quality.ReadBackResult
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/**
 * The take dialog's read-back part: what was heard against the text (✓ or "{p} % different" with the
 * syllable diff — missing struck through, extra underlined), else ✨ Read back, which first shows the approval card with
 * the cost range — or, for a take heard on the device ([ReadBacks.onDevice]), Read back on this device at once, free.
 * One ⓘ line says it is evidence, not proof. Nothing shows while [LocalReadBacks] is null.
 */
@Composable
internal fun ReadBackSection(projectDir: String, clip: ReadBacks.Clip, tag: String) {
    val rb = LocalReadBacks.current ?: return
    if (clip.intended.isBlank()) return
    LaunchedEffect(rb, projectDir, clip.hash) { rb.load(projectDir, listOf(clip.hash)) }
    val heard by rb.heard.collectAsState()
    val run by rb.run.collectAsState()
    val result = remember(heard, projectDir, clip) { rb.result(projectDir, clip) }
    var asking by remember(projectDir, clip.hash) { mutableStateOf(false) }
    val mine = run?.takeIf { it.projectDir == projectDir }
    when {
        result != null -> ReadBackResultView(result, tag)
        mine?.active == true -> RunningLine(mine, tag)
        asking -> Column(Modifier.fillMaxWidth().testTag("$tag-read-back-approval"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val e = readBackEstimate(rb, projectDir, listOf(clip))
            CostLine(e, tag)
            GlassDialogButtons(GlassDialogAction(tr(UiText.CANCEL), { asking = false }, tag = "$tag-read-back-cancel"),
                GlassDialogAction(tr(UiText.READ_BACK), { rb.start(projectDir, listOf(clip)); asking = false }, ButtonKind.Primary,
                    enabled = !io.github.alalkipgen.autoflow.ui.jobs.overBudget(e), tag = "$tag-read-back-go"))
        }
        rb.onDevice(clip) -> GlassButton(My.breakSyllables(tr(UiText.READ_BACK_ON_DEVICE)), { rb.dismiss(); rb.start(projectDir, listOf(clip)) },
            Modifier.testTag("$tag-read-back-device"), icon = AfIcons.Regular.Ear, small = true)
        else -> GlassButton(My.breakSyllables(tr(UiText.READ_BACK)), { rb.dismiss(); asking = true }, Modifier.testTag("$tag-read-back"),
            icon = AfIcons.Regular.Ear, small = true)
    }
    if (result == null && mine?.active == false && mine.unread > 0) FailedLine(mine, tag)
    InfoLine(tag)
}

/**
 * "✨ Read back all" on a Voice step: the approval card lists the cost range of every take not read back yet that Gemini
 * reads, and how many are heard on the device for free (none need Gemini: they start at once, no card); afterwards the
 * step shows how many differ from their text (each take's dialog has the diff).
 */
@Composable
internal fun ReadBackAll(projectDir: String?, clips: List<ReadBacks.Clip>, tag: String) {
    val rb = LocalReadBacks.current ?: return
    if (projectDir == null || clips.isEmpty()) return
    LaunchedEffect(rb, projectDir, clips.map { it.hash }) { rb.load(projectDir, clips.map { it.hash }) }
    val heard by rb.heard.collectAsState()
    val run by rb.run.collectAsState()
    var asking by remember(projectDir) { mutableStateOf(false) }
    val pending = remember(heard, projectDir, clips) { rb.pending(projectDir, clips) }
    val differ = remember(heard, projectDir, clips) { clips.count { c -> rb.result(projectDir, c)?.let { it.finding != ReadBackFinding.SAME } == true } }
    val mine = run?.takeIf { it.projectDir == projectDir }
    if (pending.isEmpty() && differ == 0 && mine == null) return
    WrapRow(Modifier.fillMaxWidth()) {
        if (pending.isNotEmpty() && mine?.active != true) GlassButton(My.breakSyllables(tr(UiText.READ_BACK_ALL)), {
            rb.dismiss()
            if (rb.paid(projectDir, clips).isEmpty()) rb.start(projectDir, clips) else asking = true
        }, Modifier.testTag(tag), icon = AfIcons.Regular.Ear, small = true)
        if (mine?.active == true) RunningLine(mine, tag)
        if (differ > 0) AfText(My.breakSyllables(tr(UiText.READ_BACK_DIFFER, "n" to differ)), Modifier.testTag("$tag-differ"), color = AutoFlowColors.Amber)
    }
    if (mine?.active == false && mine.unread > 0) FailedLine(mine, tag)
    if (!asking) return
    val e = readBackEstimate(rb, projectDir, clips)
    GlassDialog({ asking = false }, AfIcons.Fill.Ear, AutoFlowColors.Cyan, My.breakSyllables(tr(UiText.READ_BACK_ALL)), Modifier.testTag("$tag-dialog"),
        footer = {
            GlassDialogButtons(GlassDialogAction(tr(UiText.CANCEL), { asking = false }, tag = "$tag-cancel"),
                GlassDialogAction(tr(UiText.READ_BACK), { rb.start(projectDir, clips); asking = false }, ButtonKind.Primary,
                    enabled = !io.github.alalkipgen.autoflow.ui.jobs.overBudget(e), tag = "$tag-go"))
        }) {
        val here = pending.count(rb::onDevice)
        if (here > 0) GlassFact(AfIcons.Regular.Ear, tr(UiText.READ_BACK_HERE, "n" to here), textModifier = Modifier.testTag("$tag-here"))
        CostLine(e, tag)
        InfoLine(tag)
    }
}

/** The cost range of reading back [clips] (null while the WAV headers are read). */
@Composable
private fun readBackEstimate(rb: ReadBacks, projectDir: String, clips: List<ReadBacks.Clip>): CostEstimate? {
    var estimate by remember(projectDir, clips) { mutableStateOf<CostEstimate?>(null) }
    LaunchedEffect(rb, projectDir, clips) { estimate = rb.estimate(projectDir, clips) }
    return estimate
}

/** [e] as the approval's cost line; past the run budget (Settings → AI) it says so, and Read back stays off. */
@Composable
private fun CostLine(e: CostEstimate?, tag: String) {
    GlassFact(AfIcons.Regular.Coins, if (e == null) "…" else tr(UiText.COST_RANGE, "lo" to grouped(e.lowTokens), "hi" to grouped(e.highTokens), "n" to e.requests),
        textModifier = Modifier.testTag("$tag-cost"))
    if (e != null && io.github.alalkipgen.autoflow.ui.jobs.overBudget(e)) io.github.alalkipgen.autoflow.ui.jobs.RunBudgetOver(e, "$tag-cost-over")
}

@Composable
private fun InfoLine(tag: String) =
    GlassFact(AfIcons.Regular.Info, tr(UiText.READ_BACK_INFO), caption = true, colour = AutoFlowColors.Muted, textModifier = Modifier.testTag("$tag-read-back-info"))

@Composable
private fun RunningLine(run: ReadBacks.Run, tag: String) =
    AfText(My.breakSyllables(tr(UiText.READ_BACK_RUNNING, "done" to run.done, "total" to run.total)), Modifier.testTag("$tag-running"), color = AutoFlowColors.Cyan)

@Composable
private fun FailedLine(run: ReadBacks.Run, tag: String) =
    GlassFact(AfIcons.Fill.Warn, tr(UiText.READ_BACK_UNREAD, "n" to run.unread, "e" to (run.error ?: "")), iconColour = AutoFlowColors.Amber,
        textModifier = Modifier.testTag("$tag-unread"))

@Composable
private fun ReadBackResultView(r: ReadBackResult, tag: String) {
    val same = r.finding == ReadBackFinding.SAME
    GlassFact(if (same) AfIcons.Fill.CheckCircle else AfIcons.Fill.Warn, if (same) tr(UiText.READ_BACK_SAME) else tr(UiText.READ_BACK_DIFF, "p" to r.percent),
        iconColour = when (r.finding) { ReadBackFinding.SAME -> AutoFlowColors.Green; ReadBackFinding.DIFF -> AutoFlowColors.Amber; ReadBackFinding.BAD -> AutoFlowColors.Failed },
        textModifier = Modifier.testTag("$tag-read-back-result"))
    if (same) return
    WrapRow(Modifier.fillMaxWidth().testTag("$tag-diff"), spacing = 0.dp) {
        runs(r.ops).forEach { (kind, text) ->
            AfText(text, Modifier.testTag("$tag-diff-${kind.name.lowercase()}"), size = androidx.compose.ui.unit.TextUnit(15f, androidx.compose.ui.unit.TextUnitType.Sp),
                color = when (kind) { ReadBackOp.Kind.MISSING -> AutoFlowColors.Amber; ReadBackOp.Kind.EXTRA -> AutoFlowColors.Cyan; else -> AutoFlowColors.Text },
                decoration = when (kind) { ReadBackOp.Kind.MISSING -> TextDecoration.LineThrough; ReadBackOp.Kind.EXTRA -> TextDecoration.Underline; else -> null })
        }
    }
    AfText(My.breakSyllables(tr(UiText.READ_BACK_LEGEND)), muted = true, type = AfType.Caption)
}

/**
 * The diff as runs: text both sides share, and between two shared runs what was not heard (struck through) followed
 * by what was heard instead or in addition (underlined); a changed syllable is in both.
 */
internal fun runs(ops: List<ReadBackOp>): List<Pair<ReadBackOp.Kind, String>> {
    val out = mutableListOf<Pair<ReadBackOp.Kind, String>>()
    val same = StringBuilder(); val missing = StringBuilder(); val extra = StringBuilder()
    fun flush(b: StringBuilder, kind: ReadBackOp.Kind) { if (b.isNotEmpty()) { out += kind to b.toString(); b.clear() } }
    ops.forEach { op ->
        if (op.kind == ReadBackOp.Kind.SAME) {
            flush(missing, ReadBackOp.Kind.MISSING); flush(extra, ReadBackOp.Kind.EXTRA); same.append(op.intended.orEmpty())
        } else {
            flush(same, ReadBackOp.Kind.SAME)
            if (op.kind != ReadBackOp.Kind.EXTRA) missing.append(op.intended.orEmpty())
            if (op.kind != ReadBackOp.Kind.MISSING) extra.append(op.heard.orEmpty())
        }
    }
    flush(same, ReadBackOp.Kind.SAME); flush(missing, ReadBackOp.Kind.MISSING); flush(extra, ReadBackOp.Kind.EXTRA)
    return out
}

/** 12345 → "12,345". */
internal fun grouped(n: Long): String = n.toString().reversed().chunked(3).joinToString(",").reversed()
