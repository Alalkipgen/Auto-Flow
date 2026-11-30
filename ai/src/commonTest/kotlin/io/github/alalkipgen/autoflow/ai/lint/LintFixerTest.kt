package io.github.alalkipgen.autoflow.ai.lint

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.core.text.BurmeseLint
import io.github.alalkipgen.autoflow.core.text.LintLine
import io.github.alalkipgen.autoflow.core.text.LintRule
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

/** P11-6c: ✨ Fix flagged lines — one ID-locked request for the flagged lines, the shared repair, suggestions only. */
class LintFixerTest {
    /** Answers each asked id with [answer] (null = leave it out); records every prompt. */
    private class Answers(val answer: (round: Int, id: String) -> String?) : TextProvider {
        val prompts = mutableListOf<String>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt
            val ids = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject.getValue("lines").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
            return AiResult.Ok(buildJsonObject {
                putJsonArray("lines") { ids.forEach { id -> answer(prompts.size, id)?.let { t -> addJsonObject { put("id", id); put("textMy", t) } } } }
            })
        }
    }

    private val han = LintFixLine("c2", "東京ကို သွားမယ်", listOf("letters of another script (\"東京\"): write it in Burmese"))
    private val meta = LintFixLine("c5", "ဗီဒီယိုထဲမှာ ပြထားပါတယ်", listOf("talks about the video itself (\"ဗီဒီယိုထဲမှာ\"): tell what happens instead"))

    @Test fun thePromptIsTheFlaggedLinesWithTheirProblemsOnly() {
        assertEquals("""{"lines":[{"id":"c2","text":"東京ကို သွားမယ်","fix":["letters of another script (\"東京\"): write it in Burmese"]}]}""",
            LintFixer.prompt(listOf(han)))
        assertTrue(LintFixer.SYSTEM.startsWith("You fix Burmese (Myanmar Unicode) narration and dub lines. In each line fix only the listed problems; "))
        val schema = LintFixer.schema(2).json.getValue("properties").jsonObject.getValue("lines").jsonObject
        assertEquals(2, schema.getValue("minItems").jsonPrimitive.int); assertEquals(2, schema.getValue("maxItems").jsonPrimitive.int)
    }

    @Test fun validAnswersComeBackAndOnlyTheInvalidIdsAreAskedAgain() = runTest {
        // Round 1: c2 still has Han letters, c5 is fine. Round 2: c2 fixed.
        val ai = Answers { round, id -> when (id) { "c2" -> if (round == 1) "東京 သွားမယ်" else "တိုကျိုကို သွားမယ်"; else -> "သူတို့ ထွက်သွားကြတယ်" } }
        val out = assertIs<AiResult.Ok<io.github.alalkipgen.autoflow.ai.validate.IdRepair.Outcome>>(LintFixer(ai).fix(listOf(han, meta))).value
        assertEquals(mapOf("c2" to "တိုကျိုကို သွားမယ်", "c5" to "သူတို့ ထွက်သွားကြတယ်"), out.texts)
        assertEquals(emptyMap(), out.unresolved)
        assertEquals(2, ai.prompts.size)
        assertEquals(LintFixer.prompt(listOf(han)), ai.prompts[1].substringBefore("\n\n"), "the repair asks c2 alone")
        assertTrue("Answer again only for these ids: c2." in ai.prompts[1])
    }

    @Test fun whatStaysInvalidIsUnresolvedNeverInvented() = runTest {
        val ai = Answers { _, id -> if (id == "c2") null else "သူတို့ ထွက်သွားကြတယ်" }
        val out = assertIs<AiResult.Ok<io.github.alalkipgen.autoflow.ai.validate.IdRepair.Outcome>>(LintFixer(ai).fix(listOf(han, meta))).value
        assertEquals(setOf("c5"), out.texts.keys)
        assertEquals("id c2 is missing", out.unresolved["c2"])
        assertEquals(3, ai.prompts.size, "the first request and two repair rounds, no more")
    }

    @Test fun aFailedRequestIsReturnedAsItIs() = runTest {
        val busy = object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?) = AiResult.RateLimited(null, "busy")
        }
        assertEquals(AiResult.RateLimited(null, "busy"), LintFixer(busy).fix(listOf(han)))
    }

    @Test fun onlyTheRulesTheAiFixesHereAreSent() {
        val lint = BurmeseLint()
        val found = lint.check(listOf(LintLine("a", "**ဒီည** 東京 \"သွားမယ်\" ဗီဒီယိုထဲမှာ ပြထားပါတယ်", "Tokyo ကို သွားမယ်", 0.5)))
        val sent = found.filter { LintFixer.problem(it) != null }.map { it.rule }.toSet()
        assertTrue(LintRule.OTHER_SCRIPT in sent && LintRule.META_TALK in sent, "$sent")
        for (rule in listOf(LintRule.FORMATTING, LintRule.LATIN, LintRule.TOO_LONG)) {
            assertTrue(found.any { it.rule == rule }, "$rule is found"); assertFalse(rule in sent, "$rule is not for this request")
        }
    }
}
