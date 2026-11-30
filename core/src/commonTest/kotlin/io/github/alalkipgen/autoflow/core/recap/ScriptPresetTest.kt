package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.model.CoreJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P11-8c (D-155): the presets are optional data — older projects load unchanged and only chosen parts are written. */
class ScriptPresetTest {
    @Test fun aRecapWithoutPresetsWritesNoPresetKeyAndOldFilesLoad() {
        val text = CoreJson.encodeToString(RecapV2.serializer(), RecapV2())
        assertFalse("\"preset\"" in text, text)
        assertNull(CoreJson.decodeFromString(RecapV2.serializer(), text).preset)
    }

    @Test fun onlyTheChosenPartsAreWrittenAndReadBack() {
        val one = CoreJson.encodeToString(ScriptPreset.serializer(), ScriptPreset(tone = ScriptTone.CASUAL))
        assertEquals("""{"tone":"CASUAL"}""", one.filterNot { it.isWhitespace() })
        val all = ScriptPreset(ScriptCategory.ANIME, ScriptTone.DRAMATIC_HOOK, ScriptTelling.CONDENSED)
        val recap = RecapV2(preset = all)
        assertEquals(all, CoreJson.decodeFromString(RecapV2.serializer(), CoreJson.encodeToString(RecapV2.serializer(), recap)).preset)
    }

    @Test fun emptyMeansNothingChosen() {
        assertTrue(ScriptPreset().isEmpty)
        assertFalse(ScriptPreset(telling = ScriptTelling.MEDIUM).isEmpty)
    }
}
