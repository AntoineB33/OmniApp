package org.example.project.scheduler.domain

import kotlin.time.Instant
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.SchedulerState

/**
 * *"The timeline is infinite forward and
 * backward, and the pre-placed tasks and restrictive periods can be in infinite patterns."*
 *
 * A panel carrying a [org.example.project.scheduler.model.PanelRepeat] is the first occurrence of a pattern; every
 * later one is DERIVED here, for whatever window is asked about — the fill's, the recurrence bars', the calendar's —
 * and never stored or synced — less the pattern's exceptions (`docs/scheduler_input_requirements.md`: an occurrence
 * dragged or edited by hand leaves the pattern, [org.example.project.scheduler.model.PanelRepeat.skipped]), and less what the
 * blocks newer than the pattern take of them ([TimelineLevels.occurrences]: `docs/scheduler/scheduler requirements.md`, *"the newer
 * one wins"*). They are the one funnel for "where does this pattern put its occurrences", so the plan,
 * the breaks and the calendar cannot disagree about it.
 */
object PanelRepeats {
    /**
     * The id prefix of a derived occurrence: `repeat/{base id}/{k}`. Number 0 is the first, which is the panel that carries the
     * pattern while it shows whole, and derived like the others while it does not ([TimelineLevels.isPattern]).
     */
    const val OCCURRENCE_ID_PREFIX: String = "repeat/"

    /** What the id of a later piece of an occurrence a newer block cuts carries after the occurrence's own, before where it starts. */
    private const val PIECE_SEPARATOR: String = "@"

    /** Whether [panel] is a derived occurrence of a repeating panel, or a piece of one. */
    fun isOccurrence(panel: TaskPanel): Boolean = isOccurrenceId(panel.id)

    fun isOccurrenceId(id: String): Boolean = id.startsWith(OCCURRENCE_ID_PREFIX)

    /** The id of occurrence [k] of the pattern the panel [baseId] carries. */
    fun idOf(baseId: String, k: Long): String = "$OCCURRENCE_ID_PREFIX$baseId/$k"

    /** The id of the panel an occurrence was derived from, or null when [id] is not an occurrence's. */
    fun baseIdOf(id: String): String? =
        if (!id.startsWith(OCCURRENCE_ID_PREFIX)) null else id.removePrefix(OCCURRENCE_ID_PREFIX).substringBeforeLast('/')

    /** The panel that carries the pattern the occurrence [id] is of, whole, among [state]'s panels or its hidden ones; null: there is none. */
    fun baseOf(state: SchedulerState, id: String): TaskPanel? =
        baseIdOf(id)?.let { base ->
            state.panels.firstOrNull { it.id == base && it.repeat != null } ?: state.hiddenPanels.firstOrNull { it.id == base && !it.record && it.panel.repeat != null }?.panel
        }

    /**
     * The occurrences of [base]'s pattern from number [first] on that overlap `[fromMillis, toMillis)`, whole: each one `k *
     * everyDays` local days after the first, at the same local time of day (so a daily period stays at its hour
     * across a daylight-saving change), as long as the first one, and none starting at or after `untilMillis`.
     */
    fun occurrences(base: TaskPanel, fromMillis: Long, toMillis: Long, timeZone: TimeZone, first: Long = 1): List<TaskPanel> {
        val rule = base.repeat ?: return emptyList()
        if (rule.everyDays <= 0 || toMillis <= fromMillis || isOccurrence(base)) return emptyList()
        val duration = base.endEpochMillis - base.startEpochMillis
        if (duration <= 0) return emptyList()
        val at = Instant.fromEpochMilliseconds(base.startEpochMillis).toLocalDateTime(timeZone)
        val stepMillis = rule.everyDays * DAY_MILLIS
        // The range of k whose occurrence can overlap the window, widened by one on each side for the hour a
        // daylight-saving change can move an occurrence by.
        val kFrom = maxOf(first, (fromMillis - duration - base.startEpochMillis).floorDiv(stepMillis) - 1)
        val kTo = (toMillis - base.startEpochMillis).floorDiv(stepMillis) + 1
        val out = ArrayList<TaskPanel>()
        var k = kFrom
        while (k <= kTo) {
            val start =
                if (k == 0L) base.startEpochMillis
                else LocalDateTime(at.date.plus(DatePeriod(days = (k * rule.everyDays).toInt())), at.time).toInstant(timeZone).toEpochMilliseconds()
            if (k > 0 && rule.untilMillis != null && start >= rule.untilMillis) break
            val end = start + duration
            // An occurrence the user took out of the pattern by hand ([PanelRepeat.skipped]) is a panel of its own.
            if (k !in rule.skipped && end > fromMillis && start < toMillis) {
                out +=
                    base.copy(
                        id = idOf(base.id, k),
                        startEpochMillis = start,
                        endEpochMillis = end,
                        repeat = null,
                        auto = false,
                        alternativeTaskId = null,
                        alternativeSpans = emptyList(),
                    )
            }
            k++
        }
        return out
    }

