package org.example.project.scheduler.domain

import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.AlertSettings
import org.example.project.scheduler.model.ChoreEntry
import org.example.project.scheduler.model.TimerEntry
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** User rule 2026-10-18: where a new alarm's DATE comes from ([NewElementTimes.date]). */
enum class NewDate(val label: String) {
    /** None: it rings on its days, as every new alarm did before. */
    OnItsDays("on its days"),
    Today("the day it is made"),
    /** The date of the alarm whose "New alarm" made it — that alarm's group's button; else the day it is made. */
    FromElement("the day of the alarm it is made from"),
}

/** User rule 2026-10-18: where a new alarm's or reminder's TIME of day comes from ([NewElementTimes.time]). */
enum class NewTime(val label: String) {
    /** The time it is made at, as every new one was before. */
    MadeAt("the time it is made"),
    /** [NewElementTimes.fixedMinutes]. */
    Fixed("a time of its own"),
    /** The time of the element whose "New" made it — that element's group's button; else the time it is made. */
    FromElement("the time of the one it is made from"),
}

/**
 * User rule 2026-10-18 (*"the default configuration can define a default date, make it to the current day, to the day of
 * the alarm element where the user clicked on New alarm if that is how it got created, same thing for the time field"*):
 * **when a new element is set**, part of its kind's default configuration. Authoritative, persisted + synced beside the
 * default it belongs to ([org.example.project.scheduler.state.SchedulerState.newAlarmTimes]), not an Undo/Redo unit.
 * What a kind starts with is [NewElementDefaults.ALARM_TIMES] / [NewElementDefaults.REMINDER_TIMES].
 */
data class NewElementTimes(
    val date: NewDate = NewDate.OnItsDays,
    val time: NewTime = NewTime.MadeAt,
    /** The time of day [NewTime.Fixed] gives, in minutes. */
    val fixedMinutes: Int = 0,
) {
    /** These times as stored: [fixedMinutes] within a day. */
    fun healed(): NewElementTimes = copy(fixedMinutes = fixedMinutes.coerceIn(0, AlarmEntry.MINUTES_PER_DAY - 1))
}

/**
 * PRD §14/§18: **what a new alarm, timer or reminder starts with** — the account's default configuration of that
 * kind, edited in its "Default …" window (the button at the bottom of any alarm's, timer's or reminder's own
 * window), and the ONE place a new element is built from it. Every way of making one goes through here: the
 * windows' "+ New …" and "+ Add …", and the calendar's "add…" for an alarm.
 *
 * A default is kept as a whole element of its kind, but only its SETTINGS are defaults: a new element has its
 * own id, a blank name and — an alarm, a reminder — the time of day it is made at, and a timer starts idle. The
 * setters store a default stripped of all of that ([alarmDefaults], …), and the codec heals a decoded one the
 * same way, so a default never carries an identity or a run.
 */
object NewElementDefaults {
    /** The built-in defaults: what every new element started with before the account could change them. */
    val ALARM: AlarmEntry = AlarmEntry(id = "")
    val TIMER: TimerEntry = TimerEntry(id = "")
    val REMINDER: ChoreEntry = ChoreEntry(title = "", spanDays = 0.0, alert = AlertSettings.REMINDER)
    val WORKPLACE: WorkplaceSetup = WorkplaceSetup(id = "")

    /**
     * User rule 2026-10-03: what a new quota starts with before the account says otherwise. Its loop is UNSET (start
     * and end both 0): a new quota then runs over the week it is made in, from its Monday ([newQuota]).
     */
    val QUOTA: org.example.project.scheduler.model.QuotaEntry = org.example.project.scheduler.model.QuotaEntry(id = "", title = "Quota")

    /**
     * User rule 2026-10-18 (*"by default, the default configuration for a new alarm is a default time, so that it doesn't
     * ring as soon as the user is creating a new alarm"*): a new alarm rings on its days at [DEFAULT_ALARM_MINUTES] —
     * made at the time it is made, it rang the minute it was made.
     */
    const val DEFAULT_ALARM_MINUTES: Int = 7 * 60
    val ALARM_TIMES: NewElementTimes = NewElementTimes(time = NewTime.Fixed, fixedMinutes = DEFAULT_ALARM_MINUTES)

    /** A new reminder is set at the time it is made, as it always was. */
    val REMINDER_TIMES: NewElementTimes = NewElementTimes()

