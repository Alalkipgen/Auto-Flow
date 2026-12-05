package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.platform.SecretNames
import io.github.alalkipgen.autoflow.ui.quality.grouped
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.ai.registry.AiService
import io.github.alalkipgen.autoflow.core.model.Ratio
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.ui.components.AfCard
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.GlassInfoButton
import io.github.alalkipgen.autoflow.ui.components.InfoParagraph
import io.github.alalkipgen.autoflow.ui.components.AudioPlayButton
import io.github.alalkipgen.autoflow.ui.components.BesideOrUnder
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.GlassButton
import io.github.alalkipgen.autoflow.ui.components.GlassCallout
import io.github.alalkipgen.autoflow.ui.components.GlassCard
import io.github.alalkipgen.autoflow.ui.components.GlassCardHeader
import io.github.alalkipgen.autoflow.ui.components.GlassChoiceRow
import io.github.alalkipgen.autoflow.ui.components.GlassCollapsible
import io.github.alalkipgen.autoflow.ui.components.GlassDialog
import io.github.alalkipgen.autoflow.ui.components.GlassDialogAction
import io.github.alalkipgen.autoflow.ui.components.GlassDialogButtons
import io.github.alalkipgen.autoflow.ui.components.GlassEmptyRow
import io.github.alalkipgen.autoflow.ui.components.GlassEqualButtons
import io.github.alalkipgen.autoflow.ui.components.GlassFieldRow
import io.github.alalkipgen.autoflow.ui.components.GlassFilterChip
import io.github.alalkipgen.autoflow.ui.components.GlassHairline
import io.github.alalkipgen.autoflow.ui.components.GlassInsetDivider
import io.github.alalkipgen.autoflow.ui.components.GlassJsonBox
import io.github.alalkipgen.autoflow.ui.components.GlassMonoBox
import io.github.alalkipgen.autoflow.ui.components.GlassPill
import io.github.alalkipgen.autoflow.ui.components.GlassProgress
import io.github.alalkipgen.autoflow.ui.components.GlassRowTile
import io.github.alalkipgen.autoflow.ui.components.GlassSegment
import io.github.alalkipgen.autoflow.ui.components.GlassSegmented
import io.github.alalkipgen.autoflow.ui.components.GlassSettingsList
import io.github.alalkipgen.autoflow.ui.components.GlassSwitchRow
import io.github.alalkipgen.autoflow.ui.components.GlassTextField
import io.github.alalkipgen.autoflow.ui.components.MonoText
import io.github.alalkipgen.autoflow.ui.components.SectionCard
import io.github.alalkipgen.autoflow.ui.components.SoftTile
import io.github.alalkipgen.autoflow.ui.components.ToneChip
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcon
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.jobs.JobRow
import io.github.alalkipgen.autoflow.ui.jobs.JobRunCard
import io.github.alalkipgen.autoflow.ui.jobs.JobSource
import io.github.alalkipgen.autoflow.ui.jobs.aiKindLabel
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.GlassColors
import io.github.alalkipgen.autoflow.ui.theme.Tone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/*
 * The Settings sub-pages: the old cards' controls, strings, enable rules, model
 * calls and test tags in the glass layout of `images/<lang>/1…9-*.png`.
 */

/** Caption-size helper text, Muted, with Burmese syllable breaks. */
@Composable
private fun Hint(text: String, modifier: Modifier = Modifier, colour: Color = AutoFlowColors.Muted) =
    AfText(My.breakSyllables(text), modifier, color = colour, type = AfType.Caption)

// Language

@Composable
internal fun LanguagePage(model: SettingsModel) {
    Column(Modifier.fillMaxWidth().testTag("settings-language"), verticalArrangement = Arrangement.spacedBy(16.dp)) { LanguageChoices(model) }
}

/** [LanguagePage] in a titled card; shares SettingsStore.state with App and the separate Self-test activity. */
@Composable
fun LanguageCard(model: SettingsModel) {
    AfCard(tr(UiText.LANGUAGE), Modifier.testTag("settings-language")) { LanguageChoices(model) }
}

/** `LANGUAGE_HINT` over a choice list: one row per [UiLanguage] (its native name and a radio), divider inset 14. */
@Composable
private fun LanguageChoices(model: SettingsModel) {
    val settings by model.appSettings.collectAsState()
    Hint(tr(UiText.LANGUAGE_HINT))
    GlassSettingsList(UiLanguage.entries.map { language ->
        @Composable {
            GlassChoiceRow(language.nativeName, UiLanguage.fromCode(settings.uiLanguage) == language, { model.setUiLanguage(language) },
                Modifier.testTag("language-${language.code}"))
        }
    }, dividerStart = 14.dp)
}

// AI & keys

@Composable
internal fun AiPage(state: SettingsUiState, model: SettingsModel, scope: CoroutineScope, chatboxModifier: Modifier) {
    Column(Modifier.fillMaxWidth().testTag("settings-ai"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        GeminiKeyCard(state, model, scope)
        if (state.keyState != KeyState.UNSUPPORTED) MoreKeysCard(state, model)
        if (model.chatboxOffered) {
            ChatboxKeyCard(state, model, scope, chatboxModifier)
            ChatboxModelCard(state, model, scope)
        }
        ServicesCard(state, model, model.chatboxOffered)
        BudgetCard(state.settings, model)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AfIcon(AfIcons.Regular.Clock, Modifier.padding(top = 2.dp), tint = AutoFlowColors.Muted, size = 17.dp)
            AfText(todayCalls(state, retries = true), Modifier.weight(1f), muted = true)
        }
    }
}

