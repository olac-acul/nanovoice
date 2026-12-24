package dev.nanovoice.push

import dev.nanovoice.AgentStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What a wake-up push does: connect now, and keep the processor on until the connection is up and what the server
 * queued has arrived (it sends it right after the connection opens), for at most [maxMs]. Without it the reconnection
 * loop can be in the middle of a 30 s wait when the push comes, and Android freezes the process again before it ends:
 * the alert would show only when the person opens the app.
 *
 * [hold] keeps the processor on for at most the time given (a partial wake lock) and returns what lets it go.
 */
class WakeUp(
    private val scope: CoroutineScope,
    private val status: StateFlow<AgentStatus>,
    private val retry: () -> Unit,
    private val hold: (maxMs: Long) -> () -> Unit,
    private val maxMs: Long = 25_000,
    private val settleMs: Long = 3_000,
) {
    private var running: Job? = null

    @Synchronized
    fun onWake() {
        if (status.value == AgentStatus.NotConfigured) return // no server: nothing to connect to
        if (running?.isActive == true) return // already awake for an earlier push
        val release = hold(maxMs)
        running = scope.launch {
            try {
                retry()
                val connected = withTimeoutOrNull(maxMs - settleMs) { status.first { it == AgentStatus.Connected } }
                if (connected != null) delay(settleMs) // the queued alerts arrive just after the connection opens
            } finally {
                release()
            }
        }
    }
}
