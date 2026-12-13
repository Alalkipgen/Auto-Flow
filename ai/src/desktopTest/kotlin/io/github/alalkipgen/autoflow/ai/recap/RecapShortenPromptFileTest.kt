package io.github.alalkipgen.autoflow.ai.recap

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** `docs/prompts/recap-shorten-v1.md` holds ✨ Shorten's system text word for word (versioned prompts). */
class RecapShortenPromptFileTest {
    @Test fun theDocIsTheCodesText() {
        val block = File("../docs/prompts/recap-shorten-v1.md").readText().substringAfter("```text\n").substringBefore("\n```")
        assertEquals(RecapShortener.SYSTEM, block)
    }
}
