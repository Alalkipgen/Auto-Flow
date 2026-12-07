package io.github.alalkipgen.autoflow.ui.library

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.library.*
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import io.github.alalkipgen.autoflow.ui.quality.LexiconSuggestButton
import io.github.alalkipgen.autoflow.ui.quality.LexiconSuggestions
import io.github.alalkipgen.autoflow.ui.quality.LocalLexiconSuggestions
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcon
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.*

/**
 * The six Library sections in screen order: the filter chips after "All" (their names are the section labels), test
 * tags, and the colour and icon of their rows' tiles (also the empty row's tile).
 */
internal enum class LibrarySection(val chip: UiText, val tag: String, val colour: Color, val icon: ImageVector) {
    KITS(UiText.V3_LIBRARY_KITS, "library-kits", GlassColors.LibraryKits, AfIcons.Fill.Swatches),
    VOICES(UiText.V3_LIBRARY_VOICES, "library-voices", GlassColors.LibraryVoices, AfIcons.Fill.UserSound),
    LEXICON(UiText.V3_LIBRARY_LEXICON, "library-lexicon", GlassColors.LibraryVoices, AfIcons.Fill.Volume),
    MUSIC(UiText.V3_LIBRARY_MUSIC, "library-music", GlassColors.LibraryMusic, AfIcons.Fill.Music),
    FONTS(UiText.V3_LIBRARY_FONTS, "library-fonts", GlassColors.LibraryFonts, AfIcons.Fill.TextAa),
    PRESETS(UiText.V3_LIBRARY_PRESETS, "library-presets", GlassColors.LibraryPresets, AfIcons.Fill.Subtitles),
}

/**
 * Library (Exact UI v4 glass; UI clean-up 2): the title with one ⓘ (the copy rules of every section in a
 * dialog, instead of hint lines on the screen), filter chips ("All" + the six sections with their counts — a chip
 * shows only its section) and the sections, each its label (the chip's name; with one chip selected only a TalkBack
 * heading), a glass list tinted in the section colour (the lexicon a card of small rows) and its save action. "All"
 * skips an empty section that has nothing to tap (Voices, Pronunciation, Music, Fonts); Brand Kits and Presets stay
 * for their Save button, and a chip still shows its empty section with its empty row. An empty Library: no chips and
 * no ⓘ, every section with its label and empty row. [focusLexicon] (Settings →
 * Pronunciation) selects the Lexicon chip — in an empty Library it brings Lexicon into view. An open kit / preset name
 * draft survives filtering.
 */
