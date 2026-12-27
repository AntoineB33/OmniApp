package org.example.project.scheduler.domain

import kotlinx.datetime.TimeZone
import org.example.project.scheduler.model.HiddenPanel
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange

/**
 * The timeline is the overlap of hidden levels, the **tm_levels** (first stated in the since-removed
 * `docs/scheduler_input_requirements.md`): *"What is in the timeline is the result of the overlap of those tm_levels,
 * applying them from top to bottom, ignoring those that are incompatible with the higher tm_levels."* And
 * *"If the user adds an element, then removes it, the state of
 * the line is the same as before the addition. If the user moves some elements, then moves them back to their
 * original place, the state of the line is the same as before the move."* — the model of `line_manager.py`: the
 * elements stacked in the order they were placed, the rules read off that stack, never written into it.
 *
 * The blocks a hand placed each stand where their dates put them ([Order]): on top when the block is placed ([placed]),
 * and again whenever a hand moves, resizes or shares it ([stated]) — the newest edit wins, whichever device it was made on.
 * [settle] is the overlap: the blocks are applied from the newest edit to the oldest, and the part of one that cannot share
 * its stretch with what is already applied is HIDDEN ([HiddenPanel])
 * rather than cut away — so it is back the moment what stood over it has gone. Nothing is ever destroyed by placing a
 * block, and nothing about the stack depends on where a block has been.
 *
 * **Incompatible** is the one question the override rule has always asked ([SchedulerDomain.periodRefuses]) — a
 * period and a task panel cannot share a stretch where the period, or a period the account's combination rules bring
 * with it there ([PeriodKindConfig.closeRegions]), refuses the task — plus one more: under a period of its own kind a
 * period says nothing new, so that part of it is hidden too (*"the included block loses its blue/orange outlines"*);
 * nor does a period stand where the other of it and a removal "x -> no B" refusing it is above. Nor does a block where the
 * rules the user wrote keep it out because of one above ([Rules]).
 * The same holds of a task panel under a panel of its own task. And a task panel above another task's panel hides it
 * unless it was positioned to share the width (Shift, [TaskPanel.tmShare]) or their percentages fit in it ([keepsOut]); two
 * on ONE level — every panel placed before the levels existed — go on sharing the width. Which of the two is above is the
 * order of the edits that positioned them: a task panel dragged onto another goes over it (`docs/scheduler/`: *"the newer
 * one wins"*). A percentage said later is a newer edit too, and moves nobody ([TaskPanel.saidAtMillis]).
 *
 * A block that REPEATS ([isPattern]) is one block, on one level, whose occurrences are all there: each is derived where it is
 * asked for, less what the newer blocks take of it ([occurrences]), and hides what it covers of the older ones as any block does.
 *
 * The bottom level is the scheduler's: what it lays is derived around the timeline this leaves, by every fill, so it
 * needs no piece kept here. Pure — the reducer's calendar commit is the one caller.
 */
object TimelineLevels {
    /** The hidden pieces wholly behind this much of the past are dropped ([purged]): the frozen-history limit. */
    const val HIDDEN_KEEP_MILLIS: Long = 90L * 24L * 60L * 60L * 1000L

    /** No account keeps more hidden pieces than this ([purged]); the ones ending earliest go first. */
    const val MAX_HIDDEN_PANELS: Int = 500

    /** A block longer than this is cut by the occurrences of a pattern no further than [AHEAD_MILLIS] from now: one without an end would be cut for ever. */
    private const val LONG_MILLIS: Long = 31L * 24L * 60L * 60L * 1000L

    /** How far from now the occurrences of a pattern are cut out of a block of [LONG_MILLIS] or more ([settle]). */
    const val AHEAD_MILLIS: Long = 60L * 24L * 60L * 60L * 1000L

    class Settled(val panels: List<TaskPanel>, val hidden: List<HiddenPanel>)

    /**
     * What else than the blocks themselves says which of them stand together: the rules the user wrote ([RulesOnEdits];
     * `docs/scheduler/scheduler requirements.md`: *"Where edits contradict each other, directly or through the rules, the
     * newer one wins"*). Asked of each block, from the top level down.
     */
    interface Rules {
        /** How far apart two blocks can be and contradict each other. */
        val reachMillis: Long

        /** No block is taken yet. */
        fun start()

        /** Of [shown], stretches of [block], where it contradicts the blocks taken. */
        fun against(block: TaskPanel, shown: List<TaskTimeRange>): List<TaskTimeRange>

        /** [block] stands on [shown], above those asked about after it. */
        fun take(block: TaskPanel, shown: List<TaskTimeRange>)
    }

    /**
     * Whether [panel] is a block that stands on a level: one a hand placed, with a length. A break the app conducted is the
     * line's history: it is neither cut by a level nor cuts one.
     */
    fun participates(panel: TaskPanel): Boolean =
        SchedulerDomain.isUserPlaced(panel) && !panel.conductedBreak && !panel.screenBreak && panel.endEpochMillis > panel.startEpochMillis

    /**
     * Whether [panel] is a block that repeats. It is never stored in pieces: its occurrences are derived ([occurrences]), and
     * the panel that carries it, which is the first of them, is among the panels while that one shows whole and among the
     * hidden ones while it does not ([settle]).
     */
    fun isPattern(panel: TaskPanel): Boolean = panel.repeat != null && participates(panel)

    /** Whether [panel] is, whole or a piece of it, a block that stands once: what the levels store in pieces. */
    fun isSingle(panel: TaskPanel): Boolean = panel.repeat == null && participates(panel)

    /** The blocks that repeat, wherever the panel that carries each is ([isPattern]). */
    fun patternsOf(panels: List<TaskPanel>, hidden: List<HiddenPanel>): List<TaskPanel> =
        panels.filter(::isPattern) + hidden.mapNotNull { h -> h.panel.takeIf { !h.record && isPattern(it) } }

