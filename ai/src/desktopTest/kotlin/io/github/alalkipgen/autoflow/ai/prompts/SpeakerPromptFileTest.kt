package io.github.alalkipgen.autoflow.ai.prompts

import io.github.alalkipgen.autoflow.ai.speakers.SpeakerPrompt
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** P12-0 golden test: `docs/prompts/speaker-pass.md` holds the speaker pass rules word for word (versioned prompts, R8). */
class SpeakerPromptFileTest {
    @Test fun theDocIsTheCodesText() {
        val block = File("../docs/prompts/speaker-pass.md").readText().substringAfter("```text\n").substringBefore("\n```")
        assertEquals(SpeakerPrompt.INSTRUCTIONS, block)
    }
}
