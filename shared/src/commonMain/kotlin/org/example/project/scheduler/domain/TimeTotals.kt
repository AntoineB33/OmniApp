package org.example.project.scheduler.domain

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-09 (*"The user can customize as much as they want the optimization goals and the constraints of the
 * scheduler … a set of tasks must appear at least 15h in a specific time interval"*): **a total of time a set of elements
 * must have between two instants** — a line of the user's rules:
 *
 *     - at least 15h of "A" on [2026-12-09 14:00, 2026-12-12 18:00]
 *     - at least 1h30min of "Gym" or "Run" on [2026-12-10 00:00, 2026-12-17 00:00]
 *
 * `docs/scheduler/`'s syntax has no total over a stretch ("E for ≥ d" is ONE continuous run), so this form is the app's,
 * said in `docs/user-rules.md`, read here before the rest goes to the formal engine ([withoutTotals]).
 *
 * What it requires is a **constraint of the search** (`docs/scheduler_score.md` § *Quantities by a date*,
 * [quantitiesOf] → [ScoreModel.quantities]): the big scheduler and the instant one only ever choose continuations that
 * keep it where it can be kept — where its slack is spent, the set's tasks alone may run — and its target is raised to
 * what is missing over the time left, so the score spreads it where the other goals want it. The plan's own runs, the
 * user's blocks and the lived past all count; nothing is laid beside the score.
 */
object TimeTotals {
    /** One total: at least [amountMillis] of [elements] (an "or") over `[fromMillis, toMillis)`. */
    data class Total(val amountMillis: Long, val elements: List<String>, val fromMillis: Long, val toMillis: Long, val line: String)

    private val LINE = Regex("""^-?\s*at\s+least\s+(\S+)\s+of\s+(.+?)\s+on\s+\[\s*([^,\]]+?)\s*,\s*([^,\]]+?)\s*[\])]\s*$""", RegexOption.IGNORE_CASE)
    private val DURATION_PART = Regex("""(\d+(?:\.\d+)?)\s*(h|min|s)""")
    private val ELEMENT = Regex("\"([^\"]+)\"")

    /** Whether [line] is a total's line (it may still be ill-formed: [parse] says why). */
    fun isTotalLine(line: String): Boolean = Regex("""^-?\s*at\s+least\s""", RegexOption.IGNORE_CASE).containsMatchIn(line.substringBefore("//").trim())

    /** A duration such as `15h`, `90min`, `1h30min`, `45s`, `1.5h`; null when it does not read. */
    fun parseDuration(text: String): Long? {
        val t = text.trim()
        if (t.isEmpty()) return null
        var at = 0
        var total = 0.0
        for (m in DURATION_PART.findAll(t)) {
            if (m.range.first != at) return null
            at = m.range.last + 1
            val n = m.groupValues[1].toDouble()
            total += n * when (m.groupValues[2]) { "h" -> 3_600_000.0; "min" -> 60_000.0; else -> 1000.0 }
        }
        return if (at == t.length && total > 0) total.toLong() else null
    }

    /** `1h30min`, `15h`, `45min`: the shortest way [millis] reads back. */
    fun formatDuration(millis: Long): String {
        val minutes = millis / 60_000
        val h = minutes / 60
        val m = minutes % 60
        return when {
            minutes == 0L -> "${millis / 1000}s"
            m == 0L -> "${h}h"
            h == 0L -> "${m}min"
            else -> "${h}h${m}min"
        }
    }

    /** `YYYY-MM-DD HH:MM` on [tz]; null when it does not read. */
    fun parseInstant(text: String, tz: TimeZone): Long? =
        runCatching { LocalDateTime.parse(text.trim().replace(' ', 'T')).toInstant(tz).toEpochMilliseconds() }.getOrNull()

    fun formatInstant(millis: Long, tz: TimeZone): String {
        val t = kotlin.time.Instant.fromEpochMilliseconds(millis).toLocalDateTime(tz)
        return t.date.toString() + " " + t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')
    }

    /** The line of a total, as [parse] reads it back. */
    fun lineOf(amountMillis: Long, elements: List<String>, fromMillis: Long, toMillis: Long, tz: TimeZone): String =
        "- at least ${formatDuration(amountMillis)} of ${elements.joinToString(" or ") { "\"$it\"" }} on " +
            "[${formatInstant(fromMillis, tz)}, ${formatInstant(toMillis, tz)}]"

    /** [line] read as a total, or why it is refused. */
    fun parse(line: String, tz: TimeZone): Result<Total> {
        val s = org.example.project.scheduler.ruleline.straightQuotes(line.substringBefore("//").trim())
        val m = LINE.matchEntire(s)
            ?: return Result.failure(IllegalArgumentException("${quote(s)} does not read as: - at least 15h of \"A\" on [YYYY-MM-DD HH:MM, YYYY-MM-DD HH:MM]"))
        val (amountText, elementsText, fromText, toText) = m.destructured
        val amount = parseDuration(amountText)
            ?: return Result.failure(IllegalArgumentException("${quote(amountText)} is not a duration (15h, 90min, 1h30min)"))
        val parts = elementsText.split(Regex("""\s+or\s+"""))
        val elements = parts.map { p -> ELEMENT.matchEntire(p.trim())?.groupValues?.get(1) ?: return Result.failure(IllegalArgumentException("${quote(p.trim())} is not an element between quotation marks")) }
        val from = parseInstant(fromText, tz) ?: return Result.failure(IllegalArgumentException("${quote(fromText)} is not a day and a time, YYYY-MM-DD HH:MM"))
        val to = parseInstant(toText, tz) ?: return Result.failure(IllegalArgumentException("${quote(toText)} is not a day and a time, YYYY-MM-DD HH:MM"))
        if (to <= from) return Result.failure(IllegalArgumentException("${quote(s)} ends before it starts"))
        // R71: a set no line satisfies is refused — more time than the stretch holds.
        if (amount > to - from) return Result.failure(IllegalArgumentException("${quote(s)} asks for more time than the stretch holds"))
        return Result.success(Total(amount, elements, from, to, s))
    }

    private fun quote(s: String) = "“$s”"

    /** The totals of [text], each a line [isTotalLine] says is one; one that does not read throws. */
    fun totalsOf(text: String, tz: TimeZone): List<Total> =
        text.lines().filter(::isTotalLine).map { parse(it, tz).getOrThrow() }

    /** [text] without its totals' lines: what the formal engine reads. */
    fun withoutTotals(text: String): String = text.lines().filterNot(::isTotalLine).joinToString("\n")

    /** The earliest instant [text]'s totals count from (what the line the rules read must reach back to), or null. */
    fun earliestFrom(text: String, tz: TimeZone): Long? =
        runCatching { totalsOf(text, tz) }.getOrNull()?.minOfOrNull { it.fromMillis }

    private fun union(spans: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        val sorted = spans.filter { it.second > it.first }.sortedBy { it.first }
        val out = ArrayList<Pair<Long, Long>>()
        for (s in sorted) {
            val last = out.lastOrNull()
            if (last != null && s.first <= last.second) out[out.size - 1] = last.first to maxOf(last.second, s.second) else out += s
        }
        return out
    }

    /**
     * The tasks [total] is about: each element's ([UserRules.tasksOfElement]) and every task under them — a task with
     * sub-tasks is done by doing them (only a leaf is ever on the line), so its total counts and lays its sub-tree.
     */
    fun memberTasks(state: SchedulerState, total: Total): Set<TaskId> =
        total.elements.flatMap { UserRules.tasksOfElement(state, it) }
            .flatMapTo(LinkedHashSet()) { listOf(it) + SchedulerDomain.structuralSubtreeTaskIds(state, it) }

    /**
     * The totals of [state]'s rules as the constraints the plan keeps (`docs/scheduler_score.md` § *Quantities by a
     * date*, [ScoreModel.quantities]): each one's tasks (the leaves of [memberTasks]: only a leaf is ever on the line),
     * counted from [nowMillis], with what the lived line gave them behind it. A total whose stretch is past is kept
     * already (`docs/scheduler/consequences.md`: an interval in the past satisfies the constraints) and is not passed.
     */
    fun quantitiesOf(state: SchedulerState, nowMillis: Long, tz: TimeZone = TimeZone.currentSystemDefault()): List<PlanQuantity> {
        if (state.userRules.isBlank()) return emptyList()
        val totals = runCatching { totalsOf(state.userRules, tz) }.getOrDefault(emptyList())
        return totals.mapNotNull { total ->
            // A stretch past is kept as long as the lag replays it (§ *Quantities by a date*: it keeps raising the target
            // there, so the time it took is no surplus); it constrains nothing any more ([ScoreModel.raiseBehind]).
            if (total.toMillis <= nowMillis - SchedulerDomain.SCHEDULE_PAST_LOOKBACK_CAP_MILLIS) return@mapNotNull null
            val all = memberTasks(state, total)
            val members = all.filterTo(LinkedHashSet()) { SchedulerDomain.isLeafTask(state, it) }
            if (members.isEmpty()) return@mapNotNull null
            val until = minOf(nowMillis, total.toMillis)
            // What was lived is on the calendar as records and, for what is not banked yet, as blocks — a task's own from before
            // it had sub-tasks included, and each occurrence of one that repeats.
            val blocks = if (until <= total.fromMillis) emptyList() else PanelRepeats.expand(state, total.fromMillis, until, tz)
            val lived = union(
                (
                    blocks.filter { it.taskId in all && !it.isRestrictivePeriod }.map { it.startEpochMillis to it.endEpochMillis } +
                        all.flatMap { state.tasks[it]?.record.orEmpty() }.map { it.startEpochMillis to it.endEpochMillis }
                    ).filter { (a, b) -> a < until && b > total.fromMillis }.map { (a, b) -> maxOf(a, total.fromMillis) to minOf(b, until) },
            ).sumOf { (it.second - it.first).coerceAtLeast(0L) }
            PlanQuantity(members, total.amountMillis, total.fromMillis, total.toMillis, nowMillis, lived)
        }
    }

    /**
     * `docs/scheduler/scheduler_requirements.md`: *"A set of rules that is impossible to satisfy is refused."* The most
     * [total] of [state]'s rules can still have at [nowMillis] — what was lived in its stretch, and every stretch ahead
     * where one of its tasks may run as the plan sees it ([SchedulerDomain.quantityMost]) — when that is less than it
     * asks; null when it can be met (or its stretch is past: kept already).
     */
    fun mostReachable(state: SchedulerState, total: Total, nowMillis: Long, tz: TimeZone = TimeZone.currentSystemDefault()): Long? {
        if (total.toMillis <= nowMillis) return null
        val most = SchedulerDomain.quantityMost(state, nowMillis, tz)
            .firstOrNull { (q, _) -> q.fromMillis == total.fromMillis && q.toMillis == total.toMillis && q.amountMillis == total.amountMillis }
            ?.second ?: return null
        return most.takeIf { it < total.amountMillis }
    }
}
