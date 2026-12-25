package org.example.project.scheduler.state

import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.PanelRepeats
import org.example.project.scheduler.domain.RulesOnEdits
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TimelineLevels
import org.example.project.scheduler.domain.TreeConstraints
import org.example.project.scheduler.model.HiddenPanel
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.PanelRepeat
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange

/**
 * **What the edits still made say of the blocks the user placed**, read from the history.
 * `docs/scheduler/scheduler_requirements.md`: *"The line is computed from all the user's edits, kept in the order they were made,
 * minus those the user decided to permanently delete."* A window's Ctrl+Z walks that window's own edits, and a device's its own,
 * so the edit a step takes out — or puts back — may have others after it. Each block it touches is then where the last of the
 * edits still made put it, and each other thing of it (its percentage, its pins, its categories…) is what the last that said it
 * says. How the blocks stand together is no edit: [TimelineLevels.settle] reads it again.
 */
internal object EditsStillMade {
    private val CHANGES = listOf(HistoryCategory.Calendar, HistoryCategory.Main)

    /** A block as the edits say it: [said], a panel of it, and where it is — in one stretch where it repeats ([TimelineLevels.isPattern]). */
    private class Block(said: TaskPanel, val region: List<TaskTimeRange>) {
        val said: TaskPanel = if (region.size > 1 && said.repeat != null) said.copy(repeat = null) else said
    }

    /** What one unit changed of one block: the pieces it touched, before and after. */
    private class Change(val unit: HistoryUnit, val before: List<TaskPanel>, val after: List<TaskPanel>) {
        /** What it dated by [at] of the block — where it put it, the percentage it said —; null where it found it so, or only cut it. */
        fun <T : Any> said(at: (TaskPanel) -> T?): T? = after.firstOrNull()?.let(at)?.takeIf { before.isEmpty() || before.firstOrNull()?.let(at) != it }
    }

    /** The unit of [state]'s history that [delta] is, or is a part of; null for one the history does not hold. */
    fun unitOf(state: SchedulerState, delta: PanelDelta): HistoryUnit? =
        CHANGES.firstNotNullOfOrNull { category -> state.histories.forCategory(category).units.firstOrNull { unit -> partsOf(unit.delta).any { it === delta } } }

    /**
     * Whether [state]'s calendar is what [walked] left of it — what it found of it, to be made again ([forward]) —, or [part] of that
     * unit: where it touched it, and with nothing else that was not there. Then all it takes is its own change. It was made once and
     * neither walked nor rewritten since ([without]); no other change made after it stands, the app's own included; none made before
     * it was walked since from another window; and none is of another device, which came here nobody knows when.
     */
    fun asLeft(state: SchedulerState, walked: HistoryUnit, forward: Boolean, part: PanelDelta? = null): Boolean {
        val me = SchedulerReducer.deviceId()
        if (walked.changedAtMillis != 0L && walked.changedAtMillis != walked.timeMillis) return false
        val changed =
            CHANGES.any { category ->
                state.histories.forCategory(category).units.any { unit ->
                    unit !== walked &&
                        when {
                            !unit.ownedBy(me) -> true
                            unit.deviceSeq > walked.deviceSeq -> !unit.undone
                            unit.changedAtMillis < walked.timeMillis -> false
                            else -> unit.undone || unit.changedAtMillis != unit.timeMillis && (unit.window != walked.window || unit.instance != walked.instance)
                        }
                }
            }
        if (changed) return false
        val calendar = part ?: calendarOf(walked.delta) ?: return true
        val shown = if (forward) calendar.changes.before else calendar.changes.after
        val under = if (forward) calendar.hidden.before else calendar.hidden.after
        val shownNow = state.panels.associateBy { it.id }
        val underNow = state.hiddenPanels.associateBy { it.id }
        return calendar.changes.touched.all { shownNow[it] == shown[it] } &&
            calendar.hidden.touched.all { id -> underNow[id]?.takeIf { !it.record } == under[id]?.takeIf { !it.record } }
    }

