package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.recap.FitChoice
import io.github.alalkipgen.autoflow.core.recap.FitRow
import io.github.alalkipgen.autoflow.core.recap.FitStatus
import io.github.alalkipgen.autoflow.core.recap.Recap
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.RecapFit
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.ui.components.AfButton
import io.github.alalkipgen.autoflow.ui.components.AfCard
import io.github.alalkipgen.autoflow.ui.components.AfChip
import io.github.alalkipgen.autoflow.ui.components.AfSwitch
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.AfTextField
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import io.github.alalkipgen.autoflow.ui.recap.RecapModel.Companion.clock
import io.github.alalkipgen.autoflow.ui.recap.RecapModel.Companion.seconds
import io.github.alalkipgen.autoflow.ui.storyboard.text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.GlassColors
import io.github.alalkipgen.autoflow.ui.icons.AfIcon
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.components.GlassButton
import io.github.alalkipgen.autoflow.ui.components.GlassCard
import io.github.alalkipgen.autoflow.ui.components.GlassHairline
import io.github.alalkipgen.autoflow.ui.components.SoftTile
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

const val GO_TO_EXPORT = "ထုတ်ယူ သို့ သွားမယ် →"
const val BURN_CAPTIONS = "စာတန်းကို ဗွီဒီယိုထဲ မြှုပ်မယ်"

/** What a fit row says: "✓ fits", "+1.8 s: the scene runs on", "No voice", "⚠ Stale". */
fun FitRow.label(language: io.github.alalkipgen.autoflow.ui.i18n.UiLanguage = io.github.alalkipgen.autoflow.ui.i18n.UiLanguage.ENGLISH): String = when (status) {
    FitStatus.FITS -> UiText.FIT_FITS.text(language)
    FitStatus.RUNS_ON -> UiText.FIT_RUNS_ON.text(language, "secondsoverMs" to (seconds(overMs)))
    FitStatus.NO_VOICE -> UiText.NO_VOICE.text(language)
    FitStatus.STALE -> UiText.FIT_STALE.text(language, "textlanguage" to (UiText.STALE.text(language)))
}

/** The icon a fit row's label shows before it: check (green) · warning (amber) · waveform (muted, no voice). */
internal fun FitRow.statusIcon(): Pair<ImageVector, Color> = when (status) {
    FitStatus.FITS -> AfIcons.Regular.Check to AutoFlowColors.Green
    FitStatus.RUNS_ON, FitStatus.STALE -> AfIcons.Fill.Warn to AutoFlowColors.Amber
    FitStatus.NO_VOICE -> AfIcons.Regular.Wave to AutoFlowColors.Muted
}

/** Footer: "Recap 4:51 (target 5:00) · 12 of 14 voiced". */
fun fitFooter(recap: RecapV2, rows: List<FitRow>, language: UiLanguage = UiLanguage.ENGLISH): String =
    UiText.FIT_FOOTER.text(language, "totalMsrows" to (clock(RecapFit.totalMs(rows))), "targetMs" to (clock(recap.targetMs)), "size" to (rows.size), "takeMsnull" to (rows.count { it.takeMs != null }))

/** "Voice pace: Nilar 3.7 syllables/s (measured)": the rate scripts, lint and clip matching use for the locked voice. */
fun voicePaceLine(pace: io.github.alalkipgen.autoflow.core.recap.VoicePaceStore.Pace, language: UiLanguage = UiLanguage.ENGLISH): String =
    UiText.FIT_VOICE_PACE.text(language, "voice" to pace.voice, "rate" to pace.rate)

