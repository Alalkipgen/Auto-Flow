package io.github.alalkipgen.autoflow.ui.export

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.ai.subtitles.TranslateBrief
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.lyrics.CaptionLangs
import io.github.alalkipgen.autoflow.core.lyrics.LyricTranslation
import io.github.alalkipgen.autoflow.core.lyrics.LyricTranslations
import io.github.alalkipgen.autoflow.core.lyrics.LyricsLanguage
import io.github.alalkipgen.autoflow.core.model.SceneLang
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.dubbing.DubOptionChip
import io.github.alalkipgen.autoflow.ui.dubbing.InsetOptions
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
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

/** The caption-languages box — [confirm] = lines the confirm card offers to translate; [busy] while it runs. */
data class MvCaptionsUi(val dir: String? = null, val confirm: Int? = null, val busy: Boolean = false, val notice: UiNotice? = null,
    val ok: Boolean = false)

/**
 * Which languages the Music Video captions show, and the lyric translation behind them. The AI is
 * called only from the confirm card ("Translate N lines"), only for lines with no Burmese yet (a lyric change sends
 * just the new or changed lines), with the Subtitles translator; translations are saved by original line and never
 * replaced. The original lyrics stay as they are.
 */
class MvCaptionsModel(
    private val session: ProjectSession,
    private val translator: SubtitleTranslator?,
    private val scope: CoroutineScope,
    private val config: ToolsConfig = ToolsConfig(),
) {
    private val _state = MutableStateFlow(MvCaptionsUi())
    val state: StateFlow<MvCaptionsUi> = _state.asStateFlow()
    val canTranslate: Boolean get() = translator != null

    fun langs(open: OpenProject? = session.open): CaptionLangs = open?.project?.settings?.captionLangs ?: CaptionLangs.ORIGINAL

    /** The lyrics are Burmese already: there is nothing to translate them into. */
    fun burmese(): Boolean = LyricsLanguage.detect(session.readLyrics()) == SceneLang.BURMESE

    /** The sung lines with no Burmese yet. */
    fun missing(open: OpenProject? = session.open): List<String> =
        open?.let { LyricTranslations.missing(session.readLyrics(), it.project.shots, it.project.lyricTranslations) }.orEmpty()

    /** Saves the languages; a translated choice with untranslated lines opens the confirm card (no AI call yet). */
    fun setLangs(langs: CaptionLangs) {
        val open = session.open ?: return
        if (langs != CaptionLangs.ORIGINAL && burmese()) return
        session.update(open.dir, open.project.id) { it.copy(settings = it.settings.copy(captionLangs = langs)) }
        if (langs != CaptionLangs.ORIGINAL) askTranslate() else _state.update { MvCaptionsUi(open.dir) }
    }

    fun askTranslate() {
        val dir = session.open?.dir ?: return
        if (_state.value.busy || translator == null) return
        val n = missing().size
        _state.update { MvCaptionsUi(dir, confirm = n.takeIf { it > 0 }) }
    }

    fun cancel() = _state.update { it.copy(confirm = null) }

    /**
     * Translate (from the confirm card): the missing lines in batches, each batch saved as it comes back. [manual]:
     * Manual AI for this run — each batch waits for a pasted answer.
     */
    fun translate(manual: Boolean = false): Job? {
        val open = session.open ?: return null
        val t = translator ?: return null
        if (_state.value.busy) return null
        val lines = missing(open).takeIf { it.isNotEmpty() } ?: return null.also { _state.update { MvCaptionsUi(open.dir) } }
        _state.value = MvCaptionsUi(open.dir, busy = true)
        val lang = if (LyricsLanguage.detect(session.readLyrics()) == SceneLang.ENGLISH) "en" else null
        return scope.launch(io.github.alalkipgen.autoflow.ai.manual.ManualRun.of(manual)) {
            var done = 0
            try {
                for (chunk in lines.chunked(config.translate.batchLines.coerceAtLeast(1))) {
                    val brief = TranslateBrief(lang, config.translate.style, lines = chunk.mapIndexed { i, l -> "l${done + i + 1}" to l })
                    val answer = try { t.translate(brief) } catch (e: CancellationException) { throw e } catch (e: Exception) { AiResult.Failed("error", e.message ?: "") }
                    val reason = when (answer) {
                        is AiResult.Ok -> {
                            val byId = answer.value.toMap()
                            val fresh = brief.lines.mapNotNull { (id, line) -> byId[id]?.takeIf { it.isNotBlank() }?.let { LyricTranslation(line, it.trim()) } }
                            // A batch counts only once it is in the project.
                            when (val saved = session.update(open.dir, open.project.id) { p -> p.copy(lyricTranslations = LyricTranslations.merge(p.lyricTranslations, fresh)) }) {
                                is CoreResult.Ok -> { done += fresh.size; null }
                                is CoreResult.Err -> saved.error.message
                            }
                        }
                        is AiResult.RateLimited -> answer.message.ifBlank { "rate limited" }
                        is AiResult.Failed -> answer.msg.ifBlank { answer.code }
                        is AiResult.Deferred -> answer.instruction
                    }
                    if (reason != null) {
                        _state.value = MvCaptionsUi(open.dir, notice = UiNotice(UiText.MV_TRANSLATE_FAILED, "n" to done, "detail" to reason))
                        return@launch
                    }
                }
                _state.value = MvCaptionsUi(open.dir, notice = UiNotice(UiText.MV_TRANSLATED, "n" to done), ok = true)
            } finally {
                // Stopped (Manual AI cancelled, the app closing): Translate can be asked again.
                _state.update { if (it.dir == open.dir && it.busy) it.copy(busy = false) else it }
            }
        }
    }
}

