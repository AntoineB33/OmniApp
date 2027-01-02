package org.example.project.scheduler.state

import org.example.project.scheduler.domain.AlarmDomain
import org.example.project.scheduler.domain.CalendarElements
import org.example.project.scheduler.domain.CategoryRules
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.EditRefusal
import org.example.project.scheduler.domain.GeneratedScript
import org.example.project.scheduler.domain.LineMode
import org.example.project.scheduler.domain.LineModes
import org.example.project.scheduler.domain.ScriptEdit
import org.example.project.scheduler.domain.ScriptOfPlan
import org.example.project.scheduler.domain.ScriptRefused
import org.example.project.scheduler.domain.TimerDomain
import org.example.project.scheduler.domain.ChronoDomain
import org.example.project.scheduler.domain.TaskPathsDomain
import org.example.project.scheduler.domain.RelativePriorityDomain
import org.example.project.scheduler.domain.PeriodDrawing
import org.example.project.scheduler.domain.PeriodKindStyle
import org.example.project.scheduler.domain.PeriodKindConfig
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.NewElementDefaults
import org.example.project.scheduler.domain.PanelRepeats
import org.example.project.scheduler.domain.RulesOnEdits
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TimelineLevels
import org.example.project.scheduler.domain.WorkUnderBlocks
import org.example.project.scheduler.domain.TaskLanes
import org.example.project.scheduler.domain.TreeConstraints
import org.example.project.scheduler.model.HiddenPanel
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SchedulerRunRules
import org.example.project.scheduler.domain.PlanAbandoned
import org.example.project.scheduler.domain.SearchBudget
import org.example.project.scheduler.domain.SearchReport
import org.example.project.scheduler.model.RulePlacement
import org.example.project.scheduler.domain.TaskRelationsDomain
import org.example.project.scheduler.model.Category
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.model.CategoryRule
import org.example.project.scheduler.model.ScheduleCycle
import org.example.project.scheduler.model.Cell
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.CellList
import org.example.project.scheduler.model.CellListId
import org.example.project.scheduler.model.ForcedTaskStart
import org.example.project.scheduler.model.ForcedTaskSwitch
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.PriorityWeightPin
import org.example.project.scheduler.model.RelativePriorityPinKey
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.platform.GlobalShortcut
import org.example.project.scheduler.platform.GlobalShortcutBindings
import org.example.project.scheduler.platform.ShortcutBinding
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskRelationKey
import org.example.project.scheduler.model.TaskRelationMark
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.model.TaskTreeId
import org.example.project.time.AppClock
import org.example.project.time.SystemAppClock
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

object SchedulerReducer {
    /**
     * PRD §6: source of the wall-clock instant stamped on every committed History Unit. Defaults to the
     * real clock; the app shell can point it at its [AppClock] (e.g. the accelerated [SimAppClock]) so
     * recorded timestamps follow the same time the rest of the app sees.
     */
    var clock: AppClock = SystemAppClock

    /**
     * Whether changes are currently being made under the debug time-simulation clock (diverged from
     * real time). The app shell injects a live predicate (clock-divergence check); every History Unit
     * committed while this returns `true` is flagged [HistoryUnit.debugTainted] and reverted at the
     * next app start. Defaults to `{ false }` (production / tests) so nothing is ever tainted.
     */
    var debugTainting: () -> Boolean = { false }

    /**
     * PRD §6: whether this reducer stamps each History Unit with **the window it was made in**
     * ([HistoryUnit.window]) — which is [SchedulerState.focusedWindow], the one answer to "where is the user"
     * now that every window claims the focus (it used to be a second, Compose-side answer beside the focus).
     *
     * Off by default: a shell with no windows (a headless host, a test) stamps nothing, and such a unit answers
     * only to the History window's "All windows". `App.kt` turns it on.
     */
    var stampsWindow: Boolean = false

    /**
     * `docs/invariants/persistence.md` § *One history, per-device undo*: this device's id, stamped on every unit it
     * commits ([HistoryUnit.deviceId]) — the account's devices share one history, and undo/redo walk only the units
     * of the device they are pressed on. The ViewModel injects the sync device id; the default names one device,
     * which is every test and every build without sync.
     */
    var deviceId: () -> String = { LOCAL_DEVICE_ID }

    /** The device id of a build without sync. */
    const val LOCAL_DEVICE_ID: String = "local"

    /**
     * How far the clock the devices of the account date their edits by — the server's, as a synced row is dated — is from this
     * device's [clock]. The ViewModel injects it; 0 in every test and every build without sync.
     */
    var accountClockOffsetMillis: () -> Long = { 0L }

    /**
     * **When an edit of the calendar made on [state] is made** ([TaskPanel.statedAtMillis]): what says which of two edits, made on
     * two devices, is the newer (`docs/scheduler/scheduler requirements.md`: *"Where edits contradict each other … the newer one
     * wins"*). By the account's clock, and after those the history made at this very instant.
     */
    private fun editDate(state: SchedulerState): Long = clock.nowMillis().let { now -> now + accountClockOffsetMillis() + chronoAt(state, now) }

    /**
     * The number of the next of the changes made at [now] ([HistoryUnit.chronoId]): after the last of them, not their count — one
     * dropped in the same instant leaves its number unused.
     */
    private fun chronoAt(state: SchedulerState, now: Long): Long =
        state.histories.all().maxOf { (_, history) -> history.units.maxOfOrNull { if (it.timeMillis == now) it.chronoId else -1L } ?: -1L } + 1

    /**
     * PRD §6/§9: where a run of the scheduler is recorded ([SchedulerRunEntry] — the
     * [HistorySource.SchedulerEngine] rows of the History window), including the set of rules it ran.
     *
     * An OUTPUT seam, unlike the input seams above, because this is the only place the rules exist: they are
     * built inside [SchedulerDomain.fillSchedule], and only the two plan reductions here call it for the
     * plan the app keeps. The ViewModel owns the (RAM-only, capped) list; the default `{}` means a shell
     * that does not want the diagnostic pays nothing, since `fillSchedule` only renders the rules when a
     * sink asks for them.
     */
    var recordSchedulerRun: (SchedulerRunEntry) -> Unit = {}

    /**
     * `docs/invariants/scheduler.md` § *Progressive Calculation*: what the search of the last plan reduction did
     * ([SearchReport]) and the score it reached — read by the engine to stop granting search time a stage cannot use,
     * and to publish the score beside the rules (§ *One device plans*). An output seam, like [recordSchedulerRun].
     */
    var planSearchSink: (SearchReport, Double?) -> Unit = { _, _ -> }

    /**
     * **Whether the plan reduction of this GENERATION has been superseded** — the user's rule: *"if the
     * scheduler was already running, then it stops abruptly and runs again with the new data"*.
     *
     * A fill is tens of milliseconds to seconds of straight-line CPU, so cancelling the coroutine around it
     * cannot stop it: it would run to the end and publish an answer about data nobody holds any more (and,
     * worse, lose the compare-and-set and start over). The engine stamps every re-plan it asks for with a
     * generation and answers here whether that generation is still the current one; the fill asks at every
     * checkpoint it already has ([SearchBudget.checkAbandoned]) and unwinds where it stands.
     *
     * Generation `0` is *"nobody can supersede this"* — the in-reducer re-plans that answer a press
     * (`ForceTaskStart`, `ForceTaskSwitch`, a sleep edit) must land in the state before the press returns, so
     * they are never abandoned. The default never abandons anything, which is every test and every shell
     * without an engine.
     */
    var planAbandoned: (Long) -> Boolean = { false }

    /**
     * **What is asked of the chip where it is** ([org.example.project.scheduler.domain.ChipMode]), which the engine reads off the
     * devices and the user's modes ([SchedulerDomain.tpMode]).
     */
    var tpMode: () -> Int = { DynamicPeriods.MODE_AT_SCREEN }

    /**
     * **the screen breaks the line has already banked**
     * ([org.example.project.scheduler.domain.FrozenScreenBreaks]) — every fill places the three continuing from
     * them, so nothing a fill does can move a break behind the line. The engine owns the record (it banks it as the
     * line advances, `SchedulerEngine`), exactly as it owns [noScreenEvidence] — and carries the break machine at its
     * front ([org.example.project.scheduler.domain.BreakMachine]). The default is none: a shell with no engine starts
     * the machine rested at the line.
     */
    var frozenScreenBreaks: () -> org.example.project.scheduler.domain.FrozenScreenBreaks? = { null }

    /**
     * PRD §9: the instant every refill materializes the work plan out to, given `now` — **$t_{goal}$**
     * ([SchedulerDomain.scheduleHorizonEndMillis]): `now + 168 h` (user rule 2026-11-18). The engine injects it.
     *
     * **The default is the seam UNSET, not the goal**: twenty minutes, so a test reducing without an engine does not
     * plan a week at every fill. Every host installs the provider at start; tests that want a longer goal set it
     * themselves (`CalendarHorizonFixture`).
     */
    var scheduleHorizonEndMillis: (Long) -> Long = { it + 2 * SchedulerDomain.SCHEDULE_GOAL_FLOOR_MILLIS }

    /**
     * How far a run's fills may search the rules before they settle into a repetition, given `now`
     * ([SchedulerDomain.fillSchedule] `repeatBeyondMillis`): a week, unless the engine's runs go further
     * (`docs/scheduler_score.md` § *How far a run goes*), in which case the engine injects its ceiling.
     */
    var repeatBeyondMillis: (Long) -> Long = { it + SchedulerDomain.SCHEDULE_HORIZON_MILLIS }

    /**
     * Who installed the input seams above, or null: the [org.example.project.scheduler.engine.SchedulerEngine]
     * whose `start` set them last. They are process-wide, so a seam that outlived its engine is read by whoever
     * reduces next — a dead engine's mode, live pause or horizon planted into a plan nobody asked it about (a test
     * class run after an engine test in the same JVM planned without its 20 s look-aways, 2026-11-15).
     */
    private var engineSeamsOwner: Any? = null

    /** [owner] installs the engine seams: called by the engine before it sets them. */
    fun claimEngineSeams(owner: Any) {
        engineSeamsOwner = owner
    }

    /**
     * Every seam an engine installs back to what a reducer with NO engine reads — the default each one declares —
     * when [owner] is still the engine that installed them (null: whoever did). A later engine's seams are not
     * this one's to take down.
     */
    fun releaseEngineSeams(owner: Any? = null) {
        if (owner != null && owner !== engineSeamsOwner) return
        engineSeamsOwner = null
        tpMode = { DynamicPeriods.MODE_AT_SCREEN }
        frozenScreenBreaks = { null }
        scheduleHorizonEndMillis = { it + 2 * SchedulerDomain.SCHEDULE_GOAL_FLOOR_MILLIS }
        repeatBeyondMillis = { it + SchedulerDomain.SCHEDULE_HORIZON_MILLIS }
        planSearchSink = { _, _ -> }
        planAbandoned = { false }
    }

    /**
     * The app's one dispatch point — [reduceIntent] followed by the PRD §5 **category-rule invariant**.
     *
     * A category rule ("the tasks carrying this under that cell are worth 33 % of it") is not a fact stored
     * beside the tree: it is a statement the tree itself has to keep being true of, so it is re-established
     * after every intent rather than at the sites that might disturb it —
     * [org.example.project.scheduler.domain.CategoryRules.settle], which returns the reduced state untouched
     * (the same instance) whenever the account has no rule or every rule is already met, and which refuses
     * the whole intent with a message when the result could not be scaled back onto them. That is what "no
     * contradiction would be allowed" means here: the edit does not half-happen.
     *
     * The two projections below deliberately reduce through [reduceIntent] instead: the Search window's
     * sub-trees and the §4 template are re-rooted trees, so a rule solved against one of them would be solved against
     * the wrong root list — the settle they need is the one this method runs on the folded-back live state.
     *
     * The PRD §7 **last path** ([org.example.project.scheduler.model.Task.lastTreePath]) is kept here for the
     * same reason: whether a task is still in a task tree is a question about the account's own trees, and
     * inside a projection every task would appear to leave.
     */
    fun reduce(state: SchedulerState, intent: SchedulerIntent): SchedulerState {
        val next =
            try {
                reduced(state, intent).let { if (walksHistory(intent)) settledAfterStep(state, it) else settledAgain(state, it) }
            } catch (e: org.example.project.scheduler.ruleline.TimedTooSlow) {
                // R96, met while the edit was read with the others ([RulesOnEdits]): what it leads to is not known. Shown as made
                // all the same, as every refused edit is.
                org.example.project.scheduler.platform.Diagnostics.log("user rules: ${e.message}: the edit is refused (R96)")
                val made = reduced(state.copy(userRules = ""), intent)
                return tooSlow(state, if (made.userRules.isEmpty()) made.copy(userRules = state.userRules) else made, e.rule)
            }
        return withOccurrencesAsTheyStand(state, refusedWhenTooSlow(state, next) ?: next)
    }

    /**
     * [next], made of [state], with the occurrences of what repeats that the plan keeps among its panels ([PanelRepeats]) as they
     * are now, where an edit moved or cut them since: what is read off the panels around the line does not wait for the next plan.
     */
    private fun withOccurrencesAsTheyStand(state: SchedulerState, next: SchedulerState): SchedulerState {
        if (next.panels === state.panels && next.hiddenPanels === state.hiddenPanels && sameConstrainedParts(state, next)) return next
        val kept = next.panels.filter(PanelRepeats::isOccurrence)
        if (kept.isEmpty()) return next
        val panels = PanelRepeats.expand(next, kept.minOf { it.startEpochMillis }, kept.maxOf { it.endEpochMillis }, TimeZone.currentSystemDefault())
        return if (panels.filterTo(HashSet(), PanelRepeats::isOccurrence) == kept.toSet()) next else next.copy(panels = panels)
    }

    /** [reduceIntent] with what a reduction keeps true of the account ([reduce]). */
    private fun reduced(state: SchedulerState, intent: SchedulerIntent): SchedulerState =
        org.example.project.scheduler.domain.GraphRules.settle(state, settled(state, intent))

    /** A child quickly added without its siblings is not in the sub-list a task that arrives beside them joins. */
    private fun keptApart(state: SchedulerState, intent: SchedulerIntent, next: SchedulerState): SchedulerState {
        if (intent !is SchedulerIntent.QuickAddChild || intent.withSiblings) return next
        fun listIn(of: SchedulerState) = of.categorySubLists.firstOrNull { it.element == intent.child }
        return if (listIn(next).let { it == null || it == listIn(state) }) next else next.copy(categorySubLists = next.categorySubLists.filterNot { it.element == intent.child })
    }

    private fun settled(state: SchedulerState, intent: SchedulerIntent): SchedulerState =
        SearchDomain.withLastTreePathsStamped(
            state,
            // User 2026-12-16: a new element given its kind's relations ([org.example.project.scheduler.domain.ElementDefaults.settleNew]).
            org.example.project.scheduler.domain.ElementDefaults.settleNew(state, CategoryRules.settle(state, settleDefaultSubtree(keptApart(state, intent, org.example.project.scheduler.domain.SiblingsAsSubLists.afterEdit(state, reduceIntent(state, intent)))))) { s, intents -> intents.fold(s) { acc, i -> reduceIntent(acc, i) } },
        )

    /** Whether [intent] is a step along the history: its unit's delta is the whole of what it changes. */
    private fun walksHistory(intent: SchedulerIntent): Boolean =
        intent is SchedulerIntent.Undo || intent is SchedulerIntent.Redo ||
            intent is SchedulerIntent.UndoAll || intent is SchedulerIntent.RedoAll ||
            intent is SchedulerIntent.UndoSelection || intent is SchedulerIntent.RedoSelection ||
            intent is SchedulerIntent.UndoPosition || intent is SchedulerIntent.RedoPosition ||
            intent is SchedulerIntent.UndoFocus || intent is SchedulerIntent.RedoFocus

    /**
     * [next] — [state] once an edit is made — with the user's blocks from the chip on settled again ([TimelineLevels.settle])
     * where the constraints no longer say the same of them (the requirements: *"An older edit gives way only where, and as long
     * as, it contradicts newer ones: when that contradiction disappears, it applies again"*): their rules changed, a task's
     * resilience, where it is in the tree. In the unit of the edit. Behind the chip, what was is left as it was.
     */
    private fun settledAgain(state: SchedulerState, next: SchedulerState): SchedulerState {
        if (sameConstrainedParts(state, next)) return next
        val blocks = blocksAhead(next)
        if (blocks.size < 2) return next
        if (!saysOtherwise(state, next, blocks)) return next
        val (settled, panels) =
            settledBlocks(
                next, next.panels, next.hiddenPanels,
                blocks.filter(TimelineLevels::isSingle).map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }, rulesOnEdits(next),
            )
        if (panels == next.panels && settled.hiddenPanels == next.hiddenPanels) return next
        val moved = PanelDelta(next.panels, panels, "Calendar", hidden = EntryChanges.ofList(next.hiddenPanels, settled.hiddenPanels) { it.id })
        return withInUnitOf(state, next, moved).let { settled.copy(panels = panels, histories = it) }
    }

    /** What [RulesOnEdits.constraintsOn] reads is the very same in both. */
    private fun sameConstrainedParts(state: SchedulerState, next: SchedulerState): Boolean =
        next.tasks === state.tasks && next.lists === state.lists && next.cells === state.cells && next.userRules == state.userRules &&
            next.periodCombinations == state.periodCombinations && next.periodKindStyles == state.periodKindStyles && next.categories == state.categories

    /** The user's blocks from the chip on, shown or under others, those that repeat with them as long as they do. */
    private fun blocksAhead(state: SchedulerState): List<TaskPanel> {
        val now = clock.nowMillis()
        return (state.panels.asSequence().filter(TimelineLevels::participates) + state.hiddenPanels.asSequence().filter { !it.record }.map { it.panel })
            .filter { p -> p.endEpochMillis > now || p.repeat?.let { (it.untilMillis ?: Long.MAX_VALUE) > now } == true }.toList()
    }

    /**
     * What a change of the blocks that repeat, from those of [was], is settled over: the blocks of [now] an occurrence of them meets,
     * as it was or as it is, and behind the chip the work it is on.
     */
    private fun windowsOfPatterns(was: TimelineLevels.Settled, now: TimelineLevels.Settled): List<TaskTimeRange> {
        val tz = TimeZone.currentSystemDefault()
        val changed = TimelineLevels.changedPatterns(was, now, tz)
        if (changed.isEmpty()) return emptyList()
        val chip = clock.nowMillis()
        return TimelineLevels.windowsOf(changed, now.panels, now.hidden, chip, tz) + changed.flatMap { TimelineLevels.spansOf(it, it.startEpochMillis, chip, tz) }
    }

    private fun saysOtherwise(state: SchedulerState, next: SchedulerState, blocks: List<TaskPanel>): Boolean {
        val tasks = blocks.mapNotNullTo(LinkedHashSet()) { it.taskId }
        return RulesOnEdits.constraintsOn(state, tasks) != RulesOnEdits.constraintsOn(next, tasks)
    }

    /**
     * [next], a step along the history from [state], with the user's blocks settled again where the step changed them, and from
     * the chip on where it changed what the constraints say of them: *"The line is computed from all the user's edits"*. A unit
     * gives back what it changed itself ([PanelDelta]); how that stands with the edits made since, in other windows or on other
     * devices, and with the work done, is read here as for an edit: nothing changed since, it all stood together, and is given back
     * as it was. Outside the history. A step back is never refused: too slow for the rules, it is left as it is.
     */
    private fun settledAfterStep(state: SchedulerState, next: SchedulerState): SchedulerState {
        val sameBlocks = next.panels === state.panels && next.hiddenPanels === state.hiddenPanels
        val sameParts = sameConstrainedParts(state, next)
        if (sameBlocks && sameParts || EditsStillMade.walkedBetween(state, next)?.let { EditsStillMade.asLeft(state, it, forward = it.undone) } == true) return next
        fun spanOf(p: TaskPanel) = TaskTimeRange(p.startEpochMillis, p.endEpochMillis)
        val windows = ArrayList<TaskTimeRange>()
        if (!sameParts) {
            blocksAhead(next).let { blocks -> if (blocks.isNotEmpty() && saysOtherwise(state, next, blocks)) blocks.filter(TimelineLevels::isSingle).mapTo(windows, ::spanOf) }
        }
        if (!sameBlocks) {
            fun blocksOf(s: SchedulerState) =
                (s.panels.asSequence() + s.hiddenPanels.asSequence().filter { !it.record }.map { it.panel }).filter(TimelineLevels::isSingle).associateBy { it.id }
            val was = blocksOf(state)
            val now = blocksOf(next)
            for (id in was.keys + now.keys) if (was[id] != now[id]) listOfNotNull(was[id], now[id]).mapTo(windows, ::spanOf)
            windows += windowsOfPatterns(TimelineLevels.Settled(state.panels, state.hiddenPanels), TimelineLevels.Settled(next.panels, next.hiddenPanels))
        }
        val works = ArrayList<TaskTimeRange>()
        if (next.tasks !== state.tasks) {
            for ((id, task) in next.tasks) {
                val before = state.tasks[id]?.record.orEmpty()
                if (task.record !== before && task.record != before) works += SchedulerDomain.subtractRegions(task.record, before)
            }
        }
        val repeats = !sameBlocks && TimelineLevels.patternsOf(next.panels, next.hiddenPanels).isNotEmpty()
        if (windows.isEmpty() && works.isEmpty() && !repeats) return next
        return try {
            val rules = rulesOnEdits(next)
            val (blocks, panels) = if (windows.isEmpty() && !repeats) next to next.panels else settledBlocks(next, next.panels, next.hiddenPanels, windows, rules)
            val (settled, shown) =
                if (rules == null) WorkUnderBlocks.settled(blocks, panels, windows + works, frozenScreenBreaks()?.breaks.orEmpty()) to panels
                else throughTheRules(state, blocks, panels)
            if (shown == next.panels && settled.hiddenPanels == next.hiddenPanels && settled.tasks === next.tasks) next else settled.copy(panels = shown)
        } catch (e: org.example.project.scheduler.ruleline.TimedTooSlow) {
            org.example.project.scheduler.platform.Diagnostics.log("user rules: ${e.message}: the blocks are left as the step back gives them")
            next
        }
    }

    /**
     * [next]'s histories with [more] in the unit the change from [state] to it made, so one Ctrl+Z walks both; unchanged where
     * it made none.
     */
    private fun withInUnitOf(state: SchedulerState, next: SchedulerState, more: Delta): SchedulerHistories {
        val me = deviceId()
        val before = state.histories.all().toMap()
        for ((category, history) in next.histories.all()) {
            val index = history.units.indexOfLast { it.ownedBy(me) }
            val unit = history.units.getOrNull(index) ?: continue
            if (before[category]?.units.orEmpty().any { it === unit }) continue
            val units = history.units.toMutableList()
            units[index] = unit.copy(delta = CompositeDelta(listOf(unit.delta, more), unit.delta.label))
            return next.histories.withCategory(category, historyOf(units, me))
        }
        return next.histories
    }

    /**
     * `docs/scheduler/scheduler requirements.md` R96: *"If a result cannot be computed in reasonable time, the edit is
     * refused and a pop-up tells the user that something is wrong with the rules."* An edit of the line — a change of
     * what the user placed on it ([SchedulerDomain.isUsersEdit]) — while the account has rules of its own, whose result
     * those rules do not compute within [SchedulerDomain.EDIT_RULES_WORK]: [state] as it was, with the notice. Null
     * otherwise. Free on an account with no rules of its own, and on every reduction that leaves the panels alone.
     */
    private fun refusedWhenTooSlow(state: SchedulerState, next: SchedulerState): SchedulerState? {
        if (next.userRules.isBlank() || next.panels === state.panels) return null
        if (next.userRules != state.userRules) return null
        fun usersEdits(s: SchedulerState) = s.panels.filter(SchedulerDomain::isUsersEdit)
        if (usersEdits(next) == usersEdits(state)) return null
        val slow = SchedulerDomain.userRulesTooSlow(next, clock.nowMillis(), limit = editRulesWork) ?: return null
        return tooSlow(state, next, slow.rule)
    }

    /** [rule]: the one that takes the most, for the notice to say where it goes wrong. */
    private fun tooSlow(state: SchedulerState, next: SchedulerState, rule: String?): SchedulerState =
        org.example.project.scheduler.domain.EditRefusal.refused(
            state, next, "Refused: the rules take too long", EDIT_TOO_SLOW_MESSAGE + (if (rule == null) "" else "\nThe one that takes the most:\n- $rule"),
        )

    /** R96: the work an edit's result may take ([SchedulerDomain.EDIT_RULES_WORK]); a seam for the tests. */
    var editRulesWork: Long = SchedulerDomain.EDIT_RULES_WORK

    /** R96's pop-up. */
    const val EDIT_TOO_SLOW_MESSAGE: String =
        "This edit is refused: something is wrong with the rules. They could not compute what the edit leads to in " +
            "reasonable time. Simplify the rules in the calendar's settings (Rules), then make the edit again."

    /**
     * PRD §4 **Default sub-tree**: every sub-list of the template is titled task cells ending in ONE empty cell,
     * exactly as in the tree — and it is the tree's own post-edit cleanup that keeps it so.
     *
     * The window runs that cleanup at its own edit boundaries, but a row whose switch is off points at a task
     * the **live** tree owns, and the live tree can lose that task without the template being edited at all: a
     * "New task" draft picked in the window and then cancelled in the tree, a task tree switched away. The row
     * then points at nothing and draws as an empty cell in the middle of its list, still carrying the switch
     * (2026-09-17, account 3). So a cell whose task resolves nowhere is emptied — it IS an empty cell, by
     * [SchedulerDomain.isTextuallyEmptyCell] — and [evaluatePostEditCleanup] is run over the projection and
     * folded back like any edit made in the window.
     *
     * The **ending** half is healed here too: a template sub-list whose last row is titled has nowhere left to
     * type, so that sub-list can never be added to again. A build that let a bound row eat its list's
     * placeholder wrote exactly that (see [mirrorsLiveTaskInDefaultSubtree]), and the state it left is on
     * disk, so the placeholder is put back on load as well as after any reduction that loses one.
     *
     * Called after every reduction and on decode. Returns [state] itself unless a row actually dangles or a
     * sub-list actually ends titled, so the per-tick cost is one lookup per template cell and per template
     * list, and a healthy template is never rewritten.
     */
    fun settleDefaultSubtree(state: SchedulerState): SchedulerState {
        val template = state.defaultSubtree.tree
        val dangling =
            template.cells.values.filter { cell ->
                val taskId = cell.taskId ?: return@filter false
                taskId !in template.tasks && taskId !in state.tasks
            }
        val unterminated =
            template.lists.values.filter { list ->
                val last = list.cellIds.lastOrNull() ?: return@filter false
                state.isTitledDefaultSubtreeRow(last)
            }
        if (dangling.isEmpty() && unterminated.isEmpty()) return state
        val projected = state.projectDefaultSubtree()
        var emptied =
            projected.copy(
                cells = projected.cells + dangling.associate { it.id to it.copy(taskId = null) },
            )
        for (list in unterminated) emptied = ensureTrailingPlaceholder(emptied, list.id)
        val folded = state.withDefaultSubtreeCapturedFrom(evaluatePostEditCleanup(emptied))
        // A switch belongs to a row with a task behind it; the emptied cell kept as a list's last one has none.
        val boundCells =
            folded.defaultSubtree.boundCells.filterTo(mutableSetOf()) {
                folded.defaultSubtree.tree.cells[it]?.taskId != null
            }
        return folded.copy(defaultSubtree = folded.defaultSubtree.copy(boundCells = boundCells))
    }

    private fun reduceIntent(state: SchedulerState, intent: SchedulerIntent): SchedulerState {
        return when (intent) {
            is SchedulerIntent.ClickCell -> reduceClick(state, intent)
            is SchedulerIntent.DragSelectCells -> reduceDragSelect(state, intent)
            is SchedulerIntent.MoveSelectedCells -> reduceMoveSelected(state, intent)
            SchedulerIntent.EmptySelectedCells -> reduceEmptySelected(state)
            is SchedulerIntent.EmptyCells -> reduceEmptySelected(state, cells = intent.cells, via = intent.renderVia)
            is SchedulerIntent.WipeTasks -> reduceWipeTasks(state, intent.taskIds)
            is SchedulerIntent.ExitEdit -> reduceExitEdit(state, intent.navigation)
            is SchedulerIntent.ToggleExpand -> reduceToggleExpand(state, intent.cellId)
            is SchedulerIntent.AddSubTask -> reduceAddSubTask(state, intent.cellId)
            is SchedulerIntent.CollapseSubtrees -> reduceCollapseSubtrees(state, intent.cellId, intent.keepLevels)
            is SchedulerIntent.RevealCell -> reduceRevealCell(state, intent.cellId, intent.ancestors)
            is SchedulerIntent.SetCellTitle -> commitDelta(state, setCellTitleDelta(state, intent.cellId, intent.title))
            is SchedulerIntent.AssignTaskId ->
                assignRefusal(state, intent.cellId, intent.taskId) ?: commitDelta(state, assignTaskIdDelta(state, intent.cellId, intent.taskId))
            is SchedulerIntent.CreateTask -> createTaskDelta(state, intent.title)?.let { commitDelta(state, it) } ?: state
            is SchedulerIntent.AddTaskPath ->
                addPathRefusal(state, listOf(intent.taskId), intent.parentTaskId)
                    ?: addTaskPathDelta(state, intent.taskId, intent.parentTaskId)?.let { commitDelta(state, it) } ?: state
            is SchedulerIntent.AddTasksPath ->
                // Several at once SKIP one already there: it stands where it was asked to (as Paste's Constraint 1 skips).
                addTasksPathDelta(state, intent.taskIds, intent.parentTaskId)?.let { commitDelta(state, it) } ?: state
            is SchedulerIntent.RemoveTaskPath ->
                removeTaskPathDelta(state, intent.cellId)?.let { commitDelta(state, it) } ?: lastPathRefusal(state, intent.cellId) ?: state
            is SchedulerIntent.SetPriorityWeight ->
                commitDelta(state, priorityTreeDelta(state, "Priority weight") { applySetPriorityWeight(it, intent.cellId, intent.column, intent.value) })
            is SchedulerIntent.SetPriorityWeightTableRow -> {
                val apply = { s: SchedulerState ->
                    applySetPriorityWeightTableRow(s, intent.listId, intent.replacing, intent.taskId)
                }
                // A pick the table already holds (or one the parent sub-tree does not) changes nothing, and
                // an empty history unit is not something Ctrl+Z should have to walk back over.
                if (apply(state) === state) state
                else commitDelta(state, priorityTreeDelta(state, weightTableRowLabel(intent), apply))
            }
            is SchedulerIntent.SetOptionalTaskPathWeight ->
                commitDelta(state, priorityTreeDelta(state, "Optional task priority weight") {
                    RelativePriorityDomain.scaleOptionalTaskPath(
                        it,
                        intent.listId,
                        intent.taskId,
                        intent.column,
                        intent.factor,
                            intent.pinnedCells,
                    )
                })
            is SchedulerIntent.SetRelativePriority ->
                if (RelativePriorityDomain.occurrenceChains(state, intent.taskId, intent.relativeTo).isEmpty())
                    settingsUnit(state, "Relative priority") { org.example.project.scheduler.domain.ElementCategories.withPriority(it, intent.taskId, intent.relativeTo, intent.value) }
                else commitDelta(
                    state,
                    priorityTreeDelta(state, "Relative priority") {
                        RelativePriorityDomain.setRelativePriority(
                            it,
                            intent.taskId,
                            intent.relativeTo,
                            intent.value,
                            it.relativePriorityPins[RelativePriorityPinKey(intent.taskId, intent.relativeTo)].orEmpty(),
                        )
                    },
                )
            is SchedulerIntent.ToggleRelativePriorityPin ->
                settingsUnit(state, "Relative priority pin") { reduceToggleRelativePriorityPin(it, intent.taskId, intent.relativeTo, intent.cellId) }
            is SchedulerIntent.ClearRelativePriorityPins ->
                settingsUnit(state, "Clear relative priority pins") { reduceClearRelativePriorityPins(it, intent.taskId, intent.relativeTo) }
            is SchedulerIntent.TogglePriorityWeightPin ->
                settingsUnit(state, "Priority weight pin") { reduceTogglePriorityWeightPin(it, intent.listId, intent.cellId, intent.column) }
            is SchedulerIntent.RecordTaskRelation ->
                reduceRecordTaskRelation(
                    state,
                    TaskRelationKey(intent.taskId, intent.relativeTo),
                    intent.changed,
                )
            is SchedulerIntent.KeepTaskRelation ->
                settingsUnit(state, "Keep task relation") { working ->
                    reduceMarkTaskRelation(working, TaskRelationKey(intent.taskId, intent.relativeTo)) {
                        it.copy(kept = true, hidden = false)
                    }
                }
            is SchedulerIntent.DropTaskRelation ->
                reduceDropTaskRelation(state, TaskRelationKey(intent.taskId, intent.relativeTo))
            is SchedulerIntent.SetPriorityColumnWeight ->
                commitDelta(state, priorityTreeDelta(state, "Column weight") { applySetPriorityColumnWeight(it, intent.listId, intent.column, intent.weight) })
            is SchedulerIntent.SetPriorityDefaultWeight -> {
                val apply = { s: SchedulerState ->
                    applySetPriorityDefaultWeight(s, intent.listId, intent.column, intent.weight)
                }
                // The field commits every keystroke, so a value that is already there must not push an
                // empty unit for Ctrl+Z to walk back over — the same guard the table's other edits use.
                if (apply(state) === state) state
                else commitDelta(state, priorityTreeDelta(state, "Default weight", apply))
            }
            // PRD §5: the three structural column edits move every ROW's value with the column, and a pin
            // is beside a value — so each carries this table's pins the same way (see
            // [remapPriorityWeightPins]). The index each one actually acts on is read from the same helper
            // the apply below reads, so the pins can never land on a different column than the weights did.
            is SchedulerIntent.AddPriorityColumn -> {
                val at = state.lists[intent.listId]?.let { addColumnIndex(it, intent.index) }
                settingsUnit(state, "Add weight column") { working ->
                    val added = applyAddPriorityColumn(working, intent.listId, intent.index)
                    if (at == null) added else remapPriorityWeightPins(added, intent.listId) { c -> if (c >= at) c + 1 else c }
                }
            }
            // A reset moves no column, so the pins stay where they are: the field the user pinned is still
            // that field, now holding its default.
            is SchedulerIntent.ResetPriorityColumn ->
                commitDelta(state, priorityTreeDelta(state, "Reset weight column") { applyResetPriorityColumn(it, intent.listId, intent.column) })
            is SchedulerIntent.DeletePriorityColumn -> {
                val gone = state.lists[intent.listId]?.let { deleteColumnIndex(it, intent.column) }
                settingsUnit(state, "Delete weight column") { working ->
                    val deleted = applyDeletePriorityColumn(working, intent.listId, intent.column)
                    if (gone == null) deleted
                    else remapPriorityWeightPins(deleted, intent.listId) { c ->
                        when {
                            c == gone -> null
                            c > gone -> c - 1
                            else -> c
                        }
                    }
                }
            }
            is SchedulerIntent.MovePriorityColumn -> {
                val target = state.lists[intent.listId]?.let { moveColumnTarget(it, intent.from, intent.to) }
                settingsUnit(state, "Move weight column") { working ->
                    val moved = applyMovePriorityColumn(working, intent.listId, intent.from, intent.to)
                    if (target == null) moved
                    else remapPriorityWeightPins(moved, intent.listId) { c ->
                        when {
                            c == intent.from -> target
                            c in (intent.from + 1)..target -> c - 1
                            c in target until intent.from -> c + 1
                            else -> c
                        }
                    }
                }
            }
            is SchedulerIntent.RestorePriorityWeights -> {
                val restore = { s: SchedulerState ->
                    applyRestorePriorityWeights(
                        s,
                        intent.listId,
                        intent.weightColumns,
                        intent.cellWeights,
                        intent.defaultWeights,
                    )
                }
                // A cancel that changes nothing (the window was opened and nothing was edited) must not
                // push an empty history unit for Ctrl+Z to walk back over.
                if (restore(state) === state) state
                else commitDelta(state, priorityTreeDelta(state, "Cancel weight edits", restore))
            }
            is SchedulerIntent.SetTaskMinimumTime ->
                commitDelta(state, priorityTreeDelta(state, "Minimum time") { applySetTaskMinimumTime(it, intent.taskId, intent.minutes) })
            is SchedulerIntent.CreatePathlessTask ->
                if (intent.title.isBlank()) state
                else commitDelta(state, priorityTreeDelta(state, "New task") { applyCreatePathlessTask(it, intent.title.trim()) })
            is SchedulerIntent.SetTaskFulfilment -> {
                val task = state.tasks[intent.taskId]
                val fraction = intent.fraction?.takeIf { it > 0.0 && !it.isNaN() }?.coerceAtMost(1.0)
                val next =
                    when {
                        task == null || intent.target == intent.taskId -> null
                        fraction == null -> task.fulfilment - intent.target
                        intent.target !in state.tasks -> null
                        else -> task.fulfilment + (intent.target to fraction)
                    }
                if (task == null || next == null || next == task.fulfilment) state
                else commitDelta(
                    state,
                    priorityTreeDelta(state, "Set of tasks") {
                        // What its set no longer reaches may leave nothing keeping a pathless task.
                        SchedulerDomain.purgeOrphanTasks(it.copy(tasks = it.tasks + (task.id to task.copy(fulfilment = next))))
                    },
                )
            }
            is SchedulerIntent.SetTasksMinimumTime -> {
                val apply = { working: SchedulerState ->
                    intent.taskIds.fold(working) { acc, id -> applySetTaskMinimumTime(acc, id, intent.minutes) }
                }
                // Nobody moves: no empty unit for Ctrl+Z to walk back over.
                if (apply(state) === state) state else commitDelta(state, priorityTreeDelta(state, "Minimum time", apply))
            }
            is SchedulerIntent.SetTaskResilience -> {
                // Unchanged resilience is a no-op — no empty history unit for a slider put back where it was.
                val task = state.tasks[intent.taskId]
                val kind = PeriodKinds.normalize(intent.kind)
                if (task == null || kind.isEmpty() ||
                    task.resilienceFor(kind) == PeriodKinds.clamp(intent.value)
                ) {
                    state
                } else {
                    commitDelta(
                        state,
                        priorityTreeDelta(state, "Resilience") {
                            applySetTaskResilience(it, intent.taskId, kind, intent.value)
                        },
                    )
                }
            }
            is SchedulerIntent.SetPeriodResilience -> {
                // The period edit window's write: one value, many tasks, ONE history unit — checking a block
                // of tasks and typing a percentage is one gesture. Tasks already at the value are dropped
                // first, so a call that moves nobody records nothing, exactly as the single-task
                // SetTaskResilience does.
                val kind = PeriodKinds.normalize(intent.kind)
                val value = PeriodKinds.clamp(intent.value)
                val targets = periodResilienceTargets(state, intent.taskIds, kind, value)
                if (targets.isEmpty()) {
                    state
                } else {
                    commitDelta(
                        state,
                        priorityTreeDelta(state, "Resilience") { working ->
                            targets.fold(working) { acc, id -> applySetTaskResilience(acc, id, kind, value) }
                        },
                    )
                }
            }
            is SchedulerIntent.CreateCategory -> settingsUnit(state, "New category") { reduceCreateCategory(it, intent.title) }
            is SchedulerIntent.AddTaskCategory -> reduceAddTaskCategory(state, intent.taskId, intent.title)
            is SchedulerIntent.AttachTaskCategory ->
                reduceAttachTaskCategory(state, intent.taskId, intent.categoryId)
            is SchedulerIntent.RemoveTaskCategory ->
                commitDelta(state, priorityTreeDelta(state, "Category") {
                    applyRemoveTaskCategory(it, intent.taskId, intent.categoryId)
                })
            is SchedulerIntent.SetTasksCategory -> {
                val apply = { working: SchedulerState ->
                    intent.taskIds.fold(working) { acc, id ->
                        if (intent.carried) applyAttachTaskCategory(acc, id, intent.categoryId)
                        else applyRemoveTaskCategory(acc, id, intent.categoryId)
                    }
                }
                if (state.categoryById(intent.categoryId) == null || apply(state) === state) state
                else commitDelta(state, priorityTreeDelta(state, "Category", apply))
            }
            is SchedulerIntent.RenameCategory ->
                settingsUnit(state, "Rename category", coalesceKey = "rename-category/" + intent.categoryId.value) {
                    reduceRenameCategory(it, intent.categoryId, intent.title)
                }
            is SchedulerIntent.DeleteCategory -> settingsUnit(state, "Delete category") { reduceDeleteCategory(it, intent.categoryId) }
            is SchedulerIntent.SetCategoryRule ->
                settingsUnit(state, "Category rule") {
                    reduceSetCategoryRule(it, intent.categoryId, intent.relativeToCellId, intent.distance, intent.share)
                }
            is SchedulerIntent.RemoveCategoryRule ->
                settingsUnit(state, "Remove category rule") {
                    reduceRemoveCategoryRule(it, intent.categoryId, intent.relativeToCellId, intent.distance)
                }
            is SchedulerIntent.SetCategoryKind ->
                settingsUnit(state, "Category kind") { reduceSetCategoryKind(it, intent.categoryId, intent.kind) }
            is SchedulerIntent.SetCellCategory -> {
                val apply = { working: SchedulerState -> applySetCellCategory(working, intent.cellId, intent.categoryId, intent.carried) }
                if (apply(state) === state) state else commitDelta(state, priorityTreeDelta(state, "Task cell category", apply))
            }
            is SchedulerIntent.AddCellCategory -> reduceAddCellCategory(state, intent.cellId, intent.title)
            SchedulerIntent.DismissCategoryRuleError ->
                if (state.categoryRuleError == null && state.editRefusal == null) state else state.copy(categoryRuleError = null, editRefusal = null)
            // A break that vanishes with it gives its hole back to the task on both sides: a record change,
            // committed as the advance commits the records it banks.
            is SchedulerIntent.RecordConductedBreak -> commitRecordChanges(state, reduceRecordConductedBreak(state, intent))
            is SchedulerIntent.PlaceDerivedPeriod -> reducePlaceDerivedPeriod(state, intent)
            is SchedulerIntent.AddPeriodKind -> settingsUnit(state, "New period") { reduceAddPeriodKind(it, intent.kind) }
            is SchedulerIntent.RemovePeriodKind -> settingsUnit(state, "Delete period") { reduceRemovePeriodKind(it, intent.kind) }
            is SchedulerIntent.SetPeriodDrawing -> settingsUnit(state, "Period drawing") { reduceSetPeriodDrawing(it, intent.kind, intent.drawing) }
            is SchedulerIntent.SetPeriodNotices -> settingsUnit(state, "Period notifications") { reduceSetPeriodNotices(it, intent.kind, intent.notices) }
            is SchedulerIntent.SetPeriodTellsTimeline ->
                settingsUnit(state, "Period notifications tell the timeline") { reduceSetPeriodTellsTimeline(it, intent.kind, intent.tellsTimeline) }
            is SchedulerIntent.SetPeriodGuidesBlinks ->
                settingsUnit(state, if (intent.guidesBlinks) "Guided blinks on" else "Guided blinks off") { reduceSetPeriodGuidesBlinks(it, intent.kind, intent.guidesBlinks) }
            is SchedulerIntent.SetEyeGoals ->
                settingsUnit(state, "Eye break goals", coalesceKey = "setting/eyeGoals") {
                    val goals = org.example.project.scheduler.domain.EyeGoals.normalized(intent.goals)
                    if (it.eyeGoals == goals) it else it.copy(eyeGoals = goals)
                }
            is SchedulerIntent.SetBlinkGoal ->
                settingsUnit(state, "Squeeze-blinks goal", coalesceKey = "setting/blinkGoal") { if (it.blinkGoal == intent.goal) it else it.copy(blinkGoal = intent.goal) }
            is SchedulerIntent.RecordBlinkSet ->
                if (intent.atMillis in state.blinkSets) state
                else state.copy(blinkSets = org.example.project.scheduler.domain.BlinkSet.kept(state.blinkSets + intent.atMillis))
            is SchedulerIntent.SetPeriodCombinations ->
                settingsUnit(state, "Period combinations") { reduceSetPeriodCombinations(it, intent.combinations) }
            is SchedulerIntent.ResetPeriodKinds -> settingsUnit(state, "Reset periods") { reduceResetPeriodKinds(it, intent.kinds) }
            is SchedulerIntent.SetScheduleUnit ->
                commitDelta(state, priorityTreeDelta(state, "Schedule unit") { applySetScheduleUnit(it, intent.taskId, intent.entries) })
            is SchedulerIntent.DuplicateTasks ->
                if (state.editSession != null) {
                    state
                } else {
                    val apply = { working: SchedulerState ->
                        intent.taskIds.distinct().fold(working) { acc, id -> applyDuplicateTask(acc, id) }
                    }
                    if (apply(state) === state) state else commitDelta(state, priorityTreeDelta(state, "Duplicate task", apply))
                }
            is SchedulerIntent.DuplicateCategory -> settingsUnit(state, "Duplicate category") { reduceDuplicateCategory(it, intent.categoryId) }
            is SchedulerIntent.DuplicatePeriodKind -> settingsUnit(state, "Duplicate period") { reduceDuplicatePeriodKind(it, intent.kind) }
            is SchedulerIntent.SetTreeName -> {
                // A tree is the task at its root (user rule 2026-11-16): its name is that task's title.
                val apply = { working: SchedulerState ->
                    if (intent.name.isBlank()) working
                    else intent.taskIds.distinct().fold(working) { acc, id -> SchedulerDomain.withTaskRenamed(acc, id, intent.name) }
                }
                if (apply(state) === state) state else commitDelta(state, priorityTreeDelta(state, "Tree name", apply))
            }
            is SchedulerIntent.SetCellWeightFormula -> {
                val formula = intent.formula.trim()
                val cell = state.cells[intent.cellId]
                if (cell == null || cell.weightFormula == formula || org.example.project.scheduler.domain.TimeFormula.problem(formula) != null) {
                    state
                } else {
                    val apply = { working: SchedulerState ->
                        working.cells[intent.cellId]?.let { c -> working.copy(cells = working.cells + (c.id to c.copy(weightFormula = formula))) } ?: working
                    }
                    commitDelta(state, priorityTreeDelta(state, "Presence ratio target", apply))
                }
            }
            is SchedulerIntent.SetTasksMinimumFormula -> {
                val formula = intent.formula.trim()
                if (org.example.project.scheduler.domain.TimeFormula.problem(formula) != null) {
                    state
                } else {
                    val apply = { working: SchedulerState ->
                        intent.taskIds.distinct().fold(working) { acc, id ->
                            val task = acc.tasks[id]
                            if (task == null || task.minimumFormula == formula) acc
                            else acc.copy(tasks = acc.tasks + (id to task.copy(minimumFormula = formula)))
                        }
                    }
                    if (apply(state) === state) state else commitDelta(state, priorityTreeDelta(state, "Minimum length target", apply))
                }
            }
            is SchedulerIntent.SetTaskInput -> {
                val inputDomain = org.example.project.scheduler.domain.TaskInputDomain
                val name = inputDomain.normalizedName(intent.name)
                if (inputDomain.nameProblem(name) != null || (intent.value != null && intent.value !in inputDomain.MIN_VALUE..inputDomain.MAX_VALUE)) {
                    state
                } else {
                    val apply = { working: SchedulerState ->
                        intent.taskIds.distinct().fold(working) { acc, id ->
                            val task = acc.tasks[id] ?: return@fold acc
                            val inputs = task.inputValues.toMutableMap()
                            if (intent.value == null) inputs.remove(name) else inputs[name] = intent.value
                            if (inputs == task.inputValues) acc
                            else acc.copy(tasks = acc.tasks + (id to task.copy(inputValues = inputs)))
                        }
                    }
                    if (apply(state) === state) state else commitDelta(state, priorityTreeDelta(state, "Task input", apply))
                }
            }
            is SchedulerIntent.SetTasksScheduleUnit -> {
                val apply = { working: SchedulerState ->
                    intent.taskIds.distinct()
                        .filter { SchedulerDomain.isLeafTask(working, it) }
                        .fold(working) { acc, id -> applySetScheduleUnit(acc, id, intent.entries) }
                }
                if (apply(state) === state) state else commitDelta(state, priorityTreeDelta(state, "Schedule unit", apply))
            }
            is SchedulerIntent.SetChores -> reduceSetChores(state, intent.entries, intent.todayStartMillis, intent.nowMillis)
            is SchedulerIntent.SetReminderChecked ->
                reduceSetReminderChecked(state, intent.panelId, intent.checked, intent.nowMillis, intent.tag)
            is SchedulerIntent.AddReminder -> reduceAddReminder(state, intent.reminderId, intent.title, intent.atMillis, intent.checked, intent.pinned)
            is SchedulerIntent.SetAlarms -> reduceSetAlarms(state, intent.entries, intent.editKey)
            is SchedulerIntent.SetAlarmEnabled -> reduceSetAlarmEnabled(state, intent.id, intent.enabled)
            is SchedulerIntent.SetTimers -> reduceSetTimers(state, intent.entries, intent.editKey)
            // User rule 2026-10-01: a run the USER moves is a unit (the countdown fields' keystrokes one, by field);
            // the ring — the engine's, not the user's — is none.
            is SchedulerIntent.StartTimer -> reduceTimerTransition(state, intent.id, unit = true) {
                TimerDomain.started(it, intent.nowMillis)
            }
            is SchedulerIntent.PauseTimer -> reduceTimerTransition(state, intent.id, unit = true) {
                TimerDomain.paused(it, intent.nowMillis)
            }
            is SchedulerIntent.ResetTimer -> reduceTimerTransition(state, intent.id, unit = true, transition = TimerDomain::reset)
            is SchedulerIntent.SetTimerCountdownField ->
                reduceTimerTransition(state, intent.id, unit = true, coalesceKey = "timer-field/" + intent.id + "/" + intent.field.name) {
                    TimerDomain.withCountdownField(it, intent.field, intent.value, intent.nowMillis, intent.held)
                }
            is SchedulerIntent.TimerRang -> reduceTimerTransition(state, intent.id, unit = false) {
                TimerDomain.rang(it, intent.nowMillis)
            }
            is SchedulerIntent.SetChronos -> reduceSetChronos(state, intent.entries, intent.editKey)
            is SchedulerIntent.SetElementLinks ->
                if (state.elementLinks == intent.entries) state
                else commitDelta(state, ElementLinksDelta(state.elementLinks, intent.entries))
            is SchedulerIntent.SetPressBindings ->
                if (state.pressBindings == intent.entries) state
                else commitDelta(state, PressBindingsDelta(state.pressBindings, intent.entries))
            // User rule 2026-12-09: a link names its file, so a file name changed is followed by every link to it.
            is SchedulerIntent.SetMdElements -> {
                val next = org.example.project.scheduler.domain.MdDomain.withLinksFollowingRenames(state.mdElements, intent.entries)
                if (state.mdElements == next) state else commitDelta(state, MdElementsDelta(state.mdElements, next, intent.editKey))
            }
            // User 2026-12-09: what was changed in the account's md folder outside the app, read against the state it reaches.
            is SchedulerIntent.ApplyMdFolderChanges -> {
                val (changed, parents) = org.example.project.scheduler.domain.MdDomain.readFolder(state.mdElements, intent.changes)
                val next = org.example.project.scheduler.domain.MdDomain.withLinksFollowingRenames(state.mdElements, changed)
                val links = parents.fold(state.elementLinks) { all, (child, parent) -> org.example.project.scheduler.domain.ElementTree.linked(all, parent, child) }
                val notes = MdElementsDelta(state.mdElements, next)
                when {
                    state.mdElements == next -> state
                    links == state.elementLinks -> commitDelta(state, notes)
                    else -> commitDelta(state, CompositeDelta(listOf(notes, ElementLinksDelta(state.elementLinks, links)), notes.label))
                }
            }
            // User 2026-12-09: an incoherent goal keeps the version the schedulers read in its place (FormulaCoherence.withAppliedVersions).
            is SchedulerIntent.SetPresenceEvolutions -> {
                val entries = org.example.project.scheduler.domain.FormulaCoherence.withAppliedVersions(state, intent.entries)
                if (state.presenceEvolutions == entries) state
                else commitDelta(state, PresenceEvolutionsDelta(state.presenceEvolutions, entries, intent.editKey))
            }
            is SchedulerIntent.SetAudios -> {
                val next = intent.entries.map(org.example.project.scheduler.domain.AudioDomain::healed)
                if (state.audios == next) state else commitDelta(state, AudiosDelta(state.audios, next, intent.editKey))
            }
            is SchedulerIntent.NameSavedAudio -> {
                val next = state.audios.map { audio ->
                    val named = audio.title.isBlank() && org.example.project.scheduler.domain.AudioDomain.videoIdOf(audio.url) == intent.videoId
                    if (named) audio.copy(title = intent.title) else audio
                }
                if (state.audios == next) state else commitDelta(state, AudiosDelta(state.audios, next))
            }
            is SchedulerIntent.SetPlaylists ->
                if (state.playlists == intent.entries) state else commitDelta(state, PlaylistsDelta(state.playlists, intent.entries, intent.editKey))
            is SchedulerIntent.SetBedtimeDevices ->
                settingsUnit(state, "Close the app at sleep time: " + intent.devices.label.lowercase()) { it.copy(bedtimeDevices = intent.devices) }
            is SchedulerIntent.SetWorkplaceSetups ->
                if (state.workplaceSetups == intent.entries) state
                else commitDelta(state, WorkplaceSetupsDelta(state.workplaceSetups, intent.entries, intent.editKey))
            is SchedulerIntent.SetContextDefaults ->
                if (state.contextDefaults == intent.entries) state
                else commitDelta(state, ContextDefaultsDelta(state.contextDefaults, intent.entries))
            is SchedulerIntent.SetQuotas -> {
                val withIds =
                    org.example.project.scheduler.domain.QuotaDomain.assignQuotaIds(intent.entries)
                        .map(org.example.project.scheduler.domain.QuotaDomain::healed)
                if (state.quotas == withIds) state else commitDelta(state, QuotasDelta(state.quotas, withIds, intent.editKey))
            }
            is SchedulerIntent.StartChrono -> reduceChronoTransition(state, intent.id) {
                ChronoDomain.started(it, intent.nowMillis)
            }
            is SchedulerIntent.PauseChrono -> reduceChronoTransition(state, intent.id) {
                ChronoDomain.paused(it, intent.nowMillis)
            }
            is SchedulerIntent.ResetChrono -> reduceChronoTransition(state, intent.id, ChronoDomain::reset)
            is SchedulerIntent.NudgeTimerRemaining -> reduceTimerTransition(state, intent.id, unit = true) {
                TimerDomain.nudged(it, intent.deltaMillis, intent.nowMillis)
            }
            is SchedulerIntent.SetScreenBreaks ->
                if (state.screenBreaks == intent.screenBreaks) state
                else state.copy(screenBreaks = intent.screenBreaks)
            is SchedulerIntent.RefreshSchedule ->
                // An abandoned fill returns THE STATE IT WAS GIVEN — the same instance, so
                // [TaskSchedulerViewModel.dispatch] publishes nothing, saves nothing and does not retry.
                abandonable(state) {
                    reduceRefreshSchedule(
                        state, intent.nowMillis, intent.horizonCapMillis, intent.searchMillis, intent.seeds,
                        intent.generation, intent.instant, keepPrevious = intent.keepPrevious, bank = intent.bank,
                    )
                }
            is SchedulerIntent.RepairSchedule -> abandonable(state) { reduceRepairSchedule(state, intent) }
            is SchedulerIntent.PlaceInWindows ->
                if (state.script.windows === intent.windows) state else state.copy(script = state.script.copy(windows = intent.windows))
            is SchedulerIntent.EditScript -> reduceEditScript(state, intent)
            is SchedulerIntent.RunScript -> abandonable(state) { reduceRunScript(state, intent) }
            is SchedulerIntent.ExtendSchedule ->
                abandonable(state) {
                    reduceExtendSchedule(
                        state, intent.nowMillis, intent.horizonCapMillis, intent.searchMillis, intent.generation,
                        intent.seeds, intent.unrollOnly, intent.line,
                    )
                }
            is SchedulerIntent.PublishPlanStep -> reducePublishPlanStep(state, intent)
            is SchedulerIntent.EndPlanRun -> reduceEndPlanRun(state, intent)
            is SchedulerIntent.AdoptScheduleRules -> reduceAdoptScheduleRules(state, intent)
            is SchedulerIntent.AdvanceSchedule ->
                commitRecordChanges(state, advanceSchedule(state, intent.nowMillis))
            is SchedulerIntent.ForceTaskSwitch -> reduceForceTaskSwitch(state, intent.nowMillis, intent.rules)
            is SchedulerIntent.ForceTaskStart -> reduceForceTaskStart(state, intent.taskId)
            is SchedulerIntent.SetSoundVolume -> {
                val volume = if (intent.volume.isNaN()) state.soundVolume else intent.volume.coerceIn(0.0, 1.0)
                settingsUnit(state, "Global volume", coalesceKey = "setting/volume") {
                    if (it.soundVolume == volume) it else it.copy(soundVolume = volume)
                }
            }
            is SchedulerIntent.SetAutomaticSchedule ->
                settingsUnit(state, if (intent.enabled) "Auto schedule on" else "Auto schedule off") {
                    if (it.automaticSchedule == intent.enabled) it else it.copy(automaticSchedule = intent.enabled)
                }
            is SchedulerIntent.SetLineMode -> reduceSetLineMode(state, intent.mode, intent.on)
            is SchedulerIntent.SetModeAction ->
                settingsUnit(state, "What mode \"${intent.mode.title}\" switches") {
                    val actions = LineModes.withAction(it.modeActions, intent.mode, intent.on, intent.does)
                    if (actions == it.modeActions) it else it.copy(modeActions = actions)
                }
            is SchedulerIntent.SetMinimumTimeWeight ->
                minimumTimeWeightOf(intent.weight).let { weight ->
                    settingsUnit(state, "Minimum time weight", coalesceKey = "setting/minimum-time-weight") {
                        if (weight == it.minimumTimeWeight) it else it.copy(minimumTimeWeight = weight)
                    }
                }
            is SchedulerIntent.SetUserRules -> {
                val text = intent.text.trim().let { if (it.isEmpty()) "" else it + '\n' }
                val refused = if (text == state.userRules) null else org.example.project.scheduler.domain.UserRules.check(state, text, clock.nowMillis())
                if (refused != null) {
                    org.example.project.scheduler.domain.EditRefusal.refused(state, state.copy(userRules = text), "Rules not saved", refused)
                } else {
                    settingsUnit(state, "Rules") { if (it.userRules == text) it else it.copy(userRules = text) }
                }
            }
            is SchedulerIntent.SetDatabaseLimits ->
                settingsUnit(state, "Memory limits", coalesceKey = "setting/memory-limits") {
                    it.copy(
                        serverDatabaseLimitBytes =
                            intent.serverBytes?.let(org.example.project.scheduler.domain.ServerBudget::serverLimitOf) ?: it.serverDatabaseLimitBytes,
                        deviceDatabaseLimitBytes =
                            intent.deviceBytes?.let(org.example.project.scheduler.domain.ServerBudget::deviceLimitOf) ?: it.deviceDatabaseLimitBytes,
                    ).let { next -> if (next == it) it else next }
                }
            is SchedulerIntent.SetSoundMuted ->
                settingsUnit(state, if (intent.muted) "Sound off" else "Sound on") {
                    if (it.soundMuted == intent.muted) it else it.copy(soundMuted = intent.muted)
                }
            is SchedulerIntent.SetPopupsFarFromBottomRight ->
                settingsUnit(state, if (intent.on) "Pop-ups far from the bottom right" else "Pop-ups anywhere") {
                    if (it.popupsFarFromBottomRight == intent.on) it else it.copy(popupsFarFromBottomRight = intent.on)
                }
            is SchedulerIntent.SetPlanResources ->
                (intent.q?.takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0)).let { q ->
                    settingsUnit(state, "Allocated resources", coalesceKey = "setting/plan-resources") {
                        if (q == it.planResources) it else it.copy(planResources = q)
                    }
                }
            is SchedulerIntent.SetShowScreenBreaks ->
                settingsUnit(state, if (intent.show) "Show eye breaks" else "Hide eye breaks") {
                    if (it.showScreenBreaks == intent.show) it else it.copy(showScreenBreaks = intent.show)
                }
            is SchedulerIntent.SetShowReminders ->
                settingsUnit(state, if (intent.show) "Show reminders" else "Hide reminders") {
                    if (it.showReminders == intent.show) it else it.copy(showReminders = intent.show)
                }
            is SchedulerIntent.SetCalendarDayMode ->
                settingsUnit(state, "Calendar display") {
                    if (it.calendarDayMode == intent.dayMode) it else it.copy(calendarDayMode = intent.dayMode)
                }
            is SchedulerIntent.SetNotificationVoice ->
                settingsUnit(state, if (intent.enabled) "Voice on" else "Voice off") {
                    if (it.notificationVoiceEnabled == intent.enabled) it else it.copy(notificationVoiceEnabled = intent.enabled)
                }
            is SchedulerIntent.SetNotificationsEnabled ->
                settingsUnit(state, if (intent.enabled) "Notifications on" else "Notifications off") {
                    if (it.notificationsEnabled == intent.enabled) it else it.copy(notificationsEnabled = intent.enabled)
                }
            is SchedulerIntent.RecordExternal ->
                if (intent.before == intent.after) state
                else commitDelta(
                    state,
                    ExternalDelta(intent.key, intent.before, intent.after, intent.label, intent.coalesceKey, intent.runStart),
                    // User rule 2026-11-21: a Search bar's keystroke is in a list of its own, walked by its bar alone.
                    // User rule 2026-11-22: the keyboard moving to a pop-up is a position, with the moves of the focus.
                    when {
                        intent.key.startsWith(ExternalKeys.SEARCH_TEXT) -> HistoryCategory.SearchText
                        intent.key == ExternalKeys.POPUP -> HistoryCategory.WindowNav
                        else -> HistoryCategory.Main
                    },
                )
            is SchedulerIntent.WalkSearchText -> walkSearchText(state, intent.key, intent.back, intent.shown)
            is SchedulerIntent.InDefaultSubtree -> reduceInDefaultSubtree(state, intent.inner, intent.section)
            is SchedulerIntent.InSearchSubtree ->
                reduceInSearchSubtree(state, intent.inner, intent.listId, intent.readOnly, intent.window, intent.section)
            is SchedulerIntent.EndSearchSelection ->
                if (intent.section !in state.searchSelections) state
                else state.copy(searchSelections = state.searchSelections - intent.section)
            is SchedulerIntent.SetDefaultLevel ->
                if (intent.level < 2) state
                else org.example.project.scheduler.domain.DefaultLevels.withLevel(state.defaultLevels, intent.kind, intent.level, intent.row).let { rows ->
                    settingsUnit(state, "Default of a default", coalesceKey = "setting/default-level/" + intent.kind + "/" + intent.level) {
                        if (rows == it.defaultLevels) it else it.copy(defaultLevels = rows)
                    }
                }
            is SchedulerIntent.SetHeld -> {
                val next = if (intent.on) (state.heldValues + intent.id).distinct() else state.heldValues - intent.id
                if (next == state.heldValues) state else state.copy(heldValues = next)
            }
            is SchedulerIntent.SetAssociated -> elementsUnit(state, "Associations") {
                val s = org.example.project.scheduler.domain.Associations.withList(it, intent.element, intent.keys)
                // A "New …" row set by hand holds its own value, empty or not ([ElementDefaults.held]).
                val mark = org.example.project.scheduler.domain.ElementDefaults.heldId(intent.element, org.example.project.scheduler.domain.SearchDomain.AddedAction.ElementAssociations)
                if (!org.example.project.scheduler.domain.ElementDefaults.isCreationKey(intent.element) || mark in s.heldValues) s else s.copy(heldValues = s.heldValues + mark)
            }
            is SchedulerIntent.SetAssociatedIn -> elementsUnit(state, "Associations") { org.example.project.scheduler.domain.Associations.withHaving(it, intent.element, intent.keys) }
            is SchedulerIntent.Dissociate -> elementsUnit(state, "Associations") { org.example.project.scheduler.domain.Associations.apart(it, intent.element, intent.others) }
            is SchedulerIntent.SetElementLists ->
                settingsUnit(state, "Lists of an element") { org.example.project.scheduler.domain.ElementLists.with(it, intent.element, intent.lists) }
            is SchedulerIntent.SetElementCategories -> {
                val categories = org.example.project.scheduler.domain.ElementCategories
                val now = categories.of(state, intent.element).toSet()
                val wanted = intent.keys.toSet()
                val changed = (now - wanted) + (wanted - now)
                val objects = state.categories.mapTo(HashSet()) { org.example.project.scheduler.domain.ElementTree.categoryKey(it.id) }
                // A category object is carried as it always was; any other element is a row.
                // So is the task it is under in the tree, taken out of it there.
                val parents = categories.treeCategories(state, intent.element).toSet()
                val carried = changed.filter { it in objects || (it in parents && it !in wanted) }.fold(state) { s, category ->
                    org.example.project.scheduler.domain.ElementTree.parentIntents(s, listOf(intent.element), category, on = category in wanted).fold(s) { acc, i -> reduce(acc, i) }
                }
                elementsUnit(carried, "Categories") { s ->
                    changed.filter { it !in objects }.fold(s) { acc, c -> categories.with(acc, intent.element, c, on = c in wanted) }
                }
            }
            is SchedulerIntent.SetCategoryMembers -> {
                val categories = org.example.project.scheduler.domain.ElementCategories
                val tree = org.example.project.scheduler.domain.ElementTree
                val now = categories.membersOf(state, intent.category).toSet()
                val wanted = intent.keys.filterTo(LinkedHashSet()) { categories.canBe(it, intent.category) }
                val (added, taken) = (wanted - now) to (now - wanted)
                fun carried(s: SchedulerState, keys: Collection<String>, on: Boolean) =
                    if (keys.isEmpty()) s else tree.parentIntents(s, keys.toList(), intent.category, on = on).fold(s) { acc, i -> reduce(acc, i) }
                if (state.categories.any { tree.categoryKey(it.id) == intent.category }) carried(carried(state, added, true), taken, false)
                else elementsUnit(carried(state, taken.filter { intent.category in categories.treeCategories(state, it) }, false), "Elements of a category") { s ->
                    (added + taken).fold(s) { acc, key -> categories.with(acc, key, intent.category, on = key in added) }
                }
            }
            is SchedulerIntent.SetElementPriority ->
                settingsUnit(state, "Priority of an element", coalesceKey = "setting/element-priority/" + intent.elements.sorted().joinToString(",")) {
                    org.example.project.scheduler.domain.ElementPriorities.with(it, intent.elements, intent.share)
                }
            is SchedulerIntent.AddTimerTo -> {
                val keys = intent.elements.filterNot(org.example.project.scheduler.domain.ElementDefaults::isCreationKey)
                if (keys.isEmpty()) state else {
                    val id = org.example.project.scheduler.domain.TimerDomain.mintTimerId(state.timers.map { it.id })
                    val made = reduce(state, SchedulerIntent.SetTimers(state.timers + org.example.project.scheduler.domain.NewElementDefaults.newTimer(state.newTimerDefaults, id)))
                    keys.fold(made) { s, key -> org.example.project.scheduler.domain.Associations.with(s, key, org.example.project.scheduler.domain.SearchDomain.Kind.Timer.name + "/" + id, on = true) }
                }
            }
            SchedulerIntent.AnotherDagRound ->
                settingsUnit(state, "Category DAG calculation round") { org.example.project.scheduler.domain.TaskDag.oneMoreRound(it) }
            is SchedulerIntent.SetCategorySubList ->
                settingsUnit(state, "Category sub-list") { org.example.project.scheduler.domain.ElementCategories.withSubList(it, intent.anchors, intent.members) }
            is SchedulerIntent.SetGraphRules ->
                settingsUnit(state, "Graph rules") { org.example.project.scheduler.domain.GraphRules.with(it, intent.element, intent.kind, intent.others) }
            is SchedulerIntent.SetElementFormula -> reduceSetElementFormula(state, intent)
            is SchedulerIntent.QuickAddChild -> {
                val formulas = org.example.project.scheduler.domain.GraphFormulas
                val formula = org.example.project.scheduler.domain.GraphFormulaText.encode(formulas.withParent(state, intent.child, intent.parent, on = true))
                val list = if (intent.withSiblings) formulas.siblingsList(state, intent.parent) else null
                if (intent.parent in formulas.parentsOf(state, intent.child)) state
                else reduceSetElementFormula(state, SchedulerIntent.SetElementFormula(intent.child, formula), "Add a child") { formulas.besideSiblings(it, intent.child, intent.parent, list) }
            }
            is SchedulerIntent.SetSubListNodes ->
                elementsUnit(state, "Nodes of a sub-list") { org.example.project.scheduler.domain.ElementCategories.withSubListNodes(it, intent.list, intent.nodes) }
            is SchedulerIntent.ClearCategoryPriority ->
                settingsUnit(state, "Clear relative priority") { org.example.project.scheduler.domain.ElementCategories.withPriority(it, intent.taskId, intent.relativeTo, null) }
            is SchedulerIntent.SetDisplayModes -> {
                val next = org.example.project.scheduler.domain.ElementDisplayModes.withMode(state.displayModes, intent.elements, intent.mode)
                if (next == state.displayModes) state else state.copy(displayModes = next)
            }
            is SchedulerIntent.PublishDeviceWindows -> {
                val next = org.example.project.scheduler.domain.DeviceWindows.publish(
                    state.deviceWindows, SchedulerState.deviceIdTag(), intent.rows, intent.whole,
                )
                if (next == state.deviceWindows) state else state.copy(deviceWindows = next)
            }
            is SchedulerIntent.SetSearchExpanded ->
                if (state.searchExpanded[intent.window].orEmpty() == intent.cells) state
                else state.copy(searchExpanded = state.searchExpanded + (intent.window to intent.cells))
            is SchedulerIntent.RenameTask -> reduceRenameTask(state, intent.taskId, intent.title)
            is SchedulerIntent.SetDefaultSubtreeCellBound ->
                reduceSetDefaultSubtreeCellBound(state, intent.cellId, intent.bound)
            is SchedulerIntent.SetDefaultSubtreeEnabled ->
                settingsUnit(state, if (intent.enabled) "Default sub-tree on" else "Default sub-tree off") {
                    if (it.defaultSubtreeEnabled == intent.enabled) it else it.copy(defaultSubtreeEnabled = intent.enabled)
                }
            is SchedulerIntent.AddDefaultSubtree -> reduceAddDefaultSubtree(state, intent.cellIds)
            is SchedulerIntent.SetSleepSchedule -> reduceSetSleepSchedule(state, intent.sleep, intent.todayEpochDay)
            is SchedulerIntent.SetSleepMode ->
                if (!intent.byUser) reduceSetSleepMode(state, intent.sleepingUntilMillis)
                else settingsUnit(state, if (intent.sleepingUntilMillis != null) "Sleep" else "Work") {
                    reduceSetSleepMode(it, intent.sleepingUntilMillis)
                }
            is SchedulerIntent.MaterializePastSleep -> materializePastSleep(state, intent.ranges)
            is SchedulerIntent.ModesOverBlocksAt -> reduceModesOverBlocks(state, intent.atMillis, intent.mode)
            is SchedulerIntent.RemoveWorkTheModesRefused ->
                stripRecords(
                    stripRecords(state, intent.withoutEyes, affects = { it.onScreen && !doneWithoutScreen(state, it.id) }), intent.withoutTask, affects = { true },
                ).let { stripped ->
                    if (stripped === state) state
                    // (what the user's rules put there because of that work goes with it)
                    else throughTheRules(state, stripped, stripped.panels).let { (s, panels) ->
                        commitRecordChanges(state, if (panels === s.panels) s else s.copy(panels = panels))
                    }
                }
            is SchedulerIntent.AddTaskPanel -> reduceAddTaskPanel(state, intent)
            is SchedulerIntent.AddCalendarElements -> reduceAddCalendarElements(state, intent.drafts)
            is SchedulerIntent.AddRestrictivePeriod -> reduceAddRestrictivePeriod(state, intent)
            is SchedulerIntent.UpdateTaskPanel -> asSeen(state, listOf(intent.id)).let { (s, names) -> reduceUpdateTaskPanel(s, intent.copy(id = names.getValue(intent.id))) }
            is SchedulerIntent.PinRecordAsPanel -> reducePinRecord(state, intent)
            is SchedulerIntent.RemoveTaskPanel -> asSeen(state, listOf(intent.id)).let { (s, names) -> reduceRemoveBlocks(s, names.values.toSet(), emptyList(), label = "Remove panel") }
            is SchedulerIntent.SetPanelWeights -> reduceSetPanelWeights(state, intent)
            is SchedulerIntent.SetPanelPresence -> reduceSetPanelPresence(state, intent)
            is SchedulerIntent.SetPanelsCategory -> reduceSetPanelsCategory(state, intent)
            is SchedulerIntent.RemoveTaskPanels -> asSeen(state, intent.ids).let { (s, names) -> reduceRemoveBlocks(s, names.values.toSet(), intent.others, label = "Remove block") }
            is SchedulerIntent.ReplaceTaskPanels -> asSeen(state, intent.removeIds).let { (s, names) -> reduceReplaceTaskPanels(s, intent.copy(removeIds = intent.removeIds.map(names::getValue))) }
            is SchedulerIntent.DragBlock ->
                when (val move = intent.move) {
                    is SchedulerIntent.UpdateTaskPanel -> asSeen(state, listOf(move.id)).let { (s, names) -> reduceDragBlock(s, intent.copy(move = move.copy(id = names.getValue(move.id)))) }
                    is SchedulerIntent.ReplaceTaskPanels -> asSeen(state, move.removeIds).let { (s, names) -> reduceDragBlock(s, intent.copy(move = move.copy(removeIds = move.removeIds.map(names::getValue)))) }
                    else -> reduceDragBlock(state, intent)
                }
            is SchedulerIntent.RecordDrag -> reduceRecordDrag(state, intent)
            is SchedulerIntent.RemoveRecordPeriod ->
                reduceRemoveBlocks(state, emptySet(), listOf(SchedulerIntent.LineInterval(intent.taskId, "", intent.startEpochMillis, intent.endEpochMillis)), label = "Remove work")
            is SchedulerIntent.RemovePastTasks -> reduceRemovePastTasks(state, intent.nowMillis)
            is SchedulerIntent.FocusWindow -> reduceFocusWindow(state, intent.window, intent.instance)
            is SchedulerIntent.MadeIn -> reduceMadeIn(state, intent)
            is SchedulerIntent.SetCalendarFocus ->
                reduceFocusWindow(state, if (intent.focused) HistoryWindow.Calendar else HistoryWindow.Tree, "")
            is SchedulerIntent.SelectInWindow -> reduceSelectInWindow(state, intent)
            SchedulerIntent.ToggleCalendarOverlap -> state.copy(overlapArmed = !state.overlapArmed)
            is SchedulerIntent.BeginEdit -> reduceBeginEdit(state, intent)
            is SchedulerIntent.UpdateEditText -> reduceUpdateEditText(state, intent.text)
            is SchedulerIntent.SetEditMode -> reduceSetEditMode(state, intent.mode)
            is SchedulerIntent.PickTaskFromMenu -> reducePickTaskFromMenu(state, intent.taskId)
            SchedulerIntent.SelectCreateAssignTask -> reduceSelectCreateAssignTask(state)
            is SchedulerIntent.PickTitleSuggestion -> reducePickTitleSuggestion(state, intent.title)
            SchedulerIntent.CancelEdit -> reduceCancelEdit(state)
            is SchedulerIntent.NavigateSelection -> reduceNavigateSelection(state, intent.direction, intent.shift)
            is SchedulerIntent.CycleMainSelection -> reduceCycleMainSelection(state, intent.forward)
            SchedulerIntent.SelectFirstChild -> reduceSelectFirstChild(state)
            SchedulerIntent.SelectAllVisibleCells -> reduceSelectAllVisible(state)
            SchedulerIntent.CopySelection -> reduceCopySelection(state)
            SchedulerIntent.CutSelection -> reduceCutSelection(state)
            is SchedulerIntent.SetDeepCopyMaxDepth -> {
                val depth = intent.depth.coerceIn(SchedulerDomain.DEEP_COPY_DEPTH_RANGE)
                settingsUnit(state, "Deep copy settings", coalesceKey = DEEP_COPY_SETTINGS) {
                    if (it.deepCopyMaxDepth == depth) it else it.copy(deepCopyMaxDepth = depth)
                }
            }
            is SchedulerIntent.SetNewAlarmDefaults ->
                NewElementDefaults.alarmDefaults(intent.defaults).let { defaults ->
                    settingsUnit(state, "Default alarm", coalesceKey = "setting/default-alarm") {
                        if (defaults == it.newAlarmDefaults) it else it.copy(newAlarmDefaults = defaults)
                    }
                }
            is SchedulerIntent.SetNewTimerDefaults ->
                NewElementDefaults.timerDefaults(intent.defaults).let { defaults ->
                    settingsUnit(state, "Default timer", coalesceKey = "setting/default-timer") {
                        if (defaults == it.newTimerDefaults) it else it.copy(newTimerDefaults = defaults)
                    }
                }
            is SchedulerIntent.SetNewQuotaDefaults ->
                NewElementDefaults.quotaDefaults(intent.defaults).let { defaults ->
                    settingsUnit(state, "Default quota", coalesceKey = "setting/default-quota") {
                        if (defaults == it.newQuotaDefaults) it else it.copy(newQuotaDefaults = defaults)
                    }
                }
            is SchedulerIntent.SetNewWorkplaceDefaults ->
                NewElementDefaults.workplaceDefaults(intent.defaults).let { defaults ->
                    settingsUnit(state, "Default workplace setup", coalesceKey = "setting/default-workplace") {
                        if (defaults == it.newWorkplaceDefaults) it else it.copy(newWorkplaceDefaults = defaults)
                    }
                }
            is SchedulerIntent.SetNewReminderDefaults ->
                NewElementDefaults.reminderDefaults(intent.defaults).let { defaults ->
                    settingsUnit(state, "Default reminder", coalesceKey = "setting/default-reminder") {
                        if (defaults == it.newReminderDefaults) it else it.copy(newReminderDefaults = defaults)
                    }
                }
            is SchedulerIntent.SetNewAlarmTimes ->
                intent.times.healed().let { times ->
                    settingsUnit(state, "Default alarm times", coalesceKey = "setting/alarm-times") {
                        if (times == it.newAlarmTimes) it else it.copy(newAlarmTimes = times)
                    }
                }
            is SchedulerIntent.SetNewTaskDefaults ->
                intent.defaults.healed().let { defaults ->
                    settingsUnit(state, "Default task", coalesceKey = "setting/default-task") {
                        if (defaults == it.newTaskDefaults) it else it.copy(newTaskDefaults = defaults)
                    }
                }
            is SchedulerIntent.SetCategoryQuotasProgressOn ->
                settingsUnit(state, "Category quotas") { s ->
                    val on = intent.progressOn.distinct().filter { id -> s.categories.any { it.id == id } }
                    val ids = intent.categoryIds.toSet()
                    val next = s.categories.map { c -> if (c.id in ids && c.quotasProgressOn != on - c.id) c.copy(quotasProgressOn = on - c.id) else c }
                    if (next == s.categories) s else s.copy(categories = next)
                }
            is SchedulerIntent.SetCategoryStopsQuotas ->
                settingsUnit(state, "Category quotas") { s ->
                    val stops = intent.quotaIds.distinct().filter { id -> s.quotas.any { it.id == id } }
                    val ids = intent.categoryIds.toSet()
                    val next = s.categories.map { c -> if (c.id in ids && c.stopsQuotas != stops) c.copy(stopsQuotas = stops) else c }
                    if (next == s.categories) s else s.copy(categories = next)
                }
            is SchedulerIntent.SetNewReminderTimes ->
                intent.times.healed().let { times ->
                    settingsUnit(state, "Default reminder times", coalesceKey = "setting/reminder-times") {
                        if (times == it.newReminderTimes) it else it.copy(newReminderTimes = times)
                    }
                }
            is SchedulerIntent.SetDeepCopyUnlimited ->
                settingsUnit(state, "Deep copy settings", coalesceKey = DEEP_COPY_SETTINGS) {
                    if (it.deepCopyUnlimited == intent.unlimited) it else it.copy(deepCopyUnlimited = intent.unlimited)
                }
            is SchedulerIntent.SetGlobalShortcutBinding ->
                reduceSetGlobalShortcutBinding(state, intent.shortcut, intent.binding)
            is SchedulerIntent.SetCopyOptions -> {
                val o = intent.options
                settingsUnit(state, "Deep copy settings", coalesceKey = DEEP_COPY_SETTINGS) {
                    if (it.copyIncludeIds == o.includeIds &&
                        it.copyPriorityTables == o.priorityTables &&
                        it.copyIncludeText == o.includeText &&
                        it.copyIncludePriorityPercentages == o.includePriorityPercentages &&
                        it.copyIncludeMinimumTime == o.includeMinimumTime &&
                        it.copyIncludeTitles == o.includeTitles &&
                        it.copyExcludeTitle == o.excludeTitle
                    ) {
                        it
                    } else {
                        it.copy(
                            copyIncludeIds = o.includeIds,
                            copyPriorityTables = o.priorityTables,
                            copyIncludeText = o.includeText,
                            copyIncludePriorityPercentages = o.includePriorityPercentages,
                            copyIncludeMinimumTime = o.includeMinimumTime,
                            copyIncludeTitles = o.includeTitles,
                            copyExcludeTitle = o.excludeTitle,
                        )
                    }
                }
            }
            is SchedulerIntent.PasteTree -> reducePasteTree(state, intent.text)
            is SchedulerIntent.RecordNotification -> reduceRecordNotification(state, intent)
            is SchedulerIntent.RecordSupabaseUsage -> reduceRecordSupabaseUsage(state, intent)
            is SchedulerIntent.MergePeerHistory -> reduceMergePeerHistory(state, intent)
            is SchedulerIntent.AddDeviceData ->
                org.example.project.scheduler.sync.DeviceData.into(state, intent.guestPayload, intent.guestId, intent.fresh, clock.nowMillis())
            // An Edit Mode session's keystrokes are the one history open while it is: every change walk is its walk then.
            SchedulerIntent.Undo ->
                if (state.editSession != null) undoIn(state, Pin.Edit) else undoIn(state, Pin.changesOf(state))
            SchedulerIntent.Redo ->
                if (state.editSession != null) redoIn(state, Pin.Edit) else redoIn(state, Pin.changesOf(state))
            SchedulerIntent.UndoAll -> undoIn(state, if (state.editSession != null) Pin.Edit else Pin.AllChanges)
            SchedulerIntent.RedoAll -> redoIn(state, if (state.editSession != null) Pin.Edit else Pin.AllChanges)
            SchedulerIntent.UndoSelection -> undoIn(state, Pin.selectionsOf(state))
            SchedulerIntent.RedoSelection -> redoIn(state, Pin.selectionsOf(state))
            SchedulerIntent.UndoPosition -> undoIn(state, Pin.AllPositions)
            SchedulerIntent.RedoPosition -> redoIn(state, Pin.AllPositions)
            SchedulerIntent.UndoFocus -> undoIn(state, Pin.FocusMoves)
            SchedulerIntent.RedoFocus -> redoIn(state, Pin.FocusMoves)
        }
    }

    /**
     * Whether the fill stamped [generation] has been superseded. Generation **0** never is: it is what the
     * in-reducer re-plans answering a press carry, and a press must be in the state before it returns — so
     * that rule is held here, where every fill passes, rather than in whichever seam was installed.
     */
    private fun abandoned(generation: Long): Boolean = generation != 0L && generation != CALCULATED && planAbandoned(generation)

    /** The generation of a plan that is calculated in the frame that asks for it ([calculatedPlanOf]): nobody's run, never superseded. */
    private const val CALCULATED: Long = Long.MIN_VALUE

    /**
     * Run [plan] unless it is abandoned part-way ([planAbandoned]), in which case [state] is handed back
     * untouched: a superseded fill leaves no trace at all, not even the records its advance had banked (the
     * next tick banks them again).
     */
    private inline fun abandonable(state: SchedulerState, plan: () -> SchedulerState): SchedulerState =
        try {
            plan()
        } catch (abandoned: PlanAbandoned) {
            state
        }

    /**
     * User rule 2026-11-22: **a pin — one walk over a history list.** Several pins walk the same units (a window's
     * `Ctrl+Z` and `Ctrl+Shift+Z` the same changes; a window's `Alt+←`, `Shift+Alt+←` and `Ctrl+Page Up` the same
     * positions), and they are unified by two rules:
     *  - **a unit undone by a pin is passed over by every other pin** — in both directions: only the pin that undid it
     *    redoes it ([HistoryUnit.undoneBy], [redoIn]);
     *  - **a new unit drops the units undone by every pin whose list it joins** — the redo branch of those pins, never
     *    another pin's ([dropsRedoOf], [commitDelta]), across every category the pin walks.
     * [id] is what a unit stores of the pin that undid it; [of] reads it back. `HistoryCategory.chords` is the
     * statement of the same mapping the History window filters on.
     */
    internal sealed class Pin(val id: String, val categories: List<HistoryCategory>) {
        /** Whether [unit] of [category] is on this pin's list. */
        abstract fun holds(category: HistoryCategory, unit: HistoryUnit): Boolean

        /** An Edit Mode session's keystrokes: the one walk while it is open. */
        data object Edit : Pin("edit", listOf(HistoryCategory.Edit)) {
            override fun holds(category: HistoryCategory, unit: HistoryUnit) = category == HistoryCategory.Edit
        }

        /**
         * `Ctrl+Z` outside an Edit Mode session: the **changes made in one window** (its copy [instance]) — the units of
         * [HistoryCategory.Main] and [HistoryCategory.Calendar] stamped with it, and nothing else (user rule 2026-11-12).
         * A unit stamped with no window was written before units knew theirs (or by a headless host): a calendar unit is
         * the calendar's, any other the tree's. A change made in **the left-side menu** or the window bar, which are no
         * window ([isAppWide]), is on no window's list: [AllChanges] alone walks it. What **the app** authored is on no
         * list at all ([Delta.authoredByApp], anomaly 2026-11-01).
         */
        data class WindowChanges(val window: HistoryWindow, val instance: String) :
            Pin("changes/" + window.name + "/" + instance, CHANGE_CATEGORIES) {
            override fun holds(category: HistoryCategory, unit: HistoryUnit) =
                category in CHANGE_CATEGORIES && !unit.delta.authoredByApp && !isAppWide(unit) &&
                    windowOf(category, unit) == window && unit.instance == instance
        }

        /** `Ctrl+Shift+Z` / `Ctrl+Shift+Y`: **every change**, whichever window it was made in (user rule 2026-11-12). */
        data object AllChanges : Pin("changes", CHANGE_CATEGORIES) {
            override fun holds(category: HistoryCategory, unit: HistoryUnit) =
                category in CHANGE_CATEGORIES && !unit.delta.authoredByApp
        }

        /**
         * `Alt+arrows`: the **selections of one window** (its copy [instance]). Which window a selection belongs to is read
         * off the delta ([positionOf]), never off the stamp: "go to task tree" pressed in the Search window selects a
         * cell of the TREE, and `Alt+←` in Search must not move the tree.
         */
        data class WindowSelections(val window: HistoryWindow, val instance: String) :
            Pin("selections/" + window.name + "/" + instance, listOf(HistoryCategory.Selection)) {
            override fun holds(category: HistoryCategory, unit: HistoryUnit): Boolean {
                if (category != HistoryCategory.Selection) return false
                val (w, i) = positionOf(unit.delta)
                return w == window && (i == null || i == instance)
            }
        }

        /** `Shift+Alt+arrows`: every selection of every window and every move of the focus, in the order made. */
        data object AllPositions : Pin("positions", listOf(HistoryCategory.Selection, HistoryCategory.WindowNav)) {
            override fun holds(category: HistoryCategory, unit: HistoryUnit) =
                category == HistoryCategory.Selection || category == HistoryCategory.WindowNav
        }

        /**
         * `Ctrl+Page Up/Down`: the moves of the focus between windows alone (user rule 2026-10-15) — not the keyboard
         * going to a pop-up, which `Shift+Alt` walks ([ExternalKeys.POPUP]).
         */
        data object FocusMoves : Pin("focus", listOf(HistoryCategory.WindowNav)) {
            override fun holds(category: HistoryCategory, unit: HistoryUnit) =
                category == HistoryCategory.WindowNav && unit.delta is FocusDelta
        }

        /**
         * User rule 2026-11-20: **the pin of a Search window's bar** — its keystroke units ([ExternalKeys.SEARCH_TEXT] +
         * frame id). No other pin walks them (user rule 2026-11-21: *"two pins can't share history units"*).
         */
        data class Bar(val key: String) : Pin("bar/" + key, listOf(HistoryCategory.SearchText)) {
            override fun holds(category: HistoryCategory, unit: HistoryUnit) =
                category == HistoryCategory.SearchText && (unit.delta as? ExternalDelta)?.key == key
        }

        companion object {
            /** The focused window's `Ctrl+Z`. */
            fun changesOf(state: SchedulerState): Pin = WindowChanges(state.focusedWindow, state.focusedInstance)

            /** The focused window's `Alt+arrows`. */
            fun selectionsOf(state: SchedulerState): Pin = WindowSelections(state.focusedWindow, state.focusedInstance)

            /** Every pin, read back from its [id]; null for one this build does not know. */
            fun of(id: String): Pin? {
                fun windowed(rest: String, make: (HistoryWindow, String) -> Pin): Pin? {
                    val name = rest.substringBefore('/')
                    val window = HistoryWindow.entries.firstOrNull { it.name == name } ?: return null
                    return make(window, rest.substringAfter('/', ""))
                }
                return when {
                    id == Edit.id -> Edit
                    id == AllChanges.id -> AllChanges
                    id == AllPositions.id -> AllPositions
                    id == FocusMoves.id -> FocusMoves
                    id.startsWith("changes/") -> windowed(id.removePrefix("changes/"), ::WindowChanges)
                    id.startsWith("selections/") -> windowed(id.removePrefix("selections/"), ::WindowSelections)
                    id.startsWith("bar/") -> Bar(id.removePrefix("bar/"))
                    else -> null
                }
            }
        }
    }

    /**
     * A unit undone before pins were recorded ([HistoryUnit.undoneBy] null): a change was undone by its window's
     * `Ctrl+Z` as far as the branch rule of then knew (a change orphaned only its window's redo), a bar's keystroke by its
     * bar, an Edit Mode keystroke by the session — and a position by any of the pins that walk it (null), which is how
     * every position walk treated it then.
     */
    internal fun legacyPinOf(category: HistoryCategory, unit: HistoryUnit): Pin? =
        when (category) {
            HistoryCategory.Edit -> Pin.Edit
            HistoryCategory.Main, HistoryCategory.Calendar ->
                if (unit.delta.authoredByApp || isAppWide(unit)) Pin.AllChanges
                else Pin.WindowChanges(windowOf(category, unit), unit.instance)
            HistoryCategory.SearchText -> (unit.delta as? ExternalDelta)?.key?.let { Pin.Bar(it) }
            HistoryCategory.Selection, HistoryCategory.WindowNav -> null
        }

    /** Every pin that walks [unit] of [category] — for a legacy position, any of them may redo it. */
    private fun pinsHolding(category: HistoryCategory, unit: HistoryUnit): List<Pin> =
        when (category) {
            HistoryCategory.Selection ->
                listOfNotNull(positionOf(unit.delta).first?.let { Pin.WindowSelections(it, positionOf(unit.delta).second ?: "") }, Pin.AllPositions)
            HistoryCategory.WindowNav -> listOf(Pin.AllPositions, Pin.FocusMoves).filter { it.holds(category, unit) }
            else -> listOfNotNull(legacyPinOf(category, unit))
        }

    /** Whether [pin] may redo [unit] of [category]: it undid it — or, undone before pins were recorded, it walks it. */
    private fun undidIt(pin: Pin, category: HistoryCategory, unit: HistoryUnit): Boolean {
        if (!unit.undone) return false
        unit.undoneBy?.let { return it == pin.id }
        val legacy = legacyPinOf(category, unit)
        return if (legacy != null) legacy == pin else pin.holds(category, unit)
    }

    /**
     * Rule 2 of [Pin]: whether committing [added] (of [addedCategory]) drops the undone [unit] of [category] — the pin
     * that undid it walks the new unit too, so its redo branch is gone.
     */
    private fun dropsRedoOf(category: HistoryCategory, unit: HistoryUnit, addedCategory: HistoryCategory, added: HistoryUnit): Boolean {
        if (!unit.undone) return false
        val undoers = unit.undoneBy?.let { listOfNotNull(Pin.of(it)) }
            ?: legacyPinOf(category, unit)?.let { listOf(it) }
            ?: pinsHolding(category, unit)
        return undoers.any { it.holds(addedCategory, added) }
    }

    /** The categories of the changes: what Ctrl+Z and Ctrl+Shift+Z walk. */
    private val CHANGE_CATEGORIES = listOf(HistoryCategory.Main, HistoryCategory.Calendar)

    /**
     * The window a change belongs to: its stamp, or - written before units knew theirs, or by a headless host - the
     * calendar for a calendar unit and the tree for any other, which is where each was undone from then.
     */
    internal fun windowOf(category: HistoryCategory, unit: HistoryUnit): HistoryWindow =
        unit.window ?: defaultWindowOf(category)

    internal fun defaultWindowOf(category: HistoryCategory): HistoryWindow =
        if (category == HistoryCategory.Calendar) HistoryWindow.Calendar else HistoryWindow.Tree

    /**
     * Whether [unit] was made outside every window. A unit of the menu's buttons is, whatever it is stamped with: the
     * ones made before [HistoryWindow.Menu] existed carry the window that happened to have the focus.
     */
    private fun isAppWide(unit: HistoryUnit): Boolean =
        unit.window == HistoryWindow.Menu ||
            (unit.delta as? ExternalDelta)?.key?.let { key ->
                // The window bar is no window either (anomaly 2026-11-04): what it changed was stamped with the window
                // that had the focus, which its own action then moved — and Ctrl+Z took back something else.
                key.startsWith(ExternalKeys.MENU) ||
                    key.startsWith(ExternalKeys.WINDOW) ||
                    key in ExternalKeys.WINDOW_BAR
            } == true

    /**
     * User rule 2026-11-22: **the pop-up holding the keyboard, as the position history says** — the address the newest
     * of this device's applied focus moves took the keyboard to, when that move is a pop-up's ([ExternalKeys.POPUP]);
     * null when it is a window's. What a new pop-up unit starts from, and what a move of the focus first takes back.
     */
    fun popupHolder(state: SchedulerState): String? {
        val me = deviceId()
        val newest = state.histories.forCategory(HistoryCategory.WindowNav).units.lastOrNull { it.ownedBy(me) && !it.undone }
        val delta = newest?.delta as? ExternalDelta ?: return null
        return if (delta.key == ExternalKeys.POPUP) delta.after else null
    }

    /** The label of the unit that gives the keyboard back from a pop-up to its window. */
    const val POPUP_LEFT_LABEL: String = "Back to the window"

    /** The label of the unit that takes the keyboard to a pop-up. */
    const val POPUP_LABEL: String = "Pop-up"

    /**
     * User rule 2026-11-20: **the pin of a Search window's bar** — this device's keystroke units of [key]
     * ([ExternalKeys.SEARCH_TEXT] + frame id), oldest first, each with its index in [HistoryCategory.SearchText], and how
     * many of them are applied: the pin stands after that many. Every other bar's keystrokes are another pin's, and no
     * other walk reaches these (user rule 2026-11-21: *"two pins can't share history units"*).
     */
    private class SearchTextPin(val units: List<Pair<Int, HistoryUnit>>, val at: Int) {
        val deltas: List<ExternalDelta> get() = units.map { it.second.delta as ExternalDelta }

        /** Whether [k] keystrokes applied is a text the user left the bar at: the newest, or one before a run's start. */
        fun stop(k: Int): Boolean = k == units.size || deltas[k].runStart

        /** The bar's text with [k] keystrokes applied. */
        fun text(k: Int): String? = if (k == 0) deltas.firstOrNull()?.before else deltas[k - 1].after
    }

    private fun searchTextPin(state: SchedulerState, key: String): SearchTextPin {
        val me = deviceId()
        val units =
            state.histories.forCategory(HistoryCategory.SearchText).units.withIndex()
                .filter { (_, u) -> u.ownedBy(me) && (u.delta as? ExternalDelta)?.key == key }
                .map { (i, u) -> i to u }
        // Walked by this pin alone, newest first both ways: the applied ones are a prefix.
        return SearchTextPin(units, units.indexOfLast { !it.second.undone } + 1)
    }

    /**
     * Where ↑ ([back]) or ↓ in the bar of [key] takes its pin: the previous text the user left the bar at (or the text
     * before the oldest keystroke kept), the next one — or null when the pin is already at that end of its walk, and the
     * key is then the list's (↓ to the row below, ↑ to the row above). [shown]: what the bar holds. A bar showing another
     * text than its pin's (a window opened again with its bar emptied) is given that text back by ↑ — the pin persists
     * with the bar (user rule 2026-11-21) — and moves nothing by ↓.
     */
    fun searchTextStep(state: SchedulerState, key: String, back: Boolean, shown: String? = null): Int? {
        val pin = searchTextPin(state, key)
        if (pin.units.isEmpty()) return null
        if (shown != null && pin.text(pin.at) != shown) return if (back) pin.at else null
        return if (back) (pin.at - 1 downTo 0).firstOrNull { it == 0 || pin.stop(it) }
        else (pin.at + 1..pin.units.size).firstOrNull { pin.stop(it) }
    }

    /**
     * [SchedulerIntent.WalkSearchText]: every keystroke between the pin and [searchTextStep]'s target undone or redone,
     * and ONE restore of the bar's text queued for `App` — not one a keystroke, which a long run would push past
     * [MAX_EXTERNAL_RESTORES].
     */
    private fun walkSearchText(state: SchedulerState, key: String, back: Boolean, shown: String? = null): SchedulerState {
        val target = searchTextStep(state, key, back, shown) ?: return state
        val pin = searchTextPin(state, key)
        // The bar shows another text: the pin's own is given back, nothing walked.
        if (shown != null && pin.text(pin.at) != shown) return state.withExternalRestore(key, from = shown, to = pin.text(pin.at))
        val me = deviceId()
        val now = clock.nowMillis()
        val history = state.histories.forCategory(HistoryCategory.SearchText)
        val units = history.units.toMutableList()
        pin.units.forEachIndexed { k, (index, unit) ->
            val undone = k >= target
            if (unit.undone != undone) {
                units[index] = unit.copy(undone = undone, undoneBy = Pin.Bar(key).id.takeIf { undone }, changedAtMillis = now)
            }
        }
        return state.copy(histories = state.histories.withCategory(HistoryCategory.SearchText, historyOf(units, me)))
            .withExternalRestore(key, from = pin.text(pin.at), to = pin.text(target))
    }

    /**
     * The window (and, for a per-copy selection, the copy) a selection unit is about. The tree's own selection
     * delta is the tree's; the others name their window.
     */
    private fun positionOf(delta: Delta): Pair<HistoryWindow?, String?> =
        when (delta) {
            is SetSelectionDelta -> HistoryWindow.Tree to null
            is ViewSelectionDelta -> delta.window to null
            is WindowSelectionDelta -> delta.window to delta.instance
            is FocusDelta -> delta.after to delta.afterInstance
            else -> null to null
        }

    /**
     * Append a posted notification to [SchedulerState.notificationLog], a **rolling tail** that keeps only the
     * most recent [SchedulerState.MAX_NOTIFICATION_LOG] entries (drops the oldest), exactly like
     * [reduceRecordSupabaseUsage] beside it.
     *
     * It was a frozen first-N audit until 2026-09-11 — once 1000 entries were in, this returned the same state
     * instance and every notification after was dropped. That is not a cap, it is an expiry date: the column
     * saturated on the release account at 2026-09-07 17:25:37 and would never have listed another cue, while
     * its surviving 1000 rows aged into a two-month-stale window nobody diagnoses against. The whole point of
     * the column is telling whether the cue the user just missed was one the app decided to send, and only the
     * RECENT end of the log can answer that.
     */
    private fun reduceRecordNotification(
        state: SchedulerState,
        intent: SchedulerIntent.RecordNotification,
    ): SchedulerState {
        val appended = state.notificationLog +
            NotificationLogEntry(intent.timeMillis, intent.title, intent.message, intent.cue, intent.spoken)
        val capped =
            if (appended.size > SchedulerState.MAX_NOTIFICATION_LOG) {
                appended.takeLast(SchedulerState.MAX_NOTIFICATION_LOG)
            } else {
                appended
            }
        return state.copy(notificationLog = capped)
    }

    /**
     * Append one Supabase call to [SchedulerState.supabaseUsageLog], a **rolling tail** that keeps only the most
     * recent [SchedulerState.MAX_SUPABASE_USAGE_LOG] entries (drops the oldest) — the same shape as
     * [reduceRecordNotification] beside it, and a per-device, non-syncing diagnostic just like it
     * (see [SchedulerIntent.RecordSupabaseUsage]).
     */
    private fun reduceRecordSupabaseUsage(
        state: SchedulerState,
        intent: SchedulerIntent.RecordSupabaseUsage,
    ): SchedulerState {
        val appended = state.supabaseUsageLog +
            SupabaseUsageEntry(
                timeMillis = intent.timeMillis,
                resource = intent.resource,
                operation = intent.operation,
                requestBytes = intent.requestBytes,
                responseBytes = intent.responseBytes,
                status = intent.status,
            )
        val capped =
            if (appended.size > SchedulerState.MAX_SUPABASE_USAGE_LOG) {
                appended.takeLast(SchedulerState.MAX_SUPABASE_USAGE_LOG)
            } else {
                appended
            }
        return state.copy(supabaseUsageLog = capped)
    }

    /**
     * PRD §4: open a cell's Edit Mode — or, when one is already open on that very cell, take the keystroke
     * that asked for it into the session that is already running.
     *
     * **The letters that open a session and the ones that follow it RACE, and this is where the race is
     * settled.** `onPreviewKeyEvent` reads the state of the last *composition*, and Compose delivers key
     * events without recomposing between them, so on a frame the app owes elsewhere (a fill, a big
     * derivation) the second letter is typed against a snapshot that still says "no session open" and
     * arrives here as a second [SchedulerIntent.BeginEdit] with its own `initialText`. Starting a fresh
     * session for it threw away everything typed before it — which is exactly the "the first letters are
     * missed" a slow frame produced. A live session on the same cell therefore **absorbs** the keystroke:
     * it is [SchedulerIntent.UpdateEditText] arriving by another route, so it is reduced as one, and the
     * letters land in the order they were typed however late the frame is.
     *
     * The same reasoning makes a re-entry with no text (a second Enter / double-click delivered against the
     * stale snapshot) a **no-op** rather than a restart: restarting recaptures `treeBefore`, which is the
     * baseline Escape and Rename revert to — a stale duplicate would quietly make the half-typed title the
     * thing that "was there before".
     */
    private fun reduceBeginEdit(state: SchedulerState, intent: SchedulerIntent.BeginEdit): SchedulerState {
        state.editSession?.takeIf { it.cellId == intent.cellId }?.let { live ->
            val typed = intent.initialText ?: return state
            return reduceUpdateEditText(state, live.draftText + typed)
        }
        if (!SchedulerDomain.isSelectableCell(state, intent.cellId)) return state
        val cell = state.cells[intent.cellId] ?: return state
        val currentTitle = cell.taskId?.let { state.tasks[it]?.title }.orEmpty()
        val draft = intent.initialText ?: currentTitle
        val typingToEdit = intent.initialText != null
        val selection = selectionFor(state, main = intent.cellId)
        val withSession =
            state.copy(
                editSession =
                    SchedulerEditSession(
                        cellId = intent.cellId,
                        renderVia = selection.renderVia,
                        draftText = draft,
                        // PRD §4 default: Change Task. A session opened straight in Rename mode needs the
                        // baseline that a switch INTO Rename would have captured, or leaving it would have
                        // nothing to revert to.
                        mode = intent.mode ?: CellEditMode.ChangeTask,
                        renameTreeBefore =
                            if (intent.mode == CellEditMode.Rename) state.captureTree() else null,
                        // PRD §4 default selection: typing into a cell defaults the id menu to the first
                        // eligible existing task whose title matches (reuse it), or "New task" when none
                        // matches; re-entering an assigned cell keeps its current task selected.
                        selectedAssignTaskId =
                            if (typingToEdit) {
                                SchedulerDomain.eligibleAssignTaskIds(state, intent.cellId, draft).firstOrNull()
                            } else {
                                cell.taskId
                            },
                        newTaskDraftId = null,
                        treeBefore = state.captureTree(),
                    ),
                selection = selection,
            )
        return if (typingToEdit) {
            commitEditText(withSession, draft)
        } else {
            withSession
        }
    }

    private fun reduceUpdateEditText(state: SchedulerState, text: String): SchedulerState {
        val session = state.editSession ?: return state
        if (text == session.draftText) return state
        // PRD §4 default selection: while typing in Change Task mode the id menu re-resolves to the first
        // eligible existing task whose title matches the text (reuse it), or "New task" when none matches.
        // User rule 2026-11-03: **every keystroke that names nothing is a new task**, so the calendar reads A, AB,
        // ABC; what debounces is the save and the push, never this. A blank text names nothing to make.
        val firstEligible =
            if (session.mode == CellEditMode.ChangeTask) {
                SchedulerDomain.eligibleAssignTaskIds(state, session.cellId, text).firstOrNull()
            } else {
                null
            }
        val reuseExisting = session.mode == CellEditMode.ChangeTask && firstEligible != null
        val withDraft =
            state.copy(
                editSession =
                    session.copy(
                        draftText = text,
                        selectedAssignTaskId =
                            if (session.mode == CellEditMode.ChangeTask) firstEligible else session.selectedAssignTaskId,
                        newTaskDraftId =
                            if (reuseExisting || (session.mode == CellEditMode.ChangeTask && text.isNotBlank())) null
                            else session.newTaskDraftId,
                    ),
            )
        val committed = commitEditText(withDraft, text)
        // Typing switched to reusing an existing task: the now cell-less "New task" draft leaves, what it held on
        // the timeline going to the task reused, mirroring PickTaskFromMenu (PRD §4).
        return if (reuseExisting) discardDraftTask(committed, session.newTaskDraftId, firstEligible) else committed
    }

    private fun commitEditText(base: SchedulerState, text: String): SchedulerState {
        val session = base.editSession ?: return base
        val applied = applyEditText(base, session, text)
        val withSession =
            applied.copy(
                editSession =
                    applied.editSession?.copy(draftText = text)
                        ?: session.copy(draftText = text),
            )
        // The delta is read off the edit ALREADY APPLIED, never by applying it a second time: this runs on
        // every keystroke and [applyEditText] is the whole naming path — the id resolution, the sub-list
        // minting, the weight seeding — so asking for it twice doubled what a letter costs on the frame it
        // lands in ([editTextDelta] is the same two readings, for the callers that have no applied state).
        val delta =
            TreeMutationDelta(
                before = base.captureTree(),
                after = applied.captureTree(),
                label = "Edit text",
            )
        return commitDelta(withSession, delta, HistoryCategory.Edit)
    }

    private fun reduceSetEditMode(state: SchedulerState, mode: CellEditMode): SchedulerState {
        val session = state.editSession ?: return state
        if (session.mode == mode) return state
        return when {
            session.mode == CellEditMode.Rename && mode == CellEditMode.ChangeTask -> {
                val baseline = session.renameTreeBefore ?: session.treeBefore
                state.applyTree(baseline).copy(
                    editSession =
                        session.copy(
                            mode = CellEditMode.ChangeTask,
                            renameTreeBefore = null,
                        ),
                )
            }
            mode == CellEditMode.Rename ->
                state.copy(
                    editSession =
                        session.copy(
                            mode = CellEditMode.Rename,
                            renameTreeBefore = state.captureTree(),
                        ),
                )
            else -> state.copy(editSession = session.copy(mode = mode))
        }
    }

    private fun reducePickTaskFromMenu(state: SchedulerState, taskId: TaskId): SchedulerState {
        val session = state.editSession ?: return state
        val cellId = session.cellId
        assignRefusal(state, cellId, taskId)?.let { return it }
        val title = state.tasks[taskId]?.title.orEmpty()
        val assigned = commitDelta(state, assignTaskIdDelta(state, cellId, taskId), HistoryCategory.Edit)
        val withDraft =
            assigned.copy(
                editSession =
                    session.copy(
                        draftText = title,
                        selectedAssignTaskId = taskId,
                        newTaskDraftId = null,
                    ),
            )
        val committed =
            if (title != session.draftText) {
                commitDelta(withDraft, editTextDelta(withDraft, title), HistoryCategory.Edit)
            } else {
                withDraft
            }
        // Reusing an existing task abandons the "New task" draft created while typing. If a scheduling
        // tick had meanwhile given that draft a calendar panel, [purgeOrphanTasks] would keep the now
        // cell-less draft alive through it, leaving a stray task with the same title (PRD §4: picking a
        // suggestion must not create a new task id). The draft leaves; its panels are the picked task's now.
        return discardDraftTask(committed, session.newTaskDraftId, taskId)
    }

    /**
     * Remove an abandoned "New task" draft [draftId] (an editing artifact) once it is no longer pointed at
     * by any cell: what it holds on the timeline is [heir]'s from now on, then the task is purged. A no-op
     * when [draftId] is null or the task is still referenced by a cell.
     */
    private fun discardDraftTask(state: SchedulerState, draftId: TaskId?, heir: TaskId): SchedulerState {
        if (draftId == null) return state
        if (state.cells.values.any { it.taskId == draftId }) return state
        val title = state.tasks[heir]?.title.orEmpty()
        return SchedulerDomain.purgeOrphanTasks(
            state.copy(panels = state.panels.map { if (it.taskId == draftId) it.copy(taskId = heir, title = title) else it }),
        )
    }

    private fun reduceSelectCreateAssignTask(state: SchedulerState): SchedulerState {
        val session = state.editSession ?: return state
        if (session.mode != CellEditMode.ChangeTask || session.selectedAssignTaskId == null) return state
        val (newTaskId, allocated) = state.allocateTaskId()
        val withSession =
            allocated.copy(
                editSession =
                    session.copy(
                        selectedAssignTaskId = null,
                        newTaskDraftId = newTaskId,
                    ),
            )
        return commitEditText(withSession, session.draftText)
    }

    private fun reducePickTitleSuggestion(state: SchedulerState, title: String): SchedulerState {
        return reduceUpdateEditText(state, title)
    }

    private fun reduceCancelEdit(state: SchedulerState): SchedulerState {
        val session = state.editSession ?: return state
        // A canceled edit reverts to the pre-session tree and leaves no trace: the ephemeral Edit
        // Mode history is discarded and no "rest" unit is recorded (PRD §4 Cancel, §5 categories).
        // User rule 2026-11-03: the calendar is rewritten too: the time on what was typed is the cell's task's again.
        val restored =
            state.applyTree(session.treeBefore).copy(
                editSession = null,
                histories = state.histories.copy(edit = SchedulerHistory()),
            )
        return session.drafts?.let { withTimeGivenBack(state, restored, it) } ?: restored
    }

    private fun reduceNavigateSelection(
        state: SchedulerState,
        direction: SelectionNavigate,
        shift: Boolean,
    ): SchedulerState {
        if (state.editSession != null) return state
        val main = state.selection.main ?: return state
        // From the root row (user rule 2026-10-19), down is the tree's first row and up is nothing; no range starts there.
        if (main == SchedulerDomain.rootCellId(state)) {
            if (direction != SelectionNavigate.Next) return state
            val first = SchedulerDomain.selectableVisibleOccurrences(state).firstOrNull() ?: return state
            return commitDelta(
                state,
                SetSelectionDelta(before = state.selection, after = SchedulerSelection(main = first.cellId, renderVia = first.renderVia)),
                HistoryCategory.Selection,
            )
        }
        val delta = if (direction == SelectionNavigate.Next) 1 else -1
        // User rule 2026-11-24: ← goes to the row whose expansion shows this one (the root row for a top-level task);
        // a row no expansion shows walks up as ↑ does.
        val parent =
            if (direction == SelectionNavigate.Parent) SchedulerDomain.parentRowOccurrence(state, main, state.selection.renderVia) else null
        // Resolve the neighbor by the selected *occurrence* (main + renderVia), so a mirrored
        // cell moves relative to the row actually displayed beneath it, not its first copy.
        val neighborOccurrence =
            parent
                ?: SchedulerDomain.neighborSelectableOccurrence(state, main, state.selection.renderVia, delta)
                ?: return state
        if (neighborOccurrence.cellId == SchedulerDomain.rootCellId(state)) {
            // The root row is selected alone, as a click selects it: no range reaches it (user rule 2026-10-19).
            return commitDelta(
                state,
                SetSelectionDelta(before = state.selection, after = selectionFor(state, main = neighborOccurrence.cellId)),
                HistoryCategory.Selection,
            )
        }
        val neighbor = neighborOccurrence.cellId
        if (!shift) {
            return commitDelta(
                state,
                SetSelectionDelta(
                    before = state.selection,
                    // Pin the new main to the exact occurrence we stepped onto.
                    after =
                        SchedulerSelection(
                            main = neighbor,
                            renderVia = neighborOccurrence.renderVia,
                        ),
                ),
                HistoryCategory.Selection,
            )
        }

        // PRD §3 Shift+Direction: extend a sequential range; reset disjoint Ctrl multi-select.
        var base = state.selection
        if (base.selected.size > 1 && base.rangeAnchor == null) {
            base = base.copy(selected = emptySet())
        }
        val anchor = base.rangeAnchor ?: main
        val range =
            SchedulerDomain.visibleSelectionRange(
                SchedulerDomain.selectableVisibleOrder(state),
                anchor,
                neighbor,
            )
        return commitDelta(
            state,
            SetSelectionDelta(
                before = state.selection,
                after =
                    selectionFor(
                        state,
                        main = neighbor,
                        selected = range,
                        rangeAnchor = anchor,
                        explicitVia = neighborOccurrence.renderVia,
                        prior = base,
                    ),
            ),
            HistoryCategory.Selection,
        )
    }

    private fun reduceCycleMainSelection(state: SchedulerState, forward: Boolean): SchedulerState {
        if (state.editSession != null) return state
        val selected = state.selection.selected
        if (selected.size <= 1) return state
        val main = state.selection.main ?: return state
        val ordered =
            SchedulerDomain.selectableVisibleOrder(state).filter { it in selected }
        if (ordered.isEmpty()) return state
        val currentIndex = ordered.indexOf(main).let { if (it < 0) 0 else it }
        val nextIndex =
            if (forward) {
                (currentIndex + 1) % ordered.size
            } else {
                (currentIndex - 1 + ordered.size) % ordered.size
            }
        return commitDelta(
            state,
            SetSelectionDelta(
                before = state.selection,
                after =
                    state.selection.copy(
                        main = ordered[nextIndex],
                        renderVia =
                            SchedulerDomain.resolveSelectionRenderVia(
                                state,
                                ordered[nextIndex],
                                prior = state.selection,
                            ),
                    ),
            ),
            HistoryCategory.Selection,
        )
    }

    private fun reduceSelectFirstChild(state: SchedulerState): SchedulerState {
        if (state.editSession != null) return state
        val main = state.selection.main ?: return state
        // The root row's first child is the tree's first row.
        if (main == SchedulerDomain.rootCellId(state)) return reduceNavigateSelection(state, SelectionNavigate.Next, shift = false)
        if (!SchedulerDomain.isSelectableCell(state, main)) return state
        val cell = state.cells[main] ?: return state
        val taskId = cell.taskId
        val childListId = taskId?.let { state.tasks[it]?.childListId }
        if (childListId == null) {
            return reduceNavigateSelection(state, SelectionNavigate.Next, shift = false)
        }
        var next = state
        if (main !in next.expanded) {
            next = commitDelta(next, ToggleExpandDelta(main))
        }
        val child = SchedulerDomain.firstSelectableChild(next, main) ?: return next
        return commitDelta(
            next,
            SetSelectionDelta(
                before = next.selection,
                after = selectionFor(next, main = child, explicitVia = main),
            ),
            HistoryCategory.Selection,
        )
    }

    /** PRD §3: select every selectable visible cell, anchored on the first with the main on the last. */
    private fun reduceSelectAllVisible(state: SchedulerState): SchedulerState {
        if (state.editSession != null) return state
        val order = SchedulerDomain.selectableVisibleOrder(state)
        if (order.isEmpty()) return state
        val after =
            SchedulerSelection(
                main = order.last(),
                selected = order.toSet(),
                rangeAnchor = order.first(),
            )
        if (after == state.selection) return state
        return commitDelta(
            state,
            SetSelectionDelta(before = state.selection, after = after),
            HistoryCategory.Selection,
        )
    }

    /**
     * PRD §14: store the reminders list and regenerate its calendar tags (anchored at [todayStartMillis]),
     * preserving each reminder's checked state. Not routed through history (the reminders list itself is
     * session/persisted state, like the §7 switch and the §9 advance tick), so editing the list is not
     * undoable — only checking a reminder off is (see [reduceSetReminderChecked]).
     */
    private fun reduceSetChores(
        state: SchedulerState,
        entries: List<org.example.project.scheduler.model.ChoreEntry>,
        todayStartMillis: Long,
        nowMillis: Long,
    ): SchedulerState {
        // PRD §14: every reminder carries a stable id; fill any blank (legacy/just-added) row here.
        val withIds = SchedulerDomain.assignReminderIds(entries)
        val panels = SchedulerDomain.regenerateChorePanels(
            state.panels, withIds, todayStartMillis, nowMillis = nowMillis,
        )
        if (state.chores == withIds && state.panels == panels) return state
        return state.copy(chores = withIds, panels = panels)
    }

    /**
     * PRD §18 Alarms: store the alarm list (minting an id for any blank row). Authoritative state, and — the
     * whole list being the user's own authorship — recorded as a **Main History Unit**, so an added row, a
     * row struck off with the bin, and every settings change on a row are Ctrl+Z-undoable and show in the
     * History window. It changes the schedule of nothing, so no panels are regenerated.
     *
     * [editKey] is the field-focus session a live text edit belongs to: the window pushes the whole list on
     * every keystroke, so without it a five-letter label would be five units to walk back (see
     * [Delta.coalesceKey]). Null for a structural change — an added or removed row, a switch, a weekday.
     */
    private fun reduceSetAlarms(
        state: SchedulerState,
        entries: List<org.example.project.scheduler.model.AlarmEntry>,
        editKey: String? = null,
    ): SchedulerState {
        val withIds = AlarmDomain.assignAlarmIds(entries)
        if (state.alarms == withIds) return state
        return commitDelta(state, AlarmsDelta(state.alarms, withIds, editKey))
    }

    /**
     * PRD §18 Alarms: the engine disarming a **one-off** alarm that has rung.
     *
     * No History Unit, deliberately: this is authored by the ring sweep, not by the user, and a unit here
     * would sit on top of the Main stack so the next Ctrl+Z would un-ring the alarm instead of undoing what
     * the user last did. The row's own on/off switch is a setting and travels through [reduceSetAlarms],
     * which does record one.
     */
    private fun reduceSetAlarmEnabled(state: SchedulerState, id: String, enabled: Boolean): SchedulerState {
        val alarm = state.alarms.firstOrNull { it.id == id } ?: return state
        if (alarm.enabled == enabled) return state
        return state.copy(alarms = state.alarms.map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    /**
     * PRD §18 Timers: store the timer list (minting an id for any blank row, and healing the run fields into
     * the one shape they are allowed to be in). Authoritative state, and recorded as a **Main History Unit**
     * on the same rule as the alarms above — the bin button is why: a timer struck off by mistake comes back
     * with Ctrl+Z.
     *
     * The rows carry their own run state, so a live text edit round-trips it untouched; the transitions below
     * are what actually move it — and they record nothing, because an absolute due instant undone later is
     * not the instant that was recorded (see [SchedulerIntent.StartTimer]).
     */
    private fun reduceSetTimers(
        state: SchedulerState,
        entries: List<org.example.project.scheduler.model.TimerEntry>,
        editKey: String? = null,
    ): SchedulerState {
        val withIds = TimerDomain.assignTimerIds(entries).map(TimerDomain::healed)
        if (state.timers == withIds) return state
        return commitDelta(state, TimersDelta(state.timers, withIds, editKey))
    }

    /**
     * PRD §18 Timers: apply one of the run-state writes ([TimerDomain.started] / [TimerDomain.paused] /
     * [TimerDomain.reset] / [TimerDomain.withCountdownField] / [TimerDomain.nudged]) to the timer [id]. One helper for all of them because
     * each is already a pure function on the entry — the reducer only has to find the row and skip the write
     * when nothing moved. A no-op when the id is unknown or the transition changed nothing.
     */
    private fun reduceTimerTransition(
        state: SchedulerState,
        id: String,
        /** A History Unit (user rule 2026-10-01) — every write but the engine's ring. */
        unit: Boolean,
        coalesceKey: String? = null,
        transition: (org.example.project.scheduler.model.TimerEntry) -> org.example.project.scheduler.model.TimerEntry,
    ): SchedulerState {
        val timer = state.timers.firstOrNull { it.id == id } ?: return state
        val next = transition(timer)
        if (next == timer) return state
        val timers = state.timers.map { if (it.id == id) next else it }
        return if (unit) commitDelta(state, TimersDelta(state.timers, timers, coalesceKey)) else state.copy(timers = timers)
    }

    /** PRD §18 Chronos: store the chrono list — [reduceSetTimers]' rule, a Main History Unit. */
    private fun reduceSetChronos(
        state: SchedulerState,
        entries: List<org.example.project.scheduler.model.ChronoEntry>,
        editKey: String? = null,
    ): SchedulerState {
        val withIds = ChronoDomain.assignChronoIds(entries).map(ChronoDomain::healed)
        if (state.chronos == withIds) return state
        return commitDelta(state, ChronosDelta(state.chronos, withIds, editKey))
    }

    /** PRD §18 Chronos: one run-state write on the chrono [id] — a unit, as a timer's (user rule 2026-10-01). */
    private fun reduceChronoTransition(
        state: SchedulerState,
        id: String,
        transition: (org.example.project.scheduler.model.ChronoEntry) -> org.example.project.scheduler.model.ChronoEntry,
    ): SchedulerState {
        val chrono = state.chronos.firstOrNull { it.id == id } ?: return state
        val next = transition(chrono)
        if (next == chrono) return state
        return commitDelta(state, ChronosDelta(state.chronos, state.chronos.map { if (it.id == id) next else it }))
    }

    /** The one Save of the deep-copy window writes three things: one unit. */
    private const val DEEP_COPY_SETTINGS: String = "setting/deep-copy"

    /** The least percentage a block may be stated at: 0 % is no element at all (`scheduler requirements.md`). */
    private const val MIN_PRESENCE: Double = 0.01

    /**
     * PRD §6 (user rule 2026-10-01): an **account setting** as a History Unit — [change] reduced, and what it changed
     * of the settings (the kinds of period, their drawings, the combination rules, the categories, the two switches),
     * of the tree and of the panels recorded as one [SettingsDelta]. A change that moved none of those (a refused
     * rule, which only sets the notice) is applied without a unit.
     */
    private fun settingsUnit(
        state: SchedulerState,
        label: String,
        coalesceKey: String? = null,
        change: (SchedulerState) -> SchedulerState,
    ): SchedulerState {
        val after = change(state)
        if (after === state) return state
        val delta = SettingsDelta.of(state, after, label, coalesceKey)
        if (delta.isEmpty()) return after
        return commitDelta(state, delta, committed = after)
    }

    /** The formula of an element ([org.example.project.scheduler.domain.GraphFormulas]): every list it writes — the tree, the links, the notes, the rules — in one History Unit. */
    private fun reduceSetElementFormula(
        state: SchedulerState, intent: SchedulerIntent.SetElementFormula, label: String = "Formula", more: (SchedulerState) -> SchedulerState = { it },
    ): SchedulerState {
        fun refused(why: String) = org.example.project.scheduler.domain.EditRefusal.refused(state, null, "Refused: this cannot be its formula", why)
        val formula = org.example.project.scheduler.domain.GraphFormulaText.decode(intent.formula) ?: return refused("It is not a formula")
        val steps = org.example.project.scheduler.domain.GraphFormulas.intents(state, intent.element, formula).getOrElse { return refused(it.message.orEmpty()) }
        var after = state
        for (step in steps) for (i in step(after)) {
            val next = reduceIntent(after, i)
            next.editRefusal?.let { if (it !== after.editRefusal) return refused(it.why) }
            after = next
        }
        after = more(after)
        org.example.project.scheduler.domain.GraphFormulas.impossible(state, after)?.let { return refused(it) }
        val parts = listOfNotNull(
            MdElementsDelta(state.mdElements, after.mdElements).takeIf { state.mdElements != after.mdElements },
            ElementLinksDelta(state.elementLinks, after.elementLinks).takeIf { state.elementLinks != after.elementLinks },
            SettingsDelta.of(state, after, label).takeIf { !it.isEmpty() },
        )
        return if (parts.isEmpty()) state else commitDelta(state, CompositeDelta(parts, label), committed = after.copy(histories = state.histories))
    }

    /** A change of what elements have in their lists ([org.example.project.scheduler.domain.Associations], [org.example.project.scheduler.domain.ElementCategories]): what the md elements hold of it and the rows, one History Unit. */
    private fun elementsUnit(state: SchedulerState, label: String, change: (SchedulerState) -> SchedulerState): SchedulerState {
        val after = change(state)
        if (after === state) return state
        val parts = listOfNotNull(
            MdElementsDelta(state.mdElements, after.mdElements).takeIf { state.mdElements != after.mdElements },
            SettingsDelta.of(state, after, label).takeIf { !it.isEmpty() },
        )
        return if (parts.isEmpty()) after else commitDelta(state, parts.singleOrNull() as? SettingsDelta ?: CompositeDelta(parts, label), committed = after)
    }

    /**
     * PRD §14 Reminders "checking off": flip the [checked] flag on the reminder tag [panelId] and record it
     * as a Calendar History Unit (undoable while the calendar is focused, via [commitPanels]). A no-op when
     * the id is not a reminder tag or is already in the requested state.
     */
    private fun reduceSetReminderChecked(
        state: SchedulerState,
        panelId: String,
        checked: Boolean,
        nowMillis: Long,
        tag: TaskPanel? = null,
    ): SchedulerState {
        val stored = state.panels.firstOrNull { it.id == panelId && it.chore }
        val panel = stored ?: tag?.takeIf { it.id == panelId && it.chore } ?: return state
        if (panel.checked == checked) return state
        // PRD §14: checking freezes the tag at the moment it was checked; un-checking clears that anchor.
        val checkedAtMillis = if (checked) nowMillis else null
        val updated =
            if (stored != null) {
                state.panels.map {
                    if (it.id == panelId) it.copy(checked = checked, checkedAtMillis = checkedAtMillis) else it
                }
            } else {
                // A tag the calendar laid but the store does not hold: store it, in place of the stored
                // generated tag of the same reminder at the same instant (one laid under an older id), so the
                // occurrence is not left behind unchecked beside its own completion.
                val reminderId = SchedulerDomain.reminderIdOfChorePanel(panelId)
                state.panels.filterNot {
                    it.chore && !it.checked && !it.pinned && it.startEpochMillis == panel.startEpochMillis &&
                        !it.id.startsWith(SchedulerDomain.MANUAL_REMINDER_PREFIX) &&
                        SchedulerDomain.reminderIdOfChorePanel(it.id) == reminderId
                } + panel.copy(checked = checked, checkedAtMillis = checkedAtMillis)
            }
        return commitPanels(state, updated, label = if (checked) "Check reminder" else "Uncheck reminder")
    }

    /**
     * PRD §14 "add reminder": place a manually-added reminder tag at [atMillis] for reminder [reminderId]
     * (display [title]) with the chosen [checked] / [pinned] switches. It is a zero-duration chore panel with
     * the manual prefix; reminder regeneration keeps it while it is checked **or** pinned (an unchecked,
     * unpinned tag has no reference and is dropped on the next regeneration). Recorded on the Calendar history
     * stack (undoable). No-op for a blank title.
     */
    private fun reduceAddReminder(
        state: SchedulerState,
        reminderId: String,
        title: String,
        atMillis: Long,
        checked: Boolean,
        pinned: Boolean,
    ): SchedulerState {
        if (title.isBlank()) return state
        // A brand-new reminder (no id picked) gets a freshly-minted stable id rather than a blank one, so the
        // tag's panel encodes a real identity and the reminder surfaces in the id menu (a blank id decodes to
        // null and is dropped from [SchedulerDomain.allReminderEntries], making it unselectable).
        val effectiveReminderId = reminderId.ifBlank { SchedulerDomain.freshReminderId(state) }
        val (panelId, next) = state.allocatePanelId()
        val id = SchedulerDomain.MANUAL_REMINDER_PREFIX + effectiveReminderId + "/" + panelId.substringAfterLast('/')
        val panel = TaskPanel(
            id = id,
            taskId = null,
            title = title,
            startEpochMillis = atMillis,
            endEpochMillis = atMillis,
            pinned = pinned,
            auto = false,
            chore = true,
            checked = checked,
            // PRD §14: checking freezes the tag at the moment placed (anchors recurrence); unchecked has none.
            checkedAtMillis = if (checked) atMillis else null,
        )
        return commitPanels(next, next.panels + panel, label = "Add reminder")
    }

    /**
     * PRD §4/§13 **Copy (Ctrl+C)**: the **task id** of the cells the chord acts on, in the bare reference
     * shape (ADR 0012) — the very text the §13 menu's "copy task id (ctrl c)" writes, the two being one
     * gesture. Not the sub-tree: [reduceCutSelection] below still takes that, because a cut has to carry
     * back everything it deleted, and the deep-copy window is where a sub-tree copy is asked for.
     */
    private fun reduceCopySelection(state: SchedulerState): SchedulerState {
        if (state.editSession != null) return state
        val text =
            SchedulerDomain.taskIdReferenceText(
                state,
                SchedulerDomain.copyTreeTargets(state, state.selection),
            )
        if (text.isEmpty()) return state
        return state.copy(clipboard = text.split('\n'))
    }

    /**
     * PRD §4/§13 Cut (Ctrl+X): the whole sub-tree under the cells the chord acts on, and then those same cells are
     * emptied — the PRD §4 deletion, blank title and all, so the cut sub-tree's ids are freed and a paste
     * can rebuild it under them. Both halves ride [reduceEmptySelected]'s single history unit.
     */
    private fun reduceCutSelection(state: SchedulerState): SchedulerState {
        if (state.editSession != null) return state
        val text = SchedulerDomain.copyTreeText(state, state.selection)
        if (text.isEmpty()) return state
        return reduceEmptySelected(state.copy(clipboard = text.split('\n')), label = "Cut")
    }

    private fun reducePasteTree(state: SchedulerState, text: String): SchedulerState {
        if (state.editSession != null) return state
        // PRD §4 Paste: only the app's tab-indented tree format is accepted, onto a single selected cell.
        val nodes = SchedulerDomain.parseTreeText(text) ?: return state
        if (nodes.isEmpty()) return state
        val main = state.selection.main ?: return state
        if (state.selection.selected.size > 1) return state
        if (!SchedulerDomain.isSelectableCell(state, main)) return state
        val before = state.captureTree()
        val pasted = pasteTreeAtCell(state.copy(clipboard = text.split('\n')), main, nodes)
        val after = pasted.captureTree()
        if (before == after) return state
        return commitDelta(pasted, treeChangeDelta(state, pasted, "Paste"))
    }

    /**
     * PRD §7/§13 **"add default sub-tree"**: the template applied on demand, under every cell the §13 menu
     * acts on ([SchedulerDomain.contextMenuCopyTargets], so the menu never disagrees with itself about what
     * "the cell" is when it is right-clicked inside a multi-selection).
     *
     * Three deliberate differences from the automatic graft ([graftDefaultSubtree]):
     *
     * - the [SchedulerState.defaultSubtreeEnabled] switch is **not** consulted — it governs whether *new*
     *   tasks are seeded without being asked, and this is the asking;
     * - the cell's task need not be new;
     * - the cells are expanded, so what was just added is visible rather than folded away.
     *
     * **It lands under the cell the menu was opened on, and nowhere else** — beside that cell's existing
     * children where it has some, never descending to them. The rule used to fill the sub-tree's *leaves*
     * instead, reading a broken-down cell as "then put the template on the pieces"; right-clicking
     * `why / how to measure improvement` therefore filled a grandchild two levels down, which is not a row
     * the gesture names (2026-09-21, account 3). To seed a piece, right-click the piece: this entry acts on
     * what was clicked, as every other entry of the §13 menu does.
     *
     * The rows it lays down are built by [applyDefaultSubtreeTemplate], which drives the editing primitives
     * directly — so a seeded row never seeds in turn, here as in the graft.
     */
    private fun reduceAddDefaultSubtree(state: SchedulerState, cellIds: List<CellId>): SchedulerState {
        if (state.editSession != null) return state
        if (state.defaultSubtreeIsEmpty) return state
        val targets = defaultSubtreeApplicationTargets(state, cellIds)
        if (targets.isEmpty()) return state
        val before = state.captureTree()
        var working = state
        for (cellId in targets) {
            val childListId = working.cells[cellId]?.taskId?.let { working.tasks[it]?.childListId } ?: continue
            working =
                applyDefaultSubtreeTemplate(working, childListId, state.defaultSubtree, WellKnownIds.ROOT_LIST)
        }
        val after = working.captureTree()
        if (before == after) return state
        return commitDelta(
            // The rows land at the bottom of the cell's own sub-list, so a collapsed cell would fold away
            // the very thing it was just asked for.
            working.copy(expanded = state.expanded + targets),
            treeChangeDelta(state, working, "Add default sub-tree"),
        )
    }

    /**
     * PRD §7 *Search*: run [inner] against the sub-tree an expanded Search row shows ([projectSearchSubtree]) —
     * committed as ONE Main unit, the inner reduction's own units evaporating with the projection. [readOnly] (a task cut from the tree and kept by the timeline): Edit Mode is not
     * opened, and a gesture that would change the tree keeps only what it did to the window's own view state.
     */
    private fun reduceInSearchSubtree(
        state: SchedulerState,
        inner: SchedulerIntent,
        listId: CellListId,
        readOnly: Boolean,
        window: String,
        section: String,
    ): SchedulerState {
        if (inner is SchedulerIntent.InSearchSubtree) return state
        if (
            inner is SchedulerIntent.Undo || inner is SchedulerIntent.Redo ||
            inner is SchedulerIntent.UndoAll || inner is SchedulerIntent.RedoAll ||
            inner is SchedulerIntent.UndoSelection || inner is SchedulerIntent.RedoSelection ||
            inner is SchedulerIntent.UndoPosition || inner is SchedulerIntent.RedoPosition ||
            inner is SchedulerIntent.UndoFocus || inner is SchedulerIntent.RedoFocus
        ) {
            return state
        }
        if (readOnly && (inner is SchedulerIntent.BeginEdit || inner is SchedulerIntent.AddSubTask)) return state
        if (state.lists[listId] == null) return state
        val projected = state.projectSearchSubtree(listId, window, section)
        val reduced = reduceIntent(projected, inner)
        if (reduced === projected) return state
        val before = state.captureTree()
        if (readOnly) {
            // Looked through, never modified: whatever the gesture did to the tree is dropped. Held against the PROJECTION,
            // not the live tree: a projection is a tree of its own (the root's list has its link to the root cell cut,
            // [projectSearchSubtree]), and against the live one every gesture there read as a change (anomaly 2026-11-19).
            if (reduced.captureTree() != projected.captureTree()) return state
            return withViewSelectionUnit(state.withSearchViewStateFrom(reduced, window, section), HistoryWindow.Search, section, state)
        }
        val folded = withViewSelectionUnit(state.withSearchSubtreeCapturedFrom(reduced, window, section), HistoryWindow.Search, section, state)
        val after = folded.captureTree()
        // A gesture that only moved the window's own caret, selection or expansion changes no tree and records
        // no unit — the tree's own rule for a selection-only change.
        // A row the graph alone puts there is taken out by its category ([reduceEmptySelected]), which is no part of the tree.
        val categories = SettingsDelta.of(state, state.copy(elementCategories = reduced.elementCategories), "Categories").takeIf { !it.isEmpty() }
        if (before == after) return if (categories == null) folded else commitDelta(folded, categories, HistoryCategory.Main)
        val tree = TreeMutationDelta(before = before, after = after, label = "Search")
        return commitDelta(folded, if (categories == null) tree else CompositeDelta(listOf(tree, categories), tree.label), HistoryCategory.Main)
    }

    /** PRD §7 *Search*: [SchedulerIntent.RenameTask], one diff-sized [TreeMutationDelta]. */
    private fun reduceRenameTask(state: SchedulerState, taskId: TaskId, title: String): SchedulerState {
        if (title.isBlank()) return state
        val after = SchedulerDomain.withTaskRenamed(state, taskId, title)
        if (after === state) return state
        val label = "Rename task \"" + title + "\""
        return commitDelta(state, TreeMutationDelta(before = state.captureTree(), after = after.captureTree(), label = label))
    }

    /**
     * PRD §4 **Default sub-tree**: run [inner] against the template rather than the live tree.
     *
     * The window is the task tree, so it emits the task tree's intents; this is the whole of what makes them
     * land on the template. The state is projected ([projectDefaultSubtree]), the intent reduced there, and
     * the result folded back with [withDefaultSubtreeCapturedFrom] — which copies onto **this** state, so
     * every live-tree field, the histories included, survives untouched. That is also why the inner
     * reduction's own history units simply evaporate: they were recorded on the projection's copy, and the
     * projection is thrown away.
     *
     * Undo/Redo are deliberately **not** forwarded: they belong to the app's stacks, where this method's own
     * unit is waiting. Forwarding one would replay a template unit against a projection and lose the live
     * pointer. The window dispatches them unwrapped.
     */
    private fun reduceInDefaultSubtree(state: SchedulerState, inner: SchedulerIntent, section: String): SchedulerState {
        if (inner is SchedulerIntent.InDefaultSubtree) return state
        if (
            inner is SchedulerIntent.Undo || inner is SchedulerIntent.Redo ||
            inner is SchedulerIntent.UndoAll || inner is SchedulerIntent.RedoAll ||
            inner is SchedulerIntent.UndoSelection || inner is SchedulerIntent.RedoSelection ||
            inner is SchedulerIntent.UndoPosition || inner is SchedulerIntent.RedoPosition ||
            inner is SchedulerIntent.UndoFocus || inner is SchedulerIntent.RedoFocus
        ) {
            return state
        }
        val before = state.defaultSubtree
        // A row pointing at a live task draws that task's own sub-list, so a gesture in this window can be an
        // edit to the account's tree ([withDefaultSubtreeCapturedFrom]). The unit has to carry both halves or
        // Ctrl+Z would put one of them back and leave the other.
        val liveBefore = state.captureTree()
        val projected = state.projectDefaultSubtree(section)
        val reduced = reduceIntent(projected, inner)
        if (reduced === projected) return state
        val folded = withViewSelectionUnit(state.withDefaultSubtreeCapturedFrom(reduced, section), HistoryWindow.DefaultSubtree, section, state)
        val liveAfter = folded.captureTree()
        // A gesture that only moved the window's own caret/selection changes neither tree and records no unit
        // — the same rule the tree follows for a selection-only change.
        if (folded.defaultSubtree == before && liveAfter == liveBefore) return folded
        return commitDelta(
            folded,
            DefaultSubtreeDelta(
                before = before,
                after = folded.defaultSubtree,
                liveBefore = liveBefore,
                liveAfter = liveAfter,
                label = "Default sub-tree",
            ),
            HistoryCategory.Main,
        )
    }

    /**
     * PRD §4: flip one template row's switch. On (`bound = false`, the default) the row mints a brand new task
     * at every graft; off it points every grafted cell at the task the row holds.
     *
     * One Main unit, like every other edit made in the window.
     */
    private fun reduceSetDefaultSubtreeCellBound(
        state: SchedulerState,
        cellId: CellId,
        bound: Boolean,
    ): SchedulerState {
        val template = state.defaultSubtree
        // An empty row has no task behind it, so it has no switch to flip — and neither has a row of the
        // LIVE tree, drawn under a bound row as the mirror it is ([isTitledDefaultSubtreeRow]).
        if (!state.isTitledDefaultSubtreeRow(cellId)) return state
        val next =
            if (bound) template.boundCells + cellId else template.boundCells - cellId
        if (next == template.boundCells) return state
        val after = template.copy(boundCells = next)
        // The switch says what a future GRAFT does; it moves no tree, so the live half of the unit is empty.
        return commitDelta(
            state.copy(defaultSubtree = after),
            DefaultSubtreeDelta(before = template, after = after, label = "Default sub-tree switch"),
            HistoryCategory.Main,
        )
    }

    /**
     * PRD §7 Keyboard shortcuts: bind one system-wide chord, or (null [binding]) put it back to the one it
     * ships with.
     *
     * The stored map holds **overrides only**, so a reset removes the entry rather than writing the default
     * into it — otherwise an account would freeze the default it happened to be on when the user pressed
     * "reset", and a later build's changed default would never reach it.
     *
     * A rebinding the rules refuse is a no-op here. The window checks the same predicate and shows the
     * sentence, so this guard is the backstop for anything dispatching without asking, not the user-facing
     * check.
     */
    private fun reduceSetGlobalShortcutBinding(
        state: SchedulerState,
        shortcut: GlobalShortcut,
        binding: ShortcutBinding?,
    ): SchedulerState {
        val before = state.shortcutBindings
        if (binding != null && GlobalShortcutBindings.rejection(before, shortcut, binding) != null) return state
        val after = if (binding == null) before - shortcut else before + (shortcut to binding)
        if (after == before) return state
        return commitDelta(
            state.copy(shortcutBindings = after),
            ShortcutBindingDelta(before = before, after = after),
            HistoryCategory.Main,
        )
    }

    /**
     * PRD §5: give a task a category by NAME — the create-or-attach the row's naming field raises.
     *
     * A title an existing category already carries attaches **that** category, which is the whole reason a
     * category is an object with an id: without it, two tasks typing the same word would end up carrying two
     * different labels that look identical, and a rule could only ever govern one of them. Any other non-blank
     * title mints a new category; a blank one does nothing, exactly as it does in a cell being created.
     */
    private fun reduceAddTaskCategory(state: SchedulerState, taskId: TaskId, titleRaw: String): SchedulerState {
        val title = titleRaw.trim()
        if (title.isEmpty()) return state
        if (state.tasks[taskId] == null) return state
        val existing = state.categories.firstOrNull { it.title.equals(title, ignoreCase = true) }
        if (existing != null) return reduceAttachTaskCategory(state, taskId, existing.id)
        val (id, allocated) = state.allocateCategoryId()
        val minted = allocated.copy(categories = allocated.categories + Category(id = id, title = title))
        return commitDelta(minted, priorityTreeDelta(minted, "Category") {
            applyAttachTaskCategory(it, taskId, id)
        })
    }

    /** PRD §5: attach an existing category to a task — what the field's identity rows raise. */
    private fun reduceAttachTaskCategory(
        state: SchedulerState,
        taskId: TaskId,
        categoryId: CategoryId,
    ): SchedulerState {
        if (state.categoryById(categoryId) == null) return state
        if (applyAttachTaskCategory(state, taskId, categoryId) === state) return state
        return commitDelta(state, priorityTreeDelta(state, "Category") {
            applyAttachTaskCategory(it, taskId, categoryId)
        })
    }

    /**
     * User rule 2026-10-03, [SchedulerIntent.AddCellCategory]: a task cell category's title gives THAT one to the cell;
     * a title nobody holds mints a task cell category and gives it; a task id category's title does nothing.
     */
    private fun reduceAddCellCategory(state: SchedulerState, cellId: CellId, titleRaw: String): SchedulerState {
        val title = titleRaw.trim()
        if (title.isEmpty() || state.cells[cellId]?.taskId == null) return state
        val existing = state.categories.firstOrNull { it.title.equals(title, ignoreCase = true) }
        if (existing != null) {
            if (existing.kind != org.example.project.scheduler.model.CategoryKind.TaskCell) return state
            return reduce(state, SchedulerIntent.SetCellCategory(cellId, existing.id, carried = true))
        }
        val (id, allocated) = state.allocateCategoryId()
        val minted =
            allocated.copy(
                categories = allocated.categories +
                    Category(id = id, title = title, kind = org.example.project.scheduler.model.CategoryKind.TaskCell),
            )
        return commitDelta(minted, priorityTreeDelta(minted, "Task cell category") { applySetCellCategory(it, cellId, id, carried = true) })
    }

    private fun editTextDelta(state: SchedulerState, text: String): Delta {
        val session = state.editSession ?: return NoOpDelta
        val before = state.captureTree()
        val after = applyEditText(state, session, text).captureTree()
        return TreeMutationDelta(before = before, after = after, label = "Edit text")
    }

    // PRD §4 Post-Edit Tree Evaluation: exiting Edit Mode removes empty cells (except the absolute
    // bottom cell of each sublist). PRD §5 categories: the whole session (keystrokes + cleanup) is
    // collapsed from the pre-session tree into a single "rest" unit so post-exit Ctrl+Z undoes the
    // edit as one step, and the ephemeral Edit Mode stack is discarded.
    private fun endEditSession(state: SchedulerState): SchedulerState {
        val session = state.editSession
        val cleaned = evaluatePostEditCleanup(session?.let { rowTakenAwayOnBlank(state, it) } ?: state)
        // PRD §4 Default sub-tree: a session that CREATED a task seeds it, once, at the end — not on every
        // keystroke (each one re-runs the naming) and after the cleanup, so a cell abandoned empty is gone
        // before anything could be grafted under it. It rides the session's single "Edit" unit, so one
        // Ctrl+Z takes the seeded sub-tree back with the title that pulled it in.
        // The seeded cell is left COLLAPSED. Creating a task is not asking to see the template unfold under
        // it: the row the user just typed would jump down the screen behind a block of rows they did not
        // write, on every single creation. [applySetCellTitle] already dropped the cell from
        // [SchedulerState.expanded] where it minted the sub-list, so there is nothing to do here — only the
        // gestures that mean to open it (the arrow, Tab into the child, "add default sub-tree") do.
        val seeded =
            if (session == null) cleaned
            else graftDefaultSubtree(cleaned, session.cellId, session.treeBefore.tasks.keys)
        val before = session?.treeBefore ?: seeded.captureTree()
        val after = seeded.captureTree()
        val committed =
            if (after != before) {
                commitDelta(
                    seeded,
                    TreeMutationDelta(
                        before = before, after = after, label = "Edit",
                        drafts = session?.drafts?.let { it.copy(drafts = it.drafts.filterTo(LinkedHashSet()) { id -> id in seeded.tasks }) },
                    ),
                )
            } else {
                seeded
            }
        return committed.copy(
            editSession = null,
            histories = committed.histories.copy(edit = SchedulerHistory()),
        )
    }

    /**
     * PRD §4 *Forced Exit* + §7 *Default sub-tree*: asking for a sub-tree while a cell is being edited ends
     * that session first.
     *
     * The default sub-tree is grafted **once, at the end of the session** ([endEditSession]) — never on a
     * keystroke, each of which re-runs the naming and can still swap the "New task" draft for an existing id.
     * So an expand arrow clicked mid-session would otherwise open the freshly named task onto nothing but its
     * empty placeholder, and the template would only turn up after the next click elsewhere had ended the
     * session for it.
     *
     * The graft leaves what it seeded COLLAPSED, so the click that forced the exit is what opens it — the
     * toggle is applied wherever the forced exit did not already leave the cell in the state the click asked
     * for, and never on a cell the post-edit cleanup has just removed.
     */
    /**
     * User rule 2026-12-01 (*"completely wiping it out should need some navigations in a tree of rows"*): an Edit Mode that
     * ends with its text erased takes the ROW away, as Delete does — the task it renamed gets its title back and keeps its
     * other cells. Renaming typed through a blank title live (the mirrors followed), which, kept, wiped the task out.
     * A task the session made, or one that had no title, is left to the ordinary purge.
     */
    private fun rowTakenAwayOnBlank(state: SchedulerState, session: SchedulerEditSession): SchedulerState {
        val cell = state.cells[session.cellId] ?: return state
        val taskId = cell.taskId ?: return state
        val task = state.tasks[taskId] ?: return state
        if (task.title.isNotBlank()) return state
        val title = session.treeBefore.tasks[taskId]?.title?.takeIf { it.isNotBlank() } ?: return state
        return state.copy(
            tasks = state.tasks + (taskId to task.copy(title = title, occurrences = task.occurrences - cell.id)),
            titleToTaskIds = SchedulerDomain.addTitleMapping(state.titleToTaskIds, title, taskId),
            cells = state.cells + (cell.id to cell.copy(taskId = null)),
        )
    }

    /** [SchedulerIntent.AddSubTask]: the two gestures it stands for, each through its own reduction. */
    private fun reduceAddSubTask(state: SchedulerState, cellId: CellId): SchedulerState {
        val opened = if (cellId !in state.expanded) reduceToggleExpand(state, cellId) else if (state.editSession != null) endEditSession(state) else state
        val list = opened.cells[cellId]?.taskId?.let { opened.tasks[it]?.childListId } ?: return opened
        val last = opened.lists[list]?.cellIds?.lastOrNull() ?: return opened
        if (!SchedulerDomain.isTextuallyEmptyCell(opened, last)) return opened
        return reduceBeginEdit(opened, SchedulerIntent.BeginEdit(last))
    }

    private fun reduceToggleExpand(state: SchedulerState, cellId: CellId): SchedulerState {
        if (state.editSession == null) return commitDelta(paidDefaultSubtree(state, cellId), ToggleExpandDelta(cellId))
        val wantExpanded = cellId !in state.expanded
        val exited = endEditSession(state)
        if (exited.cells[cellId] == null) return exited
        if ((cellId in exited.expanded) == wantExpanded) return exited
        return commitDelta(paidDefaultSubtree(exited, cellId), ToggleExpandDelta(cellId))
    }

    /**
     * PRD §4 *Default sub-tree*: the rows [cellId] is owed ([materializeDefaultSubtree]), written as their
     * own Main history unit just before the cell opens.
     *
     * Two units and not one, because [ToggleExpandDelta] is a **toggle** — it undoes by expanding again —
     * so it cannot carry a tree mutation. That is the shape a forced exit followed by the expand arrow
     * already has: one Ctrl+Z closes the row, the next takes the rows it opened onto back.
     *
     * Nothing is written when the cell is being COLLAPSED: the promise is paid by opening a row, and a
     * collapse is the opposite gesture.
     */
    private fun paidDefaultSubtree(state: SchedulerState, cellId: CellId): SchedulerState {
        if (cellId in state.expanded) return state
        val before = state.captureTree()
        val paid = materializeDefaultSubtree(state, cellId)
        if (paid === state) return state
        val after = paid.captureTree()
        if (after == before) return paid
        return commitDelta(paid, treeChangeDelta(state, paid, "Default sub-tree"))
    }

    /**
     * Collapse the sub-trees under [cellId] in one undoable expansion-set delta: every cell below it is
     * dropped from the expansion set, [cellId] itself is NOT — the gesture trims the branch back to the
     * cell the user right-clicked, leaving its own children on screen.
     */
    private fun reduceCollapseSubtrees(state: SchedulerState, cellId: CellId, keepLevels: Int): SchedulerState {
        val childListId = state.cells[cellId]?.taskId?.let { state.tasks[it]?.childListId } ?: return state
        val subtree = SchedulerDomain.cellsUnder(state, childListId, fromLevel = maxOf(1, keepLevels))
        val collapsed = state.expanded - subtree - (if (keepLevels <= 0) setOf(cellId) else emptySet())
        if (collapsed == state.expanded) return state
        return commitDelta(state, SetExpandedDelta(before = state.expanded, after = collapsed))
    }

    /**
     * PRD §8 "go to task tree": put a row on screen, then select it.
     *
     * Every collapsed ancestor along the row's own path is expanded in ONE [SetExpandedDelta] — one
     * expand/collapse unit per level would have Ctrl+Z spend a dozen presses climbing back out of the jump
     * before undoing anything the user did.
     *
     * A jump over a cell being edited is a §4 Forced Exit, exactly as [reduceToggleExpand] treats a click on
     * another cell's arrow.
     */
    private fun reduceRevealCell(
        state: SchedulerState,
        cellId: CellId,
        ancestors: List<CellId>,
    ): SchedulerState {
        var next = if (state.editSession != null) endEditSession(state) else state
        if (!SchedulerDomain.isSelectableCell(next, cellId)) return next

        var expandedAfter = next.expanded
        for (ancestor in ancestors) {
            if (ancestor in expandedAfter) continue
            // The same guards [ToggleExpandDelta] applies: only a populated cell with a materialized
            // sub-list can be expanded.
            val taskId = next.cells[ancestor]?.taskId ?: continue
            if (SchedulerDomain.isTextuallyEmptyCell(next, ancestor)) continue
            val childListId = next.tasks[taskId]?.childListId ?: continue
            if (next.lists[childListId] == null) continue
            expandedAfter = expandedAfter + ancestor
        }
        if (expandedAfter != next.expanded) {
            next = commitDelta(next, SetExpandedDelta(before = next.expanded, after = expandedAfter))
        }

        val after = selectionFor(next, main = cellId, explicitVia = ancestors.lastOrNull())
        if (after == next.selection) return next
        return commitDelta(
            next,
            SetSelectionDelta(before = next.selection, after = after),
            HistoryCategory.Selection,
        )
    }

    private fun reduceClick(state: SchedulerState, intent: SchedulerIntent.ClickCell): SchedulerState {
        // User rule 2026-10-19: *"clicking on the root cell should select it and scroll up to max like any other task
        // cell"* — it holds the selection (and the tree reveals it, which is its top), but ALONE: never in a range or a
        // Ctrl set, and still not "selectable" for anything the selection is acted on with (edit, delete, paste, move,
        // drag-select all ask [SchedulerDomain.isSelectableCell], which stays false for it).
        if (intent.cellId == SchedulerDomain.rootCellId(state)) {
            if (intent.forceClearMulti && state.selection.main != intent.cellId) return state
            return applySelectionChange(state, selectionFor(state, main = intent.cellId), intent.cellId)
        }
        if (!SchedulerDomain.isSelectableCell(state, intent.cellId)) return state
        // No range or Ctrl set grows out of the root row: a Shift- or Ctrl-click from it is a plain click.
        if ((intent.shift || intent.ctrl) && state.selection.main != null && state.selection.main == SchedulerDomain.rootCellId(state)) {
            return reduceClick(state, intent.copy(shift = false, ctrl = false))
        }

        // The deferred single-click reset (forceClearMulti) fires after the double-tap timeout to
        // collapse a still-intact multi-selection down to the clicked cell. If the user has since
        // clicked another cell, the previous cell's timer can still be alive and fire this stale
        // reset, momentarily re-selecting the old cell before its own deferred click re-asserts the
        // new one. Ignore it unless the clicked cell is still the main selection.
        if (intent.forceClearMulti && !intent.ctrl && !intent.shift &&
            state.selection.main != intent.cellId
        ) {
            return state
        }

        val visibleOrder =
            intent.visibleOrder.ifEmpty { SchedulerDomain.selectableVisibleOrder(state) }
        val currentMain = state.selection.main
        val newSelection =
            when {
                intent.shift && currentMain != null -> {
                    val range =
                        SchedulerDomain.visibleSelectionRange(
                            visibleOrder,
                            currentMain,
                            intent.cellId,
                        )
                    selectionFor(
                        state,
                        main = intent.cellId,
                        selected = range,
                        rangeAnchor = currentMain,
                        explicitVia = intent.renderVia,
                    )
                }
                intent.ctrl -> {
                    val base = state.selection.selected.toMutableSet()
                    state.selection.main?.let { base.add(it) }
                    val toggled =
                        if (intent.cellId in base) {
                            base - intent.cellId
                        } else {
                            base + intent.cellId
                        }
                    selectionFor(
                        state,
                        main = intent.cellId,
                        selected = toggled,
                        explicitVia = intent.renderVia,
                    )
                }
                intent.forceClearMulti ->
                    selectionFor(state, main = intent.cellId, explicitVia = intent.renderVia)
                else -> {
                    // Keep a contiguous multi-selection when clicking an already-selected
                    // cell so double-click & drag move can activate (PRD §3).
                    val preserveRange =
                        intent.cellId in state.selection.selected &&
                            state.selection.selected.size > 1
                    if (preserveRange) {
                        selectionFor(
                            state,
                            main = intent.cellId,
                            selected = state.selection.selected,
                            rangeAnchor = state.selection.rangeAnchor,
                            explicitVia = intent.renderVia ?: state.selection.renderVia,
                        )
                    } else {
                        selectionFor(state, main = intent.cellId, explicitVia = intent.renderVia)
                    }
                }
            }

        return applySelectionChange(state, newSelection, intent.cellId)
    }

    private fun reduceDragSelect(
        state: SchedulerState,
        intent: SchedulerIntent.DragSelectCells,
    ): SchedulerState {
        if (!SchedulerDomain.isSelectableCell(state, intent.anchorCellId)) return state
        if (!SchedulerDomain.isSelectableCell(state, intent.hoverCellId)) return state
        val visibleOrder =
            intent.visibleOrder.ifEmpty { SchedulerDomain.selectableVisibleOrder(state) }
        val range =
            SchedulerDomain.visibleSelectionRange(
                visibleOrder,
                intent.anchorCellId,
                intent.hoverCellId,
            )
        val newSelection =
            selectionFor(
                state,
                main = intent.anchorCellId,
                selected = range,
                rangeAnchor = intent.anchorCellId,
                explicitVia = intent.renderVia,
            )
        return applySelectionChange(state, newSelection, intent.hoverCellId)
    }

    private fun reduceMoveSelected(
        state: SchedulerState,
        intent: SchedulerIntent.MoveSelectedCells,
    ): SchedulerState {
        val block =
            SchedulerDomain.orderedActiveSelectionInList(state, state.selection)
                ?: return state
        val (sourceListId, movingOrdered) = block
        val moving = movingOrdered.toSet()
        val targetListId = state.cells[intent.targetCellId]?.parentListId ?: return state
        val targetList = state.lists[targetListId] ?: return state
        // A cross-list drop relocates the block into another layer of the tree. Checked up front
        // when any moved task would break a PRD constraint at the destination (duplicate in the
        // list, or its last cells into its own sub-tree); same-list reorders never can. Refused through the one funnel
        // (docs/general/window_row.md § user edit errors): the move as it would have been is shown, nothing written.
        val refusedCell =
            if (targetListId == sourceListId) null
            else movingOrdered.firstOrNull { cellId ->
                !SchedulerDomain.canMoveTaskIntoList(state, state.cells[cellId]?.taskId, targetListId, intent.targetCellId, moving)
            }
        // A task's last cells under its own sub-tree cannot even be shown: made, the tree has no way back to its root from
        // them, and every walk of it up to the root would not end. Refused with nothing shown (shown, the row would vanish).
        movingOrdered.firstOrNull { cellId ->
            refusedCell != null && !SchedulerDomain.canMoveTaskIntoList(state, state.cells[cellId]?.taskId, targetListId, intent.targetCellId, moving) &&
                !twiceIn(state, cellId, targetListId, moving)
        }?.let { return moveRefusal(state, it, targetListId, moving, null) }

        val insertIndex =
            SchedulerDomain.moveInsertIndex(
                targetList.cellIds,
                moving,
                intent.targetCellId,
                intent.insertBefore,
            )
        val before = state.captureTree()
        var moved =
            SchedulerDomain.applyMoveCellsToList(
                state,
                sourceListId,
                movingOrdered,
                targetListId,
                insertIndex,
            )
        // PRD §4 Empty cells: restore the invariant disturbed by the move — drop any empty cell that is no
        // longer its list's bottom cell, then re-append a trailing placeholder where a populated cell now
        // sits at the bottom (e.g. a task dropped below the old placeholder). Folded into this delta so it
        // undoes as one unit.
        moved = evaluatePostEditCleanup(moved)
        moved = ensureTrailingPlaceholder(moved, sourceListId)
        moved = ensureTrailingPlaceholder(moved, targetListId)
        // docs/general/directed graph.md: added to another sub-list, the unpinned children there share equally.
        if (targetListId != sourceListId) moved = sharedOnArrival(moved, movingOrdered)
        val after = moved.captureTree()
        if (refusedCell != null) return moveRefusal(state, refusedCell, targetListId, moving, moved)
        if (before == after) return state
        return commitDelta(moved, TreeMutationDelta(before = before, after = after, label = "Move cells"))
    }

    /** The selected cells — or [cells], whatever is selected ([SchedulerIntent.EmptyCells]) — taken out of their lists. */
    private fun reduceEmptySelected(state: SchedulerState, label: String = "Clear cells", cells: Set<CellId>? = null, via: CellId? = null): SchedulerState {
        if (state.editSession != null) return state
        val targets =
            (cells ?: SchedulerDomain.activeSelectionCells(state.selection))
                .filter { SchedulerDomain.isSelectableCell(state, it) }
        if (targets.isEmpty()) return state
        // A row that is there by the graph alone (ElementGraph): its own row, in another list, is not the one taken out. What put it here is:
        // the category it has of the row above; a sub-list, or what that row takes in, is not one row's to undo.
        val otherVias = if (cells == null) SchedulerDomain.selectionHighlightVias(state) else emptyMap()
        val above = targets.associateWith { if (it in otherVias) otherVias[it] else if (cells == null) state.selection.renderVia else via }
        val borrowed = targets.filter { org.example.project.scheduler.domain.ElementGraph.isBorrowed(state, it, above[it]) }
        if (borrowed.isNotEmpty()) {
            fun keyOf(cell: CellId?) = org.example.project.scheduler.domain.SearchDomain.taskKey(state.cells[cell]?.taskId ?: org.example.project.scheduler.model.WellKnownIds.ROOT_TASK)
            val links = borrowed.map { keyOf(above[it]) to keyOf(it) }
            borrowed.zip(links).firstOrNull { (_, link) -> state.elementCategories.none { it.parent == link.first && it.child == link.second } }?.let { (cell, _) ->
                val (row, over) = listOf(cell, above[cell]).map { org.example.project.scheduler.domain.EditRefusal.quoted(state, state.cells[it]?.taskId) }
                return org.example.project.scheduler.domain.EditRefusal.refused(
                    state, null, "Row not removed",
                    "$row is under $over because of its sub-list, or of what $over takes in, and not by a category of its own: change those in the actions of $row or $over",
                )
            }
            val without = elementsUnit(state, "Categories") { s -> links.fold(s) { acc, (parent, child) -> org.example.project.scheduler.domain.ElementCategories.with(acc, child, parent, on = false) } }
            val own = targets - borrowed.toSet()
            return if (own.isEmpty()) without else reduceEmptySelected(without, label, own.toSet(), via)
        }
        val before = state.captureTree()
        var next = state
        // User rule 2026-12-01: Delete takes the selected ROWS out of their lists; their tasks stay in the account, in
        // their other cells, and can still be laid on the calendar. Wiping one out is its own actions' "Delete".
        for (cellId in targets) {
            next = applySetCellTitle(next, cellId, "", keepTask = true)
        }
        // PRD §4 Empty cells management: remove emptied cells except the absolute bottom
        // cell of each sublist (same cleanup as exiting Edit Mode).
        val cleaned = evaluatePostEditCleanup(next)
        val after = cleaned.captureTree()
        val selectionAfter =
            adjustSelectionAfterRemovedCells(
                beforeCleanup = next,
                afterCleanup = cleaned,
                selection = state.selection,
            )
        if (before == after && selectionAfter == state.selection) return state
        return commitDelta(
            state,
            EmptyCellsDelta(
                treeBefore = before,
                treeAfter = after,
                selectionBefore = state.selection,
                selectionAfter = selectionAfter,
                label = label,
            ),
        )
    }

    /**
     * User rule 2026-12-01: [ids] wiped out of the account ([SchedulerIntent.WipeTasks]) — ONE History Unit
     * ([CompositeDelta]): the blocks and recorded time first (taken off the tasks while they stand), then the tree, then
     * the links and presses. Undone in reverse: the tree puts the tasks back, then their time comes back onto them.
     */
    private fun reduceWipeTasks(state: SchedulerState, ids: List<TaskId>): SchedulerState {
        if (state.editSession != null || state.searchEditSession != null) return state
        val gone = ids.filterTo(LinkedHashSet()) { it in state.tasks && !SchedulerDomain.isRootTask(it) }
        if (gone.isEmpty()) return state
        val keys = gone.mapTo(HashSet(), org.example.project.scheduler.domain.SearchDomain::taskKey)
        val label = if (gone.size == 1) "Delete \"${state.tasks.getValue(gone.first()).title}\"" else "Delete ${gone.size} tasks"
        // 1. Their blocks and their recorded time.
        val panels = state.panels.filterNot { it.taskId in gone }
        val hidden = state.hiddenPanels.filterNot { it.panel.taskId in gone }
        val records = RecordChanges.of(gone.associateWith { state.tasks.getValue(it).record }, emptyMap())
        val timeless = state.copy(
            panels = panels,
            hiddenPanels = hidden,
            tasks = state.tasks.mapValues { (id, task) -> if (id in gone) task.copy(record = emptyList()) else task },
        )
        // 2. The tree: every row holding them taken away, then the tasks and what names them.
        var tree = timeless
        for (cell in timeless.cells.values.filter { it.taskId in gone }) {
            tree = applySetCellTitle(tree, cell.id, "", keepTask = true)
        }
        tree = evaluatePostEditCleanup(tree)
        val kept = (tree.tasks - gone).mapValues { (_, task) ->
            task.copy(childTaskIds = task.childTaskIds.filterNot { it in gone }, fulfilment = task.fulfilment.filterKeys { it !in gone })
        }
        tree = tree.copy(
            tasks = kept,
            titleToTaskIds = gone.fold(tree.titleToTaskIds) { index, id ->
                SchedulerDomain.removeTitleMapping(index, state.tasks.getValue(id).title, id)
            },
            mdElements = tree.mdElements.map { md -> if (md.of.any { it in keys }) md.copy(of = md.of.filterNot { it in keys }) else md },
        )
        tree = SchedulerDomain.pruneDetachedTree(tree)
        // 3. Its links, the presses set on its rows, its associations and its lists.
        val links = tree.elementLinks.filterNot { it.parent in keys || it.child in keys }
        val bindings = tree.pressBindings.filterNot { it.element in keys }
        val associations = tree.associations.filterNot { it.element in keys || it.other in keys }
        val lists = tree.elementLists.filterNot { it.element in keys }.map { l -> if (l.members.any { it in keys }) l.copy(members = l.members.filterNot { it in keys }) else l }
        val rules = org.example.project.scheduler.domain.GraphFormulas.without(tree.graphRules.filterNot { org.example.project.scheduler.domain.GraphRules.names(it, keys) }, keys)
        val after = tree.copy(elementLinks = links, pressBindings = bindings, associations = associations, elementLists = lists, graphRules = rules)
        val parts = listOfNotNull(
            PanelDelta(state.panels, panels, label, records = records, hidden = EntryChanges.ofList(state.hiddenPanels, hidden) { it.id })
                .takeIf { panels != state.panels || records.tasks.isNotEmpty() || hidden != state.hiddenPanels },
            treeChangeDelta(timeless, tree, label),
            ElementLinksDelta(state.elementLinks, links).takeIf { links != state.elementLinks },
            PressBindingsDelta(state.pressBindings, bindings).takeIf { bindings != state.pressBindings },
            SettingsDelta.of(state, state.copy(associations = associations, elementLists = lists, graphRules = rules), label)
                .takeIf { associations != state.associations || lists != state.elementLists || rules != state.graphRules },
        )
        return commitDelta(state, CompositeDelta(parts, label), committed = after)
    }

    /**
     * PRD §7 window navigation. Focus moves and **nothing else does**: the tree's selection and its Edit
     * Mode belong to the tree, not to whichever window the pointer went to next, so reaching for the
     * calendar and coming back leaves the rename in progress exactly where it was. (What ends a selection is a
     * click in its own section — docs/general/window_row.md § *Row selection*, `ui/SectionSelection.kt` — and Escape is the one
     * thing that leaves Edit Mode without committing to a neighbour.)
     *
     * The navigation is recorded as a WindowNav History Unit (shown in the History Manager but, for now,
     * not walked by any undo/redo command). A no-op when focus does not actually change.
     */
    private fun reduceFocusWindow(state: SchedulerState, window: HistoryWindow, instance: String): SchedulerState {
        if (state.focusedWindow == window && state.focusedInstance == instance) return state
        // User rule 2026-11-22: a pop-up holding the keyboard gives it back to its window first — a position of its own,
        // so walking back from the window moved to lands on the window the pop-up hung from, and the next step on the
        // pop-up. Recorded here, not when the platform says the pop-up lost the keyboard, which can come after.
        val left = popupHolder(state)?.let { held ->
            commitDelta(state, ExternalDelta(ExternalKeys.POPUP, held, null, POPUP_LEFT_LABEL), HistoryCategory.WindowNav)
        } ?: state
        return commitDelta(
            left,
            FocusDelta(before = state.focusedWindow, after = window, beforeInstance = state.focusedInstance, afterInstance = instance),
            HistoryCategory.WindowNav,
        )
    }

    /**
     * [SchedulerIntent.MadeIn]: the inner intent reduced as if [SchedulerIntent.MadeIn.window] had the focus — which
     * is what the stamp reads ([HistoryUnit.window]) — and the focus put back where it was after. An inner intent
     * that moves the focus itself keeps its move.
     */
    private fun reduceMadeIn(state: SchedulerState, intent: SchedulerIntent.MadeIn): SchedulerState {
        if (state.focusedWindow == intent.window && state.focusedInstance == intent.instance) return reduce(state, intent.inner)
        val inWindow = state.copy(focusedWindow = intent.window, focusedInstance = intent.instance)
        val out = reduce(inWindow, intent.inner)
        if (out === inWindow) return state
        return if (out.focusedWindow == intent.window && out.focusedInstance == intent.instance) {
            out.copy(focusedWindow = state.focusedWindow, focusedInstance = state.focusedInstance)
        } else {
            out
        }
    }

    /** PRD §5: [SchedulerIntent.SelectInWindow] — a [WindowSelectionDelta] unless it is a reset or no change. */
    private fun reduceSelectInWindow(state: SchedulerState, intent: SchedulerIntent.SelectInWindow): SchedulerState {
        val key = windowSelectionKey(intent.window, intent.instance)
        val before = state.windowSelections[key]
        if (before == intent.key) return state
        val delta = WindowSelectionDelta(intent.window, intent.instance, before, intent.key)
        // A reset (a new search starting on its first row) is not a position the user took.
        return if (intent.record) commitDelta(state, delta, HistoryCategory.Selection) else delta.redo(state)
    }

    /**
     * PRD §5: the selection unit of a tree drawn in a section of a Search window ([ViewSelectionDelta]) — committed beside
     * whatever the gesture did to the tree, when the cells selected in [section] are not those of [was], before it.
     */
    private fun withViewSelectionUnit(folded: SchedulerState, window: HistoryWindow, section: String, was: SchedulerState): SchedulerState {
        val before = was.searchSelections[section]
        val after = folded.searchSelections[section]
        return if (before == after) folded else commitDelta(folded, ViewSelectionDelta.of(window, section, before, after), HistoryCategory.Selection)
    }

    private fun reduceExitEdit(
        state: SchedulerState,
        navigation: EditExitNavigation,
    ): SchedulerState {
        if (state.editSession == null) return state
        val editingCellId = state.editSession.cellId
        val editingVia = state.editSession.renderVia
        var next = endEditSession(state)

        val newMain =
            when (navigation) {
                EditExitNavigation.Down ->
                    SchedulerDomain.neighborSelectableOccurrence(next, editingCellId, editingVia, 1)
                        ?.cellId ?: editingCellId
                EditExitNavigation.Up ->
                    SchedulerDomain.neighborSelectableOccurrence(next, editingCellId, editingVia, -1)
                        ?.cellId ?: editingCellId
                EditExitNavigation.Stay -> editingCellId
                EditExitNavigation.TabToChild -> {
                    val cell = next.cells[editingCellId]
                    val taskId = cell?.taskId
                    val childListId = taskId?.let { next.tasks[it]?.childListId }
                    if (childListId == null) {
                        editingCellId
                    } else {
                        if (editingCellId !in next.expanded) {
                            // Tab OPENS the row, so it pays what the row owes exactly as the arrow does.
                            next = commitDelta(paidDefaultSubtree(next, editingCellId), ToggleExpandDelta(editingCellId))
                        }
                        SchedulerDomain.firstSelectableChild(next, editingCellId) ?: editingCellId
                    }
                }
            }

        if (newMain == next.selection.main && next.selection.selected.isEmpty()) return next
        // Only Tab-into-child renders the new main via the cell we were editing (its parent).
        // Sibling moves (Up/Down) must resolve their own render-via, otherwise the highlight
        // is pinned to the former cell and never appears on the moved selection.
        val explicitVia =
            if (navigation == EditExitNavigation.TabToChild && newMain != editingCellId) {
                editingCellId
            } else {
                null
            }
        return commitDelta(
            next,
            SetSelectionDelta(
                before = next.selection,
                after = selectionFor(next, main = newMain, explicitVia = explicitVia),
            ),
            HistoryCategory.Selection,
        )
    }

    private fun applySelectionChange(
        state: SchedulerState,
        newSelection: SchedulerSelection,
        clickedCellId: CellId,
    ): SchedulerState {
        // Skip recording a no-op selection change so re-clicking an already-selected cell (or the
        // single-click reset that collapses a still-intact multi-selection) doesn't push an empty
        // undo step onto the history.
        var next =
            if (newSelection == state.selection) {
                state
            } else {
                commitDelta(
                    state,
                    SetSelectionDelta(
                        before = state.selection,
                        after = newSelection,
                    ),
                    HistoryCategory.Selection,
                )
            }
        val editing = state.editSession
        if (editing != null && clickedCellId != editing.cellId) {
            next = endEditSession(next)
        }
        return next
    }

    // ----- PRD §8/§9 task panels (recorded in the Calendar history category) --------------------

    /** Commit a panel-list change as a calendar delta (a no-op change pushes nothing). */
    private fun commitPanels(
        state: SchedulerState,
        after: List<TaskPanel>,
        label: String = "Calendar edit",
        /** Record periods the same gesture moves: one unit, one Ctrl+Z ([PanelDelta.records]). */
        records: RecordChanges = RecordChanges(emptyMap(), emptyMap()),
        /**
         * The panels the unit starts from, where [state] already holds a step of the same gesture (an occurrence
         * taken out of its pattern, then moved): one unit, one Ctrl+Z.
         */
        historyBefore: List<TaskPanel>? = null,
        /**
         * The state the unit starts from, where [state] already holds what [resolveScreenOverrides] hid or gave back:
         * its hidden levels and its tasks' records are the unit's "before".
         */
        levelsBefore: SchedulerState? = null,
    ): SchedulerState {
        val before = historyBefore ?: state.panels
        val start = levelsBefore ?: state
        val hidBefore = start.hiddenPanels
        // PRD §8: same-task panels auto-merge (unless their pin state differs) the moment an add / edit
        // / move / resize / pin makes them touch or overlap.
        val merged = SchedulerDomain.mergeSameTaskPanels(after)
        // `docs/scheduler_input_requirements.md`: the timeline is the overlap of the tm_levels — settled here for
        // every calendar edit, so a block removed or moved away gives back what it stood over.
        val (levelled, shown) = settleLevels(state.copy(panels = before, hiddenPanels = hidBefore), state, merged)
        val (settled, normalized) = throughTheRules(start.copy(panels = before), levelled, shown)
        val hidAfter = TimelineLevels.purged(settled.hiddenPanels, clock.nowMillis())
        // The work the levels hid under a period, or gave back: in the unit too, so one Ctrl+Z walks all of it.
        val moved = settled.tasks.keys.filter { id -> start.tasks[id]?.let { it.record != settled.tasks.getValue(id).record } == true }
        val levelRecords =
            RecordChanges.of(moved.associateWith { start.tasks.getValue(it).record }, moved.associateWith { settled.tasks.getValue(it).record })
        val allRecords =
            if (moved.isEmpty()) records
            else RecordChanges(
                (levelRecords.added.keys + records.added.keys).associateWith { levelRecords.added[it].orEmpty() + records.added[it].orEmpty() },
                (levelRecords.removed.keys + records.removed.keys).associateWith { levelRecords.removed[it].orEmpty() + records.removed[it].orEmpty() },
            )
        val from =
            if (before === state.panels && hidBefore == state.hiddenPanels && settled === state && moved.isEmpty()) state
            else settled.copy(
                panels = before,
                hiddenPanels = hidBefore,
                tasks = if (moved.isEmpty()) settled.tasks else settled.tasks + moved.associateWith { settled.tasks.getValue(it).copy(record = start.tasks.getValue(it).record) },
            )
        if (before == normalized && allRecords.tasks.isEmpty() && hidBefore == hidAfter) return from
        val hidden = EntryChanges.ofList(hidBefore, hidAfter) { it.id }
        val committed = commitDelta(from, PanelDelta(before, normalized, label, allRecords, hidden), HistoryCategory.Calendar)
        // Records are not in the scheduling signature: work that left or came back re-plans here, as a strip did.
        return if (moved.isEmpty()) committed else refilledAfterRecordChange(committed)
    }

    /**
     * The tm_levels ([TimelineLevels]), for one calendar edit: [panels] — what the edit makes of [origin]'s — once the
     * levels are applied from top to bottom over the stretches the edit touched ([TimelineLevels.settle]). What the hand
     * [positioned] — a block, or the panels one is drawn as — is first the newest edit there is ([TimelineLevels.stated]).
     * The answer's state carries the hidden levels and the ids it allocated; its panels are still the caller's to commit.
     */
    private fun settleLevels(
        origin: SchedulerState,
        working: SchedulerState,
        edited: List<TaskPanel>,
        positioned: Collection<String> = emptyList(),
    ): Pair<SchedulerState, List<TaskPanel>> {
        if (edited === origin.panels && working.hiddenPanels === origin.hiddenPanels) return working to edited
        val was = origin.panels.associateBy { it.id }
        @Suppress("NAME_SHADOWING")
        var working = working
        val stack =
            if (positioned.isEmpty()) TimelineLevels.Settled(edited, working.hiddenPanels)
            else TimelineLevels.stated(edited, working.hiddenPanels, was, positioned, editDate(origin)) {
                val (id, next) = working.allocatePanelId()
                working = next
                id
            }
        val panels = stack.panels
        val now = panels.associateBy { it.id }
        val windows = ArrayList<TaskTimeRange>()
        for (p in panels) {
            if (!TimelineLevels.isSingle(p)) continue
            val old = was[p.id]
            if (old != null && old.startEpochMillis == p.startEpochMillis && old.endEpochMillis == p.endEpochMillis &&
                old.taskId == p.taskId && old.restrictiveKind == p.restrictiveKind && old.tmLevel == p.tmLevel && old.statedAtMillis == p.statedAtMillis &&
                old.saidAtMillis == p.saidAtMillis &&
                old.tmShare == p.tmShare && old.presence == p.presence && old.layoutWeight == p.layoutWeight &&
                SchedulerDomain.isPinnedByUser(old) == SchedulerDomain.isPinnedByUser(p) && TimelineLevels.isSingle(old)
            ) continue
            windows += TaskTimeRange(p.startEpochMillis, p.endEpochMillis)
            if (old != null) windows += TaskTimeRange(old.startEpochMillis, old.endEpochMillis)
        }
        for (old in origin.panels) {
            if (old.id !in now && TimelineLevels.isSingle(old)) windows += TaskTimeRange(old.startEpochMillis, old.endEpochMillis)
        }
        // The hidden pieces a move carried — where they were and where they are now — or given another percentage.
        if (stack.hidden !== working.hiddenPanels || positioned.isNotEmpty() && working.hiddenPanels !== origin.hiddenPanels) {
            val hidBefore = origin.hiddenPanels.associateBy { it.id }
            for (h in stack.hidden) {
                val old = hidBefore[h.id]
                if (old == h || h.record || h.panel.repeat != null) continue
                windows += TaskTimeRange(h.panel.startEpochMillis, h.panel.endEpochMillis)
                if (old != null) windows += TaskTimeRange(old.panel.startEpochMillis, old.panel.endEpochMillis)
            }
        }
        windows += windowsOfPatterns(TimelineLevels.Settled(origin.panels, origin.hiddenPanels), stack)
        if (windows.isEmpty() && TimelineLevels.patternsOf(panels, stack.hidden).isEmpty()) return working to panels
        val rules = rulesOnEdits(working.copy(panels = panels, hiddenPanels = stack.hidden))
        val (blocks, settled) = settledBlocks(working, panels, stack.hidden, windows, rules)
        // (with rules of the user's, once they are read on what the edit leaves: [throughTheRules])
        if (rules != null) return blocks to settled
        return WorkUnderBlocks.settled(blocks, settled, windows, frozenScreenBreaks()?.breaks.orEmpty()) to settled
    }

    /** [panels] and [hidden] over [windows] once the levels are applied ([TimelineLevels.settle]): [working] with what they hide, and what shows. */
    private fun settledBlocks(
        working: SchedulerState, panels: List<TaskPanel>, hidden: List<HiddenPanel>, windows: List<TaskTimeRange>, rules: RulesOnEdits?,
    ): Pair<SchedulerState, List<TaskPanel>> {
        var allocating = working
        val settled =
            TimelineLevels.settle(panels, hidden, TreeConstraints.tasksInPeriods(working), working.periodKindConfig, windows, rules = rules, nowMillis = clock.nowMillis(), allocate = {
                val (id, next) = allocating.allocatePanelId()
                allocating = next
                id
            })
        return (if (settled.hidden === working.hiddenPanels && allocating === working) working else allocating.copy(hiddenPanels = settled.hidden)) to settled.panels
    }

    /** What the rules the user wrote say of [state]'s calendar ([RulesOnEdits]); null where they say nothing of the line. */
    private fun rulesOnEdits(state: SchedulerState): RulesOnEdits? =
        RulesOnEdits.of(state, clock.nowMillis(), frozenScreenBreaks(), limit = editRulesWork)

    /**
     * **What an edit leads to behind the chip through the rules the user wrote** ([RulesOnEdits]): [working]'s work and
     * [panels] — the calendar once the edit's blocks have settled — with, where [origin]'s line was not theirs,
     *
     * - the work those blocks keep out by the rules hidden, as the work under a block is ([WorkUnderBlocks.settled]), and given back
     *   where they no longer do;
     * - what the rules put there because of what is there now, without what they put because of what was: a change is there as
     *   long as its reason is.
     *
     * What was lived against the rules, or under others, stays: only what the edit changes is looked at. Ahead of the chip the
     * plan does all this. The very same where the account has no such rules.
     */
    private fun throughTheRules(origin: SchedulerState, working: SchedulerState, panels: List<TaskPanel>): Pair<SchedulerState, List<TaskPanel>> {
        val then = rulesOnEdits(origin) ?: return working to panels
        val now = clock.nowMillis()
        val changed = RulesOnEdits.changedBetween(origin, working.copy(panels = panels), now)
        if (changed.isEmpty()) return working to panels
        val banked = frozenScreenBreaks()?.breaks.orEmpty()
        val windows = changed.filter { it.startEpochMillis - then.reachMillis < now }
        if (windows.isEmpty()) return WorkUnderBlocks.settled(working, panels, changed, banked) to panels
        val around = windows.map { TaskTimeRange(it.startEpochMillis - then.reachMillis, it.endEpochMillis + then.reachMillis) }
        val refusedThen = then.workRefused(windows)
        val laidThen = then.laidBehind(windows)
        var state = working
        var shown = panels
        for (step in 1..RULES_BEHIND_STEPS) {
            val there = rulesOnEdits(state.copy(panels = shown)) ?: break
            val refused = there.workRefused(windows)
            val fresh =
                refused.mapValues { (id, spans) ->
                    val lived = SchedulerDomain.intersectRegions(refusedThen[id].orEmpty(), origin.tasks[id]?.record.orEmpty())
                    SchedulerDomain.subtractRegions(spans, lived)
                }
            val laid = SchedulerDomain.withRuleLaidUnderEdits(state, SchedulerDomain.withRuleLaidBehind(panels, laidThen, there.laidBehind(windows)), around)
            val known = panels.filterTo(HashSet(), SchedulerDomain::isRuleLaid)
            val next = WorkUnderBlocks.settled(state, laid, around, banked, refused, fresh, laid.filter { SchedulerDomain.isRuleLaid(it) && it !in known })
            if (next === state && laid == shown) break
            state = next
            shown = laid
        }
        return state to shown
    }

    /** How many times what the rules put behind the chip and the work it leaves there are read, one after the other ([throughTheRules]). */
    private const val RULES_BEHIND_STEPS: Int = 4

    /**
     * PRD §8 pin switches → the scheduler's single fixed flag ([TaskPanel.pinned]). In this pass only the
     * **existence** pin is enforced (a fixed panel survives + constrains a reschedule); the position /
     * spanning / distance pins are stored on the panel but their partial enforcement is a follow-up.
     */
    private fun derivePinned(pins: PanelPins): Boolean = pins.existence

    /**
     * PRD §8: the same flag for a panel that may be a **restrictive period**, which never carries it.
     *
     * A period reaches the scheduler by its KIND, not by a pin (`docs/invariants/scheduler.md` § *What
     * reaches the scheduler*): [SchedulerDomain.fillSchedule] keeps every [TaskPanel.isRestrictivePeriod]
     * panel whatever its pins, and [SchedulerDomain.isSchedulerFixed] is what puts a panel in the walk's
     * **pre-placed blocks** — a list of blocks OWNED BY A TASK. Letting a hand-drawn period set `pinned`
     * would enter it there as a block owned by nobody, on top of the period it already is.
     *
     * Its `pins.existence` is still set (and shown, checked, by the calendar's pin box): a period the user
     * drew is a pre-placed thing, it is simply pre-placed as a period. Switched off, it is
     * [TaskPanel.periodUnpinned] (`calendar requirements.md`: the generated script may then remove it).
     */
    private fun derivePinned(pins: PanelPins, panel: TaskPanel): Boolean =
        derivePinned(pins) && !panel.isRestrictivePeriod

    private fun reduceAddTaskPanel(
        state: SchedulerState,
        intent: SchedulerIntent.AddTaskPanel,
    ): SchedulerState {
        // Keep end strictly after start: a point is held as the shortest block there is ([SchedulerDomain.placedEnd]).
        val end = SchedulerDomain.placedEnd(intent.startEpochMillis, intent.endEpochMillis)
        val (panelId, allocated) = state.allocatePanelId()
        val panel =
            TaskPanel(
                id = panelId,
                taskId = intent.taskId,
                title = intent.title,
                startEpochMillis = intent.startEpochMillis,
                endEpochMillis = end,
                pinned = derivePinned(intent.pins),
                pins = intent.pins,
                auto = false,
            )
        val (resolved, resolvedPanels) = resolveScreenOverrides(allocated, allocated.panels + panel, panelId)
        return commitPanels(resolved, resolvedPanels, label = "Add panel", levelsBefore = state)
    }

    /**
     * PRD §8 contextual menu **"add"** → *restrictive period*: lay a period of the chosen KIND.
     *
     * `side-dev/README.md` § *Restrictive Period*: a period is a start, an end and a kind, so this is the ONE
     * place a period is laid, whichever kind it is — `no on-screen task`, `no task allowed`, PRD §17's
     * `before bed`, or one the account defined. Nothing here branches on the kind: the title comes from
     * [PeriodKinds.periodTitle], the two legacy flags from [PeriodKinds.legacyNoScreenFlag] /
     * [PeriodKinds.legacyInactivityFlag] (kept only because the codec and the merge still read them), and what
     * the period DOES to the panels and the records around it is read from each task's resilience to the kind
     * ([resolveScreenOverrides], [stripRecordsUnderPeriod]).
     *
     * The record strip is applied to the span the user ENDS UP with, not the span they typed: a `no on-screen
     * task` period laid across others has swallowed them ([SchedulerDomain.unifyNoScreenPeriods]), and the
     * work under the whole union is what the period says did not happen.
     */
    private fun reduceAddRestrictivePeriod(
        state: SchedulerState,
        intent: SchedulerIntent.AddRestrictivePeriod,
        /** The id of the panel this period takes the place of, leaving in the same unit ([reducePlaceDerivedPeriod]). */
        replacing: String? = null,
        label: String = "Add period",
        /** The state the gesture started from, where [state] already holds a step of it ([reduceDragBlock]). */
        origin: SchedulerState? = null,
    ): SchedulerState {
        val kind = PeriodKinds.normalize(intent.kind)
        if (kind.isBlank()) return state
        val end = SchedulerDomain.placedEnd(intent.startEpochMillis, intent.endEpochMillis)
        val (panelId, allocated) = state.allocatePanelId()
        val panel =
            TaskPanel(
                id = panelId,
                taskId = null,
                title = PeriodKinds.periodTitle(kind),
                startEpochMillis = intent.startEpochMillis,
                endEpochMillis = end,
                noScreen = PeriodKinds.legacyNoScreenFlag(kind),
                inactivity = PeriodKinds.legacyInactivityFlag(kind),
                periodKind = kind,
                // PRD §8: a period the user drew is a pre-placed thing, so the calendar's pin box reads
                // CHECKED on it. `pinned` stays false all the same — see [derivePinned]'s overload.
                pins = PanelPins(existence = true),
                repeat = org.example.project.scheduler.model.PanelRepeat.of(intent.repeatEveryDays, null),
                // A night (an hour before bed) moved out of the Sleep schedule: the schedule's exception names it.
                patternOrigin =
                    replacing?.takeIf {
                        it.startsWith(DERIVED_SLEEP_ID_PREFIX) || it.startsWith(SchedulerDomain.BEFORE_BED_PANEL_ID_PREFIX)
                    }.orEmpty(),
            )
        val (resolved, resolvedPanels) =
            resolveScreenOverrides(allocated, allocated.panels.filterNot { it.id == replacing } + panel, panelId)
        val laid = resolvedPanels.firstOrNull { it.id == panelId } ?: panel
        // Where it was is left as it is (2026-12-04, `docs/scheduler/`: behind the chip only the user's edit, and what it
        // contradicts, change the line — the hole rule of 2026-10-07 that filled it from its edges is gone).
        val committed = commitPanels(resolved, resolvedPanels, label = label, historyBefore = origin?.panels, levelsBefore = origin ?: state)
        return withStrippedRecordsInUnit(origin ?: state, committed) { stripRecordsUnderPeriod(it, laid) }
    }

    /**
     * [SchedulerIntent.SetLineMode], at the chip. Mode "inactivity" switched off leaves "inactivity" behind the chip from where it was
     * switched on: a period stated as the chip leaves it, which wins over all the user had put there by then (*"Mode rules win over user
     * edits"*) and not over what they put there afterwards.
     * One unit, among the settings': undone, the mode is on again and the period is not there.
     *
     * The other modes its action switches ([LineModes.actionOf]) go with it, in that unit. A combination that cannot be is refused, and said.
     */
    private fun reduceSetLineMode(state: SchedulerState, mode: LineMode, on: Boolean): SchedulerState {
        if (LineModes.isOn(state.modeSwitches, mode) == on) return state
        val now = clock.nowMillis()
        val since = LineModes.onSince(state.modeSwitches, LineMode.Inactivity)
        val then = LineModes.switchedWithItsAction(state.modeSwitches, state.modeActions, mode, on, now)
        val already = LineModes.impossible(LineModes.onNow(state.modeSwitches)).toSet()
        if (LineModes.impossible(LineModes.onNow(then)).any { it !in already }) {
            val why = LineModes.whyImpossible(LineModes.onNow(then))!! + ". Change what mode \"${mode.title}\" switches with it"
            return org.example.project.scheduler.domain.EditRefusal.refused(state, state.copy(modeSwitches = then), "Refused: these modes cannot be together", why)
        }
        val label = "Mode \"${mode.title}\" " + if (on) "on" else "off"
        fun switched(s: SchedulerState) = s.copy(modeSwitches = then)
        if (LineModes.isOn(then, LineMode.Inactivity) || since == null || now - since < SchedulerDomain.MIN_MANUAL_ENTRY_MILLIS) return settingsUnit(state, label) { switched(it) }
        val (id, allocated) = state.allocatePanelId()
        val left =
            TaskPanel(
                id = id, taskId = null, title = PeriodKinds.periodTitle(PeriodKinds.INACTIVITY), startEpochMillis = since, endEpochMillis = now,
                noScreen = PeriodKinds.legacyNoScreenFlag(PeriodKinds.INACTIVITY), inactivity = PeriodKinds.legacyInactivityFlag(PeriodKinds.INACTIVITY),
                periodKind = PeriodKinds.INACTIVITY, pins = PanelPins(existence = true), statedAtMillis = now,
            )
        val laid = withStrippedRecordsInUnit(state, commitPanels(allocated, allocated.panels + left, label = label, levelsBefore = state)) { stripRecordsUnderPeriod(it, left) }
        val before = userUnits(state).keys
        val steps = userUnits(laid).filterKeys { it !in before }.entries.sortedBy { it.key.deviceSeq }.map { it.value.delta }
        val after = switched(laid)
        return commitDelta(state, CompositeDelta(steps + SettingsDelta.of(laid, after, label), label), committed = after.copy(histories = state.histories))
    }

    /** [SchedulerIntent.ModesOverBlocksAt]. The very same state where what the modes laid is what they ask. */
    private fun reduceModesOverBlocks(state: SchedulerState, atMillis: Long, mode: Int): SchedulerState {
        val modes = org.example.project.scheduler.domain.ModesOverBlocks
        val open = modes.openAt(state, atMillis)
        val timeZone = TimeZone.currentSystemDefault()
        val bare = withModesUpTo(state, atMillis)
        val asked = modes.over(modes.refusedAt(bare, atMillis, mode, frozenScreenBreaks(), timeZone), atMillis)
        val still = open.filter { state.panels.any { p -> p.id == it.id } }.associate { it.restrictiveKind to it.endEpochMillis }
        // (one that is there already goes on; a block stated over it since is refused again, above it)
        if (still == asked.mapValues { it.value.endEpochMillis } && modes.refusedAt(state, atMillis, mode, frozenScreenBreaks(), timeZone).isEmpty()) return state
        if (asked.isEmpty()) return bare
        var panels = bare.panels
        for ((kind, at) in asked) {
            val refused = PeriodKinds.refusedTaskOf(kind)?.let { state.tasks[TaskId(it)]?.title } ?: PeriodKinds.periodTitle(PeriodKinds.refusedPeriodOf(kind).orEmpty())
            val id = modes.idOf(at.startEpochMillis, kind)
            val laid =
                TaskPanel(
                    id = id, taskId = null, title = "no $refused", startEpochMillis = at.startEpochMillis, endEpochMillis = at.endEpochMillis,
                    periodKind = kind, pins = PanelPins(existence = true),
                )
            panels = TimelineLevels.placed(panels.filterNot { it.id == id } + laid, bare.hiddenPanels, id, editDate(state))
        }
        return laidByTheApp(bare, bare, panels)
    }

    /** The line as the modes find it at [atMillis]: what they laid ends there, and the blocks it was over go on. */
    internal fun withModesUpTo(state: SchedulerState, atMillis: Long): SchedulerState {
        val modes = org.example.project.scheduler.domain.ModesOverBlocks
        if (modes.openAt(state, atMillis).isEmpty()) return state
        fun cut(p: TaskPanel): TaskPanel? =
            if (!modes.isLaid(p) || p.endEpochMillis <= atMillis) p else if (p.startEpochMillis >= atMillis) null else p.copy(endEpochMillis = atMillis)
        return laidByTheApp(state, state.copy(hiddenPanels = state.hiddenPanels.mapNotNull { h -> if (h.record) h else cut(h.panel)?.let { if (it == h.panel) h else HiddenPanel(it) } }), state.panels.mapNotNull(::cut))
    }

    /**
     * [state] and [ids] for an edit of blocks the calendar shows ahead of the chip under a mode
     * ([org.example.project.scheduler.domain.ModesOverBlocks.asSeen]): the user holds what they see, so the line is as it is seen. The
     * mode lays again what it refuses of what the edit leaves.
     */
    private fun asSeen(state: SchedulerState, ids: Collection<String>): Pair<SchedulerState, Map<String, String>> {
        val modes = org.example.project.scheduler.domain.ModesOverBlocks
        val timeZone = TimeZone.currentSystemDefault()
        val same = ids.associateWith { it }
        if (ids.all { PanelRepeats.panelOf(state, it, timeZone) != null }) return state to same
        val now = clock.nowMillis()
        val seen = withModesUpTo(state, now)
        if (seen === state) return state to same
        return seen to ids.associateWith { id ->
            val name = modes.nameOf(id)
            if (!PanelRepeats.isOccurrenceId(name)) return@associateWith name
            // (a piece of an occurrence is named by where it begins, which is the chip)
            val whole = PanelRepeats.baseOf(seen, name)?.let { base -> PanelRepeats.indexOf(name)?.let { PanelRepeats.occurrence(base, it, timeZone) } }
            whole?.let { PanelRepeats.piecesOf(seen, it, timeZone).lastOrNull { p -> p.endEpochMillis > now }?.id } ?: name
        }
    }

    /** [panels] on [working]'s line, what stood on [origin]'s settled with them as at an edit, but no edit of the user's: in no history. */
    private fun laidByTheApp(origin: SchedulerState, working: SchedulerState, panels: List<TaskPanel>): SchedulerState =
        commitPanels(working, panels, levelsBefore = origin).copy(histories = origin.histories)

    /**
     * PRD §8 **"add…" / "edit…" window Save**: lay (or re-lay) every element the window holds in **one**
     * calendar delta — [SchedulerIntent.AddCalendarElements].
     *
     * It is the three single-element reducers above folded into one pass, and it must be a fold rather than
     * a loop of dispatches for a reason the single case cannot show: **each element resolves its overrides
     * against the calendar the ones before it have already changed.** Adding a `no screen` period and a
     * panel inside it in one Save has to leave the panel trimmed by the period exactly as drawing them one
     * after the other would — so the panel list is carried through [resolveScreenOverrides] element by
     * element and committed once at the end, and the id allocator is carried with it so two new panels can
     * never be handed the same id.
     *
     * The record strip runs AFTER the single commit, once per period laid, because it is not a history unit
     * at all (see [stripRecordsUnderPeriod]) — it is a side effect on the tasks, and running it inside the
     * fold would have it read a panel list that is still being built.
     *
     * An [CalendarElements.Kind.Alarm] draft is skipped here and nowhere else: an alarm is a row of
     * [SchedulerIntent.SetAlarms], which is a **Main** history unit (the intent says why).
     */
    private fun reduceAddCalendarElements(
        state: SchedulerState,
        drafts: List<CalendarElements.Draft>,
    ): SchedulerState {
        if (drafts.isEmpty()) return state
        var working = state
        var panels = state.panels
        val laidPeriods = ArrayList<TaskPanel>()
        // The task panels this Save lays: user 2026-12-05 (*"Add two tasks on the calendar on the position of the
        // right-click"*) — things added together are all wanted there, so a task panel laid over one laid by the same
        // Save shares its width ([TaskPanel.tmShare]) instead of hiding it; what was there before is hidden as ever.
        val laidTaskSpans = ArrayList<TaskTimeRange>()
        for (pending in drafts) {
            if (pending.kind == CalendarElements.Kind.Alarm) continue
            // A new task the Save makes ([CalendarElements.Draft.newTask]): a pathless task, a Main history unit of its
            // own as an alarm's is — so one Save still costs at most one Ctrl+Z per stack it touched.
            val draft =
                if (!pending.newTask || pending.taskId != null || pending.existingId != null) pending
                else {
                    val title = org.example.project.scheduler.domain.TaskNaming.newTaskName(working)
                    val made = reduce(working, SchedulerIntent.CreatePathlessTask(title))
                    val id = made.tasks.keys.firstOrNull { it !in working.tasks } ?: continue
                    working = made
                    pending.copy(taskId = id, name = title)
                }
            // A draft naming a panel that is gone (a sync removed it under the open window) is dropped
            // rather than re-added: the user was editing a thing that no longer exists.
            val index = draft.existingId?.let { id -> panels.indexOfFirst { it.id == id } } ?: -1
            if (draft.existingId != null && index < 0) continue
            val existing = if (index >= 0) panels[index] else null
            // A reminder tag is zero-duration by definition (PRD §14), so the minimum-length clamp every
            // other panel gets would turn every tag into a block.
            val end =
                if (draft.kind == CalendarElements.Kind.Reminder) draft.startMillis
                else SchedulerDomain.placedEnd(draft.startMillis, draft.endMillis)
            // Editing what the script placed makes it user-authored and re-ids it out of the script's own
            // namespaces — [reduceUpdateTaskPanel]'s rule, asked here for the same reason.
            val needsFreshId = existing == null || SchedulerDomain.isOfTheScript(existing)
            val (allocatedId, allocated) =
                if (needsFreshId) working.allocatePanelId() else existing!!.id to working
            working = allocated
            val panelId =
                if (draft.kind == CalendarElements.Kind.Reminder && existing == null) {
                    reminderPanelId(working, draft, allocatedId)
                } else {
                    allocatedId
                }
            val panel =
                // An edit of a block the user holds or the script placed makes it the user's, pinned — unless the edit is
                // what switches its existence pin off ([SchedulerDomain.pinsAfterEdit]).
                calendarElementPanel(
                    if (existing == null || draft.kind != CalendarElements.Kind.TaskPanel) draft
                    else draft.copy(pins = SchedulerDomain.pinsAfterEdit(SchedulerDomain.pinsOf(existing), draft.pins)),
                    existing, panelId, end,
                ).let { laid ->
                    if (existing != null || draft.kind != CalendarElements.Kind.TaskPanel) return@let laid
                    val share = laidTaskSpans.any { it.startEpochMillis < laid.endEpochMillis && laid.startEpochMillis < it.endEpochMillis }
                    laidTaskSpans += TaskTimeRange(laid.startEpochMillis, laid.endEpochMillis)
                    if (share) laid.copy(tmShare = true) else laid
                }
            val nextRaw =
                if (index >= 0) panels.toMutableList().also { it[index] = panel }
                else panels + panel
            val (resolved, resolvedPanels) = resolveScreenOverrides(working, nextRaw, panelId)
            working = resolved
            panels = resolvedPanels
            if (draft.kind == CalendarElements.Kind.RestrictivePeriod) {
                laidPeriods += resolvedPanels.firstOrNull { it.id == panelId } ?: panel
            }
        }
        val committed = commitPanels(working, panels, label = "Add to calendar", levelsBefore = state)
        return withStrippedRecordsInUnit(state, committed) { laid -> laidPeriods.fold(laid, ::stripRecordsUnderPeriod) }
    }

    /**
     * PRD §14: the id a manual reminder tag's panel carries — `chore-manual/{reminderId}/{n}`, the shape
     * [reduceAddReminder] mints, so a tag laid by the multi-element window and one laid by the reminder
     * editor are the same object. A blank draft id mints a fresh reminder, since a blank one decodes to
     * `null` and would drop the tag out of the id menu entirely.
     */
    private fun reminderPanelId(
        state: SchedulerState,
        draft: CalendarElements.Draft,
        allocatedId: String,
    ): String {
        val reminderId = draft.reminderId.ifBlank { SchedulerDomain.freshReminderId(state) }
        return SchedulerDomain.MANUAL_REMINDER_PREFIX + reminderId + "/" + allocatedId.substringAfterLast('/')
    }

    /**
     * **One draft as the panel it lays** — the per-kind half of [reduceAddCalendarElements], and the only
     * `when` over [CalendarElements.Kind] in the reducer.
     *
     * Each branch is the body of the single-element reducer it replaces, so the two can never lay two
     * different panels for one description: a period takes its title and its two legacy flags from
     * [PeriodKinds], a reminder is a zero-duration `chore` panel whose `checkedAtMillis` anchors the
     * recurrence, and a task panel is the bounds-and-pins commit. [existing] is non-null on an EDIT, and is
     * copied rather than rebuilt so everything the window does not ask about (the layout weight, a record's
     * provenance) survives the Save.
     */
    private fun calendarElementPanel(
        draft: CalendarElements.Draft,
        existing: TaskPanel?,
        panelId: String,
        end: Long,
    ): TaskPanel =
        when (draft.kind) {
            CalendarElements.Kind.TaskPanel ->
                (existing ?: TaskPanel(id = panelId, taskId = null, title = "", startEpochMillis = draft.startMillis, endEpochMillis = end)).copy(
                    id = panelId,
                    taskId = draft.taskId,
                    title = draft.name,
                    startEpochMillis = draft.startMillis,
                    endEpochMillis = end,
                    pinned = derivePinned(draft.pins),
                    pins = draft.pins,
                    auto = false,
                )
            CalendarElements.Kind.RestrictivePeriod -> {
                val kind = PeriodKinds.normalize(draft.periodKind)
                (existing ?: TaskPanel(id = panelId, taskId = null, title = "", startEpochMillis = draft.startMillis, endEpochMillis = end)).copy(
                    id = panelId,
                    taskId = null,
                    title = PeriodKinds.periodTitle(kind),
                    startEpochMillis = draft.startMillis,
                    endEpochMillis = end,
                    noScreen = PeriodKinds.legacyNoScreenFlag(kind),
                    inactivity = PeriodKinds.legacyInactivityFlag(kind),
                    periodKind = kind,
                    // PRD §8: a period the user drew is a pre-placed thing, so the pin box reads checked —
                    // `pinned` itself stays false ([derivePinned]'s overload says why).
                    pins = PanelPins(existence = true),
                    // `calendar requirements.md`: edited, a period the user had unpinned is pinned again (blue).
                    periodUnpinned = false,
                    auto = false,
                    tmFill = false,
                )
            }
            CalendarElements.Kind.Reminder ->
                (existing ?: TaskPanel(id = panelId, taskId = null, title = "", startEpochMillis = draft.startMillis, endEpochMillis = end)).copy(
                    id = panelId,
                    taskId = null,
                    title = draft.name,
                    startEpochMillis = draft.startMillis,
                    endEpochMillis = draft.startMillis,
                    pinned = draft.reminderPinned,
                    auto = false,
                    chore = true,
                    checked = draft.reminderChecked,
                    // PRD §14: checking freezes the tag where it was placed, which anchors the recurrence.
                    checkedAtMillis = if (draft.reminderChecked) draft.startMillis else null,
                )
            // Never reached: the caller skips alarms, which are rows of `SetAlarms` and not panels at all.
            CalendarElements.Kind.Alarm -> existing ?: TaskPanel(id = panelId, taskId = null, title = "", startEpochMillis = draft.startMillis, endEpochMillis = end)
        }

    /**
     * `side-dev/README.md` § *Restrictive Period*: **whether a period of [kind] REFUSES the task [panel]
     * stands for** — its resilience to that kind is `0`, so the multiplier on its priority there is zero and
     * it may not run inside.
     *
     * This one question replaced the pair the override rule used to ask ("is this an on-screen task panel?",
     * "is this a task panel at all?"), and it answers for every kind rather than for the two that have a
     * flag: against `no on-screen task` a `0` is exactly [Task.onScreen], against `no task allowed` every
     * task is `0` by its own name, and against one of the account's own it is whatever the period's own window has
     * handed out, or what it brings refuses. Adding a kind therefore adds nothing here.
     *
     * A panel with **no backing task** is refused by every kind: a calendar-only panel is a brand-new task's
     * worth of defaults ([Task.DEFAULT_RESILIENCE] — on screen), and there is nobody to have given it a
     * value above zero for anything else.
     */
    private fun periodRefuses(state: SchedulerState, panel: TaskPanel, kind: String): Boolean =
        SchedulerDomain.periodRefuses(TreeConstraints.tasksInPeriods(state), panel.taskId, kind, state.periodKindConfig)

    /**
     * PRD §8: true for a real (auto or user-authored) TASK panel of either screen kind — what an inactivity
     * period overrides, since grey refuses on-screen and off-screen tasks alike. The periods themselves and
     * the decorative reminder / screen-break / sleep bands are never one.
     *
     * Asked through [TaskPanel.isRestrictivePeriod], the single reading of a panel's kind, so a period of a
     * kind that has no legacy flag — PRD §17's "before bed", or one of the account's own — is a period here
     * too. Spelling out the four flags said the same thing for the four kinds that had one, and only those.
     */
    private fun isTaskPanel(panel: TaskPanel): Boolean = !panel.isRestrictivePeriod && !panel.chore

    /**
     * PRD §8 override resolution: after the user lays / moves / resizes panel [changedId], trim or delete the
     * panels it now overlaps that cannot coexist with it. A covered panel is deleted; one covered at an edge
     * is trimmed; one covered in the middle is split (the far piece gets a fresh id). Pieces shorter than
     * [SchedulerDomain.MIN_MANUAL_ENTRY_MILLIS] are dropped as slivers.
     *
     * **Who overrides whom is ONE question asked in both directions, and it is the README's:** a period and a
     * task panel cannot coexist exactly when the period REFUSES that task ([periodRefuses]). Laying the
     * period trims the task panels it refuses; laying the task panel trims the periods that refuse it. That
     * is a statement about resilience and nothing else, so it holds for the two kinds the menu used to name
     * and for `before bed` and the account's own alike — where the old spelling ("an on-screen task panel
     * overrides no-screen periods, an inactivity period overrides every task panel") was the same rule
     * enumerated for the two kinds that had a flag, and silently did nothing for a third.
     *
     * The periods it looks at on the task-panel side are the ones the **user drew**
     * ([SchedulerDomain.isUserPlaced]): a §15 screen break, a §17 sleep window and a wind-down hour are
     * `no task allowed` too, but they are re-laid wholesale by every fill and a hand-placed panel does not
     * delete them — it is placed *through* them (§15/§17 suspend a chunk rather than cutting it).
     *
     * The step BEFORE the trim is the one thing that is not an override: **two overlapping "No screen"
     * periods do not compete, they unify** ([SchedulerDomain.unifyNoScreenPeriods]) — the union is what the
     * trim below then applies, so a period laid across two others overrides the on-screen work under the
     * whole fused span. No exception list: it runs whatever [changedId] is, so a state that somehow holds
     * overlapping periods is fused by the next edit rather than kept.
     */
    private fun resolveScreenOverrides(
        state: SchedulerState,
        panels: List<TaskPanel>,
        changedId: String,
    ): Pair<SchedulerState, List<TaskPanel>> {
        // (Two overlapping periods of one kind used to be fused here; the lower one is now hidden under the higher by
        // the levels, so it is whole again when the other leaves — [TimelineLevels].)
        val changed = panels.firstOrNull { it.id == changedId } ?: return state to panels
        // The user has just STATED this period (drawn, moved or resized it): what an older build's line crossed of it before
        // is about a period that is no longer this one ([PeriodCrossing.sinceMillis]) — so a period stated over the past,
        // rewriting history, stands whole.
        @Suppress("NAME_SHADOWING")
        val state =
            if (SchedulerDomain.retractsAtScreen(changed, state.periodKindConfig)) {
                state.copy(periodCrossings = state.periodCrossings + (changedId to PeriodCrossing(sinceMillis = clock.nowMillis())))
            } else {
                state
            }
        // `docs/scheduler_input_requirements.md` § tm_levels: between two blocks a hand placed nothing is cut away —
        // the positioned block is raised above what it stands over and the levels hide what cannot share the stretch
        // with it ([settleLevels], below). What is still TRIMMED here is what the scheduler itself laid: the bottom
        // level, which the next fill lays again around the timeline this leaves.
        val trimTarget: (TaskPanel) -> Boolean =
            when {
                // A period the user just laid or dragged: it takes the task panels it refuses.
                changed.isRestrictivePeriod -> { p ->
                    isTaskPanel(p) && !TimelineLevels.participates(p) && !PanelRepeats.isOccurrence(p) && periodRefuses(state, p, changed.restrictiveKind)
                }
                !isTaskPanel(changed) -> return state to panels
                // A task panel the user just laid or dragged: the hand-drawn periods that refuse it are hidden under
                // it by the levels, never trimmed.
                else -> { _ -> false }
            }
        val over = TaskTimeRange(changed.startEpochMillis, changed.endEpochMillis)
        var working = state
        val out = ArrayList<TaskPanel>(panels.size)
        for (p in panels) {
            if (p.id == changedId || !trimTarget(p)) {
                out += p
                continue
            }
            // The one retraction rule ([SchedulerDomain.retractAround]), which the drag's preview reads too.
            // No piece left: the panel was fully covered (or only sub-minimum slivers remained) and is deleted.
            SchedulerDomain.retractAround(TaskTimeRange(p.startEpochMillis, p.endEpochMillis), over)
                .forEachIndexed { i, piece ->
                    // The first piece is the panel itself; the far side of a split gets a fresh id.
                    val id =
                        if (i == 0) {
                            p.id
                        } else {
                            val (newId, allocated) = working.allocatePanelId()
                            working = allocated
                            newId
                        }
                    out += p.copy(id = id, startEpochMillis = piece.startEpochMillis, endEpochMillis = piece.endEpochMillis)
                }
        }
        return settleLevels(state, working, out, positioned = listOf(changedId))
    }

    /**
     * `docs/scheduler_input_requirements.md`: *"When an orange outlined block/chip becomes blue outlined, that means that
     * the configuration that created this orange outlined block/chip gets an 'exception'"* — **the occurrence of a repeating
     * block [id] names — one derived, a piece of one, or the panel that carries the pattern, the first —, taken out of its
     * pattern where it stands**: the pattern skips it and keeps every other occurrence, and it is a block of its own, the user's,
     * stated when the pattern was, so covered where it was covered ([TimelineLevels]); what the hand then says of it is the edit.
     * The state (not committed: that edit is the unit) and what the occurrence was on the calendar by id, each with the id it has
     * now; null where [id] names nothing of an occurrence there is.
     */
    private fun takenOutOfPattern(state: SchedulerState, id: String): Pair<SchedulerState, Map<String, String>>? {
        val tz = TimeZone.currentSystemDefault()
        val occurrenceId = if (PanelRepeats.baseIdOf(id) == null) PanelRepeats.idOf(id, 0) else id
        val base = PanelRepeats.baseOf(state, occurrenceId) ?: return null
        val rule = base.repeat ?: return null
        val k = PanelRepeats.indexOf(occurrenceId) ?: return null
        val whole = PanelRepeats.occurrence(base, k, tz) ?: return null
        val pieces = PanelRepeats.piecesOf(state, whole, tz)
        if (pieces.none { it.id == occurrenceId }) return null
        var working = state
        fun fresh(): String {
            val (fresh, next) = working.allocatePanelId()
            working = next
            return fresh
        }
        val own = pieces.associate { it.id to fresh() }
        val block = own.getValue(pieces.first().id)
        fun of(id: String, at: TaskTimeRange) =
            whole.copy(id = id, startEpochMillis = at.startEpochMillis, endEpochMillis = at.endEpochMillis, tmOrigin = if (id == block) "" else block, patternOrigin = whole.id)
        fun spanOf(p: TaskPanel) = TaskTimeRange(p.startEpochMillis, p.endEpochMillis)
        val shown = pieces.map { of(own.getValue(it.id), spanOf(it)) }
        val covered = SchedulerDomain.subtractRegions(listOf(spanOf(whole)), pieces.map(::spanOf)).map { HiddenPanel(of(fresh(), it)) }
        // (the panel that carries the pattern is on the calendar as its first occurrence only: [TimelineLevels.isPattern])
        val left = base.copy(repeat = rule.copy(skipped = rule.skipped + k))
        val carries = state.panels.any { it.id == base.id } && k != 0L
        fun ofIt(p: TaskPanel) = PanelRepeats.baseIdOf(p.id) == base.id && PanelRepeats.indexOf(p.id) == k
        return working.copy(
            panels = state.panels.mapNotNull { if (it.id == base.id) left.takeIf { carries } else it.takeUnless(::ofIt) } + shown,
            hiddenPanels = state.hiddenPanels.filter { it.record || it.id != base.id } + (if (carries) emptyList() else listOf(HiddenPanel(left))) + covered,
        ) to (if (k == 0L) own + (base.id to block) else own)
    }

    /** Each of [ids] that names an occurrence of what repeats, taken out of its pattern ([takenOutOfPattern]): the state, and the ids they all have now. */
    private fun takenOutOfPatterns(state: SchedulerState, ids: Collection<String>): Pair<SchedulerState, Map<String, String>> {
        var source = state
        val own = HashMap<String, String>()
        for (id in ids) {
            if (id in own) continue
            own[id] = id
            val (taken, names) = takenOutOfPattern(source, id) ?: continue
            source = taken
            own += names
        }
        return source to own
    }

    private fun reduceUpdateTaskPanel(
        state: SchedulerState,
        intent: SchedulerIntent.UpdateTaskPanel,
        /** The state the gesture started from, where [state] already holds a step of it (an occurrence taken out). */
        gestureOrigin: SchedulerState? = null,
    ): SchedulerState {
        PanelRepeats.baseIdOf(intent.id)?.let { baseId ->
            val base = PanelRepeats.baseOf(state, intent.id) ?: return state
            val rule = base.repeat ?: return state
            val occurrence = PanelRepeats.panelOf(state, intent.id, TimeZone.currentSystemDefault()) ?: return state
            // `docs/scheduler_input_requirements.md`: *"When an orange outlined block/chip becomes blue outlined, that
            // means that the configuration that created this orange outlined block/chip gets an 'exception'"*. An
            // occurrence dragged or edited by hand LEAVES its pattern — the pattern skips it and keeps every other
            // occurrence where it was — and is a panel of its own from there, the user's. Only a new cadence said in
            // the edit window is a statement about the pattern itself (below).
            if (intent.repeatEveryDays == null || intent.repeatEveryDays == rule.everyDays) {
                val (taken, own) = takenOutOfPattern(state, intent.id) ?: return state
                return reduceUpdateTaskPanel(taken, intent.copy(id = own.getValue(intent.id), repeatEveryDays = null), gestureOrigin = gestureOrigin ?: state)
            }
            // A new cadence edits the PATTERN — its first occurrence moved by as much as this one was, and resized
            // like it.
            return reduceUpdateTaskPanel(
                state,
                intent.copy(
                    id = baseId,
                    startEpochMillis = base.startEpochMillis + (intent.startEpochMillis - occurrence.startEpochMillis),
                    endEpochMillis = base.endEpochMillis + (intent.endEpochMillis - occurrence.endEpochMillis),
                ),
            )
        }
        val panels = state.panels
        val index = panels.indexOfFirst { it.id == intent.id }
        if (index < 0) {
            // A pattern whose first occurrence does not show ([TimelineLevels.isPattern]): stated from where it is.
            val covered = state.hiddenPanels.firstOrNull { it.id == intent.id && !it.record && TimelineLevels.isPattern(it.panel) } ?: return state
            return reduceUpdateTaskPanel(state.copy(panels = panels + covered.panel, hiddenPanels = state.hiddenPanels - covered), intent, gestureOrigin = gestureOrigin ?: state)
        }
        val end = SchedulerDomain.placedEnd(intent.startEpochMillis, intent.endEpochMillis)
        // Editing what the script placed makes it user-authored; re-id it out of the script's own namespaces
        // (`auto/`, [SchedulerDomain.isRuleLaid]) so what the next plan lays can't collide with the kept (pinned) one.
        val existing = panels[index]
        // Moved back to where its pattern has it, an occurrence is the pattern's again (§ *Manual editing*).
        rejoinedPattern(state, existing, intent, end, gestureOrigin)?.let { return it }
        val stays = if (existing.repeat != null && intent.repeatEveryDays != null && intent.repeatEveryDays <= 0) firstShown(gestureOrigin ?: state, existing) else 0L
        if (stays > 0) {
            // It is to repeat no more: its first occurrence still on the calendar is what is left of it.
            val first = PanelRepeats.occurrence(existing, stays, TimeZone.currentSystemDefault())
            val left = first?.let { existing.copy(startEpochMillis = it.startEpochMillis, endEpochMillis = it.endEpochMillis, repeat = null) }
            val origin = gestureOrigin ?: state
            val others = panels.filterNot { it.id == existing.id }
            if (left == null) return commitPanels(state, others, label = "Edit panel", historyBefore = gestureOrigin?.panels, levelsBefore = origin)
            return reduceUpdateTaskPanel(
                state.copy(panels = others + left),
                intent.copy(
                    startEpochMillis = left.startEpochMillis + (intent.startEpochMillis - existing.startEpochMillis),
                    endEpochMillis = left.endEpochMillis + (end - existing.endEpochMillis), repeatEveryDays = null,
                ),
                gestureOrigin = origin,
            )
        }
        val (panelId, allocated) =
            if (SchedulerDomain.isOfTheScript(existing)) state.allocatePanelId() else intent.id to state
        val updated =
            heldByHand(
                existing, panelId, intent.taskId, intent.title, TaskTimeRange(intent.startEpochMillis, end), intent.pins, intent.allowOverlap,
                panels.filter { it.id != intent.id },
            ).copy(
                repeat =
                    if (intent.repeatEveryDays == null || intent.repeatEveryDays == existing.repeat?.everyDays) existing.repeat
                    // Another cadence numbers the occurrences anew, so the old exceptions name nothing any more, but the first.
                    else org.example.project.scheduler.model.PanelRepeat.of(
                        intent.repeatEveryDays, existing.repeat?.untilMillis, existing.repeat?.skipped.orEmpty().filterTo(HashSet()) { it == 0L },
                    ),
            ).let { moved ->
                // User rule 2026-10-07 (*"Any block can be dragged, it then gets a blue outline"*): a Sleep window the
                // past recorded, moved by hand, is the user's period of the kind `sleep` from then on — it would
                // otherwise stay one of the windows a fill re-lays, outlined as the schedule's.
                if (!existing.sleep) moved
                else moved.copy(
                    sleep = false,
                    taskId = null,
                    title = PeriodKinds.periodTitle(PeriodKinds.SLEEP),
                    noScreen = PeriodKinds.legacyNoScreenFlag(PeriodKinds.SLEEP),
                    inactivity = PeriodKinds.legacyInactivityFlag(PeriodKinds.SLEEP),
                    periodKind = PeriodKinds.SLEEP,
                    pinned = false,
                    pins = PanelPins(existence = true),
                )
            }
        // Brought back over a stretch the hole rule filled when it left, the block takes back what the rule put there.
        val back = takenBack(allocated, allocated.panels, existing.tmLeft, TaskTimeRange(intent.startEpochMillis, end))
        val (resolved, resolvedPanels) =
            resolveScreenOverrides(back.state, back.panels.map { if (it.id == intent.id) updated.copy(tmLeft = back.left) else it }, panelId)
        // A period dragged elsewhere leaves where it was as it is (2026-12-04, `docs/scheduler/`).
        val committed =
            commitPanels(
                resolved, resolvedPanels, label = "Edit panel",
                historyBefore = gestureOrigin?.panels, levelsBefore = gestureOrigin ?: state,
            )
        // PRD §8/§9: moving/resizing a period the user drew re-applies its rule over its NEW span, exactly as
        // laying it did — a period dragged over a past task must strip that work too. Asked through the kind
        // ([TaskPanel.isRestrictivePeriod]) so a kind with no legacy flag is one here as well, and through
        // [SchedulerDomain.isUserPlaced] because a fill-laid break or sleep band is not the user saying they
        // were not working. The NEW span is the resolved one: a no-screen period dragged onto another has
        // swallowed it (PRD §8 unify), and the work under the whole union is what the drag says did not
        // happen.
        val moved = resolvedPanels.firstOrNull { it.id == panelId } ?: updated
        return if (moved.isRestrictivePeriod && SchedulerDomain.isUserPlaced(moved)) {
            withStrippedRecordsInUnit(state, committed) { stripRecordsUnderPeriod(it, moved) }
        } else {
            committed
        }
    }

    /** Which occurrence of [pattern] is the first that shows on [state]'s calendar, of those soon enough to be looked at; where none does, the first it has. */
    private fun firstShown(state: SchedulerState, pattern: TaskPanel): Long {
        val skipped = pattern.repeat?.skipped.orEmpty()
        // (the panel that carries the pattern is its first, whole)
        if (0L !in skipped && state.panels.any { it.id == pattern.id }) return 0L
        val timeZone = TimeZone.currentSystemDefault()
        val own = generateSequence(0L) { it + 1 }.filter { it !in skipped }.take(OCCURRENCES_LOOKED_AT)
        return own.firstOrNull { k -> PanelRepeats.occurrence(pattern, k, timeZone)?.let { PanelRepeats.piecesOf(state, it, timeZone) }?.isNotEmpty() == true } ?: own.first()
    }

    private const val OCCURRENCES_LOOKED_AT: Int = 60

    /**
     * [existing] where and as a hand left it — on [span], [taskId]'s, sharing the width or not — as the panel [id] of the
     * user's: what a block's edit makes of the panel, or of each of the panels, it is drawn as ([reduceUpdateTaskPanel],
     * [reduceReplaceTaskPanels]). [others]: the panels it may share the width with.
     */
    private fun heldByHand(
        existing: TaskPanel, id: String, taskId: TaskId?, title: String, span: TaskTimeRange, pins: PanelPins, allowOverlap: Boolean, others: List<TaskPanel>,
    ): TaskPanel =
        existing.copy(
            id = id,
            taskId = taskId,
            title = title,
            startEpochMillis = span.startEpochMillis,
            endEpochMillis = span.endEpochMillis,
            pinned = derivePinned(pins, existing),
            pins = pins,
            // `calendar requirements.md`: a period's existence pin switched off is the generated script's to remove.
            periodUnpinned = existing.isRestrictivePeriod && !pins.existence,
            auto = false,
            // Placed by hand, it holds nowhere "only at the line" any more ([TaskPanel.heldAtLine] is a fill's).
            heldAtLine = emptyList(),
            // PRD §8 Overlap Mode: an armed drag re-seeds this panel's width to 1/n; otherwise its width carries over.
            layoutWeight = if (allowOverlap) SchedulerDomain.seedOverlapWeight(others, span.startEpochMillis, span.endEpochMillis) else existing.layoutWeight,
            // Shift held (Overlap Mode): it shares the width with the task panels it is put on, hiding none — and goes on so while
            // another thing than its place is said of it.
            tmShare = !existing.isRestrictivePeriod && (allowOverlap || existing.tmShare && existing.startEpochMillis == span.startEpochMillis && existing.endEpochMillis == span.endEpochMillis),
            // Edited by hand, a period the hole rule laid is the user's from here on.
            tmFill = false,
        )

    /** PRD §8 (uniform blocks): convert a task-record period into a user panel; drop it from the record. */
    private fun reducePinRecord(
        state: SchedulerState,
        intent: SchedulerIntent.PinRecordAsPanel,
        /** The state the gesture started from, where [state] already holds a step of it ([reduceDragBlock]). */
        origin: SchedulerState? = null,
    ): SchedulerState {
        val sourceTask = state.tasks[intent.recordTaskId] ?: return state
        val sourceRange = TaskTimeRange(intent.recordStartEpochMillis, intent.recordEndEpochMillis)
        // The record period leaves in the SAME unit the panel arrives in, so one Ctrl+Z puts the block back where it
        // was. (It used to leave outside the history: undoing the drag removed the panel, and the block was gone.) Before
        // the block is laid: it is that work, not something over it.
        val end = SchedulerDomain.placedEnd(intent.startEpochMillis, intent.endEpochMillis)
        val (panelId, allocated) =
            state.copy(tasks = state.tasks + (intent.recordTaskId to sourceTask.copy(record = sourceTask.record - sourceRange))).allocatePanelId()
        val weight =
            if (intent.allowOverlap) {
                SchedulerDomain.seedOverlapWeight(allocated.panels, intent.startEpochMillis, end)
            } else {
                1.0
            }
        val panel =
            TaskPanel(
                id = panelId,
                taskId = intent.taskId,
                title = intent.title,
                startEpochMillis = intent.startEpochMillis,
                endEpochMillis = end,
                pinned = derivePinned(intent.pins),
                pins = intent.pins,
                auto = false,
                layoutWeight = weight,
                tmShare = intent.allowOverlap,
            )
        // A block placed: above every block there is ([TimelineLevels.placed]).
        val placed = TimelineLevels.placed(allocated.panels + panel, allocated.hiddenPanels, panelId, editDate(allocated))
        return commitPanels(allocated, placed, label = "Pin record", historyBefore = origin?.panels, levelsBefore = origin ?: state)
    }

    /**
     * The blocks [ids] name and the intervals of [others], removed in one unit. `docs/scheduler/calendar requirements.md`: *"If
     * the user wants to remove B at [20, 70], under the hood it actually doesn't remove B but places a period x outlined in blue
     * with 'x -> no B'"* — so a block that is an edit of the user's own stays the edit it is, under x, which is newer
     * ([TimelineLevels.settle] hides it), and applies again if x goes (`docs/scheduler/scheduler requirements.md`: *"when that
     * contradiction disappears, it applies again"*); so does the work done ([WorkUnderBlocks.settled]). What is no edit of
     * theirs — laid by the plan or a rule, or unpinned — goes, and so does what leaves no x. Of a block that repeats, what is
     * removed is the occurrence, the first as any other (user rule 2026-10-10: *"Deleting an occurrence should create an
     * 'exception' … for that specific instance, leaving the rest of the pattern intact"*): x alone says it.
     */
    private fun reduceRemoveBlocks(state: SchedulerState, ids: Set<String>, others: List<SchedulerIntent.LineInterval>, label: String): SchedulerState {
        val tz = TimeZone.currentSystemDefault()
        val under =
            ids.filterTo(HashSet()) { id ->
                PanelRepeats.panelOf(state, id, tz)?.let { p ->
                    (PanelRepeats.isOccurrence(p) || TimelineLevels.isPattern(p) || TimelineLevels.participates(p) && SchedulerDomain.isUsersEdit(p) && !p.tmFill) && removalOf(state, p) != null
                } == true
            }
        val there =
            others.filter { at ->
                at.endEpochMillis > at.startEpochMillis &&
                    (at.taskId == null || state.tasks[at.taskId]?.record.orEmpty().any { it.startEpochMillis < at.endEpochMillis && at.startEpochMillis < it.endEpochMillis })
            }
        val left = withoutPanels(state, ids - under + there.mapNotNull { it.origin.ifBlank { null } })
        if (under.isEmpty() && there.isEmpty() && left === state) return state
        val (minted, periods) = removalPeriods(state, ids, there)
        return commitPanels(
            minted.copy(hiddenPanels = left.hiddenPanels), onTop(left.panels + periods, periods, left), label = label, historyBefore = state.panels, levelsBefore = state,
        )
    }

    /** [newest], the blocks an edit placed, each put above every block there is (the tm_levels: the newest edit wins). */
    private fun onTop(panels: List<TaskPanel>, newest: List<TaskPanel>, state: SchedulerState): List<TaskPanel> {
        val at = editDate(state)
        return newest.fold(panels) { acc, x -> TimelineLevels.placed(acc, state.hiddenPanels, x.id, at) }
    }

    /**
     * `docs/scheduler/calendar requirements.md`: *"If the user wants to remove B at [20, 70], under the hood it actually
     * doesn't remove B but places a period x outlined in blue with 'x -> no B'. The generated script can't remove x."*
     * For each task block [ids] name (a panel, or an occurrence of a repeating one, which x then names) and each task's interval of [others], a
     * period of [PeriodKinds.noTaskKind] over its span, placed by the user (blue, [SchedulerDomain.isUserPlaced]): the fill
     * lays B nowhere in it, and any other task where it may. Whoever placed the block — the plan or the user — it is the same
     * edit. For each PERIOD B (2026-12-06: the file names no kind of block), a period of [PeriodKinds.noPeriodKind]: the
     * rules that lay B's kind give way to it. Readings: removing a removal's own period x takes the removal back and
     * leaves no "no x"; a reminder tag leaves none.
     */
    private fun removalPeriods(state: SchedulerState, ids: Set<String>, others: List<SchedulerIntent.LineInterval>): Pair<SchedulerState, List<TaskPanel>> {
        val tz = TimeZone.currentSystemDefault()
        var s = state
        val out = ArrayList<TaskPanel>()
        for (id in ids) {
            val removed = PanelRepeats.panelOf(state, id, tz) ?: continue
            if (removed.endEpochMillis <= removed.startEpochMillis) continue
            val (kind, title) = removalOf(state, removed) ?: continue
            val (minted, xs) = removalPanels(s, kind, title, listOf(TaskTimeRange(removed.startEpochMillis, removed.endEpochMillis)))
            s = minted
            val occurrence = PanelRepeats.occurrenceIdOf(state, id).orEmpty()
            out += xs.map { it.copy(patternOrigin = occurrence) }
        }
        for (at in others) {
            val removed = TaskPanel(id = "", taskId = at.taskId, title = "", startEpochMillis = at.startEpochMillis, endEpochMillis = at.endEpochMillis, periodKind = at.kind)
            val (kind, title) = removalOf(state, removed) ?: continue
            val (minted, xs) = removalPanels(s, kind, title, listOf(TaskTimeRange(at.startEpochMillis, at.endEpochMillis)))
            s = minted
            out += xs.map { it.copy(patternOrigin = at.origin) }
        }
        return s to out
    }

    /**
     * The kind and title of the period "x -> no B" a removal of [removed] leaves ([removalPeriods], [reduceDragBlock]):
     * B a task block, "no B" refuses that task; B a period, that period's kind. Null where a removal leaves none: a
     * reminder tag, and a removal's own period x (removing it takes the removal back, with no "no x").
     */
    private fun removalOf(state: SchedulerState, removed: TaskPanel): Pair<String, String>? {
        if (removed.chore) return null
        val periodKind = removed.restrictiveKind.takeIf { removed.isRestrictivePeriod }
        return when {
            periodKind != null ->
                if (PeriodKinds.isRemovalKind(periodKind) || periodKind.startsWith(PeriodKinds.BREAK_REFUSED_PREFIX)) null
                else PeriodKinds.noPeriodKind(periodKind) to "no " + removed.title.ifBlank { PeriodKinds.periodTitle(periodKind) }
            removed.taskId != null ->
                PeriodKinds.noTaskKind(removed.taskId) to "no " + (state.tasks[removed.taskId]?.title ?: removed.title)
            else -> null
        }
    }

    /** One period "x -> no B" of [kind] over each of [spans], the user's (blue), with the ids they took. */
    private fun removalPanels(state: SchedulerState, kind: String, title: String, spans: List<TaskTimeRange>): Pair<SchedulerState, List<TaskPanel>> {
        var s = state
        val out = ArrayList<TaskPanel>(spans.size)
        for (span in spans) {
            if (span.endEpochMillis <= span.startEpochMillis) continue
            val (panelId, allocated) = s.allocatePanelId()
            s = allocated
            out +=
                TaskPanel(
                    id = panelId,
                    taskId = null,
                    title = title,
                    startEpochMillis = span.startEpochMillis,
                    endEpochMillis = span.endEpochMillis,
                    periodKind = kind,
                    // The user's edit: the calendar's pin box reads checked, as on a period the user drew.
                    pins = PanelPins(existence = true),
                )
        }
        return s to out
    }

    /**
     * `docs/scheduler/calendar requirements.md`, a block dragged with the mouse ([SchedulerIntent.DragBlock]), in ONE
     * unit: the periods "x -> no A" over where the block stood before the drag and is no more, then the move, which is the
     * newest. Anywhere else the hand carried it, what is there without the drag is there still.
     */
    private fun reduceDragBlock(state: SchedulerState, intent: SchedulerIntent.DragBlock): SchedulerState {
        // What the hand holds is an interval: an occurrence of what repeats, the first as any other, first leaves its pattern where
        // it stands (`docs/scheduler_input_requirements.md`: the *"exception"*), and is dragged as the block it is then.
        val held = intent.move
        val (source, own) =
            takenOutOfPatterns(
                state,
                when (held) {
                    is SchedulerIntent.UpdateTaskPanel -> listOf(held.id)
                    is SchedulerIntent.ReplaceTaskPanels -> held.removeIds
                    else -> emptyList()
                },
            )
        val move =
            when (held) {
                is SchedulerIntent.UpdateTaskPanel -> held.copy(id = own.getValue(held.id))
                is SchedulerIntent.ReplaceTaskPanels -> held.copy(removeIds = held.removeIds.map(own::getValue))
                else -> held
            }
        fun panelOf(id: String): TaskPanel? = source.panels.firstOrNull { it.id == id }
        fun span(start: Long, end: Long) = TaskTimeRange(start, SchedulerDomain.placedEnd(start, end))
        val (removal, released) =
            when (move) {
                is SchedulerIntent.UpdateTaskPanel ->
                    panelOf(move.id)?.let { removalOf(state, it) } to span(move.startEpochMillis, move.endEpochMillis)
                is SchedulerIntent.ReplaceTaskPanels ->
                    move.removeIds.firstNotNullOfOrNull { panelOf(it) }?.let { removalOf(state, it) } to span(move.startEpochMillis, move.endEpochMillis)
                is SchedulerIntent.PinRecordAsPanel ->
                    (PeriodKinds.noTaskKind(move.recordTaskId) to "no " + (state.tasks[move.recordTaskId]?.title ?: move.title)) to
                        span(move.startEpochMillis, move.endEpochMillis)
                is SchedulerIntent.PlaceDerivedPeriod -> {
                    val kind = PeriodKinds.normalize(move.kind)
                    (PeriodKinds.noPeriodKind(kind) to "no " + PeriodKinds.periodTitle(kind)) to TaskTimeRange(move.startEpochMillis, move.endEpochMillis)
                }
                // A screen break the rules placed, dragged: the user's period of its kind where it is released.
                is SchedulerIntent.AddRestrictivePeriod -> {
                    val kind = PeriodKinds.normalize(move.kind)
                    (PeriodKinds.noPeriodKind(kind) to "no " + PeriodKinds.periodTitle(kind)) to span(move.startEpochMillis, move.endEpochMillis)
                }
                else -> null to null
            }
        val leaving =
            if (removal == null || released == null) emptyList()
            else SchedulerDomain.subtractRegions(listOf(intent.from), listOf(released))
                .filter { it.endEpochMillis > it.startEpochMillis }
        if ((removal == null || leaving.isEmpty()) && source === state) return reduce(state, move)
        if (move is SchedulerIntent.PlaceDerivedPeriod && removal != null) {
            // (that drag is already two units — the rule's occurrence skipped, the period laid; the removals are a third)
            val moved = reduce(state, move)
            if (moved === state) return state
            val (minted, xs) = removalPanels(moved, removal.first, removal.second, leaving)
            return commitPanels(minted, onTop(minted.panels + xs, xs, minted), label = "Move period")
        }
        val (minted, xs) = if (removal == null) source to emptyList() else removalPanels(source, removal.first, removal.second, leaving)
        val laid = minted.copy(panels = onTop(minted.panels + xs, xs, minted))
        val after =
            when (move) {
                is SchedulerIntent.UpdateTaskPanel -> reduceUpdateTaskPanel(laid, move, gestureOrigin = state)
                is SchedulerIntent.ReplaceTaskPanels -> reduceReplaceTaskPanels(laid, move, origin = state)
                is SchedulerIntent.PinRecordAsPanel -> reducePinRecord(laid, move, origin = state)
                is SchedulerIntent.AddRestrictivePeriod -> reduceAddRestrictivePeriod(laid, move, label = "Move break", origin = state)
                else -> laid
            }
        // A move that does nothing (the block is gone) leaves nothing either.
        return if (after === laid) state else after
    }

    /**
     * [state] without the panels [ids] name. An occurrence of a repeating panel goes alone, the first, whose panel carries the
     * pattern, as any other: the pattern gets an exception for it ([org.example.project.scheduler.model.PanelRepeat.skipped])
     * and keeps the rest (user rule 2026-10-10, [reduceRemoveBlocks]). The very same where [ids] name nothing.
     */
    private fun withoutPanels(state: SchedulerState, ids: Set<String>): SchedulerState {
        val skips = HashMap<String, MutableSet<Long>>()
        for (id in ids) {
            val occurrence = PanelRepeats.occurrenceIdOf(state, id) ?: continue
            skips.getOrPut(PanelRepeats.baseIdOf(occurrence) ?: continue) { HashSet() } += PanelRepeats.indexOf(occurrence) ?: continue
        }
        if (skips.isEmpty() && state.panels.none { it.id in ids && !PanelRepeats.isOccurrence(it) }) return state
        fun less(p: TaskPanel) = p.copy(repeat = p.repeat?.let { it.copy(skipped = it.skipped + skips.getValue(p.id)) })
        return state.copy(
            panels = state.panels.mapNotNull { p -> if (p.id in skips) less(p) else p.takeIf { it.id !in ids || PanelRepeats.isOccurrence(it) } },
            hiddenPanels = if (skips.isEmpty()) state.hiddenPanels else state.hiddenPanels.map { if (it.record || it.id !in skips) it else HiddenPanel(less(it.panel)) },
        )
    }

    /** PRD §8 Overlap Mode: re-divide shared width by setting the [layoutWeight] of the given panels. */
    private fun reduceSetPanelWeights(
        state: SchedulerState,
        intent: SchedulerIntent.SetPanelWeights,
    ): SchedulerState {
        if (intent.weights.isEmpty()) return state
        // (an occurrence of what repeats leaves its pattern where it stands, as for a drag of it)
        val (source, own) =
            takenOutOfPatterns(state, intent.weights.filter { (id, w) -> PanelRepeats.occurrenceIdOf(state, id)?.let { PanelRepeats.baseOf(state, it) }?.let { it.layoutWeight != w } == true }.keys)
        val weights = intent.weights.mapKeys { (id, _) -> own[id] ?: id }
        var changed = false
        var working = source
        val made = ArrayList<TaskPanel>()
        val updated = source.panels.map { panel ->
            val w = weights[panel.id].takeIf { !PanelRepeats.isOccurrence(panel) }
            if (w != null && w != panel.layoutWeight) {
                changed = true
                // `calendar requirements.md`: the width is the block's, so an edit of it — the user's from then on.
                val ofTheScript = SchedulerDomain.isOfTheScript(panel)
                val (panelId, allocated) = if (ofTheScript) working.allocatePanelId() else panel.id to working
                working = allocated
                madeTheUsers(panel).copy(id = panelId, layoutWeight = w).also { if (ofTheScript) made += it }
            } else {
                panel
            }
        }
        return if (changed) commitPanels(working, onTop(updated, made, working), label = "Resize widths", historyBefore = state.panels, levelsBefore = state) else state
    }

    /**
     * [SchedulerIntent.SetPanelPresence]: a percentage is the block's, so every piece the levels cut it into takes it.
     */
    private fun reduceSetPanelPresence(state: SchedulerState, intent: SchedulerIntent.SetPanelPresence): SchedulerState {
        // An occurrence of a repeating block is taken out of its pattern where it stands, in this unit.
        val (source, own) = takenOutOfPatterns(state, intent.presences.keys.filter { PanelRepeats.baseIdOf(it) != null })
        val presences = intent.presences.mapKeys { (id, _) -> own[id] ?: id }
        val byBlock = HashMap<String, Double?>()
        for (panel in source.panels) {
            if (panel.taskId == null || panel.chore || panel.isRestrictivePeriod || panel.id !in presences) continue
            byBlock[panel.tmBlockId] = presences[panel.id]?.takeIf { it.isFinite() }?.coerceIn(MIN_PRESENCE, 1.0)
        }
        fun changes(panel: TaskPanel) = panel.tmBlockId in byBlock && panel.presence != byBlock[panel.tmBlockId]
        if (source.panels.none(::changes)) return state
        var working = source.copy(panels = state.panels)
        val given = ArrayList<String>()
        val updated = source.panels.map { panel ->
            if (!changes(panel)) return@map panel
            val (panelId, allocated) = if (SchedulerDomain.isOfTheScript(panel)) working.allocatePanelId() else panel.id to working
            working = allocated
            if (panel.id in presences) given += panelId
            madeTheUsers(panel).copy(id = panelId, presence = byBlock[panel.tmBlockId])
        }
        val hidden = working.hiddenPanels.map { h ->
            if (h.record || !changes(h.panel)) h else h.copy(panel = h.panel.copy(presence = byBlock[h.panel.tmBlockId]))
        }
        // The percentage is the newest edit there is ([TaskPanel.saidAtMillis]): what the user's rules say of it goes before what
        // stood there.
        val (levelled, shown) = settleLevels(source, working.copy(hiddenPanels = hidden), updated, positioned = given)
        return commitPanels(levelled, shown, label = "Set percentage", historyBefore = state.panels, levelsBefore = state)
    }

    /**
     * [SchedulerIntent.SetPanelsCategory]: the category given to (or taken off) each interval, and each made the user's
     * ([madeTheUsers]) — the edit it is. A regenerated band (a break the machine draws, the sleep window) is no panel
     * of the state's to label.
     */
    private fun reduceSetPanelsCategory(state: SchedulerState, intent: SchedulerIntent.SetPanelsCategory): SchedulerState {
        if (intent.on && state.categories.none { it.id == intent.categoryId }) return state
        if (intent.adopt.isNotEmpty()) {
            // An interval a pattern lays, taken out of it where it stands (as a drag of it does): the panel that now
            // holds it is labelled with the rest. Only the intents that do that are taken; taking a category off an
            // interval that carries none changes nothing, so nothing is adopted for it.
            if (!intent.on) return reduceSetPanelsCategory(state, intent.copy(adopt = emptyList()))
            var adopted = state
            val ids = intent.panelIds.toMutableList()
            for (move in intent.adopt) {
                if (move !is SchedulerIntent.PlaceDerivedPeriod && move !is SchedulerIntent.PinRecordAsPanel && move !is SchedulerIntent.AddRestrictivePeriod) continue
                val before = adopted.panels.mapTo(HashSet()) { it.id }
                adopted = reduce(adopted, move)
                ids += adopted.panels.filter { it.id !in before }.map { it.id }
            }
            return reduceSetPanelsCategory(adopted, SchedulerIntent.SetPanelsCategory(ids, intent.categoryId, on = true))
        }
        // An occurrence of a repeating block, given a category or taken one off: taken out of its pattern where it stands, in this unit.
        val (source, own) =
            takenOutOfPatterns(state, intent.panelIds.filter { id -> PanelRepeats.baseOf(state, id)?.let { (intent.categoryId in it.categoryIds) != intent.on } == true })
        val panelIds = intent.panelIds.distinct().map { own[it] ?: it }
        var working = source
        val panels = source.panels.toMutableList()
        val made = ArrayList<TaskPanel>()
        for (id in panelIds) {
            val index = panels.indexOfFirst { it.id == id }
            if (index < 0) continue
            val panel = panels[index]
            if (panel.screenBreak || panel.sleep || PanelRepeats.isOccurrence(panel)) continue
            if ((intent.categoryId in panel.categoryIds) == intent.on) continue
            val categories = if (intent.on) panel.categoryIds + intent.categoryId else panel.categoryIds - intent.categoryId
            // Out of the generated script's namespaces, as any edit of one of its blocks ([reduceUpdateTaskPanel]).
            val ofTheScript = SchedulerDomain.isOfTheScript(panel)
            val (panelId, allocated) = if (ofTheScript) working.allocatePanelId() else panel.id to working
            working = allocated
            panels[index] = madeTheUsers(panel).copy(id = panelId, categoryIds = categories)
            if (ofTheScript) made += panels[index]
        }
        if (panels == state.panels) return state
        return commitPanels(
            working, onTop(panels, made, working), label = if (intent.on) "Give a category" else "Take a category off", historyBefore = state.panels, levelsBefore = state,
        )
    }

    /**
     * `docs/scheduler/calendar requirements.md`: *"When a user edits an interval of an element, it becomes outlined in
     * blue"* — [panel] as the user's and pinned ([SchedulerDomain.panelOutline]'s `User`): no longer the generated
     * script's, its existence pin on (a period's [TaskPanel.periodUnpinned] off). A reminder tag keeps what it is.
     */
    private fun madeTheUsers(panel: TaskPanel): TaskPanel =
        when {
            panel.chore -> panel
            panel.isRestrictivePeriod -> panel.copy(auto = false, periodUnpinned = false, pins = panel.pins.copy(existence = true), heldAtLine = emptyList())
            else -> panel.copy(auto = false, pins = panel.pins.copy(existence = true), pinned = true, heldAtLine = emptyList())
        }

    /**
     * PRD §8 edit/drag/resize commit on a merged block: several panels of one task drawn as one.
     *
     * Where the plan laid them all, they become one panel of the user's over the committed bounds, used as-is — as with
     * [reduceAddTaskPanel]. Where the user placed some of them, each is an interval of its own (`calendar requirements.md`:
     * *"Any interval of element can be associated with a category"*), with the parts of it newer blocks hide, and is moved as
     * one held alone would be: all by as much, or the ones at a dragged edge resized and those the block no longer reaches
     * taken away. An occurrence of a repeating block leaves its pattern first, as it does dragged alone.
     */
    private fun reduceReplaceTaskPanels(
        state: SchedulerState,
        intent: SchedulerIntent.ReplaceTaskPanels,
        /** The state the gesture started from, where [state] already holds a step of it ([reduceDragBlock]). */
        origin: SchedulerState? = null,
    ): SchedulerState {
        val end = SchedulerDomain.placedEnd(intent.startEpochMillis, intent.endEpochMillis)
        val (source, own) = takenOutOfPatterns(state, intent.removeIds)
        val idSet = intent.removeIds.mapTo(HashSet(), own::getValue)
        val members = source.panels.filter { it.id in idSet }.sortedBy { it.startEpochMillis }
        if (members.any { !SchedulerDomain.isOfTheScript(it) }) {
            return reduceMoveDrawnAsOne(source, members, intent, end, origin ?: state)
        }
        val remaining = state.panels.filterNot { it.id in idSet }
        val (panelId, allocated) = state.copy(panels = remaining).allocatePanelId()
        val weight =
            if (intent.allowOverlap) {
                SchedulerDomain.seedOverlapWeight(remaining, intent.startEpochMillis, end)
            } else {
                1.0
            }
        val panel =
            TaskPanel(
                id = panelId,
                taskId = intent.taskId,
                title = intent.title,
                startEpochMillis = intent.startEpochMillis,
                endEpochMillis = end,
                pinned = derivePinned(intent.pins),
                pins = intent.pins,
                auto = false,
                layoutWeight = weight,
                tmShare = intent.allowOverlap,
                presence = members.firstOrNull()?.presence,
                categoryIds = members.flatMap { it.categoryIds }.distinct(),
            )
        val (resolved, resolvedPanels) = resolveScreenOverrides(allocated, allocated.panels + panel, panelId)
        // (The unit starts from the panels the block replaces, so one Ctrl+Z gives them back.)
        return commitPanels(resolved, resolvedPanels, label = "Edit panel", historyBefore = (origin ?: state).panels, levelsBefore = origin ?: state)
    }

    /** [reduceReplaceTaskPanels] where the user placed some of [members], drawn as one on [intent]'s bounds up to [end]; the unit starts from [origin]. */
    private fun reduceMoveDrawnAsOne(
        state: SchedulerState, members: List<TaskPanel>, intent: SchedulerIntent.ReplaceTaskPanels, end: Long, origin: SchedulerState,
    ): SchedulerState {
        val from = members.minOf { it.startEpochMillis }
        val to = members.maxOf { it.endEpochMillis }
        val shift = intent.startEpochMillis - from
        // Moved, or put where none of it was; else an edge of it was dragged, and what is between the edges stays.
        val by = if (end - to == shift || end <= from || intent.startEpochMillis >= to) shift else 0L
        val there = members.map { it to TaskTimeRange(it.startEpochMillis + by, it.endEpochMillis + by) }
        val kept =
            there.filter { (_, span) ->
                minOf(span.endEpochMillis, end) - maxOf(span.startEpochMillis, intent.startEpochMillis) >= minOf(SchedulerDomain.MIN_MANUAL_ENTRY_MILLIS, span.endEpochMillis - span.startEpochMillis)
            }.ifEmpty { listOf(there.first()) }
        val ids = members.mapTo(HashSet()) { it.id }
        val others = state.panels.filterNot { it.id in ids }
        var working = state
        val held = HashMap<String, TaskPanel>()
        kept.forEachIndexed { i, (panel, span) ->
            val (id, allocated) = if (SchedulerDomain.isOfTheScript(panel)) working.allocatePanelId() else panel.id to working
            working = allocated
            val on =
                TaskTimeRange(
                    if (i == 0) intent.startEpochMillis else span.startEpochMillis,
                    if (i == kept.lastIndex) end else span.endEpochMillis,
                )
            held[panel.id] = heldByHand(panel, id, intent.taskId, intent.title, on, intent.pins, intent.allowOverlap, others)
        }
        val moved = state.panels.mapNotNull { if (it.id in ids) held[it.id] else it }
        val (settled, panels) = settleLevels(state, working, moved, positioned = kept.map { (panel, _) -> held.getValue(panel.id).id })
        return commitPanels(settled, panels, label = "Edit panel", historyBefore = origin.panels, levelsBefore = origin)
    }

    /**
     * PRD §9 calculation event: [advanceSchedule] then refill the non-pinned panels out to the horizon in
     * force ([scheduleHorizonEndMillis] — $t_{goal}$, not a fixed +168h) with
     * [SchedulerDomain.fillSchedule]. Gated by PRD §7: while [SchedulerState.automaticSchedule] is off
     * the refill is skipped (the event waits) — but the advance still runs so completed work is
     * recorded. The refill is NOT recorded as a History Unit (PRD §9): a schedule is derived from the
     * task tree / calendar state, not an independent user action, so it carries no undo entry — undo/redo
     * walk only the user changes and the schedule re-derives from whatever state they land on. A no-op
     * tick returns the same instance.
     */
    private fun reduceRefreshSchedule(
        state: SchedulerState,
        nowMillis: Long,
        horizonCapMillis: Long? = null,
        searchMillis: Long = 0,
        seeds: List<List<RulePlacement>> = emptyList(),
        generation: Long = 0L,
        instant: Boolean = false,
        kind: SchedulerRunEntry.Kind = SchedulerRunEntry.Kind.Replan,
        keepPrevious: Boolean = false,
        bank: Boolean = true,
        /** How far, instead of what the calendar and the run ask for ([planOfHeld]). */
        untilMillis: Long? = null,
        checked: List<RulePlacement>? = null,
        overSink: ((Double?) -> Unit)? = null,
        giveUp: () -> Boolean = { false },
        calculated: Boolean = false,
    ): SchedulerState {
        // Superseded before it even got the CPU (a burst of edits, a stage queued behind a longer one):
        // stop before the advance rather than at the first checkpoint inside the search.
        if (abandoned(generation)) throw PlanAbandoned()
        if (instant) org.example.project.perf.InstantTrace.mark("reduce start")
        val advanced = if (bank) commitRecordChanges(state, advanceSchedule(state, nowMillis)) else state
        if (instant) org.example.project.perf.InstantTrace.mark("banked")
        if (!advanced.automaticSchedule) return advanced
        val horizon = untilMillis ?: cappedHorizon(nowMillis, horizonCapMillis)
        val mode = tpMode()
        var rules = SchedulerRunRules.EMPTY
        var cycle: ScheduleCycle? = null
        var idle: List<TaskTimeRange> = emptyList()
        var search: SearchReport? = null
        var score: Double? = null
        val frozen = frozenScreenBreaks()
        val filled =
            SchedulerDomain.fillSchedule(
                advanced,
                nowMillis,
                frozenBreaks = frozen,
                tpMode = mode,
                horizonMillis = horizon,
                rulesSink = { rules = it },
                cycleSink = { cycle = it },
                idleSink = { idle = it },
                searchBudget = SearchBudget.paced(searchMillis, advanced.planQ()) { abandoned(generation) || giveUp() },
                repeatBeyondMillis = repeatBeyondMillis(nowMillis),
                extraSeeds = seeds,
                instant = instant,
                // The plan in force, laid as it is where it is still legal ([SchedulerIntent.RefreshSchedule.keepPrevious]).
                adoptedPlacements = if (keepPrevious) SchedulerDomain.planInForce(advanced, nowMillis) else null,
                searchSink = { report, cost ->
                    search = report
                    score = cost
                },
                checked = checked,
                overSink = overSink,
                alternatives = generation >= 0L, // (a run on a held input, below)
                calculated = calculated,
            )
        if (instant) org.example.project.perf.InstantTrace.mark("fill done")
        // A run asked for whole is its series and its last script at once; one asked for up to a cap goes on.
        val result = withPlan(
            advanced, filled, cycle, idle, nowMillis, mode, horizon,
            by = if (instant) GeneratedScript.By.Instantaneous else GeneratedScript.By.Big,
            runGoesOn = horizonCapMillis != null,
        )
        if (instant) org.example.project.perf.InstantTrace.mark("withPlan done")
        // A run on a HELD input (a negative generation, `SchedulerEngine.planHeld`) is nobody's set of rules yet.
        if (generation >= 0L) recordRun(kind, nowMillis, mode, horizon, result, rules, search, score)
        return result
    }

    /**
     * The best schedule of [held] up to [untilMillis] where it is a calculation and no run of a scheduler
     * ([org.example.project.scheduler.domain.EqualTasks]); null where it is not one.
     */
    fun calculatedPlanOf(held: SchedulerState, nowMillis: Long, untilMillis: Long): SchedulerState? {
        if (!SchedulerDomain.mayBeCalculated(held)) return null
        return try {
            org.example.project.perf.Perf.measure("scheduler.calculated") {
                reduceRefreshSchedule(held, nowMillis, generation = CALCULATED, untilMillis = untilMillis, calculated = true)
            }
        } catch (e: SchedulerDomain.NotCalculated) {
            null
        }
    }

    /**
     * `docs/scheduler/scheduler requirements.md` § *Anticipating changes*: the plan of [held], the state the hand would leave at a
     * position of what it holds, up to [untilMillis] — one of those the script of the held block is made of
     * ([org.example.project.scheduler.domain.HeldScriptMaker]). [checked] is what that script says the plan is there: it competes
     * with the search, which answers what it costs over the plan found. Where the rules repeat, nothing is searched past
     * [repeatsFromMillis]: the repetition is carried on from there. Null once [generation] is not the held input any more, or
     * once [giveUp] says that it takes too long.
     */
    fun planOfHeld(
        held: SchedulerState,
        nowMillis: Long,
        untilMillis: Long,
        seeds: List<List<RulePlacement>>,
        checked: List<RulePlacement>?,
        generation: Long,
        repeatsFromMillis: Long? = null,
        giveUp: () -> Boolean = { false },
    ): org.example.project.scheduler.domain.HeldScriptMaker.Planned? {
        var over: Double? = null
        // (the run of the press goes on far past what is shown: only what this plan can lay competes with it)
        fun upTo(millis: Long, rules: List<RulePlacement>) = rules.filter { it.startMillis < millis }
        fun plannedUntil(millis: Long) =
            reduceRefreshSchedule(
                held, nowMillis, seeds = seeds.map { upTo(millis, it) }, generation = generation, untilMillis = millis,
                checked = checked?.let { upTo(millis, it) }, overSink = { over = it }, giveUp = giveUp,
            )
        val planned =
            try {
                repeatsFromMillis?.takeIf { it < untilMillis }?.let { plannedUntil(it) }?.takeIf { it.scheduleCycle != null }
                    ?.let { reduceExtendSchedule(it, nowMillis, generation = generation, unrollOnly = true, untilMillis = untilMillis) }
                    ?.takeIf { SchedulerDomain.planFrontMillis(it, nowMillis) >= untilMillis - 1_000L }
                    ?: plannedUntil(untilMillis)
            } catch (e: PlanAbandoned) {
                return null
            }
        return org.example.project.scheduler.domain.HeldScriptMaker.Planned(planned, over)
    }

    /**
     * The instantaneous scheduler on the whole of what the script in force places ([SchedulerIntent.RepairSchedule]):
     * what may still stand is laid as it is, the rest is given again. The rules are the same, so the script goes on:
     * it keeps the run it asks for, and where its plan was made.
     */
    private fun reduceRepairSchedule(state: SchedulerState, intent: SchedulerIntent.RepairSchedule): SchedulerState {
        val now = intent.nowMillis
        val script = state.script
        if (abandoned(intent.generation)) throw PlanAbandoned()
        if (!state.automaticSchedule || script.isInitial || script.untilMillis <= now) return state
        val mode = tpMode()
        var rules = SchedulerRunRules.EMPTY
        val repaired = heldToTheRules(state, now) { rules = it }
        val signature = if (intent.newRules) SchedulerDomain.schedulingSignature(state) else script.signature
        if (repaired === state && signature == script.signature) return state
        val result = repaired.copy(
            script = repaired.script.copy(by = GeneratedScript.By.Instantaneous, chipMillis = now, mode = mode, signature = signature),
        )
        recordRun(SchedulerRunEntry.Kind.Replan, now, mode, script.untilMillis, result, rules)
        return result
    }

    /**
     * What the script in force on [state] places, with [placed] done on it, laid again whole by the instantaneous
     * scheduler: what may stand as it is does, what the user left empty stays so, and the rest is given again.
     */
    private fun heldToTheRules(
        state: SchedulerState,
        now: Long,
        placed: ScriptEdit.Placed = ScriptEdit.Placed(),
        rulesSink: ((SchedulerRunRules) -> Unit)? = null,
    ): SchedulerState {
        val (runs, empty) = ScriptEdit.onPlan(SchedulerDomain.planInForce(state, now), state.script.leftEmpty, placed)
        // (what an instruction of the user's puts past where the plan ends takes it there)
        val until = maxOf(state.script.untilMillis, now, placed.put.values.maxOfOrNull { it.last().endEpochMillis } ?: now)
        val edited =
            if (empty == state.script.leftEmpty && until == state.script.untilMillis) state
            else state.copy(script = state.script.copy(leftEmpty = empty, untilMillis = until))
        var idle: List<TaskTimeRange> = emptyList()
        val filled =
            SchedulerDomain.fillSchedule(
                edited,
                now,
                frozenBreaks = frozenScreenBreaks(),
                tpMode = tpMode(),
                horizonMillis = until,
                rulesSink = rulesSink,
                idleSink = { idle = it },
                instant = true,
                adoptedPlacements = runs,
                sameRules = true,
                asWritten = !placed.isEmpty,
            )
        // (the rules repeat as they did: the cycle is theirs, not the breaks')
        return if (edited === state && filled == state.panels && idle == state.plannedIdle) state else edited.copy(panels = filled, plannedIdle = idle)
    }

    /**
     * The user edits the generated script ([SchedulerIntent.EditScript]): what they changed is done on what it places, held
     * to the rules, and the script is theirs from here on. A run of the generator in flight started from the script
     * before it: the engine stops it, and one the script still asks for goes on from the edited one ([reducePublishPlanStep]).
     */
    private fun reduceEditScript(state: SchedulerState, intent: SchedulerIntent.EditScript): SchedulerState {
        val now = clock.nowMillis()
        val script = state.script
        fun refused(why: String) = EditRefusal.refused(state, null, "Script not saved", why)
        if (!state.automaticSchedule) return refused("the automatic schedule is off: no script is in force")
        if (script.isInitial) return refused("no rules generator has run yet: the script is only the instruction to run it, as soon as possible")
        val edited =
            try {
                ScriptEdit.of(intent.before, intent.after, state, intent.shownAtMillis, now)
            } catch (e: ScriptRefused) {
                return refused(e.message.orEmpty())
            } ?: return state
        val laid = if (edited.placed.isEmpty) state else heldToTheRules(state, now, edited.placed)
        ScriptEdit.unmet(edited.placed, laid.script.leftEmpty, laid.panels, state, now)?.let { return refused(it) }
        val mine = laid.script.copy(by = GeneratedScript.By.User, chipMillis = now, mode = tpMode(), waiting = edited.waiting, users = edited.users)
        return laid.copy(script = mine.copy(runGoesOn = mine.runGoesOn && mine.nextRunAtMillis(now, mine.mode)?.let { it <= now } == true))
    }

    /** The user's own instructions whose trigger is met ([SchedulerIntent.RunScript]), done in their order. */
    private fun reduceRunScript(state: SchedulerState, intent: SchedulerIntent.RunScript): SchedulerState {
        val now = intent.nowMillis
        val script = state.script
        if (abandoned(intent.generation)) throw PlanAbandoned()
        if (!state.automaticSchedule || script.isInitial) return state
        val due = script.usersDue(now, intent.actionIn, intent.modeChanged)
        if (due.isEmpty()) return state
        // Where the chip was when each trigger was met: a program that slept, or was closed, does it late and not elsewhere.
        val placed =
            ScriptEdit.done(due, script.originMillis, SchedulerDomain.planInForce(state, now), state, now) {
                script.metAtMillis(it) ?: if (intent.actionIn != null) intent.actedAtMillis else now
            }
        val laid = if (placed.isEmpty && intent.actionIn == null) state else heldToTheRules(state, now, placed)
        // Done once — but what answers a user action, at each — and the generator run where it asks for it.
        val asks = intent.actionIn == null && due.any(script::asksForRun)
        val left = if (intent.actionIn != null) script.users else script.users.filterNot { it in due }
        return laid.copy(
            script = laid.script.copy(
                users = left,
                waiting = if (asks) listOf(ScriptOfPlan.askingAt(now, script.originMillis)) + laid.script.waiting else laid.script.waiting,
            ),
        )
    }

    /**
     * The last script of a run's series ([SchedulerIntent.EndPlanRun]): what the run placed is on the line, step by
     * step; what it still had to say is when the generator is to run again ([SchedulerDomain.nextRunAfterMillis]).
     */
    private fun reduceEndPlanRun(state: SchedulerState, intent: SchedulerIntent.EndPlanRun): SchedulerState {
        if (abandoned(intent.generation) || !state.automaticSchedule) return state
        val now = intent.nowMillis
        val until = maxOf(intent.reachedMillis, now)
        val script = state.script
        if (intent.published?.let(script::editedSince) == true) return state
        return state.copy(
            script = ScriptOfPlan.published(
                state, GeneratedScript.By.Big, now, tpMode(),
                signature = script.signature ?: SchedulerDomain.schedulingSignature(state),
                plannedFromMillis = if (script.isInitial) now else script.plannedFromMillis,
                untilMillis = until,
                nextRunAtMillis = now + SchedulerDomain.nextRunAfterMillis(until - now, state.planQ()),
                runGoesOn = false,
            ),
        )
    }

    /**
     * `docs/invariants/scheduler.md` § *Progressive Calculation*: a re-plan made INSIDE a reducer, to answer a press,
     * is the first stage of a progressive fill like any other — [SchedulerDomain.PROGRESSIVE_FIRST_STAGE_MILLIS]
     * ahead, with a short search — and the engine's horizon watcher extends it from there in doubling stages. Filling
     * to $t_{goal}$ in one go here held the UI thread for the whole fill and published nothing definitive until it
     * was done.
     */
    private fun reduceInlineReplan(state: SchedulerState, nowMillis: Long): SchedulerState =
        reduceRefreshSchedule(
            state,
            nowMillis,
            horizonCapMillis = nowMillis + SchedulerDomain.PROGRESSIVE_FIRST_STAGE_MILLIS,
            searchMillis = SchedulerDomain.INLINE_REPLAN_SEARCH_MILLIS,
        )

    /**
     * `docs/invariants/scheduler.md` § *One device plans*: a re-plan whose runs come from the account's elected
     * device ([SchedulerIntent.AdoptScheduleRules]). The same advance and the same fill as [reduceRefreshSchedule],
     * with the search replaced by the placements it was handed — so this device's own environment, elapsed head
     * and frozen past are laid exactly as its own re-plan would lay them.
     */
    private fun reduceAdoptScheduleRules(state: SchedulerState, intent: SchedulerIntent.AdoptScheduleRules): SchedulerState {
        val nowMillis = intent.nowMillis
        if (abandoned(intent.generation)) throw PlanAbandoned()
        val advanced = commitRecordChanges(state, advanceSchedule(state, nowMillis))
        if (!advanced.automaticSchedule) return advanced
        val horizon = maxOf(intent.horizonMillis, nowMillis)
        val mode = tpMode()
        var rules = SchedulerRunRules.EMPTY
        var cycle: ScheduleCycle? = null
        var idle: List<TaskTimeRange> = emptyList()
        val filled =
            SchedulerDomain.fillSchedule(
                advanced,
                nowMillis,
                frozenBreaks = frozenScreenBreaks(),
                tpMode = mode,
                horizonMillis = horizon,
                // A plan this device already holds for these rules is definitive as far as it is materialized: the
                // rules taken in are laid past it, never over it.
                keepExistingUntilMillis =
                    if (intent.keepHead) SchedulerDomain.planFrontMillis(advanced, nowMillis) else null,
                rulesSink = { rules = it },
                cycleSink = { cycle = it },
                idleSink = { idle = it },
                adoptedPlacements = intent.placements,
                adoptedCycle = intent.cycle,
            )
        val result = withPlan(advanced, filled, cycle, idle, nowMillis, mode, horizon, by = GeneratedScript.By.Peer, runGoesOn = false)
        // A re-lay on a HELD state (a negative generation) is nobody's set of rules yet, as a held run is.
        if (intent.generation >= 0L) recordRun(SchedulerRunEntry.Kind.Adopted, nowMillis, mode, horizon, result, rules)
        return result
    }

    /**
     * A RE-PLAN's result laid on [state]: the fill's panels, cycle and idle stretches, and the generated script that
     * placed them ([SchedulerState.script]) — published and applied at once. Where the run [runGoesOn], its script asks
     * for the generator at once: the run itself answers it, and a program that stops here resumes it when it starts
     * again. The same instance when nothing moved and the script in force asks for the generator as this one would (at
     * once, or later), so a re-plan that changes nothing publishes and saves nothing.
     */
    private fun withPlan(
        state: SchedulerState,
        filled: List<TaskPanel>,
        cycle: ScheduleCycle?,
        idle: List<TaskTimeRange>,
        nowMillis: Long,
        mode: Int,
        untilMillis: Long,
        by: GeneratedScript.By,
        runGoesOn: Boolean,
        /** Where the plan it goes on with was made: an extension's. */
        plannedFromMillis: Long = nowMillis,
        signature: Int = SchedulerDomain.schedulingSignature(state),
    ): SchedulerState {
        val script = state.script
        val next = script.nextRunAtMillis(nowMillis, mode)
        val asksAsMuch = next != null && (if (runGoesOn) next <= nowMillis else next > nowMillis && !script.runGoesOn)
        if (asksAsMuch && filled == state.panels && cycle == state.scheduleCycle && idle == state.plannedIdle && script.signature == signature) return state
        val laid = state.copy(panels = filled, scheduleCycle = cycle, plannedIdle = idle)
        // (a peer's rules are taken in where this device is not the one that plans: it asks for a run of its own at `q = 0`)
        val q = if (by == GeneratedScript.By.Peer) 0.0 else state.planQ()
        return laid.copy(
            script = ScriptOfPlan.published(
                laid, by, nowMillis, mode, signature, plannedFromMillis, untilMillis,
                nextRunAtMillis = if (runGoesOn) nowMillis else nowMillis + SchedulerDomain.nextRunAfterMillis(untilMillis - nowMillis, q),
                runGoesOn = runGoesOn,
            ),
        )
    }


    /**
     * PRD §6/§9: hand one run of the scheduler to [recordSchedulerRun] — the History window's
     * [HistorySource.SchedulerEngine] rows. Stamped on the same clock the History Units use, so an engine
     * row and a unit committed beside it sort together in the one merged timeline.
     *
     * Recorded even when the fill changed nothing: the question the row answers is "what rule state did the
     * scheduler read, and what set of rules did it return?", and a run that reproduced the same plan answered
     * it too.
     *
     * [nowMillis] and [mode] are carried because the returned rules are *parameterized by* them
     * (`docs/scheduler/scheduler requirements.md`): the same instruction list read at another position of the line, or
     * at another mode, is a different schedule, so a row that did not name them would name no schedule.
     */
    private fun recordRun(
        kind: SchedulerRunEntry.Kind,
        nowMillis: Long,
        mode: Int,
        horizonMillis: Long,
        result: SchedulerState,
        rules: SchedulerRunRules,
        search: SearchReport? = null,
        score: Double? = null,
    ) {
        if (search != null) planSearchSink(search, score)
        recordSchedulerRun(
            SchedulerRunEntry(
                timeMillis = clock.nowMillis(),
                kind = kind,
                horizonMillis = horizonMillis,
                panelCount = result.panels.size,
                ruleState = rules.ruleState,
                rules = rules.rules,
                nowMillis = nowMillis,
                tpMode = mode,
                search = search,
                score = score,
            ),
        )
    }

    /**
     * PRD §7 **"Switch task"** ([SchedulerIntent.ForceTaskSwitch]) — read the task the rules name as the alternative at the line, **set it at `[now line, now line + d]`**
     * ([SchedulerDomain.ALTERNATIVE_SCHEDULE_MILLIS], a pre-placed block, [placeSwitchEntry]) and run the scheduler
     * again with that schedule. (Until 2026-09-29 it laid an epsilon entry and forced the task as the first run, leaving
     * its length to the search; the requirements fix it to `d`.) The refusal marker below is only what stands where
     * the rules name no alternative.
     *
     * The refusal is [org.example.project.scheduler.model.ForcedTaskSwitch] — a fact about the past, read by
     * the fill as the walk's `last` — not an edit to any rule, which is why it re-plans from inside this
     * reducer instead of riding [SchedulerDomain.schedulingSignature]: were it in the signature, the tick that
     * later drops the spent marker would fire a second re-plan with the refusal gone and could hand the very
     * task back. A now-line on no task at all (a screen break, a grey period, an empty stretch) is nothing to
     * switch away from, so the press is a no-op. The marker is stored even while §7 auto-scheduling is off:
     * the plan is not being computed at all then, and the refusal is honoured by the fill that resumes it.
     */
    private fun reduceForceTaskSwitch(
        state: SchedulerState,
        nowMillis: Long,
        rules: SchedulerIntent.RulesAlternative? = null,
    ): SchedulerState {
        val taskId = SchedulerDomain.taskAtNowLine(state, nowMillis) ?: return state
        val refused = state.copy(forcedSwitch = ForcedTaskSwitch(taskId, nowMillis))
        // Who the plan hands the now-line to now — the task the switch entry below states the user has
        // started. The rules the last fill returned already name them ([TaskPanel.alternativeTaskId], whose
        // README use IS this press), which costs no fill at all. Where they do not — the panels of a payload
        // just loaded carry no derived rules yet — the same answer is arrived at the slow way, by re-planning
        // with the refusal standing and reading what the fill put at the line.
        val named = if (rules != null) rules.taskId else SchedulerDomain.alternativeTaskAt(state.panels, nowMillis)
        val replanned = if (named == null) reduceInlineReplan(refused, nowMillis) else null
        val replacement =
            (named ?: replanned?.let { SchedulerDomain.taskAtNowLine(it, nowMillis) })
                ?.takeIf { it != taskId && SchedulerDomain.isPlaceableTask(state, it) }
        // Nobody to hand it to (the sole candidate in the period still runs — the walk's own escape): there
        // is no task the user has switched TO, so there is nothing to state and the press is the refusal
        // alone, exactly as before.
        val replacementTask = replacement ?: return replanned ?: reduceInlineReplan(refused, nowMillis)
        // the alternative is SET at
        // `[now line, now line + d]` and the scheduler runs again with that schedule — nothing more is carried: the
        // pre-placed block is the whole of the answer, so no refusal marker and no first-run request stand beside it.
        val laid = placeSwitchEntry(state.copy(forcedSwitch = null), replacementTask, nowMillis, SchedulerDomain.ALTERNATIVE_SCHEDULE_MILLIS)
        return reduceInlineReplan(laid.copy(forcedStart = null), nowMillis)
    }

    /**
     * PRD §7: **the user has selected [taskId] to do now** — the one thing both switch chords do, and the one
     * place it is written. `Ctrl+Shift+Alt+T` names the task from the picker; `Ctrl+Shift+Alt+Z` names it by
     * refusing the one on the line and asking the plan who runs instead. From here on the two are the same
     * press.
     *
     * Two halves, and both are needed:
     *  - the **switch entry** ([placeSwitchEntry]) — an epsilon-long block on the task, authored by the user,
     *    which is what the calendar draws with the blue outline and the check box. It says *this task, from
     *    here* and nothing about how long;
     *  - the **request** ([ForcedTaskStart]) — which is what makes the task the first run after the seed.
     *    Without it the seed is only a pre-placed block, and the best continuation after a block need not be
     *    the same task. With it, the seed and that run are one panel on the score's clock, so criterion 2
     *    (`docs/scheduler_score.md`) charges its shortfall until it reaches the task's minimum — the soft
     *    *Minimum Execution Time* goal, yielding as ever to whatever the timeline restricts.
     *
     * An outstanding refusal **of this same task** is cleared, as ever: the user has now said explicitly what
     * that press said only negatively.
     */
    private fun startTaskNow(
        state: SchedulerState,
        taskId: TaskId,
        nowMillis: Long,
    ): SchedulerState =
        placeSwitchEntry(state, taskId, nowMillis).copy(
            forcedStart = ForcedTaskStart(taskId, nowMillis),
            forcedSwitch = state.forcedSwitch?.takeIf { it.taskId != taskId },
        )

    /**
     * PRD §7 **the switch entry**: the block both switch chords lay at the now-line —
     * `[now, now + `[SchedulerDomain.SWITCH_ENTRY_MILLIS]`)` on [taskId] — before the fill is re-run around
     * it. Epsilon long, deliberately: the press says WHICH task and WHEN, never for how long.
     *
     * It is an ordinary **user-authored panel**, built exactly as the calendar's own "add" builds one
     * ([reduceAddTaskPanel]) and through the same two helpers, because it is the same thing: a period the
     * user put on the timeline by hand. That is the whole of why it draws with the blue outline and the check
     * box in its top-right corner — [SchedulerDomain.isUserPlaced] is the one question those answer, and an
     * `auto = false` panel carrying the existence pin is what it says yes to. Nothing about the picker or the
     * chord reaches the calendar; the panel does.
     *
     * Pinned, so the fill treats it as a fixed obstacle ([SchedulerDomain.isSchedulerFixed]) and plans
     * *around* it rather than over it — the press would otherwise be undone by the very re-plan it asks for.
     * Committed as a Calendar history unit like every other hand-placed block, so a chord struck by accident
     * is one Ctrl+Z away.
     */
    private fun placeSwitchEntry(
        state: SchedulerState,
        taskId: TaskId,
        nowMillis: Long,
        lengthMillis: Long = SchedulerDomain.SWITCH_ENTRY_MILLIS,
    ): SchedulerState {
        val pins = PanelPins(existence = true)
        val (panelId, allocated) = state.allocatePanelId()
        val panel =
            TaskPanel(
                id = panelId,
                taskId = taskId,
                title = state.tasks[taskId]?.title.orEmpty(),
                startEpochMillis = nowMillis,
                endEpochMillis = nowMillis + lengthMillis,
                pinned = derivePinned(pins),
                pins = pins,
                auto = false,
            )
        val (resolved, resolvedPanels) = resolveScreenOverrides(allocated, allocated.panels + panel, panelId)
        return commitPanels(resolved, resolvedPanels, label = "Switch task", levelsBefore = state)
    }

    /**
     * PRD §13 **"start this task now"** ([SchedulerIntent.ForceTaskStart]): record the user's request for
     * [taskId] and re-plan on the spot, so that task is what the now-line lands on.
     *
     * The mirror image of [reduceForceTaskSwitch], for the same reasons and with the same shape: the request
     * is a [org.example.project.scheduler.model.ForcedTaskStart] — a fact about the past, read by the fill as
     * the task of its first slot — not an edit to any rule, which is why it re-plans from inside this reducer
     * instead of riding [SchedulerDomain.schedulingSignature]. Only a **placeable** task can be asked for
     * ([SchedulerDomain.isPlaceableTask]): a parent task is a grouping the scheduler never places, and a
     * tombstone is no longer in the tree, so either request would be unanswerable — and it is that same
     * predicate the menus offering this intent are built from (PRD §13's cell menu, PRD §8's block editor and
     * PRD §7's task picker), so none of them can offer a row this line then drops. Asking for a
     * task also clears an outstanding refusal **of that same task** — the user has just said explicitly what
     * the earlier press said only negatively, and leaving both standing would have the fill place the task and
     * go on refusing it. The marker is stored even while §7 auto-scheduling is off: the plan is not being
     * computed at all then, and the request is honoured by the fill that resumes it.
     *
     * The **switch entry** ([placeSwitchEntry]) is laid first, so the fill runs around a block that already
     * says what the user is doing; the marker then carries that task on past it, rather than the plan handing
     * them somebody else an instant later.
     */
    private fun reduceForceTaskStart(state: SchedulerState, taskId: TaskId): SchedulerState {
        if (!SchedulerDomain.isPlaceableTask(state, taskId)) return state
        val now = clock.nowMillis()
        return reduceInlineReplan(startTaskNow(state, taskId, now), now)
    }

    /** $t_{goal}$, or a progressive stage's cap when that comes first (never before the now-line). */
    private fun cappedHorizon(nowMillis: Long, capMillis: Long?): Long {
        val goal = scheduleHorizonEndMillis(nowMillis)
        return if (capMillis == null) goal else minOf(goal, maxOf(nowMillis, capMillis))
    }

    /**
     * PRD §9 rolling horizon ([SchedulerIntent.ExtendSchedule]): advance, then materialize the plan further
     * WITHOUT re-planning it. Everything already laid down ahead of the now-line is kept and fed to the
     * scheduling walk as committed service, so the tail continues the same plan rather than replacing it — a horizon that
     * grew (time passing, or the calendar navigating to a further week) is not a change to the scheduling
     * rules and must not rewrite what the user is looking at. A no-op tick returns the same instance.
     */
    private fun reduceExtendSchedule(
        state: SchedulerState,
        nowMillis: Long,
        horizonCapMillis: Long? = null,
        searchMillis: Long = 0,
        generation: Long = 0L,
        seeds: List<List<RulePlacement>> = emptyList(),
        unrollOnly: Boolean = false,
        line: SchedulerIntent.PlanLine? = null,
        untilMillis: Long? = null,
    ): SchedulerState {
        if (abandoned(generation)) throw PlanAbandoned()
        val advanced = commitRecordChanges(state, advanceSchedule(state, nowMillis))
        if (!advanced.automaticSchedule) return advanced
        val materializedUntil = SchedulerDomain.planFrontMillis(advanced, nowMillis)
        val horizon = untilMillis ?: cappedHorizon(nowMillis, horizonCapMillis)
        val mode = line?.tpMode ?: tpMode()
        var rules = SchedulerRunRules.EMPTY
        var cycle: ScheduleCycle? = null
        var idle: List<TaskTimeRange> = emptyList()
        var search: SearchReport? = null
        var score: Double? = null
        val filled =
            SchedulerDomain.fillSchedule(
                advanced,
                nowMillis,
                frozenBreaks = if (line != null) line.frozenBreaks else frozenScreenBreaks(),
                tpMode = mode,
                horizonMillis = horizon,
                keepExistingUntilMillis = materializedUntil,
                rulesSink = { rules = it },
                cycleSink = { cycle = it },
                idleSink = { idle = it },
                extraSeeds = seeds,
                unrollOnly = unrollOnly,
                searchBudget = SearchBudget.paced(searchMillis, advanced.planQ()) { abandoned(generation) },
                repeatBeyondMillis = repeatBeyondMillis(nowMillis),
                searchSink = { report, cost ->
                    search = report
                    score = cost
                },
                alternatives = generation >= 0L, // (a run on a held input, `SchedulerEngine.planHeld`)
            )
        val script = advanced.script
        val result =
            when {
                filled == advanced.panels && cycle == advanced.scheduleCycle && idle == advanced.plannedIdle -> advanced
                // A line walked over the repetition of the rules it holds is no generator's run: the script stays.
                unrollOnly -> advanced.copy(panels = filled, scheduleCycle = cycle, plannedIdle = idle)
                else -> withPlan(
                    advanced, filled, cycle, idle, nowMillis, mode, maxOf(horizon, script.untilMillis),
                    by = GeneratedScript.By.Big, runGoesOn = horizonCapMillis != null,
                    // The plan it extends is the one made there, for those rules: a change since is another run's.
                    plannedFromMillis = if (script.isInitial) nowMillis else script.plannedFromMillis,
                    signature = script.signature ?: SchedulerDomain.schedulingSignature(advanced),
                )
            }
        if (generation >= 0L) recordRun(SchedulerRunEntry.Kind.Extension, nowMillis, mode, horizon, result, rules, search, score)
        return result
    }

    /**
     * `docs/invariants/scheduler.md` § *The run's snapshot*: a step a run found on its snapshot, laid on the live state
     * — *"applied and doesn't revert the display"*. Only what the step CHANGED of the generated panels
     * ([SchedulerDomain.isRegeneratedPanel]) is laid, and only from the chip on: the live line keeps what it lived
     * since the snapshot (its records, its own panels behind the chip), the user's panels and whatever the live state
     * changed itself. A panel the step adds never lies over a generated panel the live state keeps: it is cut around
     * it. The cycle and the idle stretches are the step's.
     */
    private fun reducePublishPlanStep(state: SchedulerState, intent: SchedulerIntent.PublishPlanStep): SchedulerState {
        if (abandoned(intent.generation)) return state
        // The script the step goes on from is no longer in force (a pull of other rules replaced the line): the step
        // extends a plan that is not there.
        if (state.script.isInitial && !intent.before.script.isInitial) return state
        if (state.script.editedSince(intent.before.script)) return state
        val now = intent.nowMillis
        val before = intent.before.panels.filter(SchedulerDomain::isRegeneratedPanel).toHashSet()
        val after = intent.after.panels.filter(SchedulerDomain::isRegeneratedPanel).toHashSet()
        val removed = before.filter { it !in after && it.endEpochMillis > now }.toHashSet()
        val added = intent.after.panels.filter { it in after && it !in before && it.endEpochMillis > now }
        val cycleSame = intent.after.scheduleCycle == intent.before.scheduleCycle
        val idleSame = intent.after.plannedIdle == intent.before.plannedIdle
        if (removed.isEmpty() && added.isEmpty() && cycleSame && idleSame) return state
        // A panel the step took away keeps what of it lies behind the chip: the past is the line's, not the step's.
        val kept = state.panels.mapNotNull { p ->
            when {
                p !in removed -> p
                p.startEpochMillis < now -> p.copy(endEpochMillis = now)
                else -> null
            }
        }
        val keptIds = kept.mapTo(HashSet()) { it.id }
        val taken = kept.filter { SchedulerDomain.isRegeneratedPanel(it) && it.endEpochMillis > now && !it.isRestrictivePeriod }
            .map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
        var counter = 0
        fun freshId(id: String): String {
            if (id !in keptIds) return id.also { keptIds += it }
            while ("$id/$counter" in keptIds) counter++
            return "$id/$counter".also { keptIds += it }
        }
        val laid = added.flatMap { p ->
            val from = maxOf(p.startEpochMillis, now)
            val pieces =
                if (p.isRestrictivePeriod) listOf(TaskTimeRange(from, p.endEpochMillis))
                else SchedulerDomain.subtractRegions(listOf(TaskTimeRange(from, p.endEpochMillis)), taken)
            pieces.filter { it.endEpochMillis > it.startEpochMillis }.map { piece ->
                if (piece.startEpochMillis == p.startEpochMillis && piece.endEpochMillis == p.endEpochMillis) p.copy(id = freshId(p.id))
                else p.copy(id = freshId(p.id), startEpochMillis = piece.startEpochMillis, endEpochMillis = piece.endEpochMillis)
            }
        }
        // (a period the user's rules laid that the chip is in: what the live line lived of it and what the step gives it ahead
        // are one block, as the step's own plan has it)
        val (ruled, others) = (kept + laid).partition(SchedulerDomain::isRuleLaid)
        // In the order of the step's own plan, so a run that met no change of the live line publishes exactly it.
        val order = HashMap<String, Int>(intent.after.panels.size * 2).also { m -> intent.after.panels.forEachIndexed { i, p -> m.getOrPut(p.id) { i } } }
        return state.copy(
            panels = (others + SchedulerDomain.joinedRuleLaid(ruled)).sortedBy { order[it.id] ?: Int.MAX_VALUE },
            scheduleCycle = intent.after.scheduleCycle,
            plannedIdle = intent.after.plannedIdle,
            // (the user's own instructions as they are now: one done since the snapshot is done)
            script = intent.after.script.carrying(state.script, now),
        )
    }

    /**
     * Store the user's sleep schedule and refill so the calendar immediately reflects the new sleep window.
     * The 15-min-per-2-days wake drift is anchored at [todayEpochDay] when a goal different from the current
     * wake is set (else there is no drift). Recorded as a [SleepDelta] History Unit so the change shows in
     * the History window and is Ctrl+Z-undoable (the sleep schedule is authoritative user intent, PRD §17).
     * The panels are derived, so the immediate refill below is left off the delta — an undo reverts the
     * [sleep] field and the next schedule tick re-derives the panels to match.
     */
    /**
     * User rule 2026-10-07: **a Sleep window or an hour before bed dragged on the calendar** — see
     * [SchedulerIntent.PlaceDerivedPeriod]. Two History Units, in the order one Ctrl+Z each walks them back: the
     * night leaves the schedule ([SleepDelta]), then the period is laid where the hand put it — by the ONE way a
     * period is laid ([reduceAddRestrictivePeriod]: the override, the unify, the record strip), the panel a fill had
     * laid for that night leaving in the same unit. Nothing changes where the span names no occurrence of the
     * schedule.
     */
    private fun reducePlaceDerivedPeriod(state: SchedulerState, intent: SchedulerIntent.PlaceDerivedPeriod): SchedulerState {
        val sleep = state.sleep ?: return state
        val kind = PeriodKinds.normalize(intent.kind)
        val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
        val day = 24L * 60L * 60L * 1000L
        fun overlap(p: TaskPanel) =
            minOf(p.endEpochMillis, intent.fromEndEpochMillis) - maxOf(p.startEpochMillis, intent.fromStartEpochMillis)
        val from = intent.fromStartEpochMillis - 2 * day
        val to = intent.fromEndEpochMillis + 2 * day
        val (origin, skipped) =
            when (kind) {
                PeriodKinds.SLEEP -> {
                    val window = SchedulerDomain.sleepPanels(sleep, from, to, tz).filter { overlap(it) > 0 }.maxByOrNull(::overlap)
                    val wakeDay = window?.id?.removePrefix(DERIVED_SLEEP_ID_PREFIX)?.toLongOrNull() ?: return state
                    window to sleep.copy(skippedWakeEpochDays = keptSkips(sleep.skippedWakeEpochDays, wakeDay))
                }
                PeriodKinds.BEFORE_BED -> {
                    val hour = SchedulerDomain.beforeBedPanels(state, from, to, tz).filter { overlap(it) > 0 }.maxByOrNull(::overlap)
                    val wakeDay = hour?.id?.removePrefix(SchedulerDomain.BEFORE_BED_PANEL_ID_PREFIX)?.toLongOrNull() ?: return state
                    hour to sleep.copy(skippedBeforeBedEpochDays = keptSkips(sleep.skippedBeforeBedEpochDays, wakeDay))
                }
                else -> return state
            }
        // In the calendar's history, where the drag was made and where both units are walked back from.
        val left = commitDelta(state, SleepDelta(state.sleep, skipped), HistoryCategory.Calendar)
        // The panel a fill laid for that occurrence is the schedule's no more: it goes as the period arrives.
        return reduceAddRestrictivePeriod(
            left,
            SchedulerIntent.AddRestrictivePeriod(kind, intent.startEpochMillis, intent.endEpochMillis),
            replacing = origin.id,
            label = "Move period",
        )
    }

    /** [takenBack]'s answer: [panels] and [state] once the hole rule's fill is taken back, and what the block still [left]. */
    private class TakenBack(val state: SchedulerState, val panels: List<TaskPanel>, val left: List<TaskTimeRange>)

    /**
     * *"If the user moves some elements, then moves them back to
     * their original place, the state of the line is the same as before the move."* A block dragged away from the past
     * left a hole the hole rule filled ([withVacatedPastFilled]: a period of its choice, the work at both edges given
     * back), and the block remembers where ([TaskPanel.tmLeft]). Brought back [over] part of that, it takes back what
     * the rule put there — the [TaskPanel.tmFill] periods are cut out of it (not hidden under the block: they were
     * nobody's statement, and the line before the move had none), and the work given back leaves the records again —
     * so the block stands over what stood there before it left. The stretch was bare when the rule filled it, so
     * whatever stands there of either kind is the rule's.
     */
    private fun takenBack(state: SchedulerState, panels: List<TaskPanel>, left: List<TaskTimeRange>, over: TaskTimeRange): TakenBack {
        val back = SchedulerDomain.intersectRegions(left, listOf(over))
        if (back.isEmpty()) return TakenBack(state, panels, left)
        fun hits(start: Long, end: Long) = back.any { start < it.endEpochMillis && it.startEpochMillis < end }
        var working = state
        fun cut(p: TaskPanel): List<TaskPanel> =
            SchedulerDomain.subtractRegions(listOf(TaskTimeRange(p.startEpochMillis, p.endEpochMillis)), back)
                .filter { it == TaskTimeRange(p.startEpochMillis, p.endEpochMillis) || it.endEpochMillis - it.startEpochMillis >= SchedulerDomain.MIN_MANUAL_ENTRY_MILLIS }
                .mapIndexed { i, piece ->
                    val id =
                        if (i == 0) {
                            p.id
                        } else {
                            val (fresh, next) = working.allocatePanelId()
                            working = next
                            fresh
                        }
                    p.copy(id = id, startEpochMillis = piece.startEpochMillis, endEpochMillis = piece.endEpochMillis)
                }
        val out = panels.flatMap { if (it.tmFill && hits(it.startEpochMillis, it.endEpochMillis)) cut(it) else listOf(it) }
        val hidden =
            state.hiddenPanels.flatMap { h ->
                if (!h.record && h.panel.tmFill && hits(h.panel.startEpochMillis, h.panel.endEpochMillis)) cut(h.panel).map { HiddenPanel(it) }
                else listOf(h)
            }
        var tasks = state.tasks
        for ((id, task) in state.tasks) {
            if (task.record.none { hits(it.startEpochMillis, it.endEpochMillis) }) continue
            tasks = tasks + (id to task.copy(record = SchedulerDomain.subtractRegions(task.record, back)))
        }
        return TakenBack(working.copy(tasks = tasks, hiddenPanels = hidden), out, SchedulerDomain.subtractRegions(left, listOf(over)))
    }

    /**
     * *"If the user moves some elements, then moves them back to
     * their original place, the state of the line is the same as before the move."* A block a hand made of an
     * occurrence of a pattern ([TaskPanel.patternOrigin]: a repeating panel's, a night of the Sleep schedule, its hour
     * before bed) put back exactly where the pattern has that occurrence, as it was, is the occurrence again: the
     * pattern holds it once more (its exception goes) and the block is gone — in the units the move out made, so Ctrl+Z
     * walks them the same way. Null where the move is anything else, and where the pattern would not have it whole there: what was
     * edited since is newer than the pattern — the "no B" of where the block was dragged from, first —, and it is the block's place
     * the hand states.
     */
    private fun rejoinedPattern(
        state: SchedulerState,
        existing: TaskPanel,
        intent: SchedulerIntent.UpdateTaskPanel,
        end: Long,
        gestureOrigin: SchedulerState?,
    ): SchedulerState? {
        val origin = existing.patternOrigin
        // A piece is not the block; a new cadence is a statement about the pattern; another task is another block; and the
        // removal of an occurrence is not the occurrence.
        if (origin.isBlank() || existing.tmOrigin.isNotBlank() || existing.taskId != intent.taskId || intent.allowOverlap) return null
        if (PeriodKinds.isRemovalKind(existing.restrictiveKind)) return null
        if (intent.repeatEveryDays != null) return null
        val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
        val span = TaskTimeRange(intent.startEpochMillis, end)
        fun at(p: TaskPanel?) = p != null && p.startEpochMillis == span.startEpochMillis && p.endEpochMillis == span.endEpochMillis
        fun without(s: SchedulerState): Pair<SchedulerState, List<TaskPanel>> {
            val back = takenBack(s, s.panels, existing.tmLeft, span)
            // What it hid of other blocks comes back with the settle; its own hidden pieces go with it.
            val hidden = back.state.hiddenPanels.filterNot { !it.record && it.panel.tmBlockId == existing.id }
            return back.state.copy(hiddenPanels = hidden) to back.panels.filterNot { it.id == existing.id }
        }
        val baseId = PanelRepeats.baseIdOf(origin)
        if (baseId != null) {
            val k = PanelRepeats.indexOf(origin) ?: return null
            val base = PanelRepeats.baseOf(state, origin) ?: return null
            val rule = base.repeat?.takeIf { k in it.skipped } ?: return null
            val again = base.copy(repeat = rule.copy(skipped = rule.skipped - k))
            val occurrence = PanelRepeats.occurrence(again, k, tz) ?: return null
            if (!at(occurrence) || occurrence.title != intent.title || SchedulerDomain.pinsOf(occurrence) != intent.pins) return null
            if (occurrence.presence != existing.presence || occurrence.categoryIds != existing.categoryIds) return null
            val (left, panels) = without(state)
            val back =
                commitPanels(
                    left.copy(hiddenPanels = left.hiddenPanels.map { if (it.record || it.id != baseId) it else HiddenPanel(again) }),
                    panels.map { if (it.id == baseId) again else it }, label = "Edit panel",
                    historyBefore = gestureOrigin?.panels, levelsBefore = gestureOrigin ?: state,
                )
            return back.takeIf { at(PanelRepeats.piecesOf(it, occurrence, tz).singleOrNull()) }
        }
        val sleep = state.sleep ?: return null
        val day = 24L * 60L * 60L * 1000L
        val from = span.startEpochMillis - 2 * day
        val to = span.endEpochMillis + 2 * day
        val again =
            when {
                origin.startsWith(DERIVED_SLEEP_ID_PREFIX) && existing.restrictiveKind == PeriodKinds.SLEEP -> {
                    val wakeDay = origin.removePrefix(DERIVED_SLEEP_ID_PREFIX).toLongOrNull() ?: return null
                    if (wakeDay !in sleep.skippedWakeEpochDays) return null
                    val again = sleep.copy(skippedWakeEpochDays = sleep.skippedWakeEpochDays - wakeDay)
                    if (!at(SchedulerDomain.sleepPanels(again, from, to, tz).firstOrNull { it.id == origin })) return null
                    again
                }
                origin.startsWith(SchedulerDomain.BEFORE_BED_PANEL_ID_PREFIX) && existing.restrictiveKind == PeriodKinds.BEFORE_BED -> {
                    val wakeDay = origin.removePrefix(SchedulerDomain.BEFORE_BED_PANEL_ID_PREFIX).toLongOrNull() ?: return null
                    if (wakeDay !in sleep.skippedBeforeBedEpochDays) return null
                    val again = sleep.copy(skippedBeforeBedEpochDays = sleep.skippedBeforeBedEpochDays - wakeDay)
                    if (!at(SchedulerDomain.beforeBedPanels(state.copy(sleep = again), from, to, tz).firstOrNull { it.id == origin })) return null
                    again
                }
                else -> return null
            }
        // The reverse of [reducePlaceDerivedPeriod]'s two units: the period leaves, then the night is the schedule's again.
        val (left, panels) = without(state)
        val removed = commitPanels(left, panels, label = "Move period", historyBefore = gestureOrigin?.panels, levelsBefore = gestureOrigin ?: state)
        if (SchedulerDomain.placedRefusing(removed, existing.restrictiveKind, span.startEpochMillis, span.endEpochMillis, tz).isNotEmpty()) return null
        return commitDelta(removed, SleepDelta(removed.sleep, again), HistoryCategory.Calendar)
    }

    /** [skips] with [wakeDay], less the days too far back to be drawn again (a year). */
    private fun keptSkips(skips: Set<Long>, wakeDay: Long): Set<Long> =
        skips.filterTo(mutableSetOf()) { it >= wakeDay - 366 } + wakeDay

    private fun reduceSetSleepSchedule(
        state: SchedulerState,
        sleep: SleepSchedule,
        todayEpochDay: Long,
    ): SchedulerState {
        // The nights the user dragged away stay dragged away when the schedule's hours are restated.
        val current = state.sleep
        val anchored =
            sleep.copy(
                anchorEpochDay = if (sleep.goalWakeMinutes != sleep.wakeMinutes) todayEpochDay else null,
                skippedWakeEpochDays = sleep.skippedWakeEpochDays.ifEmpty { current?.skippedWakeEpochDays.orEmpty() },
                skippedBeforeBedEpochDays =
                    sleep.skippedBeforeBedEpochDays.ifEmpty { current?.skippedBeforeBedEpochDays.orEmpty() },
                beforeBedMinutes = sleep.beforeBedMinutes.coerceIn(0, SchedulerDomain.MAX_BEFORE_BED_MINUTES),
            )
        if (state.sleep == anchored) return state
        // Anomaly 2026-10-09 (*"when editing the fields, it freezes a lot. The scheduler engine should not freeze what
        // the user does"*): the edit is the edit and nothing else. It refilled right here — a fill with its search, on
        // the thread the keystroke came in on, once for every text that read as a time ("07:3" on the way to "07:30").
        // The schedule is in [SchedulerDomain.schedulingSignature]: the engine runs from scratch for it, off this
        // thread, after its debounce, and the calendar keeps the previous set of rules until it has one.
        return commitDelta(state, SleepDelta(state.sleep, anchored))
    }

    /** [SchedulerIntent.RemovePastTasks]. The work hidden under a period goes too, or it would come back with the period's removal. */
    private fun reduceRemovePastTasks(state: SchedulerState, nowMillis: Long): SchedulerState {
        fun past(panel: TaskPanel) =
            panel.taskId != null && !panel.chore && !panel.isRestrictivePeriod && !panel.conductedBreak && panel.endEpochMillis <= nowMillis &&
                !PanelRepeats.isOccurrence(panel)
        val before = HashMap<TaskId, List<TaskTimeRange>>()
        val after = HashMap<TaskId, List<TaskTimeRange>>()
        for (task in state.tasks.values) {
            if (task.record.none { it.startEpochMillis < nowMillis }) continue
            before[task.id] = task.record
            after[task.id] = task.record.mapNotNull { if (it.endEpochMillis <= nowMillis) null else TaskTimeRange(maxOf(it.startEpochMillis, nowMillis), it.endEpochMillis) }
        }
        // A repeating block keeps its pattern ahead: its occurrences behind the line leave it, the first by moving to the next one.
        fun ahead(panel: TaskPanel): TaskPanel? {
            val rule = panel.repeat ?: return null
            val tz = TimeZone.currentSystemDefault()
            val stepMillis = rule.everyDays * 24L * 60 * 60_000
            // (over as many days as the ones taken out of it may follow each other)
            val next = PanelRepeats.occurrences(panel, nowMillis, nowMillis + (rule.skipped.size + 2) * stepMillis + 24L * 60 * 60_000, tz).firstOrNull()
            val k = next?.let { PanelRepeats.indexOf(it.id) } ?: return null
            return panel.copy(
                startEpochMillis = next.startEpochMillis, endEpochMillis = next.endEpochMillis,
                repeat = rule.copy(skipped = rule.skipped.filter { it > k }.map { it - k }.toSet()),
            )
        }
        val stand =
            TimelineLevels.settle(
                state.panels.mapNotNull { if (past(it)) ahead(it) else it },
                state.hiddenPanels.mapNotNull { h -> if (!past(h.panel)) h else if (h.record) null else ahead(h.panel)?.let { HiddenPanel(it) } },
                TreeConstraints.tasksInPeriods(state), state.periodKindConfig, windows = emptyList(), allocate = { error("nothing is cut") },
            )
        val panels = stand.panels
        val hidden = stand.hidden
        if (before.isEmpty() && panels == state.panels && hidden == state.hiddenPanels) return state
        // (what was there because of them by the user's rules goes with them)
        val without = state.copy(tasks = state.tasks + after.mapValues { (id, record) -> state.tasks.getValue(id).copy(record = record) }, panels = panels, hiddenPanels = hidden)
        val laid = panels.filter { SchedulerDomain.isRuleLaid(it) && it.endEpochMillis <= nowMillis }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
        val left = if (laid.isEmpty()) panels else RulesOnEdits.laidWithout(state, without, laid, nowMillis, frozenScreenBreaks(), editRulesWork)
        val delta =
            PanelDelta(
                state.panels, left, "Remove every past task", RecordChanges.of(before, after),
                EntryChanges.ofList(state.hiddenPanels, hidden) { it.id },
            )
        return refilledAfterRecordChange(commitDelta(state, delta, HistoryCategory.Calendar))
    }

    /**
     * PRD §8/§9/§12: the same rule the moment a period is **laid by hand** rather than at the next engine
     * start — the span the user just declared they were not at a screen (or not working at all) cannot hold
     * banked work, so the records under its elapsed part go.
     *
     * **Who is affected is the period's own refusal** ([periodRefuses]), the same question the override rule
     * above asks: a record is a claim that the task ran there, and the period is the statement that it could
     * not have. A `no on-screen task` period therefore exempts the off-screen tasks (§9 lets them run inside
     * one) and a grey `no task allowed` one exempts nobody — not as two cases, but because those are the two
     * resiliences. A kind the account defined strips exactly the tasks it left at `0`.
     *
     * What it strips belongs to the gesture that laid the period ([withStrippedRecordsInUnit]): one Ctrl+Z puts the
     * period's span back with its work (user rule 2026-11-01; it used to bring the panels back and lose the work).
     */
    private fun stripRecordsUnderPeriod(state: SchedulerState, panel: TaskPanel): SchedulerState {
        val kind = panel.restrictiveKind
        return stripRecords(
            state,
            listOf(TaskTimeRange(panel.startEpochMillis, panel.endEpochMillis)),
            affects = { task -> SchedulerDomain.periodRefuses(task, kind, state.periodKindConfig) },
        )
    }

    /**
     * [strip] applied to [committed], which holds the calendar unit a gesture just made on top of [origin], with the
     * records it took out written into that unit ([PanelDelta.records]). A gesture that moved no panel made no unit:
     * the strip is then a unit of its own.
     */
    private fun withStrippedRecordsInUnit(
        origin: SchedulerState,
        committed: SchedulerState,
        strip: (SchedulerState) -> SchedulerState,
    ): SchedulerState {
        val stripped = strip(committed)
        if (stripped === committed) return stripped
        val moved = stripped.tasks.keys.filter { id -> committed.tasks[id]?.let { it.record != stripped.tasks.getValue(id).record } == true }
        if (moved.isEmpty()) return stripped
        val before = moved.associateWith { committed.tasks.getValue(it).record }
        val after = moved.associateWith { stripped.tasks.getValue(it).record }
        val me = deviceId()
        val history = committed.histories.forCategory(HistoryCategory.Calendar)
        val index = history.units.indexOfLast { it.ownedBy(me) }
        val unit = history.units.getOrNull(index)
        val delta = unit?.delta as? PanelDelta
        if (delta == null || unit === origin.histories.forCategory(HistoryCategory.Calendar).units.lastOrNull { it.ownedBy(me) }) {
            return commitDelta(committed, RecordDelta(before, after, byUser = true), committed = stripped)
        }
        val units = history.units.toMutableList()
        units[index] = unit.copy(delta = delta.copy(records = delta.records.then(RecordChanges.of(before, after))))
        return stripped.copy(histories = stripped.histories.withCategory(HistoryCategory.Calendar, historyOf(units, me)))
    }

    /**
     * Subtracts [ranges] from the record of every affected task (see
     * [stripRecordsUnderPeriod] for which tasks those are). What the strip vacates holds no panel: it is
     * idle time, and the calendar draws it as a DERIVED grey band. Nothing is materialized — a period the
     * user did not draw is never written into [SchedulerState.panels]. Returns the same instance when
     * nothing was covered.
     */
    private fun stripRecords(
        state: SchedulerState,
        ranges: List<TaskTimeRange>,
        affects: (Task) -> Boolean,
    ): SchedulerState {
        if (ranges.isEmpty()) return state
        val merged = SchedulerDomain.mergeOccupied(ranges)
        val removed = ArrayList<TaskTimeRange>()
        var tasks = state.tasks
        for ((id, task) in state.tasks) {
            if (!affects(task) || task.record.isEmpty()) continue
            val kept = SchedulerDomain.subtractRegions(task.record, merged)
            if (kept == task.record) continue
            removed += SchedulerDomain.intersectRegions(task.record, merged)
            tasks = tasks + (id to task.copy(record = kept))
        }
        if (removed.isEmpty()) return state
        return refilledAfterRecordChange(state.copy(tasks = tasks))
    }

    /**
     * [stripped], **with the engine asked to run again for it** ([SchedulerState.recordRewrites]): the records are
     * outside `schedulingSignature`, so nothing else would.
     *
     * Anomaly 2026-10-11 (*"when I changed the starting time of the Sleep period, it froze a moment. Make sure the
     * modification of the calendar doesn't freeze the user when they modify fields in the app"*): it re-planned on the
     * spot — a fill with its search, on the thread the edit came in on, once for every text that read as a time, and
     * again for every time the engine's own run published under it (`dispatch` re-reduces on a lost race). Measured on
     * the release account: 0.4 s alone, 2.7 s beside a run. The edit is the edit and nothing else, as for the Sleep
     * schedule's fields (2026-10-09): the engine runs from scratch off this thread, and the calendar keeps the
     * previous set of rules until it has one.
     */
    private fun refilledAfterRecordChange(stripped: SchedulerState): SchedulerState =
        if (!stripped.automaticSchedule) stripped else stripped.copy(recordRewrites = stripped.recordRewrites + 1)

    /**
     * Undo THIS device's newest applied unit on [pin]'s list — across its categories, in the order the units were made
     * ([HistoryUnit.deviceSeq], which orders one device's units whatever their category). A unit another pin undid is
     * already undone: passed over. `docs/invariants/persistence.md` § *One history, per-device undo*: a unit another
     * device made is never walked.
     */
    private fun undoIn(state: SchedulerState, pin: Pin): SchedulerState {
        val me = deviceId()
        val newest =
            pin.categories.mapNotNull { category ->
                val units = state.histories.forCategory(category).units
                val index = units.indexOfLast { it.ownedBy(me) && !it.undone && pin.holds(category, it) }
                if (index < 0) null else Triple(category, index, units[index].deviceSeq)
            }.maxByOrNull { it.third } ?: return state
        return walkUnit(state, newest.first, newest.second, pin)
    }

    /** Redo THIS device's oldest unit [pin] undid — one another pin undid is passed over (user rule 2026-11-22). */
    private fun redoIn(state: SchedulerState, pin: Pin): SchedulerState {
        val me = deviceId()
        val oldest =
            pin.categories.mapNotNull { category ->
                val units = state.histories.forCategory(category).units
                val index = units.indexOfFirst { it.ownedBy(me) && pin.holds(category, it) && undidIt(pin, category, it) }
                if (index < 0) null else Triple(category, index, units[index].deviceSeq)
            }.minByOrNull { it.third } ?: return state
        return walkUnit(state, oldest.first, oldest.second, null)
    }

    /** Undo the unit at [index] of [category] by [undoneBy], or — null — redo it: [undoIn] and [redoIn]'s one step. */
    private fun walkUnit(state: SchedulerState, category: HistoryCategory, index: Int, undoneBy: Pin?): SchedulerState {
        val history = state.histories.forCategory(category)
        val unit = history.units[index]
        val undo = undoneBy != null
        val walked = if (undo) unit.delta.undo(state) else unit.delta.redo(state)
        val units = history.units.toMutableList()
            .also { it[index] = unit.copy(undone = undo, undoneBy = undoneBy?.id, changedAtMillis = clock.nowMillis()) }
        val moved = walked.copy(histories = state.histories.withCategory(category, historyOf(units, deviceId())))
        return if (category == HistoryCategory.Edit) syncEditDraft(moved) else moved
    }

    /** This device's unit [id] of [state]; null once the history no longer holds it. */
    fun unitOf(state: SchedulerState, id: HistoryUnitId): HistoryUnit? {
        val me = deviceId()
        return state.histories.forCategory(id.category).units.firstOrNull { it.deviceSeq == id.deviceSeq && it.ownedBy(me) }
    }

    /** The units the user made on this device, by what names them — what tells the ones a dispatch added. */
    fun userUnits(state: SchedulerState): Map<HistoryUnitId, HistoryUnit> {
        val me = deviceId()
        return buildMap {
            for ((category, h) in state.histories.all()) for (u in h.units) {
                if (u.ownedBy(me) && !u.delta.authoredByApp) put(HistoryUnitId(category, u.deviceSeq), u)
            }
        }
    }

    /**
     * [SchedulerIntent.RecordDrag]: the moves of one drag as ONE unit. A drag that has its unit already keeps it — the
     * same number, time and window, so the account's other devices see that unit change rather than one more.
     */
    private fun reduceRecordDrag(state: SchedulerState, intent: SchedulerIntent.RecordDrag): SchedulerState {
        val me = deviceId()
        val id = intent.rewrites
        val old = id?.let { unitOf(state, it) ?: return state }
        val back =
            if (id == null || old == null || old.undone) state
            else settledAfterStep(state, walkUnit(state, id.category, state.histories.forCategory(id.category).units.indexOf(old), Pin.changesOf(state)))
        fun without(from: SchedulerState, ids: Set<HistoryUnitId>): SchedulerState =
            ids.map { it.category }.distinct().fold(from) { s, category ->
                val units = s.histories.forCategory(category).units.filterNot { it.ownedBy(me) && HistoryUnitId(category, it.deviceSeq) in ids }
                s.copy(histories = s.histories.withCategory(category, historyOf(units, me)))
            }
        val start = if (id == null) back else without(back, setOf(id))
        val before = userUnits(start).keys
        val moved = intent.moves.fold(start) { s, move -> reduce(s, move) }
        val made = userUnits(moved).filterKeys { it !in before }.entries.sortedBy { it.key.deviceSeq }
        // The drag moves nothing any more: it is undone, and its unit says so.
        if (made.isEmpty()) return back
        if (id == null && made.size == 1) return moved
        val first = made.first()
        val category = id?.category ?: first.key.category
        val delta = if (made.size == 1) first.value.delta else CompositeDelta(made.map { it.value.delta }, first.value.delta.label)
        val unit =
            if (old == null) first.value.copy(delta = delta)
            else first.value.copy(
                timeMillis = old.timeMillis, chronoId = old.chronoId, deviceSeq = old.deviceSeq, delta = delta,
                window = old.window, instance = old.instance, debugTainted = old.debugTainted || first.value.debugTainted,
                changedAtMillis = clock.nowMillis(),
            )
        val rest = without(moved, made.mapTo(HashSet()) { it.key })
        val units = (rest.histories.forCategory(category).units + unit)
            .sortedWith(compareBy({ it.timeMillis }, { it.chronoId }, { it.deviceId }, { it.deviceSeq }))
        return rest.copy(histories = rest.histories.withCategory(category, historyOf(units, me)))
    }

    private fun reduceMergePeerHistory(state: SchedulerState, intent: SchedulerIntent.MergePeerHistory): SchedulerState {
        val me = deviceId()
        var next = state
        for (name in intent.units.keys + intent.dropped.keys) {
            val category = runCatching { HistoryCategory.valueOf(name) }.getOrNull() ?: continue
            next = mergePeerUnits(next, category, intent.units[name].orEmpty(), me, intent.dropped[name].orEmpty())
        }
        if (next === state) return state
        // What came, and what was here of what went.
        val was = state.histories.all().flatMap { (_, h) -> h.units }.associateBy { it.deviceId to it.deviceSeq }
        val gone = intent.dropped.values.flatten().mapNotNull { was[it] }.filter { it.deviceId != me }
        val arrived = next.histories.all().flatMap { (_, h) -> h.units }.filter { it.deviceId != me && was[it.deviceId to it.deviceSeq] !== it }
        if (gone.isNotEmpty()) next = next.copy(histories = EditsStillMade.without(next.histories, gone, clock.nowMillis()))
        val read =
            try {
                EditsStillMade.readAgain(next, arrived, gone) { rulesOnEdits(next) }
            } catch (e: org.example.project.scheduler.ruleline.TimedTooSlow) {
                org.example.project.scheduler.platform.Diagnostics.log("user rules: ${e.message}: another device's edits are read without them")
                EditsStillMade.readAgain(next, arrived, gone) { null }
            }
        return if (read === next) next else settledAfterStep(next, read)
    }

    /** A category's history with its pointer on [me]'s newest applied unit (what the History window marks). */
    internal fun historyOf(units: List<HistoryUnit>, me: String): SchedulerHistory =
        SchedulerHistory(pointer = units.indexOfLast { it.ownedBy(me) && !it.undone }, units = units)

    /**
     * `docs/invariants/persistence.md` § *One history, per-device undo*: give every unit that has no owner — written
     * before units had one — to [me], numbered as a unit of [me] is, and undone when it sat past its category's
     * pointer. Run on load; a no-op once every unit has an owner.
     */
    fun claimUnownedUnits(state: SchedulerState, me: String): SchedulerState {
        if (state.histories.all().none { (_, h) -> h.units.any { it.deviceId.isEmpty() } }) return state
        var histories = state.histories
        for ((category, history) in state.histories.all()) {
            if (history.units.none { it.deviceId.isEmpty() }) continue
            val units = history.units.mapIndexed { index, unit ->
                if (unit.deviceId.isNotEmpty()) unit
                else unit.copy(
                    deviceId = me,
                    deviceSeq = deviceSeqOf(unit.timeMillis, unit.chronoId),
                    undone = unit.undone || index > history.pointer,
                    // Claimed now, so the next sync gives the account this device's older history too.
                    changedAtMillis = clock.nowMillis(),
                )
            }
            histories = histories.withCategory(category, historyOf(units, me))
        }
        return state.copy(histories = histories)
    }

    /**
     * A unit's number among its device's units of a category: its commit instant and tie-break, which never repeat
     * for one device — so a number is never handed out twice, even after the unit that had it is evicted.
     */
    internal fun deviceSeqOf(timeMillis: Long, chronoId: Long): Long = timeMillis * 1000 + chronoId

    /** The commit instant a unit's number says ([deviceSeqOf]). */
    internal fun timeOfDeviceSeq(deviceSeq: Long): Long = deviceSeq / 1000

    /**
     * `docs/invariants/persistence.md` § *One history, per-device undo*: [state]'s history of [category] with the
     * units the account's OTHER devices have — new ones inserted in time order, known ones taking their device's
     * `undone` flag — capped like a commit. Nothing is applied: what another device changed reaches the state
     * through the sync of the state itself; its units are there to be seen, and undone on the device that made them.
     */
    fun mergePeerUnits(
        state: SchedulerState,
        category: HistoryCategory,
        peerUnits: List<HistoryUnit>,
        me: String,
        dropped: Set<Pair<String, Long>> = emptySet(),
    ): SchedulerState {
        val foreign = peerUnits.filter { it.deviceId != me && it.deviceId.isNotEmpty() }
        if (foreign.isEmpty() && dropped.isEmpty()) return state
        val history = state.histories.forCategory(category)
        val byIdentity = LinkedHashMap<Pair<String, Long>, HistoryUnit>()
        for (u in history.units) byIdentity[u.deviceId to u.deviceSeq] = u
        var changed = false
        // A redo branch its device discarded: forgotten here too.
        for (identity in dropped) if (identity.first != me && byIdentity.remove(identity) != null) changed = true
        for (u in foreign) {
            val known = byIdentity[u.deviceId to u.deviceSeq]
            if (known == null) {
                byIdentity[u.deviceId to u.deviceSeq] = u
                changed = true
            } else if (known.undone != u.undone || known.delta != u.delta) {
                // (its device may have rewritten it: [SchedulerIntent.RecordDrag], a keystroke merged into it)
                byIdentity[u.deviceId to u.deviceSeq] = known.copy(undone = u.undone, delta = u.delta)
                changed = true
            }
        }
        if (!changed) return state
        val merged = byIdentity.values.sortedWith(compareBy({ it.timeMillis }, { it.chronoId }, { it.deviceId }, { it.deviceSeq }))
        val (kept, _) = capped(merged, me)
        return state.copy(histories = state.histories.withCategory(category, historyOf(kept, me)))
    }

    /**
     * In-session Edit Mode undo/redo replays tree deltas, so the live [SchedulerEditSession.draftText]
     * (and therefore the text field) must be re-pulled from the edited cell's current title.
     */
    private fun syncEditDraft(state: SchedulerState): SchedulerState {
        val session = state.editSession ?: return state
        val title = state.cells[session.cellId]?.taskId?.let { state.tasks[it]?.title }.orEmpty()
        return if (title == session.draftText) {
            state
        } else {
            state.copy(editSession = session.copy(draftText = title))
        }
    }

    /**
     * PRD §5 the task-relations window: section 1's own **✕** — strike the pair off the list entirely.
     *
     * Two halves, because a pair reaches the list by two routes:
     *
     * - the **mark** is struck off ([TaskRelationMark.hidden]), which is what silences the half the marks carry
     *   — a pair the relative-priority window has been opened on or retargeted.
     * - the **weight-table rows** the pair is made of are removed ([TaskRelationsDomain.withoutWeightTableRows]).
     *   An optional row of the target sub-list's priority-weight table IS the relation, so leaving it standing
     *   would leave the user's own table asserting a pair they have just said is not theirs — and there is no
     *   other gesture in the app that takes a row back out of a table.
     *
     * Both halves are one history unit (user rule 2026-11-01): the pair comes back whole with one Ctrl+Z.
     */
    private fun reduceDropTaskRelation(state: SchedulerState, key: TaskRelationKey): SchedulerState =
        settingsUnit(state, "Remove task relation") { working ->
            TaskRelationsDomain.withoutWeightTableRows(reduceMarkTaskRelation(working, key) { it.copy(kept = false, hidden = true) }, key)
        }

    private fun commitDelta(
        state: SchedulerState,
        forward: Delta,
        category: HistoryCategory = HistoryCategory.Main,
        /** The state the change already produced, when the reducer computed it: then [forward] only records it. */
        committed: SchedulerState? = null,
    ): SchedulerState {
        val newState = committed ?: forward.commit(state)
        val me = deviceId()

        // PRD §5: where the change was made. A merged gesture below keeps the previous unit's window along with its
        // timestamp - one gesture is one window.
        val stamp = if (stampsWindow) newState.focusedWindow else null
        // ...and in which copy of it (user rule 2026-11-12): each copy of a window is a window of its own.
        val stampInstance = if (stampsWindow) newState.focusedInstance else ""

        // PRD §5 Branching, user rule 2026-11-22 ([Pin], rule 2): a new unit drops the units undone by every pin whose
        // list it joins — that pin's redo branch — in every category the pin walks, and never another pin's (two changes
        // in A, Ctrl+Z, a change in B: A's Ctrl+Y is still there, user rule 2026-11-12). Only THIS device's
        // (`docs/invariants/persistence.md` § *One history, per-device undo*). A change the app authored joins no pin's
        // list ([Delta.authoredByApp]): the work the line banks must not cost the user their Ctrl+Y. What is dropped
        // leaves the local history; sync marks the server's rows of it from that ([SchedulerSyncEngine]).
        val probe = HistoryUnit(timeMillis = 0, delta = forward, window = stamp, instance = stampInstance, deviceId = me)
        fun branchKept(of: HistoryCategory, units: List<HistoryUnit>): List<HistoryUnit> =
            units.filterNot { it.ownedBy(me) && dropsRedoOf(of, it, category, probe) }
        // (an edit deleted for good never was: those made after it, in other windows, are read without it)
        val dropped = state.histories.all().flatMap { (of, h) -> h.units.filter { it.undone && it.ownedBy(me) && dropsRedoOf(of, it, category, probe) } }
        val histories = if (dropped.isEmpty()) state.histories else EditsStillMade.without(state.histories, dropped, clock.nowMillis())
        val history = histories.forCategory(category)
        val withoutBranches = histories.all().fold(histories) { out, (other, h) ->
            if (other == category) out
            else branchKept(other, h.units).let { kept -> if (kept.size == h.units.size) out else out.withCategory(other, historyOf(kept, me)) }
        }
        val retained = branchKept(category, history.units)

        // PRD §5/§6: a live-edited field commits on every keystroke, so a unit carrying a
        // [Delta.coalesceKey] is offered to the unit at the pointer first — the same field, in the same
        // focus session, is ONE History Unit and one Ctrl+Z. The merged unit keeps the previous one's
        // timestamp (the gesture began there) and its `before` side, so undoing walks the whole edit back
        // to what the field held when it took the focus. Nothing is appended, so the cap cannot bite here.
        if (forward.coalesceKey != null) {
            val previousIndex = retained.indexOfLast { it.ownedBy(me) }
            val previous = retained.getOrNull(previousIndex)
            val merged = previous?.let { forward.coalesceOnto(it.delta) }
            if (merged != null) {
                val absorbed =
                    retained.toMutableList().also {
                        it[previousIndex] =
                            previous.copy(
                                delta = merged,
                                // A gesture that began on the real clock and ended on the diverged one is
                                // tainted: the restart rollback must still reach it.
                                debugTainted = previous.debugTainted || debugTainting(),
                                changedAtMillis = clock.nowMillis(),
                            )
                    }
                return withCategoryTimes(newState, forward.categoriesGiven, clock.nowMillis(), overwrite = true)
                    .copy(histories = withoutBranches.withCategory(category, historyOf(absorbed, me)))
            }
        }

        // PRD §6: stamp the change's wall-clock time; chronoId stays 0 unless a unit already shares this exact
        // timestamp, in which case it is the next tie-break index (1, 2, …). Counted across EVERY category, so a
        // device's units are totally ordered by `deviceSeq` whatever their category: Shift+Alt+arrows walk two
        // stacks at once, and a press that moves the focus and selects commits one unit in each in the same
        // millisecond — which must still be walked back selection first, focus second.
        val now = clock.nowMillis()
        val chronoId = chronoAt(state, now)
        val newUnit =
            HistoryUnit(
                timeMillis = now,
                chronoId = chronoId,
                delta = forward,
                debugTainted = debugTainting(),
                window = stamp,
                instance = stampInstance,
                deviceId = me,
                deviceSeq = deviceSeqOf(now, chronoId),
                changedAtMillis = now,
            )
        val appendedUnits = retained + newUnit

        // PRD §5: each category's history list is capped — drop the oldest units once it exceeds
        // [MAX_HISTORY_UNITS], shifting the pointer back by however many were removed. Debug-tainted
        // units are exempt from the cap: dropping one would break the chain the restart rollback walks,
        // leaving a half-reverted state, so only the oldest *untainted* units are evicted.
        val (cappedUnits, _) = capped(appendedUnits, me)
        // User request 2026-11-29: when a category was given is kept beside the history, which forgets: the commit's own
        // time for what it gives, and a unit's for what it gave as the cap takes it out ([CategoryTime]).
        val kept = cappedUnits.mapTo(HashSet()) { it.deviceId to it.deviceSeq }
        val evicted = appendedUnits.filter { (it.deviceId to it.deviceSeq) !in kept && !it.undone }
        val timed = evicted.fold(withCategoryTimes(newState, forward.categoriesGiven, now, overwrite = true)) { out, unit ->
            withCategoryTimes(out, unit.delta.categoriesGiven, unit.timeMillis, overwrite = false)
        }

        return timed.copy(histories = withoutBranches.withCategory(category, historyOf(cappedUnits, me)))
    }

    /**
     * User request 2026-11-29: [state] with [given] (element key, category key) dated [atMillis] ([CategoryTime]) -
     * [overwrite]: a category given again is dated anew; else only what has no time yet. The times of a category the
     * account no longer holds go with it, so the rows are bounded by what is carried. The same instance when nothing changes.
     */
    private fun withCategoryTimes(state: SchedulerState, given: List<Pair<String, String>>, atMillis: Long, overwrite: Boolean): SchedulerState {
        if (given.isEmpty() && state.categoryTimes.isEmpty()) return state
        val byId = LinkedHashMap<String, org.example.project.scheduler.domain.CategoryTime>()
        for (t in state.categoryTimes) byId[t.id] = t
        var changed = false
        for ((child, category) in given) {
            val id = org.example.project.scheduler.domain.ElementTree.linkId(category, child)
            val old = byId[id]
            if (old != null && (!overwrite || old.atMillis == atMillis)) continue
            byId[id] = org.example.project.scheduler.domain.CategoryTime(id, atMillis)
            changed = true
        }
        // Anomaly 2026-12-01 (ServerQuotaTest, once every new task carried "can use token"): a time was dropped with its
        // category only, so every task made and deleted left its row for good. A time is kept while its element still
        // carries its category - a task's own ids, any other element's link - so the rows are bounded by what is carried.
        val links = state.elementLinks.mapTo(HashSet()) { it.id }
        val taskPrefix = org.example.project.scheduler.domain.SearchDomain.Kind.Task.name + "/"
        val categoryPrefix = org.example.project.scheduler.domain.SearchDomain.Kind.Category.name + "/"
        fun carried(id: String): Boolean {
            if (id in links) return true
            val category = id.substringBefore('>')
            val child = id.substringAfter('>', "")
            if (!child.startsWith(taskPrefix) || !category.startsWith(categoryPrefix)) return false
            val task = state.tasks[org.example.project.scheduler.model.TaskId(child.removePrefix(taskPrefix))] ?: return false
            return task.categoryIds.any { it.value == category.removePrefix(categoryPrefix) }
        }
        val pruned = byId.values.filter { carried(it.id) }
        if (!changed && pruned.size == state.categoryTimes.size) return state
        return state.copy(categoryTimes = pruned)
    }

    /**
     * PRD §8/§9: records the completed-work [record] changes between [before] and [after] (the periods
     * appended as auto panels elapse in [advanceSchedule] / a device-sleep cut) as a single Main
     * [RecordDelta], so they are Ctrl+Z-undoable and reverted by the debug-time restart rollback.
     * Returns [after] with that unit appended; every non-record field of [after] (the advanced panel
     * list, rested screen breaks, …) is preserved. A no-op when no record changed.
     */
    private fun commitRecordChanges(before: SchedulerState, after: SchedulerState): SchedulerState {
        val changedIds =
            (before.tasks.keys + after.tasks.keys).filter { id ->
                before.tasks[id]?.record.orEmpty() != after.tasks[id]?.record.orEmpty()
            }
        if (changedIds.isEmpty()) return after
        val recBefore = changedIds.associateWith { before.tasks[it]?.record.orEmpty() }
        val recAfter = changedIds.associateWith { after.tasks[it]?.record.orEmpty() }
        // Commit against `after` (records already applied), so RecordDelta.redo is a no-op replay and
        // `after`'s other fields survive; the unit still carries `recBefore` for undo and rollback.
        return commitDelta(after, RecordDelta(recBefore, recAfter), HistoryCategory.Main)
    }

    /**
     * [units] held to [MAX_HISTORY_UNITS]: first by merging the oldest keystrokes of a Search bar ([mergedOldKeystrokes]),
     * then — only if that frees too little — by evicting the oldest units ([dropOldestUntainted]).
     */
    private fun capped(units: List<HistoryUnit>, me: String): Pair<List<HistoryUnit>, Int> {
        val merged = mergedOldKeystrokes(units, (units.size - MAX_HISTORY_UNITS).coerceAtLeast(0), me)
        return dropOldestUntainted(merged, (merged.size - MAX_HISTORY_UNITS).coerceAtLeast(0))
    }

    /**
     * User rule 2026-11-20 (*"history units that are old get merged when they can (two character typing become one
     * history unit for example)"*): up to [count] of this device's Search bar keystrokes ([ExternalKeys.SEARCH_TEXT])
     * merged, oldest first, each into the keystroke of the same bar before it — so the cap takes old keystrokes before any
     * other change, and Ctrl+Z goes back a character at a time as long as there is room. Only within a run
     * ([ExternalDelta.runStart] starts one): the texts the user left the bar at stay the bar's pin's stops. Both applied
     * (an undone one is a redo branch) and neither debug-tainted (the restart rollback walks those one by one). The merged
     * unit keeps the older one's place, time and row; never synced ([Delta.synced]), it is the local store's alone.
     */
    private fun mergedOldKeystrokes(units: List<HistoryUnit>, count: Int, me: String): List<HistoryUnit> {
        if (count <= 0) return units
        var budget = count
        val out = ArrayList<HistoryUnit>(units.size)
        // Each bar's latest keystroke so far, by its index in [out].
        val lastOf = HashMap<String, Int>()
        for (unit in units) {
            val delta = unit.delta as? ExternalDelta
            if (delta == null || !delta.key.startsWith(ExternalKeys.SEARCH_TEXT) || !unit.ownedBy(me)) {
                out += unit
                continue
            }
            val at = lastOf[delta.key]
            val previous = at?.let { out[it] }
            if (budget > 0 && at != null && previous != null && !delta.runStart && !unit.undone && !previous.undone &&
                !unit.debugTainted && !previous.debugTainted
            ) {
                out[at] = previous.copy(delta = (previous.delta as ExternalDelta).copy(after = delta.after), changedAtMillis = clock.nowMillis())
                budget--
                continue
            }
            lastOf[delta.key] = out.size
            out += unit
        }
        return out
    }

    /**
     * Drops up to [count] of the oldest **untainted** units from the front of [units], leaving every
     * debug-tainted unit in place. Returns the surviving list and how many were actually removed (so
     * the caller can shift the history pointer). Used to enforce [MAX_HISTORY_UNITS] without evicting a
     * unit the restart rollback still needs.
     */
    private fun dropOldestUntainted(units: List<HistoryUnit>, count: Int): Pair<List<HistoryUnit>, Int> {
        if (count <= 0) return units to 0
        var budget = count
        var removed = 0
        val kept = ArrayList<HistoryUnit>(units.size)
        for (unit in units) {
            if (budget > 0 && !unit.debugTainted) {
                budget--
                removed++
            } else {
                kept.add(unit)
            }
        }
        return kept to removed
    }

    /**
     * PRD §6 debug-time rollback: at app start, revert every History Unit committed under the diverged
     * debug clock ([HistoryUnit.debugTainted]) and drop it from history, so fast-forwarding never leaves
     * future-dated changes in the real saved data. The *applied* tainted units (those at or before their
     * category's pointer) are undone newest-first across every category — they are the most recent
     * changes (future-dated timestamps), so unwinding in reverse commit order restores the snapshot
     * deltas cleanly. Then all tainted units (applied or still in a redo branch) are removed and each
     * pointer is shifted back past the dropped units it had already applied.
     *
     * Assumes tainted units are the tail of the timeline (the debug clock stays diverged until reset or
     * restart). The pathological "reset to real time mid-session, then edit, then restart" ordering —
     * where an untainted unit sits *after* a tainted one on the same slice — is not specially handled;
     * see [[scheduler-history-architecture]]. A no-op when nothing is tainted.
     */
    fun rollbackDebugTainted(state: SchedulerState): SchedulerState {
        val histories = state.histories
        if (!histories.hasPendingDebugRollback) return state

        val me = deviceId()
        val appliedTainted =
            histories.all().flatMap { (_, history) ->
                history.units.filter { unit -> unit.debugTainted && unit.ownedBy(me) && !unit.undone }
            }.sortedWith(
                compareByDescending<HistoryUnit> { it.timeMillis }.thenByDescending { it.chronoId },
            )
        var reverted = state
        for (unit in appliedTainted) {
            reverted = unit.delta.undo(reverted)
            // (undone: the next is read without it)
            for ((category, history) in reverted.histories.all()) {
                if (history.units.any { it === unit }) reverted = reverted.copy(histories = reverted.histories.withCategory(category, historyOf(history.units.filterNot { it === unit }, me)))
            }
        }

        var newHistories = histories
        for ((category, history) in histories.all()) {
            if (history.units.none { it.debugTainted }) continue
            newHistories = newHistories.withCategory(category, historyOf(history.units.filterNot { it.debugTainted }, me))
        }
        return reverted.copy(histories = newHistories)
    }

    /** PRD §5: the maximum number of History Units retained per category (oldest dropped beyond this). */
    internal const val MAX_HISTORY_UNITS = 1000
}

/**
 * PRD §4 Paste: rebuild a copied subtree forest at [targetCellId]. The first root populates the target
 * cell (and its descendants); each further root is added as a sibling below. Recurses into each node's
 * children, which become a populated child sub-list — each pasted cell gets a freshly allocated `taskId`
 * (via [applySetCellTitle] on an empty cell), so the constraints (no duplicate id in a list, no ancestor
 * cycle) hold by construction.
 */
private fun pasteTreeAtCell(
    state: SchedulerState,
    targetCellId: CellId,
    nodes: List<SchedulerDomain.CopiedNode>,
): SchedulerState {
    if (nodes.isEmpty()) return state
    // docs/general/directed graph.md: pasted beside tasks already there, the pasted ones are added to that sub-list and
    // share with its unpinned children. Pasted into an empty sub-list, they are the copied table and keep its weights, as
    // the rows under them do.
    val beside = state.cells[targetCellId]?.let { state.lists[it.parentListId] }?.cellIds.orEmpty()
        .any { it != targetCellId && SchedulerDomain.isPopulatedCell(state, it) }
    val arrived = mutableListOf<CellId>()
    if (SchedulerDomain.isTextuallyEmptyCell(state, targetCellId)) arrived += targetCellId
    var working = pasteNodeInto(state, targetCellId, nodes.first())
    var afterId = targetCellId
    for (node in nodes.drop(1)) {
        val (withCell, newId) = insertEmptyCellAfter(working, afterId)
        working = pasteNodeInto(withCell, newId, node)
        afterId = newId
        arrived += newId
    }
    return if (beside && arrived.isNotEmpty()) sharedOnArrival(working, arrived) else working
}

/**
 * PRD §13 paste: how [pasteNodeInto] resolves the identity of the task a copied node lands on.
 *
 * [Mirror] — the clipboard's id still names a live, titled task this cell may hold, so the cell is pointed
 * at **that task**: the copy comes back as a mirror of the original, and its own sub-list (which belongs to
 * the task id, not to the cell) is what shows under it, so the clipboard's children are not rebuilt.
 *
 * [Restore] — the id is free (the task was cut, or the clipboard predates this account's tree), so the task
 * is rebuilt **under that same id**, fields, children and all. The id counter is walked past it so the next
 * allocation cannot hand it out again.
 *
 * [Fresh] — no id in the clipboard (a plain title tree, or a pre-1.6.0 payload), or one the tree cannot
 * honour (it would duplicate a task inside one sub-tree — [SchedulerDomain.canAssignTaskId]): a new task is
 * minted with the copied content, exactly as paste always did.
 *
 * A PRD §13 **"copy task id"** payload ([SchedulerDomain.CopiedNode.reference]) is the one shape that may
 * only be [Mirror]: it carries no title and no field, so there is nothing for the other two to build.
 */
private enum class PasteIdentity { Mirror, Restore, Fresh }

/**
 * Set [cellId] to [node]'s task and rebuild [node]'s children under it (recursively). PRD §4: also
 * restores the copied priority-weight values — the cell's own weight row, the minimum time of its task,
 * and (before recursing) the header of the sub-list it parents. PRD §13: plus everything the cell's Edit
 * window holds — the no-screen switch, the schedule unit and the task text.
 *
 * PRD §4/§13: the copied cell **replaces** the target cell. The identity it lands on is [PasteIdentity];
 * whichever it is, the cell is bound by forcing that id through [applySetCellTitle] (never by renaming
 * whatever task the cell held), so a populated target is *vacated* by the code that already owns
 * re-pointing a cell — its task keeps its title and, when its sub-list is populated, stays a detached
 * parent the id can bring back.
 */
private fun pasteNodeInto(
    state: SchedulerState,
    cellId: CellId,
    node: SchedulerDomain.CopiedNode,
): SchedulerState {
    val live = node.taskId?.let { state.tasks[it] }
    val identity =
        when {
            node.taskId == null -> PasteIdentity.Fresh
            // A blank title is what deletes (PRD §4), so a blank-titled task under this id is not a task to
            // mirror — it is the husk of one, and the clipboard's own content is what should come back.
            live != null && live.title.isNotBlank() ->
                if (SchedulerDomain.canAssignTaskId(state, cellId, node.taskId)) PasteIdentity.Mirror
                else PasteIdentity.Fresh
            else -> PasteIdentity.Restore
        }
    // PRD §13 "copy task id": a bare reference carries an identity and nothing else, so the one thing it
    // can mean is "point this cell at that task". An id naming no live titled task, or one this cell cannot
    // hold, is a no-op — Restore would rebuild the task under the blank title that deletes, and Fresh would
    // mint an untitled clone of nothing.
    if (node.reference && identity != PasteIdentity.Mirror) return state
    var working = state
    val taskId =
        when (identity) {
            PasteIdentity.Mirror, PasteIdentity.Restore -> {
                val id = node.taskId!!
                if (identity == PasteIdentity.Restore) working = working.reserveTaskId(id)
                id
            }
            PasteIdentity.Fresh -> working.allocateTaskId().let { (id, next) -> working = next; id }
        }
    // A mirrored task keeps the title it has now — the clipboard's copy of it may be stale, and renaming a
    // task is not what pasting a mirror of it means.
    val title = if (identity == PasteIdentity.Mirror) live!!.title else node.title
    // The naming alone: whether it shares with the rows beside it is the whole paste's ([pasteTreeAtCell]).
    working = applySetCellTitleNaming(working, cellId, title, forceTaskId = taskId)
    if (working.cells[cellId]?.taskId != taskId) return state
    // Links the task under its new parent (childTaskIds) and merges the occurrence — the same primitive the
    // "change task" menu and the default-subtree graft drive, rather than a second copy of those rules.
    working = applyAssignTaskId(working, cellId, taskId)
    // Restore this cell's priority-weight row (PRD §4/§5). The row belongs to the CELL, so a mirror gets it
    // too — but a bare id reference says nothing about a weight, so the cell keeps the row it already had.
    if (!node.reference) {
        working.cells[cellId]?.let { c ->
            working = working.copy(cells = working.cells + (cellId to c.copy(priorityWeights = node.rowWeights)))
        }
    }
    // A mirror is the task that is already there: its own fields and its own sub-tree win.
    if (identity == PasteIdentity.Mirror) return working
    working.tasks[taskId]?.let { t ->
        // Restore the minimum time (PRD §4/§10) only when the clipboard carried one — a plain
        // tab-indented title tree must leave the fresh task's default alone. The PRD §13 Edit-window
        // fields have no such distinction: their empty value *is* the default a fresh task gets.
        working = working.copy(
            tasks = working.tasks + (
                taskId to t.copy(
                    minimumMinutes = node.minMinutes?.coerceAtLeast(0) ?: t.minimumMinutes,
                    resilience = node.resilience,
                    scheduleUnit = node.scheduleUnit,
                    text = node.text,
                )
            ),
        )
        // User rule 2026-11-19: the text a copy carried is an md element associated with the pasted task.
        working = org.example.project.scheduler.domain.MdDomain.liftTaskTexts(working, listOf(taskId))
        // PRD §5: the clipboard names categories by TITLE, so they land the way typing a name into the
        // row's field does — on the category of that name where the account has one, on a new one where it
        // has not. That is what makes a copy carry the labels between two trees of one account without the
        // ids having to survive a paste that deliberately re-mints them.
        working = attachCategoriesByTitle(working, taskId, node.categories)
    }
    // PRD §4/§7 **Default sub-tree**: pasting FOREIGN text onto an empty cell creates a task exactly as
    // typing its title does, so the template is grafted under it. The gate is the clipboard's **id**, not
    // [PasteIdentity]: an id means the app wrote this text, so what is landing is a task's own content —
    // a copy of a sub-tree must come back as itself, whether it lands as a Mirror, a Restore, or (because
    // [SchedulerDomain.canAssignTaskId] refused the id here) a Fresh clone. Only a payload with no id at
    // all — another app's tab-indented list, or a pre-1.6.0 clipboard — is a task the user is creating.
    // [graftDefaultSubtree]'s own "sub-list still untouched" guard then keeps a node that brought children
    // of its own from being seeded on top of them, so this fires only on a bare new leaf.
    fun seeded(s: SchedulerState): SchedulerState =
        if (node.taskId == null) graftDefaultSubtree(s, cellId, state.tasks.keys) else s

    if (node.children.isEmpty()) return seeded(working)
    // A non-blank title gives the cell a child sub-list with one empty placeholder (applySetCellTitle).
    val childListId = working.tasks[taskId]?.childListId ?: return seeded(working)
    // Restore the child sub-list's weight-column header (PRD §4/§5).
    working.lists[childListId]?.let { l ->
        working = working.copy(lists = working.lists + (childListId to l.copy(weightColumns = node.childHeader)))
    }
    val placeholder = working.lists[childListId]?.cellIds?.firstOrNull() ?: return seeded(working)
    working = pasteNodeInto(working, placeholder, node.children.first())
    var afterId = placeholder
    for (child in node.children.drop(1)) {
        val (withCell, newId) = insertEmptyCellAfter(working, afterId)
        working = pasteNodeInto(withCell, newId, child)
        afterId = newId
    }
    return seeded(working)
}

private fun insertEmptyCellAfter(
    state: SchedulerState,
    afterCellId: CellId,
): Pair<SchedulerState, CellId> {
    val cell = state.cells[afterCellId] ?: return state to afterCellId
    val list = state.lists[cell.parentListId] ?: return state to afterCellId
    val index = list.cellIds.indexOf(afterCellId)
    if (index < 0) return state to afterCellId

    val (newCellId, withId) = state.allocateCellId(list.id)
    val newCell =
        Cell(
            id = newCellId,
            parentListId = list.id,
            taskId = null,
        )
    val newCellIds = list.cellIds.toMutableList()
    newCellIds.add(index + 1, newCellId)
    return withId.copy(
        cells = withId.cells + (newCellId to newCell),
        lists = withId.lists + (list.id to list.copy(cellIds = newCellIds)),
    ) to newCellId
}

/**
 * When cleanup removes cells, keep selection on the cell that slid into the removed cell's
 * index (typically the next sibling below), or clear it when nothing remains selectable.
 */
private fun adjustSelectionAfterRemovedCells(
    beforeCleanup: SchedulerState,
    afterCleanup: SchedulerState,
    selection: SchedulerSelection,
): SchedulerSelection {
    fun resolveMain(oldMain: CellId?): CellId? {
        if (oldMain == null) return null
        if (oldMain in afterCleanup.cells) return oldMain
        val cell = beforeCleanup.cells[oldMain] ?: return null
        val list = beforeCleanup.lists[cell.parentListId] ?: return null
        val index = list.cellIds.indexOf(oldMain)
        if (index < 0) return null
        val afterList = afterCleanup.lists[cell.parentListId] ?: return null
        return afterList.cellIds
            .getOrNull(index.coerceAtMost(afterList.cellIds.lastIndex))
            ?.takeIf { SchedulerDomain.isSelectableCell(afterCleanup, it) }
    }

    val newSelected = selection.selected.filter { it in afterCleanup.cells }.toSet()
    val newMain = resolveMain(selection.main)
    val newAnchor = selection.rangeAnchor?.takeIf { it in afterCleanup.cells }
    val renderVia =
        when {
            newMain == null -> null
            selection.renderVia != null &&
                SchedulerDomain.isInVisualSubtree(afterCleanup, newMain, selection.renderVia) ->
                selection.renderVia
            else -> SchedulerDomain.resolveSelectionRenderVia(afterCleanup, newMain, prior = selection)
        }
    return SchedulerSelection(
        main = newMain,
        selected = newSelected,
        rangeAnchor = newAnchor,
        renderVia = renderVia,
    )
}

private fun selectionFor(
    state: SchedulerState,
    main: CellId?,
    selected: Set<CellId> = emptySet(),
    rangeAnchor: CellId? = null,
    explicitVia: CellId? = null,
    prior: SchedulerSelection = state.selection,
): SchedulerSelection {
    val renderVia =
        main?.let {
            SchedulerDomain.resolveSelectionRenderVia(state, it, explicitVia, prior)
        }
    return SchedulerSelection(
        main = main,
        selected = selected,
        rangeAnchor = rangeAnchor,
        renderVia = renderVia,
    )
}

private fun evaluatePostEditCleanup(state: SchedulerState): SchedulerState {
    val cells = state.cells.toMutableMap()
    val lists = state.lists.toMutableMap()
    val tasks = state.tasks.toMutableMap()
    var changed = false

    for ((listId, list) in state.lists) {
        if (list.cellIds.size <= 1) continue
        val lastId = list.cellIds.last()
        val retained =
            list.cellIds.filter { cellId ->
                val removable = cellId != lastId && isTextuallyEmptyCell(state, cellId)
                if (removable) {
                    val removed = cells.remove(cellId)
                    removed?.taskId?.let { taskId ->
                        tasks[taskId]?.let { task ->
                            tasks[taskId] = task.copy(occurrences = task.occurrences - cellId)
                        }
                    }
                    changed = true
                }
                !removable
            }
        if (retained.size != list.cellIds.size) {
            lists[listId] = list.copy(cellIds = retained)
        }
    }

    // Always sweep for detached subtrees: emptying a *parent* cell leaves its children dangling under it
    // without removing any placeholder, so the loop above may report no change yet a subtree still needs
    // collecting (PRD §4, see [SchedulerDomain.pruneDetachedTree]). pruneDetachedTree folds in the orphan-task
    // purge, and short-circuits to a plain purge when nothing is detached.
    val afterRemoval = if (changed) state.copy(cells = cells, lists = lists, tasks = tasks) else state
    return SchedulerDomain.pruneDetachedTree(afterRemoval)
}

private fun isTextuallyEmptyCell(state: SchedulerState, cellId: CellId): Boolean =
    SchedulerDomain.isTextuallyEmptyCell(state, cellId)

/**
 * PRD §4 Auto-Expansion invariant: a list always ends with an empty placeholder cell. When a move drops a
 * populated cell at the bottom of [listId] (e.g. dragging a task *below* the trailing placeholder), append
 * a fresh empty placeholder so the list bottom is empty again — mirroring the auto-expansion done while
 * editing. A no-op when the list already ends with an empty cell.
 */
private fun ensureTrailingPlaceholder(state: SchedulerState, listId: CellListId): SchedulerState {
    val list = state.lists[listId] ?: return state
    val lastId = list.cellIds.lastOrNull()
    if (lastId != null && SchedulerDomain.isTextuallyEmptyCell(state, lastId)) return state
    val (placeholderId, withId) = state.allocateCellId(listId)
    val placeholder = Cell(id = placeholderId, parentListId = listId, taskId = null)
    val updatedList = (withId.lists[listId] ?: list).let { it.copy(cellIds = it.cellIds + placeholderId) }
    return withId.copy(
        cells = withId.cells + (placeholderId to placeholder),
        lists = withId.lists + (listId to updatedList),
    )
}

private fun applyEditText(
    state: SchedulerState,
    session: SchedulerEditSession,
    text: String,
): SchedulerState {
    val cellId = session.cellId
    return when (session.mode) {
        CellEditMode.Rename -> applySetCellTitle(state, cellId, text)
        CellEditMode.ChangeTask ->
            if (session.selectedAssignTaskId == null) {
                applyChangeTaskNewDraft(state, session, text)
            } else {
                applySetCellTitle(state, cellId, text, forceTaskId = session.selectedAssignTaskId)
            }
    }
}

private fun applyChangeTaskNewDraft(
    state: SchedulerState,
    session: SchedulerEditSession,
    text: String,
): SchedulerState {
    val cellId = session.cellId
    val minted = session.newTaskDraftId == null
    val (draftTaskId, afterAlloc) =
        session.newTaskDraftId?.let { it to state }
            ?: state.allocateTaskId().let { (id, next) -> id to next }
    var working = afterAlloc
    if (working.cells[cellId]?.taskId != draftTaskId) {
        working = applyAssignTaskId(working, cellId, draftTaskId)
    }
    working = applySetCellTitle(working, cellId, text, forceTaskId = draftTaskId)
    return working.copy(
        editSession =
            session.copy(
                newTaskDraftId = draftTaskId,
                draftTaskIds = if (minted || draftTaskId !in session.draftTaskIds) session.draftTaskIds + draftTaskId else session.draftTaskIds,
            ),
    )
}

/**
 * User rule 2026-11-03: **a cell's edit undone rewrites the calendar**: A, AB, ABC reads A alone again, whenever it is
 * undone. Every panel and record of [EditDrafts.drafts], as they stand in [live], is the base task's in [restored] (the
 * state with the tree put back), or leaves with the drafts where the cell held none. A draft a cell holds by now stays.
 */
internal fun withTimeGivenBack(live: SchedulerState, restored: SchedulerState, edit: EditDrafts): SchedulerState {
    val held = restored.cells.values.mapNotNullTo(HashSet()) { it.taskId }
    val gone = edit.drafts.filterTo(HashSet()) { it !in held }
    if (gone.isEmpty()) return restored
    val base = edit.base?.let { restored.tasks[it] }
    val panels =
        restored.panels.mapNotNull { panel ->
            when {
                panel.taskId !in gone -> panel
                base == null -> null
                else -> panel.copy(taskId = base.id, title = base.title)
            }
        }
    val spent = if (base == null) emptyList() else gone.flatMap { live.tasks[it]?.record.orEmpty() }
    val tasks =
        restored.tasks.filterKeys { it !in gone }.let { kept ->
            if (base == null || spent.isEmpty()) {
                kept
            } else {
                val joined = ArrayList<TaskTimeRange>()
                for (range in (base.record + spent).sortedBy { it.startEpochMillis }) {
                    val last = joined.lastOrNull()
                    if (last != null && range.startEpochMillis <= last.endEpochMillis) {
                        joined[joined.lastIndex] = TaskTimeRange(last.startEpochMillis, maxOf(last.endEpochMillis, range.endEpochMillis))
                    } else {
                        joined += range
                    }
                }
                kept + (base.id to base.copy(record = joined))
            }
        }
    return SchedulerDomain.purgeOrphanTasks(restored.copy(tasks = tasks, panels = SchedulerDomain.mergeSameTaskPanels(panels)))
}

private fun assignTaskIdDelta(
    state: SchedulerState,
    cellId: CellId,
    taskId: TaskId,
): Delta {
    val before = state.captureTree()
    val after =
        if (!SchedulerDomain.canAssignTaskId(state, cellId, taskId)) {
            state
        } else {
            // Into an empty row, it is added to that sub-list; over another task, it takes that row's place and share.
            val arriving = SchedulerDomain.isTextuallyEmptyCell(state, cellId)
            applyAssignTaskId(state, cellId, taskId).let { if (arriving) sharedOnArrival(it, listOf(cellId)) else it }
        }.captureTree()
    return TreeMutationDelta(before = before, after = after, label = "Assign task")
}

private fun applyAssignTaskId(state: SchedulerState, cellId: CellId, taskId: TaskId): SchedulerState {
    val cell = state.cells[cellId] ?: return state
    val targetTask = state.tasks[taskId] ?: return state

    var tasks = state.tasks.toMutableMap()
    val oldTaskId = cell.taskId

    if (oldTaskId != null && oldTaskId != taskId) {
        val oldTask = tasks[oldTaskId] ?: return state
        tasks[oldTaskId] = oldTask.copy(occurrences = oldTask.occurrences - cellId)
    }

    val cells = state.cells.toMutableMap()
    cells[cellId] = cell.copy(taskId = taskId)

    var working = state.copy(cells = cells, tasks = tasks)
    val mergedOccurrences = (targetTask.occurrences + cellId).distinct()
    tasks[taskId] = targetTask.copy(occurrences = SchedulerDomain.sortOccurrences(working, mergedOccurrences))
    working = working.copy(tasks = tasks)

    SchedulerDomain.parentTaskId(working, cellId)?.let { parentId ->
        working = working.copy(tasks = SchedulerDomain.linkChildUnderParent(working.tasks, parentId, taskId))
    }

    return SchedulerDomain.purgeOrphanTasks(working)
}

/** [SchedulerIntent.CreateTask]: the root list's placeholder named, as typing into it does. */
private fun createTaskDelta(state: SchedulerState, titleRaw: String): Delta? {
    val title = titleRaw.trim()
    if (title.isEmpty() || state.editSession != null) return null
    val placeholder = TaskPathsDomain.placeholderOf(state, state.rootListId) ?: return null
    val named = applySetCellTitleNaming(state, placeholder, title)
    if (named === state) return null
    // docs/general/directed graph.md (user 2026-12-20): *"a task's priority value is 0 if created not as a child of
    // another task"* — its row holds 0 in every column, and the trees beside it keep their shares.
    val after = named.cells[placeholder]?.let { c -> named.copy(cells = named.cells + (placeholder to c.copy(priorityWeights = c.priorityWeights.map { 0.0 }))) } ?: named
    return TreeMutationDelta(before = state.captureTree(), after = after.captureTree(), label = "New task")
}

/**
 * [SchedulerIntent.AddTaskPath]: [taskId] assigned to the bottom placeholder of the parent's list, then named there
 * so the list gets its new placeholder — Change Task's own two steps. A parent with no list yet is given one first
 * (its title set again on one of its cells, which is what mints a sub-list).
 */
private fun addTaskPathDelta(state: SchedulerState, taskId: TaskId, parentTaskId: TaskId?): Delta? {
    if (state.editSession != null) return null
    val working = applyAddTaskPath(state, taskId, parentTaskId) ?: return null
    return TreeMutationDelta(before = state.captureTree(), after = working.captureTree(), label = "Add path")
}

/**
 * [SchedulerIntent.AddTasksPath]: [applyAddTaskPath] for each task in turn, on the tree the previous one left, as ONE
 * delta. A task the rule refuses is skipped; null when none of them could go.
 */
private fun addTasksPathDelta(state: SchedulerState, taskIds: List<TaskId>, parentTaskId: TaskId?): Delta? {
    if (state.editSession != null) return null
    var working = state
    for (taskId in taskIds.distinct()) applyAddTaskPath(working, taskId, parentTaskId)?.let { working = it }
    if (working === state) return null
    return TreeMutationDelta(before = state.captureTree(), after = working.captureTree(), label = "Add path")
}

/**
 * [taskId]'s sub-list, minted where no cell of it can: `<task>/children` with its placeholder, owned by no cell — the task
 * stands in no tree ([SchedulerDomain.ownerOfCelllessSubList]).
 */
private fun withCelllessSubList(state: SchedulerState, taskId: TaskId): SchedulerState {
    val task = state.tasks[taskId] ?: return state
    if (task.childListId != null) return state
    val subListId = CellListId(taskId.value + SchedulerDomain.SUB_LIST_SUFFIX)
    val (placeholderId, working) = state.allocateCellId(subListId)
    return working.copy(
        cells = working.cells + (placeholderId to Cell(id = placeholderId, parentListId = subListId, taskId = null)),
        lists = working.lists + (subListId to CellList(id = subListId, parentCellId = null, cellIds = listOf(placeholderId))),
        tasks = working.tasks + (taskId to task.copy(childListId = subListId)),
    )
}

/** [taskId] put at the bottom of [parentTaskId]'s list (null = the top level), or null where the rule refuses it. */
private fun applyAddTaskPath(state: SchedulerState, taskId: TaskId, parentTaskId: TaskId?, force: Boolean = false): SchedulerState? {
    val task = state.tasks[taskId]?.takeIf { it.title.isNotEmpty() } ?: return null
    var working = state
    if (parentTaskId != null) {
        val parent = working.tasks[parentTaskId]?.takeIf { it.title.isNotEmpty() } ?: return null
        if (parent.childListId == null) {
            val parentCell = TaskPathsDomain.occurrences(working, parentTaskId).firstOrNull()?.cellId
            working =
                if (parentCell != null) {
                    applySetCellTitle(working, parentCell, parent.title, forceTaskId = parentTaskId)
                } else {
                    // User rule 2026-11-13: a parent in no tree stays in none — its sub-list is owned by no cell, read off
                    // its id ([SchedulerDomain.parentTaskIdOfList]), and kept as a detached parent's once it holds the child.
                    withCelllessSubList(working, parentTaskId)
                }
        }
    }
    val listId =
        if (parentTaskId == null) working.rootListId else working.tasks[parentTaskId]?.childListId ?: return null
    val placeholder = TaskPathsDomain.placeholderOf(working, listId) ?: return null
    if (!force && !SchedulerDomain.canAssignTaskId(working, placeholder, taskId)) return null
    working = applyAssignTaskId(working, placeholder, taskId)
    return sharedOnArrival(applySetCellTitle(working, placeholder, task.title, forceTaskId = taskId), listOf(placeholder))
}

/**
 * [SchedulerIntent.RemoveTaskPath]: the cell unbound and cleaned away like an emptied one — but only that cell: the
 * task keeps its title (a blank title would delete it everywhere). The task's sub-list, when this cell is the one it
 * names as its parent, is handed to another of the task's cells, so every reading of "this list's parent" still
 * finds the task.
 */
private fun removeTaskPathDelta(state: SchedulerState, cellId: CellId, force: Boolean = false): Delta? {
    if (state.editSession != null) return null
    val cell = state.cells[cellId] ?: return null
    val taskId = cell.taskId ?: return null
    // Every place the task stands — under a task in no tree too (user rule 2026-11-13, [TaskPathsDomain.places]).
    val places = TaskPathsDomain.places(state, taskId).map { it.first }
    if (cellId !in places || (places.size < 2 && !force)) return null
    val task = state.tasks.getValue(taskId)
    val cells = state.cells.toMutableMap()
    cells[cellId] = cell.copy(taskId = null)
    val tasks = state.tasks.toMutableMap()
    tasks[taskId] = task.copy(occurrences = task.occurrences - cellId)
    val lists = state.lists.toMutableMap()
    task.childListId?.let { childListId ->
        val childList = lists[childListId]
        if (childList != null && childList.parentCellId == cellId) {
            // None for a last place taken out only to be shown ([lastPathRefusal]): the sub-list then hangs from no cell.
            val heir = places.firstOrNull { it != cellId }
            lists[childListId] = childList.copy(parentCellId = heir)
        }
    }
    val unbound = state.copy(cells = cells, tasks = tasks, lists = lists)
    val cleaned = evaluatePostEditCleanup(unbound)
    val selectionAfter = adjustSelectionAfterRemovedCells(beforeCleanup = unbound, afterCleanup = cleaned, selection = state.selection)
    return EmptyCellsDelta(
        treeBefore = state.captureTree(),
        treeAfter = cleaned.captureTree(),
        selectionBefore = state.selection,
        selectionAfter = selectionAfter,
        label = "Remove path",
    )
}

/** Wraps a priority-table mutation as an undoable [TreeMutationDelta] (PRD §6). */
/** [SchedulerIntent.CreatePathlessTask]: a task under a fresh id, in no list — no cell, no path, no parent. */
private fun applyCreatePathlessTask(state: SchedulerState, title: String): SchedulerState {
    val (id, allocated) = state.allocateTaskId()
    // User 2026-12-01: a new task is given the categories of its default configuration ([TaskNaming.newTaskCategories]).
    val tasks = allocated.tasks + (id to Task(id = id, title = title, categoryIds = org.example.project.scheduler.domain.TaskNaming.newTaskCategories(state)))
    return allocated.copy(tasks = tasks, titleToTaskIds = SchedulerDomain.addTitleMapping(allocated.titleToTaskIds, title, id))
}

private fun priorityTreeDelta(
    state: SchedulerState,
    label: String = "Tree change",
    mutate: (SchedulerState) -> SchedulerState,
): Delta = treeChangeDelta(state, mutate(state), label)

/**
 * PRD §5: the default value of a weight field by column — the first column's fields default to 1,
 * every added column's fields default to 0. Used to fill gaps when a value vector is shorter than
 * the list's column count.
 */
private fun defaultWeightAt(column: Int): Double = if (column == 0) 1.0 else 0.0

/**
 * PRD §5 the weight table's **default row**, read to this list's column count and ready to be edited.
 * [SchedulerDomain.defaultWeightRow] is the one place the row is read, so the table that draws it and the
 * seeding below can never disagree about what it says.
 */
private fun defaultWeightRow(list: CellList): MutableList<Double> =
    SchedulerDomain.defaultWeightRow(list).toMutableList()

/** Pad [weights] to at least [size] entries, filling missing columns with their default. */
private fun normalizedWeights(weights: List<Double>, size: Int): MutableList<Double> =
    MutableList(maxOf(size, weights.size)) { weights.getOrElse(it) { defaultWeightAt(it) } }

private fun applySetPriorityWeight(
    state: SchedulerState,
    cellId: CellId,
    column: Int,
    value: Double,
): SchedulerState {
    if (column < 0) return state
    val cell = state.cells[cellId] ?: return state
    // PRD §5: cell values span 0..infinity.
    val clamped = value.coerceAtLeast(0.0)
    val weights = normalizedWeights(cell.priorityWeights, column + 1)
    if (weights[column] == clamped) return state
    weights[column] = clamped
    return state.copy(cells = state.cells + (cellId to cell.copy(priorityWeights = weights)))
}

/** The look-aways the app conducted and recorded ([TaskPanel.conductedBreak]) — breaks every record banking cuts out. */
private fun conductedBreaksOf(state: SchedulerState): List<TaskPanel> = state.panels.filter { it.conductedBreak }

/**
 * PRD §9/§12: every stretch an on-screen task must NOT bank a record over: what the user DREW
 * ([SchedulerDomain.assertedNoScreenRanges]: a period that is or carries "No screen", or a computer-layer period
 * overlapping a phone-layer one), and where the modes left no "exhausting the eyes"
 * ([org.example.project.scheduler.domain.FrozenScreenBreaks.withoutEyesUpTo]: no device unlocked, by default). One not known
 * yet when the work is banked — another device's — takes it out afterwards
 * ([SchedulerIntent.RemoveWorkTheModesRefused]). What the user's rules put there WITH a run
 * ([SchedulerDomain.isBroughtByRules]) says nothing against that run's work.
 */
private fun noScreenRangesFor(
    state: SchedulerState,
    nowMillis: Long,
): List<TaskTimeRange> {
    return SchedulerDomain.mergeOccupied(
        SchedulerDomain.assertedNoScreenRanges(state.panels.filterNot(SchedulerDomain::isBroughtByRules), state.periodKindConfig) +
            SchedulerReducer.frozenScreenBreaks()?.withoutEyesUpTo(nowMillis).orEmpty(),
    )
}

/**
 * Where the night and the hour before it stand, by kind: *"sleep" → no task* and *task T → no "relaxing without screen"* keep the
 * tasks out by themselves, the record like the plan. Not the kinds the user's rules put [SchedulerDomain.isBroughtByRules] with a run.
 */
private fun nightsOf(state: SchedulerState): Map<String, List<TaskTimeRange>> =
    SchedulerDomain.statedKindRegions(state.panels.filterNot(SchedulerDomain::isBroughtByRules), state.periodKindConfig)
        .filterKeys { it == PeriodKinds.SLEEP || it == PeriodKinds.BEFORE_BED }

/** Whether the user's rules put [taskId] in "no screen", or it with the task: its work is done without one, whatever its own setting. */
private fun doneWithoutScreen(state: SchedulerState, taskId: TaskId): Boolean =
    org.example.project.scheduler.domain.UserRules.periodsOfTasks(state).somewhere[taskId]?.contains(PeriodKinds.NO_SCREEN) == true

/**
 * PRD §9 the frequent tick: advance the schedule to [nowMillis] without refilling. Any non-pinned
 * auto panel that has fully elapsed (`end ≤ now`) is recorded as a completed period and dropped; the
 * in-progress auto panel covering `now` whose task was deleted or gained a child task is cut at `now`,
 * recorded, and dropped (PRD §9). The task record lives outside the Undo/Redo history, so this is a
 * non-undoable side effect; it returns the same instance when nothing changed. Future panels are left
 * untouched (the §9 refill, [reduceRefreshSchedule], regenerates them).
 */
private fun advanceSchedule(
    state: SchedulerState,
    nowMillis: Long,
): SchedulerState {
    var tasks = state.tasks
    // PRD §9/§12: an elapsed span covered by a no-screen period banks NO record for an on-screen task —
    // the app must not assume the on-screen work happened, so the period reads as past inactivity (the
    // no-screen panel stays on the calendar; the task is still owed that work).
    val noScreenRanges = noScreenRangesFor(state, nowMillis)
    val nights = nightsOf(state)
    val conducted = conductedBreaksOf(state)
    // PRD §7 "Switch task": the standing refusal is SPENT as soon as some other task's work is actually
    // banked past the instant it was made — that is what "the plan started something else" means, and it is
    // exactly the predicate [SchedulerDomain.liveForcedSwitchTask] reads off the past, applied incrementally
    // here so the marker cannot linger in the persisted payload once it has been honoured.
    val switch = state.forcedSwitch
    var switchSpent = false
    // PRD §13 "start this task now": the standing request is spent by exactly the same event, for the mirror
    // reason — once another task's work is banked past the instant it was made, the plan has moved on from the
    // task that was asked for, so the request has been answered ([SchedulerDomain.liveForcedStartTask]).
    val start = state.forcedStart
    var startSpent = false
    fun bank(taskId: TaskId?, startMillis: Long, endMillis: Long) {
        if (switch != null && taskId != null && taskId != switch.taskId && endMillis > switch.atMillis && TaskLanes.inTheSameLane(state, taskId, switch.taskId)) {
            switchSpent = true
        }
        if (start != null && taskId != null && taskId != start.taskId && endMillis > start.atMillis && TaskLanes.inTheSameLane(state, taskId, start.taskId)) {
            startSpent = true
        }
        val outside = if (taskId != null && doneWithoutScreen(state, taskId)) emptyList() else noScreenRanges
        // (a kind the user's rules ask for with this task does not turn it away)
        val asked = if (nights.isEmpty()) emptySet() else taskId?.let { org.example.project.scheduler.domain.UserRules.periodsOfTasks(state).somewhere[it] }.orEmpty()
        tasks = appendRecordOutsideNoScreen(tasks, outside, taskId, startMillis, endMillis, state.periodKindConfig, conducted, nights.filterKeys { it !in asked })
    }
    val remaining = ArrayList<TaskPanel>(state.panels.size)
    var changed = false
    // **A run of one task is banked once, when the RUN has ended — not once per set of rules it was laid by.** The
    // scheduler returns its rules in stages (the ten
    // definitive seconds, then each extension), so one uninterrupted run of a task is several plan panels end to end;
    // banking each as it elapsed wrote the task's record — a row the server is sent — ten seconds after every run
    // from scratch. An elapsed plan panel the same task's next panel continues exactly is carried by that one instead.
    val carried = HashMap<String, Long>()
    val startsAt = HashMap<Pair<TaskId, Long>, TaskPanel>()
    for (panel in state.panels) {
        val task = panel.taskId
        if (task != null && panel.auto && !panel.pinned) startsAt[task to panel.startEpochMillis] = panel
    }
    for (source in state.panels) {
        val panel = carried.remove(source.id)?.let { source.copy(startEpochMillis = it) } ?: source
        if (panel.pinned || !panel.auto) {
            remaining += panel
            continue
        }
        if (panel !== source) changed = true
        if (panel.endEpochMillis <= nowMillis) {
            val next = panel.taskId?.let { startsAt[it to panel.endEpochMillis] }
            // Only forward in the list: the one that carries it is reduced after it.
            if (next != null && next !== source && state.panels.indexOf(next) > state.panels.indexOf(source)) {
                carried[next.id] = panel.startEpochMillis
                changed = true
                continue
            }
        }
        // A panel's task is schedulable only while it is still a leaf task present in the tree — or one its set of
        // tasks keeps worth time with no path (2026-10-03); a task deleted from the tree (or one that gained a
        // child) is no longer scheduled.
        val schedulable =
            panel.taskId != null &&
                SchedulerDomain.isInTreeOrFulfils(state, panel.taskId) &&
                SchedulerDomain.isLeafTask(state, panel.taskId)
        when {
            // Elapsed auto panel → record [start, end] as completed work, drop the panel.
            panel.endEpochMillis <= nowMillis -> {
                bank(panel.taskId, panel.startEpochMillis, panel.endEpochMillis)
                changed = true
            }
            // In-progress auto panel covering `now`: keep it unless its task is no longer schedulable
            // (deleted from the tree or gained a child) — then cut at `now`, record, and drop it.
            panel.startEpochMillis <= nowMillis -> {
                if (schedulable) {
                    remaining += panel
                } else {
                    bank(panel.taskId, panel.startEpochMillis, nowMillis)
                    changed = true
                }
            }
            // Future auto panel: keep it only while its task is still schedulable. A task removed from
            // the tree must not linger in the automatic schedule (PRD §9) — its tentative future panels
            // are dropped (no work done yet, so nothing to record). Without this they would persist
            // whenever no refill runs (e.g. auto-scheduling off, PRD §7), still showing the removed task.
            else -> {
                if (schedulable) remaining += panel else changed = true
            }
        }
    }
    if (!changed && !switchSpent && !startSpent) return state
    val advanced =
        state.copy(
            tasks = tasks,
            panels = remaining,
            forcedSwitch = if (switchSpent) null else state.forcedSwitch,
            forcedStart = if (startSpent) null else state.forcedStart,
        )
    return advanced
}

/**
 * PRD §9/§12: append a worked `[start, end]` period to [taskId]'s record, minus any part covered by a
 * no-screen period when the task is on-screen — the app assumes nothing happened on screen there, so
 * that part reads as past inactivity instead of completed work. An off-screen task (allowed inside a
 * no-screen period) banks the whole span.
 *
 * `docs/scheduler/scheduler requirements.md`: the three dynamic periods are of the kind "no task allowed", so a task is
 * never recorded as having run inside one the line has banked ([SchedulerReducer.frozenScreenBreaks]) — unless it
 * was given a resilience to that kind. The record is what happened, and the banked break is too: without this a plan
 * built around another placement of the breaks (a plan made by an earlier build, or before the environment moved)
 * banked its work straight across a break the calendar then drew over it.
 */
private fun appendRecordOutsideNoScreen(
    tasks: Map<TaskId, Task>,
    noScreenRanges: List<TaskTimeRange>,
    taskId: TaskId?,
    startMillis: Long,
    endMillis: Long,
    config: PeriodKindConfig,
    // The look-aways the app CONDUCTED ([conductedBreaksOf]): breaks too, recorded as periods rather than banked.
    conductedBreaks: List<TaskPanel> = emptyList(),
    /** [nightsOf]. */
    nights: Map<String, List<TaskTimeRange>> = emptyMap(),
): Map<TaskId, Task> {
    if (taskId == null || endMillis <= startMillis) return tasks
    val task = tasks[taskId]
    val onScreen = task?.onScreen ?: true
    // The breaks that turn THIS task away (`SchedulerDomain.periodRefuses`): the banked
    // ones and the conducted ones alike — a conducted look-away left out let work be recorded through it (2026-10-03).
    val breaks =
        SchedulerReducer.frozenScreenBreaks()?.breaks.orEmpty()
            .filter { it.endMillis > startMillis && it.startMillis < endMillis }
            .flatMap { SchedulerDomain.breakRefusedRanges(it, task, config) } +
            conductedBreaks
                .filter { it.endEpochMillis > startMillis && it.startEpochMillis < endMillis }
                .flatMap { SchedulerDomain.breakRefusedRanges(it, task, config) }
    // (mode "inactivity" lets nothing be at the chip)
    val asleep = nights.filterKeys { SchedulerDomain.periodRefuses(task, it, config) }.values.flatten()
    val excluded = (if (onScreen) noScreenRanges else emptyList()) + breaks + asleep + SchedulerReducer.frozenScreenBreaks()?.withoutTaskUpTo(endMillis).orEmpty()
    if (excluded.isEmpty()) return appendRecordMap(tasks, taskId, startMillis, endMillis)
    var out = tasks
    for (piece in SchedulerDomain.subtractRegions(listOf(TaskTimeRange(startMillis, endMillis)), SchedulerDomain.mergeOccupied(excluded))) {
        out = appendRecordMap(out, taskId, piece.startEpochMillis, piece.endEpochMillis)
    }
    return out
}

/**
 * Prefix that marks a schedule-DERIVED "Sleep" panel ([SchedulerDomain.sleepPanels] ids are `sleep/{day}`),
 * which the fill regenerates every run. A MATERIALIZED past-sleep panel gets an allocated numeric id instead,
 * so the two are told apart: the fill keeps the materialized ones and re-derives the rest.
 */
private const val DERIVED_SLEEP_ID_PREFIX = "sleep/"

/**
 * Sleep/Work toggle (PRD §17). Turning the toggle **on** stamps [SchedulerState.sleepingSinceMillis] with the
 * current instant (the calendar then draws a live "Sleep" band growing to the now-line). Turning it **off**
 * (or the wake instant lapsing, both routed here as `null`) finalizes the elapsed `[sleepingSince, now]` span
 * as a persisted past "Sleep" panel and clears the session — so past sleep is a recorded fact, not a
 * projection. Persisted; not undoable; the materialized panel rides the next authoritative push, never a push
 * on its own.
 */
private fun reduceSetSleepMode(state: SchedulerState, sleepingUntilMillis: Long?): SchedulerState {
    // Same target (re-press while sleeping, or already working): nothing to do.
    if (state.sleepingUntilMillis == sleepingUntilMillis) return state
    if (sleepingUntilMillis != null) {
        // Turning on (or re-targeting the wake instant): stamp the session start only when starting a fresh
        // session; a re-target keeps the original start so the live band spans the whole session.
        val since = state.sleepingSinceMillis ?: SchedulerReducer.clock.nowMillis()
        return state.copy(sleepingUntilMillis = sleepingUntilMillis, sleepingSinceMillis = since)
    }
    // Turning off: finalize the sleep session (if any) as a past "Sleep" panel, then clear it.
    val since = state.sleepingSinceMillis
    val cleared = state.copy(sleepingUntilMillis = null, sleepingSinceMillis = null)
    if (since == null) return cleared
    return materializePastSleep(cleared, listOf(TaskTimeRange(since, SchedulerReducer.clock.nowMillis())))
}

/**
 * PRD §9/§17 past sleep: materialize [pieces] — elapsed spans a scheduled sleep window turned out to be a
 * no-screen/inactive period, or a completed Sleep-toggle session — as persisted "Sleep" panels. A sleep
 * session is a fact the USER asserted with the Sleep/Work toggle, which is why this one survives where the
 * inactivity equivalent did not: spans an existing MATERIALIZED Sleep panel already covers are skipped and
 * sub-minute slivers dropped; schedule-derived `sleep/{day}` panels (regenerated by the fill) are NOT used
 * for dedup, so a still-projected window never suppresses recording the past that slid behind the now-line.
 * Outside Undo/Redo; never a syncable change on its own.
 */
private fun materializePastSleep(
    state: SchedulerState,
    pieces: List<TaskTimeRange>,
): SchedulerState {
    val real = pieces.filter { it.endEpochMillis > it.startEpochMillis }
    if (real.isEmpty()) return state
    val existing =
        state.panels
            .filter { it.sleep && !it.id.startsWith(DERIVED_SLEEP_ID_PREFIX) }
            .map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
    val fresh =
        SchedulerDomain.subtractRegions(SchedulerDomain.mergeOccupied(real), existing)
            .filter { it.endEpochMillis - it.startEpochMillis >= SchedulerDomain.MIN_MANUAL_ENTRY_MILLIS }
    if (fresh.isEmpty()) return state
    var out = state
    val added = ArrayList<TaskPanel>(fresh.size)
    for (piece in fresh) {
        val (panelId, allocated) = out.allocatePanelId()
        out = allocated
        added +=
            TaskPanel(
                id = panelId,
                taskId = null,
                title = "Sleep",
                startEpochMillis = piece.startEpochMillis,
                endEpochMillis = piece.endEpochMillis,
                sleep = true,
            )
    }
    return out.copy(panels = out.panels + added)
}

/** Appends a `[start, end]` period to [taskId]'s record in a task map (PRD §8; outside Undo/Redo). */
private fun appendRecordMap(
    tasks: Map<TaskId, Task>,
    taskId: TaskId?,
    startMillis: Long,
    endMillis: Long,
): Map<TaskId, Task> {
    if (taskId == null || endMillis <= startMillis) return tasks
    val task = tasks[taskId] ?: return tasks
    return tasks + (taskId to task.copy(record = task.record + TaskTimeRange(startMillis, endMillis)))
}

private fun applySetTaskMinimumTime(
    state: SchedulerState,
    taskId: TaskId,
    minutes: Int,
): SchedulerState {
    val task = state.tasks[taskId] ?: return state
    // PRD §10: minimum time can't be negative.
    val clamped = minutes.coerceAtLeast(0)
    if (task.minimumMinutes == clamped) return state
    return state.copy(tasks = state.tasks + (taskId to task.copy(minimumMinutes = clamped)))
}

/**
 * `side-dev/README.md` § *Restrictive Period*: set [taskId]'s resilience to [kind]. The value is clamped into
 * `[0, 1]` and an override equal to the kind's own default is REMOVED rather than written
 * ([Task.withResilience]) — so an untouched kind stays absent and a task never carries a value the rules
 * would refuse.
 */
private fun applySetTaskResilience(
    state: SchedulerState,
    taskId: TaskId,
    kind: String,
    value: Double,
): SchedulerState {
    val task = state.tasks[taskId] ?: return state
    val normalized = PeriodKinds.normalize(kind)
    if (normalized.isEmpty()) return state
    val next = task.withResilience(normalized, value)
    if (next == task) return state
    return state.copy(tasks = state.tasks + (taskId to next))
}

/**
 * PRD §15: record the 20 s break a "Look away now" press puts on the line, on [press, press + 20 s] — at the press.
 *
 * It is a period of [PeriodKinds.INACTIVITY] like any other, and it is marked [TaskPanel.conductedBreak] so the
 * recurrence bars know it was one of the THREE — no anchor, no cadence arithmetic, no special case, but not
 * nothing either: the README's first bar keys on a dynamic restrictive *period* ("no 20 s period in the next
 * 20 minutes") where the other two key on a rest *stretch*, and twenty seconds is far too short to be one of
 * those. Without the mark a look-away the user had just sat through barred nothing at all. Its exact span is
 * kept (a 20-second look-away is 20 seconds, not the minute a hand-drawn entry is rounded up
 * to): this is a recorded fact, not something the user is drawing.
 *
 * Outside the Undo/Redo history, like every write to the record; idempotent, so a replayed dispatch cannot
 * stack two periods over one break.
 */
private fun reduceRecordConductedBreak(
    state: SchedulerState,
    intent: SchedulerIntent.RecordConductedBreak,
): SchedulerState {
    if (intent.endEpochMillis <= intent.startEpochMillis) return state
    val already =
        state.panels.any {
            it.inactivity &&
                it.startEpochMillis == intent.startEpochMillis &&
                it.endEpochMillis == intent.endEpochMillis
        }
    if (already) return state
    // A newer press wins over the one it interrupts: two 20 s breaks that overlap or touch would be one stretch longer
    // than 20 s, which "a 20s break lasts 20 seconds" forbids — so the older one gives way, whole.
    val superseded =
        state.panels.filter {
            it.conductedBreak && it.startEpochMillis < intent.startEpochMillis && it.endEpochMillis >= intent.startEpochMillis
        }.map { it.id }.toSet()
    val base = if (superseded.isEmpty()) state else state.copy(panels = state.panels.filterNot { it.id in superseded })
    val (panelId, allocated) = base.allocatePanelId()
    val period: TaskPanel =
        TaskPanel(
            id = panelId,
            taskId = null,
            title = intent.title,
            startEpochMillis = intent.startEpochMillis,
            endEpochMillis = intent.endEpochMillis,
            inactivity = true,
            // The automatic look-away's own kind (user rule 2026-10-03): it allows no task, and the calendar lays
            // its "no screen" where it is drawn. It was `inactivity`, which carries nothing — a task's work was
            // recorded straight through it and no layer was drawn over it.
            periodKind = PeriodKinds.BREAK_20S,
            // What makes it one of the THREE and not a 20-second inactivity span the user drew: the README's
            // first bar is "after any dynamic restrictive period, no 20 s period in the next 20 minutes", and
            // this is the only thing on the panel that says this period was one of them.
            conductedBreak = true,
        )
    val recorded = allocated.copy(panels = allocated.panels + period)
    // Work recorded over it is cut out, by the same reading every later banking makes. Recorded at the press, the
    // break is ahead of the line: nothing is banked there yet, and nothing behind the line is touched.
    return SchedulerDomain.withWorkOutOfBreaks(recorded, listOf(period))
}

/**
 * Which of [taskIds] [SchedulerIntent.SetPeriodResilience] actually has to move: the tasks that exist and are
 * not already at [value] for [kind]. An empty answer is what keeps a no-op bulk write out of the history.
 */
private fun periodResilienceTargets(
    state: SchedulerState,
    taskIds: List<TaskId>,
    kind: String,
    value: Double,
): List<TaskId> {
    if (kind.isEmpty()) return emptyList()
    return taskIds.distinct().filter { id ->
        val task = state.tasks[id]
        task != null && task.resilienceFor(kind) != value
    }
}

// ----- PRD §5 categories -----------------------------------------------------------------------

/*
 * How a category divides between the two kinds of write, and why: it is the SAME split the restrictive
 * periods already make (`AddPeriodKind` / `SetTaskResilience`), so there is one rule and not two.
 *
 *  - **The account's category list and its rules are not Undo/Redo units.** Defining a label, renaming it,
 *    saying what it is worth — like defining a kind of period, these are settings of the account. What they
 *    change about the schedule they change through the tree, which is undoable in its own right.
 *  - **A task carrying a category IS a tree edit**, so it is an ordinary content unit, exactly as the
 *    resilience the task is given to a kind is.
 *  - **The weights a rule moves are in no unit at all.** They are re-established after every intent from the
 *    rules themselves ([CategoryRules.settle]), so undoing to an older tree simply settles again — recording
 *    the adjustment would be recording something the state already implies (docs/invariants/persistence.md § *State*).
 */

/**
 * PRD §5: give [taskId] the categories named by [titles], minting the ones the account has not got. The
 * clipboard's route in, and the same create-or-attach the row's naming field takes — never a second rule
 * about what a category name means.
 */
private fun attachCategoriesByTitle(
    state: SchedulerState,
    taskId: TaskId,
    titles: List<String>,
): SchedulerState {
    var working = state
    for (raw in titles) {
        val title = raw.trim()
        if (title.isEmpty()) continue
        val existing = working.categories.firstOrNull { it.title.equals(title, ignoreCase = true) }
        val id =
            existing?.id ?: working.allocateCategoryId().let { (newId, allocated) ->
                working = allocated.copy(categories = allocated.categories + Category(newId, title))
                newId
            }
        working = applyAttachTaskCategory(working, taskId, id)
    }
    return working
}

private fun applyAttachTaskCategory(
    state: SchedulerState,
    taskId: TaskId,
    categoryId: CategoryId,
): SchedulerState {
    val task = state.tasks[taskId] ?: return state
    if (categoryId in task.categoryIds) return state
    // A task cell category is given to one occurrence, never to a task (user rule 2026-10-03).
    if (state.categoryById(categoryId)?.kind == org.example.project.scheduler.model.CategoryKind.TaskCell) return state
    return state.copy(tasks = state.tasks + (taskId to task.copy(categoryIds = task.categoryIds + categoryId)))
}

/** The bin on a drop-down row: the task stops carrying the category; the category itself is untouched. */
private fun applyRemoveTaskCategory(
    state: SchedulerState,
    taskId: TaskId,
    categoryId: CategoryId,
): SchedulerState {
    val task = state.tasks[taskId] ?: return state
    if (categoryId !in task.categoryIds) return state
    return state.copy(tasks = state.tasks + (taskId to task.copy(categoryIds = task.categoryIds - categoryId)))
}

/**
 * PRD §5/§7: mint a category nothing carries yet — the categories window's naming field.
 *
 * The create half of [SchedulerReducer.reduceAddTaskCategory] with nothing to attach it to. A title an
 * existing category already carries is left alone rather than minted a second time: the account is a SET of
 * named objects, and two of them under one spelling is what the id exists to prevent. No history unit —
 * defining a category is an account setting, and no priority has moved.
 */
private fun reduceCreateCategory(state: SchedulerState, titleRaw: String): SchedulerState {
    val title = titleRaw.trim()
    if (title.isEmpty()) return state
    if (state.categories.any { it.title.equals(title, ignoreCase = true) }) return state
    val (id, allocated) = state.allocateCategoryId()
    return allocated.copy(categories = allocated.categories + Category(id = id, title = title))
}

/**
 * PRD §5: rename a category. Everything names it by id — the tasks carrying it and its own rules — so this
 * writes one string and reaches all of them, which is exactly what makes a category an object rather than a
 * word repeated on twenty tasks. A blank name is refused: the blank title deletes a *task*, and a category is
 * deleted by its window's own button, which also takes its rules.
 */
private fun reduceRenameCategory(
    state: SchedulerState,
    categoryId: CategoryId,
    titleRaw: String,
): SchedulerState {
    val title = titleRaw.trim()
    if (title.isEmpty()) return state
    val category = state.categoryById(categoryId) ?: return state
    if (category.title == title) return state
    return state.copy(
        categories = state.categories.map { if (it.id == categoryId) it.copy(title = title) else it },
    )
}

/**
 * PRD §5: delete a category — its rules with it, and the id off every task carrying it. The one place a
 * category is deleted, as the period edit window is the one place a period is: both are the one place their
 * object is an object. An id left on a task would silently re-attach it if a later category were minted under
 * that id, which is also why ids are never reused.
 */
private fun reduceDeleteCategory(state: SchedulerState, categoryId: CategoryId): SchedulerState {
    if (state.categoryById(categoryId) == null) return state
    return state.copy(
        categories = state.categories.filterNot { it.id == categoryId },
        tasks = state.tasks.mapValues { (_, t) ->
            if (categoryId in t.categoryIds) t.copy(categoryIds = t.categoryIds - categoryId) else t
        },
        cells =
            if (state.cells.values.none { categoryId in it.categoryIds }) state.cells
            else state.cells.mapValues { (_, c) -> if (categoryId in c.categoryIds) c.copy(categoryIds = c.categoryIds - categoryId) else c },
    )
}

/**
 * PRD §5: set a category rule — relative to [relativeToCellId] (every carrier under it) when [distance] is null, to
 * the task cell [distance] levels above each carrier otherwise ([CategoryRule]). At most one task cell rule per
 * relative-to SUB-LIST (two cells of one mirrored task show one, [CategoryRules.scopeKey]) and one parent distance rule
 * per distance, so the existing one is REPLACED.
 *
 * Nothing is enforced here: [SchedulerReducer.reduce] settles every rule after every intent
 * ([CategoryRules.settle]), so a rule that cannot be held refuses this write along with everything else it would have
 * dragged with it — the invariant lives in one place, not two.
 */
private fun reduceSetCategoryRule(
    state: SchedulerState,
    categoryId: CategoryId,
    relativeToCellIdRaw: CellId?,
    distance: Int?,
    shareRaw: Double,
): SchedulerState {
    val category = state.categoryById(categoryId) ?: return state
    if (!shareRaw.isFinite() || (distance != null && distance < 1)) return state
    // A parent distance rule names no cell: the distance alone says what it is relative to.
    val relativeToCellId = if (distance == null) relativeToCellIdRaw else null
    val share = shareRaw.coerceIn(0.0, 1.0)
    if (category.ruleAt(relativeToCellId, distance)?.share == share) return state
    val key = CategoryRules.ruleKey(state, relativeToCellId, distance)
    return state.copy(
        categories = state.categories.map { c ->
            if (c.id != categoryId) {
                c
            } else {
                c.copy(
                    rules = c.rules.filterNot { CategoryRules.ruleKey(state, it.relativeToCellId, it.distance) == key } +
                        CategoryRule(relativeToCellId = relativeToCellId, distance = distance, share = share),
                )
            }
        },
    )
}

/** The bin on a rule row: the category stops making that claim. */
private fun reduceRemoveCategoryRule(
    state: SchedulerState,
    categoryId: CategoryId,
    relativeToCellId: CellId?,
    distance: Int?,
): SchedulerState {
    val category = state.categoryById(categoryId) ?: return state
    if (category.ruleAt(relativeToCellId, distance) == null) return state
    return state.copy(
        categories = state.categories.map { c ->
            if (c.id != categoryId) c
            else c.copy(rules = c.rules.filterNot { it.relativeToCellId == relativeToCellId && it.distance == distance })
        },
    )
}

/**
 * User rule 2026-10-03, [SchedulerIntent.SetCategoryKind]: switch what carries [categoryId], keeping what carried it —
 * a task id category's tasks hand it to each of their populated cells, a task cell category's cells to their task.
 */
private fun reduceSetCategoryKind(
    state: SchedulerState,
    categoryId: CategoryId,
    kind: org.example.project.scheduler.model.CategoryKind,
): SchedulerState {
    val category = state.categoryById(categoryId) ?: return state
    if (category.kind == kind) return state
    val switched = state.copy(categories = state.categories.map { if (it.id == categoryId) it.copy(kind = kind) else it })
    return when (kind) {
        org.example.project.scheduler.model.CategoryKind.TaskCell -> {
            val carriers = state.tasks.values.filter { categoryId in it.categoryIds }.mapTo(HashSet()) { it.id }
            if (carriers.isEmpty()) return switched
            switched.copy(
                tasks = state.tasks.mapValues { (_, t) -> if (t.id in carriers) t.copy(categoryIds = t.categoryIds - categoryId) else t },
                cells = state.cells.mapValues { (id, c) ->
                    if (c.taskId in carriers && SchedulerDomain.isPopulatedCell(state, id) && categoryId !in c.categoryIds) {
                        c.copy(categoryIds = c.categoryIds + categoryId)
                    } else {
                        c
                    }
                },
            )
        }
        org.example.project.scheduler.model.CategoryKind.TaskId -> {
            val carriers = state.cells.values.filter { categoryId in it.categoryIds }
            if (carriers.isEmpty()) return switched
            val tasks = carriers.mapNotNullTo(HashSet()) { it.taskId }
            switched.copy(
                cells = state.cells.mapValues { (_, c) -> if (categoryId in c.categoryIds) c.copy(categoryIds = c.categoryIds - categoryId) else c },
                tasks = state.tasks.mapValues { (_, t) ->
                    if (t.id in tasks && categoryId !in t.categoryIds) t.copy(categoryIds = t.categoryIds + categoryId) else t
                },
            )
        }
    }
}

/**
 * [SchedulerIntent.SetCellCategory] applied: [cellId] carries [categoryId] or not. Only a task cell category, only a
 * populated cell; the same instance back when nothing changes.
 */
internal fun applySetCellCategory(state: SchedulerState, cellId: CellId, categoryId: CategoryId, carried: Boolean): SchedulerState {
    val category = state.categoryById(categoryId) ?: return state
    if (category.kind != org.example.project.scheduler.model.CategoryKind.TaskCell) return state
    val cell = state.cells[cellId] ?: return state
    if (carried && !SchedulerDomain.isPopulatedCell(state, cellId)) return state
    if ((categoryId in cell.categoryIds) == carried) return state
    val ids = if (carried) cell.categoryIds + categoryId else cell.categoryIds - categoryId
    return state.copy(cells = state.cells + (cellId to cell.copy(categoryIds = ids)))
}

/**
 * `side-dev/README.md`: **the user defines a new kind of restrictive period.** Adding one is deliberately
 * cheap and total — a kind no task was ever told about is at that kind's own default
 * ([PeriodKinds.defaultResilience]), which for a user-defined kind is `0`, so nothing is written to a single
 * task here and the new period **turns everybody away** until its edit window hands somebody a value above
 * zero. That is why the account holds only the LIST of kinds.
 *
 * Authoritative + synced, and **not** an Undo/Redo unit — the same shape as the account's other settings
 * (`deepCopyMaxDepth`, the copy options). What *is* undoable is the resilience a task is then given, which
 * is an ordinary tree edit; defining the kind changes no schedule on its own, so there is nothing for Ctrl+Z
 * to put back. The two built-in kinds are always present and are never added to the list.
 */
private fun reduceAddPeriodKind(state: SchedulerState, kindRaw: String): SchedulerState {
    val kind = PeriodKinds.normalize(kindRaw)
    if (!PeriodKinds.isUserDefined(kind)) return state
    if (state.periodKinds.any { it.equals(kind, ignoreCase = true) }) return state
    // The period edit window: every kind wears a drawing, and a new one gets the drawing the fewest kinds
    // already wear, so it can be told apart from the others wherever they overlap. Stored rather than derived
    // from the kind's position in the list: removing another kind must not repaint this one.
    val config = state.periodKindConfig
    val worn = state.allPeriodKinds.groupingBy { config.drawing(it) }.eachCount()
    val drawing = PeriodDrawing.patterns.minBy { worn[it] ?: 0 }
    return state.copy(
        periodKinds = state.periodKinds + kind,
        periodKindStyles = state.periodKindStyles + (kind to PeriodKindStyle(drawing)),
    )
}

/**
 * The period edit window's combination rules. Each field keeps only the kinds the account holds, and the ids stay unique
 * (a second rule with an id already seen is dropped). The same list again is a no-op.
 */
private fun reduceSetPeriodCombinations(
    state: SchedulerState,
    combinations: List<org.example.project.scheduler.domain.PeriodCombination>,
): SchedulerState {
    val kinds = state.allPeriodKinds.toSet()
    fun keep(tokens: List<org.example.project.scheduler.domain.PeriodFormulaToken>) =
        tokens.map {
            if (it is org.example.project.scheduler.domain.PeriodFormulaToken.Kinds) {
                org.example.project.scheduler.domain.PeriodFormulaToken.Kinds(
                    it.kinds.map(PeriodKinds::normalize).filterTo(LinkedHashSet()) { k -> k in kinds },
                )
            } else {
                it
            }
        }
    val kept =
        combinations
            .map { rule -> rule.copy(condition = keep(rule.condition), then = keep(rule.then)) }
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id }
    if (kept == state.periodCombinations) return state
    return state.copy(periodCombinations = kept)
}

/**
 * The Search window's Reset of the default periods [kindsRaw]: their drawing overrides dropped, their combination
 * rules put back ([PeriodKinds.combinationsReset]), and what the eye breaks are for. A kind of the account's own, or one the account does not hold, is
 * ignored; a reset that changes nothing is a no-op.
 */
private fun reduceResetPeriodKinds(state: SchedulerState, kindsRaw: List<String>): SchedulerState {
    val kinds =
        kindsRaw.map(PeriodKinds::normalize)
            .filterTo(HashSet()) { it in state.allPeriodKinds && !PeriodKinds.isUserDefined(it) }
    if (kinds.isEmpty()) return state
    val styles = state.periodKindStyles - kinds
    val combinations = PeriodKinds.combinationsReset(state.periodCombinations, kinds)
    val eyes = kinds.any { it in PeriodKinds.BREAK_KINDS }
    val eyeGoals = state.eyeGoals.takeUnless { eyes }
    val blinkGoal = if (eyes) org.example.project.scheduler.model.BlinkGoal() else state.blinkGoal
    if (styles.size == state.periodKindStyles.size && combinations === state.periodCombinations && eyeGoals == state.eyeGoals && blinkGoal == state.blinkGoal) return state
    return state.copy(periodKindStyles = styles, periodCombinations = combinations, eyeGoals = eyeGoals, blinkGoal = blinkGoal)
}

/**
 * `"<base> copy"`, or `"<base> copy 2"`, `"… copy 3"`, … — the first [taken] does not hold (case aside): the name a
 * Duplicate gives where two things may not share one (a category, a kind of period).
 */
internal fun copyName(base: String, taken: Collection<String>): String =
    generateSequence(1) { it + 1 }
        .map { if (it == 1) "$base copy" else "$base copy $it" }
        .first { name -> taken.none { it.equals(name, ignoreCase = true) } }

/** [SchedulerIntent.DuplicateTasks] for one task, on the tree [state] is; [state] itself when it cannot be copied. */
private fun applyDuplicateTask(state: SchedulerState, taskId: TaskId): SchedulerState {
    val task = state.tasks[taskId]?.takeIf { it.title.isNotEmpty() } ?: return state
    val listId =
        SchedulerDomain.firstTaskOccurrence(state, taskId)?.cellId?.let { state.cells[it]?.parentListId } ?: state.rootListId
    val placeholder = TaskPathsDomain.placeholderOf(state, listId) ?: return state
    // An empty placeholder always mints a NEW task, whatever the title — a copy never attaches to the original.
    val named = applySetCellTitle(state, placeholder, task.title + " copy")
    val copyId = named.cells[placeholder]?.taskId?.takeIf { it != taskId } ?: return state
    val copy = named.tasks[copyId] ?: return state
    return named.copy(
        tasks = named.tasks + (
            copyId to copy.copy(
                minimumMinutes = task.minimumMinutes,
                scheduleUnit = task.scheduleUnit,
                resilience = task.resilience,
                categoryIds = task.categoryIds,
            )
        ),
    ).let {
        org.example.project.scheduler.domain.Associations.copied(
            it, org.example.project.scheduler.domain.SearchDomain.taskKey(taskId), org.example.project.scheduler.domain.SearchDomain.taskKey(copyId),
        )
    }
}

/** [SchedulerIntent.DuplicateCategory]. */
private fun reduceDuplicateCategory(state: SchedulerState, categoryId: CategoryId): SchedulerState {
    val original = state.categoryById(categoryId) ?: return state
    val title = copyName(original.title, state.categories.map { it.title })
    val (id, allocated) = state.allocateCategoryId()
    return allocated.copy(categories = allocated.categories + Category(id = id, title = title, rules = original.rules, kind = original.kind))
}

/** [SchedulerIntent.DuplicatePeriodKind]. */
private fun reduceDuplicatePeriodKind(state: SchedulerState, kindRaw: String): SchedulerState {
    val kind = PeriodKinds.normalize(kindRaw)
    if (kind !in state.allPeriodKinds) return state
    val name = PeriodKinds.normalize(copyName(kind, state.allPeriodKinds))
    if (!PeriodKinds.isUserDefined(name)) return state
    val taken = state.periodCombinations.mapTo(HashSet()) { it.id }
    fun freshId(): String = generateSequence(1) { it + 1 }.map { "combination-$it" }.first { it !in taken }.also { taken += it }
    fun renamed(tokens: List<org.example.project.scheduler.domain.PeriodFormulaToken>) =
        tokens.map { token ->
            if (token is org.example.project.scheduler.domain.PeriodFormulaToken.Kinds && kind in token.kinds) {
                org.example.project.scheduler.domain.PeriodFormulaToken.Kinds(token.kinds.mapTo(LinkedHashSet()) { if (it == kind) name else it })
            } else {
                token
            }
        }
    val copiedRules =
        state.periodCombinations
            .filter { kind in it.named }
            .map { rule -> rule.copy(id = freshId(), condition = renamed(rule.condition), then = renamed(rule.then)) }
    val default = PeriodKinds.defaultResilience(name)
    return state.copy(
        periodKinds = state.periodKinds + name,
        periodKindStyles = state.periodKindStyles + (name to state.periodKindConfig.style(kind)),
        periodCombinations = state.periodCombinations + copiedRules,
        tasks = state.tasks.mapValues { (_, task) ->
            val value = task.resilienceFor(kind)
            if (value == default) task else task.copy(resilience = task.resilience + (name to value))
        },
    )
}

/** The period edit window's drawing for [kindRaw]; the same drawing again is a no-op. */
private fun reduceSetPeriodDrawing(state: SchedulerState, kindRaw: String, drawing: PeriodDrawing): SchedulerState {
    val kind = PeriodKinds.normalize(kindRaw)
    if (kind !in state.allPeriodKinds) return state
    val current = state.periodKindConfig.style(kind)
    if (current.drawing == drawing) return state
    return state.withPeriodKindStyle(kind, current.copy(drawing = drawing))
}

/** How long before each period of [kindRaw] the user is told it is coming (user rule 2026-10-15); the same is a no-op. */
private fun reduceSetPeriodNotices(state: SchedulerState, kindRaw: String, notices: List<Long>): SchedulerState {
    val kind = PeriodKinds.normalize(kindRaw)
    if (kind !in state.allPeriodKinds) return state
    val current = state.periodKindConfig.style(kind)
    val normalized = PeriodKinds.normalizedNotices(notices)
    if (current.notices == normalized) return state
    return state.withPeriodKindStyle(kind, current.copy(notices = normalized))
}

/** Whether a notification about a period of [kindRaw] tells the timeline (user rule 2026-10-16); the same is a no-op. */
private fun reduceSetPeriodTellsTimeline(state: SchedulerState, kindRaw: String, on: Boolean): SchedulerState {
    val kind = PeriodKinds.normalize(kindRaw)
    if (kind !in state.allPeriodKinds) return state
    val current = state.periodKindConfig.style(kind)
    if (current.tellsTimeline == on) return state
    return state.withPeriodKindStyle(kind, current.copy(tellsTimeline = on))
}

/** Whether an eye break of [kindRaw] starts with the guided blinks (user 2026-12-30); the same is a no-op. */
private fun reduceSetPeriodGuidesBlinks(state: SchedulerState, kindRaw: String, on: Boolean): SchedulerState {
    val kind = PeriodKinds.normalize(kindRaw)
    if (kind !in state.allPeriodKinds) return state
    val current = state.periodKindConfig.style(kind)
    if (current.guidesBlinks == on) return state
    return state.withPeriodKindStyle(kind, current.copy(guidesBlinks = on))
}

/** Stores [style] for [kind] as an override — or drops the override when [style] is the kind's default. */
private fun SchedulerState.withPeriodKindStyle(kind: String, style: PeriodKindStyle): SchedulerState =
    copy(
        periodKindStyles =
            if (!PeriodKinds.isUserDefined(kind) && style == PeriodKinds.defaultStyle(kind)) {
                periodKindStyles - kind
            } else {
                periodKindStyles + (kind to style)
            },
    )

/**
 * Remove a user-defined kind. Every task's override for it goes with it — a resilience to a kind that no
 * longer exists is unreachable state, and leaving it behind would silently resurrect the old value if the
 * kind were ever re-added under the same name. A panel laid with that kind loses its restriction with it,
 * rather than becoming a period of a kind nothing can be resilient to. The two built-in kinds cannot be
 * removed.
 */
private fun reduceRemovePeriodKind(state: SchedulerState, kindRaw: String): SchedulerState {
    val kind = PeriodKinds.normalize(kindRaw)
    if (!PeriodKinds.isUserDefined(kind)) return state
    if (state.periodKinds.none { it == kind }) return state
    // Its style goes with it, and it leaves every combination rule that names it: a kind that no longer exists is
    // unreachable state, and would silently come back if the kind were ever re-added under the same name. A default
    // rule never names a user-defined kind.
    val combinations = state.periodCombinations.map { rule -> if (kind in rule.named) rule.without(kind) else rule }
    return state.copy(
        periodKinds = state.periodKinds.filterNot { it == kind },
        periodKindStyles = state.periodKindStyles - kind,
        periodCombinations = combinations,
        tasks = state.tasks.mapValues { (_, t) -> if (kind in t.resilience) t.copy(resilience = t.resilience - kind) else t },
        panels = state.panels.filterNot { it.periodKind == kind },
        hiddenPanels = state.hiddenPanels.filterNot { !it.record && it.panel.periodKind == kind },
    )
}

private fun applySetScheduleUnit(
    state: SchedulerState,
    taskId: TaskId,
    entries: List<org.example.project.scheduler.model.ScheduleUnitEntry>,
): SchedulerState {
    val task = state.tasks[taskId] ?: return state
    // PRD §13: never persist a unit whose spanning times exceed the task's minimum time (the Save
    // button is meant to be disabled in that case — this is the reducer's matching guard).
    if (!SchedulerDomain.canSaveScheduleUnit(entries, task.minimumMinutes)) return state
    if (task.scheduleUnit == entries) return state
    return state.copy(tasks = state.tasks + (taskId to task.copy(scheduleUnit = entries)))
}

/**
 * PRD §5 the relative-priority window: flip [cellId]'s pin for the (task, ancestor) pair. The empty set is
 * dropped from the map rather than stored, so an account that never pins anything encodes nothing.
 */
private fun reduceToggleRelativePriorityPin(
    state: SchedulerState,
    taskId: TaskId,
    relativeTo: TaskId,
    cellId: CellId,
): SchedulerState {
    val key = RelativePriorityPinKey(taskId, relativeTo)
    val current = state.relativePriorityPins[key].orEmpty()
    val next = if (cellId in current) current - cellId else current + cellId
    val pins =
        if (next.isEmpty()) state.relativePriorityPins - key
        else state.relativePriorityPins + (key to next)
    return state.copy(relativePriorityPins = pins)
}

/**
 * PRD §5 the **task relations** window: apply [update] to this pair's mark, seeding the default mark when the
 * pair has never been recorded. The state is returned unchanged when the mark does not move, so a redundant
 * press (a keystroke that leaves the verdict where it was) neither saves nor pushes.
 */
private fun reduceMarkTaskRelation(
    state: SchedulerState,
    key: TaskRelationKey,
    update: (TaskRelationMark) -> TaskRelationMark,
): SchedulerState {
    val current = state.taskRelations[key] ?: TaskRelationMark()
    val next = update(current)
    if (next == current && key in state.taskRelations) return state
    return state.copy(taskRelations = state.taskRelations + (key to next))
}

/**
 * PRD §5 the task-relations window: the relative-priority window reporting on a pair it has been open on.
 *
 * The mark's mere existence is section 3's fact ("looked at, never changed"), so the recording never removes
 * an entry — it only moves the two flags:
 *
 * - **[TaskRelationMark.kept] is never touched.** Section 1 is the user's own filing; opening a window on a
 *   pair is not unfiling it.
 * - **[TaskRelationMark.hidden] is lifted only by a real change.** A struck-off pair the user merely looks at
 *   stays struck off; one they actually retarget is one they are working on again.
 * - **[TaskRelationMark.retargeted] is the verdict of THIS session**, so putting a percentage back where it
 *   was demotes the pair to section 3 — which is exactly the rule the window's field commits keystroke by
 *   keystroke.
 */
private fun reduceRecordTaskRelation(
    state: SchedulerState,
    key: TaskRelationKey,
    changed: Boolean,
): SchedulerState =
    reduceMarkTaskRelation(state, key) { mark ->
        mark.copy(retargeted = changed, hidden = mark.hidden && !changed)
    }

/**
 * PRD §5 the priority-weight window: flip one input's pin for [listId]'s table — the weight of [cellId] in
 * [column], or that column's header when [cellId] is null. The empty set is dropped from the map rather
 * than stored, so an account that never pins anything (or unpins its last one) encodes nothing.
 */
private fun reduceTogglePriorityWeightPin(
    state: SchedulerState,
    listId: CellListId,
    cellId: CellId?,
    column: Int,
): SchedulerState {
    if (column < 0) return state
    val pin = PriorityWeightPin(cellId, column)
    val current = state.priorityWeightPins[listId].orEmpty()
    val next = if (pin in current) current - pin else current + pin
    val pins =
        if (next.isEmpty()) state.priorityWeightPins - listId
        else state.priorityWeightPins + (listId to next)
    return state.copy(priorityWeightPins = pins)
}

/**
 * PRD §5: a pin names a column by INDEX, because a column has no identity of its own — so a structural
 * change to [listId]'s columns has to carry that table's pins with it. [moved] maps an old index to its new
 * one, or to null for the column that is gone.
 *
 * Applied inside the column edit's own unit ([SchedulerReducer] `settingsUnit`), so undoing a move, an add or a
 * delete puts the pins back with the columns (user rule 2026-11-01; they used to stay where the edit carried them).
 */
private fun remapPriorityWeightPins(
    state: SchedulerState,
    listId: CellListId,
    moved: (Int) -> Int?,
): SchedulerState {
    val pins = state.priorityWeightPins[listId] ?: return state
    val next = pins.mapNotNull { pin -> moved(pin.column)?.let { pin.copy(column = it) } }.toSet()
    if (next == pins) return state
    return state.copy(
        priorityWeightPins =
            if (next.isEmpty()) state.priorityWeightPins - listId
            else state.priorityWeightPins + (listId to next),
    )
}

/** PRD §5 the relative-priority window's "clear pins" button. */
private fun reduceClearRelativePriorityPins(
    state: SchedulerState,
    taskId: TaskId,
    relativeTo: TaskId,
): SchedulerState {
    val key = RelativePriorityPinKey(taskId, relativeTo)
    if (state.relativePriorityPins[key] == null) return state
    return state.copy(relativePriorityPins = state.relativePriorityPins - key)
}

private fun applySetPriorityColumnWeight(
    state: SchedulerState,
    listId: CellListId,
    column: Int,
    weight: Double,
): SchedulerState {
    if (column < 0) return state
    val list = state.lists[listId] ?: return state
    // PRD §5: a column's header weight can only span 0..1.
    val clamped = weight.coerceIn(0.0, 1.0)
    val columns = MutableList(maxOf(column + 1, list.weightColumns.size)) {
        list.weightColumns.getOrElse(it) { defaultWeightAt(it) }
    }
    if (columns[column] == clamped) return state
    columns[column] = clamped
    return state.copy(lists = state.lists + (listId to list.copy(weightColumns = columns)))
}

/**
 * PRD §5 the weight table's **default row**: set what a task arriving in [listId]'s table is given in
 * [column]. Clamped to ≥ 0 like every other weight field, and returned unchanged when the row already says
 * that, so a keystroke that changes nothing costs neither a history unit nor a save.
 */
private fun applySetPriorityDefaultWeight(
    state: SchedulerState,
    listId: CellListId,
    column: Int,
    value: Double,
): SchedulerState {
    val list = state.lists[listId] ?: return state
    if (column < 0 || column >= list.weightColumns.size) return state
    val clamped = value.coerceAtLeast(0.0)
    val defaults = defaultWeightRow(list)
    if (defaults[column] == clamped) return state
    defaults[column] = clamped
    return state.copy(lists = state.lists + (listId to list.copy(defaultWeights = defaults)))
}

/**
 * PRD §5: where an "add column" actually lands. Read by the apply below **and** by the pin remap at the
 * dispatch site, so a pin can never be carried onto a different index than the weights were.
 */
private fun addColumnIndex(list: CellList, index: Int): Int = index.coerceIn(0, list.weightColumns.size)

/** PRD §5: the column a "delete column" actually removes, or null where the table refuses (see below). */
private fun deleteColumnIndex(list: CellList, column: Int): Int? =
    if (column < 0 || column >= list.weightColumns.size || list.weightColumns.size <= 1) null else column

/** PRD §5: where a "move column" actually puts the moved column, or null where the move is a no-op. */
private fun moveColumnTarget(list: CellList, from: Int, to: Int): Int? {
    val size = list.weightColumns.size
    if (from < 0 || from >= size) return null
    // [to] is an insertion index across all columns; account for removing [from] first.
    val target = (if (to > from) to - 1 else to).coerceIn(0, size - 1)
    return if (target == from) null else target
}

private fun applyAddPriorityColumn(
    state: SchedulerState,
    listId: CellListId,
    index: Int,
): SchedulerState {
    val list = state.lists[listId] ?: return state
    val at = addColumnIndex(list, index)
    // PRD §5: an added column has every field (header and cells) set to 0.
    val cells = state.cells.toMutableMap()
    for (cellId in list.cellIds) {
        val cell = cells[cellId] ?: continue
        val padded = normalizedWeights(cell.priorityWeights, list.weightColumns.size)
        padded.add(at, 0.0)
        cells[cellId] = cell.copy(priorityWeights = padded)
    }
    val columns = list.weightColumns.toMutableList().also { it.add(at, 0.0) }
    // PRD §5: the default row is a row of this table like any other, so an added column is 0 in it too.
    val defaults = defaultWeightRow(list).also { it.add(at, 0.0) }
    val lists = state.lists + (listId to list.copy(weightColumns = columns, defaultWeights = defaults))
    return state.copy(cells = cells, lists = lists)
}

private fun applyResetPriorityColumn(
    state: SchedulerState,
    listId: CellListId,
    column: Int,
): SchedulerState {
    val list = state.lists[listId] ?: return state
    if (column < 0 || column >= list.weightColumns.size) return state
    val default = defaultWeightAt(column)
    val cells = state.cells.toMutableMap()
    for (cellId in list.cellIds) {
        val cell = cells[cellId] ?: continue
        val weights = normalizedWeights(cell.priorityWeights, list.weightColumns.size)
        weights[column] = default
        cells[cellId] = cell.copy(priorityWeights = weights)
    }
    val columns = list.weightColumns.toMutableList().also { it[column] = default }
    val defaults = defaultWeightRow(list).also { it[column] = default }
    return state.copy(
        cells = cells,
        lists = state.lists + (listId to list.copy(weightColumns = columns, defaultWeights = defaults)),
    )
}

private fun applyMovePriorityColumn(
    state: SchedulerState,
    listId: CellListId,
    from: Int,
    to: Int,
): SchedulerState {
    val list = state.lists[listId] ?: return state
    val size = list.weightColumns.size
    val target = moveColumnTarget(list, from, to) ?: return state
    fun <T> reorder(items: MutableList<T>) {
        val moved = items.removeAt(from)
        items.add(target, moved)
    }
    val cells = state.cells.toMutableMap()
    for (cellId in list.cellIds) {
        val cell = cells[cellId] ?: continue
        val weights = normalizedWeights(cell.priorityWeights, size)
        reorder(weights)
        cells[cellId] = cell.copy(priorityWeights = weights)
    }
    val columns = list.weightColumns.toMutableList().also { reorder(it) }
    val defaults = defaultWeightRow(list).also { reorder(it) }
    return state.copy(
        cells = cells,
        lists = state.lists + (listId to list.copy(weightColumns = columns, defaultWeights = defaults)),
    )
}

private fun applyDeletePriorityColumn(
    state: SchedulerState,
    listId: CellListId,
    column: Int,
): SchedulerState {
    val list = state.lists[listId] ?: return state
    // Keep at least one column so priority distribution stays well-defined ([deleteColumnIndex]).
    if (deleteColumnIndex(list, column) == null) return state
    val cells = state.cells.toMutableMap()
    for (cellId in list.cellIds) {
        val cell = cells[cellId] ?: continue
        val padded = normalizedWeights(cell.priorityWeights, list.weightColumns.size)
        padded.removeAt(column)
        cells[cellId] = cell.copy(priorityWeights = padded)
    }
    val columns = list.weightColumns.toMutableList().also { it.removeAt(column) }
    val defaults = defaultWeightRow(list).also { it.removeAt(column) }
    val lists = state.lists + (listId to list.copy(weightColumns = columns, defaultWeights = defaults))
    return state.copy(cells = cells, lists = lists)
}

/**
 * PRD §5 the priority-weight window's **Cancel**: put [listId]'s weight table back to the headers, the
 * per-cell weight rows and the default row it held when the window opened. Only that one table is touched —
 * a cell listed in [cellWeights] that has since moved to another sub-list is left to its new table, and the
 * list's membership itself is never rewritten (Cancel undoes weight edits, not tree edits).
 *
 * Returns the same instance when the table already matches, so the caller can skip the history unit.
 */
private fun applyRestorePriorityWeights(
    state: SchedulerState,
    listId: CellListId,
    weightColumns: List<Double>,
    cellWeights: Map<CellId, List<Double>>,
    defaultWeights: List<Double>,
): SchedulerState {
    val list = state.lists[listId] ?: return state
    if (weightColumns.isEmpty()) return state
    val cells = state.cells.toMutableMap()
    var changed = false
    for ((cellId, weights) in cellWeights) {
        val cell = cells[cellId] ?: continue
        if (cell.parentListId != listId) continue
        if (cell.priorityWeights == weights) continue
        cells[cellId] = cell.copy(priorityWeights = weights)
        changed = true
    }
    val columnsChanged = list.weightColumns != weightColumns
    val defaultsChanged = defaultWeights.isNotEmpty() && list.defaultWeights != defaultWeights
    if (!changed && !columnsChanged && !defaultsChanged) return state
    val lists =
        if (columnsChanged || defaultsChanged) {
            state.lists + (
                listId to
                    list.copy(
                        weightColumns = weightColumns,
                        defaultWeights = if (defaultsChanged) defaultWeights else list.defaultWeights,
                    )
                )
        } else {
            state.lists
        }
    return state.copy(cells = cells, lists = lists)
}

/** The history unit's name for each of the three shapes of [SchedulerIntent.SetPriorityWeightTableRow]. */
private fun weightTableRowLabel(intent: SchedulerIntent.SetPriorityWeightTableRow): String = when {
    intent.replacing == null -> "Add table row"
    intent.taskId == null -> "Remove table row"
    else -> "Change table row"
}

/**
 * PRD §5: set what an **optional row** of [listId]'s priority-weight table names — add, re-point or remove,
 * the three shapes of one question (see [SchedulerIntent.SetPriorityWeightTableRow]).
 *
 * A new row arrives on the table's own **default row** ([CellList.defaultWeights]) — the same row a task
 * named in the tree arrives on, because "a task new to this table" is one question however the task got
 * here. A re-pointed row is seeded the same way: the value belonged to the task the row named, not to the
 * row's position in the table. (Until the default row existed this was a hard-coded zero, which is what an
 * untouched default row still says in every column but the first.)
 */
private fun applySetPriorityWeightTableRow(
    state: SchedulerState,
    listId: CellListId,
    replacing: TaskId?,
    taskId: TaskId?,
): SchedulerState {
    val list = state.lists[listId] ?: return state
    // A row the table no longer holds is a stale press (a peer removed it, or an Undo did) — never a
    // silent add under another name.
    if (replacing != null && replacing !in list.optionalTaskIds) return state
    var optionalIds = list.optionalTaskIds
    var optionalValues = list.optionalTaskValues
    if (replacing != null) {
        optionalIds = optionalIds - replacing
        optionalValues = optionalValues - replacing
    }
    if (taskId != null) {
        if (taskId in optionalIds) return state
        val parentTaskId = SchedulerDomain.parentTaskIdOfList(state, listId) ?: return state
        if (taskId == parentTaskId) return state
        if (RelativePriorityDomain.optionalTaskPath(state, listId, taskId).isEmpty()) return state
        optionalIds = optionalIds + taskId
        optionalValues = optionalValues + (taskId to SchedulerDomain.defaultWeightRow(list))
    }
    if (optionalIds == list.optionalTaskIds && optionalValues == list.optionalTaskValues) return state
    return state.copy(
        lists = state.lists + (listId to list.copy(
            optionalTaskIds = optionalIds,
            optionalTaskValues = optionalValues,
        )),
    )
}

private fun setCellTitleDelta(
    state: SchedulerState,
    cellId: CellId,
    title: String,
): Delta {
    val before = state.captureTree()
    val named = applySetCellTitle(state, cellId, title)
    // PRD §4: naming an empty cell CREATES a task, so the default sub-tree (§7) is grafted under it in the
    // same history unit — undoing the title undoes the sub-tree with it.
    val after = graftDefaultSubtree(named, cellId, state.tasks.keys).captureTree()
    return TreeMutationDelta(before = before, after = after, label = "Set title")
}

/**
 * PRD §7/§13 "add default sub-tree": the cells [SchedulerIntent.AddDefaultSubtree] fills — the ones the menu
 * was opened on ([SchedulerDomain.contextMenuCopyTargets]) and no others. There is no descent: the gesture
 * names a row, so the template lands in that row's own sub-list, beside whatever it already parents.
 *
 * Two things it still has to get right:
 *
 * - **A textually empty cell is skipped.** A row emptied back to nothing keeps pointing at its now
 *   blank-titled task, so `cell.taskId != null` does not answer "is there a task here to break down?" —
 *   [SchedulerDomain.isTextuallyEmptyCell] is the question, here as everywhere else the graft asks it.
 * - **A task is filled once**, by id. A sub-list belongs to the task id, so two of the selected cells
 *   pointing at one task are one sub-list: filling it once IS filling both occurrences, and walking on
 *   would write the template into it twice.
 */
private fun defaultSubtreeApplicationTargets(
    state: SchedulerState,
    cellIds: List<CellId>,
): List<CellId> {
    val seenTasks = mutableSetOf<TaskId>()
    return cellIds.filter { cellId ->
        val taskId = state.cells[cellId]?.taskId
        taskId != null && !SchedulerDomain.isTextuallyEmptyCell(state, cellId) && seenTasks.add(taskId)
    }
}

/**
 * PRD §4 **Default sub-tree**: graft [SchedulerState.defaultSubtree] under [cellId] when the naming that just
 * happened created a *new leaf* — the cell now points at a task that did not exist in [taskIdsBefore].
 *
 * That last test is the whole gate, and it is deliberately about the **task**, not about the cell's previous
 * emptiness: typing into an empty cell and picking an existing task from the Change Task menu mirrors that
 * task, which already brings its own sub-tree along (a sub-list belongs to the task id), so there is nothing
 * to seed. The other guards are ordinary hygiene — the policy must be on, the template non-empty, the new
 * task titled, and its sub-list still untouched (only the placeholder PRD §4 *Auto-Expansion* just made).
 *
 * **It writes no rows: it records a promise** ([Task.pendingDefaultSubtree]), which
 * [materializeDefaultSubtree] pays the first time somebody opens the cell. The template appears under every
 * new task id — the rows the graft itself lays down included — so what the rule describes has no bottom:
 * grafted eagerly, the release account's four-row template had become 41 tasks nested
 * `planning / AI / planning / AI / …`, doubling with every row typed into its own window (2026-09-21,
 * account 3). Deferring is what makes the rule affordable, and what lets it be the SAME rule in all three
 * drawings of the tree, the §4 template's own window included: an account holds what has been looked at.
 *
 * Until it is opened, a task that owes the template has an empty sub-list — so it is still
 * [SchedulerDomain.isLeafTask], which is what keeps it schedulable. A tree whose every task were born a
 * parent would have no leaves at all, and the scheduler places leaves.
 *
 * A no-op returns the same state instance, so every existing edit path is unaffected while the switch is off.
 */
private fun graftDefaultSubtree(
    state: SchedulerState,
    cellId: CellId,
    taskIdsBefore: Set<TaskId>,
): SchedulerState {
    if (!state.defaultSubtreeEnabled || state.defaultSubtreeIsEmpty) return state
    val taskId = state.cells[cellId]?.taskId ?: return state
    if (taskId in taskIdsBefore) return state
    val task = state.tasks[taskId] ?: return state
    if (task.title.isBlank()) return state
    val childListId = task.childListId ?: return state
    val childList = state.lists[childListId] ?: return state
    // Only a freshly minted, still-empty sub-list is seeded — never one the user (or a paste) already
    // built. An emptied row is not something built: it still points at its blank-titled task.
    if (childList.cellIds.any { !SchedulerDomain.isTextuallyEmptyCell(state, it) }) return state
    // The template's ROOT list — and it is read against the TEMPLATE's own tree wherever the promise is
    // paid, never against this state's root list: [WellKnownIds.ROOT_LIST] is every tree's root id.
    return state.owingDefaultSubtree(taskId, listOf(WellKnownIds.ROOT_LIST))
}

/** [Task.pendingDefaultSubtree] set on [taskId] — the same state instance when it already says that. */
private fun SchedulerState.owingDefaultSubtree(
    taskId: TaskId,
    templateLists: List<CellListId>,
): SchedulerState {
    val task = tasks[taskId] ?: return this
    if (task.pendingDefaultSubtree == templateLists) return this
    return copy(tasks = tasks + (taskId to task.copy(pendingDefaultSubtree = templateLists)))
}

/**
 * PRD §4 **Default sub-tree**: pay what [cellId]'s task owes ([Task.pendingDefaultSubtree]) — the deferred
 * half of [graftDefaultSubtree], run by the gestures that OPEN a cell (the expand arrow, Tab into the child).
 *
 * **One round.** The owed template lists' rows are written here, and each row written owes its own next round
 * ([applyDefaultSubtreeTemplate]). That is what terminates: a gesture writes one level, and the level under
 * it is a promise until the user asks for that too. It is also what bounds the account — the old eager graft
 * wrote the whole template at every creation, and inside the template window that made the template itself
 * grow by a copy of itself per row typed.
 *
 * The switch is read **now**, not when the promise was made: PRD §7 calls it "whether the policy is
 * *currently* applied", so turning it off stops the rows appearing and turning it back on resumes them, while
 * the promise waits. The promise is instead dropped **unpaid** once the sub-list holds a row of its own — the
 * user built that sub-tree, and the template has nothing to add to it (the same condition
 * [graftDefaultSubtree] checks before promising anything).
 */
private fun materializeDefaultSubtree(state: SchedulerState, cellId: CellId): SchedulerState {
    val taskId = state.cells[cellId]?.taskId ?: return state
    val task = state.tasks[taskId] ?: return state
    if (task.pendingDefaultSubtree.isEmpty()) return state
    val childListId = task.childListId ?: return state
    val childList = state.lists[childListId] ?: return state
    if (childList.cellIds.any { !SchedulerDomain.isTextuallyEmptyCell(state, it) }) {
        return state.owingDefaultSubtree(taskId, emptyList())
    }
    if (!state.defaultSubtreeEnabled || state.defaultSubtreeIsEmpty) return state
    var working = state
    for (templateListId in task.pendingDefaultSubtree) {
        working = applyDefaultSubtreeTemplate(working, childListId, state.defaultSubtree, templateListId)
    }
    if (working === state) return state
    return working.owingDefaultSubtree(taskId, emptyList())
}

/**
 * Builds the template's list [templateListId] into [listId], one template row per row, by driving the
 * ordinary editing primitives: each row fills the list's trailing empty placeholder exactly as typing into it
 * would ([applySetCellTitle] then appends the next placeholder), so occurrences, `childTaskIds`, the title
 * index and auto-expansion are all maintained by the code that already owns them rather than by a second copy
 * of those rules here.
 *
 * Those primitives are called **directly**, never through the `SetCellTitle` intent — so the rows it writes
 * are not sessions of their own and nothing here re-enters the reducer.
 *
 * **It writes ONE level.** A row it lays down is a new task id like any other, so the template is owed under
 * it too ([graftDefaultSubtree]) — but as a promise, never as a descent: what each row owes is its template
 * row's **own child list** and then the template's **root**, in that order, which is the copy of that row's
 * sub-tree followed by the "it is a new task id too" part. Writing them instead would not terminate, because
 * the second half of every promise is the template itself. [materializeDefaultSubtree] is what pays the next
 * round, when the user opens the row.
 *
 * **What a row carries.** The template is a real tree of real tasks, so a grafted row is given everything the
 * cell's §13 Edit window holds — the minimum time, the screen switch, "doable during a screen break", the
 * schedule unit and the text — plus its own value in each of the sub-list's weight columns, and the sub-list
 * carries the template's weight-column header. A template that says "this is how the work splits" therefore
 * grafts those proportions rather than a flat list.
 *
 * **The switch** ([DefaultSubtreeTemplate.boundCells], off): the row is assigned the template cell's own
 * `taskId`, which is what mirrors that task's sub-tree under the new cell — and the template's children are
 * therefore *not* applied, because a sub-list belongs to the task id. A binding this tree cannot honour (the
 * task is one only the template knows, belongs to another task tree, or has since been deleted —
 * [SchedulerDomain.canAssignTaskId]) falls back to minting a new task with the row's title, so the row still
 * appears instead of silently vanishing. The **one** refusal that is not a fallback is Constraint 1: the
 * list already holds that very task, so the row is **skipped**. There is nothing to add, and a clone would
 * put the title in twice over a task already sitting there.
 */
private fun applyDefaultSubtreeTemplate(
    state: SchedulerState,
    listId: CellListId,
    template: DefaultSubtreeTemplate,
    templateListId: CellListId,
): SchedulerState {
    val templateList = template.tree.lists[templateListId] ?: return state
    var working = state
    for (templateCellId in templateList.cellIds) {
        val templateCell = template.tree.cells[templateCellId] ?: continue
        val templateTaskId = templateCell.taskId ?: continue
        // A row mirroring a live task keeps its title on that task, so fall back to the live map.
        val templateTask =
            template.tree.tasks[templateTaskId] ?: working.tasks[templateTaskId] ?: continue
        val title = templateTask.title.trim()
        // A blank row is the trailing placeholder every list carries, or a row "deleted" by emptying it.
        if (title.isEmpty()) continue
        val list = working.lists[listId] ?: return working
        // The trailing row to type into — textually empty, which an emptied row is even though it kept its
        // task. Reading `taskId == null` here found no row at all in a sub-list whose last one was emptied.
        val target = list.cellIds.lastOrNull { SchedulerDomain.isTextuallyEmptyCell(working, it) } ?: return working

        // Constraint 1, and the ONE refusal that is not a fallback: a bound row naming a task this list
        // already holds has nothing to add, so it is skipped. Cloning it under a fresh id would put the
        // row's title in the list twice over a task that is already there — two rows for one thing.
        // Every OTHER reason a binding cannot be honoured still mints (below): there the task is absent
        // from this tree, so dropping the row would lose it silently.
        if (templateCellId in template.boundCells &&
            templateTaskId in SchedulerDomain.siblingTaskIds(working, target)
        ) {
            continue
        }

        val reuse =
            templateTaskId.takeIf {
                templateCellId in template.boundCells &&
                    it in working.tasks &&
                    SchedulerDomain.canAssignTaskId(working, target, it)
            }
        working =
            if (reuse != null) {
                applySetCellTitleNaming(applyAssignTaskId(working, target, reuse), target, title, forceTaskId = reuse)
            } else {
                // The naming alone: the template's own weights, written below, are the table of these rows.
                applySetCellTitleNaming(working, target, title)
            }
        // PRD §5: the row's own value in each of the sub-list's weight columns.
        working.cells[target]?.let { placed ->
            working =
                working.copy(
                    cells = working.cells + (target to placed.copy(priorityWeights = templateCell.priorityWeights)),
                )
        }
        // A mirror brings the task it points at, fields and sub-tree and all: there is nothing to copy onto
        // it, and writing the template's fields over a live task would be an edit the user never asked for.
        if (reuse != null) continue
        val newTaskId = working.cells[target]?.taskId ?: continue
        working.tasks[newTaskId]?.let { placed ->
            working =
                working.copy(
                    tasks =
                        working.tasks +
                            (
                                newTaskId to
                                    placed.copy(
                                        minimumMinutes = templateTask.minimumMinutes,
                                        resilience = templateTask.resilience,
                                        scheduleUnit = templateTask.scheduleUnit,
                                        text = templateTask.text,
                                    )
                                ),
                )
            // User rule 2026-11-19: the template's text is an md element associated with the task it made.
            working = org.example.project.scheduler.domain.MdDomain.liftTaskTexts(working, listOf(newTaskId))
        }
        // What this row owes in turn: the template row's own children, then the template's root rows,
        // because a row the graft writes is a new task id and the policy is about every one of them.
        working =
            working.owingDefaultSubtree(
                newTaskId,
                listOfNotNull(templateTask.childListId, WellKnownIds.ROOT_LIST),
            )
    }
    // PRD §5: the sub-list's weight-column header, written after the rows so nothing the placement did to the
    // list can drop it.
    working.lists[listId]?.let { placed ->
        working =
            working.copy(
                lists = working.lists + (listId to placed.copy(weightColumns = templateList.weightColumns)),
            )
    }
    return working
}

private fun applySetCellTitle(
    state: SchedulerState,
    cellId: CellId,
    title: String,
    forceTaskId: TaskId? = null,
    keepTask: Boolean = false,
): SchedulerState {
    val arriving = title.isNotEmpty() && SchedulerDomain.isSelectableCell(state, cellId) && SchedulerDomain.isTextuallyEmptyCell(state, cellId)
    val named = applySetCellTitleNaming(state, cellId, title, forceTaskId, keepTask)
    return if (arriving && named !== state) sharedOnArrival(named, listOf(cellId)) else named
}

/**
 * docs/general/directed graph.md (user 2026-12-20): *"If this task T is then added in the sublist of another task P,
 * then all the task children of P that don't have a pinned priority relative to P share equivalently the rest of the
 * priority relative to P."* The tasks of [arrived] have just arrived in one sub-list, by whatever way (named there, a path
 * added, assigned, moved from another list): every child of P keeps its share where it is pinned relative to P (a
 * relative-priority pin, a pinned weight of its row, or a weight given as a formula), and the others, the arriving ones
 * included, take equal parts of what is left — a weight the user gave without pinning it included (2026-12-22: it was
 * kept until then, against the sentence). Each row of the table then carries its share in every column, so every column
 * says the same and the cascade of the columns changes nothing; with nothing pinned, each carries 1.
 */
private fun sharedOnArrival(named: SchedulerState, arrived: Collection<CellId>): SchedulerState {
    val state = org.example.project.scheduler.domain.SiblingsAsSubLists.joined(named, arrived)
    val listId = arrived.firstNotNullOfOrNull { state.cells[it]?.parentListId } ?: return state
    val list = state.lists[listId] ?: return state
    val parent = SchedulerDomain.parentTaskIdOfList(state, list.id) ?: return state
    val members = TaskLanes.sameGroup(state, arrived.first(), list.cellIds.filter { SchedulerDomain.isPopulatedCell(state, it) })
    if (members.size < 2 || arrived.none { it in members }) return state
    val weightPins = state.priorityWeightPins[list.id].orEmpty()
    fun pinned(id: CellId): Boolean {
        if (id in arrived) return false
        val c = state.cells[id] ?: return false
        // Under the root of all trees, a task created as no one's child holds 0 ([createTaskDelta]): it keeps it.
        if (list.id == state.rootListId && c.priorityWeights.isNotEmpty() && c.priorityWeights.all { it == 0.0 }) return true
        val task = c.taskId ?: return false
        return state.relativePriorityPins[RelativePriorityPinKey(task, parent)].orEmpty().isNotEmpty() ||
            weightPins.any { it.cellId == id } || c.weightFormula.isNotBlank()
    }
    // The shares before the arrival: the table without the arriving rows.
    val before = state.copy(cells = state.cells + arrived.mapNotNull { id -> state.cells[id]?.let { id to it.copy(taskId = null) } })
    val held = members.filter(::pinned).associateWith { RelativePriorityDomain.cellShare(before, it) }
    val free = members.filterNot { it in held }
    val rest = (1.0 - held.values.sum()).coerceAtLeast(0.0)
    val nothingHeld = held.values.all { it == 0.0 }
    // "By default": a sub-list whose default row the user edited says itself what a task arriving there weighs.
    if (nothingHeld && SchedulerDomain.defaultWeightRow(list).withIndex().any { (i, w) -> w != SchedulerDomain.defaultWeightAt(i) }) return state
    val each = if (nothingHeld) 1.0 else rest / free.size
    // Equal already (the common case, every weight at its default): the table is left as it stands.
    val freeRows = free.map { state.cells.getValue(it).priorityWeights }.distinct()
    if (nothingHeld && freeRows.size == 1 && SchedulerDomain.cellPriorityWeight(state, free.first()) > 0.0) return state
    val columns = list.weightColumns.size.coerceAtLeast(1)
    val cells = state.cells.toMutableMap()
    for (id in members) {
        val c = cells[id] ?: continue
        if (c.weightFormula.isNotBlank()) continue
        val share = held[id] ?: each
        cells[id] = c.copy(priorityWeights = List(columns) { share })
    }
    return state.copy(cells = cells)
}

private fun applySetCellTitleNaming(
    state: SchedulerState,
    cellId: CellId,
    title: String,
    forceTaskId: TaskId? = null,
    /**
     * User rule 2026-12-01: emptying the cell takes the ROW away and leaves the task as it is — its title, its other
     * cells, its id in the account ([SchedulerDomain.purgeOrphanTasks] keeps it). What "Delete" in the tree does.
     */
    keepTask: Boolean = false,
): SchedulerState {
    if (!SchedulerDomain.isSelectableCell(state, cellId)) return state
    val cell = state.cells[cellId] ?: return state

    var working = state
    val list = working.lists[cell.parentListId] ?: return state
    // PRD §5 the weight table's **default row**: a cell is textually empty until it is named (§4 — a blank
    // title is what deletes), so this call is the one instant it becomes a ROW of its sub-list's weight
    // table, and the row it arrives on is the table's own default. Read here rather than when the
    // placeholder cell was minted: the user may have edited the default row since, and a placeholder sits
    // at the bottom of every list for as long as the list exists.
    val wasTextuallyEmpty = SchedulerDomain.isTextuallyEmptyCell(state, cellId)

    val isNewTask = forceTaskId == null && cell.taskId == null
    val (taskId, afterAllocate) =
        when {
            forceTaskId != null -> forceTaskId to working
            cell.taskId != null -> cell.taskId to working
            else -> working.allocateTaskId().let { (id, next) -> id to next }
        }
    working = afterAllocate

    val previousTask = working.tasks[taskId]
    val previousTitle = previousTask?.title

    // Emptying a cell clears the task's SHARED title — that is PRD §4's "a blank title deletes" — but only
    // where this cell is the task's own home. Two cases where it is not, and both unbind *this* cell and
    // leave the task alone:
    //
    //  - PRD §4/§8 the **tombstone**: the task still has calendar history — a recorded period (§8) or a
    //    panel (§9) — and blanking it would render those as "(untitled)". The taskId is dropped only once
    //    nothing — no cell, panel, or record — references it ([purgeOrphanTasks]); a cell-less task is never
    //    scheduled ([schedulableLeaves] needs [taskHasCells]).
    //  - PRD §4 a **template row mirroring a live task** ([mirrorsLiveTaskInDefaultSubtree]): the title
    //    belongs to the live tree, and `withDefaultSubtreeCapturedFrom` discards every change to it. Blanking
    //    it therefore emptied nothing — the row came back reading its old title, and the placeholder the
    //    cleanup had dropped beneath it (the emptied cell becomes its list's bottom one) stayed dropped.
    val keepAsTombstone =
        title.isEmpty() && previousTask != null &&
            (
                keepTask || previousTask.record.isNotEmpty() || working.panels.any { it.taskId == taskId } ||
                    working.mirrorsLiveTaskInDefaultSubtree(cellId, taskId)
                )

    val tasks = working.tasks.toMutableMap()
    val task =
        if (keepAsTombstone) {
            previousTask!!.copy(
                occurrences = SchedulerDomain.sortOccurrences(working, previousTask.occurrences - cellId),
            )
        } else {
            (previousTask ?: Task(id = taskId, title = title, categoryIds = org.example.project.scheduler.domain.TaskNaming.newTaskCategories(working))).let { existing ->
                existing.copy(
                    title = title,
                    occurrences = SchedulerDomain.sortOccurrences(
                        working,
                        (existing.occurrences + cellId).distinct(),
                    ),
                )
            }
        }
    tasks[taskId] = task

    if (isNewTask) {
        SchedulerDomain.parentTaskId(working, cellId)?.let { parentId ->
            val linked = SchedulerDomain.linkChildUnderParent(tasks, parentId, taskId)
            tasks.clear()
            tasks.putAll(linked)
        }
    }

    var titleToTaskIds = working.titleToTaskIds
    // A tombstone keeps its previous title, so its title-index entry must survive too.
    if (!keepAsTombstone && previousTitle != null && previousTitle != title) {
        titleToTaskIds = SchedulerDomain.removeTitleMapping(titleToTaskIds, previousTitle, taskId)
    }
    if (title.isNotEmpty()) {
        titleToTaskIds = SchedulerDomain.addTitleMapping(titleToTaskIds, title, taskId)
    }

    val cells = working.cells.toMutableMap()
    val boundCell = cell.copy(taskId = if (keepAsTombstone) null else taskId)
    cells[cellId] =
        if (wasTextuallyEmpty && !keepAsTombstone && title.isNotEmpty()) {
            boundCell.copy(priorityWeights = SchedulerDomain.defaultWeightRow(list))
        } else {
            boundCell
        }

    var lists = working.lists.toMutableMap()
    var currentList = lists[cell.parentListId] ?: return state

    // Set when this call gives the cell's task a brand-new (necessarily empty) sub-list — see the
    // [SchedulerState.expanded] fix-up below.
    var mintedSubList = false

    if (title.isNotEmpty()) {
        val updatedTask = tasks[taskId]!!
        if (updatedTask.childListId == null) {
            mintedSubList = true
            val subListId = CellListId("${taskId.value}/children")
            // The LIST id is derived from the task id — one sub-list per task, for the life of the account.
            // The placeholder CELL is not: it comes off the shared counter like every other cell, because
            // a cell id must be minted once, ever. A hand-built `cell/<task>/children/0` was minted afresh
            // every time a task's sub-list was re-minted, and a cell KEEPS ITS ID when it is dragged
            // elsewhere — so re-titling a task whose sub-list had been pruned (its first child dragged out,
            // the task then emptied) silently overwrote that child's cell where it now lived: one cell id
            // in two lists, its task binding gone, and `parentListId` naming the wrong list. Every rule
            // that asks "what is already in this cell's list" — [SchedulerDomain.siblingTaskIds] and so
            // [SchedulerDomain.canAssignTaskId], [SchedulerDomain.eligibleAssignTaskIds] — then answered
            // about the other list, which is how the same task id could be put twice in one sub-list
            // (PRD §1 Constraint 1).
            val (subPlaceholderId, afterSubPlaceholderId) = working.allocateCellId(subListId)
            working = afterSubPlaceholderId
            val subPlaceholder =
                Cell(
                    id = subPlaceholderId,
                    parentListId = subListId,
                    taskId = null,
                )
            val subList =
                CellList(
                    id = subListId,
                    parentCellId = cellId,
                    cellIds = listOf(subPlaceholderId),
                )
            cells[subPlaceholderId] = subPlaceholder
            lists[subListId] = subList
            tasks[taskId] = updatedTask.copy(childListId = subListId)
        }

        // PRD §4 Auto-Expansion: trailing sibling placeholder only for the list bottom cell.
        if (currentList.cellIds.lastOrNull() == cellId) {
            val (placeholderId, withPlaceholderId) = working.allocateCellId(currentList.id)
            working = withPlaceholderId
            val placeholder =
                Cell(
                    id = placeholderId,
                    parentListId = currentList.id,
                    taskId = null,
                )
            cells[placeholderId] = placeholder
            currentList = currentList.copy(cellIds = currentList.cellIds + placeholderId)
            lists[currentList.id] = currentList
        }
    }

    // PRD §4 Cleanup (inverse of Auto-Expansion): when the cell directly above the
    // trailing empty placeholder is emptied while editing, drop that placeholder so the
    // now-empty cell becomes the list's bottom cell again.
    if (title.isEmpty()) {
        val ids = currentList.cellIds
        val index = ids.indexOf(cellId)
        if (index >= 0 && index == ids.size - 2 && cells[ids.last()]?.taskId == null) {
            cells.remove(ids.last())
            currentList = currentList.copy(cellIds = ids.dropLast(1))
            lists[currentList.id] = currentList
        }
    }

    var result =
        working.copy(
            cells = cells,
            lists = lists,
            tasks = tasks,
            titleToTaskIds = titleToTaskIds,
            // A freshly minted sub-list is never shown expanded. [SchedulerState.expanded] is keyed by CELL
            // id, but a sub-list belongs to the TASK — so a cell that was expanded and then emptied (PRD §4
            // *Deletion*, which takes its task's sub-list with it) keeps its entry, and the next task typed
            // into that same cell would unfold onto nothing but its bare placeholder. The entry goes stale
            // exactly here, where the new sub-list is created, so it is dropped exactly here. The only things
            // that open a new sub-list are then the ones that mean to: "add default sub-tree", Tab into the
            // child, and the user's own click on the arrow. The automatic default-subtree graft is NOT one of
            // them — creating a task leaves its cell collapsed, template or no template.
            expanded = if (mintedSubList) working.expanded - cellId else working.expanded,
        )

    // PRD §4: reassigning this cell to a different task (e.g. typing a new title in Change Task mode spins up
    // a fresh draft) leaves the cell's *previous* task behind. Drop its now-stale occurrence and, when no
    // cell points at it anymore, the (auto, non-pinned) scheduler panels still ahead of the line — a task typed
    // only to fill this cell is just an editing leftover, so with nothing behind the line
    // [purgeOrphanTasks] removes it. What is behind the line stays (`scheduler.md` § *frozen past*, user rule
    // 2026-11-03: the calendar reads A, AB, ABC), and the run the line is in goes on under the new task at once.
    // Pinned/manual panels and recorded periods are real user data and still keep it alive (a genuinely
    // deleted scheduled task whose history is preserved, PRD §9).
    // A RENAME RENAMES WHAT THE SCHEDULE ALREADY SHOWS, at the keystroke that renames the task.
    //
    // A task panel carries its own title (that is what the calendar draws it with, and what the cue and the
    // History window read), and the fill is what writes it — so before this, a renamed task kept its old name
    // on every block already on the timeline until the next re-plan happened to rewrite them. A title is not
    // a scheduling rule (`SchedulerDomain.schedulingSignature`: only its blankness and the tie order are), so
    // that re-plan must not be what a rename waits for: the panels are renamed here instead, and the calendar
    // shows the new name on the frame the letter lands in.
    if (!keepAsTombstone && previousTitle != null && previousTitle != title) {
        val renamed = result.panels.map { if (it.taskId == taskId) it.copy(title = title) else it }
        if (renamed != result.panels) result = result.copy(panels = renamed)
    }

    val vacatedTaskId = cell.taskId
    if (vacatedTaskId != null && vacatedTaskId != taskId) {
        result.tasks[vacatedTaskId]?.let { vacated ->
            result = result.copy(
                tasks = result.tasks + (vacatedTaskId to vacated.copy(occurrences = vacated.occurrences - cellId)),
            )
        }
        if (result.cells.values.none { it.taskId == vacatedTaskId }) {
            val nowMillis = SchedulerReducer.clock.nowMillis()
            val trimmed =
                result.panels.flatMap { panel ->
                    when {
                        panel.taskId != vacatedTaskId || !panel.auto || panel.pinned -> listOf(panel)
                        panel.endEpochMillis <= nowMillis -> listOf(panel)
                        panel.startEpochMillis >= nowMillis -> emptyList()
                        else -> listOf(
                            panel.copy(endEpochMillis = nowMillis),
                            panel.copy(id = panel.id + "/" + taskId.value, taskId = taskId, title = title, startEpochMillis = nowMillis),
                        )
                    }
                }
            if (trimmed != result.panels) result = result.copy(panels = trimmed)
        }
    }

    return SchedulerDomain.purgeOrphanTasks(result)
}

internal data class EmptyCellsDelta(
    val diff: TreeDiff,
    val selectionBefore: SchedulerSelection,
    val selectionAfter: SchedulerSelection,
    // PRD §13: Ctrl+X empties the same cells, so the unit the History window shows says "Cut" instead.
    override val label: String = "Clear cells",
) : Delta {
    constructor(
        treeBefore: TreeSnapshot,
        treeAfter: TreeSnapshot,
        selectionBefore: SchedulerSelection,
        selectionAfter: SchedulerSelection,
        label: String = "Clear cells",
    ) : this(TreeDiff.of(treeBefore, treeAfter), selectionBefore, selectionAfter, label)

    override val details: List<String>
        get() = treeDiffLines(diff) + selectionDiffLines(selectionBefore, selectionAfter)

    override fun undo(state: SchedulerState): SchedulerState =
        diff.applyTo(state, forward = false).copy(selection = selectionBefore)

    override fun redo(state: SchedulerState): SchedulerState =
        diff.applyTo(state, forward = true).copy(selection = selectionAfter)

    override fun commit(state: SchedulerState): SchedulerState =
        diff.applyTo(state, forward = true, exact = true).copy(selection = selectionAfter)
}

internal data class SetSelectionDelta(
    val before: SchedulerSelection,
    val after: SchedulerSelection,
) : Delta {
    override val label: String = "Selection"

    override val details: List<String>
        get() = selectionDiffLines(before, after)

    override fun undo(state: SchedulerState): SchedulerState = state.copy(selection = before)

    override fun redo(state: SchedulerState): SchedulerState = state.copy(selection = after)
}

/**
 * PRD §7: a window-navigation unit — the focus moving from one window (and copy) to another. `Shift+Alt+←`
 * walks it back, which refocuses the window it left (`App` raises whatever [SchedulerState.focusedWindow] names).
 */
internal data class FocusDelta(
    val before: HistoryWindow,
    val after: HistoryWindow,
    val beforeInstance: String = "",
    val afterInstance: String = "",
) : Delta {
    override val label: String = "Focus ${after.name}$afterInstance"

    override val details: List<String>
        get() = listOf("focus: ${before.name}$beforeInstance → ${after.name}$afterInstance")

    override fun undo(state: SchedulerState): SchedulerState =
        state.copy(focusedWindow = before, focusedInstance = beforeInstance)

    override fun redo(state: SchedulerState): SchedulerState =
        state.copy(focusedWindow = after, focusedInstance = afterInstance)
}

/**
 * PRD §5: the cells selected in the section [section] of a Search window — in one of the sub-trees it draws, the Default
 * sub-tree's included — before and after a gesture there: [before] in the tree of [beforeList], [after] in [afterList]'s;
 * null, none was ([SchedulerState.searchSelections]). The tree's own is [SetSelectionDelta]. Both null: a unit written before
 * each section had its own, which names none and changes nothing.
 */
internal data class ViewSelectionDelta(
    val window: HistoryWindow,
    val before: SchedulerSelection,
    val after: SchedulerSelection,
    val section: String = "",
    val beforeList: CellListId? = null,
    val afterList: CellListId? = null,
) : Delta {
    override val label: String = "Selection (${window.label})"

    override val details: List<String>
        get() = selectionDiffLines(before, after)

    override fun undo(state: SchedulerState): SchedulerState = apply(state, beforeList, before)

    override fun redo(state: SchedulerState): SchedulerState = apply(state, afterList, after)

    private fun apply(state: SchedulerState, list: CellListId?, selection: SchedulerSelection): SchedulerState =
        when {
            beforeList == null && afterList == null -> state
            list == null -> state.copy(searchSelections = state.searchSelections - section)
            else -> state.copy(searchSelections = state.searchSelections + (section to SearchCells(list, selection)))
        }

    companion object {
        fun of(window: HistoryWindow, section: String, before: SearchCells?, after: SearchCells?): ViewSelectionDelta =
            ViewSelectionDelta(
                window, before?.selection ?: SchedulerSelection(), after?.selection ?: SchedulerSelection(), section, before?.list, after?.list,
            )
    }
}

/**
 * PRD §5: the selection of a window not drawn as a tree ([SchedulerState.windowSelections]) — the Search
 * window's row, the Task trees window's open entry — in one copy of the window ([instance]).
 */
internal data class WindowSelectionDelta(
    val window: HistoryWindow,
    val instance: String,
    val before: String?,
    val after: String?,
) : Delta {
    override val label: String = "Selection (${window.label}$instance)"

    override val details: List<String>
        get() = listOf("selected: ${before ?: "nothing"} → ${after ?: "nothing"}")

    override fun undo(state: SchedulerState): SchedulerState = apply(state, before)

    override fun redo(state: SchedulerState): SchedulerState = apply(state, after)

    private fun apply(state: SchedulerState, key: String?): SchedulerState {
        val slot = windowSelectionKey(window, instance)
        return state.copy(windowSelections = if (key == null) state.windowSelections - slot else state.windowSelections + (slot to key))
    }
}

/**
 * PRD §5/§8: the whole panel list before/after a *manual* calendar add, edit, move, or resize. Lives
 * in the [HistoryCategory.Calendar] stack so it is undone/redone only while the calendar is focused
 * (PRD §8). An automatic scheduling run (PRD §9) does NOT use this delta — a derived schedule carries
 * no history unit.
 */
internal data class PanelDelta(
    val changes: EntryChanges<String, TaskPanel>,
    override val label: String = "Calendar edit",
    /**
     * The completed work the same gesture moved, when it moved any: a past block dragged off its record
     * ([SchedulerReducer.reducePinRecord]) is the record period leaving AND the panel arriving, and undoing only
     * the panel made the block vanish (2026-10-04). Empty for every other panel edit.
     */
    val records: RecordChanges = RecordChanges(emptyMap(), emptyMap()),
    /**
     * `docs/scheduler_input_requirements.md`: the pieces the same edit hid in a `tm_level`, or brought back out of
     * one ([SchedulerState.hiddenPanels]) — one unit, so one Ctrl+Z puts both the block and what it covered back.
     */
    val hidden: EntryChanges<String, org.example.project.scheduler.model.HiddenPanel> = EntryChanges(emptyMap(), emptyMap()),
) : Delta {
    /** Built from the whole panel list before and after; only the panels that differ are kept. */
    constructor(
        before: List<TaskPanel>,
        after: List<TaskPanel>,
        label: String = "Calendar edit",
        records: RecordChanges = RecordChanges(emptyMap(), emptyMap()),
        hidden: EntryChanges<String, org.example.project.scheduler.model.HiddenPanel> = EntryChanges(emptyMap(), emptyMap()),
    ) : this(EntryChanges.ofList(before, after) { it.id }, label, records, hidden)

    /**
     * [state] a step along the history. Nothing changed since this unit: as it was. Else each block it touched as the edits still
     * made say it ([EditsStillMade]), and the work with it ([RecordChanges.walk]); how all that stands together is settled once the
     * step is made ([SchedulerReducer.reduce]).
     */
    private fun walk(state: SchedulerState, forward: Boolean): SchedulerState {
        val walked = EditsStillMade.unitOf(state, this)
        val blocks = EntryChanges(hidden.before.filterValues { !it.record }, hidden.after.filterValues { !it.record })
        val stepped =
            if (walked != null && !EditsStillMade.asLeft(state, walked, forward, this)) EditsStillMade.step(state, this, walked, forward)
            else state.copy(
                panels = changes.applyToList(state.panels, forward) { it.id },
                hiddenPanels = if (blocks.isEmpty()) state.hiddenPanels else blocks.applyToList(state.hiddenPanels, forward) { it.id },
            )
        return records.walk(stepped, hidden, forward)
    }

    override val details: List<String>
        get() = panelDiffLines(changes) + records.tasks.map { id ->
            "${id.value}: record +${records.added[id].orEmpty().size} −${records.removed[id].orEmpty().size} periods"
        }

    override fun undo(state: SchedulerState): SchedulerState = walk(state, forward = false)

    override fun redo(state: SchedulerState): SchedulerState = walk(state, forward = true)

    override fun commit(state: SchedulerState): SchedulerState =
        records.applyTo(
            state.copy(
                panels = changes.applyToList(state.panels, forward = true, exact = true) { it.id },
                hiddenPanels = if (hidden.isEmpty()) state.hiddenPanels else hidden.applyToList(state.hiddenPanels, forward = true) { it.id },
            ),
            forward = true,
        )
}

/**
 * The whole expansion set before/after revealing a row (PRD §8 "go to task tree"). One unit for the
 * whole path, unlike [ToggleExpandDelta] which is one cell — see [SchedulerReducer.reduceRevealCell].
 */
internal data class SetExpandedDelta(
    val changes: SetChanges<CellId>,
) : Delta {
    constructor(before: Set<CellId>, after: Set<CellId>) : this(SetChanges.of(before, after))

    override val label: String = "Expand"

    override val details: List<String>
        get() = changes.added.map { "expand ${it.value}" } + changes.removed.map { "collapse ${it.value}" }

    override fun undo(state: SchedulerState): SchedulerState = state.copy(expanded = changes.applyTo(state.expanded, forward = false))

    override fun redo(state: SchedulerState): SchedulerState = state.copy(expanded = changes.applyTo(state.expanded, forward = true))
}

internal data class ToggleExpandDelta(
    val cellId: CellId,
) : Delta {
    override val label: String = "Expand / collapse"

    override val details: List<String>
        get() = listOf("cell ${cellId.value}")

    override fun undo(state: SchedulerState): SchedulerState = applyToggle(state)

    override fun redo(state: SchedulerState): SchedulerState = applyToggle(state)

    private fun applyToggle(state: SchedulerState): SchedulerState {
        val cell = state.cells[cellId] ?: return state
        if (cellId in state.expanded) {
            return state.copy(expanded = state.expanded - cellId)
        }
        if (cell.taskId == null || SchedulerDomain.isTextuallyEmptyCell(state, cellId)) return state
        val childListId = state.tasks[cell.taskId]?.childListId ?: return state
        if (state.lists[childListId] == null) return state
        return state.copy(expanded = state.expanded + cellId)
    }
}

internal data class TreeMutationDelta(
    val diff: TreeDiff,
    override val label: String = "Tree change",
    /** A cell's edit that made tasks: undoing it gives the time on them back ([withTimeGivenBack]). Redo leaves it there. */
    val drafts: EditDrafts? = null,
) : Delta {
    /** Built from the whole tree before and after the change; only what differs is kept ([TreeDiff]). */
    constructor(before: TreeSnapshot, after: TreeSnapshot, label: String = "Tree change", drafts: EditDrafts? = null) :
        this(TreeDiff.of(before, after), label, drafts)

    override val details: List<String>
        get() = treeDiffLines(diff)

    override fun undo(state: SchedulerState): SchedulerState =
        diff.applyTo(state, forward = false).let { restored -> drafts?.let { withTimeGivenBack(state, restored, it) } ?: restored }

    override fun redo(state: SchedulerState): SchedulerState = diff.applyTo(state, forward = true)

    override fun commit(state: SchedulerState): SchedulerState = diff.applyTo(state, forward = true, exact = true)
}

/**
 * A change to the **task trees** (see [TaskTreeEntry]): selecting another tree, creating one, or renaming
 * one. Captures the whole task-tree state on both sides — the stored trees, the active id, the counter, and
 * the live tree + expansion the selection projects — because a switch moves all of them at once and undo
 * must put every part back together.
 */
internal data class TaskTreeDelta(
    val diff: TaskTreesDiff,
    override val label: String,
) : Delta {

    override val details: List<String>
        get() = buildList {
            diff.added.forEach { add("+ tree \"${it.title}\"") }
            diff.removed.forEach { add("− tree \"${it.title}\"") }
            diff.changed.forEach { if (it.titleBefore != it.titleAfter) add("\"${it.titleBefore}\" → \"${it.titleAfter}\"") }
            if (diff.activeBefore != diff.activeAfter) {
                add("selected: ${diff.activeBefore?.value ?: "—"} → ${diff.activeAfter?.value ?: "—"}")
            }
        }

    // User rule 2026-11-16: the stored trees are gone — every tree is a task under the root ([TaskTreesAsTasks]). A unit an
    // older build wrote about them stays in the log and changes nothing: walking it back would swap the live tree for the
    // one it left, which no longer has a place to stand.
    override fun undo(state: SchedulerState): SchedulerState = state

    override fun redo(state: SchedulerState): SchedulerState = state

    override fun commit(state: SchedulerState): SchedulerState = state
}

/**
 * PRD §7 Keyboard shortcuts: one rebinding of a system-wide chord (or one reset back to the default).
 *
 * Both sides carry the whole **override map**, not just the one shortcut: a reset *removes* an entry, and a
 * delta that stated only "shortcut X is now Y" could not put a removal back. It is a Main unit like the
 * task-tree and template gestures — see [SchedulerState.shortcutBindings] for why this setting is undoable
 * where the account's other settings are not.
 */
internal data class ShortcutBindingDelta(
    val before: Map<GlobalShortcut, ShortcutBinding>,
    val after: Map<GlobalShortcut, ShortcutBinding>,
) : Delta {
    override val label: String = "Keyboard shortcut"

    override val details: List<String>
        get() = GlobalShortcut.entries.mapNotNull { shortcut ->
            val b = GlobalShortcutBindings.chordOf(before, shortcut)
            val a = GlobalShortcutBindings.chordOf(after, shortcut)
            if (b == a) null else "${shortcut.action}: $b → $a"
        }

    override fun undo(state: SchedulerState): SchedulerState = state.copy(shortcutBindings = before)

    override fun redo(state: SchedulerState): SchedulerState = state.copy(shortcutBindings = after)
}

internal object NoOpDelta : Delta {
    override val label: String = "No-op"

    override fun undo(state: SchedulerState): SchedulerState = state

    override fun redo(state: SchedulerState): SchedulerState = state
}

/**
 * PRD §4 **Default sub-tree**: one gesture in the template window.
 *
 * The window emits the task tree's own intents, so a single gesture can be several inner reductions; they are
 * collapsed into this one unit — the same thing [TaskTreeDelta] does for a tree switch — so Ctrl+Z in the
 * window undoes what the user just did rather than a fragment of it.
 *
 * **[live] is the account's tree**, and it is usually empty. A template row pointing at a live task draws
 * that task's own sub-list — one task id, one sub-list — so editing under such a row edits the real tree
 * ([withDefaultSubtreeCapturedFrom]). One gesture is still one unit, so the unit carries both halves; undoing
 * either alone would leave the other standing.
 */
internal data class DefaultSubtreeDelta(
    val tree: TreeDiff,
    val expanded: SetChanges<CellId>,
    val boundCells: SetChanges<CellId>,
    val live: TreeDiff,
    override val label: String,
) : Delta {
    constructor(
        before: DefaultSubtreeTemplate,
        after: DefaultSubtreeTemplate,
        label: String,
        liveBefore: TreeSnapshot? = null,
        liveAfter: TreeSnapshot? = null,
    ) :
        this(
            TreeDiff.of(before.tree, after.tree),
            SetChanges.of(before.expanded, after.expanded),
            SetChanges.of(before.boundCells, after.boundCells),
            if (liveBefore == null || liveAfter == null) TreeDiff.EMPTY else TreeDiff.of(liveBefore, liveAfter),
            label,
        )

    override val details: List<String>
        get() = buildList {
            val b = tree.tasks.before.mapValues { it.value.title }
            val a = tree.tasks.after.mapValues { it.value.title }
            (a.keys - b.keys).forEach { a.getValue(it).ifBlank { null }?.let { t -> add("+ \"$t\"") } }
            (b.keys - a.keys).forEach { b.getValue(it).ifBlank { null }?.let { t -> add("− \"$t\"") } }
            (b.keys intersect a.keys).forEach { id ->
                if (b.getValue(id) != a.getValue(id)) add("\"${b.getValue(id)}\" → \"${a.getValue(id)}\"")
            }
            boundCells.added.forEach { add("switch off: ${it.value}") }
            boundCells.removed.forEach { add("switch on: ${it.value}") }
            addAll(treeDiffLines(live))
        }

    override fun commit(state: SchedulerState): SchedulerState = apply(state, forward = true, exact = true)

    private fun apply(state: SchedulerState, forward: Boolean, exact: Boolean = false): SchedulerState {
        val template = state.defaultSubtree
        // The live half first: it is the ordinary tree change, and it goes through the very same [TreeDiff]
        // the tree's own units use, so a sub-tree edited through a mirror row undoes like any other.
        return live.applyTo(state, forward, exact).copy(
            defaultSubtree =
                template.copy(
                    tree = tree.applyTo(template.tree, forward, exact),
                    expanded = expanded.applyTo(template.expanded, forward),
                    boundCells = boundCells.applyTo(template.boundCells, forward),
                ),
        )
    }

    override fun undo(state: SchedulerState): SchedulerState = apply(state, forward = false)

    override fun redo(state: SchedulerState): SchedulerState = apply(state, forward = true)
}

/**
 * PRD §8/§9: a change to one or more tasks' completed-work [record]s (the periods appended by
 * [advanceSchedule] / device-sleep cuts as auto panels elapse). These were historically applied
 * outside Undo/Redo; routing them through a delta makes them undoable AND lets the debug-time
 * rollback revert future-dated records produced under accelerated time. Captures only the affected
 * tasks' records (before/after) so undo/redo touch nothing else.
 *
 * [byUser]: the user took the record out ("Remove" on a record block, a period laid over it). Every other one is the
 * app's, walked by no chord ([Delta.authoredByApp]) — which is also what every unit written before this field is.
 */
internal data class RecordDelta(
    val changes: RecordChanges,
    val byUser: Boolean = false,
) : Delta {
    constructor(
        before: Map<TaskId, List<TaskTimeRange>>,
        after: Map<TaskId, List<TaskTimeRange>>,
        byUser: Boolean = false,
    ) : this(RecordChanges.of(before, after), byUser)

    override val label: String = if (byUser) "Remove work" else "Record work"

    override val authoredByApp: Boolean get() = !byUser

    override val details: List<String>
        get() = changes.tasks.mapNotNull { id ->
            val plus = changes.added[id].orEmpty().size
            val minus = changes.removed[id].orEmpty().size
            if (plus != minus) "${id.value}: +$plus −$minus periods" else null
        }

    override fun undo(state: SchedulerState): SchedulerState = changes.applyTo(state, forward = false)

    override fun redo(state: SchedulerState): SchedulerState = changes.applyTo(state, forward = true)
}

/**
 * PRD §17 sleep schedule: a change to the user's wake time / goal wake / sleep duration. Authoritative
 * user intent (persisted + synced), so it is routed through Undo/Redo and shows in the History window.
 * Captures only the [sleep] schedule (before/after); the derived sleep panels re-fill on the next tick.
 */
internal data class SleepDelta(
    val before: SleepSchedule?,
    val after: SleepSchedule,
) : Delta {
    override val label: String = "Sleep schedule"

    override val details: List<String>
        get() = buildList {
            if (before?.wakeMinutes != after.wakeMinutes)
                add("wake ${before?.let { hhmm(it.wakeMinutes) } ?: "—"} → ${hhmm(after.wakeMinutes)}")
            if (before?.goalWakeMinutes != after.goalWakeMinutes)
                add("goal wake ${before?.let { hhmm(it.goalWakeMinutes) } ?: "—"} → ${hhmm(after.goalWakeMinutes)}")
            if (before?.goalWakeEpochDay != after.goalWakeEpochDay)
                add("goal wake day ${day(before?.goalWakeEpochDay)} → ${day(after.goalWakeEpochDay)}")
            if (before?.sleepDurationMinutes != after.sleepDurationMinutes)
                add("duration ${before?.let { hhmm(it.sleepDurationMinutes) } ?: "—"} → ${hhmm(after.sleepDurationMinutes)}")
        }

    override fun undo(state: SchedulerState): SchedulerState = state.copy(sleep = before)

    override fun redo(state: SchedulerState): SchedulerState = state.copy(sleep = after)

    private fun day(epochDay: Long?): String = epochDay?.let { kotlinx.datetime.LocalDate.fromEpochDays(it.toInt()).toString() } ?: "—"

    private fun hhmm(minutes: Int): String {
        val h = (minutes / 60) % 24
        val m = minutes % 60
        return h.toString().padStart(2, '0') + ":" + m.toString().padStart(2, '0')
    }
}

/**
 * PRD §18 Alarms: a change to the account's **alarm list** — a row added, a row struck off with the bin, or
 * any of a row's settings edited (its time, label, days, ring length, vibration, repeat, on/off switch).
 * Authoritative user intent (persisted + synced), so it is routed through Undo/Redo and shows in the History
 * window, exactly like the sleep schedule beside it.
 *
 * [coalesceKey] is the field-focus session a live text edit belongs to. The Alarms window pushes its whole
 * list on **every keystroke**, so without it typing a five-letter label would leave five units for Ctrl+Z to
 * walk back one character at a time; two consecutive units carrying the same key are one gesture and are
 * merged by [SchedulerReducer]'s commit. It is null for a structural change — an added or removed row, a
 * switch, a weekday — which must never be absorbed into the text edit before it. Never persisted (see
 * [Delta.coalesceKey]).
 */
internal data class AlarmsDelta(
    val changes: EntryChanges<String, org.example.project.scheduler.model.AlarmEntry>,
    override val coalesceKey: String? = null,
) : Delta {
    constructor(
        before: List<org.example.project.scheduler.model.AlarmEntry>,
        after: List<org.example.project.scheduler.model.AlarmEntry>,
        coalesceKey: String? = null,
    ) : this(EntryChanges.ofList(before, after) { it.id }, coalesceKey)

    override val label: String
        get() = listLabel(changes.before.keys.toList(), changes.after.keys.toList(), "alarm")

    override val details: List<String>
        get() = alarmDetails(changes.before.values.toList(), changes.after.values.toList())

    override fun coalesceOnto(previous: Delta): Delta? =
        if (previous is AlarmsDelta && previous.coalesceKey == coalesceKey) copy(changes = previous.changes.then(changes))
        else null

    override fun undo(state: SchedulerState): SchedulerState = state.copy(alarms = changes.applyToList(state.alarms, forward = false) { it.id })

    override fun redo(state: SchedulerState): SchedulerState = state.copy(alarms = changes.applyToList(state.alarms, forward = true) { it.id })

    override fun commit(state: SchedulerState): SchedulerState =
        state.copy(alarms = changes.applyToList(state.alarms, forward = true, exact = true) { it.id })
}

/**
 * PRD §18 Timers: a change to the account's **timer list** — a row added, a row struck off with the bin, or
 * any of a row's settings edited (duration, label, ring length, vibration). [AlarmsDelta]'s rule for the
 * second section of the same window, the coalescing key included.
 *
 * It carries the rows as they are, run state included, so undoing a **deletion** brings the timer back
 * exactly as it was — a running one still running, and still due at the instant it was due at. What it never
 * records on its own is the ring (`TimerRang`); a run-state transition the USER makes is a unit of its own since
 * 2026-10-01 ([reduceTimerTransition]).
 */
internal data class TimersDelta(
    val changes: EntryChanges<String, org.example.project.scheduler.model.TimerEntry>,
    override val coalesceKey: String? = null,
) : Delta {
    constructor(
        before: List<org.example.project.scheduler.model.TimerEntry>,
        after: List<org.example.project.scheduler.model.TimerEntry>,
        coalesceKey: String? = null,
    ) : this(EntryChanges.ofList(before, after) { it.id }, coalesceKey)

    override val label: String
        get() = listLabel(changes.before.keys.toList(), changes.after.keys.toList(), "timer")

    override val details: List<String>
        get() = timerDetails(changes.before.values.toList(), changes.after.values.toList())

    override fun coalesceOnto(previous: Delta): Delta? =
        if (previous is TimersDelta && previous.coalesceKey == coalesceKey) copy(changes = previous.changes.then(changes))
        else null

    override fun undo(state: SchedulerState): SchedulerState = state.copy(timers = changes.applyToList(state.timers, forward = false) { it.id })

    override fun redo(state: SchedulerState): SchedulerState = state.copy(timers = changes.applyToList(state.timers, forward = true) { it.id })

    override fun commit(state: SchedulerState): SchedulerState =
        state.copy(timers = changes.applyToList(state.timers, forward = true, exact = true) { it.id })
}

/**
 * User rule 2026-10-03: a change to the account's **quota list** — a quota added, deleted or configured. The rows whole,
 * by id, undone and redone three-way like every list delta ([ChronosDelta]'s shape).
 */
internal data class QuotasDelta(
    val changes: EntryChanges<String, org.example.project.scheduler.model.QuotaEntry>,
    override val coalesceKey: String? = null,
) : Delta {
    constructor(
        before: List<org.example.project.scheduler.model.QuotaEntry>,
        after: List<org.example.project.scheduler.model.QuotaEntry>,
        coalesceKey: String? = null,
    ) : this(EntryChanges.ofList(before, after) { it.id }, coalesceKey)

    override val label: String
        get() = listLabel(changes.before.keys.toList(), changes.after.keys.toList(), "quota")

    override val details: List<String>
        get() {
            fun name(q: org.example.project.scheduler.model.QuotaEntry): String = q.title.ifBlank { "quota" }
            return listDetails(changes.before, changes.after, ::name) { b, a ->
                buildList {
                    if (b.title != a.title) add("title " + quoted(b.title) + " -> " + quoted(a.title))
                    if (b.amount != a.amount || b.unit != a.unit) add("amount ${b.amount} ${b.unit} -> ${a.amount} ${a.unit}".trim())
                    if (b.startMillis != a.startMillis || b.endMillis != a.endMillis || b.repeats != a.repeats) add("loop")
                    if (b.resilience != a.resilience) add("resilience")
                    if (b.loops != a.loops) add("particular loops")
                }
            }
        }

    override fun coalesceOnto(previous: Delta): Delta? =
        if (previous is QuotasDelta && previous.coalesceKey == coalesceKey) copy(changes = previous.changes.then(changes))
        else null

    override fun undo(state: SchedulerState): SchedulerState = state.copy(quotas = changes.applyToList(state.quotas, forward = false) { it.id })

    override fun redo(state: SchedulerState): SchedulerState = state.copy(quotas = changes.applyToList(state.quotas, forward = true) { it.id })

    override fun commit(state: SchedulerState): SchedulerState =
        state.copy(quotas = changes.applyToList(state.quotas, forward = true, exact = true) { it.id })
}

/** User rule 2026-11-29: a change to **what the presses on the elements' rows do** ([org.example.project.scheduler.domain.PressBinding]), the rows whole. */
internal data class PressBindingsDelta(
    val changes: EntryChanges<String, org.example.project.scheduler.domain.PressBinding>,
) : Delta {
    constructor(
        before: List<org.example.project.scheduler.domain.PressBinding>,
        after: List<org.example.project.scheduler.domain.PressBinding>,
    ) : this(EntryChanges.ofList(before, after) { it.id })

    override val label: String
        get() = "Clicks and keys"

    override val details: List<String>
        get() = changes.touched.map { id -> changes.after[id]?.let { "$id: ${it.does}" } ?: "$id: as the app does" }

    override fun undo(state: SchedulerState): SchedulerState =
        state.copy(pressBindings = changes.applyToList(state.pressBindings, forward = false) { it.id })

    override fun redo(state: SchedulerState): SchedulerState =
        state.copy(pressBindings = changes.applyToList(state.pressBindings, forward = true) { it.id })

    override fun commit(state: SchedulerState): SchedulerState =
        state.copy(pressBindings = changes.applyToList(state.pressBindings, forward = true, exact = true) { it.id })
}

/** User rule 2026-11-02: a change to the **links between elements**: [ChronosDelta]'s rule, the rows whole. */
internal data class ElementLinksDelta(
    val changes: EntryChanges<String, org.example.project.scheduler.domain.ElementLink>,
) : Delta {
    constructor(
        before: List<org.example.project.scheduler.domain.ElementLink>,
        after: List<org.example.project.scheduler.domain.ElementLink>,
    ) : this(EntryChanges.ofList(before, after) { it.id })

    override val label: String
        get() = "Parents and children"

    override val details: List<String>
        get() = changes.touched.map { id -> if (id in changes.after) "linked: $id" else "unlinked: $id" }

    override fun undo(state: SchedulerState): SchedulerState =
        state.copy(elementLinks = changes.applyToList(state.elementLinks, forward = false) { it.id })

    override fun redo(state: SchedulerState): SchedulerState =
        state.copy(elementLinks = changes.applyToList(state.elementLinks, forward = true) { it.id })

    override fun commit(state: SchedulerState): SchedulerState =
        state.copy(elementLinks = changes.applyToList(state.elementLinks, forward = true, exact = true) { it.id })
}


/**
 * User rule 2026-11-19: **a tree change that made md elements as well** — a paste, a copy or the default sub-tree bringing a
 * task's text, which is an md element now ([org.example.project.scheduler.domain.MdDomain.liftTaskTexts]). ONE History Unit,
 * so one Ctrl+Z takes both back: the tree's diff carries no md element.
 */
/**
 * User rule 2026-12-01: **one gesture that changed several parts of the account** ([SchedulerReducer]'s wipe of a task:
 * its blocks and time, the tree, its links) — ONE History Unit. Done in order, undone in reverse.
 */
internal data class CompositeDelta(val parts: List<Delta>, override val label: String) : Delta {
    override val details: List<String> get() = parts.flatMap { it.details }

    override fun undo(state: SchedulerState): SchedulerState = parts.asReversed().fold(state) { s, part -> part.undo(s) }

    override fun redo(state: SchedulerState): SchedulerState = parts.fold(state) { s, part -> part.redo(s) }

    override fun commit(state: SchedulerState): SchedulerState = parts.fold(state) { s, part -> part.commit(s) }
}

internal data class TreeAndMdDelta(val tree: TreeMutationDelta, val md: MdElementsDelta) : Delta {
    override val label: String get() = tree.label

    override val details: List<String> get() = tree.details + md.details

    override fun undo(state: SchedulerState): SchedulerState = md.undo(tree.undo(state))

    override fun redo(state: SchedulerState): SchedulerState = md.redo(tree.redo(state))

    override fun commit(state: SchedulerState): SchedulerState = md.commit(tree.commit(state))
}

/**
 * The History Unit of a tree change from [before] to [after]: the tree's diff, and the md elements with it where they moved
 * ([TreeAndMdDelta]), and what a copy has in its "associations" list. Every tree change that can make a task with a text
 * records through here.
 */
internal fun treeChangeDelta(before: SchedulerState, after: SchedulerState, label: String, drafts: EditDrafts? = null): Delta {
    val tree = TreeMutationDelta(before = before.captureTree(), after = after.captureTree(), label = label, drafts = drafts)
    val withMd = if (before.mdElements == after.mdElements) tree else TreeAndMdDelta(tree, MdElementsDelta(before.mdElements, after.mdElements))
    if (before.associations == after.associations) return withMd
    return CompositeDelta(listOf(withMd, SettingsDelta.of(before, before.copy(associations = after.associations), label)), label)
}

/** User rule 2026-11-19: a change to the account's **md elements**: [ChronosDelta]'s rule, the rows whole. */
internal data class MdElementsDelta(
    val changes: EntryChanges<String, org.example.project.scheduler.domain.MdElement>,
    override val coalesceKey: String? = null,
) : Delta {
    constructor(
        before: List<org.example.project.scheduler.domain.MdElement>,
        after: List<org.example.project.scheduler.domain.MdElement>,
        coalesceKey: String? = null,
    ) : this(EntryChanges.ofList(before, after) { it.id }, coalesceKey)

    override val label: String
        get() = listLabel(changes.before.keys.toList(), changes.after.keys.toList(), "md element")

    override val details: List<String>
        get() = changes.touched.map { id ->
            "md element: " + (changes.after[id] ?: changes.before[id])?.let(org.example.project.scheduler.domain.MdDomain::title).orEmpty().ifBlank { id }
        }

    override fun coalesceOnto(previous: Delta): Delta? =
        if (previous is MdElementsDelta && previous.coalesceKey == coalesceKey) copy(changes = previous.changes.then(changes))
        else null

    override fun undo(state: SchedulerState): SchedulerState =
        state.copy(mdElements = changes.applyToList(state.mdElements, forward = false) { it.id })

    override fun redo(state: SchedulerState): SchedulerState =
        state.copy(mdElements = changes.applyToList(state.mdElements, forward = true) { it.id })

    override fun commit(state: SchedulerState): SchedulerState =
        state.copy(mdElements = changes.applyToList(state.mdElements, forward = true, exact = true) { it.id })
}

/** User rule 2026-11-19: a change to the account's **presence ratio target evolutions**: [ChronosDelta]'s rule, the rows whole. */
internal data class PresenceEvolutionsDelta(
    val changes: EntryChanges<String, org.example.project.scheduler.domain.PresenceEvolution>,
    override val coalesceKey: String? = null,
) : Delta {
    constructor(
        before: List<org.example.project.scheduler.domain.PresenceEvolution>,
        after: List<org.example.project.scheduler.domain.PresenceEvolution>,
        coalesceKey: String? = null,
    ) : this(EntryChanges.ofList(before, after) { it.id }, coalesceKey)

    override val label: String
        get() = listLabel(changes.before.keys.toList(), changes.after.keys.toList(), "presence ratio target evolution")

    override val details: List<String>
        get() = changes.touched.map { id -> "presence ratio target evolution: " + ((changes.after[id] ?: changes.before[id])?.formula.orEmpty().ifBlank { id }) }

    override fun coalesceOnto(previous: Delta): Delta? =
        if (previous is PresenceEvolutionsDelta && previous.coalesceKey == coalesceKey) copy(changes = previous.changes.then(changes))
        else null

    override fun undo(state: SchedulerState): SchedulerState =
        state.copy(presenceEvolutions = changes.applyToList(state.presenceEvolutions, forward = false) { it.id })

    override fun redo(state: SchedulerState): SchedulerState =
        state.copy(presenceEvolutions = changes.applyToList(state.presenceEvolutions, forward = true) { it.id })

    override fun commit(state: SchedulerState): SchedulerState =
        state.copy(presenceEvolutions = changes.applyToList(state.presenceEvolutions, forward = true, exact = true) { it.id })
}

/** User rule 2026-11-25: a change to the contexts' defaults ([org.example.project.scheduler.domain.ContextDomain]): the rows whole. */
internal data class ContextDefaultsDelta(
    val changes: EntryChanges<String, org.example.project.scheduler.domain.ContextDefault>,
    override val coalesceKey: String? = null,
) : Delta {
    constructor(
        before: List<org.example.project.scheduler.domain.ContextDefault>,
        after: List<org.example.project.scheduler.domain.ContextDefault>,
    ) : this(EntryChanges.ofList(before, after) { it.id })

    override val label: String
        get() = "Context defaults"

    override val details: List<String>
        get() = changes.touched.map { id -> "context: " + (org.example.project.scheduler.domain.ContextDomain.context(id)?.title ?: id) }

    override fun coalesceOnto(previous: Delta): Delta? = null

    override fun undo(state: SchedulerState): SchedulerState =
        state.copy(contextDefaults = changes.applyToList(state.contextDefaults, forward = false) { it.id })

    override fun redo(state: SchedulerState): SchedulerState =
        state.copy(contextDefaults = changes.applyToList(state.contextDefaults, forward = true) { it.id })

    override fun commit(state: SchedulerState): SchedulerState =
        state.copy(contextDefaults = changes.applyToList(state.contextDefaults, forward = true, exact = true) { it.id })
}

/** User 2027-01-01: a change to the account's **audios**: [ChronosDelta]'s rule, the rows whole. */
internal data class AudiosDelta(
    val changes: EntryChanges<String, org.example.project.scheduler.domain.AudioElement>,
    override val coalesceKey: String? = null,
) : Delta {
    constructor(
        before: List<org.example.project.scheduler.domain.AudioElement>,
        after: List<org.example.project.scheduler.domain.AudioElement>,
        coalesceKey: String? = null,
    ) : this(EntryChanges.ofList(before, after) { it.id }, coalesceKey)

    override val label: String
        get() = listLabel(changes.before.keys.toList(), changes.after.keys.toList(), "audio")

    override val details: List<String>
        get() = changes.touched.map { id -> "audio: " + (changes.after[id] ?: changes.before[id])?.title.orEmpty().ifBlank { id } }

    override fun coalesceOnto(previous: Delta): Delta? =
        if (previous is AudiosDelta && previous.coalesceKey == coalesceKey) copy(changes = previous.changes.then(changes))
        else null

    override fun undo(state: SchedulerState): SchedulerState =
        state.copy(audios = changes.applyToList(state.audios, forward = false) { it.id })

    override fun redo(state: SchedulerState): SchedulerState =
        state.copy(audios = changes.applyToList(state.audios, forward = true) { it.id })

    override fun commit(state: SchedulerState): SchedulerState =
        state.copy(audios = changes.applyToList(state.audios, forward = true, exact = true) { it.id })
}

/** User 2027-01-01: a change to the account's **playlists**: [ChronosDelta]'s rule, the rows whole. */
internal data class PlaylistsDelta(
    val changes: EntryChanges<String, org.example.project.scheduler.domain.PlaylistElement>,
    override val coalesceKey: String? = null,
) : Delta {
    constructor(
        before: List<org.example.project.scheduler.domain.PlaylistElement>,
        after: List<org.example.project.scheduler.domain.PlaylistElement>,
        coalesceKey: String? = null,
    ) : this(EntryChanges.ofList(before, after) { it.id }, coalesceKey)

    override val label: String
        get() = listLabel(changes.before.keys.toList(), changes.after.keys.toList(), "playlist")

    override val details: List<String>
        get() = changes.touched.map { id -> "playlist: " + (changes.after[id] ?: changes.before[id])?.title.orEmpty().ifBlank { id } }

    override fun coalesceOnto(previous: Delta): Delta? =
        if (previous is PlaylistsDelta && previous.coalesceKey == coalesceKey) copy(changes = previous.changes.then(changes))
        else null

    override fun undo(state: SchedulerState): SchedulerState =
        state.copy(playlists = changes.applyToList(state.playlists, forward = false) { it.id })

    override fun redo(state: SchedulerState): SchedulerState =
        state.copy(playlists = changes.applyToList(state.playlists, forward = true) { it.id })

    override fun commit(state: SchedulerState): SchedulerState =
        state.copy(playlists = changes.applyToList(state.playlists, forward = true, exact = true) { it.id })
}

/** User rule 2026-11-01: a change to the account's **workplace setups**: [ChronosDelta]'s rule, the rows whole. */
internal data class WorkplaceSetupsDelta(
    val changes: EntryChanges<String, org.example.project.scheduler.domain.WorkplaceSetup>,
    override val coalesceKey: String? = null,
) : Delta {
    constructor(
        before: List<org.example.project.scheduler.domain.WorkplaceSetup>,
        after: List<org.example.project.scheduler.domain.WorkplaceSetup>,
        coalesceKey: String? = null,
    ) : this(EntryChanges.ofList(before, after) { it.id }, coalesceKey)

    override val label: String
        get() = listLabel(changes.before.keys.toList(), changes.after.keys.toList(), "workplace setup")

    override val details: List<String>
        get() = changes.touched.map { id -> "workplace setup: " + (changes.after[id] ?: changes.before[id])?.title.orEmpty().ifBlank { id } }

    override fun coalesceOnto(previous: Delta): Delta? =
        if (previous is WorkplaceSetupsDelta && previous.coalesceKey == coalesceKey) copy(changes = previous.changes.then(changes))
        else null

    override fun undo(state: SchedulerState): SchedulerState =
        state.copy(workplaceSetups = changes.applyToList(state.workplaceSetups, forward = false) { it.id })

    override fun redo(state: SchedulerState): SchedulerState =
        state.copy(workplaceSetups = changes.applyToList(state.workplaceSetups, forward = true) { it.id })

    override fun commit(state: SchedulerState): SchedulerState =
        state.copy(workplaceSetups = changes.applyToList(state.workplaceSetups, forward = true, exact = true) { it.id })
}

/**
 * PRD §18 Chronos: a change to the account's **chrono list** — a row added, struck off, or relabelled.
 * [TimersDelta]'s rule: it carries the rows whole, run state included, and never records a run transition.
 */
internal data class ChronosDelta(
    val changes: EntryChanges<String, org.example.project.scheduler.model.ChronoEntry>,
    override val coalesceKey: String? = null,
) : Delta {
    constructor(
        before: List<org.example.project.scheduler.model.ChronoEntry>,
        after: List<org.example.project.scheduler.model.ChronoEntry>,
        coalesceKey: String? = null,
    ) : this(EntryChanges.ofList(before, after) { it.id }, coalesceKey)

    override val label: String
        get() = listLabel(changes.before.keys.toList(), changes.after.keys.toList(), "chrono")

    override val details: List<String>
        get() {
            fun name(c: org.example.project.scheduler.model.ChronoEntry): String = c.label.ifBlank { "chrono" }
            return listDetails(changes.before, changes.after, ::name) { b, a ->
                if (b.label != a.label) listOf("label " + quoted(b.label) + " -> " + quoted(a.label)) else emptyList()
            }
        }

    override fun coalesceOnto(previous: Delta): Delta? =
        if (previous is ChronosDelta && previous.coalesceKey == coalesceKey) copy(changes = previous.changes.then(changes))
        else null

    override fun undo(state: SchedulerState): SchedulerState = state.copy(chronos = changes.applyToList(state.chronos, forward = false) { it.id })

    override fun redo(state: SchedulerState): SchedulerState = state.copy(chronos = changes.applyToList(state.chronos, forward = true) { it.id })

    override fun commit(state: SchedulerState): SchedulerState =
        state.copy(chronos = changes.applyToList(state.chronos, forward = true, exact = true) { it.id })
}

/**
 * The label an [AlarmsDelta] / [TimersDelta] reads under in the History window: what the user did to the
 * list, named after the [noun] the list holds. Rows are identified by id, so a row edited in place is neither
 * an add nor a removal however much of it changed.
 */
private fun listLabel(before: List<String>, after: List<String>, noun: String): String {
    val added = after.count { it !in before }
    val removed = before.count { it !in after }
    return when {
        added > 0 && removed == 0 -> "Add " + noun
        removed > 0 && added == 0 -> "Remove " + noun
        added > 0 || removed > 0 -> "Change " + noun + "s"
        else -> "Edit " + noun
    }
}

/** PRD §18: the per-row lines an [AlarmsDelta] shows under its label — one per row added, removed or edited. */
private fun alarmDetails(
    before: List<org.example.project.scheduler.model.AlarmEntry>,
    after: List<org.example.project.scheduler.model.AlarmEntry>,
): List<String> {
    fun name(a: org.example.project.scheduler.model.AlarmEntry): String =
        hhmmOfDay(a.timeOfDayMinutes) + if (a.label.isBlank()) "" else " " + a.label
    return listDetails(before.associateBy { it.id }, after.associateBy { it.id }, ::name) { b, a ->
        buildList {
            if (b.timeOfDayMinutes != a.timeOfDayMinutes)
                add("time " + hhmmOfDay(b.timeOfDayMinutes) + " -> " + hhmmOfDay(a.timeOfDayMinutes))
            if (b.label != a.label) add("label " + quoted(b.label) + " -> " + quoted(a.label))
            if (b.days != a.days) add("days " + dayInitials(b.days) + " -> " + dayInitials(a.days))
            if (b.soundSeconds != a.soundSeconds)
                add("rings for " + b.soundSeconds + " s -> " + a.soundSeconds + " s")
            addAll(alertChanges(b.alert, a.alert))
            if (b.repeats != a.repeats) add("repeat " + onOff(b.repeats) + " -> " + onOff(a.repeats))
            if (b.enabled != a.enabled) add(onOff(b.enabled) + " -> " + onOff(a.enabled))
        }
    }
}

/** PRD §18: the per-row lines a [TimersDelta] shows under its label. The run state is carried, never listed. */
private fun timerDetails(
    before: List<org.example.project.scheduler.model.TimerEntry>,
    after: List<org.example.project.scheduler.model.TimerEntry>,
): List<String> {
    fun name(t: org.example.project.scheduler.model.TimerEntry): String =
        TimerDomain.formatDuration(t.durationSeconds) + if (t.label.isBlank()) "" else " " + t.label
    return listDetails(before.associateBy { it.id }, after.associateBy { it.id }, ::name) { b, a ->
        buildList {
            if (b.durationSeconds != a.durationSeconds)
                add(
                    "duration " + TimerDomain.formatDuration(b.durationSeconds) + " -> " +
                        TimerDomain.formatDuration(a.durationSeconds),
                )
            if (b.label != a.label) add("label " + quoted(b.label) + " -> " + quoted(a.label))
            if (b.soundSeconds != a.soundSeconds)
                add("rings for " + b.soundSeconds + " s -> " + a.soundSeconds + " s")
            addAll(alertChanges(b.alert, a.alert))
            if (b.goesNegative != a.goesNegative) add("below zero " + onOff(b.goesNegative) + " -> " + onOff(a.goesNegative))
        }
    }
}

/**
 * PRD §11: the lines one row's **alert block** contributes to a History Unit's details — the four channels
 * and the chosen sound, each named only when it moved.
 *
 * One function for the alarms, the timers and the reminders, for the same reason there is one
 * [org.example.project.scheduler.model.AlertSettings]: three spellings of "vibrate off -> on" would be three
 * things to keep in step, and the History window is exactly where a drift between them would show.
 */
private fun alertChanges(
    before: org.example.project.scheduler.model.AlertSettings,
    after: org.example.project.scheduler.model.AlertSettings,
): List<String> = buildList {
    if (before.sound != after.sound) add("sound " + onOff(before.sound) + " -> " + onOff(after.sound))
    // The sound's NAME is worth a line only where the sound is actually on at one end of the change: a row
    // that is silent at both ends changed nothing the user can hear.
    if (before.tone != after.tone && (before.sound || after.sound))
        add("sound " + before.tone.label + " -> " + after.tone.label)
    if (before.voice != after.voice) add("voice " + onOff(before.voice) + " -> " + onOff(after.voice))
    if (before.notification != after.notification)
        add("notification " + onOff(before.notification) + " -> " + onOff(after.notification))
    if (before.vibrate != after.vibrate)
        add("vibrate " + onOff(before.vibrate) + " -> " + onOff(after.vibrate))
}

/**
 * The shared shape of both lists' [Delta.details]: one line per row added, one per row removed, and one per
 * row that stayed and changed — that last one naming the row and then the fields [fieldChanges] found. A row
 * whose only change is one this delta does not list (a timer started while its label was being typed) yields
 * no line rather than an empty one.
 */
private fun <T> listDetails(
    before: Map<String, T>,
    after: Map<String, T>,
    name: (T) -> String,
    fieldChanges: (T, T) -> List<String>,
): List<String> = buildList {
    for ((id, row) in after) if (id !in before) add("added " + name(row))
    for ((id, row) in before) if (id !in after) add("removed " + name(row))
    for ((id, b) in before) {
        val a = after[id] ?: continue
        if (a == b) continue
        val changes = fieldChanges(b, a)
        if (changes.isNotEmpty()) add(name(b) + ": " + changes.joinToString(", "))
    }
}

/** `hh:mm` of a minutes-since-midnight time of day, for the alarm detail lines. */
private fun hhmmOfDay(minutes: Int): String {
    val h = (minutes / 60) % 24
    val m = minutes % 60
    return h.toString().padStart(2, '0') + ":" + m.toString().padStart(2, '0')
}

/** The alarm's ringing days as the window draws them (`MTWTFSS` order), or `none` for an empty set. */
private fun dayInitials(days: Set<kotlinx.datetime.DayOfWeek>): String =
    if (days.isEmpty()) {
        "none"
    } else {
        kotlinx.datetime.DayOfWeek.entries
            .filter { it in days }
            .joinToString("") { it.name.take(1) }
    }

private fun quoted(text: String): String = "\"" + text + "\""

private fun onOff(value: Boolean): String = if (value) "on" else "off"

// ---------------------------------------------------------------------------
// PRD §5/§6 History Manager: per-delta "all the data" lines. Each derives the concrete changes of a unit
// from its own before/after data so the history window can list them under the unit's label.
// ---------------------------------------------------------------------------

/** The task title shown for [cellId] in a snapshot ("∅" for an empty / task-less cell). */
private fun TreeSnapshot.cellTitle(cellId: CellId): String =
    cells[cellId]?.taskId?.let { tasks[it]?.title }?.takeIf { it.isNotBlank() } ?: "∅"

/** Whether [cellId] carries authored content (a task with a non-blank title) in this snapshot. */
private fun TreeSnapshot.cellHasContent(cellId: CellId): Boolean =
    cells[cellId]?.taskId?.let { tasks[it]?.title }?.isNotBlank() == true

/**
 * Specifics of a tree mutation: added / removed / renamed cells, and changed weights or task fields.
 * Added / removed *empty* cells are auto-expansion scaffolding (PRD §4: the hidden sub-list placeholder
 * and the trailing sibling placeholder), not authored content — they are deduced from the populated
 * cells and re-derived on undo/redo, so they are not listed as part of the unit's delta.
 */
private fun treeDiffLines(diff: TreeDiff): List<String> {
    val lines = mutableListOf<String>()
    fun title(cells: Map<CellId, Cell>, tasks: Map<TaskId, Task>, id: CellId): String =
        cells[id]?.taskId?.let { tasks[it]?.title }?.takeIf { it.isNotBlank() } ?: "∅"
    val c = diff.cells
    val t = diff.tasks
    (c.after.keys - c.before.keys).map { title(c.after, t.after, it) }.filter { it != "∅" }.forEach { lines += "+ cell \"$it\"" }
    (c.before.keys - c.after.keys).map { title(c.before, t.before, it) }.filter { it != "∅" }.forEach { lines += "− cell \"$it\"" }
    (c.before.keys intersect c.after.keys).forEach { id ->
        // A cell that now points at another task (a title typed into an empty cell creates one) reads as its title.
        val bt = title(c.before, t.before, id)
        val at = title(c.after, t.after, id)
        if (c.before.getValue(id).taskId != c.after.getValue(id).taskId && bt != at) lines += "\"$bt\" → \"$at\""
        val bw = c.before.getValue(id).priorityWeights
        val aw = c.after.getValue(id).priorityWeights
        if (bw != aw) lines += "weights \"${title(c.after, t.after, id)}\": $bw → $aw"
    }
    (t.before.keys intersect t.after.keys).forEach { id ->
        val b = t.before.getValue(id)
        val a = t.after.getValue(id)
        if (b.title != a.title) lines += "\"${b.title.ifBlank { "∅" }}\" → \"${a.title.ifBlank { "∅" }}\""
        if (b.minimumMinutes != a.minimumMinutes) lines += "min \"${a.title}\": ${b.minimumMinutes} → ${a.minimumMinutes} min"
        if (b.scheduleUnit != a.scheduleUnit) lines += "schedule unit \"${a.title}\": ${b.scheduleUnit.size} → ${a.scheduleUnit.size} step(s)"
        if (b.text != a.text) lines += "text \"${a.title}\": ${b.text.length} → ${a.text.length} char(s)"
    }
    (diff.lists.before.keys intersect diff.lists.after.keys).forEach { id ->
        val bc = diff.lists.before.getValue(id).weightColumns
        val ac = diff.lists.after.getValue(id).weightColumns
        if (bc != ac) lines += "columns: $bc → $ac"
    }
    return lines
}

/** Specifics of a selection change: which cell is the main and how many cells are selected. */
private fun selectionDiffLines(before: SchedulerSelection, after: SchedulerSelection): List<String> {
    val lines = mutableListOf<String>()
    if (before.main != after.main) {
        lines += "main: ${before.main?.value ?: "—"} → ${after.main?.value ?: "—"}"
    }
    if (before.selected != after.selected) {
        lines += "selected: ${before.selected.size} → ${after.selected.size} cell(s)"
    }
    return lines
}

/** Specifics of a panel-list change: added (+), removed (−) and modified (~) blocks, with title + time. */
private fun panelDiffLines(changes: EntryChanges<String, TaskPanel>): List<String> {
    val lines = mutableListOf<String>()
    val beforeById = changes.before
    val afterById = changes.after
    (afterById.keys - beforeById.keys).forEach { lines += "+ ${panelSummary(afterById.getValue(it))}" }
    (beforeById.keys - afterById.keys).forEach { lines += "− ${panelSummary(beforeById.getValue(it))}" }
    (beforeById.keys intersect afterById.keys).forEach { id ->
        val a = afterById.getValue(id)
        if (beforeById.getValue(id) != a) lines += "~ ${panelSummary(a)}"
    }
    return lines
}

private fun panelSummary(panel: TaskPanel): String =
    "${panel.title.ifBlank { SchedulerDomain.UNTITLED_LABEL }}  ${formatPanelRange(panel.startEpochMillis, panel.endEpochMillis)}"

private fun formatPanelRange(startMillis: Long, endMillis: Long): String {
    val tz = TimeZone.currentSystemDefault()
    fun hm(millis: Long): String {
        val t = Instant.fromEpochMilliseconds(millis).toLocalDateTime(tz)
        return t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')
    }
    return if (startMillis == endMillis) hm(startMillis) else "${hm(startMillis)}–${hm(endMillis)}"
}

/**
 * PRD §6 (user rule 2026-10-01): a change to something `App` keeps outside the state — a Search window's configuration,
 * a window's layout, the lateral menu's buttons — named by [key], with its value before and after as `App` encodes it.
 * Committing changes nothing here (`App` made the change); undo and redo queue the value back for `App`
 * ([SchedulerState.withExternalRestore]), which puts it back three-way.
 */
internal data class ExternalDelta(
    val key: String,
    val before: String?,
    val after: String?,
    override val label: String,
    override val coalesceKey: String? = null,
    /**
     * User rule 2026-11-20: a keystroke of a Search window's bar ([ExternalKeys.SEARCH_TEXT]) the user did something else
     * before — scrolled, clicked, moved the caret, left the bar, walked the history. The text BEFORE it is then one the
     * user left the bar at: a stop of the bar's pin ([SchedulerReducer.searchTextStep]). Persisted: a scroll leaves no unit,
     * so nothing else could tell it afterwards.
     */
    val runStart: Boolean = false,
) : Delta {
    override val details: List<String>
        get() = listOf(key)

    /**
     * A keystroke of a Search bar, or the keyboard moving to a pop-up, is this device's view alone: never pushed, no
     * reason for a push ([Delta.synced]).
     */
    private val keystroke: Boolean get() = key.startsWith(ExternalKeys.SEARCH_TEXT) || key == ExternalKeys.POPUP

    override val localOnly: Boolean get() = keystroke

    override val synced: Boolean get() = !keystroke

    override fun coalesceOnto(previous: Delta): Delta? =
        if (previous is ExternalDelta && previous.key == key && previous.coalesceKey == coalesceKey) copy(before = previous.before)
        else null

    override fun undo(state: SchedulerState): SchedulerState = state.withExternalRestore(key, from = after, to = before)

    override fun redo(state: SchedulerState): SchedulerState = state.withExternalRestore(key, from = before, to = after)

    override fun commit(state: SchedulerState): SchedulerState = state
}

/**
 * PRD §6 (user rule 2026-10-01): an **account setting** — what one of them changed of the kinds of period ([kinds],
 * the list before and after), their drawings ([styles]), the combination rules ([combinations]), the categories
 * ([categories]), the two switches ([notifications], [voice]), and the tree and the panels it reached as well
 * (deleting a period takes every task's value for it and every period of it). Undone and redone three-way, piece by
 * piece, like every unit (`persistence.md` § *One history, per-device undo*).
 */
internal data class SettingsDelta(
    override val label: String,
    val kinds: Pair<List<String>, List<String>>? = null,
    val styles: EntryChanges<String, PeriodKindStyle> = EntryChanges(emptyMap(), emptyMap()),
    val combinations: EntryChanges<String, org.example.project.scheduler.domain.PeriodCombination> = EntryChanges(emptyMap(), emptyMap()),
    val categories: EntryChanges<org.example.project.scheduler.model.CategoryId, org.example.project.scheduler.model.Category> =
        EntryChanges(emptyMap(), emptyMap()),
    val notifications: Pair<Boolean, Boolean>? = null,
    val voice: Pair<Boolean, Boolean>? = null,
    val tree: TreeDiff? = null,
    val panels: EntryChanges<String, TaskPanel> = EntryChanges(emptyMap(), emptyMap()),
    override val coalesceKey: String? = null,
    /** The other settings it moved, entry by entry ([org.example.project.scheduler.persistence.SettingEntries]). */
    val values: EntryChanges<String, String> = EntryChanges(emptyMap(), emptyMap()),
) : Delta {
    fun isEmpty(): Boolean =
        kinds == null && styles.isEmpty() && combinations.isEmpty() && categories.isEmpty() && notifications == null &&
            voice == null && (tree == null || tree.isEmpty()) && panels.isEmpty() && values.isEmpty()

    override val localOnly: Boolean
        get() =
            !values.isEmpty() && values.touched.all { it in org.example.project.scheduler.persistence.SettingEntries.LOCAL_ONLY } &&
                kinds == null && styles.isEmpty() && combinations.isEmpty() && categories.isEmpty() && notifications == null &&
                voice == null && (tree == null || tree.isEmpty()) && panels.isEmpty()

    override val details: List<String>
        get() = buildList {
            kinds?.let { (b, a) -> (a - b.toSet()).forEach { add("period added: $it") }; (b - a.toSet()).forEach { add("period removed: $it") } }
            styles.touched.forEach { add("drawing: $it") }
            combinations.touched.forEach { add("combination: $it") }
            categories.touched.forEach { id -> add("category: " + (categories.after[id] ?: categories.before[id])?.title) }
            notifications?.let { add("notifications: ${it.first} → ${it.second}") }
            voice?.let { add("voice: ${it.first} → ${it.second}") }
            tree?.let { if (!it.isEmpty()) add("tasks") }
            if (!panels.isEmpty()) add("${panels.touched.size} period(s) on the calendar")
            values.touched.forEach { add("setting: $it") }
        }

    override fun coalesceOnto(previous: Delta): Delta? =
        if (previous is SettingsDelta && previous.coalesceKey == coalesceKey && tree == null && previous.tree == null) {
            copy(
                kinds = mergePair(previous.kinds, kinds),
                styles = previous.styles.then(styles),
                combinations = previous.combinations.then(combinations),
                categories = previous.categories.then(categories),
                notifications = mergePair(previous.notifications, notifications),
                voice = mergePair(previous.voice, voice),
                panels = previous.panels.then(panels),
                values = previous.values.then(values),
            )
        } else {
            null
        }

    private fun <T> mergePair(earlier: Pair<T, T>?, later: Pair<T, T>?): Pair<T, T>? =
        when {
            earlier == null -> later
            later == null -> earlier
            else -> earlier.first to later.second
        }

    private fun apply(state: SchedulerState, forward: Boolean, exact: Boolean): SchedulerState {
        var s = state
        kinds?.let { (b, a) ->
            val from = if (forward) b else a
            val to = if (forward) a else b
            s = s.copy(periodKinds = if (exact) to else rebaseIds(s.periodKinds, from, to) { true })
        }
        if (!styles.isEmpty()) s = s.copy(periodKindStyles = styles.applyTo(s.periodKindStyles, forward, exact))
        if (!combinations.isEmpty()) s = s.copy(periodCombinations = combinations.applyToList(s.periodCombinations, forward, exact) { it.id })
        if (!categories.isEmpty()) s = s.copy(categories = categories.applyToList(s.categories, forward, exact) { it.id })
        notifications?.let { (b, a) ->
            s = s.copy(notificationsEnabled = if (exact) (if (forward) a else b) else rebaseField(s.notificationsEnabled, if (forward) b else a, if (forward) a else b))
        }
        voice?.let { (b, a) ->
            s = s.copy(notificationVoiceEnabled = if (exact) (if (forward) a else b) else rebaseField(s.notificationVoiceEnabled, if (forward) b else a, if (forward) a else b))
        }
        tree?.let { if (!it.isEmpty()) s = it.applyTo(s, forward, exact) }
        if (!panels.isEmpty()) s = s.copy(panels = panels.applyToList(s.panels, forward, exact) { it.id })
        if (!values.isEmpty()) {
            val now = org.example.project.scheduler.persistence.SettingEntries.of(s)
            val next = values.applyTo(now, forward, exact)
            for (key in values.touched) if (now[key] != next[key]) s = org.example.project.scheduler.persistence.SettingEntries.with(s, key, next[key])
        }
        return s
    }

    override fun undo(state: SchedulerState): SchedulerState = apply(state, forward = false, exact = false)

    override fun redo(state: SchedulerState): SchedulerState = apply(state, forward = true, exact = false)

    override fun commit(state: SchedulerState): SchedulerState = apply(state, forward = true, exact = true)

    companion object {
        /** What [after] changed of [before]'s settings, tree and panels. The tree is diffed only when it moved. */
        fun of(before: SchedulerState, after: SchedulerState, label: String, coalesceKey: String? = null): SettingsDelta =
            SettingsDelta(
                label = label,
                kinds = (before.periodKinds to after.periodKinds).takeIf { it.first != it.second },
                styles = EntryChanges.of(before.periodKindStyles, after.periodKindStyles),
                combinations = EntryChanges.ofList(before.periodCombinations, after.periodCombinations) { it.id },
                categories = EntryChanges.ofList(before.categories, after.categories) { it.id },
                notifications = (before.notificationsEnabled to after.notificationsEnabled).takeIf { it.first != it.second },
                voice = (before.notificationVoiceEnabled to after.notificationVoiceEnabled).takeIf { it.first != it.second },
                tree =
                    if (before.cells === after.cells && before.lists === after.lists && before.tasks === after.tasks) null
                    else TreeDiff.of(before.captureTree(), after.captureTree()).takeIf { !it.isEmpty() },
                panels = if (before.panels === after.panels) EntryChanges(emptyMap(), emptyMap()) else EntryChanges.ofList(before.panels, after.panels) { it.id },
                coalesceKey = coalesceKey,
                values =
                    EntryChanges.of(
                        org.example.project.scheduler.persistence.SettingEntries.of(before),
                        org.example.project.scheduler.persistence.SettingEntries.of(after),
                    ),
            )
    }
}

/*
 * docs/general/window_row.md § *user edit errors* (user 2026-12-20): the tree's refusals, each through the one funnel
 * ([org.example.project.scheduler.domain.EditRefusal.refused]) — the state as it was, the change as it would have been to
 * show, and what to say. A null: the rule does not refuse this edit.
 */

private const val ONCE_PER_LIST: String = "a task stands once in a list (PRD §1 Constraint 1)"

/** [taskId] into [cellId] where Constraint 1 refuses it (Change Task's pick, [SchedulerIntent.AssignTaskId]). */
private fun assignRefusal(state: SchedulerState, cellId: CellId, taskId: TaskId): SchedulerState? {
    if (state.cells[cellId] == null || state.tasks[taskId] == null) return null
    if (SchedulerDomain.canAssignTaskId(state, cellId, taskId)) return null
    return org.example.project.scheduler.domain.EditRefusal.refused(
        state, applyAssignTaskId(state, cellId, taskId), "Not changed: already in this list",
        "${org.example.project.scheduler.domain.EditRefusal.quoted(state, taskId)} is already in this list, and $ONCE_PER_LIST",
    )
}

/** [taskIds] under [parentTaskId] where Constraint 1 refuses one of them ([SchedulerIntent.AddTaskPath]: one task). */
private fun addPathRefusal(state: SchedulerState, taskIds: List<TaskId>, parentTaskId: TaskId?): SchedulerState? {
    if (state.editSession != null) return null
    var forced = state
    val refused = mutableListOf<TaskId>()
    for (taskId in taskIds.distinct()) {
        val added = applyAddTaskPath(forced, taskId, parentTaskId)
        if (added != null) forced = added
        else applyAddTaskPath(forced, taskId, parentTaskId, force = true)?.let { forced = it; refused += taskId }
    }
    if (refused.isEmpty()) return null
    val names = refused.joinToString(", ") { org.example.project.scheduler.domain.EditRefusal.quoted(state, it) }
    val under = parentTaskId?.let { "under " + org.example.project.scheduler.domain.EditRefusal.quoted(state, it) } ?: "at the top level"
    return org.example.project.scheduler.domain.EditRefusal.refused(
        state, forced, "Not added: already in this list",
        "$names already ${if (refused.size == 1) "stands" else "stand"} $under, and $ONCE_PER_LIST",
    )
}

/** [cellId] taken out where it is its task's last place ([SchedulerIntent.RemoveTaskPath]). */
private fun lastPathRefusal(state: SchedulerState, cellId: CellId): SchedulerState? {
    if (state.editSession != null) return null
    val taskId = state.cells[cellId]?.taskId ?: return null
    val delta = removeTaskPathDelta(state, cellId, force = true) ?: return null
    return org.example.project.scheduler.domain.EditRefusal.refused(
        state, delta.commit(state), "Not removed: its last place",
        "this is the last place of ${org.example.project.scheduler.domain.EditRefusal.quoted(state, taskId)}: without it the task " +
            "would stand nowhere. Deleting the task is its own gesture (its actions' \"Delete\")",
    )
}

/** [cellId]'s task already stands in [targetListId], out of what moves. */
private fun twiceIn(state: SchedulerState, cellId: CellId, targetListId: CellListId, moving: Set<CellId>): Boolean {
    val taskId = state.cells[cellId]?.taskId ?: return false
    return state.lists[targetListId]?.cellIds.orEmpty().any { it !in moving && state.cells[it]?.taskId == taskId }
}

/** A cross-list move [canMoveTaskIntoList][SchedulerDomain.canMoveTaskIntoList] refuses for [cellId]; [moved] is it made (null: not shown). */
private fun moveRefusal(state: SchedulerState, cellId: CellId, targetListId: CellListId, moving: Set<CellId>, moved: SchedulerState?): SchedulerState {
    val name = org.example.project.scheduler.domain.EditRefusal.quoted(state, state.cells[cellId]?.taskId)
    return if (twiceIn(state, cellId, targetListId, moving)) {
        org.example.project.scheduler.domain.EditRefusal.refused(state, moved, "Not moved: already in this list", "$name is already in the list it was dropped into, and $ONCE_PER_LIST")
    } else {
        org.example.project.scheduler.domain.EditRefusal.refused(
            state, moved, "Not moved: it would leave the tree",
            "these are the last places of $name, and moved under its own sub-tree it would stand nowhere the tree reaches",
        )
    }
}
