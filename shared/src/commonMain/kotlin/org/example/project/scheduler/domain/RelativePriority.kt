package org.example.project.scheduler.domain

import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.CellListId
import org.example.project.scheduler.model.RelativePriorityPinKey
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.state.SchedulerState
import kotlin.math.abs

/**
 * PRD §5 the **relative priority** window (right-click on a cell's absolute priority percentage).
 *
 * The absolute percentage a cell shows is the priority of its task relative to the **root**. This object
 * generalizes that to any ancestor `t_r`: the priority of a task `t` *within* `t_r`'s sub-tree, which is
 * the sum, over every occurrence of `t` under `t_r`, of the product of the **local shares** along the
 * chain of cells from just under `t_r` down to that occurrence. With `t_r == root` it reduces exactly to
 * [SchedulerDomain.absoluteTaskPriorities] — that identity is what makes the window's default view the
 * same number the tree already displays, and it is pinned by `RelativePriorityTest`.
 *
 * Editing the number scales the **percentages** of every cell the window shows by one common factor `f`
 * (the user's rule: "they all equally change"), except the cells the user has **pinned**, which hold their
 * percentage. A chain of `k` unpinned cells therefore moves by roughly `f^k`, and `f` itself is solved by
 * bisection — the priority is non-decreasing in it. Only *roughly*, because a cell cannot always take the
 * share the factor asks of it (an only child holds 100% of its parent however its weight is set), which is
 * why the solve measures the scaled tree instead of trusting the closed form.
 *
 * **A factor is the preferred move, not the only one.** Multiplying keeps every ratio the user set, so it
 * is tried first and kept whenever it lands. But a factor can only scale what is already there: a cell left
 * at **0** in a weight column stays at 0 in it however large the factor grows, so its share is capped at the
 * absolute weight of the columns it does carry a value in — 10 % of the release account's root list, where
 * every cell but two sat at 0 in a first column worth 90 % of it. When no factor lands, the solve therefore
 * falls back to adding **one common term** to every weight value of the same unpinned cells. That is what
 * lifts a cell into a column it was absent from, and because the term reaches every column it removes the
 * ceiling rather than merely raising it: after an addition the cell has a value everywhere, so every later
 * re-establishment is an ordinary factor again.
 */
object RelativePriorityDomain {

    /** Largest share a single cell may be given; 1.0 is unreachable (it would need an infinite weight). */
    private const val MAX_SHARE = 0.999_999

    /**
     * [MAX_SHARE] said as a WEIGHT: how many times its siblings' weight one cell may carry.
     *
     * A share is `w / (w + Σ siblings)`, so `MAX_SHARE` is reached at exactly this ratio — and it is the
     * bound that makes the two statements one. It exists because [setCellShare]'s bracket is grown by
     * DOUBLING until it covers the target, and the target is not always reachable: a cell whose weight lives
     * only in a column of absolute weight `0.9` can never hold more than 90 % of its list however large the
     * weight is. Asked for more, the doubling ran its full guard and the bisection returned the top of the
     * bracket, so the cell's stored weight was multiplied by up to `2^60` — and, because [setCellShare]
     * scales the weight it already has, every further impossible ask multiplied it again.
     *
     * That is not a cosmetic overflow. It reaches the scheduler through the priority percentages, and the
     * score's windows are `τᵢ = mᵢ / pᵢ` (`docs/scheduler_score.md`): on the release account one weight had
     * reached `4.99e42`, which put its sibling's absolute priority at `8.4e-44` and its window at `9e42` HOURS —
     * far past any horizon the app plans, so the compensation the requirements ask to decay with distance no
     * longer decayed at all.
     *
     * Capping the ratio caps the reachable share at [MAX_SHARE], which is what it was capped at anyway.
     */
    private const val MAX_WEIGHT_RATIO = 1e6

    /** Convergence tolerance / iteration cap of the two numeric solves (both are 1-D and monotone). */
    private const val EPSILON = 1e-12
    private const val MAX_ITERATIONS = 200

