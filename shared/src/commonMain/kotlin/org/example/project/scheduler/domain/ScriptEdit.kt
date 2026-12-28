package org.example.project.scheduler.domain

import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.ScriptInWords.Does
import org.example.project.scheduler.domain.ScriptInWords.Line
import org.example.project.scheduler.domain.ScriptInWords.When
import org.example.project.scheduler.model.RulePlacement
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.ruleline.Event
import org.example.project.scheduler.state.SchedulerState

/**
 * **What the user changes in the generated script** (`docs/scheduler/scheduler requirements.md`: *"The generated script is
 * changed only when the generator finds a new one or the user edits it"*), read off the text they were shown and what they
 * made of it ([of]); and what one of its instructions does the instant it is done ([done]).
 *
 * Both change the plan's own runs ([onPlan]) and nothing else, and the instantaneous scheduler then holds the result to
 * the rules and to what the user added on the line (`SchedulerReducer`) — *"Edits from the user … win over what is on the
 * line. The fewest older elements are changed."* Where the rules leave nothing of the edit, it is refused ([unmet]).
 */
object ScriptEdit {
    /** Where tasks are put on what the script places, and where they are taken off it. Instants. */
    data class Placed(
        val put: Map<TaskId, List<TaskTimeRange>> = emptyMap(),
        val taken: Map<TaskId, List<TaskTimeRange>> = emptyMap(),
    ) {
        val isEmpty: Boolean get() = put.isEmpty() && taken.isEmpty()
    }

    /** An edited text, read against the script in force. */
    data class Edited(
        val placed: Placed,
        /** The generator's own instructions that stay ([GeneratedScript.waiting]). */
        val waiting: List<Event>,
        /** The user's, that wait for their trigger ([GeneratedScript.users]). */
        val users: List<Event>,
    )

    /** What differs by less is one instant: the text is written to the second. */
    private const val SECOND = 1000L

    private val TaskTimeRange.length: Long get() = endEpochMillis - startEpochMillis