/** Card 5 · Fit check: one row per scene, movie sound, looks, captions, then Export. */
@Composable
internal fun FitCard(model: RecapModel, state: RecapUiState, recap: RecapV2, onGoToExport: () -> Unit) {
    AfCard(tr(UiText.RECAP_FIT_CARD)) {
        val story = state.story
        RecapRulesV2.canVoice(recap, story).blockers.firstOrNull()?.let {
            AfText(it.text(LocalUiLanguage.current), muted = true)
            return@AfCard
        }
        story!!
        // v2 rows: by block id, every clip of a block, the chosen take.
        val rows = RecapFit.rows(recap, story, state.lexicon, model.smartFit)
        rows.forEach { row ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AfText("${row.segment + 1}", muted = true, mono = true)
                AfText(tr(UiText.FIT_SCENE_LENGTH, "sceneMs" to (seconds(row.sceneMs))) + (row.takeMs?.let { tr(UiText.FIT_VOICE_LENGTH, "secondsit" to (seconds(it))) } ?: ""), Modifier.weight(1f))
                // The ✓ / ⚠ left the labels: the row's icon goes before it.
                row.statusIcon().let { (icon, tint) -> AfIcon(icon, tint = tint, size = 16.dp) }
                AfText(
                    row.label(io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage.current),
                    color = when (row.status) {
                        FitStatus.FITS -> AutoFlowColors.Green
                        FitStatus.RUNS_ON, FitStatus.STALE -> AutoFlowColors.Amber
                        FitStatus.NO_VOICE -> null
                    },
                    muted = row.status == FitStatus.NO_VOICE,
                )
            }
            if (row.showsChoices) {
                val block = row.block ?: story.blocks[row.segment].id
                SmartFitChoices(model, recap, block, row)
            }
        }
        if (rows.any { it.differsFromRecommended }) AfButton(tr(UiText.FIT_APPLY_RECOMMENDED), { model.applyRecommendedFit() },
            Modifier.testTag("fit-apply-recommended"), enabled = !state.busy)
        // Two or more blocks no fit can hold: one ✨ Shorten run for all of them (one block: its own button above).
        val shortenAll = remember(story, rows) { RecapShortenModel.asks(story, rows, model.smartFit).takeIf { it.size >= 2 }.orEmpty() }
        RecapShortenButton(model, "shorten:${state.projectDir}", shortenAll, tr(UiText.RECAP_SHORTEN_ALL, "n" to shortenAll.size),
            !state.busy && state.recording == null, "fit-shorten-all")
        AfText(fitFooter(recap, rows, LocalUiLanguage.current), bold = true)
        // Voice pace: shown once the locked voice has a sample; without one the fixed rate stays and nothing shows.
        remember(recap) { model.voicePace() }?.let {
            AfText(voicePaceLine(it, LocalUiLanguage.current), Modifier.testTag("fit-voice-pace"), muted = true, size = 12.sp)
        }
        val idle = !state.busy && state.recording == null
        AfText(tr(UiText.MOVIE_SOUND_UNDER_VOICE), muted = true, size = 12.sp)
        WrapRow {
            RecapModel.MOVIE_VOLUMES.forEach { (name, v) -> AfChip(movieVolumeLabel(v), recap.movieVolume == v, { if (idle) model.setMovieVolume(v) }) }
        }
        RecapSoundControls(recap.audio, state.bgmName, idle, model)
        AfText(tr(UiText.LOOKS_HINT), muted = true, size = 12.sp)
        WrapRow {
            RecapModel.LOOKS.forEach { (look, name) -> AfChip(look.uiLabel(), look in recap.looks, { if (idle) model.toggleLook(look) }) }
        }
        RecapPictureControls(recap, idle, model)
        AfSwitch(tr(UiText.BURN_CAPTIONS), recap.burnCaptions, { if (idle) model.setBurnCaptions(it) })
        // Caption style settings are in RecapPictureControls → ✍️ Captions section.
        if (recap.burnCaptions) SaveCaptionPresetControls(recap, idle, model)
        AfText(tr(UiText.CAPTIONS_SRT_ALWAYS), muted = true, size = 12.sp)
        SaveBrandKitControls(recap, idle, model)
        val render = RecapRulesV2.canRender(recap, story, state.lexicon)
        render.blockers.firstOrNull()?.let { AfText(it.text(LocalUiLanguage.current), color = AutoFlowColors.Amber) }
        AfButton(tr(UiText.GO_TO_EXPORT), onGoToExport, kind = ButtonKind.Primary, enabled = render.allowed)
    }
}

/**
 * Smart Fit choices show when the take runs over by > 400 ms, or while a choice is in effect for a take past its
 * budget (a sped-up voice that now fits keeps its choices).
 */
