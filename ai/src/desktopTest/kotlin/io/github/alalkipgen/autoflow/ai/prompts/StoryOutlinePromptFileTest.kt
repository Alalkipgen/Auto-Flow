package io.github.alalkipgen.autoflow.ai.prompts

import io.github.alalkipgen.autoflow.ai.watch.StoryOutlinePrompt
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** P13-4 golden test: `docs/prompts/story-outline.md` holds the story outline rules word for word (versioned prompts, R8). */
class StoryOutlinePromptFileTest {
    @Test fun theDocIsTheCodesText() {
        val block = File("../docs/prompts/story-outline.md").readText().substringAfter("```text\n").substringBefore("\n```")
        assertEquals(StoryOutlinePrompt.INSTRUCTIONS, block)
    }
}
