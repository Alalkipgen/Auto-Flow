package io.github.alalkipgen.autoflow.ai.recap

import io.github.alalkipgen.autoflow.core.recap.AiTimingStage
import io.github.alalkipgen.autoflow.core.recap.timedAiStage

import io.github.alalkipgen.autoflow.ai.AiCodes
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.validate.IdChecker
import io.github.alalkipgen.autoflow.ai.validate.IdItem
import io.github.alalkipgen.autoflow.ai.validate.IdProblem
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.config.RecapScriptChunking
import io.github.alalkipgen.autoflow.ai.prompts.PromptsV2
import io.github.alalkipgen.autoflow.core.recap.RecapStyle
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * One picked scene for the script prompt: movie time and the subtitle lines inside it ("" when none). P13-4 (Watch Mode,
 * D-176): [seen] = what the ledger's beats show, [note] = what the story outline says must be told here; both are
 * printed only when not blank, so every other prompt stays byte-identical.
 */
data class SceneBrief(val startMs: Long, val endMs: Long, val dialogue: String = "", val seen: String = "", val note: String = "")

/** Everything the recap script prompt needs (docs/specs/recap.md §4). [summary] may be Burmese or English. */
data class RecapBrief(
    val title: String,
    val summary: String,
    val style: RecapStyle,
    val scenes: List<SceneBrief>,
    /** Spoken (casual) vs Written (formal) Burmese; affects the prompt and TTS (5B-7). */
    val register: io.github.alalkipgen.autoflow.core.recap.RecapRegister = io.github.alalkipgen.autoflow.core.recap.RecapRegister.SPOKEN,
    /**
     * Character names (Burmese + English) from the Character Bible (5B-7).
     * Each entry: "နာမည် (English Name)" or just the Burmese name. Inserted into the prompt so the AI
     * uses them consistently instead of making up romanisations.
     */
    val names: List<String> = emptyList(),
    /** Hook style for the first block (5B-7). [io.github.alalkipgen.autoflow.core.recap.RecapHookStyle.DEFAULT] = no instruction. */
    val hookStyle: io.github.alalkipgen.autoflow.core.recap.RecapHookStyle = io.github.alalkipgen.autoflow.core.recap.RecapHookStyle.DEFAULT,
    /**
     * Source / credit line appended to the last block (5B-7).
     * Example: "ကား — The Avengers (2012) မှ". Empty = no credit.
     */
    val creditLine: String = "",
    /** P11-8c: Category × Tone × Telling modules (D-155); empty = no preset lines, the prompt of before. */
    val preset: io.github.alalkipgen.autoflow.core.recap.ScriptPreset = io.github.alalkipgen.autoflow.core.recap.ScriptPreset(),    /** P11-11: the story memory beyond the names (D-157); empty = no memory lines, the prompt of before. */
    val memory: io.github.alalkipgen.autoflow.core.prompt.StoryFacts = io.github.alalkipgen.autoflow.core.prompt.StoryFacts(),
)

/**
 * Burmese recap narration, one text per picked scene (spec §4), on any [TextProvider].
 *
 * D-133: a recap of at most [RecapScriptChunking.singleMaxSeconds] of scenes is one request (as before); a longer one,
 * or one whose single answer was cut off / timed out, is written in consecutive parts that each carry the summary,
 * names and the last finished texts. Every answer is matched by scene number, never by position. A wrong count,
 * order or shape is retried once with the error appended, then `Failed("invalid_output")`. A part cut off at the
 * output limit or timed out is halved and asked again; a 429 stops at once. Finished parts are reported through
 * `progress` so the caller can keep them and resume ([write] `resume`).
 *
 * D-135: every timed answer teaches [pace]; parts are then sized to the measured speed (the first part of a run that
 * has no measurement yet uses `chunkSeconds`), the parts still to ask are cut again after each answer, and a recap
 * within the single limit that is predicted to be too slow goes in parts. Once a part had to be halved in a run, the
 * remaining parts are left as they are.
 */
