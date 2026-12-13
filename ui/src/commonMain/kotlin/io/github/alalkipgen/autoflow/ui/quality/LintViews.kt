package io.github.alalkipgen.autoflow.ui.quality

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.text.BurmeseLint
import io.github.alalkipgen.autoflow.core.text.LintFinding
import io.github.alalkipgen.autoflow.core.text.LintFix
import io.github.alalkipgen.autoflow.core.text.LintLine
import io.github.alalkipgen.autoflow.core.text.LintOptions
import io.github.alalkipgen.autoflow.core.text.LintRule
import io.github.alalkipgen.autoflow.core.text.LintSeverity
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.theme.AfSize
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import io.github.alalkipgen.autoflow.ui.theme.GlassShapes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Burmese lint in the app: [BurmeseLint] with `config/lint.json`. The app shell provides it
 * as [LocalLintChecks]; lint only warns and changes a text only through a
 * fix the user previews and applies. [lexicon] = what speech uses ([SpeechLexicon]): L1 looks after it, and L7 runs while it
 * reads numbers as words.
 */
class LintChecks(private val lint: BurmeseLint = BurmeseLint(), val lexicon: StateFlow<Lexicon> = MutableStateFlow(Lexicon.EMPTY),
    /** ✨ Fix flagged lines; null = no AI fix offered. */
    val fixes: LintFixes? = null) {
    /** L11's words and the listener gap (`config/pronouns.json`). */
    val pronouns: io.github.alalkipgen.autoflow.core.text.BurmesePronouns get() = lint.pronouns

    /** Findings by line id; [rules] null = every rule. */
    fun check(lines: List<LintLine>, options: LintOptions = LintOptions(), rules: Set<LintRule>? = null): Map<String, List<LintFinding>> =
        lint.check(lines, options).filter { rules == null || it.rule in rules }.groupBy { it.lineId }

    companion object {
        /** Subtitles are read, not spoken: the rules about what is on screen. */
        val SUBTITLE_RULES = setOf(LintRule.OTHER_SCRIPT, LintRule.ZAWGYI, LintRule.REPEAT, LintRule.FORMATTING)

        fun text(f: LintFinding, language: UiLanguage): String {
            val p = f.params
            return when (f.rule) {
                LintRule.LATIN -> UiText.LINT_LATIN.text(language) + " (“${p["p"].orEmpty()}”)"
                LintRule.OTHER_SCRIPT -> UiText.LINT_SCRIPT.text(language) + " (“${p["p"].orEmpty()}”)"
                LintRule.ZAWGYI -> UiText.LINT_ZAWGYI.text(language)
                LintRule.SAME_ENDING -> UiText.LINT_ENDING.text(language, "n" to (p["n"] ?: ""))
                LintRule.META_TALK -> UiText.LINT_META.text(language, "p" to (p["p"] ?: ""))
                LintRule.TOO_LONG -> UiText.LINT_LONG.text(language)
                LintRule.NUMBER -> UiText.NUMBERS_ASK.text(language, "w" to (p["w"] ?: ""))
                LintRule.REPEAT -> (if (f.messageKey == "lint_empty") UiText.LINT_EMPTY else UiText.LINT_REPEAT).text(language)
                LintRule.QUOTE -> UiText.LINT_QUOTE.text(language)
                LintRule.FORMATTING -> UiText.LINT_FORMAT.text(language)
                LintRule.PRONOUN -> when {
                    f.messageKey != "lint_pronoun_gender" -> UiText.LINT_PRONOUN_PAIR
                    p["g"] == "MALE" -> UiText.LINT_PRONOUN_MAN
                    else -> UiText.LINT_PRONOUN_WOMAN
                }.text(language, "p" to (p["p"] ?: ""), "w" to (p["w"] ?: ""))
            }
        }
    }
}

val LocalLintChecks = staticCompositionLocalOf<LintChecks?> { null }

/**
 * A line's lint pill (`⚠ n`, a 48 dp target) and its glass dialog: one fact per finding; a fix this line can take
 * ([fix] gives the whole new text, null = none here) shows Preview fix → the text before and after → Apply ([apply]).
 * [note]: where this screen fixes a finding elsewhere (Recap's Too long → ✨ Shorten), shown under it.
 */