    /**
     * What is not the same of the blocks that repeat in [was] and in [now]: one said otherwise, as it was and as it is; of another,
     * the occurrences that left it or came back to it, each whole. What is to be settled again is where these stand ([windowsOf]).
     */
    fun changedPatterns(was: Settled, now: Settled, timeZone: TimeZone): List<TaskPanel> {
        val before = patternsOf(was.panels, was.hidden).associateBy { it.id }
        val after = patternsOf(now.panels, now.hidden).associateBy { it.id }
        fun said(p: TaskPanel) = statementOf(p) + listOf(p.startEpochMillis, p.endEpochMillis, p.layoutWeight, SchedulerDomain.isPinnedByUser(p), p.repeat?.copy(skipped = emptySet()))
        return (before.keys + after.keys).flatMap { id ->
            val a = before[id]
            val b = after[id]
            if (a == null || b == null || said(a) != said(b)) return@flatMap listOfNotNull(a, b)
            val out = a.repeat?.skipped.orEmpty()
            val outNow = b.repeat?.skipped.orEmpty()
            val whole = b.copy(repeat = b.repeat?.copy(skipped = emptySet()))
            ((out - outNow) + (outNow - out)).mapNotNull { PanelRepeats.occurrence(whole, it, timeZone) }
        }
    }

    /** Where [block] stands over `[fromMillis, toMillis)`: once, or each of its occurrences where it repeats. */
    fun spansOf(block: TaskPanel, fromMillis: Long, toMillis: Long, timeZone: TimeZone): List<TaskTimeRange> =
        if (block.repeat != null) PanelRepeats.occurrences(block, fromMillis, toMillis, timeZone, first = 0).map(::spanOf)
        else listOf(spanOf(block)).filter { it.startEpochMillis < toMillis && fromMillis < it.endEpochMillis }

    /** Where an edit is in the order they were made: by its date, then by the level it was given. */
    data class Turn(val at: Long, val level: Int) : Comparable<Turn> {
        override fun compareTo(other: Turn): Int = compareValuesBy(this, other, Turn::at, Turn::level)
    }

    /**
     * **The order the blocks were stated in.** `docs/scheduler/scheduler requirements.md`: *"The line is computed from all the
     * user's edits, kept in the order they were made"* — by the date of each, so it is one order on all the devices of the
     * account, whose levels each counts on its own, and an edit undone or made again is back where it was. A block no build
     * said the date of ([TaskPanel.statedAtMillis]) comes after the dated ones of lower levels: its level is all there is.
     */
    class Order(panels: List<TaskPanel>, hidden: List<HiddenPanel>) {
        // The dated blocks by their level, each with the last date up to it: what an undated one is read by.
        private val dated: List<Turn>

        init {
            val blocks = panels.filter(::participates) + hidden.filterNot { it.record }.map { it.panel }
            var last = Long.MIN_VALUE
            dated =
                if (blocks.all { it.statedAtMillis != null || it.tmLevel == 0 }) emptyList()
                else blocks.mapNotNull { p -> p.statedAtMillis?.let { Turn(it, p.tmLevel) } }.sortedBy { it.level }.map { t -> last = maxOf(last, t.at); Turn(last, t.level) }
        }

        /** When [block] was placed: who is over it, and who under. */
        fun placed(block: TaskPanel): Turn = Turn(block.statedAtMillis ?: dated.lastOrNull { it.level < block.tmLevel }?.at ?: Long.MIN_VALUE, block.tmLevel)

        /** When the last thing was said of [block]: its place, or its percentage. */
        fun newest(block: TaskPanel): Turn = placed(block).let { placed -> block.saidAtMillis?.let { maxOf(placed, Turn(it, block.tmLevel)) } ?: placed }
    }

    /**
     * Over the blocks that are [others], shown or hidden: the level above theirs, and a date after that of every edit there is, what
     * was said of the block itself before included: [at], or later.
     */
    private fun over(panels: List<TaskPanel>, hidden: List<HiddenPanel>, at: Long, others: (TaskPanel) -> Boolean): Turn {
        var level = 0
        var last = Long.MIN_VALUE
        fun see(p: TaskPanel) {
            if (others(p)) level = maxOf(level, p.tmLevel)
            last = maxOf(last, p.statedAtMillis ?: last, p.saidAtMillis ?: last)
        }
        for (p in panels) if (participates(p)) see(p)
        for (h in hidden) if (!h.record) see(h.panel)
        return Turn(if (last >= at) last + 1 else at, level + 1)
    }

    /** [this] placed at [turn]. */
    private fun TaskPanel.placedAt(turn: Turn): TaskPanel = copy(tmLevel = turn.level, statedAtMillis = turn.at)

    /**
     * [panels] with the block [id] — one a hand has just PLACED — above every other block there is, shown
     * or hidden, wherever it stands: the newest edit wins (`docs/scheduler/scheduler requirements.md`), made [at]
     * ([TaskPanel.statedAtMillis]). A block a hand later moves, resizes or sets to share is the newest edit again
     * ([stated]). Above EVERY block, not only the ones it overlaps.
     */
    fun placed(panels: List<TaskPanel>, hidden: List<HiddenPanel>, id: String, at: Long): List<TaskPanel> {
        if (panels.firstOrNull { it.id == id }?.takeIf(::participates) == null) return panels
        val turn = over(panels, hidden, at) { it.id != id && it.tmBlockId != id }
        return panels.map { if (it.id == id) it.placedAt(turn) else it }
    }