/**
 * The budget per run — Off by default, or a cap in tokens; the line above which a
 * run must be started anyway (default 300 k); and what the cap cannot promise (no exactly-once billing).
 */
@Composable
private fun BudgetCard(settings: AppSettings, model: SettingsModel) {
    val limit = settings.budget().limitTokens
    GlassCard(Modifier.testTag("settings-budget"), gap = 12.dp) {
        GlassCardHeader(tr(UiText.AI_BUDGET), { GlassRowTile(AfIcons.Regular.Coins, AutoFlowColors.Amber) })
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Hint(tr(UiText.AI_BUDGET_LIMIT))
            WrapRow {
                GlassFilterChip(tr(UiText.OFF), limit == null, { model.setBudgetTokens(null) }, Modifier.testTag("settings-budget-off"))
                SettingsModel.BUDGET_CHOICES.sorted().forEach { t ->
                    GlassFilterChip(tokenLabel(t), t == limit, { model.setBudgetTokens(t) }, Modifier.testTag("settings-budget-$t"))
                }
            }
        }
        GlassHairline()
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Hint(tr(UiText.AI_CONFIRM_LINE))
            WrapRow {
                SettingsModel.CONFIRM_CHOICES.forEach { t ->
                    GlassFilterChip(tokenLabel(t), t == settings.budget().confirmTokens, { model.setConfirmTokens(t) }, Modifier.testTag("settings-confirm-$t"))
                }
            }
        }
        Hint(tr(UiText.AI_BUDGET_HINT), Modifier.testTag("settings-budget-hint"))
    }
}

/** 300 000 → `300 k`, 1 000 000 → `1 M`. */
internal fun tokenLabel(t: Long): String = if (t >= 1_000_000 && t % 1_000_000 == 0L) "${t / 1_000_000} M" else "${t / 1_000} k"

@Composable
private fun GeminiKeyCard(state: SettingsUiState, model: SettingsModel, scope: CoroutineScope) {
    var input by remember { mutableStateOf("") }
    val hasKey = state.keyState == KeyState.SET
    KeyCard(
        title = tr(UiText.GEMINI_KEY), icon = AfIcons.Fill.Key, colour = AutoFlowColors.Purple, key = state.keyState, chipTag = "gemini-key-chip",
        missing = tr(UiText.KEY_NOT_SAVED), masked = state.maskedKey, maskedSentence = tr(UiText.KEY_SAVED_MASKED, "orEmpty" to state.maskedKey.orEmpty()),
        problem = when (state.keyState) {
            KeyState.UNREADABLE -> tr(UiText.KEY_UNREADABLE)
            KeyState.UNSUPPORTED -> tr(UiText.KEY_UNSUPPORTED)
            else -> null
        },
        field = { GlassTextField(input, { input = it }, tr(UiText.KEY_PASTE), Modifier.fillMaxWidth(), secret = true) },
        actions = listOf(
            GlassDialogAction(tr(UiText.SAVE), { model.saveKey(input); input = "" }, ButtonKind.Primary, enabled = input.isNotBlank()),
            GlassDialogAction(tr(UiText.TEST), { scope.launch { model.testKey() } }, enabled = hasKey && !state.testing),
            GlassDialogAction(tr(UiText.REMOVE), model::removeKey, ButtonKind.Danger, enabled = hasKey),
        ),
        diagnostic = { state.geminiTest?.takeIf { it.label == UiText.JOB_TEST_GEMINI_KEY }?.let { GeminiDiagnosticCard(it, model) } },
        hint = tr(UiText.KEY_TEST_HINT),
    ) {
        if (hasKey && state.keyRefused) Hint(tr(UiText.KEY_NOT_ACCEPTED_HINT), Modifier.testTag("gemini-key-refused"), colour = AutoFlowColors.Failed)
        if (model.canTestTts) {
            var playing by remember { mutableStateOf(false) }
            GlassHairline()
            WrapRow {
                GlassButton(tr(UiText.TEST_TTS), { scope.launch { model.testTts() } }, enabled = hasKey && !state.testing, icon = AfIcons.Fill.Volume)
                state.ttsSample?.let { AudioPlayButton(it, playing, { playing = !playing }) }
            }
            state.geminiTest?.takeIf { it.label == UiText.TEST_TTS }?.let { GeminiDiagnosticCard(it, model) }
            Hint(tr(UiText.TTS_TEST_HINT))
        }
    }
}

/**
 * More Gemini keys (Gemini keys): keys 2–5, used in order after the key above. Each saved key shows `••••abcd`, today's
 * requests with it and "Not accepted" when Gemini refused it (skipped until saved again); key 1's count is the first row.
 * One field saves into the first empty slot. The ⓘ says which accounts to use and that keys of one Google project share
 * its limits.
 */
