package io.github.alalkipgen.autoflow.ai.lexicon

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.validate.IdRepair
import io.github.alalkipgen.autoflow.core.recap.LexiconWord
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

/** P11-7: ✨ Suggest pronunciations — one request with the words only, Myanmar-script answers, the shared repair. */
class LexiconSuggesterTest {
    /** Answers each asked id with [answer] (null = leave it out); records every prompt. */
    private class Answers(val answer: (round: Int, id: String) -> String?) : TextProvider {
        val prompts = mutableListOf<String>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt
            val ids = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject.getValue("words").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
            return AiResult.Ok(buildJsonObject {
                putJsonArray("words") { ids.forEach { id -> answer(prompts.size, id)?.let { t -> addJsonObject { put("id", id); put("spoken", t) } } } }
            })
        }
    }

    private val words = listOf(LexiconWord("Facebook", "Facebook မှာ တင်တယ်"), LexiconWord("Anna", "Then Anna called."))

    @Test fun thePromptIsTheWordsWithTheirLinesOnly() {
        assertEquals("""{"words":[{"id":"w1","written":"Facebook","context":"Facebook မှာ တင်တယ်"}]}""",
            LexiconSuggester.prompt(listOf("w1" to words[0])))
        assertEquals(listOf("w1", "w2"), LexiconSuggester.ids(words))
        val schema = LexiconSuggester.schema(2).json.getValue("properties").jsonObject.getValue("words").jsonObject
        assertEquals(2, schema.getValue("minItems").jsonPrimitive.int); assertEquals(2, schema.getValue("maxItems").jsonPrimitive.int)
    }

    @Test fun latinOrForeignAnswersAreAskedAgainAlone() = runTest {
        val ai = Answers { round, id -> if (id == "w1") (if (round == 1) "Face ဘွတ်" else "ဖေ့စ်ဘွတ်") else "အန်နာ" }
        val out = assertIs<AiResult.Ok<IdRepair.Outcome>>(LexiconSuggester(ai).suggest(words)).value
        assertEquals(mapOf("w1" to "ဖေ့စ်ဘွတ်", "w2" to "အန်နာ"), out.texts)
        assertEquals(2, ai.prompts.size)
        assertEquals(LexiconSuggester.prompt(listOf("w1" to words[0])), ai.prompts[1].substringBefore("\n\n"))
        assertTrue("Answer again only for these ids: w1." in ai.prompts[1])
    }

    @Test fun whatStaysInvalidIsUnresolved() = runTest {
        val ai = Answers { _, id -> if (id == "w2") "安娜" else "ဖေ့စ်ဘွတ်" }
        val out = assertIs<AiResult.Ok<IdRepair.Outcome>>(LexiconSuggester(ai).suggest(words)).value
        assertEquals(setOf("w1"), out.texts.keys)
        assertTrue("w2" in out.unresolved)
        assertEquals(3, ai.prompts.size, "the first request and two repair rounds, no more")
    }

    @Test fun theChecks() {
        assertEquals("Latin letters left: write the sound in Myanmar script", LexiconSuggester.problem("CEO"))
        assertEquals("no Myanmar script", LexiconSuggester.problem("123"))
        assertNotNull(LexiconSuggester.problem("ဖေ့စ် 安"))
        assertNull(LexiconSuggester.problem("စီအီးအို"))
        assertEquals(4 * 8 + 16, LexiconSuggester.maxLength("Facebook"))
    }
}