    /** The unit the step from [before] to [after] walked; null where it is none that changes the account. */
    fun walkedBetween(before: SchedulerState, after: SchedulerState): HistoryUnit? =
        CHANGES.firstNotNullOfOrNull { category ->
            val was = before.histories.forCategory(category).units
            val now = after.histories.forCategory(category).units
            if (was === now) null else was.indices.firstOrNull { was[it].undone != now.getOrNull(it)?.undone }?.let(was::get)
        }

    /** [state]'s calendar once [walked], which [delta] is or is a part of, is made again ([forward]) or undone, others changed since. */
    fun step(state: SchedulerState, delta: PanelDelta, walked: HistoryUnit, forward: Boolean): SchedulerState {
        val from = if (forward) delta.changes.before else delta.changes.after
        val to = if (forward) delta.changes.after else delta.changes.before

        // What is no block — a night, a tag — is as it was where nothing else was said of it since.
        fun notBlock(p: TaskPanel?) = p?.takeUnless(TimelineLevels::participates)
        val others = HashMap<String, TaskPanel?>()
        val shownNow = state.panels.associateBy { it.id }
        for (id in from.keys + to.keys) {
            val f = notBlock(from[id])
            val t = notBlock(to[id])
            val now = notBlock(shownNow[id])
            if (f == null && t == null) continue
            others[id] =
                when {
                    now == f -> t
                    now == null -> null
                    f == null || t == null -> now
                    else -> now.with(f, t, spans = true) { n, was, _ -> n == was }
                }
        }

        // The blocks: what the edits still made say of each this one touched.
        val touched =
            (delta.changes.before.values + delta.changes.after.values).filter(TimelineLevels::participates).mapTo(LinkedHashSet()) { it.tmBlockId } +
                (delta.hidden.before.values + delta.hidden.after.values).filterNot { it.record }.map { it.panel.tmBlockId }
        val said = changesOf(state, touched)
        val line = Line(state, others)
        for (block in touched) {
            val changes = said[block].orEmpty()
            val pieces = line.pieces(block)
            val now = blockOf(pieces)
            val then = read(changes, pieces) { if (it === walked) forward else !it.undone }
            if (same(then, now)) continue
            val mine = changes.firstOrNull { it.unit === walked } ?: continue
            // What is there is not what the edits known of say (one of another device not here yet, one the history is too old for).
            val put =
                if (agree(read(changes, pieces) { !it.undone }, now)) then
                else threeWay(now, if (forward) mine.before else mine.after, if (forward) mine.after else mine.before)
            if (!same(put, now)) line.put(block, pieces, put, names = (if (forward) mine.after else mine.before).map { it.id })
        }
        return line.settled()
    }

    /**
     * [state]'s calendar while blocks of it are put elsewhere, [others] being what the panels of those ids that are no block become;
     * the pieces it makes are called by [names], or by the next id of this device.
     */
    private class Line(private val state: SchedulerState, private val others: MutableMap<String, TaskPanel?> = HashMap(), private val names: Names? = null) {
        private var next = state
        private val windows = ArrayList<TaskTimeRange>()
        private val shown = ArrayList(state.panels.filterNot { it.id in others })
        private var hidden = state.hiddenPanels
        private val blocks = (shown.filter(TimelineLevels::participates) + hidden.filterNot { it.record }.map { it.panel }).groupBy { it.tmBlockId }

        private fun freshId(of: String, startMillis: Long): String {
            if (names != null) return names.at(of, startMillis)
            val (id, after) = next.allocatePanelId()
            next = after
            return id
        }

        /** The pieces of the block [name] in the account, shown and hidden. */
        fun pieces(name: String): List<TaskPanel> = blocks[name].orEmpty()