    // ----- The tree walk ------------------------------------------------------------------------

    /**
     * The share [cellId] holds **within its own sub-list**: its blended priority weight over the sum of
     * the sub-list's column weights (PRD §5). This is the factor the parent's priority is multiplied by,
     * so a chain of shares multiplied together is the sub-tree's priority contribution.
     */
    fun cellShare(state: SchedulerState, cellId: CellId, closing: Set<CellId> = TaskLoops.of(state).cells): Double {
        val cell = state.cells[cellId] ?: return 0.0
        val total = listWeightSum(state, cell, closing)
        if (total <= 0.0) return 0.0
        return SchedulerDomain.cellPriorityWeight(state, cellId, closing) / total
    }

    /**
     * Σ of the populated cells' weights in [cell]'s list, those of its category sub-list ([TaskLanes.sameGroup]). It collapses to the sum of the columns' absolute
     * weights over the columns that have a non-zero total, since each column's values sum back to its own
     * total (the same reduction [SchedulerDomain.absoluteTaskPriorities] makes).
     */
    private fun listWeightSum(state: SchedulerState, cell: org.example.project.scheduler.model.Cell, closing: Set<CellId>): Double {
        val list = state.lists[cell.parentListId] ?: return 0.0
        val absW = SchedulerDomain.columnAbsoluteWeights(list.weightColumns)
        val populated = TaskLanes.sameGroup(state, cell.id, list.cellIds.filter { it !in closing && SchedulerDomain.isPopulatedCell(state, it) })
        var sum = 0.0
        for (c in absW.indices) {
            val colSum = populated.sumOf { id ->
                state.cells[id]?.priorityWeights?.getOrElse(c) { SchedulerDomain.defaultWeightAt(c) } ?: 0.0
            }
            if (colSum > 0.0) sum += absW[c]
        }
        return sum
    }

    /** The cell holding [cellId]'s parent task, or null when [cellId] sits directly in the root list. */
    private fun parentCellOf(state: SchedulerState, cellId: CellId): CellId? {
        val cell = state.cells[cellId] ?: return null
        return state.lists[cell.parentListId]?.parentCellId
    }

    /**
     * [cellId]'s ancestor cells, outermost first (the root-list cell) down to its immediate parent.
     *
     * The PRD §2 **root cell is not one of them**: it stands for the whole tree rather than being a row
     * inside it, so counting it would prefix every scope label with `root /` and add one to every scope
     * depth. The walk stops there — exactly where it stopped when the top list had no parent cell at all.
     */
    fun ancestorCells(state: SchedulerState, cellId: CellId): List<CellId> {
        val chain = ArrayDeque<CellId>()
        var current = parentCellOf(state, cellId)
        val guard = HashSet<CellId>()
        while (current != null && SchedulerDomain.isSelectableCell(state, current) && guard.add(current)) {
            chain.addFirst(current)
            current = parentCellOf(state, current)
        }
        return chain.toList()
    }

    /**
     * The `t_r` choices of the window's drop-down for the cell that was right-clicked: **root first**
     * (which makes the window show the absolute percentage the cell already displays), then this cell's
     * ancestor tasks from the root-most one down to its closest parent.
     */
    fun relativeToOptions(state: SchedulerState, cellId: CellId): List<TaskId> {
        val result = mutableListOf(WellKnownIds.ROOT_TASK)
        for (ancestor in ancestorCells(state, cellId)) {
            val taskId = state.cells[ancestor]?.taskId ?: continue
            if (taskId == WellKnownIds.ROOT_TASK || taskId in result) continue
            result.add(taskId)
        }
        return result
    }

    /** The most paths a task is read on, against a tree standing in itself many times over. */
    private const val MOST_CHAINS = 256

