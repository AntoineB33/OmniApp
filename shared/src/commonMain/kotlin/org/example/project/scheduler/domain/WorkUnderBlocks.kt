package org.example.project.scheduler.domain

import kotlinx.datetime.TimeZone
import org.example.project.scheduler.model.HiddenPanel
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerState

/** The work done ([Task.record]) under what the user laid over it: hidden while it stands there, never lost. */
object WorkUnderBlocks {
    /** [panels], [state]'s or what an edit makes of them, with the occurrences of what repeats [around] the stretches asked about ([PanelRepeats.expand]). */
    fun standing(state: SchedulerState, panels: List<TaskPanel>, around: List<TaskTimeRange>): List<TaskPanel> =
        if (around.isEmpty()) panels
        else PanelRepeats.expand(state, around.minOf { it.startEpochMillis }, around.maxOf { it.endEpochMillis }, TimeZone.currentSystemDefault(), panels)

    /**
     * What of [panels], as [standing] gives them, keeps work out of where it stands: the user's periods and blocks, each occurrence of
     * what repeats as one, and what their rules put there.
     */
    class Over(private val state: SchedulerState, panels: List<TaskPanel>) {
        internal val stated: List<TaskPanel> =
            SchedulerDomain.afterCrossings(
                panels.filter { it.isRestrictivePeriod && (SchedulerDomain.isUserPlaced(it) || PanelRepeats.isOccurrence(it)) && it.endEpochMillis > it.startEpochMillis },
                state.periodCrossings, state.periodKindConfig,
            )

        // (what the rules put there with a run says nothing against that run's work)
        private val periods = stated + panels.filter { it.isRestrictivePeriod && SchedulerDomain.isRuleLaid(it) && !SchedulerDomain.isBroughtByRules(it) }

        internal val blocks: List<TaskPanel> =
            panels.filter { p ->
                p.taskId != null && !p.chore && !p.isRestrictivePeriod && SchedulerDomain.takesTheWidth(p) &&
                    (TimelineLevels.participates(p) || PanelRepeats.isOccurrence(p) || SchedulerDomain.isRuleLaid(p))
            }

        /** A task that needs its parents is under a removal of theirs too ([TreeConstraints.refusalsUnder]). */
        internal val gone: List<RestrictivePeriod> by lazy {
            TreeConstraints.refusalsUnder(
                state, periods.filter { PeriodKinds.refusedTaskOf(it.restrictiveKind) != null }.map { RestrictivePeriod(it.startEpochMillis, it.endEpochMillis, it.restrictiveKind) },
            )
        }

        internal fun together(block: TaskPanel, task: TaskId): Boolean = block.taskId != task && !TreeConstraints.apart(state, block.taskId, task)

