package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.planQ

/**
 * **The minimum-node DAG of the tasks** (`docs/general/directed graph.md`, user 2026-12-29): where each group of tasks stands under a parent
 * that has several. *"A "sub-list" associated to nodes P means that any branch from a node P has at one point this exact sub-list,
 * with no other elements in the sub-list"* (`docs/general/directed graph.md`, 2026-12-31): so of the groups of a parent one stands right
 * under it, and each other sub-list under EVERY end of what is already there, its HOSTS. The tasks of no sub-list are asked on no
 * branch: under the fewest hosts that hold them. None stands where a list of the graph refuses it ([GraphRules]).
 *
 * - **"Possible with relative priority"**: the hosts hold the pinned priorities of the group and of what is under it, and leave
 *   something to its unpinned tasks. A task of several categories has them all above it.
 * - **The fewest nodes first**, a node being a row of the tree wholly expanded; **then the highest priorities**, the lowest of
 *   them first; **then the lowest levels**; then the first by id, so that the same account has the same DAG on every device and an edit elsewhere moves nothing.
 * - **"To keep a lightweight app, it doesn't need to completely reach those optimization goals"**: a number of steps is counted,
 *   not timed ([CategoryDag.workFor]). Past it the best found
 *   is kept; [exhausted] says so, and [ROUND] is how the user asks for one more round.
 *
 * It says what time a group is given ([Placement.hosts]), not when its tasks may be on the line: that is the categories' and the
 * sub-lists' alone ([TaskLanes]). A parent with one group of tasks is not in it, nor is an account of only such parents.
 */
object TaskDag {
    /** The group [list] (null: the tasks of no sub-list) of the children of [parent]. */
    data class Group(val parent: TaskId, val list: String?)

    class Placement internal constructor(
        /** What each group that is not right under its parent stands under. */
        val hosts: Map<Group, List<TaskId>>,
        /** Whether some DAG was left unread for want of steps. */
        val exhausted: Boolean,
    )

    internal val NONE = Placement(emptyMap(), false)

    /** The row among the sub-lists that counts the rounds the user asked for: each multiplies the steps by [PER_ROUND]. It names no element. */
    const val ROUND: String = "dag-round"
    private const val PER_ROUND = 8
    private const val MOST_ROUNDS = 5

    fun roundOf(state: SchedulerState): Int = state.categorySubLists.firstOrNull { it.element == ROUND }?.list?.toIntOrNull()?.coerceIn(0, MOST_ROUNDS) ?: 0

    /** Whether one more round could find another DAG. */
    fun canGoOn(state: SchedulerState): Boolean = roundOf(state) < MOST_ROUNDS && TaskLanes.underOf(state)?.placement?.exhausted == true

    /** [state] with one more round asked for. */
    fun oneMoreRound(state: SchedulerState): SchedulerState =
        if (!canGoOn(state)) state
        else state.copy(categorySubLists = state.categorySubLists.filterNot { it.element == ROUND } + CategorySubListMember(ROUND, (roundOf(state) + 1).toString()))

    /** What each task stands under in the DAG where that is not its category, for the category tree, whose sub-lists are [subLists]. */
    fun hostKeys(state: SchedulerState, subLists: Map<String, String>): Map<String, List<String>> {
        val under = TaskLanes.underOf(state) ?: return emptyMap()
        val out = HashMap<String, List<String>>()
        for ((group, hosts) in under.placement.hosts) {
            val members = under.directOf(group.parent).filter { under.group[it] == group.list }.map(SearchDomain::taskKey)
            if (members.all { subLists[it] == group.list }) members.forEach { out[it] = hosts.map(SearchDomain::taskKey) }
        }
        // (a sub-list of several nodes is under each of them, or under what holds it there)
        if (under.hasEach) for (t in under.reached) if (under.byCategories(t) && !under.isByFormula(t) && under.eachOf(t).isNotEmpty() && subLists[SearchDomain.taskKey(t)] == under.group[t]) {
            out[SearchDomain.taskKey(t)] = under.homesOf(t).flatMap { under.placement.hosts[Group(it, under.group[t])] ?: listOf(it) }.distinct().map(SearchDomain::taskKey)
        }
        return out
    }

