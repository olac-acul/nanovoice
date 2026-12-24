package dev.nanovoice

import androidx.compose.ui.graphics.ImageBitmap
import dev.nanovoice.agent.AgentFile
import dev.nanovoice.agent.AgentImage
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.nanovoice.actions.SpokenPhrases
import dev.nanovoice.actions.photo.ProductKind
import dev.nanovoice.voice.SpeechToText
import dev.nanovoice.voice.SpokenOutput
import dev.nanovoice.voice.TtsStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers

/**
 * [photo] is what was sent, for a reverse image search from the bubble; [image] its preview. [time] is when it was
 * written (epoch ms); [quote] the start of the message this one answers ("Rispondi"), shown above it.
 */
data class ChatMessage(
    val id: Long,
    val text: String,
    val fromUser: Boolean,
    val image: ImageBitmap? = null,
    val photo: AgentImage? = null,
    val time: Long = System.currentTimeMillis(),
    val quote: String? = null,
    /** The barcode line that went to the agent with this message ("[codice a barre: …]"): sent again by "Riprova". */
    val barcode: String? = null,
    /** A reply that is no answer (an error, an interrupted request): the request is worth sending again. */
    val failed: Boolean = false,
    /** Not a message but a line of the app's own, between messages ("Conversazione ricominciata"). */
    val notice: Boolean = false,
    /** From before the server started the conversation over: kept to read again, folded, unknown to the agent. */
    val earlier: Boolean = false,
    /** Not a message but the line "Nuovo avviso" for this [Alert] ([text] is its title); a tap opens it. */
    val alertId: Long? = null,
    /** A file of the agent that is not a picture, kept to open with another app or save. */
    val file: ReceivedFile? = null,
)

/** Something the person should know about the draft, shown above the field until sent or dismissed. */
sealed interface DraftNote {
    /**
     * The draft was replaced (a message to fix, an example to try): what was there, to put back whole, with the request
     * "Correggi" had open then (none for an ordinary draft, which goes back to being sent as a new request).
     */
    data class Replaced(
        val text: String,
        val photo: PreparedPhoto? = null,
        val barcode: ScannedProduct? = null,
        val correcting: ChatMessage? = null,
    ) : DraftNote

    /** Shared text longer than a message takes: only its first [chars] characters came in. */
    data class Cut(val chars: Int) : DraftNote

    /** The message to fix had a photo the app no longer keeps (only its thumbnail): it has to be attached again. */
    data object PhotoGone : DraftNote
}

