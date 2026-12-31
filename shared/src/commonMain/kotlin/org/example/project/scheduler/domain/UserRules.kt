package org.example.project.scheduler.domain

import org.example.project.scheduler.model.CategoryKind
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.ruleline.And
import org.example.project.scheduler.ruleline.Atom
import org.example.project.scheduler.ruleline.Formula
import org.example.project.scheduler.ruleline.Claim
import org.example.project.scheduler.ruleline.Interval
import org.example.project.scheduler.ruleline.IntervalSet
import org.example.project.scheduler.ruleline.Asked
import org.example.project.scheduler.ruleline.Not
import org.example.project.scheduler.ruleline.Or
import org.example.project.scheduler.ruleline.Places
import org.example.project.scheduler.ruleline.Planned
import org.example.project.scheduler.ruleline.Pos
import org.example.project.scheduler.ruleline.PosExpr
import org.example.project.scheduler.ruleline.ROr
import org.example.project.scheduler.ruleline.Rational
import org.example.project.scheduler.ruleline.Ref
import org.example.project.scheduler.ruleline.Rhs
import org.example.project.scheduler.ruleline.TimedError
import org.example.project.scheduler.ruleline.TimedItem
import org.example.project.scheduler.ruleline.TimedLine
import org.example.project.scheduler.ruleline.TimedPlace
import org.example.project.scheduler.ruleline.TimedRule
import org.example.project.scheduler.ruleline.TimedResult
import org.example.project.scheduler.ruleline.TimedRules
import org.example.project.scheduler.ruleline.TimedTooSlow
import org.example.project.scheduler.ruleline.conflicting
import org.example.project.scheduler.ruleline.RulesWork
import org.example.project.scheduler.ruleline.askedKinds
import org.example.project.scheduler.ruleline.atOnePosition
import org.example.project.scheduler.ruleline.endsRead
import org.example.project.scheduler.ruleline.evaluateTimed
import org.example.project.scheduler.ruleline.lineOf
import org.example.project.scheduler.ruleline.onePositionRules
import org.example.project.scheduler.ruleline.operandsOf
import org.example.project.scheduler.ruleline.parseFormal
import org.example.project.scheduler.ruleline.placedKinds
import org.example.project.scheduler.ruleline.refusal
import org.example.project.scheduler.ruleline.showKind
import org.example.project.scheduler.ruleline.standing
import org.example.project.scheduler.ruleline.straightQuotes
import org.example.project.scheduler.state.SchedulerState