        /** The block [name], which [pieces] are, where and as [put] is — nowhere where null —; [names], what other pieces of it were called. */
        fun put(name: String, pieces: List<TaskPanel>, put: Block?, names: List<String>) {
            val region = regionOf(pieces)
            windows += region
            put?.region?.let(windows::addAll)
            val ids = pieces.mapTo(HashSet()) { it.id }
            if (put != null && put.standsAs(pieces)) {
                fun of(p: TaskPanel) = put.said.copy(id = p.id, startEpochMillis = p.startEpochMillis, endEpochMillis = p.endEpochMillis, tmOrigin = p.tmOrigin)
                shown.indices.forEach { i -> if (shown[i].id in ids) shown[i] = of(shown[i]) }
                hidden = hidden.map { if (it.id in ids) HiddenPanel(of(it.panel)) else it }
                return
            }
            hidden = hidden.filterNot { it.id in ids }
            val used = hidden.mapTo(HashSet()) { it.id } + shown.filterNot { it.id in ids }.map { it.id } + others.filterValues { it != null }.keys
            val known = (listOf(name) + pieces.map { it.id } + names).filterNot { it in used }.distinct().toMutableList()
            val back =
                put?.region.orEmpty().map { at ->
                    val id = known.removeFirstOrNull() ?: freshId(name, at.startEpochMillis)
                    put!!.said.copy(id = id, startEpochMillis = at.startEpochMillis, endEpochMillis = at.endEpochMillis, tmOrigin = if (id == name) "" else name)
                }.associateBy { it.id }
            val placed = HashSet<String>()
            for (i in shown.indices.reversed()) {
                if (shown[i].id !in ids) continue
                val again = back[shown[i].id]
                if (again == null) shown.removeAt(i) else { shown[i] = again; placed += again.id }
            }
            back.values.filterNotTo(shown) { it.id in placed }
        }

        /** The account so, its blocks settled again where they moved. */
        fun settled(rules: () -> RulesOnEdits? = { null }): SchedulerState {
            // In place, as a list of panels is walked; what comes back is appended.
            val panels = ArrayList<TaskPanel>(shown.size + others.size)
            val left = LinkedHashMap(shown.associateBy { it.id })
            for (p in state.panels) (left.remove(p.id) ?: others.remove(p.id))?.let(panels::add)
            panels += left.values
            val ids = panels.mapTo(HashSet()) { it.id } + hidden.map { it.id }
            others.values.filterNotNull().filterNotTo(panels) { it.id in ids }
            next = next.copy(panels = panels, hiddenPanels = hidden)
            if (windows.isEmpty()) return next
            val now = SchedulerReducer.clock.nowMillis()
            val timeZone = TimeZone.currentSystemDefault()
            val repeated = TimelineLevels.changedPatterns(TimelineLevels.Settled(state.panels, state.hiddenPanels), TimelineLevels.Settled(panels, hidden), timeZone)
            val settled =
                TimelineLevels.settle(
                    panels, hidden, TreeConstraints.tasksInPeriods(next), next.periodKindConfig,
                    windows + TimelineLevels.windowsOf(repeated, panels, hidden, now, timeZone),
                    allocate = { freshId(it.tmBlockId, it.startEpochMillis) }, rules = rules(), nowMillis = now, timeZone = timeZone,
                )
            return next.copy(panels = settled.panels, hiddenPanels = settled.hidden)
        }
    }

    /** The ids of the pieces made here: said by what they are of and where, so another device, reading the same edits, gives the same. */
    class Names(state: SchedulerState) {
        private val used = (state.panels.map { it.id } + state.hiddenPanels.map { it.id }).toHashSet()

        fun at(of: String, startMillis: Long): String =
            generateSequence(0) { it + 1 }.map { "$of/$startMillis" + if (it == 0) "" else "/$it" }.first(used::add)
    }

