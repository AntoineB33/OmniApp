package org.example.project.scheduler.domain

import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.roundToLong
import org.example.project.scheduler.model.RulePlacement
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerState

/**
 * Where the hand has what it holds on the calendar, and what a release would leave of the timeline there or anywhere the
 * hand can go straight to from there. A snapshot: it is read off the main thread.
 */
class HeldPlace(
    /** How far the hand has it from where it stood when it was pressed, in millis of the line: what the script is parameterized by. */
    val position: Long,
    /** All that each held block has been carried over since the press, where it stands included: "no A" is left there. */
    val carried: List<TaskTimeRange>,
    /** Where each held block stands with the hand at a position. */
    val rangesAt: (position: Long) -> List<TaskTimeRange>,
    private val stateWith: (position: Long, carried: List<TaskTimeRange>) -> SchedulerState,
) {
    /** What the blocks are carried over once the hand has gone straight to [position]. */
    fun carriedAt(position: Long): List<TaskTimeRange> = carriedTo(carried, rangesAt(position))

    /** The state a release at [position] would leave, the hand having gone straight there. */
    fun stateAt(position: Long): SchedulerState = stateWith(position, carriedAt(position))

    companion object {
        /** [carried] once the blocks have been carried on to [ranges]. */
        fun carriedTo(carried: List<TaskTimeRange>, ranges: List<TaskTimeRange>): List<TaskTimeRange> =
            carried.zip(ranges) { c, r -> TaskTimeRange(minOf(c.startEpochMillis, r.startEpochMillis), maxOf(c.endEpochMillis, r.endEpochMillis)) }
    }
}

/**
 * `docs/scheduler/scheduler requirements.md` § *Anticipating changes*: *"The result is a generated script that could give
 * instructions parameterized by the position of the block of task A if the user drags it with the mouse. As a result, if the user
 * drags this block, instead of launching both schedulers repeatedly very fast, reacting to every new position of task A, it
 * already knows what is the best schedule as the block moves."* — **the generated script while a block is held.**
 *
 * It is a list of [Case]s: over a stretch of the hand's positions, one schedule whose bounds are functions of the position —
 * the same tasks in the same order, every bound going in a straight line with the hand. [at] reads it: arithmetic, no
 * scheduler. [HeldScriptMaker] makes it, out of plans both schedulers find.
 */
