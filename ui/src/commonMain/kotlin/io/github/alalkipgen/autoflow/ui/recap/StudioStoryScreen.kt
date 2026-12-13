package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.workflow.Blocker
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.storyboard.text
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.GlassColors

/** Story uses the same native block inspector as Voice; only its route/actions differ. */
@Composable
internal fun StudioStoryScreen(model: RecapModel, windowWidthDp: Float, navigation: RecapNavigation?) {
    val state by model.state.collectAsState()
    val open by model.previewSource.projects.collectAsState()
    val recap = state.recap ?: return
    if (open?.dir != state.projectDir || open?.project?.recap != recap) return
    val rows = remember(state) { voiceBlockViews(state, model.smartFit) }
    var selectedId by remember(state.projectDir) { mutableStateOf<String?>(null) }
    // A pre-flight finding's line opens that block here.
    val pending by model.pendingBlock.collectAsState()
    LaunchedEffect(pending, rows) { pending?.takeIf { id -> rows.any { it.block.id == id } }?.let { selectedId = it; model.tookBlock(it) } }
    var playing by remember(state.projectDir) { mutableStateOf<String?>(null) }
    val detail = rows.firstOrNull { it.block.id == selectedId }
    val wide = windowWidthDp >= 840f
    val idle = !state.busy && state.recording == null
    val gate = RecapRulesV2.canApproveScript(recap, state.story)
    val approved = recap.storyApproved && gate.allowed
    val back = { if (detail != null) selectedId = null else navigation?.back?.invoke(); Unit }
    navigation?.handleBack?.invoke(detail != null, back)
    // Same targets as the detail ← / → buttons; from the list, → opens the first block.
    BlockShortcuts(
        previous = detail?.let { d -> rows.getOrNull(d.index - 1) }?.takeIf { state.recording == null }
            ?.let { p -> { selectedId = p.block.id } },
        next = (if (detail == null) rows.firstOrNull() else rows.getOrNull(detail.index + 1))?.takeIf { state.recording == null }
            ?.let { n -> { selectedId = n.block.id } },
    )
    // Lint on each block's text and its speech (after the Lexicon), with its scene's budget as the time it has;
    // never on a film moment, which is not spoken.
    val lintChecks = io.github.alalkipgen.autoflow.ui.quality.LocalLintChecks.current
    val lint = remember(rows, state.lexicon, lintChecks, state.story?.prompts, state.story?.rate) {
        lintChecks?.check(rows.filter { !it.block.film }.map { r -> io.github.alalkipgen.autoflow.core.text.LintLine(r.block.id, r.block.textMy,
            io.github.alalkipgen.autoflow.core.recap.SpokenText.of(r.block, state.lexicon),
            io.github.alalkipgen.autoflow.core.recap.RecapFit.budgetMs(r.fit.sceneMs, r.fit.leadMs) / 1000.0) },
            // A story written with the v2 rules is reported speech, so L9 checks its quote marks.
            io.github.alalkipgen.autoflow.core.text.LintOptions(numbersAsWords = state.lexicon.numbers != null,
                reportedSpeech = state.story?.prompts == io.github.alalkipgen.autoflow.ai.prompts.PromptsV2.VERSION,
                // Too long at the Voice pace the story was written for, the same rate ✨ Write script asked.
                maxSyllablesPerSecond = state.story?.rate)).orEmpty()
    }
    var onlyLint by remember(state.projectDir) { mutableStateOf(false) }
    val blocks: @Composable () -> Unit = {
        AfText(tr(UiText.BLOCKS), size = 14.sp, bold = true)
        if (lintChecks != null) WrapRow {
            io.github.alalkipgen.autoflow.ui.quality.LintOnlyChip(onlyLint, lint.size, { onlyLint = !onlyLint }, "story-lint-only")
            // Display findings fix the block text, speech-only ones its "Speak as".
            lintChecks.fixes?.let { fixes ->
                val asks = remember(rows, lint) { rows.mapNotNull { r -> io.github.alalkipgen.autoflow.ui.quality.LintFixes.ask(r.block.id, r.index + 1, lint[r.block.id],
                    r.block.textMy, r.block.speakMy?.takeIf { it.isNotBlank() } ?: r.block.textMy) } }
                io.github.alalkipgen.autoflow.ui.quality.LintFixButton(fixes, "story:${state.projectDir}", asks, idle, "story-fix-ai") { fix ->
                    val b = rows.firstOrNull { it.block.id == fix.id }?.block
                    val now = if (fix.speech) b?.speakMy?.takeIf { it.isNotBlank() } ?: b?.textMy else b?.textMy
                    if (b == null || now != fix.old) false else {
                        model.blockEditor.edit(b.id)
                        if (fix.speech) model.blockEditor.save(b.textMy, fix.new) else model.blockEditor.save(fix.new, b.speakMy.orEmpty())
                    }
                }
            }
        }
        // No blocks yet: the 30 dp duotone note-pencil box with the hint.
        if (rows.isEmpty()) RecapEmptyBox(AfIcons.Duotone.NotePencil, GlassColors.RecapLavender, tr(UiText.WRITE_STORY_FIRST), size = 30.dp)
        val link = LocalTopPreviewLink.current
        rows.filter { !onlyLint || it.block.id in lint }.forEach { row -> key(row.block.id) {
            BlockCard(row.index + 1, row.block.clips.joinToString(" · ") {
                "${RecapModel.clock(it.inMs)}–${RecapModel.clock(it.outMs)}"
            }, row.block.textMy, row.status, { selectedId = row.block.id },
                Modifier.testTag("block-select-${row.index}"), selected = detail?.block?.id == row.block.id, deltaMs = row.deltaMs,
                thumbnail = { row.block.clips.firstOrNull()?.let {
                    BlockPreviewThumb(model, state, row.index, row.block.id, it.inMs, it.outMs)
                } }, playing = link?.attached == true && link.playing && link.blockId == row.block.id) {
                TakeVoiceLabel(recap.takeFor(row.block.id), recap.voiceLock, glass = true)
                state.takeFiles[row.index]?.takeIf { row.voiced }?.let { file ->
                    AudioPlayButton(file, playing == row.block.id, { playing = if (playing == row.block.id) null else row.block.id }, glass = true)
                }
                val b = row.block
                // Display fixes change the block text; speech fixes go to "Speak as" (captions keep the text).
                io.github.alalkipgen.autoflow.ui.quality.LintPill(lint[b.id], "story-lint-${b.id}", fix = { f ->
                    if (!idle) null
                    else if (f.field == io.github.alalkipgen.autoflow.core.text.LintField.DISPLAY) f.apply(b.textMy)
                    else io.github.alalkipgen.autoflow.ui.quality.lintFixIn(b.speakMy?.takeIf { it.isNotBlank() } ?: b.textMy,
                        io.github.alalkipgen.autoflow.core.recap.SpokenText.of(b, state.lexicon), f)
                }, apply = { f, text ->
                    model.blockEditor.edit(b.id)
                    if (f.field == io.github.alalkipgen.autoflow.core.text.LintField.DISPLAY) model.blockEditor.save(text, b.speakMy.orEmpty())
                    else model.blockEditor.save(b.textMy, text)
                }, note = { f -> UiText.RECAP_SHORTEN_LINT.takeIf { f.rule == io.github.alalkipgen.autoflow.core.text.LintRule.TOO_LONG && model.shorten.available } })
            }
        } }
    }
    val diagnostics = remember(state.projectDir) { mutableStateOf(false) }
    val diagnosticsAction = diagnosticsAction(model, state, diagnostics)
    Column(Modifier.fillMaxSize().background(AutoFlowColors.Background)) {
        navigation?.let { ProjectTopBar(open?.project?.name.orEmpty(), 2, tr(UiText.STORY), back,
            steps = recapStepLabels(), options = listOfNotNull(StudioAction(tr(UiText.CLASSIC_RECAP), it.classic, tag = "classic-recap",
                icon = AfIcons.Regular.Swap), diagnosticsAction.takeIf { !wide })) }
        RecapForegroundCards(model, state, glass = true)
        TopPreviewHost(model, state, !wide, Modifier.weight(1f)) {
            ProjectPanes(windowWidthDp, list = {
                Column(Modifier.fillMaxSize().paneScroll(rememberScrollState()).testTag("story-list"),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) { blocks() }
            }, editor = {
                val scroll = key(state.projectDir, detail?.block?.id) { rememberScrollState() }
                // The padding inside the scroll viewport (GlassScrollColumn): the inline glass Re-voice button ends the
                // page, and its 48 dp target must count as on screen or "scroll to" it never finishes.
                GlassScrollColumn(Modifier.fillMaxSize().testTag("story-content"), PaddingValues(14.dp), Arrangement.spacedBy(12.dp), scroll) {
                    // Phone / narrow window: the top preview, at the open block, instead of a ▶ preview page.
                    if (!wide) RecapTopPreview(model, diagnostics, blockId = detail?.block?.id)
                    // The busy strip and the message callout, as on Source.
                    if (state.job != null && state.scriptRunId == null) state.job?.let {
                        RecapBusyStrip(state.jobNotice?.text(LocalUiLanguage.current) ?: it, state.progress)
                    }
                    state.message?.let { RecapMessage(state.notice?.text(LocalUiLanguage.current) ?: it, state.messageOk) }
                    // The approve gate as a Muted info row; not while Blocks is empty and it would only repeat "Write the
                    // story first" — every other blocker still shows.
                    gate.blockers.firstOrNull()?.takeUnless { rows.isEmpty() && it == Blocker.NO_SCRIPT }?.let {
                        GlassFact(AfIcons.Fill.Info, My.breakSyllables(it.text(LocalUiLanguage.current)), colour = AutoFlowColors.Muted, caption = true)
                    }
                    // Watch Mode's Beats card (opt-in) before the script, which waits for the approved beats.
                    if (detail == null) WatchBeatsCard(open, idle)
                    // Shorts ideas under the approved beats.
                    if (detail == null) ShortsIdeasCard(open)
                    if (wide || (detail == null && rows.isEmpty())) ScriptCard(model, state, recap, studioOptions = true, pinnedRun = true)
                    if (detail == null) {
                        if (wide) AfText(tr(UiText.V3_SELECT_BLOCK), muted = true) else {
                            blocks()
                            if (rows.isNotEmpty()) ScriptCard(model, state, recap, studioOptions = true, pinnedRun = true)
                        }
                    } else key(detail.block.id) {
                        if (navigation == null) AfButton(tr(UiText.BACK), back, icon = AfIcons.Regular.Back)
                        StudioVoiceDetail(model, state, detail, rows, false, showPreview = false) { selectedId = it }
                        StudioBlockVoiceAction(model, state, detail, inline = true)
                    }
                }
            }, preview = {
                Column(Modifier.fillMaxSize().paneScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    RecapTimelinePreview(model, blockId = detail?.block?.id, studio = true)
                    ExactFrameCard(model)
                    // UI clean-up 5: the keys behind one ⌨ button at the end of the pane, not a caption line.
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        ShortcutsButton(tr(UiText.V3_SHORTCUTS_HINT), Modifier.testTag("shortcuts-hint"))
                    }
                }
            }, previewPage = false)
        }
        StickyActionBar(
            if (approved && navigation != null) StudioAction(tr(UiText.NEXT_STEP, "step" to tr(UiText.VOICE)),
                navigation.next, idle, "recap-next", trailingIcon = AfIcons.Regular.ArrowRight)
            else StudioAction(tr(UiText.V3_APPROVE_STORY), { model.approveScript() },
                idle && gate.allowed && !approved, "story-approve", AfIcons.Regular.Check),
            navigation?.let { StudioAction(tr(if (detail != null) UiText.BACK else UiText.PREVIOUS_STEP), back, idle, "recap-back",
                AfIcons.Regular.Back) },
            if (approved) tr(UiText.APPROVED) else null, glass = true)
    }
}