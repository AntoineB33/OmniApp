package org.example.project.scheduler.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import org.example.project.scheduler.model.TaskTimeRange

/**
 * **The user's modes** (`docs/scheduler/default constraints and optimization goals.md`, 2026-12-27): five switches, each on or off. What
 * they ask is asked of the chip alone, *"at the position of the chip"*, by the devices' state there ([LineModes.atChip]).
 *
 * Those of 2026-12-25 ("no break", "not resting when unlocked", "looking 20 feet away when locked", "resting when locked") are gone: a
 * switch of one, in a payload an older build wrote, is dropped ([ModeSwitchesSerializer]).
 */
@Serializable
enum class LineMode(
    val title: String,
    /** Before the user ever touched it: *"Modes on by default"*. */
    val onByDefault: Boolean = false,
) {
    @SerialName("intensiveWhenScreenOn") IntensiveWhenScreenOn("high eye-strain when screen on", onByDefault = true),
    @SerialName("readingABook") ReadingABook("reading a book"),
    @SerialName("lessIntensiveWhenScreenOn") LessIntensiveWhenScreenOn("light eye-strain when screen on"),
    @SerialName("lessIntensive") LessIntensive("light eye-strain"),
    @SerialName("inactivity") Inactivity("inactivity"),
}

/** The switches as stored, those of a mode this build does not have left out: an older build's, or a newer one's. */
object ModeSwitchesSerializer : JsonTransformingSerializer<List<ModeSwitch>>(ListSerializer(ModeSwitch.serializer())) {
    private val known by lazy { LineMode.serializer().descriptor.let { d -> (0 until d.elementsCount).mapTo(HashSet()) { d.getElementName(it) } } }

    override fun transformDeserialize(element: JsonElement): JsonElement =
        if (element !is JsonArray) element
        else JsonArray(element.filter { ((it as? JsonObject)?.get("mode") as? JsonPrimitive)?.content in known })
}

/** The user switched [mode] on or off at [atMillis]: from there on, up to the next switch of that mode. */
@Serializable
data class ModeSwitch(val mode: LineMode, val on: Boolean, val atMillis: Long)

object LineModes {

    /** The modes the documents renamed on 2026-12-27, by the names a rule may have been written with. */
    val FORMER_TITLES: Map<String, LineMode> =
        mapOf(
            "intensive screen tasks when screen on" to LineMode.IntensiveWhenScreenOn,
            "less intensive screen tasks when screen on" to LineMode.LessIntensiveWhenScreenOn,
            "less intensive screen tasks" to LineMode.LessIntensive,
        )

    /** How long a switch another one has replaced is kept: past what the line behind the chip is ever read again over. */
    private const val KEPT_MILLIS = 15L * 24 * 60 * 60_000

    private fun of(switches: List<ModeSwitch>, mode: LineMode): List<ModeSwitch> = switches.filter { it.mode == mode }.sortedBy { it.atMillis }

    /** Is [mode] on, by the last switch of it? */
    fun isOn(switches: List<ModeSwitch>, mode: LineMode): Boolean = of(switches, mode).lastOrNull()?.on ?: mode.onByDefault

    /** Since when [mode] is on; null: it is off, or on by default. */
    fun onSince(switches: List<ModeSwitch>, mode: LineMode): Long? = of(switches, mode).takeIf { it.lastOrNull()?.on == true }?.takeLastWhile { it.on }?.first()?.atMillis

    /** [switches] with [mode] switched at [atMillis]. */
    fun switched(switches: List<ModeSwitch>, mode: LineMode, on: Boolean, atMillis: Long): List<ModeSwitch> {
        val floor = atMillis - KEPT_MILLIS
        val all = switches.filterNot { it.mode == mode && it.atMillis >= atMillis } + ModeSwitch(mode, on, atMillis)
        return ordered(LineMode.entries.flatMap { m -> of(all, m).let { l -> l.filterIndexed { i, s -> s.atMillis > floor || i == l.size - 1 || l[i + 1].atMillis > floor } } })
    }

    // ------------------------------------------------ what a switch does to the other modes

