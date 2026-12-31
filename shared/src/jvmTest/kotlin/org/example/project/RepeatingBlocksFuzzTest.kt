package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlinx.datetime.TimeZone
import org.example.project.levels.*
import org.example.project.scheduler.domain.PanelRepeats
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TimelineLevels
import org.example.project.scheduler.model.PanelRepeat
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.HistoryUnitId
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock

/**
 * [TimelineLevelsFuzzTest]'s sessions with **blocks that repeat** among those that stand once, over four days: each occurrence is
 * the pattern's edit there (`docs/scheduler/scheduler requirements.md`: *"the newer one wins. An older edit gives way only where,
 * and as long as, it contradicts newer ones"*), and one that is dragged, given a percentage or removed leaves the others as they are
 * (user rule 2026-10-10). The model is a list of edits, each with its unit of the history: at every slot the timeline is what those
 * still made say, whichever window made or undid them.
 */
class RepeatingBlocksFuzzTest {
    private val daySlots = (DAY / SLOT).toInt()
    private val days = 4
    private val tz = TimeZone.currentSystemDefault()

    /** One edit. [slots]: where it puts the block; [every]: a pattern, in days; [of]: the occurrence of which pattern the block was, by how many days after the first. */
    private class Edit(
        val unit: HistoryUnitId, val block: Int, val what: String, val turn: Int, val slots: Set<Int>? = null, val share: Boolean = false, val percent: Int? = null,
        val every: Int? = null, val of: Pair<Int, Long>? = null,
        /** Of what is only given something where it stands, or is left alone there: since when it stands there. */
        val since: Int? = null,
        /** The occurrence is where its pattern has it, as it was before it was moved: it is the pattern's again. */
        val back: Boolean = false,
    )

    /**
     * Every how many days each block was placed to repeat, in the edit that placed it: it is what the block is, as its kind is, for
     * what other edits say of it once that one is undone.
     */
    private val born = HashMap<Int, Int>()

    /** The percentage the edits [made] say of [block]; null where none says any. */
    private fun saidOf(made: List<Edit>, block: Int): Int? = made.filter { it.block == block && it.percent != null }.maxByOrNull { it.turn }?.percent

    /** Every how many days the edits [made] have [block] repeat; 0 where it stands once. */
    private fun everyOf(made: List<Edit>, block: Int): Int = made.filter { it.block == block && it.every != null }.maxByOrNull { it.turn }?.every ?: born[block] ?: 0

    /**
     * The occurrences of the pattern [block] that are blocks of their own: another cadence numbers them anew, and those made before it
     * name nothing any more, but the first — which is all there is of a block that stands once, what had it repeat being undone.
     */
    private fun outOf(made: List<Edit>, block: Int): Set<Long> {
        val cadences = made.filter { it.block == block && it.every != null }.sortedBy { it.turn }
        val anew = cadences.filterIndexed { i, it -> it.every != (if (i == 0) born[block] ?: 0 else cadences[i - 1].every) }.lastOrNull()?.turn ?: Int.MIN_VALUE
        val every = everyOf(made, block)
        // (one that repeats no more is another of its occurrences, once its first was taken out: the block is that one from there)
        val another = cadences.lastOrNull { it.every == 0 && it.slots != null }?.turn ?: Int.MIN_VALUE
        return made.filter { it.of?.first == block && it.turn > another && (it.of.second == 0L || every > 0 && it.turn > anew && it.of.second % every == 0L) }
            .filter { own -> made.filter { it.block == own.block && it.slots != null }.maxBy { it.turn }.back.not() }.mapTo(HashSet()) { if (every > 0) it.of!!.second / every else 0L }
    }

    /** What the edits [made] say, each occurrence a block of its own. */
    private fun stackOf(made: List<Edit>): List<Placed> =
        made.groupBy { it.block }.flatMap { (block, edits) ->
            val said = edits.sortedBy { it.turn }
            val put = said.lastOrNull { it.slots != null } ?: return@flatMap emptyList()
            val percent = said.lastOrNull { it.percent != null }?.percent ?: 100
            val every = everyOf(made, block)
            val placed = put.since ?: put.turn
            val last = maxOf(placed, said.lastOrNull { it.percent != null }?.turn ?: placed)
            val out = outOf(made, block)
            if (every == 0) return@flatMap if (0L in out) emptyList() else listOf(last to Placed(put.what, put.slots!!, put.share, "$block", placed, percent))
            (0L until days * 2).filter { it !in out }.map { k -> last to Placed(put.what, put.slots!!.mapTo(HashSet()) { it + (k * every).toInt() * daySlots }, put.share, "$block/$k", placed, percent) }
        }.sortedBy { it.first }.map { it.second }

