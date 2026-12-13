package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.recap.RecapShortenBlock
import io.github.alalkipgen.autoflow.ai.recap.RecapShortener
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.model.Character
import io.github.alalkipgen.autoflow.core.recap.FitChoice
import io.github.alalkipgen.autoflow.core.recap.FitRow
import io.github.alalkipgen.autoflow.core.recap.RecapFit
import io.github.alalkipgen.autoflow.core.recap.RecapRegister
import io.github.alalkipgen.autoflow.core.recap.RecapStory
import io.github.alalkipgen.autoflow.core.recap.SmartFitConfig
import io.github.alalkipgen.autoflow.core.text.ShortenTarget
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.jobs.aiDetail
import io.github.alalkipgen.autoflow.ui.quality.grouped
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A block ✨ Shorten sends: [block] for the AI, its number [n] on screen, and whether its text is the block's Speak as ([speak]). */
data class RecapShortenAsk(val block: RecapShortenBlock, val n: Int, val speak: Boolean = false)

/**
 * One suggestion: block [id] (#[n]) says [old]; the AI offers [new], [syllables] long for at most [max]; [speak] = [old] is
 * its Speak as text (Apply clears it); [applied] = Apply went through, [stale] = the block changed since.
 */
data class RecapShortenRow(val id: String, val n: Int, val old: String, val new: String, val syllables: Int, val max: Int,
    val speak: Boolean = false, val applied: Boolean = false, val stale: Boolean = false)

/** The run of one screen and project ([key]): [busy] while asking, then the suggestions and how many blocks came back unusable. */
data class RecapShortenRun(val key: String, val busy: Boolean = true, val rows: List<RecapShortenRow> = emptyList(), val unresolved: Int = 0,
    val error: String? = null)

/**
 * ✨ Shorten for Recap blocks: for each block whose current take is too long for every fit (Recommended fit is
 * EXTEND), asks [RecapShortener] for a text of at most `floor(S × room ÷ take × 0.95)` syllables ([asks]), [BATCH]
 * blocks per request. The answers are suggestions shown old next to new; nothing changes until the owner applies a block
 * ([RecapModel.applyShortened]), which saves it as the block's text, clears its Speak as and leaves its take stale.
 * One run at a time.
 */
class RecapShortenModel(private val shortener: RecapShortener?, private val scope: CoroutineScope, private val rates: CostRates = CostRates()) {
    private val _run = MutableStateFlow<RecapShortenRun?>(null)
    val run: StateFlow<RecapShortenRun?> = _run.asStateFlow()
    val available: Boolean get() = shortener != null

    /** What the run sends and about what comes back (at most the same text), one request per [BATCH] blocks. */
    fun estimate(asks: List<RecapShortenAsk>): CostEstimate {
        val chars = asks.sumOf { it.block.textMy.length.toLong() }
        return CostEstimate.textRun(chars, chars, (asks.size + BATCH - 1) / BATCH, rates)
    }

    /** [manual]: Manual AI for this run — each request waits for a pasted answer. */
    fun start(key: String, asks: List<RecapShortenAsk>, register: RecapRegister, names: List<String>, manual: Boolean = false): Job? {
        val s = shortener ?: return null
        if (asks.isEmpty() || _run.value?.busy == true) return null
        _run.value = RecapShortenRun(key)
        return scope.launch(io.github.alalkipgen.autoflow.ai.manual.ManualRun.of(manual)) {
            try {
                for (chunk in asks.chunked(BATCH)) {
                    val r = try { s.shorten(chunk.map { it.block }, register, names) } catch (e: CancellationException) { throw e } catch (e: Exception) { AiResult.Failed("error", e.message ?: "") }
                    if (r is AiResult.Ok) _run.update { run -> run?.takeIf { it.key == key }?.copy(
                        rows = run.rows + chunk.mapNotNull { a -> r.value.texts[a.block.id]?.takeIf { it != a.block.textMy }?.let {
                            RecapShortenRow(a.block.id, a.n, a.block.textMy, it, AudioCheck.syllables(it), a.block.maxSyllables, a.speak) } },
                        unresolved = run.unresolved + r.value.unresolved.size, error = run.error ?: r.value.unresolved.values.firstOrNull()) ?: run }
                    else {
                        val error = when (r) {
                            is AiResult.RateLimited -> r.message.ifBlank { "rate limited" }
                            is AiResult.Failed -> r.msg.ifBlank { r.code }
                            is AiResult.Deferred -> r.instruction
                            is AiResult.Ok -> null
                        }
                        _run.update { run -> run?.takeIf { it.key == key }?.copy(busy = false, error = error) ?: run }
                        break
                    }
                }
                _run.update { run -> if (run?.key == key) run.copy(busy = false) else run }
            } finally {
                // Stopped (Manual AI cancelled, the app closing): Shorten can be asked again.
                _run.update { r -> if (r?.busy == true) null else r }
            }
        }
    }

