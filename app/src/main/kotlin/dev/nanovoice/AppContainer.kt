package dev.nanovoice

import android.content.Context
import dev.nanovoice.actions.AndroidActionExecutor
import dev.nanovoice.actions.AndroidCalendarEditor
import dev.nanovoice.actions.it.ItalianPhrases
import dev.nanovoice.agent.OkHttpAgentClient
import dev.nanovoice.push.PushController
import dev.nanovoice.router.LocalRouter
import dev.nanovoice.voice.SpeechToText
import dev.nanovoice.voice.SpokenOutput
import dev.nanovoice.voice.SherpaSpokenOutput
import dev.nanovoice.voice.VoiceLibrary
import dev.nanovoice.voice.VoskModels
import dev.nanovoice.voice.ModelState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import dev.nanovoice.wake.WakeWordService
import dev.nanovoice.voice.FilesInstaller
import dev.nanovoice.voice.ModelManager
import dev.nanovoice.voice.ParakeetModels
import dev.nanovoice.voice.ParakeetTranscriber
import dev.nanovoice.voice.VoskSpeechToText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** Manual dependency injection. Italian is the only supported locale for now. */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    /** The application's context, for what runs after construction (model downloads). */
    private val app: Context = context.applicationContext

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /**
     * One HTTP client for the app: its connections and threads are shared; each use derives its own settings from it
     * (newBuilder), the agent's WebSocket, the pairing, the link previews.
     */
    private val http = okhttp3.OkHttpClient()

    private val locale = Locale.ITALIAN
    val phrases = ItalianPhrases
    private val executor = AndroidActionExecutor(
        context, phrases,
        music = { settingsStore.settings.value.musicAccount() },
        gate = object : dev.nanovoice.actions.LaunchGate {
            override fun blocked(): Boolean {
                // No such rule before Android 10.
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return false
                return dev.nanovoice.actions.LaunchGate.blocked(android.os.Build.VERSION.SDK_INT, notifier.appInForeground(), assistantRole())
            }

            @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.Q)
            private fun assistantRole() = context.getSystemService(android.app.role.RoleManager::class.java)
                ?.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT) == true

            override fun offer(what: String, intent: android.content.Intent) = notifier.showActionToFinish(what, intent)
        },
    )

    val settingsStore: SettingsStore = SecureSettingsStore(context)

    private val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)

    /** A VPN carries the traffic (Tailscale): a plain ws:// server is then reached through an encrypted tunnel. */
    private fun vpnActive(): Boolean = networkNow().vpn

    private fun networkNow(): NetworkNow {
        val caps = connectivity?.let { cm -> cm.getNetworkCapabilities(cm.activeNetwork) }
        return NetworkNow(
            vpn = caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true,
            wifi = caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true,
        )
    }

    private val keyguard = context.getSystemService(android.app.KeyguardManager::class.java)

    /** The agent's photo tools, on the photo of the request they answer. */
    val photoActions = PhotoActions(context.applicationContext) { settingsStore.settings.value.plantNetKey }

    /** Approvals requested by the agent, and approvals bound to a change of a calendar event. */
    val consent = ActionConsent()

    private val calendarActions = CalendarActions(
        AndroidCalendarEditor(context), consent::ask,
        enabled = { settingsStore.settings.value.let { it.readCalendar && it.editCalendar } },
        locked = { keyguard?.isKeyguardLocked == true },
    )

    val connection = AgentConnection(
        scope = scope,
        settings = settingsStore.settings,
        capabilities = PhoneActionHandler::capabilities,
        cleartextAllowed = ::vpnActive,
        network = ::networkNow,
        clientFactory = { config ->
            OkHttpAgentClient(
                config,
                scope,
                PhoneActionHandler(
                    executor,
                    { PhoneActionHandler.capabilities(settingsStore.settings.value) },
                    photoActions::handle,
                    locked = { keyguard?.isKeyguardLocked == true },
                    consent = consent::ask,
                    choose = consent::choose,
                    calendar = calendarActions,
                ),
                log = { android.util.Log.i("AgentActions", it) },
                httpClient = http,
            )
        },
    )

    init {
        // The VPN turned on, back on the home Wi-Fi: connect now, not after up to 30 s of backoff.
        var last: NetworkNow? = null
        connectivity?.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) = changed()
            override fun onLost(network: android.net.Network) = changed()
            override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) = changed()

            private fun changed() {
                val now = networkNow()
                if (now == last) return // the signal strength changes all the time: only a change of network counts
                last = now
                connection.retryNow()
            }
        })
    }

    val voices = VoiceLibrary(File(context.filesDir, "tts")).also { it.removeUnknownVoices() }

    /** The conversation on screen, kept across restarts of the app (private files, no backup). */
    val receivedFiles = ReceivedFiles(ReceivedFiles.folderIn(context.filesDir))
    val chatStore = ChatStore(File(context.filesDir, "chat/conversation.json"), receivedFiles)
    val inbox = Inbox(File(context.filesDir, "chat/alerts.json"), scope)

    /** Files the agent sends on its own, kept until the app's chat shows them (never in a backup, as the chat). */
    val fileInbox = FileInbox(File(context.filesDir, "chat/files"))
    private val sherpa = SherpaSpokenOutput(context, voices, settingsStore.settings.map { it.voiceId }, scope, phrases.fixedPhrases)
    val spokenOutput: SpokenOutput = sherpa
    val voskModels = ModelManager(File(context.filesDir, "vosk"), VoskModels.ITALIAN_SMALL)

    /** Optional second pass on each utterance: Parakeet, downloaded on request (670 MB). */
    val parakeetModels = FilesInstaller(File(context.filesDir, "parakeet"), ParakeetModels.V3_INT8)
    private val parakeet = ParakeetTranscriber(parakeetModels)

    /** Speech recognition is always Vosk: the system recognizer is often English-only on GrapheneOS. */
    val vosk = VoskSpeechToText(context, voskModels, parakeet) { settingsStore.settings.value.accurateStt }
    val stt: SpeechToText = vosk

    val linkPreviews = LinkPreviews(dev.nanovoice.linkpreview.LinkPreviewFetcher(http))

    val notifier = Notifier(context)

    /** The app's own updates from its GitHub releases ("Aggiornamenti"). */
    val updates = AppUpdates(context.applicationContext, scope).also { it.checkIfDue() }
    private val power = context.getSystemService(android.os.PowerManager::class.java)
    private val pushWake = dev.nanovoice.push.WakeUp(scope, connection.status, connection::retryNow, hold = { maxMs ->
        val lock = power?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "NanoVoice:push-wake")
        lock?.setReferenceCounted(false)
        lock?.acquire(maxMs)
        val release: () -> Unit = { if (lock?.isHeld == true) lock.release() }
        release
    })
    val push = PushController(context, settingsStore, pushWake::onWake)

    init {
        // The wake word listener follows its setting. Started here it may be refused (the process was started in the
        // background); MainActivity tries again when the app is opened.
        val appContext = context.applicationContext
        scope.launch {
            settingsStore.settings.map { it.wakeWord }.distinctUntilChanged().collect { WakeWordService.apply(appContext, it) }
        }
        // Things the agent says on its own: a late answer goes to the chat, the rest is kept as an alert; a system
        // notification when the app is not on screen.
        scope.launch {
            connection.notifications.collect { text ->
                val alert = inbox.receive(text)
                if (notifier.shouldNotify()) if (alert != null) notifier.showAlert(alert) else notifier.showAgentMessage(text)
            }
        }
        // Files the agent sends on its own: kept for the app's chat, even if it is closed and the process ends.
        scope.launch {
            connection.files.collect { file ->
                fileInbox.receive(file)
                if (notifier.shouldNotify()) notifier.showAgentFile(file)
            }
        }
    }

    private val _downloading = MutableStateFlow<Map<String, String>>(emptyMap())

    /** The model installs running now, by key, with the name their notification shows ([ModelDownloadService]). */
    val downloading: StateFlow<Map<String, String>> = _downloading

    /** The state of the install with [key] (see [download]). */
    fun downloadState(key: String): Flow<ModelState?> = when (key) {
        VOSK -> voskModels.state
        PARAKEET -> parakeetModels.state
        else -> voices.states.map { it[key.removePrefix(VOICE)] }
    }

    /** Runs [install] with the foreground service up, so the download is not cut short when the app leaves the screen. */
    private fun download(key: String, name: String, install: suspend () -> Unit) {
        _downloading.update { it + (key to name) }
        ModelDownloadService.start(app)
        scope.launch {
            try {
                install()
            } finally {
                _downloading.update { it - key }
            }
        }
    }

    fun installVoskModel() = download(VOSK, app.getString(R.string.download_name_vosk)) { voskModels.install() }

    fun installParakeet() = download(PARAKEET, app.getString(R.string.download_name_parakeet)) { parakeetModels.install() }

    fun deleteParakeet() = parakeetModels.delete()

    fun installVoice(id: String) {
        val name = voices.spec(id)?.displayName ?: return
        download(VOICE + id, app.getString(R.string.download_name_voice, name)) { voices.install(id) }
    }

    fun deleteVoice(id: String) = voices.delete(id)

    /** Checks a Navidrome account from the settings screen: null when it works, otherwise what went wrong. */
    suspend fun testMusic(account: dev.nanovoice.actions.music.MusicAccount): String? =
        dev.nanovoice.actions.music.NavidromeClient(account).ping().exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }

    /** Trades the pairing code of a scanned QR for the server's token (off the main thread). The code is not kept. */
    suspend fun pair(link: dev.nanovoice.agent.PairingLinkResult.Valid): dev.nanovoice.agent.PairingResult {
        // The same rule as the connection: over ws:// the answer (the token) travels in clear, so only with a VPN up.
        if (dev.nanovoice.agent.ServerUrl.isCleartext(link.server) && !vpnActive()) return dev.nanovoice.agent.PairingResult.NeedsVpn
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            dev.nanovoice.agent.PairingClient(http).exchange(link.server, link.code, android.os.Build.MODEL.orEmpty().ifBlank { "Android" })
        }
    }

    fun previewVoice(id: String) {
        val name = voices.spec(id)?.displayName ?: return
        sherpa.preview(id, "Ciao, sono $name. Posso leggerti le risposte.")
    }

    fun finishSetup() = settingsStore.save(settingsStore.settings.value.copy(setupDone = true))

    private fun router(): LocalRouter {
        return LocalRouter.forLocale(Locale.getDefault()) ?: LocalRouter.forLocale(Locale.ITALIAN)!!
    }

    fun newChatEngine() = ChatEngine(::router, executor, phrases, connection, localCommands = { settingsStore.settings.value.localCommands })

    /** What the assistant sheet said and heard, waiting for the main chat to take it when the app opens from there. */
    @Volatile private var handedOver: List<ChatMessage>? = null

    fun handOver(messages: List<ChatMessage>) {
        handedOver = messages.takeIf { it.isNotEmpty() }
    }

    fun takeHandOver(): List<ChatMessage>? = handedOver.also { handedOver = null }
}

/** Keys of the model installs in [AppContainer.downloading]: a voice's is [VOICE] followed by its id. */
private const val VOSK = "vosk"
private const val PARAKEET = "parakeet"
private const val VOICE = "voice:"