class ChatViewModel(
    private val engine: ChatEngine,
    private val connection: AgentConnection,
    private val spokenOutput: SpokenOutput,
    private val phrases: SpokenPhrases,
    private val settings: StateFlow<AppSettings>,
    stt: SpeechToText,
    val linkPreviews: LinkPreviews,
    private val consent: ActionConsent,
    /** Saves a change of the settings this screen makes itself (the kind of product scanned last). */
    private val saveSettings: (AppSettings) -> Unit = {},
    /** Where the conversation on screen is kept across restarts of the app; none in tests. */
    private val chatStore: ChatStore? = null,
    /** Where the agent's own messages are sorted into late answers and alerts; none in tests (they come to the chat). */
    private val inbox: Inbox? = null,
    /** Where the files the agent sends on its own wait for this chat; none in tests (they come straight to the chat). */
    private val fileInbox: FileInbox? = null,
    /**
     * The assistant sheet: a conversation of its own, kept nowhere and starting empty. What the agent sends on its own
     * (alerts, late answers, files, the end of a pause) belongs to the app's chat, not here. So nothing of the app's
     * chat can show over the lock screen, and handing the sheet over to the app adds only what was said in it.
     */
    private val sheet: Boolean = false,
    /** Time since boot, for the repeat window of the agent's replies; tests replace it (no Android clock there). */
    private val elapsedRealtime: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    /** The vibration and beeps of listening (see [ListeningCues]); none in tests. */
    cues: ListeningCues = ListeningCues.None,
    /** Where the agent's files that are not pictures are kept for the chat; none for the sheet (they go by name). */
    private val receivedFiles: ReceivedFiles? = null,
) : ViewModel() {
    /** The settings, for the screens that depend on them (link previews). */
    val appSettings: StateFlow<AppSettings> get() = settings

    // The conversation shown before the app was last ended comes back (a small file, read once here).
    private val _messages = MutableStateFlow(if (sheet) emptyList() else withoutEarlierHeadlines(chatStore?.load().orEmpty()))
    val messages: StateFlow<List<ChatMessage>> = _messages

    val status: StateFlow<AgentStatus> = connection.status

    /** How many alerts are not read yet, for the bell's badge. */
    val unreadAlerts: StateFlow<Int> = inbox?.alerts?.map { list -> list.count { !it.read } }
        ?.stateIn(viewModelScope, SharingStarted.Eagerly, 0) ?: MutableStateFlow(0)

    private val _thinking = MutableStateFlow(false)

    private val active = MutableStateFlow(0)

    /** A request is still being answered: the screen offers to interrupt it. */
    val busy: StateFlow<Boolean> = active.map { it > 0 }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** A spoken request is waiting for its reply. */
    val thinking: StateFlow<Boolean> = _thinking

    /** The agent is working on a slow request and will answer in the same reply. */
    private val _working = MutableStateFlow(false)
    private val _workingText = MutableStateFlow("")

    val working: StateFlow<Boolean> = _working

    /** The line to show while [working], e.g. "Cerco sul Web...". */
    val workingText: StateFlow<String> = _workingText

    val speaking: StateFlow<Boolean> = spokenOutput.speaking

    val ttsStatus: StateFlow<TtsStatus> = spokenOutput.status

    private val _photo = MutableStateFlow<PreparedPhoto?>(null)

    /** The photo that goes with the next message, typed or spoken. */
    val photo: StateFlow<PreparedPhoto?> = _photo

    fun attachPhoto(photo: PreparedPhoto?) {
        _photo.value = photo
    }

    private val _barcode = MutableStateFlow<ScannedProduct?>(null)

    /** A product barcode from the scanner and its kind, for the next message (the database gets only the number). */
    val barcode: StateFlow<ScannedProduct?> = _barcode

    fun attachBarcode(code: String?, chosen: ProductKind = ProductKind.Food) {
        _barcode.value = code?.let { ScannedProduct.of(it, chosen) }
    }

    /** The kinds of product for the scan menu, the one chosen last first. */
    fun productKinds(): List<ProductKind> = productKindsFor(settings.value.lastProductKind)

    /** The person chose this kind before scanning: offered first next time. */
    fun chooseProductKind(kind: ProductKind) {
        if (settings.value.lastProductKind != kind.id) saveSettings(settings.value.copy(lastProductKind = kind.id))
    }

    /** Listens for a request, and lets the server start the agent meanwhile (the local router may not need it). */
    fun startListening() {
        _dictating.value = false
        if (!isLocked()) connection.warmUp()
        voice.listen()
    }

    /** The keyboard was opened: a typed request is coming, the agent may start meanwhile. */
    fun startTyping() {
        if (!isLocked()) connection.warmUp()
        voice.clearError() // writing now: an earlier failed listening is not the news any more
    }

    /** Tap to talk: what is heard becomes a normal message, answered aloud, or the answer to a question of [consent]. */
    val voice = VoiceController(viewModelScope, { stt }, spokenOutput, ::heard, cues)

    /**
     * The agent's question before a change (a calendar event moved or deleted), shown with Approva and Non approvare, or
     * its question with options to choose from, one button each.
     */
    val consentRequest: StateFlow<ConsentRequest?> = consent.pending

    fun answerConsent(id: Long, yes: Boolean) = consent.answer(id, yes)

    fun pickChoice(id: Long, index: Int) = consent.pick(id, index)

    /** The request being answered was spoken: a question about it is asked aloud too, and answered by voice. */
    private var spokenRequest = false

    /** The question asked aloud, whose answer the next utterance is. */
    private var askedAloud: Long? = null

    /** The question already asked again after an answer that was not understood: a second one is a new request. */
    private var askedAgain: Long? = null

    private fun heard(text: String) {
        askedAloud = null
        // Dictated from the text field: the words join the draft, to send with the rest when the person is ready.
        if (_dictating.value) {
            _dictating.value = false
            compose(listOf(_draft.value.trimEnd(), text.trim()).filter { it.isNotEmpty() }.joinToString(" "))
            return
        }
        send(text, spoken = true)
    }

    /**
     * True while the microphone was opened from the text field: what is heard goes into the field, not out. Every other
     * opening of the microphone clears it (a tap on the orb, an answer to the agent's question), so a dictation that
     * ended in silence does not catch the next words said for something else.
     */
    private val _dictating = MutableStateFlow(false)
    val dictating: StateFlow<Boolean> = _dictating

    /** The microphone of the text field: speech into the draft, alongside what is typed and attached. */
    fun dictate() {
        _dictating.value = true
        voice.listen()
    }

    /** The dictation is dropped ("Annulla", the keyboard opened again) or ended without words: nothing goes in the field. */
    fun endDictation() {
        if (!_dictating.value) return
        _dictating.value = false
        voice.cancel()
    }

    /** Says the question and then listens for the answer, once the voice has finished. */
    private suspend fun askAloud(question: ConsentRequest, text: String = question.spoken) {
        askedAloud = question.id
        spokenOutput.speak(text)
        withTimeoutOrNull(SPEECH_START_MS) { spokenOutput.speaking.first { it } }
        spokenOutput.speaking.first { !it }
        if (consent.pending.value?.id == question.id && !voice.state.value.listening) {
            _dictating.value = false // an answer to the agent's question, not words for the text field
            voice.listen()
        }
    }

    /** What a tap on the orb does now. */
    val orbAction: StateFlow<OrbAction> = combine(voice.state, busy, spokenOutput.speaking, ::orbActionFor)
        .stateIn(viewModelScope, SharingStarted.Eagerly, OrbAction.Listen)

    /**
     * One tap starts listening; a pause or a second tap stops it. From then until the reply has been read out, a tap
     * cancels it all.
     */
    fun orbTap() {
        when (orbActionFor(voice.state.value, busy.value, spokenOutput.speaking.value)) {
            OrbAction.Listen -> startListening()
            OrbAction.Finish -> voice.finish()
            OrbAction.Cancel -> {
                voice.cancel()
                interrupt()
                spokenOutput.stop()
            }
        }
    }

    private var nextId = (_messages.value.maxOfOrNull { it.id } ?: -1L) + 1

    /** Set by the assistant sheet: true while the phone is locked, so only local requests are answered. */
    var isLocked: () -> Boolean = { false }

    /** Parent of the replies being written: cancelled by a new conversation so no old answer lands in the new one. */
    private var conversation = Job(viewModelScope.coroutineContext[Job])

    init {
        if (!sheet) followTheChat()
        // Only the screen whose spoken request is open asks aloud; the other one just shows the question.
        viewModelScope.launch {
            consent.pending.collectLatest { question ->
                if (question != null && busy.value && spokenRequest && settings.value.speakReplies) {
                    askAloud(question)
                } else if (question == null && askedAloud != null) {
                    // Answered with a tap, or expired: the microphone opened for the answer is not needed any more,
                    // nor the rest of the question still being read (five options take a while to say).
                    askedAloud = null
                    voice.cancel()
                    spokenOutput.stop()
                }
            }
        }
    }

    /** What only the app's chat does: keep the conversation, and take in what the agent sends on its own. */
    private fun followTheChat() {
        // Kept a moment after each change, off the main thread: a burst of a streamed reply is written once.
        chatStore?.let { store ->
            viewModelScope.launch {
                _messages.drop(1).collectLatest { list ->
                    delay(SAVE_DELAY_MS)
                    withContext(Dispatchers.IO) { store.save(list) }
                }
            }
        }
        // On the lock screen the sheet must not show what the agent sends: the system notification still arrives.
        if (inbox == null) {
            viewModelScope.launch { connection.notifications.collect { if (!isLocked() && !repeatsLastReply(it)) add(it, fromUser = false) } }
        } else {
            viewModelScope.launch { inbox.lateAnswers.collect { if (!isLocked() && !repeatsLastReply(it)) add(it, fromUser = false) } }
            viewModelScope.launch { inbox.arrivals.collect { if (!isLocked()) addAlertLine(it) } }
        }
        // The pause is over: the chat starts over now, not after the next request; once a reply still coming has ended.
        viewModelScope.launch {
            connection.conversationIdle.collect { idle ->
                if (!idle) return@collect
                busy.first { !it }
                startOverAt(null)
            }
        }
    }

    private val _draft = MutableStateFlow("")

    /** The text being written: kept here, not in the screen, so opening the settings and coming back keeps it. */
    val draft: StateFlow<String> = _draft

    fun setDraft(text: String) {
        _draft.value = text
    }

    private val _composeRequests = MutableStateFlow(0)

    /** Counts the times something put text in the draft for the person to finish: the screen opens the text field. */
    val composeRequests: StateFlow<Int> = _composeRequests

    private val _draftNotes = MutableStateFlow<List<DraftNote>>(emptyList())

    /** What the person should know about the draft: something replaced, cut, or missing. */
    val draftNotes: StateFlow<List<DraftNote>> = _draftNotes

    private fun note(note: DraftNote) = _draftNotes.update { list -> list.filterNot { it::class == note::class } + note }

    fun dismissNote(note: DraftNote) = _draftNotes.update { it - note }

    /** "Ripristina": the draft that was there before, as it was: its attachments or none, a correction or none. */
    fun restoreDraft(note: DraftNote.Replaced) {
        dismissNote(note)
        _draftNotes.update { list -> list.filterNot { it == DraftNote.PhotoGone } }
        _photo.value = note.photo
        _barcode.value = note.barcode
        _correcting.value = note.correcting?.takeIf { c -> _messages.value.any { it.id == c.id } }
        compose(note.text)
    }

    private val _correcting = MutableStateFlow<ChatMessage?>(null)

    /** The request "Correggi" opened, shown above the input: sent, the new words take its place. */
    val correcting: StateFlow<ChatMessage?> = _correcting

    fun cancelCorrection() {
        _correcting.value = null
    }

    /**
     * "Correggi": the whole request back in the field to fix and send again, its words and what went with them (the
     * photo, the scanned code). A photo the app no longer keeps is said, to be attached again. Sent, the correction
     * replaces the request: see [send].
     */
    fun editAndResend(message: ChatMessage) {
        if (!message.fromUser) return
        val photo = message.photo?.let { sent ->
            message.image?.let { PreparedPhoto(sent, it, barcode = message.barcode?.let(::barcodeInPhoto)) }
        }
        val scanned = message.barcode?.let(ScannedProduct::fromLine)
        replaceDraft(message.text, photo, scanned, attachments = true, correcting = message)
        if (message.image != null && photo == null) note(DraftNote.PhotoGone)
    }

    /**
     * An example from the help, in the field to send or change: some of them act ("imposta un timer"), so not sent. A
     * new request, not a correction.
     */
    fun putInDraft(text: String) = replaceDraft(text, null, null, attachments = false, correcting = null)

    /**
     * The draft becomes [text] (and these attachments), sent as a correction of [correcting] or as a new request: what
     * it replaces can be put back with "Ripristina".
     */
    private fun replaceDraft(text: String, photo: PreparedPhoto?, barcode: ScannedProduct?, attachments: Boolean, correcting: ChatMessage?) {
        val was = DraftNote.Replaced(_draft.value, _photo.value, _barcode.value, _correcting.value)
        val textChanged = was.text.isNotBlank() && was.text.trim() != text.trim()
        val photoChanged = attachments && was.photo != null && was.photo !== photo
        val barcodeChanged = attachments && was.barcode != null && was.barcode != barcode
        val correctionChanged = was.correcting != null && was.correcting.id != correcting?.id
        if (textChanged || photoChanged || barcodeChanged || correctionChanged) note(was)
        _correcting.value = correcting
        if (attachments) {
            _photo.value = photo
            _barcode.value = barcode
        }
        compose(text)
    }

    /** [text] in the field, the field opened on it with the cursor at the end. */
    private fun compose(text: String) {
        _draft.value = text
        _composeRequests.update { it + 1 }
    }

    /**
     * Text or a link shared from another app: added to the draft, never sent by itself, so the person says what to do
     * with it ("riassumilo"). A page shared from a browser comes as its title and its address.
     */
    fun receiveShared(text: String, subject: String?) {
        val next = sharedDraft(_draft.value, text, subject) ?: return
        if (text.trim().length > MAX_SHARED_CHARS) note(DraftNote.Cut(MAX_SHARED_CHARS))
        compose(next)
    }

    private val _replyingTo = MutableStateFlow<ChatMessage?>(null)

    /** The message the next one answers ("Rispondi" in its menu), shown above the input until sent or dismissed. */
    val replyingTo: StateFlow<ChatMessage?> = _replyingTo

    fun replyTo(message: ChatMessage?) {
        _replyingTo.value = message
    }

    /** "Riprova" on the last request: the same words (and photo) again, as a new request. */
    fun retry(message: ChatMessage) {
        if (!message.fromUser) return
        submit(message.text, message.photo, message.image, barcode = message.barcode, spoken = false, quote = message.quote)
    }

    /** "Rileggi ad alta voce": the message said again, as a reply is (no links, no Markdown symbols). */
    fun readAloud(message: ChatMessage) {
        spokenOutput.stop()
        ReplySpeaker(spokenOutput).apply {
            onSnapshot(message.text)
            finish()
        }
    }

    fun send(text: String, spoken: Boolean = false) {
        val trimmed = text.trim()
        val photo = _photo.value
        // Scanned, it says its kind; found in a photo, the agent tells the kind from what the photo shows.
        val barcode = _barcode.value?.lineForAgent() ?: photo?.barcode?.let { "[codice a barre nella foto: $it]" }
        if (trimmed.isEmpty() && photo == null && barcode == null) return
        // While the agent waits for an approval (or a choice of just "Sì" and "No"), a short "sì" or "no", said or typed,
        // is the answer; while it waits for a choice, an option ("la seconda", "Otranto"). Anything else is a new request,
        // which replaces the one waiting (and so does not approve, nor choose).
        // Not on the lock screen: there a said "sì" must not approve a change asked for from the unlocked phone.
        consent.pending.value?.takeIf { photo == null && barcode == null && !isLocked() }?.let { question ->
            val yesNo = yesNoIndexes(question.options)
            if (yesNo != null) {
                consentAnswer(trimmed, question.headline)?.let { return consent.pick(question.id, if (it) yesNo.first else yesNo.second) }
            } else if (question.isChoice) {
                choiceAnswer(trimmed, question.options)?.let { return consent.pick(question.id, it) }
            } else {
                consentAnswer(trimmed, question.headline)?.let { return consent.answer(question.id, it) }
            }
            // A said word or two that answers nothing is most likely the answer misheard ("se" for "sì"): asked once
            // more, rather than taken as a new request that would refuse the question.
            if (spoken && askedAgain != question.id && unclearShortAnswer(trimmed)) {
                askedAgain = question.id
                viewModelScope.launch(conversation) {
                    if (settings.value.speakReplies) {
                        askAloud(question, "$NOT_UNDERSTOOD ${question.spoken}")
                    } else {
                        _dictating.value = false
                        voice.listen()
                    }
                }
                return
            }
        }
        // A question about the writing needs the larger copy; otherwise the lighter one.
        val sent = photo?.let { if (PhotoDetail.asksAboutText(trimmed)) it.detail else it.image }
        _photo.value = null
        _barcode.value = null
        // A correction takes the place of the request it corrects: that one, and what was answered to it, go from the
        // chat (its answer stopped if still coming), and the agent is told to forget them. It keeps what it answered.
        val corrected = _correcting.value?.takeIf { c -> _messages.value.any { it.id == c.id } }
        _correcting.value = null
        val quote = _replyingTo.value?.let { quoteOf(it) } ?: corrected?.quote
        _replyingTo.value = null
        _draftNotes.value = emptyList()
        if (corrected != null) {
            if (busy.value) stopReplies()
            _messages.update { withoutRequest(it, corrected.id) }
        }
        submit(trimmed, sent, photo?.preview, barcode, spoken, quote, corrects = corrected?.let(::quoteOf))
    }

    private fun submit(
        trimmed: String,
        sent: AgentImage?,
        preview: ImageBitmap?,
        barcode: String?,
        spoken: Boolean,
        quote: String?,
        corrects: String? = null,
    ) {
        voice.clearError() // a new request: an earlier failed listening is not the news any more
        // One request at a time: a new one replaces the one still being answered (the server drops the rest of it).
        if (busy.value) stopReplies()
        spokenRequest = spoken
        val requestId = add(trimmed, fromUser = true, image = preview, photo = sent, quote = quote, barcode = barcode)
        // A new request: what comes on its own from now on answers no earlier one. While this one is open, its answer
        // comes on it, so a message on its own is an alert.
        inbox?.requestAnswered()
        val forAgent = agentText(trimmed, quote, barcode, corrects)
        viewModelScope.launch(conversation) {
            val speaker = if (spoken && settings.value.speakReplies) ReplySpeaker(spokenOutput) else null
            active.update { it + 1 }
            _thinking.value = true
            var replyId: Long? = null
            var failed = false
            var gotFile = false
            val presenter = ReplyPresenter()
            try {
                engine.respond(trimmed, localOnly = isLocked(), image = sent, forAgent = forAgent).collect { snap ->
                    if (snap.contextRestarted) {
                        startOverAt(requestId)
                        return@collect
                    }
                    snap.file?.let { file ->
                        _thinking.value = false
                        showFile(file)
                        gotFile = true
                        return@collect
                    }
                    _thinking.value = false
                    if (snap.failed) failed = true
                    _working.value = snap.working
                    val step = presenter.next(snap, hasBubble = replyId != null)
                    // The line said before the work is a status, not a message: if it was shown as one, it goes.
                    if (step.removeBubble) {
                        replyId?.let(::remove)
                        replyId = null
                    }
                    _workingText.value = step.status
                    step.bubbleText?.let { text ->
                        val id = replyId
                        if (id == null) replyId = add(text, fromUser = false, failed = failed) else replace(id, text, failed = failed)
                    }
                    speaker?.onSnapshot(snap.text)
                    if (snap.working || snap.messageEnd) speaker?.pause()
                }
                speaker?.finish()
                // Ended without its answer (an error, the connection lost): what the agent sends on its own soon after
                // may be it. Answered: nothing to wait for.
                if (!failed && (replyId != null || gotFile)) inbox?.requestAnswered() else inbox?.requestUnanswered()
            } catch (e: CancellationException) {
                throw e // interrupted by the person or replaced by a new request: no answer is awaited
            } catch (e: Exception) {
                inbox?.requestUnanswered()
                val message = e.message ?: e.javaClass.simpleName
                val id = replyId
                if (id == null) add(message, fromUser = false, failed = true) else replace(id, message, failed = true)
            } finally {
                _thinking.value = false
                _working.value = false
                _workingText.value = ""
                active.update { it - 1 }
                // The server keeps a request open while its question waits, so a question still shown when the reply
                // ended (an error, a lost connection) answers nothing: close it instead of taking a tap for 90 s.
                if (active.value == 0) consent.refuseAll()
            }
        }
    }


    /** Messages of the assistant sheet, appended to this chat when the app is opened from it. */
    fun adopt(handed: List<ChatMessage>) {
        // As they were in the sheet (time, failed, barcode, photo), under ids of this chat. Its "Nuovo avviso" lines,
        // if any, come back through [showMissedAlerts] with their link to the alert.
        val adopted = handed.filter { it.alertId == null && !it.notice }
        if (adopted.isEmpty()) return
        _messages.update { list -> list + adopted.map { it.copy(id = nextId++, earlier = false) } }
    }

    /**
     * The lines "Nuovo avviso" for unread alerts that came while this chat was not on screen (the app closed, woken
     * by a push), each once and after the last message.
     */
    fun showMissedAlerts() {
        val box = inbox ?: return
        val shown = _messages.value.mapNotNull { it.alertId }.toSet()
        val after = _messages.value.lastOrNull()?.time ?: 0L
        box.alerts.value.filter { !it.read && it.id !in shown && it.time > after }.forEach(::addAlertLine)
    }

    private fun addAlertLine(alert: Alert) {
        if (_messages.value.any { it.alertId == alert.id }) return
        _messages.update { it + ChatMessage(nextId++, alert.title, fromUser = false, time = alert.time, alertId = alert.id) }
    }

    /**
     * Stops waiting for the replies in progress: no more text, voice or actions from them. The agent may finish its
     * work on the server, but what it sends for these requests is dropped (see the agent client).
     */
    fun interrupt() {
        if (!busy.value) return
        stopReplies()
        if (_messages.value.lastOrNull()?.fromUser != false) add(phrases.requestInterrupted, fromUser = false, failed = true)
    }

    private fun stopReplies() {
        engine.resetConversation() // an interrupted "Per quanto tempo?" is not waiting for an answer any more
        consent.refuseAll() // nor is a question about one of its actions
        conversation.cancel()
        conversation = Job(viewModelScope.coroutineContext[Job])
        spokenOutput.stop()
        _thinking.value = false
        _working.value = false
        _workingText.value = ""
    }

    /** Empties the chat and asks the server to start over: the agent forgets this conversation, its memory stays. */
    /**
     * "Nuova conversazione": the agent starts over, as after a long pause, and so does the chat: what came before stays,
     * folded above a line that says so, to read again.
     */
    fun newConversation() {
        stopEverything()
        _messages.update { list -> foldedForANewConversation(list, list.size) { headline(phrases.startedOver) } }
        tellServerItStartsOver()
    }

    /** "Cancella i messaggi": the chat empties, and the agent forgets the conversation too, or it would not match. */
    fun clearMessages() {
        stopEverything()
        _messages.value = emptyList()
        tellServerItStartsOver()
    }

    private fun stopEverything() {
        conversation.cancel()
        conversation = Job(viewModelScope.coroutineContext[Job])
        voice.cancel()
        spokenOutput.stop()
        engine.resetConversation()
        consent.refuseAll()
        _thinking.value = false
        _photo.value = null
        _barcode.value = null
        _replyingTo.value = null
        _correcting.value = null
        _draftNotes.value = emptyList()
    }

    private fun tellServerItStartsOver() {
        viewModelScope.launch(conversation) {
            if (status.value == AgentStatus.NotConfigured) return@launch
            if (!connection.newConversation()) add(phrases.newConversationFailed, fromUser = false)
        }
    }

    override fun onCleared() {
        voice.cancel()
        spokenOutput.stop()
    }

    /** When the agent last said something, to tell its repeats (the same text again as a separate message). */
    private var lastReplyAt = 0L

    private fun repeatsLastReply(text: String): Boolean {
        val last = _messages.value.lastOrNull { !it.fromUser && !it.notice } ?: return false
        return last.text.trim() == text.trim() && elapsedRealtime() - lastReplyAt < REPEAT_WINDOW_MS
    }

    private fun add(
        text: String,
        fromUser: Boolean,
        image: ImageBitmap? = null,
        photo: AgentImage? = null,
        quote: String? = null,
        barcode: String? = null,
        failed: Boolean = false,
        file: ReceivedFile? = null,
    ): Long {
        if (!fromUser) lastReplyAt = elapsedRealtime()
        val id = nextId++
        _messages.update { list ->
            val all = list + ChatMessage(id, text, fromUser, image, photo, quote = quote, barcode = barcode, failed = failed, file = file)
            // The photo bytes (for a TinEye search from the bubble) stay for the latest few photos only.
            val keep = all.filter { it.photo != null }.takeLast(MAX_PHOTOS_KEPT).map { it.id }.toSet()
            all.map { if (it.photo != null && it.id !in keep) it.copy(photo = null) else it }
        }
        return id
    }

    private fun headline(text: String) = ChatMessage(nextId++, text, fromUser = false, notice = true)

    private fun remove(id: Long) = _messages.update { list -> list.filter { it.id != id } }

    /**
     * A file the agent sent: a picture shows as one (a chart, a photo), with the picture itself kept for the viewer; any
     * other file, or one too big, as a line that says it came.
     */
    private suspend fun showFile(file: AgentFile) {
        val image = file.image
        val preview = image?.let { withContext(Dispatchers.Default) { Photos.pictureOf(it.bytes) } }
        val kept = file.document?.let { document -> receivedFiles?.let { withContext(Dispatchers.IO) { it.keep(file.name, document) } } }
        when {
            image != null && preview != null -> add("", fromUser = false, image = preview, photo = image)
            kept != null -> add("", fromUser = false, file = kept)
            else -> add(phrases.fileNotShown(file.name, file.tooBig), fromUser = false)
        }
    }

    /**
     * The server started the conversation over before the request [from] (after a long pause), or will with the next
     * one ([from] null: the pause is over): the chat starts over too, under a headline of the app's own, so it shows
     * what the agent knows. What came before stays, folded above it, to read again ("Cancella i messaggi" empties it
     * all). Once only: the request after a pause the chat already showed finds the headline there.
     */
    private fun startOverAt(from: Long?) {
        val zone = java.time.ZoneId.systemDefault()
        val now = java.time.LocalDateTime.now(zone)
        _messages.update { list ->
            val at = list.indexOfFirst { it.id == from }.takeIf { it >= 0 } ?: list.size
            val last = list.take(at).lastOrNull { !it.notice }?.time
                ?.let { java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), zone) }
            foldedForANewConversation(list, at) { headline(phrases.freshStart(now, last)) }
        }
    }

    private fun replace(id: Long, text: String, failed: Boolean = false) {
        lastReplyAt = elapsedRealtime()
        _messages.update { list -> list.map { if (it.id == id) it.copy(text = text, failed = failed) else it } }
    }

    // Last in the class: the files already waiting are shown at once, and showing one uses everything declared above.
    init {
        if (!sheet) takeFiles()
    }

    /**
     * Files the agent sends on its own (a chart with a recap) go to the app's chat, as its late answers do. Each leaves
     * the file inbox only once shown: a chat closed while decoding it leaves it there for the next one.
     */
    private fun takeFiles() {
        if (fileInbox == null) {
            viewModelScope.launch { connection.files.collect { showFile(it) } }
            return
        }
        viewModelScope.launch {
            fileInbox.pending.collect { waiting ->
                for (item in waiting) {
                    showFile(item.file)
                    fileInbox.remove(item.id)
                }
            }
        }
    }
}

