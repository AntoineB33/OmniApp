package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.ruleline.ChipIn
import org.example.project.scheduler.ruleline.ChipOn
import org.example.project.scheduler.ruleline.Edited
import org.example.project.scheduler.ruleline.Event
import org.example.project.scheduler.ruleline.Pos
import org.example.project.scheduler.ruleline.Rational
import org.example.project.scheduler.ruleline.RerunAction
import org.example.project.scheduler.ruleline.Script
import org.example.project.scheduler.ruleline.TransitionCount
import org.example.project.scheduler.ruleline.Trigger

/**
 * **The generated script in force** (`docs/scheduler/scheduler_requirements.md`): *"The "rules generator" takes the current
 * state of the line, the current generated script and the chip's position and produces a "generated script""*.
 *
 * A script is a list of instructions, each `if <trigger>, then <actions>.` (`scheduler/ruleline/Script.kt`):
 * - those true where the chip is when it is published are executed there and then. What they put on the line is the plan's
 *   own content of [org.example.project.scheduler.state.SchedulerState.panels] ahead of the chip
 *   ([SchedulerDomain.isRegeneratedPanel]), written in the same reduction as this value;
 * - the others wait for their trigger: [waiting] — above all, when to run the generator again.
 *
 * So the state holds the script whole and nothing of it twice; [ScriptOfPlan.scriptOf] writes both halves out as one
 * [Script], and [ScriptInWords] as the text the user reads and edits ([ScriptEdit]).
 *
 * *"At the absolute start of the program, the generated script is only an instruction to run the rules generator once as
 * soon as possible"*: [INITIAL]. *"The generated script is changed only when the generator finds a new one or the user
 * edits it"*: [by] says which. The engine runs the generator again when an instruction of the script in force asks for it
 * ([nextRunAtMillis], [runsAgainOnEdit], [runsAgainOnModeChange], [runsAgainOnActionIn]), and has no other clock for it.
 *
 * Derived, and this device's own: persisted with the plan it placed, so a restart keeps both; never on the wire
 * (`docs/invariants/persistence.md` § *State*).
 */
