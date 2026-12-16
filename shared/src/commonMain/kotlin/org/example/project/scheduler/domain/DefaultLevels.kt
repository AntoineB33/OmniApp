package org.example.project.scheduler.domain

import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.ChoreEntry
import org.example.project.scheduler.model.QuotaEntry
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerState

/**
 * One level of the default configuration of [kind] (a [SearchDomain.Kind] name) past the first ([DefaultLevels]): what
 * [level] − 1 goes back to. Only the fields of [kind] are set. Synced one row per kind and level.
 */
data class DefaultLevel(
    val level: Int,
    val kind: String,
    val alarm: AlarmEntry? = null,
    val alarmTimes: NewElementTimes? = null,
    val timer: TimerEntry? = null,
    val reminder: ChoreEntry? = null,
    val reminderTimes: NewElementTimes? = null,
    val quota: QuotaEntry? = null,
    val workplace: WorkplaceSetup? = null,
    val task: NewTaskDefaults? = null,
) {
    val id: String get() = "$kind@$level"
}

/**
 * User 2026-12-16 (*"For every action in the app, there is an option to apply it to other elements, but it must also have
 * an option to set the default value. This means that even the default value has a default value and so on…"*): **the
 * chain of a kind's default configurations**, the rule a task's naming system already had ([NewTaskDefaults.naming]) made
 * the rule of every kind with a default configuration ([KINDS]):
 *
 * - level 0 is an element; level 1 is what a new element starts with — the account's `new…Defaults` fields, the "New …"
 *   creation row ([SearchDomain.DEFAULT_CONFIGURATION_ACTIONS] edit it), and what an element's "back to its default value"
 *   gives; level n ≥ 2 is level n − 1's default, a [SchedulerState.defaultLevels] row, edited on the creation row
 *   `Kind@n` ([creationId]).
 * - **A level with no row follows its default** (reads level n + 1, and changes with it); past every row is the app's own
 *   ([builtIn]). "Back to its default" on level n ≥ 2 is its row taken out; on level 1, the fields given level 2's value.
 *
 * Every level reads and writes through the SAME actions as level 1: [stateAt] shows the account with level n in level
 * 1's fields, and [atLevel] turns what level 1's writes say into level n's row. One funnel, no copy of any action.
 */
object DefaultLevels {
    /** The kinds whose new element starts with a default configuration of their own. */
    val KINDS: List<SearchDomain.Kind> = listOf(
        SearchDomain.Kind.Alarm, SearchDomain.Kind.Timer, SearchDomain.Kind.Reminder, SearchDomain.Kind.Quota,
        SearchDomain.Kind.WorkplaceSetup, SearchDomain.Kind.Task,
    )

    /** The deepest level read: a chain deeper than any user walks, so a loop of follows always ends. */
    const val MAX_LEVEL: Int = 64

    private val builtInState: SchedulerState by lazy { SchedulerState.empty() }

    /** The id of the creation row of level [level] of [kind]: the kind's name at level 1, as it always was. */
    fun creationId(kind: SearchDomain.Kind, level: Int): String = if (level <= 1) kind.name else kind.name + "@" + level

    /** The kind and level a creation row's id names, null for another id. */
    fun levelOf(creationId: String): Pair<SearchDomain.Kind, Int>? {
        val name = creationId.substringBefore('@')
        val kind = KINDS.firstOrNull { it.name == name } ?: return null
        val level = if ('@' in creationId) creationId.substringAfter('@').toIntOrNull()?.takeIf { it in 2..MAX_LEVEL } ?: return null else 1
        return kind to level
    }

    /** "New timer" at level 1; "Default of a new timer's default" at 2, and so on. */
    fun creationName(kind: SearchDomain.Kind, level: Int): String =
        if (level <= 1) "New " + kind.label else "Default " + "of the default ".repeat(level - 2) + "of a new " + kind.label

