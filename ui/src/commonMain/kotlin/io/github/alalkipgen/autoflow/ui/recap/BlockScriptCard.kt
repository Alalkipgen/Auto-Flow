package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.recap.*
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.GlassColors
import io.github.alalkipgen.autoflow.ui.theme.GlassShapes
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip

/** The native block, never the first-clip v1 read projection. Reading/cancelling does not write. */
@Composable
internal fun BlockScriptCard(model: RecapModel, state: RecapUiState, block: RecapBlock, index: Int) {
    val editor = model.blockEditor
    val edit by editor.state.collectAsState()
    val idle = !state.busy && state.recording == null
    DisposableEffect(state.projectDir, block.id) { onDispose { editor.cancel() } }
    // Note-pencil tile, a small glass Edit in the header, the caption in an inner box, the spoken line as a speaker row.
    TileCard(tr(UiText.V3_SCRIPT), RecapTiles.Script, action = {
        GlassButton(tr(UiText.EDIT), { editor.edit(block.id) }, Modifier.testTag("block-script-edit"), enabled = idle,
            icon = AfIcons.Regular.Edit, small = true)
    }) {
        if (state.isStale(index)) StatusChip(StudioStatus.SCRIPT_CHANGED)
        Box(Modifier.fillMaxWidth().clip(GlassShapes.MenuRow).background(GlassColors.OptionFill)
            .border(1.dp, GlassColors.OptionBorder, GlassShapes.MenuRow).padding(12.dp)) {
            // A film moment's text is kept but never spoken or captioned: dimmed until it is unmarked.
            AfText(block.textMy.ifBlank { tr(UiText.EMPTY_SCRIPT_EDIT) }, Modifier.testTag("block-script-text"), type = GlassSectionType,
                muted = block.film)
        }
        if (block.film) GlassFact(AfIcons.Regular.Film, tr(UiText.FILM_MOMENT_FACT), Modifier.testTag("block-film-fact"), colour = AutoFlowColors.Muted)
        else GlassFact(AfIcons.Regular.Volume, tr(UiText.V3_SPEAK_AS, "text" to SpokenText.of(block, state.lexicon)), colour = AutoFlowColors.Muted)
        // 🎬 Film moment: the film's own sound plays here at full level, with no narration (the music goes down under it).
        GlassSwitchRow(My.breakSyllables(tr(UiText.FILM_MOMENT)), block.film, { model.setBlockFilm(index, it) }, Modifier.testTag("block-film-moment"),
            enabled = idle, info = { GlassInfoButton(tr(UiText.FILM_MOMENT), Modifier.testTag("block-film-info")) { InfoParagraph(tr(UiText.FILM_MOMENT_INFO)) } })
    }
    val draft = edit.draft?.takeIf { it.block.id == block.id && !edit.editingClips } ?: return
    key(draft.token) {
        var text by remember { mutableStateOf(draft.block.textMy) }
        var spoken by remember { mutableStateOf(draft.block.speakMy.orEmpty()) }
        // The glass dialog (note-pencil tile), glass fields, info rows, More options card, Cancel | Save (check).
        GlassDialog(editor::cancel, RecapTiles.Script.icon, RecapTiles.Script.colour, tr(UiText.V3_SCRIPT), footer = {
            GlassDialogButtons(GlassDialogAction(tr(UiText.CANCEL), editor::cancel, tag = "block-script-cancel"),
                GlassDialogAction(tr(UiText.SAVE), { editor.save(text, spoken) }, ButtonKind.Primary, AfIcons.Regular.Check, idle, "block-script-save"))
        }) {
            Column(Modifier.testTag("block-script-form"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AfText(tr(UiText.V3_CAPTION_TEXT), bold = true)
                AfTextField(text, { text = it }, tr(UiText.V3_CAPTION_TEXT), Modifier.fillMaxWidth().testTag("block-script-input"), lines = 4,
                    mono = false, enabled = idle, glass = true)
                // UI clean-up 3: the label's ⓘ holds the rule (the help line and a More options card repeated it).
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AfText(tr(UiText.V3_SPOKEN_OVERRIDE), Modifier.weight(1f, fill = false), bold = true)
                    GlassInfoButton(tr(UiText.V3_SPOKEN_INFO), Modifier.testTag("block-spoken-info")) { InfoParagraph(tr(UiText.V3_SPOKEN_HINT)) }
                }
                AfTextField(spoken, { spoken = it }, tr(UiText.V3_SPOKEN_OVERRIDE), Modifier.fillMaxWidth().testTag("block-spoken-input"), lines = 3,
                    mono = false, enabled = idle, glass = true)
                edit.problem?.let { GlassCallout(AfIcons.Fill.Warn, it.text(LocalUiLanguage.current), AutoFlowColors.Amber,
                    textModifier = Modifier.testTag("block-script-problem")) }
            }
        }
    }
}