internal val FitRow.showsChoices: Boolean get() = status == FitStatus.RUNS_ON && overMs > 400 || recommended != null && choice != null

/** The block has a Recommended fit that is not the choice in effect (Apply recommended would change it). */
internal val FitRow.differsFromRecommended: Boolean get() = recommended != null && showsChoices &&
    recommended != (choice ?: FitChoice.EXTEND).let { if (it == FitChoice.SPEED && speedLimit <= 1f) FitChoice.EXTEND else it }

private val FIT_CHOICES = listOf(FitChoice.EXTEND to UiText.FIT_EXTEND, FitChoice.SPEED to UiText.FIT_SPEED,
    FitChoice.SLOW_VIDEO to UiText.FIT_SLOW_VIDEO, FitChoice.FREEZE to UiText.FIT_FREEZE)

/** The existing Smart Fit choices, also reached from a Voice block; policy remains in the engine. */
@Composable
internal fun SmartFitChoices(model: RecapModel, recap: RecapV2, block: String, row: FitRow, enabled: Boolean = true, showOverrunHint: Boolean = true,
    glass: Boolean = false) {
    // A saved SPEED without a speed-up allowed for its voice plays as run-on (RecapFit.rows), so it shows as "Extend".
    val canSpeedUp = row.speedLimit > 1f
    val current = (row.choice ?: FitChoice.EXTEND).let { if (it == FitChoice.SPEED && !canSpeedUp) FitChoice.EXTEND else it }
    if (showOverrunHint) {
        if (glass) AfText(tr(UiText.FIT_ACTIONS, "overMs" to seconds(row.overMs)), muted = true, type = AfType.Caption)
        else AfText(tr(UiText.FIT_ACTIONS, "overMs" to seconds(row.overMs)), muted = true, size = 11.sp)
    }
    WrapRow {
        FIT_CHOICES.filter { it.first != FitChoice.SPEED || canSpeedUp }.forEach { (choice, text) ->
            // "Speed up voice" only for a voice with a speed limit above 1.0× (config/tools.json, the Voice Bench).
            // [glass] (block detail): glass filter chips.
            if (glass) RecapChip(tr(text), current == choice, { model.setFitChoice(block, choice) }, enabled = enabled)
            else AfChip(tr(text), current == choice, onClick = { model.setFitChoice(block, choice) }, enabled = enabled)
        }
        // Recommended fit: a chip that saves the recommendation when it is not the choice in effect.
        val recommended = row.recommended
        if (recommended != null && recommended != current) {
            val label = tr(UiText.FIT_RECOMMENDED, "choice" to tr(FIT_CHOICES.first { it.first == recommended }.second))
            if (glass) RecapChip(label, false, { model.setFitChoice(block, recommended) }, Modifier.testTag("fit-recommended"), enabled = enabled)
            else AfChip(label, false, { model.setFitChoice(block, recommended) }, Modifier.testTag("fit-recommended"), enabled = enabled)
        }
    }
    // Nothing fits but running on: the text wants shortening, which ✨ Shorten offers (with approval).
    if (row.recommended == FitChoice.EXTEND) {
        if (glass) AfText(tr(UiText.FIT_SHORTEN_HINT), Modifier.testTag("fit-shorten-hint"), muted = true, type = AfType.Caption)
        else AfText(tr(UiText.FIT_SHORTEN_HINT), Modifier.testTag("fit-shorten-hint"), muted = true, size = 11.sp)
        val state by model.state.collectAsState()
        val asks = remember(state.story, row, block) {
            state.story?.let { RecapShortenModel.asks(it, listOf(row.copy(block = block)), model.smartFit) }.orEmpty()
        }
        RecapShortenButton(model, "shorten:${state.projectDir}:$block", asks, tr(UiText.RECAP_SHORTEN), enabled, "fit-shorten-$block", glass)
    }
    // Slow video at its limit: how far it slowed and what still runs on.
    if (current == FitChoice.SLOW_VIDEO && row.slowRunsOnMs > 50) {
        val text = tr(UiText.FIT_SLOW_CLAMPED, "slow" to slowLabel(row.videoSlow), "seconds" to seconds(row.slowRunsOnMs))
        if (glass) AfText(text, Modifier.testTag("fit-slow-clamped"), muted = true, type = AfType.Caption)
        else AfText(text, Modifier.testTag("fit-slow-clamped"), muted = true, size = 11.sp)
    }
    // Block lead: where the voice starts in the block, 0–1 s in 0.05 s steps (0.2 s by default); the fit follows it.
    WrapRow {
        val lead = tr(UiText.FIT_BLOCK_LEAD, "seconds" to leadLabel(row.leadMs))
        if (glass) AfText(lead, Modifier.testTag("fit-lead"), muted = true, type = AfType.Caption)
        else AfText(lead, Modifier.testTag("fit-lead"), muted = true, size = 11.sp)
        val steps = listOf(Triple("−${leadLabel(LEAD_STEP_MS)}", "fit-lead-minus", row.leadMs - LEAD_STEP_MS),
            Triple("+${leadLabel(LEAD_STEP_MS)}", "fit-lead-plus", row.leadMs + LEAD_STEP_MS))
        steps.forEach { (label, tag, ms) ->
            val can = enabled && ms in 0..RecapFit.MAX_LEAD_MS
            if (glass) RecapChip(label, false, { model.setBlockLead(block, ms) }, Modifier.testTag(tag), enabled = can)
            else AfChip(label, false, { model.setBlockLead(block, ms) }, Modifier.testTag(tag), enabled = can)
        }
        if (row.leadMs != RecapFit.LEAD_MS) {
            if (glass) RecapChip(tr(UiText.VOICE_OFFSET_RESET), false, { model.setBlockLead(block, RecapFit.LEAD_MS) }, Modifier.testTag("fit-lead-reset"), enabled = enabled)
            else AfChip(tr(UiText.VOICE_OFFSET_RESET), false, { model.setBlockLead(block, RecapFit.LEAD_MS) }, Modifier.testTag("fit-lead-reset"), enabled = enabled)
        }
    }
}

