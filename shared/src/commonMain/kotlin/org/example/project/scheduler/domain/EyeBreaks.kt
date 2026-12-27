package org.example.project.scheduler.domain

import org.example.project.scheduler.domain.DynamicPeriods.LABEL_5MIN
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.DynamicPeriods.Spec

/**
 * **Where the screen breaks fall from the chip on**: the two goals under *"Screen breaks"* of
 * `docs/scheduler/default constraints and optimization goals.md` (the user's, 2026-12-27), read from what is on the line and nothing
 * else. The one place they are applied; [BreakMachine] moves the line over it. A break is 5 minutes of *"away from screen and
 * moving"*.
 *
 * - **The hour of an intensive `s`** needs one stretch of 5 minutes of it, or of "sleep", that touches `[s, s + 1h]`: so one begins
 *   an hour at most after the first such `s` past the last stretch.
 * - **The two hours of a less intensive `s`**, `[s, s + 2h]`, need a stretch of 15 minutes, or two of 5 apart. Two cost 10 minutes without a task where
 *   the other costs 15, and *"Minimize periods with no task"* comes next: so two, evenly apart ([Walk.half]).
 * - **As late as that allows**, for the fewest of them — but where it costs no time a task would have had (somebody who needs no screen
 *   is there, or nobody can be), such a place comes first ([Walk.cheapest]).
 * - **Where it is refused** there, it comes right before; and only where it cannot, after it.
 * - **An hour that has none already**: *"the necessary distance to extend i must be as low as possible"*, so at once.
 */
object EyeBreaks {
    private const val MIN = 60_000L
    private const val MAX_STEPS = 100_000

    /** What an open stretch of whole milliseconds lacks of its length. */
    private const val OPEN_ENDS_MILLIS = 2L

    /** Before a stretch that comes this soon anyway, no break is put. */
    private const val NO_PLACE_MILLIS = 2_000L

    /** Past this, nothing is ever asked for: what the user forbade for ever. */
    private const val NEVER = Long.MAX_VALUE / 2

    /** A break on the line, or a piece of one: `[startMillis, endMillis)`. */
    data class Break(val label: String, val startMillis: Long, val endMillis: Long)

    /** Where the line went in a mode ([ChipMode]). */
    data class Passed(val startMillis: Long, val endMillis: Long, val mode: Int)

    /** The line around the breaks, behind the chip and ahead: each merged and in order, the user's actions left in. */
    data class Around(
        /** Where there is neither "intensive screen tasks" nor "less intensive screen tasks", these breaks left aside. */
        val rests: List<Span> = emptyList(),
        val sleeps: List<Span> = emptyList(),
        /** Where what is outside of [rests] is "less intensive screen tasks". */
        val less: List<Span> = emptyList(),
    )

    /** What the breaks from the chip on are read from. */
    data class Line(
        val around: Around = Around(),
        /** The breaks that are on it: behind the chip, the ones it is in, and what those go on with. */
        val breaks: List<Break> = emptyList(),
        /** The "user action" points, at or behind the chip. */
        val actions: List<Long> = emptyList(),
        /** Where the line went in a mode that leaves something, the chip's own position included. */
        val passed: List<Passed> = emptyList(),
        /** Where something else keeps a break out, by its label, besides [Spec.refused]. */
        val refused: Map<String, List<Span>> = emptyMap(),
        /** The breaks a mode refuses where the chip is. */
        val refusedAtChip: Set<String> = emptySet(),
        /** The breaks the account has: one, or none where it is off. */
        val specs: List<Spec> = DEFAULT,
    )

    val DEFAULT: List<Spec> = listOf(Spec(LABEL_5MIN, 5 * MIN, 60 * MIN))

    /** A break put on `[startMillis, endMillis)`. */
    class Put(
        val label: String,
        val startMillis: Long,
        val endMillis: Long,
        /** The latest it could have been, before it was moved to where it costs nothing. */
        val dueMillis: Long,
        val pieces: List<Span>,
        /** It begins right after the chip, whose own position is excluded from it. */
        val afterChip: Boolean = false,
    )

    /** How far past a window a break that reaches into it is looked for. They are put in order: none begins before an earlier one. */
    fun reachBack(specs: List<Spec>): Long = specs.maxOfOrNull { it.durationMillis } ?: 0L

    /** Disjoint stretches in order; touching ones are one. */
    private class Stretches {
        val list = ArrayList<Span>()

        /** The index of the first that ends after [x]. */
        fun firstEndingAfter(x: Long): Int {
            var lo = 0
            var hi = list.size
            while (lo < hi) { val mid = (lo + hi) ushr 1; if (list[mid].endMillis <= x) lo = mid + 1 else hi = mid }
            return lo
        }