    /** Occurrence [k] of [base]'s pattern, whole, or null when it has none (ended, taken out of it, or no pattern). */
    fun occurrence(base: TaskPanel, k: Long, timeZone: TimeZone): TaskPanel? {
        val rule = base.repeat ?: return null
        if (k < 0 || rule.everyDays <= 0) return null
        val approx = base.startEpochMillis + k * rule.everyDays * DAY_MILLIS
        return occurrences(base, approx - DAY_MILLIS, approx + DAY_MILLIS, timeZone, first = 0).firstOrNull { it.id == idOf(base.id, k) }
    }

    /** The occurrences [skipped] of a pattern every [from] days, as one every [to] days from the same start numbers them; those it does not have are none of its. */
    fun renumbered(skipped: Set<Long>, from: Int, to: Int): Set<Long> =
        if (from == to) skipped else skipped.mapNotNullTo(HashSet()) { k -> (k * from).takeIf { it % to == 0L }?.div(to) }

    /** The occurrence number an occurrence's id carries, a piece's too, or null. */
    fun indexOf(id: String): Long? = if (!id.startsWith(OCCURRENCE_ID_PREFIX)) null else id.substringAfterLast('/').substringBefore(PIECE_SEPARATOR).toLongOrNull()

    /**
     * [panels] — [state]'s, or what a caller made of them — with the occurrences of every pattern of [state] over `[fromMillis,
     * toMillis)` beside them, each as the newer blocks leave it ([TimelineLevels.occurrences]) — and any
     * occurrence a previous expansion left in the list dropped first, so asking twice never doubles them. The same
     * list when nothing repeats.
     */
    fun expand(state: SchedulerState, fromMillis: Long, toMillis: Long, timeZone: TimeZone, panels: List<TaskPanel> = state.panels): List<TaskPanel> {
        if (state.hiddenPanels.none { !it.record && it.panel.repeat != null } && panels.none { it.repeat != null || isOccurrence(it) }) return panels
        val own = panels.filterNot(::isOccurrence)
        val carrying = own.filter { it.repeat != null }.mapTo(HashSet()) { idOf(it.id, 0) }
        val tasks = TreeConstraints.tasksInPeriods(state)
        return own +
            TimelineLevels.occurrences(own, state.hiddenPanels, tasks, state.periodKindConfig, fromMillis, toMillis, timeZone)
                .flatMap { if (it.panel.id in carrying) emptyList() else piecesOf(it) }
    }

    /** What shows of [occurrence], whole ([PanelRepeats.occurrence]), of one of [state]'s patterns, as the panels it is there. */
    fun piecesOf(state: SchedulerState, occurrence: TaskPanel, timeZone: TimeZone): List<TaskPanel> =
        TimelineLevels.occurrences(
            state.panels, state.hiddenPanels, TreeConstraints.tasksInPeriods(state), state.periodKindConfig, occurrence.startEpochMillis, occurrence.endEpochMillis, timeZone,
        ).firstOrNull { it.panel.id == occurrence.id }?.let(::piecesOf).orEmpty()

    /** What [id] names on [state]'s calendar, as it stands there: one of its panels, or an occurrence of what repeats, or a piece of one. */
    fun panelOf(state: SchedulerState, id: String, timeZone: TimeZone): TaskPanel? {
        if (!id.startsWith(OCCURRENCE_ID_PREFIX)) return state.panels.firstOrNull { it.id == id }
        val whole = occurrence(baseOf(state, id) ?: return null, indexOf(id) ?: return null, timeZone) ?: return null
        return piecesOf(state, whole, timeZone).firstOrNull { it.id == id }
    }

    /** The id of the occurrence [id] names: one derived, a piece of one, or the panel that carries a pattern, its first. Null: of none. */
    fun occurrenceIdOf(state: SchedulerState, id: String): String? {
        val base = baseIdOf(id) ?: id
        val occurrence = idOf(base, (if (base == id) 0L else indexOf(id)) ?: return null)
        return occurrence.takeIf { baseOf(state, it) != null }
    }

    /** The panel that carries the pattern [id] is of, on [state]'s calendar or hidden: one of its occurrences' id, or its own. Null: of none. */
    fun patternOf(state: SchedulerState, id: String): TaskPanel? = occurrenceIdOf(state, id)?.let { baseOf(state, it) }

    /** What shows of [occurrence], as panels: what is too short for a block is none, as it is of a block the levels cut. */
    fun piecesOf(occurrence: TimelineLevels.Occurrence): List<TaskPanel> {
        val whole = occurrence.panel
        val shown = occurrence.shown
        if (shown.size == 1 && shown[0].startEpochMillis == whole.startEpochMillis && shown[0].endEpochMillis == whole.endEpochMillis) return listOf(whole)
        return shown.filter { it.endEpochMillis - it.startEpochMillis >= SchedulerDomain.MIN_MANUAL_ENTRY_MILLIS }.mapIndexed { i, at ->
            whole.copy(
                id = if (i == 0) whole.id else whole.id + PIECE_SEPARATOR + at.startEpochMillis,
                startEpochMillis = at.startEpochMillis, endEpochMillis = at.endEpochMillis,
            )
        }
    }

    private const val DAY_MILLIS: Long = 24L * 60L * 60L * 1000L
}
