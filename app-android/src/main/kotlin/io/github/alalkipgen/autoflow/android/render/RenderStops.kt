package io.github.alalkipgen.autoflow.android.render

import androidx.work.WorkInfo
import kotlinx.coroutines.delay

/**
 * Why a render stopped without finishing, in the words its job shows. WorkManager reruns a stopped worker, so the
 * worker records the reason ([RenderJobs.stopped]) and the rerun ends at once with it instead of rendering again.
 */
object RenderStops {
    /** The process died mid-render (swiped away, killed, a crash): nothing could record a reason. */
    const val CLOSED = "The render stopped: the app was closed while it ran. Start it again."

    /**
     * Whether a stop with [code] pauses the render instead of ending it: Android 15's 6 hours a day of background
     * rendering are used up, and opening the app gives new time, so the render waits for that ([RenderExecution]).
     */
    fun pauses(code: Int?): Boolean = code == WorkInfo.STOP_REASON_FOREGROUND_SERVICE_TIMEOUT

    /** [code] = `ListenableWorker.getStopReason()` (Android 12+), null below Android 12. */
    fun reason(code: Int?): String = when (code) {
        WorkInfo.STOP_REASON_FOREGROUND_SERVICE_TIMEOUT ->
            "The render stopped: Android lets an app render in the background for 6 hours in 24, and that time is used up. Start it again with the app open, or later."
        WorkInfo.STOP_REASON_QUOTA, WorkInfo.STOP_REASON_BACKGROUND_RESTRICTION, WorkInfo.STOP_REASON_APP_STANDBY ->
            "The render stopped: battery saver or the phone's app sleep stopped Auto-Flow in the background. Let Auto-Flow run in the background (the app's Battery setting) and start it again."
        WorkInfo.STOP_REASON_USER ->
            "The render stopped: Auto-Flow was stopped from the phone's settings or task manager. Start it again."
        WorkInfo.STOP_REASON_DEVICE_STATE, WorkInfo.STOP_REASON_SYSTEM_PROCESSING ->
            "The render stopped: the phone stopped background work (low memory or storage). Start it again."
        null, WorkInfo.STOP_REASON_UNKNOWN, WorkInfo.STOP_REASON_NOT_STOPPED ->
            "The render stopped: Android stopped it in the background. Start it again."
        else -> "The render stopped: Android stopped it in the background (stop reason $code). Start it again."
    }
}

/**
 * Whether the render's foreground service is running, checked [first] ms after the start and then up to [retries]
 * more times [every] ms apart: some phones list the service late, and a render must not run unguarded.
 * Returns whether it runs and how many checks it took.
 */
object ForegroundCheck {
    const val FIRST_MS = 1_500L
    const val EVERY_MS = 1_000L
    const val RETRIES = 3

    data class Result(val running: Boolean, val checks: Int) {
        val note: String get() = if (!running) "NO (after $checks checks)" else if (checks > 1) "yes (at check $checks)" else "yes"
    }

    suspend fun run(
        running: () -> Boolean,
        first: Long = FIRST_MS,
        every: Long = EVERY_MS,
        retries: Int = RETRIES,
        wait: suspend (Long) -> Unit = { delay(it) },
    ): Result {
        wait(first)
        var checks = 1
        while (!running()) {
            if (checks > retries) return Result(false, checks)
            wait(every)
            checks++
        }
        return Result(true, checks)
    }
}
