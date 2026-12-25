package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/scheduler_requirements.md` R106–R111: *"When a change on the line is due to element rules triggered by
 * a user edit and has no other reasons to be there, then when this reason disappears, the change is removed"* — its
 * example: `"A → B"`, add A, remove A, *"Now the line is empty again"*. Here A is a "no screen" period the user draws:
 * through the default rules it moves every 5min and 15min break after it (a stretch of 15 minutes of "no screen" ends
 * their windows). The edit taken back (Ctrl+Z: the edit no longer exists, not a "x -> no …" placed over it), the
 * drawing is the one before it, to the minute. The account has a task that needs the eyes: with nothing to rest from, no
 * longer break stands.
 */
class ConsequenceLeavesWithItsReasonTest {
    private val day = 86_400_000L
    private val h = 3_600_000L

    private fun account(t0: Long): SchedulerState =
        SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
            .let { SchedulerReducer.reduce(it, SchedulerIntent.SetCellTitle(it.lists[it.rootListId]!!.cellIds[0], "Work")) }
            .copy(focusedWindow = org.example.project.scheduler.state.HistoryWindow.Calendar)

    private fun breaks(line: DrawnLine) =
        (line.breaks20.map { "20s" to it } + line.breaks5.map { "5min" to it } + line.breaks15.map { "15min" to it })
            .sortedBy { it.second.start }.map { (k, s) -> "$k ${s.start}..${s.end}" }

    @Test
    fun a_no_screen_period_drawn_then_taken_back_leaves_the_breaks_as_they_were() {
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        try {
            val t0 = 1_900_800_000_000L / day * day
            val now = t0 + 9 * h
            val state = account(t0)
            fun drawn(s: SchedulerState) = breaks(DrawnLine.of(s, now, now + day, TimeZone.UTC))
            val before = drawn(state)
            val edited = SchedulerReducer.reduce(state, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, now + 2 * h, now + 2 * h + 30 * 60_000L))
            assertNotEquals(before, drawn(edited), "the edit must have consequences for the check to mean anything")
            val back = SchedulerReducer.reduce(edited, SchedulerIntent.Undo)
            assertEquals(state.panels, back.panels, "Ctrl+Z took the period back")
            assertEquals(before, drawn(back))
        } finally {
            java.util.TimeZone.setDefault(zone)
        }
    }

    /**
     * The same, for any edit: random edits of the user's — a period of "no screen", of a kind of their own that a rule of
     * theirs triggers on (`"gym" → "no screen" on [r, r + 1h]`, `"gym" → no "20s break" on [l − 30min, l]`), the hour
     * before bed, a night, a removal of a 5min break — each drawn then taken back: the line drawn ahead is the one before
     * it (its breaks, its no-screen periods, its nights and hours before bed).
     */
    @Test
    fun any_edit_taken_back_leaves_the_line_drawn_as_it_was() {
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        try {
            val t0 = 1_900_800_000_000L / day * day
            val now = t0 + 9 * h
            var base = account(t0)
            base = SchedulerReducer.reduce(base, SchedulerIntent.AddPeriodKind("gym"))
            base = SchedulerReducer.reduce(base, SchedulerIntent.SetUserRules("- \"gym\" → \"no screen\" on [r, r + 1h]\n- \"gym\" → no \"20s break\" on [l - 30min, l]"))
            kotlin.test.assertNull(base.categoryRuleError)
            base = SchedulerReducer.reduce(base, SchedulerIntent.AddRestrictivePeriod("gym", now + 12 * h, now + 13 * h))
            fun drawn(s: SchedulerState): List<String> {
                val line = DrawnLine.of(s, now, now + day, TimeZone.UTC)
                fun spans(k: String, l: List<EyesRulesOracle.Span>) = l.map { "$k ${(it.start - now) / 1000}..${(it.end - now) / 1000}" }
                return breaks(line) + spans("no screen", EyesRulesOracle.merge(line.line.resting)) + spans("sleep", line.sleeps) + spans("before bed", line.beforeBeds)
            }
            val before = drawn(base)
            val kinds = listOf(PeriodKinds.NO_SCREEN, "gym", PeriodKinds.BEFORE_BED, PeriodKinds.SLEEP, PeriodKinds.noPeriodKind(PeriodKinds.BREAK_5MIN))
            var moved = 0
            for (seed in 0 until 30) {
                val rnd = kotlin.random.Random(seed)
                val kind = kinds[seed % kinds.size]
                val start = now + 10 * 60_000L + rnd.nextLong(20 * h) / 60_000L * 60_000L
                val edited = SchedulerReducer.reduce(base, SchedulerIntent.AddRestrictivePeriod(kind, start, start + (5 + rnd.nextLong(115)) * 60_000L))
                if (drawn(edited) != before) moved++
                val back = SchedulerReducer.reduce(edited, SchedulerIntent.Undo)
                assertEquals(base.panels, back.panels, "seed $seed: Ctrl+Z took the $kind back")
                assertEquals(before, drawn(back), "seed $seed: a $kind at ${(start - now) / 60_000} min taken back")
            }
            println("$moved of 30 edits moved the line drawn")
            kotlin.test.assertTrue(moved >= 20, "too few edits had consequences ($moved)")
        } finally {
            java.util.TimeZone.setDefault(zone)
        }
    }
}