/**
 * **The user's rules** (`docs/scheduler/scheduler requirements.md` R25–R49, R53–R61, R64, R66, R71;
 * `default constraints and optimization goals.md`'s `given: TreeRules, rules`; user 2026-12-07: *"Any rule in syntax"*).
 *
 * The default rules stay on their fast hand-written engine ([BreakMachine], the fill), and the
 * rules the user writes run on the formal one (`ruleline/Timed.kt`), unoptimized. This is the one bridge between the
 * two:
 *
 * - [check]: a set the app takes, or why it refuses it. Refused: one that does not parse, one naming an element the
 *   app cannot place (neither a task's title nor a period kind), and one no line satisfies (R71, [refusal]). R71 allows
 *   refusing some possible sets too.
 * - [outputs]: before a plan, the rules are read against the line as the planner sees it — the user's blocks (their
 *   edits, kept as claims: R96), the periods, the chip and its mode, the runs the plan made — and what they require is
 *   handed to the planner in the forms it already reads: a period of a kind for "K", a "no B" period for `no "B"` (the
 *   same one a removal leaves), and, for a task they require, that nobody else may run there ([OnlyTasks]) — who runs
 *   and when stays the score's to choose. They are the generated script's: never stored, laid again at every plan.
 *
 * **A name on the line** ([NamedTasks]): a task is there where it is, and where what is under it is (`docs/general/default
 * behaviors.md`: *"P needs at least one of its children, and T needs one of its parents"*). So a rule naming a task that has
 * sub-tasks reads their runs, and what it asks of it is asked of them: only a leaf is ever laid.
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
            // (as the default constraints name them since 2026-12-27: what is shown; those above are still read)
            "eye rest and moving" to PeriodKinds.BREAK_5MIN,
            "relaxing without screen" to PeriodKinds.BEFORE_BED,
            "not on computer" to PeriodKinds.NOT_ON_A_COMPUTER,
            "not on phone" to PeriodKinds.NOT_ON_A_PHONE,
        )
    private val KIND_TO_SPEC: Map<String, String> = SPEC_TO_KIND.entries.associate { (k, v) -> v to k }

    /** The element type a period of [kind] is in the rules. */
    fun elementOfKind(kind: String): String = KIND_TO_SPEC[kind] ?: kind

    /** What a list calls a period of [kind]: the element as `docs/scheduler/` names it. */
    fun shownName(kind: String): String = if (kind == PeriodKinds.INACTIVITY) "no task" else elementOfKind(kind)

    /** The period kind the element [element] is, or null when it is none. */
    fun kindOfElement(state: SchedulerState, element: String): String? {
        val kind = SPEC_TO_KIND[element] ?: element
        return kind.takeIf { it in state.allPeriodKinds }
    }

    /**
     * The tasks the element [element] is: every task of that title; where no task has it, every task carrying the
     * category of that name (user 2026-12-09, walked: *"a scheduler rule about the tasks of category A"*) — a category
     * is the "or" of its tasks, as `given: N, element types` says of a set of element types.
     *
     * **"task"** is every task (*"Default categories on a task T: … "task""*, `default constraints and optimization goals.md`),
     * whichever of them the user has put in a category of that name.
     */
    fun tasksOfElement(state: SchedulerState, element: String): List<TaskId> {
        state.titleToTaskIds[element]?.takeIf { it.isNotEmpty() }?.let { return it }
        if (element == ANY_TASK) return leavesFirst(state, state.tasks.values)
        val category = state.categories.firstOrNull { it.title == element && it.kind == CategoryKind.TaskId }
            ?: state.categories.firstOrNull { SchedulerDomain.isLightEyeStrain(element) && SchedulerDomain.isLightEyeStrain(it.title) && it.kind == CategoryKind.TaskId }
            ?: return emptyList()
        // A task with sub-tasks is not laid itself (only a leaf is): the leaves come first, for what the rules place.
        return leavesFirst(state, state.tasks.values.filter { category.id in it.categoryIds })
    }

    private fun leavesFirst(state: SchedulerState, tasks: Collection<Task>): List<TaskId> =
        tasks.sortedWith(compareBy({ !SchedulerDomain.isLeafTask(state, it.id) }, { it.id.value })).map { it.id }

    /** The category every task has by default. */
    private const val ANY_TASK = "task"

    private val QUOTED = Regex("\"([^\"\\n]+)\"")

    /** The names [text] says between quotation marks. */
    private fun namesIn(text: String): Set<String> = QUOTED.findAll(text).mapTo(LinkedHashSet()) { it.groupValues[1] }

    /**
     * [text] in the names of the app's line. `docs/scheduler/`'s **"exhausting the eyes"** is there wherever its period is
     * not ([PeriodKinds.NO_SCREEN], the app's name for `no "exhausting the eyes"`): `task A >0% → "exhausting the eyes"` is
     * `"A" → no "no screen"`. And in those of now, for a rule written with those of before ([FORMER_NAMES]).
     */
    private fun spelled(text: String): String {
        var plain = straightQuotes(text)
        for ((old, name) in FORMER_NAMES) if ("\"$old\"" in plain) plain = plain.replace("\"$old\"", "\"$name\"")
        for (eyes in EYES) {
            if ("\"$eyes\"" !in plain) continue
            plain = plain
                .replace(Regex("\\bno\\s+\"$eyes\"|\"$eyes\"\\s*0\\s*%"), "\"${PeriodKinds.NO_SCREEN}\"")
                .replace(Regex("\"$eyes\"(\\s*(100\\s*%|>\\s*0\\s*%))?"), "(no \"${PeriodKinds.NO_SCREEN}\")")
        }
        return plain
    }

    /** What the default constraints renamed on 2026-12-27; the 15min break went into the one there is. */
    private val FORMER_NAMES = listOf("5min break" to "eye rest and moving", "15min break" to "eye rest and moving", "away from screen and moving" to "eye rest and moving", "1h before bed" to "relaxing without screen")

    /** What the user's documents call it: "exhausting the eyes", then "intensive screen tasks", and "high eye-strain" since 2026-12-27; and *""eye-strain" ↔ "high eye-strain" or "light eye-strain""* (2026-12-30). */
    private val EYES = listOf("exhausting the eyes", "intensive screen tasks", "high eye-strain", "eye-strain")

    /** The modes the devices report, as a rule names them: one of the account is unlocked, or none is. */
    private const val UNLOCKED = "1"
    private const val LOCKED = "rest"
    private val DEVICES = listOf(UNLOCKED, LOCKED)

    /** What `default constraints and optimization goals.md` puts where a device of the account is unlocked. */
    private val DEVICE_ELEMENTS = listOf("computer", "phone", PeriodKinds.SCREEN_ON)

    /** What a rule may call a mode: those, and the user's own ([LineMode]). (Being in a break is none: a rule names the break.) */
    private val MODE_NAMES: Map<String, String> =
        LineMode.entries.associate { it.title to it.title } + LineModes.FORMER_TITLES.mapValues { (_, mode) -> mode.title } +
            mapOf("unlocked so not resting" to LineMode.IntensiveWhenScreenOn.title, UNLOCKED to UNLOCKED, LOCKED to LOCKED, "${ChipMode.RESTING}" to LOCKED)

    /** The modes [rules] name. */
    private fun modesNamed(rules: TimedRules): List<String> = rules.modeRules.mapNotNull { it.mode }.map { MODE_NAMES[it] ?: it }.distinct()

    /** Of the modes [rules] name, those at a chip in [mode] with the user's [on], the one switched on last at the end. */
    private fun modesAt(rules: TimedRules, mode: Int, on: List<LineMode>): List<String> =
        (listOf(if (ChipMode.locked(mode)) LOCKED else UNLOCKED) + on.map { it.title }).filter(modesNamed(rules)::contains)

    private fun modeText(mode: String): String = if (mode == UNLOCKED) mode else showKind(mode)

    /** Where the chip is in the mode at hand, as an element (no name of a rule's can be written so). */
    private const val IN_MODE = "\n"

    /**
     * [rules] with the mode rules of [modes] as rules about every position where the chip is in them ([IN_MODE]). *"A 'mode rule'
     * is the same as an element rule, but can add or remove elements only at the position of the chip"*: a plan is what the
     * chip finds where it comes, so it is made as if the mode lasted, and again when it changes (*"if 1 mode transition
     * happened, then run the generator again"*) — each position is as the mode the chip was in there says.
     */
    private fun inModes(rules: TimedRules, modes: List<String>, without: Set<TimedRule> = emptySet()): TimedRules {
        if (rules.modeRules.isEmpty()) return rules
        val read = rules.rules.mapNotNull { r ->
            val mode = r.mode
            when {
                mode == null -> r
                MODE_NAMES[mode] in modes && r !in without -> r.copy(base = And(listOf(Atom(IN_MODE), r.base)), mode = null)
                else -> null
            }
        }
        return TimedRules(read, rules.durations, rules.restricted, rules.goals, rules.start, rules.given, rules.percent, rules.kept)
    }

    /** Why no line satisfies [rules] with the chip in the modes they were read in ([inModes]); null: one does. */
    private fun refusedIn(state: SchedulerState, rules: TimedRules, names: Set<String>): String? =
        refusal(withTreeRules(rules, NamedTasks(state, rules, names)), IN_THE_MODE)

    private val IN_THE_MODE = listOf(TimedItem(IN_MODE, Pos.ZERO, Pos.INF, Rational.of(100)))

    /** Why [rules] are refused — no line satisfying them was found ([refusal]) —, for the user: those of them, and what the tree says of their tasks, that cannot hold together. Null: one does. */
    private fun conflictIn(state: SchedulerState, rules: TimedRules, names: Set<String>, always: List<TimedItem>): String? {
        val all = withTreeRules(rules, NamedTasks(state, rules, names))
        fun why(some: TimedRules): String? =
            try {
                refusal(some, always)
            } catch (e: IllegalArgumentException) {
                e.message ?: "the rules cannot be evaluated"
            }
        val why = why(all) ?: return null
        val between = conflicting(all) { why(it) != null }.map { if (it.text.isEmpty()) "(the task tree) ${it.label}" else "- ${it.text}" }.distinct()
        return when (between.size) {
            0 -> why
            1 -> "The app finds no line on which this rule holds:\n${between.single()}"
            else -> "The app finds no line on which these rules hold together:\n${between.joinToString("\n")}"
        }
    }

    private class Together(val formal: String, val modes: List<String>, val tasks: Any, val cells: Any, val rules: TimedRules)

    private var together: Together? = null

    /**
     * The rules [formal] at a chip in [modes], the one switched on last at the end. Where what two of the user's modes ask cannot
     * both be, the one switched on last is, and of the others what it leaves possible ([LineModes.atChip]).
     */
    private fun rulesIn(state: SchedulerState, formal: String, modes: List<String>): TimedRules {
        val written = parse(formal)
        val own = modes - DEVICES
        if (own.size < 2) return inModes(written, modes)
        together?.takeIf { it.formal == formal && it.modes == modes && it.tasks === state.tasks && it.cells === state.cells }?.let { return it.rules }
        val names = namesIn(formal)
        val without = LinkedHashSet<TimedRule>()
        if (refusedIn(state, inModes(written, modes), names) != null) {
            without += written.modeRules.filter { MODE_NAMES[it.mode] in own }
            for (mode in own.asReversed()) for (r in written.modeRules) {
                if (MODE_NAMES[r.mode] == mode && refusedIn(state, inModes(written, modes, without - r), names) == null) without -= r
            }
        }
        return inModes(written, modes, without).also { together = Together(formal, modes, state.tasks, state.cells, it) }
    }

    /** Whether a rule reads the mode at the chip. */
    fun readTheMode(state: SchedulerState): Boolean =
        readTheLine(state) && runCatching { parse(formalOf(state.userRules)) }.getOrNull()?.modeRules?.isNotEmpty() == true

    /** The part of the rules the formal engine reads: neither the totals of time ([TimeTotals]) nor the goals ([UserGoals], [WindowGoals]). */
    private fun formalOf(text: String): String =
        formal?.takeIf { it.first == text }?.second ?: spelled(UserGoals.withoutGoals(WindowGoals.withoutGoals(TimeTotals.withoutTotals(text)))).also { formal = text to it }

    private var formal: Pair<String, String>? = null

    private var parsed: Pair<String, TimedRules>? = null

    /** What only `docs/scheduler/default constraints and optimization goals.md` says, and defines at its head: no word of the syntax the user writes in. */
    private val DEFAULT_RULES_WORDS = Regex("""\b(allowed|ignoring|in\s+turn)\b""")

    private fun parse(formal: String): TimedRules =
        parsed?.takeIf { it.first == formal }?.second ?: run {
            val said = formal.lines().joinToString("\n") { it.substringBefore("//").replace(QUOTED, "\"\"") }
            DEFAULT_RULES_WORDS.find(said)?.let { word ->
                val line = formal.lines()[said.take(word.range.first).count { it == '\n' }].trim()
                throw TimedError("${showKind(word.value)} is no word of the rules you write, in this line:\n$line")
            }
            parseFormal(formal).also { parsed = formal to it }
        }

    private val PERCENT_100: Rational = Rational.of(100)

    /** " because of" the rules of [rules] that are [so], each on its line, for a refusal to say where it goes wrong; nothing where none is. */
    private fun ruleThat(rules: TimedRules?, so: (TimedRule) -> Boolean): String =
        rules?.rules.orEmpty().filter(so).map { "- ${it.text}" }.distinct().take(3).let { if (it.isEmpty()) "" else " because of\n${it.joinToString("\n")}\n" }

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
        val windowGoals =
            try {
                WindowGoals.goalsOf(text)
            } catch (e: IllegalArgumentException) {
                return "These rules are refused: ${e.message}"
            }
        WindowGoals.unknownElements(state, windowGoals).firstOrNull()?.let { name ->
            val period = kindOfElement(state, name) != null || state.allPeriodKinds.any { PeriodKinds.periodTitle(it).equals(name, ignoreCase = true) }
            return "These rules are refused because of\n${windowGoals.first { name in it.from + it.elements }.line}\n${showKind(name)} is no task nor category" +
                (if (period) ": such a goal is about them. The eye break has its own, under its \"Optimization goals\"." else ".")
        }
        val formal = formalOf(text)
        val rules =
            try {
                if (formal.isBlank()) null else parse(formal)
            } catch (e: TimedError) {
                return "These rules are refused: ${e.message}"
            } catch (e: IllegalArgumentException) {
                return "These rules are refused: ${e.message}"
            }
        val modes = rules?.modeRules.orEmpty().mapNotNull { it.mode }.filter { it !in MODE_NAMES }.distinct()
        if (modes.isNotEmpty()) {
            return "These rules are refused${ruleThat(rules) { it.mode in modes }}: there is no mode ${modes.joinToString(", ") { showKind(it) }}. The modes are $UNLOCKED (a device is unlocked), " +
                "${showKind(LOCKED)} (none is), and those you switch: ${LineMode.entries.joinToString(", ") { showKind(it.title) }}."
        }
        fun unknown(name: String) = kindOfElement(state, name) == null && tasksOfElement(state, name).isEmpty()
        // R71 (*"Some possible sets of rules are refused too"*): which device it is, no rule of the user's is told.
        val device = DEVICE_ELEMENTS.firstOrNull { it in namesIn(formal) && tasksOfElement(state, it).isEmpty() }
        if (device != null) {
            return "These rules are refused${ruleThat(rules) { "\"$device\"" in it.text }}: ${showKind(device)} is where one of your devices is unlocked, which your own rules cannot read. " +
                "mode $UNLOCKED is with a device unlocked, whichever it is, and mode ${showKind(LOCKED)} with none."
        }
        if (PeriodKinds.SQUEEZE_BLINKS in namesIn(formal) && tasksOfElement(state, PeriodKinds.SQUEEZE_BLINKS).isEmpty()) {
            return "These rules are refused${ruleThat(rules) { "\"${PeriodKinds.SQUEEZE_BLINKS}\"" in it.text }}: the app spreads ${showKind(PeriodKinds.SQUEEZE_BLINKS)} over the day " +
                "once the rest is planned, which your own rules cannot read. You can place or remove one on the calendar."
        }
        val unknown =
            (rules?.rules.orEmpty().flatMap { it.places() }.map { it.first } + totals.flatMap { it.elements } + goals.goals.flatMap { it.elements }).distinct()
                .filter(::unknown)
        if (unknown.isNotEmpty()) {
            return "These rules are refused${ruleThat(rules) { r -> r.places().any { it.first in unknown } }}: the app cannot place ${unknown.joinToString(", ") { showKind(it) }}. " +
                "An element is a task's title, a category of tasks or a kind of period (add the kind in a period's edit window first)."
        }
        if (rules == null) return null
        // A task's block has a percentage ([TaskPanel.presence]). R71 (*"Some possible sets of rules are refused too"*): a
        // period is over the whole width of the line or not there, so a rule placing one at another percentage is refused,
        // not laid as a whole period it does not ask for.
        val partial = rules.rules.flatMap { it.places() }.filter { it.second != PERCENT_100 && kindOfElement(state, it.first) != null }.map { it.first }.distinct()
        if (partial.isNotEmpty()) {
            return "These rules are refused${ruleThat(rules) { r -> r.places().any { it.second != PERCENT_100 && it.first in partial } }}: the app places a kind of period at 100 % or not at all, and they place " +
                partial.joinToString(", ") { showKind(it) } + " at another percentage."
        }
        val why =
            try {
                val names = namesIn(formal)
                if (rules.modeRules.isEmpty()) conflictIn(state, rules, names, emptyList())
                else {
                    // (each of the user's own on its own: of two that cannot both be, the one switched on last is ([rulesIn]))
                    val named = modesNamed(rules)
                    DEVICES.flatMap { d -> listOf(listOf(d)) + (named - DEVICES).map { listOf(d, it) } }.map { it.filter(named::contains) }.distinct().firstNotNullOfOrNull { modes ->
                        conflictIn(state, inModes(rules, modes), names, IN_THE_MODE)
                            ?.let { if (modes.isEmpty()) it else "in mode ${modes.joinToString(" and ") { modeText(it) }}, " + it.replaceFirstChar(Char::lowercase) }
                    }
                }
            } catch (e: IllegalArgumentException) {
                e.message ?: "the rules cannot be evaluated"
            }
        if (why != null) return "These rules are refused: $why"
        // *"A set of rules that is impossible to satisfy is refused"*: one of the kinds of period they are about could be nowhere, whatever the line.
        for (name in rules.rules.filter { it.mode == null }.flatMap { askedKinds(it) }.distinct()) {
            val never = kindOfElement(state, name)?.let { whyNever(state, formal, emptyList(), it) } ?: continue
            val without = rules.rules.filter { it.mode == null }.filter { r ->
                // (one that says a name defined above it is not read without that line: it is then not told apart)
                runCatching { whyNever(state, rules.rules.filter { it !== r }.joinToString("\n") { "- ${it.text}" }, emptyList(), kindOfElement(state, name)!!) == null }.getOrDefault(false)
            }
            return "These rules are refused${ruleThat(rules) { it in without }}: with them, ${showKind(name)} could be nowhere: $never."
        }
        return null
    }

    /**
     * [rules] with what the task tree says of the tasks they name, for [refusal] to read them together (`docs/general/default
     * behaviors.md`: *"The constraints have B -> no C, B -> A, C -> A, A -> B or C"*): two of them that are never on the line
     * together, each with the named tasks it is under, and one whose sub-tasks are all named.
     */
    private fun withTreeRules(rules: TimedRules, tasks: NamedTasks): TimedRules {
        fun place(name: String, percent: Long) = TimedPlace(name, Rational.of(percent), Ref("p"), null)
        fun rule(label: String, name: String, rhs: Rhs) = TimedRule(label, Atom(name, "=", PERCENT_100), emptyList(), rhs)
        val added = ArrayList<TimedRule>()
        val sets = tasks.leaves.values.flatten().distinct().associateWith { tasks.namesWith(it) }
        for (a in tasks.of.keys) {
            val with = tasks.leaves.getValue(a).flatMap { sets.getValue(it) }.filter { a in it }
            if (with.isEmpty()) continue
            val never = tasks.of.keys.filter { b -> b != a && with.none { b in it } }
            val (overlapsNone, needsAbove, needsUnder) = treeLabels(a)
            if (never.isNotEmpty()) added += rule(overlapsNone, a, Places(never.map { place(it, 0) }))
            val always = tasks.of.keys.filter { b -> b != a && with.all { b in it } }
            if (always.isNotEmpty()) added += rule(needsAbove, a, Places(always.map { place(it, 100) }))
            // (the tasks under [a] by name: one of them is there where it is)
            val under = tasks.leaves.getValue(a).map { leaf -> sets.getValue(leaf).filter { a in it }.flatMap { it - a - always.toSet() }.toSet() }
            if (a !in tasks.leafNames && under.all { it.isNotEmpty() }) {
                added += rule(needsUnder, a, ROr(under.flatten().distinct().map { Places(listOf(place(it, 100))) }))
            }
        }
        return if (added.isEmpty()) rules
        else TimedRules(rules.rules + added, rules.durations, rules.restricted, rules.goals, rules.start, rules.given, rules.percent, rules.kept)
    }

    /** What the rules the task tree makes of [name] are called ([withTreeRules]). */
    private fun treeLabels(name: String): List<String> =
        showKind(name).let { listOf("$it overlaps no other task", "$it needs what it is under", "$it needs a task under it") }

    /**
     * **The tasks the rules name, and the names each task puts on the line**: its own (its title, the categories it carries)
     * and those of the tasks it needs there — one of its parents, and one of theirs ([TreeConstraints.waysUp]).
     */
    private class NamedTasks(val state: SchedulerState, val rules: TimedRules, private val named: Set<String>) {
        /** The names that are tasks — a kind of period of that name comes first — each with the tasks it says. */
        val of: Map<String, List<TaskId>> =
            named.filter { kindOfElement(state, it) == null }.associateWith { tasksOfElement(state, it) }.filterValues { it.isNotEmpty() }

        /** Who stands on the line for each name: its tasks, and for one that has sub-tasks the leaves under it. */
        val leaves: Map<String, Set<TaskId>> = of.mapValues { (_, tasks) -> tasks.flatMapTo(LinkedHashSet()) { TreeConstraints.leavesUnder(state, it) } }

        /** The names of tasks that have none under them. */
        val leafNames: Set<String> = of.filterValues { tasks -> tasks.all { SchedulerDomain.isLeafTask(state, it) } }.keys

        private val own = HashMap<TaskId, MutableSet<String>>().also { for ((name, tasks) in of) for (t in tasks) it.getOrPut(t) { LinkedHashSet() } += name }
        private val sets = HashMap<TaskId, List<Set<String>>>()

        /** The names [task] puts on the line where it is: one set for each way up the tree, the first in its reading order first. */
        fun namesWith(task: TaskId): List<Set<String>> =
            if (own.isEmpty()) NOTHING
            else sets.getOrPut(task) {
                TreeConstraints.waysUp(state, task).map { way -> (way + task).flatMapTo(LinkedHashSet<String>()) { own[it].orEmpty() } }.distinct()
            }

        /** The kinds of period the rules place, by the rules' names. */
        val kindsPlaced: List<String> = rules.rules.flatMap { it.places() }.map { it.first }.distinct().filter { kindOfElement(state, it) != null }

        private fun kindsOf(name: String): Set<String> = kindOfElement(state, name)?.let { state.periodKindConfig.kindsOf(it) }.orEmpty()

        private val brought = HashMap<Set<String>, Set<String>>()

        /** What the rules put wherever [names] are, at the same position (`"Read" → "quiet"`). */
        fun broughtBy(names: Set<String>): Set<String> =
            brought.getOrPut(names) {
                val out = LinkedHashSet(names)
                val rules = onePositionRules(rules).rules
                while (rules.any { r -> askedKinds(r).any { it in out } && r.places().count { out.add(it.first) } > 0 }) Unit
                out - names
            }

        /**
         * The kinds of period the rules put [name]'s task in — on the left side of one that places it (`"gym" → "Read"`), or
         * brought with it (`"Read" → "quiet"`) — with the periods they carry. Said of it in so many words: its resilience to
         * them is not asked. But that it needs the eyes (*"task A >0% → "exhausting the eyes""*, a rule like theirs) is not lifted
         * by its being put where they rest: `"5min break" → "Read"` is for a task that does not need them ([whyNever]).
         */
        fun inside(name: String): Set<String> = insideBy(rules, name)

        /** Of these, the kinds they put it in, or put with it, at every position of the period. */
        fun insideAll(name: String): Set<String> = insideBy(onePositionRules(rules), name)

        private fun insideBy(by: TimedRules, name: String): Set<String> {
            val around = by.rules.filter { r -> r.places().any { it.first == name } }.flatMapTo(LinkedHashSet()) { askedKinds(it) }.flatMapTo(LinkedHashSet()) { kindsOf(it) }
            return (around - NEVER_LIFTED) + broughtBy(setOf(name)).flatMap { kindsOf(it) }
        }

        private val inPeriods by lazy { TreeConstraints.tasksInPeriods(state) }
        private val namesOf = HashMap<String, Set<String>>()
        private val turnedAwayBy = HashMap<String, Set<String>>()

        /** What the rules call a period of [kind], and what it brings. */
        fun namesOf(kind: String): Set<String> =
            namesOf.getOrPut(kind) { state.periodKindConfig.kindsOf(kind).let { with -> named.filterTo(LinkedHashSet()) { kindOfElement(state, it) in with } } }

        /** The names nobody could stand for in a period of [kind]: it turns every one of their tasks away. */
        fun turnedAwayBy(kind: String): Set<String> =
            turnedAwayBy.getOrPut(kind) {
                leaves.filter { (name, who) ->
                    val inside = inside(name)
                    who.isNotEmpty() && who.all { id -> inPeriods[id]?.let { refuses(it, elementOfKind(kind), inside) } != false }
                }.keys
            }

        /** Whether no period of [kind] can be where [ask] is met: it asks for somebody that turns away, for a "no break", or for none of it. */
        fun against(kind: String, ask: Asked): Boolean = against(kind, ask.kind, ask.value)

        /** [against] of [value] % of [name], an element or the operands of an "or". */
        fun against(kind: String, name: String, value: Rational): Boolean =
            if (value.sign == 0) name in namesOf(kind)
            else operandsOf(name).all { it in turnedAwayBy(kind) || kindOfElement(state, it)?.let { k -> SchedulerDomain.removalRefusesKind(k, kind, state.periodKindConfig) } == true }

        /** Whether [task] may not be in a period the rules name [kind]. */
        fun refuses(task: Task, kind: String, inside: Set<String> = emptySet()): Boolean =
            kindsOf(kind).any { it !in inside && PeriodKinds.resilienceFor(task.resilience, it, task.id) <= 0.0 }

        private companion object {
            val NOTHING: List<Set<String>> = listOf(emptySet())

            /** What a break refuses, *""inactivity" → no task"* and *""sleep" → no task"* hold wherever a rule of the user's puts a task. */
            val NEVER_LIFTED = setOf(PeriodKinds.NO_SCREEN, PeriodKinds.INACTIVITY, PeriodKinds.SLEEP)
        }
    }

    /** What the user's rules require ahead of the chip, in the planner's forms. */
    data class Outputs(
        /** The periods the plan is made around: of a kind, "no B", or one only some tasks may be in ([OnlyTasks]). */
        val periods: List<RestrictivePeriod> = emptyList(),
        /** The tasks required at less than 100 %. */
        val blocks: List<PlanBlock> = emptyList(),
        /**
         * The periods that are there because of a run of the plan at the same place (`"Read" → "quiet"`): on the line, and
         * nothing the plan goes around — where that run is not, they are not.
         */
        val brought: List<RestrictivePeriod> = emptyList(),
        /** The part of [periods] that keeps a run from where what it makes the rules ask cannot be ([givingWay]): for good. */
        val withdrawn: List<RestrictivePeriod> = emptyList(),
        /** How long what the plan's runs make the rules ask cannot be. */
        val unmetMillis: Long = 0L,
        /**
         * Where a period of each of the kinds asked for cannot be: *"everywhere it is allowed"*, *"where it is possible"* are where it can
         * be chosen, with everything the rules then require because of it. They ask there for somebody it turns away — not because of a run of the
         * plan: *"with a bigger priority than the optimization goals"* —, refuse it or what it brings, or ask because of it what cannot be.
         */
        val keptOut: Map<String, List<TaskTimeRange>> = emptyMap(),
        /** What of that a break asks for at a distance of its start, whichever break it is: it holds from the one that is there on, not before. */
        val keptAround: List<KeptAround> = emptyList(),
        /** Of the breaks ahead on the line read, those that cannot be where they are for what they ask at a distance. */
        val unfit: List<Unfit> = emptyList(),
        /**
         * What the breaks are placed by, where they are on the line read: *"This check ignores screen breaks placed by the constraints"*,
         * so what the rules ask at a position is read there without them, and what they ask at a distance of one is not said of its own time.
         */
        val underTheBreaks: Outputs? = null,
    ) {
        /** Of [periods], what the rules put on the line; the others say who may be where. */
        val firm: List<RestrictivePeriod> get() = periods.filter { !PeriodKinds.namesTasks(it.kind) && !PeriodKinds.isRemovalKind(it.kind) }

        /** The periods the rules put on the line, whatever asked for them. */
        val laid: List<RestrictivePeriod> get() = firm + brought
    }

    /** A break of [by] keeps [kind] out from [fromMillis] to [toMillis] after its start. */
    data class KeptAround(val by: String, val kind: String, val fromMillis: Long, val toMillis: Long)

    /**
     * A break of [kind] cannot begin on [startMillis, endMillis): what it asks at a distance is kept out until then — by the line whatever the
     * other breaks, or ([beforeIt]) by one that comes before it, which the smallest $s$ decided first.
     */
    data class Unfit(val kind: String, val startMillis: Long, val endMillis: Long, val beforeIt: Boolean)

    /**
     * The line as the rules read it: an element and its span, in milliseconds. [present] false: the element is absent
     * there (`no "B"`, a removal's period), which only a user's edit states. [presence]: its percentage, a fraction.
     * [taskId]: the task it is a block, a run or a removal of ([NamedTasks] says what else is there with it); null for a
     * period.
     */
    data class Item(
        val element: String, val startMillis: Long, val endMillis: Long, val usersEdit: Boolean, val present: Boolean = true,
        val presence: Double = 1.0, val taskId: TaskId? = null,
        /** A run already laid, that another is laid over ([TaskLanes]): it is there whatever the plan, and keeps nobody out by itself. */
        val laid: Boolean = false,
    )

    /** [Item.presence] as the rules read it: a percentage, to the hundredth. */
    private fun percentOf(presence: Double): Rational = Rational.of(kotlin.math.round(presence * 10_000).toLong(), 100L)

    /** A break ahead that starts before its rule asked for it, pulled back to the start of the rest it was due in ([EyeBreaks]). */
    data class PulledBack(val startMillis: Long, val endMillis: Long, val dueMillis: Long)

    private data class Key(
        val text: String, val items: List<Item>, val nowMillis: Long, val untilMillis: Long, val modes: List<String>,
        val pulledBack: List<PulledBack> = emptyList(), val unplanned: List<Item>? = null,
        val withoutBreaks: List<Item>? = null, val kinds: List<String> = emptyList(),
    )

    /** An answer kept, and the work it cost ([RulesWork]). */
    private class Kept<K, A>(val key: K, val answer: A, val cost: Long, /** [RulesWork.slowest]. */ val slowest: String? = null)

    /** The last few answers: the fill and the break machine ask for the same line in turn. */
    private var recent: List<Kept<Key, Outputs>> = emptyList()

    private fun seconds(millis: Long, nowMillis: Long): Pos = Pos(Rational.of(millis - nowMillis, 1000L))

    private fun millis(p: Pos, nowMillis: Long, cap: Long): Long =
        when {
            p.x == Rational.INF -> cap
            p.x == Rational.NEG_INF -> nowMillis
            else -> (nowMillis + p.x.num * 1000L / p.x.den).coerceIn(nowMillis, cap)
        }

    /**
     * What [state]'s rules require on [nowMillis, untilMillis], read on [items] (the line: the user's blocks and the
     * periods), with the chip in mode [mode] ([ChipMode]) and the user's modes [on]. Empty when the account has no rules — every account that never wrote
     * one pays a blank check — or when the engine fails on this line (logged; the plan goes on without them).
     * [pulledBack]: the breaks on that line which a rest pulled back. [unplanned]: the periods as they are before the plan
     * lays any run, where they say something else than [items] of the time that is nobody's ([placesPeriodsAfar]).
     * [withoutBreaks]: [items] less the breaks ahead of the chip, where the breaks are to be placed by the answer
     * ([Outputs.underTheBreaks]). [kinds]: what is asked where it cannot be ([Outputs.keptOut]).
     */
    fun outputs(
        state: SchedulerState, items: List<Item>, nowMillis: Long, untilMillis: Long, mode: Int, pulledBack: List<PulledBack> = emptyList(),
        unplanned: List<Item>? = null, on: List<LineMode> = LineModes.onAt(state.modeSwitches, nowMillis),
        withoutBreaks: List<Item>? = null, kinds: List<String> = emptyList(),
    ): Outputs {
        val text = state.userRules
        if (text.isBlank() || untilMillis <= nowMillis) return Outputs()
        val modes = modesRead(text, mode, on)
        val key = Key(text, items, nowMillis, untilMillis, modes, pulledBack, unplanned, withoutBreaks, kinds)
        recent.firstOrNull { it.key == key }?.let { return it.answer }
        val work = RulesWork()
        val out =
            try {
                val formal = formalOf(text)
                // The totals of time are the plan's constraints, kept by the search itself ([TimeTotals.quantitiesOf]).
                if (formal.isBlank()) Outputs()
                else evaluate(state, formal, items, nowMillis, untilMillis, modes, work, pulledBack = pulledBack, unplanned = unplanned, withoutBreaks = withoutBreaks, kinds = kinds)
            } catch (e: IllegalArgumentException) {
                org.example.project.scheduler.platform.Diagnostics.log("user rules: not evaluated on this line: ${e.message}")
                Outputs()
            } catch (e: IllegalStateException) {
                org.example.project.scheduler.platform.Diagnostics.log("user rules: not evaluated on this line: ${e.message}")
                Outputs()
            }
        recent = (listOf(Kept(key, out, work.spent, work.slowest)) + recent).take(4)
        return out
    }

    /**
     * R96 (*"If a result cannot be computed in reasonable time, the edit is refused and a pop-up tells the user that
     * something is wrong with the rules"*): false when [state]'s rules, read on [items], take more than [limit] ([RulesWork]) to
     * give what they require on [nowMillis, untilMillis]. True when they answer within it, and when they fail otherwise
     * (that failure is [outputs]' to log, not a cost). An answer found is kept for the fill that follows.
     */
    fun computesWithin(state: SchedulerState, items: List<Item>, nowMillis: Long, untilMillis: Long, mode: Int, limit: Long): Boolean =
        tooSlow(state, items, nowMillis, untilMillis, mode, limit) == null

    /** [computesWithin]: null, or what the rules exceeded, with the one that took the most. */
    fun tooSlow(state: SchedulerState, items: List<Item>, nowMillis: Long, untilMillis: Long, mode: Int, limit: Long): TimedTooSlow? {
        val text = state.userRules
        if (text.isBlank() || untilMillis <= nowMillis) return null
        val modes = modesRead(text, mode, LineModes.onAt(state.modeSwitches, nowMillis))
        val key = Key(text, items, nowMillis, untilMillis, modes)
        recent.firstOrNull { it.key == key }?.let { return if (it.cost <= limit) null else TimedTooSlow("the rules take more than $limit steps to compute", it.slowest) }
        val formal = formalOf(text)
        if (formal.isBlank()) return null
        return try {
            val work = RulesWork(limit)
            val out = evaluate(state, formal, items, nowMillis, untilMillis, modes, work)
            recent = (listOf(Kept(key, out, work.spent, work.slowest)) + recent).take(4)
            null
        } catch (e: TimedTooSlow) {
            org.example.project.scheduler.platform.Diagnostics.log("user rules: ${e.message}: the edit is refused (R96)")
            e
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: IllegalStateException) {
            null
        }
    }

    /** The modes that make a difference to what the rules [text] ask: at a chip in [mode], the user's [on]. */
    private fun modesRead(text: String, mode: Int, on: List<LineMode>): List<String> =
        formalOf(text).takeIf { it.isNotBlank() }?.let { runCatching { parse(it) }.getOrNull() }?.let { modesAt(it, mode, on) }.orEmpty()

    /** Whether [state]'s rules read the line at all: totals of time and goals alone ask nothing of it. */
    fun readTheLine(state: SchedulerState): Boolean = state.userRules.isNotBlank() && formalOf(state.userRules).isNotBlank()

    /** The rules of [state] that read the line, as the engine reads them; empty for none. */
    fun rulesOfTheLine(state: SchedulerState): String = if (state.userRules.isBlank()) "" else formalOf(state.userRules)

    /** Whether a rule reads the breaks: the left side of one names one of the three, or a kind of period they carry. */
    fun readsBreaks(state: SchedulerState): Boolean {
        if (!readTheLine(state)) return false
        val rules = runCatching { parse(formalOf(state.userRules)) }.getOrNull() ?: return false
        val breaks = PeriodKinds.BREAK_KINDS.flatMapTo(HashSet()) { state.periodKindConfig.kindsOf(it) }
        return rules.rules.any { r -> (listOf(r.base) + r.windows).any { side -> side.kinds().any { kindOfElement(state, it) in breaks } } }
    }

    /** Whether a rule can keep a period of one of [kinds] out of somewhere ([Outputs.keptOut]). */
    fun canKeepOut(state: SchedulerState, kinds: List<String>): Boolean {
        if (!readTheLine(state)) return false
        val formal = formalOf(state.userRules)
        val rules = runCatching { parse(formal) }.getOrNull() ?: return false
        return answered(state, listOf("keeps out", formal, kinds)) { NamedTasks(state, rules, namesIn(formal)).let { tasks -> kinds.any { canKeepOut(rules, tasks, it) } } }
    }

    /** Whether one of [rules] asks what no period of [kind] can be with, or something because of one. */
    private fun canKeepOut(rules: TimedRules, tasks: NamedTasks, kind: String): Boolean {
        val its = tasks.namesOf(kind)
        return rules.rules.any { r -> askedKinds(r).any { it in its } || placedKinds(r.rhs).any { (name, value) -> tasks.against(kind, name, value) } }
    }

    /** What was answered of the tasks and the kinds of a state, by what was asked: [read] is what of it was read. */
    private class Answered(val read: List<Any?>, val answers: Map<List<Any?>, Any?>)

    @kotlin.concurrent.Volatile
    private var answered = Answered(emptyList(), emptyMap())

    /** [answer] to [asked], read of the tree, the kinds and the settings of [state] alone: kept while they are the same. */
    @Suppress("UNCHECKED_CAST")
    private fun <T> answered(state: SchedulerState, asked: List<Any?>, answer: () -> T): T {
        val read =
            listOf<Any?>(
                state.tasks, state.cells, state.lists, state.categories, state.periodKinds, state.periodKindStyles, state.periodCombinations,
                state.eyeBreaks, state.sleep,
            )
        val known = answered.takeIf { it.read.size == read.size && it.read.indices.all { i -> it.read[i] === read[i] } && it.answers.size < ANSWERS_KEPT }?.answers.orEmpty()
        if (asked in known) return known[asked] as T
        return answer().also { answered = Answered(read, known + (asked to it)) }
    }

    /**
     * Why a period of [kind] could be nowhere with the rules [formal], the chip in [modes]: what they ask in it wherever it is, no such period can
     * be with (`"5min break" → "Read"`, which needs the eyes). Null: nothing they ask by themselves keeps it out of every place.
     */
    private fun whyNever(state: SchedulerState, formal: String, modes: List<String>, kind: String): String? =
        answered(state, listOf("never", formal, modes, kind)) { whyNeverUncached(state, formal, modes, kind) }

    private fun whyNeverUncached(state: SchedulerState, formal: String, modes: List<String>, kind: String): String? {
        val rules = rulesIn(state, formal, modes)
        val tasks = NamedTasks(state, rules, namesIn(formal))
        val length = Pos(Rational.of(maxOf(lengthOf(state, kind), 1_000L), 1000L))
        val its = tasks.namesOf(kind)
        val there = IntervalSet.of(Interval.of(Pos.ZERO, length, true, false))
        val alone = lineOf(its.map { TimedItem(it, Pos.ZERO, length, PERCENT_100) } + TimedItem(IN_MODE, Pos.ZERO, Pos.of(PAST_MILLIS / 1000L), PERCENT_100))
        val claims = its.map { Claim(it, there, PERCENT_100) } + tasks.turnedAwayBy(kind).map { Claim(it, there, null) }
        val result = evaluateTimed(withPeriodRules(withTreeRules(rules, tasks), tasks), alone, claims, Pos.ZERO, Pos.of(PAST_MILLIS / 1000L))
        // (at more than an edge: `"5min break" → "Read" on [l - 10min, l]` is before it)
        val ask = result.asked.firstOrNull { tasks.against(kind, it) && lengthMillis((it.where or it.lost) and there) > 0L }
        if (ask == null) return result.contradictions.firstOrNull { lengthMillis(it.where) > 0L }?.let { "what they then ask of ${showKind(it.kind)} cannot be" }
        val name = operandsOf(ask.kind).joinToString(" or ") { showKind(it) }
        if (ask.value.sign == 0) return "they ask for no $name in it"
        val needsEyes = PeriodKinds.NO_SCREEN in state.periodKindConfig.kindsOf(kind) && kindOfElement(state, operandsOf(ask.kind).first()) == null
        return "they ask for $name in it, which " + if (needsEyes) "needs the eyes" else "cannot be there"
    }

    /** How long a period of [kind] is where the default rules place it; 0 for one of the user's own. */
    private fun lengthOf(state: SchedulerState, kind: String): Long = when (kind) {
        in PeriodKinds.BREAK_KINDS -> SchedulerDomain.dynamicPeriodSpecs(state.eyeBreaks).firstOrNull { DynamicPeriods.breakKind(it.label) == kind }?.durationMillis ?: 0L
        PeriodKinds.BEFORE_BED -> SchedulerDomain.beforeBedMillis(state.sleep)
        PeriodKinds.SLEEP -> (state.sleep?.sleepDurationMinutes ?: 0) * 60_000L
        else -> 0L
    }

    /** Whether a rule puts a period somewhere else than where its left side is met: what that costs is read where the time is nobody's anyway ([outputs]). */
    fun placesPeriodsAfar(state: SchedulerState): Boolean {
        if (!readTheLine(state)) return false
        val rules = runCatching { parse(formalOf(state.userRules)) }.getOrNull() ?: return false
        val here = onePositionRules(rules).rules.mapTo(HashSet()) { it.label }
        return rules.rules.any { r -> r.label !in here && r.places().any { (name, value) -> value.sign > 0 && kindOfElement(state, name) != null } }
    }

    /**
     * How far from what its left side is met on a rule can ask something, the rules one after the other: none where each is
     * read at one position, a day at most (as far back as the line is read).
     */
    fun reachMillis(state: SchedulerState): Long {
        if (!readTheLine(state)) return 0L
        val formal = formalOf(state.userRules)
        reach?.let { (text, millis) -> if (text == formal) return millis }
        val rules = runCatching { parse(formal) }.getOrNull() ?: return 0L
        val said = QUOTED.replace(formal, "")
        val millis =
            when {
                rules.rules.all { atOnePosition(it.copy(mode = null)) } -> 0L
                ENDLESS.containsMatchIn(said) -> PAST_MILLIS
                else -> DURATION.findAll(said).sumOf { m -> (m.groupValues[1].toDouble() * UNIT_MILLIS.getValue(m.groupValues[2])).toLong() }.coerceAtMost(PAST_MILLIS)
            }
        reach = formal to millis
        return millis
    }

    private var reach: Pair<String, Long>? = null
    private val ENDLESS = Regex("∞|\\binf\\b|\\bfirst\\b|\\d/\\d")
    private val DURATION = Regex("(\\d+(?:\\.\\d+)?)\\s*(s|min|h|d)\\b")
    private val UNIT_MILLIS = mapOf("s" to 1_000L, "min" to 60_000L, "h" to 3_600_000L, "d" to 86_400_000L)

    /** The names each of [ids] puts on the line, as the rules read them. */
    fun namesOn(state: SchedulerState, ids: Set<TaskId>): Map<TaskId, List<Set<String>>> {
        if (!readTheLine(state) || ids.isEmpty()) return emptyMap()
        val formal = formalOf(state.userRules)
        val tasks = runCatching { parse(formal) }.getOrNull()?.let { NamedTasks(state, it, namesIn(formal)) } ?: return emptyMap()
        return ids.associateWith { tasks.namesWith(it) }
    }

    /** The kinds of period the rules can put on the line. */
    fun periodsPlaced(state: SchedulerState): Set<String> {
        if (!readTheLine(state)) return emptySet()
        val rules = runCatching { parse(formalOf(state.userRules)) }.getOrNull() ?: return emptySet()
        return rules.rules.flatMap { it.places() }.flatMap { operandsOf(it.first) }.mapNotNullTo(LinkedHashSet()) { kindOfElement(state, it) }
    }

    /** The tasks whose past the rules read ([Item]): every one that puts a name they say on the line. */
    fun tasksRead(state: SchedulerState): Set<TaskId> {
        val formal = formalOf(state.userRules)
        if (formal.isBlank()) return emptySet()
        val rules = runCatching { parse(formal) }.getOrNull() ?: return emptySet()
        val tasks = NamedTasks(state, rules, namesIn(formal))
        return (tasks.of.values.flatten() + tasks.leaves.values.flatten()).toSet()
    }

    /**
     * The kinds of period the rules put each task in, or put with it (`"quiet" → "Read"`, `"Read" → "no screen"`): said of it
     * in so many words, so none of them turns it away. [whole]: all of such a period; [somewhere]: a part of it at least.
     */
    class PeriodsOfTasks(val whole: Map<TaskId, Set<String>>, val somewhere: Map<TaskId, Set<String>>)

    private class Periods(val rules: String, val tasks: Any, val lists: Any, val cells: Any, val kinds: Any, val value: PeriodsOfTasks)

    private var periodsOfTasks: Periods? = null

    /** [PeriodsOfTasks] of [state]'s rules: only the tasks they say it of. */
    fun periodsOfTasks(state: SchedulerState): PeriodsOfTasks {
        if (!readTheLine(state)) return NO_PERIODS
        val kinds = state.periodKindStyles to state.periodCombinations
        periodsOfTasks?.let {
            if (it.rules == state.userRules && it.tasks === state.tasks && it.lists === state.lists && it.cells === state.cells && it.kinds == kinds) return it.value
        }
        val formal = formalOf(state.userRules)
        val tasks = runCatching { parse(formal) }.getOrNull()?.let { NamedTasks(state, it, namesIn(formal)) } ?: return NO_PERIODS
        fun byTask(kindsOf: (String) -> Set<String>): Map<TaskId, Set<String>> {
            val out = LinkedHashMap<TaskId, Set<String>>()
            for ((name, itself) in tasks.of) {
                val with = kindsOf(name)
                if (with.isNotEmpty()) for (id in itself.toSet() + tasks.leaves.getValue(name)) out[id] = out[id].orEmpty() + with
            }
            return out
        }
        val value = PeriodsOfTasks(byTask(tasks::insideAll), byTask(tasks::inside))
        periodsOfTasks = Periods(state.userRules, state.tasks, state.lists, state.cells, kinds, value)
        return value
    }

    private val NO_PERIODS = PeriodsOfTasks(emptyMap(), emptyMap())

    private operator fun MutableMap<String, IntervalSet>.plusAssign(entry: Pair<String, IntervalSet>) {
        this[entry.first] = (this[entry.first] ?: IntervalSet.EMPTY) or entry.second
    }

    /**
     * The line of [items] in the rules' names, and what the user's edits claim of it (R96: *"the user's edits win"*). [lived]:
     * no plan is on it, and what is no edit is there all the same. [deciding]: the kinds of period the rules are read to place
     * ([outputs]), which keep nothing out.
     */
    private class Line(
        val tasks: NamedTasks, items: List<Item>, val nowMillis: Long, val until: Pos, lived: Boolean = false, deciding: List<String> = emptyList(),
    ) {
        private val state = tasks.state

        private fun spanOf(item: Item): IntervalSet = spanOf(item.startMillis, item.endMillis)

        private fun spanOf(startMillis: Long, endMillis: Long): IntervalSet =
            Interval.make(seconds(startMillis, nowMillis), seconds(endMillis, nowMillis), true, false)?.let { IntervalSet.of(it) } ?: IntervalSet.EMPTY

        /** Where the user's removals leave nobody of a name (*"x -> no B"*, and what goes with B: [TreeConstraints.goneWith]). */
        private val removed: Map<String, IntervalSet> = run {
            val removals = items.filter { !it.present && it.taskId != null }.map { RestrictivePeriod(it.startMillis, it.endMillis, PeriodKinds.noTaskKind(it.taskId!!)) }
            if (removals.isEmpty()) return@run emptyMap()
            val gone = HashMap<TaskId, IntervalSet>()
            fun take(task: TaskId, p: RestrictivePeriod) { gone[task] = (gone[task] ?: IntervalSet.EMPTY) or spanOf(p.startMillis, p.endMillis) }
            for (p in removals) PeriodKinds.refusedTaskOf(p.kind)?.let { take(TaskId(it), p) }
            for (p in TreeConstraints.refusalsUnder(state, removals)) for (task in p.without) take(task, p)
            tasks.of.mapValues { (name, itself) ->
                tasks.leaves.getValue(name).ifEmpty { itself }.map { gone[it] ?: IntervalSet.EMPTY }.reduce { a, b -> a and b }
            }.filterValues { it.isNotEmpty() }
        }

        /** The names [item] puts on the line. */
        private fun namesOf(item: Item): Set<String> {
            val task = item.taskId ?: return setOf(item.element)
            val ways = tasks.namesWith(task)
            if (ways.size == 1) return ways[0]
            val span = spanOf(item)
            return ways.firstOrNull { way -> way.none { ((removed[it] ?: IntervalSet.EMPTY) and span).isNotEmpty() } } ?: ways[0]
        }

        private fun timed(item: Item, names: Set<String>): List<TimedItem> =
            names.map { TimedItem(it, seconds(item.startMillis, nowMillis), seconds(item.endMillis, nowMillis), percentOf(item.presence)) }

        /**
         * [items] with one percentage at each position for each name: blocks that share a calendar's width add up (two
         * sub-tasks at 50 % are their parent at 100 %).
         */
        private fun summed(items: List<TimedItem>): List<TimedItem> =
            items.groupBy { it.kind }.flatMap { (kind, own) ->
                if (own.all { it.value == PERCENT_100 }) return@flatMap own
                val cuts = own.flatMap { listOf(it.lo, it.hi) }.distinct().sorted()
                cuts.zipWithNext().mapNotNull { (a, b) ->
                    val here = own.filter { it.lo <= a && b <= it.hi }
                    if (here.isEmpty()) null else TimedItem(kind, a, b, here.fold(Rational.ZERO) { sum, it -> sum + it.value }.coerceAtMost(PERCENT_100))
                }
            }

        /** What is there whatever the plan: the periods, the user's blocks, and what was lived. */
        val given: List<TimedItem>

        /** A run of the plan ahead of the chip, and the names it puts there. */
        class Run(val task: TaskId, val names: Set<String>, val on: Interval)

        /** In order: the plan lays one task at a time, but for those laid over others ([TaskLanes]). */
        val runs: List<Run>

        private val inTurn: Boolean by lazy { runs.zipWithNext().all { (a, b) -> a.on.hi <= b.on.hi } }

        /** The [runs] that meet [span]. */
        fun runsAt(span: Interval): List<Run> {
            if (!inTurn) return runs.filter { it.on.hi >= span.lo && it.on.lo <= span.hi }
            var lo = 0
            var hi = runs.size
            while (lo < hi) {
                val mid = (lo + hi) / 2
                if (runs[mid].on.hi < span.lo) lo = mid + 1 else hi = mid
            }
            var end = lo
            while (end < runs.size && runs[end].on.lo <= span.hi) end++
            return runs.subList(lo, end)
        }

        /** Where the plan ends, on whatever task: nothing says that the run it ends on does. */
        val planEnd: Pos

        val runItems: List<TimedItem> get() = runs.flatMap { run -> run.names.map { TimedItem(it, run.on.lo, run.on.hi + Pos.EPS, PERCENT_100) } }

        val claims: List<Claim>

        /** Where [claims] keep [name] out at [value]. */
        fun keptOut(name: String, value: Rational): IntervalSet =
            claims.filter { it.kind == name && (if (value.sign == 0) it.value != null else it.value != value) }.fold(IntervalSet.EMPTY) { a, it -> a or it.region }

        init {
            val given = ArrayList<TimedItem>()
            val runs = ArrayList<Run>()
            val stated = ArrayList<TimedItem>()
            val absent = HashMap<String, IntervalSet>()
            // R44: a reserved task is on the line only where the rules require it, or where the user put it: the runs a plan laid
            // of it are no reason for anything, itself included (the reading would otherwise find its rule met).
            val reserved = tasks.rules.restricted.keys
            val inPeriods by lazy { TreeConstraints.tasksInPeriods(state) }
            for (item in items) {
                val names = namesOf(item)
                val span = spanOf(item)
                if (!item.present) {
                    if (item.taskId == null) absent += item.element to span
                    continue
                }
                if (item.laid) {
                    given += timed(item, names)
                    stated += timed(item, names)
                    continue
                }
                if (item.taskId != null && !item.usersEdit) {
                    if (lived) {
                        given += timed(item, names)
                        continue
                    }
                    if (item.startMillis < nowMillis) given += timed(item.copy(endMillis = minOf(item.endMillis, nowMillis)), names)
                    val on = spanOf(maxOf(item.startMillis, nowMillis), item.endMillis)
                    if (on.isNotEmpty() && (names - reserved).isNotEmpty()) runs += Run(item.taskId, names - reserved, on.intervals.single())
                    continue
                }
                given += timed(item, names)
                if (item.usersEdit) stated += timed(item, names)
                if (item.taskId != null) {
                    // *"A sibling of T that is not a descendant or an ascendant of T can't overlap with T"*: nobody else is under a
                    // block that takes the whole width, and no period its task may not be in.
                    val under = if (SchedulerDomain.isLeafTask(state, item.taskId)) emptySet() else TreeConstraints.leavesUnder(state, item.taskId)
                    if (item.presence >= 1.0) for ((name, leaves) in tasks.leaves) if (name !in names && leaves.none { it in under }) absent += name to span
                    val with = tasks.broughtBy(names)
                    val task = inPeriods[item.taskId] ?: continue
                    for (kind in tasks.kindsPlaced) if (kind !in with && tasks.refuses(task, kind)) absent += kind to span
                } else {
                    // A period the user stated, or one no rule removes (*"the placement of "sleep" has a higher priority than the
                    // constraints"*), that every task of a name refuses.
                    val kind = kindOfElement(state, item.element) ?: continue
                    if (!item.usersEdit && (kind != PeriodKinds.SLEEP && kind != PeriodKinds.BEFORE_BED || kind in deciding)) continue
                    for ((name, leaves) in tasks.leaves) {
                        val inside = tasks.inside(name)
                        if (leaves.isNotEmpty() && leaves.all { id -> state.tasks[id]?.let { tasks.refuses(it, item.element, inside) } != false }) absent += name to span
                    }
                }
            }
            for ((name, span) in removed) absent += name to span
            this.given = summed(given)
            this.runs = runs.sortedBy { it.on.lo }
            planEnd =
                items.filter { it.present && it.taskId != null && !it.usersEdit && it.endMillis > nowMillis }
                    .maxOfOrNull { it.endMillis }?.let { spanOf(nowMillis, it).intervals.singleOrNull()?.hi } ?: Pos.ZERO
            val present = lineOf(summed(stated))
            claims =
                present.flatMap { (name, by) -> by.map { (value, on) -> Claim(name, on, value) } } +
                    absent.mapNotNull { (name, on) -> (on - all(present[name])).takeIf { it.isNotEmpty() }?.let { Claim(name, it, null) } }
        }
    }

    /** Where an element is, at whatever percentage. */
    private fun all(by: Map<Rational, IntervalSet>?): IntervalSet = by.orEmpty().values.fold(IntervalSet.EMPTY) { a, on -> a or on }

    private fun List<Asked>.where(name: String): IntervalSet = filter { it.kind == name }.fold(IntervalSet.EMPTY) { a, p -> a or p.where }

    /**
     * What goes of the stretch a rule's left side is met on ([Asked.by]) for the rule to ask nothing on [bad] because of it any
     * more, and nothing else: *"The fewest older elements are changed"*. What it asks goes from a distance of one end of that
     * stretch to a distance of one. From its left end to its right one, whatever is met too near [bad] goes; measured from one
     * end alone, that end comes back until [bad] is out of what it asks; else, all of it. Where the right side is written another
     * way, the end [bad] is on comes back by as much, of the [ends] it reads ([endsRead]): the next reading says whether that is
     * enough.
     */
    private fun givingWay(ask: Asked, ends: Set<String>, bad: IntervalSet): IntervalSet {
        val by = ask.by
        val all = IntervalSet.of(by)
        if (!by.length.isFinite || bad.isEmpty) return all
        fun from(lo: Pos, hi: Pos) = (if (lo > by.lo) lo else by.lo).let { a -> (if (hi < by.hi) hi else by.hi).let { b -> if (a > b) IntervalSet.EMPTY else IntervalSet.of(Interval.closed(a, b)) } }
        val place = ask.place?.takeIf { it.domains.isEmpty() && !it.start }
        /** The end of the stretch [at] is a distance of, and that distance; what is asked at each p of it goes from [p] on. */
        fun end(at: PosExpr?, p: String): Pair<String, Pos>? = (at as? Ref)?.takeIf { it.name in ENDS }?.let { (if (it.name == "p") p else it.name) to Pos(it.off, it.eps) }
        val lo = end(place?.at ?: place?.on?.lo, "l")
        val hi = end(place?.at ?: place?.on?.hi, "r")
        if (lo != null && hi != null) {
            val toLeft = from(bad.inf() - hi.second, by.hi)
            val toRight = from(by.lo, bad.sup() - lo.second)
            return when (lo.first to hi.first) {
                "l" to "r" ->
                    if (lo.second <= hi.second) bad.intervals.fold(IntervalSet.EMPTY) { out, iv -> out or from(iv.lo - hi.second, iv.hi - lo.second) }
                    else if (toLeft.measure() <= toRight.measure()) toLeft else toRight
                "r" to "r", "-inf" to "r" -> toLeft
                "l" to "l", "l" to "+inf" -> toRight
                else -> all
            }
        }
        if (bad.intervals.any { !it.length.isFinite }) return all
        val length = Pos(bad.measure())
        return when {
            "l" in ends && "r" !in ends -> from(by.lo, by.lo + length)
            "r" in ends && "l" !in ends -> from(by.hi - length, by.hi)
            lengthMillis(bad and all) > 0L -> bad and all
            bad.inf() > by.lo -> from(by.hi - length, by.hi)
            else -> from(by.lo, by.lo + length)
        }
    }

    /** What the bounds of a placement are written from ([givingWay]). */
    private val ENDS = setOf("l", "r", "p", "-inf", "+inf")

    /**
     * What [state]'s rules put on [fromMillis, untilMillis] by themselves, behind the chip: read on [items], what the user's
     * edits put there and what was lived. The periods ([Outputs.firm], [Outputs.brought]), and where a task is required and
     * nobody stands for it, who can ([OnlyTasks], [Outputs.blocks]). Not what the mode rules put there: they *"can add or
     * remove elements only at the position of the chip"*, which is not there any more.
     */
    fun behind(state: SchedulerState, items: List<Item>, fromMillis: Long, untilMillis: Long, work: RulesWork): Outputs {
        val formal = formalOf(state.userRules)
        if (formal.isBlank() || untilMillis <= fromMillis) return Outputs()
        val rules = elementRules(parse(formal))
        if (rules.rules.none { r -> r.places().any { it.second.sign > 0 } }) return Outputs()
        val tasks = NamedTasks(state, rules, namesIn(formal))
        val until = seconds(untilMillis, fromMillis)
        val line = Line(tasks, items, fromMillis, until, lived = true)
        val given = lineOf(line.given)
        val asked = evaluateTimed(rules, given, line.claims, Pos.ZERO, until, null, work).asked.filter { it.value.sign > 0 }
        val here = onePositionRules(rules).rules.mapTo(HashSet()) { it.label }
        fun where(asks: List<Asked>) = asks.fold(IntervalSet.EMPTY) { a, it -> a or (it.where - it.lost) }
        fun on(where: IntervalSet) = spansOf(where, fromMillis, untilMillis)
        val periods = ArrayList<RestrictivePeriod>()
        val brought = ArrayList<RestrictivePeriod>()
        val blocks = ArrayList<PlanBlock>()
        for ((name, asks) in asked.groupBy { it.kind }) {
            val kind = kindOfElement(state, name)
            if (kind != null) {
                val firm = where(asks.filter { it.label !in here }) - all(given[name])
                for (t in on(firm)) periods += RestrictivePeriod(t.startEpochMillis, t.endEpochMillis, kind, name)
                for (t in on(where(asks.filter { it.label in here }) - all(given[name]) - firm)) brought += RestrictivePeriod(t.startEpochMillis, t.endEpochMillis, kind, name)
                continue
            }
            val who = tasks.leaves[name].orEmpty().filterTo(LinkedHashSet()) { SchedulerDomain.isPlaceableTask(state, it) }
            if (who.isEmpty()) continue
            for ((value, its) in asks.groupBy { it.value }) for (t in on(where(its) - all(given[name]))) {
                if (value == PERCENT_100) periods += RestrictivePeriod(t.startEpochMillis, t.endEpochMillis, PeriodKinds.ONLY_TASKS, name, only = OnlyTasks(who, tasks.inside(name)))
                else blocks += PlanBlock(who.first(), t.startEpochMillis, t.endEpochMillis, value.num.toDouble() / value.den / 100.0)
            }
        }
        return Outputs(periods, blocks, brought)
    }

    /** [rules] less those about the chip's mode. */
    private fun elementRules(rules: TimedRules): TimedRules =
        if (rules.modeRules.isEmpty()) rules
        else TimedRules(rules.rules.filter { it.mode == null }, rules.durations, rules.restricted, rules.goals, rules.start, rules.given, rules.percent, rules.kept)

    /** [where], positions from [fromMillis], in milliseconds and within [fromMillis, untilMillis]. */
    private fun spansOf(where: IntervalSet, fromMillis: Long, untilMillis: Long): List<TaskTimeRange> =
        where.intervals.mapNotNull { iv ->
            val a = millis(iv.lo, fromMillis, untilMillis)
            val b = millis(iv.hi, fromMillis, untilMillis)
            if (b > a) TaskTimeRange(a, b) else null
        }

    /** What the rules ask of a line ([Asked]), by rule and element. */
    private class Reading(val asked: List<Asked>) {
        val where = HashMap<Triple<String, String, Rational>, IntervalSet>()

        /** Of it, what the edits there keep out. */
        val lost = HashMap<Triple<String, String, Rational>, IntervalSet>()

        /** Where an element is asked for and refused at once. */
        val torn = HashMap<String, IntervalSet>()

        init {
            val wanted = HashMap<String, IntervalSet>()
            val refused = HashMap<String, IntervalSet>()
            for (ask in asked) {
                add(where, keyOf(ask), ask.where)
                add(lost, keyOf(ask), ask.lost)
                add(if (ask.value.sign > 0) wanted else refused, ask.kind, ask.where)
            }
            for ((kind, on) in wanted) refused[kind]?.let { no -> (on and no).takeIf { it.isNotEmpty() }?.let { torn[kind] = it } }
        }

        fun keyOf(ask: Asked) = Triple(ask.label, ask.kind, ask.value)

        private fun <K> add(to: HashMap<K, IntervalSet>, key: K, on: IntervalSet) {
            to[key] = (to[key] ?: IntervalSet.EMPTY) or on
        }
    }

    /** The tasks and their tree, as the very collections they are. */
    private class Named(val tasks: Any, val lists: Any, val cells: Any) {
        override fun equals(other: Any?) = other is Named && other.tasks === tasks && other.lists === lists && other.cells === cells

        override fun hashCode() = 0
    }

    private data class ReadingKey(val text: String, val named: Any, val items: List<Item>, val fromMillis: Long, val untilMillis: Long)

    /** The last answers of [Edits]: one edit has the same blocks read several times. */
    private var readings: List<Kept<ReadingKey, Reading>> = emptyList()
    private const val READINGS_KEPT: Int = 64

    /** How many answers [answered] keeps of one state: more are the rules of an editor being typed. */
    private const val ANSWERS_KEPT: Int = 200

    /**
     * **The user's edits, read one after the other from the newest** (requirements: *"Where edits contradict each other,
     * directly or through the rules, the newer one wins. An older edit gives way only where, and as long as, it contradicts
     * newer ones"*), for what the rules they wrote say of them together: at every position of the line, the rules about the
     * chip's mode aside. [others]: what else is on a stretch of the line, for what a left side reads (without what was lived
     * of the task given); it says nothing against an edit. Throws [TimedTooSlow] past [limit].
     */
    class Edits(
        private val state: SchedulerState,
        private val reachMillis: Long,
        limit: Long,
        private val others: (fromMillis: Long, untilMillis: Long, without: TaskId?) -> List<Item>,
    ) {
        private val names: Set<String>
        private val tasks: NamedTasks
        private val rules: TimedRules
        private val byLabel: Map<String, TimedRule>
        private val placed: Set<String>
        private val work = RulesWork(limit)

        /** What the rules read of the account besides the line. */
        private val named: Any = listOf(Named(state.tasks, state.lists, state.cells), state.periodKindStyles, state.periodCombinations, state.categories)

        init {
            val formal = formalOf(state.userRules)
            val written = elementRules(parse(formal))
            names = namesIn(formal)
            tasks = NamedTasks(state, written, names)
            rules = withPeriodRules(withTreeRules(written, tasks), tasks)
            byLabel = rules.rules.associateBy { it.label }
            placed = written.rules.flatMap { it.places() }.filter { it.second.sign > 0 }.mapTo(HashSet()) { it.first }
        }

        private class Taken(val startMillis: Long, val endMillis: Long, val items: List<Item>)

        /** The tasks, by what the rules the tree makes of them are called. */
        private val ofTree = tasks.of.keys.flatMap { name -> treeLabels(name).map { it to name } }.toMap()

        private val taken = ArrayList<Taken>()

        fun start() = taken.clear()

        /** Whether the rules can say anything of [items], edits: they put a name of theirs on the line, or keep out one they place. */
        private fun concerned(items: List<Item>, fromMillis: Long, untilMillis: Long): Boolean =
            Line(tasks, items, fromMillis, seconds(untilMillis, fromMillis)).claims.any { (it.value != null && it.kind in names) || it.kind in placed }

        /** [items], an edit that stands on [on], newer than those read after it. */
        fun take(on: List<TaskTimeRange>, items: List<Item>) {
            if (on.isEmpty()) return
            val from = on.minOf { it.startEpochMillis }
            val until = on.maxOf { it.endEpochMillis }
            val edits = items.map { it.copy(usersEdit = true) }
            if (concerned(edits, from, until)) taken += Taken(from, until, edits)
        }

        /** Of [on], the part where an edit older than those taken — [edit], its items on the stretches given — contradicts them. */
        fun givesWay(on: List<TaskTimeRange>, without: TaskId? = null, edit: (List<TaskTimeRange>) -> List<Item>): List<TaskTimeRange> {
            if (on.isEmpty() || taken.isEmpty()) return emptyList()
            val start = on.minOf { it.startEpochMillis }
            val end = on.maxOf { it.endEpochMillis }
            val near = taken.filter { it.startMillis <= end + reachMillis && start - reachMillis <= it.endMillis }
            if (near.isEmpty()) return emptyList()
            fun items(where: List<TaskTimeRange>) = edit(where).map { it.copy(usersEdit = true) }
            val whole = items(on)
            if (!concerned(whole, start, end)) return emptyList()
            val from = minOf(start, near.minOf { it.startMillis }) - reachMillis - 1_000L
            val until = maxOf(end, near.maxOf { it.endMillis }) + reachMillis + 1_000L
            val around = others(from, until, without)
            val newer = near.flatMap { it.items }
            val before = read(around + newer, from, until)
            val alone = read(around + whole, from, until)
            var left = on
            var steps = 0
            while (left.isNotEmpty()) {
                val own = left.fold(IntervalSet.EMPTY) { a, t -> a or IntervalSet.of(Interval.of(seconds(t.startEpochMillis, from), seconds(t.endEpochMillis, from), true, false)) }
                val bad = against(read(around + newer + items(left), from, until), before, alone, own)
                val next = SchedulerDomain.subtractRegions(left, spansOf(bad, from, until))
                if (next == left) break
                left = if (++steps < GIVING_WAY_STEPS) next else emptyList()
            }
            return SchedulerDomain.subtractRegions(on, left)
        }

        private fun read(items: List<Item>, fromMillis: Long, untilMillis: Long): Reading {
            val key = ReadingKey(state.userRules, named, items, fromMillis, untilMillis)
            readings.firstOrNull { it.key == key }?.let {
                work.spend(it.cost)
                return it.answer
            }
            val before = work.spent
            val until = seconds(untilMillis, fromMillis)
            val line = Line(tasks, items, fromMillis, until, lived = true)
            // (what the tree says of a block of the user's — which of two is there, or both sharing the width — is for the levels to
            // read, [TimelineLevels]: here, of what their rules bring)
            val theirs = line.claims.filter { (it.value ?: Rational.ZERO).sign > 0 }.groupBy { it.kind }.mapValues { (_, on) -> on.fold(IntervalSet.EMPTY) { a, it -> a or it.region } }
            val asked = evaluateTimed(rules, lineOf(line.given), line.claims, Pos.ZERO, until, null, work).asked
            val out =
                Reading(
                    asked.mapNotNull { ask ->
                        val here = ofTree[ask.label]?.let(theirs::get) ?: return@mapNotNull ask
                        val where = ask.where - here
                        val lost = ask.lost - here
                        if (where.isEmpty && lost.isEmpty) null else Asked(ask.label, ask.kind, ask.value, where, lost, ask.by, ask.place)
                    },
                )
            readings = (listOf(Kept(key, out, work.spent - before)) + readings).take(READINGS_KEPT)
            return out
        }

        private operator fun <K> Map<K, IntervalSet>.invoke(key: K): IntervalSet = this[key] ?: IntervalSet.EMPTY

        /**
         * Of [own] — an edit's stretches —, where it contradicts the newer ones: [both] is the line with all of them, [before]
         * without it, [alone] with it only (what it says against itself, or against what no edit asks for, is nobody's to win).
         */
        private fun against(both: Reading, before: Reading, alone: Reading, own: IntervalSet): IntervalSet {
            var bad = IntervalSet.EMPTY
            for (ask in both.asked) {
                val key = both.keyOf(ask)
                val lost = ask.lost - before.lost(key) - alone.lost(key)
                if (lengthMillis(lost) == 0L) continue
                // The newer ones ask for it, and this one keeps it out; or this one does, and they do.
                bad = bad or (lost and before.where(key) and own)
                val its = lost - before.where(key)
                if (lengthMillis(its) > 0L) bad = bad or drawnBack(both, before, ask, its, own, CONSEQUENCES)
            }
            for ((kind, where) in both.torn) {
                val here = where - before.torn(kind) - alone.torn(kind)
                if (lengthMillis(here) == 0L) continue
                for (ask in both.asked) if (ask.kind == kind) {
                    val its = (ask.where and here) - before.where(both.keyOf(ask))
                    if (lengthMillis(its) > 0L) bad = bad or drawnBack(both, before, ask, its, own, CONSEQUENCES)
                }
            }
            return bad
        }

        /** Where [own] gives way so that [ask], which is there because of it, asks nothing on [where] any more. */
        private fun drawnBack(both: Reading, before: Reading, ask: Asked, where: IntervalSet, own: IntervalSet, further: Int): IntervalSet {
            val rule = byLabel.getValue(ask.label)
            val zone = givingWay(ask, endsRead(rule), where)
            (zone and own).let { if (lengthMillis(it) > 0L) return it }
            // (what its left side is met on is itself asked for because of the edit)
            if (further > 0) {
                val names = askedKinds(rule)
                val out = both.asked.filter { it.value.sign > 0 && it.kind in names }.fold(IntervalSet.EMPTY) { a, cause ->
                    val its = (cause.where and zone) - before.where(both.keyOf(cause))
                    if (lengthMillis(its) == 0L) a else a or drawnBack(both, before, cause, its, own, further - 1)
                }
                if (out.isNotEmpty()) return out
            }
            return own
        }
    }

    /**
     * *"Mode rules win over user edits"*: of [blocks], the user's at the chip — the newest edit first —, those the mode rules cannot be
     * with there, in [mode] with the user's modes [on]. The newest that can be with what the modes ask stay. [items]: the line with the
     * blocks given. What the rules ask that no block of theirs is against (a night's, a period's nobody states) is nobody's to give.
     */
    fun refusedByTheMode(
        state: SchedulerState, blocks: List<org.example.project.scheduler.model.TaskPanel>, items: (List<org.example.project.scheduler.model.TaskPanel>) -> List<Item>,
        nowMillis: Long, untilMillis: Long, mode: Int, on: List<LineMode>, limit: Long,
    ): List<org.example.project.scheduler.model.TaskPanel> {
        if (blocks.isEmpty()) return emptyList()
        val work = RulesWork(limit)
        try {
            val formal = formalOf(state.userRules)
            val modes = modesRead(state.userRules, mode, on)
            if (formal.isBlank() || modes.isEmpty()) return emptyList()
            val until = seconds(untilMillis, nowMillis)
            val here = IntervalSet.of(Interval.of(Pos.ZERO, until, true, false))
            fun reader(of: List<String>): (List<Item>) -> Set<Any> {
                val written = rulesIn(state, formal, of)
                val tasks = NamedTasks(state, written, namesIn(formal))
                val rules = withPeriodRules(withTreeRules(written, tasks), tasks)
                return { its ->
                    val line = Line(tasks, its, nowMillis, until, lived = true)
                    val reading = Reading(evaluateTimed(rules, lineOf(line.given + TimedItem(IN_MODE, Pos.ZERO, until, PERCENT_100)), line.claims, Pos.ZERO, until, null, work).asked)
                    fun at(on: Map<out Any, IntervalSet>): Set<Any> = on.filterValues { lengthMillis(it and here) > 0L }.keys
                    at(reading.lost) + at(reading.torn)
                }
            }
            val inTheMode = reader(modes)
            val inNone = reader(emptyList())
            // (what the user's blocks are against without the mode is between their edits: [Edits])
            fun against(kept: List<org.example.project.scheduler.model.TaskPanel>): Set<Any> = items(kept).let { inTheMode(it) - inNone(it) }
            val nobodys = against(emptyList())
            if ((against(blocks) - nobodys).isEmpty()) return emptyList()
            val kept = ArrayList<org.example.project.scheduler.model.TaskPanel>()
            return blocks.filterNot { b -> (against(kept + b) - nobodys).isEmpty().also { if (it) kept += b } }
        } catch (e: IllegalArgumentException) {
            org.example.project.scheduler.platform.Diagnostics.log("user rules: the mode's not evaluated at the chip: ${e.message}")
        } catch (e: IllegalStateException) {
            org.example.project.scheduler.platform.Diagnostics.log("user rules: the mode's not evaluated at the chip: ${e.message}")
        }
        return emptyList()
    }

    /** How many times an edit is read again as it gives way ([Edits]), and through how many rules in a row what it asks is followed. */
    private const val GIVING_WAY_STEPS: Int = 24
    private const val CONSEQUENCES: Int = 6

    /** [rules] with the periods they place that turn a task they name away: one is not on the line with the other. */
    private fun withPeriodRules(rules: TimedRules, tasks: NamedTasks): TimedRules {
        val inPeriods = TreeConstraints.tasksInPeriods(tasks.state)
        val added = tasks.kindsPlaced.mapNotNull { kind ->
            val out = tasks.leaves.filter { (name, leaves) ->
                val inside = tasks.inside(name)
                leaves.isNotEmpty() && leaves.all { id -> inPeriods[id]?.let { tasks.refuses(it, kind, inside) } == true }
            }.keys
            if (out.isEmpty()) null
            else TimedRule("${showKind(kind)} turns them away", Atom(kind), emptyList(), Places(out.map { TimedPlace(it, Rational.ZERO, Ref("p"), null) }))
        }
        return if (added.isEmpty()) rules
        else TimedRules(rules.rules + added, rules.durations, rules.restricted, rules.goals, rules.start, rules.given, rules.percent, rules.kept)
    }

    /** The last conflict told ([Diagnostics][org.example.project.scheduler.platform.Diagnostics]): a plan reads the same rules many times. */
    private var told: String? = null

    private fun evaluate(
        state: SchedulerState, formal: String, items: List<Item>, nowMillis: Long, untilMillis: Long, modes: List<String>,
        work: RulesWork, pulledBack: List<PulledBack> = emptyList(), unplanned: List<Item>? = null,
        withoutBreaks: List<Item>? = null, kinds: List<String> = emptyList(),
    ): Outputs {
        val rules = rulesIn(state, formal, modes)
        val tasks = NamedTasks(state, rules, namesIn(formal))
        val until = seconds(untilMillis, nowMillis)
        val ahead = IntervalSet.of(Interval.of(Pos.ZERO, until, true, false))
        val lasting = if (parse(formal).modeRules.isEmpty()) emptyList() else listOf(TimedItem(IN_MODE, Pos.ZERO, until, PERCENT_100))
        val names = tasks.of.keys
        fun isPeriod(name: String) = kindOfElement(state, name) != null
        fun on(where: IntervalSet): List<Pair<Long, Long>> =
            where.intervals.mapNotNull { iv ->
                val a = millis(iv.lo, nowMillis, untilMillis)
                val b = millis(iv.hi, nowMillis, untilMillis)
                if (b > a) a to b else null
            }
        /** The periods [asked] puts on the line. */
        fun periodsOf(asked: List<Asked>): List<TimedItem> =
            asked.filter { isPeriod(it.kind) && it.value.sign > 0 }
                .flatMap { p -> p.where.intervals.map { TimedItem(p.kind, it.lo, if (it.hi.isFinite) it.hi + Pos.EPS else it.hi, p.value) } }

        val wholeLine = Line(tasks, items, nowMillis, until, deciding = kinds)
        // **Read on the whole line** (R43), the runs the plan made included.
        val whole = evaluateTimed(rules, lineOf(wholeLine.given + wholeLine.runItems + lasting), wholeLine.claims, Pos.ZERO, until, null, work, Planned(names, wholeLine.runs.isNotEmpty()))
        // **The rules read at one position**: what a run of the plan asks there of itself is no demand on the plan — where the
        // run is not, nothing asks — but says who may run there at all. So what they demand is read on the line without its
        // runs, with what the other rules put there because of them.
        val here = onePositionRules(rules)
        val hereLabels = here.rules.mapTo(HashSet()) { it.label }
        val afarOnIt = whole.asked.filter { it.label !in hereLabels }
        // What the runs of the plan bring at their own place.
        val byRuns = HashMap<String, IntervalSet>()
        val breaks = BreaksRead(tasks, if (withoutBreaks == null) emptyList() else items - withoutBreaks.toSet(), nowMillis, kinds, until)

        fun readHere(line: Line, lineHere: TimedLine) = evaluateTimed(here, lineHere, line.claims, Pos.ZERO, until, null, work, Planned(names, made = false))

        /** Where a period of each of [kinds] cannot be ([Outputs.keptOut]) on [line], [asks] being what is asked at a distance of it, and [at] what is of [lineHere]. */
        fun keptOut(line: Line, asks: Asks, lineHere: TimedLine, at: TimedResult?): Map<String, List<TaskTimeRange>> {
            val able = kinds.filter { canKeepOut(rules, tasks, it) }
            if (able.isEmpty()) return emptyMap()
            // (what a run of the plan asks is no reason)
            val firm = asks.firm.map { it.ask }
            val same = periodsOf(asks.ofRuns).isEmpty()
            val firmLine = if (same) lineHere else lineOf(line.given + periodsOf(firm) + lasting)
            val firmAt = if (same || here.rules.isEmpty()) at else readHere(line, firmLine)
            val may = HashMap<Pair<Set<String>, Set<String>>, IntervalSet>()
            return able.associateWith { kind ->
                val its = tasks.namesOf(kind)
                var no = if (whyNever(state, formal, modes, kind) != null) ahead else IntervalSet.EMPTY
                if (its.isNotEmpty() && here.rules.isNotEmpty()) {
                    val turned = tasks.turnedAwayBy(kind)
                    no = no or (ahead - may.getOrPut(its to turned) { standing(here, firmLine, line.claims, turned, listOf(its), ahead, work = work).single().where })
                }
                for (ask in firmAt?.asked.orEmpty()) if (ask.label in hereLabels && tasks.against(kind, ask)) no = no or (ask.where - ask.lost)
                for (f in asks.firm) if (tasks.against(kind, f.ask) && asks.around(f) == null) no = no or (f.ask.where - f.lost - breaks.before(f.cause, f.ask))
                spansOf(no and ahead, nowMillis, untilMillis)
            }
        }

        /** What the rules ask of [line], [afar] being what they do at a distance of it; [breaksAside]: the line without the breaks ahead ([Outputs.underTheBreaks]). */
        fun answer(line: Line, afar: List<Asked>, breaksAside: Boolean): Outputs {
            val lineHere = lineOf(line.given + periodsOf(afar) + lasting)
            val at =
                when {
                    here.rules.isEmpty() -> null
                    !breaksAside && line.runs.isEmpty() && afar.all { it.value.sign == 0 || isPeriod(it.kind) } -> whole
                    else -> readHere(line, lineHere)
                }
            val given = lineOf(line.given)
            val nobodys =
                if (unplanned == null) given
                else lineOf(unplanned.filter { it.present && it.taskId == null }.map { TimedItem(it.element, seconds(it.startMillis, nowMillis), seconds(it.endMillis, nowMillis), PERCENT_100) })
            val asks = Asks(tasks, line, given, nobodys, rules, breaks, isPeriod = ::isPeriod)
            for (ask in at?.asked.orEmpty()) if (ask.label in hereLabels) asks.take(ask)
            asks.settle(afar)
            val (required, refused) = asks.taken.partition { it.value.sign > 0 }

            val periods = ArrayList<RestrictivePeriod>()
            val blocks = ArrayList<PlanBlock>()
            val brought = ArrayList<RestrictivePeriod>()
            for (name in required.map { it.kind }.filter(::isPeriod).distinct()) {
                val kind = kindOfElement(state, name)!!
                val asked = required.where(name)
                val missing = asked - all(given[name])
                // (a break is there whole or it is none: a piece of one would bring another onto it)
                val laid = if (kind in PeriodKinds.BREAK_KINDS) IntervalSet.of(asked.intervals.filter { (IntervalSet.of(it) and missing).isNotEmpty() }) else missing
                for ((a, b) in on(laid)) periods += RestrictivePeriod(a, b, kind, name)
            }
            asks.keepWhatTheBreaksRead(pulledBack.map { b -> Triple(seconds(b.startMillis, nowMillis), seconds(b.endMillis, nowMillis), seconds(b.dueMillis, nowMillis)) })
            if (!breaksAside) {
                val ofRuns = whole.asked.filter { it.label in hereLabels && it.value.sign > 0 && isPeriod(it.kind) }
                for (name in ofRuns.map { it.kind }.distinct()) byRuns[name] = ofRuns.where(name) - required.where(name)
            }
            for ((name, where) in byRuns) for ((a, b) in on(where - required.where(name) - all(given[name]))) brought += RestrictivePeriod(a, b, kindOfElement(state, name)!!, name)
            for (name in refused.map { it.kind }.distinct()) {
                // `no "B"`: the same period a removal leaves (`calendar requirements.md`), refusing B alone.
                val kinds = kindOfElement(state, name)?.let { listOf(PeriodKinds.noPeriodKind(it)) } ?: tasks.of[name].orEmpty().map(PeriodKinds::noTaskKind)
                for ((a, b) in on(refused.where(name))) for (k in kinds) periods += RestrictivePeriod(a, b, k, "no $name")
            }
            // Who may run where a task is required: whoever stands for it, whatever the period the rule itself puts it in.
            val demanded = ArrayList<Pair<Set<TaskId>, IntervalSet>>()
            for ((key, asked) in required.filter { !isPeriod(it.kind) }.groupBy { it.kind to it.value }) {
                val (kind, value) = key
                val where = asked.fold(IntervalSet.EMPTY) { a, p -> a or p.where }
                val operands = operandsOf(kind).filter { it in names }
                val members = operands.flatMapTo(LinkedHashSet()) { tasks.leaves.getValue(it) }
                demanded += members to where
                val planned = members.filterTo(LinkedHashSet()) { SchedulerDomain.isPlaceableTask(state, it) }
                if (value == PERCENT_100 && planned.isNotEmpty()) {
                    val only = OnlyTasks(planned, operands.flatMapTo(LinkedHashSet()) { tasks.inside(it) })
                    for ((a, b) in on(where)) periods += RestrictivePeriod(a, b, PeriodKinds.ONLY_TASKS, operands.joinToString(" or "), only = only)
                    continue
                }
                val task = planned.firstOrNull() ?: members.firstOrNull() ?: operands.firstNotNullOfOrNull { tasks.of.getValue(it).firstOrNull() } ?: continue
                val missing = where - (operands.firstOrNull()?.let { given[it]?.get(value) } ?: IntervalSet.EMPTY)
                for ((a, b) in on(missing)) blocks += PlanBlock(task, a, b, (value.num.toDouble() / value.den / 100.0).coerceIn(0.0, 1.0))
            }
            // R44: *"'reserved: E' means the generated script places E only where the right side of a rule requires it"*. A
            // task is otherwise the plan's to lay wherever it may run, so a reserved one is refused everywhere the rules do not
            // require it — the same period a removal leaves, "no B". A reserved period kind needs nothing: the plan lays a
            // period only where a rule or the user does.
            for (name in rules.restricted.keys) {
                val leaves = tasks.leaves[name] ?: continue
                val asked = demanded.filter { (members, _) -> members.any { it in leaves } }.fold(IntervalSet.EMPTY) { a, d -> a or d.second }
                for ((a, b) in on(ahead - asked)) for (task in tasks.of.getValue(name)) periods += RestrictivePeriod(a, b, PeriodKinds.noTaskKind(task), "reserved \"$name\"")
            }
            if (here.rules.isNotEmpty() && names.isNotEmpty()) {
                // *"R can be chosen when R, together with everything the rules then require because of it, can be on the line without
                // breaking a rule"*: where a run of each task may be, against where one of a task the rules do not name may.
                val leaves = SchedulerDomain.schedulableLeaves(state).associateWith { tasks.namesWith(it) }.filterValues { ways -> ways.none { it.isEmpty() } }
                val sets = listOf(emptySet<String>()) + leaves.values.flatten().distinct()
                val stands = sets.zip(standing(here, lineHere, line.claims, names, sets, ahead, work = work)).toMap()
                val free = stands.getValue(emptySet()).where
                val out = LinkedHashMap<IntervalSet, MutableSet<TaskId>>()
                for ((task, ways) in leaves) {
                    val no = free - ways.fold(IntervalSet.EMPTY) { a, way -> a or stands.getValue(way).where }
                    if (no.isNotEmpty()) out.getOrPut(no) { LinkedHashSet() } += task
                }
                for ((where, who) in out) for ((a, b) in on(where)) periods += RestrictivePeriod(a, b, PeriodKinds.NO_TASKS, "the rules", without = who)
            }
            fun naming(zones: List<Pair<Set<TaskId>, IntervalSet>>, label: String) =
                zones.flatMap { (who, where) -> on(where).map { (a, b) -> RestrictivePeriod(a, b, PeriodKinds.NO_TASKS, label, without = who) } }
            for ((who, where) in asks.standing) for ((a, b) in on(where)) periods += RestrictivePeriod(a, b, PeriodKinds.ONLY_TASKS, "the rules", only = OnlyTasks(who))
            periods += naming(asks.edges, "the rules")
            val withdrawn = naming(asks.withdrawn, "the rules")
            // (right after a position: from the next millisecond on. Begun at that position itself, a break would go back by one at each reading)
            fun from(p: Pos) = millis(p, nowMillis, untilMillis) + if (p.k > 0L && p >= Pos.ZERO) 1L else 0L
            // (asked of the line the breaks are placed on; what they ask themselves, of the one they are on)
            val readForThem = breaksAside || breaks.all.isEmpty()
            return Outputs(
                periods + withdrawn, blocks, brought, withdrawn, asks.unmetMillis,
                keptOut = if (readForThem) keptOut(line, asks, lineHere, at) else emptyMap(),
                keptAround =
                    if (!breaksAside) emptyList()
                    else asks.firm.flatMap { f -> asks.around(f)?.let { (from, to) -> kinds.filter { tasks.against(it, f.ask) }.map { KeptAround(f.cause!!.kind, it, from, to) } }.orEmpty() }.distinct(),
                unfit =
                    if (readForThem) emptyList()
                    else asks.firm.mapNotNull { f -> breaks.unfit(f, asks)?.let { Unfit(it.kind, from(it.lo), millis(it.hi, nowMillis, untilMillis), beforeIt = lengthMillis(f.lost) == 0L) } }
                        .filter { it.endMillis > it.startMillis },
            )
        }

        val onIt = answer(wholeLine, afarOnIt, breaksAside = false)
        if (breaks.all.isEmpty()) return onIt
        val besidesThem = afarOnIt.mapNotNull { ask ->
            val its = breaks.causeOf(ask) ?: return@mapNotNull ask
            val where = ask.where - (breaks.theirs and IntervalSet.of(ask.by))
            if (where.isEmpty && ask.lost.isEmpty) null else Asked(ask.label, ask.kind, ask.value, where, ask.lost, ask.by, ask.place)
        }
        return onIt.copy(underTheBreaks = answer(Line(tasks, withoutBreaks!!, nowMillis, until, deciding = kinds), besidesThem, breaksAside = true))
    }

    /**
     * The breaks ahead of the chip on the line the rules are read on, which are to be placed by what they say ([Outputs.underTheBreaks]), or what else the
     * default rules place where it can be: the periods of [kinds] in [items].
     */
    private class BreaksRead(private val tasks: NamedTasks, items: List<Item>, nowMillis: Long, kinds: List<String>, val until: Pos) {
        class Break(val kind: String, val lo: Pos, val hi: Pos)

        private val config = tasks.state.periodKindConfig
        val all: List<Break> =
            items.mapNotNull { i ->
                val kind = if (i.taskId == null) kindOfElement(tasks.state, i.element) else null
                if (kind in kinds) Break(kind!!, seconds(i.startMillis, nowMillis), seconds(i.endMillis, nowMillis)) else null
            }
        /** How long each of the breaks is, whole. */
        val lengths: Map<String, Long> =
            if (all.isEmpty()) emptyMap() else SchedulerDomain.dynamicPeriodSpecs(tasks.state.eyeBreaks).associate { DynamicPeriods.breakKind(it.label) to it.durationMillis }
        val theirs: IntervalSet = all.fold(IntervalSet.EMPTY) { a, b -> a or b.on }
        private val Break.on: IntervalSet get() = IntervalSet.of(Interval.of(lo, hi, true, false))
        private val about: Map<String, Set<String>> = if (all.isEmpty()) emptyMap() else tasks.rules.rules.associate { r -> r.label to askedKinds(r).mapNotNullTo(HashSet()) { kindOfElement(tasks.state, it) } }

        /** The break [ask] is asked because of. */
        fun causeOf(ask: Asked): Break? {
            if (all.isEmpty()) return null
            val kinds = about.getValue(ask.label)
            return all.firstOrNull { b -> ask.by.lo <= b.lo && b.lo < ask.by.hi && config.kindsOf(b.kind).any { it in kinds } }
        }

        /** The breaks that come before [cause] where what [ask] asks because of it is, and that it would keep out. */
        private fun first(cause: Break?, ask: Asked): List<Break> =
            if (cause == null) emptyList()
            else all.filter { b -> (b.lo < cause.lo || b.lo == cause.lo && b.hi > cause.hi) && tasks.against(b.kind, ask) && lengthMillis(b.on and ask.where) > 0L }

        /** Where they are in it. */
        fun before(cause: Break?, ask: Asked): IntervalSet = first(cause, ask).fold(IntervalSet.EMPTY) { a, b -> a or (b.on and ask.where) }

        /**
         * Where the break [firm] is asked because of cannot begin: around there, from where what it asks meets what keeps it out of the line
         * ([Asks.startOf]) until that is passed ([Asks.endOf]). Both ways: a break that cannot be where it is due comes sooner.
         */
        fun unfit(firm: Asks.Firm, asks: Asks): Break? {
            val cause = firm.cause ?: return null
            val first = first(cause, firm.ask)
            val lost = lengthMillis(firm.lost) > 0L
            if (!lost && first.isEmpty()) return null
            val passed = listOfNotNull(if (lost) asks.endOf(firm) else null, first.maxOfOrNull { it.hi }).max()
            val whole = firm.ask.where or firm.lost
            val met = listOfNotNull(if (lost) asks.startOf(firm) else null, first.minOfOrNull { it.lo }).min()
            val from = if (met.isFinite && whole.sup().isFinite) minOf(cause.lo, cause.lo - (whole.sup() - met) + Pos.EPS) else cause.lo
            return Break(cause.kind, from, if (passed.isFinite) cause.lo + (passed - whole.inf()) else Pos.INF)
        }
    }

    /**
     * **What the rules that read further than one position ask of a plan** (`"Read" → "Write" on [r, r + 30min]`), decided
     * together: what a run of the plan makes them ask moves with it, so a plan made for it alone would move the run and be
     * asked something else. A run is therefore kept where it is with what it asks — taken from the chip on, so each
     * reading settles at least what comes first — and one the consequences of which cannot be draws back ([givingWay]):
     * *"R can be chosen when R, together with everything the rules then require because of it, can be on the line"*. They
     * cannot be where the user's edits keep them out, where they are past, where what was taken before them refuses them, and
     * where it requires another task. Nor is a run worth a period that leaves to nobody the time another task could have
     * ([dear]): *"Minimize "inactivity" as much as possible. This optimization goal has absolute priority over the next ones"*.
     * Such a task is laid where that period falls in a time that is nobody's anyway ([Room]).
     */
    private class Asks(
        val tasks: NamedTasks, val line: Line, val given: TimedLine,
        /** The periods before the plan lays any run ([outputs]). */
        val unplanned: TimedLine,
        rules: TimedRules, val breaks: BreaksRead, val isPeriod: (String) -> Boolean,
    ) {
        /** A rule, the kinds its left side reads, and the ends of the stretch it is met on that its right side does. */
        private inner class Read(val rule: TimedRule) {
            val asks = askedKinds(rule)
            val ends = endsRead(rule)

            /** Where what it asks goes with whatever run its left side is met on. */
            val anyEnd = ends.isEmpty() || !plain(rule.base)
        }

        private val byLabel = rules.rules.associate { it.label to Read(it) }
        private val past = IntervalSet.of(Interval.of(Pos(Rational.of(-PAST_MILLIS / 1000L)), Pos.ZERO, true, false))
        private val inPeriods by lazy { TreeConstraints.tasksInPeriods(tasks.state) }

        /** What the plan is to be made for. */
        val taken = ArrayList<Asked>()

        /** What is asked at a distance whatever the plan is, what of it cannot be, and the break ahead it is asked because of. */
        class Firm(val ask: Asked, val lost: IntervalSet, val cause: BreaksRead.Break?)

        val firm = ArrayList<Firm>()

        /** What is asked at a distance because of a run of the plan. */
        val ofRuns = ArrayList<Asked>()

        private val around = HashMap<String, Pair<Long, Long>?>()

        /**
         * From when to when after its start the break [firm] is asked because of asks for it: where every break of that kind does, wherever it is
         * ([Outputs.keptAround]). Null where that is of this one alone.
         */
        fun around(firm: Firm): Pair<Long, Long>? {
            if (firm.cause == null || breaks.lengths.isEmpty()) return null
            return around.getOrPut(firm.ask.label + "\n" + firm.ask.kind) {
                if (byLabel[firm.ask.label]?.rule?.base !is Atom || firm.ask.place?.domains?.isEmpty() != true) return@getOrPut null
                // (read on one that is whole, and not cut by the chip or by the end of what is read)
                this.firm.filter { it.ask.label == firm.ask.label && it.ask.kind == firm.ask.kind }.firstNotNullOfOrNull { f ->
                    val cause = f.cause ?: return@firstNotNullOfOrNull null
                    val on = (f.ask.where or f.lost).intervals.singleOrNull() ?: return@firstNotNullOfOrNull null
                    val length = breaks.lengths[cause.kind]
                    if (length == null || spanMillis(cause.lo, cause.hi) != length || !on.hi.isFinite || on.lo <= Pos.ZERO || on.hi >= breaks.until) null
                    else (spanMillis(cause.lo, on.lo) to spanMillis(cause.lo, on.hi)).takeIf { (from, to) -> to <= 0 || from >= length }
                }
            }
        }

        /** Who stands where: the runs what was taken comes from, whoever of the name the rule reads. */
        val standing = ArrayList<Pair<Set<TaskId>, IntervalSet>>()

        /** Right before and right after them, where the same name would make another stretch of theirs, and wherever a [Room] is not. */
        val edges = ArrayList<Pair<Set<TaskId>, IntervalSet>>()
        val withdrawn = ArrayList<Pair<Set<TaskId>, IntervalSet>>()
        var unmetMillis = 0L

        /** Where one of some tasks must be ([Must]), where a task may not, and where a period is asked for and kept out. */
        private val must = ArrayList<Must>()
        private val mayNot = HashMap<TaskId, IntervalSet>()
        private val periods = HashMap<String, IntervalSet>()
        private val noPeriods = HashMap<String, IntervalSet>()

        private class Must(val who: Set<TaskId>, val on: IntervalSet) {
            private val lo = on.intervals.first().lo
            private val hi = on.intervals.last().hi

            fun meets(iv: Interval): Boolean = iv.hi >= lo && iv.lo <= hi

            fun meets(where: IntervalSet): Boolean = where.isNotEmpty() && where.intervals.last().hi >= lo && where.intervals.first().lo <= hi
        }

        private fun leaves(kind: String): Set<TaskId> = operandsOf(kind).flatMapTo(LinkedHashSet()) { tasks.leaves[it].orEmpty() }

        private operator fun HashMap<String, IntervalSet>.plusAssign(add: Pair<String, IntervalSet>) {
            this[add.first] = (this[add.first] ?: IntervalSet.EMPTY) or add.second
        }

        fun take(ask: Asked) {
            taken += ask
            if (ask.where.isEmpty) return
            if (isPeriod(ask.kind)) (if (ask.value.sign == 0) noPeriods else periods) += ask.kind to ask.where
            val who = leaves(ask.kind)
            if (ask.value.sign == 0) for (task in who) mayNot[task] = (mayNot[task] ?: IntervalSet.EMPTY) or ask.where
            else if (ask.value == PERCENT_100 && who.isNotEmpty()) must += Must(who, ask.where)
        }

        /** Where [task] cannot be for what was taken: refused there, or a period it may not be in ([inside] aside). */
        private fun barred(task: TaskId, inside: Set<String>): IntervalSet {
            var no = mayNot[task] ?: IntervalSet.EMPTY
            val it = inPeriods[task] ?: return no
            for ((kind, on) in periods) if (tasks.refuses(it, kind, inside)) no = no or on
            return no
        }

        /**
         * The runs of the plan [ask] comes from: none where what is there whatever the plan is its reason — where the end
         * of the stretch it moves with is no run's of the plan, too.
         */
        private fun runsOf(ask: Asked): List<Line.Run> {
            val rule = byLabel.getValue(ask.label)
            val runs = line.runsAt(ask.by).filter { run -> run.names.any { it in rule.asks } || tasks.broughtBy(run.names).any { it in rule.asks } }
            val moves = rule.anyEnd || ("l" in rule.ends && runs.any { it.on.lo <= ask.by.lo }) || ("r" in rule.ends && runs.any { it.on.hi >= ask.by.hi })
            return if (moves) runs else emptyList()
        }

        /** Every task that puts on the line what the rule of [ask] reads of [run]. */
        private fun standingFor(ask: Asked, run: Line.Run): Set<TaskId> {
            val asks = byLabel.getValue(ask.label).asks
            return run.names.filter { it in asks }.flatMapTo(LinkedHashSet()) { tasks.leaves.getValue(it) }.ifEmpty { setOf(run.task) }
        }

        /** What of [ask] cannot be: [ofARun] of the plan, it takes nothing off the line, a break included (*"with a bigger priority than the optimization goals"*). */
        private fun outOfReach(ask: Asked, ofARun: Boolean = false): IntervalSet {
            val who = leaves(ask.kind)
            var no = ask.lost
            fun and(where: IntervalSet) { no = no or (ask.where and where) }
            if (ask.value.sign == 0) {
                and(all(given[ask.kind]).let { if (ofARun) it else past and it })
                periods[ask.kind]?.let(::and)
                for (m in must) if (m.meets(ask.where) && who.containsAll(m.who)) and(m.on)
                return no
            }
            and(past - operandsOf(ask.kind).fold(IntervalSet.EMPTY) { a, it -> a or all(given[it]) })
            noPeriods[ask.kind]?.let(::and)
            if (who.isNotEmpty()) {
                val inside = operandsOf(ask.kind).flatMapTo(LinkedHashSet()) { tasks.inside(it) }
                and(who.map { barred(it, inside) }.reduce { a, b -> a and b })
                if (ask.value == PERCENT_100) for (m in must) if (m.meets(ask.where) && m.who.none { it in who }) and(m.on)
            }
            return no
        }

        /** Where what keeps out the last of what [firm] asks ends, past the end of it too. */
        fun endOf(firm: Firm): Pos {
            val last = firm.lost.sup()
            if (!last.isFinite || last < firm.ask.where.sup() || last >= line.until) return last + Pos.EPS
            val beyond = IntervalSet.of(Interval.of(last, line.until, true, false))
            val more = firm.ask.let { outOfReach(Asked(it.label, it.kind, it.value, beyond, beyond and line.keptOut(it.kind, it.value), it.by, it.place)) }
            return (more.intervals.firstOrNull { it.lo <= last + Pos.EPS }?.hi ?: last) + Pos.EPS
        }

        /** Where what keeps out the first of what [firm] asks begins, before the start of it too. */
        fun startOf(firm: Firm): Pos {
            val first = firm.lost.inf()
            if (!first.isFinite || first > firm.ask.where.inf() && !firm.ask.where.isEmpty || first <= Pos.ZERO) return first
            val before = IntervalSet.of(Interval.of(Pos.ZERO, first, true, false))
            val more = firm.ask.let { outOfReach(Asked(it.label, it.kind, it.value, before, before and line.keptOut(it.kind, it.value), it.by, it.place)) }
            return more.intervals.lastOrNull { it.hi + Pos.EPS >= first }?.lo ?: first
        }

        private val planned by lazy { SchedulerDomain.schedulableLeaves(tasks.state) }

        private val totals by lazy { TimeTotals.quantitiesOf(tasks.state, line.nowMillis) }

        /**
         * Whether [who] may be kept to [where] for a goal: a total of time ([TimeTotals]) is a constraint, which comes before
         * any, so what it still asks of them must fit there.
         */
        private fun mayBeKeptTo(who: Set<TaskId>, where: IntervalSet): Boolean = totals.all { total ->
            val on = Interval.make(seconds(maxOf(total.fromMillis, line.nowMillis), line.nowMillis), seconds(total.toMillis, line.nowMillis))
            total.members.none { it in who } || total.amountMillis - total.servedMillis <= (on?.let { lengthMillis(where and IntervalSet.of(it)) } ?: 0L)
        }

        private val keptOut = HashMap<TaskId, IntervalSet>()

        /** Where a period that is there whatever the plan turns [task] away. */
        private fun keptOut(task: TaskId): IntervalSet = keptOut.getOrPut(task) {
            val it = inPeriods[task] ?: return@getOrPut IntervalSet.EMPTY
            unplanned.filterKeys { kind -> isPeriod(kind) && tasks.refuses(it, kind) }.values.fold(IntervalSet.EMPTY) { a, by -> a or all(by) }
        }

        /** What of [on] no task but one of [who] could have. */
        private fun toNobodyElse(on: IntervalSet, who: Set<TaskId>): IntervalSet {
            var left = on
            for (task in planned) {
                if (left.isEmpty) return left
                if (task in who) continue
                left = left and (barred(task, emptySet()) or keptOut(task) or outside(task) or must.filter { task !in it.who && it.meets(on) }.fold(IntervalSet.EMPTY) { a, m -> a or m.on })
            }
            return left
        }

        /** Where [task] is not because no [Room] of its own is there. */
        private fun outside(task: TaskId): IntervalSet = rooms.firstOrNull { task in it.who }?.outside ?: IntervalSet.EMPTY

        private fun nobodyIn(kind: String): Boolean = planned.none { id -> inPeriods[id]?.let { tasks.refuses(it, kind) } == false }

        /**
         * The runs the totals of time need of the tasks no [Room] is enough for, those that cost the others the least first:
         * what is laid beyond them is laid for a goal.
         */
        private fun owed(ofRuns: List<Pair<Asked, List<Line.Run>>>): Set<Line.Run> {
            if (totals.isEmpty()) return emptySet()
            val costs = HashMap<Line.Run, Long>()
            for ((ask, runs) in ofRuns) {
                val who = runs.flatMapTo(LinkedHashSet()) { standingFor(ask, it) }
                if (rooms.any { it.who == who } || mayBeKeptTo(who, IntervalSet.EMPTY)) continue
                val cost = dear(ask, runs, who)?.let(::lengthMillis) ?: 0L
                for (run in runs) costs[run] = (costs[run] ?: 0L) + cost
            }
            val out = HashSet<Line.Run>()
            for (total in totals) {
                val on = IntervalSet.of(Interval.make(seconds(maxOf(total.fromMillis, line.nowMillis), line.nowMillis), seconds(total.toMillis, line.nowMillis)) ?: continue)
                var left = total.amountMillis - total.servedMillis
                fun of(run: Line.Run) = lengthMillis(IntervalSet.of(run.on) and on)
                val its = line.runs.filter { it.task in total.members }
                for (run in its) if (run !in costs || run in out) left -= of(run)
                for (run in its.filter { it in costs && it !in out }.sortedBy { costs.getValue(it).toDouble() / lengthMillis(IntervalSet.of(it.on)).coerceAtLeast(1L) }) {
                    if (left <= 0L) break
                    left -= of(run)
                    out += run
                }
            }
            return out
        }

        /** What [ask] leaves to nobody of the time another task could have, where that is more than its [runs] take of what no other could. */
        private fun dear(ask: Asked, runs: List<Line.Run>, who: Set<TaskId>): IntervalSet? {
            if (ask.value.sign == 0 || !isPeriod(ask.kind) || !nobodyIn(ask.kind)) return null
            val on = ask.where and AHEAD
            val cost = on - toNobodyElse(on, who)
            return cost.takeIf { lengthMillis(it) > runs.sumOf { run -> lengthMillis(toNobodyElse(IntervalSet.of(run.on), who)) } }
        }

        /**
         * Where a run of [who], which the rules leave a stretch to nobody after ("r") or before ("l"), costs no other task's
         * time: it goes up to one of those [ends] of a [windows] — what is between two stretches that are nobody's anyway, the
         * one asked for being in one of them — or it is where no other task could be ([open]).
         */
        private inner class Room(val who: Set<TaskId>, val ends: Set<String>, val windows: List<Interval>, val open: IntervalSet) {
            /** Where they are not. */
            val outside: IntervalSet = AHEAD - open - IntervalSet.of(windows)

            /** [runs], in one of the [windows], brought to its end — or to the plan's — with the others of theirs there: all of them, and where. */
            fun brought(runs: List<Line.Run>): Pair<List<Line.Run>, IntervalSet>? {
                val window = windows.firstOrNull { w -> runs.all { w.lo <= it.on.lo && it.on.hi <= w.hi } } ?: return null
                val end = minOf(window.hi, line.planEnd)
                val theirs = line.runsAt(window).filter { it.task in who }
                val length = Pos(theirs.fold(Rational.ZERO) { sum, it -> sum + it.on.length })
                val lo = if ("l" in ends) window.lo else maxOf(window.lo, end - length)
                val hi = if ("r" in ends) end else minOf(end, window.lo + length)
                return theirs to IntervalSet.of(Interval.of(lo, hi))
            }
        }

        /** [Room] of the tasks a rule asks such a stretch of, in so many words: `"Write" → "15min break" on [r, r + 15min]`. */
        private val rooms: List<Room> by lazy {
            class Asking(val who: Set<TaskId>, val end: String, val length: Rational)
            val asking = rules.rules.flatMap { r ->
                val name = (r.base as? Atom)?.takeIf { r.mode == null && r.windows.isEmpty() && !it.test(Rational.ZERO) }?.kind
                val who = tasks.leaves[name].orEmpty()
                (r.rhs as? Places)?.items.orEmpty().mapNotNull { place ->
                    val lo = place.on?.lo as? Ref
                    val hi = place.on?.hi as? Ref
                    if (who.isEmpty() || lo == null || hi == null || lo.name != hi.name || place.domains.isNotEmpty()) return@mapNotNull null
                    if (place.value.sign == 0 || !isPeriod(place.kind) || !nobodyIn(place.kind)) return@mapNotNull null
                    when {
                        lo.name == "r" && lo.off.sign >= 0 -> Asking(who, "r", hi.off)
                        lo.name == "l" && hi.off.sign <= 0 -> Asking(who, "l", -lo.off)
                        else -> null
                    }
                }
            }
            // (one after the other: where the first are not, theirs is the time of the next)
            val out = ArrayList<Room>()
            for ((who, asked) in asking.groupBy { it.who }) {
                val others = planned.filter { it !in who }
                if (others.isEmpty()) continue
                val nobodys = others.map { id -> out.firstOrNull { id in it.who }?.let { keptOut(id) or it.outside } ?: keptOut(id) }.reduce { a, b -> a and b } and AHEAD
                val after = asked.filter { it.end == "r" }.maxOfOrNull { it.length }
                val before = asked.filter { it.end == "l" }.maxOfOrNull { it.length }
                val between = (AHEAD - nobodys).intervals.filter { w ->
                    (after == null || nobodys.intervals.any { it.lo <= w.hi + Pos.EPS && w.hi + Pos(after) <= it.hi + Pos.EPS && w.hi < it.hi }) &&
                        (before == null || nobodys.intervals.any { it.hi >= w.lo - Pos.EPS && it.lo <= w.lo - Pos(before) && it.lo < w.lo })
                }
                val room = Room(who, asked.mapTo(HashSet()) { it.end }, between.filter { it.hi.isFinite }, nobodys)
                if (mayBeKeptTo(who, nobodys or IntervalSet.of(room.windows))) out += room
            }
            out
        }

        /** Whether what was taken lets [run] be where it is. */
        private fun stands(run: Line.Run): Boolean {
            val on = IntervalSet.of(run.on)
            val inside = tasks.broughtBy(run.names).flatMapTo(LinkedHashSet()) { kindOfElement(tasks.state, it)?.let(tasks.state.periodKindConfig::kindsOf).orEmpty() }
            return lengthMillis(barred(run.task, inside) and on) == 0L &&
                must.all { run.task in it.who || !it.meets(run.on) || lengthMillis(it.on and on) == 0L }
        }

        /** How long what [ask] asks is not so on the plan read. */
        private fun unmet(ask: Asked): Long {
            val who = leaves(ask.kind)
            val runs = IntervalSet.of(ask.where.intervals.flatMap(line::runsAt).filter { it.task in who }.map { it.on })
            val there = operandsOf(ask.kind).fold(runs) { a, it -> a or all(given[it]) }
            return lengthMillis(if (ask.value.sign == 0) ask.where and there else ask.where - there)
        }

        fun settle(all: List<Asked>) {
            val (firm, ofRuns) = all.map { it to runsOf(it) }.partition { it.second.isEmpty() }
            ofRuns.mapTo(this.ofRuns) { it.first }
            // (what the breaks ask, one after the other: the smallest $s$ is decided first)
            for ((ask, cause) in firm.map { it.first to breaks.causeOf(it.first) }.sortedBy { it.second?.lo ?: Pos.NEG_INF }) {
                val lost = outOfReach(ask)
                this.firm += Firm(ask, lost, cause)
                // (behind the chip, nothing is a script's to put right)
                val no = lost and AHEAD
                if (lengthMillis(no) > 0L) tell(ask, no)
                take(ask)
            }
            val moving = HashSet<Line.Run>()
            val dear = LinkedHashSet<Set<TaskId>>()
            val owed = owed(ofRuns)
            for ((ask, runs) in ofRuns.sortedBy { it.first.by.lo }) {
                // (a run that cannot stay is read again where the next plan puts it)
                if (runs.any { it in moving || !stands(it) }) {
                    unmetMillis += unmet(ask)
                    continue
                }
                val rule = byLabel.getValue(ask.label)
                val no = outOfReach(ask, ofARun = true)
                val lost = lengthMillis(no)
                // A run of a few seconds is not worth what it makes the rules ask: not one that goes on from what was lived.
                val sliver = ask.value.sign > 0 && ask.by.lo >= Pos.ZERO && lengthMillis(IntervalSet.of(ask.by)) < SLIVER_MILLIS && ask.by.hi < line.planEnd
                if (lost > 0L || sliver) {
                    unmetMillis += maxOf(lost, unmet(ask))
                    moving += runs
                    val zone = if (sliver) IntervalSet.UNIVERSE else givingWay(ask, rule.ends, no)
                    val parts = runs.map { it to (IntervalSet.of(it.on) and zone) }.filter { (_, on) -> lengthMillis(on) > 0L }
                    for ((run, on) in parts.ifEmpty { runs.map { it to IntervalSet.of(it.on) } }) withdrawn += standingFor(ask, run) to on
                    continue
                }
                val whoever = runs.flatMapTo(LinkedHashSet()) { standingFor(ask, it) }
                val room = rooms.firstOrNull { it.who == whoever }
                if (room != null && runs.any { lengthMillis(IntervalSet.of(it.on) and room.outside) > 0L }) {
                    unmetMillis += unmet(ask)
                    moving += runs
                    continue
                }
                val goesOn = "r" in rule.ends && ask.by.hi >= line.planEnd
                val cost = if (goesOn || runs.all { it in owed }) null else dear(ask, runs, whoever)
                if (cost != null) {
                    unmetMillis += unmet(ask)
                    moving += runs
                    val there = room?.brought(runs)
                    when {
                        room == null -> dear += whoever
                        there != null -> {
                            moving += there.first
                            must += Must(whoever, there.second)
                            standing += whoever to there.second
                        }
                        else -> withdrawn += whoever to givingWay(ask, rule.ends, cost)
                    }
                    continue
                }
                take(ask)
                for (run in runs) {
                    val who = standingFor(ask, run)
                    must += Must(who, IntervalSet.of(run.on))
                    standing += who to IntervalSet.of(run.on)
                    if (run.on.hi >= ask.by.hi) edges += who to IntervalSet.of(Interval.of(run.on.hi + Pos.EPS, run.on.hi + EDGE))
                    if (run.on.lo <= ask.by.lo) edges += who to IntervalSet.of(Interval.of(run.on.lo - EDGE, run.on.lo - Pos.EPS))
                }
            }
            for (room in rooms) {
                // (where they are in a window, they are nowhere else in it: that would cost the others what it does not there)
                val there = standing.filter { it.first == room.who }.fold(IntervalSet.EMPTY) { a, s -> a or s.second }
                val kept = room.open or IntervalSet.of(room.windows.flatMap { w -> (there and IntervalSet.of(w)).takeIf { lengthMillis(it) > 0L }?.intervals ?: listOf(w) })
                edges += room.who to if (mayBeKeptTo(room.who, kept)) AHEAD - kept else room.outside
            }
            // (they are where it costs no other task's time, and nowhere else: moved, it would cost as much there)
            for (who in dear) {
                val there = standing.filter { (whose, _) -> whose.any { it in who } }.fold(IntervalSet.EMPTY) { a, s -> a or s.second }
                if (mayBeKeptTo(who, there)) withdrawn += who to (AHEAD - there)
            }
        }

        /**
         * The breaks are placed by the stretches without "exhausting the eyes" (`default constraints and optimization goals.md`), so by
         * those a run of the plan brings (`"Read" → "no screen"`): where such a run moved, they would, and it with them. It
         * stays where it is too — but where it pulls a break back onto itself ([pulledBack]: the break's start, its end and
         * when it was due), which leaves it no room and the break no reason to be there: it is not there until the break is due.
         */
        fun keepWhatTheBreaksRead(pulledBack: List<Triple<Pos, Pos, Pos>>) {
            val config = tasks.state.periodKindConfig
            fun readByBreaks(kind: String) = kindOfElement(tasks.state, kind)?.let { k -> config.kindsOf(k).any(PeriodKinds::coversNoScreen) } == true
            val kinds = tasks.of.keys.associateWith { name -> tasks.broughtBy(setOf(name)).filterTo(LinkedHashSet(), ::readByBreaks) }
            for (kind in kinds.values.flatten().distinct()) {
                val names = kinds.filterValues { kind in it }.keys
                val who = names.flatMapTo(LinkedHashSet()) { tasks.leaves.getValue(it) }
                val on = line.runs.filter { run -> run.names.any { it in names } && stands(run) }.fold(IntervalSet.EMPTY) { a, run -> a or IntervalSet.of(run.on) }
                var gone = IntervalSet.EMPTY
                for ((start, end, due) in pulledBack) {
                    if (lengthMillis(on and IntervalSet.of(Interval.of(start, end))) > 0L) gone = gone or (on and IntervalSet.of(Interval.of(start, due, true, false)))
                }
                if (gone.isNotEmpty()) withdrawn += who to gone
                for (stretch in (on - gone).intervals) {
                    standing += who to IntervalSet.of(stretch)
                    edges += who to (IntervalSet.of(Interval.of(stretch.hi + Pos.EPS, stretch.hi + EDGE)) or IntervalSet.of(Interval.of(stretch.lo - EDGE, stretch.lo - Pos.EPS)))
                }
            }
        }

        private fun tell(ask: Asked, no: IntervalSet) {
            val message = "user rules: (${ask.label}) ${operandsOf(ask.kind).joinToString(" or ") { showKind(it) }} cannot be ${if (ask.value.sign == 0) "kept out" else "there"} on $no"
            if (message != told) org.example.project.scheduler.platform.Diagnostics.log(message)
            told = message
        }

        /** Whether a left side is about elements alone, whatever how long they last or what is near. */
        private fun plain(f: Formula): Boolean = when (f) {
            is Atom -> true
            is Not -> plain(f.f)
            is And -> f.parts.all { plain(it) }
            is Or -> f.parts.all { plain(it) }
            else -> false
        }
    }

    private val AHEAD: IntervalSet = IntervalSet.of(Interval.of(Pos.ZERO, Pos.INF, true, false))

    /** Under this long, a run is no reason for what the rules would ask because of it ([Asks]). */
    private const val SLIVER_MILLIS: Long = 60_000L

    /** From [lo] to [hi], both with an end. */
    private fun spanMillis(lo: Pos, hi: Pos): Long = (hi.x - lo.x).let { it.num * 1000L / it.den }

    /** How long [on] is; a day where it has no end. */
    private fun lengthMillis(on: IntervalSet): Long = on.intervals.sumOf { if (it.length.isFinite) it.length.num * 1000L / it.length.den else PAST_MILLIS }

    /** How much of a run's surroundings its own name is kept from ([Asks.edges]). */
    const val EDGE_MILLIS: Long = 1_000L
    private val EDGE: Rational = Rational.of(EDGE_MILLIS, 1000L)

    /** How far back what was lived is read as what a run ahead may ask of it: the day the line is read from. */
    private const val PAST_MILLIS: Long = 24L * 60 * 60 * 1000
}
