package dev.nanovoice.actions

import java.time.ZoneId
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

class PhoneClockTest {
    @Test fun followsTheTimeZoneThePhoneMovesTo() {
        val before = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Rome"))
            assertEquals(ZoneId.of("Europe/Rome"), phoneClock().zone)
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/London")) // landed in London, same process
            assertEquals(ZoneId.of("Europe/London"), phoneClock().zone)
        } finally {
            TimeZone.setDefault(before)
        }
    }
}
