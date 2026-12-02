package io.github.alalkipgen.autoflow.ai.prompts

import io.github.alalkipgen.autoflow.ai.recap.RecapBrief
import io.github.alalkipgen.autoflow.ai.recap.RecapPrompts
import io.github.alalkipgen.autoflow.ai.recap.SceneBrief
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import io.github.alalkipgen.autoflow.core.recap.ScriptCategory
import io.github.alalkipgen.autoflow.core.recap.ScriptPreset
import io.github.alalkipgen.autoflow.core.recap.ScriptTelling
import io.github.alalkipgen.autoflow.core.recap.ScriptTone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** P11-8c (D-155): Category × Tone × Telling modules in the Recap script prompt. */
class ScriptPresetPromptsTest {
    private val brief = RecapBrief("Film", "A long day.", RecapStyle.PLAIN, List(4) { SceneBrief(it * 10_000L, (it + 1) * 10_000L) })
    private val preset = ScriptPreset(ScriptCategory.MYSTERY, ScriptTone.DRAMATIC_HOOK, ScriptTelling.TO_THE_POINT)

    @Test fun noPresetSendsThePromptOfBefore() {
        for (v2 in listOf(PromptsV2(), PromptsV2(3.5))) {
            val p = RecapPrompts.prompt(brief, v2)
            assertEquals(p, RecapPrompts.prompt(brief.copy(preset = ScriptPreset()), v2))
            for (prefix in listOf("Content:", "Tone:", "Telling:")) assertFalse(p.lines().any { it.startsWith(prefix) }, prefix)
        }
    }

    @Test fun everyModuleIsOneDistinctLineWithItsPrefix() {
        val lines = ScriptPresetPrompts.catalog().lines()
        assertEquals(ScriptCategory.entries.size + ScriptTone.entries.size + ScriptTelling.entries.size, lines.size)
        assertEquals(lines.size, lines.toSet().size)
        ScriptCategory.entries.forEach { assertTrue(ScriptPresetPrompts.category(it).startsWith("Content: ")) }
        ScriptTone.entries.forEach { assertTrue(ScriptPresetPrompts.tone(it).startsWith("Tone: ")) }
        ScriptTelling.entries.forEach { assertTrue(ScriptPresetPrompts.telling(it).startsWith("Telling: ")) }
        // v2 rule 3: no module talks about the video or to the viewer.
        lines.forEach { l -> assertFalse("this video" in l.lowercase() || ("viewer" in l && "without talking to the viewer" !in l), l) }
    }

    @Test fun chosenModulesFollowTheRegisterLineInEveryPromptAndPart() {
        val chosen = brief.copy(preset = preset)
        val expected = listOf(ScriptPresetPrompts.category(preset.category!!), ScriptPresetPrompts.tone(preset.tone!!),
            ScriptPresetPrompts.telling(preset.telling!!))
        for (v2 in listOf(PromptsV2(), PromptsV2(3.5))) {
            val prompts = listOf(RecapPrompts.prompt(chosen, v2), RecapPrompts.partPrompt(chosen, 0..1, emptyList(), v2 = v2),
                RecapPrompts.partPrompt(chosen, 2..3, listOf("t2"), v2 = v2))
            for (p in prompts) {
                val lines = p.lines()
                val register = lines.indexOfFirst { it.startsWith("Register:") }
                assertEquals(expected, lines.subList(register + 1, register + 4), p)
                expected.forEach { e -> assertEquals(1, lines.count { it == e }) }
            }
        }
    }

    @Test fun onlyTheChosenPartsAreAdded() {
        assertEquals(listOf(ScriptPresetPrompts.tone(ScriptTone.CASUAL)), ScriptPresetPrompts.lines(ScriptPreset(tone = ScriptTone.CASUAL)))
        assertEquals(emptyList(), ScriptPresetPrompts.lines(ScriptPreset()))
    }
}
