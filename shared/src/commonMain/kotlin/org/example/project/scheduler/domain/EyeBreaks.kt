package org.example.project.scheduler.domain

import org.example.project.scheduler.domain.DynamicPeriods.LABEL_15MIN
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_20S
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_5MIN
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.DynamicPeriods.Spec

/**
 * `docs/scheduler/default_scheduler_rules.md` as rewritten on 2026-12-12 — **where the three screen breaks fall ahead of
 * the chip**, read from what is behind it and nothing else: the breaks lived, the points where the user acted and the
 * rests known (where no device of the account was unlocked included). There is no mode. The one place the rules are applied;
 * [BreakMachine] moves the line over it.
 *
 * - **Resting** (no "exhausting the eyes") is where a break, "sleep" or "1h before bed" is, less the points of the
 *   user's actions: an action cuts the stretch it is in, and a break cut before its end is not a whole one.
 * - **One anchor a rule**: the latest. An older one has the latest in its window, or was answered by it.
 * - **In the order the breaks fall**, so each rule reads what the others have placed before it; what it would change of
 *   its own reason to be there is not read again (*"without what is there only because of its own right side … directly
 *   or through other rules"*). A 15min break that lands on a 5min break's start cancels it, unless it is there through it.
 */
object EyeBreaks {
    private const val MIN = 60_000L
    private const val MAX_STEPS = 2_000

    data class Break(val label: String, val startMillis: Long, val endMillis: Long)

    /** What the breaks ahead are read from. Every list may be in any order. */
    data class Behind(
        /** The breaks the chip has entered, whole or cut short by an action ([cut]), and those the user placed, ahead too. */
        val breaks: List<Break> = emptyList(),
        /** The "user action" points inside a rest. Elsewhere one changes nothing: "exhausting the eyes" is there. */
        val actions: List<Long> = emptyList(),
        /** "sleep", "1h before bed", where no device was unlocked, and whatever else the user took the eyes' work away from, behind the chip and ahead. */
        val rests: List<Span> = emptyList(),
        /** Where the user's edits refuse a break, by its label. */
        val refused: Map<String, List<Span>> = emptyMap(),
        /** The three, as the account has them: how long each lasts and how long after its anchor. One left out is off. */
        val specs: List<Spec> = DEFAULT,
    )

    val DEFAULT: List<Spec> = listOf(Spec(LABEL_20S, 20_000L, 20 * MIN), Spec(LABEL_5MIN, 5 * MIN, 60 * MIN), Spec(LABEL_15MIN, 15 * MIN, 120 * MIN))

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

        /** The last stretch of at least [length] starting at or before [x]. */
        fun lastUpTo(x: Long, length: Long): Span? {
            var i = firstEndingFrom(x).coerceAtMost(list.size - 1)
            while (i >= 0) { val s = list[i]; if (s.startMillis <= x && s.durationMillis >= length) return s; i-- }
            return null
        }

        fun firstAfter(x: Long, length: Long): Span? {
            var i = firstEndingFrom(x)
            while (i < list.size) { val s = list[i]; if (s.startMillis > x && s.durationMillis >= length) return s; i++ }
            return null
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
        val specs = behind.specs.filter { it.durationMillis > 0 && it.cadenceMillis > 0 }
        if (specs.isEmpty() || untilMillis <= nowMillis) return emptyList()
        // The dues of a 5min break a 15min one took the place of: placed again without them (once each, so it ends).
        val cancelled = HashSet<Long>()
        // (one due past the window rolls back into it, over a rest shorter than 15 minutes)
        val reach = untilMillis + DynamicPeriods.STRETCH_LONG_MILLIS + MIN
        repeat(MAX_STEPS) { Walk(behind, specs, nowMillis, reach, cancelled).run()?.let { l -> return l.filter { it.startMillis < untilMillis } } }
        error("the breaks ahead of $nowMillis find no order: 5min dues cancelled $cancelled")
    }

    private class Next(val label: String, val due: Long, val at: Long)

    private class Walk(val behind: Behind, specs: List<Spec>, val now: Long, val until: Long, val cancelled: MutableSet<Long>) {
        private val spec = specs.associateBy { it.label }
        private val actions = behind.actions.filter { it <= now }.distinct().sorted()
        private val known = behind.breaks.map { Span(it.startMillis, it.endMillis) }
        private val resting = stretches(behind.rests + known, actions)
        private val placed = ArrayList<Break>()
        private val dueOf = HashMap<Break, Long>()

        /** 15 minutes — or the 15min break's own length, where the account made it shorter: it is a rest by itself. */
        private val rest = minOf(DynamicPeriods.STRETCH_LONG_MILLIS, spec[LABEL_15MIN]?.durationMillis ?: Long.MAX_VALUE)