    /**
     * [state] once its history has what another device did: [arrived], the units that came or changed, and [gone], those that
     * device deleted for good. The rows a device sends say what it believed; which edits of a block still stand where both took some back,
     * unaware of the other's, only the history says, now that it is one. So each block those units are of is where the last edit
     * still made put it, and its percentage the last one said — but for what its rows have of an edit too old for the history. The
     * other device, reading the same edits, gives the same.
     */
    fun readAgain(state: SchedulerState, arrived: List<HistoryUnit>, gone: List<HistoryUnit>, rules: () -> RulesOnEdits?): SchedulerState {
        val blocks = (arrived + gone).mapNotNull { calendarOf(it.delta) }.flatMapTo(LinkedHashSet()) { of(it.changes.before, it.hidden.before).keys + of(it.changes.after, it.hidden.after).keys }
        if (blocks.isEmpty()) return state
        // (one deleted is read as one undone: the units made after it may still speak of a block it alone had placed)
        val said = changesOf(state, blocks, gone.map { it.copy(undone = true) })
        val line = Line(state, names = Names(state))
        for (block in blocks) {
            val changes = said[block].orEmpty()
            if (changes.any { it.unit.debugTainted }) continue
            val pieces = line.pieces(block)
            val now = blockOf(pieces)
            val then = read(changes, pieces) { !it.undone }
            /** Whether an edit [undone], or one still made, says [what], dated by [at]. */
            fun said(undone: Boolean, at: (TaskPanel) -> Long?, what: (Long) -> Boolean) = changes.any { c -> c.unit.undone == undone && c.said(at)?.let(what) == true }
            /**
             * Whether the edit of [date] is one deleted for good: no unit says it, of a history that goes further back. (A device sends
             * its units before the rows they changed: it is not one still to come.) A row says it where another device, unaware, took
             * back what it had done since and put the block as it had found it.
             */
            fun deleted(at: (TaskPanel) -> Long?, date: Long?) =
                date != null && changes.isNotEmpty() && date > changes.first().unit.timeMillis &&
                    !said(undone = false, at) { it == date } && covers(state, changes.first().unit)
            val put =
                when {
                    // Taken off, or taken back, on one device, while an edit made on the other puts it there.
                    now == null ->
                        then?.takeIf {
                            said(undone = false, TaskPanel::statedAtMillis) { true } && (said(undone = true, TaskPanel::statedAtMillis) { true } || changes.any { it.after.isEmpty() }) &&
                                SchedulerDomain.isUsersEdit(it.said) && standsFor(state, it.said) && covers(state, changes.first().unit)
                        }
                    then == null ->
                        now.takeUnless {
                            changes.flatMap { it.before + it.after }.any { it.statedAtMillis == now.said.statedAtMillis } || deleted(TaskPanel::statedAtMillis, now.said.statedAtMillis)
                        }
                    else -> {
                        /** Whether what the rows say, dated by [at], is older than the last edit still made that says it, or was taken back. */
                        fun outdated(at: (TaskPanel) -> Long?): Boolean {
                            val here = at(now.said)
                            val last = at(then.said)
                            return here != last &&
                                ((last ?: Long.MIN_VALUE) > (here ?: Long.MIN_VALUE) || said(undone = true, at) { it == here } && !said(undone = false, at) { it == here } || deleted(at, here))
                        }
                        val placed = outdated { it.statedAtMillis }
                        val percentage = outdated { it.saidAtMillis }
                        if (!placed && !percentage) now
                        else {
                            // (its pins stay as the rows have them; its categories, and which occurrences are its own, are what the edits say)
                            val words = now.said.with(now.said, then.said, spans = false) { part, _, to -> placed && (part is TaskPanel || part is PanelRepeat || to is PanelRepeat) }
                            Block(if (percentage) words.copy(presence = then.said.presence, saidAtMillis = then.said.saidAtMillis) else words, if (placed) then.region else now.region)
                        }
                    }
                }
            if (put !== now) line.put(block, pieces, put, names = changes.flatMap { it.after }.map { it.id })
        }
        val settled = line.settled(rules)
        return if (settled.panels == state.panels && settled.hiddenPanels == state.hiddenPanels) state else settled
    }

    /** Whether the task [said] is a block of is still there. */
    fun standsFor(state: SchedulerState, said: TaskPanel): Boolean = said.taskId.let { it == null || it in state.tasks }

    /** Whether [state]'s history holds every change made since [first]: none was shed for its age ([SchedulerReducer.MAX_HISTORY_UNITS]). */
    private fun covers(state: SchedulerState, first: HistoryUnit): Boolean =
        CHANGES.map { state.histories.forCategory(it).units }.none { units -> units.size >= SchedulerReducer.MAX_HISTORY_UNITS && units.minOf { it.timeMillis } > first.timeMillis }

