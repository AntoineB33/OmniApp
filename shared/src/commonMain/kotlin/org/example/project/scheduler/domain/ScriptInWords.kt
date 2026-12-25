package org.example.project.scheduler.domain

import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.ruleline.ChipIn
import org.example.project.scheduler.ruleline.ChipOn
import org.example.project.scheduler.ruleline.EditAction
import org.example.project.scheduler.ruleline.Edited
import org.example.project.scheduler.ruleline.Event
import org.example.project.scheduler.ruleline.Interval
import org.example.project.scheduler.ruleline.IntervalSet
import org.example.project.scheduler.ruleline.Op
import org.example.project.scheduler.ruleline.Pos
import org.example.project.scheduler.ruleline.Rational
import org.example.project.scheduler.ruleline.Region
import org.example.project.scheduler.ruleline.RerunAction
import org.example.project.scheduler.ruleline.Start
import org.example.project.scheduler.ruleline.TransitionCount
import org.example.project.scheduler.ruleline.Trigger
import org.example.project.scheduler.ruleline.parseFraction
import org.example.project.scheduler.state.SchedulerState

/** A text of the script that is not one, or an edit the app does not take: which line, and why. */
class ScriptRefused(val line: Int?, why: String) : IllegalArgumentException(if (line == null) why else "line $line: $why")

/**
 * **The generated script in force, in the words the user reads and edits it in** (`docs/scheduler/scheduler_requirements.md`:
 * *"The generated script is changed only when the generator finds a new one or the user edits it"*).
 *
 * It says what [ScriptOfPlan.scriptOf] does, instruction by instruction, with the names and the clock the user knows: an
 * element between quotation marks and what follows `//` a comment, as in the user's own rules; an instant as the device's
 * clock shows it, to the second; a duration after "from the chip" as `20s`, `5min`, `1h`. The instructions of one trigger
 * are written under one `if`, done from top to bottom.
 *
 * [textOf] writes, [read] reads: what one writes the other reads back to the same [Line]s. What an edited text changes, and
 * the plan's own instants its seconds stand for, are [ScriptEdit]'s.
 */
object ScriptInWords {
    /** When an instruction is done. */
    sealed interface When {
        /** The chip is at or after [millis] (before [until], when given). */
        data class From(val millis: Long, val until: Long? = null) : When

        /** The user acts while the chip is on the break [kind]. */
        data class ActionIn(val kind: String) : When

        data object ModeTransition : When

        /** The user edits what the rules read. */
        data object RulesEdited : When

        data object ProgramStarts : When
    }

    /** What an instruction does. */
    sealed interface Does {
        data object RunGenerator : Does

        /** The element [kind] put at [percent], or taken off, over [ranges]: instants, or — [fromChip] — milliseconds after the chip. */
        data class Edit(
            val put: Boolean,
            val kind: String,
            val ranges: List<TaskTimeRange>,
            val percent: Rational = PERCENT_100,
            val fromChip: Boolean = false,
        ) : Does
    }

    /** One thing the script does, and the line of the text that says it (0: read off the script itself). */
    data class Line(val number: Int, val whenever: When, val does: Does) {
        /** What it says, wherever it is written. */
        val said: Pair<When, Does> get() = whenever to does
    }

    val PERCENT_100: Rational = Rational.of(100)

    /** The end of a range that has none (`+∞`): the end of the calendar's years of four digits, which positions can still say. */
    const val NO_END: Long = 253_402_300_800_000L

    private fun second(millis: Long): Long = millis.floorDiv(1000L) * 1000L

    /** What the script places only where a rule requires it, and what no script places: no edit of the user's changes them. */
    private val NAMES: Map<String, String> =
        linkedMapOf(
            ScriptOfPlan.BREAK_20S to "20s break",
            ScriptOfPlan.BREAK_5MIN to "5min break",
            ScriptOfPlan.BREAK_15MIN to "15min break",
            ScriptOfPlan.BEFORE_BED to "1h before bed",
            ScriptOfPlan.USER_ACTION to "user action",
        )
    private val KINDS: Map<String, String> = NAMES.entries.associate { (k, v) -> v to k }