@Composable
private fun MoreKeysCard(state: SettingsUiState, model: SettingsModel) {
    var input by remember { mutableStateOf("") }
    GlassCard(Modifier.testTag("settings-more-keys"), tint = AutoFlowColors.Purple, tintAlpha = GlassColors.TintSettingsCard, gap = 10.dp) {
        GlassCardHeader(tr(UiText.MORE_GEMINI_KEYS), { GlassRowTile(AfIcons.Regular.Key, AutoFlowColors.Purple) }, end = {
            GlassInfoButton(tr(UiText.MORE_GEMINI_KEYS), Modifier.testTag("more-keys-info")) {
                InfoParagraph(tr(UiText.MORE_KEYS_ACCOUNTS))
                InfoParagraph(tr(UiText.MORE_KEYS_PROJECT))
                InfoParagraph(tr(UiText.MORE_KEYS_LIMITS))
            }
        })
        Hint(tr(UiText.MORE_KEYS_HINT))
        // Key 1's masked key is on the card above; here only its count and mark.
        if (state.keyState == KeyState.SET) SavedKeyRow(1, null, state.usageByKey[1] ?: 0, state.keyRefused, null)
        state.moreKeys.forEach { k -> SavedKeyRow(k.slot, k.masked, state.usageByKey[k.slot] ?: 0, k.refused) { model.removeMoreKey(k.slot) } }
        if (state.moreKeys.size < SecretNames.GEMINI_KEY_SLOTS - 1) {
            GlassTextField(input, { input = it }, tr(UiText.MORE_KEYS_PASTE), Modifier.fillMaxWidth().testTag("more-keys-field"), secret = true)
            GlassButton(tr(UiText.ADD_KEY), { model.saveMoreKey(input); input = "" }, Modifier.testTag("more-keys-save"), kind = ButtonKind.Primary,
                enabled = input.isNotBlank())
        } else Hint(tr(UiText.MORE_KEYS_FULL), Modifier.testTag("more-keys-full"))
    }
}

/**
 * One saved key: "Key 2", `••••abcd` ([masked] null = key 1, shown above), today's requests, "Not accepted" when refused,
 * and Remove ([remove] null = key 1, removed above).
 */
@Composable
private fun SavedKeyRow(slot: Int, masked: String?, today: Int, refused: Boolean, remove: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().testTag("more-keys-row-$slot"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WrapRow(Modifier.weight(1f)) {
            AfText(tr(UiText.KEY_SLOT, "slot" to slot), type = AfType.RowTitle)
            masked?.let { GlassPill(it, description = tr(UiText.KEY_SLOT, "slot" to slot)) }
            AfText(tr(UiText.KEY_TODAY, "count" to today), Modifier.testTag("more-keys-today-$slot"), muted = true)
            if (refused) ToneChip(tr(UiText.KEY_NOT_ACCEPTED), Tone.Error, Modifier.testTag("more-keys-refused-$slot"), AfIcons.Fill.Warn)
        }
        remove?.let { GlassButton(tr(UiText.REMOVE), it, Modifier.testTag("more-keys-remove-$slot"), kind = ButtonKind.Danger, small = true) }
    }
}

/** The Chatbox AI license key, laid out as the Gemini key card. */
@Composable
private fun ChatboxKeyCard(state: SettingsUiState, model: SettingsModel, scope: CoroutineScope, modifier: Modifier) {
    var input by remember { mutableStateOf("") }
    val hasKey = state.chatboxKeyState == KeyState.SET
    KeyCard(
        title = tr(UiText.CHATBOX_AI), icon = AfIcons.Fill.Spark, colour = AutoFlowColors.Cyan, key = state.chatboxKeyState, chipTag = "chatbox-key-chip",
        missing = tr(UiText.CHATBOX_KEY_NOT_SAVED), masked = state.maskedChatboxKey,
        maskedSentence = tr(UiText.CHATBOX_KEY_SAVED_MASKED, "orEmpty" to state.maskedChatboxKey.orEmpty()),
        problem = if (state.chatboxKeyState == KeyState.UNREADABLE || state.chatboxKeyState == KeyState.UNSUPPORTED) tr(UiText.CHATBOX_KEY_PROBLEM) else null,
        field = { GlassTextField(input, { input = it }, tr(UiText.CHATBOX_KEY_PASTE), Modifier.fillMaxWidth().testTag("chatbox-key-field"), secret = true) },
        actions = listOf(
            GlassDialogAction(tr(UiText.SAVE), { model.saveChatboxKey(input); input = "" }, ButtonKind.Primary, enabled = input.isNotBlank(), tag = "chatbox-key-save"),
            GlassDialogAction(tr(UiText.TEST), { scope.launch { model.testChatboxKey() } }, enabled = hasKey && !state.testing, tag = "chatbox-key-test"),
            GlassDialogAction(tr(UiText.REMOVE), model::removeChatboxKey, ButtonKind.Danger, enabled = hasKey, tag = "chatbox-key-remove"),
        ),
        diagnostic = { state.geminiTest?.takeIf { it.label == UiText.JOB_TEST_CHATBOX_KEY }?.let { GeminiDiagnosticCard(it, model) } },
        hint = tr(UiText.CHATBOX_KEY_HINT),
        modifier = modifier.testTag("settings-chatbox"),
        info = { ChatboxCoverInfo() },
    )
}

/**
 * The Chatbox AI card's ⓘ: what Chatbox AI answers (text and Transcribe, as `CapabilityRouter` sends them), what always
 * uses the Gemini key (burned-in subtitles, Watch, Gemini voices) or no key (Edge voices, on-device engines), and the
 * note on Transcribe through Chatbox AI.
 */
@Composable
private fun ChatboxCoverInfo() {
    GlassInfoButton(tr(UiText.CHATBOX_COVER_TITLE), Modifier.testTag("chatbox-cover-info")) {
        InfoParagraph(tr(UiText.CHATBOX_COVERS))
        InfoParagraph(tr(UiText.CHATBOX_NOT_COVERED))
        InfoParagraph(tr(UiText.CHATBOX_TRANSCRIBE_HINT))
    }
}

/**
 * A key card (tint [colour] .14, gap 10): header tile + [title] + the key chip; the masked key in a mono
 * pill (SET; [maskedSentence] is its description), the [problem] line (UNREADABLE in Failed, UNSUPPORTED Muted) or
 * nothing (MISSING); the field, Save / Test / Remove, a running test, the [hint], then [extra]. [info] (an ⓘ) sits at
 * the header's end.
 */
