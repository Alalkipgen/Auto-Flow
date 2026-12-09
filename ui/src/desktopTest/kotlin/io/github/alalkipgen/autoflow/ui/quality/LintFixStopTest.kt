package io.github.alalkipgen.autoflow.ui.quality

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.lint.LintFixLine
import io.github.alalkipgen.autoflow.ai.lint.LintFixer
import io.github.alalkipgen.autoflow.core.text.LintField
import io.github.alalkipgen.autoflow.core.text.LintFinding
import io.github.alalkipgen.autoflow.core.text.LintFix
import io.github.alalkipgen.autoflow.core.text.LintRule
import io.github.alalkipgen.autoflow.core.text.LintSeverity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ✨ Fix flagged lines when a run is stopped, and a finding whose span is malformed. */
class LintFixStopTest {
    private fun finding(start: Int, end: Int) =
        LintFinding("a", LintRule.entries.first(), LintField.DISPLAY, start, end, "lint_latin", LintSeverity.entries.first(), LintFix.entries.first(), suggestion = "X")

    @Test fun aFindingThatEndsBeforeItStartsChangesNothing() {
        assertNull(lintFixIn("edited abc", "checked abc", finding(5, 2)))
        assertNull(lintFixIn("edited abc", "checked abc", finding(40, 50)), "past the end flags nothing")
        assertEquals("edited X", lintFixIn("edited abc", "checked abc", finding(8, 11)), "a sound span still applies")
    }

    @Test fun aStoppedRunCanBeAskedAgain() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val hangs = object : TextProvider {
            override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
                entered.complete(Unit); kotlinx.coroutines.awaitCancellation()
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val fixes = LintFixes(LintFixer(hangs), scope)
        val ask = LintFixAsk(LintFixLine("a", "東京", listOf("han")), 1)
        val job = assertNotNull(fixes.start("k", listOf(ask)))
        withTimeout(5_000) { entered.await() }
        assertTrue(fixes.run.value?.busy == true)
        job.cancelAndJoin()
        assertNull(fixes.run.value, "a stopped run is not left busy")
        assertNotNull(fixes.start("k", listOf(ask)), "Fix can be asked again")
        scope.cancel()
    }
}
