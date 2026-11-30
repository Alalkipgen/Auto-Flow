package io.github.alalkipgen.autoflow.ui.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.Character
import io.github.alalkipgen.autoflow.core.prompt.CharacterBible
import io.github.alalkipgen.autoflow.ui.icons.AfIcon
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.AfTextField
import io.github.alalkipgen.autoflow.ui.theme.AfType
import io.github.alalkipgen.autoflow.ui.components.ButtonKind
import io.github.alalkipgen.autoflow.ui.components.GlassButton
import io.github.alalkipgen.autoflow.ui.components.GlassCollapsible
import io.github.alalkipgen.autoflow.ui.components.GlassFilterChip
import io.github.alalkipgen.autoflow.ui.components.GlassHairline
import io.github.alalkipgen.autoflow.ui.components.GlassIconButton
import io.github.alalkipgen.autoflow.ui.components.GlassPill
import io.github.alalkipgen.autoflow.ui.components.ToneChip
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.icons.AfIcons
import io.github.alalkipgen.autoflow.ui.projects.OpenProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import io.github.alalkipgen.autoflow.ui.theme.Tone
import kotlinx.coroutines.flow.StateFlow

/**
 * P11-11b (next-level §6.8, D-157): edits the open project's characters — the story memory every Recap script part and
 * Dubbing translation chunk reads. Each change is one read-modify-write of `project.json` ([ProjectSession.update]).
 * Entries made here are confirmed; [confirm] turns a Suggested one (made by the AI) into a locked fact.
 */
class StoryMemoryModel(private val session: ProjectSession) {
    val open: StateFlow<OpenProject?> get() = session.state

    private fun change(f: (List<Character>) -> List<Character>): Boolean {
        val o = session.open ?: return false
        return session.update(o.dir, o.project.id) { p -> p.copy(characters = f(p.characters)) } is CoreResult.Ok
    }

    /** A new confirmed character: the next free token (CHAR1…) and cast id (P001…). */
    fun add(): Boolean = change { it + Character(CharacterBible.nextToken(it), castId = nextCastId(it)) }
    fun remove(index: Int): Boolean = change { it.filterIndexed { i, _ -> i != index } }
    fun confirm(index: Int): Boolean = edit(index) { it.copy(confirmed = true) }

    /** Saves the typed texts: the name in the movie becomes a token (`JOHN`; blank keeps the old one), blank relations are not written. */
    fun saveTexts(index: Int, nameMy: String, original: String, relationsMy: String): Boolean = edit(index) {
        it.copy(nameMy = nameMy.trim(), token = CharacterBible.normalizeToken(original).ifEmpty { it.token },
            relationsMy = relationsMy.trim().ifEmpty { null })
    }

    /** Null = not said (never written). */
    fun setGender(index: Int, gender: CastGender?): Boolean = edit(index) { it.copy(gender = gender) }
    fun setAge(index: Int, age: CastAge?): Boolean = edit(index) { it.copy(ageGroup = age) }

    private fun edit(index: Int, f: (Character) -> Character): Boolean = change { list -> list.mapIndexed { i, c -> if (i == index) f(c) else c } }

