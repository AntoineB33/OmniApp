package org.example.project.scheduler.domain

/**
 * **the vocabulary of the three screen breaks**:
 * the three roles ([LABEL_20S], [LABEL_5MIN], [LABEL_15MIN]), the requirements' cadences and rest length, the devices'
 * modes, and the kind each break is.
 *
 * WHERE the breaks fall is [EyeBreaks]'; the line is moved over them by [BreakMachine].
 */
object DynamicPeriods {

    /**
     * After the end of a 20 s period, no 20 s period for 20 minutes. (Until 2026-10-05 the end of ANY of the three
     * barred it, and so did a >= 15-minute rest stretch: the requirements dropped both.)
     */
    const val BAR_20S_AFTER_20S_MILLIS: Long = 20L * 60_000L

    /** After a >= 15-minute rest stretch (or a 5 min break), no 5 min period for an hour. */
    const val BAR_5MIN_AFTER_STRETCH_MILLIS: Long = 60L * 60_000L

    /** After a >= 15-minute rest stretch, a 15 min period at least two hours on (`docs/scheduler/default constraints and optimization goals.md`). */
    const val BAR_15MIN_AFTER_LONG_MILLIS: Long = 2L * 60L * 60_000L

    /**
     * The length at which a rest stretch starts barring the 5-minute and the 15-minute periods
     * (`docs/scheduler/default constraints and optimization goals.md`: *"… a 5min break or a 15 minute 'no screen' at least 1 hour after it"*;
     * the 5-minute threshold the app had until 2026-11-28 is not the user's).
     */
    const val STRETCH_LONG_MILLIS: Long = 15L * 60_000L

    /** The stable label of the 20-second period. */
    const val LABEL_20S: String = "20s"

    /** The stable label of the 5-minute period. */
    const val LABEL_5MIN: String = "5min"

    /** The stable label of the 15-minute period. */
    const val LABEL_15MIN: String = "15min"

    /**
     * What an account with no schedulable task is answered with: the resilience a freshly created task
     * carries (on screen). Kept here rather than read off `Task` so [Base.anybodyAt] stays a pure function of
     * the plan layer's own types.
     */
    private val DEFAULT_TASK_RESILIENCE: Map<String, Double> = mapOf(PeriodKinds.NO_SCREEN to 0.0)

    /**
     * What is asked of the chip, as the app wrote it before the user's five modes ([ChipMode], which holds them all): nothing,
     * a device being unlocked ([ChipMode.NOTHING]).
     */
    const val MODE_AT_SCREEN: Int = ChipMode.NOTHING

    /** Every screen off, in the modes on by default: nothing is asked, so a break may be there. */
    const val MODE_AWAY: Int = ChipMode.NOTHING or ChipMode.LOCKED

    /** The line is in a screen break ([BreakMachine.effectiveMode]). */
    const val MODE_ON_BREAK: Int = ChipMode.ON_BREAK

    /**
     * **Is a screen break ANNOUNCED in this mode?** Not where it says every device of the account is locked: there is nobody at
     * a screen to tell. It is not a second reading of the lock: `SchedulerEngine.deviceUnlocked()` answers whether THIS device
     * may say anything.
     */
    fun breaksAreNotifiedAt(mode: Int): Boolean = !ChipMode.locked(mode)

    /**
     * What is asked of the chip, in words — one phrase each.
     *
     * The set of rules the scheduler returns is parameterized by the mode as well as by the line, so anything
     * that reports a rule list has to say which mode it was drawn at (the History window's scheduler rows do,
     * through [org.example.project.scheduler.domain.SchedulerDomain.describeScheduleRules]). Here rather than
     * in the UI so there is one wording of the three.
     */
    fun modeLabel(mode: Int): String = ChipMode.label(mode)

    /**
     * One of the three: a label, how long it lasts, its own recurrence bar, and the spans where it cannot be chosen
     * ([refused], sorted): `docs/scheduler/scheduler requirements.md` R42, *"first x … for R"* takes only an R that *"can
     * be chosen"* — *"without removing what a generated script must not remove"*, R78: what the user added. A block the
     * user placed of a task whose tree rules refuse this break is one ([SchedulerDomain.breakEnvironment]).
     */
    data class Spec(
        val label: String,
        val durationMillis: Long,
        val cadenceMillis: Long,
        val refused: List<Span> = emptyList(),
        /** Where this label's break cannot begin, for what the user's rules would then ask because of it ([PeriodKinds.breakNotFromKind]), merged and sorted. */
        val notFrom: List<Span> = emptyList(),
        /** The breaks of this label the user placed ([PeriodKinds.breakPlacedKind]), merged and sorted: the line enters each. */
        val placed: List<Span> = emptyList(),
        /** Where the user removed this label's break ([PeriodKinds.breakRemovedKind]), merged and sorted. */
        val removed: List<Span> = emptyList(),
        /** Where a task that does not need the eyes will be in this label's break, were it there ([PeriodKinds.breakFilledKind]), merged and sorted. */
        val filled: List<Span> = emptyList(),
        /** Where one is planned who will pause for this label's break ([PeriodKinds.breakPausedKind]), merged and sorted. */
        val pausing: List<Span> = emptyList(),
        /** What this label's break keeps out around it once it is there ([PeriodKinds.breakKeepsKind]). */
        val keeps: List<Keeps> = emptyList(),
        /** What it is placed for. Those of the user's text, unless the account changed them. */
        val goals: List<org.example.project.scheduler.model.EyeGoal> = EyeGoals.from(durationMillis, cadenceMillis),
    ) {
        /** The longest rest one of its [goals] can ask for: a break is no longer. */
        val longestMillis: Long = maxOf(durationMillis, goals.maxOfOrNull { g -> g.rests.maxOf { it.lengthMillis } } ?: 0L)

        /** The longest a rule reads around a position. */
        val reachMillis: Long = maxOf(cadenceMillis, goals.maxOfOrNull { it.withinMillis } ?: 0L) + longestMillis
    }