    /** Level 1 as the account's fields hold it. */
    fun fieldsOf(state: SchedulerState, kind: SearchDomain.Kind, level: Int = 1): DefaultLevel = when (kind) {
        SearchDomain.Kind.Alarm -> DefaultLevel(level, kind.name, alarm = state.newAlarmDefaults, alarmTimes = state.newAlarmTimes)
        SearchDomain.Kind.Timer -> DefaultLevel(level, kind.name, timer = state.newTimerDefaults)
        SearchDomain.Kind.Reminder -> DefaultLevel(level, kind.name, reminder = state.newReminderDefaults, reminderTimes = state.newReminderTimes)
        SearchDomain.Kind.Quota -> DefaultLevel(level, kind.name, quota = state.newQuotaDefaults)
        SearchDomain.Kind.WorkplaceSetup -> DefaultLevel(level, kind.name, workplace = state.newWorkplaceDefaults)
        else -> DefaultLevel(level, kind.name, task = state.newTaskDefaults)
    }

    /** The app's own default configuration of [kind]: where every chain ends. */
    fun builtIn(kind: SearchDomain.Kind, level: Int): DefaultLevel = fieldsOf(builtInState, kind, level)

    /** [state] with [d]'s fields in level 1's. */
    fun applied(state: SchedulerState, d: DefaultLevel): SchedulerState = state.copy(
        newAlarmDefaults = d.alarm ?: state.newAlarmDefaults,
        newAlarmTimes = d.alarmTimes ?: state.newAlarmTimes,
        newTimerDefaults = d.timer ?: state.newTimerDefaults,
        newReminderDefaults = d.reminder ?: state.newReminderDefaults,
        newReminderTimes = d.reminderTimes ?: state.newReminderTimes,
        newQuotaDefaults = d.quota ?: state.newQuotaDefaults,
        newWorkplaceDefaults = d.workplace ?: state.newWorkplaceDefaults,
        newTaskDefaults = d.task ?: state.newTaskDefaults,
    )

    /** The row of [kind] at [level], null where none is stored (it then follows its default). */
    fun stored(state: SchedulerState, kind: SearchDomain.Kind, level: Int): DefaultLevel? =
        state.defaultLevels.firstOrNull { it.kind == kind.name && it.level == level }

    /** What level [level] of [kind] holds: level 1's fields, a level's row, else what it follows, else the app's. */
    fun resolved(state: SchedulerState, kind: SearchDomain.Kind, level: Int): DefaultLevel {
        if (level <= 1) return fieldsOf(state, kind)
        var n = level
        while (n <= MAX_LEVEL) {
            stored(state, kind, n)?.let { return it.copy(level = level) }
            if (state.defaultLevels.none { it.kind == kind.name && it.level > n }) break
            n++
        }
        return builtIn(kind, level)
    }

    /** The account as level [level] of [kind] reads it: that level in level 1's fields. Level 1: [state] itself. */
    fun stateAt(state: SchedulerState, kind: SearchDomain.Kind, level: Int): SchedulerState =
        if (level <= 1) state else applied(state, resolved(state, kind, level))

    /** The rows a list of added elements holds of a level past the first: their kind and level, the deepest per kind. */
    fun levelsOf(added: List<SearchDomain.Result>): Map<SearchDomain.Kind, Int> {
        val out = HashMap<SearchDomain.Kind, Int>()
        for (row in added) {
            if (row.kind != SearchDomain.Kind.Creation || row !is SearchDomain.ItemResult) continue
            val (kind, level) = levelOf(row.id) ?: continue
            if (level >= 2) out[kind] = maxOf(level, out[kind] ?: 0)
        }
        return out
    }

    /** [state] as [levels] read it ([stateAt] of each). */
    fun stateAt(state: SchedulerState, levels: Map<SearchDomain.Kind, Int>): SchedulerState =
        levels.entries.fold(state) { s, (kind, level) -> applied(s, resolved(state, kind, level)) }

