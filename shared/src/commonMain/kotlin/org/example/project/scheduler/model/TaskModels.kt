package org.example.project.scheduler.model

import kotlin.jvm.JvmInline
import kotlinx.datetime.DayOfWeek
import org.example.project.scheduler.domain.PeriodKinds

/** PRD §10: a task's minimum time defaults to 45 minutes. */
const val DEFAULT_MINIMUM_MINUTES: Int = 45

data class Task(
    val id: TaskId,
    val title: String,
    val childTaskIds: List<TaskId> = emptyList(),
    /** Cells referencing this task, ordered by shortest path (maintained on mutation). */
    val occurrences: List<CellId> = emptyList(),
    /** Shared sublist for all cells pointing at this task (mirrored sub-trees). */
    val childListId: CellListId? = null,
    /**
     * PRD §10 Minimum time for a task: the smallest duration (in minutes) the scheduler may allocate
     * to this task. Stored on the task object; edited via the per-row min-time input field. Defaults
     * to [DEFAULT_MINIMUM_MINUTES] (45 min) so a freshly created task already has a usable slot.
     */
    val minimumMinutes: Int = DEFAULT_MINIMUM_MINUTES,
    /**
     * User rule 2026-11-16: *"the evolution of … its minimum length target with any mathematical formula"* — the minimum,
     * in minutes, as a formula of the instant ([org.example.project.scheduler.domain.TimeFormula]). Blank (the default, and
     * every payload written before it): [minimumMinutes] at every instant. Authoritative: persisted and synced.
     */
    val minimumFormula: String = "",
    /**
     * User-authored numeric inputs for formulas, keyed by their formula identifier. Values are integers from 0 to 5.
     * Authoritative task data: persisted, synced, and included in the scheduling signature when used by an evolution.
     */
    val inputValues: Map<String, Int> = emptyMap(),
    /**
     * PRD §8/§9 Task record: the periods during which the user did this task, used by the calendar
     * (visualization) and the scheduler (the §9 task score's recent-share term). Per PRD §8 this is intentionally
     * excluded from the Undo/Redo history state (see [org.example.project.scheduler.state.SchedulerState]).
     */
    val record: List<TaskTimeRange> = emptyList(),
    /**
     * PRD §13 Schedule Unit: an ordered list of named sub-steps (each with its own spanning time) that
     * subdivide this task's allotted slot. Empty when the task has no schedule unit. Only meaningful for
     * leaf tasks (PRD §13: the Edit window shows the schedule-unit section only when the task has no
     * child task).
     * Part of the Task Tree domain object (PRD §6), so edits go through the content Undo/Redo history.
     */
    val scheduleUnit: List<ScheduleUnitEntry> = emptyList(),
    /**
     * Free-form text document attached to this task, shown/edited in the third section of the PRD §13
     * Edit window (opened from a populated cell's right-click menu). Empty when the task has no notes. Part of the
     * Task Tree domain object (PRD §6), so edits go through the content Undo/Redo history.
     */
    val text: String = "",
    /**
     * `side-dev/README.md` § *Restrictive Period*: **this task's resilience to each kind of restrictive
     * period** — a multiplier in `[0, 1]` on its priority percentage for as long as a period of that kind
     * lasts. `0` forbids the task there, `1` leaves it untouched, and anything between scales its share.
     *
     * It is stored as **overrides only**: a kind absent from the map takes
     * [org.example.project.scheduler.domain.PeriodKinds.defaultResilience], which is `0` for "inactivity", "sleep" and every
     * kind the user defined, and `1` for the others, which turn nobody away by themselves. Two things follow, and they are
     * the whole reason for that shape:
     * - **a kind the user has only just defined is added to every task at `0`** — a restrictive period
     *   restricts, so a new one turns everybody away until the period's own edit window gives somebody a
     *   value above zero. Nothing is written to a single task to say so, which is what makes defining a kind
     *   free however many tasks the account holds, and what makes a task created *later* carry the same
     *   answer as the ones that were already there;
     * - **there is no "on screen" flag any more.** An on-screen task is one with a `0` against
     *   [org.example.project.scheduler.domain.PeriodKinds.NO_SCREEN] — read through [onScreen], which is a
     *   *derivation*, never a second piece of state. So is who may be in a screen break or in the hour before bed: whoever
     *   does not need the eyes, which rest there
     *   ([org.example.project.scheduler.domain.SchedulerDomain.periodRefuses]).
     *
     * Authoritative — nothing re-derives it — so it is persisted and synced with the rest of the task.
     */
    val resilience: Map<String, Double> = DEFAULT_RESILIENCE,
    /**
     * PRD §5 **the task's categories**: the labels this task carries, in the order the user added them —
     * the row's *categories* field, and the set a [CategoryRule] quantifies over.
     *
     * A category is an object of its own ([Category]), not a string, so renaming one renames it everywhere
     * at once and two tasks can never drift onto two spellings of the same label. The task holds only the
     * ids; the titles and the rules live on [org.example.project.scheduler.state.SchedulerState.categories].
     *
     * Part of the Task Tree domain object (PRD §6): it travels with Undo/Redo, with a stored task tree and
     * with the clipboard, exactly as the minimum time and the resilience do. An id naming a category the
     * account no longer holds is simply **ignored** — it names nothing, so it carries no rule and shows no
     * row — which is what lets a merge resolve the categories and the tasks that wear them independently.
     */
    val categoryIds: List<CategoryId> = emptyList(),
    /**
     * PRD §4 **Default sub-tree**, the *promise*: the template lists whose rows belong under this task and
     * have not been written yet. Empty for every task that has none owed.
     *
     * The template appears under **every** task id the app creates while the policy switch is on — the rows
     * the graft itself lays down included — so the structure it describes is endless, and no account can hold
     * it. What is stored instead is this promise: the ids of the lists (inside
     * [org.example.project.scheduler.state.DefaultSubtreeTemplate]'s own tree, never this state's) whose rows
     * are owed here, resolved the first time somebody opens the cell. So the account carries exactly what has
     * been looked at, and looking is what makes the next round exist.
     *
     * Two lists rather than one, in that order: the template row this task was copied from brings **its own
     * children** first, and then the template's root rows, which is the part that says "this is a new task id
     * too". A task the user typed owes the root list alone.
     *
     * Authoritative — nothing can re-derive "the rows this task has not been shown yet" — so it is persisted
     * and synced with the rest of the task, and it rides Undo/Redo with the tree that holds it.
     */
    val pendingDefaultSubtree: List<CellListId> = emptyList(),
    /**
     * PRD §9 (user rule 2026-10-03) **the set of tasks this task fulfils**: while it is on the calendar, each task here is
     * being done too, at its fraction in `(0, 1]` — "watch videos explaining chemistry in Spanish" fulfils "watch videos
     * explaining chemistry" at 0.8 and "listen to Spanish" at 0.8. As if the task were run in a period it has that
     * resilience to: the time counts for it at that rate, and only up to its share (`docs/scheduler_score.md` § *Sets
     * of tasks*). Transitive: a task this one fulfils passes it on through its own set.
     *
     * It keeps the task alive with no path ([org.example.project.scheduler.domain.SchedulerDomain.purgeOrphanTasks]:
     * a task whose set holds a task that is kept), and makes a pathless leaf schedulable. A task given children hands
     * it to each child that has none of its own. Authoritative, persisted and synced with the rest of the task, and on
     * the Undo/Redo history with the tree.
     */
    val fulfilment: Map<TaskId, Double> = emptyMap(),
    /**
     * PRD §7 *Search*: **where this task last sat, for a task that is in no task tree any more** — the titles
     * from the tree's root (named after the tree) down to the task's parent, exactly as the search window's
     * path section reads a live path. Empty for every task a task tree still holds.
     *
     * Stamped by [org.example.project.scheduler.domain.SearchDomain.withLastTreePathsStamped] at the edit
     * boundary where the task leaves the LAST task tree (the live one and every stored one), and cleared when
     * it comes back. When several of its occurrences are cut in one gesture it keeps the **shortest** of the
     * paths it had. A task stranded under a stamped task (the sub-tree of a detached parent) carries none:
     * its path is derived from that ancestor's, so only what cannot be recomputed is stored. It goes when the
     * task itself goes: a task nothing references any more is purged
     * ([org.example.project.scheduler.domain.SchedulerDomain.purgeOrphanTasks]), and this with it.
     *
     * **Titles, not ids**: the ancestors are routinely deleted in the very gesture that cuts the task (a
     * sub-tree removed whole, of which only the tasks holding records survive), so ids would name nothing.
     *
     * Authoritative — once the cells are gone nothing can recompute it (the history is capped) — so it is
     * persisted and synced with the rest of the task.
     */
    val lastTreePath: List<String> = emptyList(),
) {
    /** This task's multiplier inside a period of [kind]; see [PeriodKinds.resilienceFor]. */
    fun resilienceFor(kind: String): Double = PeriodKinds.resilienceFor(resilience, kind, id)

    /**
     * Whether this task needs a screen — a **derived** reading of [resilience], never stored beside it: a
     * task is on-screen exactly when it is forbidden inside a "no on-screen task" period.
     */
    val onScreen: Boolean get() = resilienceFor(PeriodKinds.NO_SCREEN) <= 0.0

    /**
     * This task with its resilience to [kind] set to [value] — or with the override **removed** where
     * [value] is the kind's own default, so an untouched kind stays absent and a changed default reaches
     * every task that never overrode it. That is the same rule the shortcut bindings keep, for the same
     * reason.
     */
    companion object {
        /**
         * What a task the user has just created carries: a `0` against
         * [org.example.project.scheduler.domain.PeriodKinds.NO_SCREEN] — i.e. **on screen**, the app's
         * pre-resilience behaviour and the only sensible default for work in an app one sits in front of.
         *
         * It is a default for a *task*, not for a *kind*, and the two are deliberately different questions:
         * a kind's default ([PeriodKinds.defaultResilience]) says what an unmentioned kind means, while this
         * says what a new task is. The clipboard writes the difference between the two, which is why an
         * ordinary task's copy says nothing about a screen.
         */
        val DEFAULT_RESILIENCE: Map<String, Double> = mapOf(PeriodKinds.NO_SCREEN to 0.0)
    }

    fun withResilience(kind: String, value: Double): Task {
        val clamped = PeriodKinds.clamp(value)
        val next =
            if (clamped == PeriodKinds.defaultResilience(kind)) resilience - kind
            else resilience + (kind to clamped)
        return copy(resilience = next)
    }
}

