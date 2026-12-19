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
    private fun ruleEngineSeed(input: Input, firstOnly: Boolean, among: Set<Int>): List<RulePlacement>? {
        if (!input.ruleEngine || firstOnly || input.instant || !input.budget.granted()) return null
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

    /** How finely the instant a moving rule state changes the first run is located. */
    const val RULE_SWITCH_RESOLUTION_MILLIS: Long = 1_000

    /** How many evenly spaced positions of the line a first run is probed at before the bisection. */
    private const val RULE_SWITCH_PROBES: Int = 32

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
     * placement (`docs/scheduler/scheduler_requirements.md` requires no task anywhere), told apart from a stretch nobody may
     * run in, which is not on the schedulable clock at all.
     */
    class Result(
        val placements: List<Placement>,
        val cycle: ScheduleCycle?,
        val report: SearchReport = SearchReport(),
        val cost: Double? = null,
        val idle: List<TaskTimeRange> = emptyList(),
        /** How far this placed, when it decided less than its horizon (one decision of a moving rule state). */
        internal val endMillis: Long? = null,
        /** The task a moving rule state turned against at [endMillis]: it may not be the next first run. */
        internal val turnedAgainst: TaskId? = null,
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
        val states = input.ruleStates ?: return runSegment(input, firstOnly = false)
        if (input.unrollOnly) return runSegment(input.copy(ruleState = states.at(input.startMillis)), firstOnly = false)
        val placements = ArrayList<Placement>()
        val idle = ArrayList<TaskTimeRange>()
        var history = input.history
        var start = input.startMillis
        var forced = input.forcedFirst
        var refused = input.refusedFirst
        var first: Result? = null
        var cycle: ScheduleCycle? = null
        while (start < input.horizonMillis) {
            // A fill nobody wants any more stops here rather than planning the next stretch of a timeline that has
            // already changed.
            input.budget.checkAbandoned()
            val change = states.nextChange(start)?.takeIf { it < input.horizonMillis }
            val stepEnd = change ?: input.horizonMillis
            val moving = states.movingAt(start)
            val ruleState = states.at(start)
            val searchCeiling = maxOf(input.horizonMillis, input.searchUntilMillis ?: input.horizonMillis)
            // One decision of a moving rule state looks one decision window ahead — the view every published run is
            // decided with ([ScheduleOptimizer.searchMarginMillis]) — rather than the whole reach: the score's discount
            // has forgotten what lies further, and searching it again for every run of a transition cost 30 times a fill.
            val margin = ScheduleOptimizer.searchMarginMillis(ruleState)
            val emitUntil = if (moving) minOf(stepEnd, start + margin) else stepEnd
            val step = input.copy(
                startMillis = start,
                horizonMillis = emitUntil,
                lookbackMillis = input.lookbackMillis + (start - input.startMillis),
                ruleState = ruleState,
                history = history,
                forcedFirst = forced,
                refusedFirst = refused,
                // The rule state in force here ALONE, searched past its own end: what lies beyond is its hypothetical
                // future, whose backward compensation reaches back into this stretch.
                searchUntilMillis =
                    if (moving) maxOf(emitUntil, minOf(emitUntil + margin, searchCeiling))
                    else maxOf(stepEnd, searchCeiling),
            )
            var result = runSegment(step, firstOnly = moving)
            var until = result.endMillis ?: emitUntil
            if (until <= start) {
                // A decision that placed nothing (cannot happen on a well-formed model): never loop on it.
                result = runSegment(step, firstOnly = false)
                until = emitUntil
            }
            if (first == null) first = result
            placements += result.placements
            idle += result.idle
            history = history + result.placements.map { PlanBlock(it.taskId, it.startMillis, it.endMillis) }
            forced = null
            refused = result.turnedAgainst
            // The rules repeat only where one rule state holds to the end.
            cycle = if (!moving && change == null && until >= input.horizonMillis) result.cycle else null
            start = until
        }
        val head = first ?: return Result(emptyList(), null)
        return Result(placements, cycle, head.report, head.cost, idle)
    }

    /**
     * One rule state ([Input.ruleState]) over `[startMillis, horizonMillis)`. With [firstOnly], only the first decision
     * is placed — the first free run, ended where [Input.ruleStates] turns against it — and [Result.endMillis] says
     * where the next one is taken.
     */
    private fun runSegment(input: Input, firstOnly: Boolean): Result {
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
        // from this fill's start, no past replayed, nothing scored. Only where the user's totals of time must be counted
        // from the past does the instant schedule below plan it as before: a set of rules the user customized may miss
        // the 0.1 s (R86).
        val repairable = input.adopted
        if (input.instant && !firstOnly && repairable != null && quantities.isEmpty()) {
            org.example.project.perf.InstantTrace.mark("fill: repair")
            val model =
                ScoreModel(tasks, input.blocks, windowsFor(input.periods, tasks, input.startMillis, to), input.startMillis, to, input.minimumWeight, quantities, input.minimumTierOffset)
            val emitU = model.uAt(emitEnd)
            val runs =
                InstantSchedule(model).repair(
                    model.cursor(model.uAt(input.startMillis)),
                    adoptedRuns(model, repairable, input.startMillis, alternatives = true),
                    emitU,
                    forcedFirst = input.forcedFirst?.let { model.indexOf[it] } ?: -1,
                    refusedFirst = input.refusedFirst?.let { model.indexOf[it] } ?: -1,
                    among = firstAmong(input, model),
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
            val model = ScoreModel(tasks, input.blocks, windowsFor(input.periods, tasks, from, to), from, to, input.minimumWeight, quantities, input.minimumTierOffset)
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
        if (cycle != null && adoptedSeed == null && input.quantities.none { it.toMillis > input.startMillis } && cycle.ruleStateHash == ruleStateHash && input.forcedFirst == null &&
            input.refusedFirst == null && linePoints(input).isEmpty() && cycle.anchorMillis <= input.startMillis
        ) {
            val modelFrom = minOf(from, cycle.anchorMillis)
            val model = ScoreModel(tasks, input.blocks, windowsFor(input.periods, tasks, modelFrom, to), modelFrom, to, input.minimumWeight, quantities, input.minimumTierOffset)
            val unrolled = unroll(model, cycle, model.uAt(input.startMillis), model.uAt(emitEnd))
            if (unrolled != null) {
                emit(model, unrolled.first, raw, model.uAt(emitEnd))
                val laid = group(raw)
                return Result(laid, unrolled.second, idle = idleSpans(model, laid, input.startMillis, emitEnd))
            }
        }

        if (input.unrollOnly) return Result(emptyList(), input.cycle)

        val model = ScoreModel(tasks, input.blocks, windowsFor(input.periods, tasks, from, to), from, to, input.minimumWeight, quantities, input.minimumTierOffset)
        val cursor = replay(model, input.history, input.startMillis)
        val forcedFirst = input.forcedFirst?.let { model.indexOf[it] } ?: -1
        val refusedFirst = input.refusedFirst?.let { model.indexOf[it] } ?: -1
        val among = firstAmong(input, model)
        // Past the limit the rules may not grow: the search stops there, and what lies beyond is the repetition —
        // exact when the runs repeat, the closest approximate one when they do not.
        val limit = input.repeatBeyondMillis
        // § *Quantities by a date*: the search reaches the end of every quantity — a repetition unrolled before it would
        // not keep it.
        val approximate = limit != null && emitEnd >= limit && input.quantities.none { it.toMillis > limit }
        val searchUntil = if (approximate) model.uAt(limit!!) else model.uEnd
        val emitU = model.uAt(emitEnd)
        val engineSeed = ruleEngineSeed(input, firstOnly, among)
        val seeds = (input.seeds + listOfNotNull(adoptedSeed, engineSeed)).map { seedRuns(model, it, input.startMillis) }.filter { it.isNotEmpty() }
        // § *Two paces*, the instant schedule: the score's policy, ruled and rolled by parts, nothing searched.
        if (input.instant && !firstOnly) {
            val runs = InstantSchedule(model).plan(cursor, emitU, forcedFirst, refusedFirst, among)
            emit(model, runs, raw, emitU)
            val laid = group(raw)
            return Result(laid, null, idle = idleSpans(model, laid, input.startMillis, emitEnd))
        }
        // The platform solver is resolved only for a fill given search time: on the desktop, resolving it loads
        // OR-Tools' native library (~1 s once), which a display fill on the UI thread must never pay.
        val optimizer = ScheduleOptimizer(model, solver = if (input.budget.granted()) platformScheduleSolver() else null)
        var plan = optimizer.plan(cursor, searchUntil, forcedFirst, refusedFirst, seeds = seeds, budget = input.budget, firstAmong = among)
        var settled = settle(model, plan.runs, ruleStateHash, approximate, emitU)
        if (settled.second == null && searchUntil < model.uEnd - ScoreModel.EPS) {
            // Nothing repeats here (the environment ahead is not uniform): the search has to reach the horizon itself.
            plan = optimizer.plan(cursor, model.uEnd, forcedFirst, refusedFirst, seeds = seeds + listOf(plan.runs), budget = input.budget, firstAmong = among)
            settled = plan.runs to null
        }
        if (firstOnly) {
            // The moving rule state may turn against the first run only where nothing else decided it.
            val probe = input.ruleStates.takeIf { forcedFirst < 0 && refusedFirst < 0 && among.isEmpty() }
            val decision = firstDecision(input, model, settled.first, emitEnd, probe)
            emit(model, decision.head, raw, model.uAt(decision.cut))
            val laid = group(raw)
            return Result(
                laid, null, plan.report, plan.cost, idleSpans(model, laid, input.startMillis, decision.cut),
                endMillis = decision.cut,
                turnedAgainst = decision.turnedAgainst,
            )
        }
        emit(model, settled.first, raw, emitU)
        val laid = group(raw)
        return Result(laid, settled.second, plan.report, plan.cost, idleSpans(model, laid, input.startMillis, emitEnd))
    }

    /**
     * `docs/scheduler/scheduler_requirements.md`: *"A set of rules that is impossible to satisfy is refused."* The most
     * each of [input]'s quantities can have, read off the model the search itself builds ([ScoreModel.quantityMost]) —
     * the same periods, blocks and history, so what is refused is exactly what the plan could not give.
     */
    fun quantityMost(input: Input): List<Long> {
        val quantities = quantitiesAt(input)
        if (quantities.isEmpty() || input.ruleState.isEmpty()) return quantities.map { it.servedMillis }
        val from = input.startMillis - input.lookbackMillis
        val to = maxOf(input.horizonMillis, input.startMillis + 1)
        val model = ScoreModel(
            input.ruleState, input.blocks, windowsFor(input.periods, input.ruleState, from, to), from, to,
            input.minimumWeight, quantities, input.minimumTierOffset,
        )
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
     * line within [ADOPT_SKEW_MILLIS]), so the legality asked of them is the legality of what would be laid.
     */
    private fun adoptedRuns(model: ScoreModel, adopted: List<RulePlacement>, startMillis: Long, alternatives: Boolean = false): List<ScheduleOptimizer.Run> {
        val sorted = adopted.filter { model.indexOf.containsKey(it.taskId) && it.endMillis > startMillis }.sortedBy { it.startMillis }
        return sorted.mapIndexedNotNull { k, p ->
            val task = model.indexOf.getValue(p.taskId)
            val start =
                if (k == 0 && p.startMillis > startMillis && p.startMillis - startMillis <= ADOPT_SKEW_MILLIS) startMillis
                else maxOf(p.startMillis, startMillis)
            val a = model.uAt(start)
            val b = model.uAt(p.endMillis)
            if (b <= a + ScoreModel.EPS) null
            else ScheduleOptimizer.Run(task, a, b, if (alternatives) p.alternativeTaskId?.let { model.indexOf[it] } ?: -1 else -1)
        }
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

    /** One decision of a moving rule state: the runs up to [cut], and the task turned against there (if any). */
    private class Decision(val cut: Long, val head: List<ScheduleOptimizer.Run>, val turnedAgainst: TaskId?)

    /**
     * The first decision of [runs]: the pre-placed pieces before it, then the first free run (a task's, or one left to
     * nobody) to its end — or to where [states] turns against it, when given.
     */
    private fun firstDecision(
        input: Input,
        model: ScoreModel,
        runs: List<ScheduleOptimizer.Run>,
        emitEnd: Long,
        states: RuleStates?,
    ): Decision {
        val firstIndex = runs.indexOfFirst { model.fixedAt(it.fromU) < 0 && model.wallEndAt(it.toU) > input.startMillis }
        if (firstIndex < 0) return Decision(emitEnd, runs, null)
        if (states != null && runs[firstIndex].task >= 0) {
            ruleStateSwitch(input, model, runs, emitEnd, states::at)?.let { (cut, head) ->
                return Decision(cut, head, model.taskId(runs[firstIndex].task))
            }
        }
        var lastIndex = firstIndex
        while (lastIndex + 1 < runs.size && runs[lastIndex + 1].task == runs[firstIndex].task &&
            abs(runs[lastIndex + 1].fromU - runs[lastIndex].toU) <= ScoreModel.EPS && model.fixedAt(runs[lastIndex + 1].fromU) < 0
        ) lastIndex++
        return Decision(minOf(model.wallEndAt(runs[lastIndex].toU), emitEnd), runs.subList(0, lastIndex + 1), null)
    }

    /**
     * *"When $now line$ is between two rule states, the
     * rule state being applied is the one found at this moment in the transition."* The runs were searched under
     * `R(start)`; as the line moves through the FIRST free run, `R` moves with it, and where the best first run under
     * `R(x)` — the run so far being the frozen past — is no longer this task, the rules switch there.
     *
     * The earliest such `x` (probed at [RULE_SWITCH_PROBES] positions of the emitted run, then bisected to
     * [RULE_SWITCH_RESOLUTION_MILLIS]) and the runs up to it, or null when the run is never turned against. What follows
     * the cut is planned under `R(cut)` by the walk ([run]).
     */
    private fun ruleStateSwitch(
        input: Input,
        model: ScoreModel,
        runs: List<ScheduleOptimizer.Run>,
        emitEnd: Long,
        ruleStateAt: (Long) -> List<PlanTask>,
    ): Pair<Long, List<ScheduleOptimizer.Run>>? {
        val firstIndex = runs.indexOfFirst { model.fixedAt(it.fromU) < 0 }
        // A first run of nobody holds no task for the moving rule state to turn against.
        if (firstIndex < 0 || runs[firstIndex].task < 0) return null
        // The whole task run (consecutive pieces of one task), bounded by what is emitted.
        var lastIndex = firstIndex
        while (lastIndex + 1 < runs.size && runs[lastIndex + 1].task == runs[firstIndex].task &&
            abs(runs[lastIndex + 1].fromU - runs[lastIndex].toU) <= ScoreModel.EPS && model.fixedAt(runs[lastIndex + 1].fromU) < 0
        ) lastIndex++
        val first = runs[firstIndex]
        val taskId = model.taskId(first.task)
        val runStart = model.wallStartAt(first.fromU)
        val runEnd = minOf(model.wallEndAt(runs[lastIndex].toU), emitEnd)
        if (runEnd - runStart <= RULE_SWITCH_RESOLUTION_MILLIS) return null
        val prefixHistory = runs.subList(0, firstIndex).filter { it.task >= 0 }.flatMap { r ->
            model.wallIntervals(r.fromU, r.toU).map { PlanBlock(model.taskId(r.task), it.startMillis, it.endMillis) }
        }

        // Does the best first run at wall instant [x], under R(x), leave [taskId]?
        fun switchesAt(x: Long): Boolean {
            val tasks = ruleStateAt(x)
            val idx = tasks.indexOfFirst { it.id == taskId }
            if (idx < 0) return true
            val probe = ScoreModel(tasks, input.blocks, windowsFor(input.periods, tasks, model.fromMillis, model.toMillis), model.fromMillis, model.toMillis, input.minimumWeight, quantitiesAt(input), input.minimumTierOffset)
            val at = replay(probe, input.history + prefixHistory + PlanBlock(taskId, runStart, x), x)
            if (!probe.permitted(idx, at.u)) return true
            val eval = ScheduleOptimizer(probe).evaluate(at, probe.uEnd) ?: return false
            if (eval.fixed >= 0) return false
            val k = eval.choose()
            return k >= 0 && eval.candidates[k] != idx
        }

        val step = maxOf(RULE_SWITCH_RESOLUTION_MILLIS, (runEnd - runStart) / RULE_SWITCH_PROBES)
        var lo = runStart
        var hi: Long? = null
        var x = runStart + step
        while (x < runEnd) {
            if (switchesAt(x)) {
                hi = x
                break
            }
            lo = x
            x += step
        }
        var cut = hi ?: return null
        while (cut - lo > RULE_SWITCH_RESOLUTION_MILLIS) {
            val mid = lo + (cut - lo) / 2
            if (switchesAt(mid)) cut = mid else lo = mid
        }
        val cutU = model.uAt(cut)
        if (cutU <= first.fromU + ScoreModel.EPS) return null
        val head = runs.subList(0, lastIndex + 1).mapNotNull { r ->
            if (r.fromU >= cutU - ScoreModel.EPS) null else r.copy(toU = minOf(r.toU, cutU))
        }
        return cut to head
    }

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
     * two of different kinds multiply ([PeriodKinds.multiplier]).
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
        val byStart = relevant.sortedBy { it.startMillis }
        val active = ArrayList<RestrictivePeriod>()
        var next = 0
        val out = ArrayList<PlanWindow>()
        // What a window gives each task is a function of the kinds over it alone: read once per set of kinds, not once per
        // stretch — a week of 20s breaks is hundreds of stretches of the same few sets, each read for every task (R86:
        // 17 % of an instant fill on a 336-task account, 2026-12-11).
        val byKinds = HashMap<Set<String>, PlanWindow>()
        for (k in 0 until sorted.size - 1) {
            val a = sorted[k]
            val b = sorted[k + 1]
            while (next < byStart.size && byStart[next].startMillis <= a) active += byStart[next++]
            active.removeAll { it.endMillis <= a }
            val kinds = active.mapTo(HashSet()) { it.kind }
            if (kinds.isEmpty()) continue
            out += byKinds.getOrPut(kinds) { PlanWindow.of(a, b, kinds, tasks) }.copy(startMillis = a, endMillis = b)
        }
        return out
    }

}