    /**
     * One chain per PATH from [relativeTo] down to [taskId] (`docs/general/directed graph.md`: *"If there are several paths, it is summed"*): the
     * cells from the one sitting directly in [relativeTo]'s sub-list down to the occurrence itself. A sub-list belongs to
     * its task, so an occurrence in the sub-list of a task that stands in two places is on two paths. One outside [relativeTo]'s
     * sub-tree contributes no chain (its priority is not part of [relativeTo]'s), nor does a place that closes a loop ([TaskLoops]).
     *
     * Ordered like [SchedulerDomain.sortOccurrences] (shallowest first, then by id) so the window's rows
     * are stable across edits.
     */
    fun occurrenceChains(
        state: SchedulerState,
        taskId: TaskId,
        relativeTo: TaskId,
    ): List<List<CellId>> {
        if (taskId == relativeTo) return emptyList()
        val places = TaskLoops.placesOf(state)
        val under = HashMap<TaskId, Boolean>()
        fun isUnder(task: TaskId): Boolean = task != WellKnownIds.ROOT_TASK && under.getOrElse(task) {
            places[task].orEmpty().any { cell -> SchedulerDomain.parentTaskId(state, cell).let { it == relativeTo || it != null && isUnder(it) } }.also { under[task] = it }
        }
        val chains = ArrayList<List<CellId>>()
        fun up(cell: CellId, below: List<CellId>) {
            val parent = SchedulerDomain.parentTaskId(state, cell) ?: return
            val chain = listOf(cell) + below
            if (parent == relativeTo) chains += chain
            else if (isUnder(parent)) for (place in SchedulerDomain.sortOccurrences(state, places[parent].orEmpty())) if (chains.size < MOST_CHAINS) up(place, chain)
        }
        for (occurrence in SchedulerDomain.sortOccurrences(state, places[taskId].orEmpty())) if (chains.size < MOST_CHAINS) up(occurrence, emptyList())
        return chains
    }

    /** The first stable path from [listId]'s parent task to an optional [taskId] row. */
    fun optionalTaskPath(state: SchedulerState, listId: CellListId, taskId: TaskId): List<CellId> {
        val parentTask = SchedulerDomain.parentTaskIdOfList(state, listId) ?: return emptyList()
        return occurrenceChains(state, taskId, parentTask).minWithOrNull(
            compareBy<List<CellId>> { it.size }.thenBy { it.joinToString("/") { cell -> cell.value } },
        ).orEmpty()
    }

    /** Scale one weight column along an optional task's path, except cells pinned for that task and parent. */
    fun scaleOptionalTaskPath(
        state: SchedulerState,
        listId: CellListId,
        taskId: TaskId,
        column: Int,
        factor: Double,
        pinnedCells: Set<CellId> = emptySet(),
    ): SchedulerState {
        if (column < 0 || !factor.isFinite() || factor < 0.0) return state
        val list = state.lists[listId] ?: return state
        val path = optionalTaskPath(state, listId, taskId)
        val parentTask = SchedulerDomain.parentTaskIdOfList(state, listId) ?: return state
        val pinned = state.relativePriorityPins[RelativePriorityPinKey(taskId, parentTask)].orEmpty()
        val cells = state.cells.toMutableMap()
        for (cellId in path) {
            if (cellId in pinned || cellId in pinnedCells) continue
            val cell = cells[cellId] ?: continue
            val weights = cell.priorityWeights.toMutableList()
            while (weights.size <= column) weights += SchedulerDomain.defaultWeightAt(weights.size)
            weights[column] *= factor
            cells[cellId] = cell.copy(priorityWeights = weights)
        }
        if (taskId !in list.optionalTaskIds) return state.copy(cells = cells)
        val current = list.optionalTaskValues[taskId].orEmpty().toMutableList()
        while (current.size <= column) current += SchedulerDomain.defaultWeightAt(current.size)
        current[column] = current[column] * factor
        val lists = state.lists + (listId to list.copy(optionalTaskValues = list.optionalTaskValues + (taskId to current)))
        return state.copy(cells = cells, lists = lists)
    }