/** One step of the block lead. */
private const val LEAD_STEP_MS = 50L

/** A lead such as `0.25 s` (two decimals at most, never a trailing 0). */
internal fun leadLabel(ms: Long): String = (kotlin.math.round(ms / 10.0) / 100.0).toString().removeSuffix(".0") + " s"

/** A slow-down such as 0.8 (two decimals at most, never a trailing 0). */
internal fun slowLabel(slow: Float): String = (kotlin.math.round(slow * 100) / 100.0).toString().removeSuffix(".0")

/** Sound: voice polish, background music with ducking, even loudness. Applied when the video is rendered. */
@Composable
internal fun RecapSoundControls(audio: io.github.alalkipgen.autoflow.core.recap.RecapAudio, bgmName: String?, idle: Boolean, model: RecapModel,
    glass: Boolean = false) {
    if (glass) {
        GlassSoundControls(audio, bgmName, idle, model)
        return
    }
    AfSwitch(tr(UiText.VOICE_POLISH), audio.polish, { if (idle) model.setAudio { a -> a.copy(polish = it) } })
    AfSwitch(tr(UiText.LOUDNESS_NORMALIZE, "toInt" to (audio.loudnessLufs.toInt())), audio.loudness, { if (idle) model.setAudio { a -> a.copy(loudness = it) } })
    AfSwitch(tr(UiText.TRIM_NEW_TAKES), audio.trimSilence, { if (idle) model.setAudio { a -> a.copy(trimSilence = it) } })
    AfText(tr(UiText.BACKGROUND_MUSIC), muted = true, size = 12.sp)
    WrapRow {
        if (audio.bgm == null) {
            AfButton(tr(UiText.ADD_MUSIC), { if (idle) model.importBgm() }, icon = AfIcons.Regular.MusicNote)
        } else {
            // The 🎵 left the file name: a music-note icon before it.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AfIcon(AfIcons.Regular.MusicNote, tint = AutoFlowColors.Muted, size = 16.dp)
                AfText(bgmName ?: tr(UiText.MUSIC_NAME), size = 12.sp)
            }
            AfButton(tr(UiText.CHANGE), { if (idle) model.importBgm() })
            AfButton(tr(UiText.REMOVE), { if (idle) model.setAudio { it.copy(bgm = null) } }, kind = ButtonKind.Danger)
        }
    }
    if (audio.bgm != null) {
        WrapRow {
            RecapModel.BGM_VOLUMES.forEach { (name, v) -> AfChip(bgmVolumeLabel(v), audio.bgmVolume == v, { if (idle) model.setAudio { it.copy(bgmVolume = v) } }) }
        }
        AfSwitch(tr(UiText.DUCK_MUSIC), audio.duck, { if (idle) model.setAudio { a -> a.copy(duck = it) } })
    }
}