    /**
     * The time of day [times] gives a new element made at [nowMillis] from the element of time [fromMinutes] (null: made
     * from none, or from one with no time) — the time it is made at where the rule asks for what is not there.
     */
    fun newMinutes(times: NewElementTimes, nowMillis: Long, timeZone: TimeZone, fromMinutes: Int?): Int {
        val now = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).let { it.hour * 60 + it.minute }
        return when (times.time) {
            NewTime.MadeAt -> now
            NewTime.Fixed -> times.fixedMinutes
            NewTime.FromElement -> fromMinutes ?: now
        }
    }

    /**
     * The date [times] gives a new alarm made at [nowMillis] from the alarm [from] (null: made from none): none (it rings
     * on its days), the day it is made, or [from]'s date — the day it is made where [from] has none to give (it repeats,
     * or there is no [from]).
     */
    fun newAlarmEpochDay(times: NewElementTimes, nowMillis: Long, timeZone: TimeZone, from: AlarmEntry?): Long? {
        val today = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).date.toEpochDays().toLong()
        return when (times.date) {
            NewDate.OnItsDays -> null
            NewDate.Today -> today
            NewDate.FromElement -> from?.onlyOnEpochDay ?: today
        }
    }

    /** **A new alarm** from [defaults] and its [times], made at [nowMillis] — by "New alarm" in the group of [from], if so. */
    fun newAlarm(defaults: AlarmEntry, times: NewElementTimes, id: String, nowMillis: Long, timeZone: TimeZone, from: AlarmEntry?): AlarmEntry =
        newAlarm(defaults, id, newMinutes(times, nowMillis, timeZone, from?.timeOfDayMinutes))
            .copy(onlyOnEpochDay = newAlarmEpochDay(times, nowMillis, timeZone, from))

    // No date of its own, nor dates it skips: when a new one rings is its [NewElementTimes], not its default's.
    fun newAlarm(defaults: AlarmEntry, id: String, timeOfDayMinutes: Int): AlarmEntry =
        defaults.copy(id = id, label = "", timeOfDayMinutes = timeOfDayMinutes, onlyOnEpochDay = null, skippedEpochDays = emptySet())

    fun newTimer(defaults: TimerEntry, id: String): TimerEntry =
        TimerEntry(
            id = id,
            durationSeconds = defaults.durationSeconds,
            soundSeconds = defaults.soundSeconds,
            alert = defaults.alert,
            goesNegative = defaults.goesNegative,
        )

    fun newReminder(defaults: ChoreEntry, id: String, timeOfDayMinutes: Int): ChoreEntry =
        defaults.copy(id = id, title = "", timeOfDayMinutes = timeOfDayMinutes)

    /**
     * A new quota from [defaults]: its title, amount, unit, resilience and whether it repeats, over the loop of the
     * default's that [nowMillis] is in — so a default "every week from Wednesday 08:00" makes a quota whose first loop
     * is THIS week's — or, while the default's loop is unset, over `[weekStartMillis, weekEndMillis)`, the week being
     * lived. A default that does not repeat keeps its own dates. Nothing particular to one loop is carried.
     */
    fun newQuota(
        defaults: org.example.project.scheduler.model.QuotaEntry,
        id: String,
        nowMillis: Long,
        weekStartMillis: Long,
        weekEndMillis: Long,
    ): org.example.project.scheduler.model.QuotaEntry {
        val base = quotaDefaults(defaults)
        val (start, end) =
            when {
                !quotaLoopSet(base) -> weekStartMillis to weekEndMillis
                base.repeats -> QuotaDomain.loopAt(base, nowMillis).let { it.startMillis to it.endMillis }
                else -> base.startMillis to base.endMillis
            }
        return base.copy(id = id, startMillis = start, endMillis = end)
    }

    /** Whether a default quota says when its loop runs (else: the week a quota is made in). */
    fun quotaLoopSet(defaults: org.example.project.scheduler.model.QuotaEntry): Boolean = defaults.endMillis > defaults.startMillis

    /** [entry] as a default is kept: its settings, no identity, no loop of its own particulars; an unset loop is 0..0. */
    fun quotaDefaults(entry: org.example.project.scheduler.model.QuotaEntry): org.example.project.scheduler.model.QuotaEntry {
        val set = entry.endMillis > entry.startMillis
        return entry.copy(
            id = "",
            amount = entry.amount.takeIf { it.isFinite() && it >= 0.0 } ?: 1.0,
            startMillis = if (set) entry.startMillis else 0L,
            endMillis = if (set) entry.endMillis else 0L,
            resilience = entry.resilience.mapValues { PeriodKinds.clamp(it.value) },
            loops = emptyList(),
        )
    }

    /** [entry] as a default is kept: its settings, nothing of its identity. */
    fun alarmDefaults(entry: AlarmEntry): AlarmEntry = newAlarm(entry, id = "", timeOfDayMinutes = 0)

    /** A new workplace setup under [id], from [defaults]: a name is its own, as an alarm's. */
    fun newWorkplaceSetup(defaults: WorkplaceSetup, id: String): WorkplaceSetup = defaults.copy(id = id, title = "")

    fun workplaceDefaults(entry: WorkplaceSetup): WorkplaceSetup = newWorkplaceSetup(entry, id = "")

    fun timerDefaults(entry: TimerEntry): TimerEntry = newTimer(entry, id = "")

    fun reminderDefaults(entry: ChoreEntry): ChoreEntry = newReminder(entry, id = "", timeOfDayMinutes = 0)
}

