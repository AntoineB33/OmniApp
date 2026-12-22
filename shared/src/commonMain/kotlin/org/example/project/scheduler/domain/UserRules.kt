package org.example.project.scheduler.domain

import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.model.CategoryKind
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.ruleline.Claim
import org.example.project.scheduler.ruleline.Interval
import org.example.project.scheduler.ruleline.IntervalSet
import org.example.project.scheduler.ruleline.Pos
import org.example.project.scheduler.ruleline.Rational
import org.example.project.scheduler.ruleline.TimedError
import org.example.project.scheduler.ruleline.TimedItem
import org.example.project.scheduler.ruleline.TimedRules
import org.example.project.scheduler.ruleline.evaluateTimed
import org.example.project.scheduler.ruleline.lineOf
import org.example.project.scheduler.ruleline.parseFormal
import org.example.project.scheduler.ruleline.refusal
import org.example.project.scheduler.ruleline.showKind
import org.example.project.scheduler.state.SchedulerState

/**
 * **The user's rules** (`docs/scheduler/scheduler_requirements.md` R25–R49, R53–R61, R64, R66, R71;
 * `default_scheduler_rules.md`'s `given: TreeRules, rules`; user 2026-12-07: *"Any rule in syntax"*).
 *
 * `consequences.md` C32: the default rules stay on their fast hand-written engine ([BreakMachine], the fill), and the
 * rules the user writes run on the formal one (`ruleline/Timed.kt`), unoptimized. This is the one bridge between the
 * two:
 *
 * - [check]: a set the app takes, or why it refuses it. Refused: one that does not parse, one naming an element the
 *   app cannot place (neither a task's title nor a period kind), and one no line satisfies (R71, [refusal]). R71 allows
 *   refusing some possible sets too.
 * - [outputs]: before a plan, the rules are read against the line as the planner sees it — the user's blocks (their
 *   edits, kept as claims: R96), the periods, the chip and its mode — and what they require is handed to the planner in
 *   the forms it already reads: a period of a kind for "K", a "no B" period for `no "B"` (the same one a removal
 *   leaves), a pre-placed block for a task they require. They are the generated script's: never stored, laid again at
 *   every plan.
 *
 * Positions are seconds from the chip (C23: where 0 is is not defined, so the chip is as good a 0 as any).
 */
object UserRules {
    /** The names `docs/scheduler/` gives the elements whose kind the app spells otherwise. */
    private val SPEC_TO_KIND: Map<String, String> =
        mapOf(
            "20s break" to PeriodKinds.BREAK_20S,
            "5min break" to PeriodKinds.BREAK_5MIN,
            "15min break" to PeriodKinds.BREAK_15MIN,
            "1h before bed" to PeriodKinds.BEFORE_BED,
            "not on computer" to PeriodKinds.NOT_ON_A_COMPUTER,
            "not on phone" to PeriodKinds.NOT_ON_A_PHONE,
        )
    private val KIND_TO_SPEC: Map<String, String> = SPEC_TO_KIND.entries.associate { (k, v) -> v to k }

    /** The element type a period of [kind] is in the rules. */
    fun elementOfKind(kind: String): String = KIND_TO_SPEC[kind] ?: kind

    /** The period kind the element [element] is, or null when it is none. */
    fun kindOfElement(state: SchedulerState, element: String): String? {
        val kind = SPEC_TO_KIND[element] ?: element
        return kind.takeIf { it in state.allPeriodKinds }
    }

    /**
     * The tasks the element [element] is: every task of that title; where no task has it, every task carrying the
     * category of that name (user 2026-12-09, walked: *"a scheduler rule about the tasks of category A"*) — a category
     * is the "or" of its tasks, as `given: N, element types` says of a set of element types.
     */
    fun tasksOfElement(state: SchedulerState, element: String): List<TaskId> {
        state.titleToTaskIds[element]?.takeIf { it.isNotEmpty() }?.let { return it }
        val category = state.categories.firstOrNull { it.title == element && it.kind == CategoryKind.TaskId } ?: return emptyList()
        // A task with sub-tasks is not laid itself (only a leaf is): the leaves come first, for what the rules place.
        return state.tasks.values.filter { category.id in it.categoryIds }
            .sortedWith(compareBy({ !SchedulerDomain.isLeafTask(state, it.id) }, { it.id.value })).map { it.id }
    }

