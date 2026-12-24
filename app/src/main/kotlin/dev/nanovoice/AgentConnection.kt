package dev.nanovoice

import dev.nanovoice.agent.AgentClient
import dev.nanovoice.agent.AgentConfig
import dev.nanovoice.agent.AgentEvent
import dev.nanovoice.agent.AgentFile
import dev.nanovoice.agent.AgentImage
import dev.nanovoice.agent.ConnectionState
import dev.nanovoice.agent.ServerReach
import dev.nanovoice.agent.ServerUrl
import dev.nanovoice.agent.ServerUrlCheck
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** [Unauthorized]: the server answered but refused the token; pairing again fixes it. */
enum class AgentStatus { NotConfigured, Disconnected, Connecting, Connected, NeedsVpn, Unauthorized }

/** What the phone is connected through. */
data class NetworkNow(val vpn: Boolean, val wifi: Boolean)

/**
 * A server that does not answer is most likely waiting for the VPN when it is off and the server is only reachable
 * through it (Tailscale), or is at home and the phone is not on a Wi-Fi (out, on mobile data).
 */
internal fun waitsForVpn(reach: ServerReach, network: NetworkNow): Boolean = !network.vpn && when (reach) {
    ServerReach.VpnOnly -> true
    ServerReach.HomeNetwork -> !network.wifi
    ServerReach.Anywhere -> false
}

private const val WARM_EVERY_MS = 30_000L

/** What the chat needs from the agent: a streaming reply, or null when no server is configured. */
fun interface AgentGateway {
    fun ask(text: String, image: AgentImage?): Flow<AgentEvent>?
}

/** Keeps one [AgentClient] alive for the current server settings, replacing it when they change. */
class AgentConnection(
    scope: CoroutineScope,
    settings: Flow<AppSettings>,
    /** What to declare to the server for the current settings; a change reconnects with the new list. */
    private val capabilities: (AppSettings) -> Set<String>,
    private val clientFactory: (AgentConfig) -> AgentClient,
    /** A plain ws:// server may be reached now (a VPN is up). */
    private val cleartextAllowed: () -> Boolean = { true },
    /** The phone's network now: whether a server that does not answer is most likely waiting for the VPN. */
    private val network: () -> NetworkNow = { NetworkNow(vpn = true, wifi = true) },
) : AgentGateway {
    private val _status = MutableStateFlow(AgentStatus.NotConfigured)
    val status: StateFlow<AgentStatus> = _status

    // Kept until read, not dropped: woken by a push, the app may connect (and the server hand over what it kept for it)
    // before the one reader, the container's sorting into late answers and alerts, has started.
    private val _notifications = Channel<String>(capacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** What the agent says on its own, for the one place that sorts it (late answer or alert). */
    val notifications: Flow<String> = _notifications.receiveAsFlow()

    // Kept until read, as the notifications: each file is taken once, by the container's file inbox (or, in tests, a chat).
    private val _files = Channel<AgentFile>(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Files the agent sends on its own (a chart with a scheduled recap), for [FileInbox] to keep for the chat. */
    val files: Flow<AgentFile> = _files.receiveAsFlow()

    private val _conversationIdle = MutableStateFlow(false)

    /** The server's pause is over: the next request starts a new conversation ([AgentClient.conversationIdle]). */
    val conversationIdle: StateFlow<Boolean> = _conversationIdle

    @Volatile private var client: AgentClient? = null

    init {
        scope.launch {
            settings.map { Triple(it.serverUrl.trim(), it.token, capabilities(it)) }.distinctUntilChanged().collectLatest { (url, token, caps) ->
                _conversationIdle.value = false // another server, or none: its pause is not this one's
                if (url.isEmpty() || !ServerUrl.tokenIsValid(token) || ServerUrl.check(url) !is ServerUrlCheck.Valid) {
                    _status.value = AgentStatus.NotConfigured
                    return@collectLatest
                }
                val c = clientFactory(AgentConfig(url, token, caps, cleartextAllowed = cleartextAllowed))
                client = c
                try {
                    coroutineScope {
                        // Listening before the client starts: what it receives right after connecting is not missed.
                        launch(start = CoroutineStart.UNDISPATCHED) { c.notifications.collect { _notifications.send(it) } }
                        launch(start = CoroutineStart.UNDISPATCHED) { c.conversationIdle.collect { _conversationIdle.value = it } }
                        launch(start = CoroutineStart.UNDISPATCHED) { c.files.collect { _files.send(it) } }
                        c.start()
                        launch {
                            settings.map { it.pushEndpoint.ifEmpty { null } }.distinctUntilChanged().collect { c.setPushEndpoint(it) }
                        }
                        _status.value = AgentStatus.Connecting
                        var tried = false
                        c.state.collect { state ->
                            // The client's "disconnected" before its first attempt is no failure yet.
                            if (state != ConnectionState.Disconnected) tried = true
                            if (!tried && state == ConnectionState.Disconnected) return@collect
                            // Once an attempt failed, the next ones (every few seconds, each up to 10 s) do not show
                            // "connecting" again: the screen keeps saying what is wrong until it connects.
                            val next = state.toStatus(url)
                            val failed = _status.value in FAILED
                            _status.value = if (next == AgentStatus.Connecting && failed) _status.value else next
                        }
                    }
                } finally {
                    c.stop()
                    if (client === c) client = null
                }
            }
        }
    }

    override fun ask(text: String, image: AgentImage?): Flow<AgentEvent>? = client?.ask(text, image)

    private var lastWarm = 0L

    /**
     * The person tapped the orb, opened the assistant or the keyboard: the agent's container starts while they speak or
     * type, instead of after. At most once in [WARM_EVERY_MS]; the server ignores repeats too.
     */
    fun warmUp(now: Long = System.currentTimeMillis()) {
        if (now - lastWarm < WARM_EVERY_MS) return
        lastWarm = now
        client?.warmUp()
    }

    /** Starts a new conversation on the server; false when not connected or the server refused. */
    suspend fun newConversation(): Boolean = client?.newConversation() ?: false

    /** Not connected: try again now (the network changed, or the person asked). */
    fun retryNow() {
        client?.retryNow()
    }

    private fun ConnectionState.toStatus(url: String) = when (this) {
        ConnectionState.Disconnected -> if (waitsForVpn(ServerUrl.reach(url), network())) AgentStatus.NeedsVpn else AgentStatus.Disconnected
        ConnectionState.Connecting -> AgentStatus.Connecting
        ConnectionState.Connected -> AgentStatus.Connected
        ConnectionState.Blocked -> AgentStatus.NeedsVpn
        ConnectionState.Unauthorized -> AgentStatus.Unauthorized
    }

    private companion object {
        val FAILED = setOf(AgentStatus.Disconnected, AgentStatus.NeedsVpn, AgentStatus.Unauthorized)
    }
}
