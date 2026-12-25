package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.example.project.levels.*
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TimelineLevels
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.HistoryUnitId
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.RowNewer
import org.example.project.scheduler.sync.SnapshotMerge
import org.example.project.time.AppClock

/**
 * The tm_levels ([TimelineLevels]), **lived through at random**: thousands of calendar edits — a
 * block laid, dragged, resized, removed, an edit undone — each checked, slot by slot, against a MODEL of the
 * document written here from its sentences alone, never from the reducer's code:
 *
 * *"When a blue/orange outlined block is positioned at t_r, then what was there before is added at t_r to the lowest
 * tm_level where nothing is at t_r. What is in the timeline is the result of the overlap of those tm_levels, applying
 * them from top to bottom, ignoring those that are incompatible with the higher tm_levels."*
 *
 * The model is a stack of what the user stated, the newest on top (`docs/scheduler/scheduler_requirements.md`: *"The line is
 * computed from all the user's edits, kept in the order they were made … the newer one wins. An older edit gives way only
 * where, and as long as, it contradicts newer ones"*). A block moved is stated again whole, every part of it, shown or hidden;
 * an edge dragged states again the interval the hand held, and leaves what else there is of the block — hidden under a newer
 * one — the older edit it was. At an instant the timeline is that stack
 * read from the top: a period is ignored under a period of its own kind and where it — with the periods the account's
 * rules bring with it — would refuse a task above it; a task panel is ignored where a period above refuses its task
 * and under another task's panel that was not positioned to share the width. A percentage said of a block is the newest
 * thing said, and puts it over nobody (`docs/scheduler/calendar_requirements.md` § *Width sharing*):
 * two whose percentages fit in 100 % are there together. A block removed stays, under the period its removal places (*"it
 * actually doesn't remove B but places a period x … 'x -> no B'"*). What the worked examples of
 * [TimelineLevelsTest] show on five cases, this asks of every case the seeds reach — so that a combination nobody
 * thought of is met here rather than on the user's calendar.
 *
 * Two invariants at every slot, after every edit:
 *  - **the timeline is the overlap** — what is shown is exactly what the model says is shown;
 *  - **nothing is destroyed** — what is shown or hidden is exactly what the user placed there.
 */
class TimelineLevelsFuzzTest {
    private class FixedClock(val now: Long) : AppClock {
        override fun nowMillis(): Long = now
    }

    private fun <T> withClock(now: Long, body: () -> T): T {
        val previous = SchedulerReducer.clock
        SchedulerReducer.clock = FixedClock(now)
        try {
            return body()
        } finally {
            SchedulerReducer.clock = previous
        }
    }

