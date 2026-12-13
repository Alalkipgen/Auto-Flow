package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.recap.RecapShortener
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.model.*
import io.github.alalkipgen.autoflow.core.recap.*
import io.github.alalkipgen.autoflow.core.store.*
import io.github.alalkipgen.autoflow.core.text.ShortenTarget
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.ui.projects.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import kotlin.test.*

/** ✨ Shorten for Recap blocks: which blocks are sent with what limit, suggestions only, Apply per block. */
class RecapShortenModelTest {
    private val long = "မောင်မောင်က မြို့ကို ပြန်လာပြီး သူ့အမေကို ရှာဖို့ ဆုံးဖြတ်လိုက်တယ်။ ဒါပေမဲ့ သူ့အိမ်ဟောင်းမှာ ဘယ်သူမှ မရှိတော့ဘူး။"
    private val speak = "မောင်မောင် က မြို့ ကို ပြန် လာ ပြီး သူ့ အမေ ကို ရှာ ဖို့ ဆုံးဖြတ် လိုက် တယ်။ ဒါပေမဲ့ အိမ်ဟောင်း မှာ ဘယ်သူ မှ မရှိ ဘူး။"
    private val short = "မောင်မောင် မြို့ပြန်လာပြီး အမေကို ရှာတယ်။"
    private val story = RecapStory(source = RecapStory.SOURCE_MANUAL, register = RecapRegister.SPOKEN, blocks = listOf(
        RecapBlock("b1", listOf(RecapClip(0, 3_000)), long),
        RecapBlock("b2", listOf(RecapClip(3_000, 6_000)), long, speakMy = speak),
        RecapBlock("b3", listOf(RecapClip(6_000, 9_000)), short)))
    private fun row(i: Int, take: Long, recommended: FitChoice?) =
        FitRow(i, 3_000, take, take + 400, FitStatus.RUNS_ON, block = story.blocks[i].id, recommended = recommended)
    private val rows = listOf(row(0, 9_000, FitChoice.EXTEND), row(1, 8_000, FitChoice.EXTEND), row(2, 3_200, FitChoice.FREEZE))

    /** Answers every asked id with [answer]; records the prompts. */
    private class Answers(val answer: (String) -> String) : TextProvider {
        val prompts = mutableListOf<String>()
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            prompts += prompt
            val ids = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject.getValue("blocks").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
            return AiResult.Ok(buildJsonObject { putJsonArray("blocks") { ids.forEach { id -> addJsonObject { put("id", id); put("textMy", answer(id)) } } } })
        }
    }

    @Test fun onlyBlocksNoFitCanHoldAreSentWithTheTextTheirVoiceSaysAndItsSyllableLimit() {
        val fit = SmartFitConfig()
        val asks = RecapShortenModel.asks(story, rows, fit)
        assertEquals(listOf("b1", "b2"), asks.map { it.block.id }, "a block another fit can hold is not sent")
        assertEquals(long, asks[0].block.textMy); assertFalse(asks[0].speak)
        assertEquals(speak, asks[1].block.textMy, "Speak as is what the voice says"); assertTrue(asks[1].speak)
        assertEquals(listOf(1, 2), asks.map { it.n })
        val room = RecapFit.roomMs(3_000, 1f, fit)
        assertEquals(ShortenTarget.max(AudioCheck.syllables(long), room, 9_000), asks[0].block.maxSyllables)
        assertEquals(ShortenTarget.max(AudioCheck.syllables(speak), room, 8_000), asks[1].block.maxSyllables)
        assertTrue(asks.all { it.block.maxSyllables < AudioCheck.syllables(it.block.textMy) })
        assertEquals(listOf("မောင်မောင်"), RecapShortenModel.names(listOf(Character("c1", nameMy = "မောင်မောင်"),
            Character("c2", nameMy = "အခြား", confirmed = false), Character("c3"))))
    }

    @Test fun answersAreSuggestionsThatCloseOnceEveryBlockIsApplied() {
        val ai = Answers { short }
        val m = RecapShortenModel(RecapShortener(ai), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val asks = RecapShortenModel.asks(story, rows, SmartFitConfig())
        assertEquals(1, m.estimate(asks).requests)
        m.start("k", asks, RecapRegister.SPOKEN, listOf("မောင်မောင်"))
        val run = assertNotNull(m.run.value)
        assertFalse(run.busy); assertEquals(0, run.unresolved)
        assertEquals(listOf(RecapShortenRow("b1", 1, long, short, AudioCheck.syllables(short), asks[0].block.maxSyllables),
            RecapShortenRow("b2", 2, speak, short, AudioCheck.syllables(short), asks[1].block.maxSyllables, speak = true)), run.rows)
        assertTrue("\"names\":[\"မောင်မောင်\"]" in ai.prompts.single())
        m.applied("b1", true); assertTrue(m.run.value!!.rows.first().applied)
        m.applied("b2", true); assertNull(m.run.value, "nothing left to apply: the answer closes")
    }

    @Test fun applyReplacesTheTextClearsSpeakAsAndRefusesABlockThatChanged() {
        val root = Files.createTempDirectory("recap-shorten").toFile()
        val dir = File(root, "one.autoflow").path
        val fs = JvmFs(); val store = ProjectStore(fs); val current = CurrentProject()
        val session = ProjectSession(fs, store, ProjectIndex(fs, File(root, "index.json").path), current)
        val p = (store.create(dir, "One", Mode.MOVIE_RECAP) as CoreResult.Ok).value
        val id = (ArtifactStore(fs, dir).put(CoreJson.encodeToString(RecapStory.serializer(), story).encodeToByteArray(), ArtifactKind.RECAP_SCRIPT, "json") as CoreResult.Ok).value.id
        current.set(OpenProject(dir, (store.save(dir, p.copy(recap = RecapV2(story = id, storyApproved = true))) as CoreResult.Ok).value))
        val model = RecapModel(session, fs, null, null, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        model.refresh()
        assertFalse(model.applyShortened(RecapShortenRow("b2", 2, "something else", short, 10, 12, speak = true)), "the block changed since")
        assertTrue(model.applyShortened(RecapShortenRow("b2", 2, speak, short, 10, 12, speak = true)))
        val saved = (store.open(dir) as CoreResult.Ok).value.recap!!
        val b2 = (session.readJson(saved.story!!, RecapStory.serializer()) as CoreResult.Ok).value.blocks[1]
        assertEquals(short, b2.textMy); assertNull(b2.speakMy)
        assertFalse(saved.storyApproved, "a story change clears the approval")
    }
}
