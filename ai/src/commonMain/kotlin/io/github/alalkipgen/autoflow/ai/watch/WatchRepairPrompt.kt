package io.github.alalkipgen.autoflow.ai.watch

import io.github.alalkipgen.autoflow.core.watch.Beat
import io.github.alalkipgen.autoflow.core.watch.BeatWindow
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Text-only beat repair v1 (P13-0b T2, D-180; `watch.levers.repairByKind` on): when every problem left in a window can be
 * fixed from the beats' own fields ([io.github.alalkipgen.autoflow.core.watch.BeatRules.Problem.needsVideo] false), the
 * repair is sent without the video: [INSTRUCTIONS] (word for word in `docs/prompts/watch-repair.md`) + the window's times
 * + the window's beats in full, in film time + the problems; the answer has the schema of [WatchLedgerPrompt.SCHEMA].
 */
object WatchRepairPrompt {
    val INSTRUCTIONS: String = """
        Below are the story beats you listed for one part of a film, and the problems found in some of them. The video is not sent again: fix those beats from what they already say.
        Rules:
        1. Answer only the beats named in the problems, with their n, in the same JSON shape as before.
        2. Change only what a problem names; keep every other field exactly as it is.
        3. importance: 1 (background) to 5 (a turning point of the story).
        4. start and end stay seconds from the start of the whole film.
        5. If a beat cannot be fixed from what it already says, leave it out of the answer.
    """.trimIndent()

    /** [beats] = beat n → the beat as last answered (film time); [problems] = beat n → what is wrong with it. */
    fun text(window: BeatWindow, beats: Map<Int, Beat>, problems: Map<Int, String>): String = buildString {
        append(INSTRUCTIONS).append("\n\n")
        append("This part: ").append(WatchLedgerPrompt.sec(window.startMs)).append(" s to ").append(WatchLedgerPrompt.sec(window.endMs))
            .append(" s of the film (").append(WatchLedgerPrompt.clock(window.startMs)).append("–").append(WatchLedgerPrompt.clock(window.endMs)).append(").\n\n")
        append("Your beats:\n")
        beats.entries.sortedBy { it.key }.forEach { (n, b) -> append(json(n, b)).append('\n') }
        append("\nProblems: ").append(problems.entries.sortedBy { it.key }.joinToString("; ") { (n, p) -> "beat $n: $p" }).append('.')
    }

    private fun json(n: Int, b: Beat) = buildJsonObject {
        put("n", n)
        put("start", b.startMs / 1000.0)
        put("end", b.endMs / 1000.0)
        put("type", b.type.name)
        put("visualMy", b.visualMy)
        put("dialogue", b.dialogue)
        putJsonArray("castIds") { b.castIds.forEach { add(it) } }
        put("importance", b.importance)
    }.toString()
}
