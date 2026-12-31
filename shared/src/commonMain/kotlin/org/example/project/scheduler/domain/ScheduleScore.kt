package org.example.project.scheduler.domain

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import org.example.project.scheduler.model.TaskId

/**
 * `docs/scheduler_score.md` — **the score, as code.**
 *
 * The requirements ask for "the best possible score for the two optimization criteria"; that section defines the
 * score, and this class is its one evaluator. The optimizer ([ScheduleOptimizer]) never scores a continuation any
 * other way, so what it minimizes and what the definition says cannot drift apart.
 *
 * ### What it is built from
 * - [tasks]: the rule state `R(x)` applied at the now-line, in the tie-break order (higher priority, then title).
 * - [blocks]: the pre-placed tasks (a `null` task is a block owned by nobody).
 * - [windows]: the restrictive periods, each carrying every task's multiplier. They may overlap: overlapping
 *   periods multiply.
 * - `[fromMillis, toMillis)`: the stretch of wall time the model describes. The environment of the last stretch
 *   continues forever past [toMillis] as far as the compensation is concerned.
 *
 * ### The schedulable clock
 * Every duration in the score is measured on the schedulable clock `u` — time at which at least one task may run.
 * The wall timeline is cut at every edge into segments; the schedulable ones are merged, across the stretches
 * nobody may run in, into **pieces** of constant environment on the `u` axis. A 20-second period between two
 * identical stretches is therefore invisible to the score, which is the definition's own reading of "a stretch
 * where no task may run does not interrupt a panel".
 *
 * ### Units
 * Millis throughout. The lag is a duration (millis), criterion 1 integrates its square over `u` (millis³), and a
 * shortfall of `s` on task `i` costs `τ_i·s·(2M_i + s)` (millis³) — the common unit the definition states.
 */