    /**
     * What [after] — the user's version of [before], the text written at [shownAtMillis] — changes of the script in force
     * on [state] at [nowMillis]. Only what differs between the two is a change: what a generator published since keeps its
     * place. Null: nothing differs. Throws [ScriptRefused] where the app does not take it.
     */
    fun of(
        before: String,
        after: String,
        state: SchedulerState,
        shownAtMillis: Long,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Edited? {
        val names = ScriptInWords.Names(state)
        val read = ScriptInWords.read(after, state, shownAtMillis, timeZone)
        val shown =
            try {
                ScriptInWords.read(before, state, shownAtMillis, timeZone)
            } catch (e: ScriptRefused) {
                throw ScriptRefused(null, "a task it names was renamed or removed since this text was written: open the script again")
            }
        fun executesNow(l: Line): Boolean {
            val from = l.whenever as? When.From ?: return false
            return l.does is Does.Edit && from.millis <= nowMillis && (from.until == null || from.until > nowMillis)
        }
        val placed = placedDifferently(shown.filter(::executesNow), read.filter(::executesNow), state, names, nowMillis, timeZone)

        // The instructions that wait: those the user took out leave the script in force, those they wrote join it.
        val script = state.script
        val removed = read.fold(shown.filterNot(::executesNow)) { left, l -> left.minusFirst { it.said == l.said } }
        val added = shown.fold(read.filterNot(::executesNow)) { left, l -> left.minusFirst { it.said == l.said } }
        if (placed.isEmpty && removed.isEmpty() && added.isEmpty()) return null
        var own = ScriptInWords.linesOf(script.waiting, script.originMillis)
        var mine = ScriptInWords.linesOf(script.users, script.originMillis)
        for (r in removed) {
            (r.does as? Does.Edit)?.let { if (!ScriptInWords.isTask(it.kind)) throw ScriptRefused(null, reserved(names, it.kind)) }
            when {
                mine.any { it.said == r.said } -> mine = mine.minusFirst { it.said == r.said }
                own.any { it.said == r.said } -> own = own.minusFirst { it.said == r.said }
                // The generator published another instant since: it is that instruction all the same.
                asksAtAnInstant(r) -> own = own.filterNot(::asksAtAnInstant)
            }
        }
        for (a in added) {
            checkWaiting(a, names, nowMillis)
            if (asksAtAnInstant(a) && (a.whenever as When.From).millis <= nowMillis) own = listOf(a) + own else mine = mine + a
        }
        return Edited(placed, ScriptInWords.eventsOf(own, script.originMillis), ScriptInWords.eventsOf(mine, script.originMillis))
    }

    private fun asksAtAnInstant(l: Line) = l.whenever is When.From && l.does == Does.RunGenerator

    private fun <T> List<T>.minusFirst(what: (T) -> Boolean): List<T> {
        val i = indexOfFirst(what)
        return if (i < 0) this else filterIndexed { j, _ -> j != i }
    }

    private fun reserved(names: ScriptInWords.Names, kind: String) =
        if (kind == ScriptOfPlan.kindOfPeriod(PeriodKinds.SLEEP)) "the script neither adds nor removes ${names.nameOf(kind)}: your settings and the calendar do"
        else "the script places ${names.nameOf(kind)} only where a rule requires it: change the rules, not the script"

    private fun notWhole(name: String) = "the script places a task at 100 % only; where $name is at less, your own rules put it: change them"

    /** An instruction the user wrote that is not done yet: one the app will be able to do. */
    private fun checkWaiting(l: Line, names: ScriptInWords.Names, nowMillis: Long) {
        fun refuse(why: String): Nothing = throw ScriptRefused(l.number, why)
        val w = l.whenever
        if (w == When.ProgramStarts) refuse("the program has started already")
        if (w is When.From && w.until != null && w.until <= nowMillis) refuse("the chip is past it already")
        val edit = l.does as? Does.Edit ?: return
        if (!ScriptInWords.isTask(edit.kind)) refuse(reserved(names, edit.kind))
        if (edit.percent != ScriptInWords.PERCENT_100) refuse(notWhole(names.nameOf(edit.kind)))
        if (w == When.RulesEdited) refuse("an edit of the rules runs the generator, and nothing else")
        if (w is When.From && !edit.fromChip && edit.ranges.all { it.endEpochMillis <= w.millis }) {
            refuse("it would be left of the chip by then, and a script never changes that side")
        }
    }

    /** What [after] places and [before] does not, and the reverse: edits already done where the chip is. */
    private fun placedDifferently(
        before: List<Line>,
        after: List<Line>,
        state: SchedulerState,
        names: ScriptInWords.Names,
        nowMillis: Long,
        timeZone: TimeZone,
    ): Placed {
        fun edits(lines: List<Line>) = lines.map { it.does as Does.Edit }
        // The line of [after] that says [kind] on [ranges]: what a refusal names.
        fun lineOf(kind: String, ranges: List<TaskTimeRange>? = null): Int? {
            val old = before.mapTo(HashSet()) { it.does }
            val of = after.filter { l -> (l.does as Does.Edit).let { it.kind == kind && (ranges == null || SchedulerDomain.intersectRegions(at(it, nowMillis), ranges).isNotEmpty()) } }
            return (of.lastOrNull { it.does !in old } ?: of.lastOrNull())?.number
        }
        val was = executed(edits(before), nowMillis)
        val becomes = executed(edits(after), nowMillis)
        for (kind in (was.keys + becomes.keys).filterNot(ScriptInWords::isTask)) {
            if (was[kind].orEmpty() != becomes[kind].orEmpty()) throw ScriptRefused(lineOf(kind), reserved(names, kind))
        }
        fun below100(lines: List<Line>) = edits(lines).filter { it.put && it.percent != ScriptInWords.PERCENT_100 }
        val partial = below100(before)
        (below100(after).toSet() - partial.toSet()).firstOrNull()?.let { throw ScriptRefused(lineOf(it.kind), notWhole(names.nameOf(it.kind))) }
        (partial.toSet() - below100(after).toSet()).firstOrNull()?.let { throw ScriptRefused(lineOf(it.kind), notWhole(names.nameOf(it.kind))) }
        for (take in edits(after).filter { !it.put }) {
            if (partial.any { it.kind == take.kind && SchedulerDomain.intersectRegions(at(it, nowMillis), at(take, nowMillis)).isNotEmpty() }) {
                throw ScriptRefused(lineOf(take.kind), notWhole(names.nameOf(take.kind)))
            }
        }

        val until = state.script.untilMillis
        fun ahead(kind: String, ranges: List<TaskTimeRange>): List<TaskTimeRange> {
            val right = ranges.mapNotNull { TaskTimeRange(maxOf(it.startEpochMillis, nowMillis), it.endEpochMillis).takeIf { r -> r.length > 0 } }
            if (ranges.isNotEmpty() && right.isEmpty()) {
                throw ScriptRefused(lineOf(kind, ranges), "it is left of the chip, and a script never changes that side")
            }
            return right
        }
        val put = LinkedHashMap<TaskId, List<TaskTimeRange>>()
        val taken = LinkedHashMap<TaskId, List<TaskTimeRange>>()
        for (kind in (was.keys + becomes.keys).filter(ScriptInWords::isTask)) {
            val more = ahead(kind, SchedulerDomain.subtractRegions(becomes[kind].orEmpty(), was[kind].orEmpty()))
            val less = ahead(kind, SchedulerDomain.subtractRegions(was[kind].orEmpty(), becomes[kind].orEmpty()))
            if (more.isEmpty() && less.isEmpty()) continue
            val task = names.taskOf(kind) ?: continue
            (more + less).filter { it.endEpochMillis > until + SECOND }.takeIf { it.isNotEmpty() }?.let { far ->
                throw ScriptRefused(
                    lineOf(kind, far),
                    "the big scheduler has not come past ${ScriptInWords.instantText(until, nowMillis, timeZone)} yet, and lays it again when it does: write \"if the chip is at or after …, then put …\" for later, or add a block on the calendar",
                )
            }
            if (more.isNotEmpty()) put[task] = more
            if (less.isNotEmpty()) taken[task] = less
        }
        return Placed(put, taken)
    }

    /** The instants [edit] is about, done with the chip at [chipMillis]. */
    private fun at(edit: Does.Edit, chipMillis: Long): List<TaskTimeRange> =
        if (edit.fromChip) edit.ranges.map { TaskTimeRange(chipMillis + it.startEpochMillis, chipMillis + it.endEpochMillis) } else edit.ranges

    /** Where each element is once [edits] are done in order on [from]: a task put takes the place of the tasks there. */
    private fun executed(edits: List<Does.Edit>, chipMillis: Long, from: Map<String, List<TaskTimeRange>> = emptyMap()): Map<String, List<TaskTimeRange>> {
        val on = LinkedHashMap(from)
        for (e in edits) {
            if (e.put && e.percent != ScriptInWords.PERCENT_100) continue // (the user's own rules': compared as they are)
            val ranges = at(e, chipMillis)
            if (!e.put) {
                on[e.kind] = SchedulerDomain.subtractRegions(on[e.kind].orEmpty(), ranges)
                continue
            }
            if (ScriptInWords.isTask(e.kind)) {
                for ((kind, there) in on.toList()) {
                    if (kind != e.kind && ScriptInWords.isTask(kind)) on[kind] = SchedulerDomain.subtractRegions(there, ranges)
                }
            }
            on[e.kind] = SchedulerDomain.mergeOccupied(on[e.kind].orEmpty() + ranges)
        }
        return on
    }

    /**
     * What the edits of [events] do on [plan], done in order: each with the chip where it was when its trigger was met
     * ([chipOf]) — *"If the program was put to sleep, when it wakes up, the chip is at the position it would have been if it
     * had moved continuously"* — and, whenever that is, only right of [nowMillis].
     */
    fun done(events: List<Event>, originMillis: Long, plan: List<RulePlacement>, state: SchedulerState, nowMillis: Long, chipOf: (Event) -> Long): Placed {
        val names = ScriptInWords.Names(state)
        val was = plan.groupBy({ ScriptOfPlan.kindOfTask(it.taskId.value) }, { TaskTimeRange(it.startMillis, it.endMillis) })
        var becomes: Map<String, List<TaskTimeRange>> = was
        for (e in events) {
            becomes = executed(ScriptInWords.linesOf(listOf(e), originMillis).mapNotNull { it.does as? Does.Edit }, chipOf(e), becomes)
        }
        val right = listOf(TaskTimeRange(nowMillis, ScriptInWords.NO_END))
        fun differs(a: Map<String, List<TaskTimeRange>>, b: Map<String, List<TaskTimeRange>>) =
            a.keys.filter(ScriptInWords::isTask).mapNotNull { kind ->
                val more = SchedulerDomain.intersectRegions(SchedulerDomain.subtractRegions(a.getValue(kind), b[kind].orEmpty()), right)
                names.taskOf(kind)?.takeIf { more.isNotEmpty() }?.let { it to more }
            }.toMap()
        return Placed(put = differs(becomes, was), taken = differs(was, becomes))
    }

    /**
     * [plan] with [placed] done on it, and where nobody is any more ([GeneratedScript.leftEmpty], [leftEmpty] until now).
     * What is less than a second long, or that far apart, is the text's rounding: nothing, and one instant.
     */
    fun onPlan(plan: List<RulePlacement>, leftEmpty: List<TaskTimeRange>, placed: Placed): Pair<List<RulePlacement>, List<TaskTimeRange>> {
        if (placed.isEmpty) return plan to leftEmpty
        val crumbs = ArrayList<TaskTimeRange>()
        val runs = ArrayList<RulePlacement>()
        for (run in plan) {
            val range = TaskTimeRange(run.startMillis, run.endMillis)
            val cuts = placed.taken[run.taskId].orEmpty() + placed.put.filterKeys { it != run.taskId }.values.flatten()
            val pieces = SchedulerDomain.subtractRegions(listOf(range), cuts)
            if (pieces.singleOrNull() == range) {
                runs += run
                continue
            }
            for (p in pieces) if (p.length < SECOND) crumbs += p else runs += run.within(p)
        }
        for ((task, ranges) in placed.put) ranges.forEach { runs += RulePlacement(task, it.startEpochMillis, it.endEpochMillis, null) }
        val empty = SchedulerDomain.subtractRegions(
            SchedulerDomain.mergeOccupied(leftEmpty + placed.taken.values.flatten() + crumbs),
            runs.map { TaskTimeRange(it.startMillis, it.endMillis) },
        )
        // Two neighbours of the plan the text puts at one second meet there.
        val starts = (runs.map { it.startMillis } + empty.map { it.startEpochMillis }).sorted()
        fun met(end: Long): Long {
            val i = starts.binarySearch(end).let { if (it < 0) -it - 1 else it }
            return starts.getOrNull(i)?.takeIf { it - end < SECOND } ?: end
        }
        return runs.map { it.copy(endMillis = met(it.endMillis)) }.sortedBy { it.startMillis } to
            empty.map { it.copy(endEpochMillis = met(it.endEpochMillis)) }.filter { it.length >= SECOND }
    }

    private fun RulePlacement.within(range: TaskTimeRange): RulePlacement = copy(
        startMillis = range.startEpochMillis,
        endMillis = range.endEpochMillis,
        alternativeTaskId = alternativeSpans.lastOrNull { it.fromMillis <= range.startEpochMillis }.let { if (it == null) alternativeTaskId else it.taskId },
        alternativeSpans = alternativeSpans.filter { it.fromMillis > range.startEpochMillis && it.fromMillis < range.endEpochMillis },
    )

    /**
     * Why [panels], what the rules and the user's own blocks let stand of the edit [placed], is not that edit; null: it is.
     * A task put where it may stand for a part of it is put there; put where it may stand nowhere, it is refused — and so is
     * one taken off where a rule puts it back.
     */
    fun unmet(
        placed: Placed,
        leftEmpty: List<TaskTimeRange>,
        panels: List<TaskPanel>,
        state: SchedulerState,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): String? {
        fun standing(task: TaskId) = panels.filter { it.taskId == task && SchedulerDomain.isScheduledRun(it) && it.endEpochMillis > nowMillis }
            .flatMap { SchedulerDomain.subtractRegions(listOf(TaskTimeRange(it.startEpochMillis, it.endEpochMillis)), it.heldAtLine) }
        fun at(millis: Long) = ScriptInWords.instantText(millis, nowMillis, timeZone)
        fun over(r: TaskTimeRange) = "(${at(r.startEpochMillis)}, ${at(r.endEpochMillis)}]"
        for ((task, ranges) in placed.put) {
            val stands = standing(task)
            val nowhere = ranges.firstOrNull { SchedulerDomain.intersectRegions(listOf(it), stands).isEmpty() } ?: continue
            return "${EditRefusal.quoted(state, task)} cannot be on ${over(nowhere)}: a rule, or what you added on the calendar, keeps it off"
        }
        for ((task, ranges) in placed.taken) {
            val back = SchedulerDomain.intersectRegions(SchedulerDomain.intersectRegions(ranges, leftEmpty), standing(task)).firstOrNull { it.length >= SECOND } ?: continue
            return "a rule puts ${EditRefusal.quoted(state, task)} on ${over(back)}: change that rule, not the script"
        }
        return null
    }
}