@Composable
fun LibraryScreen(model: LibraryModel, modifier: Modifier = Modifier, focusLexicon: Boolean = false) {
    var filter by remember { mutableStateOf(if (focusLexicon) LibrarySection.LEXICON else null) }
    LaunchedEffect(focusLexicon) { if (focusLexicon) filter = LibrarySection.LEXICON }
    val lexicon = remember { BringIntoViewRequester() }
    // Nullable = closed; an empty editable name remains an open draft. Showing another section keeps it.
    var kitName by remember { mutableStateOf<String?>(null) }
    var presetName by remember { mutableStateOf<String?>(null) }
    val state by model.state.collectAsState()
    val library = state.library
    val counts = mapOf(LibrarySection.KITS to library.brandKits.size, LibrarySection.VOICES to library.voices.size,
        LibrarySection.LEXICON to library.lexicon.size, LibrarySection.MUSIC to library.music.size,
        LibrarySection.FONTS to library.fonts.size, LibrarySection.PRESETS to library.presets.size)
    // An empty Library shows every section (with its label) and no chips, whatever chip was selected.
    val empty = counts.values.all { it == 0 }
    // "All" skips an empty section without a save action; Brand Kits and Presets keep their Save button.
    fun shown(section: LibrarySection) = empty || filter == section ||
        (filter == null && (counts.getValue(section) > 0 || section == LibrarySection.KITS || section == LibrarySection.PRESETS))
    val names = LibrarySection.entries.associateWith { tr(it.chip) }
    fun label(section: LibrarySection) = names.getValue(section).takeIf { empty || filter == null }
    LaunchedEffect(focusLexicon, empty) { if (focusLexicon && empty) { withFrameNanos { }; lexicon.bringIntoView() } }
    // Saving the first kit / preset from an empty Library shows All (not a chip picked before, e.g. by focusLexicon).
    fun saved() { if (empty) filter = null }
    // No background of its own: the shell's ambient shows through the glass lists (DESIGN.md).
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        GlassScrollColumn(Modifier.widthIn(max = AfSize.ContentMax).fillMaxSize().imePadding().testTag("library-content"),
            PaddingValues(screenPadding), Arrangement.spacedBy(GlassShapes.SectionGap), rememberScrollState()) {
            Row(Modifier.fillMaxWidth().testTag("library-header"), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AfSpace.S)) {
                AfText(tr(UiText.LIBRARY), Modifier.weight(1f).testTag("library-heading"), type = AfType.ScreenTitle)
                if (!empty) LibraryInfo()
            }
            (state.health as? LibraryHealth.Damaged)?.let { LibraryDamagedCard(it, model) }
            val sections = LibrarySection.entries
            if (!empty) {
                val chips = listOf(FilterChipItem(tr(UiText.PROJECTS_FILTER_ALL), counts.values.sum())) +
                    sections.map { FilterChipItem(tr(it.chip), counts.getValue(it)) }
                FilterChipRow(chips, filter?.let { it.ordinal + 1 } ?: 0, { i -> filter = sections.getOrNull(i - 1) },
                    Modifier.testTag("library-categories"), glass = true)
            }
            if (shown(LibrarySection.KITS)) BrandKitsSection(library.brandKits, model, label(LibrarySection.KITS), kitName, ::saved) {
                kitName = it
            }
            if (shown(LibrarySection.VOICES)) VoicesSection(library.voices, model, label(LibrarySection.VOICES))
            if (shown(LibrarySection.LEXICON)) {
                LexiconSection(library.lexicon, state, model, label(LibrarySection.LEXICON), Modifier.bringIntoViewRequester(lexicon))
            }
            if (shown(LibrarySection.MUSIC)) MusicSection(library.music, model, label(LibrarySection.MUSIC))
            if (shown(LibrarySection.FONTS)) FontsSection(library.fonts, model, label(LibrarySection.FONTS))
            if (shown(LibrarySection.PRESETS)) PresetsSection(library.presets, model, label(LibrarySection.PRESETS), presetName, ::saved) {
                presetName = it
            }
            state.message?.let {
                AfText(My.breakSyllables(state.notice?.text(LocalUiLanguage.current) ?: it),
                    Modifier.testTag("library-notice"), color = if (state.messageOk) AutoFlowColors.Green else AutoFlowColors.Amber)
            }
        }
    }
}

/** The Library file cannot be read: what that means and the two ways out; nothing changes until the user picks one. */
@Composable
private fun LibraryDamagedCard(damaged: LibraryHealth.Damaged, model: LibraryModel) {
    Column(Modifier.fillMaxWidth().testTag("library-damaged"), verticalArrangement = Arrangement.spacedBy(GlassShapes.InSection)) {
        val text = tr(UiText.LIBRARY_DAMAGED) + if (damaged.backupAvailable) "" else " " + tr(UiText.LIBRARY_DAMAGED_NO_BACKUP)
        GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(text), AutoFlowColors.Amber)
        WrapRow {
            if (damaged.backupAvailable) GlassButton(tr(UiText.LIBRARY_RESTORE_BACKUP), model::restoreBackup,
                Modifier.testTag("library-restore-backup"), kind = ButtonKind.Primary)
            GlassButton(tr(UiText.LIBRARY_START_NEW), model::startNewLibrary, Modifier.testTag("library-start-new"))
        }
    }
}

/**
 * A section: its [label] (14 sp bold, a heading) and, 8 dp apart, its list and actions. Without a label (one chip
 * selected: the chip names it) the section is a TalkBack heading with its name — nothing drawn.
 */
@Composable
private fun Section(section: LibrarySection, label: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val name = tr(section.chip)
    Column(modifier.fillMaxWidth().testTag(section.tag).then(if (label == null) Modifier.semantics { heading(); contentDescription = name }
        else Modifier), verticalArrangement = Arrangement.spacedBy(GlassShapes.InSection)) {
        label?.let { GlassSectionHeader(it, Modifier.semantics(mergeDescendants = true) { heading() }) }
        content()
    }
}