class RecapScriptGenerator(
    private val text: TextProvider,
    chunking: RecapScriptChunking = RecapScriptChunking(),
    private val pace: ScriptPace = ScriptPace(),
) {
    private val chunking = chunking.safe()

    /**
     * [resume]: texts by 0-based scene index kept from an earlier run of the same brief (only the rest is asked for).
     * [progress]: after each finished part, every text so far, the finished part count and the current part total.
     * [v2]: the P11-8a rule pack (flag `prompts.v2`); null = the v1 prompts, byte-identical.
     */
    suspend fun write(
        brief: RecapBrief,
        resume: Map<Int, String> = emptyMap(),
        v2: PromptsV2? = null,
        progress: (suspend (done: Map<Int, String>, part: Int, parts: Int) -> Unit)? = null,
    ): AiResult<List<String>> {
        val n = brief.scenes.size
        if (n == 0) return AiResult.Ok(emptyList())
        val done = resume.filter { (i, t) -> i in 0 until n && t.isNotBlank() }.toMutableMap()
        var usage: Usage? = null
        var singleFailed = false
        if (done.isEmpty() && ScriptPace.single(chunking, RecapPrompts.seconds(brief.scenes), pace.msPerSecond())) {
            when (val r = ask(RecapPrompts.prompt(brief, v2), v2, 0 until n)) {
                is AiResult.Ok -> {
                    learn(r.usage, brief, 0 until n)
                    return AiResult.Ok(List(n) { r.value.getValue(it) }, r.usage)
                }
                is AiResult.Failed -> if (!splittable(r) || n < 2) return r else singleFailed = true // too long for one answer: parts
                is AiResult.RateLimited -> return r
                is AiResult.Deferred -> return r
            }
        }
        var chunk = ScriptPace.partSeconds(chunking, pace.msPerSecond())
        val queue = ArrayDeque(RecapPrompts.parts(brief.scenes, chunk).flatMap { part -> missingRuns(part, done) })
        // The whole recap already failed as one answer: never ask for the same span again.
        if (singleFailed && queue.size == 1) queue.removeFirst().let { all -> queue.addAll(halves(all)) }
        var resize = !singleFailed
        var finished = 0
        while (queue.isNotEmpty()) {
            val part = queue.removeFirst()
            val prompt = RecapPrompts.partPrompt(brief, part, previous(done, part.first), chunking.contextBlocks, v2)
            when (val r = ask(prompt, v2, part)) {
                is AiResult.Ok -> {
                    done.putAll(r.value)
                    usage = usage.plus(r.usage)
                    finished++
                    learn(r.usage, brief, part)
                    val next = ScriptPace.partSeconds(chunking, pace.msPerSecond())
                    if (resize && next != chunk && queue.isNotEmpty()) {
                        chunk = next
                        val rest = queue.toList()
                        queue.clear()
                        queue.addAll(RecapPrompts.replan(brief.scenes, rest, chunk))
                    }
                    progress?.invoke(done.toMap(), finished, finished + queue.size)
                }
                is AiResult.Failed -> {
                    if (!splittable(r) || part.count() < 2) return r
                    resize = false
                    halves(part).reversed().forEach { queue.addFirst(it) }
                }
                is AiResult.RateLimited -> return r
                is AiResult.Deferred -> return r
            }
        }
        val texts = List(n) { done.getValue(it) }.toMutableList()
        // Parts never see the credit instruction: the app appends the exact text once, after the last scene.
        if (brief.creditLine.isNotBlank() && !texts.last().endsWith(brief.creditLine.trim())) texts[n - 1] = texts[n - 1] + "\n" + brief.creditLine.trim()
        return AiResult.Ok(texts, usage)
    }

    /** One request for [scenes] (0-based indexes): retried once with the problem, like the storyboard. */
    private suspend fun ask(base: String, v2: PromptsV2?, scenes: IntRange): AiResult<Map<Int, String>> {
        var p = base
        repeat(2) { attempt ->
            when (val r = text.json(p, RecapPrompts.schema(), if (v2 == null) RecapPrompts.SYSTEM else PromptsV2.RECAP_SYSTEM)) {
                is AiResult.Ok -> {
                    val problem = try {
                        return AiResult.Ok(timedAiStage(AiTimingStage.PARSE) { decode(r.value, scenes) }, r.usage)
                    } catch (e: Exception) {
                        e.message ?: "invalid output"
                    }
                    if (attempt == 1) return AiResult.Failed(INVALID_OUTPUT, "The model returned an unusable script twice: $problem")
                    p = "$base\n\nYour previous output was invalid: $problem. Return only valid JSON that matches the schema, " +
                        "with exactly one segment for each of scenes ${scenes.first + 1}..${scenes.last + 1}."
                }
                is AiResult.RateLimited -> return r
                is AiResult.Failed -> return r
                is AiResult.Deferred -> return r
            }
        }
        return AiResult.Failed(INVALID_OUTPUT, "unreachable")
    }

    /** Texts by 0-based scene index. Each requested scene number exactly once; any order; nothing else. */
    private fun decode(json: kotlinx.serialization.json.JsonElement, scenes: IntRange): Map<Int, String> {
        val items = (json as JsonObject)["segments"]?.jsonArray ?: error("missing \"segments\"")
        val count = scenes.count()
        require(items.size == count) { "expected $count segments, got ${items.size}" }
        // P11-10: the shared ID rules (§6.7), stopping at the first problem with the same words as before (D-133).
        val checker = IdChecker(scenes.map { (it + 1).toString() })
        items.forEach { item ->
            val o = item.jsonObject
            val number = (o["scene"] as? JsonPrimitive)?.contentOrNull?.trim()?.toIntOrNull()
            val problem = checker.add(IdItem(number?.toString(), (o["textMy"] as? JsonPrimitive)?.contentOrNull)) ?: return@forEach
            error(when (problem.kind) {
                IdProblem.Kind.NO_ID -> "a segment has no scene number"
                IdProblem.Kind.UNKNOWN -> "scene $number was not asked for (scenes ${scenes.first + 1}..${scenes.last + 1})"
                IdProblem.Kind.DUPLICATE -> "scene $number appears twice"
                else -> "scene $number has no textMy"
            })
        }
        return checker.result().valid.mapKeys { (id, _) -> id.toInt() - 1 }
    }

    /** D-135: time per second of scenes, from the attempt that answered. */
    private suspend fun learn(u: Usage?, brief: RecapBrief, part: IntRange) {
        if (u != null) pace.record(u.model, RecapPrompts.seconds(brief.scenes.slice(part)), u.latencyMs)
    }

    private fun halves(part: IntRange): List<IntRange> {
        val mid = part.first + part.count() / 2
        return listOf(part.first until mid, mid..part.last)
    }

    private fun splittable(r: AiResult.Failed) = r.code == AiCodes.OUTPUT_TRUNCATED || r.code == AiCodes.TIMEOUT

    /** The scenes of [part] that still need a text, as consecutive runs (a resumed run skips finished scenes). */
    private fun missingRuns(part: IntRange, done: Map<Int, String>): List<IntRange> {
        val runs = mutableListOf<IntRange>()
        var start = -1
        for (i in part) {
            if (i !in done) { if (start < 0) start = i }
            else if (start >= 0) { runs += start until i; start = -1 }
        }
        if (start >= 0) runs += start..part.last
        return runs
    }

    /** The finished texts just before scene [first], oldest first. */
    private fun previous(done: Map<Int, String>, first: Int): List<String> =
        (0 until first).reversed().asSequence().mapNotNull { done[it] }.take(chunking.contextBlocks).toList().reversed()

    private fun Usage?.plus(other: Usage?): Usage? = when {
        other == null -> this
        this == null -> other
        else -> Usage(other.model, attempts + other.attempts, latencyMs + other.latencyMs, sum(promptTokens, other.promptTokens),
            sum(outputTokens, other.outputTokens), sum(thoughtTokens, other.thoughtTokens))
    }

    private fun sum(a: Int?, b: Int?) = if (a == null && b == null) null else (a ?: 0) + (b ?: 0)

    companion object {
        const val INVALID_OUTPUT = "invalid_output"
    }
}