    private fun live(seed: Int, steps: Int) {
        val random = Random(seed)
        // Ahead of the line, so nothing here is the past: the levels alone are what moves.
        val t0 = (1_800_000_000_000L / DAY) * DAY
        withClock(t0 - 10 * DAY) {
            var state = account()
            val tasks = listOf("A", "B", "C").associateWith { title -> state.tasks.values.first { it.title == title }.id }
            var stack = listOf<Placed>()
            var turn = 0
            val past = ArrayList<Pair<SchedulerState, List<Placed>>>()
            val closures = HashMap<Set<String>, Set<String>>()
            val log = ArrayList<String>()
            fun told() = "seed $seed, after:\n  " + log.joinToString("\n  ") +
                "\nshown: " + state.panels.filter(TimelineLevels::participates).joinToString { "${whatOf(it)}[${(it.startEpochMillis - t0) / SLOT},${(it.endEpochMillis - t0) / SLOT})L${it.tmLevel}@${it.statedAtMillis}/${it.saidAtMillis}${if (it.tmShare) "s" else ""}${it.presence ?: ""}#${it.id.substringAfter('/')}" } +
                "\nhidden: " + state.hiddenPanels.joinToString { "${whatOf(it.panel)}[${(it.panel.startEpochMillis - t0) / SLOT},${(it.panel.endEpochMillis - t0) / SLOT})L${it.panel.tmLevel}@${it.panel.statedAtMillis}/${it.panel.saidAtMillis}${it.panel.presence ?: ""}" }
            fun span(): Pair<Int, Int> {
                val from = random.nextInt(SLOTS - 1)
                return from to minOf(SLOTS, from + 1 + random.nextInt(18))
            }
            // One entry a block, in the order of the edits: a block is the set of slots it stands on, its pieces — shown or
            // hidden — only how the levels above cut it.
            fun without(stack: List<Placed>, panel: TaskPanel): List<Placed> =
                stack.map { if (it.block == panel.tmBlockId) it.copy(slots = it.slots - allSlotsOf(t0, panel)) else it }.filter { it.slots.isNotEmpty() }
            /** [stack] once the hand has put [panel] on [to] and the edit is made of [state]. */
            fun moved(stack: List<Placed>, panel: TaskPanel, to: Set<Int>, share: Boolean): List<Placed> {
                val old = allSlotsOf(t0, panel)
                val shift = to.min() - old.min()
                val block = stack.single { it.block == panel.tmBlockId }
                val mine = block.copy(turn = ++turn)
                val others = stack - block
                val shares = mine.what.startsWith("task:") && share
                // `docs/scheduler/`: *"the newer one wins"* — what the hand states is the newest edit: top of the stack.
                // Moved, both ends by as much, or only set to share: the whole block.
                if (to.size == old.size) return others + mine.copy(slots = mine.slots.mapTo(HashSet()) { s -> s + shift }, share = shares)
                // An edge dragged: the interval the hand held. The rest is the older edit it was, where it was in the stack.
                val rest = mine.slots - old - to
                if (rest.isEmpty()) return others + mine.copy(slots = to, share = shares)
                val held = mine.copy(slots = to, share = shares, block = panel.id)
                val taken = others.mapTo(HashSet()) { it.block } + panel.id
                val restBlock =
                    (state.panels.filter(TimelineLevels::participates) + state.hiddenPanels.filterNot { it.record }.map { it.panel })
                        .filter { whatOf(it) == mine.what && it.tmBlockId !in taken && allSlotsOf(t0, it).any(rest::contains) }
                        .map { it.tmBlockId }.distinct().single()
                return stack.map { if (it === block) it.copy(slots = rest, block = restBlock) else it } + held
            }
            /** [stack] once the hand has said [percent] of the block [panel] is a piece of. */
            fun said(stack: List<Placed>, panel: TaskPanel, percent: Int): List<Placed> {
                val block = stack.single { it.block == panel.tmBlockId }
                return stack - block + block.copy(percent = percent)
            }
            /** The block the last edit placed: on the top level. */
            fun newest(): String = state.panels.filter(TimelineLevels::participates).maxBy { it.tmLevel }.tmBlockId
            repeat(steps) {
                val before = state
                val shown = state.panels.filter { TimelineLevels.participates(it) && slotsOf(t0, it).isNotEmpty() }
                val roll = random.nextInt(100)
                var nextStack = stack
                when {
                    roll < 22 || shown.isEmpty() -> {
                        val (from, to) = span()
                        if (random.nextBoolean()) {
                            val kind = kinds.random(random)
                            log += "add $kind [$from,$to)"
                            state = SchedulerReducer.reduce(state, SchedulerIntent.AddRestrictivePeriod(kind, t0 + from * SLOT, t0 + to * SLOT))
                            nextStack = stack + Placed(kind, (from until to).toSet(), false, newest(), ++turn)
                        } else {
                            val title = tasks.keys.random(random)
                            log += "add task $title [$from,$to)"
                            state = SchedulerReducer.reduce(state, SchedulerIntent.AddTaskPanel(tasks.getValue(title), title, t0 + from * SLOT, t0 + to * SLOT, pins))
                            nextStack = stack + Placed("task:" + tasks.getValue(title).value, (from until to).toSet(), false, newest(), ++turn)
                        }
                    }
                    roll < 34 && shown.any { it.taskId != null } -> {
                        val panel = shown.filter { it.taskId != null }.random(random)
                        val percent = listOf(20, 50, 80, 100).random(random)
                        if (panel.presence == percent / 100.0) return@repeat
                        log += "say ${whatOf(panel)} ${panel.id} is at $percent %"
                        state = SchedulerReducer.reduce(state, SchedulerIntent.SetPanelPresence(mapOf(panel.id to percent / 100.0)))
                        nextStack = said(stack, panel, percent)
                    }
                    roll < 72 -> {
                        val panel = shown.random(random)
                        val old = allSlotsOf(t0, panel)
                        val (from, to) =
                            when (random.nextInt(3)) {
                                // Dragged elsewhere, keeping its length.
                                0 -> random.nextInt(maxOf(1, SLOTS - old.size + 1)).let { it to it + old.size }
                                // An edge dragged.
                                1 -> maxOf(0, minOf(old.min(), random.nextInt(SLOTS - 1))).let { it to maxOf(it + 1, old.max() + 1) }
                                else -> span()
                            }
                        val share = panel.taskId != null && random.nextInt(4) == 0
                        // Put back exactly where it was, a block has not been positioned, and shares the width as it did.
                        val still = from == old.min() && to == old.max() + 1
                        if (still && share == panel.tmShare) return@repeat
                        log += "move ${whatOf(panel)} ${panel.id} [${old.min()},${old.max() + 1}) -> [$from,$to)" + if (share) " sharing" else ""
                        state =
                            SchedulerReducer.reduce(
                                state,
                                SchedulerIntent.UpdateTaskPanel(panel.id, panel.taskId, panel.title, t0 + from * SLOT, t0 + to * SLOT, pins, allowOverlap = share),
                            )
                        nextStack = if (still && !share) stack else moved(stack, panel, (from until to).toSet(), share)
                    }
                    roll < 88 -> {
                        val panel = shown.random(random)
                        log += "remove ${whatOf(panel)} ${panel.id}"
                        state = SchedulerReducer.reduce(state, SchedulerIntent.RemoveTaskPanel(panel.id))
                        // `docs/scheduler/calendar_requirements.md`: removing B places a period "x -> no B" over it, the
                        // newest block (on the top level), and removes nothing. One that is itself a removal is taken back.
                        nextStack =
                            if (PeriodKinds.isRemovalKind(panel.restrictiveKind)) without(stack, panel)
                            else {
                                val no = panel.taskId?.let(PeriodKinds::noTaskKind) ?: PeriodKinds.noPeriodKind(panel.restrictiveKind)
                                stack + Placed(no, allSlotsOf(t0, panel), false, newest(), ++turn)
                            }
                    }
                    else -> {
                        val back = past.removeLastOrNull()
                        if (back != null) {
                            log += "undo"
                            state = SchedulerReducer.reduce(state, SchedulerIntent.Undo)
                            nextStack = back.second
                            closures.clear()
                            stack = nextStack
                            check(state, stack, t0, closures, told = ::told)
                            return@repeat
                        }
                    }
                }
                // An edit that changes nothing is no History Unit: nothing to walk back to.
                if (state.panels != before.panels || state.hiddenPanels != before.hiddenPanels) past += before to stack
                stack = nextStack
                check(state, stack, t0, closures, told = ::told)
                // Settled: asking again of the whole day moves nothing.
                var fresh = 0
                val again =
                    TimelineLevels.settle(
                        state.panels, state.hiddenPanels, state.tasks, state.periodKindConfig,
                        listOf(TaskTimeRange(t0, t0 + SLOTS * SLOT)), allocate = { "fresh/${fresh++}" },
                    )
                same(true, again.panels == state.panels && again.hidden == state.hiddenPanels) { "settling twice changes nothing\n${told()}" }
            }
        }
    }

