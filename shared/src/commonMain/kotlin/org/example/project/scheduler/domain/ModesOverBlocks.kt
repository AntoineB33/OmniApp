package org.example.project.scheduler.domain

import kotlinx.datetime.TimeZone
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.ruleline.TimedTooSlow
import org.example.project.scheduler.state.SchedulerState

/**
 * *"Mode rules win over user edits"* (`docs/scheduler/scheduler requirements.md`), and act *"only … at the position of the chip"*: which
 * of the user's blocks at the chip its mode refuses. What refuses one is laid over it as the period a removal leaves, "no B", from the
 * chip to the block's end ([idOf]), and cut where the mode ends: so the block is as it was ahead of the chip before it is reached, and
 * from where the mode ended. Meanwhile the calendar has the block ahead of the chip ([asSeen]): *"the now line slowly eats the block
 * while going forward"* (`docs/scheduler/calendar requirements.md`).
 */
object ModesOverBlocks {
    private const val ID_PREFIX = "mode/"

    fun idOf(atMillis: Long, kind: String): String = "$ID_PREFIX$atMillis/$kind"

    /** Whether [panel] is, or is a piece of, what a mode laid over a block of the user's. */
    fun isLaid(panel: TaskPanel): Boolean = panel.tmBlockId.startsWith(ID_PREFIX)

    /** What a mode laid that goes on past [atMillis], shown or hidden. */
    fun openAt(state: SchedulerState, atMillis: Long): List<TaskPanel> =
        (state.panels + state.hiddenPanels.filterNot { it.record }.map { it.panel }).filter { isLaid(it) && it.endEpochMillis > atMillis }

    /** Whether a mode could refuse a block of the user's: a rule of theirs reads the mode, or they placed a break. */
    fun concerns(state: SchedulerState): Boolean =
        UserRules.readTheMode(state) || LineMode.Inactivity in state.modeSwitches.map { it.mode } || SchedulerDomain.lessIntensiveTasks(state).isNotEmpty() ||
            state.panels.any(::isPlacedBreak) || state.hiddenPanels.any { !it.record && (isPlacedBreak(it.panel) || isLaid(it.panel)) } ||
            state.panels.any(::isLaid)

    private fun isPlacedBreak(p: TaskPanel) = p.isRestrictivePeriod && !p.conductedBreak && !p.screenBreak && p.restrictiveKind in PeriodKinds.BREAK_KINDS && SchedulerDomain.isUsersEdit(p)

    private fun isBlock(p: TaskPanel) =
        SchedulerDomain.isUsersEdit(p) && !p.conductedBreak && !isLaid(p) && !(p.isRestrictivePeriod && PeriodKinds.isRemovalKind(p.restrictiveKind))

    /** The user's blocks that show at [atMillis], each occurrence of what repeats one of them. */
    private fun shownAt(state: SchedulerState, atMillis: Long, timeZone: TimeZone): List<TaskPanel> =
        PanelRepeats.expand(state, atMillis, atMillis + 1, timeZone).filter { isBlock(it) && it.startEpochMillis <= atMillis && atMillis < it.endEpochMillis }

    /**
     * What the user said of the blocks there are at [atMillis], under a mode's or not: while it is the same, and the mode and the rules
     * are, so is the answer. What another device laid there is no reason to look again: two that do not see the same locks would lay
     * and cut in turn for ever.
     */
    fun saidAt(state: SchedulerState, atMillis: Long, timeZone: TimeZone): Set<List<Any?>> {
        val without = state.panels.filterNot { isLaid(it) } + state.hiddenPanels.filter { !it.record && !isLaid(it.panel) }.map { it.panel }
        return without.flatMap { p -> if (p.repeat == null) listOf(p) else PanelRepeats.occurrences(p, atMillis, atMillis + 1, timeZone, first = 0) }
            .filter { isBlock(it) && it.startEpochMillis <= atMillis && atMillis < it.endEpochMillis }
            .mapTo(HashSet()) { TimelineLevels.placingOf(it) + listOf(it.saidAtMillis, it.presence, it.taskId?.let { id -> state.tasks[id]?.resilience }) }
    }

    /** Where a block of the user's begins in `(afterMillis, untilMillis]`, in order. */
    fun startsIn(state: SchedulerState, afterMillis: Long, untilMillis: Long, timeZone: TimeZone): List<Long> =
        if (untilMillis <= afterMillis) emptyList()
        else PanelRepeats.expand(state, afterMillis, untilMillis + 1, timeZone)
            .filter { isBlock(it) && it.startEpochMillis > afterMillis && it.startEpochMillis <= untilMillis }.map { it.startEpochMillis }.distinct().sorted()