class HeldScript(
    /** Where the chip was: its schedules start there. */
    val nowMillis: Long,
    val cases: List<Case>,
) {
    /**
     * The plan of [held], the state the hand makes at [place], the chip being at [chipMillis]; null where no case answers. A case
     * is the best schedule of a chip that went on from [nowMillis] as it says: past [LASTS_MILLIS], only one whose first task is
     * the one the chip has been in since.
     */
    fun at(held: SchedulerState, place: HeldPlace, chipMillis: Long = nowMillis): SchedulerState? {
        val said = caseAt(place)?.planAt(held, place.position, place.rangesAt(place.position)) ?: return null
        return said.takeIf { lastsTo(chipMillis) || livedAsSaid(held, said, chipMillis) }
    }

    /** Whether [at] answers. */
    fun answers(held: SchedulerState, place: HeldPlace, chipMillis: Long): Boolean =
        if (lastsTo(chipMillis)) caseAt(place) != null else at(held, place, chipMillis) != null

    private fun caseAt(place: HeldPlace): Case? = cases.firstOrNull { it.answers(place, place.position) }

    private fun lastsTo(chipMillis: Long): Boolean = chipMillis - nowMillis in 0..LASTS_MILLIS

    private fun livedAsSaid(held: SchedulerState, said: SchedulerState, chipMillis: Long): Boolean {
        fun covering(state: SchedulerState) =
            state.panels.singleOrNull { SchedulerDomain.isPlanRun(it) && it.startEpochMillis <= nowMillis && it.endEpochMillis >= chipMillis }?.taskId
        return chipMillis >= nowMillis && covering(held).let { it != null && it == covering(said) }
    }

    /**
     * The schedule of the hand's positions [from] to [to]: between the plans at two of them, [a] and [b], every bound is in a
     * straight line. What the drag leaves behind the block counts too: it is the schedule of a hand that goes straight from
     * [place].
     */
    class Case internal constructor(
        internal val a: PlanAt,
        internal val b: PlanAt,
        val from: Long,
        val to: Long,
        internal val place: HeldPlace,
        /** How many of the first runs of the two are the same tasks: what goes past the calendar's end may differ. */
        private val runs: Int = a.runs.size,
    ) {
        /** Whether it is the schedule at [position] of a hand that goes straight there from [other] too. */
        fun answers(other: HeldPlace, position: Long): Boolean {
            if (position !in from..to) return false
            val ranges = other.rangesAt(position)
            return HeldPlace.carriedTo(place.carried, ranges) == HeldPlace.carriedTo(other.carried, ranges) &&
                (place.rangesAt === other.rangesAt || place.rangesAt(position) == ranges)
        }

        // The bound the hand moves the furthest from the one to the other, and where it is on the clock of each: where the hand
        // is over a break, nothing else moves.
        private fun bound(ranges: List<TaskTimeRange>, i: Int): Long = ranges[i / 2].let { if (i % 2 == 0) it.startEpochMillis else it.endEpochMillis }
        private val lead: Int = (0 until 2 * a.ranges.size).maxByOrNull { abs(bound(a.ranges, it) - bound(b.ranges, it)) } ?: 0
        private fun hand(ranges: List<TaskTimeRange>, clock: PlanClock): Double = if (ranges.isEmpty()) 0.0 else clock.at(bound(ranges, lead))
        private val handA = hand(a.ranges, a.clock)
        private val handB = hand(b.ranges, b.clock)

        internal fun clockAt(position: Long): PlanClock =
            if (a.clock.gaps == b.clock.gaps) a.clock
            else part(position).let { f -> PlanClock(a.clock.from, a.clock.gaps.indices.map { between(a.clock.gaps[it], b.clock.gaps[it], f) }) }

        private fun part(position: Long): Double = if (a.position == b.position) 0.0 else (position - a.position).toDouble() / (b.position - a.position)

        internal fun with(from: Long, to: Long, place: HeldPlace): Case = Case(a, b, from, to, place, runs)

        internal fun end(dir: Int): Long = if (dir > 0) to else from

        internal fun planAt(held: SchedulerState, position: Long, ranges: List<TaskTimeRange>): SchedulerState {
            val now = a.clock.from
            val f = part(position)
            val clock = clockAt(position)
            val g = if (abs(handB - handA) < 1.0) 0.0 else (hand(ranges, clock) - handA) / (handB - handA)
            val out = ArrayList<TaskPanel>()
            var head: TaskPanel? = null
            for (p in held.panels) {
                if (!SchedulerDomain.isRegeneratedPanel(p) || p.endEpochMillis <= now) out += p
                // (what the chip has already gone through of the run it is in stays)
                else if (p.startEpochMillis < now && SchedulerDomain.isPlanRun(p)) head = p.copy(endEpochMillis = now, alternativeSpans = emptyList())
            }
            val taken = out.mapTo(HashSet()) { it.id }
            var counter = 0
            fun nextId(): String { while ("auto/$counter" in taken) counter++; return "auto/${counter++}" }
            // Between two forms a schedule holds over a few seconds: the runs beside what is held follow its bounds.
            val touched = if (a !== b) emptyList() else a.ranges.zip(ranges).flatMap { (was, isNow) ->
                listOf(clock.at(was.startEpochMillis) to clock.at(isNow.startEpochMillis), clock.at(was.endEpochMillis) to clock.at(isNow.endEpochMillis))
            }
            fun moved(from: Double, to: Double): Double = touched.firstOrNull { abs(it.first - from) < LEAST_MILLIS }?.second ?: (from + g * (to - from))
            for (i in 0 until runs) {
                val x = a.runs[i]
                val y = b.runs[i]
                for (span in clock.spans(moved(x.from, y.from), moved(x.to, y.to))) {
                    val joined = head?.takeIf { it.taskId == x.panel.taskId && span.startEpochMillis - it.endEpochMillis < LEAST_MILLIS }
                    if (joined != null) head = null
                    out += x.panel.copy(id = nextId(), startEpochMillis = joined?.startEpochMillis ?: span.startEpochMillis, endEpochMillis = span.endEpochMillis)
                }
            }
            head?.let { out += if (it.id in taken) it.copy(id = nextId()) else it }
            for (i in a.others.indices) {
                val at = between(TaskTimeRange(a.others[i].startEpochMillis, a.others[i].endEpochMillis), TaskTimeRange(b.others[i].startEpochMillis, b.others[i].endEpochMillis), f)
                // (who is in a break is not laid over what is held either)
                val laid = if (SchedulerDomain.isBreakFiller(a.others[i])) SchedulerDomain.subtractRegions(listOf(at), ranges).firstOrNull() ?: continue else at
                out += a.others[i].copy(startEpochMillis = laid.startEpochMillis, endEpochMillis = laid.endEpochMillis)
            }
            out.sortBy { it.startEpochMillis }
            return held.copy(
                panels = out,
                plannedIdle = if (a.idle.size == b.idle.size) a.idle.indices.map { between(a.idle[it], b.idle[it], f) } else a.idle,
                scheduleCycle = a.planned.scheduleCycle,
                script = a.planned.script,
            )
        }
    }

    companion object {
        /** How long the best schedule from where the chip was is the best one still, whatever task the chip is in since. */
        const val LASTS_MILLIS: Long = 10_000L

        /** Two bounds this close are one, and no run is this short. */
        internal const val LEAST_MILLIS: Long = 1_000

        internal fun between(a: TaskTimeRange, b: TaskTimeRange, f: Double): TaskTimeRange =
            if (a == b) a
            else TaskTimeRange(
                a.startEpochMillis + (f * (b.startEpochMillis - a.startEpochMillis)).roundToLong(),
                a.endEpochMillis + (f * (b.endEpochMillis - a.endEpochMillis)).roundToLong(),
            )
    }
}