    /** Whether [kind] is a task's. */
    fun isTask(kind: String): Boolean = kind !in NAMES && !ScriptOfPlan.isRulesPeriod(kind)

    // ----- names ------------------------------------------------------------------------------------

    /** The tasks and the kinds of period of an account by the names the script gives them, both ways. */
    class Names(private val state: SchedulerState) {
        private val ids: Map<String, TaskId> by lazy { state.tasks.keys.associateBy { ScriptOfPlan.kindOfTask(it.value) } }
        private val periods: Map<String, String> by lazy { state.allPeriodKinds.associate { ScriptOfPlan.kindOfPeriod(it) to UserRules.elementOfKind(it) } }

        fun taskOf(kind: String): TaskId? = ids[kind]

        private fun tag(id: TaskId): String = id.value.substringAfterLast('/')

        private fun titled(title: String): List<TaskId> =
            state.titleToTaskIds[title].orEmpty().filter { it in state.tasks && SchedulerDomain.isPlaceableTask(state, it) }

        private fun quoted(name: String): String = "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

        /** The element between quotation marks; a title several tasks have, or that is a period's name, with the task's tag. */
        fun nameOf(kind: String): String {
            NAMES[kind]?.let { return "\"$it\"" }
            if (ScriptOfPlan.isRulesPeriod(kind)) return quoted(periods[kind].orEmpty())
            val id = ids[kind] ?: return "\"\" #${kind.substringAfterLast('/')}"
            val title = state.tasks[id]?.title.orEmpty()
            val alone = title !in KINDS && UserRules.kindOfElement(state, title) == null && titled(title).let { it.isEmpty() || it.singleOrNull() == id }
            return if (alone) quoted(title) else "${quoted(title)} #${tag(id)}"
        }

        /** The kind the name [title] (with its [tag]) is. */
        fun kindOf(title: String, tag: String?, line: Int): String {
            if (tag != null) {
                val id = state.tasks.keys.firstOrNull { tag(it) == tag && state.tasks[it]?.title == title }
                    ?: throw ScriptRefused(line, "no task \"$title\" #$tag")
                return ScriptOfPlan.kindOfTask(id.value)
            }
            KINDS[title]?.let { return it }
            UserRules.kindOfElement(state, title)?.let { return ScriptOfPlan.kindOfPeriod(it) }
            val found = titled(title)
            return when {
                found.size == 1 -> ScriptOfPlan.kindOfTask(found[0].value)
                found.isEmpty() && state.titleToTaskIds[title].orEmpty().isNotEmpty() -> throw ScriptRefused(line, "\"$title\" has tasks under it: the script places those")
                found.isEmpty() -> throw ScriptRefused(line, "no task is named \"$title\"")
                else -> throw ScriptRefused(line, "several tasks are named \"$title\": write which, " + found.joinToString(" or ") { "\"$title\" #${tag(it)}" })
            }
        }
    }

    // ----- the clock --------------------------------------------------------------------------------

    /** Instants as the text writes them, to the second: one of the day the text was written on has no date. */
    private class Clock(writtenAtMillis: Long, private val timeZone: TimeZone) {
        private val today: LocalDate = Instant.fromEpochMilliseconds(writtenAtMillis).toLocalDateTime(timeZone).date

        fun text(millis: Long): String {
            if (millis >= NO_END) return "+∞"
            val instant = Instant.fromEpochMilliseconds(second(millis))
            val at = instant.toLocalDateTime(timeZone)
            fun two(n: Int) = n.toString().padStart(2, '0')
            val time = two(at.hour) + ":" + two(at.minute) + if (at.second != 0) ":" + two(at.second) else ""
            val whole = if (at.date == today) time else "${at.date} $time"
            // (an hour the clocks go through twice: which of the two)
            return if (at.toInstant(timeZone) == instant) whole else whole + timeZone.offsetAt(instant)
        }