    /**
     * The user's blocks at the chip, at [atMillis], that [mode] refuses, on [state], where none is under what a mode laid: a break
     * one of the default modes keeps out, and what the mode rules the user wrote cannot be with. Of two of these that cannot, the
     * older one alone gives way if that is enough.
     */
    fun refusedAt(state: SchedulerState, atMillis: Long, mode: Int, frozen: FrozenScreenBreaks?, timeZone: TimeZone): List<TaskPanel> {
        val there = shownAt(state, atMillis, timeZone)
        if (there.isEmpty()) return emptyList()
        val less = SchedulerDomain.lessIntensiveTasks(state)
        val byMode = there.filter { p ->
            if (isPlacedBreak(p)) SchedulerDomain.breakLabelOfKind(p.restrictiveKind)?.let { ChipMode.refuses(mode, it) } == true
            else p.taskId != null && !p.chore && !p.isRestrictivePeriod &&
                (ChipMode.noTask(mode) || less.isNotEmpty() && ChipMode.usesEyes(mode) && ChipMode.lessIntensive(mode) != (p.taskId in less))
        }
        if (!UserRules.readTheMode(state)) return byMode
        val from = atMillis - READ_BEHIND_MILLIS
        val until = atMillis + READ_AHEAD_MILLIS
        val around =
            PanelRepeats.expand(state, from, until, timeZone, SchedulerDomain.statedPanels(state))
                .filter { it.startEpochMillis < until && from < it.endEpochMillis && !it.screenBreak && it.id !in byMode.mapTo(HashSet()) { b -> b.id } }
                .filterNot { SchedulerDomain.isScheduledRun(it) && it.endEpochMillis > atMillis || SchedulerDomain.isRuleLaid(it) && it.endEpochMillis > atMillis }
        val order = TimelineLevels.Order(state.panels, state.hiddenPanels)
        val rest = (there - byMode.toSet()).sortedByDescending { order.newest(it) }
        val ids = rest.mapTo(HashSet()) { it.id }
        fun items(kept: List<TaskPanel>): List<UserRules.Item> {
            val panels = around.filterNot { it.id in ids } + kept
            return SchedulerDomain.userRulesItems(
                state, panels, SchedulerDomain.periodsStanding(state, panels, atMillis, until, atMillis, timeZone, frozen), atMillis, until, frozen,
            )
        }
        val on = LineModes.onAt(state.modeSwitches, atMillis)
        val refused =
            try {
                UserRules.refusedByTheMode(state, rest, ::items, atMillis, until, mode, on, SchedulerDomain.EDIT_RULES_WORK)
            } catch (e: TimedTooSlow) {
                org.example.project.scheduler.platform.Diagnostics.log("user rules: ${e.message}: the blocks at the chip stay")
                emptyList()
            }
        return byMode + refused
    }

    /** What the mode rules are read on: what is at the chip, and enough before it for a left side that asks how long something was. */
    private const val READ_BEHIND_MILLIS: Long = 24L * 60 * 60 * 1000
    private const val READ_AHEAD_MILLIS: Long = 1_000L

    /** What a mode lays over [blocks] at [atMillis]: the kind of each period, and where. */
    fun over(blocks: List<TaskPanel>, atMillis: Long): Map<String, TaskTimeRange> =
        blocks.groupBy { it.taskId?.takeIf { _ -> !it.isRestrictivePeriod }?.let(PeriodKinds::noTaskKind) ?: PeriodKinds.noPeriodKind(it.restrictiveKind) }
            .mapValues { (_, of) -> TaskTimeRange(atMillis, of.maxOf { it.endEpochMillis }) }

    /** A piece of a block that goes on ahead of the chip under a mode, where the piece behind it has its name. */
    private const val AHEAD_SUFFIX = "/ahead"

    /** The block [id] names on the calendar ([asSeen]). */
    fun nameOf(id: String): String = id.removeSuffix(AHEAD_SUFFIX)

    /**
     * [drawn], the blocks of [state] over `[fromMillis, untilMillis)`, as they are with the chip at [nowMillis]: what a mode laid stops
     * there, and the block it is over goes on after it. [without]: [state] with what the modes laid cut at the chip or behind it.
     */
    fun asSeen(state: SchedulerState, drawn: List<TaskPanel>, without: SchedulerState, nowMillis: Long, fromMillis: Long, untilMillis: Long, timeZone: TimeZone): List<TaskPanel> {
        val open = drawn.filter { isLaid(it) && it.startEpochMillis <= nowMillis && it.endEpochMillis > nowMillis }
        if (open.isEmpty()) return drawn
        val until = open.maxOf { it.endEpochMillis }
        val there = drawn.filter(::isBlock)
        val names = there.mapTo(HashSet()) { it.id }
        val spans = there.mapTo(HashSet()) { Triple(it.id, it.startEpochMillis, it.endEpochMillis) }
        val back =
            PanelRepeats.expand(without, fromMillis, untilMillis, timeZone)
                .filter { isBlock(it) && it.endEpochMillis > nowMillis && it.startEpochMillis < until && Triple(it.id, it.startEpochMillis, it.endEpochMillis) !in spans }
                .map { it.copy(id = if (it.id in names) it.id + AHEAD_SUFFIX else it.id, startEpochMillis = maxOf(it.startEpochMillis, nowMillis)) }
        val (periods, tasks) = back.partition { it.isRestrictivePeriod }
        val taken = SchedulerDomain.mergeOccupied(tasks.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })
        val shown = drawn.mapNotNull { p ->
            if (p !in open) p else p.copy(endEpochMillis = nowMillis).takeIf { it.endEpochMillis > it.startEpochMillis }
        }
        // (what was planned in its place, as if it were gone, is not ahead of the chip either: it comes with it)
        return SchedulerDomain.atLine(shown, periods, nowMillis, state.tasks, state.periodKindConfig).flatMap { p ->
            if (!SchedulerDomain.isScheduledRun(p)) listOf(p)
            else SchedulerDomain.subtractRegions(listOf(TaskTimeRange(p.startEpochMillis, p.endEpochMillis)), taken).mapIndexed { i, r ->
                if (r.startEpochMillis == p.startEpochMillis && r.endEpochMillis == p.endEpochMillis) p
                else p.copy(id = if (i == 0) p.id else "${p.id}$AHEAD_SUFFIX$i", startEpochMillis = r.startEpochMillis, endEpochMillis = r.endEpochMillis)
            }
        } + back
    }
}
