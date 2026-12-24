package org.example.project.levels

import kotlin.random.Random
import kotlin.test.assertEquals
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TimelineLevels
import org.example.project.scheduler.model.HiddenPanel
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.CompositeDelta
import org.example.project.scheduler.state.Delta
import org.example.project.scheduler.state.HistoryUnitId
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.PanelDelta
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

// What the user's edits of the calendar say is on the line, written from the sentences of `docs/scheduler/` alone and never from
// the app's code: what the random sessions of edits are checked against, slot by slot (`TimelineLevelsFuzzTest`, whose head
// comment says the rules, and `CalendarEditsOnTwoDevicesTest`).

internal val MIN = 60_000L
internal val SLOT = 5 * MIN
internal val SLOTS = 72 // six hours
internal val DAY = 24 * 60 * MIN
internal val pins = PanelPins(existence = true)
internal val kinds = listOf(PeriodKinds.NO_SCREEN, PeriodKinds.INACTIVITY, PeriodKinds.NO_COMPUTER_UNLOCKED, PeriodKinds.NO_PHONE_UNLOCKED)

/**
 * One block the user placed: what it is, the slots it stands on, whether it shares the width, its id, the turn it was put
 * there at, and its percentage.
 */
internal data class Placed(val what: String, val slots: Set<Int>, val share: Boolean, val block: String, val turn: Int, val percent: Int = 100)

/**
 * What a rule of the user's says, `"left" → no "right"` on the stretch from [before] slots before the left side's to [after]
 * slots after it — that stretch itself included where it is given both —: [left] and [right], the blocks each name is there with.
 */
internal data class KeepsOut(val left: Set<String>, val right: Set<String>, val before: Int, val after: Int) {
    private val over get() = before > 0 && after > 0

    /** Whether the right side is refused at [slot], [on] being where the left one is. */
    fun refuses(slot: Int, on: (Int) -> Boolean): Boolean =
        over && on(slot) || (1..after).any { on(slot - it) && !on(slot - it + 1) } || (1..before).any { on(slot + it) && !on(slot + it - 1) }

    /** Whether the left side, which is [on] [slot], ends or begins there too near what is [kept] out. */
    fun reaches(slot: Int, on: (Int) -> Boolean, kept: (Int) -> Boolean): Boolean =
        over && kept(slot) || !on(slot + 1) && (1..after).any { kept(slot + it) } || !on(slot - 1) && (1..before).any { kept(slot - it) }
}

/**
 * An account under rules the user writes, changes and takes back at random, each keeping an element out around another: A, B, and D
 * and E under C; and what each text it was given says ([of]).
 */
internal class RulesAtRandom(private val random: Random) {
    val account = account(under = listOf("D", "E"))
    val tasks: Map<String, TaskId> = listOf("A", "B", "D", "E").associateWith { title -> account.tasks.values.first { it.title == title }.id }

    // What each name of a rule is there with: a task that has sub-tasks, with one of them.
    private val elements =
        tasks.mapValues { setOf("task:" + it.value.value) }.let { it + ("C" to it["D"].orEmpty() + it["E"].orEmpty()) + ("no screen" to setOf(PeriodKinds.NO_SCREEN)) }
    private val written = hashMapOf("" to emptyList<KeepsOut>())

    /** The text of some rules, or of none. */
    fun next(orNone: Boolean = true): String {
        if (orNone && random.nextInt(4) == 0) return ""
        val text = StringBuilder()
        val rules = ArrayList<KeepsOut>()
        while (rules.isEmpty() || random.nextInt(2) == 0) {
            val (left, right) = elements.keys.shuffled(random).take(2)
            if (elements.getValue(left).any { it in elements.getValue(right) }) continue
            val (before, after) = List(2) { listOf(0, 1, 2, 3, 6, 12, 30).random(random) }
            if (before + after == 0) continue
            val from = if (before > 0) "l - ${before * 5}min" else "r"
            val to = if (after > 0) "r + ${after * 5}min" else "l"
            text.append("- \"$left\" → no \"$right\" on [$from, $to]\n")
            rules += KeepsOut(elements.getValue(left), elements.getValue(right), before, after)
        }
        return text.toString().trim().also { written[it] = rules }
    }

    fun of(state: SchedulerState): List<KeepsOut> = written.getValue(state.userRules.trim())
}

/** Two tasks' blocks that cannot be together: the one put there last was not to share, and they do not fit in the width. */
internal fun apart(a: Placed, b: Placed): Boolean = !(if (a.turn > b.turn) a else b).share && a.percent + b.percent > 100

