package org.example.project.scheduler.domain

import org.example.project.scheduler.domain.DynamicPeriods.LABEL_15MIN
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_20S
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_5MIN
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.DynamicPeriods.Spec

/**
 * `docs/scheduler/default_scheduler_rules_english.md` as the user rewrote it on 2026-12-23 — **where the three screen breaks
 * fall ahead of the chip**, read from what is behind it and what is planned, and nothing else. The one place the rules are
 * applied; [BreakMachine] moves the line over it, and holds a break back while no device is unlocked.
 *
 * What is drawn ahead is what the chip will leave as it moves on, a device unlocked and nobody acting: *"t = max(i + d, now)"*
 * read at each of its positions.
 *
 * - **Resting** (no "exhausting the eyes") is where a break, "sleep", "1h before bed" or a lock is, less the points of the
 *   user's actions: an action cuts the stretch it is in.
 * - **"sleep" is as good as a 20s break** to the 20s rule ([Spec.sameAs]).
 * - **One anchor a rule**: the latest, a piece of a break as good as a whole one (*"i … has "20s break" or "sleep""*). An older
 *   one would ask for a break for ever.
 * - **Each of the three rolls back**: due in or right after a rest, it starts where the rest started, or at the chip. A rest
 *   has one 20s break: one due later in it is that one, and the next is at the rest's end.
 * - **"[0, d] at l where it is possible"**, position by position: a break starts at the first one nothing refuses, and is cut
 *   where something does. **A piece is owed a whole one** (*"placed as close as possible to l at least d after it"*): at the
 *   first position from its end where one can be ([Walk.owed]), whatever is due — and in mode "rest" too, which only keeps
 *   the chip out of those *"placed at t"*.
 * - **In the order they are due**, so each rule reads what the others have placed before it. *"If a “15min break” ends up at a
 *   “5min break”, the “5min break” is removed"*: whole, whichever of its five minutes the other begins in, and it is owed none
 *   ([Walk.fifteenAt]). The 15min one read it there to roll back; the others are read again without it ([Walk.removeAt]).
 */
object EyeBreaks {
    private const val MIN = 60_000L
    private const val MAX_STEPS = 20_000

    /** How far one [Walk] goes. */
    private const val STRIDE_MILLIS = 24 * 60 * MIN

    /** What an open stretch of whole milliseconds lacks of its length: a rest between two actions 15 minutes apart is one of 15. */
    private const val OPEN_ENDS_MILLIS = 2L

    /** What is left before a refusal, or between two, is a place for a break from this long on: less is rounding. */
    private const val SLIVER_MILLIS = 1_000L

    data class Break(val label: String, val startMillis: Long, val endMillis: Long) {
        /** When its rule asked for it, where it starts before that: at the start of the rest it was due in or right after. */
        var pulledFromMillis: Long? = null
            internal set
    }