/**
 * The chat with what comes before position [at] folded, as from before a new conversation, under a line with
 * its [headline]: unchanged when there is nothing new to fold (see [hasNewsBefore]). The headlines folded away go: a
 * greeting is for the moment the conversation starts over, not to read again among the earlier messages.
 */
internal fun foldedForANewConversation(list: List<ChatMessage>, at: Int, headline: () -> ChatMessage): List<ChatMessage> {
    if (!hasNewsBefore(list, at)) return list
    return withoutEarlierHeadlines(list.take(at).map { it.copy(earlier = true) }) + headline() + list.drop(at)
}

/** The chat without the headlines of the conversations folded away (chats saved before they were dropped had them). */
internal fun withoutEarlierHeadlines(list: List<ChatMessage>) = list.filterNot { it.earlier && it.notice }

/**
 * Whether the chat before position [at] has something the agent will no longer know: a request since the latest
 * headline of a new conversation, or, with none, any message. Alert lines alone are not a conversation to fold.
 */
internal fun hasNewsBefore(list: List<ChatMessage>, at: Int): Boolean {
    val shown = list.take(at).filter { !it.earlier }
    val headline = shown.indexOfLast { it.notice }
    return if (headline >= 0) shown.drop(headline + 1).any { it.fromUser } else shown.any { !it.notice && it.alertId == null }
}