    /**
     * The priority of [taskId] relative to [relativeTo], as a fraction in `[0,1]`. With
     * `relativeTo == MAIN` this is the task's absolute priority percentage (PRD §5).
     */
    fun relativePriority(state: SchedulerState, taskId: TaskId, relativeTo: TaskId): Double =
        occurrenceChains(state, taskId, relativeTo).sumOf { chain -> chainProduct(state, chain) }

    /** The combined share a set of chains holds of their common ancestor: `Σ chains Π cells`. */
    fun chainsProduct(state: SchedulerState, chains: List<List<CellId>>, closing: Set<CellId> = TaskLoops.of(state).cells): Double =
        chains.sumOf { chain -> chainProduct(state, chain, closing) }

    private fun chainProduct(state: SchedulerState, chain: List<CellId>, closing: Set<CellId> = TaskLoops.of(state).cells): Double {
        var product = 1.0
        for (cellId in chain) product *= cellShare(state, cellId, closing)
        return product
    }

    // ----- Editing ------------------------------------------------------------------------------

    /**
     * Set the priority of [taskId] relative to [relativeTo] to [target] (a fraction in `[0,1]`), by
     * scaling the percentage of every cell of every occurrence chain by one common factor — except the
     * cells in [pinned], which keep theirs. Returns the state unchanged when nothing can move (no chain,
     * every cell pinned) or when the target is already met.
     *
     * Two cells of one sub-list can both sit on chains (two occurrences under two siblings), and then one
     * common factor is arithmetically impossible — the shares of one list sum to 1, so they cannot all grow.
     * The solve stays well defined there because it targets the achieved priority: the requested shares are
     * approached as closely as the list allows and the factor is chosen so the total still lands on [target].
     *
     * The factor is solved against the **achieved** priority rather than against `Σ f^k · product`,
     * because not every cell can actually take the share the formula asks of it: an only child holds 100%
     * of its parent whatever its weight, and no cell can reach exactly 100%. Measuring the scaled tree
     * keeps the solve exact where the cells can move and best-effort where they cannot, instead of
     * silently landing somewhere else.
     */
    fun setRelativePriority(
        state: SchedulerState,
        taskId: TaskId,
        relativeTo: TaskId,
        target: Double,
        pinned: Set<CellId>,
    ): SchedulerState = setChainsShare(state, occurrenceChains(state, taskId, relativeTo), target, pinned)

    /**
     * The solve above, over **any** set of chains rather than one task's occurrences: give the chains
     * `[chains]` — each a list of cells running from just under some common ancestor down to the cell whose
     * whole sub-tree is being measured — a combined share of [target] of that ancestor, by scaling every cell
     * on them by one common factor (except those in [pinned], which hold their percentage).
     *
     * A chain's contribution is the product of its cells' shares, so the combined share is
     * `Σ chains Π cells`, and scaling weights never changes which cells are on a chain — which is why the
     * chains can be measured once, here, instead of re-derived per bisection step.
     *
     * PRD §5's relative-priority window is one caller; the other is a **category rule**
     * ([org.example.project.scheduler.domain.CategoryRules]), whose chains end at the top-most cells under
     * the scope that carry the category. The two ask exactly the same question of the tree — *this much of
     * that sub-tree, and the rest shared out as it was* — so they must not be two solves.
     */
    fun setChainsShare(
        state: SchedulerState,
        chains: List<List<CellId>>,
        target: Double,
        pinned: Set<CellId> = emptySet(),
    ): SchedulerState {
        if (chains.isEmpty()) return state
        val onChains = chains.flatten().distinct()
        if (onChains.none { it !in pinned }) return state
        // Weights alone move below, and no weight closes a loop: read once, not at each step of the solve.
        val closing = TaskLoops.of(state).cells
        val scaled = scaleChainsShare(state, chains, onChains, target, pinned, closing)
        val scaledMiss = abs(chainsProduct(scaled, chains, closing) - target)
        if (scaledMiss <= EPSILON) return scaled
        // No factor lands. Add instead — and keep whichever of the two got closer, so the fallback can only
        // ever improve on the factor and never undo it.
        val shifted = shiftChainsShare(state, chains, onChains, target, pinned, closing)
        return if (abs(chainsProduct(shifted, chains, closing) - target) < scaledMiss) shifted else scaled
    }