/**
 * A at a screen, B at a screen, C away from one (it may run under "no screen"); no night, no automatic schedule. [under]:
 * the sub-tasks of C, the first one away from a screen like it.
 */
internal fun account(under: List<String> = emptyList()): SchedulerState {
    var s = SchedulerState.empty()
    listOf("A", "B", "C").forEachIndexed { i, title ->
        val row = s.lists[s.rootListId]!!.cellIds.let { it.getOrNull(i) ?: it.last() }
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(row, title))
    }
    val c = s.tasks.values.first { it.title == "C" }.id
    if (under.isNotEmpty()) s = SchedulerReducer.reduce(s, SchedulerIntent.AddSubTask(s.cells.values.first { it.taskId == c }.id))
    for (title in under) s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists.getValue(s.tasks.getValue(c).childListId!!).cellIds.last(), title))
    val away = s.tasks.values.filter { it.id == c || it.title == under.firstOrNull() }
    return s.copy(
        tasks = s.tasks + away.associate { it.id to it.copy(resilience = it.resilience + (PeriodKinds.NO_SCREEN to 1.0)) },
        sleep = SleepSchedule(sleepDurationMinutes = 0),
        automaticSchedule = false,
        focusedWindow = HistoryWindow.Calendar,
    )
}

internal fun whatOf(panel: TaskPanel): String = panel.taskId?.let { "task:" + it.value } ?: panel.restrictiveKind

internal fun slotsOf(t0: Long, panel: TaskPanel): Set<Int> =
    (0 until SLOTS).filterTo(HashSet()) { panel.startEpochMillis <= t0 + it * SLOT && t0 + it * SLOT < panel.endEpochMillis }

/** Every slot [panel] stands on, in the six hours or out of them (a block carried out of them may come back). */
internal fun allSlotsOf(t0: Long, panel: TaskPanel): Set<Int> =
    (((panel.startEpochMillis - t0) / SLOT).toInt() until ((panel.endEpochMillis - t0) / SLOT).toInt()).toSet()

/** The model's reading: the indices of [stack] shown at each slot, from the top down. */
internal fun shownOf(
    state: SchedulerState, stack: List<Placed>, closures: MutableMap<Set<String>, Set<String>>, rules: List<KeepsOut> = emptyList(),
): Map<Int, List<Int>> {
    val shown = HashMap<Int, ArrayList<Int>>()
    fun at(slot: Int) = shown[slot].orEmpty().map(stack::get)
    fun closure(of: Set<String>): Set<String> =
        closures.getOrPut(of.toSet()) {
            state.periodKindConfig.closeRegions(of.associateWith { listOf(TaskTimeRange(0, 1)) }).filterValues { it.isNotEmpty() }.keys
        }
    fun refused(task: String, by: Set<String>) =
        closure(by).any { SchedulerDomain.periodRefuses(state.tasks, TaskId(task.removePrefix("task:")), it) }
    /** Whether [entry] can be with what is above it at one slot, no rule of the user's aside. */
    fun fits(entry: Placed, above: List<Placed>): Boolean {
        val periods = above.filterNot { it.what.startsWith("task:") }.mapTo(HashSet()) { it.what }
        return if (entry.what.startsWith("task:")) {
            !refused(entry.what, periods) &&
                above.none { it.what.startsWith("task:") && (it.what == entry.what || apart(it, entry)) }
        } else {
            entry.what !in periods &&
                // (a removal "x -> no B" and a period it refuses: the one above wins)
                periods.none { SchedulerDomain.removalRefusesKind(it, entry.what, state.periodKindConfig) || SchedulerDomain.removalRefusesKind(entry.what, it, state.periodKindConfig) } &&
                above.none { it.what.startsWith("task:") && refused(it.what, periods + entry.what) }
        }
    }
    for (i in stack.indices.reversed()) {
        val entry = stack[i]
        fun there(of: Set<String>, slot: Int) = at(slot).any { it.what in of }
        val own = entry.slots.filterTo(HashSet()) { fits(entry, at(it)) }
        // Through the rules: where a newer one keeps it out…
        own.removeAll { slot -> rules.any { rule -> entry.what in rule.right && rule.refuses(slot) { there(rule.left, it) } } }
        // …and where it is what keeps a newer one out, from its ends inwards: *"only where … it contradicts newer ones"*.
        do {
            val gone = own.filter { slot ->
                rules.any { rule -> entry.what in rule.left && rule.reaches(slot, on = { it in own || there(rule.left, it) }, kept = { there(rule.right, it) }) }
            }
            own.removeAll(gone.toSet())
        } while (gone.isNotEmpty())
        for (slot in own) shown.getOrPut(slot) { ArrayList() } += i
    }
    return shown
}

