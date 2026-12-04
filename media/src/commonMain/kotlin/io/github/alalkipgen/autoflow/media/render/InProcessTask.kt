package io.github.alalkipgen.autoflow.media.render

/**
 * A [MediaTaskJob] the app does in its own process instead of one ffmpeg command (Phase 15 F5 U-6a, D-217: on-device
 * voice removal), picked by [MediaTaskJob.kind] in [RenderJobRunner]. It runs on the render queue like any task — one
 * at a time, in the Android foreground worker, with Cancel and progress — writes [part] (`MediaTaskJob.partPath`) and
 * returns [RenderState.Done] or why not; the runner renames [part] to the output only on Done. Cancelling the caller
 * must stop it (the queue waits for it before the next task).
 */
fun interface InProcessTask {
    suspend fun run(task: MediaTaskJob, workDir: String, part: String, onProgress: (Double) -> Unit): RenderState
}
