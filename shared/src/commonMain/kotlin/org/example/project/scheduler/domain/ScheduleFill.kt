package org.example.project.scheduler.domain

import kotlin.math.abs
import org.example.project.scheduler.model.AlternativeSpan
import org.example.project.scheduler.model.CycleRun
import org.example.project.scheduler.model.RulePlacement
import org.example.project.scheduler.model.ScheduleCycle
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskTimeRange

/**
 * `docs/scheduler_score.md`: **the schedule the rules give, from the now-line to the
 * horizon** — the driver [SchedulerDomain.fillSchedule] hands OmniApp's world to.
 *
 * It maps that world onto the score's inputs and back:
 * - the **rule state** `R(x)` at each position of the line ([Input.ruleState]);
 * - the **restrictive periods** (every kind, past and future), turned into multiplier windows for the rule state
 *   in force;
 * - the **pre-placed tasks** ([Input.blocks]);
 * - the **frozen past** ([Input.history]) — replayed on the schedulable clock to give every lag and the run in
 *   progress at the line. A panel the line is standing in is part of it, which is why the chunk in progress
 *   continues without a rule of its own: stopping it short costs its shortfall.
 *
 * ### The rule state 
 * Every stretch is placed under the rule state in force THERE, never under the one at the line ([run], the walk):
 * - where `R` is **constant** up to its next change `t_s`, the stretch is the perfect schedule of that `R` ALONE on
 *   the whole timeline — searched past `t_s` under it, so its hypothetical backward compensation from what lies
 *   beyond `t_s` reaches back — and emitted only up to `t_s`;
 * - from `t_s` on, the next rule state plans with everything placed before `t_s` as its frozen past (it catches up
 *   on how that past deviated from its own goals), and nothing of it reaches back before `t_s`;
 * - where `R` **moves** (a transition), the same logic to infinitesimals: one decision at a time, each under `R` at
 *   its own instant with everything before it frozen, and a run ends where the moving `R` turns against it.
 * So the whole plan is right before the line gets there, and stays definitive as it passes: time never re-plans.
 *
 * ### The search looks past what it materializes
 * [Input.searchUntilMillis] reaches past [Input.horizonMillis]: the runs are searched that far and emitted only up
 * to the horizon, so a progressive stage's last runs are not bent by where the stage stopped — and the next
 * extension keeps them as definitive.
 */
internal object ScheduleFill {

    data class Input(
        /** Where placement starts: the now-line, or the end of the head an extension keeps. */
        val startMillis: Long,
        val horizonMillis: Long,
        /** How far back the frozen past and the deprivations are read. */
        val lookbackMillis: Long,
        /** `R` at [startMillis], in the tie-break order — the whole rule state when [ruleStates] is null. */
        val ruleState: List<PlanTask>,
        /**
         * Every restrictive period, whatever its kind. A ZERO-width one with a closed end at [startMillis] restricts the
         * line's own instant: it takes no time from anybody, it only decides who the first run may be ([firstAmong]).
         */
        val periods: List<RestrictivePeriod>,
        /** The pre-placed tasks (a `null` task: a block owned by nobody). */
        val blocks: List<PlanBlock>,
        /** What has been served before [startMillis], per task. */
        val history: List<PlanBlock>,
        /** PRD §13: the task the first placed run must be. */
        val forcedFirst: TaskId? = null,
        /** PRD §7: the task the first placed run may not be while anybody else may run. */
        val refusedFirst: TaskId? = null,
        /**
         * `docs/scheduler_score.md` § *The rules repeat*: the repeating part of the rules an earlier fill returned.
         * An EXTENSION passes it, and where it still holds the tail is unrolled from it instead of searched.
         */
        val cycle: ScheduleCycle? = null,
        /**
         * `docs/scheduler_score.md` § *The rules repeat*, the limit: the search never plans past this instant. A fill
         * reaching it returns a repetition — the exact one, or the closest approximate one — and what lies beyond is
         * that repetition unrolled. Null: no limit (the search reaches the horizon, and only an exact repetition is
         * returned).
         */
        val repeatBeyondMillis: Long? = null,
        /**
         * `docs/invariants/scheduler.md` § *One device plans*: the runs the account's elected device placed for these
         * rules. When they are a legal continuation on THIS device's environment from [startMillis] to the horizon,
         * nothing is searched: they are laid, and [cycle] is returned as the repeating part. When they are not (a gap
         * this device's own timeline would leave to nobody, a task where a period here refuses it), they are a seed
         * and this device plans for itself.
         */
        val adopted: List<RulePlacement>? = null,
        /**
         * How far the search looks (at least [horizonMillis]); nothing past [horizonMillis] is emitted. [periods] and
         * [blocks] must describe the environment up to it.
         */
        val searchUntilMillis: Long? = null,
        /**
         * Continuations to compete with the search (`docs/scheduler_score.md` § *Degradation*): the plan this fill
         * replaces, another device's plan for the same rules. Each is re-scored under THIS rule state and
         * environment and kept only if it scores better.
         */
        val seeds: List<List<RulePlacement>> = emptyList(),
        /** What a generated script says is the best schedule here ([HeldScript]), held against the one found: [Result.over]. */
        val checked: List<RulePlacement>? = null,
        /** The one found already: [checked] is held against it, and nothing is planned. */
        val found: List<RulePlacement>? = null,
        /** Whether each run names who would be there if its own task could not ([ScheduleOptimizer.plan]). */
        val alternatives: Boolean = true,
        /** Wall time the search may spend past its step-bounded passes (the exhaustive search, the platform solver). */
        val budget: SearchBudget = SearchBudget.NONE,
        /**
         * the rule state along the timeline, when it
         * changes over this fill (dated task trees). Null: [ruleState] holds everywhere. When given, [run] walks it.
         */
        val ruleStates: RuleStates? = null,
        /** The balance of the score's two criteria ([ScoreModel.minimumWeight], `SchedulerState.minimumTimeWeight`). */
        val minimumWeight: Double = 1.0,
        /** `docs/scheduler_score.md` § *Quantities by a date*: the totals of presence the plan keeps ([ScoreModel.quantities]). */
        val quantities: List<PlanQuantity> = emptyList(),
        /** § *Goals over any window* ([WindowGoals]): the past they go on from is read here, from [history]. */
        val windowGoals: List<PlanWindowGoal> = emptyList(),
        /** The tier of criterion 2 ([ScoreModel.minimumTierOffset]): where the user's goals line puts `MinimumTimes`. */
        val minimumTierOffset: Int = 0,
        /**
         * direct consequence: a line walked across a
         * stretch nothing ran in (a wake from device sleep) is given *"the current set of rules … while no better set
         * was found"* — the repeating part of the rules already returned ([cycle]) unrolled, and NOTHING searched.
         * Where the cycle does not apply, nothing is laid.
         */
        val unrollOnly: Boolean = false,
        /**
         * plan with [InstantSchedule] — the score's own policy rolled by
         * parts, no search — rather than with [ScheduleOptimizer]. What the calendar shows past the definitive front,
         * and the first 10 seconds of a run from scratch. The environment is built exactly as for a search (it is the
         * same fill); only the decisions differ.
         */
        val instant: Boolean = false,
        /**
         * [adopted] is this device's plan in force for the rules still in force (a line whose breaks moved, an edit of
         * the script by the user): kept wherever it may stand, the user's totals of time ([quantities]) as well — never
         * planned again. *"The fewest older elements are changed."*
         */
        val sameRules: Boolean = false,
        /** Where the user left the plan in force empty ([GeneratedScript.leftEmpty]): [sameRules] keeps it so. */
        val leftEmpty: List<TaskTimeRange> = emptyList(),
        /** Whether [adopted] is what the user has just made of it: no run goes past where they had it end ([wholeAgain]). */
        val asWritten: Boolean = false,
        /** How long the longest of the breaks [adopted] was made around is: a gap of it no longer is where one was ([InstantSchedule.repair]). */
        val breakMillis: Long = 0L,
        /** Who may be in the breaks: one that comes over a run of theirs takes nothing from it ([wholeAgain]). */
        val mayBeInTheBreaks: Set<TaskId> = emptySet(),
        /** Who is in the stretches of [periods] nobody is scheduled in ([ScoreModel], [InTheBreaks]). */
        val given: List<PlanBlock> = emptyList(),
        /**
         * Where the now line is, at or before [startMillis] (null: at [startMillis]). The result without the past is
         * joined THERE ([joinFromScratch]); what [history] holds between it and [startMillis] — the head an extension
         * keeps, the stretches this fill already laid — is the plan made from that join, carried on, not a past.
         */
        val nowMillis: Long? = null,
        /** [ruleStates] read as one evolution of the targets for the score model ([run] sets it). */
        internal val evolution: ScoreModel.Evolution? = null,
        /**
         * ADR 0018 step 7: a fill given search time also asks the rule engine's search (`scheduler/ruleline/`,
         * [RuleEngineBridge]) for a continuation, which competes as a seed — kept only if THIS score finds it better.
         * Off by default: measured on the real account (2026-11-28, `RuleEngineShadowTest`), the app's own search,
         * its two best continuations improved, scores better than every one the rule engine found, and the rule
         * engine's search would take half the fill's grant for nothing. On for the comparison.
         */
        val ruleEngine: Boolean = false,
    )

