package org.example.project.scheduler.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.example.project.scheduler.model.TaskTimeRange

/**
 * **The user's modes** (`docs/scheduler/default_scheduler_rules_english.md`, 2026-12-25): five switches, each on or off. What they
 * ask is asked of the chip alone, *"at the position of the chip"*, by the devices' state there ([LineModes.atChip]).
 */
@Serializable
enum class LineMode(
    val title: String,
    /** Before the user ever touched it: *"By default: mode "not resting when unlocked" is off, …"*. */
    val onByDefault: Boolean = false,
) {
    @SerialName("noBreak") NoBreak("no break"),
    @SerialName("notRestingWhenUnlocked") NotRestingWhenUnlocked("not resting when unlocked"),
    @SerialName("lookingWhenLocked") LookingWhenLocked("looking 20 feet away when locked"),
    @SerialName("restingWhenLocked") RestingWhenLocked("resting when locked", onByDefault = true),
    @SerialName("inactivity") Inactivity("inactivity"),
}

/** The user switched [mode] on or off at [atMillis]: from there on, up to the next switch of that mode. */
@Serializable
data class ModeSwitch(val mode: LineMode, val on: Boolean, val atMillis: Long)

object LineModes {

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
     * What the modes [on] ask of the chip, a device of the account [unlocked] or none: one of [ChipMode]'s codes. *"The mode at the
     * chip can be the combination of the states of all devices"*, and of every switch that is on: where two of them cannot both
     * be, the one switched on last is, and of the others what it leaves possible ("no break" is "exhausting the eyes": where the eyes
     * rest by a mode switched on after it, it is not there and refuses nothing).
     *
     * Where they say nothing of "exhausting the eyes" there is none with no device unlocked (*"If the app looks at the records of
     * locks and unlocks …"*, `scheduler_requirements.md`), nor in mode "inactivity": a task would put it there.
     */
    fun atChip(on: List<LineMode>, unlocked: Boolean): Int {
        var eyes: Boolean? = null
        var looking: Boolean? = null
        var noBreak = false
        fun eyes(there: Boolean) {
            if (eyes != null || there && looking == true) return
            eyes = there
            if (there) looking = false
        }
        fun looking(there: Boolean) {
            if (looking != null || there && eyes == true) return
            looking = there
            // (each of the breaks is "looking 20 feet away")
            if (there) eyes = false else noBreak = true
        }
        for (mode in on.asReversed()) when (mode) {
            LineMode.NoBreak -> { eyes(true); if (eyes == true) noBreak = true }
            LineMode.NotRestingWhenUnlocked -> eyes(unlocked)
            LineMode.LookingWhenLocked -> if (!unlocked) looking(true)
            LineMode.RestingWhenLocked -> if (!unlocked) { eyes(false); looking(false) }
            LineMode.Inactivity -> Unit
        }
        if (!unlocked || LineMode.Inactivity in on) eyes(false)
        val code = when {
            looking == true -> ChipMode.LOOKING
            eyes == true -> if (noBreak) ChipMode.EYES_NO_BREAK else ChipMode.EYES
            eyes == false -> if (noBreak) ChipMode.RESTING else ChipMode.NO_EYES
            else -> ChipMode.NOTHING
        }
        val asked = if (LineMode.Inactivity in on) code or ChipMode.NO_TASK else code
        return if (unlocked || ChipMode.locked(asked)) asked else asked or ChipMode.LOCKED
    }

    /**
     * What the modes left on the line over `[fromMillis, untilMillis)`, no device of the account being unlocked over [locked] (in order,
     * apart): the stretches where they left something ([ChipMode.leaves]), what was asked of the chip in each.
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
            if (!ChipMode.leaves(mode)) continue
            val last = out.lastOrNull()
            if (last != null && last.endMillis == a && last.mode == mode) out[out.size - 1] = last.copy(endMillis = b) else out += BreakMachine.Rest(a, b, mode)
        }
        return out
    }
}

/**
 * **What is asked of the chip where it is** ([LineModes.atChip]), as one number: it travels with the line's instant through the plan,
 * the break machine and the calendar (`tpMode`). [NOTHING] and [RESTING] are what builds before 2026-12-25 called "at the screen"
 * and "away" ([DynamicPeriods.MODE_AT_SCREEN], [DynamicPeriods.MODE_AWAY]).
 */
object ChipMode {
    const val NOTHING: Int = 1
    /** No "exhausting the eyes" and no "looking 20 feet away": none of the breaks, each being one. */
    const val RESTING: Int = 2
    /** What the calendar shows of the chip inside a break ([DynamicPeriods.MODE_ON_BREAK]); no switch asks it. */
    const val ON_BREAK: Int = 3
    /** No "exhausting the eyes": a break may be there. */
    const val NO_EYES: Int = 4
    const val LOOKING: Int = 5
    /** "20s break" or "exhausting the eyes". */
    const val EYES: Int = 6
    const val EYES_NO_BREAK: Int = 7
    /** *"Mode "inactivity" → "inactivity""*, with any of the others but [NOTHING]. */
    const val NO_TASK: Int = 16
    /** No device of the account is unlocked, with one of the others that does not say it ([locked]). */
    const val LOCKED: Int = 32

    private fun eyesOf(mode: Int): Int = mode and (NO_TASK - 1)

    /** Is there no "exhausting the eyes" at the chip? */
    fun restsEyes(mode: Int): Boolean = eyesOf(mode).let { it == RESTING || it == NO_EYES || it == LOOKING }

    /** Is there "looking 20 feet away" at the chip? */
    fun looksAway(mode: Int): Boolean = eyesOf(mode) == LOOKING

    /** Is there "exhausting the eyes" at the chip, but in a 20s break? */
    fun usesEyes(mode: Int): Boolean = eyesOf(mode).let { it == EYES || it == EYES_NO_BREAK }

    /** Can the break [label] not be at the chip? */
    fun refuses(mode: Int, label: String): Boolean = when (eyesOf(mode)) {
        RESTING, EYES_NO_BREAK -> true
        EYES -> label != DynamicPeriods.LABEL_20S
        else -> false
    }

    fun refusesEveryBreak(mode: Int): Boolean = eyesOf(mode).let { it == RESTING || it == EYES_NO_BREAK }

    /** Is no task at the chip? */
    fun noTask(mode: Int): Boolean = mode and NO_TASK != 0

    /** Is no device of the account unlocked? */
    fun locked(mode: Int): Boolean = mode and LOCKED != 0 || eyesOf(mode) == RESTING || looksAway(mode)

    /** [mode] in words. */
    fun label(mode: Int): String {
        val eyes = when (eyesOf(mode)) {
            NOTHING, 0 -> null
            RESTING -> "locked: no \"exhausting the eyes\", no break"
            ON_BREAK -> "on a break"
            NO_EYES -> "no \"exhausting the eyes\""
            LOOKING -> "\"looking 20 feet away\""
            EYES -> "\"20s break\" or \"exhausting the eyes\""
            EYES_NO_BREAK -> "\"exhausting the eyes\", no break"
            else -> "unknown"
        }
        return listOfNotNull("locked".takeIf { mode and LOCKED != 0 }, eyes, "no task".takeIf { noTask(mode) }).joinToString(", ").ifEmpty { "a device unlocked" }
    }

    /** Is anything left where the chip goes in it, for the breaks to read? */
    fun leaves(mode: Int): Boolean = restsEyes(mode) || usesEyes(mode)
}
