package org.example.project.scheduler.domain

import org.example.project.scheduler.domain.DynamicPeriods.LABEL_15MIN
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_20S
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_5MIN
import org.example.project.scheduler.domain.DynamicPeriods.Span

/**
 * `docs/scheduler/default_scheduler_rules.md` as rewritten on 2026-12-12 — **where the three screen breaks fall ahead of
 * the chip**, read from what is behind it and nothing else: the breaks lived, the points where the user acted and the
 * rests known. There is no mode and no machine to carry: a device locked or unlocked is only shown.
 *
 * It replaces [BreakMachine] (the former rules) when the app is switched over: ADR 0018, stage C. Not called yet.
 *
 * - **Resting** (no "exhausting the eyes") is where a break, "sleep" or "1h before bed" is, less the points of the
 *   user's actions: an action cuts the stretch it is in, and a break cut before its end is not a whole one.
 * - **One anchor a rule**: the latest. An older one has the latest in its window, or was answered by it.
 * - **In the order the breaks fall**, so each rule reads what the others have placed before it; what it would change of
 *   its own reason to be there is not read again (*"without what is there only because of its own right side … directly
 *   or through other rules"*). A 15min break that lands on a 5min break's start cancels it, unless it is there through it.
 */
object EyeBreaks {
    private const val S20 = 20_000L
    private const val MIN = 60_000L
    private const val HOUR = 60 * MIN
    private const val REST = 15 * MIN
    private const val MAX_STEPS = 2_000

    data class Break(val label: String, val startMillis: Long, val endMillis: Long)

    /** What the breaks ahead are read from. Every list may be in any order. */
    data class Behind(
        /** The breaks the chip has entered, whole or cut short by an action ([cut]); the one it is in included. */
        val breaks: List<Break> = emptyList(),
        /** The "user action" points inside a rest. Elsewhere one changes nothing: "exhausting the eyes" is there. */
        val actions: List<Long> = emptyList(),
        /** "sleep", "1h before bed" and whatever else the user took the eyes' work away from, behind the chip and ahead. */
        val rests: List<Span> = emptyList(),
        /** Where the user's edits refuse a break, by its label. */
        val refused: Map<String, List<Span>> = emptyMap(),
    )

    fun lengthOf(label: String): Long = when (label) { LABEL_20S -> S20; LABEL_5MIN -> 5 * MIN; else -> REST }

    /** A "user action" at [atMillis]: the breaks it falls in end there, unfinished. */
    fun cut(breaks: List<Break>, atMillis: Long): List<Break> =
        breaks.mapNotNull { b -> if (atMillis < b.startMillis || atMillis >= b.endMillis) b else b.copy(endMillis = atMillis).takeIf { it.endMillis > it.startMillis } }

    /** Disjoint stretches in order; touching ones are one. */
    private class Stretches {
        val list = ArrayList<Span>()

        private fun firstEndingFrom(x: Long): Int {
            var lo = 0
            var hi = list.size
            while (lo < hi) { val mid = (lo + hi) ushr 1; if (list[mid].endMillis < x) lo = mid + 1 else hi = mid }
            return lo
        }

        fun add(start: Long, end: Long) {
            if (end <= start) return
            val i = firstEndingFrom(start)
            var a = start
            var b = end
            while (i < list.size && list[i].startMillis <= end) { a = minOf(a, list[i].startMillis); b = maxOf(b, list[i].endMillis); list.removeAt(i) }
            list.add(i, Span(a, b))
        }

        /** The stretch [x] is in. */
        fun at(x: Long): Span? = list.getOrNull(firstEndingFrom(x + 1))?.takeIf { it.startMillis <= x }

        /** The stretch that holds just before [x], and may go on. */
        fun before(x: Long): Span? = list.getOrNull(firstEndingFrom(x))?.takeIf { it.startMillis < x }

        /** The stretches from the last one starting at or before [x], going back. */
        fun backFrom(x: Long): Sequence<Span> = sequence {
            var i = firstEndingFrom(x).coerceAtMost(list.size - 1)
            while (i >= 0) { if (list[i].startMillis <= x) yield(list[i]); i-- }
        }
    }

    /** [Stretches] of [spans] with the [actions] (in order) taken out. */
    private fun stretches(spans: List<Span>, actions: List<Long>): Stretches {
        val whole = Stretches()
        for (s in spans.sortedBy { it.startMillis }) whole.add(s.startMillis, s.endMillis)
        if (actions.isEmpty()) return whole
        val out = Stretches()
        for (s in whole.list) {
            var from = s.startMillis
            var i = actions.binarySearch(from).let { if (it < 0) -it - 1 else it }
            while (i < actions.size && actions[i] < s.endMillis) { if (actions[i] > from) out.list += Span(from, actions[i]); from = actions[i] + 1; i++ }
            if (s.endMillis > from) out.list += Span(from, s.endMillis)
        }
        return out
    }

    /** The breaks from right of the chip ([nowMillis]) that start before [untilMillis], in order. */
    fun ahead(behind: Behind, nowMillis: Long, untilMillis: Long): List<Break> {
        // The dues of a 5min break a 15min one took the place of: placed again without them (once each, so it ends).
        val cancelled = HashSet<Long>()
        // (one due past the window rolls back into it, over a rest shorter than 15 minutes)
        repeat(MAX_STEPS) { walk(behind, nowMillis, untilMillis + REST + MIN, cancelled)?.let { l -> return l.filter { it.startMillis < untilMillis } } }
        error("the breaks ahead of $nowMillis find no order: 5min dues cancelled $cancelled")
    }

