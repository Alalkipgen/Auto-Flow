package io.github.alalkipgen.autoflow.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The scopes one UI test makes: [main] for its models (on `Dispatchers.Main`, which the test sets) and [jobs] for its
 * job runners. Call [close] before `Dispatchers.resetMain()`: it cancels the models' scopes first, so a job that ends
 * late finds no collector waiting on `Dispatchers.Main`, then waits for the runners' coroutines to end. A runner left
 * going would otherwise fail whichever test runs next.
 */
class TestScopes {
    private val mains = mutableListOf<CoroutineScope>()
    private val runners = mutableListOf<CoroutineScope>()

    fun main(): CoroutineScope = MainScope().also { synchronized(this) { mains += it } }

    fun jobs(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { synchronized(this) { runners += it } }

    fun close() {
        val (m, r) = synchronized(this) { mains.toList() to runners.toList() }
        m.forEach { it.cancel() }
        runBlocking { withTimeoutOrNull(10_000) { r.forEach { it.coroutineContext.job.cancelAndJoin() } } }
    }
}
