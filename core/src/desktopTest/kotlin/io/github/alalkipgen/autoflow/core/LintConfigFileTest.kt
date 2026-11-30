package io.github.alalkipgen.autoflow.core

import io.github.alalkipgen.autoflow.core.config.LintConfig
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The shipped `config/lint.json` (P11-6a) reads, and equals the built-in defaults the app falls back to. */
class LintConfigFileTest {
    @Test
    fun theShippedFileEqualsTheDefaults() {
        assertEquals(LintConfig(), LintConfig.parse(File("../config/lint.json").readText()))
    }

    @Test
    fun missingBrokenOrNewerFilesNeverBreakStartUp() {
        assertEquals(LintConfig(), LintConfig.parse(null))
        assertEquals(LintConfig(), LintConfig.parse("{ not json"))
        val newer = LintConfig.parse("""{ "schemaVersion": 2, "maxSyllablesPerSecond": 3.5, "future": [] }""")
        assertEquals(3.5, newer.maxSyllablesPerSecond)
        assertEquals(LintConfig().endings, newer.endings)
    }
}
