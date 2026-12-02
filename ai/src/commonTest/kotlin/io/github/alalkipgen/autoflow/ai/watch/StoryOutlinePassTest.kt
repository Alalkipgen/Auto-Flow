package io.github.alalkipgen.autoflow.ai.watch

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.recap.RecapPrompts
import io.github.alalkipgen.autoflow.ai.recap.SceneBrief
import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatRules
import io.github.alalkipgen.autoflow.core.watch.BeatType
import io.github.alalkipgen.autoflow.core.watch.StoryAnchor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** P13-4 (next-level §9, D-176): the story outline over the approved beats — ids checked, one repair, nothing guessed. */
class StoryOutlinePassTest {
    private class Answers(vararg val answers: String) : TextProvider {
        val prompts = mutableListOf<String>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt
            return AiResult.Ok(Json.parseToJsonElement(answers[(prompts.size - 1).coerceAtMost(answers.lastIndex)]))
        }
    }

    private val beats = listOf(
        Beat(BeatRules.id(1), 0, 6_000, BeatType.VISUAL, "ကောင်လေး လမ်းလျှောက်နေတယ်", importance = 2),
        Beat(BeatRules.id(2), 8_000, 15_000, BeatType.DIALOGUE, "ကောင်မလေး စကားပြောတယ်", "Where are you?", importance = 5),
        Beat(BeatRules.id(3), 70_000, 75_000, BeatType.VISUAL, "ခေါင်းစဉ်", importance = 1),
    )

    private fun answer(anchors: String = """[{"beat":"B002","note":"မေးခွန်း"}]""", skip: String = """["B003"]""", summary: String = "ဇာတ်လမ်း") =
        """{"title":"Tears","summaryMy":"$summary","anchors":$anchors,"skip":$skip}"""

    @Test fun oneRequestListsEveryBeatAndReturnsTheOutline() = runTest {
        val text = Answers(answer())
        val r = StoryOutlinePass(text).run(beats, "Tears of Steel", "A robot war.", 120_000) as AiResult.Ok
        assertEquals("Tears", r.value.outline.title)
        assertEquals(listOf(StoryAnchor("B002", "မေးခွန်း")), r.value.outline.anchors)
        assertEquals(listOf("B003"), r.value.outline.skip)
        assertEquals(1, r.value.requests)
        val prompt = text.prompts.single()
        assertTrue(prompt.startsWith(StoryOutlinePrompt.INSTRUCTIONS))
        assertTrue("Film: \"Tears of Steel\"" in prompt)
        assertTrue("Recap length: about 2:00 of the film shown (the beats below run 0:18)." in prompt)
        assertTrue("A robot war." in prompt)
        assertTrue("B002 0:08–0:15 (5) DIALOGUE: ကောင်မလေး စကားပြောတယ် — \"Where are you?\"" in prompt)
        assertTrue("B003 1:10–1:15 (1) VISUAL: ခေါင်းစဉ်" in prompt)
    }

    @Test fun unknownIdsAreAskedAgainOnceThenLeftOut() = runTest {
        val text = Answers(answer(skip = """["B009"]"""), answer(anchors = """[{"beat":"B002","note":""},{"beat":"B077","note":"x"}]""", skip = "[]"))
        val r = StoryOutlinePass(text).run(beats, "T", "", 60_000) as AiResult.Ok
        assertEquals(2, r.value.requests)
        assertTrue("these ids are not in the list: B009" in text.prompts[1])
        assertEquals(listOf("B002"), r.value.outline.anchors.map { it.beat })
        assertEquals(listOf("B077"), r.value.dropped)
        assertFalse("Owner's summary" in text.prompts[0], "no summary line without a summary")
    }

    @Test fun anAnchorIsNeverSkippedAndIdsAreCountedOnce() = runTest {
        val text = Answers(answer(anchors = """[{"beat":"b001","note":"a"},{"beat":"B001","note":"b"}]""", skip = """["B001","B003","B003"]"""))
        val o = (StoryOutlinePass(text).run(beats, "T", "", 60_000) as AiResult.Ok).value.outline
        assertEquals(listOf(StoryAnchor("B001", "a")), o.anchors)
        assertEquals(listOf("B003"), o.skip)
    }

    @Test fun noStoryOrTheWrongShapeTwiceFails() = runTest {
        val blank = Answers(answer(summary = " "))
        val r = StoryOutlinePass(blank).run(beats, "T", "", 60_000)
        assertEquals(StoryOutlinePass.INVALID_OUTPUT, (r as AiResult.Failed).code)
        assertEquals(2, blank.prompts.size)
        assertTrue("summaryMy was empty" in blank.prompts[1])
        val shape = Answers("""{"beats":[]}""", answer())
        assertTrue(StoryOutlinePass(shape).run(beats, "T", "", 60_000) is AiResult.Ok)
        assertTrue("it was not the asked JSON" in shape.prompts[1])
    }

    @Test fun aFailureIsPassedOn() = runTest {
        val limited = object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> = AiResult.RateLimited(30_000)
        }
        assertTrue(StoryOutlinePass(limited).run(beats, "T", "", 60_000) is AiResult.RateLimited)
    }

    @Test fun theScenePromptShowsSeenAndNoteOnlyWhenGiven() {
        val plain = SceneBrief(0, 5_000, "Hi")
        val watched = plain.copy(seen = "ကောင်လေး", note = "အစ")
        val brief = io.github.alalkipgen.autoflow.ai.recap.RecapBrief("T", "", io.github.alalkipgen.autoflow.core.recap.RecapStyle.PLAIN, listOf(plain))
        val p1 = RecapPrompts.prompt(brief)
        assertTrue("scene 1: 0:00:00-0:00:05 (5 s, at most 20 syllables) — dialogue: Hi\n" in p1)
        assertFalse("seen:" in p1)
        val p2 = RecapPrompts.prompt(brief.copy(scenes = listOf(watched)))
        assertTrue("scene 1: 0:00:00-0:00:05 (5 s, at most 20 syllables) — seen: ကောင်လေး — must tell: အစ — dialogue: Hi\n" in p2)
    }
}
