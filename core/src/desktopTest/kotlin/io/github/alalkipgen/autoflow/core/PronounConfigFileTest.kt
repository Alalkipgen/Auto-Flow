package io.github.alalkipgen.autoflow.core

import io.github.alalkipgen.autoflow.core.config.PronounConfig
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The shipped `config/pronouns.json` (P12-4) reads, and equals the built-in defaults the app falls back to. */
class PronounConfigFileTest {
    @Test fun theShippedFileEqualsTheDefaults() {
        assertEquals(PronounConfig(), PronounConfig.parse(File("../config/pronouns.json").readText()))
    }

    @Test fun aMissingDamagedOrNewerFileFallsBackOrKeepsWhatItKnows() {
        assertEquals(PronounConfig(), PronounConfig.parse(null))
        assertEquals(PronounConfig(), PronounConfig.parse("{ not json"))
        val newer = PronounConfig.parse("""{ "schemaVersion": 2, "listenerGapMs": 5000, "future": [] }""")
        assertEquals(5_000, newer.listenerGapMs)
        assertEquals(PronounConfig().male, newer.male)
    }
}
