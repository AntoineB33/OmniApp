package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PanelRepeats
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TimelineLevels
import org.example.project.scheduler.model.HiddenPanel
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock

/**
 * `docs/scheduler/scheduler_requirements.md`: *"The line is computed from all the user's edits, kept in the order they
 * were made … Where edits contradict each other, directly or through the rules, the newer one wins. An older edit gives
 * way only where, and as long as, it contradicts newer ones"*, with `docs/scheduler/calendar_requirements.md`'s removal.
 *
 * The blocks are stacked in the order of the edits that positioned them ([TimelineLevels.placed],
 * [TimelineLevels.raised]), a block moves whole ([TimelineLevels.carried]), and the rules are read off that stack.
 * Asked here of random calendars, at random, and then of the three things a move leaves behind it that are not the
 * stack: the hole rule's fill behind the line, an occurrence taken out of a repeating period, a night taken out of the
 * Sleep schedule.
 */
class ManualEditingTest {
    private val MIN = 60_000L
    private val HOUR = 60 * MIN
    private val DAY = 24 * HOUR
    private val SLOT = 5 * MIN
    private val SLOTS = 72
    private val pins = PanelPins(existence = true)
    private val kinds = listOf(PeriodKinds.NO_SCREEN, PeriodKinds.INACTIVITY, PeriodKinds.NO_COMPUTER_UNLOCKED, PeriodKinds.NO_PHONE_UNLOCKED)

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