    /**
     * The task id categories [state]'s rules name between quotation marks, each with that name — what the line the rules
     * read carries besides the tasks' titles. Empty without rules, so an account that never wrote one pays nothing.
     */
    fun categoryElements(state: SchedulerState): List<Pair<CategoryId, String>> {
        val text = state.userRules
        if (text.isBlank()) return emptyList()
        return state.categories.filter { it.kind == CategoryKind.TaskId && "\"${it.title}\"" in text }.map { it.id to it.title }
    }

    private fun parse(state: SchedulerState, text: String): TimedRules = parseFormal(text)

    private val PERCENT_100: Rational = Rational.of(100)

    /**
     * R71: null when the app takes [text] for [state]'s rules, else why it refuses it. The message is what the notice
     * tells the user.
     */
    fun check(state: SchedulerState, text: String, nowMillis: Long? = null): String? {
        if (text.isBlank()) return null
        // The totals of time ([TimeTotals], `docs/user-rules.md`): the app's lines, read before the formal ones.
        val totals =
            try {
                TimeTotals.totalsOf(text, kotlinx.datetime.TimeZone.currentSystemDefault())
            } catch (e: IllegalArgumentException) {
                return "These rules are refused: ${e.message}"
            }
        // A total added that can no longer be met is refused (R: "a set of rules that is impossible to satisfy is
        // refused"); one already in the rules that time made impossible is not: the plan gives it all it can.
        if (nowMillis != null) {
            val kept = state.userRules.lines().map { it.trim() }.toSet()
            for (t in totals) {
                if (t.line.trim() in kept) continue
                val most = TimeTotals.mostReachable(state.copy(userRules = text), t, nowMillis) ?: continue
                return "These rules are refused: at most ${TimeTotals.formatDuration(most)} of ${t.elements.joinToString(" or ")} " +
                    "can still be had before its end, not ${TimeTotals.formatDuration(t.amountMillis)}."
            }
        }
        // The goals ([UserGoals], `docs/user-rules.md` § *Goals*): their own line, read by the score.
        val goals =
            try {
                UserGoals.goalsOf(text)
            } catch (e: IllegalArgumentException) {
                return "These rules are refused: ${e.message}"
            }
        val formal = UserGoals.withoutGoals(TimeTotals.withoutTotals(text))
        val rules =
            try {
                if (formal.isBlank()) null else parse(state, formal)
            } catch (e: TimedError) {
                return "These rules are refused: ${e.message}"
            } catch (e: IllegalArgumentException) {
                return "These rules are refused: ${e.message}"
            }
        val unknown =
            (rules?.rules.orEmpty().flatMap { it.places() }.map { it.first } + totals.flatMap { it.elements } + goals.goals.flatMap { it.elements }).distinct()
                .filter { kindOfElement(state, it) == null && tasksOfElement(state, it).isEmpty() }
        if (unknown.isNotEmpty()) {
            return "These rules are refused: the app cannot place ${unknown.joinToString(", ") { showKind(it) }}. " +
                "An element is a task's title, a category of tasks or a kind of period (add the kind in a period's edit window first)."
        }
        if (rules == null) return null
        // A task's block has a percentage ([TaskPanel.presence]). R71 (*"Some possible sets of rules are refused too"*): a
        // period is over the whole width of the line or not there, so a rule placing one at another percentage is refused,
        // not laid as a whole period it does not ask for.
        val partial = rules.rules.flatMap { it.places() }.filter { it.second != PERCENT_100 && kindOfElement(state, it.first) != null }.map { it.first }.distinct()
        if (partial.isNotEmpty()) {
            return "These rules are refused: the app places a kind of period at 100 % or not at all, and they place " +
                partial.joinToString(", ") { showKind(it) } + " at another percentage."
        }
        val why =
            try {
                refusal(rules)
            } catch (e: IllegalArgumentException) {
                e.message ?: "the rules cannot be evaluated"
            }
        return why?.let { "These rules are refused: $it." }
    }

    /** What the user's rules require ahead of the chip, in the planner's forms. */
    data class Outputs(
        val periods: List<RestrictivePeriod> = emptyList(),
        val blocks: List<PlanBlock> = emptyList(),
    ) {
        val isEmpty: Boolean get() = periods.isEmpty() && blocks.isEmpty()
    }

    /**
     * The line as the rules read it: an element and its span, in milliseconds. [present] false: the element is absent
     * there (`no "B"`, a removal's period), which only a user's edit states. [presence]: its percentage, a fraction.
     */
    data class Item(
        val element: String, val startMillis: Long, val endMillis: Long, val usersEdit: Boolean, val present: Boolean = true,
        val presence: Double = 1.0,
    )

    /** [Item.presence] as the rules read it: a percentage, to the hundredth. */
    private fun percentOf(presence: Double): Rational = Rational.of(kotlin.math.round(presence * 10_000).toLong(), 100L)