    /**
     * What [intent], computed on [stateAt] ([state], [levels]), says of the account: a change of level 1's fields becomes a
     * change of the level's row; anything else is as it was.
     */
    fun atLevel(state: SchedulerState, levels: Map<SearchDomain.Kind, Int>, intent: SchedulerIntent): SchedulerIntent {
        fun row(kind: SearchDomain.Kind, change: (DefaultLevel) -> DefaultLevel): SchedulerIntent? {
            val level = levels[kind] ?: return null
            return SchedulerIntent.SetDefaultLevel(kind.name, level, change(resolved(state, kind, level)))
        }
        return when (intent) {
            is SchedulerIntent.SetNewAlarmDefaults -> row(SearchDomain.Kind.Alarm) { it.copy(alarm = intent.defaults) }
            is SchedulerIntent.SetNewAlarmTimes -> row(SearchDomain.Kind.Alarm) { it.copy(alarmTimes = intent.times) }
            is SchedulerIntent.SetNewTimerDefaults -> row(SearchDomain.Kind.Timer) { it.copy(timer = intent.defaults) }
            is SchedulerIntent.SetNewReminderDefaults -> row(SearchDomain.Kind.Reminder) { it.copy(reminder = intent.defaults) }
            is SchedulerIntent.SetNewReminderTimes -> row(SearchDomain.Kind.Reminder) { it.copy(reminderTimes = intent.times) }
            is SchedulerIntent.SetNewQuotaDefaults -> row(SearchDomain.Kind.Quota) { it.copy(quota = intent.defaults) }
            is SchedulerIntent.SetNewWorkplaceDefaults -> row(SearchDomain.Kind.WorkplaceSetup) { it.copy(workplace = intent.defaults) }
            is SchedulerIntent.SetNewTaskDefaults -> row(SearchDomain.Kind.Task) { it.copy(task = intent.defaults) }
            else -> null
        } ?: intent
    }

    /** Level 1's fields set to [d]'s, as the intents that set them one by one. */
    fun levelOneIntents(state: SchedulerState, d: DefaultLevel): List<SchedulerIntent> = listOfNotNull(
        d.alarm?.takeIf { it != state.newAlarmDefaults }?.let(SchedulerIntent::SetNewAlarmDefaults),
        d.alarmTimes?.takeIf { it != state.newAlarmTimes }?.let(SchedulerIntent::SetNewAlarmTimes),
        d.timer?.takeIf { it != state.newTimerDefaults }?.let(SchedulerIntent::SetNewTimerDefaults),
        d.reminder?.takeIf { it != state.newReminderDefaults }?.let(SchedulerIntent::SetNewReminderDefaults),
        d.reminderTimes?.takeIf { it != state.newReminderTimes }?.let(SchedulerIntent::SetNewReminderTimes),
        d.quota?.takeIf { it != state.newQuotaDefaults }?.let(SchedulerIntent::SetNewQuotaDefaults),
        d.workplace?.takeIf { it != state.newWorkplaceDefaults }?.let(SchedulerIntent::SetNewWorkplaceDefaults),
        d.task?.takeIf { it != state.newTaskDefaults }?.let(SchedulerIntent::SetNewTaskDefaults),
    )

    /** "Back to its default" of the whole level [level] of [kind]: level 1 given level 2's value, a deeper one's row taken out. */
    fun backToDefault(state: SchedulerState, kind: SearchDomain.Kind, level: Int): List<SchedulerIntent> =
        if (level <= 1) levelOneIntents(state, resolved(state, kind, 2))
        else listOfNotNull(stored(state, kind, level)?.let { SchedulerIntent.SetDefaultLevel(kind.name, level, null) })

    /**
     * User 2026-12-16: **the kind whose default holds [action]'s value for [members]**, null where it has none: a value
     * action ([SearchDomain.isValueAction]) of a default configuration ([SearchDomain.DEFAULT_CONFIGURATION_ACTIONS]), over
     * elements of one kind of [KINDS]. Its row's right-click then has "its default value" and the rows beside it.
     */
    fun defaultKindOf(action: SearchDomain.AddedAction, members: List<SearchDomain.Result>): SearchDomain.Kind? {
        if (members.isEmpty()) return null
        // The values every element has: of the kind every member is, element or "New …" row ([ElementDefaults]).
        if (action in ElementDefaults.ACTIONS) {
            return members.map { ElementDefaults.levelOfKey(SearchDomain.keyOf(it))?.first }.distinct().singleOrNull()
        }
        if (action !in SearchDomain.DEFAULT_CONFIGURATION_ACTIONS || !(SearchDomain.isValueAction(action) || action == SearchDomain.AddedAction.TaskNewCategories) ||
            // A task's naming system is a chain of its own ([NewTaskDefaults.naming]), each level with its "back to its default".
            action == SearchDomain.AddedAction.TaskNewName) return null
        val kind = members.map(SearchDomain::actionKindOf).distinct().singleOrNull() ?: return null
        return kind.takeIf { it in KINDS && it == action.section }
    }

