package io.github.alalkipgen.autoflow.ai.validate

import io.github.alalkipgen.autoflow.ai.AiCodes
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P11-10 (next-level §6.7): the shared ID rules and the bounded repair of invalid IDs only. */
class IdRepairTest {
    private fun items(json: JsonElement): List<IdItem> = (json as JsonObject)["items"]!!.let { it as JsonArray }.map {
        val o = it as JsonObject
        IdItem((o["id"] as? JsonPrimitive)?.contentOrNull, (o["text"] as? JsonPrimitive)?.contentOrNull)
    }

    private fun answer(vararg pairs: Pair<String?, String?>): AiResult<JsonElement> = AiResult.Ok(Json.parseToJsonElement(
        pairs.joinToString(",", """{"items":[""", "]}") { (id, t) -> "{" + listOfNotNull(id?.let { "\"id\":\"$it\"" }, t?.let { "\"text\":\"$it\"" }).joinToString(",") + "}" },
    ), Usage("m", latencyMs = 10, promptTokens = 5))

    private class Asked { val ids = mutableListOf<List<String>>(); val problems = mutableListOf<List<IdProblem>>() }

    private suspend fun run(vararg answers: AiResult<JsonElement>, rules: IdRules = IdRules(), asked: Asked = Asked()) =
        IdRepair().run(listOf("a", "b", "c"), rules, { items(it) }) { ids, problems ->
            asked.ids += ids; asked.problems += problems
            answers[asked.ids.size - 1]
        }

    @Test fun everyRuleNamesItsProblemInAnswerOrder() {
        val rules = IdRules(maxLength = { if (it == "c") 3 else null }, checks = listOf { _, t -> if ("x" in t) "has an x" else null })
        val c = IdChecker(listOf("a", "b", "c", "d", "e"), rules)
        assertNull(c.add(IdItem("a", " one ")))
        assertEquals(IdProblem.Kind.NO_ID, c.add(IdItem(" ", "t"))?.kind)
        assertEquals(IdProblem(IdProblem.Kind.UNKNOWN, "z"), c.add(IdItem("z", "t")))
        assertEquals(IdProblem(IdProblem.Kind.BLANK, "b"), c.add(IdItem("b", "  ")))
        assertEquals(IdProblem.Kind.TOO_LONG, c.add(IdItem("c", "long"))?.kind)
        assertEquals(IdProblem(IdProblem.Kind.CHECK, "d", "has an x"), c.add(IdItem("d", "xx")))
        assertEquals(IdProblem(IdProblem.Kind.DUPLICATE, "a"), c.add(IdItem("a", "again")))
        val r = c.result()
        assertEquals(emptyMap(), r.valid, "a duplicated id keeps neither copy; the rest are invalid")
        assertEquals(IdProblem(IdProblem.Kind.MISSING, "e"), r.problems.last())
        assertEquals("id z was not asked for", r.problems[1].describe())
    }

    @Test fun aGoodAnswerIsOneRequestInAskedOrder() = runTest {
        val asked = Asked()
        val r = assertIs<AiResult.Ok<IdRepair.Outcome>>(run(answer("c" to "3", "a" to " 1", "b" to "2"), asked = asked)).value
        assertEquals(listOf("a" to "1", "b" to "2", "c" to "3"), r.texts.toList())
        assertEquals(emptyMap(), r.unresolved)
        assertEquals(1, r.requests)
        assertEquals(listOf(listOf("a", "b", "c")), asked.ids)
    }

    @Test fun repairAsksOnlyTheInvalidIdsWithTheirProblems() = runTest {
        val asked = Asked()
        val r = assertIs<AiResult.Ok<IdRepair.Outcome>>(run(answer("a" to "1", "b" to " ", "z" to "?"), answer("b" to "2", "c" to "3"), asked = asked)).value
        assertEquals(mapOf("a" to "1", "b" to "2", "c" to "3"), r.texts)
        assertEquals(listOf(listOf("a", "b", "c"), listOf("b", "c")), asked.ids)
        assertEquals(listOf(IdProblem(IdProblem.Kind.BLANK, "b"), IdProblem(IdProblem.Kind.UNKNOWN, "z"), IdProblem(IdProblem.Kind.MISSING, "c")), asked.problems[1])
        assertEquals(Usage("m", attempts = 2, latencyMs = 20, promptTokens = 10), r.usage)
        val note = IdRepair.repairNote(asked.ids[1], asked.problems[1])
        assertEquals("Your previous answer had problems: id b has no text; id z was not asked for; id c is missing. Answer again only for these ids: b, c.", note)
    }

    @Test fun atMostTwoRepairRoundsThenTheRestIsShownNeverInvented() = runTest {
        val asked = Asked()
        val r = assertIs<AiResult.Ok<IdRepair.Outcome>>(run(answer("a" to "1"), answer("b" to ""), answer(), answer("b" to "late", "c" to "late"), asked = asked)).value
        assertEquals(3, asked.ids.size, "the first request and two repair rounds")
        assertEquals(mapOf("a" to "1"), r.texts)
        assertEquals(mapOf("b" to "id b is missing", "c" to "id c is missing"), r.unresolved)
    }

    @Test fun anUnreadableAnswerCountsAsInvalidForEveryAskedId() = runTest {
        val asked = Asked()
        val r = assertIs<AiResult.Ok<IdRepair.Outcome>>(run(AiResult.Ok(Json.parseToJsonElement("[1]")), answer("a" to "1", "b" to "2", "c" to "3"), asked = asked)).value
        assertEquals(3, r.texts.size)
        assertEquals(IdProblem.Kind.SHAPE, asked.problems[1].single().kind)
        assertEquals(listOf("a", "b", "c"), asked.ids[1])
    }

    @Test fun aFailedFirstRequestIsReturnedAndAFailedRepairKeepsWhatIsFinished() = runTest {
        val busy = AiResult.Failed("http_503", "overloaded")
        assertEquals(busy, run(busy))
        val blocked = AiResult.Failed(AiCodes.BLOCKED, "Answer blocked: SAFETY")
        val r = assertIs<AiResult.Ok<IdRepair.Outcome>>(run(answer("a" to "1", "b" to "2"), blocked)).value
        assertEquals(mapOf("a" to "1", "b" to "2"), r.texts)
        assertEquals(mapOf("c" to "the request failed (Answer blocked: SAFETY)"), r.unresolved)
        assertEquals(2, r.requests)
    }

    @Test fun extraLineChecksAndLengthLimitsAreRepairedLikeAnyOtherProblem() = runTest {
        val rules = IdRules(maxLength = { 5 }, checks = listOf { _, t -> if (t.any { it in 'a'..'z' }) "Latin letters" else null })
        val asked = Asked()
        val r = assertIs<AiResult.Ok<IdRepair.Outcome>>(run(answer("a" to "၁", "b" to "abc", "c" to "၁၂၃၄၅၆"), answer("b" to "၂", "c" to "၃"), rules = rules, asked = asked)).value
        assertEquals(mapOf("a" to "၁", "b" to "၂", "c" to "၃"), r.texts)
        assertTrue(asked.problems[1].map { it.kind }.containsAll(listOf(IdProblem.Kind.CHECK, IdProblem.Kind.TOO_LONG)), asked.problems[1].toString())
    }
}