    /** What the breaks ahead are read from. Every list may be in any order. */
    data class Behind(
        /** The breaks the chip has entered, whole or cut short by an action ([cut]), and those the user placed, ahead too. */
        val breaks: List<Break> = emptyList(),
        /** The "user action" points inside a rest. Elsewhere one changes nothing: "exhausting the eyes" is there. */
        val actions: List<Long> = emptyList(),
        /**
         * "sleep", "1h before bed", and whatever else the user took the eyes' work away from, behind the chip and ahead; and,
         * behind it only, where no device was unlocked.
         */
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

        /** The stretch that holds just before [x], and may go on. */
        fun before(x: Long): Span? = list.getOrNull(firstEndingFrom(x))?.takeIf { it.startMillis < x }

        /** The last stretch of at least [length] starting at or before [x]. */
        fun lastUpTo(x: Long, length: Long): Span? {
            var i = firstEndingFrom(x).coerceAtMost(list.size - 1)
            while (i >= 0) { val s = list[i]; if (s.startMillis <= x && s.durationMillis >= length) return s; i-- }
            return null
        }

        /** The end of the last stretch of which at least [length] is there by [x]. */
        fun lastHadBy(x: Long, length: Long): Long? {
            var i = firstEndingFrom(x).coerceAtMost(list.size - 1)
            while (i >= 0) { val s = list[i]; if (minOf(s.endMillis, x + 1) - s.startMillis >= length) return s.endMillis; i-- }
            return null
        }

        fun firstAfter(x: Long, length: Long): Span? {
            var i = firstEndingFrom(x)
            while (i < list.size) { val s = list[i]; if (s.startMillis > x && s.durationMillis >= length) return s; i++ }
            return null
        }

        /** From the last stretch that ended by [x] on. */
        fun fromLastBy(x: Long): Int = maxOf(0, firstEndingFrom(x + 1) - 1)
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

    /** The breaks from right of the chip ([nowMillis]) that start before [untilMillis], in order; [falls]: [walked]. */
    fun ahead(behind: Behind, nowMillis: Long, untilMillis: Long, falls: Boolean = true): List<Break> = walked(behind, nowMillis, untilMillis, falls = falls).toList()

    /**
     * [ahead], found as they are asked for. What is drawn ahead is what the chip leaves as it moves on, so it is moved on by
     * [stride] at a time, and carries what the rules can still read ([Walk.readAt]): a far week costs what it holds, not what
     * lies before it.
     *
     * [falls]: whether those that fall due begin; false while the chip is in mode "rest", which keeps it out of them, and what a
     * piece is owed is all there is.
     */
    internal fun walked(behind: Behind, nowMillis: Long, untilMillis: Long, stride: Long = STRIDE_MILLIS, falls: Boolean = true): Sequence<Break> = sequence {
        val specs = behind.specs.filter { it.durationMillis > 0 && it.cadenceMillis > 0 }
        if (specs.isEmpty()) return@sequence
        var read = behind
        var at = nowMillis
        while (at < untilMillis) {
            val to = if (untilMillis - at <= stride) untilMillis else at + stride
            // (one due past the window rolls back into it: a 20s break over any rest, a long one over a rest shorter than 15 minutes)
            val walk = Walk(read, specs, at, to + DynamicPeriods.BAR_20S_AFTER_20S_MILLIS + MIN, falls)
            yieldAll(walk.run().filter { it.startMillis < to })
            if (to == untilMillis) return@sequence
            at = to - 1
            read = walk.readAt(at, behind.rests)
        }
    }

    private class Next(val label: String, val due: Long, val at: Long)

    private class Walk(val behind: Behind, specs: List<Spec>, val now: Long, val until: Long, val falls: Boolean) {
        private val spec = specs.associateBy { it.label }
        private val actions = behind.actions.filter { it <= now }.distinct().sorted()
        private val placed = ArrayList<Break>()

        /** Of [placed], those that finish one the user placed shorter than its kind. */
        private val finished = ArrayList<Break>()

        /** 15 minutes — or the 15min break's own length, where the account made it shorter: it is a rest by itself. */
        private val rest = minOf(DynamicPeriods.STRETCH_LONG_MILLIS, spec[LABEL_15MIN]?.durationMillis ?: Long.MAX_VALUE) - OPEN_ENDS_MILLIS

        // (from [SLIVER_MILLIS] before each on)
        private val refused: Map<String, List<Span>> = behind.refused.mapValues { (_, l) ->
            val out = ArrayList<Span>()
            for (s in l.filter { it.endMillis > now && it.durationMillis > 0 }.sortedBy { it.startMillis }) {
                val last = out.lastOrNull()
                val from = s.startMillis - SLIVER_MILLIS
                if (last != null && from < last.endMillis) out[out.size - 1] = Span(last.startMillis, maxOf(last.endMillis, s.endMillis)) else out += Span(from, s.endMillis)
            }
            out
        }

        private fun spansOf(label: String?) =
            (behind.breaks + placed).filter { label == null || it.label == label }.map { Span(it.startMillis, it.endMillis) }

        private var resting = stretches(behind.rests + spansOf(null), actions)

        /** The stretches of each kind of break, whole or not. */
        private val pieces = HashMap<String, Stretches>()

        /** The same, "sleep" with the 20s ones. */
        private val own = HashMap<String, Stretches>()

        init { for (s in specs) read(s.label) }

        private fun read(label: String) {
            val s = spec.getValue(label)
            val p = stretches(spansOf(label), actions)
            pieces[label] = p
            own[label] = if (s.sameAs.isEmpty()) p else stretches(spansOf(label) + s.sameAs, actions)
        }

        private fun readAgain(label: String) {
            read(label)
            resting = stretches(behind.rests + spansOf(null), actions)
        }

        /** The first position a break of [label] can be asked for at: where there is one already, whole or not, no other begins. */
        private fun from(label: String): Long = own.getValue(label).before(now + 2)?.endMillis ?: (now + 1)

        /** The first position from [x] on where neither the user's edits nor their action refuse [label]. */
        private fun firstFree(label: String, x: Long): Long {
            var y = x
            while (true) {
                y = refused[label].orEmpty().firstOrNull { it.startMillis <= y && y < it.endMillis }?.endMillis
                    ?: (if (actions.binarySearch(y) >= 0) y + 1 else return y)
            }
        }

        /** The 15min break that a 5min one from [x] on is removed for, or that another 15min one would be in. (One cut short is no 15 minutes' rest: it is not what its rule counts from.) */
        private fun fifteenAt(label: String, x: Long): Span? {
            val all = pieces[LABEL_15MIN]?.takeIf { label != LABEL_20S } ?: return null
            return all.before(x + 1) ?: if (label == LABEL_5MIN) all.firstAfter(x, 0)?.takeIf { it.startMillis < x + spec.getValue(label).durationMillis } else null
        }

        /** The first position from [x] on where a break of [label] can begin. */
        private fun firstPossible(label: String, x: Long): Long {
            var y = x
            while (true) {
                y = firstFree(label, y)
                y = fifteenAt(label, y)?.endMillis ?: return y
            }
        }

        private fun endOf(label: String, start: Long, end: Long): Long =
            minOf(end, refused[label].orEmpty().firstOrNull { it.startMillis > start }?.let { it.startMillis + SLIVER_MILLIS } ?: Long.MAX_VALUE)

        /** The end of the last stretch the rule of [label] counts from among those begun at or before [x]; null: none. */
        private fun lastEnd(label: String, x: Long): Long? {
            val piece = if (label == LABEL_15MIN) null else own.getValue(label).lastUpTo(x, 1)?.endMillis
            val rested = if (label == LABEL_20S) null else resting.lastUpTo(x, rest)?.endMillis
            return listOfNotNull(piece, rested).maxOrNull()
        }

        /** The end of the first one it counts from after [x]. */
        private fun firstEnd(label: String, x: Long): Long? =
            listOfNotNull(resting.firstAfter(x, rest), if (label == LABEL_5MIN) own.getValue(label).firstAfter(x, 1) else null).minByOrNull { it.startMillis }?.endMillis

        /**
         * *"if there is a a where there is not "5min break" for every b such as a ≤ b < l + 5min, then a "5min break" is placed as
         * close as possible to l at least 5min after it"*: what the first piece of [label] without a whole one after it is owed.
         * (A piece something lets go on right at its end is no piece any more: [finish].)
         */
        private fun owed(label: String): Next? {
            val length = (spec[label] ?: return null).durationMillis
            val all = pieces.getValue(label)
            for (k in all.fromLastBy(now) until all.list.size) {
                val p = all.list[k]
                fun removed(x: Long) = label == LABEL_5MIN && fifteenAt(label, x) != null
                if (p.durationMillis >= length || removed(p.startMillis)) continue
                val place = firstFree(label, p.endMillis)
                if (removed(place)) continue
                // (an edit, or another device, told late of a place now behind the chip: from the chip on, unless there was since what its rule is for)
                val at = if (place > now) place else if (hadSince(label, p.endMillis)) continue else firstFree(label, now + 1)
                if (at >= until) return null
                if (all.list.getOrNull(k + 1)?.let { it.startMillis <= at } == true || removed(at)) continue
                return Next(label, at, at)
            }
            return null
        }

        private fun hadSince(label: String, x: Long): Boolean =
            ((if (label == LABEL_20S) own.getValue(label).lastHadBy(now, spec.getValue(label).durationMillis) else resting.lastHadBy(now, rest)) ?: return false) > x

        /** The next break the rule of [label] asks for. */
        private fun asked(label: String): Next? {
            val gap = (spec[label] ?: return null).cadenceMillis
            val from = from(label)
            var i = lastEnd(label, from)
            // (nothing to count a long break from: what comes first ahead is what it will count from)
            if (i == null && label != LABEL_20S) i = firstEnd(label, from) ?: return null
            while (true) {
                val due = maxOf(i?.let { it + gap } ?: Long.MIN_VALUE, from)
                val r = resting.before(due)
                // A 20s break due in a rest that has had one is that one: the next is where the rest ends.
                val had = label == LABEL_20S && r != null && i != null && i > r.startMillis
                val asked = if (had) maxOf(due, r!!.endMillis) else due
                val at = firstPossible(label, if (had || r == null) asked else maxOf(r.startMillis, from))
                // (one begun by then answers it, and is what the next counts from)
                val q = lastEnd(label, maxOf(at, asked))
                if (q != null && (i == null || q > i)) { i = q; continue }
                return if (at >= until) null else Next(label, asked, at)
            }
        }

        /** What a chip further on, at [at], reads: [rests] as given, what is recent, and the last stretch each rule counts from. */
        fun readAt(at: Long, rests: List<Span>): Behind {
            fun Span.upTo() = Span(startMillis, minOf(endMillis, at + 1))
            val floor = at - spec.values.maxOf { it.cadenceMillis } - DynamicPeriods.STRETCH_LONG_MILLIS
            return behind.copy(
                breaks = (behind.breaks + placed.filter { it.startMillis <= at }).filter { it.endMillis > floor } +
                    spec.values.mapNotNull { s -> pieces.getValue(s.label).lastUpTo(at, 1)?.upTo()?.let { Break(s.label, it.startMillis, it.endMillis) } },
                rests = rests + listOfNotNull(resting.lastUpTo(at, rest)?.upTo(), resting.before(at + 1)?.upTo()),
            )
        }

        private fun place(b: Break) {
            placed += b
            resting.add(b.startMillis, b.endMillis)
            pieces.getValue(b.label).add(b.startMillis, b.endMillis)
            own.getValue(b.label).let { if (it !== pieces.getValue(b.label)) it.add(b.startMillis, b.endMillis) }
        }

        /** The 5min breaks the 15min one at [x] is at are removed, and with them what was placed since: it read them there. */
        private fun removeAt(x: Break) {
            val length = (spec[LABEL_5MIN] ?: return).durationMillis
            val all = pieces.getValue(LABEL_5MIN)
            // (one that goes on from one of the user's began where theirs did)
            val first = placed.indexOfFirst { b -> b.label == LABEL_5MIN && all.before(b.endMillis)!!.startMillis.let { it < x.endMillis && x.startMillis < it + length } }
            if (first < 0) return
            val rest = resting.before(placed[first].endMillis)!!.startMillis
            val since = placed.subList(first, placed.size).filter { it.startMillis >= rest }.toSet()
            placed.removeAll(since)
            finished.removeAll(since)
            place(x)
            for (label in spec.keys) read(label)
            resting = stretches(behind.rests + spansOf(null), actions)
            finish()
        }

        /** `"5min break" → "5min break" [0, 5min] at l where it is possible`: one shorter than that — the user's — goes on, where it can. */
        private fun finish() {
            for (label in ORDER) {
                val length = (spec[label] ?: continue).durationMillis
                while (true) {
                    val p = pieces.getValue(label).list.firstOrNull {
                        it.endMillis > now && it.durationMillis < length && firstFree(label, it.endMillis) == it.endMillis && (label != LABEL_5MIN || fifteenAt(label, it.startMillis) == null)
                    } ?: break
                    val b = Break(label, p.endMillis, endOf(label, p.endMillis, p.startMillis + length))
                    finished += b
                    place(b)
                }
            }
        }

        fun run(): List<Break> {
            finish()
            repeat(MAX_STEPS) {
                val next = ORDER.flatMap { listOfNotNull(owed(it), if (falls) asked(it) else null) }.minByOrNull { it.due } ?: return placed.sortedWith(compareBy({ it.startMillis }, { it.label }))
                val length = spec.getValue(next.label).durationMillis
                val b = Break(next.label, next.at, endOf(next.label, next.at, next.at + length))
                if (next.at < next.due) b.pulledFromMillis = next.due
                if (next.label == LABEL_15MIN) removeAt(b)
                if (b !in placed) place(b)
                // (one of the user's that begins in it is part of a whole one: nothing to finish)
                val unneeded = finished.filter { f -> f.label == b.label && pieces.getValue(f.label).before(f.startMillis)?.let { it.startMillis < f.endMillis - length } == true }
                if (unneeded.isNotEmpty()) {
                    finished.removeAll(unneeded)
                    placed.removeAll(unneeded)
                    readAgain(b.label)
                    finish()
                }
            }
            error("the breaks ahead of $now find no order: ${placed.takeLast(6)}")
        }
    }

    /** Of those due at one instant, the longest first. */
    private val ORDER = listOf(LABEL_15MIN, LABEL_5MIN, LABEL_20S)
}