    /** The level [members] stand at: 0 for elements, a "New …" row's own level (its id, [creationId]). */
    fun levelOfMembers(members: List<SearchDomain.Result>): Int =
        if (members.isNotEmpty() && members.all { it.kind == SearchDomain.Kind.Creation }) {
            members.maxOf { (it as? SearchDomain.ItemResult)?.id?.let(::levelOf)?.second ?: 1 }
        } else 0

    /** The "New …" row of level [level] ≥ 1 of [kind], by its own id. */
    private fun levelRow(kind: SearchDomain.Kind, level: Int): SearchDomain.ItemResult =
        SearchDomain.ItemResult(SearchDomain.Kind.Creation, creationId(kind, level), creationName(kind, level), "")

    /** The key of the "New …" row of the default of [members]' level: what "its default value" opens. */
    fun nextLevelKey(kind: SearchDomain.Kind, level: Int): String = SearchDomain.Kind.Creation.name + "/" + creationId(kind, level + 1)

    /**
     * What [action]'s value written from level [from] to level [to] of [kind] does — [fromRow] read in level [from],
     * [toRows] written in level [to] (a "New …" row stands for a level ≥ 1, an element for 0). The one way a value moves
     * along the chain: the same reading and giving as "every element's value" ([SearchDomain.actionStateWrites]); a value
     * every element has, by its keys ([ElementDefaults.moved]).
     */
    private fun moved(
        account: SchedulerState, kind: SearchDomain.Kind, action: SearchDomain.AddedAction,
        from: Int, fromRow: SearchDomain.Result, to: Int, toRows: List<SearchDomain.Result>, nowMillis: Long,
    ): List<SchedulerIntent> {
        if (action in ElementDefaults.ACTIONS) return ElementDefaults.moved(account, action, SearchDomain.keyOf(fromRow), toRows.map(SearchDomain::keyOf))
        val writes = SearchDomain.actionStateWrites(stateAt(account, kind, from), action, fromRow, toRows) ?: return emptyList()
        val target = stateAt(account, kind, to)
        val levels = if (to >= 2) mapOf(kind to to) else emptyMap()
        return writes.flatMap { w -> SearchDomain.addedIntents(target, w.to, w.command, nowMillis) }.map { atLevel(account, levels, it) }
    }

    /**
     * "Back to its default value": [members], at [level], given [action]'s value of level [level] + 1. A value every element
     * has: a "New …" row's own taken out, so it follows again — an element's display mode and notes too, which follow; what
     * an element is associated with and its parents, given.
     */
    fun backToDefaultValue(
        account: SchedulerState, kind: SearchDomain.Kind, action: SearchDomain.AddedAction, level: Int,
        members: List<SearchDomain.Result>, nowMillis: Long,
    ): List<SchedulerIntent> {
        if (action in ElementDefaults.ACTIONS && (level >= 1 || action == SearchDomain.AddedAction.ElementDisplayMode || action == SearchDomain.AddedAction.ElementMd)) {
            return members.flatMap { ElementDefaults.cleared(account, action, SearchDomain.keyOf(it)) }
        }
        return moved(account, kind, action, level + 1, levelRow(kind, level + 1), level, if (level == 0) members else listOf(levelRow(kind, level)), nowMillis)
    }

    /** "Make it its default value": level [level] + 1 given [action]'s value of [member], at [level]. */
    fun makeDefaultValue(
        account: SchedulerState, kind: SearchDomain.Kind, action: SearchDomain.AddedAction, level: Int,
        member: SearchDomain.Result, nowMillis: Long,
    ): List<SchedulerIntent> =
        moved(account, kind, action, level, if (level == 0) member else levelRow(kind, level), level + 1, listOf(levelRow(kind, level + 1)), nowMillis)

    /** [rows] with the row of [kind] at [level] set to [row], or taken out where null. */
    fun withLevel(rows: List<DefaultLevel>, kind: String, level: Int, row: DefaultLevel?): List<DefaultLevel> {
        val rest = rows.filterNot { it.kind == kind && it.level == level }
        return if (row == null) rest else rest + row.copy(kind = kind, level = level)
    }

    /** What an older or broken payload holds, healed: a kind this build does not know, a level out of 2..[MAX_LEVEL], twice. */
    fun healed(rows: List<DefaultLevel>): List<DefaultLevel> =
        rows.filter { r -> KINDS.any { it.name == r.kind } && r.level in 2..MAX_LEVEL }.distinctBy { it.id }
}