    /**
     * [panels] and [hidden] once a hand has stated the panels [ids] name [at]: each was [was] of it, and is what [panels]
     * holds under its id. `docs/scheduler/scheduler requirements.md`: *"The line is computed from all the user's edits, kept
     * in the order they were made … Where edits contradict each other … the newer one wins. An older edit gives way only
     * where, and as long as, it contradicts newer ones"* — so what the hand stated is above every block there is, and
     * nothing else is:
     *
     * - one that stood on no level is PLACED ([placed]);
     * - one MOVED, both ends by as much, or only set to share the width, is its whole block: **a block is ONE element
     *   however the levels cut it** (`line_manager.py`), so every other piece of it, shown or hidden, moves and is raised
     *   with it. Left behind, a piece would come back where the block no longer is;
     * - one RESIZED, or made another task's or another kind's, says something of the interval the hand held and of nothing
     *   else: a block of its own from there. The rest of the block it was cut from — what a newer block stands over — is the
     *   older edit it was, on its own level, less what the hand now says itself. (Raised with it until 2026-12-23, it came
     *   out over the block that is newer than it.)
     * - one given another percentage is the newest edit there is and stands where it stood, over what it was over
     *   ([TaskPanel.saidAtMillis]), its whole block with it: what shares the width with it goes on sharing it, and gives way
     *   to it where the rules say so;
     * - one the user pins or unpins ([SchedulerDomain.isPinnedByUser]) is so whole, and stands where it stood;
     * - one that is to repeat, or to repeat otherwise, is a pattern from there, above the rest; one that repeats no more is its
     *   first occurrence alone, where it stood. An occurrence taken out of a pattern says nothing of the others;
     * - one that stands where and as it was is no edit of the line.
     *
     * Several of them are one gesture — the panels a block is drawn as — and keep their order. [allocate]: the id of a
     * piece of the rest cut in two.
     */
    fun stated(
        panels: List<TaskPanel>, hidden: List<HiddenPanel>, was: Map<String, TaskPanel>, ids: Collection<String>, at: Long, allocate: () -> String,
    ): Settled {
        var out = Settled(panels, hidden)
        val whole = HashSet<String>()
        val held = ids.toHashSet()
        val order = Order(was.values.toList(), hidden)
        for (id in ids.sortedWith(compareBy(nullsLast()) { was[it]?.takeIf(::participates)?.let(order::placed) })) {
            val after = out.panels.firstOrNull { it.id == id }?.takeIf(::participates) ?: continue
            val before = was[id]?.takeIf(::participates)
            val shift = after.startEpochMillis - (before?.startEpochMillis ?: 0L)
            out =
                when {
                    // (made the user's by the percentage given to it: that is said now too)
                    before == null ->
                        Settled(placed(out.panels, out.hidden, id, at).map { if (it.id == id && it.presence != was[id]?.presence) it.copy(saidAtMillis = it.statedAtMillis) else it }, out.hidden)
                    after.taskId != before.taskId || after.restrictiveKind != before.restrictiveKind -> alone(out, after, at, allocate)
                    after.repeat != null && after.repeat.copy(skipped = emptySet()) != before.repeat?.copy(skipped = emptySet()) -> alone(out, after, at, allocate)
                    after.endEpochMillis - before.endEpochMillis != shift -> alone(out, after, at, allocate)
                    shift != 0L || after.tmShare != before.tmShare -> if (whole.add(before.tmBlockId)) carried(out, before.tmBlockId, after, shift, held, at) else out
                    after.presence != before.presence -> {
                        val block = after.tmBlockId
                        if (!whole.add(block)) out
                        else {
                            val said = over(out.panels, out.hidden, at) { it.tmBlockId != block }.at
                            Settled(
                                out.panels.map { if (participates(it) && it.tmBlockId == block) it.copy(saidAtMillis = said) else it },
                                out.hidden.map { if (!it.record && it.panel.tmBlockId == block) it.copy(panel = it.panel.copy(saidAtMillis = said)) else it },
                            )
                        }
                    }
                    SchedulerDomain.isPinnedByUser(after) != SchedulerDomain.isPinnedByUser(before) -> {
                        fun of(p: TaskPanel) = p.copy(pinned = after.pinned, pins = after.pins, periodUnpinned = after.periodUnpinned)
                        Settled(
                            out.panels.map { if (participates(it) && it.tmBlockId == after.tmBlockId) of(it) else it },
                            out.hidden.map { if (!it.record && it.panel.tmBlockId == after.tmBlockId) it.copy(panel = of(it.panel)) else it },
                        )
                    }
                    else -> out
                }
        }
        return out
    }

    /**
     * Every piece of the block [block] with [after], one of them, that a hand moved by [shift]: there, together above
     * every other block, sharing the width as it does and as pinned as it is. [held] stand where the hand put them already.
     */
    private fun carried(from: Settled, block: String, after: TaskPanel, shift: Long, held: Set<String>, at: Long): Settled {
        val turn = over(from.panels, from.hidden, at) { it.tmBlockId != block }
        fun of(p: TaskPanel): TaskPanel {
            val by = if (p.id in held) 0L else shift
            return p.placedAt(turn).copy(
                startEpochMillis = p.startEpochMillis + by, endEpochMillis = p.endEpochMillis + by,
                tmShare = if (p.taskId != null) after.tmShare else p.tmShare, pinned = after.pinned, pins = after.pins, periodUnpinned = after.periodUnpinned,
            )
        }
        return Settled(
            from.panels.map { if (participates(it) && it.tmBlockId == block) of(it) else it },
            from.hidden.map { if (!it.record && it.panel.tmBlockId == block) HiddenPanel(of(it.panel)) else it },
        )
    }

