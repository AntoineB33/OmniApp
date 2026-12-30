package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskTimeRange

/**
 * **Who is in the screen breaks**. A break turns away who needs the eyes, and *"Minimize "inactivity" as much as possible"* comes before every other goal
 * (`docs/scheduler/default constraints and optimization goals.md`): where the account has a task that does not need them, it is there.
 *
 * The plan goes around them, whoever it plans: a run goes on after one. Each is then given to one of those tasks — the one whose
 * run it touches ([laid]), else the one that has had the least of its share ([chosen]). What they have there counts for the rest of the
 * plan ([ScoreModel]'s `given`).
 *
 * Who is given one and nothing beside it is there as long as the break is, and no longer: the break moves, and they with it. No plan is
 * made of what they had there ([Filler.alone]), or five minutes of a task would be left in the middle of another one's run.
 */
internal object InTheBreaks {

    /** A stretch of one, and who may be there, each with what it weighs; [passing]: of a 20s break alone. */
    class Stretch(val startMillis: Long, val endMillis: Long, val may: List<Pair<TaskId, Double>>, val passing: Boolean = true)

    /** A task in a stretch; [alone]: it is there for the length of the break, and in no run of the plan. */
    class Filler(val taskId: TaskId, val startMillis: Long, val endMillis: Long, val alone: Boolean)

    /** How far back what the tasks had is read. */
    const val HISTORY_MILLIS: Long = 24L * 60 * 60 * 1000

    /** Less than this is rounding. */
    const val LEAST_MILLIS: Long = 1_000L

    /**
     * The stretches ahead of [fromMillis] where one of [tasks] may be by [periods], not in [blocks]: of the 20s breaks ([passing]), and
     * of the longer ones ([lasting]).
     */
    fun stretches(
        passing: List<TaskTimeRange>, lasting: List<TaskTimeRange>, blocks: List<PlanBlock>, periods: List<RestrictivePeriod>, tasks: List<PlanTask>, fromMillis: Long,
    ): List<Stretch> {
        val open = open(passing + lasting, blocks, fromMillis)
        if (open.isEmpty() || tasks.isEmpty()) return emptyList()
        val windows = ScheduleFill.windowsFor(periods, tasks, open.first().startEpochMillis, open.last().endEpochMillis)
        val out = ArrayList<Stretch>()
        fun put(start: Long, end: Long, window: PlanWindow?, passes: Boolean) {
            if (end <= start) return
            val may = tasks.mapNotNull { t -> (window?.multiplierFor(t.id) ?: 1.0).takeIf { it > 0.0 }?.let { t.id to it * t.priority.coerceAtLeast(0.0) } }
            val last = out.lastOrNull()
            if (last != null && last.endMillis == start && last.may == may && last.passing == passes) out[out.size - 1] = Stretch(last.startMillis, end, may, passes)
            else out += Stretch(start, end, may, passes)
        }
        var first = 0
        fun put(start: Long, end: Long, passes: Boolean) {
            if (end <= start) return
            while (first < windows.size && windows[first].endMillis!! <= start) first++
            var x = start
            var k = first
            while (k < windows.size && windows[k].startMillis < end) {
                val w = windows[k++]
                put(x, minOf(w.startMillis, end), null, passes)
                put(maxOf(x, w.startMillis), minOf(w.endMillis!!, end), w, passes)
                x = maxOf(x, w.endMillis)
            }
            put(x, end, null, passes)
        }
        val places = SchedulerDomain.mergeOccupied(lasting)
        var next = 0
        for (b in open) {
            var x = b.startEpochMillis
            while (next < places.size && places[next].endEpochMillis <= x) next++
            var k = next
            while (k < places.size && places[k].startEpochMillis < b.endEpochMillis) {
                val p = places[k++]
                put(x, p.startEpochMillis, passes = true)
                put(maxOf(x, p.startEpochMillis), minOf(p.endEpochMillis, b.endEpochMillis), passes = false)
                x = maxOf(x, minOf(p.endEpochMillis, b.endEpochMillis))
            }
            put(x, b.endEpochMillis, passes = true)
        }
        // (what a 20s break leaves of a longer stretch is a part of that one, however short)
        return out.filter { it.may.isNotEmpty() && (!it.passing || it.endMillis - it.startMillis >= LEAST_MILLIS) }
    }

    /** [breaks] ahead of [fromMillis], merged, without what [blocks] hold. */
    fun open(breaks: List<TaskTimeRange>, blocks: List<PlanBlock>, fromMillis: Long): List<TaskTimeRange> {
        val ahead = breaks.filter { it.endEpochMillis > fromMillis }.map { TaskTimeRange(maxOf(it.startEpochMillis, fromMillis), it.endEpochMillis) }
        return SchedulerDomain.subtractRegions(SchedulerDomain.mergeOccupied(ahead), SchedulerDomain.mergeOccupied(blocks.map { TaskTimeRange(it.startMillis, it.endMillis) }))
    }

