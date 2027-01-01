package org.example.project.scheduler.engine

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
import org.example.project.scheduler.domain.HeldPlace
import org.example.project.scheduler.domain.HeldScript
import org.example.project.scheduler.domain.HeldScriptMaker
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

/**
 * `docs/scheduler/scheduler requirements.md` § *anticipating changes*: the `q` from which a device with high resources
 * anticipates a held block's moves whatever they cost. Above every automatic `q` ([DevicePlanResources.MAX_AUTO]): only a
 * `q` the user raised is "high".
 */
internal const val ANTICIPATION_MIN_Q: Double = 0.5

/**
 * … *"or when the parameterized schedule is actually easy to get"*: a re-lay at a new position costs no more than this.
 * The instantaneous scheduler's own bound (R86, 0.1 s): a re-lay costs one fill, where each move without it starts a run
 * whose first act is that fill and whose search is thrown away at the next move — so under it, anticipating never costs
 * more than the burst it replaces.
 */
internal const val ANTICIPATION_EASY_RELAY_MILLIS: Long = 100

/** Whether a held press anticipates the moves of its block ([SchedulerEngine.planHeld]). */
internal fun anticipatesHeldMoves(q: Double, resourcesHigh: Boolean, relayMillis: Long): Boolean =
    (q >= ANTICIPATION_MIN_Q && resourcesHigh) || relayMillis <= ANTICIPATION_EASY_RELAY_MILLIS

/**
 * *"It must not be an excuse to increase the cpu usage for little gain"*: what the script of a held block may take at a press
 * past what it saves ([SchedulerEngine.heldScriptAdvanceMillis]), five easy plans.
 */
internal const val HELD_SCRIPT_ADVANCE_MILLIS: Long = 5 * ANTICIPATION_EASY_RELAY_MILLIS

/**
 * … and what it may take besides as the press goes on, the script lasting as long as it does: twice `q` of the time the hand has
 * held, half of one processor at the most, up to this much.
 */
internal const val HELD_SCRIPT_GROWTH_MILLIS: Long = 4_000L

/** … and one plan of it, which a move may be waiting for: where it takes longer the script is not easy to get, and none is made. */
private const val HELD_SCRIPT_PLAN_MILLIS: Long = 2 * ANTICIPATION_EASY_RELAY_MILLIS

/** How old the script is when a new one is begun, the chip having moved on: it answers till then ([HeldScript.LASTS_MILLIS]). */
private const val HELD_SCRIPT_RENEWED_MILLIS: Long = 7_000L

/** How many steps the script is made ahead of where a hand that goes on was met, before the hand is looked at again. */
private const val HELD_SCRIPT_STEPS_AHEAD: Int = 4

/** A hand that moved this short a time ago goes on: the script is made where it is going, and the way back once it rests. */
private const val HELD_SCRIPT_MOVING_MILLIS: Long = 200L

/** How far past what is held a plan of its script is searched where the rules repeat ([SchedulerReducer.planOfHeld]). */
private const val HELD_SCRIPT_SEARCH_MILLIS: Long = 24L * 60 * 60 * 1000

/** How far past what the calendar shows the script's plans go: their last run shown is then a whole one. */
private const val HELD_SCRIPT_PAST_SHOWN_MILLIS: Long = 4L * 60 * 60 * 1000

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
 * capped at [PROGRESSIVE_STAGE_SEARCH_MILLIS] — and `docs/scheduler/scheduler requirements.md`, user rule 2026-11-18: **`q` of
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

/** While the user goes on acting through a break: how long after the plan was laid again around it before it is once more. */
internal const val REPAIR_INTERVAL_MILLIS: Long = 60_000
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

// How long the OS is given to answer with its record of locks ([SchedulerEngine.recordOsUnlocksNow]).
private const val LOCK_QUERY_MILLIS: Long = 8_000

// How far ahead of the line a journey's plan is made at a time ([SchedulerEngine.planJourney]).
private const val JOURNEY_PLAN_STEP_MILLIS: Long = 24L * 60L * 60L * 1000L

// What a journey's plans may cost in all: past it (a program closed for months, a phone unlocked a hundred times a day) the line walks
// the last one, and what a lock refuses is still not recorded.
private const val JOURNEY_PLANS_COST_MILLIS: Long = 3_000L

// How far back the banking reads the recorded work a break may not be banked over — past the walk's own reach.

// How often, in REAL time, the line's position is written with the banked screen breaks when nothing else moved.
private const val FROZEN_LINE_PERSIST_MILLIS: Long = 20_000L

// How far ahead of the line the break machine's inputs are compiled ([SchedulerEngine.BreakInputs]); they are compiled
// again when the line has crossed half of it — a trigger the compile arms, never a tick.
private const val BREAK_INPUTS_REACH_MILLIS: Long = 24L * 60L * 60L * 1000L

/** A rest told of with its blinks is not told of again this soon: the plan laid again moves it a little. */
private const val BLINKS_TOLD_AGAIN_MILLIS: Long = 15L * 60L * 1000L

// How long a transition, a wind-down or a reminder the interpreter crossed waits for the cue sweep before it is too
// late to be worth saying (the sweep's own real-age budget then decides; this only keeps the queues bounded).
/** How far ahead of the chip the next block of the user's is looked for ([modesOverBlocks]). */
private const val MODES_READ_AHEAD_MILLIS = 24L * 60 * 60 * 1000

private const val PENDING_CUE_REACH_MILLIS: Long = 10L * 60L * 1000L

// How far ahead the next scheduled sleep window's end is looked for, to arm the freezing of a Sleep period.
private const val PAST_SLEEP_CHECK_REACH_MILLIS: Long = 2L * 24L * 60L * 60L * 1000L

/** How far back the stretches declared with the old "I'm away" button are read ([loadPersistedAwaySpans]). */
private const val DECLARED_AWAY_LOOKBACK_MILLIS: Long = 24L * 60 * 60 * 1000

/** At most one step of the line for the user's actions in this long ([SchedulerEngine.userAction]): a key held is not one each. */
private const val USER_ACTION_STEP_MILLIS: Long = 2_000L

/** Two instants this close are one for what the server is told of the breaks ([SchedulerEngine.updatePresence]). */
private const val SAME_INSTANT_MILLIS: Long = 1_000L

// PRD §18 Alarms: how late (in REAL time, measured by [BoundarySweep] like every other boundary) a crossed
// alarm instant may be and still ring on a device that has no OS alarm clock (see [launchAlarmSweep]). That
// sweep self-delays to each ring's instant, so a running app crosses it within milliseconds; a larger real
// age means the process was suspended (machine asleep, lid shut) straight through the ring, where sounding
// it on resume is only noise. More generous than [LOOK_AWAY_START_FRESH_MILLIS] because an alarm is still
// worth hearing a few seconds late, whereas a stale look-away cue is not.
private const val ALARM_FRESH_MILLIS: Long = 60_000

/** How long "It is sleep time." is given to be heard before the app closes ([SchedulerEngine.onBedtime]). */
private const val BEDTIME_SPEECH_MILLIS: Long = 6_000

/** How long before a ring a closed app is open again, to be there for it ([SchedulerEngine.onBedtime]). */
private const val REOPEN_LEAD_MILLIS: Long = 3 * 60_000

/** What the record of a ring the device was away for says after its name ([SchedulerEngine.recordMissedRing]). */
internal const val MISSED_RING_NOTE: String = "  ·  not sounded: the device was away"

// PRD §18 Alarms: how far the recomputed real instant of the armed ring may drift before the OS alarm is
// rewritten. Only the debug sim clock drifts at all (it re-derives the real instant every display tick); on the
// production clock the value is exactly stable, so this never applies.
private const val ALARM_REARM_TOLERANCE_MILLIS: Long = 1_000

// PRD §12/§15: the window the server derivation (and its local fallback) considers — the last 168 hours, the
// same horizon §9/§12 use for "the calendar the user can change". Older pauses age out of the bands.
private const val PAUSE_DERIVE_HORIZON_MILLIS: Long = 168L * 60 * 60 * 1_000