/**
 * PRD §13 Schedule Unit element: one sequential sub-step of a task, with a [title] and a [spanMinutes]
 * spanning time (minutes, matching [Task.minimumMinutes]). The running sum of an entry's span and all
 * preceding ones gives its deadline offset from the task's start (see
 * [org.example.project.scheduler.domain.SchedulerDomain.scheduleUnitDeadlines]).
 */
data class ScheduleUnitEntry(
    val title: String,
    val spanMinutes: Int,
)

/**
 * PRD §14 Reminders entry: one row of the standalone reminders list — a [title], its recurrence
 * [spanDays] (in days), and [timeOfDayMinutes] (the "time in the day" the reminder is placed, as minutes
 * since local midnight in `0..1439`, or **negative** for "not defined" → the current time at generation).
 * Independent of the task tree: the reminders list is its own top-level state, not a per-task field. The
 * reminder scheduler turns each entry into recurring **zero-duration, checkable calendar tags** (see
 * [org.example.project.scheduler.domain.SchedulerDomain.choreScheduledPanels]) — unlike the panels they
 * replace, a reminder has no spanning time and is not an obstacle to the §9 task scheduler.
 *
 * [spanDays] may be entered as an arithmetic formula in the UI (e.g. `31/21`); [daysFormula] keeps that raw
 * text so the field round-trips, while [spanDays] is its evaluated value (see
 * [org.example.project.scheduler.domain.SchedulerDomain.evaluateDayFormula]). A value `≥ 1` is a day
 * cadence (`2` = alternate days), `0 < spanDays < 1` is a daily reminder, and `≤ 0` (blank) is a one-off.
 *
 * (The `Chore*` names are retained internally for now; the user-facing concept is "Reminders".)
 */
data class ChoreEntry(
    val title: String,
    val spanDays: Double,
    val timeOfDayMinutes: Int = 0,
    val daysFormula: String = "",
    /**
     * PRD §14: a stable identity for the reminder (like a task's `taskId`), so a checked reminder added
     * from the calendar can reference "the reminder of this id" independently of its (editable) title.
     * Blank for entries created before ids existed or freshly added in the manager; [assignReminderIds]
     * fills any blank with a unique `reminder-{n}` on load and whenever the reminders list is set.
     */
    val id: String = "",
    /**
     * PRD §14: the unit the recurrence number is entered in (the dropdown beside the "Days" field). The
     * cadence [spanDays] is the entered number times the unit's [ChoreRecurrenceUnit.daysPerUnit]; the unit
     * itself is kept so the field round-trips. Defaults to [ChoreRecurrenceUnit.Days].
     */
    val recurrenceUnit: ChoreRecurrenceUnit = ChoreRecurrenceUnit.Days,
    /**
     * PRD §14 "constrained in": the [id] of another reminder this one is *constrained to*, or blank when
     * unconstrained. A constrained reminder is only ever placed on days the constraining reminder also
     * occurs, while still averaging its own cadence ([spanDays]) — e.g. a "2.5 per week" reminder
     * constrained to a "every 3 days" reminder appears ~2.5 times a week but only on those 3-day days (see
     * [org.example.project.scheduler.domain.SchedulerDomain.constrainedOccurrenceOffsets]). A blank /
     * dangling / cyclic reference falls back to the reminder's own unconstrained cadence.
     */
    val constrainedToReminderId: String = "",
    /**
     * PRD §11/§14: how this reminder announces itself when its moment comes round — the same four channels
     * and the same sound set an alarm has ([AlertSettings]), because it is the same question.
     *
     * A reminder defaults to [AlertSettings.REMINDER] (said and posted, neither rung nor buzzed): it is a tag
     * on the day, not an alarm clock. Turning its sound on is what makes it one.
     *
     * The reminder's ring, when it has one, lasts [AlertSettings.REMINDER_SOUND_SECONDS] — there is no
     * "Rings for" field on a reminder row, because a reminder is not something to be woken by and then turned
     * off; it says its piece and stops.
     */
    val alert: AlertSettings = AlertSettings.REMINDER,
)

/**
 * PRD §14 Reminders recurrence unit: the user enters a recurrence number/formula and picks a unit; the unit
 * maps that number to the cadence in days ([ChoreEntry.spanDays]) via [toDays]. There are two families:
 * **interval** units (*every n …*: [Days], [Weeks], [Months], [Years]) multiply by the period length, and
 * **rate** units (*n times per …*: [PerWeek], [PerMonth], [PerYear]) divide the period length by the number.
 * Months and years use the mean Gregorian year length (365.24219 days): a month is `365.24219 / 12` days.
 */
enum class ChoreRecurrenceUnit(val label: String) {
    Days("days"),
    Weeks("weeks"),
    Months("months"),
    Years("years"),
    PerWeek("per week"),
    PerMonth("per month"),
    PerYear("per year");

    /** Cadence in days for an entered recurrence [number] (0 → 0, i.e. a one-off / blank). */
    fun toDays(number: Double): Double = when (this) {
        Days -> number
        Weeks -> number * DAYS_PER_WEEK
        Months -> number * DAYS_PER_MONTH
        Years -> number * DAYS_PER_YEAR
        PerWeek -> if (number != 0.0) DAYS_PER_WEEK / number else 0.0
        PerMonth -> if (number != 0.0) DAYS_PER_MONTH / number else 0.0
        PerYear -> if (number != 0.0) DAYS_PER_YEAR / number else 0.0
    }

    /** Inverse of [toDays]: the field number that yields cadence [spanDays] in this unit (for seeding the UI). */
    fun fromDays(spanDays: Double): Double = when (this) {
        Days -> spanDays
        Weeks -> spanDays / DAYS_PER_WEEK
        Months -> spanDays / DAYS_PER_MONTH
        Years -> spanDays / DAYS_PER_YEAR
        PerWeek -> if (spanDays != 0.0) DAYS_PER_WEEK / spanDays else 0.0
        PerMonth -> if (spanDays != 0.0) DAYS_PER_MONTH / spanDays else 0.0
        PerYear -> if (spanDays != 0.0) DAYS_PER_YEAR / spanDays else 0.0
    }

    companion object {
        const val DAYS_PER_YEAR: Double = 365.24219
        const val DAYS_PER_MONTH: Double = DAYS_PER_YEAR / 12
        const val DAYS_PER_WEEK: Double = 7.0
    }
}

/**
 * PRD §15 Screen break: a task to do periodically, placed on the calendar with a **real spanning time** (a
 * [TaskPanel] with `screenBreak = true`). It recurs every [intervalMillis] for [durationMillis]. The
 * distinguishing rule (vs a simple task): when the §9 auto scheduler splits a task panel around a side
 * task, the screen break's time is *not* counted against that task's minimum — the task resumes after and
 * still accumulates its full minimum (see [org.example.project.scheduler.domain.SchedulerDomain.fillSchedule]).
 */
data class ScreenBreak(
    val title: String,
    val intervalMillis: Long,
    val durationMillis: Long,
    /**
     * PRD §15: when true this is a **rest pose** (the 5/15-min poses) rather than the 20-second look-away.
     *
     * It is no longer a scheduling rule — `side-dev/README.md`'s recurrence bars place all three the same
     * way, off their own [durationMillis]/[intervalMillis] and the rest stretches they find on the timeline
     * (see [org.example.project.scheduler.domain.DynamicPeriods]). What still reads it is the pause-cue
     * publish, which names the two poses to the server and never the look-away (the look-away's cue is
     * local), and the "automatic schedule off" gate, which keeps announcing the look-away.
     */
    val restBreak: Boolean = false,
    /**
     * PRD §15: the STABLE identifier of this break type — `"look_away"` / `"5min_break"` / `"15min_break"`.
     * The [title] is display text and the durations move under the debug fast-break knobs, so neither can name
     * a break across the wire; this can. It is what a device publishes in its presence row so the server can
     * look the break's configured length + vocal message up in `break_config` (both changeable over HTTP —
     * migration 20260724000000). Blank on an ad-hoc break, which simply has no server-side configuration.
     */
    val key: String = "",
    /** The goals it is placed for, once the account changed them ([org.example.project.scheduler.domain.EyeGoals.on]). Null: the text's, at this length and wait. */
    val goals: List<EyeGoal>? = null,
)

/**
 * One goal of the eye breaks (`docs/scheduler/default constraints and optimization goals.md`): in `[s, s + withinMillis]`, from every `s` with
 * "high eye-strain" ([light]: "light eye-strain") on, one of the [rests] of "eye rest and moving" or "sleep".
 */
data class EyeGoal(val light: Boolean, val withinMillis: Long, val rests: List<EyeRest>)

/** [count] separate stretches of [lengthMillis] on end, each. */
data class EyeRest(val count: Int, val lengthMillis: Long)

/** The guided squeeze-blinks of a day: [times] of them, as many as leaves [leastApartMillis] to [mostApartMillis] between them. */
data class BlinkGoal(val times: Int = 3, val leastApartMillis: Long = 3 * 60 * 60_000L, val mostApartMillis: Long = 8 * 60 * 60_000L)

