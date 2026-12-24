package org.example.project.spec

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.LivedLine
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.persistence.FrozenScreenBreakStore
import org.example.project.scheduler.persistence.createDefaultSchedulerStore
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel

/**
 * **Does the calendar on a real account obey `docs/scheduler/default_scheduler_rules.md`?** — the line the app draws
 * ahead of now ([DrawnLine]) on a COPY of a real database, judged by [EyesRulesOracle].
 *
 * Opt-in: nothing unless `omniapp.specCheckDir` names the directory holding the copy, which `./gradlew :shared:specCheck`
 * sets after copying the release DB there (`-PspecDb=<path>` for another one, `-PspecHours=` for the window, 48 by
 * default, `-PspecNow=` for the chip). The store is opened on the copy alone (`omniapp.stateDir` points at it); no engine
 * runs: the plan is made once, by `RefreshSchedule` from now, as this build makes it.
 *
 * **The line is first walked from where the copy left it to now** ([walkedTo]), as the app does before it draws anything
 * (`SchedulerEngine.catchUpAfterNotRunning`, `docs/invariants/screen-breaks.md` § *The devices' mode*): the copy of an
 * app closed at 18:54 holds the breaks banked to 18:54, and the line drawn at 19:40 without the walk read the future off
 * the breaks the machine places in between (20s at 19:06:41 and 19:27:01) but the past off a record holding none of
 * them — a 20s break "due" at the chip and the one at 19:51:41 "placed by no rule" (2026-12-17), a calendar the app
 * never draws.
 */
class DefaultRulesOnRealAccountTest {
    private val previousDeviceId = SchedulerReducer.deviceId

    @AfterTest
    fun restoreDeviceId() {
        SchedulerReducer.deviceId = previousDeviceId
    }

    @Test
    fun the_calendar_of_a_real_account_obeys_the_default_rules() {
        val dir = System.getProperty("omniapp.specCheckDir")?.let(::File) ?: return
        assertEquals(dir.canonicalFile, System.getProperty("omniapp.stateDir")?.let(::File)?.canonicalFile, "the store must open the copy, never a live state dir")
        val store = createDefaultSchedulerStore()!!
        val loaded = TaskSchedulerViewModel(store = store, startupLogin = { null }).state.value
        val hours = (System.getProperty("omniapp.specHours") ?: "48").toLong()
        // (`-PspecNow=yyyy-MM-ddTHH:mm:ss`, local time: the chip elsewhere than the clock, to replay a finding)
        val now = System.getProperty("omniapp.specNow")?.takeIf { it.isNotBlank() }
            ?.let { java.time.LocalDateTime.parse(it).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }
            ?: System.currentTimeMillis()
        val (saved, frozen) = walkedTo(now, loaded, (store as? FrozenScreenBreakStore)?.loadFrozenScreenBreaks())
        val until = now + hours * 3_600_000
        // The plan as THIS build makes it: the saved one was made around the breaks of the build that saved it. The fill
        // reads the breaks through the record the engine hands it ([SchedulerReducer.frozenScreenBreaks]).
        SchedulerReducer.frozenScreenBreaks = { frozen }
        // (as a calendar showing the whole window asks: the plan reaches its end, `CalendarHorizonFixture`)
        SchedulerReducer.scheduleHorizonEndMillis = { it + hours * 3_600_000 }
        val state =
            try {
                SchedulerReducer.reduce(saved, SchedulerIntent.RefreshSchedule(now, horizonCapMillis = until))
            } finally {
                SchedulerReducer.releaseEngineSeams()
            }
        val planEnd = state.panels.filter { it.taskId != null && !it.isRestrictivePeriod && !it.screenBreak }.maxOfOrNull { it.endEpochMillis } ?: now
        println("plan made to ${"%.1f".format((planEnd - now) / 3_600_000.0)} h ahead")
        val line = DrawnLine.of(state, now, until, TimeZone.currentSystemDefault(), frozen)
        val violations = line.check()
        println(
            "default rules on ${File(dir, "scheduler-state.db").length() / 1_000_000} MB account, next $hours h " +
                "(${line.breaks20.size} 20s, ${line.breaks5.size} 5min, ${line.breaks15.size} 15min breaks, ${line.sleeps.size} sleeps, ${line.tasks.size} task runs):\n" +
                line.report(violations),
        )
        violations.firstOrNull()?.let { println("  around the first one:\n" + line.dump(it.at - 90 * 60_000, it.at + 30 * 60_000)) }
        assertTrue(violations.isEmpty(), "${violations.size} places where the calendar breaks default_scheduler_rules.md (printed above)")
    }

    companion object {
        /**
         * The state and record as the app holds them once it has walked the line from where [record] left it to [now]
         * (`SchedulerEngine.catchUpAfterNotRunning`), in mode "rest" (*"the now line almost instantly catch up by advancing
         * rapidly in mode "rest""*): the nights ended on the way recorded, no break begun there.
         */
        internal fun walkedTo(now: Long, state: SchedulerState, record: FrozenScreenBreaks?, tz: TimeZone = TimeZone.currentSystemDefault()): Pair<SchedulerState, FrozenScreenBreaks?> {
            if (record == null || record.untilMillis >= now) return state to record
            val walk = LivedLine(state, record, tz)
            walk.to(record.untilMillis, org.example.project.scheduler.domain.DynamicPeriods.MODE_AWAY)
            walk.to(now)
            return walk.state to walk.record
        }
    }
}