/** The line from [from] on less [gaps], where nobody is scheduled: what a run goes on over once a break is through. */
internal class PlanClock(val from: Long, val gaps: List<TaskTimeRange>) {
    // Where each gap is on it, and how long those before it last.
    private val before = LongArray(gaps.size + 1).also { for (i in gaps.indices) it[i + 1] = it[i] + gaps[i].endEpochMillis - gaps[i].startEpochMillis }
    private fun place(i: Int): Long = gaps[i].startEpochMillis - from - before[i]

    /** Where [millis] is on it: a gap is one instant. */
    fun at(millis: Long): Double {
        var lo = 0
        var hi = gaps.size
        while (lo < hi) { val mid = (lo + hi) / 2; if (gaps[mid].startEpochMillis < millis) lo = mid + 1 else hi = mid }
        val left = if (lo > 0) (gaps[lo - 1].endEpochMillis - millis).coerceAtLeast(0L) else 0L
        return (millis - from - before[lo] + left).toDouble()
    }

    /** Where `[a, b)` of it is on the line, in pieces round the gaps — none too short to be more than the rounding of one. */
    fun spans(a: Double, b: Double): List<TaskTimeRange> {
        val out = ArrayList<TaskTimeRange>()
        for (i in 0..gaps.size) {
            val lo = if (i == 0) a else maxOf(a, place(i - 1).toDouble())
            val hi = if (i == gaps.size) b else minOf(b, place(i).toDouble())
            if (hi - lo >= minOf(HeldScript.LEAST_MILLIS.toDouble(), b - a) && hi - lo >= 1.0) out += TaskTimeRange(from + before[i] + lo.roundToLong(), from + before[i] + hi.roundToLong())
            if (i < gaps.size && place(i) >= b) break
        }
        return out
    }
}

