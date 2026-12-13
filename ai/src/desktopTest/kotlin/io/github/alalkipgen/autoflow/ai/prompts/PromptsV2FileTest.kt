package io.github.alalkipgen.autoflow.ai.prompts

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Prompt set golden test: each v2 file in `docs/prompts` holds the code's system text word for word (versioned prompts). */
class PromptsV2FileTest {
    private fun block(name: String): String =
        File("../docs/prompts/$name").readText().substringAfter("```text\n").substringBefore("\n```")

    @Test fun theDocsAreTheCodesText() {
        assertEquals(PromptsV2.RECAP_SYSTEM, block("recap-script-v2.md"))
        assertEquals(PromptsV2.DUB_SYSTEM, block("dub-translate-v2.md"))
        assertEquals(PromptsV2.SUBTITLES_SYSTEM, block("subtitle-translate-v2.md"))
    }

    @Test fun theRecapRequestCountsTheFitsBudget() {
        val doc = File("../docs/prompts/recap-script-v2.md").readText()
        assertTrue("`RecapFit.budgetMs`" in doc, "the scene's syllables come from the one budget formula")
        val brief = io.github.alalkipgen.autoflow.ai.recap.RecapBrief("t", "", io.github.alalkipgen.autoflow.core.recap.RecapStyle.PLAIN,
            listOf(io.github.alalkipgen.autoflow.ai.recap.SceneBrief(0, 5_000)))
        val n = PromptsV2().syllables(io.github.alalkipgen.autoflow.core.recap.RecapFit.budgetMs(5_000))
        assertTrue("(5 s, at most $n syllables)" in io.github.alalkipgen.autoflow.ai.recap.RecapPrompts.prompt(brief, PromptsV2()))
        // Voice pace: the rate line names where a measured rate comes from; the scene lines follow it.
        assertTrue("Voice pace" in doc && "`lint.maxSyllablesPerSecond`" in doc, "the rate line records both rates")
        val paced = PromptsV2(3.2)
        val m = paced.syllables(io.github.alalkipgen.autoflow.core.recap.RecapFit.budgetMs(5_000))
        assertTrue("(5 s, at most $m syllables)" in io.github.alalkipgen.autoflow.ai.recap.RecapPrompts.prompt(brief, paced))
    }
}