        fun add(start: Long, end: Long) {
            if (end <= start) return
            // (most come in order)
            if (list.isEmpty() || list.last().endMillis < start) { list += Span(start, end); return }
            val i = firstEndingAfter(start - 1)
            var a = start
            var b = end
            var j = i
            while (j < list.size && list[j].startMillis <= end) { a = minOf(a, list[j].startMillis); b = maxOf(b, list[j].endMillis); j++ }
            if (j == i + 1) { list[i] = Span(a, b); return }
            if (j > i) list.subList(i, j).clear()
            list.add(i, Span(a, b))
        }

        fun covering(x: Long): Span? = list.getOrNull(firstEndingAfter(x))?.takeIf { it.startMillis <= x }

        /** The first that begins after [x]. */
        fun after(x: Long): Span? { val i = firstEndingAfter(x); return list.getOrNull(if (i < list.size && list[i].startMillis <= x) i + 1 else i) }

        /** The first position from [x] on that is in none. */
        fun outside(x: Long): Long = covering(x)?.endMillis ?: x
    }

    private fun of(spans: Iterable<Span>): Stretches = Stretches().also { s -> for (x in spans.sortedBy { it.startMillis }) s.add(x.startMillis, x.endMillis) }

    /** [this] without what is in [holes]. */
    private fun Stretches.minus(holes: Stretches): Stretches {
        if (holes.list.isEmpty() || list.isEmpty()) return this
        val out = Stretches()
        var k = 0
        for (s in list) {
            while (k < holes.list.size && holes.list[k].endMillis <= s.startMillis) k++
            var from = s.startMillis
            var j = k
            while (j < holes.list.size && holes.list[j].startMillis < s.endMillis) {
                if (holes.list[j].startMillis > from) out.list += Span(from, holes.list[j].startMillis)
                from = maxOf(from, holes.list[j].endMillis)
                j++
            }
            if (from < s.endMillis) out.list += Span(from, s.endMillis)
        }
        return out
    }

    /** The breaks from [nowMillis] on, in order, found as they are asked for. It does not end by itself. */
    fun puts(line: Line, nowMillis: Long): Sequence<Put> = sequence {
        val walk = Walk(line, nowMillis)
        repeat(MAX_STEPS) { yield(walk.next() ?: return@sequence) }
        error("the breaks from $nowMillis on never end")
    }

    /** [Walk.turn]. */
    fun nextTurn(line: Line, nowMillis: Long): Long = Walk(line, nowMillis).turn()

    /** The breaks that begin in `[nowMillis, untilMillis)`, in order. */
    fun ahead(line: Line, nowMillis: Long, untilMillis: Long): List<Break> =
        puts(line, nowMillis).takeWhile { it.startMillis < untilMillis }.map { Break(it.label, it.startMillis, it.endMillis) }.toList()

    private class Walk(line: Line, private val now: Long) {
        private val spec = line.specs.firstOrNull { it.label == LABEL_5MIN && it.durationMillis > 0 && it.cadenceMillis > it.durationMillis }
        private val d = spec?.durationMillis ?: 0L
        private val hour = spec?.cadenceMillis ?: 0L

        /** *"i=[s, s+2h], s has "less intensive screen tasks""*. */
        private val twoHours = 2 * hour

        /** Two breaks this long after each other's end leave two closed hours touching both, whichever `s` they begin at. */
        private val half = (twoHours - d) / 2
        private val long = 3 * d - OPEN_ENDS_MILLIS

        private val refusedAtChip = spec != null && spec.label in line.refusedAtChip
        private val refused: Stretches
        private val notFrom: Stretches
        private val pausing: Stretches
        private val filled: Stretches

        /** Neither kind of screen task, the breaks of these rules left aside; and with them. */
        private val given: Stretches
        private val rests: Stretches
        private val less: Stretches

        /** "away from screen and moving" or "sleep". */
        private val away: Stretches

        /** Where the walk is: the index in [away] of the last stretch of 5 minutes gone through, -1: none; and the end of the one before it. */
        private var at = -1
        private var endBefore: Long? = null

