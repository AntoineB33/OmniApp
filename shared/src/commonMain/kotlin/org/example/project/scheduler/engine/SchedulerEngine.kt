package org.example.project.scheduler.engine

import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.example.project.DebugFlags
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.AlarmDomain
import org.example.project.scheduler.domain.TimerDomain
import org.example.project.scheduler.domain.PlanBlock
import org.example.project.scheduler.domain.PlanTask
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.RestrictivePeriod
import org.example.project.scheduler.domain.RuleProgram
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.AlternativeSpan
import org.example.project.scheduler.sync.PeerPlacement
import kotlin.concurrent.Volatile
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.AlertSettings
import org.example.project.scheduler.model.RulePlacement
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.model.ScreenBreak
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.persistence.DeviceSleepGapStore
import org.example.project.scheduler.persistence.SleepGapRecord
import org.example.project.scheduler.persistence.DeclaredAwaySpanRecord
import org.example.project.scheduler.persistence.DeclaredAwayStore
import org.example.project.scheduler.persistence.SleepScanCheckpointStore
import org.example.project.scheduler.platform.AppVolume
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.platform.DeviceSleepGap
import org.example.project.scheduler.platform.Diagnostics
import org.example.project.scheduler.platform.GlobalShortcut
import org.example.project.scheduler.platform.GlobalShortcutBindings
import org.example.project.scheduler.platform.deviceLockedIntervals
import org.example.project.scheduler.platform.currentDeviceKind
import org.example.project.scheduler.platform.isScreenActive
import org.example.project.scheduler.platform.NotificationTarget
import org.example.project.scheduler.platform.cancelSystemNotifications
import org.example.project.scheduler.platform.sendSystemNotification
import org.example.project.scheduler.platform.recentSleepGaps as platformRecentSleepGaps
import org.example.project.scheduler.platform.VoiceCue
import org.example.project.scheduler.platform.VoiceUtterance
import org.example.project.scheduler.sync.PeerCapability
import org.example.project.scheduler.sync.PeerCycle
import org.example.project.scheduler.sync.PeerMessage
import org.example.project.scheduler.sync.SchedulerPeerChannel
import kotlin.random.Random
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import org.example.project.scheduler.platform.speak as platformSpeak
import org.example.project.scheduler.platform.stopSpeaking
import org.example.project.scheduler.sync.DeviceHeartbeatPublisher
import org.example.project.scheduler.sync.BreakWindow
import org.example.project.scheduler.sync.NextBreakState
import org.example.project.scheduler.sync.PauseCueGateway
import org.example.project.scheduler.sync.PresenceState
import org.example.project.scheduler.sync.RealtimePresence
import org.example.project.scheduler.state.DevicePlanResources
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.planQ
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock
import org.example.project.time.SimAppClock
import org.example.project.time.SystemAppClock

// PRD §15: the furthest back (in sim time) the boundary sweeps scan, purely a scan/bookkeeping bound — it
// exceeds the fastest sim speed's reach between sweeps (300× advances 300 s over the 1 s tick) so a live
// fast-forward never clips a crossing out of the scan. Whether a scanned crossing actually FIRES is decided
// separately, by its real-time age ([BoundarySweep] vs [LOOK_AWAY_START_FRESH_MILLIS]) — never by this cap.
private const val LOOK_AWAY_SWEEP_CAP_MILLIS: Long = 10L * 60 * 1_000

// How fresh a boundary crossing must be — a budget in **real** time, measured DIRECTLY ([BoundarySweep]),
// never approximated by sim distance — for its user-audible output (notification / voice cue) to fire.
// A crossing older than this means the process could not run when it happened (device asleep, app
// suspended), where a late cue is noise; a crossing the running engine merely *observed* late (accelerated
// clock, a time-link re-anchor jump, a busy main thread) measures fresh by real age and always fires — the
// trigger is a function of the timeline, not of how the sweep wake-ups align with the calendar.
private const val LOOK_AWAY_START_FRESH_MILLIS: Long = 2_000

// How long the scheduling rules ([SchedulerDomain.schedulingSignature]) must have stopped changing before the OTHER
// DEVICES are told — the election of who plans (`docs/invariants/scheduler.md` § *One device plans*). One second: a
// typed value, a dragged panel or a burst of pulled changes costs one election, not one per change. It delays no
// run: the scheduler runs from scratch on this device at every change. Sim time, like every other engine delay.
private const val RESCHEDULE_DEBOUNCE_MILLIS: Long = 1_000

// the first stage of a progressive fill
// ([SchedulerEngine.dispatchProgressivePlan]); every next stage reaches twice as far, up to $t_goal$.
internal const val PROGRESSIVE_FIRST_STAGE_MILLIS: Long = SchedulerDomain.PROGRESSIVE_FIRST_STAGE_MILLIS

// "if the definitive schedule is found for any t < t1,
// then 10 seconds later [it] must be found for any t < t1 + 10 minutes". Every stage extends by at least
// [PROGRESSIVE_MIN_ADVANCE_MILLIS], so each must be published within this of the previous one.
internal const val PROGRESSIVE_PACE_MILLIS: Long = 10_000

// The requirement's own step: the least a stage may add to the definitive front.
internal const val PROGRESSIVE_MIN_ADVANCE_MILLIS: Long = 10L * 60 * 1_000

// What a stage keeps back from the pace for everything but the search (the fill's own passes, the dispatch, a
// device slower than its last measurement).
private const val PROGRESSIVE_PACE_MARGIN_MILLIS: Long = 3_000

/**
 * *10 minutes steps from the $now line$*: **where the next step of a
 * progressive fill ends** — exactly [PROGRESSIVE_MIN_ADVANCE_MILLIS] past the front already made definitive
 * ([reachedMillis]; the line, for the first step). *"Each of its steps has 10 seconds to work deeply on the schedule
 * and deliver the best possible schedule for the 10 minutes it focuses on: step n is focused on [now + 10min·(n+1),
 * now + 10min·(n+2)]"* — the search of each step reaches one decision window past it
 * ([ScheduleOptimizer.searchMarginMillis], hours: the big picture first), and emits its ten minutes.
 *
 * Until 2026-11-11 the stages DOUBLED (1 h, 2 h, 4 h … to the end of the week), each searching what the pace left; the
 * front now moves ten minutes per step and what lies past it is the instant schedule's (§ *Two paces*,
 * `InstantSchedule`). [stageMillis], [first] and [planHoursPerSecond] are kept for the callers' shape.
 */
@Suppress("UNUSED_PARAMETER")
internal fun progressiveStageCapMillis(
    nowMillis: Long,
    reachedMillis: Long,
    stageMillis: Long,
    first: Boolean,
    planHoursPerSecond: Double,
): Long = (if (first) nowMillis else maxOf(reachedMillis, nowMillis)) + PROGRESSIVE_MIN_ADVANCE_MILLIS

/**
 * `docs/scheduler_score.md` § *Degradation*: the search time a step covering [spanMillis] may spend — what the pace
 * leaves after this device's measured cost of the step's own passes ([planHoursPerSecond]; unmeasured, a second),
 * capped at [PROGRESSIVE_STAGE_SEARCH_MILLIS] — and `docs/scheduler/scheduler_requirements.md`, user rule 2026-11-18: **`q` of
 * it**: 0 searches nothing (the fastest run, the least CPU), 1 every millisecond the pace leaves
 * ([org.example.project.scheduler.state.SchedulerState.planResources]). The pace itself is never given up: a step is
 * published within the ten seconds whatever `q` is. Below 1, the search gives back what it does not use: it stops once
 * it has gone `q²` of this without finding anything better (`SearchBudget.paced`, built by the plan reductions).
 */
internal fun pacedStepSearchMillis(spanMillis: Long, planHoursPerSecond: Double, q: Double): Long {
    val predicted =
        if (planHoursPerSecond <= 0.0) UNMEASURED_STAGE_COST_MILLIS
        else (spanMillis / 3_600_000.0 / planHoursPerSecond * 1000.0).toLong()
    val paced = (PROGRESSIVE_PACE_MILLIS - PROGRESSIVE_PACE_MARGIN_MILLIS - predicted).coerceIn(0L, PROGRESSIVE_STAGE_SEARCH_MILLIS)
    return (paced * (if (q.isNaN()) 0.0 else q.coerceIn(0.0, 1.0))).toLong()
}

/**
 * `docs/scheduler_score.md` § *How far a run goes*: **the time-granted search of a run pauses once it has bought
 * nothing for `q`'s patience of steps in a row** ([SchedulerDomain.barrenSearchPatienceSteps]), and probes again after a
 * gap of that many steps, doubling (up to [SchedulerDomain.BARREN_SEARCH_MAX_SKIP_STEPS]) while each probe finds
 * nothing. A probe that lowers the score resumes it at once. At `q = 1` it never pauses. One per run.
 *
 * Measured 2026-11-30 on 12- and 30-task trees: at `q = 1` the search spent ~6 s a step for 37 steps and lowered the
 * score at none of them; the cheap passes (the policy and the improver, ~10–45 ms a step) made every gain.
 */
internal class BarrenSearchPause {
    private var barren = 0
    private var gap = 0
    private var skip = 0

    /** Whether the step about to run is given its search time; a paused step is not, and counts down the gap. */
    fun searchThisStep(): Boolean {
        if (skip == 0) return true
        skip--
        return false
    }

    /** What the search of a step given time did ([gained]: it lowered the score), under the `q` in force. */
    fun searched(gained: Boolean, q: Double) {
        val patience = SchedulerDomain.barrenSearchPatienceSteps(q)
        if (gained || patience == null) {
            barren = 0
            gap = 0
            return
        }
        if (++barren < patience) return
        gap = if (gap == 0) patience else minOf(2 * gap, SchedulerDomain.BARREN_SEARCH_MAX_SKIP_STEPS)
        skip = gap
        // The probe after the gap that finds nothing pauses it again, for twice as long.
        barren = patience - 1
    }
}

/** How far ahead of the line a re-plan's rules reach before they are sent to the peers a second time (one hour). */
internal const val PEER_RULES_REACH_MILLIS: Long = 60L * 60 * 1000

/** At most this much wall time between two sets of rules a running re-plan sends to the peers (thirty minutes). */
internal const val PEER_RULES_INTERVAL_MILLIS: Long = 30L * 60 * 1000

// The longest a step searches for the best score: the pace less what is kept back for its own passes
// (§ *Two paces*: "each of its steps has 10 seconds to work deeply").
internal const val PROGRESSIVE_STAGE_SEARCH_MILLIS: Long = PROGRESSIVE_PACE_MILLIS - PROGRESSIVE_PACE_MARGIN_MILLIS

// What a stage's own passes are assumed to cost before this device has measured one.
private const val UNMEASURED_STAGE_COST_MILLIS: Long = 1_000

// `docs/invariants/scheduler.md` § *One device plans*: the most runs one published set of rules carries (a week of
// 15-min runs is ~450), so a message stays well inside Realtime's broadcast size limit.
private const val MAX_PUBLISHED_PLACEMENTS: Int = 2_000

// Real-time cap on each sleep while the manual "Look away now" rest counts down (see [restartLookAway]).
private const val LOOK_AWAY_RESUME_POLL_MILLIS: Long = 200

// PRD §15: what the end of a look-away break announces (see [SchedulerEngine.announceResumeWork]). Posted as a
// notification, not merely spoken, so the History window's Notifications column shows a break's end as well as
// its start; the `resume_work` voice cue speaks the same thing.
private const val RESUME_WORK_TITLE: String = org.example.project.scheduler.state.NotificationTitles.SCREEN_BREAK_OVER
private const val RESUME_WORK_MESSAGE: String = "Resume your work"

// PRD §7/§15: the title every system-wide chord's receipt is posted under (see
// [SchedulerEngine.announceShortcutReceived]). One shared title, so the receipts group together in the
// History window's Notifications column and in the OS's own notification list — the chord itself is the
// message, which is what tells the user WHICH press landed.
private const val SHORTCUT_RECEIVED_TITLE: String = org.example.project.scheduler.state.NotificationTitles.SHORTCUT_RECEIVED

// PRD §11: what the CHORD turning notifications back ON announces (see [SchedulerEngine.setNotificationsEnabled];
// the switch announces nothing). The
// only notification the mute cannot hide, because it is posted from the far side of the flip — which is what
// makes the un-mute chord's own (still-muted, hence swallowed) receipt visible after all.
private const val NOTIFICATIONS_ON_TITLE: String = org.example.project.scheduler.state.NotificationTitles.NOTIFICATIONS_ON
private const val NOTIFICATIONS_ON_MESSAGE: String = "OmniApp will notify you again"

// PRD §12/§15 device-sleep detection: the *real*-time gap between two advance ticks that means the process was
// suspended (the device slept). It is the production tick cadence × 3 — a fixed REAL duration that does NOT
// scale with the (possibly accelerated) sim tick rate, so device inactivity is detected by the same ~90 s real
// gap at every speed.
private const val DEVICE_SLEEP_THRESHOLD_MILLIS: Long = 90L * 1_000

// PRD §15 device-sleep gaps: how far before a detected sleep's coarse start the OS sleep/wake log is scanned
// for the EXACT interval(s) to record. A margin past the tick-gap boundary so a sleep that began a little
// before the last tick (up to one tick cadence) is still captured.
private const val GAP_QUERY_MARGIN_MILLIS: Long = 5L * 60 * 1_000

// PRD §15 device-sleep gaps: how far back the launch backfill scans this device's OS sleep/wake log to publish
// past sleeps as synced gaps. Only the most-recent qualifying rest actually reseeds a pose (the 5/15-min poses
// recur ≤2h apart), so a few days amply covers "the sleep that seeded my poses" while staying idempotent.
private const val SLEEP_GAP_BACKFILL_HORIZON_MILLIS: Long = 3L * 24 * 60 * 60 * 1_000

// PRD §15: stand-in device id for gaps recorded while sync is disabled / signed out, so a local-only install
// still tags its rows with something stable (it never reaches the remote table).
private const val LOCAL_DEVICE_ID: String = "local"

// PRD §15: how often the active-session beat samples `isScreenActive()` and extends the current session in the
// LOCAL store. Mirrors the advance-tick cadence (1 s under sim / 30 s in production) so the session timeline
// tracks the same `now` the schedule does. The beat NEVER talks to the server — opens, extends and finalizes
// are all local-only; the rows ride the next reconcile, whichever trigger fires it.
private const val ACTIVE_SESSION_BEAT_MILLIS_SIM: Long = 1_000

// How often, in REAL time, the advance tick writes the open session's end to the local store while accelerated
// ([SchedulerEngine.boundOpenSession]) — the tick itself runs every 50 ms there, and a row write per display frame
// would buy nothing. At 1x the tick's own cadence is the bound.
private const val SESSION_BOUND_REAL_MILLIS_ACCEL: Long = 1_000

// The PHONE's activity model: the app being in the FOREGROUND is the only activity signal, expressed as a
// one-minute LEASE — each beat (every [PHONE_SESSION_LEASE_MILLIS] in production) claims activity from `now`
// to `now + 1 min`, so consecutive beats merge into one continuous session and a backgrounded/killed app
// reads as inactive within a minute without relying on a finalize ever running. The lease deliberately
// over-reports by up to one minute after the last renewal — that IS the spec's granularity.
private const val PHONE_SESSION_LEASE_MILLIS: Long = 60L * 1_000

// The phone's foreground-lease length. (The debug fast-break override now retimes only the 5-min break's
// interval/duration — not this lease — so the lease keeps its production one-minute granularity. Live cross-
// device presence is the WebSocket, which drops within moments of a lock/suspend regardless of this lease.)
private fun phoneSessionLeaseMillis(): Long = PHONE_SESSION_LEASE_MILLIS

// The now-line display cadence while time is ACCELERATED. Fine enough that the now-line glides instead of
// jumping once per schedule tick (the reported x300 "jumps" anomaly) — on the phone as well as the desktop.
// The phone's clock is accelerated via the desktop time-link even though DebugFlags.TIME_SIMULATION is off
// there, so every accelerated cadence keys off the clock's actual speed ([timeAccelerated]), not the flag.
private const val ADVANCE_DISPLAY_MILLIS_ACCEL: Long = 50
// The real-time engine cadence for schedule banking and housekeeping. The Compose UI samples the visual
// now-line from the frame clock, so this is deliberately unrelated to display refresh.
private const val ADVANCE_TICK_MILLIS_PROD: Long = 30L * 1_000
// The finer cadence used for the schedule-advance dispatch and the horizon/active-session polls while
// accelerated (the display now-line moves faster still, every [ADVANCE_DISPLAY_MILLIS_ACCEL]).
private const val ADVANCE_TICK_MILLIS_ACCEL: Long = 1_000
// Coarsest sim-time between schedule advances (banking auto records / re-deriving panels). The display
// now-line moves every display tick; the heavier advance only needs ~1 s-of-sim granularity — banking
// records at sub-second sim resolution is pointless and just churns the reducer.
private const val SCHEDULE_ADVANCE_STEP_MILLIS: Long = 1_000

/**
 * `side-dev/README.md` § *Progressive Calculation*, the escape clause: **the most steps one journey of the
 * now-line may be walked in.**
 *
 * The line's step is one minimum execution time ([SchedulerDomain.sweepStepMillis]), and that is what the walk
 * asks for. But the journey's LENGTH is not the app's to choose — a machine asleep for a week, a debug leap of
 * a month — and an account whose finest minimum is one minute would ask for tens of thousands of commits, on
 * the dispatcher every sweep and every advance is queued behind (ADR 0009). So the stride is widened, once,
 * to bring the whole journey inside this many steps: "if exact schedules cannot be found in time, approved
 * approximation strategies must be used". It only ever bites on a journey no ordinary tick takes — 3 h of
 * ground at a 15-minute minimum is 12 steps — and it is logged when it does.
 */
private const val MAX_SWEEP_STEPS: Int = 2_000

// How long the restart catch-up waits for the OS lock history of the stretch the app did not run in before walking it
// all in mode 2 ([SchedulerEngine.catchUpAfterNotRunning]). Nothing banks meanwhile; the window is already drawn.
private const val CATCH_UP_LOCK_QUERY_MILLIS: Long = 8_000

// How far ahead of the line a journey's plan is made at a time ([SchedulerEngine.planJourney]).
private const val JOURNEY_PLAN_STEP_MILLIS: Long = 24L * 60L * 60L * 1000L

// How far back the banking reads the recorded work a break may not be banked over — past the walk's own reach.

// How often, in REAL time, the line's position is written with the banked screen breaks when nothing else moved.
private const val FROZEN_LINE_PERSIST_MILLIS: Long = 20_000L

// How far ahead of the line the break machine's inputs are compiled ([SchedulerEngine.BreakInputs]); they are compiled
// again when the line has crossed half of it — a trigger the compile arms, never a tick.
private const val BREAK_INPUTS_REACH_MILLIS: Long = 24L * 60L * 60L * 1000L

// How long a transition, a wind-down or a reminder the interpreter crossed waits for the cue sweep before it is too
// late to be worth saying (the sweep's own real-age budget then decides; this only keeps the queues bounded).
private const val PENDING_CUE_REACH_MILLIS: Long = 10L * 60L * 1000L

// How far ahead the next scheduled sleep window's end is looked for, to arm the freezing of a Sleep period.
private const val PAST_SLEEP_CHECK_REACH_MILLIS: Long = 2L * 24L * 60L * 60L * 1000L

/**
 * PRD §9/§12: how often the engine re-reads the OS lock/standby history that feeds
 * [SchedulerReducer.noScreenEvidence]. Reading it costs a process launch (a PowerShell query on Windows), so it
 * is emphatically NOT on the advance cadence — 10 min, the same bucket the calendar's own layer scan uses.
 */

/**
 * PRD §9/§12: how far back the engine asks about. The evidence only has to cover the span still waiting to be
 * banked — the panels that elapsed since the last tick — so a day of slack is generous even across a long
 * suspend, and it keeps the query bounded (ADR 0009: never O(total history)). The RETROACTIVE strip at startup
 * asks over the display window instead, once.
 */
private const val NO_SCREEN_EVIDENCE_LOOKBACK_MILLIS: Long = 24L * 60 * 60 * 1000

// `side-dev/README.md` § *Progressive Calculation*: how long a wake may wait on the server for the account's
// mode-3 stretches before walking the line anyway. The line's own motion is not the network's to hold up, so
// this is short and its failure mode is the previous behaviour exactly: the whole journey in mode 2.
private const val AWAY_SPAN_FETCH_TIMEOUT_MILLIS: Long = 3_000L

// PRD §18 Alarms: how late (in REAL time, measured by [BoundarySweep] like every other boundary) a crossed
// alarm instant may be and still ring on a device that has no OS alarm clock (see [launchAlarmSweep]). That
// sweep self-delays to each ring's instant, so a running app crosses it within milliseconds; a larger real
// age means the process was suspended (machine asleep, lid shut) straight through the ring, where sounding
// it on resume is only noise. More generous than [LOOK_AWAY_START_FRESH_MILLIS] because an alarm is still
// worth hearing a few seconds late, whereas a stale look-away cue is not.
private const val ALARM_FRESH_MILLIS: Long = 60_000

/** What the record of a ring the device was away for says after its name ([SchedulerEngine.recordMissedRing]). */
internal const val MISSED_RING_NOTE: String = "  ·  not sounded: the device was away"

// PRD §18 Alarms: how far the recomputed real instant of the armed ring may drift before the OS alarm is
// rewritten. Only the debug sim clock drifts at all (it re-derives the real instant every display tick); on the
// production clock the value is exactly stable, so this never applies.
private const val ALARM_REARM_TOLERANCE_MILLIS: Long = 1_000

// PRD §12/§15: the window the server derivation (and its local fallback) considers — the last 168 hours, the
// same horizon §9/§12 use for "the calendar the user can change". Older pauses age out of the bands.
private const val PAUSE_DERIVE_HORIZON_MILLIS: Long = 168L * 60 * 60 * 1_000

/**
 * Bundle of the single process-shared [TaskSchedulerViewModel] + its already-started [SchedulerEngine],
 * handed to `App()` so the Android foreground service and the Activity render/drive one source of truth
 * (one state, one notification stream). Null on platforms where `App()` creates them itself.
 */
class AppSchedulerHost(val vm: TaskSchedulerViewModel, val engine: SchedulerEngine)

/**
 * PRD §18 Alarms: the one ring this device currently has armed with the OS — which alarm ([alarmId]), the
 * **real** wall-clock instant ([atMillis]) it goes off at, and everything needed to actually ring it. The OS
 * knows nothing of the debug sim clock, so the engine converts before handing it over (see
 * `SchedulerEngine.realInstantFor`).
 *
 * The ring parameters travel *with* the armed alarm (rather than being looked up when it fires) so the ring is
 * exactly what was armed: it survives a cold process that has to rebuild its state, and — for a **one-off** —
 * it cannot be silenced by the peer that rang a moment earlier syncing its own "this one-off has rung" disarm
 * back to us first. PRD §18 says the alarm rings on *every* phone of the account.
 *
 * Only the soonest ring is ever armed; the platform receiver calls `SchedulerEngine.onAlarmFire`, which rings
 * it and arms the one after it.
 */
enum class RingKind(val label: String) {
    /** PRD §18: a wall-clock time of day on a set of local weekdays. */
    Alarm(org.example.project.scheduler.state.NotificationTitles.ALARM),

    /** PRD §18: one stored instant, fixed when the countdown was started. */
    Timer(org.example.project.scheduler.state.NotificationTitles.TIMER),

    /**
     * PRD §14: a reminder tag falling due. It reaches the ring seam through the same [ArmedAlarm] the other
     * two do — one ring path, one sound set — but it is never *armed*: a device has one OS alarm slot and it
     * belongs to the alarms and the timers (`alarms-and-timers.md`), so a reminder is announced by the running
     * app, from the ordered cue sweep, exactly as a screen break is.
     */
    Reminder(org.example.project.scheduler.state.NotificationTitles.REMINDER),
}

data class ArmedAlarm(
    val alarmId: String,
    val atMillis: Long,
    val label: String = "",
    val soundSeconds: Int = AlarmEntry.DEFAULT_ALARM_SOUND_SECONDS,
    /**
     * PRD §11/§18: the row's four channels and its chosen sound ([AlertSettings]) — **the whole of how this
     * ring makes itself heard**, travelling with the armed ring for the reason above: what rings has to be
     * what was armed, down to the phone that must still buzz for a row whose sound the user turned off.
     */
    val alert: AlertSettings = AlertSettings.RING,
    /**
     * PRD §14/§18: **which sort of thing is ringing** — the one distinguishing bit, and what the ring is
     * called where it is shown ([RingKind.label]). A timer is due at one absolute instant instead of a
     * wall-clock time of day, and that is the *whole* difference between the first two — so both are armed,
     * swept and rung through this same type, and this says only which list `onAlarmFire` puts the row back in
     * and what to title the notification. It travels with the armed ring (into the phone's OS intent
     * included) rather than being inferred from the id, so the routing is stated, not guessed.
     */
    val kind: RingKind = RingKind.Alarm,
) {
    /**
     * Whether this ring came from the timers. **Derived from [kind]**, never stored beside it: it is the one
     * question the arming, the OS intent and the fire path ask, and two fields answering it is how they would
     * come to disagree.
     */
    val timer: Boolean get() = kind == RingKind.Timer
}

/** PRD §13: a compact `HH:MM` label for a schedule-unit step deadline in the task-switch notification. */
private fun formatClockTime(dateTime: LocalDateTime): String {
    val hh = dateTime.hour.toString().padStart(2, '0')
    val mm = dateTime.minute.toString().padStart(2, '0')
    return "$hh:$mm"
}

/**
 * The headless scheduling engine: the time/notification/voice loops that used to live in `App.kt`'s
 * Compose `LaunchedEffect`s, lifted into a plain coroutine-driven object so they can run **without a UI**
 * (in the Android foreground service) and, when the UI is present, drive it from the same single source of
 * truth. Each former `LaunchedEffect(key)` becomes a `collectLatest` over a `distinctUntilChanged` flow of
 * that key — identical "cancel the prior run when the key changes" semantics — or a one-shot `launch` for
 * the keyless effects.
 *
 * It owns the advancing [nowMillis] (which the UI observes for the now-line/calendar), drives the §9
 * reschedule events, and posts the §11/§13/§15 notifications and §15 voice cues. The bookkeeping that was
 * `remember`ed in the composable is now plain fields, so it survives a `collectLatest` restart exactly as
 * the `remember`ed state survived a re-key.
 *
 * [clock] must be the same clock the UI shell reads (the sim clock under time simulation, else
 * [org.example.project.time.SystemAppClock]); [scope] outlives the UI (the service scope on Android, the
 * app-lifetime composition scope on desktop). Call [start] exactly once.
 */
