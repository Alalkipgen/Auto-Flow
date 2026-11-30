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

/** P11-8b without requests: the eval set, the run, the checks, the gate, the report and the blind sheet (fake answers). */
class PromptEvalTest {
    private val set = EvalSet.parse(File("../docs/perf/prompt-eval/eval-set.json").readText())

    /** v1 answers talk about the video in Latin letters; v2 answers keep names in Myanmar script; the first audit is invalid once. */
    private class Fake : TextProvider {
        var audits = 0
        private companion object { val ENDINGS = listOf("တယ်။", "ပါပြီ။", "လား။", "မယ်။") }
        override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
            val v2 = system == PromptsV2.RECAP_SYSTEM || system == PromptsV2.DUB_SYSTEM || system == PromptsV2.SUBTITLES_SYSTEM
            fun say(source: String, names: List<Pair<String, String>>, i: Int): String {
                val digits = PromptEvalScore.numbers(source).joinToString(" ")
                return if (v2) (names.filter { source.contains(it.first) }.joinToString(" ") { it.second } + " $digits ဖြစ်" + ENDINGS[i % ENDINGS.size]).trim()
                else "ဒီဗီဒီယိုမှာ " + names.filter { source.contains(it.first) }.joinToString(" ") { it.first } + " $digits ပြထားတယ်။"
            }
            val answer = when (system) {
                PromptEval.AUDIT_SYSTEM -> {
                    audits++
                    if (audits == 1) """{"added":[]}"""
                    else if ("ဒီဗီဒီယိုမှာ" in prompt) """{"added":["The output talks about a video."],"dropped":[],"changed":[]}""" else """{"added":[],"dropped":[],"changed":[]}"""
                }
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
                        """{"id":"${l.jsonObject["id"]!!.jsonPrimitive.content}","textMy":"${say(l.jsonObject["text"]!!.jsonPrimitive.content, names, i)}"}"""
                    }.joinToString(",") + "]}"
                }
            }
            return AiResult.Ok(Json.parseToJsonElement(answer), Usage("fake", promptTokens = 10, outputTokens = 5))
        }
    }

    @Test fun theEvalSetIsFiveTranscriptsWithEveryLineInAScene() {
        assertEquals(5, set.items.size)
        set.items.forEach { item ->
            assertEquals(item.lines.size, item.scenes.indices.sumOf { item.linesIn(it).size }, item.id)
            assertTrue(item.scenes.indices.all { item.linesIn(it).isNotEmpty() }, item.id)
            assertEquals(item.lines.size, item.lines.map { it.id }.toSet().size, item.id)
            assertTrue(item.names.all { n -> item.lines.any { it.text.contains(n.from) } }, item.id)
        }
    }

    @Test fun aFakeRunIsScoredGatedAndGivesABlindSheet() = runBlocking {
        val fake = Fake()
        val text = CappedText(fake, cap = 10_000_000, pacer = null)
        val outputs = PromptEval(text, PromptsV2()).run(set)
        assertEquals(30, outputs.size)
        assertTrue(outputs.all { it.error == null && it.drift != null }, outputs.mapNotNull { it.error }.toString())
        assertEquals(31, fake.audits, "one audit per output, the first one repaired")
        val lint = LintConfig.parse(File("../config/lint.json").readText())
        val score = PromptEvalScore(BurmeseLint(lint), lint.maxSyllablesPerSecond)
        val gate = PromptEvalReport.gate(set, outputs, score)
        assertTrue(gate.lintV1 > 0 && gate.lintPass, gate.toString())
        assertEquals(emptyList(), gate.regressions)
        assertTrue(gate.driftV2 < gate.driftV1 && gate.passed && gate.pairs == 15, gate.toString())
        // A pair the cap cut short is left out of the gate.
        val cut = outputs.map { if (it.item == "t1" && it.task == EvalTask.DUB && it.v2) it.copy(texts = emptyMap(), capped = true) else it }
        assertEquals(14 to 1, PromptEvalReport.gate(set, cut, score).let { it.pairs to it.capped })
        assertEquals(emptyList(), PromptEvalReport.gate(set, cut, score).regressions)
        val v1Recap = outputs.first { it.task == EvalTask.RECAP && !it.v2 }
        assertTrue(score.kept(set.items.first(), v1Recap).filterKeys { it.startsWith("name:") }.values.none { it }, "v1 wrote the names in Latin letters")

        val md = PromptEvalReport.markdown(set, outputs, score, "2026-11-30", listOf("fake run"))
        assertTrue("**Machine gate passed.**" in md && "Owner reading: **PENDING**" in md, md)
        val pairs = PromptEvalReport.pairs(set, outputs)
        assertEquals(10, pairs.size)
        assertEquals(pairs, PromptEvalReport.pairs(set, outputs), "the same seed gives the same sheet")
        assertTrue(pairs.any { it.aIsV2 } && pairs.any { !it.aIsV2 }, "A / B swapped at random")
        pairs.forEach { p -> assertFalse("ဒီဗီဒီယိုမှာ" in (if (p.aIsV2) p.a else p.b), "the key names the v2 text") }
        val sheet = PromptEvalReport.sheet(pairs)
        assertEquals(10, Regex("Better: ☐ A ☐ B ☐ Same — Meaning wrong: ☐ A ☐ B").findAll(sheet).count())
        assertFalse("| v2 |" in sheet || "| v1 |" in sheet, "the sheet itself is blind")
        assertEquals(10, Regex("""(?m)^\| \d+ \| v[12] \| v[12] \|$""").findAll(PromptEvalReport.key(pairs)).count())
        assertEquals(30, Json.parseToJsonElement(PromptEvalReport.outputsJson(outputs)).jsonArray.size)
    }

    @Test fun auditAnswersAreValidatedAndTheCapStopsRequests() = runBlocking {
        listOf("""[]""", """{"added":[],"dropped":[]}""", """{"added":[1],"dropped":[],"changed":[]}""", """{"added":[""],"dropped":[],"changed":[]}""")
            .forEach { assertIs<PromptEval.Result.Bad>(PromptEval.parseDrift(Json.parseToJsonElement(it)), it) }
        assertEquals(Drift(listOf("a"), emptyList(), listOf("c")),
            assertIs<PromptEval.Result.Ok>(PromptEval.parseDrift(Json.parseToJsonElement("""{"added":[" a "],"dropped":[],"changed":["c"]}"""))).drift)
        val capped = CappedText(Fake(), cap = 100, pacer = null, outputGuess = 50)
        assertIs<AiResult.Ok<JsonElement>>(capped.json("""{"lines":[],"names":[]}""", JsonSchema(Json.parseToJsonElement("{}").jsonObject), "s"))
        assertEquals(15L, capped.spent, "the answer's own usage")
        assertEquals(AiResult.Failed("token_cap", "the token cap (100) is near"), capped.json("x".repeat(90), JsonSchema(Json.parseToJsonElement("{}").jsonObject), "s"))
        assertEquals(1 to 1, capped.requests to capped.refused)
        assertEquals(setOf("60000", "10:15", "3"), PromptEvalScore.numbers("၆၀,၀၀၀ နဲ့ 10:15၊ 3"))
    }
}