class ScoreModel(
    val tasks: List<PlanTask>,
    blocks: List<PlanBlock>,
    windows: List<PlanWindow>,
    val fromMillis: Long,
    val toMillis: Long,
    /**
     * `docs/scheduler_score.md` § *The score*: the **balance** `w` of `J = J_1 + w·J_2` — how much a panel short of
     * its minimum execution time weighs against a lag (`SchedulerState.minimumTimeWeight`; 1 is the common unit the
     * definition derives, 0 follows the percentages alone).
     */
    val minimumWeight: Double = 1.0,
    /**
     * `docs/scheduler_score.md` § *Quantities by a date*: the totals of presence the plan must keep ([PlanQuantity]).
     * A **constraint of the search**: where one's slack is spent, only its tasks may be chosen ([choicesAt] of a cursor),
     * and another task's run never spends more than its slack ([runLimit] of a cursor) — so every continuation the
     * search, the improver, a seed or a solver offers keeps it wherever it can be kept. Its target is raised to what is
     * missing over the time left ([initQuantities]), so the score spreads it instead of leaving it to the end.
     */
    val quantities: List<PlanQuantity> = emptyList(),
    /**
     * The tier of criterion 2, counted from criterion 1's (`goals: MinimumTimes ≫ PresenceRatios` is 1, the default
     * `(PresenceRatios, MinimumTimes)` 0): [tierCount].
     */
    val minimumTierOffset: Int = 0,
    /**
     * `docs/scheduler/scheduler requirements.md` § *expected result from a specific example*: the **presence ratio target
     * evolution** — the priorities along the timeline, when they change over it (null: [tasks]' own everywhere). Each
     * piece's target is read from the priorities where it lies, so criterion 1 matches every window against the target
     * integrated over it ([integrateWindows]).
     */
    val evolution: Evolution? = null,
    /**
     * Who is where nobody is scheduled ([InTheBreaks]): a stretch off the schedulable clock, which every window over it counts all the
     * same. Each task's error jumps there by what it has of the stretch less its share of it.
     */
    given: List<PlanBlock> = emptyList(),
    /** § *Goals over any window* ([WindowGoals]): a constraint of the search like [quantities], kept wherever it can be. */
    val windowGoals: List<PlanWindowGoal> = emptyList(),
) {
    /**
     * The priorities along the wall timeline: [at] is right-continuous and changes only at [edges] (a moving stretch is
     * sampled into steps there); a task [at] does not name has priority 0.
     */
    class Evolution(val edges: List<Long>, val at: (Long) -> Map<TaskId, Double>)

    val n: Int = tasks.size
    val indexOf: Map<TaskId, Int> = tasks.withIndex().associate { (i, t) -> t.id to i }

    /** `P_i`. */
    val priority: DoubleArray = DoubleArray(n) { tasks[it].priority.coerceAtLeast(0.0) }

    /** `π_i = P_i / Σ P_j`, uniform when every priority is 0. */
    val share: DoubleArray

    /** `M_i`, millis. */
    val minimum: DoubleArray = DoubleArray(n) { tasks[it].minimumMillis.coerceAtLeast(0L).toDouble() }

    /**
     * `docs/scheduler_score.md` § *Criterion 1*: **each task's lag is counted in its own unit** — `w_i = (1 min /
     * max(π_i·m_i, 1 min))²` with `m_i` its [memory] (2026-11-18), on both criteria; until then `max(M_i, 1 min)`, the same
     * unit while the memory was `τ_i` (`π_i τ_i = M_i`). A lag of one minimum then costs the same for
     * every task, so a task under-served by a FRACTION of its share costs that fraction squared whatever its minimum
     * is: the percentages are matched for each task, not for the tasks with the longest minimums (counted in bare
     * minutes, a lag of a 5-minute task weighed 81 times less than a 45-minute task's, and the plan under-served the
     * short ones by a quarter to a half and left hours to nobody — the simulations, 2026-10-06).
     */
    val lagWeight: DoubleArray

    /**
     * `docs/scheduler_score.md` § *Sets of tasks*: for each task, the tasks its time also counts for ([PlanTask.credits])
     * and the rate it counts at, by index.
     */
    private val creditTargets: Array<IntArray> =
        Array(n) { i -> tasks[i].credits.keys.mapNotNull { indexOf[it] }.filter { it != i }.toIntArray() }
    private val creditRates: Array<DoubleArray> =
        Array(n) { i -> creditTargets[i].map { j -> tasks[i].credits.getValue(tasks[j].id).coerceIn(0.0, 1.0) }.toDoubleArray() }

    /**
     * Whether task `i`'s own lag is in criterion 1. Not for a task with no priority of its own that holds a set of
     * tasks: it has no target, and is worth time only through what it fulfils (§ *Sets of tasks*).
     */
    private val scored: BooleanArray = BooleanArray(n) { i -> priority[i] > 0.0 || creditTargets[i].isEmpty() }

    /**
     * `docs/scheduler_score.md` § *The user's goals* ([UserGoals]), `docs/scheduler/`: *"goals: G₁ ≫ G₂ means G₂ is only
     * a tie-breaker of G₁"*. **The score is a list of tiers compared in order** ([Scores.better]): a later tier decides
     * only between continuations the earlier ones tie. [tierCount] of them; [presenceTier] holds criterion 1 (and the
     * goals said with it), [minimumTier] criterion 2. One tier, the presence's, when the user's rules say no goals: the
     * score is the one it always was.
     */
    val tierCount: Int
    val presenceTier: Int
    val minimumTier: Int

    /**
     * The tier of a goal of the user's on task `i` (-1: none). Its lag is a second one of the task's, in the cursor's slot
     * `n + i`: its presence against a target of 0, or with [goalMaximize] its absence against 1 wherever it may run —
     * criterion 1's closed form, unit, memory and discount. Never negative, so every lower bound of the score stays one.
     */
    private val goalTierOf: IntArray
    private val goalMaximize: BooleanArray = BooleanArray(n) { tasks[it].goalMaximize }

    init {
        // Tiers by their offset from the percentages' (higher first): the goals' own, the minimum times', and 0.
        val offsets = (tasks.mapNotNull { it.goalTier } + minimumTierOffset + 0).distinct().sortedDescending()
        tierCount = offsets.size
        presenceTier = offsets.indexOf(0)
        minimumTier = offsets.indexOf(minimumTierOffset)
        goalTierOf = IntArray(n) { i -> tasks[i].goalTier?.let { offsets.indexOf(it) } ?: -1 }
    }

    /** The cursor's goal slots: `n` where a goal is, none where none is — an account without goals carries nothing more. */
    private val goalSlots: Int = if (goalTierOf.any { it >= 0 }) n else 0

    /** Adds [v] to tier [t] of [cursor]: the presence's is [ScoreCursor.cost], the others [ScoreCursor.tiers]. */
    private fun charge(cursor: ScoreCursor, t: Int, v: Double) {
        if (t == presenceTier || cursor.tiers.isEmpty()) cursor.cost += v else cursor.tiers[t] += v
    }

    /** [cursor]'s score, tier by tier ([Scores]). */
    fun scoreOf(cursor: ScoreCursor): DoubleArray =
        (if (tierCount == 1) doubleArrayOf(cursor.cost) else cursor.tiers.copyOf().also { it[presenceTier] = cursor.cost })
            .also { if (gCount > 0) it[0] += LATE_COST * (cursor.late + overdue(cursor)) }

    /** By how much the stretches asked for by now and not there yet are late. */
    private fun overdue(cursor: ScoreCursor): Double {
        if (cursor.gBegun.size < gCount) return 0.0
        var late = 0.0
        for (k in 0 until gCount) {
            val due = dueOf(k, cursor.gEnds)
            val began = cursor.gBegun[k]
            if (due != NONE) late += ((if (began.isNaN() || whole(k, cursor)) cursor.u else began) - due).coerceAtLeast(0.0)
        }
        return late
    }

    /** [scoreOf] with [presenceLowerBound] added to the presence's tier: a lower bound of every completion, tier by tier. */
    fun scoreWith(cursor: ScoreCursor, presenceLowerBound: Double): DoubleArray =
        scoreOf(cursor).also { it[presenceTier] += presenceLowerBound }
    // --- § *Quantities by a date*: set by [initQuantities], once the pieces are cut.
    /** How many quantities the plan keeps. */
    val qCount: Int = quantities.size

    // --- § *Goals over any window*: set by [initWindowGoals], once the pieces are cut.
    private val gCount: Int = windowGoals.size
    private val gMember: Array<BooleanArray> = Array(gCount) { k -> BooleanArray(n) { i -> tasks[i].id in windowGoals[k].members } }
    private val gAsks: Array<BooleanArray> = Array(gCount) { k -> BooleanArray(n) { i -> windowGoals[k].from?.let { tasks[i].id in it } ?: true } }
    private val gLength: DoubleArray = DoubleArray(gCount) { windowGoals[it].lengthMillis.toDouble() }

    /** Stretches of goal `k` are laid no closer than half as far apart as they would be evenly. */
    private val gApart: DoubleArray = DoubleArray(gCount) { k ->
        windowGoals[k].let { WindowGoals.evenlyApart(it.withinMillis, it.times, it.lengthMillis) } / 2.0
    }

    /**
     * Where goal `k` is counted from on the schedulable clock, and since when the line is in one of its stretches. From [gAt]`[k]` on, the end
     * there of the oldest window that still asks for 1, 2… [PlanWindowGoal.times] of them ([NONE]: none does).
     */
    private val gFromU = DoubleArray(gCount)
    private val gAt = IntArray(gCount + 1).also { for (k in 0 until gCount) it[k + 1] = it[k] + windowGoals[k].times }
    private val gEnds = DoubleArray(gAt[gCount]) { NONE }
    private val gBegun = DoubleArray(gCount) { Double.NaN }

    /** Where a whole stretch of goal `k` may begin: [from, to] pairs in order; and the pieces its tasks may run in. */
    private var gStarts: Array<DoubleArray> = emptyArray()
    private var gAvail: Array<BooleanArray> = emptyArray()

    /** Where a pause ends a stretch ([WindowGoals.SAME_STRETCH_MILLIS]), on the schedulable clock; the long gaps' ([WindowGoals.LONG_GAP_MILLIS]) wall start and length. */
    private var cutU = DoubleArray(0)
    private var gapStart = LongArray(0)
    private var gapLength = LongArray(0)

    /** Whether the search has a constraint to keep: a cursor is then asked, not the clock alone. */
    val constrained: Boolean get() = qCount > 0 || gCount > 0
    /** Whether task `i` is one of quantity `k`'s. */
    private val qMember: Array<BooleanArray> =
        Array(qCount) { k -> BooleanArray(n) { i -> tasks[i].id in quantities[k].members } }
    /** Where each quantity is counted on the schedulable clock: from `max(a, countFrom)` to `b`. */
    private val qFromU = DoubleArray(qCount)
    private val qToU = DoubleArray(qCount)
    /** The wall time of `[a, b]` past the model's end: counted as available, the next plan's to keep. */
    private val qBeyond = DoubleArray(qCount)
    private val qMost = DoubleArray(qCount)

    /**
     * `docs/scheduler/scheduler requirements.md`: *"A set of rules that is impossible to satisfy is refused."* The most
     * quantity [k] can have: what was served, its own pre-placed blocks, and every piece ahead where one of its tasks
     * may run (not barred by a period, not another task's block) — wall time past the model's end.
     */
    fun quantityMost(k: Int): Double = qMost[k]
    /** `∫` of quantity `k`'s availability up to each piece's start: where one of its tasks may run. */
    private var qAvail: Array<DoubleArray> = emptyArray()

    /** The tasks a run of [i] also serves (§ *Sets of tasks*) — empty for [IDLE] and for a task with no set. */
    fun creditTargetsOf(i: Int): IntArray = if (i >= 0) creditTargets[i] else IntArray(0)

    /** The rate a run of [source] serves [target] at (§ *Sets of tasks*), or 0 when it does not. */
    fun creditRate(source: Int, target: Int): Double {
        if (source < 0) return 0.0
        val k = creditTargets[source].indexOf(target)
        return if (k < 0) 0.0 else creditRates[source][k]
    }

    /**
     * § *Sets of tasks*: whether running task `x` alone keeps EVERY task at its share — its set holds each one that has a
     * share, at a rate no lower than it. Such a run takes time from nobody, so its credit stops at each task's share
     * (the user's rule: *"a task whose set holds every schedulable task at 100%"* is the best schedule). Any other run takes
     * time from the tasks it does not serve, so what it gives past a share is a surplus like the task's own.
     */
    private val servesEverybody: BooleanArray by lazy {
        BooleanArray(n) { x ->
            creditTargets[x].isNotEmpty() && (0 until n).all { j -> j == x || !scored[j] || share[j] <= 0.0 || creditRate(x, j) >= share[j] - 1e-12 }
        }
    }

    /** Whether a run of [source] serves the tasks of its set only up to their share ([servesEverybody]). */
    fun creditStopsAtShare(source: Int): Boolean = source >= 0 && servesEverybody[source]

    /** Whether any task holds a set: where none does, every task's lag is a function of its own service alone. */
    val hasCredits: Boolean = creditTargets.any { it.isNotEmpty() }

    /** `τ_i = max(M_i, 1 min) / π_i` — task `i`'s smallest window; `Θ` for a task with no share. */
    val tau: DoubleArray

    /**
     * `Θ = max τ_i` over the ORDINARY tasks with a share (`docs/scheduler_score.md` § *Notation*, rare tasks) — the
     * discount horizon of every ordinary task, and the window the repetition is looked for in.
     */
    val theta: Double

    /**
     * `Θ_i`, task `i`'s own discount horizon (§ *Notation*, *(2026-11-07)*): [theta] for an ordinary task, its own `τ_i`
     * for a RARE one (`τ_i >` [RARE_AFTER_MILLIS]: a panel every few weeks or years, which a discount over the ordinary
     * tasks' `Θ` would weigh as nothing).
     */
    val discount: DoubleArray

    /**
     * `λ_i`, task `i`'s compensation length (§ *The target share*, *(2026-11-07)*): `λ + 3(τ_i − λ)⁺`, `λ` being
     * [COMPENSATION_LENGTH_MILLIS]. A task recurring at least every `λ` keeps `λ`; one recurring less often is repaid over
     * about three of its own periods instead of forgetting a blockage long before its next panel.
     */
    val compLength: DoubleArray

    /**
     * `docs/scheduler_score.md` § *Criterion 1* *(2026-11-18)*: **how long a lag is remembered** — the same
     * [COMPENSATION_LENGTH_MILLIS] for every ordinary task, a rare task's own `τ_i` past it: `max(λ, τ_i)`. It was `τ_i`
     * for every task: a task due every forty minutes then forgot a deficit within the hour while one due every two days
     * remembered its own for days, so the search neglected the first to keep the second — below the instant schedule's
     * own division (`docs/invariants/scheduler.md` § *Simulations*). Remembered alike, no task is cheaper to neglect.
     */
    val memory: DoubleArray

    // --- wall segments -------------------------------------------------------------------------------
    private val wallStart: LongArray
    private val wallEnd: LongArray
    private val wallU0: DoubleArray
    private val wallSchedulable: BooleanArray
    private val wallFixed: IntArray

    // --- pieces on the schedulable clock ------------------------------------------------------------
    /** Number of pieces. */
    val pieceCount: Int
    val pieceUStart: DoubleArray
    val pieceULen: DoubleArray
    /** `μ_i` per piece: may task `i` RUN there, and how fast. */
    val pieceMult: Array<DoubleArray>
    /**
     * `ν_i` per piece: how much task `i` is WANTED there — `docs/scheduler_score.md` § *Sets of tasks*, user rule
     * 2026-11-22: *"Task A can have resilience 0 somewhere but a task that represents task A can have a not null
     * resilience there."* `ν_i = max(μ_i, max_X p_{X,i}·μ_X)` over the tasks `X` whose set holds `i` at `p_{X,i}`: a
     * period that refuses `i` still asks for `i` where something that serves `i` may run, so that thing's credit there
     * fills a real need instead of being thrown away. Only the target share and its compensation read it; whether `i`
     * itself may run there is still [pieceMult].
     *
     * **Under a pre-placed task it is what the periods there say, as anywhere else**: the block decides who runs, not what the
     * targets are, so its time counts towards its task's share like any other (`HeldBlockBestScheduleTest`). Read as wanted
     * by its owner alone, an hour placed by hand counted for nothing, and the task was given its share again beside it.
     */
    private val pieceNeed: Array<DoubleArray>
    /** The pre-placed task a piece belongs to, or -1 when the scheduler decides it. */
    val pieceFixed: IntArray
    /** Who may run in each piece ([candidatesAt]): asked at every step of every trial, so read off the piece once. */
    private val pieceMay: Array<List<Int>>
    /** `q_i` per piece. */
    private val pieceShare: Array<DoubleArray>
    /** Compensation coefficients: `c_i(v) = A·e^(−v/λ) + B·e^(−(len−v)/λ)` inside the piece. */
    private val compA: Array<DoubleArray>
    private val compB: Array<DoubleArray>
    private val pieceHasComp: BooleanArray
    /** What each task's error jumps by where a piece begins ([given]); null where nobody is given anything. */
    private val pieceJump: Array<DoubleArray?>?

    /** Total schedulable time the model describes. */
    val uEnd: Double

    init {
        share = sharesOf(tasks)
        val windowOf = windowsOf(tasks)
        theta = thetaOf(windowOf)
        tau = DoubleArray(n) { i -> if (windowOf[i].isNaN()) theta else windowOf[i] }
        discount = DoubleArray(n) { i -> if (!windowOf[i].isNaN() && windowOf[i] > RARE_AFTER_MILLIS) windowOf[i] else theta }
        compLength = DoubleArray(n) { i -> compensationLength(if (windowOf[i].isNaN()) 0.0 else windowOf[i]) }
        memory = DoubleArray(n) { i -> maxOf(COMPENSATION_LENGTH_MILLIS, tau[i]) }
        // The lag's unit is the lag its task settles at when served a whole share under its target over its [memory]:
        // `π_i·max(λ, τ_i)`, so a relative miss δ costs δ² for every task. With `τ_i` as the memory it was `M_i`, the task's
        // own minimum (`π_i τ_i = M_i`): that unit is this one's case, and stays a rare task's.
        lagWeight = DoubleArray(n) { i ->
            val unit =
                if (share[i] > 0.0 && !windowOf[i].isNaN()) maxOf(share[i] * memory[i], MIN_WINDOW_MILLIS)
                else maxOf(minimum[i], MIN_WINDOW_MILLIS)
            (MIN_WINDOW_MILLIS / unit).let { w -> w * w }
        }

        // --- cut the wall timeline at every edge
        val edgeSet = HashSet<Long>()
        edgeSet += fromMillis
        edgeSet += toMillis
        for (q in quantities) for (e in longArrayOf(q.fromMillis, q.countFromMillis, q.toMillis)) if (e in fromMillis..toMillis) edgeSet += e
        for (b in blocks) {
            if (b.startMillis in fromMillis..toMillis) edgeSet += b.startMillis
            if (b.endMillis in fromMillis..toMillis) edgeSet += b.endMillis
        }
        evolution?.edges?.forEach { if (it in fromMillis..toMillis) edgeSet += it }
        for (w in windows) {
            if (w.startMillis in fromMillis..toMillis) edgeSet += w.startMillis
            w.endMillis?.let { if (it in fromMillis..toMillis) edgeSet += it }
        }
        val edges = edgeSet.sorted()
        val segCount = (edges.size - 1).coerceAtLeast(0)
        val sortedWindows = windows.sortedBy { it.startMillis }
        val sortedBlocks = blocks.filter { it.endMillis > it.startMillis }.sortedBy { it.startMillis }
        val segMult = ArrayList<DoubleArray>(segCount)
        // What each task is wanted there: the periods' multipliers, under a pre-placed task too ([pieceNeed]).
        val segWanted = ArrayList<DoubleArray>(segCount)
        // The priorities each segment lies under ([evolution]); the same instance while they hold, so pieces merge.
        val segPriority = ArrayList<DoubleArray>(segCount)
        var lastPriority = priority
        var lastPriorityMap: Map<TaskId, Double>? = null
        val segFixed = IntArray(segCount)
        // The quantities each segment lies in: a piece never spans one's edge (its target is raised inside it).
        val segQ = LongArray(segCount)
        wallFixed = segFixed
        wallStart = LongArray(segCount)
        wallEnd = LongArray(segCount)
        wallU0 = DoubleArray(segCount)
        wallSchedulable = BooleanArray(segCount)
        var wi = 0
        val active = ArrayList<PlanWindow>()
        val multByWindows = HashMap<MultKey, DoubleArray>()
        var bi = 0
        for (s in 0 until segCount) {
            val a = edges[s]
            val b = edges[s + 1]
            wallStart[s] = a
            wallEnd[s] = b
            while (wi < sortedWindows.size && sortedWindows[wi].startMillis <= a) active += sortedWindows[wi++]
            active.removeAll { it.endMillis != null && it.endMillis <= a }
            while (bi < sortedBlocks.size && sortedBlocks[bi].endMillis <= a) bi++
            val block = sortedBlocks.getOrNull(bi)?.takeIf { it.startMillis <= a && a < it.endMillis }
            val owner = block?.taskId?.let { indexOf[it] }
            val fixed = if (block == null) -1 else owner ?: NOBODY
            val wanted = DoubleArray(n)
            if (fixed != NOBODY) {
                // A function of the windows over the segment alone, and stretches of the same windows' multipliers recur
                // (every 20s break of a week: [ScheduleFill.windowsFor] hands the same map to each): read once per set.
                val key = MultKey(active)
                val known = multByWindows[key]
                if (known != null) {
                    known.copyInto(wanted)
                } else {
                    for (i in 0 until n) {
                        var m = 1.0
                        val id = tasks[i].id
                        for (w in active) {
                            m *= w.multiplierFor(id)
                            if (m <= 0.0) break
                        }
                        wanted[i] = m.coerceIn(0.0, 1.0)
                    }
                    multByWindows[key] = wanted.copyOf()
                }
            }
            val mult = if (fixed >= 0) DoubleArray(n).also { it[fixed] = 1.0 } else wanted
            segMult += mult
            // (where nobody else may be, the block takes nothing from anyone: its owner's alone)
            segWanted += if (fixed >= 0 && wanted.none { it > 0.0 }) mult else wanted
            if (evolution != null) {
                val m = evolution.at(a)
                if (m != lastPriorityMap) {
                    val next = DoubleArray(n) { (m[tasks[it].id] ?: 0.0).coerceAtLeast(0.0) }
                    if (!next.contentEquals(lastPriority)) lastPriority = next
                    lastPriorityMap = m
                }
            }
            segPriority += lastPriority
            segFixed[s] = fixed
            var mask = 0L
            // Two bits a quantity, so no piece straddles one of its edges: the stretch it is counted over, and the one
            // behind where it is counted from ([raiseBehind]). Only used to keep pieces apart.
            for (k in 0 until minOf(quantities.size, 31)) {
                val q = quantities[k]
                val counted = maxOf(q.fromMillis, q.countFromMillis)
                if (a >= counted && a < q.toMillis) mask = mask or (1L shl (2 * k))
                if (a >= q.fromMillis && a < minOf(counted, q.toMillis)) mask = mask or (1L shl (2 * k + 1))
            }
            segQ[s] = mask
            wallSchedulable[s] = fixed != NOBODY && mult.any { it > 0.0 }
        }

        // --- merge the schedulable segments into pieces on the schedulable clock
        val pStart = ArrayList<Double>()
        val pLen = ArrayList<Double>()
        val pMult = ArrayList<DoubleArray>()
        val pWanted = ArrayList<DoubleArray>()
        val pFixed = ArrayList<Int>()
        val pQ = ArrayList<Long>()
        val pPriority = ArrayList<DoubleArray>()
        val sortedGiven = given.filter { it.endMillis > it.startMillis && indexOf.containsKey(it.taskId) }.sortedBy { it.startMillis }
        val pJump = if (sortedGiven.isEmpty()) null else ArrayList<DoubleArray?>()
        var jump: DoubleArray? = null
        var gi = 0
        var u = 0.0
        for (s in 0 until segCount) {
            wallU0[s] = u
            if (!wallSchedulable[s]) {
                while (gi < sortedGiven.size && sortedGiven[gi].endMillis <= wallStart[s]) gi++
                for (k in gi until sortedGiven.size) {
                    val g = sortedGiven[k]
                    if (g.startMillis >= wallEnd[s]) break
                    val had = (minOf(g.endMillis, wallEnd[s]) - maxOf(g.startMillis, wallStart[s])).toDouble()
                    if (had > 0.0) jump = (jump ?: DoubleArray(n)).also { addGiven(it, indexOf.getValue(g.taskId!!), had, segPriority[s]) }
                }
                continue
            }
            val len = (wallEnd[s] - wallStart[s]).toDouble()
            val last = pMult.size - 1
            if (last >= 0 && jump == null && pFixed[last] == segFixed[s] && pMult[last].contentEquals(segMult[s]) && pQ[last] == segQ[s] &&
                (segFixed[s] < 0 || pWanted[last].contentEquals(segWanted[s])) &&
                pPriority[last] === segPriority[s]
            ) {
                pLen[last] = pLen[last] + len
            } else {
                pJump?.add(jump)
                jump = null
                pStart += u
                pLen += len
                pMult += segMult[s]
                pWanted += segWanted[s]
                pPriority += segPriority[s]
                pFixed += segFixed[s]
                pQ += segQ[s]
            }
            u += len
        }
        uEnd = u
        pieceJump = pJump?.toTypedArray()
        pieceCount = pStart.size
        pieceUStart = pStart.toDoubleArray()
        pieceULen = pLen.toDoubleArray()
        pieceMult = pMult.toTypedArray()
        pieceFixed = pFixed.toIntArray()
        var before: List<Int> = emptyList()
        pieceMay = Array(pieceCount) { p ->
            val may = if (pieceFixed[p] >= 0) listOf(pieceFixed[p]) else (0 until n).filter { pieceMult[p][it] > 0.0 }
            if (may == before) before else may.also { before = it }
        }
        pieceNeed = Array(pieceCount) { p -> needOf(pWanted[p]) }
        pieceShare = Array(pieceCount) { p -> localShares(pieceNeed[p], pPriority[p]) }
        saturateLongBlocks()
        initQuantities()
        initWindowGoals()

        // --- compensation coefficients
        compA = Array(pieceCount) { DoubleArray(n) }
        compB = Array(pieceCount) { DoubleArray(n) }
        pieceHasComp = BooleanArray(pieceCount)
        for (i in 0 until n) {
            if (share[i] <= 0.0) continue
            val t = compLength[i]
            val reach = COMP_REACH_LENGTHS * t
            // Only a piece where the multiplier is below 1 can deprive anyone.
            val depr = (0 until pieceCount).filter { pieceNeed[it][i] < 1.0 }
            if (depr.isEmpty()) continue
            // `depr` is ascending and the pieces TILE the schedulable clock, so the distance from `p` grows
            // monotonically as `q` moves away from it on either side: the first `q` out of [reach] puts the whole rest
            // of that side out of reach too, and the walk stops. Scanning all of `depr` for every `p` instead is
            // O(pieces^2), which the lookback the frozen past is now replayed over
            // ([ScheduleFill.pastLookbackMillis], up to months where a rare task asks for it) would make a real cost.
            var head = 0
            for (p in 0 until pieceCount) {
                while (head < depr.size && depr[head] < p) head++
                val mu = pieceNeed[p][i]
                if (mu <= 0.0) continue
                var a = 0.0
                var b = 0.0
                var back = head - 1
                while (back >= 0) {
                    val q = depr[back--]
                    val d = pieceUStart[p] - (pieceUStart[q] + pieceULen[q])
                    if (d > reach) break
                    val mq = pieceNeed[q][i]
                    if (mq >= mu) continue
                    a += (mu - mq) * t * (1.0 - expNeg(pieceLenForComp(q) / t)) * exp(-d / t)
                }
                var fwd = head
                while (fwd < depr.size) {
                    val q = depr[fwd++]
                    if (q == p) continue
                    val d = pieceUStart[q] - (pieceUStart[p] + pieceULen[p])
                    if (d > reach) break
                    val mq = pieceNeed[q][i]
                    if (mq >= mu) continue
                    b += (mu - mq) * t * (1.0 - expNeg(pieceLenForComp(q) / t)) * exp(-d / t)
                }
                val k = share[i] / t
                compA[p][i] = a * k
                compB[p][i] = b * k
                if (a > 0.0 || b > 0.0) pieceHasComp[p] = true
            }
        }
    }

    // (the last piece goes on forever past the model's end only where it reaches that end: a window ending in a night
    // after a block of the user's read the block as going on forever, every other task deprived by it forever, where
    // the definition reads what comes after; found against line_manager's score, 2026-11-08)
    private fun pieceLenForComp(p: Int): Double =
        if (p == pieceCount - 1 && wallEnd.isNotEmpty() && wallEnd.last() >= toMillis && wallSchedulable.last()) Double.POSITIVE_INFINITY
        else pieceULen[p]

    /**
     * A pre-placed task that pays for its task's share over a long time ahead counts for less than its length
     * ([countedOfBlock]); the rest of it is its owner's alone, wanted as it is. Spread evenly over the block, whatever pieces
     * the periods cut it into.
     */
    private fun saturateLongBlocks() {
        var p = 0
        while (p < pieceCount) {
            val owner = pieceFixed[p]
            var end = p + 1
            if (owner >= 0) {
                while (end < pieceCount && pieceFixed[end] == owner) end++
                val length = (p until end).sumOf { pieceULen[it] }
                val wanted = (p until end).sumOf { pieceShare[it][owner] * pieceULen[it] } / length
                val counted = countedOfBlock(length, wanted)
                if (counted < 1.0) for (k in p until end) {
                    val q = pieceShare[k]
                    for (i in 0 until n) q[i] = q[i] * counted + (if (i == owner) 1.0 - counted else 0.0)
                }
            }
            p = end
        }
    }

    /** [pieceNeed] of one piece from the periods' multipliers there. */
    private fun needOf(mult: DoubleArray): DoubleArray {
        if (!hasCredits) return mult
        val need = mult.copyOf()
        for (x in 0 until n) {
            val mx = mult[x]
            if (mx <= 0.0) continue
            val targets = creditTargets[x]
            for (k in targets.indices) {
                val i = targets[k]
                val via = creditRates[x][k] * mx
                if (via > need[i]) need[i] = via
            }
        }
        return need
    }

    /** Adds to [jump] what [had] given to [owner] moves each error by: the tasks its set serves have it too, at their rate. */
    private fun addGiven(jump: DoubleArray, owner: Int, had: Double, priority: DoubleArray) {
        val total = priority.sum()
        for (i in 0 until n) jump[i] += had * ((if (i == owner) 1.0 else creditRate(owner, i)) - (if (total > 0.0) priority[i] / total else 1.0 / n))
    }

    private fun localShares(mult: DoubleArray, priority: DoubleArray = this.priority): DoubleArray {
        val q = DoubleArray(n)
        var sum = 0.0
        for (i in 0 until n) sum += priority[i] * mult[i]
        if (sum > 0.0) {
            for (i in 0 until n) q[i] = priority[i] * mult[i] / sum
        } else {
            val permitted = (0 until n).count { mult[it] > 0.0 }
            if (permitted > 0) for (i in 0 until n) if (mult[i] > 0.0) q[i] = 1.0 / permitted
        }
        return q
    }

    // ----- the target share ------------------------------------------------------------------------

    /** `f_i` at offset [v] inside piece [p], written into [out]. */
    fun targetAt(p: Int, v: Double, out: DoubleArray) {
        val q = pieceShare[p]
        if (!pieceHasComp[p]) {
            q.copyInto(out)
            return
        }
        val len = pieceULen[p]
        var c = 0.0
        for (i in 0 until n) {
            val t = compLength[i]
            var ci = 0.0
            val a = compA[p][i]
            if (a != 0.0) ci += a * exp(-v / t)
            val b = compB[p][i]
            if (b != 0.0) ci += b * exp(-(len - v) / t)
            out[i] = ci
            c += ci
        }
        if (c <= 1.0) {
            for (i in 0 until n) out[i] = q[i] * (1.0 - c) + out[i]
        } else {
            for (i in 0 until n) out[i] = out[i] / c
        }
    }

    /** `f_i` at the schedulable instant [u] (tests and diagnostics). */
    fun targetAt(u: Double): DoubleArray {
        val out = DoubleArray(n)
        val p = pieceAt(u)
        if (p >= 0) targetAt(p, u - pieceUStart[p], out)
        return out
    }

    // ----- the clock ---------------------------------------------------------------------------------

    /** The piece holding [u] (`uStart ≤ u < uStart + len`), the last one past the end, -1 when empty. */
    fun pieceAt(u: Double): Int {
        if (pieceCount == 0) return -1
        var lo = 0
        var hi = pieceCount - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (pieceUStart[mid] <= u) lo = mid else hi = mid - 1
        }
        return lo
    }

    /** The schedulable clock at wall instant [millis]. */
    fun uAt(millis: Long): Double {
        if (wallStart.isEmpty() || millis <= fromMillis) return 0.0
        if (millis >= toMillis) return uEnd
        var lo = 0
        var hi = wallStart.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (wallStart[mid] <= millis) lo = mid else hi = mid - 1
        }
        return if (wallSchedulable[lo]) wallU0[lo] + (millis - wallStart[lo]) else wallU0[lo]
    }

    /** The wall instant a run STARTING at [u] begins: after any stretch nobody may run in. */
    fun wallStartAt(u: Double): Long {
        for (s in firstSegmentFrom(u) until wallStart.size) {
            if (!wallSchedulable[s]) continue
            val len = (wallEnd[s] - wallStart[s]).toDouble()
            if (u < wallU0[s] + len - HALF_MILLI) return wallStart[s] + roundOffset(u - wallU0[s])
        }
        return toMillis
    }

    /** The wall instant a run ENDING at [u] ends: before any stretch nobody may run in. */
    fun wallEndAt(u: Double): Long {
        if (u <= HALF_MILLI) return wallStartAt(0.0)
        for (s in firstSegmentFrom(u - HALF_MILLI) until wallStart.size) {
            if (!wallSchedulable[s]) continue
            val len = (wallEnd[s] - wallStart[s]).toDouble()
            if (u <= wallU0[s] + len + HALF_MILLI) return wallStart[s] + roundOffset(u - wallU0[s]).coerceAtMost(len.toLong())
        }
        return toMillis
    }

    /** One wall-time stretch of a run, and whether it lies inside a pre-placed task. */
    data class WallInterval(val startMillis: Long, val endMillis: Long, val fixed: Boolean)

    /**
     * The wall-time stretches `[fromU, toU)` of the schedulable clock covers: split wherever a stretch nobody may
     * run in intervenes, and where it enters or leaves a pre-placed task.
     */
    fun wallIntervals(fromU: Double, toU: Double): List<WallInterval> {
        val out = ArrayList<WallInterval>()
        if (toU <= fromU) return out
        for (s in firstSegmentFrom(fromU) until wallStart.size) {
            if (!wallSchedulable[s]) continue
            val u0 = wallU0[s]
            val u1 = u0 + (wallEnd[s] - wallStart[s]).toDouble()
            if (u1 <= fromU + HALF_MILLI) continue
            if (u0 >= toU - HALF_MILLI) break
            val a = wallStart[s] + roundOffset(maxOf(fromU, u0) - u0)
            val b = wallStart[s] + roundOffset(minOf(toU, u1) - u0)
            if (b <= a) continue
            val fixed = wallFixed[s] >= 0
            val last = out.lastOrNull()
            if (last != null && last.endMillis == a && last.fixed == fixed) out[out.size - 1] = last.copy(endMillis = b)
            else out += WallInterval(a, b, fixed)
        }
        return out
    }

    private fun roundOffset(x: Double): Long = kotlin.math.round(x.coerceAtLeast(0.0)).toLong()

    private fun firstSegmentFrom(u: Double): Int {
        var lo = 0
        var hi = wallStart.size - 1
        if (hi < 0) return 0
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (wallU0[mid] <= u) lo = mid else hi = mid - 1
        }
        // step back over zero-length schedulable prefixes sharing the same u
        while (lo > 0 && wallU0[lo - 1] >= u) lo--
        return lo
    }

    /**
     * May task [i] run at the schedulable instant [u]? [IDLE] — nobody — only where no task may (user rule 2026-11-18,
     * [choicesAt]).
     */
    fun permitted(i: Int, u: Double): Boolean {
        val p = pieceAt(u)
        if (p < 0) return false
        val fixed = pieceFixed[p]
        return if (fixed >= 0) fixed == i else if (i == IDLE) nobodyMay(p) else pieceMult[p][i] > 0.0
    }

    /** Whether nobody may be scheduled in piece [p]: only where no task may run there ([choicesAt]). */
    private fun nobodyMay(p: Int): Boolean = pieceMult[p].none { it > 0.0 }

    /**
     * How far a run of [i] may go from [u]: up to the first piece where it may not run, or where a pre-placed task
     * of somebody else begins. Running into its OWN pre-placed task is not an end (the two are one panel). An [IDLE]
     * run goes up to the next pre-placed task.
     */
    fun runLimit(i: Int, u: Double): Double {
        var p = pieceAt(u)
        if (p < 0) return u
        while (p < pieceCount) {
            val fixed = pieceFixed[p]
            val ok = if (fixed >= 0) fixed == i else if (i == IDLE) nobodyMay(p) else pieceMult[p][i] > 0.0
            if (!ok) return maxOf(u, pieceUStart[p])
            p++
        }
        return uEnd
    }

    /** `M_i`, and 0 for [IDLE] (nobody has a minimum to reach). */
    fun minimumOf(i: Int): Double = if (i >= 0) minimum[i] else 0.0

    /** Where the pre-placed task [u] is inside ends (the consecutive pieces fixed to the same task), or [u]. */
    fun fixedEnd(u: Double): Double {
        var p = pieceAt(u)
        if (p < 0) return u
        val owner = pieceFixed[p]
        if (owner < 0) return u
        while (p < pieceCount && pieceFixed[p] == owner) p++
        return if (p < pieceCount) pieceUStart[p] else uEnd
    }

    /** Where the first pre-placed piece strictly after the piece holding [u] starts, or [uEnd]. */
    fun nextFixedStart(u: Double): Double {
        var p = pieceAt(u)
        if (p < 0) return uEnd
        p++
        while (p < pieceCount) {
            if (pieceFixed[p] >= 0) return pieceUStart[p]
            p++
        }
        return uEnd
    }

    /** The next instant after [u] at which the environment changes, or [uEnd]. */
    fun nextEdge(u: Double): Double {
        val p = pieceAt(u)
        if (p < 0) return uEnd
        return minOf(uEnd, pieceUStart[p] + pieceULen[p])
    }

    /** The tasks the scheduler may choose from at [u], in tie-break order; the pre-placed task alone inside one. */
    fun candidatesAt(u: Double): List<Int> {
        val p = pieceAt(u)
        return if (p < 0) emptyList() else pieceMay[p]
    }

    /**
     * What the scheduler may decide at [u]: [candidatesAt] — and [IDLE], nobody, only where no task may run. User rule
     * 2026-11-18: *"The deep search is worse than the instant schedule. Fix it."* The instant schedule never leaves time
     * to nobody where a task may run (its "obviously wrong" list); the search did, wherever every candidate would overshoot
     * its own small lag by its minimum — 5 % of the simulations' time, its least served task below the instant schedule's
     * (`docs/invariants/scheduler.md` § *Simulations*). Inside a pre-placed task, its owner alone.
     */
    fun choicesAt(u: Double): List<Int> {
        val p = pieceAt(u)
        if (p < 0) return emptyList()
        if (pieceFixed[p] >= 0) return listOf(pieceFixed[p])
        return candidatesAt(u).ifEmpty { listOf(IDLE) }
    }

    // ----- § *Quantities by a date*: the constraint of the search ---------------------------------------

    /** Whether quantity [k]'s tasks may run in piece [p]: one of them may there, or the piece is one of theirs. */
    private fun qAvailIn(k: Int, p: Int): Boolean {
        val fixed = pieceFixed[p]
        if (fixed >= 0) return qMember[k][fixed]
        val m = pieceMult[p]
        val member = qMember[k]
        for (i in 0 until n) if (member[i] && m[i] > 0.0) return true
        return false
    }

    /** How much of piece [p] lies in quantity [k]'s counted stretch. */
    private fun qOverlap(k: Int, p: Int): Double =
        (minOf(pieceUStart[p] + pieceULen[p], qToU[k]) - maxOf(pieceUStart[p], qFromU[k])).coerceAtLeast(0.0)

    /**
     * Run once the pieces are cut: each quantity's stretch on the schedulable clock, its availability, and **its target
     * raised** (§ *Quantities by a date*: `g = R/A`, what is missing spread over what is available) — over the pieces
     * the scheduler decides, the time the quantity's own pre-placed blocks give taken off both. Its tasks share the
     * raise as they share their targets (evenly where none has one); every other task is scaled to make room.
     */
    private fun initQuantities() {
        if (qCount == 0) return
        for (k in 0 until qCount) {
            val q = quantities[k]
            val from = maxOf(q.fromMillis, q.countFromMillis)
            qFromU[k] = uAt(from)
            qToU[k] = uAt(q.toMillis)
            qBeyond[k] = (q.toMillis - maxOf(toMillis, from)).coerceAtLeast(0L).toDouble()
        }
        qAvail = Array(qCount) { k ->
            DoubleArray(pieceCount + 1).also { acc ->
                for (p in 0 until pieceCount) acc[p + 1] = acc[p] + if (qAvailIn(k, p)) qOverlap(k, p) else 0.0
            }
        }
        for (k in 0 until qCount) {
            val q = quantities[k]
            var own = 0.0
            var free = qBeyond[k]
            for (p in 0 until pieceCount) {
                val o = qOverlap(k, p)
                if (o <= 0.0 || !qAvailIn(k, p)) continue
                if (pieceFixed[p] >= 0) own += o else free += o
            }
            qMost[k] = q.servedMillis + own + free
            raiseBehind(k)
            if (free <= 0.0) continue
            val g = ((q.amountMillis - q.servedMillis - own) / free).coerceIn(0.0, 1.0)
            if (g <= 0.0) continue
            for (p in 0 until pieceCount) {
                if (pieceFixed[p] >= 0 || qOverlap(k, p) <= 0.0 || !qAvailIn(k, p)) continue
                raise(pieceShare[p], pieceMult[p], qMember[k], g)
            }
        }
    }

    /**
     * § *Quantities by a date*: *"the quantity is part of the rule state, so it keeps raising the target over
     * $[a_k, b_k]$ when that interval is past: the time it took is not read as a surplus afterwards."* Over the part of
     * quantity [k]'s stretch behind where it is counted from (the lived line the lag replays), the set's target is
     * raised to the share it had there — what it was served over the time it could run — so that time is no surplus.
     */
    private fun raiseBehind(k: Int) {
        val q = quantities[k]
        val behindFrom = maxOf(q.fromMillis, fromMillis)
        val behindTo = minOf(q.countFromMillis, q.toMillis, toMillis)
        if (behindTo <= behindFrom || q.servedMillis <= 0L) return
        val fromU = uAt(behindFrom)
        val toU = uAt(behindTo)
        fun overlap(p: Int) = (minOf(pieceUStart[p] + pieceULen[p], toU) - maxOf(pieceUStart[p], fromU)).coerceAtLeast(0.0)
        var avail = (behindFrom - q.fromMillis).coerceAtLeast(0L).toDouble()
        for (p in 0 until pieceCount) if (overlap(p) > 0.0 && qAvailIn(k, p)) avail += overlap(p)
        if (avail <= 0.0) return
        val g = (q.servedMillis / avail).coerceIn(0.0, 1.0)
        for (p in 0 until pieceCount) {
            if (pieceFixed[p] >= 0 || overlap(p) <= 0.0 || !qAvailIn(k, p)) continue
            raise(pieceShare[p], pieceMult[p], qMember[k], g)
        }
    }

    /** Raise the share of [member] in [q] to [g] where it is below, scaling everybody else to keep the sum. */
    private fun raise(q: DoubleArray, mult: DoubleArray, member: BooleanArray, g: Double) {
        var s = 0.0
        for (i in 0 until n) if (member[i]) s += q[i]
        if (s >= g) return
        if (s > 0.0) {
            for (i in 0 until n) if (member[i]) q[i] *= g / s
        } else {
            val may = (0 until n).count { member[it] && mult[it] > 0.0 }
            if (may == 0) return
            for (i in 0 until n) if (member[i] && mult[i] > 0.0) q[i] = g / may
        }
        val rest = if (s < 1.0) (1.0 - g) / (1.0 - s) else 0.0
        for (i in 0 until n) if (!member[i]) q[i] *= rest
    }

    /** A run of [task] served to [untilU]: what it adds to each quantity it is one of. */
    private fun countQuantities(cursor: ScoreCursor, task: Int, untilU: Double) {
        if (cursor.qServed.size < qCount) return
        for (k in 0 until qCount) {
            if (!qMember[k][task]) continue
            val o = minOf(untilU, qToU[k]) - maxOf(cursor.u, qFromU[k])
            if (o > 0.0) cursor.qServed[k] += o
        }
    }

    /** Quantity [k]'s availability from its stretch's start to [u]. */
    private fun qAvailTo(k: Int, u: Double): Double {
        if (pieceCount == 0) return 0.0
        val v = u.coerceIn(0.0, uEnd)
        val p = pieceAt(v)
        if (p < 0) return 0.0
        val acc = qAvail[k]
        if (!qAvailIn(k, p)) return acc[p]
        val inside = (minOf(v, qToU[k]) - maxOf(pieceUStart[p], qFromU[k])).coerceAtLeast(0.0)
        return acc[p] + minOf(inside, qOverlap(k, p))
    }

    /** What quantity [k] still has available from [u] to its end, the wall time past the model's end included. */
    private fun qAvailFrom(k: Int, u: Double): Double = qAvailTo(k, qToU[k]) - qAvailTo(k, u) + qBeyond[k]

    /**
     * Quantity [k]'s **slack** at [cursor]: what is available from there to its end minus what is still missing. Zero
     * or below: from here on every instant its tasks may run must be theirs.
     */
    fun slack(k: Int, cursor: ScoreCursor): Double =
        qAvailFrom(k, cursor.u) - (quantities[k].amountMillis - cursor.qServed[k])

    /** The quantities whose slack is spent where [cursor] stands and whose tasks may run there. */
    private fun spentAt(cursor: ScoreCursor): List<Int> {
        if (qCount == 0 || cursor.qServed.size < qCount) return emptyList()
        val u = cursor.u
        val p = pieceAt(u)
        if (p < 0) return emptyList()
        var out: ArrayList<Int>? = null
        for (k in 0 until qCount) {
            if (u < qFromU[k] - EPS || u >= qToU[k] - EPS || !qAvailIn(k, p)) continue
            if (slack(k, cursor) > EPS) continue
            (out ?: ArrayList<Int>().also { out = it }) += k
        }
        return out ?: emptyList()
    }

    private fun restrict(base: List<Int>, cursor: ScoreCursor): List<Int> {
        val spent = spentAt(cursor)
        if (spent.isEmpty()) return base
        val all = base.filter { i -> i >= 0 && spent.all { qMember[it][i] } }
        if (all.isNotEmpty()) return all
        return base.filter { i -> i >= 0 && spent.any { qMember[it][i] } }.ifEmpty { base }
    }

    /** [candidatesAt] where [cursor] stands, the quantities kept. */
    fun candidatesAt(cursor: ScoreCursor): List<Int> = keepingGoals(if (qCount == 0) candidatesAt(cursor.u) else restrict(candidatesAt(cursor.u), cursor), cursor)

    /** [choicesAt] where [cursor] stands, the quantities kept: where one's slack is spent, its tasks alone. */
    fun choicesAt(cursor: ScoreCursor): List<Int> = keepingGoals(if (qCount == 0) choicesAt(cursor.u) else restrict(choicesAt(cursor.u), cursor), cursor)

    /**
     * [runLimit] from where [cursor] stands, the quantities kept: a run of a task that is not one of a quantity's ends
     * where it would have spent that quantity's slack.
     */
    fun runLimit(i: Int, cursor: ScoreCursor): Double = keepingGoals(i, cursor, keepingQuantities(i, cursor, runLimit(i, cursor.u)))

    /**
     * How far a stretch the user left empty in the script may go from where [cursor] stands
     * ([GeneratedScript.leftEmpty]): to the next pre-placed task, the quantities kept as by a run ([runLimit]).
     */
    fun emptyLimit(cursor: ScoreCursor): Double = keepingGoals(IDLE, cursor, keepingQuantities(IDLE, cursor, nextFixedStart(cursor.u)))

    // ----- § *Goals over any window*: the other constraint of the search ----------------------------------

    /** Whether goal [k]'s tasks may run in piece [p]. */
    private fun gAvailIn(k: Int, p: Int): Boolean = gAvail[k][p]

    private fun mayBeIn(k: Int, p: Int): Boolean {
        val fixed = pieceFixed[p]
        if (fixed >= 0) return gMember[k][fixed]
        for (i in 0 until n) if (gMember[k][i] && pieceMult[p][i] > 0.0) return true
        return false
    }

    /** The long gaps, where each goal's stretches may begin, where it stands at first, and its target raised to what it takes at least. */
    private fun initWindowGoals() {
        if (gCount == 0) return
        val us = ArrayList<Double>()
        val starts = ArrayList<Long>()
        val lengths = ArrayList<Long>()
        var s = 0
        while (s < wallStart.size) {
            if (wallSchedulable[s]) { s++; continue }
            val first = s
            while (s < wallStart.size && !wallSchedulable[s]) s++
            val length = wallEnd[s - 1] - wallStart[first]
            if (length > WindowGoals.SAME_STRETCH_MILLIS) us += wallU0[first]
            if (length >= WindowGoals.LONG_GAP_MILLIS) { starts += wallStart[first]; lengths += length }
        }
        cutU = us.toDoubleArray()
        gapStart = starts.toLongArray()
        gapLength = lengths.toLongArray()
        gAvail = Array(gCount) { k -> BooleanArray(pieceCount) { p -> mayBeIn(k, p) } }
        gStarts = Array(gCount) { k ->
            val out = ArrayList<Double>()
            fun put(from: Double, to: Double) {
                // (what lies past the model goes on: the next plan has its end)
                val last = if (to >= uEnd - EPS) to else to - gLength[k]
                if (to > from + EPS && last >= from - EPS) { out += from; out += maxOf(from, last) }
            }
            var p = 0
            while (p < pieceCount) {
                if (!gAvailIn(k, p)) { p++; continue }
                var from = pieceUStart[p]
                while (p < pieceCount && gAvailIn(k, p)) p++
                val to = pieceUStart[p - 1] + pieceULen[p - 1]
                for (g in cutU) if (g > from + EPS && g < to - EPS) { put(from, g); from = g }
                put(from, to)
            }
            out.toDoubleArray()
        }
        for (k in 0 until gCount) {
            val goal = windowGoals[k]
            gFromU[k] = uAt(goal.countFromMillis)
            for ((r, waited) in goal.waitedMillis.withIndex()) if (waited != null) {
                gEnds[gAt[k] + r] = uAt(after(maxOf(goal.countFromMillis, fromMillis), goal.withinMillis - waited)) - (waited - goal.withinMillis).coerceAtLeast(0L)
            }
            if (goal.stretchMillis > 0L) gBegun[k] = gFromU[k] - goal.stretchMillis
            // What it takes at least is its target: no surplus after it. Where only some tasks ask for it, that is not known.
            if (goal.from != null) continue
            val g = gLength[k] / (gLength[k] + 2 * gApart[k])
            for (p in 0 until pieceCount) if (pieceFixed[p] < 0 && gAvailIn(k, p)) raise(pieceShare[p], pieceMult[p], gMember[k], g)
        }
    }

    /** By when goal [k]'s next stretch must begin for those after it to have their place, its windows ending at [ends]. */
    private fun dueOf(k: Int, ends: DoubleArray): Double {
        var due = NONE
        for (r in 0 until windowGoals[k].times) {
            val end = ends[gAt[k] + r]
            if (end != NONE) due = minOf(due, end - r * (gLength[k] + gApart[k]))
        }
        return due
    }

    /** Where a window of goal [k] that begins at [u] ends. */
    private fun windowEnd(k: Int, u: Double): Double = uAt(after(wallStartAt(u), windowGoals[k].withinMillis))

    /** [wait] after the wall instant [from], the long gaps on the way left out; [from] where it is past. */
    private fun after(from: Long, wait: Long): Long {
        var to = from + wait.coerceAtLeast(0L)
        for (g in gapStart.indices) if (gapStart[g] + gapLength[g] > from && gapStart[g] <= to) to += gapStart[g] + gapLength[g] - maxOf(gapStart[g], from)
        return to
    }

    /**
     * [task] served over `[from, to)`: where goal [k] stands after it, in [ends] and [begun]. What it answers is by how much a stretch that is
     * whole now began too late.
     */
    private fun follow(k: Int, task: Int, from: Double, to: Double, ends: DoubleArray, begun: DoubleArray): Double {
        if (to <= gFromU[k] + EPS) return 0.0
        val a = maxOf(from, gFromU[k])
        if (task < 0 || !gMember[k][task]) {
            begun[k] = Double.NaN
            val newest = gAt[k + 1] - 1
            if (task >= 0 && gAsks[k][task] && ends[newest] == NONE) ends[newest] = windowEnd(k, a)
            return 0.0
        }
        if (begun[k].isNaN()) begun[k] = a
        var late = 0.0
        // How far the stretch had come before this.
        var had = a
        fun upTo(end: Double) {
            if (end - begun[k] < gLength[k] - EPS || had - begun[k] >= gLength[k] - EPS) return
            val due = dueOf(k, ends)
            if (due != NONE) late += (begun[k] - due).coerceAtLeast(0.0)
            shift(k, ends)
        }
        for (g in cutU) if (g > begun[k] + EPS && g < to - EPS && g >= a - EPS) { upTo(g); begun[k] = g; had = g }
        upTo(to)
        return late
    }

    /** A stretch of goal [k] more: each window asks for one less. */
    private fun shift(k: Int, ends: DoubleArray) {
        for (r in gAt[k] until gAt[k + 1] - 1) ends[r] = ends[r + 1]
        ends[gAt[k + 1] - 1] = NONE
    }

    /** Whether the stretch of goal [k] the line is in is one already. */
    private fun whole(k: Int, cursor: ScoreCursor): Boolean = cursor.u - cursor.gBegun[k] >= gLength[k] - EPS

    /**
     * How far the stretch of goal [k] the line is in, or would begin here, may go for the next to have its place: several in a window are
     * separate. [NONE]: as far as it likes.
     */
    private fun stretchEnd(k: Int, cursor: ScoreCursor): Double {
        if (windowGoals[k].times < 2) return NONE
        val began = cursor.gBegun[k]
        val ends = if (!began.isNaN() && whole(k, cursor)) cursor.gEnds else cursor.gEnds.copyOf().also { shift(k, it) }
        val due = dueOf(k, ends)
        return if (due == NONE) NONE else maxOf(due - gApart[k], (if (began.isNaN()) cursor.u else began) + gLength[k])
    }

    /**
     * Where goal [k]'s next stretch begins at the latest from where [cursor] stands, [due] then: the last place by when it is due, the first one after it where
     * there is none left; here where the line is in one that no later one can replace. [NONE]: nothing asks for one.
     */
    private fun lastStart(k: Int, cursor: ScoreCursor, due: Double): Double {
        if (due == NONE) return NONE
        val u = cursor.u
        val s = gStarts[k]
        val lo = placeFrom(k, u)
        placeBy(k, u, due).let { if (it != NONE) return it }
        val begun = cursor.gBegun[k]
        if (!begun.isNaN() && !whole(k, cursor)) {
            var q = pieceAt(u)
            var room = u
            while (q in 0 until pieceCount && gAvailIn(k, q) && room - begun < gLength[k]) { room = pieceUStart[q] + pieceULen[q]; q++ }
            val gap = cutU.firstOrNull { it >= u - EPS && it > begun + EPS } ?: uEnd
            if (minOf(room, gap) - begun >= gLength[k] - EPS || minOf(room, gap) >= uEnd - EPS && room > u + EPS) return u
        }
        return if (lo < s.size / 2) maxOf(u, s[2 * lo]) else NONE
    }

    /** The first pair of [gStarts] that ends at [u] or after it. */
    private fun placeFrom(k: Int, u: Double): Int {
        val s = gStarts[k]
        var lo = 0
        var hi = s.size / 2
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (s[2 * mid + 1] < u - EPS) lo = mid + 1 else hi = mid }
        return lo
    }

    /** The last place after [u] where a stretch of goal [k] may begin by [due]; [NONE]: there is none. */
    private fun placeBy(k: Int, u: Double, due: Double): Double {
        val s = gStarts[k]
        var last = NONE
        var j = placeFrom(k, u)
        while (j < s.size / 2 && s[2 * j] <= due + EPS) { val x = minOf(s[2 * j + 1], due); if (x > u + EPS) last = x; j++ }
        return last
    }

    /** Whether [i] here ends a stretch of a goal that could go on, with no place left for the next one in time: it goes on as far as it can. */
    private fun leavesTooSoon(i: Int, cursor: ScoreCursor): Boolean = i >= 0 && (0 until gCount).any { k ->
        !cursor.gBegun[k].isNaN() && !gMember[k][i] && gAsks[k][i] && windowGoals[k].times == 1 && whole(k, cursor) &&
            placeBy(k, cursor.u, windowEnd(k, cursor.u)) == NONE
    }

    /** [lastStart] of every goal, each leaving the ones after it their place; [next]: what runs from here on, a window beginning with it. */
    private fun lastStarts(cursor: ScoreCursor, next: Int = IDLE): DoubleArray {
        val out = DoubleArray(gCount) { k ->
            var due = dueOf(k, cursor.gEnds)
            if (next >= 0 && !gMember[k][next] && gAsks[k][next] && cursor.gEnds[gAt[k + 1] - 1] == NONE) {
                due = minOf(due, windowEnd(k, cursor.u) - (windowGoals[k].times - 1) * (gLength[k] + gApart[k]))
            }
            lastStart(k, cursor, due)
        }
        if (gCount < 2) return out
        val order = (0 until gCount).filter { out[it] != NONE }.sortedByDescending { out[it] }
        for (x in 1 until order.size) {
            val k = order[x]
            for (y in 0 until x) {
                val next = order[y]
                if ((0 until n).any { gMember[k][it] && gMember[next][it] }) continue
                if (out[k] + gLength[k] > out[next]) out[k] = minOf(out[k], maxOf(cursor.u, out[next] - gLength[k]))
            }
        }
        return out
    }

    private fun keepingGoals(base: List<Int>, cursor: ScoreCursor): List<Int> {
        if (gCount == 0 || cursor.gBegun.size < gCount || pieceAt(cursor.u).let { it < 0 || pieceFixed[it] >= 0 }) return base
        val at = lastStarts(cursor)
        // (one the line is in already: the next is another, so something else comes first)
        val now = (0 until gCount).filter { at[it] <= cursor.u + EPS && (cursor.gBegun[it].isNaN() || !whole(it, cursor)) }
        if (now.isEmpty()) {
            // (a stretch that is as long as the next one lets it)
            val over = (0 until gCount).filter { !cursor.gBegun[it].isNaN() && stretchEnd(it, cursor) <= cursor.u + EPS }
            val left = if (over.isEmpty()) base else base.filter { i -> i < 0 || over.none { gMember[it][i] } }.ifEmpty { base }
            return if (cursor.gBegun.all { it.isNaN() }) left else left.filterNot { leavesTooSoon(it, cursor) }.ifEmpty { left }
        }
        // The stretch the line is in first, then those that satisfy the most of them.
        val open = now.filter { !cursor.gBegun[it].isNaN() }.ifEmpty { now }
        return base.filter { i -> i >= 0 && open.all { gMember[it][i] } }.ifEmpty { base.filter { i -> i >= 0 && open.any { gMember[it][i] } } }.ifEmpty { base }
    }

    private fun keepingGoals(i: Int, cursor: ScoreCursor, limit: Double): Double {
        if (gCount == 0 || cursor.gBegun.size < gCount) return limit
        val at = lastStarts(cursor, i)
        var e = limit
        var least = cursor.u
        for (k in 0 until gCount) {
            if (i >= 0 && gMember[k][i]) stretchEnd(k, cursor).let { if (it > cursor.u + EPS) e = minOf(e, it) }
            if (at[k] == NONE) continue
            if (i >= 0 && gMember[k][i]) {
                // (one that has to be here now is not cut by the next)
                if (at[k] <= cursor.u + EPS) least = maxOf(least, (if (cursor.gBegun[k].isNaN()) cursor.u else cursor.gBegun[k]) + gLength[k])
            } else if (at[k] > cursor.u + EPS) {
                e = minOf(e, at[k])
            }
        }
        return maxOf(minOf(limit, maxOf(e, least)), cursor.u)
    }

    /** [quantityDeficit] of the goals over any window: by how much the stretches of [runs], in order, begin too late. */
    fun windowLateness(start: ScoreCursor, runs: List<Triple<Int, Double, Double>>, untilU: Double): Double {
        if (gCount == 0 || start.gBegun.size < gCount) return 0.0
        val ends = start.gEnds.copyOf()
        val begun = start.gBegun.copyOf()
        var late = 0.0
        for (k in 0 until gCount) {
            for ((task, from, to) in runs) late += follow(k, task, maxOf(from, start.u), to, ends, begun)
            val due = dueOf(k, ends)
            if (due != NONE) late += ((if (begun[k].isNaN()) untilU else begun[k]) - due).coerceAtLeast(0.0)
        }
        return late
    }

    /** By how much [runs] miss what is asked before the score: the quantities by a date, and the goals over any window. */
    fun deficit(start: ScoreCursor, runs: List<Triple<Int, Double, Double>>, untilU: Double): Double =
        quantityDeficit(start, runs, untilU) + windowLateness(start, runs, untilU)

    private fun keepingQuantities(i: Int, cursor: ScoreCursor, limit: Double): Double {
        var e = limit
        if (qCount == 0 || cursor.qServed.size < qCount) return e
        for (k in 0 until qCount) {
            if (i >= 0 && qMember[k][i]) continue
            if (cursor.u >= qToU[k] - EPS) continue
            val s = slack(k, cursor)
            if (s <= EPS) continue
            e = minOf(e, qReach(k, cursor.u, s))
        }
        return maxOf(e, cursor.u)
    }

    /** The instant from [u] by which quantity [k]'s availability has grown by [s] ([uEnd] if it never does). */
    private fun qReach(k: Int, u: Double, s: Double): Double {
        val acc = qAvail[k]
        val target = qAvailTo(k, u) + s
        if (acc[pieceCount] < target) return uEnd
        var lo = 0
        var hi = pieceCount - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (acc[mid + 1] >= target) hi = mid else lo = mid + 1
        }
        return maxOf(u, maxOf(pieceUStart[lo], qFromU[k]) + (target - acc[lo]))
    }

    /**
     * How far [runs] (task, from, to on the schedulable clock), served after [start] up to [untilU], leave the
     * quantities short: for each, what is missing beyond what is still available past [untilU]. 0 when all are kept.
     */
    fun quantityDeficit(start: ScoreCursor, runs: List<Triple<Int, Double, Double>>, untilU: Double): Double {
        if (qCount == 0 || start.qServed.size < qCount) return 0.0
        var deficit = 0.0
        for (k in 0 until qCount) {
            var served = start.qServed[k]
            for ((task, from, to) in runs) {
                if (task < 0 || !qMember[k][task]) continue
                val o = minOf(to, qToU[k]) - maxOf(from, start.u, qFromU[k])
                if (o > 0.0) served += o
            }
            val after = if (untilU >= qToU[k]) qBeyond[k] else qAvailFrom(k, untilU)
            deficit += (quantities[k].amountMillis - served - after).coerceAtLeast(0.0)
        }
        return deficit
    }

    /** The end of the latest quantity's stretch on the schedulable clock: the search must reach it to keep them. */
    val quantitiesEndU: Double get() = if (qCount == 0) 0.0 else qToU.max()

    /** Is [u] inside a pre-placed task? Its owner, or -1. */
    fun fixedAt(u: Double): Int {
        val p = pieceAt(u)
        return if (p < 0) -1 else pieceFixed[p]
    }

    // ----- the lag, and the two criteria ------------------------------------------------------------

    /**
     * Inside a piece with compensation the target moves on the scale of `λ`, so the piece is cut into cells of at
     * most `λ/16` and the target is read at each cell's midpoint; the lag is exact inside a cell for that
     * target (an exponential, and so is the discounted square of it). The cells are FIXED per piece, so how an
     * interval happens to be split by the calls that integrate it never changes the result.
     */
    private val cellLen: DoubleArray =
        DoubleArray(pieceCount) { p -> if (pieceHasComp[p]) minOf(pieceULen[p], COMPENSATION_LENGTH_MILLIS / COMP_STEPS_PER_LENGTH).coerceAtLeast(1.0) else Double.POSITIVE_INFINITY }
    private val cellTotal = arrayOfNulls<DoubleArray>(pieceCount)

    /** Each task's target in the cells of each piece, computed once ([targetOf]). */
    private val cellTarget = arrayOfNulls<Array<DoubleArray?>>(pieceCount)

    /** `∫ q_i` from the model's start to each piece's start, less what [given] gave there — what the base policy's quick lag estimate reads. */
    private val shareIntegral: Array<DoubleArray> = Array(pieceCount + 1) { DoubleArray(n) }.also { acc ->
        for (i in 0 until n) acc[0][i] = -jumpAt(i, 0)
        for (p in 0 until pieceCount) for (i in 0 until n) acc[p + 1][i] = acc[p][i] + pieceShare[p][i] * pieceULen[p] - jumpAt(i, p + 1)
    }

    /** What task [i]'s error jumps by where piece [p] begins ([given]). */
    private fun jumpAt(i: Int, p: Int): Double = pieceJump?.getOrNull(p)?.get(i) ?: 0.0

    private fun compOf(i: Int, p: Int, v: Double): Double {
        val t = compLength[i]
        var c = 0.0
        val a = compA[p][i]
        if (a != 0.0) c += a * exp(-v / t)
        val b = compB[p][i]
        if (b != 0.0) c += b * exp(-(pieceULen[p] - v) / t)
        return c
    }

    private fun cellCount(p: Int): Int = maxOf(1, ceil(pieceULen[p] / cellLen[p]).toInt())

    /** `C` at the midpoint of cell [k] of piece [p], computed once. */
    private fun totalComp(p: Int, k: Int, v: Double): Double {
        val cache = cellTotal[p] ?: DoubleArray(cellCount(p)) { Double.NaN }.also { cellTotal[p] = it }
        val kk = k.coerceIn(0, cache.size - 1)
        val known = cache[kk]
        if (!known.isNaN()) return known
        var c = 0.0
        for (i in 0 until n) c += compOf(i, p, v)
        cache[kk] = c
        return c
    }

    /** `f_i` at the midpoint of cell [k] of piece [p], which has compensation. */
    private fun targetOf(i: Int, p: Int, k: Int): Double {
        val ofPiece = cellTarget[p] ?: arrayOfNulls<DoubleArray>(n).also { cellTarget[p] = it }
        val known = ofPiece[i] ?: DoubleArray(cellCount(p)) { Double.NaN }.also { ofPiece[i] = it }
        if (k < known.size && !known[k].isNaN()) return known[k]
        val v = minOf(pieceULen[p], (k + 0.5) * cellLen[p])
        val total = totalComp(p, k, v)
        val c = compOf(i, p, v)
        val f = if (total <= 1.0) pieceShare[p][i] * (1.0 - total) + c else c / total
        if (k < known.size) known[k] = f
        return f
    }

    /**
     * A fresh cursor at [u], every lag at zero, discounting from [originU], its windows starting at [windowsU]
     * ([ScoreCursor.windowsU]: by default here — a schedule made from scratch).
     */
    fun cursor(u: Double = 0.0, originU: Double = u, windowsU: Double = u): ScoreCursor =
        ScoreCursor(
            DoubleArray(n + goalSlots), DoubleArray(n + goalSlots) { u }, u, -1, 0.0, 0.0, originU,
            DoubleArray(qCount) { quantities[it].servedMillis.toDouble() }, DoubleArray(if (tierCount > 1) tierCount else 0),
            windowsU, DoubleArray(n), DoubleArray(n), gEnds.copyOf(), gBegun.copyOf(),
        )

    /**
     * Serve [task] (an index, or [IDLE] for schedulable time given to nobody — by the frozen past or by a decision)
     * from `cursor.u` to
     * [untilU], adding both criteria to `cursor.cost`.
     *
     * Every other task's lag is advanced LAZILY: it is a function of its own service and of its own target only,
     * so it is integrated when the task is next served or when the cursor is [settle]d. That is the same integral
     * as advancing all of them at every step, cut at different instants — and cutting it never changes it.
     */
    fun serve(cursor: ScoreCursor, task: Int, untilU: Double) {
        if (untilU <= cursor.u) return
        if (task != cursor.run) {
            chargeShortfall(cursor)
            cursor.run = task
            cursor.runLen = 0.0
        }
        if (task >= 0) {
            advance(cursor, task, cursor.u, served = false)
            advance(cursor, task, untilU, served = true)
            // § *Sets of tasks*: the tasks this one fulfils are served too, at their rate ([creditStopsAtShare]).
            val targets = creditTargets[task]
            for (k in targets.indices) {
                advance(cursor, targets[k], cursor.u, served = false)
                advance(cursor, targets[k], untilU, served = false, credit = creditRates[task][k], stopsAtShare = creditStopsAtShare(task))
            }
        }
        if (qCount > 0 && task >= 0) countQuantities(cursor, task, untilU)
        if (cursor.gBegun.size == gCount) for (k in 0 until gCount) cursor.late += follow(k, task, cursor.u, untilU, cursor.gEnds, cursor.gBegun)
        cursor.runLen += untilU - cursor.u
        cursor.u = untilU
    }

    /** Integrate every lag up to [u] (the cursor's own instant by default). */
    fun settle(cursor: ScoreCursor, u: Double = cursor.u) {
        for (i in 0 until n) advance(cursor, i, u, served = false)
    }

    /** A settled copy of [cursor] that discounts from its own instant and carries no score yet. */
    fun rebase(cursor: ScoreCursor): ScoreCursor {
        val c = cursor.copy()
        settle(c)
        return ScoreCursor(c.lag, DoubleArray(c.lagU.size) { c.u }, c.u, c.run, c.runLen, 0.0, c.u, c.qServed, DoubleArray(c.tiers.size), c.windowsU, c.m1, c.m2, c.gEnds, c.gBegun)
    }

    /** Task [i]'s lag at [u] without integrating it — a quick estimate for the base policy (forgetting ignored). */
    fun estimateLag(cursor: ScoreCursor, i: Int, u: Double): Double = estimateLag(cursor, i, u, pieceAt(u), pieceAt(cursor.lagU[i]))

    /** [estimateLag], the pieces of [u] ([at]) and of the instant the lag stands at ([since]) known. */
    @PublishedApi
    internal fun estimateLag(cursor: ScoreCursor, i: Int, u: Double, at: Int, since: Int): Double =
        cursor.lag[i] - (shareIntegralIn(at, i, u) - shareIntegralIn(since, i, cursor.lagU[i], jumped = false))

    /** [estimateLag] at [u] for each of [among], in order — their pieces looked up once for all that share them, not once each. */
    inline fun eachLag(cursor: ScoreCursor, among: List<Int>, u: Double, take: (task: Int, lag: Double) -> Unit) {
        val at = pieceAt(u)
        var sinceU = Double.NaN
        var since = -1
        for (j in among) {
            val from = cursor.lagU[j]
            if (from != sinceU) {
                sinceU = from
                since = pieceAt(from)
            }
            take(j, estimateLag(cursor, j, u, at, since))
        }
    }

    /** Whether another task's set serves task `i`. */
    private val credited: BooleanArray = BooleanArray(n).also { c -> for (targets in creditTargets) for (j in targets) c[j] = true }

    /** Whether a goal of the user's names any task: the base policies read [goalTierOfTask] only then. */
    val hasGoals: Boolean get() = goalSlots > 0

    /** The tier of task [i]'s goal ([tierCount]), -1 for none. */
    fun goalTierOfTask(i: Int): Int = goalTierOf[i]

    fun goalMaximizes(i: Int): Boolean = goalMaximize[i]

    /**
     * Task [i]'s goal lag at [u] without integrating it — [estimateLag]'s quick estimate for the goal's own lag: unserved
     * since it was last integrated, a "less" goal's lag stays, a "more" one's falls by the time [i] could have run.
     */
    fun estimateGoalLag(cursor: ScoreCursor, i: Int, u: Double): Double {
        val slot = n + i
        if (goalTierOf[i] < 0 || slot >= cursor.lag.size) return 0.0
        val g = cursor.lag[slot]
        return if (goalMaximize[i]) g - (u - cursor.lagU[slot]).coerceAtLeast(0.0) else g
    }

    /** [jumped]: where a piece begins, with what [given] gave there — an error integrated up to there ([advance]) is without it. */
    private fun shareIntegralAt(i: Int, u: Double, jumped: Boolean = true): Double = shareIntegralIn(pieceAt(u), i, u, jumped)

    /** [shareIntegralAt], [u] in piece [p]. */
    private fun shareIntegralIn(p: Int, i: Int, u: Double, jumped: Boolean = true): Double {
        if (p < 0) return 0.0
        val at = shareIntegral[p][i] + pieceShare[p][i] * (u - pieceUStart[p])
        return if (jumped || u > pieceUStart[p] + EPS) at else at + jumpAt(i, p)
    }

    /** What task [i] is wanted over `[fromU, toU)`: its target's integral, forgetting ignored ([estimateLag]'s). */
    fun targetOver(i: Int, fromU: Double, toU: Double): Double = shareIntegralAt(i, toU) - shareIntegralAt(i, fromU, jumped = false)

    /**
     * Advance task [i]'s lag from where it stands to [toU], served or not throughout — or, with [credit] given, served
     * through another task's set of tasks at that rate, with [stopsAtShare] only up to its share ([integrateCredit]).
     */
    fun advance(cursor: ScoreCursor, i: Int, toU: Double, served: Boolean, credit: Double = NO_CREDIT, stopsAtShare: Boolean = false) {
        // A goal counts the task's own presence only, never what another task's set gives it.
        if (credit == NO_CREDIT && goalTierOf[i] >= 0) advanceGoal(cursor, i, toU, served)
        val from = cursor.lagU[i]
        if (toU <= from + EPS) return
        // (without a target of its own, its lag stays at zero and costs nothing: § *Sets of tasks*)
        if (scored[i]) {
            val x = if (served) 1.0 else 0.0
            eachTarget(i, from, toU, { cursor.lag[i] += it }) { p, f, u, h ->
                when {
                    credit == NO_CREDIT -> integrateOne(cursor, i, x, f, u, h)
                    // Where [i] itself is refused, the credit is all it gets there: counted whole, past its share too.
                    !stopsAtShare || (p in 0 until pieceCount && pieceMult[p][i] <= 0.0) -> integrateOne(cursor, i, credit, f, u, h)
                    else -> integrateCredit(cursor, i, credit, f, u, h)
                }
            }
        }
        cursor.lagU[i] = toU
    }

    /**
     * Whether what task [i]'s criterion 1 costs from an instant on is a formula of its error there ([Stretch]): not with a goal of
     * the user's, whose lag forgets, nor where another task's set serves it, up to its share.
     */
    fun hasStretches(i: Int): Boolean = goalTierOf[i] < 0 && !credited[i]

    /** Adds to [into] how task [i]'s error moves over `[fromU, toU)`, [served] or not throughout. */
    fun stretch(i: Int, fromU: Double, toU: Double, served: Boolean, into: Stretch) {
        if (!scored[i] || toU <= fromU + EPS) return
        val x = if (served) 1.0 else 0.0
        eachTarget(i, fromU, toU, { into.moved += it }) { _, f, _, h -> into.add(x - f, h) }
    }

    /** What task [i]'s criterion 1 costs over [s], entered at [u] with [error], its integral and its square's since [cursor]'s windows began. */
    fun costOf(i: Int, s: Stretch, cursor: ScoreCursor, u: Double, error: Double, sum: Double, squares: Double): Double =
        lagWeight[i] * s.costFrom(error, sum, squares, windowsAge(cursor, u))

    /**
     * Every part of `[fromU, toU)` over which task [i]'s target is one number, in order: [step] is given its piece, its target, its
     * start and its length, and [jump] what the task's error jumps by where a piece begins.
     */
    private inline fun eachTarget(
        i: Int, fromU: Double, toU: Double, jump: (Double) -> Unit, step: (p: Int, f: Double, u: Double, h: Double) -> Unit,
    ) {
        var u = fromU
        var p = pieceAt(u)
        while (u < toU - EPS && p >= 0 && p < pieceCount) {
            val pStart = pieceUStart[p]
            val stop = if (p == pieceCount - 1) toU else minOf(toU, pStart + pieceULen[p])
            if (stop <= u + EPS) {
                p++
                continue
            }
            // (once: what an error is integrated from is past a piece's start from then on)
            if (pieceJump != null && u <= pStart + EPS) jump(jumpAt(i, p))
            if (!pieceHasComp[p]) {
                step(p, pieceShare[p][i], u, stop - u)
                u = stop
            } else {
                val h = cellLen[p]
                // The cell index is derived from `u` ONCE and then stepped: re-deriving it from a `u` that landed on
                // a cell end rounds back into that same cell about a quarter of the time at real millis offsets, so
                // `s == u` and the loop never ends (the 2026-09-17 release app that never drew a window).
                var k = floor((u - pStart) / h).toInt().coerceAtLeast(0)
                while (u < stop - EPS) {
                    val cellEnd = pStart + (k + 1) * h
                    if (cellEnd <= u + EPS) {
                        k++
                        continue
                    }
                    val s = minOf(stop, cellEnd)
                    step(p, targetOf(i, p, k), u, s - u)
                    u = s
                    k++
                }
            }
            p++
        }
        if (u < toU - EPS) {
            // past the model's last piece nothing is schedulable to reason about; hold the target of the last one
            val last = pieceCount - 1
            if (last >= 0) step(pieceCount, pieceShare[last][i], u, toU - u)
        }
    }

    private fun integrateOne(
        cursor: ScoreCursor, i: Int, x: Double, f: Double, u: Double, h: Double, slot: Int = i, tier: Int = presenceTier,
    ) {
        if (h <= 0.0) return
        if (slot < n) {
            integrateWindows(cursor, slot, x - f, u, h)
            return
        }
        // A goal of the user's ([advanceGoal]) keeps the forgetting lag its tier was defined with.
        val t = memory[i]
        val kd = 1.0 / discount[i]
        val lInf = (x - f) * t
        val d = cursor.lag[slot] - lInf
        val acc = lInf * lInf * integral(kd, h) + 2.0 * lInf * d * integral(kd + 1.0 / t, h) +
            d * d * integral(kd + 2.0 / t, h)
        charge(cursor, tier, lagWeight[i] * exp(-(u - cursor.originU) / discount[i]) * acc)
        cursor.lag[slot] = lInf + d * exp(-h / t)
    }

    /**
     * `docs/scheduler/scheduler requirements.md` § *expected result from a specific example*: **"the presence ratio
     * targets are matched as much as possible in any windows"** — criterion 1, as of 2026-12-19.
     *
     * `e_i(t)` is task `i`'s service minus its target since the windows began ([ScoreCursor.windowsU]: the schedule's own
     * start when it is made from scratch, the replayed past's start otherwise) — [ScoreCursor.lag], never forgotten. The
     * error of the window `[s, t]` is `e_i(t) − e_i(s)`, counted in the task's own unit ([lagWeight]: relative to its
     * share, so a 1 % task's percentage is matched like a 45 % one's), and **every window counts**: the score is
     * `Σ_i w_i ∬_{s<t} (e_i(t) − e_i(s))² ds dt`. It is additive along the timeline — the instant `t` adds the windows
     * ending there, `T·e² − 2e·S₁ + S₂` (`T` the windows' age, `S₁ = ∫e`, `S₂ = ∫e²` since they began,
     * [ScoreCursor.m1] / [ScoreCursor.m2]), never negative — and a cubic in time over a stretch where `e` moves at one
     * rate `a`: `c₀ = T₀e₀² − 2e₀S₁ + S₂`, `c₁ = 2a(T₀e₀ − S₁)`, `c₂ = T₀a²`, `c₃ = a²/3`, integrated exactly.
     *
     * Checked against `C:\deposit\schedule.py` (2026-12-19): its window-optimal 20-block cycle (A 10 %, B and C 45 %, 10 min
     * minimums) is this score's optimum — every phase of it equally, the tie order then opening with B10 C10 as the
     * requirements' example says — and its dwell schedules (tests 2 and 3) score best among its three schedulers.
     */
    private fun integrateWindows(cursor: ScoreCursor, i: Int, a: Double, u: Double, h: Double) {
        val e0 = cursor.lag[i]
        val s1 = cursor.m1[i]
        val s2 = cursor.m2[i]
        val t0 = windowsAge(cursor, u)
        val c0 = t0 * e0 * e0 - 2.0 * e0 * s1 + s2
        val c1 = 2.0 * a * (t0 * e0 - s1)
        val c2 = t0 * a * a
        val c3 = a * a / 3.0
        val acc = h * (c0 + h * (c1 / 2.0 + h * (c2 / 3.0 + h * c3 / 4.0)))
        charge(cursor, presenceTier, lagWeight[i] * acc.coerceAtLeast(0.0))
        cursor.m1[i] = s1 + h * (e0 + a * h / 2.0)
        cursor.m2[i] = s2 + h * (e0 * e0 + h * (e0 * a + h * a * a / 3.0))
        cursor.lag[i] = e0 + a * h
    }

    /** How long the windows have been counted at [u] ([ScoreCursor.windowsU]; a cursor with none counts from its origin). */
    private fun windowsAge(cursor: ScoreCursor, u: Double): Double {
        val w = if (cursor.windowsU.isFinite()) cursor.windowsU else cursor.originU
        return (u - w).coerceAtLeast(0.0)
    }

    /** How long [e0] takes to reach zero moving at [a] ([integrateWindows]: `e` is never forgotten), +∞ when it never does. */
    private fun timeToZero(e0: Double, a: Double): Double =
        if (a != 0.0 && (a > 0.0) == (e0 < 0.0)) -e0 / a else Double.POSITIVE_INFINITY

    /**
     * Task [i]'s goal lag ([goalTierOf]) from where it stands to [toU]: its presence against 0 — or its absence against 1
     * where it may run, against 0 where it may not — piece by piece.
     */
    private fun advanceGoal(cursor: ScoreCursor, i: Int, toU: Double, served: Boolean) {
        val slot = n + i
        if (slot >= cursor.lag.size) return
        var u = cursor.lagU[slot]
        if (toU <= u + EPS) return
        val x = if (served) 1.0 else 0.0
        var p = pieceAt(u).coerceAtLeast(0)
        while (u < toU - EPS) {
            val stop = if (p >= pieceCount - 1) toU else minOf(toU, pieceUStart[p] + pieceULen[p])
            if (stop > u + EPS) {
                val f = if (goalMaximize[i] && p < pieceCount && pieceMult[p][i] > 0.0) 1.0 else 0.0
                integrateOne(cursor, i, x, f, u, stop - u, slot, goalTierOf[i])
                u = stop
            }
            if (p >= pieceCount - 1) break
            p++
        }
        cursor.lagU[slot] = toU
    }

    /**
     * § *Sets of tasks*: task [i] served for [h] through another task's set at rate [rate], against its target [f] —
     * the credit **fills its shortfall and never over-serves it**. Below its share (`L < 0`) it is served at [rate];
     * at its share it is held there when [rate] could keep it ([rate] ≥ [f]), else it falls back at [rate]; above it,
     * the credit gives nothing. The lag moves linearly ([integrateWindows]) and is cut where it reaches zero.
     */
    private fun integrateCredit(cursor: ScoreCursor, i: Int, rate: Double, f: Double, u: Double, h: Double) {
        if (h <= 0.0) return
        var from = u
        var left = h
        var guard = 0
        while (left > EPS && guard++ < 4) {
            val l0 = cursor.lag[i]
            when {
                l0 < -EPS -> {
                    val toZero = timeToZero(l0, rate - f)
                    val seg = minOf(left, toZero)
                    integrateOne(cursor, i, rate, f, from, seg)
                    if (seg == toZero) cursor.lag[i] = 0.0
                    from += seg
                    left -= seg
                }
                l0 > EPS -> {
                    val toZero = timeToZero(l0, -f)
                    val seg = minOf(left, toZero)
                    integrateOne(cursor, i, 0.0, f, from, seg)
                    if (seg == toZero) cursor.lag[i] = 0.0
                    from += seg
                    left -= seg
                }
                else -> {
                    cursor.lag[i] = 0.0
                    // Held at its share for the rest, or falling back below it (where the credit then serves it).
                    integrateOne(cursor, i, if (rate >= f) f else rate, f, from, left)
                    left = 0.0
                }
            }
        }
    }

    /** `∫₀ʰ e^(−k·w) dw`. */
    private fun integral(k: Double, h: Double): Double {
        val kh = k * h
        return if (kh < 1e-8) h * (1.0 - kh / 2.0) else (1.0 - exp(-kh)) / k
    }

    /** Criterion 2 for the run the cursor is in, charged at `cursor.u` as if it ended there. */
    fun chargeShortfall(cursor: ScoreCursor) {
        val run = cursor.run
        if (run < 0) return
        val s = minimum[run] - cursor.runLen
        if (s <= EPS) return
        charge(cursor, minimumTier, shortfallAt(run, s, cursor))
    }

    /**
     * [shortfallCost] for a panel of [i] short by [s] on [cursor]'s windows: scaled by every window the plan counts,
     * from where they begin to the model's end (at least `Θ`) — the windows crossing the panel, wherever it is.
     */
    fun shortfallAt(i: Int, s: Double, cursor: ScoreCursor): Double = shortfallCost(i, s) * maxOf(windowsAge(cursor, uEnd), theta)

    /**
     * Criterion 2's charge for a panel of task [i] short by [s], before its scale ([shortfallAt]):
     * `w·w_i·τ_i·s·(2M_i + s)` in the task's own unit ([lagWeight]) at the account's balance ([minimumWeight]) — what raising an error of `M_i` to `M_i + s` costs
     * over the task's window `τ_i`; [shortfallAt] multiplies it by the plan's windows (at least `Θ`), as every window
     * crossing the panel carries the error, which is criterion 1's unit ([integrateWindows]). Its slope at `s = 0` is
     * `2M_i·τ_i`, so a panel is cut short only where a larger error calls for it.
     */
    fun shortfallCost(i: Int, s: Double): Double = lagWeight[i] * minimumWeight * tau[i] * s * (2.0 * minimum[i] + s)

    /**
     * A LOWER bound on task [i]'s criterion 1 from [fromU] to [untilU] on [cursor], whatever is scheduled: the windows
     * ending at each instant carry at least the spread `S₂ − S₁²/T` of the error already made ([integrateWindows]),
     * which never decreases (its derivative is `(e − S₁/T)²`). Used to prune and to close a window; never used as a score.
     */
    fun lowerBound(i: Int, cursor: ScoreCursor, fromU: Double, untilU: Double): Double {
        val span = untilU - fromU
        if (span <= 0.0 || i >= n || !scored[i]) return 0.0
        val t = windowsAge(cursor, cursor.lagU[i])
        if (t <= EPS) return 0.0
        val spread = cursor.m2[i] - cursor.m1[i] * cursor.m1[i] / t
        return lagWeight[i] * spread.coerceAtLeast(0.0) * span
    }

    /** The lower bound of every task's criterion 1 from a settled [cursor] to [untilU]. */
    fun lowerBound(cursor: ScoreCursor, untilU: Double): Double {
        val c = cursor.copy()
        settle(c)
        var acc = 0.0
        for (i in 0 until n) acc += lowerBound(i, c, c.u, untilU)
        return acc
    }

    /** The environment's own description of task [i], for diagnostics. */
    fun taskId(i: Int): TaskId = tasks[i].id

    companion object {
        /** Schedulable time the scheduler leaves to no task — a run's `task` when it runs nobody. */
        const val IDLE: Int = -1
        const val NOBODY: Int = -2

        /** [advance]'s "not a credit": served or not, not through another task's set of tasks. */
        const val NO_CREDIT: Double = -1.0
        const val MIN_WINDOW_MILLIS: Double = 60_000.0

        /**
         * `pi_i = P_i / sum P_j` for [tasks] — uniform over all of them when every priority is 0.
         *
         * The three formulas below are the score's definition of a task's window, and they have this one home: the
         * model reads them for its own `share`/`tau`/`theta`, and [ScheduleFill.pastLookbackMillis] reads `theta` to
         * decide how far back the frozen past has to be replayed. Two readings of "the smallest window in which task
         * `i` can get one slot" would be two different scores.
         */
        fun sharesOf(tasks: List<PlanTask>): DoubleArray {
            val n = tasks.size
            if (n == 0) return DoubleArray(0)
            val p = DoubleArray(n) { tasks[it].priority.coerceAtLeast(0.0) }
            val total = p.sum()
            return if (total > 0.0) DoubleArray(n) { p[it] / total } else DoubleArray(n) { 1.0 / n }
        }

        /**
         * `tau_i = max(M_i, 1 min) / pi_i` — the smallest window in which task `i` can get one slot of its minimum
         * execution time at its share. `NaN` where `pi_i = 0`: such a task has no window of its own and takes `Theta`.
         */
        fun windowsOf(tasks: List<PlanTask>): DoubleArray {
            val share = sharesOf(tasks)
            return DoubleArray(tasks.size) { i ->
                if (share[i] > 0.0) {
                    maxOf(tasks[i].minimumMillis.coerceAtLeast(0L).toDouble(), MIN_WINDOW_MILLIS) / share[i]
                } else {
                    Double.NaN
                }
            }
        }

        /**
         * `Theta = max tau_i` over the ORDINARY tasks with a share (`tau_i ≤` [RARE_AFTER_MILLIS]) — the discount horizon;
         * every task's window when all of them are rare.
         */
        fun thetaOf(windows: DoubleArray): Double {
            val known = windows.filter { !it.isNaN() }
            return known.filter { it <= RARE_AFTER_MILLIS }.maxOrNull() ?: known.maxOrNull() ?: MIN_WINDOW_MILLIS
        }

        /**
         * Which part of a pre-placed task of [length] counts towards its task's [share], in [0, 1]. Counted whole, it keeps its
         * task away for `length·(1 − share)/share`: whole while that is at most `λ`, then less and less,
         * never keeping it away for more than `2λ`. So a block of 48 hours does not count twice as much as one of 24, and
         * ninety minutes of a 0.6 % task do not take it off the calendar for ten days.
         */
        fun countedOfBlock(length: Double, share: Double): Double {
            if (share <= 0.0) return 0.0
            val away = length * (1.0 - share) / share
            val whole = COMPENSATION_LENGTH_MILLIS
            return if (away <= whole) 1.0 else whole * (2.0 - exp(-(away - whole) / whole)) / away
        }

        /** `λ_i = λ + 3(τ_i − λ)⁺` for a task of window [tau] (§ *The target share*, *(2026-11-07)*). */
        fun compensationLength(tau: Double): Double =
            COMPENSATION_LENGTH_MILLIS + 3.0 * maxOf(0.0, tau - COMPENSATION_LENGTH_MILLIS)

        /**
         * How far back [tasks] read their own past, in `λ_i` (§ *How far back*, *(2026-11-07)*): `max λ_i` — a task's lag
         * forgets over `τ_i ≤ λ_i` and its compensation reaches over `λ_i`, so a number of these covers both.
         */
        fun readBackOf(tasks: List<PlanTask>): Double {
            val w = windowsOf(tasks)
            return w.filter { !it.isNaN() }.maxOfOrNull { compensationLength(it) } ?: compensationLength(0.0)
        }

        /** `H`: a task whose `tau_i` is longer is RARE (§ *Notation*): discounted over its own window. */
        const val RARE_AFTER_MILLIS: Double = 168 * 3_600_000.0

        /** `Theta` for [tasks]. */
        fun thetaOf(tasks: List<PlanTask>): Double = thetaOf(windowsOf(tasks))
        /**
         * `λ`, the schedulable distance over which a deprivation's compensation fades, on both sides. It also bounds
         * what a long deprivation buys (`2π_iλ`), so it is what makes a 48-hour blockage buy barely more than a
         * 24-hour one. A constant, not `τ_i`: how much a task is repaid must not depend on its minimum time.
         */
        const val COMPENSATION_LENGTH_MILLIS: Double = 4 * 3_600_000.0
        /** `e^(−40)`: past it a deprivation's influence is below double precision's relevance to the score. */
        const val COMP_REACH_LENGTHS: Double = 40.0
        const val COMP_STEPS_PER_LENGTH: Double = 16.0
        const val EPS: Double = 1e-6
        const val HALF_MILLI: Double = 0.5
        const val NONE: Double = Double.MAX_VALUE

        /** What a millisecond a stretch is late costs: more than any of the score's own terms. */
        const val LATE_COST: Double = 1e24

        private fun expNeg(x: Double): Double = if (x == Double.POSITIVE_INFINITY) 0.0 else exp(-x)
    }
}