        private fun wholes(label: String): Stretches {
            val d = spec[label]?.durationMillis ?: return Stretches()
            val all = stretches(behind.breaks.filter { it.label == label }.map { Span(it.startMillis, it.endMillis) }, actions)
            all.list.removeAll { it.durationMillis < d }
            return all
        }

        private val twenties = wholes(LABEL_20S)
        private val fives = wholes(LABEL_5MIN)

        private fun chosenFrom(label: String, x: Long): Long {
            val refused = behind.refused[label].orEmpty()
            val d = spec.getValue(label).durationMillis
            var y = maxOf(x, now + 1)
            while (true) y = refused.firstOrNull { it.startMillis < y + d && y < it.endMillis }?.endMillis ?: return y
        }

        // Where the line stands in each rule: the last stretch that anchors it.
        private var last20: Long? = twenties.lastUpTo(now, 0L)?.endMillis
        private var last5: Long? = null

        // (the 15min break placed last: one owed at the chip falls right of it, out of its anchor's window)
        private var last15: Break? = null

        private fun twenty(): Next? {
            val s = spec[LABEL_20S] ?: return null
            // (one the user placed ahead, in the window, answers the anchor)
            while (true) { val p = last20 ?: break; val q = twenties.lastUpTo(p + s.cadenceMillis, 0L)?.endMillis ?: break; if (q <= p) break; last20 = q }
            var x = chosenFrom(LABEL_20S, last20?.let { it + s.cadenceMillis } ?: Long.MIN_VALUE)
            while (true) {
                val y = chosenFrom(LABEL_20S, resting.at(x)?.endMillis ?: x)
                if (y == x) return Next(LABEL_20S, x, x)
                if (y >= until) return null
                x = y
            }
        }

        /** The 5min or the 15min rule: its latest anchor is the one whose window nothing answers. */
        private fun long(label: String): Next? {
            val gap = (spec[label] ?: return null).cadenceMillis
            fun latest(x: Long): Long? =
                listOfNotNull(
                    resting.lastUpTo(x, rest)?.endMillis,
                    if (label == LABEL_5MIN) fives.lastUpTo(x, 0L)?.endMillis else last15?.let { resting.before(it.endMillis)?.endMillis },
                    if (label == LABEL_5MIN) last5 else null,
                ).maxOrNull()
            var p = latest(now) ?: resting.firstAfter(now, rest)?.endMillis ?: return null
            // (a rest in the window answers the anchor, and is the next one)
            while (true) { val q = latest(maxOf(p + gap, now)) ?: break; if (q <= p) break; p = q }
            if (label == LABEL_5MIN && p + gap in cancelled) {
                // Nothing for this anchor: the next is the first rest after it.
                p = resting.firstAfter(p + gap, rest)?.endMillis ?: return null
                while (true) { val q = latest(p + gap) ?: break; if (q <= p) break; p = q }
                if (p + gap in cancelled) return null
            }
            val t = chosenFrom(label, p + gap)
            if (t >= until) return null
            return Next(label, p + gap, resting.before(t)?.let { chosenFrom(label, it.startMillis) } ?: t)
        }

        /** Null: a 5min break was cancelled after it was placed — walk again without it. */
        fun run(): List<Break>? {
            while (true) {
                val next = listOfNotNull(long(LABEL_15MIN), long(LABEL_5MIN), twenty()).minByOrNull { maxOf(it.due, if (it.label == LABEL_20S) it.at else now + 1) } ?: break
                if (next.at >= until && next.due >= until) break
                val b = Break(next.label, next.at, next.at + spec.getValue(next.label).durationMillis)
                when (next.label) {
                    LABEL_20S -> last20 = b.endMillis
                    LABEL_5MIN -> {
                        val fifteen = placed.any { it.label == LABEL_15MIN && it.startMillis == b.startMillis }
                        if (fifteen && cancelled.add(next.due)) return null
                        last5 = b.endMillis
                        dueOf[b] = next.due
                    }
                    else -> {
                        last15 = b
                        val five = placed.lastOrNull { it.label == LABEL_5MIN && it.startMillis == b.startMillis }
                        if (five != null) {
                            // There through that very 5min break, or on its own? Read without it.
                            val without = stretches(behind.rests + known + placed.filter { it !== five }.map { Span(it.startMillis, it.endMillis) }, actions)
                            val t = chosenFrom(LABEL_15MIN, next.due)
                            val alone = without.before(t)?.let { chosenFrom(LABEL_15MIN, it.startMillis) } ?: t
                            if (alone == b.startMillis && cancelled.add(dueOf.getValue(five))) return null
                        }
                    }
                }
                placed += b
                resting.add(b.startMillis, b.endMillis)
            }
            return placed.sortedWith(compareBy({ it.startMillis }, { it.label }))
        }
    }
}