@Composable
private fun KeyCard(title: String, icon: ImageVector, colour: Color, key: KeyState, chipTag: String, missing: String, masked: String?,
    maskedSentence: String, problem: String?, field: @Composable () -> Unit, actions: List<GlassDialogAction>,
    diagnostic: @Composable () -> Unit, hint: String, modifier: Modifier = Modifier, info: (@Composable () -> Unit)? = null,
    extra: @Composable ColumnScope.() -> Unit = {}) {
    GlassCard(modifier, tint = colour, tintAlpha = GlassColors.TintSettingsCard, gap = 10.dp) {
        GlassCardHeader(title, { GlassRowTile(icon, colour) }, trailing = keyChip(key, missing, chipTag), end = info)
        when (key) {
            KeyState.SET -> GlassPill(masked.orEmpty(), description = maskedSentence)
            KeyState.MISSING -> Unit
            else -> problem?.let { Hint(it, colour = if (key == KeyState.UNREADABLE) AutoFlowColors.Failed else AutoFlowColors.Muted) }
        }
        field()
        GlassEqualButtons(actions)
        diagnostic()
        Hint(hint)
        extra()
    }
}

/**
 * Which Chatbox AI model answers text calls and Transcribe (picked from the list Chatbox AI offers now, else
 * models.json's first), and the `reasoning_effort` sent with them (Default = none).
 */
@Composable
private fun ChatboxModelCard(state: SettingsUiState, model: SettingsModel, scope: CoroutineScope) {
    var picking by remember { mutableStateOf<String?>(null) }
    val s = state.settings
    GlassCard(Modifier.testTag("settings-chatbox-models"), gap = 12.dp) {
        // UI clean-up 5: where the list comes from and what the plan allows lives behind the header's ⓘ.
        GlassCardHeader(tr(UiText.CHATBOX_MODELS), { GlassRowTile(AfIcons.Regular.Cpu, AutoFlowColors.Cyan) }, trailing = {
            GlassInfoButton(tr(UiText.CHATBOX_MODELS), Modifier.testTag("chatbox-models-info")) { InfoParagraph(tr(UiText.CHATBOX_MODEL_HINT)) }
        })
        ChatboxModelRow(tr(UiText.CHATBOX_TEXT_MODEL), s.chatboxTextModel, model.chatboxDefaultTextModel, "chatbox-text-model") { picking = "text" }
        ChatboxModelRow(tr(UiText.CHATBOX_TRANSCRIBE_MODEL), s.chatboxTranscribeModel, model.chatboxDefaultTranscribeModel, "chatbox-transcribe-model") {
            picking = "transcribe"
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Hint(tr(UiText.CHATBOX_EFFORT))
            val efforts = listOf("" to UiText.CHATBOX_EFFORT_DEFAULT, "low" to UiText.CHATBOX_EFFORT_LOW,
                "medium" to UiText.CHATBOX_EFFORT_MEDIUM, "high" to UiText.CHATBOX_EFFORT_HIGH)
            GlassSegmented(
                efforts.map { (id, label) -> GlassSegment(tr(label), "chatbox-effort-${id.ifEmpty { "default" }}") },
                selected = efforts.indexOfFirst { it.first == s.chatboxEffort }.coerceAtLeast(0),
                onSelect = { model.setChatboxEffort(efforts[it].first) },
                hug = true,
            )
        }
    }
    picking?.let { which ->
        val transcribe = which == "transcribe"
        ChatboxModelDialog(
            current = if (transcribe) s.chatboxTranscribeModel else s.chatboxTextModel,
            default = if (transcribe) model.chatboxDefaultTranscribeModel else model.chatboxDefaultTextModel,
            model = model, scope = scope,
            onPick = { id -> if (transcribe) model.setChatboxTranscribeModel(id) else model.setChatboxTextModel(id); picking = null },
            onDismiss = { picking = null },
        )
    }
}

/** A picked model (or models.json's first, marked default) in a mono pill, and Change…. */
@Composable
private fun ChatboxModelRow(label: String, picked: String, default: String, tag: String, onChange: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Hint(label)
        GlassFieldRow(
            field = {
                val shown = picked.ifBlank { tr(UiText.CHATBOX_MODEL_DEFAULT, "model" to default) }
                GlassPill(shown, Modifier.testTag("$tag-value"), description = "$label: $shown")
            },
            actions = { GlassButton(tr(UiText.CHANGE), onChange, Modifier.testTag(tag), small = true) },
        )
    }
}

/**
 * The chat models Chatbox AI offers now (read when the dialog opens), a search field, models.json's default
 * first; a tap picks one. A failed read shows why and Retry.
 */