/** The plan ([planned]) with the hand at [position], as its runs on the clock they are planned on ([PlanClock]). */
internal class PlanAt(
    val position: Long,
    /** Where the held blocks are. */
    val ranges: List<TaskTimeRange>,
    val planned: SchedulerState,
    nowMillis: Long,
    untilMillis: Long,
) {
    /** One task from [from] to [to] on the clock, whatever breaks it goes over; [panel]: the first of its panels. */
    class Run(val panel: TaskPanel, val from: Double, val to: Double)

    val clock: PlanClock
    val runs: List<Run>
    /** What else the plan lays: the breaks and who is in them, the nights. */
    val others: List<TaskPanel>
    val idle: List<TaskTimeRange> = planned.plannedIdle
    /** Whether no two runs are there at once, which the clock could not say. */
    val oneAtATime: Boolean

    init {
        val own = planned.panels.filter { it.endEpochMillis > nowMillis && it.startEpochMillis < untilMillis && SchedulerDomain.isRegeneratedPanel(it) }
        val laid = own.filter { SchedulerDomain.isPlanRun(it) && !SchedulerDomain.isBreakFiller(it) }.sortedBy { it.startEpochMillis }
        others = own.filterNot { SchedulerDomain.isPlanRun(it) && !SchedulerDomain.isBreakFiller(it) }
        fun span(p: TaskPanel) = TaskTimeRange(maxOf(p.startEpochMillis, nowMillis), minOf(p.endEpochMillis, untilMillis))
        val taken = SchedulerDomain.mergeOccupied(laid.map(::span))
        val blocks = planned.panels.filter { it.taskId != null && !it.chore && it.endEpochMillis > nowMillis && it.startEpochMillis < untilMillis && !SchedulerDomain.isRegeneratedPanel(it) }
        val nobody = SchedulerDomain.subtractRegions(listOf(TaskTimeRange(nowMillis, untilMillis)), SchedulerDomain.mergeOccupied(taken + blocks.map(::span)))
        // (a break in a block of the user's is one all the same)
        val breaks = others.filter { it.taskId == null }.map(::span)
            .filter { b -> taken.none { minOf(it.endEpochMillis, b.endEpochMillis) - maxOf(it.startEpochMillis, b.startEpochMillis) >= HeldScript.LEAST_MILLIS } }
        clock = PlanClock(nowMillis, SchedulerDomain.mergeOccupied(nobody.filter { it.endEpochMillis - it.startEpochMillis >= HeldScript.LEAST_MILLIS } + breaks))
        val out = ArrayList<Run>()
        var alone = own.none { SchedulerDomain.isLaneRun(it) }
        for (p in laid) {
            val from = clock.at(maxOf(p.startEpochMillis, nowMillis))
            val to = clock.at(minOf(p.endEpochMillis, untilMillis))
            val last = out.lastOrNull()
            if (last != null && from < last.to - HeldScript.LEAST_MILLIS) alone = false
            if (last != null && last.panel.taskId == p.taskId && abs(from - last.to) < HeldScript.LEAST_MILLIS) out[out.size - 1] = Run(last.panel, last.from, to)
            else out += Run(p.copy(alternativeSpans = emptyList(), heldAtLine = emptyList()), from, to)
        }
        runs = out
        oneAtATime = alone
    }

    /**
     * How many of the first runs are the same tasks in both, where all the calendar shows (up to [shownUntilMillis]) is among
     * them and the rest of the two plans is alike; null where they are schedules of another form.
     */
    fun sameForm(other: PlanAt, shownUntilMillis: Long): Int? {
        if (others.size != other.others.size || clock.gaps.size != other.clock.gaps.size) return null
        for (i in others.indices) if (alike(others[i]) != alike(other.others[i])) return null
        var n = 0
        while (n < runs.size && n < other.runs.size && runs[n].panel.taskId == other.runs[n].panel.taskId) n++
        fun shown(p: PlanAt) = n == p.runs.size || (n > 0 && p.runs[n - 1].to >= p.clock.at(shownUntilMillis))
        return n.takeIf { shown(this) && shown(other) }
    }

    private fun alike(p: TaskPanel) = p.copy(id = "", startEpochMillis = 0L, endEpochMillis = 0L, alternativeTaskId = null, alternativeSpans = emptyList(), heldAtLine = emptyList())
}