        init {
            val points = of(line.actions.map { Span(it, it + 1) })
            val withEyes = of(line.passed.filter { ChipMode.usesEyes(it.mode) }.map { Span(it.startMillis, it.endMillis) }).also { s -> points.list.forEach { s.add(it.startMillis, it.endMillis) } }
            refused = of(spec?.refused.orEmpty() + line.refused[spec?.label].orEmpty() + points.list + line.passed.filter { spec != null && ChipMode.refuses(it.mode, spec.label) }.map { Span(it.startMillis, it.endMillis) })
            if (refusedAtChip) refused.add(now, now + 1)
            notFrom = of(spec?.notFrom.orEmpty())
            pausing = of(spec?.pausing.orEmpty())
            filled = of(spec?.filled.orEmpty())
            // (*"Mode rules win over user edits"*: one they placed is not where the chip went in a mode that refuses it)
            val placed = of(spec?.placed.orEmpty()).minus(withEyes)
            val passedResting = line.passed.filter { ChipMode.restsEyes(it.mode) }.map { Span(it.startMillis, it.endMillis) }
            given = of(line.around.rests + placed.list + passedResting).minus(withEyes)
            less = of(line.around.less).minus(points).also { s ->
                val intense = of(line.passed.filter { ChipMode.usesEyes(it.mode) && !ChipMode.lessIntensive(it.mode) }.map { Span(it.startMillis, it.endMillis) })
                val left = s.minus(intense).list.toList()
                s.list.clear()
                left.forEach { s.add(it.startMillis, it.endMillis) }
                // (*"User action … → "intensive screen tasks" (but a mode rule wins over it)"*: no point is taken out of these)
                line.passed.filter { ChipMode.lessIntensive(it.mode) }.forEach { s.add(it.startMillis, it.endMillis) }
            }
            rests = Stretches().also { it.list += given.list }
            away = Stretches().also { it.list += placed.list }
            for (b in line.breaks) if (b.label == LABEL_5MIN) lay(b.startMillis, b.endMillis)
            for (s in line.around.sleeps) away.add(s.startMillis, s.endMillis)
            for (i in away.list.indices) {
                if (away.list[i].startMillis > now) break
                if (counts(away.list[i])) goThrough(i)
            }
        }

        private fun counts(s: Span): Boolean = s.durationMillis >= d - OPEN_ENDS_MILLIS

        /** The index of the first stretch that counts after the last one gone through. */
        private fun known(): Int {
            var k = at + 1
            while (k < away.list.size && !counts(away.list[k])) k++
            return k
        }

        private fun nextKnown(): Span? = away.list.getOrNull(known())

        private fun goThrough(i: Int) {
            endBefore = if (at < 0) null else away.list[at].endMillis
            at = i
        }

        private fun lay(start: Long, end: Long) {
            rests.add(start, end)
            away.add(start, end)
        }

        /** The first position from [x] on with a screen task of either kind, and of the one asked for. */
        private fun firstEyes(x: Long, lessIntensive: Boolean): Long {
            var y = x
            while (y < NEVER) {
                y = rests.outside(y)
                val l = less.covering(y)
                if ((l != null) == lessIntensive) return y
                y = if (l != null) l.endMillis else less.after(y)?.startMillis ?: return NEVER
            }
            return NEVER
        }

        /**
         * The latest the next break may begin for no hour to be without what it needs; the first place it may be for all that ask for one
         * by then (before it, one of them would ask for another); the first where it still touches the hour of each, which gains nothing where
         * a later one can be; and that of the one that asks for it the soonest.
         */
        private inner class Due(val due: Long, val since: Long, val touching: Long, val least: Long)

        private fun due(): Due {
            val last = away.list.getOrNull(at)
            val end = last?.endMillis ?: Long.MIN_VALUE / 4
            var due = NEVER
            var soonest = 0
            val since = longArrayOf(NEVER, NEVER, NEVER)
            val least = longArrayOf(NEVER, NEVER, NEVER)
            fun asks(k: Int, from: Long, by: Long) {
                if (from >= NEVER) return
                since[k] = from
                // (*i* is closed: one that ends right where it begins overlaps it, on its own beside the last one)
                least[k] = if (k == 2) from else minOf(from, maxOf(from - d, end + 1))
                if (by < due) { due = by; soonest = k }
            }
            firstEyes(end, false).let { asks(0, it, it + hour) }
            firstEyes(end, true).let { x ->
                // (sooner than half of it where the second would have no place left in the two hours)
                val second = if (x < NEVER) lastFree(maxOf(x, now), maxOf(x + twoHours, now)) else null
                // (and one that is there already is one of the two, where the other has its place after it; a long one is all they need)
                val there = nextKnown()?.takeIf { x < NEVER && it.startMillis - twoHours <= x }
                val enough = there != null && (there.durationMillis >= long || lastFree(maxOf(there.endMillis + 1, now), x + twoHours) != null)
                if (enough) asks(1, x, x + twoHours) else asks(1, x, minOf(x + half, second?.let { it - d - 1 }?.takeIf { it >= maxOf(x, now) } ?: NEVER))
            }
            // (what was before the last stretch has that one alone, unless it is a long one; two hours that ended by then are lost)
            if (last != null && last.durationMillis < long) {
                val before = firstEyes(maxOf(endBefore ?: (Long.MIN_VALUE / 4), end - twoHours + 1), true)
                if (before < last.startMillis) asks(2, end + 1, before + twoHours)
            }
            val all = since.indices.filter { since[it] <= due }
            return Due(due, all.maxOfOrNull { since[it] } ?: NEVER, all.maxOfOrNull { least[it] } ?: NEVER, least[soonest])
        }

