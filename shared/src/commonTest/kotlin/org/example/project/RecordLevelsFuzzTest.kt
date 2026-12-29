package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TimelineLevels
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.RowNewer
import org.example.project.scheduler.sync.SnapshotMerge
import org.example.project.time.AppClock

/**
 * *"The schedule at t < now line never changes as now line
 * increases, with only two exceptions"* — with `docs/scheduler_input_requirements.md` § tm_levels, **lived through at
 * random behind the line**: periods and tasks' blocks laid over worked time, dragged, resized, given a percentage, removed,
 * the edits undone, more work recorded in between — on one device, and on two that sync now and then — each checked slot by slot.
 *
 * What is asked, of every slot after every edit:
 *  - **no work is ever lost**: a slot a task worked is still that task's — in its record, or hidden on the level
 *    under what stands over it — whatever was laid over it and wherever that went since;
 *  - **the timeline is consistent**: work is hidden where something of the user's keeps its task out — a period that
 *    refuses it, a block of a task that cannot be there with it — and there only;
 *  - **a slot is one task's at most**: what the hole rule gives back never lands on another task's work; and where two
 *    devices each recorded work there without knowing of the other's, the account's stands.
 */
class RecordLevelsFuzzTest {
    private val MIN = 60_000L
    private val SLOT = 5 * MIN
    private val SLOTS = 72
    private val DAY = 24 * 60 * MIN
    private val t0 = (1_800_000_000_000L / DAY) * DAY

    /** The whole stretch is behind the line. */
    private val start = t0 + SLOTS * SLOT + 60 * MIN
    private val pins = PanelPins(existence = true)
    private val kinds = listOf(PeriodKinds.NO_SCREEN, PeriodKinds.INACTIVITY, PeriodKinds.NO_COMPUTER_UNLOCKED)
    private val titles = listOf("A", "B", "C")

    /** A device of the account: its line, the work it knows of (which task, by slot), and what of both it last had from the account. */
    private class OnDevice(val name: String, var state: SchedulerState, var worked: Map<Int, TaskId>) {
        var met = state
        var metWorked = worked
        val written = HashMap<String, Long>()
        var seen = 0
    }

    private fun TaskPanel.covers(at: Long) = startEpochMillis <= at && at < endEpochMillis

    private fun TaskTimeRange.covers(at: Long) = startEpochMillis <= at && at < endEpochMillis

    private fun inRecord(s: SchedulerState, at: Long): List<TaskId> = s.tasks.values.filter { task -> task.record.any { it.covers(at) } }.map { it.id }

    private fun hiddenWork(s: SchedulerState, at: Long): List<TaskId> = s.hiddenPanels.filter { it.record && it.panel.covers(at) }.mapNotNull { it.panel.taskId }

    /** What the user has standing at [at] that keeps the work of [task] out: a period refusing it, or a block nobody has room beside. */
    private fun keepingOut(s: SchedulerState, task: TaskId, at: Long): List<String> =
        s.panels.filter { TimelineLevels.participates(it) && it.covers(at) }.filter {
            if (it.isRestrictivePeriod) s.tasks.getValue(task).resilienceFor(it.restrictiveKind) <= 0.0
            else it.taskId != null && !it.tmShare && (it.presence ?: 1.0) >= 1.0
        }.map { it.restrictiveKind.ifBlank { "block of " + it.taskId?.value } }

    private fun drawn(s: SchedulerState) =
        "\nblocks: " + s.panels.joinToString { "${it.restrictiveKind.ifBlank { it.title }}${it.presence ?: ""}${if (it.tmShare) "s" else ""}[${(it.startEpochMillis - t0) / SLOT},${(it.endEpochMillis - t0) / SLOT})#${it.id.substringAfter('/')}" } +
            "\nrecord: " + (0 until SLOTS).joinToString("") { i -> inRecord(s, t0 + i * SLOT).singleOrNull()?.value?.takeLast(1) ?: "." } +
            "\nhidden: " + s.hiddenPanels.joinToString { "${if (it.record) "work" else it.panel.restrictiveKind}:${it.panel.taskId?.value}[${(it.panel.startEpochMillis - t0) / SLOT},${(it.panel.endEpochMillis - t0) / SLOT})" }