    /**
     * Stage one: one common **factor** over the percentages of the unpinned cells on [chains], the rest of
     * each sub-list keeping its own proportions. This is the whole of "they all equally change", and it is
     * what the app does whenever it can — it is the only move that leaves every ratio the user set intact.
     */
    private fun scaleChainsShare(
        state: SchedulerState,
        chains: List<List<CellId>>,
        onChains: List<CellId>,
        target: Double,
        pinned: Set<CellId>,
        closing: Set<CellId>,
    ): SchedulerState {
        // A cell shared by two chains is scaled once; a cell with no share at all cannot be scaled into one
        // — that cell is exactly what [shiftChainsShare] exists for.
        val scalable = onChains.filter { cellShare(state, it, closing) > 0.0 }
        val movable = scalable.filter { it !in pinned }
        if (movable.isEmpty()) return state
        // Grouped by sub-list: the cells of one list share a denominator, so they are solved together (a
        // chain never holds two cells of one list, but two chains may). A **pinned** cell of such a list is
        // solved too, with its CURRENT share as the target: holding a percentage while a sibling grows is
        // not "leave the weight alone", it is "raise the weight enough to keep the share".
        val byList = scalable
            .groupBy { state.cells[it]!!.parentListId }
            .filterValues { cellIds -> cellIds.any { it in movable } }

        fun scaled(factor: Double): SchedulerState {
            var result = state
            for ((listId, cellIds) in byList) {
                val targets = cellIds.associateWith {
                    val share = cellShare(state, it, closing)
                    if (it in pinned) share else (share * factor).coerceIn(0.0, MAX_SHARE)
                }
                result = setListShares(result, listId, targets, closing)
            }
            return result
        }

        fun valueAt(factor: Double): Double = chainsProduct(scaled(factor), chains, closing)

        if (abs(valueAt(1.0) - target) <= EPSILON) return state
        // Bracket the factor: 0 shrinks every movable cell as far as it goes, and the ceiling is grown
        // until it covers the target (a share tends to its column's own ceiling, not to 1).
        var hi = 1.0
        var guard = 0
        while (valueAt(hi) < target && guard++ < 40) hi *= 2.0
        val factor = solveMonotone(lo = 0.0, hi = hi, target = target, f = ::valueAt)
        if (factor == 1.0) return state
        return scaled(factor)
    }

