package org.example.project.scheduler.domain

import kotlinx.datetime.TimeZone
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.model.QuotaEntry
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerState

/**
 * **When a quota may progress** — the stretches [spans] it moves in, and past the end of the plan the stretches
 * [estimated], where what will be on the line is not known and it moves at [rate] of its pace: the share the plan gives
 * to what it looks for. [kinds] are the periods it looks for by name: its resilience to them is not asked.
 * Both lists are sorted and disjoint, from each other too.
 */
data class QuotaGate(
    val spans: List<Pair<Long, Long>>,
    val estimated: List<Pair<Long, Long>> = emptyList(),
    val rate: Double = 1.0,
    val kinds: Set<String> = emptySet(),
) {
    /** What is looked for on the line: tasks, kinds of restrictive periods, and calendar blocks (by their ids). */
    data class Looked(val tasks: Set<TaskId> = emptySet(), val kinds: Set<String> = emptySet(), val blocks: Set<String> = emptySet())

    companion object {
        /**
         * User 2027-01-01 (*"The new user can also create quota elements that looks for other things than having specific
         * categories (anything must be possible in the app)"*): **what a search configuration finds** ([QuotaEntry.movesOn],
         * [QuotaEntry.standsStillOn]), through the one [SearchDomain.results] — so a quota looks for whatever a Search window
         * can list. Of what it lists, tasks, restrictive periods and calendar blocks are on the line for a time; any other
         * element never is. Null: nothing is asked.
         */
        fun lookedFor(state: SchedulerState, stored: String, nowMillis: Long, timeZone: TimeZone): Looked? {
            if (stored.isBlank()) return null
            val config = SearchDomain.Config.decode(stored) ?: return null
            val rows = SearchDomain.results(
                state, config.searchedKinds, config.query, filters = config.filters, sorts = emptyList(), timeZone = timeZone,
                nowMillis = nowMillis, match = config.filters.queryOptions, extraQueries = config.extraQueries, queryFormula = config.queryFormula,
            )
            fun ids(kind: SearchDomain.Kind) = rows.filter { it.kind == kind }.mapNotNullTo(HashSet()) { (it as? SearchDomain.ItemResult)?.id }
            return Looked(
                tasks = rows.mapNotNullTo(HashSet()) { (it as? SearchDomain.TaskResult)?.taskId },
                kinds = ids(SearchDomain.Kind.RestrictivePeriod),
                blocks = ids(SearchDomain.Kind.CalendarBlock),
            )
        }

        /**
         * The gate of [quota] over `[fromMillis, toMillis)`, or null where nothing gates it. It moves where EVERY thing asked
         * holds — a task of its categories' ([TokenLimits.progressesOn]), something [QuotaEntry.movesOn] finds — and nothing
         * that stops it is there: a task of [TokenLimits.stoppedBy], something [QuotaEntry.standsStillOn] finds.
         *
         * What is on the line is what was done (the tasks' records) and what is planned or laid (the panels, repeats
         * expanded). **Past the end of the plan** only what the user laid is known: there it is read as anywhere else, and the
         * rest is [estimated] — the plan is known as far as it was searched (a day, some weeks) and a loop does not end
         * there, so read as "nothing" it made the percentage follow the plan's reach.
         *
         * A scan (and a search), asked when the state or the loop changes, never per tick. [nowMillis] is read only where there
         * is no plan: what is behind it was lived, and only its record counts.
         */
        fun of(state: SchedulerState, quota: QuotaEntry, fromMillis: Long, toMillis: Long, nowMillis: Long, timeZone: TimeZone): QuotaGate? {
            val on = TokenLimits.progressesOn(state, quota.id)
            val stoppedBy = TokenLimits.stoppedBy(state, quota.id)
            fun carrying(categories: Set<CategoryId>): Looked =
                Looked(state.tasks.values.filter { task -> task.categoryIds.any { it in categories } }.mapTo(HashSet()) { it.id })
            val asked = listOfNotNull(
                if (on.isEmpty()) null else carrying(on),
                lookedFor(state, quota.movesOn, nowMillis, timeZone),
            )
            val stops = listOfNotNull(
                if (stoppedBy.isEmpty()) null else carrying(stoppedBy),
                lookedFor(state, quota.standsStillOn, nowMillis, timeZone),
            )
            if (asked.isEmpty() && stops.isEmpty()) return null
            val kinds = asked.flatMapTo(HashSet()) { it.kinds }
            if (toMillis <= fromMillis) return QuotaGate(emptyList(), kinds = kinds)

            val all = PanelRepeats.expand(state, fromMillis, toMillis, timeZone)
            val panels = all.filter { it.taskId != null && !it.isRestrictivePeriod }
            val periods by lazy { SchedulerDomain.quotaPeriods(state, fromMillis, toMillis, timeZone) + all.filter { it.isRestrictivePeriod } }
            val blocks by lazy { SearchDomain.calendarBlocks(state, timeZone) }
            fun clipped(raw: List<Pair<Long, Long>>) = merged(raw.map { (s, e) -> maxOf(s, fromMillis) to minOf(e, toMillis) })
            fun onLine(what: Looked): List<Pair<Long, Long>> {
                val raw = ArrayList<Pair<Long, Long>>()
                for (id in what.tasks) state.tasks[id]?.record?.forEach { raw += it.startEpochMillis to it.endEpochMillis }
                for (panel in panels) if (panel.taskId in what.tasks) raw += panel.startEpochMillis to panel.endEpochMillis
                if (what.kinds.isNotEmpty()) for (p in periods) if (p.restrictiveKind in what.kinds) raw += p.startEpochMillis to p.endEpochMillis
                if (what.blocks.isNotEmpty()) for (b in blocks) if (b.id in what.blocks) raw += b.startMillis to b.endMillis
                return clipped(raw)
            }
            val whole = listOf(fromMillis to toMillis)
            val stopped = merged(stops.flatMap(::onLine))
            val open = minus(asked.fold(whole) { acc, what -> intersect(acc, onLine(what)) }, stopped)

            // Past the plan: only where a task decides is anything unknown.
            val ofTasks = asked.filter { it.tasks.isNotEmpty() }
            val stopTasks = stops.flatMapTo(HashSet()) { it.tasks }
            val planEnd = maxOf(nowMillis, fromMillis, state.panels.filter(SchedulerDomain::isPlanRun).maxOfOrNull { it.endEpochMillis } ?: nowMillis)
            if (planEnd >= toMillis || (ofTasks.isEmpty() && stopTasks.isEmpty())) return QuotaGate(open, kinds = kinds)
            val laid = merged(panels.filterNot(SchedulerDomain::isScheduledRun).map { it.startEpochMillis to it.endEpochMillis })
            val unknown =
                asked.filter { it.tasks.isEmpty() }
                    .fold(minus(minus(listOf(planEnd to toMillis), laid), stopped)) { acc, what -> intersect(acc, onLine(what)) }
            val rate = plannedShare(state, ofTasks.map { it.tasks }, stopTasks)
            return if (ofTasks.isEmpty()) QuotaGate(minus(open, unknown), unknown, rate, kinds)
            else QuotaGate(open, minus(unknown, open), rate, kinds)
        }

        /**
         * The share of the plan's time a task of every one of [asked] is on, none of [stops] being there. With no plan yet, the
         * share of the tasks that could be planned; with none of those, of all the tasks.
         */
        private fun plannedShare(state: SchedulerState, asked: List<Set<TaskId>>, stops: Set<TaskId>): Double {
            val runs = state.panels.filter(SchedulerDomain::isScheduledRun)
            fun of(keep: (TaskId) -> Boolean) = merged(runs.filter { keep(it.taskId!!) }.map { it.startEpochMillis to it.endEpochMillis })
            val all = of { true }
            val length = all.sumOf { it.second - it.first }
            if (length > 0L) {
                val kept = minus(asked.fold(all) { acc, tasks -> intersect(acc, of { it in tasks }) }, of { it in stops })
                return kept.sumOf { it.second - it.first }.toDouble() / length
            }
            val placeable =
                state.tasks.keys.filter { SchedulerDomain.isPlaceableTask(state, it) }
                    .ifEmpty { state.tasks.keys.filterNot(SchedulerDomain::isRootTask) }
            if (placeable.isEmpty()) return 0.0
            return placeable.count { id -> id !in stops && asked.all { id in it } }.toDouble() / placeable.size
        }

        /** [spans] sorted and joined where they touch or overlap. */
        fun merged(spans: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
            val out = ArrayList<Pair<Long, Long>>()
            for ((s, e) in spans.filter { it.second > it.first }.sortedBy { it.first }) {
                val last = out.lastOrNull()
                if (last != null && s <= last.second) out[out.size - 1] = last.first to maxOf(last.second, e) else out += s to e
            }
            return out
        }

        /** [spans] without [holes], both sorted and disjoint ([merged]). */
        fun minus(spans: List<Pair<Long, Long>>, holes: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
            if (holes.isEmpty()) return spans
            val out = ArrayList<Pair<Long, Long>>()
            var first = 0
            for ((start, end) in spans) {
                while (first < holes.size && holes[first].second <= start) first++
                var at = start
                var i = first
                while (i < holes.size && holes[i].first < end) {
                    val (from, to) = holes[i++]
                    if (from > at) out += at to from
                    at = maxOf(at, to)
                }
                if (at < end) out += at to end
            }
            return out
        }

        /** Where both [a] and [b] are, both sorted and disjoint ([merged]). */
        fun intersect(a: List<Pair<Long, Long>>, b: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
            val out = ArrayList<Pair<Long, Long>>()
            var i = 0
            var j = 0
            while (i < a.size && j < b.size) {
                val from = maxOf(a[i].first, b[j].first)
                val to = minOf(a[i].second, b[j].second)
                if (from < to) out += from to to
                if (a[i].second < b[j].second) i++ else j++
            }
            return out
        }
    }
}