        fun millis(text: String, line: Int): Long {
            val t = text.trim()
            if (t == "+∞" || t == "∞" || t == "+inf" || t == "inf") return NO_END
            val m = INSTANT.matchEntire(t) ?: throw ScriptRefused(line, "an instant is expected, like 14:30 or 2026-12-24 14:30, not \"$t\"")
            return try {
                val date = m.groups[1]?.value?.let { LocalDate.parse(it) } ?: today
                val at = LocalDateTime(date, LocalTime(m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groups[4]?.value?.toInt() ?: 0))
                val offset = m.groups[5]?.value
                (if (offset != null) at.toInstant(UtcOffset.parse(offset)) else at.toInstant(timeZone)).toEpochMilliseconds()
            } catch (e: IllegalArgumentException) {
                throw ScriptRefused(line, "no such instant: \"$t\"")
            }
        }
    }

    /** [millis] as a text written at [writtenAtMillis] says it. */
    fun instantText(millis: Long, writtenAtMillis: Long, timeZone: TimeZone = TimeZone.currentSystemDefault()): String =
        Clock(writtenAtMillis, timeZone).text(millis)

    private val INSTANT = Regex("""(?:(\d{4}-\d{2}-\d{2}) )?(\d{1,2}):(\d{2})(?::(\d{2}))?([+-]\d{2}:\d{2}(?::\d{2})?|Z)?""")

    private fun durationText(millis: Long): String {
        if (millis == 0L) return "0"
        val h = millis / 3_600_000
        val min = millis / 60_000 % 60
        val s = millis / 1000 % 60
        return (if (h > 0) "${h}h" else "") + (if (min > 0) "${min}min" else "") + (if (s > 0) "${s}s" else "")
    }

    private val DURATION = Regex("""(?:(\d+)h)?(?:(\d+)min)?(?:(\d+)s)?""")

    private fun durationMillis(text: String, line: Int): Long {
        val t = text.trim().replace(" ", "")
        if (t == "0") return 0L
        val m = DURATION.matchEntire(t)?.takeIf { t.isNotEmpty() }
            ?: throw ScriptRefused(line, "after \"from the chip\", a duration is expected, like 0, 20s, 5min or 1h30min, not \"${text.trim()}\"")
        fun part(i: Int) = m.groups[i]?.value?.toLongOrNull() ?: 0L
        return part(1) * 3_600_000 + part(2) * 60_000 + part(3) * 1000
    }

    // ----- the script's own instructions, as lines ---------------------------------------------------

    /** What [events] do, thing by thing, their positions counted from [originMillis]. */
    fun linesOf(events: List<Event>, originMillis: Long): List<Line> = events.flatMap { e ->
        val whenever = whenOf(e.trigger, originMillis)
        e.actions.flatMap { action ->
            when (action) {
                is RerunAction -> listOf(Line(0, whenever, Does.RunGenerator))
                is EditAction -> action.ops.map { op ->
                    val base = if (action.fromChip) 0L else originMillis
                    fun at(p: Pos) = base + (p.x * Rational.of(1000)).ceil()
                    Line(0, whenever, Does.Edit(op.action == "put", op.kind, op.region.bounded().intervals.map { TaskTimeRange(at(it.lo), at(it.hi)) }, op.value, action.fromChip))
                }
                else -> error("no script of the app says \"$action\"")
            }
        }
    }

    private fun whenOf(trigger: Trigger, originMillis: Long): When {
        fun at(p: Pos) = originMillis + (p.x * Rational.of(1000)).ceil()
        return when (trigger) {
            is ChipIn -> When.From(at(trigger.lo), if (trigger.hi == Pos.INF) null else at(trigger.hi))
            is ChipOn -> When.ActionIn(trigger.also ?: error("no script of the app says \"$trigger\""))
            is TransitionCount -> When.ModeTransition
            is Edited -> When.RulesEdited
            Start -> When.ProgramStarts
            else -> error("no script of the app says \"$trigger\"")
        }
    }

