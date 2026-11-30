package io.github.alalkipgen.autoflow.ai.prompts

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** P11-8c golden test: `docs/prompts/recap-presets.md` holds every preset module word for word (versioned prompts, R8). */
class ScriptPresetsFileTest {
    @Test fun theDocIsTheCodesText() {
        val doc = File("../docs/prompts/recap-presets.md").readText()
        assertEquals(ScriptPresetPrompts.catalog(), doc.substringAfter("```text\n").substringBefore("\n```"))
        assertEquals(true, "Version: `${ScriptPresetPrompts.VERSION}`" in doc)
    }
}
