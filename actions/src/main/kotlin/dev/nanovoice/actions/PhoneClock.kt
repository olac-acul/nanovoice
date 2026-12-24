package dev.nanovoice.actions

import java.time.Clock
import java.time.ZoneId

/**
 * The phone's clock in the time zone it is in at this moment. Not `Clock.systemDefaultZone()` kept in a field: that
 * fixes the zone of when it was made, and the process can live for days (the wake word keeps it running).
 */
fun phoneClock(): Clock = Clock.system(ZoneId.systemDefault())