    /** [lines] as the script's instructions, those in a row of one trigger as one, their positions counted from [originMillis]. */
    fun eventsOf(lines: List<Line>, originMillis: Long): List<Event> {
        fun pos(millis: Long, base: Long) = Pos(Rational.of(millis - base, 1000))
        val out = ArrayList<Event>()
        for (line in lines) {
            val trigger = when (val w = line.whenever) {
                is When.From -> ChipIn(pos(w.millis, originMillis), w.until?.let { pos(it, originMillis) } ?: Pos.INF)
                is When.ActionIn -> ChipOn(ScriptOfPlan.USER_ACTION, also = w.kind)
                When.ModeTransition -> TransitionCount(1)
                When.RulesEdited -> Edited(true)
                When.ProgramStarts -> Start
            }
            val action = when (val d = line.does) {
                Does.RunGenerator -> RerunAction()
                is Does.Edit -> {
                    val base = if (d.fromChip) 0L else originMillis
                    val region = Region.of(IntervalSet.of(d.ranges.map { Interval.of(pos(it.startEpochMillis, base), pos(it.endEpochMillis, base), false, true) }))
                    EditAction(listOf(if (d.put) Op.put(d.kind, region, d.percent) else Op.take(d.kind, region)), fromChip = d.fromChip)
                }
            }
            val last = out.lastOrNull()
            if (last != null && last.trigger == trigger) out[out.size - 1] = last.copy(actions = last.actions + action) else out += Event(trigger, listOf(action))
        }
        return out
    }

    // ----- writing -----------------------------------------------------------------------------------

    /** The script in force on [state] at [nowMillis], in words. */
    fun textOf(state: SchedulerState, nowMillis: Long, timeZone: TimeZone = TimeZone.currentSystemDefault()): String {
        val script = state.script
        val now = second(nowMillis)
        val clock = Clock(now, timeZone)
        val names = Names(state)
        if (script.isInitial) {
            return "// No rules generator has run yet.\nif the program starts, then run the generator once, as soon as possible.\n" +
                usersText(script, clock, names)
        }
        val by = when (script.by) {
            GeneratedScript.By.Instantaneous -> "Found by the instantaneous scheduler"
            GeneratedScript.By.Peer -> "Found by the big scheduler of another device"
            GeneratedScript.By.User -> "Edited by you"
            else -> "Found by the big scheduler"
        } + if (script.runGoesOn) ", whose run goes on" else ""
        val out = StringBuilder()
        out.append("// $by at ${clock.text(script.chipMillis)}. It places up to ${clock.text(script.untilMillis)}.\n")
        out.append("// First it takes off what an earlier script had placed ahead of the chip, never what you added.\n")
        out.append("// What is under one \"if\" is done from top to bottom: a task put where another one is takes its place.\n")
        fun put(placed: List<Does.Edit>) {
            out.append("if ${whenText(When.From(now), clock, names)}, then\n")
            placed.forEachIndexed { i, does -> out.append("  ").append(doesText(does, clock, names)).append(if (i == placed.size - 1) ".\n" else ";\n") }
        }
        placedLines(ScriptOfPlan.placed(state, now)).takeIf { it.isNotEmpty() }?.let {
            out.append('\n')
            put(it)
        }
        placedLines(ScriptOfPlan.windowPlacements(state, now)).takeIf { it.isNotEmpty() }?.let {
            out.append("\n// Past that, in the calendar windows open there, until the big scheduler comes to it:\n")
            put(it)
        }
        out.append('\n')
        for (e in script.waiting) {
            if (e.trigger is TransitionCount) out.append("// The mode changes where your devices are locked or unlocked, and where you switch one on or off.\n")
            out.append(eventText(e, script.originMillis, clock, names)).append('\n')
        }
        out.append(usersText(script, clock, names))
        return out.toString()
    }

