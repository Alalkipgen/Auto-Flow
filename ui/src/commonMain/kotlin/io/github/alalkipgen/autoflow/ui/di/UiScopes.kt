package io.github.alalkipgen.autoflow.ui.di

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * The coroutine scopes of the app's models. Each model gets its own scope ([main] on `Dispatchers.Main`, as
 * `MainScope()` gives, or [background] on `Dispatchers.Default`), so one model's failure or `cancel()` never touches
 * another. All of them end with [close], which the app graph calls when it closes (`stopKoin()`): no model's
 * coroutine resumes after its graph is gone, e.g. on a `Dispatchers.Main` that a test is resetting.
 */
class UiScopes : AutoCloseable {
    private val parent = SupervisorJob()

    /** A model's scope on `Dispatchers.Main`. */
    fun main(): CoroutineScope = CoroutineScope(SupervisorJob(parent) + Dispatchers.Main)

    /** A model's scope for work off the main thread. */
    fun background(): CoroutineScope = CoroutineScope(SupervisorJob(parent) + Dispatchers.Default)

    /** Cancels every scope handed out; a scope asked for afterwards starts cancelled. */
    override fun close() = parent.cancel()
}