    /** Which kind of screen task [mode] asks for, a screen being on: true a less intensive one, null neither. */
    private fun asksLess(mode: LineMode): Boolean? =
        when (mode) {
            LineMode.IntensiveWhenScreenOn, LineMode.ReadingABook -> false
            LineMode.LessIntensiveWhenScreenOn, LineMode.LessIntensive -> true
            LineMode.Inactivity -> null
        }

    /**
     * *"Some combination of modes are impossible"*: the pairs among [on] that ask for "high eye-strain" and for "light
     * eye-strain", which cannot both be, once a screen is on.
     */
    fun impossible(on: Collection<LineMode>): List<Pair<LineMode, LineMode>> {
        val less = on.filter { asksLess(it) == true }.sorted()
        return on.filter { asksLess(it) == false }.sorted().flatMap { a -> less.map { a to it } }
    }

    /** [impossible] in words; null: [on] can be. */
    fun whyImpossible(on: Collection<LineMode>): String? =
        impossible(on).takeIf { it.isNotEmpty() }?.joinToString("; ") { (a, b) -> "\"${a.title}\" and \"${b.title}\" cannot both be on" }

    /**
     * What switching [mode] on or off does to the other modes, before the user says otherwise ([actionOf]). On: those it cannot be with
     * go off. Off, for a less intensive one: back to the mode on by default, which it had switched off.
     */
    fun defaultAction(mode: LineMode, on: Boolean): Map<LineMode, Boolean> =
        when {
            on -> LineMode.entries.filter { impossible(listOf(mode, it)).isNotEmpty() }.associateWith { false }
            asksLess(mode) == true -> LineMode.entries.filter { it != mode && asksLess(it) == true }.associateWith { false } + (LineMode.IntensiveWhenScreenOn to true)
            else -> emptyMap()
        }

    private fun actionKey(mode: LineMode, on: Boolean): String = mode.name + if (on) "|on" else "|off"

    /** [defaultAction], or what the user made of it ([org.example.project.scheduler.state.SchedulerState.modeActions]). */
    fun actionOf(actions: Map<String, String>, mode: LineMode, on: Boolean): Map<LineMode, Boolean> {
        val said = actions[actionKey(mode, on)] ?: return defaultAction(mode, on)
        return said.split(',').mapNotNull { t -> LineMode.entries.firstOrNull { it.name == t.drop(1) && it != mode }?.let { it to t.startsWith("+") } }.toMap()
    }

    fun isCustom(actions: Map<String, String>, mode: LineMode, on: Boolean): Boolean = actionKey(mode, on) in actions

    /** [actions] with that of switching [mode] on or off being [does]; null: the default one again. */
    fun withAction(actions: Map<String, String>, mode: LineMode, on: Boolean, does: Map<LineMode, Boolean>?): Map<String, String> {
        val key = actionKey(mode, on)
        val kept = does?.minus(mode)
        if (kept == null || kept == defaultAction(mode, on)) return actions - key
        return actions + (key to kept.entries.sortedBy { it.key }.joinToString(",") { (if (it.value) "+" else "-") + it.key.name })
    }

    /** What is impossible in that action whatever else is on: what it leaves on for certain. Null: nothing. */
    fun whyActionImpossible(actions: Map<String, String>, mode: LineMode, on: Boolean): String? =
        whyImpossible((actionOf(actions, mode, on) + (mode to on)).filterValues { it }.keys)

    /** [switches] with [mode] switched at [atMillis], and with it every other its action switches that is not so already. */
    fun switchedWithItsAction(switches: List<ModeSwitch>, actions: Map<String, String>, mode: LineMode, on: Boolean, atMillis: Long): List<ModeSwitch> {
        var out = switched(switches, mode, on, atMillis)
        for ((other, to) in actionOf(actions, mode, on)) if (isOn(out, other) != to) out = switched(out, other, to, atMillis)
        return out
    }

    /** The modes on after the last switch of each. */
    fun onNow(switches: List<ModeSwitch>): List<LineMode> = onAt(switches, Long.MAX_VALUE)

    private fun ordered(switches: List<ModeSwitch>): List<ModeSwitch> = switches.sortedWith(compareBy({ it.atMillis }, { it.mode.ordinal }))

