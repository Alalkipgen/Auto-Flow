package io.github.alalkipgen.autoflow.ui.quality

import io.github.alalkipgen.autoflow.ui.jobs.aiDetail
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.lexicon.LexiconSuggester
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.core.config.LexiconStarter
import io.github.alalkipgen.autoflow.core.library.LibraryStore
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import io.github.alalkipgen.autoflow.core.recap.LexiconSuggest
import io.github.alalkipgen.autoflow.core.recap.LexiconWord
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What one ✨ Suggest pronunciations run does: [starter] entries found in the starter list (no request) and the words to [ask]. */
data class LexiconSuggestPlan(val starter: List<LexiconEntry> = emptyList(), val ask: List<LexiconWord> = emptyList()) {
    val isEmpty: Boolean get() = starter.isEmpty() && ask.isEmpty()
}

/**
 * One run: [busy] while asking, then how many suggestions were added and how many words got none ([error] = why);
 * [saveError] = why the Library could not take them (nothing was added), said in the UI language.
 */
data class LexiconSuggestRun(val busy: Boolean = true, val added: Int = 0, val unresolved: Int = 0, val error: String? = null,
    val saveError: UiNotice? = null)

/**
 * ✨ Suggest pronunciations: the Latin words TTS would still meet in the open project
 * (L1) and the transcript's names; the starter list answers first, the rest go in one approved request
 * ([LexiconSuggester]). Every answer is saved as a `suggested` Library entry — shown with Confirm / Edit / Reject and
 * never spoken until confirmed. One run at a time.
 */
class LexiconSuggestions(
    private val store: LibraryStore,
    private val suggester: LexiconSuggester?,
    private val starter: LexiconStarter,
    private val scope: CoroutineScope,
    private val rates: CostRates = CostRates(),
) {
    private val _run = MutableStateFlow<LexiconSuggestRun?>(null)
    val run: StateFlow<LexiconSuggestRun?> = _run.asStateFlow()

    /** The plan for [speech] (what TTS reads before the Lexicon) and [transcript] with the Library's [lexicon]. */
    fun plan(speech: List<String>, transcript: List<String>, lexicon: Lexicon): LexiconSuggestPlan {
        val (found, left) = LexiconSuggest.fromStarter(LexiconSuggest.words(speech, transcript, lexicon), starter)
        return LexiconSuggestPlan(found, if (suggester == null) emptyList() else left)
    }

    fun estimate(plan: LexiconSuggestPlan): CostEstimate = CostEstimate.text(plan.ask.sumOf { it.word.length + it.context.length }, rates)

    /** Runs [plan] (after the user approved it); [saved] once the new entries are in the Library. */
    /** [manual]: Manual AI for this run — each request waits for a pasted answer. */
    fun start(plan: LexiconSuggestPlan, saved: () -> Unit = {}, manual: Boolean = false): Job? {
        if (plan.isEmpty || _run.value?.busy == true) return null
        _run.value = LexiconSuggestRun()
        return scope.launch(io.github.alalkipgen.autoflow.ai.manual.ManualRun.of(manual)) {
            try {
                var unresolved = 0
                var error: String? = null
                val fromAi = if (plan.ask.isEmpty() || suggester == null) emptyList() else {
                    val r = try { suggester.suggest(plan.ask) } catch (e: CancellationException) { throw e } catch (e: Exception) { AiResult.Failed("error", e.message ?: "") }
                    when (r) {
                        is AiResult.Ok -> {
                            unresolved = r.value.unresolved.size
                            error = r.value.unresolved.values.firstOrNull()
                            LexiconSuggester.ids(plan.ask).zip(plan.ask).mapNotNull { (id, w) -> r.value.texts[id]?.let { LexiconSuggest.entry(w.word, it) } }
                        }
                        is AiResult.RateLimited -> { unresolved = plan.ask.size; error = r.message.ifBlank { "rate limited" }; emptyList() }
                        is AiResult.Failed -> { unresolved = plan.ask.size; error = r.msg.ifBlank { r.code }; emptyList() }
                        is AiResult.Deferred -> { unresolved = plan.ask.size; error = r.instruction; emptyList() }
                    }
                }
                // Nothing is said to be in the Library unless it was saved there.
                val added = try { save(plan.starter + fromAi) } catch (e: Exception) {
                    _run.value = LexiconSuggestRun(false, 0, unresolved, error, saveError = saveFailed(e))
                    return@launch
                }
                _run.value = LexiconSuggestRun(false, added, unresolved, error)
                saved()
            } finally {
                // Stopped (Manual AI cancelled, the app closing): Suggest can be asked again.
                _run.update { r -> if (r?.busy == true) r.copy(busy = false) else r }
            }
        }
    }

    fun dismiss() { if (_run.value?.busy != true) _run.value = null }

    /** Adds [entries] the Library does not have yet (read fresh, never overwriting an entry); answers how many. */
    private fun save(entries: List<LexiconEntry>): Int {
        if (entries.isEmpty()) return 0
        val lib = store.load()
        val merged = LexiconSuggest.merge(lib.lexicon, entries)
        if (merged.size > lib.lexicon.size) store.save(lib.copy(lexicon = merged))
        return merged.size - lib.lexicon.size
    }
}