    /**
     * Stage two: one common **term added** to every weight value of the unpinned cells on [chains], never
     * below 0 — the move that is available when no factor is.
     *
     * A factor multiplies, so a **0** stays a 0: a cell absent from a weight column can never be scaled
     * into it, and its share is therefore capped at the absolute weight of the columns it does have a value
     * in. That cap is not a fact about what the user asked for, only about how the cell happens to be
     * written down, so a rule it puts out of reach is refused for no reason the user can act on. Adding
     * reaches the columns the cell is missing from and lifts the cap: as the term grows, the cell's value
     * dominates every column's total, so its share tends to the whole of its sub-list.
     *
     * It moves the same cells the factor does and reads a **pin** the same way — "hold this percentage",
     * not "leave this weight alone" — so a pinned link sharing a sub-list with a moving one is re-solved
     * onto the percentage it had, exactly as [scaleChainsShare] does.
     *
     * The term is monotone in the achieved share (each `(v + d) / (Σ + d)` is non-decreasing in `d`, since
     * a column's total always includes the cell's own value), so the same bisection answers it — bounded by
     * [maxShiftFor] for the same reason [maxScaleFor] bounds the factor.
     */
    private fun shiftChainsShare(
        state: SchedulerState,
        chains: List<List<CellId>>,
        onChains: List<CellId>,
        target: Double,
        pinned: Set<CellId>,
        closing: Set<CellId>,
    ): SchedulerState {
        val movable = onChains.filter { it !in pinned && state.cells[it] != null }
        if (movable.isEmpty()) return state
        // A cell's weight row is read with [SchedulerDomain.defaultWeightAt] past its end, so it is widened
        // to the list's columns FIRST: the term has to reach the columns the row does not spell out, which
        // are the very ones a cell can be missing from.
        val rows = movable.associateWith { cellId ->
            val cell = state.cells[cellId]!!
            val columns = state.lists[cell.parentListId]?.weightColumns?.size ?: 0
            (0 until maxOf(columns, cell.priorityWeights.size)).map { c ->
                cell.priorityWeights.getOrElse(c) { SchedulerDomain.defaultWeightAt(c) }
            }
        }
        val movedLists = movable.mapNotNull { state.cells[it]?.parentListId }.toSet()
        val heldByList = onChains
            .filter { it in pinned && state.cells[it]?.parentListId in movedLists }
            .groupBy { state.cells[it]!!.parentListId }

        fun shifted(delta: Double): SchedulerState {
            var result = state.copy(
                cells = state.cells + rows.mapValues { (cellId, row) ->
                    state.cells[cellId]!!.copy(
                        priorityWeights = row.map { (it + delta).coerceAtLeast(0.0) },
                    )
                },
            )
            for ((listId, held) in heldByList) {
                result = setListShares(result, listId, held.associateWith { cellShare(state, it, closing) }, closing)
            }
            return result
        }

        fun valueAt(delta: Double): Double = chainsProduct(shifted(delta), chains, closing)

        if (abs(valueAt(0.0) - target) <= EPSILON) return state
        val delta =
            if (valueAt(0.0) < target) {
                val ceiling = maxShiftFor(state, movable)
                var hi = 1.0
                var guard = 0
                while (hi < ceiling && valueAt(hi) < target && guard++ < 60) hi *= 2.0
                solveMonotone(lo = 0.0, hi = hi.coerceAtMost(ceiling), target = target, f = ::valueAt)
            } else {
                // Take one step further down than the largest value on the chains and every one of them is
                // clamped to 0, so nothing below that can move: it is the whole of the downward bracket.
                solveMonotone(
                    lo = -(rows.values.maxOf { row -> row.maxOrNull() ?: 0.0 } + 1.0),
                    hi = 0.0,
                    target = target,
                    f = ::valueAt,
                )
            }
        if (delta == 0.0) return state
        return shifted(delta)
    }

    /**
     * The largest term [shiftChainsShare] may add: the one leaving a moved cell carrying
     * [MAX_WEIGHT_RATIO] times the largest weight it competes with. [maxScaleFor]'s bound and [maxScaleFor]'s
     * reason — an unreachable target must not leave the bisection returning the top of a bracket that was
     * doubled sixty times, because that weight reaches the score's `mᵢ / pᵢ` windows.
     */
    private fun maxShiftFor(state: SchedulerState, cells: List<CellId>): Double {
        var rivals = 1.0
        for (cellId in cells) {
            val cell = state.cells[cellId] ?: continue
            val list = state.lists[cell.parentListId] ?: continue
            for (id in list.cellIds) {
                if (id == cellId || !SchedulerDomain.isPopulatedCell(state, id)) continue
                state.cells[id]?.priorityWeights?.forEach { rivals = maxOf(rivals, it) }
            }
        }
        return MAX_WEIGHT_RATIO * rivals
    }

