package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTextProvider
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
 * Prompt eval (P11-8b, next-level §7). Real requests: skipped unless `-PliveAi=true` and `GEMINI_API_KEY` is set. The five
 * eval transcripts get Recap script, Dubbing and Subtitles translation with v1 and v2 (the app's own generator and
 * translator), each output one meaning-drift audit; the report, the blind reading sheet and its key go to
 * `ai/build/prompt-eval/`. Tokens are counted against AUTOFLOW_BENCH_MAX_TOKENS (default 250 000, spec cap 300 000).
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
        val text = CappedText(GeminiTextProvider(http, { key }, config.text.candidates), cap, RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 6))
        val outputs = runBlocking(Dispatchers.IO) { PromptEval(text, PromptsV2(lintConfig.maxSyllablesPerSecond)).run(set) }
        http.close()
        val notes = listOf(
            "Models that answered: ${text.models.joinToString().ifEmpty { "none" }}; ${text.requests} requests; ${text.refused} not sent because of the token cap.",
            "Gemini tokens (upper estimate where the answer gave no usage): ${text.spent} of the $cap cap; ${text.cached} of them read from the implicit cache (C-4).",
            "Lint: `config/lint.json`; Recap counts L9 (reported speech) for both versions; Subtitles count only the on-screen rules (L2, L3, L8, L10), as the app shows them.",
            "Names and numbers: a Recap script must keep each name and number of its scenes somewhere; a translated line those of its own line.",
        )
        val score = PromptEvalScore(BurmeseLint(lintConfig), lintConfig.maxSyllablesPerSecond)
        File(out, "prompt-v2-eval.md").writeText(PromptEvalReport.markdown(set, outputs, score, LocalDate.now().toString(), notes))
        val pairs = PromptEvalReport.pairs(set, outputs)
        File(out, "prompt-v2-reading.md").writeText(PromptEvalReport.sheet(pairs))
        File(out, "prompt-v2-reading-key.md").writeText(PromptEvalReport.key(pairs))
        File(out, "outputs.json").writeText(PromptEvalReport.outputsJson(outputs))
        println(File(out, "prompt-v2-eval.md").readText())
        assertTrue(outputs.any { it.texts.isNotEmpty() }, "nothing was written: " + notes.joinToString(" ") + " " + outputs.mapNotNull { it.error }.distinct())
    }
}