@Composable
private fun ChatboxModelDialog(current: String, default: String, model: SettingsModel, scope: CoroutineScope, onPick: (String) -> Unit,
    onDismiss: () -> Unit) {
    val list by model.chatboxModels.collectAsState()
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { if (list.ids.isEmpty()) model.loadChatboxModels() }
    GlassDialog(onDismiss, AfIcons.Regular.Cpu, AutoFlowColors.Cyan, tr(UiText.CHATBOX_MODEL_PICK_TITLE), Modifier.testTag("chatbox-model-dialog"),
        footer = { GlassDialogButtons(GlassDialogAction(tr(UiText.CANCEL), onDismiss, tag = "chatbox-model-cancel")) }) {
        GlassTextField(query, { query = it }, tr(UiText.CHATBOX_MODELS_FILTER), Modifier.fillMaxWidth().testTag("chatbox-model-search"), mono = false)
        when {
            list.loading -> Hint(tr(UiText.CHATBOX_MODELS_LOADING), Modifier.testTag("chatbox-models-loading"))
            list.problem != null -> {
                Hint(list.problem.orEmpty(), Modifier.testTag("chatbox-models-problem"), colour = AutoFlowColors.Failed)
                GlassButton(tr(UiText.RETRY), { scope.launch { model.loadChatboxModels() } }, Modifier.testTag("chatbox-models-retry"), small = true)
            }
        }
        val q = query.trim()
        val shown = list.ids.filter { q.isEmpty() || it.contains(q, ignoreCase = true) }
        val rows = buildList<@Composable () -> Unit> {
            if (default.isNotBlank() && q.isEmpty()) add {
                GlassChoiceRow(tr(UiText.CHATBOX_MODEL_PICK_DEFAULT, "model" to default), current.isBlank(), { onPick("") },
                    Modifier.testTag("chatbox-model-default"))
            }
            shown.forEach { id -> add { GlassChoiceRow(id, current == id, { onPick(id) }, Modifier.testTag("chatbox-model-$id")) } }
        }
        if (rows.isNotEmpty()) GlassSettingsList(rows, dividerStart = 14.dp)
        else if (!list.loading && list.problem == null && list.ids.isNotEmpty()) Hint(tr(UiText.CHATBOX_MODELS_NONE, "query" to q))
    }
}

/**
 * Who answers text and Transcribe calls: segmented controls; Chatbox AI (when [chatbox] is offered) only once its key
 * is saved (or chosen). Text also offers Manual (copy and paste with any chatbot;
 * never Transcribe, which sends sound). With Chatbox AI chosen for either and no Gemini key saved, one warning line:
 * the work Chatbox AI does not cover still needs the Gemini key (the rest is behind the Chatbox AI card's ⓘ).
 */
@Composable
private fun ServicesCard(state: SettingsUiState, model: SettingsModel, chatbox: Boolean) {
    val ready = state.chatboxKeyState == KeyState.SET
    GlassCard(gap = 14.dp) {
        ServiceChoice(tr(UiText.AI_SERVICE_TEXT), state.settings.textService, ready, "text-service", model::setTextService, chatbox, manual = true)
        if (state.settings.textService == AiService.MANUAL)
            Hint(tr(UiText.MANUAL_AI_HINT), Modifier.testTag("text-service-manual-hint"))
        if (chatbox) {
            ServiceChoice(tr(UiText.AI_SERVICE_TRANSCRIBE), state.settings.transcribeService, ready, "transcribe-service", model::setTranscribeService)
            val chatboxChosen = state.settings.textService == AiService.CHATBOX || state.settings.transcribeService == AiService.CHATBOX
            if (chatboxChosen && state.keyState != KeyState.SET)
                GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.CHATBOX_GEMINI_WARNING)), AutoFlowColors.Amber,
                    Modifier.testTag("chatbox-gemini-warning"), textColour = AutoFlowColors.Text)
        }
    }
}

@Composable
private fun ServiceChoice(label: String, service: String, chatboxReady: Boolean, tag: String, onPick: (String) -> Unit,
    chatbox: Boolean = true, manual: Boolean = false) {
    val services = listOfNotNull(AiService.GEMINI, AiService.CHATBOX.takeIf { chatbox }, AiService.MANUAL.takeIf { manual })
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Hint(label)
        GlassSegmented(
            services.map {
                when (it) {
                    AiService.CHATBOX -> GlassSegment("Chatbox AI", "$tag-chatbox", enabled = chatboxReady || service == AiService.CHATBOX)
                    AiService.MANUAL -> GlassSegment(My.breakSyllables(tr(UiText.MANUAL_AI_SEGMENT)), "$tag-manual")
                    else -> GlassSegment("Gemini", "$tag-gemini")
                }
            },
            selected = services.indexOf(service).coerceAtLeast(0),
            onSelect = { onPick(services[it]) },
            hug = services.size > 2,
        )
    }
}

@Composable
private fun GeminiDiagnosticCard(run: GeminiDiagnosticRun, model: SettingsModel) {
    JobRunCard(JobRow(JobSource.AI, tr(run.label), canCancel = true, jobId = run.id, timedRun = true, indeterminate = true),
        Modifier.testTag("gemini-diagnostic-run"), headerAction = {
            GlassButton(tr(UiText.CANCEL), { model.cancelGeminiTest(run.id) }, kind = ButtonKind.Danger, small = true)
        })
}

// Model config

@Composable
internal fun ModelsPage(state: SettingsUiState, model: SettingsModel, scope: CoroutineScope) {
    var more by rememberSaveable { mutableStateOf(false) }
    GlassCard(Modifier.testTag("settings-models"), gap = 12.dp) {
        GlassCardHeader(tr(UiText.MODEL_IN_USE, "source" to state.models.source), { GlassRowTile(AfIcons.Regular.Cpu, null) })
        state.models.problem?.let { Hint(it, colour = AutoFlowColors.Amber) }
        GlassCollapsible(tr(UiText.V3_MORE_OPTIONS), more, { more = !more }, Modifier.testTag("models-more")) {
            PathField(tr(UiText.MODELS_OVERRIDE), state.settings.modelsConfigPath, tr(UiText.BUNDLED_CONFIG), model::setModelsConfigPath,
                beside = false) {
                GlassButton(tr(UiText.BROWSE), { scope.launch { model.browseModelsConfig() } }, icon = AfIcons.Regular.Folder)
            }
        }
        GlassJsonBox(state.models.text)
    }
}

/**
 * Label + editable path: Apply (Primary) appears once the text differs from the saved value, and
 * an empty value clears it. [beside] = the buttons small and next to the field while it fits (Tools), else under it.
 */