/**
 * An empty section: one small flat glass row (radius 14, White .04 fill, 1 dp White .08 border, padding 12 × 10, gap
 * 10) — the section's 28 dp tile at opacity .6 and its empty [text] (Caption, Muted, wraps).
 */
@Composable
private fun EmptyRow(section: LibrarySection, text: UiText) {
    val shape = GlassShapes.EmptyRow
    Row(Modifier.fillMaxWidth().testTag("library-empty-${section.tag.removePrefix("library-")}").clip(shape)
        .background(GlassColors.EmptyRowFill).border(1.dp, GlassColors.EmptyRowBorder, shape)
        .padding(horizontal = GlassShapes.EmptyRowPadX, vertical = GlassShapes.EmptyRowPadY),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GlassShapes.EmptyRowGap)) {
        SoftTile(section.icon, section.colour, Modifier.alpha(GlassColors.EmptyTileAlpha), size = GlassShapes.EmptyTile)
        Hint(tr(text), Modifier.weight(1f))
    }
}

/** A Muted caption (empty texts, the lexicon's "… more"). */
@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) =
    AfText(My.breakSyllables(text), modifier, color = AutoFlowColors.Muted, type = AfType.Caption)

/** A full-width Secondary save action with the `plus` icon, under the section's list. */
@Composable
private fun SaveAction(text: String, onClick: () -> Unit) =
    GlassButton(text, onClick, Modifier.fillMaxWidth(), icon = AfIcons.Regular.Plus)

/** The open name draft under its save action: the name field, then Save (needs a name) and Cancel. */
@Composable
private fun NameDraft(name: String, placeholder: String, onName: (String?) -> Unit, onSave: (String) -> Unit) {
    AfTextField(name, { onName(it) }, placeholder)
    WrapRow {
        GlassButton(tr(UiText.SAVE), { onSave(name); onName(null) }, kind = ButtonKind.Primary, enabled = name.isNotBlank())
        GlassButton(tr(UiText.CANCEL), { onName(null) })
    }
}

/** The row's small Secondary action (Apply / Copy to project). */
@Composable
private fun RowAction(text: String, onClick: () -> Unit, tag: String) =
    GlassButton(text, onClick, Modifier.testTag(tag), small = true)

@Composable
private fun BrandKitsSection(items: List<BrandKit>, model: LibraryModel, label: String?, newName: String?, onSaved: () -> Unit,
    onName: (String?) -> Unit) {
    val defaultName = tr(UiText.V3_LIBRARY_DEFAULT_KIT)
    Section(LibrarySection.KITS, label) {
        if (items.isNotEmpty()) GlassList(items, GlassColors.LibraryKits, { it.id }) { kit ->
            val tag = "library-kit-${kit.id}"
            val apply = { model.applyBrandKit(kit.id); Unit }
            CardRemoval(tag, UiText.CARD_DELETE, tr(UiText.LIBRARY_DELETE_KIT, "name" to kit.name),
                UiText.LIBRARY_DELETE_KEEPS_STYLE, { { model.deleteBrandKit(kit.id) } }, apply, name = kit.name,
                caption = tr(UiText.V3_LIBRARY_KITS), leading = { KitBadge(kit, model, GlassShapes.DialogTile) }) { context ->
                // What the kit holds, not its file names; the watermark itself is the row's picture.
                val parts = listOfNotNull(tr(UiText.LIBRARY_CAPTION_SAVED).takeIf { kit.captionStyle != null },
                    tr(UiText.LIBRARY_WATERMARK).takeIf { kit.watermark != null })
                GlassListRow(kit.name, Modifier.testTag(tag).then(context), parts.joinToString(" · ").ifEmpty { null },
                    leading = { KitBadge(kit, model) }) { RowAction(tr(UiText.APPLY), apply, "library-apply-kit-${kit.id}") }
            }
        }
        SaveAction(tr(UiText.LIBRARY_SAVE_KIT)) { onName(defaultName) }
        if (newName != null) NameDraft(newName, tr(UiText.LIBRARY_KIT_NAME), onName) { model.saveBrandKit(it); onSaved() }
        // "Use the button above": the empty row sits under the save action.
        if (items.isEmpty()) EmptyRow(LibrarySection.KITS, UiText.LIBRARY_KITS_EMPTY)
    }
}