/**
 * An **alarm** (PRD §18): a wall-clock time of day at which every phone signed in to the account rings.
 *
 * Authoritative user data — it is edited in the Alarms window (left menu), persisted and synced like the
 * reminders/sleep schedule, and never re-derived. Each phone schedules the ring itself from this synced
 * list (an OS-level exact alarm), so it fires offline and while the app is backgrounded/killed; the desktop
 * only edits alarms (it never rings).
 *
 * [timeOfDayMinutes] is minutes since local midnight (`0..1439`), so the alarm follows the device's wall
 * clock. [soundSeconds] is how long the alarm sound lasts, [vibrate] whether the phone also vibrates.
 *
 * [days] is **the days the alarm is triggered on** — the local weekdays it may ring on, defaulting to
 * [EVERY_DAY]. It is a property of the alarm itself (not of the device), so it is synced with the rest of
 * the entry and every device of the account rings on the same days. An empty set never rings (the row is
 * kept, like a disarmed one). [repeats] then says whether it keeps coming round on those days or is a
 * one-off that disables itself once it has rung ([enabled] = false, the row staying ready to be re-armed).
 */
data class AlarmEntry(
    /** Stable identity (`alarm-{n}`), so a ring can name its alarm across devices and edits. */
    val id: String,
    val label: String = "",
    val timeOfDayMinutes: Int = 0,
    val soundSeconds: Int = DEFAULT_ALARM_SOUND_SECONDS,
    /**
     * PRD §11/§18: the four channels this alarm reaches the user through, and which of the small set of
     * sounds it rings with. It is the whole of "how does this one go off" — the vibration included, which is
     * why there is no [vibrate] field beside it.
     */
    val alert: AlertSettings = AlertSettings.RING,
    /** The local weekdays this alarm rings on — every day unless the user narrowed it. */
    val days: Set<DayOfWeek> = EVERY_DAY,
    val repeats: Boolean = true,
    val enabled: Boolean = true,
    /**
     * PRD §8: **an ISOLATED ring** — this row rings on that one local date (epoch days) and on no other,
     * whatever its [days]. It is what dragging ONE ring of a repeating alarm on the calendar makes: the
     * dragged occurrence leaves its rule ([skippedEpochDays] on the rule's row) and becomes a row of its own,
     * which the calendar outlines BLUE — a block the user edited by hand — while the rule's other rings stay
     * where they were, in orange ([org.example.project.scheduler.domain.SchedulerDomain.ringOutline]).
     * Null for an ordinary alarm. Authoritative, persisted and synced with the row.
     */
    val onlyOnEpochDay: Long? = null,
    /**
     * PRD §8: the local dates (epoch days) this alarm does NOT ring on although its [days] say it would —
     * each one an occurrence the user dragged away into an isolated row ([onlyOnEpochDay]).
     */
    val skippedEpochDays: Set<Long> = emptySet(),
    /**
     * On an isolated ring ([onlyOnEpochDay]): the id of the alarm whose occurrence it was — what lets that alarm say
     * where its exception went ([org.example.project.scheduler.domain.PatternExceptions]). Blank otherwise.
     */
    val isolatedFrom: String = "",
) {
    /** An isolated ring ([onlyOnEpochDay]) rather than a rule. */
    val isolated: Boolean get() = onlyOnEpochDay != null

    /**
     * Whether this alarm can ever ring: armed, at a real time of day, lasting a positive time, with at least
     * one day to ring on, and with **something switched on to announce it with** ([AlertSettings.announces]).
     * [soundSeconds] is the length of the whole ring — the sound, and the vibration alongside it.
     *
     * A row with all four channels off is not a broken alarm, it is a silenced one: the user turned every way
     * of being told off, so there is nothing to arm an OS alarm slot for. It is the same reading as an empty
     * [days] set — the row stays, ready to be given a channel back.
     */
    val schedulable: Boolean
        get() = enabled && timeOfDayMinutes in 0..<MINUTES_PER_DAY && soundSeconds > 0 &&
            (isolated || days.isNotEmpty()) && alert.announces

    /**
     * Whether this alarm rings on the local [date]: an isolated ring on its one date; a rule on the weekdays
     * the user selected, less the dates an occurrence was dragged away from.
     */
    fun ringsOn(date: kotlinx.datetime.LocalDate): Boolean {
        val epochDay = date.toEpochDays().toLong()
        return onlyOnEpochDay?.let { it == epochDay } ?: (date.dayOfWeek in days && epochDay !in skippedEpochDays)
    }

    companion object {
        /** How long the alarm sound lasts by default — a timer's too, the field being the same one. */
        const val DEFAULT_ALARM_SOUND_SECONDS: Int = 3

        /** Upper bound on [soundSeconds] (10 minutes) — long enough to wake, short enough to stop itself. */
        const val MAX_ALARM_SOUND_SECONDS: Int = 600

        const val MINUTES_PER_DAY: Int = 24 * 60

        /** The default [days]: an alarm rings every day unless the user picks a narrower set. */
        val EVERY_DAY: Set<DayOfWeek> = DayOfWeek.entries.toSet()
    }
}

/**
 * PRD §18 Timers: one countdown in the Alarms window's **Timers** section — a [durationSeconds] the user
 * starts on demand, which rings exactly like an [AlarmEntry] when it runs out.
 *
 * A timer differs from an alarm in **when** it is due, and in nothing else: an alarm is a wall-clock time of
 * day on a set of local weekdays, a timer is one absolute instant computed when it is started. So there is no
 * calendar arithmetic and no time zone here, and everything downstream of the due instant — the phone's OS
 * arming, the desktop's now-line sweep, the ring itself — is the alarms' machinery unchanged
 * (see [org.example.project.scheduler.domain.TimerDomain]).
 *
 * **The run state is authoritative, not derived** (docs/invariants/persistence.md § *State*): [endsAtMillis] cannot be recomputed
 * from anything else, so it is persisted and synced with the rest of the row — starting a timer on the
 * desktop makes the phone ring too, which is what "it rings on every device of the account" already means for
 * an alarm. What IS derived, and therefore never stored, is the remaining time while running: it is
 * [endsAtMillis] minus the now-line ([remainingAtMillis]), so a running timer writes nothing as it counts down
 * and can never make the sync fingerprint move on a tick.
 *
 * Three states, held by two nullable fields of which **at most one is ever non-null**
 * ([org.example.project.scheduler.domain.TimerDomain.healed] enforces it, and the codec heals a payload an
 * older build wrote):
 *
 * | State | [endsAtMillis] | [remainingMillis] |
 * | --- | --- | --- |
 * | idle (full duration, not counting) | null | null |
 * | running (fires at that instant) | set | null |
 * | paused (that much left) | null | set |
 *
 * **Past zero** ([goesNegative]): a timer with the option on is not reset by its ring — it rings at zero and
 * then keeps running, its countdown reading negative (`endsAtMillis` in the past). A timer with the option off
 * is reset by its ring as ever, but keeps the instant it reached zero in [endedAtMillis], so turning the option
 * on afterwards resumes it as if the option had always been on (see
 * [org.example.project.scheduler.domain.TimerDomain.withGoesNegative]).
 */
data class TimerEntry(
    /** Stable identity (`timer-{n}`), so a ring can name its timer across devices and edits. */
    val id: String,
    val label: String = "",
    /** How long the countdown lasts when started from idle. */
    val durationSeconds: Int = DEFAULT_TIMER_SECONDS,
    /** How long the ring lasts once it goes off — the same field, and the same meaning, as an alarm's. */
    val soundSeconds: Int = AlarmEntry.DEFAULT_ALARM_SOUND_SECONDS,
    /** PRD §11/§18: how it makes itself heard — an alarm's own field, with an alarm's meaning. */
    val alert: AlertSettings = AlertSettings.RING,
    /** Running: the absolute instant this timer fires at. Null when idle or paused. */
    val endsAtMillis: Long? = null,
    /** Paused: how much of the countdown is left. Null when idle or running. */
    val remainingMillis: Long? = null,
    /**
     * The length of the CURRENT run — what the elapsed reading counts up against
     * ([org.example.project.scheduler.domain.TimerDomain.elapsedMillis]). Fixed when the timer leaves idle, to
     * the [durationSeconds] of that moment, so editing the duration afterwards (it is what Reset goes back to)
     * leaves the running reading alone, while a change to the countdown shows in it mirrored. Null when idle,
     * and on a run started by a build before it existed, which then reads against the duration.
     */
    val runMillis: Long? = null,
    /**
     * A setting: the countdown carries on below zero once the timer has rung, instead of resetting. Off by
     * default — a timer is a one-off by nature.
     */
    val goesNegative: Boolean = false,
    /**
     * The instant the last run reached zero, on an idle row that rang with [goesNegative] off — what lets
     * turning the option on afterwards count on from that instant. Null otherwise; cleared by any new run and by
     * Reset. Authoritative (nothing else remembers the instant), so persisted and synced with the row.
     */
    val endedAtMillis: Long? = null,
    /** PRD §8: the user moved this timer's ring on the calendar — [AlarmEntry.calendarPlaced]'s rule. */
    val calendarPlaced: Boolean = false,
) {
    /** Counting down: it has an instant to fire at. */
    val running: Boolean get() = endsAtMillis != null

    /** Held with time left on it — [remainingMillis] resumes from there. */
    val paused: Boolean get() = endsAtMillis == null && remainingMillis != null

    /** Neither running nor paused: it shows its full [durationSeconds] and is waiting to be started. */
    val idle: Boolean get() = endsAtMillis == null && remainingMillis == null

    val durationMillis: Long get() = durationSeconds.toLong() * 1_000L

    /**
     * Whether this timer can ever ring: it is running, and its ring lasts a positive time. Unlike an alarm's
     * there is nothing about days or a time of day — a timer that is not running is simply not due, and an
     * idle row is not a silenced one.
     */
    val schedulable: Boolean get() = endsAtMillis != null && soundSeconds > 0 && alert.announces

    /**
     * How much is left at [nowMillis] — **derived**, never stored: the running form is the distance to
     * [endsAtMillis], the paused form is what was banked, and the idle form is the full duration.
     */
    fun remainingAtMillis(nowMillis: Long): Long = when {
        endsAtMillis != null -> floored(endsAtMillis - nowMillis)
        remainingMillis != null -> floored(remainingMillis)
        else -> durationMillis
    }

    /** Below zero only for a timer that [goesNegative]. */
    private fun floored(millis: Long): Long = if (goesNegative) millis else millis.coerceAtLeast(0L)

    companion object {
        /** How long a freshly added timer counts down for. */
        const val DEFAULT_TIMER_SECONDS: Int = 5 * 60

        /** Upper bound on [durationSeconds] (24 h) — past that the user wants an alarm, not a timer. */
        const val MAX_TIMER_SECONDS: Int = 24 * 60 * 60
    }
}
/**
 * User rule 2026-10-03: **a quota** — an [amount] (of [unit]) to reach over a loop of time, and the pace it should be
 * reached at ([org.example.project.scheduler.domain.QuotaDomain]). Loop 0 runs from [startMillis] to [endMillis]; while
 * it [repeats], every next loop is that one moved by its length. [resilience] is the quota's to each kind of
 * restrictive period, exactly a task's ([Task.resilience]): the multiplier its progression moves at inside one.
 * [loops] says what is particular to ONE loop.
 *
 * Authoritative, persisted and synced, like an alarm or a chrono. Its progression is **derived** — from this, the
 * periods on the calendar and the instant — and never stored: a quota writes nothing as time passes.
 */
