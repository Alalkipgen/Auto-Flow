package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ui.jobs.aiDetail
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.dubbing.DubShortener
import io.github.alalkipgen.autoflow.ai.dubbing.ShortenLine
import io.github.alalkipgen.autoflow.core.dubbing.DubFitKind
import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleDoc
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One Shorten suggestion: line [id] (#[n]) now says [old]; Gemini offers [new] for at most [maxChars]; [use] = chosen. */
data class DubShortenRow(val id: String, val n: Int, val old: String, val new: String, val maxChars: Int, val use: Boolean = false)

data class DubShortenUi(val dir: String? = null, val rows: List<DubShortenRow> = emptyList(), val busy: Boolean = false, val notice: UiNotice? = null)

/**
 * Shorten (docs/specs/dubbing.md): Gemini requests of at most [BATCH] lines whose take is TOO_LONG, each with
 * `maxChars = floor(chars × slot / take × 0.95)`. Each answered batch is shown at once while the next is asked; a failed
 * batch stops the rest with its notice and keeps the rows already shown. The answer is only shown, old next to new; the owner chooses per line
 * and **Use n lines** saves them as one new `st` version through [DubScriptModel] — a spoken-line change, so the
 * approval is cleared and only those lines need a new voice.
 */
class DubShortenModel(private val shortener: DubShortener?, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(DubShortenUi())
    val state: StateFlow<DubShortenUi> = _state.asStateFlow()
    val available: Boolean get() = shortener != null

    /** The lines Shorten would send: every TOO_LONG row with its limit. */
    fun lines(rows: List<DubVoiceRow>, doc: SubtitleDoc): List<ShortenLine> = rows.mapNotNull { r ->
        val take = r.take?.takeIf { r.fit?.kind == DubFitKind.TOO_LONG } ?: return@mapNotNull null
        val cue = doc.cues.firstOrNull { it.id == r.id } ?: return@mapNotNull null
        val spoken = DubRules.spoken(cue)
        ShortenLine(r.id, spoken, DubRules.maxChars(spoken.length, r.slotMs, take.ms))
    }

    fun ask(dir: String, rows: List<DubVoiceRow>, doc: SubtitleDoc): Job? {
        val s = shortener ?: return say(dir, UiNotice(UiText.GEMINI_UNAVAILABLE))
        val lines = lines(rows, doc).takeIf { it.isNotEmpty() } ?: return null
        if (_state.value.busy) return null
        _state.value = DubShortenUi(dir, busy = true)
        val numbers = rows.associate { it.id to it.n }
        return scope.launch {
            try {
                for (batch in lines.chunked(BATCH)) {
                    val r = try { s.shorten(batch) } catch (e: CancellationException) { throw e } catch (e: Exception) { AiResult.Failed("error", e.message ?: "") }
                    val notice = when (r) {
                        is AiResult.Ok -> null
                        is AiResult.RateLimited -> UiNotice(UiText.AI_DETAIL, "detail" to aiDetail(r.message))
                        is AiResult.Failed -> UiNotice(UiText.AI_DETAIL, "detail" to aiDetail(r.msg))
                        is AiResult.Deferred -> UiNotice(UiText.AI_DETAIL, "detail" to aiDetail(r.instruction))
                    }
                    if (r is AiResult.Ok) {
                        val add = batch.zip(r.value) { l, (_, new) -> DubShortenRow(l.id, numbers[l.id] ?: 0, l.spokenMy, new, l.maxChars) }
                        _state.update { if (it.dir == dir) it.copy(rows = it.rows + add) else it }
                    } else {
                        _state.update { if (it.dir == dir) it.copy(busy = false, notice = notice) else it }
                        break
                    }
                }
            } finally {
                // Done, failed or stopped (screen closed, Manual AI cancelled): Shorten can be asked again.
                _state.update { if (it.dir == dir && it.busy) it.copy(busy = false) else it }
            }
        }
    }

    fun toggle(id: String) { _state.value = _state.value.copy(rows = _state.value.rows.map { if (it.id == id) it.copy(use = !it.use) else it }) }

    /** Back: clears the answer, not while a batch is still asked. */
    fun dismiss() { if (!_state.value.busy) _state.value = DubShortenUi(_state.value.dir) }

    /** Saves the chosen lines whose spoken text is still what Shorten saw (once every batch is answered); true when a new version was saved. */
    fun use(script: DubScriptModel): Boolean {
        if (_state.value.busy) return false
        val doc = script.state.value.doc ?: return false
        val chosen = _state.value.rows.filter { r -> r.use && doc.cues.any { it.id == r.id && DubRules.spoken(it) == r.old } }
        if (chosen.isEmpty()) return false
        val ok = script.setSpoken(chosen.associate { it.id to it.new }, UiNotice(UiText.DUB_SHORTEN_USED, "n" to chosen.size))
        if (ok) dismiss()
        return ok
    }

    private fun say(dir: String, notice: UiNotice): Job? { _state.value = DubShortenUi(dir, notice = notice); return null }

    companion object {
        /** Lines per Gemini request: a long video's answers come back in parts, and one failure loses only its part. */
        const val BATCH = 30
    }
}
