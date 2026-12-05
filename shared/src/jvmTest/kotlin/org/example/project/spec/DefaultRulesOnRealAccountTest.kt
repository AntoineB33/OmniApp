package org.example.project.spec

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.persistence.FrozenScreenBreakStore
import org.example.project.scheduler.persistence.createDefaultSchedulerStore
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.ui.TaskSchedulerViewModel

/**
 * **Does the calendar on a real account obey `docs/scheduler/default_scheduler_rules.md`?** — the line the app draws
 * ahead of now ([DrawnLine]) on a COPY of a real database, judged by [DefaultRulesOracle].
 *
 * Opt-in: nothing unless `omniapp.specCheckDir` names the directory holding the copy, which `./gradlew :shared:specCheck`
 * sets after copying the release DB there (`-PspecDb=<path>` for another one, `-PspecHours=` for the window, 48 by
 * default). The store is opened on the copy alone (`omniapp.stateDir` points at it); no engine runs, so the plan is the
 * one the account last saved.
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
        val state = TaskSchedulerViewModel(store = store, startupLogin = { null }).state.value
        val frozen = (store as? FrozenScreenBreakStore)?.loadFrozenScreenBreaks()
        val hours = (System.getProperty("omniapp.specHours") ?: "48").toLong()
        val now = System.currentTimeMillis()
        val until = now + hours * 3_600_000
        val line = DrawnLine.of(state, now, until, TimeZone.currentSystemDefault(), frozen)
        val violations = DefaultRulesOracle.check(line)
        println(
            "default rules on ${File(dir, "scheduler-state.db").length() / 1_000_000} MB account, next $hours h " +
                "(${line.breaks20.size} 20s, ${line.breaks5.size} 5min, ${line.breaks15.size} 15min breaks, ${line.sleeps.size} sleeps, ${line.tasks.size} task runs):\n" +
                DefaultRulesOracle.report(violations),
        )
        violations.firstOrNull()?.let { println("  around the first one:\n" + DrawnLine.dump(line, it.atMillis - 90 * 60_000, it.atMillis + 30 * 60_000)) }
        assertTrue(violations.isEmpty(), "${violations.size} places where the calendar breaks default_scheduler_rules.md (printed above)")
    }
}
