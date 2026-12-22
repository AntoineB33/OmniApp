package org.example.project.scheduler.platform

/**
 * PRD §15 (Android): there is no system sleep/wake event log a normal app can read (the desktop reads the
 * Windows Kernel-Power events; Android offers no equivalent). Return null — the documented "can't determine"
 * path — so each screen break's last-rest time is left unseeded and shown at the now-line, exactly as on a
 * non-Windows desktop.
 */
actual fun lastWakeAfterLongSleepMillis(minSleepMillis: Long): Long? = null

/**
 * PRD §15 (Android): no readable system sleep/wake event log (see [lastWakeAfterLongSleepMillis]), so the
 * phone records no gaps of its own — it only pulls the desktop's exact pause gaps from the synced table.
 */
actual fun recentSleepGaps(sinceMillis: Long): List<DeviceSleepGap> = emptyList()

/**
 * PRD §8 (Android), R127 (*"Info is collected by the app as best as it can, within the limit of each platform"*): the
 * phone keeps its own screen and keyguard events for a few days (`UsageStatsManager`, API 28+), readable once the user
 * has given the app usage access (`MainActivity` opens that setting once). Read from a day before [sinceMillis], so the
 * state at it is known, and turned into locked stretches by [LockEventHistory]. Null, the documented "cannot tell" (the
 * calendar then assumes this device was unlocked), below API 28, without the access, or with nothing kept.
 */
actual fun deviceLockedIntervals(sinceMillis: Long, untilMillis: Long): List<DeviceSleepGap>? {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P) return null
    val context = AndroidUnlockTracker.appContext ?: return null
    if (!hasUsageAccess(context)) return null
    val usm = context.getSystemService(android.content.Context.USAGE_STATS_SERVICE) as? android.app.usage.UsageStatsManager ?: return null
    val read = runCatching { usm.queryEvents(sinceMillis - 24 * 3_600_000L, untilMillis) }.getOrNull() ?: return null
    val events = ArrayList<LockEventHistory.Event>()
    val e = android.app.usage.UsageEvents.Event()
    while (read.hasNextEvent()) {
        read.getNextEvent(e)
        val kind =
            when (e.eventType) {
                android.app.usage.UsageEvents.Event.SCREEN_INTERACTIVE -> LockEventHistory.Kind.SCREEN_ON
                android.app.usage.UsageEvents.Event.SCREEN_NON_INTERACTIVE -> LockEventHistory.Kind.SCREEN_OFF
                android.app.usage.UsageEvents.Event.KEYGUARD_SHOWN -> LockEventHistory.Kind.KEYGUARD_SHOWN
                android.app.usage.UsageEvents.Event.KEYGUARD_HIDDEN -> LockEventHistory.Kind.KEYGUARD_HIDDEN
                else -> null
            } ?: continue
        events += LockEventHistory.Event(e.timeStamp, kind)
    }
    return LockEventHistory.lockedIntervals(events, sinceMillis, untilMillis)
}

/** Whether the user gave the app usage access (Settings → Usage access), which [deviceLockedIntervals] reads. */
fun hasUsageAccess(context: android.content.Context): Boolean {
    val ops = context.getSystemService(android.content.Context.APP_OPS_SERVICE) as? android.app.AppOpsManager ?: return false
    @Suppress("DEPRECATION")
    val mode = ops.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
    return mode == android.app.AppOpsManager.MODE_ALLOWED
}

/**
 * The last "user action" on this phone in `(fromMillis, untilMillis)`: the phone's own history of an app opened or
 * interacted with and of the keyguard put away. Read once, when a break is about to count as taken
 * (`SchedulerEngine.lastActionBetween`). Null without usage access, or when there was none.
 */
fun lastUserActionMillis(fromMillis: Long, untilMillis: Long): Long? =
    userActionTimes(fromMillis, untilMillis).filter { it > fromMillis }.maxOrNull()

/** The seconds (epoch) of every "user action" on this phone in `[fromMillis, untilMillis)` (`SchedulerEngine.actionHistory`). */
fun userActionSeconds(fromMillis: Long, untilMillis: Long): List<Long> =
    userActionTimes(fromMillis, untilMillis).map { it.floorDiv(1000L) }.distinct()

private fun userActionTimes(fromMillis: Long, untilMillis: Long): List<Long> {
    val context = AndroidUnlockTracker.appContext ?: return emptyList()
    if (untilMillis <= fromMillis || !hasUsageAccess(context)) return emptyList()
    val usm = context.getSystemService(android.content.Context.USAGE_STATS_SERVICE) as? android.app.usage.UsageStatsManager ?: return emptyList()
    val read = runCatching { usm.queryEvents(fromMillis, untilMillis) }.getOrNull() ?: return emptyList()
    val times = ArrayList<Long>()
    val e = android.app.usage.UsageEvents.Event()
    while (read.hasNextEvent()) {
        read.getNextEvent(e)
        when (e.eventType) {
            // (USER_INTERACTION and KEYGUARD_HIDDEN are kept from API 28 on; below, no event carries their number)
            android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED,
            android.app.usage.UsageEvents.Event.USER_INTERACTION,
            android.app.usage.UsageEvents.Event.SHORTCUT_INVOCATION,
            android.app.usage.UsageEvents.Event.KEYGUARD_HIDDEN,
            -> if (e.timeStamp in fromMillis until untilMillis) times += e.timeStamp
        }
    }
    return times
}