    /** At most this long for the rule engine's search in one fill (and half of what the fill was granted). */
    const val RULE_ENGINE_MILLIS: Long = 10_000

    /**
     * The rule engine's continuation for this fill, when it was given search time and the bridge carries the whole
     * problem: not where the first run is forced, refused or restricted, not under a rule state that changes over the
     * fill, not with sets of tasks (none of which the rule engine's score has yet). Null otherwise, or when it fails:
     * the app's own search answers then, as before.
     */
    private fun ruleEngineSeed(input: Input, among: Set<Int>): List<RulePlacement>? {
        if (!input.ruleEngine || input.instant || !input.budget.granted()) return null
        if (input.forcedFirst != null || input.refusedFirst != null || among.isNotEmpty() || input.ruleStates != null) return null
        if (input.ruleState.any { it.credits.isNotEmpty() }) return null
        val millis = minOf(input.budget.remainingMillis() / 2, RULE_ENGINE_MILLIS)
        if (millis <= 0L) return null
        val runs = try {
            RuleEngineBridge.search(input, millis / 1000.0)
        } catch (e: PlanAbandoned) {
            throw e
        } catch (e: RuntimeException) {
            null
        }
        input.budget.checkAbandoned()
        return runs
    }

    /** How far a peer's first run may start after the line and still be taken as starting on it (clock skew). */
    const val ADOPT_SKEW_MILLIS: Long = 60_000

    /**
     * [adopted] laid from [startMillis] to [endMillis]: each run cut at the alternative's changes and carried through
     * the model's wall stretches, so a stretch nobody may run in on THIS device — a break or a period the peer did not
     * have — is never given to a task. A run of a task this device does not know is dropped. The first run is pulled
     * back onto the line when the peer's clock put it up to [ADOPT_SKEW_MILLIS] later: clock skew is not a decision
     * to leave the line to nobody.
     */
    private fun layAdopted(
        model: ScoreModel,
        adopted: List<RulePlacement>,
        startMillis: Long,
        endMillis: Long,
        out: MutableList<Triple<TaskId, Pair<Long, Long>, TaskId?>>,
    ) {
        val sorted = adopted.filter { model.indexOf.containsKey(it.taskId) && it.endMillis > startMillis }.sortedBy { it.startMillis }
        for ((k, p) in sorted.withIndex()) {
            val start =
                if (k == 0 && p.startMillis > startMillis && p.startMillis - startMillis <= ADOPT_SKEW_MILLIS) startMillis
                else maxOf(p.startMillis, startMillis)
            val end = minOf(p.endMillis, endMillis)
            if (end <= start) continue
            val cuts = (listOf(start) + p.alternativeSpans.map { it.fromMillis }.filter { it in (start + 1) until end } + end).sorted()
            for (i in 0 until cuts.size - 1) {
                val a = cuts[i]
                val b = cuts[i + 1]
                val alternative = p.alternativeSpans.lastOrNull { it.fromMillis <= a }?.taskId ?: p.alternativeTaskId
                for (w in model.wallIntervals(model.uAt(a), model.uAt(b))) {
                    if (!w.fixed) out += Triple(p.taskId, w.startMillis to w.endMillis, alternative)
                }
            }
        }
    }

    /**
     * the rule state input along the timeline — a
     * sequence of pieces, each either constant or moving continuously, separated by the instants it changes at.
     */
    interface RuleStates {
        /** `R` at [x], right-continuous: at a discrete switch, the state switched TO. */
        fun at(x: Long): List<PlanTask>

        /** The first instant after [x] where the piece `R` is on changes, or null when it never does. */
        fun nextChange(x: Long): Long?

        /** Whether `R` moves over `[x, nextChange(x))` (a transition) rather than holding. */
        fun movingAt(x: Long): Boolean
    }

    /** One placed panel: who, when, and the alternative schedule inside it. */
    data class Placement(
        val taskId: TaskId,
        val startMillis: Long,
        val endMillis: Long,
        val alternative: TaskId?,
        val alternativeSpans: List<AlternativeSpan>,
    )

    /**
     * What a fill returns: the placements, the repeating part of the rules when they repeat, what the extra passes
     * did ([report]) and the score of the continuation that was searched ([cost], null when nothing was searched).
     * [idle] is the schedulable time between the start and the horizon the rules leave to NOBODY — a decision like a
     * placement (`docs/scheduler/scheduler requirements.md` requires no task anywhere), told apart from a stretch nobody may
     * run in, which is not on the schedulable clock at all.
     */
    class Result(
        val placements: List<Placement>,
        val cycle: ScheduleCycle?,
        val report: SearchReport = SearchReport(),
        val cost: Double? = null,
        val idle: List<TaskTimeRange> = emptyList(),
        /** What [Input.checked] costs over the schedule found ([ScheduleOptimizer.over]); null where it may not be laid, or none was given. */
        val over: Double? = null,
    )

    /**
     * The schedulable wall time of `[startMillis, endMillis)` outside every pre-placed task that [placements] leave
     * to nobody — what [Result.idle] reports, read off the placements themselves so every way a fill answers (a
     * search, an unrolled cycle, a peer's adopted runs) reports it the same way.
     */
    private fun idleSpans(model: ScoreModel, placements: List<Placement>, startMillis: Long, endMillis: Long): List<TaskTimeRange> {
        if (endMillis <= startMillis) return emptyList()
        val taken = placements.filter { it.endMillis > startMillis && it.startMillis < endMillis }.sortedBy { it.startMillis }
        val out = ArrayList<TaskTimeRange>()
        for (w in model.wallIntervals(model.uAt(startMillis), model.uAt(endMillis))) {
            if (w.fixed) continue
            var a = maxOf(w.startMillis, startMillis)
            val b = minOf(w.endMillis, endMillis)
            for (p in taken) {
                if (p.endMillis <= a) continue
                if (p.startMillis >= b) break
                if (p.startMillis > a) out += TaskTimeRange(a, p.startMillis)
                a = maxOf(a, p.endMillis)
            }
            if (a < b) out += TaskTimeRange(a, b)
        }
        return out
    }

    /**
     * The walk over the rule state (see the class doc): stretch by stretch where it holds, decision by decision where
     * it moves, each placed under the rule state in force there with everything placed before it as the frozen past.
     */
    /**
     * A test seam: every input a fill is run on (`RuleEngineShadowTest` hands it to the rule engine to compare the two
     * schedulers on a real account). Null in the app.
     */
    internal var observeInput: ((Input) -> Unit)? = null