        /** The first position from [x] on where a whole break can be. */
        private fun free(x: Long): Long {
            var y = x
            while (y < NEVER) {
                val r = refused.covering(y) ?: refused.after(y)?.takeIf { it.startMillis < y + d }
                y = r?.endMillis ?: notFrom.covering(y)?.endMillis ?: return y
            }
            return NEVER
        }

        /** The last position in `[from, to]` where a whole break can be. */
        private fun lastFree(from: Long, to: Long): Long? {
            var y = to
            while (y >= from) {
                val r = refused.covering(y) ?: refused.after(y)?.takeIf { it.startMillis < y + d }
                y = if (r != null) r.startMillis - d else notFrom.covering(y)?.let { it.startMillis - 1 } ?: return y
            }
            return null
        }

        /** How much of a break begun at [s] is no task's anyway. */
        private fun spared(s: Long): Long {
            fun over(of: Stretches): Long {
                var sum = 0L
                var i = of.firstEndingAfter(s)
                while (i < of.list.size && of.list[i].startMillis < s + d) { sum += minOf(of.list[i].endMillis, s + d) - maxOf(of.list[i].startMillis, s); i++ }
                return sum
            }
            return (over(given) - over(pausing)).coerceAtLeast(0L)
        }

        /**
         * Where in `[from, to]` a break takes the least from the tasks, begun at [to] if it can be or as late as it can: each minute it is
         * sooner, the ones after it are too, for [d] every `hour + d`. So one wholly in a rest is always better than one that is not.
         */
        private fun cheapest(from: Long, to: Long): Long? {
            var best = lastFree(from, to)
            var most = best?.let { spared(it) * (hour + d) - (to - it) * d } ?: return null
            var i = given.firstEndingAfter(from)
            while (i < given.list.size && given.list[i].startMillis < to + d) {
                val g = given.list[i++]
                // (what it spares only bends at the ends of a rest)
                for (x in longArrayOf(minOf(g.endMillis - d, to), g.startMillis)) {
                    if (x < from || x > to || free(x) != x) continue
                    val worth = spared(x) * (hour + d) - (to - x) * d
                    if (worth > most || worth == most && x > best!!) { best = x; most = worth }
                }
            }
            return best
        }

        fun next(): Put? {
            spec ?: return null
            while (true) {
                val asked = due()
                val due = asked.due
                val known = known()
                val next = away.list.getOrNull(known)
                if (next != null && next.startMillis <= maxOf(due, now) + NO_PLACE_MILLIS) { goThrough(known); continue }
                if (due >= NEVER) { if (next == null) return null; goThrough(known); continue }
                val from = maxOf(asked.since, now)
                val latest = maxOf(due, from)
                // (due where it is refused: right before that, or as soon after as it can be)
                val s = cheapest(from, latest) ?: cheapest(maxOf(asked.touching, now), latest) ?: cheapest(maxOf(asked.least, now), latest) ?: free(latest)
                if (next != null && next.startMillis <= s) { goThrough(known); continue }
                if (s >= NEVER) return null
                // (what runs into a night is one stretch with it)
                val end = minOf(s + d, next?.startMillis ?: NEVER)
                lay(s, end)
                fill(s, end)
                for (k in spec.keeps) if (k.label == spec.label) refused.add(s + k.fromMillis, s + k.toMillis)
                val i = away.firstEndingAfter(s)
                // (one that touches the last stretch goes on with it)
                if (i != at) goThrough(i)
                return Put(spec.label, s, end, latest, listOf(Span(s, end)), afterChip = refusedAtChip && s == now + 1)
            }
        }

        /** Whoever needs no screen is in the break too. */
        private fun fill(start: Long, end: Long) {
            var x = start
            while (x < end) {
                val f = filled.covering(x) ?: filled.after(x)?.takeIf { it.startMillis < end } ?: return
                given.add(maxOf(x, f.startMillis), minOf(end, f.endMillis))
                x = f.endMillis
            }
        }

        /**
         * Where the chip must stop at the latest in a mode that leaves something behind it: what is ahead is no longer the same there, a
         * rest or a stretch the mode eats, or a place that cost nothing and is behind the chip.
         */
        fun turn(): Long {
            var next = Long.MAX_VALUE
            fun at(x: Long) { if (x > now) next = minOf(next, x) }
            val asked = due()
            if (asked.due < NEVER) { at(asked.due); at(asked.since); at(asked.touching) }
            for (s in listOf(given, away)) {
                s.covering(now)?.let { at(now + 1); at(it.endMillis - d); at(it.endMillis) }
                s.after(now)?.let { at(it.startMillis); at(it.endMillis - d) }
            }
            less.covering(now)?.let { at(it.endMillis) } ?: less.after(now)?.let { at(it.startMillis) }
            refused.covering(now)?.let { at(it.endMillis) }
            return next
        }
    }
}