data class GeneratedScript(
    /** Who wrote it. */
    val by: By,
    /** Where the chip was when it was published. */
    val chipMillis: Long,
    /** The devices' mode at the chip then ([DynamicPeriods]). */
    val mode: Int,
    /** The rules it was generated for ([SchedulerDomain.schedulingSignature]); null: none, no generator has run. */
    val signature: Int?,
    /** Where the plan it places was first made: a later stage of the same plan keeps it. The task-tree blend joins there. */
    val plannedFromMillis: Long,
    /** How far it places. Past it the calendar shows the instantaneous scheduler's schedule. */
    val untilMillis: Long,
    /** Position 0 of [waiting]: its positions are exact seconds after this instant. */
    val originMillis: Long,
    /** Its instructions that wait for their trigger. */
    val waiting: List<Event>,
    /**
     * It is one of a run's series and not the last: *"A run of the big scheduler is progressive: it publishes a series of
     * generated scripts, each replacing the previous one"*. A program that stops here resumes the run when it starts
     * again (*"The rules generator must be able to resume its run after a program sleep"*).
     */
    val runGoesOn: Boolean = false,
    /**
     * The instructions the user wrote in it that wait for their trigger. *"Edits from the user … win over what is on the
     * line"*: the scripts published after it carry them ([carrying]), each until it is done
     * ([org.example.project.scheduler.state.SchedulerIntent.RunScript]) or the user takes it out.
     */
    val users: List<Event> = emptyList(),
    /** Where the user took a task off what it places and put no other: every script that goes on with its plan leaves it empty. */
    val leftEmpty: List<TaskTimeRange> = emptyList(),
    /** How far past the chip the generator placed; an edit or a repair of what it placed changes nothing of it. */
    val reachMillis: Long = (untilMillis - chipMillis).coerceAtLeast(0L),
    /**
     * What it places past that in the calendar windows open there ([org.example.project.scheduler.state.SchedulerIntent.PlaceInWindows]),
     * until the big scheduler comes to it. This session's: not persisted, and no run waits for it ([sameInstructions]).
     */
    val windows: ScriptWindows? = null,
) {
    enum class By {
        /** Nobody yet: the script at the absolute start of the program. */
        Start,

        /** The instantaneous scheduler. */
        Instantaneous,

        /** The big scheduler. */
        Big,

        /** The big scheduler of the device the account elected, received. */
        Peer,

        /** The user, who edited the text. */
        User,
    }

    /** Whether [other] says the same, what it places in the calendar windows aside. */
    fun sameInstructions(other: GeneratedScript): Boolean = this === other || copy(windows = null) == other.copy(windows = null)

    /** The script at the absolute start of the program: no generator has published one. */
    val isInitial: Boolean get() = by == By.Start

    /**
     * *"Edits from the user … win over what is on the line"*: whether the user edited it after [basis], the script a run in
     * flight goes on from — which then puts nothing more on the line.
     */
    fun editedSince(basis: GeneratedScript): Boolean = by == By.User && (basis.by != By.User || basis.chipMillis != chipMillis)

    /** Whether [event] runs the generator again. */
    fun asksForRun(event: Event): Boolean = event.actions.any { it is RerunAction }

    private fun rerunTriggers(): List<Trigger> = (waiting + users).filter(::asksForRun).map { it.trigger }

    /**
     * The first instant from [nowMillis] on where the chip's position asks for a run ([nowMillis] itself where it does
     * already); null: none does. The user's own ([users]) are done where they say ([nextUsersAtMillis]), and ask then.
     */
    fun nextRunAtMillis(nowMillis: Long, mode: Int = this.mode): Long? =
        waiting.filter(::asksForRun).mapNotNull { e ->
            val t = e.trigger
            if (t !is ChipIn || (t.mode != null && t.mode != mode.toString())) return@mapNotNull null
            if (t.hi != Pos.INF && millisOf(t.hi) <= nowMillis) null else maxOf(millisOf(t.lo), nowMillis)
        }.minOrNull()

    /** *"if the user edits what the rules, the constraints or the problems read, then run the generator again."* */
    val runsAgainOnEdit: Boolean get() = rerunTriggers().any { it is Edited }

    /** *"if 1 mode transition happened, then run the generator again."* */
    val runsAgainOnModeChange: Boolean get() = rerunTriggers().any { it is TransitionCount }

    /** *"if the chip is on UserAction and is on [kind], then … run the generator again."* */
    fun runsAgainOnActionIn(kind: String): Boolean =
        rerunTriggers().any { it is ChipOn && it.kind == ScriptOfPlan.USER_ACTION && (it.also == null || it.also == kind) }

    /** Where the chip meets [event]'s trigger; null where that is no position of it. */
    fun metAtMillis(event: Event): Long? = (event.trigger as? ChipIn)?.let { millisOf(it.lo) }

    /** The first instant an instruction of the user's is to be done at; null: none waits for a position of the chip. */
    fun nextUsersAtMillis(): Long? = users.mapNotNull(::metAtMillis).minOrNull()

    /**
     * The user's instructions the chip at [nowMillis] has come to — or, [actionIn] given, that answer a user action in that
     * break; or, [modeChanged], a mode transition's.
     */
    fun usersDue(nowMillis: Long, actionIn: String? = null, modeChanged: Boolean = false): List<Event> =
        users.filter { e ->
            when (val t = e.trigger) {
                is ChipIn -> actionIn == null && !modeChanged && millisOf(t.lo) <= nowMillis
                is ChipOn -> actionIn != null && t.kind == ScriptOfPlan.USER_ACTION && t.also == actionIn
                is TransitionCount -> modeChanged
                else -> false
            }
        }

    /**
     * This script, published where [earlier] was in force: with the user's instructions that still wait; what the calendar
     * windows show past it, until that is laid again; and — where it goes on with the same plan — what the user left empty
     * in it past [nowMillis].
     */
    fun carrying(earlier: GeneratedScript, nowMillis: Long): GeneratedScript {
        val waits =
            if (earlier.users.isEmpty() || earlier.originMillis == originMillis) earlier.users
            else ScriptInWords.eventsOf(ScriptInWords.linesOf(earlier.users, earlier.originMillis), originMillis)
        val empty = if (plannedFromMillis == earlier.plannedFromMillis) earlier.leftEmpty.filter { it.endEpochMillis > nowMillis } else emptyList()
        return if (waits == users && empty == leftEmpty && earlier.windows === windows) this else copy(users = waits, leftEmpty = empty, windows = earlier.windows)
    }

    fun positionOf(millis: Long): Pos = Pos(Rational.of(millis - originMillis, 1000))

    /** The first millisecond at or after [position]. */
    fun millisOf(position: Pos): Long = originMillis + (position.x * Rational.of(1000)).ceil()

    companion object {
        /** *"only an instruction to run the rules generator once as soon as possible"* ([Script.initial]). */
        val INITIAL =
            GeneratedScript(
                by = By.Start, chipMillis = 0L, mode = DynamicPeriods.MODE_AT_SCREEN, signature = null, plannedFromMillis = 0L,
                untilMillis = 0L, originMillis = 0L, waiting = Script.initial().events,
            )
    }
}

/**
 * `docs/scheduler/scheduler_requirements.md`: *"$i_r = [now, now + 10s] U [c_{s0}, c_{e0} + 10s] U …$ (each open calendar
 * window) … it almost instantly publishes a generated script so that $i_r$ has a scheduler that is not obviously wrong and
 * satisfies docs\\scheduler\\"* — what the instantaneous scheduler's script places in the calendar windows open past the plan
 * ([SchedulerDomain.instantDisplayPlan]): from [fromMillis] on, where what the big scheduler had placed ended then.
 * [panels] is the whole of the line as those windows show it, the user's own and the nights with it. Equal by identity: it
 * is made anew whenever it is laid again, and no comparison should walk it.
 */
class ScriptWindows(val fromMillis: Long, val panels: List<TaskPanel>)
