package io.github.alalkipgen.autoflow.ai.subtitles

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** `docs/prompts/dub-cast.md` holds the code's speakers rule word for word (versioned prompts). */
class CastPromptFileTest {
    @Test fun theDocIsTheCodesText() {
        val block = File("../docs/prompts/dub-cast.md").readText().substringAfter("```text\n").substringBefore("\n```")
        assertEquals(SubtitleTranslator.CAST_RULE.trim(), block)
    }
}
