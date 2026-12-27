package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.example.project.scheduler.domain.PeriodKindConfig
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * PRD §17 **the hour before bed is covered by the period "before bed"**.
 *
 * The wind-down used to be a hard-coded extension of the sleep obstacle — a second mechanism for "where may
 * this task run", which is exactly what the resilience model exists to prevent (docs/invariants/scheduler.md). It is now one
 * restrictive period of one built-in KIND ([PeriodKinds.BEFORE_BED]), called "relaxing without screen", and it refuses every task
 * (`docs/scheduler/default constraints and optimization goals.md`, 2026-12-27: *"T → no "relaxing without screen""*, a default constraint
 * of each task) but those the user let into it.
 */
class BeforeBedPeriodTest {
    private val tz = TimeZone.UTC
    private val HOUR_MS = 3_600_000L

    private fun utc(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime(year, month, day, hour, minute).toInstant(tz).toEpochMilliseconds()

    /** A single "Solo" task (45-min minimum), the tree the fill runs over. */
    private fun soloTask(): Pair<SchedulerState, TaskId> {
        var s = SchedulerState.empty()
        val c0 = s.lists[s.rootListId]!!.cellIds[0]
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(c0, "Solo"))
        val solo = s.tasks.keys.first { s.tasks[it]!!.title == "Solo" }
        return SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(solo, 45)) to solo
    }

    private fun sleeping(): SchedulerState = soloTask().first.copy(sleep = SchedulerDomain.DEFAULT_SLEEP)

    // ----- the kind ------------------------------------------------------------------------------

    @Test
    fun before_bed_is_a_built_in_kind_that_turns_every_task_away() {
        assertTrue(PeriodKinds.BEFORE_BED in PeriodKinds.BUILT_IN)
        assertEquals(0.0, PeriodKinds.defaultResilience(PeriodKinds.BEFORE_BED))
        // Editable, unlike "no task allowed": a default a task may be given another value than.
        assertTrue(PeriodKinds.isResilienceEditable(PeriodKinds.BEFORE_BED))
        // Not the user's, so it can be neither defined again nor deleted — like the two the README names.
        assertFalse(PeriodKinds.isUserDefined(PeriodKinds.BEFORE_BED))
        val s0 = SchedulerState.empty()
        assertEquals(
            s0.periodKinds,
            SchedulerReducer.reduce(s0, SchedulerIntent.AddPeriodKind("before bed")).periodKinds,
        )
        assertTrue(PeriodKinds.BEFORE_BED in s0.allPeriodKinds)
    }

    @Test
    fun neither_the_hour_nor_the_night_brings_a_period_of_another_kind() {
        val config = PeriodKindConfig.DEFAULT
        for (kind in listOf(PeriodKinds.BEFORE_BED, PeriodKinds.SLEEP, PeriodKinds.NO_SCREEN, PeriodKinds.INACTIVITY, "deep focus")) {
            assertEquals(emptySet(), config.impliedKinds(kind), kind)
            assertEquals(emptySet(), config.assertedLayers(kind), kind)
        }
        assertFalse(PeriodKinds.isLayerKind(PeriodKinds.BEFORE_BED))
        assertFalse(PeriodKinds.coversNoScreen(PeriodKinds.BEFORE_BED))
    }

    @Test
    fun an_explicit_no_screen_period_over_the_hour_is_not_counted_twice() {
        // The plan MULTIPLIES covering resiliences, so a hand-drawn "No screen" period over a wind-down hour
        // must not be joined by a second, implied one — that would square a fractional resilience.
        val now = utc(2024, 1, 1, 10, 0)
        val windDown = SchedulerDomain.beforeBedPanels(SchedulerDomain.DEFAULT_SLEEP, now, now + 24 * HOUR_MS, tz).first()
        val drawn = SchedulerReducer.reduce(
            SchedulerState.empty(),
            SchedulerIntent.AddRestrictivePeriod(
                PeriodKinds.NO_SCREEN, windDown.startEpochMillis - HOUR_MS, windDown.endEpochMillis,
            ),
        ).panels.filter { it.isRestrictivePeriod }
        val periods = SchedulerDomain.restrictivePeriodsOf(drawn + windDown, PeriodKindConfig.DEFAULT)
        assertEquals(1, periods.count { it.kind == PeriodKinds.NO_SCREEN })
    }

    @Test
    fun a_legacy_user_defined_kind_of_that_name_decodes_into_the_built_in_one() {
        // docs/invariants/persistence.md persisted-DB compatibility: a payload written before the kind was built in could hold it
        // in the account's own list. `periodKinds` keeps only user-defined names, so it collapses into the
        // built-in — and the tasks' overrides, which are keyed by the NAME, go on answering for it.
        val (s0, solo) = soloTask()
        val hand = s0.copy(periodKinds = listOf(PeriodKinds.BEFORE_BED))
        val withValue =
            SchedulerReducer.reduce(hand, SchedulerIntent.SetTaskResilience(solo, PeriodKinds.BEFORE_BED, 0.5))
        val decoded = SchedulerStateCodec.decode(SchedulerStateCodec.encode(withValue))
        assertNotNull(decoded)
        assertEquals(emptyList(), decoded.periodKinds)
        assertEquals(1, decoded.allPeriodKinds.count { it == PeriodKinds.BEFORE_BED })
        assertEquals(0.5, decoded.tasks[solo]!!.resilienceFor(PeriodKinds.BEFORE_BED))
    }

    // ----- where the period falls ----------------------------------------------------------------

    @Test
    fun the_period_is_the_hour_ending_at_each_bedtime() {
        // Default schedule: "sleep" from 22:50 to 6:50, so the wind-down is [21:50, 22:50).
        val now = utc(2024, 1, 1, 10, 0)
        val to = now + 3L * 24 * HOUR_MS
        val windDowns = SchedulerDomain.beforeBedPanels(SchedulerDomain.DEFAULT_SLEEP, now, to, tz)
            .sortedBy { it.startEpochMillis }
        val nights = SchedulerDomain.sleepPanels(SchedulerDomain.DEFAULT_SLEEP, now, to, tz)
            .sortedBy { it.startEpochMillis }
        assertTrue(windDowns.isNotEmpty())
        assertEquals(utc(2024, 1, 1, 21, 50), windDowns.first().startEpochMillis)
        assertEquals(utc(2024, 1, 1, 22, 50), windDowns.first().endEpochMillis)
        // One per night, each ending exactly where that night begins.
        assertEquals(nights.map { it.startEpochMillis }, windDowns.map { it.endEpochMillis })
        windDowns.forEach {
            assertEquals(SchedulerDomain.BEFORE_BED_MILLIS, it.endEpochMillis - it.startEpochMillis)
            assertEquals(PeriodKinds.BEFORE_BED, it.restrictiveKind)
            assertTrue(it.isRestrictivePeriod && it.taskId == null)
        }
        assertTrue(SchedulerDomain.beforeBedPanels(null, now, to, tz).isEmpty())
    }

    @Test
    fun a_night_starting_just_past_the_window_still_contributes_its_hour() {
        // The hour lies BEFORE its window, so the query has to look one hour past its own right edge or the
        // wind-down of the very next night falls out of the answer.
        val now = utc(2024, 1, 1, 10, 0)
        val panels =
            SchedulerDomain.beforeBedPanels(SchedulerDomain.DEFAULT_SLEEP, now, utc(2024, 1, 1, 22, 30), tz)
        assertEquals(1, panels.size)
        assertEquals(utc(2024, 1, 1, 21, 50), panels.first().startEpochMillis)
    }

    @Test
    fun the_wind_down_drifts_with_the_wake_time_it_is_measured_back_from() {
        // Derived from [sleepPanels], never from a second reading of the schedule: the wake time drifts
        // toward its goal and the bedtime — and therefore the hour before it — drifts with it.
        val sleep = SchedulerDomain.DEFAULT_SLEEP.copy(goalWakeMinutes = 390, anchorEpochDay = 19723)
        val now = utc(2024, 1, 1, 10, 0)
        val to = now + 5L * 24 * HOUR_MS
        val nights = SchedulerDomain.sleepPanels(sleep, now, to, tz).sortedBy { it.startEpochMillis }
        val windDowns = SchedulerDomain.beforeBedPanels(sleep, now, to, tz).sortedBy { it.startEpochMillis }
        assertEquals(nights.map { it.startEpochMillis }, windDowns.map { it.endEpochMillis })
        assertTrue(nights.map { it.startEpochMillis }.distinct().size > 1, "the schedule did not drift")
    }

    // ----- what the fill does with it ------------------------------------------------------------

    @Test
    fun the_fill_lays_the_period_and_places_no_task_in_it() {
        val now = utc(2024, 1, 1, 10, 0)
        val panels = SchedulerDomain.fillSchedule(sleeping(), now, tz)
        val windDowns = panels.filter { it.restrictiveKind == PeriodKinds.BEFORE_BED }
        assertTrue(windDowns.isNotEmpty(), "the fill laid no wind-down period")
        val autos = panels.filter { it.auto }
        assertTrue(autos.isNotEmpty())
        windDowns.forEach { w ->
            assertEquals(SchedulerDomain.BEFORE_BED_PANEL_TITLE, w.title)
            assertTrue(
                autos.none { it.startEpochMillis < w.endEpochMillis && it.endEpochMillis > w.startEpochMillis },
                "a task was scheduled in the hour before bed",
            )
        }
    }

    @Test
    fun a_task_goes_on_through_the_wind_down_only_when_told_to() {
        val (base, solo) = soloTask()
        val offScreen = SchedulerReducer.reduce(base, SchedulerIntent.SetTaskResilience(solo, PeriodKinds.NO_SCREEN, 1.0))
            .copy(sleep = SchedulerDomain.DEFAULT_SLEEP)
        val now = utc(2024, 1, 1, 10, 0)
        fun worksBeforeBed(state: SchedulerState): Boolean {
            val panels = SchedulerDomain.fillSchedule(state, now, tz)
            val first = assertNotNull(panels.filter { it.restrictiveKind == PeriodKinds.BEFORE_BED }.minByOrNull { it.startEpochMillis })
            return panels.any { it.auto && it.taskId == solo && it.startEpochMillis < first.endEpochMillis && it.endEpochMillis > first.startEpochMillis }
        }
        assertFalse(worksBeforeBed(offScreen), "a default constraint of every task, on the screen or not")
        assertTrue(worksBeforeBed(SchedulerReducer.reduce(offScreen, SchedulerIntent.SetTaskResilience(solo, PeriodKinds.BEFORE_BED, 1.0))), "the user's word")
    }

    @Test
    fun the_period_is_derived_so_it_never_accumulates_and_never_reaches_the_wire() {
        val now = utc(2024, 1, 1, 10, 0)
        val once = SchedulerDomain.fillSchedule(sleeping(), now, tz)
        val windDowns = once.filter { it.restrictiveKind == PeriodKinds.BEFORE_BED }
        assertTrue(windDowns.isNotEmpty())
        // Regenerated, not kept: a second fill over the first's output holds the same ones, not twice as many.
        val twice = SchedulerDomain.fillSchedule(sleeping().copy(panels = once), now, tz)
        assertEquals(
            windDowns.map { it.id }.sorted(),
            twice.filter { it.restrictiveKind == PeriodKinds.BEFORE_BED }.map { it.id }.sorted(),
        )
        // ...and derived means it is stripped from the sync payload and out of the scheduling signature.
        windDowns.forEach { assertTrue(SchedulerDomain.isRegeneratedPanel(it)) }
        val state = sleeping()
        assertEquals(
            SchedulerDomain.schedulingSignature(state),
            SchedulerDomain.schedulingSignature(state.copy(panels = once)),
        )
    }

    @Test
    fun the_wind_down_cue_fires_where_the_period_starts() {
        // The engine reads the wind-down instants off the periods the fill laid, so the notification and the
        // band on the calendar can never say two different things.
        val now = utc(2024, 1, 1, 10, 0)
        val panels = SchedulerDomain.fillSchedule(sleeping(), now, tz)
        val instants =
            panels.filter { it.restrictiveKind == PeriodKinds.BEFORE_BED }.map { it.startEpochMillis }
        val nights = panels.filter { it.sleep }.map { it.startEpochMillis }
        assertTrue(instants.isNotEmpty())
        assertEquals(nights.map { it - SchedulerDomain.BEFORE_BED_MILLIS }.sorted(), instants.sorted())
    }
}