internal fun check(
    state: SchedulerState, stack: List<Placed>, t0: Long, closures: MutableMap<Set<String>, Set<String>>, rules: List<KeepsOut> = emptyList(), told: () -> String,
) {
    val shown = state.panels.filter(TimelineLevels::participates)
    val said = shownOf(state, stack, closures, rules)
    for (slot in 0 until SLOTS) {
        val at = t0 + slot * SLOT
        fun covers(p: TaskPanel) = p.startEpochMillis <= at && at < p.endEpochMillis
        val drawn = shown.filter(::covers).map(::whatOf).sorted()
        val expected = said[slot].orEmpty().map { stack[it].what }.distinct().sorted()
        same(expected, drawn.distinct()) { "the timeline is the overlap of the levels — slot $slot\n${told()}" }
        // No period is said twice at one instant: the lower of two of a kind is hidden there.
        same(drawn.filterNot { it.startsWith("task:") }.distinct(), drawn.filterNot { it.startsWith("task:") }) { "slot $slot\n${told()}" }
        val kept = (drawn + state.hiddenPanels.filter { !it.record && covers(it.panel) }.map { whatOf(it.panel) }).toSet()
        val placed = stack.filter { slot in it.slots }.mapTo(HashSet()) { it.what }
        same(placed, kept) { "nothing the user placed is destroyed, nothing is invented — slot $slot\n${told()}" }
    }
    // A block is never both shown and hidden over one stretch, and no piece is shorter than a block can be.
    for (piece in state.hiddenPanels) {
        same(true, piece.panel.endEpochMillis - piece.panel.startEpochMillis >= SchedulerDomain.MIN_MANUAL_ENTRY_MILLIS, told)
    }
    val ids = state.panels.mapTo(HashSet()) { it.id }
    same(ids.size, state.panels.size) { "one id, one panel\n${told()}" }
    same(true, state.hiddenPanels.none { it.id in ids }) { "a piece is shown or hidden, not both\n${told()}" }
}

/** The edits of the calendar [state]'s history holds, one a line: where each found the blocks it changed, and left them. */
internal fun historyOf(state: SchedulerState, t0: Long): String {
    val from = t0 - 10 * DAY
    fun of(shown: Collection<TaskPanel>, under: Collection<HiddenPanel>) =
        (shown + under.map { it.panel }).filter(TimelineLevels::participates)
            .joinToString { "${it.tmBlockId.substringAfter('/')}[${(it.startEpochMillis - t0) / SLOT},${(it.endEpochMillis - t0) / SLOT})@${it.statedAtMillis?.minus(from)}" }
    fun of(delta: Delta): String =
        when (delta) {
            is PanelDelta -> of(delta.changes.before.values, delta.hidden.before.values) + " -> " + of(delta.changes.after.values, delta.hidden.after.values)
            is CompositeDelta -> delta.parts.joinToString(" & ", transform = ::of)
            else -> "-"
        }
    return state.histories.calendar.units.joinToString("") { unit ->
        "\n  ${unit.deviceId} ${unit.window} ${unit.timeMillis - from}.${unit.chronoId} changed ${unit.changedAtMillis - from}${if (unit.undone) " undone" else ""}: ${of(unit.delta)}"
    }
}

/** [assertEquals], whose message is written only where it fails: it lists everything that was done. */
internal fun <T> same(expected: T, actual: T, told: () -> String) {
    if (expected != actual) assertEquals(expected, actual, told())
}

/**
 * One edit made in one of two windows, or on one of two devices: where it put a block of the user's ([slots]; null where it
 * took it away) or the percentage it said of it ([percent]), in the order they were made ([turn]). [knew]: on a device, the
 * edits it knew of.
 */
internal class Edit(
    val unit: HistoryUnitId, val block: Int, val what: String, val turn: Int, val slots: Set<Int>?, val share: Boolean, val percent: Int?,
    val knew: List<Edit> = emptyList(),
)

/** What the edits [made] say: one entry a block, where the last of them put it, in the order of the last thing said of each. */
internal fun stackOf(made: List<Edit>): List<Placed> =
    made.groupBy { it.block }.mapNotNull { (block, edits) ->
        val of = edits.sortedBy { it.turn }
        val put = of.lastOrNull { it.percent == null } ?: return@mapNotNull null
        of.maxOf { it.turn } to Placed(put.what, put.slots ?: return@mapNotNull null, put.share, "$block", put.turn, of.lastOrNull { it.percent != null }?.percent ?: 100)
    }.sortedBy { it.first }.map { it.second }
