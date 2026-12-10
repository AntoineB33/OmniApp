package org.example.project.spec

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * `docs/scheduler/scheduler_requirements.md` R79: *"If the generator is called to run again while it is already running,
 * the previous run is cancelled and the new one starts."*
 *
 * A run of the generator is the engine's `progressivePlan` job. Every function that launches one cancels the run in
 * flight first (`abandonRunningPlan()`: the job cancelled, and its generation retired so a fill already inside its
 * reduction loses — `PlanAbandonedTest`, `AdoptionAbandonsTheRunInFlightTest`). A new launch site fails here until it does.
 */
class OneRunAtATimeTest {
    @Test
    fun every_launch_of_a_run_cancels_the_run_in_flight_first() {
        val lines = File("src/commonMain/kotlin/org/example/project/scheduler/engine/SchedulerEngine.kt").readLines()
        val launches = lines.indices.filter { i ->
            val line = lines[i].trim()
            line.startsWith("progressivePlan =") && !line.endsWith("null") &&
                (line.contains("launch") || lines.getOrNull(i + 1)?.trim()?.startsWith("scope.launch") == true)
        }
        assertTrue(launches.size >= 3, "the launch sites were not found (${launches.size})")
        for (i in launches) {
            val start = (i downTo 0).first { Regex("""^\s*(private |internal |override |suspend )*fun """).containsMatchIn(lines[it]) }
            assertTrue(
                (start until i).any { lines[it].contains("abandonRunningPlan()") },
                "SchedulerEngine.kt:${i + 1} launches a run without cancelling the one in flight (${lines[start].trim()})",
            )
        }
        println("${launches.size} launch sites, each cancelling the run in flight")
    }
}