    /**
     * After Apply: [ok] = the block took the new text, false = it had changed since (not applied). Once no row is left to
     * apply and nothing went wrong, the answer closes.
     */
    fun applied(id: String, ok: Boolean) {
        _run.update { r -> r?.copy(rows = r.rows.map { if (it.id == id) it.copy(applied = ok, stale = !ok) else it })
            ?.takeUnless { n -> n.rows.all { it.applied } && n.unresolved == 0 && n.error == null } }
    }

    fun dismiss() { if (_run.value?.busy != true) _run.value = null }

    companion object {
        /** Blocks per request: a long recap's answers come back in parts, and one failure loses only its part. */
        const val BATCH = 30

        /**
         * The blocks ✨ Shorten would send for [rows]: each one Recommended fit calls EXTEND, with the text its voice says
         * (Speak as, else the text) and at most `floor(S × room ÷ take × 0.95)` syllables ([ShortenTarget], room =
         * [RecapFit.roomMs]: the longest take Smart Fit can still hold there).
         */
        fun asks(story: RecapStory, rows: List<FitRow>, fit: SmartFitConfig): List<RecapShortenAsk> = rows.mapNotNull { row ->
            val take = row.takeMs?.takeIf { row.recommended == FitChoice.EXTEND } ?: return@mapNotNull null
            val b = story.blocks.firstOrNull { it.id == row.block } ?: return@mapNotNull null
            val speak = b.speakMy?.trim()?.takeIf { it.isNotEmpty() }
            val text = speak ?: b.textMy.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val units = AudioCheck.syllables(text)
            val max = ShortenTarget.max(units, RecapFit.roomMs(row.sceneMs, row.speedLimit, fit, row.leadMs), take)
            if (max >= units) null else RecapShortenAsk(RecapShortenBlock(b.id, text, max), row.segment + 1, speak != null)
        }

        /** The confirmed names of [characters] in Myanmar script: the names list ✨ Shorten sends. */
        fun names(characters: List<Character>): List<String> =
            characters.filter { it.confirmed && it.nameMy.isNotBlank() }.map { it.nameMy.trim() }.distinct()
    }
}

/**
 * The ✨ Shorten button ([label]) with its approval dialog (blocks, token range, run budget, Manual AI) and, once answered,
 * the suggestions: each block's text before → after with its syllables and Apply. [glass] = the Studio look.
 */
