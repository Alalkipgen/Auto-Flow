package io.github.alalkipgen.autoflow.ai.dubbing

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** P12-4b: `docs/prompts/dub-audit.md` holds the auditor's system text word for word (versioned prompts). */
class DubAuditPromptFileTest {
    @Test fun theDocIsTheCodesText() {
        val block = File("../docs/prompts/dub-audit.md").readText().substringAfter("```text\n").substringBefore("\n```")
        assertEquals(DubAuditor.SYSTEM, block)
    }
}
