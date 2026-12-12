package org.example.project

import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AWAY
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.ScriptOfPlan
import org.example.project.scheduler.domain.ScriptShadow
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.SchedulerState
import java.util.TreeMap
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Stage 2 of the generated script (ADR 0018 § *the generated script*): **the app's scripts, executed by the line
 * engine's interpreter ([ScriptShadow]), make the breaks the app's own code makes** on the same path of the devices.
 *
 * The app's answer is the break machine stepped along the path as the engine's runtime steps it ([BreakMachine.advance],
 * [BreakMachine.switchMode], the HOLD policy): the breaks it starts are what the line holds. The scripts run along the
 * same path with the modes the app reveals at the chip ([BreakMachine.effectiveMode]); a rerun a script asks for is
 * answered by the app's generator at that instant ([ScriptOfPlan.build] over the breaks the app plans around from the
 * machine the line is in, [BreakMachine.predictExpected]).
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

    private fun app(firstMode: Int, switches: List<Pair<Long, Int>>, end: Long, chains: List<DynamicPeriods.Span>, at0: Long): App {
        var s = anchoredMachine(at0, specs, firstMode)
        val events = ArrayList<BreakMachine.Event>()
        val modes = arrayListOf(at0 to BreakMachine.effectiveMode(s))
        val states = TreeMap<Long, BreakMachine.State>().also { it[at0] = s }
        var t = at0
        var i = 0
        while (t < end) {
            val nextSwitch = switches.getOrNull(i)?.first ?: Long.MAX_VALUE
            val nextEvent = BreakMachine.nextEventMillis(s, chains, specs) ?: Long.MAX_VALUE
            val next = minOf(nextSwitch, maxOf(nextEvent, t + 1), end)
            s = BreakMachine.advance(s, next, chains, specs, events)
            if (next == nextSwitch) {
                s = BreakMachine.switchMode(s, switches[i].second, chains, specs, events)
                i++
            }
            t = next
            states[t] = s
            val m = BreakMachine.effectiveMode(s)
            if (m != modes.last().second) modes += t to m
        }
        val taken = events.filterIsInstance<BreakMachine.Event.Started>()
            .groupBy { kindOfLabel.getValue(it.label) }
            .mapValues { (_, v) -> merged(v.map { it.startMillis to minOf(it.endMillis, end) }.filter { it.second > it.first }) }
        return App(taken, modes) { at ->
            val e = states.floorEntry(at)
            BreakMachine.advance(e.value, at, chains, specs)
        }
    }

    private fun merged(spans: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        for (s in spans.sortedBy { it.first }) {
            val last = out.lastOrNull()
            if (last != null && s.first <= last.second) out[out.size - 1] = last.first to maxOf(last.second, s.second) else out += s
        }
        return out
    }

    /** The app's generator at [at] in [mode]: the script of the breaks it plans around from the machine the line is in. */
    private fun generator(app: App, chains: List<DynamicPeriods.Span>, origin: Long) = { at: Long, mode: Int ->
        val machine = app.machineAt(at)
        val horizon = at + 6 * 60 * MIN
        val breaks = BreakMachine.predictExpected(machine, horizon, chains, specs).map {
            TaskPanel("side/0/${it.startMillis}", null, it.label, it.coveredFromMillis, it.coveredUntilMillis, screenBreak = true, periodKind = DynamicPeriods.breakKind(it.label))
        }
        val all = breaks + ScriptOfPlan.heldBreaks(machine, chains, specs, at, breaks)
        ScriptOfPlan.build(SchedulerState.empty(), at, mode, horizon, all, refillDueMillis = at, originMillis = origin)
    }

    private fun compare(firstMode: Int, switches: List<Pair<Long, Int>>, end: Long, chains: List<DynamicPeriods.Span> = emptyList(), start: Long = this.start, origin: Long = this.origin): String? {
        val app = app(firstMode, switches, end, chains, start)
        val shadow = ScriptShadow.run(origin, start, end, app.modes, generator(app, chains, origin))
        val diffs = ArrayList<String>()
        for (kind in kindOfLabel.values) {
            val want = app.taken[kind].orEmpty()
            val got = shadow.spans[kind].orEmpty()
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
    fun a_5min_break_due_at_a_screen_is_held_at_the_line_and_taken_where_the_line_leaves() {
        assertEquals(null, compare(MODE_AT_SCREEN, listOf(start + 90 * MIN to MODE_AWAY), start + 120 * MIN))
    }

    @Test
    fun a_20s_break_due_with_every_device_locked_is_held_and_taken_where_the_lock_ends() {
        assertEquals(null, compare(MODE_AT_SCREEN, listOf(start + 30 * MIN to MODE_AWAY, start + 50 * MIN to MODE_AT_SCREEN), start + 70 * MIN))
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
            compare(first, switches, end)?.let { failures += it }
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
        val at = BreakMachine.chainsOf(first.periods).firstOrNull { it.startMillis <= wall && wall < it.endMillis }?.endMillis ?: wall
        val from = at - at.mod(1000L) + 1000
        val end = from + hours * 3_600_000
        val accountSpecs = SchedulerDomain.dynamicPeriodSpecs(state.screenBreaks.ifEmpty { SchedulerDomain.DEFAULT_SCREEN_BREAKS })
        require(accountSpecs == specs) { "the account's breaks are not the default ones: ${accountSpecs.map { it.label }}" }
        val chains = BreakMachine.chainsOf(SchedulerDomain.breakEnvironment(state, from, end, tz).periods)
        val switches = chains.filter { it.endMillis > from && it.startMillis < end }.flatMap { c ->
            listOf(maxOf(c.startMillis, from + 1000) to MODE_AWAY, minOf(c.endMillis, end - 1000) to MODE_AT_SCREEN)
        }.map { (it.first - it.first.mod(1000L)) to it.second }
        println("nights (h after the start): " + chains.filter { it.endMillis > from && it.startMillis < end }
            .joinToString { "%.1f..%.1f".format((it.startMillis - from) / 3.6e6, (it.endMillis - from) / 3.6e6) })
        val origin = ScriptOfPlan.originOf(from, tz)
        assertEquals(null, compare(MODE_AT_SCREEN, switches, end, chains, from, origin))
    }
}