    /** A and B at a screen, C away from one; no night, no automatic schedule. */
    private fun account(): SchedulerState {
        var s = SchedulerState.empty()
        listOf("A", "B", "C").forEachIndexed { i, title ->
            val row = s.lists[s.rootListId]!!.cellIds.let { it.getOrNull(i) ?: it.last() }
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(row, title))
        }
        val c = s.tasks.values.first { it.title == "C" }
        return s.copy(
            tasks = s.tasks + (c.id to c.copy(resilience = c.resilience + (PeriodKinds.NO_SCREEN to 1.0))),
            sleep = SleepSchedule(sleepDurationMinutes = 0),
            automaticSchedule = false,
            focusedWindow = HistoryWindow.Calendar,
        )
    }

    private fun SchedulerState.task(title: String): TaskId = tasks.values.first { it.title == title }.id

    private fun whatOf(panel: TaskPanel): String = panel.taskId?.let { "task:" + it.value } ?: panel.restrictiveKind

    /**
     * **The state of the line**, read the way `line_manager.py` reads it — what stands at every instant and on which
     * level, shown or hidden, and the work in the records — and not by the ids the pieces happen to carry, which an
     * edit is free to hand out anew.
     */
    private fun line(s: SchedulerState): List<Any?> {
        fun piece(p: TaskPanel, shown: Boolean) = listOf(whatOf(p), p.startEpochMillis, p.endEpochMillis, p.tmLevel, p.tmShare && p.taskId != null, shown)
        fun joined(pieces: List<List<Any>>): List<List<Any>> {
            // Two pieces of one thing on one level that touch are one stretch of it, however they are cut.
            val out = ArrayList<MutableList<Any>>()
            for (p in pieces.sortedWith(compareBy({ it[0] as String }, { it[3] as Int }, { it[5] as Boolean }, { it[4] as Boolean }, { it[1] as Long }))) {
                val last = out.lastOrNull()
                if (last != null && last[0] == p[0] && last[3] == p[3] && last[4] == p[4] && last[5] == p[5] && (last[2] as Long) >= (p[1] as Long)) {
                    last[2] = maxOf(last[2] as Long, p[2] as Long)
                } else {
                    out += p.toMutableList()
                }
            }
            return out
        }
        val blocks = joined(s.panels.filter(TimelineLevels::participates).map { piece(it, true) } + s.hiddenPanels.filter { !it.record }.map { piece(it.panel, false) })
        val patterns = TimelineLevels.patternsOf(s.panels, s.hiddenPanels).map { listOf(it.id, it.repeat) }.sortedBy { it.toString() }
        val others = s.panels.filterNot(TimelineLevels::participates).map { listOf(whatOf(it), it.startEpochMillis, it.endEpochMillis) }.sortedBy { it.toString() }
        val records = s.tasks.values.sortedBy { it.id.value }.map { it.id.value to SchedulerDomain.mergeOccupied(it.record) }
        val hiddenWork = s.hiddenPanels.filter { it.record }.map { Triple(it.panel.taskId, it.panel.startEpochMillis, it.panel.endEpochMillis) }.sortedBy { it.toString() }
        return listOf(blocks, patterns, others, records, hiddenWork, s.sleep?.skippedWakeEpochDays, s.sleep?.skippedBeforeBedEpochDays)
    }

    /** Where each block stands, whole — its pieces shown and hidden together — and whether it shares the width. */
    private fun blockSpans(s: SchedulerState): Map<String, Pair<List<TaskTimeRange>, String>> =
        (s.panels.filter(TimelineLevels::participates) + s.hiddenPanels.filterNot { it.record }.map { it.panel })
            .groupBy { it.tmBlockId }
            .mapValues { (_, pieces) ->
                SchedulerDomain.mergeOccupied(pieces.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }) to
                    (whatOf(pieces.first()) + if (pieces.first().tmShare) " shared" else "")
            }

    /** A random calendar of blocks laid, moved, resized and removed, ahead of the line. */
    private fun randomCalendar(random: Random, t0: Long, steps: Int): SchedulerState {
        var s = account()
        val tasks = listOf("A", "B", "C").map { s.task(it) to it }
        repeat(steps) {
            val shown = s.panels.filter(TimelineLevels::participates)
            val from = random.nextInt(SLOTS - 1)
            val to = minOf(SLOTS, from + 1 + random.nextInt(18))
            val roll = random.nextInt(100)
            s =
                when {
                    roll < 45 || shown.isEmpty() ->
                        if (random.nextBoolean()) {
                            SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(kinds.random(random), t0 + from * SLOT, t0 + to * SLOT))
                        } else {
                            val (id, title) = tasks.random(random)
                            SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(id, title, t0 + from * SLOT, t0 + to * SLOT, pins))
                        }
                    roll < 85 -> {
                        val p = shown.random(random)
                        val share = p.taskId != null && random.nextInt(4) == 0
                        SchedulerReducer.reduce(s, SchedulerIntent.UpdateTaskPanel(p.id, p.taskId, p.title, t0 + from * SLOT, t0 + to * SLOT, pins, allowOverlap = share))
                    }
                    else -> SchedulerReducer.reduce(s, SchedulerIntent.RemoveTaskPanel(shown.random(random).id))
                }
        }
        return s
    }

    private fun live(seed: Int) {
        val random = Random(seed)
        val t0 = (1_800_000_000_000L / DAY) * DAY
        withClock(t0 - 10 * DAY) {
            val start = randomCalendar(random, t0, 4 + random.nextInt(25))
            val before = line(start)
            fun told(what: String) = "seed $seed: $what\nbefore: $before"

            // Added, then removed: the line is what it was.
            val from = random.nextInt(SLOTS - 1)
            val to = minOf(SLOTS, from + 1 + random.nextInt(24))
            val added =
                if (random.nextBoolean()) {
                    SchedulerReducer.reduce(start, SchedulerIntent.AddRestrictivePeriod(kinds.random(random), t0 + from * SLOT, t0 + to * SLOT))
                } else {
                    val title = listOf("A", "B", "C").random(random)
                    SchedulerReducer.reduce(start, SchedulerIntent.AddTaskPanel(start.task(title), title, t0 + from * SLOT, t0 + to * SLOT, pins))
                }
            val newest = added.panels.filter(TimelineLevels::participates).maxBy { it.tmLevel }
            assertTrue(newest.tmOrigin.isBlank() && added.panels.none { it.tmOrigin == newest.id }, told("a block just placed is whole and on top"))
            val removed = SchedulerReducer.reduce(added, SchedulerIntent.RemoveTaskPanel(newest.id))
            // `docs/scheduler/calendar_requirements.md` (2026-12-06; the rule quoted above left the requirements on
            // 2026-11-12): removing a block B — a task, or a period — places a period "x -> no B" over it, on top.
            val b = newest.taskId
            val xKind = if (b != null) PeriodKinds.noTaskKind(b) else PeriodKinds.noPeriodKind(newest.restrictiveKind)
            val x = removed.panels.singleOrNull { it.restrictiveKind == xKind && it.startEpochMillis == t0 + from * SLOT && it.endEpochMillis == t0 + to * SLOT }
            assertNotNull(x, told("add [$from,$to) then remove: no period x -> no B"))
            // *"It actually doesn't remove B but places a period x"*: B is there still, wholly under x.
            val under = removed.hiddenPanels.filter { it.panel.tmBlockId == newest.id }.map { it.panel.startEpochMillis to it.panel.endEpochMillis }
            assertEquals(listOf(x.startEpochMillis to x.endEpochMillis), under, told("removed: B is not under x"))
            // Where nothing else stood under it, x (on top, the newest) hides nothing: the line is what it was, B and x.
            val crossed = start.panels.filter(TimelineLevels::participates).any { it.endEpochMillis > x.startEpochMillis && it.startEpochMillis < x.endEpochMillis } ||
                start.hiddenPanels.any { it.panel.endEpochMillis > x.startEpochMillis && it.panel.startEpochMillis < x.endEpochMillis }
            if (!crossed) {
                val xKey = listOf(xKind, x.startEpochMillis, x.endEpochMillis)
                val withoutX = line(removed).toMutableList()
                val bKey = listOf(whatOf(newest), x.startEpochMillis, x.endEpochMillis)
                withoutX[0] = (withoutX[0] as List<*>).filterNot { (it as List<*>).take(3) == xKey || it.take(3) == bKey }
                assertEquals(before, withoutX, told("add [$from,$to) then remove"))
            }

            // Moved, then moved back — one block, or two, put back in either order: the line is what it was.
            val shown = start.panels.filter(TimelineLevels::participates)
            if (shown.isEmpty()) return@withClock
            val moving = shown.shuffled(random).distinctBy { it.tmBlockId }.take(1 + random.nextInt(2))
            var s = start
            // A hand drags what it sees of a block — any of its pieces shown — by as much, and back by as much.
            fun drag(block: String, shift: Long): Boolean {
                val piece = s.panels.firstOrNull { it.tmBlockId == block && TimelineLevels.participates(it) } ?: return false
                s = SchedulerReducer.reduce(
                    s,
                    SchedulerIntent.UpdateTaskPanel(piece.id, piece.taskId, piece.title, piece.startEpochMillis + shift, piece.endEpochMillis + shift, pins, allowOverlap = piece.tmShare),
                )
                return true
            }
            val back = ArrayList<Pair<String, Long>>()
            for (p in moving) {
                val shift = (random.nextInt(2 * SLOTS) - SLOTS) * SLOT
                if (shift != 0L && drag(p.tmBlockId, shift)) back += p.tmBlockId to -shift
            }
            if (random.nextBoolean()) back.reverse()
            // (A block wholly hidden by the other one's move cannot be taken by the hand: nothing to ask of it.)
            for ((block, shift) in back) if (!drag(block, shift)) return@withClock
            // `docs/scheduler/scheduler_requirements.md` (the rule "moved back, the line is what it was" left it on
            // 2026-11-12): "the newer one wins" — every block stands where it stood, whole, and the ones put back are
            // the newest edits, on top in the order they were put back.
            assertEquals(blockSpans(start), blockSpans(s), told("moved ${moving.map { it.tmBlockId }} and back: a block is not where it was"))
            val top = (s.panels.filter(TimelineLevels::participates).map { it.tmBlockId to it.tmLevel } +
                s.hiddenPanels.filterNot { it.record }.map { it.panel.tmBlockId to it.panel.tmLevel })
                .groupBy({ it.first }, { it.second }).mapValues { (_, l) -> l.max() }
                .entries.sortedBy { it.value }.map { it.key }.takeLast(back.size)
            assertEquals(back.map { it.first }, top, told("moved ${moving.map { it.tmBlockId }} and back: the blocks put back are not on top"))
        }
    }

    @Test
    fun added_then_removed_or_moved_then_moved_back() {
        for (seed in 1..400) live(seed)
    }

    @Test
    fun a_block_moved_away_and_back_is_the_newest_edit() {
        // X then Y laid on one spot, Y on top; X moved away and back is the newest edit, so X is on top.
        val t0 = (1_800_000_000_000L / DAY) * DAY
        withClock(t0 - DAY) {
            var s = account()
            s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(s.task("A"), "A", t0 + 10 * HOUR, t0 + 12 * HOUR, pins))
            s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(s.task("B"), "B", t0 + 11 * HOUR, t0 + 13 * HOUR, pins))
            val before = line(s)
            fun shownOf(state: SchedulerState, title: String) =
                state.panels.filter { it.taskId == state.task(title) }.map { (it.startEpochMillis - t0) / HOUR to (it.endEpochMillis - t0) / HOUR }
            assertEquals(listOf(10L to 11L), shownOf(s, "A"))
            // What the hand takes is what it sees of A, 10–11; the hour B hides moves with it: A is one block.
            val x = s.panels.single { it.taskId == s.task("A") }
            val away = SchedulerReducer.reduce(s, SchedulerIntent.UpdateTaskPanel(x.id, x.taskId, x.title, t0 + 20 * HOUR, t0 + 21 * HOUR, pins))
            assertEquals(listOf(20L to 22L), shownOf(away, "A"))
            assertEquals(listOf(11L to 13L), shownOf(away, "B"))
            assertTrue(away.hiddenPanels.isEmpty())
            val y = away.panels.single { it.taskId == s.task("A") }
            val back = SchedulerReducer.reduce(away, SchedulerIntent.UpdateTaskPanel(y.id, y.taskId, y.title, t0 + 10 * HOUR, t0 + 12 * HOUR, pins))
            // `docs/scheduler/scheduler_requirements.md`: "the newer one wins" — put back, A is the newest edit, over B.
            assertEquals(listOf(10L to 12L), shownOf(back, "A"), "A, put back after B was placed, is above it")
            assertEquals(listOf(12L to 13L), shownOf(back, "B"))
            // And dragged onto B from elsewhere, A goes over it, B back whole once A leaves.
            val onto = SchedulerReducer.reduce(away, SchedulerIntent.UpdateTaskPanel(y.id, y.taskId, y.title, t0 + 11 * HOUR, t0 + 13 * HOUR, pins))
            assertEquals(listOf(11L to 13L), shownOf(onto, "A"))
            assertEquals(emptyList(), shownOf(onto, "B"))
            val z = onto.panels.single { it.taskId == s.task("A") }
            val off = SchedulerReducer.reduce(onto, SchedulerIntent.UpdateTaskPanel(z.id, z.taskId, z.title, t0 + 20 * HOUR, t0 + 22 * HOUR, pins))
            assertEquals(listOf(11L to 13L), shownOf(off, "B"))
        }
    }

    @Test
    fun a_past_period_dragged_away_and_back_leaves_the_line_as_it_was() {
        val t0 = 1_700_000_000_000L / DAY * DAY
        fun at(hour: Double) = t0 + (hour * HOUR).toLong()
        withClock(t0 + 2 * DAY) {
            val base = account()
            val a = base.task("A")
            // A worked on both sides of 10–11, and a "no screen" period there. Dragged away, nothing fills 10–11
            // (`docs/scheduler/`, 2026-12-04); brought back, the line is what it was.
            val worked = base.copy(tasks = base.tasks + (a to base.tasks.getValue(a).copy(record = listOf(TaskTimeRange(at(8.0), at(10.0)), TaskTimeRange(at(11.0), at(12.0))))))
            val laid = SchedulerReducer.reduce(worked, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, at(10.0), at(11.0)))
            val period = laid.panels.single { it.isRestrictivePeriod }
            val before = line(laid)
            val away = SchedulerReducer.reduce(laid, SchedulerIntent.UpdateTaskPanel(period.id, null, period.title, at(14.0), at(15.0), pins))
            assertEquals(listOf(TaskTimeRange(at(8.0), at(10.0)), TaskTimeRange(at(11.0), at(12.0))), away.tasks.getValue(a).record.sortedBy { it.startEpochMillis })
            assertTrue(away.panels.none { it.tmFill })
            assertTrue(away.panels.single { it.id == period.id }.tmLeft.isEmpty())
            val back = SchedulerReducer.reduce(away, SchedulerIntent.UpdateTaskPanel(period.id, null, period.title, at(10.0), at(11.0), pins))
            assertEquals(before, line(back))
            assertTrue(back.hiddenPanels.isEmpty())

            // A fill an older build laid ([TaskPanel.tmFill], remembered by [TaskPanel.tmLeft]) is still taken back
            // when the period is brought back over it.
            val (filledId, withId) = away.allocatePanelId()
            val old =
                withId.copy(
                    panels = withId.panels.map { if (it.id == period.id) it.copy(tmLeft = listOf(TaskTimeRange(at(10.0), at(11.0)))) else it } +
                        TaskPanel(filledId, null, "Inactivity", at(10.0), at(11.0), periodKind = PeriodKinds.INACTIVITY, inactivity = true, tmFill = true),
                )
            val oldBack = SchedulerReducer.reduce(old, SchedulerIntent.UpdateTaskPanel(period.id, null, period.title, at(10.0), at(11.0), pins))
            assertTrue(oldBack.panels.none { it.tmFill })
            assertTrue(oldBack.panels.single { it.id == period.id }.tmLeft.isEmpty())
        }
    }

    @Test
    fun an_occurrence_moved_out_of_its_pattern_and_back_is_the_patterns_again() {
        val t0 = (1_800_000_000_000L / DAY) * DAY
        withClock(t0 - DAY) {
            val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
            val s = SchedulerReducer.reduce(account(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, t0 + 10 * HOUR, t0 + 11 * HOUR, repeatEveryDays = 1))
            val base = s.panels.single { it.repeat != null }
            val second = assertNotNull(PanelRepeats.occurrence(base, 2, tz))
            val before = line(s)
            val out = SchedulerReducer.reduce(s, SchedulerIntent.UpdateTaskPanel(second.id, null, second.title, second.startEpochMillis + HOUR, second.endEpochMillis + HOUR, pins))
            val own = out.panels.single { it.patternOrigin == second.id }
            assertEquals(setOf(2L), out.panels.single { it.id == base.id }.repeat?.skipped)
            val back = SchedulerReducer.reduce(out, SchedulerIntent.UpdateTaskPanel(own.id, null, own.title, second.startEpochMillis, second.endEpochMillis, pins))
            assertEquals(before, line(back))
            assertTrue(back.panels.none { it.patternOrigin.isNotBlank() })
            assertEquals(s.panels, back.panels)
            // Put back anywhere else, it stays a block of its own.
            val elsewhere = SchedulerReducer.reduce(out, SchedulerIntent.UpdateTaskPanel(own.id, null, own.title, second.startEpochMillis + 2 * HOUR, second.endEpochMillis + 2 * HOUR, pins))
            assertEquals(setOf(2L), elsewhere.panels.single { it.id == base.id }.repeat?.skipped)
        }
    }

    @Test
    fun a_night_dragged_out_of_the_sleep_schedule_and_back_is_the_schedules_again() {
        val t0 = (1_800_000_000_000L / DAY) * DAY
        withClock(t0 - 3 * DAY) {
            val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
            val s = account().copy(sleep = SleepSchedule(wakeMinutes = 7 * 60, goalWakeMinutes = 7 * 60, sleepDurationMinutes = 8 * 60))
            val night = SchedulerDomain.sleepPanels(s.sleep, t0, t0 + DAY, tz).first()
            val before = line(s)
            val out =
                SchedulerReducer.reduce(
                    s,
                    SchedulerIntent.PlaceDerivedPeriod(PeriodKinds.SLEEP, night.startEpochMillis, night.endEpochMillis, night.startEpochMillis + HOUR, night.endEpochMillis + HOUR),
                )
            val period = out.panels.single { it.restrictiveKind == PeriodKinds.SLEEP }
            assertEquals(night.id, period.patternOrigin)
            assertTrue(out.sleep!!.skippedWakeEpochDays.isNotEmpty())
            val back = SchedulerReducer.reduce(out, SchedulerIntent.UpdateTaskPanel(period.id, null, period.title, night.startEpochMillis, night.endEpochMillis, pins))
            assertEquals(before, line(back))
            assertTrue(back.panels.none { it.restrictiveKind == PeriodKinds.SLEEP && SchedulerDomain.isUserPlaced(it) })
            // Two units, as the move out made: Ctrl+Z walks the night back out, then the period back in.
            val once = SchedulerReducer.reduce(back, SchedulerIntent.Undo)
            assertEquals(out.sleep!!.skippedWakeEpochDays, once.sleep!!.skippedWakeEpochDays)
            val twice = SchedulerReducer.reduce(once, SchedulerIntent.Undo)
            assertEquals(line(out), line(twice))
        }
    }

    @Test
    fun what_a_block_left_is_persisted_and_an_older_payload_has_none() {
        val panel = TaskPanel("panel/1", null, "No screen", 0, HOUR, periodKind = PeriodKinds.NO_SCREEN, tmLeft = listOf(TaskTimeRange(-HOUR, 0)))
        val s = account().copy(panels = listOf(panel), nextPanelCounter = 2)
        val decoded = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(s)))
        assertEquals(panel.tmLeft, decoded.panels.single().tmLeft)
        // The undo history keeps it too.
        val snapshot = assertNotNull(SchedulerStateCodec.decodeSnapshot(SchedulerStateCodec.encodeSnapshot(s)))
        assertEquals(panel.tmLeft, snapshot.panels.single().tmLeft)
        val older =
            """
            {"rootListId":"L","lists":[{"id":"L","parentCellId":null,"cellIds":["c0"]}],
             "cells":[{"id":"c0","parentListId":"L","taskId":null}],
             "tasks":[],
             "panels":[{"id":"panel/0","title":"No screen","start":0,"end":3600000,"noScreen":true,"tmLevel":3}]}
            """.trimIndent()
        val old = assertNotNull(SchedulerStateCodec.decode(older))
        assertTrue(old.panels.single().tmLeft.isEmpty())
        assertEquals(3, old.panels.single().tmLevel)
    }

    /**
     * When a block was placed and when its percentage was said, which order the edits, survive a restart, a sync and the
     * history, on the shown and on the hidden pieces; a payload an older build wrote has neither.
     */
    @Test
    fun the_dates_of_a_block_survive_a_round_trip_and_older_payloads_have_none() {
        val shown = TaskPanel("panel/1", null, "Read", 0, HOUR, pinned = true, pins = PanelPins(existence = true), presence = 0.4, tmLevel = 2, statedAtMillis = 50, saidAtMillis = 90)
        val hidden = HiddenPanel(shown.copy(id = "panel/2", startEpochMillis = HOUR, endEpochMillis = 2 * HOUR, tmOrigin = "panel/1"))
        val s = account().copy(panels = listOf(shown), hiddenPanels = listOf(hidden), nextPanelCounter = 3)
        val text = SchedulerStateCodec.encode(s)
        for (back in listOf(assertNotNull(SchedulerStateCodec.decode(text)), assertNotNull(SchedulerStateCodec.decodeSnapshot(SchedulerStateCodec.encodeSnapshot(s))))) {
            assertEquals(50L to 90L, back.panels.single().let { it.statedAtMillis to it.saidAtMillis })
            assertEquals(50L to 90L, back.hiddenPanels.single().panel.let { it.statedAtMillis to it.saidAtMillis })
        }
        val older = text.replace(Regex(""",?\s*"(statedAtMillis|saidAtMillis)"\s*:\s*-?\d+"""), "")
        assertTrue("AtMillis\":50" !in older && "AtMillis\":90" !in older)
        val old = assertNotNull(SchedulerStateCodec.decode(older))
        assertEquals(listOf<Long?>(null, null, null, null), listOf(old.panels.single(), old.hiddenPanels.single().panel).flatMap { listOf(it.statedAtMillis, it.saidAtMillis) })
        assertEquals(0.4, old.panels.single().presence)
    }
}