data class QuotaEntry(
    /** Stable identity (`quota-{n}`). */
    val id: String,
    val title: String = "",
    val amount: Double = 1.0,
    val unit: String = "",
    val startMillis: Long = 0L,
    val endMillis: Long = 0L,
    val repeats: Boolean = true,
    val resilience: Map<String, Double> = emptyMap(),
    val loops: List<QuotaLoop> = emptyList(),
    /**
     * User rule 2026-10-04: **how the end of the period is said** — `true` (the default): a length of time after the
     * start, so moving the start moves the end with it; `false`: a date and a time of its own, which a moved start
     * leaves where it is. Either way the period is `[startMillis, endMillis)`; this only says which of the two the
     * user states, and so which one an edit of the start keeps.
     */
    val endByDelta: Boolean = true,
    /**
     * User rule 2026-10-04: **how many times it repeats** after its first period, while it [repeats]; null — the
     * default — is without end. `3` is four periods in all. Never 0 or less: that is a quota that does not repeat
     * ([repeats] false), which [org.example.project.scheduler.domain.QuotaDomain.healed] makes of it.
     */
    val repeatCount: Int? = null,
    /**
     * User rule 2026-10-04: **how many times the percentage runs from 0 to 100 % in one period** — `1` (the default)
     * once over the whole period; `2` and it reaches 100 % where it would have reached 50 %, restarts at 0 % and
     * reaches 100 % again at the end. The quota's own number; a particular period may say another ([QuotaLoop.renewals]).
     */
    val renewals: Int = 1,
    /**
     * User rule 2026-10-08: **the other times its progression is looked at** — beside now, which is always shown. A
     * setting of the quota like its loop: authoritative and synced. What each one reads is derived, never stored.
     */
    val lookTimes: List<QuotaLookTime> = emptyList(),
    /**
     * User 2027-01-01 (*"quota elements that looks for other things than having specific categories (anything must be possible
     * in the app)"*): **what it moves on** — a Search window's configuration, encoded: its progression moves only while
     * something that search finds is on the line ([org.example.project.scheduler.domain.QuotaGate]). Blank: nothing is asked.
     */
    val movesOn: String = "",
    /** The other way round: while something this search finds is on the line, it stands still. Blank: nothing does. */
    val standsStillOn: String = "",
)

/**
 * User rule 2026-10-08: **a time a quota's progression is looked at**, said as a DAY and a TIME, each either absolute
 * or relative to the present — *"in absolute date/time, or relative to today, or both (e.g. tomorrow at 10AM)"*:
 *  - the day is [dateEpochDay] (a date) when it has one, else today moved by [daysFromToday] (`1` is tomorrow);
 *  - the time is [minuteOfDay] (a time of day) when it has one, else the time it is now.
 * So a date and a time is an absolute instant; neither is "N days from now"; a relative day with a time is "tomorrow at
 * 10:00". Read by [org.example.project.scheduler.domain.QuotaDomain.lookInstant].
 *
 * User 2027-01-01 (*"The user can see the ideal quota in 5h as well"*): or [minutesFromNow] after the present (`300` is
 * "in 5h"), which then says the whole instant — the day and the time are not read.
 */
data class QuotaLookTime(
    val dateEpochDay: Long? = null,
    val daysFromToday: Int = 0,
    val minuteOfDay: Int? = null,
    val minutesFromNow: Int? = null,
)

/**
 * What is particular to loop [index] of a quota:
 *  - its own END ([endMillis], user rule 2026-10-04): an instant INSIDE the period, at which the quota reaches 100 %
 *    and where it stays until the next period starts. With a [startMillis] too (a shape an earlier build wrote) the
 *    loop runs over those bounds instead, wherever they are;
 *  - its [renewals] — how many times the percentage runs from 0 to 100 % in it; null is the quota's own
 *    ([QuotaEntry.renewals]).
 * (Until 2026-10-04 a loop could also hold an amount factor, "two times more quota in that loop"; the user dropped it.)
 */
data class QuotaLoop(
    val index: Int,
    val startMillis: Long? = null,
    val endMillis: Long? = null,
    val renewals: Int? = null,
)

/**
 * PRD §18 Chronos: a chronometer — a count UP from zero, started, paused and reset from the Alarms window's
 * third section. It has nothing to ring and so nothing to arm: it is a stopwatch, not an alarm.
 *
 * **The run state is authoritative**, like a timer's: [startedAtMillis] is an absolute instant nothing else can
 * recompute, so it is persisted and synced — a chrono started on the desktop reads the same on the phone. What
 * is derived, and never stored, is the time it shows while running ([elapsedAtMillis]), so a running chrono
 * writes nothing as it counts.
 *
 * | State | [startedAtMillis] | [bankedMillis] |
 * | --- | --- | --- |
 * | idle (0:00) | null | 0 |
 * | running | the instant the current stretch began | what earlier stretches counted |
 * | paused | null | what it counted |
 */
data class ChronoEntry(
    /** Stable identity (`chrono-{n}`). */
    val id: String,
    val label: String = "",
    /** Running: the instant the current stretch began. Null when idle or paused. */
    val startedAtMillis: Long? = null,
    /** What the stretches before the current one counted — all of it when paused. */
    val bankedMillis: Long = 0L,
) {
    val running: Boolean get() = startedAtMillis != null

    val paused: Boolean get() = startedAtMillis == null && bankedMillis > 0L

    val idle: Boolean get() = startedAtMillis == null && bankedMillis == 0L

    /** The time shown at [nowMillis] — **derived**, never stored. */
    fun elapsedAtMillis(nowMillis: Long): Long =
        bankedMillis + (startedAtMillis?.let { (nowMillis - it).coerceAtLeast(0L) } ?: 0L)
}

/**
 * The user's sleep schedule: a nightly window `[wake − sleepDuration, wake)` (local wall-clock) that the
 * task scheduler and screen-break projection must leave empty (see
 * [org.example.project.scheduler.domain.SchedulerDomain.sleepPanels]).
 *
 * [wakeMinutes] is the current wake time as minutes since local midnight; [goalWakeMinutes] is the wake
 * time it drifts toward by 15 min every 2 days; [sleepDurationMillis-equivalent] is held as
 * [sleepDurationMinutes] (constant, so bedtime drifts with wake). [anchorEpochDay] is the local day the
 * drift started (set when settings are saved with a goal different from the current wake), or null when
 * there is no drift. See [org.example.project.scheduler.domain.SchedulerDomain.effectiveWakeMinutes].
 */
data class SleepSchedule(
    val wakeMinutes: Int = 410, // 06:50
    val goalWakeMinutes: Int = 410, // 06:50
    val sleepDurationMinutes: Int = 480, // 8h
    val anchorEpochDay: Long? = null,
    /**
     * User rule 2026-10-07 (*"Any block can be dragged"*): the nights whose Sleep window the user dragged away, by
     * WAKE day — the schedule lays no window for them (nor the hour before bed, which comes with a window), and the
     * dragged window is a period of its own on the calendar. An alarm's `skippedEpochDays`, for the sleep schedule.
     */
    val skippedWakeEpochDays: Set<Long> = emptySet(),
    /** The same for the hour before bed alone, dragged away from a window that stays. */
    val skippedBeforeBedEpochDays: Set<Long> = emptySet(),
    /**
     * User rule 2026-10-09: **how long the "no screen before bed" period is** — it ends at bedtime and starts this
     * long before it. An hour until then, which is the default; `0` lays none.
     */
    val beforeBedMinutes: Int = 60,
    /**
     * User rule 2026-10-13: **the day the goal is reached ON** — the local day of the WAKE of the night whose wake time
     * is [goalWakeMinutes] (the fields say it as the day of whichever time of the night is chosen: a goal bedtime of
     * 22:00 on the 13th, 7h45 of sleep, is a goal wake on the 14th). With it, the wake time goes evenly from
     * [wakeMinutes] on [anchorEpochDay] to the goal on that day; null = the drift of 15 min every 2 days.
     * See [org.example.project.scheduler.domain.SchedulerDomain.effectiveWakeMinutes].
     */
    val goalWakeEpochDay: Long? = null,
)

/**
 * PRD §9 Task record entry: a single period `[start, end]` the user spent on a task, as epoch
 * milliseconds (stored as primitives so it serializes without a custom time serializer).
 */