    /** The elements [key] takes in beside those that must be under it ([GraphRule.Kind.AllowsOthers]). */
    fun takenIn(state: SchedulerState, key: String): List<String> = takenIn(state)[key].orEmpty()

    /** [takenIn] of every element that takes some. */
    fun takenIn(state: SchedulerState): Map<String, List<String>> {
        if (state.graphRules.none { it.kind == GraphRule.Kind.AllowsOthers }) return emptyMap()
        val under = TaskLanes.underOf(state) ?: return emptyMap()
        return under.guestsFor(under.placement.hosts).entries.associate { (p, of) -> SearchDomain.taskKey(p) to of.map(SearchDomain::taskKey) }
    }

    private fun workOf(state: SchedulerState): Int {
        var work = CategoryDag.workFor(state.planQ()).toLong()
        repeat(roundOf(state)) { work *= PER_ROUND }
        return work.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private const val EPS = 1e-9

    /** [prioritiesOf]: what the tasks are given under a placement ([SchedulerDomain.priorityReader]). */
    internal fun of(state: SchedulerState, under: TaskLanes.Under, prioritiesOf: (Map<Group, List<TaskId>>) -> (TaskId) -> Double): Placement {
        // Of the tasks of one home: one of several is under all of them, wherever they meet.
        fun groupsOf(p: TaskId): List<Group> =
            under.directOf(p).map { under.group[it] }.distinct()
                .sortedWith(compareBy({ it == null }, { it })).map { Group(p, it) }
        val several = under.kids.keys.filter { (it == WellKnownIds.ROOT_TASK || it in under.reached) && groupsOf(it).size > 1 }
        if (several.isEmpty()) return NONE
        val withAll = under.reached.filter { under.needsSeveral(it) }.sortedBy { it.value }
        // The highest parents first: what is under another is given its part of what that one is.
        val depth = HashMap<TaskId, Int>()
        val open = ArrayDeque(listOf(WellKnownIds.ROOT_TASK))
        depth[WellKnownIds.ROOT_TASK] = 0
        while (open.isNotEmpty()) open.removeFirst().let { p -> for (k in under.kids[p].orEmpty()) if (k !in depth) { depth[k] = depth.getValue(p) + 1; open.addLast(k) } }

        var hosts: Map<Group, List<TaskId>> = emptyMap()
        var exhausted = false
        val work = workOf(state) / several.size
        for (p in several.sortedWith(compareBy({ depth[it] ?: Int.MAX_VALUE }, { it.value }))) {
            val search = Search(p, groupsOf(p), hosts, under, prioritiesOf, withAll, several.toSet(), work)
            search.run()
            exhausted = exhausted || search.exhausted
            search.best?.let { hosts = it.hosts }
        }
        return Placement(hosts, exhausted)
    }

    private class Found(val hosts: Map<Group, List<TaskId>>, val apart: Int, val rows: Int, val priorities: List<Double>, val levels: Long) {
        fun betterThan(other: Found): Boolean {
            if (apart != other.apart) return apart < other.apart
            if (rows != other.rows) return rows < other.rows
            for ((a, b) in priorities.zip(other.priorities)) if (kotlin.math.abs(a - b) > EPS) return a > b
            return levels < other.levels
        }
    }

    /** The groups of one parent, tried in every order, each under the fewest hosts that hold it. */
    private class Search(
        val parent: TaskId, val groups: List<Group>, val above: Map<Group, List<TaskId>>, val under: TaskLanes.Under,
        val prioritiesOf: (Map<Group, List<TaskId>>) -> (TaskId) -> Double, val withAll: List<TaskId>, val several: Set<TaskId>, val work: Int,
    ) {
        var best: Found? = null
        var exhausted = false
        private var steps = 0
        private val below = under.subtree(parent)
        private val met = withAll.filter { it in below }

        fun run() {
            for (first in groups) next(listOf(first), above, 0)
        }

        private fun next(placed: List<Group>, hosts: Map<Group, List<TaskId>>, rows: Int) {
            // (the first DAG is always read to its end)
            if (best != null && steps > work) { exhausted = true; return }
            best?.let { if (it.apart == 0 && rows > it.rows) return }
            steps += below.size
            val priority = prioritiesOf(hosts)
            if (placed.size == groups.size) {
                val found = Found(hosts, met.count { !meets(it, hosts, priority) }, rows, below.filter { it != parent }.map(priority).sorted(), levelsOf(hosts))
                if (best?.let(found::betterThan) != false) best = found
                return
            }
            val times = HashMap<TaskId, Int>()
            val all = leaves(placed, hosts, times)
            val free = all.filter { priority(it) > EPS }
            for (group in groups) if (group !in placed) for (under in hostsFor(group, all, free, times, hosts, priority)) {
                next(placed + group, hosts + (group to under), rows + ((under.sumOf(times::getValue) - 1) * sizeOf(group)).coerceAtLeast(0))
            }
        }

        /** What stands under the placed groups and holds nothing yet; [times], how many rows each has. */
        private fun leaves(placed: List<Group>, hosts: Map<Group, List<TaskId>>, times: HashMap<TaskId, Int>): List<TaskId> {
            val taken = hosts.values.flatMapTo(HashSet()) { it }
            val out = LinkedHashSet<TaskId>()
            fun down(t: TaskId, rows: Int) {
                if (t in times) return
                times[t] = rows
                // (one with several groups is laid after: it is an end itself, and what stands under it is beside those)
                if (t in several) { if (t !in taken) out += t; return }
                val kids = under.directOf(t)
                if (kids.isEmpty()) { if (t !in taken) out += t } else kids.sortedBy { it.value }.forEach { down(it, rows) }
            }
            for (g in placed) {
                if (hosts[g]?.isEmpty() == true) continue
                val rows = hosts[g]?.sumOf { times[it] ?: 1 } ?: 1
                members(g).forEach { down(it, rows) }
            }
            return out.toList()
        }

        private fun members(g: Group): List<TaskId> = under.directOf(g.parent).filter { under.group[it] == g.list }.sortedBy { it.value }

        private fun sizeOf(g: Group): Int = members(g).flatMapTo(HashSet()) { under.subtree(it) }.size

        /** The sum of the levels of the rows under [parent], one for each place a task stands in. */
        private fun levelsOf(hosts: Map<Group, List<TaskId>>): Long {
            val on = HashMap<TaskId, ArrayList<TaskId>>()
            for ((g, of) in hosts) members(g).let { m -> of.forEach { on.getOrPut(it, ::ArrayList) += m } }
            val known = HashMap<TaskId, LongArray>()
            // (how many rows it makes, and the sum of their levels under it)
            fun of(t: TaskId, below: Set<TaskId>): LongArray = known[t] ?: LongArray(2).also { out ->
                out[0] = 1
                val kids = under.directOf(t).filter { Group(t, under.group[it]) !in hosts } + on[t].orEmpty()
                for (k in kids) if (k !in below) of(k, below + k).let { out[0] += it[0]; out[1] += it[0] + it[1] }
                known[t] = out
            }
            return of(parent, setOf(parent))[1]
        }

        /** What is between [parent] and what would stand under [host], [host] included, on any branch. */
        private fun between(host: TaskId, hosts: Map<Group, List<TaskId>>): Set<TaskId> {
            val out = LinkedHashSet<TaskId>()
            fun up(t: TaskId) {
                if (t == parent || t !in below || !out.add(t)) return
                for (home in under.homesOf(t)) hosts[Group(home, under.group[t])]?.forEach(::up) ?: up(home)
            }
            up(host)
            return out
        }

        /** Whether every branch down to [end] has the sub-list [list] already, or will by one of its nodes there. */
        private fun hasIt(end: TaskId, list: String, hosts: Map<Group, List<TaskId>>, below: Set<TaskId> = emptySet()): Boolean {
            if (end == parent || end in below || end !in this.below) return false
            if (under.group[end] == list || under.directOf(end).any { under.group[it] == list }) return true
            val over = under.homesOf(end).flatMap { hosts[Group(it, under.group[end])] ?: listOf(it) }
            return over.isNotEmpty() && over.all { hasIt(it, list, hosts, below + end) }
        }

        /** [host] and all it stands under, up to the root: what is under one of several nodes is under others than [parent] too. */
        private fun upFrom(host: TaskId, hosts: Map<Group, List<TaskId>>): Set<TaskId> {
            val out = LinkedHashSet<TaskId>()
            val open = ArrayDeque(listOf(host))
            while (open.isNotEmpty()) {
                val t = open.removeLast()
                if (out.add(t)) for (home in under.homesOf(t)) open.addAll(hosts[Group(home, under.group[t])] ?: listOf(home))
            }
            return out
        }

        /** Whether [g] may stand under [host], by the lists of the graph. */
        private fun mayStand(g: Group, host: TaskId, hosts: Map<Group, List<TaskId>>): Boolean {
            if (under.rules.isEmpty && !under.hasEach && under.formulas == null) return true
            val path = between(host, hosts)
            // (what holds a sub-list on each of its branches never stands under it)
            if (under.hasEach && upFrom(host, hosts).let { up -> under.groupOf(g.parent, g.list).any { it in up } }) return false
            if (under.rules.notBetween[g.list]?.any { it in path } == true) return false
            val more by lazy { path.mapTo(HashSet(), SearchDomain::taskKey) }
            return members(g).flatMapTo(HashSet()) { under.subtree(it) }.none { t -> under.rules.notAbove[t]?.any { it in path } == true || under.formulas?.refusesAbove(SearchDomain.taskKey(t), more) == true }
        }

        private fun hostsFor(g: Group, all: List<TaskId>, usable: List<TaskId>, times: Map<TaskId, Int>, hosts: Map<Group, List<TaskId>>, priority: (TaskId) -> Double): List<List<TaskId>> {
            val members = members(g)
            val need = under.neededBy(members, parent, priority)
            val some = members.any { under.pinOf(it) == null }
            if (g.list != null) {
                val ends = if (under.hasEach) all.filterNot { hasIt(it, g.list, hosts) } else all
                if (all.isNotEmpty() && ends.isEmpty()) return listOf(emptyList())
                val held = ends.sumOf(priority)
                val holds = if (some) held > need + EPS else held >= need - EPS
                return if (ends.isNotEmpty() && holds && ends.all { mayStand(g, it, hosts) }) listOf(ends.sortedBy { it.value }) else emptyList()
            }
            val free = usable.filter { mayStand(g, it, hosts) }
            fun filled(start: List<TaskId>, order: List<TaskId>): List<TaskId>? {
                val out = start.toMutableList()
                var held = out.sumOf(priority)
                for (t in order) {
                    if (out.isNotEmpty() && if (some) held > need + EPS else held >= need - EPS) return out
                    if (t !in out) { out += t; held += priority(t) }
                }
                return out.takeIf { it.isNotEmpty() && if (some) held > need + EPS else held >= need - EPS }
            }
            val largest = free.sortedWith(compareBy({ -priority(it) }, { it.value }))
            val fewest = free.sortedWith(compareBy({ times.getValue(it) }, { -priority(it) }, { it.value }))
            val out = LinkedHashSet<List<TaskId>>()
            fun add(of: List<TaskId>?) { if (of != null) out += of.sortedBy { it.value } }
            add(filled(emptyList(), largest))
            add(filled(emptyList(), fewest))
            // Where a task of several categories has one here and another there: under that one.
            val here = members.flatMapTo(HashSet()) { under.subtree(it) }
            val asked = met.flatMap { t -> under.homesOf(t).let { homes -> if (homes.any { it in here }) homes.filter { it !in here } else emptyList() } }.distinct()
            val through = asked.mapNotNull { home -> largest.firstOrNull { it == home || home in under.aboveAll(it) } }.distinct()
            if (through.isNotEmpty()) add(filled(through, largest))
            return out.toList()
        }

        /** Whether [task] has all its categories above it somewhere, for as long as its pinned priority. */
        private fun meets(task: TaskId, hosts: Map<Group, List<TaskId>>, priority: (TaskId) -> Double): Boolean {
            val there = under.meeting(under.homesOf(task), hosts, priority) ?: return false
            return there > EPS && (under.pinOf(task) == null || priority(task) <= there + EPS)
        }
    }
}
