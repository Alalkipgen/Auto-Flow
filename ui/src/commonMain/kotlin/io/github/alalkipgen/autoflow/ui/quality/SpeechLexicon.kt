package io.github.alalkipgen.autoflow.ui.quality

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.text.NumberSpeech
import io.github.alalkipgen.autoflow.ui.components.*
import io.github.alalkipgen.autoflow.ui.i18n.*
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.theme.AutoFlowColors
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The Lexicon speech uses (P11-5b, next-level §6.2): the library's entries, plus SAFE numbers as words while the open
 * project has "Read numbers as words" on (and flag `quality.numbersAsWords` is on). Recap, Dubbing and Voice & Audio
 * take it instead of the bare library Lexicon, so the speech text, its hash and the stale marks all follow the switch.
 */
class SpeechLexicon(
    private val library: StateFlow<Lexicon>,
    private val session: ProjectSession,
    private val numbers: NumberSpeech = NumberSpeech(),
    private val enabled: () -> Boolean = { true },
) {
    val projects: StateFlow<OpenProject?> get() = session.state

    fun of(lexicon: Lexicon, project: Project?): Lexicon =
        if (project?.settings?.numbersAsWords == true && enabled()) lexicon.copy(numbers = numbers) else lexicon.copy(numbers = null)

    /** Now, for a request about to be made (never a stale value). */
    fun current(): Lexicon = of(library.value, session.open?.project)

    /**
     * For screens that refresh when it changes. Derived without a coroutine — nothing is launched at start-up and there
     * is no dispatcher hop: [StateFlow.value] is always [current], and a collector gets each change in its own context,
     * so a saved Library edit reaches the open screens in the same turn.
     */
    val lexicon: StateFlow<Lexicon> = Derived()

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private inner class Derived : StateFlow<Lexicon> {
        override val value: Lexicon get() = current()
        override val replayCache: List<Lexicon> get() = listOf(value)
        override suspend fun collect(collector: FlowCollector<Lexicon>): Nothing {
            combine(library, session.state) { lex, open -> of(lex, open?.project) }.distinctUntilChanged().collect(collector)
            awaitCancellation()
        }
    }

    /** Saves the open project's switch; false when no project is open or the save failed. */
    fun setNumbers(on: Boolean): Boolean {
        val open = session.open ?: return false
        return session.update(open.dir, open.project.id) { it.copy(settings = it.settings.copy(numbersAsWords = on)) } is CoreResult.Ok
    }
}

/** Provided only while flag `quality.numbersAsWords` is on. */
val LocalSpeechLexicon = staticCompositionLocalOf<SpeechLexicon?> { null }

/** The open project's "Read numbers as words" switch with its hint (Recap / Dubbing Voice steps, Voice & Audio). */
@Composable
fun NumbersAsWordsRow(tag: String, modifier: Modifier = Modifier) {
    val speech = LocalSpeechLexicon.current ?: return
    val open by speech.projects.collectAsState()
    val project = open?.project ?: return
    Column(modifier) {
        GlassSwitchRow(My.breakSyllables(tr(UiText.NUMBERS_WORDS)), project.settings.numbersAsWords, { speech.setNumbers(it) }, Modifier.testTag(tag))
        AfText(My.breakSyllables(tr(UiText.NUMBERS_WORDS_INFO)), Modifier.testTag("$tag-info"), color = AutoFlowColors.Muted, type = AfType.Caption)
    }
}