data class TaskTimeRange(
    val startEpochMillis: Long,
    val endEpochMillis: Long,
)

/**
 * PRD §8/§9 task panel: one block on the calendar in the schedulable window. A panel is either
 * **auto** (scheduler-generated, [auto] = true — the §9 "task to do now" and the panels that follow
 * it out to +168h) or **user-authored** ([auto] = false — placed via the right-click "add a task"
 * action / edit window, or produced by pinning a record). Orthogonally, a panel is **pinned**
 * ([pinned] = true) when the user has locked it in the edit window: pinned panels survive a
 * reschedule and constrain it (the auto fill flows around them, PRD §9/§10), whereas non-pinned
 * panels are wiped and regenerated on every scheduling run.
 *
 * [taskId] is null for a calendar-only "New task" — creating one here intentionally does NOT create a
 * task in the tree (PRD §8); [title] is the shown label in either case. Like the task record, panels
 * are persisted user/scheduler data that lives outside the [org.example.project.scheduler.state.TreeSnapshot];
 * *manual* panel-list edits go through the [org.example.project.scheduler.state.HistoryCategory.Calendar]
 * stack (PRD §5/§8), while an automatic scheduling run (PRD §9) is derived from the state and recorded
 * in no history.
 */
/** PRD §8: the calendar unit a panel's position is confined to when "position pinned" (else [Exact]). */
enum class PositionGranularity { Exact, Hour, Day, Week, Month, Year }

/**
 * PRD §8 pin switches: the four independent ways a calendar panel can be pinned, edited in the panel's
 * edit window. [existence] keeps the occurrence; [position] (confined to [positionGranularity]) fixes
 * where it sits; [spanning] fixes its duration; [distance] fixes the gap to a reference occurrence
 * ([distanceRefTaskId] at [distanceRefStartMillis]). The scheduler's single fixed flag
 * ([TaskPanel.pinned]) is derived from these; in this pass only [existence] is enforced (the rest are
 * stored and shown, enforcement is a follow-up).
 */
data class PanelPins(
    val existence: Boolean = false,
    val position: Boolean = false,
    val positionGranularity: PositionGranularity = PositionGranularity.Exact,
    val spanning: Boolean = false,
    val distance: Boolean = false,
    val distanceRefTaskId: TaskId? = null,
    val distanceRefStartMillis: Long? = null,
)

/** From [fromMillis] on, the alternative schedule inside a panel is [taskId] (null: nobody else may run). */
data class AlternativeSpan(val fromMillis: Long, val taskId: TaskId?)

/**
 * `docs/scheduler_score.md` § *The rules repeat*: the part of a set of rules that repeats forever. One
 * repetition is [runs], back to back on the **schedulable clock** (a stretch nobody may run in is transparent to
 * it, so a night or a break never shifts the pattern); the first repetition starts at the wall instant
 * [anchorMillis]. Unrolling it over the environment gives the schedule for any later instant without searching.
 *
 * It holds only while nothing it did not see changes: [ruleStateHash] is the rule state it was found under, and
 * [environmentHash] the multipliers of the uniform stretch it repeated over; unrolling refuses a stretch whose
 * environment is not that one (a pre-placed task, a period that treats the tasks differently).
 */
data class ScheduleCycle(
    val anchorMillis: Long,
    val runs: List<CycleRun>,
    val ruleStateHash: Int,
    val environmentHash: Int,
    /**
     * True when the runs were seen repeating; false when the fill reached the limit on how far the rules are searched
     * without that, and this is the closest approximate repetition — `docs/scheduler_score.md` § *Degradation*.
     */
    val exact: Boolean = true,
) {
    /** One repetition's schedulable length. */
    val lengthMillis: Double get() = runs.sumOf { it.lengthMillis }
}

/**
 * One run of a set of rules another device of the account returned (`docs/invariants/scheduler.md` § *One device
 * plans*): the task, its wall-clock stretch, and the alternative schedule inside it.
 */
data class RulePlacement(
    val taskId: TaskId,
    val startMillis: Long,
    val endMillis: Long,
    val alternativeTaskId: TaskId?,
    val alternativeSpans: List<AlternativeSpan> = emptyList(),
)

/**
 * `docs/scheduler_input_requirements.md`: **what a hidden tm_level holds** — *"When a blue/orange outlined block is
 * positioned at t_r, then what was there before is added at t_r to the lowest tm_level where nothing is at t_r. What
 * is in the timeline is the result of the overlap of those tm_levels, applying them from top to bottom, ignoring
 * those that are incompatible with the higher tm_levels."*
 *
 * [panel] is the part of a block the user placed that a block of a higher level stands over and cannot share the
 * stretch with: its span is the hidden stretch, its [TaskPanel.tmLevel] its level, its [TaskPanel.tmBlockId] the
 * block it is a piece of. It is on no timeline — the scheduler, the calendar and the cues never see it — and it is
 * back, whole, the moment what hid it has moved away ([org.example.project.scheduler.domain.TimelineLevels.settle]).
 *
 * Authoritative (nothing else remembers what the user placed there): persisted, synced as one row per piece, and part
 * of the calendar's history unit that hid or restored it.
 */
data class HiddenPanel(
    val panel: TaskPanel,
    /**
     * Whether the piece is completed WORK rather than a block: a stretch of [TaskPanel.taskId]'s record that a period
     * the user laid over the past refuses. the past is never
     * destroyed — the work is on the bottom level under the period, and back in the record when the period leaves.
     */
    val record: Boolean = false,
) {
    val id: String get() = panel.id
}

/**
 * *"The timeline is infinite forward
 * and backward, and the pre-placed tasks and restrictive periods can be in infinite patterns."* — a pre-placed block
 * or a restrictive period that **recurs every [everyDays] days** at the same local time of day, from its own start
 * and, with no [untilMillis], for ever. Weekly is `7`.
 *
 * The panel carrying it is the first occurrence; the others are derived wherever they are asked for
 * ([org.example.project.scheduler.domain.PanelRepeats]), never stored. Where a newer block takes any of the first, the panel is
 * among the hidden ones ([HiddenPanel]) and that occurrence is derived like the others. Authoritative — the user set it — so
 * persisted and synced with the panel.
 */
data class PanelRepeat(
    val everyDays: Int,
    val untilMillis: Long? = null,
    /**
     * `docs/scheduler_input_requirements.md`: the pattern's **exceptions** — the occurrence numbers (`k >= 0`, the
     * first, which is the panel, being 0) the user dragged or edited by hand. Each left the pattern and is a panel of its own,
     * so the pattern lays nothing there; every other occurrence stands where it did. An alarm's `skippedEpochDays`, for
     * a repeating panel.
     */
    val skipped: Set<Long> = emptySet(),
) {
    companion object {
        /** The persisted fields back to a rule; null where it does not repeat. */
        fun of(everyDays: Int, untilMillis: Long?, skipped: Set<Long> = emptySet()): PanelRepeat? =
            if (everyDays <= 0) null else PanelRepeat(everyDays, untilMillis, skipped)
    }
}

/** One run of a [ScheduleCycle]: who runs, for how much schedulable time, and the alternative meanwhile. */
data class CycleRun(val taskId: TaskId, val lengthMillis: Double, val alternativeTaskId: TaskId?)

