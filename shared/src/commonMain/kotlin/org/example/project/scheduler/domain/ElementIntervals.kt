package org.example.project.scheduler.domain

import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-16 (*"in the timeline, there are intervals of elements, so there are infinite sub intervals of those elements,
 * except if the user cleaned the whole timeline. This means that in W, there is an infinite amount of intervals of element
 * rows, and bounds of intervals of element rows"*): **the intervals an element holds on the timeline, and their bounds.**
 *
 * - An element's **stretches** ([maximal]) are where it stands on the line as the calendar states it
 *   ([SchedulerDomain.statedPanels]: a task's runs, a period's), the panels of one element that overlap or touch merged — the
 *   intervals **not included in another** of the same element. Finite.
 * - **Every sub-interval of a stretch is an interval of the element too**, so they never end: [endless] lists them in an
 *   order that reaches every one with dyadic ends — the stretches, then each cut in two (its halves and the runs of
 *   halves), in four, in eight… a depth adding only what an earlier one did not list. A list draws a prefix of it, which
 *   grows as it is scrolled (`SearchWindow`'s near-end). A depth stops at [FINEST_MILLIS] parts: past a second the clock
 *   tells nothing apart.
 * - **A bound** is an instant one of them starts or ends at, of that element ([endlessBounds]): a stretch's two ends, then
 *   the new points each depth cuts at.
 *
 * Computed from the state, never stored; memoized on the panels' identity, so a list asks it once per change of the line.
 */
object ElementIntervals {

    /** An interval of the element [owner] (its key, [SearchDomain.keyOf]) on the timeline, from [startMillis] to [endMillis]. */
    data class Interval(val owner: String, val ownerName: String, val startMillis: Long, val endMillis: Long) {
        /** Its row's id: the element and its two ends — the same interval, the same row, in every window. */
        val id: String get() = "$owner@$startMillis-$endMillis"
    }

    /** An instant [atMillis] an interval of [owner] starts or ends at. */
    data class Bound(val owner: String, val ownerName: String, val atMillis: Long) {
        val id: String get() = "$owner@$atMillis"
    }

    /** The finest part a stretch is cut into: a second. */
    const val FINEST_MILLIS: Long = 1_000L

    /** How many rows a list of them asks at a time, and again each time its end comes in view. */
    const val PAGE: Int = 200

    private class Memo(val panels: Any, val crossings: Any, val tasks: Any, val stretches: List<Interval>)

    private var memo: Memo? = null

    /** Every element's stretches — the intervals included in no other of the same element — in the timeline's order. */
    fun maximal(state: SchedulerState): List<Interval> {
        memo?.let { if (it.panels === state.panels && it.crossings === state.periodCrossings && it.tasks === state.tasks) return it.stretches }
        val pieces = ArrayList<Interval>()
        for (panel in SchedulerDomain.statedPanels(state)) {
            if (panel.chore || panel.endEpochMillis <= panel.startEpochMillis) continue
            val (owner, name) =
                if (panel.isRestrictivePeriod) {
                    val kind = panel.restrictiveKind
                    (SearchDomain.Kind.RestrictivePeriod.name + "/" + kind) to PeriodKinds.periodTitle(kind)
                } else {
                    val taskId = panel.taskId ?: continue
                    SearchDomain.taskKey(taskId) to (state.tasks[taskId]?.title?.ifBlank { null } ?: panel.title)
                }
            pieces += Interval(owner, name, panel.startEpochMillis, panel.endEpochMillis)
        }
        val out = ArrayList<Interval>()
        for ((_, ofOwner) in pieces.groupBy { it.owner }) {
            var current: Interval? = null
            for (piece in ofOwner.sortedBy { it.startMillis }) {
                val c = current
                current = when {
                    c == null -> piece
                    piece.startMillis <= c.endMillis -> c.copy(endMillis = maxOf(c.endMillis, piece.endMillis))
                    else -> { out += c; piece }
                }
            }
            current?.let { out += it }
        }
        val sorted = out.sortedWith(compareBy({ it.startMillis }, { it.endMillis }, { it.owner }))
        memo = Memo(state.panels, state.periodCrossings, state.tasks, sorted)
        return sorted
    }

    /**
     * The first [count] intervals of the elements: the stretches, then, depth by depth, the sub-intervals of each whose ends
     * cut it in 2^depth equal parts and were not listed at a shallower depth. [onlyMaximal]: the stretches alone (*"only those
     * that are not included in others, which result in a finite list"*).
     */
    fun endless(state: SchedulerState, count: Int, onlyMaximal: Boolean = false): List<Interval> {
        val stretches = maximal(state)
        if (onlyMaximal || stretches.isEmpty()) return stretches
        val out = ArrayList<Interval>(minOf(count, 10_000))
        out += stretches.take(count)
        var depth = 1
        while (out.size < count) {
            var any = false
            for (s in stretches) {
                val parts = 1L shl depth
                val step = (s.endMillis - s.startMillis) / parts
                if (step < FINEST_MILLIS) continue
                any = true
                for (i in 0 until parts) for (j in i + 1..parts) {
                    // Both even: the interval of a shallower depth (the stretch itself at depth 0).
                    if (i % 2 == 0L && j % 2 == 0L) continue
                    val end = if (j == parts) s.endMillis else s.startMillis + j * step
                    out += s.copy(startMillis = s.startMillis + i * step, endMillis = end)
                    if (out.size >= count) return out
                }
            }
            if (!any) break
            depth++
        }
        return out
    }

    /**
     * The first [count] bounds of the intervals: the stretches' ends, then the points each depth newly cuts at.
     * [onlyMaximal]: the stretches' ends alone.
     */
    fun endlessBounds(state: SchedulerState, count: Int, onlyMaximal: Boolean = false): List<Bound> {
        val stretches = maximal(state)
        val out = LinkedHashMap<String, Bound>()
        for (s in stretches) {
            for (at in listOf(s.startMillis, s.endMillis)) Bound(s.owner, s.ownerName, at).let { out.getOrPut(it.id) { it } }
            if (!onlyMaximal && out.size >= count) return out.values.take(count)
        }
        if (onlyMaximal) return out.values.toList()
        var depth = 1
        while (out.size < count) {
            var any = false
            for (s in stretches) {
                val parts = 1L shl depth
                val step = (s.endMillis - s.startMillis) / parts
                if (step < FINEST_MILLIS) continue
                any = true
                for (i in 1 until parts step 2) {
                    Bound(s.owner, s.ownerName, s.startMillis + i * step).let { out.getOrPut(it.id) { it } }
                    if (out.size >= count) return out.values.toList()
                }
            }
            if (!any) break
            depth++
        }
        return out.values.toList()
    }

    /** The interval a [SearchDomain.Kind.Interval] row's id names; null for no such id. */
    fun intervalOf(state: SchedulerState, id: String): Interval? {
        val owner = id.substringBeforeLast('@', "").ifEmpty { return null }
        val (start, end) = id.substringAfterLast('@').split('-').mapNotNull { it.toLongOrNull() }.takeIf { it.size == 2 } ?: return null
        val name = maximal(state).firstOrNull { it.owner == owner }?.ownerName ?: owner.substringAfter('/')
        return Interval(owner, name, start, end)
    }

    /** The bound a [SearchDomain.Kind.IntervalBound] row's id names; null for no such id. */
    fun boundOf(state: SchedulerState, id: String): Bound? {
        val owner = id.substringBeforeLast('@', "").ifEmpty { return null }
        val at = id.substringAfterLast('@').toLongOrNull() ?: return null
        val name = maximal(state).firstOrNull { it.owner == owner }?.ownerName ?: owner.substringAfter('/')
        return Bound(owner, name, at)
    }
}