@Composable
internal fun LintPill(findings: List<LintFinding>?, tag: String, fix: (LintFinding) -> String? = { null }, note: (LintFinding) -> UiText? = { null },
    apply: (LintFinding, String) -> Unit = { _, _ -> }) {
    if (findings.isNullOrEmpty()) return
    val language = LocalUiLanguage.current
    var open by remember(tag) { mutableStateOf(false) }
    var preview by remember(tag, findings) { mutableStateOf<LintFinding?>(null) }
    val title = tr(UiText.LINT_TITLE)
    val warn = findings.any { it.severity == LintSeverity.WARN }
    val said = "$title: " + tr(UiText.V3_ATTENTION_COUNT, "n" to findings.size)
    Box(Modifier.testTag(tag).sizeIn(minWidth = AfSize.Touch, minHeight = AfSize.Touch).clip(GlassShapes.Pill8)
        .clickable(role = Role.Button, onClickLabel = title) { open = true }
        .semantics(mergeDescendants = true) { contentDescription = said },
        contentAlignment = Alignment.Center) {
        GlassPill((if (warn) "⚠ " else "ⓘ ") + findings.size)
    }
    if (!open) return
    GlassDialog({ open = false }, AfIcons.Fill.Warn, AutoFlowColors.Amber, title, Modifier.testTag("$tag-dialog"), footer = {
        GlassDialogButtons(GlassDialogAction(tr(UiText.CLOSE), { open = false }, tag = "$tag-close"))
    }) {
        findings.forEachIndexed { i, f ->
            GlassFact(if (f.severity == LintSeverity.WARN) AfIcons.Fill.Warn else AfIcons.Fill.Info, My.breakSyllables(LintChecks.text(f, language)),
                iconColour = if (f.severity == LintSeverity.WARN) AutoFlowColors.Amber else AutoFlowColors.Muted, textModifier = Modifier.testTag("$tag-$i"))
            note(f)?.let { GlassFact(AfIcons.Regular.Info, My.breakSyllables(tr(it)), caption = true, colour = AutoFlowColors.Muted, textModifier = Modifier.testTag("$tag-$i-note")) }
            val fixed = if (f.fix == LintFix.DETERMINISTIC) fix(f) else null
            if (fixed != null) {
                if (preview != f) GlassButton(My.breakSyllables(tr(UiText.FIX_PREVIEW)), { preview = f }, Modifier.testTag("$tag-$i-preview"), small = true)
                else {
                    AfText(My.breakSyllables(fixed), Modifier.testTag("$tag-$i-after"))
                    GlassButton(My.breakSyllables(tr(UiText.APPLY)), { apply(f, fixed); preview = null; open = false }, Modifier.testTag("$tag-$i-apply"),
                        kind = ButtonKind.Primary, icon = AfIcons.Regular.Check, small = true)
                }
            }
        }
    }
}

/** "Only lines with warnings" (a glass filter chip with the count); shown while some line has a finding or it is on. */
@Composable
internal fun LintOnlyChip(on: Boolean, count: Int, onClick: () -> Unit, tag: String) {
    if (count == 0 && !on) return
    GlassFilterChip(My.breakSyllables(tr(UiText.LINT_ONLY)), on, onClick, Modifier.testTag(tag), count = count)
}

/** The span's text replaced inside [editable] (the line's own text, before the Lexicon), or null when it is not there. */
internal fun lintFixIn(editable: String, checked: String, f: LintFinding): String? {
    val suggestion = f.suggestion ?: return null
    if (editable == checked) return f.apply(editable)
    val start = f.start.coerceIn(0, checked.length)
    val flagged = checked.substring(start, f.end.coerceIn(start, checked.length)) // a finding that ends before it starts flags nothing
    val at = editable.indexOf(flagged).takeIf { flagged.isNotEmpty() && it >= 0 } ?: return null
    return editable.substring(0, at) + suggestion + editable.substring(at + flagged.length)
}