data class TaskPanel(
    val id: String,
    val taskId: TaskId?,
    val title: String,
    val startEpochMillis: Long,
    val endEpochMillis: Long,
    /**
     * PRD §9: the scheduler's "fixed" flag — a pinned panel survives + constrains a reschedule
     * ([org.example.project.scheduler.domain.SchedulerDomain.isSchedulerFixed]). Derived from [pins] at
     * save time (see the reducer's `derivePinned`); kept as its own field so the scheduler, the display
     * merge, and the chore logic that read it are unchanged.
     */
    val pinned: Boolean = false,
    /** True for scheduler-generated panels (the §9 auto fill); false for user-authored ones. */
    val auto: Boolean = false,
    /**
     * PRD §14 Reminders: true for a **zero-duration, checkable tag** generated by the reminder scheduler
     * (its [taskId] is null and `start == end`). A reminder has no spanning time, so — unlike the 5-minute
     * panels it replaced — it is NOT an obstacle to the §9 task scheduler ([SchedulerDomain.isSchedulerFixed]
     * excludes it; the auto fill flows straight through). It is kept across rescheduling all the same.
     */
    val chore: Boolean = false,
    /**
     * PRD §14 Reminders: whether the user has checked this reminder off (done). An unchecked reminder
     * whose scheduled time has passed is *overdue* and accumulates on the calendar's now-line
     * ([SchedulerDomain.overdueReminders]). Checking/un-checking is a Calendar History Unit (undoable).
     * Always false for non-reminder panels.
     */
    val checked: Boolean = false,
    /**
     * PRD §14 Reminders: the clock time (epoch millis) at which this reminder was checked off, or null
     * while unchecked. A checked reminder freezes on the calendar at this point on the timeline — it does
     * not snap back to its scheduled slot, nor does it track the live now-line. Always null for
     * non-reminder panels.
     */
    val checkedAtMillis: Long? = null,
    /**
     * PRD §15 Screen breaks: true for a periodic screen-break panel (real spanning time, null taskId). The §9
     * auto fill treats it as a fixed obstacle but, unlike a pinned panel, splitting a task around it does
     * not reduce that task's minimum time (the task resumes after and still gets its full minimum).
     * Regenerated deterministically on every fill (like auto panels), so it is not retained across one.
     */
    val screenBreak: Boolean = false,
    /**
     * The user's sleep window (see [SleepSchedule]): true for a generated nightly obstacle panel
     * (null taskId, title "Sleep"). Like a screen-break panel it is a fixed obstacle the §9 fill skips
     * (resuming after, no minimum charged) and the screen-break projection avoids; it is regenerated every
     * fill and rendered as a distinct block on the calendar.
     */
    val sleep: Boolean = false,
    /**
     * PRD §8/§9 no-screen period: true for a user-authored "No screen" panel (null taskId). It is NOT a
     * generic fixed obstacle — it *classifies* the timeline for the §9 fill: an on-screen task
     * ([Task.onScreen]) may not be placed inside it, an off-screen task may ONLY be placed inside one.
     * Authoritative (persisted + synced), kept across a fill, and trimmed/deleted automatically when the
     * user lays an on-screen task panel over it (and vice versa — see the reducer's screen-override
     * resolution). Its past portion banks NO task records (the app assumes nothing happened on screen).
     */
    val noScreen: Boolean = false,
    /**
     * PRD §8/§12 inactivity period: true for a user-authored "Inactivity" panel (null taskId) marking a
     * span the user was away from every device. Unlike [noScreen] it still counts as a *screen* period
     * (screen breaks keep their cadence through it) and it never constrains or trims the §9 fill — it is
     * a real panel recording a fact, rendered like the derived Inactivity bands but editable/removable.
     */
    val inactivity: Boolean = false,
    /**
     * PRD §15: true for a dynamic period the app **CONDUCTED** — the 20-second look-away it ran and the user
     * sat through (`SchedulerIntent.RecordConductedBreak`). Its kind is
     * [org.example.project.scheduler.domain.PeriodKinds.BREAK_20S], the automatic look-away's (an older build wrote
     * [org.example.project.scheduler.domain.PeriodKinds.INACTIVITY], healed by [restrictiveKind]); the flag is what
     * still tells it apart from a placed break ([screenBreak]) and from a 20-second span the user drew by hand.
     *
     * The README's first recurrence bar is *"after any **dynamic restrictive period**, no 20 s period in the
     * next 20 minutes"*, and only this says which recorded periods those are. It is not [screenBreak]: that
     * one means "regenerated by the placement", which is why
     * [org.example.project.scheduler.domain.SchedulerDomain.restrictivePeriodsOf] drops it
     * (a break is never an input to its own placement). This is the opposite — a break that really happened,
     * authoritative and synced like every other fact about the past.
     */
    val conductedBreak: Boolean = false,
    /**
     * PRD §8 Overlap Mode: this panel's relative horizontal weight within any time slice it shares with
     * other panels. Within a slice each active panel's width is `weight / Σ weights`, so equal weights
     * give every panel `1/n`. Only meaningful where panels overlap; a panel that is alone always fills
     * the column. Default 1.0.
     */
    val layoutWeight: Double = 1.0,
    /**
     * `docs/scheduler/scheduler requirements.md`: *"a set of intervals each associated to an element type and a
     * percentage"* — **the percentage this block is on the line at, in `(0, 1]`, where the user or a rule stated one.**
     * Null: none was stated, so it is whole (100 %) alone, and where it shares the width it has its part of what the
     * stated ones leave ([layoutWeight]). What the calendar draws of it is `calendar requirements.md` § *width sharing*.
     */
    val presence: Double? = null,
    /** PRD §8 pin switches: the four independent pin dimensions (see [PanelPins]); drives [pinned]. */
    val pins: PanelPins = PanelPins(),
    /**
     * `docs/scheduler/calendar requirements.md`: *"If the user unpins a block outlined in blue, it is not outlined in
     * blue anymore and the generated script can remove it."* — **the user switched this PERIOD's existence pin off.**
     * A period never carries [pinned] (it reaches the scheduler by its kind), and the periods the app lays itself
     * carry no pins at all, so a period's pin is this flag, read through [SchedulerDomain.isPinnedByUser] and shown
     * through [SchedulerDomain.pinsOf]. False (pinned) by default: every period an older build wrote was pinned.
     */
    val periodUnpinned: Boolean = false,
    /**
     * **When the user last PLACED this block** — put, moved or resized it, or set it to share the width — on whichever device
     * ([org.example.project.scheduler.state.SchedulerReducer.accountClockOffsetMillis]), and after whatever was there. What orders the
     * edits (`docs/scheduler/scheduler requirements.md`: *"kept in the order they were made … the newer one wins"*), on one
     * device as on several ([org.example.project.scheduler.domain.TimelineLevels.Order]). Synced with the panel. Null where no
     * build said (an older row): its [tmLevel] says where it stands among the others.
     */
    val statedAtMillis: Long? = null,
    /**
     * `docs/scheduler/calendar requirements.md`: *"Any interval of element can be associated with a category."* The
     * categories THIS interval carries, beside its element's own ([Task.categoryIds] is every interval of the task). A
     * label: it changes nothing the scheduler answers (user 2026-12-06). Giving one is an edit of the interval, so it is
     * the user's from then on (*"When a user edits an interval of an element, it becomes outlined in blue"*). Read as the
     * block's parents by [org.example.project.scheduler.domain.ElementTree]; an id the account no longer holds is ignored.
     * Synced with the panel; kept by a move, a resize and a re-id, which copy the panel.
     */
    val categoryIds: List<CategoryId> = emptyList(),
    /**
     * `side-dev/README.md` § *Restrictive Period*: **the KIND of restrictive period this panel is**, or blank
     * when the panel is not one (a task panel, a reminder tag).
     *
     * The README's period is a start, an end and a kind, and every task's behaviour inside it is its
     * resilience to that kind ([Task.resilience]) — so this one field replaces asking *which boolean* a
     * period panel carries. The built-in kinds are [PeriodKinds.NO_SCREEN] (what [noScreen] used to say on
     * its own) and [PeriodKinds.INACTIVITY] (what [inactivity] and [sleep] say); anything else is **a kind the
     * user defined**, and a task says nothing about it until it is given a resilience below one.
     *
     * [noScreen] / [inactivity] are kept beside it because the calendar, the record bank and the merge all
     * ask the two familiar questions; [restrictiveKind] is the single reading that reconciles them, and a
     * payload written before this field existed is healed on decode from those flags.
     */
    val periodKind: String = "",
    /**
     * `side-dev/README.md` § *Alternative Schedules*: **the task to run from here instead, if [taskId] turns
     * out not to be runnable now.** *"The returned set of rules must also give for every $now line$ the task
     * that must be scheduled if the task scheduled by the scheduler can't be scheduled now."*
     *
     * A panel IS one of the rules the scheduler returns, so this is where that answer lives — named at the
     * run's START, which is the answer one uninterrupted plan would have given (a resumed half of a run names
     * the alternative its head named; see [org.example.project.scheduler.domain.SchedulerDomain.mergeSameTaskPanels]).
     * Null on everything that is not a pick the scheduler made: a user-authored panel, a restrictive period,
     * a reminder tag — and on a stretch only one task was allowed in, where there is nobody to name and
     * "the same task again" would be no answer at all.
     *
     * **Derived, never persisted and never synced** (docs/invariants/persistence.md § *State*): it is a function of the search at
     * the instant the panel was placed, recomputed in full by every fill exactly as the panel itself is. The
     * requirements' own use of it is PRD §7 "Switch task" — refuse the scheduled task and the fill's first run
     * is the best one among the others, which is how the alternative is named
     * ([org.example.project.scheduler.domain.ScheduleOptimizer.Evaluation.alternativeTo]).
     */
    val alternativeTaskId: TaskId? = null,
    /**
     * asks for the alternative **for every $now
     * line$**, and inside one panel the answer can change as the line moves through it. [alternativeTaskId] is
     * the answer at the panel's start; each entry here is where a different answer takes over, in time order.
     * Derived exactly like [alternativeTaskId]: never persisted, never synced.
     */
    val alternativeSpans: List<AlternativeSpan> = emptyList(),
    /**
     * `docs/scheduler/scheduler requirements.md`: this pre-placed block or restrictive period **recurs** ([PanelRepeat]); null
     * for a panel that happens once. Only a panel the user placed carries one; its later occurrences are derived.
     */
    val repeat: PanelRepeat? = null,
    /**
     * The stretches of this run that hold only AT THE LINE: where a break ahead refuses its task, which is there only if the
     * line comes with no break at it — one the mode or an action keeps out of the chip. There the run's extent is the line's:
     * nothing of a stretch the line has not reached, its start up to the line while the line is in it, the whole of it once
     * passed ([org.example.project.scheduler.domain.SchedulerDomain.atLine]). ONE run, not pieces: a run cut wherever a
     * break crosses it is no longer the run the rules returned. Derived: only a fill lays these.
     */
    val heldAtLine: List<TaskTimeRange> = emptyList(),
    /**
     * The **tm_level** a block the user placed stands on — the timeline is the overlap of the levels applied from top
     * to bottom ([org.example.project.scheduler.domain.TimelineLevels]). Given when a hand places the block, and again whenever
     * it moves, resizes or shares it: above every block there is. Each device counts its own, so the order of the blocks is
     * that of their dates ([statedAtMillis]), and this one's only where no build said the date. `0` on everything a hand did
     * not place, and on a block placed before the levels existed. Authoritative: persisted and synced with the panel.
     */
    val tmLevel: Int = 0,
    /**
     * The id of the block this panel is a PIECE of, where a block of a higher level cut it in two or hid a part of it
     * ([HiddenPanel]); blank on a block that is its own. What lets the pieces be one block again once nothing stands
     * over them.
     */
    val tmOrigin: String = "",
    /**
     * `docs/scheduler_input_requirements.md`: *"Dragging task A into task B hides task B, unless shift is pressed,
     * which makes the two task panels share the width"* — whether this task panel was positioned to SHARE: it hides no
     * task panel under it (PRD §8 Overlap Mode). Said again at every positioning; false on everything else.
     */
    val tmShare: Boolean = false,
    /**
     * **When a hand last said something of this block that is not its place** — its percentage ([presence]).
     * `docs/scheduler/scheduler requirements.md`: *"Where edits contradict each other, directly or through the rules, the
     * newer one wins"*: what it says is newer than every block placed before, and the block is over none more than it was, so
     * what shares the width with it goes on sharing it. Kept when it is put elsewhere: of two percentages given on two devices
     * the later is its own. Null where none was given, or no build said when. Authoritative: persisted and synced with the panel.
     */
    val saidAtMillis: Long? = null,
    /**
     * `docs/scheduler_input_requirements.md`: *"If it still makes a hole after dragging out … then the hole is getting
     * filled with an 'Inactivity' period"* — whether this period was laid by that rule, where a block the user dragged
     * away had stood (`SchedulerDomain.vacatedPastFill`). It is the BOTTOM level's, not a block a hand placed: stored
     * like one (nothing else remembers the choice) but drawn with no outline, until a hand edits it.
     */
    val tmFill: Boolean = false,
    /**
     * `docs/scheduler_input_requirements.md`: *"When an orange outlined block/chip becomes blue outlined, that means
     * that the configuration that created this orange outlined block/chip gets an 'exception' info"*. **The occurrence
     * this block was, before a hand edited it out of its pattern** — its id there: a night of the Sleep schedule
     * (`sleep/<wake day>`), its period before bed, an occurrence of a repeating panel (`repeat/<panel>/<k>`). Blank on
     * every other block. What lets the pattern's configuration say where its exception went
     * ([org.example.project.scheduler.domain.PatternExceptions]). Authoritative, persisted and synced with the panel.
     */
    val patternOrigin: String = "",
    /**
     * (*"If the user moves some elements, then moves them back to
     * their original place, the state of the line is the same as before the move"*): **the stretches the hole rule
     * filled where this block was dragged away from** (`SchedulerDomain.vacatedPastFill` — the [tmFill] periods it
     * laid and the work it gave back, behind the line). The block brought back over one of them takes back what the
     * rule put there, so the line is what it was. Authoritative, persisted and synced with the panel; empty on every
     * block never dragged away from the past.
     */
    val tmLeft: List<TaskTimeRange> = emptyList(),
) {
    /** The block this panel is, or is a piece of ([tmOrigin]). */
    val tmBlockId: String get() = tmOrigin.ifBlank { id }

    /** Whether any stretch of this run holds only at the line ([heldAtLine]). */
    val lineBound: Boolean get() = heldAtLine.isNotEmpty()

    /** The alternative schedule at [millis] inside this panel (see [alternativeSpans]). */
    fun alternativeAt(millis: Long): TaskId? {
        val span = alternativeSpans.lastOrNull { it.fromMillis <= millis } ?: return alternativeTaskId
        return span.taskId
    }
    /**
     * The README kind this panel restricts the timeline with, or blank when it restricts nothing. The ONE
     * reading of a panel's kind: [periodKind] when it has one, else the kind its legacy flag stands for.
     */
    val restrictiveKind: String
        get() =
            when {
                // A look-away the app CONDUCTED is a 20 s screen break like the ones it places (user rule 2026-10-03:
                // "a 20s screen break is a restrictive period like any other"). One an older build recorded as an
                // `inactivity` period is healed here, the single reading, so it refuses work and lays "no screen" too.
                conductedBreak && (periodKind.isBlank() || periodKind == PeriodKinds.INACTIVITY) -> PeriodKinds.BREAK_20S
                // Healed on the way out, because this getter is the single reading of a panel's kind: a
                // payload written before the 2026-09-12 rename holds `no on-screen task`, or `no task
                // allowed` for what are now two kinds — and which of the two it meant is exactly what the
                // `sleep` flag beside it says ([PeriodKinds.migrateStoredKind]).
                periodKind.isNotBlank() -> PeriodKinds.migrateStoredKind(periodKind, sleep)
                noScreen -> PeriodKinds.NO_SCREEN
                // The legacy flags, which is how every panel an older build wrote says what it is: a sleep
                // window is the one kind `sleep` stands for, and a break is grey like an idle stretch.
                sleep -> PeriodKinds.SLEEP
                inactivity || screenBreak -> PeriodKinds.INACTIVITY
                else -> ""
            }

    /** Whether this panel is a restrictive period at all (rather than a task panel or a reminder tag). */
    val isRestrictivePeriod: Boolean get() = restrictiveKind.isNotBlank()
}