/**
 * Where the score stands after a prefix of a continuation: every task's lag and the instant it was integrated up
 * to ([lagU] — see [ScoreModel.serve]), the run in progress (task and length on the schedulable clock) and the
 * score accumulated since [originU].
 */
class ScoreCursor(
    val lag: DoubleArray,
    val lagU: DoubleArray,
    var u: Double,
    var run: Int,
    var runLen: Double,
    var cost: Double,
    val originU: Double,
    /** `docs/scheduler_score.md` § *Quantities by a date*: each quantity's presence counted so far, millis ([ScoreModel.quantities]). */
    val qServed: DoubleArray = DoubleArray(0),
    /**
     * The score's other tiers ([ScoreModel.tierCount]; [cost] is the presence's, [ScoreModel.presenceTier]): empty when
     * the score has one tier.
     */
    val tiers: DoubleArray = DoubleArray(0),
    /**
     * `docs/scheduler/scheduler requirements.md` § *expected result from a specific example*: where the windows the
     * presence ratios are matched in begin, on the schedulable clock. A schedule made from scratch has no window before
     * its start ([ScoreModel.cursor]); not finite, they begin at [originU].
     */
    val windowsU: Double = Double.NEGATIVE_INFINITY,
    /** Each task's `S₁ = ∫e` since the windows began, up to its [lagU] ([ScoreModel] criterion 1). */
    val m1: DoubleArray = DoubleArray(lag.size),
    /** Each task's `S₂ = ∫e²` since the windows began, up to its [lagU]. */
    val m2: DoubleArray = DoubleArray(lag.size),
    /** § *Goals over any window*: where the windows still short of stretches end ([ScoreModel.NONE]: none), and where the stretch the line is in began. */
    val gEnds: DoubleArray = DoubleArray(0),
    val gBegun: DoubleArray = DoubleArray(0),
    /** By how much the stretches served so far began too late. */
    var late: Double = 0.0,
) {
    fun copy(): ScoreCursor =
        ScoreCursor(lag.copyOf(), lagU.copyOf(), u, run, runLen, cost, originU, qServed.copyOf(), tiers.copyOf(), windowsU, m1.copyOf(), m2.copyOf(), gEnds.copyOf(), gBegun.copyOf(), late)
}

