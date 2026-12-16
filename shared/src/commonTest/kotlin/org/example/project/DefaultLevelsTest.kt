package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.example.project.scheduler.domain.DefaultLevel
import org.example.project.scheduler.domain.DefaultLevels
import org.example.project.scheduler.domain.NewElementDefaults
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.SnapshotMerge

/**
 * User 2026-12-16: *"For every action in the app, there is an option to apply it to other elements, but it must also have
 * an option to set the default value. This means that even the default value has a default value and so on…"*
 */
class DefaultLevelsTest {
    private val state = SchedulerState.empty().copy(timers = listOf(TimerEntry(id = "t", label = "tea", durationSeconds = 180)))
    private val timer = SearchDomain.resolve(state, listOf("Timer/t"), { emptyMap() }).single()
    private val builtIn = NewElementDefaults.TIMER.durationSeconds

    private fun run(s: SchedulerState, intents: List<SchedulerIntent>) = intents.fold(s) { acc, i -> SchedulerReducer.reduce(acc, i) }
    private fun at(s: SchedulerState, level: Int) = DefaultLevels.resolved(s, Kind.Timer, level).timer!!.durationSeconds
    private fun row(s: SchedulerState, level: Int, seconds: Int) =
        run(s, listOf(SchedulerIntent.SetDefaultLevel("Timer", level, DefaultLevel(level, "Timer", timer = NewElementDefaults.TIMER.copy(durationSeconds = seconds)))))

    @Test
    fun a_level_with_no_row_follows_its_default_and_the_chain_ends_at_the_apps() {
        assertEquals(builtIn, at(state, 2))
        assertEquals(builtIn, at(state, 7))
        val s = row(state, 4, 600)
        assertEquals(listOf(600, 600, 600, builtIn), listOf(2, 3, 4, 5).map { at(s, it) }, "2 and 3 follow 4; 5 is the app's")
        assertEquals(builtIn, at(run(s, DefaultLevels.backToDefault(s, Kind.Timer, 4)), 2), "back to its default: the row taken out")
    }

    @Test
    fun every_level_reads_and_writes_through_level_ones_actions() {
        val s = row(state, 3, 600)
        val levels = DefaultLevels.levelsOf(SearchDomain.resolve(s, listOf("Creation/Timer@3"), { emptyMap() }))
        assertEquals(mapOf(Kind.Timer to 3), levels)
        val shown = DefaultLevels.stateAt(s, levels)
        assertEquals(600, shown.newTimerDefaults.durationSeconds)
        val written = DefaultLevels.atLevel(s, levels, SchedulerIntent.SetNewTimerDefaults(shown.newTimerDefaults.copy(durationSeconds = 900)))
        val after = run(s, listOf(written))
        assertEquals(900, at(after, 3))
        assertEquals(state.newTimerDefaults, after.newTimerDefaults, "level 1 untouched")
        assertEquals("Default of the default of a new timer", DefaultLevels.creationName(Kind.Timer, 3))
    }

    @Test
    fun a_value_is_made_its_default_and_given_it_back_at_every_level() {
        val action = AddedAction.TimerDuration
        assertEquals(Kind.Timer, DefaultLevels.defaultKindOf(action, listOf(timer)))
        // Level 0 → 1: the timer's 3 min is what a new timer starts with.
        val s1 = run(state, DefaultLevels.makeDefaultValue(state, Kind.Timer, action, 0, timer, 0L))
        assertEquals(180, s1.newTimerDefaults.durationSeconds)
        // Level 1 → 2: that default's default.
        val s2 = run(s1, DefaultLevels.makeDefaultValue(s1, Kind.Timer, action, 1, timer, 0L))
        assertEquals(180, at(s2, 2))
        // Level 1 changed, then back to its default (level 2's).
        val s3 = run(s2, listOf(SchedulerIntent.SetNewTimerDefaults(s2.newTimerDefaults.copy(durationSeconds = 60))))
        val creation = SearchDomain.resolve(s3, listOf("Creation/Timer"), { emptyMap() }).single()
        assertEquals(180, run(s3, DefaultLevels.backToDefaultValue(s3, Kind.Timer, action, 1, listOf(creation), 0L)).newTimerDefaults.durationSeconds)
        // The element, back to its default (level 1's 60 s).
        assertEquals(60, run(s3, DefaultLevels.backToDefaultValue(s3, Kind.Timer, action, 0, listOf(timer), 0L)).timers.single().durationSeconds)
        // Level 2, back to its default: the app's.
        val s4 = run(s2, DefaultLevels.backToDefaultValue(s2, Kind.Timer, action, 2, listOf(creation), 0L))
        assertEquals(builtIn, at(s4, 2))
    }

