package org.example.project.spec

import kotlin.random.Random
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.ChipMode
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.spec.EyesRulesOracle.Kind
import org.example.project.spec.EyesRulesOracle.Span

/**
 * Accounts drawn at random — tasks that need the eyes ("S…") and tasks that do not ("W…"), with what the user placed and the rules they wrote —, each
 * planned through the reducer and drawn as the calendar does ([DrawnLine]), then held against `docs/scheduler/`: the default rules by
 * [EyesRulesOracle], the user's by their own words here. Same seed, same account.
 */
internal class RandomAccounts(val family: Family) {
    enum class Family {
        /** No rules of their own; blocks and periods the user placed, two modes. */
        NoRules,

        /** Rules that refuse a task after or before another one, or a long break: read on the plan. */
        Refusing,

        /** Rules that ask for a task or a period in, before or after what the user placed. */
        Asking,

        /** A rule that asks for a task because of a break. */
        AskingOfABreak,
    }

    private val day = 86_400_000L
    private val hour = 3_600_000L
    private val min = 60_000L
    private val t0 = 1_900_800_000_000L / day * day
    private val refusable = PeriodKinds.BREAK_KINDS + PeriodKinds.BEFORE_BED
    private val length = if (family == Family.NoRules) 2 * day else 30 * hour

    /** What a rule asks around the stretches of its left side: from one of their ends, a stretch of theirs; [at] null: along them. */
    private class Around(val end: Char, val from: Int, val to: Int) {
        val text get() = " on [$end ${sign(from)}, $end ${sign(to)}]"
        private fun sign(m: Int) = if (m < 0) "- ${-m}min" else "+ ${m}min"

        fun of(s: Span): Span = (if (end == 'l') s.start else s.end).let { Span(it + from * 60_000L, it + to * 60_000L) }
    }

    /** `"[left]" → [what]`, along the left side or [around] it. [task]: the one asked for, null where [what] is of a period. */
    private class Ask(val left: String, val what: String, val around: Around?, val task: String?) {
        val text get() = "- \"$left\" → $what${around?.text.orEmpty()}"

        fun on(s: Span): Span = around?.of(s) ?: s
    }

    private class Account(
        var state: SchedulerState, val now: Long, val mode: Int, val atOnce: Boolean, val said: String,
        val refusals: List<Ask> = emptyList(), val asks: List<Ask> = emptyList(), val gyms: List<Span> = emptyList(),
        /** The kinds of break and the hour before bed each task may not be in. */
        val notIn: Map<String, List<String>> = emptyMap(),
    )

    class Verdict(val seed: Long, val account: String, val wrong: List<String>, val unsettled: Boolean, val atOnce: Boolean, val planMillis: Long, val dump: String) {
        override fun toString() = "seed $seed ${if (atOnce) "at once" else "searched"}${if (unsettled) " (did not settle)" else ""}: $account\n${wrong.joinToString("\n") { "  $it" }}"
    }

    private fun r(s: SchedulerState, i: SchedulerIntent) = SchedulerReducer.reduce(s, i)