    /**
     * Edits made in two windows, each walked back and made again by its own Ctrl+Z and Ctrl+Y or by the whole app's: a step back
     * takes out an edit that is not the last one of all. *"The line is computed from all the user's edits, kept in the order they
     * were made, minus those the user decided to permanently delete"*: at every slot, the timeline is what the edits still made say.
     *
     * [ruled]: with rules the user writes, changes and takes back on the way, each keeping an element out around another. *"Where
     * edits contradict each other, directly or through the rules, the newer one wins. An older edit gives way only where, and as
     * long as, it contradicts newer ones."*
     */
    private fun liveInTwoWindows(seed: Int, steps: Int, ruled: Boolean = false) {
        val random = Random(seed)
        val t0 = (1_800_000_000_000L / DAY) * DAY
        var now = t0 - 10 * DAY
        val clockBefore = SchedulerReducer.clock
        SchedulerReducer.clock = object : AppClock { override fun nowMillis() = now }
        SchedulerReducer.stampsWindow = true
        val budgetBefore = SchedulerReducer.editRulesBudget
        // (how long the rules may take is another matter, and the machine's)
        SchedulerReducer.editRulesBudget = 1.minutes
        try {
            val rules = if (ruled) RulesAtRandom(random) else null
            var state = rules?.account ?: account()
            val tasks = rules?.tasks ?: listOf("A", "B", "C").associateWith { title -> state.tasks.values.first { it.title == title }.id }
            val edits = ArrayList<Edit>()
            val named = HashMap<String, Int>()
            var blocks = 0
            var turn = 0
            var window = HistoryWindow.Calendar
            val closures = HashMap<Set<String>, Set<String>>()
            val log = ArrayList<String>()
            fun told() = "seed $seed, in two windows, after:\n  " + log.joinToString("\n  ") + "\nrules:\n" + state.userRules +
                "\nshown: " + state.panels.filter(TimelineLevels::participates).sortedBy { it.startEpochMillis }.joinToString { "${whatOf(it)}[${(it.startEpochMillis - t0) / SLOT},${(it.endEpochMillis - t0) / SLOT})@${it.statedAtMillis}#${it.id.substringAfter('/')} of ${it.tmBlockId.substringAfter('/')}" } +
                "\nhidden: " + state.hiddenPanels.joinToString { "${whatOf(it.panel)}[${(it.panel.startEpochMillis - t0) / SLOT},${(it.panel.endEpochMillis - t0) / SLOT})@${it.panel.statedAtMillis}#${it.panel.id.substringAfter('/')} of ${it.panel.tmBlockId.substringAfter('/')}" } +
                "\nhistory:" + historyOf(state, t0)
            /** What the edits still made say. */
            fun stack(): List<Placed> = SchedulerReducer.userUnits(state).let { units -> stackOf(edits.filter { units[it.unit]?.undone == false }) }
            fun blocksNow() = state.panels.mapTo(HashSet()) { it.tmBlockId } + state.hiddenPanels.map { it.panel.tmBlockId }
            /** [intent] made in the window that has the focus; [of] what it is of, given its unit. */
            fun make(intent: SchedulerIntent, told: String, of: (HistoryUnitId) -> List<Edit>) {
                log += "$window: $told"
                val before = SchedulerReducer.userUnits(state)
                state = SchedulerReducer.reduce(state, intent)
                val units = SchedulerReducer.userUnits(state).keys
                // (dropped by this one: deleted for good, whatever takes its number)
                edits.removeAll { it.unit !in units }
                edits += of(units.singleOrNull { it !in before } ?: return)
            }
            repeat(steps) {
                now += random.nextInt(3) * 1_000L
                if (random.nextInt(3) == 0) {
                    window = if (window == HistoryWindow.Calendar) HistoryWindow.Search else HistoryWindow.Calendar
                    state = SchedulerReducer.reduce(state, SchedulerIntent.FocusWindow(window))
                }
                val shown = state.panels.filter { TimelineLevels.participates(it) && it.tmBlockId in named }
                val hidden = state.hiddenPanels.filterNot { it.record }.mapTo(HashSet()) { it.panel.tmBlockId }
                fun whole(p: TaskPanel) = p.tmBlockId !in hidden && shown.count { it.tmBlockId == p.tmBlockId } == 1
                val roll = random.nextInt(100)
                when {
                    rules != null && random.nextInt(12) == 0 -> {
                        val text = rules.next()
                        make(SchedulerIntent.SetUserRules(text), "rules:\n    " + text.replace("\n", "\n    ")) { emptyList() }
                        same(text, state.userRules.trim()) { "the rules are refused: ${state.categoryRuleError}\n${told()}" }
                    }
                    roll < 25 || shown.isEmpty() -> {
                        val from = random.nextInt(SLOTS - 1)
                        val to = minOf(SLOTS, from + 1 + random.nextInt(18))
                        val title = tasks.keys.random(random)
                        val kind = (if (ruled) PeriodKinds.NO_SCREEN else kinds.random(random)).takeIf { random.nextInt(3) == 0 }
                        val old = blocksNow()
                        make(
                            if (kind != null) SchedulerIntent.AddRestrictivePeriod(kind, t0 + from * SLOT, t0 + to * SLOT)
                            else SchedulerIntent.AddTaskPanel(tasks.getValue(title), title, t0 + from * SLOT, t0 + to * SLOT, pins),
                            "add ${kind ?: title} [$from,$to)",
                        ) { unit ->
                            named[state.panels.filter(TimelineLevels::participates).first { it.tmBlockId !in old }.tmBlockId] = ++blocks
                            listOf(Edit(unit, blocks, kind ?: ("task:" + tasks.getValue(title).value), ++turn, (from until to).toSet(), false, null))
                        }
                    }
                    roll < 32 && shown.any { it.taskId != null } -> {
                        val panel = shown.filter { it.taskId != null }.random(random)
                        val percent = listOf(20, 50, 80, 100).random(random)
                        make(SchedulerIntent.SetPanelPresence(mapOf(panel.id to percent / 100.0)), "say ${panel.id} is at $percent %") { unit ->
                            listOf(Edit(unit, named.getValue(panel.tmBlockId), whatOf(panel), ++turn, null, false, percent))
                        }
                    }
                    roll < 55 -> {
                        val panel = shown.random(random)
                        val block = named.getValue(panel.tmBlockId)
                        val at = allSlotsOf(t0, panel)
                        val resized = whole(panel) && random.nextInt(3) == 0
                        val share = panel.taskId != null && random.nextInt(4) == 0
                        val from = if (resized) at.min() else random.nextInt(maxOf(1, SLOTS - at.size + 1))
                        val to = if (resized) minOf(SLOTS, from + 1 + random.nextInt(18)) else from + at.size
                        if (from == at.min() && to == at.max() + 1 || from >= to) return@repeat
                        val slots = if (resized) (from until to).toSet() else stack().single { it.block == "$block" }.slots.mapTo(HashSet()) { it + from - at.min() }
                        make(
                            SchedulerIntent.UpdateTaskPanel(panel.id, panel.taskId, panel.title, t0 + from * SLOT, t0 + to * SLOT, pins, allowOverlap = share),
                            "move ${panel.id} [${at.min()},${at.max() + 1}) -> [$from,$to)" + if (share) " sharing" else "",
                        ) { unit ->
                            // (what the hand held of a block a newer one had cut is a block of its own: the same one, renamed)
                            state.panels.filter { it.id == panel.id }.forEach { named[it.tmBlockId] = block }
                            listOf(Edit(unit, block, whatOf(panel), ++turn, slots, share, null))
                        }
                    }
                    roll < 62 && shown.any(::whole) -> {
                        val panel = shown.filter(::whole).random(random)
                        val old = blocksNow()
                        make(SchedulerIntent.RemoveTaskPanel(panel.id), "remove ${panel.id}") { unit ->
                            // "x -> no B", over where it was; a removal taken back leaves none.
                            val x = state.panels.filter(TimelineLevels::participates).firstOrNull { it.tmBlockId !in old }
                            if (x == null) listOf(Edit(unit, named.getValue(panel.tmBlockId), whatOf(panel), ++turn, null, false, null))
                            else {
                                named[x.tmBlockId] = ++blocks
                                listOf(Edit(unit, blocks, whatOf(x), ++turn, allSlotsOf(t0, panel), false, null))
                            }
                        }
                    }
                    else -> {
                        val step =
                            when (random.nextInt(8)) {
                                0 -> SchedulerIntent.UndoAll
                                1 -> SchedulerIntent.RedoAll
                                in 2..5 -> SchedulerIntent.Undo
                                else -> SchedulerIntent.Redo
                            }
                        // The tasks themselves stay.
                        val before = state
                        val after = SchedulerReducer.reduce(state, step)
                        if (after.tasks.keys != before.tasks.keys || tasks.any { (title, id) -> after.tasks[id]?.title != title }) return@repeat
                        log += "$window: $step"
                        state = after
                    }
                }
                closures.clear()
                check(state, stack(), t0, closures, rules?.of(state).orEmpty(), ::told)
            }
        } finally {
            SchedulerReducer.editRulesBudget = budgetBefore
            SchedulerReducer.stampsWindow = false
            SchedulerReducer.clock = clockBefore
        }
    }

