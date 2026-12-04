package io.github.alalkipgen.autoflow.ai.prompts

import io.github.alalkipgen.autoflow.ai.watch.WatchLedgerPrompt
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Beat ledger golden test: `docs/prompts/watch-ledger.md` holds the beat ledger rules word for word (versioned prompts). */
class WatchLedgerPromptFileTest {
    @Test fun theDocIsTheCodesText() {
        val block = File("../docs/prompts/watch-ledger.md").readText().substringAfter("```text\n").substringBefore("\n```")
        assertEquals(WatchLedgerPrompt.INSTRUCTIONS, block)
    }
}