    private fun empty() = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)

    /** [account] as it is drawn: null for one whose rules are refused. */
    private fun account(seed: Long, atOnceOnly: Boolean): Account? {
        val rnd = Random(seed)
        return when (family) {
            Family.NoRules -> withoutRules(rnd, atOnceOnly)
            Family.Refusing -> refusing(rnd, atOnceOnly)
            Family.Asking -> asking(rnd, atOnceOnly)
            Family.AskingOfABreak -> askingOfABreak(rnd, atOnceOnly)
        }
    }

    private fun withoutRules(rnd: Random, atOnceOnly: Boolean): Account {
        var s = empty()
        val nOn = rnd.nextInt(0, 4); val nOff = rnd.nextInt(1, 4)
        val said = StringBuilder()
        val ids = ArrayList<TaskId>()
        for (k in 0 until nOn + nOff) {
            val on = k < nOn
            val title = (if (on) "S" else "W") + k
            val cell = s.lists[s.rootListId]!!.cellIds.last()
            s = r(s, SchedulerIntent.SetCellTitle(cell, title))
            val id = s.cells.getValue(cell).taskId!!
            ids += id
            val m = listOf(0, 1, 3, 5, 10, 20, 45, 60, 90).random(rnd)
            s = r(s, SchedulerIntent.SetTaskMinimumTime(id, m))
            if (!on) s = r(s, SchedulerIntent.SetTaskResilience(id, PeriodKinds.NO_SCREEN, 1.0))
            val out = if (!on && rnd.nextInt(3) == 0) refusable.filter { rnd.nextInt(2) == 0 } else emptyList()
            for (kind in out) s = r(s, SchedulerIntent.SetTaskResilience(id, kind, 0.0))
            if (rnd.nextInt(2) == 0) { val w = listOf(0.3, 2.0, 5.0).random(rnd); s = r(s, SchedulerIntent.SetPriorityWeight(cell, 0, w)); said.append(" $title*$w") }
            said.append(" $title(${m}min${out.joinToString("") { ", not in " + it }})")
        }
        val now = t0 + rnd.nextInt(24 * 60) * min + rnd.nextInt(60_000)
        if (rnd.nextInt(2) == 0) repeat(rnd.nextInt(1, 3)) {
            val at = now + rnd.nextLong(-30 * min, 36 * hour); val len = listOf(5, 20, 45, 120, 300).random(rnd) * min
            if (rnd.nextInt(2) == 0) {
                val id = ids.random(rnd)
                s = r(s, SchedulerIntent.AddTaskPanel(id, s.tasks[id]!!.title, at, at + len, PanelPins(existence = true)))
                said.append(" [block ${s.tasks[id]!!.title} ${DrawnLine.clock(at)} ${len / min}min]")
            } else {
                val kind = listOf(PeriodKinds.NO_SCREEN, PeriodKinds.INACTIVITY, PeriodKinds.LOOKING_AWAY, PeriodKinds.NO_BREAK).random(rnd)
                s = r(s, SchedulerIntent.AddRestrictivePeriod(kind, at, at + len))
                said.append(" [$kind ${DrawnLine.clock(at)} ${len / min}min]")
            }
        }
        val mode = if (rnd.nextInt(4) == 0) ChipMode.RESTING else DynamicPeriods.MODE_AT_SCREEN
        return Account(s, now, mode, rnd.nextInt(3) > 0 || atOnceOnly, said.toString())
    }

    private class Tasks(var state: SchedulerState, val titles: List<String>, val notIn: Map<String, List<String>>, val said: String)

    private fun tasks(rnd: Random, nOn: Int, nOff: Int): Tasks {
        var s = empty()
        val said = StringBuilder(); val titles = ArrayList<String>(); val notIn = HashMap<String, List<String>>()
        for (k in 0 until nOn + nOff) {
            val on = k < nOn
            val title = (if (on) "S" else "W") + k
            titles += title
            val cell = s.lists[s.rootListId]!!.cellIds.last()
            s = r(s, SchedulerIntent.SetCellTitle(cell, title))
            val id = s.cells.getValue(cell).taskId!!
            val m = listOf(0, 1, 5, 10, 20, 45).random(rnd)
            s = r(s, SchedulerIntent.SetTaskMinimumTime(id, m))
            if (!on) s = r(s, SchedulerIntent.SetTaskResilience(id, PeriodKinds.NO_SCREEN, 1.0))
            val out = if (!on && rnd.nextInt(4) == 0) refusable.filter { rnd.nextInt(2) == 0 } else emptyList()
            for (kind in out) s = r(s, SchedulerIntent.SetTaskResilience(id, kind, 0.0))
            notIn[title] = out
            said.append(" $title(${m}min${out.joinToString("") { ", not in " + it }})")
        }
        return Tasks(s, titles, notIn, said.toString())
    }

    private fun Tasks.with(rules: List<String>): SchedulerState? = r(state, SchedulerIntent.SetUserRules(rules.joinToString("\n"))).takeIf { it.categoryRuleError == null }

    private fun refusing(rnd: Random, atOnceOnly: Boolean): Account? {
        val nOn = rnd.nextInt(1, 3); val nOff = rnd.nextInt(1, 3)
        val t = tasks(rnd, nOn, nOff)
        val lefts = t.titles + listOf("5min break", "15min break")
        val refusals = (0 until rnd.nextInt(1, 4)).map {
            val left = lefts.random(rnd); val no = t.titles.random(rnd); val after = rnd.nextInt(3) > 0; val minutes = listOf(5, 10, 20, 30, 60).random(rnd)
            Ask(left, "no \"$no\"", if (after) Around('r', 0, minutes) else Around('l', -minutes, 0), no)
        }.distinctBy { it.text }
        val more = if (rnd.nextInt(4) == 0) listOf("- \"${t.titles.random(rnd)}\" → \"no screen\" on [r, r + ${listOf(10, 20, 40).random(rnd)}min]") else emptyList()
        val rules = refusals.map { it.text } + more
        val s = t.with(rules) ?: return null
        val now = t0 + rnd.nextInt(24 * 60) * min + rnd.nextInt(60_000)
        return Account(s, now, DynamicPeriods.MODE_AT_SCREEN, rnd.nextInt(3) > 0 || atOnceOnly, t.said + " | " + rules.joinToString(" ; "), refusals, notIn = t.notIn)
    }

    private fun around(rnd: Random): Around {
        val a = listOf(0, 0, 10, 30, 60).random(rnd); val b = a + listOf(2, 10, 20, 45, 90).random(rnd)
        return when (rnd.nextInt(3)) { 0 -> Around('l', a, b); 1 -> Around('r', a, b); else -> Around('l', -b, -a) }
    }

    private fun asking(rnd: Random, atOnceOnly: Boolean): Account? {
        val t = tasks(rnd, rnd.nextInt(1, 3), rnd.nextInt(0, 3))
        val now = t0 + rnd.nextInt(24 * 60) * min + rnd.nextInt(60_000)
        t.state = r(r(t.state, SchedulerIntent.AddPeriodKind("gym")), SchedulerIntent.AddPeriodKind("quiet"))
        val gyms = ArrayList<Span>()
        repeat(rnd.nextInt(1, 4)) {
            val at = now + rnd.nextLong(-hour, 26 * hour); val s = Span(at, at + listOf(3, 20, 60, 90).random(rnd) * min)
            if (gyms.none { it.start - 5 * min < s.end && s.start < it.end + 5 * min }) gyms += s
        }
        for (g in gyms) t.state = r(t.state, SchedulerIntent.AddRestrictivePeriod("gym", g.start, g.end))
        val asks = (0 until rnd.nextInt(1, 3)).map {
            val where = if (rnd.nextInt(4) == 0) null else around(rnd)
            if (rnd.nextInt(3) > 0) { val task = t.titles.random(rnd); Ask("gym", "\"$task\"", where, task) }
            else Ask("gym", listOf("no \"no screen\"", "\"no break\"", "no \"5min break\"", "no \"1h before bed\"", "\"quiet\"", "\"inactivity\"").random(rnd), where, null)
        }.distinctBy { it.text }
        // (two that ask for different things of one time are another matter)
        val spans = asks.map { a -> gyms.map { a.on(it) } }
        if (spans.indices.any { i -> spans.indices.any { j -> i < j && spans[i].any { a -> spans[j].any { b -> a.start < b.end && b.start < a.end } } } }) return null
        if (asks.indices.any { i -> asks[i].around != null && spans[i].any { a -> gyms.any { a.start < it.end && it.start < a.end } } }) return null
        val s = t.with(asks.map { it.text }) ?: return null
        return Account(
            s, now, DynamicPeriods.MODE_AT_SCREEN, rnd.nextInt(3) > 0 || atOnceOnly,
            t.said + gyms.joinToString("") { " [gym ${DrawnLine.clock(it.start)} ${it.length / min}min]" } + " | " + asks.joinToString(" ; ") { it.text }, asks = asks, gyms = gyms, notIn = t.notIn,
        )
    }

    private fun askingOfABreak(rnd: Random, atOnceOnly: Boolean): Account? {
        val t = tasks(rnd, rnd.nextInt(1, 3), rnd.nextInt(0, 3))
        val now = t0 + rnd.nextInt(24 * 60) * min + rnd.nextInt(60_000)
        val left = listOf(Kind.B5, Kind.B15).random(rnd).label
        val task = t.titles.random(rnd)
        val around = if (rnd.nextInt(4) == 0) null else { val m = listOf(1, 5, 10, 15).random(rnd); if (rnd.nextInt(3) == 0) Around('l', -m, 0) else Around('r', 0, m) }
        val ask = Ask(left, "\"$task\"", around, task)
        val s = t.with(listOf(ask.text)) ?: return null
        return Account(s, now, DynamicPeriods.MODE_AT_SCREEN, rnd.nextInt(3) > 0 || atOnceOnly, t.said + " | " + ask.text, asks = listOf(ask), notIn = t.notIn)
    }

    private fun plan(a: Account, record: FrozenScreenBreaks?): SchedulerState {
        SchedulerReducer.frozenScreenBreaks = { record }
        SchedulerReducer.scheduleHorizonEndMillis = { it + length }
        SchedulerReducer.tpMode = { a.mode }
        try { return r(a.state, SchedulerIntent.RefreshSchedule(a.now, horizonCapMillis = a.now + length, instant = a.atOnce)) } finally { SchedulerReducer.releaseEngineSeams() }
    }

    /** The account of [seed], planned and judged. Null: its rules are refused, or ask for contrary things. */
    fun verdict(seed: Long, atOnceOnly: Boolean = false, dump: Boolean = false): Verdict? {
        val a = account(seed, atOnceOnly) ?: return null
        val until = a.now + length
        val env = SchedulerDomain.breakEnvironment(a.state, a.now, until, TimeZone.UTC, a.mode)
        val record = SchedulerDomain.stepScreenBreaks(a.state.screenBreaks, null, a.now, env.periods, a.mode).record
        val log = java.io.ByteArrayOutputStream(); val stdout = System.out
        System.setOut(java.io.PrintStream(log))
        val started = System.nanoTime()
        val planned = try { plan(a, record) } finally { System.setOut(stdout) }
        val took = (System.nanoTime() - started) / 1_000_000
        val line = DrawnLine.of(planned, a.now, until, TimeZone.UTC, record)
        val runs = planned.panels.filter { it.taskId != null && !it.isRestrictivePeriod && it.endEpochMillis > a.now }.groupBy { planned.tasks.getValue(it.taskId!!).title }
            .mapValues { (_, l) -> EyesRulesOracle.merge(l.map { Span(it.startEpochMillis, it.endEpochMillis) }) }
        fun of(name: String): List<Span> = when (name) {
            Kind.B5.label -> EyesRulesOracle.merge(line.breaks5)
            Kind.B15.label -> EyesRulesOracle.merge(line.breaks15)
            "gym" -> a.gyms
            else -> runs[name].orEmpty()
        }
        val ruled = ruled(a, line, ::of)
        val violations = line.check(ruled).filter { a.refusals.isEmpty() || "inactivity where" !in it.rule }
        val wrong = violations.groupBy { it.rule }.map { (rule, l) -> "${l.size} × $rule, first at ${DrawnLine.clock(l.first().at)}" } + against(a, line, until, ::of)
        val text = if (wrong.isEmpty() && !dump) "" else (violations.firstOrNull()?.at ?: a.now).let { line.dump(it - 2 * hour, it + hour) }
        return Verdict(seed, "now ${DrawnLine.clock(a.now)}${if (a.mode == DynamicPeriods.MODE_AT_SCREEN) "" else " locked"}:${a.said}", wrong, "did not settle" in log.toString(), a.atOnce, took, text)
    }

    /** What keeps the breaks out for what [a]'s rules ask, of the line drawn. */
    private fun ruled(a: Account, line: DrawnLine, of: (String) -> List<Span>): DrawnLine.Ruled {
        val refused = ArrayList<Pair<String, Span>>(); val eyes = ArrayList<Span>(); val notFrom = ArrayList<Pair<Kind, Span>>(); val apart = ArrayList<EyesRulesOracle.Apart>(); val keeps = ArrayList<EyesRulesOracle.Apart>()
        val all = Kind.entries.map { it.label } + "1h before bed"
        fun refuse(labels: List<String>, on: Span) = labels.forEach { refused += it to on }
        for (ask in a.asks) {
            val turnedAway =
                when {
                    ask.task == null -> when (ask.what) {
                        "no \"no screen\"", "\"no break\"" -> all
                        "no \"5min break\"" -> listOf(Kind.B5.label)
                        "no \"1h before bed\"" -> listOf("1h before bed")
                        else -> emptyList()
                    }
                    ask.task.startsWith("S") -> all
                    else -> Kind.entries.filter { k -> a.notIn.getValue(ask.task).any { it == breakKind(k) } }.map { it.label } + (if (PeriodKinds.BEFORE_BED in a.notIn.getValue(ask.task)) listOf("1h before bed") else emptyList())
                }
            for (s in of(ask.left)) {
                // (`consequences.md`: a generated script can't correct what is on the left of the now line)
                val on = ask.on(s).let { Span(maxOf(it.start, a.now), it.end) }
                if (ask.what == "no \"no screen\"" || ask.what == "\"no break\"") eyes += on
                // (what a break asks around it keeps others out once it is there: [EyesRulesOracle.Line.keeps])
                if (ask.left == "gym" || ask.around == null && ask.task == null) refuse(turnedAway, on) else refuse(turnedAway.filter { it == "1h before bed" }, on)
            }
            // A break that asks for a task around it cannot begin where that one could not be: in a night or the hour before one, behind the chip, where a
            // break that came before is.
            val kind = Kind.entries.firstOrNull { it.label == ask.left } ?: continue
            val around = ask.around ?: continue
            val (from, to) = around.of(Span(0L, kind.length)).let { it.start to it.end }
            fun notIn(o: Span) { Span(o.start - to + 1, o.end - from).let { if (it.length > 0) notFrom += kind to it } }
            val task = ask.task ?: ""
            for (o in line.sleeps) notIn(o)
            if (task.startsWith("S") || PeriodKinds.BEFORE_BED in a.notIn.getValue(task)) for (o in line.beforeBeds) notIn(o)
            notIn(Span(a.now - 2 * day, a.now))
            Kind.entries.filterTo(HashSet()) { it.label in turnedAway }.let { apart += EyesRulesOracle.Apart(kind, it, from, to); keeps += EyesRulesOracle.Apart(kind, it, from, to) }
        }
        return DrawnLine.Ruled(refused, eyes, apart, keeps, notFrom)
    }

    private fun breakKind(kind: Kind) = when (kind) { Kind.B20 -> PeriodKinds.BREAK_20S; Kind.B5 -> PeriodKinds.BREAK_5MIN; Kind.B15 -> PeriodKinds.BREAK_15MIN }

    /** What [a]'s rules say that is not so on the calendar. */
    private fun against(a: Account, line: DrawnLine, until: Long, of: (String) -> List<Span>): List<String> {
        val out = ArrayList<String>()
        fun ck(s: Span) = DrawnLine.clock(s.start) + ".." + DrawnLine.clock(s.end)
        for (rule in a.refusals) for (s in of(rule.left)) {
            val on = rule.on(s)
            if (on.start < a.now || on.end > until - 2 * hour) continue
            of(rule.task!!).firstOrNull { it.start < on.end - EyesRulesOracle.TOLERANCE && it.end > on.start + EyesRulesOracle.TOLERANCE }?.let { out += "${rule.text}: ${rule.task} at ${ck(it)}, ${rule.left} at ${ck(s)}" }
        }
        for (ask in a.asks) for (s in of(ask.left)) {
            val on = ask.on(s).let { Span(maxOf(it.start, a.now), it.end) }
            if (on.length <= 0 || on.end > until - 2 * hour) continue
            if (ask.task != null) {
                // (a night stays: *"the placement of "sleep" has a higher priority than the constraints"*)
                EyesRulesOracle.minus(listOf(on), of(ask.task) + line.sleeps).firstOrNull { it.length > EyesRulesOracle.TOLERANCE }?.let { out += "${ask.text}: nobody or another at ${ck(it)}, ${ask.left} at ${ck(s)}" }
                line.tasks.firstOrNull { it.title != ask.task && it.span.start < on.end - EyesRulesOracle.TOLERANCE && it.span.end > on.start + EyesRulesOracle.TOLERANCE }
                    ?.let { out += "${ask.text}: ${it.title} at ${ck(it.span)}, ${ask.left} at ${ck(s)}" }
            } else if (ask.what == "\"quiet\"" || ask.what == "\"inactivity\"") {
                line.tasks.firstOrNull { it.span.start < on.end - EyesRulesOracle.TOLERANCE && it.span.end > on.start + EyesRulesOracle.TOLERANCE }?.let { out += "${ask.text}: ${it.title} at ${ck(it.span)}" }
            }
        }
        return out.take(4)
    }
}