    fun run(input: Input): Result {
        if (input.instant) org.example.project.perf.InstantTrace.mark("ScheduleFill.run start")
        observeInput?.invoke(input)
        val states = input.ruleStates?.let(::readOncePerInstant) ?: return runSegment(input)
        if (input.unrollOnly) return runSegment(input.copy(ruleState = states.at(input.startMillis)))
        // `docs/scheduler/scheduler requirements.md` § *expected result from a specific example*: the targets are matched in
        // every window, a window's target being the presence ratio target evolution integrated over it. So the rule states
        // along the timeline are ONE evolution of the score's targets, and the fill is one search under it — not a walk
        // deciding each stretch under the state at its own instant, which no window reads.
        val from = input.startMillis - input.lookbackMillis
        val to = maxOf(input.horizonMillis, input.searchUntilMillis ?: input.horizonMillis)
        val evolution = evolutionOf(states, from, to, if (input.instant) INSTANT_EVOLUTION_STEPS else EVOLUTION_STEPS)
        val tasks = tasksAlong(states, input.startMillis, evolution.edges)
        val changesAhead = evolution.edges.any { it > input.startMillis && it < to }
        val result = runSegment(
            input.copy(ruleState = tasks, evolution = evolution, cycle = input.cycle.takeIf { !changesAhead }),
        )
        return if (changesAhead) Result(result.placements, null, result.report, result.cost, result.idle, result.over) else result
    }

    /**
     * [states] with `R(x)` read once per instant for this fill: the model's tasks ([tasksAlong]) and the evolution
     * ([evolutionOf]) both read it at every edge, and one read is the whole tree's priorities at that instant.
     */
    private fun readOncePerInstant(states: RuleStates): RuleStates = object : RuleStates {
        private val read = HashMap<Long, List<PlanTask>>()

        override fun at(x: Long): List<PlanTask> = read.getOrPut(x) { states.at(x) }

        override fun nextChange(x: Long): Long? = states.nextChange(x)

        override fun movingAt(x: Long): Boolean = states.movingAt(x)
    }

    /** Wall time a moving stretch of the rule states is sampled at, at least ([evolutionOf]). */
    private const val EVOLUTION_STEP_MILLIS: Long = 15 * 60_000L

    /**
     * At most this many steps sample one moving stretch for the big scheduler ([evolutionOf]). 2026-12-20, two tasks under
     * `abs(cos(x^2))` and its complement over a week: 96 steps (one per 1.75 h) left the 3-hour windows 0.15 off their
     * target on average, 960 (the 15-min floor) 0.08 — the shares follow the target only as finely as it is sampled.
     */
    private const val EVOLUTION_STEPS: Long = 960

    /**
     * The instantaneous scheduler's ([Input.instant]): R86's 0.1 s holds before the shares' precision — 960 steps made a
     * week's instant plan of those two tasks 4 times slower (17 → 67 ms), 96 keep it at the constant targets' order.
     */
    private const val INSTANT_EVOLUTION_STEPS: Long = 96

    /**
     * [states] over `[from, to]` as the score's [ScoreModel.Evolution]: every instant they change at, and a moving
     * stretch sampled in steps (the target of a step is the state at its start).
     */
    fun evolutionOf(states: RuleStates, from: Long, to: Long, steps: Long = EVOLUTION_STEPS): ScoreModel.Evolution {
        val edges = ArrayList<Long>()
        var x = from
        var guard = 0
        while (x < to && guard++ < 10_000) {
            val next = states.nextChange(x)
            val end = minOf(next ?: to, to)
            if (states.movingAt(x) && end > x) {
                val step = maxOf(EVOLUTION_STEP_MILLIS, (end - x) / steps)
                var t = x + step
                while (t < end) {
                    edges += t
                    t += step
                }
            }
            if (next == null || next >= to) break
            edges += next
            x = next
        }
        return ScoreModel.Evolution(edges) { t -> states.at(t).associate { it.id to it.priority } }
    }

    /** The tasks of the model: the state at [at], in its tie order, then any task a later state adds. */
    private fun tasksAlong(states: RuleStates, at: Long, edges: List<Long>): List<PlanTask> {
        val tasks = ArrayList(states.at(at))
        val seen = tasks.mapTo(HashSet()) { it.id }
        for (e in edges) if (e > at) for (t in states.at(e)) if (seen.add(t.id)) tasks += t
        return tasks
    }

    /**
     * One search over `[startMillis, horizonMillis)` under [Input.ruleState] (and [Input.evolution] where the targets
     * move along it).
     */
    private fun runSegment(input: Input): Result {
        input.budget.checkAbandoned()
        val from = input.startMillis - input.lookbackMillis
        val emitEnd = input.horizonMillis
        val to = maxOf(emitEnd, input.searchUntilMillis ?: emitEnd)
        if (emitEnd <= input.startMillis) return Result(emptyList(), input.cycle)
        val raw = ArrayList<Triple<TaskId, Pair<Long, Long>, TaskId?>>()
        val tasks = input.ruleState
        if (tasks.isEmpty()) return Result(emptyList(), null)
        // § *Quantities by a date*: counted from this fill's start, what its history served before it included.
        val quantities = quantitiesAt(input)
        val ruleStateHash = if (quantities.isEmpty()) tasks.hashCode() else 31 * tasks.hashCode() + quantities.hashCode()

        // The instantaneous scheduler with a script in force to repair ([InstantSchedule.repair], R86, R96): what the
        // script in force may still hold, laid as it is, the rest given by the instant schedule's ruled policy — on a model
        // from this fill's start, no past replayed, nothing scored. Only where the user's totals of time are new to that
        // script does the instant schedule below plan it as before: a set of rules the user customized may miss the pace.
        val repairable = input.adopted
        if (input.instant && repairable != null && (quantities.isEmpty() && input.windowGoals.isEmpty() || input.sameRules)) {
            org.example.project.perf.InstantTrace.mark("fill: repair")
            val model = modelOf(input, quantities, input.startMillis, to)
            val emitU = model.uAt(emitEnd)
            val empty = input.leftEmpty.mapNotNull { r ->
                val a = model.uAt(maxOf(r.startEpochMillis, input.startMillis))
                val b = model.uAt(r.endEpochMillis)
                if (b <= a + ScoreModel.EPS) null else ScheduleOptimizer.Run(ScoreModel.IDLE, a, b, -1)
            }
            val lost = ArrayList<Double>()
            val before = adoptedRuns(model, repairable, input.startMillis, alternatives = true, pulledBack = empty.isEmpty(), lost = lost)
            val runs =
                InstantSchedule(model).repair(
                    model.cursor(model.uAt(input.startMillis)),
                    wholeAgain(model, input, before, lost, empty) + empty,
                    emitU,
                    forcedFirst = input.forcedFirst?.let { model.indexOf[it] } ?: -1,
                    refusedFirst = input.refusedFirst?.let { model.indexOf[it] } ?: -1,
                    among = firstAmong(input, model),
                    breakMillis = input.breakMillis.toDouble(),
                )
            emit(model, runs, raw, emitU)
            val laid = group(raw)
            return Result(laid, null, idle = idleSpans(model, laid, input.startMillis, emitEnd))
        }

        // `docs/invariants/scheduler.md` § *One device plans*: another device of the account searched; lay its runs —
        // when they are a legal continuation HERE. The peer planned over its own environment; a stretch it had a break
        // in that this device does not (a gap here, which is not a decision to leave it to nobody), or a period only
        // this device has that turns the task away, makes its runs no answer on this timeline. Then this device plans for itself, the peer's
        // runs competing as a seed, exactly as a device with no rules does.
        var adoptedSeed: List<RulePlacement>? = null
        input.adopted?.let { adopted ->
            val model = modelOf(input, quantities, from, to)
            val cursor = replay(model, input.history, input.startMillis)
            val among = firstAmong(input, model)
            if (ScheduleOptimizer(model).isLegalContinuation(cursor, adoptedRuns(model, adopted, input.startMillis), model.uAt(emitEnd), among)) {
                layAdopted(model, adopted, input.startMillis, emitEnd, raw)
                val laid = group(raw)
                return Result(laid, input.cycle, idle = idleSpans(model, laid, input.startMillis, emitEnd))
            }
            adoptedSeed = adopted
        }

        // The rules already repeat: unroll them, if nothing they did not see has changed.
        val cycle = input.cycle
        if (cycle != null && adoptedSeed == null && input.windowGoals.isEmpty() && input.quantities.none { it.toMillis > input.startMillis } && cycle.ruleStateHash == ruleStateHash && input.forcedFirst == null &&
            input.refusedFirst == null && linePoints(input).isEmpty() && cycle.anchorMillis <= input.startMillis
        ) {
            val modelFrom = minOf(from, cycle.anchorMillis)
            val model = modelOf(input, quantities, modelFrom, to)
            val unrolled = unroll(model, cycle, model.uAt(input.startMillis), model.uAt(emitEnd))
            if (unrolled != null) {
                emit(model, unrolled.first, raw, model.uAt(emitEnd))
                val laid = group(raw)
                return Result(laid, unrolled.second, idle = idleSpans(model, laid, input.startMillis, emitEnd))
            }
        }

        if (input.unrollOnly) return Result(emptyList(), input.cycle)

        val model = modelOf(input, quantities, from, to)
        val line = (input.nowMillis ?: input.startMillis).coerceIn(from, input.startMillis)
        val joined = joinAt(input, quantities, model, line)
        val cursor = carryOn(model, joined.cursor, input.history, line, input.startMillis)
        // The result's own continuation from x competes as a seed where this fill starts at the line (an extension
        // carries on its kept head instead): the search keeps it unless it finds better from the same state.
        val joinSeed = if (line == input.startMillis) joined.continuation.filter { it.toU > cursor.u + ScoreModel.EPS } else emptyList()
        val forcedFirst = input.forcedFirst?.let { model.indexOf[it] } ?: -1
        val refusedFirst = input.refusedFirst?.let { model.indexOf[it] } ?: -1
        val among = firstAmong(input, model)
        // Past the limit the rules may not grow: the search stops there, and what lies beyond is the repetition —
        // exact when the runs repeat, the closest approximate one when they do not.
        val limit = input.repeatBeyondMillis
        // § *Quantities by a date*: the search reaches the end of every quantity — a repetition unrolled before it would
        // not keep it.
        // (and a goal over any window is kept where the search went: what is repeated was not asked)
        val approximate = limit != null && emitEnd >= limit && input.windowGoals.isEmpty() && input.quantities.none { it.toMillis > limit }
        val searchUntil = if (approximate) model.uAt(limit!!) else model.uEnd
        val emitU = model.uAt(emitEnd)
        val engineSeed = ruleEngineSeed(input, among)
        val seeds = (listOf(joinSeed) + (input.seeds + listOfNotNull(adoptedSeed, engineSeed)).map { seedRuns(model, it, input.startMillis) })
            .filter { it.isNotEmpty() }
        val checked = input.checked?.let { seedRuns(model, it, input.startMillis) }.orEmpty()
        if (input.found != null) return Result(emptyList(), null, over = ScheduleOptimizer(model).over(cursor, checked, seedRuns(model, input.found, input.startMillis), among))
        // § *Two paces*, the instant schedule: the score's policy, ruled and rolled by parts, nothing searched.
        if (input.instant) {
            val runs = InstantSchedule(model).plan(cursor, emitU, forcedFirst, refusedFirst, among)
            emit(model, runs, raw, emitU)
            val laid = group(raw)
            return Result(laid, null, idle = idleSpans(model, laid, input.startMillis, emitEnd))
        }
        // The platform solver is resolved only for a fill given search time: on the desktop, resolving it loads
        // OR-Tools' native library (~1 s once), which a display fill on the UI thread must never pay.
        val optimizer = ScheduleOptimizer(model, solver = if (input.budget.granted()) platformScheduleSolver() else null)
        var plan = optimizer.plan(cursor, searchUntil, forcedFirst, refusedFirst, input.alternatives, seeds, input.budget, among, checked)
        var settled = if (input.windowGoals.isEmpty()) settle(model, plan.runs, ruleStateHash, approximate, emitU) else plan.runs to null
        if (settled.second == null && searchUntil < model.uEnd - ScoreModel.EPS) {
            // Nothing repeats here (the environment ahead is not uniform): the search has to reach the horizon itself.
            plan = optimizer.plan(cursor, model.uEnd, forcedFirst, refusedFirst, input.alternatives, seeds + listOf(plan.runs), input.budget, among, checked)
            settled = plan.runs to null
        }
        emit(model, settled.first, raw, emitU)
        val laid = group(raw)
        val over = input.checked?.let { optimizer.over(cursor, checked, plan.runs, among) }
        return Result(laid, settled.second, plan.report, plan.cost, idleSpans(model, laid, input.startMillis, emitEnd), over)
    }

