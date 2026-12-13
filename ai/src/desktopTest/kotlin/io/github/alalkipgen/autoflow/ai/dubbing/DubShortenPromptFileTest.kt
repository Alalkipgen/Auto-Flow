package io.github.alalkipgen.autoflow.ai.dubbing

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** `docs/prompts/dub-shorten.md` holds Shorten's system text word for word (versioned prompts). */
class DubShortenPromptFileTest {
    @Test fun theDocIsTheCodesText() {
        val block = File("../docs/prompts/dub-shorten.md").readText().substringAfter("```text\n").substringBefore("\n```")
        assertEquals(DubShortener.SYSTEM, block)
    }
}