    private fun live(seed: Int, steps: Int) {
        val random = Random(seed)
        val t0 = (1_800_000_000_000L / DAY) * DAY
        var now = t0 - 10 * DAY
        val clockBefore = SchedulerReducer.clock
        SchedulerReducer.clock = object : AppClock { override fun nowMillis() = now }
        SchedulerReducer.stampsWindow = true
        try {
            var state = account()
            born.clear()
            val tasks = listOf("A", "B", "C").associateWith { title -> state.tasks.values.first { it.title == title }.id }
            val edits = ArrayList<Edit>()
            val named = HashMap<String, Int>()
            var blocks = 0
            var turn = 0
            var window = HistoryWindow.Calendar
            val closures = HashMap<Set<String>, Set<String>>()
            val log = ArrayList<String>()
            fun line(s: SchedulerState): List<TaskPanel> = PanelRepeats.expand(s, t0 - DAY, t0 + (days + 1) * DAY, tz).filter { TimelineLevels.participates(it) || PanelRepeats.isOccurrence(it) }
            fun at(p: TaskPanel) = "[${(p.startEpochMillis - t0) / SLOT},${(p.endEpochMillis - t0) / SLOT})"
            fun told(): String {
                fun of(p: TaskPanel) = "${whatOf(p)}${at(p)}@${p.statedAtMillis?.minus(t0 - 10 * DAY)}/${p.saidAtMillis?.minus(t0 - 10 * DAY)}${if (p.tmShare) "s" else ""}${p.presence ?: ""}${p.repeat ?: ""}#${p.id.substringAfter('/')} of ${p.tmBlockId.substringAfter('/')}"
                return "seed $seed, after:\n  " + log.joinToString("\n  ") + "\nshown: " + line(state).sortedBy { it.startEpochMillis }.joinToString(transform = ::of) +
                    "\npanels: " + state.panels.joinToString(transform = ::of) + "\nhidden: " + state.hiddenPanels.joinToString { of(it.panel) } + "\nhistory:" + historyOf(state, t0)
            }
            fun made(): List<Edit> = SchedulerReducer.userUnits(state).let { units -> edits.filter { units[it.unit]?.undone == false } }

            fun check() {
                closures.clear()
                val stack = stackOf(made())
                val said = shownOf(state, stack, closures)
                val shown = line(state)
                val patterns = TimelineLevels.patternsOf(state.panels, state.hiddenPanels)
                val whole = patterns.flatMap { PanelRepeats.occurrences(it, t0 - DAY, t0 + (days + 1) * DAY, tz, first = 0) }
                for (day in 0 until days) for (s in 0 until SLOTS) {
                    val slot = day * daySlots + s
                    val instant = t0 + slot * SLOT
                    fun covers(p: TaskPanel) = p.startEpochMillis <= instant && instant < p.endEpochMillis
                    val drawn = shown.filter(::covers).map(::whatOf).sorted()
                    val expected = said[slot].orEmpty().map { stack[it].what }.distinct().sorted()
                    same(expected, drawn.distinct()) { "the timeline is what the edits say — day $day, slot $s: $expected, not $drawn\n${told()}" }
                    same(drawn.filterNot { it.startsWith("task:") }.distinct(), drawn.filterNot { it.startsWith("task:") }) { "day $day, slot $s\n${told()}" }
                    val kept = (drawn + state.hiddenPanels.filter { !it.record && it.panel.repeat == null && covers(it.panel) }.map { whatOf(it.panel) } + whole.filter(::covers).map(::whatOf)).toSet()
                    same(stack.filter { slot in it.slots }.mapTo(HashSet()) { it.what }, kept) { "nothing the user placed is destroyed, nothing is invented — day $day, slot $s\n${told()}" }
                }
                val ids = state.panels.mapTo(HashSet()) { it.id }
                same(ids.size, state.panels.size) { "one id, one panel\n${told()}" }
                same(true, state.hiddenPanels.none { it.id in ids }) { "a piece is shown or hidden, not both\n${told()}" }
                same(line(state).size, line(state).mapTo(HashSet()) { it.id }.size) { "two occurrences with one id\n${told()}" }
                // The panel that carries a pattern is on the calendar as its first occurrence whole, or not at all.
                for (p in patterns) {
                    val first = 0L !in p.repeat!!.skipped && shown.any { (it.id == p.id || it.id == PanelRepeats.idOf(p.id, 0)) && it.startEpochMillis == p.startEpochMillis && it.endEpochMillis == p.endEpochMillis }
                    same(first, p.id in ids) { "where ${p.id} is kept\n${told()}" }
                }
            }

            /** [intent] made in the window that has the focus; [of] the edits it is, given its unit. */
            fun make(intent: SchedulerIntent, what: String, of: (HistoryUnitId) -> List<Edit>) {
                log += "$window: $what"
                val before = SchedulerReducer.userUnits(state)
                state = SchedulerReducer.reduce(state, intent)
                val units = SchedulerReducer.userUnits(state).keys
                edits.removeAll { it.unit !in units }
                edits += of(units.singleOrNull { it !in before } ?: return)
            }
            fun blocksNow() = state.panels.mapTo(HashSet()) { it.tmBlockId } + state.hiddenPanels.map { it.panel.tmBlockId }
            /** The block [p], a drawn piece, is of, and which occurrence of it: 0 and up of a pattern, none of a block that stands once. */
            fun blockOf(p: TaskPanel): Pair<Int, Long?>? {
                val base = PanelRepeats.occurrenceIdOf(state, p.id)
                return if (base != null) named[PanelRepeats.baseIdOf(base)!!]?.let { it to PanelRepeats.indexOf(base)!! } else named[p.tmBlockId]?.let { it to null }
            }
            fun wholeOf(p: TaskPanel): Placed {
                val (block, k) = blockOf(p)!!
                return stackOf(made()).firstOrNull { it.block == (if (k == null) "$block" else "$block/$k") } ?: error("${p.id} ${at(p)} is of no block the edits say\n${told()}")
            }
            /**
             * Whether [edit], which puts the occurrence its block was at [slots], is its return: *"If the user moves some elements, then
             * moves them back to their original place, the state of the line is the same as before the move"* — where nothing newer than
             * the pattern is there since, and nothing else was said of it.
             */
            fun isBack(edit: Edit, slots: Set<Int>): Boolean {
                val (pattern, day) = made().lastOrNull { it.block == edit.block && it.of != null }?.of ?: return false
                val k = everyOf(made(), pattern).takeIf { it > 0 && day % it == 0L }?.let { day / it } ?: return false
                if (k !in outOf(made(), pattern) || saidOf(made(), edit.block) != saidOf(made(), pattern)) return false
                val stack = stackOf(made() + edit)
                val i = stack.indexOfFirst { it.block == "$pattern/$k" }.takeIf { it >= 0 && stack[it].slots == slots } ?: return false
                val said = shownOf(state, stack, HashMap())
                return slots.all { i in said[it].orEmpty() }
            }
            check()
            repeat(steps) {
                now += 1 + random.nextInt(3) * 1_000L
                if (random.nextInt(4) == 0) {
                    window = if (window == HistoryWindow.Calendar) HistoryWindow.Search else HistoryWindow.Calendar
                    state = SchedulerReducer.reduce(state, SchedulerIntent.FocusWindow(window))
                }
                val drawn = line(state).filter { p -> blockOf(p) != null && p.startEpochMillis >= t0 && p.endEpochMillis <= t0 + days * DAY }
                val roll = random.nextInt(100)
                when {
                    roll < 22 || drawn.isEmpty() -> {
                        val start = random.nextInt(SLOTS - 1)
                        val end = minOf(SLOTS, start + 1 + random.nextInt(18))
                        val day = random.nextInt(days)
                        val slots = (day * daySlots + start until day * daySlots + end).toSet()
                        val title = tasks.keys.random(random)
                        val kind = kinds.random(random).takeIf { random.nextInt(3) == 0 }
                        val every = if (random.nextInt(3) == 0) 1 + random.nextInt(2) else 0
                        val old = blocksNow()
                        val what = kind ?: ("task:" + tasks.getValue(title).value)
                        fun mine() = state.panels.filter(TimelineLevels::participates).first { it.tmBlockId !in old }
                        val from = t0 + slots.min() * SLOT
                        val to = t0 + (slots.max() + 1) * SLOT
                        make(
                            if (kind != null) SchedulerIntent.AddRestrictivePeriod(kind, from, to, every) else SchedulerIntent.AddTaskPanel(tasks.getValue(title), title, from, to, pins),
                            "add ${kind ?: title} day $day [$start,$end)" + if (kind != null && every > 0) " every $every" else "",
                        ) { unit ->
                            named[mine().id] = ++blocks
                            if (kind != null) born[blocks] = every
                            listOf(Edit(unit, blocks, what, ++turn, slots))
                        }
                        if (kind == null && every > 0) {
                            val p = mine()
                            make(SchedulerIntent.UpdateTaskPanel(p.id, p.taskId, p.title, p.startEpochMillis, p.endEpochMillis, pins, repeatEveryDays = every), "${p.id} every $every") { unit ->
                                listOf(Edit(unit, named.getValue(p.id), what, ++turn, slots, every = every))
                            }
                        }
                    }
                    roll < 32 && drawn.any { it.taskId != null } -> {
                        val p = drawn.filter { it.taskId != null }.random(random)
                        val percent = listOf(20, 50, 80, 100).random(random)
                        val (block, k) = blockOf(p)!!
                        val stands = wholeOf(p)
                        // (of the first occurrence, which is the panel, it is said of the pattern)
                        val alone = k != null && PanelRepeats.isOccurrence(p)
                        val old = blocksNow()
                        make(SchedulerIntent.SetPanelPresence(mapOf(p.id to percent / 100.0)), "say ${p.id} ${at(p)} is at $percent %") { unit ->
                            if (!alone) listOf(Edit(unit, block, whatOf(p), ++turn, percent = percent))
                            else {
                                named[(blocksNow() - old).single()] = ++blocks
                                listOf(Edit(unit, blocks, whatOf(p), ++turn, stands.slots, stands.share, percent, of = block to k!! * everyOf(made(), block), since = stands.turn))
                            }
                        }
                    }
                    roll < 58 -> {
                        val p = drawn.random(random)
                        val (block, k) = blockOf(p)!!
                        val held = allSlotsOf(t0, p)
                        val stands = wholeOf(p)
                        val resized = stands.slots == held && random.nextInt(3) == 0
                        val share = p.taskId != null && random.nextInt(4) == 0
                        val day = random.nextInt(days)
                        val from = if (resized) held.min() else day * daySlots + random.nextInt(maxOf(1, SLOTS - held.size + 1))
                        val to = if (resized) minOf(held.min() / daySlots * daySlots + SLOTS, from + 1 + random.nextInt(18)) else from + held.size
                        if (from == held.min() && to == held.max() + 1 || from >= to) return@repeat
                        val slots = if (resized) (from until to).toSet() else stands.slots.mapTo(HashSet()) { it + from - held.min() }
                        val move = SchedulerIntent.UpdateTaskPanel(p.id, p.taskId, p.title, t0 + from * SLOT, t0 + to * SLOT, pins, allowOverlap = share)
                        val old = blocksNow()
                        // (held by the hand, from where it is released: what it leaves is not what is looked at; its fields typed, the first
                        // occurrence's are the pattern's)
                        val typed = k == 0L && !PanelRepeats.isOccurrence(p) && random.nextInt(3) == 0
                        make(if (typed) move else SchedulerIntent.DragBlock(move, org.example.project.scheduler.model.TaskTimeRange(move.startEpochMillis, move.endEpochMillis)), "${if (typed) "type" else "drag"} ${p.id} ${at(p)} -> day ${from / daySlots} [${from % daySlots},${from % daySlots + to - from})" + if (share) " sharing" else "") { unit ->
                            if (k == null || typed) {
                                state.panels.filter { it.id == p.id }.forEach { named[it.tmBlockId] = block }
                                val back = Edit(unit, block, whatOf(p), ++turn, emptySet(), back = true)
                                listOf(if (k == null && !share && isBack(back, slots)) back else Edit(unit, block, whatOf(p), turn, slots, share))
                            } else {
                                val mine = (blocksNow() - old).singleOrNull()
                                if (mine != null) named[mine] = ++blocks else ++blocks
                                listOf(Edit(unit, blocks, whatOf(p), ++turn, slots, share, percent = saidOf(made(), block), of = block to k * everyOf(made(), block)))
                            }
                        }
                    }
                    roll < 68 -> {
                        val p = drawn.random(random)
                        val old = blocksNow()
                        val (block, _) = blockOf(p)!!
                        if (PeriodKinds.isRemovalKind(p.restrictiveKind) && wholeOf(p).slots != allSlotsOf(t0, p)) return@repeat
                        make(SchedulerIntent.RemoveTaskPanel(p.id), "remove ${p.id} ${at(p)}") { unit ->
                            val x = state.panels.filter(TimelineLevels::participates).firstOrNull { it.tmBlockId !in old }
                            if (x == null) listOf(Edit(unit, block, whatOf(p), ++turn, emptySet()))
                            else {
                                named[x.tmBlockId] = ++blocks
                                listOf(Edit(unit, blocks, whatOf(x), ++turn, allSlotsOf(t0, p)))
                            }
                        }
                    }
                    roll < 74 && drawn.any { blockOf(it)!!.second != null } -> {
                        val p = drawn.filter { blockOf(it)!!.second != null }.random(random)
                        val (block, _) = blockOf(p)!!
                        val base = PanelRepeats.patternOf(state, p.id)!!
                        val every = (listOf(0, 1, 2, 3) - base.repeat!!.everyDays).random(random)
                        // Its first occurrence on the calendar is what stays of one that is to repeat no more, as it is.
                        val stack = stackOf(made())
                        val said = shownOf(state, stack, closures)
                        val own = (0L until days * 2).filter { it !in base.repeat!!.skipped }
                        val first = if (every > 0) 0L else own.firstOrNull { k -> said.values.any { at -> at.any { stack[it].block == "$block/$k" } } } ?: own.first()
                        val slots = allSlotsOf(t0, base).mapTo(HashSet()) { it + (first * base.repeat!!.everyDays).toInt() * daySlots }
                        val since = wholeOf(p).turn.takeIf { every == 0 }
                        val share = wholeOf(p).share
                        make(SchedulerIntent.UpdateTaskPanel(p.id, p.taskId, p.title, p.startEpochMillis, p.endEpochMillis, pins, repeatEveryDays = every), "${p.id} is every $every") { unit ->
                            // (to repeat no more says nothing of where it stands, but where another occurrence than the first is what stays)
                            listOf(Edit(unit, block, whatOf(p), ++turn, slots.takeIf { every > 0 || first > 0 }, share, every = every, since = since))
                        }
                    }
                    else -> {
                        val step =
                            when (random.nextInt(8)) {
                                0 -> SchedulerIntent.UndoAll
                                1 -> SchedulerIntent.RedoAll
                                in 2..5 -> SchedulerIntent.Undo
                                else -> SchedulerIntent.Redo
                            }
                        val after = SchedulerReducer.reduce(state, step)
                        // The tasks themselves stay.
                        if (after.tasks.keys != state.tasks.keys || tasks.any { (title, id) -> after.tasks[id]?.title != title }) return@repeat
                        log += "$window: $step"
                        state = after
                    }
                }
                check()
            }
        } finally {
            SchedulerReducer.stampsWindow = false
            SchedulerReducer.clock = clockBefore
        }
    }

    @Test
    fun each_occurrence_is_an_edit_as_any_other() {
        val first = System.getProperty("omniapp.repeatSeed")?.toInt()
        if (first != null) return (first until first + (System.getProperty("omniapp.repeatSeeds")?.toInt() ?: 1)).forEach { live(it, steps = 40) }
        // (then those that found something in the thousands run on 2026-12-25)
        for (seed in (1..300) + listOf(516, 628, 784, 929, 3227, 4082, 5800, 7408, 8610, 8694, 10_120, 11_613)) live(seed, steps = 40)
    }
}