    /** The score of [input] over `[fromMillis, toMillis)`. */
    private fun modelOf(input: Input, quantities: List<PlanQuantity>, fromMillis: Long, toMillis: Long): ScoreModel =
        ScoreModel(
            input.ruleState, input.blocks, windowsFor(input.periods, input.ruleState, fromMillis, toMillis), fromMillis, toMillis,
            input.minimumWeight, quantities, input.minimumTierOffset, evolution = input.evolution, given = input.given,
            windowGoals = input.windowGoals.map { WindowGoals.at(it, input.history, input.startMillis) },
        )

    /**
     * `docs/scheduler/scheduler requirements.md`: *"A set of rules that is impossible to satisfy is refused."* The most
     * each of [input]'s quantities can have, read off the model the search itself builds ([ScoreModel.quantityMost]) —
     * the same periods, blocks and history, so what is refused is exactly what the plan could not give.
     */
    fun quantityMost(input: Input): List<Long> {
        val quantities = quantitiesAt(input)
        if (quantities.isEmpty() || input.ruleState.isEmpty()) return quantities.map { it.servedMillis }
        val from = input.startMillis - input.lookbackMillis
        val to = maxOf(input.horizonMillis, input.startMillis + 1)
        val model = modelOf(input, quantities, from, to)
        return quantities.indices.map { model.quantityMost(it).toLong() }
    }

    /**
     * [Input.quantities] counted from [Input.startMillis]: a fill that starts after the now-line (an extension keeps a
     * head) adds what its [Input.history] served the quantity's tasks between the instant it was counted from and here.
     */
    private fun quantitiesAt(input: Input): List<PlanQuantity> = input.quantities.map { q ->
        val from = maxOf(q.fromMillis, q.countFromMillis)
        val until = minOf(input.startMillis, q.toMillis)
        val extra =
            if (until <= from) 0L
            else input.history.filter { it.taskId in q.members }.sumOf { (minOf(it.endMillis, until) - maxOf(it.startMillis, from)).coerceAtLeast(0L) }
        q.copy(countFromMillis = maxOf(q.countFromMillis, input.startMillis), servedMillis = q.servedMillis + extra)
    }

    /**
     * [adopted] as runs on [model]'s clock, read exactly as [layAdopted] lays them (the first run pulled back onto the
     * line within [ADOPT_SKEW_MILLIS] — not where the user left some of it empty), so the legality asked of them is the
     * legality of what would be laid. [lost] is told how long of each is not on that clock: under a break there is now.
     */
    private fun adoptedRuns(
        model: ScoreModel,
        adopted: List<RulePlacement>,
        startMillis: Long,
        alternatives: Boolean = false,
        pulledBack: Boolean = true,
        lost: MutableList<Double>? = null,
    ): List<ScheduleOptimizer.Run> {
        val sorted = adopted.filter { model.indexOf.containsKey(it.taskId) && it.endMillis > startMillis }.sortedBy { it.startMillis }
        return sorted.mapIndexedNotNull { k, p ->
            val task = model.indexOf.getValue(p.taskId)
            val start =
                if (pulledBack && k == 0 && p.startMillis > startMillis && p.startMillis - startMillis <= ADOPT_SKEW_MILLIS) startMillis
                else maxOf(p.startMillis, startMillis)
            val a = model.uAt(start)
            val b = model.uAt(p.endMillis)
            if (b <= a + ScoreModel.EPS) null
            else {
                lost?.add(p.endMillis - start - (b - a))
                ScheduleOptimizer.Run(task, a, b, if (alternatives) p.alternativeTaskId?.let { model.indexOf[it] } ?: -1 else -1)
            }
        }
    }