    /**
     * [histories] once the units [gone] names, undone, are deleted for good, by this device or by the one that made them: the edits
     * this device made after one of them, in other windows or unaware that it was undone, are of blocks that never were what that
     * one said of them. Changed [atMillis] where they are rewritten, and where one of this device's was undone after them: nothing
     * else would say that the account is not as they left it ([asLeft]).
     */
    fun without(histories: SchedulerHistories, gone: Collection<HistoryUnit>, atMillis: Long): SchedulerHistories {
        val me = SchedulerReducer.deviceId()
        var out = histories
        fun touched(unit: HistoryUnit, delta: Delta = unit.delta) = unit.copy(delta = delta, changedAtMillis = maxOf(atMillis, unit.timeMillis + 1))
        for (deleted in gone.sortedByDescending { it.deviceSeq }) {
            val mine = deleted.ownedBy(me)
            if (mine) for (category in CHANGES) {
                val history = out.forCategory(category)
                fun passed(unit: HistoryUnit) = unit.ownedBy(me) && unit.deviceSeq > deleted.deviceSeq && unit.timeMillis <= deleted.changedAtMillis && unit.changedAtMillis == unit.timeMillis && partsOf(unit.delta).isNotEmpty()
                if (history.units.any(::passed)) out = out.withCategory(category, history.copy(units = history.units.map { if (passed(it)) touched(it) else it }))
            }
            val calendar = calendarOf(deleted.delta) ?: continue
            val was = of(calendar.changes.before, calendar.hidden.before)
            val then = of(calendar.changes.after, calendar.hidden.after)
            /** One side of a later unit, [shown] and [under], each of the blocks [deleted] had changed as [without] it. */
            fun rewritten(shown: Map<String, TaskPanel>, under: Map<String, HiddenPanel>, without: (String, Block) -> Block?): Pair<Map<String, TaskPanel>, Map<String, HiddenPanel>> {
                var panels = shown
                var hidden = under
                for ((block, pieces) in of(shown, under)) {
                    if (block !in was && block !in then) continue
                    val now = Block(pieces.first(), regionOf(pieces))
                    val put = without(block, now)
                    if (same(put, now)) continue
                    val ids = pieces.mapTo(HashSet()) { it.id }
                    if (put != null && put.standsAs(pieces)) {
                        fun said(p: TaskPanel) = put.said.copy(id = p.id, startEpochMillis = p.startEpochMillis, endEpochMillis = p.endEpochMillis, tmOrigin = p.tmOrigin)
                        panels = panels.mapValues { (id, p) -> if (id in ids) said(p) else p }
                        hidden = hidden.mapValues { (id, h) -> if (id in ids) HiddenPanel(said(h.panel)) else h }
                        continue
                    }
                    panels = panels - ids
                    hidden = hidden - ids
                    val known = (pieces.map { it.id } + was[block].orEmpty().map { it.id } + block).filterNot { it in panels || it in hidden }.distinct()
                    put?.region.orEmpty().zip(known).forEach { (at, id) ->
                        panels = panels + (id to put!!.said.copy(id = id, startEpochMillis = at.startEpochMillis, endEpochMillis = at.endEpochMillis, tmOrigin = if (id == block) "" else block))
                    }
                }
                return panels to hidden
            }
            fun rewritten(delta: Delta): Delta =
                when (delta) {
                    is PanelDelta -> {
                        val found = HashMap<String, Pair<Block, Block?>>()
                        val before = rewritten(delta.changes.before, delta.hidden.before) { block, now -> threeWay(now, then[block].orEmpty(), was[block].orEmpty()).also { found[block] = now to it } }
                        val after =
                            rewritten(delta.changes.after, delta.hidden.after) { block, now ->
                                // (what that unit says of the block itself stands, though it be what the deleted one had said)
                                val (had, has) = found[block] ?: return@rewritten now
                                val put = threeWay(now, then[block].orEmpty(), was[block].orEmpty())
                                if (put == null || has == null) return@rewritten put
                                val said = now.said.with(had.said, has.said, spans = false) { n, f, _ -> n == f }
                                if (isAllOut(now.said, said, had.said, has.said)) null else Block(said, put.region)
                            }
                        if (before.first === delta.changes.before && before.second === delta.hidden.before && after.first === delta.changes.after && after.second === delta.hidden.after) delta
                        else delta.copy(changes = EntryChanges.of(before.first, after.first), hidden = EntryChanges.of(before.second, after.second))
                    }
                    is CompositeDelta -> delta.parts.map(::rewritten).let { parts -> if (parts.indices.all { parts[it] === delta.parts[it] }) delta else delta.copy(parts = parts) }
                    else -> delta
                }
            for (category in CHANGES) {
                val history = out.forCategory(category)
                val units =
                    history.units.map { unit ->
                        if (!unit.ownedBy(me) || mine && unit.deviceSeq <= deleted.deviceSeq || unit in gone) unit
                        else rewritten(unit.delta).let { if (it === unit.delta) unit else touched(unit, it) }
                    }
                if (units.indices.any { units[it] !== history.units[it] }) out = out.withCategory(category, history.copy(units = units))
            }
        }
        return out
    }