/** The swatch's corner radius at its 34 dp row size ([GlassShapes.Tile]). */
private val SwatchRadius = 11.dp

/** `#RRGGBB` → a colour; anything else is skipped. */
private fun kitColour(hex: String): Color? =
    hex.trim().removePrefix("#").takeIf { it.length == 6 }?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }

/**
 * A Brand Kit's swatch (34 dp in its row, 44 in the delete dialog): its colours as equal vertical stripes (radius 11 at
 * 34 dp, scaled with the size; 1 dp White .18 border; the colour list as its description); a kit without colours shows
 * the `swatches` tile.
 */
@Composable
private fun KitSwatch(colours: List<String>, size: Dp = GlassShapes.ListTile) {
    val parsed = colours.mapNotNull(::kitColour)
    if (parsed.isEmpty()) return SoftTile(AfIcons.Fill.Swatches, GlassColors.LibraryKits, size = size)
    val label = tr(UiText.LIBRARY_COLOURS, "joinToString" to colours.joinToString())
    val shape = if (size == GlassShapes.ListTile) GlassShapes.Tile else RoundedCornerShape(SwatchRadius * (size / GlassShapes.ListTile))
    Row(Modifier.size(size).clip(shape).border(AutoFlowShapes.Border, GlassColors.SwatchBorder, shape)
        .semantics { contentDescription = label }.testTag("library-kit-swatch")) {
        parsed.forEach { Box(Modifier.weight(1f).fillMaxHeight().background(it)) }
    }
}

/**
 * A Brand Kit's picture: its watermark (or logo) image, fitted with a small inset on a 34 dp (44 in the delete
 * dialog) tile in the kit's first colour (else a faint glass fill), 1 dp White .18 border, tag `library-kit-watermark`;
 * the colour [KitSwatch] when the kit has no image or it cannot be read.
 */