    /** Every value of every kind's default configuration: made level 2's from level 1, and only that value. */
    @Test
    fun every_default_value_of_every_kind_moves_alone_along_the_chain() {
        val s = SchedulerState.empty().copy(
            newAlarmDefaults = NewElementDefaults.ALARM.copy(soundSeconds = 7, repeats = false, enabled = false, alert = org.example.project.scheduler.model.AlertSettings.RING.copy(voice = false)),
            newAlarmTimes = NewElementDefaults.ALARM_TIMES.copy(fixedMinutes = 61),
            newTimerDefaults = NewElementDefaults.TIMER.copy(durationSeconds = 77, soundSeconds = 9, alert = org.example.project.scheduler.model.AlertSettings.RING.copy(voice = false)),
            newReminderDefaults = NewElementDefaults.reminderDefaults(NewElementDefaults.REMINDER.copy(spanDays = 3.0)),
            newReminderTimes = NewElementDefaults.REMINDER_TIMES.copy(fixedMinutes = 75),
            newQuotaDefaults = NewElementDefaults.QUOTA.copy(title = "Q", amount = 4.0, unit = "h", repeats = false),
            newWorkplaceDefaults = NewElementDefaults.WORKPLACE.copy(windows = emptyList()),
            newTaskDefaults = org.example.project.scheduler.domain.NewTaskDefaults.DEFAULT.copy(categoryIds = listOf("c")),
        )
        var moved = 0
        for (kind in DefaultLevels.KINDS) {
            val row = SearchDomain.resolve(s, listOf("Creation/" + kind.name), { emptyMap() }).single()
            val actions = AddedAction.entries.filter { DefaultLevels.defaultKindOf(it, listOf(row)) == kind }
            for (a in actions) {
                val after = run(s, DefaultLevels.makeDefaultValue(s, kind, a, 1, row, 0L))
                val two = DefaultLevels.stateAt(after, kind, 2)
                val builtIn = DefaultLevels.stateAt(SchedulerState.empty(), kind, 2)
                assertEquals(SearchDomain.groupValue(s, a, row), SearchDomain.groupValue(two, a, row), "$kind $a: level 2 holds level 1's")
                for (b in actions - a) {
                    if (SearchDomain.groupValue(s, b, row) == SearchDomain.groupValue(s, a, row)) continue
                    assertEquals(SearchDomain.groupValue(builtIn, b, row), SearchDomain.groupValue(two, b, row), "$kind $a carried $b")
                }
                moved++
            }
        }
        assertEquals(true, moved >= 20, "$moved values")
    }

    @Test
    fun synced_rows_round_trip_heal_and_merge_row_by_row() {
        assertEquals(emptyList(), SchedulerStateCodec.decode(SchedulerStateCodec.encode(SchedulerState.empty()))!!.defaultLevels)
        val s = row(state, 2, 600)
        assertEquals(s.defaultLevels, SchedulerStateCodec.decode(SchedulerStateCodec.encode(s))!!.defaultLevels)
        assertEquals(
            listOf("Timer@2"),
            DefaultLevels.healed(listOf(DefaultLevel(2, "Timer"), DefaultLevel(1, "Timer"), DefaultLevel(2, "Nope"), DefaultLevel(2, "Timer"))).map { it.id },
        )
        val base = SchedulerStateCodec.encodeSnapshot(state)
        val here = SchedulerStateCodec.encodeSnapshot(row(state, 2, 600))
        val there = SchedulerStateCodec.encodeSnapshot(row(state, 3, 900))
        val merged = SchedulerStateCodec.decodeSnapshot(SnapshotMerge.merge(base, here, there)!!)!!
        assertEquals(listOf(600, 900), listOf(2, 3).map { at(merged, it) })
        assertNull(DefaultLevels.levelOf("Timer@1"))
    }
}
