package io.github.alalkipgen.autoflow.core.ondevice

import kotlin.coroutines.cancellation.CancellationException

/**
 * An on-device model that could not load or run (a broken file, too little memory, an engine error): the step stops
 * with [PREFIX] and the detail, which the app says in plain words with an online engine offered on its card. Nothing
 * switches to a paid engine by itself.
 */
object OnDeviceFailure {
    const val PREFIX = "The on-device model could not run: "

    /** [e] as the step's error text: [PREFIX], then its message (or its kind). */
    fun text(e: Throwable): String = PREFIX + (e.message?.trim()?.takeIf { it.isNotEmpty() } ?: e::class.simpleName ?: "error")

    /** [block] (loading or running a model); any failure but a cancel becomes an error that says [text]. */
    inline fun <T> guard(block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        throw IllegalStateException(text(e), e)
    }
}