        /** Where the work of [task] cannot be, around [span]. */
        fun keepOut(task: Task, span: TaskTimeRange): List<TaskTimeRange> =
            periods.filter { SchedulerDomain.periodRefuses(task, it.restrictiveKind, state.periodKindConfig) }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) } +
                gone.filter { task.id in it.without }.map { TaskTimeRange(it.startMillis, it.endMillis) } +
                blocks.filter { it.startEpochMillis < span.endEpochMillis && span.startEpochMillis < it.endEpochMillis && !together(it, task.id) }
                    .map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
    }

    /** [record] with [range] of it given back: joined to what it was cut from, and to nothing else. */
    internal fun givenBack(record: List<TaskTimeRange>, range: TaskTimeRange): List<TaskTimeRange> {
        val touching = record.filter { it.endEpochMillis == range.startEpochMillis || it.startEpochMillis == range.endEpochMillis }
        val whole =
            TaskTimeRange(
                minOf(range.startEpochMillis, touching.minOfOrNull { it.startEpochMillis } ?: range.startEpochMillis),
                maxOf(range.endEpochMillis, touching.maxOfOrNull { it.endEpochMillis } ?: range.endEpochMillis),
            )
        return (SchedulerDomain.subtractRegions(record, listOf(whole)) + whole).sortedBy { it.startEpochMillis }
    }

    /**
     * *"The schedule at t < now line never changes"*, with
     * `docs/scheduler_input_requirements.md` § tm_levels: **the work banked under a period the user laid over the
     * past is HIDDEN, never stripped.** A record is a claim that the task ran there and the period is the statement
     * that it could not have ([periodRefuses], the override rule's one question) — so while the period stands the
     * work is on the level under it ([HiddenPanel.record]) and out of the task's record, and it is back in the record,
     * as it was, wherever the period no longer stands. Over [windows], the stretches a calendar edit touched.
     *
     * The periods are read as the line left them ([SchedulerDomain.afterCrossings]): what an older build's line crossed of a
     * period is not the period's any more, so work banked there is not under it.
     *
     * The banked screen breaks [banked] stand over work the same way (2026-12-04, `docs/scheduler/`): one the user
     * dragged over recorded work hides what it refuses ([SchedulerDomain.breakRefusedRanges]), and dragged away again
     * gives it back. Until then that work was deleted, and the place a break left was filled from its edges.
     *
     * So does a task's block the user placed (2026-12-23, `docs/general/default behaviors.md`: *"a sibling of T that is not a
     * descendant or an ascendant of T can't overlap with T"*; `docs/scheduler/scheduler_requirements.md`: *"Edits from the user
     * … win over what is on the line"*), over the work of a task that cannot be there with it and over its own, which it says
     * already; one that shares the width leaves it. And so do the user's rules: [refused], what they keep of each task's work
     * out because of what is there; [fresh], the part of it the edit brings; [laidByRules], what it makes them put there.
     */
    fun settled(
        state: SchedulerState,
        panels: List<TaskPanel>,
        windows: List<TaskTimeRange>,
        banked: List<BankedBreak> = emptyList(),
        refused: Map<TaskId, List<TaskTimeRange>> = emptyMap(),
        fresh: Map<TaskId, List<TaskTimeRange>> = emptyMap(),
        laidByRules: List<TaskPanel> = emptyList(),
    ): SchedulerState {
        val reach = SchedulerDomain.mergeOccupied(windows)
        fun inReach(start: Long, end: Long) = reach.any { start < it.endEpochMillis && it.startEpochMillis < end }
        val standing = Over(state, standing(state, panels, reach))
        val stated = standing.stated
        val blocks = standing.blocks
        val works = state.hiddenPanels.filter { it.record && inReach(it.panel.startEpochMillis, it.panel.endEpochMillis) }
        val laid = (stated + laidByRules.filter { it.isRestrictivePeriod && !SchedulerDomain.isBroughtByRules(it) }).filter { inReach(it.startEpochMillis, it.endEpochMillis) }
        val over = blocks.filter { inReach(it.startEpochMillis, it.endEpochMillis) && (!SchedulerDomain.isRuleLaid(it) || it in laidByRules) }
        val breaks = banked.filter { it.endMillis > it.startMillis }
        val breaksInReach = breaks.filter { inReach(it.startMillis, it.endMillis) }
        if (works.isEmpty() && laid.isEmpty() && over.isEmpty() && breaksInReach.isEmpty() && fresh.values.all { it.isEmpty() }) return state
        val gone = standing.gone
        var working = state
        var tasks = state.tasks
        fun freshId(): String {
            val (id, next) = working.allocatePanelId()
            working = next
            return id
        }
        // Given back: the part of a hidden stretch no period refusing its task stands over any more.
        var hidden = state.hiddenPanels
        if (works.isNotEmpty()) {
            val kept = ArrayList<HiddenPanel>(hidden.size)
            for (h in hidden) {
                val task = h.panel.taskId?.let { tasks[it] }
                if (!h.record || task == null || !inReach(h.panel.startEpochMillis, h.panel.endEpochMillis)) {
                    kept += h
                    continue
                }
                val span = listOf(TaskTimeRange(h.panel.startEpochMillis, h.panel.endEpochMillis))
                fun meets(start: Long, end: Long) = start < h.panel.endEpochMillis && h.panel.startEpochMillis < end
                val covering =
                    standing.keepOut(task, span.single()) +
                        breaks.filter { meets(it.startMillis, it.endMillis) }.flatMap { SchedulerDomain.breakRefusedRanges(it, task, state.periodKindConfig) } +
                        refused[task.id].orEmpty()
                val free = SchedulerDomain.subtractRegions(span, covering)
                if (free.isEmpty()) {
                    kept += h
                    continue
                }
                var record = task.record
                for (range in free) record = givenBack(record, range)
                tasks = tasks + (task.id to task.copy(record = record))
                SchedulerDomain.intersectRegions(span, covering).forEachIndexed { i, still ->
                    val piece = h.panel.copy(startEpochMillis = still.startEpochMillis, endEpochMillis = still.endEpochMillis)
                    kept += HiddenPanel(if (i == 0) piece else piece.copy(id = freshId()), record = true)
                }
            }
            hidden = kept
        }
        /** Hides the work of each task on what [startMillis, endMillis] refuses it. */
        fun hide(startMillis: Long, endMillis: Long, refusedTo: (Task) -> List<TaskTimeRange>) {
            for ((id, task) in tasks) {
                if (task.record.none { it.startEpochMillis < endMillis && startMillis < it.endEpochMillis }) continue
                val away = refusedTo(task)
                val cut = SchedulerDomain.intersectRegions(task.record, away)
                if (cut.isEmpty()) continue
                tasks = tasks + (id to task.copy(record = SchedulerDomain.subtractRegions(task.record, away)))
                for (range in cut) {
                    val piece = TaskPanel(id = "", taskId = id, title = task.title, startEpochMillis = range.startEpochMillis, endEpochMillis = range.endEpochMillis)
                    hidden = hidden + HiddenPanel(piece.copy(id = freshId()), record = true)
                }
            }
        }
        // Hidden: the work a period in reach stands over and refuses, that of the tasks that go with the one it removes, and what
        // a block of another task stands over.
        for (p in laid) {
            hide(p.startEpochMillis, p.endEpochMillis) {
                if (SchedulerDomain.periodRefuses(it, p.restrictiveKind, state.periodKindConfig)) listOf(TaskTimeRange(p.startEpochMillis, p.endEpochMillis)) else emptyList()
            }
        }
        for (g in gone) if (inReach(g.startMillis, g.endMillis)) hide(g.startMillis, g.endMillis) { if (it.id in g.without) listOf(TaskTimeRange(g.startMillis, g.endMillis)) else emptyList() }
        for (b in over) {
            hide(b.startEpochMillis, b.endEpochMillis) { if (standing.together(b, it.id)) emptyList() else listOf(TaskTimeRange(b.startEpochMillis, b.endEpochMillis)) }
        }
        // Hidden too: the work a banked break in reach stands over and refuses.
        for (b in breaksInReach) hide(b.startMillis, b.endMillis) { SchedulerDomain.breakRefusedRanges(b, it, state.periodKindConfig) }
        for ((id, spans) in fresh) for (span in spans) hide(span.startEpochMillis, span.endEpochMillis) { if (it.id == id) listOf(span) else emptyList() }
        return if (tasks === state.tasks && hidden === state.hiddenPanels) state else working.copy(tasks = tasks, hiddenPanels = hidden)
    }
}
