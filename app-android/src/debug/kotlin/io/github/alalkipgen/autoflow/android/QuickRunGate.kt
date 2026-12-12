package io.github.alalkipgen.autoflow.android

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import io.github.alalkipgen.autoflow.android.ai.AiWorkerRegistry
import io.github.alalkipgen.autoflow.android.ai.WorkManagerAiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiItemProcessor
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobExecutor
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.platform.JvmFs
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Debug builds only: starts the Quick run's emulator gate ([QuickRunGate]) in the app's own process, as
 * `tools/android-quick-run-gate.sh` does with `am start`. Not an instrumentation: Android lets an app instrumented from
 * adb start foreground work from the background, which would pass the gate without the Quick run's foreground job.
 */
class QuickRunGateActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "Quick run gate" })
        if (running) return
        running = true
        // Created before this activity starts, so it counts it as on screen.
        val gate = QuickRunGate(application, AndroidQuickPresence(application))
        scope.launch {
            val result = runCatching { gate.exercise() }
            result.fold({ Log.i(TAG, it) }, { Log.e(TAG, "FAIL: ${it::class.simpleName}: ${it.message}", it) })
            running = false
        }
    }

    companion object {
        const val TAG = "QuickRunGate"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        @Volatile private var running = false
    }
}

/**
 * The emulator gate for Quick runs as one background job (Android 12+, API 31+): with the app in the background and the
 * screen off, a five-step run starts each step's own AI job only after the one before has finished — the case Android
 * refuses without a foreground job. Held by the run's one foreground job ([QuickRunService], through
 * [AndroidQuickPresence.hold] as the Quick run does) every step finishes; let go, the next step's job is refused and waits
 * for the app (the control: the gate really ran in the background; tried once more a minute later when Android let the
 * first start through). The steps' work is a stand-in (a short wait per item)
 * through the real WorkManager chain, AiWorker and job store. The script sends Home and the screen off after "HELD".
 */
internal class QuickRunGate(private val app: Application, private val presence: AndroidQuickPresence) {
    private val store = AiJobStore(JvmFs(), File(app.filesDir, "autoflow/ai-jobs").absolutePath)

    suspend fun exercise(): String {
        check(Build.VERSION.SDK_INT >= 31) { "the gate needs Android 12+ (API 31); this is API ${Build.VERSION.SDK_INT}" }
        await("the gate's screen", 20_000) { !presence.inBackground() }
        val dir = File(app.cacheDir, "quick-gate/Gate.autoflow").apply { mkdirs() }.path
        val processed = java.util.Collections.synchronizedList(mutableListOf<String>())
        val previous = AiWorkerRegistry.processor
        AiWorkerRegistry.processor = object : AiItemProcessor {
            override suspend fun process(job: AiJob, item: String) { delay(1_500); processed += "${job.id}/$item" }
        }
        val runner = WorkManagerAiJobRunner.of(app)
        try {
            check(presence.hold(dir, "Quick Dub is running · Gate", "Step 1 of 5")) { "the hold was refused with the app on screen" }
            await("the Quick run's foreground job", 20_000) { foreground(QuickRunService::class.java.name) }
            Log.i(QuickRunGateActivity.TAG, "HELD: the app may leave the screen")

            // The script sends Home and turns the screen off.
            await("the app in the background", 120_000) { presence.inBackground() }
            delay(5_000)

            for (k in 1..5) {
                check(presence.hold(dir, "Quick Dub is running · Gate", "Step $k of 5")) { "step $k: the hold was lost" }
                val end = run(runner, "quick-gate-$k", dir)
                check(end.state == AiJobState.DONE) { "step $k ended ${end.state}: ${end.error}" }
                Log.i(QuickRunGateActivity.TAG, "step $k of 5 done in the background")
            }
            check(processed.size == 10) { "processed ${processed.size} of 10 items: $processed" }
            check(presence.inBackground()) { "the app came back on screen during the run" }

            // Let go: the next job started in the background is refused its foreground start and waits for the app.
            presence.release(dir)
            await("no foreground job left", 60_000) { !foreground(null) }
            delay(15_000)
            var control = run(runner, "quick-gate-control", dir)
            if (!AiJobExecutor.waitsForTheApp(control)) {
                // Android may still let one start through shortly after a foreground job or the screen; a minute later it may not.
                Log.i(QuickRunGateActivity.TAG, "control: started anyway (${control.state}); once more in 60 s")
                delay(60_000)
                control = run(runner, "quick-gate-control-2", dir)
            }
            check(AiJobExecutor.waitsForTheApp(control)) { "control: without the hold a background step should wait for the app; it ended ${control.state}: ${control.error}" }
            return "PASS: Quick run gate (API ${Build.VERSION.SDK_INT}): 5 steps, each job started after the last, all done with the app in " +
                "the background and the screen off under the Quick run's foreground job; without it the next step waits for the app"
        } finally {
            presence.release(dir)
            AiWorkerRegistry.processor = previous
            listOf(1, 2, 3, 4, 5).map { "quick-gate-$it" }.plus(listOf("quick-gate-control", "quick-gate-control-2")).forEach { runner.cancel(it) }
        }
    }

    /** Enqueues one step's job and waits for it to end (Done, Paused, Failed); 3 minutes at most. */
    private suspend fun run(runner: WorkManagerAiJobRunner, id: String, dir: String): AiJob {
        runner.enqueue(AiJob(id = id, kind = AiJobKind.SUB_TRANSLATE, project = dir, items = listOf("a", "b"), rpm = 600))
        var job: AiJob? = null
        await("job $id to end", 180_000) {
            job = (store.read(id) as? AiJobStore.Read.Ok)?.job
            job?.state.let { it != null && it != AiJobState.QUEUED && it != AiJobState.RUNNING }
        }
        return job!!
    }

    /** Whether [service] (or, null, any of the app's services) is running in the foreground. */
    @Suppress("DEPRECATION")
    private fun foreground(service: String?): Boolean = app.getSystemService(ActivityManager::class.java).getRunningServices(100)
        .any { it.foreground && it.service.packageName == app.packageName && (service == null || it.service.className == service) }

    private suspend fun await(what: String, ms: Long, ok: () -> Boolean) {
        val until = System.currentTimeMillis() + ms
        while (!ok()) {
            check(System.currentTimeMillis() < until) { "timed out waiting for $what" }
            delay(250)
        }
    }
}
