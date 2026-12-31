package org.example.project.scheduler.domain

import org.example.project.scheduler.domain.DynamicPeriods.LABEL_5MIN
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.DynamicPeriods.Spec

/**
 * **Where the screen breaks fall from the chip on**: the two goals under *"Eye breaks"* of
 * `docs/scheduler/default constraints and optimization goals.md` (the user's, 2026-12-27), read from what is on the line and nothing
 * else. The one place they are applied; [BreakMachine] moves the line over it. A break is 5 minutes of *"eye
 * rest and moving"*.
 *
 * - **The hour of an intensive `s`** needs one stretch of 5 minutes of it, or of "sleep", that touches `[s, s + 1h]`: so one begins
 *   an hour at most after the first such `s` past the last stretch.
 * - **The two hours of a less intensive `s`**, `[s, s + 2h]`, need a stretch of 15 minutes, or two of 5 apart. Two cost 10 minutes without a task where
 *   the other costs 15, and *"Minimize periods with no task"* comes next: so two, evenly apart ([Way.period]).
 * - **Those are the text's goals, and any others of that form are solved the same** ([Spec.goals], [EyeGoals]): of the ways a goal leaves, the one that
 *   takes the least time from the tasks ([Way.share]).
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
        /** Where there is neither "high eye-strain" nor "light eye-strain", these breaks left aside. */
        val rests: List<Span> = emptyList(),
        val sleeps: List<Span> = emptyList(),
        /** Where what is outside of [rests] is "light eye-strain". */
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

    /** One way to have what a goal asks for: [count] stretches of [length], in [within]. */
    private class Way(val count: Int, val length: Long, val within: Long) {
        /** Stretches this long after each other's start, and no longer, leave [count] of them touching every closed [within]. */
        val period: Long = (within + length) / count

        /** The part of the time they take, begun every [period]. */
        val share: Double = count * length.toDouble() / (within + length)

        fun counts(s: Span): Boolean = s.durationMillis >= length - OPEN_ENDS_MILLIS

        /** All [count] of them: one as long as they take evenly spread, the work between them included (a night is not one of three). */
        fun all(s: Span): Boolean = s.durationMillis >= (count - 1) * period + length - OPEN_ENDS_MILLIS
    }

    private const val NEVER_BEFORE = Long.MIN_VALUE / 8

    private class Goal(val light: Boolean, val within: Long, val ways: List<Way>)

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
    fun reachBack(specs: List<Spec>): Long = specs.maxOfOrNull { it.longestMillis } ?: 0L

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
        private val spec = line.specs.firstOrNull { it.label == LABEL_5MIN && it.durationMillis > 0 && it.cadenceMillis > 0 }
        private val goals: List<Goal> = spec?.goals.orEmpty().map { g -> Goal(g.light, g.withinMillis, g.rests.map { Way(it.count, it.lengthMillis, g.withinMillis) }) }
        private val lengths: List<Long> = goals.flatMap { g -> g.ways.map { it.length } }.distinct()
        private val shortest: Long = lengths.minOrNull() ?: spec?.durationMillis ?: 0L

        private val refusedAtChip = spec != null && spec.label in line.refusedAtChip
        private val refused: Stretches
        private val notFrom: Stretches
        private val pausing: Stretches
        private val filled: Stretches

        /** Neither kind of screen task, the breaks of these rules left aside; and with them. */
        private val given: Stretches
        private val rests: Stretches
        private val less: Stretches

        /** "eye rest and moving" or "sleep". */
        private val away: Stretches

        /** Where the walk is: the index in [away] of the last stretch gone through that is long enough for a goal, -1: none. */
        private var at = -1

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
                // (*"User action … → "high eye-strain" (but a mode rule wins over it)"*: no point is taken out of these)
                line.passed.filter { ChipMode.lessIntensive(it.mode) }.forEach { s.add(it.startMillis, it.endMillis) }
            }
            rests = Stretches().also { it.list += given.list }
            away = Stretches().also { it.list += placed.list }
            for (b in line.breaks) if (b.label == LABEL_5MIN) lay(b.startMillis, b.endMillis)
            for (s in line.around.sleeps) away.add(s.startMillis, s.endMillis)
            for (i in away.list.indices) {
                if (away.list[i].startMillis > now) break
                if (counts(away.list[i])) at = i
            }
        }

        private fun counts(s: Span): Boolean = s.durationMillis >= shortest - OPEN_ENDS_MILLIS

        /** The index of the first stretch that counts after the last one gone through. */
        private fun known(): Int {
            var k = at + 1
            while (k < away.list.size && !counts(away.list[k])) k++
            return k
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
         * A break asked for: the latest it may begin for no hour to be without what it needs; from where on it is asked for; the first place it
         * may be at and still touch the hour it is for, which gains nothing where a later one can be; how it is to be; and [by], the others not
         * evenly apart after it.
         */
        private class Asked(val by: Long, val since: Long, val least: Long, val way: Way, val hard: Long, val lacking: Int) {
            /** Whether one of [length] begun at [start] leaves what this asks for its place: the others after it too. */
            fun fits(start: Long, length: Long): Boolean = start <= hard && (lacking == 1 || start + length <= hard + way.length)
        }

        /** What all that ask for one by the time of [first], the one that does the soonest, ask for: [least] is where it still touches the hour of each. */
        private class Due(val first: Asked, val since: Long, val least: Long, val length: Long, val asked: List<Asked>) {
            val by: Long get() = first.by
        }

        private fun due(): Due? {
            val asked = goals.flatMap(::askedBy)
            val soonest = asked.minByOrNull { it.by } ?: return null
            // (a longer one that comes in time for all is that one)
            val first = asked.filter { b -> b.way.length > soonest.way.length && asked.all { it.fits(b.by, b.way.length) } }.minByOrNull { it.by } ?: soonest
            val all = asked.filter { it.since <= first.by }
            // (one a longer one would be asked for before it is over is that one)
            return Due(first, all.maxOf { it.since }, all.maxOf { it.least }, all.filter { b -> b === first || lost(b, first) || b.by <= first.by + first.way.length && asked.all { it === first && it.lacking == 1 || it.fits(first.by, maxOf(b.way.length, first.way.length)) } }.maxOf { it.way.length }, asked)
        }

        /** Whether [b], longer, has no place left once the break of [first] is there. */
        private fun lost(b: Asked, first: Asked): Boolean =
            b.way.length > first.way.length && b.hard >= now && b.lacking == 1 && place(maxOf(first.by, now) + first.way.length + 1, b.hard, b.way.length) == null

        /** The last place in `[from, to]` for a break of [d] that goes on with none of the stretches ahead. */
        private fun place(from: Long, to: Long, d: Long): Long? {
            var y = to
            while (true) {
                val p = lastFree(from, y, d) ?: return null
                var k = known()
                var hit: Span? = null
                while (k < away.list.size && away.list[k].startMillis <= p + d) { if (away.list[k].endMillis >= p) hit = away.list[k]; k++ }
                y = (hit ?: return p).startMillis - d - 1
            }
        }

        /**
         * What [goal] asks for: for the first `s` past the last stretch, which has none yet, then for the first past the one before it, which has that
         * one, and so on while something lacks.
         */
        private fun askedBy(goal: Goal): List<Asked> {
            val out = ArrayList<Asked>()
            val end = away.list.getOrNull(at)?.endMillis ?: (Long.MIN_VALUE / 4)
            val had = IntArray(goal.ways.size)
            var before = NEVER
            var i = at
            while (true) {
                while (i >= 0 && goal.ways.none { it.counts(away.list[i]) }) i--
                // (what ended by the last stretch is lost)
                // (nor is what ended by now to be had, by one that had some)
                val from = maxOf(away.list.getOrNull(i)?.endMillis ?: (Long.MIN_VALUE / 4), maxOf(end, if (had.any { it > 0 }) now else NEVER_BEFORE) - goal.within + 1)
                if (from >= before) return out
                val s = firstEyes(from, goal.light)
                if (s < before) {
                    val k = goal.ways.indices.minByOrNull { goal.ways[it].let { w -> (w.count - had[it]) * w.share / w.count } }!!
                    val way = goal.ways[k]
                    val by = maxOf(latest(goal, way, way.count - had[k], s, evenly = true), end + 1)
                    // (many rests in a short time: the first begins before what it is for)
                    val since = if (s >= end) minOf(s, by) else end + 1
                    // (*i* is closed: one that ends right where it begins overlaps it, on its own beside the last one)
                    out += Asked(by, since, if (s >= end) minOf(since, maxOf(s - way.length, end + 1)) else since, way, maxOf(by, latest(goal, way, way.count - had[k], s, evenly = false)), way.count - had[k])
                }
                if (i < 0) return out
                goal.ways.forEachIndexed { k, w -> if (w.all(away.list[i])) had[k] = w.count else if (w.counts(away.list[i])) had[k]++ }
                if (goal.ways.indices.any { had[it] >= goal.ways[it].count }) return out
                before = away.list[i].startMillis
                i--
            }
        }

        /** The latest the first of the [lacking] stretches [s] still asks for may begin, the others having their place after it. */
        private fun latest(goal: Goal, way: Way, lacking: Int, s: Long, evenly: Boolean): Long {
            val period = if (evenly) way.period else way.length + 1
            val last = s + goal.within
            val from = maxOf(s - way.length, now)
            // (one that is there already is one of them, where the others have their place after it)
            var there = 0
            var after = maxOf(s, now)
            var first = NEVER
            var k = known()
            val taken = ArrayList<Span>()
            while (k < away.list.size && away.list[k].startMillis <= last) {
                val a = away.list[k++]
                if (a.endMillis < s) continue
                taken += a
                if (goal.ways.any { it.all(a) }) return last
                if (!way.counts(a)) continue
                if (++there >= lacking) return last
                first = minOf(first, a.startMillis)
                after = maxOf(after, a.endMillis + 1)
            }
            if (there > 0 && lastFree(after, last, way.length) != null) return maxOf(first, last - (lacking - there - 1) * period)
            /** The last place in `[from, to]` that goes on with none of those there. */
            fun apart(to: Long): Long? {
                var y = to
                while (true) {
                    val p = lastFree(from, y, way.length) ?: return null
                    y = taken.lastOrNull { it.startMillis <= p + way.length && it.endMillis >= p }?.let { it.startMillis - way.length - 1 } ?: return p
                }
            }
            // (evenly apart, and sooner where the next would have no place left)
            var place = apart(maxOf(last, now))
            var by = if (there > 0) place ?: last else last
            for (n in 1 until lacking - there) {
                val beside = place?.let { it - way.length - 1 }?.takeIf { it >= from }
                by = minOf(last - n * period, beside ?: NEVER)
                place = beside?.let { apart(minOf(by, it)) }
            }
            return by
        }

        /** The first position from [x] on where a whole break of [d] can be. */
        private fun free(x: Long, d: Long): Long {
            var y = x
            while (y < NEVER) {
                val r = refused.covering(y) ?: refused.after(y)?.takeIf { it.startMillis < y + d }
                y = r?.endMillis ?: notFrom.covering(y)?.endMillis ?: return y
            }
            return NEVER
        }

        /** The last position in `[from, to]` where a whole break of [d] can be. */
        private fun lastFree(from: Long, to: Long, d: Long): Long? {
            var y = to
            while (y >= from) {
                val r = refused.covering(y) ?: refused.after(y)?.takeIf { it.startMillis < y + d }
                y = if (r != null) r.startMillis - d else notFrom.covering(y)?.let { it.startMillis - 1 } ?: return y
            }
            return null
        }

        /** How much of a break of [d] begun at [s] is no task's anyway. */
        private fun spared(s: Long, d: Long): Long {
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
         * sooner, the ones after it are too, for [d] every [period]. So one wholly in a rest is always better than one that is not.
         */
        private fun cheapest(from: Long, to: Long, d: Long, period: Long): Long? {
            var best = lastFree(from, to, d)
            var most = best?.let { spared(it, d) * period - (to - it) * d } ?: return null
            var i = given.firstEndingAfter(from)
            while (i < given.list.size && given.list[i].startMillis < to + d) {
                val g = given.list[i++]
                // (what it spares only bends at the ends of a rest)
                for (x in longArrayOf(minOf(g.endMillis - d, to), g.startMillis)) {
                    if (x < from || x > to || free(x, d) != x) continue
                    val worth = spared(x, d) * period - (to - x) * d
                    if (worth > most || worth == most && x > best!!) { best = x; most = worth }
                }
            }
            return best
        }

        fun next(): Put? {
            spec ?: return null
            while (true) {
                val asked = due()
                val known = known()
                val next = away.list.getOrNull(known)
                if (asked == null) { if (next == null) return null; at = known; continue }
                // (too short for what is asked, and nothing has its place after it: it goes before)
                val short = next != null && !asked.first.way.counts(next) && place(maxOf(now, next.endMillis + 1), asked.first.hard, asked.first.way.length) == null
                val beside = if (short) place(maxOf(asked.first.least, now), minOf(asked.first.hard, next!!.startMillis - 1), asked.first.way.length) else null
                if (beside == null && next != null && next.startMillis <= maxOf(asked.by, now) + NO_PLACE_MILLIS) { at = known; continue }
                var d = asked.length
                val period = asked.first.way.period
                val from = maxOf(asked.since, now)
                val latest = maxOf(minOf(asked.by, beside ?: NEVER), from)
                // (due where it is refused: right before that, or as soon after as it can be)
                var s = cheapest(from, latest, d, period) ?: cheapest(maxOf(asked.least, now), latest, d, period) ?: cheapest(maxOf(asked.first.least, now), latest, d, period) ?: free(latest, d)
                // (a longer one that comes too late for the first is another)
                if (s > latest && asked.first.way.length < d) {
                    d = asked.first.way.length
                    s = cheapest(maxOf(asked.first.least, now), latest, d, period) ?: free(latest, d)
                }
                // (what has no place before that one, and has one now, goes first)
                if (s > latest) {
                    val other = asked.asked.filter { it !== asked.first && it.hard in now until s }.minByOrNull { it.hard }
                    val sooner = other?.let { o -> place(maxOf(o.least, now), maxOf(o.by, now), o.way.length) ?: place(maxOf(o.least, now), o.hard, o.way.length) }
                    if (other != null && sooner != null && sooner < s) { d = other.way.length; s = sooner }
                }
                if (next != null && next.startMillis <= s) { at = known; continue }
                if (s >= NEVER) return null
                // (what runs into a night is one stretch with it)
                val end = minOf(s + d, next?.startMillis ?: NEVER)
                lay(s, end)
                fill(s, end)
                for (k in spec.keeps) if (k.label == spec.label) refused.add(s + k.fromMillis, s + k.toMillis)
                val i = away.firstEndingAfter(s)
                // (one that touches the last stretch goes on with it)
                at = i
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
            if (asked != null) { at(asked.by); at(asked.since); at(asked.least) }
            for (s in listOf(given, away)) {
                s.covering(now)?.let { at(now + 1); for (d in lengths) at(it.endMillis - d); at(it.endMillis) }
                s.after(now)?.let { at(it.startMillis); for (d in lengths) at(it.endMillis - d) }
            }
            less.covering(now)?.let { at(it.endMillis) } ?: less.after(now)?.let { at(it.startMillis) }
            refused.covering(now)?.let { at(it.endMillis) }
            return next
        }
    }
}