    private class Next(val label: String, val due: Long, val at: Long)

    private fun walk(behind: Behind, now: Long, until: Long, cancelled: MutableSet<Long>): List<Break>? {
        val actions = behind.actions.filter { it <= now }.distinct().sorted()
        val lived = behind.breaks.filter { it.startMillis <= now }
        val resting = stretches(behind.rests + lived.map { Span(it.startMillis, it.endMillis) }, actions)
        fun ofKind(label: String) = stretches(lived.filter { it.label == label }.map { Span(it.startMillis, it.endMillis) }, actions)
        val twenties = ofKind(LABEL_20S)
        val fives = ofKind(LABEL_5MIN)
        val placed = ArrayList<Break>()
        val dueOf = HashMap<Break, Long>()

        fun chosenFrom(label: String, x: Long): Long {
            val refused = behind.refused[label].orEmpty()
            val d = lengthOf(label)
            var y = maxOf(x, now + 1)
            while (true) y = refused.firstOrNull { it.startMillis < y + d && y < it.endMillis }?.endMillis ?: return y
        }
        fun lastOf(s: Stretches, atLeast: Long): Span? = s.list.lastOrNull { it.startMillis <= now && it.length() >= atLeast }
        // Where the line stands in each rule: the last stretch that anchors it.
        var last20 = lastOf(twenties, S20)
        var last5 = lastOf(fives, 5 * MIN)
        // (the 15min break placed last: one owed at the chip falls right of it, out of its anchor's window)
        var last15: Break? = null

        /** The last 15 minutes of rest that begin at or before [x]. */
        fun restUpTo(x: Long): Span? = resting.backFrom(x).firstOrNull { it.length() >= REST }

        fun twenty(): Next? {
            var x = chosenFrom(LABEL_20S, last20?.let { it.endMillis + 20 * MIN } ?: Long.MIN_VALUE)
            while (true) {
                val y = chosenFrom(LABEL_20S, resting.at(x)?.endMillis ?: x)
                if (y == x) return Next(LABEL_20S, x, x)
                if (y >= until) return null
                x = y
            }
        }

        /** The 5min or the 15min rule: its latest anchor is the one whose window nothing answers. */
        fun long(label: String): Next? {
            val gap = if (label == LABEL_5MIN) HOUR else 2 * HOUR
            fun latest(x: Long): Long? {
                val rest = restUpTo(x)?.endMillis
                val five = if (label == LABEL_5MIN) last5?.endMillis else last15?.let { resting.before(it.endMillis)?.endMillis }
                return if (rest == null) five else if (five == null) rest else maxOf(rest, five)
            }
            var p = latest(now) ?: latest(resting.list.firstOrNull { it.startMillis > now && it.length() >= REST }?.startMillis ?: return null) ?: return null
            // (a rest in the window answers the anchor, and is the next one)
            while (true) { val q = latest(maxOf(p + gap, now)) ?: break; if (q <= p) break; p = q }
            val raw = p + gap
            if (label == LABEL_5MIN && raw in cancelled) {
                // Nothing for this anchor: the next is the first rest after it.
                val rest = resting.list.firstOrNull { it.startMillis > raw && it.length() >= REST } ?: return null
                p = rest.endMillis
                while (true) { val q = latest(p + gap) ?: break; if (q <= p) break; p = q }
                if (p + gap in cancelled) return null
            }
            val t = chosenFrom(label, p + gap)
            if (t >= until) return null
            return Next(label, p + gap, resting.before(t)?.let { chosenFrom(label, it.startMillis) } ?: t)
        }

        while (true) {
            val next = listOfNotNull(long(LABEL_15MIN), long(LABEL_5MIN), twenty()).minByOrNull { maxOf(it.due, if (it.label == LABEL_20S) it.at else now + 1) } ?: break
            if (next.at >= until && next.due >= until) break
            val b = Break(next.label, next.at, next.at + lengthOf(next.label))
            when (next.label) {
                LABEL_20S -> last20 = Span(b.startMillis, b.endMillis)
                LABEL_5MIN -> {
                    if (placed.any { it.label == LABEL_15MIN && it.startMillis == b.startMillis }) { cancelled += next.due; return null }
                    last5 = Span(b.startMillis, b.endMillis)
                }
                else -> {
                    last15 = b
                    val five = placed.lastOrNull { it.label == LABEL_5MIN && it.startMillis == b.startMillis }
                    if (five != null) {
                        // There through that very 5min break, or on its own? Read without it.
                        val without = stretches(behind.rests + (lived + placed).filter { it !== five }.map { Span(it.startMillis, it.endMillis) }, actions)
                        val t = chosenFrom(LABEL_15MIN, next.due)
                        val alone = without.before(t)?.let { chosenFrom(LABEL_15MIN, it.startMillis) } ?: t
                        if (alone == b.startMillis) { cancelled += dueOf.getValue(five); return null }
                    }
                }
            }
            check(placed.size < 100 + (until - now) / MIN) { "no progress: ${placed.takeLast(4)}" }
            placed += b
            if (b.label == LABEL_5MIN) dueOf[b] = next.due
            resting.add(b.startMillis, b.endMillis)
        }
        return placed.filter { it.startMillis < until }.sortedBy { it.startMillis }
    }

    private fun Span.length() = endMillis - startMillis
}
