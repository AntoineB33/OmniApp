package org.example.project

import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * A line moved as the engine moves it: at the end of a night the Sleep behind the line is recorded
 * (`SchedulerEngine.freezeSleepBehindLine`), then the breaks are stepped over the environment there.
 */
class LivedLine(var state: SchedulerState, var record: FrozenScreenBreaks? = null, private val tz: TimeZone = TimeZone.UTC) {
    private val ahead = 24 * 3_600_000L
    val events = ArrayList<BreakMachine.Event>()
    private var at: Long? = record?.untilMillis

    fun to(now: Long, mode: Int = DynamicPeriods.MODE_AT_SCREEN) = move(now) { env ->
        SchedulerDomain.stepScreenBreaks(state.screenBreaks, record, now, env.periods, mode)
    }

    fun act(now: Long, mode: Int = DynamicPeriods.MODE_AT_SCREEN) = move(now) { env ->
        SchedulerDomain.actScreenBreaks(state.screenBreaks, record, now, env.periods, mode)
    }

    private fun move(now: Long, step: (SchedulerDomain.BreakEnvironment) -> SchedulerDomain.BreakStep) {
        val from = at
        if (from != null && now > from) {
            val ended = SchedulerDomain.sleepRegions(state.sleep, from, now, tz).filter { it.endEpochMillis in (from + 1)..now }
            if (ended.isNotEmpty()) state = SchedulerReducer.reduce(state, SchedulerIntent.MaterializePastSleep(ended))
        }
        at = now
        val done = step(SchedulerDomain.breakEnvironment(state, now, now + ahead, tz, frozen = record, tasks = emptyList()))
        record = done.record
        events += done.events
    }
}
