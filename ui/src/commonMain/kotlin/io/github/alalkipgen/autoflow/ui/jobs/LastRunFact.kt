package io.github.alalkipgen.autoflow.ui.jobs

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiTokens
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.quality.grouped

/**
 * C-4 (D-197): on a cost card, what the last finished run of [kind] really used and how much of it Gemini read from
 * its implicit cache (billed lower). Nothing before such a run. 12 sp muted, like the "Today" line.
 */
@Composable
internal fun LastRunFact(jobs: List<AiJob>, kind: AiJobKind, tag: String) {
    val t = AiTokens.last(jobs, kind) ?: return
    AfText(My.breakSyllables(tr(UiText.COST_LAST_RUN, "tokens" to grouped(t.total), "n" to t.requests, "cached" to grouped(t.cached))),
        Modifier.testTag(tag), muted = true, size = 12.sp)
}