    /** Two devices and the account's rows between them: what a sync gives the merge, and nothing of how it is sent. */
    private class ByTheMerge(seed: Int, ruled: Boolean = false) : TwoDevicesAtRandom(seed, undoing = false, ruled = ruled) {
        private inner class Side(state: SchedulerState) {
            /** What the device held when it last met the account, when it wrote each row since, and what it had seen of the account's writes. */
            var met = state
            val written = HashMap<String, Long>()
            var seen = 0
        }

        private class Written(val here: Map<String, Long>, val there: Map<String, Long>) : RowNewer {
            override fun localNewer(kind: String, id: String): Boolean? =
                (writtenAt(kind, id, true) ?: return null) > (writtenAt(kind, id, false) ?: return null)

            override fun writtenAt(kind: String, id: String, onThisDevice: Boolean) = (if (onThisDevice) here else there)["$kind/$id"]
        }

        private lateinit var account: SchedulerState
        private val writes = ArrayList<Pair<String, Long>>()
        private val sides = HashMap<String, Side>()

        override suspend fun open(first: SchedulerState): List<OnDevice> {
            account = first
            return listOf("desk", "phone").map { sides[it] = Side(first); OnDevice(it, first) }
        }

        /**
         * The merge alone reads no history, which says in which order a removal's period was moved on one device and taken back on
         * the other, unaware of that (`CalendarEditsOnTwoDevicesTest` holds the two together): it leaves the period where it was moved,
         * where a later move did not reach the account before the removal did.
         */
        override fun read(known: List<Edit>, isThere: (Edit) -> Boolean): List<Edit> {
            val unaware = known.filter { gone -> gone.slots == null && gone.percent == null && isThere(gone) && known.any { it.block == gone.block && it.slots != null && it !in gone.knew } }
            return known.filterNot { e -> unaware.any { e === it || e.block == it.block && e in it.knew } }
        }