/** How often the platform's own history of the user's actions is read at most (`keepUserActions`). */
private const val ACTION_HISTORY_EVERY_MILLIS: Long = 10L * 60 * 1_000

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
     * Where the engine writes its own small rows (the banked breaks and the machine, this device's open session): the
     * production hosts pass [Dispatchers.Default], null writes on the caller's thread (tests keep their ordering). On the
     * frame loop each write opened a connection and waited for the snapshot save's transaction, so an edit froze the
     * window for as long as its own save took (2026-12-28).
     */
    storeDispatcher: CoroutineDispatcher? = null,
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
    /** Whether [screenActive] can tell a locked device: where it cannot, no lock is ever known. */
    private val tellsScreenActive: Boolean = org.example.project.scheduler.platform.tellsScreenActive,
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
    // they are NEVER synced any more (the cross-device sleep-gap channel is retired; see docs/invariants/persistence.md).
    private val sleepGapStore: DeviceSleepGapStore? = null,
    // PRD §15: the OS sleep/wake-log query (defaults to the platform reader); injectable for tests.
    private val sleepGapQuery: (Long) -> List<DeviceSleepGap> = ::platformRecentSleepGaps,
    // PRD §8: this device's own "not unlocked" history over a window (defaults to the platform reader; `null` = the
    // log could not be read). The one reader of it here: the no-screen evidence scan and the restart catch-up's modes.
    private val lockedIntervalsQuery: (Long, Long) -> List<DeviceSleepGap>? = ::deviceLockedIntervals,
    // `docs/scheduler/scheduler requirements.md` (2026-12-19): the stretches this device's OS recorded it unlocked are
    // activity of the account it was associated with then ([recordOsUnlocks]). Off by default so a test engine never
    // asks the OS; the app's engines turn it on.
    private val recordOsUnlocks: Boolean = false,
    // The accounts this device was logged to, and since when ([org.example.project.scheduler.domain.DeviceAssociation]):
    // which of its own rows count for the account signed in. Null: the account signed in counts for all of them.
    private val accountLogStore: org.example.project.scheduler.persistence.DeviceAccountLogStore? = null,
    // PRD §15 device-sleep gaps: LOCAL-ONLY watermark of how far the OS sleep/wake log has been scanned, so the
    // launch backfill resumes instead of re-reading the full 3-day horizon each launch; null re-scans it fully.
    private val sleepScanCheckpoint: SleepScanCheckpointStore? = null,
    // PRD §8/§15: LOCAL-ONLY store for the "I'm away" spells an older build recorded ([declaredAwaySpans]), read and never written. Null: none.
    private val declaredAwayStore: DeclaredAwayStore? = null,
    // `docs/scheduler/scheduler requirements.md`: the last "user action" on this device in `(from, until)` that no event told
    // the engine of ([userAction]) — the phone's other apps, which only its usage history knows. Asked once, when a break is
    // about to count as taken ([actionToApply]), never polled. Null where every action is told (Windows).
    private val lastActionBetween: ((Long, Long) -> Long?)? = null,
    // The seconds (epoch) of every "user action" on this device in `[from, until)` the platform's own history kept, a stretch
    // the app was closed for included. Read with what [userAction] was told ([keepUserActions]). Null where there is no such history.
    private val actionHistory: ((Long, Long) -> List<Long>)? = null,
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
    /**
     * User 2027-01-01: closes the app at sleep time until the real instant it is given ([onBedtime]). Null — a test, a host
     * that cannot — closes nothing and says nothing.
     */
    private val closeForSleep: ((Long) -> Unit)? = null,
    /**
     * The phone's OS alarm for it: the real instant it is said at, and the real end of the sleep; null cancels it. Null
     * where there is no OS alarm clock: the engine then waits for the instant itself.
     */
    private val scheduleBedtime: ((BedtimeArm?) -> Unit)? = null,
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

    // PRD §15/§17: the start of this device's currently-OPEN active session (null while inactive). It is one half of
    // "is a device unlocked now" ([devicesTpMode]). It only reveals a structural change (a session opened/finalized),
    // never a per-tick edge, so it never triggers a push.
    private val _activeSince = MutableStateFlow<Long?>(null)

    /** Start of this device's open active session (null while inactive). */
    val activeSince: StateFlow<Long?> = _activeSince.asStateFlow()

    // PRD §15: the end of this device's LAST FINALIZED session — the locally-observed start of a pause the
    // derived gaps ([_inactivityGaps]) may not cover yet, because a derive only runs at the sync moments.
    // The UI pairs it with the now-line (or, once the user is back, the reopened session's start) to render
    // the "Inactivity" band growing live behind an advancing now-line: display-only, non-syncing, moved only by a structural session event (a finalize),
    // never per tick. Deliberately NOT cleared when a session reopens (the band would flicker out until the
    // next derive re-covers the pause); instead the first derive that completes with a session open again
    // retires it (see [refreshDerivedPausesNow]) — so a stale local presumption can never outlive the
    // server's account-wide answer, which may legitimately exclude the window (a peer was active).
    // A journey is being walked ([sweepNowLineTo] over a stretch the program slept or did not run in): where it is, and where this
    // device was unlocked meanwhile, by its OS record.
    private var walking = false
    private var walkedTo = 0L
    private var journeyUnlocked: List<TaskTimeRange> = emptyList()
    private var journeyPlansCostMillis = 0L

    // The line of a journey is where it lands: what changed there is answered by the landing ([sweepNowLineTo]).
    private var landing = false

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

    // Where this device was associated with the account signed in (`DeviceAssociation`), refreshed with [activeSessions].
    private val _ownAssociated = MutableStateFlow(listOf(TaskTimeRange(Long.MIN_VALUE, Long.MAX_VALUE)))

    /** Where this device was associated with the account signed in: its own OS record counts for the account there. */
    val ownAssociated: StateFlow<List<TaskTimeRange>> = _ownAssociated.asStateFlow()

    /** The id this device's activity rows are kept under (its OS record's: [DeviceAssociation.osUnlockDeviceId] of it). */
    val ownDeviceId: String get() = activeSessionDeviceId

    // PRD §15 server-derived pauses: this device's currently-open active session (null while inactive), tracked
    // in the LOCAL store only. Mutated only under [activeSessionMutex] because the beat loop, the debug
    // forced-inactivity flip ([setDebugForcedInactive]), and [freshenOpenSession] all advance it.
    private var currentSession: ActiveSessionRecord? = null
    private val activeSessionMutex = Mutex()

    // One at a time, in the order they are asked for: a later record is never overwritten by an earlier one.
    private val storeWrites: CoroutineDispatcher? = storeDispatcher?.limitedParallelism(1)

    /**
     * [write] queued behind the display. On a scope of its own: a write asked for is done though the engine is cancelled
     * meanwhile. One the process ends before is lost whole (each is one transaction), and the next start walks from
     * the record before it.
     */
    private fun queueStoreWrite(write: () -> Unit) {
        val writes = storeWrites ?: return write()
        CoroutineScope(writes).launch { write() }
    }

    /** [write] done, off the frame loop, when this returns: for rows read back from the store right after. */
    private suspend fun awaitStoreWrite(write: () -> Unit) {
        val writes = storeWrites ?: return write()
        withContext(NonCancellable + writes) { write() }
    }

    // Debug "simulate pause + leap": while true, every screen-activity sample reads INACTIVE, exactly as if
    // the user had walked away — the active-session beat finalizes the open session (so a pause derives),
    // presence stops announcing, and the pose-finish gate sees the screen off. Set around the accelerated
    // leap by the desktop debug control, and on a linked phone by the time-link frames' inactive flag.
    private var debugForcedInactive = false

    // PRD §15: whether the gateway was signed in at the last sync moment. Only the signed-out→signed-in EDGE
    // matters — it is what starts the `t_a` presence tick at login rather than at the next 30-s activity beat
    // (see the sync-moment collector in [start]). Starts false so a startup auto-login counts as the edge.
    private var lastKnownSignedIn = false

    // PRD §8: the stretches this device was declared away for with the "I'm away" button, until it was replaced by
    // "ping this time" (2026-12-12). Read from the store for the calendar's layer over that past; none is added.
    val declaredAwaySpans: StateFlow<List<TaskTimeRange>> = MutableStateFlow(loadPersistedAwaySpans()).asStateFlow()

    /**
     * The last "user action" not applied yet ([userAction]), or `Long.MIN_VALUE`.
     */
    private val pendingAction = MutableStateFlow(Long.MIN_VALUE)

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
        /** What they were read from, and what of it was read ([SchedulerDomain.breaksReadOf]). */
        @Volatile var state: SchedulerState,
        private val read: List<Any?>,
        val periods: List<org.example.project.scheduler.domain.RestrictivePeriod>,
        /** What the breaks are placed by, of [periods] ([org.example.project.scheduler.domain.BreakMachine.aroundOf]). */
        val around: org.example.project.scheduler.domain.EyeBreaks.Around,
        val specs: List<DynamicPeriods.Spec>,
        val validUntilMillis: Long,
        val passed: List<org.example.project.scheduler.domain.BreakMachine.Rest>,
        /** The mode they were read in, where a rule of the user's reads it. */
        val mode: Int?,
    ) {
        fun holdsFor(state: SchedulerState, nowMillis: Long, passed: List<org.example.project.scheduler.domain.BreakMachine.Rest>, mode: Int?): Boolean {
            if (nowMillis >= validUntilMillis || this.mode != mode || this.passed !== passed && this.passed != passed) return false
            if (this.state !== state) {
                if (SchedulerDomain.breaksReadOf(state) != read) return false
                this.state = state
            }
            return true
        }
    }

    @Volatile
    private var breakInputs: BreakInputs? = null

    // The break machine's next armed trigger ([org.example.project.scheduler.domain.BreakMachine.nextEventMillis]):
    // before it, a move of the line changes nothing and costs one comparison.
    private var nextBreakTriggerMillis: Long = Long.MIN_VALUE

    // Where the next break a mode refuses at the chip falls due ([advanceBreaks]): it is pushed on from there, and the plan, laid
    // around it, is laid again.
    private var refusedDueMillis: Long = Long.MAX_VALUE

    // The user was told of the break that is due while the mode refuses it: once, until it is no longer due or one was cut.
    private var dueTold = false

    /**
     * Bumped when the break machine is re-armed from OUTSIDE the cue sweep ([rebuildBreaksFromHistory]): the sweep
     * collects it, so the step the re-arming asks for is taken at once rather than at the next instant something else
     * wakes the sweep. Inside the sweep's own step, clearing [nextBreakTriggerMillis] is enough — it steps right there.
     */
    private val breakMachineRearmed = MutableStateFlow(0L)

    // The machine's transitions the cue sweep has not announced yet, each with the mode the line was in: a
    // break crossed with every device locked is not announced ([DynamicPeriods.breaksAreNotifiedAt]).
    private val pendingBreakCues = ArrayList<Pair<org.example.project.scheduler.domain.BreakMachine.Event, Int>>()

    // The RAW platform lock signal ([screenActive], unmasked by the debug leap) as of the last
    // sample ([noteScreenSignal]). A
    // MutableStateFlow rather than a plain field because the two samplers sit on different threads: the
    // active-session beat is on the engine scope, while [onPlatformActivityChanged] is called straight from the
    // OS notification thread (the Win32 session listener, Android's broadcast receiver). Null until the first
    // sample, so an engine that starts on a locked device has no phantom edge to answer.
    private val lastScreenSignal = MutableStateFlow<Boolean?>(null)

    /**
     * **the instants at which what the OS recorded about this
     * device's screen can have changed** — a lock or an unlock the platform announced, a wake from device sleep. A
     * counter, so that each one is an event a reader can wait on.
     *
     * It is what the reader of the OS lock history is armed by — the calendar's layers (`App.kt`) — in place of a timer: the history only grows at these instants, and the read costs a process launch.
     */
    private val _screenEdges = MutableStateFlow(0L)
    val screenEdges: StateFlow<Long> = _screenEdges.asStateFlow()

    private fun noteScreenEdge() {
        // From the platform's own notification thread as well as the engine's: an atomic bump.
        _screenEdges.update { it + 1 }
        // The phone's sessions are its foreground: what it was unlocked for in other apps is only in its OS record, read
        // at each lock and unlock. A computer's sessions cover every unlock while the app runs: its launch reads the rest.
        if (deviceKind == DeviceKind.Phone) recordOsUnlocksLater()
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
     * calendar is open. Past what the script in force places the window draws the instantaneous scheduler's schedule
     * ([SchedulerDomain.instantDisplayPlan]), so looking further asks for no run; the end is told to the account's other
     * devices, for the one that plans ([PeerCapability.displayedEndMillis]).
     */
    fun setCalendarHorizon(endMillis: Long?) {
        _calendarHorizonEndMillis.value = endMillis
        anticipation?.shownFurther()
    }

    /** How far a run goes when nothing else bounds it: the ceiling where the work budget decides, else a week. */
    private val defaultReach: Long
        get() = if (planReachByWork) SchedulerDomain.PLAN_REACH_CEILING_MILLIS else SchedulerDomain.SCHEDULE_HORIZON_MILLIS

    /** What the last run from scratch that ENDED here cost in wall time, and when it ended (read by `GeneratedScriptsProbe`). */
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

    // PRD §15 (20s look-away) / wind-down bookkeeping; survives a collectLatest restart like the old remember.
    private var announcedStarts = setOf<Long>()
    private var pendingEnds = setOf<Long>()

    // The look-away announced was cut by an action and has not started again yet: its "resume" is still to come.
    private var resumeOwed = false
    private var announcedWindDowns = setOf<Long>()
    // User rule 2026-10-15: the periods' notices already said, by [RuleProgram.PeriodNotice.id], to the instant due.
    private var announcedNotices = mapOf<String, Long>()

    // The next eye break the machine foresees ([breakNoticesAhead]), by what it was read from; how far its notices were looked
    // at, and when each lead was last told.
    private var breaksRead: Triple<Any, Any, List<org.example.project.scheduler.domain.BreakMachine.Placed>>? = null
    private var breakNoticesThrough: Long? = null
    private val breakNoticeTold = HashMap<Long, Long>()

    // The sets of guided blinks ahead ([blinkSetsRead]), by what they were read from; how far they were looked at, the one last
    // told of, and those the cue sweep has still to tell.
    private class BlinksRead(val machine: Any, val inputs: Any, val panels: Any, val done: Any, val styles: Any, val goal: Any, val automatic: Boolean, val sets: List<Long>)
    private var blinksRead: BlinksRead? = null
    private var blinksThrough: Long? = null
    private var blinksTold = Long.MIN_VALUE
    private val pendingBlinks = ArrayList<Long>()
    private val _blinkSetsAhead = MutableStateFlow<List<Long>>(emptyList())

    /** Where the guided blinks of the day the line is in are, those done left out: what the calendar draws is what rings. */
    val blinkSetsAhead: StateFlow<List<Long>> = _blinkSetsAhead
    // PRD §15 (5/15-min rest-pose notification): the placed START already announced per rest-pose title, so a
    // break fires once when the now-line reaches it and never again. The key is stable because the recurrence
    // bars pin the start (ADR 0003) — it was an anchored due precisely because an owed pose used to drag along
    // the now-line and had no stable drawn start to key on. See [launchCueSweep].
    private var sidePoseNotifiedDue = mapOf<String, Long>()
    private var manualLookAwayJob: Job? = null

    // The set of guided blinks asked for by the break last announced ([startBlinkSet]), and whether its tones are sounding.
    private var blinkSet: Job? = null

    @Volatile
    private var blinkTones = false

    // The last action told on this device, and the last one a peer's rows brought: the tones are the last used device's.
    @Volatile
    private var lastHandsMillis = Long.MIN_VALUE

    @Volatile
    private var lastPeerActionSecond = Long.MIN_VALUE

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
        // The devices' mode, for the user's own mode rules. Read at fill time from the same account-wide pause the calendar draws ([tpModeNow]).
        SchedulerReducer.tpMode = { tpModeNow() }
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
        cueSweep.startAt(clock.nowMillis(), (clock as? SimAppClock)?.speed ?: 1.0, clockGeneration())
        val gap = notRunningGap()
        startedAfter = gap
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
     * `docs/scheduler/scheduler requirements.md` l. 3, 86, 114, 126).
     *
     * l. 3: the chip is where it would have been had it moved while the program slept — at the clock. l. 86: the line
     * at the chip is then the instantaneous scheduler's to answer, at once. l. 114: every calculation but the rules
     * generator's run is instantaneous for the state of the line — the display goes on, then shows its result as if
     * it had been at once.
     *
     * So: the instantaneous scheduler's ten seconds are laid FIRST, on the line as loaded; the window is held on that
     * ([TaskSchedulerViewModel.holdDisplay]: the now-line and the calendar go on with the clock, and what is dispatched
     * from outside waits); the walk ([catchUpAfterNotRunning]) runs OFF the main thread; the line it lands on gets its ten
     * seconds; then the held intents are reduced and the window shows it.
     *
     * Until then the walk ran on the engine's scope — the main thread — and never yielded: the window froze for all of
     * it (7.5 s on a copy of the release account closed 26 h).
     */
    private suspend fun catchUpBehindTheDisplay(lastLine: Long, now: Long) {
        org.example.project.perf.InstantTrace.mark(org.example.project.perf.InstantTrace.INSTANT_STARTED)
        // On the line as loaded, and nothing else: the breaks are not rebuilt from the history up to the clock here, or the
        // walk would set out from a machine already at its end.
        instantTenSeconds(rebuildBreaks = false)
        // (a few milliseconds on Windows; the display goes on meanwhile)
        val unlocked = unlockedMeanwhile(lastLine, now)
        vm.holdDisplay(TaskSchedulerViewModel.HeldDisplay(vm.state.value, _frozenBreaks.value))
        try {
            awakeFrom(now)
            landingOwed = false
            catchingUpOffThread = true
            try {
                // Off the main thread on [planDispatcher] (the production hosts pass [Dispatchers.Default]); a host that passes
                // none (the tests' virtual time) walks on the engine's scope, as the instant fills run there.
                val walkOn = planDispatcher
                if (walkOn == null) catchUpAfterNotRunning(lastLine, now, unlocked) else withContext(walkOn) { catchUpAfterNotRunning(lastLine, now, unlocked) }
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
        launchAdvanceTick()
        launchRuleChangeReschedule()
        launchScriptRuns()
        launchPendingRescheduleOnSwitch()
        startCoordinator()
        launchTpModeReschedule()
        launchModeSwitches()
        launchScreenOnEdits()
        launchUserActions()
        // PRD §15 / docs/invariants/screen-breaks.md "each fires exactly once, in order": ONE now-line sweep drives the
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
        recordOsUnlocksLater()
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
        launchBedtime()
    }

    // ----- Sleep time (user 2027-01-01) ----------------------------------------------------------------------

    /** What the OS is armed with: when to say it, and when the sleep ends, in real time. */
    data class BedtimeArm(val atMillis: Long, val wakeMillis: Long)

    private var armedBedtime: BedtimeArm? = null

    private fun closesHere(devices: org.example.project.scheduler.domain.BedtimeDevices): Boolean = when (devices) {
        org.example.project.scheduler.domain.BedtimeDevices.Every -> true
        org.example.project.scheduler.domain.BedtimeDevices.Phone -> deviceKind == DeviceKind.Phone
        org.example.project.scheduler.domain.BedtimeDevices.Off -> false
    }

    /** The next "sleep" block to be told of, and the instant up to which the clock was compared with it. */
    private var nextSleep: TaskTimeRange? = null
    private var bedtimeComparedMillis = 0L

    /**
     * Two minutes before the next "sleep" block of the calendar ([org.example.project.scheduler.domain.Bedtime.nextSleep]).
     * The block is looked for when what lays the blocks changes, and again once one is passed: a tick only compares the
     * clock with it, and never cuts the search short. Only an instant CROSSED while the app runs counts, so an app opened in
     * the night stays open, and one crossed too long ago (the machine slept) is let go.
     */
    private fun launchBedtime() {
        if (closeForSleep == null) return
        val lead = org.example.project.scheduler.domain.Bedtime.LEAD_MILLIS
        val searches = MutableStateFlow(0)
        bedtimeComparedMillis = clock.nowMillis()
        scope.launch {
            val blocks = vm.state.distinctUntilChanged { a, b ->
                a.sleep == b.sleep && a.panels === b.panels && a.hiddenPanels === b.hiddenPanels &&
                    a.periodKindConfig === b.periodKindConfig && a.userRules == b.userRules && a.bedtimeDevices == b.bedtimeDevices
            }
            combine(blocks, searches) { st, _ -> st }.collectLatest { st ->
                // From what was compared last, not from now: a block whose instant comes while it is looked for is not missed.
                val from = bedtimeComparedMillis
                nextSleep = if (!closesHere(st.bedtimeDevices)) null else {
                    withContext(planDispatcher ?: kotlin.coroutines.EmptyCoroutineContext) {
                        org.example.project.scheduler.domain.Bedtime.nextSleep(st, from, tz)
                    }
                }
                if (scheduleBedtime != null) {
                    armBedtime(nextSleep?.let { BedtimeArm(realInstantFor(it.startEpochMillis - lead), realInstantFor(it.endEpochMillis)) })
                }
            }
        }
        scope.launch {
            var generation = clockGeneration()
            _nowMillis.collect {
                val now = clock.nowMillis()
                val leaped = generation != clockGeneration() || now < bedtimeComparedMillis
                generation = clockGeneration()
                bedtimeComparedMillis = now
                val due = nextSleep?.takeIf { it.startEpochMillis - lead <= now }
                // A clock the debug panel set elsewhere crossed nothing.
                if (leaped || due != null) {
                    nextSleep = null
                    searches.value++
                }
                // Where the OS holds the alarm, it is the one that says it ([onBedtime]).
                if (due == null || leaped || scheduleBedtime != null) return@collect
                val speed = (clock as? SimAppClock)?.speed ?: 1.0
                val late = (now - (due.startEpochMillis - lead)) / speed.coerceAtLeast(1.0)
                if (late <= ALARM_FRESH_MILLIS) scope.launch { onBedtime(realInstantFor(due.endEpochMillis)) }
            }
        }
    }

    private fun armBedtime(next: BedtimeArm?) {
        val held = armedBedtime
        // The real instants of a simulated clock are recomputed per call: a second's drift is no other night.
        if (held == next || held != null && next != null && kotlin.math.abs(held.atMillis - next.atMillis) < 1_000L &&
            kotlin.math.abs(held.wakeMillis - next.wakeMillis) < 1_000L
        ) return
        armedBedtime = next
        scheduleBedtime?.invoke(next)
    }

    /**
     * It is sleep time: said, then the app closes until [wakeMillis], a real instant — or until [REOPEN_LEAD_MILLIS] before
     * what rings next, where no OS alarm clock rings it in the app's place. What is playing stops first, so it is heard, and
     * what is not written yet is written before closing.
     */
    suspend fun onBedtime(wakeMillis: Long) {
        val close = closeForSleep ?: return
        if (!closesHere(vm.state.value.bedtimeDevices)) return
        org.example.project.scheduler.platform.AudioPlayer.current.stop()
        notifyUser(org.example.project.scheduler.domain.Bedtime.TITLE, org.example.project.scheduler.domain.Bedtime.MESSAGE, spoken = org.example.project.scheduler.domain.Bedtime.MESSAGE)
        delay(BEDTIME_SPEECH_MILLIS)
        withContext(storeWrites ?: kotlin.coroutines.EmptyCoroutineContext) { runCatching { vm.flush() } }
        close(listOfNotNull(wakeMillis, if (hasOsAlarmClock) null else nextRingMillis()?.let { it - REOPEN_LEAD_MILLIS }).min())
    }

    private fun nextRingMillis(): Long? {
        val now = clock.nowMillis()
        val state = vm.state.value
        return listOfNotNull(AlarmDomain.nextOccurrence(state.alarms, now, tz)?.instant, TimerDomain.nextOccurrence(state.timers, now)?.instant)
            .minOrNull()?.let(::realInstantFor)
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
     * Per docs/invariants/screen-breaks.md the trigger is a pure function of the boundary instants the clock crossed: the ring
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
    // re-press "Sleep" after briefly reopening the app during the night.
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

    // ---- § *frozen past*: the Sleep period the line crossed ---------------------------------------------------------
    //
    // `default constraints and optimization goals.md`: `kept: "sleep"`; the line behind the chip never changes. So a Sleep period the line
    // crosses stays behind it as the period it was, whatever the devices did meanwhile: a "user action" in it is a point
    // ([userAction]), not the end of the night.

    // Where the line was at the last freeze, and the armed trigger: the end of the Sleep period it is in or will next reach.
    private var sleepWalkAtMillis: Long? = null
    private var sleepFreezeAtMillis = Long.MAX_VALUE

    /** A journey starts at [fromMillis]: what it walks is measured from there, not from its first step. */
    private fun sleepWalkStartsAt(fromMillis: Long) {
        val at = sleepWalkAtMillis
        if (at == null || at > fromMillis) {
            sleepWalkAtMillis = fromMillis
            sleepFreezeAtMillis = nextSleepEndAfter(fromMillis)
        }
    }

    /**
     * The line moved to [now] ([interpretTo]). Before the armed trigger this is one comparison; at the end of a Sleep
     * period the schedule's window behind the line is frozen ([SchedulerIntent.MaterializePastSleep], which drops what is
     * already recorded and sub-minute slivers).
     */
    private fun freezeSleepBehindLine(now: Long) {
        val from = sleepWalkAtMillis ?: return sleepWalkStartsAt(now)
        if (now < sleepFreezeAtMillis) return
        val sleep = vm.state.value.sleep
        if (sleep != null && now > from) {
            // (from the window's own start: a line that set out inside the night has the whole of it behind)
            val crossed =
                SchedulerDomain.sleepRegions(sleep, from, now, tz).mapNotNull {
                    TaskTimeRange(it.startEpochMillis, minOf(it.endEpochMillis, now)).takeIf { r -> r.endEpochMillis > r.startEpochMillis && r.endEpochMillis > from }
                }
            if (crossed.isNotEmpty()) vm.dispatchNow(SchedulerIntent.MaterializePastSleep(crossed))
        }
        sleepWalkAtMillis = now
        sleepFreezeAtMillis = nextSleepEndAfter(now)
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
     * `docs/scheduler/scheduler requirements.md`: *"'user action' is at the now line chip if and only if the user is doing
     * an action on a device logged in this account, or uses the 'ping this time' button"*. **The user acted, now** — told
     * by the platform's own input events (never polled) and by the button. Any thread, at any rate: where the line is in
     * no rest it changes nothing and costs a look at the break machine; in one, the last action is kept and applied at the
     * line's next step ([advanceBreaks]), at most once every [USER_ACTION_STEP_MILLIS]. Only the time is kept.
     */
    fun userAction(atMillis: Long = clock.nowMillis()) {
        noteUserAction(atMillis.floorDiv(1000))
        lastHandsMillis = maxOf(lastHandsMillis, atMillis)
        if (blinkTones) stopBlinkSet("the user acted")
        if (!inRest(atMillis)) return
        pendingAction.value = atMillis
    }

    /**
     * `docs/scheduler/calendar requirements.md` § *User actions on devices*: where the user acted on the devices of the
     * account — this one as they act, the others as a reconcile brings their rows. What the calendar draws, and what the
     * past is walked again with ([replayPastBreaks]).
     */
    val userActions = org.example.project.scheduler.domain.AccountActions()

    // Told since the last [keepUserActions]; the last second told, so that a second costs one look however many inputs it has.
    private val actionsToKeep = MutableStateFlow<List<Long>>(emptyList())

    @Volatile
    private var lastActionSecond = Long.MIN_VALUE

    private fun noteUserAction(second: Long) {
        if (second == lastActionSecond) return
        lastActionSecond = second
        if (userActions.add(listOf(second)).isNotEmpty() && activeSessionStore != null) actionsToKeep.update { it + second }
    }

    private val keepingActions = Mutex()
    private var openActionRow: ActiveSessionRecord? = null
    private var actionHistoryReadThrough: Long? = null

    /**
     * Writes what this device's user did since the last call as rows ([org.example.project.scheduler.domain.UserActions]):
     * called by what writes the session's end already and by a derive, never by a timer of its own. Where the platform keeps
     * a history of its own, it is read here at most once per [ACTION_HISTORY_EVERY_MILLIS], from the last row on — so the
     * stretch the app was closed for is there from the first derive.
     */
    private suspend fun keepUserActions(now: Long) {
        val store = activeSessionStore ?: return
        if (actionHistory == null && actionsToKeep.value.isEmpty()) return
        keepingActions.withLock {
            val read = actionHistoryReadThrough
            if (actionHistory != null && read != null && now - read < ACTION_HISTORY_EVERY_MILLIS) return
            withContext(Dispatchers.Default) {
                runCatching {
                    val id = org.example.project.scheduler.domain.DeviceAssociation.actionsDeviceId(activeSessionDeviceId)
                    val open =
                        openActionRow?.takeIf { it.deviceId == id }
                            ?: store.loadUserActionRows(now - org.example.project.scheduler.domain.UserActions.SERVER_KEPT_MILLIS).lastOrNull { it.deviceId == id }
                    val history =
                        actionHistory?.let { ask ->
                            val from = read ?: (open?.let { (org.example.project.scheduler.domain.UserActions.secondsOf(it).lastOrNull() ?: (it.startMillis / 1000)) * 1000 + 1000 }
                                ?: (now - org.example.project.scheduler.domain.UserActions.SERVER_KEPT_MILLIS))
                            actionHistoryReadThrough = now
                            runCatching { ask(from, now) }.getOrDefault(emptyList())
                        }.orEmpty()
                    val told = actionsToKeep.getAndUpdate { emptyList() }
                    if (told.isEmpty() && history.isEmpty()) return@runCatching
                    val rows = org.example.project.scheduler.domain.UserActions.grown(open, id, told + history, SystemAppClock.nowMillis())
                    if (rows.isEmpty()) return@runCatching
                    store.saveActiveSessions(rows)
                    openActionRow = rows.last()
                }.onFailure { Diagnostics.log("user actions: could not be kept (${it.message})") }
            }
        }
    }

    // The rows [readUserActions] has read, and the account they are of.
    private val readActionRows = HashSet<Pair<String, Long>>()
    private var actionsAccount: String? = null

    /**
     * The account's rows of actions not read yet, into [userActions]: of the 90 days kept the first time, then of what a
     * reconcile can bring. Returns the seconds of the PEERS' among them.
     */
    private fun readUserActions(now: Long, account: String?, log: List<org.example.project.scheduler.persistence.DeviceAccountEntry>): List<Long> {
        val store = activeSessionStore ?: return emptyList()
        val rowsKept = org.example.project.scheduler.domain.UserActions
        val association = org.example.project.scheduler.domain.DeviceAssociation
        if (account != actionsAccount && readActionRows.isNotEmpty()) {
            readActionRows.clear()
            userActions.clear()
            lastPeerActionSecond = Long.MIN_VALUE
        }
        val first = readActionRows.isEmpty()
        actionsAccount = account
        if (first) store.deleteUserActionRowsBefore(now - rowsKept.KEPT_MILLIS)
        val since = now - if (first) rowsKept.KEPT_MILLIS else rowsKept.SERVER_KEPT_MILLIS + 24 * 60 * 60_000L
        val own = association.actionsDeviceId(activeSessionDeviceId)
        val rows =
            association.rowsForAccount(store.loadUserActionRows(since), activeSessionDeviceId, log, account)
                .filter { (it.deviceId to it.startMillis) !in readActionRows }
        // This device's own row in progress goes on growing: what it gains is noted as it happens, or read here again.
        rows.forEach { if (it.deviceId != own || rowsKept.isClosed(it.startMillis, now)) readActionRows += it.deviceId to it.startMillis }
        val peers = rows.filter { it.deviceId != own }.flatMap(rowsKept::secondsOf)
        userActions.add(rows.filter { it.deviceId == own }.flatMap(rowsKept::secondsOf) + peers)
        peers.maxOrNull()?.let { lastPeerActionSecond = maxOf(lastPeerActionSecond, it) }
        return peers
    }

    /** Is there no "exhausting the eyes" at the line, where an action puts it? */
    private fun inRest(at: Long): Boolean =
        _frozenBreaks.value?.machine?.let { org.example.project.scheduler.domain.BreakMachine.restsAt(it, at, breakInputs?.around ?: org.example.project.scheduler.domain.EyeBreaks.Around()) } == true

    /** The pending action is applied by a step of the cue sweep, woken here: at once for the first, then paced. */
    private fun launchUserActions() = scope.launch {
        pendingAction.collect {
            if (it == Long.MIN_VALUE) return@collect
            breakMachineRearmed.update { n -> n + 1 }
            tickDelay(USER_ACTION_STEP_MILLIS)
        }
    }

    /**
     * PRD §11: the left-menu **Notifications** switch and the `Ctrl+Shift+Alt+N` chord — the same lever from
     * two places.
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
     * PRD §15: sample the RAW platform lock signal. An edge (a lock, an unlock) is the platform's own event, reaching the
     * engine through [onPlatformActivityChanged]: the OS lock history has a new entry to be read.
     */
    private fun noteScreenSignal(now: Long = clock.nowMillis()) {
        val signal = screenActive()
        val previous = lastScreenSignal.getAndUpdate { signal }
        if (previous != null && previous != signal) {
            noteScreenEdge()
            // Unlocking is an action of the user's that the input hooks do not see (it happens on the lock's own screen).
            // (a phone's screen goes off by itself long before a set ends, and that is told from no lock of the user's)
            if (signal) userAction(now) else if (deviceKind != DeviceKind.Phone) stopBlinkSet("device locked")
        }
    }

    // PRD §15: "is anybody WORKING AT this device" — the presence reading. The real platform sensor,
    // overridden to inactive while the debug leap forces it ([setDebugForcedInactive]). It answers the active session, the
    // `t_a` presence heartbeat and the devices' mode.
    private fun effectiveScreenActive(): Boolean = !debugForcedInactive && screenActive()

    // PRD §15: "may this device SAY anything" — the output reading. A LOCKED device says nothing: its user cannot see a notification or be spoken to, which
    // is why the break-over cue for a locked device is the server's push and not the app's own sweep
    // (`docs/PAUSE_CUE_DELIVERY.md`). The debug leap masks it, because it simulates a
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
     * *"If the program was put to sleep, when it wakes up, the chip is at the position it would have been if it had moved
     * continuously while the program was asleep"* (`scheduler requirements.md`): the line walks it over the plan in force, in the
     * modes that are on, the device locked but where its OS recorded it [unlocked] ([machineMode]). What another device did
     * there corrects it when its rows are read ([replayPastBreaks]).
     */
    fun reportTimeGap(sleepStart: Long, sleepEnd: Long, unlocked: List<TaskTimeRange> = emptyList()) {
        journeyUnlocked = unlocked
        // The run in flight, if any, waits for the landing, and the step it was in is dropped (R81, [holdRunThroughSleep]).
        holdRunThroughSleep()
        // scripts/collect-diagnostics.bat: a wake is the event that explains most post-wake anomalies (a break
        // owed at the line, a hole in the records), and nothing logged it at all before. Once per wake.
        Diagnostics.log(
            "device sleep ${(sleepEnd - sleepStart) / 60_000}min " +
                "(${Diagnostics.formatInstant(sleepStart)} → ${Diagnostics.formatInstant(sleepEnd)}): " +
                "now-line walked over it",
        )
        try {
            sweepNowLineTo(sleepStart, sleepEnd, journey = true)
        } finally {
            // (a walk that never landed lets a held run go on all the same)
            sleptRun = null
            wakeGate?.complete(Unit)
            wakeGate = null
        }
    }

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
     * A [journey] (a stretch the program slept or did not run in) searches nothing: the line walks the rules it already
     * holds, and past the front their repeating part unrolled ([SchedulerIntent.ExtendSchedule.unrollOnly]). The run of the
     * generator that follows belongs to the landing, through [requestReschedule] like every other one. Where who is at the chip
     * depends on the mode, what is walked is what the instantaneous scheduler gives in the mode the chip goes in ([planJourney]).
     */
    private fun sweepNowLineTo(fromMillis: Long, toMillis: Long, journey: Boolean = false) {
        if (toMillis <= fromMillis) return
        val previous = walking
        var steps = 0
        var widened = false
        // How far the rules the journey walks reach.
        var plannedUntil = Long.MAX_VALUE
        try {
            var cursor = fromMillis
            sleepWalkStartsAt(fromMillis)
            // Where the mode changes on the way, for who the mode lets be there.
            var turns = emptyList<Long>()
            if (journey) {
                livedUntil(fromMillis)
                walkedTo = fromMillis
                walking = true
                journeyPlansCostMillis = 0L
                turnBreaks(fromMillis)
                if (planJourney(fromMillis, toMillis)) turns = modeEdges(fromMillis, toMillis).filter { it > fromMillis && it < toMillis }
                plannedUntil = unrollJourney(cursor, toMillis)
            }
            while (cursor < toMillis) {
                // The rules at the line, so a journey crossing a task-tree keyframe steps by the minimum in
                // force there rather than the one it set out with (ADR 0008).
                val step = SchedulerDomain.sweepStepMillis(vm.state.value, cursor) ?: (toMillis - cursor)
                val budget = (MAX_SWEEP_STEPS - steps).coerceAtLeast(1)
                val even = (toMillis - cursor + budget - 1) / budget
                if (even > step) widened = true
                if (journey && cursor >= plannedUntil) plannedUntil = unrollJourney(cursor, toMillis)
                // A step never passes the plan's front either: the line walks over the plan, and the plan can only be
                // extended from where the line is.
                val turn = turns.firstOrNull { it > cursor } ?: Long.MAX_VALUE
                val next = minOf(toMillis, cursor + maxOf(step, even, 1L), minOf(plannedUntil, turn))
                cursor = next
                if (journey) walkedTo = cursor
                advanceTo(cursor)
                if (cursor == turn && planJourney(cursor, toMillis)) plannedUntil = unrollJourney(cursor, toMillis)
                steps++
            }
            if (journey) livedUntil(toMillis)
        } finally {
            walking = previous
        }
        if (journey) {
            // (what the landing plans is planned below)
            landing = true
            try { turnBreaks(toMillis) } finally { landing = false }
        }
        // The landing: the line is back in the live mode, whose plan applies from the arrival on. A run the program slept
        // in resumes there; otherwise the landing re-plans.
        if (journey && !resumeAfterSleep(toMillis)) {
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
     * *"if 1 mode transition happened, then run the generator again"*: the line, walked over a stretch the program did not run in,
     * goes over to another mode at [lineMillis], or to the end of what the last plan places. Planned only where who may be at the
     * chip depends on the mode: a rule of the user's reads it, or a task that needs no screen may take the place of one that does.
     * By the instantaneous scheduler: the time a search takes is what a program that did not run did not have. False: it is not planned.
     */
    private fun planJourney(lineMillis: Long, journeyEndMillis: Long): Boolean {
        val state = vm.state.value
        if (!state.automaticSchedule || !state.script.runsAgainOnModeChange) return false
        if (!org.example.project.scheduler.domain.UserRules.readTheMode(state) && !SchedulerDomain.hasLeafOffScreen(state) && SchedulerDomain.lessIntensiveTasks(state).isEmpty()) return false
        if (journeyPlansCostMillis > JOURNEY_PLANS_COST_MILLIS) return false
        val mark = TimeSource.Monotonic.markNow()
        val cap = minOf(journeyEndMillis + SchedulerDomain.PROGRESSIVE_FIRST_STAGE_MILLIS, lineMillis + JOURNEY_PLAN_STEP_MILLIS)
        // (the plan a run in flight was extending is replaced: the landing runs the generator from scratch)
        sleptRun = null
        vm.dispatchNow(SchedulerIntent.RefreshSchedule(lineMillis, cap, instant = true))
        journeyPlansCostMillis += mark.elapsedNow().inWholeMilliseconds
        if (journeyPlansCostMillis > JOURNEY_PLANS_COST_MILLIS) Diagnostics.log("journey: no more plans on the way from ${Diagnostics.formatInstant(lineMillis)} on")
        return true
    }

    /**
     * Past the front of the rules the journey walks: their repeating part unrolled out to a day ahead of the line or
     * the arrival plus a first stage, whichever is nearer ([SchedulerIntent.ExtendSchedule.unrollOnly] — nothing is
     * searched); where they do not repeat, a plan of the journey's own ([planJourney]) or nothing. Returns how far the walk may
     * go before asking again.
     */
    private fun unrollJourney(lineMillis: Long, journeyEndMillis: Long): Long {
        val cap = minOf(journeyEndMillis + SchedulerDomain.PROGRESSIVE_FIRST_STAGE_MILLIS, lineMillis + JOURNEY_PLAN_STEP_MILLIS)
        val state = vm.state.value
        val front = SchedulerDomain.planFrontMillis(state, lineMillis)
        if (front > lineMillis) return front
        if (state.scheduleCycle == null) {
            if (!planJourney(lineMillis, journeyEndMillis)) return Long.MAX_VALUE
            return SchedulerDomain.planFrontMillis(vm.state.value, lineMillis).takeIf { it > lineMillis } ?: Long.MAX_VALUE
        }
        vm.dispatchNow(SchedulerIntent.ExtendSchedule(lineMillis, cap, unrollOnly = true))
        return minOf(cap, SchedulerReducer.scheduleHorizonEndMillis(lineMillis)).coerceAtLeast(lineMillis + 1)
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
                // The line is SWEPT from the coarse tick boundary to the wake ([reportTimeGap]);
                // separately, the OS sleep/wake log is queried off-thread for the EXACT pause interval(s) to
                // record and sync (PRD §15) — so a ping that was due mid-pause but never sent (the machine was
                // down) becomes an exact gap other devices can pull. The journey's own cover is the tick
                // boundaries, which strictly CONTAIN the suspension, so it can only over-claim the ~30 s before
                // the machine went down — the same span the OS log is asked about.
                // The session the device slept through ends where it was last bounded (before the sleep) and a
                // new one opens at the wake — what the beat's own real-time gap test used to do (the phone's
                // lease loop still does it for itself).
                if (deviceKind != DeviceKind.Phone) {
                    noteScreenSignal(now)
                    advanceActiveSession(now, effectiveScreenActive(), suspended = true)
                }
                // (a phone is used with the app asleep; a computer is asleep with it)
                val unlocked = if (deviceKind == DeviceKind.Phone) unlockedMeanwhile(lastClockTick, now) else emptyList()
                // …and what the OS recorded over the sleep is there to be read now.
                noteScreenEdge()
                reportTimeGap(lastClockTick, now, unlocked)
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
    //    the debug flip, the sign-in edge, and the one sample below for the launch itself;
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
            // Re-read the raw lock signal first: an unlock is an action of the user ([noteScreenSignal]).
            noteScreenSignal()
            advanceActiveSession(clock.nowMillis(), effectiveScreenActive(), suspended)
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
     * ([onPlatformActivityChanged]); this is the safety net for a notification the platform
     * dropped, and costs two reads. Only a DISAGREEMENT goes through [advanceActiveSession] — the ordinary case
     * writes one row and publishes nothing, where the beat re-published the whole row list every thirty seconds
     * and recomputed the break dues with it.
     */
    private suspend fun boundOpenSession(now: Long, realNow: Long) {
        keepUserActions(now)
        val active = effectiveScreenActive()
        val open = activeSessionMutex.withLock { currentSession }
        if (active != (open != null)) {
            noteScreenSignal(now)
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
            awaitStoreWrite { activeSessionStore?.saveActiveSessions(listOf(updated)) }
        }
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
        keepUserActions(now)
        val back = active && currentSession == null && _inactiveSince.value != null
        val before = _inactiveSince.value to _activeSince.value
        activeSessionMutex.withLock {
            val open = currentSession
            if ((suspended || !active) && open != null) {
                // Seen to lock, it ends here; a phone's no later than what it claimed; one the device slept through, where the
                // app is last known awake: its last bound, or the last step of the breaks.
                val known = minOf(open.endMillis, now)
                val end = when {
                    suspended -> maxOf(known, _frozenBreaks.value?.machine?.takeIf { it.atMillis <= now }?.atMillis ?: known)
                    deviceKind == DeviceKind.Phone -> known
                    else -> now
                }
                val closed = if (end == open.endMillis) open else open.copy(endMillis = maxOf(end, open.startMillis), updatedAtMillis = SystemAppClock.nowMillis())
                finalizeSessionLocked(closed)
                currentSession = null
                // The walk-away instant: the UI's live "Inactivity" tail grows from here (see [inactiveSince]).
                _inactiveSince.value = closed.endMillis
            } else if (!active && open == null && _inactiveSince.value == null && tellsScreenActive) {
                // Launched on a locked device: no session ends, and it is locked all the same.
                _inactiveSince.value = now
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
        // The line changes mode there: at once, not at the next instant something else wakes the sweep.
        if (before != _inactiveSince.value to _activeSince.value) breakMachineRearmed.update { it + 1 }
        // Back at a device: the stretch no device was unlocked over is read off the account's rows from now on.
        if (back) refreshDerivedPauses()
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
    private var sentNextBreak: NextBreakState? = null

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
        val now = clock.nowMillis()
        val st = vm.state.value
        val env = breakEnvNow(st, now)
        val windows = SchedulerDomain.poseWindowsBetween(
            screenBreaks = st.eyeBreaks,
            nowMillis = now,
            basePeriods = env.periods,
            mode = machineMode(now),
            frozen = env.frozen,
        )
        // (a break the user has just cut starts again 1 ms after the line: it is the one the line is in)
        val atLine = now + SAME_INSTANT_MILLIS
        fun dueOf(key: String): Long? {
            val own = windows.filter { it.key == key }
            // The line is in one: it fell due, which the server's `due <= beat_at` gate reads off the constant.
            if (own.any { it.startMillis <= atLine }) return ALREADY_DUE_MILLIS
            return own.minOfOrNull { it.startMillis }?.let { publishableDueMillis(it, now) }
        }
        // Inside a long break every "user action" starts it again, and the other one's due counts from its end: it would move
        // at each, a write each time. What was sent is kept until the line is out, as long as it is still ahead.
        val inBreak = windows.any { it.startMillis <= atLine }
        fun settled(due: Long?, sent: Long?): Long? =
            if (inBreak && due != null && due != ALREADY_DUE_MILLIS && sent != null && sent > now) sent else due
        val next =
            restedAway(
                SchedulerDomain.tpMode(st, anyDeviceUnlocked = false, nowMillis = now),
                fiveMin = dueOf(SchedulerDomain.FIVE_MIN_BREAK_KEY), fifteenMin = dueOf(SchedulerDomain.FIFTEEN_MIN_BREAK_KEY),
            ).let { due ->
                NextBreakState(
                    fiveMinDueMillis = settled(due.fiveMinDueMillis, sentNextBreak?.fiveMinDueMillis),
                    fifteenMinDueMillis = settled(due.fifteenMinDueMillis, sentNextBreak?.fifteenMinDueMillis),
                    // (as long as the next one, where the account's goals are its own: the server counts five minutes otherwise)
                    fiveMinLengthMillis =
                        if (st.eyeGoals == null) null
                        else windows.firstOrNull { it.key == SchedulerDomain.FIVE_MIN_BREAK_KEY }?.let { it.endMillis - it.startMillis } ?: sentNextBreak?.fiveMinLengthMillis,
                )
            }
        sentNextBreak = next
        presence.setNextBreak(next)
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
    private suspend fun finalizeSessionLocked(session: ActiveSessionRecord) {
        persistSessionLocked(session)
    }

    private suspend fun persistSessionLocked(session: ActiveSessionRecord) {
        awaitStoreWrite { activeSessionStore?.saveActiveSessions(listOf(session)) }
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

    /** Where no device of the account was unlocked, as last derived ([org.example.project.scheduler.domain.DeviceAssociation.awayStretches]). */
    private var awayStretches: List<TaskTimeRange> = emptyList()

    /** What the modes left behind the line by it ([org.example.project.scheduler.domain.LineModes.passed]). */
    private var passedAtDerive: List<org.example.project.scheduler.domain.BreakMachine.Rest> = emptyList()

    /** What the user said of the screens behind the line, as last derived ([org.example.project.scheduler.domain.ScreenOnEdits]). */
    private var saidAtDerive: List<org.example.project.scheduler.domain.ScreenOnEdits.Said> = emptyList()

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
     * `docs/scheduler/scheduler requirements.md`: *"one line per account"*, *"Delays in syncing between devices can modify
     * data retroactively"*. **The breaks behind the line from [fromMillis] are walked again from what every device
     * shares** ([SchedulerDomain.replayScreenBreaks]: the state's periods and the account's [pauses], nothing this
     * device observed alone), so every device holds the same past once it holds the same inputs. The record is
     * persisted at once; nothing is announced (it is history); the machine is armed again from where the walk left it.
     */
    private suspend fun replayPastBreaks(fromMillis: Long, until: Long, before: org.example.project.scheduler.domain.FrozenScreenBreaks?, again: Int = 3) {
        val record = _frozenBreaks.value ?: return
        val live = record.machine ?: return
        // Up to where the line is, never past it: what lies ahead of it is the line's to enter, and to announce.
        val now = minOf(until, live.atMillis)
        if (now <= fromMillis) return
        val state = vm.state.value
        val mode = live.baseMode
        // (a week walked again is tens of milliseconds: off the thread that may owe a frame)
        var movedAhead = false
        val step =
            withContext(Dispatchers.Default) {
                val periods = SchedulerDomain.livedEnvironment(state, fromMillis, now, tz, record)
                val actions = ArrayList<Long>()
                userActions.forEachSecond((fromMillis - 60 * 60_000L).floorDiv(1000), now.floorDiv(1000) + 1) { actions += it }
                SchedulerDomain.replayScreenBreaks(state.eyeBreaks, record, fromMillis, now, periods, mode, actions).also { walked ->
                    // The plan was laid around the long breaks ahead: where they moved, it is read again (below).
                    fun ahead(r: org.example.project.scheduler.domain.FrozenScreenBreaks?): List<Long?> {
                        val m = r?.machine ?: return emptyList()
                        val periods = SchedulerDomain.breakEnvironment(state, now, now + SchedulerDomain.SCHEDULE_GOAL_FLOOR_MILLIS, tz, mode = mode, frozen = r, tasks = emptyList()).periods
                        val around = org.example.project.scheduler.domain.BreakMachine.aroundOf(periods)
                        val specs = SchedulerDomain.dynamicPeriodSpecs(state.eyeBreaks, periods)
                        return listOf(org.example.project.scheduler.domain.BreakMachine.dueOf(m, DynamicPeriods.LABEL_5MIN, around, specs))
                    }
                    movedAhead = ahead(before) != ahead(walked.record)
                }
            }
        // The Sleep behind the line, from what every device shares too: the schedule's windows.
        state.sleep?.let { sleep -> vm.dispatchNow(SchedulerIntent.MaterializePastSleep(SchedulerDomain.sleepRegions(sleep, fromMillis, now, tz))) }
        if (movedAhead && !walking) {
            nextBreakTriggerMillis = Long.MIN_VALUE
            breakMachineRearmed.update { it + 1 }
            requestReschedule()
        }
        // The same breaks behind the line: the past agrees, and the machine the line carries stays as it is.
        if (step.added.isEmpty() && step.removed.isEmpty()) return
        // The line moved the record meanwhile: walked again on what it is now. (No later derive would: it finds nothing new to say.)
        if (_frozenBreaks.value !== record) {
            if (again > 0) replayPastBreaks(fromMillis, until, before, again - 1)
            return
        }
        _frozenBreaks.value = step.record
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
        queueStoreWrite {
            runCatching {
                frozenBreakStore?.saveFrozenScreenBreaks(
                    step.added, step.record.untilMillis, step.record.lineMillis,
                    now - SchedulerDomain.SCREEN_BREAK_HISTORY_RETENTION_MILLIS, step.removed, step.record.machine,
                )
            }.onFailure { Diagnostics.log("screen-break history: could not persist (${it.message})") }
        }
    }

    private suspend fun refreshDerivedPausesNow() {
        // Freshen the open session up to `now` so its trailing gap is genuinely empty while active.
        freshenOpenSession()
        val until = clock.nowMillis()
        val since = until - PAUSE_DERIVE_HORIZON_MILLIS
        keepUserActions(until)
        val derived = withContext(Dispatchers.Default) { localDerivedPauses(since, until) }
        val pauses = derived.pauses
        val before = _frozenBreaks.value
        // (with no store of sessions there is nothing the account shares, and what the line went through is all there is)
        val shared = activeSessionStore != null
        val passed = if (shared) org.example.project.scheduler.domain.LineModes.passed(vm.state.value.modeSwitches, derived.away, since, until) else before?.passed.orEmpty()
        val previousPassed = passedAtDerive
        passedAtDerive = passed
        awayStretches = derived.away
        val previousSaid = saidAtDerive
        saidAtDerive = derived.said
        // (what the machine went through since the derive read the clock is its own)
        if (shared) {
            val specs = breakInputs?.specs ?: SchedulerDomain.dynamicPeriodSpecs(vm.state.value.eyeBreaks)
            _frozenBreaks.update { r -> r?.copy(away = derived.away, passed = passed, machine = r.machine?.let { org.example.project.scheduler.domain.BreakMachine.knowing(it, passed, specs, until) })?.remembering() }
        }
        if (_frozenBreaks.value?.machine != before?.machine) nextBreakTriggerMillis = Long.MIN_VALUE
        Diagnostics.log(
            "pauses refreshed [local] window=${Diagnostics.formatInstant(since)} → " +
                "${Diagnostics.formatInstant(until)}; inactivity: ${Diagnostics.formatRanges(pauses)}",
        )
        val previous = _inactivityGaps.value
        val previousUntil = lastDeriveUntilMillis
        _inactivityGaps.value = pauses
        lastDeriveUntilMillis = until
        // The account's pauses are what every device shares: the past is walked again from the first instant they say
        // something new ([replayPastBreaks]) — at the first derive, from where the last run left the line: what is behind that
        // was lived, under the settings of then. Where two derives agree the line's own reading stands: near the line the account's
        // sessions are still the devices' claims, and walking it again there would only undo what the line just did.
        // A pause the derive's window starts inside says nothing of before the window, nor of whether it is a pause or
        // no session known yet (an account with none reads as one pause): the walk starts where it ends.
        val known = pauses.filter { it.startEpochMillis <= since }.maxOfOrNull { it.endEpochMillis } ?: since
        val changedAt =
            if (previousUntil == null) maxOf(since, before?.lineMillis ?: since)
            else listOfNotNull(
                firstChangeOf(previous, pauses, previousUntil, since),
                (previousPassed + passed).map { it.mode }.distinct().mapNotNull { mode ->
                    fun there(rests: List<org.example.project.scheduler.domain.BreakMachine.Rest>) = rests.filter { it.mode == mode }.map { TaskTimeRange(it.startMillis, it.endMillis) }
                    firstChangeOf(there(previousPassed), there(passed), previousUntil, since)
                }.minOrNull(),
                firstInARest(derived.peerActions, since, until),
                // (wherever it is: also past what the last derive saw)
                ((derived.said - previousSaid.toSet()) + (previousSaid - derived.said.toSet())).minOfOrNull { it.startMillis },
            ).minOrNull()
        // (with no store of sessions there is nothing the account shares: no pause known is not a week at a screen)
        if (shared && changedAt != null) replayPastBreaks(maxOf(changedAt, known), until, before)
        // The line walked its plan over a rest before it was known: the work of a task that needs a screen goes from there.
        // Until the OS record was read once, only from where the app first ran here on: before that the device, unlocked, reads
        // as locked ([recordOsUnlocksNow] derives again when it has it).
        val unread = recordOsUnlocks && (if (deviceKind == DeviceKind.Phone) osUnlocksReadThrough == null else osUnlocksToRead?.any { it.startEpochMillis == Long.MIN_VALUE } ?: true)
        val sureFrom = if (unread) derived.ranHereFrom ?: Long.MAX_VALUE else Long.MIN_VALUE
        fun sure(asked: (Int) -> Boolean): List<TaskTimeRange> =
            if (!shared) emptyList()
            else passed.filter { asked(it.mode) && it.endMillis > sureFrom }.map { TaskTimeRange(maxOf(it.startMillis, sureFrom), it.endMillis) }
        val withoutEyes = sure(org.example.project.scheduler.domain.ChipMode::restsEyes)
        val withoutTask = sure(org.example.project.scheduler.domain.ChipMode::noTask)
        if (withoutEyes.isNotEmpty() || withoutTask.isNotEmpty()) vm.dispatchNow(SchedulerIntent.RemoveWorkTheModesRefused(withoutEyes, withoutTask))
        // The freshly-derived pauses now cover any pause this device observed locally: retire the live
        // "Inactivity" tail once a session is open again. While still inactive the tail stays, so the band
        // keeps growing between derives.
        activeSessionMutex.withLock { if (currentSession != null) _inactiveSince.value = null }
        // `side-dev/README.md`: a pause is a REST STRETCH the recurrence bars read straight off the
        // timeline, so a derive has nothing to fold into a break's configuration — the periods it reveals
        // bar what follows them by the ordinary rule, wherever they are asked about.
    }

    /** The first of another device's actions ([seconds]) that falls in a rest the line holds, in ms: the others change nothing. */
    private suspend fun firstInARest(seconds: List<Long>, since: Long, until: Long): Long? {
        val acted = seconds.map { it * 1000 }.filter { it in since until until }.sorted()
        val record = _frozenBreaks.value
        if (acted.isEmpty() || record == null) return null
        val state = vm.state.value
        return withContext(Dispatchers.Default) {
            val around = org.example.project.scheduler.domain.BreakMachine.aroundOf(SchedulerDomain.livedEnvironment(state, acted.first(), until, tz, record))
            val rests =
                SchedulerDomain.mergeOccupied(
                    (around.rests + around.sleeps).map { TaskTimeRange(it.startMillis, it.endMillis) } +
                        record.breaks.map { TaskTimeRange(it.startMillis, it.endMillis) } + record.withoutEyesUpTo(until),
                )
            var next = 0
            acted.firstOrNull { a ->
                while (next < rests.size && rests[next].endEpochMillis <= a) next++
                next < rests.size && rests[next].startEpochMillis <= a
            }
        }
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
    // With them, the seconds the peers' user acted in that are read for the first time ([readUserActions]).
    private fun localDerivedPauses(since: Long, until: Long): Derived {
        val records =
            activeSessionStore?.loadActiveSessions()?.filterNot { org.example.project.scheduler.domain.DeviceAssociation.isActions(it.deviceId) }
                ?: return Derived(emptyList(), emptyList(), emptyList(), emptyList(), null)
        // This device's own rows count for the account signed in only where it was associated with it; what is published
        // is what counts, so the calendar's bands and layers read the same rows as this derive.
        val log = runCatching { accountLogStore?.loadDeviceAccountLog() }.getOrNull().orEmpty()
        val account = log.lastOrNull()?.accountId
        val counted = org.example.project.scheduler.domain.DeviceAssociation.rowsForAccount(records, activeSessionDeviceId, log, account)
        _activeSessions.value = counted
        _ownAssociated.value =
            if (account == null) listOf(TaskTimeRange(Long.MIN_VALUE, Long.MAX_VALUE))
            else org.example.project.scheduler.domain.DeviceAssociation.associatedStretches(log, account)
        val peerActions = runCatching { readUserActions(until, account, log) }.onFailure { Diagnostics.log("user actions: could not be read (${it.message})") }.getOrDefault(emptyList())
        val pauses = SchedulerDomain.derivePauses(counted.map { TaskTimeRange(it.startMillis, it.endMillis) }, since, until)
        // (*"but can be edited later by the user"*: what they said of the screens wins over what was recorded)
        val said = org.example.project.scheduler.domain.ScreenOnEdits.of(vm.state.value.panels)
        val away =
            org.example.project.scheduler.domain.ScreenOnEdits.away(
                org.example.project.scheduler.domain.DeviceAssociation.awayStretches(counted, since, until),
                counted, said, since, until,
            )
        return Derived(pauses, away, peerActions, said, counted.filter { it.deviceId == activeSessionDeviceId }.minOfOrNull { it.startMillis })
    }

    private class Derived(
        val pauses: List<TaskTimeRange>,
        val away: List<TaskTimeRange>,
        val peerActions: List<Long>,
        val said: List<org.example.project.scheduler.domain.ScreenOnEdits.Said>,
        /** Where the app first ran on this device, by its sessions. */
        val ranHereFrom: Long?,
    )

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
     * re-plans only when [SchedulerDomain.planHoldsAtLaunch] says the script in force was not found for them. Every
     * launch used to re-plan here, rewriting a schedule had already made definitive, for rules nobody had touched.
     *
     * **It is the script in force that asks for the run**: *"if the user edits what the rules, the constraints or the
     * problems read, then run the generator again"* ([org.example.project.scheduler.domain.GeneratedScript.runsAgainOnEdit]),
     * which every script the generators publish says; the script at the absolute start asks for a run whatever happens.
     * Where the script says nothing of it (the user took the line out), only the instantaneous scheduler answers: what the
     * script placed is held to the new rules, and the script goes on.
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
                // The script loaded stays in force, with what it placed: it asks for its next run itself ([launchScriptRuns]).
                if (SchedulerDomain.planHoldsAtLaunch(vm.state.value)) {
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
            if (vm.state.value.script.let { !it.isInitial && !it.runsAgainOnEdit }) {
                repairNow(newRules = true)
                return@collectLatest
            }
            val owedNow =
                !pulled && vm.state.value.automaticSchedule &&
                    SchedulerDomain.firstSecondsGapFillable(vm.state.value, clock.nowMillis(), tpModeNow())
            if (!owedNow) {
                // `docs/scheduler/scheduler requirements.md` (2026-12-06): *"As soon as $i_c$ has a schedule that is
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
     * The instantaneous scheduler on its own (`docs/scheduler/scheduler requirements.md`, *There are two schedulers*):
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
     * `docs/scheduler/scheduler requirements.md`: *"The rules generator must be able to resume its run after a program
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
     * **The landing of a wake, with a run in flight: it resumes** (R81) instead of a run from scratch. The run goes on from where it reached, at the pace the interruption leaves (*"If the
     * program gets interrupted, this pace can be adjusted"*), what it had placed being held to where the breaks are now
     * ([StoredPlan.land]). False when no run slept: the landing re-plans.
     */
    private fun resumeAfterSleep(landingMillis: Long): Boolean {
        val run = sleptRun
        sleptRun = null
        val gate = wakeGate
        wakeGate = null
        try {
            if (run == null || storedRun !== run || progressivePlan?.isActive != true || !vm.state.value.automaticSchedule) return false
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
        private var first = true

        override suspend fun run(intent: SchedulerIntent) {
            val mark = TimeSource.Monotonic.markNow()
            val next =
                runCatching {
                    val dispatcher = dispatcherFor(intent)
                    if (dispatcher == null) SchedulerReducer.reduce(planned, intent)
                    else withContext(dispatcher) { SchedulerReducer.reduce(planned, intent) }
                }.getOrNull()
            // Superseded (the input changed again, or the hold ended): this run is nobody's any more.
            if (next == null || generation != heldGeneration) throw kotlinx.coroutines.CancellationException("held input changed")
            planned = next
            val anticipation = anticipation?.takeIf { it.generation == generation }
            if (anticipation == null) {
                _heldPlan.value = HeldPlan(source, planned)
                return
            }
            // The run's first act is the instantaneous scheduler's ten seconds: what a re-lay at another position would
            // cost is about what it cost, so it decides whether this press anticipates the moves at all.
            if (first) anticipation.decide(mark.elapsedNow().inWholeMilliseconds)
            first = false
            anticipation.found(planned)
            // The script is found, and it says the schedule wherever the hand goes: nothing is left to look for.
            if (anticipation.calculates) throw kotlinx.coroutines.CancellationException("the schedule of what is held is calculated")
        }

        override fun stage(horizonEndMillis: Long) {
            anticipation?.takeIf { it.generation == generation }?.reached(horizonEndMillis)
            heldStageSink(horizonEndMillis)
        }
    }

    /**
     * `docs/scheduler/scheduler requirements.md` § *anticipating changes*: *"if the user drags this block, instead of
     * launching both schedulers in a rafal, reacting to every new position of task A, it already knows what is the best
     * schedule as the block moves"* — **the generated script parameterized by the position of the held block.**
     *
     * The run of the press goes on whatever the hand does: both schedulers on the state the press made. Beside it the script is
     * made around where the hand is ([maker]): plans of all that the calendar shows at the positions it can go to, and between
     * them schedules whose bounds are functions of the position. Where the script answers the hand, the calendar reads it
     * ([answerAt]) and no scheduler is called; where it does not, or none is made, a move costs one fill of the state the hand
     * makes ([HeldScriptMaker.meet], [relay]) instead of a run from scratch.
     *
     * *"It must not be an excuse to increase the cpu usage for little gain. This is only an option when q is high and the
     * resources are high too, or when the parameterized schedule is actually easy to get"* — [anticipatesHeldMoves], asked
     * at the press and again after every fill; and what makes the script takes no longer than the re-lays of the moves it
     * answers would have, but for the first [HELD_SCRIPT_ADVANCE_MILLIS] and [HELD_SCRIPT_GROWTH_MILLIS] ([easy]): where a plan takes long
     * ([HELD_SCRIPT_PLAN_MILLIS]), or another schedule is the best one every few seconds of the hand's way, the moves are
     * re-laid. Where a move is not anticipated at all, it abandons the run and starts one from scratch, as before.
     */
    private inner class Anticipation(val generation: Long, private val source: SchedulerState, place: HeldPlace?) {
        /** Whether this press anticipates (null until its first stage decides; false: a move starts over). */
        @Volatile
        var on: Boolean? = null

        /** Where the hand has what it holds ([place]; null where only the state it makes, [held], is known), and since when. */
        private inner class Hand(
            val held: SchedulerState,
            val place: HeldPlace?,
            /** Whether the calendar has what the script says there: read by it, or published. */
            @Volatile var said: Boolean,
        ) {
            val since = TimeSource.Monotonic.markNow()
            fun answered(): Boolean = said || (place != null && said { it.answers(held, place, clock.nowMillis()).takeIf { yes -> yes } } == true)
        }

        /** The hand as it is now, which every answer is of. */
        @Volatile
        private var hand = Hand(source, place, said = false)

        /** Which way it went last: 1 later, -1 earlier. */
        @Volatile
        private var towards = 0

        /** The plan of the press's own state, as far as the run has found it. */
        @Volatile
        private var found: HeldPlan? = null

        /** How far the run of the press has planned. */
        @Volatile
        private var reached: Long = 0L

        /**
         * A re-lay plans at the hand's position, the press's rules competing; false once that proved too costly here: the
         * rules are then laid as they are wherever they still may be, which is not the best schedule but a cheap one.
         */
        @Volatile
        private var replans = true

        /** What makes the script, and the one before it, whose cases may answer still ([makerNow]). */
        @Volatile
        private var maker: HeldScriptMaker? = null

        @Volatile
        private var makerBefore: HeldScriptMaker? = null

        /** The rules of the account they are made for. */
        @Volatile
        private var madeOf: Pair<SchedulerState, Int>? = null

        /** Whether a script can be made here: a plan of it can be said ([HeldScriptMaker.possible]), and is found soon enough. */
        @Volatile
        var scripts = place != null
            private set

        /** What its plans have taken, how many they were, and what the re-lays would have of the moves it answered. */
        @Volatile
        private var spent = Duration.ZERO
        private var plans = 0
        @Volatile
        private var saved = Duration.ZERO

        private val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        private var relays: Job? = null

        /**
         * Whether the schedule is calculated from where the block, the "no A" it left and the chip are
         * ([SchedulerReducer.calculatedPlanOf]): the whole of the script then, for as long as the hand holds the block, whatever
         * the device can spend — it costs less than one re-lay.
         */
        @Volatile
        var calculates = false
            private set

        private fun calculated(held: SchedulerState): SchedulerState? {
            val now = clock.nowMillis()
            // (a day where no calendar says how far it shows)
            val shown = maxOf(_calendarHorizonEndMillis.value ?: (now + HELD_SCRIPT_SEARCH_MILLIS), now)
            calculatedUntil = shown + HELD_SCRIPT_PAST_SHOWN_MILLIS
            return SchedulerReducer.calculatedPlanOf(held, now, calculatedUntil)
        }

        /** How far what was calculated last goes. */
        @Volatile
        private var calculatedUntil = 0L

        /** The calendar shows another stretch: no run goes on to reach it, so a hand that rests is answered up to there. */
        fun shownFurther() {
            if (!calculates || shownUntil() <= calculatedUntil) return
            hand.said = false
            wake.trySend(Unit)
        }

        fun decide(firstStageMillis: Long) {
            calculates = calculatesHeld && calculated(source) != null
            on = calculates || anticipates(vm.state.value.planQ(), heldResourcesHigh(), firstStageMillis)
            if (on == true) relays = scope.launch { for (signal in wake) answer() }
        }

        fun found(planned: SchedulerState) {
            val press = HeldPlan(source, (if (calculates) calculated(source) else null) ?: planned)
            found = press
            // (the run ends here: a move that is not one of those calculated is planned as far as the calendar shows)
            if (calculates) reached = maxOf(shownUntil(), clock.nowMillis())
            val now = hand
            if (now.held === source && !now.answered()) _heldPlan.value = press
            if (now.held !== source || (scripts && maker == null)) wake.trySend(Unit)
        }

        /** The press's plan reaches [horizonEndMillis]. */
        fun reached(horizonEndMillis: Long) {
            reached = horizonEndMillis
        }

        /** The hand moved, and what it holds is at [place] now; [said]: the calendar has read the script there. */
        fun moved(held: SchedulerState, place: HeldPlace?, said: Boolean) {
            val before = hand
            if (before.place != null && place != null && place.position != before.place.position) towards = if (place.position > before.place.position) 1 else -1
            hand = Hand(held, place, said)
            // (its re-lay would have gone on till the next move at most)
            if (plans > 0 && hand.answered()) saved += minOf(spent / plans, before.since.elapsedNow())
            wake.trySend(Unit)
        }

        fun stop() {
            relays?.cancel()
            wake.close()
        }

        private fun shownUntil(): Long = _calendarHorizonEndMillis.value ?: reached

        /** Whether the account's rules are still those the script was made for. */
        private fun sameRules(): Boolean {
            val of = madeOf ?: return false
            val now = vm.state.value
            if (now === of.first) return true
            return (SchedulerDomain.schedulingSignature(now) == of.second).also { if (it) madeOf = now to of.second }
        }

        /** What the script says of [held], the hand being at [place]; null where it does not answer. */
        fun answerAt(held: SchedulerState, place: HeldPlace): SchedulerState? =
            (if (calculates) calculated(held) else null) ?: said { it.at(held, place, clock.nowMillis()) }

        /** What [read] finds in the script, or in the one before it. */
        private inline fun <T : Any> said(read: (HeldScript) -> T?): T? {
            if (maker == null || !sameRules()) return null
            for (made in listOf(maker, makerBefore)) if (made != null && made.shownUntilMillis >= shownUntil()) read(made.script)?.let { return it }
            return null
        }

        /** Whether the script may go on being made, one plan of it having taken [more] so far. */
        private fun easy(more: Duration = Duration.ZERO): Boolean =
            (more <= HELD_SCRIPT_PLAN_MILLIS.milliseconds && spent + more <= heldScriptAdvanceMillis.milliseconds + saved + growth()) ||
                anticipates(vm.state.value.planQ(), heldResourcesHigh(), Long.MAX_VALUE)

        private val pressed = TimeSource.Monotonic.markNow()

        private fun growth(): Duration =
            minOf(pressed.elapsedNow() * (2 * vm.state.value.planQ()).coerceIn(0.0, 0.5), heldScriptGrowthMillis.milliseconds)

        /** What makes the script: a new one where the last is of another moment, of other rules or too short; null where none is made. */
        private fun makerNow(): HeldScriptMaker? {
            if (!scripts || !easy()) return null
            val shown = shownUntil()
            val now = clock.nowMillis()
            val last = maker?.takeIf { it.shownUntilMillis >= shown && sameRules() }
            if (last != null && now - last.script.nowMillis in 0..HELD_SCRIPT_RENEWED_MILLIS) return last
            madeOf = vm.state.value.let { it to SchedulerDomain.schedulingSignature(it) }
            // (it answers while the new one is made)
            makerBefore = last
            // What the chip has lived as they said, the schedules go on from: only the others are to be found again.
            val kept = if (last == null) emptyList() else last.script.keptAt(hand.held, now)
            val lost = last?.let { l -> (l.script.cases - kept.toSet()).let { new -> new + l.lost.filter { old -> new.none { old.from >= it.from && old.to <= it.to } } } }.orEmpty()
            val until = shown + HELD_SCRIPT_PAST_SHOWN_MILLIS
            var repeats = true
            return HeldScriptMaker(now, shown, until, kept, lost, heldScriptReachMillis) { state, ranges, checked ->
                val mark = TimeSource.Monotonic.markNow()
                val from = if (repeats) ranges.maxOfOrNull { it.endEpochMillis }?.let { maxOf(it, now) + HELD_SCRIPT_SEARCH_MILLIS } else null
                // (no seed: the search goes on from the best one it is given, and from the press's plan it missed better ones elsewhere)
                SchedulerReducer.planOfHeld(state, now, until, emptyList(), checked, generation, from, giveUp = { !easy(mark.elapsedNow()) }).also {
                    // (one cut short by what they have all taken may be made later)
                    if (it == null && mark.elapsedNow() > HELD_SCRIPT_PLAN_MILLIS.milliseconds) scripts = false
                    if (it != null && it.state.scheduleCycle == null) repeats = false
                    spent += mark.elapsedNow()
                    plans++
                }
            }.also { maker = it }
        }

        /**
         * Latest-wins: the answer at the state the hand made last ([wake] is conflated) — the script's, one plan of it where it does
         * not answer, or a re-lay where none is made. Then the script is made further around the hand, the nearest first, until the
         * hand moves again.
         */
        private suspend fun answer() {
            val press = found ?: return
            val at = hand
            // (the script may have come to where the hand is since the calendar read it there)
            if (!at.said && at.place != null) answerAt(at.held, at.place)?.let { publish(at, it) }
            else if (!at.said && calculates) calculated(at.held)?.let { publish(at, it) }
            if (at.said && calculates) return
            val maker = if (at.place == null) null else makerNow()
            if (maker == null || at.place == null) {
                if (at.held !== source && !at.said) relay(at.held, press)
                return
            }
            var ahead = 0
            if (!at.said) {
                val mark = TimeSource.Monotonic.markNow()
                val met = onPlanDispatcher { maker.meet(at.place) }
                if (generation != heldGeneration) return
                if (!maker.possible) scripts = false
                if (met == null) {
                    wake.trySend(Unit)
                    return
                }
                publish(at, met)
                heldRelaySink(mark.elapsedNow().inWholeMilliseconds)
                // (it was this move's re-lay; the press's own plan is its run's)
                if (at.held !== source) saved += mark.elapsedNow()
                // Met where a hand that goes on was a moment ago, again and again, it would never be answered: the script is
                // first made as far as where the hand has come since.
                ahead = HELD_SCRIPT_STEPS_AHEAD
            }
            while (scripts && easy() && (hand === at || (ahead-- > 0 && !hand.answered()))) {
                val moving = hand !== at || at.since.elapsedNow().inWholeMilliseconds < HELD_SCRIPT_MOVING_MILLIS
                val now = hand
                val more = onPlanDispatcher { maker.extend(at.place, towards, moving) }
                if (generation != heldGeneration) return
                if (!maker.possible) scripts = false
                // (a hand that went on and rests is answered where it does, before the script goes on)
                if (hand !== at && hand === now && now.since.elapsedNow().inWholeMilliseconds >= HELD_SCRIPT_MOVING_MILLIS) break
                if (more) continue
                if (!moving || hand !== at) break
                // (a hand that turns back is answered at once)
                if (withTimeoutOrNull(HELD_SCRIPT_MOVING_MILLIS) { wake.receive() } != null) {
                    wake.trySend(Unit)
                    return
                }
            }
            if (hand !== at) wake.trySend(Unit)
        }

        private fun publish(at: Hand, said: SchedulerState) {
            at.said = true
            _heldPlan.value = HeldPlan(at.held, said)
        }

        private suspend fun <T> onPlanDispatcher(block: suspend () -> T): T = planDispatcher.let { if (it == null) block() else withContext(it) { block() } }

        /**
         * One fill of the state [held] the hand makes, the press's rules competing on the score ([SchedulerIntent.RefreshSchedule]'s
         * seeds). Laid as they were wherever they stayed legal, they were not the best there: a panel stretched for a block stayed
         * stretched once the block had moved inside it (`HeldBlockBestScheduleTest`). Where that fill is too costly they are laid so
         * all the same ([SchedulerIntent.AdoptScheduleRules]).
         */
        private suspend fun relay(held: SchedulerState, press: HeldPlan) {
            val now = clock.nowMillis()
            // As far as the press's run has planned, and no further than the calendar draws: past it nothing is seen.
            val horizon = minOf(reached, shownUntil())
            val rules = SchedulerDomain.planInForce(press.planned, now)
            val replanned = replans
            val intent =
                if (replanned) SchedulerIntent.RefreshSchedule(now, horizon, 0L, listOf(rules).filter { it.isNotEmpty() }, generation)
                else SchedulerIntent.AdoptScheduleRules(now, rules, press.planned.scheduleCycle, horizon, keepHead = false, generation = generation)
            val mark = TimeSource.Monotonic.markNow()
            val relaid =
                runCatching {
                    val dispatcher = planDispatcher
                    if (dispatcher == null) SchedulerReducer.reduce(held, intent)
                    else withContext(dispatcher) { SchedulerReducer.reduce(held, intent) }
                }.getOrNull() ?: return
            if (generation != heldGeneration) return
            _heldPlan.value = HeldPlan(held, relaid)
            heldRelaySink(mark.elapsedNow().inWholeMilliseconds)
            // A re-lay that turned out not to be easy, on a device that is not asked to spend more: the next move starts over.
            if (!anticipates(vm.state.value.planQ(), heldResourcesHigh(), mark.elapsedNow().inWholeMilliseconds)) {
                if (replanned) replans = false else on = false
            }
        }
    }

    /** The anticipation of the press in progress, or null while nothing is held. */
    @Volatile
    private var anticipation: Anticipation? = null

    /** Told the cost of every plan a move of a held press waited for ([Anticipation]) — a test's view of them. */
    internal var heldRelaySink: (millis: Long) -> Unit = {}

    /** Whether what is held is calculated where it can be ([Anticipation.calculates]); a test of the scripts that are not turns it off. */
    internal var calculatesHeld: Boolean = true

    /** [HELD_SCRIPT_ADVANCE_MILLIS]; a test lets a script be made whole, or not at all. */
    internal var heldScriptAdvanceMillis: Long = HELD_SCRIPT_ADVANCE_MILLIS

    /** [HELD_SCRIPT_GROWTH_MILLIS]; a test gives the script what it takes, or nothing. */
    internal var heldScriptGrowthMillis: Long = HELD_SCRIPT_GROWTH_MILLIS

    /** [HeldScriptMaker.REACH_MILLIS]; a test that stays near the press makes no more than it needs. */
    internal var heldScriptReachMillis: Long = HeldScriptMaker.REACH_MILLIS

    /**
     * What the generated script of the press says is the best schedule of [held], the state the hand makes with what it holds at
     * [place] ([Anticipation], [org.example.project.scheduler.domain.HeldScript]): arithmetic, no scheduler, so the calendar asks
     * it in the frame that draws the move. Null where the script does not answer; [heldPlan] then has the plan, once found.
     */
    fun heldAnswer(held: SchedulerState, place: HeldPlace): SchedulerState? = anticipation?.answerAt(held, place)

    /** [anticipatesHeldMoves]; a test replaces it, the wall time of a fill being the machine's. */
    internal var anticipates: (q: Double, resourcesHigh: Boolean, relayMillis: Long) -> Boolean = ::anticipatesHeldMoves

    /** Whether this device's resources are high ([anticipatesHeldMoves]): set by a test; null reads the device. */
    internal var heldResourcesHighOverride: Boolean? = null

    private val heldResourcesHighOfDevice: Boolean by lazy {
        DevicePlanResources.of(org.example.project.scheduler.platform.deviceCpuCores(), deviceKind == DeviceKind.Phone) >=
            DevicePlanResources.MAX_AUTO
    }

    private fun heldResourcesHigh(): Boolean = heldResourcesHighOverride ?: heldResourcesHighOfDevice

    /**
     * **The input changed to [held]** — the state the release of the block now held would leave — or to nothing held
     * (null). As for any change of the input, the run in flight for the previous one is abandoned and the scheduler
     * runs from scratch on the new one ([runProgressiveStages]: the ten seconds first, then the pace) — unless the press
     * anticipates the moves ([Anticipation]): then its run goes on, and the new state is the generated script's to answer
     * ([heldAnswer]), or gets that run's rules laid on it. Called when that state CHANGES; without the anticipation, a hand that
     * moves a block changes it again and again, which is why nothing is found while it moves fast and something is as soon as it
     * rests. [place]: where the hand has what it holds, and what it would make elsewhere — without it, no script is made;
     * [said]: [heldAnswer] had the plan of [held], so [heldPlan] need not say it.
     *
     * Local to this device and to the press: it elects nobody, publishes nothing to the peers, and records no run.
     */
    fun planHeld(held: SchedulerState?, place: HeldPlace? = null, said: Boolean = false) {
        val ongoing = anticipation
        if (held != null && held.automaticSchedule && ongoing != null && ongoing.generation == heldGeneration && ongoing.on == true) {
            ongoing.moved(held, place, said)
            return
        }
        ongoing?.stop()
        anticipation = null
        heldGeneration--
        val generation = heldGeneration
        heldPlanJob?.cancel()
        heldPlanJob = null
        if (held == null) {
            _heldPlan.value = null
            return
        }
        if (!held.automaticSchedule) return
        // (where no script could be made since the press, none is tried again at each move that starts over)
        anticipation = Anticipation(generation, held, place.takeIf { ongoing?.scripts != false })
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

        /** The run has ended, having placed up to [reachedMillis]: its last script is published. */
        open fun ended(reachedMillis: Long) {}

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
     * `docs/scheduler/scheduler requirements.md`: *"When the rules generator starts, it takes a snapshot of the current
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
                    frozenBreaks = SchedulerReducer.frozenScreenBreaks(),
                    tpMode = SchedulerReducer.tpMode(),
                )
            return snapshotNow
        }

        /** The line landed: what the run placed before the program slept is laid again around the breaks as the sleep left them. */
        suspend fun land() {
            snapshot = null
            run(SchedulerIntent.RepairSchedule(clock.nowMillis(), generation))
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
        override fun ended(reachedMillis: Long) = vm.dispatchNow(SchedulerIntent.EndPlanRun(clock.nowMillis(), reachedMillis, generation, snapshot?.script))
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
                target.state.panels.asSequence().filter(SchedulerDomain::isPlanRun)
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
        // `docs/scheduler_score.md` § *How far a run goes*: a run from scratch, or one that goes on from where it was
        // stopped, goes as far as `q`'s work budget takes it — what the steps cost in wall time, so a tree whose steps
        // are cheap reaches further — never short of a day, never past the memory limit. An extension only restores the
        // reach the script in force was found with: the line has moved on, and what it moved is what there is to add,
        // not another budget.
        val restoreTo =
            if (replan || !planReachByWork) null
            else target.state.script.takeUnless { it.isInitial || it.runGoesOn }?.reachMillis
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
        // `docs/scheduler/scheduler requirements.md` (2026-12-06): *"$t_{def}$ is initialized to $t_{start}$ + 10s … The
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
            if (target is StoredPlan && target.resnap) {
                target.land()
                chip = target.takeSnapshot()
            }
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
                SchedulerDomain.isPlanRun(it) && it.endEpochMillis > reached && it.startEpochMillis < (capOrNull ?: goal)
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
            if (last) target.ended(reached)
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
            // (who is there for a break alone is each device's to lay, with the breaks it has)
            .filter { SchedulerDomain.isPlanRun(it) && !SchedulerDomain.isBreakFiller(it) && it.endEpochMillis > now }
            .sortedBy { it.startEpochMillis }
            .take(MAX_PUBLISHED_PLACEMENTS)
            .map { PeerMessage.placementOf(it.taskId!!, it.startEpochMillis, it.endEpochMillis, it.alternativeTaskId, it.alternativeSpans) }
            .toList()

    /** The rules this device's plan returns right now, as the leader of [election] publishes them. */
    private fun rulesMessage(election: String, stage: Int): PeerMessage.Rules {
        val state = vm.state.value
        val now = clock.nowMillis()
        val placements = futurePlacements(state, now)
        val materialized = SchedulerDomain.planFrontMillis(state, now)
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
     * The run in flight is ABANDONED, not only cancelled (`docs/scheduler/scheduler requirements.md`: *"the previous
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
     * what a re-plan is (AGENTS.md *one rule, one funnel*). All that changes is the thread the fill burns its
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
        // A set of rules the scheduler found.
        if (rebuild()) rearmBreaks()
        // (laid around the breaks as they are)
        if (breaksPlanned != null && !walking) breaksPlanned = breakInputs?.let(::nextBreaks)
    }

    /** The panels changed: the breaks are read again over them at once, by the cue sweep, which announces what it enters. */
    private fun rearmBreaks() {
        nextBreakTriggerMillis = Long.MIN_VALUE
        breakMachineRearmed.update { it + 1 }
    }

    /**
     * **The environment the three breaks are placed over, as this engine sees it right now**
     * ([SchedulerDomain.breakEnvironment], what the fills are given too): the instant a break is announced at and the
     * instant the fill places it at are answers to one question.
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
        val mode = machineMode(now)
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
        modesOverBlocks(now)
        val state = vm.state.value
        val breakEvents = advanceBreaks(now)
        freezeSleepBehindLine(now)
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
        pendingNotices += breakNoticesCrossed(now)
        pendingBlinks += blinkSetsCrossed(now)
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
        if (presenceDirty && !walking) {
            updatePresence()
            presenceDirty = false
        }
    }

    /** What [modesOverBlocks] last read, and up to where that holds. */
    private class ModesRead(
        val panels: Any, val hidden: Any, val rules: String, val switches: Any, val constraints: Any, val mode: Int, val on: List<org.example.project.scheduler.domain.LineMode>,
        val said: Set<List<Any?>>, val atMillis: Long, val untilMillis: Long, val concerned: Boolean,
    )

    private var modesRead: ModesRead? = null

    /**
     * *"Mode rules win over user edits"*: what the mode at the chip refuses of the user's blocks is not there
     * ([org.example.project.scheduler.domain.ModesOverBlocks]), from where the mode began, or the block, up to the end of either. Looked at where one of
     * these happens, or the user changes the blocks at the chip or the rules: nothing is read of the line in between.
     */
    private fun modesOverBlocks(now: Long) {
        val over = org.example.project.scheduler.domain.ModesOverBlocks
        val state = vm.state.value
        val was = modesRead
        val mode = machineMode(now)
        val sameLine = was != null && was.panels === state.panels && was.hidden === state.hiddenPanels && was.rules == state.userRules && was.constraints === state.tasks
        if (was != null && now < was.atMillis) { modesRead = null; return }
        if (sameLine && was!!.mode == mode && was.switches === state.modeSwitches && now < was.untilMillis) return
        val concerned = over.concerns(state)
        fun on(at: Long) = org.example.project.scheduler.domain.LineModes.onAt(state.modeSwitches, at)
        if (concerned) {
            // Every place in between where the answer may be another one: a leap goes over several. (A rule changed is one from here on.)
            val from = was?.takeIf { it.rules == state.userRules }?.atMillis ?: now
            val edges = ((modeEdges(from, now) + over.startsIn(state, from, now, tz)).filter { it > from && it < now } + now).distinct().sorted()
            var mode0 = was?.takeIf { it.concerned }?.mode
            var on0 = was?.on
            var said0 = was?.said
            for (at in edges) {
                val here = machineModeAt(at)
                val onHere = on(at)
                val said = over.saidAt(vm.state.value, at, tz)
                if (here == mode0 && onHere == on0 && said == said0 && was?.rules == state.userRules) continue
                if (said.isNotEmpty() || over.openAt(vm.state.value, at).isNotEmpty()) vm.dispatchNow(SchedulerIntent.ModesOverBlocksAt(at, here))
                mode0 = here
                on0 = onHere
                said0 = said
            }
        }
        val after = vm.state.value
        val until = if (!concerned) Long.MAX_VALUE else over.startsIn(after, now, now + MODES_READ_AHEAD_MILLIS, tz).firstOrNull() ?: (now + MODES_READ_AHEAD_MILLIS)
        modesRead =
            ModesRead(
                after.panels, after.hiddenPanels, after.userRules, after.modeSwitches, after.tasks, mode, on(now),
                if (concerned) over.saidAt(after, now, tz) else emptySet(), now, until, concerned,
            )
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
            RuleProgram.Cursor(
                RuleProgram.compile(state.panels, state.periodKindConfig) { !SchedulerDomain.isLeafTask(state, it) },
                held?.atMillis?.coerceAtMost(now) ?: now,
            )
        ruleCursor = fresh
        programRecompiled = true
        return fresh
    }

    /**
     * What the user's modes ask of the chip at [nowMillis] ([org.example.project.scheduler.domain.ChipMode]), a device of the account
     * being unlocked there or none — while the line catches up with the clock after the app was asleep or closed, by what the OS
     * recorded of this one ([journeyUnlocked]).
     */
    private fun machineMode(nowMillis: Long): Int =
        SchedulerDomain.tpMode(vm.state.value, if (walking) unlockedAt(nowMillis) else unlockedNow(nowMillis), nowMillis)

    /** Is a device of the account unlocked at [atMillis], at the line or behind it? */
    private fun unlockedAt(atMillis: Long): Boolean =
        if (walking) journeyUnlocked.any { it.startEpochMillis <= atMillis && atMillis < it.endEpochMillis }
        else SchedulerDomain.anyDeviceUnlockedAt(_inactivityGaps.value, _inactiveSince.value, _activeSince.value, atMillis)

    /** Where what is asked of the chip may change in `[fromMillis, toMillis]`, both included: a device locked or unlocked, a mode switched. */
    private fun modeEdges(fromMillis: Long, toMillis: Long): List<Long> {
        val edges = ArrayList<Long>()
        edges += fromMillis
        for (s in vm.state.value.modeSwitches) edges += s.atMillis
        if (walking) journeyUnlocked.forEach { edges += it.startEpochMillis; edges += it.endEpochMillis }
        else {
            _inactiveSince.value?.let { edges += it }
            _activeSince.value?.let { edges += it }
            val gaps = _inactivityGaps.value
            for (k in gaps.indices.reversed()) {
                if (gaps[k].endEpochMillis < fromMillis) break
                edges += gaps[k].startEpochMillis
                edges += gaps[k].endEpochMillis
            }
        }
        edges += toMillis
        return if (edges.size == 2) edges else edges.filter { it in fromMillis..toMillis }.distinct().sorted()
    }

    /** The line is in another mode from [atMillis] on (or where the break machine already is): a journey's start, and its landing. */
    private fun turnBreaks(atMillis: Long) {
        advanceBreaks(maxOf(atMillis, _frozenBreaks.value?.machine?.atMillis ?: atMillis))
    }

    /** The break machine brought to [atMillis], where the program stopped or went on: up to there the line was in the mode it is in. */
    private fun livedUntil(atMillis: Long) {
        val machine = _frozenBreaks.value?.machine ?: return
        if (atMillis <= machine.atMillis) return
        val inputs = breakInputsAt(atMillis, machine.baseMode)
        applyPendingAction(atMillis, inputs, upTo = atMillis)
        goToTheLine(atMillis, _frozenBreaks.value?.machine?.baseMode ?: machine.baseMode, inputs)
    }

    // Where the next break of each kind is in the plan in force, laid around them, since nobody is there to see it laid again
    // ([answerModeChange]); null: where they are.
    private var breaksPlanned: List<Long?>? = null

    private fun nextBreaks(inputs: BreakInputs): List<Long?>? =
        _frozenBreaks.value?.machine?.let { m ->
            val ahead = org.example.project.scheduler.domain.BreakMachine.predict(m, m.atMillis + SchedulerDomain.NEXT_BREAK_SEARCH_MILLIS, inputs.around, inputs.specs)
            listOf(ahead.firstOrNull { it.startMillis > m.atMillis }?.startMillis)
        }

    /**
     * What is asked of the chip changed since the machine last moved, up to [until]: it goes over to each mode where it did — the
     * lock or the unlock a device saw, the user's switch. A break the mode refuses ends there, or is pushed on to the end of it.
     * [inputs]: as they were up to there.
     */
    private fun turnMode(now: Long, until: Long, inputs: BreakInputs): List<org.example.project.scheduler.domain.BreakMachine.Event> {
        val events = ArrayList<org.example.project.scheduler.domain.BreakMachine.Event>()
        while (true) {
            val record = _frozenBreaks.value ?: return events
            val machine = record.machine ?: return events
            if (until < machine.atMillis || !record.continuesAt(now)) return events
            val was = machine.baseMode
            val at = modeEdges(machine.atMillis, until).firstOrNull { machineModeAt(it) != was } ?: return events
            val mode = machineModeAt(at)
            val before = if (walking) null else breaksPlanned ?: nextBreaks(inputs)
            val step = SchedulerDomain.stepScreenBreaks(vm.state.value.eyeBreaks, record, at, inputs.periods, mode, inputs.around)
            commitBreakStep(record, step, at, was)
            nextBreakTriggerMillis = Long.MIN_VALUE
            events += step.events
            // (a line walked through a sleep plans on its way: [planJourney])
            if (!walking) answerModeChange(at, was, mode, before)
        }
    }

    private fun machineModeAt(atMillis: Long): Int = SchedulerDomain.tpMode(vm.state.value, unlockedAt(atMillis), atMillis)

    /**
     * *"if 1 mode transition happened, then run the generator again"* ([org.example.project.scheduler.domain.GeneratedScript.runsAgainOnModeChange]),
     * for the default rules: the chip went from [was] to [mode] at [at]. (What the user's own rules read of it: [launchTpModeReschedule].)
     *
     *  - Who may be at the chip changed: a task that needs no screen takes the place of one that does, or any is let in again.
     *  - Else the script in force is what the generator would find but where a break moved: it is asked again where one of the long ones
     *    did, and where only the 20s one did the instantaneous scheduler lays again what was around it. Nobody sees that before a
     *    device is unlocked: it waits until then ([before]: where the breaks are in the plan).
     */
    private fun answerModeChange(at: Long, was: Int, mode: Int, before: List<Long?>?) {
        val state = vm.state.value
        val chip = org.example.project.scheduler.domain.ChipMode
        breaksPlanned = null
        if (landing || !state.script.runsAgainOnModeChange) return
        val letIn = chip.noTask(was) && !chip.noTask(mode)
        if (letIn || SchedulerDomain.tasksOfMode(state, was) != SchedulerDomain.tasksOfMode(state, mode) || chip.restsEyes(was) != chip.restsEyes(mode) && !chip.noTask(mode) && SchedulerDomain.hasLeafOffScreen(state)) {
            requestReschedule(local = true)
            return
        }
        if (!unlockedAt(at)) {
            breaksPlanned = before
            return
        }
        val after = nextBreaks(breakInputsAt(at, mode))
        if (before == null || after == null || before == after) return
        requestReschedule()
    }

    /**
     * The break machine's compiled inputs at [now] ([BreakInputs]): the ones held while what they were built from is
     * unchanged, else built again, and the machine told of what was removed behind it.
     */
    private fun breakInputsAt(now: Long, mode: Int): BreakInputs {
        val state = vm.state.value
        val held = breakInputs
        val passed = _frozenBreaks.value?.passed.orEmpty()
        val read = mode.takeIf { org.example.project.scheduler.domain.UserRules.readTheMode(state) }
        if (held != null && held.holdsFor(state, now, passed, read)) return held
        val env =
            SchedulerDomain.breakEnvironment(
                state, now, now + BREAK_INPUTS_REACH_MILLIS, tz,
                mode = mode, frozen = _frozenBreaks.value, tasks = emptyList(),
            )
        val inputs =
            BreakInputs(
                state, SchedulerDomain.breaksReadOf(state), env.periods,
                org.example.project.scheduler.domain.BreakMachine.aroundOf(env.periods),
                SchedulerDomain.dynamicPeriodSpecs(state.eyeBreaks, env.periods),
                now + BREAK_INPUTS_REACH_MILLIS / 2,
                passed,
                read,
            )
        breakInputs = inputs
        // The server is owed the breaks' dues when what the breaks are PLACED BY changed (the periods, the breaks'
        // own configuration, what the devices observed, the blocks the USER placed that refuse a break) — not each time
        // the plan's own task panels were rewritten: the break machine reads of what the plan laid only where nobody who needs the
        // eyes is, and the scheduler runs from scratch at every change of its input which must not be a request per run
        // (`docs/invariants/server-quota.md`; an answer that is the same is not sent again).
        if (held == null || held.around != inputs.around || held.specs != inputs.specs) {
            presenceDirty = true
        }
        nextBreakTriggerMillis = Long.MIN_VALUE
        if (held == null || held.specs != inputs.specs) absorbBreakHistory(inputs.specs)
        if (held == null || held.around != inputs.around) knowActions(inputs)
        return inputs
    }

    /**
     * What rests the eyes changed, behind the chip too: where the user acted in it they were used, whatever is left there of what
     * they were used by ([org.example.project.scheduler.domain.BreakMachine.knowingActions]).
     */
    private fun knowActions(inputs: BreakInputs) {
        val record = _frozenBreaks.value ?: return
        val machine = record.machine ?: return
        val told =
            org.example.project.scheduler.domain.BreakMachine.knowingActions(machine, inputs.around, inputs.specs) { rest ->
                buildList { userActions.forEachSecond(rest.startMillis.floorDiv(1000), rest.endMillis.floorDiv(1000) + 1) { add(it) } }
            }
        if (told != machine) _frozenBreaks.value = record.copy(machine = told)
    }

    /** The machine the line carries reads again what is behind it ([SchedulerDomain.absorbScreenBreakHistory]). */
    private fun absorbBreakHistory(specs: List<DynamicPeriods.Spec>) {
        val record = _frozenBreaks.value ?: return
        val absorbed = SchedulerDomain.absorbScreenBreakHistory(record, specs)
        if (absorbed != null && absorbed != record) _frozenBreaks.value = absorbed
    }

    /**
     * **move the break machine the line
     * carries to [now]**, in the modes it goes through ([SchedulerDomain.stepScreenBreaks]) — the one writer of [_frozenBreaks]. Before
     * the machine's next armed trigger, with the mode unchanged, it moves nothing: one comparison. At a trigger (or a
     * mode edge, or a history rewrite) the machine applies the transitions due, banks the breaks the line entered, and
     * arms the next trigger. The transitions are queued for the cue sweep with the mode they happened in.
     */
    private fun advanceBreaks(now: Long): List<org.example.project.scheduler.domain.BreakMachine.Event> {
        val mode = machineMode(now)
        val was = _frozenBreaks.value?.machine?.baseMode ?: mode
        // (the user's rules changed: the new ones hold from the line on)
        val old = breakInputs?.takeIf { it.state.userRules != vm.state.value.userRules && now < it.validUntilMillis }
        val before = old ?: breakInputsAt(now, was)
        val acted = applyPendingAction(now, before) + turnMode(now, now, before) + (if (old != null && was == mode) goToTheLine(now, mode, old) else emptyList())
        // (and a mode's, from where the line changed to it)
        val inputs = if (was == mode && old == null) before else breakInputsAt(_frozenBreaks.value?.takeIf { it.continuesAt(now) }?.machine?.atMillis ?: now, mode)
        val record = _frozenBreaks.value
        val machine = record?.machine
        if (acted.isEmpty() && machine != null && machine.baseMode == mode && record.continuesAt(now) && now < nextBreakTriggerMillis) {
            // Nothing armed before the line: only where the line is is written, on the persistence cadence.
            persistFront(record, now)
            return emptyList()
        }
        val step = SchedulerDomain.stepScreenBreaks(vm.state.value.eyeBreaks, record, now, inputs.periods, mode, inputs.around)
        commitBreakStep(record, step, now, mode)
        val refusedIsDue = refusedDueMillis <= now
        armBreaks(step.record.machine, inputs)
        // *"the chip continues to push the element forward"*: what the plan had laid around it is laid again without its hole.
        if (refusedIsDue && !walking) repairNow()
        return acted + step.events
    }

    /**
     * The notices the next eye break asks for ahead of it ([PeriodKindStyle.notices], 30 s by default). The breaks are in no
     * plan, so [RuleProgram.noticesOf] cannot see them: the machine says where the next one falls, asked again only when it or
     * its inputs changed. One already due, waiting for the screen to go off, is told of already; one the user placed is a period
     * of the plan like any other.
     */
    private fun breakNoticesAhead(): List<RuleProgram.PeriodNotice> {
        val state = vm.state.value
        val machine = _frozenBreaks.value?.machine ?: return emptyList()
        val inputs = breakInputs ?: return emptyList()
        val config = state.periodKindConfig
        if (!state.automaticSchedule || inputs.specs.none { config.notices(DynamicPeriods.breakKind(it.label)).isNotEmpty() }) return emptyList()
        val next =
            breaksAhead(machine, inputs)
                .firstOrNull { it.startMillis >= machine.atMillis && it.endMillis > machine.atMillis }
                ?.takeIf { it.startMillis > machine.atMillis + 1 && inputs.specs.none { s -> s.label == it.label && s.placed.any { p -> p.startMillis == it.startMillis } } }
                ?: return emptyList()
        val kind = DynamicPeriods.breakKind(next.label)
        return config.notices(kind).map { lead ->
            RuleProgram.PeriodNotice(next.startMillis - lead, kind, PeriodKinds.periodTitle(kind), next.startMillis, lead, next.endMillis)
        }
    }

    /** The breaks as [machine] foresees them over a day, asked again only when it or its [inputs] changed. */
    private fun breaksAhead(machine: org.example.project.scheduler.domain.BreakMachine.State, inputs: BreakInputs): List<org.example.project.scheduler.domain.BreakMachine.Placed> =
        breaksRead?.takeIf { it.first === machine && it.second === inputs }?.third
            ?: org.example.project.scheduler.domain.BreakMachine.predict(machine, machine.atMillis + SchedulerDomain.NEXT_BREAK_SEARCH_MILLIS, inputs.around, inputs.specs)
                .also { breaksRead = Triple(machine, inputs, it) }

    /**
     * Where the sets of guided blinks of the day the line is in are ([org.example.project.scheduler.domain.BlinkSet.ahead]), from a moment
     * behind the line on. Read again when what it is read from changed, and when the line is past one that was not done.
     */
    private fun blinkSetsRead(): List<Long> {
        val rule = org.example.project.scheduler.domain.BlinkSet
        val state = vm.state.value
        val machine = _frozenBreaks.value?.machine
        val inputs = breakInputs
        val sets =
            if (machine == null || inputs == null || !rule.wanted(state)) emptyList()
            else {
                val now = clock.nowMillis()
                blinksRead?.takeIf {
                    it.machine === machine && it.inputs === inputs && it.panels === state.panels && it.done === state.blinkSets &&
                        it.styles === state.periodKindStyles && it.goal == state.blinkGoal && it.automatic == state.automaticSchedule && it.sets.none { at -> at < now - rule.GRACE_MILLIS }
                }?.let { return it.sets }
                val breaks =
                    (breaksAhead(machine, inputs).map { TaskTimeRange(it.startMillis, it.endMillis) } +
                        machine.lived.orEmpty().filterNot { it.cancelled }.map { TaskTimeRange(it.startMillis, it.endMillis) })
                val until = machine.atMillis + SchedulerDomain.NEXT_BREAK_SEARCH_MILLIS
                rule.ahead(
                    state, rule.eyesIn(inputs.around, breaks, now - 2 * rule.GRACE_MILLIS, until),
                    inputs.around.sleeps.map { TaskTimeRange(it.startMillis, it.endMillis) }, now, until, tz, thisDayAlone = true,
                ).also { blinksRead = BlinksRead(machine, inputs, state.panels, state.blinkSets, state.periodKindStyles, state.blinkGoal, state.automaticSchedule, it) }
            }
        if (_blinkSetsAhead.value != sets) _blinkSetsAhead.value = sets
        return sets
    }

    /**
     * The sets no break announces: at the start of another rest, or where the user placed one. The line is woken for these alone: a break waiting for the
     * screen to go off is an instant ahead of the line for as long as it waits, and its set with it.
     */
    private fun blinkSetsAlone(): List<Long> {
        val sets = blinkSetsRead()
        val breaks = breaksRead?.third.orEmpty()
        return sets.filter { at -> breaks.none { it.startMillis in at - 2_000L..at + 2_000L } }
    }

    /** Those the line crossed since the last look. */
    private fun blinkSetsCrossed(now: Long): List<Long> {
        val from = blinksThrough
        blinksThrough = now
        val sets = blinkSetsAlone()
        if (from == null || walking || now <= from) return emptyList()
        return sets.filter { at -> at > from && at <= now }
    }

    /** The eye breaks' notices the line crossed since the last look. A break moved a little after it was told of is not told of again. */
    private fun breakNoticesCrossed(now: Long): List<RuleProgram.PeriodNotice> {
        val from = breakNoticesThrough
        breakNoticesThrough = now
        if (from == null || walking || now <= from) return emptyList()
        return breakNoticesAhead().filter { n ->
            n.atMillis > from && n.atMillis <= now && breakNoticeTold[n.leadMillis].let { it == null || n.atMillis - it !in 0 until n.leadMillis }
        }.onEach { breakNoticeTold[it.leadMillis] = it.atMillis }
    }

    /** The instant the break machine is to be read again at. */
    private fun armBreaks(machine: org.example.project.scheduler.domain.BreakMachine.State?, inputs: BreakInputs) {
        refusedDueMillis = Long.MAX_VALUE
        if (machine == null) {
            nextBreakTriggerMillis = Long.MAX_VALUE
            return
        }
        val refused = inputs.specs.filter { org.example.project.scheduler.domain.ChipMode.refuses(machine.baseMode, it.label) }.map { it.label }
        // (nobody sees the plan before a device is unlocked, but where a task that needs no screen goes on)
        if (refused.isNotEmpty() && !walking && (unlockedAt(machine.atMillis) || SchedulerDomain.hasLeafOffScreen(vm.state.value))) {
            org.example.project.scheduler.domain.BreakMachine.predict(machine, machine.atMillis + SchedulerDomain.NEXT_BREAK_SEARCH_MILLIS, inputs.around, inputs.specs)
                .firstOrNull { it.label in refused }?.let { next ->
                    if (next.startMillis > machine.atMillis + 1) {
                        refusedDueMillis = next.startMillis
                        dueTold = false
                    } else if (!dueTold && unlockedAt(machine.atMillis)) {
                        dueTold = true
                        tellDue(org.example.project.scheduler.domain.BreakMachine.Event.Due(next.label, machine.atMillis), machine.baseMode)
                    }
                }
        }
        nextBreakTriggerMillis = minOf(org.example.project.scheduler.domain.BreakMachine.nextEventMillis(machine, inputs.around, inputs.specs) ?: Long.MAX_VALUE, refusedDueMillis)
    }

    /** A break is due that the mode at the chip refuses (a screen is on, by default): queued for the cue sweep like what the machine did. */
    private fun tellDue(due: org.example.project.scheduler.domain.BreakMachine.Event.Due, mode: Int) {
        pendingBreakCues += due to mode
        Diagnostics.log("screen break: ${breakEventLabel(due)} (mode $mode)")
    }

    /** The break machine moved to the line over [inputs]: what was there until now. */
    private fun goToTheLine(now: Long, mode: Int, inputs: BreakInputs): List<org.example.project.scheduler.domain.BreakMachine.Event> {
        val record = _frozenBreaks.value?.takeIf { it.machine != null && it.continuesAt(now) } ?: return emptyList()
        val step = SchedulerDomain.stepScreenBreaks(vm.state.value.eyeBreaks, record, now, inputs.periods, mode, inputs.around)
        commitBreakStep(record, step, now, mode)
        return step.events
    }

    /**
     * The last "user action" ([userAction]), applied where it happened ([SchedulerDomain.actScreenBreaks]), in the mode the line was
     * in: an unlock's is the lock's last instant. One after [upTo] (a wake's, while the line is walked to it) waits.
     */
    private fun applyPendingAction(now: Long, inputs: BreakInputs, upTo: Long = if (walking) now else Long.MAX_VALUE): List<org.example.project.scheduler.domain.BreakMachine.Event> {
        if (pendingAction.value > upTo) return emptyList()
        val told = actionToApply(_frozenBreaks.value?.machine, now)
        if (told == Long.MIN_VALUE) return emptyList()
        val at = minOf(maxOf(told, _frozenBreaks.value?.machine?.atMillis ?: told), now)
        val turned = turnMode(now, at - 1, inputs)
        val record = _frozenBreaks.value
        val mode = record?.machine?.baseMode ?: machineModeAt(at)
        val step = SchedulerDomain.actScreenBreaks(vm.state.value.eyeBreaks, record, at, inputs.periods, mode, inputs.around)
        commitBreakStep(record, step, now, mode)
        nextBreakTriggerMillis = Long.MIN_VALUE
        return turned + step.events
    }

    private fun actionToApply(machine: org.example.project.scheduler.domain.BreakMachine.State?, now: Long): Long {
        val told = pendingAction.getAndUpdate { Long.MIN_VALUE }
        val ask = lastActionBetween ?: return told
        val ending = machine?.let { org.example.project.scheduler.domain.BreakMachine.activesOf(it) }.orEmpty().filter { !it.byUser && !it.conducted && it.endMillis <= now }
        if (ending.isEmpty() || walking) return told
        return maxOf(told, runCatching { ask(ending.minOf { it.startMillis }, minOf(now, ending.maxOf { it.endMillis })) }.getOrNull() ?: told)
    }

    /** A step of the break machine made the record: published, persisted, and its transitions queued for the cues. */
    private fun commitBreakStep(
        previous: org.example.project.scheduler.domain.FrozenScreenBreaks?,
        step: SchedulerDomain.BreakStep,
        now: Long,
        mode: Int,
    ) {
        // A break an action cut and the rules placed again is still the break due at its first start, all the server asks
        // (`overdue_break_at_last_beat`): nothing to publish, or each key pressed through a due break would be a request.
        if (step.events.isEmpty() || step.events.any { it !is org.example.project.scheduler.domain.BreakMachine.Event.Cut && !(it is org.example.project.scheduler.domain.BreakMachine.Event.Started && it.again) }) presenceDirty = true
        if (step.events.any { it is org.example.project.scheduler.domain.BreakMachine.Event.Cut }) dueTold = false
        if (step.events.isNotEmpty()) {
            val floor = now - PENDING_CUE_REACH_MILLIS
            pendingBreakCues.removeAll { it.first.atMillis < floor }
            step.events.forEach { e ->
                pendingBreakCues += e to mode
                // scripts/collect-diagnostics.bat: every transition of the break machine, once — where a break was
                // entered, grown, ended, removed or owed, and in which mode — so a cue can be traced to its cause.
                Diagnostics.log("screen break: ${breakEventLabel(e)} (mode $mode)")
            }
        }
        if (step.record == previous) return
        _frozenBreaks.value = (if (step.record.away == awayStretches) step.record else step.record.copy(away = awayStretches)).remembering()
        answerActionsInBreaks(step.events)
        val pruneBefore = now - SchedulerDomain.SCREEN_BREAK_HISTORY_RETENTION_MILLIS
        // A banked or removed break, or a new machine state, is written at once: a restart continues from it.
        if (step.added.isEmpty() && step.removed.isEmpty() && step.record.machine == previous?.machine) {
            persistFront(step.record, now)
            return
        }
        lastFrozenPersistRealMillis = SystemAppClock.nowMillis()
        queueStoreWrite {
            runCatching {
                frozenBreakStore?.saveFrozenScreenBreaks(
                    step.added, step.record.untilMillis, step.record.lineMillis, pruneBefore, step.removed, step.record.machine,
                )
            }.onFailure { Diagnostics.log("screen-break history: could not persist (${it.message})") }
        }
    }

    // The breaks an action cut that have not ended since, whose end the script in force asks for a run at ([answerActionsInBreaks]).
    private val cutBreaks = HashSet<String>()

    // The last action in a break that nothing has answered yet: the script's kind of the break, and when.
    private var unansweredAction: Pair<String, Long>? = null

    // When what the script placed was last laid again around breaks an action moved, and the next time it is owed.
    private var lastRepairMillis: Long? = null
    private var repairOwed: Job? = null

    /**
     * *"if the chip is on UserAction and is on Break5, then from the chip, put Break5 100% on (0, 300]; run the generator
     * again"* ([org.example.project.scheduler.domain.GeneratedScript.runsAgainOnActionIn]). The break machine has put the
     * break again right of the action, and with it every break after it; the runs:
     *  - the instantaneous scheduler's, at once and whatever the script says: what it placed around the breaks where they
     *    stood has holes there now ([SchedulerIntent.RepairSchedule]). While the user goes on acting through the break its
     *    end is pushed on by each action, a few seconds each: the next one waits [REPAIR_INTERVAL_MILLIS] after the last,
     *    and answers them all;
     *  - the big scheduler's, where the script asks for it, once the break has ended: one run a break however many actions
     *    cut it, and from what the user did, not from time passing.
     *
     * What the user's own instructions do at an action in that break is done with the first ([SchedulerIntent.RunScript]).
     */
    private fun answerActionsInBreaks(events: List<org.example.project.scheduler.domain.BreakMachine.Event>) {
        var ended = false
        var cut = false
        for (e in events) {
            if (e is org.example.project.scheduler.domain.BreakMachine.Event.Cut) {
                // (what a change of mode asks is answered where it is: [answerModeChange])
                if (e.byMode) continue
                val kind = org.example.project.scheduler.domain.ScriptOfPlan.kindOfBreakLabel(e.label) ?: continue
                if (vm.state.value.script.runsAgainOnActionIn(kind)) cutBreaks += e.label
                unansweredAction = kind to e.atMillis
                cut = true
            } else if (e is org.example.project.scheduler.domain.BreakMachine.Event.Ended && cutBreaks.remove(e.label)) {
                ended = true
            }
        }
        // (a line walked through a sleep plans nothing: the landing does)
        if (walking) return
        if (ended) {
            repairOwed?.cancel()
            requestReschedule()
        } else if (cut && repairOwed?.isActive != true) {
            repairOwed = scope.launch {
                lastRepairMillis?.let { last ->
                    while (clock.nowMillis() < last + REPAIR_INTERVAL_MILLIS) sleepUntil(last + REPAIR_INTERVAL_MILLIS)
                }
                lastRepairMillis = clock.nowMillis()
                val (kind, at) = unansweredAction ?: return@launch
                unansweredAction = null
                val script = vm.state.value.script
                if (script.usersDue(at, actionIn = kind).isEmpty()) repairNow()
                else onScriptInForce { now, generation -> SchedulerIntent.RunScript(now, actionIn = kind, actedAtMillis = at, generation = generation) }
            }
        }
    }

    /** The instantaneous scheduler on what the script in force placed. */
    private fun repairNow(newRules: Boolean = false) {
        if (vm.state.value.automaticSchedule) onScriptInForce { now, generation -> SchedulerIntent.RepairSchedule(now, generation, newRules) }
    }

    /**
     * [intent] — a repair of what the script in force placed, or the user's own instructions in it whose trigger is met —
     * done at once, off the caller's thread. The run in flight it cuts goes on from there ([launchScriptRuns]).
     */
    private fun onScriptInForce(intent: (now: Long, generation: Long) -> SchedulerIntent): Job {
        val cut = stopRunInFlight()
        val generation = planGeneration
        return scope.launch {
            runPlan(intent(clock.nowMillis(), generation))
            if (cut) askAgainWhereOwed()
        }.also { progressivePlan = it }
    }

    /** [abandonRunningPlan], and whether there was a run to stop. */
    private fun stopRunInFlight(): Boolean {
        val running = progressivePlan?.isActive == true
        abandonRunningPlan()
        return running
    }

    /** A run was stopped: where it was the answer to a change of the rules, and had published none yet, it is asked for again. */
    private fun askAgainWhereOwed() {
        val state = vm.state.value
        if (state.script.runsAgainOnEdit && state.script.signature != SchedulerDomain.schedulingSignature(state)) requestReschedule()
    }

    private fun breakEventLabel(e: org.example.project.scheduler.domain.BreakMachine.Event): String =
        when (e) {
            is org.example.project.scheduler.domain.BreakMachine.Event.Started ->
                "${e.label} entered ${Diagnostics.formatInstant(e.startMillis)}–${Diagnostics.formatInstant(e.endMillis)}" +
                    if (e.conducted) " (conducted)" else ""
            is org.example.project.scheduler.domain.BreakMachine.Event.Due -> "${e.label} due ${Diagnostics.formatInstant(e.atMillis)}, refused by the mode"
            is org.example.project.scheduler.domain.BreakMachine.Event.Ended -> "${e.label} ended ${Diagnostics.formatInstant(e.endMillis)}"
            is org.example.project.scheduler.domain.BreakMachine.Event.Cut ->
                "${e.label} cut by ${if (e.byMode) "a mode" else "a user action"} ${Diagnostics.formatInstant(e.atMillis)}"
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
        queueStoreWrite {
            runCatching {
                frozenBreakStore?.saveFrozenScreenBreaks(
                    emptyList(), moved.untilMillis, moved.lineMillis, now - SchedulerDomain.SCREEN_BREAK_HISTORY_RETENTION_MILLIS,
                    emptyList(), moved.machine,
                )
            }.onFailure { Diagnostics.log("screen-break history: could not persist (${it.message})") }
        }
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
     * Where the app did not run on this computer, as far as what the OS recorded of its locks there was not read: before its first run
     * here, by its sessions, and what it [startedAfter].
     */
    private fun didNotRunHere(): List<TaskTimeRange> {
        val rows = runCatching { activeSessionStore?.loadActiveSessions() }.getOrNull() ?: return emptyList()
        val firstRun = rows.filter { it.deviceId == activeSessionDeviceId }.minOfOrNull { it.startMillis } ?: clock.nowMillis()
        val osId = org.example.project.scheduler.domain.DeviceAssociation.osUnlockDeviceId(activeSessionDeviceId)
        val before = TaskTimeRange(Long.MIN_VALUE, firstRun).takeIf { rows.none { it.deviceId == osId && it.startMillis < firstRun } }
        return listOfNotNull(before, startedAfter?.let { TaskTimeRange(it.first, it.second) })
    }

    /** Walk the line over `[lastLine, now]`, the stretch the app did not run in ([reportTimeGap]), the device [unlocked] where its OS recorded it. */
    private fun catchUpAfterNotRunning(lastLine: Long, now: Long, unlocked: List<TaskTimeRange>) {
        Diagnostics.log(
            "the app was not running for ${(now - lastLine) / 60_000}min (${Diagnostics.formatInstant(lastLine)}): " +
                "the line catches up, the device unlocked over ${Diagnostics.formatRanges(unlocked)}",
        )
        reportTimeGap(lastLine, now, unlocked)
    }

    /**
     * The app runs again from [now], the instant the line lands at: this device's session starts there, or its lock. The one it
     * was stopped in went on for as long as the breaks were moved with a device unlocked: its end is written at each tick only.
     */
    private suspend fun awakeFrom(now: Long) {
        val seen = _frozenBreaks.value?.machine?.takeIf { !org.example.project.scheduler.domain.ChipMode.locked(it.baseMode) }?.atMillis
        if (seen != null) activeSessionMutex.withLock {
            val last = runCatching { activeSessionStore?.loadActiveSessions() }.getOrNull()?.filter { it.deviceId == activeSessionDeviceId }?.maxByOrNull { it.endMillis }
            if (last != null && last.endMillis < seen && seen - last.endMillis <= DEVICE_SLEEP_THRESHOLD_MILLIS) {
                persistSessionLocked(last.copy(endMillis = seen, updatedAtMillis = SystemAppClock.nowMillis()))
            }
        }
        noteScreenSignal(now)
        advanceActiveSession(now, effectiveScreenActive(), suspended = false)
    }

    /**
     * **The mode the now-line is in, right now** — the one reading,
     * shared by the reducer's fills ([SchedulerReducer.tpMode]) and by the display (`App.kt` asks
     * [SchedulerDomain.anyDeviceUnlockedAt] over the same flows).
     */
    fun tpModeNow(nowMillis: Long = if (walking) walkedTo else clock.nowMillis()): Int = machineMode(nowMillis)

    /**
     * Is a device of the account unlocked at the line, [nowMillis]?
     *
     * Read at every move of the line, so it is not re-derived from
     * the pause history each time — for the same inputs the answer only changes once, at the instant an open pause
     * begins; it is recomputed when an input changes (an edge the platform announces) or the line passes that instant.
     */
    private fun unlockedNow(nowMillis: Long): Boolean {
        val gaps = _inactivityGaps.value
        val inactive = _inactiveSince.value
        val active = _activeSince.value
        val held = unlockedCache
        if (held != null && held.gaps === gaps && held.inactive == inactive && held.active == active &&
            nowMillis > held.stableAfterMillis
        ) {
            return held.unlocked
        }
        val unlocked = SchedulerDomain.anyDeviceUnlockedAt(gaps, inactive, active, nowMillis)
        // The answer can only change where the line crosses an edge the inputs hold: a pause's end (a derived one ends
        // where it was derived), the start of the open one, the instant activity resumed.
        val lastEdge =
            maxOf(
                gaps.maxOfOrNull { it.endEpochMillis } ?: Long.MIN_VALUE,
                inactive ?: Long.MIN_VALUE,
                active ?: Long.MIN_VALUE,
            )
        unlockedCache = UnlockedCache(gaps, inactive, active, unlocked, maxOf(lastEdge, nowMillis - 1))
        return unlocked
    }

    /**
     * **What is asked of the chip, as it is now** — re-read on the clock at every change of what it is read from
     * (a derive, a session opened or finalized, a mode the user switched). The one reading the user's mode rules
     * ([launchTpModeReschedule]) and the calendar share: the calendar used to re-derive it at its own display instant,
     * which is resampled only at the calendar's next boundary — minutes behind the clock — so a derive whose last pause
     * ended at a session opened just after launch read as "every device locked" until the display caught up,
     * and the calendar drew no screen break at all (anomaly 2026-11-30).
     */
    val devicesTpMode: Flow<Int> by lazy { modesHere.map { it.first }.distinctUntilChanged() }

    /** What is asked of the chip, and the modes that are on: a mode transition is a change of either. */
    private val modesHere: Flow<Pair<Int, List<org.example.project.scheduler.domain.LineMode>>> by lazy {
        combine(_inactivityGaps, _inactiveSince, _activeSince, vm.state.map { it.modeSwitches }.distinctUntilChanged()) { _, _, _, _ ->
            devicesTpModeNow() to org.example.project.scheduler.domain.LineModes.onAt(vm.state.value.modeSwitches, clock.nowMillis())
        }.distinctUntilChanged()
    }

    /** [devicesTpMode]'s current value, for a collector's first frame. */
    fun devicesTpModeNow(): Int =
        clock.nowMillis().let { now ->
            SchedulerDomain.tpMode(vm.state.value, SchedulerDomain.anyDeviceUnlockedAt(_inactivityGaps.value, _inactiveSince.value, _activeSince.value, now), now)
        }

    private class UnlockedCache(
        val gaps: List<TaskTimeRange>,
        val inactive: Long?,
        val active: Long?,
        val unlocked: Boolean,
        /** The answer holds for every line past this instant: where it was read, or the start of an open pause not yet reached. */
        val stableAfterMillis: Long,
    )

    private var unlockedCache: UnlockedCache? = null

    /**
     * *"Edits from the user (including mode switches) win over what is on the line"*: a mode switched, here or on another device, is on
     * the line from where it was switched. At the chip the break machine goes over to it ([turnMode]); behind it — another
     * device's switch, or one undone — the past is walked again.
     */
    private fun launchModeSwitches() = scope.launch {
        var known = vm.state.value.modeSwitches
        vm.state.map { it.modeSwitches }.distinctUntilChanged().collect { switches ->
            val from = org.example.project.scheduler.domain.LineModes.firstDifference(known, switches) ?: return@collect
            known = switches
            // (what a lock now has to last may change with it, the mode at the chip or not: [restedAway])
            presenceDirty = true
            breakMachineRearmed.update { it + 1 }
            if (from < (_frozenBreaks.value?.machine?.atMillis ?: Long.MIN_VALUE)) refreshDerivedPausesNow()
        }
    }

    /**
     * *""screen on" (but can be edited later by the user)"*: said, or taken back, here or on another device, the past is read again
     * with it ([localDerivedPauses]).
     */
    private fun launchScreenOnEdits() = scope.launch {
        vm.state.map { it.panels }.distinctUntilChanged { a, b -> a === b }
            .map { org.example.project.scheduler.domain.ScreenOnEdits.of(it) }.distinctUntilChanged()
            .drop(1).collect { refreshDerivedPausesNow() }
    }

    /**
     * What the default rules read of a mode transition is answered where the break machine goes over to it ([turnMode]). The
     * user's own rules may read the mode (a "mode rule"): the flip is then a change of what the scheduler answers.
     */
    private fun launchTpModeReschedule() = scope.launch {
        modesHere.drop(1).collect { (mode, on) ->
            Diagnostics.log("the mode at the chip is now $mode (${DynamicPeriods.modeLabel(mode)}), on: ${on.joinToString { it.title }.ifEmpty { "none" }}")
            // *"if 1 mode transition happened, then run the generator again"* — and what the user wrote in the script for it.
            val state = vm.state.value
            if (state.automaticSchedule && state.script.usersDue(clock.nowMillis(), modeChanged = true).isNotEmpty()) {
                onScriptInForce { now, generation -> SchedulerIntent.RunScript(now, modeChanged = true, generation = generation) }.join()
            }
            if (state.userRules.isNotBlank() && state.script.runsAgainOnModeChange) requestReschedule()
        }
    }

    /**
     * PRD §8/§15: this device's "I'm away" episodes as the store has them - the seed for
     * [declaredAwaySpans] at construction, which is what makes a declaration survive a restart.
     *
     * A row the store still holds OPEN (the app was killed while the button was on) comes back as a CLOSED
     * span ending at its last beat, exactly like a live `device_active_session` row: the stretch the user
     * declared is a fact whatever became of the process, while how much longer it ran past the last thing
     * the app saw is not knowable. The BUTTON is deliberately not restored with it - it is a live
     * declaration, and a restarted app that re-asserted it would be claiming an absence it cannot see the
     * end of (only a lock->unlock edge clears the flag, and a machine left unlocked never produces one).
     */
    private fun loadPersistedAwaySpans(): List<TaskTimeRange> {
        val floor = clock.nowMillis() - DECLARED_AWAY_LOOKBACK_MILLIS
        val stored = runCatching { declaredAwayStore?.loadDeclaredAwaySpans() }.getOrNull() ?: return emptyList()
        return stored
            .filter { it.endMillis > it.startMillis && it.endMillis > floor }
            .map { TaskTimeRange(it.startMillis, it.endMillis) }
    }



    /**
     * **The runs the script in force asks for at the chip's position** (`docs/scheduler/scheduler requirements.md`): *"if
     * the chip is at or after X, then run the generator again"* — where what it placed gets short, later the lower `q`
     * is ([SchedulerDomain.nextRunAfterMillis]), or at once where the run that published it goes on (a program that
     * stopped in the middle of one resumes it here); and the script at the absolute start, *"only an instruction to run
     * the rules generator once as soon as possible"*, which is also what stands after a pull of other rules.
     *
     * A script the user edited may ask for none before the line reaches the end of what it placed. *"As soon as $i_c$ has
     * a schedule that is obviously wrong or doesn't satisfy docs\scheduler\, the instantaneous scheduler starts"*: with
     * less than its ten seconds left, it does, whatever the script says; what it publishes asks for the big scheduler.
     *
     * And the instructions the user wrote in it for a position of the chip, each done when it comes there. A script the
     * user has just edited stops the run in flight, which started from the one before: *"Edits from the user … win over
     * what is on the line"*; where the script still asks for it, it goes on from the edited one.
     *
     * § *Rule Structure*: it sleeps until the instant it is armed for, and is armed again by the next script and nothing
     * else: no poll, and no reading of the timeline.
     */
    private fun launchScriptRuns() = scope.launch {
        // Last instant a run was dispatched, kept OUTSIDE `collectLatest` so it survives the restart the
        // run's own script causes — it is what floors the rate (below).
        var lastRefillMillis: Long? = null
        // The rate's floor; finer while accelerated (re-checked each pass — the speed changes at runtime).
        fun pollInterval(): Long = if (timeAccelerated()) ADVANCE_TICK_MILLIS_ACCEL else ADVANCE_TICK_MILLIS_PROD
        fun editedAt(script: org.example.project.scheduler.domain.GeneratedScript): Long? =
            script.chipMillis.takeIf { script.by == org.example.project.scheduler.domain.GeneratedScript.By.User }
        // (one loaded with the app was edited before it started)
        var editSeen = editedAt(vm.state.value.script)
        vm.state.map { it.script }.distinctUntilChanged { a, b -> a.sameInstructions(b) }.collectLatest { script ->
            if (editedAt(script) != null && editedAt(script) != editSeen && stopRunInFlight()) askAgainWhereOwed()
            editSeen = editedAt(script)
            var usedUp = false
            while (true) {
                val now = clock.nowMillis()
                val mine = script.nextUsersAtMillis()?.takeIf { !script.isInitial && vm.state.value.automaticSchedule }
                if (mine != null && mine <= now) {
                    onScriptInForce { at, generation -> SchedulerIntent.RunScript(at, generation = generation) }.join()
                    // (done, they are not in the script any more, and this collector starts again on it: here, they were stopped)
                    tickDelay(pollInterval())
                    continue
                }
                val asked = if (script.isInitial) now else script.nextRunAtMillis(now, SchedulerReducer.tpMode())
                val end = script.untilMillis - SchedulerDomain.FIRST_DEFINITIVE_MILLIS
                usedUp = asked == null || (asked > now && asked > end)
                val due = if (asked == null || usedUp) maxOf(end, now) else asked
                if (due > now) {
                    sleepUntil(if (mine == null) due else minOf(due, mine))
                    continue
                }
                // A run still in flight is what answers it. Wait for IT, not for a poll.
                val running = progressivePlan
                if (running?.isActive == true) {
                    running.join()
                    continue
                }
                break
            }
            // (its own script asks for the big scheduler at once, and no floor stands between the two: ten seconds are short)
            if (usedUp && vm.state.value.automaticSchedule) {
                instantStageNow()
                return@collectLatest
            }
            // Floor the RATE as well as the due instant: a run stopped before its end leaves a script that asks for the
            // generator at once, and this collector restarts on that very script. With no floor (and a due instant read
            // off the panels, which a refill could not always move past the line), the fill ran hundreds of times a
            // second on the UI thread, and since a `Window` is only shown once it presents a frame, the app came up as
            // a tray icon with no window at all (2026-07-28).
            while (lastRefillMillis?.let { clock.nowMillis() - it < pollInterval() } == true) {
                tickDelay(pollInterval())
            }
            lastRefillMillis = clock.nowMillis()
            // An EXTENSION, not a re-plan: the line moving on is not a rule change, so the run goes on from the script
            // in force — what it placed is kept, and only what lies past it is given.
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
            org.example.project.scheduler.platform.AudioPlayer.volumeChanged()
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
    // PRD §15 / docs/invariants/screen-breaks.md "each fires exactly once, in order": the ONE ordered cue sweep. Every now-line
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
                    // A look-away an action cut ends later: its "resume" moves with it, and it is not announced again.
                    for ((e, _) in breakCues) {
                        if (e is org.example.project.scheduler.domain.BreakMachine.Event.Cut && e.label == DynamicPeriods.LABEL_20S) {
                            val told = pendingEnds.filterTo(HashSet()) { it > e.atMillis }
                            if (told.isNotEmpty()) { pendingEnds = pendingEnds - told; resumeOwed = true }
                        } else if (e is org.example.project.scheduler.domain.BreakMachine.Event.Started && e.again && e.label == DynamicPeriods.LABEL_20S && resumeOwed) {
                            pendingEnds = pendingEnds + e.endMillis
                            resumeOwed = false
                        }
                    }
                    val windDowns = pendingWindDowns.toList()
                    pendingWindDowns.clear()
                    val reminderTags = pendingReminders.toList()
                    pendingReminders.clear()
                    val notices = pendingNotices.toList()
                    pendingNotices.clear()
                    val crossings =
                        breakCues.groupBy({ it.second }, { it.first }).flatMap { (eventMode, events) ->
                            SchedulerDomain.cueCrossings(
                                screenBreaks = st.eyeBreaks,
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
                                screenBreaks = st.eyeBreaks,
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
                    val currentPanel = cursor.panel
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
                                // instead of being lost to a level that had already moved on.
                                if (deviceUnlocked()) {
                                    lastNotifiedTaskId = currentTaskId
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
                                // away from the screen the break is about.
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
                                        val poseEnd = due + breakLengthAt(st, title, due)
                                        val blinks = blinksAsked(st, title)
                                        if (blinks) startBlinkSet()
                                        notifyUser(
                                            org.example.project.scheduler.state.NotificationTitles.SCREEN_BREAK,
                                            screenBreakNotificationBody(st, title, due, poseEnd, blinks),
                                            spoken = SpokenMessages.screenBreak(
                                                title,
                                                SchedulerDomain.screenBreakFollowOn(st.panels, due, poseEnd),
                                                blinks,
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
                                    // (an eye break is a cue about the screen: its user has left a locked one)
                                    if (crossing.periodKind in PeriodKinds.BREAK_KINDS && !deviceUnlocked()) {
                                        Diagnostics.log("period notice $id suppressed: device locked")
                                    } else if (lateness > ALARM_FRESH_MILLIS) {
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
                                    if (cueSweep.realLatenessMillis(wd) <= LOOK_AWAY_START_FRESH_MILLIS &&
                                        deviceUnlocked()
                                    ) {
                                        notifyUser(org.example.project.scheduler.state.NotificationTitles.STOP_WORK, "Wind down — bedtime in 1 hour", spoken = SpokenMessages.WIND_DOWN)
                                    }
                                }
                            }
                        }
                    }

                    // "15 squeeze-blinks" where the eyes rest without a break: a break's own are told with it.
                    val blinkPlaces = pendingBlinks.toList()
                    pendingBlinks.clear()
                    blinkPlaces.forEach { at ->
                        firings += Firing(at, 7) {
                            // (a rest the plan moved by a little is the one told of)
                            if (blinkSet?.isActive == true || at - blinksTold in 0 until BLINKS_TOLD_AGAIN_MILLIS) return@Firing
                            if (cueSweep.realLatenessMillis(at) > ALARM_FRESH_MILLIS || !deviceUnlocked() || !lastUsedHere()) {
                                Diagnostics.log("guided blinks at ${Diagnostics.formatInstant(at)} not told: late, locked or another device's")
                                return@Firing
                            }
                            startBlinkSet()
                            notifyUser(
                                org.example.project.scheduler.state.NotificationTitles.BLINKS, org.example.project.scheduler.domain.BlinkSet.PROMPT,
                                spoken = SpokenMessages.BLINKS, target = NotificationTarget.Calendar,
                            )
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

                    // Fire everything in true boundary order (docs/invariants/screen-breaks.md "in order").
                    firings.sortedWith(compareBy({ it.instant }, { it.tie })).forEach { it.run() }

                    // Keep the pose de-dupe map bounded: retain only still-existing rest-pose titles.
                    val restTitles = st.eyeBreaks.filter { it.restBreak }.map { it.title }.toSet()
                    sidePoseNotifiedDue = sidePoseNotifiedDue.filterKeys { it in restTitles }

                    // Self-delay to the next ARMED TRIGGER (§ *Rule Structure*), so a cue fires at its instant and not up
                    // to a tick late: the break machine's next transition, the cursor's next boundary (a panel edge, a
                    // wind-down, a reminder), a look-away's resume. Each is a number the rules already hold.
                    val nextEnd = pendingEnds.filter { it > simNow }.minOrNull()
                    val next =
                        listOfNotNull(
                            nextBreakTriggerMillis.takeIf { it > simNow && it != Long.MAX_VALUE },
                            cursor.nextTriggerMillis()?.takeIf { it > simNow },
                            breakNoticesAhead().map { it.atMillis }.filter { it > simNow }.minOrNull(),
                            blinkSetsAlone().firstOrNull { it > simNow },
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
     * memory limit managers (`docs/scheduler/scheduler requirements.md`). Until 2026-12-04 it was written once the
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
    private fun screenBreakNotificationBody(st: SchedulerState, title: String, startMillis: Long, endMillis: Long, blinks: Boolean = false): String =
        SchedulerDomain.withTimelineLines(
            SchedulerDomain.screenBreakStartNotificationMessage(st.panels, title, startMillis, endMillis) +
                if (blinks) "\n" + org.example.project.scheduler.domain.BlinkSet.PROMPT else "",
            SchedulerDomain.notificationTimelineLines(
                st, SchedulerDomain.screenBreakKindOf(st.eyeBreaks, title), startMillis, endMillis, tz,
            ),
        )

    /** How long the break [title] announced at [due] is: they are not all as long where the account's goals ask for several lengths. */
    private fun breakLengthAt(st: SchedulerState, title: String, due: Long): Long {
        val pose = st.eyeBreaks.firstOrNull { it.title == title } ?: return 0L
        val machine = _frozenBreaks.value?.machine
        val inputs = breakInputs
        if (pose.goals == null || machine == null || inputs == null) return pose.durationMillis
        return breaksAhead(machine, inputs).firstOrNull { it.endMillis > due }?.let { it.endMillis - it.startMillis } ?: pose.durationMillis
    }

    /** Whether the break [title], announced now, starts with the guided blinks: the kind asks for them, a set of the day is here, and this is the device last used. */
    private fun blinksAsked(st: SchedulerState, title: String): Boolean {
        val kind = SchedulerDomain.screenBreakKindOf(st.eyeBreaks, title) ?: return false
        if (!st.periodKindConfig.guidesBlinks(kind)) return false
        val now = clock.nowMillis()
        val grace = org.example.project.scheduler.domain.BlinkSet.GRACE_MILLIS
        return blinkSetsRead().any { it in now - grace..now + grace } && lastUsedHere()
    }

    /** Whether this is the device of the account last used: the one that guides, alone. */
    private fun lastUsedHere(): Boolean {
        val peer = lastPeerActionSecond
        // (what the peers did is known as their rows arrive: one not heard of yet keeps this device's tones)
        return peer == Long.MIN_VALUE || maxOf(lastHandsMillis.floorDiv(1000), lastActionElsewhere(peer * 1000) ?: Long.MIN_VALUE) >= peer
    }

    /** The second of the last action on this device since [fromMillis] that no event told of (a phone's other apps), or null. */
    private fun lastActionElsewhere(fromMillis: Long): Long? =
        lastActionBetween?.let { ask -> runCatching { ask(fromMillis, clock.nowMillis()) }.getOrNull() }?.floorDiv(1000)

    /**
     * **The guided squeeze-blinks** ([org.example.project.scheduler.domain.BlinkSet]) of a rest announced now, a break or not: once the hands have been
     * off the device for `SETTLE_MILLIS`, one [VoiceCue.BlinkCycle] a blink. From the ANNOUNCEMENT, not from where the break is entered: in the default mode
     * a break due at a screen is entered only once the screen is off ([tellDue]), where the device says nothing.
     *
     * An action or a lock stops the tones and the set is not done: it goes to a later place of the day, never to this break, which an
     * action only pushes on. Heard to its end, it is one of the account's ([SchedulerState.blinkSets]). Tones, not a phrase: the voice switch says nothing of them.
     */
    private fun startBlinkSet() {
        val rule = org.example.project.scheduler.domain.BlinkSet
        blinkSet?.cancel()
        val announcedAt = clock.nowMillis()
        blinksTold = announcedAt
        blinkSet = scope.launch {
            while (true) {
                val from = maxOf(announcedAt, lastHandsMillis, lastActionElsewhere(announcedAt)?.times(1000) ?: Long.MIN_VALUE) + rule.SETTLE_MILLIS
                if (from > announcedAt + rule.GIVE_UP_MILLIS) {
                    Diagnostics.log("guided blinks: not started, the user is still acting")
                    return@launch
                }
                val left = from - clock.nowMillis()
                if (left <= 0L) break
                delay(left)
            }
            val startedAt = clock.nowMillis()
            blinkTones = true
            try {
                repeat(rule.BLINKS) {
                    val st = vm.state.value
                    val refused =
                        when {
                            !st.notificationsEnabled || st.soundMuted -> "muted"
                            !rule.wanted(st) -> "switched off"
                            deviceKind != DeviceKind.Phone && !deviceUnlocked() -> "device locked"
                            lastActionElsewhere(startedAt)?.let { it * 1000 > startedAt } == true -> "the user acted"
                            else -> null
                        }
                    if (refused != null) {
                        Diagnostics.log("guided blinks: stopped at ${it + 1} of ${rule.BLINKS}, $refused")
                        return@launch
                    }
                    speak(VoiceUtterance.of(VoiceCue.BlinkCycle))
                    delay(rule.CYCLE_MILLIS)
                }
                speak(VoiceUtterance.of(VoiceCue.BlinkOpen))
            } finally {
                blinkTones = false
            }
            vm.dispatchNow(SchedulerIntent.RecordBlinkSet(startedAt))
            notifyUser(
                org.example.project.scheduler.state.NotificationTitles.BLINKS_DONE, rule.DONE,
                spoken = SpokenMessages.BLINKS_DONE, target = NotificationTarget.Calendar,
            )
        }
    }

    /** Stops the set asked for, its tone cut where it is: it stays due. */
    private fun stopBlinkSet(why: String) {
        val job = blinkSet?.takeIf { it.isActive } ?: return
        val sounding = blinkTones
        job.cancel()
        Diagnostics.log("guided blinks: stopped, $why")
        if (sounding) stopSpeech()
    }

    fun restartLookAway() {
        val st = vm.state.value
        val lookAway = SchedulerDomain.LOOK_AWAY
        stopBlinkSet("a look-away was asked for")
        stopSpeech()
        pendingEnds = emptySet()
        manualLookAwayJob?.cancel()
        manualLookAwayJob = scope.launch {
            // The break is the full duration counted from when the user was TOLD — but the message says what
            // it runs out into (PRD §15), so the window is measured before the cue rather than after it, and
            // `resumeAt` is re-read from the clock below so the recorded occurrence is unchanged.
            val startedAt = clock.nowMillis()
            // The press IS the user's edit (`docs/scheduler/scheduler requirements.md`: the line is modified only by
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
     * [restartLookAway] returns silently when no look-away break exists, a ping outside a break
     * changes nothing, and [forceTaskSwitch]'s own announcement only comes if the re-plan actually starts a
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
     *  - [GlobalShortcut.LookAwayNow]: [restartLookAway] posts the break's own "Eye break" notification at once, so a
     *    receipt would be a second pop-up for one press.
     */
    fun announceShortcutReceived(shortcut: GlobalShortcut) {
        if (shortcut == GlobalShortcut.PickTask) return
        if (shortcut == GlobalShortcut.LookAwayNow) return
        // The chord the ACCOUNT is bound to, not the one the enum ships with (PRD §7: the
        // keyboard-shortcuts window can rebind these three). A receipt naming a chord the user does not
        // have would be worse than none — it is the one line they check when a press seems to go nowhere.
        val chord = GlobalShortcutBindings.chordOf(vm.state.value.shortcutBindings, shortcut)
        // Written: the chord and what it does, so two presses in a row can be told apart. Spoken: only what the
        // press does now ("Ping"), never the chord the user has just struck.
        notifyUser(
            SHORTCUT_RECEIVED_TITLE,
            "$chord — ${shortcutReceiptAction(shortcut)}",
            spoken = SpokenMessages.shortcutReceipt(shortcut, vm.state.value.notificationsEnabled),
        )
    }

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
    /** How far this process has read the OS record of locks and unlocks ([recordOsUnlocks]); null before the first read. */
    private var osUnlocksReadThrough: Long? = null

    /** Where a computer's is still to be read ([didNotRunHere]); null: not looked for yet. */
    private var osUnlocksToRead: List<TaskTimeRange>? = null

    /** The stretch the app was closed over before it started ([notRunningGap]). */
    private var startedAfter: Pair<Long, Long>? = null

    private suspend fun osUnlocksUnread(): List<TaskTimeRange> =
        osUnlocksToRead ?: withContext(Dispatchers.Default) { didNotRunHere() }.also { osUnlocksToRead = it }

    /** One read of the OS record at a time: a lock and an unlock a second apart ask once. */
    private val osUnlockReading = kotlinx.coroutines.sync.Mutex()

    /**
     * `docs/scheduler/scheduler requirements.md` (2026-12-19): *"If the app looks at the records of locks and unlocks of
     * the device, and for each period no device associated with the account at that time was unlocked, there is a no
     * "exhausting the eyes" period."* The stretches the OS recorded this device unlocked since the last read (the first
     * read reaches back over the derive's horizon) are kept as its activity rows, under
     * [org.example.project.scheduler.domain.DeviceAssociation.osUnlockDeviceId], beside its app sessions: they ride the
     * next reconcile to the account it was associated with then, and the account's pauses are derived again here.
     * Nothing is recorded where the OS cannot tell (`null`) or does not answer within [LOCK_QUERY_MILLIS].
     *
     * A computer's is read only where the app did not run: there its own sessions say more (Windows records a sleep, not a
     * lock).
     */
    private fun recordOsUnlocksLater() {
        if (!recordOsUnlocks || activeSessionStore == null) return
        scope.launch { recordOsUnlocksNow() }
    }

    /** [recordOsUnlocksLater] of an engine that starts now, awaited: for a test. */
    internal suspend fun recordOsUnlocksForTest() {
        startedAfter = notRunningGap()
        osUnlocksToRead = null
        recordOsUnlocksNow()
    }

    private suspend fun recordOsUnlocksNow() {
        if (!recordOsUnlocks) return
        val store = activeSessionStore ?: return
        val recorded = osUnlockReading.withLock {
            val now = clock.nowMillis()
            val floor = now - PAUSE_DERIVE_HORIZON_MILLIS
            if (deviceKind != DeviceKind.Phone) {
                var any = false
                val unread = osUnlocksUnread()
                for ((k, r) in unread.withIndex()) {
                    val since = maxOf(floor, r.startEpochMillis)
                    if (since < r.endEpochMillis) readOsUnlocks(store, since, r.endEpochMillis) ?: break
                    osUnlocksToRead = unread.drop(k + 1)
                    any = true
                }
                return@withLock any
            }
            val from =
                osUnlocksReadThrough ?: withContext(Dispatchers.Default) {
                    val osId = org.example.project.scheduler.domain.DeviceAssociation.osUnlockDeviceId(activeSessionDeviceId)
                    runCatching { store.loadActiveSessions() }.getOrDefault(emptyList()).filter { it.deviceId == osId }.maxOfOrNull { it.endMillis }
                } ?: floor
            val since = maxOf(floor, from)
            if (since >= now) return@withLock false
            val first = osUnlocksReadThrough == null
            val stretches = readOsUnlocks(store, since, now) ?: return@withLock false
            first || stretches.isNotEmpty()
        }
        if (recorded) refreshDerivedPausesNow()
    }

    /** Where the OS recorded this device unlocked over `[since, until)`, kept as its rows; null: it cannot tell, or not in time. */
    private suspend fun readOsUnlocks(store: ActiveSessionStore, since: Long, until: Long): List<TaskTimeRange>? {
        val query = scope.async(Dispatchers.Default) { runCatching { lockedIntervalsQuery(since, until) }.getOrNull() }
        val locked = withTimeoutOrNull(LOCK_QUERY_MILLIS) { query.await() } ?: return null
        osUnlocksReadThrough = until
        val stretches = org.example.project.scheduler.domain.DeviceAssociation.unlockedStretches(locked, since, until)
        if (stretches.isEmpty()) return stretches
        withContext(Dispatchers.Default) {
            val osId = org.example.project.scheduler.domain.DeviceAssociation.osUnlockDeviceId(activeSessionDeviceId)
            val existing = runCatching { store.loadActiveSessions() }.getOrDefault(emptyList()).filter { it.deviceId == osId }
            // A stretch that goes on from the last one read lengthens that row (the same key) rather than adding one.
            val rows = stretches.map { r ->
                val before = existing.firstOrNull { it.startMillis <= r.startEpochMillis && r.startEpochMillis <= it.endMillis }
                if (before != null) before.copy(endMillis = maxOf(before.endMillis, r.endEpochMillis), updatedAtMillis = until)
                else ActiveSessionRecord(osId, r.startEpochMillis, r.endEpochMillis, until, sessionKind)
            }
            runCatching { store.saveActiveSessions(rows) }
        }
        Diagnostics.log("OS record of locks read from ${Diagnostics.formatInstant(since)}: unlocked over ${Diagnostics.formatRanges(stretches)}")
        return stretches
    }

    /**
     * Where this device was unlocked over `[fromMillis, toMillis)`, the app closed or asleep, by its OS record: none where it cannot
     * tell, as nothing then says it was.
     */
    private suspend fun unlockedMeanwhile(fromMillis: Long, toMillis: Long): List<TaskTimeRange> {
        val store = activeSessionStore
        if (!recordOsUnlocks || store == null) return emptyList()
        return osUnlockReading.withLock {
            readOsUnlocks(store, maxOf(fromMillis, toMillis - PAUSE_DERIVE_HORIZON_MILLIS), toMillis)?.also {
                if (deviceKind != DeviceKind.Phone) osUnlocksToRead = osUnlocksUnread().filterNot { r -> r.startEpochMillis >= fromMillis && r.endEpochMillis <= toMillis }
            }
        }.orEmpty()
    }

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
        // One instant for the action an unlock is and for where the session starts: the rest ends there.
        val now = clock.nowMillis()
        noteScreenSignal(now)
        scope.launch { advanceActiveSession(now, effectiveScreenActive(), suspended = false) }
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
         * placement query of its own. That is what keeps the walk-away gate and what the calendar draws from ever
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
         * **What a lock now has to last for a break due to be over**, as the two dues the server knows: it tells the pause is over
         * once the account has been away for the length of the longest one due. A break goes on with no device unlocked, for its own
         * length, wherever the eyes rest there (every mode but "no break"); where nothing rests, a lock ends none.
         */
        internal fun restedAway(lockedMode: Int, fiveMin: Long?, fifteenMin: Long?): NextBreakState {
            val chip = org.example.project.scheduler.domain.ChipMode
            return if (!chip.refusesEveryBreak(lockedMode)) NextBreakState(fiveMin, fifteenMin) else NextBreakState(null, null)
        }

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
