package io.github.alalkipgen.autoflow.ai.prompts

import io.github.alalkipgen.autoflow.ai.watch.WatchRepairPrompt
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** P13-0b T2 golden test: `docs/prompts/watch-repair.md` holds the text-only repair rules word for word (versioned prompts, R8). */
class WatchRepairPromptFileTest {
    @Test fun theDocIsTheCodesText() {
        val block = File("../docs/prompts/watch-repair.md").readText().substringAfter("```text\n").substringBefore("\n```")
        assertEquals(WatchRepairPrompt.INSTRUCTIONS, block)
    }
}