    /** What two devices switched since [base], as one list: each keeps what it did and what it took back. */
    fun merged(base: List<ModeSwitch>, local: List<ModeSwitch>, remote: List<ModeSwitch>): List<ModeSwitch> {
        val gone = (base - local.toSet()) + (base - remote.toSet())
        return ordered((local + remote).distinct() - gone.toSet())
    }

    /** The switches of [mode] as one text ([org.example.project.scheduler.persistence.SettingEntries]); null: none. */
    fun textOf(switches: List<ModeSwitch>, mode: LineMode): String? =
        of(switches, mode).takeIf { it.isNotEmpty() }?.joinToString(",") { (if (it.on) "+" else "-") + it.atMillis }

    /** [switches] with those of [mode] being [text]'s. */
    fun withText(switches: List<ModeSwitch>, mode: LineMode, text: String?): List<ModeSwitch> =
        ordered(
            switches.filterNot { it.mode == mode } +
                text.orEmpty().split(',').mapNotNull { t -> t.drop(1).toLongOrNull()?.let { ModeSwitch(mode, t.startsWith("+"), it) } },
        )

    /** The first position from which the modes on are not the same by [a] and by [b]; null: they always are. */
    fun firstDifference(a: List<ModeSwitch>, b: List<ModeSwitch>): Long? {
        if (a == b) return null
        if (onAt(a, Long.MIN_VALUE + 1) != onAt(b, Long.MIN_VALUE + 1)) return Long.MIN_VALUE + 1
        return (a + b).map { it.atMillis }.distinct().sorted().firstOrNull { onAt(a, it) != onAt(b, it) }
    }

    /** The modes on at [atMillis], the one switched on last at the end: those on by default were on before every other. */
    fun onAt(switches: List<ModeSwitch>, atMillis: Long): List<LineMode> {
        val last = HashMap<LineMode, ModeSwitch>()
        for (s in switches) {
            if (s.atMillis > atMillis) continue
            val known = last[s.mode]
            if (known == null || s.atMillis >= known.atMillis) last[s.mode] = s
        }
        return LineMode.entries.filter { last[it]?.on ?: it.onByDefault }.sortedBy { last[it]?.atMillis ?: Long.MIN_VALUE }
    }

    /**
     * What the modes [on] ask of the chip, a screen of the account being on ([unlocked]) or none: one of [ChipMode]'s codes. "high
     * eye-strain" and "light eye-strain" cannot both be: of two modes that ask one each, the one switched on last has it.
     * With every screen off, and no mode that asks for one all the same, nothing is asked: what is planned goes on.
     */
    fun atChip(on: List<LineMode>, unlocked: Boolean): Int {
        val eyes = on.asReversed().firstNotNullOfOrNull { mode ->
            when (mode) {
                LineMode.IntensiveWhenScreenOn -> ChipMode.INTENSIVE.takeIf { unlocked }
                LineMode.ReadingABook -> ChipMode.INTENSIVE
                LineMode.LessIntensiveWhenScreenOn -> ChipMode.LESS_INTENSIVE.takeIf { unlocked }
                LineMode.LessIntensive -> ChipMode.LESS_INTENSIVE
                LineMode.Inactivity -> null
            }
        } ?: ChipMode.NOTHING
        val asked = if (LineMode.Inactivity in on) eyes or ChipMode.NO_TASK else eyes
        return if (unlocked) asked else asked or ChipMode.LOCKED
    }

