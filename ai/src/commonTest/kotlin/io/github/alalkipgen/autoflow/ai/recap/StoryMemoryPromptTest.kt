package io.github.alalkipgen.autoflow.ai.recap

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.prompts.PromptsV2
import io.github.alalkipgen.autoflow.ai.subtitles.SubtitleTranslator
import io.github.alalkipgen.autoflow.ai.subtitles.TranslateBrief
import io.github.alalkipgen.autoflow.core.prompt.StoryFacts
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** P11-11 (§6.8, D-157): every Recap part and every Dubbing chunk carries the story memory — confirmed locked, suggested as hints. */
class StoryMemoryPromptTest {
    private val memory = StoryFacts(confirmed = listOf("P001 ဂျွန် (JOHN): male, adult"), suggested = listOf("ဘော့စ် (BOSS): female, elder"))
    private val brief = RecapBrief("Rain", "A boy waits.", RecapStyle.PLAIN,
        listOf(SceneBrief(0, 4_000, "Hi"), SceneBrief(10_000, 14_000), SceneBrief(20_000, 24_000)), names = listOf("ဂျွန် (JOHN)"))

    private fun assertMemory(p: String) {
        val confirmed = p.indexOf("Story memory — confirmed")
        val suggested = p.indexOf("Story memory — suggested, NOT confirmed")
        assertTrue(confirmed > p.indexOf("Character names") && suggested > confirmed, p)
        assertTrue("- P001 ဂျွန် (JOHN): male, adult\n" in p && "- ဘော့စ် (BOSS): female, elder\n" in p, p)
        assertTrue(p.indexOf("ဘော့စ်") > suggested, "a suggested fact never sits with the locked ones")
    }

    @Test fun theOneRequestAndEveryPartCarryTheMemoryAtAnyRate() {
        val with = brief.copy(memory = memory)
        for (v2 in listOf(PromptsV2(), PromptsV2(3.5))) {
            assertMemory(RecapPrompts.prompt(with, v2))
            assertMemory(RecapPrompts.partPrompt(with, 0..0, emptyList(), v2 = v2))
            assertMemory(RecapPrompts.partPrompt(with, 1..2, listOf("က"), v2 = v2))
            assertFalse("Story memory" in RecapPrompts.prompt(brief, v2), "no memory: the prompt of before")
            assertEquals(RecapPrompts.prompt(brief, v2), RecapPrompts.prompt(brief.copy(memory = StoryFacts()), v2))
        }
    }

    private class Scripted : TextProvider {
        val prompts = mutableListOf<String>(); val systems = mutableListOf<String?>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt; systems += system
            return AiResult.Ok(Json.parseToJsonElement("""{"lines":[{"id":"c1","textMy":"မင်္ဂလာပါ"}]}"""), Usage("t"))
        }
    }

    @Test fun aDubChunkSendsTheMemoryAsReadOnlyJsonAndSaysHowToUseIt() = runTest {
        val dub = TranslateBrief("en", SubtitleTranslator.STYLE_SPOKEN, lines = listOf("c1" to "Hello, boss."), speech = true, memory = memory)
        for (v2 in listOf(PromptsV2(), PromptsV2(3.5))) {
            val text = Scripted()
            SubtitleTranslator(text).translate(dub, v2)
            val story = Json.parseToJsonElement(text.prompts.single()).jsonObject["storyMemory"]!!.jsonObject
            assertEquals(memory.confirmed, story["confirmed"]!!.jsonArray.map { it.jsonPrimitive.content })
            assertEquals(memory.suggested, story["suggested"]!!.jsonArray.map { it.jsonPrimitive.content })
            assertTrue(text.systems.single()!!.endsWith(SubtitleTranslator.MEMORY_RULE))
            val plain = Scripted()
            SubtitleTranslator(plain).translate(dub.copy(memory = StoryFacts()), v2)
            assertFalse("storyMemory" in plain.prompts.single())
            assertFalse(SubtitleTranslator.MEMORY_RULE in plain.systems.single()!!, "no memory: the system text of before")
        }
    }
}