    /** [piece] as a block of its own above every other, and what else there is of the block it was cut from without what it says itself. */
    private fun alone(from: Settled, piece: TaskPanel, at: Long, allocate: () -> String): Settled {
        val block = piece.tmBlockId
        fun ofTheRest(p: TaskPanel) = p.id != piece.id && p.tmBlockId == block
        val rest = from.panels.filter { participates(it) && ofTheRest(it) } + from.hidden.filter { !it.record && ofTheRest(it.panel) }.map { it.panel }
        val placed = piece.placedAt(over(from.panels, from.hidden, at) { it.id != piece.id })
        // The rest is a block still: by the id it had, or, where the hand holds the panel that has it, by that of a piece of it.
        val cut =
            rest.associate { p ->
                p.id to SchedulerDomain.subtractRegions(listOf(spanOf(p)), listOf(spanOf(piece)))
                    .filter { it == spanOf(p) || it.endEpochMillis - it.startEpochMillis >= SchedulerDomain.MIN_MANUAL_ENTRY_MILLIS }
                    .mapIndexed { i, range -> p.copy(id = if (i == 0) p.id else allocate(), startEpochMillis = range.startEpochMillis, endEpochMillis = range.endEpochMillis) }
            }
        // (nothing is left of it: what the hand holds is the block it was; one that repeats is no piece of another)
        val own = if (cut.values.all { it.isEmpty() } && piece.repeat == null) placed else placed.copy(tmOrigin = "")
        val restId = if (block != piece.id) block else cut.values.firstNotNullOfOrNull { it.firstOrNull() }?.id
        fun named(p: TaskPanel) = p.copy(tmOrigin = if (p.id == restId) "" else restId.orEmpty())
        return Settled(
            from.panels.flatMap { p -> if (p.id == piece.id) listOf(own) else cut[p.id]?.takeIf { participates(p) }?.map(::named) ?: listOf(p) },
            from.hidden.flatMap { h -> cut[h.id]?.takeIf { !h.record }?.map { HiddenPanel(named(it)) } ?: listOf(h) },
        )
    }