/**
 * A stretch of the timeline as criterion 1 reads it for one task, its service there given. The task's error is never forgotten, so
 * whatever it is where the stretch begins, it moves the same way over it ([ScoreModel.stretch]): what the stretch costs is a formula of
 * what it is entered with ([costFrom]), and a change of the runs before it never makes it walked again ([ScheduleImprover]).
 */
class Stretch {
    var length: Double = 0.0
        private set

    /** By how much the error has moved at its end; the integral of what it has moved by, and of that squared. */
    var moved: Double = 0.0
    private var sum = 0.0
    private var squares = 0.0

    /** What it costs entered with no error, where the windows begin. */
    private var cost = 0.0

    fun clear() {
        length = 0.0
        moved = 0.0
        sum = 0.0
        squares = 0.0
        cost = 0.0
    }

    /** The error then moves at [rate] for [h]. */
    fun add(rate: Double, h: Double) {
        val squares = rate * rate * h * h * h / 3.0
        then(h, rate * h, rate * h * h / 2.0, squares, squares * h / 4.0)
    }

    /** [next] comes after it. */
    fun then(next: Stretch) = then(next.length, next.moved, next.sum, next.squares, next.cost)

    private fun then(h: Double, by: Double, s: Double, q: Double, c: Double) {
        cost += costFrom(h, s, q, moved, sum, squares, length) + c
        squares += moved * moved * h + 2.0 * moved * s + q
        sum += moved * h + s
        moved += by
        length += h
    }

