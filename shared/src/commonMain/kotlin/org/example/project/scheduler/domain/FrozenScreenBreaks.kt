package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskTimeRange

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
 * started; what refuses it at the line (a "user action", a mode, an edit) cuts what was still ahead of it there.
 * **The calendar draws the past from this record and nothing else**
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
     * Where the line last was when this record was banked — the front itself, since the front is the line. An engine that starts finding it far behind the clock was not running in between: the
     * line is walked there as it would have been (`SchedulerEngine.catchUpAfterNotRunning`).
     */
    val lineMillis: Long = untilMillis,
    /**
     * The break machine at the front ([BreakMachine]) — what the line carries forward: the bars, the break it is in,
     * the user's actions, what the modes left. Null on a record an older build wrote: the machine then starts from what the
     * record holds ([BreakMachine.absorbHistory]).
     */
    val machine: BreakMachine.State? = null,
    /**
     * Where no device of the account was unlocked behind the line ([DeviceAssociation.awayStretches]), as the engine last derived
     * it from the devices' records. Derived, never persisted.
     */
    val away: List<TaskTimeRange> = emptyList(),
    /** What the modes left behind the line, by the switches of the account and [away] ([LineModes.passed]). Derived too. */
    val passed: List<BreakMachine.Rest> = emptyList(),
) {
    /**
     * Where the chip, now at [lineMillis], was asked something [asked] says yes to ([ChipMode]): [passed], what the machine went
     * through since, and — it is moved only where something happens — from there to the line.
     */
    private fun lived(lineMillis: Long, asked: (Int) -> Boolean): List<TaskTimeRange> {
        val open = machine?.takeIf { lineMillis > it.atMillis }?.let { BreakMachine.Rest(it.atMillis, lineMillis, it.baseMode) }
        return (passed + machine?.rests.orEmpty() + listOfNotNull(open)).filter { asked(it.mode) }.map { TaskTimeRange(it.startMillis, it.endMillis) }
    }

    /** [passed] with what the machine went through since it was derived: the machine forgets it as it goes on, the line does not. */
    fun remembering(): FrozenScreenBreaks {
        val since = machine?.rests.orEmpty()
        if (since.isEmpty()) return this
        val all = ArrayList(passed)
        for (r in since) {
            val last = all.lastOrNull()
            val from = maxOf(r.startMillis, last?.endMillis ?: Long.MIN_VALUE)
            if (r.endMillis <= from) continue
            if (last != null && last.endMillis == from && last.mode == r.mode) all[all.size - 1] = last.copy(endMillis = r.endMillis) else all += r.copy(startMillis = from)
        }
        val floor = since.last().endMillis - PASSED_KEPT_MILLIS
        return if (all == passed) this else copy(passed = all.filter { it.endMillis > floor })
    }

    /** Where the modes left no "exhausting the eyes" behind the line at [lineMillis]. */
    fun withoutEyesUpTo(lineMillis: Long): List<TaskTimeRange> = lived(lineMillis, ChipMode::restsEyes)

    /** Where mode "inactivity" left no task behind the line at [lineMillis]. */
    fun withoutTaskUpTo(lineMillis: Long): List<TaskTimeRange> = lived(lineMillis, ChipMode::noTask)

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

        /** How far back what the modes left is remembered with no derive to say it ([remembering]). */
        private const val PASSED_KEPT_MILLIS: Long = 15L * 24L * 60L * 60L * 1000L

        /** How far behind the line a front may be for the machine to continue from it ([continuesAt]). */
        const val STALE_AFTER_MILLIS: Long = 2L * 24L * 60L * 60L * 1000L
    }
}