    companion object {
        /** P001, P002… after the highest cast id in use. */
        fun nextCastId(existing: List<Character>): String =
            "P" + ((existing.mapNotNull { it.castId?.removePrefix("P")?.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString().padStart(3, '0')
    }
}

/** Provided while flag `prompts.storyMemory` is on (AppShell); null = no Characters card. */
val LocalStoryMemory = staticCompositionLocalOf<StoryMemoryModel?> { null }

/**
 * The Characters card (P11-11b): a [GlassCollapsible] with one block per character — cast id, a Confirmed (green) or
 * Suggested (amber, + Confirm) pill, the Burmese name, the name in the movie, gender and age chips, relations, Save —
 * and Add character. Shown on Recap's ✨ Write script options and on Dubbing's Translate step.
 */
@Composable
fun StoryMemoryCard(model: StoryMemoryModel, enabled: Boolean, modifier: Modifier = Modifier) {
    val open by model.open.collectAsState()
    val characters = open?.project?.characters.orEmpty()
    var expanded by remember(open?.dir) { mutableStateOf(characters.any { !it.confirmed }) }
    GlassCollapsible(My.breakSyllables(tr(UiText.STORY_MEMORY_TITLE, "n" to characters.size)), expanded, { expanded = !expanded },
        modifier.testTag("story-memory")) {
        AfText(My.breakSyllables(tr(UiText.STORY_MEMORY_HELP)), muted = true, type = AfType.Caption)
        characters.forEachIndexed { i, c ->
            key(open?.dir, i) { CastBlock(model, i, c, enabled) }
            GlassHairline()
        }
        GlassButton(My.breakSyllables(tr(UiText.ADD_CHARACTER)), { model.add() }, Modifier.testTag("story-memory-add"), enabled = enabled,
            icon = AfIcons.Regular.UserPlus, small = true)
    }
}

@Composable
private fun CastBlock(model: StoryMemoryModel, i: Int, c: Character, enabled: Boolean) {
    var name by remember(c.nameMy) { mutableStateOf(c.nameMy) }
    var original by remember(c.token) { mutableStateOf(c.token) }
    var relations by remember(c.relationsMy) { mutableStateOf(c.relationsMy.orEmpty()) }
    Column(Modifier.fillMaxWidth().testTag("cast-$i"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WrapRow {
            c.castId?.let { GlassPill(it) }
            val state = tr(if (c.confirmed) UiText.CAST_CONFIRMED else UiText.CAST_SUGGESTED)
            ToneChip(state, if (c.confirmed) Tone.Success else Tone.Warning,
                Modifier.testTag("cast-state-$i").semantics { stateDescription = if (c.confirmed) "confirmed" else "suggested" },
                if (c.confirmed) AfIcons.Regular.Check else AfIcons.Regular.Spark)
            if (!c.confirmed) GlassButton(My.breakSyllables(tr(UiText.CAST_CONFIRM)), { model.confirm(i) }, Modifier.testTag("cast-confirm-$i"),
                kind = ButtonKind.Primary, enabled = enabled, icon = AfIcons.Regular.Check, small = true)
            GlassIconButton(AfIcons.Regular.Trash, tr(UiText.CAST_REMOVE), { model.remove(i) }, Modifier.testTag("cast-remove-$i"), enabled = enabled)
        }
        AfTextField(name, { name = it }, tr(UiText.CHARACTER_NAME_HINT), Modifier.fillMaxWidth().testTag("cast-name-$i"), mono = false,
            enabled = enabled, glass = true)
        AfTextField(original, { original = it }, tr(UiText.CAST_ORIGINAL_HINT), Modifier.fillMaxWidth().testTag("cast-original-$i"),
            mono = false, enabled = enabled, glass = true)
        AfText(My.breakSyllables(tr(UiText.CAST_GENDER)), muted = true, type = AfType.Caption)
        WrapRow(Modifier.testTag("cast-gender-$i")) {
            listOf(null to UiText.CAST_NOT_SAID, CastGender.MALE to UiText.CAST_MALE, CastGender.FEMALE to UiText.CAST_FEMALE).forEach { (g, label) ->
                val on = (c.gender?.takeIf { it != CastGender.UNKNOWN }) == g
                Chip(tr(label), on, enabled) { model.setGender(i, g) }
            }
        }
        AfText(My.breakSyllables(tr(UiText.CAST_AGE)), muted = true, type = AfType.Caption)
        WrapRow(Modifier.testTag("cast-age-$i")) {
            listOf(null to UiText.CAST_NOT_SAID, CastAge.CHILD to UiText.CAST_CHILD, CastAge.ADULT to UiText.CAST_ADULT,
                CastAge.ELDER to UiText.CAST_ELDER).forEach { (a, label) ->
                val on = (c.ageGroup?.takeIf { it != CastAge.UNKNOWN }) == a
                Chip(tr(label), on, enabled) { model.setAge(i, a) }
            }
        }
        AfTextField(relations, { relations = it }, tr(UiText.CAST_RELATIONS_HINT), Modifier.fillMaxWidth().testTag("cast-relations-$i"),
            mono = false, enabled = enabled, glass = true)
        if (name != c.nameMy || original != c.token || relations != c.relationsMy.orEmpty()) {
            GlassButton(My.breakSyllables(tr(UiText.SAVE)), { model.saveTexts(i, name, original, relations) }, Modifier.testTag("cast-save-$i"),
                enabled = enabled, icon = AfIcons.Regular.Check, small = true)
        }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) =
    GlassFilterChip(My.breakSyllables(text), selected, onClick, enabled = enabled,
        leading = if (selected) ({ ink -> AfIcon(AfIcons.Regular.Check, tint = ink, size = 16.dp) }) else null)