    /** All that [delta] changed of the calendar, as one change; null where it changed nothing of it. */
    private fun calendarOf(delta: Delta): PanelDelta? =
        partsOf(delta).reduceOrNull { a, b -> PanelDelta(a.changes.then(b.changes), a.label, a.records.then(b.records), a.hidden.then(b.hidden)) }

    /** The pieces of blocks among one side of a change, [shown] and [under], by the block they are of. */
    private fun of(shown: Map<String, TaskPanel>, under: Map<String, HiddenPanel>): Map<String, List<TaskPanel>> =
        (shown.values.filter(TimelineLevels::participates) + under.values.filterNot { it.record }.map { it.panel }).groupBy { it.tmBlockId }

    private fun partsOf(delta: Delta): List<PanelDelta> =
        when (delta) {
            is PanelDelta -> listOf(delta)
            is CompositeDelta -> delta.parts.flatMap(::partsOf)
            else -> emptyList()
        }

    /** What each unit of [state]'s history, and [others], changed of [blocks], in the order the edits were made. */
    private fun changesOf(state: SchedulerState, blocks: Set<String>, others: List<HistoryUnit> = emptyList()): Map<String, List<Change>> {
        val units =
            (CHANGES.flatMap { state.histories.forCategory(it).units } + others)
                .sortedWith(compareBy({ it.timeMillis }, { it.chronoId }, { it.deviceId }, { it.deviceSeq }))
        val out = HashMap<String, MutableList<Change>>()
        for (unit in units) {
            val calendar = calendarOf(unit.delta) ?: continue
            val before = of(calendar.changes.before, calendar.hidden.before).filterKeys { it in blocks }
            val after = of(calendar.changes.after, calendar.hidden.after).filterKeys { it in blocks }
            for (block in before.keys + after.keys) out.getOrPut(block) { ArrayList() } += Change(unit, before[block].orEmpty(), after[block].orEmpty())
        }
        return out
    }

    /**
     * The block [changes] are of once those [made] are, in their order: over what it was before the first of them — nothing, where that
     * one placed it; else with those of its pieces [now] that none touched and that are still where it was then. Null where nothing
     * puts it anywhere.
     */
    private fun read(changes: List<Change>, now: List<TaskPanel>, made: (HistoryUnit) -> Boolean): Block? {
        val first = LinkedHashMap<String, TaskPanel?>()
        for (c in changes) for (id in c.before.map { it.id } + c.after.map { it.id }) if (id !in first) first[id] = c.before.firstOrNull { it.id == id }
        val touched = first.values.filterNotNull()
        val base =
            if (changes.isEmpty()) now
            else if (changes.first().before.isEmpty()) emptyList()
            else touched + now.filter { it.id !in first && TimelineLevels.placingOf(it) == TimelineLevels.placingOf(touched.first()) }
        var region = regionOf(base)
        var said = base.firstOrNull() ?: changes.firstNotNullOfOrNull { it.after.firstOrNull() } ?: return null
        // Where it was as each of them was made, whatever is undone of the others since.
        var there = region
        var placing = base.firstOrNull()?.let(TimelineLevels::placingOf)
        // Whether its first occurrence is a block of its own: of one that stands once, for what is undone since, that is all of it.
        var firstOut = base.firstOrNull()?.firstIsOut() == true
        for (c in changes) {
            val was = c.before.firstOrNull()
            val then = c.after.firstOrNull()
            if (was != null && TimelineLevels.placingOf(was) != placing) there = regionOf(c.before)
            // The block taken away, and not one piece of it: wherever it is.
            val gone = was != null && then == null && SchedulerDomain.subtractRegions(there, regionOf(c.before)).isEmpty()
            there = if (gone) emptyList() else moved(there, c.before, c.after)
            (then ?: was)?.let { placing = TimelineLevels.placingOf(it) }
            if (!made(c.unit)) continue
            if (then != null) {
                if (was != null) {
                    said = said.with(was, then, spans = false, after = true) { _, f, t -> f != t }
                    if (was.firstIsOut() != then.firstIsOut()) firstOut = then.firstIsOut()
                } else if (region.isEmpty()) {
                    said = then
                    firstOut = then.firstIsOut()
                }
            }
            region = if (gone) emptyList() else moved(region, c.before, c.after)
        }
        if (region.isEmpty() || firstOut && said.repeat == null) return null
        return Block(if (firstOut && !said.firstIsOut()) said.copy(repeat = said.repeat?.let { it.copy(skipped = it.skipped + 0L) }) else said, region)
    }

