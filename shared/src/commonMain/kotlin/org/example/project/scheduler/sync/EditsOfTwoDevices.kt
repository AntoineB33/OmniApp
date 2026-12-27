package org.example.project.scheduler.sync

import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.PanelRepeats
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.RulesOnEdits
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TimelineLevels
import org.example.project.scheduler.domain.TreeConstraints
import org.example.project.scheduler.domain.WorkUnderBlocks
import org.example.project.scheduler.model.HiddenPanel
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.ruleline.TimedTooSlow
import org.example.project.scheduler.state.EditsStillMade
import org.example.project.scheduler.state.SchedulerState

/**
 * **The calendar two devices edited without seeing each other's edits, as one line** — the calendar's half of
 * [SnapshotMerge]. `docs/scheduler/scheduler requirements.md`: *"The line is computed from all the user's edits, kept in the
 * order they were made … Where edits contradict each other, directly or through the rules, the newer one wins. An older edit
 * gives way only where, and as long as, it contradicts newer ones"*, and *"Delays in syncing between devices can modify data
 * retroactively."*
 *
 * - **The blocks.** One is ONE element however each device's levels cut it ([TimelineLevels]), so it is merged as one: where
 *   it was put is the later of the two placings, its percentage the later of what was said of it, and each other thing of it
 *   goes by itself. A device that only cut it, under a block of its own, said nothing of it. One that repeats is one block, and
 *   an occurrence each device took out of it another: what each said of that one is said of the same.
 * - **How they stand together** is no edit: it is read again where either device changed the line ([TimelineLevels.settle]),
 *   with the rules the user wrote ([RulesOnEdits]) once [nowMillis] says where the chip is.
 * - **The work done** on each device is added up, instant by instant, and what the other device put over it hides it, as it
 *   would have there ([WorkUnderBlocks]). Two works that cannot be together, each done on a device that did not know of the
 *   other's: the account's stands.
 *
 * Both devices read the same thing of the same edits: whatever this makes is named by where it is, not by a device's counter.
 */