    /**
     * Each of [stretches] to the task that has had the least of its share by then, of those that may be there: [had], what they have on
     * the line besides — behind it, and by the plan as far as it is known. Who is [there] already stays: the plan is laid again as it is.
     */
    fun chosen(stretches: List<Stretch>, had: List<PlanBlock>, there: List<PlanBlock> = emptyList()): List<PlanBlock> {
        if (stretches.isEmpty()) return emptyList()
        val from = stretches.first().startMillis - HISTORY_MILLIS
        val blocks = had.filter { it.taskId != null && it.endMillis > from }.sortedBy { it.endMillis }
        val served = HashMap<TaskId, Double>()
        fun add(id: TaskId, millis: Long) { served[id] = (served[id] ?: 0.0) + millis }
        var k = 0
        val standing = there.sortedBy { it.startMillis }
        var j = 0
        return stretches.map { s ->
            while (k < blocks.size && blocks[k].endMillis <= s.startMillis) blocks[k++].let { add(it.taskId!!, it.endMillis - maxOf(it.startMillis, from)) }
            val length = s.endMillis - s.startMillis
            val middle = s.startMillis + length / 2
            while (j < standing.size && standing[j].endMillis <= middle) j++
            val stays = standing.getOrNull(j)?.takeIf { it.startMillis <= middle }?.taskId?.takeIf { id -> s.may.any { it.first == id } }
            val weighed = s.may.filter { it.second > 0.0 }.ifEmpty { s.may.map { it.first to 1.0 } }
            val id = stays ?: weighed.minByOrNull { (id, weight) -> ((served[id] ?: 0.0) + length) / weight }!!.first
            add(id, length)
            PlanBlock(id, s.startMillis, s.endMillis)
        }
    }

    /**
     * Who is in each of [stretches] once the plan is made: who runs right before it, or right after ([runs]) — of the two, who has the less
     * of their [minimum]; else that one where it is whom [chosen] gave it to: a break that comes where they were leaves them there —, else
     * whom [chosen] gave it to.
     */
    fun laid(stretches: List<Stretch>, chosen: List<PlanBlock>, runs: List<PlanBlock>, minimum: Map<TaskId, Long> = emptyMap()): List<Filler> {
        if (stretches.isEmpty()) return emptyList()
        val before = runs.groupBy { it.endMillis }
        val after = runs.groupBy { it.startMillis }
        val out = ArrayList<Filler>()
        val laidAt = HashMap<Long, Filler>()
        val startingAt = stretches.associateBy { it.startMillis }
        // What part of its minimum the run of [id] that ends at [at], or begins there, is short of, with what it has of the breaks before.
        fun short(id: TaskId, at: Long, ahead: Boolean): Double {
            val least = minimum[id]?.takeIf { it > 0L } ?: return 0.0
            var had = 0L
            var x = at
            while (had < least) {
                val part = (if (ahead) after else before)[x]?.firstOrNull { it.taskId == id }
                if (part != null) {
                    had += part.endMillis - part.startMillis
                    x = if (ahead) part.endMillis else part.startMillis
                } else if (ahead) {
                    x = startingAt[x]?.endMillis ?: break
                } else {
                    val filler = laidAt[x] ?: break
                    if (filler.taskId == id) had += filler.endMillis - filler.startMillis
                    x = filler.startMillis
                }
            }
            return (1.0 - had.toDouble() / least).coerceAtLeast(0.0)
        }
        for ((k, s) in stretches.withIndex()) {
            fun may(id: TaskId?) = id != null && s.may.any { it.first == id }
            val last = out.lastOrNull()?.takeIf { it.endMillis == s.startMillis }
            val left = before[s.startMillis]?.firstOrNull { may(it.taskId) }?.taskId ?: last?.takeIf { !it.alone && may(it.taskId) }?.taskId
            val right = after[s.endMillis]?.firstOrNull { may(it.taskId) }?.taskId
            val shorter =
                if (left == null || right == null || left == right) null
                else (short(right, s.endMillis, ahead = true) - short(left, s.startMillis, ahead = false)).let { if (it > 0.0) right else if (it < 0.0) left else null }
            val id = shorter ?: chosen[k].taskId?.takeIf { it == right } ?: left ?: right ?: last?.taskId?.takeIf(::may) ?: chosen[k].taskId!!
            out += Filler(id, s.startMillis, s.endMillis, alone = left == null && right == null).also { laidAt[s.endMillis] = it }
        }
        return out
    }
}