    private fun check(s: SchedulerState, worked: Map<Int, TaskId>, told: () -> String) {
        for (i in 0 until SLOTS) {
            val at = t0 + i * SLOT
            val inRecord = inRecord(s, at)
            val hidden = hiddenWork(s, at)
            assertEquals(listOfNotNull(worked[i]), inRecord + hidden, "no work is lost, nor made up, and a slot is one task's — slot $i\n${told()}")
            for (id in inRecord) assertEquals(emptyList(), keepingOut(s, id, at), "no work in the record under what keeps its task out — slot $i\n${told()}")
            for (id in hidden) assertTrue(keepingOut(s, id, at).isNotEmpty(), "work is hidden only under what keeps its task out — slot $i\n${told()}")
        }
        // A task's record is in order and never says a stretch twice.
        for (task in s.tasks.values) {
            val sorted = task.record.sortedBy { it.startEpochMillis }
            assertTrue(sorted.zipWithNext().all { (a, b) -> a.endEpochMillis <= b.startEpochMillis }, "a record never overlaps itself\n${told()}")
        }
    }

    /** Three tasks of one category sub-list, which keeps them apart (user 2026-12-28), and what each worked over the slots: runs of A, B (at a screen) and C (away from one), idle stretches between. */
    private fun account(random: Random): Pair<SchedulerState, Map<Int, TaskId>> {
        var state = SchedulerState.empty()
        titles.forEachIndexed { i, title ->
            val row = state.lists[state.rootListId]!!.cellIds.let { it.getOrNull(i) ?: it.last() }
            state = SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(row, title))
        }
        val ids = titles.map { title -> state.tasks.values.first { it.title == title }.id }
        val worked = HashMap<Int, TaskId>()
        var slot = 0
        while (slot < SLOTS) {
            val length = 1 + random.nextInt(8)
            val who = if (random.nextInt(4) == 0) null else ids.random(random)
            if (who != null) for (i in slot until minOf(SLOTS, slot + length)) worked[i] = who
            slot += length
        }
        val runs = worked.entries.sortedBy { it.key }.groupBy({ it.value }, { TaskTimeRange(t0 + it.key * SLOT, t0 + (it.key + 1) * SLOT) }).mapValues { SchedulerDomain.mergeOccupied(it.value) }
        state = state.copy(
            tasks = state.tasks.mapValues { (id, task) ->
                task.copy(
                    record = runs[id].orEmpty(),
                    resilience = if (id == ids[2]) task.resilience + (PeriodKinds.NO_SCREEN to 1.0) else task.resilience,
                )
            },
            sleep = SleepSchedule(sleepDurationMinutes = 0),
            automaticSchedule = false,
            focusedWindow = HistoryWindow.Calendar,
        )
        return org.example.project.scheduler.domain.SiblingsAsSubLists.of(state) to worked
    }

    /** One more edit of the calendar on [s], or null where there is nothing to make it of; [log] what it is. */
    private fun edited(s: SchedulerState, random: Random, blocks: Boolean, log: (String) -> Unit): SchedulerState? {
        val standing = s.panels.filter { TimelineLevels.participates(it) }
        fun span(): Pair<Int, Int> = random.nextInt(SLOTS - 1).let { it to minOf(SLOTS, it + 1 + random.nextInt(14)) }
        fun reduce(intent: SchedulerIntent) = SchedulerReducer.reduce(s, intent)
        val roll = random.nextInt(88)
        val (from, to) = span()
        return when {
            roll < 30 || standing.isEmpty() ->
                if (blocks && random.nextInt(2) == 0) {
                    val title = titles.random(random)
                    log("add $title [$from,$to)")
                    reduce(SchedulerIntent.AddTaskPanel(s.tasks.values.first { it.title == title }.id, title, t0 + from * SLOT, t0 + to * SLOT, pins))
                } else {
                    val kind = kinds.random(random)
                    log("add $kind [$from,$to)")
                    reduce(SchedulerIntent.AddRestrictivePeriod(kind, t0 + from * SLOT, t0 + to * SLOT))
                }
            roll < 60 -> {
                val panel = standing.random(random)
                val share = panel.taskId != null && random.nextInt(3) == 0
                log("move ${panel.restrictiveKind} ${panel.id} -> [$from,$to)" + if (share) " sharing" else "")
                reduce(SchedulerIntent.UpdateTaskPanel(panel.id, panel.taskId, panel.title, t0 + from * SLOT, t0 + to * SLOT, pins, allowOverlap = share))
            }
            roll < 70 -> {
                val panel = standing.filter { it.taskId != null }.ifEmpty { return null }.random(random)
                val percent = listOf(30, 100).random(random)
                log("say ${panel.id} is at $percent %")
                reduce(SchedulerIntent.SetPanelPresence(mapOf(panel.id to percent / 100.0)))
            }
            roll < 74 && blocks -> {
                val task = s.tasks.values.filter { it.record.isNotEmpty() }.ifEmpty { return null }.random(random)
                val range = task.record.random(random)
                log("remove the work of ${task.title} [${(range.startEpochMillis - t0) / SLOT},${(range.endEpochMillis - t0) / SLOT})")
                reduce(SchedulerIntent.RemoveRecordPeriod(task.id, range.startEpochMillis, range.endEpochMillis))
            }
            else -> {
                val panel = standing.random(random)
                log("remove ${panel.restrictiveKind} ${panel.id}")
                reduce(SchedulerIntent.RemoveTaskPanel(panel.id))
            }
        }
    }

    /** A run of the plan elapsed on this device, and so recorded: where nobody worked and nothing keeps its task out. */
    private fun recorded(s: SchedulerState, worked: Map<Int, TaskId>, now: Long, random: Random, log: (String) -> Unit): Pair<SchedulerState, Map<Int, TaskId>>? {
        val task = s.tasks.values.filter { it.title in titles }.random(random)
        val from = random.nextInt(SLOTS)
        val slots = (from until minOf(SLOTS, from + 1 + random.nextInt(8))).takeWhile { it !in worked && keepingOut(s, task.id, t0 + it * SLOT).isEmpty() }
        if (slots.isEmpty()) return null
        log("${task.title} worked [${slots.first()},${slots.last() + 1})")
        val run = TaskPanel("auto/0", task.id, task.title, t0 + slots.first() * SLOT, t0 + (slots.last() + 1) * SLOT, auto = true)
        return SchedulerReducer.reduce(s.copy(panels = s.panels + run), SchedulerIntent.AdvanceSchedule(now)) to worked + slots.associateWith { task.id }
    }

    /** [s] with every block of the user's moved off the slots, one after the other: nothing is over the work any more. */
    private fun cleared(s: SchedulerState, told: () -> String): SchedulerState {
        var state = s
        var away = t0 - DAY
        repeat(2_000) {
            val panel = state.panels.firstOrNull { TimelineLevels.participates(it) && it.endEpochMillis > t0 } ?: return state
            // (whole: what is hidden of it goes with it)
            state = SchedulerReducer.reduce(state, SchedulerIntent.UpdateTaskPanel(panel.id, panel.taskId, panel.title, away - SLOT, away, pins))
            away -= DAY
        }
        throw AssertionError("the blocks are never cleared\n${told()}")
    }

    private fun <T> withClock(now: () -> Long, body: () -> T): T {
        val previous = SchedulerReducer.clock
        SchedulerReducer.clock = object : AppClock {
            override fun nowMillis(): Long = now()
        }
        try {
            return body()
        } finally {
            SchedulerReducer.deviceId = { SchedulerReducer.LOCAL_DEVICE_ID }
            SchedulerReducer.clock = previous
        }
    }

    private fun live(seed: Int, steps: Int, blocks: Boolean) = withClock({ start }) {
        val random = Random(seed)
        var (state, worked) = account(random)
        val log = ArrayList<String>()
        fun told() = "seed $seed, after:\n  " + log.joinToString("\n  ") + drawn(state) + "\nworked: " + (0 until SLOTS).joinToString("") { worked[it]?.value?.takeLast(1) ?: "." }
        check(state, worked, ::told)
        var undoable = 0
        var redoable = 0
        repeat(steps) {
            val before = state
            val roll = random.nextInt(100)
            when {
                roll < 10 && undoable > 0 -> {
                    log += "undo"
                    state = SchedulerReducer.reduce(state, SchedulerIntent.Undo)
                    undoable--
                    redoable++
                }
                roll < 14 && redoable > 0 -> {
                    log += "redo"
                    state = SchedulerReducer.reduce(state, SchedulerIntent.Redo)
                    undoable++
                    redoable--
                }
                roll < 24 && blocks -> recorded(state, worked, start, random) { log += it }?.let { (s, w) -> state = s; worked = w }
                else -> {
                    state = edited(state, random, blocks) { log += it } ?: return@repeat
                    if (state.panels != before.panels || state.hiddenPanels != before.hiddenPanels) {
                        undoable++
                        redoable = 0
                    }
                }
            }
            check(state, worked, ::told)
        }
        // With nothing of the user's over them, every slot that was worked is in its task's record again.
        state = cleared(state, ::told)
        check(state, worked, ::told)
        assertTrue(state.hiddenPanels.none { it.record }, "nothing stays hidden under nothing\n${told()}")
    }

    private fun rowsOf(s: SchedulerState): Map<String, Any> =
        s.panels.associate { "panels/" + it.id to (it as Any) } + s.hiddenPanels.associate { "hiddenPanels/" + it.id to (it as Any) } + s.tasks.values.associate { "tasks/" + it.id.value to (it as Any) }

    /** Which work stands where, shown and hidden. */
    private fun workOf(s: SchedulerState) = (0 until SLOTS).map { i -> inRecord(s, t0 + i * SLOT) to hiddenWork(s, t0 + i * SLOT) }

    private class Written(val here: Map<String, Long>, val there: Map<String, Long>, override val localIsTheAccount: Boolean) : RowNewer {
        override fun localNewer(kind: String, id: String): Boolean? =
            (writtenAt(kind, id, true) ?: return null) > (writtenAt(kind, id, false) ?: return null)

        override fun writtenAt(kind: String, id: String, onThisDevice: Boolean) = (if (onThisDevice) here else there)["$kind/$id"]
    }

    private fun liveOnTwoDevices(seed: Int, steps: Int) {
        var now = start
        withClock({ now }) {
            val random = Random(seed)
            val (first, done) = account(random)
            val account = OnDevice("account", first, done)
            val devices = listOf(OnDevice("desk", first, done), OnDevice("phone", first, done))
            val writes = ArrayList<Pair<String, Long>>()
            val log = ArrayList<String>()
            fun told(d: OnDevice) = "seed $seed, on two devices, ${d.name} after:\n  " + log.joinToString("\n  ") + drawn(d.state) +
                "\nworked: " + (0 until SLOTS).joinToString("") { d.worked[it]?.value?.takeLast(1) ?: "." } + "\nthe account:" + drawn(account.state)
            fun wrote(d: OnDevice, before: SchedulerState) {
                val was = rowsOf(before)
                val rows = rowsOf(d.state)
                for (key in was.keys + rows.keys) if (was[key] != rows[key]) d.written[key] = now
            }
            fun meet(d: OnDevice) {
                val theirs = rowsOf(account.state)
                val mine = rowsOf(d.state)
                val was = rowsOf(d.met)
                val pulled = writes.drop(d.seen).toMap()
                val merged =
                    if (mine == was) account.state
                    else SnapshotMerge.mergeStates(d.met, d.state, account.state, Written(d.written, pulled, localIsTheAccount = false), now)
                if (mine != was && theirs != was) {
                    // The other way round, the same.
                    val there = SnapshotMerge.mergeStates(d.met, account.state, d.state, Written(pulled, d.written, localIsTheAccount = true), now)
                    assertEquals(workOf(merged), workOf(there), "the same work on both\n${told(d)}")
                }
                val rows = rowsOf(merged)
                for (key in rows.keys + theirs.keys) if (rows[key] != theirs[key]) d.written[key]?.let { writes += key to it }
                d.seen = writes.size
                val worked = d.worked + account.worked
                account.state = merged
                account.worked = worked
                d.worked = worked
                d.metWorked = worked
                d.state = merged.copy(histories = d.state.histories, focusedWindow = d.state.focusedWindow)
                d.met = d.state
                d.written.clear()
                log += "${d.name} meets the account"
                check(d.state, d.worked) { told(d) }
            }
            repeat(steps) {
                now += 1 + random.nextInt(3) * 1_000L
                val d = devices.random(random)
                val before = d.state
                val roll = random.nextInt(100)
                SchedulerReducer.deviceId = { d.name }
                when {
                    roll < 20 -> { meet(d); return@repeat }
                    roll < 45 -> recorded(d.state, d.worked, now, random) { log += "${d.name}: $it" }?.let { (s, w) -> d.state = s; d.worked = w }
                    else -> edited(d.state, random, blocks = true) { log += "${d.name}: $it" }?.let { d.state = it }
                }
                wrote(d, before)
                check(d.state, d.worked) { told(d) }
            }
            for (d in devices + devices) meet(d)
            assertEquals(rowsOf(devices[0].state), rowsOf(devices[1].state), "one line on both\n${told(devices[0])}")
            val clear = cleared(devices[0].state) { told(devices[0]) }
            check(clear, devices[0].worked) { told(devices[0]) }
        }
    }

    @Test
    fun no_period_laid_over_the_past_ever_loses_work() {
        for (seed in 1..120) live(seed, steps = 40, blocks = false)
    }

    @Test
    fun no_block_laid_over_the_past_ever_loses_work() {
        for (seed in 1..200) live(seed, steps = 40, blocks = true)
    }

    @Test
    fun a_long_session_of_edits_behind_the_line_loses_no_work() {
        for (seed in 2001..2005) live(seed, steps = 200, blocks = seed % 2 == 0)
    }

    @Test
    fun what_two_devices_did_and_edited_apart_is_one_line_once_they_meet() {
        for (seed in 1..300) liveOnTwoDevices(seed, steps = 40)
    }
}