        private fun rowsOf(s: SchedulerState): Map<String, Any> =
            s.panels.associate { "panels/" + it.id to (it as Any) } + s.hiddenPanels.associate { "hiddenPanels/" + it.id to (it as Any) }

        /** What stands where, shown and hidden, and what was said of it, whatever the ids of its pieces. */
        private fun lineOf(s: SchedulerState): Map<Pair<Boolean, List<Any?>>, List<TaskTimeRange>> =
            (s.panels.filter(TimelineLevels::participates).map { true to it } + s.hiddenPanels.map { false to it.panel })
                .groupBy({ (shown, p) -> shown to TimelineLevels.statementOf(p) + listOf(p.pinned, p.pins, p.title) }) { (_, p) -> TaskTimeRange(p.startEpochMillis, p.endEpochMillis) }
                .mapValues { SchedulerDomain.mergeOccupied(it.value) }

        override fun edited(device: OnDevice, before: SchedulerState) {
            val was = rowsOf(before)
            val rows = rowsOf(device.state)
            for (key in was.keys + rows.keys) if (was[key] != rows[key]) sides.getValue(device.name).written[key] = now
        }

        override suspend fun meets(device: OnDevice) {
            val side = sides.getValue(device.name)
            val mine = rowsOf(device.state)
            val was = rowsOf(side.met)
            val theirs = rowsOf(account)
            val pulled = writes.drop(side.seen).toMap()
            val merged = if (mine == was) account else SnapshotMerge.mergeStates(side.met, device.state, account, Written(side.written, pulled), now)
            if (mine != was && theirs != was) {
                // The other device, had it been the one to merge the two, would have made the same line of them.
                val there = SnapshotMerge.mergeStates(side.met, account, device.state, Written(pulled, side.written), now)
                val (a, b) = lineOf(merged).entries to lineOf(there).entries
                same(a - b, b - a) { "the same line on both\n${told(device)}" }
            }
            val rows = rowsOf(merged)
            for (key in rows.keys + theirs.keys) if (rows[key] != theirs[key]) side.written[key]?.let { writes += key to it }
            side.seen = writes.size
            account = merged
            device.state = merged.copy(histories = device.state.histories, focusedWindow = device.state.focusedWindow)
            side.met = device.state
            side.written.clear()
        }