    /** Whether the first occurrence of this block, which repeats, was taken out of it ([PanelRepeat.skipped]). */
    private fun TaskPanel.firstIsOut(): Boolean = 0L in repeat?.skipped.orEmpty()

    /**
     * Whether nothing is left of this block, [changed] by what is said of it from [from] to [to]: it stands once, and its one
     * occurrence was taken out of it when it repeated.
     */
    fun isAllOut(block: TaskPanel, changed: TaskPanel, from: TaskPanel, to: TaskPanel): Boolean =
        changed.repeat == null && (if (from.firstIsOut() != to.firstIsOut()) to else block).firstIsOut()

    /**
     * [region] once a block had [before] of it changed into [after]: put somewhere, there whole — where it gains ground it was, even
     * in one instant or by a build that dated nothing —; else without what went and with what came.
     */
    private fun moved(region: List<TaskTimeRange>, before: List<TaskPanel>, after: List<TaskPanel>): List<TaskTimeRange> {
        val from = regionOf(before)
        val to = regionOf(after)
        val placed =
            before.isNotEmpty() && after.isNotEmpty() &&
                (TimelineLevels.placingOf(before.first()) != TimelineLevels.placingOf(after.first()) || SchedulerDomain.subtractRegions(to, from).isNotEmpty())
        return if (placed) to
        else SchedulerDomain.mergeOccupied(SchedulerDomain.subtractRegions(region, SchedulerDomain.subtractRegions(from, to)) + SchedulerDomain.subtractRegions(to, from))
    }

    /** [now] with a change of it from [from] to [to], where nothing else was said of it since. */
    private fun threeWay(now: Block?, from: List<TaskPanel>, to: List<TaskPanel>): Block? {
        if (now == null) return if (from.isEmpty() && to.isNotEmpty()) Block(to.first(), regionOf(to)) else null
        val known = from.firstOrNull() ?: to.firstOrNull() ?: return now
        // (put elsewhere since: by its date, and by where it is, for two edits of one instant; either may be some of its pieces only)
        val then = regionOf(from)
        val there =
            TimelineLevels.placingOf(known) == TimelineLevels.placingOf(now.said) &&
                (SchedulerDomain.subtractRegions(then, now.region).isEmpty() || SchedulerDomain.subtractRegions(now.region, then).isEmpty())
        val region = if (there) moved(now.region, from, to) else now.region
        val was = from.firstOrNull()
        if (region.isEmpty()) return null
        if (was == null || to.isEmpty()) return Block(now.said, region)
        val said = now.said.with(was, to.first(), spans = false) { n, f, _ -> n == f }
        return if (isAllOut(now.said, said, was, to.first())) null else Block(said, region)
    }

    /** [now] with each part of it — where it was put, its pins, its categories… — as [to] has it where [takes] says so. */
    fun merged(now: TaskPanel, from: TaskPanel, to: TaskPanel, takes: (now: Any?, from: Any?, to: Any?) -> Boolean): TaskPanel =
        now.with(from, to, spans = false, takes = takes)

    private fun blockOf(pieces: List<TaskPanel>): Block? = pieces.firstOrNull()?.let { Block(it, regionOf(pieces)) }

    /** Whether this block can be in the [pieces] it was in: it is where they are, and one that repeats is in none ([TimelineLevels.isPattern]). */
    private fun Block.standsAs(pieces: List<TaskPanel>): Boolean = region == regionOf(pieces) && (said.repeat == null || pieces.size == 1)

