package org.example.project.scheduler.domain

/**
 * One of the three dynamic restrictive periods, **banked as the now-line reached it** — `[startMillis, endMillis)`,
 * in the role [label] names ([DynamicPeriods.LABEL_20S] / [DynamicPeriods.LABEL_5MIN] / [DynamicPeriods.LABEL_15MIN]).
 *
 * A recorded fact, not a derivation: the walk that placed it read an environment, a set of tasks, a
 * configuration and a mode that may all be different by now, and none of those may move it any more
 * .
 */
data class BankedBreak(
    val label: String,
    val startMillis: Long,
    val endMillis: Long,
    /**
     * The user put it here (requirements § *frozen past*: *"When the user … wants to rewrite history"*) — dragged on
     * the calendar, behind the line or ahead of it and since taken. What its blue outline says.
     */
    val byHand: Boolean = false,
)

/**
 * **the three dynamic periods behind the banked front** —
 * every occurrence the line has made a fact of, and [untilMillis], the instant up to which they are the whole
 * answer. Before it the placement is this record; from it on the break machine continues from [machine].
 *
 * The front is the line ([SchedulerDomain.stepScreenBreaks]): no rule of the requirements moves a break behind the
 * line, so nothing there waits to be decided. A break the line is inside is banked whole, from the instant it
 * started; the one thing that removes a banked break is the requirements' own exception (a pose the line is inside
 * when it switches to mode 1). **The calendar draws the past from this record and nothing else**
 * ([SchedulerDomain.takenScreenBreakPanels]).
 *
 * Kept per device and never synced (`docs/invariants/screen-breaks.md`); pruned past
 * [SchedulerDomain.SCREEN_BREAK_HISTORY_RETENTION_MILLIS] — the requirements' exception 2, a limit on the memory the
 * frozen timeline history may take.
 */
data class FrozenScreenBreaks(
    val breaks: List<BankedBreak>,
    val untilMillis: Long,
    /**
     * Where the line last was when this record was banked — the front itself, since the front is the line. An engine that starts finding it far behind the clock was not running in between, which is
     * the requirements' *"no CPU were available during this period"*: the line is walked there in mode "rest"
     * (`SchedulerEngine.catchUpAfterNotRunning`).
     */
    val lineMillis: Long = untilMillis,
    /**
     * The break machine at the front ([BreakMachine]) — what the line carries forward: the bars, the break it is in,
     * the user's actions, where it went in mode "rest". Null on a record an older build wrote: the machine then starts where
     * the record stops, with what it holds ([BreakMachine.absorbHistory]).
     */
    val machine: BreakMachine.State? = null,
    /**
     * Where the line went in mode "rest" behind it ([DeviceAssociation.awayStretches]: no device unlocked, or the app asleep),
     * as the engine last derived it from the devices' records ([SchedulerDomain.breakEnvironment] reads them). Derived, never
     * persisted.
     */
    val away: List<org.example.project.scheduler.model.TaskTimeRange> = emptyList(),
) {
    /**
     * Where the line, now at [lineMillis], went in mode "rest": [away], what the machine went through since, and — in that mode
     * it is moved only where something happens — from there to the line.
     */
    fun restedUpTo(lineMillis: Long): List<org.example.project.scheduler.model.TaskTimeRange> {
        val m = machine ?: return away
        val own = m.rests.map { org.example.project.scheduler.model.TaskTimeRange(it.startMillis - 1, it.endMillis - 1) }
        val open = if (m.baseMode == DynamicPeriods.MODE_AWAY && lineMillis > m.atMillis) listOf(org.example.project.scheduler.model.TaskTimeRange(m.atMillis, lineMillis)) else emptyList()
        return away + own + open
    }

    /**
     * Whether the machine may continue from this record at the line [nowMillis]: its front is not ahead of the line
     * (the front never passes the line, so a record that is ahead was banked on another clock — a clock set back, a
     * record read against a timeline it was not banked on) and not older than [STALE_AFTER_MILLIS] (a stretch nothing
     * ran in: the machine starts rested again rather than being dragged across days). The older record still answers
     * for the past it holds.
     */
    fun continuesAt(nowMillis: Long): Boolean =
        untilMillis <= nowMillis && untilMillis >= nowMillis - STALE_AFTER_MILLIS

    /**
     * The banked break covering [millis], or null — bisected, since it is asked at every advance of the line and the
     * record holds up to 90 days ([breaks] is kept sorted by start, and no break lasts anywhere near a day).
     */
    fun coveringAt(millis: Long): BankedBreak? {
        var lo = 0
        var hi = breaks.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (breaks[mid].startMillis <= millis) lo = mid + 1 else hi = mid
        }
        var k = lo - 1
        while (k >= 0 && breaks[k].startMillis > millis - COVERING_REACH_MILLIS) {
            val b = breaks[k]
            if (b.startMillis <= millis && millis < b.endMillis) return b
            k--
        }
        return null
    }

    companion object {
        /** How far back a break covering an instant may have started: none lasts anywhere near a day. */
        private const val COVERING_REACH_MILLIS: Long = 24L * 60L * 60L * 1000L

        /** How far behind the line a front may be for the machine to continue from it ([continuesAt]). */
        const val STALE_AFTER_MILLIS: Long = 2L * 24L * 60L * 60L * 1000L
    }
}
