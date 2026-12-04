package io.github.alalkipgen.autoflow.ai.prompts

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Prompt set golden test: each v2 file in `docs/prompts` holds the code's system text word for word (versioned prompts). */
class PromptsV2FileTest {
    private fun block(name: String): String =
        File("../docs/prompts/$name").readText().substringAfter("```text\n").substringBefore("\n```")

    @Test fun theDocsAreTheCodesText() {
        assertEquals(PromptsV2.RECAP_SYSTEM, block("recap-script-v2.md"))
        assertEquals(PromptsV2.DUB_SYSTEM, block("dub-translate-v2.md"))
        assertEquals(PromptsV2.SUBTITLES_SYSTEM, block("subtitle-translate-v2.md"))
    }
}