    private fun usersText(script: GeneratedScript, clock: Clock, names: Names): String =
        if (script.users.isEmpty()) ""
        else "\n// Yours: the scripts after this one keep it until it is done.\n" +
            script.users.joinToString("") { eventText(it, script.originMillis, clock, names) + "\n" }

    /** [placed] as edits: each kind of period's places in one, then the tasks in time order, a task no other comes between in one. */
    private fun placedLines(placed: List<ScriptOfPlan.Placement>): List<Does.Edit> {
        val placements = placed.map { it.copy(startMillis = second(it.startMillis), endMillis = second(it.endMillis)) }.filter { it.endMillis > it.startMillis }
        val out = ArrayList<Does.Edit>()
        for (kind in NAMES.keys + placements.map { it.kind }.filter(ScriptOfPlan::isRulesPeriod).distinct().sorted()) {
            val ranges = placements.filter { it.kind == kind }.map { TaskTimeRange(it.startMillis, it.endMillis) }
            if (ranges.isNotEmpty()) out += Does.Edit(true, kind, ranges)
        }
        val reserved = out.size
        for (p in placements) {
            if (!isTask(p.kind)) continue
            val range = TaskTimeRange(p.startMillis, p.endMillis)
            val last = out.lastOrNull().takeIf { out.size > reserved }
            if (last != null && last.kind == p.kind && last.percent == p.percent) out[out.size - 1] = last.copy(ranges = last.ranges + range)
            else out += Does.Edit(true, p.kind, listOf(range), p.percent)
        }
        return out
    }

    private fun eventText(e: Event, originMillis: Long, clock: Clock, names: Names): String {
        val lines = linesOf(listOf(e), originMillis)
        return "if ${whenText(lines.first().whenever, clock, names)}, then " + lines.joinToString("; ") { doesText(it.does, clock, names) } + "."
    }

    private fun whenText(w: When, clock: Clock, names: Names): String = when (w) {
        is When.From -> if (w.until == null) "the chip is at or after ${clock.text(w.millis)}" else "the chip is in [${clock.text(w.millis)}, ${clock.text(w.until)})"
        is When.ActionIn -> "the chip is on \"user action\" and is on ${names.nameOf(w.kind)}"
        When.ModeTransition -> MODE_TRANSITION
        When.RulesEdited -> RULES_EDITED
        When.ProgramStarts -> PROGRAM_STARTS
    }