    /**
     * The overlap of the levels over [windows] — the stretches an edit touched — and over every block reaching into
     * them: [panels] and [hidden] with each such block shown where it is compatible with the levels above it and
     * hidden where it is not. Idempotent, and the very lists it was given where nothing moves.
     *
     * [allocate] hands out the id of a piece that needs a new one (a block cut in two), given that piece without its id; a
     * piece keeps the id it has wherever it can, so settling again writes nothing. [rules]: what the account's own rules say of the blocks.
     *
     * The occurrences of the patterns stand among those blocks, each on its pattern's level, and are not written: what one hides
     * of an older block is hidden in that block, what a newer block takes of one is read again where it is asked for ([occurrences]).
     * Of a pattern, only where the panel that carries it goes is written, whatever [windows] are ([isPattern]).
     */
    fun settle(
        panels: List<TaskPanel>,
        hidden: List<HiddenPanel>,
        tasks: Map<TaskId, Task>,
        config: PeriodKindConfig,
        windows: List<TaskTimeRange>,
        allocate: (TaskPanel) -> String,
        minLength: Long = SchedulerDomain.MIN_MANUAL_ENTRY_MILLIS,
        rules: Rules? = null,
        nowMillis: Long? = null,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Settled {
        val patterns = patternsOf(panels, hidden)
        val blocks = settledSingles(panels, hidden, tasks, config, windows, allocate, minLength, rules, patterns, nowMillis, timeZone)
        if (patterns.isEmpty()) return blocks
        val whole =
            patterns.filter { p ->
                val first = PanelRepeats.idOf(p.id, 0)
                occurrences(blocks.panels, blocks.hidden, tasks, config, p.startEpochMillis, p.endEpochMillis, timeZone)
                    .any { it.panel.id == first && it.shown == listOf(spanOf(p)) }
            }.mapTo(HashSet()) { it.id }
        val covered = blocks.panels.filter { isPattern(it) && it.id !in whole }
        val back = blocks.hidden.filter { !it.record && isPattern(it.panel) && it.id in whole }
        if (covered.isEmpty() && back.isEmpty()) return blocks
        return Settled(blocks.panels - covered.toSet() + back.map { it.panel }, blocks.hidden - back.toSet() + covered.map { HiddenPanel(it) })
    }

    /** [settle] for the blocks that stand once, under and over the occurrences of [patterns]. */
    private fun settledSingles(
        panels: List<TaskPanel>, hidden: List<HiddenPanel>, tasks: Map<TaskId, Task>, config: PeriodKindConfig, windows: List<TaskTimeRange>,
        allocate: (TaskPanel) -> String, minLength: Long, rules: Rules?, patterns: List<TaskPanel>, nowMillis: Long?, timeZone: TimeZone,
    ): Settled {
        val same = Settled(panels, hidden)
        if (windows.isEmpty()) return same
        val shown = panels.filter(::isSingle)
        // A hidden stretch of WORK is no block: the reducer's record pass moves those, and they pass through here, as a pattern does.
        @Suppress("NAME_SHADOWING")
        val hidden = hidden.filter { !it.record && it.panel.repeat == null }.let { blocks -> if (blocks.size == hidden.size) hidden else blocks }
        val others = same.hidden.filter { it.record || it.panel.repeat != null }
        if (shown.isEmpty() && hidden.isEmpty()) return same

        val order = Order(panels, hidden)
        val far = rules?.reachMillis ?: 0L
        var seeds = SchedulerDomain.mergeOccupied(windows.filter { it.endEpochMillis > it.startEpochMillis }.map { widened(it, far) })
        if (seeds.isEmpty()) return same
        var reached: Reached
        var overlap: List<Laid>
        while (true) {
            reached = Reached.of(shown, hidden, seeds)
            if (reached.isEmpty()) return same
            overlap = overlapOf(reached, meeting(reached.blocks, patterns, nowMillis, timeZone), shown, tasks, config, minLength, rules, order)
            if (far == 0L) break
            // A block that shows more or less of itself is as an edit of it for those its rules reach.
            val moved = overlap.flatMap { it.moved() }.map { widened(it, far) }
            if (shown.none { it.id !in reached.shown && touches(it, moved) } && hidden.none { it.id !in reached.hidden && touches(it.panel, moved) }) break
            seeds = SchedulerDomain.mergeOccupied(seeds + moved)
        }

        val usedIds = HashSet<String>()
        panels.forEach { if (it.id !in reached.shown) usedIds += it.id }
        hidden.forEach { if (it.id !in reached.hidden) usedIds += it.id }
        val newShown = ArrayList<TaskPanel>()
        val newHidden = ArrayList<TaskPanel>()
        for ((s, visible, covered) in overlap) {
            val block = s.template.tmBlockId
            fun idFor(range: TaskTimeRange, preferShown: Boolean): String {
                fun pick(shownSide: Boolean): String? =
                    s.members
                        .filter {
                            it.isShown == shownSide && it.panel.id !in usedIds &&
                                it.panel.startEpochMillis < range.endEpochMillis && range.startEpochMillis < it.panel.endEpochMillis
                        }
                        // The block's own id first, so a block made whole again is the object it was.
                        .maxWithOrNull(
                            compareBy<Member> { it.panel.id == block }
                                .thenBy { minOf(it.panel.endEpochMillis, range.endEpochMillis) - maxOf(it.panel.startEpochMillis, range.startEpochMillis) },
                        )
                        ?.panel?.id
                fun fresh() = allocate(s.template.copy(id = "", tmOrigin = block, startEpochMillis = range.startEpochMillis, endEpochMillis = range.endEpochMillis))
                val id = pick(preferShown) ?: block.takeIf { it !in usedIds } ?: pick(!preferShown) ?: generateSequence(::fresh).first { it !in usedIds }
                usedIds += id
                return id
            }
            fun piece(range: TaskTimeRange, id: String): TaskPanel =
                s.template.copy(
                    id = id,
                    startEpochMillis = range.startEpochMillis,
                    endEpochMillis = range.endEpochMillis,
                    tmOrigin = if (id == block) "" else block,
                )
            for (range in visible) newShown += piece(range, idFor(range, preferShown = true))
            for (range in covered) newHidden += piece(range, idFor(range, preferShown = false))
        }

        // In place where a piece keeps its id, appended where it is new — the panel list's order is part of it.
        val shownById = newShown.associateBy { it.id }
        val outPanels = ArrayList<TaskPanel>(panels.size + newShown.size)
        val placed = HashSet<String>()
        for (p in panels) {
            if (p.id !in reached.shown) outPanels += p
            else shownById[p.id]?.let { outPanels += it; placed += it.id }
        }
        newShown.forEach { if (it.id !in placed) outPanels += it }
        val hiddenById = newHidden.associateBy { it.id }
        val outHidden = ArrayList<HiddenPanel>(hidden.size + newHidden.size)
        placed.clear()
        for (h in hidden) {
            if (h.id !in reached.hidden) outHidden += h
            else hiddenById[h.id]?.let { outHidden += if (it == h.panel) h else HiddenPanel(it); placed += it.id }
        }
        newHidden.forEach { if (it.id !in placed) outHidden += HiddenPanel(it) }
        return if (outPanels == panels && outHidden == hidden) same else Settled(outPanels, outHidden + others)
    }

    /** An occurrence of a pattern, whole ([PanelRepeats.occurrences]), and the stretches of it the newer blocks leave. */
    class Occurrence(val panel: TaskPanel, val shown: List<TaskTimeRange>)

    /**
     * **The occurrences of the patterns among [panels] and [hidden] that meet `[fromMillis, toMillis)`**, the first of each included,
     * as the levels leave them: each less what the blocks newer than it take, those of [panels] and the occurrences of the newer
     * patterns, as [settle] would. The older blocks were stored cut by it, so they take nothing. The one reading of where a
     * repeating block is ([PanelRepeats.expand]).
     */
    fun occurrences(
        panels: List<TaskPanel>, hidden: List<HiddenPanel>, tasks: Map<TaskId, Task>, config: PeriodKindConfig,
        fromMillis: Long, toMillis: Long, timeZone: TimeZone,
    ): List<Occurrence> {
        val patterns = patternsOf(panels, hidden)
        val asked = patterns.flatMap { PanelRepeats.occurrences(it, fromMillis, toMillis, timeZone, first = 0) }
        if (asked.isEmpty()) return emptyList()
        // (one that reaches out of what is asked is read where it reaches)
        val all =
            if (patterns.size == 1) asked
            else patterns.flatMap { PanelRepeats.occurrences(it, asked.minOf { o -> o.startEpochMillis }, asked.maxOf { o -> o.endEpochMillis }, timeZone, first = 0) }
        val regions = SchedulerDomain.mergeOccupied(all.map(::spanOf))
        val there = Array(regions.size) { ArrayList<Stated>() }
        fun put(s: Stated) {
            var i = regions.binarySearch { r -> if (r.endEpochMillis <= s.range.startEpochMillis) -1 else if (r.startEpochMillis > s.range.startEpochMillis) 1 else 0 }
            if (i < 0) i = -i - 1
            while (i < regions.size && regions[i].startEpochMillis < s.range.endEpochMillis) there[i++].add(s)
        }
        all.forEach { put(Stated(it, spanOf(it), emptyList())) }
        val alone = there.all { it.size == 1 }
        panels.forEach { if (isSingle(it)) put(Stated(it, spanOf(it), listOf(Member(it, true)))) }
        val shown = HashMap<String, List<TaskTimeRange>>()
        val order = if (alone && there.all { it.size == 1 }) null else Order(panels, hidden)
        for (blocks in there) {
            if (order == null) { shown[blocks[0].template.id] = listOf(blocks[0].range); continue }
            val overlap = Overlap(tasks, config, order)
            for (s in blocks.sortedWith(fromTheTop(order))) {
                val left = if (s.members.isEmpty()) overlap.left(s.template, s.range) else listOf(s.range)
                if (s.members.isEmpty()) shown[s.template.id] = left
                overlap.take(s.template, left)
            }
        }
        return asked.map { Occurrence(it, shown.getValue(it.id)) }
    }

    /** The occurrences of [patterns] over what [blocks] take: those they are cut by, or cut. */
    private fun meeting(blocks: List<Stated>, patterns: List<TaskPanel>, nowMillis: Long?, timeZone: TimeZone): List<Stated> {
        if (patterns.isEmpty()) return emptyList()
        val out = LinkedHashMap<String, Stated>()
        for (p in patterns) for (b in blocks) {
            for (range in readOver(p, b.range, nowMillis) + b.members.filterNot { it.isShown }.map { spanOf(it.panel) }) {
                PanelRepeats.occurrences(p, range.startEpochMillis, range.endEpochMillis, timeZone, first = 0).forEach { o -> if (o.id !in out) out[o.id] = Stated(o, spanOf(o), emptyList()) }
            }
        }
        return out.values.toList()
    }

    /** Of [block], where it is cut by the occurrences of [pattern]: all of it, or, of one that long, up to [AHEAD_MILLIS] from now. */
    private fun readOver(pattern: TaskPanel, block: TaskTimeRange, nowMillis: Long?): List<TaskTimeRange> {
        if (block.endEpochMillis <= pattern.startEpochMillis) return emptyList()
        if (block.endEpochMillis - block.startEpochMillis <= LONG_MILLIS) return listOf(block)
        val until = minOf(block.endEpochMillis, maxOf(nowMillis ?: pattern.startEpochMillis, pattern.startEpochMillis) + AHEAD_MILLIS)
        return if (until <= block.startEpochMillis) emptyList() else listOf(TaskTimeRange(block.startEpochMillis, until))
    }

    /** Where [changed] ([changedPatterns]) meet the blocks of [panels] and [hidden] that stand once: what that change is settled over ([settle]). */
    fun windowsOf(changed: List<TaskPanel>, panels: List<TaskPanel>, hidden: List<HiddenPanel>, nowMillis: Long?, timeZone: TimeZone): List<TaskTimeRange> {
        if (changed.isEmpty()) return emptyList()
        val blocks = panels.filter(::isSingle) + hidden.filter { !it.record && isSingle(it.panel) }.map { it.panel }
        val met = ArrayList<TaskTimeRange>()
        for (p in changed) for (b in blocks) for (range in readOver(p, spanOf(b), nowMillis)) met += spansOf(p, range.startEpochMillis, range.endEpochMillis, timeZone)
        return SchedulerDomain.mergeOccupied(met)
    }

    /** A piece of a block, shown or hidden. */
    private class Member(val panel: TaskPanel, val isShown: Boolean)

    /** A block as the user stated it: its pieces, shown and hidden, joined back where they touch; or, with none, an occurrence of a pattern. */
    private class Stated(val template: TaskPanel, val range: TaskTimeRange, val members: List<Member>)

    /** A block, and what of it the levels above leave [visible] and what they have [covered]. */
    private data class Laid(val block: Stated, val visible: List<TaskTimeRange>, val covered: List<TaskTimeRange>) {
        /** Where it shows and did not, or did and no longer does. */
        fun moved(): List<TaskTimeRange> {
            val was = SchedulerDomain.mergeOccupied(block.members.filter { it.isShown }.map { spanOf(it.panel) })
            return SchedulerDomain.subtractRegions(was, visible) + SchedulerDomain.subtractRegions(visible, was)
        }
    }

    /** The blocks an edit can reach: everything touching the stretches given, and everything touching those. */
    private class Reached(val shown: Set<String>, val hidden: Set<String>, val blocks: List<Stated>) {
        fun isEmpty() = shown.isEmpty() && hidden.isEmpty()

        companion object {
            fun of(shown: List<TaskPanel>, hidden: List<HiddenPanel>, seeds: List<TaskTimeRange>): Reached {
                var reach = seeds
                val inShown = LinkedHashSet<String>()
                val inHidden = LinkedHashSet<String>()
                while (true) {
                    var grew = false
                    for (p in shown) if (p.id !in inShown && touches(p, reach)) { inShown += p.id; grew = true }
                    for (h in hidden) if (h.id !in inHidden && touches(h.panel, reach)) { inHidden += h.id; grew = true }
                    if (!grew) break
                    reach = SchedulerDomain.mergeOccupied(
                        reach + shown.filter { it.id in inShown }.map(::spanOf) + hidden.filter { it.id in inHidden }.map { spanOf(it.panel) },
                    )
                }
                val members = shown.filter { it.id in inShown }.map { Member(it, true) } + hidden.filter { it.id in inHidden }.map { Member(it.panel, false) }
                val stated = ArrayList<Stated>()
                for ((_, group) in members.groupBy { statementOf(it.panel) }) {
                    var run = ArrayList<Member>()
                    var end = Long.MIN_VALUE
                    fun close() {
                        if (run.isEmpty()) return
                        val template = (run.firstOrNull { it.isShown } ?: run.first()).panel
                        stated += Stated(template, TaskTimeRange(run.minOf { it.panel.startEpochMillis }, run.maxOf { it.panel.endEpochMillis }), run)
                        run = ArrayList()
                    }
                    for (m in group.sortedBy { it.panel.startEpochMillis }) {
                        if (run.isNotEmpty() && m.panel.startEpochMillis > end) close()
                        run += m
                        end = maxOf(end, m.panel.endEpochMillis)
                    }
                    close()
                }
                return Reached(inShown, inHidden, stated)
            }
        }
    }

    /**
     * Whether a hand removed [piece], one of the [hidden]: `docs/scheduler/calendar requirements.md`, *"it actually doesn't remove B
     * but places a period x … 'x -> no B'"* — it is wholly under such periods, newer than it.
     */
    fun isRemoved(piece: TaskPanel, panels: List<TaskPanel>, hidden: List<HiddenPanel>, timeZone: TimeZone = TimeZone.currentSystemDefault()): Boolean {
        val removal = piece.taskId?.let(PeriodKinds::noTaskKind) ?: PeriodKinds.noPeriodKind(piece.restrictiveKind)
        val order = Order(panels, hidden)
        val removals =
            (panels.filter(::participates) + hidden.filterNot { it.record }.map { it.panel })
                .filter { it.restrictiveKind == removal && order.placed(it) > order.newest(piece) }
                .flatMap { if (it.repeat == null) listOf(it) else PanelRepeats.occurrences(it, piece.startEpochMillis, piece.endEpochMillis, timeZone, first = 0) }
        return removals.isNotEmpty() && SchedulerDomain.subtractRegions(listOf(spanOf(piece)), removals.map(::spanOf)).isEmpty()
    }

    /** What a hand said of the block [panel] is a piece of, but where: pieces that touch and say the same are one stretch of it. */
    fun statementOf(panel: TaskPanel): List<Any?> = placingOf(panel) + listOf(panel.saidAtMillis, panel.presence)

    /**
     * Where a hand put the block [panel] is a piece of: the pieces of one placing, however the levels cut it. (To repeat no more is no
     * placing; to repeat, or to repeat otherwise, is one of its own date.)
     */
    fun placingOf(panel: TaskPanel): List<Any?> = listOf(panel.tmBlockId, panel.tmLevel, panel.statedAtMillis, panel.taskId?.value, panel.restrictiveKind, panel.tmShare)

    /**
     * From the newest edit to the oldest; of one turn, what is shown today first, then by start. One the user unpinned is the
     * generated script's to remove (`docs/scheduler/calendar requirements.md`), so it is no edit any older one gives way to.
     */
    private fun fromTheTop(order: Order): Comparator<Stated> =
        compareByDescending<Stated> { SchedulerDomain.isPinnedByUser(it.template) }
            .thenByDescending { order.newest(it.template) }
            .thenByDescending { order.placed(it.template) }
            .thenByDescending { s -> s.members.isEmpty() || s.members.any { it.isShown } }
            .thenBy { it.range.startEpochMillis }
            .thenBy { it.template.tmBlockId }

    /**
     * Whether the task's block [newer] leaves no room to [older], another task's. *"The newer one wins"*, but for two that are
     * on the line together: the one placed last was positioned to share the width (Shift), neither was placed last (both before
     * the levels existed), or both fit in it by the percentages said of them (`docs/scheduler/calendar requirements.md` § *Width
     * sharing*: *"when … p_b + p_a ≤ 1, then they both share the width"*; one nothing is said of is at 100 %).
     */
    private fun keepsOut(newer: TaskPanel, older: TaskPanel, order: Order): Boolean {
        val above = order.placed(newer).compareTo(order.placed(older))
        return above != 0 && !(if (above > 0) newer else older).tmShare && (newer.presence ?: 1.0) + (older.presence ?: 1.0) > 1.0 + WidthShares.EPS
    }

    /** The blocks applied one after the other, from the newest edit to the oldest: what those taken leave of the next one. */
    private class Overlap(private val tasks: Map<TaskId, Task>, private val config: PeriodKindConfig, private val order: Order) {
        private class TaskRun(val panel: TaskPanel, val span: TaskTimeRange)

        private val periods = HashMap<String, List<TaskTimeRange>>()
        private val taskRuns = ArrayList<TaskRun>()

        fun take(block: TaskPanel, shown: List<TaskTimeRange>) {
            val kind = block.restrictiveKind
            if (kind.isBlank()) shown.forEach { taskRuns += TaskRun(block, it) }
            else if (shown.isNotEmpty()) periods[kind] = SchedulerDomain.mergeOccupied(periods[kind].orEmpty() + shown)
        }

        /** Of [range], where [block] stands with those taken. */
        fun left(block: TaskPanel, range: TaskTimeRange): List<TaskTimeRange> {
            val whole = listOf(range)
            val kind = block.restrictiveKind
            if (kind.isBlank()) {
                // A task panel: hidden wherever a period in force above it refuses its task, and where another
                // task's panel leaves it no room ([keepsOut]).
                val closed = if (periods.isEmpty()) emptyMap() else config.closeRegions(periods)
                val refusing = closed.filterKeys { SchedulerDomain.periodRefuses(tasks, block.taskId, it, config) }.values.flatten()
                // (Under a panel of its OWN task it says nothing new, as a period under one of its kind.)
                val over = taskRuns.filter { it.panel.taskId == block.taskId || keepsOut(it.panel, block, order) }.map { it.span }
                return SchedulerDomain.subtractRegions(whole, refusing + over)
            }
            // A period: hidden under a period of its own kind, and wherever it would refuse a task above it.
            // Also under a removal "x -> no B" that refuses it, and, being such a removal, under a newer period it
            // refuses (`calendar requirements.md`: the newer edit wins, [SchedulerDomain.removalRefusesKind]).
            val above =
                periods.filterKeys { k ->
                    k == kind || SchedulerDomain.removalRefusesKind(k, kind, config) || SchedulerDomain.removalRefusesKind(kind, k, config)
                }.values.flatten()
            val own = SchedulerDomain.subtractRegions(whole, above)
            val over = taskRuns.filter { run -> own.any { it.startEpochMillis < run.span.endEpochMillis && run.span.startEpochMillis < it.endEpochMillis } }
            if (own.isEmpty() || over.isEmpty()) return own
            val closed = config.closeRegions(periods + (kind to SchedulerDomain.mergeOccupied(periods[kind].orEmpty() + own)))
            val bad = ArrayList<TaskTimeRange>()
            for (run in over) {
                for ((k, where) in closed) {
                    if (SchedulerDomain.periodRefuses(tasks, run.panel.taskId, k, config)) bad += SchedulerDomain.intersectRegions(listOf(run.span), where)
                }
            }
            return SchedulerDomain.subtractRegions(own, bad)
        }
    }

    /**
     * What each block of [reached] shows once they, and the occurrences of the patterns there ([repeated]), are applied from the
     * newest edit to the oldest ([settle]).
     */
    private fun overlapOf(
        reached: Reached, repeated: List<Stated>, shown: List<TaskPanel>, tasks: Map<TaskId, Task>, config: PeriodKindConfig, minLength: Long,
        rules: Rules?, order: Order,
    ): List<Laid> {
        val overlap = Overlap(tasks, config, order)
        val out = ArrayList<Laid>()
        // What stands further than the edit reaches, and within reach of the rules: read with the others, and left as it is.
        val beside =
            if (rules == null || rules.reachMillis == 0L) emptyList()
            else {
                val near = SchedulerDomain.mergeOccupied(reached.blocks.map { widened(it.range, rules.reachMillis) })
                shown.filter { it.id !in reached.shown && touches(it, near) }.map { Stated(it, spanOf(it), listOf(Member(it, true))) }
            }
        rules?.start()
        for (s in (reached.blocks + beside + repeated).sortedWith(fromTheTop(order))) {
            if (s.members.singleOrNull()?.panel?.let { it.id !in reached.shown && it.id !in reached.hidden } == true) {
                rules?.take(s.template, listOf(s.range))
                continue
            }
            val whole = listOf(s.range)
            var visible = overlap.left(s.template, s.range)
            // (an occurrence of a pattern: the rules know it as one of the blocks that only stand, [RulesOnEdits])
            if (s.members.isEmpty()) {
                overlap.take(s.template, visible)
                continue
            }
            if (rules != null && visible.isNotEmpty()) visible = SchedulerDomain.subtractRegions(visible, rules.against(s.template, visible))
            // A sliver left standing by a cut is no block: it waits with the rest of what is hidden.
            if (visible != whole) visible = visible.filter { it.endEpochMillis - it.startEpochMillis >= minLength }
            rules?.take(s.template, visible)
            overlap.take(s.template, visible)
            out += Laid(s, visible, SchedulerDomain.subtractRegions(whole, visible))
        }
        return out
    }

    /**
     * [hidden] within the limits a hidden level is kept to (* exception 2 — *"a limit may be imposed on the memory for the frozen timeline history"* — and
     * `docs/invariants/server-quota.md`: no rows that grow with editing without a purge): the pieces wholly more than
     * [HIDDEN_KEEP_MILLIS] behind [nowMillis] are dropped, then the earliest-ending past [MAX_HIDDEN_PANELS].
     *
     * A hidden stretch of WORK ([HiddenPanel.record]) is never dropped: it is the frozen past itself, moved out of a
     * task's record and no larger than it was there, so it grows with what was worked, not with editing.
     *
     * What is ahead of a block the user unpinned is the generated script's to remove, and nothing shows it: it goes at once.
     *
     * The panel of a pattern whose first occurrence is covered ([isPattern]) is the whole pattern: it stays as long as that goes on.
     */
    fun purged(hidden: List<HiddenPanel>, nowMillis: Long): List<HiddenPanel> {
        if (hidden.isEmpty()) return hidden
        fun goesOn(h: HiddenPanel): Boolean = h.record || h.panel.repeat?.let { (it.untilMillis ?: Long.MAX_VALUE) > nowMillis - HIDDEN_KEEP_MILLIS } == true
        val recent =
            hidden.filter {
                goesOn(it) || it.panel.endEpochMillis > nowMillis - HIDDEN_KEEP_MILLIS && (it.panel.endEpochMillis <= nowMillis || SchedulerDomain.isPinnedByUser(it.panel))
            }
        val blocks = recent.count { !goesOn(it) }
        val kept =
            if (blocks <= MAX_HIDDEN_PANELS) recent
            else {
                val drop =
                    recent.filterNot(::goesOn).sortedBy { it.panel.endEpochMillis }.take(blocks - MAX_HIDDEN_PANELS).mapTo(HashSet()) { it.id }
                recent.filterNot { it.id in drop }
            }
        return if (kept.size == hidden.size) hidden else kept
    }

    private fun spanOf(panel: TaskPanel): TaskTimeRange = TaskTimeRange(panel.startEpochMillis, panel.endEpochMillis)

    private fun widened(range: TaskTimeRange, by: Long): TaskTimeRange =
        if (by == 0L) range else TaskTimeRange(range.startEpochMillis - by, range.endEpochMillis + by)

    /** Overlapping or abutting: a piece that only touches the stretch may be the other half of a block in it. */
    private fun touches(panel: TaskPanel, ranges: List<TaskTimeRange>): Boolean =
        ranges.any { panel.startEpochMillis <= it.endEpochMillis && it.startEpochMillis <= panel.endEpochMillis }
}