    /**
     * Give each cell of [targets] the share it maps to within [listId], leaving the list's other cells'
     * weights untouched. A cell's share is monotone in its own weight but the cells of one list share a
     * denominator, so the cells are solved one at a time and the pass is repeated until it settles.
     */
    private fun setListShares(
        state: SchedulerState,
        listId: CellListId,
        targets: Map<CellId, Double>,
        closing: Set<CellId>,
    ): SchedulerState {
        var result = state
        repeat(MAX_ITERATIONS) {
            var worst = 0.0
            for ((cellId, target) in targets) {
                val before = cellShare(result, cellId, closing)
                result = setCellShare(result, cellId, target, closing)
                val after = cellShare(result, cellId, closing)
                // A cell that cannot move at all (all-zero weights) must not keep the loop spinning.
                if (after != before || abs(after - target) <= EPSILON) {
                    worst = maxOf(worst, abs(after - target))
                }
            }
            if (worst <= EPSILON) return result
        }
        return result
    }

    /** Scale [cellId]'s weight vector so its share of its sub-list becomes [target] (siblings fixed). */
    private fun setCellShare(state: SchedulerState, cellId: CellId, target: Double, closing: Set<CellId>): SchedulerState {
        val cell = state.cells[cellId] ?: return state
        if (cell.priorityWeights.all { it <= 0.0 }) return state

        fun shareWith(scale: Double): Double {
            val scaled = cell.copy(priorityWeights = cell.priorityWeights.map { it * scale })
            return cellShare(state.copy(cells = state.cells + (cellId to scaled)), cellId, closing)
        }

        // Grow the bracket until it covers the target (the share tends to its column ceiling, not to 1) —
        // but never past [MAX_WEIGHT_RATIO], or an UNREACHABLE target leaves the bisection returning the top
        // of a bracket it doubled sixty times. See [MAX_WEIGHT_RATIO].
        val ceiling = maxScaleFor(state, cellId)
        var hi = 1.0
        var guard = 0
        while (hi < ceiling && shareWith(hi) < target && guard++ < 60) hi *= 2.0
        hi = hi.coerceAtMost(ceiling)
        val scale = solveMonotone(lo = 0.0, hi = hi, target = target, f = ::shareWith)
        val scaled = cell.copy(priorityWeights = cell.priorityWeights.map { it * scale })
        return state.copy(cells = state.cells + (cellId to scaled))
    }

    /**
     * The largest factor [setCellShare] may scale a cell's weight vector by: the one that leaves it carrying
     * [MAX_WEIGHT_RATIO] times its siblings in every column it has a weight in.
     *
     * A cell alone in its list already holds the whole of it, so nothing is gained by growing its weight and
     * the ceiling is 1. A cell whose weights are all zero never reaches here ([setCellShare] returns first).
     */
    private fun maxScaleFor(state: SchedulerState, cellId: CellId): Double {
        val cell = state.cells[cellId] ?: return 1.0
        val list = state.lists[cell.parentListId] ?: return 1.0
        val siblings = list.cellIds.filter { it != cellId && SchedulerDomain.isPopulatedCell(state, it) }
        var ceiling = Double.MAX_VALUE
        for (column in cell.priorityWeights.indices) {
            val own = cell.priorityWeights[column]
            if (own <= 0.0) continue
            val rivals =
                siblings.sumOf { id ->
                    state.cells[id]?.priorityWeights?.getOrElse(column) {
                        SchedulerDomain.defaultWeightAt(column)
                    } ?: 0.0
                }
            if (rivals <= 0.0) continue
            ceiling = minOf(ceiling, MAX_WEIGHT_RATIO * rivals / own)
        }
        return if (ceiling == Double.MAX_VALUE) 1.0 else ceiling.coerceAtLeast(1.0)
    }

    /** Bisection on a non-decreasing [f] over `[lo, hi]`; returns the argument whose value is [target]. */
    private fun solveMonotone(lo: Double, hi: Double, target: Double, f: (Double) -> Double): Double {
        var low = lo
        var high = hi
        if (f(low) >= target) return low
        if (f(high) <= target) return high
        repeat(MAX_ITERATIONS) {
            val mid = (low + high) / 2.0
            if (mid == low || mid == high) return mid
            if (f(mid) < target) low = mid else high = mid
        }
        return (low + high) / 2.0
    }
}