    /**
     * [runs], those of the plan laid again, on the clock of the breaks there are now: one that a break has come over goes on for as long
     * as it [lost] there — as far as its minimum, and as the one after it has more than its own. Not into what is left [empty].
     */
    private fun wholeAgain(
        model: ScoreModel, input: Input, runs: List<ScheduleOptimizer.Run>, lost: List<Double>, empty: List<ScheduleOptimizer.Run>,
    ): List<ScheduleOptimizer.Run> {
        fun lostBy(k: Int): Double = if (model.tasks[runs[k].task].id in input.mayBeInTheBreaks) 0.0 else lost[k]
        if (input.asWritten || runs.indices.none { lostBy(it) > ScoreModel.EPS }) return runs
        // The pieces from the [i]th on are one run up to this one: those a break is between, or was.
        fun lastOf(i: Int): Int {
            var k = i
            while (k + 1 < runs.size && runs[k + 1].task == runs[i].task && runs[k + 1].fromU <= runs[k].toU + input.breakMillis) k++
            return k
        }
        val out = ArrayList(runs)
        var reached = Double.NEGATIVE_INFINITY
        var i = 0
        while (i < runs.size) {
            val k = lastOf(i)
            val task = runs[i].task
            val end = runs[k].toU
            val missing = minOf((i..k).sumOf(::lostBy), model.minimum[task] - (end - maxOf(runs[i].fromU, reached)))
            val next = runs.getOrNull(k + 1)
            reached = end
            if (missing > ScoreModel.EPS && next != null && model.fixedAt(end) < 0) {
                val spare = (runs[lastOf(k + 1)].toU - next.fromU - model.minimum[next.task]).coerceAtLeast(0.0)
                val most = minOf(model.runLimit(task, end), model.nextFixedStart(end), empty.filter { it.fromU >= end - ScoreModel.EPS }.minOfOrNull { it.fromU } ?: model.uEnd)
                reached = minOf(end + missing, maxOf(next.fromU, end) + spare, most).coerceAtLeast(end)
                if (reached > end + ScoreModel.EPS) out[k] = runs[k].copy(toU = reached)
            }
            i = k + 1
        }
        return out
    }

    /** A seed's placements as runs on [model]'s clock from [startMillis]; tasks the model does not know are dropped. */
    private fun seedRuns(model: ScoreModel, placements: List<RulePlacement>, startMillis: Long): List<ScheduleOptimizer.Run> =
        placements.asSequence()
            .filter { it.endMillis > startMillis }
            .mapNotNull { p ->
                val task = model.indexOf[p.taskId] ?: return@mapNotNull null
                val a = model.uAt(maxOf(p.startMillis, startMillis))
                val b = model.uAt(p.endMillis)
                if (b <= a + ScoreModel.EPS) null
            else ScheduleOptimizer.Run(task, a, b, -1)
            }
            .sortedBy { it.fromU }
            .toList()

    // ----- `docs/scheduler_score.md` § *The rules repeat* ----------------------------------------------

    /** The longest repetition looked for, in task runs — the limit that keeps a set of rules from growing heavy. */
    const val MAX_CYCLE_RUNS: Int = 64

    /** How many repetitions in a row make a cycle. */
    const val CYCLE_COPIES: Int = 3

    /**
     * The runs at the end of a continuation, which see the horizon and are never part of a repetition — at least
     * [HORIZON_RUNS], and the search slides back up to one period and [HORIZON_SLACK_RUNS] more, because how far back
     * the horizon bends the search depends on the lookahead, not on a fixed count.
     */
    private const val HORIZON_RUNS: Int = 2
    private const val HORIZON_SLACK_RUNS: Int = 8

    /** Two run lengths this close are one length (the clock is in millis). */
    private const val SAME_RUN_MILLIS: Double = 1.0

    /** The piece [u] is in when it is uniform to the model's end (no pre-placed task, no later edge), else -1. */
    private fun uniformPieceToEnd(model: ScoreModel, u: Double): Int {
        val p = model.pieceAt(u)
        if (p < 0 || model.pieceFixed[p] != -1) return -1
        return if (model.pieceUStart[p] + model.pieceULen[p] >= model.uEnd - ScoreModel.EPS) p else -1
    }

    /**
     * One task's uninterrupted run: [ScheduleOptimizer.Run]s `from until to` of [runs], which the alternative
     * annotation may have split. Repetition is judged on these — the task and how long it runs — because where the
     * bisection places a split inside a run is resolved only to a minute and need not land on the same instant in
     * every copy.
     */
    private class TaskRun(val from: Int, val to: Int, val task: Int, val fromU: Double, val toU: Double)

    private fun taskRuns(runs: List<ScheduleOptimizer.Run>): List<TaskRun> {
        val out = ArrayList<TaskRun>()
        var i = 0
        while (i < runs.size) {
            var j = i + 1
            while (j < runs.size && runs[j].task == runs[i].task && kotlin.math.abs(runs[j].fromU - runs[j - 1].toU) <= ScoreModel.EPS) j++
            out += TaskRun(i, j, runs[i].task, runs[i].fromU, runs[j - 1].toU)
            i = j
        }
        return out
    }

    /**
     * The continuation [runs] as the rules return it: when it settles into a repetition — the smallest sequence of
     * at most [MAX_CYCLE_RUNS] task runs seen [CYCLE_COPIES] times in a row, back to back, over a stretch whose
     * environment is uniform to the end — everything after the last copy is that copy again (the runs the search
     * laid against the horizon are replaced), and the last copy is returned as the cycle.
     *
     * When it does not and [approximate] is set — the fill has reached the materialization ceiling, the limit on how
     * heavy the rules may grow — the repetition is the APPROXIMATE one of [approximateCopy] instead.
     */
    private fun settle(
        model: ScoreModel,
        runs: List<ScheduleOptimizer.Run>,
        ruleStateHash: Int,
        approximate: Boolean,
        emitU: Double,
    ): Pair<List<ScheduleOptimizer.Run>, ScheduleCycle?> {
        val groups = taskRuns(runs)
        // The first run is the line's own decision (a forced start, a run in progress) and the last ones see the
        // horizon; neither can be part of what repeats.
        val last = groups.size - HORIZON_RUNS
        for (p in 1..MAX_CYCLE_RUNS) {
            if (last - CYCLE_COPIES * p < 1) break
            fun repeatsUntil(end: Int): Boolean = (end - (CYCLE_COPIES - 1) * p until end).all { i ->
                val a = groups[i]
                val b = groups[i - p]
                a.task == b.task && a.task >= 0 &&
                    kotlin.math.abs((a.toU - a.fromU) - (b.toU - b.fromU)) <= SAME_RUN_MILLIS &&
                    kotlin.math.abs(a.fromU - groups[i - 1].toU) <= ScoreModel.EPS
            }
            val end = (last downTo maxOf(1 + CYCLE_COPIES * p, last - p - HORIZON_SLACK_RUNS)).firstOrNull { repeatsUntil(it) } ?: continue
            return repeatCopy(model, runs, groups, end - CYCLE_COPIES * p, end - p, end, ruleStateHash, exact = true, emitU) ?: (runs to null)
        }
        if (!approximate) return runs to null
        val window = approximateCopy(model, groups, last - HORIZON_SLACK_RUNS) ?: return runs to null
        return repeatCopy(model, runs, groups, window.first, window.first, window.last + 1, ruleStateHash, exact = false, emitU) ?: (runs to null)
    }

    /**
     * The runs with everything from task run [end] on replaced by task runs `copyFrom until end` repeated, and that
     * copy as the cycle — or null when the environment from task run [uniformFrom] to the end is not uniform, or a
     * task of the copy may not run there.
     */
    private fun repeatCopy(
        model: ScoreModel,
        runs: List<ScheduleOptimizer.Run>,
        groups: List<TaskRun>,
        uniformFrom: Int,
        copyFrom: Int,
        end: Int,
        ruleStateHash: Int,
        exact: Boolean,
        emitU: Double,
    ): Pair<List<ScheduleOptimizer.Run>, ScheduleCycle>? {
        val piece = uniformPieceToEnd(model, groups[uniformFrom].fromU)
        if (piece < 0 || model.pieceUStart[piece] > groups[uniformFrom].fromU + ScoreModel.EPS) return null
        val copy = runs.subList(groups[copyFrom].from, groups[end - 1].to)
        if (copy.any { it.task < 0 || !model.permitted(it.task, model.pieceUStart[piece]) }) return null
        // The anchor must be a repetition that starts before what is emitted ends, so the next extension (which
        // starts there) can unroll it; the search's margin past the horizon may have found the copy beyond it.
        val copyLength = copy.last().toU - copy[0].fromU
        var anchorU = copy[0].fromU
        while (anchorU > emitU + ScoreModel.EPS && anchorU - copyLength >= model.pieceUStart[piece] - ScoreModel.EPS) anchorU -= copyLength
        val cycle =
            ScheduleCycle(
                anchorMillis = model.wallStartAt(anchorU),
                runs = copy.map { r ->
                    CycleRun(model.taskId(r.task), r.toU - r.fromU, if (r.alternative >= 0) model.taskId(r.alternative) else null)
                },
                ruleStateHash = ruleStateHash,
                environmentHash = model.pieceMult[piece].contentHashCode(),
                exact = exact,
            )
        val tail = unrollRuns(model, cycle, copy.map { it.task }, copy.map { it.alternative }, copy[0].fromU, groups[end].fromU)
        return (runs.subList(0, groups[end].from) + tail) to cycle
    }