@Composable
private fun PathField(label: String, saved: String?, placeholder: String, onApply: (String?) -> Unit, beside: Boolean,
    actions: @Composable () -> Unit) {
    var text by remember(saved) { mutableStateOf(saved.orEmpty()) }
    val field = @Composable { GlassTextField(text, { text = it }, placeholder, Modifier.fillMaxWidth()) }
    val buttons = @Composable {
        if (text != saved.orEmpty()) GlassButton(tr(UiText.APPLY), { onApply(text) }, kind = ButtonKind.Primary, small = beside)
        actions()
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (beside) 6.dp else 10.dp)) {
        Hint(label)
        if (beside) GlassFieldRow(field, buttons)
        else {
            field()
            WrapRow { buttons() }
        }
    }
}

// Export defaults

@Composable
internal fun DefaultsPage(settings: AppSettings, model: SettingsModel) {
    GlassCard(Modifier.testTag("settings-defaults"), gap = 14.dp) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Hint(tr(UiText.RATIO))
            WrapRow {
                Ratio.entries.forEach { r ->
                    GlassFilterChip(r.label, r == settings.defaultRatio, { model.setDefaultRatio(r) }, leading = { ink -> RatioMark(r, ink) })
                }
            }
        }
        GlassHairline()
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Hint(tr(UiText.CLIP_LENGTH))
            WrapRow {
                SettingsModel.CLIP_LENGTHS_MS.forEach { ms ->
                    GlassFilterChip("${ms / 1000}s", ms == settings.defaultClipMs, { model.setDefaultClipMs(ms) })
                }
            }
        }
    }
}

/** The ratio's outline shape (look only): the longer side 14 dp, the shorter at least 6, radius 2, 1.5 dp [ink]. */
@Composable
private fun RatioMark(ratio: Ratio, ink: Color) {
    val k = 14f / maxOf(ratio.width, ratio.height)
    Box(Modifier.size(maxOf(6f, ratio.width * k).dp, maxOf(6f, ratio.height * k).dp)
        .border(1.5.dp, ink, RoundedCornerShape(2.dp)))
}

// Fonts

@Composable
internal fun FontsPage(fonts: List<String>, builtIn: List<String>, model: SettingsModel, scope: CoroutineScope) {
    Column(Modifier.fillMaxWidth().testTag("settings-fonts"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (builtIn.isNotEmpty()) GlassCallout(AfIcons.Fill.Info, My.breakSyllables(tr(UiText.FONTS_BUNDLED_HINT)), AutoFlowColors.Info,
            textColour = AutoFlowColors.Text)
        if (fonts.isEmpty()) GlassEmptyRow(AfIcons.Fill.TextAa, AutoFlowColors.Amber, tr(UiText.FONTS_EMPTY), Modifier.testTag("fonts-empty"))
        else GlassCard(tint = AutoFlowColors.Amber, tintAlpha = GlassColors.TintSettingsCard, padding = PaddingValues(vertical = 4.dp), gap = 0.dp) {
            fonts.forEachIndexed { i, path ->
                if (i > 0) GlassInsetDivider(58.dp)
                FontRow(path, i) { model.removeFont(path) }
            }
        }
        GlassButton(tr(UiText.FONTS_ADD), { scope.launch { model.addFonts() } }, Modifier.fillMaxWidth(), icon = AfIcons.Regular.Plus)
    }
}

/** A font row: amber text-aa tile 34 · file name without extension (one line, the name as its description) over the full path (mono 11) · Remove. */
@Composable
private fun FontRow(path: String, index: Int, onRemove: () -> Unit) {
    val name = path.fileName().substringBeforeLast('.')
    BesideOrUnder(
        lead = { SoftTile(AfIcons.Fill.TextAa, AutoFlowColors.Amber, size = 34.dp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AfText(name, Modifier.semantics { contentDescription = name }, type = AfType.RowTitle, maxLines = 1, ellipsis = true)
                MonoText(path, 11.sp, AutoFlowColors.Muted)
            }
        },
        trailing = { GlassButton(tr(UiText.REMOVE), onRemove, Modifier.testTag("font-remove-$index"), small = true) },
        end = null,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp).testTag("font-$index"),
        gap = 12.dp,
    )
}

// Tools

@Composable
internal fun ToolsPage(state: SettingsUiState, model: SettingsModel, scope: CoroutineScope) {
    GlassCard(Modifier.testTag("settings-tools"), gap = 12.dp) {
        if (state.toolsBundled) {
            // Android: ffmpeg is inside the APK; there is nothing to point at or install.
            GlassCardHeader("ffmpeg", { GlassRowTile(AfIcons.Regular.Wrench, null) })
            if (state.ffmpegFound) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AfIcon(AfIcons.Fill.CheckCircle, Modifier.padding(top = 2.dp), tint = AutoFlowColors.SuccessText, size = 17.dp)
                    AfText(My.breakSyllables(tr(UiText.FFMPEG_BUNDLED)), Modifier.weight(1f))
                }
                FfmpegCheck(state, model, scope)
            } else {
                AfText(My.breakSyllables(tr(UiText.FFMPEG_MISSING)), color = AutoFlowColors.Amber)
            }
        } else {
            PathField("ffmpeg", state.settings.ffmpegPath, tr(UiText.FFMPEG_PATH), model::setFfmpegPath, beside = true) {
                GlassButton(tr(UiText.DETECT), model::detectFfmpeg, small = true)
                GlassButton(tr(UiText.BROWSE), { scope.launch { model.browseFfmpeg() } }, small = true)
            }
            FfmpegCheck(state, model, scope)
            GlassHairline()
            PathField(tr(UiText.VLC_FOLDER), state.settings.vlcPath, tr(UiText.AUTO_DETECT), model::setVlcPath, beside = true) {
                GlassButton(tr(UiText.BROWSE), { scope.launch { model.browseVlc() } }, small = true)
            }
            val vlc = state.vlcDir
            if (vlc != null) Hint(tr(UiText.VLC_USING, "vlcDir" to vlc))
            else BesideOrUnder(
                lead = {},
                text = { Hint(tr(UiText.VLC_MISSING), colour = AutoFlowColors.WarningText) },
                trailing = { GlassButton(tr(UiText.VLC_INSTALL), model::openVlcDownload, kind = ButtonKind.Primary, small = true) },
                end = null, modifier = Modifier.fillMaxWidth(), gap = 10.dp,
            )
        }
    }
}

