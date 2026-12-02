package io.github.alalkipgen.autoflow.ai.subtitles

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** S-6 translation contract (spec §8): input shape, line-aligned answer, one retry with the reason, then the batch fails. */
class SubtitleTranslatorTest {
    private val brief = TranslateBrief("en", SubtitleTranslator.STYLE_SPOKEN, names = listOf("Mira" to "မီရာ"),
        context = listOf("Hello." to "မင်္ဂလာပါ။", "Wait" to null), lines = listOf("c3" to "We have to leave tonight.", "c4" to "Mira, now!"))

    private class Scripted(vararg val answers: AiResult<JsonElement>) : TextProvider {
        val prompts = mutableListOf<String>(); val systems = mutableListOf<String?>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt; systems += system
            return answers[prompts.size - 1]
        }
    }

    private fun ok(json: String) = AiResult.Ok(Json.parseToJsonElement(json), Usage("t"))

    @Test fun sendsTheBriefAsJsonAndReturnsLinesInOrder() = runTest {
        val p = Scripted(ok("""{"lines":[{"id":"c3","textMy":" ဒီည ထွက်ရမယ်။ "},{"id":"c4","textMy":"မီရာ၊ အခုပဲ!"}]}"""))
        val r = SubtitleTranslator(p).translate(brief)
        assertEquals(AiResult.Ok(listOf("c3" to "ဒီည ထွက်ရမယ်။", "c4" to "မီရာ၊ အခုပဲ!"), Usage("t")), r)
        val input = Json.parseToJsonElement(p.prompts.single()).jsonObject
        assertEquals("en", input["lang"]!!.jsonPrimitive.content)
        assertEquals("spoken", input["style"]!!.jsonPrimitive.content)
        assertEquals("မီရာ", input["names"]!!.jsonArray.single().jsonObject["my"]!!.jsonPrimitive.content)
        assertEquals(2, input["context"]!!.jsonArray.size)
        assertEquals(null, input["context"]!!.jsonArray[1].jsonObject["textMy"])
        assertEquals(listOf("c3", "c4"), input["lines"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        assertTrue(p.systems.single()!!.startsWith(io.github.alalkipgen.autoflow.ai.prompts.PromptsV2.SUBTITLES_SYSTEM))
        assertTrue(io.github.alalkipgen.autoflow.ai.prompts.PromptsV2.SUBTITLES_SYSTEM.contains("formal written Burmese"))
    }

    // P11-10 (§6.7, D-140): lines are matched by id and only unusable lines are asked again (at most two rounds); the
    // usable ones are kept, nothing is invented, and a batch with no usable line still fails alone.
    @Test fun onlyUnusableLinesAreAskedAgainWithTheReasonAtMostTwiceThenTheBatchFails() = runTest {
        val swapped = Scripted(ok("""{"lines":[{"id":"c4","textMy":"b"},{"id":"c3","textMy":"a"}]}"""))
        assertEquals(AiResult.Ok(listOf("c3" to "a", "c4" to "b"), Usage("t")), SubtitleTranslator(swapped).translate(brief), "matched by id")
        assertEquals(1, swapped.prompts.size)

        val empty = ok("""{"lines":[{"id":"c3","textMy":"a"},{"id":"c4","textMy":"  "}]}""")
        val again = Scripted(empty, ok("""{"lines":[{"id":"c4","textMy":"b"}]}"""))
        assertEquals(listOf("c3" to "a", "c4" to "b"), assertIs<AiResult.Ok<List<Pair<String, String>>>>(SubtitleTranslator(again).translate(brief)).value)
        val repair = again.prompts[1]
        assertTrue(repair.endsWith("\n\nYour previous answer had problems: id c4 has no text. Answer again only for these ids: c4."), repair)
        val resent = Json.parseToJsonElement(repair.substringBefore("\n\n")).jsonObject
        assertEquals(listOf("c4"), resent["lines"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }, "only the unusable line")
        assertEquals(2, resent["context"]!!.jsonArray.size, "with the same context")

        val stubborn = Scripted(empty, ok("""{"lines":[{"id":"c9","textMy":"x"}]}"""), ok("""{"lines":[]}"""), ok("""{"lines":[{"id":"c4","textMy":"late"}]}"""))
        assertEquals(listOf("c3" to "a"), assertIs<AiResult.Ok<List<Pair<String, String>>>>(SubtitleTranslator(stubborn).translate(brief)).value,
            "still unusable after two rounds: c4 stays untranslated, never made up")
        assertEquals(3, stubborn.prompts.size)
        assertTrue(stubborn.prompts[2].contains("id c9 was not asked for; id c4 is missing"), stubborn.prompts[2])

        val runaway = "က".repeat(SubtitleTranslator.maxLength("Mira, now!") + 1)
        val blank = ok("""{"lines":[{"id":"c3","textMy":" "},{"id":"c4","textMy":"$runaway"}]}""")
        val bad = Scripted(blank, blank, blank)
        val r = assertIs<AiResult.Failed>(SubtitleTranslator(bad).translate(brief))
        assertEquals(SubtitleTranslator.INVALID_OUTPUT, r.code)
        assertTrue(r.msg.contains("id c3 has no text") && r.msg.contains("too long"), r.msg)
        assertEquals(3, bad.prompts.size)
    }

    // P11-6a (§6.3 L2 joins the §6.7 rules): a line left in another script is asked again with the reason.
    @Test fun aLineWithLettersFromAnotherScriptIsAskedAgain() = runTest {
        val p = Scripted(ok("""{"lines":[{"id":"c3","textMy":"ဒီည ထွက်ရမယ်။"},{"id":"c4","textMy":"米拉၊ အခုပဲ!"}]}"""),
            ok("""{"lines":[{"id":"c4","textMy":"မီရာ၊ အခုပဲ!"}]}"""))
        assertEquals(listOf("c3" to "ဒီည ထွက်ရမယ်။", "c4" to "မီရာ၊ အခုပဲ!"), assertIs<AiResult.Ok<List<Pair<String, String>>>>(SubtitleTranslator(p).translate(brief)).value)
        assertTrue(p.prompts[1].contains("id c4: it has letters from another script (\"米拉\"); write it in Burmese"), p.prompts[1])
        val latin = Scripted(ok("""{"lines":[{"id":"c3","textMy":"ဒီည Netflix ကြည့်မယ်"},{"id":"c4","textMy":"Mira!"}]}"""))
        assertEquals(2, assertIs<AiResult.Ok<List<Pair<String, String>>>>(SubtitleTranslator(latin).translate(brief)).value.size, "Latin is lint L1, not L2")
        assertEquals(1, latin.prompts.size)
    }

    @Test fun busyIsReturnedWithoutRetryAndTheFakeFitsTheSchema() = runTest {
        val busy = Scripted(AiResult.Failed("http_503", "overloaded"))
        assertEquals(AiResult.Failed("http_503", "overloaded"), SubtitleTranslator(busy).translate(brief))
        assertEquals(1, busy.prompts.size)
        // The offline fake answers the schema's shape (ids come out wrong, so it is a retry-then-fail path, never a crash).
        assertIs<AiResult<*>>(SubtitleTranslator(FakeTextProvider()).translate(brief))
    }
}
