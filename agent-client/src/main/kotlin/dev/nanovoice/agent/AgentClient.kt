package dev.nanovoice.agent

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

/**
 * [Blocked]: a plain ws:// server while no VPN is up; nothing is sent until one is. [Unauthorized]: the server answered
 * but refused the token (changed on the panel, or the phone paired again elsewhere): pairing again is the fix, not the
 * network. The client still tries now and then, in case the old token comes back.
 */
enum class ConnectionState { Disconnected, Connecting, Connected, Blocked, Unauthorized }

/** What the person reads when the server refused the token. */
const val TOKEN_REFUSED = "Il server ha rifiutato il collegamento: riabbina il telefono con il QR del pannello (Impostazioni > Server)."


/** What the agent says in reply to one user message. A flow ends after [Done] or [Error]. */
sealed interface AgentEvent {
    data class Delta(val text: String) : AgentEvent
    /** The agent is still working (a web search, say): more text will follow in this reply. */
    data object Working : AgentEvent
    data object Done : AgentEvent
    /** The server started the conversation over before this request (after a long pause): earlier messages are gone. */
    data object ContextRestarted : AgentEvent
    /** A file the agent sent with the reply (`send_file`). */
    data class File(val file: AgentFile) : AgentEvent
    data class Error(val message: String) : AgentEvent
}

data class ActionOutcome(val ok: Boolean, val detail: String)

/** A photo sent with a message: [mime] is image/jpeg, image/png or image/webp; the server takes up to 1.5 MB. */
class AgentImage(val mime: String, val bytes: ByteArray)

/** A file of the agent that is not a picture (a PDF, a table): its type as the server guessed it from the name. */
class AgentDocument(val mime: String, val bytes: ByteArray)

/**
 * A file the agent sent: [image] when it is a picture the chat can show (a chart, a photo), [document] when it is
 * another file the chat keeps to open with another app or save; otherwise only its [name] came, because it was
 * [tooBig] or the server sent no data.
 */
class AgentFile(val name: String, val image: AgentImage?, val tooBig: Boolean = false, val document: AgentDocument? = null)

/**
 * The request of the user an action belongs to: [replyTo] is its message id, [image] the photo sent with it, if any.
 * Actions only ever run for a request still open, so a photo tool gets the photo the user asked about, or none.
 * [isOpen] tells whether it still is: an action that waited (for the person to allow it) checks again before running.
 */
data class ActionRequest(val replyTo: String, val image: AgentImage? = null, val isOpen: () -> Boolean = { true })

/**
 * Executes an `action` requested by the agent. Only called for names the client declared as capabilities, and only for
 * a request of the user that is still open (see [ActionRequest]).
 */
fun interface ActionHandler {
    suspend fun handle(name: String, args: JsonObject, request: ActionRequest): ActionOutcome
}

interface AgentClient {
    val state: StateFlow<ConnectionState>

    /** Text the agent sends on its own (`notify`) or after a reply already ended. */
    val notifications: SharedFlow<String>

    /**
     * The pause is over (`conversation_idle`): the next request starts a new conversation, so the chat can show it now.
     * True until the next request or new conversation.
     */
    val conversationIdle: StateFlow<Boolean> get() = NEVER_IDLE

    /** Files the agent sends on its own, or after the reply they belong to ended. */
    val files: SharedFlow<AgentFile> get() = NO_FILES

    /**
     * The UnifiedPush endpoint the server may wake this phone with while it is not connected; null removes it.
     * Sent right after `hello` on every connection, and immediately if already connected.
     */
    fun setPushEndpoint(url: String?)

    /** Connects and keeps reconnecting with backoff until [stop]. */
    fun start()
    fun stop()

    /** Sends [text], with [image] if given; emits [AgentEvent.Error] right away when not connected. */
    fun ask(text: String, image: AgentImage? = null): Flow<AgentEvent>

    /** Asks the server to start a new conversation (the agent forgets this chat; its memory stays). False if it could not. */
    suspend fun newConversation(): Boolean = false

    /** The person is about to ask: the server may start the agent ahead of the request. Nothing when not connected. */
    fun warmUp() {}

    /** Not connected: try again now instead of after the backoff (the network changed, or the person asked). */
    fun retryNow() {}
}

private val NEVER_IDLE: StateFlow<Boolean> = MutableStateFlow(false)
private val NO_FILES: SharedFlow<AgentFile> = MutableSharedFlow()
