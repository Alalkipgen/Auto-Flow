package io.github.alalkipgen.autoflow.core.flags

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FeatureFlagsTest {
    private val file = """
        { "schemaVersion": 1, "studioV2": false, "quickRecap": true, "prompts": { "v2": true },
          "labs": { "watchMode": true, "highlights": false } }
    """.trimIndent()

    @Test
    fun parsesTheBundledShape() {
        val f = FeatureFlags.parse(file)
        assertTrue(f.labs.watchMode)
        assertFalse(f.labs.highlights)
    }

    @Test
    fun missingOrBrokenFileTurnsEverythingOff() {
        assertEquals(FeatureFlags(), FeatureFlags.parse(null))
        assertEquals(FeatureFlags(), FeatureFlags.parse(""))
        assertEquals(FeatureFlags(), FeatureFlags.parse("{ not json"))
        assertTrue(FeatureFlags().asMap().values.none { it })
    }

    @Test
    fun unknownKeysInTheFileAreIgnored() {
        // C-6 (D-201): a file with the deleted `prompts` block still parses; so do ones with `labs.speakerDub` (F5 U-6g) and `labs.ocrSubtitles` (U-1).
        assertEquals(FeatureFlags.parse(file), FeatureFlags.parse(file.replace("\"prompts\": { \"v2\": true },", "")))
        assertEquals(FeatureFlags.parse(file), FeatureFlags.parse(file.replace("\"highlights\": false", "\"highlights\": false, \"speakerDub\": true")))
        assertEquals(FeatureFlags.parse(file), FeatureFlags.parse(file.replace("\"highlights\": false", "\"highlights\": false, \"ocrSubtitles\": true")))
        val f = FeatureFlags.parse("""{ "studioV2": true, "future": 3, "labs": { "somethingNew": true, "highlights": true } }""")
        assertTrue(f.labs.highlights)
        assertFalse(f.labs.watchMode)
    }

    @Test
    fun overridesWinOverTheFile() {
        val f = FeatureFlags.load(file, mapOf("labs.watchMode" to false))
        assertFalse(f.labs.watchMode)
        assertFalse(f.labs.highlights) // not overridden: kept from the file
        assertTrue(FeatureFlags.load(file, mapOf("labs.highlights" to true)).labs.highlights)
    }

    @Test
    fun unknownOverrideKeysAreIgnored() {
        // F1 (D-194): a settings file from before a flag was deleted still starts.
        assertEquals(FeatureFlags.parse(file), FeatureFlags.load(file, mapOf("labs.gone" to true, "old" to false, "studioV2" to true, "quickRecap" to false, "labs.dubbing" to false, "prompts.v2" to true,
            "labs.denoise" to true, "labs.speakerDub" to true, "labs.ocrSubtitles" to true)))
    }

    @Test
    fun everyFlagHasAnOverrideKey() {
        val keys = FeatureFlags().asMap().keys
        assertEquals(2, keys.size)
        assertTrue(FeatureFlags.LABS_WATCH_MODE in keys)
        assertTrue(FeatureFlags.LABS_HIGHLIGHTS in keys)
        val allOn = FeatureFlags().withOverrides(keys.associateWith { true })
        assertTrue(allOn.asMap().values.all { it })
    }
}