    /** The breaks of [label] are kept out from [fromMillis] to [toMillis] after a start. */
    data class Keeps(val label: String, val fromMillis: Long, val toMillis: Long)

    /** A half-open `[startMillis, endMillis)` span of the timeline. */
    data class Span(val startMillis: Long, val endMillis: Long) {
        val durationMillis: Long get() = endMillis - startMillis
    }

    /**
     * The environment at an instant, as the check at the line asks it (`SchedulerDomain.planMismatchAtLine`): the
     * standing periods, the pre-placed blocks and the tasks — who may run where.
     */
    class Base(
        val periods: List<RestrictivePeriod>,
        val blocks: List<PlanBlock>,
        val tasks: List<PlanTask>,
    ) {
        fun blockAt(millis: Long): PlanBlock? =
            blocks.firstOrNull { it.startMillis <= millis && millis < it.endMillis }

        fun kindsAt(millis: Long): Set<String> =
            periods.filter { it.covers(millis) }.mapTo(HashSet()) { it.kind }

        /** May ANYBODY run at [millis]? An account with no schedulable task is answered with one default task. */
        fun anybodyAt(millis: Long): Boolean {
            val kindsHere = kindsAt(millis)
            if (tasks.isEmpty()) {
                return blockAt(millis) == null &&
                    PeriodKinds.multiplier(DEFAULT_TASK_RESILIENCE, kindsHere) > 0.0
            }
            val block = blockAt(millis)
            for (task in tasks) {
                if (block != null && block.taskId != task.id) continue
                if (PeriodKinds.multiplier(task.resilience, kindsHere, task.id) > 0.0) return true
            }
            return false
        }
    }

    /** **the kind a break in this role is** ([PeriodKinds.BREAK_KINDS]). */
    fun breakKind(label: String): String =
        when (label) {
            LABEL_5MIN -> PeriodKinds.BREAK_5MIN
            LABEL_15MIN -> PeriodKinds.BREAK_15MIN
            LABEL_20S -> PeriodKinds.BREAK_20S
            else -> PeriodKinds.INACTIVITY
        }
}

/**
 * `side-dev/README.md` § *Restrictive Period*: **a start, an end and a kind**. The one object the whole
 * scheduler reads the timeline's restrictions through, whether the period was drawn by the user, derived
 * from a §17 sleep window, or placed by the break machine ([BreakMachine]).
 *
 * [openStart] / [closedEnd] exist for one reason: the README's dragged 20-second period is the half-open
 * `(t_p, t_p + 20s]`, so the instant `t_p` itself must NOT be covered while every instant after it is. Every
 * other period is the ordinary `[start, end)`.
 */
data class RestrictivePeriod(
    val startMillis: Long,
    val endMillis: Long,
    val kind: String,
    /** What to call this period on the calendar; blank for an unnamed one. */
    val label: String = "",
    val openStart: Boolean = false,
    val closedEnd: Boolean = false,
    /**
     * Whether this period IS one of the three dynamic restrictive periods, already on the timeline — a break
     * the app conducted and recorded (`TaskPanel.conductedBreak`).
     *
     * The README's first bar is *"after any **dynamic restrictive period**, no 20 s period in the next 20
     * minutes"*, and it is the one bar that keys on a PERIOD rather than on a rest stretch — so a 20-second
     * look-away fires it while being far too short for either stretch bar. The break machine fires it for the
     * breaks the line enters ([BreakMachine]); this is how a break the app conducted fires it too.
     *
     * It is deliberately not "a 20-second period of `no task allowed`": a 20-second inactivity the user drew
     * by hand is a pre-placed restrictive period, which the README bars nothing after.
     */
    val dynamic: Boolean = false,
    /**
     * Whether the user stated this period — drew it on the calendar, or set it in the Sleep schedule
     * (`SchedulerDomain.isUserStated`) — the periods a combination rule's "then … or …" fires from
     * (`PeriodKindConfig.closeRegions`).
     */
    val manual: Boolean = false,
    /**
     * Where no device of the account was unlocked, or the app was asleep: nobody knew of it before the line was there, so it
     * pulls no break back into it, and the break machine carries it itself ([BreakMachine.State.rests]).
     */
    val locked: Boolean = false,
    /** Of a [PeriodKinds.ONLY_TASKS] period: the tasks one of which must be there. Null for every other. */
    val only: OnlyTasks? = null,
    /** Of a [PeriodKinds.NO_TASKS] period: the tasks that may not be there. Empty for every other. */
    val without: Set<org.example.project.scheduler.model.TaskId> = emptySet(),
) {
    val durationMillis: Long get() = endMillis - startMillis

    fun covers(millis: Long): Boolean {
        val after = if (openStart) startMillis < millis else startMillis <= millis
        val before = if (closedEnd) millis <= endMillis else millis < endMillis
        return after && before
    }
}
