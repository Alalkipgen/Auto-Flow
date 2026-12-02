package io.github.alalkipgen.autoflow.ai.subtitles

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.lint.LintFixer
import io.github.alalkipgen.autoflow.ai.prompts.PromptsV2
import io.github.alalkipgen.autoflow.core.config.PronounWords
import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.subtitles.CastFact
import io.github.alalkipgen.autoflow.core.subtitles.CastLine
import io.github.alalkipgen.autoflow.core.subtitles.CastPair
import io.github.alalkipgen.autoflow.core.subtitles.TranslateCast
import io.github.alalkipgen.autoflow.core.text.BurmeseLint
import io.github.alalkipgen.autoflow.core.text.LintLine
import io.github.alalkipgen.autoflow.core.text.PronounRegister
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** P12-4 (§6.8): a Dubbing chunk says who speaks each line to whom, their gender, age and relations, and the pronoun table. */
class CastPromptTest {
    private class Scripted(val ids: List<String>) : TextProvider {
        val prompts = mutableListOf<String>(); val systems = mutableListOf<String?>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt; systems += system
            return AiResult.Ok(Json.parseToJsonElement("""{"lines":[${ids.joinToString(",") { """{"id":"$it","textMy":"ဟုတ်ကဲ့"}""" }}]}"""), Usage("t"))
        }
    }

    private val cast = TranslateCast(
        speakers = listOf(CastFact("S1", "ကိုကို", CastGender.MALE, CastAge.ELDER, "မမ ရဲ့ အစ်ကို", confirmed = true),
            CastFact("S2", "", CastGender.FEMALE, CastAge.UNKNOWN, confirmed = false), CastFact("S3", "ဦးလေး", CastGender.MALE)),
        lines = mapOf("c1" to CastLine("S1", "S2"), "c2" to CastLine("S2", "S1"), "c9" to CastLine("S3")),
        pairs = listOf(CastPair("S1", "S2", PronounRegister.CLOSE), CastPair("S3", "S1", PronounRegister.POLITE)),
        male = PronounWords(listOf("ကျွန်တော်"), listOf("ငါ"), listOf("ခင်ဗျား"), listOf("မင်း")),
        female = PronounWords(listOf("ကျွန်မ"), listOf("ငါ"), listOf("ရှင်"), listOf("နင်")),
    )
    private val brief = TranslateBrief("en", SubtitleTranslator.STYLE_SPOKEN, lines = listOf("c1" to "Go home.", "c2" to "No.", "c3" to "Rain."),
        speech = true, cast = cast)

    @Test fun eachLineHasItsSpeakerAndListenerAndTheChunkTheirFactsAndTheTable() = runTest {
        for (v2 in listOf(PromptsV2(), PromptsV2(3.5))) {
            val text = Scripted(listOf("c1", "c2", "c3"))
            SubtitleTranslator(text).translate(brief, v2)
            val p = Json.parseToJsonElement(text.prompts.single()).jsonObject
            val lines = p["lines"]!!.jsonArray.map { it.jsonObject }
            assertEquals(listOf("S1", "S2", null), lines.map { it["speaker"]?.jsonPrimitive?.content })
            assertEquals(listOf("S2", "S1", null), lines.map { it["listener"]?.jsonPrimitive?.content })
            val speakers = p["speakers"]!!.jsonArray.map { it.jsonObject }
            assertEquals(listOf("S1", "S2"), speakers.map { it["id"]!!.jsonPrimitive.content }, "only the speakers of this chunk")
            assertEquals("""{"id":"S1","name":"ကိုကို","gender":"male","age":"elder","relations":"မမ ရဲ့ အစ်ကို","confirmed":true}""", speakers[0].toString())
            assertEquals("""{"id":"S2","gender":"female","age":"unknown","confirmed":false}""", speakers[1].toString())
            assertEquals("""{"male":{"I":{"polite":"ကျွန်တော်","close":"ငါ"},"you":{"polite":"ခင်ဗျား","close":"မင်း"}},""" +
                """"female":{"I":{"polite":"ကျွန်မ","close":"ငါ"},"you":{"polite":"ရှင်","close":"နင်"}}}""", p["pronouns"].toString())
            assertEquals("""[{"speaker":"S1","listener":"S2","register":"close"}]""", p["pairs"].toString(), "only this chunk's pairs")
            assertTrue(text.systems.single()!!.endsWith(SubtitleTranslator.CAST_RULE))
        }
    }

    @Test fun withoutSpeakersInTheChunkThePromptIsTheOneOfBeforeAndTheSystemTextStays() = runTest {
        for (v2 in listOf(PromptsV2(), PromptsV2(3.5))) {
            val plain = Scripted(listOf("c3")); val none = Scripted(listOf("c3"))
            val only3 = brief.copy(lines = listOf("c3" to "Rain."))
            SubtitleTranslator(plain).translate(only3.copy(cast = null), v2)
            SubtitleTranslator(none).translate(only3, v2)
            assertEquals(plain.prompts, none.prompts, "no line of the chunk has a speaker")
            val p = Json.parseToJsonElement(plain.prompts.single()) as JsonObject
            assertFalse("speakers" in p || "pronouns" in p || "pairs" in p)
            assertFalse(SubtitleTranslator.CAST_RULE in plain.systems.single()!!)
            // C-4 (D-197): the job has a cast, so every batch has the same system text (Gemini's implicit cache).
            assertEquals(plain.systems.single() + SubtitleTranslator.CAST_RULE, none.systems.single())
        }
    }

    @Test fun anL11FindingAsksTheFixerToKeepThePairsRegister() {
        val lint = BurmeseLint()
        val f = lint.check(listOf(
            LintLine("1", "ကျွန်တော် သွားမယ်", speaker = "S1", listener = "S2"),
            LintLine("2", "ခင်ဗျား လာမလား", speaker = "S1", listener = "S2"),
            LintLine("3", "ငါ မသွားဘူး", speaker = "S1", listener = "S2"),
            LintLine("4", "ကျွန်မ မသိဘူး", speaker = "S1", gender = CastGender.MALE),
        ))
        val problems = f.mapNotNull { LintFixer.problem(it) }
        assertEquals(2, problems.size, "$problems")
        assertTrue("\"ငါ\" switches register" in problems[0] && "\"ကျွန်တော်\"" in problems[0], problems[0])
        assertTrue("the speaker is a man: use ကျွန်တော်" in problems[1], problems[1])
    }
}
