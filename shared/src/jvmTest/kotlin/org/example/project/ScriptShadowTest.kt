package org.example.project

import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AWAY
import org.example.project.scheduler.domain.EyeBreaks
import org.example.project.scheduler.domain.GeneratedScript
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.ScriptOfPlan
import org.example.project.scheduler.domain.ScriptShadow
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.ruleline.Event
import org.example.project.scheduler.ruleline.RerunAction
import org.example.project.scheduler.ruleline.Script
import org.example.project.scheduler.state.SchedulerState
import java.util.TreeMap
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Stage 2 of the generated script (ADR 0018 § *the generated script*): **the app's scripts, executed by the line
 * engine's interpreter ([ScriptShadow]), make the breaks the app's own code makes** on the same path of the devices.
 *
 * The app's answer is the break machine stepped along the path as the engine's runtime steps it; a rerun a script asks for
 * is answered by the app's generator at that instant ([ScriptOfPlan.scriptOf]). No break is where the chip is locked (the modes
 * on by default): one due there, or stopped by it, is at the return, where the script asks for a run. A "user action" in a break
 * starts it again right of it, which the scripts say themselves (ADR 0018's stage F, 2026-12-22).
 */
class ScriptShadowTest {
    private val SEC = 1_000L
    private val MIN = 60_000L
    private val specs = SchedulerDomain.dynamicPeriodSpecs(SchedulerDomain.DEFAULT_SCREEN_BREAKS)
    private val origin = 1_765_400_000_000L
    private val start = origin + 8 * 60 * MIN

    private val kindOfLabel = mapOf(
        DynamicPeriods.LABEL_20S to ScriptOfPlan.BREAK_20S,
        DynamicPeriods.LABEL_5MIN to ScriptOfPlan.BREAK_5MIN,
        DynamicPeriods.LABEL_15MIN to ScriptOfPlan.BREAK_15MIN,
    )

    /** The app along a path of the devices' modes: the breaks it starts, the modes it reveals, the machine at each instant. */
    private class App(val taken: Map<String, List<Pair<Long, Long>>>, val modes: List<Pair<Long, Int>>, val machineAt: (Long) -> BreakMachine.State)

    private fun app(firstMode: Int, switches: List<Pair<Long, Int>>, end: Long, around: EyeBreaks.Around, at0: Long, actions: List<Long> = emptyList()): App {
        var s = anchoredMachine(at0, specs, firstMode)
        val events = ArrayList<BreakMachine.Event>()
        val modes = arrayListOf(at0 to s.baseMode)
        val states = TreeMap<Long, BreakMachine.State>().also { it[at0] = s }
        var t = at0
        var i = 0
        var j = 0
        while (t < end) {
            val nextSwitch = switches.getOrNull(i)?.first ?: Long.MAX_VALUE
            val nextAction = actions.getOrNull(j) ?: Long.MAX_VALUE
            val nextEvent = BreakMachine.nextEventMillis(s, around, specs) ?: Long.MAX_VALUE
            val next = minOf(nextSwitch, maxOf(nextEvent, t + 1), minOf(nextAction, end))
            s = BreakMachine.advance(s, next, around, specs, events)
            if (next == nextAction) {
                s = BreakMachine.act(s, next, around, specs, events)
                j++
            }
            if (next == nextSwitch) {
                s = BreakMachine.switchMode(s, switches[i].second, events)
                i++
            }
            t = next
            states[t] = s
            if (s.baseMode != modes.last().second) modes += t to s.baseMode
        }
        // (a break an action or a lock cut was on the line up to it)
        val cuts = events.filterIsInstance<BreakMachine.Event.Cut>().associate { (it.label to it.startMillis) to it.atMillis }
        val taken = events.filterIsInstance<BreakMachine.Event.Started>()
            .groupBy { kindOfLabel.getValue(it.label) }
            .mapValues { (_, v) -> merged(v.map { it.startMillis to minOf(cuts[it.label to it.startMillis] ?: it.endMillis, end) }.filter { it.second > it.first }) }
        return App(taken, modes) { at ->
            val e = states.floorEntry(at)
            BreakMachine.advance(e.value, at, around, specs)
        }
    }

    private fun merged(spans: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        for (s in spans.sortedBy { it.first }) {
            val last = out.lastOrNull()
            // (it starts again a millisecond after the action, which is a point)
            if (last != null && s.first <= last.second + 1) out[out.size - 1] = last.first to maxOf(last.second, s.second) else out += s
        }
        return out
    }

    /** The app's generator at [at] in [mode]: the script of the breaks it plans around from the machine the line is in. */
    private fun generator(app: App, around: EyeBreaks.Around, origin: Long) = { at: Long, mode: Int ->
        val machine = app.machineAt(at)
        val horizon = at + 6 * 60 * MIN
        val breaks = BreakMachine.predict(machine, horizon, around, specs).map {
            TaskPanel("side/0/${it.startMillis}", null, it.label, it.startMillis, it.endMillis, screenBreak = true, periodKind = DynamicPeriods.breakKind(it.label))
        }
        val state = SchedulerState.empty().copy(screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS, panels = breaks)
        val script = ScriptOfPlan.published(
            state, GeneratedScript.By.Big, at, mode, signature = 0, plannedFromMillis = at, untilMillis = horizon,
            nextRunAtMillis = at + SchedulerDomain.nextRunAfterMillis(horizon - at, q = 0.25), runGoesOn = false,
        ).copy(originMillis = origin)
        ScriptOfPlan.scriptOf(state.copy(script = script.copy(waiting = listOf(ScriptOfPlan.askingAt(at + SchedulerDomain.nextRunAfterMillis(horizon - at, q = 0.25), origin)) + ScriptOfPlan.standing(state))), at)
    }

    private fun compare(
        firstMode: Int, switches: List<Pair<Long, Int>>, end: Long, around: EyeBreaks.Around = EyeBreaks.Around(), start: Long = this.start, origin: Long = this.origin,
        actions: List<Long> = emptyList(), inLocks: Boolean = true,
    ): String? {
        val app = app(firstMode, switches, end, around, start, actions)
        val shadow = ScriptShadow.run(origin, start, end, app.modes, actions, generator(app, around, origin))
        val diffs = ArrayList<String>()
        // A script made at a lock says what comes at the return, and nobody asks for another as the lock goes on: which breaks begin in it is
        // the machine's to say alone.
        fun List<Pair<Long, Long>>.told() = if (inLocks) this else filter { (a, _) -> app.modes.last { it.first <= a + 50 }.second != MODE_AWAY }
        for (kind in kindOfLabel.values) {
            val want = app.taken[kind].orEmpty().told()
            val got = merged(shadow.spans[kind].orEmpty()).told()
            // (the script's (a, b] against the machine's [a, b), each to the millisecond: equal within a step of the chip)
            val same = want.size == got.size && want.zip(got).all { (w, g) -> kotlin.math.abs(w.first - g.first) <= 50 && kotlin.math.abs(w.second - g.second) <= 50 }
            if (!same) diffs += "$kind: app ${want.map { fmt(it, start) }} script ${got.map { fmt(it, start) }}"
        }
        if (diffs.isEmpty()) return null
        return "path from mode $firstMode, switches ${switches.map { "${(it.first - start) / 1000}s→${it.second}" }}:\n  " + diffs.joinToString("\n  ") +
            "\n  modes ${app.modes.map { "${(it.first - start) / 1000}s:${it.second}" }}\n  runs ${shadow.runs.size}, refused ${shadow.refused.take(3)}"
    }

    private fun fmt(s: Pair<Long, Long>, start: Long) = "[%.1f, %.1f)min".format((s.first - start) / 60_000.0, (s.second - start) / 60_000.0)

    @Test
    fun the_breaks_fall_where_the_rules_place_them_at_a_screen() {
        assertEquals(null, compare(MODE_AT_SCREEN, listOf(start + 90 * MIN to MODE_AWAY), start + 120 * MIN))
    }

    @Test
    fun a_break_due_in_a_lock_is_taken_in_it() {
        for (lock in listOf(55 to 66, 61 to 70)) {
            val modes = listOf(start + lock.first * MIN to MODE_AWAY, start + lock.second * MIN to MODE_AT_SCREEN)
            assertEquals(null, compare(MODE_AT_SCREEN, modes, start + 90 * MIN))
            assertEquals(
                60L to 65L,
                app(MODE_AT_SCREEN, modes, start + 90 * MIN, EyeBreaks.Around(), start).taken.getValue(ScriptOfPlan.BREAK_5MIN).first().let { (a, b) -> (a - start) / MIN to (b - start) / MIN },
            )
        }
    }

    @Test
    fun a_break_due_in_a_mode_that_refuses_it_comes_after_it() {
        val refusing = org.example.project.scheduler.domain.ChipMode.INTENSIVE
        val lock = listOf(start + 55 * MIN to refusing, start + 65 * MIN to MODE_AT_SCREEN)
        assertEquals(null, compare(MODE_AT_SCREEN, lock, start + 90 * MIN))
        assertEquals(start + 65 * MIN, app(MODE_AT_SCREEN, lock, start + 90 * MIN, EyeBreaks.Around(), start).taken.getValue(ScriptOfPlan.BREAK_5MIN).first().first / SEC * SEC)
        // A break the mode finds the chip in ends there, and is asked again whole.
        val inside = listOf(start + 61 * MIN to refusing, start + 70 * MIN to MODE_AT_SCREEN)
        assertEquals(null, compare(MODE_AT_SCREEN, inside, start + 90 * MIN))
        assertEquals(
            listOf(60L to 61L, 70L to 75L),
            app(MODE_AT_SCREEN, inside, start + 90 * MIN, EyeBreaks.Around(), start).taken.getValue(ScriptOfPlan.BREAK_5MIN).map { (a, b) -> (a - start) / MIN to (b - start) / MIN },
        )
    }

    @Test
    fun an_action_in_a_break_starts_it_again_by_the_script_s_own_instruction() {
        // docs/scheduler/consequences.md (until 2026-12-27): "that rule places it again at the first position it can take right of the action:
        // (now, now + 5min] for a 5min break. This happens at each action".
        val first = app(MODE_AT_SCREEN, emptyList(), start + 70 * MIN, EyeBreaks.Around(), start).taken.getValue(ScriptOfPlan.BREAK_5MIN).first().first
        val actions = listOf(first + 60 * SEC, first + 100 * SEC, first + 5 * MIN)
        assertEquals(null, compare(MODE_AT_SCREEN, emptyList(), start + 100 * MIN, actions = actions))
        // The script says it by itself: run with a generator that answers no rerun, the break still starts again.
        val app = app(MODE_AT_SCREEN, emptyList(), start + 100 * MIN, EyeBreaks.Around(), start, actions)
        val alone = Script.of(
            generator(app, EyeBreaks.Around(), origin)(start, MODE_AT_SCREEN).events
                .map { Event(it.trigger, it.actions.filter { a -> a !is RerunAction }) }.filter { it.actions.isNotEmpty() },
        )
        val shadow = ScriptShadow.run(origin, start, first + 12 * MIN, app.modes, actions) { _, _ -> alone }
        assertEquals(1, shadow.runs.size, "the run at the start, and no other")
        assertEquals(listOf(first to first + 10 * MIN), merged(shadow.spans.getValue(ScriptOfPlan.BREAK_5MIN)), "pushed on by each action, five whole minutes from the last")
    }

    @Test
    fun the_scripts_make_the_app_s_breaks_where_the_user_acts_at_random_instants() {
        val rnd = Random(20261222)
        val failures = ArrayList<String>()
        repeat(6) {
            val end = start + 3 * 60 * MIN
            // Runs of actions, some of them through a break.
            val actions = sortedSetOf<Long>()
            repeat(8) {
                var t = start + rnd.nextLong(1, end - start - 10 * MIN) / SEC * SEC
                repeat(rnd.nextInt(1, 30)) { actions += t; t += rnd.nextLong(2, 40) * SEC }
            }
            compare(MODE_AT_SCREEN, emptyList(), end, actions = actions.filter { it < end })?.let { failures += it }
        }
        assertEquals(0, failures.size, failures.take(3).joinToString("\n\n"))
    }

    @Test
    fun the_scripts_make_the_app_s_breaks_on_random_paths_of_the_devices() {
        val rnd = Random(20261212)
        val failures = ArrayList<String>()
        repeat(8) {
            val end = start + 4 * 60 * MIN
            val switches = ArrayList<Pair<Long, Int>>()
            var t = start
            var m = if (rnd.nextBoolean()) MODE_AT_SCREEN else MODE_AWAY
            val first = m
            while (true) {
                t += (rnd.nextInt(2, 50) * MIN) + rnd.nextInt(0, 60) * SEC
                if (t >= end) break
                m = if (m == MODE_AT_SCREEN) MODE_AWAY else MODE_AT_SCREEN
                switches += t to m
            }
            compare(first, switches, end, inLocks = false)?.let { failures += it }
        }
        assertEquals(0, failures.size, failures.take(4).joinToString("\n\n"))
    }

    /**
     * On a COPY of a release DB (`OMNIAPP_SHADOW_DB`, skipped otherwise): the account's own nights ahead (its "no screen"
     * periods, every device locked through them), at a screen between them, over `OMNIAPP_SHADOW_HOURS` (30 by default).
     */
    @Test
    fun the_scripts_make_the_app_s_breaks_over_the_nights_of_a_real_account() {
        val path = System.getenv("OMNIAPP_SHADOW_DB") ?: return
        require(!path.replace('\\', '/').contains(".omniapp-release/")) { "a copy, never the live DB" }
        val payload = java.sql.DriverManager.getConnection("jdbc:sqlite:" + java.io.File(path).absolutePath).use { c ->
            c.createStatement().executeQuery("SELECT payload FROM app_state").use { r -> r.next(); r.getString(1) }
        }
        val state = org.example.project.scheduler.persistence.SchedulerStateCodec.decode(payload)!!
        val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
        val hours = (System.getenv("OMNIAPP_SHADOW_HOURS") ?: "30").toLong()
        val wall = System.currentTimeMillis()
        val first = SchedulerDomain.breakEnvironment(state, wall, wall + (hours + 24) * 3_600_000, tz)
        val at = BreakMachine.aroundOf(first.periods).sleeps.firstOrNull { it.startMillis <= wall && wall < it.endMillis }?.endMillis ?: wall
        val from = at - at.mod(1000L) + 1000
        val end = from + hours * 3_600_000
        val accountSpecs = SchedulerDomain.dynamicPeriodSpecs(state.screenBreaks.ifEmpty { SchedulerDomain.DEFAULT_SCREEN_BREAKS })
        require(accountSpecs == specs) { "the account's breaks are not the default ones: ${accountSpecs.map { it.label }}" }
        val around = BreakMachine.aroundOf(SchedulerDomain.breakEnvironment(state, from, end, tz).periods)
        val switches = around.sleeps.filter { it.endMillis > from && it.startMillis < end }.flatMap { c ->
            listOf(maxOf(c.startMillis, from + 1000) to MODE_AWAY, minOf(c.endMillis, end - 1000) to MODE_AT_SCREEN)
        }.map { (it.first - it.first.mod(1000L)) to it.second }
        println("nights (h after the start): " + around.sleeps.filter { it.endMillis > from && it.startMillis < end }
            .joinToString { "%.1f..%.1f".format((it.startMillis - from) / 3.6e6, (it.endMillis - from) / 3.6e6) })
        val origin = ScriptOfPlan.originOf(from, tz)
        assertEquals(null, compare(MODE_AT_SCREEN, switches, end, around, from, origin))
    }
}