/**
 * User 2026-12-01 (*"modify the name of the task, then make it back to the default name, then change what is the default
 * naming system of a task element, then set back the default default naming system, then change the default default
 * naming system, etc…"*): **what a new task starts with** — its name and its categories. Authoritative, persisted +
 * synced as one field ([org.example.project.scheduler.state.SchedulerState.newTaskDefaults]), a settings unit.
 *
 * [naming] is **a chain of defaults**: level 0 is the naming system a new task is named by, level 1 is that system's
 * default (what "back to its default" gives level 0), level 2 the default's default, and so on, as deep as the user
 * goes. A null level **follows its default** (it reads the next level's name, and changes with it); a level past the
 * list reads [TaskNaming.APP_NAMING], the app's. So "back to its default" on a level is that level made null, and
 * changing a level that others follow changes them too.
 *
 * [categoryIds]: the categories a new task is given (user 2026-12-01: *"By default, a task is associated to the
 * category 'can use token'"*) — only those the account holds when the task is made.
 */
data class NewTaskDefaults(
    val naming: List<String?> = emptyList(),
    val categoryIds: List<String> = DEFAULT_CATEGORY_IDS,
) {
    /** The chain as stored: blank levels are null (a blank name is none), no trailing null. */
    fun healed(): NewTaskDefaults {
        val levels = naming.map { it?.trim()?.takeIf(String::isNotEmpty) }.take(TaskNaming.MAX_LEVELS).dropLastWhile { it == null }
        val categories = categoryIds.filter { it.isNotBlank() }.distinct()
        return if (levels == naming && categories == categoryIds) this else copy(naming = levels, categoryIds = categories)
    }

    companion object {
        val DEFAULT_CATEGORY_IDS: List<String> = listOf(TokenLimits.CAN_USE_TOKEN_ID)
        val DEFAULT: NewTaskDefaults = NewTaskDefaults()
    }
}

/**
 * User 2026-12-01: **the one funnel a task's default name goes through** — a new task's, wherever it is made (the
 * Search window's "New", the left-side menu's New task, a new parent), and the name "back to the default name" gives an
 * existing one. A naming system is a text; `{n}` in it is a number, the smallest that makes the name unique; without
 * one, the name itself, then "name 2", "name 3"… (what every new task was named before: "New task", "New task 2").
 */
object TaskNaming {
    /** The app's naming system: the end of every chain ([NewTaskDefaults.naming]). */
    const val APP_NAMING: String = "New task"

    /** How deep a chain of defaults goes: far past what a user walks, short enough that no edit makes it a large row. */
    const val MAX_LEVELS: Int = 32

    /** The naming system at [level] of [naming]: its own, else the next level's, down to the app's. */
    fun system(naming: List<String?>, level: Int): String {
        for (i in level.coerceAtLeast(0) until naming.size) naming[i]?.let { return it }
        return APP_NAMING
    }

    /** Whether [level] has a naming system of its own (it does not follow its default). */
    fun isOwn(naming: List<String?>, level: Int): Boolean = naming.getOrNull(level) != null

    /** [naming] with [level] set to [text] — blank: back to following its default ([NewTaskDefaults.healed]). */
    fun withLevel(naming: List<String?>, level: Int, text: String?): List<String?> {
        if (level !in 0 until MAX_LEVELS) return naming
        val out = naming.toMutableList()
        while (out.size <= level) out += null
        out[level] = text?.trim()?.takeIf(String::isNotEmpty)
        return out.dropLastWhile { it == null }
    }

    /** The name [system] gives a task among the titles [taken] (compared ignoring case). */
    fun name(system: String, taken: Collection<String>): String {
        val used = taken.mapTo(HashSet()) { it.lowercase() }
        return if ("{n}" in system) {
            generateSequence(1) { it + 1 }.map { system.replace("{n}", it.toString()) }.first { it.lowercase() !in used }
        } else {
            generateSequence(1) { it + 1 }.map { if (it == 1) system else "$system $it" }.first { it.lowercase() !in used }
        }
    }

    /** **A new task's name** in [state]: level 0 of its naming chain, unique among every task's title. */
    fun newTaskName(state: org.example.project.scheduler.state.SchedulerState): String =
        name(system(state.newTaskDefaults.naming, 0), state.tasks.values.map { it.title })

    /** **The default name of the task [taskId]**: the name a new task would get, its own title left out of the taken ones. */
    fun defaultNameOf(state: org.example.project.scheduler.state.SchedulerState, taskId: org.example.project.scheduler.model.TaskId): String =
        name(system(state.newTaskDefaults.naming, 0), state.tasks.values.filter { it.id != taskId }.map { it.title })

    /** The category ids a task made in [state] is given: [NewTaskDefaults.categoryIds] the account holds. */
    fun newTaskCategories(state: org.example.project.scheduler.state.SchedulerState): List<org.example.project.scheduler.model.CategoryId> {
        val ids = state.newTaskDefaults.categoryIds
        if (ids.isEmpty()) return emptyList()
        val held = state.categories.mapTo(HashSet()) { it.id.value }
        return ids.filter { it in held }.map { org.example.project.scheduler.model.CategoryId(it) }
    }

    /** What level [level] of a chain is called where it is edited. */
    fun levelLabel(level: Int): String =
        when (level) {
            0 -> "Name of a new task"
            1 -> "Its default"
            2 -> "The default of its default"
            else -> "Default, level " + (level + 1)
        }
}