@Composable
internal fun RecapShortenButton(model: RecapModel, key: String, asks: List<RecapShortenAsk>, label: String, enabled: Boolean, tag: String,
    glass: Boolean = false) {
    val shorten = model.shorten
    val run by shorten.run.collectAsState()
    val mine = run?.takeIf { it.key == key }
    var asking by remember(key) { mutableStateOf(false) }
    var manual by remember(key) { mutableStateOf(false) }
    if (!shorten.available || (asks.isEmpty() && mine == null)) return
    val title = My.breakSyllables(tr(UiText.RECAP_SHORTEN))
    if (mine?.busy == true) AfText(My.breakSyllables(tr(UiText.RECAP_SHORTEN_RUNNING)), Modifier.testTag("$tag-running"), color = AutoFlowColors.Cyan)
    else if (asks.isNotEmpty()) {
        val go = { shorten.dismiss(); asking = true }
        val can = enabled && run?.busy != true
        if (glass) GlassButton(My.breakSyllables(label), go, Modifier.testTag(tag), enabled = can, small = true)
        else AfButton(label, go, Modifier.testTag(tag), enabled = can, small = true)
    }
    if (asking) {
        val e = remember(asks) { shorten.estimate(asks) }
        val over = !manual && io.github.alalkipgen.autoflow.ui.jobs.overBudget(e)
        GlassDialog({ asking = false }, AfIcons.Fill.MagicWand, AutoFlowColors.Cyan, title, Modifier.testTag("$tag-dialog"), footer = {
            GlassDialogButtons(GlassDialogAction(tr(UiText.CANCEL), { asking = false }, tag = "$tag-cancel"),
                GlassDialogAction(tr(UiText.SEND), { model.shortenBlocks(key, asks, manual); asking = false }, ButtonKind.Primary, enabled = !over,
                    tag = "$tag-go"))
        }) {
            GlassFact(AfIcons.Regular.ListNumbers, tr(UiText.RECAP_SHORTEN_BLOCKS, "n" to asks.size), textModifier = Modifier.testTag("$tag-blocks"))
            GlassFact(AfIcons.Regular.Coins, tr(UiText.COST_RANGE, "lo" to grouped(e.lowTokens), "hi" to grouped(e.highTokens), "n" to e.requests),
                textModifier = Modifier.testTag("$tag-cost"))
            if (over) io.github.alalkipgen.autoflow.ui.jobs.RunBudgetOver(e, "$tag-cost-over")
            GlassFact(AfIcons.Regular.Info, tr(UiText.RECAP_SHORTEN_INFO), caption = true, colour = AutoFlowColors.Muted)
            io.github.alalkipgen.autoflow.ui.manual.ManualRunSwitch(manual, { manual = it }, "$tag-manual")
        }
    }
    if (mine == null || mine.busy) return
    GlassDialog({ shorten.dismiss() }, AfIcons.Fill.MagicWand, AutoFlowColors.Cyan, title, Modifier.testTag("$tag-result"), footer = {
        GlassDialogButtons(GlassDialogAction(tr(UiText.CLOSE), { shorten.dismiss() }, tag = "$tag-close"))
    }) {
        mine.rows.forEach { row ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AfText(My.breakSyllables(tr(UiText.RECAP_SHORTEN_BLOCK, "n" to row.n, "len" to row.syllables, "max" to row.max)), bold = true,
                    type = AfType.Caption)
                AfText(My.breakSyllables(row.old), muted = true, decoration = TextDecoration.LineThrough)
                AfText(My.breakSyllables(row.new), Modifier.testTag("$tag-${row.id}-new"))
                when {
                    row.applied -> GlassFact(AfIcons.Fill.CheckCircle, tr(UiText.LINT_FIX_APPLIED), iconColour = AutoFlowColors.Green,
                        textModifier = Modifier.testTag("$tag-${row.id}-applied"))
                    row.stale -> GlassFact(AfIcons.Fill.Warn, tr(UiText.LINT_FIX_CHANGED), iconColour = AutoFlowColors.Amber,
                        textModifier = Modifier.testTag("$tag-${row.id}-stale"))
                    else -> {
                        if (row.speak) GlassFact(AfIcons.Regular.Info, tr(UiText.RECAP_SHORTEN_SPEAK_CLEARED), caption = true, colour = AutoFlowColors.Muted,
                            textModifier = Modifier.testTag("$tag-${row.id}-speak"))
                        GlassButton(My.breakSyllables(tr(UiText.APPLY)), { shorten.applied(row.id, model.applyShortened(row)) },
                            Modifier.testTag("$tag-${row.id}-apply"), kind = ButtonKind.Primary, icon = AfIcons.Regular.Check, small = true, enabled = enabled)
                    }
                }
            }
        }
        if (mine.unresolved > 0) GlassFact(AfIcons.Fill.Warn, tr(UiText.RECAP_SHORTEN_NOT_DONE, "n" to mine.unresolved, "e" to (mine.error ?: "")),
            iconColour = AutoFlowColors.Amber, textModifier = Modifier.testTag("$tag-unresolved"))
        else if (mine.error != null) GlassFact(AfIcons.Fill.Warn, tr(UiText.AI_DETAIL, "detail" to aiDetail(mine.error)), iconColour = AutoFlowColors.Amber,
            textModifier = Modifier.testTag("$tag-error"))
        else if (mine.rows.isEmpty()) GlassFact(AfIcons.Regular.Info, tr(UiText.LINT_FIX_SAME), textModifier = Modifier.testTag("$tag-same"))
    }
}