/** The ffmpeg version check: its line in a mono box (Amber when it found a problem) and Check ffmpeg. */
@Composable
private fun FfmpegCheck(state: SettingsUiState, model: SettingsModel, scope: CoroutineScope) {
    LaunchedEffect(model, state.settings.ffmpegPath) { model.checkFfmpeg() }
    state.ffmpegCheck?.let {
        GlassMonoBox(state.ffmpegNotice?.text(LocalUiLanguage.current) ?: it, colour = if (state.ffmpegCheckWarn) AutoFlowColors.Amber else AutoFlowColors.Muted)
    }
    GlassButton(tr(UiText.CHECK_FFMPEG), { scope.launch { model.checkFfmpeg() } }, icon = AfIcons.Regular.Redo)
}

// Backup

/** The projects live in app storage that an uninstall deletes, so the zip goes to Download/AutoFlow. */
@Composable
internal fun BackupPage(model: BackupModel) {
    val state by model.state.collectAsState()
    Column(Modifier.fillMaxWidth().testTag("settings-backup"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        GlassCallout(AfIcons.Fill.Warn, My.breakSyllables(tr(UiText.BACKUP_STORAGE_HINT) + tr(UiText.BACKUP_DOWNLOAD_HINT)), AutoFlowColors.Amber,
            textColour = AutoFlowColors.Text)
        GlassCard(gap = 12.dp) {
            GlassCardHeader(if (state.projects == 1) tr(UiText.ONE_PROJECT) else tr(UiText.MANY_PROJECTS, "projects" to state.projects),
                { GlassRowTile(AfIcons.Regular.Archive, null) })
            val progress = state.progress
            if (progress != null) {
                BesideOrUnder(
                    lead = {},
                    text = { AfText(tr(UiText.BACKUP_PROGRESS, "toInt" to (progress.fraction * 100).toInt()), Modifier.testTag("backup-progress"), type = AfType.RowTitle) },
                    trailing = { GlassButton(tr(UiText.CANCEL), model::cancel, kind = ButtonKind.Danger, small = true) },
                    end = null, modifier = Modifier.fillMaxWidth(), gap = 10.dp,
                )
                GlassProgress(progress.fraction.takeIf { it.isFinite() }?.coerceIn(0f, 1f))
            } else {
                GlassButton(tr(UiText.BACKUP_ALL), model::start, Modifier.fillMaxWidth(), ButtonKind.Primary, enabled = state.projects > 0,
                    icon = AfIcons.Regular.Archive)
                if (state.last != null) GlassButton(tr(UiText.SHARE), model::share, Modifier.fillMaxWidth(), icon = AfIcons.Regular.Share)
                GlassButton(tr(UiText.RESTORE_BACKUP), model::restore, Modifier.fillMaxWidth(), icon = AfIcons.Regular.Redo)
            }
            state.message?.let { Hint(state.notice?.text(LocalUiLanguage.current) ?: tr(UiText.RESULT_DETAIL, "detail" to it), colour = AutoFlowColors.Cyan) }
        }
    }
}

// Diagnostics

/** Visible entry to real build/tool readouts and the same on-device Self-test as version long-press. */
@Composable
internal fun DiagnosticsPage(state: SettingsUiState, model: SettingsModel, info: AppInfo?, runner: AiJobRunner?) {
    LaunchedEffect(model) { model.checkFfmpeg() }
    Column(Modifier.fillMaxWidth().testTag("settings-diagnostics"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        model.checkEverything?.let { CheckEverythingCard(it) }
        model.diagnosticReport?.let { DiagnosticReportCard(it) }
        GlassCard(gap = 10.dp) {
            val version = info?.version
            GlassCardHeader("Auto Flow", { GlassRowTile(AfIcons.Regular.Shield, null) },
                trailing = version?.let { { GlassPill(it, Modifier.testTag("diagnostics-build")) } })
            if (version == null) Hint(tr(UiText.V3_BUILD_UNAVAILABLE), Modifier.testTag("diagnostics-build"))
            GlassMonoBox(state.ffmpegNotice?.text(LocalUiLanguage.current) ?: state.ffmpegCheck
                ?: tr(if (state.ffmpegFound) UiText.V3_TOOL_DETECTED else UiText.FFMPEG_NOT_FOUND))
            if (!state.toolsBundled) Hint(state.vlcDir?.let { tr(UiText.VLC_USING, "vlcDir" to it) } ?: tr(UiText.VLC_MISSING))
        }
        val runs = runner?.jobs?.collectAsState()?.value.orEmpty()
        val recent = runs.filter { it.timings.isNotEmpty() }.maxByOrNull { it.timingsUpdatedAt ?: Long.MIN_VALUE }
        val language = LocalUiLanguage.current
        GlassCard(gap = 10.dp) {
            GlassCardHeader(tr(UiText.LAST_RUN_TIMINGS), { GlassRowTile(AfIcons.Regular.Clock, null) }, Modifier.testTag("diagnostics-run-timings"),
                trailing = recent?.let { { ToneChip(aiKindLabel(it.kind, language), Tone.Neutral) } })
            if (recent == null) Hint(tr(UiText.NO_RUN_TIMINGS))
            else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // What the run's requests reported, and how much Gemini read from its implicit cache.
                recent.tokens?.let { t ->
                    BesideOrUnder(
                        lead = {},
                        text = { Hint(tr(UiText.RUN_TOKENS)) },
                        trailing = { AfText("${grouped(t.prompt)} (${grouped(t.cached)}) · ${grouped(t.output + t.thoughts)}", type = AfType.Numbers) },
                        end = null, modifier = Modifier.fillMaxWidth().testTag("timing-tokens"), gap = 12.dp,
                    )
                }
                for ((stage, samples) in recent.timings.groupBy { it.stage }) {
                    val values = "${samples.sumOf { it.ms }} ms · ×${samples.size}" +
                        (samples.mapNotNull { it.bytes }.takeIf { it.isNotEmpty() }?.let { " · ${it.sum()} B" } ?: "")
                    BesideOrUnder(
                        lead = {},
                        text = { Hint(tr(stage.timingLabel())) },
                        trailing = { AfText(values, type = AfType.Numbers) },
                        end = null, modifier = Modifier.fillMaxWidth().testTag("timing-${stage.name}"), gap = 12.dp,
                    )
                }
            }
        }
        val open = info?.onVersionLongPress
        GlassButton(tr(UiText.SELF_TEST), { open?.invoke() }, Modifier.fillMaxWidth().testTag("settings-self-test"), enabled = open != null,
            icon = AfIcons.Regular.CheckCircle)
        if (open == null) Hint(tr(UiText.V3_SELFTEST_ANDROID))
    }
}

/** One button, one report — each row its status chip and why. */
@Composable
private fun CheckEverythingCard(check: CheckEverything) {
    val report by check.report.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val language = LocalUiLanguage.current
    GlassCard(Modifier.testTag("check-everything-card"), gap = 10.dp) {
        GlassCardHeader(tr(UiText.CHECK_EVERYTHING), { GlassRowTile(AfIcons.Regular.Checks, null) })
        Hint(tr(UiText.CHECK_EVERYTHING_HINT))
        for (row in report.rows) {
            val (status, tone) = when (row.status) {
                CheckStatus.OK -> UiText.CHECK_OK to Tone.Success
                CheckStatus.WARN -> UiText.CHECK_WARN to Tone.Warning
                CheckStatus.FAIL -> UiText.CHECK_FAIL to Tone.Error
                CheckStatus.SKIPPED -> UiText.CHECK_SKIPPED to Tone.Neutral
            }
            BesideOrUnder(
                lead = {},
                text = { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { AfText(tr(row.label)); Hint(row.detail.text(language)) } },
                trailing = { ToneChip(tr(status), tone, Modifier.testTag("check-${row.id}-${row.status.name.lowercase()}")) },
                end = null, modifier = Modifier.fillMaxWidth().testTag("check-${row.id}"), gap = 12.dp,
            )
        }
        GlassButton(tr(if (report.running) UiText.CHECKING_EVERYTHING else UiText.CHECK_EVERYTHING), { scope.launch { check.runAll() } },
            Modifier.fillMaxWidth().testTag("check-everything"), enabled = !report.running, icon = AfIcons.Regular.Checks)
    }
}

/** The key-less report — Copy (clipboard) or Save (share sheet on Android, its folder on a computer). */
@Composable
private fun DiagnosticReportCard(report: DiagnosticReport) {
    val notice by report.notice.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    GlassCard(Modifier.testTag("diagnostic-report-card"), gap = 10.dp) {
        GlassCardHeader(tr(UiText.DIAGNOSTIC_REPORT), { GlassRowTile(AfIcons.Regular.FileText, null) })
        Hint(tr(UiText.DIAGNOSTIC_REPORT_HINT))
        notice?.let { Hint(it.text(LocalUiLanguage.current), Modifier.testTag("diagnostic-report-notice")) }
        WrapRow(spacing = 8.dp) {
            GlassButton(tr(UiText.COPY_REPORT), { scope.launch { report.copy() } }, Modifier.testTag("diagnostic-report-copy"), icon = AfIcons.Regular.Copy, small = true)
            GlassButton(tr(UiText.SAVE_REPORT), { scope.launch { report.save() } }, Modifier.testTag("diagnostic-report-save"), icon = AfIcons.Regular.Share, small = true)
        }
    }
}

private fun AiTimingStage.timingLabel() = when (this) {
    AiTimingStage.QUEUE -> UiText.TIMING_QUEUE
    AiTimingStage.MEDIA_PREP -> UiText.TIMING_MEDIA
    AiTimingStage.PACER -> UiText.TIMING_PACER
    AiTimingStage.UPLOAD -> UiText.TIMING_UPLOAD
    AiTimingStage.FIRST_BYTE -> UiText.TIMING_FIRST_BYTE
    AiTimingStage.RESPONSE -> UiText.TIMING_RESPONSE
    AiTimingStage.RETRY_WAIT -> UiText.TIMING_RETRY
    AiTimingStage.PARSE -> UiText.TIMING_PARSE
    AiTimingStage.SAVE -> UiText.SAVE
    AiTimingStage.UI_UPDATE -> UiText.TIMING_UI
}