    private fun doesText(d: Does, clock: Clock, names: Names): String = when (d) {
        Does.RunGenerator -> RUN_GENERATOR
        is Does.Edit -> {
            fun at(ms: Long) = if (d.fromChip) durationText(ms) else clock.text(ms)
            (if (d.fromChip) FROM_CHIP else "") + (if (d.put) "put " else "take ") + names.nameOf(d.kind) +
                (if (d.percent != PERCENT_100) " ${d.percent}%" else "") + (if (d.put) " on " else " off ") +
                d.ranges.joinToString(" U ") { "(${at(it.startEpochMillis)}, ${at(it.endEpochMillis)}${if (it.endEpochMillis >= NO_END) ")" else "]"}" }
        }
    }

    private const val MODE_TRANSITION = "1 mode transition happened"
    private const val RULES_EDITED = "the user edits what the rules, the constraints or the problems read"
    private const val PROGRAM_STARTS = "the program starts"
    private const val RUN_GENERATOR = "run the generator again"
    private const val RUN_GENERATOR_ONCE = "run the generator once, as soon as possible"
    private const val FROM_CHIP = "from the chip, "

    // ----- reading -----------------------------------------------------------------------------------

    /** What [text], written at [writtenAtMillis] and maybe changed by the user since, says, in its order. Throws [ScriptRefused]. */
    fun read(text: String, state: SchedulerState, writtenAtMillis: Long, timeZone: TimeZone = TimeZone.currentSystemDefault()): List<Line> {
        val clock = Clock(second(writtenAtMillis), timeZone)
        val names = Names(state)
        val out = ArrayList<Line>()
        var whenever: When? = null
        var done = false // (the instruction being read does something already)
        var openedAt = 0
        fun closed() {
            if (whenever != null && !done) throw ScriptRefused(openedAt, "\"if …, then\" is followed by what to do")
        }
        for ((i, raw) in text.lines().withIndex()) {
            val number = i + 1
            var line = withoutComment(raw, number).trim()
            if (line.isEmpty()) continue
            if (line == "if" || line.startsWith("if ")) {
                closed()
                val then = indexOutsideQuotes(line, ", then")
                if (then < 0) throw ScriptRefused(number, "an instruction is written \"if <when>, then <what to do>.\"")
                whenever = whenRead(line.substring(2, then).trim(), clock, names, number)
                openedAt = number
                done = false
                line = line.substring(then + ", then".length).trim()
            }
            val w = whenever ?: throw ScriptRefused(number, "an instruction begins with \"if <when>, then\"")
            for (part in splitOutsideQuotes(line, ';')) {
                val what = part.trim().removeSuffix(".").trim()
                if (what.isEmpty()) continue
                out += Line(number, w, doesRead(what, clock, names, number))
                done = true
            }
        }
        closed()
        return out
    }

    private fun whenRead(text: String, clock: Clock, names: Names, line: Int): When {
        when (text) {
            MODE_TRANSITION -> return When.ModeTransition
            RULES_EDITED -> return When.RulesEdited
            PROGRAM_STARTS -> return When.ProgramStarts
        }
        text.removePrefixOrNull("the chip is at or after ")?.let { return When.From(instant(it, clock, line)) }
        text.removePrefixOrNull("the chip is in ")?.let { rest ->
            val (a, b) = ends(rest, line)
            val from = instant(a, clock, line)
            val until = instant(b, clock, line)
            if (until <= from) throw ScriptRefused(line, "nothing is in [$a, $b)")
            return When.From(from, until)
        }
        text.removePrefixOrNull("the chip is on ")?.let { rest ->
            val (action, after) = name(rest, names, line)
            if (action == ScriptOfPlan.USER_ACTION) {
                val on = after.trim().removePrefixOrNull("and is on ")
                    ?: throw ScriptRefused(line, "the app answers a user action where the chip is on a break: write 'the chip is on \"user action\" and is on \"5min break\"'")
                val (kind, end) = name(on, names, line)
                if (kind in BREAKS && end.isBlank()) return When.ActionIn(kind)
                throw ScriptRefused(line, "the app answers a user action in \"20s break\", \"5min break\" or \"15min break\" only")
            }
        }
        throw ScriptRefused(
            line,
            "the app does not know this condition: \"$text\". It knows: the chip is at or after 14:30 · the chip is in [14:30, 15:00) · the chip is on " +
                "\"user action\" and is on \"5min break\" · $MODE_TRANSITION · $RULES_EDITED",
        )
    }

    private val BREAKS = setOf(ScriptOfPlan.BREAK_20S, ScriptOfPlan.BREAK_5MIN, ScriptOfPlan.BREAK_15MIN)

    private fun doesRead(text: String, clock: Clock, names: Names, line: Int): Does {
        if (text == RUN_GENERATOR || text == RUN_GENERATOR_ONCE) return Does.RunGenerator
        val fromChip = text.startsWith(FROM_CHIP)
        val edit = text.removePrefix(FROM_CHIP).trim()
        val put = edit.startsWith("put ")
        if (!put && !edit.startsWith("take ")) {
            throw ScriptRefused(line, "what to do is: put \"A\" on (14:30, 15:00] · take \"A\" off (14:30, 15:00] · $RUN_GENERATOR; not \"$text\"")
        }
        val (kind, afterName) = name(edit.substringAfter(' ').trim(), names, line)
        val word = if (put) "on" else "off"
        val m = Regex("""\s*(?:([^\s%]+)\s*%)?\s*$word\s+(.+)""").matchEntire(afterName)
            ?: throw ScriptRefused(line, "after the element, \"$word\" and an interval are expected, like $word (14:30, 15:00]")
        val percent = m.groups[1]?.value?.let {
            (runCatching { parseFraction(it) }.getOrNull())?.takeIf { p -> put && p.sign > 0 && p <= PERCENT_100 } ?: throw ScriptRefused(line, "a percentage in (0, 100] is expected, not \"$it\"")
        }
        val ranges = m.groupValues[2].split(Regex("""\s+[U∪]\s+""")).map { interval ->
            val (a, b) = ends(interval, line)
            val from = if (fromChip) durationMillis(a, line) else instant(a, clock, line)
            val to = if (fromChip) durationMillis(b, line) else clock.millis(b, line)
            if (to <= from) throw ScriptRefused(line, "nothing is in $interval")
            if (to >= NO_END && put) throw ScriptRefused(line, "a task is put up to an instant, not to $b")
            TaskTimeRange(from, to)
        }
        return Does.Edit(put, kind, SchedulerDomain.mergeOccupied(ranges), percent ?: PERCENT_100, fromChip)
    }

    private fun instant(text: String, clock: Clock, line: Int): Long =
        clock.millis(text, line).also { if (it >= NO_END) throw ScriptRefused(line, "an instant is expected, not \"${text.trim()}\"") }

    /** The two ends of `(a, b]`: an element holds from right after a up to b, whichever brackets are written. */
    private fun ends(text: String, line: Int): Pair<String, String> {
        val t = text.trim()
        val inside = if (t.length > 2 && t.first() in "[(" && t.last() in "])") t.substring(1, t.length - 1).split(',') else emptyList()
        if (inside.size != 2) throw ScriptRefused(line, "an interval is expected, like (14:30, 15:00], not \"$t\"")
        return inside[0].trim() to inside[1].trim()
    }

    /** The element [text] begins with, and what follows it. */
    private fun name(text: String, names: Names, line: Int): Pair<String, String> {
        val t = text.trimStart()
        if (!t.startsWith("\"")) throw ScriptRefused(line, "an element is written between quotation marks, like \"5min break\", not \"${t.take(20)}\"")
        val title = StringBuilder()
        var i = 1
        while (i < t.length && t[i] != '"') {
            if (t[i] == '\\' && i + 1 < t.length) {
                i++
                title.append(if (t[i] == 'n') '\n' else t[i])
            } else {
                title.append(t[i])
            }
            i++
        }
        if (i >= t.length) throw ScriptRefused(line, "a quotation mark is not closed")
        val after = t.substring(i + 1)
        val tag = Regex("""\s*#(\S+)(.*)""").matchEntire(after)
        return if (tag == null) names.kindOf(title.toString(), null, line) to after
        else names.kindOf(title.toString(), tag.groupValues[1], line) to tag.groupValues[2]
    }

    private fun String.removePrefixOrNull(prefix: String): String? = if (startsWith(prefix)) substring(prefix.length) else null

    /** Walks [line], telling [at] each place outside quotation marks, until it answers. */
    private fun <T : Any> outsideQuotes(line: String, at: (Int) -> T?): T? {
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (quoted) {
                if (c == '\\') i++ else if (c == '"') quoted = false
            } else if (c == '"') {
                quoted = true
            } else {
                at(i)?.let { return it }
            }
            i++
        }
        return null
    }

    private fun withoutComment(line: String, number: Int): String {
        val end = indexOutsideQuotes(line, "//")
        return if (end < 0) line else line.substring(0, end)
    }

    private fun indexOutsideQuotes(line: String, what: String): Int = outsideQuotes(line) { i -> i.takeIf { line.startsWith(what, i) } } ?: -1

    private fun splitOutsideQuotes(line: String, separator: Char): List<String> {
        val cuts = ArrayList<Int>()
        outsideQuotes<Unit>(line) { i ->
            if (line[i] == separator) cuts += i
            null
        }
        val out = ArrayList<String>()
        var from = 0
        for (c in cuts + line.length) {
            out += line.substring(from, c)
            from = c + 1
        }
        return out
    }
}
