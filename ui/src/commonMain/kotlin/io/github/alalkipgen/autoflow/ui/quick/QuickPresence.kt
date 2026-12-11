package io.github.alalkipgen.autoflow.ui.quick

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/**
 * Whether the app is on screen, for Quick Subtitles and Quick Dub. Android 12+ will not start a step's foreground work
 * (an AI job or a render) while the app is in the background, so a run holds the app in the foreground for all its steps
 * ([hold]: one foreground job with the run's progress, started while the app is on screen); a run that could not hold it
 * waits before its next step instead, and says so in a notification. The computer has none: its runs always go on.
 */
interface QuickPresence {
    /** True when the app is not on screen, so a new step's work cannot start now. */
    fun inBackground(): Boolean

    /** The Quick run of project [dir] waits before a step ([title], [text] in the app's language); a tap opens [dir]. */
    fun notifyPaused(dir: String, title: String, text: String)

    /** The run of [dir] goes on again (Continue): its waiting notification goes. */
    fun clearPaused(dir: String) {}

    /**
     * The run of [dir] goes on by itself: hold the app in the foreground for its steps, showing [title] and [text] (the
     * step it is on) as its progress; called again for each step, which only changes the text. True = held, so the
     * step's work may start with the app in the background; false = not held (the computer, or Android refused it).
     */
    fun hold(dir: String, title: String, text: String): Boolean = false

    /** The run of [dir] waits on the user, stops or ends: the hold, if any, ends. */
    fun release(dir: String) {}
}

/** A project to open from outside the app (the Quick run's notification); the shell opens it and takes it. */
class ProjectOpenRequests {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun request(dir: String) {
        _pending.value = dir
    }

    /** The waiting request, once: read and cleared in one step, so a request made meanwhile is never lost. */
    fun take(): String? = _pending.getAndUpdate { null }
}
