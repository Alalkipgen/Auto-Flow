package io.github.alalkipgen.autoflow.ai.recap

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.validate.IdRepair
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.recap.RecapRegister
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

/** ✨ Shorten for Recap blocks: one ID-locked request, the syllable limit and the Recap rules checked in code, one repair. */
class RecapShortenerTest {
    /** Answers each asked id with [answer] (null = leave it out); records every prompt. */
    private class Answers(val answer: (round: Int, id: String) -> String?) : TextProvider {
        val prompts = mutableListOf<String>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt
            val ids = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject.getValue("blocks").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
            return AiResult.Ok(buildJsonObject {
                putJsonArray("blocks") { ids.forEach { id -> answer(prompts.size, id)?.let { t -> addJsonObject { put("id", id); put("textMy", t) } } } }
            })
        }
    }

    private val long = "မောင်မောင်က မြို့ကို ပြန်လာပြီး သူ့အမေကို ရှာဖို့ ဆုံးဖြတ်လိုက်တယ်။ ဒါပေမဲ့ သူ့အိမ်ဟောင်းမှာ ဘယ်သူမှ မရှိတော့ဘူး။"
    private val short = "မောင်မောင် မြို့ပြန်လာပြီး အမေကို ရှာတယ်။"
    private val block = RecapShortenBlock("b3", long, AudioCheck.syllables(short))

    @Test fun thePromptCarriesTheRegisterTheNamesAndEachBlocksLimit() {
        assertEquals("""{"register":"written","names":["မောင်မောင်"],"blocks":[{"id":"b3","textMy":"$long","maxSyllables":${block.maxSyllables}}]}""",
            RecapShortener.prompt(listOf(block), RecapRegister.WRITTEN, listOf("မောင်မောင်")))
        assertFalse("names" in RecapShortener.prompt(listOf(block), RecapRegister.SPOKEN, emptyList()), "no names list, no key")
        val schema = RecapShortener.schema(3).json.getValue("properties").jsonObject.getValue("blocks").jsonObject
        assertEquals(3, schema.getValue("minItems").jsonPrimitive.int); assertEquals(3, schema.getValue("maxItems").jsonPrimitive.int)
    }

    @Test fun theAnswerIsCheckedAgainstTheLimitAndTheRecapRules() {
        val spoken = RecapRegister.SPOKEN
        assertNull(RecapShortener.problem(block, short, spoken))
        assertEquals("it has ${AudioCheck.syllables(long)} syllables, at most ${block.maxSyllables}", RecapShortener.problem(block, long, spoken))
        assertTrue(RecapShortener.problem(block, "Maung Maung ပြန်လာတယ်။", spoken)!!.startsWith("it has Latin letters (\"Maung"))
        assertTrue(RecapShortener.problem(block, "သူက “ပြန်လာ” တယ်။", spoken)!!.startsWith("it has the quote mark"))
        assertTrue(RecapShortener.problem(block, "သူ ပြန်လာသည်။", spoken)!!.startsWith("it ends a sentence the written way"))
        // Written: a spoken ending is refused while the old text kept the register; a block that already mixed is not.
        val written = RecapShortenBlock("b4", "မောင်မောင်သည် မြို့သို့ ပြန်လာပြီး မိခင်ကို ရှာဖွေရန် ဆုံးဖြတ်လိုက်သည်။", 30)
        assertTrue(RecapShortener.problem(written, "မောင်မောင် ပြန်လာတယ်။", RecapRegister.WRITTEN)!!.startsWith("it ends a sentence the spoken way"))
        assertNull(RecapShortener.problem(written, "မောင်မောင် မြို့သို့ ပြန်လာသည်။", RecapRegister.WRITTEN))
        assertNull(RecapShortener.problem(written.copy(textMy = written.textMy + " ပြီးတော့ ငိုတယ်။"), "မောင်မောင် ပြန်လာတယ်။", RecapRegister.WRITTEN))
    }

    @Test fun anOverLimitBlockIsAskedAgainOnceWithItsReasonThenLeftUnresolved() = runTest {
        val other = RecapShortenBlock("b7", "သူတို့ နှစ်ယောက် တောထဲကို ထွက်ပြေးကြတယ်။", 20)
        val ai = Answers { _, id -> if (id == "b3") long else "သူတို့ တောထဲ ပြေးကြတယ်။" }
        val out = assertIs<AiResult.Ok<IdRepair.Outcome>>(RecapShortener(ai).shorten(listOf(block, other), RecapRegister.SPOKEN)).value
        assertEquals(mapOf("b7" to "သူတို့ တောထဲ ပြေးကြတယ်။"), out.texts)
        assertEquals("id b3: it has ${AudioCheck.syllables(long)} syllables, at most ${block.maxSyllables}", out.unresolved["b3"])
        assertEquals(2, ai.prompts.size, "the first request and one repair, no more")
        assertEquals(RecapShortener.prompt(listOf(block), RecapRegister.SPOKEN, emptyList()), ai.prompts[1].substringBefore("\n\n"), "the repair asks b3 alone")
        assertTrue("Answer again only for these ids: b3." in ai.prompts[1])
    }

    @Test fun aRepairedBlockComesBack() = runTest {
        val ai = Answers { round, _ -> if (round == 1) long else short }
        val out = assertIs<AiResult.Ok<IdRepair.Outcome>>(RecapShortener(ai).shorten(listOf(block), RecapRegister.SPOKEN)).value
        assertEquals(mapOf("b3" to short), out.texts)
        assertEquals(emptyMap(), out.unresolved)
    }

    @Test fun aFailedRequestIsReturnedAsItIs() = runTest {
        val busy = object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?) = AiResult.RateLimited(null, "busy")
        }
        assertIs<AiResult.RateLimited>(RecapShortener(busy).shorten(listOf(block), RecapRegister.SPOKEN))
    }
}
