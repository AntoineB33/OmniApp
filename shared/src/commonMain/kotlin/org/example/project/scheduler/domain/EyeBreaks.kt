package org.example.project.scheduler.domain

import org.example.project.scheduler.domain.DynamicPeriods.LABEL_15MIN
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_20S
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_5MIN
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.DynamicPeriods.Spec

/**
 * `docs/scheduler/default_scheduler_rules_english.md` as the user rewrote it on 2026-12-25 — its *"procedural description of the
 * result"*: **where the three screen breaks fall from the chip on**, read from what is on the line and nothing else. The one place
 * it is applied; [BreakMachine] moves the line over it.
 *
 * Each step finds the smallest `s` the three cases give ([Walk.due]), moves the break to where the rest it is due in began (*"Roll
 * back check"*, [Walk.rest]), and puts it there. What is drawn ahead is what the chip will leave as it moves on, as long as nothing
 * happens that it could not know of.
 *
 * - **"exhausting the eyes" is where something puts it**: every other place is a rest ([Around.rests]), whoever runs there.
 * - **`i`** is the end of the last stretch that counts, begun at or before `s`: an older one has it in `(i, s]`.
 * - **`s` excluded**: a position is a millisecond, so it is the one right after what refuses the break by itself — a "user action",
 *   or a mode where the chip is ([Walk.excluded]). Nothing is moved back then. A break moved back to a rest the chip is in, that
 *   began right after an action, begins right after the chip (*"`s` is excluded from the break if `p` is excluded from the
 *   continuous `n` stretch"*).
 * - **Two at the same `s`: the longest first.** The text does not say; the shorter one then finds its obstacle there.
 * - **A cancelled break counts as taken** ([Put.cancelled]). The text does not say what comes after one; by the letter the same `s`
 *   is found again for ever.
 */
object EyeBreaks {
    private const val MIN = 60_000L
    private const val MAX_STEPS = 100_000

    /** What an open stretch of whole milliseconds lacks of its length: a rest between two actions 15 minutes apart is one of 15. */
    private const val OPEN_ENDS_MILLIS = 2L

    /** What is left before a refusal, or between two, is a place for a break from this long on: less is rounding. */
    private const val SLIVER_MILLIS = 1_000L

    /** Past this, nothing is ever asked for: what the user forbade for ever. */
    private const val NEVER = Long.MAX_VALUE / 2

    /** A break on the line, or a piece of one: `[startMillis, endMillis)`. */
    data class Break(val label: String, val startMillis: Long, val endMillis: Long)

    /** Where the line went in a mode ([ChipMode]). */
    data class Passed(val startMillis: Long, val endMillis: Long, val mode: Int)

    /** The line around the breaks, behind the chip and ahead: each merged and in order, the user's actions left in. */
    data class Around(
        /** Where nothing puts "exhausting the eyes", these breaks left aside; the hours before bed and the nights included. */
        val rests: List<Span> = emptyList(),
        /** "looking 20 feet away" by something else than these breaks: the hours before bed, what the user placed. */
        val looking: List<Span> = emptyList(),
        val sleeps: List<Span> = emptyList(),
        /** Where somebody whose eyes rest will be if no break is there: a plan in the making leaves no time to nobody. */
        val restable: List<Span> = emptyList(),
    )

    /** What the breaks from the chip on are read from. */
    data class Line(
        val around: Around = Around(),
        /** The breaks that are on it: behind the chip, the ones it is in, and what those go on with. */
        val breaks: List<Break> = emptyList(),
        /** Those cancelled behind the chip, and the one it is in. */
        val cancelled: List<Break> = emptyList(),
        /** The "user action" points, at or behind the chip. */
        val actions: List<Long> = emptyList(),
        /** Where the line went in a mode that leaves something, the chip's own position included. */
        val passed: List<Passed> = emptyList(),
        /** Where something else keeps a break out, by its label, besides [Spec.refused]. */
        val refused: Map<String, List<Span>> = emptyMap(),
        /** The breaks a mode refuses where the chip is. */
        val refusedAtChip: Set<String> = emptySet(),
        /** The three, as the account has them. One left out is off. */
        val specs: List<Spec> = DEFAULT,
    )

