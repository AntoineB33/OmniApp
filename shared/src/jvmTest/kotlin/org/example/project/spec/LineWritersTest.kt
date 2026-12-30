package org.example.project.spec

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * `docs/scheduler/scheduler requirements.md` R73: *"The state of the line can be modified only by the user, the mode
 * rules, the "generated script", the memory limit managers and the syncing between devices."*
 *
 * The user's own writes come from the windows, as the user's gestures. Everything else the app does to the state comes
 * from the engine (`scheduler/engine/`), and this test holds the list of what it dispatches, each named with the
 * writer of R73 it is — so a new dispatch fails here until someone says which of the five it is. "not the line": the
 * intent changes no element of the line (settings, the log of notifications).
 *
 * The classification is a reading of each intent (its doc in `SchedulerIntent.kt`), recorded in
 * `docs/scheduler_compliance.md`, R73; the user may overrule any row.
 */
class LineWritersTest {
    private val writers: Map<String, String> =
        mapOf(
            // The generator's runs and what they publish (R75, R79, R115).
            "RefreshSchedule" to SCRIPT,
            "ExtendSchedule" to SCRIPT,
            "PublishPlanStep" to SCRIPT,
            // A run's last script, and what the script in force placed laid again around the breaks an action moved.
            "EndPlanRun" to SCRIPT,
            "RepairSchedule" to SCRIPT,
            // The instructions the user wrote in the script, done when their trigger is met.
            "RunScript" to SCRIPT,
            "PlanLine" to SCRIPT,
            // The chip moving through the script banks what it lived (R3); it writes nothing the script did not.
            "AdvanceSchedule" to SCRIPT,
            // Another device's generated script, received (R73's syncing; `docs/invariants/scheduler.md` § One device plans).
            "AdoptScheduleRules" to SYNC,
            // The past corrected from what the devices collected (R126: "Info is collected by the app as best as it can").
            "MaterializePastSleep" to SYNC,
            "RemoveWorkTheModesRefused" to SYNC,
            // What a mode refuses of the user's blocks at the chip.
            "ModesOverBlocksAt" to MODES,
            // The user's presses and what the user set.
            "RecordConductedBreak" to USER,
            "ForceTaskSwitch" to USER,
            "RulesAlternative" to USER,
            "TimerRang" to USER,
            "MadeIn" to USER,
            // Not an element of the line.
            "RecordNotification" to NOT_THE_LINE,
            "RecordBlinkSet" to NOT_THE_LINE,
            "SetAlarmEnabled" to NOT_THE_LINE,
            "SetNotificationsEnabled" to NOT_THE_LINE,
        )

    @Test
    fun every_intent_the_engine_dispatches_is_one_of_the_writers_r73_allows() {
        val dir = listOf("src/commonMain/kotlin/org/example/project/scheduler/engine", "shared/src/commonMain/kotlin/org/example/project/scheduler/engine")
            .map(::File).first { it.isDirectory }
        val dispatched =
            dir.walkTopDown().filter { it.extension == "kt" }
                .flatMap { f -> Regex("""SchedulerIntent\.(\w+)\(""").findAll(f.readText()).map { it.groupValues[1] } }
                .toSortedSet()
        assertEquals(
            writers.keys.toSortedSet(), dispatched,
            "the engine dispatches an intent no row here classifies (or one is gone): say which writer of R73 it is",
        )
    }

    private companion object {
        const val USER = "the user"
        const val MODES = "the mode rules"
        const val SCRIPT = "the generated script"
        const val SYNC = "the syncing between devices"
        const val NOT_THE_LINE = "not the line"
    }
}