/**
 * Caption languages — Original (default) / Original + Burmese / Burmese only; the confirm card before
 * any translation, "N lines have no Burmese yet" after a lyric change, and the answer.
 */
@Composable
internal fun MvCaptionLangs(model: MvCaptionsModel, project: OpenProject?) {
    var open by rememberSaveable { mutableStateOf(false) }
    val s by model.state.collectAsState()
    val said = s.takeIf { it.dir == project?.dir } ?: MvCaptionsUi()
    val langs = model.langs(project)
    val burmese = remember(project) { model.burmese() }
    val missing = remember(project) { model.missing(project).size }
    GlassCollapsible(tr(UiText.MV_CAPTION_LANGS), open, { open = !open }, Modifier.testTag("mv-caption-langs")) {
        WrapRow {
            listOf(CaptionLangs.ORIGINAL to UiText.MV_CAPTIONS_ORIGINAL, CaptionLangs.BOTH to UiText.MV_CAPTIONS_BOTH,
                CaptionLangs.TRANSLATION to UiText.MV_CAPTIONS_TRANSLATION).forEach { (l, label) ->
                DubOptionChip(tr(label), langs == l, { model.setLangs(l) }, "mv-captions-${l.name}",
                    !said.busy && (l == CaptionLangs.ORIGINAL || (!burmese && model.canTranslate)))
            }
        }
        when {
            burmese -> AfText(My.breakSyllables(tr(UiText.MV_CAPTIONS_ALREADY_MY)), muted = true, type = AfType.Caption)
            !model.canTranslate -> AfText(My.breakSyllables(tr(UiText.MV_CAPTIONS_NO_AI)), muted = true, type = AfType.Caption)
            said.busy -> AfText(My.breakSyllables(tr(UiText.MV_TRANSLATING)), Modifier.testTag("mv-translating"), muted = true, type = AfType.Caption)
            said.confirm != null -> InsetOptions(Modifier.testTag("mv-translate-card")) {
                AfText(My.breakSyllables(tr(UiText.MV_TRANSLATE_CONFIRM, "n" to said.confirm)), type = AfType.Body)
                var manual by remember { mutableStateOf(false) }
                io.github.alalkipgen.autoflow.ui.manual.ManualRunSwitch(manual, { manual = it }, "mv-translate-manual")
                WrapRow {
                    GlassButton(My.breakSyllables(tr(UiText.MV_TRANSLATE_GO)), { model.translate(manual) }, Modifier.testTag("mv-translate-confirm"),
                        kind = ButtonKind.Primary, icon = AfIcons.Regular.Check, small = true)
                    GlassButton(tr(UiText.CANCEL), { model.cancel() }, Modifier.testTag("mv-translate-cancel"), small = true)
                }
            }
            langs != CaptionLangs.ORIGINAL && missing > 0 -> WrapRow {
                AfText(My.breakSyllables(tr(UiText.MV_CAPTIONS_MISSING, "n" to missing)), Modifier.testTag("mv-captions-missing"), muted = true,
                    type = AfType.Caption)
                GlassButton(My.breakSyllables(tr(UiText.MV_TRANSLATE_LINES, "n" to missing)), { model.askTranslate() },
                    Modifier.testTag("mv-translate"), small = true)
            }
        }
        said.notice?.let {
            GlassCallout(if (said.ok) AfIcons.Fill.CheckCircle else AfIcons.Fill.Warn, My.breakSyllables(it.text(LocalUiLanguage.current)),
                if (said.ok) AutoFlowColors.Green else AutoFlowColors.Amber, textModifier = Modifier.testTag("mv-translate-notice"))
        }
    }
}
