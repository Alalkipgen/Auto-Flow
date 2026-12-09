package io.github.alalkipgen.autoflow.android.ai

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Calls [opened] each time the app comes to the foreground (its first activity starts): AI jobs paused because Android
 * would not let them run in the background continue then ([WorkManagerAiJobRunner.continueWaiting]). Paused renders
 * need nothing here: their worker asks for the foreground again by itself ([io.github.alalkipgen.autoflow.android.render.RenderExecution]).
 */
class ContinueOnOpen(private val opened: () -> Unit) : Application.ActivityLifecycleCallbacks {
    private var started = 0

    override fun onActivityStarted(activity: Activity) {
        if (started++ == 0) runCatching(opened)
    }

    override fun onActivityStopped(activity: Activity) { if (started > 0) started-- }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