    val DEFAULT: List<Spec> = listOf(Spec(LABEL_20S, 20_000L, 20 * MIN), Spec(LABEL_5MIN, 5 * MIN, 60 * MIN), Spec(LABEL_15MIN, 15 * MIN, 120 * MIN))

    /** A break the procedure put, for its whole length `[startMillis, endMillis)`: it appears in its [pieces]. */
    class Put(
        val label: String,
        val startMillis: Long,
        val endMillis: Long,
        /** The `s` it was found at, before it was moved to where its rest began. */
        val dueMillis: Long,
        /** The rest it was moved into covers it: it is not there, and counts as taken. */
        val cancelled: Boolean,
        /** *"From s to s + d it appears everywhere it is allowed"*. */
        val pieces: List<Span>,
        /** It begins right after the chip, whose own position is excluded from it. */
        val afterChip: Boolean = false,
    )

    /** The longest a break is moved back by, and how far past a window one is asked for that may reach into it. */
    fun reachBack(specs: List<Spec>): Long = longRest(specs)

    /** *"15 minutes"* — or the 15min break's own length, where the account made it shorter: it is such a stretch by itself. */
    private fun longRest(specs: List<Spec>): Long =
        minOf(DynamicPeriods.STRETCH_LONG_MILLIS, specs.firstOrNull { it.label == LABEL_15MIN }?.durationMillis ?: Long.MAX_VALUE)

    /** Disjoint stretches in order; touching ones are one. */
    private class Stretches {
        val list = ArrayList<Span>()

        /** The index of the first that ends after [x]. */
        private fun firstEndingAfter(x: Long): Int {
            var lo = 0
            var hi = list.size
            while (lo < hi) { val mid = (lo + hi) ushr 1; if (list[mid].endMillis <= x) lo = mid + 1 else hi = mid }
            return lo
        }

