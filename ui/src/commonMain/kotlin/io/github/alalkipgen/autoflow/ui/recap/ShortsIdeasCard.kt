package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.Highlights
import io.github.alalkipgen.autoflow.core.workflow.WorkflowRules
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/** Flag `labs.highlights` with `labs.watchMode` (AppShell, D-184); off hides the Shorts ideas card. */
val LocalHighlights = staticCompositionLocalOf { false }

/**
 * Shorts ideas (N-12b, D-184): under the approved beats, up to five clips of 15–60 s found by [Highlights.find] (no AI,
 * no upload), best first — the time in the movie, the length, the top importance and what happens — and Copy times.
 * Hidden with the flag off, and until the beats are approved (and still fit the script).
 */
@Composable
internal fun ShortsIdeasCard(open: OpenProject?) {
    if (!LocalHighlights.current) return
    val model = LocalWatchBeats.current ?: return
    val recap = open?.project?.recap ?: return
    val watch = recap.watch ?: return
    if (!watch.approved || !WorkflowRules.canUseLedger(recap).allowed) return
    val ledger = remember(open.dir, watch.ledger) { model.ledger(open) } ?: return
    val clips = remember(ledger) { Highlights.find(ledger.beats) }
    val byId = remember(ledger) { ledger.beats.associateBy { it.id } }
    var expanded by remember(open.dir) { mutableStateOf(true) }
    var copied by remember(open.dir, clips) { mutableStateOf<Boolean?>(null) }
    val language = LocalUiLanguage.current
    GlassCollapsible(tr(UiText.SHORTS_IDEAS), expanded, { expanded = !expanded }, Modifier.testTag("shorts-card")) {
        if (clips.isEmpty()) {
            AfText(My.breakSyllables(tr(UiText.SHORTS_NONE)), Modifier.testTag("shorts-none"), size = 14.sp)
            return@GlassCollapsible
        }
        AfText(My.breakSyllables(tr(UiText.SHORTS_INTRO)), Modifier.testTag("shorts-intro"), muted = true, size = 13.sp)
        clips.forEachIndexed { i, clip ->
            val peak = peakBeat(clip, byId)
            Column(Modifier.fillMaxWidth().testTag("shorts-clip-$i"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AfText(My.breakSyllables("${i + 1}. " + line(clip, language)), Modifier.testTag("shorts-clip-head-$i"), size = 13.sp, bold = true)
                peak?.let { what(it) }?.let { AfText(My.breakSyllables(it), Modifier.testTag("shorts-clip-what-$i"), size = 14.sp) }
            }
        }
        copied?.let {
            if (it) GlassFact(AfIcons.Fill.CheckCircle, tr(UiText.SHORTS_COPIED), colour = AutoFlowColors.Green, textModifier = Modifier.testTag("shorts-copied"))
            else GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.CLIPBOARD_UNAVAILABLE)), AutoFlowColors.Amber,
                textModifier = Modifier.testTag("shorts-copied"))
        }
        WrapRow {
            GlassButton(My.breakSyllables(tr(UiText.SHORTS_COPY)), { copied = model.copy(ShortsIdeas.text(clips, byId)) },
                Modifier.testTag("shorts-copy"), icon = AfIcons.Regular.Copy)
        }
    }
}

private fun line(clip: Highlights.Highlight, language: UiLanguage): String = UiText.SHORTS_LINE.text(language,
    "from" to RecapModel.clock(clip.startMs), "to" to RecapModel.clock(clip.endMs), "s" to (clip.durationMs + 500) / 1000, "peak" to clip.peak)

/** The clip's most important beat (the longest of those); what is said in it, else what is seen. */
private fun peakBeat(clip: Highlights.Highlight, byId: Map<String, Beat>): Beat? =
    clip.beatIds.mapNotNull { byId[it] }.maxWithOrNull(compareBy<Beat>({ it.importance }, { it.endMs - it.startMs }))

private fun what(beat: Beat): String? = beat.visualMy.ifBlank { beat.dialogue }.trim().takeIf { it.isNotEmpty() }

/** Copy times: one line per clip, `1. 5:46–6:45 (59 s) — what happens`. */
internal object ShortsIdeas {
    fun text(clips: List<Highlights.Highlight>, byId: Map<String, Beat>): String = clips.mapIndexed { i, c ->
        val what = peakBeat(c, byId)?.let { what(it) }
        "${i + 1}. ${RecapModel.clock(c.startMs)}–${RecapModel.clock(c.endMs)} (${(c.durationMs + 500) / 1000} s)" + (what?.let { " — $it" } ?: "")
    }.joinToString("\n")
}
