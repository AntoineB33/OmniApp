package org.example.project.scheduler.platform

/**
 * `scheduler_requirements.md` R127 (*"Info is collected by the app as best as it can, within the limit of each
 * platform"*) and R122–R123 (*"no phone unlocked" … iff no phone … is unlocked*): **the locked stretches a device's own
 * record of its screen and keyguard events gives** — Android keeps them (`UsageStatsManager`: the screen turned on or
 * off, the keyguard shown or hidden) for a few days. The device is locked while its screen is off or its keyguard is
 * shown; unlocked once the screen is on with no keyguard.
 */
object LockEventHistory {
    enum class Kind { SCREEN_ON, SCREEN_OFF, KEYGUARD_SHOWN, KEYGUARD_HIDDEN }

    data class Event(val atMillis: Long, val kind: Kind)

    /**
     * The intervals within `[sinceMillis, untilMillis]` the device was locked, oldest first, clipped to the window; one
     * still open at [untilMillis] ends there. [events] are every event the device kept from some time before
     * [sinceMillis] on, in any order. **Null when they cannot tell**: no event at all (nothing kept, or nothing read).
     * Before the first event kept the state is what that event leaves (a screen turned on was off before it).
     */
    fun lockedIntervals(events: List<Event>, sinceMillis: Long, untilMillis: Long): List<DeviceSleepGap>? {
        if (untilMillis <= sinceMillis) return emptyList()
        val sorted = events.filter { it.atMillis <= untilMillis }.sortedBy { it.atMillis }
        if (sorted.isEmpty()) return null
        var screenOn: Boolean
        var keyguard: Boolean
        when (sorted.first().kind) {
            Kind.SCREEN_ON -> { screenOn = false; keyguard = true }
            Kind.SCREEN_OFF -> { screenOn = true; keyguard = false }
            Kind.KEYGUARD_SHOWN -> { screenOn = true; keyguard = false }
            Kind.KEYGUARD_HIDDEN -> { screenOn = true; keyguard = true }
        }
        fun locked() = !screenOn || keyguard
        val out = ArrayList<DeviceSleepGap>()
        var lockedFrom: Long? = if (locked()) Long.MIN_VALUE else null
        fun close(at: Long) {
            val from = lockedFrom ?: return
            val a = maxOf(from, sinceMillis)
            val b = minOf(at, untilMillis)
            if (b > a) {
                val last = out.lastOrNull()
                if (last != null && last.endMillis >= a) out[out.size - 1] = DeviceSleepGap(last.startMillis, maxOf(last.endMillis, b))
                else out += DeviceSleepGap(a, b)
            }
            lockedFrom = null
        }
        for (e in sorted) {
            val was = locked()
            when (e.kind) {
                Kind.SCREEN_ON -> screenOn = true
                Kind.SCREEN_OFF -> screenOn = false
                Kind.KEYGUARD_SHOWN -> keyguard = true
                Kind.KEYGUARD_HIDDEN -> keyguard = false
            }
            val now = locked()
            if (!was && now) lockedFrom = e.atMillis
            if (was && !now) close(e.atMillis)
        }
        if (lockedFrom != null) close(untilMillis)
        return out
    }
}