        override suspend fun settled(devices: List<OnDevice>) =
            same(rowsOf(devices[0].state), rowsOf(devices[1].state)) { "one line on both\n${told(devices[0])}" }
    }

    @Test
    fun what_two_devices_edit_apart_is_one_line_once_they_meet() = runTest(timeout = 5.minutes) {
        for (seed in 1..400) ByTheMerge(seed).live(steps = 50)
    }

    @Test
    fun what_two_devices_edit_apart_under_rules_is_one_line_once_they_meet() = runTest(timeout = 5.minutes) {
        for (seed in 1..60) ByTheMerge(seed, ruled = true).live(steps = 40)
    }

    @Test
    fun a_step_back_in_one_window_leaves_what_the_edits_of_both_say() {
        for (seed in 1..600) liveInTwoWindows(seed, steps = 60)
    }

    @Test
    fun an_older_edit_gives_way_through_the_rules_only_where_it_contradicts_a_newer_one() {
        for (seed in 1..120) liveInTwoWindows(seed, steps = 40, ruled = true)
    }

    @Test
    fun the_timeline_is_the_overlap_of_the_levels_whatever_the_user_does() {
        for (seed in 1..250) live(seed, steps = 45)
    }

    @Test
    fun a_long_session_of_edits_stays_the_overlap_of_the_levels() {
        for (seed in 1001..1006) live(seed, steps = 250)
    }
}
