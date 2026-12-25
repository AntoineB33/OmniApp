package org.example.project.scheduler.domain

import kotlinx.datetime.TimeZone
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.ruleline.TimedTooSlow
import org.example.project.scheduler.state.SchedulerState

/**
 * **The user's edits of the calendar, read with the rules they wrote** ([UserRules]). `docs/scheduler/
 * scheduler_requirements.md`: *"Where edits contradict each other, directly or through the rules, the newer one wins. An
 * older edit gives way only where, and as long as, it contradicts newer ones"*; *"Edits from the user … win over what is on
 * the line. The fewest older elements are changed"*; *"When a change on the line is due to element rules triggered by a
 * user edit and has no other reasons to be there, then when this reason disappears, the change is removed."*
 *
 * - [against], [take]: which of two of their blocks gives way, for the levels they stand on ([TimelineLevels.settle]);
 * - [workRefused]: what of the work done gives way to them — it is older than any edit;
 * - [laidBehind]: what the rules put behind the chip because of what is there. Ahead of it the plan does all that.
 *
 * The rules about the chip's mode have no part in it: they act where the chip is.
 *
 * Read on [state] as it stands: its blocks, its work, its nights; [frozen], the breaks taken. Throws [TimedTooSlow] where
 * the rules take longer than [within] (R96: the edit is refused).
 */