        fun add(start: Long, end: Long) {
            if (end <= start) return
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

        /** The last that ends at or before [x]. */
        fun before(x: Long): Span? = list.getOrNull(firstEndingAfter(x) - 1)

        /** The end of the last one of [length] at least that begins at or before [x], after [than]; null: none. */
        fun lastEnd(x: Long, length: Long, than: Long): Long? {
            var i = firstEndingAfter(x)
            if (i == list.size || list[i].startMillis > x) i--
            while (i >= 0 && list[i].endMillis > than) { if (list[i].durationMillis >= length) return list[i].endMillis; i-- }
            return null
        }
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

    /**
     * What the procedure puts from [nowMillis] on, in its order, found as it is asked for: a break may begin up to [reachBack] before
     * one that was put earlier. It does not end by itself.
     */
    fun puts(line: Line, nowMillis: Long): Sequence<Put> = sequence {
        val walk = Walk(line, nowMillis)
        repeat(MAX_STEPS) { yield(walk.next() ?: return@sequence) }
        error("the breaks from $nowMillis on never end")
    }

    /** [Walk.turn]. */
    fun nextTurn(line: Line, nowMillis: Long): Long = Walk(line, nowMillis).turn()

    /** The pieces of breaks that begin in `[nowMillis, untilMillis)`, in order. */
    fun ahead(line: Line, nowMillis: Long, untilMillis: Long): List<Break> {
        val until = untilMillis + reachBack(line.specs)
        return puts(line, nowMillis).takeWhile { it.dueMillis < until }
            .flatMap { p -> p.pieces.map { Break(p.label, it.startMillis, it.endMillis) } }
            .filter { it.startMillis < untilMillis }
            .sortedWith(compareBy({ it.startMillis }, { it.label })).toList()
    }

    private class Walk(line: Line, private val now: Long) {
        // (of those due at one instant, the longest first)
        private val specs = line.specs.filter { it.durationMillis > 0 && it.cadenceMillis > 0 }.sortedByDescending { it.durationMillis }
        private val long = longRest(specs) - OPEN_ENDS_MILLIS

        private val points: Stretches = of(line.actions.map { Span(it, it + 1) })
        private val refusedAtChip = line.refusedAtChip
        private val atChipWithEyes = line.passed.any { it.startMillis <= now && now < it.endMillis && ChipMode.usesEyes(it.mode) }
        private val atChipAtRest = line.passed.any { it.startMillis <= now && now < it.endMillis && ChipMode.restsEyes(it.mode) }
        private val refused = HashMap<String, Stretches>()

        /** Where one cannot begin ([Spec.notFrom]). */
        private val notFrom = HashMap<String, Stretches>()

        /** Where a break would have somebody in it whose eyes rest ([Spec.filled]): there, it is in a rest. */
        private val filled = HashMap<String, Stretches>()

        /** Who pauses for it, their eyes at rest ([Spec.pausing]): a break right beside them is in that rest. */
        private val pausing = HashMap<String, Stretches>()

        /** Where each of the breaks is ("$break title$"), the user's included and a cancelled one too. */
        private val titles = HashMap<String, Stretches>()

        /** The rests, the breaks of these rules left aside. */
        private val given: Stretches

        /** [Around.restable]. */
        private val restable: Stretches

        /** The rests, and "looking 20 feet away" or "sleep", with the breaks. */
        private val rests: Stretches
        private val away: Stretches

        /**
         * By break, the ends of the stretches [due] went through so far, each too early for another that follows it but the last.
         * What is put past one changes nothing up to it, so the next [due] goes on from there (2026-12-25: from the chip on each time,
         * a week of breaks cost the square of their number).
         */
        private val counted = HashMap<String, ArrayList<Long>>()

        init {
            val withEyes = Stretches().also { s ->
                points.list.forEach { s.add(it.startMillis, it.endMillis) }
                line.passed.forEach { if (ChipMode.usesEyes(it.mode)) s.add(it.startMillis, it.endMillis) }
            }
            for (s in specs) {
                val r = of(s.refused + line.refused[s.label].orEmpty())
                points.list.forEach { r.add(it.startMillis, it.endMillis) }
                line.passed.forEach { if (ChipMode.refuses(it.mode, s.label)) r.add(it.startMillis, it.endMillis) }
                if (s.label in refusedAtChip) r.add(now, now + 1)
                refused[s.label] = r
                notFrom[s.label] = of(s.notFrom)
                filled[s.label] = of(s.filled)
                pausing[s.label] = of(s.pausing)
                titles[s.label] = Stretches()
                counted[s.label] = ArrayList()
            }
            val placed = specs.flatMap { s -> s.placed }
            val passedAway = line.passed.filter { ChipMode.looksAway(it.mode) }.map { Span(it.startMillis, it.endMillis) }
            val passedResting = line.passed.filter { ChipMode.restsEyes(it.mode) }.map { Span(it.startMillis, it.endMillis) }
            given = of(line.around.rests + line.around.looking + line.around.sleeps + placed + passedResting).minus(withEyes)
            restable = of(line.around.restable).minus(withEyes)
            away = of(line.around.looking + placed + passedAway).minus(withEyes)
            for (s in line.around.sleeps) away.add(s.startMillis, s.endMillis)
            rests = Stretches().also { it.list += given.list }
            for (s in specs) of(s.placed).minus(points).list.forEach { titles.getValue(s.label).add(it.startMillis, it.endMillis) }
            for (b in line.breaks) lay(b.label, b.startMillis, b.endMillis)
            for (b in line.breaks) if (b.endMillis > now) pause(b.label, maxOf(b.startMillis, now), b.endMillis)
            for (b in line.cancelled) titles[b.label]?.add(b.startMillis, b.endMillis)
        }

        private fun lay(label: String, start: Long, end: Long) {
            rests.add(start, end)
            away.add(start, end)
            titles[label]?.add(start, end)
        }

        /** Whoever is in the break of [label] that is on `[start, end)` rests there. */
        private fun fill(label: String, start: Long, end: Long) {
            val f = filled.getValue(label)
            var x = start
            while (x < end) {
                val s = f.covering(x) ?: f.after(x)?.takeIf { it.startMillis < end } ?: return
                val from = maxOf(x, s.startMillis)
                val to = minOf(end, s.endMillis)
                given.add(from, to)
                rests.add(from, to)
                x = to
            }
        }

        /** The break of [label] that is on `[start, end)`, in the rest of whoever pauses for it right before or after. */
        private fun pause(label: String, start: Long, end: Long) {
            val runs = pausing[label]?.takeIf { it.list.isNotEmpty() } ?: return
            val before = runs.covering(start - 1)
            val after = runs.covering(end)
            if (before == null && after == null) return
            // (up to the rest of that run: what is left free between the two is in it too)
            val from = before?.let { given.before(start)?.endMillis }?.takeIf { it > before.startMillis && start - it <= SLIVER_MILLIS } ?: start
            val to = after?.let { given.after(end - 1)?.startMillis }?.takeIf { it < after.endMillis && it - end <= SLIVER_MILLIS } ?: end
            given.add(from, to)
            rests.add(from, to)
        }

        /** Is `[start, end)` in one rest, nothing refusing [label] there — with who will be there instead of the break? */
        private fun restsAllAlong(label: String, start: Long, end: Long): Boolean {
            val r = refused.getValue(label)
            if (r.covering(start) != null || r.after(start)?.let { it.startMillis < end } == true) return false
            var x = start
            while (x < end) x = given.covering(x)?.endMillis ?: restable.covering(x)?.endMillis ?: return false
            return true
        }

        /** The end of the last stretch the rule of [spec] counts from, begun at or before [x] and ending after [than]. */
        private fun lastEnd(spec: Spec, x: Long, than: Long): Long? {
            if (spec.label == LABEL_20S) return away.lastEnd(x, spec.durationMillis - OPEN_ENDS_MILLIS, than)
            val rested = rests.lastEnd(x, long, than)
            if (spec.label != LABEL_5MIN) return rested
            val taken = titles.getValue(LABEL_5MIN).lastEnd(x, spec.durationMillis - OPEN_ENDS_MILLIS, rested ?: than)
            return taken ?: rested
        }

        /** The first position from [x] on with no break of [label], there nor right after it, and where nothing refuses one. */
        private fun free(spec: Spec, x: Long): Long {
            val label = spec.label
            val r = refused.getValue(label)
            val t = titles.getValue(label)
            var y = x
            while (y < NEVER) {
                fun Stretches.near() = (covering(y) ?: after(y)?.takeIf { it.startMillis - y < SLIVER_MILLIS })?.endMillis
                y = r.near() ?: t.near() ?: from(label, y).takeIf { it > y && !(cancels(spec, y) && !(y > x && excluded(label, y - 1))) } ?: return y
            }
            return NEVER
        }

        /** Where a break due at [s] is moved back to: the start of the rest it is right after or in. Null: it is in none. */
        private fun movedBack(label: String, s: Long): Long? =
            rest(label, s)?.let { if (it.startMillis < now && points.covering(it.startMillis - 1) != null) now + 1 else maxOf(it.startMillis, now) }

        /** Is a break due at [s] cancelled, its rest covering it? It is then nowhere, so the user's rules ask nothing because of it. */
        private fun cancels(spec: Spec, s: Long): Boolean =
            spec.label != LABEL_20S && movedBack(spec.label, s)?.let { restsAllAlong(spec.label, it, it + spec.durationMillis) } == true

        /** The first position from [x] on where the break of [label] can begin ([Spec.notFrom]). */
        private fun from(label: String, x: Long): Long = notFrom.getValue(label).covering(x)?.endMillis ?: x

        /** The smallest `s` its case gives [spec], and whether the position before it is one that refuses the break by itself. */
        private fun due(spec: Spec): Pair<Long, Boolean> {
            val through = counted.getValue(spec.label)
            var i = through.lastOrNull() ?: lastEnd(spec, now, Long.MIN_VALUE)
            while (true) {
                if (i != null && i >= NEVER) return NEVER to false
                val from = maxOf(i?.let { it + spec.cadenceMillis } ?: now, now)
                val s = free(spec, from)
                if (s >= NEVER) return NEVER to false
                i = lastEnd(spec, s, i ?: Long.MIN_VALUE) ?: return s to (s > from && excluded(spec.label, s - 1))
                through += i
            }
        }

        /** Something is put from [s] on: the stretches that end there or later may go on, or follow a new one. */
        private fun putFrom(s: Long) {
            for (through in counted.values) while (through.isNotEmpty() && through.last() >= s) through.removeAt(through.lastIndex)
        }

        private fun excluded(label: String, x: Long): Boolean = points.covering(x) != null || x == now && label in refusedAtChip

        /** *"this continuous n stretch"*: the rest [s] is right after or in, as far as nothing refuses [label] there; else the one that begins at [s]. */
        private fun rest(label: String, s: Long): Span? {
            val r = refused.getValue(label)
            val before = given.covering(s - 1)?.takeIf { r.covering(s - 1) == null }
                // (what a mode leaves at the chip is at that point alone: what is due right after it is not in that rest)
                ?.takeUnless { atChipAtRest && s == now + 1 && it.endMillis == s }
            val within = before ?: given.covering(s) ?: return null
            return Span(
                if (before == null) s else maxOf(within.startMillis, r.before(s - 1)?.endMillis ?: Long.MIN_VALUE),
                minOf(within.endMillis, r.after(s - 1)?.startMillis ?: Long.MAX_VALUE),
            )
        }

        /**
         * Where the chip must stop at the latest in a mode that leaves something behind it: that changes what is ahead there — a
         * stretch that counts from there on, another it runs into, or the place a break is due at once what is ahead of the chip
         * is no longer what it was.
         */
        fun turn(): Long {
            var next = Long.MAX_VALUE
            fun at(x: Long) { if (x > now) next = minOf(next, x) }
            // (what a mode that uses the eyes takes out of a rest where a break can be again is only known there)
            if (atChipWithEyes) for (s in specs) if (s.label !in refusedAtChip) refused.getValue(s.label).covering(now)?.let { at(it.endMillis) }
            for (s in specs) if (s.label !in refusedAtChip) lastEnd(s, now, Long.MIN_VALUE)?.let { if (it < NEVER) at(it + s.cadenceMillis) }
            for ((stretches, length) in listOf(rests to long, away to (specs.minOfOrNull { it.durationMillis } ?: 0L) - OPEN_ENDS_MILLIS)) {
                stretches.covering(now)?.let {
                    at(it.startMillis + length - 1)
                    at(it.startMillis + length)
                    // (one that ends at the chip goes on with it)
                    if (it.endMillis > now + 1) at(it.endMillis)
                }
                // (nor one a mode eats as the chip goes: what is left of it ahead is a stretch as long as it lasts)
                stretches.after(now)?.let { at(if (it.startMillis > now + 1) it.startMillis else it.endMillis - length) }
            }
            return next
        }

        fun next(): Put? {
            var spec: Spec? = null
            var due = NEVER
            var exclusion = false
            for (k in specs) {
                val (s, after) = due(k)
                if (s < due) { spec = k; due = s; exclusion = after }
            }
            val label = (spec ?: return null).label
            var s = due
            if (label != LABEL_20S && !exclusion) {
                movedBack(label, s)?.let { s = if (it == now + 1 || restsAllAlong(label, it, it + spec.durationMillis)) it else from(label, it) }
            }
            putFrom(s)
            if (label != LABEL_20S && !exclusion) {
                if (restsAllAlong(label, s, s + spec.durationMillis)) {
                    titles.getValue(label).add(s, s + spec.durationMillis)
                    given.add(s, s + spec.durationMillis)
                    rests.add(s, s + spec.durationMillis)
                    return Put(label, s, s + spec.durationMillis, due, cancelled = true, pieces = emptyList(), afterChip = s == now + 1 && s != due)
                }
            }
            val end = s + spec.durationMillis
            val whole = Stretches().also { it.add(s, end) }
            val r = refused.getValue(label)
            val pieces = if (r.after(s)?.let { it.startMillis < end } == true) whole.minus(r).list.filter { it.durationMillis >= SLIVER_MILLIS || it.startMillis == s } else whole.list
            for (p in pieces) {
                lay(label, p.startMillis, p.endMillis)
                fill(label, p.startMillis, p.endMillis)
                pause(label, p.startMillis, p.endMillis)
            }
            return Put(label, s, end, due, cancelled = false, pieces = pieces.toList(), afterChip = s == now + 1 && (exclusion || s != due))
        }
    }
}
