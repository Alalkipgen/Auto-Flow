package io.github.alalkipgen.autoflow.ui.export

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.watch.ShortPicks
import io.github.alalkipgen.autoflow.media.render.RenderState
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.media.MediaTaskRun
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.GlassColors

/**
 * Export → Shorts: the same card in Movie Recap, Subtitles and Dubbing. The picks ([ShortsModel.picks]:
 * AI ideas first, then the busiest stretches), each with its time, length and why (✨ Watch idea or how busy), and
 * Make Short → the run's progress (Cancel), where it was saved, or why it failed. Captions (on by default) when the clip
 * has lines and they are not already in the picture, with their Position (Auto = the source tool's place; the arrows
 * nudge them; saved for the project's Shorts). Hidden when the project has no long video or nothing can make
 * videos here; a Dubbing project first needs its finished dub.
 */
@Composable
internal fun ShortsExportCard() {
    val model = LocalShorts.current?.takeIf { it.available } ?: return
    val current by model.project.collectAsState()
    val open = current ?: return
    val ui by model.state.collectAsState()
    val runs by model.runs.collectAsState()
    // Read again when a task ends (a Dubbing project's dub may have just been exported), not on every progress tick.
    val ended = runs.count { it.state.finished }
    val source = remember(open, ended) { model.source(open) } ?: return
    val picks = remember(source) { if (source.needsDub) emptyList() else model.picks(source) }
    val language = LocalUiLanguage.current
    // How the stretches are picked and what Make Short makes sits behind the header's ⓘ while there are picks.
    val info: (@Composable () -> Unit)? = if (source.needsDub || picks.isEmpty()) null else ({
        GlassInfoButton(tr(UiText.SHORTS_EXPORT), Modifier.testTag("shorts-export-info")) { InfoParagraph(tr(UiText.SHORTS_EXPORT_INTRO)) }
    })
    TileCard(My.breakSyllables(tr(UiText.SHORTS_EXPORT)), CardTile(AfIcons.Fill.FilmStrip, GlassColors.ExportBlue), Modifier.testTag("shorts-export"), action = info) {
        when {
            source.needsDub -> AfText(My.breakSyllables(tr(UiText.SHORTS_EXPORT_NEEDS_DUB)), Modifier.testTag("shorts-export-needs-dub"), size = 14.sp)
            picks.isEmpty() -> AfText(My.breakSyllables(tr(UiText.SHORTS_EXPORT_NONE)), Modifier.testTag("shorts-export-none"), size = 14.sp)
            else -> {
                if (!source.captionsBurned && source.cues.isNotEmpty()) GlassSwitchRow(My.breakSyllables(tr(UiText.SHORTS_EXPORT_CAPTIONS)), ui.captions,
                    { model.setCaptions(it) }, Modifier.testTag("shorts-export-captions"), icon = AfIcons.Regular.Subtitles)
                // Where the Shorts' captions sit (Auto = the source's own place, on the band under the picture).
                if (ui.captions && !source.captionsBurned && source.cues.isNotEmpty())
                    io.github.alalkipgen.autoflow.ui.subtitles.CaptionPlaceControls(model.placeEditor, "shorts-caption", open.dir, drag = false)
                picks.forEachIndexed { i, pick ->
                    Column(Modifier.fillMaxWidth().testTag("shorts-export-pick-$i"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        AfText(My.breakSyllables("${i + 1}. " + line(pick, language)), Modifier.testTag("shorts-export-line-$i"), size = 13.sp, bold = true)
                        Make(model, open, source, pick, i, runs, ui)
                    }
                }
            }
        }
        ui.notice?.takeIf { ui.dir == open.dir }?.let {
            GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(it.text(language)), AutoFlowColors.Amber, textModifier = Modifier.testTag("shorts-export-notice"))
        }
    }
}

/** Make Short: the button, then the run's progress (Cancel), where it was saved, or why it failed (with the button again). */
@Composable
private fun Make(model: ShortsModel, open: OpenProject, source: ShortsSource, pick: ShortPicks.Pick, i: Int, runs: List<MediaTaskRun>, ui: ShortsUi) {
    val run = remember(runs, ui.captions, pick) { model.run(open, source, pick, runs) }
    val saved = remember(runs, ui.captions, pick) { run == null && model.saved(open, source, pick) }
    when (val state = run?.state) {
        is RenderState.Queued, is RenderState.Running -> WrapRow {
            AfText(My.breakSyllables(tr(UiText.SHORTS_EXPORT_MAKING,
                "p" to ((state as? RenderState.Running)?.fraction ?: 0.0).times(100).toInt().coerceIn(0, 100))),
                Modifier.testTag("shorts-export-state-$i"), muted = true, size = 13.sp)
            GlassButton(tr(UiText.CANCEL), { model.cancel(run) }, Modifier.testTag("shorts-export-cancel-$i"), icon = AfIcons.Regular.XCircle)
        }
        is RenderState.Done -> Saved(relative(open.dir, state.output), i)
        else -> if (saved) Saved(relative(open.dir, model.output(open, source, pick)), i) else {
            if (state is RenderState.Failed) GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.SHORTS_EXPORT_FAILED, "detail" to state.reason)),
                AutoFlowColors.Amber, textModifier = Modifier.testTag("shorts-export-state-$i"))
            WrapRow {
                GlassButton(My.breakSyllables(tr(UiText.SHORTS_EXPORT_MAKE)), { model.make(pick) }, Modifier.testTag("shorts-export-make-$i"),
                    icon = AfIcons.Regular.FilmStrip)
            }
        }
    }
}

@Composable
private fun Saved(file: String, i: Int) = GlassFact(AfIcons.Fill.CheckCircle, tr(UiText.SHORTS_SAVED, "file" to file),
    colour = AutoFlowColors.Green, iconColour = AutoFlowColors.Green, textModifier = Modifier.testTag("shorts-export-state-$i"))

private fun relative(dir: String, path: String): String = path.removePrefix(dir).trimStart('/', '\\')

private fun line(pick: ShortPicks.Pick, language: UiLanguage): String {
    val from = ShortsModel.clock(pick.startMs)
    val to = ShortsModel.clock(pick.endMs)
    val s = (pick.durationMs + 500) / 1000
    return if (pick.idea) UiText.SHORTS_EXPORT_IDEA.text(language, "from" to from, "to" to to, "s" to s)
        else UiText.SHORTS_EXPORT_LINE.text(language, "from" to from, "to" to to, "s" to s, "p" to (pick.score / 10).coerceIn(1, 100))
}
