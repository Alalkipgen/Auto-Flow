package io.github.alalkipgen.autoflow.core

import io.github.alalkipgen.autoflow.core.config.AudioCheckConfig
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The shipped `config/audio-check.json` (P11-2a) reads, and equals the built-in defaults the app falls back to. */
class AudioCheckConfigFileTest {
    @Test
    fun theShippedFileEqualsTheDefaults() {
        assertEquals(AudioCheckConfig(), AudioCheckConfig.parse(File("../config/audio-check.json").readText()))
    }

    @Test
    fun missingBrokenOrNewerFilesNeverBreakStartUp() {
        assertEquals(AudioCheckConfig(), AudioCheckConfig.parse(null))
        assertEquals(AudioCheckConfig(), AudioCheckConfig.parse("{ not json"))
        assertEquals(AudioCheckConfig(schemaVersion = 2, maxPauseSec = 1.5), AudioCheckConfig.parse("""{ "schemaVersion": 2, "maxPauseSec": 1.5, "future": true }"""))
    }
}
