package org.example.project.levels

import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.TimelineLevels
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.HistoryUnitId
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock

/** A device of the account: its line, the edits made on it, and those of the other device it knows of. */
internal class OnDevice(val name: String, var state: SchedulerState) {
    /** Those made here that were not dropped for good, in the order they were made. */
    val own = ArrayList<Edit>()

    /** The other device's that still stood when it last met the account, as far as the account knew. */
    var theirs: List<Edit> = emptyList()

    /** Those made here that are not undone. */
    fun standing(): List<Edit> {
        SchedulerReducer.deviceId = { name }
        val units = SchedulerReducer.userUnits(state)
        return own.filter { units[it.unit]?.undone == false }
    }

    fun known(): List<Edit> = standing() + theirs
}

/**
 * Edits made on two devices, each unaware of the other's until it meets the account (`docs/scheduler/scheduler_requirements.md`:
 * *"Delays in syncing between devices can modify data retroactively"*): at every slot of each, the timeline is what the edits it
 * knows of say, in the order they were made, whichever device made them — *"minus those"* it knows to be undone, where they step
 * back and forward along their own ([undoing]): a block whose first edit one took back stands where the other put it, unaware of
 * that. [ruled]: under rules the user wrote, which either device changes on the way where it can [changesRules].
 */
internal abstract class TwoDevicesAtRandom(private val seed: Int, private val undoing: Boolean, private val ruled: Boolean = false) {
    protected val t0 = (1_800_000_000_000L / DAY) * DAY
    protected var now = t0 - 10 * DAY
        private set
    private val log = ArrayList<String>()

    /** [first] on both, the account's own. */
    protected abstract suspend fun open(first: SchedulerState): List<OnDevice>

    /** [device] changed its line: [before], what it was. */
    protected abstract fun edited(device: OnDevice, before: SchedulerState)

    /** [device] and the account give each other what they have, and [OnDevice.state] is what it then holds. */
    protected abstract suspend fun meets(device: OnDevice)

    /** The same of both [devices], in the same instant: neither knows what the other is sending. */
    protected open suspend fun meetAtOnce(devices: List<OnDevice>) = devices.forEach { meets(it) }

    /** Of the edits [known] to a device, those its line is made of; [isThere]: whether a block is on it, shown or hidden. */
    protected open fun read(known: List<Edit>, isThere: (Edit) -> Boolean): List<Edit> = known

    /** Whether what the devices meet through tells which of two texts of the rules is the newer. */
    protected open val changesRules: Boolean = false

    /** Asked once both know all that was done. */
    protected open suspend fun settled(devices: List<OnDevice>) {}

    protected fun told(d: OnDevice): String =
        "seed $seed, on two devices, ${d.name} after:\n  " + log.joinToString("\n  ") + "\n" + drawn(d.name, d.state) +
            "\nedits: " + d.known().sortedBy { it.turn }.joinToString { "${it.block}:${it.what}@${it.turn} ${it.slots?.let { s -> "[${s.min()},${s.max() + 1})" }} ${it.percent ?: ""}${if (it.share) "s" else ""}" } +
            "\nhistory:" + historyOf(d.state, t0)

    protected fun drawn(name: String, s: SchedulerState): String {
        val from = t0 - 10 * DAY
        fun of(p: TaskPanel) =
            "${whatOf(p)}[${(p.startEpochMillis - t0) / SLOT},${(p.endEpochMillis - t0) / SLOT})@${p.statedAtMillis?.minus(from)}/${p.saidAtMillis?.minus(from)}${if (p.tmShare) "s" else ""}${p.presence ?: ""}#${p.id.substringAfter('/')} of ${p.tmBlockId.substringAfter('/')}"
        return "$name shown: " + s.panels.filter(TimelineLevels::participates).sortedBy { it.startEpochMillis }.joinToString(transform = ::of) +
            "\n$name hidden: " + s.hiddenPanels.joinToString { of(it.panel) }
    }