    private data class Key(val text: String, val items: List<Item>, val nowMillis: Long, val untilMillis: Long, val mode: Int)

    /** The last few answers: the fill and the break machine ask for the same line in turn. */
    private var recent: List<Pair<Key, Outputs>> = emptyList()

    private fun seconds(millis: Long, nowMillis: Long): Pos = Pos(Rational.of(millis - nowMillis, 1000L))

    private fun millis(p: Pos, nowMillis: Long, cap: Long): Long =
        when {
            p.x == Rational.INF -> cap
            p.x == Rational.NEG_INF -> nowMillis
            else -> (nowMillis + p.x.num * 1000L / p.x.den).coerceIn(nowMillis, cap)
        }

    /**
     * What [state]'s rules require on [nowMillis, untilMillis], read on [items] (the line: the user's blocks and the
     * periods), with the chip in mode [mode]. Empty when the account has no rules — every account that never wrote
     * one pays a blank check — or when the engine fails on this line (logged; the plan goes on without them).
     */
    fun outputs(state: SchedulerState, items: List<Item>, nowMillis: Long, untilMillis: Long, mode: Int): Outputs {
        val text = state.userRules
        if (text.isBlank() || untilMillis <= nowMillis) return Outputs()
        val key = Key(text, items, nowMillis, untilMillis, mode)
        recent.firstOrNull { it.first == key }?.let { return it.second }
        val out =
            try {
                val formal = UserGoals.withoutGoals(TimeTotals.withoutTotals(text))
                // The totals of time are the plan's constraints, kept by the search itself ([TimeTotals.quantitiesOf]).
                if (formal.isBlank()) Outputs() else evaluate(state, parse(state, formal), items, nowMillis, untilMillis, mode)
            } catch (e: IllegalArgumentException) {
                org.example.project.scheduler.platform.Diagnostics.log("user rules: not evaluated on this line: ${e.message}")
                Outputs()
            } catch (e: IllegalStateException) {
                org.example.project.scheduler.platform.Diagnostics.log("user rules: not evaluated on this line: ${e.message}")
                Outputs()
            }
        recent = (listOf(key to out) + recent).take(4)
        return out
    }

    /**
     * R96 (*"If a result cannot be computed in reasonable time, the edit is refused and a pop-up tells the user that
     * something is wrong with the rules"*): false when [state]'s rules, read on [items], take longer than [within] to
     * give what they require on [nowMillis, untilMillis]. True when they answer in time, and when they fail otherwise
     * (that failure is [outputs]' to log, not a cost). An answer found in time is kept for the fill that follows.
     */
    fun computesWithin(state: SchedulerState, items: List<Item>, nowMillis: Long, untilMillis: Long, mode: Int, within: kotlin.time.Duration): Boolean {
        val text = state.userRules
        if (text.isBlank() || untilMillis <= nowMillis) return true
        val key = Key(text, items, nowMillis, untilMillis, mode)
        if (recent.any { it.first == key }) return true
        val formal = UserGoals.withoutGoals(TimeTotals.withoutTotals(text))
        if (formal.isBlank()) return true
        return try {
            val out = evaluate(state, parse(state, formal), items, nowMillis, untilMillis, mode, within)
            recent = (listOf(key to out) + recent).take(4)
            true
        } catch (e: org.example.project.scheduler.ruleline.TimedTooSlow) {
            org.example.project.scheduler.platform.Diagnostics.log("user rules: ${e.message}: the edit is refused (R96)")
            false
        } catch (e: IllegalArgumentException) {
            true
        } catch (e: IllegalStateException) {
            true
        }
    }