class RulesOnEdits private constructor(
    private val state: SchedulerState,
    private val nowMillis: Long,
    private val timeZone: TimeZone,
    private val frozen: FrozenScreenBreaks?,
    private val within: kotlin.time.Duration,
) : TimelineLevels.Rules {
    override val reachMillis: Long = UserRules.reachMillis(state)

    private val edits = UserRules.Edits(state, reachMillis, within, ::others)

    override fun start() = edits.start()

    override fun take(block: TaskPanel, shown: List<TaskTimeRange>) = edits.take(shown, itemsOf(block, shown))

    override fun against(block: TaskPanel, shown: List<TaskTimeRange>): List<TaskTimeRange> =
        read(emptyList()) { edits.givesWay(shown) { itemsOf(block, it) } }

    /**
     * The percentages of the user's blocks where they share the width, by what was said of each: as the levels leave them, the
     * rules aside. Two share it where the upper one was set to, where their percentages fit, or where neither was placed last.
     */
    private val shares: Map<List<Any?>, List<WidthShares.Share>> by lazy {
        val blocks = (state.panels + state.hiddenPanels.filterNot { it.record }.map { it.panel }).filter(TimelineLevels::isSingle)
        val sharing = blocks.filter { it.taskId != null && (it.tmShare || it.tmLevel == 0 || it.presence != null) }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
        if (sharing.isEmpty()) return@lazy emptyMap()
        var fresh = 0
        val shown =
            TimelineLevels.settle(
                state.panels, state.hiddenPanels, TreeConstraints.tasksInPeriods(state), state.periodKindConfig, SchedulerDomain.mergeOccupied(sharing),
                allocate = { "share/${fresh++}" },
            ).panels.filter { TimelineLevels.isSingle(it) && it.taskId != null }
        val at = WidthShares.of(shown)
        shown.filter { it.id in at }.groupBy(TimelineLevels::statementOf) { at.getValue(it.id) }.mapValues { (_, spans) -> spans.flatten() }
    }

    /** What [block] is on the line, on [where]. */
    private fun itemsOf(block: TaskPanel, where: List<TaskTimeRange>): List<UserRules.Item> {
        if (where.isEmpty()) return emptyList()
        val shared = if (block.taskId == null) emptyList() else shares[TimelineLevels.statementOf(block)].orEmpty()
        val alone = if (shared.isEmpty()) where else SchedulerDomain.subtractRegions(where, shared.map { it.span })
        val pieces =
            alone.map { block.copy(startEpochMillis = it.startEpochMillis, endEpochMillis = it.endEpochMillis) } +
                shared.flatMap { s ->
                    SchedulerDomain.intersectRegions(where, listOf(s.span))
                        .map { block.copy(startEpochMillis = it.startEpochMillis, endEpochMillis = it.endEpochMillis, presence = s.percentage) }
                }
        val from = where.minOf { it.startEpochMillis }
        return SchedulerDomain.userRulesItems(
            state, pieces, SchedulerDomain.restrictivePeriodsOf(pieces, state.periodKindConfig), from, where.maxOf { it.endEpochMillis }, works = { false },
        )
    }

    /** A stretch of the line as it was last read: [others] and [laidBehind] ask for the same ones in turn. */
    private class Around(val fromMillis: Long, val untilMillis: Long, val panels: List<TaskPanel>)

    private var around: Around? = null

    /**
     * What stands on the line around [fromMillis, untilMillis], every occurrence of what repeats: not what the rules put
     * there, nor what the plan has ahead of the chip, both laid again.
     */
    private fun standing(fromMillis: Long, untilMillis: Long): List<TaskPanel> {
        around?.let { if (it.fromMillis <= fromMillis && untilMillis <= it.untilMillis) return it.panels }
        val from = fromMillis - 2 * MILLIS_PER_DAY
        val until = untilMillis + MILLIS_PER_DAY
        val panels =
            PanelRepeats.expand(state, from, until, timeZone, SchedulerDomain.statedPanels(state)).mapNotNull { p ->
                when {
                    p.endEpochMillis <= from || p.startEpochMillis >= until || SchedulerDomain.isRuleLaid(p) || p.screenBreak -> null
                    !SchedulerDomain.isPlanRun(p) || p.endEpochMillis <= nowMillis -> p
                    p.startEpochMillis < nowMillis -> p.copy(endEpochMillis = nowMillis)
                    else -> null
                }
            }
        around = Around(from, until, panels)
        return panels
    }

    /**
     * What is on [fromMillis, untilMillis] besides the user's blocks that stand once: the nights, what repeats, the breaks taken and
     * the work done, but [without]'s.
     */
    private fun others(fromMillis: Long, untilMillis: Long, without: TaskId?): List<UserRules.Item> {
        val beside = standing(fromMillis, untilMillis).filterNot(TimelineLevels::isSingle)
        return SchedulerDomain.userRulesItems(
            state, beside, SchedulerDomain.periodsStanding(state, beside, fromMillis, untilMillis, nowMillis, timeZone, frozen), fromMillis, untilMillis, frozen,
            livedUntilMillis = minOf(untilMillis, nowMillis), works = { it != without },
        )
    }

    /**
     * Of the work done around [spans] — what is kept hidden ([org.example.project.scheduler.model.HiddenPanel.record])
     * included —, what cannot be with the user's blocks by their rules.
     */
    fun workRefused(spans: List<TaskTimeRange>): Map<TaskId, List<TaskTimeRange>> =
        read(emptyMap()) {
            val out = HashMap<TaskId, List<TaskTimeRange>>()
            val works = UserRules.tasksRead(state).associateWith(::workOf).filterValues { it.isNotEmpty() }
            if (works.isEmpty()) return@read out
            val blocks = state.panels.filter(TimelineLevels::isSingle)
            for (span in SchedulerDomain.mergeOccupied(spans.map { TaskTimeRange(it.startEpochMillis - reachMillis, it.endEpochMillis + reachMillis) })) {
                val near = works.mapValues { (_, work) -> work.filter { meet(it, span) } }.filterValues { it.isNotEmpty() }
                if (near.isEmpty()) continue
                edits.start()
                for (b in blocks) {
                    val on = TaskTimeRange(b.startEpochMillis, b.endEpochMillis)
                    if (meet(on, TaskTimeRange(span.startEpochMillis - reachMillis, span.endEpochMillis + reachMillis))) take(b, listOf(on))
                }
                for ((id, work) in near) {
                    val title = state.tasks[id]?.title ?: continue
                    val gone =
                        edits.givesWay(work, without = id) { where ->
                            where.map { UserRules.Item(title, it.startEpochMillis, it.endEpochMillis, usersEdit = true, taskId = id) }
                        }
                    if (gone.isNotEmpty()) out[id] = SchedulerDomain.mergeOccupied(out[id].orEmpty() + gone)
                }
            }
            out
        }

    /** The work done of [task], hidden or not. */
    private fun workOf(task: TaskId): List<TaskTimeRange> =
        SchedulerDomain.mergeOccupied(
            state.tasks[task]?.record.orEmpty() +
                state.hiddenPanels.filter { it.record && it.panel.taskId == task }.map { TaskTimeRange(it.panel.startEpochMillis, it.panel.endEpochMillis) },
        ).filter { it.endEpochMillis > it.startEpochMillis }

    /** What the rules put on the line around [spans], behind the chip, because of what is there: as blocks of theirs ([SchedulerDomain.isRuleLaid]). */
    fun laidBehind(spans: List<TaskTimeRange>): List<TaskPanel> =
        read(emptyList()) {
            val out = ArrayList<TaskPanel>()
            val started = kotlin.time.TimeSource.Monotonic.markNow()
            for (span in SchedulerDomain.mergeOccupied(spans.map { TaskTimeRange(it.startEpochMillis - reachMillis, minOf(it.endEpochMillis + reachMillis, nowMillis)) }.filter { it.endEpochMillis > it.startEpochMillis })) {
                val from = span.startEpochMillis
                val until = span.endEpochMillis
                val panels = standing(from, until)
                val periods = SchedulerDomain.periodsStanding(state, panels, from, until, nowMillis, timeZone, frozen)
                val items = SchedulerDomain.userRulesItems(state, panels, periods, from, until, frozen, livedUntilMillis = until)
                val left = within - started.elapsedNow()
                if (left <= kotlin.time.Duration.ZERO) throw TimedTooSlow("the user's rules took longer than $within to read behind the chip")
                val asked = UserRules.behind(state, items, from, until, left)
                for (p in asked.firm) out += SchedulerDomain.ruleLaidPanel(p, SchedulerDomain.RULE_PERIOD_ID_PREFIX)
                for (p in asked.brought) out += SchedulerDomain.ruleLaidPanel(p, SchedulerDomain.RULE_COMPANY_ID_PREFIX)
                fun lay(who: Collection<TaskId>, start: Long, end: Long, presence: Double?) {
                    val inPeriods = TreeConstraints.tasksInPeriods(state)
                    val there = periods.filter { it.startMillis < end && start < it.endMillis }
                    val task = who.firstOrNull { id -> there.none { SchedulerDomain.periodRefuses(inPeriods, id, it.kind, state.periodKindConfig) } } ?: who.firstOrNull() ?: return
                    out += SchedulerDomain.ruleLaidRun(task, state.tasks[task]?.title.orEmpty(), start, end, presence)
                }
                for (p in asked.periods) p.only?.let { lay(it.tasks, p.startMillis, p.endMillis, null) }
                for (b in asked.blocks) b.taskId?.let { lay(listOf(it), b.startMillis, b.endMillis, b.presence) }
            }
            out
        }

    /** [what], or [otherwise] where the rules cannot be evaluated on this line (told; no edit fails because of it). */
    private fun <T> read(otherwise: T, what: () -> T): T =
        try {
            what()
        } catch (e: TimedTooSlow) {
            throw e
        } catch (e: IllegalArgumentException) {
            otherwise.also { org.example.project.scheduler.platform.Diagnostics.log("user rules: not evaluated on these edits: ${e.message}") }
        } catch (e: IllegalStateException) {
            otherwise.also { org.example.project.scheduler.platform.Diagnostics.log("user rules: not evaluated on these edits: ${e.message}") }
        }

    companion object {
        private const val MILLIS_PER_DAY: Long = 24L * 60 * 60 * 1000

        /**
         * What the constraints say of [state]'s blocks (`docs/scheduler/scheduler_requirements.md`), but the blocks themselves: the
         * rules the user wrote and what they name of [tasks], the ones that have a block, the periods those may be in, what a kind
         * of period brings.
         */
        fun constraintsOn(state: SchedulerState, tasks: Set<TaskId>): List<Any?> {
            val inPeriods = TreeConstraints.tasksInPeriods(state)
            return listOf(
                UserRules.rulesOfTheLine(state), UserRules.namesOn(state, tasks), tasks.associateWith { inPeriods[it]?.resilience }, state.periodCombinations, state.periodKindStyles,
            )
        }

        private fun meet(a: TaskTimeRange, b: TaskTimeRange) = a.startEpochMillis <= b.endEpochMillis && b.startEpochMillis <= a.endEpochMillis

        /** Where the line is not the same on [before] and [after]: what stands there and the work done, the generated script's runs and periods aside. */
        fun changedBetween(before: SchedulerState, after: SchedulerState, nowMillis: Long, timeZone: TimeZone = TimeZone.currentSystemDefault()): List<TaskTimeRange> {
            val out = ArrayList<TaskTimeRange>()
            if (before.panels !== after.panels || before.hiddenPanels !== after.hiddenPanels) {
                fun stands(p: TaskPanel) =
                    !p.chore && !p.screenBreak && !SchedulerDomain.isPlanRun(p) && !SchedulerDomain.isRuleLaid(p) && p.endEpochMillis > p.startEpochMillis
                fun said(p: TaskPanel) =
                    listOf(p.startEpochMillis, p.endEpochMillis, p.taskId, p.restrictiveKind, p.presence, p.layoutWeight, p.tmShare, SchedulerDomain.isPinnedByUser(p))
                // (an occurrence of what repeats, as far behind the chip as [PATTERN_READ_MILLIS], is one more of them)
                fun standing(state: SchedulerState) =
                    PanelRepeats.expand(state, nowMillis - PATTERN_READ_MILLIS, nowMillis, timeZone).filter(::stands).associateBy { it.id }
                val was = standing(before)
                val now = standing(after)
                for (id in was.keys + now.keys) {
                    val a = was[id]
                    val b = now[id]
                    if (a != null && b != null && (a === b || said(a) == said(b))) continue
                    for (p in listOfNotNull(a, b)) out += TaskTimeRange(p.startEpochMillis, p.endEpochMillis)
                }
            }
            if (before.tasks !== after.tasks) {
                for (id in before.tasks.keys + after.tasks.keys) {
                    val a = before.tasks[id]?.record.orEmpty()
                    val b = after.tasks[id]?.record.orEmpty()
                    if (a !== b && a != b) out += SchedulerDomain.subtractRegions(a, b) + SchedulerDomain.subtractRegions(b, a)
                }
            }
            return SchedulerDomain.mergeOccupied(out)
        }

        /** How far behind the chip a pattern the user changes is read again. */
        private const val PATTERN_READ_MILLIS: Long = 7 * MILLIS_PER_DAY

        /**
         * What the rules put behind the chip on [after], another device's line, where it is not [before]'s: neither that
         * device's periods nor the reading of them is on the wire. [after]'s panels, over the last week.
         */
        fun laidAfterPull(before: SchedulerState, after: SchedulerState, nowMillis: Long): List<TaskPanel> {
            val was = of(before, nowMillis, frozen = null) ?: return after.panels
            val now = of(after, nowMillis, frozen = null) ?: return after.panels
            val from = nowMillis - PATTERN_READ_MILLIS
            val windows =
                changedBetween(before, after, nowMillis).filter { it.endEpochMillis > from && it.startEpochMillis - now.reachMillis < nowMillis }
                    .map { TaskTimeRange(maxOf(it.startEpochMillis, from), it.endEpochMillis) }
            if (windows.isEmpty()) return after.panels
            return try {
                val laid = SchedulerDomain.withRuleLaidBehind(after.panels, was.laidBehind(windows), now.laidBehind(windows))
                SchedulerDomain.withRuleLaidUnderEdits(after, laid, windows)
            } catch (e: TimedTooSlow) {
                org.example.project.scheduler.platform.Diagnostics.log("user rules: ${e.message}: what they put behind the chip is left as it was")
                after.panels
            }
        }

        /**
         * [after]'s panels — [before] without some of what was done — less what the rules put on [laid], places of theirs behind
         * the chip, because of it.
         */
        fun laidWithout(
            before: SchedulerState, after: SchedulerState, laid: List<TaskTimeRange>, nowMillis: Long, frozen: FrozenScreenBreaks?, within: kotlin.time.Duration,
        ): List<TaskPanel> {
            val was = of(before, nowMillis, frozen, within = within) ?: return after.panels
            val now = of(after, nowMillis, frozen, within = within) ?: return after.panels
            return SchedulerDomain.withRuleLaidBehind(after.panels, was.laidBehind(laid), now.laidBehind(laid))
        }

        /** The reading of [state]; null where its rules say nothing of the line. */
        fun of(
            state: SchedulerState, nowMillis: Long, frozen: FrozenScreenBreaks?, timeZone: TimeZone = TimeZone.currentSystemDefault(),
            within: kotlin.time.Duration = SchedulerDomain.EDIT_RULES_BUDGET,
        ): RulesOnEdits? =
            if (!UserRules.readTheLine(state)) null
            else try {
                RulesOnEdits(state, nowMillis, timeZone, frozen, within)
            } catch (e: IllegalArgumentException) {
                null
            }
    }
}
