package io.github.alalkipgen.autoflow.ai.dubbing

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.config.PronounWords
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.subtitles.CastFact
import io.github.alalkipgen.autoflow.core.subtitles.CastLine
import io.github.alalkipgen.autoflow.core.subtitles.CastPair
import io.github.alalkipgen.autoflow.core.subtitles.TranslateCast
import io.github.alalkipgen.autoflow.core.text.PronounRegister
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

/** P12-4b (next-level §8): the dub auditor — one ID-locked request, four issue kinds only, the shared repair, code-measured Latin / length. */
class DubAuditorTest {
    /** Answers each asked id with [answer] (issues, textMy; null = leave it out); records every prompt. */
    private class Answers(val answer: (round: Int, id: String) -> Pair<List<String>, String>?) : TextProvider {
        val prompts = mutableListOf<String>(); val systems = mutableListOf<String?>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt; systems += system
            val ids = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject.getValue("lines").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
            return AiResult.Ok(buildJsonObject {
                putJsonArray("lines") {
                    ids.forEach { id -> answer(prompts.size, id)?.let { (issues, t) -> addJsonObject { put("id", id); putJsonArray("issues") { issues.forEach { add(it) } }; put("textMy", t) } } }
                }
            })
        }
    }

    private val fine = AuditLine("c1", "I'm going home.", "ကျွန်တော် အိမ်ပြန်မယ်", 20)
    private val latin = AuditLine("c2", "Call the police!", "Police ကို ခေါ်လိုက်", 20)
    private val meaning = AuditLine("c3", "Three men came.", "လူနှစ်ယောက် ရောက်လာတယ်", 20)

    @Test fun thePromptIsEachLinesOriginalBurmeseAndLimit() {
        assertEquals("""{"lang":"en","lines":[{"id":"c1","text":"I'm going home.","textMy":"ကျွန်တော် အိမ်ပြန်မယ်","maxSyllables":20},""" +
            """{"id":"c9","text":"Yes.","textMy":"ဟုတ်"}]}""", DubAuditor.prompt(listOf(fine, AuditLine("c9", "Yes.", "ဟုတ်")), "en"))
        assertTrue(DubAuditor.SYSTEM.startsWith("You check Burmese (Myanmar Unicode) dub lines against the original film dialogue."))
        assertTrue("Never flag style, word choice or tone." in DubAuditor.SYSTEM)
        val lines = DubAuditor.schema(3).json.getValue("properties").jsonObject.getValue("lines").jsonObject
        assertEquals(3, lines.getValue("minItems").jsonPrimitive.int); assertEquals(3, lines.getValue("maxItems").jsonPrimitive.int)
        val kinds = lines.getValue("items").jsonObject.getValue("properties").jsonObject.getValue("issues").jsonObject.getValue("items").jsonObject.getValue("enum")
        assertEquals(listOf("meaning", "pronoun", "latin", "length"), kinds.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test fun withSpeakersTheLinesSayWhoTalksToWhomAndThePronounTableComes() {
        val cast = TranslateCast(
            speakers = listOf(CastFact("S1", "ကိုကို", CastGender.MALE, confirmed = true), CastFact("S2", "မမ", CastGender.FEMALE, confirmed = true)),
            lines = mapOf("c1" to CastLine("S1", "S2"), "c7" to CastLine("S2")),
            pairs = listOf(CastPair("S1", "S2", PronounRegister.POLITE)),
            male = PronounWords(iPolite = listOf("ကျွန်တော်")), female = PronounWords(iPolite = listOf("ကျွန်မ")))
        val o = Json.parseToJsonElement(DubAuditor.prompt(listOf(fine, latin), "en", cast)).jsonObject
        assertEquals(listOf("S1", "S2"), o.getValue("speakers").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content })
        assertTrue("pronouns" in o && "pairs" in o, o.toString())
        val first = o.getValue("lines").jsonArray[0].jsonObject
        assertEquals("S1", first.getValue("speaker").jsonPrimitive.content); assertEquals("S2", first.getValue("listener").jsonPrimitive.content)
        assertFalse("speaker" in o.getValue("lines").jsonArray[1].jsonObject, "c2 has no speaker")
        // A chunk none of whose lines has a speaker asks as without speakers.
        assertEquals(DubAuditor.prompt(listOf(latin), "en"), DubAuditor.prompt(listOf(latin), "en", cast))
    }

    @Test fun flaggedLinesComeBackWithTheirFixAndCleanLinesWithNone() = runTest {
        val ai = Answers { _, id -> when (id) {
            "c1" -> emptyList<String>() to "ကျွန်တော် အိမ်ပြန်မယ်"
            "c2" -> listOf("latin") to "ရဲကို ခေါ်လိုက်"
            else -> listOf("MEANING") to "လူသုံးယောက် ရောက်လာတယ်"
        } }
        val out = assertIs<AiResult.Ok<AuditAnswer>>(DubAuditor(ai).audit(listOf(fine, latin, meaning), "en")).value
        assertEquals(mapOf("c1" to AuditVerdict(emptyList()), "c2" to AuditVerdict(listOf(AuditIssue.LATIN), "ရဲကို ခေါ်လိုက်"),
            "c3" to AuditVerdict(listOf(AuditIssue.MEANING), "လူသုံးယောက် ရောက်လာတယ်")), out.verdicts)
        assertEquals(emptyMap(), out.unresolved)
        assertEquals(1, ai.prompts.size); assertEquals(DubAuditor.SYSTEM, ai.systems.single())
    }

    @Test fun anUnknownKindASameLineOrLatinLeftIsAskedAgainAlone() = runTest {
        val ai = Answers { round, id -> when (id) {
            "c1" -> if (round == 1) listOf("style") to "ကျွန်တော် အိမ်ကို ပြန်မယ်" else emptyList<String>() to "ကျွန်တော် အိမ်ပြန်မယ်"
            "c2" -> if (round == 1) listOf("latin") to "Police ကို ခေါ်" else listOf("latin") to "ရဲကို ခေါ်လိုက်"
            else -> if (round == 1) listOf("meaning") to "လူနှစ်ယောက် ရောက်လာတယ်" else listOf("meaning") to "လူသုံးယောက် ရောက်လာတယ်"
        } }
        val out = assertIs<AiResult.Ok<AuditAnswer>>(DubAuditor(ai).audit(listOf(fine, latin, meaning), "en")).value
        assertEquals(setOf("c1", "c2", "c3"), out.verdicts.keys); assertEquals(emptyMap(), out.unresolved)
        assertEquals(AuditVerdict(listOf(AuditIssue.LATIN), "ရဲကို ခေါ်လိုက်"), out.verdicts["c2"])
        assertEquals(2, ai.prompts.size)
        assertEquals(DubAuditor.prompt(listOf(fine, latin, meaning), "en"), ai.prompts[1].substringBefore("\n\n"), "all three were invalid")
        assertTrue("latin but textMy still has \"Police\"" in ai.prompts[1], ai.prompts[1])
        assertTrue("textMy is the same line" in ai.prompts[1]); assertTrue("not one of meaning, pronoun, latin, length" in ai.prompts[1])
    }

    @Test fun whatStaysInvalidIsUnresolvedNeverInvented() = runTest {
        val ai = Answers { _, id -> if (id == "c3") listOf("meaning") to meaning.textMy else emptyList<String>() to "x" }
        val out = assertIs<AiResult.Ok<AuditAnswer>>(DubAuditor(ai).audit(listOf(fine, meaning), "en")).value
        assertEquals(setOf("c1"), out.verdicts.keys)
        assertTrue("same line" in out.unresolved.getValue("c3"))
        assertEquals(3, ai.prompts.size, "the first request and two repair rounds, no more")
    }

    @Test fun codeKeepsALatinOrLengthFlagOnlyWhenItMeasuresOne() = runTest {
        val long = AuditLine("c4", "Go.", "အခုချက်ချင်း သွားကြစို့ကွာ", 3)
        assertTrue(AudioCheck.syllables(long.textMy) > 3)
        val ai = Answers { _, id -> when (id) {
            "c1" -> listOf("latin", "length") to "ကျွန်တော် ပြန်မယ်" // no Latin and within its limit: nothing to fix
            else -> listOf("length", "latin") to "သွား" // over its limit: length stays, Latin goes
        } }
        val out = assertIs<AiResult.Ok<AuditAnswer>>(DubAuditor(ai).audit(listOf(fine, long), "en")).value
        assertEquals(AuditVerdict(emptyList()), out.verdicts["c1"])
        assertEquals(AuditVerdict(listOf(AuditIssue.LENGTH), "သွား"), out.verdicts["c4"])
    }

    @Test fun aLengthFixStillOverItsLimitIsAskedAgain() = runTest {
        val long = AuditLine("c4", "Go.", "အခုချက်ချင်း သွားကြစို့ကွာ", 3)
        val ai = Answers { round, _ -> listOf("length") to (if (round == 1) "အခု သွားကြစို့" else "သွား") }
        val out = assertIs<AiResult.Ok<AuditAnswer>>(DubAuditor(ai).audit(listOf(long), "en")).value
        assertEquals(AuditVerdict(listOf(AuditIssue.LENGTH), "သွား"), out.verdicts["c4"])
        assertTrue("more than maxSyllables 3" in ai.prompts[1], ai.prompts[1])
    }

    @Test fun aFailedRequestIsReturnedAsItIs() = runTest {
        val busy = object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?) = AiResult.RateLimited(null, "busy")
        }
        assertIs<AiResult.RateLimited>(DubAuditor(busy).audit(listOf(fine), "en"))
    }
}