    private fun evaluate(
        state: SchedulerState, rules: TimedRules, items: List<Item>, nowMillis: Long, untilMillis: Long, mode: Int,
        within: kotlin.time.Duration? = null,
    ): Outputs {
        // R44: a reserved task is on the line only where the rules require it, or where the user put it: the runs a plan laid
        // of it are no reason for anything, itself included (the pass that reads them would otherwise find its rule met).
        val reservedTasks = rules.restricted.keys.filterTo(HashSet()) { kindOfElement(state, it) == null }
        val items = if (reservedTasks.isEmpty()) items else items.filter { it.usersEdit || it.element !in reservedTasks }
        val line =
            lineOf(items.filter { it.present }.map { TimedItem(it.element, seconds(it.startMillis, nowMillis), seconds(it.endMillis, nowMillis), percentOf(it.presence)) })
        // R96: the user's edits win over what the rules would place — each is a claim the rules give way to.
        val claims =
            items.filter { it.usersEdit }.groupBy { Triple(it.element, it.present, it.presence) }.map { (key, spans) ->
                Claim(
                    key.first,
                    IntervalSet.of(spans.mapNotNull { Interval.make(seconds(it.startMillis, nowMillis), seconds(it.endMillis, nowMillis), true, false) }),
                    if (key.second) percentOf(key.third) else null,
                )
            }
        val res = evaluateTimed(rules, line, claims, Pos.ZERO, seconds(untilMillis, nowMillis), mode.toString(), within)
        val periods = ArrayList<RestrictivePeriod>()
        val blocks = ArrayList<PlanBlock>()
        // What the closure rules added (a rule written with no position, `"A" → "B" or "C"`: the requirements' own
        // form) is on the result's line only, never in `placed` — until 2026-12-10 such a rule required nothing here.
        val closed =
            res.line.flatMap { (kind, byValue) ->
                byValue.mapNotNull { (value, where) ->
                    val scheduled = res.placed.filter { it.kind == kind && it.value == value }.fold(IntervalSet.EMPTY) { a, p -> a or p.where }
                    val added = where - (line[kind]?.get(value) ?: IntervalSet.EMPTY) - scheduled
                    if (value.sign == 0 || added.isEmpty) null else org.example.project.scheduler.ruleline.Placed("closure", kind, value, added)
                }
            }
        for (placed in res.placed + closed + res.absent) {
            val spans =
                placed.where.intervals.mapNotNull { iv ->
                    val a = millis(iv.lo, nowMillis, untilMillis)
                    val b = millis(iv.hi, nowMillis, untilMillis)
                    if (b > a) a to b else null
                }
            if (spans.isEmpty()) continue
            val kind = kindOfElement(state, placed.kind)
            val tasks = tasksOfElement(state, placed.kind)
            if (placed.value.sign == 0) {
                // `no "B"`: the same period a removal leaves (`calendar_requirements.md`), refusing B alone.
                val refusals = if (kind != null) listOf(PeriodKinds.noPeriodKind(kind)) else tasks.map(PeriodKinds::noTaskKind)
                for (k in refusals) for ((a, b) in spans) periods += RestrictivePeriod(a, b, k, "no ${placed.kind}")
            } else if (kind != null) {
                for ((a, b) in spans) periods += RestrictivePeriod(a, b, kind, placed.kind)
            } else if (tasks.isNotEmpty()) {
                val presence = (placed.value.num.toDouble() / placed.value.den / 100.0).coerceIn(0.0, 1.0)
                for ((a, b) in spans) blocks += PlanBlock(tasks.first(), a, b, presence)
            }
        }
        // R44: *"'reserved: E' means the generated script places E only where the right side of a rule requires it"*. A
        // task is otherwise the plan's to lay wherever it may run, so a reserved one is refused everywhere the rules do not
        // require it — the same period a removal leaves, "no B" — and laid where they do (the blocks above). A reserved
        // period kind needs nothing: the plan lays a period only where a rule or the user does.
        for (reserved in rules.restricted.keys) {
            if (kindOfElement(state, reserved) != null) continue
            // Where the rules require it, whether or not the line read already holds it there (a block is laid only where
            // it is missing; the plan a pass reads may hold the rule's own run already).
            val required =
                (res.placed + closed).filter { it.kind == reserved && it.value.sign != 0 }.flatMap { p ->
                    p.where.intervals.mapNotNull { iv ->
                        val a = millis(iv.lo, nowMillis, untilMillis)
                        val b = millis(iv.hi, nowMillis, untilMillis)
                        if (b > a) org.example.project.scheduler.model.TaskTimeRange(a, b) else null
                    }
                }
            for (task in tasksOfElement(state, reserved)) {
                for (free in SchedulerDomain.subtractRegions(listOf(org.example.project.scheduler.model.TaskTimeRange(nowMillis, untilMillis)), SchedulerDomain.mergeOccupied(required))) {
                    if (free.endEpochMillis > free.startEpochMillis) {
                        periods += RestrictivePeriod(free.startEpochMillis, free.endEpochMillis, PeriodKinds.noTaskKind(task), "reserved \"$reserved\"")
                    }
                }
            }
        }
        if (res.contradictions.isNotEmpty()) {
            org.example.project.scheduler.platform.Diagnostics.log(
                "user rules: ${res.contradictions.size} contradiction(s) on this line, first: " +
                    res.contradictions.first().let { "(${it.label}) ${showKind(it.kind)} on ${it.where}" },
            )
        }
        return Outputs(periods, blocks)
    }
}
