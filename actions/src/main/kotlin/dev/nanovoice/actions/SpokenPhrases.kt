package dev.nanovoice.actions

import java.time.LocalDate
import java.time.LocalTime
import kotlin.time.Duration

/** Everything the assistant says in reply to actions, per language. Written to be read aloud by a TTS. */
interface SpokenPhrases {
    fun time(time: LocalTime): String
    fun date(date: LocalDate): String
    fun timerSet(duration: Duration): String

    /** [ringsToday]: the user said "domani" but the time is still ahead today, so the alarm will ring today. */
    fun alarmSet(hour: Int, minute: Int, ringsToday: Boolean): String
    val askAlarmTime: String
    fun openingApp(label: String): String
    fun appNotFound(query: String): String
    fun calling(name: String): String
    val callingNumber: String
    fun contactNotFound(query: String): String
    fun contactAmbiguous(names: List<String>): String
    val contactsPermissionNeeded: String
    val dialerNotFound: String
    val alarmNoApp: String
    val alarmDenied: String
    val timerTooLong: String
    val timerNoApp: String
    val timerDenied: String

    /** A ringing timer was silenced. */
    val timerStopped: String
    /** Nothing was ringing: the clock app's timers screen was opened for the person to stop a running one. */
    val timersOpened: String
    /** "Stop the timer", but what rings is an alarm. */
    val ringingIsAlarm: String
    /** A ringing alarm was silenced. */
    val alarmStopped: String
    /** "Stop the alarm" or "snooze", with nothing ringing. */
    val nothingRinging: String
    /** The clock app was asked to skip the next ring of the alarm at this time. */
    fun alarmSkipped(hour: Int, minute: Int): String
    /** The ringing alarm was snoozed; [minutes] null means the clock app's own snooze time. */
    fun alarmSnoozed(minutes: Int?): String
    val askTimerDuration: String
    fun media(command: dev.nanovoice.core.PhoneAction.MediaCommand): String
    fun volumeSet(percent: Int): String
    val volumeMuted: String
    fun flashlight(on: Boolean): String
    val noFlashlight: String
    fun navigating(destination: String): String
    val noMapsApp: String
    val openingLink: String
    val badLink: String
    val noBrowser: String
    fun smsDraft(name: String?): String
    val noMessagingApp: String
    fun playingMusic(query: String): String
    fun playingSong(title: String, artist: String): String
    fun playingAlbum(album: String): String
    fun playingArtist(artist: String): String
    fun musicNotFound(query: String): String
    val musicNotConfigured: String
    val musicServerError: String
    val noMusicApp: String
    /** The play key reached no player: nothing was playing before, so there is nothing to resume. */
    val nothingToResume: String
    /** Tempo is there but not signed as expected (installed from another source): its songs would get the token. */
    val musicAppUntrusted: String
    /** Tempo took the songs but no music is heard yet. */
    fun musicQueued(label: String): String
    fun signalDraft(name: String?): String
    val noSignal: String
    val noteWritten: String
    val noNotesApp: String
    fun calendarDraft(title: String): String
    val badEventTime: String
    val noCalendarApp: String
    fun battery(percent: Int, charging: Boolean): String
    val calendarPermissionNeeded: String
    fun noEvents(days: Int): String
    val locationPermissionNeeded: String
    val locationUnavailable: String
    val notificationAccessNeeded: String
    val noNotifications: String
    /** A request only the assistant can answer, with no server set up: says what to do, not "I can't". */
    val assistantNotConnected: String

    /** Shown when the server could not start a new conversation. */
    val newConversationFailed: String

    /** The line over a new conversation the person started ("Nuova conversazione" in the settings). */
    val startedOver: String

    /** On the locked phone, for anything beyond the time, the date, timers and alarms. */
    val unlockNeeded: String

    /** Shown in place of a reply the user interrupted. */
    val requestInterrupted: String
    /**
     * The line that opens the chat again when the server started the conversation over after a long pause, for [now]
     * and the time of the last message before it ([lastMessage], null when the chat had none), picked at random.
     */
    fun freshStart(
        now: java.time.LocalDateTime,
        lastMessage: java.time.LocalDateTime?,
        random: kotlin.random.Random = kotlin.random.Random.Default,
    ): String

    /** Shown in place of a file the agent sent that the chat cannot show: one it cannot open, or a picture [tooBig]. */
    fun fileNotShown(name: String, tooBig: Boolean): String
    /** What a notification to tap finishes ("Timer di dieci minuti"), when Android kept NanoVoice from opening the app. */
    fun toFinish(action: dev.nanovoice.core.PhoneAction): String
    /** For the agent: the action was not done because NanoVoice was in the background; [offered] a notification to tap. */
    fun finishFromNotification(offered: Boolean): String

    /** Every phrase that never changes, to be synthesized in advance. */
    val fixedPhrases: List<String>
}
