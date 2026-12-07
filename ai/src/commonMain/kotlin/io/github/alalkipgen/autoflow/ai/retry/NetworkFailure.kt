package io.github.alalkipgen.autoflow.ai.retry

/**
 * Sorts a request that threw before any answer came. Not connected: the request never left the device (no name lookup,
 * no route, the connection refused or not made in time), so asking again costs nothing and [ModelChain] asks the same
 * model with the same key once or twice more. Anything else (a connection reset or closed half way, a broken stream)
 * may already have reached the service and been billed: the call stops at once, and the job pauses until the user
 * resumes it.
 */
object NetworkFailure {
    /** [Attempt.Fatal] code of a request that never left the device; [ModelChain] answers it as `network`. */
    const val NOT_CONNECTED = "not_connected"

    /** The code a call ends with when the network failed: the job pauses ([isBusy]). */
    const val NETWORK = "network"

    /** What [e] (or one of its causes) is when the connection was never made. */
    private val NOT_SENT = setOf(
        "UnknownHostException", "UnresolvedAddressException", "ConnectException", "NoRouteToHostException",
        "PortUnreachableException", "ConnectTimeoutException",
    )

    fun notConnected(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(8).any { it::class.simpleName in NOT_SENT }

    /** The attempt for a request to [service] that threw [e]. */
    fun attempt(service: String, e: Throwable): Attempt.Fatal =
        Attempt.Fatal(if (notConnected(e)) NOT_CONNECTED else NETWORK, "Cannot reach $service: ${e.message ?: e::class.simpleName}")
}
