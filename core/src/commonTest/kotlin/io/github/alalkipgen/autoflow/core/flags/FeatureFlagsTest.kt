package io.github.alalkipgen.autoflow.core.flags

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FeatureFlagsTest {
    private val file = """
        { "schemaVersion": 1, "studioV2": false, "quickRecap": true,
          "labs": { "watchMode": false, "denoise": true, "speakerDub": false } }
    """.trimIndent()

    @Test
    fun parsesTheBundledShape() {
        val f = FeatureFlags.parse(file)
        assertFalse(f.studioV2)
        assertTrue(f.labs.denoise)
        assertFalse(f.labs.speakerDub)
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
        val f = FeatureFlags.parse("""{ "studioV2": true, "future": 3, "labs": { "somethingNew": true } }""")
        assertTrue(f.studioV2)
        assertFalse(f.labs.watchMode)
    }

    @Test
    fun overridesWinOverTheFile() {
        val f = FeatureFlags.load(file, mapOf("studioV2" to true, "labs.denoise" to false, "labs.watchMode" to true))
        assertTrue(f.studioV2)
        assertFalse(f.labs.denoise)
        assertTrue(f.labs.watchMode)
        assertFalse(f.labs.speakerDub) // not overridden: kept from the file
    }

    @Test
    fun unknownOverrideKeysAreIgnored() {
        // F1 (D-194): a settings file from before a flag was deleted still starts.
        assertEquals(FeatureFlags.parse(file), FeatureFlags.load(file, mapOf("labs.gone" to true, "old" to false, "quickRecap" to false, "labs.dubbing" to false)))
    }

    @Test
    fun everyFlagHasAnOverrideKey() {
        val keys = FeatureFlags().asMap().keys
        assertEquals(8, keys.size)
        assertTrue(FeatureFlags.LABS_SPEAKER_DUB in keys)
        assertTrue(FeatureFlags.LABS_WATCH_MODE in keys)
        assertTrue(FeatureFlags.LABS_MANUAL_AI in keys)
        assertTrue(FeatureFlags.LABS_HIGHLIGHTS in keys)
        assertTrue(FeatureFlags.LABS_DENOISE in keys)
        assertTrue(FeatureFlags.LABS_OCR_SUBTITLES in keys)
        assertTrue(FeatureFlags.PROMPTS_V2 in keys)
        val allOn = FeatureFlags().withOverrides(keys.associateWith { true })
        assertTrue(allOn.asMap().values.all { it })
    }
}
