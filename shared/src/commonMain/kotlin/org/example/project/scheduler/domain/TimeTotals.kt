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
 * What it requires is what the other rules' outputs are: pre-placed blocks of the generated script, laid again at every
 * plan, never stored ([UserRules.outputs]). The time counted is the line as it IS — what was lived behind the chip, and
 * the user's own blocks ahead (their edits win, R96); the plan's own runs are not counted, so a pass reading the last
 * pass's plan cannot take back what it laid. What is missing is spread over the free time of the stretch ahead of the
 * chip — where a task of the set may run (its resilience to every period there above 0) and no block of the user's
 * stands — in proportion to it, in pieces of at least [MIN_PIECE_MILLIS], each a task of the set in turn (leaves).
 */
object TimeTotals {
    /** One total: at least [amountMillis] of [elements] (an "or") over `[fromMillis, toMillis)`. */
    data class Total(val amountMillis: Long, val elements: List<String>, val fromMillis: Long, val toMillis: Long, val line: String)

    /** The smallest piece a total lays: less is a block nobody could work in. */
    const val MIN_PIECE_MILLIS: Long = 30L * 60 * 1000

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
        val s = line.substringBefore("//").trim()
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

    private fun subtract(from: List<Pair<Long, Long>>, cut: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        var out = from
        for ((a, b) in union(cut)) {
            out = out.flatMap { (s, e) ->
                if (b <= s || a >= e) listOf(s to e)
                else listOfNotNull((s to a).takeIf { a > s }, (b to e).takeIf { e > b })
            }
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

    /** The names on the line that count for [total]: its elements, and the titles of its [memberTasks]. */
    private fun namesOf(state: SchedulerState, total: Total): Set<String> =
        total.elements.toSet() + memberTasks(state, total).mapNotNull { state.tasks[it]?.title }

    /** How much of [total] the line [items] already holds: lived behind [nowMillis], the user's blocks ahead. */
    fun heldMillis(state: SchedulerState, total: Total, items: List<UserRules.Item>, nowMillis: Long): Long {
        val names = namesOf(state, total)
        val spans = items.filter { it.present && it.element in names && (it.startMillis < nowMillis || it.usersEdit) }
            .mapNotNull { item ->
                // Behind the chip the line as lived; ahead, only the user's own blocks (the plan's runs are not counted).
                val end = if (item.usersEdit) item.endMillis else minOf(item.endMillis, nowMillis)
                val a = maxOf(item.startMillis, total.fromMillis)
                val b = minOf(end, total.toMillis)
                (a to b).takeIf { b > a }
            }
        return union(spans).sumOf { it.second - it.first }
    }

    /**
     * The blocks [total] lays over `[nowMillis, untilMillis)` on the line [items] of [state]: what is missing, spread over
     * the free time ahead in proportion, each piece a task of the set in turn. As much as fits where less is free.
     */
    fun blocksFor(
        state: SchedulerState,
        total: Total,
        items: List<UserRules.Item>,
        nowMillis: Long,
        untilMillis: Long,
        /** What the rules read before this one laid: a block of the set counts, any other is not free. */
        taken: List<PlanBlock> = emptyList(),
    ): List<PlanBlock> {
        val setTasks = memberTasks(state, total)
        val already = union(
            taken.filter { it.taskId in setTasks }.map { maxOf(it.startMillis, total.fromMillis) to minOf(it.endMillis, total.toMillis) },
        ).sumOf { (it.second - it.first).coerceAtLeast(0) }
        val missing = total.amountMillis - heldMillis(state, total, items, nowMillis) - already
        if (missing <= 0) return emptyList()
        val from = maxOf(nowMillis, total.fromMillis)
        val to = minOf(total.toMillis, untilMillis)
        if (to <= from) return emptyList()
        val tasks = memberTasks(state, total).toList()
            .let { all -> all.filter { SchedulerDomain.isLeafTask(state, it) }.ifEmpty { all } }
        if (tasks.isEmpty()) return emptyList()
        val names = namesOf(state, total)
        // Not free: where the user put a block (one of the set is counted already), and where a task of the set may not run (every one of them: the
        // first task stands for the set's resilience — they are laid in turn, so a stretch must take each).
        val others = items.filter { it.present && it.usersEdit && UserRules.kindOfElement(state, it.element) == null }
            .map { it.startMillis to it.endMillis }
        val allPeriods = items.filter { it.present }.mapNotNull { item -> UserRules.kindOfElement(state, item.element)?.let { Triple(item.startMillis, item.endMillis, it) } }
        // The screen breaks are short and every run has them (the break machine lays them inside it): a total is laid
        // across them, and the time they take is added back ([usefulEnd]) — never a stretch refused because of them.
        // "inactivity" is where the last pass's plan left nobody ("inactivity" ↔ no Tasks): derived from the plan, it
        // closes nothing to a total.
        val (breakPeriods, periods) = allPeriods.filter { it.third != PeriodKinds.INACTIVITY }.partition { it.third in SCREEN_BREAK_KINDS }
        val breaks = union(breakPeriods.map { it.first to it.second })
        val refused = items.filter { !it.present && it.element in names }.map { it.startMillis to it.endMillis }
        val closed = ArrayList<Pair<Long, Long>>()
        closed += others
        closed += refused
        closed += taken.map { it.startMillis to it.endMillis }
        // The stretches where the periods covering it leave every task of the set a resilience of 0 for one of them.
        val edges = (periods.flatMap { listOf(it.first, it.second) } + from + to).filter { it in from..to }.distinct().sorted()
        for (i in 0 until edges.size - 1) {
            val a = edges[i]
            val b = edges[i + 1]
            val mid = a + (b - a) / 2
            val kinds = periods.filter { it.first <= mid && mid < it.second }.map { it.third }
            if (kinds.isEmpty()) continue
            val anyMay = tasks.any { id -> PeriodKinds.multiplier(state.tasks[id]?.resilience.orEmpty(), kinds, id) > 0.0 }
            if (!anyMay) closed += a to b
        }
        // The time a task may work in `[a, b)`: less the screen breaks in it.
        fun useful(a: Long, b: Long): Long =
            (b - a) - breaks.sumOf { (s, e) -> (minOf(e, b) - maxOf(s, a)).coerceAtLeast(0) }
        // Where, from [a], [want] of useful time is reached (at most [b]).
        fun usefulEnd(a: Long, b: Long, want: Long): Long {
            var at = a
            var left = want
            for ((s, e) in breaks) {
                if (e <= at) continue
                if (s >= b) break
                val run = minOf(s, b) - at
                if (run >= left) return at + left
                if (run > 0) left -= run
                at = maxOf(at, minOf(e, b))
                if (at >= b) return b
            }
            return minOf(b, at + left)
        }
        val free = subtract(listOf(from to to), closed).filter { useful(it.first, it.second) >= minOf(MIN_PIECE_MILLIS, missing) }
        val freeTotal = free.sumOf { useful(it.first, it.second) }
        if (freeTotal <= 0) return emptyList()
        val out = ArrayList<PlanBlock>()
        var turn = 0
        var laid = 0L
        fun lay(a: Long, b: Long) {
            if (b <= a) return
            out += PlanBlock(tasks[turn % tasks.size], a, b)
            laid += useful(a, b)
            turn++
        }
        if (freeTotal <= missing) {
            free.forEach { (a, b) -> lay(a, b) }
            return out
        }
        // In proportion: each free stretch its share of what is missing, carried forward until a piece is worth laying.
        val piece = minOf(MIN_PIECE_MILLIS, missing)
        var owed = 0.0
        for ((index, span) in free.withIndex()) {
            val (a, b) = span
            owed += useful(a, b).toDouble() * missing / freeTotal
            val last = index == free.lastIndex
            if (owed < piece && !last) continue
            val want = minOf(if (last) missing - laid else owed.toLong(), missing - laid)
            if (want <= 0) continue
            val before = laid
            lay(a, usefulEnd(a, b, want))
            owed -= (laid - before)
        }
        // What the last stretches could not hold: the earliest free time left.
        if (laid < missing) {
            val left = subtract(free, out.map { it.startMillis to it.endMillis })
            for ((a, b) in left) {
                if (laid >= missing) break
                lay(a, usefulEnd(a, b, missing - laid))
            }
        }
        return out.sortedBy { it.startMillis }
    }

    /** The screen breaks' kinds: laid inside any run, never a reason to refuse a stretch to a total. */
    private val SCREEN_BREAK_KINDS: Set<String> = setOf(PeriodKinds.BREAK_20S, PeriodKinds.BREAK_5MIN, PeriodKinds.BREAK_15MIN)
}
