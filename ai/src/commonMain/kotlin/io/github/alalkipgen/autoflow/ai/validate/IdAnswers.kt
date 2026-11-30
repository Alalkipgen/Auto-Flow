package io.github.alalkipgen.autoflow.ai.validate

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.Usage
import kotlinx.serialization.json.JsonElement

/** One item of a model answer as decoded: its ID and its text; either may be missing. */
data class IdItem(val id: String?, val text: String?)

/** Why one item or one asked ID of an answer cannot be used (next-level §6.7). */
data class IdProblem(val kind: Kind, val id: String? = null, val detail: String = "") {
    enum class Kind { SHAPE, FAILED, NO_ID, UNKNOWN, DUPLICATE, BLANK, TOO_LONG, CHECK, MISSING }

    /** Plain English for a repair request. */
    fun describe(): String = when (kind) {
        Kind.SHAPE -> "the answer could not be read ($detail)"
        Kind.FAILED -> "the request failed ($detail)"
        Kind.NO_ID -> "an item has no id"
        Kind.UNKNOWN -> "id $id was not asked for"
        Kind.DUPLICATE -> "id $id appears more than once"
        Kind.BLANK -> "id $id has no text"
        Kind.TOO_LONG -> "the text of id $id is too long ($detail)"
        Kind.CHECK -> "id $id: $detail"
        Kind.MISSING -> "id $id is missing"
    }
}

/**
 * The shared answer rules (§6.7): every asked ID exactly once, no unknown or duplicate IDs, no blank text, a length
 * limit per ID ([maxLength], null = none) and extra line checks ([checks]: a problem in plain English, or null).
 * Burmese lint (P11-6a) joins through [checks].
 */
class IdRules(
    val maxLength: (id: String) -> Int? = { null },
    val checks: List<(id: String, text: String) -> String?> = emptyList(),
)

/**
 * Checks one answer item by item, in answer order: [add] returns the item's first problem (no ID → unknown → duplicate
 * → blank → too long → extra checks) or null when its text is usable. A duplicated ID is invalid as a whole: neither
 * copy is kept. Texts are trimmed.
 */
class IdChecker(private val expected: List<String>, private val rules: IdRules = IdRules()) {
    private val asked = expected.toSet()
    private val seen = mutableSetOf<String>()
    private val texts = mutableMapOf<String, String>()
    private val found = mutableListOf<IdProblem>()

    fun add(item: IdItem): IdProblem? {
        val id = item.id?.trim()?.takeIf { it.isNotEmpty() }
        val text = item.text?.trim().orEmpty()
        val problem = when {
            id == null -> IdProblem(IdProblem.Kind.NO_ID)
            id !in asked -> IdProblem(IdProblem.Kind.UNKNOWN, id)
            !seen.add(id) -> IdProblem(IdProblem.Kind.DUPLICATE, id).also { texts.remove(id) }
            text.isEmpty() -> IdProblem(IdProblem.Kind.BLANK, id)
            else -> rules.maxLength(id)?.takeIf { text.length > it }?.let { IdProblem(IdProblem.Kind.TOO_LONG, id, "${text.length} > $it characters") }
                ?: rules.checks.firstNotNullOfOrNull { check -> check(id, text) }?.let { IdProblem(IdProblem.Kind.CHECK, id, it) }
        }
        if (problem == null) texts[id!!] = text else found += problem
        return problem
    }

    /** Usable texts in asked order, and every problem: the items' problems, then each asked ID that never came. */
    fun result(): IdCheck {
        val missing = expected.filter { it !in seen }.map { IdProblem(IdProblem.Kind.MISSING, it) }
        return IdCheck(expected.filter { it in texts }.associateWith { texts.getValue(it) }, found + missing)
    }
}

/** The usable texts of one answer by ID (asked order) and the problems of the rest. */
data class IdCheck(val valid: Map<String, String>, val problems: List<IdProblem>)

/**
 * Ask → validate → repair (§6.7): the first request asks every ID; each repair round asks again only the IDs still
 * invalid, with their problems, at most [rounds] times. A text is never dropped and never invented: whatever is still
 * invalid comes back in [Outcome.unresolved] with its reason, for the caller to show. A failed first request is
 * returned as it is; a failed repair round keeps what is finished and leaves the rest unresolved.
 */
class IdRepair(private val rounds: Int = MAX_ROUNDS) {
    data class Outcome(val texts: Map<String, String>, val unresolved: Map<String, String>, val usage: Usage?, val requests: Int)

    suspend fun run(
        expected: List<String>,
        rules: IdRules = IdRules(),
        decode: suspend (JsonElement) -> List<IdItem>,
        ask: suspend (ids: List<String>, problems: List<IdProblem>) -> AiResult<JsonElement>,
    ): AiResult<Outcome> {
        val texts = mutableMapOf<String, String>()
        var todo = expected.distinct()
        var problems = emptyList<IdProblem>()
        var usage: Usage? = null
        var requests = 0
        while (todo.isNotEmpty() && requests <= rounds) {
            when (val r = ask(todo, problems)) {
                is AiResult.Ok -> {
                    usage = usage.plus(r.usage)
                    val checker = IdChecker(todo, rules)
                    problems = try {
                        decode(r.value).forEach { checker.add(it) }
                        checker.result().also { texts.putAll(it.valid) }.problems
                    } catch (e: Exception) {
                        listOf(IdProblem(IdProblem.Kind.SHAPE, detail = e.message ?: "invalid output"))
                    }
                    todo = todo.filter { it !in texts }
                }
                is AiResult.Failed, is AiResult.RateLimited, is AiResult.Deferred -> if (requests == 0) return failure(r) else {
                    problems = listOf(IdProblem(IdProblem.Kind.FAILED, detail = message(r)))
                    requests++
                    break
                }
            }
            requests++
        }
        val unresolved = todo.associateWith { id -> (problems.firstOrNull { it.id == id } ?: problems.firstOrNull())?.describe() ?: "no usable answer" }
        return AiResult.Ok(Outcome(expected.filter { it in texts }.associateWith { texts.getValue(it) }, unresolved, usage, requests))
    }

    private fun failure(r: AiResult<*>): AiResult<Nothing> = when (r) {
        is AiResult.Failed -> r
        is AiResult.RateLimited -> r
        is AiResult.Deferred -> r
        is AiResult.Ok -> error("not a failure")
    }

    private fun message(r: AiResult<*>): String = when (r) {
        is AiResult.Failed -> r.msg.ifBlank { r.code }
        is AiResult.RateLimited -> r.message.ifBlank { "rate limited" }
        is AiResult.Deferred -> r.instruction
        is AiResult.Ok -> ""
    }

    private fun Usage?.plus(other: Usage?): Usage? = when {
        other == null -> this
        this == null -> other
        else -> Usage(other.model, attempts + other.attempts, latencyMs + other.latencyMs, sum(promptTokens, other.promptTokens),
            sum(outputTokens, other.outputTokens), sum(thoughtTokens, other.thoughtTokens))
    }

    private fun sum(a: Int?, b: Int?) = if (a == null && b == null) null else (a ?: 0) + (b ?: 0)

    companion object {
        /** At most two repair rounds after the first request (§6.7). */
        const val MAX_ROUNDS = 2

        /** The repair note added to a prompt: which IDs to answer again, and why. */
        fun repairNote(ids: List<String>, problems: List<IdProblem>): String =
            "Your previous answer had problems: " + problems.joinToString("; ") { it.describe() } +
                ". Answer again only for these ids: " + ids.joinToString(", ") + "."
    }
}