    /**
     * `docs/scheduler_score.md` § *The rules repeat*, the limit: **the task runs ending at [end] that, repeated, come
     * closest to the target shares** — a window between `Θ` and `2Θ` of schedulable time (`Θ` being the window in
     * which every task can be matched), scored by the squared gap between each task's share of the window and its
     * target at the window's start, plus one whole unit when the window would repeat into the same task it ends
     * with. Null when no such window exists before [end].
     */
    private fun approximateCopy(model: ScoreModel, groups: List<TaskRun>, end: Int): IntRange? {
        if (end < 2) return null
        val theta = model.theta
        var best: IntRange? = null
        var bestScore = Double.POSITIVE_INFINITY
        val served = DoubleArray(model.n)
        var start = end - 1
        while (start >= 1 && end - start <= MAX_CYCLE_RUNS) {
            val g = groups[start]
            if (g.task < 0 || kotlin.math.abs(groups[start + 1].fromU - g.toU) > ScoreModel.EPS && start + 1 < end) break
            served[g.task] += g.toU - g.fromU
            val length = groups[end - 1].toU - g.fromU
            if (length > 2.0 * theta) break
            if (length >= theta) {
                val target = model.targetAt(g.fromU)
                var score = 0.0
                for (i in 0 until model.n) {
                    val d = served[i] / length - target[i]
                    score += d * d
                }
                if (groups[end - 1].task == g.task) score += 1.0
                if (score < bestScore - ScheduleOptimizer.TIE) {
                    bestScore = score
                    best = start until end
                }
            }
            start--
        }
        return best
    }

    /**
     * The runs [cycle] gives from [fromU] to the model's end, with the cycle rebased onto its last repetition
     * starting inside them — or null when it no longer holds here: its tasks are gone, its anchor is outside the
     * model, or the environment from the anchor on is not the uniform one it repeated over.
     */
    fun unroll(model: ScoreModel, cycle: ScheduleCycle, fromU: Double, emitU: Double = model.uEnd): Pair<List<ScheduleOptimizer.Run>, ScheduleCycle>? {
        if (cycle.runs.isEmpty() || cycle.lengthMillis <= ScoreModel.EPS) return null
        if (cycle.anchorMillis < model.fromMillis || cycle.anchorMillis >= model.toMillis) return null
        val tasks = cycle.runs.map { model.indexOf[it.taskId] ?: return null }
        val alternatives = cycle.runs.map { r -> r.alternativeTaskId?.let { model.indexOf[it] ?: return null } ?: -1 }
        val anchorU = model.uAt(cycle.anchorMillis)
        val piece = uniformPieceToEnd(model, anchorU)
        if (piece < 0 || model.pieceMult[piece].contentHashCode() != cycle.environmentHash) return null
        if (tasks.any { !model.permitted(it, anchorU) }) return null
        val runs = unrollRuns(model, cycle, tasks, alternatives, anchorU, fromU)
        // Rebase onto the last whole repetition that starts before what is emitted ends, so the next unroll (an
        // extension starting there) walks no further than one extension.
        val length = cycle.lengthMillis
        val end = minOf(emitU, model.uEnd)
        // The last repetition starting strictly BEFORE the end: when the span is an exact number of repetitions, the
        // one "starting" at the end starts nothing that is emitted, so it is the one before it.
        val reps = (kotlin.math.ceil((end - anchorU) / length - ScoreModel.EPS / length).toLong() - 1L).coerceAtLeast(0L)
        val lastStart = anchorU + reps * length
        val rebased = if (lastStart < end - ScoreModel.EPS && reps > 0) cycle.copy(anchorMillis = model.wallStartAt(lastStart)) else cycle
        return runs to rebased
    }

    /** The runs of [cycle] (anchored at [anchorU]) from [fromU] to the model's end. */
    private fun unrollRuns(
        model: ScoreModel,
        cycle: ScheduleCycle,
        tasks: List<Int>,
        alternatives: List<Int>,
        anchorU: Double,
        fromU: Double,
    ): List<ScheduleOptimizer.Run> {
        val out = ArrayList<ScheduleOptimizer.Run>()
        val length = cycle.lengthMillis
        var reps = kotlin.math.floor((fromU - anchorU) / length).toLong().coerceAtLeast(0L)
        if (anchorU + reps * length > fromU + ScoreModel.EPS) reps--
        var u = anchorU + reps.coerceAtLeast(0L) * length
        var k = 0
        while (u < model.uEnd - ScoreModel.EPS) {
            val to = u + cycle.runs[k].lengthMillis
            if (to > fromU + ScoreModel.EPS) {
                out += ScheduleOptimizer.Run(tasks[k], maxOf(u, fromU), minOf(to, model.uEnd), alternatives[k])
            }
            u = to
            k = (k + 1) % cycle.runs.size
        }
        return out
    }

    /** The placements of [runs] up to [untilU]: their wall stretches outside pre-placed tasks, each with its alternative. */
    private fun emit(
        model: ScoreModel,
        runs: List<ScheduleOptimizer.Run>,
        out: MutableList<Triple<TaskId, Pair<Long, Long>, TaskId?>>,
        untilU: Double = model.uEnd,
    ) {
        for (r in runs) {
            if (r.fromU >= untilU - ScoreModel.EPS) break
            // Time left to nobody is placed as nothing: it is [Result.idle].
            if (r.task == ScoreModel.IDLE) continue
            val id = model.taskId(r.task)
            val alt = if (r.alternative >= 0) model.taskId(r.alternative) else null
            for (w in model.wallIntervals(r.fromU, minOf(r.toU, untilU))) {
                if (w.fixed) continue
                out += Triple(id, w.startMillis to w.endMillis, alt)
            }
        }
    }

    /** Fuse contiguous stretches of one task into one placement, keeping where the alternative changes. */
    private fun group(raw: List<Triple<TaskId, Pair<Long, Long>, TaskId?>>): List<Placement> {
        val out = ArrayList<Placement>()
        for ((id, span, alt) in raw.sortedBy { it.second.first }) {
            val last = out.lastOrNull()
            if (last != null && last.taskId == id && last.endMillis == span.first) {
                val inForce = last.alternativeSpans.lastOrNull()?.taskId ?: last.alternative
                val spans = if (inForce == alt) last.alternativeSpans else last.alternativeSpans + AlternativeSpan(span.first, alt)
                out[out.size - 1] = last.copy(endMillis = span.second, alternativeSpans = spans)
            } else {
                out += Placement(id, span.first, span.second, alt, emptyList())
            }
        }
        return out
    }

    /**
     * How far the result without the past is laid out to decide x ([joinFromScratch]): three of the longest ordinary
     * task windows `Θ` (its rhythm, twice over, with room to choose x in the first half), between 2 h and a day — and at
     * least the longest period `τ_i` of a RARE task (up to [JOIN_REACH_CAP_MILLIS]), so x can put off a task due every few
     * weeks that the past served well (an ordinary task's period is inside the rhythm already: a longer x range there let
     * each extension's x restart the low-share tasks' clocks, `ScheduleSimulationTest` 2026-12-19); in wall time doubled for the nights and breaks in it.
     */
    fun joinSpanMillis(model: ScoreModel): Long {
        val theta = if (model.theta.isFinite() && model.theta > 0.0) model.theta else 2 * HOUR_MILLIS.toDouble()
        val rhythm = (3.0 * theta).coerceIn(2.0 * HOUR_MILLIS, 24.0 * HOUR_MILLIS)
        var period = 0.0
        for (i in 0 until model.n) {
            if (model.share[i] > 0.0 && model.tau[i].isFinite() && model.tau[i] > ScoreModel.RARE_AFTER_MILLIS) period = maxOf(period, model.tau[i])
        }
        return 2L * maxOf(rhythm, minOf(period, JOIN_REACH_CAP_MILLIS.toDouble())).toLong()
    }