/**
 * Studio Style · Audio: glass switches, a hairline, "Background music", the file = a teal
 * music-note tile + its name, small Change… / Remove (danger), glass volume chips, ducking; no music = Add music….
 */
@Composable
private fun GlassSoundControls(audio: io.github.alalkipgen.autoflow.core.recap.RecapAudio, bgmName: String?, idle: Boolean, model: RecapModel) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        RecapSwitch(tr(UiText.VOICE_POLISH), audio.polish, { if (idle) model.setAudio { a -> a.copy(polish = it) } })
        RecapSwitch(tr(UiText.LOUDNESS_NORMALIZE, "toInt" to (audio.loudnessLufs.toInt())), audio.loudness, { if (idle) model.setAudio { a -> a.copy(loudness = it) } })
        RecapSwitch(tr(UiText.TRIM_NEW_TAKES), audio.trimSilence, { if (idle) model.setAudio { a -> a.copy(trimSilence = it) } })
    }
    GlassHairline()
    AfText(tr(UiText.BACKGROUND_MUSIC), muted = true, type = AfType.Caption)
    if (audio.bgm == null) {
        WrapRow { GlassButton(tr(UiText.ADD_MUSIC), { if (idle) model.importBgm() }, icon = AfIcons.Regular.MusicNote, small = true) }
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SoftTile(RecapTiles.Music.icon, RecapTiles.Music.colour, size = 30.dp)
        val name = bgmName ?: tr(UiText.MUSIC_NAME)
        // One line like the sample; the full name stays readable.
        AfText(name, Modifier.weight(1f).semantics { contentDescription = name }, type = AfType.Body, maxLines = 1, ellipsis = true)
    }
    WrapRow {
        GlassButton(tr(UiText.CHANGE), { if (idle) model.importBgm() }, icon = AfIcons.Regular.ArrowsClockwise, small = true)
        GlassButton(tr(UiText.REMOVE), { if (idle) model.setAudio { it.copy(bgm = null) } }, kind = ButtonKind.Danger, icon = AfIcons.Regular.Close, small = true)
    }
    WrapRow {
        RecapModel.BGM_VOLUMES.forEach { (_, v) -> RecapChip(bgmVolumeLabel(v), audio.bgmVolume == v, { if (idle) model.setAudio { it.copy(bgmVolume = v) } }) }
    }
    RecapSwitch(tr(UiText.DUCK_MUSIC), audio.duck, { if (idle) model.setAudio { a -> a.copy(duck = it) } })
}

/** Caption look: size, colour, outline or a dark box behind the text. */
@Composable
private fun CaptionStyleControls(style: io.github.alalkipgen.autoflow.core.recap.CaptionStyle, idle: Boolean, model: RecapModel) {
    WrapRow {
        AfText(tr(UiText.CAPTION_SIZE), muted = true, size = 12.sp)
        io.github.alalkipgen.autoflow.core.recap.CaptionSize.entries.forEach { s ->
            AfChip(s.uiLabel(), style.size == s, { if (idle) model.setCaptionStyle { it.copy(size = s) } })
        }
    }
    WrapRow {
        AfText(tr(UiText.COLOUR), muted = true, size = 12.sp)
        io.github.alalkipgen.autoflow.core.recap.CaptionStyle.COLOURS.forEach { (name, hex) ->
            AfChip(colourPresetLabel(name), style.colour.equals(hex, ignoreCase = true), { if (idle) model.setCaptionStyle { it.copy(colour = hex) } })
        }
    }
    AfSwitch(tr(UiText.CAPTION_DARK_BOX), style.box, { on -> if (idle) model.setCaptionStyle { it.copy(box = on) } })
}

