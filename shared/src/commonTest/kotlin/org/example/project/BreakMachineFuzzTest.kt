package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.BreakMachine.Event
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_15MIN
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_20S
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_5MIN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AWAY
import org.example.project.scheduler.domain.DynamicPeriods.MODE_ON_BREAK
import org.example.project.scheduler.domain.SchedulerDomain

/**
 * `docs/scheduler/default_scheduler_rules.md` § *screen break constraints*, **lived through at random**: the now line moved
 * by random amounts — seconds, minutes, hours — and its mode switched at random between the three, for days of timeline
 * per seed, with what the machine banks ([BreakMachine]) checked against the rules' own sentences. [BreakMachineTest] pins
 * each rule on the case that shows it; this asks them of whatever sequence the seeds reach.
 *
 * Asked of every break the line has left behind:
 *  - *"a '20s break' lasts 20 seconds"* (and the 5 and 15 minute ones);
 *  - an element type cannot be present twice at one position: two breaks of one label never overlap nor touch;
 *  - *"For every '20s break' i, a '20s break' appears at t … at least 20 minutes after it"*: the 20s breaks, whose one
 *    anchor is a 20s break, are at least 20 minutes apart.
 * And of the line at every step:
 *  - a 20s break *"verifies not ('all computer shut' and 'all phone shut')"*: none starts under a mode-2 line;
 *  - a line at a screen inside a break is covered (*"the three screen breaks induce 'no screen'"*).
 *
 * No known all-shut period is on this timeline: the pull to one's start has its own cases in [BreakMachineTest].
 */
class BreakMachineFuzzTest {
    private val SEC = 1_000L
    private val MIN = 60_000L
    private val HOUR = 3_600_000L
    private val T0 = 1_000_000_000_000L

    private val specs = SchedulerDomain.dynamicPeriodSpecs(SchedulerDomain.DEFAULT_SCREEN_BREAKS)
    private fun spec(label: String) = specs.first { it.label == label }

    private data class Banked(val label: String, val start: Long, val end: Long)

    private fun live(seed: Int, steps: Int) {
        val random = Random(seed)
        var s = BreakMachine.initial(T0, specs).copy(dues = mapOf(LABEL_20S to listOf(T0 + 20 * MIN), LABEL_5MIN to listOf(T0 + HOUR), LABEL_15MIN to listOf(T0 + 2 * HOUR)))
        val events = ArrayList<Event>()
        val open = LinkedHashSet<Banked>()
        val done = ArrayList<Banked>()
        val log = ArrayList<String>()
        fun at(t: Long) = "+" + (t - T0) / 1000 + "s"
        fun told() = "seed $seed:\n  " + log.takeLast(40).joinToString("\n  ") + "\n  banked: " + done.takeLast(8).joinToString { "${it.label}[${at(it.start)},${at(it.end)}]" }
        repeat(steps) {
            val before = events.size
            if (random.nextInt(4) == 0) {
                val mode = listOf(MODE_AT_SCREEN, MODE_AWAY, MODE_ON_BREAK).random(random)
                log += "${at(s.atMillis)} mode ${s.baseMode} -> $mode"
                s = BreakMachine.switchMode(s, mode, emptyList(), specs, events)
            } else {
                val dt =
                    when (random.nextInt(5)) {
                        0 -> (1 + random.nextInt(30)) * SEC
                        1 -> (1 + random.nextInt(25)) * MIN
                        2 -> (1 + random.nextInt(5)) * HOUR
                        3 -> (1 + random.nextInt(600)) * SEC
                        else -> (1 + random.nextInt(90)) * MIN
                    }
                log += "${at(s.atMillis)} +${dt / 1000}s in mode ${s.baseMode}"
                s = BreakMachine.advance(s, s.atMillis + dt, emptyList(), specs, events)
            }
            for (event in events.subList(before, events.size)) {
                log += "    $event".replace(T0.toString().take(4), "…")
                when (event) {
                    is Event.Started -> {
                        assertTrue(open.none { it.label == event.label }, "one break of a label at a time\n${told()}")
                        if (event.label == LABEL_20S) {
                            assertTrue(s.baseMode != MODE_AWAY || event.endMillis <= s.atMillis, "no 20s break while every device is shut\n${told()}")
                        }
                        if (event.label != LABEL_20S && event.startMillis == s.atMillis) {
                            assertTrue(s.baseMode != MODE_AT_SCREEN, "no pose starts at a line at a screen: it is held there\n${told()}")
                        }
                        open += Banked(event.label, event.startMillis, event.endMillis)
                    }
                    is Event.Owed -> {
                        assertTrue(event.label != LABEL_20S, "only a pose is held at a line at a screen\n${told()}")
                        assertEquals(MODE_AT_SCREEN, s.baseMode, "a pose is held at a line at a screen only\n${told()}")
                    }
                    is Event.Ended -> {
                        val b = Banked(event.label, event.startMillis, event.endMillis)
                        assertTrue(b in open, "the break that ends is one that was in progress\n${told()}")
                        assertEquals(spec(event.label).durationMillis, event.endMillis - event.startMillis, "a break lasts as long as its name implies\n${told()}")
                        done += b
                        open -= b
                    }
                }
            }
            assertEquals(
                open.map { Triple(it.label, it.start, it.end) }.toSet(),
                BreakMachine.activesOf(s).map { Triple(it.label, it.startMillis, it.endMillis) }.toSet(),
                "the events say what the state holds\n${told()}",
            )
            if (BreakMachine.activesOf(s).isNotEmpty()) {
                assertTrue(BreakMachine.effectiveMode(s) != MODE_AT_SCREEN, "a line inside a break is covered\n${told()}")
            }
        }
        for ((label, list) in done.groupBy { it.label }) {
            for ((a, b) in list.sortedBy { it.start }.zipWithNext()) {
                assertTrue(b.start > a.end, "two $label breaks never overlap nor touch: $a then $b\n${told()}")
                if (label == LABEL_20S) assertTrue(b.start >= a.end + spec(LABEL_20S).cadenceMillis, "20 minutes after a 20s break: $a then $b\n${told()}")
            }
        }
    }

    @Test
    fun the_breaks_the_line_leaves_behind_keep_the_rules_whatever_the_line_does() {
        for (seed in 1..300) live(seed, steps = 400)
    }
}
