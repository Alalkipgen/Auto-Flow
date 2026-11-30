package io.github.alalkipgen.autoflow.core

import io.github.alalkipgen.autoflow.core.config.SpeechConfig
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The shipped `config/speech.json` (P11-5a) reads, and equals the built-in defaults the app falls back to. */
class SpeechConfigFileTest {
    @Test
    fun theShippedFileEqualsTheDefaults() {
        assertEquals(SpeechConfig(), SpeechConfig.parse(File("../config/speech.json").readText()))
    }

    @Test
    fun missingBrokenOrNewerFilesNeverBreakStartUp() {
        assertEquals(SpeechConfig(), SpeechConfig.parse(null))
        assertEquals(SpeechConfig(), SpeechConfig.parse("{ not json"))
        val newer = SpeechConfig.parse("""{ "schemaVersion": 2, "numbers": { "percent": "%", "future": true }, "other": {} }""")
        assertEquals("%", newer.numbers.percent)
        assertEquals(SpeechConfig().numbers.units, newer.numbers.units)
    }
}