@Composable
private fun KitBadge(kit: BrandKit, model: LibraryModel, size: Dp = GlassShapes.ListTile) {
    val file = kit.watermark ?: kit.logo
    val image = remember(file) { file?.let { f -> model.assetBytes(f)?.let { runCatching { decodeImage(it) }.getOrNull() } } }
        ?: return KitSwatch(kit.colours, size)
    val shape = if (size == GlassShapes.ListTile) GlassShapes.Tile else RoundedCornerShape(SwatchRadius * (size / GlassShapes.ListTile))
    Box(Modifier.size(size).testTag("library-kit-watermark").clip(shape)
        .background(kit.colours.firstNotNullOfOrNull(::kitColour) ?: GlassColors.EmptyRowFill)
        .border(AutoFlowShapes.Border, GlassColors.SwatchBorder, shape).padding(size / 10),
        contentAlignment = Alignment.Center) {
        Image(image, tr(UiText.LIBRARY_WATERMARK), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    }
}

/**
 * The Library's ⓘ: what Apply and Copy do — the general copy rule, then one paragraph per section that has a
 * rule (Brand Kits, Pronunciation, Music, Fonts), in place of the hint lines the screen showed before.
 */
@Composable
private fun LibraryInfo() {
    val apply = tr(UiText.APPLY)
    GlassInfoButton(tr(UiText.LIBRARY), Modifier.testTag("library-info")) {
        InfoParagraph(tr(UiText.LIBRARY_COPY_HINT, "APPLY" to apply))
        InfoParagraph(tr(UiText.V3_LIBRARY_KIT_SCOPE), tr(UiText.V3_LIBRARY_KITS))
        InfoParagraph(tr(UiText.LIBRARY_LEXICON_HINT), tr(UiText.V3_LIBRARY_LEXICON))
        InfoParagraph(tr(UiText.V3_LIBRARY_MUSIC_COPY_HINT), tr(UiText.V3_LIBRARY_MUSIC))
        InfoParagraph(tr(UiText.V3_LIBRARY_FONT_COPY_HINT, "APPLY" to apply), tr(UiText.V3_LIBRARY_FONTS))
    }
}

/**
 * The voice cards: each row = the character's name, "Nilar · Edge · Calm · Slower" (the style and speed
 * only when set) and Apply; a long press / right click deletes it (projects that use it keep their voice).
 */
@Composable
private fun VoicesSection(items: List<SavedVoice>, model: LibraryModel, label: String?) {
    val edge = remember(model) { model.edgeVoices() }
    Section(LibrarySection.VOICES, label) {
        if (items.isEmpty()) EmptyRow(LibrarySection.VOICES, UiText.LIBRARY_VOICES_EMPTY)
        else GlassList(items, GlassColors.LibraryVoices, { it.id }) { voice ->
            val tag = "library-voice-${voice.id}"
            val apply = { model.applyVoice(voice.id) }
            CardRemoval(tag, UiText.CARD_DELETE, tr(UiText.LIBRARY_DELETE_KIT, "name" to voice.name), UiText.LIBRARY_DELETE_VOICE_KEEPS,
                { { model.deleteVoice(voice.id) } }, apply, name = voice.name, caption = tr(UiText.V3_LIBRARY_VOICES),
                leading = { SoftTile(AfIcons.Fill.UserSound, GlassColors.LibraryVoices, size = GlassShapes.DialogTile) }) { context ->
                GlassListRow(voice.name, Modifier.testTag(tag).then(context), io.github.alalkipgen.autoflow.ui.voice.cardSummary(voice, edge),
                    leading = { SoftTile(AfIcons.Fill.UserSound, GlassColors.LibraryVoices, size = GlassShapes.ListTile) }) {
                    RowAction(tr(UiText.APPLY), apply, "library-apply-voice-${voice.id}")
                }
            }
        }
    }
}

/**
 * The Lexicon section. With ✨ Suggest pronunciations its button comes first —
 * shown while the open project has words to suggest — and suggested entries are listed first, each with the Suggested
 * pill and Confirm / Edit / Reject.
 */
@Composable
private fun LexiconSection(items: List<LexiconEntry>, state: LibraryUiState, model: LibraryModel, label: String?, modifier: Modifier,
    suggestions: LexiconSuggestions? = LocalLexiconSuggestions.current) {
    if (suggestions != null) LaunchedEffect(suggestions) { model.refresh() }
    Section(LibrarySection.LEXICON, label, modifier) {
        if (suggestions != null) {
            val plan = remember(items, state.speechTexts, state.transcriptTexts) {
                suggestions.plan(state.speechTexts, state.transcriptTexts, Lexicon(items))
            }
            LexiconSuggestButton(suggestions, plan, model::refresh)
        }
        if (items.isEmpty()) EmptyRow(LibrarySection.LEXICON, UiText.LIBRARY_LEXICON_EMPTY)
        else LexiconCard(items.withIndex().sortedBy { it.value.suggested != true }.take(10), state.lexiconChanged, model)
        if (items.size > 10) Hint(tr(UiText.LIBRARY_MORE, "size10" to (items.size - 10)), Modifier.testTag("library-lexicon-more"))
    }
}

/**
 * The lexicon: one glass card (padding 10, Voices tint .16) of small rows (radius 10, White .04, padding 6 × 4, gap
 * 6): the written form on one line in an 84 dp column (the full form as its description), a Muted `arrow-right`, the
 * spoken form in lavender (wraps). With larger text the column grows to the widest written form, at most 84 dp × the
 * font scale, so the spoken forms keep their room. Under each row: the "Also inside words" switch
 * and, for an entry saved before Lexicon matching whose matches in the open project changed, the "Matches changed" mark with
 * Keep whole words. Either choice saves the entry and removes the mark.
 */
@Composable
private fun LexiconCard(shown: List<IndexedValue<LexiconEntry>>, changed: Set<Int>, model: LibraryModel) {
    val items = shown.map { it.value }
    var editing by remember { mutableStateOf<Int?>(null) }
    var draft by remember { mutableStateOf("") }
    val density = LocalDensity.current
    val style = afTextStyle(AutoFlowColors.Text, AfType.RowTitle.size, AfType.RowTitle.weight, LocalUiFontFamily.current,
        AfType.RowTitle.numbers)
    val measurer = rememberTextMeasurer()
    val widest = remember(items, style, density) { items.maxOfOrNull { measurer.measure(it.written, style).size.width } ?: 0 }
    val written = with(density) { minOf(GlassShapes.LexiconWritten * fontScale, maxOf(GlassShapes.LexiconWritten, (widest + 1).toDp())) }
    GlassCard(Modifier.testTag("library-lexicon-card"), tint = GlassColors.LibraryVoices, tintAlpha = GlassColors.TintLexicon,
        padding = PaddingValues(GlassShapes.LexiconPadding), gap = GlassShapes.LexiconGap) {
        shown.forEach { (i, entry) ->
            Column(verticalArrangement = Arrangement.spacedBy(AfSpace.Xs)) {
            Row(Modifier.fillMaxWidth().clip(GlassShapes.LexiconRow).background(GlassColors.LexiconRowFill)
                .padding(horizontal = GlassShapes.LexiconGap, vertical = AfSpace.Xs).testTag("library-lexicon-$i"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GlassShapes.LexiconGap)) {
                AfText(entry.written, Modifier.width(written).semantics { contentDescription = entry.written }, type = AfType.RowTitle,
                    maxLines = 1, ellipsis = true)
                // arrow-right = Phosphor arrow-left mirrored (as in the owner's image).
                Box(Modifier.width(AfSize.IconSmall), contentAlignment = Alignment.Center) {
                    AfIcon(AfIcons.Regular.Back, Modifier.graphicsLayer { scaleX = -1f }, tint = AutoFlowColors.Muted, size = 14.dp)
                }
                AfText(My.breakSyllables(entry.spoken), Modifier.weight(1f), color = GlassColors.LexiconSpoken, type = AfType.Body)
            }
            if (entry.suggested == true) {
                if (editing == i) GlassFieldRow({ GlassTextField(draft, { draft = it }, entry.spoken, Modifier.fillMaxWidth().testTag("library-lexicon-field-$i"), mono = false) }, {
                    GlassButton(tr(UiText.SAVE), { model.editLexicon(i, draft); editing = null }, Modifier.testTag("library-lexicon-save-$i"),
                        kind = ButtonKind.Primary, enabled = draft.isNotBlank(), small = true)
                    GlassButton(tr(UiText.CANCEL), { editing = null }, Modifier.testTag("library-lexicon-cancel-$i"), small = true)
                })
                else FlowRow(Modifier.fillMaxWidth().testTag("library-lexicon-suggested-$i"),
                    horizontalArrangement = Arrangement.spacedBy(AfSpace.S), verticalArrangement = Arrangement.spacedBy(AfSpace.Xs)) {
                    GlassPill(tr(UiText.SUGGESTED), Modifier.align(Alignment.CenterVertically))
                    GlassButton(tr(UiText.LEX_CONFIRM), { model.confirmLexicon(i) }, Modifier.testTag("library-lexicon-confirm-$i"),
                        kind = ButtonKind.Primary, icon = AfIcons.Regular.Check, small = true)
                    GlassButton(tr(UiText.EDIT), { draft = entry.spoken; editing = i }, Modifier.testTag("library-lexicon-edit-$i"),
                        icon = AfIcons.Regular.PencilLine, small = true)
                    GlassButton(tr(UiText.LEX_REJECT), { model.rejectLexicon(i) }, Modifier.testTag("library-lexicon-reject-$i"),
                        icon = AfIcons.Regular.Close, small = true)
                }
            } else GlassSwitchRow(tr(UiText.LEX_INSIDE), entry.inside == true, { model.setLexiconInside(i, it) }, Modifier.testTag("library-lexicon-inside-$i"))
            if (i in changed) FlowRow(Modifier.fillMaxWidth().testTag("library-lexicon-changed-$i"),
                horizontalArrangement = Arrangement.spacedBy(AfSpace.S), verticalArrangement = Arrangement.spacedBy(AfSpace.Xs)) {
                GlassPill(tr(UiText.LEX_CHANGED), Modifier.align(Alignment.CenterVertically))
                GlassButton(tr(UiText.LEX_KEEP), { model.setLexiconInside(i, false) }, Modifier.testTag("library-lexicon-keep-$i"))
            }
            }
        }
    }
}

@Composable
private fun MusicSection(items: List<MusicItem>, model: LibraryModel, label: String?) {
    Section(LibrarySection.MUSIC, label) {
        if (items.isEmpty()) EmptyRow(LibrarySection.MUSIC, UiText.LIBRARY_MUSIC_EMPTY)
        else GlassList(items, GlassColors.LibraryMusic, { it.id }) { music ->
            // The duration as m:ss, like a thumbnail's badge; none when unknown.
            GlassListRow(music.name, Modifier.testTag("library-music-${music.id}"), music.durationMs.takeIf { it > 0 }?.let(::durationLabel),
                leading = { SoftTile(AfIcons.Fill.Music, GlassColors.LibraryMusic, size = GlassShapes.ListTile) }) {
                RowAction(tr(UiText.V3_LIBRARY_COPY_PROJECT), { model.applyMusicAsBgm(music.id) }, "library-copy-music-${music.id}")
            }
        }
    }
}

@Composable
private fun FontsSection(items: List<FontItem>, model: LibraryModel, label: String?) {
    Section(LibrarySection.FONTS, label) {
        if (items.isEmpty()) EmptyRow(LibrarySection.FONTS, UiText.LIBRARY_FONTS_EMPTY)
        else GlassList(items, GlassColors.LibraryFonts, { it.id }) { font ->
            GlassListRow(font.name, Modifier.testTag("library-font-${font.id}"),
                leading = { SoftTile(AfIcons.Fill.TextAa, GlassColors.LibraryFonts, size = GlassShapes.ListTile) }) {
                RowAction(tr(UiText.APPLY), { model.applyFont(font.id) }, "library-apply-font-${font.id}")
            }
        }
    }
}

/** A preset kind's row tile icon and its label (instead of the enum name). */
private fun PresetKind.icon(): ImageVector = when (this) {
    PresetKind.CAPTION -> AfIcons.Fill.Subtitles
    PresetKind.STYLE -> AfIcons.Fill.Palette
    PresetKind.EXPORT -> AfIcons.Fill.Film
}
private fun PresetKind.label(): UiText = when (this) {
    PresetKind.CAPTION -> UiText.V3_STYLE_CAPTIONS
    PresetKind.STYLE -> UiText.STYLE
    PresetKind.EXPORT -> UiText.EXPORT
}

@Composable
private fun PresetsSection(items: List<Preset>, model: LibraryModel, label: String?, name: String?, onSaved: () -> Unit,
    onName: (String?) -> Unit) {
    val defaultName = tr(UiText.V3_LIBRARY_DEFAULT_PRESET)
    Section(LibrarySection.PRESETS, label) {
        if (items.isEmpty()) EmptyRow(LibrarySection.PRESETS, UiText.LIBRARY_PRESETS_EMPTY)
        else GlassList(items, GlassColors.LibraryPresets, { it.id }) { preset ->
            val tag = "library-preset-${preset.id}"
            val supported = preset.kind == PresetKind.CAPTION
            val apply = { model.applyPreset(preset.id) }
            CardRemoval(tag, UiText.CARD_DELETE, tr(UiText.LIBRARY_DELETE_KIT, "name" to preset.name),
                UiText.LIBRARY_DELETE_KEEPS_STYLE, { { model.deletePreset(preset.id) } }, apply.takeIf { supported }, name = preset.name,
                caption = tr(UiText.V3_LIBRARY_PRESETS),
                leading = { SoftTile(preset.kind.icon(), GlassColors.LibraryPresets, size = GlassShapes.DialogTile) }) { context ->
                GlassListRow(preset.name, Modifier.testTag(tag).then(context), tr(preset.kind.label()),
                    leading = { SoftTile(preset.kind.icon(), GlassColors.LibraryPresets, size = GlassShapes.ListTile) }) {
                    // Style / export presets cannot be applied here yet: the Planned chip says so (no extra note).
                    if (supported) RowAction(tr(UiText.APPLY), apply, "library-apply-preset-${preset.id}")
                    else StatusChip(StudioStatus.PLANNED)
                }
            }
        }
        SaveAction(tr(UiText.LIBRARY_SAVE_PRESET)) { onName(defaultName) }
        if (name != null) NameDraft(name, tr(UiText.LIBRARY_PRESET_NAME), onName) { model.saveCaptionPreset(it); onSaved() }
    }
}
