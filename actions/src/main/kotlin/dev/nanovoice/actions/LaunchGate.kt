package dev.nanovoice.actions

import android.content.Intent

/**
 * Whether a start of another app's screen would be dropped by Android right now, and what to do instead. From Android
 * 10 an app with no visible screen cannot start activities; the phone's default assistant can (Android grants it).
 */
interface LaunchGate {
    /** True when Android would drop an activity started now. */
    fun blocked(): Boolean

    /** Offers [intent] as a notification titled to finish [what]; false when notifications are off. */
    fun offer(what: String, intent: Intent): Boolean

    object Never : LaunchGate {
        override fun blocked() = false
        override fun offer(what: String, intent: Intent) = false
    }

    companion object {
        /** Android 10 (API 29) brought the rule; a visible screen or the assistant role lifts it. */
        fun blocked(sdk: Int, inForeground: Boolean, assistant: Boolean) = sdk >= 29 && !inForeground && !assistant
    }
}