/**
 * PRD §7 **"Switch task"** (the lateral-menu button and its `Ctrl+Shift+Alt+Z` chord): the user, looking at
 * the now-line sitting on [taskId] at [atMillis], asked for *something else* to start there.
 *
 * It is expressed as a fact about the PAST rather than as a ban on the future, because that is the shape the
 * scheduling model already has: the fill's first run may not be [taskId] while anybody else may run
 * (`refusedFirst`), and the refusal costs the plan nothing else — [taskId] is free again from the second run
 * on, with its lag untouched. The one escape is the model's own: a task nobody can
 * replace (the sole candidate in the period) still runs, since the alternative is leaving the timeline empty.
 *
 * **Live only while it is still outstanding.** The refusal is honoured by every re-plan until some *other*
 * task has actually been served past [atMillis] — that is what "the request was granted" means, and it is
 * read off the recorded past, so a chain of re-plans reaches the same schedule as one long plan (docs/invariants/scheduler.md's
 * resume contract). The reducer's advance tick drops the spent marker so it cannot linger in the payload.
 *
 * Authoritative user intent — nothing re-derives it — so it is persisted **and** synced, like the alarms.
 * The marker itself is no Undo/Redo unit (it changes no rule) — but the press that records it also lays the
 * **switch entry**, the epsilon-long hand-placed block on the task the plan hands the line to, and *that*
 * is a Calendar unit like every other block the user places.
 */
data class ForcedTaskSwitch(
    /** The task the now-line was on when the user pressed the button — the one refused at [atMillis]. */
    val taskId: TaskId,
    /** The instant the refusal was made; the plan must start something else here. */
    val atMillis: Long,
)

/**
 * PRD §13 **"start this task now"** (the task cell's right-click menu): the mirror image of
 * [ForcedTaskSwitch] — the user named [taskId] at [atMillis] and the plan must start *that* task there.
 *
 * The two are deliberately the same shape, because they are the same lever read from the two ends: a refusal
 * says which task the first run must not be, a request says which one it must be. Neither is a rule
 * change — [taskId] is served for the run exactly as if the search had chosen it, so the time
 * counts in its own lag and the schedule after it is the best continuation from there. It costs nothing to
 * anybody else either: only the FIRST slot of the fill is named, the rest is the ordinary walk.
 *
 * **Live only while it is still outstanding**, judged by exactly the predicate [ForcedTaskSwitch] uses: until
 * some *other* task has been served past [atMillis]. That is what "the plan has moved on" means for both of
 * them — while the named task is still the one running since [atMillis] the request is unanswered, so every
 * re-plan in between (a rule change, the hourly staleness refresh) keeps the user on the task they asked for
 * instead of quietly handing them another one; the instant the timeline genuinely moves on, the request has
 * been honoured. Read off the recorded past like the refusal, so a chain of re-plans still reaches the same
 * schedule as one long plan (docs/invariants/scheduler.md's resume contract), and the reducer's advance tick drops the spent
 * marker so it cannot linger in the payload.
 *
 * Authoritative user intent — nothing re-derives it — so it is persisted **and** synced, like the refusal and
 * the alarms. The marker changes no rule and is no Undo/Redo unit of its own; the **switch entry** the same
 * press lays — an epsilon-long block on [taskId], placed by the user — is a Calendar unit like any other,
 * which is what makes a mis-struck chord one Ctrl+Z away.
 *
 * The two halves answer different halves of the press: the entry says *what the user started, and when*,
 * saying nothing about how long, and the marker is what carries that task past it. The entry cannot do that
 * itself at any length — a pre-placed block is committed service the walk steps OVER, which sets its `last`,
 * so the very next pick would refuse the task just started.
 */
data class ForcedTaskStart(
    /** The task the user asked to be doing — the one the plan must place at [atMillis]. */
    val taskId: TaskId,
    /** The instant the request was made; the plan must start [taskId] here. */
    val atMillis: Long,
)

/**
 * A UI cell that points to a [taskId] (or null for placeholders/empty cells).
 * Multiple cells can point to the same [taskId] across different parents/lists.
 */
data class Cell(
    val id: CellId,
    val parentListId: CellListId,
    val taskId: TaskId?,
    /**
     * PRD §5 Priority assignment: this cell's value in each of its sub-list's weight columns
     * (index-aligned with [CellList.weightColumns]). A missing/short entry is treated as 1.
     * Values may be any number ≥ 0 (0 is allowed); default 1.
     */
    val priorityWeights: List<Double> = listOf(1.0),
    /**
     * User rule 2026-10-03: the [CategoryKind.TaskCell] categories THIS occurrence carries — a task cell category is
     * given to one occurrence of a task id in one sub-list, never to the task.
     */
    val categoryIds: List<CategoryId> = emptyList(),
    /**
     * User rule 2026-11-16: *"the evolution of its presence ratio target … with any mathematical formula"* — **this
     * occurrence's weight under its parent as a formula of the instant** ([org.example.project.scheduler.domain.TimeFormula]),
     * in place of the first column of [priorityWeights] wherever an instant is asked. Blank (the default, and every
     * payload written before it): the constant in [priorityWeights]. Authoritative: persisted and synced.
     */
    val weightFormula: String = "",
    /**
     * LEGACY (written only by the build of the morning of 2026-11-19, lifted into a
     * [org.example.project.scheduler.domain.PresenceEvolution] and cleared on decode: read nowhere else).
     * User rule 2026-11-19: **this occurrence's presence ratio target relative to its parent**, a fraction in `[0, 1]`, as a
     * formula of the instant ([org.example.project.scheduler.domain.TimeFormula], `periods(…)` for time periods). Where it
     * reads as a number it IS the occurrence's share of its parent — the free siblings share what is left by their
     * weights; where it reads as none (blank, the default, or outside every period) the weights decide as before.
     * Checked by [org.example.project.scheduler.domain.FormulaCoherence]. Authoritative: persisted and synced.
     */
    val presenceFormula: String = "",
)