    /** What it costs entered with [error], [errors] and [squared] being its integral and its square's since the windows began, [age] ago. */
    fun costFrom(error: Double, errors: Double, squared: Double, age: Double): Double =
        costFrom(length, sum, squares, error, errors, squared, age) + cost

    /** The error's integral, and its square's, at the end of it, entered with [error] and [errors] or [squared]. */
    fun sumFrom(error: Double, errors: Double): Double = errors + error * length + sum
    fun squaresFrom(error: Double, squared: Double): Double = squared + error * error * length + 2.0 * error * sum + squares

    /**
     * `∫(T·e² − 2e·S₁ + S₂)` over [h] ([ScoreModel] criterion 1) less what it is entered with nothing: the error moves over it by
     * what integrates to [sum], and its square to [squares].
     */
    private fun costFrom(h: Double, sum: Double, squares: Double, error: Double, errors: Double, squared: Double, age: Double): Double =
        h * squared - 2.0 * errors * (h * error + sum) + age * (h * error * error + 2.0 * error * sum + squares)
}

/**
 * `docs/scheduler/scheduler requirements.md`: *"goals: G₁ ≫ G₂ means G₂ is only a tie-breaker of G₁, each goal being
 * reached as much as possible."* A score is its tiers, the first the most important ([ScoreModel.scoreOf]); two are
 * compared tier by tier, a tier deciding only where every tier before it ties (`docs/scheduler_score.md` § *Ties*: within
 * [ScheduleOptimizer.TIE] relative, or [ABS_TIE] absolute — the rounding of an integral is no difference).
 */
