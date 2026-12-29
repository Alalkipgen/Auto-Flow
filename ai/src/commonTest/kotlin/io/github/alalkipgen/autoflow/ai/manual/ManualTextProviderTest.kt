package io.github.alalkipgen.autoflow.ai.manual

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.recap.RecapBrief
import io.github.alalkipgen.autoflow.ai.recap.RecapScriptGenerator
import io.github.alalkipgen.autoflow.ai.recap.SceneBrief
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.ai.subtitles.TranslateBrief
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Manual AI spike: a text stage answered only by pasted chatbot answers, checked by the stage's own rules. */
class ManualTextProviderTest {
    private val schema = JsonSchema(JsonObject(mapOf("type" to JsonPrimitive("object"))))

    @Test fun aRequestWithNoAnswerGoesOnTheDeskWithItsSchemaAndWaits() = runTest {
        val desk = ManualDesk()
        val r = ManualTextProvider(desk).json("Say hi.", schema, "Be brief.")
        assertEquals(AiResult.Deferred(ManualTextProvider.INSTRUCTION), r)
        assertEquals("Be brief.\n\nSay hi.\n\nAnswer with only one JSON value (no markdown, no other text) that matches this JSON Schema:\n{\"type\":\"object\"}", desk.pending.value)
        assertEquals("Say hi.\n\nAnswer with only one JSON value (no markdown, no other text) that matches this JSON Schema:\n{\"type\":\"object\"}",
            ManualDesk.request("Say hi.", schema, null), "no system text, no blank lines before the prompt")
    }

    @Test fun aPasteIsKeptOnlyAsOneJsonValueAndAnswersTheSameRequestEveryTime() = runTest {
        val desk = ManualDesk()
        assertEquals(ManualDesk.Paste.NothingAsked, desk.paste("{}"))
        val manual = ManualTextProvider(desk)
        manual.json("Say hi.", schema, null)
        assertEquals(ManualDesk.Paste.NotJson, desk.paste("Sure! Here is a greeting: hi"))
        assertTrue(desk.pending.value != null, "a paste that is not JSON leaves the request waiting")
        assertIs<ManualDesk.Paste.Saved>(desk.paste("Sure!\n```json\n{\"hi\": \"ဟိုင်း\"}\n```\nAnything else?"))
        assertNull(desk.pending.value)
        repeat(2) {
            val ok = assertIs<AiResult.Ok<*>>(manual.json("Say hi.", schema, null), "kept, not used up")
            assertEquals(Json.parseToJsonElement("{\"hi\":\"ဟိုင်း\"}"), ok.value)
            assertEquals(ManualTextProvider.MODEL, ok.usage?.model)
        }
        assertIs<AiResult.Deferred>(manual.json("Say bye.", schema, null), "another request is asked on its own")
    }

    @Test fun aPasteIsReadAsIsInAFenceOrBetweenItsOutermostBrackets() = runTest {
        val want = Json.parseToJsonElement("{\"a\":[1,2]}")
        for (text in listOf("  {\"a\":[1,2]}  ", "```\n{\"a\":[1,2]}\n```", "```JSON\n{\"a\":[1,2]}```", "Here you go: {\"a\":[1,2]} Bye.")) {
            val desk = ManualDesk()
            ManualTextProvider(desk).json("Say hi.", schema, null)
            assertEquals(want, assertIs<ManualDesk.Paste.Saved>(desk.paste(text), text).value, text)
        }
        val desk = ManualDesk()
        ManualTextProvider(desk).json("Say hi.", schema, null)
        assertEquals(ManualDesk.Paste.NotJson, desk.paste("{ half an answer"))
    }

    // Subtitles and Dubbing translation, lint fixes, lexicon suggestions and the dub audit share IdRepair.
    @Test fun translationAsksAgainOnlyForTheUnusableLineWithItsReasonAndKeepsTheGoodOne() = runTest {
        val desk = ManualDesk()
        val translator = SubtitleTranslator(ManualTextProvider(desk))
        val brief = TranslateBrief("en", SubtitleTranslator.STYLE_SPOKEN, lines = listOf("c3" to "We have to leave tonight.", "c4" to "Now!"))
        assertIs<AiResult.Deferred>(translator.translate(brief))
        assertTrue("\"c3\"" in desk.pending.value!! && "\"c4\"" in desk.pending.value!!)
        desk.paste("""{"lines":[{"id":"c3","textMy":"ဒီည ထွက်ရမယ်။"},{"id":"c4","textMy":"  "}]}""")
        // A repair round that waits ends the run with the usable line kept and c4 left untranslated (shown), as for a busy model.
        assertEquals(listOf("c3" to "ဒီည ထွက်ရမယ်။"), assertIs<AiResult.Ok<List<Pair<String, String>>>>(translator.translate(brief)).value)
        val repair = desk.pending.value!!
        assertTrue("Your previous answer had problems: id c4 has no text. Answer again only for these ids: c4." in repair, repair)
        assertTrue("\"c3\"" !in repair.substringBefore("Your previous answer"), "the usable line is not asked again")
        desk.paste("""{"lines":[{"id":"c4","textMy":"အခုပဲ!"}]}""")
        val ok = assertIs<AiResult.Ok<List<Pair<String, String>>>>(translator.translate(brief))
        assertEquals(listOf("c3" to "ဒီည ထွက်ရမယ်။", "c4" to "အခုပဲ!"), ok.value)
    }

    // The Recap script checks scene numbers; a wrong shape is one more round, then the step fails, never guessed.
    @Test fun aRecapScriptOfTheWrongShapeIsAskedAgainAndForgetLetsAFailedStepStartOver() = runTest {
        val desk = ManualDesk()
        val writer = RecapScriptGenerator(ManualTextProvider(desk))
        val brief = RecapBrief("Rain", "A boy waits for his friend.", RecapStyle.COMMENTARY,
            scenes = listOf(SceneBrief(12_000, 16_200, "Where are you?"), SceneBrief(60_000, 70_000)))
        assertIs<AiResult.Deferred>(writer.write(brief))
        val first = desk.pending.value!!
        desk.paste("""[{"scene":1,"textMy":"က"}]""")
        assertIs<AiResult.Deferred>(writer.write(brief))
        assertTrue("Your previous output was invalid:" in desk.pending.value!! && "exactly one segment for each of scenes 1..2" in desk.pending.value!!)
        desk.paste("""{"segments":[{"scene":1,"textMy":"က"}]}""")
        repeat(2) { assertIs<AiResult.Failed>(writer.write(brief), "the same kept answers fail the same way") }
        desk.forget()
        assertIs<AiResult.Deferred>(writer.write(brief))
        assertEquals(first, desk.pending.value, "after forget the step starts from its first request")
        desk.paste("""{"segments":[{"scene":2,"textMy":"ခ"},{"scene":1,"textMy":"က"}]}""")
        assertEquals(listOf("က", "ခ"), assertIs<AiResult.Ok<List<String>>>(writer.write(brief)).value)
    }

    @Test fun anEarlierFenceThatIsNotJsonDoesNotHideTheAnswer() = runTest {
        val desk = ManualDesk()
        ManualTextProvider(desk).json("Say hi.", schema, null)
        val pasted = "Run this first:\n```bash\necho {hi}\n```\nThen the answer:\n```json\n{\"hi\":1}\n```\n```json\n{\"hi\":2}\n```"
        assertEquals(Json.parseToJsonElement("{\"hi\":1}"), assertIs<ManualDesk.Paste.Saved>(desk.paste(pasted)).value)
    }
}