enum class OrbAction { Listen, Finish, Cancel }

internal fun orbActionFor(voice: VoiceUiState, busy: Boolean, speaking: Boolean): OrbAction = when {
    voice.listening && !voice.finishing -> OrbAction.Finish
    voice.listening || busy || speaking -> OrbAction.Cancel
    else -> OrbAction.Listen
}

private const val MAX_PHOTOS_KEPT = 5
private const val SAVE_DELAY_MS = 500L

/** How much of the answered message goes with a reply: enough to recognise it, one line on screen. */
private const val QUOTE_CHARS = 160

/** The start of [message] as plain text, for "Rispondi": Markdown symbols, link addresses and line breaks out. */
/**
 * The request as the agent gets it. The barcode read on the phone goes to the agent (for the product databases), not
 * into the bubble: scanned or found in a photo, it takes the line the agent's instructions know. A reply carries the
 * start of the message it answers, so the agent knows what "questo" refers to; a correction, the start of the request
 * it replaces, which the agent's instructions say to forget with its answer.
 */
internal fun agentText(text: String, quote: String?, barcode: String?, corrects: String? = null): String =
    listOfNotNull(corrects?.let { "[corregge: «$it»]" }, quote?.let { "[in risposta a: «$it»]" }, text.ifEmpty { null }, barcode)
        .joinToString("\n").trim()

