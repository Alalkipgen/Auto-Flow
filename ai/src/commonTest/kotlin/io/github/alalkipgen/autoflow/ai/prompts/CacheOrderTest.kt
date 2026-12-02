package io.github.alalkipgen.autoflow.ai.prompts

import io.github.alalkipgen.autoflow.ai.recap.RecapBrief
import io.github.alalkipgen.autoflow.ai.recap.RecapPrompts
import io.github.alalkipgen.autoflow.ai.recap.SceneBrief
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.ai.subtitles.TranslateBrief
import io.github.alalkipgen.autoflow.core.prompt.StoryFacts
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * C-4 (D-197): what every request of one run shares comes first and word for word the same — title, style, names,
 * story memory, summary — so Gemini's implicit cache can read that prefix; only then the request's own part.
 */
class CacheOrderTest {
    private val memory = StoryFacts(confirmed = listOf("P001 ဂျွန် (JOHN): male, adult"), suggested = listOf("ဘော့စ် (BOSS): female, elder"))
    private val recap = RecapBrief("Rain", "A boy waits for his father.", RecapStyle.COMMENTARY,
        List(6) { SceneBrief(it * 10_000L, it * 10_000L + 8_000, "line $it") }, names = listOf("ဂျွန် (JOHN)"), memory = memory)

    @Test fun everyRecapPartStartsWithTheSameTextThenItsOwnScenes() {
        for (v2 in listOf(PromptsV2(), PromptsV2(3.5))) {
            val parts = listOf(0..1, 2..3, 4..5).map { RecapPrompts.partPrompt(recap, it, if (it.first == 0) emptyList() else listOf("ပြီးခဲ့"), v2 = v2) }
            val shared = parts.map { it.substringBefore("This part: ") }.distinct()
            assertEquals(1, shared.size, "the same prefix in every part")
            listOf("\"Rain\"", "Style: commentary", "Character names", "Story memory — confirmed", "A boy waits for his father.")
                .forEach { assertTrue(it in shared.single(), it) }
            listOf("scenes 1 to 2 of 6", "scenes 3 to 4 of 6", "scenes 5 to 6 of 6").zip(parts).forEach { (own, p) ->
                assertTrue(p.substringAfter("This part: ").startsWith(own), p)
            }
        }
    }

    @Test fun everyBatchOfATranslateJobStartsWithTheSameNamesAndMemory() {
        val first = TranslateBrief("en", SubtitleTranslator.STYLE_SPOKEN, listOf("John" to "ဂျွန်"), lines = listOf("c1" to "Hi."), memory = memory)
        val next = first.copy(context = listOf("Hi." to "ဟိုင်း"), lines = listOf("c2" to "Rain."))
        val (a, b) = listOf(first, next).map { SubtitleTranslator.prompt(it) }
        val shared = a.commonPrefixWith(b)
        assertTrue(shared.endsWith("\"context\":["), shared)
        assertTrue("\"names\"" in shared && "\"storyMemory\"" in shared, shared)
    }
}
