package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.prompts.PromptsV2
import io.github.alalkipgen.autoflow.ai.recap.RecapPrompts
import io.github.alalkipgen.autoflow.core.config.LintConfig
import io.github.alalkipgen.autoflow.core.text.BurmeseLint
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** C-3 / C-6 without requests: the eval set, the arms and runs, the checks, both gates, the report and the fallback (fake answers). */
class PromptEvalTest {
    private val set = EvalSet.parse(File("../docs/perf/prompt-eval/eval-set.json").readText())
    private val lint = LintConfig.parse(File("../config/lint.json").readText())
    private val score = PromptEvalScore(BurmeseLint(lint), lint.maxSyllablesPerSecond)

    /**
     * v1 answers talk about the video in Latin letters; v2 answers keep names in Myanmar script. [dropsNumbers]: the
     * translations leave the numbers out (a weaker model). [busyFirst] calls answer "rate limited".
     */
    private class Fake(private val model: String = "fake", private val dropsNumbers: Boolean = false, private var busyFirst: Int = 0) : TextProvider {
        var calls = 0
        private companion object { val ENDINGS = listOf("တယ်။", "ပါပြီ။", "လား။", "မယ်။") }
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            calls++
            if (busyFirst > 0) { busyFirst--; return AiResult.RateLimited(null, "busy") }
            val v2 = system == PromptsV2.RECAP_SYSTEM || system == PromptsV2.DUB_SYSTEM || system == PromptsV2.SUBTITLES_SYSTEM
            fun say(source: String, names: List<Pair<String, String>>, i: Int, numbers: Boolean = true): String {
                val digits = if (numbers) PromptEvalScore.numbers(source).joinToString(" ") else ""
                return if (v2) (names.filter { source.contains(it.first) }.joinToString(" ") { it.second } + " $digits ဖြစ်" + ENDINGS[i % ENDINGS.size]).trim()
                else "ဒီဗီဒီယိုမှာ " + names.filter { source.contains(it.first) }.joinToString(" ") { it.first } + " $digits ပြထားတယ်။"
            }
            val answer = when (system) {
                RecapPrompts.SYSTEM, PromptsV2.RECAP_SYSTEM -> {
                    val namesLine = prompt.substringAfter("Character names", "").lines().getOrElse(1) { "" }
                    val names = Regex("""(\S+) \(([^)]+)\)""").findAll(namesLine).map { it.groupValues[2] to it.groupValues[1] }.toList()
                    val scenes = Regex("""(?m)^scene (\d+):[^\n]*?(?: — dialogue: (.*))?$""").findAll(prompt).map { it.groupValues[1] to it.groupValues[2] }.toList()
                    """{"segments":[""" + scenes.joinToString(",") { (n, d) -> """{"scene":$n,"textMy":"${say(d, names, n.toInt())}"}""" } + "]}"
                }
                else -> {
                    val input = Json.parseToJsonElement(prompt.substringBefore("\n\n")).jsonObject
                    val names = input["names"]!!.jsonArray.map { it.jsonObject["from"]!!.jsonPrimitive.content to it.jsonObject["my"]!!.jsonPrimitive.content }
                    """{"lines":[""" + input["lines"]!!.jsonArray.mapIndexed { i, l ->
                        """{"id":"${l.jsonObject["id"]!!.jsonPrimitive.content}","textMy":"${say(l.jsonObject["text"]!!.jsonPrimitive.content, names, i, !dropsNumbers)}"}"""
                    }.joinToString(",") + "]}"
                }
            }
            return AiResult.Ok(Json.parseToJsonElement(answer), Usage(model, promptTokens = 10, outputTokens = 5))
        }
    }

    private val main = "gemini-3.5-flash"
    private val lite = "gemini-3.5-flash-lite"
    private val arms = listOf(EvalArm(main, false), EvalArm(main, true), EvalArm(lite, false), EvalArm(lite, true))

    @Test fun theEvalSetIsFiveTranscriptsWithEveryLineInAScene() {
        assertEquals(5, set.items.size)
        set.items.forEach { item ->
            assertEquals(item.lines.size, item.scenes.indices.sumOf { item.linesIn(it).size }, item.id)
            assertTrue(item.scenes.indices.all { item.linesIn(it).isNotEmpty() }, item.id)
            assertEquals(item.lines.size, item.lines.map { it.id }.toSet().size, item.id)
            assertTrue(item.names.all { n -> item.lines.any { it.text.contains(n.from) } }, item.id)
        }
    }

    @Test fun fourArmsTwoRunsGiveBothGatesAndAReport() = runBlocking {
        val budget = TokenBudget(10_000_000, pacer = null)
        val texts = mapOf(main to CappedText(Fake(main), budget), lite to CappedText(Fake(lite, dropsNumbers = true), budget))
        val outputs = PromptEval({ texts.getValue(it.model) }, PromptsV2()).run(set, arms, runs = 2)
        assertEquals(5 * 3 * 4 * 2, outputs.size)
        assertEquals(listOf(1, 1, 1, 1), outputs.take(4).map { it.run }, "run → item → task → arm")
        assertEquals(arms, outputs.take(4).map { it.arm })
        assertTrue(outputs.all { it.error == null && !it.unanswered && it.answeredBy == it.model }, outputs.mapNotNull { it.error }.toString())
        assertTrue(budget.requests >= 120 && budget.spent == 15L * budget.requests, "one budget for every arm")
        assertEquals(setOf(main, lite), budget.byModel.keys)

        val prompt = PromptEvalReport.promptGate(set, outputs, score, main)
        assertEquals(30 to 0, prompt.cells to prompt.left)
        assertTrue(prompt.lintV2 > prompt.lintV1 && prompt.regressions.isEmpty() && prompt.v2Wins, prompt.toString())
        val v1Recap = outputs.first { it.task == EvalTask.RECAP && !it.v2 }
        assertTrue(score.kept(set.items.first(), v1Recap).filterKeys { it.startsWith("name:") }.values.none { it }, "v1 wrote the names in Latin letters")
        // v1 against v2 the other way round: v1 lost every name v2 kept, so v2 as the incumbent would see regressions.
        val swapped = outputs.map { it.copy(v2 = !it.v2) }
        assertFalse(PromptEvalReport.promptGate(set, swapped, score, main).v2Wins)
        assertTrue(PromptEvalReport.promptGate(set, swapped, score, main).regressions.isNotEmpty())

        val models = PromptEvalReport.modelGates(set, outputs, score, main, lite, v2 = true).associateBy { it.task }
        assertTrue(models.values.all { it.cells == 10 }, models.toString())
        assertTrue(models.getValue(EvalTask.RECAP).liteWins, "same writing → the cheaper model")
        assertFalse(models.getValue(EvalTask.DUB).liteWins, "numbers lost → Flash stays")
        assertFalse(models.getValue(EvalTask.SUBTITLES).liteWins)

        val md = PromptEvalReport.markdown(set, outputs, score, main, lite, "2026-12-02", listOf("fake run"))
        assertTrue("**G-PROMPT (decided on $main): v2 wins.**" in md, md)
        assertTrue(Regex("""(?m)^\| recap \| 10 \| 0 \| .* \| $lite \|$""").containsMatchIn(md), md)
        assertTrue(Regex("""(?m)^\| dub \| 10 \| 0 \| .* \| $main \|$""").containsMatchIn(md), md)
        assertEquals(120, Json.parseToJsonElement(PromptEvalReport.outputsJson(outputs)).jsonArray.size)
    }

    @Test fun busyCappedAndOtherModelAnswersAreLeftOutOfTheGates() = runBlocking {
        val once = Fake(main, busyFirst = 1)
        val budget = TokenBudget(10_000_000, pacer = null)
        val outputs = PromptEval({ CappedText(if (it.model == main) once else Fake(lite), budget) }, PromptsV2(), busyWaitMs = 0).run(set, arms, runs = 1)
        assertTrue(outputs.none { it.unanswered }, "a busy answer is asked again")
        assertEquals(15 * 2 + 1, once.calls)

        val always = Fake(main, busyFirst = Int.MAX_VALUE)
        val busy = PromptEval({ if (it.model == main) always else Fake(lite) }, PromptsV2(), busyWaitMs = 0).run(set, arms.take(1) + arms.drop(2), runs = 1)
        assertTrue(busy.filter { it.model == main }.all { it.busy && it.texts.isEmpty() })
        assertEquals(3 * 15, always.calls, "asked three times, then left out")
        val gates = PromptEvalReport.modelGates(set, busy, score, main, lite, v2 = false)
        assertTrue(gates.all { it.cells == 0 && it.left == 5 && !it.decided && !it.liteWins }, gates.toString())
        assertTrue("$main (fewer than ${ModelGate.MIN_CELLS} cells)" in PromptEvalReport.markdown(set, busy, score, main, lite, "d", emptyList()))

        // Through Chatbox: the same model still counts for G-MODEL, another one does not.
        val viaChatbox = outputs.map { if (it.model == lite) it.copy(answeredBy = UsageLimitFallback.CHATBOX_PREFIX + lite) else it }
        assertTrue(PromptEvalReport.modelGates(set, viaChatbox, score, main, lite, v2 = true).all { it.cells == 5 })
        val other = outputs.map { if (it.model == lite) it.copy(answeredBy = UsageLimitFallback.CHATBOX_PREFIX + "gemini-3.8-flash") else it }
        assertTrue(PromptEvalReport.modelGates(set, other, score, main, lite, v2 = true).all { it.cells == 0 })
        // G-PROMPT compares v1 with v2 only where both had the same model.
        val mixed = outputs.map { if (it.model == main && it.v2 && it.item == "t1") it.copy(answeredBy = "chatbox:gemini-3.8-flash") else it }
        assertEquals(12 to 3, PromptEvalReport.promptGate(set, mixed, score, main).let { it.cells to it.left })
    }

    @Test fun theCapStopsRequestsAndTheFallbackTakesOverAtTheUsageLimit() = runBlocking {
        val capped = CappedText(Fake(), cap = 100, pacer = null, outputGuess = 50)
        assertIs<AiResult.Ok<JsonElement>>(capped.json("""{"lines":[],"names":[]}""", JsonSchema(Json.parseToJsonElement("{}").jsonObject), "s"))
        assertEquals(15L, capped.spent, "the answer's own usage")
        assertEquals(AiResult.Failed("token_cap", "the token cap (100) is near"), capped.json("x".repeat(90), JsonSchema(Json.parseToJsonElement("{}").jsonObject), "s"))
        assertEquals(1 to 1, capped.requests to capped.refused)
        assertEquals(setOf("60000", "10:15", "3"), PromptEvalScore.numbers("၆၀,၀၀၀ နဲ့ 10:15၊ 3"))

        val schema = JsonSchema(Json.parseToJsonElement("{}").jsonObject)
        val limited = Fake(main, busyFirst = Int.MAX_VALUE)
        val chatbox = Fake(main)
        val fallback = UsageLimitFallback(limited, chatbox)
        val r = assertIs<AiResult.Ok<JsonElement>>(fallback.json("""{"lines":[],"names":[]}""", schema, "s"))
        assertEquals("chatbox:$main", r.usage!!.model)
        assertTrue(fallback.switched)
        fallback.json("""{"lines":[],"names":[]}""", schema, "s")
        assertEquals(1 to 2, limited.calls to chatbox.calls, "after the limit every request goes to Chatbox")
        assertIs<AiResult.RateLimited>(UsageLimitFallback(Fake(busyFirst = 1), null).json("{}", schema, "s"), "no Chatbox key: the limit as it was")
        val failing = object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?) = AiResult.Failed("http_503", "down")
        }
        val stays = UsageLimitFallback(failing, chatbox)
        assertEquals(AiResult.Failed("http_503", "down"), stays.json("{}", schema, "s"))
        assertFalse(stays.switched, "only the usage limit switches")
    }
}
