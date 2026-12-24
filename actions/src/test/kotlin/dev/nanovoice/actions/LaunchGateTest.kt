package dev.nanovoice.actions

import dev.nanovoice.actions.it.ItalianPhrases
import dev.nanovoice.core.PhoneAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class LaunchGateTest {
    @Test fun onlyAnAppInTheBackgroundThatIsNotTheAssistantIsStoppedFromAndroid10() {
        assertTrue(LaunchGate.blocked(sdk = 29, inForeground = false, assistant = false))
        assertFalse(LaunchGate.blocked(sdk = 37, inForeground = false, assistant = true)) // the owner's Pixel: allowed
        assertFalse(LaunchGate.blocked(sdk = 37, inForeground = true, assistant = false))
        assertFalse(LaunchGate.blocked(sdk = 28, inForeground = false, assistant = false))
    }

    @Test fun theNotificationSaysWhatATapFinishesAndTheAgentHearsItWasNotDone() {
        assertEquals("Timer di quaranta minuti", ItalianPhrases.toFinish(PhoneAction.SetTimer(40.minutes)))
        assertEquals("Sveglia alle sette e mezza", ItalianPhrases.toFinish(PhoneAction.SetAlarm(7, 30)))
        assertTrue(ItalianPhrases.finishFromNotification(offered = true).startsWith("Non fatto"))
        assertTrue(ItalianPhrases.finishFromNotification(offered = false).contains("Apri NanoVoice"))
    }
}
