package org.example.project.scheduler.domain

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
 * [Script], whose text is what the user reads and edits.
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

    /** The script at the absolute start of the program: no generator has published one. */
    val isInitial: Boolean get() = by == By.Start

    /** How far past the chip it placed. */
    val reachMillis: Long get() = (untilMillis - chipMillis).coerceAtLeast(0L)

    private fun rerunTriggers(): List<Trigger> = waiting.filter { e -> e.actions.any { it is RerunAction } }.map { it.trigger }

    /** The first instant from [nowMillis] on where the chip's position asks for a run ([nowMillis] itself where it does already); null: none does. */
    fun nextRunAtMillis(nowMillis: Long, mode: Int = this.mode): Long? =
        rerunTriggers().mapNotNull { t ->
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
