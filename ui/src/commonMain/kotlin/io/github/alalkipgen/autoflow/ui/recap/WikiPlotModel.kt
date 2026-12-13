package io.github.alalkipgen.autoflow.ui.recap

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.ai.meta.WikiPlot
import io.github.alalkipgen.autoflow.ui.components.AfButton
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.AfTextField
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.LocalUiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The Find plot panel of one project ([key]): the [title] and [year] searched, the [candidates] found, [busy] while
 * asking and the last [notice] (nothing found, no plot section, no connection, added).
 */
data class WikiPlotUi(
    val key: String,
    val title: String = "",
    val year: String = "",
    val busy: Boolean = false,
    val candidates: List<WikiPlot.Candidate> = emptyList(),
    val notice: UiNotice? = null,
)

/**
 * Plot from Wikipedia in the Story summary: the owner searches English Wikipedia by title (and year), picks one of up
 * to five articles, and its plot section goes into the summary as editable text with the source line. Never automatic;
 * nothing found or no connection is a plain notice and blocks nothing.
 */
class WikiPlotModel(private val wiki: WikiPlot?, private val scope: CoroutineScope) {
    private val _ui = MutableStateFlow<WikiPlotUi?>(null)
    val ui: StateFlow<WikiPlotUi?> = _ui.asStateFlow()
    val offered: Boolean get() = wiki != null

    /** Opens the panel for project [key] with [title] (the project's name) to search. */
    fun open(key: String, title: String) { _ui.value = WikiPlotUi(key, title = title) }

    fun close() { if (_ui.value?.busy != true) _ui.value = null }

    fun setTitle(text: String) = _ui.update { it?.copy(title = text) }

    fun setYear(text: String) = _ui.update { it?.copy(year = text.filter(Char::isDigit).take(4)) }

    fun search(): Job? {
        val w = wiki ?: return null
        val now = _ui.value ?: return null
        if (now.busy || now.title.isBlank()) return null
        _ui.value = now.copy(busy = true, candidates = emptyList(), notice = UiNotice(UiText.WIKI_SEARCHING))
        return scope.launch {
            val r = w.search(now.title, now.year.toIntOrNull())
            _ui.update { s ->
                if (s?.key != now.key) s else when (r) {
                    is WikiPlot.Answer.Found -> s.copy(busy = false, candidates = r.value, notice = null)
                    WikiPlot.Answer.None -> s.copy(busy = false, notice = UiNotice(UiText.WIKI_NO_RESULT))
                    WikiPlot.Answer.Failed -> s.copy(busy = false, notice = UiNotice(UiText.WIKI_FAILED))
                }
            }
        }
    }

    /** Reads [candidate]'s plot and hands the summary text to [use]; the panel closes once it is in. */
    fun pick(candidate: WikiPlot.Candidate, use: (String) -> Unit): Job? {
        val w = wiki ?: return null
        val now = _ui.value ?: return null
        if (now.busy) return null
        _ui.value = now.copy(busy = true, notice = UiNotice(UiText.WIKI_READING, "title" to candidate.title))
        return scope.launch {
            val r = w.plot(candidate.title)
            if (_ui.value?.key != now.key) return@launch
            when (r) {
                is WikiPlot.Answer.Found -> {
                    use(r.value.summary)
                    _ui.value = null
                }
                WikiPlot.Answer.None -> _ui.update { it?.copy(busy = false, notice = UiNotice(UiText.WIKI_NO_PLOT, "title" to candidate.title)) }
                WikiPlot.Answer.Failed -> _ui.update { it?.copy(busy = false, notice = UiNotice(UiText.WIKI_FAILED)) }
            }
        }
    }

    companion object {
        /** The summary after a plot is added: the plot alone, or after what the owner already wrote. */
        fun summaryWith(summary: String, plot: String): String = if (summary.isBlank()) plot else summary.trimEnd() + "\n\n" + plot
    }
}

/** Find plot under the summary field: the button, then the title / year search and up to five articles to pick. */
@Composable
internal fun WikiPlotPanel(model: RecapModel, state: RecapUiState) {
    val wiki = model.wikiPlot
    if (!wiki.offered) return
    val ui by wiki.ui.collectAsState()
    val panel = ui?.takeIf { it.key == state.projectDir }
    if (panel == null) {
        AfButton(tr(UiText.WIKI_FIND_PLOT), { wiki.open(state.projectDir.orEmpty(), model.project()?.name.orEmpty()) }, Modifier.testTag("summary-find-plot"),
            enabled = !state.busy, icon = AfIcons.Regular.Search, small = true)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AfText(tr(UiText.WIKI_HINT), muted = true, size = 12.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AfTextField(panel.title, wiki::setTitle, tr(UiText.WIKI_TITLE), Modifier.weight(1f).testTag("wiki-title"), mono = false, enabled = !panel.busy)
            AfTextField(panel.year, wiki::setYear, tr(UiText.WIKI_YEAR), Modifier.width(96.dp).testTag("wiki-year"), mono = false, enabled = !panel.busy, number = true)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AfButton(tr(UiText.WIKI_SEARCH), { wiki.search() }, Modifier.testTag("wiki-search"), kind = ButtonKind.Primary,
                enabled = !panel.busy && panel.title.isNotBlank(), icon = AfIcons.Regular.Search, small = true)
            AfButton(tr(UiText.CLOSE), { wiki.close() }, Modifier.testTag("wiki-close"), enabled = !panel.busy, small = true)
        }
        panel.notice?.let { AfText(it.text(LocalUiLanguage.current), Modifier.testTag("wiki-notice"), muted = true) }
        panel.candidates.forEachIndexed { i, c ->
            Column(Modifier.fillMaxWidth().clickable(enabled = !panel.busy) {
                wiki.pick(c) { text -> model.setSummary(WikiPlotModel.summaryWith(model.state.value.summary, text)) }
            }.padding(vertical = 4.dp).testTag("wiki-candidate-$i")) {
                AfText(c.title, bold = true)
                if (c.description.isNotBlank()) AfText(c.description, muted = true, size = 12.sp)
            }
        }
    }
}