internal class EditsOfTwoDevices(
    private val base: SchedulerState,
    private val local: SchedulerState,
    private val remote: SchedulerState,
    private val written: RowNewer,
    private val nowMillis: Long?,
) {
    private class Piece(val panel: TaskPanel, val shown: Boolean)

    /** A block as one device has it: its pieces, shown and hidden. */
    private class Block(val pieces: List<Piece>) {
        /** A panel of it, as it was last put. */
        val said: TaskPanel = pieces.maxWith(compareBy({ it.panel.statedAtMillis ?: Long.MIN_VALUE }, { it.panel.tmLevel })).panel
        val region: List<TaskTimeRange> = SchedulerDomain.mergeOccupied(pieces.map { spanOf(it.panel) })

        /** All that is said of it, but where it is. */
        val words: Set<TaskPanel> = pieces.mapTo(HashSet()) { wordsOf(it.panel) }

        /** When it was last put somewhere or given a percentage; null where no build said it. */
        val lastSaid: Long? = pieces.mapNotNull { p -> listOfNotNull(p.panel.statedAtMillis, p.panel.saidAtMillis).maxOrNull() }.maxOrNull()

        fun same(other: Block) = region == other.region && words == other.words

        /** Where it was put, and by which edit. */
        val place: List<Any?> = listOf(TimelineLevels.placingOf(said), region)
    }

    /** One device's line: its blocks by their name, and by their id the panels that are no block (a tag, a break). */
    private class Side(state: SchedulerState) {
        val blocks: Map<String, Block> =
            (state.panels.filter(TimelineLevels::participates).map { Piece(it, true) } + state.hiddenPanels.filterNot { it.record }.map { Piece(it.panel, false) })
                .groupBy { it.panel.tmBlockId }.mapValues { Block(it.value) }
        val others: Map<String, TaskPanel> = state.panels.filterNot(TimelineLevels::participates).associateBy { it.id }
    }

    /** What one device has of one block, or of the ones a hand made of it since. */
    private class Part(val blocks: Map<String, Block>, val others: List<TaskPanel>) {
        fun same(o: Part) = others == o.others && blocks.keys == o.blocks.keys && blocks.all { (name, block) -> block.same(o.blocks.getValue(name)) }

        /** Whether its blocks are in the same pieces, too. */
        fun cutAs(o: Part) = cut() == o.cut()

        private fun cut() = blocks.values.flatMap { b -> b.pieces.map { Triple(it.panel.id, spanOf(it.panel), it.shown) } }.toSet()

        val spans: List<TaskTimeRange> get() = blocks.values.flatMap { it.region }
    }

    private class Family(val was: Part, val here: Part, val there: Part) {
        val movedHere = !here.same(was)
        val movedThere = !there.same(was)
        val spans: List<TaskTimeRange> get() = was.spans + here.spans + there.spans
    }

    private val timeZone = TimeZone.currentSystemDefault()

    /** What a device holds of the work done of a task: in its record, and hidden ([HiddenPanel.record]). */
    private class Work(val record: List<TaskTimeRange>, val hidden: List<HiddenPanel>) {
        val under: List<TaskTimeRange> = hidden.map { spanOf(it.panel) }
    }

    /** [merged] — the two accounts as [SnapshotMerge] merged them row by row — with the calendar both devices' edits make. */
    fun on(merged: SchedulerState): SchedulerState {
        val families = families()
        val works = listOf(base, local, remote).map(::worksOf)
        val (worksWere, worksHere, worksThere) = works
        val workedHere = changed(worksWere, worksHere)
        val workedThere = changed(worksWere, worksThere)
        val editedHere = families.any { it.movedHere }
        val editedThere = families.any { it.movedThere }
        val named = families.flatMapTo(LinkedHashSet()) { f -> listOf(f.here, f.there).flatMap { it.blocks.values }.mapNotNull { it.said.taskId } }
        val constraints = RulesOnEdits.constraintsOn(merged, named)
        val asHere = constraints == RulesOnEdits.constraintsOn(local, named)
        val asThere = constraints == RulesOnEdits.constraintsOn(remote, named)
        // One device's line as it is: it was settled where it was made.
        if (!editedHere && workedHere.isEmpty() && asThere) return with(merged, families) { it.there }
        if (!editedThere && workedThere.isEmpty() && asHere) return with(merged, families) { it.here }

        val blocks = with(merged, families, ::merged)
        fun blocksOf(line: SchedulerState) = TimelineLevels.Settled(line.panels, line.hiddenPanels)
        val repeated = listOf(local, remote, blocks).flatMap { TimelineLevels.changedPatterns(blocksOf(base), blocksOf(it), timeZone) }
        val changed = families.filter { it.movedHere || it.movedThere }.flatMap { it.spans } + TimelineLevels.windowsOf(repeated, blocks.panels, blocks.hiddenPanels, nowMillis, timeZone)
        val ahead =
            if (asHere && asThere) emptyList()
            else (blocks.panels + blocks.hiddenPanels.filterNot { it.record }.map { it.panel })
                .filter { TimelineLevels.isSingle(it) && it.endEpochMillis > (nowMillis ?: Long.MIN_VALUE) }.map(::spanOf)
        // (where the work of the past is under an occurrence)
        val lived = repeated.flatMap { p -> TimelineLevels.spansOf(p, p.startEpochMillis, nowMillis ?: p.startEpochMillis, timeZone) }
        fun line(rules: Boolean): SchedulerState {
            val settled = settled(blocks, changed + ahead, if (rules) rulesOf(blocks) else null)
            return withWorks(settled, works, SchedulerDomain.mergeOccupied(changed + lived + workedHere + workedThere), rules)
        }
        return try {
            line(rules = true)
        } catch (e: TimedTooSlow) {
            org.example.project.scheduler.platform.Diagnostics.log("user rules: ${e.message}: two devices' edits are read without them")
            line(rules = false)
        }
    }

    private fun rulesOf(line: SchedulerState): RulesOnEdits? = nowMillis?.let { RulesOnEdits.of(line, it, frozen = null, limit = RULES_WORK) }

    // ---- the blocks ----------------------------------------------------------------------------

    /** The blocks of the three lines, the ones cut from one block with it: a panel is of one family only. */
    private fun families(): List<Family> {
        val sides = listOf(base, local, remote).map(::Side)
        val up = HashMap<String, String>()
        fun root(id: String): String {
            var at = id
            while (true) at = up[at]?.takeIf { it != at } ?: break
            var from = id
            while (from != at) from = up.put(from, at) ?: at
            return at
        }
        fun join(a: String, b: String) = root(a).let { x -> root(b).let { y -> if (x != y) up[x] = y } }
        for (side in sides) for ((name, block) in side.blocks) {
            up.getOrPut(name) { name }
            for (piece in block.pieces) join(piece.panel.id, name)
        }
        // What each took out of a pattern unaware of the other: one occurrence of it, whatever each calls it.
        val (was, here, there) = sides
        fun taken(side: Side) =
            side.blocks.filter { (name, block) -> name !in was.blocks && block.said.patternOrigin.isNotBlank() && PeriodKinds.refusedPeriodOf(block.said.restrictiveKind) == null && PeriodKinds.refusedTaskOf(block.said.restrictiveKind) == null }
                .entries.groupBy({ it.value.said.patternOrigin }, { it.key })
        val takenThere = taken(there)
        for ((origin, names) in taken(here)) takenThere[origin]?.let { others -> (names + others).zipWithNext(::join) }
        val names = LinkedHashMap<String, LinkedHashSet<String>>()
        for (side in sides) for (name in side.blocks.keys) names.getOrPut(root(name)) { LinkedHashSet() } += name
        val ids = up.keys.toList().groupBy(::root)
        return names.map { (root, of) ->
            val (was, here, there) =
                sides.map { side -> Part(of.mapNotNull { name -> side.blocks[name]?.let { name to it } }.toMap(), ids[root].orEmpty().mapNotNull { side.others[it] }) }
            Family(was, here, there)
        }
    }

    /** What both devices' edits make of one block. */
    private fun merged(family: Family): Part {
        val (was, here, there) = Triple(family.was, family.here, family.there)
        // (cut by an edit of another block, on this device alone: its pieces keep the names they have here)
        if (here.same(there)) return if (there.cutAs(was)) here else there
        if (!family.movedHere) return there
        if (!family.movedThere) return here
        val name = (was.blocks.keys + here.blocks.keys + there.blocks.keys).singleOrNull()
        if (name != null && listOf(was, here, there).all { it.others.isEmpty() }) {
            return Part(listOfNotNull(merged(was.blocks[name], here.blocks[name], there.blocks[name])).associateBy { name }, emptyList())
        }
        if (was.blocks.isEmpty()) taken(here, there)?.let { return it }
        // Cut in blocks of its own, or no block any more: as the later of the two devices has it.
        fun last(part: Part, onThisDevice: Boolean): Long? =
            if (part.others.isNotEmpty() || part.blocks.isEmpty()) (was.blocks.values + part.blocks.values).mapNotNull { writtenAt(it, onThisDevice) }.maxOrNull()
            else part.blocks.filter { (name, block) -> was.blocks[name]?.same(block) != true }.values.mapNotNull { it.lastSaid }.maxOrNull()
        val hereIsLater = later(last(here, onThisDevice = true), last(there, onThisDevice = false)) ?: (was.blocks.values + here.blocks.values).firstNotNullOfOrNull(::localNewer)
        return if (hereIsLater == true) here else there
    }

    /** An occurrence each device took out of its pattern: what both said of it, over what it was in that pattern; null where that is not what [here] and [there] are. */
    private fun taken(here: Part, there: Part): Part? {
        val (name, block) = here.blocks.entries.singleOrNull() ?: return null
        val (otherName, other) = there.blocks.entries.singleOrNull() ?: return null
        val origin = block.said.patternOrigin
        val pattern = PanelRepeats.baseOf(base, origin) ?: return null
        val occurrence = PanelRepeats.occurrence(pattern, PanelRepeats.indexOf(origin) ?: return null, timeZone) ?: return null
        if (here.others.isNotEmpty() || there.others.isNotEmpty()) return null
        fun of(origin: String, pieces: List<Piece>) = Block(pieces.map { Piece(it.panel.copy(tmOrigin = origin, patternOrigin = origin), it.shown) })
        val one = merged(of(origin, listOf(Piece(occurrence, true))), of(origin, block.pieces), of(origin, other.pieces)) ?: return null
        val called = if (block.pieces.any { it.panel.id == one.pieces.first().panel.id }) name else otherName
        return Part(mapOf(called to Block(one.pieces.map { Piece(it.panel.copy(tmOrigin = if (it.panel.id == called) "" else called), it.shown) })), emptyList())
    }

    /** The same of a block that has one name on both; null where it is no more. */
    private fun merged(was: Block?, here: Block?, there: Block?): Block? {
        if (here == null || there == null) {
            val kept = here ?: there ?: return null
            if (was == null) return kept
            // One the user had given to the script went as the script saw fit: it never takes away what a hand holds since.
            if (!SchedulerDomain.isUsersEdit(was.said)) { if (SchedulerDomain.isUsersEdit(kept.said)) return kept }
            // One that was the user's went with the edit that had placed it: another one that puts it somewhere stands, unaware of
            // that; what else is said of it is said of nothing.
            else return kept.takeUnless { it.place == was.place }
            val onThisDevice = here != null
            val gone = writtenAt(was, !onThisDevice)
            val said = kept.lastSaid.takeIf { kept.place != was.place || kept.said.presence != was.said.presence } ?: writtenAt(kept, onThisDevice)
            val goneIsLater = later(gone, said) ?: (localNewer(was)?.let { it != onThisDevice } == true)
            return kept.takeUnless { goneIsLater }
        }
        val local = localNewer(here) == true
        if (was == null) return if (later(here.lastSaid, there.lastSaid) ?: local) here else there
        val putHere = here.place != was.place
        val putThere = there.place != was.place
        val hereIsPlace = putHere && (!putThere || later(here.said.statedAtMillis, there.said.statedAtMillis) ?: local)
        val place = if (hereIsPlace) here else there
        val other = if (hereIsPlace) there else here
        val otherIsLater = local != hereIsPlace
        fun percentage(block: Block) = block.said.presence to block.said.saidAtMillis
        val percentage =
            when {
                percentage(here) == percentage(was) -> there
                percentage(there) == percentage(was) -> here
                // (one no build dated is older than one it did)
                later(here.said.saidAtMillis ?: Long.MIN_VALUE, there.said.saidAtMillis ?: Long.MIN_VALUE) ?: local -> here
                else -> there
            }
        val said =
            EditsStillMade.merged(place.said, was.said, other.said) { now, from, to -> now !is TaskPanel && from != to && (now == from || otherIsLater) }
                .copy(presence = percentage.said.presence, saidAtMillis = percentage.said.saidAtMillis)
        // (its first occurrence taken out by one, the repetition stopped by the other)
        if (EditsStillMade.isAllOut(place.said, said, was.said, other.said)) return null
        val words = setOf(wordsOf(said))
        listOf(there, here).firstOrNull { it.region == place.region && it.words == words }?.let { return it }
        if (said.repeat != null && place.pieces.size > 1) {
            // (made to repeat on one device, put here in pieces by the other: a block that repeats is in none, and one with holes repeats nowhere)
            val whole = place.region.singleOrNull() ?: return Block(place.pieces.map { p -> Piece(p.panel.copy(presence = said.presence, saidAtMillis = said.saidAtMillis), p.shown) })
            return Block(listOf(Piece(said.copy(id = said.tmBlockId, startEpochMillis = whole.startEpochMillis, endEpochMillis = whole.endEpochMillis, tmOrigin = ""), true)))
        }
        return Block(
            place.pieces.map { p ->
                Piece(said.copy(id = p.panel.id, startEpochMillis = p.panel.startEpochMillis, endEpochMillis = p.panel.endEpochMillis, tmOrigin = p.panel.tmOrigin), p.shown)
            },
        )
    }

    /** Whether [a] is after [b]; null where that is not known. */
    private fun later(a: Long?, b: Long?): Boolean? = if (a == null || b == null || a == b) null else a > b

    /** When a device last wrote a row of [block]: shown and hidden, a piece is a row of either kind, and may have gone from one to the other since. */
    private fun writtenAt(block: Block, onThisDevice: Boolean): Long? =
        block.pieces.flatMap { p -> KINDS.mapNotNull { written.writtenAt(it, p.panel.id, onThisDevice) } }.maxOrNull()

    private fun localNewer(block: Block): Boolean? = later(writtenAt(block, true), writtenAt(block, false)) ?: block.pieces.firstNotNullOfOrNull { p -> KINDS.firstNotNullOfOrNull { written.localNewer(it, p.panel.id) } }

    /** [merged] with [of] each of the [families], the blocks already there in their place in its list. */
    private fun with(merged: SchedulerState, families: List<Family>, of: (Family) -> Part): SchedulerState {
        val shown = LinkedHashMap<String, TaskPanel>()
        val hidden = LinkedHashMap<String, HiddenPanel>()
        val known = HashSet<String>()
        for (family in families) {
            for (part in listOf(family.was, family.here, family.there)) part.blocks.values.forEach { b -> b.pieces.mapTo(known) { it.panel.id } }
            val part = of(family)
            // (a task one device deleted has no block)
            for (block in part.blocks.values.filter { EditsStillMade.standsFor(merged, it.said) }) for (p in block.pieces) if (p.shown) shown[p.panel.id] = p.panel else hidden[p.panel.id] = HiddenPanel(p.panel)
            for (p in part.others) shown[p.id] = p
        }
        val panels = merged.panels.mapNotNull { if (it.id in known) shown.remove(it.id) else it } + shown.values
        val under = merged.hiddenPanels.mapNotNull { if (!it.record && it.id in known) hidden.remove(it.id) else it } + hidden.values
        return if (panels == merged.panels && under == merged.hiddenPanels) merged else merged.copy(panels = panels, hiddenPanels = under)
    }

    private fun settled(state: SchedulerState, windows: List<TaskTimeRange>, rules: RulesOnEdits?): SchedulerState {
        val names = EditsStillMade.Names(state)
        val settled =
            TimelineLevels.settle(
                state.panels, state.hiddenPanels, TreeConstraints.tasksInPeriods(state), state.periodKindConfig, windows,
                allocate = { names.at(it.tmBlockId, it.startEpochMillis) }, rules = rules, nowMillis = nowMillis, timeZone = timeZone,
            )
        return if (settled.panels === state.panels && settled.hidden === state.hiddenPanels) state else state.copy(panels = settled.panels, hiddenPanels = settled.hidden)
    }

    // ---- the work done -------------------------------------------------------------------------

    private fun worksOf(state: SchedulerState): Map<TaskId, Work> {
        val hidden = state.hiddenPanels.filter { it.record && it.panel.taskId != null }.groupBy { it.panel.taskId!! }
        val out = HashMap<TaskId, Work>()
        for ((id, task) in state.tasks) if (task.record.isNotEmpty() || id in hidden) out[id] = Work(task.record, hidden[id].orEmpty())
        return out
    }

    /** Where the work done, or what is hidden of it, is not the same in [was] and [now]. */
    private fun changed(was: Map<TaskId, Work>, now: Map<TaskId, Work>): List<TaskTimeRange> {
        val out = ArrayList<TaskTimeRange>()
        for (id in was.keys + now.keys) {
            val a = was[id] ?: NONE
            val b = now[id] ?: NONE
            for ((x, y) in listOf(a.record to b.record, a.under to b.under)) {
                if (x == y) continue
                val left = x.toHashSet()
                val come = y.toHashSet()
                x.filterNotTo(out) { it in come }
                y.filterNotTo(out) { it in left }
            }
        }
        return out
    }

    /** [state], whose blocks are settled, with the work of both devices over [windows], and with what the rules make of it there. */
    private fun withWorks(state: SchedulerState, works: List<Map<TaskId, Work>>, windows: List<TaskTimeRange>, rules: Boolean): SchedulerState {
        if (windows.isEmpty()) return state
        val lost = lost(state, works)
        val reading = if (rules) rulesOf(state) else null
        if (reading == null) return withWorks(state, works, windows, lost, Reading.NONE, Reading.NONE, Reading.NONE)
        val around = SchedulerDomain.mergeOccupied(windows.map { TaskTimeRange(it.startEpochMillis - reading.reachMillis, it.endEpochMillis + reading.reachMillis) })
        fun read(line: SchedulerState): Reading = rulesOf(line.copy(userRules = state.userRules))?.let { Reading(it.workRefused(windows), it.laidBehind(windows)) } ?: Reading.NONE
        val here = read(local)
        val there = read(remote)
        var out = withWorks(state, works, around, lost, Reading.NONE, here, there)
        for (step in 1..STEPS) {
            val next = withWorks(state, works, around, lost, read(out), here, there)
            if (next.tasks == out.tasks && next.hiddenPanels == out.hiddenPanels) break
            out = next
        }
        return out
    }

    /** What the rules the user wrote make of a line behind the chip: the work they keep out, by task, and what they put there. */
    private class Reading(val refused: Map<TaskId, List<TaskTimeRange>>, val laid: List<TaskPanel>) {
        companion object {
            val NONE = Reading(emptyMap(), emptyList())
        }
    }

    /** Of the work each device did since they last met, what cannot be with the other's: it is not on the line. */
    private fun lost(state: SchedulerState, works: List<Map<TaskId, Work>>): Map<TaskId, List<TaskTimeRange>> {
        val (was, here, there) = works
        fun done(now: Map<TaskId, Work>): Map<TaskId, List<TaskTimeRange>> =
            now.mapValues { (id, work) ->
                val before = was[id] ?: NONE
                if (work.record == before.record && work.under == before.under) emptyList()
                else {
                    val known = (before.record + before.under).toHashSet()
                    (work.record + work.under).filterNot { it in known }.let { new -> SchedulerDomain.subtractRegions(new, near(before.record + before.under, new)) }
                }
            }.filterValues { it.isNotEmpty() }
        val (stands, gives) = if (written.localIsTheAccount) done(here) to done(there) else done(there) to done(here)
        val out = HashMap<TaskId, List<TaskTimeRange>>()
        for ((id, spans) in gives) {
            val over = stands.filterKeys { TreeConstraints.apart(state, id, it) }.values.flatten()
            SchedulerDomain.intersectRegions(spans, over).takeIf { it.isNotEmpty() }?.let { out[id] = it }
        }
        return out
    }

    private fun withWorks(
        state: SchedulerState, works: List<Map<TaskId, Work>>, around: List<TaskTimeRange>, lost: Map<TaskId, List<TaskTimeRange>>, now: Reading, here: Reading, there: Reading,
    ): SchedulerState {
        val (worksWere, worksHere, worksThere) = works
        val standing = WorkUnderBlocks.standing(state, state.panels + now.laid, around)
        val standingHere = WorkUnderBlocks.standing(local, local.panels + here.laid, around)
        val standingThere = WorkUnderBlocks.standing(remote, remote.panels + there.laid, around)
        val over = WorkUnderBlocks.Over(state, standing)
        val overHere = WorkUnderBlocks.Over(local, standingHere)
        val overThere = WorkUnderBlocks.Over(remote, standingThere)
        val newHere = WorkUnderBlocks.Over(state, notOn(standingHere, standing, around))
        val newThere = WorkUnderBlocks.Over(state, notOn(standingThere, standing, around))
        fun under(over: WorkUnderBlocks.Over, task: Task, spans: List<TaskTimeRange>, refused: List<TaskTimeRange>): List<TaskTimeRange> =
            SchedulerDomain.intersectRegions(spans, spans.flatMap { over.keepOut(task, it) } + refused)
        fun minus(a: List<TaskTimeRange>, vararg b: List<TaskTimeRange>) = SchedulerDomain.subtractRegions(a, b.asList().flatten())
        /** What is on one side only is there; what one side took away is not. */
        fun both(was: List<TaskTimeRange>, a: List<TaskTimeRange>, b: List<TaskTimeRange>): List<TaskTimeRange> =
            SchedulerDomain.mergeOccupied(minus(was, minus(was, a), minus(was, b)) + minus(a, was) + minus(b, was))

        val names = EditsStillMade.Names(state)
        val tasks = HashMap<TaskId, Task>()
        val pieces = HashMap<TaskId, List<HiddenPanel>>()
        for (id in worksWere.keys + worksHere.keys + worksThere.keys) {
            val task = state.tasks[id] ?: continue
            val (was, a, b) = works.map { of -> (of[id] ?: NONE).let { Work(near(it.record, around), it.hidden.filter { h -> near(listOf(spanOf(h.panel)), around).isNotEmpty() }) } }
            if (a.record.isEmpty() && b.record.isEmpty() && a.hidden.isEmpty() && b.hidden.isEmpty()) {
                if (was.record.isEmpty() && was.hidden.isEmpty()) continue
            }
            val done = minus(both(was.record + was.under, a.record + a.under, b.record + b.under), lost[id].orEmpty())
            val hidden = SchedulerDomain.intersectRegions(both(was.under, a.under, b.under), done)
            val out = under(over, task, done, now.refused[id].orEmpty())
            // Given back where all that hid it is known, and is there no more: a break is known to the device that took it alone.
            fun unknown(work: Work, over: WorkUnderBlocks.Over, reading: Reading) = minus(work.under, under(over, task, work.under, reading.refused[id].orEmpty()))
            val back = minus(hidden, out, unknown(a, overHere, here), unknown(b, overThere, there))
            // Hidden where what is over it now was not where it was done: done under it, it stays.
            fun lived(work: Work, new: WorkUnderBlocks.Over, reading: Reading) =
                minus(work.record, under(new, task, work.record, minus(now.refused[id].orEmpty(), reading.refused[id].orEmpty())))
            val gone = minus(SchedulerDomain.intersectRegions(minus(done, hidden), out), lived(a, newHere, here), lived(b, newThere, there))

            val shown = minus(done, hidden)
            val listed = near(task.record, around)
            // (its stretches as they were counted, where they say the same)
            var record = if (SchedulerDomain.mergeOccupied(listed) == SchedulerDomain.mergeOccupied(shown) && listed.sumOf { it.length } == shown.sumOf { it.length }) listed else shown
            record = minus(record, gone)
            for (range in back) record = WorkUnderBlocks.givenBack(record, range)
            val far = task.record.filterNot { it in listed }
            val all = (far + record).sortedWith(compareBy({ it.startEpochMillis }, { it.endEpochMillis }))
            if (all != task.record) tasks[id] = task.copy(record = all)

            val target = SchedulerDomain.mergeOccupied(minus(hidden, back) + gone)
            val had = state.hiddenPanels.filter { it.record && it.panel.taskId == id }
            val hads = had.filter { near(listOf(spanOf(it.panel)), around).isNotEmpty() }
            if (SchedulerDomain.mergeOccupied(hads.map { spanOf(it.panel) }) == target && hads.sumOf { spanOf(it.panel).length } == target.sumOf { it.length }) continue
            var left = target
            val kept = ArrayList<HiddenPanel>(had.filterNot { it in hads })
            for (h in hads) {
                val mine = SchedulerDomain.intersectRegions(left, listOf(spanOf(h.panel)))
                left = minus(left, mine)
                mine.forEachIndexed { i, at -> kept += HiddenPanel(piece(h.panel, if (i == 0) h.id else names.at("$WORK/${id.value}", at.startEpochMillis), at), record = true) }
            }
            for (at in left) kept += HiddenPanel(piece(TaskPanel("", id, task.title, 0, 0), names.at("$WORK/${id.value}", at.startEpochMillis), at), record = true)
            pieces[id] = kept
        }
        if (tasks.isEmpty() && pieces.isEmpty()) return state
        val hidden =
            if (pieces.isEmpty()) state.hiddenPanels
            else {
                val left = LinkedHashMap(pieces.values.flatten().associateBy { it.id })
                state.hiddenPanels.mapNotNull { if (it.record && it.panel.taskId in pieces) left.remove(it.id) else it } + left.values
            }
        return state.copy(tasks = if (tasks.isEmpty()) state.tasks else state.tasks + tasks, hiddenPanels = hidden)
    }

    private fun piece(of: TaskPanel, id: String, at: TaskTimeRange) = of.copy(id = id, startEpochMillis = at.startEpochMillis, endEpochMillis = at.endEpochMillis)

    /** Of [panels], over [around], what a device whose line has [there] does not have there: another edit's, or put by the rules since. */
    private fun notOn(there: List<TaskPanel>, panels: List<TaskPanel>, around: List<TaskTimeRange>): List<TaskPanel> {
        fun saidOf(p: TaskPanel): List<Any?> {
            if (SchedulerDomain.isRuleLaid(p)) return listOf(p.id.substringBefore('/'), p.taskId, p.restrictiveKind)
            val said = TimelineLevels.statementOf(p.copy(repeat = null))
            // (an occurrence by the pattern it is of and its number there, the panel that carries it being the first)
            val pattern = PanelRepeats.baseIdOf(p.id) ?: p.id.takeIf { p.repeat != null } ?: return said
            return said.drop(1) + pattern + (PanelRepeats.indexOf(p.id) ?: 0L)
        }
        fun stands(p: TaskPanel) =
            (TimelineLevels.participates(p) || PanelRepeats.isOccurrence(p) || SchedulerDomain.isRuleLaid(p)) && near(listOf(spanOf(p)), around).isNotEmpty()
        val known = there.filter(::stands).groupBy(::saidOf) { spanOf(it) }
        return panels.filter(::stands).flatMap { p -> SchedulerDomain.subtractRegions(listOf(spanOf(p)), known[saidOf(p)].orEmpty()).map { piece(p, p.id, it) } }
    }

    /** Those of [ranges] that are in [windows], or touch them. */
    private fun near(ranges: List<TaskTimeRange>, windows: List<TaskTimeRange>): List<TaskTimeRange> =
        ranges.filter { r -> windows.any { r.startEpochMillis <= it.endEpochMillis && it.startEpochMillis <= r.endEpochMillis } }

    private companion object {
        /** The work the rules may take to be read on the two lines: no gesture waits for a sync, and it has every edit made since the last. */
        private const val RULES_WORK: Long = 10 * SchedulerDomain.EDIT_RULES_WORK

        /** How many times what the rules put behind the chip and the work it leaves there are read, one after the other. */
        const val STEPS = 4

        /** The rows a piece of a block is one of: shown, or hidden. */
        val KINDS = listOf("panels", "hiddenPanels")

        /** What the id of a hidden stretch of work made here begins with. */
        const val WORK = "panel/work"

        val NONE = Work(emptyList(), emptyList())

        val TaskTimeRange.length: Long get() = endEpochMillis - startEpochMillis

        fun spanOf(panel: TaskPanel) = TaskTimeRange(panel.startEpochMillis, panel.endEpochMillis)

        /** [panel] but which piece it is, and where. */
        fun wordsOf(panel: TaskPanel): TaskPanel =
            panel.copy(id = "", startEpochMillis = 0, endEpochMillis = 0, tmOrigin = "", alternativeTaskId = null, alternativeSpans = emptyList())
    }
}