/** ✨ Suggest pronunciations, provided by the app shell. */
val LocalLexiconSuggestions = staticCompositionLocalOf<LexiconSuggestions?> { null }

/**
 * The ✨ Suggest pronunciations button with its approval dialog (the words, the starter matches and the token range),
 * then one line on what was added. Hidden while there is nothing to suggest.
 */
@Composable
internal fun LexiconSuggestButton(suggestions: LexiconSuggestions, plan: LexiconSuggestPlan, saved: () -> Unit, tag: String = "library-lexicon-suggest") {
    val run by suggestions.run.collectAsState()
    var asking by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(false) }
    if (plan.isEmpty && run == null) return
    val title = My.breakSyllables(tr(UiText.LEX_SUGGEST))
    when {
        run?.busy == true -> AfText(My.breakSyllables(tr(UiText.LEX_SUGGEST_RUNNING)), Modifier.testTag("$tag-running"), color = AutoFlowColors.Cyan)
        !plan.isEmpty -> GlassButton(title, { suggestions.dismiss(); asking = true }, Modifier.testTag(tag), small = true)
    }
    run?.takeIf { !it.busy }?.let { r ->
        if (r.saveError != null) GlassFact(AfIcons.Fill.Warn, r.saveError.text(LocalUiLanguage.current), iconColour = AutoFlowColors.Amber,
            textModifier = Modifier.testTag("$tag-save-failed"))
        else GlassFact(AfIcons.Fill.CheckCircle, tr(UiText.LEX_SUGGEST_DONE, "n" to r.added), iconColour = AutoFlowColors.Green, textModifier = Modifier.testTag("$tag-done"))
        if (r.unresolved > 0) GlassFact(AfIcons.Fill.Warn, tr(UiText.LEX_SUGGEST_NONE, "n" to r.unresolved, "e" to (r.error ?: "")),
            iconColour = AutoFlowColors.Amber, textModifier = Modifier.testTag("$tag-unresolved"))
        else if (r.error != null) GlassFact(AfIcons.Fill.Warn, tr(UiText.AI_DETAIL, "detail" to aiDetail(r.error)), iconColour = AutoFlowColors.Amber,
            textModifier = Modifier.testTag("$tag-error"))
    }
    if (asking) {
        val e = remember(plan) { plan.ask.takeIf { it.isNotEmpty() }?.let { suggestions.estimate(plan) } }
        val over = !manual && io.github.alalkipgen.autoflow.ui.jobs.overBudget(e)
        GlassDialog({ asking = false }, AfIcons.Fill.MagicWand, AutoFlowColors.Cyan, title, Modifier.testTag("$tag-dialog"), footer = {
            GlassDialogButtons(GlassDialogAction(tr(UiText.CANCEL), { asking = false }, tag = "$tag-cancel"),
                GlassDialogAction(tr(UiText.SEND), { suggestions.start(plan, saved, manual); asking = false }, ButtonKind.Primary, enabled = !over, tag = "$tag-go"))
        }) {
        if (e != null) {
            GlassFact(AfIcons.Regular.ListNumbers, tr(UiText.LEX_SUGGEST_WORDS, "n" to plan.ask.size), textModifier = Modifier.testTag("$tag-words"))
            GlassFact(AfIcons.Regular.TextAa, plan.ask.joinToString(", ") { it.word }, caption = true, colour = AutoFlowColors.Muted)
            GlassFact(AfIcons.Regular.Coins, tr(UiText.COST_RANGE, "lo" to grouped(e.lowTokens), "hi" to grouped(e.highTokens), "n" to e.requests),
                textModifier = Modifier.testTag("$tag-cost"))
            if (over) io.github.alalkipgen.autoflow.ui.jobs.RunBudgetOver(e, "$tag-cost-over")
        }
        if (plan.starter.isNotEmpty()) GlassFact(AfIcons.Regular.Check, tr(UiText.LEX_SUGGEST_STARTER, "n" to plan.starter.size),
            textModifier = Modifier.testTag("$tag-starter"))
        GlassFact(AfIcons.Regular.Info, tr(UiText.LEX_SUGGEST_INFO), caption = true, colour = AutoFlowColors.Muted)
        if (plan.ask.isNotEmpty()) io.github.alalkipgen.autoflow.ui.manual.ManualRunSwitch(manual, { manual = it }, "$tag-manual")
        }
    }
}

/** Why the Library did not take a run's suggestions: a damaged Library file says how to fix it, anything else keeps its detail. */
private fun saveFailed(e: Exception): UiNotice =
    if (e is io.github.alalkipgen.autoflow.core.library.LibraryDamagedException) UiNotice(UiText.LIBRARY_DAMAGED_NOT_SAVED)
    else UiNotice(UiText.SAVE_FAILED, "detail" to (e.message ?: e::class.simpleName.orEmpty()))
