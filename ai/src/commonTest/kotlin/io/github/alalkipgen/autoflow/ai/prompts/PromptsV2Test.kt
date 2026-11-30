package io.github.alalkipgen.autoflow.ai.prompts

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.recap.RecapBrief
import io.github.alalkipgen.autoflow.ai.recap.RecapPrompts
import io.github.alalkipgen.autoflow.ai.recap.RecapScriptGenerator
import io.github.alalkipgen.autoflow.ai.recap.SceneBrief
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.ai.subtitles.TranslateBrief
import io.github.alalkipgen.autoflow.core.recap.RecapHookStyle
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** P11-8a: the v2 rule pack is opt-in; without it every prompt is the v1 prompt, byte for byte. */
class PromptsV2Test {
    private class Recorder(private val answer: (String) -> String) : TextProvider {
        val prompts = mutableListOf<String>(); val systems = mutableListOf<String?>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt; systems += system
            return AiResult.Ok(Json.parseToJsonElement(answer(prompt)))
        }
    }

    private val recap = RecapBrief("Rain", "A boy waits.", RecapStyle.COMMENTARY, listOf(SceneBrief(12_000, 16_200, "Where are you?"), SceneBrief(60_000, 70_000)),
        hookStyle = RecapHookStyle.QUOTE)
    private val segments = """{"segments":[{"scene":1,"textMy":"က"},{"scene":2,"textMy":"ခ"}]}"""
    private val lines = TranslateBrief("en", SubtitleTranslator.STYLE_SPOKEN, names = listOf("Mira" to "မီရာ"), lines = listOf("c3" to "We leave at 9.", "c4" to "Mira, now!"),
        speech = true, slotsMs = mapOf("c3" to 2_600L, "c4" to 900L))
    private val answer = """{"lines":[{"id":"c3","textMy":"၉ နာရီ ထွက်မယ်။"},{"id":"c4","textMy":"မီရာ၊ အခု!"}]}"""

    @Test fun withoutV2TheRecapRequestIsTheV1RequestWordForWord() = runTest {
        val text = Recorder { segments }
        RecapScriptGenerator(text).write(recap)
        assertEquals(RecapPrompts.SYSTEM, text.systems.single())
        assertEquals("You write Burmese narration for movie recap videos (a narrator retells a movie over its scenes). " +
            "Write Myanmar Unicode Burmese. Never write English in textMy except names. Return only JSON that matches the schema.", RecapPrompts.SYSTEM)
        val p = text.prompts.single()
        assertEquals(RecapPrompts.prompt(recap), p)
        assertTrue("scene 1: 0:00:12-0:00:16 (4 s, about 16 syllables) — dialogue: Where are you?\n" in p, p)
        assertTrue("(about 4 Burmese syllables per second); never much longer." in p)
        assertTrue("what the viewer should notice" in p && "a memorable quote or line of dialogue" in p)
    }

    @Test fun v2SendsTheRulePackAndTheLintSyllableBudget() = runTest {
        val text = Recorder { segments }
        RecapScriptGenerator(text).write(recap, v2 = PromptsV2(3.5))
        assertEquals(PromptsV2.RECAP_SYSTEM, text.systems.single())
        val p = text.prompts.single()
        assertEquals(RecapPrompts.prompt(recap, PromptsV2(3.5)), p)
        assertTrue("scene 1: 0:00:12-0:00:16 (4 s, at most 14 syllables) — dialogue: Where are you?\n" in p, p)
        assertTrue("scene 2: 0:01:00-0:01:10 (10 s, at most 35 syllables)\n" in p, p)
        assertTrue("at most 3.5 Burmese syllables per second" in p)
        assertFalse("viewer" in p, "rule 3: never about the viewer")
        assertTrue("retold as reported speech" in p)
        val part = RecapPrompts.partPrompt(recap, 1..1, listOf("က"), v2 = PromptsV2())
        assertTrue("scene 2: 0:01:00-0:01:10 (10 s, at most 40 syllables)\n" in part, part)
        assertEquals(listOf("4", "3.5"), listOf(PromptsV2().rate, PromptsV2(3.5).rate))
        listOf("X က … လို့ ပြောတယ်", "ပြီးတော့, ဒါပေမဲ့, အဲဒီနောက်, ဒါကြောင့်", "digits", "Latin").forEach { assertTrue(it in PromptsV2.RECAP_SYSTEM, it) }
    }

    @Test fun withoutV2TheTranslateRequestIsTheV1RequestWordForWord() = runTest {
        val text = Recorder { answer }
        SubtitleTranslator(text).translate(lines)
        assertEquals(SubtitleTranslator.system(SubtitleTranslator.STYLE_SPOKEN), text.systems.single())
        assertEquals("""{"lang":"en","style":"spoken","names":[{"from":"Mira","my":"မီရာ"}],"context":[],""" +
            """"lines":[{"id":"c3","text":"We leave at 9."},{"id":"c4","text":"Mira, now!"}]}""", text.prompts.single(), "Dubbing fields are v2 only")
    }

    @Test fun v2DubbingAsksTheSyllablesEachLineCanHoldAndSubtitlesTheReadingRules() = runTest {
        val dub = Recorder { answer }
        SubtitleTranslator(dub).translate(lines, PromptsV2())
        assertEquals(PromptsV2.DUB_SYSTEM, dub.systems.single())
        assertEquals("""{"lang":"en","style":"spoken","names":[{"from":"Mira","my":"မီရာ"}],"context":[],""" +
            """"lines":[{"id":"c3","text":"We leave at 9.","maxSyllables":10},{"id":"c4","text":"Mira, now!","maxSyllables":3}]}""", dub.prompts.single())
        val subs = Recorder { answer }
        SubtitleTranslator(subs).translate(lines.copy(speech = false), PromptsV2())
        assertEquals(PromptsV2.SUBTITLES_SYSTEM, subs.systems.single())
        assertEquals(SubtitleTranslator.prompt(lines.copy(speech = false)), subs.prompts.single(), "subtitles keep the v1 request")
    }
}