    private const val HOUR_MILLIS: Long = 3_600_000L

    /** The longest stretch x is chosen over ([joinSpanMillis]). */
    private const val JOIN_REACH_CAP_MILLIS: Long = 45L * 24 * HOUR_MILLIS

    /** The result without the past, joined at [lineMillis] ([join]). */
    private fun joinAt(input: Input, quantities: List<PlanQuantity>, model: ScoreModel, lineMillis: Long): Join {
        val scratch = modelOf(input, quantities, lineMillis, lineMillis + joinSpanMillis(model))
        return org.example.project.perf.Perf.measure("fill.join") { join(model, input.history, lineMillis, scratch, joinPlanner(scratch)) }
    }

    /**
     * What a plan of [input] made at the line goes on from, which is all it knows of the past, with the model it is on: for a schedule
     * that is calculated ([EqualTasks]).
     */
    fun joinedAtLine(input: Input): Pair<ScoreModel, ScoreCursor> {
        val model = modelOf(input, emptyList(), input.startMillis - input.lookbackMillis, input.horizonMillis)
        return model to joinAt(input, emptyList(), model, input.startMillis).cursor
    }

    /** The planner of the result without the past over [scratch]: the window rules alone ([ScheduleOptimizer.windowPlan]). */
    private fun joinPlanner(scratch: ScoreModel): (ScoreCursor, Double) -> List<ScheduleOptimizer.Run> =
        { c, until -> ScheduleOptimizer(scratch).windowPlan(c, until) }

    /**
     * `docs/scheduler/scheduler requirements.md` § *expected result from a specific example*: *"If the past already has
     * tasks, in this specific context, we take the result without taking them into account, decide a window [x, inf) of it from the past tasks
     * and place it at the now line."*
     *
     * - **The result without the past** is [fromScratch]: planned from [atMillis] by [planner] on a cursor whose windows
     *   start there ([ScoreCursor.windowsU]), over [joinSpanMillis] of wall time (a model of its own, so a fill that only
     *   reaches twenty minutes ahead still sees the result's rhythm).
     * - **x is decided from the past** by the same requirement, every window counted: each candidate — a run start of the
     *   result, or a point inside a run of the task the line is standing in, as far into it as that run already is — is
     *   laid after the real past ([replay], its windows reaching back over it) for half the result, and the one whose
     *   windows, those crossing the line included, match the ratios best is kept (the earliest on a tie).
     * - **Placed at the line**: the cursor returned has the result's lags at x and windows as old as x, so the search from
     *   it continues that result; the past keeps only what is not a matter of windows — the run in progress
     *   (criterion 2, `docs/invariants/scheduler.md` § *The frozen past includes the block the line is STANDING IN*)
     *   and what the quantities served.
     */
    fun joinFromScratch(
        model: ScoreModel,
        history: List<PlanBlock>,
        atMillis: Long,
        fromScratch: ScoreModel,
        planner: (ScoreCursor, Double) -> List<ScheduleOptimizer.Run>,
    ): ScoreCursor = join(model, history, atMillis, fromScratch, planner).cursor

    /** [joinFromScratch]'s cursor, and the result's own runs from x placed at the line ([Join.continuation]). */
    class Join(val cursor: ScoreCursor, val continuation: List<ScheduleOptimizer.Run>)

    fun join(
        model: ScoreModel,
        history: List<PlanBlock>,
        atMillis: Long,
        fromScratch: ScoreModel,
        planner: (ScoreCursor, Double) -> List<ScheduleOptimizer.Run>,
    ): Join {
        val real = replay(model, history, atMillis)
        val uNow = real.u
        val hasPast = history.any { b ->
            b.taskId != null && model.indexOf.containsKey(b.taskId) && b.endMillis > model.fromMillis && b.startMillis < atMillis
        }
        fun placed(from: ScoreCursor?, age: Double): ScoreCursor {
            val size = real.lag.size
            return ScoreCursor(
                from?.lag?.copyOf() ?: DoubleArray(size), DoubleArray(size) { uNow }, uNow, real.run, real.runLen, 0.0, uNow,
                real.qServed.copyOf(), DoubleArray(real.tiers.size), windowsU = uNow - age,
                m1 = from?.m1?.copyOf() ?: DoubleArray(size), m2 = from?.m2?.copyOf() ?: DoubleArray(size),
                gEnds = real.gEnds.copyOf(), gBegun = real.gBegun.copyOf(),
            )
        }
        if (!hasPast || fromScratch.n != model.n) return Join(placed(null, 0.0), emptyList())
        val start = fromScratch.cursor(0.0)
        val result = planner(start, fromScratch.uEnd).filter { it.toU > it.fromU + ScoreModel.EPS }
        if (result.isEmpty()) return Join(placed(null, 0.0), emptyList())
        val span = result.last().toU / 2.0
        val found = ArrayList<Double>()
        found += 0.0
        for (r in result) if (r.fromU <= span) found += r.fromU
        if (real.run >= 0) for (r in result) {
            val inside = r.fromU + real.runLen
            if (r.task == real.run && inside < r.toU - ScoreModel.EPS && inside <= span) found += inside
        }
        val candidates = found.distinct().sorted()
        var best: DoubleArray? = null
        var bestX = 0.0
        for (x in candidates) {
            val c = real.copy()
            for (r in result) {
                if (r.toU <= x + ScoreModel.EPS) continue
                if (r.fromU >= x + span) break
                model.serve(c, r.task, uNow + minOf(r.toU, x + span) - x)
            }
            model.chargeShortfall(c)
            model.settle(c, uNow + span)
            val score = model.scoreOf(c)
            if (Scores.better(score, best)) {
                best = score
                bestX = x
            }
        }
        val at = start.copy()
        for (r in result) {
            if (r.fromU >= bestX - ScoreModel.EPS) break
            fromScratch.serve(at, r.task, minOf(r.toU, bestX))
        }
        fromScratch.settle(at, bestX)
        // The requirement places the result's [x, ∞) at the line: its own runs from x, on the line's clock.
        val continuation = ArrayList<ScheduleOptimizer.Run>()
        for (r in result) {
            if (r.toU <= bestX + ScoreModel.EPS) continue
            continuation += ScheduleOptimizer.Run(r.task, uNow + maxOf(r.fromU, bestX) - bestX, uNow + r.toU - bestX, -1)
        }
        return Join(placed(at, bestX), continuation)
    }

    /**
     * [cursor], joined at the now line [lineMillis], carried on through what [history] lays from there to [atMillis]:
     * the plan already made from the join, served as it is (time it gives nobody, nobody's), and rebased there.
     */
    fun carryOn(model: ScoreModel, cursor: ScoreCursor, history: List<PlanBlock>, lineMillis: Long, atMillis: Long): ScoreCursor {
        if (atMillis <= lineMillis) return cursor
        val c = cursor.copy()
        for (b in history.sortedWith(compareBy({ it.startMillis }, { it.endMillis }))) {
            val s = maxOf(b.startMillis, lineMillis)
            val e = minOf(b.endMillis, atMillis)
            if (e <= s) continue
            val us = model.uAt(s)
            val ue = model.uAt(e)
            if (ue <= c.u + ScoreModel.EPS) continue
            if (us > c.u + ScoreModel.EPS) model.serve(c, -1, us)
            model.serve(c, b.taskId?.let { model.indexOf[it] } ?: -1, ue)
        }
        val end = model.uAt(atMillis)
        if (end > c.u + ScoreModel.EPS) model.serve(c, -1, end)
        return model.rebase(c)
    }