class SchedulerEngine(
    private val vm: TaskSchedulerViewModel,
    private val clock: AppClock,
    private val scope: CoroutineScope,
    /**
     * Where the two EXPENSIVE re-plans are reduced ([dispatchPlan]) — `null` reduces them inline on [scope]
     * like every other dispatch.
     *
     * [scope] is a main-thread scope on both hosts (the composition's on desktop, the service's on Android),
     * because nearly everything this engine does is a cheap edge that belongs there. The fill inside
     * `RefreshSchedule`/`ExtendSchedule` is the exception: it is 25–80 ms on a real account (see
     * `PerfBenchmarkTest`), which is four visible frames spent on the frame loop every time a rule change
     * settles. Handing just those two to [Dispatchers.Default] takes them off it; the rest of the engine —
     * the cue sweep, the notifications, the tray and audio seams — stays exactly where it was, which is the
     * point of naming one dispatcher for one job instead of moving the whole engine.
     *
     * The default is `null` so tests keep reducing on their own (virtual-time) scheduler and nothing about
     * their ordering changes; the two production hosts pass [Dispatchers.Default].
     */
    private val planDispatcher: CoroutineDispatcher? = null,
    /**
     * R86/R89: where the big scheduler's steps are computed (a progressive step, a held input's) — [planDispatcher] unless
     * a host gives the big scheduler a dispatcher of its own. The production hosts pass
     * [org.example.project.scheduler.platform.bigSchedulerDispatcher]: threads of a LOWER priority, so the
     * instantaneous scheduler's fills — the 10-s script and every calendar window's, on [planDispatcher] and the
     * calendar's own dispatcher — win the cores the big scheduler wants at the same time. Measured on the release
     * account (`:shared:scriptsProbe -PprobeOnly=launch`, 2026-12-11): the week a calendar draws right after a launch
     * went from 60–2,800 ms (the big scheduler starting beside it) to 39–88 ms (26–47 ms with the probe run as a foreground app). The big scheduler's pace asks 10 min of
     * plan per 10 s, which a lower priority does not threaten.
     */
    private val stepDispatcher: CoroutineDispatcher? = planDispatcher,
    /**
     * `docs/scheduler_score.md` § *Degradation*: whether the engine's re-plans spend the time the progressive pace
     * leaves each stage on REACHING the best score (the exhaustive search, the desktop's solver). Wall time, so the
     * default is off: tests reduce on a virtual clock and would otherwise wait on a real one. Both production hosts
     * pass `true`.
     */
    private val planSearch: Boolean = false,
    /**
     * How far one run of the scheduler goes past the line: null — every host — is $t_{goal}$, `now + 168 h`
     * ([SchedulerDomain.scheduleGoalEndMillis]). A test bounds it, since a run walks ten-minute steps to its end.
     */
    private val runReachMillis: Long? = null,
    /** The memory limit on the plan a run stores ([SchedulerDomain.PLAN_RUN_BUDGET]); a test lowers it. */
    private val planRunBudget: Int = SchedulerDomain.PLAN_RUN_BUDGET,
    /**
     * `docs/scheduler_score.md` § *How far a run goes*: whether a run from scratch goes as far as `q`'s WORK budget
     * takes it ([SchedulerDomain.runWorkBudgetMillis], wall time) rather than a week. Wall time, so the default is
     * off, like [planSearch]: tests reduce on a virtual clock, and their runs keep the week. Both production hosts
     * pass `true`.
     */
    private val planReachByWork: Boolean = false,
    /**
     * `docs/scheduler_score.md` § *Automatic q*: read this device's processors at start and set the `q` it uses while
     * its user has set none ([DevicePlanResources]). The hosts turn it on; a test keeps the fixed default, so its runs
     * do not depend on the machine.
     */
    private val autoPlanResources: Boolean = false,
    private val tz: TimeZone = TimeZone.currentSystemDefault(),
    // PRD §15: what kind of device this is — only the phone speaks the "pause finished" cue. Injectable for tests.
    private val deviceKind: DeviceKind = currentDeviceKind(),
    // PRD §15: whether this device's screen is active right now. Injectable for tests.
    private val screenActive: () -> Boolean = ::isScreenActive,
    // PRD §11/§15: the voice sink (defaults to the platform speaker — the bundled shared cue audio where the
    // phrase has a recording, live synthesis otherwise); injectable so what was SAID is assertable in tests.
    private val speak: (VoiceUtterance) -> Unit = ::platformSpeak,
    // PRD §15: the speaker's cut — the phrase sounding now and every one queued behind it ([stopSpeaking]); injectable
    // so the voice switch's mute ([launchVoiceSwitchMute]) is assertable.
    private val stopSpeech: () -> Unit = ::stopSpeaking,
    // PRD §11: the notification sink and the "withdraw what is already showing" seam (default to the platform
    // notifier); injectable for the same reason [speak] is — what the app POSTED is otherwise unassertable,
    // and the mute below is precisely a rule about that call and not about the log beside it.
    private val postNotification: (String, String, NotificationTarget) -> Unit = ::sendSystemNotification,
    private val clearNotifications: () -> Unit = ::cancelSystemNotifications,
    // PRD §15 device-sleep gaps: LOCAL-ONLY store for the exact pause intervals read from the OS sleep log;
    // null disables gap recording. These feed this device's own rest-pose seeding / Inactivity bands only —
    // they are NEVER synced any more (the cross-device sleep-gap channel is retired; see CLAUDE.md).
    private val sleepGapStore: DeviceSleepGapStore? = null,
    // PRD §15: the OS sleep/wake-log query (defaults to the platform reader); injectable for tests.
    private val sleepGapQuery: (Long) -> List<DeviceSleepGap> = ::platformRecentSleepGaps,
    // PRD §8: this device's own "not unlocked" history over a window (defaults to the platform reader; `null` = the
    // log could not be read). The one reader of it here: the no-screen evidence scan and the restart catch-up's modes.
    private val lockedIntervalsQuery: (Long, Long) -> List<DeviceSleepGap>? = ::deviceLockedIntervals,
    // PRD §15 device-sleep gaps: LOCAL-ONLY watermark of how far the OS sleep/wake log has been scanned, so the
    // launch backfill resumes instead of re-reading the full 3-day horizon each launch; null re-scans it fully.
    private val sleepScanCheckpoint: SleepScanCheckpointStore? = null,
    // PRD §8/§15: LOCAL-ONLY store for this device's "I'm away" episodes ([_declaredAwaySpans]). The button
    // is the one no-screen fact the OS can never re-supply — the machine stays UNLOCKED while it is on — so
    // without a row a restart erases the stretch from the layer, the hatch and the §9 record bank alike.
    // Null keeps the old in-memory-only behaviour (a store without the capability, e.g. web).
    private val declaredAwayStore: DeclaredAwayStore? = null,
    // LOCAL-ONLY store for the screen breaks the line has banked
    // ([_frozenBreaks]). Null keeps the record in memory only (a store without the capability, e.g. web).
    private val frozenBreakStore: org.example.project.scheduler.persistence.FrozenScreenBreakStore? = null,
    // PRD §15: store for the active-session intervals — this device's own rows (the beat writes them) plus
    // the peers' rows the manual Sync button pulls in. The input to the "Inactivity" bands / "Sleep"-band
    // carve / live-rest placement and the calendar's per-panel device sets. Null disables activity tracking.
    // The beat itself only writes the local store + the ~10 s device_heartbeat row (via [pauseCue]); the
    // active-session rows travel to peers ONLY inside a reconcile (any trigger: startup, an account change,
    // the debounced auto-push, a Realtime poke, the button) — never on a timer of their own. There is no live
    // cross-device activity channel, so peers learn of activity at their next reconcile.
    private val activeSessionStore: ActiveSessionStore? = null,
    // Push-token / last-phone / device-heartbeat channel (the sync engine) for the pg_cron pause-cue delivery:
    // the device writes its activity heartbeat, and a phone registers its FCM/APNs token + claims the account's
    // last phone so the Edge push can reach it. Null disables it.
    private val pauseCue: PauseCueGateway? = null,
    // PRD §15: the platform OS-scheduled local cue seam — schedule the "pause is over" alarm at the given
    // instant, or cancel the pending one when null. Default no-op (desktop/tests); the phone wires AlarmManager
    // / UNUserNotificationCenter here (see docs/PAUSE_CUE_DELIVERY.md). Driven by the cron's Edge push
    // ([onPauseCuePush]); the alarm's fire handler runs [onPauseCueFire] before speaking.
    private val scheduleLocalPauseCue: (Long?) -> Unit = {},
    // PRD §15: true on a platform that delivers the pause-end cue via [scheduleLocalPauseCue] + [onPauseCueFire]
    // (the OS-scheduled alarm, which fires even if the app was killed). When true the older in-app
    // pose-finish cue is skipped so the phone never speaks the cue twice. Default false keeps the in-app path
    // for desktop / not-yet-wired platforms.
    private val localPauseCueDelivery: Boolean = false,
    // PRD §18 Alarms: arm the OS-level alarm clock for the next ring — a **real** wall-clock instant, since the
    // OS knows nothing of the debug sim clock (see [realInstantFor]) — or cancel the armed one when null. The
    // phone wires AlarmManager here (its receiver calls [onAlarmFire]). Null — every device App() builds the
    // engine for (desktop, web, iOS until it has an OS alarm seam) — means there is NO OS alarm clock, so the
    // engine rings from its own now-line sweep instead ([hasOsAlarmClock]).
    private val scheduleDeviceAlarm: ((ArmedAlarm?) -> Unit)? = null,
    // PRD §18 Alarms: ring NOW — play the alarm sound for the armed length and vibrate if asked. Called from
    // [onAlarmFire]; injectable so tests can assert what rang.
    private val ringAlarm: (ArmedAlarm) -> Unit = {},
    // `docs/invariants/scheduler.md` § *One device plans*: the account's private broadcast channel, over which the
    // devices elect the one that plans and pass its rules around ([ScheduleCoordinator]). Null — tests, sync
    // disabled — or with no [pauseCue] identity: every re-plan runs here, as before.
    private val schedulerPeers: SchedulerPeerChannel? = null,
) {
    private val _nowMillis = MutableStateFlow(clock.nowMillis())

    /** The advancing "now" (epoch millis); the UI collects this for display. */
    val nowMillis: StateFlow<Long> = _nowMillis.asStateFlow()


    // PRD §15 server-derived pauses: the account-wide pauses (windows when NO device was active), surfaced for
    // the calendar to draw as greyed "Inactivity" bands. Display-only and derived — by the server from every
    // device's active sessions (or locally from this device's own sessions when signed out) — so it is never
    // persisted anew. Refreshed on start, on the event triggers, and on a periodic re-derive.
    private val _inactivityGaps = MutableStateFlow<List<TaskTimeRange>>(emptyList())

    /** The account-wide pauses as time ranges; the UI collects these for the calendar's "Inactivity" bands. */
    val inactivityGaps: StateFlow<List<TaskTimeRange>> = _inactivityGaps.asStateFlow()

    // PRD §15/§17: the start of this device's currently-OPEN active session (null while inactive). The UI pairs
    // it with the advancing now-line to carve the "Sleep" band right up to the present as the user keeps working
    // through a scheduled sleep window — a continuous, LOCAL-ONLY, non-syncing retraction. It only reveals a
    // structural change (a session opened/finalized), never a per-tick edge, so it never triggers a push; peers
    // learn of the same activity later, when an unrelated sync moment carries this device's active-session rows.
    private val _activeSince = MutableStateFlow<Long?>(null)

    /** Start of this device's open active session (null while inactive); the UI carves the "Sleep" band to now. */
    val activeSince: StateFlow<Long?> = _activeSince.asStateFlow()

    // PRD §15: the end of this device's LAST FINALIZED session — the locally-observed start of a pause the
    // derived gaps ([_inactivityGaps]) may not cover yet, because a derive only runs at the sync moments.
    // The UI pairs it with the now-line (or, once the user is back, the reopened session's start) to render
    // the "Inactivity" band growing live behind an advancing now-line — the mirror of [activeSince]'s live
    // sleep retraction: display-only, non-syncing, moved only by a structural session event (a finalize),
    // never per tick. Deliberately NOT cleared when a session reopens (the band would flicker out until the
    // next derive re-covers the pause); instead the first derive that completes with a session open again
    // retires it (see [refreshDerivedPausesNow]) — so a stale local presumption can never outlive the
    // server's account-wide answer, which may legitimately exclude the window (a peer was active).
    // PRD §9/§12: the stretches the DEVICES observed nobody at a screen for — both calendar layers' OS
    // lock/standby evidence intersected. Feeds SchedulerReducer.noScreenEvidence, so §9's "assume nothing
    // happened" rule stops banking an on-screen task's record over a machine the OS says was asleep. Cached
    // here because the read is a process launch; refreshed by [launchNoScreenEvidenceScan] on a coarse bucket.
    // Derived, device-level and local: never persisted, never synced, never part of any fingerprint.
    private val _noScreenEvidence = MutableStateFlow<List<TaskTimeRange>>(emptyList())

    // The two halves [_noScreenEvidence] is the union of, kept apart because they are refreshed by different
    // events: what the last OS scan READ ([launchNoScreenEvidenceScan], a process launch on a coarse bucket)
    // and what the now-line SWEPT in mode 2 ([sweepNowLineTo], an edge — a wake from device sleep). Only the
    // union is ever published, by [publishNoScreenEvidence]; nothing else writes the flow.
    private var scannedNoScreen: List<TaskTimeRange> = emptyList()

    /**
     * This device's own lock history as the last scan that SUCCEEDED read it ([readNoScreenEvidence]): the window
     * asked and the locked spans in it. Null until one succeeds, and after one that fails — a history nobody could
     * read vouches for nothing ([atScreenEvidenceNow]).
     */
    private var ownLockScan: Triple<Long, Long, List<TaskTimeRange>>? = null

    /**
     * [SchedulerReducer.atScreenEvidence]: where the line is KNOWN to have been at a screen — this device unlocked by
     * its own OS log, less what the user declared away and what was observed or swept as "no screen". Read up to the
     * line itself: a scan runs at every screen edge, so from the last one to now the device is in the state that
     * scan ended in — an absence still open at its end is open still.
     */
    private fun atScreenEvidenceNow(): List<TaskTimeRange> {
        val (since, until, locked) = ownLockScan ?: return emptyList()
        val now = clock.nowMillis()
        if (now <= since) return emptyList()
        val open = locked.map { if (it.endEpochMillis >= until) TaskTimeRange(it.startEpochMillis, maxOf(now, it.endEpochMillis)) else it }
        val unlocked = SchedulerDomain.knownUnlockedRegions(open, since, now)
        val away = SchedulerDomain.declaredAwayRegions(_declaredAwaySpans.value, _declaredAwaySince.value, now)
        return SchedulerDomain.subtractRegions(unlocked, SchedulerDomain.mergeOccupied(away + _noScreenEvidence.value))
    }
    private var sweptNoScreen: List<TaskTimeRange> = emptyList()

    // `side-dev/README.md` § *$now line$ 3 modes*: the mode the JOURNEY is being walked in, held for as long as
    // the walk lasts and null at every other instant. A wake from device sleep is swept in mode 2 — the README
    // says so in as many words — except over the stretches the account was in MODE 3 for, which
    // [sweepNowLineTo] switches this to as it passes them ([awaySpansFor]). Both are statements about where
    // the line IS, not about where it has arrived, so every position the walk commits has to be asked in the
    // one that held there. Read by [tpModeNow], which is the one reading of the mode the fills and the display
    // share; never persisted, never synced.
    private var sweepMode: Int? = null

    // `side-dev/README.md` § *$now line$ 3 modes*: the stretches THIS device was in mode 3 for — the user had
    // pressed "I'm away" and no device of the account was unlocked. Appended to by [noteTpMode] at every mode
    // edge, pruned to the same window the no-screen evidence answers over, and read by [awaySpansFor] so a
    // journey the line has to walk (a debug time leap, a wake) is walked in mode 3 where the account really was
    // in it. It is this device's own record; the account's is the server's ([publishAway]), which the
    // same reader unions in — a device that was ASLEEP for a mode-3 episode has no record of it at all, and
    // that episode is exactly the one a wake has to sweep.
    private var mode3Spans: List<TaskTimeRange> = emptyList()

    // The instant this device entered mode 3, or null while it is not in it — the open half of [mode3Spans].
    private var mode3Since: Long? = null

    // **is any device of the ACCOUNT away?** — the
    // second half of the mode-3 condition, and the half no device can answer from its own flag.
    //
    // The rule is *at least one device with "I'm away" ON and every OTHER device locked*, so the quantifier is
    // over the account, not over this install. Each device publishes its own flag and reads this back
    // ([PauseCueGateway.syncDeviceAway]) on every away edge and every sync moment; it reaches a peer with the
    // same reconcile-bounded staleness as that peer's activity already does, which is the bound
    // [SchedulerDomain.anyDeviceUnlockedAt] documents for the other half. It is a fact about the DEVICES, so
    // like the mode itself it is never persisted and never synced in the snapshot.
    private val _accountAway = MutableStateFlow(false)

    /**
     * **is any device of the account away?** — the
     * half of the mode-3 condition no device can answer from its own flag, exposed so the DISPLAY reads the
     * mode off the same two facts the plan does ([liveTpMode]'s `_userAway.value || _accountAway.value`). A
     * display reading only this device's button would draw the three dynamic periods in mode 2 while the fill
     * placed them in mode 3, which is the one thing the single reading exists to prevent.
     */
    val accountAway: StateFlow<Boolean> = _accountAway.asStateFlow()

    /**
     * The stretches the devices observed nobody at a screen for — the ONE reading of it in the app.
     *
     * `side-dev/README.md` § *3 Dynamic Restrictive Period*: the recurrence bars read their rest stretches out
     * of the timeline, so this evidence is part of the timeline they are asked about
     * ([SchedulerDomain.observedNoScreenPeriods]). It reaches the fill through
     * [SchedulerReducer.noScreenEvidence], the cue sweep and the published due through the call sites below,
     * and the calendar through this flow — one cached answer, so none of them can place a break on a different
     * timeline from the others.
     */
    val noScreenEvidence: StateFlow<List<TaskTimeRange>> = _noScreenEvidence.asStateFlow()

    private val _inactiveSince = MutableStateFlow<Long?>(null)

    /** End of this device's last finalized session — the live "Inactivity" tail's start (null = none pending). */
    val inactiveSince: StateFlow<Long?> = _inactiveSince.asStateFlow()

    // Every stored active session — this device's own AND the peers' rows the last reconcile pulled
    // in. The calendar reads these to label past panels with which devices were open (hover bubble) and to
    // draw the dashed separators where the device set changed. Display-only and local: loaded from the store
    // at startup / after each derive-refresh, and patched in-memory as the beat extends the open session.
    private val _activeSessions = MutableStateFlow<List<ActiveSessionRecord>>(emptyList())

    /** All stored active sessions (own + pulled peers); the UI derives the per-panel device sets from these. */
    val activeSessions: StateFlow<List<ActiveSessionRecord>> = _activeSessions.asStateFlow()

    // PRD §15 server-derived pauses: this device's currently-open active session (null while inactive), tracked
    // in the LOCAL store only. Mutated only under [activeSessionMutex] because the beat loop, the debug
    // forced-inactivity flip ([setDebugForcedInactive]), and [freshenOpenSession] all advance it.
    private var currentSession: ActiveSessionRecord? = null
    private val activeSessionMutex = Mutex()

    // Debug "simulate pause + leap": while true, every screen-activity sample reads INACTIVE, exactly as if
    // the user had walked away — the active-session beat finalizes the open session (so a pause derives),
    // presence stops announcing, and the pose-finish gate sees the screen off. Set around the accelerated
    // leap by the desktop debug control, and on a linked phone by the time-link frames' inactive flag.
    private var debugForcedInactive = false

    // PRD §15: whether the gateway was signed in at the last sync moment. Only the signed-out→signed-in EDGE
    // matters — it is what starts the `t_a` presence tick at login rather than at the next 30-s activity beat
    // (see the sync-moment collector in [start]). Starts false so a startup auto-login counts as the edge.
    private var lastKnownSignedIn = false

    // PRD §15: the user manually declared they are AWAY from this device via the left-menu "I'm away" button.
    // While set, the device reads screen-inactive to the PRESENCE reading ([effectiveScreenActive]) regardless
    // of the platform sensor, so its active session is finalized and its `t_a` presence tick stopped +
    // reported as a screen-off — telling the server this device is no longer being worked on. It says nothing
    // about the app's OUTPUT: the notifications and voice cues keep firing, because the screen is still
    // unlocked and the user can still act on them ([deviceUnlocked] is what gates those, and it does not read
    // this flag). Purely local runtime state: never persisted, never synced, so a restart returns the device
    // to active. Toggled by [setUserAway], cleared by an unlock ([noteScreenSignal]); the menu reads it via
    // [userAway].
    private val _userAway = MutableStateFlow(false)

    /** PRD §15: whether the user declared they are away from this device (drives the left-menu button label). */
    val userAway: StateFlow<Boolean> = _userAway.asStateFlow()

    // PRD §8: the CLOSED stretches this device was
    // declared away for, and the start of the open one ([_declaredAwaySince], null while the button is off).
    // Together they are the layer's reading of the button ([SchedulerDomain.declaredAwayRegions]): "I'm away"
    // says this device's screen is not in use, which no OS lock log will ever show, and a stretch where it is
    // true of every device of the account is exactly what mode 3 is — so it has to hatch, or the calendar
    // contradicts the mode it is drawing. Appended to at the two edges the flag has ([noteAwayEdge]) and
    // pruned to the window the no-screen evidence answers over.
    //
    // PERSISTED, unlike the flag itself ([declaredAwayStore], schema v13). The flag is a live declaration
    // and a restart rightly forgets it; the EPISODES are recorded facts and a restart must NOT, because no
    // OS log can ever re-supply them - the machine stays unlocked throughout, which is the whole point of
    // the button. Forgetting them erased a 17-minute declared-away stretch from the calendar the instant a
    // redeploy restarted the app (account 3, 2026-09-12): the layer, the hatch built out of it and the §9
    // record bank all went quiet over a stretch the `t_p` mode had just been 3 for. The server's
    // `away_spans` is no substitute - it is the ACCOUNT's record, it is best-effort (it had been 504-ing
    // all session), and nothing on the display path reads it back.
    private val _declaredAwaySpans = MutableStateFlow(loadPersistedAwaySpans())
    private val _declaredAwaySince = MutableStateFlow<Long?>(null)

    /** The closed "I'm away" stretches of this device — the calendar unions the open one in with the now-line. */
    val declaredAwaySpans: StateFlow<List<TaskTimeRange>> = _declaredAwaySpans.asStateFlow()

    /** The start of the open "I'm away" stretch, or null while the button is off. */
    val declaredAwaySince: StateFlow<Long?> = _declaredAwaySince.asStateFlow()

    // + § *Rule Structure*: the three screen breaks the line has
    // BANKED, the front they are the whole answer up to, and the break machine the line carries forward
    // ([org.example.project.scheduler.domain.BreakMachine]). Moved only by [advanceBreaks] — at the machine's own armed
    // triggers, at a mode edge, at a history rewrite — and read by every placement: the reducer's fills
    // ([SchedulerReducer.frozenScreenBreaks]), the cue sweep, the published pause-cue rules and the calendar.
    // PERSISTED locally ([frozenBreakStore]), never synced.
    private val _frozenBreaks =
        MutableStateFlow(
            runCatching { frozenBreakStore?.loadFrozenScreenBreaks() }
                // The calendar draws the past from this record and nothing else: a load that failed silently would
                // show no past breaks at all, with nothing in the timeline to say why.
                .onFailure { Diagnostics.log("screen-break history: could not load (${it.message})") }
                .getOrNull(),
        )

    /** The banked screen breaks and the break machine at their front — the calendar draws the past from them. */
    val frozenBreaks: StateFlow<org.example.project.scheduler.domain.FrozenScreenBreaks?> = _frozenBreaks.asStateFlow()

    /**
     * **what the break machine reads, compiled** — the
     * no-screen periods it pulls breaks into, over a window ahead of the line. Recompiled only when what it is built
     * from changes (a new set of panels, the §17 schedule, the kinds, the configuration, the evidence the devices
     * observed) or when the line reaches [validUntilMillis]: a trigger the compile itself arms.
     */
    private class BreakInputs(
        val panels: List<org.example.project.scheduler.model.TaskPanel>,
        // The tasks' resilience says which breaks a block the user placed refuses ([SchedulerDomain.breakRefusals]).
        val tasks: Any?,
        val sleep: Any?,
        val styles: Any?,
        val combinations: Any?,
        val screenBreaks: List<org.example.project.scheduler.model.ScreenBreak>,
        val evidence: List<TaskTimeRange>,
        val periods: List<org.example.project.scheduler.domain.RestrictivePeriod>,
        val chains: List<DynamicPeriods.Span>,
        val specs: List<DynamicPeriods.Spec>,
        val validUntilMillis: Long,
    ) {
        fun holdsFor(state: SchedulerState, evidence: List<TaskTimeRange>, nowMillis: Long): Boolean =
            panels === state.panels && tasks === state.tasks && sleep === state.sleep && styles === state.periodKindStyles &&
                combinations === state.periodCombinations && screenBreaks === state.screenBreaks && this.evidence === evidence && nowMillis < validUntilMillis
    }

    private var breakInputs: BreakInputs? = null

    // The break machine's next armed trigger ([org.example.project.scheduler.domain.BreakMachine.nextEventMillis]):
    // before it, a move of the line changes nothing and costs one comparison.
    private var nextBreakTriggerMillis: Long = Long.MIN_VALUE

    /**
     * Bumped when the break machine is re-armed from OUTSIDE the cue sweep ([rebuildBreaksFromHistory]): the sweep
     * collects it, so the step the re-arming asks for is taken at once rather than at the next instant something else
     * wakes the sweep. Inside the sweep's own step, clearing [nextBreakTriggerMillis] is enough — it steps right there.
     */
    private val breakMachineRearmed = MutableStateFlow(0L)

    // The machine's transitions the cue sweep has not announced yet, each with the mode the line was in — the
    // requirements' mode 2 announces no break ([DynamicPeriods.breaksAreNotifiedAt]).
    private val pendingBreakCues = ArrayList<Pair<org.example.project.scheduler.domain.BreakMachine.Event, Int>>()

    // The RAW platform lock signal ([screenActive], unmasked by the away flag or the debug leap) as of the last
    // sample — the only thing the away flag's automatic clearing is read from (see [noteScreenSignal]). A
    // MutableStateFlow rather than a plain field because the two samplers sit on different threads: the
    // active-session beat is on the engine scope, while [onPlatformActivityChanged] is called straight from the
    // OS notification thread (the Win32 session listener, Android's broadcast receiver). Null until the first
    // sample, so an engine that starts on a locked device has no phantom edge to answer.
    private val lastScreenSignal = MutableStateFlow<Boolean?>(null)

    /**
     * **the instants at which what the OS recorded about this
     * device's screen can have changed** — a lock or an unlock the platform announced, a wake from device sleep, an
     * "I'm away" press. A counter, so that each one is an event a reader can wait on.
     *
     * It is what the two readers of the OS lock history are armed by — the no-screen evidence
     * ([launchNoScreenEvidenceScan]) and the calendar's layers (`App.kt`) — in place of the ten-minute timer each
     * of them ran: the history only grows at these instants, and the read costs a process launch.
     */
    private val _screenEdges = MutableStateFlow(0L)
    val screenEdges: StateFlow<Long> = _screenEdges.asStateFlow()

    private fun noteScreenEdge() {
        // From the platform's own notification thread as well as the engine's: an atomic bump.
        _screenEdges.update { it + 1 }
    }

    // The break dues the server holds may be stale: the break machine stepped, or its inputs were rebuilt. Published
    // at the interpreter's next pass ([interpretTo]) — the event the beat used to stand in for.
    private var presenceDirty = false

    // The real instant the open session's end was last written by the advance tick ([boundOpenSession]).
    // (0, not MIN_VALUE: the age is a subtraction, and `realNow - MIN_VALUE` overflows into "just written".)
    private var lastSessionBoundRealMillis = 0L

    // PRD §7: a §9 calculation event that comes due while "Auto schedule" is off is deferred and coalesced
    // into a single reschedule fired when the switch is turned back on.
    private var pendingReschedule = false

    // PRD §9: the clock instant of the last RE-PLAN this engine asked for (a rule change, a `t_p` mode change, a
    // blend step, the deferred one the §7 switch releases, the manual look-away re-anchor, an adoption). Stamped
    // even when the §7 switch is OFF and the re-plan is only *deferred*. Null until the first re-plan; deliberately
    // NOT stamped by an ExtendSchedule, which materializes the tail without re-planning the head. `internal` so
    // `ScheduleStalenessRuleTest` can assert that time passing alone never re-plans.
    internal var lastRescheduleMillis: Long? = null
        private set

    // PRD §9: the end of the day span the calendar window is DISPLAYING, published by the UI
    // ([setCalendarHorizon]); null when no calendar is open. It is the calendar half of $t_{goal}$ — see
    // [scheduleHorizonEndMillis] and [SchedulerDomain.scheduleGoalEndMillis]. Local runtime
    // view state: never persisted, never synced, never part of the schedule's inputs (it only bounds HOW FAR
    // the same deterministic plan is computed, so two devices on different weeks still agree where they
    // overlap).
    private val _calendarHorizonEndMillis = MutableStateFlow<Long?>(null)

    /**
     * PRD §9: tell the engine which days the calendar is showing — the EXCLUSIVE end of the displayed day
     * span — so the §9 fill materializes the plan out to the $t_{goal}$ it implies
     * ([SchedulerDomain.scheduleGoalEndMillis]: that end, or `now + 10 min` if further). Pass null when no
     * calendar is open: the goal then falls back to the ten-minute floor, which is all the headless
     * notification/cue paths read ahead of the line. Growing it past the plan triggers one extension (see
     * [launchCalendarHorizonReschedule]); shrinking it triggers none — what is already materialized stays.
     */
    fun setCalendarHorizon(endMillis: Long?) {
        _calendarHorizonEndMillis.value = endMillis
    }

    /**
     * How far ahead of the line the plan is kept ([SchedulerDomain.horizonRefillDueMillis]): how far the last run of
     * the big scheduler reached when it stopped ([lastRunReachMillis]) — `docs/scheduler_score.md` § *How far a run
     * goes* — or, before any run ended here, the ceiling, so the first refill runs at once. A test bounds it.
     */
    private val runReach: Long
        get() = runReachMillis ?: lastRunReachMillis ?: defaultReach

    /** How far a run goes when nothing else bounds it: the ceiling where the work budget decides, else a week. */
    private val defaultReach: Long
        get() = if (planReachByWork) SchedulerDomain.PLAN_REACH_CEILING_MILLIS else SchedulerDomain.SCHEDULE_HORIZON_MILLIS

    /**
     * How far past the line the plan stored by the last run that ENDED here reached, measured where it ended — in
     * memory only: a restart runs again and finds it again. A run stops at [SchedulerDomain.PLAN_RUN_BUDGET] runs
     * ahead, so the line moving on is what brings the next extension, about an hour of it later.
     */
    @Volatile
    private var lastRunReachMillis: Long? = null

    /** What the last run from scratch that ENDED here cost in wall time, and when it ended ([armFlipReplan]'s duty bound). */
    @Volatile
    private var lastRunWorkMillis: Long = 0L

    @Volatile
    private var lastRunEndedAtMillis: Long? = null

    private fun scheduleHorizonEndMillis(now: Long): Long =
        runReachMillis?.let { now + it }
            ?: if (planReachByWork) SchedulerDomain.scheduleHorizonEndMillis(
                now,
                listOfNotNull(_calendarHorizonEndMillis.value, peerDisplayedEndMillis).maxOrNull(),
                tz,
            )
            else now + SchedulerDomain.SCHEDULE_HORIZON_MILLIS

    // `docs/invariants/scheduler.md` § *One device plans*: while this device plans for the account, the furthest
    // calendar end any candidate of the election showed — the leader's plan has to cover THEIR screens too.
    // Cleared by a plan made for this device alone.
    private var peerDisplayedEndMillis: Long? = null

    // PRD §11/§15 notification de-dupe (see the long-form rationale in git history of App.kt).
    private var lastNotifiedTaskId: TaskId? = null

    // The task whose announcement the away modes last swallowed, for the DIAGNOSTICS line alone. It cannot
    // be [lastNotifiedTaskId]: marking the cue delivered is exactly what must not happen here, for the same
    // reason a locked device does not mark it either - the task the user comes back to has to be announced
    // when they do, not lost to a level that moved on while nobody could read it.
    private var lastAwaySuppressedTaskId: TaskId? = null

    // PRD §15 (20s look-away) / wind-down bookkeeping; survives a collectLatest restart like the old remember.
    private var announcedStarts = setOf<Long>()
    private var pendingEnds = setOf<Long>()
    private var announcedWindDowns = setOf<Long>()
    // User rule 2026-10-15: the periods' notices already said, by [RuleProgram.PeriodNotice.id], to the instant due.
    private var announcedNotices = mapOf<String, Long>()
    // PRD §15 (5/15-min rest-pose notification): the placed START already announced per rest-pose title, so a
    // break fires once when the now-line reaches it and never again. The key is stable because the recurrence
    // bars pin the start (ADR 0003) — it was an anchored due precisely because an owed pose used to drag along
    // the now-line and had no stable drawn start to key on. See [launchCueSweep].
    private var sidePoseNotifiedDue = mapOf<String, Long>()
    private var manualLookAwayJob: Job? = null

    // Real-time lateness bookkeeping, one per sweep loop (see [BoundarySweep]): the fire/stale decision for
    // every crossed boundary is exact real-clock arithmetic, never a sim-distance heuristic, so the triggers
    // do not depend on how the sweeps' wake-ups align with the calendar. Fields (not locals) so a
    // collectLatest re-key never resets the previous-sweep anchor.
    // One sweep for the whole ordered cue pass (look-away, wind-down; the rest-pose is a level reach with no
    // staleness gate).
    private val cueSweep = BoundarySweep()

    // The sim clock's reconfiguration generation (speed change / leap / time-link re-anchor); any constant
    // for a non-sim clock, whose run is always continuous.
    private fun clockGeneration(): Long = (clock as? SimAppClock)?.reconfigured?.value ?: 0L

    // PRD §15: the presence publisher — this device writes its presence row every `t_a` (60 s by default, set
    // server-side) while signed in + screen-on, carrying its next break window, and on screen-off stops ticking
    // and reports that to the pause-cue Edge Function. Constructed in [start] from the [pauseCue] gateway; null
    // when sync is disabled or on a platform without an injected gateway.
    private var realtimePresence: RealtimePresence? = null

    private var started = false

    fun start() {
        if (started) return
        started = true
        Diagnostics.log("engine started (device=$activeSessionDeviceId)")
        // `side-dev/README.md`: the recurrence bars read the rest stretches out of the TIMELINE, so this
        // device's live ongoing pause reaches every placement as the period it is
        // ([SchedulerDomain.liveRestPeriod] off [SchedulerReducer.liveRestGap]) rather than as an overlay on
        // a stored anchor. There is no stored anchor: nothing seeds, serves or advances a `lastRest` any
        // more (ADR 0003).
        // The seams below are process-wide: they leave with this engine ([SchedulerReducer.releaseEngineSeams]), or a
        // reducer run after it would read a dead engine's mode, pause and horizon.
        SchedulerReducer.claimEngineSeams(this)
        // Given back the instant the scope is CANCELLED, not when it COMPLETES: a cancelled scope completes only once
        // every child has, and a fill still running on the plan dispatcher (or a child no dispatcher resumes any more)
        // held the seams for whole test classes after the test that started the engine had ended — its banked 20 s
        // break cut a later test's record out (`SyncFingerprintGateTest`, 2026-12-05). Unconfined + UNDISPATCHED, the
        // `finally` runs on the thread that cancels, before `cancel` returns.
        scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                SchedulerReducer.releaseEngineSeams(this@SchedulerEngine)
            }
        }
        // PRD §9/§12: what the DEVICES observed about whether anyone was at a screen, feeding §9's "assume
        // nothing happened" rule. Cached, because reading it is a process launch; refreshed at every screen edge
        // by [launchNoScreenEvidenceScan] below and read here synchronously by every banking reducer path.
        SchedulerReducer.noScreenEvidence = { _noScreenEvidence.value }
        SchedulerReducer.atScreenEvidence = { atScreenEvidenceNow() }
        SchedulerReducer.liveRestGap = {
            SchedulerDomain.liveRestGap(_inactiveSince.value, _activeSince.value, clock.nowMillis())
        }
        // `side-dev/README.md` § *$t_p$ 3 modes*: mode 1 while a device of the account is unlocked, mode 2
        // otherwise. Read at fill time from the same account-wide pause the calendar draws ([tpModeNow]).
        SchedulerReducer.tpMode = { planTpModeNow() }
        // every fill continues from the banked screen breaks.
        SchedulerReducer.frozenScreenBreaks = { _frozenBreaks.value }
        // PRD §9 / every refill materializes the
        // plan out to $t_{goal}$ — the end of the timeline the calendar shows, or `now + 10 min` if further.
        SchedulerReducer.scheduleHorizonEndMillis = { now -> scheduleHorizonEndMillis(now) }
        SchedulerReducer.repeatBeyondMillis = { now -> now + defaultReach }
        // `docs/invariants/scheduler.md` § *Progressive Calculation*: what the search of each stage did, so a stage
        // that could not reach the best score stops the next ones from paying for the same attempt.
        SchedulerReducer.planSearchSink = { report, _ -> lastPlanSearch = report }
        if (autoPlanResources) {
            DevicePlanResources.auto =
                DevicePlanResources.of(org.example.project.scheduler.platform.deviceCpuCores(), deviceKind == DeviceKind.Phone)
            Diagnostics.log("automatic q of this device: ${DevicePlanResources.auto}")
        }
        // …and whether the fill running right now is still the one this engine wants (see [planGeneration]).
        // Generation 0 is the in-reducer re-plans answering a press: never abandoned.
        // A NEGATIVE generation is a plan of a held state ([planHeld]): superseded by the next one of its own kind.
        SchedulerReducer.planAbandoned = { generation ->
            if (generation < 0L) generation != heldGeneration else generation != 0L && generation != planGeneration
        }
        // Nothing that can bank is launched before the line is where the clock is: a stretch the app did not run in is
        // walked first, and the walk needs the OS's answer about that stretch (a process launch, so off this thread).
        // The voice switch's mute holds from the first instant, the catch-up of a stretch the app did not run in
        // included: a phrase queued then is as much the user's to silence.
        launchVoiceSwitchMute()
        launchSoundVolume()
        val gap = notRunningGap()
        if (gap == null) startRunning()
        // UNDISPATCHED: the instantaneous scheduler's ten seconds are asked from here, at once, not after whatever this thread
        // has queued meanwhile (48 ms on the release account, 2026-12-11; R86).
        else scope.launch(start = CoroutineStart.UNDISPATCHED) {
            catchUpBehindTheDisplay(gap.first, gap.second)
            startRunning()
        }
        // After the line's ten seconds are asked: the presence beacon is nothing they wait for.
        pauseCue?.let { gateway ->
            realtimePresence = DeviceHeartbeatPublisher(scope = scope, gateway = gateway).also { it.start() }
        }
    }

    /**
     * **The walk through the stretch the app was closed, as a calculation behind the display** (2026-12-11;
     * `docs/scheduler/scheduler_requirements.md` l. 3, 86, 114, 126).
     *
     * l. 3: the chip is where it would have been had it moved while the program slept — at the clock. l. 86: the line
     * at the chip is then the instantaneous scheduler's to answer, at once. l. 114: every calculation but the rules
     * generator's run is instantaneous for the state of the line — the display goes on, then shows its result as if
     * it had been at once. l. 126: what is learnt late (here, this device's lock history over the stretch) corrects the
     * past.
     *
     * So: the instantaneous scheduler's ten seconds are laid FIRST, on the line as loaded; the window is held on that
     * ([TaskSchedulerViewModel.holdDisplay]: the now-line and the calendar go on with the clock, and what is dispatched
     * from outside waits); the walk ([catchUpAfterNotRunning]: the OS asked, then the line walked) runs OFF the main
     * thread; the line it lands on gets its ten seconds; then the held intents are reduced and the window shows it.
     *
     * Until then the walk ran on the engine's scope — the main thread — and never yielded: the window froze for all of
     * it (7.5 s on a copy of the release account closed 26 h, five stretches of it unlocked), and the first ten seconds
     * were published at its end, 8 s after the engine started, behind a 3–5 s `powershell` read of the lock history.
     */
    private suspend fun catchUpBehindTheDisplay(lastLine: Long, now: Long) {
        org.example.project.perf.InstantTrace.mark(org.example.project.perf.InstantTrace.INSTANT_STARTED)
        // On the line as loaded, and nothing else: the breaks are not rebuilt from the history up to the clock here, or the
        // walk would set out from a machine already at its end.
        instantTenSeconds(rebuildBreaks = false)
        vm.holdDisplay(TaskSchedulerViewModel.HeldDisplay(vm.state.value, _frozenBreaks.value))
        try {
            landingOwed = false
            catchingUpOffThread = true
            try {
                // Off the main thread on [planDispatcher] (the production hosts pass [Dispatchers.Default]); a host that passes
                // none (the tests' virtual time) walks on the engine's scope, as the instant fills run there.
                val walkOn = planDispatcher
                if (walkOn == null) catchUpAfterNotRunning(lastLine, now) else withContext(walkOn) { catchUpAfterNotRunning(lastLine, now) }
            } finally {
                catchingUpOffThread = false
            }
            instantTenSeconds()
        } finally {
            vm.releaseDisplay()
        }
        // The landing's run, asked here on the engine's scope rather than from inside the walk on another thread.
        if (landingOwed) {
            landingOwed = false
            requestReschedule(local = true)
        }
    }

    /** True while [catchUpBehindTheDisplay] walks on another thread: the landing's run is asked once it is back. */
    @kotlin.concurrent.Volatile
    private var catchingUpOffThread = false

    @kotlin.concurrent.Volatile
    private var landingOwed = false

    /** The instantaneous scheduler alone, now: the next ten seconds, the plan in force kept where it is still legal. */
    private suspend fun instantTenSeconds(rebuildBreaks: Boolean = true) {
        if (!vm.state.value.automaticSchedule) return
        val now = clock.nowMillis()
        runPlan(
            SchedulerIntent.RefreshSchedule(
                now, now + SchedulerDomain.FIRST_DEFINITIVE_MILLIS, 0L, emptyList(), planGeneration,
                instant = true, keepPrevious = true, bank = false,
            ),
            rebuild = { rebuildBreaks },
        )
    }

    /** Everything [start] launches once the line has caught up with the clock. */
    private fun startRunning() {
        launchNoScreenEvidenceScan()
        launchAdvanceTick()
        launchRuleChangeReschedule()
        launchHorizonReschedule()
        launchCalendarHorizonReschedule()
        launchPendingRescheduleOnSwitch()
        startCoordinator()
        launchTpModeReschedule()
        // PRD §15 / CLAUDE.md "each fires exactly once, in order": ONE now-line sweep drives the
        // task-switch, look-away, rest-pose and wind-down cues, ordered by their true boundary instants —
        // so a single leap that crosses several boundaries fires them chronologically (the
        // look-away whose boundary precedes a rest-pose due is announced first), instead of racing four
        // independent collectors.
        launchCueSweep()
        // PRD §15: on startup, scan this device's OS sleep log into the LOCAL gaps store, which seeds this
        // device's own rest poses / Inactivity bands. Local-only — nothing is pushed or pulled (the
        // cross-device sleep-gap channel is retired).
        backfillSleepGaps()
        // PRD §15: track this device's active sessions locally; the rows ride the manual Sync button (push
        // own / pull peers), feeding the "Inactivity" bands, the "Sleep"-band carve, the live-rest placement
        // and the calendar's per-panel device sets. [purgeLegacyAdoptedRows] heals old DBs that still hold
        // the retired adopted remote-activity rows.
        purgeLegacyAdoptedRows()
        launchActiveSessionTracking()
        refreshDerivedPauses()
        // The manual Sync button is the only path that can pull PEER session rows into the local store (the
        // reconcile's per-row active-session merge); after every reconcile, reload the stored sessions and
        // re-derive the Inactivity bands so the pulled activity shows at once. Fires on every reconcile
        // outcome and the refresh is local-only, so a failed/push-only reconcile just re-derives in place.
        pauseCue?.syncMoments?.let { moments ->
            scope.launch {
                moments.collect {
                    refreshDerivedPausesNow()
                    // …and re-read whether any device of the account is away. A sync moment is the one
                    // event-driven instant at which a PEER's state can have changed here, which is exactly the
                    // staleness bound the other half of the mode already carries.
                    publishAway(null)
                    // PRD §15: the presence tick must start as soon as the app is LOGGED IN, not at the next
                    // 30-s activity beat. A reconcile is what carries a sign-in, so sample the beat here on the
                    // signed-out→signed-in edge; [updatePresence] then starts the `t_a` loop (and publishes the
                    // break dues) right away. Edge-triggered, so an ordinary reconcile costs no extra work.
                    val signedIn = pauseCue?.signedIn == true
                    if (signedIn && !lastKnownSignedIn) {
                        advanceActiveSession(clock.nowMillis(), effectiveScreenActive(), suspended = false)
                    }
                    lastKnownSignedIn = signedIn
                }
            }
        }
        // PRD §15 / listener cue delivery: a phone's startup claims the account's last phone so the external
        // listener knows which phone to push. Phones only; a no-op when sync is disabled / signed out.
        claimLastPhoneOnStartup()
        resolveSleepModeOnStartup()
        // PRD §18 Alarms/Timers: keep this phone's OS alarm armed for the next ring in the synced lists.
        launchAlarmArming()
        // PRD §18 Alarms/Timers: on a device with no OS alarm clock (the desktop), ring from the now-line.
        launchAlarmSweep()
    }

    // ----- PRD §18 Alarms and timers -------------------------------------------------------------------------

    // The ring this device currently has armed with the OS, so a re-computation that lands on the same
    // (alarm, instant) doesn't re-arm on every tick. Null when nothing is armed.
    private var armedAlarm: ArmedAlarm? = null

    // [launchAlarmSweep]'s own real-age bookkeeping (a field, so the sweep's collectLatest re-key on every
    // now-tick never resets the previous-sweep anchor) and the rings it has already sounded, as
    // (alarm id, boundary instant) — keyed on BOTH because two alarms may share one instant, and one
    // de-duped on the instant alone would silence the second.
    private val alarmSweep = BoundarySweep()
    private var rungAlarms = setOf<Pair<String, Long>>()

    /**
     * PRD §14: the reminder tags this device has already announced — **keyed by the tag's panel id**, valued
     * by the instant it was due at (which is only how the set is kept bounded).
     *
     * The id and not the instant, because the id is the stable one: a reminder with no time of day is placed
     * at the current time each time the tags are regenerated, so an instant key would announce it again at
     * every regeneration. The id (`chore/{reminderId}/{offset}`) is the same tag across all of them.
     */
    private var announcedReminderTags = mapOf<String, Long>()

    /**
     * PRD §18: whether this device hands its rings to an OS alarm clock (arm the soonest, the receiver rings it)
     * rather than ringing them from the now-line sweep. A PHONE that was given one — Android's AlarmManager. Not
     * "is a phone": iOS is a phone with no arming seam yet, and gating on the kind alone left it ringing nothing.
     */
    private val hasOsAlarmClock: Boolean get() = deviceKind == DeviceKind.Phone && scheduleDeviceAlarm != null

    /**
     * PRD §18 Alarms/Timers: keep the OS-level alarm armed for the soonest ring in the synced alarm **and
     * timer** lists. Re-runs on every now-tick and whenever either list changes (an edit here, a timer
     * started, or a peer's edit arriving over sync), and only touches the OS when the target actually moves.
     *
     * The two lists are armed **together** because the OS slot is one: a second arming loop would overwrite
     * whatever the first had put there, and the device would ring for whichever of the two happened to be
     * recomputed last.
     *
     * **Phones only** — not because other devices stay silent (the desktop rings too, see [launchAlarmSweep]),
     * but because only a phone has an OS alarm clock to hand the ring to. A phone must ring with the app
     * killed and the device dozing, which nothing in this process can promise; a desktop app that is not
     * running cannot ring at all, so there is nothing to arm and the now-line IS the trigger.
     */
    private fun launchAlarmArming() = scope.launch {
        if (!hasOsAlarmClock) return@launch
        combine(
            _nowMillis,
            vm.state.map { it.alarms }.distinctUntilChanged(),
            vm.state.map { it.timers }.distinctUntilChanged(),
            // Muted or not, the OS is armed with what will be HEARD (user rule 2026-10-18): a phone's alarm rings through
            // the OS with the app not running to ask.
            vm.state.map { it.soundMuted }.distinctUntilChanged(),
        ) { now, alarms, timers, muted -> Triple(now, alarms, timers) to muted }
            .collectLatest { (ring, muted) -> armNextAlarm(ring.first, ring.second, ring.third, muted) }
    }

    // Computes the next ring after [now] — the soonest of the alarms' and the timers' — and hands it to the
    // OS (or cancels when there is none). Ties go to the alarm, arbitrarily but stably: the two lists' ids
    // are disjoint, so the choice only has to be the same on every device.
    private fun armNextAlarm(now: Long, alarms: List<AlarmEntry>, timers: List<TimerEntry>, muted: Boolean = false) {
        val nextAlarm = AlarmDomain.nextOccurrence(alarms, now, tz)?.let {
            ArmedAlarm(
                alarmId = it.entry.id,
                atMillis = it.instant,
                label = it.entry.label,
                soundSeconds = it.entry.soundSeconds,
                alert = it.entry.alert.heard(muted),
            )
        }
        val nextTimer = TimerDomain.nextOccurrence(timers, now)?.let {
            ArmedAlarm(
                alarmId = it.entry.id,
                atMillis = it.instant,
                label = it.entry.label,
                soundSeconds = it.entry.soundSeconds,
                alert = it.entry.alert.heard(muted),
                kind = RingKind.Timer,
            )
        }
        // The winner is picked on the engine's own (possibly simulated) timeline, and only then converted to
        // the real instant the OS understands — the two candidates are comparable there, and [realInstantFor]
        // is a per-call recomputation that has no business deciding which ring is sooner.
        val armed = listOfNotNull(nextAlarm, nextTimer)
            .minByOrNull { it.atMillis }
            ?.let { it.copy(atMillis = realInstantFor(it.atMillis)) }
        if (!needsRearming(armed)) return
        armedAlarm = armed
        if (armed == null) {
            Diagnostics.log("alarm: none armed (no enabled alarm)")
        } else {
            Diagnostics.log(
                "alarm ${armed.alarmId} armed for ${Diagnostics.formatInstant(armed.atMillis)} (real clock)",
            )
        }
        scheduleDeviceAlarm?.invoke(armed)
    }

    /**
     * PRD §18 Alarms/Timers on a device with **no OS alarm clock** (the desktop): ring from the now-line. Every
     * sweep fires the instants the clock crossed since the previous one, in boundary order, then self-delays
     * to the next ring — without that delay a ring would sound up to one production tick
     * ([ADVANCE_TICK_MILLIS_PROD], 30 s) late and then be swallowed as stale by its own freshness budget.
     *
     * Per CLAUDE.md the trigger is a pure function of the boundary instants the clock crossed: the ring
     * instants come from [AlarmDomain.crossingsBetween] (a fixed wall-clock instant per local day, so a leap
     * over several days still fires each one, in order), consecutive sweeps tile the timeline via
     * [BoundarySweep.scanFloorMillis] so a clock jump cannot clip a crossing out of the scan, and whether a
     * scanned crossing actually rings is decided ONLY by its REAL age ([ALARM_FRESH_MILLIS]) — an alarm the
     * machine slept through stays silent, one the running app merely observed late still rings.
     *
     * The **timers** are swept in the same pass, their crossings merged into the alarms' in boundary order
     * (ids are disjoint, so the de-dupe key cannot collide) — one sweep for both, exactly as one arming loop
     * serves both on the phone. A timer the machine slept through is swallowed by the same freshness budget,
     * and for the same reason: it is late in real time, and a countdown that ran out while the process was
     * down is not worth sounding at the wrong moment.
     *
     * No lock gate, unlike the §15 break cues ([deviceUnlocked]): an alarm exists precisely to be heard by a
     * user who is not at the screen — a locked machine is the case it is FOR, which is why the phone arms it
     * with the OS and rings it with the app killed (ADR 0010). It is the one deliberate exception to "a
     * locked device says nothing", and it is an exception about alarms, never about a break cue.
     */
    private fun launchAlarmSweep() = scope.launch {
        if (hasOsAlarmClock) return@launch
        combine(
            _nowMillis,
            vm.state.map { it.alarms }.distinctUntilChanged(),
            vm.state.map { it.timers }.distinctUntilChanged(),
        ) { _, alarms, timers -> alarms to timers }
            .collectLatest { (alarms, timers) ->
                while (true) {
                    val simNow = clock.nowMillis()
                    val speed = (clock as? SimAppClock)?.speed ?: 1.0
                    alarmSweep.beginSweep(simNow, speed, clockGeneration())
                    val scanFloor = alarmSweep.scanFloorMillis(LOOK_AWAY_SWEEP_CAP_MILLIS)
                    rungAlarms = rungAlarms.filterTo(mutableSetOf()) { it.second >= scanFloor }

                    // A timer still running whose end is BEHIND what any sweep scans: it reached zero while the app
                    // was not running at all, so no crossing will ever name it. It is a missed ring like the ones
                    // swallowed below. Not one that goes negative: that one is meant to run on past zero.
                    for (stale in timers) {
                        val endedAt = stale.endsAtMillis ?: continue
                        if (endedAt > scanFloor || !stale.schedulable || stale.goesNegative) continue
                        Diagnostics.log(
                            "timer ${stale.id} reached zero at ${Diagnostics.formatInstant(endedAt)} with the app not running: recorded, not sounded",
                        )
                        recordMissedRing(
                            ArmedAlarm(stale.id, endedAt, stale.label, stale.soundSeconds, alert = stale.alert, kind = RingKind.Timer),
                        )
                    }

                    for (crossing in ringCrossingsBetween(alarms, timers, scanFloor, simNow)) {
                        val key = crossing.alarmId to crossing.atMillis
                        if (key in rungAlarms) continue
                        rungAlarms = rungAlarms + key
                        val lateness = alarmSweep.realLatenessMillis(crossing.atMillis)
                        if (lateness > ALARM_FRESH_MILLIS) {
                            Diagnostics.log(
                                "alarm ${crossing.alarmId} at ${Diagnostics.formatInstant(crossing.atMillis)} " +
                                    "swallowed: crossed ~$lateness ms (real) ago — process was suspended or " +
                                    "engine just started (budget $ALARM_FRESH_MILLIS ms, speed ${speed}x)",
                            )
                            recordMissedRing(crossing)
                            continue
                        }
                        // Same entry point the phone's OS receiver uses, so both rings behave identically
                        // (ring what was decided, disarm a one-off / reset a timer, log it).
                        onAlarmFire(crossing)
                    }

                    // Sleep to the next ring so it sounds AT its instant. Re-read both lists: a one-off just
                    // rung has disarmed itself, and a timer just rung has reset itself, in the dispatch above.
                    val state = vm.state.value
                    val next = listOfNotNull(
                        AlarmDomain.nextOccurrence(state.alarms, simNow, tz)?.instant,
                        TimerDomain.nextOccurrence(state.timers, simNow)?.instant,
                    ).minOrNull() ?: break
                    if (speed <= 0.0) break
                    delay(((next - simNow).toDouble() / speed).toLong().coerceAtLeast(1L))
                }
            }
    }

    /**
     * A ring the device was away for (anomaly 2026-10-12: *"the timer says it stopped at 16:06, but in the unfocused
     * notif window, it doesn't appear. It must appear for the time 16:06, even if the device was asleep"*). Too late
     * to SOUND — that rule stands — but it happened, and the swallow left no trace of it: no line in the
     * notifications' record, and a timer left running at zero for ever, its row never put back.
     *
     * So the ring is RECORDED at the instant it was due ([ArmedAlarm.atMillis], not the clock's: the record says
     * when it happened), saying it was not sounded — nothing is posted, nothing is spoken, nothing rings — and a
     * timer is put back exactly as a ring puts it ([SchedulerIntent.TimerRang]: idle, keeping the instant it reached
     * zero; counting on below it for one that goes negative). An alarm's row is left as it is.
     */
    private fun recordMissedRing(missed: ArmedAlarm) {
        val title = missed.kind.label
        vm.dispatchNow(
            SchedulerIntent.RecordNotification(
                title,
                missed.label.ifBlank { title } + MISSED_RING_NOTE,
                missed.atMillis,
                null,
                SpokenMessages.SILENT,
            ),
        )
        if (missed.timer) vm.dispatchNow(SchedulerIntent.TimerRang(missed.alarmId, clock.nowMillis()))
    }

    /**
     * PRD §18: every ring — alarm or timer — the clock crossed in `(fromMillis, toMillis]`, as the
     * [ArmedAlarm]s to sound, in boundary order. One merged stream so the two kinds fire in the order they
     * are actually due rather than one whole list at a time.
     */
    private fun ringCrossingsBetween(
        alarms: List<AlarmEntry>,
        timers: List<TimerEntry>,
        fromMillis: Long,
        toMillis: Long,
    ): List<ArmedAlarm> {
        val fromAlarms = AlarmDomain.crossingsBetween(alarms, fromMillis, toMillis, tz).map {
            ArmedAlarm(
                alarmId = it.entry.id,
                atMillis = it.instant,
                label = it.entry.label,
                soundSeconds = it.entry.soundSeconds,
                alert = it.entry.alert,
            )
        }
        val fromTimers = TimerDomain.crossingsBetween(timers, fromMillis, toMillis).map {
            ArmedAlarm(
                alarmId = it.entry.id,
                atMillis = it.instant,
                label = it.entry.label,
                soundSeconds = it.entry.soundSeconds,
                alert = it.entry.alert,
                kind = RingKind.Timer,
            )
        }
        return (fromAlarms + fromTimers).sortedWith(compareBy({ it.atMillis }, { it.alarmId }))
    }

    /**
     * Whether [next] differs from what is already armed enough to re-arm the OS. The instant is compared with a
     * tolerance because under the debug sim clock [realInstantFor] recomputes a slightly different real instant
     * on every display tick (20×/s) — without the tolerance the OS alarm would be rewritten continuously. On the
     * production clock the value is exactly stable, so this is a no-op there.
     */
    private fun needsRearming(next: ArmedAlarm?): Boolean {
        val current = armedAlarm
        if (next == null || current == null) return next != current
        if (next.copy(atMillis = 0) != current.copy(atMillis = 0)) return true
        val drift = next.atMillis - current.atMillis
        return drift > ALARM_REARM_TOLERANCE_MILLIS || drift < -ALARM_REARM_TOLERANCE_MILLIS
    }

    /**
     * PRD §18 Alarms/Timers: the OS alarm fired — ring exactly what was [armed] (its sound for its configured
     * length, vibrating if asked), post the notification, put the row that rang back where it belongs, and arm
     * the next ring. Called from the platform receiver, which may have woken the process from scratch.
     *
     * The ring itself is unconditional: the arming decision was already made from the lists, so a list that
     * has since changed (typically a peer that rang the same one-off a moment earlier and synced its disarm)
     * must not silence this phone — PRD §18 rings every phone of the account.
     *
     * What "putting the row back" means is the one thing the two kinds do differently, and it follows from
     * what each of them is: a **one-off alarm** disarms itself (it has an on/off switch, and it has now
     * happened), while a **timer** resets to its full duration (it has no switch — a countdown that has run
     * out is simply back at the start, ready to be started again).
     *
     * **Which channels sound is the row's own answer** ([ArmedAlarm.alert], PRD §11): the audio seam is
     * touched only for a row that rings or buzzes, and the notification and the voice are gated inside the one
     * funnel. The row is still put back either way — a silent alarm has *happened*, so a one-off still disarms
     * itself and a timer still resets, exactly as if it had been heard.
     */
    fun onAlarmFire(armed: ArmedAlarm) {
        val kind = if (armed.timer) "timer" else "alarm"
        Diagnostics.log(
            "$kind ${armed.alarmId} RINGING (${armed.soundSeconds}s sound, alert=${armed.alert.describe()})",
        )
        // Nothing to hand the audio seam when the row neither rings nor buzzes: its alert is the notification
        // and the voice below, which is a perfectly ordinary way to set an alarm on a machine in an office.
        // What this device lets be heard of it (user rule 2026-10-18: muted, no ring sound and no voice).
        val alert = armed.alert.heard(vm.state.value.soundMuted)
        if (alert.rings) ringAlarm(armed.copy(alert = alert))
        val title = armed.kind.label
        notifyUser(title, armed.label.ifBlank { title }, alert = alert, spoken = SpokenMessages.ring(armed.kind, armed.label))
        if (armed.timer) {
            // A timer is a one-off by nature: it has run out, so it goes back to its full duration — keeping the
            // instant it reached zero — unless it goes negative, in which case it counts on below zero
            // (TimerDomain.rang). The engine's clock, not the ring's instant: the phone's is converted to real
            // time for the OS. Unknown id = deleted meanwhile; nothing to do.
            vm.dispatchNow(SchedulerIntent.TimerRang(armed.alarmId, clock.nowMillis()))
        } else {
            // A one-off alarm has now rung: disarm it so it doesn't come round again tomorrow (the row stays
            // in the window, ready to be re-armed). Unknown id = deleted meanwhile; nothing to disarm.
            val entry = vm.state.value.alarms.firstOrNull { it.id == armed.alarmId }
            if (entry != null && !entry.repeats) {
                vm.dispatchNow(SchedulerIntent.SetAlarmEnabled(entry.id, false))
            }
        }
        // Re-arm from the state as it is AFTER that dispatch, so a one-off (or a just-reset timer) doesn't
        // re-arm itself. Only a phone arms anything: [launchAlarmSweep] (which is what called us on every
        // other device) finds the next ring itself, and running the arming path there would log an OS arming
        // that never happened.
        armedAlarm = null
        if (hasOsAlarmClock) {
            val state = vm.state.value
            armNextAlarm(clock.nowMillis(), state.alarms, state.timers)
        }
    }

    /**
     * Converts an instant on the engine's (possibly simulated) clock into the **real** wall-clock instant the
     * OS scheduler understands: under acceleration a sim instant `d` is reached in `(d − simNow)/speed` real
     * millis. Identity on the production clock. A paused sim clock (speed 0) never reaches it, so the alarm is
     * pushed out of reach rather than firing immediately.
     */
    private fun realInstantFor(simInstant: Long): Long {
        val sim = clock as? SimAppClock ?: return simInstant
        if (sim.speed <= 0.0) return Long.MAX_VALUE
        val remaining = ((simInstant - sim.nowMillis()).toDouble() / sim.speed).toLong()
        return SystemAppClock.nowMillis() + remaining
    }

    // Sleep/Work toggle: if the user pressed "Sleep" and the scheduled wake instant has already passed by the
    // time the app (re)starts, reset the button to "Sleep" (working) and tell the server. While the wake
    // instant is still in the future the sleeping state persists across the restart, so the user needn't
    // re-press "Sleep" after briefly reopening the app during the night (see the CLAUDE.md sleep-button note).
    private fun resolveSleepModeOnStartup() {
        val until = vm.state.value.sleepingUntilMillis ?: return
        if (clock.nowMillis() >= until) vm.setSleepMode(null)
    }

    // True when the now-line advances faster than real time — the desktop time-sim, OR a phone whose clock is
    // driven above 1× by the desktop time-link (where DebugFlags.TIME_SIMULATION is off). It drives the fine
    // tick cadences so the now-line/schedule keep up smoothly instead of jumping once per production tick. The
    // desktop debug flag forces it true even at 1× so the sim panel's manual leaps still refresh promptly. Read
    // per loop-iteration because the user changes the speed (e.g. clicks x300) at runtime.
    private fun timeAccelerated(): Boolean =
        DebugFlags.TIME_SIMULATION || ((clock as? SimAppClock)?.speed ?: 1.0) > 1.0

    // Delay [millis], but wake early when the clock is reconfigured (a speed change or leap — e.g. the desktop
    // pushing x300 to the phone over the time-link). A poll loop that chose the coarse production cadence at 1×
    // would otherwise finish a full ~30 s sleep before noticing acceleration turned on and switching to the
    // fine display cadence — the reported "the phone's now-line lags the desktop's by ~30 s" anomaly. Reading
    // the generation before the wait then waiting for it to differ never misses a bump raced in between
    // (a StateFlow replays its current value to a fresh collector). No-op fallback on a non-sim clock.
    private suspend fun tickDelay(millis: Long) {
        val sim = clock as? SimAppClock ?: return delay(millis)
        val gen = sim.reconfigured.value
        withTimeoutOrNull(millis) { sim.reconfigured.first { it != gen } }
    }

    /**
     * **sleep until the clock reads [atMillis]** — the wait of a
     * routine that knows its next armed instant, as opposed to [tickDelay]'s "look again in a while". Exact in the
     * clock's own time base (an accelerated clock reaches the instant sooner), and woken early when the clock is
     * reconfigured (a speed change, a leap), since the instant then falls somewhere else in real time; the caller
     * re-reads the clock and arms again.
     */
    private suspend fun sleepUntil(atMillis: Long) {
        val remaining = (atMillis - clock.nowMillis()).coerceAtLeast(1L)
        val sim = clock as? SimAppClock ?: return delay(remaining)
        val gen = sim.reconfigured.value
        val speed = sim.speed
        if (speed <= 0.0) {
            // A stopped clock reaches nothing: only its being set going again can.
            sim.reconfigured.first { it != gen }
            return
        }
        withTimeoutOrNull((remaining.toDouble() / speed).toLong().coerceAtLeast(1L)) { sim.reconfigured.first { it != gen } }
    }

    // PRD §9: the single "time has advanced to `now`" step — see the original `advanceTo` in App.kt. Moves the
    // display now-line AND advances the schedule (the leap/device-sleep path wants both at once).
    internal fun advanceTo(now: Long) {
        _nowMillis.value = now
        dispatchScheduleAdvance(now)
    }

    // PRD §9: bank elapsed auto records / re-derive panels up to `now`. Split out from [advanceTo] so the fluid
    // display tick can move the now-line every frame while dispatching this heavier step only every
    // [SCHEDULE_ADVANCE_STEP_MILLIS]. The reducer no-ops (returns the same state) until a panel actually elapses,
    // so an over-eager call is cheap; the step guard just keeps the reducer from churning under acceleration.
    private fun dispatchScheduleAdvance(now: Long) {
        val current = vm.state.value
        // Time passing only ADVANCES the plan (banking the records of panels that elapsed) — it never
        // re-plans. The scheduler itself runs on a rule change ([launchRuleChangeReschedule]), a `t_p` mode
        // change, or a decision boundary inside a task-tree transition; the rolling horizon only extends the
        // plan's tail ([SchedulerIntent.ExtendSchedule]).
        //
        // This used to fire a full RefreshSchedule on every tick where a rest pose was overdue or a live
        // pause moved the screen-break grid, i.e. continuously while the user was away — churning the whole
        // work plan out of a purely time-driven event. The calendar does not need it: `App.kt` projects the
        // screen-break markers for DISPLAY itself, from the same live-pause overlay, so what is drawn keeps
        // moving with the pause; and the cue sweep keys on the poses' fixed due instants, not on panels.
        // The breaks first: a record is banked minus every break the line has banked over its span, so the break an
        // elapsing panel ran across has to be in the record before the panel is.
        interpretTo(now, bank = true)
        // PRD §17: the Sleep toggle auto-wakes when its scheduled wake instant lapses mid-session — finalize
        // the sleep session as a past "Sleep" panel (reduceSetSleepMode) and stop suppressing the pause cue.
        current.sleepingUntilMillis?.let { until -> if (now >= until) vm.setSleepMode(null) }
        // PRD §15: a look-away the app CONDUCTED is written into the past where it happened, by
        // [SchedulerIntent.RecordConductedBreak] at the moment it finishes ([restartLookAway]) — the bars
        // then read it out of the timeline as the rest stretch it is. The tick has nothing to serve.
    }

    // ---- § *frozen past*: the Sleep period the line crossed away from a screen ------------------------------------
    //
    // `docs/scheduler/scheduler_requirements.md`: the "sleep" period is placed at the same times every day and is always
    // accompanied by "no screen"; the schedule behind the line never changes. So a Sleep period the line crosses in
    // mode 2 or 3 — covered by "no screen" — stays behind it as the period it was, and the part crossed in mode 1,
    // where its "no screen" retracts at the line, does not. The LINE decides, in the mode it is walked in: live, on a
    // wake's fast move, on the catch-up of a stretch the app did not run in. (Until 2026-10-05 a separate step wrote
    // it from the active sessions, for what "this session" had seen — and a computer shut down every night, whose
    // session starts after the night, never recorded one.)

    // Where the line was at the last move, and the start of the stretch it has walked away from a screen since the
    // last freeze (null: at a screen).
    private var sleepWalkAtMillis: Long? = null
    private var awayFromMillis: Long? = null

    // § *Rule Structure*: the armed trigger — the end of the Sleep period the away stretch is in or will next reach.
    // A mode edge back to 1 is the other one.
    private var sleepFreezeAtMillis = Long.MAX_VALUE

    /** A journey starts at [fromMillis]: the stretch it walks is measured from there, not from its first step. */
    private fun sleepWalkStartsAt(fromMillis: Long) {
        val at = sleepWalkAtMillis
        if (at == null) resumeAwayStretch(fromMillis)
        if (at == null || at > fromMillis) sleepWalkAtMillis = fromMillis
    }

    /**
     * The first move of this process, from [lineMillis]: a line that was already away from a screen when the last
     * process ended (a computer locked, then shut down or restarted) goes on with THAT stretch — the break machine the
     * line carries is persisted with where it began ([BreakMachine.State.stretchStart]). Without it the part of a
     * Sleep period crossed before the process ended was never frozen.
     */
    private fun resumeAwayStretch(lineMillis: Long) {
        val machine = _frozenBreaks.value?.machine ?: return
        val since = machine.stretchStart ?: return
        if (machine.baseMode == DynamicPeriods.MODE_AT_SCREEN || since >= lineMillis) return
        awayFromMillis = since
        sleepFreezeAtMillis = nextSleepEndAfter(since)
    }

    /**
     * The line moved to [now] in [mode] ([interpretTo]). Before the armed trigger, in an unchanged mode class, this is
     * two comparisons. At the end of a Sleep period, or where the line comes back to a screen, the part of the
     * scheduled Sleep the away stretch covered is frozen ([SchedulerIntent.MaterializePastSleep], which drops what is
     * already recorded and sub-minute slivers).
     */
    private fun freezeSleepBehindLine(now: Long, mode: Int) {
        val prev = sleepWalkAtMillis
        if (prev == null) resumeAwayStretch(now)
        sleepWalkAtMillis = now
        if (prev == null || now <= prev) return
        val away = mode != DynamicPeriods.MODE_AT_SCREEN
        var from = awayFromMillis
        if (away && from == null) {
            from = prev
            awayFromMillis = prev
            sleepFreezeAtMillis = nextSleepEndAfter(prev)
        }
        if (from == null || (away && now < sleepFreezeAtMillis)) return
        // The stretch just walked at a screen is no part of it.
        val until = if (away) now else prev
        val sleep = vm.state.value.sleep
        if (sleep != null && until > from) {
            val crossed =
                SchedulerDomain.intersectRegions(
                    SchedulerDomain.sleepRegions(sleep, from, until, tz), listOf(TaskTimeRange(from, until)),
                )
            if (crossed.isNotEmpty()) vm.dispatchNow(SchedulerIntent.MaterializePastSleep(crossed))
        }
        awayFromMillis = if (away) until else null
        sleepFreezeAtMillis = if (away) nextSleepEndAfter(until) else Long.MAX_VALUE
    }

    // a mode-1 line is never in "no screen", so what it walks
    // of a period the user stated that is or carries one is taken from that period ([AtScreenWalk], which holds the
    // one armed trigger). The panels the trigger was armed for, so it is armed again only when they change.
    private val atScreenWalk =
        org.example.project.scheduler.domain.AtScreenWalk { at -> SchedulerDomain.nextStatedNoScreenEndAfter(vm.state.value, at) }
    private var crossingArmedFor: List<org.example.project.scheduler.model.TaskPanel>? = null
    private val _atScreenSince = MutableStateFlow<Long?>(null)

    /** [org.example.project.scheduler.domain.AtScreenWalk.since], for the calendar: the stretch it takes LIVE. */
    val atScreenSince: StateFlow<Long?> = _atScreenSince.asStateFlow()

    /**
     * The line moved to [now] in [mode] ([interpretTo]): before the walk's armed trigger this is a few comparisons;
     * at it, and at the edge out of mode 1, the stretch walked at a screen is banked
     * ([SchedulerIntent.RecordAtScreenCrossing]).
     */
    private fun bankAtScreenCrossing(now: Long, mode: Int) {
        val panels = vm.state.value.panels
        val changed = panels !== crossingArmedFor
        crossingArmedFor = panels
        atScreenWalk.moveTo(now, mode == DynamicPeriods.MODE_AT_SCREEN, changed)?.let {
            vm.dispatchNow(SchedulerIntent.RecordAtScreenCrossing(it.startEpochMillis, it.endEpochMillis))
        }
        _atScreenSince.value = atScreenWalk.since
    }

    private fun nextSleepEndAfter(atMillis: Long): Long {
        val sleep = vm.state.value.sleep ?: return atMillis + PAST_SLEEP_CHECK_REACH_MILLIS
        return SchedulerDomain.sleepRegions(sleep, atMillis, atMillis + PAST_SLEEP_CHECK_REACH_MILLIS, tz)
            .firstOrNull { it.endEpochMillis > atMillis }?.endEpochMillis ?: (atMillis + PAST_SLEEP_CHECK_REACH_MILLIS)
    }

    /**
     * Debug "simulate pause + leap": force this device to read as screen-inactive (`true`) or return to the
     * real platform sensor (`false`). Flipping it advances the active session immediately — finalizing the
     * open session on `true` (locally, like a real walk-away) and reopening one on `false` — so the debug
     * instant leap never depends on the beat cadence to see the pause boundaries. The finalized bounds feed
     * this device's own Inactivity bands via the debug control's explicit [refreshDerivedPauses] after the
     * leap. Called by the desktop debug control, and per time-link frame on a linked phone (a same-value call
     * is a no-op, so the 250 ms frames don't churn).
     */
    fun setDebugForcedInactive(inactive: Boolean) {
        if (debugForcedInactive == inactive) return
        debugForcedInactive = inactive
        scope.launch {
            advanceActiveSession(clock.nowMillis(), effectiveScreenActive(), suspended = false)
        }
    }

    /**
     * PRD §15: the left-menu "I'm away" button. Declares this device idle (`true`) or back in use (`false`),
     * overriding the platform screen sensor. Flipping it advances the active session immediately — finalizing the
     * open session on `true` (locally, like a real walk-away) so its heartbeat is closed, and reopening one on
     * `false` so the heartbeat resumes — rather than waiting for the next beat. A
     * same-value call is a no-op. This device's own Inactivity band then derives the resulting pause on the next
     * refresh, exactly like an observed walk-away.
     *
     * **It declares an empty SCREEN, not a silent app.** The one thing it says is "count this device as
     * locked when asking whether anybody is at a screen" — the no-screen periods the calendar draws, the
     * evidence the §9 record bank reads, the `t_p` mode, the account-wide idleness the pause cue is judged
     * on. It deliberately does NOT silence this device: the notifications and the voice cues go on firing,
     * because the machine is still unlocked and the user is still able to see and act on them. That is the
     * case the button exists for — a user who has to leave the screen unlocked for a program to keep running,
     * and who still wants the "task to do now" notification when the plan moves on. A real LOCK is the
     * opposite: it silences this device outright ([deviceUnlocked]), and the break-over message then comes
     * from the server's push instead ([onPauseCueFire], `docs/PAUSE_CUE_DELIVERY.md`).
     */
    fun setUserAway(away: Boolean) {
        if (_userAway.value == away) return
        _userAway.value = away
        noteAwayEdge(away)
        scope.launch {
            advanceActiveSession(clock.nowMillis(), effectiveScreenActive(), suspended = false)
            publishAway(away)
        }
    }

    /**
     * **publish this device's away flag and adopt the
     * ACCOUNT's answer** ([_accountAway]).
     *
     * Mode 3 is *at least one device away and every other one locked*, so the flag has to leave this device:
     * a peer that is merely locked must reach the same mode as the one the button was pressed on, or the two
     * place the dynamic periods differently. [away] `null` reads without writing, which is what a sync moment
     * does. Best-effort — an unreachable server leaves this device answering the mode from its own flag alone,
     * exactly as it did before this existed.
     */
    private suspend fun publishAway(away: Boolean?) {
        val gateway = pauseCue ?: return
        val any = runCatching { gateway.syncDeviceAway(away) }.getOrNull() ?: return
        if (_accountAway.value != any) {
            _accountAway.value = any
            Diagnostics.log("account-wide \"I'm away\" is now $any")
        }
    }

    /**
     * PRD §11: the left-menu **Notifications** switch and the `Ctrl+Shift+Alt+N` chord — the same lever from
     * two places, exactly as "I'm away" is.
     *
     * Switching off does both halves of "cancel every notification": [notifyUser] stops handing anything to
     * the OS, and [clearNotifications] withdraws what it has already shown (Android's shade / iOS's
     * Notification Centre keep a notification until it is dismissed; a desktop tray balloon cannot be recalled,
     * and that actual is a documented no-op). The History window's Notifications column is untouched either
     * way, and so are the voice cues — they have their own switch.
     *
     * The SWITCH announces nothing either way (user rule 2026-10-03): the user is looking at it, and its position
     * and title already say it worked — the same reason a lateral-menu click gets no receipt
     * ([announceShortcutReceived]).
     *
     * The CHORD switching back **on** ([fromChord]) posts one notification saying so. It is struck with another
     * window in front, and its ordinary receipt is raised *before* this runs — so on the un-mute press that
     * receipt is still muted and swallowed, which would leave the one press whose whole subject is notifications
     * as the only chord the user cannot see landing. This is that press's receipt, posted from the far side of the
     * flip where the app may speak again. A same-value call is a no-op, so nothing is announced and nothing is
     * cleared.
     */
    fun setNotificationsEnabled(
        enabled: Boolean,
        fromChord: Boolean = false,
        /** Where the switch was pressed, when that is not the focused window (the left-side menu). */
        madeIn: org.example.project.scheduler.state.HistoryWindow? = null,
    ) {
        if (vm.state.value.notificationsEnabled == enabled) return
        val intent = SchedulerIntent.SetNotificationsEnabled(enabled)
        vm.dispatchNow(if (madeIn != null) SchedulerIntent.MadeIn(madeIn, "", intent) else intent)
        if (!enabled) runCatching { clearNotifications() }
        else if (fromChord) notifyUser(NOTIFICATIONS_ON_TITLE, NOTIFICATIONS_ON_MESSAGE, spoken = SpokenMessages.NOTIFICATIONS_ON)
    }

    /**
     * PRD §15: sample the RAW platform lock signal and clear "I'm away" **while locked, and at an unlock**.
     *
     * - **A lock ends it.** "I'm away" is this device's
     *   *"not on a computer"* (or phone) period, which *"can't be with 'no computer unlocked'"* — so the fake
     *   period ends where the real one starts, and a line with every device really locked is in mode 2, not 3.
     * - **An unlock ends it** too (a safety net now: the lock before it already did). Unlocking this device is the
     *   user coming back to it — the one unambiguous "I'm back" the app can read without being told. An unlock with
     *   no lock before it is not a return (nothing said the user left).
     *
     * **This needs no polling.** The edge IS the platform's own event — Windows `WM_WTSSESSION_CHANGE`
     * (`WTS_SESSION_LOCK`/`_UNLOCK`), Android's `ACTION_SCREEN_OFF`/`ACTION_USER_PRESENT` — which already
     * reaches the engine through [onPlatformActivityChanged], the same poke that re-samples presence at a
     * lock/unlock. The active-session beat calls this too, but only as a re-read of a signal it is sampling
     * anyway (`ARCHITECTURE.md` §8): it is a safety net for a missed notification, not the mechanism. A host
     * with no such signal (a non-Windows JVM, a failed native install, iOS) never flips it and the flag simply
     * stays as the user set it — which is the same degradation `isScreenActive` already has there.
     *
     * The read-modify-write is atomic on both flows because the OS notification thread and the beat can call
     * this concurrently; the clear is idempotent, so the worst a race can do is answer one edge twice.
     */
    private fun noteScreenSignal() {
        val signal = screenActive()
        val previous = lastScreenSignal.getAndUpdate { signal }
        // A real edge (not the first reading): the OS lock history has a new entry to be read.
        if (previous != null && previous != signal) noteScreenEdge()
        // A lock is a LEVEL (the fake period cannot stand beside the real one at all); an unlock is an EDGE.
        val clears = !signal || previous == false
        if (clears && _userAway.compareAndSet(expect = true, update = false)) {
            noteAwayEdge(false)
            Diagnostics.log("\"I'm away\" cleared: this device was ${if (signal) "unlocked" else "locked"}")
            // The flag is the account's business, not this device's ([publishAway]): a peer still holding the
            // account in mode 3 has to learn this device came back.
            scope.launch { publishAway(false) }
        }
    }

    // PRD §15: "is anybody WORKING AT this device" — the presence reading. The real platform sensor,
    // overridden to inactive while the debug leap forces it ([setDebugForcedInactive]) or the user declared
    // they are away ([setUserAway]). It answers the active session, the `t_a` presence heartbeat, the
    // no-screen evidence the calendar's layers and the §9 record bank read, and through them the `t_p` mode.
    private fun effectiveScreenActive(): Boolean = !debugForcedInactive && !_userAway.value && screenActive()

    // PRD §15: "may this device SAY anything" — the output reading, and the one thing "I'm away" deliberately
    // does NOT mask. A LOCKED device says nothing: its user cannot see a notification or be spoken to, which
    // is why the break-over cue for a locked device is the server's push and not the app's own sweep
    // (`docs/PAUSE_CUE_DELIVERY.md`). "I'm away" says something else entirely — *nobody is at this screen*,
    // which is a statement about the no-screen periods and about nothing else. The user who presses it is
    // routinely still at the machine with it unlocked (a program is running, they are reading off a second
    // screen), so silencing the app there would take away the very notifications — "task to do now" above all
    // — that they pressed it while still able to act on. The debug leap DOES mask, because it simulates a
    // machine that went to sleep, which is a lock.
    private fun deviceUnlocked(): Boolean = !debugForcedInactive && screenActive()

    /**
     * PRD §11/§15: **post a notification and say it aloud** — the one funnel, and now the only place either
     * half happens.
     *
     * Every notification the app posts has a voice. A notification exists to reach a user who is *not* looking
     * at OmniApp — that is the whole of what it is for — and a silent one only reaches somebody already
     * watching the corner of the screen it appears in. So the spoken half is no longer an extra bolted onto
     * two of the cues: it comes from the same call, with the same text, at the same instant, which is what
     * makes it impossible for the app to say one thing and show another.
     *
     * [cue] is the exception that proves the rule: the two notifications §15 fixes the wording of (the
     * look-away's start and its resume) name their **pre-rendered** phrase, so those keep the bundled shared
     * voice they have always had instead of being re-synthesized from the notification's own sentence.
     * Everything else — "task to do now: <task>", an alarm's label, a chord's receipt — is spoken from its own
     * text ([VoiceUtterance.forNotification]), because no enum can carry a task title.
     *
     * Both outputs read the same two switches, in the same order, and nothing else reads them:
     *
     *  * the account's **Notifications** switch silences BOTH. It is "cancel every notification", and a mute
     *    that went on talking would not be one — the half that survived it would be the loud half.
     *  * [SchedulerState.notificationVoiceEnabled] silences the voice alone, which is what that switch is for.
     *
     * [alert] is the **row's own** answer to the same two questions (PRD §11/§14/§18: an alarm, a timer or a
     * reminder each carry an [AlertSettings]), and it **narrows** those switches rather than competing with
     * them: a channel fires only when the account allows it AND the row asked for it. Everything the app
     * authors itself — the task switch, the break cues, the wind-down, a chord's receipt — has no row behind
     * it and so passes [AlertSettings.RING], which asks for both halves and changes nothing.
     *
     * The **record** is written before either call, muted or not: the History window's Notifications column
     * answers "what did the app decide to say", which is why it was never proof of delivery.
     *
     * The LOCK gate is deliberately NOT here — it is asked per cue, before this funnel ([deviceUnlocked]),
     * because an alarm rings a locked machine on purpose (ADR 0010) and a funnel with an exception is not a
     * funnel.
     */
    private fun notifyUser(
        title: String,
        message: String,
        cue: VoiceCue? = null,
        alert: AlertSettings = AlertSettings.RING,
        /**
         * What it SAYS, when that is not the written text read out ([SpokenMessages]); [SpokenMessages.SILENT]
         * says nothing. A [cue] still wins: its recording is the phrase.
         */
        spoken: String? = null,
        /**
         * Where a click on it takes the user (PRD §11, user rule 2026-10-03): always the app, and the calendar for what
         * is read there — the task to do now and the screen breaks.
         */
        target: NotificationTarget = NotificationTarget.App,
    ) {
        val now = clock.nowMillis()
        val st = vm.state.value
        // PRD §11: the account's Notifications switch, read HERE and nowhere else — this is the one funnel
        // every notification the app posts goes through (a break's start and end, "task to do now", the
        // wind-down, an alarm, a chord's own receipt), so gating it is what makes "cancel every notification"
        // mean every one of them rather than the handful somebody remembered to guard.
        val muted = !st.notificationsEnabled
        val utterance = VoiceUtterance.forNotification(title, message, cue, spoken)
        // The row's own two channels, under the account's. A row that asked for neither is not a bug: it is
        // an alarm set to ring and say nothing, or a reminder set to be a tag on the calendar and no more.
        val posted = !muted && alert.notification
        // …and nothing is spoken on a device whose sound is off (user rule 2026-10-18).
        val speaks = utterance != null && !muted && st.notificationVoiceEnabled && alert.voice && !st.soundMuted
        Diagnostics.log(
            "notification [$title] ${message.replace('\n', ' ')} " +
                "(sim now=${Diagnostics.formatInstant(now)})" +
                (if (muted) " [suppressed: notifications off]" else "") +
                (if (!muted && !alert.notification) " [suppressed: this row posts no notification]" else "") +
                (if (speaks) " [spoken: ${utterance?.text}]" else " [not spoken]"),
        )
        // Append to the History Manager's local-only Notifications column (capped, non-syncing). Written
        // whether or not the OS is told: the switch silences the interruption, never the record, so the
        // column still answers "what did the app decide to say while I had it muted".
        vm.dispatchNow(SchedulerIntent.RecordNotification(title, message, now, cue, spoken))
        if (posted) postNotification(title, message, target)
        if (speaks && utterance != null) speak(utterance)
    }

    // A voice with no notification behind it. The ONE case is the pause-over cue an OS alarm fires on a phone
    // whose user has walked away from every screen (PRD §15, ADR 0006): there is nobody to read anything, the
    // server already decided what to say, and the app is not even running. Every other phrase the app speaks
    // comes from [notifyUser], because every other phrase is a notification.
    private fun speakCue(cue: VoiceCue) {
        // A device whose sound is off says nothing (user rule 2026-10-18).
        if (vm.state.value.soundMuted) {
            Diagnostics.log("voice cue ${cue.name} not spoken: sound muted on this device")
            return
        }
        Diagnostics.log("voice cue ${cue.name} (sim now=${Diagnostics.formatInstant(clock.nowMillis())})")
        speak(VoiceUtterance.of(cue))
    }

    /**
     * PRD §15: announce the END of a look-away break — "resume your work".
     *
     * Posted and spoken by the one funnel, naming [VoiceCue.ResumeWork] so the phrase comes off the bundled
     * shared recording instead of being synthesized from the notification's text: this is one of the two cues
     * §15 fixes word for word. It used to be voice-ONLY ([speakCue] writes the Diagnostics timeline, not the
     * log), which is why the History column once showed every break starting and none of them finishing.
     */
    internal fun announceResumeWork() {
        notifyUser(RESUME_WORK_TITLE, RESUME_WORK_MESSAGE, VoiceCue.ResumeWork, target = NotificationTarget.Calendar)
    }

    /**
     * PRD §12: a gap in time `[sleepStart, sleepEnd]` — the process was suspended (real device sleep) or a
     * debug leap jumped the clock over it.
     *
     * [awaySpans] are the stretches of it the ACCOUNT was in mode 3 for, which the caller asks the server for
     * before waking the line ([awaySpansFor]) — `side-dev/README.md` § *Progressive Calculation*: *"When the
     * app wakes up, it asks the server for any changes. If there was a period of $now line$ mode 3, then the
     * fast forward move ... will get in mode 3 at those periods, instead of always mode 2."* The ask is the
     * caller's and not this function's on purpose: it is the one part of a wake that can go to the network,
     * and the tick loop it is made from is already a coroutine, so the journey itself stays the single
     * synchronous walk it has always been. Empty ⇒ the whole journey is mode 2, exactly as before.
     */
    fun reportTimeGap(
        sleepStart: Long,
        sleepEnd: Long,
        awaySpans: List<TaskTimeRange> = emptyList(),
        atScreenSpans: List<TaskTimeRange> = emptyList(),
    ) {
        // [atScreenSpans]: the stretches of a journey the device is KNOWN to have been unlocked for — only an app that
        // was not running has any ([catchUpAfterNotRunning]); a process suspended with its device has none. They are
        // walked in mode 1 and are no "no screen", and a journey that starts in one did not start with a device going
        // to sleep.
        val coveredSpans =
            if (atScreenSpans.isEmpty()) listOf(TaskTimeRange(sleepStart, sleepEnd))
            else SchedulerDomain.subtractRegions(listOf(TaskTimeRange(sleepStart, sleepEnd)), atScreenSpans)
        // A device unlocked is a device active, the app running or not: the account's pauses ([refreshDerivedPausesNow]),
        // which every device walks its past from, learn it as a session of this device's.
        if (atScreenSpans.isNotEmpty()) {
            scope.launch {
                activeSessionMutex.withLock {
                    val realNow = SystemAppClock.nowMillis()
                    atScreenSpans.filter { it.endEpochMillis > it.startEpochMillis }.forEach {
                        persistSessionLocked(ActiveSessionRecord(activeSessionDeviceId, it.startEpochMillis, it.endEpochMillis, realNow, sessionKind))
                    }
                }
            }
        }
        // The run in flight, if any, waits for the landing, and the step it was in is dropped (R81, [holdRunThroughSleep]).
        holdRunThroughSleep()
        // How far the rules reached before the sleep is reported: the report drops the plan's runs inside it, and a flip
        // of the journey lays the rules' answer for its path out to here ([layHeldModePlan]).
        journeyPlanFrontMillis =
            vm.state.value.panels.asSequence().filter { SchedulerDomain.isPlanRun(it) }.maxOfOrNull { it.endEpochMillis }
        if (atScreenSpans.none { it.startEpochMillis <= sleepStart && sleepStart < it.endEpochMillis }) {
            vm.dispatchNow(SchedulerIntent.ReportDeviceSleep(sleepStart, sleepEnd))
        }
        // `side-dev/README.md` § *Progressive Calculation*, direct consequence: *"If the device bearing the
        // running process is put to sleep, then when the program wakes up, the now line does a fast move
        // forward (in epsilon time) in mode 2 to the current date."*
        //
        // Mode 2 is *"the now line must be covered by the period 'no on-screen task'"*, and the line was in it
        // at every instant of the journey — so the whole swept stretch is covered by one, which is noted BEFORE
        // the walk so the walk itself sees it. That is not evidence about a device and does not wait on any: it
        // is what the mode MEANS, which is why the bars stop counting from the last recorded break the moment
        // the app wakes instead of ten minutes later when the OS lock scan lands (the drift the funnel exists
        // to remove).
        coveredSpans.forEach { noteSweptNoScreen(it.startEpochMillis, it.endEpochMillis) }
        // scripts/collect-diagnostics.bat: a wake is the event that explains most post-wake anomalies (a break
        // owed at the line, a hole in the records), and nothing logged it at all before. Once per wake.
        Diagnostics.log(
            "device sleep ${(sleepEnd - sleepStart) / 60_000}min " +
                "(${Diagnostics.formatInstant(sleepStart)} → ${Diagnostics.formatInstant(sleepEnd)}): " +
                "now-line swept in mode 2, the stretch covered as no on-screen task" +
                (if (awaySpans.isEmpty()) "" else " (${awaySpans.size} stretch(es) of it in mode 3: a declared break)") +
                (if (atScreenSpans.isEmpty()) "" else " (${atScreenSpans.size} stretch(es) of it in mode 1: the device unlocked)"),
        )
        try {
            sweepNowLineTo(sleepStart, sleepEnd, DynamicPeriods.MODE_AWAY, awaySpans, atScreenSpans)
        } finally {
            journeyPlanFrontMillis = null
            // (a walk that never landed lets a held run go on all the same)
            sleptRun = null
            wakeGate?.complete(Unit)
            wakeGate = null
        }
    }

    /** Where the plan reached when the journey in flight began ([reportTimeGap]); null outside one. */
    private var journeyPlanFrontMillis: Long? = null

    /**
     * `side-dev/README.md` § *$now line$*: **move the line to [toMillis], CONTINUOUSLY** — the one way it ever
     * moves, and the reason nothing in this engine teleports it.
     *
     * *"Every t such that t <= now line are the previous values of the now line variable. This means that the
     * now line moves continuously forward in time."* So a caller asking for a distant position is asking for a
     * JOURNEY, not a landing, and the line is walked there one [SchedulerDomain.sweepStepMillis] at a time,
     * freezing what it passes as it passes it. An ordinary tick is far inside the first step and costs exactly
     * one commit, so this is the same single dispatch it always was where no ground is being covered.
     *
     * [mode] is the mode to hold for the journey ([sweepMode]) — mode 2 for a wake from device sleep — or
     * `null` to read the live one at each position, which is what a debug time leap wants (the devices' state
     * is real there; only the clock moved). [awaySpans] carves mode 3 out of it: the stretches the account
     * really was on a declared break for ([awaySpansFor]), which the README's own wording asks for — the fast
     * move is in mode 2 *except* where the app can be told otherwise. A step never straddles one of their
     * edges, or a placement would be committed in the wrong mode for half of itself.
     *
     * The journey does **not** plan, and that is the requirements' own answer for it: *"If the current date is
     * beyond the definitive schedule, then it is similar to a case where no CPU were available during this
     * period and the current set of rules output, parameterized by now line and now line mode, is used to define
     * the schedule as the now line does its fast move, while no better set of rules output was found."* So the line
     * walks the rules it already holds: for a journey in the other mode class, their answer for that path (the instant
     * schedule's policy, laid, never searched — [SchedulerIntent.SwitchTpMode]); past the front, the repeating part of the rules
     * unrolled ([SchedulerIntent.ExtendSchedule.unrollOnly]) — and where no rule reaches, nothing is placed. Each step
     * is an ordinary advance of the interpreter; the re-plan that follows belongs to the landing, through
     * [requestReschedule] like every other one.
     */
    private fun sweepNowLineTo(
        fromMillis: Long,
        toMillis: Long,
        mode: Int? = null,
        awaySpans: List<TaskTimeRange> = emptyList(),
        atScreenSpans: List<TaskTimeRange> = emptyList(),
    ) {
        if (toMillis <= fromMillis) return
        // The mode HERE, not the mode the journey set out in: a stretch the account spent on a declared break is mode 3
        // (the poses in it were taken rather than dragged), one the device is known to have been unlocked for is mode 1.
        fun modeAt(cursor: Long, held: Int): Int =
            when {
                awaySpans.any { it.startEpochMillis <= cursor && cursor < it.endEpochMillis } -> DynamicPeriods.MODE_ON_BREAK
                atScreenSpans.any { it.startEpochMillis <= cursor && cursor < it.endEpochMillis } -> DynamicPeriods.MODE_AT_SCREEN
                else -> held
            }
        val previous = sweepMode
        var steps = 0
        var widened = false
        // How far the rules the journey walks reach. A journey in a fixed mode (a wake) walks the rules for THAT mode:
        // the plan held for its class is laid at its first instant — the rules are parameterized by the mode — and past
        // the front the rules' repetition is unrolled. Nothing is searched: *"similar to a case where no CPU were
        // available"*.
        var plannedUntil = Long.MAX_VALUE
        try {
            var cursor = fromMillis
            sleepWalkStartsAt(fromMillis)
            if (mode != null) {
                val planMode = planTpModeNow(cursor)
                sweepMode = modeAt(cursor, mode)
                // A stretch of the journey in mode 3 goes on under the plan in force ([SchedulerDomain.planModeAfter]).
                val target = SchedulerDomain.planModeAfter(planMode, sweepMode ?: mode)
                layHeldModePlan(cursor, planMode, target)
                heldPlanMode = target
                plannedUntil = unrollJourney(cursor, toMillis)
            }
            while (cursor < toMillis) {
                val stepMode = mode?.let { modeAt(cursor, it) }
                // Crossing into the other mode class is a mode flip: the rules held for the new class are laid there.
                val was = sweepMode
                sweepMode = stepMode
                // The break machine walks a stretch in the mode it holds and takes a new one where it is told to, at
                // the line: so it is told HERE, where the stretch starts — not by the step that ends it, which had it
                // walk every stretch of a journey in the mode of the one before (a locked stretch then an unlocked one,
                // walked the other way round; the first stride of every wake, at a screen).
                if (stepMode != null && _frozenBreaks.value?.machine?.let { it.baseMode != stepMode && it.atMillis <= cursor } == true) {
                    advanceBreaks(cursor, stepMode)
                }
                if (was != null && stepMode != null) {
                    val target = SchedulerDomain.planModeAfter(heldPlanMode, stepMode)
                    if (SchedulerDomain.tpModeFlipChangesPlan(heldPlanMode, target)) {
                        layHeldModePlan(cursor, heldPlanMode, target)
                        plannedUntil = unrollJourney(cursor, toMillis)
                    }
                    heldPlanMode = target
                }
                // The rules at the line, so a journey crossing a task-tree keyframe steps by the minimum in
                // force there rather than the one it set out with (ADR 0008).
                val step = SchedulerDomain.sweepStepMillis(vm.state.value, cursor) ?: (toMillis - cursor)
                val budget = (MAX_SWEEP_STEPS - steps).coerceAtLeast(1)
                val even = (toMillis - cursor + budget - 1) / budget
                if (even > step) widened = true
                // A step never crosses a mode edge: the next one starts there instead, so every position is
                // committed in the mode that actually held at it.
                val edge =
                    (awaySpans + atScreenSpans).asSequence()
                        .flatMap { sequenceOf(it.startEpochMillis, it.endEpochMillis) }
                        .filter { it > cursor }
                        .minOrNull() ?: toMillis
                if (mode != null && cursor >= plannedUntil) plannedUntil = unrollJourney(cursor, toMillis)
                // A step never passes the plan's front either: the line walks over the plan, and the plan can only be
                // extended from where the line is.
                val next = minOf(toMillis, edge, cursor + maxOf(step, even, 1L), plannedUntil)
                cursor = next
                advanceTo(cursor)
                steps++
            }
        } finally {
            sweepMode = previous
        }
        // The landing: the line is back in the live mode, whose plan applies from the arrival on. A run the program slept
        // in resumes there; otherwise the landing re-plans.
        if (mode != null && !resumeAfterSleep(toMillis)) {
            // Off the main thread ([catchUpBehindTheDisplay]): the run is asked once the walk is back on the engine's scope.
            if (catchingUpOffThread) landingOwed = true else requestReschedule(local = true)
        }
        if (widened) {
            Diagnostics.log(
                "now-line swept ${(toMillis - fromMillis) / 60_000}min in $steps step(s) " +
                    "(stride widened past the minimum execution time to stay inside $MAX_SWEEP_STEPS)",
            )
        }
    }

    /**
     * The journey's rules for its own mode class: when the plan in force was made for the other class, the rules' answer
     * for this path — the instant schedule's policy from the line ([SchedulerIntent.SwitchTpMode]) — is LAID, never
     * searched for.
     */
    private fun layHeldModePlan(lineMillis: Long, planMode: Int, journeyMode: Int) {
        if (!SchedulerDomain.tpModeFlipChangesPlan(planMode, journeyMode)) return
        vm.dispatchNow(SchedulerIntent.SwitchTpMode(lineMillis, journeyPlanFrontMillis?.takeIf { it > lineMillis }))
    }

    /**
     * Past the front of the rules the journey walks: their repeating part unrolled out to a day ahead of the line or
     * the arrival plus a first stage, whichever is nearer ([SchedulerIntent.ExtendSchedule.unrollOnly] — nothing is
     * searched, and nothing is laid where the rules do not repeat). Returns how far the walk may go before asking
     * again.
     */
    private fun unrollJourney(lineMillis: Long, journeyEndMillis: Long): Long {
        val cap = minOf(journeyEndMillis + SchedulerDomain.PROGRESSIVE_FIRST_STAGE_MILLIS, lineMillis + JOURNEY_PLAN_STEP_MILLIS)
        val state = vm.state.value
        val front = SchedulerDomain.firstFreeMoment(state.panels, lineMillis)
        if (front > lineMillis) return front
        if (state.scheduleCycle == null) return Long.MAX_VALUE
        vm.dispatchNow(SchedulerIntent.ExtendSchedule(lineMillis, cap, unrollOnly = true))
        return minOf(cap, SchedulerReducer.scheduleHorizonEndMillis(lineMillis)).coerceAtLeast(lineMillis + 1)
    }

    /**
     * `side-dev/README.md` § *$now line$ 3 modes*, **mode 2's own rule made a fact about the timeline**: the
     * line was covered by "no on-screen task" at every instant of `[fromMillis, toMillis]`, so that stretch is
     * covered by one.
     *
     * It joins the OS scan's answer in [_noScreenEvidence] — the funnel every placement already reads
     * ([SchedulerDomain.observedNoScreenPeriods]) — rather than becoming a panel: it is derived, local and
     * recomputed, exactly like the scan beside it, and CLAUDE.md's rule is that a period is never
     * manufactured from an observation. Pruned to the same [NO_SCREEN_EVIDENCE_LOOKBACK_MILLIS] window the
     * scan answers over, so the list cannot grow without bound across a long-running session.
     */
    private fun noteSweptNoScreen(fromMillis: Long, toMillis: Long) {
        if (toMillis <= fromMillis) return
        sweptNoScreen = sweptNoScreen + TaskTimeRange(fromMillis, toMillis)
        publishNoScreenEvidence()
    }

    /** The union of the two halves, pruned to the window the scan answers over — the only writer of the flow. */
    private fun publishNoScreenEvidence() {
        val floor = clock.nowMillis() - NO_SCREEN_EVIDENCE_LOOKBACK_MILLIS
        sweptNoScreen = sweptNoScreen.filter { it.endEpochMillis > floor }
        val merged =
            SchedulerDomain.mergeOccupied(
                scannedNoScreen + sweptNoScreen.map { TaskTimeRange(maxOf(it.startEpochMillis, floor), it.endEpochMillis) },
            )
        if (merged != _noScreenEvidence.value) {
            _noScreenEvidence.value = merged
            // § *Rule Structure*: a pause learned of behind the line rewrites history — a trigger of its own. The machine
            // raises its bars where it stands; it is not moved (a journey is about to walk the line from there). The
            // inputs are built again over the new evidence, and the history absorbed under their restrictive periods.
            val now = clock.nowMillis()
            breakInputsAt(now, machineMode(now))
        }
    }

    // PRD §9: the advance tick + PRD §12 device-sleep detection (real-time gap → inject a hole).
    //
    // Two cadences, so an accelerated now-line GLIDES instead of jumping once per tick (the x300 "jumps"
    // anomaly, worst on the phone where the production 30 s tick made each jump ~2.5 h of sim time):
    //  • the engine clock state ([_nowMillis]) advances on the engine cadence;
    //  • the heavier schedule advance (banking auto records / re-deriving panels) fires only once the clock has
    //    moved [SCHEDULE_ADVANCE_STEP_MILLIS] of sim time — no point banking records at sub-second sim res.
    // At real time (1×) both collapse to the single production cadence, so production behaviour is unchanged.
    private fun launchAdvanceTick() = scope.launch {
        var lastRealTick = SystemAppClock.nowMillis()
        var lastClockTick = clock.nowMillis()
        // Seed one step behind so the first non-sleep iteration dispatches immediately (as the old tick did).
        var lastScheduleAdvance = lastClockTick - SCHEDULE_ADVANCE_STEP_MILLIS
        while (true) {
            val realNow = SystemAppClock.nowMillis()
            val now = clock.nowMillis()
            if (realNow - lastRealTick > DEVICE_SLEEP_THRESHOLD_MILLIS) {
                // The line is SWEPT from the coarse tick boundary to the wake, in mode 2 ([reportTimeGap]);
                // separately, the OS sleep/wake log is queried off-thread for the EXACT pause interval(s) to
                // record and sync (PRD §15) — so a ping that was due mid-pause but never sent (the machine was
                // down) becomes an exact gap other devices can pull. The journey's own cover is the tick
                // boundaries, which strictly CONTAIN the suspension, so it can only over-claim the ~30 s before
                // the machine went down — the same span `ReportDeviceSleep` already treats as the hole.
                // The ask before the journey: the account may have spent part of the gap on a DECLARED break
                // (mode 3), and the app's own screen was off for it, so the server is the only witness. Time-
                // bounded and best-effort inside [awaySpansFor] — a wake never waits on the network.
                // The session the device slept through ends where it was last bounded (before the sleep) and a
                // new one opens at the wake — what the beat's own real-time gap test used to do (the phone's
                // lease loop still does it for itself).
                if (deviceKind != DeviceKind.Phone) {
                    noteScreenSignal()
                    advanceActiveSession(now, effectiveScreenActive(), suspended = true)
                }
                // …and what the OS recorded over the sleep is there to be read now.
                noteScreenEdge()
                reportTimeGap(lastClockTick, now, awaySpansFor(lastClockTick, now))
                recordExactSleepGaps(lastClockTick, now)
                lastScheduleAdvance = now
            } else {
                if (deviceKind != DeviceKind.Phone) boundOpenSession(now, realNow)
                // Schedule: bank records / re-derive panels only on the coarser sim-time step — and reach `now`
                // by SWEEPING, so a clock that has covered ground (a debug leap) is walked rather than jumped.
                // At 1x that is one commit, exactly as it was: a tick is far inside one minimum execution time.
                // It runs BEFORE the glide below, so the display line is never wound back to a swept position.
                if (now - lastScheduleAdvance >= SCHEDULE_ADVANCE_STEP_MILLIS) {
                    sweepNowLineTo(lastScheduleAdvance, now)
                    lastScheduleAdvance = now
                }
                // Display: always glide the now-line to the current clock instant.
                _nowMillis.value = now
            }
            lastRealTick = realNow
            lastClockTick = now
            tickDelay(if (timeAccelerated()) ADVANCE_DISPLAY_MILLIS_ACCEL else ADVANCE_TICK_MILLIS_PROD)
        }
    }

    // ---- PRD §15 LOCAL active-session tracking + local derived-pause refresh (never synced) ----

    private val activeSessionDeviceId: String get() = pauseCue?.deviceId ?: LOCAL_DEVICE_ID

    // PRD §15: track this device's activity in the LOCAL store. Each beat samples `screenActive()` and either
    // opens, extends, or finalizes the current session, persisting it locally. Opens and extends NEVER talk to
    // the server (they ride the next moment); a FINALIZE — the beat's device check finding the device went
    // inactive — is authoritative and not reconstructible by a peer, so it fires sync moment #5 right then
    // ([advanceActiveSession] → [requestSyncMoment]) rather than only riding the next of the other four moments
    // (ARCHITECTURE.md §8). `suspended` is judged from REAL elapsed time between beats — NOT the (possibly
    // accelerated) clock — so a real process suspension ends the session at its pre-sleep end and the post-wake
    // session opens after the gap, exactly like the §12 device-sleep detection; a fast sim tick just extends the
    // session across the leaped clock time.
    //
    // **ONLY THE PHONE STILL BEATS** (2026-10-02). Everywhere
    // else the loop is gone, because every one of its jobs has an event or a carrier of its own:
    //  • opening and finalizing a session — the platform's lock/unlock notification ([onPlatformActivityChanged]),
    //    the "I'm away" press, the debug flip, the sign-in edge, and the one sample below for the launch itself;
    //  • a session the device SLEPT through — the advance tick's own wake detection;
    //  • the stored end of the open session, which bounds what an unclean stop loses and is what a sync pushes
    //    to the peers — written by the advance tick it already shares a cadence with ([boundOpenSession]),
    //    without re-publishing the row list (so nothing downstream is re-derived for it);
    //  • the break dues the server holds — published when the break machine steps ([presenceDirty]), not
    //    recomputed every thirty seconds in case it had.
    // The phone keeps its loop because its activity IS a lease: "in the foreground" has no reliable closing
    // event (the process may simply be killed), so the claim has to expire on its own.
    private fun launchActiveSessionTracking() = scope.launch {
        noteScreenSignal()
        advanceActiveSession(clock.nowMillis(), effectiveScreenActive(), suspended = false)
        if (deviceKind != DeviceKind.Phone) return@launch
        var lastRealBeat = SystemAppClock.nowMillis()
        while (true) {
            tickDelay(if (timeAccelerated()) ACTIVE_SESSION_BEAT_MILLIS_SIM else phoneSessionLeaseMillis())
            val realNow = SystemAppClock.nowMillis()
            val suspended = realNow - lastRealBeat > DEVICE_SLEEP_THRESHOLD_MILLIS
            // Re-read the raw lock signal first: an unlock clears "I'm away" (see [noteScreenSignal]), and the
            // sample below must already be answering the flag that unlock left behind.
            noteScreenSignal()
            advanceActiveSession(clock.nowMillis(), effectiveScreenActive(), suspended)
            // PRD §8/§15: extend the OPEN "I'm away" episode to this beat, on the beat that is already
            // running rather than a timer of its own - so an unclean shutdown mid-away is bounded by the
            // last beat exactly as a live active session is, instead of losing the whole stretch. Costs one
            // row write per beat while the button is on and nothing at all the rest of the time.
            _declaredAwaySince.value?.let { persistAwaySpan(it, clock.nowMillis()) }
            lastRealBeat = realNow
            // Beat faster while accelerated (re-checked each pass — the speed changes at runtime) so the session
            // timeline tracks the racing `now` finely; keys off the clock's actual speed so the phone beats fast
            // too under the desktop time-link, where DebugFlags.TIME_SIMULATION is off. The phone renews its
            // one-minute foreground lease once per lease length ("adds [now, now+1 min] every minute") — the
            // wait is at the top of the loop, the launch's own sample having been taken above.
        }
    }

    /**
     * The advance tick's share of the active session, on every device but the phone: **the open session's stored
     * end follows the line**, so an unclean stop loses at most one tick of it and a sync pushes a current row.
     *
     * It also re-reads the two signals the session is opened and closed by. They reach the engine as events
     * ([onPlatformActivityChanged], [setUserAway]); this is the safety net for a notification the platform
     * dropped, and costs two reads. Only a DISAGREEMENT goes through [advanceActiveSession] — the ordinary case
     * writes one row and publishes nothing, where the beat re-published the whole row list every thirty seconds
     * and recomputed the break dues with it.
     */
    private suspend fun boundOpenSession(now: Long, realNow: Long) {
        val active = effectiveScreenActive()
        val open = activeSessionMutex.withLock { currentSession }
        if (active != (open != null)) {
            noteScreenSignal()
            advanceActiveSession(now, active, suspended = false)
            return
        }
        if (open == null) return
        val floor = if (timeAccelerated()) SESSION_BOUND_REAL_MILLIS_ACCEL else 0L
        if (realNow - lastSessionBoundRealMillis < floor) return
        lastSessionBoundRealMillis = realNow
        activeSessionMutex.withLock {
            val cur = currentSession ?: return@withLock
            val claimEnd = sessionClaimEnd(now)
            if (claimEnd <= cur.endMillis) return@withLock
            val updated = cur.copy(endMillis = claimEnd, updatedAtMillis = realNow)
            currentSession = updated
            // Straight to the store: the row list in memory is re-published at an open, a finalize and a derive.
            activeSessionStore?.saveActiveSessions(listOf(updated))
        }
        // PRD §8/§15: the OPEN "I'm away" episode is bounded the same way, for the same reason.
        _declaredAwaySince.value?.let { persistAwaySpan(it, now) }
    }

    // The instant a session claims activity up to when extended at `now`: the phone claims a one-minute
    // LEASE (`now + 1 min` — foreground is its only activity signal, renewed each beat, expiring on its own
    // if the app is backgrounded/killed); other devices claim only what the beat observed (`now`).
    private fun sessionClaimEnd(now: Long): Long =
        if (deviceKind == DeviceKind.Phone) now + phoneSessionLeaseMillis() else now

    // Patch [activeSessions] in-memory with an updated row (keyed by device+start), keeping it sorted like
    // the store's load. Cheaper than re-reading the whole table on every beat.
    private fun publishSessionRow(row: ActiveSessionRecord) {
        _activeSessions.value =
            (_activeSessions.value.filterNot { it.deviceId == row.deviceId && it.startMillis == row.startMillis } + row)
                .sortedBy { it.startMillis }
    }

    // PRD §15: advance the current active session to `now`, LOCAL store only. A suspension or an inactive
    // screen finalizes it; an active screen opens a new session (if none / after a finalize) or extends the
    // open one. Serialized under [activeSessionMutex] because the beat and the debug forced-inactivity flip
    // both call it. The store write is local-only in every branch — activity is never synced.
    private suspend fun advanceActiveSession(
        now: Long,
        active: Boolean,
        suspended: Boolean,
    ) {
        activeSessionMutex.withLock {
            val open = currentSession
            if ((suspended || !active) && open != null) {
                finalizeSessionLocked(open)
                currentSession = null
                // The walk-away instant: the UI's live "Inactivity" tail grows from here (see [inactiveSince]).
                _inactiveSince.value = open.endMillis
            }
            if (active) {
                val cur = currentSession
                val realNow = SystemAppClock.nowMillis()
                val claimEnd = sessionClaimEnd(now)
                val updated =
                    if (cur == null) {
                        ActiveSessionRecord(activeSessionDeviceId, now, claimEnd, realNow, sessionKind)
                    } else {
                        cur.copy(endMillis = maxOf(cur.endMillis, claimEnd), updatedAtMillis = realNow)
                    }
                currentSession = updated
                persistSessionLocked(updated)
            }
            _activeSince.value = currentSession?.startMillis
        }
        updatePresence()
    }

    // PRD §15: publish what the server needs, on TWO cadences (migrations 20260726000000 + 20260728000000).
    //
    //  * Presence — `{ account, device, time of upsert }` plus the account's re-armed claim row, every `t_a`
    //    from the moment this device is signed in and unlocked, cleared otherwise. Driven from every
    //    active-session beat so a walk-away is reflected within a beat; [DeviceHeartbeatPublisher] then
    //    re-upserts the row on its own ~10 s cadence.
    //  * The two screen breaks' due instants — written only when they CHANGE. They used to ride the beat, which
    //    left the server up to one active-session beat (30 s in production) behind a schedule edit; if every
    //    device went dark inside that window the cue was judged on the pre-edit break, and the clean screen-off
    //    path hit that by construction (it calls e1 without a final beat). Publishing on change closes it.
    //
    // The breaks are published ONLY while active, and deliberately never cleared: the last pair published while
    // active is exactly the state the user walked away in, which is what the server's overdue gate is judged on.
    private fun updatePresence() {
        val gateway = pauseCue ?: return
        val presence = realtimePresence ?: return
        val active = effectiveScreenActive() && gateway.signedIn
        // `docs/invariants/scheduler.md` § *One device plans*: a device somebody has just started using may have
        // missed the rules broadcast while it was locked — it asks the last leader for them, on this edge only.
        if (active && !wasPresentForPeers) coordinator?.onPresent()
        wasPresentForPeers = active
        presence.setPresence(if (active) PresenceState(gateway.deviceId) else null)
        if (!active) return

        // Ask the RECURRENCE BARS where the poses fall, over the same environment the fill and the cue sweep
        // are handed — never the stored `state.panels`, whose forward projection is a frozen snapshot (the
        // short fast-break now-line break vanished from it the moment its window elapsed and was replaced by a
        // far-future sleep-anchored occurrence, so the cue aimed hours out; see RestPosePresenceWindowTest).
        //
        // **ONE query, two readings.** the scheduler
        // returns a SET OF RULES, and both things the server is told are that set — the windows themselves,
        // which the mode-3 evaluation compares the line against, and the two dues, which are the first of each
        // kind and which the walk-away gate asks about the past with. Deriving them separately is how the two
        // would start naming different breaks.
        val now = clock.nowMillis()
        val st = vm.state.value
        val env = breakEnvNow(st, now)
        val windows = SchedulerDomain.poseWindowsBetween(
            screenBreaks = st.screenBreaks,
            nowMillis = now,
            basePeriods = env.periods,
            mode = machineMode(now),
            frozen = env.frozen,
        )
        // On the REAL wall clock, like every other instant the server is given: a device on an accelerated
        // debug clock must not report sim-ahead windows against server-stamped `now()`.
        val rules = windows.map { BreakWindow(it.key, realInstantFor(it.startMillis), realInstantFor(it.endMillis)) }
        fun dueOf(key: String): Long? =
            windows.asSequence()
                .filter { it.key == key && it.startMillis >= now }
                .minOfOrNull { it.startMillis }
                ?.let { publishableDueMillis(it, now) }
                // The line is INSIDE one right now, or OWES one (a pose it drags, published from its due): it fell due
                // at or before this instant, which the server's `due <= beat_at` gate reads off the constant.
                ?: windows.firstOrNull { it.key == key && it.startMillis <= now }
                    ?.let { ALREADY_DUE_MILLIS }
        presence.setNextBreak(
            NextBreakState(
                fiveMinDueMillis = dueOf(SchedulerDomain.FIVE_MIN_BREAK_KEY),
                fifteenMinDueMillis = dueOf(SchedulerDomain.FIFTEEN_MIN_BREAK_KEY),
                rules = rules,
            ),
        )
    }

    /**
     * The pose's due instant as the server should read it: a value that is STABLE while the pose is unchanged
     * (otherwise the event-driven write above would fire at every sample) and that lives on the same REAL
     * timeline as the server-stamped `beat_at` it will be compared against.
     *
     *  * Already due → [ALREADY_DUE_MILLIS]. The server only ever asks `due <= beat_at`, so any past value is
     *    equivalent; a constant one is the only choice that does not re-trigger a write as the now-line moves
     *    (the drawn start, `maxOf(due, now)`, rides the now-line and cannot be published event-driven at all).
     *  * Still upcoming → the REAL instant the clock reaches it at, so a device running an accelerated debug/sim
     *    clock does not report a sim-ahead instant the server would read against real wall-clock beats.
     */
    private fun publishableDueMillis(dueMillis: Long, now: Long): Long =
        if (dueMillis <= now) ALREADY_DUE_MILLIS else realInstantFor(dueMillis)

    // Visible for tests: drive one heartbeat sample exactly as [launchActiveSessionTracking]'s beat does
    // (open/extend/finalize + sync moment #5 on a finalize), without standing up the full [start] loop set.
    internal suspend fun heartbeatSampleForTest(active: Boolean, suspended: Boolean) =
        advanceActiveSession(clock.nowMillis(), active, suspended)

    // Finalize a session: persist its final bounds locally. Caller holds [activeSessionMutex].
    private fun finalizeSessionLocked(session: ActiveSessionRecord) {
        persistSessionLocked(session)
    }

    private fun persistSessionLocked(session: ActiveSessionRecord) {
        activeSessionStore?.saveActiveSessions(listOf(session))
        publishSessionRow(session)
    }

    // The device-kind label written on every session row this device records ('desktop'/'phone'/'other') —
    // what the calendar's "which devices were open" bubble shows for it on every device after a sync.
    private val sessionKind: String get() = deviceKind.name.lowercase()

    // PRD §15: freshen the open session up to `now`, opening one if the screen is active and none is open, and
    // persist it locally so a subsequent load/push reports activity right up to the present. No-op when the
    // screen is inactive (the beat finalizes it; masking a just-started pause here would hide a real pause).
    private suspend fun freshenOpenSession() {
        activeSessionMutex.withLock {
            if (!effectiveScreenActive()) return@withLock
            val now = clock.nowMillis()
            val realNow = SystemAppClock.nowMillis()
            val cur = currentSession
            val claimEnd = sessionClaimEnd(now)
            val updated =
                cur?.copy(endMillis = maxOf(cur.endMillis, claimEnd), updatedAtMillis = realNow)
                    ?: ActiveSessionRecord(activeSessionDeviceId, now, claimEnd, realNow, sessionKind)
            currentSession = updated
            persistSessionLocked(updated)
            _activeSince.value = updated.startMillis
        }
    }

    /**
     * PRD §15: refresh the calendar's "Inactivity" bands from the stored active sessions — this device's own
     * rows plus the peers' rows the last reconcile pulled, so a pause is account-wide ("no device
     * was active") with reconcile-bounded staleness. A purely LOCAL derivation (no server RPC; the derived pauses
     * are never stored). The freshly derived pauses reach the §15 recurrence bars as the rest stretches they
     * only). Public for the debug "simulate pause + leap" control so the bands / rest poses reflect the
     * just-simulated pause at once.
     */
    fun refreshDerivedPauses() {
        scope.launch { refreshDerivedPausesNow() }
    }

    /**
     * Debug "simulate pause + leap": the same LOCAL derive as [refreshDerivedPauses], but awaitable so the
     * debug control's post-leap step runs only after the bands were recomputed. Runs on the engine's own scope
     * (the body touches the main-thread ViewModel); the caller merely waits for it.
     */
    suspend fun refreshDerivedPausesAndWait() {
        scope.launch { refreshDerivedPausesNow() }.join()
    }

    /** Where the last derive of the account's pauses reached ([refreshDerivedPausesNow]); null before the first one. */
    private var lastDeriveUntilMillis: Long? = null

    /** The first instant two derives of the account's pauses disagree at, before [previousUntil]; null where they agree. */
    private fun firstChangeOf(previous: List<TaskTimeRange>, next: List<TaskTimeRange>, previousUntil: Long, since: Long): Long? {
        // Over what both derives saw: the window's left edge moves on with the clock, and what it leaves is no change.
        val shared = listOf(TaskTimeRange(since, previousUntil))
        fun seen(ranges: List<TaskTimeRange>) =
            SchedulerDomain.intersectRegions(SchedulerDomain.mergeOccupied(ranges.filter { it.endEpochMillis > it.startEpochMillis }), shared)
                .filter { it.endEpochMillis > it.startEpochMillis }
        val a = seen(previous)
        val b = seen(next)
        return (SchedulerDomain.subtractRegions(a, b) + SchedulerDomain.subtractRegions(b, a))
            .filter { it.endEpochMillis > it.startEpochMillis }
            .minOfOrNull { it.startEpochMillis }
    }

    /**
     * `docs/scheduler/scheduler_requirements.md`: *"one line per account"*, *"Delays in syncing between devices can modify
     * data retroactively"*. **The breaks behind the line from [fromMillis] are walked again from what every device
     * shares** ([SchedulerDomain.replayScreenBreaks]: the state's periods and the account's [pauses], nothing this
     * device observed alone), so every device holds the same past once it holds the same inputs. The record is
     * persisted at once; nothing is announced (it is history); the machine is armed again from where the walk left it.
     */
    private suspend fun replayPastBreaks(fromMillis: Long, until: Long, pauses: List<TaskTimeRange>) {
        val record = _frozenBreaks.value ?: return
        val live = record.machine ?: return
        // Up to where the line is, never past it: what lies ahead of it is the line's to enter, and to announce.
        val now = minOf(until, live.atMillis)
        if (now <= fromMillis) return
        val state = vm.state.value
        val mode = live.baseMode
        // (a week walked again is tens of milliseconds: off the thread that may owe a frame)
        val step =
            withContext(Dispatchers.Default) {
                val env = SchedulerDomain.breakEnvironment(state, fromMillis, now, tz, mode = mode, frozen = record, tasks = emptyList())
                SchedulerDomain.replayScreenBreaks(state.screenBreaks, record, fromMillis, now, env.periods, pauses, mode)
            }
        // The Sleep behind the line, from what every device shares too: the schedule's windows the account was away in.
        state.sleep?.let { sleep ->
            val slept = SchedulerDomain.intersectRegions(SchedulerDomain.sleepRegions(sleep, fromMillis, now, tz), SchedulerDomain.mergeOccupied(pauses))
            // (added to what this device froze, never in place of it: a lock only this device saw — the session it left
            // open as the process ended — is not in the account's pauses yet)
            vm.dispatchNow(SchedulerIntent.MaterializePastSleep(slept))
        }
        // …and what the line crossed at a screen of the periods that give way there.
        vm.dispatchNow(SchedulerIntent.RecordAtScreenCrossing(fromMillis, now, accountPauses = pauses))
        // The line moved the record meanwhile: the next derive walks it again.
        // The same breaks behind the line: the past agrees, and the machine the line carries stays as it is.
        if (step.added.isEmpty() && step.removed.isEmpty()) return
        if (_frozenBreaks.value !== record) return
        _frozenBreaks.value = step.record
        // The stretches this line deduced from then on were its own reading of the mode: the account's replaces them.
        lineStretches = lineStretches.filter { it.endEpochMillis <= fromMillis }
        nextBreakTriggerMillis = Long.MIN_VALUE
        breakMachineRearmed.update { it + 1 }
        if (step.added.isNotEmpty() || step.removed.isNotEmpty()) {
            Diagnostics.log(
                "screen-break history walked again from ${Diagnostics.formatInstant(fromMillis)} (the account's pauses): " +
                    "banked ${step.added.joinToString { "${it.label} @${Diagnostics.formatInstant(it.startMillis)}" }}; " +
                    "un-banked ${step.removed.joinToString { "${it.label} @${Diagnostics.formatInstant(it.startMillis)}" }}",
            )
        }
        lastFrozenPersistRealMillis = SystemAppClock.nowMillis()
        runCatching {
            frozenBreakStore?.saveFrozenScreenBreaks(
                step.added, step.record.untilMillis, step.record.lineMillis,
                now - SchedulerDomain.SCREEN_BREAK_HISTORY_RETENTION_MILLIS, step.removed, step.record.machine,
            )
        }.onFailure { Diagnostics.log("screen-break history: could not persist (${it.message})") }
    }

    private suspend fun refreshDerivedPausesNow() {
        // Freshen the open session up to `now` so its trailing gap is genuinely empty while active.
        freshenOpenSession()
        val until = clock.nowMillis()
        val since = until - PAUSE_DERIVE_HORIZON_MILLIS
        val pauses = withContext(Dispatchers.Default) { localDerivedPauses(since, until) }
        Diagnostics.log(
            "pauses refreshed [local] window=${Diagnostics.formatInstant(since)} → " +
                "${Diagnostics.formatInstant(until)}; inactivity: ${Diagnostics.formatRanges(pauses)}",
        )
        val previous = _inactivityGaps.value
        val previousUntil = lastDeriveUntilMillis
        _inactivityGaps.value = pauses
        lastDeriveUntilMillis = until
        // The account's pauses are what every device shares: the past is walked again from the first instant they say
        // something new ([replayPastBreaks]) — the whole window at the first derive, then only where a derive changed
        // what an earlier one said. Where they agree the line's own reading stands: near the line the account's
        // sessions are still the devices' claims, and walking it again there would only undo what the line just did.
        // A pause the derive's window starts inside says nothing of before the window, nor of whether it is a pause or
        // no session known yet (an account with none reads as one pause): the walk starts where it ends.
        val known = pauses.filter { it.startEpochMillis <= since }.maxOfOrNull { it.endEpochMillis } ?: since
        val changedAt = if (previousUntil == null) since else firstChangeOf(previous, pauses, previousUntil, since)
        // (with no store of sessions there is nothing the account shares: no pause known is not a week at a screen)
        if (activeSessionStore != null && changedAt != null) replayPastBreaks(maxOf(changedAt, known), until, pauses)
        // The freshly-derived pauses now cover any pause this device observed locally: retire the live
        // "Inactivity" tail once a session is open again. While still inactive the tail stays, so the band
        // keeps growing between derives.
        activeSessionMutex.withLock { if (currentSession != null) _inactiveSince.value = null }
        // `side-dev/README.md`: a pause is a REST STRETCH the recurrence bars read straight off the
        // timeline, so a derive has nothing to fold into a break's configuration — the periods it reveals
        // bar what follows them by the ordinary rule, wherever they are asked about.
    }

    // Startup heal for the retired adoption scheme: delete the [REMOTE_ACTIVITY_DEVICE_ID] rows an older
    // build wrote. They record PRESUMED (not observed) activity — the trailing window the old trailing-drop
    // `derive_pauses` refused to call a pause — and were subtracted from every later pull, durably hiding any
    // genuine pause inside that window (the "Inactivity band stops an hour before the now-line" incident).
    // Under the closed-flag scheme the server answers correctly on every pull, so nothing replaces them.
    private fun purgeLegacyAdoptedRows() {
        scope.launch {
            withContext(Dispatchers.Default) {
                runCatching { activeSessionStore?.deleteActiveSessionsForDevice(REMOTE_ACTIVITY_DEVICE_ID) }
            }
        }
    }

    // Derive the pauses from EVERY stored session — this device's own rows plus the peers' rows the last
    // reconcile pulled in, so the bands are account-wide again with reconcile-bounded staleness (a
    // pause = no device active). Also refreshes [activeSessions] from the store, since this runs at exactly
    // the moments the stored set can change structurally (startup, post-reconcile, leap end).
    private fun localDerivedPauses(since: Long, until: Long): List<TaskTimeRange> {
        val records = activeSessionStore?.loadActiveSessions() ?: return emptyList()
        _activeSessions.value = records
        return SchedulerDomain.derivePauses(records.map { TaskTimeRange(it.startMillis, it.endMillis) }, since, until)
    }

    /**
     * PRD §9 calculation event #2 — **a CHANGE re-plans the schedule.** Time passing re-plans nothing: a re-plan
     * of unchanged rules could only rewrite a schedule * has already made definitive (the hourly staleness bound that did exactly that was removed 2026-09-17).
     *
     * The scheduler runs when someone CHANGED a rule it depends on: this user editing the
     * task tree / priorities / minimum times, pinning or moving a calendar block, editing the sleep or
     * screen-break configuration, flipping the §7 switch — or a **remote** user doing any of that, which
     * reaches this device as a pulled snapshot written straight into `vm.state` (`applyRemoteSnapshot`) and
     * so lands in this same flow. [SchedulerDomain.schedulingSignature] is exactly that input set; time
     * passing is deliberately outside it, and so are the panels the fill itself regenerates (else every fill
     * would trigger the next one).
     *
     * Debounced by [RESCHEDULE_DEBOUNCE_MILLIS] via `collectLatest`, so a burst — typing a task title
     * character by character, dragging a panel, a sync pull landing on top of a local edit — costs one fill,
     * not one per keystroke.
     *
     * **A launch is not a change.** The flow's first value is the rules the app came up with, not an edit, so it
     * re-plans only when [SchedulerDomain.planHoldsAtLaunch] says the persisted plan was not made for them. Every
     * launch used to re-plan here, rewriting a schedule had already made definitive, for rules nobody had touched.
     */
    private fun launchRuleChangeReschedule() = scope.launch {
        var launching = true
        // …or REWROTE THE RECORDS ([SchedulerState.recordRewrites]): work removed, hidden under a period laid over the
        // past, or given back. The records are outside the signature — the advance banks them all day — so the reducer
        // counts the user's own rewrites, and that count is the other half of what is watched. It used to plan inside
        // the edit instead, holding the thread the keystroke came in on (anomaly 2026-10-11).
        vm.state.map { SchedulerDomain.schedulingSignature(it) to it.recordRewrites }.distinctUntilChanged().collectLatest {
            org.example.project.perf.InstantTrace.mark("collector")
            if (launching) {
                launching = false
                // The plan already on screen is kept; the horizon watcher extends it if it falls short.
                if (SchedulerDomain.planHoldsAtLaunch(vm.state.value, clock.nowMillis())) {
                    // Nothing runs, so the set of rules in force is recorded as what it is: found before the restart.
                    val now = clock.nowMillis()
                    SchedulerDomain.planInForceRun(vm.state.value, now, tpModeNow(now))?.let(SchedulerReducer.recordSchedulerRun)
                    return@collectLatest
                }
            }
            // THE RULES MOVED, so whatever is being planned is about data nobody holds any more: stop it
            // where it stands, at once, and let the debounce decide when to ask again (the user's rule:
            // "if the scheduler was already running, then it stops abruptly and runs again with the new
            // data"). Abandoning at the EDGE and re-planning after the pause is what stops a typed title
            // from leaving a fill per keystroke grinding in the background, each one already stale.
            abandonRunningPlan()
            // § *Rule state input evolution*: *"the input that makes the scheduler engine run from scratch EACH TIME
            // IT CHANGES"*, and § *Progressive Calculation*, **first 10s**: *"it must FIRSTLY check if in the next 10
            // seconds there are gaps with no task and if there are tasks that can be scheduled in those gaps. If so,
            // then almost instantly, a new set of rules is returned"*. So the check is made NOW, at the change — and
            // where it finds such a gap the run starts now, on this device, its first act those ten seconds and the
            // pace running from them (no wait, no election: either would spend the ten seconds the next ten minutes
            // are owed in).
            //
            // Where the next ten seconds are covered, the instantaneous scheduler still answers at once (below,
            // [instantStageNow]: the rules changed, so the plan in force may break them), and the big scheduler's run
            // waits [RESCHEDULE_DEBOUNCE_MILLIS] for the changes to stop — the one limit (§ *Strict
            // Requirements*, exception 2), and it is the server's: every run that is applied banks the work done up
            // to it, a write the account's traffic budget counts (`docs/invariants/server-quota.md`,
            // `ServerQuotaTest`: a run at every change put the projected egress at 531 MB of 512).
            // A change that ARRIVED from another device is the elected device's to answer, here as there: answered on
            // every device at once, each banked the same work and sent it (`ServerQuotaTest`: 524 MB of 512).
            val pulled = vm.remoteApplies != remoteAppliesSeen
            remoteAppliesSeen = vm.remoteApplies
            val owedNow =
                !pulled && vm.state.value.automaticSchedule &&
                    SchedulerDomain.firstSecondsGapFillable(vm.state.value, clock.nowMillis(), tpModeNow())
            if (!owedNow) {
                // `docs/scheduler/scheduler_requirements.md` (2026-12-06): *"As soon as $i_c$ has a schedule that is
                // obviously wrong or doesn't satisfy docs\scheduler\, the instantaneous scheduler starts. When it
                // runs, it almost instantly publishes a generated script so that $i_r$ has a scheduler that … satisfies
                // docs\scheduler\\"*. The rules just changed, so the plan in force may no longer satisfy them: the
                // instantaneous scheduler answers at once, here, before the debounce and the election — it keeps the
                // ten seconds where they are still legal, plans them again where not, and lets go of the rest of the
                // old plan, so every calendar window past them shows the instant schedule under the new rules.
                //
                // A change that ARRIVED from another device needs no answer here to keep $i_c$ right: a pulled snapshot
                // carries no generated plan (derived, stripped from the wire), so this device holds nothing ahead of
                // the line and every calendar window draws the instant schedule under the rules the change brings
                // ([SchedulerDomain.instantDisplayPlan], from the line on) until the elected device's rules arrive.
                // Laying ten seconds of its own here made each device bank a head the elected device's differed from,
                // and send it (`ServerQuotaTest`: 526 MB of 512, 2026-12-06 and 2026-12-07). `PulledChangeTest`.
                if (vm.state.value.automaticSchedule && !pulled) instantStageNow()
                // …and then ONE device of the account runs it (`docs/invariants/scheduler.md` § *One device plans*):
                // a run on every device banks the same work on every device, and each banking is sent.
                delay(RESCHEDULE_DEBOUNCE_MILLIS)
                requestReschedule()
                return@collectLatest
            }
            runSignature = SchedulerDomain.schedulingSignature(vm.state.value)
            requestReschedule(local = true)
            // Telling the other devices waits for the changes to stop: one election per burst. The run above is not
            // started again for it ([startCoordinator]'s `planLocally`): it goes on, and its stages are published
            // from there.
            delay(RESCHEDULE_DEBOUNCE_MILLIS)
            if (vm.state.value.automaticSchedule) coordinator?.requestPlan()
        }
    }

    /**
     * The generation of the re-plan this engine currently wants. Every plan intent carries the generation it
     * was asked under ([SchedulerIntent.RefreshSchedule.generation]) and the reducer asks
     * [SchedulerReducer.planAbandoned] whether it is still this one — which is how a fill already several
     * frames deep in its own search hears that it has been superseded (`SearchBudget.checkAbandoned`).
     *
     * Volatile because it is written on the engine's scope and read on [planDispatcher].
     */
    @Volatile
    private var planGeneration: Long = 0L

    /**
     * The instantaneous scheduler on its own (`docs/scheduler/scheduler_requirements.md`, *There are two schedulers*):
     * the next ten seconds, the plan in force kept where it is still legal ([SchedulerIntent.RefreshSchedule.keepPrevious]),
     * no search. A run of the big scheduler asked afterwards abandons it like any other run in flight.
     */
    private fun instantStageNow() {
        abandonRunningPlan()
        val generation = planGeneration
        progressivePlan =
            scope.launch {
                org.example.project.perf.InstantTrace.mark("instantStage body")
                val now = clock.nowMillis()
                val cap = now + SchedulerDomain.FIRST_DEFINITIVE_MILLIS
                runPlan(SchedulerIntent.RefreshSchedule(now, cap, 0L, emptyList(), generation, instant = true, keepPrevious = true, bank = false))
                org.example.project.perf.InstantTrace.mark("runPlan done")
                stageSink(cap)
                org.example.project.perf.InstantTrace.mark("stageSink done")
            }
    }

    /** Stop whatever is being planned, as abruptly as the fill's own checkpoints allow. */
    private fun abandonRunningPlan() {
        planGeneration++
        progressivePlan?.cancel()
        progressivePlan = null
        storedRun = null
        sleptRun = null
    }

    /** The run of the stored state in flight ([dispatchProgressivePlan]), or null. */
    @Volatile
    private var storedRun: PlanInput? = null

    /**
     * `docs/scheduler/scheduler_requirements.md`: *"The rules generator must be able to resume its run after a program
     * sleep"* — the run that was in flight when the program slept, held at [wakeGate] while the line is walked through
     * the sleep, and resumed where the line lands ([resumeAfterSleep]). Null when no run slept.
     */
    @Volatile
    private var sleptRun: PlanInput? = null

    /** Where a run that slept waits for the landing ([PlanInput.awaitWake]); null when nothing waits. */
    @Volatile
    private var wakeGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /**
     * The program slept: the run in flight, if any, is held until the line has been walked to the clock. The step it
     * was in was asked for a line the chip has left — its answer would write behind the chip (*"A generated script must
     * never change the left side of the chip"*) — so it is dropped: the run gets a new generation, which the reducer
     * abandons the old one's fill for ([SchedulerReducer.planAbandoned]), and the run redoes that step from the line.
     */
    private fun holdRunThroughSleep() {
        val run = storedRun ?: return
        if (progressivePlan?.isActive != true) return
        if (wakeGate == null) wakeGate = kotlinx.coroutines.CompletableDeferred()
        planGeneration++
        run.generation = planGeneration
        (run as? StoredPlan)?.resnap = true
        sleptRun = run
    }

    /**
     * **The landing of a wake, with a run in flight: it resumes** (R81) instead of a run from scratch. The line lands
     * in the mode it is in: where that is the other class of the plan the journey walked, the rules' answer for it is
     * laid from the landing and the big scheduler is asked again later — what a flip does while the program runs
     * ([switchTpModePlan]). Then the run goes on from where it reached, at the pace the interruption leaves (*"If the
     * program gets interrupted, this pace can be adjusted"*). False when no run slept: the landing re-plans.
     */
    private fun resumeAfterSleep(landingMillis: Long): Boolean {
        val run = sleptRun
        sleptRun = null
        val gate = wakeGate
        wakeGate = null
        try {
            if (run == null || storedRun !== run || progressivePlan?.isActive != true || !vm.state.value.automaticSchedule) return false
            val live = planTpModeNow(landingMillis)
            if (SchedulerDomain.tpModeFlipChangesPlan(heldPlanMode, live)) {
                layHeldModePlan(landingMillis, heldPlanMode, live)
                armFlipReplan(live)
            }
            heldPlanMode = live
            lastRescheduleMillis = landingMillis
            Diagnostics.log("the run in flight when the program slept resumes at the landing")
            return true
        } finally {
            gate?.complete(Unit)
        }
    }

    /**
     * The single way this engine asks for a **re-plan**: dispatch it, or (§7 switch off) defer it — and in
     * either case stamp [lastRescheduleMillis]. Every re-plan path goes through here so "the last scheduling"
     * means one thing, whichever event triggered it.
     */
    private fun requestReschedule(now: Long = clock.nowMillis(), local: Boolean = false) {
        lastRescheduleMillis = now
        if (!vm.state.value.automaticSchedule) pendingReschedule = true
        else if (local) dispatchProgressivePlan(replan = true)
        else replan()
    }

    /**
     * `docs/invariants/scheduler.md` § *One device plans*: a re-plan of the rules — through the [coordinator] when the
     * account's channel is up (this device plans only if it is elected, or if the elected one never answers), here
     * otherwise.
     */
    private fun replan() {
        val coordinator = coordinator
        if (coordinator == null) dispatchProgressivePlan(replan = true) else coordinator.requestPlan()
    }

    /**
     * *New Schedule*: *"Each time the user manually
     * edits the timeline … it triggers a run"* — and a block HELD on the calendar edits it: what is planned while it is held is the state its release would leave (user rule
     * 2026-10-07: holding and releasing differ only in that what the held block removed is remembered).
     *
     * [source] is that state as `App` made it of the stored one (the release's own moves on a copy); [planned] is
     * [source] with the sets of rules found for it so far. Nothing of it is saved. Null while nothing is held.
     */
    class HeldPlan(val source: SchedulerState, val planned: SchedulerState)

    private val _heldPlan = MutableStateFlow<HeldPlan?>(null)
    val heldPlan: StateFlow<HeldPlan?> = _heldPlan.asStateFlow()
    private var heldPlanJob: Job? = null

    /** The held input this engine currently plans, counted DOWN from -1: a fill of an older one stops at its next check. */
    @Volatile
    private var heldGeneration: Long = 0L

    /** Told the horizon of every stage found for the held input, in order — a test's view of them. */
    internal var heldStageSink: (horizonEndMillis: Long) -> Unit = {}

    /** The held input: its sets of rules go to a COPY ([HeldPlan]) through the reducer's own plan intents. */
    private inner class HeldInput(val source: SchedulerState, generation: Long) : PlanInput(generation) {
        private var planned: SchedulerState = source
        override val state: SchedulerState get() = planned

        override suspend fun run(intent: SchedulerIntent) {
            val next =
                runCatching {
                    val dispatcher = dispatcherFor(intent)
                    if (dispatcher == null) SchedulerReducer.reduce(planned, intent)
                    else withContext(dispatcher) { SchedulerReducer.reduce(planned, intent) }
                }.getOrNull()
            // Superseded (the input changed again, or the hold ended): this run is nobody's any more.
            if (next == null || generation != heldGeneration) throw kotlinx.coroutines.CancellationException("held input changed")
            planned = next
            _heldPlan.value = HeldPlan(source, planned)
        }

        override fun stage(horizonEndMillis: Long) = heldStageSink(horizonEndMillis)
    }

    /**
     * **The input changed to [held]** — the state the release of the block now held would leave — or to nothing held
     * (null). As for any change of the input, the run in flight for the previous one is abandoned and the scheduler
     * runs from scratch on the new one ([runProgressiveStages]: the ten seconds first, then the pace). Called when
     * that state CHANGES; a hand that moves a block changes it again and again, which is why nothing is found while
     * it moves fast and something is as soon as it rests — a consequence, not a rule of its own.
     *
     * Local to this device and to the press: it elects nobody, publishes nothing to the peers, and records no run.
     */
    fun planHeld(held: SchedulerState?) {
        heldGeneration--
        val generation = heldGeneration
        heldPlanJob?.cancel()
        heldPlanJob = null
        if (held == null) {
            _heldPlan.value = null
            return
        }
        if (!held.automaticSchedule) return
        heldPlanJob = scope.launch { runProgressiveStages(HeldInput(held, generation), replan = true) }
    }

    /** Told the horizon of every stage [dispatchProgressivePlan] publishes, in order — a test's view of the stages. */
    internal var stageSink: (horizonEndMillis: Long) -> Unit = {}

    /** The progressive fill in flight ([dispatchProgressivePlan]), so a newer one replaces it. */
    private var progressivePlan: Job? = null

    /** What the search of the last plan reduction did ([SchedulerReducer.planSearchSink]). */
    @Volatile
    private var lastPlanSearch: org.example.project.scheduler.domain.SearchReport? = null

    private fun stageSearchMillis(spanMillis: Long, q: Double): Long = pacedStepSearchMillis(spanMillis, planHoursPerSecond, q)

    /**
     * **one run, ten-minute steps from the
     * line to $t_{goal}$ = `now + 168 h`, one published every ten seconds at most.** *"If the definitive schedule is
     * found for any t < t1, then 10 seconds later the definitive schedule must be found for any t < t1 + 10 minutes."*
     * The first step re-plans ([SchedulerIntent.RefreshSchedule], or an [SchedulerIntent.ExtendSchedule] when [replan] is
     * false); every next one EXTENDS it by ten minutes, keeping what is already materialized, which is what makes each
     * step definitive ([progressiveStageCapMillis]). Each step searches `q` of what the pace leaves it
     * ([stageSearchMillis], [SchedulerState.planResources]) — at `q = 0` the run is the fastest the fill allows, never
     * slower than the pace. Past the definitive front the calendar shows the instant schedule. A newer request cancels
     * the steps this one has not reached. Until 2026-11-18 a run also stopped at a calculation time limit and its goal
     * was the week's end.
     */
    private fun dispatchProgressivePlan(
        replan: Boolean,
        lead: ScheduleCoordinator.Lead? = null,
        seeds: List<List<RulePlacement>> = emptyList(),
    ) {
        // A newer request supersedes the one in flight: the stages it has not reached are cancelled, and the
        // fill it is INSIDE stops at its next checkpoint instead of running to the end for nobody.
        abandonRunningPlan()
        // A run from scratch answers a flip's pending wait too ([armFlipReplan]).
        if (replan) flipReplan?.cancel()?.also { flipReplan = null }
        val generation = planGeneration
        runLead = lead
        val run = StoredPlan(generation)
        storedRun = run
        progressivePlan = scope.launch {
            try {
                runProgressiveStages(run, replan, seeds)
            } finally {
                if (storedRun === run) storedRun = null
            }
        }
    }

    /**
     * The election this device's run in flight publishes its stages for (`docs/invariants/scheduler.md` § *One device
     * plans*), or null while it tells nobody. Set when the run starts, or later — the devices agree on who plans
     * AFTER the run of a change has started ([launchRuleChangeReschedule]), and the run is not started again for it.
     */
    @Volatile
    private var runLead: ScheduleCoordinator.Lead? = null

    /** [TaskSchedulerViewModel.remoteApplies] as the last change of the rules found it ([launchRuleChangeReschedule]). */
    private var remoteAppliesSeen: Long = 0L

    /** The rules ([SchedulerDomain.schedulingSignature]) the run from scratch in flight, or last made, was started for. */
    private var runSignature: Int? = null

    /**
     * **What a run of the scheduler plans, and where its sets of rules go** — *New Schedule*: *"The scheduler engine starts a new run from scratch each time when the
     * context is different and calculating a new set of rules output would be relevant"*.
     * The input is the stored state ([StoredPlan]) or, while a block is held on the calendar, the state its release
     * would leave ([HeldInput]). ONE loop of stages runs either ([runProgressiveStages]): a held block is not a second
     * scheduler, it is another input.
     */
    private abstract inner class PlanInput(generation: Long) {
        /**
         * The generation its next step is stamped with. A run of the stored state is handed a new one where the program
         * slept in the middle of it ([resumeAfterSleep]): the step it was in is dropped, and the run goes on.
         */
        @Volatile
        var generation: Long = generation
        abstract val state: SchedulerState
        abstract suspend fun run(intent: SchedulerIntent)
        abstract fun stage(horizonEndMillis: Long)

        /** Suspends while the line is walked through a sleep the run is to resume after ([sleptRun]). */
        open suspend fun awaitWake() {}

        /** A stage is found: the elected device tells the others. */
        open fun published(index: Int) {}

        /**
         * The run's snapshot is taken: from here its steps are planned on it ([StoredPlan]). The chip's position in it,
         * which every step is asked at; null while the steps read the live state.
         */
        open fun takeSnapshot(): Long? = null

        /** What the snapshot holds of the line beside the state, read by every step in place of the live seams. */
        open val line: SchedulerIntent.PlanLine? get() = null
    }

    /**
     * The stored state: its sets of rules are applied to it ([runPlan]) and, where this device leads, published.
     *
     * `docs/scheduler/scheduler_requirements.md`: *"When the rules generator starts, it takes a snapshot of the current
     * state of the line and the chip's position, and uses it to compute the generated script"* and *"when a new
     * generated script is published, it is applied and doesn't revert the display"* (`docs/invariants/scheduler.md`
     * § *The run's snapshot*). The instant scheduler's ten seconds are laid on the live state (an instantaneous
     * calculation); then the run takes its [snapshot] — the state, the chip ([snapshotNow]) and the line's seams
     * ([line]) — and every step is reduced on it, off the live state, and published as what it changed
     * ([SchedulerIntent.PublishPlanStep]). Records banked, device state and time passing during the run reach none of
     * its steps; a change of the rules abandons the run. A program sleep takes a new one ([resnap], R81: the line the
     * run resumes on is the one it landed on).
     */
    private inner class StoredPlan(generation: Long) : PlanInput(generation) {
        @Volatile
        private var snapshot: SchedulerState? = null
        private var snapshotNow: Long = 0L
        private var snapshotLine: SchedulerIntent.PlanLine? = null

        /** The program slept in the run: the snapshot is taken again where the line lands. */
        @Volatile
        var resnap: Boolean = false

        override val state: SchedulerState get() = snapshot ?: vm.state.value
        override val line: SchedulerIntent.PlanLine? get() = snapshotLine

        override fun takeSnapshot(): Long {
            resnap = false
            snapshotNow = clock.nowMillis()
            snapshot = vm.state.value
            snapshotLine =
                SchedulerIntent.PlanLine(
                    liveRest = SchedulerReducer.liveRestGap(),
                    noScreenEvidence = SchedulerReducer.noScreenEvidence(),
                    frozenBreaks = SchedulerReducer.frozenScreenBreaks(),
                    tpMode = SchedulerReducer.tpMode(),
                )
            return snapshotNow
        }

        override suspend fun run(intent: SchedulerIntent) {
            val stamped = generation
            val basis = snapshot
            if (basis == null) {
                // (a step dropped because the program slept in it found nothing: there is nothing to re-read breaks from)
                runPlan(intent, rebuild = { stamped == generation })
                return
            }
            val dispatcher = dispatcherFor(intent)
            val next = if (dispatcher == null) SchedulerReducer.reduce(basis, intent) else withContext(dispatcher) { SchedulerReducer.reduce(basis, intent) }
            // Abandoned (the same instance), or the program slept in it: nothing of it is published.
            if (next === basis || stamped != generation) return
            snapshot = next
            runPlan(SchedulerIntent.PublishPlanStep(basis, next, clock.nowMillis(), stamped), rebuild = { stamped == generation })
        }
        override fun stage(horizonEndMillis: Long) = stageSink(horizonEndMillis)
        override suspend fun awaitWake() {
            wakeGate?.await()
        }
        override fun published(index: Int) {
            runLead?.let { coordinator?.publish(rulesMessage(it.election, index)) }
        }
    }

    /**
     * one run of the scheduler on [target] — from scratch
     * ([replan]) or extending what is materialized — as a sequence of sets of rules, each extending the last, at the
     * required pace. See [dispatchProgressivePlan].
     */
    private suspend fun runProgressiveStages(target: PlanInput, replan: Boolean, seeds: List<List<RulePlacement>> = emptyList()) {
        var stage = PROGRESSIVE_FIRST_STAGE_MILLIS
        var first = true
        var index = 0
        var emptySkip = 0L
        // An EXTENSION steps on from where the plan already reaches (the materialized front), never from the line:
        // stepping from the line walked ten-minute steps over the whole plan already held, at every refill (hundreds
        // of fills a minute on a plan reaching the goal, 2026-11-11).
        var reached =
            if (replan) clock.nowMillis()
            else maxOf(
                clock.nowMillis(),
                target.state.panels.asSequence().filter { it.auto && it.taskId != null && !it.isRestrictivePeriod }
                    .maxOfOrNull { it.endEpochMillis } ?: Long.MIN_VALUE,
            )
        // Every step searches (§ *Two paces*: each works deeply on its ten minutes). Until the steps were fixed, a stage
        // whose search ran out told the BIGGER stages after it to stop searching; steps are all the same size.
        val searchUseful = planSearch
        // The seeds compete in the first stage that searches a continuation, which the ten seconds are not.
        var seedsPending = true
        // `docs/invariants/server-quota.md`: a step's rules reach the peers as one Realtime message, and a run is now
        // thousands of steps (`docs/scheduler_score.md` § *How far a run goes*) — sent at every step, one rule change with a peer online cost a
        // thousand messages. Each message carries the whole plan, so a later one supersedes the earlier: a re-plan sends
        // its first set at once, one once it reaches [PEER_RULES_REACH_MILLIS] ahead of the line, one per
        // [PEER_RULES_INTERVAL_MILLIS] of wall time while it runs, and its last; an extension (the line moving on) its last
        // only. Three or four a run, whatever `q` and the reach are. A follower past what it was sent extends it itself.
        val searchPause = BarrenSearchPause()
        // `docs/scheduler_score.md` § *How far a run goes*: a run from scratch (or the first since this engine started)
        // goes as far as `q`'s work budget takes it — what the steps cost in wall time, so a tree whose steps are cheap
        // reaches further — never short of a day, never past the memory limit. An extension only restores the reach the
        // last one found: the line has moved on, and an hour of it is an hour of plan to add, not another budget.
        val restoreTo = if (replan) null else lastRunReachMillis?.takeIf { planReachByWork }
        // `docs/scheduler_score.md` § *Automatic q* (user rule 2026-11-30: *"The q-value of a device matters only when the
        // network decides this device must be the one to run the schedulers"*): a device extending a plan ANOTHER device
        // made spends none of its own — `q = 0`, no search and the shortest reach (the last run's, else a day). The
        // elected device's own extension supersedes it when it arrives.
        val followerExtension = !replan && target is StoredPlan && coordinator?.following == true
        fun q(): Double = if (followerExtension) 0.0 else target.state.planQ()
        var workMillis = 0L
        var publishedReach = -1L
        var publishedMark = TimeSource.Monotonic.markNow()
        fun publishStep(index: Int, last: Boolean) {
            val reach = reached - clock.nowMillis()
            val due = last || (replan && (
                publishedReach < 0L ||
                    (publishedReach < PEER_RULES_REACH_MILLIS && reach >= PEER_RULES_REACH_MILLIS) ||
                    publishedMark.elapsedNow().inWholeMilliseconds >= PEER_RULES_INTERVAL_MILLIS
                ))
            if (due) {
                target.published(index)
                publishedReach = reach
                publishedMark = TimeSource.Monotonic.markNow()
            }
        }
        // § *Progressive Calculation*, **first 10s**: *"When there is a change that will make the scheduler engine
        // run from scratch, it must firstly check if in the next 10 seconds there are gaps with no task and if
        // there are tasks that can be scheduled in those gaps. If so, then almost instantly, a new set of rules
        // is returned and the first 10 seconds are definitive."* — the FIRST act of every run from scratch: ten
        // seconds of rules, no search. Every stage after it extends it.
        //
        // `docs/scheduler/scheduler_requirements.md` (2026-12-06): *"$t_{def}$ is initialized to $t_{start}$ + 10s … The
        // big scheduler doesn't change the schedule in [now; $t_{def}$]"*. So EVERY run from scratch starts with the
        // instantaneous scheduler's ten seconds, and the big scheduler's steps extend from there: where the plan in
        // force is still legal over them it is kept as it is ([SchedulerIntent.RefreshSchedule.keepPrevious]); where it
        // is not, or there is a gap a task can fill, they are planned again. Until 2026-12-06 only a fillable gap took
        // them, and a covered line went straight to a first step that re-planned from the line after a search of up to
        // seven seconds — rewriting [now, t_start + 10 s], and with it the seconds the chip had lived meanwhile.
        // The plan this run replaces still competes with the first step's search ([planInForce], as a seed).
        val replaced = if (first && replan) SchedulerDomain.planInForce(target.state, reached) else emptyList()
        if (first && replan) {
            target.awaitWake()
            val generation = target.generation
            val now = clock.nowMillis()
            val cap = now + SchedulerDomain.FIRST_DEFINITIVE_MILLIS
            // § *Two paces*: the instant scheduler schedules [now, now + 10 s].
            target.run(SchedulerIntent.RefreshSchedule(now, cap, 0L, seeds, generation, instant = true, keepPrevious = true))
            // (dropped because the program slept in it: the landing laid the rules for the line, and the steps go on)
            if (target.generation == generation) {
                target.stage(cap)
                reached = cap
                publishStep(index, last = false)
                index++
            }
            first = false
        }
        // `docs/invariants/scheduler.md` § *The run's snapshot*: the big scheduler's steps are planned on the line as
        // it is now, the ten seconds laid — the chip where it stands now ([PlanInput.takeSnapshot]).
        var chip = target.takeSnapshot()
        while (true) {
            // R81: a run the program slept in waits here for the line to be walked to the clock, and resumes.
            target.awaitWake()
            if (target is StoredPlan && target.resnap) chip = target.takeSnapshot()
            val generation = target.generation
            val now = clock.nowMillis()
            // The chip the step is asked at: the snapshot's, or the clock where the steps read the live state.
            val at = chip ?: now
            val goal = scheduleHorizonEndMillis(now)
            // A step that placed nothing (nothing may run there, or there is nothing to run) is certain and costs
            // nothing to look at: the next reaches [emptySkip] further, doubling while they stay empty, back to the
            // ten-minute step as soon as one places a task. Without it an account the plan cannot reach far walked
            // every ten minutes to the goal at every refill.
            val cap = progressiveStageCapMillis(now, reached, stage, first && replan, planHoursPerSecond) + emptySkip
            stage = cap - now
            val capOrNull = cap.takeIf { it < goal }
            val span = (capOrNull ?: goal) - if (first) now else reached
            // `q` read at every step: a value changed mid-run governs the steps after it.
            val searchMillis =
                if (searchUseful && searchPause.searchThisStep()) stageSearchMillis(span, q()) else 0L
            val intent =
                if (first && replan) SchedulerIntent.RefreshSchedule(now, capOrNull, searchMillis, seeds, generation)
                else SchedulerIntent.ExtendSchedule(
                    at, capOrNull, searchMillis, generation,
                    if (seedsPending) seeds + listOf(replaced).filter { it.isNotEmpty() } else emptyList(),
                    line = target.line,
                )
            lastPlanSearch = null
            val mark = TimeSource.Monotonic.markNow()
            target.run(intent)
            // The program slept in this step: its answer was for a line the chip has left, and it was dropped. Done
            // again from the line once the run resumes; the work spent on it is not counted.
            if (target.generation != generation) {
                stage = PROGRESSIVE_FIRST_STAGE_MILLIS
                continue
            }
            target.stage(capOrNull ?: goal)
            val search = lastPlanSearch
            // The device's speed is what its OWN passes cost: the search spends whatever it was granted.
            val stepMillis = mark.elapsedNow().inWholeMilliseconds
            workMillis += stepMillis
            notePlanRate(span, stepMillis - (search?.searchMillis ?: 0L))
            val placedAny = target.state.panels.any {
                it.auto && it.taskId != null && !it.isRestrictivePeriod && it.endEpochMillis > reached && it.startEpochMillis < (capOrNull ?: goal)
            }
            emptySkip = if (placedAny) 0L else if (emptySkip == 0L) PROGRESSIVE_MIN_ADVANCE_MILLIS else 2 * emptySkip
            reached = capOrNull ?: goal
            seedsPending = false
            if (searchMillis > 0L && search != null) searchPause.searched(search.searchGained, q())
            // `docs/scheduler_score.md` § *How far a run goes*: the memory limit — the plan stored ahead of the line.
            val endedAt = clock.nowMillis()
            // (Counted only where the reach is not the week: a week is under the limit, and a test engine steps a thousand times.)
            val budgetReached = planReachByWork && SchedulerDomain.planRunsAhead(target.state.panels, endedAt) >= planRunBudget
            // …and what `q` pays for: the reach the last run found, or the work budget past the first day.
            val reachDone =
                if (restoreTo != null) reached >= endedAt + restoreTo
                else planReachByWork && reached >= endedAt + SchedulerDomain.PLAN_REACH_FLOOR_MILLIS &&
                    SchedulerDomain.runWorkBudgetMillis(q())?.let { workMillis >= it } == true
            // `docs/invariants/scheduler.md` § *One device plans*: the stages the elected device publishes are sets of
            // rules the others take in — each one containing the last.
            val last = capOrNull == null || !target.state.automaticSchedule || budgetReached || reachDone
            if (last && target is StoredPlan) lastRunReachMillis = (reached - endedAt).coerceAtLeast(0L)
            if (last && target is StoredPlan && replan) {
                lastRunWorkMillis = workMillis
                lastRunEndedAtMillis = endedAt
            }
            publishStep(index, last)
            first = false
            index++
            if (last) break
            stage *= 2
        }
    }

    // ----- `docs/invariants/scheduler.md` § *One device plans* ---------------------------------------------

    /** Elects the device that plans and passes its rules around; null while this engine plans alone. */
    private var coordinator: ScheduleCoordinator? = null

    // The presence the last [updatePresence] saw, for its became-present edge.
    private var wasPresentForPeers = false

    /** Hours of plan per second of work this device's fills produced — what it is worth as the one that plans. */
    private var planHoursPerSecond = 0.0

    private fun notePlanRate(plannedMillis: Long, workMillis: Long) {
        if (plannedMillis <= 0L || workMillis <= 0L) return
        val rate = (plannedMillis / 3_600_000.0) / (workMillis / 1000.0)
        planHoursPerSecond = if (planHoursPerSecond <= 0.0) rate else 0.7 * planHoursPerSecond + 0.3 * rate
    }

    private fun startCoordinator() {
        val peers = schedulerPeers ?: return
        val gateway = pauseCue ?: return
        val signature =
            vm.state.map { SchedulerDomain.schedulingSignature(it) }
                .stateIn(scope, SharingStarted.Eagerly, SchedulerDomain.schedulingSignature(vm.state.value))
        val monotonic = TimeSource.Monotonic.markNow()
        coordinator =
            ScheduleCoordinator(
                scope = scope,
                deviceId = gateway.deviceId,
                channel = peers,
                capability = {
                    PeerCapability(
                        deviceId = gateway.deviceId,
                        present = effectiveScreenActive() && gateway.signedIn,
                        kind = PeerCapability.kindRank(deviceKind),
                        planHoursPerSecond = planHoursPerSecond,
                        displayedEndMillis = _calendarHorizonEndMillis.value,
                    )
                },
                signature = signature,
                planLocally = { lead ->
                    peerDisplayedEndMillis = lead?.displayedEndMillis
                    // The run of these rules started when they changed ([launchRuleChangeReschedule]): it is not
                    // started again because the devices have now agreed that this one plans — it goes on, and from
                    // here on its stages are published (what it has found so far, at once).
                    if (runSignature == signature.value && progressivePlan != null) {
                        runLead = lead
                        if (lead != null) coordinator?.publish(rulesMessage(lead.election, 0))
                    } else {
                        runSignature = signature.value
                        dispatchProgressivePlan(replan = true, lead = lead)
                    }
                    if (lead == null) coordinator?.notePlannedLocally(signature.value, clock.nowMillis())
                },
                adopt = { rules, keepHead -> adoptRules(rules, keepHead) },
                currentRules = { election -> rulesMessage(election, 0) },
                newElectionId = { "${gateway.deviceId}:${Random.nextLong().toULong().toString(36)}" },
                elapsed = { monotonic.elapsedNow().inWholeMilliseconds },
                ownPlan = { futurePlacements(vm.state.value, clock.nowMillis()) },
                replanWithSeeds = { lead, placements ->
                    peerDisplayedEndMillis = lead.displayedEndMillis
                    // An EXTENSION with the other plan as a seed, never a re-plan from the line: this device has
                    // already published a stage of these rules, and what it made definitive stays so. The two
                    // compete on the score from the materialized front on.
                    dispatchProgressivePlan(
                        replan = false,
                        lead = lead,
                        seeds = listOf(placements.map { p ->
                            RulePlacement(
                                TaskId(p.task), p.start, p.end, p.alternative?.let(::TaskId),
                                p.spans.map { AlternativeSpan(it.from, it.task?.let(::TaskId)) },
                            )
                        }),
                    )
                },
            ).also { it.start() }
    }

    /** The runs of the plan [state] holds from [now] on, as the wire carries them (at most [MAX_PUBLISHED_PLACEMENTS]). */
    private fun futurePlacements(state: SchedulerState, now: Long): List<PeerPlacement> =
        state.panels.asSequence()
            .filter { SchedulerDomain.isPlanRun(it) && it.endEpochMillis > now }
            .sortedBy { it.startEpochMillis }
            .take(MAX_PUBLISHED_PLACEMENTS)
            .map { PeerMessage.placementOf(it.taskId!!, it.startEpochMillis, it.endEpochMillis, it.alternativeTaskId, it.alternativeSpans) }
            .toList()

    /** The rules this device's plan returns right now, as the leader of [election] publishes them. */
    private fun rulesMessage(election: String, stage: Int): PeerMessage.Rules {
        val state = vm.state.value
        val now = clock.nowMillis()
        val placements = futurePlacements(state, now)
        val materialized = SchedulerDomain.firstFreeMoment(state.panels, now)
        // A plan too big for one message is published only as far as it fits; the followers extend the rest.
        val horizon = if (placements.size < MAX_PUBLISHED_PLACEMENTS) materialized else minOf(materialized, placements.last().end)
        return PeerMessage.Rules(
            from = pauseCue?.deviceId.orEmpty(),
            election = election,
            signature = SchedulerDomain.schedulingSignature(state),
            nowMillis = now,
            horizonMillis = horizon,
            stage = stage,
            placements = placements,
            cycle = state.scheduleCycle?.takeIf { placements.size < MAX_PUBLISHED_PLACEMENTS }?.let { PeerCycle.of(it) },
        )
    }

    /**
     * Take the elected device's rules in: what this device's own re-plan would have been, without the search.
     *
     * The run in flight is ABANDONED, not only cancelled (`docs/scheduler/scheduler_requirements.md`: *"the previous
     * run is cancelled"*): a fill already inside its reduction finishes on the plan thread, loses the compare-and-set
     * to the adopted rules, and the view model reduces its intent again — on the adopted rules. Only the generation
     * stops that second reduction (`AdoptionAbandonsTheRunInFlightTest`, 2026-12-06).
     */
    internal fun adoptRules(rules: PeerMessage.Rules, keepHead: Boolean) {
        abandonRunningPlan()
        lastRescheduleMillis = clock.nowMillis()
        val placements =
            rules.placements.map { p ->
                RulePlacement(
                    TaskId(p.task), p.start, p.end, p.alternative?.let(::TaskId),
                    p.spans.map { AlternativeSpan(it.from, it.task?.let(::TaskId)) },
                )
            }
        Diagnostics.log("scheduler peers: adopting ${placements.size} runs from ${rules.from} (${rules.election} stage ${rules.stage})")
        progressivePlan = scope.launch {
            runPlan(
                SchedulerIntent.AdoptScheduleRules(clock.nowMillis(), placements, rules.cycle?.toModel(), rules.horizonMillis, keepHead),
            )
        }
    }

    /**
     * Where a run's act is computed: the instantaneous scheduler's (the first act's 10-s script, R86) on [planDispatcher],
     * the big scheduler's steps on [stepDispatcher].
     */
    private fun dispatcherFor(intent: SchedulerIntent): CoroutineDispatcher? =
        if (intent is SchedulerIntent.RefreshSchedule && intent.instant) planDispatcher else stepDispatcher

    /**
     * Run one of the two expensive plan intents ([SchedulerIntent.RefreshSchedule] /
     * [SchedulerIntent.ExtendSchedule]) on [planDispatcher] instead of on the caller's thread.
     *
     * Nothing about the RULE moves: this reduces the very same intent through the very same
     * [org.example.project.scheduler.state.SchedulerReducer], so there is still exactly one place that knows
     * what a re-plan is (CLAUDE.md *one rule, one funnel*). All that changes is the thread the fill burns its
     * 25–80 ms on, and — since it is now concurrent with the UI's own dispatches — the publish is a
     * compare-and-set (see [TaskSchedulerViewModel.dispatch]), so a keystroke landing mid-fill makes the plan
     * re-derive against that keystroke rather than reverting it.
     *
     * Only the engine's own triggers use it, through the progressive stages that await it: the reducer's
     * in-line re-plans (`ForceTaskSwitch`, `ForceTaskStart`, a sleep-schedule edit) are direct answers to a
     * press and must land in the state before the press returns.
     */
    private suspend fun runPlan(intent: SchedulerIntent, rebuild: () -> Boolean = { true }) {
        val dispatcher = planDispatcher
        if (dispatcher == null) vm.dispatchNow(intent) else withContext(dispatcher) {
            org.example.project.perf.InstantTrace.mark("plan dispatcher entered")
            vm.dispatchNow(intent)
            org.example.project.perf.InstantTrace.mark("plan dispatched")
            if (intent is SchedulerIntent.RefreshSchedule && intent.instant && intent.horizonCapMillis == intent.nowMillis + SchedulerDomain.FIRST_DEFINITIVE_MILLIS) {
                org.example.project.perf.InstantTrace.mark(org.example.project.perf.InstantTrace.TEN_SECONDS_PUBLISHED)
            }
        }
        // A set of rules the scheduler FOUND (a mode flip lays one already held, which is not a run of it).
        if (intent !is SchedulerIntent.SwitchTpMode && rebuild()) rebuildBreaksFromHistory()
    }

    /**
     * The stretches of "no screen" the line itself was covered for and has ended, in this process — the modes it was
     * in, which history holds beside what the devices observed ([rebuildBreaksFromHistory]). A device's lock the OS
     * log does not show (a peer, a scan that failed) is still a stretch the line lived through. In memory only: a
     * restart reads the observed history, not a mode a previous process deduced. Pruned to the evidence window.
     */
    private var lineStretches: List<TaskTimeRange> = emptyList()

    private fun noteLineStretch(
        before: org.example.project.scheduler.domain.BreakMachine.State?,
        after: org.example.project.scheduler.domain.BreakMachine.State?,
        now: Long,
    ) {
        val start = after?.lastStretchStart ?: return
        val end = after.lastStretchEnd ?: return
        if (before?.lastStretchStart == start && before.lastStretchEnd == end) return
        val floor = now - NO_SCREEN_EVIDENCE_LOOKBACK_MILLIS
        lineStretches = lineStretches.filter { it.endEpochMillis > floor } + TaskTimeRange(start, end)
    }

    /**
     * once a re-run of the scheduler has found its
     * set of rules, *"it removes everything deduced from the previous set of rules but not saved in history"* and the
     * line moves fast from where the run took its screenshot to the clock. The plan was found from the line the run
     * started at and published by compare-and-set; what the line carries of the three breaks is rebuilt here from
     * history — the banked and conducted breaks, the "no screen" observed and the stretches the line lived through
     * ([lineStretches]) — ([SchedulerDomain.rebuildScreenBreaksFromHistory]) and moved on to the clock at the next step, which the
     * rebuild arms at once. On the engine's own thread, the machine's one writer.
     */
    private fun rebuildBreaksFromHistory() {
        // The restrictive periods the rules are re-applied under: the drag is re-derived over them.
        val now = clock.nowMillis()
        // The line is brought to the clock under the bars it was armed with FIRST (2026-10-03). The machine does not
        // move while nothing is armed, so it may stand well behind the line; a bar the rebuild drops into the past
        // would then be entered where it stood — a break started in the past, its cue swallowed as stale — instead
        // of here, where the new set of rules made it due.
        nextBreakTriggerMillis = Long.MIN_VALUE
        advanceBreaks(now, machineMode(now))
        val inputs = breakInputsAt(now, machineMode(now))
        val chains = inputs.chains
        val record = _frozenBreaks.value ?: return
        val before = record.machine ?: return
        val state = vm.state.value
        val dynamic = state.panels.filter { it.conductedBreak }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
        val rebuilt =
            SchedulerDomain.rebuildScreenBreaksFromHistory(
                state.screenBreaks, record, _noScreenEvidence.value + lineStretches, chains, dynamic, inputs.specs,
            )
                ?: return
        if (rebuilt === record) return
        _frozenBreaks.value = rebuilt
        nextBreakTriggerMillis = Long.MIN_VALUE
        // …and the step it arms is taken NOW, by the cue sweep, which announces what it enters. Clearing the trigger
        // woke nothing: a look-away the rebuild made due waited for whatever woke the engine next — a panel edge 20 s
        // on, on account 3 (2026-10-03), the plan's gap for it already on the calendar.
        breakMachineRearmed.update { it + 1 }
        val after = rebuilt.machine
        if (after?.bars != before.bars) {
            // scripts/collect-diagnostics.bat: a bar history does not vouch for is the anomaly this exists to heal.
            Diagnostics.log(
                "screen breaks re-read from history (a new set of rules): " +
                    before.bars.keys.joinToString { label ->
                        "$label ${Diagnostics.formatInstant(before.bars.getValue(label))}" +
                            (after?.bars?.get(label)?.takeIf { it != before.bars[label] }?.let { " → ${Diagnostics.formatInstant(it)}" } ?: "")
                    },
            )
        }
    }

    /**
     * `side-dev/README.md` § *3 Dynamic Restrictive Period*: **the environment the three are placed over, as
     * this engine sees it right now** — the same three parts the reducer's fills are given
     * ([SchedulerDomain.dynamicPeriodBase]), so the instant the app ANNOUNCES a break at and the instant the
     * fill places one at are answers to one question.
     *
     * Asked without the live pause and the observed evidence — which is what these call sites did until
     * 2026-08-29 — the bars walk a timeline in which the user has been at the screen without interruption
     * since the placement origin, and a pose falls due inside the hour a real pause bars it in.
     */
    private fun breakEnvNow(
        state: SchedulerState,
        nowMillis: Long = clock.nowMillis(),
        untilMillis: Long = nowMillis + SchedulerDomain.NEXT_BREAK_SEARCH_MILLIS,
        mode: Int = machineMode(nowMillis),
    ) =
        SchedulerDomain.breakEnvironment(
            state = state,
            nowMillis = nowMillis,
            untilMillis = untilMillis,
            timeZone = tz,
            liveRest = SchedulerDomain.liveRestGap(_inactiveSince.value, _activeSince.value, nowMillis),
            noScreenEvidence = _noScreenEvidence.value,
            mode = mode,
            frozen = _frozenBreaks.value,
        )

    // The mismatch [guardPlanAtLine] last reported, so one mismatch is logged once, not at every tick.
    private var lastPlanMismatch: List<Any?>? = null

    /**
     * **The plan at the line, checked against the rules there** ([SchedulerDomain.planMismatchAtLine]) — reported,
     * and never answered with a re-plan.
     *
     * a schedule published as definitive stays the one
     * every later set of rules gives, and re-planning from the line whenever the plan and the breaks disagreed there
     * rewrote it (until 2026-09-29). The rules already say what happens in both cases, and they are applied where the
     * line is, in O(1):
     *  - **a task inside a break**: the break wins — the record is banked without it (`SchedulerReducer`'s record
     *    append leaves out every break refusing the task) and the calendar clips it ([SchedulerDomain.atLine]);
     *  - **an empty stretch where no break is left**: nobody runs there, which the requirements allow — schedulable time
     *    the rules leave to nobody.
     * The check survives as a diagnostic, because either answer means the plan was built around a placement the line
     * then moved (the chain rule, a period that changed), which is worth seeing in the timeline.
     */
    private fun guardPlanAtLine(now: Long) {
        if (progressivePlan?.isActive == true) return
        val state = vm.state.value
        // The plan is made for the plan class's mode ([planTpModeNow]), so it is checked in that one.
        val mode = planTpModeNow(now)
        val mismatch =
            SchedulerDomain.planMismatchAtLine(state, now, mode, breakEnvNow(state, now, now + 1, mode), tz) ?: run {
                lastPlanMismatch = null
                return
            }
        if (mismatch == lastPlanMismatch) return
        lastPlanMismatch = mismatch
        Diagnostics.log("plan at the line no longer matches the rules there (${mismatch.first()}): the rules apply, no re-plan")
    }

    /**
     * **the runtime interpreter** — the one thing that moves the
     * line over the set of rules, called by the advance tick, by the cue sweep at the instant it armed itself for, and
     * at every step of a journey.
     *
     * It holds a forward cursor on the task side ([RuleProgram.Cursor]) and the break machine on the other
     * ([advanceBreaks]); each compares the line with its next armed trigger and does nothing before it. At a trigger it
     * applies that one local transition: what ran is banked where a plan panel ends ([SchedulerIntent.AdvanceSchedule]),
     * a break is entered, dragged, grown or ended, a wind-down or a reminder is queued for the cue sweep. Nothing here
     * filters, sorts or searches the timeline; compiling the rules into the cursor is the scheduler's side, done when
     * the rules change.
     */
    private fun interpretTo(now: Long, bank: Boolean = false) {
        val state = vm.state.value
        val mode = machineMode(now)
        val breakEvents = advanceBreaks(now, mode)
        freezeSleepBehindLine(now, mode)
        bankAtScreenCrossing(now, mode)
        val cursor = ruleCursorFor(state, now)
        val crossed = cursor.moveTo(now)
        if (crossed.windDowns.isNotEmpty() || crossed.reminders.isNotEmpty() || crossed.notices.isNotEmpty()) {
            val floor = now - PENDING_CUE_REACH_MILLIS
            pendingWindDowns.removeAll { it < floor }
            pendingReminders.removeAll { it.startEpochMillis < floor }
            pendingNotices.removeAll { it.atMillis < floor }
            pendingWindDowns += crossed.windDowns
            pendingReminders += crossed.reminders
            pendingNotices += crossed.notices
        }
        // What ran is banked once a plan panel has ENDED, or when the rules changed (a new set may have dropped a task
        // from the tree) — never by scanning the plan at every tick. The cursor arms it; the advance tick banks it
        // ([bank]), so a record reaches the store (and the wire) on the tick's cadence however many instants the cue
        // sweep woke at in between.
        if (crossed.elapsed) elapsePending = true
        // A tree edit is a rule change too: a task that left the tree may not go on holding a panel (PRD §9), so what it
        // was running is cut and banked at the next tick.
        if (state.tasks !== tasksSeen) {
            tasksSeen = state.tasks
            elapsePending = true
        }
        if (bank && (elapsePending || programRecompiled)) {
            elapsePending = false
            programRecompiled = false
            vm.dispatchNow(SchedulerIntent.AdvanceSchedule(now))
        }
        if (breakEvents.isNotEmpty() || crossed.elapsed) guardPlanAtLine(now)
        // The break machine stepped (or its inputs were rebuilt): the dues the server judges a walk-away on are
        // told to it now. Cleared AFTER the publish, which reads the same inputs and may mark it again. Never inside a
        // JOURNEY (a wake, the catch-up of a stretch the app did not run in): the machine steps at every stride of
        // one, and the server is owed where the line LANDS, once, not a publish per stride.
        if (presenceDirty && sweepMode == null) {
            updatePresence()
            presenceDirty = false
        }
    }

    // The task side's compiled rules and the line's place in them ([interpretTo]).
    private var ruleCursor: RuleProgram.Cursor? = null
    private var programRecompiled = false

    // A plan panel has ended (or the tree changed) since the last banking: the advance tick banks it.
    private var elapsePending = false

    // The task map the last banking read: a new one is a tree edit ([interpretTo]).
    private var tasksSeen: Map<TaskId, org.example.project.scheduler.model.Task>? = null

    // The wind-down starts and reminder tags the cursor crossed that the cue sweep has not announced yet.
    private val pendingWindDowns = ArrayList<Long>()
    private val pendingReminders = ArrayList<org.example.project.scheduler.model.TaskPanel>()
    private val pendingNotices = ArrayList<RuleProgram.PeriodNotice>()

    /**
     * The cursor over [state]'s rules: the one held, or — when the scheduler has returned a new set of rules (a new
     * panel list) — the new set compiled, the cursor placed where the old one stood so nothing crossed in between is
     * lost or said twice.
     */
    private fun ruleCursorFor(state: SchedulerState, now: Long): RuleProgram.Cursor {
        val held = ruleCursor
        // The periods' notices are read off the per-kind settings too: a new lead is a new program, with no re-plan.
        if (held != null && held.program.source === state.panels && held.program.noticeSource?.styles === state.periodKindStyles) {
            return held
        }
        val fresh =
            RuleProgram.Cursor(RuleProgram.compile(state.panels, state.periodKindConfig), held?.atMillis?.coerceAtMost(now) ?: now)
        ruleCursor = fresh
        programRecompiled = true
        return fresh
    }

    /** The mode the break machine is moved in: the journey's, else the devices' (never the look-away hold, its own). */
    private fun machineMode(nowMillis: Long): Int = sweepMode ?: baseTpMode(nowMillis)

    /**
     * The break machine's compiled inputs at [now] ([BreakInputs]): the ones held while what they were built from is
     * unchanged, else built again — and a pause the devices observed that the machine had not seen yet raises its bars
     * (a history rewrite, [SchedulerDomain.absorbScreenBreakHistory]).
     */
    private fun breakInputsAt(now: Long, mode: Int): BreakInputs {
        val state = vm.state.value
        val evidence = _noScreenEvidence.value
        val held = breakInputs
        if (held != null && held.holdsFor(state, evidence, now)) return held
        val env =
            SchedulerDomain.breakEnvironment(
                state, now, now + BREAK_INPUTS_REACH_MILLIS, tz,
                noScreenEvidence = evidence, mode = mode, frozen = _frozenBreaks.value, tasks = emptyList(),
            )
        val inputs =
            BreakInputs(
                state.panels, state.tasks, state.sleep, state.periodKindStyles, state.periodCombinations, state.screenBreaks, evidence,
                env.periods,
                org.example.project.scheduler.domain.BreakMachine.chainsOf(env.periods),
                SchedulerDomain.dynamicPeriodSpecs(state.screenBreaks, env.periods),
                now + BREAK_INPUTS_REACH_MILLIS / 2,
            )
        breakInputs = inputs
        // The server is owed the breaks' dues when what the breaks are PLACED BY changed (the periods, the breaks'
        // own configuration, what the devices observed, the blocks the USER placed that refuse a break) — not each time
        // the plan's own task panels were rewritten: the break machine reads no task the plan laid (only the user's
        // blocks, as marker periods, [SchedulerDomain.breakRefusals]), and the scheduler runs from scratch at every change of its input
        // which must not be a request per run
        // (`docs/invariants/server-quota.md`).
        if (held == null || held.periods != inputs.periods || held.specs != inputs.specs || held.evidence !== evidence) {
            presenceDirty = true
        }
        nextBreakTriggerMillis = Long.MIN_VALUE
        if (held == null || held.evidence !== evidence) absorbBreakHistory(inputs.chains, inputs.specs)
        return inputs
    }

    /**
     * A history rewrite ([SchedulerDomain.absorbScreenBreakHistory]): the stretches of "no screen" the devices observed
     * behind the machine the line carries raise its bars, where it stands, and its next trigger is armed again.
     */
    private fun absorbBreakHistory(chains: List<DynamicPeriods.Span>, specs: List<DynamicPeriods.Spec>) {
        val record = _frozenBreaks.value ?: return
        val at = record.machine?.atMillis ?: return
        val absorbed =
            SchedulerDomain.absorbScreenBreakHistory(
                vm.state.value.screenBreaks, record, _noScreenEvidence.value.filter { it.endEpochMillis <= at }, chains, specs = specs,
            )
        if (absorbed != record) {
            _frozenBreaks.value = absorbed
            nextBreakTriggerMillis = Long.MIN_VALUE
        }
    }

    /**
     * **move the break machine the line
     * carries to [now], in [mode]** ([SchedulerDomain.stepScreenBreaks]) — the one writer of [_frozenBreaks]. Before
     * the machine's next armed trigger, with the mode unchanged, it moves nothing: one comparison. At a trigger (or a
     * mode edge, or a history rewrite) the machine applies the transitions due, banks the breaks the line entered, and
     * arms the next trigger. The transitions are queued for the cue sweep with the mode they happened in.
     */
    private fun advanceBreaks(now: Long, mode: Int): List<org.example.project.scheduler.domain.BreakMachine.Event> {
        val inputs = breakInputsAt(now, mode)
        val record = _frozenBreaks.value
        val machine = record?.machine
        if (machine != null && machine.baseMode == mode && record.continuesAt(now) && now < nextBreakTriggerMillis) {
            // Nothing armed before the line: only where the line is is written, on the persistence cadence.
            persistFront(record, now)
            return emptyList()
        }
        val step = SchedulerDomain.stepScreenBreaks(vm.state.value.screenBreaks, record, now, inputs.periods, mode, inputs.chains)
        commitBreakStep(record, step, now)
        nextBreakTriggerMillis =
            step.record.machine?.let {
                org.example.project.scheduler.domain.BreakMachine.nextEventMillis(it, inputs.chains, inputs.specs)
            } ?: Long.MAX_VALUE
        return step.events
    }

    /**
     * PRD §15 **"Look away now"**: the conducted 20 s break starts on the machine the line carries
     * ([SchedulerDomain.conductScreenBreak]) — a look-away falling due while it runs joins it rather than being laid
     * over it, and it bars the next one for twenty minutes.
     */
    private fun conductBreak(now: Long) {
        val mode = machineMode(now)
        val inputs = breakInputsAt(now, mode)
        val record = _frozenBreaks.value
        val step = SchedulerDomain.conductScreenBreak(vm.state.value.screenBreaks, record, now, inputs.periods, mode)
        commitBreakStep(record, step, now)
        nextBreakTriggerMillis =
            step.record.machine?.let {
                org.example.project.scheduler.domain.BreakMachine.nextEventMillis(it, inputs.chains, inputs.specs)
            } ?: Long.MAX_VALUE
    }

    /** A step of the break machine made the record: published, persisted, and its transitions queued for the cues. */
    private fun commitBreakStep(
        previous: org.example.project.scheduler.domain.FrozenScreenBreaks?,
        step: SchedulerDomain.BreakStep,
        now: Long,
    ) {
        presenceDirty = true
        if (step.events.isNotEmpty()) {
            val floor = now - PENDING_CUE_REACH_MILLIS
            pendingBreakCues.removeAll { it.first.atMillis < floor }
            step.events.forEachIndexed { i, e ->
                val mode = if (i < step.switchIndex) step.advancedMode else step.switchedMode
                pendingBreakCues += e to mode
                // scripts/collect-diagnostics.bat: every transition of the break machine, once — where a break was
                // entered, grown, ended, removed or owed, and in which mode — so a cue can be traced to its cause.
                Diagnostics.log("screen break: ${breakEventLabel(e)} (mode $mode)")
            }
        }
        noteLineStretch(previous?.machine, step.record.machine, now)
        if (step.record == previous) return
        _frozenBreaks.value = step.record
        if (step.removed.isNotEmpty()) {
            Diagnostics.log(
                "screen-break history: removed ${step.removed.joinToString { "${it.label} @${Diagnostics.formatInstant(it.startMillis)}" }} " +
                    "(the line is in mode 1 inside it)",
            )
        }
        val pruneBefore = now - SchedulerDomain.SCREEN_BREAK_HISTORY_RETENTION_MILLIS
        // A banked or removed break, or a new machine state, is written at once: a restart continues from it.
        if (step.added.isEmpty() && step.removed.isEmpty() && step.record.machine == previous?.machine) {
            persistFront(step.record, now)
            return
        }
        lastFrozenPersistRealMillis = SystemAppClock.nowMillis()
        runCatching {
            frozenBreakStore?.saveFrozenScreenBreaks(
                step.added, step.record.untilMillis, step.record.lineMillis, pruneBefore, step.removed, step.record.machine,
            )
        }.onFailure { Diagnostics.log("screen-break history: could not persist (${it.message})") }
    }

    private fun breakEventLabel(e: org.example.project.scheduler.domain.BreakMachine.Event): String =
        when (e) {
            is org.example.project.scheduler.domain.BreakMachine.Event.Started ->
                "${e.label} entered ${Diagnostics.formatInstant(e.startMillis)}–${Diagnostics.formatInstant(e.endMillis)}" +
                    if (e.conducted) " (conducted)" else ""
            is org.example.project.scheduler.domain.BreakMachine.Event.Ended -> "${e.label} ended ${Diagnostics.formatInstant(e.endMillis)}"
            is org.example.project.scheduler.domain.BreakMachine.Event.Owed ->
                "${e.label} due ${Diagnostics.formatInstant(e.dueMillis)}, held at the line (a device in use)"
        }

    /**
     * Where the line is — the front the record answers up to, and what a restart reads to know how long nothing ran —
     * written every [FROZEN_LINE_PERSIST_MILLIS] of REAL time: a write per tick would buy nothing but disk traffic.
     */
    private fun persistFront(record: org.example.project.scheduler.domain.FrozenScreenBreaks, now: Long) {
        val realNow = SystemAppClock.nowMillis()
        if (realNow - lastFrozenPersistRealMillis < FROZEN_LINE_PERSIST_MILLIS || now <= record.untilMillis) return
        lastFrozenPersistRealMillis = realNow
        val moved = record.copy(untilMillis = now, lineMillis = maxOf(now, record.lineMillis))
        _frozenBreaks.value = moved
        runCatching {
            frozenBreakStore?.saveFrozenScreenBreaks(
                emptyList(), moved.untilMillis, moved.lineMillis, now - SchedulerDomain.SCREEN_BREAK_HISTORY_RETENTION_MILLIS,
                emptyList(), moved.machine,
            )
        }.onFailure { Diagnostics.log("screen-break history: could not persist (${it.message})") }
    }

    // The real instant the banked record was last written ([commitBreakStep], [persistFront]).
    private var lastFrozenPersistRealMillis = Long.MIN_VALUE

    /**
     * direct consequence: a stretch nothing ran in is
     * WALKED, not jumped — *"it is similar to a case where no CPU were available during this period"*. A device sleep
     * is detected by the tick loop; an app that was not RUNNING at all is detected here, before anything is launched
     * that could bank — otherwise the first advance banked the whole of the old plan as work done while nothing ran
     * (seven hours of it on account 3, 2026-09-27, with the breaks drawn over it).
     *
     * Where the line last was is the latest of what this device persisted while it ran: the banked record's line, the
     * end of its own last active session, the end of the last work recorded (any recorded work was banked by a line
     * that had passed it). Returns `(lastLine, now)`, or null when there is nothing to walk.
     */
    private fun notRunningGap(): Pair<Long, Long>? {
        val now = clock.nowMillis()
        val state = vm.state.value
        val recorded = state.tasks.values.maxOfOrNull { t -> t.record.maxOfOrNull { it.endEpochMillis } ?: Long.MIN_VALUE }
        val ownDevice = activeSessionDeviceId
        val session =
            runCatching { activeSessionStore?.loadActiveSessions() }.getOrNull()
                ?.filter { it.deviceId == ownDevice }?.maxOfOrNull { it.endMillis }
        val lastLine =
            listOfNotNull(_frozenBreaks.value?.lineMillis, session, recorded?.takeIf { it != Long.MIN_VALUE })
                .filter { it <= now }.maxOrNull() ?: return null
        if (now - lastLine <= DEVICE_SLEEP_THRESHOLD_MILLIS) return null
        return lastLine to now
    }

    /**
     * Walk the line over `[lastLine, now]`, the stretch the app did not run in, **in the mode the devices were in**.
     *
     * The app not running is not the device asleep: closed while the computer stayed unlocked, the user was at a
     * screen the whole time, and requirements § *$now line$ 3 modes* make that mode 1 — no "no screen" period, so
     * no rest either. Walking it in mode 2 (as a wake from device sleep is) counted the whole stretch as "no screen",
     * which barred the 5-min break for the hour after every restart (account 3, 2026-09-30: closed 15:52–16:29 at an
     * unlocked computer, next 5-min break 17:29:49 instead of dragged by the line). So the OS is asked what it
     * recorded for this device over the stretch ([lockedIntervalsQuery], the same history the no-screen evidence
     * reads): the unlocked parts are walked in mode 1, the rest in mode 2, and mode 3 where this device recorded an
     * "I'm away" (the server is not asked, since nothing may be banked while it answers). A log that cannot be read
     * in [CATCH_UP_LOCK_QUERY_MILLIS] says nothing, and the whole stretch is walked in mode 2 as before.
     */
    private suspend fun catchUpAfterNotRunning(lastLine: Long, now: Long) {
        val query = scope.async(Dispatchers.Default) { runCatching { lockedIntervalsQuery(lastLine, now) }.getOrNull() }
        val locked = withTimeoutOrNull(CATCH_UP_LOCK_QUERY_MILLIS) { query.await() }
        val atScreen =
            if (locked == null) emptyList()
            else SchedulerDomain.subtractRegions(
                listOf(TaskTimeRange(lastLine, now)),
                SchedulerDomain.mergeOccupied(locked.map { TaskTimeRange(it.startMillis, it.endMillis) }),
            )
        Diagnostics.log(
            "the app was not running for ${(now - lastLine) / 60_000}min (${Diagnostics.formatInstant(lastLine)}): " +
                "walking the line there" +
                when {
                    locked == null -> " (lock history unavailable: all of it in mode 2)"
                    atScreen.isEmpty() -> " (the device was locked or asleep throughout: mode 2)"
                    else -> ", in mode 1 where the device was unlocked: ${Diagnostics.formatRanges(atScreen)}"
                },
        )
        val away = _declaredAwaySpans.value.filter { it.endEpochMillis > lastLine && it.startEpochMillis < now }
        reportTimeGap(lastLine, now, away, atScreen)
    }

    /**
     * `side-dev/README.md` § *$t_p$ 3 modes*: **the mode the now-line is in, right now** — the one reading,
     * shared by the reducer's fills ([SchedulerReducer.tpMode]) and by the display (`App.kt` asks
     * [SchedulerDomain.anyDeviceUnlockedAt] over the same flows, with the same "I'm away" flag).
     */
    fun tpModeNow(nowMillis: Long = clock.nowMillis()): Int =
        // A JOURNEY is walked in the mode the journey is in, not in the mode the arrival is in ([sweepMode]).
        // Without this the wake from a device sleep would sweep the whole night in mode 1 — the machine is
        // unlocked again by the time anything asks — which is the one mode the README says it is not.
        sweepMode ?: liveTpMode(nowMillis)

    /** The mode with no journey in progress: the devices' report, held in mode 3 inside a look-away it entered. */
    private fun liveTpMode(nowMillis: Long = clock.nowMillis()): Int =
        // The devices' mode ([baseTpMode]: this device's own away flag OR the account's — the `or` is not redundancy,
        // the button must take effect at the press even offline), held in mode 3 inside a 20 s break it entered.
        SchedulerDomain.effectiveTpMode(_frozenBreaks.value, baseTpMode(nowMillis), nowMillis)

    /**
     * The mode as the DEVICES report it: no journey, no look-away hold.
     *
     * read at every move of the line, so it is not re-derived from
     * the pause history each time — for the same inputs the answer only changes once, at the instant an open pause
     * begins; it is recomputed when an input changes (an edge the platform announces) or the line passes that instant.
     */
    private fun baseTpMode(nowMillis: Long): Int {
        val gaps = _inactivityGaps.value
        val inactive = _inactiveSince.value
        val active = _activeSince.value
        val away = _userAway.value || _accountAway.value
        val held = baseModeCache
        if (held != null && held.gaps === gaps && held.inactive == inactive && held.active == active && held.away == away &&
            nowMillis > held.stableAfterMillis
        ) {
            return held.mode
        }
        val mode = SchedulerDomain.tpMode(SchedulerDomain.anyDeviceUnlockedAt(gaps, inactive, active, nowMillis), awayDeclared = away)
        // The answer can only change where the line crosses an edge the inputs hold: a pause's end (a derived one ends
        // where it was derived), the start of the open one, the instant activity resumed.
        val lastEdge =
            maxOf(
                gaps.maxOfOrNull { it.endEpochMillis } ?: Long.MIN_VALUE,
                inactive ?: Long.MIN_VALUE,
                active ?: Long.MIN_VALUE,
            )
        baseModeCache = BaseModeCache(gaps, inactive, active, away, mode, lastEdge.takeIf { it >= nowMillis } ?: Long.MIN_VALUE)
        return mode
    }

    /**
     * **The mode the devices report, as it is now** — re-read on the clock at every change of what it is read from
     * (a derive, a session opened or finalized, the "I'm away" buttons). The one reading the plan's flips
     * ([launchTpModeReschedule]) and the calendar share: the calendar used to re-derive it at its own display instant,
     * which is resampled only at the calendar's next boundary — minutes behind the clock — so a derive whose last pause
     * ended at a session opened just after launch read as "every device locked" (mode 2) until the display caught up,
     * and the calendar drew no screen break at all (anomaly 2026-11-30).
     */
    val devicesTpMode: Flow<Int> by lazy {
        combine(_inactivityGaps, _inactiveSince, _activeSince, _userAway, _accountAway) { gaps, inactive, active, away, accountAway ->
            SchedulerDomain.tpMode(
                SchedulerDomain.anyDeviceUnlockedAt(gaps, inactive, active, clock.nowMillis()),
                awayDeclared = away || accountAway,
            )
        }.distinctUntilChanged()
    }

    /** [devicesTpMode]'s current value, for a collector's first frame. */
    fun devicesTpModeNow(): Int =
        SchedulerDomain.tpMode(
            SchedulerDomain.anyDeviceUnlockedAt(_inactivityGaps.value, _inactiveSince.value, _activeSince.value, clock.nowMillis()),
            awayDeclared = _userAway.value || _accountAway.value,
        )

    private class BaseModeCache(
        val gaps: List<TaskTimeRange>,
        val inactive: Long?,
        val active: Long?,
        val away: Boolean,
        val mode: Int,
        /** The answer holds for every line past this instant (the start of an open pause not yet reached). */
        val stableAfterMillis: Long,
    )

    private var baseModeCache: BaseModeCache? = null

    /**
     * The mode the PLAN is made for: [tpModeNow] without the look-away hold. The at-screen rules already hold the
     * whole of *"enters the look-away in mode 1, is in mode 3 for its twenty seconds, then back in mode 1"* — the
     * look-away is one of their breaks, crossed by the line — so the hold is not a flip to the other mode class, and
     * laying the away class's plan for twenty seconds every twenty minutes would be the rules answering a question
     * they already answered.
     */
    fun planTpModeNow(nowMillis: Long = clock.nowMillis()): Int =
        // …and without mode 3 at all (user rule 2026-10-08, [SchedulerDomain.planModeAfter]): a line in mode 3 goes on
        // under the plan in force, so the plan's mode is the last of modes 1 and 2 the line was in.
        SchedulerDomain.planModeAfter(heldPlanMode, sweepMode ?: baseTpMode(nowMillis))

    // The mode the plan in force is for — modes 1 and 2 only ([SchedulerDomain.planModeAfter]): written where the line
    // changes mode (the live flow below, each step of a journey), never read off the clock. At a screen until the
    // first mode is known, which is what a launch into mode 3 keeps.
    private var heldPlanMode: Int = DynamicPeriods.MODE_AT_SCREEN
    private var planModeKnown = false
    private var planFlipPending = false

    /**
     * A **mode flip re-plans**, because the mode is part of the environment the three dynamic periods are
     * placed against — where they sit relative to the line is a function of it.
     *
     * This is not "time passing re-plans" (CLAUDE.md's rule): the flip is an EDGE the platform announces — a
     * lock, an unlock, the "I'm away" button — reaching this engine through the same session advance that
     * moves [_inactiveSince] / [_activeSince]. Nothing polls, and a mode that does not change costs nothing.
     * It goes through [requestReschedule] like every other re-plan rather than dispatching its own
     * `RefreshSchedule`, so the staleness bound is re-armed with it. It cannot live in
     * [SchedulerDomain.schedulingSignature] instead: the mode is not in `SchedulerState` — it is a fact about
     * the devices, not about the account's data — which is also why it is not synced.
     */
    private fun launchTpModeReschedule() = scope.launch {
        devicesTpMode
            .distinctUntilChanged()
            // The first emission is the mode the app started in, which the start-up fill already used — but it
            // still has to be RECORDED, or an app that starts up already in mode 3 opens no span for it.
            .onEach {
                // The plan's own mode, and whether this change is a flip of its class: mode 3 is neither.
                val after = SchedulerDomain.planModeAfter(heldPlanMode, it)
                planFlipPending = planModeKnown && SchedulerDomain.tpModeFlipChangesPlan(heldPlanMode, after)
                heldPlanMode = after
                planModeKnown = true
                noteTpMode(it)
                // a mode switch is a trigger of its own — the break
                // machine switches at the edge, not at the next tick.
                advanceBreaks(clock.nowMillis(), sweepMode ?: it)
            }
            .runningFold(null as Pair<Int?, Int>?) { last, mode -> last?.second to mode }
            .filterNotNull()
            .drop(1)
            .collect { (from, mode) ->
                Diagnostics.log("t_p mode is now $mode (${tpModeReason(mode)})")
                // Only an arrival in mode 1 or 2 under the other's plan changes it: a switch to mode 3 changes nothing
                // (user rule 2026-10-08), and so does coming back from it into the mode the plan is for.
                if (from == null || !planFlipPending) return@collect
                switchTpModePlan(mode)
            }
    }

    /**
     * the rules are parameterized by the mode, so the plan for
     * the class the line is in NOW applies from the flip — at once, on this device. It is not a rule change: no
     * election (whose deadline would leave the old mode's plan standing for seconds), no debounce.
     *
     * The rules' answer for a path of modes the plan was not made for is the instant schedule's policy from the line
     * (user rule 2026-11-18, [SchedulerIntent.SwitchTpMode]): the flip LAYS it — re-planning here rewrote a schedule
     * already published as definitive with a search whose answer depends on the time it is given.
     */
    private fun switchTpModePlan(mode: Int) {
        val now = clock.nowMillis()
        if (!vm.state.value.automaticSchedule) {
            requestReschedule(now, local = true)
            return
        }
        lastRescheduleMillis = now
        scope.launch { runPlan(SchedulerIntent.SwitchTpMode(now)) }
        armFlipReplan(mode)
    }

    /** The wait after a flip before the big scheduler runs again ([armFlipReplan]); null when none is armed. */
    private var flipReplan: Job? = null

    /**
     * `docs/scheduler_score.md` § *After a mode flip*: the policy a flip laid is the instant scheduler's answer, so the
     * generated script asks the big scheduler for a searched plan again after [SchedulerDomain.flipReplanDelayMillis]
     * — a re-plan through the coordinator, so only the device the account elects spends its `q` on it. The FIRST flip
     * since the last run arms the wait and later flips do not push it back: a line flapping between the classes still
     * gets its run. Any re-plan from scratch that starts meanwhile answers it ([dispatchProgressivePlan] disarms it).
     */
    private fun armFlipReplan(mode: Int) {
        if (flipReplan?.isActive == true) return
        val now = clock.nowMillis()
        // R94: how long the mode flipped into usually lasts, from the account's own transitions ([ModeProbability]).
        val usual = org.example.project.scheduler.domain.ModeProbability.usualLengthMillis(_noScreenEvidence.value, now, mode)
        val due = SchedulerDomain.flipReplanDueMillis(now, vm.state.value.planQ(), lastRunEndedAtMillis, lastRunWorkMillis, usual)
        flipReplan = scope.launch {
            while (clock.nowMillis() < due) sleepUntil(due)
            flipReplan = null
            Diagnostics.log("big scheduler runs again after a mode flip")
            requestReschedule()
        }
    }

    private fun tpModeReason(mode: Int): String =
        when (mode) {
            DynamicPeriods.MODE_AT_SCREEN -> "a device is unlocked"
            DynamicPeriods.MODE_ON_BREAK -> "no device unlocked and away declared: a break is being taken"
            else -> "no device unlocked"
        }

    /**
     * **this device's own record of when it was in
     * mode 3** ([mode3Spans]), so a journey it has to walk later knows which of its stretches were.
     *
     * It records only; nothing is published from here. The account's mode-3 history is the SERVER's, opened and
     * closed by the away flag and the presence beats it is derived from ([publishAway]) rather than by any
     * device's opinion of the mode — which is what keeps two devices from writing two different episodes for
     * one away spell.
     */
    private fun noteTpMode(mode: Int) {
        val now = clock.nowMillis()
        val wasInMode3 = mode3Since
        if (mode == DynamicPeriods.MODE_ON_BREAK) {
            if (wasInMode3 == null) mode3Since = now
        } else if (wasInMode3 != null) {
            mode3Since = null
            if (now > wasInMode3) mode3Spans = pruneAwaySpans(mode3Spans + TaskTimeRange(wasInMode3, now))
        }
    }

    /**
     * PRD §8: **keep this device's record of when its
     * "I'm away" button was on** ([_declaredAwaySpans]), so the calendar layer can hatch it.
     *
     * The same shape as [noteTpMode] beside it and deliberately NOT the same fact: that one records the
     * ACCOUNT's mode, this one this DEVICE's button. A layer is per device kind — an away press on the
     * computer says nothing about the phone — and the button is what the OS cannot see, so this is the only
     * source there is for it. The two edges are the only writers of [_userAway] ([setUserAway] and the unlock
     * that clears it), and both call this.
     */
    private fun noteAwayEdge(away: Boolean) {
        // The declaration is part of the no-screen evidence, so the evidence is read again.
        noteScreenEdge()
        val now = clock.nowMillis()
        val since = _declaredAwaySince.value
        if (away) {
            if (since == null) {
                _declaredAwaySince.value = now
                // Open the row at the press, so the episode is on disk before any beat has run.
                persistAwaySpan(now, now)
            }
        } else if (since != null) {
            _declaredAwaySince.value = null
            if (now > since) {
                _declaredAwaySpans.value = pruneAwaySpans(_declaredAwaySpans.value + TaskTimeRange(since, now))
                // Close the SAME row (it is keyed by its start) at the real end, then age out what has left
                // the window - the one place this table is pruned, because it is the one place it grows.
                persistAwaySpan(since, now)
                runCatching {
                    declaredAwayStore?.pruneDeclaredAwaySpans(now - NO_SCREEN_EVIDENCE_LOOKBACK_MILLIS)
                }
            }
        }
    }

    /**
     * PRD §8/§15: this device's "I'm away" episodes as the store has them - the seed for
     * [_declaredAwaySpans] at construction, which is what makes a declaration survive a restart.
     *
     * A row the store still holds OPEN (the app was killed while the button was on) comes back as a CLOSED
     * span ending at its last beat, exactly like a live `device_active_session` row: the stretch the user
     * declared is a fact whatever became of the process, while how much longer it ran past the last thing
     * the app saw is not knowable. The BUTTON is deliberately not restored with it - it is a live
     * declaration, and a restarted app that re-asserted it would be claiming an absence it cannot see the
     * end of (only a lock->unlock edge clears the flag, and a machine left unlocked never produces one).
     */
    private fun loadPersistedAwaySpans(): List<TaskTimeRange> {
        val floor = clock.nowMillis() - NO_SCREEN_EVIDENCE_LOOKBACK_MILLIS
        val stored = runCatching { declaredAwayStore?.loadDeclaredAwaySpans() }.getOrNull() ?: return emptyList()
        return stored
            .filter { it.endMillis > it.startMillis && it.endMillis > floor }
            .map { TaskTimeRange(it.startMillis, it.endMillis) }
    }

    /**
     * Write one episode through, keyed by its START - so opening it, every extension of it and its close
     * are all the same row. Best-effort: a store without the capability, or a failing one, simply leaves
     * this device where it was before the table existed.
     */
    private fun persistAwaySpan(startMillis: Long, endMillis: Long) {
        val store = declaredAwayStore ?: return
        runCatching {
            store.saveDeclaredAwaySpan(DeclaredAwaySpanRecord(startMillis, maxOf(startMillis, endMillis)))
        }
    }

    /** The same window the no-screen evidence answers over, so neither record grows without bound. */
    private fun pruneAwaySpans(spans: List<TaskTimeRange>): List<TaskTimeRange> {
        val floor = clock.nowMillis() - NO_SCREEN_EVIDENCE_LOOKBACK_MILLIS
        return spans.filter { it.endEpochMillis > floor }
    }

    /**
     * `side-dev/README.md` § *Progressive Calculation*, direct consequence: **which stretches of a journey are
     * walked in mode 3 rather than mode 2.**
     *
     * *"When the app wakes up, it asks the server for any changes. If there was a period of $now line$ mode 3,
     * then the fast forward move of the $now line$ ... will get in mode 3 at those periods, instead of always
     * mode 2."* So the answer is the union of two records and neither alone will do: this device's own
     * ([mode3Spans]) covers a journey the clock made while the app was running (a debug time leap), and the
     * SERVER's covers the one case a local record cannot — the app was asleep or dead for the whole episode,
     * which is precisely the journey a wake has to walk.
     *
     * Best-effort and time-bounded: a wake must not wait on the network to move its own line, so a server that
     * is slow, unreachable or signed out simply leaves the journey in mode 2, exactly as it was before.
     */
    private suspend fun awaySpansFor(fromMillis: Long, toMillis: Long): List<TaskTimeRange> {
        val open = mode3Since?.let { listOf(TaskTimeRange(it, maxOf(it, toMillis))) } ?: emptyList()
        val local = mode3Spans + open
        val remote =
            pauseCue?.let { gateway ->
                withTimeoutOrNull(AWAY_SPAN_FETCH_TIMEOUT_MILLIS) {
                    runCatching { gateway.fetchAwaySpans(fromMillis, toMillis) }
                        .onFailure { Diagnostics.log("mode-3 spans NOT fetched: ${it.message}") }
                        .getOrNull()
                }
            } ?: emptyList()
        val clipped =
            (local + remote)
                .map { TaskTimeRange(maxOf(it.startEpochMillis, fromMillis), minOf(it.endEpochMillis, toMillis)) }
                .filter { it.endEpochMillis > it.startEpochMillis }
        if (clipped.isEmpty()) return emptyList()
        val merged = mutableListOf<TaskTimeRange>()
        for (span in clipped.sortedBy { it.startEpochMillis }) {
            val last = merged.lastOrNull()
            if (last != null && span.startEpochMillis <= last.endEpochMillis) {
                merged[merged.lastIndex] =
                    TaskTimeRange(last.startEpochMillis, maxOf(last.endEpochMillis, span.endEpochMillis))
            } else {
                merged += span
            }
        }
        return merged
    }

    /**
     * PRD §9/§12: read the stretches the devices say nobody was at a screen for over `[since, until]`.
     *
     * Only THIS device can be asked — there is no channel carrying a peer's lock history — so the other kind
     * passes `null`, which [SchedulerDomain.observedNoScreenRegions] reads as assumed-LOCKED throughout, the
     * same default the calendar layers use. On a phone-less account that makes the intersection exactly this
     * computer's own locked spans.
     *
     * The user's own **"I'm away"** stretches ([SchedulerDomain.declaredAwayRegions]) join this device's
     * history: the machine stays unlocked while the button is on, so the OS log will never show what the user
     * has already said. It is the same answer read from the two ends, and `App.kt` hands the identical
     * regions to the layers — one record, so the hatch and the bank cannot disagree about it.
     */
    private suspend fun readNoScreenEvidence(since: Long, until: Long): List<TaskTimeRange> {
        val own = SchedulerDomain.layerForDeviceKind(currentDeviceKind())
        val away =
            SchedulerDomain.declaredAwayRegions(
                _declaredAwaySpans.value, _declaredAwaySince.value, clock.nowMillis(),
            )
        // A query that FAILED is not evidence. `null` means "assumed locked throughout" to
        // [SchedulerDomain.observedNoScreenRegions] — the right default for the CALENDAR, where hatching a
        // stretch nobody can vouch for is honest — but the exact opposite of what the record bank needs: one
        // PowerShell hiccup or a 20 s timeout would blanket the whole window as no-screen, suppress every
        // record and grey out the day. So the OWN scan must SUCCEED to say anything at all; when it does not,
        // the engine reports no evidence and banking behaves exactly as it did before this channel existed.
        //
        // The PEER's null keeps its assumed-locked meaning: that is the spec (a device nobody can ask was not
        // in use), and it is what makes a phone-less account turn on the computer's own history. The asymmetry
        // is deliberate — silence about a device we CANNOT reach is a rule, silence from the one we CAN reach
        // is a failure.
        //
        // ADR 0009 / ADR 0002: the read spawns a PowerShell process and waits up to 20 s for it, so it must
        // never run on the caller's dispatcher — blocking the engine scope stalls the advance tick and every
        // cue/boundary sweep behind it. `App.kt` hands its own layer scan off the same way.
        val locked =
            withContext(Dispatchers.Default) {
                runCatching { lockedIntervalsQuery(since, until) }
                    .getOrNull()
                    ?.map { TaskTimeRange(it.startMillis, it.endMillis) }
            }
        // A failed scan still says nothing (`emptyList()` on the own side ⇒ an empty intersection), but it no
        // longer silences the DECLARATION beside it: the button is the user's own statement, not a query that
        // may time out, so it holds whether or not the log could be read.
        ownLockScan = locked?.let { Triple(since, until, it) }
        if (locked == null && away.isEmpty()) return emptyList()
        val ownLocked = locked ?: emptyList()
        val isComputer = own == SchedulerDomain.ActivityLayer.NoComputerUnlocked
        return SchedulerDomain.observedNoScreenRegions(
            computerLocked = if (isComputer) ownLocked else null,
            phoneLocked = if (isComputer) null else ownLocked,
            sinceMillis = since,
            untilMillis = until,
            computerAway = if (isComputer) away else emptyList(),
            phoneAway = if (isComputer) emptyList() else away,
            config = vm.state.value.periodKindConfig,
        )
    }

    /**
     * PRD §9/§12: keep [_noScreenEvidence] fresh — the OS lock/standby history of every device kind that can be
     * asked, intersected into the stretches nobody was at a screen for.
     *
     * Only THIS device can be asked (there is no channel carrying a peer's lock history), so the other kind
     * passes `null`, which [SchedulerDomain.observedNoScreenRegions] reads as assumed-LOCKED throughout — the
     * same default the calendar layers use. On a phone-less account that makes the intersection exactly this
     * computer's own locked spans, which is the case that surfaced the bug.
     *
     * ADR 0009: the read costs a process launch, so it runs off the tick entirely, over a bounded
     * [NO_SCREEN_EVIDENCE_LOOKBACK_MILLIS] window, on the engine's own scope — **and only when there can be
     * something new to read** ([screenEdges]: the launch, a lock, an unlock, a wake, an "I'm away" press). It
     * ran every ten minutes until 2026-10-02, which between two such edges re-read a history that had not
     * changed. Edges that arrive during a read are answered by one more read after it (a [StateFlow] conflates). A scan that fails leaves the previous answer standing rather than reverting to
     * "nothing observed", so a transient query failure cannot silently re-enable banking over a sleeping
     * machine.
     */
    private fun launchNoScreenEvidenceScan() = scope.launch {
        _screenEdges.collect {
            val now = clock.nowMillis()
            val since = now - NO_SCREEN_EVIDENCE_LOOKBACK_MILLIS
            val observed = readNoScreenEvidence(since, now)
            if (observed != scannedNoScreen) {
                scannedNoScreen = observed
                // Published as the union with what the line SWEPT in mode 2 — a scan that cannot see a
                // stretch (an unsupported host, a query that came back empty) must not un-say the mode.
                publishNoScreenEvidence()
                // scripts/collect-diagnostics.bat: this is what the record bank actually applied, so an
                // anomaly in a banked past panel is an anomaly in THIS answer. Logged only on change.
                Diagnostics.log(
                    "no-screen evidence: ${observed.size} span(s), " +
                        "${observed.sumOf { it.endEpochMillis - it.startEpochMillis } / 60_000}min " +
                        "over the last ${NO_SCREEN_EVIDENCE_LOOKBACK_MILLIS / 3_600_000}h",
                )
            }
        }
    }

    // PRD §9 calculation event #1 (the line moving on / the calendar showing further): extend the plan as
    // `now` reaches [SchedulerDomain.horizonRefillDueMillis] — the instant the materialized schedule falls more than
    // an hour short of $t_goal$ (`now + 168 h`). A fill reaches the goal, so this fires about once per hour of the
    // line. The margin (and the rate floor below) exist because this loop feeds itself: the refill rewrites the
    // very `panels` it watches.
    //
    // § *Rule Structure*: **it sleeps until the instant it is armed for.** It used to wake every 30 s to ask
    // whether the due instant had come — but the due instant is a number the plan already holds, and so is the one
    // other thing that can move it, the fill in flight finishing.
    private fun launchHorizonReschedule() = scope.launch {
        // Last instant a refill was dispatched, kept OUTSIDE `collectLatest` so it survives the restart the
        // refill itself causes — it is what floors the refill rate (below).
        var lastRefillMillis: Long? = null
        // The refill rate's floor; finer while accelerated (re-checked each pass — the speed changes at runtime).
        fun pollInterval(): Long = if (timeAccelerated()) ADVANCE_TICK_MILLIS_ACCEL else ADVANCE_TICK_MILLIS_PROD
        vm.state.map { it.panels }.distinctUntilChanged().collectLatest { panels ->
            while (true) {
                val now = clock.nowMillis()
                // Read at every arming rather than pinned once: the calendar end moves with the scroll.
                val due = SchedulerDomain.horizonRefillDueMillis(panels, now, _calendarHorizonEndMillis.value, tz, runReach)
                if (due > now) {
                    sleepUntil(due)
                    continue
                }
                // A progressive fill still in flight is already extending to the goal; its own stages are not a
                // gap. Wait for IT, not for a poll.
                val running = progressivePlan
                if (running?.isActive == true) {
                    running.join()
                    continue
                }
                break
            }
            // Floor the refill RATE as well as its due instant. The due instant alone is not enough: when a
            // refill cannot close the gap it was triggered by (a no-screen span no off-screen task can fill,
            // an exhausted task list), the recomputed target stays in the past, the refill rewrites `panels`,
            // this collector restarts on that very change — and the cycle repeats with no delay at all. That
            // ran the fill hundreds of times a second on the UI thread, and since a `Window` is only shown
            // once it presents a frame, the app came up as a tray icon with no window at all (2026-07-28).
            while (lastRefillMillis?.let { clock.nowMillis() - it < pollInterval() } == true) {
                tickDelay(pollInterval())
            }
            lastRefillMillis = clock.nowMillis()
            // An EXTENSION, not a re-plan: the horizon rolling forward is not a rule change, so the plan
            // already on screen is kept and only its tail is materialized.
            if (vm.state.value.automaticSchedule) dispatchProgressivePlan(replan = false)
            else pendingReschedule = true
        }
    }

    // PRD §9 "schedule the whole span displayed": the user scrolling the calendar further out GROWS $t_goal$,
    // so the plan must extend to cover it — and promptly, not at the next poll of [launchHorizonReschedule].
    // Scrolling back dispatches nothing: what is already materialized is simply left in `panels` until the next
    // fill.
    //
    // This cannot self-retrigger the way the rolling-horizon loop can: a refill never writes the calendar
    // horizon, so the flow only emits on a user navigation.
    private fun launchCalendarHorizonReschedule() = scope.launch {
        // StateFlow already conflates and de-duplicates, so re-publishing the same span emits nothing.
        _calendarHorizonEndMillis.collect { end ->
            val now = clock.nowMillis()
            if (SchedulerDomain.horizonRefillDueMillis(vm.state.value.panels, now, end, tz, runReach) > now) return@collect
            // Navigating the calendar shows more days; it does not change any scheduling rule, so this too
            // extends the plan's tail rather than re-planning it.
            if (progressivePlan?.isActive == true) return@collect
            if (vm.state.value.automaticSchedule) dispatchProgressivePlan(replan = false)
            else pendingReschedule = true
        }
    }

    /**
     * PRD §11 (user rule 2026-10-01): **the voice switch turned off mutes at once** — the phrase being said and every
     * one waiting behind it, not only the notifications to come ([notifyUser] gates those). The queue is the
     * platform's ([speak] returns at once and the worker says them in turn), so what was handed to it before the
     * flip is cut here ([stopSpeech]). Event-driven: the switch's own edge, whichever device flipped it (it syncs).
     */
    /**
     * The account's global volume, handed to the platform players ([AppVolume]) on every change — event-driven: the
     * slider's own edge, whichever device moved it (it syncs).
     */
    internal fun launchSoundVolume() = scope.launch {
        // …and this device's mute (user rule 2026-10-18): the level is 0 while it is on, so what is playing goes silent
        // at its next chunk, and what is spoken stops.
        vm.state.map { it.soundVolume to it.soundMuted }.distinctUntilChanged().collect { (volume, muted) ->
            if (muted && !AppVolume.muted) {
                Diagnostics.log("sound muted on this device: every sound of the app off")
                stopSpeech()
            }
            AppVolume.muted = muted
            AppVolume.level = if (muted) 0f else volume.toFloat()
        }
    }

    internal fun launchVoiceSwitchMute() = scope.launch {
        vm.state.map { it.notificationVoiceEnabled }.distinctUntilChanged().collect { on ->
            if (!on) {
                Diagnostics.log("voice switch off: queued vocal messages dropped")
                stopSpeech()
            }
        }
    }

    // PRD §7: fire the single deferred reschedule when the switch is turned on.
    private fun launchPendingRescheduleOnSwitch() = scope.launch {
        vm.state.map { it.automaticSchedule }.distinctUntilChanged().collectLatest { on ->
            if (on && pendingReschedule) {
                pendingReschedule = false
                val now = clock.nowMillis()
                lastRescheduleMillis = now
                replan()
            }
        }
    }

    // PRD §11/§13 Notifications: whenever "the task to do now" changes to a DIFFERENT task, post a system
    // notification naming it (with each schedule-unit step's deadline when present).
    // PRD §15 / CLAUDE.md "each fires exactly once, in order": the ONE ordered cue sweep. Every now-line
    // advance recomputes the cue boundaries the clock crossed since the previous sweep and fires them in the
    // chronological order of their boundary instants — collapsing the task-switch, look-away, rest-pose and
    // wind-down cues that used to run as four independent now-line collectors. That independence was the
    // reported bug: a single 300× leap could cross a 20s look-away start (earlier) and a 5-min rest-pose due
    // (later) in one tick, and the racing collectors announced the pose first, then the look-away, though the
    // look-away's boundary came first. Here they share one [cueSweep] window and one sorted firing list.
    //
    // Leap-safety per cue is preserved and unified in [SchedulerDomain.cueCrossings]: the breaks are the break
    // machine's own transitions as the interpreter moves the line ([interpretTo]) — each applied at the instant it was
    // armed for, however far one leap goes — and a pose the line owes is a level announced once per due.
    // Real-age staleness ([BoundarySweep.realLatenessMillis]), the screen-active gate, resume-cue arming and
    // the once-only de-dupe stay here (this owns the clock and the fired-boundary memory).
    private fun launchCueSweep() = scope.launch {
        // The per-kind settings too: a period's notice changed with no re-plan is a new armed trigger.
        combine(
            _nowMillis,
            vm.state.map { it.panels to it.periodKindStyles }.distinctUntilChanged(),
            breakMachineRearmed,
        ) { _, rules, _ -> rules }
            .collectLatest {
                while (true) {
                    val st = vm.state.value
                    val simNow = clock.nowMillis()
                    val speed = (clock as? SimAppClock)?.speed ?: 1.0
                    // Fire/stale is decided by each crossing's REAL age ([BoundarySweep]); the scan floor (not
                    // a fixed cap off sim-now) tiles consecutive sweeps so no crossing is clipped by a jump.
                    cueSweep.beginSweep(simNow, speed, clockGeneration())
                    val scanFloor = cueSweep.scanFloorMillis(LOOK_AWAY_SWEEP_CAP_MILLIS)
                    announcedStarts = announcedStarts.filterTo(mutableSetOf()) { it >= scanFloor }
                    announcedWindDowns = announcedWindDowns.filterTo(mutableSetOf()) { it >= scanFloor }
                    announcedReminderTags = announcedReminderTags.filterValues { it >= scanFloor }
                    announcedNotices = announcedNotices.filterValues { it >= scanFloor }

                    // the line is moved over the rules to here — the
                    // interpreter applies what was armed before it and queues what it crossed. The sweep announces from
                    // those queues and asks nothing of the timeline itself.
                    interpretTo(simNow)
                    // ONE reading of the mode for this whole sweep: the task cue below reads it.
                    val mode = tpModeNow(simNow)
                    val cursor = ruleCursorFor(st, simNow)
                    val breakCues = pendingBreakCues.toList()
                    pendingBreakCues.clear()
                    val windDowns = pendingWindDowns.toList()
                    pendingWindDowns.clear()
                    val reminderTags = pendingReminders.toList()
                    pendingReminders.clear()
                    val notices = pendingNotices.toList()
                    pendingNotices.clear()
                    val crossings =
                        breakCues.groupBy({ it.second }, { it.first }).flatMap { (eventMode, events) ->
                            SchedulerDomain.cueCrossings(
                                screenBreaks = st.screenBreaks,
                                breakEvents = events,
                                mode = eventMode,
                                windDownInstants = emptyList(),
                                automaticSchedule = st.automaticSchedule,
                                alreadyNotifiedPoseDues = sidePoseNotifiedDue,
                                fromMillis = Long.MIN_VALUE,
                                toMillis = simNow,
                            )
                        }.distinct() +
                            SchedulerDomain.cueCrossings(
                                screenBreaks = st.screenBreaks,
                                breakEvents = emptyList(),
                                mode = mode,
                                windDownInstants = windDowns,
                                automaticSchedule = st.automaticSchedule,
                                alreadyNotifiedPoseDues = sidePoseNotifiedDue,
                                fromMillis = Long.MIN_VALUE,
                                toMillis = simNow,
                                // PRD §14: the calendar's own reminder tags the cursor crossed.
                                reminderTags = reminderTags,
                                // User rule 2026-10-15: the periods' notices the cursor crossed.
                                periodNotices = notices,
                            )

                    // Each fire as (instant, tie, action); executed in boundary order below. `tie` only
                    // orders cues that share an instant (task context, then look-away start, then its resume,
                    // then rest-pose due, then wind-down).
                    data class Firing(val instant: Long, val tie: Int, val run: () -> Unit)
                    val firings = mutableListOf<Firing>()

                    // Task-switch (PRD §11/§13) — level: the task the now-line currently sits in, announced
                    // once when it changes ([lastNotifiedTaskId]); ordered by that panel's start.
                    // Asked WITH the mode: in either away mode the line must be covered by "no on-screen
                    // task", so an on-screen task is not scheduled at it and there is nothing to announce
                    // ([SchedulerDomain.currentPanel]). Without this the app spoke "Task to do now" in the
                    // middle of a declared-away spell, off a plan built for a `t_p` the line had left.
                    val plannedPanel = cursor.panel
                    val currentPanel = SchedulerDomain.currentPanelOf(plannedPanel, st, mode)
                    // Logged on the EDGE only - the instant an announcement would otherwise have been made -
                    // because this loop runs every tick and the mode holds for as long as the user is away.
                    val plannedTaskId = plannedPanel?.taskId
                    if (currentPanel == null && plannedTaskId != null && plannedTaskId != lastAwaySuppressedTaskId) {
                        lastAwaySuppressedTaskId = plannedTaskId
                        Diagnostics.log(
                            "task switch notification suppressed: t_p mode $mode - the line must be covered " +
                                "by \"no on-screen task\" (sim now=${Diagnostics.formatInstant(simNow)})",
                        )
                    }
                    val currentTaskId = currentPanel?.taskId
                    if (currentTaskId != null && currentTaskId != lastNotifiedTaskId) {
                        val message = SchedulerDomain.taskSwitchNotificationMessage(
                            state = st,
                            taskId = currentTaskId,
                            startMillis = currentPanel.startEpochMillis,
                        ) { deadline -> formatClockTime(Instant.fromEpochMilliseconds(deadline).toLocalDateTime(tz)) }
                        if (message != null) {
                            firings += Firing(currentPanel.startEpochMillis, 0) {
                                // A LOCKED device says nothing (PRD §15): nobody can read it. It is
                                // deliberately not de-duped here — [lastNotifiedTaskId] is left untouched, so
                                // the task the user comes back to is announced the moment they unlock,
                                // instead of being lost to a level that had already moved on. "I'm away" is
                                // NOT this: it leaves the screen unlocked and this cue is the main thing it
                                // must not take away ([deviceUnlocked]).
                                if (deviceUnlocked()) {
                                    lastNotifiedTaskId = currentTaskId
                                    lastAwaySuppressedTaskId = null
                                    notifyUser(
                                        org.example.project.scheduler.state.NotificationTitles.TASK_TO_DO_NOW,
                                        message,
                                        spoken = SpokenMessages.currentTask(
                                            st.tasks[currentTaskId]?.title.orEmpty(),
                                        ),
                                        target = NotificationTarget.Calendar,
                                    )
                                } else {
                                    Diagnostics.log(
                                        "task switch notification suppressed: device locked (sim now=" +
                                            "${Diagnostics.formatInstant(simNow)})",
                                    )
                                }
                            }
                        }
                    }

                    for (crossing in crossings) {
                        when (crossing.kind) {
                            SchedulerDomain.CueKind.LookAwayStart -> {
                                val start = crossing.instant
                                if (start in announcedStarts) continue
                                // A manual "Look away now" is running in this occurrence's place. Its anchor
                                // only moves when it finishes ([restartLookAway]), so this due is still a
                                // crossable boundary — swallow it rather than announce a second break over the
                                // one the user is already taking.
                                if (manualLookAwayJob?.isActive == true) {
                                    announcedStarts = announcedStarts + start
                                    Diagnostics.log(
                                        "look-away start ${Diagnostics.formatInstant(start)} superseded: the " +
                                            "manual 'Look away now' break is running in its place",
                                    )
                                    continue
                                }
                                val end = crossing.endInstant
                                val title = crossing.title
                                // Decide the start's fate now (reads are synchronous and stable across this
                                // sweep): a crossing older than the real-age budget was slept through, and a
                                // LOCKED device says nothing at all — its user cannot hear it and is already
                                // away from the screen the break is about. The gate is [deviceUnlocked], not
                                // the presence reading: "I'm away" leaves the screen unlocked, and a user who
                                // declared it is still there to be told to look away.
                                val lateness = cueSweep.realLatenessMillis(start)
                                val stale = lateness > LOOK_AWAY_START_FRESH_MILLIS
                                val unlocked = deviceUnlocked()
                                val startFires = !stale && unlocked
                                firings += Firing(start, 1) {
                                    announcedStarts = announcedStarts + start
                                    when {
                                        stale -> Diagnostics.log(
                                            "look-away start ${Diagnostics.formatInstant(start)} swallowed: " +
                                                "crossed ~$lateness ms (real) ago — process was suspended or engine " +
                                                "just started (budget $LOOK_AWAY_START_FRESH_MILLIS ms, speed ${speed}x)",
                                        )
                                        !unlocked -> Diagnostics.log(
                                            "look-away start ${Diagnostics.formatInstant(start)} suppressed: " +
                                                "device locked at crossing (user already away from the screen; " +
                                                "sim now=${Diagnostics.formatInstant(simNow)})",
                                        )
                                        else -> {
                                            // PRD §15: a break that runs out into a period the user does
                                            // not have to be at a screen for says so, so the user knows they
                                            // need not come back at the end of it.
                                            // Spoken as the bundled "look 20 feet away" (PRD §15 fixes
                                            // this cue's wording), while the notification says what the
                                            // break runs out into — the two halves of one funnel call.
                                            notifyUser(
                                                org.example.project.scheduler.state.NotificationTitles.SCREEN_BREAK,
                                                screenBreakNotificationBody(st, title, start, end),
                                                VoiceCue.LookAway,
                                                target = NotificationTarget.Calendar,
                                            )
                                            // Resume fires at `end`: same tick if the whole break was leaped
                                            // (queued below, sorted after this start); else armed for later.
                                            if (end > simNow) pendingEnds = pendingEnds + end
                                        }
                                    }
                                }
                                if (startFires && end <= simNow) {
                                    firings += Firing(end, 2) {
                                        if (cueSweep.realLatenessMillis(end) <= LOOK_AWAY_START_FRESH_MILLIS &&
                                            deviceUnlocked()
                                        ) {
                                            announceResumeWork()
                                        }
                                    }
                                }
                            }
                            SchedulerDomain.CueKind.RestPoseDue -> {
                                // Level reach — NO staleness gate (a break announces however late the clock
                                // finally crossed its due). De-duped on the stable due, so a sliding overdue
                                // pose fires once and stays silent until a rest advances the due.
                                val due = crossing.instant
                                val title = crossing.title
                                firings += Firing(due, 3) {
                                    // A LOCKED device says nothing (PRD §15), and — unlike the look-away
                                    // above — the due is NOT marked announced: a pose stays due until a rest
                                    // discharges it, so the break is announced on the next sweep after the
                                    // user unlocks, which is the first moment there is anybody to tell. "I'm
                                    // away" does not suppress it: that screen is unlocked and its user asked
                                    // for exactly these.
                                    if (!deviceUnlocked()) {
                                        Diagnostics.log(
                                            "rest-pose due ${Diagnostics.formatInstant(due)} ($title) " +
                                                "suppressed: device locked (still due when it unlocks)",
                                        )
                                    } else {
                                        sidePoseNotifiedDue = sidePoseNotifiedDue + (title to due)
                                        // The pose is announced at its DUE and taken from there, so the
                                        // window it runs out of is `[due, due + duration)` — the same
                                        // reading the calendar's undragged run places it with.
                                        val poseEnd = due +
                                            (st.screenBreaks.firstOrNull { it.title == title }?.durationMillis ?: 0L)
                                        notifyUser(
                                            org.example.project.scheduler.state.NotificationTitles.SCREEN_BREAK,
                                            screenBreakNotificationBody(st, title, due, poseEnd),
                                            spoken = SpokenMessages.screenBreak(
                                                title,
                                                SchedulerDomain.screenBreakFollowOn(st.panels, due, poseEnd),
                                            ),
                                            target = NotificationTarget.Calendar,
                                        )
                                    }
                                }
                            }
                            SchedulerDomain.CueKind.ReminderDue -> {
                                val due = crossing.instant
                                val tagId = crossing.sourceId
                                if (tagId in announcedReminderTags) continue
                                // The row's own alert block (PRD §11) decides every channel; a tag whose
                                // reminder has gone (a manually placed one, a row just removed) still says
                                // what it says, with the default a reminder has.
                                val alert = SchedulerDomain.alertForReminderTag(st.chores, tagId)
                                val title = crossing.title
                                // Late by the ALARM budget rather than the look-away's: a reminder is a
                                // moment the user chose, so it is worth saying a few seconds late — but one
                                // the machine slept straight through is not replayed on resume. It stays on
                                // the calendar as the overdue tag riding the now-line, which is the answer
                                // the user actually wants to that.
                                val lateness = cueSweep.realLatenessMillis(due)
                                firings += Firing(due, 5) {
                                    announcedReminderTags = announcedReminderTags + (tagId to due)
                                    if (lateness > ALARM_FRESH_MILLIS) {
                                        Diagnostics.log(
                                            "reminder $tagId at ${Diagnostics.formatInstant(due)} swallowed: " +
                                                "crossed ~$lateness ms (real) ago (budget $ALARM_FRESH_MILLIS " +
                                                "ms, speed ${speed}x)",
                                        )
                                    } else if (!alert.announces) {
                                        Diagnostics.log("reminder $tagId ($title) has every channel off")
                                    } else {
                                        // The alarms' own ring seam, so the five sounds and the vibration
                                        // are one implementation however the ring came to be due. No lock
                                        // gate, exactly as an alarm has none: this is a moment the user
                                        // asked to be told about, not a cue about the screen they left.
                                        // What this device lets be heard of it (user rule 2026-10-18).
                                        val heard = alert.heard(vm.state.value.soundMuted)
                                        if (heard.rings) {
                                            ringAlarm(
                                                ArmedAlarm(
                                                    alarmId = tagId,
                                                    atMillis = due,
                                                    label = title,
                                                    soundSeconds = AlertSettings.REMINDER_SOUND_SECONDS,
                                                    alert = heard,
                                                    kind = RingKind.Reminder,
                                                ),
                                            )
                                        }
                                        // A nameless tag is named by what it is, exactly as a nameless
                                        // alarm is — a notification saying nothing at all is worse than a
                                        // generic one.
                                        notifyUser(
                                            RingKind.Reminder.label,
                                            title.ifBlank { RingKind.Reminder.label },
                                            alert = heard,
                                            spoken = SpokenMessages.ring(RingKind.Reminder, title),
                                        )
                                    }
                                }
                            }
                            // User rule 2026-10-15: "a notification at x time before the period". A moment the user
                            // asked to be told about, like a reminder: the alarms' lateness budget, and no lock gate.
                            SchedulerDomain.CueKind.PeriodNotice -> {
                                val due = crossing.instant
                                val id = crossing.sourceId
                                if (id in announcedNotices) continue
                                val lateness = cueSweep.realLatenessMillis(due)
                                firings += Firing(due, 6) {
                                    announcedNotices = announcedNotices + (id to due)
                                    if (lateness > ALARM_FRESH_MILLIS) {
                                        Diagnostics.log(
                                            "period notice $id swallowed: crossed ~$lateness ms (real) ago " +
                                                "(budget $ALARM_FRESH_MILLIS ms, speed ${speed}x)",
                                        )
                                    } else {
                                        val lead = crossing.endInstant - due
                                        notifyUser(
                                            crossing.title,
                                            SchedulerDomain.withTimelineLines(
                                                SchedulerDomain.periodNoticeMessage(lead, crossing.endInstant, tz),
                                                // User rule 2026-10-16: what the timeline holds over the period and after.
                                                SchedulerDomain.notificationTimelineLines(
                                                    st, crossing.periodKind, crossing.endInstant, crossing.periodEndMillis, tz,
                                                ),
                                            ),
                                            spoken = SpokenMessages.periodNotice(crossing.title, lead),
                                            target = NotificationTarget.Calendar,
                                        )
                                    }
                                }
                            }
                            SchedulerDomain.CueKind.WindDown -> {
                                val wd = crossing.instant
                                if (wd in announcedWindDowns) continue
                                firings += Firing(wd, 4) {
                                    announcedWindDowns = announcedWindDowns + wd
                                    // Crossed once, so it is marked either way — a locked device says
                                    // nothing (PRD §15) and "stop work" an hour late is not worth saying.
                                    // "I'm away" is not a lock: it still hears this.
                                    if (cueSweep.realLatenessMillis(wd) <= LOOK_AWAY_START_FRESH_MILLIS &&
                                        deviceUnlocked()
                                    ) {
                                        notifyUser(org.example.project.scheduler.state.NotificationTitles.STOP_WORK, "Wind down — bedtime in 1 hour", spoken = SpokenMessages.WIND_DOWN)
                                    }
                                }
                            }
                        }
                    }

                    // Resume cues armed on a PREVIOUS sweep whose end the now-line has now reached.
                    pendingEnds.filter { it <= simNow }.forEach { end ->
                        firings += Firing(end, 2) {
                            pendingEnds = pendingEnds - end
                            val lateness = cueSweep.realLatenessMillis(end)
                            when {
                                lateness > LOOK_AWAY_START_FRESH_MILLIS -> Diagnostics.log(
                                    "look-away end ${Diagnostics.formatInstant(end)} resume cue swallowed: " +
                                        "crossed ~$lateness ms (real) ago (budget $LOOK_AWAY_START_FRESH_MILLIS ms)",
                                )
                                !deviceUnlocked() -> Diagnostics.log(
                                    "look-away end ${Diagnostics.formatInstant(end)} resume cue suppressed: " +
                                        "device locked at crossing",
                                )
                                else -> announceResumeWork()
                            }
                        }
                    }

                    // Fire everything in true boundary order (CLAUDE.md "in order").
                    firings.sortedWith(compareBy({ it.instant }, { it.tie })).forEach { it.run() }

                    // Keep the pose de-dupe map bounded: retain only still-existing rest-pose titles.
                    val restTitles = st.screenBreaks.filter { it.restBreak }.map { it.title }.toSet()
                    sidePoseNotifiedDue = sidePoseNotifiedDue.filterKeys { it in restTitles }

                    // Self-delay to the next ARMED TRIGGER (§ *Rule Structure*), so a cue fires at its instant and not up
                    // to a tick late: the break machine's next transition, the cursor's next boundary (a panel edge, a
                    // wind-down, a reminder), a look-away's resume. Each is a number the rules already hold.
                    val nextEnd = pendingEnds.filter { it > simNow }.minOrNull()
                    val next =
                        listOfNotNull(
                            nextBreakTriggerMillis.takeIf { it > simNow && it != Long.MAX_VALUE },
                            cursor.nextTriggerMillis()?.takeIf { it > simNow },
                            breakInputs?.validUntilMillis?.takeIf { it > simNow },
                            nextEnd,
                        ).minOrNull() ?: break
                    if (speed <= 0.0) break
                    delay(((next - simNow).toDouble() / speed).toLong().coerceAtLeast(1L))
                }
            }
    }

    /**
     * PRD §15 (20s look-away) manual redo: re-run the 20s pause now, superseding any look-away cue still
     * sounding or pending. Mirrors the old `restartLookAway` in App.kt (the cue scope is now [scope]).
     *
     * **The period is written AT THE PRESS** ([SchedulerIntent.RecordConductedBreak]), on [press, press + 20 s]: the
     * press is the user's edit, and the line is modified only by the user, the mode rules, the generated script and the
     * memory limit managers (`docs/scheduler/scheduler_requirements.md`). Until 2026-12-04 it was written once the
     * break ended, by the engine, into the past — and an interrupted run left no trace. Now a newer press replaces
     * the one it interrupts (the reducer), and a run the app stopped in stays: the chip went on through it.
     *
     * While it runs, the automatic occurrence it stands in for must not announce itself as well — the placed
     * period is still a crossable boundary — so [launchCueSweep] swallows look-away starts for as long as
     * [manualLookAwayJob] is active.
     */
    /**
     * The body of a screen break's start notification: what it runs out into
     * ([SchedulerDomain.screenBreakStartNotificationMessage]) and, where the break's kind asks for it (user rule
     * 2026-10-16, on by default for the 5 and 15 minute breaks), the timeline over the break and right after it.
     */
    private fun screenBreakNotificationBody(st: SchedulerState, title: String, startMillis: Long, endMillis: Long): String =
        SchedulerDomain.withTimelineLines(
            SchedulerDomain.screenBreakStartNotificationMessage(st.panels, title, startMillis, endMillis),
            SchedulerDomain.notificationTimelineLines(
                st, SchedulerDomain.screenBreakKindOf(st.screenBreaks, title), startMillis, endMillis, tz,
            ),
        )

    fun restartLookAway() {
        val st = vm.state.value
        val lookAway = lookAwayBreak(st) ?: return
        stopSpeech()
        pendingEnds = emptySet()
        manualLookAwayJob?.cancel()
        manualLookAwayJob = scope.launch {
            // The break is the full duration counted from when the user was TOLD — but the message says what
            // it runs out into (PRD §15), so the window is measured before the cue rather than after it, and
            // `resumeAt` is re-read from the clock below so the recorded occurrence is unchanged.
            val startedAt = clock.nowMillis()
            // The break machine the line carries starts it: a look-away falling due while it runs joins it.
            conductBreak(startedAt)
            // The press IS the user's edit (`docs/scheduler/scheduler_requirements.md`: the line is modified only by
            // the user, the mode rules, the generated script and the memory limit managers): the break is put on the
            // line at once, on [press, press + 20 s], ahead of the chip — never written into the past once it ended.
            // A newer press replaces the one it interrupts (the reducer); the app stopping mid-run leaves it there,
            // the chip having gone on moving through it.
            vm.dispatchNow(
                SchedulerIntent.RecordConductedBreak(lookAway.title, startedAt, startedAt + lookAway.durationMillis),
            )
            requestReschedule(startedAt)
            notifyUser(
                org.example.project.scheduler.state.NotificationTitles.SCREEN_BREAK,
                screenBreakNotificationBody(st, lookAway.title, startedAt, startedAt + lookAway.durationMillis),
                VoiceCue.LookAway,
                target = NotificationTarget.Calendar,
            )
            val resumeAt = clock.nowMillis() + lookAway.durationMillis
            while (clock.nowMillis() < resumeAt) {
                val speed = (clock as? SimAppClock)?.speed ?: 1.0
                val remainingReal =
                    if (speed > 0.0) ((resumeAt - clock.nowMillis()).toDouble() / speed).toLong() else Long.MAX_VALUE
                delay(remainingReal.coerceIn(1L, LOOK_AWAY_RESUME_POLL_MILLIS))
            }
            announceResumeWork()
        }
    }

    /**
     * PRD §7 **"Switch task"** — the lateral-menu button and the system-wide `Ctrl+Shift+Alt+Z` chord: refuse
     * the task the now-line is on, so the plan starts a different one from now.
     *
     * The whole of it is the intent: the reducer records the refusal and re-plans in one step (the press IS
     * the calculation event), and the §11 task-switch sweep announces whatever the new plan starts — which is
     * the feedback the chord needs, since it is struck with some other window in front.
     */
    fun forceTaskSwitch() {
        val now = clock.nowMillis()
        // § *Alternative Schedules*: the rules name who runs instead at every position of the line; the cursor holds
        // it where the line is, so the press reads it rather than searching the plan for it.
        val cursor = ruleCursorFor(vm.state.value, now)
        cursor.moveTo(now)
        vm.dispatchNow(SchedulerIntent.ForceTaskSwitch(now, SchedulerIntent.RulesAlternative(cursor.alternative)))
    }

    /**
     * PRD §7/§15: **the receipt** for a system-wide chord — a notification saying which
     * `Ctrl+Shift+Alt+<letter>` the app just received, posted the moment the press arrives and before the
     * action it asks for runs.
     *
     * Every one of these chords is struck while OmniApp is *not* the focused window, so the app gives the
     * user nothing they can see; and each of them can be silently lost in a different way — another
     * application swallowing the press underneath our hook, Windows dropping a hook that overran
     * `LowLevelHooksTimeout`, a claim that came back `Unavailable`. "Nothing happened" would otherwise be
     * indistinguishable from "the app received it and decided there was nothing to do":
     * [restartLookAway] returns silently when no look-away break exists, [setUserAway] is a no-op on a
     * same-value call, and [forceTaskSwitch]'s own announcement only comes if the re-plan actually starts a
     * different task.
     *
     * So it is deliberately a receipt for the PRESS and not for the effect: it is posted whatever the
     * handler then does, and it names the chord as well as the action so a user who struck two chords in
     * quick succession can tell which one landed.
     *
     * It belongs to the hot-key seam, NOT to the actions: the lateral-menu buttons drive exactly the same
     * engine entry points, and a click needs no receipt — the window is already in front of the user.
     *
     * Two chords post no receipt where their action is already seen landing (user rule 2026-10-03) — the very
     * thing the receipt exists to give the others:
     *  - [GlobalShortcut.PickTask]: the task picker opens at the pointer, in front of whatever window the user is in;
     *  - [GlobalShortcut.LookAwayNow], whenever a look-away break exists: [restartLookAway] posts the break's own
     *    "Screen break" notification at once, so a receipt would be a second pop-up for one press. With none
     *    configured that press does nothing at all, and the receipt is the only sign it arrived — so it stays.
     */
    fun announceShortcutReceived(shortcut: GlobalShortcut) {
        if (shortcut == GlobalShortcut.PickTask) return
        if (shortcut == GlobalShortcut.LookAwayNow && lookAwayBreak(vm.state.value) != null) return
        // The chord the ACCOUNT is bound to, not the one the enum ships with (PRD §7: the
        // keyboard-shortcuts window can rebind these three). A receipt naming a chord the user does not
        // have would be worse than none — it is the one line they check when a press seems to go nowhere.
        val chord = GlobalShortcutBindings.chordOf(vm.state.value.shortcutBindings, shortcut)
        // Written: the chord and what it does, so two presses in a row can be told apart. Spoken: only what the
        // press does now ("I'm away"), never the chord the user has just struck.
        notifyUser(
            SHORTCUT_RECEIVED_TITLE,
            "$chord — ${shortcutReceiptAction(shortcut, _userAway.value)}",
            spoken = SpokenMessages.shortcutReceipt(shortcut, _userAway.value, vm.state.value.notificationsEnabled),
        )
    }

    /** PRD §15: the look-away break a manual "Look away now" runs — the one lookup both the press and its receipt read. */
    private fun lookAwayBreak(
        st: org.example.project.scheduler.state.SchedulerState,
    ): org.example.project.scheduler.model.ScreenBreak? =
        st.screenBreaks.firstOrNull { !it.restBreak }

    // PRD §15 device-sleep gaps: after a sleep is detected, query the OS sleep/wake log off-thread for the
    // EXACT interval(s) of the pause that was just missed and record them into the LOCAL gaps store. No
    // remote push here — the recorded gaps ride the next sync moment ([pushOwnRecentSleepGaps]). Best-effort:
    // an unsupported platform / failed query returns nothing and the coarse tick-gap hole already kept the
    // schedule correct. Idempotent — the store/remote upsert keys on (deviceId, sleepStart), so re-recording
    // the same interval (or backfilling earlier ones) is harmless.
    private fun recordExactSleepGaps(approxStart: Long, approxEnd: Long) {
        val store = sleepGapStore ?: return
        scope.launch {
            val gaps = withContext(Dispatchers.Default) {
                runCatching { sleepGapQuery(approxStart - GAP_QUERY_MARGIN_MILLIS) }.getOrDefault(emptyList())
            }.filter { it.endMillis > it.startMillis && it.endMillis <= approxEnd + GAP_QUERY_MARGIN_MILLIS }
            if (gaps.isEmpty()) return@launch
            val recordedAt = SystemAppClock.nowMillis()
            val records = gaps.map { SleepGapRecord(activeSessionDeviceId, it.startMillis, it.endMillis, recordedAt) }
            store.saveSleepGaps(records)
        }
    }

    // PRD §15 device-sleep gaps: at launch, scan this device's recent OS-recorded sleeps into the LOCAL gaps
    // store so a peer that never witnessed them can inherit the account's rests — the rows reach the server on
    // the next sync moment ([pushOwnRecentSleepGaps]; the login reconcile's moment follows this scan within
    // seconds). [recordExactSleepGaps] only covers sleeps this device sees LIVE while running; a freshly-opened
    // desktop seeds its own poses from the OS log (e.g. last night's sleep) but, without this, never records
    // that sleep — so a phone (no readable OS log) would keep showing a rest pose pinned to the now-line the
    // desktop doesn't have. Idempotent (the store keys on (deviceId, sleepStart)); no-op on a platform whose
    // OS log is empty (e.g. Android/iOS).
    //
    // The scan is INCREMENTAL: it starts from the persisted [sleepScanCheckpoint] ("scanned through" instant)
    // rather than re-reading the full 3-day horizon on every launch, and records the current time as the new
    // checkpoint afterward (see [SchedulerDomain.sleepScanFloor]). The floor still clamps the first run / a long
    // gap offline to 3 days.
    private fun backfillSleepGaps() {
        val store = sleepGapStore ?: return
        scope.launch {
            val now = clock.nowMillis()
            // Resume from the last "scanned through" checkpoint so an already-examined stretch of the OS log
            // isn't re-read every launch; clamp to the 3-day floor on the first run (no checkpoint) or after a
            // long time offline (a stale checkpoint) — only the last few days can still reseed a pose.
            val checkpoint =
                withContext(Dispatchers.Default) { runCatching { sleepScanCheckpoint?.loadSleepScanCheckpoint() }.getOrNull() }
            val since = SchedulerDomain.sleepScanFloor(now, checkpoint, SLEEP_GAP_BACKFILL_HORIZON_MILLIS)
            val gaps = withContext(Dispatchers.Default) {
                runCatching { sleepGapQuery(since) }.getOrDefault(emptyList())
            }.filter { it.endMillis > it.startMillis }
            // Advance the checkpoint to now even when nothing was found, so the next launch skips this stretch.
            // Recording new gaps still merges into the store idempotently (upsert keyed on (deviceId, start)), so
            // a re-scan that the checkpoint elides costs nothing — it just avoids the up-to-8s OS-log query.
            withContext(Dispatchers.Default) { runCatching { sleepScanCheckpoint?.saveSleepScanCheckpoint(now) } }
            if (gaps.isEmpty()) return@launch
            val recordedAt = SystemAppClock.nowMillis()
            val records = gaps.map { SleepGapRecord(activeSessionDeviceId, it.startMillis, it.endMillis, recordedAt) }
            store.saveSleepGaps(records)
        }
    }

    // PRD §15 / listener cue delivery: a phone's startup claims the account's last phone so the external
    // listener knows which phone to push (its change also cancels the previous phone's pending cue). Phones
    // only; a no-op when sync is disabled/signed out.
    private fun claimLastPhoneOnStartup() = claimLastPhone()

    /**
     * PRD §15 / ARCHITECTURE.md §8: scenario #3 — a phone that BECOMES the active app (re)claims the account's
     * last phone. Call this on app-foreground as well as startup: on Android the foreground service keeps the
     * process (and [start]) alive across resumes, so a phone re-opened after another phone was used would never
     * re-claim from [start] alone. Claiming is idempotent — the `account_last_phone` trigger only pushes `cancel`
     * to the previous phone when the device id actually changes, so re-claiming the same phone is a no-op.
     */
    fun onAppForegrounded() {
        claimLastPhone()
        // PRD §15: a foregrounded phone must resume its device_heartbeat at once (it may have been
        // closed while backgrounded/locked) — sample the activity beat now instead of waiting for it.
        onPlatformActivityChanged()
    }

    /**
     * PRD §15: platform hint that this device's activity signal just flipped (phone lock/unlock, app brought
     * to the foreground). Samples the activity beat immediately — opening/finalizing the session and
     * resuming/closing the device_heartbeat (the liveness signal) within moments of the change instead of
     * waiting for the next minute beat. Same-value samples are no-ops, so spurious calls are harmless.
     */
    fun onPlatformActivityChanged() {
        // Synchronously, before the sample below is scheduled: an unlock is also the user's "I'm back"
        // ([noteScreenSignal]), and the session/heartbeat this poke advances must reflect the cleared flag.
        noteScreenSignal()
        scope.launch { advanceActiveSession(clock.nowMillis(), effectiveScreenActive(), suspended = false) }
    }

    private fun claimLastPhone() {
        val gateway = pauseCue ?: return
        if (deviceKind != DeviceKind.Phone) return
        scope.launch { withContext(Dispatchers.Default) { runCatching { gateway.claimLastPhone() } } }
    }

    /**
     * PRD §15 cue delivery: the native push receiver (an FCM/APNs data message from the `pause-cue` Edge
     * Function) calls this — schedule the local OS cue at [dueAtMillis] on `"schedule"`, or cancel the pending
     * one on `"cancel"`. The scheduled cue's fire handler ([onPauseCueFire]) re-checks the local screen before
     * speaking.
     *
     * [voiceCue] is the break's configured vocal message (`break_config.voice_cue`, changeable over HTTP),
     * resolved to one of the app's bundled cues — the phone plays a pre-rendered clip rather than synthesizing
     * arbitrary text, so an unknown id falls back to [VoiceCue.PauseOver]. Remembered until the alarm fires.
     */
    fun onPauseCuePush(action: String, dueAtMillis: Long?, voiceCue: String? = null) {
        Diagnostics.log(
            "pause-cue push handled: action=$action due_at=" +
                (dueAtMillis?.let { Diagnostics.formatInstant(it) } ?: "null") +
                " voice_cue=${voiceCue ?: "-"}",
        )
        when (action) {
            "schedule" ->
                if (dueAtMillis != null) {
                    pendingPauseCue = resolveVoiceCue(voiceCue)
                    scheduleLocalPauseCue(dueAtMillis)
                }
            "cancel" -> scheduleLocalPauseCue(null)
        }
    }

    // The cue the pending OS alarm should speak, as named by the push that scheduled it (PRD §15).
    private var pendingPauseCue: VoiceCue = VoiceCue.PauseOver

    /**
     * PRD §15: the platform local cue fired at the pause-end instant (an AlarmManager alarm / a delivered
     * `UNNotification`) calls this — the server cron already decided the whole account was inactive when it
     * scheduled the cue, so the phone only re-checks its OWN screen (the user may have picked the phone up)
     * and speaks if it is still off. Inert unless this is a signed-in phone with its screen off.
     *
     * The re-check is the LOCK ([deviceUnlocked]), not the presence reading: this is the cue for a device
     * whose user cannot see a notification, so a phone the user is holding must stay silent even while "I'm
     * away" says nobody is working at it (PRD §15 — that button is about the no-screen periods, not about
     * whether the app may speak).
     */
    suspend fun onPauseCueFire() {
        if (poseFinishEligible(
                isPhone = deviceKind == DeviceKind.Phone,
                signedIn = pauseCue?.signedIn == true,
                screenActive = deviceUnlocked(),
            )
        ) {
            speakCue(pendingPauseCue)
        } else {
            Diagnostics.log(
                "OS pause-cue alarm fired but suppressed (phone=${deviceKind == DeviceKind.Phone}, " +
                    "signedIn=${pauseCue?.signedIn == true}, screenActive=${deviceUnlocked()})",
            )
        }
    }

    companion object {
        /**
         * PRD §15 (server-side break computation): **where each of the two poses' next period is PLACED** —
         * the whole content of the account's `device_break` row, from which the server decides whether the
         * account went idle with a break owed and times the cue as `idleInstant + length`. Keyed by
         * [ScreenBreak.key] (`"5min_break"` / `"15min_break"`); a key is absent when that pose is not
         * configured, or when the recurrence bars place no occurrence of it inside
         * [SchedulerDomain.NEXT_BREAK_SEARCH_MILLIS] (a night, an open-ended inactivity period — a pose the
         * environment has suspended indefinitely has no next instant to name).
         *
         * **The value is the pose's next placed START** ([SchedulerDomain.nextScreenBreakStartMillis]), and
         * that is the whole of the 1.6.0 change here. It used to be the anchored due `lastRest + interval`,
         * *because* the drawn start rode the now-line: an owed break slid right with it and changed at every
         * sample, so it could not be written event-driven and the published instant had to be a separate
         * derivation. Nothing slides any more (ADR 0003) — a break's start is a fixed instant the bars derive,
         * moving only when the rules or the environment do — so the server and the client key on ONE instant,
         * the same one the calendar draws and the local cue sweep fires on.
         *
         * It must therefore be asked with the **same environment the fill was** ([basePeriods], [tasks]): the
         * bars walked over a different timeline answer a different grid, and the server would then time the
         * cue to a break the user never sees.
         *
         * **Both dues are published; the SELECTION is the server's** (migration 20260728000000). Among the
         * breaks already due at the last beat the LONGEST governs, because resting the 15-min pose also
         * discharges a 5-min one due at the same instant.
         *
         * Since 2026-09-05 it is a **projection of the published SET OF RULES**
         * ([SchedulerDomain.poseWindowsBetween]) — the first window of each kind — rather than a second
         * placement query of its own. That is what keeps the walk-away gate and the mode-3 evaluation from ever
         * naming different breaks: they read one answer two ways. [updatePresence] takes both readings off one
         * call; this stays for the tests that ask the projection directly.
         */
        internal fun restPoseDueMillisByKey(
            screenBreaks: List<ScreenBreak>,
            nowMillis: Long,
            basePeriods: List<RestrictivePeriod> = emptyList(),
            frozen: org.example.project.scheduler.domain.FrozenScreenBreaks? = null,
        ): Map<String, Long> =
            SchedulerDomain.poseWindowsBetween(screenBreaks, nowMillis, basePeriods, frozen = frozen)
                .asSequence()
                .filter { it.startMillis >= nowMillis }
                // Several configs sharing one key would be one break as far as the server is concerned; the
                // soonest is the one the user reaches first.
                .groupBy { it.key }
                .mapValues { (_, w) -> w.minOf { it.startMillis } }

        /**
         * The `break_due_ms` a device publishes for a pose that is ALREADY due (PRD §15, migration
         * 20260726000000). The server's only question is `due <= beat_at`, so the epoch answers it for every
         * beat — and, unlike the true instant, it does not change as the now-line advances, which is what keeps
         * the break row's write cadence event-driven.
         */
        internal const val ALREADY_DUE_MILLIS: Long = 0L

        /**
         * PRD §15: the bundled cue a `break_config.voice_cue` id names. The cues are pre-rendered clips
         * ([VoiceCue]), so a message the app does not ship falls back to the generic "your pause is over".
         */
        internal fun resolveVoiceCue(id: String?): VoiceCue = when (id?.trim()?.lowercase()) {
            "look_away" -> VoiceCue.LookAway
            "resume_work" -> VoiceCue.ResumeWork
            else -> VoiceCue.PauseOver
        }

        /**
         * PRD §15: the gate for the phone's "pause finished" voice cue — true only when this is the phone, a
         * signed-in session is available, and this device's screen is off. (Whether any OTHER device is active
         * was already decided by the server cron before it pushed this phone.)
         */
        internal fun poseFinishEligible(
            isPhone: Boolean,
            signedIn: Boolean,
            screenActive: Boolean,
        ): Boolean = isPhone && signedIn && !screenActive

        /**
         * PRD §15 (legacy): the reserved `deviceId` of the LOCAL-ONLY rows the RETIRED startup adoption wrote
         * into the active-session store — account activity presumed from the server rather than observed by
         * any device. These rows are deleted at startup ([purgeLegacyAdoptedRows]); the constant remains so old
         * DBs heal. Real device ids are UUIDs (or `LOCAL_DEVICE_ID` while signed out), so it can never collide.
         */
        const val REMOTE_ACTIVITY_DEVICE_ID: String = "remote-activity"
    }
}