object Scores {
    const val ABS_TIE: Double = 1e-6

    /** Strictly better than [b] (null: nothing yet, which anything beats). */
    fun better(a: DoubleArray, b: DoubleArray?): Boolean {
        if (b == null) return true
        for (t in a.indices) {
            val x = a[t]
            val y = b[t]
            if (y == Double.POSITIVE_INFINITY) return x < y
            if (x == Double.POSITIVE_INFINITY) return false
            // One tier is the score as it always was: its tolerance alone ([ScheduleOptimizer.better]).
            val rel = ScheduleOptimizer.TIE * maxOf(abs(x), abs(y))
            val tol = if (a.size == 1) rel else maxOf(rel, ABS_TIE)
            if (x < y - tol) return true
            if (y < x - tol) return false
        }
        return false
    }

    /**
     * [a] is no worse than [b] by more than [tol] of it, at the first tier they differ in (the tiers above it equal): a
     * tie of scores a horizon's end alone splits ([ScheduleOptimizer.plan], the tie order's opening).
     */
    fun withinRelative(a: DoubleArray, b: DoubleArray, tol: Double): Boolean {
        for (t in a.indices) {
            val x = a[t]
            val y = b[t]
            if (x == y) continue
            if (x == Double.POSITIVE_INFINITY) return false
            return x <= y + tol * abs(y) + ABS_TIE
        }
        return true
    }