    suspend fun live(steps: Int) {
        val random = Random(seed)
        val clockBefore = SchedulerReducer.clock
        SchedulerReducer.clock = object : AppClock { override fun nowMillis() = now }
        val budgetBefore = SchedulerReducer.editRulesBudget
        // (how long the rules may take is another matter, and the machine's)
        SchedulerReducer.editRulesBudget = 1.minutes
        try {
            val rules = if (ruled) RulesAtRandom(random) else null
            val first = rules?.let { SchedulerReducer.reduce(it.account, SchedulerIntent.SetUserRules(it.next(orNone = false))) } ?: account()
            val tasks = rules?.tasks ?: listOf("A", "B", "C").associateWith { title -> first.tasks.values.first { it.title == title }.id }
            val devices = open(first)
            // What the account was last told each device's edits are.
            val told = HashMap<String, List<Edit>>()
            val named = HashMap<String, Int>()
            var blocks = 0
            var turn = 0
            fun stackOn(d: OnDevice): List<Placed> {
                val there = (d.state.panels.filter(TimelineLevels::participates) + d.state.hiddenPanels.map { it.panel }).mapTo(HashSet()) { named[it.tmBlockId] to whatOf(it) }
                return stackOf(read(d.known()) { e -> (e.block to e.what) in there || (null to e.what) in there })
            }
            fun check(d: OnDevice) {
                SchedulerReducer.deviceId = { SchedulerReducer.LOCAL_DEVICE_ID }
                check(d.state, stackOn(d), t0, HashMap(), rules?.of(d.state).orEmpty()) { told(d) + "\nrules:\n" + d.state.userRules }
            }
            fun knows(d: OnDevice) {
                d.theirs = devices.filter { it !== d }.flatMap { told[it.name].orEmpty() }
                check(d)
            }
            suspend fun meet(d: OnDevice) {
                told[d.name] = d.standing()
                log += "${d.name} meets the account"
                meets(d)
                knows(d)
            }
            suspend fun meetAtOnce() {
                for (d in devices) told[d.name] = d.standing()
                log += "both meet the account at once"
                meetAtOnce(devices)
                // Each then hears of what the other was sending.
                repeat(2) { devices.forEach { meets(it) } }
                devices.forEach(::knows)
            }
            repeat(steps) {
                now += 1 + random.nextInt(3) * 1_000L
                val d = devices.random(random)
                val state = d.state
                val shown = state.panels.filter { TimelineLevels.participates(it) && it.tmBlockId in named }
                val hidden = state.hiddenPanels.filterNot { it.record }.mapTo(HashSet()) { it.panel.tmBlockId }
                fun whole(p: TaskPanel) = p.tmBlockId !in hidden && shown.count { it.tmBlockId == p.tmBlockId } == 1
                fun blocksNow() = d.state.panels.mapTo(HashSet()) { it.tmBlockId } + d.state.hiddenPanels.map { it.panel.tmBlockId }
                /** [intent] made on [d]; [of] the edit it is, given its unit. */
                fun make(intent: SchedulerIntent, told: String, of: (HistoryUnitId) -> Edit?) {
                    log += "${d.name}: $told"
                    SchedulerReducer.deviceId = { d.name }
                    val before = d.state
                    val units = SchedulerReducer.userUnits(before).keys
                    d.state = SchedulerReducer.reduce(before, intent)
                    val after = SchedulerReducer.userUnits(d.state).keys
                    // (dropped by this one: deleted for good)
                    d.own.removeAll { it.unit !in after }
                    after.singleOrNull { it !in units }?.let { unit -> of(unit)?.let { d.own += it } } ?: if (d.state === before) return else Unit
                    edited(d, before)
                }
                val roll = random.nextInt(100)
                when {
                    rules != null && changesRules && random.nextInt(15) == 0 -> {
                        val text = rules.next()
                        make(SchedulerIntent.SetUserRules(text), "rules:\n    " + text.replace("\n", "\n    ")) { null }
                    }
                    roll < 28 || shown.isEmpty() -> {
                        val from = random.nextInt(SLOTS - 1)
                        val to = minOf(SLOTS, from + 1 + random.nextInt(18))
                        val title = tasks.keys.random(random)
                        val kind = (if (ruled) PeriodKinds.NO_SCREEN else kinds.random(random)).takeIf { random.nextInt(3) == 0 }
                        val old = blocksNow()
                        make(
                            if (kind != null) SchedulerIntent.AddRestrictivePeriod(kind, t0 + from * SLOT, t0 + to * SLOT)
                            else SchedulerIntent.AddTaskPanel(tasks.getValue(title), title, t0 + from * SLOT, t0 + to * SLOT, pins),
                            "add ${kind ?: title} [$from,$to)",
                        ) { unit ->
                            named[d.state.panels.filter(TimelineLevels::participates).first { it.tmBlockId !in old }.tmBlockId] = ++blocks
                            Edit(unit, blocks, kind ?: ("task:" + tasks.getValue(title).value), ++turn, (from until to).toSet(), false, null)
                        }
                    }
                    roll < 37 && shown.any { it.taskId != null } -> {
                        val panel = shown.filter { it.taskId != null }.random(random)
                        val percent = listOf(20, 50, 80, 100).random(random)
                        make(SchedulerIntent.SetPanelPresence(mapOf(panel.id to percent / 100.0)), "say ${panel.id} is at $percent %") { unit ->
                            Edit(unit, named.getValue(panel.tmBlockId), whatOf(panel), ++turn, null, false, percent)
                        }
                    }
                    roll < 62 -> {
                        val panel = shown.random(random)
                        val block = named.getValue(panel.tmBlockId)
                        val at = allSlotsOf(t0, panel)
                        val resized = whole(panel) && random.nextInt(3) == 0
                        val share = panel.taskId != null && random.nextInt(4) == 0
                        val from = if (resized) at.min() else random.nextInt(maxOf(1, SLOTS - at.size + 1))
                        val to = if (resized) minOf(SLOTS, from + 1 + random.nextInt(18)) else from + at.size
                        if (from == at.min() && to == at.max() + 1 || from >= to) return@repeat
                        val slots = if (resized) (from until to).toSet() else stackOn(d).single { it.block == "$block" }.slots.mapTo(HashSet()) { it + from - at.min() }
                        make(
                            SchedulerIntent.UpdateTaskPanel(panel.id, panel.taskId, panel.title, t0 + from * SLOT, t0 + to * SLOT, pins, allowOverlap = share),
                            "move ${panel.id} [${at.min()},${at.max() + 1}) -> [$from,$to)" + if (share) " sharing" else "",
                        ) { unit -> Edit(unit, block, whatOf(panel), ++turn, slots, share, null) }
                    }
                    roll < 71 && shown.any(::whole) -> {
                        val panel = shown.filter(::whole).random(random)
                        val old = blocksNow()
                        val knew = d.known()
                        make(SchedulerIntent.RemoveTaskPanel(panel.id), "remove ${panel.id}") { unit ->
                            val x = d.state.panels.filter(TimelineLevels::participates).firstOrNull { it.tmBlockId !in old }
                            if (x == null) Edit(unit, named.getValue(panel.tmBlockId), whatOf(panel), ++turn, null, false, null, knew)
                            else {
                                named[x.tmBlockId] = ++blocks
                                Edit(unit, blocks, whatOf(x), ++turn, allSlotsOf(t0, panel), false, null)
                            }
                        }
                    }
                    roll < 80 && undoing -> {
                        val step = if (random.nextInt(3) == 0) SchedulerIntent.Redo else SchedulerIntent.Undo
                        SchedulerReducer.deviceId = { d.name }
                        val before = d.state
                        val after = SchedulerReducer.reduce(before, step)
                        // The tasks themselves stay.
                        if (after === before || tasks.any { (title, id) -> after.tasks[id]?.title != title }) return@repeat
                        d.state = after
                        log += "${d.name}: $step"
                        edited(d, before)
                    }
                    else -> { if (random.nextInt(4) == 0) meetAtOnce() else meet(d); return@repeat }
                }
                check(d)
            }
            repeat(2) { devices.forEach { meet(it) } }
            // (what the last of them read of the other's edits is sent)
            devices.forEach { meets(it) }
            settled(devices)
        } finally {
            SchedulerReducer.deviceId = { SchedulerReducer.LOCAL_DEVICE_ID }
            SchedulerReducer.editRulesBudget = budgetBefore
            SchedulerReducer.clock = clockBefore
        }
    }
}