    /**
     * The frozen past on the schedulable clock: every lag and the run in progress at [atMillis], from lag zero at
     * the model's start. Schedulable time the past gave to no task counts as nobody's service.
     */
    fun replay(model: ScoreModel, history: List<PlanBlock>, atMillis: Long): ScoreCursor {
        val cursor = model.cursor(0.0)
        val end = model.uAt(atMillis)
        for (b in history.sortedWith(compareBy({ it.startMillis }, { it.endMillis }))) {
            val s = maxOf(b.startMillis, model.fromMillis)
            val e = minOf(b.endMillis, atMillis)
            if (e <= s) continue
            val us = model.uAt(s)
            val ue = model.uAt(e)
            if (ue <= cursor.u + ScoreModel.EPS) continue
            if (us > cursor.u + ScoreModel.EPS) model.serve(cursor, -1, us)
            val task = b.taskId?.let { model.indexOf[it] } ?: -1
            model.serve(cursor, task, ue)
        }
        if (end > cursor.u + ScoreModel.EPS) model.serve(cursor, -1, end)
        return model.rebase(cursor)
    }

    /**
     * The zero-width periods restricting the line's own instant: `[startMillis, startMillis]`, end closed. `windowsFor`
     * never turns one into a window — it covers no time — so this is the only place it is read.
     */
    private fun linePoints(input: Input): List<RestrictivePeriod> =
        input.periods.filter {
            it.kind.isNotEmpty() && it.closedEnd && it.startMillis == input.startMillis && it.endMillis == input.startMillis
        }

    /**
     * modes 2 & 3: *"$now line$ must be covered by the period
     * 'no on-screen task'"* — at the line's INSTANT, a zero-width period ([linePoints]). The tasks that may be the first
     * run from it: those the kinds covering that instant leave a non-zero multiplier. Empty — no restriction — when no
     * such period is there; and [ScheduleOptimizer.firstOptions] lets anybody run when nobody in the set may (the
     * README's *"or no task if none have such resilience"* is a no-task of zero length).
     *
     * It restricts the first run and never CUTS it. The cover was once `[now, now + 1)`: a one-millisecond window,
     * whose edge the search decides at like any other, so a resilient task got exactly one millisecond and an
     * on-screen task the rest — and since time passing never re-plans, an away line then swept on-screen tasks the
     * display refuses to draw or bank: an away stretch left empty where the away plan had tasks to run.
     */
    fun firstAmong(input: Input, model: ScoreModel): Set<Int> {
        val points = linePoints(input)
        if (points.isEmpty()) return emptySet()
        val window = PlanWindow.of(input.startMillis, input.startMillis, points.map { it.kind }.toSet(), model.tasks)
        val allowed = (0 until model.n).filterTo(HashSet()) { window.allows(model.tasks[it].id) }
        // Restricting nobody is no restriction: the first run is then left to the search like any other.
        return if (allowed.size == model.n) emptySet() else allowed
    }

    /**
     * The restrictive periods as multiplier windows for [tasks]: the timeline is cut at every period edge and each
     * stretch carries the SET of kinds covering it, so two overlapping periods of one kind are one restriction and
     * two of different kinds multiply ([PeriodKinds.multiplier]) — and the tasks some of them name: who may not be there
     * ([RestrictivePeriod.without]), and who must ([RestrictivePeriod.only]), in the order the periods are given in.
     */
    /**
     * *"The timeline is infinite forward
     * and backward"* — **how far back the frozen past has to be replayed for the lags at the line to be the ones the
     * score defines**, in wall millis, because that is what the model is built over.
     *
     * A lag forgets over its own task's window `tau_i = max(M_i, 1min)/pi_i`, so replaying from a cutoff rather than
     * from the beginning of time gets exactly `L_i(cutoff)*e^(-d/tau_i)` wrong: the whole lag standing at the cutoff,
     * re-seeded at zero by [replay]. The window is therefore measured in `Theta = max tau_i`
     * ([ScoreModel.thetaOf]) and **on the schedulable clock the rest of the score is measured on** — at [windows]
     * `* Theta` the dropped lag is down to `e^(-`[windows]`)` of itself. Hence the walk below: a stretch that refuses
     * every task is not on that clock ([ScoreModel]'s own reading), so it buys the window no lag at all and the walk
     * has to reach past it.
     *
     * A flat 168 h of WALL time is what shipped, and it made every task whose share is under about `M_i/168h`
     * (0.3 % for a 30-minute minimum — a task that runs once a fortnight) start every re-plan from a lag of zero: a
     * three-day pre-placed block ending nine days ago read as *starved by twelve minutes* instead of over-served by
     * thirty-three hours, and the task was placed at the line instead of not for weeks.
     *
     * [capMillis] is the one approximation that remains, and it is what keeps a pathological tree — a leaf at a
     * near-zero share has an enormous `tau` — from making a fill cost O(total history) (docs/invariants/display-hot-path.md). [floorMillis] is
     * what every ordinary account gets, since its `Theta` is hours.
     */
    fun pastLookbackMillis(
        tasks: List<PlanTask>,
        periods: List<RestrictivePeriod>,
        nowMillis: Long,
        windows: Double,
        floorMillis: Long,
        capMillis: Long,
    ): Long {
        if (tasks.isEmpty()) return floorMillis
        // (each task reads its own past back to 4 λ_i, `docs/scheduler_score.md` § *How far back*, 2026-11-07: λ_i ≥ τ_i,
        // so this covers the lag's 4 τ_i the previous reading asked for, and the compensation's reach too)
        val need = windows * ScoreModel.readBackOf(tasks)
        if (need <= floorMillis.toDouble()) return floorMillis
        if (need >= capMillis.toDouble()) return capMillis
        val earliest = nowMillis - capMillis
        val blocked = windowsFor(periods, tasks, earliest, nowMillis)
            .filter { w -> tasks.none { w.allows(it.id) } }
            .sortedByDescending { it.startMillis }
        var remaining = need
        var cursor = nowMillis
        for (w in blocked) {
            val end = minOf(w.endMillis ?: nowMillis, cursor)
            val start = maxOf(w.startMillis, earliest)
            if (end <= start) continue
            val open = (cursor - end).toDouble()
            if (open >= remaining) break
            remaining -= open
            cursor = start
        }
        return (nowMillis - cursor + remaining).toLong().coerceIn(floorMillis, capMillis)
    }

    fun windowsFor(periods: List<RestrictivePeriod>, tasks: List<PlanTask>, fromMillis: Long, toMillis: Long): List<PlanWindow> {
        val relevant = periods.filter { it.kind.isNotEmpty() && it.endMillis > fromMillis && it.startMillis < toMillis }
        if (relevant.isEmpty()) return emptyList()
        val edges = HashSet<Long>()
        for (p in relevant) {
            edges += maxOf(p.startMillis, fromMillis)
            edges += minOf(p.endMillis, toMillis)
        }
        val sorted = edges.sorted()
        val byStart = relevant.withIndex().sortedBy { it.value.startMillis }
        val active = ArrayList<IndexedValue<RestrictivePeriod>>()
        var next = 0
        val out = ArrayList<PlanWindow>()
        // What a window gives each task is a function of the kinds over it alone: read once per set of kinds, not once per
        // stretch — a week of 20s breaks is hundreds of stretches of the same few sets, each read for every task (R86:
        // 17 % of an instant fill on a 336-task account, 2026-12-11).
        val byKinds = HashMap<Triple<Set<String>, List<OnlyTasks>, Set<TaskId>>, PlanWindow>()
        for (k in 0 until sorted.size - 1) {
            val a = sorted[k]
            val b = sorted[k + 1]
            while (next < byStart.size && byStart[next].value.startMillis <= a) active += byStart[next++]
            active.removeAll { it.value.endMillis <= a }
            val kinds = active.mapTo(HashSet()) { it.value.kind }
            if (kinds.isEmpty()) continue
            val only =
                if (PeriodKinds.ONLY_TASKS !in kinds) emptyList()
                else active.filter { it.value.only != null }.sortedBy { it.index }.mapNotNull { it.value.only }.distinct()
            val without =
                if (PeriodKinds.NO_TASKS !in kinds) emptySet() else active.flatMapTo(HashSet()) { it.value.without }
            out += byKinds.getOrPut(Triple(kinds, only, without)) { PlanWindow.of(a, b, kinds, tasks, only, without) }.copy(startMillis = a, endMillis = b)
        }
        return out
    }

}
