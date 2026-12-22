package org.example.project.scheduler.domain

import org.example.project.scheduler.ruleline.Chip
import org.example.project.scheduler.ruleline.Constraint
import org.example.project.scheduler.ruleline.Event
import org.example.project.scheduler.ruleline.Generating
import org.example.project.scheduler.ruleline.Interval
import org.example.project.scheduler.ruleline.LineState
import org.example.project.scheduler.ruleline.ModeKnowledge
import org.example.project.scheduler.ruleline.ModeTimeline
import org.example.project.scheduler.ruleline.Op
import org.example.project.scheduler.ruleline.OptProblem
import org.example.project.scheduler.ruleline.Pos
import org.example.project.scheduler.ruleline.Rational
import org.example.project.scheduler.ruleline.Region
import org.example.project.scheduler.ruleline.RuleSet
import org.example.project.scheduler.ruleline.RunStats
import org.example.project.scheduler.ruleline.Script
import org.example.project.scheduler.ruleline.Simulation
import org.example.project.scheduler.ruleline.UserEdit
import org.example.project.scheduler.ruleline.ruleSetOf

/**
 * **The generated scripts executed, in shadow** (stage 2 of the plan of 2026-12-12, ADR 0018 § *the generated script*):
 * the app's scripts ([ScriptOfPlan]) run by the line engine's own interpreter ([Simulation]: at each instant the mode
 * transitions revealed, then the script's triggers in its order, a rerun installing the next script at once) along a
 * path of the chip and of the modes, from an empty line. What it writes is compared with what the app's own code does
 * on the same path (`ScriptShadowTest`); nothing here writes the app's state.
 *
 * The chip moves at the speed of time from [fromMillis]; positions are exact seconds after [originMillis]. A rerun the
 * script asks for is answered by [generate] — the app's generator at that chip and mode — so the shadow runs the whole
 * loop the requirements describe: script, rerun, next script.
 */
object ScriptShadow {
    private val BREAKS = setOf(ScriptOfPlan.BREAK_20S, ScriptOfPlan.BREAK_5MIN, ScriptOfPlan.BREAK_15MIN)

    /** Per kind, the spans the scripts put it on, in `(from, to]` of the path, merged; [runs]: the generator's runs. */
    class Result(val spans: Map<String, List<Pair<Long, Long>>>, val runs: List<Pair<Long, Int>>, val refused: List<String>)

    fun run(
        originMillis: Long,
        fromMillis: Long,
        toMillis: Long,
        /** (instant, mode) — the first at [fromMillis]; the modes at the chip as the app reveals them (1 or 2). */
        modes: List<Pair<Long, Int>>,
        /** The instants of the user's actions on a device: "user action" put at the chip, each at its instant. */
        actions: List<Long> = emptyList(),
        generate: (chipMillis: Long, mode: Int) -> Script,
    ): Result {
        require(modes.isNotEmpty() && modes[0].first == fromMillis) { "the modes start where the path does" }
        fun x(ms: Long) = Rational.of(ms - originMillis, 1000)
        fun ms(r: Rational) = originMillis + (r * Rational.of(1000)).floor()
        val x0 = x(fromMillis)
        val x1 = x(toMillis)
        val transitions = ArrayList<Pair<Rational, String>>()
        var last = modes[0].second
        for ((at, m) in modes.drop(1)) {
            if (m == last || at <= fromMillis || at >= toMillis) continue
            transitions += x(at) to m.toString()
            last = m
        }
        val runs = ArrayList<Pair<Long, Int>>()
        val gen = object : Generating {
            // "user action" → "exhausting the eyes", which no break has: the break is not at the action's own point.
            override val rules = if (actions.isEmpty()) RuleSet(emptyList()) else ruleSetOf(BREAKS.map { "${ScriptOfPlan.USER_ACTION} -> no $it" })
            override val problems: List<Pair<OptProblem, Rational>> = emptyList()
            override val constraints: List<Constraint> = emptyList()
            override val window: Rational = Rational.of(3600)
            override val q: Double = 1.0
            override fun margin(): Rational? = null
            // "user action" is what the breaks' own instruction reads, not an edit of what the generator plans on.
            override fun kindsRead(): Set<String> = BREAKS + ScriptOfPlan.BEFORE_BED
            override fun constraintEvents(state: LineState, c: Rational, until: Pos?): List<Event> = emptyList()
            override fun firstEdits(state: LineState, c: Rational): List<List<Op>> = emptyList()
            override fun run(state: LineState, chip: Rational, known: ModeKnowledge): Pair<Script, RunStats> {
                val at = ms(chip)
                val mode = known.currentMode().toInt()
                runs += at to mode
                return generate(at, mode) to RunStats()
            }
            override fun stages(state: LineState, chip: Rational, known: ModeKnowledge, previous: Script?): Sequence<Pair<Script, RunStats>> =
                sequenceOf(run(state, chip, known))
        }
        val acted = actions.filter { it in (fromMillis + 1) until toMillis }.map { at ->
            UserEdit(x(at) - x0, listOf(Op.put(ScriptOfPlan.USER_ACTION, Region.of(Interval.of(Pos(x(at)), Pos(x(at)), true, true)))))
        }
        val sim = Simulation(LineState.empty(), gen, Chip(listOf(Rational.ZERO to x0, (x1 - x0) to x1)), ModeTimeline(x0, modes[0].second.toString(), transitions), acted)
        sim.run(x1 - x0)
        val spans = LinkedHashMap<String, List<Pair<Long, Long>>>()
        for (kind in sim.state.line.kinds()) {
            val on = sim.state.line.presence(kind).on(Pos(x0), Pos(x1)).intervals.map { ms(it.lo.x) to ms(it.hi.x) }.filter { it.second > it.first }
            if (on.isNotEmpty()) spans[kind] = on
        }
        return Result(spans, runs, sim.log.refused.map { (t, source, why) -> "${ms(x0 + t)} $source: $why" })
    }
}
