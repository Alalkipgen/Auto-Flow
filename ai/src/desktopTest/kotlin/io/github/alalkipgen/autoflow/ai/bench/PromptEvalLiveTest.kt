package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.prompts.PromptsV2
import io.github.alalkipgen.autoflow.core.config.LintConfig
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.github.alalkipgen.autoflow.core.text.BurmeseLint
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * The model eval (the model gate; criteria in `docs/perf/model-prompt-eval.md`; the prompt gate was decided by its run of
 * 2026-12-02). Real requests: skipped unless `-PliveAi=true` and `GEMINI_API_KEY` is set. The five eval
 * transcripts get Recap script, Dubbing and Subtitles translation with the prompt set on [MAIN] and on [LITE], three runs, each model pinned and asked the thinking of
 * `watch.thinking` (minimal); when the Gemini key hits its usage limit the rest goes through Chatbox AI
 * (CHATBOX_API_KEY, [UsageLimitFallback]). The report and every output go to `ai/build/prompt-eval/`. Tokens are
 * counted against AUTOFLOW_BENCH_MAX_TOKENS (default 250 000, spec cap 300 000).
 */
class PromptEvalLiveTest {
    @Test
    fun promptEval() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("PromptEvalLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        val set = EvalSet.parse(File("../docs/perf/prompt-eval/eval-set.json").readText())
        val lintConfig = LintConfig.parse(File("../config/lint.json").readText())
        val out = File("build/prompt-eval").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val cap = System.getenv("AUTOFLOW_BENCH_MAX_TOKENS")?.toLongOrNull()?.coerceAtMost(300_000) ?: 250_000
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 180_000 } }
        val budget = TokenBudget(cap, RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 6))
        val chatboxKey = System.getenv("CHATBOX_API_KEY")
        val texts = runBlocking(Dispatchers.IO) {
            listOf(MAIN, LITE).associateWith { m -> UsageLimitFallback.of(http, config, key, chatboxKey, m, config.watch.thinking[m]) }
        }
        val capped = texts.mapValues { CappedText(it.value, budget) }
        val arms = listOf(MAIN, LITE).map { EvalArm(it) }
        val outputs = runBlocking(Dispatchers.IO) {
            PromptEval({ arm -> capped.getValue(arm.model) }, PromptsV2(lintConfig.maxSyllablesPerSecond)).run(set, arms, RUNS)
        }
        http.close()
        val notes = listOf(
            "Models that answered: ${budget.models.joinToString().ifEmpty { "none" }}; ${budget.requests} requests; ${budget.refused} not sent because of the token cap.",
            "Gemini tokens (upper estimate where the answer gave no usage): ${budget.spent} of the $cap cap; ${budget.cached} of them read from the implicit cache (C-4). " +
                "By model: " + budget.byModel.entries.joinToString { "${it.key} ${it.value}" } + ".",
            "Thinking asked: " + listOf(MAIN, LITE).joinToString { "$it ${config.watch.thinking[it] ?: "none"}" } + ".",
            "Chatbox fallback: " + if (chatboxKey.isNullOrBlank()) "no CHATBOX_API_KEY." else texts.entries.joinToString { "${it.key} ${if (it.value.switched) "switched to Chatbox" else "not needed"}" } + ".",
            "Lint: `config/lint.json`; Recap counts L9 (reported speech); Subtitles count only the on-screen rules (L2, L3, L8, L10), as the app shows them.",
            "Names and numbers: a Recap script must keep each name and number of its scenes somewhere; a translated line those of its own line.",
        )
        val score = PromptEvalScore(BurmeseLint(lintConfig), lintConfig.maxSyllablesPerSecond)
        File(out, "model-prompt-eval.md").writeText(PromptEvalReport.markdown(set, outputs, score, MAIN, LITE, LocalDate.now().toString(), notes))
        File(out, "outputs.json").writeText(PromptEvalReport.outputsJson(outputs))
        println(File(out, "model-prompt-eval.md").readText())
        assertTrue(outputs.any { it.texts.isNotEmpty() }, "nothing was written: " + notes.joinToString(" ") + " " + outputs.mapNotNull { it.error }.distinct())
    }

    companion object {
        /** Today's first text model and the cheaper one the model eval weighs. */
        const val MAIN = "gemini-3.5-flash"
        const val LITE = "gemini-3.5-flash-lite"
        const val RUNS = 3
    }
}