    /** The better of the two, [a] on a tie. */
    fun min(a: DoubleArray, b: DoubleArray): DoubleArray = if (better(b, a)) b else a

    /** Orders scores best first, tier by tier, exactly: a tolerant order is not transitive, and a sort needs one. */
    val ORDER: Comparator<DoubleArray> = Comparator { a, b ->
        for (t in a.indices) {
            val c = a[t].compareTo(b[t])
            if (c != 0) return@Comparator c
        }
        0
    }

    fun plus(a: DoubleArray, b: DoubleArray): DoubleArray = DoubleArray(a.size) { a[it] + b[it] }
    fun minus(a: DoubleArray, b: DoubleArray): DoubleArray = DoubleArray(a.size) { a[it] - b[it] }
}

/**
 * The windows over a segment of [ScoreModel]'s wall timeline, as the key of what they give each task: the same
 * multipliers (by identity: [ScheduleFill.windowsFor] hands one map to every stretch of the same kinds) with the same
 * defaults, in the same order. The hash reads only what identical maps share, so it stays cheap on a 336-task map.
 */
private class MultKey(windows: List<PlanWindow>) {
    private val maps: Array<Map<*, Double>> = Array(windows.size) { windows[it].multipliers }
    private val defaults: DoubleArray = DoubleArray(windows.size) { windows[it].defaultMultiplier }
    private val hash: Int =
        windows.fold(windows.size) { h, w -> 31 * h + 17 * w.kinds.hashCode() + 7 * w.multipliers.size + w.defaultMultiplier.hashCode() }

    override fun hashCode(): Int = hash

    override fun equals(other: Any?): Boolean {
        if (other !is MultKey || other.hash != hash || other.maps.size != maps.size) return false
        for (k in maps.indices) if (maps[k] !== other.maps[k] || defaults[k] != other.defaults[k]) return false
        return true
    }
}