/** The chat without the request [id] and what came after it (its answer, a note it was stopped); alert lines stay. */
internal fun withoutRequest(messages: List<ChatMessage>, id: Long): List<ChatMessage> {
    val at = messages.indexOfFirst { it.id == id }
    if (at < 0) return messages
    return messages.take(at) + messages.drop(at + 1).filter { it.alertId != null }
}

internal fun quoteOf(message: ChatMessage): String {
    val plain = message.text.lines().map { withoutMarkdown(withoutUrls(it)) }.filter { it.isNotBlank() }.joinToString(" ")
        .ifEmpty { if (message.image == null) "" else if (message.fromUser) "foto" else "immagine" }
    return if (plain.length > QUOTE_CHARS) plain.take(QUOTE_CHARS).trimEnd() + "…" else plain
}

/** An agent message identical to its last reply within this time is the same reply delivered twice. */
private const val REPEAT_WINDOW_MS = 60_000L

/** How long a question may take to start being spoken before listening for the answer anyway. */
private const val SPEECH_START_MS = 2_000L
private const val NOT_UNDERSTOOD = "Non ho capito."

/**
 * The draft with shared [text] added on a line of its own (after its [subject], a page's title, unless the text already
 * has it), ready for the person's question below; null when nothing was shared.
 */
internal fun sharedDraft(draft: String, text: String, subject: String?): String? {
    val body = text.trim().take(MAX_SHARED_CHARS)
    if (body.isEmpty()) return null
    val title = subject?.trim()?.takeIf { it.isNotEmpty() && !body.contains(it) }
    val shared = listOfNotNull(title, body).joinToString("\n")
    return if (draft.isBlank()) "$shared\n" else "${draft.trimEnd()}\n$shared\n"
}
/** More than any page title and address, or a passage worth asking about: a whole article is cut there. */
internal const val MAX_SHARED_CHARS = 4_000


/** The reply without the line the agent said before it started working. */
internal fun visibleReply(reply: String, ack: String): String =
    if (ack.isNotEmpty() && reply.startsWith(ack)) reply.removePrefix(ack).trim() else reply