    private fun regionOf(pieces: List<TaskPanel>): List<TaskTimeRange> =
        SchedulerDomain.mergeOccupied(pieces.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })

    private fun same(a: Block?, b: Block?): Boolean = agree(a, b) { it }

    /**
     * Whether the two are one block, said to be the same where it is the same: what the edits say it is and what it is — whatever
     * of it is kept by no save, and so gone once the account was pulled ([TaskPanel.pins] but the one saved as [TaskPanel.pinned]),
     * or is each device's own count ([TaskPanel.tmLevel]).
     */
    private fun agree(a: Block?, b: Block?, of: (TaskPanel) -> TaskPanel = { it.copy(pins = PanelPins(), tmLevel = 0, tmLeft = emptyList()) }): Boolean {
        if (a == null || b == null) return a === b
        fun said(p: TaskPanel) = of(p).copy(id = "", startEpochMillis = 0, endEpochMillis = 0, tmOrigin = "", categoryIds = emptyList(), alternativeTaskId = null, alternativeSpans = emptyList())
        return a.region == b.region && said(a.said) == said(b.said) && a.said.categoryIds.toSet() == b.said.categoryIds.toSet()
    }

    /**
     * This panel with each part of it [takes] says so of — given what the part is here, in [from] and in [to] — as [to] has it:
     * where it was put ([spans]: its place itself with that), how it repeats from there, its percentage, its pins, its categories…
     * [after]: that change was made after all this panel has, and not before some of it.
     */
    private fun TaskPanel.with(from: TaskPanel, to: TaskPanel, spans: Boolean, after: Boolean = false, takes: (now: Any?, from: Any?, to: Any?) -> Boolean): TaskPanel {
        fun put(p: TaskPanel): TaskPanel {
            val placed =
                p.copy(
                    title = "", presence = null, saidAtMillis = null, pinned = false, pins = PanelPins(), periodUnpinned = false, categoryIds = emptyList(),
                    layoutWeight = 1.0, checked = false, checkedAtMillis = null, repeat = null,
                    alternativeTaskId = null, alternativeSpans = emptyList(),
                )
            return if (spans) placed else placed.copy(id = "", startEpochMillis = 0, endEpochMillis = 0, tmOrigin = "")
        }
        fun <T> part(of: (TaskPanel) -> T): T = if (takes(of(this), of(from), of(to))) of(to) else of(this)
        val said = part { it.presence to it.saidAtMillis }
        val pin = part { Triple(it.pinned, it.pins, it.periodUnpinned) }
        val check = part { it.checked to it.checkedAtMillis }
        val rule = part { it.repeat?.copy(skipped = emptySet()) }
        val placed = if (takes(put(this), put(from), put(to))) to else this
        return placed.copy(
            title = part { it.title }, presence = said.first, saidAtMillis = said.second,
            pinned = pin.first, pins = pin.second, periodUnpinned = pin.third,
            categoryIds =
                if (categoryIds == from.categoryIds) to.categoryIds
                else (categoryIds - (from.categoryIds - to.categoryIds.toSet()).toSet()).let { left -> left + (to.categoryIds - from.categoryIds.toSet() - left.toSet()) },
            layoutWeight = part { it.layoutWeight }, checked = check.first, checkedAtMillis = check.second,
            repeat = rule?.let { it.copy(skipped = exceptions(it, from, to, after)) },
        )
    }

    /**
     * The occurrences that are no more of the pattern [rule], this panel's, once those a change of it from [from] to [to] took out are
     * out too, and those it gave back are back. Made after them ([after]), another cadence has other occurrences, but the first; one
     * taken back under them leaves them out.
     */
    private fun TaskPanel.exceptions(rule: PanelRepeat, from: TaskPanel, to: TaskPanel, after: Boolean): Set<Long> {
        fun of(p: TaskPanel): Set<Long> = p.repeat?.let { PanelRepeats.renumbered(it.skipped, it.everyDays, rule.everyDays) }.orEmpty()
        val here = if (!after || repeat?.everyDays == rule.everyDays) of(this) else of(this).filterTo(HashSet()) { it == 0L }
        return here - (of(from) - of(to)) + (of(to) - of(from))
    }
}