/** Same Library copy operations as Classic; names are transient and project-bound in Studio. */
@Composable
internal fun SaveCaptionPresetControls(recap: RecapV2, idle: Boolean, model: RecapModel, projectKey: String? = null, glass: Boolean = false) {
    var name by remember(projectKey) { mutableStateOf("") }
    val suggested = tr(if (recap.captionStyle.box) UiText.CAPTION_PRESET_BOX_NAME else UiText.CAPTION_PRESET_OUTLINE_NAME,
        "size" to recap.captionStyle.size.uiLabel())
    val open = { name = suggested }
    if (glass) {
        // Save caption style… (floppy-disk) → a glass card with the name and Save to Library.
        if (name.isEmpty()) WrapRow { GlassButton(tr(UiText.SAVE_CAPTION_PRESET), open, enabled = idle, icon = AfIcons.Regular.FloppyDisk) }
        else GlassCard(padding = PaddingValues(12.dp), gap = 8.dp) {
            LibraryNameForm(name, { name = it }, tr(UiText.CAPTION_PRESET_NAME), idle, { model.saveCaptionPreset(name); name = "" }, { name = "" })
        }
        return
    }
    WrapRow {
        AfButton(tr(UiText.SAVE_CAPTION_PRESET), open, enabled = idle)
    }
    if (name.isNotEmpty()) {
        AfTextField(name, { name = it }, tr(UiText.CAPTION_PRESET_NAME))
        WrapRow {
            AfButton(tr(UiText.SAVE_TO_LIBRARY), {
                if (name.isNotBlank()) { model.saveCaptionPreset(name); name = "" }
            }, kind = ButtonKind.Primary, enabled = idle && name.isNotBlank())
            AfButton(tr(UiText.CANCEL), { name = "" })
        }
    }
}

@Composable
internal fun SaveBrandKitControls(recap: RecapV2, idle: Boolean, model: RecapModel, projectKey: String? = null, glass: Boolean = false) {
    var name by remember(projectKey) { mutableStateOf("") }
    val suggested = tr(UiText.BRAND_KIT_DEFAULT_NAME)
    if (glass) {
        // Save as Brand Kit… (briefcase) → an inner glass card with the name and Save to Library.
        if (name.isEmpty()) WrapRow { GlassButton(tr(UiText.SAVE_BRAND_KIT), { name = suggested }, enabled = idle, icon = AfIcons.Regular.Briefcase) }
        else InnerGlassCard(null, null, gap = 8.dp) {
            LibraryNameForm(name, { name = it }, tr(UiText.BRAND_KIT_NAME), idle, { model.saveBrandKit(name); name = "" }, { name = "" })
        }
        return
    }
    WrapRow { AfButton(tr(UiText.SAVE_BRAND_KIT), { name = suggested }, enabled = idle, icon = AfIcons.Regular.Briefcase) }
    if (name.isNotEmpty()) {
        AfTextField(name, { name = it }, tr(UiText.BRAND_KIT_NAME))
        WrapRow {
            AfButton(tr(UiText.SAVE_TO_LIBRARY), {
                if (name.isNotBlank()) { model.saveBrandKit(name); name = "" }
            }, kind = ButtonKind.Primary, enabled = idle && name.isNotBlank())
            AfButton(tr(UiText.CANCEL), { name = "" })
        }
    }
}

/** A Library name form: the label above a glass field, Save to Library (books, primary) and Cancel. */
@Composable
private fun LibraryNameForm(name: String, onName: (String) -> Unit, label: String, idle: Boolean, onSave: () -> Unit, onCancel: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AfText(label, muted = true, type = AfType.Caption)
        AfTextField(name, onName, label, Modifier.fillMaxWidth(), mono = false, glass = true)
    }
    WrapRow {
        GlassButton(tr(UiText.SAVE_TO_LIBRARY), { if (name.isNotBlank()) onSave() }, kind = ButtonKind.Primary,
            enabled = idle && name.isNotBlank(), icon = AfIcons.Regular.Book)
        GlassButton(tr(UiText.CANCEL), onCancel)
    }
}
