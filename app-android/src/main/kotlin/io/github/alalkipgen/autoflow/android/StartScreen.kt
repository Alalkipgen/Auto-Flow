package io.github.alalkipgen.autoflow.android

/**
 * What MainActivity shows at launch. The crash report needs none of the app's wiring, so it is chosen first:
 * a launch whose wiring failed shows the report (or, if none could be saved, why the app cannot start) instead
 * of crashing again before anything is on screen.
 */
internal sealed interface StartScreen {
    data object App : StartScreen

    /** [report] is null only when the wiring failed and no report was saved; [canDismiss] = the app can open after it. */
    data class Crash(val report: String?, val canDismiss: Boolean) : StartScreen

    companion object {
        fun of(pending: String?, wired: Boolean): StartScreen = when {
            pending != null -> Crash(pending, canDismiss = wired)
            wired -> App
            else -> Crash(null, canDismiss = false)
        }
    }
}
