package io.github.alalkipgen.autoflow.desktop

import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.media.render.RenderQueue
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.media.InProcessRenderQueue
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.Koin

/**
 * Closing the window ends the process, but a tool it started (ffmpeg) keeps running on Windows and Linux. So before
 * Koin stops, the running renders are cancelled (ffmpeg stopped, the unfinished file removed) and so are the AI jobs
 * (they go on from their remaining items at the next start), waiting at most [timeoutMs]. The window asks first while
 * a render runs or waits ([io.github.alalkipgen.autoflow.ui.shell.CloseGuard]). [aiJobs] false (`--render`): only the
 * renders, so no AI job runner is made just to be stopped.
 */
internal fun stopBackgroundWork(koin: Koin, timeoutMs: Long = STOP_WAIT_MS, aiJobs: Boolean = true) {
    runBlocking {
        withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                launch { (koin.getOrNull<RenderQueue>() as? InProcessRenderQueue)?.shutdown() }
                if (aiJobs) launch { (koin.getOrNull<AiJobRunner>() as? DesktopAiJobRunner)?.shutdown() }
            }
        }
    }
}

/** ffmpeg gets up to 5 s to stop after the kill (ProcessRunner), plus the part-file clean-up. */
private const val STOP_WAIT_MS = 10_000L