/** Prompt and schema for [RecapScriptGenerator]. */
object RecapPrompts {
    const val SYSTEM = "You write Burmese narration for movie recap videos (a narrator retells a movie over its scenes). " +
        "Write Myanmar Unicode Burmese. Never write English in textMy except names. Return only JSON that matches the schema."

    /** Burmese narration speed used to size each text (spec §4). */
    const val SYLLABLES_PER_SECOND = 4

    /** Subtitle text sent per scene (spec §4). */
    const val DIALOGUE_CHARS = 600

    /**
     * D-133: no `minItems` / `maxItems`. Array bounds multiply the constrained-decoding state per position (Gemini
     * structured-output guide); the count and scene numbers are checked in code instead.
     */
    fun schema(): JsonSchema = JsonSchema(
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("segments") {
                    put("type", "array")
                    putJsonObject("items") {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("scene") { put("type", "integer") }
                            putJsonObject("textMy") { put("type", "string") }
                        }
                        putJsonArray("required") { add("scene"); add("textMy") }
                    }
                }
            }
            putJsonArray("required") { add("segments") }
        },
    )

    /** Rounded seconds of one scene, as the prompt states them. */
    fun seconds(s: SceneBrief): Long = (s.endMs - s.startMs + 500) / 1000

    fun seconds(scenes: List<SceneBrief>): Long = scenes.sumOf { seconds(it) }

    /**
     * D-133: consecutive scene runs (0-based) of at most [chunkSeconds] each; a longer scene is a part on its own.
     * [within] limits the cut to those scenes (D-135 re-planning).
     */
    fun parts(scenes: List<SceneBrief>, chunkSeconds: Int, within: IntRange = scenes.indices): List<IntRange> {
        val parts = mutableListOf<IntRange>()
        if (within.isEmpty()) return parts
        var start = within.first
        var total = 0L
        for (i in within) {
            val sec = seconds(scenes[i])
            if (i > start && total + sec > chunkSeconds) { parts += start until i; start = i; total = 0 }
            total += sec
        }
        parts += start..within.last
        return parts
    }

    /** D-135: the parts still to ask ([rest], in order) cut again at [chunkSeconds]; scenes already written stay gaps. */
    fun replan(scenes: List<SceneBrief>, rest: List<IntRange>, chunkSeconds: Int): List<IntRange> {
        val runs = mutableListOf<IntRange>()
        rest.forEach { r ->
            val last = runs.lastOrNull()
            if (last != null && last.last + 1 == r.first) runs[runs.lastIndex] = last.first..r.last else runs += r
        }
        return runs.flatMap { parts(scenes, chunkSeconds, it) }
    }

    /**
     * D-133: the prompt for one part ([part] = 0-based scene indexes). Scene numbers stay those of the whole recap;
     * [previous] = the last finished texts before it. The hook only reaches the part with scene 1; no credit here.
     */
    fun partPrompt(brief: RecapBrief, part: IntRange, previous: List<String>, contextBlocks: Int = previous.size, v2: PromptsV2? = null): String = buildString {
        val last = part.last == brief.scenes.size - 1
        appendLine("Write part of the narration of a recap of the movie \"${brief.title}\": scenes ${part.first + 1} to ${part.last + 1} " +
            "of ${brief.scenes.size}, ${part.count()} segment(s), one per scene below, in this order.")
        styleLines(brief, v2)
        appendLine("The segments together must tell the story in order; do not repeat the same sentence. scene = the number below.")
        appendLine(
            when {
                part.first == 0 && last -> "This part is the whole recap."
                part.first == 0 -> "This is the opening: introduce the story, but do not end it — the narration continues after these scenes."
                last -> "This is the last part: continue from the previous part and bring the story to its end. Do not re-introduce the movie."
                else -> "This part continues the previous one: do not re-introduce the movie or repeat earlier sentences, and do not end the story."
            },
        )
        names(brief)
        if (part.first == 0) hook(brief, v2)
        summary(brief)
        val context = previous.takeLast(contextBlocks)
        if (context.isNotEmpty()) {
            appendLine("The narration so far ended with:")
            context.forEach { appendLine(it.trim()) }
        }
        appendLine("Scenes:")
        part.forEach { i -> scene(i, brief.scenes[i], v2) }
    }

    private fun StringBuilder.styleLines(brief: RecapBrief, v2: PromptsV2?) {
        appendLine(
            when (brief.style) {
                RecapStyle.PLAIN -> "Style: neutral storytelling — tell what happens and why it matters, like a calm narrator."
                // P11-8a: v2 never talks to the viewer (rule 3).
                RecapStyle.COMMENTARY -> if (v2 != null) "Style: commentary — tell what happens and add short reactions (surprise, humour) " +
                    "about the story, never about the video, like a popular recap channel. Keep it respectful."
                else "Style: commentary — tell what happens and add short reactions and opinions (surprise, humour, " +
                    "what the viewer should notice), like a popular recap channel. Keep it respectful."
            },
        )
        appendLine(
            when (brief.register) {
                io.github.alalkipgen.autoflow.core.recap.RecapRegister.SPOKEN ->
                    "Register: everyday colloquial Burmese — the natural spoken register of Burmese recap channels, not literary."
                io.github.alalkipgen.autoflow.core.recap.RecapRegister.WRITTEN ->
                    "Register: formal written Burmese — grammatically complete sentences, as used in books or news."
            },
        )
        // P11-8c: the chosen preset modules, after Style and Register, in every prompt (one request or each part).
        io.github.alalkipgen.autoflow.ai.prompts.ScriptPresetPrompts.lines(brief.preset).forEach { appendLine(it) }
        if (v2 == null) appendLine("Each textMy must take about the scene's length to read aloud (about $SYLLABLES_PER_SECOND Burmese syllables per second); never much longer.")
        else appendLine("Each textMy must fit its scene read aloud: at most ${v2.rate} Burmese syllables per second, so at most the syllables given for its scene.")
    }

    private fun StringBuilder.names(brief: RecapBrief) {
        if (brief.names.isNotEmpty()) {
            appendLine("Character names (use exactly these spellings in textMy, never invent alternatives):")
            appendLine(brief.names.joinToString(", "))
        }
        // P11-11: read-only story memory in the one request and every part — confirmed facts locked, suggested ones hints.
        io.github.alalkipgen.autoflow.core.prompt.StoryMemory.promptLines(brief.memory).forEach { appendLine(it) }
    }

    private fun StringBuilder.hook(brief: RecapBrief, v2: PromptsV2?) {
        if (brief.hookStyle != io.github.alalkipgen.autoflow.core.recap.RecapHookStyle.DEFAULT) {
            val hookInstruction = when (brief.hookStyle) {
                io.github.alalkipgen.autoflow.core.recap.RecapHookStyle.QUESTION -> "Open segment 1 with a question that teases the main conflict — do not reveal the answer yet."
                io.github.alalkipgen.autoflow.core.recap.RecapHookStyle.QUOTE -> if (v2 != null) "Open segment 1 with a memorable line from the movie, retold as reported speech."
                else "Open segment 1 with a memorable quote or line of dialogue from the movie."
                io.github.alalkipgen.autoflow.core.recap.RecapHookStyle.ACTION -> "Open segment 1 by dropping straight into the action with no setup or introduction."
                io.github.alalkipgen.autoflow.core.recap.RecapHookStyle.DEFAULT -> ""
            }
            if (hookInstruction.isNotBlank()) appendLine("Hook for segment 1: $hookInstruction")
        }
    }

    private fun StringBuilder.summary(brief: RecapBrief) {
        if (brief.summary.isNotBlank()) {
            appendLine("Story summary from the owner (follow it; it may be Burmese or English):")
            appendLine(brief.summary.trim())
        }
    }

    private fun StringBuilder.scene(i: Int, s: SceneBrief, v2: PromptsV2? = null) {
        val sec = seconds(s)
        val budget = if (v2 == null) "about ${sec * SYLLABLES_PER_SECOND}" else "at most ${v2.syllables(s.endMs - s.startMs)}"
        append("scene ${i + 1}: ${clock(s.startMs)}-${clock(s.endMs)} ($sec s, $budget syllables)")
        if (s.seen.isNotBlank()) append(" — seen: ${s.seen}")
        if (s.note.isNotBlank()) append(" — must tell: ${s.note}")
        appendLine(if (s.dialogue.isBlank()) "" else " — dialogue: ${s.dialogue}")
    }

    /** The one-request prompt (unchanged by D-133 for recaps of at most `singleMaxSeconds`). */
    fun prompt(brief: RecapBrief, v2: PromptsV2? = null): String = buildString {
        appendLine("Write the narration of a recap of the movie \"${brief.title}\": ${brief.scenes.size} segment(s), one per scene below, in this order.")
        styleLines(brief, v2)
        appendLine("The segments together must tell the story in order; do not repeat the same sentence. scene = the number below.")
        names(brief)
        hook(brief, v2)
        if (brief.creditLine.isNotBlank()) {
            appendLine("Credit: append this exact text at the very end of the last segment's textMy (after a line break): ${brief.creditLine}")
        }
        summary(brief)
        appendLine("Scenes:")
        brief.scenes.forEachIndexed { i, s -> scene(i, s, v2) }
    }

    private fun clock(ms: Long): String {
        val s = ms / 1000
        return "${s / 3600}:${(s / 60 % 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}"
    }
}
