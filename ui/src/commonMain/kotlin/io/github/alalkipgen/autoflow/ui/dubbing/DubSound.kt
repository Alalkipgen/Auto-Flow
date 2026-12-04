package io.github.alalkipgen.autoflow.ui.dubbing

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.model.DubOriginal
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.recap.RecapChip
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import io.github.alalkipgen.autoflow.ui.recap.RecapTiles
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors

/**
 * The Sound card on Style (D-110, specs/dubbing.md §2): the original sound chosen on Voice (Lower · n % or Mute) with
 * Louder between lines (Lower only: the original at n % only while the Burmese voice speaks, full between lines), then
 * the background music as in Movie Recap's Style · Audio — Add music… or a Library item, the file, Change… / Remove,
 * Quiet / Medium / Loud and Lower the music while the Burmese voice speaks. Saved in the project; the preview plays it.
 */
@Composable
internal fun DubSoundCard(model: DubExportModel, open: OpenProject, idle: Boolean, notice: UiNotice?, ok: Boolean) {
    val original = open.project.dubbing?.original ?: DubOriginal()
    val mute = original.mode == DubOriginal.MUTE
    val remove = original.mode == DubOriginal.REMOVE
    val percent = kotlin.math.round(original.volume * 100).toInt()
    val music = model.music(open)
    val library = remember(open.dir, open.project) { model.libraryMusic() }
    val language = LocalUiLanguage.current
    // UI clean-up 4 (D-131): how the original sound and the music play live behind the card's ⓘ.
    val title = tr(UiText.DUB_SOUND_CARD)
    TileCard(My.breakSyllables(title), RecapTiles.Music, Modifier.testTag("dub-style-sound"), action = {
        GlassInfoButton(title, Modifier.testTag("dub-sound-info")) {
            if (!mute && !remove) InfoParagraph(tr(UiText.DUB_ORIGINAL_DUCK_HINT, "percent" to percent), tr(UiText.DUB_ORIGINAL))
            InfoParagraph(tr(UiText.DUB_MUSIC_HINT), tr(UiText.BACKGROUND_MUSIC))
        }
    }) {
        DubOptionLabel(tr(UiText.DUB_ORIGINAL))
        GlassFact(if (mute) AfIcons.Regular.SpeakerMuted else if (remove) AfIcons.Regular.Eraser else AfIcons.Regular.SpeakerLow,
            My.breakSyllables(originalLabel(original.mode, percent)), textModifier = Modifier.testTag("dub-sound-original"))
        if (mute) AfText(My.breakSyllables(tr(UiText.DUB_ORIGINAL_MUTED)), Modifier.testTag("dub-sound-muted"), muted = true, type = AfType.Caption)
        // F5 U-6c: Remove plays the music and effects at full; nothing to duck.
        else if (remove) AfText(My.breakSyllables(tr(UiText.DUB_ORIGINAL_REMOVED)), Modifier.testTag("dub-sound-removed"), muted = true, type = AfType.Caption)
        else {
            GlassSwitchRow(My.breakSyllables(tr(UiText.DUB_ORIGINAL_DUCK)), original.duck, { model.setOriginalDuck(it) },
                Modifier.testTag("dub-original-duck"), icon = AfIcons.Regular.Wave, enabled = idle)
        }
        GlassHairline()
        DubOptionLabel(tr(UiText.BACKGROUND_MUSIC))
        if (music == null) {
            WrapRow {
                GlassButton(My.breakSyllables(tr(UiText.ADD_MUSIC)), { if (idle) model.importMusic() }, Modifier.testTag("dub-music-add"),
                    enabled = idle, icon = AfIcons.Regular.MusicNote, small = true)
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SoftTile(RecapTiles.Music.icon, RecapTiles.Music.colour, size = 30.dp)
                val name = music.name.ifBlank { music.file.substringAfterLast('/') }
                AfText(name, Modifier.weight(1f).semantics { contentDescription = name }.testTag("dub-music-file"), type = AfType.Body,
                    maxLines = 1, ellipsis = true)
            }
            WrapRow {
                GlassButton(My.breakSyllables(tr(UiText.CHANGE)), { if (idle) model.importMusic() }, Modifier.testTag("dub-music-change"),
                    enabled = idle, icon = AfIcons.Regular.ArrowsClockwise, small = true)
                GlassButton(My.breakSyllables(tr(UiText.REMOVE)), { if (idle) model.removeMusic() }, Modifier.testTag("dub-music-remove"),
                    kind = ButtonKind.Danger, enabled = idle, icon = AfIcons.Regular.Close, small = true)
            }
        }
        if (library.isNotEmpty()) InsetOptions(Modifier.testTag("dub-music-library")) {
            DubOptionLabel(tr(UiText.DUB_MUSIC_FROM_LIBRARY))
            WrapRow {
                library.forEach { item ->
                    GlassButton(My.breakSyllables(item.name), { if (idle) model.useLibraryMusic(item.id) }, Modifier.testTag("dub-music-lib-${item.id}"),
                        enabled = idle, icon = AfIcons.Regular.MusicNote, small = true)
                }
            }
        }
        if (music != null) InsetOptions(Modifier.testTag("dub-music-options")) {
            WrapRow {
                RecapModel.BGM_VOLUMES.forEach { (name, v) ->
                    RecapChip(bgmVolumeLabel(v), music.volume == v, { if (idle) model.setMusicVolume(v) }, Modifier.testTag("dub-music-volume-$name"),
                        enabled = idle)
                }
            }
            GlassSwitchRow(My.breakSyllables(tr(UiText.DUB_MUSIC_DUCK)), music.duck, { model.setMusicDuck(it) }, Modifier.testTag("dub-music-duck"),
                icon = AfIcons.Regular.SpeakerLow, enabled = idle)
        }
        notice?.let {
            val tone = if (ok) AutoFlowColors.Green else AutoFlowColors.Amber
            GlassCallout(if (ok) AfIcons.Fill.CheckCircle else AfIcons.Fill.Warn, My.breakSyllables(it.text(language)), tone,
                textModifier = Modifier.testTag("dub-music-notice"))
        }
    }
}
