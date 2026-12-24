package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange

/**
 * **The percentage a task's block is on the line at** where others are with it (`docs/scheduler/calendar_requirements.md`
 * § *Width sharing*: *"they both share the width of the calendar column with their respective presence percentage"*). The one
 * reading of it: the calendar draws it and the user's rules read it.
 */
object WidthShares {
    /** Rounding only: 0.7 + 0.2 + 0.1 is the whole width. */
    const val EPS: Double = 1e-6

    /**
     * The percentages, as fractions, of the blocks [there], all on the line at one instant: the one stated ([presence]), and of
     * what those leave — of the whole width, where they leave nothing — each of the others its part by its [weight].
     */
    inline fun <T> at(there: List<T>, presence: (T) -> Double?, weight: (T) -> Double): DoubleArray {
        var stated = 0.0
        var weights = 0.0
        var unstated = 0
        for (b in there) {
            val p = presence(b)
            if (p != null) stated += p else { weights += weight(b); unstated++ }
        }
        val left = (1.0 - stated).takeIf { it > EPS } ?: 1.0
        return DoubleArray(there.size) { i ->
            presence(there[i]) ?: if (weights > 0.0) left * weight(there[i]) / weights else left / unstated
        }
    }

    /** A block at [percentage] over [span]. */
    class Share(val span: TaskTimeRange, val percentage: Double)

    /** The percentages of the task blocks [blocks] where they are not alone, by the block's id: none for a block nobody shares with. */
    fun of(blocks: List<TaskPanel>): Map<String, List<Share>> {
        val sorted = blocks.filter { it.endEpochMillis > it.startEpochMillis }.sortedBy { it.startEpochMillis }
        val out = HashMap<String, ArrayList<Share>>()
        var i = 0
        while (i < sorted.size) {
            var end = sorted[i].endEpochMillis
            var j = i + 1
            while (j < sorted.size && sorted[j].startEpochMillis < end) end = maxOf(end, sorted[j++].endEpochMillis)
            if (j - i > 1) {
                val met = sorted.subList(i, j)
                val bounds = met.flatMap { listOf(it.startEpochMillis, it.endEpochMillis) }.distinct().sorted()
                for (k in 0 until bounds.lastIndex) {
                    val there = met.filter { it.startEpochMillis <= bounds[k] && bounds[k + 1] <= it.endEpochMillis }
                    val at = at(there, { it.presence }, { it.layoutWeight })
                    there.forEachIndexed { n, b ->
                        val mine = out.getOrPut(b.id) { ArrayList() }
                        val last = mine.lastOrNull()
                        if (last != null && last.span.endEpochMillis == bounds[k] && kotlin.math.abs(last.percentage - at[n]) < EPS) {
                            mine[mine.lastIndex] = Share(TaskTimeRange(last.span.startEpochMillis, bounds[k + 1]), last.percentage)
                        } else {
                            mine += Share(TaskTimeRange(bounds[k], bounds[k + 1]), at[n])
                        }
                    }
                }
            }
            i = j
        }
        return out
    }
}