/**
 * What makes the [HeldScript] of a press, around where the hand is and the nearest first: each act ([meet], [extend]) is one
 * run of the scheduler on the state the hand would make at one position ([plan]).
 *
 * Going one way from what the script answers already, a line carried on to a further position is held against the plan found
 * there: it goes on, by steps twice as long each time, as long as it costs no more than a run a few seconds short of its
 * minimum does ([ScheduleFill.Result.over]). Where it does not hold, the line between the last plan and that one is held
 * against the plan in their middle, and so on halfway each time: a bend is taken by shorter lines, and a place where another
 * schedule becomes the best one is known to [FINEST_STEP_MILLIS], each of the two holding up to there.
 */
class HeldScriptMaker(
    private val nowMillis: Long,
    /** Where what the calendar shows ends: the schedules are the best ones up to there. */
    val shownUntilMillis: Long,
    /** How far each plan goes: past what is shown, whose last run is then a whole one. */
    private val plannedUntilMillis: Long,
    /** The plan of a state the hand makes, with what it holds at [ranges], and what the schedule given with it costs over it; null once nobody wants it any more. */
    private val plan: suspend (held: SchedulerState, ranges: List<TaskTimeRange>, checked: List<RulePlacement>?) -> Planned?,
) {
    class Planned(val state: SchedulerState, val over: Double?)

    @Volatile
    var script: HeldScript = HeldScript(nowMillis, emptyList())
        private set

    /** How many plans it has asked for. */
    var plans = 0
        private set

    /** False once a plan had two tasks at once, which no case can say. */
    @Volatile
    var possible = true
        private set

    /** Where the script ends going one way ([last] is the plan there): the line that comes to it, and the plans known further on, the nearest first. */
    private class Front(var last: PlanAt, var line: HeldScript.Case?, var step: Long) {
        val beyond = ArrayList<PlanAt>()
        /** Up to where a line from [last] was seen not to hold. */
        var bent: Long? = null
    }
    private val fronts = HashMap<Triple<Long, Int, List<TaskTimeRange>>, Front>()

    /** The plan with the hand at [place], in a state no case answers; null: nobody wants it any more, or it is not [possible]. */
    suspend fun meet(place: HeldPlace): SchedulerState? {
        val found = planned(place, place.position, null)?.first ?: return null
        add(HeldScript.Case(found, found, place.position, place.position, place), place)
        return found.planned
    }

    /**
     * One more plan next to what the script answers around [place]: the nearest first, where the hand is going ([towards])
     * twice as far as where it comes from — and [moving], nowhere else: the way back changes with every step of it. False:
     * nothing is left to do.
     */
    suspend fun extend(place: HeldPlace, towards: Int, moving: Boolean = false): Boolean {
        val (dir, reached) = listOf(1, -1).map { it to reach(place, it) }.filter { (dir, r) -> abs(r.first - place.position) < REACH_MILLIS && !(moving && dir == -towards) }
            .minByOrNull { (dir, r) -> abs(r.first - place.position).let { if (dir == -towards) 1 + 2 * it else it } } ?: return false
        val (x, case) = reached
        fun key(at: Long) = Triple(at, dir, place.carriedAt(at + dir))
        val front = fronts[key(x)] ?: run {
            // (what is left behind changes the way it goes on at the furthest the blocks have been: no line comes to it)
            val here = place.carriedAt(x)
            val last = script.cases.firstNotNullOfOrNull { c -> listOf(c.a, c.b).firstOrNull { it.position == x && it.ranges == place.rangesAt(x) && HeldPlace.carriedTo(c.place.carried, it.ranges) == here } }
                ?: planned(place, x, null)?.first ?: return false
            Front(last, case?.takeIf { it.a !== it.b }, case?.let { 2 * abs(it.b.position - it.a.position) } ?: 0L).also { fronts[key(x)] = it }
        }
        fun moveOn(to: Long) { if (to != x) { fronts.remove(key(x)); fronts[key(to)] = front } }
        val last = front.last
        val alike = front.beyond.takeWhile { b -> last.sameForm(b, shownUntilMillis) != null && front.bent.let { it == null || dir * (it - b.position) > 0 } }
        val b = alike.lastOrNull() ?: front.beyond.firstOrNull()
        if (b == null) {
            val q = stepFrom(place, x, dir, x + dir * front.step.coerceIn(FIRST_STEP_MILLIS, LONGEST_STEP_MILLIS))
            if (place.rangesAt(q) == last.ranges) {
                // The hand moves nothing there: it is over a break the block may not be in, or past as far as it may have a bound.
                add(HeldScript.Case(last, last, minOf(x, q), maxOf(x, q), place), place)
                front.last = PlanAt(q, last.ranges, last.planned, nowMillis, plannedUntilMillis)
                front.line = null
                front.step = 2 * abs(q - x)
                moveOn(q)
                return true
            }
            val (found, holds) = planned(place, q, front.line) ?: return false
            if (!holds) { front.beyond += found; return true }
            val line = caseOf(last, found, x, q, place)
            if (line == null || abs(q - x) > UNCHECKED_MILLIS) {
                // As good at the two ends, it may not be the best one on the way.
                val (halfway, held) = planned(place, (x + q) / 2, line ?: front.line) ?: return false
                if (!held) {
                    front.beyond += halfway
                    front.beyond += found
                    if (line != null) front.bent = q
                    return true
                }
            }
            add(line ?: front.line!!.over(x, q, place), place)
            front.line = line
            front.last = found
            front.step = 2 * abs(q - x)
            moveOn(q)
            return true
        }
        if (abs(b.position - last.position) <= FINEST_STEP_MILLIS) {
            // Another schedule becomes the best one between the two: each holds up to the middle.
            val middle = (last.position + b.position) / 2
            add(front.line?.over(x, middle, place) ?: HeldScript.Case(last, last, minOf(x, middle), maxOf(x, middle), place), place)
            add(HeldScript.Case(b, b, minOf(middle, b.position), maxOf(middle, b.position), place), place)
            front.beyond.removeAll { dir * (it.position - b.position) <= 0 }
            front.last = b
            front.line = null
            front.bent = null
            front.step = FIRST_STEP_MILLIS
            moveOn(b.position)
            return true
        }
        val line = caseOf(last, b, x, b.position, place)
        val (found, holds) = planned(place, (last.position + b.position) / 2, line) ?: return false
        if (holds) {
            add(line!!, place)
            front.beyond.removeAll { dir * (it.position - b.position) <= 0 }
            front.last = b
            front.line = line
            front.bent = null
            front.step = 2 * abs(b.position - last.position)
            moveOn(b.position)
        } else {
            if (line != null) front.bent = b.position
            front.beyond.add(front.beyond.indexOfFirst { dir * (it.position - found.position) > 0 }, found)
        }
        return true
    }

    /** From [x] to [q] at most: where the script answers again, and where the blocks have been the furthest, come first. */
    private fun stepFrom(place: HeldPlace, x: Long, dir: Int, q: Long): Long {
        var to = q
        fun atMost(at: Long) { if (dir * (at - x) > 0 && dir * (to - at) > 0) to = at }
        if (place.carriedAt(x + dir) == place.carried && place.carriedAt(q) != place.carried) atMost(lastWhere(x + dir, q) { place.carriedAt(it) == place.carried })
        for (c in script.cases) {
            val near = c.end(-dir)
            val far = c.end(dir)
            if (dir * (near - x) <= 0) continue
            if (c.answers(place, near)) atMost(near) else if (c.answers(place, far)) atMost(lastWhere(far, near) { c.answers(place, it) })
        }
        return to
    }

    /** How far the script answers a hand that goes from [place] one way, and by which case there; null: not past where it is. */
    private fun reach(place: HeldPlace, dir: Int): Pair<Long, HeldScript.Case?> {
        var x = place.position
        var last: HeldScript.Case? = null
        while (true) {
            var far = x
            var by: HeldScript.Case? = null
            for (c in script.cases) {
                if (!c.answers(place, x + dir)) continue
                val end = c.end(dir).let { if (c.answers(place, it)) it else lastWhere(x + dir, it) { at -> c.answers(place, at) } }
                if (dir * (end - far) > 0) { far = end; by = c }
            }
            last = by ?: return x to last
            x = far
        }
    }

    /** The last position from [from], where [holds], on to [to], where it does not. */
    private inline fun lastWhere(from: Long, to: Long, holds: (Long) -> Boolean): Long {
        var yes = from
        var no = to
        while (abs(no - yes) > 1) { val mid = (yes + no) / 2; if (holds(mid)) yes = mid else no = mid }
        return yes
    }

    private fun add(case: HeldScript.Case, place: HeldPlace) {
        // A plan at one position is in the case that goes over it; and what is carried over only grows: a case that answers
        // the hand nowhere any more never will.
        val rest = script.cases.filterNot { c ->
            (c.from == c.to && c.from in case.from..case.to && case.answers(place, c.from)) || !(c.answers(place, c.from) || c.answers(place, c.to))
        }
        script = HeldScript(nowMillis, rest + case)
    }

    private fun caseOf(a: PlanAt, b: PlanAt, from: Long, to: Long, place: HeldPlace): HeldScript.Case? =
        a.sameForm(b, shownUntilMillis)?.let { n -> HeldScript.Case(a, b, minOf(from, to), maxOf(from, to), place, n) }

    private fun HeldScript.Case.over(from: Long, to: Long, place: HeldPlace) = with(minOf(from, to), maxOf(from, to), place)

    /** The plan with the hand gone from [place] to [x], and whether the line of [by] is as good a one there. */
    private suspend fun planned(place: HeldPlace, x: Long, by: HeldScript.Case?): Pair<PlanAt, Boolean>? {
        val state = place.stateAt(x)
        val at = place.rangesAt(x)
        plans++
        val given = by?.planAt(state, x, at)
        val answer = plan(state, at, given?.let { SchedulerDomain.planInForce(it, nowMillis) }) ?: return null
        val found = PlanAt(x, at, answer.state, nowMillis, plannedUntilMillis)
        if (!found.oneAtATime) {
            possible = false
            return null
        }
        val over = answer.over
        return found to (by != null && over != null && over <= 1.0 && sameGaps(by.clockAt(x), found.clock))
    }

    /** The breaks are rules, not a matter of cost: they are where the plan has them, as far as the calendar shows. */
    private fun sameGaps(a: PlanClock, b: PlanClock): Boolean {
        val x = a.gaps.filter { it.startEpochMillis < shownUntilMillis }
        val y = b.gaps.filter { it.startEpochMillis < shownUntilMillis }
        return x.size == y.size && x.indices.all {
            abs(x[it].startEpochMillis - y[it].startEpochMillis) <= 2 * HeldScript.LEAST_MILLIS && abs(x[it].endEpochMillis - y[it].endEpochMillis) <= 2 * HeldScript.LEAST_MILLIS
        }
    }

    companion object {
        /** The first step a line is tried over, and the longest one. */
        const val FIRST_STEP_MILLIS: Long = 2 * 60_000L
        const val LONGEST_STEP_MILLIS: Long = 32 * 60_000L

        /** A line this long or shorter is not held against the plan in its middle where one that comes to it held at its end. */
        const val UNCHECKED_MILLIS: Long = 4 * 60_000L

        /** How near the position is known where another schedule becomes the best one: under a pixel of the calendar. */
        const val FINEST_STEP_MILLIS: Long = 10_000L

        /** How far from the hand the script is made. */
        const val REACH_MILLIS: Long = 3 * 60 * 60_000L
    }
}