    /**
     * What the modes left on the line over `[fromMillis, untilMillis)`, no device of the account being unlocked over [locked] (in order,
     * apart): the stretches the machine keeps ([ChipMode.remembered]), what was asked of the chip in each.
     */
    fun passed(switches: List<ModeSwitch>, locked: List<TaskTimeRange>, fromMillis: Long, untilMillis: Long): List<BreakMachine.Rest> {
        if (untilMillis <= fromMillis) return emptyList()
        val edges =
            (listOf(fromMillis, untilMillis) + switches.map { it.atMillis } + locked.flatMap { listOf(it.startEpochMillis, it.endEpochMillis) })
                .filter { it in fromMillis..untilMillis }.distinct().sorted()
        val out = ArrayList<BreakMachine.Rest>()
        var next = 0
        for ((a, b) in edges.zipWithNext()) {
            while (next < locked.size && locked[next].endEpochMillis <= a) next++
            val mode = atChip(onAt(switches, a), unlocked = next >= locked.size || locked[next].startEpochMillis > a)
            if (!ChipMode.remembered(mode)) continue
            val last = out.lastOrNull()
            if (last != null && last.endMillis == a && last.mode == mode) out[out.size - 1] = last.copy(endMillis = b) else out += BreakMachine.Rest(a, b, mode)
        }
        return out
    }
}

/**
 * **What is asked of the chip where it is** ([LineModes.atChip]), as one number: it travels with the line's instant through the plan,
 * the break machine and the calendar (`tpMode`). The codes are in the stored machine: never renumber one a release wrote.
 */
object ChipMode {
    const val NOTHING: Int = 1
    /** What builds before 2026-12-27 asked where the eyes rested: only read, in a machine one of them stored. */
    const val RESTING: Int = 2
    private const val NO_EYES: Int = 4
    private const val LOOKING: Int = 5
    private const val EYES: Int = 6
    /** What the calendar shows of the chip inside a break ([DynamicPeriods.MODE_ON_BREAK]); no switch asks it. */
    const val ON_BREAK: Int = 3
    /** "high eye-strain": no "eye rest and moving". */
    const val INTENSIVE: Int = 7
    /** "light eye-strain": no "eye rest and moving" either. */
    const val LESS_INTENSIVE: Int = 8
    /** *"mode "inactivity" → no task"*, with any of the others. */
    const val NO_TASK: Int = 16
    /** No device of the account has its screen on, with any of the others. */
    const val LOCKED: Int = 32

    private fun eyesOf(mode: Int): Int = mode and (NO_TASK - 1)

    /** Is there no screen task at the chip? No mode asks it any more. */
    fun restsEyes(mode: Int): Boolean = eyesOf(mode).let { it == RESTING || it == NO_EYES || it == LOOKING }

    /** Is there a screen task at the chip, of either kind, whatever is planned? */
    fun usesEyes(mode: Int): Boolean = eyesOf(mode).let { it == EYES || it == INTENSIVE || it == LESS_INTENSIVE }

    fun lessIntensive(mode: Int): Boolean = eyesOf(mode) == LESS_INTENSIVE

    /** Can the break [label] not be at the chip? */
    @Suppress("UNUSED_PARAMETER")
    fun refuses(mode: Int, label: String): Boolean = refusesEveryBreak(mode)

    fun refusesEveryBreak(mode: Int): Boolean = usesEyes(mode) || eyesOf(mode) == RESTING

    /** Is no task at the chip? */
    fun noTask(mode: Int): Boolean = mode and NO_TASK != 0

    /** Has no device of the account its screen on? */
    fun locked(mode: Int): Boolean = mode and LOCKED != 0 || eyesOf(mode) == RESTING || eyesOf(mode) == LOOKING

    /** [mode] in words. */
    fun label(mode: Int): String {
        val eyes = when (eyesOf(mode)) {
            NOTHING, 0 -> null
            RESTING, NO_EYES, LOOKING -> "no screen task"
            ON_BREAK -> "on a break"
            EYES, INTENSIVE -> "\"high eye-strain\""
            LESS_INTENSIVE -> "\"light eye-strain\""
            else -> "unknown"
        }
        return listOfNotNull(if (mode and LOCKED != 0) "every screen off" else null, eyes, "no task".takeIf { noTask(mode) }).joinToString(", ").ifEmpty { "a screen on" }
    }

    /** Is anything left where the chip goes in it, for the breaks to read? */
    fun leaves(mode: Int): Boolean = restsEyes(mode) || usesEyes(mode)

    /** Is it kept where the line went in it? Every screen off is too, though it changes no break ahead: one begun there was told to nobody. */
    fun remembered(mode: Int): Boolean = leaves(mode) || locked(mode)
}