/**
 * PRD §5 the relative-priority window: the key a set of **pinned** cells is filed under — the task whose
 * relative priority is being edited, together with the ancestor task it is being measured against. Pinning
 * is per pair by design (the user's rule): a cell pinned while editing task A relative to root is not
 * pinned when the same window is opened for another task, or for A against another ancestor.
 */
data class RelativePriorityPinKey(val taskId: TaskId, val relativeTo: TaskId)

/**
 * PRD §5 the **priority-weight window**: one pinned INPUT of one table — a cell's weight in column
 * [column] ([cellId]), or that column's own header weight ([cellId] `== null`). A pin holds what the input
 * says while a solve moves the others (the optional-row edit of that table, PRD §5); a header pin is inert,
 * because no solve ever moves a column header.
 *
 * Deliberately **not** the same type as [RelativePriorityPinKey], which files a set of CELLS under a
 * (task, ancestor) pair: this names one field of one table, and the table it belongs to is the
 * [CellListId] it is filed under.
 *
 * The column is an **index**, because a column has no identity of its own — it is a position in
 * `CellList.weightColumns`. So every structural change to that row of columns has to carry the pins with
 * it; `SchedulerReducer` does that in one place (`remapPriorityWeightPins`).
 */
data class PriorityWeightPin(val cellId: CellId?, val column: Int)

/**
 * PRD §5 the **task relations** window: one *pair* — a task, and the task its priority was last expressed
 * **relative to**. The same shape as [RelativePriorityPinKey] and deliberately not the same type: a pin key
 * files a set of cells under one open window, where this is the account's own standing list of the pairs the
 * user has worked on. The target is a task because that is what names a sub-list (the sub-list *of* a task,
 * `ROOT_TASK` for the root list) — the relative-priority window's `t_r` and the priority-weight table's
 * parent task are the same thing said twice.
 */
data class TaskRelationKey(val taskId: TaskId, val relativeTo: TaskId)

/**
 * User rule 2026-10-20: **a task linked to the tasks of the other task trees that stand for the same thing.** A copied tree
 * gets NEW task ids (*"the task ids are not the same"*), each linked to the task it is the copy of; a task cell's
 * right-click links it to a task of another tree by hand. [linkedTo] is the link's KEY — the id the group is known by —
 * and a task with no link is its own key, which is how trees that shared ids before links existed stay linked. One task
 * per tree per key (`SchedulerDomain.linkRefusal`). The task-tree timeline blends linked tasks as one
 * (`SchedulerDomain.datedTaskTrees`). Authoritative: persisted and synced, one row per link; not an Undo/Redo unit.
 */
data class TaskLink(val taskId: TaskId, val linkedTo: TaskId)

/**
 * PRD §5 the task-relations window: what the user has done with one [TaskRelationKey]. Three INDEPENDENT
 * facts, which is why this is not an enum — a pair can be filed by hand *and* have had its percentage
 * retargeted, and the window has to be able to say so.
 *
 * The **existence** of a mark is itself the fourth fact: it means the relative-priority window has been
 * opened on that pair. A mark with all three flags false is therefore "looked at, never changed" — the
 * window's third section — and is never dropped to save space.
 *
 * [retargeted] is the verdict of the **last** window session on that pair, not a running total: the window
 * commits every keystroke, so typing a percentage and then putting it back where it was leaves the pair
 * exactly as un-retargeted as never having touched it, which is the rule the user asked for.
 */
data class TaskRelationMark(
    /** Section 1: the user filed this pair there themselves. */
    val kept: Boolean = false,
    /** Section 2: the last relative-priority window opened on this pair left its percentage changed. */
    val retargeted: Boolean = false,
    /** Struck off the list by section 1's own button. Hides the pair whatever else is true of it. */
    val hidden: Boolean = false,
)

/**
 * PRD §5 **a category**: a label a task carries, and — through its [rules] — a standing statement about how
 * much of a sub-tree the tasks carrying it are worth.
 *
 * It is an *object*, minted with an id of its own (`category/user/{n}`) rather than stored as a string on
 * each task, for the same reason a task is: the field that names one offers the account's existing
 * categories as **identity rows** and its titles as **suggestions**, so typing a name that is already taken
 * attaches *that* category instead of making a second one under the same spelling. Renaming it therefore
 * renames it on every task at once, and a rule follows the rename because it never named the title.
 *
 * Authoritative user-authored data: persisted, synced, and an ordinary content history unit — a category is
 * part of the task tree the same way a task's minimum time is.
 */
data class Category(
    val id: CategoryId,
    val title: String,
    /**
     * The standing rules this category imposes, at most one per relative-to sub-list (a task cell rule) and one per
     * distance (a parent distance rule) — a second rule saying the same thing about the same tasks would be the
     * plainest contradiction there is, so setting one REPLACES it rather than adding beside it.
     */
    val rules: List<CategoryRule> = emptyList(),
    /**
     * User rule 2026-10-03: **what carries this category** — a task id ([CategoryKind.TaskId], every occurrence of a
     * task carrying it: [Task.categoryIds]) or one occurrence ([CategoryKind.TaskCell], that cell alone:
     * [Cell.categoryIds]). Every category written before the switch existed is a task id one.
     */
    val kind: CategoryKind = CategoryKind.TaskId,
    /**
     * User 2026-12-01 (*"A quota associated with this category progresses only on tasks associated with the category
     * 'can use token'"*): **the categories of tasks a quota carrying this category progresses on** — its target
     * progression moves only while a task carrying one of them is on the line
     * ([org.example.project.scheduler.domain.QuotaGate]). Empty (the default, and every category written
     * before): this category gates no quota.
     */
    val quotasProgressOn: List<CategoryId> = emptyList(),
    /**
     * User 2027-01-01 (*"a day where the user can't use Gemini. By default, all tasks allow the user to use Gemini"*): **the
     * quotas (ids) a task carrying this category stops** — while one is on the line their target progression stands still,
     * whatever else is on it ([org.example.project.scheduler.domain.QuotaGate]). Empty (the default, and
     * every category written before): it stops none.
     */
    val stopsQuotas: List<String> = emptyList(),
) {
    /** This category's rule of that shape — relative to [relativeToCellId] when [distance] is null — or null. */
    fun ruleAt(relativeToCellId: CellId?, distance: Int?): CategoryRule? =
        rules.firstOrNull { it.relativeToCellId == relativeToCellId && it.distance == distance }
}

/** User rule 2026-10-03: whether a category is carried by a task id (all its occurrences) or by one task cell. */
enum class CategoryKind { TaskId, TaskCell }

/**
 * PRD §5 **a category rule**: the carriers of this category are worth [share] of the task cell the rule is relative
 * to — and the app **holds** that ([org.example.project.scheduler.domain.CategoryRules]: every edit is followed by a
 * pass that scales the tree back onto it, and an edit that could not be is refused). Two shapes, chosen by the switch
 * of the "add a rule" form (user rule 2026-10-03):
 *
 *  - **a task cell rule** ([distance] null): relative to ONE task cell, [relativeToCellId] (`null` = the whole tree),
 *    every carrier anywhere under it counted together — the user's own first example, "all tasks with this category
 *    under that cell always represent 33 % of priority". The cell is picked among the ancestors of a carrier only.
 *  - **a parent distance rule** ([distance] ≥ 1, [relativeToCellId] null): relative to the task cell [distance] levels
 *    above EACH carrier — `1` its direct parent — the carriers sharing that ancestor's sub-list counted together.
 *
 * [share] is a fraction in `[0, 1]` of the ancestor's sub-tree, the quantity the relative-priority window edits
 * ([org.example.project.scheduler.domain.RelativePriorityDomain.relativePriority]).
 */
data class CategoryRule(
    val relativeToCellId: CellId?,
    val distance: Int?,
    val share: Double,
)

@JvmInline
value class CategoryId(val value: String)

@JvmInline
value class CellListId(val value: String)

data class CellList(
    val id: CellListId,
    val parentCellId: CellId?, // null for the list rendered in the viewport (main's children)
    val cellIds: List<CellId>,
    /**
     * PRD §5 priority weight table: the nominal header weight of each priority column for this
     * sub-list. The absolute weight of column n is `header[n] * (1 - Σ preceding absolute weights)`.
     * Defaults to a single column of weight 1 (equivalent to a plain weighted split).
     */
    val weightColumns: List<Double> = listOf(1.0),
    /**
     * PRD §5 the weight table's **default row**: the value row a task arrives in this table with — whether
     * it arrives by being named in the tree or by being added to the table itself as an optional row. It is
     * the one row of the table that names no task; it sits below the add row, index-aligned with
     * [weightColumns] like every other row, and follows them through an add/delete/move/reset exactly as a
     * cell's own row does (a **new column is 0** here too).
     *
     * It states a *rule about future rows*, never a share of anything, so it is in no priority sum, in no
     * chart slice and in no scheduling signature: editing it re-plans nothing. A missing/short entry reads
     * as the built-in default ([org.example.project.scheduler.domain.SchedulerDomain.defaultWeightAt] — 1 in
     * the first column, 0 in the rest), which is what every payload written before this row existed decodes
     * to, and is why an untouched account behaves exactly as it did.
     */
    val defaultWeights: List<Double> = listOf(1.0),
    /** Tasks the user manually added to this table as optional rows; persisted per sub-list. */
    val optionalTaskIds: Set<TaskId> = emptySet(),
    /** The last-entered value for each optional row in this list's weight columns. */
    val optionalTaskValues: Map<TaskId, List<Double>> = emptyMap(),
)
