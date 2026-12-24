package dev.nanovoice

import dev.nanovoice.push.WakeUp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class WakeUpTest {
    private class Lock {
        var held = 0
        var taken = 0
        val hold: (Long) -> () -> Unit = { taken++; held++; { held-- } }
    }

    @Test fun aPushConnectsAtOnceAndStaysAwakeUntilTheQueuedAlertsCame() = runTest {
        val status = MutableStateFlow(AgentStatus.Disconnected)
        var retries = 0
        val lock = Lock()
        val wake = WakeUp(backgroundScope, status, { retries++ }, lock.hold, maxMs = 25_000, settleMs = 3_000)

        wake.onWake()
        runCurrent()
        assertEquals(1, retries) // not after the rest of a 30 s wait
        assertEquals(1, lock.held)
        wake.onWake() // a second push while awake: nothing more
        runCurrent()
        assertEquals(1, lock.taken)

        advanceTimeBy(2_000)
        status.value = AgentStatus.Connected
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(1, lock.held) // the alerts are still arriving
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(0, lock.held)
    }

    @Test fun aServerThatNeverAnswersLetsThePhoneSleepAfterTheLimit() = runTest {
        val status = MutableStateFlow(AgentStatus.Disconnected)
        val lock = Lock()
        WakeUp(backgroundScope, status, {}, lock.hold, maxMs = 25_000, settleMs = 3_000).onWake()
        advanceTimeBy(21_000)
        runCurrent()
        assertEquals(1, lock.held)
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(0, lock.held)
    }

    @Test fun withoutAServerAPushDoesNothing() = runTest {
        val lock = Lock()
        var retries = 0
        WakeUp(backgroundScope, MutableStateFlow(AgentStatus.NotConfigured), { retries++ }, lock.hold).onWake()
        runCurrent()
        assertEquals(0, lock.taken)
        assertEquals(0, retries)
    }
}
